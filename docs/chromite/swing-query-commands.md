# Swing 쿼리 창 문장 명령, `@set` 변수 유지, `@include`, DDL 뒤 탐색기 갱신

## 목적

SWT SQL 편집기에는 F5(스크립트 실행) 말고도 커서 위치 문장 실행(Ctrl+Enter), 커서부터 실행, 행 수 세기, 식 계산, 이전·다음 문장 이동,
현재 쿼리 복사, 편집기 단위로 남는 `@set` 변수와 변수 패널, 다른 스크립트 파일을 실행하는 `@include`(MySQL `SOURCE`),
DDL 뒤 탐색기 갱신이 있었다. Swing 쿼리 창에는 이것들이 없거나 일부만 있었다(대조 감사 B-S2, S4, S5, S10, S11, S40, D-M19).

이 문서는 그 명령들을 Swing 쿼리 창에 옮긴 설계를 적는다.

## 동작

### Query 메뉴

| 메뉴 | 단축키 | 동작 |
|---|---|---|
| Execute Current Statement | Ctrl+Enter | 커서 위치의 문장을 실행한다. 선택이 있으면 선택한 글자를 한 문장으로 실행한다(SWT와 같음). 커서 위치가 `@set` 등 명령이면 그 명령을 실행한다 |
| Execute from Cursor | Alt+P | 커서가 있는 문장의 시작부터 끝까지 F5처럼 실행한다(`GO` 배치 포함) |
| Count Rows | 없음 | 커서 위치 문장을 `SELECT COUNT(*) FROM (…)`로 바꿔 실행한다(ORDER BY는 뺀다, 모델 `SQLQueryTransformerCount`) |
| Evaluate Expression | Ctrl+Alt+' | 선택한 식(없으면 커서 위치 문장)을 `SELECT 식 [FROM dual]`로 실행한다(모델 `SQLQueryTransformerExpression`) |
| Previous Statement / Next Statement | Alt+PageUp / Alt+PageDown | 앞·뒤 문장을 선택한다 |
| Copy Current Statement | 없음 | 커서 위치 문장(또는 선택)을 편집기에 있는 그대로 클립보드에 복사한다 |
| Query Designer | 없음 | 커서 위치 문장(또는 선택)이 SELECT이면 [쿼리 디자이너](query-designer.md)로 연다. 편집기의 오른쪽 클릭 메뉴에도 있다 |
| Variables… | 없음 | 이 쿼리 창이 기억하는 `@set` 변수를 보고, 값을 고치고, 지운다 |

- 실행 명령은 F5와 같은 경로다: 실행 제한, 결과 표 변경 버리기 확인, 위험한 문 확인(WHERE 없는 UPDATE/DELETE, TRUNCATE, DROP),
  매개변수 묻기, 결과·Messages·Terminal 탭, 실제 계획, 쿼리 기록이 모두 같다.
- 커서 위치에 문장이 없으면 "There is no statement at the cursor."로 끝난다. 행 수·식에서 커서 위치가 `@set` 같은 명령이면
  "The text at the cursor is a script command, not a query."로 끝난다.
- 연결이 되어 있지 않으면 실행 명령은 F5처럼 먼저 연결한다. 실행하지 않는 명령(이전·다음, 복사)은 연결되어 있으면 그 방언으로, 아니면
  표준 SQL로 문장을 찾는다.

### 단축키는 쿼리 창 안에서만

- F5와 Alt+X(Execute), Ctrl+Enter, Alt+P, Ctrl+Alt+', Ctrl+L(예상 계획), Alt+PageUp/PageDown은 키보드 초점이 활성 쿼리 창의 편집기나
  결과(결과 탭: Results, Messages, Execution plan, Terminal)에 있을 때만 동작한다. 다른 곳(Chromite Agent 입력, Query Library,
  Object Explorer와 그 빠른 필터, 대화상자 등)에 초점이 있으면 아무것도 하지 않는다.
- 메뉴 항목을 누르거나(마우스, 메뉴를 열고 Enter) SQL Editor 도구 막대 단추를 누르면 초점과 관계없이 동작한다.

### `@set` 변수 유지

- 한 실행에서 `@set name = value`로 정한 변수는 같은 쿼리 창의 다음 실행에도 남는다. `${name}`, `:name`으로 쓴다.
- 창을 닫으면 사라진다. 연결을 바꿔도 남는다.
- Query > Variables…에서 이름과 값을 보고, 값 칸을 고치고(다음 실행부터 쓰임), Remove / Remove All로 지운다. 실행 중에는 열리지 않는다.

### `@include`

- `@include file.sql`(MySQL·MariaDB는 `SOURCE file.sql`도)은 그 파일의 문장을 같은 세션, 같은 트랜잭션에서 그 자리에서 실행한다.
  포함한 파일 안의 `@set`, `@include`, 매개변수, `GO` 배치도 쓸 수 있다.
