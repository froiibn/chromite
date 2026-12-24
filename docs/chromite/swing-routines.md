# Swing 루틴 명령: 프로시저 실행, 컴파일, 컴파일 오류 줄, 패키지 루틴으로 가기, DDL 형식, 구조 검증

## 목적

SWT 감사([swt-parity-audit.md](swt-parity-audit.md))의 4순위 루틴 묶음(`chromite/p4-routines`)이다. 저장 프로시저·함수를 다루는 매일 작업 가운데
SWT에 있었지만 Swing에 없던 것을 옮긴다.

| 감사 행 | 기능 | 이전 상태 |
|---|---|---|
| B-S42 | Execute Procedure…: 매개 변수 값(IN·OUT·IN OUT)을 받아 방언에 맞는 호출 스크립트를 만들고 쿼리 창에서 실행 | 없음 |
| D-O11 | 탐색기에서 Oracle 저장 코드 컴파일(Compile), 오류 목록, 오류 줄로 가기 | 일부(Maintenance의 무효 개체만) |
| D-O12 | Modify(직접 쓴 CREATE 포함) 뒤 `ALL_ERRORS`의 오류를 편집기 줄에 보이기 | 일부(드라이버 경고만) |
| D-O13 | 패키지 안 프로시저 → 소스 위치로 가기(Go to Source Code) | 없음 |
| D-O14 | View DDL의 DDL 형식(전체 / 저장소 제외 / 간단히) | 일부(형식 고르기 없음) |
| D-O20 | 테이블 구조 검증(VALIDATE STRUCTURE) | 없음 |
| D-A5 | Altibase TRUNCATE, 구체화된 뷰 새로 고침 | 없음 |
| D-A6 | Altibase 뷰·프로시저·패키지 컴파일 | 없음 |

## 화면

| 위치 | 항목 | 대상 |
|---|---|---|
| Object Explorer 오른쪽 클릭(Modify 아래) | **Execute Procedure…** | 저장된 프로시저·함수(모든 드라이버). 늘 보이고 맞지 않는 노드에서는 꺼진다 |
| 같은 곳 | **Go to Source Code** | Oracle 패키지 안의 프로시저·함수에서만 보인다 |
| 오른쪽 클릭(유지 관리 명령 묶음) | **Compile** | Oracle 프로시저·함수·패키지·뷰·구체화된 뷰·트리거·사용자 형식, Altibase 뷰·프로시저·함수·패키지. 고른 개체가 모두 대상일 때만 보인다 |
| 같은 곳 | Truncate Table… / Refresh Materialized View | 기존 명령([swing-explorer-object-actions.md](swing-explorer-object-actions.md) "유지 관리 명령")에 Altibase 테이블·구체화된 뷰를 더함 |
| View DDL 탭 머리글 오른쪽 | **DDL format** 콤보 | Oracle 테이블·뷰·구체화된 뷰 |
| Maintenance…(테이블) | **Validate Structure** 동작과 Indexes 선택(테이블만, CASCADE, CASCADE FAST, CASCADE ONLINE) | Oracle 테이블 |
| 쿼리 창 Messages 탭과 편집기 | 컴파일 오류 줄(빨강), 오류 줄 배경 | Oracle에서 저장 단위·뷰를 만든 CREATE 문 |

