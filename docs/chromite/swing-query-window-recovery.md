# Swing 쿼리 창 자동 저장과 복원

## 목적

SWT에는 스크립트 자동 저장(편집기를 닫거나 끝낼 때 스크립트 파일에 저장)과 다시 시작할 때 열려 있던 편집기를 다시 여는 기능이 있었다
(대조 감사 B-S38, A-S17). Swing 쿼리 창은 끝낼 때 저장 질문만 있고, 다음 시작에는 빈 문서 영역이었다. 프로세스가 비정상 종료되면
저장하지 않은 글이 사라졌다.

Swing은 열린 쿼리 창을 작업 공간의 복원 파일에 저장하고, 다음 시작에서 한 번 물어 연결·기본 DB/스키마와 함께 다시 연다.
연결은 하지 않고, 아무것도 다시 실행하지 않는다.

## 동작

- **자동 저장**: 10초마다(`QueryWindowRecovery.SAVE_INTERVAL_MS`) 열린 쿼리 창의 상태를 만들어 지난번과 다를 때만 쓴다. 메인 창이 닫힐 때
  (File > Exit, 창 닫기, 업데이트의 다시 시작, 외부 종료 요청) 한 번 더 바로 쓴다. 프로세스를 강제로 끝내면 마지막 10초 주기의 상태가 남는다.
- **저장하는 것**: 창 순서와 활성 창, 창 이름(`SQLQueryN.sql` 또는 파일 이름), 파일 경로, 연결(프로젝트 이름 + 연결 ID), 기본 DB/스키마,
  고침 여부, 커서 위치, 탭 고정(2026-11-12), 창의 실행 기준(2026-12-02, 아래 "실행 기준"). 글은 파일에 없는 것만 저장한다(고친 창, 한 번도 저장하지 않은 창). 고치지 않은 파일 창은 경로만 적는다.
- **저장하지 않는 창**: Query Library 쿼리 창(라이브러리에 저장된다), 고치지 않은 Modify 창(그 사이 개체 정의가 바뀌었으면 옛 정의를 실행할 위험).
  고친 Modify 창은 글을 잃지 않도록 평범한 쿼리 창으로 복원한다(Debug·실행 뒤 탐색기 갱신 연결은 없다. 실행 기준은 2026-12-02부터 남는다). DDL 탭, 테이블 디자이너, 도구 문서도 넣지 않는다.