- 파일의 줄바꿈은 그대로 둔다. 문자열, 따옴표 이름, 여러 줄 주석 밖에 홀로 쓴 CR만 LF로 실행한다. 쿼리 창이 파일을 열 때와 같아서, 같은 파일은 창에서 실행하든 포함하든
  같은 문장, 같은 값, 같은 줄 번호가 된다(`SQLCommandInclude`, `SqlFileContent`, [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "줄바꿈").
- 상대 경로는 그 명령이 있는 스크립트 파일의 폴더 기준이다. 쿼리 창의 문장은 창의 파일 폴더, 포함한 파일 안의 `@include`는 그 파일의 폴더.
  저장하지 않은 쿼리 창에서 상대 경로를 쓰면 "needs a saved script" 오류다(절대 경로는 된다). SQL 스크립트 작업도 같다: 작업의 스크립트마다 그 파일의
  폴더에서 시작하고, 프로젝트 안의 파일도 그렇다(`SQLScriptExecuteHandler.ScriptFile`). 원격 파일 시스템의 스크립트만 기준 폴더가 없다.
- 파일 이름의 `${var}`는 변수로 바꾸고, `'…'`, `"…"`, 방언의 식별자 따옴표로 감싼 이름은 벗긴다.
- 파일이 없으면 `File '…' not found` 오류로 그 자리에서 멈춘다. 오류 처리 설정이 "건너뛰고 계속"이어도 다음 문장으로 가지 않는다: 그 설정은 서버가 오류를 낸 문장만
  건너뛴다(포함한 파일 안의 문장도).
- 포함 고리(스크립트가 자기 자신이나 자기를 포함한 파일을 다시 포함)는 `Include loop: a.sql > b.sql > a.sql`로 거절한다.
  같은 파일인지는 실제 파일로 비교한다(`./a.sql`, 대소문자, 기호 링크가 달라도 같은 파일).
- 포함한 파일의 위험한 문은 끼우기 전에 묻는다(목록 줄 앞에 파일 이름: `danger.sql, Line 2: DELETE without a WHERE clause`). Cancel이 기본이다.
- 포함한 파일 문장의 오류는 그 파일의 줄로 보인다: `Msg 0, State 42P01, File err.sql, Line 3, Column 15`.
  SQL 스크립트 작업의 실패 글도 포함한 파일과 줄을 작업의 스크립트 앞에 쓴다: `까닭 (파일 …/err.sql, 줄 3) (…/main.sql)`. 거절(읽기 전용, 쓰기 허용 시간, 값이 없는
  매개변수)과 포함한 파일 안의 실패한 명령(없는 파일, 포함 고리)도 같고, 여러 겹이면 가장 안쪽 파일이다. 줄은 쿼리 창과 같은 곳(`SQLErrorPosition`)에서 구한다. 작업의
  기록에는 파일로 가는 링크가 없고 다른 폴더에 이름이 같은 파일이 있을 수 있어 전체 경로를 쓴다. "첫 오류에서 멈춤"을 끄면 무시한 오류마다 작업 로그에 같은 자리를 쓴다.
- 읽기 전용 연결이나 쓰기 허용 시간 밖에서 포함한 파일에 쓰는 문장이 있으면 파일의 문장을 하나도 보내지 않고 실행이 오류로 멈춘다:
  "w.sql, 읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다." "사용자가 쿼리를 취소했습니다."는 위험한 문 질문에서 취소했을 때만 나온다.

### DDL 뒤 탐색기 갱신

- 쿼리 창에서 CREATE / ALTER / DROP / RENAME이 성공하면 실행이 끝난 뒤 Object Explorer가 바뀐 개체의 스키마(또는 DB, 연결)를 다시 읽는다.
  F5로 새로 고칠 필요가 없다.
- 색인의 종류(SQL Server `CLUSTERED`, `NONCLUSTERED`, `COLUMNSTORE`, `FULLTEXT`, `SPATIAL`, `PRIMARY XML`, Oracle `BITMAP`), PostgreSQL의 `CONCURRENTLY`와 이름 없는 색인(`CREATE INDEX ON t`)도 읽는다(작업 1415). MySQL과 MariaDB에서 `USING`을 테이블 앞에 쓴 것(`CREATE INDEX i USING btree ON t`)도 읽는다(작업 1423).
  이름 없는 색인은 테이블이 바뀐 것으로 본다.
- 수동 커밋 세션이면 커밋하거나 롤백해 트랜잭션이 끝난 뒤 다시 읽는다(커밋 전 DDL은 탐색기의 메타데이터 세션에서 보이지 않는다).
- 탐색기에서 아직 펼치지 않은 가지는 서버를 부르지 않고 모델 캐시만 비운다. 펼칠 때 새로 읽는다.
- 두 부분 이름(`a.t`)의 `a`는 엔진의 이름 구조로 읽는다. SQL Server·PostgreSQL·Oracle에서는 스키마, MySQL/MariaDB에서는 DB다
  (아래 "두 부분 이름 (#108)"). 그래서 SQL Server의 `CREATE TABLE dbo.t`는 `dbo` 스키마만 다시 읽는다.
- 연결 전체를 다시 읽어도(`CREATE DATABASE`, `DROP DATABASE`, 갈래를 모르는 개체의 DDL) 다른 쿼리 창의 세션과 트랜잭션은 그대로다. 2026-11-13 전에는
  PostgreSQL에서 연결의 세션이 모두 닫혀 다른 창의 트랜잭션이 묻지 않고 롤백되었다([connection-lifecycle.md](connection-lifecycle.md) "연결 새로 고침과 세션").
- 연결 전체를 다시 읽으면 Object Explorer의 펼쳐 둔 폴더(Databases, Schemas)도 바로 바뀐다. `CREATE USER`도 연결 전체를 다시 읽는다(아래
  "연결 전체를 다시 읽은 뒤의 탐색기 (#111)").
- 프로시저·함수의 `CREATE`/`ALTER`는 본문을 문법이 읽지 못해도 머리의 이름으로 그 스키마를 다시 읽는다. 패키지·형식·Altibase 타입세트·트리거도 같다.
  그래서 DDL 보기의 글을 쿼리 창에 붙여 고쳐 실행한 뒤 다시 연 DDL 보기·Script as·Modify가 새 정의를 보인다(아래 "저장 루틴 DDL 뒤 (앱 변경 181)").
- 이름 바꾸기 문장도 같다: `ALTER TABLE … RENAME TO`(PostgreSQL·Oracle·MySQL/MariaDB, `RENAME COLUMN|CONSTRAINT|INDEX|KEY` 포함), `ALTER VIEW|INDEX|SEQUENCE … RENAME TO`,
  `RENAME TABLE`, Oracle·Altibase `RENAME a TO b`, SQL Server `EXEC sp_rename`(열·인덱스 형식 포함)·`sp_renamedb`. 이름이 가리키는 스키마를 다시 읽으므로
  Object Explorer와 열어 둔 Object Details·테이블 디자이너·ER 다이어그램이 새 이름을 따른다(아래 "이름 바꾸기 문장 뒤 (결함 598)").

## 구조

| 위치 | 역할 |
|---|---|
| `model.sql` `commands.SQLCommandInclude` (다시 만듦) | `@include`·`SOURCE` 처리기: 파일 찾기(상대 경로, 변수, 따옴표), 포함 고리 거절, 읽기(쿼리 창과 같은 규칙, [script-file-charset.md](script-file-charset.md)), 연결 방언으로 나누기(`SQLScriptBatches`), 포함 파일의 스크립트 문맥 만들기 |
| `model.sql` `SQLIncludedScript` (새로 만듦) | 포함한 파일의 문장, 글, 실제 경로, 스크립트 문맥. `SQLScript`를 상속해 `SQLControlResult.transform`으로 돌려준다 |
| `model.sql` `exec.SQLQueryExecuteJob` | 포함한 문장을 남은 문장 앞에 끼워 같은 루프로 실행, 문장마다 그 파일의 스크립트 문맥, `getCurrentScriptContext`, 다시 실행하면 처음 문장부터 |
| `model.sql` `exec.SQLQueryExecuteHandler` | `confirmIncludedScript`: 끼우기 전에 프런트엔드가 검사(기본 true). false는 사용자의 취소, 거절은 예외 |
| `model.sql` `exec.SQLScriptProcessor` | 작업(Task)의 스크립트 실행도 포함한 문장을 그 파일의 문맥으로 실행 |
| `model.sql` `SQLScriptContext` | `getParametersProvider`: 포함 파일 문맥에도 같은 매개변수 제공자 |
| `model.sql` `plugin.xml`, `ext.mysql` `plugin.xml` | `sqlCommand` 확장 `include`, `mysql.source` |
| `ui.swing` `SqlQueryCommands` (새로 만듦) | 실행 방식(`ExecuteMode`)별 문장 찾기(준비 Job), 커서 위치 문장, 이전·다음 선택 |
| `ui.swing` `SqlEditorPanel` | `execute(ExecuteMode)`, 창의 변수 문맥(`windowVariables`), 실행 문맥에 창의 파일, 포함 파일 검사와 오류 줄, 복사·이동·변수 명령, DDL 수집과 갱신 시점, 편집기의 Ctrl+Enter 풀기 |
| `ui.swing` `SqlMetadataRefresh` (새로 만듦) | 성공한 문장의 바뀐 개체 그릇 모으기(DDL 문법이 아닌 `sp_rename`·종류 없는 `RENAME`은 글에서 읽음), 트랜잭션이 끝난 뒤 탐색기 노드 다시 읽기 |
| `model.lsm` `SQLStandardParser.g4` | `alterTableAction`의 `renameTableAction`: `ALTER TABLE`의 표 자체·제약·인덱스 이름 바꾸기 |
| `model.sql` `SQLMetadataRefreshTargetResolver` (upstream, 2026-11-13 고침) | 바뀐 개체를 담는 가장 좁은 그릇(스키마, DB, 연결 전체) 정하기. 두 부분 이름은 이름 구조로 읽음(#108) |
| `ui.swing` `QueryVariablesDialog` (새로 만듦) | Query > Variables… |
| `ui.swing` `SqlExecutionSafety` | 위험한 문 목록에 포함 파일 이름 |
| `ui.swing` `MainFrame` | Query 메뉴 항목과 단축키, 켜짐 |
| `ui.swing` `internal.QueryCommandMessages` (새로 만듦) | 화면 문구(영어, 한국어) |

## 설계 결정과 이유

- **실행 명령은 F5 경로 하나에 모드만 더한다.** 안전 확인, 매개변수, 결과 표시, 트랜잭션 처리를 명령마다 다시 만들지 않는다.
  문장 찾기는 연결의 방언이 필요하므로(구분자, 블록, `GO`) 연결한 뒤 준비 Job에서 한다.
- **문장 찾기는 SWT와 같은 모델 함수다.** `SQLScriptParser.extractActiveQuery`(선택은 한 문장), `extractQueryAtPos`, `extractNextQuery`.
  빈 줄 구분(Blank line is statement delimiter), 블록, 구분자 설정이 SWT 편집기와 같게 동작한다.
- **Ctrl+Enter는 편집기의 단어 완성에서 뺐다.** RSyntaxTextArea는 Ctrl+Enter를 `RTA.DumbCompleteWordAction`에 묶는다(4.0.1). 쿼리 편집기의
  입력 맵에서 `none`으로 풀어 메인 창 메뉴 단축키가 받게 했다. 자동완성은 Ctrl+Space가 있다.
- **이전·다음 문장은 Alt+PageUp/PageDown.** SWT는 Alt+Up/Down이었지만 RSyntaxTextArea가 줄 옮기기(`RTA.LineUpAction`/`LineDownAction`)에 쓴다.
- **`@set` 변수는 창 단위, 메모리에만.** SWT는 편집기마다 전역 스크립트 문맥을 두고 실행 문맥의 부모로 넘겼다. 같은 구조다.
  SWT는 변수를 드라이버별로 작업 공간에 저장해 다른 편집기·다음 시작에도 불러왔지만, 그러면 한 창의 변수가 같은 드라이버의 다른 창에
  나타난다. 대조 감사 행의 요구는 "편집기 단위 유지"라 저장하지 않았다. 필요하면 나중에 더한다.
- **변수 패널 대신 대화상자.** 결과 영역의 탭(Results, Messages, Execution plan, Terminal)은 메인 창이 나눠 쓰고, 변수는 가끔 본다.
- **`@include`는 편집기를 열지 않고 엔진 안에서.** SWT는 포함한 파일을 새 SQL 편집기로 열어 실행하고 끝나기를 기다렸다(`ui.editors.sql`, 삭제됨).
  Swing에는 그런 편집기 연결이 없고, 엔진 안에서 처리하면 오류 처리·취소·결과·쿼리 기록이 한 실행에 모인다. 명령 처리기는 모델 번들에 있어
  다른 실행기(작업의 스크립트 실행 `SQLScriptProcessor`)에서도 쓴다.
- **끼우기(엔진)와 재귀(작업 실행기).** `SQLQueryExecuteJob`은 문장마다 오류 질문·건너뛰기·취소·진행을 한 루프에서 처리하므로 포함한 문장을
  그 루프에 끼운다. `SQLScriptProcessor`는 원래 재귀(`SQLScript`)라 그 자리에서 문맥만 바꿔 실행한다.
- **상대 경로에 현재 폴더를 쓰지 않는다.** SWT는 스크립트 폴더에서 찾지 못하면 프로그램의 현재 폴더에서도 찾았다. 데스크톱 앱의 현재 폴더는
  설치 폴더 등이라 뜻이 없고, 같은 이름의 엉뚱한 파일을 실행할 수 있다.
- **포함 고리는 실제 파일로 비교한다.** SWT는 경로 문자열을 비교해 `./a.sql`과 `a.sql`을 다른 파일로 보아 끝없이 포함할 수 있었다.
  `Files.isSameFile`(Windows는 볼륨·파일 번호)로 비교한다. 같은 파일을 여러 번 포함하는 것(고리가 아닌 다이아몬드)은 허용한다.
- **포함 파일도 위험한 문을 묻는다.** 쿼리 창의 확인은 실행 전에 창의 문장만 본다. 포함한 파일의 문장은 실행 중에 읽으므로 엔진이 끼우기 전에
  프런트엔드에 넘긴다(`confirmIncludedScript`). 확인을 끈 사용자에게는 묻지 않는다(같은 설정).
- **거절은 예외, 취소는 false.** `confirmIncludedScript`의 답이 참·거짓뿐일 때는 거절도 false였고, 엔진은 false를 사용자의 취소로 끝냈다. 그래서 메시지 탭이 거절 글 뒤에
  "사용자가 쿼리를 취소했습니다."라고도 했다. 거절은 예외로 던져 엔진의 다른 오류(없는 파일, 엔진의 읽기 전용 거절)와 같은 길(`handleExecutionError`)로 간다.
  SQL 터미널에도 그 길로 거절이 보인다.
- **DDL 갱신은 트랜잭션이 끝난 뒤.** 위 "DDL 뒤 탐색기 갱신". 갱신 시점은 상태 줄의 열린 트랜잭션 표시(1초마다, 실행이 끝날 때)가
  "없음"일 때다. 그래서 커밋을 어디서 하든(Query 메뉴, 상태 줄, 유휴 트랜잭션 알림, 스크립트의 COMMIT) 따라간다.
- **실행 단축키는 초점이 쿼리 창에 있을 때만(`MainFrame.isShortcutFromOutside`).** 메뉴 단축키는 메인 창 어디서나 동작하므로(Swing 메뉴 막대의
  `WHEN_IN_FOCUSED_WINDOW`), 많은 채팅 입력이 보내기로 쓰는 Ctrl+Enter를 Chromite Agent 입력칸에서 누르면 활성 쿼리 창의 문장이 실행되었다
  (F5도 같았다). 글자 칸마다 키를 막으면 새 칸이 생길 때마다 빠지므로, 실행 동작 쪽에서 막는다. 지금 처리 중인 이벤트
  (`EventQueue.getCurrentEvent`)가 그 동작의 단축키와 같은 키 이벤트이면 단축키로 보고 초점 위치를 본다. 마우스 클릭, 도구 막대 단추, 열린 메뉴에서
  Enter로 고르기는 다른 이벤트라 그대로 동작한다. 쿼리 창은 편집기(`SqlEditorPanel`)와 활성 창의 결과를 보이는 결과 탭(`resultTabs`, 2026-11-08부터 활성 창의 탭 줄을 끼우는 `resultsArea`)이다.
  Commit / Roll Back(Ctrl+Alt+Shift+K/R)은 실행 명령이 아니라 바꾸지 않았다.
- **화면 문구는 새 묶음(`QueryCommandMessages`).** 같은 때 쿼리 창을 고치는 다른 작업과 `EditorMessages`를 함께 고치지 않으려는 것이다(SQL 터미널의
  `TerminalMessages`와 같은 방식). 모델의 오류 문구는 영어다(예외 문구 규칙).

### 두 부분 이름 (#108)

**결함(#89 작업 중 발견, 2026-11-13):** SQL Server에서 `CREATE TABLE dbo.t`처럼 두 부분 이름의 DDL을 실행하면 연결 전체를 다시 읽었다(DB 목록을 비우고 다시 읽기,
읽어 둔 모든 DB의 스키마·개체 목록 다시 읽기). SQL Server에서 가장 흔히 쓰는 이름 모양이라 거의 모든 DDL이 그랬다.

**근본 원인:** upstream `SQLMetadataRefreshTargetResolver.doCreateTarget`(고치기 전 113–118행)이 두 부분 이름의 첫 부분을 "세션이 스키마는 못 바꾸고
카탈로그는 바꿀 수 있으면"(`!supportsSchemaChange() && supportsCatalogChange()`) 카탈로그로 읽었다. 세션이 무엇을 바꿀 수 있는지는 이름이 어떻게 생겼는지와 다른
질문이다. SQL Server 세션은 스키마를 바꿀 수 없지만(`SQLServerExecutionContext.java:115`) 이름은 DB > 스키마 > 개체다. 그래서 `dbo`를 DB로 찾고, 없으니
`SqlMetadataRefresh.resolveTarget`(237행)이 연결 전체를 대상으로 삼았다. 같은 원인으로 `CREATE TABLE other_schema.t`도 연결 전체였다.

**고침:** 두 부분 이름은 데이터 원본의 맨 위가 카탈로그이고(`getPrimaryChildType`이 `DBSCatalog`) 카탈로그 아래에 스키마가 없을 때(기본 카탈로그의
`getPrimaryChildType`이 `DBSSchema`가 아님)만 `catalog.object`로, 그 밖에는 `schema.object`로 읽는다(`hasCatalogsWithoutSchemas`). Object Explorer가 보여 주는
구조이고, `ContextDefaultObjectsReader.run`(120–140행)이 DB 선택을 정할 때 쓰는 것과 같은 모델 사실이다. 기본 카탈로그가 없으면(MySQL에서 DB를 고르지 않음)
카탈로그 목록의 첫 카탈로그로 본다. 이름에 맞는 그릇이 정말 없을 때 연결 전체를 읽는 `resolveTarget`의 보수적 동작은 그대로 두었다.
다른 기준은 맞지 않았다: 방언의 `getSchemaUsage`는 MySQL도 `USAGE_ALL`(`MySQLDialect.java:454`)이고, 기본 스키마가 있는지는 연결 상태(캐시)에 따라 null일 수 있다.

**엔진별 `a.b`의 `a`(코드 읽기, "실행"은 GCP 시험 VM에서 확인한 것):**

| 엔진 | 이름 구조(근거) | 고치기 전 | 고친 뒤 |
|---|---|---|---|
| SQL Server | `SQLServerDatabase`(`SQLServerDataSource.java:606`) > `SQLServerSchema`(`SQLServerDatabase.java:587`) | DB(틀림, 연결 전체) | 스키마(실행) |
| MySQL·MariaDB, TiDB, OceanBase MySQL | `MySQLCatalog`(`MySQLDataSource.java:513`, `TiDBMySQLDataSource.java:128`, `OceanbaseMySQLDataSource.java:87`) > `MySQLTable`(`MySQLCatalog.java:424`) | DB | DB(같음, MariaDB 실행; MySQL 8.4는 드라이버 파일이 없어 실행 못 함) |
| PostgreSQL(Greenplum 등) | `PostgreDatabase`(`PostgreDataSource.java:561`) > `PostgreSchema`(`PostgreDatabase.java:898`), 스키마를 바꿈 | 스키마 | 스키마(같음, 실행) |
| Oracle, DB2, Exasol, Altibase, YashanDB | 맨 위가 스키마(`OracleDataSource.java:683`, `DB2DataSource.java:475`, `ExasolDataSource.java:504`, `AltibaseDataSource.java:288`, `YashanDBDataSource.java:130`) | 스키마 | 스키마(같음, Oracle 실행) |
| Snowflake | Generic 카탈로그 > 스키마(`GenericDataSource.java:729`, `GenericCatalog.java:157`), 스키마를 바꿈(`SnowflakeExecutionContext.java:91`) | 스키마 | 스키마(같음) |
| Generic(카탈로그와 스키마 둘 다: Databricks 등, 드라이버에 따름), DuckDB | 같은 Generic 구조. `GenericExecutionContext.supportsSchemaChange`는 카탈로그가 있으면 거짓(250행~), `supportsCatalogChange`는 카탈로그 선택을 지원하면 참, DuckDB는 늘 참(`DuckDBExecutionContext.java:48`) | 카탈로그를 바꿀 수 있으면 DB(틀림), 아니면 스키마 | 스키마 |
| Doris, StarRocks | `DorisCatalog` > `DorisDatabase`(`GenericSchema`, `DorisCatalog.java:103`), StarRocks 같음(`StarRocksCatalog.java:103`), 스키마를 바꿈 | 스키마(그 엔진의 DB) | 같음 |
| Generic(카탈로그만), ClickHouse(드라이버 버전에 따라 카탈로그 또는 스키마), Cloudflare D1 | `GenericCatalog` 아래 표(`GenericCatalog.java:160–164`), D1 `CloudflareD1Catalog` > 표(`CloudflareD1Catalog.java:176`) | 카탈로그를 바꿀 수 있으면 DB, 아니면 스키마 | DB(구조대로) |
| SQLite, Firebird, Timeplus | 맨 위가 표(`SQLiteDataSource.java:194`, `FireBirdDataSource.java:178`, `TimeplusDataSource.java:77`) | 스키마 | 스키마(같음; 이름에 맞는 그릇이 없어 연결 전체인 것도 같음) |

D1·ClickHouse·Generic·DuckDB·Snowflake·Doris는 실행해 보지 않았다. D1의 SQL에서 `main.t`(SQLite 스키마)는 고친 뒤 없는 DB `main`으로 읽혀 연결 전체를 다시 읽는다
(고치기 전에는 DB를 고른 연결에서 그 DB로 좁혀졌다). 모델의 구조(D1 DB 아래 바로 표)를 따른 결과이고, 엔진 이름으로 나누지 않았다.

**측정(SQL Server 2022, DB 네 개가 보이는 연결, Object Explorer에서 DB 세 개의 `Schemas > dbo > Tables`를 펼침, 쿼리 창의 DB `chr_ddl_refresh`):**
"Refresh metadata after DDL" 작업 시간, 다시 읽은 탐색기 노드(`DBNEvent`), 그동안 연결에 보낸 질의(QM), DB 목록 캐시가 비었는지를 기록했다.

| 문장 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `CREATE TABLE dbo.t` | 대상 `Schema(dbo, dbo)` → 연결 전체, DB 목록 비움, 163 ms, 질의 10개(`sys.databases`, 읽어 둔 DB 3개의 `sys.schemas`·`sys.all_objects`, 서버 속성, 에이전트 상태). 새 표가 `dbo > Tables`에 나타나지 않음 | `Schema(chr_ddl_refresh, dbo)` → `dbo` 노드, 18 ms, 질의 2개(`db_name()`, 그 DB의 `sys.all_objects`). 새 표가 나타남 |
| `ALTER TABLE dbo.t ADD …` / `CREATE VIEW dbo.v` / `CREATE PROCEDURE dbo.p` | 연결 전체, 168 / 165 / 164 ms | `dbo`, 16 / 16 / 17 ms |
| `DROP TABLE dbo.t` | 연결 전체, 165 ms | `dbo`, 16 ms, 표가 사라짐 |
| `CREATE TABLE t` | `dbo`, 17 ms | 같음 |
| `CREATE TABLE chr_ddl_refresh.dbo.t`(현재 DB) / `chr_ddl_refresh_b.dbo.t`(다른 DB) | 그 DB의 `dbo`, 16 ms | 같음 |
| `CREATE TABLE other_schema.t` | `Schema(other_schema, dbo)` → 연결 전체, 165 ms | `other_schema` 노드, 17 ms, 새 표가 나타남 |
| `CREATE SCHEMA s` | DB `chr_ddl_refresh`, 88 ms | 같음(57 ms). 빈 스키마는 연결 설정 "모든 스키마 보기"가 꺼져 있어 보이지 않음(전과 같음) |

펼친 노드는 고치기 전에도 접히지 않았다(Swing Object Explorer는 연결 노드의 REFRESH에서 펼침을 지킨다, 14개 → 14개). 연결 전체를 다시 읽을 때 눈에 보이던
결과는 새 표가 나타나지 않는 것이었다(연결 노드의 REFRESH는 연결 목록만 다시 그린다, `ObjectExplorerPanel.connectionUpdated`).
고친 뒤 연결 Refresh 뒤와 다시 연결 뒤에도 `CREATE TABLE dbo.t`는 `dbo`만(18 ms, 16 ms), `CREATE DATABASE`·`DROP DATABASE`는 전처럼 연결 전체, 그 뒤의
`CREATE TABLE dbo.t`는 다시 `dbo`만이었다. 쿼리 창 DB 선택(#89의 두 경우: 펼치지 않음, 한 번에·문장마다, 연결·Refresh·다시 연결 뒤 각 10번)은 모두 목록의 객체였다.
MariaDB `CREATE TABLE db.t`(다른 DB, 현재 DB, Refresh 뒤, 다시 연결 뒤)는 그 DB만(DB를 고르지 않은 창에서 계산한 대상도 그 DB), PostgreSQL `CREATE TABLE s.t`·`CREATE TABLE t`(`search_path` 바꾼 뒤 포함)는 그 스키마만,
`CREATE SCHEMA`는 DB만, Oracle `CREATE TABLE SCHEMA.T`·`CREATE VIEW`·`DROP TABLE`은 그 스키마만 다시 읽었다(고친 빌드, 고치기 전과 같은 대상).

**같은 규칙을 쓰는 곳:** 이 해석기를 부르는 곳은 `SqlMetadataRefresh.collect` 하나다(검색). Chromite Agent의 개체 찾기(`MetadataTools.objectDdl`)는 자기 이름
해석(`AgentNames.resolve`, 엔진 종류별)을 쓰고 DDL 뒤 새로 고치지 않는다. 작업의 스크립트 실행기(`SQLScriptProcessor`)는 DDL 뒤 메타데이터를 다시 읽지 않는다.

### 연결 전체를 다시 읽은 뒤의 탐색기 (#111)

**결함(#109 작업 중 보고, 2026-11-15 확인):** 쿼리 창의 `CREATE DATABASE` 뒤 자동 새로 고침이 끝나도 Object Explorer의 Databases 폴더에 새 DB가
보이지 않았다(F5 뒤에 보임). `DROP DATABASE`도 같다(지운 DB는 모델에서 빠지지만 화면은 새로 고침 전 목록).

**근본 원인 1 (모든 엔진):** 대상이 연결 전체(`RefreshTarget.DataSource`)이면 `SqlMetadataRefresh.refresh`가 연결 노드(`DBNDataSource`)를
`refreshNode`로 다시 읽는다. 모델은 맞게 바뀐다(Databases 폴더 아래 새 `DBNDatabaseItem`, `DBNDatabaseNode.loadTreeItems`). 그런데 내비게이터는 새 항목에 ADD를
보내지 않고 연결 노드에 REFRESH 하나만 보내고(`DBNDatabaseNode.refreshNodeContent`, 404행), Swing 탐색기는 연결 노드의 REFRESH를 "설정 저장(이름 바꿈)"으로만
읽어 연결 목록만 다시 그렸다(`ObjectExplorerPanel.connectionUpdated`). 다른 노드(DB, 스키마)의 REFRESH는 읽어 둔 아래 노드를 모델에서 다시 보였으므로
(`reloadLoadedSubtree`) 스키마·DB가 대상인 DDL은 보였다. 이 원인으로 보이지 않던 것: PostgreSQL·SQL Server·MySQL·MariaDB `CREATE/DROP DATABASE`,
DB를 고르지 않은 MySQL·MariaDB 창의 `CREATE/DROP SCHEMA`, Oracle·Altibase `DROP USER`, `CREATE ROLE` 등 갈래를 모르는 DDL, 이름에 맞는 그릇이 없는 DDL
(Oracle에서 새 사용자의 표 `CREATE TABLE u.t`).

**근본 원인 2 (사용자 = 스키마인 엔진):** LSM 문법의 `createObjectKind`에 `USER`가 없어 `CREATE USER`를 읽지 못하고(오류), 아무것도 다시 읽지 않았다.
`DROP USER`는 `dropObjectKind`의 `identifier`로 읽혀 연결 전체였다. Oracle·Altibase의 새 사용자(스키마)가 보이지 않았다. SQL Server `CREATE USER`도 같았다.

**고침:**
- `ObjectExplorerPanel.connectionUpdated`: 연결 노드의 REFRESH가 레지스트리 사건(`DBPEvent`: 설정 저장, 연결)이 아니라 내비게이터의 노드 새로 고침이면
  연결 목록에 더해 읽어 둔 아래 노드를 모델에서 다시 보인다(다른 노드와 같은 `reloadLoadedSubtree`, 펼침 유지). 서버를 더 부르지 않는다(모델의 목록만 읽음).
  탐색기 자신의 F5는 전처럼 `loadChildren`이 보인다(자기 사건은 건너뜀).
- `SQLStandardParser.g4` `createObjectKind`에 `USER`: `CREATE USER`는 갈래 OTHER(연결 전체, `CREATE ROLE`과 같음)가 된다. 새로 고침 범위는 넓히지 않았다
  (#108의 좁은 대상은 그대로, 사용자 DDL은 전에 아무것도 읽지 않았거나 이미 연결 전체였다).

**확인 (2026-11-15, GCP 시험 VM, 앱 안 시험 에이전트):**

| 엔진 · 문장 (자동 커밋 창) | 고치기 전 (dd2f79e9b1) | 고친 뒤 |
|---|---|---|
| PostgreSQL 17 `CREATE DATABASE chr_rf_new` | 모델에 있음(`dblist`), 탐색기 3개 그대로(1초·4초) | 1초 안에 4개(`chr_rf_new`) |
| PostgreSQL `DROP DATABASE chr_rf_new` | (보인 적이 없음) | 1초 안에 빠짐 |
| PostgreSQL `CREATE/DROP SCHEMA` | 보임(대상 DB) | 같음 |
| PostgreSQL `CREATE ROLE`(갈래 OTHER, 연결 전체) | — | 펼친 폴더 그대로 유지, 오류 없음 |
| SQL Server 2022 `CREATE/DROP DATABASE` | 탐색기 그대로 | 나타남 / 빠짐 |
| MariaDB 11 `CREATE/DROP DATABASE`, `CREATE/DROP SCHEMA`(DB 고르지 않음) | 그대로 | 나타남 / 빠짐 |
| MySQL 8.4 같은 문장 | 그대로 | 나타남 / 빠짐 |
| Oracle 23ai `CREATE USER … NO AUTHENTICATION`, `DROP USER … CASCADE` | 대상 없음(문법 오류) / 연결 전체지만 그대로 | 대상 연결 전체, Schemas에 `CHR_RF_U`가 나타남 / 빠짐 |
| Altibase 7.3 `CREATE USER`, `DROP USER … CASCADE` | 대상 없음 / 연결 전체지만 그대로 | 나타남 / 빠짐 |

#108(SQL Server `CREATE TABLE dbo.t`는 `dbo`만): 고친 뒤에도 대상 `Schema(chr_rf_db, dbo)`, 새로 고침이 메타데이터 세션에 보낸 질의는
`chr_rf_db.sys.all_objects` 하나(DB 목록 `sys.databases` 없음), 새 표가 `dbo > Tables`에 나타나고 `DROP TABLE` 뒤 빠짐. #109(PostgreSQL 새로 고침이 세션을 닫지 않음): B의 pid 108118, 커밋하지 않은 행, `search_path`
`chr_rf_ps, public`, 임시 테이블이 `CREATE/DROP DATABASE`와 연결 Refresh 뒤에도 그대로였고 롤백 뒤 행 없음, 연결을 끊은 뒤 내 세션 0개.

### 저장 루틴 DDL 뒤 (앱 변경 181)

**보고(2026-11-24):** Oracle 프로시저의 DDL 보기 글을 쿼리 창에 복사해 붙이고 고쳐 F5를 누르면 고친 것이 적용되지 않는다.

**확인한 것(26.1.7, 1521 Oracle 26ai):** 서버에는 적용된다. 붙인 글을 F5로 실행하면 상태 줄이 "쿼리를 실행했습니다."이고 `ALL_SOURCE`·`LAST_DDL_TIME`·
호출 결과가 새 본문이다(새 쿼리 탭, 별도 창, 다른 스키마의 개체를 SYSTEM 연결에서, 따옴표 이름, `EDITIONABLE`, 한글 본문, 같은 창에서 두 번째 실행, 패키지 머리·본문 모두).
그런데 DDL 보기를 다시 열면 **실행 전 정의**가 나온다. Script as ▸ CREATE와 Modify도 같은 옛 소스를 쓴다(Modify로 고쳐 실행하면 붙여 고친 것을 덮어쓴다).
DDL 보기 탭은 읽기 전용이라 그 탭에서는 글을 바꿀 수 없고 F5도 아무것도 실행하지 않는다(다른 창의 쿼리도 실행하지 않음, Execute가 꺼짐).

**근본 원인:** 모델 객체는 정의를 한 번 읽어 캐시한다(`OracleProcedureStandalone.getObjectDefinitionText`의 `sourceDeclaration`, `OraclePackage`,
`SQLServerProcedure.body` 등). 쿼리 창의 DDL 뒤 갱신이 그 캐시를 비우는데, `SQLObjectOperationRecognizer.recognizeStatement`가 문법 오류가 하나라도 있는
문장을 버렸다. 루틴 본문은 문법이 끝까지 읽지 못하는 경우가 많다: PL/SQL 선언부, 블록을 끝내는 `;`(쿼리 창이 Oracle에서는 문장에 남김, Altibase 계열은 앱 변경 182부터),
T-SQL `SET NOCOUNT ON;` 뒤의 문장. 그래서 `CREATE OR REPLACE PROCEDURE`·SQL Server `ALTER PROCEDURE` 뒤에 아무것도 다시 읽지 않았다.
Oracle `PACKAGE`·`TYPE`·`TRIGGER`는 문법에 그 종류가 없어 머리도 읽지 못했다. PostgreSQL 함수(`$$` 본문)는 읽혀서 문제가 없었다.

**고침:**
- `SQLObjectOperationRecognizer.recognizeRoutineHead`: 오류가 있는 문장이 프로시저·함수의 `CREATE`/`ALTER`이고 머리(종류와 이름)에 오류가 없으면
  그 이름으로 개체를 찾는다. 같은 클래스의 `isDropStatement`가 DROP을 읽는 방식과 같다(문장은 성공했고, 만든 개체는 머리가 말하는 것).
- `SQLObjectOperationRecognizer.recognizeStoredUnitHead`: 위에서도 찾지 못한 오류 문장이 저장 단위의 `CREATE`이면(패키지·패키지 본문, 형식·형식 본문,
  Altibase 타입세트, 트리거, 문법이 읽지 못하는 수식어(`EDITIONABLE`, `FORCE`) 뒤의 프로시저·함수·뷰) 글의 머리에서 종류와 이름을 읽는다.
  문법에는 이 종류가 없고(`PACKAGE`·`BODY`·`TYPESET` 낱말도 없음), 루틴 수식어가 루틴 종류 앞의 아무 낱말이나 받아 문법에 더하면 다른 문장의 분석이
  바뀐다. 그래서 문법 대신 머리만 읽는다. 갈래는 새 `SQLObjectOperation.ObjectKind.PROGRAM_UNIT`(이름의 그릇을 다시 읽음, 연결 전체를 다시 읽는
  `OTHER`와 다름)이다. 처음에는 Swing 쿼리 창에 Oracle에서만 쓰는 대체 경로(`OracleCompileErrors.parseCreate`)를 두었으나, Altibase도 같은 원인이라
  DB와 상관없는 이 경로로 바꾸고 그 대체 경로는 지웠다.
- `SQLObjectOperationRecognizer.createTriggerOperation`: 문법이 읽은 `CREATE TRIGGER`도 인식한다(전에는 갈래가 없어 아무것도 다시 읽지 않았다).
  이름에 스키마가 없으면 대상 표의 스키마를 쓴다(PostgreSQL 트리거 이름에는 스키마가 붙지 않는다).
- DDL 보기 탭은 그대로 읽기 전용이다(설계, 새 UI 없음).

**확인 (2026-11-24, GCP 시험 VM, 앱 안 시험 에이전트):**

| 경우 (DDL 보기 → 복사 → 새 쿼리 창에 붙여 고침 → F5) | 26.1.7 | 고친 뒤 |
|---|---|---|
| Oracle 1521 프로시저, 쿼리 탭 | 서버 새 본문, 다시 연 DDL 보기·Modify는 옛 본문 | 새 본문 |
| 함수, 별도 쿼리 창 | 같음 | 새 본문 |
| 패키지(머리 + 본문 두 문장) | 같음 | 새 본문 |
| 따옴표 이름 `"Chr_DdlEdit_Mixed"`, 같은 창 두 번째 실행 | 같음 | 새 본문 |
| SYSTEM 연결에서 다른 스키마의 `EDITIONABLE` 프로시저 | 같음(SYSTEM 스키마에 개체 생기지 않음) | 새 본문 |
| 한글 주석·문자열 | 같음 | 새 본문 |
| 연결 새로 고침 뒤, 끊고 다시 연결한 뒤, 수동 커밋 연결 | — | 새 본문(수동 커밋에서도 열린 트랜잭션으로 보이지 않음) |
| SQL Server 2022 `ALTER PROCEDURE`(USE 줄을 앞에 둠) | 서버 새 본문, DDL 보기 옛 본문 | 새 본문 |
| PostgreSQL 17 함수 | 새 본문 | 새 본문 |
| Oracle 1521 트리거 | (코드로 판단: 인식 안 됨) | 새 본문 |
| Oracle 1522(KO16MSWIN949) 프로시저·함수·패키지·트리거, 다시 연 DDL 보기·CREATE 대상·Modify | (26.1.7은 돌리지 못함, 아래) | 새 본문, 호출 결과도 새 값 |
| 1522 한글 주석·문자열(`똠` 같은 MS949 확장 글자 포함) | 같음 | 새 본문. `ALL_SOURCE`의 바이트(`UTL_RAW.CAST_TO_RAW`)가 창이 보낸 글의 MS949 바이트와 같음 |
| 1522 연결 새로 고침 뒤, 끊고 다시 연결한 뒤 | — | 새 본문 |
| Altibase 7.3 프로시저(선언부 없음)·함수 | 새 본문 | 새 본문 |
| Altibase 패키지(머리 + 본문) | 서버 새 본문, 다시 연 DDL 보기·CREATE 대상 옛 본문 | 새 본문 |
| Altibase 트리거 | 서버 새 본문, 옛 본문 | 새 본문 |
| Altibase 타입세트 | 서버 새 본문, 옛 본문(그 뒤 Modify를 그대로 실행하자 옛 본문으로 되돌아감) | 새 본문 |
| MariaDB 11 / MySQL 8.4 프로시저, DDL 보기 글 앞뒤에 `DROP … IF EXISTS` + `DELIMITER $$` … `$$` | 새 본문 | 새 본문 |

**같은 길에서 본, 원인이 다른 것(이 변경에서는 고치지 않음):**
- Altibase 선언부가 있는 프로시저(`AS v_a INTEGER := 1; BEGIN …`): DDL 보기 글을 붙여도, Modify로 열어도 F5에서 서버가 `SQL syntax error … line 2: parse error`.
  창은 오류를 보인다. 쿼리 창이 첫 선언의 `;`에서 문장을 나눈다. 앱 변경 182에서 고쳤다. 원인은 블록 머리 낱말이 아니라(Oracle 방언도 `DECLARE`, `PACKAGE`뿐)
  Oracle 방언에 있는 건너뛸 토큰 조건 `BLOCK_HEADER`가 Altibase 방언에 없던 것이다([altibase.md](altibase.md) "저장 루틴의 문장 나누기").
- Altibase 패키지의 DDL 보기 글은 한 번 붙여 실행하면 머리 끝의 `;`가 빠지고 `-- Package specification` 주석이 저장된 원본에 섞여, 다음 DDL 보기 글은 머리가 `END`로
  끝나 두 번째 붙여 실행에서 문법 오류가 난다(창은 오류를 보임). 앱 변경 182에서 고쳤다: 쿼리 창이 `END;`의 `;`를 남기고, 모델의 패키지 DDL 글이 머리를 `;`로
  끝내며, 모델이 붙이는 주석 줄을 한 번만 보인다(같은 절).
- MariaDB·MySQL: DDL 보기 글(`CREATE DEFINER=… PROCEDURE … BEGIN … END;`)을 그대로 붙여 F5를 누르면 본문의 `;`에서 나뉘어 1064 오류(창은 오류를 보임).
  DDL 보기 글에는 `DELIMITER`도 `DROP`도 없다. Modify 스크립트는 둘 다 있어 그대로 실행된다. 2026-11-25에 고쳤다(아래 "저장 루틴 DDL 글을 그대로 실행").
- SQL Server: DDL 보기·CREATE 대상 글에 `USE <db>`가 없어 새 쿼리 창(연결 기본 DB `master`)에서 실행된다. 2026-11-25에 고쳤다(같은 절).

- 마우스로 마지막 `;`를 빼고 고르면 Oracle이 PLS-00103으로 INVALID를 만들고 창은 "쿼리가 완료되었지만 오류가 있습니다." + 컴파일 오류 줄을 보인다(성공처럼 보이지 않음).
- 1522(KO16MSWIN949)는 처음 확인 중(2026-11-24 05:31 UTC) 컨테이너가 메모리 한도(3 GB cgroup)에 닿아 커널이 Oracle 프로세스(`ora_scmn_free`)를
  죽이고 PMON이 인스턴스를 끝냈다(ORA-00822). 사용자 승인으로 그 컨테이너만 다시 시작한 뒤(16:12 KST) 고친 빌드로 확인했다. 연결은 하나만 쓰고 끝에 닫았으며,
  끝난 뒤 컨테이너는 healthy였다. 남겨 둔 시험 개체는 재시작 뒤에도 VALID로 남아 있었다.
- 확인하지 못한 것: 1522에서 26.1.7(고치기 전)은 돌리지 못했다(첫 시도 때 인스턴스가 내려가 창에는 ORA-12514 연결 오류만 남음). Oracle 형식(`TYPE`)·
  SQL Server·PostgreSQL 트리거는 돌려 보지 않았다(코드로만 판단). 26.1.7에서 Oracle 트리거는 돌려 보지 않았다.

### 본문 없는 Oracle 루틴의 문장 나누기 (2026-11-25)

**보고(앱 변경 182 때 코드만 읽고 남긴 것):** `CREATE … PROCEDURE p AS LANGUAGE JAVA NAME '…';` 같은 호출 명세 루틴은 `BEGIN … END`가 없어, 쿼리 창이
다음 문장들을 한 문장으로 합칠 수 있다.

**재현(`origin/command` `bdb0ab42a6` 빌드, 1521 Oracle 26ai, 앱 안 시험 에이전트):** 자바·C·`EXTERNAL`·MLE 루틴과 `AGGREGATE`·`PIPELINED USING` 함수
사이사이에 `SELECT`를 둔 17문장 스크립트를 F5로 실행하면 쿼리 관리자에 간 문장이 둘이다: 첫 `CREATE … CHR_OERS_JP AS LANGUAGE JAVA …`부터
`BEGIN NULL; END;`까지 16문장이 한 문장, 그리고 마지막 `SELECT`. 서버는 그 글 전체를 프로시저 본문으로 받아 `CHR_OERS_JP`를 INVALID로 만들고
(PLS-00103 `SELECT`), 뒤의 루틴은 하나도 만들어지지 않았다. 뒤의 `SELECT`에서 Ctrl+Enter를 눌러도 같은 16문장이 가서, `SELECT`는 실행되지 않고 앞의
프로시저가 망가진 본문으로 **다시 만들어졌다**. 소문자·주석·매개변수·`AUTHID` 뒤의 `IS`, `NONEDITIONABLE … AS MLE MODULE`도 같다.

**근본 원인:** 방언의 건너뛸 토큰 조건 `BLOCK_HEADER`(`OracleSQLDialect.makeDialectSkipTokenPredicatesImpl`)가 `CREATE … FUNCTION|PROCEDURE` 뒤의
`AS|IS`에서 머리 블록을 열고, `SQLScriptParser`는 그 머리를 다음 `BEGIN`이 닫을 때까지 `;`를 무시한다. 호출 명세에는 `BEGIN`이 없다. Altibase 방언은
앱 변경 182에서 `AS|IS LANGUAGE`에 `END_BLOCK` 조건을 받았으나 Oracle 방언에는 없었다. 그 조건만 더하면 두 가지가 더 드러났다(같은 빌드에서 확인):
- `… LANGUAGE C … PARAMETERS (n);`의 `);`를 Oracle의 건너뛸 끝 조건(`SKIP_SUFFIX_TERM`, 안쪽 서브프로그램 뒤 선언 `PROCEDURE p(x NUMBER);`를 위한 것)이
  선언으로 보고 건너뛰어 다음 문장과 합쳐졌다.
- 나뉜 문장이 끝의 `;` 없이 가서 서버가 모든 호출 명세 루틴을 PLS-00103(`end-of-file`, `;` 기대)으로 INVALID로 만들었다. 쿼리 창은 `END` 뒤의
  `;`만 남긴다(`isDelimiterAfterBlock`).

**고침:**
- `OracleSQLDialect`: `END_BLOCK` 조건 `CREATE [OR REPLACE] [EDITIONABLE|NONEDITIONABLE] FUNCTION|PROCEDURE` … `AS|IS` 다음
  `LANGUAGE JAVA|C`, `EXTERNAL NAME|LIBRARY`, `MLE MODULE|LANGUAGE`. 두 낱말로 본 것은 `language`·`external`·`mle`이라는 이름의 변수 선언을
  호출 명세로 읽지 않기 위해서다(확인함, 아래).
- `SQLScriptParser`: 조건이 연 머리 블록을 `BEGIN` 없이 조건이 닫은 문장은 본문 없는 루틴이다. 그 문장에는 건너뛸 끝 조건을 쓰지 않고 다음 `;`에서 끝내며,
  `END;`처럼 `;`를 문장에 남긴다(`isDelimiterAfterBlock`인 방언: Oracle, Altibase 계열). 머리를 닫는 것은 머리를 연 `AS|IS` 바로 뒤의 낱말일 때뿐이다:
  선언부의 안쪽 서브프로그램 호출 명세(`AS PROCEDURE c IS LANGUAGE C …;`, Oracle이 C만 허용하고 Java·MLE는 PLS-00999)는 바깥 루틴을 끝내지 않는다.
- 같은 조건을 쓰는 방언: YashanDB(`YashanDBSQLDialect`가 Oracle 방언을 물려받음), OceanBase Oracle 모드(`OracleSQLDialect`를 그대로 씀). 시험 서버가 없어
  돌려 보지 않았다. Altibase 계열은 자기 조건(`AS|IS LANGUAGE`)을 그대로 두고 파서 쪽 고침만 받는다.

**확인(고친 빌드, 1521, 앱 안 시험 에이전트):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 호출 명세 스크립트 F5(17문장) | 2문장, 첫 문장에 16문장 | 17문장. 자바·C(`PARAMETERS`)·`EXTERNAL`·MLE 인라인 루틴 VALID(`;`를 붙여 보냄) |
| 그 스크립트의 `SELECT`에서 Ctrl+Enter | 16문장이 가서 프로시저를 다시 만듦 | 그 `SELECT` 하나(결과 1행) |
| 자바 함수에서 Ctrl+Enter | (같은 16문장) | 그 함수 하나, VALID |
| 소문자·주석·`AUTHID`·`NONEDITIONABLE … MLE MODULE` 스크립트 F5 | 1문장 | 6문장(MLE MODULE은 없는 모듈이라 PLS-00201) |
| 일반 루틴(선언부)·함수·패키지(머리에 자바 호출 명세)·패키지 본문·형식(자바 정적 메서드)·트리거 3(BEGIN, DECLARE, CALL)·익명 블록 2·`WITH FUNCTION`·`CASE` | 15문장, 모두 VALID | 같음(문장마다 같은 글) |
| 형식 본문이 든 같은 스크립트 | 17문장(형식 본문이 `END` 하나로 갈라짐) | 같음(아래 "고치지 않은 것") |
| `language`·`external`·`mle` 변수 선언 루틴, 자바 호출 명세가 든 패키지 본문, `IF NOT EXISTS` | 5문장 | 같음 |
| 선언부에 C 호출 명세가 있는 루틴 | — | 1문장으로 감, VALID |
| 끊었다 다시 연결한 뒤 F5 스크립트 나누기 | — | 17문장 |
| Altibase 7.3: `AS LANGUAGE C NAME … LIBRARY …;` + 선언부 루틴 + 타입세트 나누기, 외부 프로시저 F5 | (돌리지 않음) | 6문장, 외부 프로시저는 `;`를 붙여 가고 서버가 받음(`SYS_PROCEDURES_` STATUS 0) |

**고치지 않은 것(원인이 다름, 보고만):** 아래 네 가지는 "Oracle 스크립트 나누기 2"에서 고쳤다.
- `CREATE FUNCTION … AGGREGATE USING t;`·`PIPELINED USING t;`는 바르게 나뉘지만 `;` 없이 가서 PLS-00103으로 INVALID다. `AS|IS`가 없어 이 고침의 길을
  타지 않는다. 문장 종류를 알아야 `;`를 남길 수 있어 방언 쪽 판단이 따로 필요하다.
- `CREATE TYPE BODY … AS MEMBER FUNCTION … IS BEGIN … END; END;`가 첫 `END;`에서 나뉜다(패키지 본문과 달리 형식 본문의 블록 조건이 없음).
- 선언부에 안쪽 서브프로그램 본문(`PROCEDURE inner_p IS BEGIN … END;`)이 있는 독립 루틴은 그 `END;`에서 나뉜다(안쪽 `BEGIN`이 바깥 머리를 닫음).
- 23ai `CREATE PROCEDURE IF NOT EXISTS …`는 `IF` 조건이 블록을 열어 다음 문장과 합쳐진다.

### Oracle 스크립트 나누기 2 (2026-11-25)

위 "고치지 않은 것" 네 가지(`chromite/oracle-script-split-more`, 발견마다 커밋 하나). 고치기 전 빌드(`origin/command` `67d21e0987`)에서 1521 Oracle 26ai,
앱 안 시험 에이전트로 F5·Ctrl+Enter를 눌러 넷 모두 재현했다. 서버에 간 문장은 쿼리 관리자 기록에서 읽었다.

**1. 형식·패키지로 구현한 함수(`AGGREGATE USING`, `PIPELINED USING`, `PIPELINED ROW|TABLE POLYMORPHIC USING`)**
- 재현: 네 함수 모두 바른 자리에서 나뉘지만 `… AGGREGATE USING CHR_OSSM_AGG_T`처럼 `;` 없이 가서 서버가 PLS-00103(`end-of-file`, `;` 기대)으로
  INVALID로 만들었다. 구현 형식이 VALID여도 같다. 뒤 `SELECT CHR_OSSM_AF(level) …`는 ORA-06575. Ctrl+Enter도 같은 글을 보냈다.
- 근본 원인: 쿼리 창은 `END` 뒤의 `;`(`needsDelimiterAfterBlock`)와 본문 없는 루틴의 `;`만 남긴다. 본문 없는 루틴은 `AS|IS`가 연 머리를 닫을 때만
  알아보는데 이 함수들에는 `AS|IS`가 없다. 같은 원인: `AS|IS` 없이 `;`로 끝나는 루틴 단위는 Oracle에서 이 셋뿐이다(호출 명세는 `AS|IS` 뒤).
  `CREATE`와 `USING`만 보고 `;`를 남기면 `CREATE TABLE … JOIN … USING (n)`도 `;`를 붙여 가므로 쓰지 않았다(스크립트에 넣어 확인).
- 고침: `OracleSQLDialect`에 `END_BLOCK` 조건 `CREATE [OR REPLACE] [EDITIONABLE|NONEDITIONABLE] FUNCTION` … `AGGREGATE|PIPELINED|POLYMORPHIC USING`.
  `SQLScriptParser`는 열린 블록이 없을 때 맞은 `END_BLOCK`을 본문 없는 루틴으로 보고, 호출 명세처럼 다음 `;`에서 끝내며 `;`를 남긴다.
- 공유 파서의 바뀐 길에 닿는 방언: `END_BLOCK` 조건을 가진 Oracle(YashanDB와 OceanBase Oracle 모드가 물려받음), Altibase 계열, BigQuery. Altibase의
  조건(`AS|IS LANGUAGE`)은 언제나 `AS|IS`가 연 머리 안에서 맞아 열린 블록이 없을 수 없다. BigQuery의 조건(`… IF [NOT] EXISTS`)은 `IF`가 연 블록을
  닫으므로 블록이 열려 있고, 그렇지 않더라도 건너뛸 끝 조건이 없고 `isDelimiterAfterBlock`이 거짓이라 보내는 글이 같다.

**2. `CREATE TYPE BODY`**
- 재현: 멤버 넷인 형식 본문이 첫 멤버의 `END;`에서 나뉘어, 서버는 첫 조각을 형식 본문으로 받아 INVALID(PLS-00103)로 만들고 다음 조각
  `MEMBER FUNCTION … END`는 ORA-00900이었다(그 뒤는 오류에서 멈춤). 멤버 안에서 Ctrl+Enter를 누르면 그 멤버 하나가 가서 ORA-00900.
- 근본 원인: 형식 본문은 패키지 본문처럼 멤버 서브프로그램을 담고 자기 `END`로 끝나는데, 블록 조건은 `CREATE … PACKAGE BODY`에만 있었다
  (`BEGIN_BLOCK`, 문장 머리만 보는 조건). 형식 본문에는 열린 블록이 없어 첫 멤버의 `END`가 문장을 끝냈다.
- 고침: `OracleSQLDialect`에 같은 모양의 `BEGIN_BLOCK` 조건 `CREATE [OR REPLACE] [EDITIONABLE|NONEDITIONABLE] TYPE BODY`. 방언만 바꿨다.
  형식 본문에는 초기화 부분(`BEGIN`)이 없어 패키지 본문 규칙의 한계(아래 "남은 것")가 생기지 않는다. 형식 명세(`CREATE TYPE … AS OBJECT`)는
  `BODY`가 없어 닿지 않는다. Altibase 계열에는 형식 본문이 없다.

**3. 선언부에 안쪽 서브프로그램 본문이 있는 독립 루틴**
- 재현: `CREATE PROCEDURE CHR_OSSM_NP IS v NUMBER := 0; PROCEDURE inner_p IS BEGIN … END inner_p; BEGIN inner_p; END;`가 `END inner_p;`에서 나뉘었다.
  서버는 첫 조각을 PLS-00103(`begin function pragma procedure` 기대)으로 INVALID로 만들고, 나머지 `BEGIN inner_p; END;`는 익명 블록으로 가서
  PLS-00201이었다.
- 근본 원인: 방언의 `BLOCK_HEADER` 조건이 루틴의 `AS|IS`에서 머리 블록을 열고, `SQLScriptParser`의 `T_BLOCK_BEGIN` 갈래는 처음 오는 `BEGIN`에서
  그 머리를 닫는다. 파서의 블록 모형에는 선언부 안의 서브프로그램이 없어 안쪽 `BEGIN`이 바깥 머리를 닫고 안쪽 `END`가 문장을 끝냈다. 안쪽 `IS`는
  이미 열린 머리 안이라 무시되었다. 그 `IS`만으로는 고칠 수 없다: 선언부의 `CURSOR c IS`, `TYPE t IS TABLE OF`, `SUBTYPE s IS`, `v BOOLEAN := x IS NULL`
  같은 `AS|IS`와 가릴 수 없다. 가르는 것은 선언을 시작하는 `PROCEDURE`/`FUNCTION` 낱말뿐이다.
- 고침: 새 동작 종류 `SQLParserActionKind.NESTED_BLOCK_HEADER`. `OracleSQLDialect`의 조건: `CREATE … FUNCTION|PROCEDURE` 문장에서 `AS|IS|;` 바로 뒤의
  `PROCEDURE|FUNCTION`. `SQLScriptParser`는 조건이 연 머리 안에서 이것이 맞으면 그 안에 머리를 하나 더 연다(서브프로그램 머리, 아직 `AS|IS` 전).
  - 그 서브프로그램의 `AS|IS`(`BLOCK_HEADER`)가 머리를 선언부로 바꾼다. 그 `BEGIN`이 이 머리만 닫고, 그 `END`는 그 블록만 닫아 바깥 선언부로 돌아간다.
    두 단계 이상 겹쳐도 같다.
  - `AS|IS` 전에 오는 `;`(앞선 선언 `PROCEDURE fwd (x NUMBER);`)는 서브프로그램 머리를 닫는다. 빈 줄(스마트 구분자 모드)은 닫지 않는다.
  - 서브프로그램의 호출 명세(`PROCEDURE c IS LANGUAGE C …;`, 지난 고침의 `END_BLOCK`)는 그 서브프로그램 머리만 닫고 루틴을 끝내지 않는다.
  - 패키지·형식 본문, 익명 블록, 트리거는 이 조건의 머리(`CREATE … FUNCTION|PROCEDURE`)가 아니라 바뀌지 않는다(패키지·형식 본문은 `BEGIN`/`END`의
    짝으로 이미 맞게 나뉜다).
- 바뀐 공유 파서 길에 닿는 방언: `NESTED_BLOCK_HEADER` 조건을 가진 방언만 그 머리를 연다. Oracle(YashanDB와 OceanBase Oracle 모드가 물려받음)뿐이다.
  `isSubprogramHeading`·`isNestedHeader`는 그 머리에서만 참이므로 다른 방언의 구분자·`END_BLOCK` 처리는 그대로다. Altibase 7.3은 안쪽 서브프로그램을
  받지 않아(`CREATE PROCEDURE … AS PROCEDURE inner_p AS …`가 서버에서 구문 오류 200705, 확인) Altibase 방언에는 조건을 더하지 않았다.

**4. 23ai `CREATE … IF NOT EXISTS`**
- 재현: `CREATE TABLE IF NOT EXISTS CHR_OSSM_T4 (id NUMBER);`부터 스크립트 끝까지(루틴·패키지·트리거·익명 블록 포함)가 한 문장으로 가서 ORA-03405였다.
  그 뒤 `SELECT`에서 Ctrl+Enter를 눌러도 같은 글이 갔다.
- 근본 원인: 방언의 `IF` 조건(`BEGIN_BLOCK`, 접미 `[END 아님] IF [EXISTS 아님]`)은 `IF` 다음 한 낱말만 본다. `IF EXISTS`(`ALTER`·`DROP`)는 비켜 가지만
  `IF NOT EXISTS`는 `NOT`에서 블록을 열고, 그 블록을 닫을 `END`가 없다. 같은 원인: `IF NOT EXISTS`를 쓰는 23ai `CREATE` 모두(표, 뷰, 시퀀스, 루틴,
  패키지, 패키지 본문, 형식, 트리거 등).
- 고침: `OracleSQLDialect`에 `END_BLOCK` 조건 `CREATE` … `IF NOT EXISTS`. `EXISTS`가 `NOT`에서 열린 블록을 닫는다(BigQuery 방언이 같은 절에 쓰는 방식).
  `IF` 조건을 `IF NOT` 다음 낱말까지 보게 바꾸는 길은 PL/SQL `IF NOT x THEN`의 블록을 여는 때를 모든 문장에서 늦추므로 쓰지 않았다.
- 그 조건만으로는 듣지 않았다(고친 빌드에서 확인): 조건 묶음의 트라이(`TokenPredicateSet`)가 `EXISTS`와 `IF` 조건의 "`EXISTS` 아님"을 같은 열쇠로
  보아(`ExactTokenEntryComparator`가 뒤집힘을 비교하지 않음) 새 조건이 "`EXISTS` 아님" 마디 밑에 들어갔다. 그래서 `EXISTS`에서는 맞지 않고, `CREATE`
  문장 안의 `IF NOT (…)`에서는 `NOT` 다음 낱말에 맞아 `IF` 블록을 닫았다(`CREATE PROCEDURE … BEGIN IF NOT (1 = 1) THEN … END IF; END;`가 `END IF;`에서
  나뉨). 비교기가 뒤집힘도 마지막에 비교하게 고쳤다(공유 `model.sql`). 지금 있는 조건 묶음 가운데 뒤집힌 낱말(`tt.not`)을 쓰는 것은 Oracle·Altibase의
  `IF` 조건뿐이고, 같은 자리에 같은 낱말의 뒤집히지 않은 열쇠가 없으므로 다른 방언의 트라이는 그대로다(아래 다른 DB 비교).
- 그다음 `CREATE PACKAGE IF NOT EXISTS p AS PROCEDURE a; END;`가 첫 `;`에서 나뉘었다: `PACKAGE` 낱말이 연 머리 블록을 `IF` 조건의 `BEGIN_BLOCK`이
  내리고(조건이 블록을 열 때 머리를 모두 내림) `EXISTS`는 `IF` 블록만 닫았다. `SQLScriptParser`는 이제 `BEGIN_BLOCK`이 연 블록을 `END_BLOCK`이 닫으면
  그 블록을 열기 전 블록(내린 머리 포함)으로 돌아간다. 이 길은 `BEGIN_BLOCK` 블록을 `END_BLOCK` 조건이 닫을 때만 타며 지금은 Oracle의 이 조건뿐이다
  (Altibase의 `END_BLOCK`은 루틴 머리를, BigQuery의 것은 `IF` 낱말이 연 블록을 닫는다). `IF` 조건을 늦추는 길(`IF` 뒤 두 낱말을 보고 열기)은 시험해 보지
  않고 버렸다: `CREATE PROCEDURE` 안의 `IF v IS NULL THEN`에서 `IS`가 `BLOCK_HEADER` 조건과 겹쳐 두 조건이 함께 맞으면 평가기가 아무것도 하지 않아
  `IF` 블록이 열리지 않는다.
  Altibase 방언은 같은 `IF` 조건을 갖지만 Altibase 7.3은 `IF NOT EXISTS`를 받지 않아(`CREATE TABLE IF NOT EXISTS …`가 서버에서 구문 오류 200705, 확인)
  바꾸지 않았다.

**확인(고친 빌드, 1521, 앱 안 시험 에이전트):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 1: 형식·패키지 구현 함수 넷 F5 | `;` 없이 감, 넷 모두 PLS-00103 INVALID | `;`를 붙여 감. 집계 함수 둘·다형 표 함수 VALID, `SELECT CHR_OSSM_AF(level) …`가 10. 없는 형식을 쓴 `PIPELINED USING`은 PLS-00201(구문 오류 아님) |
| 1: 그 함수에서 Ctrl+Enter | 같은 글(`;` 없음) | 그 함수 하나(`;` 있음), 성공 |
| 1: `CREATE TABLE … JOIN … USING (n)` | `;` 없이 감 | 같음 |
| 2: 형식 본문 둘(멤버 넷, 생성자·자바 호출 명세·`CASE … END CASE`가 든 것) F5 | 첫 `END;`에서 나뉨, PLS-00103·ORA-00900 | 한 문장씩, 둘 다 VALID |
| 2: 멤버 안에서 Ctrl+Enter | 그 멤버만 가서 ORA-00900 | 형식 본문 전체 |
| 3: 안쪽 서브프로그램 루틴, 두 단계(`IF NOT (…)`·`ELSIF`·`LOOP`·앞선 선언), 선언부 C 호출 명세 F5 | 안쪽 `END;`에서 나뉨, PLS-00103·PLS-00201 | 루틴마다 한 문장. `CHR_OSSM_NP`·`CHR_OSSM_TWO` VALID(`CHR_OSSM_NF`는 시험 글이 서브프로그램 뒤에 커서를 선언해 PLS-00103, 글은 통째로 감) |
| 3: 안쪽 서브프로그램 줄에서 Ctrl+Enter, 위·아래 `SELECT`에서 Ctrl+Enter | — | 루틴 전체, 위·아래는 그 `SELECT` 하나 |
| 4: 23ai `IF NOT EXISTS` 표·루틴·뷰·시퀀스·패키지·패키지 본문·형식·트리거, `ALTER … IF EXISTS`, `DROP … IF EXISTS`, 익명 블록 F5(18문장) | 2문장, 둘째에 나머지 모두(ORA-03405) | 18문장, 만든 것 모두 VALID |
| 4: 그 뒤 `SELECT`·`CREATE PACKAGE IF NOT EXISTS`에서 Ctrl+Enter | 나머지 모두 | 그 문장 하나 |
| 고치기 전과 같아야 하는 Oracle 스크립트(`reg2.sql`: 표·루틴·패키지·패키지 본문·형식·트리거 셋·익명 블록 둘·`WITH FUNCTION`·`CASE`), 지난 고침의 호출 명세 스크립트 | — | 문장 글과 줄마다 Ctrl+Enter 결과가 바이트까지 같음. `reg2.sql` F5 15문장 모두 성공, 9개 객체 VALID |
| PostgreSQL(`$$`·`DO`·`BEGIN ATOMIC`), SQL Server(`GO`·`BEGIN … END`·`TRY/CATCH`·`MERGE`), MariaDB(`DELIMITER`·`BEGIN NOT ATOMIC`), Altibase 7.3(외부 프로시저·선언부 루틴·타입세트·패키지 본문·`IF NOT EXISTS`·안쪽 서브프로그램, 그리고 Oracle 시험 스크립트 둘) | — | 문장 글과 줄마다 Ctrl+Enter 결과가 바이트까지 같음(이 방언들은 조건 묶음이 비었거나 바뀐 길에 닿지 않음) |
| 끊었다 다시 연결한 뒤 네 스크립트 나누기 | — | 같음 |

비교는 쿼리 창의 `SqlQueryCommands.extractElements`(F5·Ctrl+Enter가 쓰는 코드)로 고치기 전·뒤 빌드에서 스크립트 전체와 모든 줄의 첫 글자에서 뽑은 문장을
파일로 떨어뜨려 바이트로 비교했다. YashanDB·OceanBase(Oracle 모드)는 시험 서버가 없어 돌리지 않았다: 방언을 물려받으므로 위 Oracle 결과가 그대로 적용된다
(23ai 구문 `IF NOT EXISTS`·다형 표 함수는 그 서버가 받지 않으면 서버 오류로 끝나고 나누기는 같다).

**남은 것(보고만):** 아래 "Oracle 스크립트 나누기 3"에서 고쳤다.
- 초기화 부분이 있는 패키지 본문(`CREATE PACKAGE BODY p AS … BEGIN … END p;`)은 그 `BEGIN … END`가 패키지 블록 안에서 짝을 이뤄 패키지 블록이 닫히지
  않으므로, 뒤 문장이 모두 그 문장에 합쳐진다(고치기 전·뒤 빌드에서 확인, 이번 고침과 무관. 고친 빌드에서 F5하면 패키지 본문이 PLS-00103으로 INVALID).
- 익명 블록과 트리거의 `DECLARE` 안 서브프로그램은 이 고침의 길이 아니라 `AS|IS` 앞붙이 규칙(`getInnerBlockPrefixes`)으로 나뉜다. 한 단계는 맞게
  나뉘었다. 두 단계로 겹친 것(`DECLARE PROCEDURE a IS PROCEDURE b IS BEGIN … END; BEGIN b; END; BEGIN a; END;`)은 `a`의 `END;`에서 나뉜다(고친 빌드의
  나누기로 확인, 그 규칙은 바꾸지 않았으므로 고치기 전에도 같다고 본다).

### Oracle 스크립트 나누기 3 (2026-11-25)

위 "남은 것" 두 가지(`chromite/oracle-script-split-blocks`, 발견마다 커밋 하나). 고치기 전 빌드(`origin/command` `96040426b6`)에서 1521 Oracle 26ai,
앱 안 시험 에이전트로 F5·Ctrl+Enter를 눌러 둘 다 재현했다. 서버에 간 문장은 쿼리 관리자 기록에서 읽었다.

**1. 초기화 부분이 있는 패키지 본문**
- 재현: `CREATE PACKAGE BODY CHR_OSSB_PI AS … BEGIN g_n := 0; … EXCEPTION … END CHR_OSSB_PI;` 뒤의 `SELECT` 둘, 패키지 명세, 초기화 부분 없는 패키지
  본문까지 한 문장으로 가서 서버가 본문을 PLS-00103(`SELECT`)으로 INVALID로 만들었다. 초기화 부분만 있는 본문(`AS BEGIN … END;`)도 스크립트 끝까지
  삼켰다. 뒤 `SELECT`에서 Ctrl+Enter를 누르면 그 `SELECT` 대신 패키지 본문이 망가진 글로 다시 만들어졌다.
- 근본 원인: 패키지 본문의 블록 조건은 문장 머리(`CREATE … PACKAGE BODY`)에서 블록을 열고(`BEGIN_BLOCK`) `BEGIN`/`END`의 짝을 셌다. 서브프로그램은
  `BEGIN … END`가 짝을 이루지만 초기화 부분의 `BEGIN`은 자기 `END`가 없다(본문의 `END`가 둘을 함께 닫는다). 그래서 블록이 닫히지 않았다. 같은 원인:
  초기화 부분이 있는 모든 패키지 본문(`EXCEPTION`이 있든 없든, 선언 없이 초기화 부분만 있든, 23ai `IF NOT EXISTS`든). 형식 본문에는 초기화 부분이 없어
  닿지 않는다. Altibase 방언도 같은 조건을 써서 같다(아래).
- 고침: 패키지 본문을 루틴과 같은 모양으로 본다. 본문의 `AS|IS`가 선언부 머리를 열고(`BLOCK_HEADER`), 초기화 부분의 `BEGIN`이나 본문의 `END`가 그 머리를
  닫는다. 선언부의 서브프로그램은 지난 고침의 겹친 머리(`NESTED_BLOCK_HEADER`)를 열어 그 `BEGIN`이 본문 머리를 닫지 않고, 서브프로그램의 호출 명세
  (`FUNCTION f RETURN NUMBER AS LANGUAGE JAVA …;`)는 그 서브프로그램 머리만 닫는다(`END_BLOCK`).
  - `OracleSQLDialect`: 패키지 본문의 `BEGIN_BLOCK` 조건을 지우고, `BLOCK_HEADER`·`NESTED_BLOCK_HEADER`·호출 명세 `END_BLOCK` 조건의 머리에
    `CREATE … PACKAGE BODY`를 더했다.
  - `SQLScriptParser`: `PACKAGE` 낱말(방언의 블록 머리 낱말)이 문장 맨 바깥에 이미 머리를 열어 둔 채 `AS`가 온다. `BLOCK_HEADER` 조건이 맞을 때 열린
    블록이 문장 맨 바깥에서 머리 낱말이 연 머리면 그 머리를 조건의 머리로 바꾼다. 바꾸지 않으면 그 머리가 본문의 `END` 뒤에도 남는다.
- 공유 파서의 바뀐 길에 닿는 방언: `BLOCK_HEADER` 조건을 가진 Oracle(YashanDB와 OceanBase Oracle 모드가 물려받음)과 Altibase 계열. Oracle 루틴은 첫
  `AS|IS` 앞에 머리 낱말(`DECLARE`·`PACKAGE`)이 없다. Altibase의 루틴·트리거도 같다(맨 바깥 머리 낱말 뒤의 `AS|IS`라도 그 머리를 닫는 `BEGIN`이 조건의
  머리도 닫아 같은 자리에서 끝난다). 아래 비교에서 Altibase 스크립트는 바이트까지 같다.
- Altibase(같은 원인, 따로 커밋): Altibase 7.3도 초기화 부분이 있는 패키지 본문을 받는데(VALID, 확인) `AltibaseSQLDialect`가 같은 `BEGIN_BLOCK` 조건을
  써서 `CREATE PACKAGE BODY … BEGIN v := 1; END;` 뒤의 문장을 모두 삼켰다(3문장, 확인). 같은 방법으로 고쳤다: 그 조건을 지우고 `BLOCK_HEADER`와 외부
  루틴 `END_BLOCK`(`AS|IS LANGUAGE`)의 머리에 `CREATE … PACKAGE BODY`를 더하고, 패키지 본문에만 `NESTED_BLOCK_HEADER` 조건을 두었다(Altibase는 루틴
  선언부의 서브프로그램을 받지 않는다). 그 조건의 `AS|IS LANGUAGE`는 한 낱말을 보므로 본문 `AS` 바로 뒤에 `language`라는 변수를 선언하면 본문이 그
  선언의 `;`에서 끝난다(루틴은 지난 고침부터 같음).

**2. `DECLARE` 안 서브프로그램(익명 블록, 트리거)**
- 재현: `DECLARE PROCEDURE a IS PROCEDURE b IS BEGIN … END; BEGIN b; END; BEGIN a; END;`가 `a`의 `END;`에서 나뉘어 첫 조각이 PLS-00103(ORA-06550)으로
  실패했다. 보고보다 넓었다: 한 단계라도 서브프로그램이 선언을 가지면(`PROCEDURE a IS s VARCHAR2(10) DEFAULT 'x'; BEGIN … END;`) 같은 자리에서 나뉘었고,
  세 단계·커서·형식·앞선 선언이 섞인 블록은 다섯 조각, 두 단계 서브프로그램을 가진 트리거는 둘로 나뉘었다(트리거는 첫 조각으로 INVALID). 안쪽에서
  Ctrl+Enter를 누르면 그 조각만 갔다.
- 근본 원인: `DECLARE`는 방언의 블록 머리 낱말로 머리를 열고, `SQLScriptParser`는 그 안의 `BEGIN`이 바로 앞 낱말이 `AS|IS`(`getInnerBlockPrefixes`)일 때만
  안쪽 서브프로그램의 것으로 보고, 아니면 `DECLARE` 머리를 닫았다. 선언 뒤의 `BEGIN`(앞 낱말이 `DEFAULT`·`NUMBER` 등)이나 안쪽 서브프로그램의 `END;` 뒤에
  오는 바깥 서브프로그램의 `BEGIN`이 `DECLARE` 머리를 닫아, 그 서브프로그램의 `END;`에서 문장이 끝났다. 앞 낱말 하나로는 서브프로그램이 몇 단계 열려
  있는지 알 수 없다. 지난 고침의 겹친 머리(`NESTED_BLOCK_HEADER`)는 독립 루틴의 머리 안에서만 열렸다.
- 고침: `DECLARE` 머리 안에서도 서브프로그램이 겹친 머리를 연다.
  - `OracleSQLDialect`: `NESTED_BLOCK_HEADER` 조건과 호출 명세 `END_BLOCK` 조건의 머리에 `DECLARE`(익명 블록)와 `CREATE … TRIGGER`를 더하고,
    `NESTED_BLOCK_HEADER`의 앞 낱말에 `DECLARE`를 더했다(`DECLARE PROCEDURE …`). 호출 명세 조건이 없으면 `DECLARE PROCEDURE c IS LANGUAGE C …;`
    (Oracle이 받음, 확인)의 머리가 닫히지 않아 뒤 문장을 삼킨다.
  - `SQLScriptParser`: `DECLARE` 낱말이 연 머리에서도 `NESTED_BLOCK_HEADER`가 서브프로그램 머리를 연다(머리 블록이 연 낱말을 기억한다). 서브프로그램
    머리는 그 `AS|IS`에서 선언부가 되는데, 전에는 루틴의 `BLOCK_HEADER` 조건이 맞을 때였다. 익명 블록·트리거에는 그 조건이 없고(트리거에 더하면
    `REFERENCING … AS`에서 머리가 열린다), 방언의 안쪽 블록 앞붙이(`getInnerBlockPrefixes`, `AS|IS`) 낱말로 본다. 루틴·패키지 본문에서는 그 낱말마다
    `BLOCK_HEADER`가 맞으므로 같다.
  - `BEGIN`으로 시작하는 블록이나 꼬리표(`<<l>> DECLARE`)로 시작하는 블록은 조건의 머리가 아니라 예전 규칙 그대로다(아래 "남은 것").
- 공유 파서의 바뀐 길에 닿는 방언: `NESTED_BLOCK_HEADER` 조건을 가진 방언만 서브프로그램 머리를 열므로 Oracle(YashanDB와 OceanBase Oracle 모드가
  물려받음)뿐이다. `beginToken`을 머리 블록에도 적는 것은 `CASE` 비교(`DECLARE`·`PACKAGE`는 `CASE`가 아님)에 닿지 않는다.

**확인(고친 빌드, 1521, 앱 안 시험 에이전트):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 패키지 본문 다섯(초기화 부분에 `FOR … LOOP`·`CASE … END CASE`·`IF`·`EXCEPTION`, 세 단계 서브프로그램·앞선 선언·커서·형식·자바 호출 명세가 든 것, 초기화 부분 없는 것, 초기화 부분만 있는 것, 소문자·이름 없는 `END`, 23ai `IF NOT EXISTS`)과 명세·`SELECT` 스크립트 F5 | 6문장, 두 본문이 뒤 문장을 삼켜 PLS-00103 INVALID | 17문장, 패키지·본문 열 개 모두 VALID |
| 초기화 부분 안, 아래 `SELECT`, 맨 위·맨 아래 `SELECT`에서 Ctrl+Enter | 아래 `SELECT`에서 본문이 다시 감 | 그 본문 하나, 그 `SELECT` 하나 |
| 지난 고침의 `mixed.sql`(끝에 초기화 부분 있는 본문) | 10문장(본문이 마지막 `SELECT`를 삼킴) | 11문장 |
| 1(Altibase 7.3): 초기화 부분(`IF`·`FOR … LOOP`·`EXCEPTION`)과 서브프로그램이 든 본문, 초기화 부분 없는 본문, 명세·`SELECT` 스크립트 F5 | 3문장(본문이 뒤를 삼킴) | 7문장, 패키지·본문 넷 모두 VALID(`SYS_PACKAGES_` STATUS 0). 초기화 부분 안 Ctrl+Enter는 그 본문, 아래 `SELECT`는 그 하나 |
| 2: 익명 블록 넷(서브프로그램 0·1·2·3단계, 커서·형식·`SUBTYPE`·앞선 선언 섞임), 트리거 둘(`DECLARE`에 서브프로그램 1·2단계), `BEGIN` 안 `DECLARE`, 루틴 본문 안 `DECLARE` 스크립트 F5 | 26문장, 한 단계(선언 있음)부터 `PLS-00103`(ORA-06550)로 멈춤 | 18문장, 모두 성공. 세 단계 블록이 표에 3을 넣음, 트리거 둘·루틴 VALID |
| 2: 안쪽 서브프로그램 줄, 세 단계의 가장 안쪽 줄, 트리거 안쪽 줄에서 Ctrl+Enter / 위·아래 `SELECT`에서 | 그 조각만 감(ORA-06550, 트리거 INVALID) | 블록·트리거 전체 / 그 `SELECT` 하나 |
| 2: 앞선 선언과 C 호출 명세를 가진 서브프로그램, 소문자 세 단계 함수, 루틴 본문 안 `DECLARE` 함수 F5 | 14문장(조각남, 1만 고친 빌드: 1은 이 모양에 닿지 않음) | 10문장(꼬리표 블록은 아래 "남은 것"). 꼬리표 블록을 뺀 7문장 F5 모두 성공 |
| 2: `DECLARE` 안 C·자바 호출 명세(익명 블록), C 호출 명세(트리거) | 바르게 나뉨(자바는 서버가 ORA-06550) | 같음(바이트까지) |
| 지난 두 고침의 참조 스크립트 나머지(Oracle 일반 단위·호출 명세·겹친 서브프로그램·형식 본문·`IF NOT EXISTS`, PostgreSQL, SQL Server, MariaDB·MySQL 8.4(저장 프로그램 규칙과 DDL 글), Altibase 7.3), 끊었다 다시 연결한 뒤 | — | 문장 글과 줄마다 Ctrl+Enter 결과가 바이트까지 같음(1은 1의 스크립트만, 2는 2의 스크립트만 달라짐) |

비교는 지난 고침과 같은 방법(`SqlQueryCommands.extractElements`로 스크립트 전체와 모든 줄의 첫 글자에서 뽑은 문장을 바이트로 비교)이다. 고치기 전 빌드의
덤프는 지난 고침이 남긴 참조 덤프 115개와 바이트까지 같았다.

**남은 것(보고만):**
- 꼬리표로 시작하는 블록(`<<outer>> DECLARE …`)은 조건의 머리(`DECLARE`)가 아니라 예전 규칙으로 나뉘어 두 단계 서브프로그램에서 여전히 나뉜다.
  `BEGIN`으로 시작하는 블록 안 `DECLARE`도 예전 규칙이다(시험한 두 단계 모양은 바르게 나뉨). 조건 머리에 넣지 않은 것은 그 블록들에서 호출 명세 조건이
  닿지 않아 `DECLARE PROCEDURE c IS LANGUAGE C …;`가 뒤 문장을 삼키기 때문이다.
- 복합 트리거(`CREATE TRIGGER … COMPOUND TRIGGER g NUMBER; PROCEDURE p IS … BEFORE STATEMENT IS BEGIN … END BEFORE STATEMENT; END;`)는 첫 선언의 `;`에서
  나뉜다(고치기 전·뒤 같음). 복합 트리거에는 블록 조건이 없다.
- 한 줄에 `;`가 둘 있는 줄의 가운데(`PROCEDURE q IS BEGIN NULL; END q;`의 `END q` 위)에서 Ctrl+Enter를 누르면 앞 `;` 뒤의 `END q`만 간다. 줄 첫 글자에서는
  루틴 전체가 간다. 이번 두 고침과 관계없이 지난 고침의 독립 루틴에서도 같다(고친 빌드에서 확인). 2026-12-27에 고쳐 루틴 전체가 간다(아래 "SQLite 스크립트 나누기").

### 저장 루틴 DDL 글을 그대로 실행 (MySQL·MariaDB, SQL Server)

**보고(앱 변경 181 후속, 2026-11-25):** DDL 보기 글을 복사해 다른 쿼리 창에 붙이고 고쳐 F5로 실행하는 사용(앱 변경 181)에서 위 절의 두 항목.

**고치기 전 확인(26.1.8 = `origin/command` bdb0ab42a6와 같은 앱 코드, 시험 DB `chr_ddl_text_runs_as_pasted`):**
- MariaDB 11·MySQL 8.4: 프로시저·함수의 DDL 보기 글이 본문의 `;`마다 나뉘어(프로시저 하나가 24문장) 1064. 트리거·이벤트는 4·3문장으로 나뉘고, 그 전에
  이름에 DB가 없어 DB를 고르지 않은 새 창에서 1046(No database selected). 본문 없는 프로시저(`… SELECT 'single;v1'`)와 뷰는 됐다.
- SQL Server 2022: 새 쿼리 창은 연결 기본 DB(`master`)에 있다. 붙여 실행한 프로시저·함수는 **`master`에 만들어졌다**(카탈로그로 확인). 뷰(`ALTER VIEW`)·
  트리거는 표가 `master`에 없어 208·8197. 표의 DDL은 세 부분 이름이라 객체의 DB를 가리킨다. CREATE 대상 창도 기본 DB(`master`)에 열리고 글에 `USE`가 없었다.
  ALTER 대상·Modify는 이미 `USE <db>` / `GO`로 시작했다(보고와 다름).
- 쿼리 창은 스크립트의 `USE`와 `GO`를 처리하고, 실행 뒤 세션의 DB를 다시 읽어 상태 줄과 DB 고르기에 보인다(`SqlEditorPanel.readSessionDefaults`).

**근본 원인:**
- MySQL 방언에는 블록이 없다(`MySQLDialect.getBlockBoundStrings` = null). 그래서 쿼리 창과 모든 스크립트 나누기(`SQLScriptParser`)가 `BEGIN … END` 본문 안의 `;`에서
  문장을 나눴다. Modify는 본문을 `DELIMITER $$` … `DELIMITER ;` 사이에 두어 피해 갔다(`SourceScripts.renderScript`). 블록 낱말로 `BEGIN`/`END`를 더할 수는 없다:
  MySQL의 `BEGIN;`·`BEGIN WORK;`는 트랜잭션 시작이라 뒤 문장을 모두 삼키고, `IF(…)`·`REPEAT(…)`는 함수다.
- SQL Server 루틴·뷰·트리거의 글은 `sys.sql_modules`의 원문이라 DB 이름이 없고 넣을 수도 없다(`CREATE PROCEDURE`는 스키마까지만). 그 글을 내주는 DDL 보기·
  CREATE 대상은 Modify와 달리 `USE` 배치를 붙이지 않았다(`ObjectScripts.generateCreate`).
- 같은 원인(글이 DB를 말하지 않음)이 MySQL·MariaDB의 트리거(`SHOW CREATE TRIGGER`의 원래 문장)와 이벤트(모델이 `CREATE EVENT 이름`으로 만듦)에도 있었다.
  프로시저·함수의 글은 이미 DB 이름을 붙였다(`MySQLProcedure.normalizeCreateStatement`). 뷰의 글은 연결의 기본 DB에 걸린 이름이 빠져 있었다
  (2026-12-20 결함 538에서 고침, [table-ddl-read-errors.md](table-ddl-read-errors.md) "MySQL·MariaDB 뷰의 이름"). 표의 글(`SHOW CREATE TABLE`)은
  서버가 표 이름에 DB를 붙이지 않는다.

**고친 것:**

| 위치 | 바꾼 것 |
|---|---|
| `MySQLDialect.makeDialectSkipTokenPredicatesImpl` (새) | 저장 프로그램 머리(`CREATE [OR REPLACE] [DEFINER = 사용자] [AGGREGATE] PROCEDURE\|FUNCTION\|TRIGGER\|EVENT`, `ALTER [DEFINER = 사용자] EVENT`)로 시작한 문장에서만: `BEGIN`·`CASE`가 블록을 열고 `END`가 닫는다. `END IF\|LOOP\|WHILE\|REPEAT\|FOR`는 `END`가 닫은 것을 다음 낱말이 다시 연다(그 낱말들은 함수·절로도 쓰여 여는 낱말로 둘 수 없음). Oracle·Altibase 방언과 같은 건너뛸 토큰 조건이다 |
| `MySQLEvent.getObjectDefinitionText` | 이벤트 이름에 DB 이름 |
| `MySQLTrigger.getObjectDefinitionText` | 트리거 이름에 DB 이름이 없으면 붙임. DB를 붙인 트리거의 `ON 표`는 서버가 그 DB에서 찾는다(MySQL 8.4, 현재 DB 없는 세션에서 확인) |
| `SourceScripts.inObjectDatabase` (새), `ObjectScripts.generateCreate`·`generate` | SQL Server의 DDL 보기·CREATE 대상(창·클립보드)·Copy Special DDL·Generate SQL DDL(객체 하나) 글을 Modify와 같은 `USE <db>` / `GO` 배치로 시작하고 끝에 `GO`. 데이터베이스 자신과 다른 DB 종류의 글은 그대로 |

- **나누기를 고친 이유(`DELIMITER`를 글에 넣지 않은 이유):** 글에 `DELIMITER`를 넣으면 앱이 만든 글만 실행되고, 사용자가 직접 쓰거나 다른 곳에서 붙인 루틴은 여전히
  잘린다. 방언이 본문을 알아보면 둘 다 된다. `DELIMITER`를 쓴 스크립트는 전과 같다(구분자가 `$$`면 본문의 `;`는 처음부터 구분자가 아님).
- **창의 DB는 숨겨 바꾸지 않는다:** CREATE 대상 창은 전처럼 기본 DB에 열린다. 글의 `USE`를 실행하면 창의 세션이 그 DB로 가고 상태 줄이 그 DB를 보인다.
  2026-12-01(앱 변경 #199): CREATE 대상·SQL 생성 ▸ DDL(객체 하나) 창은 객체의 DB를 실행 기준으로 가진다(`QueryWindows.openPlacedScript`). 주 세션을 함께 쓰는 창에서
  그 `USE`가 공유 세션을 옮겨 그 세션을 쓰는 창이 모두 따라갔기 때문이다. 그런 창은 그 DB로 연 자기 세션에서 돌고, 글의 `USE`는 그대로 둔다
  ([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창").
- **남은 것:** Ctrl+Enter(현재 문장)는 커서 위의 빈 줄부터 문장을 찾으므로(`extractQueryAtPos`, upstream) 본문의 빈 줄 뒤에 커서를 두면 본문 조각을 실행한다.
  Oracle 본문과 같은 동작이다. MariaDB의 이름 없는 블록(`BEGIN NOT ATOMIC … END`)은 아래 "본문 안의 END IF와 MariaDB의 단독 복합문".
  Generate SQL DDL에서 SQL Server 개체 여러 개를 고르면 개체 사이에 `GO`가 있고 개체 글 뒤에 `;`가 없다([table-list-ddl.md](table-list-ddl.md) "배치 구분자").

**확인 (2026-11-25, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, GCP 시험 VM):**

| 경우 (DDL 보기 → 복사 → 새 쿼리 창에 붙임 → 이름·표지 고침 → F5) | 고치기 전 | 고친 뒤 |
|---|---|---|
| MariaDB 11 / MySQL 8.4 프로시저(중첩 `BEGIN`, 이름표, 처리기, `IF`·`CASE` 문과 식·`WHILE`·`REPEAT`·`LOOP`, 문자열·주석 안의 `;`, `IF(…)`·`REPEAT(…)` 함수) | 24문장, 1064 | 1문장, 만들어짐 |
| 함수(`CASE` 식) | 4문장, 1064 | 1문장, 만들어짐 |
| 트리거(`BEGIN … END IF … END`) | 4문장, 1046 | 1문장, 이름 `chr_ddl_text_runs_as_pasted.chr_trg`, 그 DB에 만들어짐 |
| 이벤트(`DO BEGIN … END`) | 3문장, 1046 | 1문장, DB 이름 붙은 이름, 만들어짐 |
| 본문 없는 프로시저, 뷰 | 됨 | 됨 |
| 같은 글을 두 번 왕복(MariaDB `CREATE OR REPLACE`, MySQL `DROP … IF EXISTS` 추가) 뒤 다시 연 DDL 보기 | — | 앱이 쓴 줄이 쌓이지 않음(이름 주석, `DELIMITER`, DB 이름 모두 한 번) |
| 회귀 스크립트(`BEGIN;`·`BEGIN WORK;` 트랜잭션, `IF(…)`·`REPEAT(…)`·`CASE` 식, `DROP … IF EXISTS`, `DELIMITER $$` 루틴, `CREATE DEFINER = CURRENT_USER`, `CREATE OR REPLACE DEFINER=…`, 본문 한 줄 트리거, `ALTER EVENT … DO BEGIN … END`, 루틴 뒤 문장) | 40문장 | 21문장(루틴마다 1), 두 서버에서 모두 실행됨, 결과 표 4개 값이 같음 |
| SQL Server: `master`에 있는 새 창에 프로시저·함수 글 | `master`에 만들어짐 | `Changed database context to 'chr_ddl_text_runs_as_pasted'`, 그 DB에서 실행(이미 있어 2714), `master`에 새 개체 없음. 상태 줄·DB 고르기가 그 DB를 보임 |
| SQL Server 뷰·트리거·표 | 208·8197·2714(`master`) | 그 DB에서 실행 |
| SQL Server 새 이름(`chr_p1d`)으로 고쳐 실행 | — | 객체의 DB에 만들어짐(카탈로그) |
| CREATE 대상 창 / ALTER 대상 창 | `master`, `USE` 없음 / 객체 DB, `USE` 있음 | `master`, 글이 `USE … GO`로 시작 / 같음 |
| SQL Server 왕복 두 번 | — | `USE`·`GO`는 저장되지 않음. 뷰는 이름 주석 줄이 실행할 때마다 한 줄씩 늘어남(아래) |

- **고치지 않은 것(이 변경 밖):** SQL Server 뷰의 DDL 보기 글 맨 앞 이름 주석(`-- dbo.chr_v 소스`)은 서버가 뷰 정의에 함께 저장해, 붙여 실행할 때마다
  다시 연 글에 한 줄씩 늘었다(세 번째 글에 세 줄). 이 변경 전에도 같다(주석이 같은 배치에 있었음). `DBStructUtils.generateTableListDDL`(255–259행)은 정의가 이미
  그 주석으로 시작하면 다시 붙이지 않으려 하지만, 주석 끝의 줄 바꿈이 운영체제 줄 바꿈(`\r\n`)이고 쿼리 창이 보낸 정의는 `\n`이라 비교가 맞지 않는다.
  공용 모델 코드라 고치지 않았다. MariaDB·MySQL 뷰는 주석을 저장하지 않는다. 뒤에 고쳤다: 2026-11-25에 한 번만 보이게, 2026-12-20(작업 586)에 SQL Server
  뷰 앞에는 이름 줄을 쓰지 않게([swing-explorer-object-actions.md](swing-explorer-object-actions.md) "DDL 글의 객체 이름 줄").
- 회귀 테스트는 실행하지 않았다.

### PostgreSQL 스크립트 나누기: BEGIN ATOMIC 본문과 달러 따옴표 본문 (2026-12-20)

**결함(522, 520에서 발견):** psql에서는 되는 스크립트가 쿼리 창 스크립트 실행(F5)·현재 문장(Ctrl+Enter)·DDL 탭·Generate SQL 글에서 잘못 나뉘었다.
1. SQL 표준 본문(`CREATE FUNCTION|PROCEDURE … BEGIN ATOMIC … END`, PostgreSQL 14)이 본문 안의 `;`마다 나뉘었다(함수 둘째 문장이 있으면 2문장, 프로시저 3문장).
   첫 조각이 `syntax error at end of input`(42601)으로 실패했다.
2. 기본 설정("`$$`를 코드 블록으로")에서 본문 안 `--` 주석이 같은 줄의 닫는 꼬리표를 가렸다(`AS $$ SELECT 1; -- 메모 $$;`, `… END; -- 메모 $function$;`).
   본문이 닫히지 않아 뒤 문장이 모두 한 문장으로 합쳐졌다.

**근본 원인:**
- PostgreSQL 방언에는 블록이 없다(`BLOCK_BOUND_KEYWORDS`가 비어 있음). `BEGIN`을 블록 낱말로 더할 수 없다: `BEGIN;`·`BEGIN ISOLATION LEVEL …`은 트랜잭션 시작이다.
  그래서 `BEGIN ATOMIC` 본문 안의 `;`에서 문장이 끝났다.
- 코드 블록 방식에서 `SQLDollarQuoteRule`은 여는 꼬리표만 토글 토큰으로 돌려주고, 본문은 다른 규칙이 보통 SQL처럼 읽는다. 줄 주석 규칙은 줄 끝까지,
  문자열·블록 주석 규칙은 닫는 글자까지 읽으므로 그 안에 든 닫는 꼬리표를 넘어갔다. 서버에게 본문은 문자열이라 그 안의 무엇도 주석이 아니고, 꼬리표가
  어디에 있든 본문을 닫는다. 같은 원인: 본문 안의 문자열(`'…$$`), 블록 주석(`/* … $$`), 꼬리표에 붙은 낱말(`x$$`). 문자열 방식(`postgresql.dd.*.string`)은
  본문을 한 토큰으로 읽어 이 결함이 없었다.

**고친 것:**

| 위치 | 바꾼 것 |
|---|---|
| `PostgreDialect.makeRoutineBodyPredicates` (새, 생성자에서) | `CREATE [OR REPLACE] FUNCTION\|PROCEDURE`로 시작한 문장에서만 `BEGIN ATOMIC`이 블록을 열고 `END`가 닫는다. `CASE`도 블록을 열어 `CASE … END`의 `END`가 본문을 닫지 않는다. MySQL·Oracle 방언과 같은 건너뛸 토큰 조건이다 |
| `TPRuleBasedScanner.enterQuotedBody` (새) | 규칙이 알린 본문 끝을 범위 끝처럼 다룬다: 본문 안의 어떤 토큰도 그 끝을 넘지 못하고, 스캔이 끝에 닿으면 거기서 닫는 꼬리표 토큰이 시작한다. 본문은 겹칠 수 있다 |
| `SQLDollarQuoteRule` | 코드 블록 방식의 여는 꼬리표에서 같은 꼬리표를 찾아 본문 끝을 스캐너에 알린다. 닫는 꼬리표가 없으면 전과 같다(맨 바깥). 본문 안에서 그 본문이 끝나기 전에 닫히지 않는 꼬리표는 본문의 글자다 |
| `SQLScriptParser` | 블록 토글이 연 본문 안의 토큰은 방언의 블록 조건에 넣지 않는다. PL/pgSQL 본문의 `END`가 위 조건으로 블록을 닫지 않게 한다 |

- **조건을 생성자에서 만든 이유:** MySQL·Oracle은 연결할 때(`initDriverSettings`) 규칙 관리자로 낱말의 토큰 종류를 붙여 조건을 만든다. 여기 낱말은 종류 없이
  글자만 맞춘다(따옴표 문자열·따옴표 이름은 따옴표가 붙어 맞지 않음). 그래서 연결 전에 만든 방언 객체에서도 같고, 다시 연결해도 같다.
- **`BEGIN ATOMIC` 블록의 자리:** 조건의 머리가 `CREATE … FUNCTION|PROCEDURE`라 트랜잭션 명령(`BEGIN;`, `BEGIN WORK`, `BEGIN ISOLATION LEVEL …`, `START TRANSACTION`/`END`)과
  `DO $$ … $$`·`$$` 본문 안의 `BEGIN`/`END`는 블록이 아니다.
- **남은 것:** `BEGIN ATOMIC` 본문 안에서 따옴표 없이 `end`를 별칭으로 쓰면(`SELECT 1 AS end`) 본문이 거기서 끝난 것으로 읽힌다(서버도 예약어라 `AS "end"`를 권함,
  서버가 돌려주는 정의 글은 따옴표를 붙인다). 닫히지 않은 맨 바깥 `$$`는 전처럼 코드 블록 방식에서 스크립트 끝까지 한 문장이다.

**확인 (2026-12-20, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, 시험 VM의 PostgreSQL 17·Oracle·SQL Server·MariaDB):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 실행 스크립트(ATOMIC 함수 4·프로시저 1, `--` 뒤 꼬리표 함수 3, PL/pgSQL `CASE … END CASE`, `BEGIN`/`COMMIT`, `BEGIN ISOLATION LEVEL`/`ROLLBACK`, `START TRANSACTION`/`END`, `DO` 둘, `CALL` 둘, 조회 둘) | 14문장, 쿼리 창 F5가 셋째 문장에서 42601 | 25문장(psql과 같음), 모두 실행, 함수 결과·행이 psql 실행과 같음, 열린 트랜잭션 없음 |
| 나누기 스크립트(위 + `BEGIN WORK`, 소문자 `begin`/`end`, `RETURN` 본문, 따옴표 본문, 겹친 `CASE`와 문자열·주석 속 `END;`가 든 ATOMIC, 안쪽 `$q$`가 든 `$outer$`, 주석 속 `$$`) | 기본 14문장 / 문자열 방식 49문장 | 두 방식 모두 39문장, 두 방식의 결과가 같음. 문자열 방식에서 바뀐 것은 ATOMIC 문장뿐 |
| Ctrl+Enter: ATOMIC 함수 첫 줄 / 본문 줄 / `--` 뒤 꼬리표 함수 / 그 뒤 조회 | 첫 조각 42601 / 본문 조각 42703 / 뒤 문장까지 합쳐 실행 / 합친 문장 실행 | 함수 전체 / 함수 전체 / 그 함수만 / 그 조회만 |
| Oracle(`/` 블록, 패키지, 트리거, `q'[…]'`), SQL Server(`GO`, `BEGIN … END`, TRY/CATCH), MariaDB(`DELIMITER`, `BEGIN;`, 루틴) 스크립트 | 12·5·13문장 | 문장 목록과 줄마다 고른 문장이 바이트까지 같음 |
| 다시 연결한 뒤 | — | 같은 나누기 |

### 본문의 CASE … END와 문장 나누기 (2026-12-28)

**결함(작업 963):** `BEGIN … END` 안에 `CASE … END`가 있으면 그 `END`가 `BEGIN`을 닫았다. 그 뒤 첫 `;`에서 문장이 끝나고 본문의 나머지가 따로 실행되는 문장이 됐다.

```sql
IF 1 = 2
BEGIN
  SELECT CASE WHEN 1 = 1 THEN 1 END;
  DELETE FROM t WHERE id > 1;
END
```

첫 조각은 오류 102로 실패한다. "오류가 나면 계속"이면 조건과 관계없이 `DELETE`가 실행됐고, 현재 문장(Ctrl+Enter)은 커서가 `DELETE` 위에 있으면 그것만 실행했다.

**근본 원인:** `END`가 블록 끝 낱말인데 `CASE`는 블록 낱말이 아닌 방언이 많다(`getBlockBoundStrings`에 `BEGIN`/`END`만 있는 SQL Server, Sybase, Firebird, Snowflake와 기본 규칙을 쓰는 방언).
파서는 `END`마다 블록 하나를 닫는데 연 것 가운데 `CASE`는 세지 않았다.

**고친 것(`SQLScriptParser.parseQueryImpl`):**

- 이런 방언에서만(`isCaseEndedLikeBlock`) 열린 블록이나 괄호 안의 `CASE`를 센다. 그 `END`는 `CASE`를 닫는다. 열린 것이 없으면 닫힐 것도 없으므로 세지 않는다. `CASE`를 블록 낱말로 가진 방언과
  블록이 없는 방언은 이 길에 닿지 않는다.
- `WHEN`이 뒤따르지 않은 `CASE`는 이름이다(별칭 `AS case`, `[case]`, 레이블 `case:`). `t.case`와 `END CASE`의 `CASE`도 세지 않는다.
- 끝나지 않은 `CASE`(입력 중이거나 `END`를 빠뜨림)가 뒤의 문장을 삼키지 않는다. 식에는 `;`가 없으므로 `;`나 닫는 괄호가 오면 센 것을 버린다. 절차 언어의 `CASE` 문(`;`·`BEGIN`·`THEN`·`ELSE`·`DO`·`LOOP` 뒤)만
  `;`를 넘어 `END CASE`까지 간다.
- T-SQL에서 `END` 바로 뒤의 `BEGIN`은 새 블록이다(`IF @x = CASE … END BEGIN …`). 전에는 `END CASE`·`END LOOP` 꼴로 보아 블록으로 세지 않아서 그 본문이 첫 `;`에서 나뉘었다.
- `GO`는 끝나지 않은 블록도 끝내고 그 배치는 그대로 보내 서버가 오류를 말하게 한다. 전에는 `END`가 빠진 블록이 `GO`를 넘어 뒤의 배치까지 삼켰고, 블록으로 시작한 스크립트이면 아무것도 보내지 않으면서
  오류도 없었다.

### SQL Server 프로시저·함수·트리거의 본문 (2026-12-28)

**결함(작업 963):** `BEGIN` 없이 쓴 본문이 `;`마다 나뉘었다.

```sql
CREATE PROCEDURE p AS
  SELECT 1;
  DELETE FROM t WHERE id > 1;
  UPDATE t SET v = 'x';
```

현재 문장(Ctrl+Enter)은 커서가 본문의 `DELETE` 위에 있으면 그것만 실행했고, 커서부터 실행(Alt+P)은 `DELETE`와 `UPDATE`를 실행했다. F5는 배치를 묶어 보내 저장은 바르게 했지만 본문의
`UPDATE`를 두고 "WHERE 없는 UPDATE"를 물었다. 본문에 `@set`이나 `@include`로 시작하는 줄이 있으면 F5와 SQL 스크립트 작업도 거기서 나누어, 잘린 프로시저를 저장하고 나머지를 바로 실행했다.

**근본 원인:** T-SQL에서 모듈의 본문은 배치 끝(`GO`나 스크립트 끝)에서만 끝난다. 파서는 그 규칙을 모르고 `BEGIN … END`만 본문으로 보았다.

**고친 것(`SQLScriptParser`).** 파서가 규칙을 하나로 가지고, F5, 현재 문장, 커서부터, 이전·다음 문장, 복사, 행 수, 식, 자동 완성, 이름 이동, 위험한 문 질문, 읽기 전용 판단, Agent,
SQL 스크립트 작업이 모두 그것을 쓴다.

- **정의부터 배치 끝까지가 한 문장이다.** 본문의 `;`, 빈 줄, `END`는 문장을 끝내지 않는다. 배치 구분자가 있는 방언(SQL Server, Sybase)에서만이고, 설정으로 배치 구분자를 끈 연결에서는
  본문의 끝을 알 수 없으므로 전과 같다.
- **정의는 낱말로 찾는다**(`ModuleDefinitionReader`): `CREATE`·`ALTER`·`CREATE OR ALTER`(Sybase는 `CREATE OR REPLACE`) 바로 뒤에 `PROC`·`PROCEDURE`·`FUNCTION`·`TRIGGER`와 이름.
  사이의 주석과 빈 줄은 상관없다. 문자열, 주석, 따옴표로 감싼 이름은 낱말이 아니고, 권한(`GRANT CREATE PROCEDURE TO …`, `… ON DATABASE::d TO …`)은 정의가 아니다.
- **정의 앞의 문장**은 `;`로 끝나면 자기 문장이다. `;`가 없으면 정의와 한 문장이고, 서버가 오류 111로 통째로 거절해 본문이 실행되지 않는다. `CREATE`에서 나누지 않는다.
- **`@`로 시작하는 본문의 줄은 명령이 아니라 글이다.** 줄 맨 앞에 쓴 매개변수 `@set int`도 된다. **`GO` 없이 본문 뒤에 쓴 `@set`·`@include`도 본문으로 가서 서버가 오류 102로 거절하고, 아무것도 실행되지
  않는다.** 명령 앞에 `GO`를 넣어야 한다. 정의 앞의 명령은 전과 같다.
- **커서.** 정의의 첫 글자부터 `GO` 줄까지 어디에 있어도 현재 문장은 모듈 전체이고, 커서부터 실행은 정의에서 시작한다. 선택한 글은 고른 그대로 실행한다. 모듈의 행 수와 식은 서버가 구문 오류로 거절하고
  아무것도 만들지 않는다.
- 커서의 문장을 찾을 때는 커서 위의 마지막 `GO` 뒤에서 `CREATE`·`ALTER` 낱말만 찾아 확인하므로(`findModuleAround`) 긴 스크립트에서도 느려지지 않는다.

Outline과 코드 접기는 연결 없이도 되는 자기 나누기(`SqlFoldParser`)를 써서 `BEGIN` 없는 본문을 문장마다 보인다. 보이기만 하고 실행에는 쓰이지 않는다.

자동 완성과 이름 이동은 모듈 안에서 커서의 문장 하나를 읽는다([swing-sql-completion.md](swing-sql-completion.md) "본문 안의 문장").

**확인 (2026-12-28, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, SQL Server 시험 서버):**

| 경우 | 전 | 지금 |
|---|---|---|
| `BEGIN` 없는 본문, 커서가 본문에 있고 Ctrl+Enter | 그 문장만 실행 | 프로시저를 온전히 만듦 |
| 같은 커서에서 커서부터 실행 | 본문의 나머지를 실행 | 정의부터 배치 끝까지, 그다음 배치 |
| 같은 본문의 F5 | 온전히 만들고 "WHERE 없는 UPDATE"를 물음 | 온전히 만들고 그 질문 없음 |
| 빈 줄로 나눈 본문, 앞에 다른 문장이 있는 정의 | 조각을 실행 | 온전한 정의 |
| 본문의 `@set`·`@include` 줄, F5와 작업 | 잘린 프로시저를 만들고 나머지를 실행 | 오류 102, 아무것도 실행되지 않음 |
| 줄 맨 앞의 매개변수 `@set int` | 명령으로 읽음 | 온전히 만듦 |
| `;` 없는 문장 바로 뒤의 정의 | F5는 오류 111 | 모두 오류 111, 아무것도 실행되지 않음 |
| 커서가 정의 앞의 문장, `GO` 뒤의 문장, 선택한 글 | 그것만 실행 | 같음 |
| 본문에서 행 수, 식 | 그 문장의 행 수 | 오류 156, 만들어진 것 없음 |

- 커서를 3,350개 글의 324,279자리 모두에 두고 비교: 모듈 안의 272,047자리에서 현재 문장이 스크립트를 나눈 문장과 같고, 밖에서는 전과 같거나(51,963) `;` 없는 문장이 뒤의 정의와 한
  문장이 된 것 등 위의 규칙대로 달라졌다(269).
- 방언 44개에 3,293개 글을 나누어 비교: SQL Server와 Sybase만 달라졌다.
- SQL 스크립트 작업의 모든 시나리오가 앞 결과와 같다(저장된 글 끝에 `GO` 앞 줄바꿈이 남는 것만 다름).
- 5,000줄 본문을 나누는 시간은 200~220 ms로 전과 같고, 끝 근처의 현재 문장은 51~101 ms(전 0~114 ms)다.

확인하지 못한 것: Sybase는 서버가 없어 나누기만 비교했다. 회귀 테스트는 실행하지 않았다.

### 닫히지 않은 블록과 트랜잭션의 BEGIN (2026-12-28)

**결함(작업 978):** 문장을 나눌 때 블록이 닫히지 않으면 그 블록과 뒤의 글을 말없이 버렸다.

- `BEGIN; INSERT …; ROLLBACK;`에서 `BEGIN`이 빠졌다(H2 등). `INSERT`는 자동 커밋으로 바로 저장되고 `ROLLBACK`은 아무것도 되돌리지 못했다.
- `BEGIN WORK; …`, `END`를 빠뜨린 블록은 뒤의 문장까지 모두 사라졌다. 쿼리 창은 아무것도 실행하지 않았고, SQL 스크립트 작업은 성공으로 끝났다.

**근본 원인:** 파서는 `BEGIN`을 언제나 블록의 시작으로 보고, `;`가 바로 뒤에 오면 그 낱말만 지웠다. 블록이 열린 채 글이 끝나면 모은 글을 문장으로 돌려주지 않았다.

**고친 것(`SQLScriptParser`):**

- **아무것도 버리지 않는다.** 닫히지 않은 블록은 시작부터 스크립트 끝(배치 구분자가 있으면 `GO`)까지 한 문장으로 서버에 간다. 서버가 구문 오류로 거절하고 아무것도 실행하지 않는다.
- **트랜잭션을 시작하는 `BEGIN`은 블록이 아니라 한 문장이다**(`isTransactionStart`). 뒤에 오는 것으로 가른다.

| `BEGIN` 뒤 | 읽는 법 |
|---|---|
| `;`, 글의 끝 | 문장 |
| `TRANSACTION`, `TRAN`, `WORK` | 문장. 그 낱말 뒤가 `:=`, `=`, `.`, `(`, `%`이면 그 이름의 변수·호출이므로 블록 |
| `READ ONLY`, `READ WRITE`, `ISOLATION LEVEL` | 문장 |
| `DEFERRED`, `IMMEDIATE`, `EXCLUSIVE`와 그 뒤의 `;`나 `TRANSACTION` | 문장 |
| 그 밖(`ATOMIC`, `NOT ATOMIC`, 문장, 이름) | 블록 |

- **`BEGIN`만으로 트랜잭션을 시작하지 않는 방언에서는 위 표를 쓰지 않는다**(`isTransactionStartedByBegin`). T-SQL(SQL Server, Sybase)의 `BEGIN; … END`는 블록이고 트랜잭션은
  `BEGIN TRAN`뿐이며 그 방언의 규칙이 따로 있다. PL/SQL(Oracle, 블록 뒤에 구분자를 쓰는 방언)의 `BEGIN work; END;`는 프로시저 호출이다.
- **GaussDB와 Kingbase는 PostgreSQL과 같다.** 블록 뒤에 구분자를 쓰지만 `BEGIN`이 블록 낱말이 아니므로, 위 규칙과 상관없이 `BEGIN;`, `BEGIN TRANSACTION`, `BEGIN ISOLATION LEVEL …`,
  `BEGIN READ ONLY`는 언제나 한 문장이다.
- **Generic 드라이버의 "Use script delimiter after SQL block" 설정을 켜면**(기본 끔) PL/SQL의 규칙을 쓴다. `BEGIN; INSERT …; COMMIT;`은 스크립트 끝까지 한 글로 간다.
- **커서.** 트랜잭션의 `BEGIN` 위에서 현재 문장은 그 `BEGIN` 하나이고, 뒤 문장 위에서는 그 문장이다.

**실행 전 판단.** 닫히지 않은 글은 여러 문장이 든 한 글로 가므로 첫 낱말만 보고 판단하지 않는다. 읽기 전용 거절, 쓰기 허용 시간, WHERE 없는 `UPDATE`·`DELETE`와 `DROP`·`TRUNCATE` 질문은
글 전체와 그 안의 문장마다 판단한다(`SQLReadOnlyCheck.addOpenBlockStatements`). Oracle에서 닫히지 않은 블록의 `SELECT … INTO`는 읽기 전용 연결에서 쓰기로 보아 거절한다.

입력한 `BEGIN`이 시작한 트랜잭션은 상태 줄에 열린 트랜잭션으로 보이고, 창 닫기·연결 끊기·앱 끝내기·작업 끝에서 묻는다. 수동 커밋 창에서 그 트랜잭션이 끝난 뒤는
[transactions.md](transactions.md) "입력한 BEGIN이 끝난 뒤의 수동 커밋".

**확인 (2026-12-28, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, H2 2.2.220 메모리 DB와 시험 서버. —는 재지 않은 것):**

| 경우 | 전 | 지금 |
|---|---|---|
| H2 자동 커밋, `begin; insert; rollback;` | 행이 저장됨 | 행 없음 |
| H2, `begin; insert;` 뒤 연결 끊기·창 닫기·앱 끝내기·작업 끝 | 트랜잭션 없음, 이미 저장됨 | 커밋·롤백·취소를 물음 |
| H2, `begin work; insert; commit work;` | 아무것도 실행되지 않음 | 저장됨 |
| SQL Server, `begin; insert; insert; end` | — | 두 행 |
| SQL Server, `begin work;`나 `END` 없는 블록 | 실행되지 않고 알림 없음 | 오류 102, 저장된 것 없음 |
| Oracle, `END` 없는 블록 | 실행되지 않고 알림 없음 | PLS-00103, 저장된 것 없음 |
| 닫히지 않은 글의 읽기 전용·WHERE 없는 문장 판단(H2, Oracle, SQL Server, MariaDB) | 첫 낱말만 | 글 안의 문장 모두 |

- 방언 44개에 3,293개 글을 나누어 전과 비교: 2,799개 결과가 달라졌고, 글을 덜 보내는 것은 없다. 낱말이 있는데 문장이 하나도 없는 글도 없다.
- 커서를 연결마다 324,005자리에 두고 비교: MariaDB·SQLite는 같고, PostgreSQL은 세 자리(문장을 못 찾던 곳), H2·Oracle·SQL Server는 위 규칙대로 달라졌다.

**확인하지 못한 것:** Altibase와 YashanDB(PL/SQL의 규칙을 씀), BigQuery(트랜잭션의 규칙을 씀), GaussDB, Kingbase, Sybase, Snowflake는 서버가 없어 나누기만 비교했다. DuckDB는 드라이버가 없어 확인하지
못했다. 회귀 테스트는 실행하지 않았다.

### 본문 안의 END IF와 MariaDB의 단독 복합문 (2026-12-28)

**결함(작업 978, 26.4.4까지):** 절차 언어의 본문이 안쪽 문장의 `END`에서 끝나고 나머지가 따로 실행됐다.

- DB2와 기본 블록 규칙을 쓰는 방언(H2, HSQLDB, Derby 등)에서 `CREATE PROCEDURE … BEGIN IF … END IF; DELETE FROM t; END;`가 `END IF`에서 끊겼다. 서버는 앞 조각을 거절하지만, 오류 뒤에도 계속하는
  스크립트는 `DELETE FROM t`를 실행했다. Oracle은 연결하기 전에만 그랬다(연결한 뒤에는 방언의 `IF` 규칙이 있음).
- SAP HANA에서는 `WHILE … DO`나 `FOR … DO`가 있는 본문이 끝나지 않아 뒤의 문장까지 한 글로 갔다.
- MariaDB에서 루틴 밖에 쓴 `BEGIN NOT ATOMIC … END`, `IF … END IF`, `WHILE … END WHILE` 등이 `;`마다 나뉘어 1064로 실패했다. 오류 뒤에도 계속하면 `IF 1 = 0 THEN …`의 둘째 문장부터
  조건 없이 실행됐다.

**근본 원인:** 여는 쪽은 방언이 블록으로 정한 낱말만 세고(대부분 `BEGIN`뿐) 닫는 쪽은 모든 `END`를 셌다. SAP HANA는 반복문의 `DO`를 이름 없는 블록의 머리 `DO`로 읽었다. MariaDB 방언은 저장
프로그램의 본문만 블록으로 알았다.

**고친 것(`SQLScriptParser`):**

- **`END` 뒤의 `IF`, `LOOP`, `WHILE`, `FOR`, `REPEAT`가 블록으로 세지 않는 낱말이면** 바깥 블록을 닫지 않는다(`endsUncountedStatement`). 그 낱말이나 그 뒤 이름표 하나 다음에 구분자가 있을 때만이다.
  Firebird는 구분자 없이 `END IF (a = 1) THEN`처럼 새 문장을 잇기 때문이다. T-SQL에는 `END IF`가 없으므로 쓰지 않는다.
- **열린 블록 안의 `DO`는 머리가 아니다**(SAP HANA).
- **MariaDB의 복합문은 첫 낱말부터 자기 `END`까지 한 문장이다**(`SQLParserActionKind.COMPOUND_STATEMENT`, `findCompoundEnd`). 규칙은 `MySQLDialect`가 준다. MariaDB와 MySQL에서 이 낱말로 시작하는
  다른 문장은 없다. 낱말 몇 개만 보는 방언 규칙으로는 안쪽 `IF`를 셀 수 없어(`IF`, `REPEAT`는 함수이기도 함) 파서가 문장이 시작되는 자리에서만 여는 낱말로 읽는다. 끝이 없으면 스크립트 끝까지 한 글로
  가고 서버가 거절한다. MySQL 서버는 복합문을 글 전체로 거절한다.

**실행 전 판단.** 복합문은 글 전체와 그 안의 문장마다 판단한다(`SQLQuery.isCompound`, `SQLReadOnlyCheck.addCompoundStatements`): 읽기 전용 거절, 쓰기 허용 시간, WHERE 없는 `UPDATE`·`DELETE`와
`DROP`·`TRUNCATE` 질문. 이름표와 `HANDLER FOR …` 뒤의 문장도 본다.

**안에서 끝나는 트랜잭션.** 복합문 안의 `COMMIT`은 돌았는지 글로 알 수 없으므로 창의 트랜잭션 상태는 서버의 답을 따른다. Chromite Agent는 사용자의 트랜잭션을 끝낼 수 있는 복합문을 거절하고
([ai-agent.md](ai-agent.md) "공유 세션의 트랜잭션을 끝내는 글"), 예약 실행은 안의 커밋을 저장했다는 증거로 보지 않는다([swing-query-library.md](swing-query-library.md) "커밋하지 않은 변경").

**확인 (2026-12-29, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, 시험 서버 MariaDB 11):**

| MariaDB 쿼리 창 | 전 | 지금 |
|---|---|---|
| `BEGIN NOT ATOMIC DECLARE i …; WHILE … INSERT …; END WHILE; END;`(본문에 빈 줄) | 1064 | 세 행 저장 |
| `IF 1 = 0 THEN DELETE FROM t; END IF;` | 1064 | WHERE 없는 DELETE를 묻고, 실행하면 0행 |
| `DELIMITER //`와 복합문, `CREATE PROCEDURE`, `CALL`, `FOR i IN 1..2 DO … END FOR;` | — | 모두 실행 |
| `IF 1 = 1 THEN INSERT …; SELECT 5;`(`END IF` 없음) | `INSERT`까지 한 조각, `SELECT`가 따로 | 1064, 저장된 것 없음 |
| 수동 커밋에서 `IF … INSERT …; END IF;` | 1064 | 열린 트랜잭션으로 보이고 롤백됨 |
| 읽기 전용 연결에서 `BEGIN NOT ATOMIC SELECT 1; INSERT …; END;` | 1064 | 보내지 않고 거절 |
| 수동 커밋과 스마트 커밋에서 `INSERT` 뒤 복합문 안의 `COMMIT`·`ROLLBACK`·DDL·`SET autocommit`, 돌지 않은 `COMMIT` | — | 상태 줄의 열림·닫힘과 커밋 방식이 서버와 같음 |
| `BEGIN NOT ATOMIC l1:LOOP SELECT :p; … END LOOP l1; END` | — | `p`만 묻고 이름표 뒤의 낱말은 묻지 않음 |

- 실행 전 질문의 판단: MariaDB 26개, Oracle 22개, SQL Server 104개, PostgreSQL 27개 글이 모두 기대와 같다.
- 방언 44개에 3,293개 글을 나누어 전과 비교: 달라진 글은 모두 `END`와 위 낱말이 든 본문이고, 문장이 늘어난 글은 없다. SQL Server, Sybase, PostgreSQL 계열, SQLite, BigQuery는 같다.
- 연결한 채 커서를 327,932자리에 두고 비교: SQL Server, PostgreSQL, SQLite는 같다. Oracle은 PL/SQL에 없는 문법이 든 글에서만, MariaDB는 복합문의 낱말로 시작하는 글에서만 달라졌다.

**확인하지 못한 것:** DB2, SAP HANA, Mimer, Altibase, Vertica, Dameng, Snowflake, Firebird 등은 서버가 없어 나누기만 비교했다. MariaDB의 `sql_mode=ORACLE`에서 쓰는 블록(`BEGIN … END;`, `DECLARE …`)은
한 문장으로 읽지 않는다. 회귀 테스트는 실행하지 않았다.

**남은 것:** 이름표의 콜론을 앞에서만 띄우면(`l1 :LOOP`) `LOOP`를 매개변수로 묻는다. 가장 바깥의 이름표(`l1: LOOP …`)는 MariaDB가 받지 않는 문법이라 전처럼 `;`마다 나뉜다. 방언이 블록으로 세는 낱말이 다른 뜻으로 쓰이는 경우는 아래 "이름이나 절인 블록 낱말".

### 이름이나 절인 블록 낱말 (2026-12-29)

**결함(작업 1156, 26.5.1까지):** 방언이 블록으로 세는 낱말이 이름이나 절로 쓰이면 블록이 열린 것으로 읽어, 스크립트의 나머지가 한 글로 서버에 갔다. 서버가 글 전체를 거절하므로 실행되거나 잃는 것은
없지만, 바른 스크립트를 실행할 수 없었다.

| 글 | 방언 |
|---|---|
| 이름이 `loop`인 열과 별칭(`SELECT loop FROM t;`) | Oracle(ORA-03405), Altibase, YashanDB, Dameng, Vertica, BigQuery |
| `SELECT a AS begin FROM t;` | `BEGIN`이 블록인 대부분의 방언 |
| `t.case` | `CASE`를 블록으로 세는 방언 |
| `DROP TABLE IF EXISTS t;`, `CREATE TABLE IF NOT EXISTS …` | SAP HANA, Mimer, Dameng, BigQuery |
| 함수 `IF(…)` | SAP HANA, Mimer, Dameng, Snowflake, BigQuery |
| `FOR UPDATE`, `FOR EACH ROW`, `FOR SYSTEM_TIME AS OF`, `SUBSTRING(a FROM 1 FOR 2)`, `CREATE SYNONYM s FOR t` | SAP HANA, BigQuery |

**고친 것(`SQLScriptParser.isNoBlockWord`, `isAfterDot`):** 블록 낱말이 이름이나 절인 것이 확실한 자리에서만 블록으로 세지 않는다.

- 이름이나 식만 올 수 있는 자리: `=`, `:=`, `,`, `(`와 `SELECT`, `FROM`, `WHERE`, `AND`, `BY`, `SET`, `INTO` 등의 바로 뒤, 점 바로 뒤(`1..loop`의 점 두 개는 범위)
- `AS` 뒤의 낱말 다음에 `,`나 `)`가 올 때, 또는 `SELECT`, `INSERT`, `UPDATE`, `DELETE`로 시작한 문장에서 `FROM`, `INTO`나 문장의 끝이 올 때. 루틴의 `AS BEGIN`은 그대로 블록이다
- `IF [NOT] EXISTS` 뒤에 괄호가 없을 때. `IF EXISTS (SELECT …)`는 조건이다
- `FOR` 뒤가 반복문의 꼴(`FOR r IN`, `FOR r AS`, 조회나 괄호)이 아닐 때
- 여는 낱말과 닫는 `END`에 같은 규칙을 쓴다. 여는 쪽에만 쓰면 `SELECT begin, end FROM t`의 `end`가 바깥 블록을 닫는다

**의심스러우면 전처럼 블록이다.** 나누지 않은 글은 서버가 통째로 거절하지만, 잘못 나눈 본문은 안의 문장이 조건 없이 실행된다. 그래서 문장이 시작될 수 있는 자리(`THEN`, `ELSE`, `DO`, `LOOP`, `BEGIN`, 루틴의
`AS`·`IS`, 이름표, 핸들러, 트리거와 루틴의 머리 뒤)는 고치지 않았고, 문장의 첫 낱말이라는 것만으로도 판단하지 않는다(구분자를 빠뜨린 앞 문장일 수 있음). T-SQL과 Sybase, `CASE`는 이 규칙에서 뺐다.

**확인 (2026-12-29, 이 브랜치 빌드):**

- 방언 44개에 글 501개를 규칙을 켜고 끄며 나누어 전과 비교: 44,088개 읽기 중 662개, 글 71개가 달라졌다. 모두 위 낱말이 든 글이고, 그 방언의 문법에 맞는 루틴 본문은 모두 한 조각이다.
- Oracle 서버의 쿼리 창: 이름이 `loop`인 열을 쓰는 `INSERT`, `SELECT`, `UPDATE`, 하위 조회 뒤의 문장이 전에는 ORA-03405로 함께 거절됐고 지금은 차례로 실행된다. 같은 열을 읽는 `FOR r IN (SELECT loop …) LOOP`와 돌지
  않는 `IF`가 든 블록은 한 문장으로 실행된다.

**확인하지 못한 것:** SAP HANA, Mimer, Dameng, Snowflake, BigQuery, Vertica, Altibase, YashanDB는 서버가 없어 나누기만 비교했다. 회귀 테스트는 실행하지 않았다.

**남은 것:**

- 전처럼 나머지를 한 글로 보낸다: `AS` 없는 별칭(`SELECT id loop FROM t`), `WHEN`이나 비교 기호 뒤의 이름(`CASE WHEN loop = 1`), `DROP TABLE loop`, `ALTER TABLE t ADD loop INT`, 본문의
  `DECLARE CURSOR c FOR SELECT`.
- SAP HANA와 BigQuery 연결에 그 DB의 문법이 아닌 글을 쓰면 더 나뉜다: PL/SQL의 `DECLARE CURSOR c IS SELECT … FOR UPDATE; … BEGIN … END;`는 선언부가 나뉘고(`FOR UPDATE`가 없으면 전에도 그랬다. `BEGIN … END`는 한 조각),
  SAP HANA에서 `… FOR UPDATE` 뒤에 구분자 없이 쓴 단독 `LOOP … END LOOP`는 `;`마다 나뉜다.

### PACKAGE를 쓰는 다른 문장 (2027-01-02)

**결함(작업 1472, 26.6.0까지):** Oracle, Altibase, YashanDB 방언은 `PACKAGE`를 선언부의 머리로 세는데, 패키지를 만드는 문장인지는 보지 않았다. `DROP PACKAGE k;`에서 열린 머리를 닫을 것이 없어 스크립트의 나머지가 이 문장에 붙었고,
서버가 글 전체를 거절했다. `DROP PACKAGE`는 개체를 지우는 작업으로 읽히지도 않았다.

| 글 | 전 | 지금 |
|---|---|---|
| `DROP PACKAGE [BODY] k;`, `ALTER PACKAGE k COMPILE;`, `GRANT`·`REVOKE … ON PACKAGE k …;`, `COMMENT ON PACKAGE …;`, `AUDIT`·`NOAUDIT … PACKAGE …;`, `CREATE AUDIT POLICY … ACTIONS CREATE PACKAGE, …;` | 뒤의 문장까지 한 글 | 그 문장만 |
| 이름이 `package`인 열, 테이블, 색인, 동의어(`SELECT package FROM t;`) | 뒤의 문장까지 한 글 | 그 문장만 |
| `CREATE [OR REPLACE] [EDITIONABLE\|NONEDITIONABLE] PACKAGE [IF NOT EXISTS] [BODY] k AS …`, 낱말 사이의 주석과 힌트, 앞의 주석 | 한 글 | 같음 |

- **고친 것(`SQLScriptParser.isPackageDefinition`):** 바로 앞 낱말이 `CREATE`, `REPLACE`, `EDITIONABLE`, `NONEDITIONABLE`이고 뒤에 이름이 오는 `PACKAGE`만 머리다.
- **문장의 첫 낱말로 판단하지 않는 까닭:** `CREATE TABLE t (package …)`도 `CREATE`로 시작한다. 또 앞 문장의 `;`를 빠뜨리면 `CREATE PACKAGE`가 문장 가운데에 오는데, 이때 머리로 세지 않으면 패키지가 `;`마다 나뉘어 일부가 따로 실행될 수 있다.
- **다른 개체 종류:** `PROCEDURE`, `FUNCTION`, `TRIGGER`, `TYPE`은 방언의 조건이 `CREATE`부터 맞추므로 `DROP`, `ALTER`, `GRANT`, `COMMENT`, `AUDIT`에서 전에도 바르게 나뉘었다.

**확인:** 글 3,827개를 방언 44개로 나누어 전후를 비교했다. 달라진 것은 위 세 방언에서 `PACKAGE`가 든 글뿐이다. 실제 Oracle 연결에서 읽기 전용 판단은 더 느슨해진 것이 없고, 뒤에 붙어 있던 `DROP PACKAGE`와 `DELETE`를 이제 알아본다. Altibase와 YashanDB는 서버가 없어 나누기만 비교했다.

**남은 것:** 앞 문장의 `;`를 빠뜨린 패키지 본문은 서브프로그램에 선언이 있으면 나뉜다. 방언의 조건이 문장 앞의 `CREATE`부터 맞추기 때문이다.

### 선언부의 CASE (2027-01-02)

**결함(작업 1458, 26.6.0까지):** 선언부의 커서나 초깃값에 `CASE … END`가 있으면 PL/SQL 블록이 바로 다음 `;`에서 나뉘었다. 잘린 조각이 문장으로 서버에 갔고, 선언이 빠진 `BEGIN … END`가 따로 실행될 수 있었다.

| 글 | 전 | 지금 |
|---|---|---|
| `DECLARE v NUMBER := CASE … END; BEGIN … END;`, `DECLARE CURSOR c IS SELECT CASE … END …; BEGIN … END;` | 2~3조각 | 한 문장 |
| 루틴, 패키지, 패키지 본문, 트리거의 `DECLARE`, 선언부의 루틴에 있는 같은 선언 | 2~4조각 | 한 문장 |
| 본문의 `CASE` 문과 식, 매개변수 기본값의 `CASE` | 한 문장 | 같음 |

- **원인:** `SQLScriptParser`는 선언부의 머리 뒤에 블록을 여는 낱말이 오면 선언부가 끝난 것으로 본다. `BEGIN`에는 맞지만, `CASE`도 그런 낱말인 방언에서는 선언의 식이 머리를 닫았다.
- **고친 것:** `CASE`는 머리를 닫지 않는다. `END`가 그 `CASE`만 닫고, 선언부는 `BEGIN`까지 이어진다.

**확인:** 글 3,827개를 방언 44개로 나누어 전후를 비교했다. 전보다 더 잘게 나뉜 글은 없고, 달라진 글은 모두 선언부에 `CASE`가 있다. 달라진 방언은 Oracle, Altibase, YashanDB, Vertica, SAP HANA이고 PostgreSQL, MySQL, MariaDB, SQL Server는 같다. 실제 Oracle 연결에서는 온전한 글이 모두 한 문장이 되었고 읽기 전용 판단이 같다. 나머지 네 DB는 서버가 없어 나누기만 비교했다. 뒤에 `BEGIN`이 없는 `DECLARE`는 `CASE`가 없을 때와 같이 뒤의 문장을 한 글로 읽는다.

### 긴 줄과 배치 구분자 (2027-01-02)

**결함(작업 1459, 26.6.0까지):** `GO` 같은 배치 구분자가 있는 DB에서 한 줄이 길면 스크립트를 나누는 데 오래 걸렸다. `SQLBatchDelimiterRule`이 글의 모든 자리에서 먼저 줄의 처음으로 돌아가 앞이 공백뿐인지 보았으므로, 시간이 줄 길이의 제곱으로 늘었다.

**고친 것:** 그 자리에 구분자가 있을 때만 줄의 앞부분을 본다. 구분자에서 거꾸로 읽고, 공백이 아닌 글자에서 멈춘다. 무엇을 구분자로 보는지는 그대로다.

| 한 줄의 길이(SQL Server) | 나누기, 전 | 나누기, 지금 | 실행에서 질문까지, 전 | 지금 |
|---|---|---|---|---|
| 64KB `INSERT … VALUES` | 15~28초 | 0.1초 | 19.6초 | 3.2초 |
| 64KB `SET …` 여러 개 | 재지 않음 | 재지 않음 | 14.9초 | 2.5초 |
| 256KB `INSERT … VALUES` | 155초 | 0.4초 | 재지 않음 | 18.4초 |
| 1MB `INSERT … VALUES` | 재지 않음 | 1.1~1.8초 | 재지 않음 | 2분 안에 끝나지 않음 |
| 1MB `SET …` 여러 개 | 재지 않음 | 재지 않음 | 재지 않음 | 47초 |

글을 편집기에 넣을 때 창이 멈추는 시간은 전후 모두 0.1초 안팎이다. 편집기의 색칠은 이 규칙을 쓰지 않는다.

**확인:** 글 1,857개를 방언 44개로 나누어 전후가 모두 같다. `GO`만 쓴 줄, 앞뒤의 공백과 탭, `GO 5`, `GO 0`, 뒤의 주석, 주석·문자열·`[이름]` 안의 `GO`, `GO`로 끝나는 줄, `GOTO`, `@GO`, 세 가지 줄바꿈이 들어 있다. 실제 SQL Server 연결에서 읽기 전용 판단도 같다.

**남은 것:** 실행 전 확인은 문장을 문법으로도 읽는다. 값이나 열이 아주 많은 한 문장은 그 시간이 길이보다 빠르게 는다.

### SQLite 스크립트 나누기: 트리거 본문 (2026-12-27)

**결함(작업 862):** SQLite의 `CREATE TRIGGER … BEGIN …; …; END`가 본문의 `;`마다 나뉘었다. 첫 조각은 `incomplete input`으로 실패하지만 나머지는 따로
실행되는 문장이고, 끝의 `END`는 SQLite에서 `COMMIT`이다.
- 스크립트 실행의 "오류가 나면 계속", Agent `runScript`의 `stopOnError=false`, 스크립트 작업의 "무시": 본문의 `UPDATE`가 바로 행을 바꾸고, `END`가 사용자의 열린
  트랜잭션을 묻지 않고 커밋했다. 그 뒤의 `ROLLBACK`으로 되돌릴 수 없었다. 기본값(첫 오류에서 멈춤)에서는 아무것도 바뀌지 않고 트리거만 만들어지지 않았다.
- 현재 문장(Ctrl+Enter): 본문의 `UPDATE` 위에서는 그 `UPDATE`가, 마지막 `end` 위에서는 `COMMIT`이 실행됐다.

**근본 원인:**
- SQLite 방언에는 블록이 없다. `BEGIN`을 블록 낱말로 더할 수 없다: `BEGIN;`·`BEGIN IMMEDIATE;`는 트랜잭션 시작이고 `END;`는 끝이다.
- 현재 문장은 커서 줄의 첫 `;` 뒤를 언제나 문장의 시작으로 보았다. 그 `;`가 본문·문자열·주석·괄호 안에 있어도 같았으므로, 블록을 아는 방언에서도 한 줄에
  `;`가 있는 본문은 뒤 조각만 실행됐다(모든 DB).
- 기본 설정(빈 줄로 문 끝내기 "항상")에서 현재 문장은 커서 위의 빈 줄에서 시작한다. 본문 안의 빈 줄도 같았다.

**고친 것:**

| 위치 | 바꾼 것 |
|---|---|
| `SQLiteSQLDialect.makeTriggerBodyPredicates` (새, 생성자에서) | `CREATE [TEMP\|TEMPORARY] TRIGGER`로 시작한 문장에서만 `BEGIN`이 블록을 열고 `;` 바로 뒤의 `END`가 닫는다. 문법에서 본문의 모든 문장이 `;`로 끝나므로 `CASE … END`의 `END`나 이름이 `end`인 열(`new.end`)은 닫지 않는다 |
| `SQLScriptParser.extractQueryAtPosImpl` | 커서 줄의 `;`가 문장을 끝낼 때만 그 뒤를 시작으로 본다(`isInsideStatement`). 모든 DB에 해당한다 |
| `SQLDialect.isStatementKeptAtBlankLines` (새, 기본 끔, SQLite만 켬), `SQLScriptParser.findStatementAroundBlankLine` | 본문 안의 빈 줄을 현재 문장의 시작으로 보지 않는다. SQLite에서는 조각의 `END`가 사용자의 트랜잭션을 끝내기 때문이다. 다른 DB는 빈 줄 사이의 부분만 실행하는 전의 동작 그대로다 |
| `SQLQuery.hasOpenBlock` (새) | 블록이나 괄호가 닫히지 않은 채 스크립트가 끝난 문장. 입력 중인 문장이 뒤의 문장을 모두 삼키지 않도록 위 두 규칙이 이런 문장에는 닿지 않는다 |

- 같은 방언을 쓰는 libSQL과 Cloudflare D1에도 같은 결함이 있었고 함께 고쳐진다(그 서버들에서 실행해 보지는 않았다).
- 트랜잭션 낱말은 전과 같다: 트리거 밖의 `BEGIN;`, `BEGIN IMMEDIATE;`, `COMMIT;`, `END;`, `END TRANSACTION;`은 저마다 한 문장이다.

**남은 것:**
- `END`가 없는 트리거는 스크립트 실행에서 뒤의 문장까지 한 문장이 된다. 서버가 `incomplete input`으로 거절하므로 아무것도 실행되지 않는다.
- `END`가 없는 트리거의 본문에서는 현재 문장이 전처럼 커서 줄의 `;`나 빈 줄 뒤에서 시작한다.

**확인 (2026-12-27, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, 임시 SQLite 파일. 본문은 `delete …; update …;`, 창에는 커밋하지 않은
행 하나, 결과는 다른 연결에서 읽음):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 스크립트 실행, 첫 오류에서 멈춤 | `incomplete input`, 행·트랜잭션 그대로, 트리거 없음 | 한 문장, 트리거가 만들어짐, 트랜잭션은 열린 채 |
| 스크립트 실행, 오류가 나도 계속(수동 커밋, 자동 커밋에서 직접 쓴 `BEGIN` 뒤) | 두 행이 바뀌고 커밋하지 않은 행까지 커밋됨, `ROLLBACK`으로 되돌릴 수 없음 | 위와 같음. `ROLLBACK`이 모두 되돌림 |
| 현재 문장, 본문의 `update` / 마지막 `end` | `update`만 실행 / 트랜잭션이 커밋됨 | 트리거 전체 |
| Agent `runScript`(`stopOnError` 켬/끔), 스크립트 작업(멈춤/무시) | 3문장. 끔·무시에서 두 행이 바뀜 | 1문장, 실패 0, 행 그대로, 트리거가 만들어짐 |
| 실행 전 확인 | 조각마다(`UPDATE without a WHERE clause`) | 트리거 문장 하나 |
| 트리거 일곱 모양(본문 여러 문장, 빈 줄, `WHEN`과 본문의 `CASE … END`, 겹친 괄호, `FOR EACH ROW`, `TEMP`·`TEMPORARY`, `IF NOT EXISTS`, 대소문자, 따옴표 이름, `end;`가 든 주석·문자열, CR 줄 끝)을 스크립트, 현재 문장(처음·본문·`end`), 선택으로 | 선택만 됨 | 모두 만들어짐 |
| 직접 쓴 `BEGIN … END`, `BEGIN TRANSACTION … END TRANSACTION`, `BEGIN … ROLLBACK` | 커밋, 커밋, 되돌림 | 같음 |
| DDL 탭의 트리거 글을 스크립트로 실행 | 실패 | 만들어짐 |
| 커서의 모든 자리에서 찾은 현재 문장(PostgreSQL·SQL Server·MariaDB·Oracle·SQLite의 시험 글, 자리 16,352곳) | — | 바뀐 것은 본문이나 괄호 안에 `;`나 (SQLite만) 빈 줄이 있는 문장뿐이고, 모두 조각에서 문장 전체로 바뀜 |

### 한 줄의 여러 문장과 커서 (2026-12-27)

**결함(작업 880):** 커서가 문장의 첫 글자 바로 앞에 있고 앞 문장이 바로 그 앞에서 끝나면 앞 문장이 실행됐다. `delete from t; |select 1`에서
Ctrl+Enter가 `DELETE`를 실행했다. 같은 줄의 `;` 뒤, 스크립트 명령 다음 줄의 맨 앞(`@include f.sql` 아래)이 그랬고, 모든 DB에 해당했다. 커서부터
실행도 앞 문장부터였고, 다음 문장으로 가기는 같은 줄의 다음 문장으로 넘어가지 못했다.

**원인:** 문장의 끝 자리는 그 문장에 속한다(`select 1;|`에서 실행하면 `select 1`). 다음 문장이 바로 거기서 시작하거나 사이에 공백뿐이면 커서를 앞
문장으로 옮겼고, 커서 오른쪽의 글자는 보지 않았다.

**규칙(`SQLScriptParser.isBeforeStatementText`):**

| 커서 | 현재 문장 |
|---|---|
| 문장의 첫 글자 바로 앞. `;` 뒤에 공백이 있든 없든 | 그 문장 |
| `;` 뒤의 공백, 줄 끝, 글 끝 | 앞 문장 |
| 여러 줄 주석 앞이나 안(`; \|/* c */ select 2`) | 주석 뒤의 문장 |
| 문장 뒤 줄 끝 주석(`select 1; -- c`) | 앞 문장 |

이전·다음 문장으로 가기도 같은 함수를 써서 함께 고쳐진다.

**확인 (2026-12-27, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 앱에서 실행(SQLite, PostgreSQL): `select 11 …; \|select 22 …` / `…;\|select 33 …` | 11 / 22를 실행 | 22 / 33을 실행 |
| 커서의 모든 자리(PostgreSQL·SQL Server·MariaDB·Oracle·SQLite의 시험 글, 자리 27,127곳: 주석, `DELIMITER`, `GO`, `/`, 본문, CRLF) | — | 현재 문장이 바뀐 323곳은 모두 문장의 첫 글자 바로 앞 |
| 커서부터 실행 | 그 323곳에서 앞 문장이나 명령부터 | 커서의 문장부터 |
| 다음 문장으로 가기가 제자리인 자리 | 7,357곳 | 0곳 |
| 자동 완성(커서 자리 1,090곳) | — | 같음 |

### 이름 바꾸기 문장 뒤 (결함 598)

**결함(595에서 발견):** 쿼리 창에서 이름 바꾸기 문장을 실행해도 Object Explorer를 다시 읽지 않았다. 트리, 열어 둔 Object Details, 테이블 디자이너,
ER 다이어그램이 손으로 새로 고칠 때까지 옛 이름이었다. PostgreSQL `ALTER TABLE … RENAME TO`, SQL Server `EXEC sp_rename`에서 보았다.

**근본 원인:** 쿼리 창은 성공한 문장에서 바뀐 개체를 LSM 문법으로 찾는다(위 "DDL 뒤 탐색기 갱신"). 이름 바꾸기 중 셋이 그 길에 닿지 못했다.
- `ALTER TABLE t RENAME TO t2`: 문법의 `alterTableAction`에 표 자체의 `RENAME`이 없었다. `RENAME`은 예약어라 `anyWordsWithProperty`도 받지 않아 문장 전체가
  문법 오류였고, 인식기는 오류가 있는 문장에서 개체를 찾지 않는다. 같은 원인: `RENAME AS t2`·`RENAME t2`(MySQL), `RENAME CONSTRAINT`(PostgreSQL·Oracle),
  `RENAME INDEX|KEY`(MySQL). `RENAME COLUMN`(`renameColumnDefinition`)과 `ALTER VIEW|INDEX|SEQUENCE … RENAME TO`(`alterNamedObjectStatement`의 꼬리)는 전에도 읽혔다.
- SQL Server `EXEC sp_rename …`: 이름 바꾸기가 DDL이 아니라 시스템 프로시저 호출이다. 먼저 보는 낱말 검사(`\bRENAME\b`)에서 `sp_rename`은 `_` 때문에 낱말이 아니고,
  LSM 문법에도 이 호출의 뜻이 없다.
- Oracle·Altibase `RENAME a TO b`: 문법의 `renameNamedObjectStatement`는 개체 종류(`RENAME TABLE`)를 요구하고, 인식기는 종류 노드가 없으면 아무것도 돌려주지 않는다.

**고친 것:**

| 위치 | 바꾼 것 |
|---|---|
| `model.lsm` `SQLStandardParser.g4` | `renameTableAction: RENAME ((TO\|AS)? qualifiedName\|(CONSTRAINT\|INDEX\|KEY) identifier TO identifier)`를 `alterTableAction`에 더함. 새 이름은 `tableName`이 아니라 `qualifiedName`이라 의미 분석이 표 참조로 보지 않는다. 인식기는 전과 같이 `ALTER TABLE`의 원래 이름(그 스키마)을 돌려준다 |
| `ui.swing` `SqlMetadataRefresh.recognizeRenameProcedure` | `[EXEC] [db.[schema].]sp_rename`의 인자(위치·이름 붙인 문자열)에서 개체 이름을 읽는다. 열·인덱스·통계(`@objtype`)는 그 표, `sp_renamedb`와 `'DATABASE'`는 DB(연결 전체, 다른 DB 이름 바꾸기와 같음), DB를 붙인 호출에서 스키마 없는 이름은 그 DB를 다시 읽는다. 변수 인자는 읽지 않는다 |
| `ui.swing` `SqlMetadataRefresh.recognizeRenameWithoutKind` | 인식기가 아무것도 찾지 못한 문장이 `RENAME a TO b`이면 `a`(세션의 스키마)를 돌려준다. 방언의 문장 접두어와 앞의 공백·방언 주석을 건너뛴다 |

- **문법은 `ALTER TABLE`만 넓혔다.** 종류 없는 `RENAME`을 문법에 더하면 인식기(model.sql)도 고쳐야 한다. 이 두 경우와 `sp_rename`은 다시 읽을 그릇만 알면 되므로
  쿼리 창의 갱신 쪽에서 이름만 읽어 같은 그릇 해석(`SQLMetadataRefreshTargetResolver`)에 넘긴다. 범위는 다른 DDL과 같다: 이름이 가리키는 스키마, 이름이 없으면
  세션의 기본 스키마. 수동 커밋 세션이면 트랜잭션이 끝난 뒤 읽는다.
- **같은 문법을 쓰는 다른 곳:** `SQLReadOnlyCheck`도 인식기를 부르지만 `RENAME`을 이미 쓰는 문장 머리 낱말로 거절하므로 판단이 바뀌지 않는다. 의미 분석
  (`SQLQueryTableAlterModel`)은 모르는 동작 노드를 건너뛴다. 전에는 문법 오류로 표시되던 `ALTER TABLE … RENAME TO`가 이제 오류 없이 읽힌다.
- **사용자 글 위의 패턴은 되짚지 않는다.** 글은 사용자가 쓴 것이라 길 수 있다. 문장 앞 공백·주석은 패턴의 반복 묶음(`(\s+|주석)*`, 맞지 않으면
  지수 시간)이 아니라 방언의 주석 표시로 한 번 훑어 건너뛰고, `sp_rename` 호출·인자·이름 조각 패턴은 독점 수량자와 이름 길이 상한(128자, SQL Server 이름의
  최대)으로 실패해도 글 길이에 비례한 시간만 쓴다. 공백 100만 자, `/*` 뒤 `*//*` 반복 같은 글에서도 길이에 비례함을 앱 안에서 쟀다.
- **남은 것:** MySQL `ALTER TABLE db1.t RENAME db2.t2`처럼 다른 DB로 옮기는 이름 바꾸기는 원래 DB만 다시 읽는다(옮겨 간 DB는 펼칠 때 읽음, `RENAME TABLE`은
  둘 다 읽음). SQL Server `ALTER DATABASE a MODIFY NAME = b`는 옛 이름의 DB 노드를 다시 읽는다. `sp_executesql` 안의 `sp_rename`처럼 동적 SQL은 읽지 않는다.

**확인 (2026-12-20, 고치기 전은 기준 빌드, 고친 뒤는 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, 시험 VM의 PostgreSQL 17·SQL Server 2022):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| PostgreSQL `ALTER TABLE chr_598.t1 RENAME TO t1_r`, Ctrl+Enter / 스크립트(F5) | 서버는 `t1_r`, 트리·탐색기 모델은 `t1`, 탐색기 사건 0, 남은 갱신 없음 | 스키마 `chr_598`을 한 번 다시 읽음, 트리 `t1_r`, Object Details 탭 `t1_r - Details`, ER 상자 `chr_598.t1_r`(관계 선도 따름) |
| PostgreSQL `RENAME COLUMN`, `RENAME CONSTRAINT`, `ALTER VIEW\|INDEX\|SEQUENCE … RENAME TO`, Ctrl+Enter | (`RENAME CONSTRAINT`만 인식 안 됨, 나머지는 전에도 인식) | 각 폴더가 새 이름(`c1_r`, `t1_pk`, `v1_r`, `t1_r.ix1_r`, `s1_r`) |
| PostgreSQL 위 여섯 문장을 되돌리는 스크립트(F5) | — | 실행 끝에 스키마를 한 번 다시 읽음, 모든 폴더가 원래 이름 |
| SQL Server `EXEC sp_rename 'dbo.t1', 't1_r'`, Ctrl+Enter / 스크립트 | 서버는 `t1_r`, 트리·모델은 `t1`, 사건 0 | `dbo` 스키마를 다시 읽음, 트리·Object Details·ER 상자 `t1_r` |
| SQL Server `sp_rename … 'COLUMN'`, `N'…', N'INDEX'`, `@objname = … @objtype = N'COLUMN'`, `chr_598.sys.sp_rename N'chr_598.dbo.t1_r', N't1', 'OBJECT'` | — | 표의 열·인덱스 폴더와 표 이름이 새 이름 |
| `SELECT`, `INSERT`(자동 커밋) | 사건 0 | 사건 0, 남은 갱신 없음 |
| 수동 커밋 연결에서 `INSERT` 뒤 이름 바꾸기(PostgreSQL `ALTER TABLE`, SQL Server `sp_rename`) | — | 트랜잭션이 그대로 열려 있음(다른 연결에서 `INSERT` 행 0, PostgreSQL 표 이름은 옛 이름), 다시 읽지 않고 그릇만 기억. Query ▸ Commit 뒤 한 번 다시 읽어 새 이름 |
| 연결을 끊고 다시 연결한 뒤 Ctrl+Enter·F5 | — | 같음 |
| 인식만(연결 없이 방언으로): MySQL `RENAME TABLE`, `ALTER TABLE … RENAME [TO\|AS]`·`RENAME COLUMN\|INDEX\|KEY`, Oracle `RENAME t1 TO t1_r`·`ALTER TABLE … RENAME TO\|COLUMN\|CONSTRAINT`·`ALTER INDEX … RENAME TO` | MySQL `ALTER TABLE … RENAME [TO\|AS]`·`RENAME INDEX\|KEY`, Oracle `RENAME`·`ALTER TABLE … RENAME TO\|CONSTRAINT`는 없음 | 모두 표(또는 인덱스)의 스키마 |

MySQL·MariaDB·Oracle은 실행해 보지 않았다(인식 결과만 확인).

## upstream 대비 변경점

- SWT `SQLCommandInclude`(ui.editors.sql)는 SWT 프런트엔드와 함께 삭제되었다. 모델 번들에 같은 이름으로 다시 만들었다(편집기 대신 엔진, 현재 폴더 찾기 없음,
  실제 파일로 고리 비교, 파일 문자 집합 판별). `IncludedScriptFileEditorInput`, "포함한 스크립트 실행 뒤 닫기" 설정은 없다.
- `SQLQueryExecuteJob`(SWT `SQLQueryJob`에서 옮긴 Chromite 엔진)이 포함 문장을 끼워 실행한다. `SQLScriptProcessor`는 포함 문장을 그 파일 문맥으로 실행한다.
- SWT 변수 패널(`SQLVariablesPanel`)과 드라이버별 변수 저장은 옮기지 않았다(대화상자, 창 단위 메모리).
- SWT `SQLMetadataRefreshCoordinator`·`SQLMetadataRefreshTransactionCoordinator`의 동작을 Swing 클래스 하나(`SqlMetadataRefresh`)로 새로 썼다.
  SWT의 갱신 알림·끄기 설정(`SHOW_METADATA_REFRESH_NOTIFICATION`)은 없다.
- upstream `SQLMetadataRefreshTargetResolver`의 두 부분 이름 해석을 세션이 바꿀 수 있는 것 대신 이름 구조로 바꿨다(위 "두 부분 이름 (#108)").
- LSM 문법(`SQLStandardParser.g4`)의 `createObjectKind`에 `USER`를 더했다(위 "연결 전체를 다시 읽은 뒤의 탐색기 (#111)").
- LSM 문법의 `alterTableAction`에 `renameTableAction`(표 자체·제약·인덱스 이름 바꾸기)을 더했다(위 "이름 바꾸기 문장 뒤 (결함 598)").
- 단축키: 이전·다음 문장이 Alt+Up/Down에서 Alt+PageUp/PageDown으로 바뀌었다(위 결정). "새 탭에 결과"(Ctrl+\) 명령은 옮기지 않았다(B-S3).

## 확인

회귀 테스트는 만들지 않았다(요청 없음). 앱 사본에서 확인한 내용은 아래 "확인 기록"에 있다.

### 확인 기록 (2026-11-08, Windows, 이 브랜치 빌드, 작업 공간 사본, Docker 테스트 DB의 임시 스키마·DB, 프로세스 안 드라이버로 조작)

| 확인 | 결과 |
|---|---|
| PostgreSQL, 네 문장 창에서 둘째 문장에 커서, Execute Current Statement | 그 문장만 실행(결과 표 1개, `second`) |
| 편집기에 Ctrl+Enter 키 이벤트 | 편집기 입력 맵의 Ctrl+Enter가 `none`, 메뉴 단축키가 받아 커서 위치 문장 실행 |
| 셋째 문장에 커서, Execute from Cursor | 셋째·넷째 문장 실행(결과 표 2개) |
| Next, Next, Previous / Copy Current Statement | 둘째 → 셋째 → 둘째 문장 선택. 넷째 문장이 클립보드에, 상태 줄 `Statement copied` |
| 문장 일부를 선택하고 Execute Current Statement | 선택한 글자를 한 문장으로 실행 |
| `generate_series(1, 7)` 문장에서 Count Rows | `count = 7` |
| `2 * 21` 선택 / 커서만 두고 Evaluate Expression | 둘 다 `42` |
| `@set` 줄에서 Count Rows | "The text at the cursor is a script command, not a query." (한국어 "커서 위치의 글자는 쿼리가 아니라 스크립트 명령입니다.") |
| 주석뿐인 창에서 Execute Current Statement | "There is no statement at the cursor." |
| `@set keep_me = 7` 줄만 실행, 다음 실행에서 `SELECT ${keep_me}, :keep_me` 문장만 실행(두 번) | 두 번 모두 `7`, `7`, 대화상자 없음 |
| Variables… 값 칸을 8로 고침 → 실행 / Remove All → 실행 | `8`, `8` / 변수가 없어져 매개변수 대화상자가 뜸(Cancel로 끝냄) |
| 저장한 창(`main_pg.sql`)에서 `@set` + `@include child_pg.sql` → `@include sub/grand_pg.sql` → `@include ../leaf_pg.sql` | 6개 결과 표, 포함 파일에서 정한 `${qc_child}`를 손자 파일이 씀, 창 변수에 `qc_val`, `qc_child` |
| 같은 실행의 `CREATE TABLE p4_qc.inc_t`(포함 파일) | 미리 펼친 탐색기 `p4_qc > Tables`에 실행 뒤 `inc_t`가 나타남 |
| `loop_a.sql` → `loop_b.sql` → `./LOOP_A.sql`(대소문자 다름) | `Include loop: loop_a.sql > loop_b.sql > loop_a.sql.` a, b 결과 표는 남음 |
| 저장하지 않은 창에서 `@include 'D:\…\loop_a.sql'`(절대 경로, 작은따옴표) | 같은 고리 거절 |
| 없는 파일 | `File 'D:\…\nothing_here.sql' not found`, 앞 문장 결과는 남고 뒤 문장은 실행하지 않음 |
| 저장하지 않은 창에서 상대 경로 | "The relative file name 'child_pg.sql' needs a saved script to start from. …" |
| 포함 파일 셋째 줄의 오류 | `Msg 0, State 42P01, File err_pg.sql, Line 3, Column 15` (한국어 `메시지 0, 상태 42P01, 파일 err_pg.sql, 줄 3, 열 15`) |
| 포함 파일의 WHERE 없는 DELETE | 위험한 문 확인에 `-- danger_pg.sql, Line 2: DELETE without a WHERE clause`, 기본 단추·초점 Cancel, Cancel → 취소, 행 2개 그대로 |
| 수동 커밋으로 바꾼 창 세션에서 `CREATE TABLE p4_qc.tx_t` | 상태 줄 `Manual commit`, `Open transaction`, 3초 뒤에도 탐색기에 없음. Commit 뒤 `tx_t`가 나타남 |
| 자동 커밋에서 `DROP TABLE p4_qc.tx_t`(DROP 확인 → Execute) | 실행 뒤 탐색기에서 사라짐 |
| SQL Server, `GO` 스크립트에서 커서 위치 문장 / 커서부터 | 그 배치의 문장만 / 둘째 배치부터 끝까지(포함 파일 안의 `DECLARE @x` 배치가 이어서 동작해 `doubled = 6`, `${ms_val}` = 5) |
| 같은 창 다음 실행에서 `SELECT ${ms_val}`만 | `5` |
| 포함 파일(`@include [D:\…\err_ms.sql]`, 대괄호 따옴표)의 오류 | `Msg 208, State S0002, File err_ms.sql, Line 3` |
| `CREATE TABLE dbo.inc_ms`(포함 파일) | 미리 펼친 `p4_qc_db > dbo > Tables`에 `inc_ms`가 나타남 |
| Count Rows(ORDER BY가 있는 SELECT) / `GETDATE()` 선택 후 Evaluate Expression | `1` / 현재 시각 |
| `GO`를 사이에 둔 다음 문장 이동 | `SELECT … ORDER BY id\nGO`, 그다음 문장 선택 |
| `@include sub\..\loop_ms_a.sql`(자기 자신) | `Include loop: loop_ms_a.sql > loop_ms_a.sql.` |
| MariaDB, `SOURCE child_maria.sql`(D-M19) | CREATE·INSERT·SELECT가 같은 실행에서 돌고 `maria_count = 3`, 뒤 문장 계속 |
| (단축키 고친 뒤) Chromite Agent 입력에 초점, Ctrl+Enter·Alt+P·F5 키 이벤트 | 아무것도 실행하지 않음(상태 줄 그대로, 결과 없음) |
| (단축키 고친 뒤) 편집기에 초점, 같은 키 / 초점이 Agent 입력일 때 메뉴 동작 실행(클릭과 같은 경로) | 전처럼 실행 / 실행 |
| 한국어(`-nl ko`) | Query 메뉴 `현재 문장 실행`·`커서부터 실행`·`행 수 세기`·`식 계산`·`이전 문장`·`다음 문장`·`현재 문장 복사`·`변수…`, 대화상자 `변수 - vars_pg.sql`, `[지우기] [모두 지우기] [닫기]`, 상태 줄 `문장을 복사했습니다`, 위험한 문 목록 `danger_pg.sql, 줄 2: WHERE 절이 없는 DELETE` |

임시 개체(PostgreSQL 스키마 `p4_qc`, SQL Server·MariaDB DB `p4_qc_db`)는 확인 뒤 지웠다.

## 변경 이력

- 2026-11-08 최초 작성: 문장 명령(현재 문장, 커서부터, 행 수, 식, 이전·다음, 복사), 창 단위 `@set` 변수와 Variables 대화상자, `@include`·`SOURCE`,
  DDL 뒤 탐색기 갱신
- 2026-11-08 실행 단축키(F5, Ctrl+Enter, Alt+P, Ctrl+Alt+', Ctrl+L, Alt+PageUp/PageDown)는 키보드 초점이 쿼리 창의 편집기나 결과에 있을 때만 동작.
  다른 글자 칸(Chromite Agent 입력 등)에서 누르면 활성 쿼리 창을 실행하던 것을 고침
- 2026-11-08 결과 탭(앱 변경 #7): 초점 검사의 결과 쪽이 메인 창의 결과 탭(`resultTabs`)에서 활성 창의 탭 줄을 끼우는 `resultsArea`로 바뀜
- 2026-11-13 두 부분 이름(`dbo.t`)을 엔진의 이름 구조로 읽음(앱 변경 #108): SQL Server의 `CREATE TABLE dbo.t`가 연결 전체 대신 `dbo` 스키마만 다시 읽는다.
  "두 부분 이름 (#108)" 절 추가. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창 DDL 뒤 Object Explorer 갱신(모든 DB 종류, 특히 Generic·DuckDB·D1의 두 부분 이름).
- 2026-11-13 "DDL 뒤 탐색기 갱신"에 연결 전체 새로 고침이 세션을 닫지 않는다는 줄(앱 변경 #109, `chromite/pg-refresh-sessions`, 고친 곳은 `PostgreDataSource`)
- 2026-11-15 연결 전체를 다시 읽은 뒤 탐색기의 펼친 폴더가 바뀌지 않던 것과 `CREATE USER`를 읽지 못하던 것을 고침(앱 변경 #111 (a), `chromite/refresh-followups`).
  "연결 전체를 다시 읽은 뒤의 탐색기 (#111)" 절 추가. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Object Explorer의 연결 노드 새로 고침 표시,
  쿼리 창 DDL 뒤 갱신, LSM 문법을 쓰는 SQL 편집기 분석(`CREATE USER` 문장)
- 2026-11-15 Execute의 둘째 키 Alt+X도 같은 초점 규칙을 따름(앱 변경 #122, `chromite/execute-alt-x`, [shortcuts.md](shortcuts.md) "Execute의 둘째 키")
- 2026-11-24 본문을 문법이 읽지 못한 루틴의 CREATE/ALTER와 Oracle 패키지·형식·트리거 뒤에도 그 스키마를 다시 읽음(앱 변경 181, `chromite/oracle-procedure-ddl-edit`).
  "저장 루틴 DDL 뒤 (앱 변경 181)" 절 추가. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창 DDL 뒤 Object Explorer 갱신(모든 DB의 루틴 DDL),
  DDL 보기·Script as·Modify가 읽는 정의
- 2026-11-24 Oracle 전용 대체 경로(`SqlMetadataRefresh.getOracleUnitSchema`)를 DB와 상관없는 저장 단위 머리 읽기(`recognizeStoredUnitHead`)로 바꾸고
  `CREATE TRIGGER`를 인식함(Altibase 패키지·트리거·타입세트, 앱 변경 181 후속). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창 DDL 뒤
  Object Explorer 갱신(모든 DB의 트리거·패키지·형식 DDL)
- 2026-11-24 "저장 루틴 DDL 뒤 (앱 변경 181)"의 Altibase 두 항목을 앱 변경 182에서 고쳤다고 적고, 블록을 끝내는 `;`가 Altibase 계열에서는 182 전까지 빠졌다고
  바로잡음(`chromite/shardsphere-routine-edit`, [altibase.md](altibase.md) "저장 루틴의 문장 나누기"). 이 문서가 설명하는 코드는 바꾸지 않았다.
- 2026-11-25 Oracle 호출 명세 루틴(`AS LANGUAGE JAVA|C`, `AS EXTERNAL`, `AS MLE`)이 뒤 문장을 합치던 것을 고침: 방언의 `END_BLOCK` 조건과 파서의 본문 없는
  루틴 처리(다음 `;`에서 끝내고 `;`를 남김, 머리를 연 `AS|IS` 바로 뒤에서만)(`chromite/oracle-external-routine-split`). "본문 없는 Oracle 루틴의 문장
  나누기" 절 추가. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle·YashanDB·OceanBase(Oracle 모드)·Altibase 계열의 모든 스크립트 나누기
  (쿼리 창 F5·Ctrl+Enter, 스크립트 실행, Agent 실행 도구), 문장 끝 `;` 남기기
- 2026-11-25 MySQL·MariaDB 방언이 저장 프로그램의 `BEGIN … END` 본문을 한 문장으로 둠, 트리거·이벤트 DDL 글의 이름에 DB, SQL Server DDL 보기·CREATE 대상 글이
  `USE` 배치로 시작(`chromite/ddl-text-runs-as-pasted`). "저장 루틴 DDL 글을 그대로 실행 (MySQL·MariaDB, SQL Server)" 절 추가. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB·TiDB 연결의 모든 스크립트 나누기(쿼리 창 F5, 커서부터 실행, `@include`·`SOURCE`, 작업의 스크립트 실행, Agent 실행 도구),
  MySQL 트리거·이벤트의 DDL 글을 쓰는 DDL 보기·Modify·속성, SQL Server DDL 보기·CREATE 대상·Copy Special DDL·Generate SQL DDL의 글
- 2026-11-25 "Oracle 스크립트 나누기 2" 절 추가, 그 1: `AGGREGATE|PIPELINED|POLYMORPHIC USING` 함수를 본문 없는 루틴으로 보고 `;`를 남김(방언 조건, 파서는
  열린 블록 없이 맞은 `END_BLOCK`)(`chromite/oracle-script-split-more`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle·YashanDB·
  OceanBase(Oracle 모드)의 `CREATE FUNCTION` 나누기와 `;` 남기기
- 2026-11-25 "Oracle 스크립트 나누기 2"의 2: `CREATE TYPE BODY`의 블록 조건(`chromite/oracle-script-split-more`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle·YashanDB·OceanBase(Oracle 모드)의 형식 본문 나누기
- 2026-11-25 "Oracle 스크립트 나누기 2"의 3: 독립 루틴 선언부의 안쪽 서브프로그램(`NESTED_BLOCK_HEADER`, 파서의 겹친 머리)(`chromite/oracle-script-split-more`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle·YashanDB·OceanBase(Oracle 모드)의 `CREATE PROCEDURE|FUNCTION` 나누기(쿼리 창 F5·Ctrl+Enter,
  스크립트 실행, Agent 실행 도구)
- 2026-11-25 "Oracle 스크립트 나누기 2"의 4: 23ai `CREATE … IF NOT EXISTS`의 `EXISTS`가 `IF` 조건이 연 블록을 닫음(방언), 조건 트라이가 뒤집힌 낱말을
  따로 둠(`ExactTokenEntryComparator`), 조건이 연 블록을 조건이 닫으면 내린 머리로 돌아감(`SQLScriptParser`)(`chromite/oracle-script-split-more`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 조건(`makeDialectSkipTokenPredicatesImpl`)을 가진 모든 방언의 스크립트 나누기(Oracle·YashanDB·
  OceanBase(Oracle 모드), Altibase 계열, BigQuery), Oracle의 `CREATE` 나누기
- 2026-11-25 "Oracle 스크립트 나누기 3" 절 추가, 그 1: 패키지 본문의 `AS|IS`가 루틴처럼 선언부 머리를 엶(방언), 맨 바깥 머리 낱말의 머리를 조건의 머리로
  바꿈(`SQLScriptParser`)(`chromite/oracle-script-split-blocks`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle·YashanDB·OceanBase(Oracle
  모드)의 패키지 본문 나누기, `BLOCK_HEADER` 조건을 가진 방언(Oracle 계열, Altibase 계열)의 루틴·트리거 나누기
- 2026-11-25 "Oracle 스크립트 나누기 3"의 2: `DECLARE` 안 서브프로그램이 겹친 머리를 엶(방언 조건 머리에 `DECLARE`·`CREATE … TRIGGER`, 파서는 `DECLARE`
  머리에서도 열고 서브프로그램 머리를 `AS|IS` 낱말에서 선언부로 바꿈)(`chromite/oracle-script-split-blocks`). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: Oracle·YashanDB·OceanBase(Oracle 모드)의 익명 블록·트리거·루틴·패키지 본문 나누기(쿼리 창 F5·Ctrl+Enter, 스크립트 실행, Agent 실행 도구)
- 2026-11-25 "Oracle 스크립트 나누기 3"의 1, Altibase: 패키지 본문의 `AS|IS`가 선언부 머리를 엶(`AltibaseSQLDialect`)(`chromite/oracle-script-split-blocks`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Altibase 계열(Altibase, ShardSphere)의 패키지 본문 나누기
- 2026-12-01 "저장 루틴 DDL 글을 그대로 실행"의 "창의 DB는 숨겨 바꾸지 않는다"에 CREATE 대상·SQL 생성 ▸ DDL 창의 실행 기준을 더함(`chromite/scripting-create-own-session`,
  앱 변경 #199). 회귀 테스트는 실행하지 않았다.
- 2026-12-20 PostgreSQL `BEGIN ATOMIC … END` 본문을 한 문장으로 둠(방언 조건), 코드 블록 방식 `$$` 본문 안의 주석·문자열이 닫는 꼬리표를 가리지 않음(스캐너의
  본문 끝)(결함 522, `chromite/defect-522-pg-parser-atomic-dollar`). "PostgreSQL 스크립트 나누기" 절 추가. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: PostgreSQL 계열 연결의 모든 스크립트 나누기(쿼리 창 F5·Ctrl+Enter, 커서부터 실행, `@include`, 작업의 스크립트 실행, Agent 실행 도구, DDL 탭·Generate
  SQL 글의 실행), 달러 따옴표를 코드 블록으로 읽는 DuckDB·Snowflake·Vertica의 나누기, 매개변수 찾기(`DefaultSQLQueryParameterParser`)
- 2026-12-20 "저장 루틴 DDL 글을 그대로 실행"의 SQL Server 뷰 이름 주석 항목에 뒤의 고침을 적음(작업 586, 문서만)
- 2026-12-20 같은 절의 "남은 것"에서 여러 개체 글의 `GO` 한계를 뺌(작업 590, 문서만)
- 2026-12-20 이름 바꾸기 문장 뒤에도 Object Explorer를 다시 읽음: LSM 문법의 `ALTER TABLE … RENAME TO|AS|CONSTRAINT|INDEX|KEY`, 쿼리 창의 SQL Server `sp_rename`·`sp_renamedb`와
  종류 없는 `RENAME a TO b` 읽기(결함 598, `chromite/defect-598-rename-script-refresh`). "이름 바꾸기 문장 뒤 (결함 598)" 절 추가. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창 DDL 뒤 Object Explorer 갱신(모든 DB), LSM 문법을 쓰는 SQL 편집기 분석·자동 완성의 `ALTER TABLE` 문장, 읽기 전용 검사의 인식기 판단
- 2026-12-20 이름 바꾸기 글 읽기의 패턴이 사용자 글에서 되짚기로 오래 걸릴 수 있던 것을 고침(CodeQL java/redos): 문장 앞 공백·주석은 한 번 훑어 건너뛰고,
  나머지는 독점 수량자와 이름 길이 상한을 씀(결함 598 후속). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창의 `sp_rename`·종류 없는 `RENAME` 뒤 갱신
- 2026-12-26 거절한 `@include` 파일을 사용자의 취소로 알리던 것을 고침(작업 737, `chromite/task-737-script-task-reason`, 위 "거절은 예외, 취소는 false"). 없는 파일은 "건너뛰고 계속"에서도 멈춘다고 바로잡음. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창과 SQL 터미널의 `@include`·`SOURCE`(읽기 전용 연결, 쓰기 허용 시간, 위험한 문 질문)
- 2026-12-27 SQLite의 `CREATE TRIGGER`를 본문의 `;`에서 나누지 않음, 현재 문장이 본문·문자열·주석·괄호 안의 `;` 뒤에서 시작하지 않음(작업 862,
  `chromite/task-862-sqlite-trigger-split`, 위 "SQLite 스크립트 나누기"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 현재 문장(실행, 복사, 행 수, 식,
  이전·다음 문장, 실행 계획), 자동 완성·이름 이동·AI 도우미가 읽는 커서의 문장, SQLite·libSQL·Cloudflare D1의 스크립트 실행·스크립트 작업·Agent `runScript`
- 2026-12-27 문장의 첫 글자 바로 앞의 커서를 그 문장으로 봄(작업 880, `chromite/task-880-next-statement-one-line`, 위 "한 줄의 여러 문장과 커서"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 현재 문장(실행, 복사, 행 수, 식, 실행 계획), 커서부터 실행, 이전·다음 문장, 자동 완성·이름 이동·AI 도우미가 읽는 커서의 문장
- 2026-12-27 SQL 스크립트 작업의 `@include`·`SOURCE` 상대 경로가 스크립트 파일의 폴더에서 시작(작업 923, `chromite/task-923-task-script-include`, 위 "`@include`"). 전에는 작업이
  파일을 알면서도 "needs a saved script"로 실패했다. 자기 자신을 포함한 스크립트는 한 번 더 돌지 않고 바로 거절된다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 스크립트 작업의 직접 실행과 예약 실행
- 2026-12-27 SQL 스크립트 작업의 실패 글이 포함한 파일과 줄을 말함(작업 928, `chromite/task-928-included-file-in-error`, 위 "`@include`"). 전에는 작업의 스크립트만 있어
  다른 파일에서 문장을 찾게 했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL 스크립트 작업의 실패 글과 로그, 쿼리 창 오류의 줄·열과 Go to Error
- 2026-12-28 `BEGIN … END` 안의 `CASE … END`가 본문을 나누지 않고, `GO`가 끝나지 않은 블록을 끝냄(작업 963, `chromite/task-963a-case-end`, 위 "본문의 CASE … END와 문장 나누기"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 블록 규칙이 `BEGIN`/`END`인 방언(SQL Server, Sybase, Firebird, Snowflake, 기본 규칙을 쓰는 방언)의 스크립트 실행, 현재 문장, SQL 스크립트 작업
- 2026-12-28 SQL Server·Sybase에서 프로시저·함수·트리거의 정의부터 배치 끝까지가 한 문장(작업 963, `chromite/task-963c-module-batch`, 위 "SQL Server 프로시저·함수·트리거의 본문"). `GO` 없이
  본문 뒤에 쓴 `@set`·`@include`는 이제 오류 102다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server·Sybase의 스크립트 실행, 현재 문장(실행, 복사, 행 수, 식), 커서부터,
  이전·다음 문장, 자동 완성, 이름 이동, 위험한 문 질문, 읽기 전용 판단, SQL 스크립트 작업, Agent
- 2026-12-28 닫히지 않은 블록을 버리지 않고, 트랜잭션을 시작하는 `BEGIN`을 한 문장으로 읽음(작업 978, `chromite/task-978a-open-blocks`, "닫히지 않은 블록과 트랜잭션의 BEGIN"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 스크립트 실행, 현재 문장, 커서부터, 이전·다음 문장, 위험한 문 질문, 읽기 전용 판단, 쓰기 허용 시간, SQL 스크립트 작업, Agent
- 2026-12-29 본문 안의 `END IF` 등이 바깥 블록을 닫지 않고, MariaDB의 루틴 밖 복합문을 한 문장으로 읽음(작업 978, `chromite/task-978b-block-ends`, "본문 안의 END IF와 MariaDB의 단독 복합문"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 스크립트 실행, 현재 문장, 커서부터, 이전·다음 문장, 위험한 문 질문, 읽기 전용 판단, 쓰기 허용 시간, SQL 스크립트 작업, Agent
- 2026-12-29 이름이나 절로 쓰인 블록 낱말(`loop` 열, `IF EXISTS`, `FOR UPDATE` 등)이 뒤의 문장을 삼키지 않음(작업 1156, `chromite/task-1156-block-words`, "이름이나 절인 블록 낱말"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: T-SQL을 뺀 모든 DB의 스크립트 실행, 현재 문장, 커서부터, 이전·다음 문장, 위험한 문 질문, 읽기 전용 판단, SQL 스크립트 작업, Agent
- 2026-12-30 `@include` 파일의 줄바꿈을 그대로 실행함(작업 1325, `chromite/task-1325c-line-ends-modify`), "`@include`". 전에는 CRLF를 LF로 바꾸었다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `@include`를
  쓰는 쿼리 창, SQL 스크립트 작업, 예약 실행.
- 2027-01-02 종류가 있는 색인, `CONCURRENTLY`, 이름 없는 색인을 만든 뒤에도 탐색기를 다시 읽음(작업 1415, `chromite/task-1415-index-kinds`, 위 "DDL 뒤 탐색기 갱신"). 영향받을 수 있는 기능: 쿼리 창의 DDL 뒤 탐색기 갱신, `CREATE INDEX`의 자동 완성. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `USING`을 테이블 앞에 쓴 색인을 만든 뒤에도 탐색기를 다시 읽음(작업 1423, `chromite/task-1423-index-using`, 위 "DDL 뒤 탐색기 갱신"). 영향받을 수 있는 기능: 쿼리 창의 DDL 뒤 탐색기 갱신, `CREATE INDEX`의 자동 완성. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `DROP PACKAGE` 등 패키지를 만들지 않는 문장이 뒤의 문장을 삼키지 않음(작업 1472, `chromite/task-1472-package-header`, 위 "PACKAGE를 쓰는 다른 문장"). 영향받을 수 있는 기능: Oracle, Altibase, YashanDB의 스크립트 실행, 현재 문장, 위험한 문 질문, 읽기 전용 판단, SQL 스크립트 작업, Agent. 회귀 테스트는 실행하지 않았다
- 2027-01-02 선언부의 `CASE … END`가 PL/SQL 블록을 나누지 않음(작업 1458, `chromite/task-1458-case-in-declarations`, 위 "선언부의 CASE"). 영향받을 수 있는 기능: Oracle, Altibase, YashanDB, Vertica, SAP HANA의 스크립트 실행, 현재 문장, 위험한 문 질문, 읽기 전용 판단, SQL 스크립트 작업, Agent. 회귀 테스트는 실행하지 않았다
- 2027-01-02 한 줄이 긴 스크립트를 나누는 시간이 줄 길이의 제곱으로 늘지 않음(작업 1459, `chromite/task-1459-batch-delimiter-line`, 위 "긴 줄과 배치 구분자"). 영향받을 수 있는 기능: SQL Server와 배치 구분자를 쓰는 DB의 스크립트 실행, 현재 문장, `GO`. 회귀 테스트는 실행하지 않았다