- 화면 문구는 `RoutineMessages`(새 묶음), `ObjectMaintenanceMessages`(Compile), `CoreMessages`(DDL 형식), 모델의 `MaintenanceMessages`(구조 검증)다. 영어 기본, 한국어 `_ko`.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model.admin` | `routines.ProcedureCallScript` (새) | 실행 대화상자의 매개 변수 고르기와 방언별 호출 스크립트 |
| `model.admin` | `oracle.OracleCompileErrors` (새) | `ALL_ERRORS` 읽기, CREATE 머리글 해석(형식·스키마·이름), 오류 줄을 스크립트 위치로 바꾸기 |
| `model.admin` | `objects.ObjectMaintenanceActions` | `COMPILE` 동작, Altibase TRUNCATE·새로 고침·컴파일 도구, 컴파일 뒤 상태 다시 읽기(`refreshObjectStates`), 오류 읽기(`readCompileErrors`) |
| `model.admin` | `oracle.OracleMaintenanceDialect` | `validate` 동작 |
| `ui.swing` | `RoutineCommands` (새) | Execute Procedure…, Go to Source Code, 컴파일 오류에서 Modify 창 열기 |
| `ui.swing` | `ExecuteProcedureDialog` (새), `RoutineArgumentTable` (새) | 실행 대화상자. 인수 표는 디버거 시작 대화상자에서 옮겨 함께 쓴다 |
| `ui.swing` | `CompileErrorsDialog` (새) | 컴파일 결과(개체, 형식, 줄, 열, 메시지)와 오류로 가기 |
| `ui.swing` | `ObjectMaintenanceCommands` | Compile 메뉴 항목과 결과 처리 |
| `ui.swing` | `SqlEditorPanel` | Oracle CREATE 뒤 컴파일 오류 줄, `showSourcePosition`(고르기·오류 줄 표시) |
| `ui.swing` | `DdlViewerPanel`, `ObjectScripts` | DDL 형식 콤보와 형식별 DDL |
| `ui.swing` | `ObjectExplorerPanel`, `MainFrame`, `SourceEditCommands`, `SourceScripts`, `DebugStartDialog` | 연결 지점(메뉴, `openSourceScript`의 위치 인수, `showDdl`의 형식 인수, 문맥 맞추기 공유, 인수 표 공유) |

- MANIFEST: `ext.altibase`가 `tasks` 패키지를 내보낸다(Altibase 도구 처리기). `model.admin`이 `routines` 패키지를 내보낸다. 새 번들 의존은 없다.

## 설계 결정과 이유

### Execute Procedure… (B-S42)

- **SWT와 다른 점:** SWT "Execute procedure"(`SQLEditorHandlerRunProcedureConsole`)는 방언의 호출문 생성기(`generateStoredProcedureCall`)로
  `:이름` 매개 변수가 든 호출문을 콘솔에 열고 실행할 때 값을 물었다. OUT 값은 볼 수 없었다. Swing은 SSMS "Execute Stored Procedure"처럼 대화상자에서
  값을 받아 값이 든 스크립트를 만들고 OUT·IN OUT 값과 반환 값을 보이게 한다. 실행은 새 쿼리 창의 F5와 같은 경로라 실행 제한·결과·Messages·
  트랜잭션 표시가 다른 쿼리와 같고, 사용자가 스크립트를 고쳐 다시 실행할 수 있다.
- **값 규칙:** 디버거 시작 대화상자와 같은 SQL 식(`10`, `'text'`, `NULL`)이다. 비어 있으면 NULL이다. SQL Server는 `DEFAULT`를 쓰면 매개 변수의 기본값이다
  (T-SQL 프로시저의 기본값은 `sys.parameters`에 없어 미리 채울 수 없다).
- **기본 단추:** 실행 단추가 루틴을 실행하므로 기본 단추는 취소다(확인의 취소 기본 규칙). "Open in Query Window"는 실행하지 않고 연다.
- **DB·스키마:** 새 창은 개체에서 연 다른 창과 같은 길(`openCallScript(연결, 루틴, …)`, 그 안에서 `setRestoredDefaults`)로 루틴의 DB·스키마에서 열린다.
  어느 세션도 옮기지 않는다. 창마다 자기 세션이면 그 세션을 루틴의 DB·스키마로 열고(PostgreSQL은 다른 DB의 루틴도 그 DB에서), 주 세션을 함께 쓰는
  PostgreSQL 창은 그 DB의 주 세션을 함께 쓴다(스키마는 바꾸지 않음). 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle 창은 루틴의 DB/스키마가 그 세션과 다르면
  첫 실행에서 그 창만 자기 세션을 연다(2026-11-29, SQL Server 호출 글의 `USE` 배치가 공유 세션을 옮기던 것). 호출문은 루틴 이름을 스키마까지 쓰므로 맞는 루틴을 부른다. PostgreSQL 루틴 본문의 스키마 없는
  이름은 호출한 세션의 `search_path`로 풀리므로, 공유 세션의 스키마가 루틴의 스키마가 아니면 창은 실행하지 않고 "먼저 창의 스키마 목록에서 {0}을(를) 고르십시오."를
  낸다(실행마다, F5 포함, `SqlEditorPanel.setRunDefaults`)
  ([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창").
- **재사용:** 인수 표는 디버거 시작 대화상자의 표를 `RoutineArgumentTable`로 옮겨 함께 쓴다. 형식 칸은 매개 변수 자신의 길이·정밀도를 보이게 바꿨다
  (전에는 데이터 형식 이름이라 SQL Server에서 `nvarchar(4000)`, `decimal(38,38)`처럼 선언과 달랐다). 스칼라 함수와 테이블 반환 함수의 구분은
  #122의 `SQLDialect.isCallStatementTarget`을 쓴다(일반 공급자의 SQL Server는 카탈로그에서 읽은 함수 결과 종류,
  [model-fixes.md](model-fixes.md) "일반 SQL Server 모델의 Execute Procedure"). Oracle 변수 선언은 Oracle 디버거(`OracleDebugCall`)와 같은 규칙이다(그 클래스는 디버그 번들의
  내부 클래스이고 바인드 변수로 돌려받는 구조라 그대로 쓰지 않았다).

방언별 스크립트(값은 예):

| DB | 프로시저 | 함수 | OUT 값 |
|---|---|---|---|
| SQL Server(일반 공급자의 SQL Server 드라이버 포함, Sybase 제외) | `USE db` / `GO` / `DECLARE @return_value int;` / OUTPUT 매개 변수마다 `DECLARE @b int = NULL;` / `EXEC @return_value = dbo.p @a = 21, @b = @b OUTPUT;` / `SELECT @b AS [@b];` / `SELECT @return_value AS [Return Value];` / `GO` | 스칼라 `SELECT dbo.f(1, 2) AS [Return Value];`, 테이블 반환 `SELECT * FROM dbo.f(1);` | 결과 표 |
| PostgreSQL | `CALL s.p(5, 'abc', NULL);`(OUT 자리 NULL) | `SELECT * FROM s.f(2, 40);` | 서버가 돌려준 결과 행 |
| Oracle | `DECLARE v_1 VARCHAR2(32767); … BEGIN S.P(A => 7, B => v_1, …); DBMS_OUTPUT.PUT_LINE('B = ' \|\| v_1); END;` | `v_result := S.F(…)` 뒤 `PUT_LINE('Return Value = ' …)` | Messages 탭(DBMS_OUTPUT, 기본 켬) |
| MySQL/MariaDB | `SET @c = 'hey';` / `CALL db.p(4, @b, @c);` / `SELECT @b AS b, @c AS c;` | ``SELECT db.f(5, 6) AS `Return Value`;`` | 결과 표 |
| Altibase | Oracle과 같은 익명 블록, 출력은 `PRINTLN`, 변수는 매개 변수의 선언 형식 | OUT이 없으면 `SELECT S.F(3, 4) AS "Return Value" FROM DUAL;` | Messages 탭 |
| 그 밖의 드라이버 | 방언의 실행 키워드(`CALL` 등), OUT 자리 NULL | `SELECT f(…)`(+ 방언의 DUAL) | 받지 않음(대화상자가 알림) |

- Oracle BOOLEAN은 `TRUE`/`FALSE` 글자로, REF CURSOR·레코드·컬렉션·객체는 그 형식으로 받되 값 대신 "(형식)"을 쓴다(디버거와 같음).
- Oracle·Altibase 블록 끝에 `/` 줄을 두지 않는다. 처음에는 넣었는데 Oracle 쿼리 창이 `END;`에서 블록을 끝내고 `/`를 따로 보내 ORA-00900이 났다
  (실행으로 확인). 뺀 뒤 Oracle·Altibase 모두 다시 실행해 확인했다.
- Altibase `EXEC p(1, NULL, 'x')`는 OUT 자리 NULL을 ERR-31147로 거부해(7.3에서 확인) 익명 블록을 쓴다.

### 컴파일 (O11, A6)

- 문장은 SWT와 같다. Oracle은 SWT Compile(`CompileHandler.compileUnit`)이 쓰던 모델의 `OracleSourceObject.getCompileActions`(패키지는 `COMPILE` + `COMPILE BODY`),
  Altibase는 SWT 도구(`AltibaseToolViewCompile`·`ProcedureCompile`·`PackageCompile`)의 문장이다.
- 흐름은 기존 유지 관리 명령과 같다: 스크립트 미리 보기(취소 기본, DDL 암시적 커밋 안내) → 열린 트랜잭션 질문 → 대상 인스턴스의 격리된 연결에서 실행.
  SWT는 기본 실행 문맥(사용자 세션)에서 실행했다.
- 실행 뒤(실패해도) 객체 상태(`DBPStatefulObject.refreshObjectState`)를 다시 읽고 바뀌었으면 탐색기에 알린다(SWT와 같음).
- Oracle 컴파일 오류는 예외가 아니라 경고로 오므로 `ALL_ERRORS`를 읽어 `CompileErrorsDialog`에 보인다. 오류가 없으면 "오류 없이 컴파일" 알림이다.
  Altibase는 컴파일 오류가 예외로 온다(ERR-31031 등, 7.3에서 확인). 그 오류 대화상자가 결과다.
- **오류로 가기:** 객체 편집기가 없으므로 그 객체의 Modify 창을 열고 오류 줄을 빨간 배경으로 표시하고 고른 오류부터 그 줄 끝까지 고른다
  (커서 줄의 현재 줄 색이 오류 색을 덮어서 고르기로 위치를 보인다). 줄 번호는 스크립트 안의 그 단위(패키지 선언·본문)가 시작하는 곳을 기준으로 바꾼다.
- 범위 밖: Oracle `OracleDataType.getCompileActions`는 형식 컴파일의 객체 종류를 VIEW로 적는다(모델 버그). 오류 읽기는 이 값을 쓰지 않고 객체 클래스로
  형식(TYPE, TYPE BODY)을 정해 영향이 없다. 고치지 않았다.

### 쿼리 창의 컴파일 오류 줄 (O12)

- Oracle에서 저장 단위(PROCEDURE, FUNCTION, PACKAGE [BODY], TYPE [BODY], TRIGGER)나 VIEW·MATERIALIZED VIEW를 만든 CREATE 문이 성공하면, 그 문장의 세션에서
  `ALL_ERRORS`를 읽어 Messages 탭에 "PROCEDURE S.P was created with compilation errors:"와 줄마다 "Line 6, Column 3: PLS-00201: …"(편집기 줄·열)를 쓰고,
  오류 줄을 빨간 배경으로 표시한다. ERROR가 있으면 실행이 오류로 끝나 Messages 탭이 앞으로 온다. 표시는 다음 실행에서 지운다.
- Modify 창만이 아니라 모든 Oracle 쿼리 창이다. 근본 원인이 쿼리 창이 경고(ORA-17110)만 보이고 오류 내용을 읽지 않는 것이기 때문이다.
- **줄 기준(23ai에서 확인):** 저장 단위는 형식 키워드(`PROCEDURE p …`)가 있는 줄이 1이다(`CREATE OR REPLACE`가 앞 줄에 있어도). 트리거는 트리거 본문의
  PL/SQL 블록(`DECLARE`/`BEGIN`)이 있는 줄이 1이다. 1번 줄의 열은 같은 줄 앞부분 길이를 더한다.
- 머리글은 정규식으로 읽는다(앞의 주석·공백, `OR REPLACE`, `[NO] FORCE`, `EDITIONABLE` 등, 스키마가 붙은 이름, 따옴표 이름). 스키마가 없으면 세션의
  `CURRENT_SCHEMA`(Modify 창의 `ALTER SESSION SET CURRENT_SCHEMA` 뒤).
- 읽기는 SELECT라 트랜잭션을 시작하지 않는다.

### Go to Source Code (O13)

- SWT `PackageNavigateHandler`처럼 패키지를 열고 루틴 머리글(주석 줄이 아닌 줄의 `PROCEDURE 이름`)을 찾는다. Swing에는 객체 편집기가 없어 패키지의 Modify 창을
  열고 본문(없으면 선언)에서 고른다. 겹친 루틴은 겹침 번호(`OVERLOAD`) 순서의 머리글이다(SWT는 늘 첫 번째).

### DDL 형식 (O14)

- SWT DDL 탭 콤보(`OracleEditorUtils.addDDLControl`)와 같다. 고른 형식은 연결의 현재 DDL 형식(`oracle.ddl.format`, 테이블이 읽음)이 되고 생성기 옵션으로도
  넘긴다(뷰·구체화된 뷰가 읽음). 그래서 Script as CREATE에도 쓰인다(SWT와 같음).

### 구조 검증 (O20)

- 모델 도구 `OracleToolTableValidateStructure`(SWT "Validate structure")와 같은 `ANALYZE TABLE … VALIDATE STRUCTURE [CASCADE | CASCADE FAST | CASCADE ONLINE]`을
  유지 관리 대화상자의 테이블 동작으로 넣었다(미리 보기, 확인, 별도 자동 커밋 연결). ONLINE이 아니면 쓰기를 막는다는 경고를 보인다.
  남의 스키마는 ANALYZE ANY가 필요하다(통계 수집과 같은 확인).

### Altibase TRUNCATE·구체화된 뷰 새로 고침 (A5)

- 모델의 Altibase 도구(`AltibaseToolTableTruncate`, `AltibaseToolMViewRefresh`) 문장을 기존 유지 관리 명령에 넣었다(`TRUNCATE TABLE`, `EXEC SYSTEM_.REFRESH_MATERIALIZED_VIEW('S', 'MV')`).
  Altibase는 DDL이 바로 커밋되므로 잘라내기 경고에 암시적 커밋 안내가 나온다(JDBC `dataDefinitionCausesTransactionCommit`).

## upstream 대비 변경점

- `ext.altibase` MANIFEST가 `tasks` 패키지를 내보낸다. 그 밖의 DBeaver 모델·드라이버 코드는 고치지 않았다.

## 확인 (2026-11-08)

빌드 `-Pproduct-chromite-swing`. Windows에서 앱 하나를 `CHROMITE_DATA`와 작업 공간을 스크래치에 두고 띄워(`-nl en`), 앱 안 시험 드라이버(EDT, OS 입력 없음)로
조작했다. 개체는 이 작업이 만든 스크래치 스키마(PostgreSQL `chr_p4r` 스키마, SQL Server·MariaDB `chr_p4r` DB, Oracle·Altibase `CHR_P4R` 사용자)에만 만들었다.

| DB | 확인한 것 | 결과 |
|---|---|---|
| PostgreSQL 17 | `p_out(a, INOUT c, OUT b)` 실행(5, 'abc') | `CALL chr_p4r.p_out(5, 'abc', NULL);` → 결과 행 c=`abc!`, b=10 |
| | `f_add(2, 40)`, `f_tab(3)`(OUT 열) | `SELECT * FROM chr_p4r.f_add(2, 40);` → 42, `SELECT * FROM chr_p4r.f_tab(3);` |
| SQL Server 2022 | `p_out @a, @b OUTPUT, @c OUTPUT`(21) | SSMS 모양 스크립트, 결과 표 `@b`=42, `@c`=`!`, Return Value 7, 프로시저 자신의 결과 표 |
| | `p_types`(nvarchar(max), decimal(10,2), datetime2(3) OUTPUT) | 변수 선언이 매개 변수와 같음(`nvarchar(MAX)`, `decimal(10,2)`, `datetime2(3)`) |
| | 스칼라 `f_add(1, 2)`, 인라인 테이블 함수 `f_tab(1)` | `SELECT dbo.f_add(1, 2) AS [Return Value];` → 3, `SELECT * FROM dbo.f_tab(1);` → 1행 |
| MariaDB 11 | `p_out(IN a, OUT b, INOUT c)`(4, 'hey'), `f_add(5, 6)` | b=8, c=`hey!`; 11 |
| Oracle Free 23ai | `P_OUT(A, B OUT, C IN OUT, F OUT BOOLEAN)`(7, 'ora') | Messages `B = 14`, `C = ora!`, `F = TRUE` |
| | Modify `P_BAD` → F5 | "PROCEDURE CHR_P4R.P_BAD was created with compilation errors:", "Line 6, Column 3: PLS-00201 …", 6번 줄 빨강, 실행 오류로 끝남 |
| | Modify 패키지 `PKG`(본문 오류) → F5 | "PACKAGE BODY … Line 15, Column 12: PLS-00201: identifier 'ZZ' …", 15번 줄 빨강 |
| | Modify 트리거 `TRG_BAD` → F5 | "Line 9, Column 8: PLS-00201: identifier 'UNDEFINED_X' …"(DECLARE 기준 4번 줄 → 편집기 9번 줄) |
| | Compile `P_BAD`, `PKG` | 미리 보기 `ALTER PROCEDURE … COMPILE;`, `ALTER PACKAGE … COMPILE;` + `COMPILE BODY;` → 결과 대화상자(줄 4·열 3, PACKAGE BODY 줄 8·열 12) → Go to Error가 Modify 창의 6번 줄(패키지 15번 줄)로 감 |
| | Go to Source Code `PKG2.TWICE`, 두 번째 `PKG2.OV`(겹침) | 본문의 `FUNCTION TWICE` 19번 줄 고름, 두 번째 `PROCEDURE OV` 고름(주석 줄 `-- PROCEDURE OV …`는 건너뜀) |
| | View DDL `T1`, 형식 Compact로 바꾸기 | 콤보가 다시 읽고 형식을 바꿈. 이 컨테이너에서는 메타데이터 세션의 `DBMS_METADATA.GET_DDL`이 ORA-38802로 실패해 모델이 일반 DDL로 대신한다(아래 "범위 밖") |
| | Maintenance… `T1` → Validate Structure, CASCADE / CASCADE ONLINE | 미리 보기 `ANALYZE TABLE "CHR_P4R"."T1" VALIDATE STRUCTURE CASCADE;`(ONLINE이 아니면 경고), 실행 "Done in 0.1 s." |
| Altibase 7.3 | Truncate Table… `T1`, Refresh Materialized View `MV1` | 경고에 "On Altibase, TRUNCATE commits implicitly", `TRUNCATE TABLE CHR_P4R.T1;`, `EXEC SYSTEM_.REFRESH_MATERIALIZED_VIEW('CHR_P4R', 'MV1');` → T1·MV1 0행(isql) |
| | Compile `V1`, `PKGA`, 무효 `P_DEP` | "compiled without errors" 두 번, `P_DEP`는 "Table or view was not found … 0003 : INSERT INTO T2" 오류 대화상자 |
| | Execute `P_OUT`(3, 'al'), `F_ADD(3, 4)` | Messages `B = 6`, `C = al!`; 결과 7 |

- 범위 밖에서 본 것(고치지 않음): 이 Oracle 23ai 컨테이너에서 View DDL·Script as CREATE의 테이블 DDL이 메타데이터 세션에서 ORA-38802("edition does not exist")로
  실패해 모델이 일반 DDL로 대신한다. 같은 사용자의 쿼리 창과 sqlplus에서는 `DBMS_METADATA.GET_DDL`이 된다. 이 작업의 변경과 상관없이 나는 오류다(첫 View DDL에서도 남).

## DDL 권한과 취소 (2026-11-22, 앱 변경 #159)

실사용자 보고: Oracle에서 조회 권한이 없는 계정으로 테이블의 "DDL 보기"를 하면 진행 창이 끝나지 않고 취소도 듣지 않았다(Oracle 버전, 스키마, 계정 권한은 모름).

- **재현(시험 VM Oracle 26ai Free 23.26, KO16MSWIN949 컨테이너; AL32UTF8 컨테이너는 PDB가 열리지 않아 못 씀).** 계정 다섯
  (`CHR_DDLP_OWN` 소유자, `_SEL` SELECT·EXECUTE만, `_INS` 테이블에 INSERT만(보이지만 SELECT 못 함), `_NONE` CREATE SESSION만,
  `_CAT` SELECT_CATALOG_ROLE) × 테이블·뷰·인덱스·시퀀스·패키지·프로시저·함수·트리거 × DDL 보기·스크립팅 ▸ CREATE 대상·SQL 생성 ▸ DDL.
  서버는 소유자가 아니고 SELECT_CATALOG_ROLE이 없으면 `DBMS_METADATA.GET_DDL`을 0.2초 안에 ORA-31603으로 거절한다(DUAL 같은 SYS 개체도).
  앱은 모든 경우 5초 안에 끝났다. **끝나지 않는 진행은 재현되지 않았다.** `EXECUTE ON DBMS_METADATA`는 PUBLIC에만 있어 시험 계정 하나에서 뺄 수 없어 시험하지 않았다.
- **취소가 듣지 않은 원인(재현됨).** 첫 `GET_DDL`(세션의 첫 호출은 2–4초)을 취소하면 문장은 ORA-01013으로 바로 멈추지만, `OracleUtils.getDDL`이
  이 SQLException을 "DBMS_METADATA를 쓸 수 없음"으로 보고 사전 뷰로 DDL을 새로 만들러 갔고(취소 전 확인의 `return ""`도 `DBStructUtils.getTableDDL`이
  같은 대체 경로로 보냄), 생성기는 취소된 모니터에서 멈추고 만든 데까지 돌려줘 **취소 뒤에 열이 없는 `CREATE TABLE … ( );` 탭이 열렸다.**
  권한이 없는 계정은 늘 이 대체 경로(ALL_* 사전 뷰 읽기 여러 번)를 타는데, 큰 사전에서는 이 읽기가 오래 걸린다(이 시험 DB는 작아 확인하지 못함).
- **고친 것.** `OracleUtils.getDDL`은 취소면 `DBInterruptedException`을 던지고 대신 만들지 않는다. `ObjectScripts.runGenerator`(DDL 보기, 스크립팅,
  SQL 생성, 선택하여 복사, DDL 형식 콤보가 모두 지나는 곳)와 `SourceScripts.generateAlter`(수정, ALTER 대상)는 모니터가 취소됐으면 결과를 버린다(모든 DB).
- **권한이 없을 때.** 테이블은 업스트림처럼 사전 뷰로 만든 DDL을 보이되, 맨 위에 서버의 거절(`-- DBMS_METADATA: ORA-31603: …`)과
  "이 계정이 읽을 수 있는 사전 뷰로 만들어 빠질 수 있음" 주석을 단다(저장소·권한 부여·트리거 본문이 빠짐). 대체 경로가 없는 인덱스 등은 기존 오류 창에
  첫 줄 "권한이 없어 개체 정의를 읽을 수 없습니다."와 서버 오류(코드, 글)를 보인다. `OracleDataSource.discoverErrorType`이 ORA-01031과 ORA-31603을
  권한 오류(`PERMISSION_DENIED`)로 알린다. 뷰는 전처럼 `ALL_VIEWS` 글로 대신한다(빠지는 것 없음).
- **지워진 개체(2026-12-25, 결함 708).** 목록을 읽은 뒤 지워진 개체도 서버의 답은 같은 ORA-31603이다. 그래서 지운 테이블의 DDL은 앞서 읽은 열(읽은 적이
  없으면 빈 괄호)로 만든 `CREATE TABLE`이었고, 지운 뷰·구체화된 뷰·인덱스의 오류는 첫 줄이 "권한이 없어 …"였다. 이제 ORA-31603이면 카탈로그
  (`DBA_OBJECTS`, 볼 수 없으면 `ALL_OBJECTS`)에서 개체를 찾고(`OracleUtils.checkObjectExists`), 없으면 `Table <이름> not found` 오류다(루틴·패키지·형식·
  트리거의 원본 읽기, 시퀀스와 같은 문구). 서버 오류를 원인으로 붙이지 않는다: 붙이면 그 코드가 다시 "권한 없음"으로 분류된다. 개체가 있으면 위의 대체
  DDL 그대로이고, 대체 DDL에 쓸 열이 하나도 없으면 서버의 오류를 올린다. 인덱스는 새로 읽기 옵션(`OPTION_REFRESH`)이면 다시 읽어, 한 번 읽은 뒤 지워진
  인덱스도 오류가 된다.
- **메뉴를 흐리게 하지 않은 이유.** 계정이 DDL을 읽을 수 있는지는 소유자인지, SELECT_CATALOG_ROLE·역할 활성 상태, DBMS_METADATA 실행 권한이 함께
  정한다. 연결할 때 모델이 읽어 둔 것으로는 확실히 알 수 없고(역할은 세션마다 켜고 끌 수 있음), 메뉴를 열 때마다 서버에 묻는 것은 규칙에 어긋난다.
  잘못 꺼진 명령이 더 나쁘므로 메시지로 알린다([context-menus.md](context-menus.md)).
- **확인(빌드한 앱, 스크래치 작업 공간, 앱 안 시험 드라이버).** 2048 파티션 테이블의 DDL 보기를 1초에 취소: `GET_DDL`이 ORA-01013으로 멈추고
  0.2초 뒤 진행 창이 닫힘, 대체 DDL 읽기 없음, 탭이 열리지 않음, 다음 요청은 정상(고치기 전: 취소 뒤 열 없는 `CREATE TABLE` 탭이 열림).
  PostgreSQL 뷰를 다른 세션이 `ACCESS EXCLUSIVE`로 잠근 채 DDL 보기를 취소: `pg_get_viewdef`가 멈추고 0.2초 뒤 창이 닫힘, 탭 없음.
  권한이 없는 계정(SEL·INS)의 인덱스는 오류 창 첫 줄이 권한 문구(한국어·영어), 테이블 DDL은 두 줄 머리 주석만 늘고 나머지는 고치기 전과 바이트가 같음,
  뷰·시퀀스·패키지·프로시저·함수 DDL은 고치기 전과 같음. DDL 문장은 모두 연결의 메타데이터 문맥(Query Manager `META`)에서 돌아 쿼리 창의 세션을 쓰지 않는다.
- **메타데이터 연결이 바쁠 때의 취소(2026-11-22, 앱 변경 #161에서 고침).** 메타데이터 연결이 다른 작업의 긴 문장으로 바쁠 때 DDL 요청은 드라이버의
  연결 잠금에서 기다리고, 취소는 Oracle에서 **다른 작업의 문장**을 멈추고 다른 드라이버에서는 아무것도 하지 못했다. 이제 기다리는 요청의 취소는 다른 문장에
  닿지 않고, 진행 창은 취소 1.5초 뒤 닫혀 사용자를 풀어 준다([cancel-busy-connection.md](cancel-busy-connection.md)).
- **바쁜 연결에서 창 전체가 멈추던 경로(2026-11-22, 앱 변경 #164에서 고침).** 진행 창 밖에도 바쁜 메타데이터 연결을 기다리는 경로가 하나 있었다.
  Refresh로 Oracle 스키마 목록(SQL Server는 데이터베이스의 스키마 목록)이 빈 사이 개체 탐색기가 기본 스키마를 굵게 그리려고 이벤트 스레드에서 목록을 읽어,
  취소 단추를 포함한 모든 창이 연결이 풀릴 때까지 멈췄다(무효화와 겹치면 영영). 이제 그리기는 DB를 읽지 않는다
  ([swing-explorer-productivity.md](swing-explorer-productivity.md) "기본값 굵게 표시").
- **남긴 것(고치지 않음).**
  - 소유자가 아닌 계정의 트리거 DDL은 `ALL_SOURCE`에 본문이 없어 `;`만 나오고, 패키지 본문은 말없이 빠진다(전부터 그랬음, 표시 없음).
  - 이 컨테이너의 ORA-38802([model-fixes.md](model-fixes.md) #30) 원인을 찾았다: 메타데이터 세션의 `OPTIMIZER_FEATURES_ENABLE='10.2.0.5'`
    (`OracleDataSource.initializeContextState`, "메타데이터 옵티마이저" 설정; JDBC로는 `'10.2.0.1'`로 같은 결과) 아래에서 23.26의 `DBMS_METADATA.GET_DDL`이 `DBMS_EDITIONS_UTILITIES`의
    ORA-01403 때문에 ORA-38802로 실패한다(같은 세션에서 `'23.1.0'`으로 되돌리면 됨). 그래서 이 서버에서는 소유자·SYSTEM도 사전 뷰 DDL을 받는다. 고치지 않았다.
    → 2026-11-22 앱 변경 #162로 고침: 23ai 이상에서 메타데이터 세션의 기본 옵티마이저 버전이 11.2.0.4다. 테이블 DDL은 서버가 만든 DDL(대체 DDL 머리 주석 없음),
    인덱스 DDL은 오류 창 대신 서버 DDL이다. 권한이 없어 서버가 거절하면(ORA-31603) 위 대체 DDL과 머리 주석은 그대로다. 사실 표와 고른 이유는
    [model-fixes.md](model-fixes.md) #30.

## 남긴 것

- Oracle REF CURSOR OUT 값을 결과 표로 보이기(`DBMS_SQL.RETURN_RESULT`), 레코드·컬렉션 값 보이기.
- SQL Server 매개 변수 기본값 미리 채우기(T-SQL 기본값은 메타데이터에 없음), PostgreSQL VARIADIC 인수의 `VARIADIC` 키워드.
- 쿼리 창의 `ALTER … COMPILE` 문 뒤 오류 보이기(지금은 CREATE 문만), Messages의 오류 줄을 눌러 편집기로 가기.
- 인덱스 구조 검증(`ANALYZE INDEX … VALIDATE STRUCTURE`, SWT에도 없었음).

## 변경 이력

- 2026-11-08 최초 작성: Execute Procedure…(B-S42), Compile과 결과(O11·A6), 쿼리 창 컴파일 오류 줄(O12), Go to Source Code(O13), DDL 형식(O14),
  구조 검증(O20), Altibase TRUNCATE·구체화된 뷰 새로 고침(A5). PostgreSQL·SQL Server·MariaDB·Oracle·Altibase에서 실행 확인.
- 2026-11-22 "DDL 권한과 취소"(앱 변경 #159): 취소한 DDL 읽기가 대체 DDL을 만들거나 빈 DDL 탭을 열지 않음, 권한이 없을 때의 대체 DDL 표시와 오류 창 첫 줄,
  메뉴를 흐리게 하지 않은 이유, ORA-38802 원인(고치지 않음).
- 2026-11-22 ORA-38802 고침(앱 변경 #162): 23ai 이상의 메타데이터 세션 기본 옵티마이저 버전 11.2.0.4, "DDL 권한과 취소"의 남긴 것에 표시.
- 2026-11-22 "DDL 권한과 취소"의 남긴 것 중 바쁜 메타데이터 연결에서의 취소를 고친 것으로 옮김(앱 변경 #161, [cancel-busy-connection.md](cancel-busy-connection.md)).
- 2026-11-28 프로시저 실행: 주 세션을 다른 PostgreSQL DB로 옮기기 전에 열린 트랜잭션을 물음(`chromite/bind-default-context-transaction`,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)). Go to Source Code·오류로 가기도 같은 확인을 부르지만 Oracle은 묻는 경우가 없다. 회귀 테스트는 실행하지 않았다.
- 2026-11-29 프로시저 실행 창: 주 세션을 함께 쓰는 PostgreSQL 창의 스키마가 루틴의 스키마가 아니면 실행하지 않음(`chromite/commands-keep-main-session` 둘째 커밋).
  Go to Source Code·오류로 가기 글은 자기 세션 창이면 끝의 돌아가기 문장을 뺌. 회귀 테스트는 실행하지 않았다.
- 2026-11-29 프로시저 실행·Go to Source Code·오류로 가기가 주 세션을 옮기지 않음: 창이 루틴(패키지, 개체)의 DB·스키마에서 열리고, 위 질문은 지움
  (`chromite/commands-keep-main-session`, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창").
  회귀 테스트는 실행하지 않았다.
- 2026-11-29 프로시저 실행 창: SQL Server·MySQL/MariaDB·Oracle에서 주 세션을 함께 쓰는 창이 루틴의 DB/스키마가 그 세션과 다르면 첫 실행에서 자기 세션을 열어
  거기서 돎(`chromite/shared-window-own-session`, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "주 세션을 함께 쓰는 창의 자기 세션").
  전에는 SQL Server 호출 글의 `USE` 배치가 공유 세션을 옮겼다. 회귀 테스트는 실행하지 않았다.
- 2026-12-20 프로시저 실행: 일반 공급자의 SQL Server 연결도 SQL Server 스크립트로 부르고 OUTPUT 값을 보임(결함 566,
  `chromite/defect-566-generic-mssql-execute-procedure`, [model-fixes.md](model-fixes.md) "일반 SQL Server 모델의 Execute Procedure").
  회귀 테스트는 실행하지 않았다.
- 2026-12-25 Oracle: 지워진 테이블의 DDL이 없던 `CREATE TABLE`이고 지워진 뷰·구체화된 뷰·인덱스가 "권한이 없음"이던 것을 "… not found" 오류로
  (결함 708, `chromite/defect-708-oracle-dropped-table-ddl`, 위 "DDL 권한과 취소"). Oracle 23ai에서 고치기 전과 고친 빌드로 확인했다: 지운 테이블·뷰·
  구체화된 뷰·인덱스·시퀀스·패키지·프로시저·형식·트리거, 있는 테이블(글이 고치기 전과 같음), 역할을 끈 세션(`SET ROLE NONE`)에서 다른 스키마의
  테이블(대체 DDL이 고치기 전과 같음). 열이 하나도 없는 대체 DDL은 만들어 보지 못했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle·
  YashanDB 테이블·뷰·구체화된 뷰의 DDL 탭·DDL 보기·SQL 생성, Oracle 인덱스의 DDL