- **끝낼 때**: 저장 질문(Save / Don't Save / Cancel)은 그대로다. Save는 파일에 쓰고, Don't Save는 파일에 쓰지 않는다. 어느 쪽이든 창의 지금 상태가
  복원 파일에 남아 다음 시작에서 돌아온다(Don't Save한 창은 고친 창으로). 버리려면 다음 시작의 질문에서 Discard를 고른다.
- **복원 질문**: 메인 창이 열린 뒤 한 번 묻는다. "Restore N query windows from the last session? Nothing is run: a window connects when you
  run a query in it." / "지난 세션의 쿼리 창 N개를 복원할까요? 아무것도 실행하지 않습니다. 창은 쿼리를 실행할 때 연결합니다."
  단추는 **Restore**(기본, 아무것도 실행하지 않음)와 **Discard**다. 복원할 창이 없으면 묻지 않는다.
- **Restore**:
  - 창을 같은 순서로 열고 예전 활성 창을 보인다. 파일 창은 파일을 다시 읽고(고친 창은 저장한 글로 바꾸고 고침 표시), 파일이 없어진
    고치지 않은 창은 건너뛴다. 고친 창의 파일이 없어졌으면 그 경로로 열고, 저장하면 다시 만든다.
  - 연결은 프로젝트 이름과 연결 ID로 찾는다(연결 이름이 바뀌어도 찾는다). 지워진 연결이면 연결 없이 연다(2026-11-12부터 SQL Editor 도구 막대의 첫 단추(연결 변경, 서버가 없는 창에서는 "서버 선택"), Ctrl+9나 실행할 때 서버를 한 번 고른다, [swing-frontend.md](swing-frontend.md) "쿼리 창은 한 서버의 창").
  - **연결하지 않는다.** 창의 문서 탭과 상태 표시줄에 연결이 보이고(2026-11-12 #74까지는 도구 막대의 서버 표시, 그 전에는 연결 콤보에도), DB 콤보(꺼짐)와 상태 줄에 복원할 기본 DB/스키마(`DB.스키마`)가 보인다.
    사용자가 그 창에서 실행하면 연결되고, 창의 세션이 처음 열릴 때 예전 기본 DB/스키마를 적용한 뒤 실행한다. 이미 연결된 연결(다른 창이 연결함)의 창은
    그때 세션을 열고 적용한다.
  - **아무것도 다시 실행하지 않는다.** 결과, 메시지, 실행 계획, `@set` 변수, 열린 트랜잭션은 복원하지 않는다.
  - 새 쿼리 창 번호는 복원한 `SQLQueryN.sql` 다음부터다.
- **Discard**(또는 대화상자 닫기): 창을 열지 않는다. 복원 파일은 지우지 않고 `query-windows.discarded.json`으로 한 번 남긴다(잘못 누른 경우 손으로 되살릴 수 있게).
  다음 Discard가 덮어쓴다.
- **질문 중에 앱이 끝날 때**(밖에서 끝냄, `ChromiteSwingApplication.stop` → 메인 창 `dispose`): 질문 대화상자가 메인 창과 함께 닫히지만 답이 아니다.
  복원도 버리기도 하지 않고 지난 세션의 파일을 그대로 두어 다음 시작에서 다시 묻는다(2026-11-08, 후속 38).

- **탭 고정과 닫은 탭**(2026-11-12, 앱 변경 #42): 고정한 쿼리 창 탭은 `pinned`로 저장되고 복원하면 다시 고정된다(왼쪽에 모임).
  `pinned`가 없는 옛 파일은 고정 안 함으로 읽는다(`version` 그대로 1). 문서 탭 메뉴의 **닫은 탭 다시 열기**는 창 하나의 기록과 복원을 이 클래스와 함께 쓴다
  (`QueryWindowRecovery.capture`, `restore(Window)`): 닫을 때(질문에 답한 뒤) 같은 기록을 메모리에 최근 10개 두고, 다시 열 때 같은 규칙으로 연결하지 않고
  아무것도 실행하지 않는다. 저장하지 않고 닫은 글도 고친 창으로 돌아온다. 넣지 않는 창도 같다(Query Library 창, 고치지 않은 Modify 창).
  메뉴와 탭 고정은 [swing-frontend.md](swing-frontend.md) "문서 탭 메뉴".
- **끌어서 바꾼 탭 순서**(2026-11-22, 앱 변경 #171): 창 순서는 문서 탭의 순서(`MainFrame.getQueryWindows`가 탭을 왼쪽부터 읽음)라, 탭을 끌어
  옮기면 다음 주기 저장에 그 순서가 들어가고 복원도 그 순서로 연다. 복원 파일 모양과 이 클래스의 코드는 바뀌지 않았다. 고정 탭은 복원할 때 고정 탭 무리의 끝에
  차례로 붙으므로(`DocumentTabMenu.setPinned`) 고정 탭끼리의 순서도 그대로 돌아온다.
- **별도 창**(2026-11-22, 앱 변경 #173): 별도 창으로 옮긴 쿼리 창도 저장한다(탭 다음, 옮긴 순서). 복원하면 메인 창의 **탭**으로 돌아온다(창 자리는 저장하지 않음:
  끈 모니터나 바뀐 배율에서 틀린 자리에 뜨지 않게). 활성 창이 별도 창이었으면 그 탭이 골라진다. 복원 파일 모양은 그대로다.
- **오른쪽 칸**(2026-12-01, 앱 변경 #200, 우측 표시): 오른쪽 칸의 쿼리 창도 저장한다(탭 다음, 별도 창 앞). 복원하면 별도 창처럼 메인 창의 **탭**으로
  돌아오고 나누기는 다시 세우지 않는다(사용자 결정 2026-12-01). 복원 파일 모양과 이 클래스의 코드는 그대로다.
- **실행 기준**(2026-12-02, 앱 변경 #211, 교차 확인 #206 "결함 1"): 개체 명령으로 연 창은 기본 DB/스키마와 따로 실행이 갈 곳을 가진다
  (`SqlEditorPanel.RunPlace`): 프로시저 실행 창의 루틴 DB/스키마(`setRunDefaults`), 수정·Go to Source·새 개체 틀·Schema Compare·CREATE 대상·SQL 생성 ▸ DDL 창처럼
  글이 세션을 옮겨 가는 곳(`setScriptPlace`), 글이 시작하는 곳 밖으로도 세션을 옮기는 창(삭제·이름 바꾸기·속성·새 개체 미리 보기의 "쿼리 창에서 열기",
  SQL Server 보안·복원 스크립트, 여러 DB의 CALL 글: `setScriptLeavesPlace`, 앱 변경 #202). 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle 창은 실행할 때
  그곳으로(마지막 것은 공유 세션이 어디에 있든) 자기 세션을 연다([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "주 세션을 함께 쓰는 창의 자기 세션",
  "개체의 곳으로 옮겨 가는 글", "여러 곳으로 옮겨 가는 글"). 이것을 `runPlace`로 저장하고 복원할 때 여는 명령과 같은 메서드로 다시 정한다
  (`SqlEditorPanel.setRunPlace` → `setRunDefaults`/`setScriptPlace`/`setScriptLeavesPlace`). 그래서 복원한 창의 첫 실행이 다시 시작 전처럼
  자기 세션에서 돌고 함께 쓰는 세션은 움직이지 않는다. 닫은 탭 다시 열기도 같은 기록이라 함께 남는다. 실행 기준이 없는 창(평범한 쿼리 창, 개체에서 연 New Query·
  상위 N개 행 등)은 칸을 쓰지 않아(`null`은 쓰지 않음) 그 창의 기록은 전과 같다. 칸이 없는 옛 파일은 실행 기준 없음으로 읽는다(`scriptLeavesPlace`는 거짓, `version` 그대로 1).
  - 전에는 저장하지 않아(설계 주석 "Not kept across a restart") 복원한 창이 기본 DB/스키마만 가졌다. 주 세션을 함께 쓰는 창은 그 이름을 적용하지 않으므로(아래
    "주 문맥을 함께 쓰는 창에는 적용하지 않음") 창은 공유 세션에 있었고, 글의 `USE B`(SQL Server 프로시저 실행·수정·CREATE 대상·DDL, MySQL 트리거 수정)나
    `ALTER SESSION SET CURRENT_SCHEMA=B`(Oracle 수정)가 그 세션을 옮겨 같은 연결의 모든 창이 B에서 돌았다.
  - 자기 세션 자체(서버 세션, 그 세션에서 고른 DB)는 저장하지 않는다. 다시 시작 전에 자기 세션 창의 DB 선택으로 실행 기준과 다른 곳을 골랐다면 복원한 창의 첫 실행은
    실행 기준의 곳에서 연다(고른 곳은 다시 고른다).

- **줄바꿈**(작업 1325): 저장하지 않은 글은 들어온 줄바꿈 그대로, 새 줄이 쓸 줄바꿈(`lineSeparator`)과 함께 저장한다. 복원한 창은 다시 시작하기 전과 같은 글을 실행하고
  저장한다. `lineSeparator`가 없으면 아직 줄바꿈을 정하지 않은 새 창이거나 옛 파일(글이 `\n`뿐)이고, 창의 파일이 있으면 그 파일의 줄바꿈을 쓴다(`version` 그대로 1).
  되돌리기 기록은 저장하지 않는다. 규칙은 [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "줄바꿈".

- **바뀐 파일**(작업 1488): 고친 글이 있는 파일 창은 글이 시작한 파일의 해시(`fileHash`)를 함께 저장한다. 앱을 끝낸 동안 파일이 바뀌었으면 복원한 창을 저장할 때 덮어쓸지 묻는다
  ([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "저장할 때 디스크의 파일과 비교"). 칸이 없는 옛 파일은 복원할 때의 파일을 기준으로 하므로, 그 앞에 바뀐 것은 알 수 없다.

## 구조

| 위치 | 역할 |
|---|---|
| `ui.swing` `QueryWindowRecovery` (새로 만듦) | 상태 만들기(EDT), 주기 저장(Swing 타이머 + 쓰기 스레드 하나), 끝낼 때 저장, 복원 질문, 창 다시 열기, 연결 찾기 |
| `ui.swing` `MainFrame` | `QueryWindowRecovery.Host` 구현(Query Library 호스트와 같은 메서드), 창이 열린 뒤 `start`, `dispose`에서 `stop`, 복원한 `SQLQueryN` 번호 뒤로 새 창 번호 |
| `ui.swing` `SqlEditorPanel` | `DefaultObjectNames`(기본 DB/스키마 이름), `getDefaultObjectNames`, `setRestoredDefaults`, 세션 열기를 `openWindowContext` 하나로 모아 처음 열 때 복원값 적용, 연결 전 DB 콤보·상태 줄에 복원값, 실행 기준 묶음 `RunPlace`와 `getRunPlace`·`setRunPlace`(2026-12-02) |
| `ui.swing` `internal.ScriptsMessages` | 복원 질문 문구(영어, 한국어) |
| `ui.swing` `DocumentTabMenu` | 탭 고정 상태(`isPinned`)와 고정(`setPinned`, 복원할 때 `Host.pinQueryWindow`로), 닫은 창 기록(`capture`)으로 다시 열기 |
| 작업 공간 `.metadata/chromite-recovery/query-windows.json` | 복원 파일(JSON, UTF-8). `query-windows.discarded.json`은 마지막으로 버린 것 |

복원 파일 모양(`version` 1):

```json
{"version":1,"active":1,"windows":[
  {"name":"SQLQuery1.sql","project":"General","connection":"<연결 ID>","catalog":"chr_db","schema":"dbo","modified":true,"text":"SELECT ...","caret":22},
  {"name":"report.sql","file":"D:\\...\\Scripts\\report.sql","project":"General","connection":"<연결 ID>","catalog":"master","schema":"dbo","modified":false,"caret":0,"pinned":true},
  {"name":"SQLQuery3.sql","project":"General","connection":"<연결 ID>","catalog":"chr_db","schema":"dbo","modified":false,"text":"USE chr_b\nGO\n...","caret":0,"pinned":false,
   "runPlace":{"scriptPlace":{"catalog":"chr_b","schema":"dbo"},"scriptLeavesPlace":false}}
]}
```

## 설계 결정과 이유

- **스크립트 파일이 아니라 복원 파일에 저장.** SWT 자동 저장은 새 편집기마다 Scripts 폴더에 파일을 만들고 그 파일에 썼다. Swing 쿼리 창은 SSMS처럼
  저장 전에는 파일이 없는 `SQLQueryN.sql`이고, 끝낼 때 저장 질문이 있다. 파일에 몰래 쓰면 "Don't Save"의 뜻이 바뀌고 Scripts 폴더가 빈 스크립트로 찬다.
  복원 파일은 파일 저장과 따로라 질문의 뜻을 바꾸지 않으면서 저장하지 않은 글을 잃지 않는다.
- **한 파일, 임시 파일을 거쳐 바꿔 넣기**(`ATOMIC_MOVE`). 쓰는 중에 죽어도 이전 상태나 새 상태 중 하나가 남는다. 창마다 파일을 두면 목록과 글이 어긋날 수 있다.
- **주기 비교.** 10초마다 EDT에서 상태를 JSON으로 만들어 지난번과 같으면 쓰지 않는다. 문서 리스너나 이벤트를 창마다 달지 않아도 글, 서버 고르기(2026-11-12까지 연결 콤보),
  DB 콤보, 저장, 탭 열고 닫기, 커서까지 한 곳에서 잡는다. 쓰기는 작업 스레드 하나에서 하고, 끝낼 때의 마지막 쓰기는 EDT에서 바로 한다
  (먼저 대기하던 쓰기가 나중에 덮지 않도록 번호로 거른다).
- **질문은 창이 열린 뒤 한 번, Restore가 기본.** 복원은 아무것도 실행하지 않으므로 기본 단추여도 안전하다(공통 규칙: 실행하거나 바꾸는 확인만 취소가 기본).
  묻는 동안과 그 전에는 주기 저장을 시작하지 않아 지난 세션의 파일을 덮어쓰지 않는다.
- **연결하지 않고 복원, 첫 실행 때 기본 DB/스키마 적용.** 시작할 때 창마다 연결하면 서버가 꺼져 있거나 비밀번호를 묻는 연결이 시작을 막는다.
  기본 DB/스키마는 창의 세션이 처음 열릴 때(`SqlEditorPanel.openWindowContext`) 적용한다. 실행, 실행 계획, 기본 DB 읽기, 커밋 방식 읽기가 모두 이 메서드로
  세션을 열므로 어느 것이 먼저 열어도 첫 실행 전에 적용된다(적용 중이면 실행이 기다린다). 새 세션이라 트랜잭션이 없어, PostgreSQL처럼 DB를 바꾸면
  세션을 다시 여는 경우에도 물을 것이 없다(트랜잭션 안전 규칙).
- **주 문맥을 함께 쓰는 창에는 적용하지 않음.** "쿼리 창마다 별도 연결"이 꺼졌거나 "단일 연결" 연결이면 창들이 연결의 주 문맥을 함께 쓴다. 복원한 창이
  그 기본값을 바꾸면 같은 연결의 다른 창(복원한 다른 창 포함)의 기본값이 바뀐다. 이때는 적용하지 않고 함께 쓰는 기본값을 보인다(로그에 남김).
- **Discard는 한 번 남김.** 저장하지 않은 글이 들어 있으므로 잘못 누르면 되살릴 길을 하나 둔다. 화면에는 노출하지 않는다.
- **켜고 끄는 설정 없음.** 매번 묻고 Discard로 버릴 수 있어서 설정을 더하지 않았다(요청 범위 밖).

## upstream 대비 변경점

- SWT 자동 저장(`SQLPreferenceConstants` 자동 저장 키, 스크립트 파일에 저장)과 편집기 다시 열기(Eclipse 작업대 메멘토)를 옮기지 않고 Swing에 새로 썼다.
- SWT는 다시 열 때 묻지 않았다. Swing은 한 번 묻는다(Restore 기본).
- SWT 다시 열기는 편집기 입력(스크립트 파일)과 연결을 되살렸다. Swing은 저장하지 않은 창의 글, 기본 DB/스키마, 커서 위치도 되살린다.

## 확인

회귀 테스트는 만들지 않았다(요청 없음). 앱 사본에서 확인한 내용은 아래 "확인 기록"에 있다.

### 확인 기록 (2026-11-08, Windows, 이 브랜치 빌드, 작업 공간 사본, Docker 테스트 DB의 임시 DB `chr_script_autosave`, 프로세스 안 드라이버로 조작)

| 확인 | 결과 |
|---|---|
| 세션 1(영어): 스크립트 2개를 PostgreSQL, 1개를 SQL Server에 묶고 Object Explorer > Recent Scripts | PostgreSQL: `pg-new.sql`, `reports/pg-old.sql`(최근 고친 순), SQL Server: `report.sql`, MariaDB: 꺼진 "No scripts linked to this connection". 둘째 항목을 고르면 `pg-old.sql - PostgreSQL 테스트` 탭 |
| 세션 1: SQL Server 창(DB `chr_script_autosave`), MariaDB 창(`chr_script_autosave`), PostgreSQL 창 2개, `report.sql`을 열고 고침(커서 10), 12초 대기 | 복원 파일에 창 6개, 저장하지 않은 글, 기본 DB/스키마, 커서가 기록됨 |
| 프로세스 강제 종료(Stop-Process -Force) 뒤 다시 시작 | "Restore 6 query windows from the last session?…", Restore가 초점·기본 단추. 누르기 전 문서 탭 0개, 모든 연결 끊김 |
| Restore | 창 6개가 같은 순서, 활성 창 SQLQuery1. 고친 창에 `*`, 글·커서 그대로. **모든 연결이 끊긴 채**, DB 콤보는 꺼진 `chr_script_autosave.dbo` 등, 상태 줄 `chr_script_autosave.dbo` |
| 복원 뒤 New Query | `SQLQuery5.sql`(복원한 SQLQuery4 다음) |
| SQL Server 창 실행 `SELECT DB_NAME()` | 그때 연결되고 결과 `chr_script_autosave`(예전 DB). 같은 연결의 `report.sql` 창은 `master` |
| MariaDB 창 실행 `SELECT DATABASE()` | `chr_script_autosave` |
| PostgreSQL 창에서 스키마 `s2`로 바꾸고 File > Exit → 저장 질문에서 Don't Save | 앱이 끝나고 `report.sql` 파일은 그대로. 복원 파일에 창 7개(Don't Save한 글 포함, 스키마 `s2`) |
| 다시 시작(`-nl ko`) | "지난 세션의 쿼리 창 7개를 복원할까요? 아무것도 실행하지 않습니다. 창은 쿼리를 실행할 때 연결합니다." 단추 `복원`(기본)·`버리기` |
| 복원 뒤 PostgreSQL 창 실행 `SELECT current_database(), current_schema()` | `chr_script_autosave`, `s2`(예전 스키마가 창의 세션에 적용됨) |
| 한국어 Recent Scripts | 메뉴 `최근 스크립트`, 도구 설명 `이 연결에 묶은 스크립트, 최근에 고친 것부터`, 빈 목록 `이 연결에 묶은 스크립트가 없습니다` |
| 다시 시작 뒤 `버리기` | 창 0개. `query-windows.discarded.json`(이전 내용)이 남고 `query-windows.json`은 빈 목록 |
| 빈 목록으로 다시 시작 | 질문 없음 |

확인하지 못한 것: 주 문맥을 함께 쓰는 창(별도 연결 끔)에서 복원값을 적용하지 않는 경로, Modify 창·Query Library 창을 빼는 경로(코드로만 확인).

### 확인 기록 (2026-12-02, 실행 기준)

빌드: 고치기 전 `origin/command` `6439d07ef1`, 고친 뒤 이 브랜치(둘 다 `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` →
`BUILD SUCCESS`). 앱 사본 하나(빈 `-data`·`-configuration`·`CHROMITE_DATA`), 150%, 한국어, 앱 안 시험 에이전트(Swing 개체를 직접 부름, OS 입력·시스템 클립보드 없음).
시험 VM: SQL Server 2022(MS), MySQL 8.4(MY, 3307), Oracle 26ai(ORA, 1521, 연결 기본 스키마 A), PostgreSQL 17(PGS, 모든 데이터베이스 표시). 모두 수동 커밋,
"쿼리 창마다 별도 연결" 안 함(주 세션을 함께 씀). A=`chr_211_a`(연결 기본값), B=`chr_211_b`, 같은 이름 표 `chr_211_t`(A 1행, B 2행). 다시 시작은 앱 프로세스를 끝내고
(마지막 주기 저장 뒤) 다시 띄워 "복원". 서버 쪽은 따로 연 관리 세션에서 `sys.dm_exec_sessions`(DB·`program_name`·`open_transaction_count`), `PROCESSLIST`+`INNODB_TRX`,
`v$session`+`v$transaction`, `pg_stat_activity`로 읽었다.

창(세션 1에서 엶): W1(평범한 창), B 프로시저의 프로시저 실행(`runDefaults`), B 뷰의 수정(글을 고침, `scriptPlace`), B 뷰의 스크립팅 ▸ CREATE 대상, B 프로시저의 SQL 생성 ▸ DDL,
MY W1과 B 트리거의 수정(고침), ORA W1과 B 프로시저의 수정(고침), PGS W1·B의 public에서 새 쿼리·(고친 뒤만) B 함수의 프로시저 실행.

| 확인(다시 시작 → 복원 → 연결, W1에서 `INSERT`(SQL Server·MySQL·Oracle 고친 뒤) 뒤 복원한 창에서 F5) | 고치기 전 | 고친 뒤 |
|---|---|---|
| 복원 파일 | 실행 기준 칸 없음 | 프로시저 실행 창 `runPlace.runDefaults` B, 수정·CREATE 대상·DDL 창 `runPlace.scriptPlace` B(MY `{"catalog":"chr_211_b"}`, ORA `{"schema":"CHR_211_B"}`), 평범한 창·B의 새 쿼리 창은 칸 없음 |
| MS 프로시저 실행 창 | 창 `scriptPlace=null runDefaults=null`, 주 세션(52)에서 돎. W1의 `DB_NAME()` `chr_211_b`, 서버 52 = `chr_211_b`(W1의 트랜잭션 1) | 창이 자기 세션 `SQLEditor <SQLQuery2.sql>`(56, B)을 엶, 결과 `chr_211_b, 2`. W1 `chr_211_a, 53`, 서버 53 = A(트랜잭션 1) |
| MS 수정 창(W1을 사용자의 `USE chr_211_a`로 돌려 놓고) | W1 B로 옮겨짐(서버 52 = B), `ALTER VIEW`가 W1의 트랜잭션에 들어감 | 자기 세션 57(B), W1 A |
| MS CREATE 대상 창 | W1 B로 옮겨짐 | 자기 세션 58(B). 수정 창(57)의 커밋하지 않은 `ALTER VIEW` 잠금을 기다렸다가 57을 롤백하자 끝남(수동 커밋에서 같은 뷰를 바꾸는 두 창, #199 기록과 같음). W1 A |
| MS SQL 생성 ▸ DDL 창(`CREATE PROCEDURE`, 2714 이미 있음) | W1 B로 옮겨짐. 그 오류가 공유 세션에서 나 **W1의 `INSERT`가 서버에서 롤백됨**(`open_transaction_count` 0; SQL Server는 이 오류로 트랜잭션을 끝냄, 관리 세션에서 같은 순서로 `@@TRANCOUNT` 1 → 0 확인) | 자기 세션 65(B)에서 2714. W1 A, 트랜잭션 그대로(`open_transaction_count` 1) |
| MY 트리거 수정 창(`DROP TRIGGER`·`USE chr_211_b`·`CREATE TRIGGER`) | 주 세션(29784)에서 돎, W1 `chr_211_b`, 서버 `PROCESSLIST` 29784 = B | 자기 세션 29819(B). W1 `chr_211_a, 29817`, `INNODB_TRX` `RUNNING` 1행 그대로(DDL이 W1을 커밋하지 않음) |
| ORA 수정 창(`ALTER SESSION SET CURRENT_SCHEMA=CHR_211_B`·`CREATE OR REPLACE`) | W1 `CHR_211_B, 88`, 서버 88 = `CHR_211_B` | 자기 세션 249(`CHR_211_B`). W1 `CHR_211_A, 260`, `v$transaction` W1 `tx open` 그대로 |
| PGS B의 새 쿼리 창(평범한 창) | B의 주 세션에 묶임(`instance=chr_211_b`), 결과 `chr_211_b, public`, W1 A | 같음 |
| PGS B 함수의 프로시저 실행 창 | (고치기 전에는 열지 않음) | 복원 뒤 `runDefaults=chr_211_b.public`, B의 주 세션에서 결과 2(스키마 검사 통과), W1 A |
| 닫은 탭 다시 열기(MS CREATE 대상 창을 닫고 다시 엶) | (해당 없음) | 다시 연 창 `scriptPlace=chr_211_b.dbo`, F5 → 자기 세션(B), W1 A |
| 옛 파일(고치기 전 빌드가 쓴 복원 파일)을 고친 빌드로 복원 | — | 창 11개가 모두 돌아옴, 실행 기준 없음(전과 같음) |

시험이 연 트랜잭션은 모두 명시적으로 롤백했고, 시험 DB/사용자는 끝에 지우고 카탈로그로 0건을 확인했다.

**#202(`scriptLeavesPlace`) 위로 다시 올린 뒤(2026-12-02, `origin/command` `0fae35f932` 위, 같은 빌드 명령 → `BUILD SUCCESS`):** 실행 기준에 #202의 "글이 여러 곳으로
옮겨 감"(`scriptLeavesPlace`)을 더해 같은 길로 저장·복원한다. SQL Server(MS, 공유, 수동 커밋)에서 W1, B 뷰의 수정 창(고침), B 프로시저의 삭제 ▸ 미리 보기 ▸ 쿼리 창에서 열기
창(`openMovingScript`, 글 `USE chr_211_b;` / `DROP PROCEDURE …;` / `USE chr_211_a;`)을 열고 다시 시작했다. 복원 파일: 수정 창 `{"scriptPlace":{"catalog":"chr_211_b","schema":"dbo"},
"scriptLeavesPlace":false}`, 삭제 창 `{…,"scriptLeavesPlace":true}`, W1 칸 없음. 복원 → W1 `INSERT` → 수정 창 F5: 자기 세션 69(B), W1 `chr_211_a, 65`. 삭제 창(`leaves=true`) F5:
자기 세션 70을 열고 위험한 문 확인 뒤 실행, 글의 끝 `USE chr_211_a`는 그 세션만 옮김(서버 70 = A), W1 65 = A·`open_transaction_count` 1 그대로. 모든 창 롤백 뒤
프로시저는 남아 있음(`sys.procedures` 1). 고치기 전 빌드가 쓴 옛 파일도 창 11개로 복원(실행 기준 없음, `leaves=false`).
확인하지 못한 것: MariaDB 11.8(MySQL 8.4만 시험, 같은 드라이버 길), Go to Source·오류로 가기·새 개체 틀·Schema Compare 창의 복원(같은 `scriptPlace` 길, 코드 읽기),
"쿼리 창마다 별도 연결" 켠 연결의 복원(실행 기준이 있어도 `getRunContext`가 자기 세션을 그대로 씀, 코드 읽기).
## 변경 이력

- 2026-11-08 최초 작성: 쿼리 창 자동 저장(10초 주기, 닫을 때)과 다시 시작할 때 복원(한 번 묻기, 연결하지 않고 열기, 첫 세션에 기본 DB/스키마 적용),
  SWT 감사 B-S38·A-S17 (`chromite/script-autosave`)
- 2026-11-08 후속 38(`chromite/followups-4`): 복원 질문이 열린 동안 앱이 끝나면 `start()`가 닫힌 질문을 Discard로 보고 지난 세션의 파일을 옮긴 뒤
  이미 멈춘 쓰기 실행기에 저장을 넣어 `RejectedExecutionException`이 났다(`stop()`이 질문의 중첩 이벤트 루프 안에서 먼저 돎). `stop()`이 `stopped`를 세우고,
  `start()`는 질문이 돌아온 뒤 그 값을 보면 아무것도 하지 않는다. 확인: 창 2개를 남기고 다시 시작 → 질문이 열린 채 시험 코드가 `ChromiteSwingApplication.stop()` 호출 →
  앱이 끝나고 `.log`·`chromite-debug.log`에 `RejectedExecutionException` 없음, `query-windows.json` 그대로(`discarded` 없음) → 다음 시작에서 같은 질문, 복원으로 창 2개.
  회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #42(`chromite/tabs-toolbar`): 탭 고정(`pinned`)을 저장·복원, 창 하나의 기록·복원(`capture`, `restore(Window)`)을 문서 탭 메뉴의
  닫은 탭 다시 열기가 함께 씀. "동작"의 "탭 고정과 닫은 탭". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 복원한 창의 연결이 보이는 곳과 서버 고르기를 도구 막대의 연결 변경 단추로 고침(앱 변경 #74, `chromite/change-connection`)
- 2026-11-22 앱 변경 #171(`chromite/document-tab-reorder`): 끌어서 바꾼 탭 순서가 저장·복원되는 것을 적음("동작"의 "끌어서 바꾼 탭 순서"). 코드는 그대로.
  회귀 테스트는 실행하지 않았다.
- 2026-11-22 앱 변경 #173(`chromite/document-tab-detach`): 별도 창의 쿼리 창을 저장하고 탭으로 복원("동작"의 "별도 창"). 이 클래스의 코드는 그대로.
  회귀 테스트는 실행하지 않았다.
- 2026-12-01 앱 변경 #200(`chromite/query-split-right`): 오른쪽 칸의 쿼리 창도 저장하고 탭으로 복원("동작"의 "오른쪽 칸"). 이 클래스의 코드는 그대로.
  회귀 테스트는 실행하지 않았다.
- 2026-12-02 앱 변경 #211(`chromite/restore-run-place`, 교차 확인 #206 "결함 1"): 창의 실행 기준(`runPlace`: `runDefaults`, `scriptPlace`, #202의 `scriptLeavesPlace`)을 저장하고 복원할 때 다시 정함
  ("동작"의 "실행 기준", 복원 파일 모양, "구조", 확인 기록). 전에는 복원한 프로시저 실행·수정·CREATE 대상·SQL 생성 ▸ DDL 창이 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle
  연결에서 글의 `USE`·`ALTER SESSION`으로 그 세션을 옮겼다. 회귀 테스트는 실행하지 않았다.
- 2026-12-26 작업 735(`chromite/task-735-history-database`): 쿼리 기록·Query Manager에서 열고 아직 돌리지 않은 창의 DB/스키마를 `runPlace.recordedPlace`로 저장·복원
  ([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "기록의 DB에서 다시 실행"). 칸이 없는 옛 파일은 없음으로 읽는다. 회귀 테스트는 실행하지 않았다.
- 2026-12-30 글을 들어온 줄바꿈 그대로 저장하고 복원함(작업 1325, `chromite/task-1325-line-ends`), 위 "줄바꿈". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 창 복원, 닫은 탭 다시 열기.
- 2027-01-02 고친 글이 시작한 파일의 해시를 저장·복원함(작업 1488, `chromite/task-1488-changed-file`), 위 "바뀐 파일". 회귀 테스트는 실행하지 않았다.
