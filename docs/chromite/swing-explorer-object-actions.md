# Swing 개체 탐색기 개체 작업 (삭제, 이름 바꾸기, 이름 복사, 여러 개 선택, SQL 생성, 유지 관리 명령, 끌어서 이름 넣기, 열 순서 바꾸기)

## 목적

SWT 전수 조사([swt-parity-audit.md](swt-parity-audit.md)) 3순위의 탐색기 줄을 옮긴다: "탐색기에서 개체 삭제·이름 바꾸기, 이름 복사,
여러 개 선택, Generate SQL의 INSERT/UPDATE/DELETE 등"(영역 C의 #10, #11, #12, #17). 모두 개체 탐색기의 오른쪽 클릭 메뉴와 키보드에 있다.

- **삭제**(Delete 키, 메뉴 "삭제"): 테이블·뷰·루틴·시퀀스·인덱스·스키마·데이터베이스 등 객체 관리자가 지울 수 있는 DB 객체. 여러 개를 한 번에.
- **이름 바꾸기**(F2, 메뉴 "이름 바꾸기"): 객체 관리자가 이름을 바꿀 수 있는 DB 객체.
- **이름 복사**(Ctrl+C, 메뉴 "이름 복사"), **정규화된 이름 복사**(Ctrl+Shift+C, 메뉴): 고른 객체마다 한 줄.
- **여러 개 선택**: 트리에서 Ctrl·Shift로 여러 노드를 고른다. 삭제, 이름 복사, SQL 생성은 선택 전체에 적용하고 나머지 명령은 꺼진다.
- **SQL 생성**(메뉴 "SQL 생성" ▸ SELECT, INSERT, UPDATE, DELETE, MERGE, SIMPLE JOIN, INNER JOIN, CALL, DDL, PostgreSQL INSERT ON CONFLICT·UPDATE FROM·DELETE USING 등):
  결과는 새 쿼리 창에 연다(실행하지 않음). SQL Server에서 객체 하나의 DDL은 DDL 보기·Script as ▸ CREATE 대상과 같이 `USE <db>` / `GO` 배치로 시작하고
  `GO`로 끝난다: 어느 DB의 창에 붙여 실행해도 객체의 DB에서 실행된다([swing-query-commands.md](swing-query-commands.md) "저장 루틴 DDL 글을 그대로 실행").
  그 글을 연 새 쿼리 창도 객체의 DB에서 돈다: 주 세션을 함께 쓰는 창은 그 `USE`로 공유 세션을 옮기지 않고 그곳으로 연 자기 세션에서 돈다(2026-12-01, 앱 변경 #199,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창"). 객체 여럿의 DDL은 `USE`가 없어 전과 같다.

## 화면

- 오른쪽 클릭 메뉴: "스크립팅" 아래에 "SQL 생성" 하위 메뉴, "연결 편집" 아래에 "이름 복사", "정규화된 이름 복사", 그다음 기존 "이름 바꾸기", "삭제".
  다른 기능 항목(디버거 등)과 위치가 겹치지 않게 한 줄씩 넣었다.
- 삭제 확인(경고 아이콘, 기본 단추 "취소"):
  - 한 개: "{연결}에서 {형식} "{정규화된 이름}"을(를) 삭제하시겠습니까?"
  - 여러 개: "{연결}에서 다음 개체 N개를 삭제하시겠습니까?"와 이름·형식 표(10줄까지 보이고 넘으면 스크롤).
  - 객체 관리자가 지원할 때만 "종속 개체도 삭제(CASCADE)", "기존 연결 닫기"(데이터베이스 삭제) 확인란.
  - Altibase 계열 테이블스페이스는 "내용도 삭제(INCLUDING CONTENTS)", "데이터 파일도 삭제(AND DATAFILES)"가 앞에 더 있다(모두 꺼짐). 파일과 CASCADE는 서버 문법상
    내용과 함께일 때만 되므로 내용을 고를 때만 켜진다(`DeleteOption.CONTENTS`·`DATA_FILES`, 기능 비트 `FEATURE_DELETE_CONTENTS`·`FEATURE_DELETE_DATA_FILES`).
  - Oracle 테이블스페이스도 같은 세 확인란이다(`DROP TABLESPACE t [INCLUDING CONTENTS [AND DATAFILES] [CASCADE CONSTRAINTS]]`, [oracle-storage.md](oracle-storage.md)).
- 이름 바꾸기: "{형식} 이름 바꾸기" 입력 창(지금 이름이 들어 있음). 연결 노드의 이름 바꾸기와 같은 모양이다.
  - PostgreSQL 사용자 테이블스페이스도 바뀐다(`ALTER TABLESPACE a RENAME TO b`). pg_default·pg_global은 꺼짐([swing-object-properties.md](swing-object-properties.md) "PostgreSQL 테이블스페이스").
  - PostgreSQL 데이터베이스(연결의 기본 DB가 아닌 것)는 실행도 "쿼리 창에서 열기" 창도 연결의 기본 DB에서 한다. 실행은 그 DB의 Chromite 세션을 먼저 닫는다
    (아래 "PostgreSQL 데이터베이스 이름 바꾸기").
- 스크립트 미리 보기(`ScriptPreviewDialog`, 기본 단추 "취소"): 머리글 "다음 스크립트를 {연결}에서 실행합니다. 지금 실행하시겠습니까?",
  DDL을 바로 커밋하는 DB면 "이 데이터베이스는 DDL 문을 바로 커밋하므로 변경을 롤백할 수 없습니다." 한 줄이 더 붙는다.
  단추: 복사, 쿼리 창에서 열기(실행하지 않고 새 쿼리 창으로), 실행, 취소.
  바꾸는 개체가 주 세션의 DB/스키마 밖이면(관리자가 그곳으로 가고 돌아오는 문장을 넣는 경우) 그 창은 주 세션을 함께 쓸 때 자기 세션에서 돈다(2026-12-01, 앱 변경 #202,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창"). SQL 생성 ▸ CALL(SQL Server)의 창도 프로시저의 DB에서 돈다(같은 절).
  데이터베이스·스키마를 지우는 창은 지우는 그 곳이 아니라 그것이 든 곳(스키마의 DB, DB면 연결의 기본값)에서 돈다. 자기 세션을 가진 PostgreSQL DB의 "실행"은 연결의
  기본 DB에서 한다(2026-12-02, 앱 변경 #216, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "지우는 DB·스키마의 미리 보기 창").
- 실행을 고르면 그 연결에 커밋하지 않은 트랜잭션이 있을 때 먼저 커밋 / 롤백 / 취소를 묻는다("트랜잭션").
- 열을 지우면 그 열을 쓰는 키·외래 키·인덱스를 확인 창에 보이고 열보다 먼저 지운다(아래 "열 삭제의 종속 개체").
- 스크립팅 ▸ DROP 대상 ▸ 새 쿼리 편집기 창 / 클립보드: 삭제의 DROP 글을 보내지 않고 연다(아래 "Script as ▸ DROP 대상").

## 구조

| 위치 | 역할 |
|---|---|
| `ExplorerObjectCommands`(새 파일) | 판단과 실행: 삭제·이름 바꾸기(명령 만들기, 스크립트, 실행), 이름 복사, 트리 전송 처리기, SQL 생성 메뉴 |
| `ObjectExplorerPanel` | 메뉴 항목·키 연결, 여러 개 선택(`DISCONTIGUOUS_TREE_SELECTION`), `getSelectedNavigatorNodes`, 오른쪽 클릭이 선택을 유지 |
| `ObjectScripts` | SQL 생성기 고르기(`getGenerators`)와 실행(`generate`) |
| `ScriptPreviewDialog.confirmChange` | 개체 변경 스크립트 확인(쿼리 창으로 열기 있음, 취소가 기본 단추, 여러 줄 머리글) |
| `ExitTransactionCheck.confirmObjectChange` | 실행 전 열린 트랜잭션 질문(끝낼 때·연결 끊을 때와 같은 찾기·질문·끝내기 코드) |
| `internal/NavigatorMessages`(+`_ko`) | 화면 문구 44개(`navigator_copy_*`, `navigator_generate_sql*`, `navigator_rename_*`, `navigator_move_*`, `navigator_delete_*`, `navigator_drop_*`, `navigator_script_*`, `navigator_change_*` 등) |

모델 쪽: `DBEObjectMaker`(삭제, `getMakerOptions`의 `FEATURE_DELETE_CASCADE`·`FEATURE_CLOSE_EXISTING_CONNECTIONS`), `DBEObjectRenamer`,
`AbstractCommandContext`, `DBExecUtils.tryExecuteRecover`, SQL 생성기 확장점 `com.seizia.chromite.sqlGenerator`
(`model.sql/plugin.xml`, `ext.postgresql/plugin.xml`, `ext.firebird/plugin.xml`)와 `SQLGeneratorConfigurationRegistry`. 모델 코드는 고치지 않았다.

## SWT에서 옮긴 것 (근거, 커밋 `263b8ddb45`)

| SWT | Swing |
|---|---|
| `NavigatorHandlerObjectDelete.tryDeleteObjects`: 서로 다른 연결의 객체를 함께 지우지 않음 | 같은 판단(`getContainer`), 경고 후 중단 |
| `NavigatorNodesDeletionConfirmations`: 확인(여러 개면 이름·형식·설명 표), 기본 답 취소, 지원하는 옵션 확인란 | 확인 창(이름·형식 표), 기본 단추 취소, 같은 옵션 두 개 |
| `NavigatorObjectsDeleter`: 객체마다 `getCommandTarget` → `SimpleCommandContext(DBUtils.getDefaultContext(object, false), true)`, `objectMaker.deleteObject`, `ObjectSaver`가 `saveChanges(monitor, deleteOptions)` | 객체마다 같은 원자적 `AbstractCommandContext`, 같은 호출. 옵션은 그 객체의 관리자가 지원할 때만 넣는다(SWT `collectObjectMakerOptionsMap`) |
| `NavigatorObjectsDeleter.appendScript`: 최종 명령의 `getPersistActions` → `SQLUtils.generateScript`(비면 `generateComments`) | 같은 방법으로 미리 보기 스크립트 |
| `NavigatorHandlerObjectRename.renameDatabaseObject`: `DBEObjectRenamer.renameObject`(옵션 `OPTION_UI_SOURCE`), 스크립트 보기 후 `ObjectSaver` | 같은 호출, 스크립트는 언제나 보임 |
| `NavigatorHandlerCopyObject`: 객체 이름(`DBUtils.getObjectShortName`), 여러 개면 줄마다 | 같음(Ctrl+C, Edit ▸ 복사도) |
| `NavigatorHandlerCopySpecial`: 정규화된 이름 | `DBUtils.getObjectFullName(…, DML)`(아래 "설계 결정") |
| `SQLGeneratorContributor.getContributionItems`: `getApplicableGenerators`, 1000 단위로 구분선, 결과를 `SQLGeneratorDialog`로 보임 | 같은 생성기 목록과 구분선, 결과는 새 쿼리 창 |

## 설계 결정과 이유

- **원자적 명령 묶음.** `AbstractCommandContext(context, atomic=true)`는 저장이 끝난 뒤에야 반영기(reflector)를 돌린다
  (`AbstractCommandContext.java` `executeCommands`의 `if (atomic)`). 그래서 미리 보기에서 취소하면 객체 이름·캐시·탐색기 노드가 그대로다.
  테이블 디자이너는 편집 중 화면에 바로 보여야 해서 비원자적 묶음을 쓴다. 저장이 끝나면 모델이 `DBUtils.fireObjectRemove`(삭제),
  `fireObjectUpdate(RENAME)`(이름 바꾸기)를 보내고, 탐색기는 모델 이벤트(`navigatorNodeChanged`)로 노드를 빼거나 다시 그린다.
- **미리 보기는 언제나.** SWT는 "View Script"를 눌러야 스크립트를 보였다. DROP은 되돌릴 수 없고, 브리프가 실행 전 스크립트 미리 보기를 요구한다.
  그래서 연결 유형의 "데이터 변경 확인"을 따로 볼 필요가 없다(늘 확인한다). 미리 보기에서 "쿼리 창에서 열기"를 고르면 실행하지 않고 쿼리 창에 넣는다.
- **제한.** 읽기 전용 연결(`isConnectionReadOnly`)이나 메타데이터 변경 제한(`PERMISSION_EDIT_METADATA`)·읽기 전용 메타데이터(`DBUtils.isReadOnly`)면
  확인 창을 띄우지 않고 알린다. 테이블 디자이너의 저장(`TableDesignSession.save`)과 같은 권한이다. 메뉴는 끄지 않는다(왜 안 되는지 알려 주려고).
- **트랜잭션.** 모델 저장 경로는 명령마다 커밋한다(`AbstractCommandContext.executeCommands`의 `txnManager.commit`, 수동 커밋이면 그 전에
  자동 커밋을 끄고 끝나면 되돌림). 쿼리 창은 연결의 같은 기본 문맥을 쓰므로(감사 3순위 "쿼리 창마다 별도 연결") 수동 커밋 쿼리 창의
  열린 트랜잭션이 DDL과 함께 조용히 커밋된다. 다른 문맥의 열린 트랜잭션은 DROP이 기다릴 잠금을 잡고 있을 수 있다. 그래서 실행 직전에 그 연결의
  모든 문맥(AI 도구 격리 문맥 포함)의 열린 트랜잭션을 찾아 커밋 / 롤백 / 취소를 묻는다(`ExitTransactionCheck`의 같은 코드, 사용자 규칙 "트랜잭션 안전").
  취소하면 아무것도 실행하지 않고 명령을 버린다.
- **DDL 바로 커밋 안내.** JDBC `DatabaseMetaData.dataDefinitionCausesTransactionCommit()`을 미리 보기 작업에서 읽는다(MySQL·MariaDB·Oracle은 true,
  PostgreSQL·SQL Server는 false). 모델의 `DBCTransactionManager.getDDLTransactionBehavior()`는 "DDL이 다른 세션에 언제 보이는가"를 답하고,
  지원 플래그가 둘 다 true인 드라이버를 `TRANSACTIONAL`로 정하므로 이 질문에 쓰지 않았다. DB 이름으로 분기하지 않는다.
- **여러 개 선택.** `getSelectedNavigatorNode()`가 둘 이상 선택에서 null을 돌려준다. 한 노드용 명령(새 쿼리, 디자인, 스크립팅 등)과 속성 창은
  기존 판단 그대로 꺼진다. 삭제·이름 복사·SQL 생성만 `getSelectedNavigatorNodes()`(트리 순서)를 쓴다. 오른쪽 클릭이 이미 고른 행 위면 선택을 바꾸지 않는다.
  F5·Enter는 첫 번째 고른 노드에 적용된다(이전과 같은 `getSelectionPath`).
- **이름 복사.** 이름은 `DBSObject.getName()`(SWT Copy와 같음, 따옴표 없음). 정규화된 이름은 SQL에 붙여 넣을 수 있게 `DBPEvaluationContext.DML`로
  만든다(방언의 따옴표, PostgreSQL `public."My Table"`, SQL Server `db.dbo.table`). 연결·폴더 노드는 이름 복사에서 트리 글자를 복사하고,
  정규화된 이름 복사는 DB 객체만 고른 때만 켜진다. Ctrl+C와 Edit ▸ 복사는 트리의 전송 처리기(`createTransferHandler`)를 지나므로 Swing 기본(노드 글자,
  열은 이름만) 대신 같은 이름이 복사된다.
- **SQL 생성 결과는 새 쿼리 창.** SWT는 결과를 보기 대화상자(복사·옵션)로 보였다. Swing에서는 기존 "스크립팅 ▸ 새 쿼리 편집기 창"과 같은 흐름이
  자연스럽고, 쿼리 창에서 복사·실행·저장이 모두 된다. 생성기 옵션(정규화된 이름, 간단한 SQL 등) 화면은 없다(생성기 기본값, "남긴 것").
- **생성기 대상 거르기.** 생성기는 객체를 자기 형식으로 바꿔 쓰므로(SELECT 생성기는 테이블), 테이블과 프로시저를 함께 고르면 SWT는 실패할 수 있었다.
  각 생성기에 그 생성기가 받는 객체만 넘긴다(`ObjectScripts.generate`).
- **DDL 항목.** "SQL 생성 ▸ DDL"은 등록된 `SQLGeneratorDDL`이고 "스크립팅 ▸ CREATE 대상"·"DDL 보기"가 쓰는 생성기와 같다. 메뉴를 따로 만들지 않았다.
- **취소와 권한 오류(2026-11-22, 앱 변경 #159).** 진행 창의 취소는 실행 중인 메타데이터 문장을 쿼리 창의 중지와 같은 길(작업 취소 → 문장 블록 취소)로
  멈춘다. 생성기는 취소된 모니터에서 멈추고 만든 데까지 돌려주므로, `ObjectScripts.runGenerator`는 취소된 생성의 결과를 버린다(전에는 취소 뒤에도
  열이 없는 `CREATE TABLE`이 탭에 열렸다). 서버가 권한 때문에 거절하면(데이터 원본의 오류 종류 `PERMISSION_DENIED`) DDL 보기·스크립팅·SQL 생성·
  선택하여 복사·수정의 오류 창 첫 줄이 "권한이 없어 개체 정의를 읽을 수 없습니다."가 되고 서버 오류가 뒤따른다. 메뉴는 흐리게 하지 않는다
  ([swing-routines.md](swing-routines.md) "DDL 권한과 취소").

## upstream 대비 변경점

- 미리 보기가 늘 나온다(upstream은 선택).
- 실행 전 열린 트랜잭션 질문(upstream 탐색기 삭제·이름 바꾸기에는 없음).
- DDL 바로 커밋 안내 문구.
- 정규화된 이름 복사가 `DML` 문맥(upstream "Copy Advanced"는 `UI`).
- SQL 생성 결과를 대화상자 대신 쿼리 창에 연다. 섞인 선택에서 생성기마다 맞는 객체만 넘긴다.
- 모델 번들은 바꾸지 않았다.

## 확인 (2026-11-07)

Swing 제품(`-Pproduct-chromite-swing`)을 복사한 작업 공간과 개인 데이터 폴더로 한 번 띄우고, 프로세스에 붙인 EDT 시험 에이전트
(공개 Swing API만 씀, OS 입력·전경 창 없음)로 확인했다. 스크린숏은 창만 그린 것이다.
시험용 스키마·데이터베이스(PostgreSQL `p3nav`, SQL Server `p3nav`, MariaDB `p3nav_m`)는 확인 뒤 지웠다.

- PostgreSQL 17(55432, 한국어):
  - 메뉴: 테이블 하나에서 "SQL 생성" ▸ SELECT, INSERT, UPDATE, DELETE, MERGE, INSERT ON CONFLICT, UPDATE FROM, DELETE USING | DDL.
    세 개 선택에서 한 노드용 명령(새 쿼리, 디자인, 스크립팅, DDL 보기 등)과 이름 바꾸기는 꺼지고 삭제·이름 복사·SQL 생성만 켜짐(SIMPLE JOIN, INNER JOIN이 더해짐).
  - 이름 복사: `Mixed Case`, `p3_items`, `p3_orders`(줄마다). 정규화된 이름 복사: `p3nav."Mixed Case"`, `p3nav.p3_items`, `p3nav.p3_orders`.
    Ctrl+Shift+C는 `chromite.copyQualifiedName`, 트리의 Ctrl+C(`copy`, 전송 처리기)는 이름을 복사.
  - 이름 바꾸기(F2): 입력 창 → 미리 보기 `ALTER TABLE p3nav.p3_rename_me RENAME TO p3_renamed;`(기본 단추 취소) → 실행. DB와 트리 모두 `p3_renamed`.
  - 두 개 삭제(`p3_items`, `p3_orders`): 확인(목록, CASCADE 확인란) → 미리 보기 `DROP TABLE …` 두 줄 → 실행. `p3_items`는 지워지고,
    `p3_orders`는 뷰 `p3_view`가 기대어 PostgreSQL 오류 2BP01로 실패해 "p3nav.p3_orders을(를) 삭제하지 못했습니다." 오류 창(트리에는 남음).
    다시 `Mixed Case`·`p3_orders`를 CASCADE로 지우면 `DROP TABLE … CASCADE;` 두 줄이 실행되고 DB에서 뷰도 사라짐.
  - SQL 생성 9개 항목이 모두 새 쿼리 창에 열림(실행하지 않음, 예: `INSERT INTO p3nav.p3_renamed (id, note) VALUES(0, '');`, DDL은 `CREATE TABLE …`).
- SQL Server 2022(51433, 한국어, 연결을 수동 커밋으로 둔 복사 작업 공간):
  - 이름 바꾸기 미리 보기: `EXEC p3nav.sys.sp_rename N'p3nav.dbo.p3_rename_me', N'p3_renamed', 'OBJECT';` → 실행, DB 확인.
  - 쿼리 창에서 `INSERT INTO p3nav.dbo.p3_renamed …`를 실행해 트랜잭션을 연 채로(상태 줄 "열린 트랜잭션") `p3_items`·`p3_orders` 삭제 → 미리 보기에서 실행 →
    "커밋하지 않은 트랜잭션" 질문(SQL Server 테스트 (Main), 커밋 / 롤백 / 취소, 기본 취소) → 롤백 → 두 테이블이 지워지고 `p3_renamed`의 행 수 0(INSERT가 롤백됨).
    CASCADE 확인란은 나오지 않음(SQL Server 관리자가 지원하지 않음).
  - 정규화된 이름 복사: `p3nav.dbo.p3_renamed`, `p3nav.dbo.p3_view`. SQL 생성: 테이블 SELECT·INSERT·UPDATE·DELETE·MERGE·DDL, 프로시저 CALL
    (`EXEC @return_value = [dbo].[p3_proc]` …). 테이블과 프로시저를 함께 고른 SELECT는 테이블만, DDL은 둘 다 만듦.
- PostgreSQL(영어, `-nl en`): 메뉴 "Generate SQL", "Copy Name", "Copy Qualified Name", 확인 "Delete these 2 objects from PostgreSQL 테스트?",
  "Also delete dependent objects (cascade)", 미리 보기 "The following script runs on PostgreSQL 테스트. Execute it now?", 입력 창 "Rename Table".
- MariaDB 11(53306, 영어): 두 테이블 삭제 미리 보기 머리글에 "This database commits each DDL statement at once; the change cannot be rolled back."이 붙음
  (PostgreSQL·SQL Server에는 없음).
- 처음 빌드에서 삭제 확인의 목록이 두 줄인데도 세로 스크롤바가 보였다: 150% 배율에서 옵션 창이 목록을 원하는 높이보다 1픽셀 작게(47/48) 배치했다.
  목록이 모두 들어가면 세로 스크롤바를 두지 않게 고쳤고 다시 확인했다.
- 로그(`chromite-debug*.log`, `.log`): 위에서 일부러 만든 두 오류(뷰가 기대는 테이블 삭제, master에서 실행한 INSERT) 말고 없음.
- 회귀 테스트는 실행하지 않았다(요청 없음). Oracle은 확인하지 않았다.

## 남긴 것

- 열려 있는 테이블 디자이너의 객체를 지울 때 디자이너를 닫거나 그 편집으로 넘기는 것(SWT `deleteNewObject`·편집기 명령 대상).
- 인라인(트리 안) 이름 바꾸기. 지금은 입력 창이다(연결 이름 바꾸기와 같음).
- Copy Special(고급 복사 대화상자), 붙여넣기로 객체·연결 복제(C-12의 나머지).
- SQL 생성기 옵션 화면(정규화된 이름 끄기, 간단한 SQL, 자동 생성 열 빼기 등).
- 폴더 노드에서의 SQL 생성(SWT는 폴더의 부모 객체로 생성했다).
- CASCADE로 함께 지워진 다른 객체(예: 테이블에 기댄 뷰)는 새로 고칠 때까지 트리에 남는다. 모델은 지운 객체만 알린다(SWT도 같음).
- 여러 개 삭제 중 하나가 실패하면 앞의 객체는 이미 지워져 있고 나머지는 실행하지 않는다(명령마다 커밋). 오류 창이 실패한 객체 이름을 알린다.
- 회귀 테스트는 실행하지 않았다(요청 없음).

## 열 삭제의 종속 개체 (2026-12-15, 앱 변경 360)

SWT `NavigatorHandlerObjectDelete.confirmDependenciesDelete`를 옮겼다. 열을 지우면 그 열을 쓰는 키·외래 키·인덱스를 같은 삭제 확인 창에
"열을 사용하므로 먼저 삭제되는 개체:" 표(이름·형식)로 보이고, 미리 보기 스크립트에서 열보다 먼저 지운다.

- 찾기: 열의 객체 관리자가 `DBEObjectWithDependencies`면(`SQLTableColumnManager`를 물려받는 PostgreSQL·SQL Server·MySQL·MariaDB·Oracle 등)
  작업 스레드에서 `getDependentObjectsList`를 읽는다(진행 창 "열을 사용하는 개체를 찾는 중", 취소하면 아무것도 하지 않음). 다른 객체의 삭제는 전과 같다.
- 키와 같은 인덱스 빼기: 키가 자기 인덱스를 함께 지우는 DB가 있어, 종속 키와 열이 같은 인덱스는 뺀다(SWT `changeDependentObjectsList`,
  `DBUtils.referrerMatches`). 그 인덱스 자체가 제약인 드라이버(SQL Server의 `SQLServerTableIndex`)는 자기와 비교하지 않는다.
- 순서: 외래 키, 그 밖의 키, 인덱스, 마지막에 열. 각 개체는 자기 객체 관리자의 `deleteObject`로 지우므로 문장은 드라이버 문법이다
  (PostgreSQL `DROP INDEX s.i`, SQL Server `DROP INDEX i ON db.s.t`, MariaDB `ALTER TABLE … DROP KEY/INDEX`, Oracle `DROP INDEX s.i`).
- 탐색기 노드가 없거나 관리자가 지울 수 없는 종속 개체는 SWT처럼 빼고, 서버가 그 때문에 거절하면 기존 오류 창이 알린다.
- SWT는 종속 개체를 두 번째 확인 창에서 물었다. Swing은 한 확인 창에 함께 보인다(확인 → 미리 보기 → 트랜잭션 질문 흐름 유지).
- PostgreSQL·MariaDB는 열을 지우면 서버가 그 열의 인덱스를 스스로 지우거나 줄인다. 여러 열 인덱스는 SWT처럼 통째로 먼저 지운다(목록에 보임).

## Script as ▸ DROP 대상 (2026-12-15, 앱 변경 360)

스크립팅 ▸ DROP 대상 ▸ 새 쿼리 편집기 창 / 클립보드(SSMS "Script … as ▸ DROP To"). 객체 하나에서, 삭제가 해당하는 종류에만 보이고
삭제할 수 없으면 꺼진다(`appliesDelete`·`canDelete`). 글은 삭제와 같은 객체 관리자 명령의 스크립트이고(옵션 없음, 종속 개체 없음) 명령은 버린다
(`discard`). 아무것도 보내지 않는다. 새 쿼리 창은 삭제 미리 보기의 "쿼리 창에서 열기"와 같은 곳에서 열린다(`openScript`).

### 확인 (2026-12-15, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·밝은/어두운 테마·150 %)

시험용 개체(`chr_360` 스키마·데이터베이스, Oracle은 `CHR_360_*` 테이블)는 확인 뒤 지웠다. DB 상태는 두 번째 연결로 카탈로그를 읽어 확인했다.

| DB | DROP 대상(테이블·뷰·열) | 열 a(유일 키 + 두 열 인덱스) | 외래 키 열 | 열 b(인덱스 하나) |
|---|---|---|---|---|
| PostgreSQL 17 | `DROP TABLE chr_360.chr_360_t;`, `DROP VIEW …`, `ALTER TABLE … DROP COLUMN note;` 창에 열림, 카탈로그 그대로 | 키, 인덱스 → 열, 실행 후 셋 다 없음 | 외래 키 → 열 | 인덱스 → 열(취소, 그대로) |
| SQL Server 2022 | `DROP TABLE chr_360.dbo.chr_360_t;`, `ALTER TABLE … DROP COLUMN note;` | 유일 키, 인덱스 → 열, 실행 후 없음 | 외래 키 → 열 | 인덱스 → 열(취소) |
| MariaDB 11.8 | `DROP TABLE chr_360.chr_360_t;`, `ALTER TABLE … DROP COLUMN note;` | `DROP KEY`, `DROP INDEX` → 열 | `DROP FOREIGN KEY` → 열 | 인덱스 → 열(취소) |
| Oracle 23(1521) | `DROP TABLE SYSTEM.CHR_360_T;`, `ALTER TABLE … DROP COLUMN NOTE;` | 제약, 인덱스 → 열 | 외래 키 → 열 | 인덱스 → 열(취소) |

- 미리 보기에서 취소하면 아무것도 바뀌지 않음(PostgreSQL 카탈로그). 종속 개체가 없는 열은 전과 같은 확인 창.
- 수동 커밋 MariaDB 연결에서 INSERT로 트랜잭션을 연 채 열을 지우면 미리 보기의 실행 뒤 "커밋하지 않은 트랜잭션" 질문(커밋 / 롤백 / 취소)이 나오고, 취소하면 열·인덱스·행 모두 그대로.
- 이웃 기능: CREATE 대상 ▸ 새 쿼리 편집기 창, 테이블 삭제(확인 → 미리 보기 → 실행)는 전과 같음(SQL Server).
- 처음 빌드는 SQL Server에서 인덱스를 종속 개체로 보이지 않아 열 삭제가 5074로 실패했다(인덱스가 제약이기도 해 자기와 같다고 빠짐). 위 "키와 같은 인덱스 빼기"로 고쳤고 다시 확인했다.
- 클립보드 항목은 시스템 클립보드를 쓰므로 실행하지 않았다(새 쿼리 편집기 창과 같은 글을 `copyTextToClipboard`로 넘긴다).
- 회귀 테스트는 실행하지 않았다.

## SQL Server 키를 지운 뒤 남던 인덱스 (2026-12-15, 앱 변경 374)

### 문제

SQL Server의 기본 키·고유 키는 같은 이름의 인덱스로 서버에 있고, 탐색기는 그 이름을 Unique Keys와 Indexes 두 폴더에 보인다.
탐색기에서 키를 지우면(삭제 → 미리 보기 → 실행) Unique Keys에서는 빠졌지만, 같은 이름의 인덱스는 테이블을 새로 고칠 때까지 Indexes에 남았다.
고유 키였다면 스크립팅 ▸ CREATE 대상·DDL 보기가 서버에 없는 그 인덱스를 `CREATE UNIQUE … INDEX`로 냈다(기본 키의 인덱스는 DDL에서 빠지므로 트리에만 남음).
열 삭제의 종속 개체(앱 변경 360)로 키가 함께 지워질 때도 같았다. 클러스터드·넌클러스터드 모두 같다.

### 근본 원인

모델은 키(`SQLServerTableUniqueKey`, 스키마의 고유 제약 조건 캐시)와 그 인덱스(`SQLServerTableIndex`, 스키마의 인덱스 캐시)를 따로 둔다.
키의 삭제 명령(`SQLObjectEditor.ObjectDeleteCommand`)과 반영기(`DeleteObjectReflector`)는 키 관리자의 캐시(`SQLServerUniqueKeyManager.getObjectsCache`)에서
키만 빼고 키의 제거 이벤트만 보냈다. 서버에서 `ALTER TABLE … DROP CONSTRAINT`가 인덱스도 지운다는 것을 인덱스 캐시에 알리는 곳이 없었다.

### 고친 것

`SQLServerUniqueKeyManager`가 자기 삭제 명령(`UniqueKeyDeleteCommand`)을 쓴다. 저장된 키의 삭제가 실행된 뒤(`updateModel`은 실행된 명령에만 불림)
키의 인덱스(`getIndex`)를 인덱스 캐시에서 빼고 그 인덱스의 제거 이벤트를 보낸다. 이벤트가 탐색기의 Indexes 노드를, 캐시가 테이블 DDL을 맞춘다.
테이블을 통째로 다시 읽지 않고 명령이 바꾼 것만 반영한다(다른 관리자와 같음). MySQL 관리자가 이미 쓰는 "자기 삭제 명령" 꼴이다.
삭제 흐름·미리 보기·트랜잭션 질문·종속 개체 목록은 그대로다. 미리 보기 취소와 스크립팅 ▸ DROP 대상은 명령을 버리므로 모델이 바뀌지 않는다.

### 같은 원인을 본 다른 길

- 테이블 디자이너에서 키 삭제·새 고유 키(탐색기의 "새 고유 키…"도 디자이너를 엶): 저장 뒤 디자이너가 테이블 노드를 다시 읽어(`TableDesignSession.readFromDatabase`)
  고치기 전에도 맞았다. 새 키의 인덱스도 바로 보인다.
- 인덱스 노드에서 키의 인덱스 삭제: 서버가 3723("explicit DROP INDEX is not allowed … UNIQUE KEY constraint enforcement")으로 거절하고 오류 창이 알린다.
  모델은 바뀌지 않는다(실행되지 않은 명령). 아래 "남은 것" 참고.
- 키 이름 바꾸기: SQL Server 키·인덱스 관리자에 이름 바꾸기가 없어 메뉴에 없다.

### 남은 것

- MariaDB·MySQL·PostgreSQL에서 같은 꼴로 남던 인덱스는 앱 변경 382에서 고쳤다(아래 "MariaDB·MySQL·PostgreSQL 키를 지운 뒤 남던 인덱스").
- SQL Server 키의 인덱스 노드에서 삭제를 누르면 서버가 거절하는 `DROP INDEX`를 미리 보기에 보인다. SSMS처럼 `DROP CONSTRAINT`로 바꿀지, 삭제를 끌지는 정하지 않았다.

### 확인 (2026-12-15, 전 = `origin/command` 70112b32f7 빌드, 후 = 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·한국어·150 %)

시험 DB `chr_374`(SQL Server 2022), 두 번째 연결로 `sys.indexes`를 읽었다.

| 경우 | 전: Indexes 폴더 / CREATE 대상 | 후 |
|---|---|---|
| 넌클러스터드 고유 키 삭제 | 인덱스 남음 / `CREATE UNIQUE NONCLUSTERED INDEX chr_374_t1_uq2 …` 나옴 | 인덱스 빠짐 / 키·인덱스 없음 |
| 클러스터드 고유 키·넌클러스터드 기본 키 삭제 | 둘 다 남음 / `CREATE UNIQUE CLUSTERED INDEX chr_374_t1_uq …` 나옴 | 빠짐 / 일반 인덱스만 |
| 클러스터드 기본 키 삭제(힙이 됨) | 남음 | 빠짐 |
| 열 삭제의 종속 고유 키 | 남음 | 빠짐(확인 창 목록·스크립트는 같음) |
| 미리 보기 취소, 스크립팅 ▸ DROP 대상 | — | 키·인덱스 그대로(서버도 그대로) |
| 키의 인덱스 노드 삭제 | 3723 오류, 그대로 | 같음 |
| 디자이너 키 삭제·새 고유 키 | 맞음 | 같음 |
| 새로 고침 뒤 | 서버와 같음 | 같음 |

- 회귀 테스트는 실행하지 않았다.

## MariaDB·MySQL·PostgreSQL 키를 지운 뒤 남던 인덱스 (2026-12-15, 앱 변경 382)

### 문제

위 SQL Server와 같은 꼴이다. 탐색기에서 키(기본 키·고유 키, PostgreSQL은 배제 제약도)를 지우면 Constraints에서는 빠졌지만 같은 이름의 인덱스는
테이블을 새로 고칠 때까지 Indexes에 남았다. 열 삭제의 종속 개체(앱 변경 360)로 키가 함께 지워질 때도 같았다.
MariaDB·MySQL에서는 반대쪽도 같았다: Indexes에서 키의 인덱스(`PRIMARY` 포함)를 지우면 서버는 키도 지우는데 키는 Constraints에 남았다.

- DDL 글: MariaDB·MySQL은 `SHOW CREATE TABLE`이라 맞았다. PostgreSQL은 기본 키·고유 키의 인덱스는 DDL에서 빠지지만 배제 제약의 인덱스는 빠지지 않아,
  배제 제약을 지운 뒤 스크립팅 ▸ CREATE 대상이 서버에 없는 `CREATE INDEX p1_ex ON … (r range_ops)`를 냈다(이 변경으로 없어짐. 제약이 있을 때의 글은 아래 "남은 것").

### 서버가 하는 것 (두 번째 연결로 확인: MariaDB 11.8, MySQL 8.4 명령줄, PostgreSQL 17)

| | MariaDB·MySQL(InnoDB·MyISAM 같음) | PostgreSQL |
|---|---|---|
| 키와 인덱스 | 한 개체. 키 이름 = 인덱스 이름(기본 키는 `PRIMARY`) | 기본 키·고유·배제 제약은 자기 인덱스를 가짐(`pg_constraint.conindid`, 이름도 같음) |
| 키 삭제(`DROP KEY`·`DROP PRIMARY KEY`·`DROP CONSTRAINT`) | 인덱스도 없어짐 | 인덱스도 없어짐 |
| 키의 인덱스 삭제 | `DROP INDEX`로 키도 없어짐(`PRIMARY`도) | 거절(2BP01 "constraint … requires it") |
| 외래 키 삭제 | 인덱스는 남음 | 참조한 키의 인덱스(`conindid`)는 그대로 |
| 외래 키 만들기 | 쓸 인덱스가 없으면 외래 키 이름으로 인덱스를 만듦(InnoDB) | 인덱스를 만들지 않음 |
| 외래 키가 쓰는 인덱스 삭제 | 1553으로 거절 | — |

### 근본 원인

모델은 키(MariaDB·MySQL: 카탈로그의 고유 키 캐시, PostgreSQL: 스키마의 제약 조건 캐시)와 인덱스(인덱스 캐시)를 따로 둔다. 삭제 명령은 자기 캐시에서
자기만 빼고 자기 제거 이벤트만 보냈다. 서버에서 함께 없어진 짝을 다른 캐시에 알리는 곳이 없었다.

### 고친 것

각 드라이버의 관리자가 자기 삭제 명령을 쓴다. 저장된 개체의 삭제가 실행된 뒤(`updateModel`은 실행된 명령에만 불림) 짝을 다른 캐시에서 빼고 짝의 제거 이벤트를
보낸다. 이벤트가 탐색기의 노드를, 캐시가 DDL·목록을 맞춘다. SQL Server(앱 변경 374)와 같은 꼴이고, 테이블을 통째로 다시 읽지 않는다.

- MariaDB·MySQL 키(`MySQLConstraintManager.ConstraintDeleteCommand`): 기본 키·고유 키면 같은 테이블의 같은 이름 인덱스를 인덱스 캐시에서 뺀다(CHECK는 인덱스가 없음).
  기본 키 바꾸기(DROP·ADD 한 문장)나 AUTO_INCREMENT 열과 함께 지우는 경우처럼 문장을 내지 않는 키 명령도 서버에서 키가 없어지므로 같다.
- MariaDB·MySQL 인덱스(`MySQLIndexManager.IndexDeleteCommand`): 같은 테이블의 같은 이름 키를 고유 키 캐시에서 뺀다. 고유 키 캐시에는 기본 키·고유 키만 있으므로
  외래 키(이름이 같은 인덱스를 가질 수 있음)는 건드리지 않는다. 이름은 서버처럼 대소문자를 가리지 않는다.
- PostgreSQL 제약(`PostgreConstraintManager.ConstraintDeleteCommand`): 기본 키·고유·배제 제약이면 그 테이블의 인덱스 중 OID가 제약의 `conindid`
  (`PostgreTableConstraintBase.getIndexId`)인 것을 뺀다. 이름이 아니라 OID로 찾고 외래 키를 빼는 것은 외래 키의 `conindid`가 참조한 키의 인덱스라서다(자기 참조 외래 키면 같은 테이블에 있다).

삭제 흐름(확인 → 미리 보기 → 트랜잭션 질문)과 종속 개체 목록은 그대로다. 미리 보기 취소와 스크립팅 ▸ DROP 대상은 명령을 버리므로 모델이 바뀌지 않는다.

### 같은 원인을 본 다른 길

- 테이블 디자이너에서 키·외래 키 만들기·키 지우기(탐색기의 "새 제약 조건…"·"새 외래 키…"도 디자이너를 엶): 저장 뒤 디자이너가 테이블 노드를 다시 읽어
  고치기 전에도 맞았다. MariaDB에서 디자이너로 만든 외래 키의 인덱스(InnoDB가 만듦)도 바로 Indexes에 보인다.
- PostgreSQL 키의 인덱스 삭제: 고유·기본 키·배제 제약의 인덱스는 모델이 미리 거절한다("constraint-based index", 배제 제약은 결함 479부터; 전에는 서버가 2BP01로 거절). 모델은 그대로다.
- 외래 키 삭제: 두 DB 모두 서버에 인덱스가 남으므로 모델도 그대로가 맞다.

### 남은 것

- 이름 바꾸기도 서버에서는 짝이 함께 바뀐다(PostgreSQL `ALTER TABLE … RENAME CONSTRAINT`·`ALTER INDEX … RENAME`, MariaDB·MySQL `RENAME INDEX`는 키도 바꿈).
  모델은 바꾼 쪽만 바꾸므로 짝은 새로 고칠 때까지 옛 이름이다. 이 변경은 삭제만 고쳤다.
- PostgreSQL 분할 테이블의 키를 지우면 서버는 파티션의 키·인덱스도 지우지만 모델은 부모 테이블의 것만 뺀다(CASCADE로 함께 지워진 개체와 같음).
- ~~PostgreSQL 테이블 DDL이 배제 제약의 인덱스를 `CREATE INDEX`로 한 번 더 냄~~ 2026-12-19 결함 479가 고침: 키의 인덱스 표시(`PostgreIndex.isPrimaryKeyIndex`)가
  배제 제약의 인덱스도 본다([postgresql-table-ddl-constraints.md](postgresql-table-ddl-constraints.md)).
- MySQL 8.4는 이 빌드에 드라이버가 들어 있지 않아(내려받기 없이 연결 불가) 앱에서 확인하지 않았다. 서버 동작은 명령줄로 MariaDB와 같음을 확인했고 코드는 같은 관리자다.

### 확인 (2026-12-15, 전 = `origin/command` 9461e8ffa7 빌드, 후 = 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·한국어·150 %)

시험 DB `chr_382_m`(MariaDB 11.8), 스키마 `chr_382_p`(PostgreSQL 17). 두 번째 연결로 `information_schema.STATISTICS`·`KEY_COLUMN_USAGE`, `pg_indexes`를 읽었다.

| 경우 | 전: Indexes(또는 Constraints) | 후 |
|---|---|---|
| MariaDB 고유 키·기본 키 삭제(InnoDB, MyISAM) | `m1_uq`·`PRIMARY` 인덱스 남음 | 빠짐 |
| MariaDB 열 삭제의 종속 고유 키 | `m2_uq` 남음 | 빠짐(확인 창 목록·스크립트는 같음) |
| MariaDB Indexes에서 `m3_uq`·`PRIMARY` 인덱스 삭제 | Constraints에 두 키 남음 | 빠짐 |
| MariaDB 외래 키 삭제 | 인덱스 `m1_fk` 남음(서버도 남음) | 같음 |
| PostgreSQL 고유·배제·기본 키 삭제 | `p1_uq`·`p1_ex`·`p1_pk` 남음, CREATE 대상에 `CREATE INDEX p1_ex …` | 빠짐, CREATE 대상에 없음 |
| PostgreSQL 열 삭제의 종속 고유 키 | `p2_uq` 남음 | 빠짐 |
| PostgreSQL 외래 키·자기 참조 외래 키 삭제 | `p_pk`·`p4_pk` 그대로(서버도 그대로) | 같음 |
| PostgreSQL 키의 인덱스 삭제 | 모델 거절(고유), 2BP01(배제), 그대로 | 같음 |
| 미리 보기 취소, 스크립팅 ▸ DROP 대상 | 키·인덱스 그대로(서버도 그대로) | 같음 |
| 디자이너 키·외래 키 만들기, 키 삭제 | 맞음 | 같음 |
| 새로 고침 뒤 | 서버와 같음 | 같음 |

- 한국어 UI에서 MariaDB 고유 키·PostgreSQL 기본 키 삭제도 같다(확인 창·미리 보기 글은 전과 같음).
## 스키마의 가상 폴더에 남던 지운 개체 (2026-12-15, 앱 변경 386)

### 문제

스키마 아래의 Indexes·Triggers 폴더(스키마의 모든 테이블의 인덱스·트리거 목록)는 지운 개체를 새로 고칠 때까지 보이고 개수도 그대로였다.
테이블의 폴더에서 지우든(인덱스, 키와 함께 지워지는 인덱스, 종속 인덱스가 있는 열, 트리거) 스키마 폴더에서 지우든 같았고,
테이블을 지우면 그 테이블의 인덱스·트리거가 스키마 폴더에 남았다. 스키마 폴더에서 지우면 테이블의 폴더는 맞았지만 지운 노드 자신이 남았다.
SQL Server만이 아니다. 같은 꼴의 가상 폴더가 있는 PostgreSQL(Indexes), MariaDB/MySQL(Indexes, Triggers), Oracle·DB2·TiDB(Indexes)도 같다.
지우기 전에 펼친 적 없는 스키마 폴더는 처음 펼칠 때 캐시에서 읽으므로 맞았다.

기본 빌드에서 남은 노드(지운 테이블의 인덱스)를 열면 Object Details가 서버에 없는 인덱스의 속성을 오류 없이 보였다.

### 근본 원인

모델은 한 개체를 보이는 노드를 여럿 둔다(`DBNModel`의 노드 맵: 테이블의 Indexes 폴더와 스키마의 가상 Indexes 폴더가 같은 인덱스를 보임).
개체 제거 이벤트(`DBNProjectDatabases.handleDataSourceEvent`의 `OBJECT_REMOVE`)는 `getNodeByObject`가 고른 노드 하나(가상이 아닌 것)만
부모에서 뺐다. 다른 노드는 남았고, 지운 테이블의 인덱스·트리거처럼 이벤트가 따로 오지 않는 개체의 노드도 남았다. DBeaver에서 온 모델 코드다.

### 고친 것

- 제거 이벤트가 `DBNModel.removeObjectNodes`를 부른다. 그 개체를 보이는 노드 전부와, 부모를 따라 올라가면 그 개체가 나오는 개체(지운 테이블의
  인덱스·트리거·외래 키)의 노드를 모은다. 이름이 아니라 개체의 부모 사슬로 찾는다. 다른 지운 노드 아래에 있는 노드는 그 노드와 함께 가므로 건너뛰고,
  나머지는 부모에서 그 노드 자체를 뺀다(`DBNDatabaseNode.removeChildNode`, 노드마다 제거 이벤트). 탐색기의 `databaseNodeRemoved`(#576)가
  폴더마다 개수와 "더 읽기" 행을 맞춘다. 이미 빠진 노드는 그대로 둔다.
- 있는 노드만 다룬다. 아무것도 읽지 않고, 펼친 적 없는 폴더는 그대로 읽지 않은 채다. 노드 맵은 잠근 채 읽기만 하고, 빼는 일(맵을 다시 잠그고
  이벤트를 냄)은 잠금 밖에서 한다. 새로 고침·접기로 노드를 버리는 길은 바꾸지 않았다(제거 이벤트에만 걸림).
- 추가 이벤트도 맞춤: 삭제 미리 보기에서 취소하면 반영기가 되돌리며 추가 이벤트를 낸다. 전에는 노드 하나만 빠졌다 돌아왔지만 이제 모든 노드가 빠지므로,
  추가 쪽도 `DBNModel.addObjectToListingFolders`가 개체의 조상 개체의 읽은 폴더 중 항목 형식이 맞고 캐시만 읽어(`isCachedChildObject`) 그 개체를
  담는 폴더에 넣는다. 그래서 취소한 삭제의 개체가 스키마 폴더에도 돌아온다.
- 탐색기(Swing) 코드는 바꾸지 않았다.

### 남은 것

- SQL Server 키·인덱스·제약 조건·트리거에는 이름 바꾸기가 없다(객체 관리자가 `DBEObjectRenamer`가 아님). 그 노드에서 F2는 아무것도 하지 않고
  알리지도 않는다(`ObjectExplorerPanel`의 F2 키 바인딩이 꺼진 동작도 부름). 이 변경에서 다루지 않았다.
- 테이블 디자이너가 저장한 새 키의 인덱스는 테이블의 폴더에만 보이고 스키마 폴더에는 새로 고칠 때까지 없다(디자이너는 추가 이벤트가 아니라 테이블 노드를
  다시 읽음, 고치기 전과 같음).
- PostgreSQL 테이블의 Dependencies 폴더는 지운 인덱스를 가리키는 의존 행을 새로 고칠 때까지 보인다(의존 행은 인덱스에 딸린 개체가 아님).

### 확인 (2026-12-15, 전 = `origin/command` d4a6d32924 빌드, 후 = 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·한국어·150 %)

시험 DB `chr_386`(SQL Server 2022), PostgreSQL 스키마 `chr_386`, MariaDB DB `chr_386`. 서버는 두 번째 연결로 읽었다. 스키마 폴더는 지우기 전에 펼쳐 두었다(A 제외).

| 경우 | 전: 스키마 폴더 | 후 |
|---|---|---|
| A 펼친 적 없는 스키마 폴더, 테이블 폴더에서 인덱스·고유 키 삭제 | 처음 펼칠 때 맞음 | 같음 |
| B1 테이블 폴더에서 인덱스 삭제 | 남음(13) | 빠짐(12), 서버와 같음 |
| B2 고유 키 삭제(인덱스가 함께 감) | 남음 | 빠짐 |
| B3 기본 키 삭제 | 남음 | 빠짐 |
| B4 종속 인덱스가 있는 열 삭제 | 남음 | 빠짐 |
| B5 인덱스 있는 테이블 삭제 | 그 테이블의 인덱스 둘 남음 | 빠짐(13 → 7) |
| B6 스키마 폴더에서 인덱스 삭제 | 테이블 폴더 맞음, 지운 노드 남음 | 둘 다 빠짐 |
| B7 테이블 폴더에서 트리거 삭제 | 남음 | 빠짐 |
| B8 스키마 Triggers 폴더에서 트리거 삭제 | 지운 노드 남음 | 빠짐, 테이블 폴더도 빔 |
| 삭제 미리 보기에서 취소 | 두 폴더에 그대로 | 같음(빠졌다 돌아옴) |
| 테이블 디자이너 새 고유 키 저장·삭제 저장 | 테이블 폴더 맞음, 스키마 폴더에 안 보임 | 같음 |
| 쪽 나눔(100개씩, 108개 중 100 + "더 읽기")에서 쪽 밖 인덱스 삭제 | 108 그대로 | 107, "더 읽기" 그대로 |
| 빠른 필터 `ixa` | 1/12 | 1/5(지운 것 빠진 수) |
| 뷰·프로시저·테이블 삭제(노드 하나) | 빠짐 | 같음 |
| 스키마 Indexes 폴더의 Object Details | 지운 인덱스 포함(216행) | 서버와 같음(214행) |
| 스키마 새로 고침 | 서버와 같음 | 같음 |
| PostgreSQL: 테이블 폴더·스키마 폴더에서 인덱스, 종속 인덱스가 있는 열, 테이블 삭제 | 모두 남음(6) | 모두 빠짐(6 → 1), 서버와 같음 |
| MariaDB: 인덱스(두 방향), 트리거, 테이블 삭제 | 모두 남음 | 모두 빠짐, 서버와 같음 |

- 회귀 테스트는 실행하지 않았다.

## 실행 중 취소 (2026-12-27, 작업 837)

삭제·이름 바꾸기·이동·새 개체·속성은 모두 `runChange`가 개체마다 저장한다. 진행 창의 취소를 누르면 다음 문장 앞에서 멈춘다. 전에는 첫 열만 지우고도 다 지운 것처럼 끝났다.

- 적용한 문장이 없으면 전처럼 알림 없이 끝나고, 모든 개체가 그대로다.
- 적용한 문장이 있으면 "변경 중 일부를 적용한 뒤 취소했습니다."와 적용한 문장·적용하지 않은 문장을 보인다(`ScriptPreviewDialog.showCanceled`).
- 글은 미리 보기의 문장(`PreparedChange.statements`)으로 만든다. 저장에 쓴 문장에는 새 개체의 암호가 들어 있기 때문이다.
- 두 목록에는 세션을 옮기고 되돌리는 문장(`USE …`)도 미리 보기처럼 넣는다. 적용하지 않은 문장을 복사해 다시 실행할 때 `USE`가 없으면 다른 DB의 같은 이름 개체를 바꿀 수 있다.
- 실행 중인 문장을 취소해 드라이버가 낸 오류도 취소다(작업 844, [swing-table-designer.md](swing-table-designer.md) "저장을 취소할 때").
- 취소된 문장이 적용되었는지 알 수 없으면(SQL Server의 `DROP DATABASE` 등) 그렇게 알리고, 적용한 문장이 없어도 알린다(작업 894, [transactions.md](transactions.md) "드라이버가 만든 취소").
- 마지막 문장 뒤에 온 취소는 성공으로 끝난다.
- 한 개체의 문장 가운데에서 취소했을 때 무엇이 남는지는 [swing-table-designer.md](swing-table-designer.md) "저장을 취소할 때"와 같다.

## 실행 중 실패 (2026-12-27, 작업 844)

여러 개체를 지우거나 유지 관리 명령을 실행하다 하나가 실패하면 앞의 것은 이미 적용되어 있다. 전에는 실패한 개체와 오류만 보여, 앞의 것이 지워졌는지 알 수 없었다.

- 오류 창의 첫 문장(실패한 개체) 뒤에 "적용함"과 "적용하지 못함"의 문장을 보인다(`SwingPlatformUI.showPartialError`, `script_error_partial`). 적용한 문장이 없으면 전과 같다.
- 연결이 끊겼거나 드라이버가 시간 초과로 멈췄으면(SQL Server, 롤백한 저장은 빼고) 둘째 목록의 제목이 "적용하지 못했거나 적용되었는지 알 수 없음"이다(`script_error_partial_lost`).
- 커밋의 답이 오지 않았으면 "삭제하지 못했습니다" 같은 첫 문장은 빠지지만 두 목록은 남는다([transactions.md](transactions.md) "답이 오지 않은 커밋").
- 유지 관리 명령은 남은 문장의 수를 `ObjectMaintenanceActions.ExecutionException.getAppliedCount`로 받는다. 수동 커밋이고 DDL이 되돌려지는 DB는 롤백하므로 0이고, 앞에 끝난 데이터베이스의 문장은
  센다(PostgreSQL에서 여러 데이터베이스의 개체를 골랐을 때).

## 유지 관리 명령 (2026-11-08)

SWT 감사 3순위 "TRUNCATE·트리거 켜기/끄기·구체화된 뷰 새로 고침"(D-db-specific P23·S14·M17·O21, C #44). SWT는 작업(task) 도구와 도구 마법사로
실행했다(`pgToolTableTruncate`, `oracleToolTriggerEnable` 등, `SQLToolTaskWizard`). Swing은 Object Explorer 오른쪽 클릭 메뉴의 "유지 관리" 아래에 둔다.

| 메뉴 | 보이는 노드 | 문 (모델 도구 처리기 `generateObjectQueries`) |
|---|---|---|
| 테이블 잘라내기 | PostgreSQL 테이블(외부 테이블 제외), MySQL/MariaDB·Oracle·Altibase·SQL Server 테이블 | PG `TRUNCATE TABLE t CONTINUE IDENTITY RESTRICT`(`PostgreToolTableTruncate`), MySQL `TRUNCATE TABLE t`(`MySQLToolTableTruncate`), Oracle `TRUNCATE TABLE t`(`OracleToolTableTruncate`), Altibase `TRUNCATE TABLE t`(`AltibaseToolTableTruncate`), SQL Server `TRUNCATE TABLE db.schema.t`(모델 도구 없음, 직접) |
| 트리거 사용 / 트리거 사용 안 함 | PostgreSQL 테이블·이벤트 트리거, SQL Server 테이블 트리거, Oracle 테이블 트리거 | `ALTER TABLE t ENABLE/DISABLE TRIGGER tr`(PG, SQL Server), `ALTER TRIGGER s.tr ENABLE/DISABLE`(Oracle) |
| 구체화된 뷰 새로 고침 | PostgreSQL·Oracle·Altibase 구체화된 뷰 | `REFRESH MATERIALIZED VIEW v WITH DATA`(PG), `CALL DBMS_MVIEW.REFRESH('s.v','')`(Oracle, 뷰의 새로 고침 방식), `EXEC SYSTEM_.REFRESH_MATERIALIZED_VIEW('S', 'V')`(Altibase) |
| 온라인으로 전환 / 오프라인으로 전환 | Altibase 계열 메모리·디스크 데이터 사용자 테이블스페이스 | `ALTER TABLESPACE t ONLINE / OFFLINE`(지금 상태의 항목은 꺼짐, [altibase.md](altibase.md) "테이블스페이스 관리") |
| 자동 확장 설정… / 데이터 파일 설정… | Altibase 계열 메모리·휘발성 테이블스페이스 / 디스크 데이터·임시 파일(한 개 선택) | 설정 대화상자(지금 값) 뒤 `ALTER TABLESPACE … ALTER AUTOEXTEND …` / `… ALTER DATAFILE 'f' SIZE …`·`AUTOEXTEND …`. 바뀐 것이 없으면 "문장 없음" 알림 |
| 온라인으로 전환 / 오프라인으로 전환, 읽기 전용으로 전환 / 읽기 쓰기로 전환, 데이터 파일 설정… | Oracle 영구·언두 테이블스페이스(읽기 전용은 영구만), 데이터·임시 파일(한 개 선택). SYSTEM·SYSAUX·기본·활성 언두 제외 | `ALTER TABLESPACE t ONLINE / OFFLINE / READ ONLY / READ WRITE`(지금 상태의 항목은 꺼짐), `ALTER DATABASE DATAFILE / TEMPFILE 'f' RESIZE …`·`AUTOEXTEND …`([oracle-storage.md](oracle-storage.md)) |
| 기본 파일 그룹으로 설정 / 읽기 전용으로 전환 / 읽기 쓰기로 전환 | SQL Server 행 데이터 파일 그룹(읽기 전용은 PRIMARY 제외) | `ALTER DATABASE d MODIFY FILEGROUP fg DEFAULT / READ_ONLY / READ_WRITE`(지금 상태의 항목과 파일이 없는 파일 그룹의 항목은 꺼짐, [mssql-storage.md](mssql-storage.md)) |
| 파일 설정… | SQL Server 데이터·로그 파일(읽기 전용 제외, 한 개 선택) | 설정 대화상자(지금 값) 뒤 `ALTER DATABASE d MODIFY FILE (NAME = N'f', SIZE …, FILEGROWTH …, MAXSIZE …)`(바뀐 것만). 바뀐 것이 없으면 "문장 없음" 알림 |
| 컴파일 | Oracle 저장 코드·뷰·구체화된 뷰·트리거·사용자 형식, Altibase 뷰·프로시저·함수·패키지 | Oracle `getCompileActions`(`ALTER … COMPILE`, 패키지는 `COMPILE BODY`도), Altibase 도구의 `ALTER … COMPILE`. 결과와 오류 목록은 [swing-routines.md](swing-routines.md) "컴파일" |

위 표의 문은 옵션을 고르지 않았을 때의 문이다(아래 "옵션").

- **흐름**: (TRUNCATE만) 경고 확인 → 스크립트 미리 보기(삭제와 같은 머리글, 옵션, 취소가 기본 단추, 쿼리 창으로 열기) → 열린 트랜잭션 질문 → 실행.
- **TRUNCATE 확인**: #120의 규칙(쿼리 창의 TRUNCATE는 늘 확인)을 따른다. "{연결}에서 테이블 {이름}의 모든 행을 삭제하시겠습니까?"(여러 개면 목록),
  "삭제한 행은 되살릴 수 없습니다", DDL을 바로 커밋하는 DB(JDBC `dataDefinitionCausesTransactionCommit`: MySQL·MariaDB·Oracle)는
  "{DB}에서는 TRUNCATE가 암시적으로 커밋되므로 롤백할 수 없습니다"를 더한다. 단추는 잘라내기 / 취소(기본).
- **메뉴**: 선택한 노드가 모두 그 명령을 지원하고 한 연결에 있을 때만 보인다(여러 개 선택 가능). 트리거는 모델이 읽은 상태가 이미 그 상태면 그 항목을 끈다
  (PG `tgenabled = 'D'`, SQL Server `is_disabled`, Oracle `STATUS`). 실행 뒤 트리거 폴더를 다시 읽어 상태가 맞게 보인다.
- **실행 위치**: 보안 편집기처럼 대상 인스턴스의 격리된 실행 문맥에서 실행한다. 사용자 쿼리 창의 세션·트랜잭션을 건드리지 않는다. 연결이 수동 커밋이면 끝에서 커밋하고
  실패하거나 취소하면 되돌린다([swing-security.md](swing-security.md) "실행 중 취소", 실행 전 열린 트랜잭션은 질문으로 끝냈다). 모델 도구의 `executeTask`(작업 로그, 기본 실행 문맥, 자동 커밋 강제)는 쓰지 않는다.
- **도구 설정**: 옵션을 고르지 않으면 처리기 기본값. 다만 PostgreSQL 구체화된 뷰 새로 고침의 처리기 기본값은 `WITH NO DATA`(뷰를 비움)라
  `WITH NO DATA` 옵션을 고를 때만 쓰고, 그 밖에는 `WITH DATA`로 둔다.
- **옵션**(결정 D54: 확인·미리 보기 흐름 안에 둔다): 미리 보기 창의 머리글과 스크립트 사이에 둔다. 하나를 바꾸면 그 옵션으로 스크립트를 다시 만들어 보여 주고,
  실행과 "쿼리 창에서 열기"는 보이는 스크립트를 그대로 쓴다. 새 SQL을 쓰지 않고 SWT 도구가 쓰던 처리기 설정(`…Settings`)에 옵션을 넘긴다.

  | 명령 | DB | 옵션 | 바뀌는 문 |
  |---|---|---|---|
  | 테이블 잘라내기 | PostgreSQL | ONLY, RESTART IDENTITY, CASCADE(서버 종류가 지원하는 것만, `getTruncateToolModes`) | `TRUNCATE TABLE ONLY t`, `RESTART IDENTITY`(아니면 `CONTINUE IDENTITY`), `CASCADE`(아니면 `RESTRICT`) |
  | 테이블 잘라내기 | Oracle | REUSE STORAGE | `TRUNCATE TABLE t REUSE STORAGE` |
  | 테이블 잘라내기 | MySQL·MariaDB | 외래 키 검사 끄기 | `SET FOREIGN_KEY_CHECKS = 0` / `TRUNCATE TABLE t` / `SET FOREIGN_KEY_CHECKS = 1` |
  | 구체화된 뷰 새로 고침 | PostgreSQL | WITH NO DATA | `REFRESH MATERIALIZED VIEW v WITH NO DATA` |
  | 구체화된 뷰 새로 고침 | Oracle | 새로 고침 방식: 기본값 / FAST / FORCE / COMPLETE / ALWAYS / PCT | `DBMS_MVIEW.REFRESH('s.v','f'·'?'·'c'·'a'·'p')`(기본값은 `''`, 뷰에 정한 방식) |

  - 창을 열 때 모두 꺼짐·기본값이다. 기억하지 않는다. CASCADE를 미리 고르지 않는다. 고르지 않으면 문은 옵션이 생기기 전과 같다(처리기 설정의 기본값이 모두 꺼짐).
  - 여러 개를 골랐으면 옵션은 모두에 쓰인다. 고른 개체 모두에 있는 옵션만 보인다.
  - Oracle 새로 고침 방식은 한 개만 고른다. SWT는 다섯 개 확인란이었지만 `DBMS_MVIEW.REFRESH`의 방식 문자열은 뷰 하나에 한 글자라, 두 개를 이으면 서버가 거부한다.
  - MySQL·MariaDB의 외래 키 검사: SWT 도구는 공유 문맥에서 실행했고 끝에서 이전 값과 상관없이 1로 두었다. Swing은 명령마다 새 격리 연결에서 실행하고 끝나면 닫으므로,
    TRUNCATE가 실패해 마지막 `SET`이 실행되지 않아도 다른 세션(쿼리 창·탐색기)의 `foreign_key_checks`는 바뀌지 않는다.
  - 다시 만드는 동안 진행 창(`ProgressDialog`)을 쓴다. 실패하거나 취소하면 오류를 보이고 옵션을 마지막으로 보인 스크립트의 상태로 되돌린다.
  - PostgreSQL `CONCURRENTLY`는 SWT에도 없어서 넣지 않았다. 트리거 사용/사용 안 함은 SWT와 모델 처리기 모두 옵션이 없다.
- **구조**: `ObjectMaintenanceCommands`(Swing, 새 파일: 메뉴·확인·미리 보기·옵션·실행·새로 고침), `internal/ObjectMaintenanceMessages`(+`_ko`, 유지 관리 명령 전체 116개),
  `model.admin`의 `objects/ObjectMaintenanceActions`(새 패키지, 내보냄: 지원 판단, 트리거 상태, 옵션 목록 `getOptions`·`Option`·`Options`, 스크립트, 실행).
  옵션 칸은 `ScriptPreviewDialog.confirmChange`의 옵션 오버로드(옵션 칸을 만드는 함수에 스크립트를 바꾸는 콜백을 넘김)로 넣는다. `ObjectExplorerPanel`은 만들기·메뉴에 넣기·갱신 세 줄.
  SQL Server 트리거 도구를 쓰려고 `ext.mssql` MANIFEST가 `com.seizia.chromite.ext.mssql.tasks`를 내보낸다(한 줄).

### 확인 (2026-11-08)

같은 제품·작업 공간·EDT 시험 에이전트로 했다. 결과는 `docker exec`로 DB에서 읽었다.

| DB | 명령 | 미리 보기 | DB 결과 |
|---|---|---|---|
| PostgreSQL 17 (`chr_p3_oaa` 스키마) | 테이블 잘라내기 | `TRUNCATE TABLE chr_p3_oaa.chr_trunc CONTINUE IDENTITY RESTRICT;` | 5행 → 0행 |
| | 트리거 사용 안 함 / 사용 | `ALTER TABLE chr_p3_oaa.chr_trg_t DISABLE TRIGGER chr_trg;` / `ENABLE` | `tgenabled` D → O, 사용 안 함 뒤 메뉴는 "트리거 사용"만 켜짐 |
| | 구체화된 뷰 새로 고침 | `REFRESH MATERIALIZED VIEW chr_p3_oaa.chr_mv WITH DATA;` | 개수 5 → 2(새 행 수) |
| SQL Server 2022 | 트리거 사용 안 함 / 사용 | `ALTER TABLE chr_p3_oracle_altibase_admin.dbo.chr_trg_t DISABLE TRIGGER chr_trg;` / `ENABLE` | `is_disabled` 0 |
| | 테이블 잘라내기 | `TRUNCATE TABLE chr_p3_oracle_altibase_admin.dbo.chr_trunc;` | 3행 → 0행 |
| Oracle Free 23ai (`CHR_P3_OBJ`) | 구체화된 뷰 새로 고침 | `CALL DBMS_MVIEW.REFRESH('CHR_P3_OBJ.CHR_MV','');`(DDL 커밋 안내 머리글) | `LAST_REFRESH_DATE` 바뀜 |
| | 트리거 사용 안 함 / 사용 | `ALTER TRIGGER CHR_P3_OBJ.CHR_TRG DISABLE;` / `ENABLE` | `STATUS` DISABLED → ENABLED |
| | 테이블 잘라내기 | 확인에 암시적 커밋 문구, `TRUNCATE TABLE CHR_P3_OBJ.CHR_TRUNC;` | 5행 → 0행 |
| MariaDB 11 (`chr_p3_oaa`, 한국어 화면) | 테이블 잘라내기 | 확인 "MariaDB에서는 TRUNCATE가 암시적으로 커밋되므로 롤백할 수 없습니다", `TRUNCATE TABLE chr_p3_oaa.chr_trunc;` | 3행 → 0행 |

영어(`-nl en`)·한국어, 라이트·다크(Oracle 메뉴·미리 보기·잘라내기 확인)에서 화면을 보았다. 시험 객체는 끝난 뒤 모두 지웠다.

### 옵션 확인 (2026-12-15, 앱 변경 383, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·한국어·150 %)

결과는 다른 연결(같은 앱의 두 번째 연결)에서 읽었다. 시험 객체는 `chr_383` 이름만 썼고 끝난 뒤 지웠다.

| DB | 옵션 | 미리 보기 | DB 결과 |
|---|---|---|---|
| PostgreSQL 17 | 없음 | `TRUNCATE TABLE chr_383.chr_383_id CONTINUE IDENTITY RESTRICT;`(전과 같음) | 다음 id 4(이어짐) |
| | RESTART IDENTITY | `… RESTART IDENTITY RESTRICT;` | 다음 id 1 |
| | 없음(참조되는 표) | `… CONTINUE IDENTITY RESTRICT;` | 오류 0A000, 행 그대로(2, 2) |
| | CASCADE | `… CONTINUE IDENTITY CASCADE;` | 참조하는 표까지 0, 0 |
| | ONLY | `TRUNCATE TABLE ONLY chr_383.chr_383_base …` | 부모 0행, 상속 표 1행 그대로 |
| | CASCADE 켰다 끔 | 처음 문으로 돌아옴, 취소 | 행 그대로 |
| | 두 표, RESTART IDENTITY | 두 문 모두 `RESTART IDENTITY` | 두 표 모두 비고 id 1부터 |
| | WITH NO DATA / 없음 | `REFRESH MATERIALIZED VIEW … WITH NO DATA;` / `WITH DATA;`(전과 같음) | `pg_matviews.ispopulated` f / t |
| | 읽기 전용 연결 | 거부(옵션 창 전) | 행 그대로 |
| | 수동 커밋 연결의 열린 트랜잭션 | 옵션 고른 뒤 실행 → 트랜잭션 질문(취소가 기본) → 취소 | 행 그대로 |
| Oracle Free 23ai | REUSE STORAGE | `TRUNCATE TABLE SYSTEM.CHR_383_O1 REUSE STORAGE;` | 0행, 세그먼트 21 익스텐트 그대로 |
| | 없음 | `TRUNCATE TABLE SYSTEM.CHR_383_O1;`(전과 같음) | 0행, 세그먼트 1 익스텐트 |
| | 새로 고침 방식 기본값 / COMPLETE / FAST | `REFRESH('SYSTEM.CHR_383_OMV','')`(전과 같음) / `'c'` / `'f'` | `LAST_REFRESH_TYPE` COMPLETE / FAST, FAST 뒤 로그 0행·새 행 반영 |
| MariaDB 11 | 없음 | `TRUNCATE TABLE chr_383.chr_383_mp;`(전과 같음) | 오류 1701, 행 그대로 |
| | 외래 키 검사 끄기 | `SET FOREIGN_KEY_CHECKS = 0;` / `TRUNCATE …;` / `SET FOREIGN_KEY_CHECKS = 1;` | 부모 0행, 자식 2행 |
| | 외래 키 검사 끄기, 실행 직전 표를 지움(TRUNCATE 실패) | 같음 | 오류 1146. 앱 주 세션의 `@@SESSION.foreign_key_checks`는 전후 1, 같은 연결 id. 명령의 연결은 남지 않음(`processlist`) |
| | 읽기 전용 연결 | 거부 | 행 그대로 |

모든 미리 보기 창에서 기본 단추는 취소였다.

## 끌어서 이름 넣기 (2026-11-13, 앱 변경 #112)

개체 탐색기에서 DB 개체를 끌어 편집할 수 있는 쿼리 창에 놓으면 놓은 자리에 이름이 들어간다(SSMS와 같은 기능). 새 명령·메뉴·설정·문구는 없다.

| 끈 노드 | 들어가는 글 |
|---|---|
| 테이블·뷰·프로시저·스키마·데이터베이스 등 DB 개체 | 정규화된 이름 복사와 같은 이름(`DBUtils.getObjectFullName(…, DML)`, 방언의 따옴표). 단 DB.스키마.개체 이름은 놓는 쿼리 창이 같은 연결이고 현재 DB가 개체의 DB이면 스키마.개체(아래 "놓는 창에 맞춘 이름") |
| 열 | 따옴표가 필요할 때만 붙은 열 이름(열은 정규화된 개체가 아니어서 같은 함수가 열 이름만 준다) |
| 여러 개 | 트리 순서로 ", "로 이은 한 줄(SQL의 목록에 바로 들어가도록. 복사 명령은 그대로 줄마다 하나) |
| 테이블·뷰의 Columns 폴더 | 그 열 이름들을 ", "로 이은 한 줄. 열을 이미 읽은 폴더(펼친 적이 있는 폴더)만 |
| 연결, Columns 말고 다른 폴더, 아직 읽지 않은 Columns 폴더, 그런 노드가 섞인 선택 | 끌리지 않는다(아무것도 들어가지 않음) |

- **구조.** 트리는 원래 있던 전송 처리기(`ExplorerObjectCommands.createTransferHandler`)를 그대로 쓰고 `setDragEnabled(true)`만 켰다.
  처리기는 `exportAsDrag` 안에서 만들어지는 전송 객체만 끌기용 이름(`getDragNames`)으로 만든다. Ctrl+C·Edit ▸ 복사(`exportToClipboard`)는
  지금처럼 이름 복사 글을 준다. 끌기 전송 객체(`DragNames`)는 보통 글(`StringSelection`)에 JVM 안에서만 쓰는 표시 형식(`DRAG_FLAVOR`)을 더한 것이다.
  처리기는 복사(`COPY`)만 내보내고 받지 않으므로 트리 자신에 놓아도 아무것도 바뀌지 않는다.
- **편집기.** SQL 편집 영역(`SqlEditorPanel.SqlTextArea`)은 RSyntaxTextArea의 글 전송 처리기(`RTATextTransferHandler`)를 상속한
  `ExplorerDropHandler`를 쓴다. 표시 형식이 있는 놓기만 `beginAtomicEdit`/`endAtomicEdit`로 감싸 실행 취소 한 단계로 만들고(앞뒤 입력과
  합쳐지지 않게, 붙여넣기와 같음) 편집기에 초점을 준다. 나머지 전송(편집기 안 글 끌기, 다른 프로그램의 글, 파일, 복사·붙여넣기)은 상속한 처리 그대로다.
  RSyntaxTextArea의 UI가 생성자와 `updateUI`에서 자기 처리기를 다시 넣으므로 두 곳에서 처리기를 다시 놓는다. 처리기는 RSyntaxTextArea처럼
  모든 SQL 편집 영역이 한 인스턴스를 같이 쓴다(편집기 안 끌기가 원본을 처리기에 기억하므로).
  끌기 데이터는 개체도 싣는다(`DragNames.getObjects`). [쿼리 디자이너](query-designer.md)는 이름 대신 그 테이블을 넣는다.
  결과 표 머리글에서 끈 열 이름도 같은 끌기 데이터(DB 부분 없는 `DragName`)로 와서 이 길로 들어간다(2026-12-12, 앱 변경 330,
  [swing-grid-column-filters.md](swing-grid-column-filters.md) "열 이름을 편집기로 끌기").
- **놓는 창에 맞춘 이름(2026-11-13 검토 후 결정).** SSMS처럼, 창이 이미 그 DB에 있으면 DB 이름은 지울 군더더기다. 규칙(엔진 중립):
  DB(카탈로그) 부분은 (1) 놓는 쿼리 창이 개체와 같은 연결이고 창의 현재 DB가 개체의 DB이며 (2) DB를 빼도 스키마 부분이 남을 때(DB > 스키마 > 개체:
  SQL Server, 카탈로그와 스키마가 있는 Generic 엔진)만 뺀다. 그 밖은 그대로: 다른 DB·다른 연결·연결 없는 창은 전체 이름, MySQL/MariaDB는 `db.table`
  (DB가 유일한 이름 공간), PostgreSQL·Oracle은 원래 `schema.table`, 열·Columns 폴더·여러 개는 같은 방식. 이름 복사와 트리 Ctrl+C는 놓을 창이 없으므로 바뀌지 않는다.
  - 구현: 놓을 창은 끌기를 시작할 때 모르므로, 끌기 데이터(`DragNames`)에 개체마다 전체 이름, DB를 뺀 이름, 그 DB 이름과 연결(`DragName`)을 싣는다.
    DB를 뺀 이름은 전체 이름이 `DBUtils.getFullQualifiedName(데이터 소스, DB, 스키마, 개체)`와 같을 때만 `getFullQualifiedName(데이터 소스, 스키마, 개체)`로
    만든다(같은 따옴표 함수, 글을 자르지 않음). 그래서 다른 꼴의 이름(MySQL `db.table`, SQL Server 프로시저 `dbo.p`, 스키마 자신, 열)은 전체 이름 그대로다.
    개체를 싣는 대신 이름을 실은 것은, 놓을 때 개체를 다시 읽거나 이름 함수를 편집기 쪽에 두지 않기 위해서다(변경이 더 작음).
  - 놓는 쪽: 쿼리 창 자신의 편집 영역이면 창의 연결(`getDataSourceContainer`)과 현재 DB(`getDefaultObjectNames`: DB 선택·상태 줄이 보이는 기본 개체,
    메모리에서 읽고 DB에 묻지 않음)로 이름을 고른다. `USE`로 세션 DB가 바뀌면 창이 따라 읽은 값(#220)을 그대로 쓴다. 대화상자 등 쿼리 창이 아닌
    SQL 편집 영역은 전체 이름을 받는다.
- **놓는 자리.** 끄는 동안 캐럿이 포인터를 따라가고(Swing 글 놓기의 기본 `DropMode.USE_SELECTION`), 놓으면 그 자리에 들어가며 캐럿은 넣은 글 뒤에 선다.
  선택된 글이 있으면 끌기가 들어오는 순간 선택이 풀리고 놓은 자리에 끼워 넣는다(선택을 바꾸지 않는다; Swing 글 구성 요소의 기본 동작).
  창의 변경 표시·상태 줄은 입력과 같은 문서 이벤트로 바뀐다.
- **받지 않는 곳.** 읽기 전용 편집 영역(DDL 보기, 비교 탭 등)은 상속한 처리의 `isEditable` 검사로 받지 않는다. 결과 표, Query Library 트리,
  개체 탐색기 트리는 글을 받지 않는다. 그 밖의 편집 가능한 Swing 글 칸(찾기 칸 등)은 원래처럼 글 놓기를 받는다.
- **Columns 폴더를 읽지 않은 경우.** 끌기는 이벤트 스레드에서 시작하고 전송 객체를 그때 만들어야 한다. 열을 읽으면 DB에 물을 수 있으므로
  메모리에 있는 자식만 쓴다(`needsInitialization`, `LocalCacheProgressMonitor`, `DataTransferObjects`와 같은 방법). 배경에서 읽고 나중에 넣는
  방법은 편집기 쪽에 지연 삽입(위치 추적, 창 닫힘, 실행 취소)이 필요해 이번 변경에 넣지 않았다.

### 확인 (2026-11-13)

빌드한 Swing 제품을 한 벌 복사해 빈 작업 공간·설정·데이터 폴더로 띄우고, 프로세스에 붙인 시험 에이전트가
`java.awt.Robot`으로 실제 마우스 끌기(누르기, 조금씩 움직이기, 놓기)를 앱 창이 앞에 있을 때 그 창 안에서만 했다. 연결은 저장하지 않는 임시 연결,
시험 개체는 `chr_drag_name`(끝난 뒤 모두 지움). 스크린숏은 앱 창만 그린 것이다.

| 끈 것 | SQL Server 2022 (창 DB master) | PostgreSQL 17 | MariaDB 11 | Oracle 23ai |
|---|---|---|---|---|
| 테이블 | `chr_drag_name.dbo.chr_t1` | `chr_drag_name.chr_t1` | `chr_drag_name.chr_t1` | `CHR_DRAG_NAME.CHR_T1` |
| 따옴표가 필요한 테이블 | `chr_drag_name.dbo.[chr t2]`, `….[order]` | `chr_drag_name."chr t2"`, `."order"`, `."ChrMixed"` | `` chr_drag_name.`chr t2` ``, `` .`order` `` | `CHR_DRAG_NAME."chr t2"`, `."ORDER"`, `."ChrMixed"` |
| 뷰 | `chr_drag_name.dbo.chr_v` | `chr_drag_name.chr_v` | `chr_drag_name.chr_v` | `CHR_DRAG_NAME.CHR_V` |
| 프로시저 | `dbo.chr_p`(DB 없음, 모델의 정규화된 이름 그대로) | `chr_drag_name.chr_p` | `chr_drag_name.chr_p` | `CHR_DRAG_NAME.CHR_P` |
| 열 | `[my col]`, `[select]`, `MixedCase` | `"my col"`, `"select"`, `"MixedCol"` | `` `my col` ``, `` `select` ``, `MixedCol` | `"my col"`, `"SELECT"`, `"MixedCol"` |
| Columns 폴더(읽음) | `id, [my col], [select], MixedCase` | `id, "my col", "select", "MixedCol"` | ``id, `my col`, `select`, MixedCol`` | `ID, "my col", "SELECT", "MixedCol"` |
| 테이블 3개 | `chr_drag_name.dbo.[chr t2], chr_drag_name.dbo.chr_t1, chr_drag_name.dbo.[order]` | 같은 꼴 | 같은 꼴 | 같은 꼴 |
| 스키마 / 데이터베이스 | `chr_drag_name.chr_s` / `chr_drag_name` | `chr_drag_name` / `postgres` | `chr_drag_name` | `CHR_DRAG_NAME` |
| 다른 DB·스키마의 테이블 | `chr_drag_name_b.dbo.chr_tb` | `chr_drag_name_b.chr_tb` | `chr_drag_name_b.chr_tb` | `CHR_DRAG_NAME_B.CHR_TB` |

- 위 표는 첫 확인(창 DB가 개체의 DB가 아닌 경우)이다. 놓는 창에 맞춘 이름(검토 후 결정)은 다시 빌드해 같은 방법으로 확인했다:

| SQL Server에서 끈 것 | 창이 `chr_drag_name`(같은 연결) | 창이 `master` | `master` 창에서 `USE chr_drag_name` 뒤 | 다른 연결의 창(DB `chr_drag_name`) | 연결 없는 창 |
|---|---|---|---|---|---|
| 테이블 | `dbo.chr_t1` | `chr_drag_name.dbo.chr_t1` | `dbo.chr_t1` | `chr_drag_name.dbo.chr_t1` | `chr_drag_name.dbo.chr_t1` |
| 따옴표가 필요한 테이블 | `dbo.[chr t2]` | | | | |
| 뷰 | `dbo.chr_v` | | | | |
| 테이블 3개 | `dbo.[chr t2], dbo.chr_t1, dbo.[order]` | | | | |
| 다른 스키마의 테이블 | `chr_s.chr_t4` | | | | |
| 프로시저 | `dbo.chr_p`(원래 DB 없음) | | | | |
| Columns 폴더 | `id, [my col], [select], MixedCase` | | | | |
| 스키마 / 데이터베이스 | `chr_drag_name.chr_s` / `chr_drag_name`(스키마 부분이 남지 않으므로 그대로) | | | | |
| 다른 DB의 테이블 | `chr_drag_name_b.dbo.chr_tb` | | | | |

  다른 엔진은 그대로: PostgreSQL 창(postgres/public) `chr_drag_name.chr_t1`, MariaDB 창(`USE chr_drag_name` 뒤) `chr_drag_name.chr_t1`,
  Oracle 창(SYSTEM) `CHR_DRAG_NAME.CHR_T1`. 실행 취소는 여전히 한 단계(`dbo.chr_t1` → 빈 창 → 다시 실행). 이름 복사·트리 Ctrl+C는 전과 같다.
- 연결 노드, Tables 폴더, 읽지 않은 Columns 폴더, 테이블과 Views 폴더를 함께 고른 선택: 끌기가 시작되지 않고 글이 들어가지 않음.
- 놓는 자리(SQL Server): 빈 창, 줄 가운데(`SELECT * FROM | WHERE 1 = 1`), 글 끝, 200줄 글을 끝까지 내린 창의 보이는 줄, 실행 중인 창(`WAITFOR` 중에 놓으면
  들어가고 실행은 그대로 끝남), 선택(`xxx`) 가운데(선택이 풀리고 그 자리에 끼워 넣음). 끄는 동안 캐럿이 포인터 위치로 움직이고, 놓으면 편집기가 초점을 받고
  캐럿은 넣은 글 뒤, 창 탭에 변경 표시(`*`), 상태 줄 줄·칸이 바뀜. 실행 취소 한 번에 넣은 글만 빠지고 다시 실행으로 돌아옴. 놓은 뒤 친 글자는 따로 취소됨.
  완성 목록이 열린 채 끌면 목록은 닫히고 다시 열리지 않음.
- 받지 않음: DDL 보기 탭, 비교 탭, 결과 표, Query Library 트리, 개체 탐색기 트리(선택·펼침·노드 그대로), 다른 문서 탭의 머리글(탭이 바뀌지 않고 아무것도 안 들어감).
- 그대로인지(같은 프로세스에서 이 변경 전 설정 = 트리 끌기 끔·RSyntaxTextArea 처리기로 바꿔 비교): 트리 Ctrl+C(별도 Clipboard 객체로)는 전·후 모두
  `chr t2⏎chr_t1`, Columns 폴더는 `Columns`; 편집기 안에서 고른 글 끌기(옮기기, 선택 안에 놓기는 아무 일 없음)와 실행 취소가 전·후 같음.
- 연결을 새로 고친 뒤에도 같은 결과. 회귀 테스트는 실행하지 않았다(요청 없음).

## 행을 쓰는 생성기 (2026-11-22, 앱 변경 #157)

- **문제:** "SQL 생성" ▸ INSERT·UPDATE·DELETE·MERGE는 객체 형식(`DBSDataManipulator`)만 보고 나왔다(`com.seizia.chromite.model.sql/plugin.xml`의
  `objectType`, `SQLGeneratorDescriptor.appliesTo`). 그래서 서버가 행 넣기·바꾸기를 거절하는 Altibase 계열 큐에도 INSERT·UPDATE·MERGE가 나왔다
  (201248, 200753 / 201854).
- **고침:** 네 생성기의 `objectType`에 확장점이 이미 가진 조건(`if`, JEXL)을 붙여 모델의 데이터 기능을 묻는다. INSERT `data.insert`, UPDATE `data.update`,
  DELETE `data.delete`, MERGE는 `data.insert`와 `data.update` 둘 다(`DBSDataManipulator.FEATURE_DATA_*`). 메뉴(`ObjectScripts.getGenerators`)와 실행
  (`ObjectScripts.generate`)이 같은 `appliesTo`를 쓰므로 두 곳이 함께 바뀐다. 코드에는 제품 이름이 없다: 큐가 데이터 기능에서 넣기·바꾸기를 뺀다
  ([altibase.md](altibase.md) "큐에 맞지 않는 데이터 명령").
- **다른 객체:** 데이터 기능을 줄이는 모델은 지금 큐뿐이다(`JDBCTable.getSupportedFeatures`를 다시 정의한 곳은 `AltibaseQueue` 하나). 그래서 다른 모든
  테이블·뷰·구체화된 뷰의 메뉴는 전과 같다(아래 확인).
- **남긴 것:** Firebird UPDATE OR INSERT는 그 DB의 테이블 형식만 본다. 데이터 기능을 줄이는 그 DB의 모델이 없어 지금은 결과가 같으므로 그 번들은 고치지 않았다
  (같은 `if`를 붙이면 된다). PostgreSQL INSERT ON CONFLICT·UPDATE FROM·DELETE USING에는 2026-12-26에 붙였다
  ([materialized-view-data-changes.md](materialized-view-data-changes.md)).
- **확인:** 이 브랜치 빌드, 객체마다 `ObjectScripts.getGenerators`의 결과. 큐(Altibase 7.3, ShardSphere 5.1.9): 전 SELECT INSERT UPDATE DELETE MERGE DDL →
  후 SELECT DELETE DDL. 테이블(Altibase·ShardSphere·SQL Server·PostgreSQL·MariaDB·Oracle), 뷰(갱신 가능·집계), 구체화된 뷰(Altibase·PostgreSQL·Oracle)는
  전과 같음(PostgreSQL은 INSERT ON CONFLICT·UPDATE FROM·DELETE USING까지). 연결 새로 고침·다시 연결 뒤에도 같음.

## 행 수 제한 (2026-11-24, 앱 변경 #183)

### 문제와 원인

사용자 보고: "상위1000개 선택을 누르면 테이블 전체 쿼리가 나오는 현상". 탐색기 ▸ "상위 1000개 행 선택"(`ObjectExplorerPanel` `selectTopAction`)은
`ObjectScripts.generateSelect(…, 1000)`으로 SELECT를 만들어 쿼리 창에 열고 실행한다. 행 수 제한은 방언의 문법을 직접 쓰지 않고 연결의
`DBCQueryTransformProvider`에 `RESULT_SET_LIMIT` 변환기를 물어 붙였다(`ObjectScripts.applyRowLimit`). 변환기가 없으면 SELECT를 그대로 두었다.

- 번들 드라이버 가운데 **Oracle과 ShardSphere**(그리고 같은 메타 모델의 Altibase)는 이 변환기가 없다. Oracle은 upstream이 `QueryTransformerRowNum`을
  주석으로 막아 두었고(`OracleDataSource.createQueryTransformer`), Altibase 계열 메타 모델(`AltibaseMetaModel`)은 변환기를 주지 않는다.
  `JDBCDataSource.createQueryTransformer`의 기본값은 null이다.
- 그래서 이 연결들에서 열린 스크립트는 `SELECT … FROM t;`였다. 쿼리 창은 최대 행 수 1000(JDBC `setMaxRows`)으로 가져오기를 멈추므로 결과는 1000행이지만
  글은 "테이블 전체"였고, 그 글을 다른 곳에서 실행하면 전체를 읽는다.
- 같은 원인의 다른 길: ERD 다이어그램의 "상위 1000개 행 선택"(`ErdDiagramPanel.selectTop`), 데이터베이스 복사 페이지의 같은 명령
  (`DatabaseCopyPages`), 데이터 찾기의 "행 열기"(`generateFilteredSelect`, WHERE 뒤 제한). 모두 `applyRowLimit`를 지난다.
  "SQL 생성 ▸ SELECT"와 "스크립팅 ▸ SELECT 대상"은 원래 제한이 없다(행 수 0). Agent 도구는 이 생성기를 부르지 않는다.

### 자리: 스크립트만의 변환 종류 `SCRIPT_ROW_LIMIT`

`RESULT_SET_LIMIT`은 실행 엔진도 쓴다(`DBUtils.makeStatement`): JSQLParser가 읽은 단순 SELECT에, 연결 설정 "SQL로 가져오기 크기 제한"
(`resultset.maxrows.sql`, 기본 꺼짐)이 켜졌을 때 편집기의 최대 행 수를 SQL로 넣는다(SQL Server는 작업 1475부터 설정과 상관없이 늘, 자기 변환기로 넣는다). 이 종류를 새로 답하면
그 설정을 켠 사용자의 쿼리가 이 DB들에서 바뀐다(설정은 기본값이 모든 연결에 같이 걸린다). Oracle은 upstream이 일부러 꺼 두었다.

- 고른 길(b): `DBCQueryTransformType.SCRIPT_ROW_LIMIT`을 더했다. 엔진은 이 종류를 묻지 않는다(`DBUtils`는 `RESULT_SET_LIMIT`·`FETCH_ALL_TABLE`만).
  `applyRowLimit`는 먼저 `SCRIPT_ROW_LIMIT`을, 없으면 `RESULT_SET_LIMIT`을 묻는다. 변환기를 이미 가진 데이터 원본은 `SCRIPT_ROW_LIMIT`에 답하지 않으므로
  전과 같다.
- 고르지 않은 길(a): Altibase 계열에 `RESULT_SET_LIMIT`을 주기(SQLite·Athena처럼 `QueryTransformerLimit(false)`). 설정이 꺼져 있으면 쿼리는 같지만 켠
  사용자의 쿼리에 `LIMIT`이 붙고, Oracle에는 같은 방법을 쓸 수 없어 두 DB가 다른 자리를 쓰게 된다.
- 답하는 곳: `AltibaseMetaModel`(Altibase와 ShardSphere 드라이버가 함께 씀) `QueryTransformerLimit(false)` → `LIMIT n`.
  `OracleDataSource` 12c 이상 `QueryTransformerFetchFirst`(새, `ext.oracle` `data`) → `FETCH FIRST n ROWS ONLY`, 11g 이하는 null(전과 같음).
  `YashanDBDataSource`(`OracleDataSource`를 물려받음)는 null을 돌려 전과 같다(FETCH FIRST를 YashanDB 서버에서 확인하지 못함).
- 문법은 서버에서 확인한 사실로 정했다(아래 "서버에서 확인한 문법"). 제한은 문장 끝(ORDER BY·WHERE 뒤)에 붙고 끝의 `;`는 변환기가 떼었다가
  `applyRowLimit`가 다시 붙인다.

### 서버에서 확인한 문법 (앱 밖 JDBC, 시험용 개체 `CHR_TOP_*`, 1,100행)

| 문장 | ShardSphere 5.1.9 일반 서버 | Altibase 7.3 | Oracle 26ai |
|---|---|---|---|
| `… LIMIT 1000` | 1000행 | 1000행 | 3047 |
| `… ORDER BY ID LIMIT 1000` / `… WHERE … LIMIT 1000` | 1000행 / 1000행 | – | – |
| `… LIMIT 1000 ORDER BY ID` | 200705 | – | – |
| `… LIMIT 0, 1000` / `LIMIT 1, 1000` | 200713 / 1000행(첫 행부터) | 200713 / – | – |
| `… LIMIT 1000 OFFSET 5` | 200705 | – | – |
| `… FETCH FIRST 1000 ROWS ONLY` | 200705 | 200705 | 1000행(WHERE·ORDER BY 뒤, 끝의 `;`도 됨) |
| `SELECT TOP 1000 …` | 200705 | – | – |
| `… WHERE ROWNUM <= 1000` | 1000행 | – | – |
| `… LIMIT 1000 FOR UPDATE` / `… FOR UPDATE LIMIT 1000` | 1000행 / 200705 | – | – |
| `…;⏎LIMIT 1000` | 200705 | – | – |

ShardSphere의 종류마다 `SELECT <열>⏎FROM 소유자.이름⏎LIMIT 1000`: 테이블·뷰·구체화된 뷰·시노님(소유자 붙임·없음)·분할 테이블 1000행, 분할 하나
(`PARTITION (p)`) 500행, 큐 1000행, 스트림 테이블 1000행, 연속 테이블(집계 있음·없음)·연속 스트림 테이블 오류 없음(DISABLE이라 0행).

### 변환기가 없는 데이터 원본 (2026-11-24, `RESULT_SET_LIMIT`도 `SCRIPT_ROW_LIMIT`도 없음)

"번들"은 제품이 드라이버 jar를 함께 싣는 것(`drivers.public/plugin.xml`, [drivers.md](drivers.md)), 아니면 사용자가 내려받거나 넣는 드라이버다.
이 표의 데이터 원본은 전과 같이 SELECT에 제한을 쓰지 않고 쿼리 창의 최대 행 수로만 자른다. 문법이 있어도 서버에서 확인하지 못한 것은 넣지 않았다
(서버가 거절하는 문장은 제한이 없는 문장보다 나쁘다).

| 데이터 원본 (클래스) | 행 수 문법(일반 지식, 서버에서 확인하지 않음) | 번들 |
|---|---|---|
| YashanDB (`YashanDBDataSource`, Oracle을 물려받되 null) | 있음(확인 못 함) | 아니오 |
| Db2 LUW(`DB2DataSource`), Db2 for i(`DB2IMetaModel`), Db2 z/OS(`DB2ZOSMetaModel`) | `FETCH FIRST n ROWS ONLY` | 아니오 |
| OceanBase Oracle 모드(`OceanbaseOracleDataSource`, 일반 메타 모델) | `ROWNUM`/`FETCH FIRST` | 아니오 |
| Apache Doris(`DorisMetaModel`), StarRocks(`StarRocksMetaModel`), Manticore(`ManticoreMetaModel`), GreptimeDB(`GreptimeMetaModel`) | `LIMIT` | 아니오 |
| Dameng(`DamengMetaModel`), GBase 8s(`GBase8sMetaModel`), Informix(`InformixMetaModel`) | `TOP`/`LIMIT`/`FIRST` | 아니오 |
| Denodo(`DenodoMetaModel`), Firebird(`FireBirdMetaModel`), H2·H2GIS(`H2DataSource`), HANA(`HANAMetaModel`), HSQLDB(`HSQLMetaModel`), Derby(`DerbyMetaModel`), Mimer(`MimerMetaModel`), Netezza(`NetezzaMetaModel`), Ocient(`OcientMetaModel`), Spanner(`SpannerMetaModel`), IoTDB·TimechoDB(`IoTDBMetaModel`) | 대부분 `LIMIT`·`FETCH FIRST`·`FIRST`(DB마다 다름) | 아니오 |
| 일반 JDBC(`GenericMetaModel`): OpenSearch, Elasticsearch, Solr, Drill, Dremio, Impala, Kyuubi, Presto, Kylin, Calcite Avatica, Arrow Flight SQL, Teiid, MaxDB, Caché·IRIS, Ingres, NuoDB, MonetDB, Virtuoso, OpenEdge, Pervasive, SQream, Db2(구), MySQL(구), CSV, DBF, MS Access, JDBCX, Gemfire XD, SnappyData, Ignite, OmniSci, CrateDB(구), OrientDB, Machbase, TDengine, DolphinDB, Jennifer, Salesforce Data 360, GizmoSQL, 사용자가 더한 드라이버 | 드라이버마다 다르거나 알 수 없음 | 아니오 |

번들 드라이버(SQL Server, Oracle, PostgreSQL, MariaDB, SQLite, ShardSphere) 가운데 변환기가 없던 것은 Oracle과 ShardSphere였고, 이 변경으로 둘 다 답한다.
Altibase의 옛 드라이버들(`Altibase7_1`, 이름 없는 `Altibase`)도 같은 메타 모델이라 `LIMIT`을 쓴다. 서버에서는 7.3만 확인했다.
`RESULT_SET_LIMIT`을 가진 데이터 원본(전과 같음): PostgreSQL 계열(Greenplum·Kingbase·GaussDB 등), MySQL·MariaDB·OceanBase MySQL·TiDB, SQL Server·jTDS·Sybase(TOP),
SQLite·LibSQL·Cloudflare D1, DuckDB, ClickHouse, Exasol, Athena, BigQuery, CUBRID, Databend, Databricks, Snowflake, Vertica, TiDBLake, Timeplus, Hive·Spark, Trino,
Teradata(TOP), Phoenix.

### 확인 (2026-11-24, 전 = `origin/command` 96c492fe63 빌드, 후 = 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 한국어·밝은 테마·150 %)

연결 여덟 개(ShardSphere 일반 서버 `SS`, 메타 노드 `SHARD` 읽기 전용, 터널의 Altibase 7.3·Oracle 1521·PostgreSQL·SQL Server·MariaDB·MySQL 8.4)에
시험용 개체 `CHR_TOP_*`(1,100행)를 두고 탐색기의 명령 자체(`selectTopAction`)를 불러 열린 스크립트, 결과, 쿼리 관리자의 문장을 보았다.
ERD·데이터베이스 복사가 쓰는 `generateSelect`와 데이터 찾기의 `generateFilteredSelect`(WHERE `ID >= 50`)는 같은 앱에서 직접 불러 실행했다
(스트림 목록 객체는 트리 노드가 아니라 이 길로만 닿는다).

| DB | 종류 | 전 | 후 | 오류 | 행 |
|---|---|---|---|---|---|
| ShardSphere | 테이블·뷰·구체화된 뷰·분할 테이블·큐 | `SELECT …⏎FROM 소유자.t;` | `…⏎LIMIT 1000;` | 없음 | 1000 |
| ShardSphere | 스트림 테이블(ERD·복사 길) | 제한 없음 | `SELECT "$INSERT_TIME", …⏎LIMIT 1000;` | 없음 | 1000 |
| ShardSphere | 연속 테이블 둘·연속 스트림 테이블(같은 길) | 제한 없음 | `…⏎LIMIT 1000;` | 없음 | 0(DISABLE) |
| ShardSphere | 데이터 찾기: 테이블, 스트림 테이블 | `…⏎WHERE ID >= 50;` | `…⏎WHERE ID >= 50⏎LIMIT 1000;` | 없음 | 1000 |
| ShardSphere | 시노님, "스트림" 노드의 객체 | 명령 꺼짐 | 같음 | – | – |
| ShardSphere 메타 노드 | 로그인 스키마의 첫 테이블(SELECT만) | 제한 없음 | `…⏎LIMIT 1000;` | 없음 | 100(전부) |
| Altibase 7.3 | 테이블·뷰·구체화된 뷰 | 제한 없음 | `…⏎LIMIT 1000;` | 없음 | 1000 |
| Oracle 26ai | 테이블·분할 테이블·뷰·구체화된 뷰, 데이터 찾기 | 제한 없음 | `…⏎FETCH FIRST 1000 ROWS ONLY;` | 없음 | 1000 |
| Oracle·SQL Server·Altibase | 시노님·동의어 | 명령 꺼짐 | 같음 | – | – |
| PostgreSQL 17 | 테이블·분할 테이블·뷰·구체화된 뷰 | `…⏎LIMIT 1000;` | 같음 | 없음 | 1000 |
| SQL Server 2022 | 테이블·분할 테이블·뷰 | `SELECT TOP 1000 …;` | 같음 | 없음 | 1000 |
| MariaDB 11.8·MySQL 8.4 | 테이블·분할 테이블·뷰 | `…⏎LIMIT 0, 1000;` | 같음 | 없음 | 1000 |

- 쿼리 창은 최대 행 수 1000에서 가져오기를 멈추므로 "행" 열은 전에도 1000이었다. 서버가 제한을 지키는지는 같은 글을 행 수 제한 없이 JDBC로 실행해 확인했다
  (위 문법 표의 종류별 줄: 1,100행 개체에서 1000행).
- **사용자 쿼리는 그대로**(쿼리 관리자, 전·후 같은 문장): `SS`·`ORA`·`ALTI`에서 보통 SELECT, 자기 제한이 있는 SELECT(`LIMIT 5`, `FETCH FIRST 5 ROWS ONLY`),
  `SELECT … FOR UPDATE`, `UPDATE`(같은 값), 스트림 테이블 SELECT를 "SQL로 가져오기 크기 제한" 꺼짐·켜짐 둘 다로 실행: 서버로 간 사용자 문장 글이 전과 후에 같고
  (`SELECT ID, V FROM CHR_TOP_T` 등, 제한 절이 붙지 않음) 결과 행도 같다(최대 행 수 200에서 멈춤, 5행, 1행).
- 회귀 테스트는 작성·실행하지 않았다(요청 없음). 영향받을 수 있는 기능: Oracle·Altibase·ShardSphere의 "상위 1000개 행 선택"(탐색기·ERD·데이터베이스 복사),
  데이터 찾기의 "행 열기". 넣을 만한 시험: `ObjectScripts.generateSelect`·`generateFilteredSelect`가 데이터 원본별로 만드는 글(모델 시험 플러그인, 가짜 데이터 원본),
  `QueryTransformerFetchFirst`의 SELECT가 아닌 문장·이미 FETCH가 있는 문장.

### upstream 대비 변경점

- `DBCQueryTransformType.SCRIPT_ROW_LIMIT`(새 값), Altibase 계열 메타 모델과 Oracle 데이터 원본이 답함, `QueryTransformerFetchFirst`(새).
  upstream의 `RESULT_SET_LIMIT` 답과 엔진 동작은 그대로다.

## DDL 글의 객체 이름 줄 (2026-11-25)

### 보고와 재현

DDL 보기·스크립팅 ▸ CREATE 대상·선택하여 복사(DDL)·SQL 생성 ▸ DDL의 뷰 글은 맨 앞에 객체 이름 줄(`-- dbo.chr_v 소스`)이 있다
(`DBStructUtils.generateTableListDDL`이 `getObjectNameComment`로 붙임, "추가 DDL 정보" 옵션, 기본 켬). 네 명령이 모두 같은 생성기(`SQLGeneratorDDL`)다.
쿼리 창은 문장 앞 주석을 문장과 함께 보내므로, `CREATE` 앞 주석까지 정의로 두는 서버에서는 그 글을 붙여 실행할 때마다 정의에 이름 줄이 한 벌씩 들어가고,
다시 연 DDL 보기에 그만큼 더 보였다. `origin/command` 4c7a63fa21 빌드(사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, 한국어 150 %)에서
뷰마다 DDL 보기 → 글 전체 복사 → 새 쿼리 창 → 붙임 → 표지 값 고침 → F5 → 연결 새로 고침을 세 번 했다(시험 개체 `chr_ddl_name_comment_once`).

| DB, 뷰 | DDL 보기의 이름 줄 수(처음 → 1·2·3회 실행 뒤) |
|---|---|
| SQL Server 2022 | 1 → 2 → 3 → 4 (세 번째 실행은 아래 `USE` 배치를 앞에 둔 글, 같은 결과) |
| SQL Server, 정의에 이미 `\n` 이름 줄 세 벌 | 4 → 5 → 6 → 7 |
| SQL Server, 정의에 이미 `\r\n` 이름 줄 두 벌 | 2(줄 끝이 맞아 앱 줄은 빠지지만 정의의 두 벌이 보임) |
| Altibase 7.3(`GET_DDL` 글) | 1 → 2 → 3 → 4 |
| PostgreSQL 17, Oracle 26ai(1521), MariaDB 11 | 1 → 1 → 1 → 1 (서버가 `CREATE` 앞 주석을 두지 않음) |

SQL Server 프로시저·함수·트리거의 DDL 글에는 이름 줄이 없다(`SQLGeneratorDDL.generateSQL`은 정의만 씀). 테이블의 이름 줄(`… 정의`) 앞 글은 모델이 만든 DDL이라 쌓이지 않는다.

### 근본 원인

`generateTableListDDL`은 "정의가 이미 이름 줄로 시작하면 붙이지 않음"을 `startsWith`로 비교했다. 이름 줄은 플랫폼 줄 끝(Windows `\r\n`)으로 끝나는데,
쿼리 창이 보내 서버가 둔 정의는 `\n`이라 비교가 맞지 않았다. 줄 끝이 맞아도 정의 안의 여러 벌은 그대로 보였다(위 `\r\n` 두 벌).

### 고친 것

`DBStructUtils.generateTableListDDL`이 뷰마다 이름 줄을 한 번 쓰고(`CREATE` 앞 주석을 원본으로 두는 서버에는 쓰지 않음, 아래 "이름 줄을 쓰지 않는 서버"),
정의 맨 앞의 이름 줄 사본을 모두 뺀다(`withoutObjectNameComment`). 줄은 앞뒤 공백·`\r`을
떼고 비교하고, 그 사이의 빈 줄은 건너뛴다. 맨 앞이 아닌 곳의 같은 글과 사용자 주석(`-- my own note`)은 그대로 둔다. 정의에 이름 줄이 없으면 글은 전과 같다.

- **보내는 쪽에서 빼지 않은 이유:** 쿼리 창은 모든 방언에서 문장 앞 주석을 함께 보낸다(사용자 주석도 정의에 남아야 함). 앱이 쓰는 줄은 앱이 보일 때 알아본다.
- **PR 379(`SourceScripts.inObjectDatabase`):** SQL Server 글이 `USE <db>` / `GO` 배치로 시작해도 이름 줄은 다음 배치의 맨 앞이라 정의 맨 앞에 저장된다.
  위 재현의 세 번째 실행이 그 모양이다.
- **Altibase 계열의 `AltibaseMetaModel.withoutGeneratedHeader`는 그대로 둔다:** 카탈로그 원본 길(ShardSphere)에서 Modify·속성의 글(DDL 보기 생성기를 지나지 않음)도
  거르고, 전 빌드의 경고 줄·패키지 머리 줄이 이름 줄 뒤에 있는 원본에서 이름 줄을 지나야 그 줄들에 닿는다([altibase.md](altibase.md) "뷰 DDL의 경고 줄").
  DDL 보기 길에서는 둘 다 같은 줄을 빼지만 결과는 같다(이미 빠진 글에서 공용 코드는 아무것도 빼지 않음).
- **남은 것:** SQL Server·Altibase 계열 뷰의 Modify 글은 서버 정의 그대로라 전 빌드의 글로 저장된 이름 줄 사본을 보인다(Modify 글은 이름 줄을 더하지 않으므로
  더 늘지 않음, 아래 "이름 줄을 쓰지 않는 서버").
  앱 언어를 바꾸면(`소스` ↔ `Source`) 전 언어로 저장된 줄은 사용자 주석으로 보인다.

### 확인

2026-11-25, "전" = `origin/command` 4c7a63fa21 빌드, "후" = 이 브랜치 빌드, 같은 작업 공간과 시험 개체(전의 실행으로 더럽혀진 정의를 그대로 후에서 엶).

| DB, 뷰 | 전 | 후(이어서 세 번 더 실행) |
|---|---|---|
| SQL Server `chr_v`(전의 실행으로 정의에 네 벌) | 1 → 4 | 1 → 1 → 1 → 1, 세 번째는 `USE`/`GO` 배치 뒤의 글을 `master` 창에서 실행 |
| SQL Server `chr_v3`(정의에 일곱 벌) | 4 → 7 | 1 → 1 → 1 → 1 |
| SQL Server `chr_vcr`(`\r\n` 두 벌), `chr_vu`(이름 줄 + 사용자 주석) | 2, 2 | 1, 1(사용자 주석 `-- my own note`는 남음) |
| Altibase 7.3, PostgreSQL 17, Oracle 1521, MariaDB 11 | 1 → 4 / 1 / 1 / 1 | 모두 1 |

- 실행마다 표지 값이 바뀌어(`v;v4` → `v;v7`) 매번 서버가 받았다. 후의 실행 뒤 서버 정의(`sys.sql_modules`)의 이름 줄은 한 벌이다(`chr_v`·`chr_v3`·`chr_vu` 1,
  실행하지 않은 `chr_vcr`는 2, 프로시저와 `chr_v0`은 0).
- 실행한 적 없는 개체의 DDL 보기 글은 전과 후가 바이트까지 같다: SQL Server·PostgreSQL·Oracle 1521·MariaDB의 테이블 `chr_t`와 뷰 `chr_v0`, 8개 모두(SHA-256 일치).
- CREATE 대상 창도 이름 줄 한 줄. Modify 글은 서버 정의 그대로(`USE` 배치 뒤 이름 줄 한 벌)다. SQL Server 프로시저의 DDL 글에는 전후 모두 이름 줄이 없다.
- 확인하지 않은 것: ShardSphere(카탈로그 원본 길, 코드로 판단), MySQL 8.4(MariaDB와 같은 `SHOW CREATE VIEW` 길), 다른 언어로 저장된 이름 줄.

### 이름 줄을 쓰지 않는 서버 (2026-12-20, 작업 586)

사용자 결정(2026-12-20, "빼기로 한다"): `CREATE` 앞 주석까지 개체 원본으로 두는 서버에서는 뷰 앞의 이름 줄을 쓰지 않는다. 한 번만 보이게 한 뒤에도
(위) 그 글을 실행하면 서버가 이름 줄 한 벌을 뷰 정의에 두었다(아래 "확인"의 전).

| 위치 | 내용 |
|---|---|
| `SQLDialect.isCommentBeforeCreateStored` (model) | 서버가 `CREATE` 앞 주석을 개체 원본에 두는지. 기본 `false` |
| `SQLServerDialectMssql` (ext.mssql) | `true`: SQL Server(같은 방언을 쓰는 Azure SQL·Babelfish·Fabric 연결 포함, 일반 공급자의 SQL Server 모델 포함) |
| `SQLServerDialectSybase` (ext.mssql) | `false`로 둠: Sybase는 확인하지 않았다. 전과 같은 글 |
| `AltibaseSQLDialect` (ext.altibase) | `true`: Altibase와 같은 방언을 쓰는 ShardSphere |
| `DBStructUtils.generateTableListDDL` (model) | 방언이 `true`면 뷰 앞에 이름 줄을 쓰지 않는다. 정의 맨 앞의 사본은 전처럼 모든 방언에서 뺀다(`withoutObjectNameComment`) |

- **방언의 성질로 나눈다.** 모델에는 방언 이름 검사가 없다. 다른 DB(PostgreSQL, MariaDB, MySQL, Oracle 등)의 글은 바이트까지 전과 같다.
- **전 빌드의 사본도 보이지 않는다.** 이 서버들에서는 이름 줄을 쓰지 않고 정의 맨 앞의 사본을 빼므로, 전 빌드의 글로 만든 뷰도 DDL 보기에 이름 줄이 없다.
  빼는 것은 맨 앞의, 이름 줄과 글자까지 같은 줄뿐이다. 사용자 주석(`-- my own note`)과 맨 앞이 아닌 곳의 같은 글은 남는다.
- **이 길을 지나는 명령:** DDL 탭, View DDL, Script as ▸ CREATE, Generate SQL ▸ DDL(개체 하나, 여러 개체), SQL Server 스키마 DDL(뷰를 이 길로 하나씩 씀,
  [mssql-schema-ddl.md](mssql-schema-ddl.md) "순서"), Agent의 DDL 도구(`MetadataTools`, 같은 생성기).
- **다른 이름 줄은 그대로.** 테이블의 이름 줄(`… definition`, 순환 참조의 `… foreign keys`)은 두 서버 모두 테이블 글을 저장하지 않아 둔다. 딸린 개체의
  이름 줄은 PostgreSQL만 쓴다. 프로시저·함수·트리거·시퀀스·시노님의 글과 Schema Compare 스크립트에는 전부터 이름 줄이 없다.
- **Modify와 Schema Compare는 서버 정의 그대로.** Modify(ALTER) 글은 저장하면 정의가 그 글로 바뀌므로, 보이지 않게 빼면 사용자가 보지 못한 채 서버
  정의가 바뀐다. 그래서 전 빌드가 저장한 사본을 그대로 보인다. Schema Compare도 개체의 정의(`getObjectDefinitionText`)를 그대로 비교하고 옮긴다.
- Altibase 계열의 `AltibaseMetaModel.withoutGeneratedHeader`는 그대로다(전 빌드가 남긴 이름 줄·경고 줄·패키지 머리 줄, [altibase.md](altibase.md) "뷰 DDL의 경고 줄").

#### 확인 (작업 586)

2026-12-20, SQL Server 2022, 앱 언어 영어. "전" = `origin/command` eb447b8326 빌드, "후" = 이 브랜치 빌드, 같은 작업 공간. 시험 DB `chr_586`(스키마 `chr_586s`:
테이블 `t1`, 뷰 `v1`, `v2`(v1을 읽음), `v_user`(사용자 주석 한 줄), `v_old`(이름 줄 두 벌과 사용자 주석이 저장된 정의), 함수·프로시저·트리거)와 빈 대상 DB
`chr_586b`. 글은 앱의 명령으로 쿼리 창에 열고, DB 이름만 `chr_586b`로 바꿔 그 창에서 실행했다. 줄 수는 다른 연결(sqlcmd)로 읽은 `sys.sql_modules`.

| 실행 | 전: 뷰 정의의 이름 줄 | 후 |
|---|---|---|
| 스키마 DDL(Generate SQL ▸ DDL, F5) | `v1`·`v2`·`v_user`·`v_old` 모두 1 | 모두 0 |
| 여러 개체 Generate SQL ▸ DDL(`t1`과 뷰 넷, 개체마다 고른 글을 F5) | 모두 1 | 모두 0 |
| 함수·프로시저·트리거(스키마 DDL) | 0 | 0 |

- 사용자 주석은 남는다: `v_user`는 `-- my own note`, `v_old`는 `-- my note after`로 시작한다(전후 같음).
- 후 빌드의 DDL 탭: 전 빌드의 글로 만든 `chr_586b`의 뷰(이름 줄 한 벌 저장)와 `v_old`(두 벌)에 이름 줄이 없고 사용자 주석은 있다. Modify 글은 저장된 한 벌을 그대로 보인다.
- 전과 후의 SQL Server 글(스키마 DDL, 여러 개체, 뷰 DDL 탭 셋, Agent DDL 도구)은 뷰 앞의 이름 줄과 그 뒤 빈 줄만 다르다.
- 전과 후가 바이트까지 같다(SHA-256): PostgreSQL 17의 뷰 DDL 탭·Agent DDL 도구 글, 여러 개체 Generate SQL, 스키마 DDL(기본, Full DDL), MariaDB 11의 뷰 DDL 탭·
  Agent DDL 도구 글·여러 개체 Generate SQL.
- 여러 개체 글은 개체 사이에 `GO`가 없어 SQL Server에서 글 전체를 F5로 실행하면 111로 실패했다. 작업 590에서 개체마다 배치를 나눴다
  ([table-list-ddl.md](table-list-ddl.md) "배치 구분자").
  Ctrl+Enter(커서의 문장)는 빈 줄 앞의 이름 줄을 보내지 않아 전에도 저장되지 않았다.
- 확인하지 않은 것: Altibase 계열(시험 VM에 Altibase 컨테이너가 없음, 코드로 판단: 방언이 `true`라 같은 길), Sybase·Babelfish·Fabric(서버 없음).

## SQL 생성 ▸ CALL의 SQL Server 글 (2026-12-02, 앱 변경 #215)

### 보고와 재현

앱 변경 #202에서 SQL Server 프로시저 둘 이상의 "SQL 생성 ▸ CALL" 글이 실행되지 않았다. `origin/command` a04d903820 빌드(사설 작업 공간·설정·데이터 폴더,
앱 안 시험 에이전트, 한국어 150 %, 자동 커밋, 시험 DB `chr_215_a`·`chr_215_b`)에서 F5로 다시 봤다.

| 고른 것 | 글 | F5 |
|---|---|---|
| 프로시저 하나(매개 변수 없음) | `USE [db]` / `DECLARE @return_value int` / `EXEC @return_value = [dbo].[p]` / `SELECT 'Return Value' = …` (`GO` 없음) | 성공 |
| 한 DB의 프로시저 둘, 두 DB의 프로시저 둘 | 위 글 두 벌, 사이에 `GO` 없음 | 134 `The variable name '@return_value' has already been declared` |
| OUTPUT 매개 변수가 있는 프로시저 | IN 매개 변수만 `@a = :_a`, OUTPUT은 빠짐 | 201 `expects parameter '@b', which was not supplied` |
| 스칼라 함수(`nvarchar` 반환) | `EXEC @return_value = [dbo].[f] @a = …` | 8114 `Error converting data type nvarchar to int` |
| 테이블 반환 함수 | 같은 `EXEC` | 2809 `… is a table valued function object` |

### 근본 원인

`SQLServerDialectBase.generateStoredProcedureCall`은 프로시저 하나의 글을 `GO` 없이 만들었다(upstream에서 `GO` 두 줄이 주석으로 막혀 있었음).
생성기(`SQLGenerator.run`)는 고른 루틴마다 이 메서드를 불러 글을 잇기만 하므로, 둘 이상이면 한 배치에 같은 변수 선언이 여럿 생겼다. 쿼리 창은 `GO`가 없는 글을
한 배치로 보낸다. 또 매개 변수는 IN만 썼고(`getMaxParameterLength`가 IN만 모음), 이 생성기는 함수에도 나오는데(`DBSProcedure`) 함수에도 `EXEC`를 썼다.

### 고친 것

같은 메서드가 SSMS "Execute Stored Procedure" 글처럼 루틴마다 `USE [db]` / `GO` 배치와 호출 배치를 만들고 호출 배치를 `GO`로 끝낸다. 그래서 루틴 여럿의 글은
배치마다 `@return_value`를 한 번 선언한다. 한 DB든 여러 DB든 같다(여러 DB 글은 전처럼 자기 세션 창에서 돎, #413 `openMovingScript`).

- 이름(2026-12-06, 앱 변경 265): DB·스키마·루틴 이름은 방언의 `quoteIdentifier`로 쓴다. SSMS처럼 늘 대괄호로 두르고 이름의 `]`는 `]]`로 겹친다.
  전에는 손으로 둘러 `]`가 든 이름이면 `USE`가 911, 호출이 102로 실패했다([model-fixes.md](model-fixes.md) "코드에서 본 작은 결함 세 가지").
- OUTPUT 매개 변수: 매개 변수마다 같은 이름의 변수를 선언형(`nvarchar(20)` 등 길이 포함)으로 선언하고 `@b = @b OUTPUT`으로 넘기며, 호출 뒤 `SELECT @b AS N'@b'`로 보인다.
  IN 매개 변수 줄(`:_a` 자리 표시와 주석)은 전과 같다.
- 함수: `EXEC` 대신 SSMS "Script Function as SELECT To"처럼 스칼라 함수는 `SELECT [dbo].[f](:_a) AS 'Return Value'`, 테이블 반환 함수는
  `SELECT * FROM [dbo].[f](:_a)`다(구분은 `isCallStatementTarget`, 실행 프로시저 대화상자 `ProcedureCallScript`와 같음).
- 다른 방언(코드와 앱에서 확인, 바꾸지 않음): PostgreSQL·Oracle은 루틴마다 `CALL …;` 한 문장이라 둘을 함께 실행해도 된다. MySQL/MariaDB는 루틴마다
  `{ CALL … }`이고 사이에 구분자가 없어 둘이 한 문장으로 보내져 드라이버 오류(`Invalid escape sequence`)다. 원인이 다르고 다른 번들이라 보고만 했다.
  이 변경 밖에서 2026-12-03(#228)에 고쳤다(아래 "SQL 생성 ▸ CALL의 MySQL·MariaDB 글").

### 확인

2026-12-02, "전" = `origin/command` a04d903820 빌드, "후" = 이 브랜치 빌드, 같은 작업 공간·시험 개체. IN 자리 표시(`:_a`, `:_c`)는 F5의 매개 변수 바인딩 창
(후에도 `_a`·`_c`만 묻고 OUTPUT은 묻지 않음)을 취소하고 글에서 값으로 바꿔 실행했다.

| 고른 것 | 전 | 후 |
|---|---|---|
| 프로시저 하나(매개 변수 없음) | 성공 | 성공(결과 `1`, Return Value `0`) |
| 한 DB의 프로시저 둘(`p0`, OUTPUT만 있는 `p3`) | 134 | 성공(`1`/`0`, `@b` `42`/`7`) |
| 두 DB의 프로시저 둘 | 134 | 성공, 창 DB `chr_215_b`, 주 세션은 `chr_215_a` 그대로 |
| OUTPUT만 있는 프로시저, IN·OUTPUT이 섞인 프로시저 | 201 | 성공(`@b` `42`/`7`, `@b` `x1`/`3`) |
| 스칼라 함수, 테이블 반환 함수 | 8114, 2809 | 성공(`f1`, `n` `1`) |
| A의 `p1`·`p3`와 B의 `p2` 셋 | — | 성공, 결과 6개 |
| 연결 새로 고침 뒤, 연결 끊기·다시 연결(주 세션 함께 쓰기 `NEVER`) 뒤 두 DB | — | 성공. `NEVER`에서는 창이 자기 세션(54, `chr_215_b`)에서 돌고 주 세션은 `chr_215_a` |

- 확인하지 않은 것: Sybase(같은 방언 바탕 클래스, 코드로 판단), MySQL 8.4(MariaDB와 같은 방언), `]`가 든 DB·프로시저 이름(글은 전처럼 `[이름]`을 그대로 씀).

## SQL Server 뷰의 CREATE 글 (2026-12-02, 앱 변경 #219)

### 보고와 재현

앱 변경 #211에서 SQL Server 뷰의 "스크립팅 ▸ CREATE 대상"이 `ALTER VIEW`를 보였다(SSMS "Script View as ▸ CREATE To"는 `CREATE VIEW`).
`origin/command` a04d903820 빌드(사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, 한국어 150 %, 시험 DB `chr_219_a`·`chr_219_b`)에서 확인했다.

| 명령 | 뷰 | 프로시저·함수·트리거 |
|---|---|---|
| 스크립팅 ▸ CREATE 대상, DDL 보기(같은 생성기), SQL 생성 ▸ DDL | **`ALTER VIEW`** | `CREATE …` |
| 스크립팅 ▸ ALTER 대상, 수정 | `ALTER VIEW` | `ALTER …` |
| 스키마 비교(원본에만 있는 뷰) | **`ALTER VIEW`** | `CREATE …` |

- 뷰를 지운 뒤 CREATE 대상 글을 실행하면 208 `Invalid object name 'dbo.chr_219_v'`.
- 스키마 비교 `chr_219_a.dbo` → 빈 `chr_219_b.dbo` 스크립트는 표·트리거를 만든 뒤 `ALTER VIEW`에서 208로 멈춰 프로시저·함수도 만들지 않았다.
  두 곳 다 뷰가 있으나 다르면 스크립트가 뷰를 지운 뒤 같은 `ALTER VIEW`를 쓰므로(`SchemaScriptGenerator.replaceDefinition`) 대상의 뷰를 잃는다(코드로 판단, 전 빌드에서는 실행하지 않음).

### 근본 원인

`SQLServerView.getObjectDefinitionText`가 서버의 정의(`sys.sql_modules`, `CREATE VIEW …`)를 읽자마자 `SQLServerUtils.changeCreateToAlterDDL`로 `ALTER VIEW`
(jTDS 등 SQL Server 2016 이상의 다른 드라이버는 `CREATE OR ALTER VIEW`)로 바꿔 두었다(upstream 그대로, SWT 소스 탭에서 저장하던 글). 이 정의 글은 DDL 보기·
CREATE 대상·SQL 생성 ▸ DDL·스키마 비교가 만들기 글로 쓰고, 수정·ALTER 대상은 객체 관리자(`SQLServerViewManager`의 "Alter view")가 같은 함수로 다시
`ALTER`로 바꾼다. 프로시저·함수·트리거는 정의 글이 `CREATE`이고 관리자만 바꾸므로 같은 혼동이 없다(`SQLServerProcedure`·`SQLServerTriggerBase`).

### 고친 것

`SQLServerView.getObjectDefinitionText`는 서버의 `CREATE VIEW`를 그대로 둔다. `ALTER`는 수정·ALTER 대상이 지나는 관리자 길(`SQLServerViewManager`)이
전처럼 만든다. 새 선택 사항이나 길은 더하지 않았다: 만들기와 바꾸기는 이미 관리자의 동작(`CREATE`/`ALTER`)으로 나뉘어 있고, 프로시저·트리거와 같은 나눔이다.
모델에서 새로 만드는 뷰(저장되지 않은 객체)의 기본 글(`CREATE OR ALTER`/`ALTER VIEW … AS`)은 그대로다(Swing의 새 뷰는 `SourceScripts` 틀을 씀).

### 확인

2026-12-02, "전" = `origin/command` a04d903820 빌드, "후" = 이 브랜치 빌드(`origin/command` ea2465d615 바탕), 같은 작업 공간·시험 개체. 후는 연결을
주 세션 함께 쓰기(`NEVER`)로 둔 채였다(글은 세션 설정과 무관).

| 확인 | 전 | 후 |
|---|---|---|
| 뷰 CREATE 대상, SQL 생성 ▸ DDL | `ALTER VIEW` | `CREATE VIEW`(나머지 글은 같음) |
| 뷰 ALTER 대상, 수정 | `ALTER VIEW` | 전과 바이트까지 같음 |
| 프로시저·함수·트리거 CREATE·ALTER 대상 | `CREATE`/`ALTER` | 전과 바이트까지 같음 |
| 뷰를 지운 뒤 CREATE 대상 글 F5 | 208 | 성공, 뷰가 다시 생김(`sys.sql_modules`) |
| 수정 글에 열을 더해 F5 | (같은 글 F5 성공) | 성공, 서버 정의에 그 열(`chr_219_mark`) |
| 스키마 비교, 대상에 없는 뷰 | `ALTER VIEW`에서 208, 뒤 문장 실행 안 됨 | `CREATE VIEW`, 다섯 객체 모두 생김 |
| 스키마 비교, 두 곳의 뷰가 다름 | (실행하지 않음) | `DROP VIEW` + `CREATE VIEW` 성공(위험한 문 확인에서 실행) |
| 연결 새로 고침 뒤, 다시 연결 뒤 | — | CREATE 대상 `CREATE VIEW`, 수정 `ALTER VIEW`(F5 성공) |

- 확인하지 않은 것: jTDS 드라이버(전에는 `CREATE OR ALTER VIEW`, 코드로 판단), Babelfish·Azure SQL, ShardSphere 등 다른 드라이버의 뷰(이 클래스가 아님).

## PostgreSQL 데이터베이스 이름 바꾸기 (2026-12-02, 앱 변경 #227)

### 문제와 원인

- PostgreSQL은 접속해 있는 DB의 이름을 바꾸지 못하고(`current database cannot be renamed`, SQLSTATE 0A000), 그 DB에 다른 세션이 있어도 거절한다
  (`database "…" is being accessed by other users`, 55006).
- "모든 데이터베이스 보기"를 켠 연결에서 기본 DB가 아닌 DB는 자기 세션(Main·Metadata, 그 DB에서 연 쿼리 창의 세션)을 가진다(`PostgreDatabase`, `DBSInstance`).
  이름 바꾸기는 객체의 기본 실행 문맥(`DBUtils.getDefaultContext(object)`)으로 명령 묶음을 만들었으므로 실행이 그 DB의 Main 세션에서 돌았다.
  "쿼리 창에서 열기" 창도 그 DB에서 열렸다. 두 길 모두 0A000으로 실패했다. 삭제의 같은 원인은 앱 변경 #216이 고쳤다([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)
  "지우는 DB·스키마의 미리 보기 창").
- 문맥만 옮기면 55006이 남는다: 탐색기에서 DB 노드를 고르면 속성 읽기(`PropertiesPanel.showNode` → 소유자 속성 `PostgreDatabase.getDBA` →
  `checkInstanceConnection`)가 그 DB의 Main·Metadata 세션을 연다. 이름 바꾸기는 노드를 골라야 하므로 늘 그 두 세션이 있다.

### 고친 것

- `ExplorerObjectCommands.getChangeContextObject`(#216의 `getDropContextObject`를 이름만 바꿔 삭제와 함께 씀): 기본 DB가 아닌 `DBSInstance`(PostgreSQL DB)의
  삭제·이름 바꾸기는 부모(데이터 원본)의 문맥, 곧 연결의 기본 DB의 Main 세션에서 한다. 새 DB를 만드는 문맥(`NewObjectCommands`)과 같다.
- `getWindowPlace`: 그런 DB의 이름 바꾸기의 "쿼리 창에서 열기" 창도 연결의 기본 DB에서 연다(삭제와 같은 규칙).
- `PostgreDatabaseManager.RenameDatabaseAction`(`ext.postgresql`): `ALTER DATABASE … RENAME` 바로 전에 그 DB의 Chromite 세션을 모두 닫는다(`database.shutdown`:
  Main·Metadata·그 DB에서 연 쿼리 창의 세션). 삭제의 `DeleteDatabaseAction`과 같은 자리다. 문장이 그 DB의 세션에서 돌 때(연결의 기본 DB)는 닫지 않는다:
  문장이 돌 세션을 닫게 되기 때문이다. 다른 사용자의 세션은 건드리지 않는다. 그런 세션이 있으면 서버의 55006이 전처럼 오류 창에 나온다.
- 열린 트랜잭션: 미리 보기의 "실행"은 전부터 그 연결의 모든 세션(그 DB의 세션 포함)의 열린 트랜잭션을 커밋 / 롤백 / 취소로 묻는다
  (`ExitTransactionCheck.confirmObjectChange`). 취소하면 아무것도 하지 않고 트랜잭션도 그대로다. 그래서 세션을 닫는 것이 트랜잭션을 몰래 끝내지 않는다.
- 닫힌 쿼리 창은 다음 실행 때 자기 세션을 바뀐 이름의 DB에서 다시 연다.

### 남은 것

- "쿼리 창에서 열기" 창의 실행은 세션을 닫지 않는다: 창의 글은 모델의 동작이 아니라 그냥 SQL이다. 노드를 고른 뒤 창에서 실행하면 이름 바꾸기도 삭제도(#216의 남은 경우)
  55006이다. 고칠 길과 그 결정은 [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "지우는 DB·스키마의 미리 보기 창"의 "남은 것"에 있다.
- 연결의 기본 DB는 이름을 바꿀 다른 세션이 없어 전과 같이 0A000이다.
- ~~수동 커밋 연결에서 문장이 실패하면(기본 DB의 0A000 등) 주 세션의 트랜잭션이 중단된 채 열려 남는다.~~ 2026-12-05(앱 변경 #230) 다시 보니 서버의 세션은
  모델이 롤백해 중단된 트랜잭션이 남지 않았고, 기록되지 않은 그 롤백 때문에 앱의 표시만 중단된 트랜잭션을 보였다. 이제 그 롤백을 기록해 표시도 트랜잭션 없음이다
  ([transactions.md](transactions.md) "실패한 개체 저장의 트랜잭션").

### 다른 DB

- SQL Server: DB는 자기 세션을 갖지 않아 바뀐 것이 없다. 실행(`ALTER DATABASE … MODIFY NAME`)은 주 세션에서, 창은 그 DB의 자기 세션에서 돌고 둘 다 성공한다.
- MariaDB: 객체 관리자가 이름 바꾸기를 거절한다("MySQL에서는 데이터베이스 이름을 직접 바꾸는 기능이 아직 구현되지 않았습니다…", 문장 없음). 바뀐 것이 없다.

### 확인 (전 = `origin/command` 282d1c5323 빌드, 후 = 이 브랜치(341eda3263 위) 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 한국어·150 %)

시험 VM PostgreSQL 17, 연결의 기본 DB `chr_227_a`, "모든 데이터베이스 보기", 후의 연결은 수동 커밋. 모든 경우 DB 노드를 탐색기에서 골라서(그 DB의 세션 2개가 열린 채) 했다.

| 경우 | 전 | 후 |
|---|---|---|
| 실행 | 0A000 (그 DB의 세션에서 돎) | 성공. 세션을 닫고 기본 DB에서 `ALTER`, 탐색기 이름 바뀜 |
| "쿼리 창에서 열기" 창 실행 | 0A000 (창이 그 DB에서 열림) | 55006 (창은 기본 DB, 그 DB의 Chromite 세션 2개) |
| 그 DB의 쿼리 창에 커밋 안 한 `INSERT`, 실행 ▸ 커밋 | — | 행 커밋(1행), 이름 바뀜, 창 세션 닫힘, 창의 다음 실행은 새 이름의 DB에서 |
| 같음, 롤백 | — | 행 없음(0행), 이름 바뀜 |
| 같음, 취소 | — | 이름 그대로, 트랜잭션 그대로(`idle in transaction`), 세션 그대로 |
| 연결의 기본 DB 실행 | 0A000 | 0A000 (주 세션은 닫지 않음) |
| DB 삭제 실행(#216) | — | 성공 |
| DB 삭제 "쿼리 창에서 열기" 창 실행(#216의 남은 경우, 자동 커밋 연결) | 55006 | 55006 (같음) |
| SQL Server 실행·창 | 성공 | 성공 (같음) |
| MariaDB | 관리자가 거절 | 관리자가 거절 (같음) |

- 앱의 세션은 시험 DB `chr_227_*`에만 열렸다(앱 안 문맥 목록). 시험 트랜잭션은 모두 명시적으로 끝냈다. 시험 DB는 끝에 지웠다(카탈로그 조회 0건).
- 수동 커밋 창에서 `DROP DATABASE`는 PostgreSQL이 트랜잭션 블록 안이라 거절한다(25001). 그래서 #216의 창 경우는 자동 커밋 연결로 확인했다.
- 회귀 테스트는 실행하지 않았다.

## SQL 생성 ▸ CALL의 MySQL·MariaDB 글 (2026-12-03, 앱 변경 #228)

### 보고와 재현

앱 변경 #215에서 MariaDB/MySQL 루틴 둘 이상의 "SQL 생성 ▸ CALL" 글이 실행되지 않는다고 보고만 했다. `origin/command` 11b17c1e7c 빌드(사설 작업 공간·설정·데이터 폴더,
앱 안 시험 에이전트, 한국어 150 %, 자동 커밋, 시험 VM MariaDB 11.8(3306)·MySQL 8.4(3307), 시험 DB `chr_228_a`·`chr_228_b`)에서 F5로 다시 봤다.
루틴은 `chr_228_a`의 `p0()`, `p1(IN a INT, OUT b INT)`, `p2(INOUT c VARCHAR(20))`, `f0()`, `f1(a INT)`와 `chr_228_b`의 `p3()`다.

| 고른 것 | 글 | F5 (MariaDB / MySQL) |
|---|---|---|
| 프로시저 하나(`p0`) | `{ CALL chr_228_a.chr_228_p0() }` | 성공 / 성공 |
| 두 DB의 프로시저 둘(`a.p0`, `b.p3`) | 위 꼴 두 줄, 사이에 빈 줄만 | 1064 `near 'CALL chr_228_b.chr_228_p3()'` / 같은 1064 |
| 프로시저 + 함수(`p0`, `f0`) | `SELECT chr_228_a.chr_228_f0();` 다음 `{ CALL … p0() }` | 성공 / 성공(함수가 먼저 나오고 그 줄에 `;`가 있어서) |
| 프로시저 셋(`a.p0`, `a.p1`, `b.p3`), `:a`는 값으로 바꿈 | `{ CALL … }` 세 줄 | 한 문장으로 `Invalid escape sequence` / 재지 않음(두 DB 둘과 같은 원인) |
| `f1`·`p1`·`p2`(IN·OUT·INOUT), `:a`는 값으로 바꿈 | `SELECT …f1(5);` 다음 `{ CALL …p1(6, ?) }`, `{ CALL …p2(?) }` | 함수만 성공, 나머지 둘이 한 문장으로 `Invalid escape sequence` / `No value specified for parameter 2` |

Ctrl+Enter(커서의 문장 실행)는 전에도 줄마다 성공했다(빈 줄이 문장을 나눔). 실패는 스크립트 실행(F5)에서다: 쿼리 창의 분리기(`split`)가 위 두 DB 글을
문장 하나로 돌려준다.

### 근본 원인

`AbstractSQLDialect.generateStoredProcedureCall`은 괄호(JDBC escape)를 쓰는 호출을 `{ CALL … }`으로 끝내고 문장 구분자를 붙이지 않는다. 괄호가 아닌 호출(함수의
`SELECT f(…)`)에만 `;`를 붙인다. 괄호는 `MySQLDialect.useBracketsForExec`가 프로시저에만 켠다(이 메서드를 켜는 방언은 MySQL 계열뿐이다). 생성기(`SQLGenerator.run`)는
고른 루틴마다 이 메서드를 불러 글을 잇기만 하므로, 프로시저 뒤에 다른 루틴이 오면 다음 `;`까지 한 문장이 된다. 하나만 고르면 글 끝이 문장 끝이라 드러나지 않았다.

### 고친 것

`MySQLDialect.generateStoredProcedureCall`이 바탕 메서드의 글 뒤, 프로시저의 `{ CALL … }` 닫는 괄호 바로 뒤에 `;`를 둔다(함수 줄과 같은 꼴). `model` 번들은 바꾸지 않았다.

- 루틴마다 글이 `;`로 끝나므로 F5가 루틴마다 한 문장씩 보낸다. 서버로 가는 문장은 전과 같다(쿼리 창이 구분자를 떼고 보냄, Query Manager의 `{ CALL chr_228_a.chr_228_p0() }`).
- 하나만 고른 글은 끝에 `;` 한 글자만 늘었다(`{ CALL chr_228_a.chr_228_p0() };`). 실행되는 문장과 결과는 전과 같다.
- 함수 줄, `:a` 자리 표시, OUT·INOUT의 `?`는 바꾸지 않았다.
- SQL 생성 ▸ CALL은 탐색기에서 글을 바로 새 쿼리 창에 연다(`ExplorerObjectCommands.generateSql`). 실행 프로시저 대화상자의 "쿼리 창에서 열기"는 다른 생성기(`ProcedureCallScript`)라
  이 변경과 관계없다.

### 확인

2026-12-03, "전" = `origin/command` 11b17c1e7c 빌드, "후" = 이 브랜치 빌드, 같은 시험 개체. 매개 변수 바인딩 창은 취소하고 글에서 `:a`를 값으로 바꿔 실행했다.

| 고른 것 | 전 (MariaDB / MySQL) | 후 (MariaDB / MySQL) |
|---|---|---|
| 프로시저 하나(`p0`) | 성공 / 성공 | 성공 / 성공(보내는 문장 같음) |
| 두 DB의 프로시저 둘 | 1064 / 1064 | 성공(결과 `1`, `b`) / 성공. 분리기가 문장 2개를 돌려줌 |
| 두 DB의 프로시저 둘, Ctrl+Enter 줄마다 | 성공 / 성공 | 성공 / 성공 |
| 프로시저 + 함수 | 성공 / 성공 | 성공 / 성공 |
| 프로시저 셋(`a.p0`, `a.p1`, `b.p3`) | 한 문장으로 실패 / 재지 않음 | `p0` 성공, `p1` 07004(아래)에서 실행 멈춤 / 셋 다 성공(`1`, `12`, `b`) |
| `f1`·`p1`·`p2` | 함수만 성공 / 함수만 성공 | `f1` 성공, `p1` 07004, 실행 멈춤 / 셋 다 성공(`6`, `12`, `NULL`) |
| `p1` 하나(IN·OUT), `p2` 하나(INOUT) | 07004, 성공 / 성공(`10`), 성공 | 같음 |
| 연결 새로 고침 뒤, 연결 끊기·다시 연결 뒤 두 DB 프로시저 | — | 성공 / 성공 |

- MariaDB에서 OUT 매개 변수가 있는 프로시저(`p1`)는 하나만 골라도 전부터 `Parameter at position 1 is not set`(07004)으로 실패한다. 이 변경 전후가 같고, 원인은
  호출문의 OUT 바인딩(`model.jdbc` `JDBCCallableStatementImpl`)으로 보이나 확인하지 않았다. 범위 밖이라 보고만 했다. MySQL은 같은 글이 성공한다.
- 확인하지 않은 것: TiDB(`MySQLDialect`를 물려받음, 코드로 판단), 사용자가 바꾼 스크립트 구분자(`DELIMITER`)가 있는 창.
- 시험 DB는 끝에 지웠다(카탈로그 조회 0건). 회귀 테스트는 실행하지 않았다.

## 열 순서 바꾸기 (2026-12-15, 앱 변경 368·426)

### 목적

MySQL·MariaDB·Firebird 표의 열을 개체 탐색기에서 맨 위, 한 칸 위, 한 칸 아래, 맨 아래로 옮긴다. 한 표의 여러 열을 함께 옮길 수 있다.
SWT의 `NavigatorHandlerObjectMove`(맨 위·위·아래·맨 아래)를 옮긴 것이다.

### SWT에 있던 것 (근거, 커밋 `263b8ddb45`)

- 명령 네 개: Move to top, Move up, Move down, Move to bottom(`com.seizia.chromite.core.object.move.*`, `ui.navigator` 번들의 `plugin.xml`).
  단축키는 없었다. 탐색기 메뉴의 Move up·Move down 항목은 `core` 번들 `plugin.xml`에서 주석 처리되어 있었고, 네 명령은 객체 편집기의 목록
  (`ItemListControl`) 도구 막대에만 나왔다(그 종류의 관리자가 순서 바꾸기를 할 때).
- 켜짐: 하나 이상 골랐고, 고른 노드 모두가 맨 위로·위로는 `canMoveUp`(순번 > 관리자의 최소), 아래로·맨 아래로는 `canMoveDown`(순번 < 최대).
  고른 것이 여러 표에 걸치는지는 보지 않았다.
- 실행(`NavigatorHandlerObjectMove`): 고른 노드를 이어진 덩어리로 나누고, 아래쪽 이동은 덩어리를 거꾸로 돌며 노드마다 따로 명령을 만들고
  미리 보기를 띄우고 저장했다. 새 위치는 맨 위로 `순번 − 첫 고른 순번 + 1`, 위로 `순번 − 1`, 아래로 `순번 + 덩어리 크기`,
  맨 아래로 `순번 + 최대 − 끝 고른 순번 + 덩어리 크기 − 1`.
- SWT에서 깨져 있던 것(따르지 않음): 떨어진 열을 맨 위·맨 아래로 옮기면 모이지 않았다(열 a, b, c, d, e에서 b, d 맨 위로 → b, a, d, c, e).
  모든 노드가 끝이 아니어야 켜져서 맨 위 열과 다른 열을 함께 고르면 맨 위로 이동도 꺼졌다. 원자적 문맥인데 MySQL·Firebird 관리자가 문장을 열 자신의 옛 순번으로
  만들어(아래 "문장은 걸음 뒤의 순서에서") 한 칸 이동도 순서가 바뀌지 않았고, 열마다 미리 보기가 따로 떴다.

### 화면

- 오른쪽 클릭 메뉴의 Rename 다음에 Move to Top·Move Up·Move Down·Move to Bottom(맨 위로 이동·위로 이동·아래로 이동·맨 아래로 이동),
  SWT의 순서. Object Details 목록 탭의 메뉴도 같은 메뉴라 함께 생긴다. 단축키는 없다(SWT도 없었다).
- 고른 것에 순서 있는 개체(`DBPOrderedObject`)이고 그 종류의 관리자가 `DBEObjectReorderer`인 노드(MySQL·MariaDB 열, Firebird 열)가 있을 때 보인다.
  표, 인덱스 등만 고르면 보이지 않는다.
- 켜짐: 고른 노드가 모두 같은 부모 노드(한 표의 Columns 폴더) 아래의 같은 종류이고, 관리자가 모두를 편집하고(`DBEObjectEditor.canEditObject`,
  뷰의 열은 아님), 모두 관리자의 최소·최대 순번이 다르고, 명령이 순서를 바꿀 때.
  그래서 여러 표의 열, 열과 표를 섞어 고르면 네 항목 모두 꺼진다. 고른 열이 이미 맨 위(맨 아래)에 모여 있으면 맨 위로·위로(아래로·맨 아래로)가 꺼진다.
- 옮긴 뒤의 순서(`getMovedOrder`): 맨 위로·맨 아래로는 고른 열을 그 끝에 모은다. 위로·아래로는 고른 열이 이어진 덩어리마다 한 칸 옮긴다
  (덩어리 앞·뒤의 열이 덩어리를 건너감). 이미 끝에 닿은 덩어리는 그대로다. 고른 열끼리, 고르지 않은 열끼리의 순서는 그대로다.
- 실행 흐름은 이름 바꾸기와 같다: 읽기 전용·메타데이터 변경 제한 알림(제목은 명령의 이름), 스크립트 미리 보기 하나(옮기는 열마다 문장 하나,
  복사·쿼리 창에서 열기·실행·취소), 실행 전 열린 트랜잭션 질문(커밋·롤백·취소). 암묵적으로 커밋하거나 롤백하지 않는다.
- 실행하면 트리가 새 순서로 다시 그려지고 고른 열이 선택된 채 남는다.

### 구조

| 위치 | 역할 |
|---|---|
| `ExplorerObjectCommands.appliesMove` / `getMoveSiblings` / `getSiblings` | 메뉴에 보임, 함께 옮길 수 있는지와 형제 순서 |
| `ExplorerObjectCommands.getMovedOrder` / `getMoveSteps` / `move` | 옮긴 뒤 순서, 열 하나씩의 걸음, 변경 실행(`runChange`, 걸음마다 원자적 명령 문맥) |
| `ExplorerObjectCommands.getReorderer` | 개체 종류의 관리자가 `DBEObjectReorderer`이면 돌려줌 |
| `ObjectExplorerPanel` | 메뉴에 네 항목(`getMoveActions`)을 둠 |
| `MySQLTableColumnManager.addObjectReorderActions` | `ALTER TABLE … CHANGE 열 <선언> FIRST|AFTER 열`, 앞 열은 명령의 형제 목록에서 |
| `FireBirdTableColumnManager.addObjectReorderActions` | `ALTER TABLE … ALTER COLUMN 열 POSITION n`, n은 명령의 형제 목록에서의 자리 |
| `NavigatorMessages` `navigator_move_*` | 이름, 툴팁, 실패 알림 |

### 설계 결정

- **원자적 명령 문맥.** 다른 개체 변경과 같이 `createCommandContext`(원자적)를 쓴다. 원자적 문맥은 저장 뒤에 반영기를 돌리므로 미리 보기에서 취소하면
  모델과 트리가 그대로다. 비원자적 문맥은 명령을 넣을 때 형제의 순번까지 바꾸는데, 반영기의 되돌리기는 옮긴 개체의 순번만 되돌린다.
- **열 하나씩의 걸음.** 여러 열의 이동을 열 하나의 이동(걸음)으로 차례로 나눈다(`getMoveSteps`). 위쪽 이동(맨 위로·위로)은 위의 고른 열부터,
  아래쪽 이동은 아래의 고른 열부터, 각 열을 옮긴 뒤의 자리로 바로 옮기고 자리가 그대로인 열은 건너뛴다. 이 차례에서는 한 걸음이 아직 옮기지 않은
  고른 열을 밀지 않는다. 그래서 저장 뒤 반영기(`SQLObjectEditor.ReorderObjectReflector`: 명령을 만들 때 읽은 옛 순번과 새 순번 사이의 형제를 한 칸 민다)가
  걸음마다 맞다. 걸음마다 자리를 내주는 열의 순번을 새 순번으로 넘기고, 앞 걸음들이 반영기로 바꿀 순번을 따라가며 센다. 그래서 열을 지운 뒤 순번에
  빈 자리가 있어도(예: 1, 2, 3, 5) 그 열과 맞바뀐다.
- **문장은 걸음 뒤의 순서에서.** 원자적 문맥에서는 문장을 만들 때(미리 보기와 실행 모두) 모델의 순번이 아직 옛 값이라, 앞 걸음이 옮긴 열을 모델의 순번으로는
  찾을 수 없다. 그래서 걸음마다 관리자에 그 걸음 뒤의 형제 순서를 넘기고(`setObjectOrdinalPosition`의 형제 목록), 관리자는 문장을 그 순서에서 만든다:
  MySQL·MariaDB는 바로 앞 열(`AFTER`, 맨 앞이면 `FIRST`), Firebird는 1부터 센 자리(`POSITION n`). 이 두 관리자를 부르는 곳은 개체 탐색기뿐이다.
  예: 열 a, b, c, d, e에서 b, d 맨 위로 → `b FIRST`, `d AFTER b`(b, d, a, c, e). 맨 아래로 → `d AFTER e`, `b AFTER e`(a, c, e, b, d).
  Firebird는 각각 `POSITION 1`, `POSITION 2`와 `POSITION 5`, `POSITION 4`.
- **걸음마다 따로 묶음.** 걸음마다 원자적 명령 문맥 하나(`Change`)라, 실패하면 오류 창이 실패한 열을 말하고 남은 걸음은 버린다. MySQL·MariaDB는 DDL을
  바로 커밋하므로(미리 보기 머리글에 적힘) 앞 걸음은 남는다. 여러 개체 삭제와 같다. 한 문장(`ALTER TABLE`)은 실패하면 표가 그대로다.
- **SWT의 맨 위·맨 아래 계산을 따르지 않음.** 떨어진 열이 끝에 모이지 않았기 때문이다(위 "SWT에 있던 것"). 켜짐도 고른 열 각각이 아니라 명령이
  순서를 바꾸는지로 본다: 맨 위 열과 셋째 열을 고르면 위로·맨 위로가 셋째 열만 옮긴다.
- **MySQL·MariaDB의 문장 순서.** 각 문장은 그 열의 정의를 다시 쓴다(`CHANGE 열 열 <선언>`). 고르지 않은 열은 문장에 나오지 않는다.

### 생성 열

MySQL·MariaDB 생성 열도 옮긴다. 2026-12-27 전에는 순서 문장의 열 선언이 생성 열을 바르게 쓰지 못해 막아 두었다([mysql-generated-columns.md](mysql-generated-columns.md)).

### 남은 것

- Firebird는 서버가 없어 코드로만 확인했다(위 "문장은 걸음 뒤의 순서에서"의 `POSITION n`).
- MySQL 8.4에서 옮긴 문자열 열의 `SHOW CREATE TABLE`에 `CHARACTER SET utf8mb4`가 새로 적힌다. 문장이 문자 집합을 밝혀 쓰기 때문이고
  (손으로 같은 `CHANGE`를 써도 같음), `information_schema.COLUMNS`의 문자 집합·정렬은 그대로다. MariaDB 11.8은 바뀌지 않는다.

### 확인 (2026-12-16, 앱 변경 426)

이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·한국어·밝은 테마·150 %. MariaDB 11.8과 MySQL 8.4의 시험 DB(끝에 지움).
MySQL 8.4는 앱에 든 MariaDB 드라이버로 연결했다(MySQL 8 드라이버 파일이 없고 내려받지 않음). 열 순서는 다른 연결에서 `information_schema.COLUMNS`로 읽었다.
Firebird는 확인하지 않았다(서버 없음).

| 확인 | 결과 |
|---|---|
| 메뉴 | Rename 다음에 네 항목. 첫 열: 맨 위로·위로 꺼짐, 첫 두 열: 같음, 마지막 열: 아래로·맨 아래로 꺼짐, 첫 열과 넷째 열: 네 항목 켜짐. 영어·한국어 이름과 툴팁 |
| 꺼짐 | 두 표의 열, 열과 표, 생성 열과 보통 열, 뷰의 열: 네 항목 모두 꺼짐. 표만 고르면 없음 |
| 맨 위로·맨 아래로(하나) | 미리 보기 문장 하나(`FIRST`, `AFTER` 마지막 열), 모델·트리·DB 순서가 같음 |
| 여러 열(MariaDB) | 떨어진 두 열 위로·아래로, 두 열 맨 위로·맨 아래로: 고른 열 순서 지킴, 이미 끝에 닿은 열은 그대로. 모델·트리·DB 순서가 같음 |
| 여러 열(MySQL) | 세 열 맨 아래로, 두 열 맨 위로(첫 열이 이미 맨 위라 문장 하나), 두 열 위로·아래로. 모델·트리·DB 순서가 같음 |
| 열 속성 | 옮기기 전과 뒤의 `SHOW CREATE TABLE` 열 정의(순서 빼고): MariaDB 같음, MySQL은 위 "남은 것"의 `CHARACTER SET` 표기만 다름. 자동 증가, NULL, 기본값, 주석, ON UPDATE, ENUM, 생성 열의 식, 데이터 그대로 |
| 미리 보기에서 취소 | 모델·DB 순서 그대로 |
| 열린 트랜잭션 | 수동 커밋 쿼리 창의 UPDATE를 둔 채 두 열 맨 위로: 커밋하지 않은 트랜잭션 질문, 롤백을 고르면 UPDATE가 되돌려지고 순서만 바뀜 |
| 읽기 전용 연결 | 제한 알림(제목 Move to Bottom), 아무것도 실행하지 않음 |
| 실패 | 다른 연결에서 앞 열이 될 열을 지운 뒤: 한 열(MariaDB)과 첫 문장이 실패하는 두 열(MariaDB, MySQL)은 표가 그대로. 둘째 문장이 실패하는 두 열(MariaDB)은 첫 열만 옮겨짐(DDL이 바로 커밋됨), 오류 창이 실패한 열을 말함 |

회귀 테스트는 실행하지 않았다.

### 확인 (2026-12-15, 앱 변경 368)

이 브랜치 빌드, MariaDB 11.8의 시험 DB(끝에 지움). 열 순서는 다른 연결에서 `information_schema.COLUMNS`로 읽었다.
MySQL은 확인하지 않았다: 시험 빌드에 MySQL 8 드라이버 파일이 없어 연결이 내려받기를 물었다. 문장은 MariaDB와 같은 `MySQLTableColumnManager`가 만든다.

| 확인 | 결과 |
|---|---|
| 메뉴(첫·마지막 열, 표, 뷰의 열) | 첫 열 위로 꺼짐, 마지막 열 아래로 꺼짐, 표에는 없음, 뷰의 열은 둘 다 꺼짐. 영어·한국어, 밝은·어두운 테마 |
| 미리 보기에서 취소 | 모델·트리·DB 순서 그대로 |
| 열을 지워 순번에 빈 자리가 생긴 뒤 위로 이동 | `AFTER` 이웃의 앞 열, DB 순서 바뀜 |
| AUTO_INCREMENT 기본 키, latin1·따옴표 기본값·주석, ON UPDATE 타임스탬프, ENUM, 한글 주석 열을 위·아래로 | 형식, NULL, 기본값, 주석, 자동 증가, 문자 집합·정렬, 데이터 모두 그대로 |
| 수동 커밋 쿼리 창에 UPDATE를 열어 둔 채 이동 | 커밋하지 않은 트랜잭션 질문, 롤백을 고르면 UPDATE가 되돌려지고 순서만 바뀜 |
| 읽기 전용 연결 | 제한 알림, 제목은 명령의 이름(Move Down / 아래로 이동, Rename Column / 열 이름 바꾸기), 아무것도 실행하지 않음 |
| 생성 열(STORED·VIRTUAL)의 메뉴 | 위로·아래로 이동 둘 다 꺼짐(영어 밝은, 한국어 어두운) |
| 보통 열을 생성 열 너머로(`note` 위로 VIRTUAL 너머, `amount` 아래로 STORED 너머) | 그 열의 `CHANGE`만 나감, `SHOW CREATE TABLE`에서 두 생성 열의 식·종류·주석과 데이터 그대로 |
| 이웃 기능 | 종속 인덱스가 있는 열 삭제(확인 창 목록, `DROP INDEX` 뒤 `DROP COLUMN`), 스크립팅 ▸ DROP 대상 ▸ 새 쿼리 편집기 창(`DROP TABLE …` 창만 열림) |

회귀 테스트는 실행하지 않았다.

## SQL 생성 MERGE의 별칭 (2026-12-19, 결함 466)

### 문제

테이블의 "SQL 생성 ▸ MERGE"(`model.sql` `SQLGeneratorMerge`)가 만든 글은 `SOURCE_TABLE`을 원본 테이블로 바꿔도 PostgreSQL과 Oracle에서 실행되지 않았다.
PostgreSQL은 42703("SET target columns cannot be qualified with the relation name"), Oracle은 ORA-38107. SQL Server에서는 실행됐다.

### 근본 원인

- 테이블 별칭을 모든 방언에 `MERGE INTO t AS tgt`, `USING SOURCE_TABLE AS src`로 썼다. Oracle은 테이블 별칭 앞의 `AS`를 받지 않는다.
  방언은 이미 이것을 알린다(`SQLDialect.supportsAsKeywordBeforeAliasInFromClause`: Oracle과 그 하위 방언, Sybase는 거짓, Firebird는 서버 버전에 따름).
  탐색기의 데이터 읽기(`JDBCTable`)가 같은 값으로 `AS`를 정한다.
- `WHEN MATCHED THEN UPDATE SET`의 대상 열을 `tgt.열`로 썼다. SQL 표준의 SET 대상은 대상 테이블의 열 이름뿐이고, PostgreSQL은 별칭을 붙인 대상을
  거절한다. Oracle과 SQL Server는 두 형태를 모두 받는다.

### 고친 것

- `SQLGeneratorMerge`: 별칭 앞의 `AS`를 방언이 받을 때만 쓰고, SET 대상은 별칭 없이 쓴다. ON(`tgt.키=src.키`)과 INSERT 값(`src.열`)은 그대로다.
  어느 열을 쓰는지(키, 자동 생성 열)는 바꾸지 않았다.
- 결과 표의 "SQL 생성 ▸ MERGE"(`SQLGeneratorMergeFromData`)도 SET 대상을 같은 원인으로 `tgt.열`로 썼다. 이 항목은 MERGE가 있다고 알리는 방언
  (`supportsMergeStatement`: Oracle, SQL Server)에서만 보이고 두 DB는 그 형태를 받으므로 실패하지는 않았지만, 같은 표준 형태로 바꿨다. 이 생성기는 전부터
  별칭 앞에 `AS`를 쓰지 않는다.

| DB | 탐색기 MERGE 머리 | SET |
|---|---|---|
| PostgreSQL 17 | `MERGE INTO chr_466.m AS tgt` / `USING SOURCE_TABLE AS src` | `"name"=src."name", qty=src.qty` |
| Oracle 26ai | `MERGE INTO SYSTEM.CHR_466_M tgt` / `USING SOURCE_TABLE src` | `NAME=src.NAME, QTY=src.QTY` |
| SQL Server 2022 | `MERGE INTO chr_466.dbo.m AS tgt` / `USING SOURCE_TABLE AS src` | `name=src.name, qty=src.qty` |

### 남은 것

- Altibase 계열(방언은 `AS`를 받는다고 알림)은 시험 서버가 없어 MERGE 글을 실행해 보지 못했다.
- MERGE가 없는 DB(MySQL, MariaDB, SQLite)의 탐색기 MERGE는 결함 498에서 가렸다(아래 "MERGE가 없는 DB의 MERGE 메뉴").

### 확인 (2026-12-19, 전 = `origin/command` 84a42074b5 빌드, 후 = 이 브랜치(`cd88d1223a` 위) 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 한국어·150 %)

시험 객체: PostgreSQL 스키마 `chr_466`(`m`: 키 `id`와 열 둘, 원본 `src`), Oracle `CHR_466_M`·`CHR_466_SRC`, SQL Server DB `chr_466`(`dbo.m`, `dbo.src`).
에이전트가 탐색기 "SQL 생성 ▸ MERGE"를 눌러 연 쿼리 창에서 `SOURCE_TABLE`만 원본 테이블 이름으로 바꿔 실행했다. 끝난 뒤 시험 객체를 지우고 카탈로그로 확인했다.

- 전: PostgreSQL 42703, Oracle ORA-38107. SQL Server는 실행됨.
- 후: 세 DB 모두 "2개 행 적용됨". 다른 연결로 읽은 `m`은 `2 B 20`(갱신), `3 c 3`(새 행).
- 결과 표 MERGE(Oracle 행 2, SQL Server 행 1): 후의 글 `WHEN MATCHED THEN UPDATE SET NAME = src.NAME, QTY = src.QTY`가 실행됨(전에도 실행됨).
- 데이터베이스가 만드는 열이 있는 PostgreSQL `t`(ALWAYS identity 키, BY DEFAULT identity, STORED 생성 열)의 탐색기 MERGE: 결함 463이 뺀 열과 함께
  `UPDATE SET "name"=src."name", qty=src.qty`, `INSERT ("name", qty)`가 실행되어 키 1인 행이 갱신되고 서버가 생성 열을 다시 계산함.

## SQL 생성 틀이 실행되도록 (2026-12-19, 결함 469, 475)

### 문제

테이블의 "SQL 생성" 틀(`model.sql`의 `SQLGeneratorInsert`·`SQLGeneratorUpdate`·`SQLGeneratorDelete`·`SQLGeneratorMerge`, PostgreSQL의
`SQLGeneratorInsertOnConflict`·`SQLGeneratorUpdateFrom`)이 `SOURCE_TABLE`만 바꿔도 실행되지 않았다.

- 기본값이 없는 열의 값 자리: 이진·uuid·배열 등은 `?`, 날짜·시간·LOB·JSON은 `''`였다. `?`는 값이 아니라 매개변수 표시라 PostgreSQL 42601, Oracle
  ORA-00911, SQL Server 102로 실패했다. `''`는 PostgreSQL date(22007), MariaDB date("Incorrect date value"), SQL Server varbinary(암시적 변환 불가)가
  거절한다. Oracle은 `''`를 NULL로 받는다.
- 바꿀 열이 없는 테이블(모든 열이 키): MERGE는 빈 `WHEN MATCHED THEN UPDATE SET`, UPDATE·UPDATE FROM은 빈 `SET`, INSERT ON CONFLICT는 빈
  `DO UPDATE SET`을 써서 모든 DB에서 구문 오류였다.

### 근본 원인

- `SQLGeneratorBase.appendDefaultValue`가 기본값 없는 열의 자리를 데이터 종류로 정하면서 문자 리터럴 `''`를 날짜·LOB에도 쓰고, 그 밖의 종류에는
  매개변수 표시 `?`를 썼다. 틀의 값은 사용자가 바꿀 자리표시자지만 그대로 실행해도 문장이어야 한다.
- 생성기들이 열 목록보다 `UPDATE SET`·`SET`·`DO UPDATE SET`을 먼저 쓰고, 쓸 열이 하나도 없는 경우를 보지 않았다. 결과 행 생성기는 이 경우를 이미
  다룬다(MERGE는 `WHEN MATCHED`를 빼고, UPDATE는 키 열을 SET).

### 고친 것

- 값 자리(`appendDefaultValue`): 열의 기본값 식, 없으면 논리 `false`·숫자 `0`·문자 `''`, 그 밖의 종류(날짜·시간, 이진, LOB, JSON, uuid, 배열, 객체)는
  `NULL`. NULL은 형식이 없어 모든 DB와 형식이 받는다. 방언의 날짜 리터럴은 쓰지 않았다: DB마다 문법이 다르고(SQL Server에는 `DATE '…'`가 없음) 같은
  종류 안에도 받지 않는 형식(time, interval)이 있다. 숫자·문자·논리 리터럴은 그 종류의 보통 형식을 모든 DB가 받으므로 두었다. 그래서 NOT NULL 열이
  많은 보통 테이블의 틀은 전처럼 실행된다. 결과 행 INSERT·UPDATE에서 결과에 없는 테이블 열의 자리도 이 함수를 쓴다.
- 바꿀 열이 없을 때: MERGE는 `WHEN MATCHED` 절을 빼고(`WHEN NOT MATCHED`만 있는 MERGE는 MERGE가 있는 DB가 받음), UPDATE는 키 열을 그 자리표시자로,
  UPDATE FROM은 키 열을 원본의 키로 SET하고(데이터베이스가 만드는 키는 빼고), INSERT ON CONFLICT는 `DO NOTHING`을 쓴다.

### 남은 것

- 종류의 리터럴이 그 종류의 모든 형식에 맞지는 않는다. PostgreSQL enum·bit·varbit·reg* 형식은 결함 475에서, SQL Server
  uniqueidentifier의 `''`(8169)는 결함 477에서 고쳤다(아래).
- NOT NULL이고 기본값이 없는 날짜·이진 열은 `NULL` 자리라 그대로 실행하면 제약 조건 오류다(값을 채울 자리).
- MERGE가 없는 DB(MySQL, MariaDB, SQLite)의 탐색기 MERGE는 결함 498에서 가렸다(아래 "MERGE가 없는 DB의 MERGE 메뉴").
- 모든 열이 데이터베이스가 만드는 열인 테이블의 INSERT·MERGE는 열 목록이 비고(`()`), 키 없는 테이블의 MERGE·INSERT ON CONFLICT·UPDATE FROM은 ON 자리가
  주석 문자열이라 실행되지 않는다(사용자가 채우는 자리).

### 확인 (2026-12-19, 전 = 이 브랜치의 바탕 `2063cfb01b` 빌드, 후 = 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 한국어·150 %)

시험 객체: PostgreSQL 17 스키마 `chr_469`, Oracle 26ai `CHR_469_*`, SQL Server 2022 DB `chr_469`, MariaDB 11.8 DB `chr_469`, SQLite 파일. 열 하나(키)인 `one`과
원본 `srcone`, 여러 종류의 열이 있는 `kinds`. 에이전트가 탐색기 "SQL 생성" 항목을 눌러 연 쿼리 창에서 `SOURCE_TABLE`만 바꿔 실행했다. 끝난 뒤 지우고 카탈로그로 확인했다.

| DB | 전 | 후 |
|---|---|---|
| PostgreSQL | INSERT·UPDATE(`kinds`) 42601(`?`), MERGE·UPDATE·INSERT ON CONFLICT·UPDATE FROM(`one`) 42601 | 모두 실행. INSERT `VALUES(0, NULL, …, false, 0, '', NULL, NULL)`, MERGE가 `3`을 넣음, INSERT ON CONFLICT `DO NOTHING`, UPDATE FROM `SET id=src.id` |
| Oracle | INSERT·UPDATE ORA-00911(`?`), MERGE ORA-00927, UPDATE ORA-03050 | 모두 실행, MERGE가 `3`을 넣음 |
| SQL Server | INSERT·UPDATE 102(`?`), MERGE·UPDATE 156 | 모두 실행, MERGE가 `3`을 넣음 |
| MariaDB | 열 기본값이 `NULL`이라 INSERT·UPDATE는 실행됨, UPDATE(`one`) 1064 | 모두 실행, UPDATE `SET id=0` |
| SQLite | INSERT·UPDATE는 실행됨(`?`를 NULL로 묶음), UPDATE(`one`) 구문 오류 | 모두 실행 |

- 키와 열이 있는 PostgreSQL `two`의 MERGE는 전과 같은 글(`WHEN MATCHED THEN UPDATE SET a=src.a`)로 실행되어 한 행을 갱신하고 한 행을 넣었다.
- 탐색기 "SQL 생성" 메뉴의 MERGE: 이 확인 때는 PostgreSQL·Oracle·SQL Server·MariaDB·SQLite 모두에 보였다(MariaDB·SQLite는 결함 498에서 가림).

### 형식이 받지 않는 리터럴, ON CONFLICT가 덮어쓰던 identity·serial (결함 475)

**문제**

- PostgreSQL enum 열(도메인 포함)의 자리 `''`는 22P02("invalid input value for enum"), bit·varbit 열과 bit 위 도메인의 자리 `0`은 42804("column
  … is of type bit but expression is of type integer"), regclass·regtype 등 reg* 열의 자리 `''`는 42602("invalid name syntax")로 INSERT·UPDATE가
  실패했다. 키가 enum·bit인 테이블은 UPDATE·DELETE의 `WHERE en='' AND b3=0`도 실패했다.
- INSERT ON CONFLICT 틀이 INSERT 열 목록에서 뺀 BY DEFAULT identity·serial·`nextval` 기본값 열을 `DO UPDATE SET`에 `ib=EXCLUDED.ib`로 썼다.
  목록에 없는 열의 `EXCLUDED` 값은 그 열의 기본값이라, 충돌한 행의 identity·serial 값이 새 시퀀스 값으로 바뀌었다(1→2, 1→3).

**근본 원인**

- 자리는 데이터 종류로만 정했다. 형식의 종류는 JDBC 형식 번호에서 오는데, PostgreSQL 모델은 비트 문자열(형식 분류 V)을 숫자 종류, enum과
  reg* 형식을 문자 종류로 둔다. 종류의 리터럴이 그 형식의 값인지는 종류만으로 알 수 없다(bit와 numeric은 같은 형식 번호).
- `SQLGeneratorInsertOnConflict`가 INSERT 열 목록은 자동 생성 열(`isAutoGenerated`)을 빼면서 SET은 데이터베이스가 늘 값을 만드는 열만 뺐다.
  MERGE는 두 곳에 같은 규칙을 쓴다.

**고친 것**

- `model.sql`에 `SQLGeneratorKindLiteral`(형식이 "내 종류의 리터럴을 받는가"에 답함)을 두고, `appendDefaultValue`는 기본값이 없고 형식이 받지 않는다고
  답하면 `NULL`을 쓴다. 형식을 아는 것은 데이터베이스 모델이라 형식이 답한다. 이 인터페이스가 없는 형식(다른 DB)은 전과 같다.
- `PostgreDataType`은 형식 분류(`typcategory`)가 종류와 맞을 때만 받는다고 답한다: 논리 B, 숫자 N, 문자 S. 그래서 enum(E), bit·varbit(V), reg*(N이지만 문자
  종류), 그 위의 도메인은 `NULL`, 보통 형식(int `0`, text·varchar·name `''`, boolean `false`, money `0`)은 전과 같다. 분류가 없거나 사용자 정의(X)면
  전처럼 리터럴을 쓴다.
- INSERT ON CONFLICT의 SET은 INSERT 열 목록에서 뺀 열을 모두 뺀다(MERGE와 같음). 바꿀 열이 없으면 `DO NOTHING`(결함 469). 결과 표의 "중복 키가 있을 때
  INSERT"는 SET을 INSERT 열 목록과 같은 열로 만들어서 값을 지켰다(바꾸지 않음).

**남은 것**

- `NULL` 자리는 NOT NULL이고 기본값이 없는 열에서 제약 조건 오류다(23502, 결함 469와 같음). 키가 enum·bit인 테이블의 INSERT가 그렇고, UPDATE·DELETE의
  `WHERE en=NULL`은 실행되지만 행을 고르지 않는다(사용자가 채우는 자리).

**확인** (2026-12-19, PostgreSQL 17, 시험용 데이터베이스, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·150 %)

- 시험 객체: 숫자·문자·논리·enum·bit·varbit·reg*·money·oid·name·`"char"`·배열·jsonb·도메인(enum, bit, text, int) 열 28개의 `kinds`, enum·bit 키의 `keys`, ALWAYS·BY DEFAULT
  identity, serial, bigserial, `nextval` 기본값, 생성 열이 있는 `idk`와 원본 `src`, 키와 identity·serial만 있는 `idonly`. 생성기 글은 두 번째 연결에서 각각
  되돌리며 실행했고, 탐색기 "SQL 생성"으로 연 쿼리 창에서도 실행했다. 끝난 뒤 데이터베이스를 지우고 카탈로그로 확인했다.
- 고치기 전: `kinds` INSERT `VALUES(… rc '', … b3 0, … en '' …)`가 42602, reg*를 고치면 42804(bit), bit를 고치면 22P02(enum). `kinds` UPDATE, `keys`
  INSERT·UPDATE·DELETE 실패. `idk` INSERT ON CONFLICT `SET ib=EXCLUDED.ib, s=EXCLUDED.s, bs=EXCLUDED.bs, sq=EXCLUDED.sq, a=EXCLUDED.a`가 충돌한 행의
  ib 1→2, s 1→3, bs 1→2, sq 2→4로 바꿈.
- 고친 뒤: `kinds` INSERT `VALUES(0, 0, …, NULL(reg*·bit·varbit·enum·도메인), '', 0, false, '', '', '', '', NULL, '', NULL, NULL)`, UPDATE·DELETE와 함께
  쿼리 창에서 실행됨(1 row affected). `keys`의 UPDATE·DELETE는 실행되고(0 rows) INSERT는 NOT NULL 키라 23502(위 "남은 것"). `idk`는
  `INSERT … (k, a) … DO UPDATE SET a=EXCLUDED.a`로, 충돌한 행의 ia·ib·s·bs·sq가 그대로이고 a만 바뀜. `idonly`는 `DO NOTHING`. 연결을 새로 고친 뒤와 끊고
  다시 연결한 뒤에도 같은 글.

### SQL Server uniqueidentifier의 자리 (결함 477)

- **문제:** uniqueidentifier 열(그 위의 별칭 형식 포함)의 자리가 `''`라 INSERT·UPDATE가 8169("Conversion failed when converting from a character string
  to uniqueidentifier")로 실패했다. 키가 uniqueidentifier인 테이블은 UPDATE·DELETE의 `WHERE u=''`도 실패했다.
- **근본 원인:** 결함 475와 같다. SQL Server 모델(`SQLServerDataType.getDataKindByName`)은 uniqueidentifier를 문자 종류로 두는데 이 형식은 `''`를 받지 않는다.
- **고친 것:** `SQLServerDataType`이 `SQLGeneratorKindLiteral`을 구현해 uniqueidentifier는 받지 않는다고 답한다. 별칭 형식은 시스템 형식(`getSystemDataType`)대로
  답한다. 다른 형식은 전과 같다.
- **본 다른 형식(고치기 전에도 실행됨):** xml·image(내용 종류), geography·hierarchyid·binary·varbinary(이진), geometry·sql_variant(객체), datetimeoffset과 다른
  날짜·시간 형식은 `NULL`, bit·money·smallmoney와 숫자 형식은 `0`, char·varchar·nvarchar·text·sysname은 `''`. rowversion(timestamp)·계산 열·identity는
  자동 생성 열이라 틀에 없다.
- **남은 것:** NOT NULL인 uniqueidentifier 키 열은 INSERT의 `NULL` 자리가 515(제약 조건)이고, UPDATE·DELETE의 `WHERE u=NULL`은 실행되지만 행을 고르지
  않는다(결함 469·475와 같은 채울 자리).
- **확인** (2026-12-19, SQL Server 2022, 시험용 데이터베이스, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·150 %): 위 형식 열 32개와
  uniqueidentifier·별칭 열의 `kinds`, uniqueidentifier 키의 `ukey`, 별칭 형식 키의 `ualias`. 생성기 글은 두 번째 연결에서 각각 트랜잭션 안에서 되돌리며
  실행했다. 고치기 전 `kinds` INSERT와 `id=1` UPDATE, `ukey`·`ualias`의 INSERT·UPDATE·DELETE가 8169, 탐색기 "SQL 생성" ▸ UPDATE로 연 쿼리 창(`ukey`)도
  8169. 고친 뒤 `kinds`는 `u NULL, ua NULL`로 모두 실행, `ukey`·`ualias`의 UPDATE·DELETE는 실행(0 rows), INSERT는 515(위 "남은 것"), 쿼리 창은 실행(0 rows).
  MERGE는 전후 모두 실행.

## 오버로드된 루틴의 이름 (2026-12-19, 결함 494)

### 문제

PostgreSQL 함수·프로시저·집계는 같은 스키마에 같은 이름으로 여럿(오버로드) 있을 수 있다. 트리의 노드 이름은 `chr_f(int4)`처럼 인자 목록을 붙여
서로 다르지만, 삭제 확인("함수 "s.f"을(를) 삭제하시겠습니까?"와 여러 개일 때의 목록), Object Details 탭의 설명, View DDL 탭 제목, Execute Procedure 창
제목은 모두 `s.f`였다. 어느 오버로드를 지우는지 확인 창에서 알 수 없었다.

### 근본 원인

이 자리들이 이름을 `DBUtils.getObjectFullName(object, UI)`(문서 탭 설명은 `DBNNode#getNodeFullName`)로 만들었다. 둘 다 스키마와 개체 이름만 잇고,
오버로드를 가르는 인자 목록은 `DBPOverloadedObject#getOverloadedName`(노드 이름)에만 있다. Find Objects의 전체 이름 칸은 결함 493에서 같은 방법으로
고쳤지만 그 도우미가 `ObjectSearchPanel` 안에만 있었다.

### 고친 것 (`ui.swing`만)

- 도우미를 `ObjectExplorerPanel`로 옮겼다(Find Objects, 삭제 확인, Object Details 등 이 번들의 화면이 모두 쓴다).
  - `getObjectFullName(object)`: 한정 이름 + 오버로드된 루틴의 인자 목록.
  - `addOverloadArguments(object, name)`: 주어진 이름(한정 이름이나 개체 이름) 뒤에 인자 목록을 붙인다. 오버로드된 이름은 개체 이름(그대로나 따옴표 붙은 것)
    뒤에 인자가 오는 모양이라, 그 앞부분을 떼고 남은 인자 부분을 붙인다. 이름 자체에 괄호가 있어도(`"chr f(x)"`) 맞다. 오버로드가 아닌 개체는 이름 그대로다.
- 쓰는 곳:

  | 화면 | 전 | 후 |
  |---|---|---|
  | 삭제 확인 질문(하나) | `Delete Function "chr_494_s.chr_494_f" from pg?` | `… "chr_494_s.chr_494_f(int4)" …` |
  | 삭제 확인 목록(여러 개) | 두 줄 모두 `chr_494_s.chr_494_f` | `chr_494_s.chr_494_f(int4)`, `chr_494_s.chr_494_f(text)` |
  | 변경 실패 오류(삭제·이름 바꾸기 등 `runChange`) | `s.f` | `s.f(int4)` |
  | 이름 바꾸기 질문 | `New name of chr_494_f:` | `New name of chr_494_f(text):` (입력란의 처음 값은 그대로 `chr_494_f`) |
  | Object Details 탭 설명 | `chr_494_s.chr_494_f (pg)` | `chr_494_s.chr_494_f(int4) (pg)` |
  | View DDL 탭 제목·머리글, Object Details의 DDL 탭 머리글 | `chr_494_s.chr_494_f [DDL]` | `chr_494_s.chr_494_f(int4, text) [DDL]` |
  | Execute Procedure 창 제목 | `Execute Procedure - chr_494_s.chr_494_proc` | `… chr_494_s.chr_494_proc(text, int4)` |
  | 디버거 탭 제목·시작 창·상태 줄·오류(`DebugCommands`, `ProcedureDebuggerPanel`) | `s.f` | `s.f(int4)` |
  | Modify·Go to Source의 "수정할 수 없음/정의 없음/스크립트 없음" 오류(`SourceScripts`) | `s.f` | `s.f(int4)` |
  | Find Objects 전체 이름 칸 | (결함 493부터) `s.f(int4)` | 같음, 같은 도우미 |

  SQL 글에 들어가는 이름(이름 복사, 끌기, 생성기, `DBPEvaluationContext.DML`)은 바꾸지 않았다: SQL 이름이지 화면 이름이 아니다.

### 같은 원인을 살핀 곳 (`ui.swing`에서 `getObjectFullName`·`getNodeFullName`을 화면에 쓰는 곳 전부)

- 고침: 위 표.
- 루틴이 오지 않아 그대로 둠: SQL Server 실행 추적(`ExecutionTraceCommands`, `ExecutionTracePanel`, SQL Server 프로시저만이고 SQL Server 루틴은 오버로드가 없다),
  유지 관리 명령(`ObjectMaintenanceCommands`, PostgreSQL 루틴에 해당하는 동작이 없고 `DBPOverloadedObject`를 구현하는 다른 루틴도 없다),
  데이터 전송·가져오기·내보내기·스키마 비교·결과 표·가상 키·ERD·테이블 디자이너(테이블·스키마), 기본값 설정(`DefaultObjectCommands`, 데이터베이스·스키마),
  보안 명령(역할·사용자 이름), 작업 목록(`DatabaseTasksPanel`, 작업 이름).
- 그대로 둠: SQL 편집기의 개체 설명 풍선(`SqlObjectNavigation#describe`)은 아래에 루틴의 매개 변수를 따로 보인다. Object Explorer 트리의 풍선은 개체 설명
  (`getNodeDescription`)이고 이름이 없다. Generate SQL 진행 창 제목과 쿼리 창 제목에는 개체 이름이 없다.

### 확인 (2026-12-19, 전 = `origin/command` c429becb68 빌드, 후 = 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·한국어·150 %)

PostgreSQL 17 시험용 데이터베이스에 오버로드 11개(함수 `chr_494_f`(int4/text/int4,text), 프로시저 `chr_494_proc`(int4/text,int4), 따옴표 스키마
`"Chr 494 Q"`의 `"Chr494 Fn"`(int4/복합 형식 `"Chr 494 Q"."Chr494 Type"`), 이름에 괄호가 있는 `"chr_494 f(x)"`(int4/text), 프로시저 `"Chr494 Proc"`(int4/text)).
삭제 확인은 모두 취소로 닫았다(지운 것 없음). 위 표의 전·후 글을 그대로 보았다. 따옴표·괄호 이름은 `"Chr 494 Q"."Chr494 Fn"("Chr 494 Q"."Chr494 Type")`,
`"Chr 494 Q"."chr_494 f(x)"(int4)`. 한국어: `pg494에서 함수 "chr_494_s.chr_494_f(int4)"을(를) 삭제하시겠습니까?`, `chr_494_f(text)의 새 이름:`.
Find Objects의 루틴 11행 전체 이름은 전과 같다. 디버거와 Modify 오류는 시험 서버에 디버거 확장(pldbgapi)이 없고 오류를 낼 루틴이 없어 코드로만 확인했다.

## MERGE가 없는 DB의 MERGE 메뉴 (2026-12-19, 결함 498)

### 문제

MERGE 문이 없는 MySQL·MariaDB·SQLite에서도 탐색기 "SQL 생성"에 MERGE가 나왔다. 이 틀은 그 DB에서 실행될 수 없다.

### 근본 원인

생성기 확장점의 MERGE 생성기(`com.seizia.chromite.model.sql/plugin.xml`의 `tableMerge`)가 객체 형식과 데이터 기능(넣기·바꾸기)만 보고 연결의 방언을 보지
않았다. 방언의 MERGE 표시는 `SQLDialect.supportsMergeStatement` 하나인데, 결과 행 MERGE를 위해 실행을 확인한 SQL Server·Oracle만 켜 있어(기본값 꺼짐) MERGE가
있는 PostgreSQL 15 이상, DB2, H2, Firebird, Altibase 등을 가리지 못한다.

### 고친 것

- 방언 확장(`com.seizia.chromite.sqlDialect`)의 속성 `mergeStatement=false`로 "MERGE 없음"을 알린다. 방언이 지원하는 문장 모양을 확장에 적는 `insertMethods`와
  같은 자리다. MySQL 방언(`ext.mysql`, MySQL·MariaDB 드라이버)과 SQLite 방언(`ext.sqlite`)에 넣었다.
- `tableMerge`의 `objectType` 조건(`if`, JEXL)에 `object.dataSource.container.scriptDialect.getProperty('mergeStatement') != 'false'`를 더했다. 행을 쓰는
  생성기가 데이터 기능을 묻는 것과 같은 방식이다(위 "행을 쓰는 생성기"). 메뉴와 생성(`ObjectScripts`)이 같은 `appliesTo`를 쓴다. UI 코드에 DB 이름은 없다.
- 방언 확장의 이름 없는 속성(`SQLDialectDescriptor.getProperty`)은 자기 값이 없으면 부모 방언의 값을 돌려준다. 하위 방언이 부모 방언 클래스를 확장하듯 속성도
  물려받아, MySQL 방언의 하위 방언 TiDB도 MERGE를 가린다. 이 속성을 읽는 다른 코드는 없다.
- 속성이 없는 방언은 전처럼 MERGE를 보인다. 결과 표 "SQL 생성"의 MERGE는 그대로 `supportsMergeStatement`(켜진 방언만)로 정한다: 결과 행 MERGE는 그대로 실행되는
  글이라 실행을 확인한 방언만 켰고, 탐색기 MERGE는 사용자가 원본을 채우는 틀이라 없다고 알려진 방언만 가린다.

### MERGE를 가리는 방언과 드라이버

앱 안에서 방언 등록부를 읽은 결과(후 빌드): `mergeStatement=false`인 방언은 `mysql`, `sqlite`, `tidb`(부모 `mysql`). 드라이버는 MySQL·MySQL 5(Legacy)·MySQL 3·NDB
Cluster·MariaDB·StarRocks(MySQL 드라이버 목록)·OceanBase(MySQL 모드)·TiDB·SQLite·LibSQL·Cloudflare D1 11개.

MERGE가 없지만 속성을 넣지 않은 방언(그 번들은 이 변경의 범위 밖이라 그대로 MERGE가 보임): ClickHouse, Manticore, Doris(`doris` 방언), StarRocks(`starrocks`
방언), Apache Phoenix(UPSERT), Spanner. 버전에 따라 다른 방언(DuckDB 1.4 이상, Hive ACID 표, Athena Iceberg 표 등에만 MERGE)도 그대로 둔다. MERGE가 있는
PostgreSQL 15 이상·SQL Server·Oracle·DB2·H2·HSQLDB·Firebird·Altibase·Snowflake·SAP HANA·Teradata 등은 전과 같다(PostgreSQL 14 이하는 버전을 알리는 표시가 없어
그대로 보임).

### 확인 (2026-12-19, 전 = `origin/command` c429becb68 빌드, 후 = 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 한국어·150 %)

시험 객체: PostgreSQL 17 스키마 `chr_498`, SQL Server 2022 DB `chr_498`, MariaDB 11.8 DB `chr_498`, MySQL 8.4 DB `chr_498`(번들 MariaDB 드라이버), SQLite 파일. 모두 키
`id`와 열 `name`인 표 `t`. 에이전트가 탐색기에서 `t`를 고르고 오른쪽 클릭 메뉴의 "SQL 생성"을 펼쳤고, 쿼리 창에서 `t`를 읽은 결과 표의 첫 행에서 오른쪽 클릭 메뉴의
"SQL 생성"을 펼쳤다(항목은 누르지 않음). 끝난 뒤 시험 객체를 지우고 카탈로그로 확인했다.

| DB | 탐색기 "SQL 생성" 전 | 탐색기 "SQL 생성" 후 | 결과 표 "SQL 생성"의 MERGE(전·후) |
|---|---|---|---|
| PostgreSQL 17 | SELECT INSERT UPDATE DELETE MERGE INSERT ON CONFLICT UPDATE FROM DELETE USING DDL | 같음 | 없음 |
| SQL Server 2022 | SELECT INSERT UPDATE DELETE MERGE DDL | 같음 | 있음 |
| MariaDB 11.8 | SELECT INSERT UPDATE DELETE MERGE DDL | SELECT INSERT UPDATE DELETE DDL | 없음 |
| MySQL 8.4 | SELECT INSERT UPDATE DELETE MERGE DDL | SELECT INSERT UPDATE DELETE DDL | 없음 |
| SQLite | SELECT INSERT UPDATE DELETE MERGE DDL | SELECT INSERT UPDATE DELETE DDL | 없음 |

- 후 빌드에서 PostgreSQL·SQL Server의 탐색기 MERGE를 누르면 전과 같은 틀(`MERGE INTO chr_498.t AS tgt` …, `MERGE INTO chr_498.dbo.t AS tgt` …)이 쿼리 창에 열린다.
- MySQL·SQLite 연결을 다시 연결한 뒤에도 탐색기 MERGE는 없다.
- 결과 표의 다른 항목(SELECT … =, SELECT … IN, INSERT, UPDATE, 고유 키로 DELETE, 중복 키가 있을 때 INSERT, CREATE TABLE)은 전후가 같다.

## 바꿀 테이블을 서버에 묻기 (작업 1093, 2026-12-28)

- 증상: 다른 곳에서 테이블 `d1`의 이름을 `d2`로 바꾸고 `d1`을 새로 만들었는데 탐색기를 새로 고치지 않았으면, 트리의 `d1`을 삭제할 때 새로 만든 다른 테이블이 지워졌다. 이름 바꾸기도 그
  다른 테이블의 이름을 바꾸었고, 같은 이름의 열이나 인덱스가 있으면 하위 개체의 삭제와 속성 변경도 그 테이블로 갔다.
- 원인: 문장은 개체를 읽을 때의 이름으로 만들고, 아무도 새로 고치지 않았으면 모델은 바뀐 것을 모른다. 테이블 디자이너의 저장은 이미 서버에 묻는다
  ([swing-table-designer.md](swing-table-designer.md) "저장할 테이블을 서버에 묻기").
- 검사(`ExplorerObjectCommands.checkTablesOnServer`): 삭제, 이름 바꾸기, 이동, 새 하위 개체, 속성 변경이 모두 지나는 `runChange` 한 곳에서, 확인을 다 받은 뒤 첫 문장 전에 한다. 바꿀
  개체가 테이블(뷰 포함)이거나 그 아래에 있으면 서버에서 그 이름의 테이블을 읽어 같은 테이블인지 본다(`JDBCTable.findNotSameOnServer`). 아니면 문장 없이 거절하고 새로 고치라고 알린다.
  맞으면 아무것도 묻지 않는다.
- 모든 테이블을 먼저 묻는다: 여럿 가운데 하나가 아니면 아무것도 바꾸지 않는다. 같은 테이블은 한 번만 묻고, 한 스키마의 테이블이
  10개 이상이면 목록을 한 번만 읽는다.
- 같은 테이블의 판단: 객체 번호가 있으면(SQL Server, PostgreSQL, Oracle) 번호로 본다. 없으면 이미 읽은 열이 이름으로 모두 있어야 한다. 읽지 않은 열을 이때 읽지는 않는다: 이미 다른 테이블의
  열일 수 있다.
- 이름으로 찾지 못했다고 바로 거절하지 않는다. 이름을 패턴으로 받는 드라이버는 이스케이프한 `_`를 모를 수 있어서, 목록 전체에서 한 번 더 찾는다. 이 캐시에 없는 개체(다른 목록의 외부 테이블)는
  물을 수 없으므로 막지 않는다. 열을 하나도 읽지 못한 테이블도 막지 않는다.
- 이름 규칙(코드로 확인): Generic은 새로 고침과 같은 문장(`prepareTableLoadStatement`)으로 묻는다. DB2, ClickHouse는 이름이 같은지 비교한다. Snowflake는 JDBC 메타데이터에 이스케이프한
  이름을 준다. 이름을 조건에 넣지 않는 모델(Doris, StarRocks, CUBRID)은 전체에서 이름이 같은 행을 고른다.
- 결정: 스키마, 루틴, 시퀀스처럼 테이블 아래가 아닌 개체는 묻지 않는다. "쿼리 창에서 열기"로 연 스크립트도 묻지 않는다.
- 확인: SQL Server 2022, PostgreSQL, MySQL 8.4, MariaDB 11.8, Oracle, SQLite에서 테이블·열·인덱스의 삭제, 테이블 이름 바꾸기, 주석 변경을 그대로인 테이블, 이름만 바뀐 테이블, 옛 이름을 다른
  테이블이 받은 경우(미리 보기가 떠 있는 동안 포함)로 하고 카탈로그를 봄. 그대로인 테이블의 결과와 대화상자는 전과 같다. 뷰, PostgreSQL 파티션·구체화된 뷰·시퀀스, SQL Server 데이터 형식·임시
  테이블, 이스케이프를 모르는 드라이버를 흉내 낸 Generic 연결도 막지 않는다.
- Oracle의 번호(`OracleTableBase.getObjectId`, 테이블 목록이 이미 받는 `OBJECT_ID`)는 이 검사만 쓴다(`JDBCStructLookupCache.getServerId`). `DBPObjectWithLongId`로 두지 않았다: 번호가
  탐색기 노드의 ID에 들어가, 저장한 가상 외래 키(`DBVEntityForeignKey`가 노드 주소로 가리킴)가 Oracle에서 끊긴다. 연결 옵션으로 다른 테이블 질의를 쓰면 번호가 없어 열로 본다. 구체화된 뷰와
  그 테이블은 이름이 같아 종류까지 넣어 묻는다.
- 남은 것: 검사와 첫 문장 사이에 바뀐 것은 막지 못한다. MySQL, MariaDB, SQLite의 하위 개체와 속성 변경은 이미 읽은 열로만 가려낸다. 이스케이프를 모르는 드라이버에서는 열을 읽지 못해
  이름이 없어진 것만 가려낸다. 열을 읽은 테이블 여럿을 지우면 번호가 없는 DB에서는 테이블마다 열을 한 번씩 읽는다.

### 객체 번호가 없는 DB의 삭제와 이름 바꾸기 (작업 1112, 2026-12-29)

- 증상(26.4.4까지): MySQL, MariaDB, SQLite에서 트리에서 열을 펼친 적이 없는 테이블을 삭제하거나 이름을 바꿀 때, 그 이름을 넘겨받은 다른 테이블이 지워지거나 이름이 바뀌었다. 견줄 열이 없었다.
- 고침: 테이블 목록을 읽을 때 테이블마다 값 하나를 함께 읽어 두고, 삭제와 이름 바꾸기 직전에 다시 읽어 견준다. 다르면 문장 없이 거절하고 새로 고치라고 알린다. 다른 테이블이라고는
  말하지 않는다: 그 테이블이 바뀌기만 해도 값이 달라진다. 하위 개체와 속성의 변경은 값이 달라도 막지 않는다(위의 열 검사만 한다).
- 값: MySQL과 MariaDB는 `information_schema.TABLES`의 `CREATE_TIME`(`MySQLCatalog.TableCache`), SQLite는 `sqlite_master`의 첫 페이지 번호와 저장된 글(`SQLiteMetaModel`). MySQL 8이 통계처럼
  캐시하는 값(`information_schema_stats_expiry`)이 아니다.
- 값을 못 읽으면(권한, 10초 제한, 오류) 값이 없는 것으로 두고 전처럼 동작한다. 목록은 그대로 나오고 로그에 한 줄을 남긴다. 연결 설정에서 추가 메타데이터 읽기를 껐으면 묻지 않는다.
- MariaDB와 MySQL 8 미만은 이 값을 읽느라 테이블을 하나씩 열어 본다. 그래서 테이블이 2,000개를 넘는 데이터베이스에서는 읽지 않는다. MariaDB 11.8에서 2,000개를 처음 읽는 시간은 중앙값 136 ms였다.
  SQLite는 10,000개에 24 ms다.
- 앱이 테이블을 스스로 바꾼 뒤에는 그 테이블의 값을 다시 읽어, 제 변경을 다른 곳의 변경으로 보지 않는다. 그 전에 이미 달랐던 값은 다시 읽지 않는다.
- 바꾸지 않아도 새로 고치라고 하는 경우: 다른 프로그램의 `ALTER`나 인덱스 변경, `OPTIMIZE`, SQLite의 `VACUUM`(테이블들의 루트 페이지를 옮긴다). SQLite에서 테이블의 이름을 바꾸면 그 테이블을 가리키는 다른 테이블의 글도 바뀐다.
- 가려내지 못하는 경우:
  - 목록을 읽은 때와 값을 읽은 때 사이에 바뀐 테이블. 값이 새 테이블의 것이 된다.
  - 같은 초에 만들어진 두 테이블(MySQL, MariaDB). 시각이 초 단위다.
  - MySQL의 `REPEATABLE READ`로 열려 있는 트랜잭션 안에서 묻는 경우. 서버가 트랜잭션을 시작할 때의 시각을 준다. MariaDB의 뷰에는 시각이 없다.
- 확인(MySQL 8.4, MariaDB 11.8, SQLite, 앱의 명령으로 삭제와 이름 바꾸기를 하고 서버를 봄):
  - 열을 읽지 않은 테이블의 이름을 열이 똑같은 다른 테이블이 받은 경우: 거절하고 두 테이블이 모두 남는다. 새로 고치면 지금 보이는 테이블이 삭제된다. 12개 가운데 하나만 바뀌었으면 하나도 지우지 않는다.
  - 그대로인 테이블, 행만 바뀐 테이블(`TRUNCATE` 포함), 앱에서 열이나 인덱스를 지우거나 설명을 바꾸거나 이름을 바꾸거나 디자이너로 저장한 테이블: 묻지 않고 전처럼 된다.
  - 다른 곳에서 열을 더한 테이블: 새로 고치라고 한다.
  - 이미 바뀐 테이블의 하위 개체를 앱에서 바꾼 뒤에도 그 테이블의 삭제는 거절한다.
  - 값의 질의는 목록을 읽을 때 한 번이고, 다시 펼칠 때는 없다. 그 질의가 실패해도 목록은 그대로다. 추가 메타데이터 읽기를 끄면 질의가 없고 동작은 전과 같다.

## 조인 생성 (작업 1171, 2026-12-29)

테이블을 둘 이상 고르고 "SQL 생성" ▸ INNER JOIN(`SQLGeneratorInnerJoin`)이나 SIMPLE JOIN(`SQLGeneratorSimpleJoin`)을 고르면 두 테이블씩
`SQLUtils.generateTableJoin`이 조건을 찾는다. 먼저 맞는 것을 쓴다.

1. 앞 테이블에서 뒤 테이블로 가는 외래 키, 없으면 뒤에서 앞으로 가는 외래 키. 여럿이면 서버가 준 목록의 첫 번째다.
2. 외래 키가 없으면 한 테이블의 키(기본 키, 없으면 고유 키) 열과 이름이 같은 다른 테이블의 열. 키의 모든 열이 있어야 한다. 키가 열 하나이고 그
   열이 다른 테이블에서도 키 전체이면 짝짓지 않는다.
3. 둘 다 없으면 조건 대신 `-- Can't determine condition to join table …` 줄을 쓴다. INNER JOIN의 글은 조건을 써야 실행된다.

**결함(26.4.4까지):**

| 경우 | 26.4.4까지 | 지금 |
| --- | --- | --- |
| 외래 키 없이 이름으로 짝지은 복합 키 | `ON cc.a = cc2.acc.b = cc2.b` (구문 오류) | `ON cc.a = cc2.a AND cc.b = cc2.b` |
| INNER JOIN, "정규화된 이름 사용" 옵션을 끔 | `FROM t1 … JOIN public.t2` | `FROM t1 … JOIN t2` |
| 외래 키 없이 저마다 기본 키 `id`를 가진 두 테이블 | `ON cu.id = co.id` (실행되지만 틀린 행) | 조건을 정하지 못했다는 주석 |
| "간단한 SQL" 옵션, 조건을 정하지 못한 테이블 뒤에 다른 테이블 | 주석 줄에 이어 써서 다음 조인이 주석이 됨 | 주석 뒤에서 줄을 바꿈 |

- 외래 키로 짝지은 복합 키는 전에도 AND로 이었다. 이름으로 짝지은 쪽만 잇는 글자가 없었다.
- JOIN 뒤의 테이블 이름은 객체의 `toString()`(늘 정규화된 이름)이었다. FROM의 이름과 같은 `getEntityName`을 쓴다. SIMPLE JOIN은 전에도 그랬다.

- 저마다 번호를 매긴 두 테이블에서 `id`가 같다는 것은 두 행이 이어진다는 뜻이 아니다. 실행되는 틀린 조인보다 비어 있는 조건이 낫다. **대신** 외래 키 없이
  기본 키를 함께 쓰는 1:1 테이블(`emp.emp_id`, `emp_detail.emp_id`)도 주석이 된다. 두 경우는 구조가 같고 이름만 다르다. 흔한 이름의 목록으로 가르지 않는다.
  `ord.order_id`와 `item.order_id`처럼 한쪽만 키인 열과 복합 키는 전처럼 짝짓는다.
- 외래 키가 참조하는 열은 외래 키의 열마다 드라이버가 준 것을 쓴다(`DBSTableForeignKeyColumn.getReferencedColumn`). 키가 `(b, c, a)`이고 외래 키가
  `(x, y, z) REFERENCES (a, b, c)`여도, 키의 앞 열만 가리켜도(MariaDB) 짝이 맞는다.
- SIMPLE JOIN에서 테이블이 셋 이상이고 하나의 조건을 정하지 못하면 글은 실행되고, 그 테이블은 모든 행과 짝지어진다. 주석이 유일한 표시다.

PostgreSQL, SQL Server, Oracle, MariaDB, MySQL, SQLite에서 만든 글을 실행해 확인했다. MariaDB와 MySQL에서 정규화된 이름을 끈 글은 테이블의
데이터베이스가 지금 데이터베이스여야 실행된다.

## 변경 이력

- 2026-11-07 최초 작성. 개체 삭제·이름 바꾸기(객체 관리자, 스크립트 미리 보기, 트랜잭션 질문), 이름·정규화된 이름 복사, 여러 개 선택, SQL 생성 메뉴.
  PostgreSQL·SQL Server·MariaDB에서 실행 확인, 삭제 확인 목록의 불필요한 스크롤바 수정.
- 2026-11-08 유지 관리 명령: 테이블 잘라내기, 트리거 사용/사용 안 함, 구체화된 뷰 새로 고침(모델 도구의 SQL, 확인·미리 보기·트랜잭션 질문). PostgreSQL·SQL Server·Oracle·MariaDB에서 확인.
- 2026-11-08 Altibase 테이블 잘라내기·구체화된 뷰 새로 고침(A5), 컴파일 명령(Oracle·Altibase, O11·A6). 확인은 [swing-routines.md](swing-routines.md).
- 2026-11-08 `runChange`를 속성 편집도 씀. 문장이 없는 변경은 빈 미리 보기 대신 알리고 되돌림([swing-object-properties.md](swing-object-properties.md)).
- 2026-11-13 끌어서 이름 넣기(앱 변경 #112): 트리 끌기(복사만), 쿼리 편집기가 놓은 자리에 한 실행 취소 단계로 넣음. SQL Server·PostgreSQL·MariaDB·Oracle에서 실제 마우스 끌기로 확인.
- 2026-11-13 놓는 창에 맞춘 이름(#112 검토): 같은 연결의 쿼리 창이 개체의 DB에 있으면 DB.스키마.개체에서 DB를 뺌(SQL Server `dbo.t`). 다른 꼴의 이름·다른 창은 그대로.
- 2026-11-15 Altibase 계열 테이블스페이스: 삭제 확인의 내용·데이터 파일 확인란, 유지 관리 명령 온라인·오프라인·자동 확장 설정·데이터 파일 설정(앱 변경 #126, [altibase.md](altibase.md) "테이블스페이스 관리").
- 2026-11-15 Oracle 테이블스페이스: 삭제 확인의 세 확인란, 이름 바꾸기, 유지 관리 명령 온라인·오프라인·읽기 전용·읽기 쓰기·데이터 파일 설정(앱 변경 #127, [oracle-storage.md](oracle-storage.md)). 데이터 파일 설정 툴팁의 문장을 두 DB에 맞게 `ALTER ... DATAFILE ...`로 바꿈.
- 2026-11-15 PostgreSQL 테이블스페이스 이름 바꾸기(앱 변경 #129, [swing-object-properties.md](swing-object-properties.md) "PostgreSQL 테이블스페이스").
- 2026-11-15 SQL Server 파일 그룹·파일: 유지 관리 명령 기본 파일 그룹으로 설정·읽기 전용·읽기 쓰기·파일 설정, 파일 그룹·파일의 삭제·이름 바꾸기(앱 변경 #128, [mssql-storage.md](mssql-storage.md)).
- 2026-11-16 메뉴 항목은 노드의 종류에 해당할 때만 보이고 지금 할 수 없으면 꺼짐: 이름 바꾸기·삭제의 조건을 종류(`appliesRename`·`appliesDelete`)와 지금 상태(`canRename`·`canDelete`)로 나눔, 이름 복사·SQL 생성은 해당할 때만 보임(앱 변경 #137, [context-menus.md](context-menus.md)).
- 2026-11-22 DDL 명령의 취소와 권한 오류: 취소한 생성은 결과를 열지 않음, 권한 오류의 첫 줄(앱 변경 #159, [swing-routines.md](swing-routines.md) "DDL 권한과 취소").
- 2026-11-22 행을 쓰는 생성기(INSERT·UPDATE·DELETE·MERGE)가 객체의 데이터 기능을 물음: 큐에 서버가 거절하는 문장이 나오지 않음(앱 변경 #157), 위 "행을 쓰는 생성기".
- 2026-11-24 "상위 1000개 행 선택"이 Oracle·Altibase·ShardSphere에서 제한 없는 SELECT를 열던 것을 고침: 스크립트만의 변환 종류 `SCRIPT_ROW_LIMIT`
  (`LIMIT n`, Oracle 12c 이상 `FETCH FIRST n ROWS ONLY`), 변환기가 없는 데이터 원본 표(앱 변경 #183), 위 "행 수 제한".
- 2026-11-25 SQL Server의 DDL 보기·CREATE 대상·Copy Special DDL·Generate SQL DDL(객체 하나) 글이 `USE` 배치로 시작(`ObjectScripts`, `SourceScripts.inObjectDatabase`,
  `chromite/ddl-text-runs-as-pasted`, [swing-query-commands.md](swing-query-commands.md) "저장 루틴 DDL 글을 그대로 실행"). 회귀 테스트는 실행하지 않았다.
- 2026-11-25 뷰 DDL 글의 객체 이름 줄을 한 번만 보임(`DBStructUtils.withoutObjectNameComment`, `chromite/ddl-name-comment-once`), 위 "DDL 글의 객체 이름 줄".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 뷰 DDL 보기·CREATE 대상·선택하여 복사(DDL)·SQL 생성 ▸ DDL, 스키마 DDL(PostgreSQL·SQL Server).
- 2026-11-28 새 쿼리·상위 1000개 행 선택·스크립팅 ▸ 새 쿼리 편집기 창·SQL 생성·삭제와 이름 바꾸기의 "쿼리 창에서 열기"가 연 창이 개체의 DB/스키마에서 돎
  (`chromite/postgres-open-in-object-database`, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "개체에서 연 창의 DB"). 전에는 연결의 기본 DB에서 열려
  PostgreSQL에서 다른 데이터베이스 표의 SELECT가 기본 DB의 같은 이름 표를 읽었다. 회귀 테스트는 실행하지 않았다.
- 2026-12-01 SQL 생성 ▸ DDL(SQL Server 객체 하나)·스크립팅 ▸ CREATE 대상 ▸ 새 쿼리 편집기 창이 연 창이 객체의 DB에서 돎(`QueryWindows.openPlacedScript`,
  `chromite/scripting-create-own-session`, 앱 변경 #199, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창").
  전에는 주 세션을 함께 쓰는 창에서 글의 `USE`가 공유 세션을 옮겼다. 회귀 테스트는 실행하지 않았다.
- 2026-12-01 삭제·이름 바꾸기·속성·새 개체 미리 보기의 "쿼리 창에서 열기"와 SQL 생성 ▸ CALL(SQL Server): 글이 주 세션의 곳 밖으로 세션을 옮기면 창이
  `QueryWindows.openMovingScript`·`openPlacedScript`로 열려 주 세션을 함께 쓸 때 자기 세션에서 돎(`chromite/preview-scripts-own-session`, 앱 변경 #202,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창"). 전에는 가운데 문장이 취소·실패하면 공유 세션이 개체의 곳에 남았다. 회귀 테스트는 실행하지 않았다.
- 2026-12-02 데이터베이스·스키마 삭제의 "쿼리 창에서 열기" 창이 그것이 든 곳에서 돎(`ExplorerObjectCommands.getWindowPlace`), 자기 세션을 가진 PostgreSQL DB의
  삭제 "실행"이 연결의 기본 DB의 문맥에서 함(`getDropContextObject`) (`chromite/drop-database-preview-window`, 앱 변경 #216,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "지우는 DB·스키마의 미리 보기 창"). 전에는 SQL Server 창이 3702, PostgreSQL 창이 "cannot drop the currently
  open database", PostgreSQL 실행이 "연결이 닫혔습니다"로 실패했다. 회귀 테스트는 실행하지 않았다.
- 2026-12-02 SQL 생성 ▸ CALL(SQL Server): 루틴마다 `USE` 배치와 호출 배치를 `GO`로 끝냄, OUTPUT 매개 변수를 변수로 넘김, 함수는 SELECT로 부름
  (`chromite/mssql-call-several`, 앱 변경 #215, 위 "SQL 생성 ▸ CALL의 SQL Server 글"). 전에는 프로시저 둘 이상이면 134, OUTPUT이 있으면 201, 함수는 8114·2809였다.
  회귀 테스트는 실행하지 않았다.
- 2026-12-02 SQL Server 뷰의 DDL 보기·CREATE 대상·SQL 생성 ▸ DDL·스키마 비교 글이 `CREATE VIEW`(전에는 `ALTER VIEW`), 수정·ALTER 대상은 그대로 `ALTER VIEW`
  (`chromite/mssql-view-create-to`, 앱 변경 #219, 위 "SQL Server 뷰의 CREATE 글"). 회귀 테스트는 실행하지 않았다.
- 2026-12-02 PostgreSQL 데이터베이스(연결의 기본 DB가 아닌 것) 이름 바꾸기: 실행과 "쿼리 창에서 열기" 창이 연결의 기본 DB에서 돎(`getChangeContextObject`,
  #216의 `getDropContextObject`를 함께 씀, `getWindowPlace`), 실행 전에 그 DB의 Chromite 세션을 닫음(`PostgreDatabaseManager.RenameDatabaseAction`)
  (`chromite/pg-rename-database-context`, 앱 변경 #227, "PostgreSQL 데이터베이스 이름 바꾸기"). 전에는 "current database cannot be renamed"로 실패했다.
  창의 실행은 여전히 그 DB의 세션 때문에 거절된다. 회귀 테스트는 실행하지 않았다.
- 2026-12-03 SQL 생성 ▸ CALL(MySQL·MariaDB): 프로시저의 `{ CALL … }` 뒤에 `;`를 둠(`MySQLDialect.generateStoredProcedureCall`)
  (`chromite/mysql-generate-call-many`, 앱 변경 #228, 위 "SQL 생성 ▸ CALL의 MySQL·MariaDB 글"). 전에는 프로시저 뒤에 루틴이 더 오면 F5가 한 문장으로 보내
  1064 등으로 실패했다. 회귀 테스트는 실행하지 않았다.
- 2026-12-05 "PostgreSQL 데이터베이스 이름 바꾸기"의 "남은 것"에서 중단된 채 남는다는 줄을 고침: 실제로는 기록되지 않은 롤백 때문에 표시만 그랬고, 이제 그 롤백을
  기록한다. [transactions.md](transactions.md) "실패한 개체 저장의 트랜잭션"(`chromite/pg-manual-commit-guidance`, 앱 변경 #230)
- 2026-12-06 SQL 생성 ▸ CALL(SQL Server): DB·스키마·루틴 이름을 방언의 `quoteIdentifier`로 씀(`chromite/small-code-findings-265`, 앱 변경 265,
  위 "SQL 생성 ▸ CALL의 SQL Server 글"). 전에는 이름에 `]`가 있으면 911·102로 실패했다. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 열 삭제의 종속 개체(확인 창 목록, 열보다 먼저 지움)와 스크립팅 ▸ DROP 대상(`chromite/port-explorer-object-commands`, 앱 변경 360 P02 W7,
  위 "열 삭제의 종속 개체"·"Script as ▸ DROP 대상"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 SQL Server 키를 지운 뒤 같은 이름의 인덱스가 새로 고칠 때까지 모델(Indexes 폴더, CREATE 대상)에 남던 것을 고침: 키의 삭제 명령이 인덱스 캐시에서도 뺌
  (`SQLServerUniqueKeyManager`, `chromite/mssql-dropped-key-index-cache`, 앱 변경 374, 위 "SQL Server 키를 지운 뒤 남던 인덱스"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "유지 관리 명령"의 도구 설정: TRUNCATE·구체화된 뷰 새로 고침 옵션(결정 D54)이 아직 없음과 그 까닭을 적음(앱 변경 380,
  `chromite/port-postgresql-command-options`). 코드는 바꾸지 않았다.
- 2026-12-15 유지 관리 명령의 옵션: TRUNCATE(PostgreSQL ONLY·RESTART IDENTITY·CASCADE, Oracle REUSE STORAGE, MySQL·MariaDB 외래 키 검사 끄기)와
  구체화된 뷰 새로 고침(PostgreSQL WITH NO DATA, Oracle 새로 고침 방식)을 미리 보기 창 안에 둠(`chromite/port-maintenance-command-options`, 앱 변경 383, 결정 D54,
  위 "유지 관리 명령"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 열 순서 바꾸기: 위로 이동·아래로 이동, MySQL 순서 문장의 AFTER 열을 명령의 새 위치로 찾음
  (`chromite/port-mysql-column-order`, 앱 변경 368, 위 "열 순서 바꾸기"). 회귀 테스트는 실행하지 않았다.
- 2026-12-16 열 순서 바꾸기: 맨 위로·맨 아래로 이동, 한 표의 여러 열을 함께 옮기기(미리 보기 하나), MySQL·Firebird 순서 문장을 명령의 형제 목록 순서에서 만듦
  (`chromite/port-column-order-top-bottom`, 앱 변경 426, P28, 위 "열 순서 바꾸기"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 MariaDB·MySQL·PostgreSQL 키를 지운 뒤 같은 이름의 인덱스가, MariaDB·MySQL 키의 인덱스를 지운 뒤 키가 새로 고칠 때까지 모델에 남던 것을 고침
  (`MySQLConstraintManager`·`MySQLIndexManager`·`PostgreConstraintManager`, `chromite/key-drop-index-cache-mysql-postgresql`, 앱 변경 382,
  위 "MariaDB·MySQL·PostgreSQL 키를 지운 뒤 남던 인덱스"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 지운 개체가 스키마의 가상 Indexes·Triggers 폴더에 새로 고칠 때까지 남던 것을 고침: 제거 이벤트가 그 개체와 딸린 개체의 노드를 모두 뺌,
  추가 이벤트(취소한 삭제)는 그 개체를 담는 읽은 폴더에 다시 넣음(`DBNModel`, `DBNProjectDatabases`, `DBNDatabaseNode`,
  `chromite/mssql-schema-index-folder-after-drop`, 앱 변경 386, 위 "스키마의 가상 폴더에 남던 지운 개체"). 회귀 테스트는 실행하지 않았다.
- 2026-12-18 결과 표 머리글에서 끈 열 이름도 `DragNames`로 와서 같은 놓기 길로 들어감(앱 변경 330, 위 "끌어서 이름 넣기" 편집기 항목,
  [swing-grid-column-filters.md](swing-grid-column-filters.md) "열 이름을 편집기로 끌기"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 탐색기 "SQL 생성 ▸ MERGE"의 별칭: `AS`는 방언이 받을 때만, SET 대상은 별칭 없이. 결과 표 MERGE의 SET 대상도 같게(결함 466,
  `chromite/defect-466-copy-sql-merge`, 위 "SQL 생성 MERGE의 별칭"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 탐색기 SQL 생성 ▸ MERGE,
  결과 표 SQL 생성 ▸ MERGE).
- 2026-12-19 탐색기 "SQL 생성" 틀이 그대로 실행됨: 기본값 없는 날짜·이진·LOB 등의 자리는 `NULL`(전에는 `''`·`?`), 바꿀 열이 없는 테이블의 MERGE는
  `WHEN MATCHED`를 빼고 UPDATE·UPDATE FROM은 키 열을 SET, INSERT ON CONFLICT는 `DO NOTHING`(결함 469, `chromite/defect-469-sql-generator-text`,
  위 "SQL 생성 틀이 실행되도록"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 탐색기 SQL 생성의 INSERT·UPDATE·DELETE·MERGE·INSERT ON CONFLICT·
  UPDATE FROM, 결과 표 SQL 생성의 INSERT·UPDATE에서 결과에 없는 열의 값).
- 2026-12-19 PostgreSQL enum·bit·varbit·reg* 열(그 위의 도메인 포함)의 틀 자리는 `NULL`(`SQLGeneratorKindLiteral`), INSERT ON CONFLICT의 SET은 INSERT 열
  목록에서 뺀 identity·serial 열도 뺌(결함 475, `chromite/defect-475-pg-template-conflict`, 위 "SQL 생성 틀이 실행되도록"). 회귀 테스트는 실행하지
  않았다(영향받을 수 있는 기능: 탐색기 SQL 생성의 INSERT·UPDATE·DELETE·INSERT ON CONFLICT, 결과 표 SQL 생성의 INSERT·UPDATE에서 결과에 없는 열의 값).
- 2026-12-19 SQL Server uniqueidentifier 열(그 위의 별칭 형식 포함)의 틀 자리는 `NULL`(결함 477, `chromite/defect-477-transfer-conflict-placeholder`,
  위 "SQL Server uniqueidentifier의 자리"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: SQL Server 탐색기 SQL 생성의 INSERT·UPDATE·DELETE,
  결과 표 SQL 생성의 INSERT·UPDATE에서 결과에 없는 열의 값).
- 2026-12-19 "남은 것"의 PostgreSQL 배제 제약 인덱스 항목을 고침으로 표시, 키의 인덱스 삭제 거절에 배제 제약의 인덱스 포함 (결함 479,
  `chromite/defect-479-pg-table-ddl-constraint-trigger`)
- 2026-12-19 오버로드된 루틴의 이름: 삭제 확인·이름 바꾸기 질문·변경 오류·Object Details 탭 설명·DDL 탭·Execute Procedure·디버거·Modify 오류에 인자 목록을 붙임
  (`ObjectExplorerPanel#getObjectFullName`, 결함 494, `chromite/defect-494-overload-names`, 위 "오버로드된 루틴의 이름"). 회귀 테스트는 실행하지 않았다
  (영향받을 수 있는 기능: 삭제·이름 바꾸기 확인과 오류, Object Details 탭 설명, View DDL, Execute Procedure, 프로시저 디버거, Modify·Go to Source 오류, Find Objects 전체 이름).
- 2026-12-19 MERGE가 없는 DB(MySQL·MariaDB·SQLite, TiDB 등 그 방언을 쓰는 드라이버)의 탐색기 "SQL 생성"에서 MERGE를 뺌: 방언 확장 속성 `mergeStatement=false`와 `tableMerge`의
  조건, 부모 방언 속성 물려받기(`chromite/defect-498-merge-menu`, 결함 498, 위 "MERGE가 없는 DB의 MERGE 메뉴"). 회귀 테스트는 실행하지 않았다.
- 2026-12-20 SQL Server·Altibase 계열에서 뷰 앞의 객체 이름 줄을 쓰지 않음(`SQLDialect.isCommentBeforeCreateStored`, 작업 586,
  `chromite/task-586-no-view-name-comment`), 위 "이름 줄을 쓰지 않는 서버". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server·Altibase·
  ShardSphere 뷰의 DDL 탭·View DDL·Script as ▸ CREATE·Generate SQL ▸ DDL, SQL Server 스키마 DDL, Agent DDL 도구.
- 2026-12-20 "이름 줄을 쓰지 않는 서버"의 여러 개체 글 `GO` 한계가 고쳐졌음을 적음(작업 590, [table-list-ddl.md](table-list-ddl.md) "배치 구분자")
- 2026-12-26 PostgreSQL INSERT ON CONFLICT·UPDATE FROM·DELETE USING도 데이터 기능을 물음(작업 761, `chromite/task-761-mview-read-only`), 위 "행을 쓰는 생성기". 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: PostgreSQL 계열 탐색기의 SQL 생성 메뉴.
- 2026-12-27 유지 관리 명령을 문장 사이에서 취소하면 수동 커밋은 롤백하고, 되돌릴 수 없는 문장은 적용한 것과 적용하지 않은 것을 알림. 전에는 앞의 문장을 커밋하고 다 실행한 것처럼
  끝났다(작업 836, `chromite/task-836-security-cancel`, [swing-security.md](swing-security.md) "실행 중 취소"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 유지 관리 명령 전체.
- 2026-12-27 삭제·이름 바꾸기 등을 문장 사이에서 취소하면 다 된 것처럼 끝나지 않고 적용한 문장과 적용하지 않은 문장을 알림(작업 837, `chromite/task-837-designer-cancel`), 위 "실행 중 취소".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 개체 탐색기의 삭제·이름 바꾸기·이동·새 개체·속성.
- 2026-12-27 MySQL·MariaDB 생성 열의 순서를 바꿀 수 있음(작업 845, 위 "생성 열"). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 여러 개체 가운데 하나가 실패하면 앞에 적용한 문장도 알리고, 실행 중인 문장의 취소를 실패로 보이지 않게 함(작업 844, `chromite/task-844-explorer-partial`), 위 "실행 중 실패".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 개체 탐색기의 삭제·이름 바꾸기·이동·새 개체·속성, 유지 관리 명령, 보안 창의 실행, 테이블 디자이너의 저장, 데이터 가져오기와
  복사의 대상 테이블.
- 2026-12-28 삭제·이름 바꾸기 등을 보내기 전에 테이블이 서버에서도 그 테이블인지 물음(작업 1093, `chromite/task-1093-explorer-target`), 위 "바꿀 테이블을 서버에 묻기". 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 개체 탐색기의 삭제·이름 바꾸기·이동·새 개체·속성, 테이블 디자이너의 저장.
- 2026-12-28 Oracle에서는 그 테이블인지를 객체 번호로 봄(작업 1111, `chromite/task-1111-oracle-object-id`), 위 "바꿀 테이블을 서버에 묻기". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: Oracle의 개체 탐색기 삭제·이름 바꾸기·새 개체·속성, 테이블 디자이너의 저장.
- 2026-12-29 MySQL, MariaDB, SQLite에서 읽은 뒤 바뀐 테이블의 삭제와 이름 바꾸기를 거절함(작업 1112, `chromite/task-1112-table-sign`), 위 "객체 번호가 없는 DB의 삭제와 이름 바꾸기".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 개체 탐색기의 테이블 목록, 삭제, 이름 바꾸기.
- 2026-12-29 INNER JOIN·SIMPLE JOIN 생성: 이름으로 짝지은 복합 키의 조건을 AND로 잇고, INNER JOIN의 테이블 이름이 이름 옵션을 따름(작업 1171,
  `chromite/task-1171-join-generators`, 위 "조인 생성"). 양쪽이 모두 키 전체인 열 하나는 짝짓지 않고, 간단한 SQL에서 주석 뒤에 줄을 바꿈. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 개체 탐색기의 SQL 생성 ▸ INNER JOIN, SIMPLE JOIN.
