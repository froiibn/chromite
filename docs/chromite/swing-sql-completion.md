# SQL 자동완성 — 루틴 제안, 스크립트 변수와 제어 명령

SQL 편집기 자동완성(model.sql의 새 완성 엔진 `SQLQueryCompletionContext`, Swing은 `SqlCompletionAnalysis`가 연결)에서
`CALL`·`EXEC` 뒤에 저장 프로시저가 나오지 않던 것(#57)과 SQL Server `EXEC dbo.` 뒤의 `NullPointerException`(#56)을 고친 기록이다.
값 자리의 스키마 이름 뒤 루틴, 방언의 스크립트 변수, `@` 제어 명령 제안(앱 변경 359)은 아래 "값 자리의 스키마 이름 뒤 루틴"과
"스크립트 변수와 제어 명령"에 있다.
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
  `SqlCompletionAnalysis`가 빈 변수 집합으로 분석했다. 고친 것: 완성 요청마다 같은 추적기를 스크립트 글로 만든다
  (`getVisibleScriptVariables`). 일괄·스크립트 범위는 이 문장 앞의 문장들, 세션 범위는 스크립트의 다른 모든 문장을 읽는다.
  설정 "스크립트 변수 추적"(`SQLModelPreferences.TRACK_SCRIPT_VARIABLES`)과 방언의 `getScriptVariableScope()`를 SWT와 같이 따른다.
  SQLite·PostgreSQL·Oracle 방언은 추적하는 변수가 없다. SQL Server에서 `GO` 뒤 일괄에는 앞 일괄의 변수가 나오지 않는다(SWT와 같음).
  보내는 질의는 없다(스크립트 글을 파서로 읽음). 세션 범위는 변수 문장의 식을 의미 분석하므로 그 식이 테이블을 가리키면 위와 같은
  메타데이터 캐시를 읽을 수 있다. 마우스 올림·Ctrl+클릭의 모델은 지금처럼 변수 없이 만든다.
- **`@` 제어 명령.** 단어 바로 앞이 제어 명령 접두어(`@`)이면 SWT `SQLCompletionProcessor`처럼 등록된 명령 이름(`SQLCommandsRegistry`,
  예: `set`, `include`, `echo`, `export`, `unset`)만 제안한다(`getCommandProposals`). 입력한 글자로 시작하는 이름(대소문자 구분)이고
  넣는 글자는 이름뿐이다. 하나뿐이면 바로 들어간다. 보내는 질의는 없다.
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
- 보낸 질의: 새 연결에서 처음 부른 경우 Query Manager에 기록된 29개가 모두 각 연결의 `Metadata` 문맥, 목적 META의 카탈로그 SELECT였다
  (루틴 목록·매개변수·스키마 객체). 변수·명령 제안은 아무것도 보내지 않았다. 끝난 뒤 모든 문맥에 열린 트랜잭션이 없었다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번).

## 남긴 것

- Oracle PL/SQL 블록(`BEGIN … END;`) 안의 프로시저 호출(`CHR_CP.usp_chr_orders(1, 'x');`)은 제안하지 않는다(2026-12-15 Oracle 1521에서
  다시 확인: `BEGIN CHR_359_P` → 없음, `BEGIN CALL CHR_359_P` → 프로시저 둘과 패키지). 문법에서 블록 안의 일반 문장은
  `proceduralStatementTokens`라서(`SQLStandardParser.g4:710-713`, `:729-731`) 의미 모델이 `SQLQueryUnknownStatement`가 되고 이름의 원천이
  없다. 블록 안 맨 앞의 이름이 루틴 호출인지 정하는 방언 설정도 없다(`ProceduralSyntaxFamily`는 Oracle·PostgreSQL 모두 `GENERIC`).
  고치려면 문법(`model.lsm`) 또는 방언(`model` `SQLDialect`·`SQLDialectFeatures`, `ext.oracle`, Altibase 계열)을 바꿔야 해서 앱 변경 359의
  허용 범위 밖이다. 길: (A) 문법에 방언 설정으로 켜는 "이름만 쓴 호출문"을 두고 `SQLQueryCallModel`처럼 `CALL` 원천을 붙임,
  (B) 문법은 두고 `SQLDialect`의 기본 메서드(기본 끔, Oracle·Altibase 켬)로 블록 안 문장 맨 앞에서 `prepareCallTargetCompletions`를 부름.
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

## 변경 이력

- 2026-11-07 최초 작성: `EXEC dbo.` 예외(#56), `CALL`/`EXEC` 뒤 프로시저 제안(#57), 값 자리 함수 제안 설정(#33) 확인.
- 2026-11-22 "남긴 것"에 ShardSphere 스트림 객체(앱 변경 #158 3항: 원인과 길만 적고 만들지 않음).
- 2026-11-22 ShardSphere 스트림 객체가 FROM 뒤·별칭 점 뒤에 나옴(앱 변경 #163, 스키마의 개체 목록, 완성 엔진은 바꾸지 않음).
- 2026-12-15 값 자리 스키마 이름 뒤 루틴(FROM 없는 SELECT 포함), 방언 스크립트 변수, `@` 제어 명령 제안. PL/SQL 블록 안 호출은 길만 적음
  (앱 변경 359, SWT 대응 S34a·S34b·S34c).
