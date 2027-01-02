# SQL 자동완성 — 루틴 제안, 스크립트 변수와 제어 명령

SQL 편집기 자동완성(model.sql의 새 완성 엔진 `SQLQueryCompletionContext`, Swing은 `SqlCompletionAnalysis`가 연결)에서
`CALL`·`EXEC` 뒤에 저장 프로시저가 나오지 않던 것(#57)과 SQL Server `EXEC dbo.` 뒤의 `NullPointerException`(#56)을 고친 기록이다.
값 자리의 스키마 이름 뒤 루틴, 방언의 스크립트 변수, `@` 제어 명령 제안(앱 변경 359)은 아래 "값 자리의 스키마 이름 뒤 루틴"과
"스크립트 변수와 제어 명령"에, Oracle PL/SQL 블록 안 이름만 쓴 호출의 제안(앱 변경 387)은 "PL/SQL 블록 안의 이름만 쓴 호출"에 있다.
자동완성의 전체 구조는 [swing-frontend.md](swing-frontend.md) "구현 현황 — F단계", 값 자리의 프로시저 제안 설정은
[swing-followup-fixes.md](swing-followup-fixes.md) "자동완성 프로시저"에 있다.

## 목적

- SSMS처럼 `EXEC ` 뒤에 프로시저를 제안한다. PostgreSQL·MariaDB/MySQL·Oracle의 `CALL`, Oracle의 `EXEC`도 같다.
- 스키마를 붙여 쓰면(`EXEC dbo.`, `CALL public.`, `EXEC CHR_CP.CHR_PKG.`) 그 스키마·패키지의 루틴만 제안한다.
- 입력 중인 끝나지 않은 이름이 예외를 내지 않게 한다.

## 구조

| 위치 | 바뀐 것 |
|---|---|
| `model` `SQLDialect.isCallStatementTarget(DBSProcedure)` (새 기본 메서드) | 호출문이 부를 수 있는 루틴인지. 기본은 함수(`DBSProcedureType.FUNCTION`)가 아닌 루틴 |
| `ext.mssql` `SQLServerDialectBase.isCallStatementTarget` | 프로시저와 스칼라 함수(`FN`, `FS`). 테이블 반환 함수(`IF`, `TF`, `FT`)는 뺌 |
| `model.sql` `SQLQuerySymbolOrigin` | 거르기 방식 `DbObjectFilterMode.CALL`, `DbObjectRef`의 거르기 방식(기본 `DEFAULT`), `CALL`이면 테이블 자리가 아니어도 적용 |
| `model.sql` `SQLQueryCallModel` | 루틴 이름의 원천(이름 앞 빈칸, 첫 조각, 점 뒤)을 `CALL`로 표시 |
| `model.sql` `SQLQueryObjectDataModel` | 끝나지 않은 이름은 객체 찾기에 넘기지 않고 앞쪽 조각만 부분 해석. 거르기 방식을 생성자로 받음(기본 `OBJECT`) |
| `model.sql` `SQLQueryCompletionContext.prepareCallTargetCompletions` | 기본 스키마(또는 앞 조각의 스키마·패키지)의 호출 대상 루틴, 패키지, 그리고 스키마·카탈로그 |
| `model.sql` `SQLQueryCompletionItem.forCallTarget`, `SQLQueryCompletionTextProvider`, `SQLQueryCompletionExtraTextProvider` | 호출 대상은 이름만 넣고, PostgreSQL은 회색 글자에 매개변수 형식 목록 |
| `ui.swing` `SqlCompletionAnalysis` | 설명만 바꿈(설정은 값 자리용) |
| `model.sql` `SQLQueryCompletionContext.collectPrefixedRoutines` (앱 변경 359) | 값 자리 스키마·패키지 이름 뒤의 루틴 |
| `model.sql` `SQLQueryValueReferenceExpression` (앱 변경 359) | 풀리지 않은 원본 문맥(FROM 없는 SELECT)의 한정 이름을 객체로 찾아 봄 |
| `ui.swing` `SqlCompletionAnalysis.getVisibleScriptVariables`, `getCommandProposals` (앱 변경 359) | 방언 스크립트 변수 추적, `@` 뒤 명령 이름 |
| `model` `SQLDialectFeatures.isRoutineCallByNameInBlocks` (새 기본 메서드, 앱 변경 387) | 블록 안 문장이 이름만으로 루틴을 부를 수 있는지. 기본 끔 |
| `ext.oracle` `OracleSQLDialect.DialectFeatures.isRoutineCallByNameInBlocks` (앱 변경 387) | Oracle은 켬(PL/SQL `proc(1);`, `pkg.proc;`) |
| `model.sql` `SQLQueryCompletionContext.isProceduralStatementStart`, `prepareBlockCallCompletions` (앱 변경 387) | 블록 안 문장 맨 앞인지 구문 트리로 보고, 그 자리에 호출 대상 루틴·패키지·스키마 |
| `ui.swing` `CoreMessages` `options_show_procedures_tip` (앱 변경 387) | 설정 도구 설명에 "PL/SQL 블록 안 문장 맨 앞" 추가 |
| `model.lsm` `SQLStandardParser.g4` (앱 변경 398) | 선언부의 `:=` 초기값, `%TYPE`·`%ROWTYPE`, 예외·`TYPE`·PL/SQL 커서 선언(아래 "PL/SQL 선언부") |
| `model.sql` `SQLQueryStatementModel`, `SQLQueryRelationDeclarationStatement` (앱 변경 398) | PL/SQL 커서 선언 규칙을 커서 선언 모델로 |

## 근본 원인

### `EXEC dbo.` 예외(#56)

- 이름이 점으로 끝나면 `SQLQueryModelRecognizer.collectQualifiedName`이 마지막 조각을 `null`로 두고 `invalidPartsCount`를 올린다
  (`SQLQueryModelRecognizer.java:707-709`). `SQLQueryComplexName.stringParts`도 `["dbo", null]`이 된다.
- 테이블 참조(`SQLQueryRowsTableDataModel.java:124`)와 함수 호출(`SQLQueryValueFunctionExpression.java:108`)은 이때 부분 해석만 하는데,
  `SQLQueryObjectDataModel`은 확인 없이 `findRealObjects`에 넘겼다(고치기 전 `SQLQueryObjectDataModel.java:110`).
- 그 이름은 `SQLSearchUtils.findObjectsByFQN`에서 `DBUtils.getUnQuotedIdentifier(dataSource, null)`(`SQLSearchUtils.java:132`)를 거쳐
  방언의 `getUnquotedIdentifier(identifier)`(SQL Server `SQLServerDialectBase.java:371`)에서 `NullPointerException`이 된다.
- 같은 원인의 다른 경우: `SQLQueryObjectDataModel`을 쓰는 모든 문장 — `CALL x.`, `DROP PROCEDURE/FUNCTION x.`(`SQLQueryRoutineDropModel`),
  `CREATE PROCEDURE x.`(`SQLQueryRoutineStatementModel`), `CREATE/DROP TRIGGER x.`, `DROP <객체> x.`(`SQLQueryObjectDropModel`). 모든 방언에서 같다.
- 고친 것: `invalidPartsCount > 0`이면 테이블·함수 모델처럼 `performPartialResolution`으로 앞쪽 조각만 해석하고(점 뒤 위치의 원천도 이때 정해짐)
  "Invalid object reference" 오류를 남긴다.

### `CALL`/`EXEC` 뒤 제안 없음(#57)

세 가지가 겹쳤다.

1. `SQLQueryCallModel`이 이름 자리에 원천 `DbObjectRef(TYPE_PROCEDURE, TYPE_PACKAGE)`를 두지만, 완성은 테이블 자리가 아닌 곳에서 이 원천을
   버렸다. `DbObjectRef.isApplicable`이 구문 검사의 `expectingTableReference()`(`tableName` 규칙에 닿는지)만 봤고, `callStatement`의
   `qualifiedName`은 `tableName`이 아니다(`SQLStandardParser.g4:616`). 자료형 이름만 예외였다.
2. 원천을 써도 프로시저 목록은 "저장 프로시저와 함수도 제안"(`isSearchProcedures`)이 켜졌을 때만 읽었다
   (`prepareObjectCompletions`, `collectProcedures`, `collectPackages`). 이 설정은 SELECT 목록·WHERE 같은 값 자리용(설정 도구 설명 그대로)이다.
3. 점 뒤(`EXEC dbo.`)의 원천은 `DbObjectFilterMode.OBJECT`라서 스키마의 모든 자식(테이블 등)을 찾고 프로시저는 찾지 않았다.

고친 것: 호출문의 원천을 `CALL`로 표시하고, `CALL` 원천은 구문 검사와 상관없이 쓰며, 완성은 `prepareCallTargetCompletions`로
방언이 허용하는 루틴·패키지·스키마를 설정과 상관없이 제안한다. 예전 엔진도 `EXEC` 뒤에서는 설정과 상관없이 프로시저를 제안했다
(`SQLCompletionAnalyzer.java:355-358`).

## 설계 결정

- **어떤 루틴을 제안하나 — 방언 규칙.** PostgreSQL·MySQL의 `CALL`은 함수를 거부하고 Oracle `EXEC`도 함수는 대입이 있어야 한다.
  SQL Server `EXECUTE`는 스칼라 함수도 실행한다(`EXEC @r = dbo.fn @x = 1`). 그래서 기본은 함수를 빼고 SQL Server만 스칼라 함수를 더한다.
  완성 엔진(model.sql)은 SQL Server 클래스를 볼 수 없으므로 판단을 `SQLDialect`의 기본 메서드에 두었다.
- **넣는 글자는 이름만.** 엔진은 원래 `name(:a, :b)`를 넣는다(값 자리의 함수 호출용). 인자 문법이 데이터베이스마다 달라
  (`EXEC p @a = 1`, `CALL p(1)`) SQL Server에서는 틀린 문장이 되므로 호출 대상은 이름만 넣는다. 매개변수를 읽지 않으니
  루틴마다 메타데이터 질의도 생기지 않는다(SQL Server·MySQL·Oracle의 매개변수 캐시는 루틴마다 따로 읽는다).
- **매개변수 목록 표시는 싼 경우만.** PostgreSQL은 루틴 목록을 읽을 때 시그니처(`DBPOverloadedObject.getOverloadedName`)를
  이미 만들어 두므로 회색 글자에 `(int4, text) - Procedure`처럼 붙인다. 다른 데이터베이스는 질의가 루틴마다 필요해 붙이지 않았다.
- **패키지·스키마도 제안.** `EXEC ` 뒤에서 Oracle 패키지(`DBSPackage`)와 스키마·카탈로그를 함께 제안해 `EXEC CHR_CP.CHR_PKG.PKG_PROC`처럼
  이어서 고를 수 있다. 정렬은 다른 제안과 같은 이름순이다.
- **값 자리 설정은 그대로.** "저장 프로시저와 함수도 제안"(기본 끔)은 값 자리에만 적용된다(#33, [swing-followup-fixes.md](swing-followup-fixes.md)).
- `DbObjectRef` 적용 예외는 `CALL`에만 넓혔다. `DROP PROCEDURE` 등 다른 객체 이름 자리도 같은 이유로 원천이 버려질 수 있지만
  이번 범위(호출문)를 넘으므로 바꾸지 않았다(아래 "남긴 것").

## upstream 대비 변경점

- `SQLDialect`에 기본 메서드 하나, `SQLServerDialectBase`에 재정의 하나.
- `SQLQuerySymbolOrigin.DbObjectFilterMode.CALL`, `DbObjectRef`의 4인자 생성자·`getFilterMode()`.
- `SQLQueryObjectDataModel`의 5인자 생성자와 끝나지 않은 이름 처리, `SQLQueryCallModel`의 `CALL` 표시.
- `SQLQueryCompletionItem.forCallTarget`, `SQLProcedureCompletionItem.isCallTarget()`(생성자에 인자 추가).
- `SQLQueryCompletionContext`의 `CALL` 분기와 `prepareCallTargetCompletions`.
- `SQLQueryCompletionContext`의 VALUE·FUNCTION 분기와 `collectPrefixedRoutines`, `SQLQueryValueReferenceExpression`의 풀리지 않은 원본
  분기(앱 변경 359).
- `SQLDialectFeatures.isRoutineCallByNameInBlocks`와 Oracle 재정의, `SQLQueryCompletionContext`의 블록 안 문장 맨 앞 분기(앱 변경 387).

## 확인 (2026-11-07)

브랜치 빌드를 테스트 작업 공간 사본으로 실행하고, 각 DB에 임시 DB·스키마(`chr_completion_procedures`, Oracle 사용자 `CHR_CP`)를 만들어
프로시저 두 개(`usp_chr_orders(2개 인자)`, `usp_chr_refresh()`)와 함수(`fn_chr_scalar`, SQL Server는 테이블 반환 함수 `fn_chr_table`도),
Oracle 패키지(`CHR_PKG`: `PKG_PROC`, `PKG_FN`)를 두었다. 확인 뒤 모두 지웠다. 입력은 앱 안에서 편집기에 글자를 넣고 Ctrl+Space를 보내는 방식이다.

- SQL Server `EXEC dbo.` → `fn_chr_scalar - Function`, `usp_chr_orders`, `usp_chr_refresh`(테이블 반환 함수 없음). 예외 없음(`chromite-debug.log`에 오류 없음).
  `EXEC usp` → 두 프로시저. `EXEC ` → 프로시저, 스칼라 함수, 스키마, 데이터베이스. `EXEC chr_completion_procedures.dbo.`도 같은 세 개.
- PostgreSQL `CALL ` → `usp_chr_orders (int4, text) - Procedure`, `usp_chr_refresh () - Procedure`, 스키마·카탈로그(함수 없음). `CALL public.`도 두 프로시저.
- MariaDB `CALL ` → 두 프로시저와 데이터베이스(함수 없음). `CALL usp_chr_` → 두 프로시저.
- Oracle `EXEC CHR_CP.` → 두 프로시저와 `CHR_PKG`(함수 없음). `EXEC CHR_CP.CHR_PKG.` → 하나뿐인 `PKG_PROC`가 바로 들어감. `CALL CHR_CP.usp` → 두 프로시저.
- 넣는 글자는 이름만(`usp_chr_orders`).
- 값 자리(#33): 설정을 끄면 `SELECT fn_chr`에 함수가 없고, 켜면 PostgreSQL·MariaDB·SQL Server `SELECT fn_chr`에 `fn_chr_scalar(:x)`가 나옴.
  켠 상태에서도 `CALL ` 결과는 같음.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: SQL 자동완성 전체(특히 `DROP/CREATE PROCEDURE·TRIGGER` 뒤 이름),
  의미 분석의 오류 표시(끝나지 않은 객체 이름), `SQLDialect`를 구현하는 모든 방언(기본 메서드라 동작 변화 없음).

## 값 자리의 스키마 이름 뒤 루틴

`SELECT dbo.fn`, `WHERE x = sch.f`, `SELECT CHR_PKG.`처럼 값 자리에서 스키마·카탈로그·패키지 이름 뒤에 그 안의 루틴을 제안한다.
설정은 이름 없는 값 자리와 같은 "저장 프로시저와 함수도 제안"(Options &gt; Code Completion, 기본 끔)이고, 끄면 지금처럼 나오지 않는다.

원인은 두 가지였다.

1. **루틴 목록을 읽고 버림.** 점 뒤 이름의 원천이 `DbObjectFromDbObject(스키마, VALUE)`일 때 `SQLQueryCompletionContext`는
   `prepareProceduresCompletions`를 부르고 반환값을 버렸다. 남은 `accomplishQualifiedValueReferences`는 스키마의 `getChildren`에서
   찾는데, 스키마의 자식 목록에는 루틴이 없다(PostgreSQL은 테이블, SQL Server는 테이블·동의어, Oracle은 테이블·동의어·시퀀스·패키지).
   패키지는 `getChildren`이 루틴이라 패키지 이름 뒤만 나왔다. 고친 것: VALUE·FUNCTION 분기에서 `collectPrefixedRoutines`로 그 컨테이너의
   루틴(`DBSProcedureContainer.getProcedures`)을 더하고, 패키지처럼 이미 나온 루틴은 다시 넣지 않는다.
2. **FROM 없는 SELECT에서 스키마를 모름.** FROM이 없으면 `SQLQueryRowsProjectionModel`이 빈 "불완전" 행 원본을 두고, 그 문맥은
   풀리지 않은 원본이 있는 것으로 표시된다. `SQLQueryValueReferenceExpression`은 이때 오류를 내지 않으려고 이름 해석을 멈추고 첫 조각에
   행 원천만 붙였다. 그래서 `SELECT dbo.fn`의 `fn`에는 스키마 원천이 없어 아무것도 제안하지 않았다(FROM이 있으면 나옴).
   고친 것: 어느 원본에도 맞지 않는 한정 이름(조각 둘 이상, 별칭에 맞지 않음)은 알려진 원본이 있을 때와 같은
   `performPartialResolution(VALUE)`로 데이터베이스 객체를 찾아 본다. 찾지 못하면 전과 같고, 오류 분류는 하지 않는다(UNKNOWN).

설계 결정:

- **설정은 이름 없는 값 자리와 같게.** 값 자리의 루틴 제안은 #33부터 "저장 프로시저와 함수도 제안"을 따른다. 스키마를 붙였다고 다르게 하지
  않았다. 켜면 스키마 이름 뒤에 함수와 프로시저가 함께 나온다(이름 없는 값 자리와 같음, 아래 "남긴 것"의 SQL Server 항목).
- **FROM 없는 SELECT를 "완전한" 원본으로 바꾸지 않았다.** 그러면 `SELECT abc` 같은 문장에 열 오류가 생기는 등 의미 분석 전체가 바뀐다.
  풀리지 않은 원본 문맥에서 한정 이름만 객체로 찾아 보는 것으로 좁혔다. 그 결과 FROM 없는 문장의 `dbo` 같은 앞 조각도 FROM이 있을 때처럼
  스키마로 분류된다(색, 마우스 올림).
- SWT 기본 완성 방식(새 엔진만)도 같은 코드라 이 두 경우에 루틴이 나오지 않았다. 예전 엔진을 함께 쓰는 방식(SWT "기본"·"함께")에서만 나왔다.

보내는 질의: 연결의 메타데이터 문맥(`Metadata`, 목적 META)에서 카탈로그를 읽는 SELECT뿐이다. 스키마·객체 이름 찾기(FROM이 있을 때 이미
하던 것), 그 스키마의 루틴 목록과 고른 이름에 맞는 루틴의 매개변수(넣는 글자 `fn(:x)`용). 캐시에 있으면 다시 읽지 않는다. 창의 세션에는
아무것도 보내지 않고 트랜잭션을 열지 않는다(아래 "확인 (2026-12-15)").

## 스크립트 변수와 제어 명령

- **방언 스크립트 변수.** SQL Server `DECLARE @v`(일괄 범위), MySQL·MariaDB `SET @v`(세션 범위) 등 방언이 추적하는 변수를 제안한다.
  SWT는 백그라운드 파싱 Job이 `SQLScriptVariablesTracker`로 변수를 모아 의미 모델에 넘겼다. Swing 편집기에는 그 Job이 없어
  `SqlCompletionAnalysis`가 빈 변수 집합으로 분석했다. 고친 것: 같은 추적기를 스크립트 글로 만든다
  (`getVisibleScriptVariables`). 일괄·스크립트 범위는 이 문장 앞의 문장들, 세션 범위는 스크립트의 다른 모든 문장을 읽는다.
  큰 스크립트에서는 이 읽기가 요청마다 수십~수백 ms라(아래 "응답 시간"), 결과를 커서 문장 밖의 글(일괄·스크립트 범위는 문장 앞,
  세션 범위는 앞과 뒤), 실행 문맥, 범위와 함께 쿼리 창마다 하나 기억해 두고 그것들이 같으면 다시 읽지 않는다. 커서 문장 안에서
  입력하는 동안에는 다시 읽지 않고, 다른 문장의 글을 고치거나 창의 세션이 바뀌면 다시 읽는다.
  - 기억한 결과는 창의 자동완성 팝업이 갖고(`SqlCompletionAnalysis.KeptVariables`, 요청 `Request`로 넘김) 탭을 닫거나 연결을 바꾸면
    버린다(`SqlCompletionPopup.reset`). 세션과 그 데이터 소스, 스크립트 글을 잡고 있으므로 정적 필드에 두면 닫힌 창·끊긴 연결의 것이
    앱이 끝날 때까지 남는다. 초점을 잃어 목록이 닫힐 때는 버리지 않는다(글이 같으면 결과도 같음).
  - 글은 복사하지 않는다. 요청의 스크립트 글(분석하는 문서와 문장 밖에서 같음. 문장 접두어는 문장 안에서만 공백으로 지움)을
    그대로 들고 문장 앞·뒤를 제자리에서 비교하며, 같으면 새 요청의 글로 바꿔 들어 창마다 스크립트 글 하나만 잡는다.
  - 분석은 작업 스레드에서 돌고 취소된 작업이 다음 작업과 겹칠 수 있어, 바꾸지 않는 값 하나를 volatile 필드로 통째로 바꾼다.
  설정 "스크립트 변수 추적"(`SQLModelPreferences.TRACK_SCRIPT_VARIABLES`)과 방언의 `getScriptVariableScope()`를 SWT와 같이 따른다.
  SQLite·PostgreSQL·Oracle 방언은 추적하는 변수가 없다. SQL Server에서 `GO` 뒤 일괄에는 앞 일괄의 변수가 나오지 않는다(SWT와 같음).
  보내는 질의는 없다(스크립트 글을 파서로 읽음). 세션 범위는 변수 문장의 식을 의미 분석하므로 그 식이 테이블을 가리키면 위와 같은
  메타데이터 캐시를 읽을 수 있다. 마우스 올림·Ctrl+클릭의 모델은 지금처럼 변수 없이 만든다.
- **`@` 제어 명령.** 단어 바로 앞이 제어 명령 접두어(`@`)이고 그 자리에서 명령이 시작될 수 있으면 등록된 명령 이름(`SQLCommandsRegistry`,
  예: `set`, `include`, `echo`, `export`, `unset`)만 제안한다(`getCommandProposals`). 입력한 글자로 시작하는 이름(대소문자 구분)이고
  넣는 글자는 이름뿐이다. 하나뿐이면 바로 들어간다. 보내는 질의는 없다.
- **명령이 시작될 수 있는 자리.** 코드에서 명령을 알아보는 규칙:
  - 분할기(`SQLPartitionScanner`)와 규칙(`SQLRuleManager`의 `SQLCommandRule`, 접두어+이름+공백, 줄 끝까지)은 줄의 처음을 요구하지 않는다.
    문자열·따옴표 이름·주석 안의 `@`는 그 규칙보다 먼저 문자열·주석으로 읽혀 명령이 되지 않는다.
  - 스크립트 파서(`SQLScriptParser`)는 명령을 문장 시작 키워드로 다루고 명령 토큰을 구분자로도 쓴다. 그래서 `SELECT 1 @echo hi`도
    `SELECT 1 `과 명령 `echo`로 나뉜다(줄을 바꾼 `SELECT 1` 뒤, `SELECT 1;` 뒤도 같음). `WHERE id = @p`는 명령 이름이 아니라 한 문장이다.
  - SWT `SQLCompletionProcessor`는 자리를 보지 않았다. 커서가 일반 SQL·문자열·따옴표 이름이면 단어 앞 글자가 `@`인지만 보고 명령 이름을
    냈다. 그래서 문자열(`'kim@se'`), 따옴표 이름, 문장 중간(`SELECT 1 @se`, `WHERE id = @`)에서도 냈다. 주석 안에서만 내지 않았다.
  - Swing은 접두어가 일반 SQL 부분에 있고, 그 줄에서 접두어 앞이 공백뿐이거나 문장 구분자(`;`, 일반 SQL 부분)일 때만 낸다
    (`isControlCommandStart`). 문자열·따옴표 이름·주석 안은 결함이라 막았다. 문장 글 뒤 같은 줄의 `@`는 파서가 명령으로 끊기는 하지만
    거의 늘 매개변수·변수(`WHERE id = @p`, SQLite의 `@이름` 매개변수)라 명령 이름을 내지 않는다. 그 자리는 전처럼 엔진이 완성한다.
  방언이 `@`를 이름의 일부로 읽으면(SQL Server, MySQL·MariaDB의 `@변수`) 단어가 `@`부터라 명령을 제안하지 않는다(SWT와 같음).
- **`@set` 변수는 제안하지 않는다.** 과제는 "`@set` 변수"를 들었지만 SWT도 `@set`으로 만든 클라이언트 변수(`${x}`, `:x`)를 완성에
  내지 않았다. SWT의 "스크립트 변수" 추적은 위의 방언 변수이고, `@set` 문장은 강조용으로만 읽었으며 그 줄 안에서는 완성이 없다.
- 차이: Swing 완성은 연결이 있어야 하므로 연결 전 Ctrl+Space는 먼저 연결한다(SWT는 명령 이름에 연결이 필요 없었다).

## 확인 (2026-12-15, 앱 변경 359)

기준 빌드(`476caadc20`)와 브랜치 빌드를 각자 테스트 작업 공간·설정·데이터 폴더로 실행했다. 임시 개체: SQLite 파일 DB, PostgreSQL·SQL Server·
MariaDB 임시 DB `chr_359`(스키마 `chr_359_s`·`chr359s`의 함수·프로시저), Oracle 1521의 `CHR_359_` 테이블·프로시저·함수·패키지.
확인 뒤 모두 지웠다. 제안 목록은 앱 안에서 편집기의 완성 분석(`SqlCompletionAnalysis.compute`, Ctrl+Space와 같은 요청)을 불러 받았다.

- 회귀: 네 DB(SQLite·PostgreSQL·SQL Server·Oracle)의 71자리 × 설정 켬·끔 = 142개 목록(FROM 뒤 테이블, 별칭 점 뒤 열, 키워드, JOIN,
  CTE, 따옴표 이름, 둘째 문장, 문자열·주석 안)을 두 빌드에서 그대로 비교했다. 다른 세션의 임시 개체 줄을 빼면 모두 같았다. 다른 것은
  같은 점수인 별칭 `c`·`o`의 순서뿐이고, 이 순서는 같은 빌드를 두 번 돌려도 바뀐다. FROM 없는 한정 이름 28자리는 설정을 끄면 모두 같고,
  켜면 스키마 이름 뒤(`SELECT pg_catalog.`, `SELECT sys.`, `SELECT SYSTEM.`)에 그 스키마의 루틴이 새로 나온다.
- 새로 나옴(설정 켬): PostgreSQL `SELECT chr_359_s.` → 함수·프로시저, `SELECT public.fn` → `fn_chr_359_scalar(:x)`,
  `WHERE amount = chr_359_s.f` → `fn_chr_359_other(:y)`. SQL Server `SELECT dbo.fn` → `fn_chr_359_scalar(:@x)`, `SELECT chr359s.` → 둘.
  Oracle `SELECT SYSTEM.CHR_359_F` → `CHR_359_FN(:P)`. 설정을 끄면 모두 없음(전과 같음).
- 변수: SQL Server `DECLARE @chr359v int;` 뒤 `SELECT @chr` → `@chr359v`, `GO` 뒤에는 없음. MariaDB `SET @chr359v = 1;` 뒤와 앞 모두 나옴.
- 명령: SQLite `@` → 명령 9개, `@se` → `set`이 바로 들어감, 둘째 줄 `@in` → `include`. 전에는 `@` 뒤에 SQL 키워드가 나왔다.
- 명령 자리(검토 뒤, SQLite, 명시 요청과 입력 중 자동 요청이 같음). 기준 빌드 / 첫 커밋 / 최종:
  - `@|` 키워드 24개 / 명령 9개 / 명령 9개. `@se|` 키워드 2개 / `set` / `set`. 둘째 줄 `@in|`(`SELECT 1;` 다음 줄) 1개 / `include` / `include`.
  - `SELECT 1;   @ec|`, `SELECT 1` 다음 줄 `  @ec|`: 기준 24개·0개 / `echo` / `echo`.
  - `WHERE cust_name = 'kim@se|'`, `'@se|'`, `"a@se|"`: 0 / 0 / 0. 주석 `-- mail me@in|`, `/* me@in| */`: 제안 없음(세 빌드 같음).
  - `SELECT 1 @se|`: 0 / `set` / 0. `WHERE id = @|`: 0 / 명령 9개 / 0.
  - 파서 분할(최종): `SELECT 1 @echo hi` → `SELECT 1 ` + 명령 `echo`, `WHERE id = @p` → 한 문장.

## 응답 시간 (2026-12-15, 앱 변경 359 검토)

앱 안에서 `compute`를 같은 위치(스크립트 끝 문장의 `@v_|`)에서 한 번 데운 뒤 5번 불러 가운데값을 쟀다(ms). 변수 읽기는
`getVisibleScriptVariables` 하나만 잰 값이다. 같은 기계에서 다른 빌드가 돌던 때라 큰 스크립트에서는 같은 조건도 수백 ms까지 흔들린다(가장 작은 값과 가장 큰 값 차이).
스크립트: SQL Server 5,010줄(문장 5,000개, `DECLARE` 10개, `GO` 있음·없음), 50,011줄(문장 10,000개), MariaDB 5,001줄(`SET @v` 300개),
49,101줄.

| 스크립트 | 기준 compute (추적 켬/끔) | 첫 커밋 compute / 변수 읽기 | 최종 처음 요청 / 변수 읽기 | 최종 다음 요청 / 변수 읽기 | 최종 입력 중 자동 |
|---|---|---|---|---|---|
| SQL Server 5,000문장 | 209 / 149 | 154 / 53 | 267 / 76 | 188 / 0 | 168 |
| SQL Server 5,000문장 + GO | 159 / 138 | 154 / 51 | 326 / 79 | 231 / 0 | 275 |
| SQL Server 50,011줄 | 686 / 395 | 535 / 225 | 797 / 191 | 952 / 2 | 632 |
| MariaDB 5,000문장 | 251 / 153 | 234 / 137 | 721 / 351 | 309 / 0 | 200 |
| MariaDB 49,101줄 | 481 / 383 | 701 / 313 | 1419 / 493 | 780 / 0 | 746 |

- 변수 읽기는 요청마다 SQL Server 50~230ms, MariaDB(세션 범위, 문서 전체) 130~500ms였다. 기억해 둔 결과를 쓰면 0~2ms다.
- 추적을 끄면 변수 읽기가 없다(최종 끔: 213, 196, 468, 155, 642).
- 나머지 시간(큰 스크립트에서 수백 ms)은 기준 빌드에도 있다. 커서 문장을 찾는 파싱·의미 분석과 제안 목록 만들기이고, 이 변경과 상관없다.
  MariaDB 행의 최종 값이 큰 것은 변수 300개가 제안 목록에 들어가기 때문이다(기준 빌드는 0개).
- 보낸 질의: 새 연결에서 처음 부른 경우 Query Manager에 기록된 29개가 모두 각 연결의 `Metadata` 문맥, 목적 META의 카탈로그 SELECT였다
  (루틴 목록·매개변수·스키마 객체). 변수·명령 제안은 아무것도 보내지 않았다. 끝난 뒤 모든 문맥에 열린 트랜잭션이 없었다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번).

## PL/SQL 블록 안의 이름만 쓴 호출

Oracle PL/SQL은 블록 안에서 프로시저를 이름만으로 부른다(`CHR_PKG.PKG_PROC(1);`, `proc;`). 그 자리에서 `CALL`·`EXEC` 뒤와 같은 것
(프로시저, 패키지, 스키마·카탈로그, 패키지·스키마 이름 뒤에는 그 안의 프로시저)을 제안한다. 설정은 값 자리와 같은
"저장 프로시저와 함수도 제안"(Options &gt; Code Completion, 기본 끔)이고, 끄면 전과 같다.

원인: 문법에서 블록 안의 일반 문장은 `proceduralStatementTokens`라서(`SQLStandardParser.g4:710-713`) 의미 모델이
`SQLQueryUnknownStatement`가 되고 이름에 원천이 없다. 그래서 `BEGIN CHR_P|`에는 아무것도 나오지 않았다(`BEGIN CALL CHR_P|`만 나옴).

고친 것(문법은 그대로):

- `SQLDialectFeatures.isRoutineCallByNameInBlocks()`(기본 끔)를 두고 Oracle 방언만 켠다. Oracle 방언을 물려받는 YashanDB도 켜진다.
- `SQLQueryCompletionContext.prepareCompletionContext`가 방언이 켜져 있으면 커서(이름을 쓰는 중이면 이름의 첫 조각) 바로 앞 단말을
  구문 트리에서 찾아 블록 안 문장 맨 앞인지 본다(`isProceduralStatementStart`). 맞으면 이름 완성 끝에 `prepareBlockCallCompletions`가
  `prepareCallTargetCompletions`로 호출 대상을 더한다. 앞 조각(`CHR_PKG.`, `SYSTEM.`)은 `SQLSearchUtils.findObjectByFQN`으로 찾은 컨테이너를 쓴다.
  키워드와 기존 제안은 그대로 나오고, 같은 글자의 제안은 분석기가 하나로 합친다.

문장 맨 앞으로 보는 자리(앞 단말과 그 부모 규칙):

| 앞 단말 | 부모 규칙 | 예 |
|---|---|---|
| `BEGIN` | `proceduralBlock` | 익명 블록, 중첩 블록, `CREATE PROCEDURE … IS BEGIN`, 트리거 본문 |
| `;` | `proceduralStatements` | 블록 안 앞 문장 뒤(다음 줄) |
| `THEN`·`ELSE` | `proceduralIf`·`proceduralCase`(그 IF·CASE가 문장 맨 앞일 때), `proceduralExceptionSection` | `IF … THEN`, `ELSIF … THEN`, `ELSE`, `CASE WHEN … THEN`, `WHEN OTHERS THEN` |
| `LOOP` | `proceduralLoop`(앞이 `END`가 아니고 그 루프가 문장 맨 앞일 때) | `LOOP`, `FOR i IN 1..3 LOOP`, `WHILE … LOOP`, `FOR r IN (SELECT …) LOOP` |

제안하지 않는 자리: 선언부(`DECLARE`·`IS` 뒤), 식 안(`v := CASE WHEN … THEN x`, `IF x THEN`의 조건, 인자 자리), 문자열·주석,
`END LOOP` 뒤 이름. 선언부에 문법이 모르는 선언이 있는 블록, `END`가 아직 없는 블록, 한 줄에 쓴 두 문장, 블록 안 빈 줄, 패키지 본문은
작업 429에서 된다(아래 "PL/SQL 블록의 문장과 선언부"). 따옴표 이름을 쓰는 중(`"CHR_P|`)에는 나오지 않는다.

설계 결정:

- **문법을 바꾸지 않았다.** 이름만 쓴 호출문을 문법에 넣으면(블록 안 모든 문장의 해석이 바뀜) 의미 분석 전체에 영향이 커서, 완성 엔진에서
  구문 트리의 앞 단말만 본다. 문장 맨 앞인지는 이름이 아니라 그 앞 단말과 부모 규칙으로 정하므로 식 안의 `THEN`·`ELSE`(`CASE` 식이
  `proceduralCase`로 잘못 읽힌 경우 포함)는 그 구문이 문장 맨 앞인지 한 번 더 본다.
- **방언 기능 하나로 켬.** PostgreSQL(`PERFORM`·`CALL` 필요), SQL Server(`EXEC` 필요)는 이름만으로 부르지 않아 끔이다. Altibase 계열
  방언은 `OracleSQLDialect`를 물려받지 않아 꺼져 있다(그 PSM도 이름만으로 부르면 같은 기능을 켜면 됨, 이번 범위 밖).
- **설정을 따름.** `CALL`·`EXEC` 뒤와 달리 블록 안 문장 맨 앞은 키워드·변수 대입 자리이기도 하다. 값 자리처럼 "저장 프로시저와 함수도 제안"이
  켜졌을 때만 루틴을 더하고, 정렬은 다른 제안과 같다.

보내는 질의: `CALL` 뒤와 같다(메타데이터 문맥의 카탈로그 SELECT, 캐시에 있으면 없음). 창의 세션에는 아무것도 보내지 않는다.

### 확인 (2026-12-15, 앱 변경 387)

기준 빌드(`a8831c135b`)와 브랜치 빌드를 각자 테스트 작업 공간·설정·데이터 폴더로 실행했다. 임시 개체: Oracle 1521의 `CHR_387_` 테이블·
프로시저 둘·함수·패키지(프로시저 둘, 함수 하나), PostgreSQL·SQL Server 임시 DB `chr_387`의 프로시저·함수·테이블. 확인 뒤 모두 지웠다.
제안 목록은 앱 안에서 `SqlCompletionAnalysis.compute`(Ctrl+Space와 같은 요청)로 받았고, 목록 화면은 편집기에서 완성을 열어 찍었다.

- 회귀: Oracle 48자리, PostgreSQL 8자리, SQL Server 8자리 × 설정 켬·끔 = 128개 목록을 두 빌드에서 비교했다. 설정을 끄면 모두 같다.
  켜면 위 표의 자리(Oracle 24곳)에만 호출 대상이 더해지고(23곳은 프로시저·패키지, 이름 앞 조각이 있으면 그 안의 프로시저,
  `BEGIN F|`는 글자가 맞는 스키마 셋), 그 밖은 같다. PostgreSQL `DO $$ BEGIN …`,
  SQL Server `BEGIN … END` 블록은 같다. 다른 것은 SQL Server `BEGIN |`의 다른 세션 임시 DB 이름 한 줄뿐이다.
- 새로 나옴(설정 켬): `BEGIN CHR_387_P|` → `CHR_387_PROC_A`, `CHR_387_PROC_B`, `CHR_387_PKG`. `CHR_387_PKG.|`, `CHR_387_PKG.PKG_P|` →
  `PKG_PROC`, `PKG_PROC2`(함수 없음). `SYSTEM.CHR_387_P|`, `SYSTEM.CHR_387_PKG.|`도 같음. 소문자 `chr_387_pkg.|`도 같음.
  `BEGIN |`, `…; |`에는 키워드·테이블과 함께 두 프로시저.
- 그대로: 선언부, `v := CHR_387_P|`, 인자 자리, `IF CHR_387_F| THEN`, `CASE` 식의 `ELSE`, 문자열·주석, `END LOOP |`, 블록 안 `SELECT … FROM CHR_387|`의 테이블.
- 한국어·영어 화면에서 목록이 같고(`- Procedure`), 설정을 끄면 목록이 열리지 않는다. 설정 도구 설명이 바뀐 문구로 나온다.
- 응답 시간(ms, 한 번 데운 뒤 7번의 가운데값, 설정 켬/끔): 4,566줄(600문장 블록 끝) 기준 110/112 → 100/101, 3,959줄(블록 중간
  `CHR_387_PKG.|`) 88/85 → 75/80, 4,567줄 끝 `SELECT … FROM` 110/113 → 98/100. 브랜치에서 3,367줄 끝 블록 89/86, 3,365줄 중간 블록
  68/68, 1,500문장 블록 하나 707/725. 느려지지 않았다(앞 단말 찾기는 트리 깊이만큼만 내려감). 큰 블록의 수백 ms는 기준 빌드에도 있는 파싱 시간이다.
- Query Manager: 캐시가 찬 뒤 블록 안 완성은 질의 0개. 끝난 뒤 모든 문맥에 열린 트랜잭션이 없었다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번).

## PL/SQL 선언부

선언부에 초기값(`v NUMBER := 1;`), `EXCEPTION`, `%ROWTYPE`·`%TYPE`, `TYPE … IS TABLE OF`·`IS RECORD`, `CURSOR c IS SELECT …`가 있는
Oracle 블록에서는 블록 안의 완성이 모두 깨져 있었다(앱 변경 387의 호출 제안, FROM 뒤 테이블, 별칭 점 뒤 열). 목록이 아예 없거나, 글자로
거르지 않은 키워드·테이블·스키마 100여 개가 나왔다.

원인(형태마다 구문 트리로 확인):

- **초기값 `:=`.** `localTypedVariable`(`SQLStandardParser.g4`)이 `=`와 `DEFAULT`만 받았다. 선언부가 실패하면 `sqlQuery`의 두 갈래
  (`variableStatement`, `proceduralBlock`)가 같은 단말에서 막히고, ANTLR는 규칙을 끝낼 수 있는 스크립트 변수 갈래(`DECLARE v NUMBER`)를
  고른다. 그 뒤 블록 전체가 오류 단말로 붙고 오류는 보고되지 않는다. PostgreSQL에서는 `:`가 이름 붙은 매개변수 접두어로 읽혀
  (`CustomNamedParameterPrefix`, 접두어가 둘 이상인 방언) `Colon`만 받아서는 고쳐지지 않았다.
- **`EXCEPTION`, `%ROWTYPE`·`%TYPE`.** 같은 길. 선언 규칙에 예외 선언이 없고, `%`(`Percent`)는 문법 어디에도 쓰이지 않았다.
- **`TYPE … IS …`, `CURSOR c IS …`.** 선언 규칙에 없어 `DECLARE`에서 바로 실패하고(no viable alternative) 트리가 사라진다. 기존
  `cursorDeclaration`은 이름이 앞에 오는 형태(`DECLARE c CURSOR FOR`, `c CURSOR FOR`)만 읽는다.
- **루틴 본문**(`CREATE PROCEDURE … IS v NUMBER := 0; BEGIN`): `routineDeclarationsAndBlock`이 실패해 `routineBodyTokens`가 첫 `;`까지만
  가져가고 나머지는 오류 단말이 된다. 중첩 `DECLARE`(BEGIN 안)는 구조가 대부분 남아 기준 빌드에서도 완성이 되었다.

고친 것(문법, 규칙 번호를 바꾸지 않도록 새 규칙은 끝에 둠):

- `localTypedVariable`에 `:=`(`assignmentOperator: (Colon|CustomNamedParameterPrefix) EqualsOperator`).
- `localVariableType`에 `anchoredTypeReference: qualifiedName Percent anyWord`. 데이터 형식이 아니므로 의미 모델은 형식을 찾지 않는다
  (`collectTypeReference`가 `UNKNOWN`, 질의 없음).
- `proceduralDeclaration`에 `proceduralCursorDeclaration`(`CURSOR c [(매개변수)] [RETURN 형식] IS 질의`), `proceduralExceptionDeclaration`
  (`e EXCEPTION`), `proceduralTypeDeclaration`(`TYPE t IS|AS …`, 본문은 읽지 않음).
- 모델: `proceduralCursorDeclaration`도 `SQLQueryRelationDeclarationStatement`로 읽어 커서 질의 안의 FROM 뒤·별칭 점 뒤 완성이 된다.

설계 결정:

- **선언부에서만.** 새 형태는 모두 `proceduralDeclaration` 아래에 있어 선언부(`DECLARE`·루틴 `IS` 뒤)에서만 읽힌다. PL/SQL 커서를
  `cursorDeclaration`의 갈래로 넣으면 그 규칙이 쓰이는 문장 맨 앞(스크립트 최상위, 블록 안)에 `CURSOR`가 키워드로 제안되었다(완성의 키워드
  목록은 문법을 술어 없이 따라간다). 그래서 따로 규칙을 두고 모델에 연결했다.
- **`NOT NULL`·`CONSTANT`는 넣지 않았다.** `NOT NULL`을 `localTypedVariable`에 넣으면 MariaDB 최상위 `DECLARE CONTINUE HANDLER FOR NOT FOUND …`가
  블록으로 읽혔다(예측 단계에서 `typeModifier`의 술어를 보지 않아 `FOR`가 형식 수식어로 지나감). `CONSTANT`, `SUBTYPE`, `PRAGMA`는 어휘 토큰이 없다.
- **`TYPE` 본문은 읽지 않음.** 표·레코드·`REF CURSOR` 정의는 행이나 변수를 만들지 않아 완성에 쓸 것이 없다.

보내는 질의: 없음(캐시가 찬 뒤 블록 안 완성 질의 0개).

### 확인 (2026-12-15, 앱 변경 398)

기준 빌드(`de9ca6d5ee`)와 브랜치 빌드를 각자 테스트 작업 공간·설정·데이터 폴더로 실행했다. 임시 개체: Oracle 1521의 `CHR_398_` 테이블,
프로시저 둘, 패키지(프로시저 둘). 확인 뒤 모두 지웠다.

- 파싱 비교(트리 전체, 오류 수 포함): 앱 안에서 Oracle·PostgreSQL·SQL Server·MariaDB 연결의 표본 208문장을 두 빌드에서 비교했다.
  다른 것은 PL/SQL 선언이 있는 문장(Oracle 표본, Oracle 선언을 PostgreSQL로 나눈 조각)과 PostgreSQL `DO $$`·`CREATE FUNCTION … $$`의
  `:=`·`%TYPE`·`%ROWTYPE` 선언(전에는 `$$` 본문 전체를 잃었고 이제 블록으로 읽음)뿐이다. 앱 밖에서 873문장과 그 모든 앞부분(7,201개)을
  GENERIC·T-SQL·Firebird 절차 구문과 PostgreSQL식 `:` 접두어로 비교해도 다른 것은 위 PostgreSQL `DO` 블록의 앞부분 14개뿐이다.
  SQL Server `BEGIN … END`, MariaDB 복합문, 일반 SQL은 같다.
- 완성(설정 켬): 위 다섯 형태와 모두 섞은 블록, `CREATE PROCEDURE … IS` 본문, 중첩 블록에서 `CHR_398_P|` → `CHR_398_PROC_A`, `CHR_398_PROC_B`,
  `CHR_398_PKG`, `CHR_398_PKG.|` → 두 프로시저, `FROM CHR_398|` → `CHR_398_T`, `t.|` → `ID`, `NAME`, `AMOUNT`(선언이 없는 블록과 같음).
  커서 질의 안의 `FROM`·별칭 점 뒤도 같다. 초기값 자리(`v NUMBER := CHR_398_P|`)는 `SELECT CHR_398_P| FROM dual`과 같은 값 자리 제안이다.
- 앱 변경 387의 회귀 목록 155개: 위 형태의 목록만 바뀌었고, 나머지는 다른 작업의 임시 개체가 더해진 것 말고 같다.
- 선언한 지역 변수(`v`)는 선언이 없던 블록에서도 제안되지 않는다(이번 범위 밖).
- 한국어·영어 화면에서 목록이 같다. 끝난 뒤 모든 문맥에 열린 트랜잭션이 없었다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 빌드의 단위 테스트 596개는 모두 통과.

문법을 읽는 다른 곳(검토 뒤 확인, 기준 빌드 `de9ca6d5ee`와 브랜치 빌드를 같은 방법으로 앱 안에서 돌려 결과를 줄 단위로 비교):

| 쓰는 곳 | 확인한 것 | 결과 |
|---|---|---|
| 스크립트 나누기의 문장 시작 단말(`SQLScriptParser.ScriptElementContinuationDetector`, `LSMInspections.prepareOffquerySyntaxInspection().predictedTokenIds()`) | 단말 이름 집합, 예측 낱말, 방언별 시작 낱말(Oracle·PostgreSQL·SQL Server·MariaDB) | 같음. 24개(`ALTER` … `WITH`). `TYPE`·`EXCEPTION`·`CURSOR`·식별자·`%`·`:`는 두 빌드 모두 없음 |
| 스크립트 실행의 문장 나누기(`SQLScriptBatches.extractQueries`, 쿼리 창의 스크립트 실행과 같은 호출) | 16개 스크립트 × 네 연결 = 64개의 요소 수·시작·길이·글. 일반 문장, `/` 있는·없는 Oracle 블록(초기값, 예외·`%ROWTYPE`·`TYPE`·`CURSOR`), `/` 뒤 SELECT가 있는 `CREATE PROCEDURE`·`FUNCTION`, PostgreSQL `DO $$`·`CREATE FUNCTION … $$`(`LANGUAGE` 앞·뒤), SQL Server `GO`, MariaDB `DELIMITER` 복합문·`DECLARE CONTINUE HANDLER`·`BEGIN NOT ATOMIC` | 같음 |
| DDL 뒤 탐색기 갱신(`SQLObjectOperationRecognizer.recognizeAll`, `SqlMetadataRefresh`) | 위 스크립트의 DDL과 Oracle `CREATE OR REPLACE PROCEDURE`(초기값)·`FUNCTION`(`%TYPE`)·`PROCEDURE`(`CURSOR`·예외·`%ROWTYPE`·`TYPE`), PostgreSQL `CREATE FUNCTION … $$ DECLARE v int := 1; …`이 돌려주는 연산 | 같음(`CREATE`, `PROCEDURE`/`FUNCTION`, 이름). Oracle 루틴은 기준 빌드에서 본문이 오류라 머리 이름으로(`recognizeRoutineHead`), 브랜치에서는 트리로(`recognizeTree`) 찾지만 결과가 같다 |
| 같은 것, 실제 실행 | 탐색기의 Procedures·Functions 폴더를 먼저 읽어 두고 쿼리 창에서 네 문장을 스크립트로 실행 | 두 빌드 모두 수동 새로 고침 없이 새 루틴이 폴더에 나옴. 대조: 창 밖에서 만든 프로시저는 나오지 않음 |

- PL/SQL 블록 안 완성(이름만 쓴 호출, FROM 뒤, 별칭 점 뒤)은 파싱이 블록 구조를 잡을 때만 나온다. 선언부의 초기값·`EXCEPTION`·`%ROWTYPE`·
  `%TYPE`·`TYPE`·`CURSOR … IS SELECT`는 앱 변경 398에서 읽게 했다("PL/SQL 선언부"). 선언부의 `CONSTANT`·`NOT NULL`·`SUBTYPE`·`PRAGMA`,
  `END` 없는 블록, 한 줄에 쓴 두 문장, 블록 안 빈 줄, 패키지 본문은 작업 429에서 된다("PL/SQL 블록의 문장과 선언부"). 남은 것:
  - 문법은 여전히 `CONSTANT`·`NOT NULL`·`SUBTYPE`·`PRAGMA`와 `CREATE PACKAGE BODY`를 읽지 못한다. 작업 429는 그런 블록을 선언을 지운 글로
    다시 읽을 뿐이라 그 선언의 이름은 쓰이지 않는다. 루틴 매개변수의 `%TYPE`(`routineArgument`)도 그대로다.
  - 복합 트리거(`COMPOUND TRIGGER`)의 시점 구역, 패키지 명세의 선언 자리. 트리거 본문의 `:NEW.|`·`:OLD.|`은 작업 1363에서 된다("트리거의 NEW와 OLD").
  - 블록 안 `INTO` 없는 `SELECT t.| FROM …`은 선언과 관계없이 목록이 비어 있다(`t.` 뒤가 문장 조각으로 읽힘, 기준 빌드도 같음).
  - 선언한 지역 변수는 블록 문장 맨 앞에 제안하지 않는다.
- 테이블 자리(`SELECT * FROM sch.`)의 같은 분기(`ROWSET`)도 `prepareProceduresCompletions`의 결과를 버린다. 이름 없는 FROM 뒤는 일부러
  프로시저를 내지 않으므로(`prepareTableCompletions`) 바꾸지 않았다. 테이블 반환 함수를 FROM 뒤에 내려면 따로 정한다.
- `DROP PROCEDURE x`·`DROP TRIGGER x` 같은 다른 객체 이름 자리도 `DbObjectRef`가 테이블 자리에서만 쓰이는 같은 제한이 있을 수 있다(확인하지 않음).
- 값 자리의 함수 제안은 SQL Server에서 테이블 반환 함수와 프로시저도 섞어 내고 `name(:@x)`를 넣는다(upstream 동작, 바꾸지 않음).
- **ShardSphere 스트림 객체(2026-11-22, 원인 앱 변경 #158 3항, 2026-11-22 앱 변경 #163에서 만듦).** 스트림 테이블(`X`)·연속 테이블(`B`, `C`)·연속 스트림
  테이블(`Y`)은 SELECT로 읽히지만(연속 쿼리 `I`는 200753) FROM 뒤와 별칭 점 뒤에 나오지 않았다. 완성은 스키마의 `getChildren`에서 `DBSTable`·`DBSView`만
  고르고(`SQLQueryCompletionContext.collectTables`), 열은 이름을 `getChild`로 찾은 객체의 `getAttributes`에서 온다. 완성 엔진은 바꾸지 않고 모델이
  답한다: Altibase 계열 스키마의 개체 목록이 서버 확장의 객체를 더하고([altibase.md](altibase.md) "서버 확장"), ShardSphere 번들이 열이 있는 객체를 낸다.
  FROM·JOIN·`소유자.` 뒤에 스트림 테이블(테이블 아이콘)과 연속 테이블 셋(뷰 아이콘)이 나오고, 별칭 점 뒤에 `"$INSERT_TIME"`과 정의한 열이 나온다.
  연속 쿼리는 나오지 않는다. 종류 글은 모든 DB와 같은 "- Table" / "- View"다. 자세한 것은 [shardsphere.md](shardsphere.md) "자동 완성의 스트림 객체".

## PL/SQL 블록의 문장과 선언부

앱 변경 387·398 뒤에도 Oracle 블록 안의 완성(이름만 쓴 호출, FROM 뒤, 별칭 점 뒤)이 나오지 않던 경우: 선언부에 `CONSTANT`·`NOT NULL`·
`SUBTYPE`·`PRAGMA`가 있는 블록, `END`가 아직 없는 블록, 한 줄에 쓴 두 문장(`NULL; CHR_P|`). 같은 원인으로 블록 안 빈 줄 뒤, 중첩
서브프로그램이 있는 선언부, `CREATE PACKAGE BODY`·`CREATE TYPE BODY`의 서브프로그램에서도 나오지 않았다(작업 429).

원인 두 가지:

- **문장 범위.** 완성은 커서 자리의 문장을 스크립트 파서(`SQLScriptParser.extractQueryAtPosImpl`, `model.sql`)에서 받는다. 그 시작은 글자로
  정한다. 커서 줄의 커서 앞에 `;`가 있고 그 뒤에 글이 있으면 그 `;` 뒤(`SQLScriptParser.java`:773-801), 아니면 커서 앞 마지막 빈 줄 뒤
  (:766-806, 기본 구분 방식 "빈 줄과 구분자"). 블록을 모르므로 한 줄의 두 문장과 블록 안 빈 줄에서는 블록의 뒷부분(`CHR_P END;`)만 분석했다.
  `END`가 없는 블록은 블록 안 단말을 값어치 있는 토큰으로 세지 않아(`hasValuableTokens`는 :607-613에서만 켜지고 블록 안에서는 :456의
  `continue`가 건너뜀) 문서 끝에서 문장이 없고(null), 완성은 문장 밖 키워드 24개만 냈다. 2026-12-27부터 파서는 닫힌 블록 안의 `;` 뒤를 시작으로 보지 않는다
  ([swing-query-commands.md](swing-query-commands.md) "SQLite 스크립트 나누기"). 빈 줄과 `END`가 없는 블록은 그대로다.
- **선언.** 문법(`SQLStandardParser.g4`, `model.lsm`)에는 아무 선언이나 받는 갈래가 없어, 읽지 못하는 선언 하나(`NOT NULL`, `SUBTYPE`,
  `CONSTANT`, 몇몇 중첩 서브프로그램)가 블록의 구문 트리를 무너뜨린다. `CONSTANT`나 `PRAGMA` 하나만 있으면 다른 낱말로 잘못 읽혀 우연히
  되기도 했지만, 섞이면 목록이 없거나 글자로 거르지 않은 100여 개가 나왔다. 패키지·타입 본문은 문법에 규칙이 없다.

고친 것(`ui.swing`만, 방언 기능 `isRoutineCallByNameInBlocks`가 켜진 방언만: Oracle, 그 방언을 물려받는 YashanDB):

- `SqlProceduralBlockText`: 문서의 분할에서 일반 SQL 부분(주석·문자열·따옴표 이름은 방언의 분할기가 나눈 그대로 뺌)의 낱말과 `;`만 세어
  블록 구조를 따라간다. 커서가 블록 안이면 바깥 블록 전체(`DECLARE`·`BEGIN`·`CREATE …`부터 닫는 `END [이름];`까지)를 커서 문장으로
  한다. 블록을 여는 것과 닫는 것은 클래스 Javadoc에 적었다. 커서 앞 마지막 `/` 줄 뒤부터 세므로 긴 스크립트에서도 그 뒤만 읽는다.
- `END`가 없는 블록: 커서 줄 끝까지를 문장으로 하고, 분석할 글 뒤에 열린 것을 닫는 낱말(`END IF;`, `END LOOP;`, `END;`, 선언부는
  `BEGIN NULL; END;`)을 붙인다. 글 끝에서 끝난 블록은 완성 엔진이 글 끝 앞의 이름을 값 자리로 읽어(괄호 붙은 함수, 테이블) `END`가 있는
  블록과 목록이 달랐다. 붙인 낱말은 문서에 없고, 문장의 위치·길이는 문서의 것이다.
- 선언: 먼저 쓴 그대로 분석하고, 문법이 블록을 읽지 못했을 때만(커서 자리를 감싸는 `proceduralBlock` 규칙이 없거나, 선언 안에 오류 단말)
  커서가 없는 선언을 공백으로 지운 글로 다시 분석한다(`SqlCompletionAnalysis.obtainCompletionContext`). 다시 분석한 블록도 문법이 읽지
  못하면(커서가 읽지 못하는 선언 안) 처음 것을 쓴다. 지울 때 커서가 든 선언(커서 질의, 초기값, 중첩 서브프로그램)은 남는다.
- 패키지·타입 본문: 커서가 서브프로그램 안이면 그 서브프로그램만, 초기화 부분(`BEGIN`)이면 본문 전체를 분석하고, 머리
  (`PROCEDURE p(a NUMBER) IS`, `CREATE PACKAGE BODY k IS`)를 같은 길이의 `DECLARE`와 공백으로 바꿔 익명 블록으로 읽게 한다.
- 글자 수와 줄은 그대로라 위치와 교체 범위는 문서와 같다(문장 접두어를 지우는 `blankStatementPrefix`와 같은 방식).

설계 결정:

- **스크립트 파서는 그대로.** 실행(F5, 스크립트 실행)의 문장 나누기가 같은 파서를 쓴다. 블록을 아는 문장 찾기를 파서에 넣으면 실행 범위가
  바뀌고, 그 코드는 앱 변경 387·398이 이 기능을 둔 곳(`SQLQueryCompletionContext`)도 아니다. 완성만 블록 범위를 다시 정한다.
- **문법도 그대로.** `model.lsm`은 이 작업에서 바꿀 수 있는 번들이 아니다. 선언부에 아무 선언이나 받는 갈래를 넣는 것(블록 문장의
  `proceduralStatementTokens`와 같은 것)이 근본 해결이고, 그러면 다시 분석하는 경우가 줄고 그 선언의 이름도 쓰인다. 따로 정할 선택지로 남긴다.
- **문법의 판정을 따름.** 선언 형태를 낱말 목록으로 골라 지우지 않는다. 문법이 읽는 선언은 지우지 않으므로 값 자리의 지역 변수(`WHERE n`)
  같은 지금의 완성은 그대로다. 처음에는 늘 지웠다가 앱 변경 387의 회귀 목록에서 `WHERE |`의 지역 변수 `n`이 빠져 바꿨다.
- **비용.** 블록 구조 세기는 4,567줄(192KB) 스크립트 끝 블록에서 0.5ms 안팎, `/` 줄이 없어 처음부터 세면 2~4ms다. 다시 분석은 문법이 읽지
  못한 블록에서만 한다(전에는 완성이 되지 않던 경우).
- **블록 밖은 그대로.** 커서가 블록 밖이거나 이 방언이 아니면 아무것도 하지 않는다. 복합 트리거처럼 따라가지 못하는 구조도 그대로 둔다.

되는 것과 안 되는 것(설정 "저장 프로시저와 함수도 제안" 켬, Oracle):

| 자리 | 기준 빌드 | 지금 |
|---|---|---|
| 선언부에 `CONSTANT` 하나 | 됨(우연히) | 됨 |
| 선언부에 `NOT NULL`, `SUBTYPE`, 넷을 섞음 | 거르지 않은 100여 개 / 없음 | 됨 |
| `PRAGMA EXCEPTION_INIT`, `PRAGMA AUTONOMOUS_TRANSACTION` | 됨 | 됨 |
| `END` 없는 블록(문서 끝, 뒤에 다른 문장, `IF` 안, `CREATE PROCEDURE` 본문) | 문장 밖 키워드 24개 / 없음 | 됨(닫힌 블록과 같은 목록) |
| 한 줄의 두 문장(`NULL; CHR_P\|`, `v := 1; CHR_P\|`, `IF … THEN NULL; CHR_P\| END IF;`) | 없음 | 됨 |
| 블록 한 줄 전체(`BEGIN NULL; CHR_PKG.\| END;`) | 됨 | 됨 |
| 블록 안 빈 줄 뒤 | 없음 | 됨 |
| `TYPE … IS RECORD/TABLE OF/REF CURSOR/VARRAY` | 됨 | 됨 |
| `EXCEPTION` + `PRAGMA EXCEPTION_INIT`, 예외 처리부(`WHEN OTHERS THEN`) | 됨 | 됨 |
| 중첩 서브프로그램이 있는 선언부 뒤 본문 | `LANGUAGE` 하나 | 됨 |
| 중첩 서브프로그램 본문 안, 앞선 선언(`PROCEDURE p;`) | 됨 | 됨 |
| 레이블 `<<l>>`, 중첩 블록, `IF`·`LOOP`·`CASE` 안 | 됨 | 됨 |
| 주석·문자열 안의 `;`·`BEGIN`·`END`, `CASE … END` 식 | 됨 | 됨 |
| `CREATE PROCEDURE`·`FUNCTION`(`PRAGMA`, `SUBTYPE`, `END 이름;`) | 없음 / `LANGUAGE` | 됨 |
| `DECLARE`에 상수가 있는 트리거 본문 | 없음 | 됨 |
| `CREATE PACKAGE BODY`·`CREATE TYPE BODY`의 서브프로그램, 패키지 초기화 부분 | 없음 | 됨 |
| `/` 줄 뒤, 빈 줄로 끝난 문장 뒤, `SET SERVEROUTPUT ON` 줄 뒤의 블록 | 됨(한 줄의 두 문장이 아니면) | 됨 |
| 트리거의 `:NEW.\|`·`:OLD.\|` | 없음 | 없음(선언 없는 트리거도 같아 블록 범위와 관계없음, 원인은 확인하지 않음) |
| 복합 트리거, 패키지 명세의 선언 자리 | 없음 | 없음(따라가지 않음, 전과 같음) |
| 따옴표 이름을 쓰는 중(`"CHR_P\|`) | 없음 | 없음 |

제안하지 않는 자리는 앱 변경 387과 같다: 선언부(커서가 선언 안), 식 안(`v := CHR_|`, `IF CHR_| = 1`, 인자), 문자열·주석, `END LOOP` 뒤 이름,
블록이 끝난 뒤. 식 자리(`v := CHR_|`)는 블록 안 다른 줄의 식과 같은 값 자리 목록(테이블, 패키지)이고 프로시저는 없다. 초기값 자리
(`v NUMBER := CHR_|`)는 앱 변경 398과 같이 `SELECT CHR_| FROM dual`과 같은 값 자리 제안이다(upstream 동작).

보내는 질의: 앱 변경 387과 같다(메타데이터 문맥의 카탈로그 SELECT, 캐시에 있으면 없음). 쿼리 창의 세션에는 아무것도 보내지 않는다.

### 확인 (2026-12-16, 작업 429)

기준 빌드(`d845f757c8`)와 브랜치 빌드를 각자 테스트 작업 공간·설정·데이터 폴더로 실행했다. 임시 개체: Oracle 1521의 `CHR_429_` 테이블,
프로시저 둘, 함수, 패키지(프로시저 둘, 함수 하나). 확인 뒤 모두 지웠다. 제안 목록은 앱 안에서 `SqlCompletionAnalysis.compute`(Ctrl+Space와
같은 요청)로 받았고, 목록 화면과 고른 뒤의 글은 편집기에서 완성을 열어 확인했다.

- 이번 형태 87자리(남은 세 경우, 위 표의 형태, 제안하지 않는 자리, PostgreSQL `DO $$`·SQL Server `BEGIN … END`·일반 SQL, 설정 끔):
  다른 것은 31자리다. 28자리는 위 표의 "됨"이 된 자리로, 목록은 닫힌 블록의 것과 같다(`CHR_429_P|` → `CHR_429_PROC_A`, `CHR_429_PROC_B`,
  `CHR_429_PKG`, `CHR_429_PKG.|` → `PKG_PROC`, `PKG_PROC2`, `SYSTEM.CHR_429_P|`도 같음). 2자리는 한 줄·패키지 본문 안의 식 자리
  (`NULL; v := CHR_429_|`)로, 블록 안 다른 줄의 식과 같은 테이블·패키지 목록이고 프로시저는 없다. 1자리는 아래 설정 끔이다.
  선언부 안, 인자, 조건, 문자열, 주석, `END LOOP` 뒤, 블록 뒤는 그대로다.
  PostgreSQL `DO $$`(상수, 한 줄, `END` 없음), SQL Server `BEGIN … END`(한 줄, `END` 없음, `DECLARE @c`), 일반 SQL 두 문장은 같다.
  설정을 끄면 `END` 없는 블록에서 거르지 않은 문장 밖 키워드 24개가 없어진다(닫힌 블록과 같음).
- 회귀: 앱 변경 387 목록 159자리, 398 목록 31자리를 같은 시각에 두 빌드로 받았다. 다른 것은 `END` 없는 블록, 한 줄의 두 문장, 패키지 본문
  자리(387 목록 7자리, 398 목록 3자리)뿐이다. 블록 안 `WHERE |`의 지역 변수 `n`, 선언부 자리의 목록은 같다.
- 넣기: `NOT NULL`·`SUBTYPE`·넷을 섞은 블록, `END` 없는 블록, 한 줄의 두 문장, 블록 안 빈 줄, 패키지 본문에서 목록을 열고 프로시저
  (`CHR_429_PROC_A`, `SYSTEM.` 뒤 `CHR_429_PROC_B`), 패키지(`CHR_429_PKG`), 패키지 안 프로시저(`PKG_PROC2`)를 고르면 입력 중인 이름 자리에
  들어간다(`CHR_429_P` → `CHR_429_PROC_A`, `CHR_429_PKG.` → `CHR_429_PKG.PKG_PROC2`, 다른 글은 그대로). 선언부 안과 `v := CHR_429_P|`에는
  프로시저가 나오지 않는다. 화면 문구는 바뀌지 않아(종류 글은 앱 변경 387과 같은 `- Procedure`, `- PACKAGE`) 한국어 화면은 따로 찍지 않았다.
- 트랜잭션: 쿼리 창이 쓰는 주 문맥에서 수동 커밋으로 `INSERT`를 해 둔 채(열린 트랜잭션) 블록 안 완성 네 번(`NOT NULL`, `END` 없음, 한 줄,
  패키지 본문)을 그 세션으로 받았다. Query Manager에 기록된 문장은 0개, 다른 연결에서 그 행이 보이지 않고(커밋 안 됨), 트랜잭션은 열린
  그대로였다. 확인 뒤 테스트가 직접 롤백했다.
- 응답 시간(ms, 한 번 데운 뒤 11번씩, 두 빌드를 번갈아 세 번 돌린 33번의 가운데값, 설정 켬): 4,567줄 끝 600문장 블록 494 → 501,
  3,960줄 중간 블록 275 → 274, 4,568줄 끝 `SELECT … FROM` 103 → 101, 3,370줄 끝 작은 블록 91 → 91, 3,369줄 끝 `CONSTANT` 블록 91 → 91,
  `/` 줄이 없는 4,506줄 끝 블록 492 → 492, 4,507줄 끝 `SELECT` 101 → 101, 설정 끔 492 → 490과 101 → 101. 느려지지 않았다. 전에 되지
  않던 자리는 블록 전체를 분석하므로 그 블록의 크기만큼 걸린다: 3,365줄 끝 작은 블록의 한 줄 51 → 52, `END` 없음 89 → 89, 600문장 블록에서
  한 줄 57 → 446, `END` 없음 100 → 488, `NOT NULL` 선언 101 → 496(기준 빌드는 목록이 비었거나 거르지 않은 105개).
- 빌드의 단위 테스트는 모두 통과(마지막 모듈 263개). 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 것: Oracle·YashanDB
  쿼리 창의 PL/SQL 블록 안 자동완성(블록 밖, 다른 DB, 마우스 올림·Ctrl+클릭, 실행의 문장 나누기는 바꾸지 않음).

## 본문 안의 문장

Oracle이 아닌 DB의 트리거·프로시저·함수 본문에서 자동 완성이 읽는 문장(작업 878). 실행은 `CREATE …` 전체를 한 문장으로 보내고, 완성은 커서가 있는
본문 안의 문장 하나를 읽는다.

- **까닭.** 문법은 입력 중인 문장이 든 본문을 일부만 읽어, 전체를 분석하면 `SELECT l.| FROM t l`, `DELETE FROM t WHERE |`, `INSERT INTO t (|`에
  열과 테이블이 나오지 않는다. 문장 하나만 분석하면 본문 밖에서 쓴 같은 문장과 같은 제안이 나온다.
- **문장 범위.** `SqlProceduralBlockText.findInnerStatement`가 스크립트 파서가 준 문장 안에서 커서 앞의 `;`(첫 문장은 `BEGIN`, `BEGIN ATOMIC`,
  `BEGIN TRY`)부터 다음 `;`까지를 뗀다. 문자열, 주석, 따옴표 이름 안의 `;`는 세지 않는다. 글이 없는 자리에서는 문장 시작 키워드가 나온다.
  - 배치가 있는 방언(SQL Server, Sybase)에서는 빈 줄도 경계다(설정 "빈 줄로 문 끝내기"가 "사용 안 함"이 아닐 때). `;` 없이 빈 줄로 나눈 본문에서도 커서의 문장만 읽는다. 열린 괄호 안에서는 커서 뒤의
    빈 줄이 문장을 끝내지 않고, 설정이 "자동"이면 뒤에 문장을 시작하는 낱말이 오는 빈 줄만 경계다. 본문의 첫 문장은 머리의 `AS`(블록 없는 함수는 `RETURN`) 뒤에서 시작한다. 모듈의 끝에서는 마지막 문장이 `;`나 빈 줄로 끝났으면
    글이 없는 자리로, 아니면 그 문장이 이어지는 것으로 본다. 다른 방언에서는 빈 줄을 경계로 보지 않는다.
  - 배치가 있는 방언의 본문에서는 `;`도 빈 줄도 없이 이어 쓴 문장도 나눈다(작업 1401). `BatchStatement`가 낱말을 차례로 읽는다: `SELECT`, `UPDATE`, `DECLARE`, `IF`, `EXEC`, 목록이 있는 `WITH`처럼 문장을 시작하는
    낱말에서 다음 문장이 시작하고, `ELSE`, `END`, `END TRY`, `END CATCH`는 문장 사이의 표시다. 앞 문장에 아직 필요한 낱말은 시작이 아니다(`INSERT`의 `SELECT`·`EXEC`, `UPDATE`의 `SET`, `UNION` 뒤의 `SELECT`, `MERGE`의 `THEN UPDATE`,
    `WITH` 목록 뒤의 문장, `ROWS FETCH`, `ON DELETE CASCADE`, `GRANT SELECT`). 괄호와 `CASE … END` 안에서는 나누지 않는다. 구문 트리로 나누지 않는 까닭은 시간이다: 2,000문장에서 7초가 들었다.
  - 모듈 밖의 T-SQL 스크립트도 같다(작업 1421). 스크립트 파서는 `;`도 빈 줄도 없이 이어 쓴 문장을 한 문장으로 준다. 완성과 이름 이동(Ctrl+클릭, 마우스 올림)만 커서의 문장을 떼어 읽고, 실행은 전과 같은 글을 보낸다.
  - 배치가 없는 방언에서는 제어문의 머리도 경계다: `IF … THEN`, `CASE` 문의 `THEN`, `ELSE`, `WHILE … DO`, `FOR … DO` 뒤에서 문장이 시작한다. `CASE` 식과 `MERGE`에도 `THEN`이 있으므로 그 부분의 첫
    낱말이 제어문일 때만 끊는다. 루틴 밖에 쓴 `IF`도 같다(MariaDB).
- **밖에서 선언한 이름.** 매개변수와 `DECLARE` 변수는 떼어 낸 문장에 없으므로 전체도 분석해 그 이름(`LOCAL_VARIABLE`)을 더한다. T-SQL 모듈은 전체 대신 아래처럼 읽는다.
- **스크립트 변수**(`getVisibleScriptVariables`)는 두 분석 모두 문장 전체의 자리에서 찾는다. 떼어 낸 문장의 자리에서 찾으면 본문의 나머지를 스크립트의
  다른 문장으로 보고 한 번 더 읽는다. 본문에서 선언한 이름은 전체의 분석이 준다. T-SQL 모듈에서는 떼어 낸 문장의 자리에서 찾는다(아래).
- **배치가 있는 방언(SQL Server, Sybase)의 모듈**은 정의부터 배치 끝까지가 한 문장이고([swing-query-commands.md](swing-query-commands.md) "SQL Server 프로시저·함수·트리거의 본문"),
  `BEGIN` 없는 본문도 그 안에 든다. 문법은 `BEGIN` 없는 본문에서 이름을 읽지 못하고, `BEGIN`이 있어도 긴 본문을 읽는 데 몇 초가 든다. 그래서 완성은 모듈 전체를 분석하지 않는다(작업 984):
  - **매개변수**는 `SqlProceduralBlockText.findHeading`이 모듈의 머리에서 이름과 형식만 읽어 같은 자리에 놓인 `DECLARE` 문장으로 만든다. 기본값, `OUTPUT`, `READONLY`는 뺀다.
  - 스크립트 변수는 떼어 낸 문장의 자리에서 찾고, 그 매개변수와 본문 앞쪽의 `DECLARE`를 스크립트의 문장처럼 읽는다. 모듈 앞의 스크립트에서 보이는 것은 전과 같다.
  - 커서 앞에 `BEGIN`이 있으면 `asBlock`이 앞쪽의 `DECLARE`와 떼어 낸 문장만 남긴 글(나머지는 공백, 위치는 그대로)을 `BEGIN` 블록으로 만들어 한 번 더 분석한다. `FROM` 뒤의 테이블 변수는
    문법이 블록 안에서만 읽는다. 글 안의 `END`에 짝이 없으면 앞에 `BEGIN`을 더한다.
  - 커서 앞에 `BEGIN`이 없으면 떼어 낸 문장만 분석한다. 이름 이동도 떼어 낸 문장에서만 찾는다.
  - **문법이 읽지 못하는 `DECLARE`.** 형식 앞의 `AS`(`DECLARE @a AS int, @b int`), 여러 이름 가운데의 테이블 변수(`DECLARE @p int, @t TABLE (…)`), 커서 변수가 있으면 문법은 그 이름부터 읽지 못한다. 스크립트 변수로 읽을 때는
    `withoutRelations`가 `AS`, 테이블 변수, 커서의 형식을 공백으로 지우고(위치는 그대로, 모듈 밖의 스크립트에서도), 블록으로 읽을 때는 `addPieces`가 이름마다 `DECLARE`를 붙여 나눈다. 늘어난 글은 앞의 공백으로 밀려 커서 자리의 위치는
    바뀌지 않는다. `;` 없이 이어 쓴 `DECLARE`는 다음 문장을 시작하는 낱말에서 끝난다.
- **테이블 변수(T-SQL).** 커서의 문장은 따로 분석하고, 블록으로 읽어도 문법은 다 쓰지 않은 문장(`l.`)이 있으면 블록의 일부만 읽는다. 그래서 테이블 변수는 글이 아니라 이미 읽은 이름으로 넘긴다(작업 1239): `findTableVariables`가 커서 앞의
  선언을 하나씩 주고, 하나씩 분석한 이름과 열(`SQLQueryRelationDeclarationStatement.getBinding`)을 `recognizeQuery`가 커서 문장의 시작 문맥에 둔다. 스크립트에서는 같은 배치의 앞 문장과 커서의 문장 자신, 모듈에서는 본문 앞쪽의 선언과
  함수가 돌려주는 테이블(`RETURNS @r TABLE (…)`)이다. `GO` 뒤에서는 보이지 않는다. 이름은 대소문자를 가리지 않는다.
- **`@`만 쓴 자리.** `@`로 시작하는 낱말에는 문장의 어디서든 변수를 제안한다(`SQLQueryCompletionContext.prepareTypedVariableCompletions`). 문법에는 `@`만 쓴 이름이 없어, 그 자리가 열을 기대하는 자리로 보이지 않거나
  (`UPDATE … SET 열 = @`) 구문 트리가 그 앞에서 끝난다(`VALUES (@`). 그래서 낱말을 글에서 읽고, 변수는 의미 모델이 없는 문장(`IF`, `PRINT`)에도 있도록 `SQLQueryModel`이 갖는다. 테이블 이름이 올 자리(`FROM @`)에는
  테이블 변수만 나온다. 문자열과 계정의 호스트(`user@`)에는 나오지 않는다.
- **문법이 앞부분을 읽지 못한 문장.** 커서 앞에 문법이 인식한 낱말이 하나도 없으면(T-SQL의 `IF 1 = 1 SELECT …`에서 `IF`와 조건) `LSMInspections`가 그 앞의 낱말로 ATN을 처음부터 돌린다.
- **전체를 쓰는 경우.** 떼어 낸 문장에서 키워드만 나오고 전체에서 다른 것이 나오면 전체의 제안을 쓴다(T-SQL은 전체 대신 위의 블록).
- Oracle은 이름만 쓴 루틴 호출 때문에 블록 구조가 필요해 블록 전체를 분석하는 그대로다(위 "PL/SQL 블록의 문장과 선언부").
- **이름 이동**(`SqlObjectNavigation`)은 본문에서 선언한 이름도 찾아야 하므로 전체에서 먼저 찾고, 없으면 떼어 낸 문장에서 찾는다.
- **AI 도우미**가 읽는 커서의 문장은 전체다. 실행되는 것과 같아야 한다.

**남은 것:** 사용자 정의 테이블 형식의 변수와 매개변수(`DECLARE @t dbo.형식`)의 열, 스크립트가 만든 임시 테이블(`#t`)의 열은 나오지 않는다. 이름 이동은 테이블 변수의 열을 찾지 못한다.
모듈 밖의 T-SQL 스크립트에서 `;`도 빈 줄도 없이 이어 쓴 문장에는 앞 문장의 이름이 나온다.
이름 이동은 `BEGIN`이 있는 T-SQL 본문을 지금도 전체로 읽는다. PostgreSQL의 `$$ … $$` 본문(함수, `DO`)은 파서에 따옴표 글이라 떼어 내지 않는다. 전과 같이 별칭 점 뒤와 `WHERE` 뒤에 열이 나오지 않는다.

**확인 (2026-12-27, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트. 문장 10개를 본문 모양마다 넣어 제안을 비교):**

| DB와 본문 | 고치기 전 | 고친 뒤 |
|---|---|---|
| SQLite 트리거: 한 줄·여러 줄의 첫째·둘째·마지막 문장, 빈 줄 앞뒤, `CASE … END` 뒤 | 열·테이블이 없거나 일부 | 본문 밖의 문장과 같음 |
| MariaDB 트리거·프로시저, SQL Server 프로시저·트리거, PostgreSQL `BEGIN ATOMIC`: 같은 모양 | 빈 줄 뒤에서만 나옴 | 본문 밖의 문장과 같음 |
| MariaDB 변수·매개변수, SQL Server `@변수`, PostgreSQL 매개변수 | 나옴 | 나옴 |
| PostgreSQL `$$` 함수와 `DO`, Oracle 프로시저·트리거·패키지 | 일부 | 같음 |
| 이름 이동: Oracle 패키지 본문, SQL Server `IF … BEGIN` 안의 열·별칭 | 없음 | 찾음 |

회귀 테스트는 실행하지 않았다.

**T-SQL 모듈 확인 (2026-12-28, 이 브랜치 빌드, 같은 방법).** "전"은 본문의 빈 줄과 `BEGIN` 없는 본문의 `;`에서 문장을 나누던 파서의 결과다.

| 본문 | 전 | 지금 |
|---|---|---|
| `BEGIN … END`, 빈 줄이 있음: `DECLARE` 변수 | 없음 | 나옴 |
| `BEGIN` 없음, `DECLARE` 뒤의 문장: 변수 | 나옴 | 나옴 |
| `BEGIN` 없음, `AS` 바로 뒤가 `DECLARE`: 변수 | 없음 | 나옴 |
| 빈 줄로만 나눈 문장, 빈 줄이 든 괄호: 열·테이블 | 나옴 | 나옴 |
| 완성의 연산 시간, 2,000줄, `BEGIN` 없음 | 78~312 ms | 140~218 ms |
| 완성의 연산 시간, 2,000줄, `BEGIN … END`와 빈 줄 | 78~140 ms | 3.7~4.1초(`;`로 나눈 같은 본문은 3.9~4.7초). 작업 984에서 줄임, 아래 |

회귀 테스트는 실행하지 않았다.

**T-SQL 모듈의 매개변수와 시간 (작업 984, 2026-12-29, 이 브랜치 빌드, 시험 서버 SQL Server, 앱 안 시험 에이전트).** 시간은 본문의 95% 자리에 넣은 문장 여섯 가지의 연산 시간이다. "전"과 "지금"은 다른 시각에 한 번씩 잰 값이고
시험 PC에서 다른 빌드도 돌고 있었다.

| 본문 | 전(26.4.4) | 지금 |
|---|---|---|
| 매개변수(`SELECT @`, `WHERE id = @`, `SET id = @p`), `BEGIN` 있음·없음 | 없음 | 나옴 |
| `BEGIN` 없음, `AS` 바로 뒤와 인라인 함수의 `RETURN` 뒤 첫 문장: 열·테이블 | `LANGUAGE`뿐 | 본문 밖의 문장과 같음 |
| 2,000줄, `BEGIN … END`, `;`로 나눔 | 7.5~16.7초 | 0.13~0.35초 |
| 2,000줄, `BEGIN … END`, 빈 줄로 나눔 | 3.3~7.5초 | 0.07~0.1초 |
| 2,000줄, `BEGIN` 없음 | 0.08~0.45초 | 0.07~0.28초 |
| 200줄, `BEGIN` 없음, `;`도 빈 줄도 없음 | 0.8~4.0초 | 0.02~0.45초 |
| 200줄, `BEGIN … END`, `;`도 빈 줄도 없음 | 0.4~1.0초 | 0.4~1.9초 |

마지막 줄은 떼어 낼 문장이 본문 전체라서 줄지 않았다. 작업 1401이 줄였다(아래). 프로시저·함수·트리거 여섯 개의 자리 1,360곳에서 제안의 종류(변수, 열, 테이블)를 전과 견주었다: 줄어든 곳은 둘이고, 둘 다 전체를 잘못 읽어 테이블이
나오던 자리다(커서 선언의 `SELECT` 바로 뒤, `OPEN c` 다음 줄). 다른 두 곳은 제안이 없던 자리에서 위의 예외가 난다(트리거의 첫 문장 `IF UPDATE(…)`의 두 낱말). 회귀 테스트는 실행하지 않았다.

**`;` 없이 이어 쓴 T-SQL 문장 (작업 1401, 2027-01-02, 이 브랜치 빌드, 시험 서버 SQL Server, 앱 안 시험 에이전트).** 실제 테이블 둘에 쓴 문장 16개를 `CREATE`, `ALTER`, `CREATE OR ALTER` 프로시저와 트리거에 넣고 테이블과 열의 이름을
본문 밖에 혼자 쓴 문장의 제안과 견주었다. `SELECT` 뒤에 `;` 없이 이어 쓴 자리에서 전에는 그 `SELECT`의 이름이 나왔다.

| 본문 | 전 | 지금 |
|---|---|---|
| `SELECT` 뒤에 `;` 없이 이어 쓴 문장, `BEGIN` 없음: 제안이 같은 자리 | 96곳 중 6 | 90 |
| 같은 자리, `BEGIN … END` | 32곳 중 4 | 30 |
| 이름 이동이 찾은 이름, `BEGIN` 없음 | 156개 중 60 | 144 |
| 이름 이동이 찾은 이름, 트리거의 `BEGIN … END` | 26개 중 10 | 24 |
| 2,000문장, `;` 없음: 완성 한 번 | 2.8초 | 0.1초 |
| 2,000문장, `;` 있음: 완성 한 번 | 0.12초 | 0.1초 |

다른 8곳은 `IF @p = 1 SELECT | FROM t`다. 혼자 쓴 문장에는 제안이 없고, 지금 본문에서는 열이 나온다. 찾지 못한 이름은 CTE의 열 별칭이고, 혼자 쓴 문장에서도 찾지 못한다. 같은 본문을 `;`로 나눈 것과 나누지 않은 것도
견주었다(문장 묶음 45개, 236곳): 이름이 다른 곳은 커서가 낱말에 붙은 `UNION ALL|`뿐이다. 회귀 테스트는 실행하지 않았다.

**모듈 밖의 같은 문장 (작업 1421, 2027-01-02, 이 브랜치 빌드, 시험 서버 SQL Server, 앱 안 시험 에이전트).** 1,094자리 가운데 프로시저 안에 쓴 같은 문장과 이름이 같은 자리가 597곳에서 1,086곳이 되었다(나머지 8곳은
함수에만 쓰는 `RETURN (SELECT …)`). Ctrl+클릭은 104곳 가운데 82곳에서 96곳(나머지는 CTE의 열 별칭). `;` 없는 2,000문장의 목록 하나는 2.3초에서 0.2초.

### 긴 본문의 응답 시간

완성과 Outline은 커서가 든 문장 전체를 문법으로 읽고, 본문 하나가 문장 하나다. 시간은 거의 모두 거기에 든다. 문법 분석기는 예측의 두 단계를 모두
기억하므로 한 번 읽은 본문은 고친 자리만 새로 배운다([sql-parser-memory.md](sql-parser-memory.md) "둘째 단계도 기억한다"). 본문의 95% 자리에 문장을 하나씩
더하며 앱에서 잰 연산 시간(ms). "전"은 같은 빌드에 예측의 첫 단계만 기억하는 `LSMPredictionCache`를 넣은 값이다.

| 본문 | 완성: 전 / 지금 | Outline: 전 / 지금 |
|---|---|---|
| SQL Server, 이 저장소의 SQL로 만든 194줄 | 15~46 / 15~46 | 10,328~10,484 / 281~453 |
| SQL Server, 같은 모양의 UPDATE 200줄 | 1,687~2,171 / 171~375 | 1,625~1,906 / 109~250 |
| SQL Server, 2,000줄 | 18,062~18,578 / 1,140~1,312 | 17,687~18,937 / 1,109~1,312 |
| SQLite, 2,000줄 | 12,640~18,625 / 1,125~1,375 | 13,140~18,015 / 1,062~1,312 |
| MariaDB, 2,000줄 | 12,171~16,437 / 1,125~1,250 | 12,437~16,875 / 1,031~1,203 |
| PostgreSQL, 2,000줄 | 12,234~13,750 / 1,031~1,250 | 11,843~13,140 / 1,140~1,234 |
| Oracle, 2,000줄 | 12,359~17,578 / 1,218~1,390 | 12,156~15,859 / 1,187~1,328 |

- 완성의 제안은 전과 지금이 모두 같다.
- 194줄 본문의 완성은 본문 전체를 읽지 않아 전에도 빨랐다: SQL Server에서는 스크립트를 나누는 규칙이 `CASE` 식의 `END`를 본문의 끝으로 보아 그 뒤를
  짧은 문장으로 나눈다. Outline 값은 본문 전체를 한 문장으로 넘겨 잰 것이다.
- **SQLite 트리거:** 트리거 본문을 문장 하나로 읽게 되면서(작업 862) 본문 안의 이름을 알게 된 대신 본문 길이만큼 시간이 든다. 마지막 문장의 완성은 20·200·1,000줄에서
  16 ms 아래였던 것이 140·1,234·9,093 ms가 됐고, 둘째 단계를 기억한 지금은 2,000줄에서 1,125~1,375 ms다.
- 분석은 작업 스레드에서 돌아 입력을 막지 않는다. 다음 글자가 들어오면 돌던 분석은 취소되고, 문법은 토큰을 읽어 가며 100개마다 취소를 확인해
  멈춘다(`LSMAnalyzerImpl.CancelableTokenStream`). 규칙에 들어갈 때 확인하면 늦다: 예측 한 번이 본문 끝까지 읽을 수 있다. 확인의 비용은
  500줄 본문을 번갈아 읽어 잰 값으로 2%쯤이고 흔들림보다 작다.

- **SQL Server 완성**의 값은 작업 984 전의 것이다. 지금은 본문 전체를 읽지 않는다(위 "본문 안의 문장"). Outline은 그대로다.

**남은 한계:** 서로 다른 문장이 많은 본문을 처음 읽을 때는 200줄에 11~27초가 든다. 문법이 문장의 모양을 처음 배우는 시간이다. 커서 밖의 문장을 지우고 읽으면
줄일 수 있지만 본문에서 선언한 이름, 레이블, 임시 테이블을 잃을 수 있어 하지 않는다.

## 문법이 읽지 못하던 자리 (작업 1250, 2026-12-29)

26.5.1까지 아래 자리에는 열이 나오지 않았다. 문법이 그 부분을 모르는 글로 읽어 이름이 의미 모델에 들지 않았기 때문이다. 같은 이름은 Ctrl+클릭과 마우스 올림에서도 찾지 못했다.

### 괄호 안의 조건

`WHERE (a.x = b.|)`, `ON (a.x = b.|)`, `HAVING`, `CASE WHEN (…)`, `SELECT (a.x = b.|)`.

- **까닭.** 문법의 값(`valueExpressionAtom`)은 `(값 모르는 글)`도 받는다. `(a.x = b.y)`를 값 `a.x`와 모르는 글 `= b.y`로 읽고, 괄호 안의 조건을 읽는 규칙(`booleanPrimary`)까지 가지 않았다.
- **고침.** 괄호 안의 값 뒤에 올 수 있는 모르는 글(`unexpectedValueTail`)에서 조건의 낱말(`=`, `AND`, `IS`, `LIKE` …)을 뺐다. `(a.x COLLATE c)`처럼 조건이 아닌 글은 전과 같이 받는다.
- `SELECT` 목록에서는 문법이 비교를 읽지 않는다. 그 글은 그대로 두고, 괄호 안의 모르는 글도 `SELECT` 목록의 자리로 본다(`LSMInspections.performSubtreeTests`). 열은 나오지만 그 이름의 Ctrl+클릭은 되지 않는다.
- `(a.x = 1) |` 뒤의 키워드는 괄호 없이 쓴 `a.x = 1 |` 뒤와 같다. 전에는 값 뒤의 키워드(`IN`, `BETWEEN`, `NOT`, `MATCH`, `OVERLAPS`)도 나왔다.

### UPDATE의 SET 대상

`UPDATE t l SET l.|`, `SET l.x = 1, l.|`, `SET (l.|`, `UPDATE l SET l.| FROM t l`, `UPDATE t l JOIN u ON … SET l.|`. 대상에 별칭이 붙으면 그 뒤의 `SET l.x = u.|`에서도 열이 나오지 않았다.

- **까닭.** 문법의 SET 대상(`setTarget`)은 이름 하나만 받았다. 점이 있으면 `SET` 전체를 모르는 글로 읽었다. 괄호로 묶은 목록의 이름은 문법이 읽어도 의미 모델이 쓰지 않았다.
- **고침.** 대상에 `테이블.열`도 받는다. 이름 하나로 쓴 대상은 전과 같이 바꾸는 테이블에서만 찾고, 테이블이나 별칭이 붙은 대상은 `FROM`의 원본에서도 찾는다(`SQLQueryUpdateModel`). T-SQL은 바꾸는 테이블의 별칭을 `FROM`에서 주기 때문이다. 바꾸는 테이블은 전과 같이 정한다.
- PostgreSQL은 `SET l.x`를 받지 않지만 목록은 어느 데이터베이스에서나 같다. 쓴 사람이 별칭을 직접 쳤고, 틀린 까닭은 서버가 알린다. `SET |`의 목록은 별칭을 내놓지 않는다.

### DELETE의 다른 테이블

`DELETE l FROM t l JOIN u ON u.|`, `DELETE FROM t USING u WHERE u.|`, `DELETE FROM l FROM t l JOIN u …`(T-SQL).

- **까닭.** 문법의 `DELETE`는 테이블 하나와 `WHERE`만 받았다. 그 뒤의 글은 읽지 않고 버렸다.
- **고침.** `FROM` 앞의 대상 이름, 조인, `USING`과 두 번째 `FROM`을 읽는다. 조인은 `SELECT`의 `FROM`과 같은 모델로 읽는다. `USING`의 테이블은 지우는 테이블이 아니므로 따로 두고 이름을 풀 때만 함께 본다(`SQLQueryDeleteModel`).
- 데이터베이스마다 받는 꼴이 다르므로, 읽기만 하고 `USING`이나 두 번째 `FROM`을 목록에 내놓지는 않는다(`LSMInspections`). `DELETE |`과 `DELETE FROM t |`의 목록은 전과 같다.

### 세미콜론 없이 이어진 문장

`BEGIN … END` 안에서 `;` 없이 이어 쓴 문장. T-SQL에서는 보통 이렇게 쓴다. `BEGIN SELECT 1 ⏎ SELECT l.| FROM t l END`에는 아무것도 나오지 않았다.

- **까닭.** 문법이 모르는 글(`anyUnexpected`)과 모르는 문장(`proceduralStatementTokens`)은 다음 문장의 첫 낱말과 블록의 `END`까지 삼켰다. 그 뒤의 이름은 의미 모델에 들지 않았다.
- **고침.** 모르는 글은 `END`와 `INSERT`에서, 모르는 문장은 `SELECT`, `INSERT`, `UPDATE`, `DELETE`에서 끝난다. `ON DELETE CASCADE`는 문장의 시작이 아니다. `CASE … END`는 한 덩이로 읽는다(`unexpectedCase`).
- **이름으로 쓴 낱말.** `END`와 `INSERT`는 열 이름이기도 하고(`SELECT start, end FROM t`), `GRANT SELECT, INSERT ON t`의 `SELECT`는 권한이다. 문법은 미리 읽는 동안 술어를 계산하지 않아 앞뒤를 보고 고르지 못한다. 그래서 파서에 주기 전에 앞뒤 토큰으로 정한다(`KeywordNameTokenSource`). 이름인지 알 수 없으면 키워드로 둔다. 어휘 분석기는 스크립트를 문장으로 나누는 데도 쓰므로 고치지 않았다.
- **치다 만 글.** 문법은 블록에 읽지 못하는 곳이 하나라도 있으면 본문 전체를 버린다. 전에는 모르는 글이 `END`를 삼켜 우연히 읽히던 본문이 있었다. 이제 읽지 못한 본문은 블록의 낱말(`BEGIN`, `IF`, `ELSE`, `WHEN`, `LOOP`, `END` …)을 문장 사이의 표시로 바꾸어 한 번 더 읽는다(`LooseBlockWords`). 조건이 끝나지 않은 `IF`나 짝이 없는 `END`가 있어도 나머지 문장의 이름이 나온다. 온전한 본문은 한 번만 읽는다. `INTO` 없는 `INSERT`(T-SQL과 MySQL이 받는다)와, 막 친 `INSERT`나 `DELETE` 낱말 하나(`unfinishedStatement`)도 문장으로 읽는다.
- `SELECT a, ⏎ |` 뒤에 블록의 `END`가 와도 `SELECT` 목록의 자리로 본다(`SQLQueryRowsProjectionModel`).
- 실행은 이 나무로 스크립트를 나누지 않는다. `;` 없이 이어진 문장은 전과 같이 하나로 보낸다.

### 닫히지 않은 괄호

`SELECT max(t.| FROM t`, `INSERT INTO t (|`, `WHERE id IN (SELECT u.| FROM u`. 편집기가 `)`를 넣지 않았거나 지웠을 때다.

- **까닭.** 문법은 닫히지 않은 괄호부터 뒤를 읽지 못한다. `FROM`이 읽히지 않아 열이 없거나, 바깥 문장의 열과 테이블이 나왔다.
- **고침.** 문법은 그대로다. 완성 요청에서만 문장의 글에 `)`를 넣어 한 번 더 읽는다(`SqlOpenBrackets`). 커서 앞의 글은 그대로라 넣을 자리는 문서와 같다. 완성만 읽는 글이므로 실행, 읽기 전용 검사, Outline은 달라지지 않는다.
- **닫는 자리.** 커서의 낱말 바로 뒤. 커서가 괄호 안에서 연 `CASE`에 있으면 그 `END` 뒤. 하위 쿼리는 절의 차례가 거꾸로 가는 낱말이나 `THEN`·`BEGIN` 같은 낱말 앞, 없으면 문장 끝이다.
  커서 뒤의 짝 없는 `)`는 거기까지 갈 수 있는 가장 안쪽 괄호의 것이다.
- **어느 목록을 쓰나.** 점 뒤에서는 닫은 글을 먼저 읽고, 이름이 나오면 그것만 쓴다. 다른 자리에서는 쓴 그대로 읽은 목록을 두고, 닫은 글에 새 이름이 있을 때만 바꾼다. 닫은 글이 언제나 낫지는 않다(`IN (|`의 `()`는 문법에 없다).
- `AS` 뒤에서는 닫지 않는다. `CAST(x AS |`에는 형식이, `WITH w AS (|`에는 문장이 온다. 30겹보다 깊으면 닫지 않는다. 문법이 겹친 괄호를 읽는 데 200겹이면 8초가 들고, 3,000겹이면 메모리가 모자란다.
- 남은 것: `OVER (ORDER BY t.|)`와 `SUBSTRING(t.| FROM 2)`는 괄호가 닫혀도 문법이 읽지 못한다.

- **시간.** 분석은 전과 같이 백그라운드에서 하고 다음 키가 취소한다. 닫지 않은 괄호가 없으면 한 번만 읽는다. SQL Server에서 잰 것(두세 번의 범위):

| 글 | 자리 | 전 | 뒤 |
|---|---|---|---|
| 문장 10,000개(`;`) | 점 뒤 | 1.8~2.2초 | 0.8~2.1초 |
| 문장 10,000개(`;`) | 점 없음 | 1.1~1.5초 | 0.9~1.1초 |
| 10,000줄 문장 하나 | 점 뒤 | 15~23초 | 9~12초 |
| 10,000줄 문장 하나 | 점 없음(두 번 읽음) | 10~16초 | 19~28초 |
| 10,000줄 문장 하나, 괄호가 닫힘 | 점 뒤 | | 9~10초 |

### MERGE 문장

`MERGE INTO t c USING u l ON (c.id = l.|)`, `WHEN MATCHED THEN UPDATE SET |`, `WHEN NOT MATCHED THEN INSERT (|) VALUES (l.|)`. 26.5.1까지 `MERGE` 안에는 아무 이름도 나오지 않았다.

- **까닭.** 문법에 `MERGE`가 없어 문장 전체를 모르는 글로 읽었다.
- **고침.** `mergeStatement`를 읽고 의미 모델(`SQLQueryMergeModel`, 갈래마다 `SQLQueryMergeBranchModel`)을 만든다. SQL Server(`TOP`, 힌트, `BY SOURCE`, `OUTPUT`, `OPTION`), Oracle(갱신과 삽입의 `WHERE`, `DELETE WHERE`, `LOG ERRORS`),
  PostgreSQL(`ONLY`, `DO NOTHING`, `OVERRIDING`, `RETURNING`)의 꼴을 데이터베이스와 상관없이 모두 받는다. 틀린 까닭은 서버가 알린다.
- **보이는 열.** 넣거나 바꿀 열은 대상 테이블에서만 찾는다. 값과 조건은 갈래에 따라 다르다: `MATCHED`는 둘 다, `NOT MATCHED`는 원본, `NOT MATCHED BY SOURCE`는 대상.
- **낱말.** `MERGE`와 `MATCHED`는 키워드로 더하지 않았다. 그러면 이 이름의 열과 테이블, `INNER MERGE JOIN`을 다르게 읽는다. 어휘 분석기는 문장 나누기에도 쓰이므로 그대로 두고, `KeywordNameTokenSource`가 `MERGE` 문장으로 보이는 곳에서만
  토큰의 종류를 바꾼다. 확실하지 않으면 전처럼 이름이다. 세 토큰(`MERGE`, `MATCHED`, `MERGE_TAIL`)은 어떤 글과도 맞지 않는 글자로 적어 어휘 분석기가 스스로 만들지 않는다.
- **`OUTPUT`·`RETURNING`·`OPTION`·`LOG`의 토큰이 따로인 까닭.** 아무 낱말이나 받게 하면 문법이 다른 문장에서도 식 뒤의 낱말을 `MERGE`의 끝으로 내다봐, `MERGE`가 없는 글의 나무가 달라졌다.
- 문장을 시작하는 낱말의 목록에는 `MERGE`를 더하지 않는다(`LSMInspections`의 `mergeWord`). 스크립트를 나누는 자리와 문장 첫 낱말의 제안은 전과 같다.
- 남은 것: `inserted`·`deleted`의 열은 나오지 않는다.

### 열 이름의 첫 글자를 친 뒤

`INSERT INTO t (i|`, `UPDATE t SET i|`, `SET (i|)`, `MERGE`의 `SET i|`와 `INSERT (i|)`, `JOIN u USING (i|)`. 26.5.1까지 빈 자리에는 열이 나오고, 한 글자를 치면 사라졌다. `WHERE i|` 같은 값 자리는 나왔다.

- **까닭.** 이 자리에는 열 이름만 온다. 의미 모델은 친 낱말이 어느 테이블의 열인지 알지만(`ColumnNameFromRowsData`), 완성은 문법에도 "여기서 열 이름이 시작할 수 있나"를 물었다. 이름 안에서는 새 이름이 시작할 수 없으므로 답은 언제나 아니오였다.
- **고침.** 친 낱말의 출처가 그런 열 이름이면 문법에 묻지 않는다(`isColumnNameTyped`). 문법의 답은 고치지 않는다. `SELECT id AS i|`처럼 새 이름을 짓는 자리도 문법에서는 같은 열 이름이라, 거기에 있는 열을 내놓게 되기 때문이다. 이름 뒤에 넣는 빈칸도 빈 자리와 같다.
- 같은 출처를 쓰는 `ALTER TABLE t DROP COLUMN i|`(`ALTER`, `RENAME`)과 `REFERENCES u (u|)`에서도 열이 나온다. `ALTER TABLE t ADD COLUMN i|`는 새 이름이라 나오지 않는다.
- 남은 것: `CREATE TRIGGER … UPDATE OF |`에는 칠 때도 열이 나오지 않는다.

### INSERT, UPDATE, DELETE, MERGE 앞의 WITH

`WITH d AS (SELECT …) DELETE FROM t WHERE id IN (SELECT id FROM d)`. 26.5.1까지 이 네 문장 앞의 `WITH`는 의미 모델에 없었다. 그래서 `WITH`의 하위 쿼리 안에는 열이 나오지 않았고, 문장 안에서는 `d`를 실제 테이블로 찾아 `d.` 뒤가 비었으며, Outline에는 문장만 보였다.

- **구조.** `SQLQueryWithStatementModel`이 하위 쿼리들과 문장을 묶는다. 하위 쿼리의 모델과 이름을 찾는 맥락은 `SELECT`와 같은 것을 쓴다(`SQLQueryExpressionMapper.collectCteSubqueries`). 문법은 이미 `WITH`를 읽으므로 고치지 않았다. 최상위 문장과 블록 안의 문장이 한 곳(`SQLQueryModelRecognizer.recognizeDataStatement`)에서 모델을 만든다.
- **자동 완성.** `WITH`의 이름이 테이블이 올 자리(`FROM`, `JOIN`, `USING`)에 나오고, 그 열이 `d.` 뒤와 조건에 나온다. 문장의 모델이 읽지 않는 빈 자리에는 이름만 알려 주고, 무엇을 내놓을지는 `WITH`가 없을 때처럼 문법이 정한다(`KnownRowsSources`).
- **바꾸는 테이블.** `INSERT INTO`, `UPDATE`, `DELETE FROM`, `MERGE INTO` 바로 뒤의 이름은 실제 테이블에서 먼저 찾는다. 대부분의 DB는 거기서 `WITH`의 이름을 보지 않는다. 그 이름의 테이블이 없으면 `WITH`에서 찾는다. SQL Server의 `WITH d AS (…) DELETE FROM d WHERE |`에 `d`의 열이 나온다. 이 자리에 `WITH`의 이름을 내놓지는 않는다.
- **이름 이동.** `d`에서 `WITH`의 `d`로 간다. **Outline.** `SELECT`처럼 `WITH` 아래에 하위 쿼리와 문장이 온다.
- 남은 것: SQL Server에서 `WITH`의 이름이 실제 테이블과 같으면 바꾸는 테이블을 실제 테이블로 본다.

### INSERT, UPDATE, DELETE 안의 쿼리

`INSERT INTO t (id) SELECT | FROM u`, `UPDATE t SET nm = (SELECT | FROM u)`, `DELETE FROM t WHERE id IN (SELECT | FROM u)`. 26.5.1까지 이런 빈 자리에는 아무것도 나오지 않거나 `t`의 열만 나왔다. 세 문장의 모델이 안쪽 쿼리의 모델을 들고 있으면서 하위 노드로 등록하지 않아, 커서 자리로 그 쿼리를 찾을 수 없었다. 글자를 치면 이름의 기호에서 바로 찾으므로 그때는 나왔다.

- **등록.** `SQLQueryInsertModel`은 넣을 행을, `SQLQueryUpdateModel`은 테이블, `SET`, `FROM`, `WHERE`, `ORDER BY`를, `SQLQueryDeleteModel`은 `WHERE`를 하위 노드로 등록한다. `SQLQueryRowsTableValueModel`은 `VALUES`의 값을 등록한다. `MERGE`의 모델은 전부터 모두 등록한다.
- **보이는 이름.** 조건과 `SET`의 하위 쿼리에는 `SELECT`의 하위 쿼리처럼 안쪽 쿼리의 이름과 바깥 테이블의 이름이 함께 나온다. `INSERT`의 쿼리와 `UPDATE`의 `FROM` 안에 있는 쿼리에는 바꾸는 테이블이 보이지 않으므로 그 열이 나오지 않는다.
- **SET의 값.** `UPDATE t SET nm = | FROM u`에 `u`의 열도 나온다. `FROM`이 있으면 값의 자리마다 따로 범위를 두고, 대상의 자리(`SET |`)에는 전처럼 바꾸는 테이블의 열만 나온다.

### 열 목록 없는 INSERT와 그 뒤의 WITH

`INSERT INTO t SELECT | FROM u`, `INSERT INTO t WITH d AS (…) SELECT | FROM d`, `INSERT INTO t (id) WITH d AS (…) SELECT | FROM d`. 26.6.0까지 문법은 `INSERT INTO t` 뒤에 여는 괄호만 읽었고, 괄호 뒤에는 `WITH`를 읽지 않았다. 나머지 글이 통째로 빠져 완성에는 테이블만 나오고, 그 쿼리의 이름은 Ctrl+클릭, 별칭 목록, Outline에 없었다.

- **문법.** `insertQuery`가 열 목록 없는 쿼리와 `DEFAULT VALUES`를, `insertWithQuery`가 `WITH`가 앞에 온 쿼리를 읽는다. `insertQuery`는 테이블이나 괄호로 시작하지 않는다. 그렇게 하면 `INSERT INTO t |`에 쓸 수 없는 테이블 이름이 제안된다. SQL Server의 `INSERT INTO t WITH (TABLOCK)`도 읽는다(`insertHints`).
- **블록 안.** `INSERT INTO t ⏎ SELECT …`는 이제 한 문장이다. 전에는 `INSERT`와 `SELECT` 두 문장으로 읽었다. 스크립트를 문장으로 나누는 일은 이 문법을 쓰지 않으므로 실행은 그대로다.

### 비어 있는 ORDER BY

`SELECT id FROM t ORDER BY |`에는 26.6.0까지 테이블 이름이나 키워드만, 하위 쿼리에서는 바깥 이름만 나왔다. 문법이 `ORDER BY` 뒤에 항목이 하나는 있어야 읽었기 때문이다. `GROUP BY`처럼 항목 없이도 읽는다. `SELECT`, 하위 쿼리, `OVER (…)`, `UPDATE`, `GROUP_CONCAT(… ORDER BY |)`에 같은 규칙이 쓰인다. `ORDER BY` 바로 뒤에 올 수 없는 `WHERE`, `GROUP`, `HAVING`은 목록에서 빠진다.

### 이미 있는 행을 만난 INSERT

`INSERT … ON CONFLICT (id) DO UPDATE SET |`(PostgreSQL, SQLite)와 `INSERT … ON DUPLICATE KEY UPDATE |`(MySQL, MariaDB). 26.6.0까지 문법이 `ON`부터 읽지 않아 테이블이나 `SELECT`의 이름이 나오고, 거기 쓴 열은 찾지 못했다.

- **토큰.** `INSERT … SELECT … FROM u JOIN v ON …` 뒤에서는 `ON`만 보고 조인과 구별할 수 없다. 그래서 `KeywordNameTokenSource`가 `INSERT` 문장 안에서 뒤에 `CONFLICT (`, `CONFLICT DO`, `CONFLICT ON`, `DUPLICATE KEY`가 오는 `ON`에 따로 둔 토큰(`INSERT_CONFLICT`, `INSERT_DUPLICATE`)을 준다. `CONFLICT`라는 테이블을 조인한 글, 트리거의 `AFTER INSERT ON conflict`, `CREATE TABLE`의 `ON CONFLICT`는 전처럼 읽는다.
- **보이는 이름.** 괄호, `SET`, `WHERE`에는 넣을 테이블의 열만 나온다. `ON CONFLICT`에서는 넣으려던 행을 `excluded`로 가리킬 수 있다. 트리거의 `NEW`처럼 행을 가리키는 이름으로 두며, `excluded.|`에 열이 나온다.
- **낱말.** 절을 시작하는 `ON CONFLICT`와 `ON DUPLICATE KEY`는 DB마다 다르므로 제안하지 않는다.
- Outline에 `ON CONFLICT`나 `ON DUPLICATE KEY UPDATE` 노드와 그 안의 열이 나온다.
- 남은 것: `ON DUPLICATE KEY UPDATE`에는 넣을 행을 고른 `SELECT`의 이름이 나오지 않는다.

### DROP COLUMN과 괄호로 묶은 SET의 값

- `ALTER TABLE t DROP COLUMN |`과 `DROP COLUMN IF EXISTS |`에 `t`의 열이 나온다. 전에는 첫 글자를 친 뒤에만 나왔고, `IF EXISTS` 뒤에는 친 뒤에도 나오지 않았다.
- 26.6.0까지 문법은 `DROP COLUMN` 뒤에 `CASCADE`나 `RESTRICT`가 꼭 있어야 했다. 그래서 그것이 없는 `ALTER TABLE t DROP COLUMN c`를 객체를 바꾸는 문장으로 알아보지 못해, 실행한 뒤 테이블의 열을 다시 읽지 않았다. 이제 다른 `ALTER TABLE`처럼 다시 읽는다. 읽기 전용 판단은 전부터 이 문장을 쓰기로 보았고 그대로다.
- `SET (id, nm) = (|, 1) FROM u`, `SET (id, nm) = (1, |)`, `SET nm = (|)`처럼 괄호 안의 값이 비어 있어도 읽어, `FROM`의 테이블까지 보인다.
- 남은 것: `MERGE INTO |` 앞에 `WITH`가 온 글.

### 블록 안의 JOIN

`BEGIN SELECT … FROM t x JOIN u y ON x.id = y.uid; END`처럼 이름 없는 블록 안의 `JOIN`. 앞에 다른 문장이 있거나 프로시저, 트리거의 본문이면 대개 읽었지만, 블록의 첫 문장이면 26.6.0까지 문법은 `t x`를 테이블로 읽고 `JOIN`부터 끝까지를 모르는 글로 읽었다. 그래서 조인한 테이블이 완성, Ctrl+클릭, Outline에 없고, `y.|`은 비어 있었으며, `ON |`에는 테이블 이름이 나왔다.

- 원인은 `tableReference`의 순서다. 테이블 하나와 모르는 글로도, 조인으로도 읽히는 글이라 문법은 먼저 적힌 쪽을 골랐다. 조인을 먼저 적었다. 조인이 아닌 테이블은 그대로 읽힌다.
- 같은 까닭으로 읽지 못하던 `FROM (x JOIN y ON …) LEFT JOIN z`도 읽는다. 괄호 뒤의 조인은 테이블 힌트로 읽혔다.
- 남은 것: `;` 없이 `ON |` 다음 줄에 다른 `SELECT`가 이어지면 비어 있는 조건이 그 `SELECT`까지 이어진 것으로 읽혀 열이 나오지 않는다.

### CROSS APPLY와 OUTER APPLY

SQL Server와 Oracle의 `FROM t x OUTER APPLY (SELECT | FROM u) y`(작업 1426). 26.6.0까지 문법은 `t x`부터 `APPLY`까지를 모르는 글로 읽고 그 뒤를 읽지 못했다. 그래서 하위 쿼리 안과 그 뒤의 절에 열 대신 테이블이 나왔다.

- **오른쪽.** 테이블, 함수, 하위 쿼리와 그 별칭, 열 이름을 읽는다(`crossJoinTerm`). 여러 번 이어 쓰거나 조인과 섞어도 된다. `APPLY`의 오른쪽에는 테이블 하나만 둔다. 그래야 다음 조인이 앞의 모든 테이블에서 이어진다.
- **보이는 이름.** 오른쪽에서는 `LATERAL`처럼 왼쪽 테이블의 열도 보인다. 조인한 보통 하위 쿼리에서는 보이지 않는다.
- **`a CROSS JOIN b CROSS APPLY c`.** 나무에서는 `b CROSS APPLY c`가 `CROSS JOIN`의 오른쪽에 들어가지만 `c`는 `a`의 열도 본다(`SQLQueryRowsCrossJoinModel.addTablesBefore`). `CROSS JOIN LATERAL`도 같다.
- **토큰.** `APPLY`, `CROSS`, `OUTER`를 이름으로 쓸 수 있는 DB가 있다. `KeywordNameTokenSource`가 테이블 뒤에 있고 `APPLY`가 이어지는 `CROSS`와 `OUTER`에만 따로 둔 토큰(`APPLY_JOIN`)을 준다. 이름으로 쓴 글은 전과 같이 읽힌다. 낱말은 DB마다 다르므로 제안하지 않는다.
- **서브쿼리 안의 `APPLY`.** `WHERE EXISTS (SELECT 1 FROM u CROSS APPLY (SELECT x.|) q)`의 오른쪽에서는 바깥 쿼리의 열도 보인다. 겹친 `APPLY`도 바깥 `APPLY`가 보는 것을 모두 본다(`SQLQueryNodeModel.NodeExtraContext`). 이름이 겹치면 안쪽부터 찾는다(아래 "서브쿼리의 이름"과 같음). `WITH`의 본문은 그 이름을 쓰는 쿼리를 보지 않는다.
- 남은 것: `FROM a, b CROSS APPLY c`의 `c`에는 `b`의 열만 나온다. SQL Server는 그것만 받지만 Oracle은 `a`의 열도 받는다.

### 서브쿼리의 이름

`SELECT id FROM t x WHERE EXISTS (SELECT 1 FROM v z WHERE id = 1)`(작업 1437). `t`와 `v`에 모두 `id`가 있으면 안쪽 `id`는 `v`의 열이다. SQL Server, PostgreSQL, Oracle, SQLite가 모두 그렇게 실행한다. 26.6.0까지 의미 모델은 바깥 쿼리의 열을 앞에 이어 붙이고 먼저 나온 것을 골라, 이름 이동과 마우스 올림이 `t.id`를 가리켰다. 안쪽 `*`에도 바깥 쿼리의 열이 들어가 `FROM (SELECT * FROM v) q`의 `q.`에 `t`의 열이 나왔다.

- **찾는 순서.** 안쪽 쿼리에서 먼저 찾고, 없을 때만 바깥 쿼리에서 찾는다(`SQLQueryRowsDataContext.combineWithOuter`). 안쪽과 바깥쪽을 따로 찾으므로 대소문자만 다른 안쪽 열도 바깥 열을 이긴다. `ORDER BY`와 `HAVING`에서는 안쪽 쿼리의 별칭도 바깥 열을 이긴다.
- **`*`.** 자기 쿼리의 `FROM`만 펼친다. `APPLY`와 `LATERAL`의 왼쪽 테이블도 들어가지 않는다.
- **목록.** 서브쿼리 안의 열은 안쪽 쿼리의 것이 먼저 나온다.
- **조인의 `ON`.** 서브쿼리 안의 `ON`에도 바깥 쿼리의 열이 안쪽 열 뒤에 나온다(`EXISTS (SELECT 1 FROM u JOIN v ON x.|)`, 작업 1445, `combineJoinWithOuter`). 조인한 두 테이블의 기록은 그대로 두어 외래 키로 만든 조건도 전처럼 제안한다. `USING`은 두 테이블의 열만 받으므로 바깥 열이 없다. 조인의 파생 테이블과 맨 위 `WITH` 안의 `ON`에는 그것을 쓰는 쿼리의 열이 없다.
- **`ORDER BY`와 `GROUP BY`의 서브쿼리.** `ORDER BY (SELECT max(y.|) FROM u y WHERE y.a = x.|)`을 읽는다(작업 1446, `subqueryKey`). 네 DB가 모두 `ORDER BY`에서 받고, `GROUP BY`에서는 PostgreSQL과 SQLite만 받는다. 두 절의 쉼표 뒤에는 다음 열을 제안하고 `ASC`나 `LIMIT`는 제안하지 않는다.
- **서브쿼리 안의 `WITH`.** `IN`, `EXISTS`, 값 하나인 서브쿼리, 파생 테이블, 다른 `WITH`의 본문이 `WITH`로 시작해도 읽는다(작업 1446, `subqueryWithQuery`). PostgreSQL, Oracle, SQLite가 받고 SQL Server는 받지 않아 낱말 `WITH`는 제안하지 않는다. `WITH`가 만든 이름은 그 서브쿼리 밖에 나오지 않는다.
- **토큰.** 여는 괄호 바로 뒤의 `WITH`는 `KeywordNameTokenSource`가 따로 둔 토큰(`SUBQUERY_WITH`)으로 준다. 같은 토큰을 쓰면 문장 맨 앞의 `WITH`를 두 가지로 읽을 수 있어, 전에 읽던 문장의 트리가 달라진다.
- **행을 바꾸는 `WITH`.** `IN (WITH d AS (DELETE …) …)`은 문법이 전처럼 읽지 못한다. 읽기 전용 판단은 이 트리가 아니라 JSQLParser의 형식과 글의 낱말로 하므로 전처럼 바꾸는 문장으로 본다. 네 DB가 모두 이 모양을 거절한다.
- 남은 것: 창 함수의 `OVER (ORDER BY (SELECT …))`는 읽지만 그 서브쿼리의 열은 제안하지 않는다.

### RETURNING과 괄호로 묶은 INSERT의 쿼리

`INSERT`, `UPDATE`, `DELETE` 뒤의 `RETURNING |`과 `INSERT INTO t (SELECT | FROM u)`. 26.6.0까지 `INSERT … VALUES`와 `DELETE` 뒤의 `RETURNING`은 읽지 않았다. `UPDATE t SET nm = 1 RETURNING id, nm`에서는 `RETURNING`을 별칭처럼, 그 뒤의 열을 `SET` 목록의 이어지는 대상으로 읽어 Outline에 바꾸는 열이 틀리게 나왔다. 괄호로 묶은 쿼리는 열 목록으로 읽었다.

- **토큰.** `RETURNING`은 열이나 별칭의 이름일 수도 있다. `KeywordNameTokenSource`가 괄호 밖의 `INSERT`, `UPDATE`, `DELETE` 안에서, 값이나 테이블이 올 자리가 아니고 뒤에 값, 쉼표, 문장의 끝이 오는 것에만 따로 둔 토큰(`RETURNING`)을 준다. 낱말은 DB마다 다르므로 제안하지 않는다.
- **보이는 이름.** 바꾸는 테이블의 열이 나오고, `UPDATE … FROM`과 `DELETE … USING`에서는 그 테이블의 열도 나온다. `RETURNING … INTO`도 읽는다.
- **괄호로 묶은 쿼리.** `insertBracketQuery`가 읽는다. `(WITH …)`와 `((SELECT …))`도 읽는다. `INSERT INTO t (|)`에는 전처럼 열만 나온다.
- 남은 것: `WITH d AS (DELETE … RETURNING …) SELECT …`처럼 `WITH` 안에서 행을 바꾸는 문장은 읽지 않는다.

### 트리거의 NEW와 OLD

`CREATE TRIGGER … ON t` 안의 `NEW.|`과 `OLD.|`(SQLite, PostgreSQL의 `WHEN`), `:new.|`과 `:old.|`(Oracle). 26.6.0까지 목록이 비어 있었다. 본문의 문장은 읽었지만 까닭이 셋 겹쳤다.

- **이름의 대소문자.** 행을 가리키는 이름을 저장된 대소문자 그대로 견주어, SQLite처럼 대소문자를 구별하지 않고 쓴 그대로 두는 DB에서 `new`가 `NEW`와 달랐다. 이제 그런 DB에서는 대소문자를 보지 않고 찾는다(`SQLQueryLocalVariablesContext.key`).
- **`WHEN`의 조건.** 문법이 트리거의 머리에 있는 `WHEN`을 모르는 낱말로 읽었다. `triggerCondition`이 읽고, 그 조건에서도 두 행이 보인다.
- **Oracle의 `:`.** `:new`는 바인드 변수처럼 읽혔다. `KeywordNameTokenSource`가 트리거 안에서 `:`가 이름에 바로 붙고 그 뒤에 점이 올 때만 `:`를 파서에게 보이지 않는다. 글과 자리는 그대로다. `REFERENCING NEW AS n`의 `:n.|`도 같다.
- `SELECT RAISE(ABORT, '…') WHERE NEW.|`처럼 `FROM` 없는 `SELECT`의 `WHERE`도 읽는다(`selectCondition`). `INSERT INTO t (id) SELECT 1 WHERE NOT EXISTS (…)`에도 쓰인다.
- 두 행의 이름 자체(`NEW`, `OLD`)는 제안하지 않는다.
- SQL 문장 밖의 `IF :new.|`, `:new.| := …`는 아래 "SQL 문장 밖의 행 이름".
- 남은 것: SQL Server에서 `BEGIN` 없이 쓴 트리거 본문은 읽지 않는다.

### T-SQL 트리거의 머리

- **여러 이벤트.** `AFTER INSERT, UPDATE`, `FOR INSERT`, `INSTEAD OF INSERT, DELETE`를 머리로 읽는다(작업 1417). 전에는 첫 이벤트나 `FOR`까지만 머리였고, 그 뒤를 본문으로 보아 `BEGIN`부터 읽지 못했다.
- **제안.** `FOR`, `AFTER`와 쉼표 뒤에 `INSERT`, `UPDATE`, `DELETE`가 나온다.
- **옵션.** `WITH ENCRYPTION`, `WITH EXECUTE AS`, `NOT FOR REPLICATION`도 읽는다.
- **토큰.** 머리의 `FOR`, 쉼표, `WITH`, `NOT`은 `KeywordNameTokenSource`가 T-SQL에서만 다른 토큰으로 바꾼다. 파서는 앞을 내다볼 때 술어를 보지 않아, 문법에 술어만 두면 다른 DB의 트리거도 달리 읽는다.
- 남은 것: `ON ALL SERVER`.

### 끝나지 않은 조건

`WHERE id = 1 AND |`, `OR |`, `NOT |`처럼 조건이 아직 끝나지 않은 자리(작업 1427). 26.6.0까지 문법은 `AND`, `OR`, `NOT` 뒤에 조건이 있어야 읽어, 그 낱말을 끝난 조건 뒤의 모르는 글로 보았다. 그래서 열은 나왔지만 `CASE`, `CAST`, `EXISTS`, `NOT`은 없고, 거기에 올 수 없는 `GROUP`, `ORDER`가 나왔다.

- **빈 규칙.** 뒤에 아무것도 없으면 `unfinishedPart`가 받는다. 규칙을 따로 두고 제안에서 빼서, 조건 뒤에 오는 낱말이 그 자리에 나오지 않는다. 값을 선택으로만 바꾸면 `GROUP`과 `ORDER`가 함께 나온다.
- **쓰이는 곳.** 조건을 읽는 모든 곳: `WHERE`, `ON`, `HAVING`, `CASE WHEN`, `CHECK`, `MERGE`의 `WHEN MATCHED AND`, 트리거의 `WHEN`, `CREATE INDEX … WHERE`.
- **`THEN`이 없는 `WHEN`.** `CASE WHEN id = 1 AND | END`도 읽는다. 전에는 `CASE` 전체가 모르는 글이라 목록에 `THEN`과 `END`만 있었다.
- 남은 것: `END`가 없는 `CASE WHEN … AND |`에는 열만 나오고, `count(*) FILTER (WHERE … AND |)`와 괄호 없이 시작하는 `IF EXISTS (… AND |)`는 읽지 않는다. `CHECK (… AND |)`에는 낱말만 나온다.

### 비어 있는 값과 열 목록

쉼표 앞이나 괄호 안이 아직 비어 있는 자리. 26.6.0까지 문법은 값이 하나는 있어야 읽어, 목록이 비어 있거나 테이블이 나왔다.

- **함수의 인자.** `coalesce(|, 1)`, `f(1, |, 2)`에 `f(|)`와 같은 열과 낱말이 나온다.
- **`VALUES (|)`.** 값으로 쓸 수 있는 낱말만 나온다. 전에는 거기에 쓸 수 없는 테이블과 문장의 낱말이 나왔다. `KeywordNameTokenSource`가 첫 값이 빈 괄호에만 따로 둔 토큰(`UNFINISHED_ROW`)을 준다. 여는 괄호가 같으면 행이 많은 `INSERT`를 읽을 때 행마다 두 갈래를 견주어야 한다. MySQL의 함수 `VALUES(열)`과 `MERGE`의 `VALUES`는 그대로 둔다.
- **제약 조건.** `REFERENCES u (|)`에 `u`의 열이, `ALTER TABLE t ADD FOREIGN KEY (|)`, `PRIMARY KEY (|)`, `UNIQUE (|)`에 `t`의 열이 나온다. `CREATE TABLE`에서는 그 글이 만드는 열이 나온다.
- **`CREATE INDEX i ON t (|)`.** `t`의 열과 식에 쓸 낱말이 나온다(`SQLQueryIndexCreateModel`). 전에는 괄호부터 읽지 않았다. 이제 다른 문장처럼 괄호 안의 이름을 찾으려고 그 테이블의 열을 읽는다.
- **`IN (|)`, `IN (1, |)`.** 값의 자리라서 열과 식에 쓸 낱말이 나온다. 전에는 비어 있거나, 목록이 끝난 뒤의 낱말(`GROUP`, `ORDER`, `OR`)이 나왔다. 그 뒤의 `AND |`, `ORDER BY |`도 괄호가 비어 있지 않을 때와 같다. `SELECT`는 아직 제안하지 않는다.
- **`CAST(| AS int)`.** 값이 없는 `CAST`의 `AS`는 규칙을 따로 둔다(`unfinishedCast`). 값을 쓸 자리에 `AS`를 제안하지 않기 위해서다.
- **여는 괄호 바로 뒤에 빈칸이 이어지는 자리**(`f(| , 1)`, `CAST(| AS int)`). 괄호 안의 자리로 본다(`LSMInspections`). 전에는 괄호 앞에서 올 수 있는 것을 찾았다.
- **`DELETE`의 조건 안.** `DELETE FROM t WHERE (id = |)`처럼 문장 끝이 아닌 자리에도 `t`의 열이 나온다. 전에는 낱말만 나왔다.
- **`CREATE INDEX … WHERE |`**(PostgreSQL, SQLite, SQL Server). 조건에 `t`의 열과 식에 쓸 낱말이 나온다. 전에는 괄호 뒤를 낱말의 나열로만 읽어 비어 있었다. 괄호와 `WHERE` 사이의 `INCLUDE`, `WITH`, `USING`은 여전히 낱말의 나열이다(`indexOptions`).
  조건에서 읽지 못하는 부분(`~~`, `= ANY (…)`)부터는 전처럼 `ddlStatementTail`이 받으므로 오류가 늘지 않는다. `WHERE`는 받지 않는 DB가 있어 제안하지 않는다.
- **색인의 종류.** `CREATE NONCLUSTERED INDEX`, `CREATE BITMAP INDEX`, `CREATE INDEX CONCURRENTLY`, 이름 없는 `CREATE INDEX ON t`, MySQL과 MariaDB의 `CREATE INDEX i USING btree ON t`(작업 1423)도 같은 문장으로 읽어 괄호와 `WHERE`에 `t`의 열이 나온다(작업 1415). 그 낱말과 이름 자리의 `ON`은 DB마다 달라 제안하지 않는다.
- 남은 것: `CREATE INDEX i ON t USING btree (|)`, `CREATE INDEX … WHERE (|)`와 `WHERE t.|`, `(a, b) IN ((1, 2), (|))`, `AS`도 없는 `CAST(|)`, 닫히지 않은 `VALUES (|`.

### INSERT의 별칭

`INSERT INTO t AS x (…) … ON CONFLICT … DO UPDATE SET nm = x.|`(PostgreSQL, SQLite)와 `INSERT … VALUES (…) AS new ON DUPLICATE KEY UPDATE nm = new.|`(MySQL). 26.6.0까지 문법이 별칭부터 읽지 않아, 그 뒤의 열 목록과 쿼리, 충돌 절에 테이블만 나왔다.

- 별칭은 `excluded`처럼 행을 가리키는 이름으로 둔다. `x.|`과 `new.|`에 넣을 테이블의 열이 나오고, `RETURNING`에서도 쓸 수 있다.
- 열 이름을 새로 지은 별칭(`AS new(a, b)`)은 문장만 읽고 `new.|`은 비워 둔다. 테이블의 열을 보이면 틀린 이름이 된다.
- `AS`는 DB마다 다르므로 제안하지 않는다.
- 남은 것: `AS` 없는 별칭(`INSERT INTO t x (…)`, Oracle).

### SQL 문장 밖의 행 이름

트리거 본문의 `IF`, `ELSIF`, `WHILE`, `FOR`, `CASE`, 대입의 두 쪽, `RETURN`, 프로시저 호출의 인자에 쓴 `NEW.|`, `:new.|`. 26.6.0까지 목록이 비어 있거나 테이블이 나왔다.

- **까닭.** 문법은 절차형 언어의 조건과 대입, 호출을 식으로 읽지 않고 낱말의 나열로 둔다(`proceduralCondition`, `proceduralStatementTokens`). 그래서 의미 모델에 그 안의 이름이 없었다.
- **고친 방식.** 의미 모델이 그 낱말에서 `이름.`을 찾고, 그 이름이 `NEW`처럼 행을 가리킬 때만 점 뒤에 그 행의 열을 둔다(`SQLQueryStatementModel.resolveLooseRowNames`). 친 글자로 거르는 것도 같다. 문법을 바꾸지 않아 구문 나무, 문장 나누기, 읽기 전용과 `DROP` 판정은 그대로다.
- 모르는 이름은 전처럼 둔다. 열이 있는지 확인하지 않으므로 오류 표시나 색, 이름 이동은 달라지지 않는다.
- 선언한 레코드와 반복문의 행은 아래 "선언한 레코드와 반복문의 행".

### 선언한 레코드와 반복문의 행

PL/SQL과 PL/pgSQL(`$$` 본문)에서 선언한 `r t%ROWTYPE`, `r c%ROWTYPE`와 `FOR r IN c LOOP`, `FOR r IN c(1) LOOP`, `FOR r IN (SELECT …) LOOP`, `FOR r IN SELECT … LOOP`의 `r.|`. 전에는 SQL 문장 안과 밖에서 모두 비어 있었다.

- **레코드.** 선언의 모델(`SQLQueryVariableDeclarationStatement`)이 `%ROWTYPE` 앞의 이름을 커서에서 먼저 찾고, 없으면 `SELECT * FROM 이름`을 분석해 그 열을 변수의 행으로 둔다. 이름을 풀지 못하면 전처럼 값으로만 둔다.
- **반복문.** 문법은 `FOR`와 `LOOP` 사이를 낱말의 나열로 둔다. 모델(`SQLQueryConditionalStatement`)이 `IN` 뒤의 커서를 찾거나 쿼리의 글을 따로 분석해, 반복문의 본문에서만 그 행을 보인다. `END LOOP` 뒤에는 없다.
- **따로 분석.** 쿼리를 한 번 더 읽는 대신 문법을 바꾸지 않는다. 그 분석의 이름과 오류는 문장에 더하지 않는다.
- SQL 문장 안에서는 `FROM`의 별칭과 테이블이 같은 이름의 레코드보다 앞선다.
- 레코드에 없는 열을 SQL 문장에서 쓰면 테이블의 열처럼 모르는 이름으로 본다.
- 남은 것. 문법이 읽지 않는 것: 루틴의 인자 `a t%ROWTYPE`, Oracle 트리거의 `DECLARE`, 패키지 본문에 선언한 변수. 모델이 행을 모르는 것: `TYPE … IS RECORD`로 만든 형식, Oracle의 공용 동의어(`all_users%ROWTYPE`. 쿼리의 별칭 뒤에서도 비어 있다).

### 이 문법을 읽는 곳

문법을 고치면 아래가 함께 달라질 수 있다. 확인은 문법의 나무가 달라진 글에서 한다.

| 읽는 곳 | 무엇을 읽나 |
|---|---|
| 자동 완성, Ctrl+클릭과 마우스 올림, 스크립트 변수, Outline, LSP | 의미 모델(`SQLQueryModelRecognizer`) |
| 테이블 별칭 목록 | 나무(`TableReferencesAnalyzerImpl`) |
| DDL 뒤 탐색기 갱신, 읽기 전용 검사, `DROP` 확인 | 나무(`SQLObjectOperationRecognizer`: `CREATE`·`ALTER`·`DROP`의 종류와 이름) |
| Agent의 SQL 분류, 커밋하지 않은 변경 | 읽기 전용 검사를 거쳐서만 |
| 스크립트를 문장으로 나누기 | 나무는 읽지 않는다. 문장을 시작할 수 있는 토큰 목록(`LSMInspections.prepareOffquerySyntaxInspection`)과 어휘 분석기만 쓴다 |
| 실행 취소 스크립트, 결과 편집 가능 여부, 매개변수 | 읽지 않는다(JSQLParser나 글) |

문법의 규칙은 끝에 더한다. 규칙의 번호는 이를 쓰는 번들에 상수로 박히므로, 가운데에 넣으면 다시 컴파일하지 않은 번들이 다른 규칙으로 읽는다.

### 확인

이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, 시험 서버의 SQL Server, PostgreSQL, MariaDB, Oracle. 완성 자리 228곳과 이름 29개를 DB마다 고치기 전과 뒤에 견주고, 저장소와 시험의 SQL 글(DB마다 약 3,000개)의 나무를
견주었다. 나무가 달라진 글에서는 위 표의 답(이름, 별칭 목록, Outline, 문장 나누기, 읽기 전용과 `DROP` 판정, DDL 작업)을 견주었다.

| 고친 것 | 완성 자리 | 나무가 달라진 글 | 다른 기능의 답 |
|---|---|---|---|
| 괄호 안의 조건 | 없던 28곳에 나옴, 하나는 위의 키워드 차이, 나머지는 같음 | DB마다 18개, 오류는 그대로 | 읽는 이름이 늘고 Outline 7개에 그 조건의 열이 더 나옴, 나머지는 같음 |
| `SET` 대상 | 없던 12곳에 더 나옴, 나머지는 같음 | 없음. 따로 쓴 문장 59개 중 `SET l.x`와 `SET (…)`가 있는 것 | Outline의 `UPDATE … SET (…)`에 그 열이 나옴, 나머지는 같음 |
| `DELETE`의 다른 테이블 | 20곳에 더 나옴(틀린 테이블 목록이던 3곳은 열로 바뀜), 나머지는 같음 | DB마다 3개, 오류는 2개 줄어듦 | 문장 나누기, 읽기 전용·DROP 판단, 문장 종류, 별칭 표는 달라진 글 모두와 따로 쓴 문장 121개에서 같음. Outline은 조인한 `DELETE`를 보임 |
| 세미콜론 없이 이어진 문장 | 없던 82곳에 나옴. `INSERT INTO`·`DELETE`·`INSERT` 뒤 12곳과 `IF` 안 `UPDATE`의 `WHERE` 3곳은 틀린 낱말 대신 테이블, `FROM`, 열. Oracle의 `SELECT 1 ⏎ \|`에서는 거기에 올 수 없는 값 함수가 빠짐. 나머지는 같음 | 모두 5벌에서 77~163개. 오류는 줄어든 글이 4~6개, 늘어난 글이 1~2개(깨진 글) | 문장 나누기와 읽기 전용·`DROP` 판단은 달라진 글 모두와 따로 쓴 문장 191개에서 같음. 읽는 이름이 늘고, 열 이름이 `end`인 `CREATE TABLE`과 읽지 못하던 프로시저도 DDL로 알아봄 |
| `MERGE` 문장 | `MERGE`의 자리 66곳(로컬 SQLite 파일) 중 아무것도 나오지 않던 64곳에 나오고, 한 곳은 문장 첫 낱말 대신 열이 나옴. `SET n\|`은 전처럼 비어 있음. `MERGE`가 아닌 476곳은 같음 | DB마다 3개(`MERGE`가 있는 글 모두), 오류는 1개씩 줄어듦. 나머지 약 3,000개는 같음 | 문장 나누기, 읽기 전용·`DROP` 판단, DDL 작업은 `MERGE`를 쓴 글을 비롯한 190개에서 SQLite, SQL Server, PostgreSQL, Oracle 모두 같음. 읽는 이름과 별칭 목록이 늘고 Outline에 대상, `USING`, `ON`, 갈래가 나옴 |
| 닫히지 않은 괄호 | 괄호를 쓴 자리 195곳(닫힌 짝 포함). PostgreSQL과 MariaDB에서 49곳은 없던 열이 나오고, 37곳은 틀린 이름 대신 맞는 열이 나오고, 3곳은 키워드만 다름. 나머지와 괄호가 닫힌 자리는 같음 | 없음(문법을 고치지 않음) | 읽지 않음 |
| 열 이름의 첫 글자를 친 뒤 | 이름이 나오는 자리마다 그 첫 글자를 친 933곳(로컬 SQLite 파일). 사라지던 129곳 중 90곳에 열이 나옴. 남은 39곳은 별칭을 짓는 자리거나 빈 자리의 이름이 틀린 곳. 블록 안의 닫히지 않은 괄호에서는 거기에 올 수 없는 문장 키워드가 빠짐. 글자를 치지 않은 자리는 같음 | 없음(문법을 고치지 않음) | 이름, 별칭 목록, Outline, 문장 나누기, 읽기 전용·`DROP` 판단은 190개 글에서 같음 |
| `WITH`가 앞에 온 문장 | 143곳의 이름(로컬 SQLite 파일)과 158개 글(SQLite·SQL Server·PostgreSQL·Oracle 방언). 다른 자리 1,580곳은 `WITH … INSERT`가 든 1곳에 열이 나온 것 말고는 같음 | 없음(문법을 고치지 않음) | 읽기 전용·`DROP` 판단, 문장 나누기, 별칭 목록이 모두 같음. 다른 글 2,902개는 `WITH`가 앞에 온 글만 이름과 Outline이 달라짐 |
| `INSERT`, `UPDATE`, `DELETE` 안의 쿼리 | 안쪽 쿼리의 빈 자리 753곳과 거기에 글자를 친 3,074곳(로컬 SQLite 파일, 절반쯤은 `WITH`가 앞에 옴). 빈 자리 240곳과 글자를 친 64곳에 안쪽 쿼리의 이름이 나옴. 그중 `UPDATE`의 `FROM` 안에 있는 쿼리와 닫히지 않은 괄호의 테이블 자리에서는 거기서 쓸 수 없는 `t`의 이름이 빠지고, 블록 안에서 `WITH`를 쓴 `SET` 값 2곳은 블록 밖과 같아져 테이블 이름 둘이 빠짐. 앞의 자리 1,773곳은 19곳 말고는 같음(17곳은 같은 까닭, 2곳은 `WITH … UPDATE t JOIN \|`에 `WITH`의 이름이 더 나옴) | 없음(문법을 고치지 않음) | 읽기 전용·`DROP` 판단, 문장 나누기, 별칭 목록, 이름, Outline이 모두 같음. 쿼리를 품은 글 683개(SQLite·SQL Server·PostgreSQL·Oracle 방언)와 다른 글 3,250개 |
| 열 목록 없는 `INSERT`와 그 뒤의 `WITH`, 비어 있는 `ORDER BY` | 새로 고른 자리 154곳과 거기에 글자를 친 616곳(로컬 SQLite 파일). 빈 자리 130곳과 글자를 친 317곳에 그 쿼리의 이름이 나오거나 올 수 없는 낱말이 빠짐. 앞의 자리 5,844곳은 같은 모양의 글 말고는 같음(`VALUES (\|)`에 `WITH`가 하나 더 나옴) | DB마다 30~66개, 모두 이 두 모양의 글이고 오류는 늘지 않음. 나머지 약 3,000개는 같음 | 읽기 전용·`DROP` 판단, 문장 나누기, DDL 작업은 글 1,429개와 저장소·시험의 글 2,902개에서 같음. 읽는 이름과 별칭 목록이 늘고 Outline에 `INSERT`의 쿼리가 나옴. 2,000줄 본문을 읽는 시간은 같음 |
| `ON CONFLICT`, `ON DUPLICATE KEY UPDATE`, `DROP COLUMN`, 괄호로 묶은 `SET`의 값 | 새로 고른 자리 209곳과 거기에 글자를 친 836곳(로컬 SQLite 파일). 빈 자리 166곳과 글자를 친 574곳의 목록이 바뀜. 이미 있는 행의 열이 나오고, 그 자리에 올 수 없는 테이블, `SELECT`의 이름, 낱말이 빠짐. 앞의 자리 약 6,600곳은 같은 모양의 글 9곳 말고는 같음 | DB마다 6개, 모두 이 모양의 글이고 오류는 늘지 않음. 나머지 약 3,000개는 같음 | 읽기 전용·`DROP` 판단과 문장 나누기는 글 1,444개와 저장소·시험의 글 2,902개에서 같음. `ALTER TABLE … DROP COLUMN`을 DDL 작업으로 알아봄. Outline에 충돌 절이 나옴. 2,000줄 본문을 읽는 시간은 같음 |
| 블록 안의 `JOIN` | 블록 안에 `JOIN`을 쓴 자리 161곳 중 문장만 쓴 것과 이름이 다른 곳이 70곳에서 16곳으로 줄어듦 | DB마다 1개. 괄호 뒤에 조인이 이어진 글이고 오류는 그대로 | 읽는 이름, 별칭 목록, Outline에 조인한 테이블이 더 나옴. 문장 나누기, 읽기 전용·`DROP` 판단, DDL 작업은 글 730개와 저장소·시험의 글 2,902개에서 같음 |
| `CROSS APPLY`와 `OUTER APPLY` | 새로 고른 자리 90곳(DB마다). 테이블이 나오거나 비어 있던 자리에 열이 나옴. `APPLY`가 없는 자리는 `CROSS JOIN` 두 번 뒤의 `LATERAL` 하나 말고는 같음. Ctrl+클릭 13곳 모두 찾음(전에는 3곳) | 글 약 5,000개 중 `APPLY`가 있는 9개, 오류가 줄어듦 | DDL 작업 없음 |
| 서브쿼리 안의 `APPLY` | 새로 고른 자리 99곳(DB마다). 비어 있거나 왼쪽 테이블의 열만 나오던 43곳에 바깥 쿼리의 열이 더 나오고 빠진 이름은 없음. 앞의 자리 약 9,000곳(로컬 SQLite 파일)과 SQL Server 약 3,600곳은 같음 | 없음(문법을 바꾸지 않음) | Ctrl+클릭은 못 찾던 바깥 열을 찾고, 이름이 겹치면 전처럼 안쪽 열. Outline은 같음 |
| 서브쿼리의 이름 | 새로 고른 자리 74곳(DB마다). `*`을 읽은 뒤의 목록 10곳에서 바깥이나 왼쪽 테이블의 열이 빠지고, 서브쿼리 안 5곳은 순서만 다름. 앞의 자리 약 9,000곳(로컬 SQLite 파일)과 SQL Server 약 3,600곳에서 틀린 이름만 빠지고, 열의 순서는 서브쿼리 안에서만 달라짐 | 없음(문법을 바꾸지 않음) | 이름이 겹친 24개 문장에서 안쪽 이름의 정의와 Outline이 안쪽 테이블을 가리킴. 읽기 전용·`DROP` 판단, 결과 편집 가능 여부, 실행 취소는 의미 모델을 읽지 않음 |
| 서브쿼리 안 조인의 `ON` | 새로 고른 자리 45곳(DB마다). 22곳에 바깥 쿼리의 열이 더 나오고, 빠진 이름은 없음. 맨 바깥 조인, `USING`, 파생 테이블, 맨 위 `WITH`는 그대로. 앞의 자리 약 9,000곳(로컬 SQLite 파일)에서는 서브쿼리의 `ON` 4곳에 바깥 열이 더 나오고, SQL Server 약 3,600곳은 같음 | 없음(문법을 바꾸지 않음) | 기호, Outline, 읽기 전용·`DROP` 판단, 나누기가 글 3,377개에서 같음 |
| `ORDER BY`·`GROUP BY`의 서브쿼리와 서브쿼리 안의 `WITH` | 새로 고른 자리 106곳(DB마다) 중 62~63곳이 바뀜. 안쪽 쿼리의 이름이 나오고, 그 자리에 맞지 않던 바깥 쿼리의 열과 낱말만 빠짐. 앞의 자리 약 12,500곳에서는 `ORDER BY id, \|` 두 곳의 틀린 낱말이 빠지고 서브쿼리 안 `WITH` 한 곳에 열이 나옴 | 글 약 5,000개 중 `ORDER BY id,`로 끝난 2개만 달라짐(두 방언). 긴 스크립트의 할당량은 같음 | 읽기 전용·`DROP` 판단, 나누기, DDL 작업은 모두 같음. 새 모양 71개에서도 같음 |
| `RETURNING`, 괄호로 묶은 `INSERT`의 쿼리 | 비어 있거나 틀린 목록이던 자리에 열이 나옴. 이전에 잰 자리 약 8,700곳은 `INSERT … RETURNING \|` 하나 말고는 같음 | 위의 것 말고는 없음 | `UPDATE … RETURNING`의 Outline이 바꾸는 열만 보임. 나머지 답은 위와 같은 글에서 같음. 2,000줄 본문을 읽는 시간은 같음 |
| 트리거의 `NEW`와 `OLD` | 트리거의 빈 자리 32곳과 글자를 친 45곳(로컬 SQLite 파일), PostgreSQL 3곳, Oracle 13곳. `NEW.`과 `OLD.` 뒤의 자리에 트리거를 건 테이블의 열이 나옴. Oracle은 위의 남은 것 말고 모두 나옴. 트리거가 아닌 자리는 같음 | 트리거의 머리에 `WHEN`이 있는 글, `FROM` 없는 `SELECT`에 `WHERE`가 있는 글. 오류는 늘지 않음 | 읽기 전용·`DROP` 판단, 문장 나누기, DDL 작업은 글 731개(SQLite·SQL Server·PostgreSQL·Oracle 방언)와 저장소·시험의 글 2,903개에서 같음. 읽는 이름과 Outline은 트리거의 조건과 두 행에서 늘어남 |
| 끝나지 않은 조건 | 새로 고른 자리 102곳(DB마다). `AND`, `OR`, `NOT` 뒤에 열은 그대로 나오고 값의 낱말이 더 나오며 `GROUP`, `ORDER`는 빠짐. 앞의 자리 약 9,000곳(로컬 SQLite 파일)과 SQL Server 약 3,000곳은 그런 자리 말고는 같음 | 글 약 5,000개 중 조건이 끝나지 않은 15개, 오류는 그대로 | Ctrl+클릭은 같음 |
| 비어 있는 값과 열 목록 | 함수의 인자, `VALUES`, 제약 조건, `CREATE INDEX`의 빈 자리 72곳과 글자를 친 117곳(로컬 SQLite 파일), PostgreSQL 6곳. 비어 있거나 테이블이 나오던 자리에 열이나 값의 낱말이 나옴. 앞의 자리 약 8,700곳은 같은 모양의 글(`VALUES`의 빈 값, 함수의 빈 인자, `CREATE INDEX`의 괄호) 말고는 같음 | DB마다 4개. `CREATE INDEX`가 있는 글과 여러 문장을 이어 쓴 글 하나이고 오류는 늘지 않음 | 읽기 전용·`DROP` 판단, 문장 나누기, DDL 작업은 위와 같은 글에서 같음. 읽는 이름에 `CREATE INDEX`의 열이 더 있음. 2,000줄 본문과 행 300개의 `INSERT`를 읽는 시간은 같음 |
| `INSERT`의 별칭 | 별칭을 쓴 자리 9곳과 글자를 친 27곳(로컬 SQLite 파일), PostgreSQL 2곳. 테이블이 나오던 자리에 열과 쿼리의 이름이 나옴. 별칭이 없는 자리는 같음 | 없음 | 읽기 전용·`DROP` 판단, 문장 나누기, DDL 작업은 위와 같은 글에서 같음 |
| SQL 문장 밖의 행 이름 | 비어 있거나 테이블이 나오던 트리거 본문의 식 22곳(로컬 SQLite 파일과 Oracle 각각)에 트리거를 건 테이블의 열만 나옴. `\|\|` 뒤와 글자를 친 자리를 더한 SQLite 64곳, Oracle 60곳도 고친 뒤 열만 나옴. 다른 완성 자리 약 9,000곳은 같음 | 없음(문법을 바꾸지 않음) | 읽기 전용과 `DROP` 판정, 문장 나누기, DDL 작업이 글 731개에서 DB 네 종류 모두 같음 |
| 선언한 레코드와 반복문의 행 | 비어 있던 Oracle 63곳, PostgreSQL 6곳에 그 레코드나 쿼리의 열만 나옴. 글자를 친 2곳은 열이 더 나옴. 레코드와 이름이 같은 테이블·별칭의 목록, 반복문 뒤, 숫자 반복문은 전과 같음. 다른 완성 자리 약 9,000곳은 같음 | 없음(문법을 바꾸지 않음) | 읽기 전용과 `DROP` 판정, 문장 나누기, DDL 작업이 글 731개에서 DB 네 종류 모두 같음. Ctrl+클릭은 SQL 문장 안의 `r.열`에서 그 열이나 쿼리의 별칭으로 감. 쿼리 반복문 200개, 2,000줄 블록의 완성은 약 2.3초에서 2.6~3.1초(다른 빌드가 돌 때 잰 어림값) |
| `IN`과 `CAST`의 빈 값, 여는 괄호 뒤의 빈칸, `DELETE`의 조건 안 | 새로 고른 자리 101곳(로컬 SQLite 파일). 비어 있거나 그 자리에 올 수 없는 낱말이 나오던 곳에 열과 값의 낱말이 나옴. 앞의 자리 약 9,000곳은 같은 모양의 글 말고는 같음. 그중 `WITH w AS (\|`에는 `SELECT`와 테이블이 나오고, `WITH w (\|`에서는 거기에 올 수 없는 `AS`가 빠짐 | 글 약 5,000개 중 `CAST( AS int)`가 있는 1개, 오류는 그대로 | 읽기 전용과 `DROP` 판정, 문장 나누기, 별칭 목록, Outline, DDL 작업은 글 730개와 저장소·시험의 글에서 같음. 읽는 이름에 `CAST( AS int)`의 형식이 더 있음. 값 1,000개의 `IN`, 25겹의 `IN (SELECT …)`, 2,000줄 본문을 읽을 때 쓰는 메모리의 양이 바이트까지 같음 |
| `CREATE INDEX … WHERE` | 조건을 쓰는 자리 32곳(로컬 SQLite 파일). 비어 있던 19곳에 테이블의 열과 식의 낱말이 나옴, 나머지는 같음. 다른 자리 약 9,000곳은 같음 | 글 약 5,000개 중 `CREATE INDEX … WHERE`가 있는 2개. 오류가 있던 `ALTER TABLE` 글 하나는 오류 뒤에 남기는 글이 세 낱말 길어짐 | `CREATE INDEX` 글 42개의 읽기 전용과 `DROP` 판정, 문장 나누기, DDL 작업, Outline이 SQLite·SQL Server·PostgreSQL·Oracle 방언에서 같음. 읽는 이름에 조건의 열이 더 있음. 긴 본문과 인덱스 300개를 읽을 때 쓰는 메모리의 양이 같음 |

회귀 테스트는 실행하지 않았다.

## 변경 이력

- 2026-11-07 최초 작성: `EXEC dbo.` 예외(#56), `CALL`/`EXEC` 뒤 프로시저 제안(#57), 값 자리 함수 제안 설정(#33) 확인.
- 2026-11-22 "남긴 것"에 ShardSphere 스트림 객체(앱 변경 #158 3항: 원인과 길만 적고 만들지 않음).
- 2026-11-22 ShardSphere 스트림 객체가 FROM 뒤·별칭 점 뒤에 나옴(앱 변경 #163, 스키마의 개체 목록, 완성 엔진은 바꾸지 않음).
- 2026-12-15 값 자리 스키마 이름 뒤 루틴(FROM 없는 SELECT 포함), 방언 스크립트 변수, `@` 제어 명령 제안. PL/SQL 블록 안 호출은 길만 적음
  (앱 변경 359, SWT 대응 S34a·S34b·S34c).
- 2026-12-15 검토: `@` 명령 이름은 명령이 시작될 수 있는 자리에서만(SWT는 문자열·문장 중간에서도 냈음), 보이는 스크립트 변수는
  커서 문장 밖의 글이 같으면 다시 읽지 않음. 응답 시간을 잼(앱 변경 359)
- 2026-12-15 검토 2: 기억한 스크립트 변수를 정적 필드 대신 쿼리 창이 갖고 탭을 닫거나 연결을 바꾸면 버림. 글은 복사하지 않고 제자리 비교
  (앱 변경 359)
- 2026-12-15 PL/SQL 블록 안 문장 맨 앞의 이름만 쓴 호출에 프로시저·패키지 제안(방언 기능 `isRoutineCallByNameInBlocks`, Oracle 켬, 문법은 그대로).
  "남긴 것"의 블록 항목은 파싱이 블록을 잡지 못하는 경우로 줄임(앱 변경 387, SWT 대응 S34b)
- 2026-12-15 PL/SQL 선언부의 `:=` 초기값, `%TYPE`·`%ROWTYPE`, 예외, `TYPE`, `CURSOR c IS` 선언을 문법이 읽음. 그런 블록에서 호출 제안·FROM 뒤·
  별칭 점 뒤 완성이 됨. `END` 없는 블록과 한 줄의 두 문장은 원인이 스크립트 파서라 남김(앱 변경 398, `chromite/plsql-declaration-grammar`)
- 2026-12-15 검토: 문법을 읽는 다른 곳(스크립트 나누기의 문장 시작 단말, 스크립트 실행의 문장 나누기, DDL 뒤 탐색기 갱신)이 기준 빌드와
  같음을 확인한 표(앱 변경 398)
- 2026-12-16 PL/SQL 블록 안 완성이 선언부의 `CONSTANT`·`NOT NULL`·`SUBTYPE`·`PRAGMA`, `END` 없는 블록, 한 줄의 두 문장, 블록 안 빈 줄,
  패키지·타입 본문에서도 됨. 완성만 블록 범위를 다시 정하고 문법이 읽지 못하는 블록은 선언을 지운 글로 다시 분석(`SqlProceduralBlockText`,
  스크립트 파서·문법은 그대로). "남긴 것"을 줄임(작업 429, `chromite/port-plsql-block-completion-rest`)
- 2026-12-27 트리거·프로시저·함수 본문에서 커서의 안쪽 문장을 분석하고 밖에서 선언한 이름을 더함, 이름 이동은 전체에서 찾지 못하면 안쪽 문장에서 찾음(작업 878,
  `chromite/task-878-completion-in-body`, 위 "본문 안의 문장"). 영향받을 수 있는 기능: 본문 안의 자동 완성과 이름 이동(Ctrl+클릭, 마우스 올림)
- 2026-12-27 본문 안의 문장에 보이는 스크립트 변수를 문장 전체의 자리에서 찾음: 긴 본문에서 MariaDB·SQL Server의 시간이 두 배였다(작업 888,
  `chromite/task-888-completion-long-body`, 위 "긴 본문의 응답 시간")
- 2026-12-27 취소된 분석이 문법을 읽는 도중에도 멈춤: 2,000줄 본문에서 네 글자를 치면 분석 넷이 함께 돌았다(작업 888). 영향받을 수 있는 기능: 같은
  문법을 쓰는 Outline, 이름 이동, 스크립트 변수
- 2026-12-28 SQL Server·Sybase 모듈의 본문에서 빈 줄도 안쪽 문장의 경계이고, 본문 앞쪽의 `DECLARE` 변수를 `BEGIN` 없이도 제안(작업 963, `chromite/task-963c-module-batch`, 위 "본문 안의 문장"). 영향받을 수 있는 기능: 그 본문 안의 자동 완성과
  이름 이동
- 2026-12-28 긴 본문을 고친 뒤의 완성과 Outline이 빨라짐: 문법 분석기가 예측의 둘째 단계도 기억한다(작업 889, `chromite/task-889-long-bodies`, 위 "긴 본문의
  응답 시간"). 영향받을 수 있는 기능: 같은 문법을 쓰는 Outline, 이름 이동, 스크립트 변수
- 2026-12-29 T-SQL 모듈의 완성이 본문 전체를 읽지 않음: 머리의 매개변수, 앞쪽의 `DECLARE`, 커서의 문장만 읽는다. 2,000줄에 몇 초 들던 것이 1초 아래이고, 매개변수를 제안하며, `BEGIN` 없는 본문의 첫 문장에도 열과 테이블이
  나온다(작업 984, `chromite/task-984-module-names`, 위 "본문 안의 문장"). 영향받을 수 있는 기능: SQL Server·Sybase 모듈 안의 자동 완성과 이름 이동
- 2026-12-29 T-SQL의 `IF`·`WHILE` 조건에서 완성이 예외로 끝나던 것, `@`만 쓴 자리의 변수, 변수와 테이블 변수를 함께 선언한 `DECLARE`, MariaDB의 `IF … THEN`·`WHILE … DO` 뒤의 문장을 고침. 문법은 그대로다(작업 1170,
  `chromite/task-1170-completion-inspection`, 위 "본문 안의 문장"). 영향받을 수 있는 기능: `@변수`를 쓰는 DB의 자동 완성, 제어문 안의 자동 완성과 이름 이동
- 2026-12-29 T-SQL 테이블 변수의 이름과 열을 제안하고, `DECLARE @a AS int, @b int`에서 `@b`가 빠지던 것을 고침. 26.5.1까지의 일이다(작업 1239, `chromite/task-1239-table-variables`, 위 "본문 안의 문장").
  영향받을 수 있는 기능: SQL Server·Sybase의 자동 완성. 회귀 테스트는 실행하지 않았다
- 2026-12-29 괄호 안의 조건에서 열이 나오고 이름을 찾음(작업 1250, `chromite/task-1250-completion-gaps`, 위 "괄호 안의 조건"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline
- 2026-12-29 `UPDATE`의 `SET` 대상에 테이블이나 별칭을 붙여도 열이 나오고 이름을 찾음(작업 1250, 위 "UPDATE의 SET 대상"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline
- 2026-12-29 `DELETE`의 조인, `USING`, 두 번째 `FROM`에서 열이 나옴(작업 1278, `chromite/task-1250-completion-gaps`, 위 "DELETE의 다른 테이블"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline
- 2026-12-29 블록 안에서 `;` 없이 이어진 문장을 따로 읽음(작업 1250, 위 "세미콜론 없이 이어진 문장"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline, `CREATE TABLE` 뒤 탐색기 갱신
- 2026-12-29 닫히지 않은 괄호 안에서 열이 나옴(작업 1250, 위 "닫히지 않은 괄호"). 영향받을 수 있는 기능: 자동 완성. 회귀 테스트는 실행하지 않았다
- 2026-12-30 `MERGE` 문장에서 테이블과 열이 나오고 이름을 찾음(작업 1277, `chromite/task-1277-merge-completion`, 위 "MERGE 문장"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline. 회귀 테스트는 실행하지 않았다
- 2026-12-30 열 이름만 오는 자리에서 첫 글자를 친 뒤에도 열이 나옴(작업 1339, `chromite/task-1339-first-letter`, 위 "열 이름의 첫 글자를 친 뒤"). 영향받을 수 있는 기능: 자동 완성. 회귀 테스트는 실행하지 않았다
- 2026-12-30 `INSERT`, `UPDATE`, `DELETE`, `MERGE` 앞의 `WITH`에 있는 이름을 읽음(작업 1340, `chromite/task-1340-with-dml`, 위 "INSERT, UPDATE, DELETE, MERGE 앞의 WITH"). 영향받을 수 있는 기능: 자동 완성, 이름 이동, 마우스 올림, Outline. 회귀 테스트는 실행하지 않았다
- 2026-12-30 `INSERT`, `UPDATE`, `DELETE` 안에 있는 쿼리의 빈 자리에 그 쿼리의 열과 테이블이 나옴(작업 1347, `chromite/task-1347-inner-queries`, 위 "INSERT, UPDATE, DELETE 안의 쿼리"). 영향받을 수 있는 기능: 자동 완성. 전체 테스트(`mvn verify`) 2,565개 실행, 실패 0, 건너뜀 25
- 2026-12-30 열 목록 없는 `INSERT`의 쿼리와 `INSERT` 뒤의 `WITH`를 읽고, 비어 있는 `ORDER BY`에 열이 나옴(작업 1348, `chromite/task-1348-completion-rest`, 위 "열 목록 없는 INSERT와 그 뒤의 WITH", "비어 있는 ORDER BY"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, 별칭 목록, Outline. 회귀 테스트는 실행하지 않았다
- 2026-12-30 `INSERT`의 `ON CONFLICT`와 `ON DUPLICATE KEY UPDATE`, `ALTER TABLE … DROP COLUMN`, 괄호로 묶은 `SET`의 빈 값에 열이 나오고 이름을 찾음(작업 1348, `chromite/task-1348-completion-rest`, 위 "이미 있는 행을 만난 INSERT", "DROP COLUMN과 괄호로 묶은 SET의 값"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline과 `ALTER TABLE … DROP COLUMN`을 실행한 뒤의 메타데이터 새로고침. 전체 테스트(`mvn verify`) 2,565개 실행, 실패 0, 건너뜀 25
- 2026-12-30 블록 안의 `JOIN`에서 조인한 테이블을 읽음(작업 1364, `chromite/task-1364-block-join`, 위 "블록 안의 JOIN"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, 별칭 목록, Outline. 회귀 테스트는 실행하지 않았다
- 2026-12-30 `INSERT`, `UPDATE`, `DELETE`의 `RETURNING`과 괄호로 묶은 `INSERT`의 쿼리를 읽음(작업 1364, `chromite/task-1364-block-join`, 위 "RETURNING과 괄호로 묶은 INSERT의 쿼리"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, 별칭 목록, Outline. 회귀 테스트는 실행하지 않았다
- 2026-12-30 트리거의 `NEW.`, `OLD.`, `:new.`, `:old.` 뒤에 열이 나오고 `WHEN`의 조건을 읽음(작업 1363, `chromite/task-1363-trigger-rows`, 위 "트리거의 NEW와 OLD"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline. 회귀 테스트는 실행하지 않았다
- 2026-12-30 비어 있는 함수 인자와 `VALUES (|)`, `REFERENCES u (|)`, `PRIMARY KEY (|)`, `CREATE INDEX i ON t (|)`를 읽음(작업 1363, `chromite/task-1363-trigger-rows`, 위 "비어 있는 값과 열 목록"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline. 회귀 테스트는 실행하지 않았다
- 2026-12-30 `INSERT`의 테이블과 넣을 행의 별칭을 읽음(작업 1363, `chromite/task-1363-trigger-rows`, 위 "INSERT의 별칭"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, Outline. 회귀 테스트는 실행하지 않았다
- 2027-01-02 트리거 본문의 조건, 대입, 호출에서 `NEW.`, `OLD.`, `:new.`, `:old.` 뒤에 열이 나옴(작업 1381, `chromite/task-1381-plsql-expressions`, 위 "SQL 문장 밖의 행 이름"). 영향받을 수 있는 기능: 자동 완성. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `r t%ROWTYPE`, `r c%ROWTYPE`, 커서와 쿼리 `FOR`의 `r.` 뒤에 열이 나옴(작업 1387, `chromite/task-1387-records`, 위 "선언한 레코드와 반복문의 행"). 영향받을 수 있는 기능: 자동 완성, PL/SQL과 PL/pgSQL 안 이름의 색과 Ctrl+클릭. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `IN (|)`, `IN (1, |)`, `CAST(| AS int)`와 `DELETE` 조건의 괄호 안에 열이 나오고, 여는 괄호 뒤에 빈칸이 이어지는 자리를 괄호 안으로 봄(작업 1388, `chromite/task-1388-in-cast`, 위 "비어 있는 값과 열 목록"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `CREATE INDEX … WHERE`의 조건을 읽음(작업 1388, `chromite/task-1388-index-condition`, 위 "비어 있는 값과 열 목록"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동. 회귀 테스트는 실행하지 않았다
- 2027-01-02 T-SQL 본문에서 `;` 없이 이어 쓴 문장을 나눠 커서의 문장만 읽음(작업 1401, `chromite/task-1401-inner-statement`, 위 "본문 안의 문장"). 영향받을 수 있는 기능: SQL Server와 Sybase의 프로시저·트리거·함수 본문의 자동 완성과 이름 이동. 회귀 테스트는 실행하지 않았다
- 2027-01-02 종류가 있는 색인, `CONCURRENTLY`, 이름 없는 색인을 읽음(작업 1415, `chromite/task-1415-index-kinds`, 위 "비어 있는 값과 열 목록"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, DDL 뒤 탐색기 갱신. 회귀 테스트는 실행하지 않았다
- 2027-01-02 T-SQL 트리거의 머리에 있는 여러 이벤트와 옵션을 읽음(작업 1417, `chromite/task-1417-trigger-heads`, 위 "T-SQL 트리거의 머리"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, DDL 뒤 탐색기 갱신(SQL Server, Sybase). 회귀 테스트는 실행하지 않았다
- 2027-01-02 모듈 밖의 T-SQL 스크립트에서도 `;` 없이 이어 쓴 문장을 나눠 커서의 문장만 읽음(작업 1421, `chromite/task-1421-plain-script`, 위 "본문 안의 문장"). 영향받을 수 있는 기능: SQL Server·Sybase의 자동 완성, 이름 이동. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `USING`을 테이블 앞에 쓴 `CREATE INDEX`를 읽음(작업 1423, `chromite/task-1423-index-using`, 위 "비어 있는 값과 열 목록"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동, DDL 뒤 탐색기 갱신. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `CROSS APPLY`와 `OUTER APPLY`를 읽음(작업 1426, `chromite/task-1426-apply`, 위 "CROSS APPLY와 OUTER APPLY"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `AND`, `OR`, `NOT`으로 끝난 조건과 `THEN` 없는 `WHEN`을 읽음(작업 1427, `chromite/task-1427-unfinished-conditions`, 위 "끝나지 않은 조건"). 영향받을 수 있는 기능: 위 "이 문법을 읽는 곳"의 자동 완성, 이름 이동. 회귀 테스트는 실행하지 않았다
- 2027-01-02 서브쿼리에서 안쪽 이름이 바깥 이름을 이기고, `*`이 자기 `FROM`의 열만 나타냄(작업 1437, `chromite/task-1437-inner-names`, 위 "서브쿼리의 이름"). 영향받을 수 있는 기능: 자동 완성, 이름 이동, 마우스 올림, Outline, LSP. 회귀 테스트는 실행하지 않았다
- 2027-01-02 서브쿼리 안의 `APPLY`와 `LATERAL`, 겹친 `APPLY`의 오른쪽에서 바깥 쿼리의 열이 나옴(작업 1431, `chromite/task-1431-apply-outer`, 위 "CROSS APPLY와 OUTER APPLY"). 영향받을 수 있는 기능: 자동 완성, 이름 이동, 마우스 올림, Outline, LSP. 회귀 테스트는 실행하지 않았다
- 2027-01-02 서브쿼리 안 조인의 `ON`에서 바깥 쿼리의 열이 나옴(작업 1445, `chromite/task-1445-join-condition`, 위 "서브쿼리의 이름"). 영향받을 수 있는 기능: 자동 완성, 이름 이동, 마우스 올림, Outline, LSP. 회귀 테스트는 실행하지 않았다
- 2027-01-02 `ORDER BY`와 `GROUP BY`의 서브쿼리, 서브쿼리 안의 `WITH`를 읽음(작업 1446, `chromite/task-1446-subquery-with`, 위 "서브쿼리의 이름"). 영향받을 수 있는 기능: 자동 완성, 이름 이동, 마우스 올림, Outline, LSP. 회귀 테스트는 실행하지 않았다
