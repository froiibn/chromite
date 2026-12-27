# Query Manager 도구 창

## 목적

- 쿼리 관리자(Query Manager, QM)가 기록한 **모든 실행**을 한 표로 본다. 쿼리 창의 쿼리 기록(Query > Query History)은 쿼리 창이 실행한 문장만
  담지만, 이 창은 결과 필터·정렬, 스크립트, 유틸리티 쿼리(`SET search_path`, `use <db>` 등), 메타데이터 읽기, 커밋·롤백, 연결·끊기까지 보인다.
- SWT의 Query Manager 보기(`QueryManagerView`, `QueryLogViewer`)와 SQL 편집기의 실행 로그(`SQLLogPanel`)에 해당한다(swt-parity A-C6, B-S26).
- 지원 범위: 쿼리 관리자는 모델 공통이라 Chromite가 연결하는 모든 데이터베이스(JDBC로 100개 넘음)에 같다. 확인은 PostgreSQL과 SQL Server에서 했다.

## 사용법

- **보기 > 쿼리 관리자**(View > Query Manager). 메인 창 아래 가장자리에 넓게 열린다(처음에는 숨김). 다른 도구 창처럼 끌어 옮기거나 띄울 수 있다.
- 표의 열: 시각(문장 시작, 마우스를 올리면 날짜까지), 연결, 세션(쿼리 창은 `SQLEditor <SQLQueryN.sql>`, 메타데이터는 `Metadata`), 종류, SQL,
  걸린 시간, 행(읽은 행·바꾼 행), 결과(성공, 오류 코드와 메시지, 실행 중), 트랜잭션(자동 커밋, 열림, 커밋함·롤백함과 시각).
  오른쪽은 고른 행의 전체 문장(연결 방언으로 강조)이고, 오류는 그 아래 주석 줄로 보인다.
  오류 행은 오류 색, 실행 중인 행은 굵게, 유틸리티·메타데이터 쿼리는 흐린 색이다. 새 행이 맨 위다.
- **정렬**: 열 머리글을 누르면 그 열로 정렬한다(누를 때마다 오름차순·내림차순, 머리글에 화살표). 정렬한 채 새 실행이 오면 정렬한 자리에 들어간다.
  처음 순서(새 행이 위)는 시각 열 내림차순과 같다.
- 필터
  - **찾기 칸**: 문장, 연결 이름, 세션 이름, 오류에서 대소문자 무시로 찾는다. 한 쿼리 창의 실행만 보려면 창 이름(`SQLQuery2`)을 넣는다.
  - **연결 목록**: 기록에 나온 연결.
  - **보일 항목**(깔때기 단추): 연결, 트랜잭션, 쿼리, 그리고 쿼리 종류(직접 실행한 쿼리, 결과 필터와 정렬, 스크립트, 유틸리티 쿼리, 메타데이터 읽기,
    DDL 읽기). 메뉴는 고르는 동안 열려 있고 바꾸면 바로 저장된다. 기본은 트랜잭션과 사용자 쿼리 세 종류다.
- 행에서(도구 막대, 오른쪽 클릭 메뉴). 오른쪽 클릭 메뉴는 고른 행에 해당하는 명령만 보인다: 문장이 없는 선택(연결·트랜잭션 행만)에는 열기·복사가
  없다([context-menus.md](context-menus.md) "작은 메뉴 5곳").
  - **쿼리 창에서 열기**(두 번 누르기도 같음): 고른 문장을 실행한 순서대로 그 연결의 새 쿼리 창에 넣는다. **실행하지 않는다.** 둘 이상이면 끝에 `;`가
    없는 문장에 붙인다(주석으로 끝나는 문장은 주석 다음 줄에, 아래 "열기와 복사의 문장 끝"). 연결을 지웠으면 연결 없는 창으로 연다.
  - **문장 복사**(Ctrl+C, Edit > Copy도 같음): 같은 순서·같은 형식의 글자를 클립보드에 넣는다.
  - **트랜잭션 보기**: 고른 문장(또는 커밋·롤백 행)이 속한 트랜잭션의 행만 보이고, 위 줄에 "QM-PG(SQLEditor <SQLQuery2.sql>)의 트랜잭션: 열림 / 커밋함 09:53:07"을
    적는다. **모두 보기**로 돌아간다. 자동 커밋으로 실행한 문장과 연결 행은 트랜잭션이 없어
    오른쪽 클릭 메뉴에 보이지 않고 도구 막대 단추는 꺼진다(2026-11-17, 앱 변경 #141). 여러 행을 골라도 보이지 않는다(한 행의 명령). 보는 중에 커밋하면 커밋 행과 상태가 바로 바뀐다.
  - **목록에서 빼기**(Delete): 고른 행을 이 목록에서만 뺀다. 실행 중인 문장이나 아직 열린 트랜잭션의 행이 하나라도 골라져 있으면 꺼진다
    (아래 "정렬과 목록에서 빼기").
  - **지우기**: 이 목록만 비운다. 쿼리 관리자의 기록, SQL 로그 파일, 쿼리 기록은 그대로다. 지운 뒤 실행한 것만 다시 쌓인다.

## 구조

| 위치 | 내용 |
|---|---|
| `ui.swing` `QueryManagerPanel` | 도구 창 내용. `QMMetaListener`(쿼리 관리자 알림), `DBPPreferenceListener`(`qm.*` 키 변경) |
| `ui.swing` `MainFrame` | 도구 창 `queryManager` 등록(아래 가장자리, 기본 숨김, View 메뉴), 쿼리 창 열기 호스트, 닫을 때 `dispose` |
| `ui.swing` `LogsOptionsPage` | 기록할 것·쿼리 종류를 로그 파일을 꺼도 바꿀 수 있게 함, 안내 문구 |
| `ui.swing.internal` `QueryManagerMessages`(+`_ko`) | 이 창의 문구. 열 이름·행 수·결과·트랜잭션 문구는 트랜잭션 로그(`EditorMessages`, `LifecycleMessages`), 종류 이름은 `SettingsMessages`(Options > Logs)를 그대로 씀 |
| 모델 `QMUtils.getEventBrowser`, `QMUtils.registerMetaListener`, `DefaultEventFilter` | 고치지 않고 씀 |

## 설계 결정과 이유

- **내용은 쿼리 관리자가 메모리에 둔 기록**(`QMMCollectorImpl`의 마지막 1만 개 이벤트)이다. 처음 보일 때 기록 전체를 한 번 읽고(`getEventBrowser(true)`),
  그 뒤는 쿼리 관리자의 알림(0.25초마다 모아서 옴)을 EDT에서 더한다. 이벤트는 객체마다 한 행으로 모은다(실행의 시작·가져오기·끝은 같은 행,
  커밋·롤백은 트랜잭션이 끝난 이벤트, 연결은 연결함·끊음마다 한 행). 행은 모델 객체를 들고 있어 실행이 끝나거나 커밋되면 다음 알림 때 바뀐다.
  두 경로로 같은 이벤트가 와도 행 열쇠(객체 id, 연결 행은 동작·시각)로 합친다.
- **알림은 처음 보일 때부터 앱을 닫을 때까지 받는다.** 숨겼다가 다시 보일 때 기록을 다시 읽으면 지운 행이 돌아오기 때문이다. 숨긴 동안은 행만 고치고
  표는 다시 보일 때 거른다. 한 번도 열지 않으면 아무것도 받지 않는다. 메인 창을 닫을 때 알림 등록을 푼다(쿼리 관리자가 "listeners are still open"을
  남기지 않음, 실행 확인).
- **보일 종류는 쿼리 관리자 설정 `qm.objectTypes`·`qm.queryTypes`다**(#151의 Options > Logs "기록할 것"·"쿼리 종류"와 같은 키, SWT도 같았다).
  거르기는 SQL 로그 파일과 같은 `DefaultEventFilter`다. 그래서 이 창에서 메타데이터 읽기를 켜면 SQL 로그 파일도 메타데이터 읽기를 기록한다.
  두 곳이 다른 기준을 갖지 않게 하려는 것이다. 이 때문에 Options > Logs의 두 줄은 로그 파일을 꺼도 켜 두고 "보기 > 쿼리 관리자에 보일 항목도 같음"이라고
  적었다(전에는 로그 파일을 끄면 회색이었다). 기록은 종류와 상관없이 다 하므로 메타데이터 읽기를 나중에 켜도 지난 것까지 보인다.
  `qm.maxEntries`(SWT 표의 최대 행 수, 기본 200)는 쓰지 않는다. 메타데이터를 켜면 200행은 몇 번의 클릭으로 넘치고, 메모리 기록 크기가 이미 위 한계다.
- **트랜잭션 보기는 표 안의 필터**다. 지난 트랜잭션과 닫힌 세션의 트랜잭션도 고를 수 있어야 해서, 한 문맥의 지금 트랜잭션을 보는 트랜잭션 로그 창
  (`TransactionLogDialog`, [transactions.md](transactions.md))을 쓰지 않았다. 트랜잭션은 한 연결의 것이라 연결 필터 대신 쓰이고, 찾기 글자와 보일 종류는 그대로 적용한다.
- **열기는 실행하지 않는다.** 쿼리 창에 글자만 넣는다(SWT의 "Open in SQL console"과 같음). 쿼리 창을 열면 그 창의 세션이 연결되어 연결·커밋 행이 생길 수 있지만
  문장은 실행되지 않는다(실행 확인). 문장은 쿼리 관리자가 적은 그대로라 바인딩한 실행은 값이 들어간 글자다.
- **열 때의 DB** (2026-12-26, 작업 735): 창의 첫 실행은 문장이 시작할 때의 DB·스키마(`QMMStatementExecuteInfo.getCatalog/getSchema`)에서 한다. 쿼리 기록과 같은 길이고 쓸 수 없으면
  거절한다([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "기록의 DB에서 다시 실행"). 여러 문장을 고르면 연결처럼 첫 문장의 것을 쓴다.
- **암호**: 암호가 든 모델 문장은 쿼리 관리자에 기록하지 않으므로([password-handling.md](password-handling.md)) 이 창에도 나오지 않는다. 사용자가 쿼리 창에
  직접 쓴 문장은 쿼리 기록과 같이 보인다.
- 행 수 한계 1만 개, 앱을 다시 시작하면 비어 있다(지난 실행은 SQL 로그 파일).

## SWT 대비

| SWT | Chromite |
|---|---|
| 아래 보기, 검색 칸, 열(시각·종류·텍스트·걸린 시간·행·결과·연결·문맥) | 같음. 열에 트랜잭션을 더함, 세션 = SWT의 문맥 |
| 오른쪽 클릭 메뉴의 쿼리 종류·개체 종류 체크(같은 `qm.*` 키) | 보일 항목 메뉴(같은 키) |
| Open in SQL console, Copy, Copy All Fields, Delete, Select All, Clear Log, Refresh | 쿼리 창에서 열기, 문장 복사, 목록에서 빼기(Delete, 실행 중·열린 트랜잭션의 행은 뺄 수 없음), 지우기. 모든 칸 복사, 새로 고침(알림으로 늘 최신)은 없음 |
| 행 두 번 누르기 → 이벤트 상세 대화상자 | 오른쪽 미리 보기, 두 번 누르기는 쿼리 창에서 열기 |
| 열 머리글 정렬(시각·걸린 시간은 값, 나머지는 글자) | 같음. 행 열도 값으로 정렬, 비어 있는 값(실행 중)은 어느 방향이든 아래 |
| 트랜잭션 상태 색(커밋 안 된 문장 바탕색) | 트랜잭션 열과 트랜잭션 보기 |
| SQL 편집기 안의 실행 로그 패널(그 편집기의 문맥만) | 이 창의 세션 열과 찾기 글자(창 이름) |

## 확인 (2026-11-08)

앱 하나(`CHROMITE_DATA`와 작업 공간은 scratch)를 영어(`-nl en`)와 한국어(`-nl ko`)로 띄우고, 같은 프로세스 안에서 Swing API로만 조작했다(화면 입력 없음).
PostgreSQL 17(수동 커밋 연결)과 SQL Server 2022(자동 커밋 연결)의 scratch 데이터베이스 `chr_query_manager`.

| 확인 | 결과 |
|---|---|
| 창을 열기 전에 실행한 문장 | 처음 열 때 기록에서 읽어 보임 |
| PostgreSQL 스크립트(SELECT, UPDATE, SELECT) | 세 행, 종류 "스크립트", 읽은 행·바꾼 행, 트랜잭션 "열림" |
| UPDATE 행에서 트랜잭션 보기 | 그 트랜잭션의 세 행만, 위 줄 "…의 트랜잭션: 열림" |
| 그 쿼리 창에서 커밋 | 커밋 행이 더해지고 세 행과 위 줄이 "커밋함 09:53:07"로 바뀜(창을 다시 열지 않고) |
| SQL Server `SELECT * FROM dbo.no_such_table` | 결과 `[208] Invalid object name 'dbo.no_such_table'.`, 트랜잭션 "자동 커밋", 미리 보기 아래 오류 주석 |
| 보일 항목 > 메타데이터 읽기 | `qm.queryTypes`에 `META`가 더해지고 지난 메타데이터 읽기(`Metadata` 세션)까지 보임. 끄면 다시 숨음 |
| 보일 항목 > 유틸리티 쿼리, 연결 | `SET search_path…`, `use chr_query_manager`, 연결함 행 |
| 연결 필터 QM-MSSQL, 찾기 `no_such`, `SQLQuery2` | 그 연결, 그 문장, 그 쿼리 창 세션의 행만 |
| 두 행 고르고 쿼리 창에서 열기 | 새 창 `SQLQuery5.sql - QM-PG`에 오래된 문장 먼저 두 문장, 실행 안 함(새 사용자 문장 행 없음) |
| Ctrl+C(표의 전송 처리기) | 같은 글자 |
| 지우기, 새 실행, 창 숨김 중 실행 뒤 다시 보이기 | 빈 표 → 새 실행만, 숨긴 동안의 실행도 보이고 지운 행은 돌아오지 않음 |
| Options > Logs, 로그 파일 꺼짐 | 기록할 것·쿼리 종류 체크 상자가 켜져 있고 안내 문구가 보임 |
| 앱 닫기 | 디버그 로그에 쿼리 관리자 리스너 경고 없음 |

## 앱이 취소한 읽기 (2026-11-25, `chromite/properties-read-once`)

### 문제

Properties 창은 다른 노드를 보이게 되면 앞 읽기 작업을 취소한다. 작업 취소는 실행 중인 문장을 취소하고(`AbstractJob.canceling` → `runBlockCanceler`),
쿼리 관리자 모델(`QMMConnectionInfo.endExecution`·`endFetch`·`execution`)은 문장의 모니터가 취소되었으면 그 실행을 오류 코드 0, "Query execution was
cancelled by user"(드라이버가 글을 주면 그 글, SQL Server는 "쿼리가 취소되었습니다.")인 오류로 기록했다. 행을 다 읽은 뒤 취소된 실행도 같았다. 사용자는
아무것도 취소하지 않았는데 메타데이터 읽기를 켜면 빨간 오류 행이 보였다(고치기 전 표 하나·연결 새로 고침 한 번에 PostgreSQL 1~3행, SQL Server 5행, MariaDB 1행).

### 진실이 없어지는 곳과 고친 것

- 누가 취소를 요청했는지는 취소를 부른 쪽(작업)만 안다. 모델은 취소된 모니터만 본다. 사용자의 중지(Query ▸ Stop, `SqlEditorPanel.cancel`)와
  진행 창의 취소(`ProgressDialog.cancel`)도, Properties 창의 앱 취소도 모두 `Job.cancel()`이다.
- `AbstractJob.cancelUnneeded()`: 결과가 더는 필요 없어 앱이 취소하는 작업에 표시를 남기고 `cancel()`한다. 이미 (사용자가) 취소한 작업에는 표시하지 않는다.
  작업의 문장은 그 작업의 스레드에서 실행되므로 모델은 `AbstractJob.isCurrentJobCanceledAsUnneeded()`(지금 스레드의 작업, `CURRENT_JOB`)로 읽는다.
- `QMMConnectionInfo.markExecutionCanceled`: 지금 스레드의 작업이 앱 취소이고, 문장의 모니터가 취소되었고, 오류가 없거나 취소 보고뿐이면
  (`DBExecUtils.isExecutionCanceled`) `QMMStatementExecuteInfo.setCanceledByApplication()` — 오류 코드·글을 비우고 `isCanceledByApplication()`을 켠다.
  `hasError()`는 거짓이다. 취소 전에 난 진짜 오류는 오류로 남는다. 그 밖의 모든 취소는 전과 같은 코드(`setError`, "cancelled by user")다.
- 지금 `cancelUnneeded`를 부르는 곳은 `PropertiesPanel.showNode` 하나다(Properties 창, Object Details 속성 탭, Object Details를 닫을 때의 `showNode(null)`).
- 보이는 곳: Query Manager 결과 열과 트랜잭션 로그의 결과 열은 기록 창의 상태 낱말 "취소됨"(`EditorMessages.editor_history_status_canceled`)을 다시 쓰고,
  오류 색을 쓰지 않는다. 새 상태·열·문구는 없다. SQL 로그 파일(`QMLogFileWriter`)은 그 실행을 "SUCCESS" 대신 `CANCELED`(심각도 CANCEL)로 적는다.

### 바뀐 길에 닿는 호출

`QMMConnectionInfo.endExecution`·`endFetch`·`execution`은 모든 DB의 모든 실행이 지난다(`QMMCollectorImpl.handleStatementExecuteEnd`·`handleResultSetClose`·
`handleFetchError`, JDBC 문장·결과 집합 감싸개). 새 분기는 위 세 조건이 모두 맞을 때만 타므로, 지금은 Properties 창의 읽기 작업에서만 기록이 바뀐다.

### 같은 원인, 바꾸지 않은 곳 (보고만)

앱이 스스로 `Job.cancel()`하는 다른 읽기는 그대로라, 그 문장이 취소되면 전처럼 "cancelled by user" 오류로 남는다: `ObjectDetailsPanel`(그룹·목록 읽기,
`:270`, `:507`), `ErdDiagramPanel.dispose`(`:308`), `SchemaComparePanel`의 DDL 읽기(`:617`, `:747`), `ResultSetColumnFilterPopup`(`:759`),
`SqlCompletionPopup`(`:460`, `:699`), `SqlObjectNavigation`(`:320`), `DataSearchPanel`·`ObjectSearchPanel`(사용자 중지일 수도 있음). 각각 누가 취소하는지
확인한 뒤 `cancelUnneeded`로 바꿀 수 있다.

### 사용자의 취소 (전후 같음)

쿼리 창에서 문장을 실행하고 3초 뒤 Query ▸ Stop(`SqlEditorPanel.cancel`)을 눌렀다. 고치기 전과 뒤의 Query Manager 기록과 결과 열이 같다:

| DB | 문장 | 결과 열(전 / 뒤) | 오류 색 |
|---|---|---|---|
| PostgreSQL | `SELECT pg_sleep(20)` | "ERROR: canceling statement due to user request" / 같음 | 전후 빨강 |
| SQL Server | `WAITFOR DELAY '00:00:20'` | "쿼리가 취소되었습니다." / 같음 | 전후 빨강 |
| MariaDB | `SELECT SLEEP(20)` | "[1317] (conn=…) Query execution was interrupted" / 같음 | 전후 빨강 |

같은 작업이 문장 앞뒤에 읽은 메타데이터(`search_path` 등)도 전후 모두 "Query execution was cancelled by user" 오류다(사용자의 취소이므로 맞다).

### 확인 (2026-11-25, 시험 VM, 스크래치 작업 공간, 메타데이터 읽기 켬)

- 고치기 전: 표를 고른 채 연결 새로 고침 한 번에 Properties 창의 앞 읽기 문장이 오류로 남음. PostgreSQL 2~3행(`pg_total_relation_size`, `pg_roles`,
  `pg_inherits`), SQL Server 5~6행(표 크기 질의, 하나는 드라이버 글 "쿼리가 취소되었습니다."), MariaDB 1~2행. 모두 오류 코드 0, 빨강.
- 고친 뒤 같은 조작은 읽기가 한 번이라 취소가 없다([swing-object-properties.md](swing-object-properties.md) "한 번만 읽기"). 앱 취소를 일부러 내려고 연결 새로 고침 뒤
  표와 뷰를 0·30·80ms 간격으로 4번씩 번갈아 골랐다: PostgreSQL에서 취소된 문장 4개, SQL Server 4개가 모두 오류 없이 "취소됨"(결과 열), 빨강 아님, "cancelled by
  user" 0개. 오류 행 0개.

## 이미 취소된 모니터의 문장 (2026-12-06, 앱 변경 269, `chromite/query-manager-records`)

### 문제

쿼리 관리자 모델은 문장의 모니터가 취소되어 있으면 그 실행을 사용자의 취소(오류 코드 0, "Query execution was cancelled by user")로 기록했다. 모니터가 실행이
시작되기 전부터 취소되어 있었어도 같았다. 중지한 작업의 모니터는 끝까지 취소된 채 남으므로, 그 모니터로 이어서 실행한 문장은 서버에서 성공해도 ERROR 행이 되었다.
앱 변경 221(#455)은 그런 호출 하나(`SqlEditorPanel.readSessionDefaults`)만 자기 모니터로 바꿔 피했다.

### 근본 원인과 고친 것

- 작업 취소는 그때 돌던 가장 안쪽 블록(문장) 하나만 한 번 취소한다(`AbstractJob.runBlockCanceler`). 취소 뒤에 시작한 문장에는 취소가 가지 않는다. 그런데
  `QMMConnectionInfo.endExecution`·`endFetch`는 끝날 때 모니터가 취소되어 있는지만 보았다(고치기 전 `QMMConnectionInfo.java:333`–`:336`).
- `QMMConnectionInfo.beginExecution`이 실행이 시작될 때 모니터가 이미 취소되어 있었는지를 `QMMStatementExecuteInfo.setStartedOnCanceledMonitor`로 남긴다.
  `isExecutionCanceled`는 모니터가 실행 중에 취소되었을 때(시작 때는 취소되지 않음) 또는 오류가 취소 보고일 때(`DBExecUtils.isExecutionCanceled`)만 취소로 본다.
- 실행 중에 온 취소는 전과 같다. MySQL처럼 취소된 문장을 오류 없이 끝내는 드라이버(`SELECT SLEEP`)도 모니터가 실행 중에 취소되었으므로 전처럼 취소로 남는다.
  이미 취소된 모니터로 시작했는데 취소가 닿은 문장은 드라이버의 취소 오류로 남는다.
- 앱이 취소한 읽기(`isCanceledByApplication`, 위 절)는 그대로다.

### 확인 (2026-12-06, 시험 VM, 스크래치 작업 공간)

시험 드라이버가 늘 취소된 모니터로 UTIL 세션을 열고 `SELECT 1`(Oracle `SELECT 1 FROM DUAL`)을 실행했다. 문장은 모든 DB에서 오류 없이 `[1]`을 돌려주었다.

| DB | 쿼리 관리자 기록 (전) | 뒤 |
|---|---|---|
| PostgreSQL 17 | ERROR 코드 0 "Query execution was cancelled by user", 40ms | OK 12ms |
| SQL Server 2022 | 같은 ERROR, 40ms | OK 10ms |
| MySQL 8.4 | 같은 ERROR, 8ms | OK 8ms |
| Oracle 26ai | 같은 ERROR, 55ms | OK 9ms |
| MariaDB 11.8 | 같은 ERROR, 9ms | OK 8ms |

쿼리 창의 중지(전후 같음, 다섯 DB): 자동 커밋에서 대기 문장 중지, 스크립트의 둘째 문장 중지, 수동 커밋에서 INSERT 뒤 대기 문장 중지. 중지한 문장은 전후 모두
취소 오류(PostgreSQL "canceling statement due to user request", SQL Server "쿼리가 취소되었습니다.", MariaDB 1317, Oracle ORA-01013, MySQL `SLEEP`은 오류가 없어
"Query execution was cancelled by user"). 그 뒤의 문장과 읽기는 OK. 수동 커밋의 열린 트랜잭션은 중지 뒤에도 열림(목록 1)이고 입력한 `ROLLBACK`으로 끝냈다.
PostgreSQL 수동 커밋에서 중지 뒤의 `search_path` 읽기는 서버 오류 "current transaction is aborted"로 전후 같다(진짜 오류).

앱 변경 221의 자기 모니터 읽기(`readSessionDefaults`)는 그대로 두었다. 쿼리 관리자 쪽 이유는 없어졌다. 취소된 모니터로 현재 DB/스키마를 다시 읽는 것을 시험
드라이버로 해 보니 SQL Server(`USE msdb`, 이 앱에서 처음 연 DB), MySQL(`USE sys`), PostgreSQL(`SET search_path = information_schema`), Oracle(`ALTER SESSION SET
CURRENT_SCHEMA=OUTLN`) 모두 새 DB/스키마를 찾고 기록도 OK였다(DB·스키마 목록이 이미 읽혀 있었다). 남은 이유는 아직 읽지 않은 목록을 취소된 모니터에서 읽지 않는
개체 캐시(`JDBCObjectCache.loadObjects`)이고, 그 경우는 만들어 보지 못했다.

### 늦은 취소 (앱 변경 269 b, 재현하지 못해 바꾸지 않음)

`AbstractJob.runBlockCanceler`는 취소할 블록을 고른 뒤 비동기 `JobCanceler`로 취소한다(`AbstractJob.java:229`). 그 사이 문장이 끝나고 다음 문장이 시작되면
취소가 다음 문장에 닿을 수 있는지 보았다.

- 문장 블록이 늦게 취소될 때(시험 드라이버가 끝난 첫 문장의 블록을 둘째 문장이 도는 동안 취소): SQL Server "문이 닫혔습니다", MySQL·MariaDB "Cannot do an
  operation on a closed statement"로 취소가 실패하고, PostgreSQL은 취소를 보냈지만 둘째 문장(10초)이 끝까지 돌았다. 네 DB 모두 둘째 문장 OK, 약 10초.
  문장 취소는 그 문장 객체에 가므로 다음 문장에 닿지 않는다.
- 문장 사이에 중지하면 가장 안쪽 블록은 세션이다(`JDBCConnectionImpl.cancelBlock` → `JDBCDataSource.cancelCurrentExecution`). 기본은 스레드 인터럽트,
  PostgreSQL은 `cancelQuery`, Oracle은 `connection.cancel()`로 연결 단위다. 세션 블록을 둘째 문장이 도는 동안 취소해 보니 SQL Server·MySQL은 둘째 문장이 끝까지
  돌았고(OK, 약 10초), PostgreSQL("canceling statement due to user request")과 Oracle(ORA-01013)은 둘째 문장이 취소되었다. 지금은 세션 취소가 어느 문장도
  드라이버 호출 안에 없을 때만 가고, 기본은 스레드 인터럽트 대신 그 세션이 연 문장의 `Statement.cancel()`이다([transactions.md](transactions.md) "늦은 취소",
  "결과를 읽는 중의 중지").
- 그러나 실행 반복은 문장마다 모니터를 보고 멈추므로(`SQLQueryExecuteJob.java:355`) 같은 작업의 다음 문장은 시작되지 않고, `JobCanceler`는 작업이 끝났으면
  취소하지 않는다(`finished`). 자연스러운 조작으로는 SQL Server·MySQL에서도, PostgreSQL·Oracle에서도 다음 문장에 닿는 경우를 만들지 못했다.

## 결과를 읽다가 난 오류 (2026-12-06, 앱 변경 286, `chromite/query-manager-fetch-error`)

### 문제

SQL Server는 문장의 오류를 실행 호출이 아니라 결과를 읽을 때 보낼 수 있다(`SELECT 1/0`, 셋째 행의 변환 오류, 49행 뒤의 0 나누기, 같은 배치에서
SELECT 뒤의 `RAISERROR`). 사용자는 메시지 탭에서 오류를 보고 작업도 실패하지만, 쿼리 관리자는 그 실행을 OK로 기록했다. Oracle도 첫 행들을 보낸 뒤의
오류(`CONNECT BY` 50번째 행의 `1/0`)가 같았다.

### 근본 원인과 고친 것

실행 기록은 실행 호출이 끝날 때 닫힌다(`handleStatementExecuteEnd`). 그 뒤에 온 오류가 기록에 닿는 길이 두 군데에서 끊겨 있었다.

1. 행 읽기: `JDBCResultSetImpl.nextRow`가 `handleFetchError`를 알렸지만(고치기 전 `JDBCResultSetImpl.java:195`), `QMMCollectorImpl.handleFetchError`는
   취소 오류가 아니면 아무것도 하지 않았다(고치기 전 `QMMCollectorImpl.java:452`–`:454`).
2. 다음 결과로 넘어가기: `JDBCStatementImpl.nextResults`·`getMoreResults`(고치기 전 `:229`, `:650`, `:695`)는 쿼리 관리자에 아무것도 알리지 않았다.
   SQL Server는 배치에서 첫 결과 뒤 문장의 오류(`RAISERROR`, 8134)를 여기서 던진다.

고친 것(모델 두 번들, `model`·`model.jdbc`):

- `QMMStatementExecuteInfo.setLateError`: 닫힌 실행에 늦게 온 오류를 남긴다. 이미 오류가 있으면 첫 오류를 둔다. 실행 중 오류처럼 `transactional`이 된다
  (`close`와 같은 규칙). 앱이 취소한 표시는 지운다. `QMMConnectionInfo.lateError`가 문장의 실행을 찾아 부른다.
- `QMMCollectorImpl.handleFetchError`와 새 `QMExecutionHandler.handleStatementError`는 같은 `handleErrorAfterExecute`로 간다. 취소 오류는 전처럼
  `execution(statement, error)`(취소로 기록), 그 밖의 오류는 `lateError`. 기록이 바뀌면 UPDATE 이벤트를 보내므로 쿼리 관리자 창의 행이 빨간 오류 행으로 바뀐다.
- `JDBCResultSetImpl.next`가 행 읽기 오류를 알린다(`nextRow`에서 옮김). `nextRow`를 쓰지 않고 JDBC API로 행을 읽는 곳도 같은 기록을 얻는다. 한 번만 알린다.
- `JDBCStatementImpl.getMoreResults`·`getMoreResults(int)`가 오류를 `handleStatementError`로 알린다. `nextResults`는 이 메서드를 거치고,
  `JDBCCallableStatementImpl.nextResults`는 `super`를 부른다.
- 커밋·롤백은 하지 않는다. 기록만 바뀐다. 결과 화면은 그대로다(읽은 행은 남고 오류는 메시지 탭에).

### 바뀐 길에 닿는 호출

쿼리 창(Grid와 Text는 같은 읽기), SQL 스크립트 작업(`SQLScriptProcessor`), 쿼리를 원본으로 하는 내보내기(`SQLQueryDataContainer.readData` → `nextRow`),
결과를 읽는 모든 모델 코드(`JDBCResultSet.next`/`nextRow`), 여러 결과를 넘기는 곳(`SQLBatchErrors`, `SQLQueryExecuteJob`의 `nextResults`).

### 확인 (2026-12-06, 시험 VM, 스크래치 작업 공간, 9432c06f9e 전 / 이 변경 뒤)

사용자가 보는 것은 전후 같다: 읽은 행은 그리드에 남고, 오류는 메시지 탭에, 상태 줄은 "쿼리가 완료되었지만 오류가 있습니다.".

SQL Server 2022 쿼리 창:

| 경우 | 그리드 행 | 메시지 | 기록 (전) | 기록 (뒤) |
|---|---|---|---|---|
| 자동 커밋 `SELECT 1/0` | 0 | 8134 | OK fetched=0 | ERROR 8134 fetched=0 transactional |
| 자동 커밋 `CAST(v AS INT)`, 셋째 행 'x' | 2 | 245 | OK fetched=2 | ERROR 245 fetched=2 |
| 자동 커밋 49행 뒤 `1/(n-n)` | 49 | 8134 | OK fetched=49 | ERROR 8134 fetched=49 |
| 자동 커밋 `SELECT 1` + `RAISERROR(...,16,1)` 한 배치 | 1 | 50000 | OK fetched=1 | ERROR 50000 fetched=1 |
| 수동 커밋 `SELECT 1/0` | 0 | 8134 | OK, 추적 NONE | ERROR, 추적 NONE |
| 수동 커밋 `SET XACT_ABORT ON; INSERT; SELECT 1/0` 한 문장 | 0 | 8134 | OK upd=1, 추적 NONE, `@@TRANCOUNT` 0 | ERROR 8134 upd=1, 추적 NONE, `@@TRANCOUNT` 0 |
| 수동 커밋 읽기 뒤 49행 뒤 오류 | 49 | 8134 | 둘 다 OK, 추적 NONE(서버 EMPTY) | 읽기 OK, 실패 ERROR fetched=49, 추적 NONE(서버 EMPTY) |

SQL Server SQL 스크립트 작업(세션 자동 커밋): `SET XACT_ABORT ON; INSERT; SELECT 1/0`은 전후 모두 작업 실패(로그에 8134). 기록은 `SELECT 1/0`이
OK에서 ERROR 8134로. 49행 뒤 오류(결과 덤프)는 OK fetched=49에서 ERROR 8134 fetched=49로.

다른 DB:

| DB | 경우 | 기록 (전) | 기록 (뒤) |
|---|---|---|---|
| Oracle 26ai | `SELECT 1/0 FROM DUAL` | ERROR ORA-01476 (실행 때 옴) | 같음 |
| Oracle 26ai | `CONNECT BY` 50번째 행부터 `1/0`, 그리드 30행 | OK fetched=30 | ERROR ORA-01476 fetched=30 |
| Oracle 26ai | 수동 커밋 읽기 뒤 같은 쿼리 | OK, 추적 NONE | ERROR fetched=30, 추적 NONE |
| PostgreSQL 17 | `SELECT 1/0`, 함수가 5000번째 값에서 오류, 수동 커밋, `DECLARE` 뒤 `FETCH` | ERROR (실행 때 옴) | 같음 |
| MySQL 8.4, MariaDB 11.8 | 함수가 5000번째 행에서 `SIGNAL`, 자동·수동 커밋 | ERROR 1644 (실행 때 옴) | 같음 |

PostgreSQL·MySQL·MariaDB 드라이버는 이 오류를 실행 호출에서 던지므로 처음부터 ERROR였고 바뀌지 않았다.

### 트랜잭션 확인에 주는 영향

- 작업이 끝나면 추적기는 서버에 묻고 그 답이 상태를 정한다. 시험한 경우에서는 OK로 잘못 남은 실패가 열린 트랜잭션이나 이미 롤백된 트랜잭션을 가리지
  않았다. SQL Server `XACT_ABORT`가 롤백한 W6도 전후 모두 NONE이었다.
- 기록이 쓰이는 곳은 작업이 도는 동안의 대기 상태, 서버가 HOLDING이고 읽기만 했다고 할 때의 readOnly 판단(`StatementCounts`의 갱신 수),
  쿼리 관리자만 보는 `QMUtils.isTransactionActive`다. 뒤에는 읽다가 실패한 문장도 실행 때 실패한 문장처럼 `transactional`이다. SQL Server 수동 커밋
  읽기 뒤 실패에서 갱신 수가 0에서 1이 되었고, 서버가 EMPTY라 상태는 NONE 그대로다. 갱신 수가 늘면 앱이 묻는 쪽(커밋/롤백/취소)으로만 가고
  저절로 커밋·롤백하지 않는다.

### 확인하지 못한 것

- 쿼리를 원본으로 하는 내보내기는 실행하지 않았다. 같은 `nextRow` → `next` 길이라는 코드 근거만 있다.
- SQL 로그 파일(`QMLogFileWriter`)은 기본값이 꺼져 있어 보지 못했다. 이 파일은 실행 기록을 END 이벤트에서만 쓰므로(`QMLogFileWriter.java:186`),
  늦은 오류가 END 묶음이 파일에 쓰이기 전에 오면 오류로, 그 뒤에 오면 "SUCCESS"로 남을 수 있다(전에도 결과를 읽다가 온 취소가 같았다). 바꾸지 않았다.
- 수동 커밋 세션으로 도는 스크립트 작업은 만들지 못했다(기본 커밋 방식을 바꿔도 이미 연결된 세션에는 닿지 않음).

### 같은 영역, 바꾸지 않은 곳 (보고만)

- 수동 커밋 SQL Server에서 `XACT_ABORT`로 서버가 롤백한 뒤, 입력한 `ROLLBACK`이 3903으로 실패하면 쿼리 관리자의 트랜잭션이 끝나지 않는다. 그러면
  자동 커밋으로 바꿀 때 `@@TRANCOUNT`가 0인데도 "커밋하지 않은 트랜잭션이 있습니다" 대화상자가 뜬다(`QMUtils.isTransactionActive`는 쿼리 관리자만 봄).
  전후 같다. 2026-12-08(앱 변경 289)에 고침: `isTransactionActive`가 DB의 "없음" 답을 따른다. 쿼리 관리자 창과 트랜잭션 로그의 행은 그대로 실패한 문장을
  보인다([transactions.md](transactions.md) "기록과 서버가 다를 때").

### 기록을 끈 세션 (2026-12-08, 앱 변경 306)

- 기록을 끈 세션(`DBCSession.enableLogging(false)`: 데이터 적재의 기본값, 무효화한 연결의 롤백, 비밀번호 바꾸기 등)의 문장·커밋·롤백은 이 창에 보이지
  않는다. 2026-12-08부터 그 세션의 커밋·롤백이 성공하면 `QMUtils.handleUnloggedTransactionEnd`가 문맥의 기록(`QMMConnectionInfo.commit/rollback`)을
  끝내고 추적기에 알린다. 이벤트(`tryFireMetaEvent`)를 내지 않으므로 이 창·SQL 로그 파일에 행이 생기지 않고, 처리기 목록을 거치지 않으므로 스마트 커밋도
  듣지 않는다. 트랜잭션 로그에는 끝난 트랜잭션의 문장이 더는 지금 트랜잭션으로 보이지 않는다. 실패하면 기록은 그대로 두고, 실패한 호출의 스레드가
  DB에 한 번 물어 추적기의 답을 고친다(`QMUtils.handleTransactionEndFailure`, 이 창에는 행이 생기지 않음).

### 실패한 커밋과 중단된 트랜잭션 (2026-12-08, 앱 변경 287)

- 커밋·롤백 이벤트는 호출이 성공한 뒤에만 낸다. 전에는 `JDBCExecutionContext.commit/rollback`이 `finally`에서 알려, 실패한 커밋(지연 제약 위반)이
  "transaction END committed=true"로 이 창에 남았다. 이제 실패하면 그 스레드가 DB에 묻고, 서버가 트랜잭션을 롤백했으면 롤백(committed=false)을 낸다.
  남았거나 답이 없으면 이벤트가 없다(트랜잭션은 열린 채).
- PostgreSQL 중단된 트랜잭션: 앱이 보내는 커밋은 보내지 않으므로 이벤트가 없다. 입력한 `COMMIT`·`END`는 문장 행(성공) 뒤에 롤백 이벤트가 한 번 나오고,
  쿼리 창의 메시지 탭에 "An earlier error had aborted the transaction: the database rolled it back. Nothing was committed."가 붙는다
  ([transactions.md](transactions.md) "기록과 서버가 다를 때"의 "287").
- 남은 것(보고만): 취소한 저장의 문장이 `ERROR 0`으로 기록·집계되는 것, 서버가 끝낸 트랜잭션의 로그 행이 "없음" 요약 아래 보이는 것.
- 세이브포인트까지의 롤백은 쿼리 관리자 기록에서 트랜잭션을 닫지 않는다(`QMMTransactionInfo.rollback`, 앱 변경 302). 전에는 수집기가 세이브포인트를 기록하지
  않아 트랜잭션 전체를 "롤백됨"으로 닫았다.
- 앱 변경 282에서 실행한 SQL 스크립트 작업은 세션의 자동 커밋을 그대로 써서 `INSERT`를 커밋했다(설계대로이지만 실패한 작업의 앞 문장이 남는다).

### 입력한 COMMIT·ROLLBACK을 드라이버가 뒤따라 거절할 때 (2026-12-10, 앱 변경 313)

- 수동 커밋 SQLite 쿼리 창에서 입력한 `COMMIT`·`ROLLBACK`이 성공하면 문장 행(성공) 뒤에 트랜잭션 끝 행이 하나 나온다(committed=true / false). 전에는
  뒤따르는 드라이버의 커밋·롤백이 거절되어 끝 행이 없고 트랜잭션이 열린 채였다. 다른 DB의 행은 전과 같다
  ([transactions.md](transactions.md) "드라이버가 뒤따르는 커밋·롤백을 거절할 때").

## 정렬과 목록에서 빼기 (2026-12-15, 앱 변경 356, `chromite/port-query-manager-sort-delete`)

SWT Query Manager 보기(`QueryLogViewer`)에 있던 열 머리글 정렬과 행 지우기(Delete)를 옮겼다(swt-parity A-C6, B-S26).

### 정렬

- 앱의 다른 표(`ObjectListTable`, `AdminGridTable`, `AgentErrorLogPanel` 등)와 같은 Swing 행 정렬기다. 머리글을 누를 때마다 오름차순·내림차순이 바뀌고
  (세 번째 누름은 다시 오름차순, 다른 표와 같음), 머리글에 화살표가 보인다. 다른 열을 누르면 그 열이 첫째 기준이 되고 앞 기준은 다음 기준으로 남는다.
- 모델은 늘 새 행이 위인 목록이고 보기만 정렬한다(`QueryManagerPanel.ListSorter`). 알림이 올 때마다 목록 전체를 다시 넣으므로(`refilter`) 정렬한 채
  새 행이 오거나 실행 중인 행이 끝나면 정렬한 자리로 간다. 고른 행은 행 객체로 다시 고른다(보기 번호가 아님).
- 비교: 글자 열(연결, 세션, 종류, SQL, 결과, 트랜잭션)은 보이는 글자를 대소문자 무시로. 시각·걸린 시간·행 열은 값으로 비교한다. 보이는 글자로는
  날짜 없는 시각이 날을 넘기면 어긋나고, 글자 순서로는 "13s"가 "9s"보다, "12 read"가 "9 read"보다 앞서기 때문이다(SWT도 시각·걸린 시간은 값). 걸린 시간·행이
  비어 있는 행(실행 중, 연결 행)은 어느 방향이든 아래다(`AdminGridTable`의 빈 값과 같은 규칙). 같은 값끼리는 처음 순서(새 행이 위)를 지킨다.
- SQL 열의 글자(한 줄로 줄이고 자른 것)는 행마다 한 번 만들어 둔다(`Row.getStatementCell`). 정렬은 비교마다 열 글자를 읽고, 알림마다 다시 정렬하므로
  1만 행에서 비교마다 정규식을 돌리지 않으려는 것이다.

### 보기 번호로 행을 읽는 곳

정렬하면 보기의 행 번호와 모델의 행 번호가 다르다. 행 번호로 행을 읽는 곳을 모두 보았다.

| 곳 | 정렬한 뒤 |
|---|---|
| 고른 행(`getSelectedRows`): 미리 보기, 오른쪽 클릭 메뉴와 도구 막대의 켜짐, 트랜잭션 보기, 목록에서 빼기 | 보기 번호를 모델 번호로 바꿔 읽음 |
| 열기·복사(Ctrl+C, Edit &gt; Copy, 문장 복사, 쿼리 창에서 열기, 두 번 누르기)의 문장 순서 | 정렬과 상관없이 실행한 순서(모델 순서의 거꾸로) |
| 행 그리기(오류 색, 실행 중 굵게, 흐린 색, 도구 설명) | 보기 번호를 모델 번호로 바꿔 읽음 |
| 거르기 뒤 선택 되살리기(`refilter`) | 모델 번호를 보기 번호로 바꿔 고름 |
| 오른쪽 클릭이 행을 고르기, 두 번 누르기의 행 확인 | 보기 번호 그대로(표의 선택이 보기 번호) |
| 찾기 칸, 연결 필터, 보일 항목, 트랜잭션 보기 | 표 모델을 다시 만드는 거르기라 번호를 쓰지 않음 |

### 목록에서 빼기가 빼는 것

- 이 창의 행은 쿼리 관리자가 메모리에 둔 기록 객체(`QMMStatementExecuteInfo`, `QMMTransactionInfo`, `QMMTransactionSavepointInfo`,
  `QMMConnectionInfo`)의 마지막 이벤트를 가리키는 이 창만의 목록이다(`rows`, `rowsByKey`). 저장된 기록이 아니다.
- 빼기는 그 목록에서만 행을 뺀다. 쿼리 관리자의 기록(다른 창이 처음 열 때 읽는 기록, 트랜잭션 로그), SQL 로그 파일, 쿼리 창의 쿼리 기록,
  트랜잭션, 실행 중인 문장, 서버에는 닿지 않는다. 문장도 보내지 않는다.
- 뺀 행의 열쇠를 기억해(`removedKeys`) 그 객체에 알림이 더 와도(늦은 오류, 결과 읽기 시작) 다시 나오지 않는다. 지우기는 기억도 비운다(지운 시각이
  그 행들을 막는다). 앱을 다시 시작하면 처음처럼 빈 목록이다.
- 연결 필터 목록은 그대로 둔다(1만 행 한계로 오래된 행을 버릴 때와 같음).

### 실행 중인 문장과 열린 트랜잭션

- 고른 행 가운데 하나라도 실행 중이거나(결과 열 "실행 중", 결과를 읽는 중 포함) 그 트랜잭션이 아직 열려 있으면(트랜잭션 열 "열림") 빼기가 꺼진다
  (오른쪽 클릭 메뉴에서 회색, Delete 키는 아무것도 하지 않음, 도구 설명이 이유를 말함). 일부만 빼지 않는다.
- 이유: 이 창은 끝나지 않은 일과 열린 트랜잭션을 한곳에서 보는 곳이다. 뺀 행은 돌아오지 않으므로, 실행 중인 문장을 빼면 끝난 뒤의 결과(오류 포함)가
  이 창에서 사라지고, 열린 트랜잭션의 문장을 빼면 커밋하지 않은 일이 보이지 않게 된다(사용자 규칙: 열린 트랜잭션은 숨기지 않는다).
  문장이 끝나거나 트랜잭션을 커밋·롤백하면 그 행은 뺄 수 있다.
- 지우기(Clear)는 전처럼 모든 행을 비운다(아래 "같은 영역, 바꾸지 않은 곳").

### 확인 (2026-12-15)

앱 하나(scratch 작업 공간·설정·`CHROMITE_DATA`)를 영어와 한국어로 띄우고, 같은 프로세스 안에서 Swing 객체로만 조작했다(머리글 누르기는 머리글에 보낸
마우스 이벤트, Delete는 표의 키 바인딩, 복사는 표의 전송 처리기와 앱 밖으로 나가지 않는 클립보드 객체). 밝은 테마와 어두운 테마.

| 확인 | 결과 |
|---|---|
| SQLite(앱에 든 드라이버, 수동 커밋) 문장 여섯과 커밋, 실패한 문장 | 시각 오름차순·내림차순, 걸린 시간(0.001s … 13s, 값 순서), SQL(대소문자 무시) 정렬, 머리글 화살표 |
| 걸린 시간 세 번째 누름 | 다시 오름차순(다른 표와 같음) |
| SQL 정렬 중 두 행을 고르고 복사 | 실행한 순서(INSERT 뒤 SELECT) |
| SQL 정렬 중 새 실행 | 정렬한 자리(`SELECT 'aaa…'`)에 들어가고 두 행의 선택이 그대로 |
| 정렬 중 실패한 문장에 Delete | 그 행만 빠짐. 같은 연결에 새 실행이 와도 뺀 행은 돌아오지 않음 |
| 정렬 중 두 행 고르고 쿼리 창에서 열기 | 새 쿼리 창에 오래된 문장 먼저, 실행 안 함 |
| 정렬 중 트랜잭션 보기, 찾기 칸 | 고른 행의 트랜잭션, 찾은 행만. 정렬 유지 |
| SQLite 열린 트랜잭션(INSERT, 커밋 전)의 행 | 목록에서 빼기 꺼짐, Delete 무시, 행 그대로. 커밋 뒤 켜짐 |
| PostgreSQL 수동 커밋 INSERT(열린 트랜잭션) | 빼기 꺼짐. 다른 세션에서 커밋된 행 0, 서버 세션 `idle in transaction` 그대로. 롤백한 뒤에야 빠짐 |
| PostgreSQL `pg_sleep` 실행 중, 걸린 시간 내림차순 | 실행 중인 행(굵게)이 맨 아래, 빼기 꺼짐, Delete 무시. 끝나면 정렬한 자리로 가고 뺄 수 있음 |
| PostgreSQL 자동 커밋 실패한 문장 + 열린 트랜잭션의 행을 함께 고름 | 빼기 꺼짐(둘 다 남음). 실패한 문장만 고르면 빠짐 |
| 한국어 | "목록에서 빼기"와 Delete, 도구 설명. 지우기는 전처럼 모두 비우고 그 뒤 실행만 다시 쌓임 |

확인하지 못한 것: 1만 행에서 정렬한 채 메타데이터 읽기를 켰을 때의 속도(시험한 목록은 수십 행), macOS의 Delete 키(Backspace 자리), 다른 DB(쿼리 관리자는
모델 공통이라 같은 코드다).

### 같은 영역, 바꾸지 않은 곳 (보고만)

- 지우기(Clear)는 실행 중인 문장과 열린 트랜잭션의 행까지 비우고, 지운 시각보다 먼저 시작한 문장은 끝나도 다시 나오지 않는다(위 설계, 전과 같음).
  목록에서 빼기와 같은 기준을 지우기에도 둘지는 따로 정할 일이다.

## 열기와 복사의 문장 끝 (2026-12-20, 결함 519, `chromite/defect-519-driver-ddl-delimiter`)

둘 이상의 문장을 이을 때 "문장이 `;`로 끝나지 않으면 붙인다"였다. 사용자가 실행한 문장은 주석으로 끝날 수 있다(`SELECT 1 -- 메모`). 그러면 `;`가
주석 안에 들어가 쿼리 창의 구문 분석기가 그 문장과 다음 문장을 하나로 읽었다. `;` 뒤에 주석이 있는 문장(`SELECT 3; -- 메모`)에는 주석 끝에 `;`가
하나 더 붙었다.

이제 DDL 생성기와 같은 규칙(`SQLUtils.getStatementEnd`, [table-ddl-read-errors.md](table-ddl-read-errors.md) "끝의 구분자")을 쓴다. 주석과 따옴표는
문장을 실행한 연결의 방언으로 읽는다(`SqlEditCommands.getDialect`, 지운 연결이면 기본 방언). 문장 하나만 고르면 전처럼 실행한 글 그대로다.

확인(앱 안 테스트 에이전트, 열기만, 복사는 같은 메서드의 글이라 실행하지 않음): PostgreSQL 네 문장(`SELECT 1 AS a -- 메모`, `SELECT 2 AS b`,
`SELECT 3 AS c; -- 메모`, `SELECT 4 AS d`)을 열면 고치기 전 구문 분석기가 세 문장으로, 고친 뒤 네 문장으로 나눴다. Oracle 두 문장(첫 문장이 주석으로
끝남)은 한 문장에서 두 문장이 되었다. 주석으로 끝나지 않는 문장 뒤의 `;`는 전과 같다.

## 남은 일

- 모든 칸 복사(SWT Copy All Fields).

## 변경 이력

- 2026-11-08 최초 작성(`chromite/query-manager-view`): Query Manager 도구 창, Options > Logs의 기록할 것·쿼리 종류를 로그 파일과 상관없이 켜 둠.
- 2026-11-17 오른쪽 클릭 메뉴는 고른 행에 해당하는 명령만(열기·복사는 문장이 있을 때, 트랜잭션 보기는 트랜잭션이 있는 행 하나일 때). 도구 막대의 켜짐은 그대로
  (앱 변경 #141, `chromite/small-menus-applicable`).
- 2026-11-25 "앱이 취소한 읽기": 앱이 더는 필요 없어 취소한 Properties 창의 읽기를 사용자의 취소 오류 대신 "취소됨"으로 기록·표시(`AbstractJob.cancelUnneeded`,
  `QMMStatementExecuteInfo.isCanceledByApplication`, `chromite/properties-read-once`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 쿼리 관리자 기록
  (취소된 실행), SQL 로그 파일, 트랜잭션 로그의 결과 열, Properties 창의 읽기 취소.
- 2026-12-06 "이미 취소된 모니터의 문장"(앱 변경 269, `chromite/query-manager-records`): 실행이 시작되기 전부터 취소되어 있던 모니터의 문장은 성공했으면 취소로
  기록하지 않음(`QMMConnectionInfo.isExecutionCanceled`, `QMMStatementExecuteInfo.isStartedOnCanceledMonitor`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 모든 DB의 쿼리 관리자 기록(취소된 실행), SQL 로그 파일, 트랜잭션 로그의 결과 열, 중지한 작업의 모니터로 이어 실행하는 읽기.
- 2026-12-06 "결과를 읽다가 난 오류"(앱 변경 286, `chromite/query-manager-fetch-error`): 실행이 끝난 뒤 행을 읽거나 다음 결과로 넘어가다가 온 문장의
  오류를 그 실행의 오류로 기록(`QMMStatementExecuteInfo.setLateError`, `QMExecutionHandler.handleStatementError`, `JDBCResultSetImpl.next`,
  `JDBCStatementImpl.getMoreResults`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 관리자 창과 트랜잭션 로그의 결과,
  SQL 로그 파일, 트랜잭션 확인의 갱신 수(`StatementCounts`, `QMUtils.isTransactionActive`), 여러 결과를 넘기는 SQL Server 배치·프로시저 호출.
- 2026-12-08 "기록을 끈 세션"(앱 변경 302·306, `chromite/transaction-record-follows-server`): 기록을 끈 세션의 커밋·롤백을 이벤트 없이 기록·추적기에 반영,
  세이브포인트까지의 롤백이 트랜잭션을 닫지 않음, "보고만"의 3903 항목을 고침(앱 변경 289). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 관리자 창의
  트랜잭션 행, 트랜잭션 로그(지난 트랜잭션 포함), 데이터 적재, 표 저장의 세이브포인트 롤백, 스마트 커밋.
- 2026-12-08 "기록을 끈 세션" 검토 뒤: 그 세션의 커밋·롤백이 실패하면 실패한 호출의 스레드가 DB에 한 번 묻는다(앱 변경 306). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 데이터 적재의 실패한 커밋·롤백, 무효화한 연결의 롤백, 상태 줄과 닫기·끊기·종료 질문.
- 2026-12-08 "실패한 커밋과 중단된 트랜잭션"(앱 변경 287): 성공한 커밋·롤백만 이벤트를 내고, 실패하면 DB에 물어 롤백을 낸다. PostgreSQL 중단된 트랜잭션의
  입력한 COMMIT·END는 롤백 이벤트. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 커밋·롤백 이벤트 행, 스마트 커밋, 트랜잭션 로그, 상태 줄.
- 2026-12-10 "입력한 COMMIT·ROLLBACK을 드라이버가 뒤따라 거절할 때"(앱 변경 313, `chromite/typed-transaction-end-driver-refuses`): SQLite에서 입력한
  COMMIT·ROLLBACK 뒤의 트랜잭션 끝 행. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창의 수동 커밋 COMMIT·ROLLBACK 문장 뒤 이벤트 행, 스마트 커밋,
  트랜잭션 로그, 상태 줄.
- 2026-12-12 문장 사이의 중지: 세션 취소의 지금 동작을 적음(앱 변경 328, transactions.md "결과를 읽는 중의 중지").
- 2026-12-15 "정렬과 목록에서 빼기"(앱 변경 356, `chromite/port-query-manager-sort-delete`): 열 머리글 정렬, 고른 행을 목록에서 빼기(Delete, 실행 중·열린
  트랜잭션의 행은 빼지 않음). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이 창의 미리 보기·열기·복사·트랜잭션 보기·찾기·지우기, 행 색과 도구 설명.
- 2026-12-20 "열기와 복사의 문장 끝"(결함 519, `chromite/defect-519-driver-ddl-delimiter`): 주석으로 끝나는 문장의 `;`를 주석 다음 줄에, `;` 뒤에 주석이
  있는 문장에는 붙이지 않음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이 창의 쿼리 창에서 열기와 문장 복사(둘 이상의 문장).
- 2026-12-26 "열 때의 DB"(작업 735, `chromite/task-735-history-database`): 쿼리 창에서 연 문장이 기록의 DB·스키마에서 돎. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 답이 오지 않은 커밋을 롤백이 아니라 "커밋(응답 없음)"으로 보임(작업 803, [transactions.md](transactions.md) "답이 오지 않은 커밋"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이 창과 트랜잭션 로그의
  트랜잭션 끝
