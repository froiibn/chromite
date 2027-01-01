# 쿼리 편집기 편의 기능 (B6)

SWT 대응 점검 영역 B의 쿼리 편집기 편의 행(S3, S28, S31, S33, S34, S35, S37, S44)을 Swing 쿼리 창에 옮긴 기록이다.
행의 원래 상태는 [swt-parity/B-editors.md](swt-parity/B-editors.md), 편집기 전체 구조는 [swing-frontend.md](swing-frontend.md)와
[swing-sql-editor-plus.md](swing-sql-editor-plus.md), 자동완성은 [swing-sql-completion.md](swing-sql-completion.md)에 있다.

## 목적

- 긴 스크립트를 읽고 다니기 쉽게 한다: 코드 접기, 문장과 문장 안 구조의 나무(Outline), 같은 이름 강조.
- 이름이 무엇인지 편집기에서 바로 본다: 마우스 올림 설명, Ctrl+클릭으로 개체로 이동, 자동완성 제안 옆 설명 창.
- SWT 편집기의 글자 도구를 되살린다: 블록 주석 토글, 공백 다듬기, 구분 목록 바꾸기, 소스 코드로 복사, 웹에서 찾기, 자동 줄 바꿈.
- 결과를 다루기 쉽게 한다: 결과 고정(다음 실행이 지우지 않음), 결과를 편집기 옆에 놓기, 결과 최대화.

## 구조

모두 `com.seizia.chromite.ui.swing` 번들이다.

| 클래스 | 역할 |
|---|---|
| `SqlFoldParser` (새) | RSyntaxTextArea `FoldParser` 구현. 문장, `BEGIN…END`·`CASE…END` 블록, 여러 줄 괄호, 여러 줄 블록 주석을 접는다. Outline과 "소스 코드로 복사"가 쓰는 문장 목록(`findStatements`) |
| `SqlOutlinePanel` (새) | Outline 도구 창. 활성 쿼리 창(또는 DDL 탭)의 문장과 문장 안 구조의 나무, 고르면 편집기에서 그 부분을 선택 |
| `SqlOutlineBuilder` (새) | 문장 하나의 안 구조(SWT `SQLOutlineNodeFullBuilder`를 옮긴 의미 모델 방문자). 작업 스레드에서 글자와 범위만 담은 노드를 만든다 |
| `SqlObjectNavigation` (새) | 이름 위 마우스 올림 설명(`ToolTipSupplier`), Ctrl+클릭(`LinkGenerator`), 개체 설명 HTML(`describe`, 자동완성 설명 창도 씀) |
| `SqlTextTools` (새) | 블록 주석 토글, 공백 다듬기, 구분 목록 바꾸기(설정 대화상자), 소스 코드로 복사(형식별 옵션과 옵션 대화상자), 웹에서 찾기 |
| `FoldingTextArea` (새) | 접혀 숨은 줄을 기억하는 편집 영역. `SqlTextArea`와 값 패널의 바탕 |
| `SqlEditorSettings` (새) | 코드 편집 설정(따옴표·괄호 닫기, 탭 너비, 탭 대신 공백, 접기)을 읽고 저장, 모든 창의 편집 영역에 적용 |
| `SqlSymbolInserter` (새) | 따옴표·괄호를 칠 때 설정에 따라 짝을 넣음(괄호는 SWT `SQLSymbolInserter` 규칙) |
| `SqlOccurrenceMarker` (새) | 같은 이름 강조를 대소문자 없이(`SqlTokenClassifier`의 토큰 생성기가 돌려줌) |
| `SqlEditorPanel` | 편집 영역에 접기·같은 단어 표시를 켜고, 새 명령(`SqlTextArea.Command`)과 키, 이름 탐색 설치, `pinResults`, `Host.revealNode`, `Host.openObjectDetails`, `Host.showQueryWindow`(결과를 되돌릴 때 쿼리 창을 앞으로), 창을 닫을 때 결과 창도 닫기 |
| `SqlEditCommands` | Edit &gt; Advanced에 새 항목(블록 주석, 공백 다듬기, 구분 목록, 소스 코드로 복사, 웹에서 찾기, 자동 줄 바꿈, 접기) |
| `SqlCompletionPopup` | 제안 설명 창(목록 옆 두 번째 창) |
| `SqlCompletionAnalysis` | 문장의 의미 모델 만들기를 `recognizeStatement`로 떼어 자동완성과 이름 탐색이 같이 씀. `Proposal.getObject()` |
| `QueryResultsView` | 결과 고정: 고정 탭(2026-11-08부터 고른 결과 탭 하나), 닫기 확인, 지울 결과만의 변경 수(`getCurrentChangeCount`). 결과 탭 이름 바꾸기. 결과 탭 메뉴(Rename… │ Move to New Window), 결과 탭을 따로 창으로 옮기기·되돌리기·끌기, 따로 창의 결과 닫기 |
| `ResultWindowFrame` (새) | 결과 탭 하나를 담는 따로 창. 탭 메뉴(Rename… │ Close │ Move to Main Window), 탭 끌기, 창 크기와 자리 |
| `ChromiteTabbedPaneUI` | 탭의 닫기 단추 위인지(`isCloseButtonAt`): 문서 탭과 결과 창 탭의 끌기가 같이 씀 |
| `ToolWindow.SplitHost` | Results를 문서 옆에 놓기(`setBeside`), 최대화(`setMaximized`) |
| `MainFrame` | Outline 도구 창, Query &gt; Pin Results, View &gt; Results Beside Editor·Maximize Results, Ctrl+클릭한 개체를 Object Explorer에 보이고 Object Details 열기(F7과 같은 `openObjectDetails`), 열린 탭을 다시 보일 때도 별도 창 뒤의 메인 창을 앞으로(`showDocumentTab`), 놓을 자리 테두리(`createDropOutline`, 문서 탭과 결과 창 탭이 같이 씀), 쿼리 창 제목이 바뀌면 결과 창 제목도, 끝낼 때 결과 창 닫기 |
| `EditorMessages`, `CoreMessages` (+ `_ko`) | 새 문구(영어·한국어) |

### 메뉴와 키

| 기능 | 위치 | 키 | SWT 키 |
|---|---|---|---|
| 블록 주석 토글 | Edit &gt; Advanced | Ctrl+Shift+/ (macOS ⌥⌘/) | 같음 |
| 공백 다듬기(양쪽·앞·뒤) | Edit &gt; Advanced &gt; Trim Whitespace | 없음 | 없음 |
| 구분 목록 바꾸기 | Edit &gt; Advanced | 없음 | 없음 |
| 소스 코드로 복사(Java, Python, C/C++, Delphi, 서식 없는 SQL, HTML) | Edit &gt; Advanced &gt; Copy as Source Code | 없음 | 없음(대화상자) |
| 소스 코드로 복사 옵션(형식, 서식 유지, 줄 구분, StringBuilder, 미리 보기) | Edit &gt; Advanced &gt; Copy as Source Code &gt; Options | 없음 | 없음(같은 대화상자) |
| 결과 탭 이름 바꾸기 | 결과 탭 오른쪽 클릭 &gt; Rename… | 없음 | 같음 |
| 결과 탭을 따로 창으로 | 결과 탭 오른쪽 클릭 &gt; Move to New Window, 또는 탭을 탭 줄 밖으로 끌기 | 없음 | 결과 탭 메뉴 Detach Tab(결과 편집기) |
| 따로 창의 결과를 되돌리기 | 결과 창 탭 오른쪽 클릭 &gt; Move to Main Window, 또는 탭을 쿼리 창 결과 위로 끌어 놓기 | 없음 | 없음 |
| 코드 편집 설정 | Tools &gt; Options &gt; Editor &gt; Code Editing | — | Preferences &gt; SQL Editor &gt; Code Editor |
| 선택 영역을 웹에서 검색 | Edit &gt; Advanced | 없음 | 없음 |
| 자동 줄 바꿈 | Edit &gt; Advanced | Ctrl+Alt+Shift+W | 같음 |
| 블록 접기·펴기, 모두 접기·펴기, 주석 접기 | Edit &gt; Advanced &gt; Folding | Ctrl+숫자패드 - / + / ÷ / × | 접기는 여백 단추 |
| Outline | View &gt; Outline | Ctrl+Alt+O | Window &gt; Outline |
| 결과 고정 | Query &gt; Pin Results | Ctrl+Shift+P | 같음(탭 고정) |
| 결과를 편집기 옆에 | View &gt; Results Beside Editor | 없음 | 없음(도구 단추) |
| 결과 최대화 | View &gt; Maximize Results | Ctrl+Shift+R(2026-11-12부터, 앱 변경 #66) | Ctrl+Shift+T |
| 개체 설명 | 이름 위에 마우스 | — | 같음 |
| 개체로 이동 | Ctrl+클릭 | — | 같음(F3도 있었음) |

## 설계 결정

### 코드 접기 (S31)

- RSyntaxTextArea 4.0.1에는 SQL 접기 파서가 없다(`FoldParserManager`의 기본 파서는 중괄호·XML·HTML·Python 등). 브리프는 라이브러리의
  접기 파서를 쓰라고 했지만 SQL용이 없어, 같은 라이브러리의 `FoldParser` 인터페이스를 구현해 SQL 문법 스타일에 등록했다.
  접기 관리자, 여백의 접기 단추, 접기 동작과 키는 라이브러리 것이다.
- 편집기가 칠해 둔 토큰으로 읽는다. 문자열·따옴표 이름·주석 안의 `BEGIN`이나 괄호는 토큰 종류로 건너뛴다.
- 방언 파서(`SQLScriptParser`)를 쓰지 않은 이유: 연결이 있어야 하고(파서 문맥이 데이터 소스를 요구), 접기는 글자를 칠 때마다 EDT에서
  다시 계산된다. 그래서 문장 경계는 실행의 문장 나누기와 다를 수 있다.
- 문장 끝은 블록 밖의 `;`, 줄에 혼자 있는 `GO`(반복 수 포함)·`/`, 블록·괄호 밖의 빈 줄이다. 빈 줄은 세미콜론 없이 빈 줄로 문장을
  나누는 SSMS식 스크립트 때문에 넣었다.
- `BEGIN TRAN/TRANSACTION/WORK/DISTRIBUTED/ISOLATION`과 `BEGIN;`은 트랜잭션 시작이라 블록을 열지 않는다. `END IF/LOOP/WHILE/REPEAT/FOR`는
  이 파서가 열지 않은 블록을 닫으므로 무시하고, `END CASE`는 `CASE`를 닫는다. 짝이 맞지 않는 `END`·`)`는 무시하고 문장 끝까지 닫히지 않은
  범위는 버린다(입력 중).
- 접기 켜기·끄기는 Options &gt; Editor &gt; Code Editing의 Folding이다(SWT `SQLEditor.Folding.enabled`, 기본 켬, 아래 "코드 편집 설정").
  끄면 열린 편집기에서도 접기 표시와 접힌 범위가 사라지고, Edit &gt; Advanced &gt; Folding이 꺼지며 접기 키는 아무것도 하지 않는다.
- 여백의 펼친 접기 단추는 라이브러리 기본값대로 마우스를 여백에 올렸을 때만 보이고, 접힌 범위의 단추는 늘 보인다.
- 파서는 텍스트 영역이 처음 만들어지기 전에 등록한다(`SqlTextArea`의 정적 초기화). 접기 관리자는 문법 스타일을 정할 때 파서를 찾으므로
  나중에 등록하면 그 편집기에는 접기가 생기지 않는다(실행 확인 중 발견).

### Outline (S28)

- SWT Outline 보기처럼 스크립트를 탐색하는 도구 창이다. 오른쪽 열(Properties 위)에 처음에는 숨겨 둔다. 2026-11-08부터는 열면 오른쪽 열 위쪽
  Query Library 자리의 탭이다(없으면 Properties의 탭, 둘 다 없으면 Chromite Agent 위, [swing-frontend.md](swing-frontend.md) "기본 배치: Query Library와 Chromite Agent").
- 나무의 첫 단계는 문장이다. 문장 경계는 접기와 같은 `SqlFoldParser.findStatements`다. 연결 없는 창에서도 되고, 접기 범위와 목록이 같다.
  문장마다 줄 번호와 주석을 뺀 첫 줄을 보인다.
- 문장 아래는 SWT처럼 문장 안 구조다(`SqlOutlineBuilder`, 2026-12-15). 자동완성·마우스 올림과 같은 모델 의미 분석(`SQLQueryModelRecognizer`)의
  문장 모델을 SWT와 같은 방문자로 돈다. 파서를 따로 두지 않는다.
  - 쿼리: `SELECT (열들)`(열·식과 별칭, `t.*`는 그 표의 열. 연결이 없으면 쓴 그대로), `INTO`, `FROM`(표, `t AS 별칭`, `JOIN`과 `ON`/`USING`, `CROSS JOIN`,
    집합 연산, 하위 쿼리는 그 글의 노드 아래에 다시 절), `WHERE`, `GROUP BY`, `HAVING`, `ORDER BY`. CTE는 `WITH` 아래에 이름마다 그 쿼리.
  - 값 자리의 하위 쿼리는 "스칼라 하위 쿼리", 함수는 `이름(...)`, 형식을 알면 `: 형식`을 붙인다.
  - 열의 형식은 열이 선언한 그대로다(`varchar(10)`, `varchar(MAX)`, `decimal(10,2)`, Oracle `VARCHAR2(10 CHAR)`, PostgreSQL `numeric(10,2)`). 마우스 올림과
    같은 글(`DBUtils.getFullTypeName`)이고, 자동완성의 형식 칸도 같다. 인자를 쓴 형 변환(`CAST(x AS varchar(5))`)은 쓴 그대로, 인자 없이 쓴 형 변환은
    데이터 형식의 이름이다. 리터럴은 `STRING` 같은 종류, 연결 식은 형식 없음이다(길이를 지어내지 않는다).
    upstream과 다른 점: 의미 모델(`SQLQueryExprType`)은 열의 형식을 데이터 형식으로 만들고 그 이름을 보였다. 데이터 형식의 이름에는 열의 길이가 없고
    카탈로그 최대값이 붙기도 해서 SQL Server `varchar(10)`이 `varchar(MAX)`, `decimal(10,2)`가 `decimal(38,38)`, Oracle `NUMBER(10,2)`가 `NUMBER(38,127)`로,
    PostgreSQL `varchar(10)`은 `varchar`로 보였다. 지금은 데이터 형식은 그대로 두고(멤버, 형식 비교) 보이는 이름만 열의 것이다.
    PostgreSQL 배열 열과 형식 설명자가 있는 형식은 설명자의 이름 그대로다. 데이터 형식 노드(탐색기의 Data Types)의 이름은 바꾸지 않았다.
  - 식에 쓴 행(`count(i.*)`)에는 그 표의 종류를 붙인다(`Table`, `View`). 표를 찾지 못했거나 하위 쿼리이거나 메타데이터 없이 분석했으면 쓴 이름이다(`i : i`).
    26.6.0까지 연결하지 않은 창에서는 앱을 시작할 때마다 `Table`, `Catalog`처럼 다르게 보였다(작업 1341). 대역 표는 여러 종류의 객체를 겸하는데, 종류를 고르는 차례가
    `Set.of`의 순서였고 이 순서는 실행마다 바뀐다. 차례를 목록으로 정했다(`SQLQuerySemanticUtils`).
  - `INSERT INTO t(열들)`(대상 표, 값 또는 SELECT), `UPDATE t SET (열들)`(SET, FROM, WHERE, ORDER BY), `DELETE FROM t`(WHERE), `MERGE INTO t`(USING, ON, 갈래마다 조건과 열),
    `DROP`, `CREATE TABLE`(열, 제약), `ALTER TABLE`(동작), `CALL`, 제어 명령과 변수.
  - FROM이 없는 쿼리(`SELECT 1`)에는 `FROM`을 보이지 않는다. 모델은 FROM 자리에 쿼리 전체를 범위로 한 빈 행 원본을 두는데, 쓴 절이 아니다.
  - 노드를 고르면 편집기에서 그 부분(모델의 범위)을 선택한다.
- 분석은 작업 스레드에서 한다(EDT를 막지 않는다). 결과는 문장 글자별로 기억해 바뀐 문장만 다시 분석한다. 결과가 오기 전에는 문장만 보인다.
  노드 수(문장마다 3000)와 깊이(40)에 한도를 둔다.
- 인식기에는 문장 접두어와 끝 구분자(`;`, 방언의 구분자)를 뺀 글을 넘긴다. SWT 스크립트 파서가 넘기는 쿼리와 같다(둘 다 인식기 문법에 없어 구문 오류가 된다).
- 구문 오류가 하나라도 있는 문장은 문장만 보인다. 인식기는 오류를 건너뛰며 트리를 짐작하는데, 그 부분은 실제 구조가 아니다(SWT는 짐작한 트리를 보였다).
  연결한 창에서 확인한 방언 구문(2026-12-15):

  | DB | 구조를 보이는 문장 | 문장만 보이는 문장(인식기 문법에 없음, 오류 위치) |
  |---|---|---|
  | SQL Server | `SELECT TOP n`, `[dbo].[t]` 이름, `WITH (NOLOCK)`, `DECLARE @n`, `SET @n = 5`, `@변수` 조건, `SELECT … INTO #임시`, `#임시` 표, `GO`로 나눈 문장 | `EXEC proc @p = 1`(`=`), `ORDER BY … OFFSET … FETCH`(`OFFSET`), `WAITFOR DELAY` |
  | Oracle | `FROM dual`, `ROWNUM`, `(+)` 조인 | `START WITH … CONNECT BY`(`WITH`), `FETCH FIRST n ROWS ONLY`(`n`), `/`로 끝나는 PL/SQL 블록(`END` 뒤), `MERGE`(`INTO`) |
  | MariaDB | 백틱 이름, `LIMIT n`, `LIMIT n OFFSET m` | `INSERT … ON DUPLICATE KEY UPDATE`(`ON`), `REPLACE`(`INTO`) |
  | PostgreSQL | `::` 형 변환, `LIMIT/OFFSET`, `ILIKE`, `->>` | `INSERT … RETURNING`(`RETURNING` 뒤 열), `DISTINCT ON`(`ON`) |

  `LIMIT`·`OFFSET`·`ROWNUM`·`(+)`는 오류가 아니지만 절 노드가 없다(모델에 그 절이 없다). 오류가 난 절만 숨기고 나머지를 보이는 규칙은 두지 않았다.
  짐작한 트리가 맞는 문장(`OFFSET … FETCH` 앞, `ON DUPLICATE KEY` 앞, `RETURNING` 앞)도 있지만, Oracle `FETCH FIRST`는 `ORDER BY` 범위가 오류 글자까지
  늘고 PostgreSQL `DISTINCT ON`은 빈 `SELECT ()`와 없는 `FROM`을 짐작해, 오류 위치만으로는 실제 구조만 골라낼 수 없다.
- 분석 문맥은 자동완성과 같다: 창의 연결이 연결돼 있으면 그 방언, 창의 세션의 기본 카탈로그·스키마(없으면 연결의 기본 세션), 메타데이터 읽기 설정. 연결돼 있지 않으면 연결을
  열지 않고 표준 SQL 방언으로 메타데이터 없이 분석한다(구조는 같고 표 이름은 쓴 그대로, 형식 없음). 이때 모델은 문장의 이름을 모두 열로 가진 대역 표를 쓰므로 `*`가 가리키는 열은 펼치지 않는다. 창이 연결되거나 끊기거나 연결·세션이 바뀌면 다시 분석한다.
  메타데이터는 자동완성처럼 모델 캐시로 읽고(캐시에 없으면 모델이 카탈로그를 읽는다), 스크립트의 문장은 실행하지 않는다.
  카탈로그는 연결의 메타데이터 세션으로 읽고 창의 세션으로는 아무것도 보내지 않는다(2026-12-15, PostgreSQL·SQL Server 수동 커밋 창에서 확인: 캐시에 없는 표를
  분석해도 창 세션의 마지막 문장·트랜잭션이 그대로, 커밋하지 않은 UPDATE는 그대로 남고, 긴 쿼리 실행 중 편집해도 쿼리는 결과를 내고 EDT 지연은 16 ms 이하).
- 문장은 SWT처럼 처음에 펼쳐 절을 보인다. 사용자가 접은 문장과 펼친 안쪽 노드는 다시 만들어도 그대로다(같은 글자의 문장일 때).
- 문서가 바뀌면 0.4초 뒤 다시 만들고, 커서가 있는 노드(펼친 곳까지 가장 깊은 것)를 고른다. 나무는 위아래로만 따라가고 옆으로는 움직이지 않는다(긴 줄이 문장 펼침 단추를 가리지 않게).
  Outline이 편집기를 선택한 것은 커서 따라가기로 치지 않는다(고른 노드가 그 자리에서 시작하는 첫 자식으로 바뀌지 않게). 도구 창이 숨어 있으면 만들지 않는다.
- 누르거나 Enter·화살표로 고르면 편집기에서 선택하고, 두 번 누르거나 Enter면 편집기로 초점을 옮긴다(두 번 누르기는 펼치지 않는다).
- SWT와 다른 점: 글자 색이 없고 아이콘은 Chromite 아이콘이다. 조인 노드는 `JOIN`이다(모델에 조인 종류가 없어 SWT는 모든 조인을 `NATURAL JOIN`이라 했다).

### 같은 이름 강조, 마우스 올림 설명, Ctrl+클릭 (S35)

- 같은 이름 강조는 RSyntaxTextArea의 `setMarkOccurrences`다. 색은 테마 XML의 `markOccurrencesHighlight`(밝은 `edebfc`, 어두운 `373b39`)다.
  SWT처럼 대소문자를 가리지 않는다(`EMP`와 `emp`, 2026-12-15). 라이브러리 표시기는 글자가 똑같은 토큰만 표시해서, SQL 토큰 생성기가
  같은 종류의 토큰을 대소문자 없이 비교하는 표시기(`SqlOccurrenceMarker`)를 돌려준다. 강조를 더하는 라이브러리 메서드가 패키지 비공개라
  리플렉션으로 부르고, 그 메서드가 없으면(라이브러리 버전이 바뀜) 라이브러리 표시기로 돌아간다. 설정은 두지 않았다(SWT에도 없음).
  - 한 줄에 200개를 넘게 있는 이름은 하나도 강조하지 않는다(2027-01-02, 작업 1394). 찾기의 한 줄 상한과 같다([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "많은 곳 찾기").
    표시마다 줄의 처음부터 자리를 재기 때문에, 26.6.0까지는 한 줄에 1,000개면 0.3초, 3,000개면 5.8초 창이 멈췄고 커서를 옮길 때 그만큼 또 멈췄다.
    여러 줄에 나뉘어 있으면 전처럼 모두 강조한다(30,000줄에 하나씩이면 0.1초, 200개씩 든 줄이 100개면 1초).
- 이름이 가리키는 것은 SWT(`SQLHyperlinkDetector`, `SQLContextInformer`)처럼 모델의 의미 분석으로 찾는다. 이름이 있는 문장 하나를
  파서로 찾아 자동완성과 같은 인자로 의미 모델을 만들고(`SqlCompletionAnalysis.recognizeStatement`), 그 위치 기호의 정의를 따라간다.
  그래서 별칭(`e.salary`)과 열 이름도 실제 열·테이블로 풀린다. 의미 분석이 풀지 못하면(EXEC 뒤 프로시저, DDL) 이름으로 찾는다
  (`SQLSearchUtils.findObjectsByFQN`, 연결의 기본 카탈로그·스키마 기준, 루틴 포함).
  - 시퀀스(`NEXT VALUE FOR s`, `s.NEXTVAL`), 시노님(FROM), 인덱스(`DROP INDEX`, `ALTER INDEX`, 인덱스 힌트)도 찾는다(2026-12-05, 앱 변경 246).
    이 종류는 드라이버마다 스키마의 `getChild`에 있기도 하고 없기도 해서, 테이블·뷰·루틴을 찾지 못했을 때만 이름이 가리키는 컨테이너
    (한 부분 이름은 창의 기본 스키마·카탈로그, 한정한 이름은 그 한정자가 가리키는 스키마·데이터베이스)의 시퀀스·시노님·인덱스 목록을 이 순서로 본다.
    어느 목록인지는 드라이버의 Object Explorer 트리 항목(plugin.xml의 `property`)으로 알아내므로 드라이버를 가리지 않는다.
    같은 이름의 테이블·뷰가 있으면 전처럼 그것이다. 목록은 모델 캐시라 스키마마다 종류별로 처음 한 번만 읽는다(아래 "확인 (2026-12-05)").
  - Oracle 공용 시노님(`PUBLIC`)은 찾지 않는다. 공용 시노님은 연결 전체에 하나의 목록이고(시험 DB 13,557개) 이름 하나를 위해 그것을
    모두 읽으면 마우스 올림이 무거워진다.
  - Oracle에서 없는 이름을 처음 찾으면 오래 걸린다(앱 변경 263, 고치지 않음). 보고는 "5초가 넘는다"였고, 2026-12-06 측정에서는 약 3.4초였다:
    시험 DB에서 창의 스키마 `SYSTEM`에 없는 이름 하나의 첫 마우스 올림이 3,379ms(쿼리 관리자 기록의 쿼리 시간 합계 4,560ms),
    두 번째부터는 73ms(Ctrl+클릭 51ms)였다. 연결 새로 고침 뒤 첫 Ctrl+클릭은 1,980ms.
    다른 DB의 첫 마우스 올림은 260~476ms다.
    - 시간이 드는 곳(쿼리 관리자 기록, 처음 / 새로 고침 뒤): `ALL_SYNONYMS` 스키마 목록 1,741 / 1,468~1,487ms(13행),
      `ALL_TAB_COLS` 스키마 전체 1,364 / 323~398ms(447행), `ALL_TYPES` SYS 604 / 146~193ms, `ALL_INDEXES`와 열 30 / 20~57ms.
      인덱스 목록은 `JDBCCompositeCache.loadObjects`가 부모 테이블과 그 열을 모두 읽은 뒤에 읽어서 열 목록이 따라온다.
      같은 시노님 목록 조회는 JDBC로 직접 하면 430ms(두 번째 36ms)라 앱 안의 시간은 Oracle 사전 뷰와 메타데이터 세션 쪽이다.
    - 그대로 두는 이유: 목록은 모델 캐시라 스키마마다 처음 한 번만 들고, 없는 이름도 캐시에 남아(`JDBCObjectLookupCache`) 두 번째부터는 빠르다.
      찾는 순서(시퀀스 → 시노님 → 인덱스)는 처음 찾은 곳에서 멈춘다(`SQLSearchUtils`). 마우스 올림은 작업 스레드에서 하므로 편집기를 막지 않는다.
    - 버린 방법: 이름 하나씩 묻는 시노님 조회(이름마다 조회 2개쯤, 285~390ms라 두 번째부터의 없는 이름이 70ms에서 600ms쯤으로 느려짐),
      마우스 올림에서 인덱스 건너뛰기(찾는 것이 달라짐), Oracle 인덱스 캐시가 열을 읽지 않게 하기(`ext.oracle`, Object Explorer에도 영향),
      `ALL_OBJECTS` 존재 확인(새 찾기 경로, 모든 DB에서 이름마다 조회 하나 늘어남), 창이 연결될 때 미리 읽기(쓰지 않을 목록까지 읽음).
- 없는 이름의 메타데이터 조회(2026-12-11, 앱 변경 274): PostgreSQL에서 없는 이름마다 열·제약 조건·열·인덱스 조회 4개가 두 번씩(8개) 나갔다.
  - 원인 1(고침): `SQLSearchUtils.findObjectsByFQN`은 따옴표를 뗀 이름으로 한 번, DB의 대소문자로 바꾼 이름으로 한 번 찾는다. 두 이름이 같아도
    (이미 소문자인 PostgreSQL 이름, 이미 대문자인 Oracle 이름) 두 번째를 다시 해서 같은 조회가 두 번 나갔다. 지금은 바꾼 이름이 같으면 두 번째를
    하지 않는다. 이 함수를 쓰는 자동완성·의미 분석의 이름 찾기도 같이 줄어든다.
  - 원인 2(앱 변경 323에서 고침): 남은 4개는 빈 스키마(또는 인덱스·제약 조건이 없는 스키마)의 목록을 읽은 결과가 비었을 때 모델 캐시가 "다 읽었다"고
    기억하지 않아서였다(`JDBCCompositeCache.loadObjects`, `JDBCStructCache.loadChildren`, `com.seizia.chromite.model.jdbc`). 지금은 오류 없이 끝난
    빈 읽기도 기억해, 빈 스키마에서도 없는 이름의 목록 조회는 스키마마다 처음 한 번뿐이다(PostgreSQL·MariaDB·MySQL 두 번째부터 0개, Oracle은 이름 하나씩
    묻는 패키지 조회 1개). 자세한 것은 [model-fixes.md](model-fixes.md) "성공한 빈 읽기".
- 의미 모델에서 위치로 기호를 찾으려면 문장의 기호를 문맥에 등록해야 한다(SWT `SQLBackgroundParsingJob`이 `registerToken`으로 함).
  `recognizeStatement`가 등록한다. 자동완성 문맥은 이 등록을 읽지 않으므로 자동완성 동작은 바뀌지 않는다.
- 이름 토큰: 일반 이름, 따옴표 이름(`"이름"`, 역따옴표), SQL Server `[이름]`(SQL 토큰 생성기가 전처리기 토큰으로 읽음), 함수 이름.
  - 키워드·자료형 색의 단어(2026-12-11, 앱 변경 274): 편집기는 방언의 키워드 목록에 있는 단어를 키워드 색으로 칠한다(SQL:2003 예약어인
    `USER`, `TYPE`, `DATA`, `LEVEL`, `ROLE`, `SESSION`, `POSITION` 등, 자료형 `CHAR`, `date`, `text`). 전에는 이 단어를 이름으로 보지 않아
    (`SqlObjectNavigation.findNameAtOffset`) MariaDB·MySQL의 `SELECT * FROM user`(`mysql.user`)는 마우스 올림·Ctrl+클릭 모두 아무 일도 없었고,
    다섯 DB 모두 이 이름의 테이블·열(`data`, `type`, `level` 열, 한정하지 않은 `type` 테이블)을 찾지 못했다. 점 뒤의 단어(`mysql.user`)와 따옴표 이름은
    일반 이름 토큰이라 찾았다.
  - 지금은 이 단어도 의미 분석에 넘기고, 의미 분석이 문장에서 이름(테이블·열·별칭)으로 쓰였다고 할 때만 찾는다. 키워드(`SELECT`, `FROM`)와
    자료형으로 쓰인 단어(`CAST(1 AS int4)`, `CHAR`)는 이름으로 찾지 않아 메타데이터를 읽지 않는다. 키워드 목록으로 가르지 않는 것은 같은 단어가
    문장에 따라 키워드이기도 이름이기도 하기 때문이다.
  - 이 단어의 Ctrl+클릭 밑줄은 분석이 이름을 찾은 뒤에만 보인다. 키워드마다 밑줄이 생기지 않게 하려는 것이다. 그래서 마우스 올림 없이 곧바로
    Ctrl+클릭하면 첫 번은 분석만 시작하고, 마우스를 조금 움직이면 밑줄이 생긴다. 일반 이름 토큰은 전과 같다.
- 분석은 메타데이터를 읽을 수 있어 작업 스레드에서 한다. 도구 설명은 동기로 글자를 돌려줘야 하므로, 처음 올리면 분석을 시작하고
  결과가 오면 마우스가 그 이름 위에 그대로 있을 때 도구 설명 관리자에게 다시 묻게 한다. 결과는 문서가 바뀔 때까지 기억한다.
- 마우스 올림은 연결을 열지 않는다. Ctrl+클릭은 자동완성(Ctrl+Space)처럼 필요하면 연결한다.
- 아직 열지 않은 데이터베이스의 이름(2026-12-05, 앱 변경 252): PostgreSQL은 "모든 데이터베이스 표시"일 때 데이터베이스마다 서버 세션이 따로이고
  (`PostgreDatabase`가 `DBSInstanceLazy`), Object Explorer에서 그 데이터베이스를 처음 펼칠 때 그 데이터베이스의 주 세션과 메타데이터 세션
  (`Main <db>`, `Metadata <db>`, 연결 설정에 따라 메타데이터 세션은 따로 없을 수 있음)이 열린다(`checkInstanceConnection`).
  - 모델의 이름 찾기(`SQLSearchUtils`)는 세션이 없는 데이터베이스를 들여다보지 않는다(`DBStructUtils.isConnectedContainer`). 그 데이터베이스에
    자식을 물으면 세션이 열리기 때문이다. 그래서 마우스 올림은 `chr_x.public.t`의 데이터베이스 `chr_x`를 열지 않고 아무것도 보이지 않는다.
  - Ctrl+클릭은 먼저 똑같이 찾고, 찾지 못했을 때 이름의 첫 부분이 아직 열지 않은 데이터베이스이면 Object Explorer가 펼칠 때와 같은 길로 그
    데이터베이스를 연 뒤 한 번 더 찾는다(`SqlObjectNavigation.openNamedInstance`). 열리는 것은 그 데이터베이스의 `Main <db>`·`Metadata <db>`
    두 세션뿐이고, Object Explorer에서 펼친 것과 같아 연결을 끊을 때까지 남는다. 쿼리 창의 세션은 옮기지 않는다(데이터베이스·스키마·트랜잭션 그대로).
    처음부터 열지 않는 것은 기본 스키마에서 찾을 이름이 데이터베이스 이름과 같을 때 쓸데없이 세션을 열지 않으려는 것이다.
  - 그 뒤에는 그 데이터베이스가 열려 있으므로 마우스 올림도 찾는다. Ctrl+클릭이 무언가를 찾으면 앞서 찾지 못했던 마우스 올림 결과를 잊어
    같은 이름 위에서 다시 찾는다.
  - 전에는: 앱 변경 246(#445) 전에는 Ctrl+클릭이 "찾지 못했습니다"였고(Object Explorer에서 한 번 펼친 뒤에만 찾음), #445 뒤에는 시퀀스·시노님·인덱스
    조회가 그 데이터베이스에 스키마를 물어(`PostgreDatabase.getSchema` → `checkInstanceConnection`) 마우스 올림만으로도 데이터베이스가 열렸다.
  - "모든 데이터베이스 표시"가 꺼져 있으면 연결의 기본 데이터베이스만 목록에 있어 다른 데이터베이스의 이름은 전처럼 찾지 못한다(Object Explorer에도 없음).
  - SQL Server(`otherdb.dbo.t`), MariaDB·MySQL(`otherdb.t`), Oracle(`OTHER.T`)은 서버 세션 하나가 모든 데이터베이스·스키마를 다뤄 열 것이 없고,
    마우스 올림·Ctrl+클릭 모두 전처럼 찾는다(아래 "확인 (2026-12-05, 앱 변경 252·257)").
- Ctrl+클릭: 별칭·CTE 같은 문장 안의 이름이면 그 정의를 편집기에서 고른다(SWT와 같음). 데이터베이스 개체면 Object Explorer에서 그 노드를
  펼쳐 고른 뒤 그 노드의 Object Details 문서를 연다(2026-12-04, 앱 변경 242). 찾지 못하면 전처럼 상태 줄에 알린다.
  - "찾지 못했습니다"는 다음 Ctrl+클릭이 무언가를 찾으면(개체든 별칭 정의든) "준비"로 돌아간다(2026-12-05, 앱 변경 257). 그 사이 다른 글(실행 결과,
    결과 고정 알림 등)이 상태 줄을 대신했으면 그 글은 그대로 둔다(`QueryStatusLine.isShowingState`). 전에는 성공한 Ctrl+클릭 뒤에도 남았다.
  - 글을 고치거나 캐럿을 옮겨도 지우지 않는다. 쿼리 창의 다른 상태 줄 알림("실행할 내용이 없습니다", "결과 고정할 것이 없습니다", 문장 복사 등)도
    다음 상태(실행, 다른 알림)가 대신할 때까지 남는 것이 기존 흐름이라 그것을 따랐다.
  - SWT(DBeaver)는 이 자리에서 개체 편집기를 연다. Swing에서 개체 편집기에 해당하는 것은 Object Details(F7, "개체 세부 정보": 첫 탭이
    속성 탭이고 하위 개체 목록 탭이 붙음, [swing-explorer-productivity.md](swing-explorer-productivity.md),
    [swing-object-properties.md](swing-object-properties.md))라 그것을 연다. 2026-11-08에는 Object Details가 없어 고르기만 했다.
  - 두 번째 문서 화면을 만들지 않고 F7과 같은 길(`MainFrame.openObjectDetails`, `ObjectExplorerPanel.QueryWindows`)을 쓴다:
    `SqlObjectNavigation.Host.openObjectDetails` → `SqlEditorPanel.Host.openObjectDetails`(`MainFrame`이 F7의 같은 메서드로 구현).
    같은 노드의 세부 정보 탭이 이미 열려 있으면 새로 열지 않고 그 탭을 앞으로 가져온다.
  - 열은 하위 개체가 없어 속성 탭만 있는 세부 정보가 열린다(F7이 시퀀스·열에서 하는 것과 같음).
  - 고르기는 전과 같이 Object Explorer를 보이고 트리에 포커스를 청한다. 세부 정보 탭은 메인 창의 문서 탭으로 열려 앞에 오고, 쿼리 창은 그 뒤
    탭으로 남는다. 포커스는 쿼리 창을 떠나 트리나 세부 정보 문서(검색 칸)에 간다. 어느 쪽인지는 트리 펼치기와 탭 바꾸기의 순서에 따른다.
  - 별도 창에서 Ctrl+클릭: 별도 창으로 옮긴 쿼리 창에서 누르면 F7처럼 메인 창에 열리고, 메인 창이 앞으로 온다(최소화돼 있으면 되살림).
    새 문서 탭이 열릴 때 메인 창을 앞으로 가져오는 기존 규칙(New Query·파일 열기, 앱 변경 #200, [swing-frontend.md](swing-frontend.md))과 같은
    `MainFrame.showDocumentTabs`다. 같은 노드의 세부 정보 탭이 이미 열려 있어 그 탭을 고르기만 할 때도 이 규칙을 따른다(2026-12-05, 앱 변경 247).
    전에는 새 탭에만 이 규칙이 있어, 이미 열린 탭은 메인 창 뒤에서 골라지고 별도 창이 앞에 남아 아무 일도 없는 것처럼 보였다.
    메인 창 안(탭)에서 누를 때는 창을 옮기지 않으므로 초점은 전과 같다. 쿼리 창의 세션은 그대로다.
  - 이름 찾기는 창의 세션 기본값을 읽기만 한다. 창의 데이터베이스·스키마를 바꾸거나(`USE`, 기본값 설정) 커밋·롤백하지 않는다. 다른 데이터베이스의
    세 부분 이름(`db.schema.table`)을 Ctrl+클릭해도 창은 원래 데이터베이스에 남는다(아래 "확인 (2026-12-04)").
- 노드는 모델의 노드 찾기(`DBNUtils.getNodeByObject(monitor, object, …)` → `DBNModel`)가 객체의 부모를 따라 찾는다(2026-11-22, 앱 변경 #166).
  - 이름으로 찾은 객체가 트리에 없는 목록 객체(개체 목록에만 있는 객체)이면 그 객체가 `DBSNavigatorObjectProvider.getNavigatorObject()`로 알려 주는
    트리 객체의 노드를 고른다. 마우스 올림의 종류 글도 그 노드의 것이다. 지금 구현은 ShardSphere 스트림 테이블·연속 테이블의 목록 객체 하나다
    ([shardsphere.md](shardsphere.md) "목록 객체의 탐색기 노드").
  - 항목 형식이 없는 폴더(다른 번들이 공급자의 트리에 더해 형식을 적을 수 없는 폴더)의 객체도 찾는다: 객체의 부모 노드에서, 형식 있는 폴더와
    항목에 없을 때만 그 폴더를 읽는다. 전에는 그 폴더를 펼치기 전에는 찾지 못했다.
  - 트리에 노드가 없는 객체(예: 목록 객체의 열)는 전처럼 "찾지 못했습니다"다.
  - 시스템 객체(2026-12-06, 앱 변경 262): 연결의 "시스템 개체 표시"가 꺼져 있으면(기본값) 트리는 시스템 객체를 빼고 읽는다
    (`DBNDatabaseNode.loadTreeItems`). 그래서 이름 찾기는 `pg_class`, SQL Server `sys.objects`, MariaDB·MySQL `information_schema.TABLES`,
    Oracle `SYS.DUAL`을 찾아 마우스 올림에는 보였지만 Ctrl+클릭은 노드가 없어 "찾지 못했습니다"였다.
    - 이름으로 찾은 객체가 시스템 객체라서만 빠졌으면 객체 필터로 빠진 객체처럼 그 노드를 더한다(`DBNModel.cacheNodeChildren`, `addFiltered`).
      설정은 읽기만 하고 바꾸지 않으며 연결 설정 파일에도 쓰지 않는다. 숨김 객체(`DBPHiddenObject`)는 전처럼 더하지 않는다.
    - Object Explorer에는 찾은 객체까지의 노드만 생긴다(PostgreSQL이면 스키마 목록에 `pg_catalog`). 그 스키마를 펼치면 안의 목록은 평소 규칙대로
      읽힌다(시험 DB에서 `pg_catalog` 테이블 64개, `sys` 뷰 587개, Oracle `SYS` 테이블 2,051개). 부모 폴더나 연결을 새로 고치면 다시 빠지고,
      다시 Ctrl+클릭하면 다시 생긴다. 시스템 개체를 늘 보려면 전처럼 연결의 "시스템 개체 표시"를 켠다.
    - 같은 길(`getNodeByObject(…, true)`)을 쓰는 다른 곳: ERD의 "Object Explorer에서 보기"와 가상 외래 키의 참조 테이블 노드
      (`DBVEntityForeignKey.setReferencedConstraint`)도 시스템 테이블이면 이제 노드를 찾는다(전에는 찾지 못함). Schema Compare는 시스템 스키마를
      고를 수 없어 그대로다.
- 설명 내용: 이름과 종류(탐색기 노드 종류 이름), 전체 이름, 열이면 형식·NOT NULL·기본값, 테이블·뷰면 열 목록(30개까지), 루틴이면 매개변수,
  주석(설명). 도구 설명은 RSyntaxTextArea의 포커스 가능한 도구 설명(HTML)이고 색은 테마의 도구 설명 색이다.

### 제안 설명 창 (S34)

- SWT 자동완성의 추가 정보 창처럼, 고른 제안의 설명을 목록 옆(오른쪽, 화면이 모자라면 왼쪽)의 두 번째 창에 보인다.
- 데이터베이스 개체 제안은 마우스 올림과 같은 설명이다(`SqlObjectNavigation.describe`). 열·매개변수를 읽을 수 있어 고른 뒤 0.15초 멈추면
  작업 스레드에서 만든다. 키워드 등은 엔진의 설명 글자이고, 설명이 없거나 이름과 같으면 창을 숨긴다.
- 목록 행의 도구 설명(같은 설명 글자)은 설명 창이 대신하므로 지웠다.

### 블록 주석 토글과 글자 도구 (S33, S37)

- SWT 처리기의 동작을 그대로 옮겼다(`ToggleMultiLineCommentHandler`, `Trim*SpacesHandler`, `MorphDelimitedListHandler`,
  `CopySourceCodeHandler`와 변환기, `OpenLinkInWindowHandler`, `ToggleWordWrapHandler`). 처리기는 SWT 번들과 함께 지워져 Swing 쪽에 다시 썼다.
- 블록 주석 기호는 연결 방언의 `getMultiLineComments()`다. 선택이 주석으로 싸여 있으면 벗기고, 아니면 싼다. 줄 전체를 고르면 주석 기호를
  각자 줄에 둔다. 선택이 없으면 커서 줄(들여쓰기 뒤)이다.
- 공백 다듬기: 여러 줄을 고르면 줄마다, 한 줄 안이면 선택 글자, 선택이 없으면 커서 앞 글자(SWT와 같음).
- 구분 목록 바꾸기: 원래 구분자(여러 글자 중 아무거나), 결과 구분자, 따옴표, 줄 바꿈 열, 앞뒤 글자를 묻는다(SWT 기본값 `\t\n,`, `,`, `"`, 80).
  대화상자 값은 앱을 끝낼 때까지 기억한다(SWT는 대화상자 설정 파일). 글자를 바꾸는 확인이라 기본 단추는 Cancel이다.
- 소스 코드로 복사: 형식별 메뉴 항목은 한 번에 복사하고, 메뉴 끝의 Options가 SWT의 형식 선택 대화상자다(형식, 서식 유지, 줄 구분,
  StringBuilder, 미리 보기, Copy·Cancel). 옵션은 형식마다 SWT 확장이 가진 것만 켠다(Java: 셋 다, Python: 서식 유지, C/C++: 서식 유지·줄 구분,
  Delphi: 셋 다로 `TStringList`, 서식 없는 SQL·HTML: 없음). 대화상자에서 Copy하면 고른 형식과 형식마다의 옵션을 앱 설정에 남기고
  (`sqlEditor.copySource.<형식>.*`), 메뉴 항목은 그 형식의 저장된 옵션으로 복사한다. 저장된 값이 없으면 SWT 확장의 기본값(서식 유지 끔,
  줄 구분 공백, Delphi `#13#10`, StringBuilder 끔)이라 옵션을 건드리지 않으면 전과 같은 글이다. 변환 규칙은 SWT 변환기와 같다(서식 유지가
  꺼지면 줄 앞뒤 공백을 떼고, 빈 줄 구분은 공백, Delphi는 `#`로 시작하는 구분을 따옴표 밖에 둠). 대상은 선택(2자 이상), 없으면 커서가 있는
  문장, 그것도 없으면 전체다(SWT와 같음).
  HTML은 구문 색을 넣은 `<pre>`이며 RSyntaxTextArea `HtmlUtil`로 만든다. 클립보드에는 HTML 형식과 같은 HTML 글자를 함께 넣는다.
- 웹에서 찾기: 선택한 글자만 SWT와 같은 검색 주소로 기본 브라우저에 연다. 선택이 없으면 아무것도 보내지 않는다.
- 자동 줄 바꿈은 쿼리 창마다이고 저장하지 않는다(SWT와 같음).
- 글자를 바꾸지 않는 명령(자동 줄 바꿈, 웹에서 찾기, 소스 코드로 복사, 접기)은 읽기 전용 편집기(DDL 탭)에서도 켠다.

### 결과 고정 (S3)

- 2026-11-08부터 결과는 결과 집합마다 탭이고, 2026-11-12부터는 위 탭 Grid 안의 아래쪽 자식 탭(Result 1, Result 2…)이다
  ([swing-frontend.md](swing-frontend.md) "결과 탭", "결과 영역 두 단계 탭"). 그래서 고정의 단위도 결과 탭 하나다.
- Query &gt; Pin Results는 Grid에서 고른 결과 탭(Messages 같은 다른 위 탭이 앞이어도 Grid 안에서 고른 탭)을 고정하고 Grid를 앞으로 가져온다. 탭은 그 자리에 남고
  핀 아이콘과 고정 시각(`Result 3 (23:15:58)`)이 붙는다. 다음 실행은 고정하지 않은 결과 탭만 지우고 새 결과(번호는 1부터)를 고정 탭 앞에 낸다.
  SWT의 "탭 고정 → 다음 실행은 새 탭"과 같은 결과다. 이미 고정한 탭이면 상태 줄에 알린다.
- 고정 탭은 닫을 수 있고, 저장하지 않은 변경이 있으면 닫기 전에 묻는다(기본 Cancel). (전에는 지금 결과 표 전부를 고정 탭 하나로 옮기고, 고정 탭이 있을 때만
  Results 안에 탭 줄이 생겼다.)
- 고정 결과도 필터·정렬·다음 페이지·저장이 그대로 된다(결과 표가 자기 문맥과 다시 읽을 쿼리를 가짐). 창을 닫을 때의 저장 질문에 들어가고,
  다시 실행 전의 "버리고 실행" 질문은 지울 결과(고정하지 않은 결과 탭)만 센다. 상태 줄 행 수는 고른 결과 탭의 행 수다.
- 실행 중에는 고정하지 않는다(실행이 아직 결과 탭을 더하는 중).
- 결과 탭 이름 바꾸기(2026-12-15): 결과 탭(Grid 안의 Result 1…)을 오른쪽 클릭 &gt; Rename…(이름 바꾸기, SWT 결과 탭 메뉴는 Rename Tab). 바꾼 이름은
  다시 실행해도 같은 자리(몇 번째 결과)의 새 탭이 이어받는다. 쿼리 창이 같은 문장을 다시 돌려 보는 일이 많아서다. 고정한 탭은 그 이름에
  고정 시각이 붙는다. 창의 결과를 모두 지우면(창 닫기, 연결 바꾸기) 이어받을 이름도 지운다.

### 결과 탭을 따로 창으로 (S3, P44)

- 결과 탭(Grid 안의 Result 1…) 하나를 따로 창에 옮긴다. 쿼리 탭의 "새 창으로 이동"(별도 쿼리 창, [swing-frontend.md](swing-frontend.md) "새 창으로 이동")과
  같은 흐름이다: 결과 탭 오른쪽 클릭 &gt; Move to New Window 또는 탭을 탭 줄 밖으로 끌어 놓기, 되돌리기는 결과 창 탭의 Move to Main Window 또는
  탭을 쿼리 창 결과 위로 끌어 놓기(놓을 자리에 테두리). 명령 이름도 쿼리 탭과 같다. SWT의 Detach Tab은 결과를 결과 편집기로 열었고 되돌리지 못했다.
- 따로 창의 결과는 그 창에 놓인 고정 결과다. 다음 실행은 지우지 않고, 새 결과는 언제나 쿼리 창의 Grid에 나온다. 고정하지 않은 결과를 옮기면
  그때 고정 시각이 붙어(`Result 1 (14:02:11)`) 창 제목과 탭이 이전 실행의 결과라고 보인다. 창 제목은 "결과 - 쿼리 창 제목 - Chromite"이고,
  쿼리 창 제목이 바뀌면 따라 바뀐다. 결과 창은 여럿 열 수 있다.
- 옮기는 것은 같은 결과 표 객체다: 데이터, 필터·정렬, 저장하지 않은 변경, 쿼리 창의 세션이 그대로 간다. 옮기기·되돌리기는 연결하지 않고 문장을
  보내지 않는다. 결과 창의 저장도 쿼리 창의 세션으로 하므로 열린 트랜잭션은 쿼리 창(상태 줄, 도구 막대)에 보이고, 커밋·롤백도 그곳에서 한다.
  그래서 결과 창에는 도구 막대와 상태 줄을 두지 않았다.
- 되돌린 결과는 Grid의 마지막 고정 탭으로 돌아와 선택되고 쿼리 창이 앞으로 온다. 쿼리 창이 최소화되었거나 보이지 않으면 끌어 놓을 자리가 아니다
  (메뉴로 되돌린다).
- 닫기 규칙은 하나다: 결과 창을 닫는 것은 고정 탭을 닫는 것과 같아서, 저장하지 않은 변경이 있으면 Discard and Close / Cancel을 묻는다(기본 Cancel).
  쿼리 창을 닫을 때, 연결을 바꿀 때, 끝낼 때는 결과 창의 변경도 그 쿼리 창의 질문(Save / Don't Save / Cancel, 연결 바꾸기는 버리고 변경 / 취소)에
  들어가고, 쿼리 창이 닫히거나 연결이 바뀌면 결과 창도 닫는다. 결과가 그 쿼리 창의 세션에 묶여 있어서다.
- 결과 창 탭 메뉴는 Rename… │ Close │ Move to Main Window다. 실행 중에는 옮기지 않는다(Pin Results와 같은 이유, 메뉴 항목이 꺼짐).
- 창은 쿼리 창에서의 결과 영역 크기로 열린다(최소: 탭 줄과 결과 표 몇 줄). 자리는 끌어 놓은 곳(포인터가 제목 줄 왼쪽에 옴) 또는 쿼리 창에서
  계단식이고, 화면 밖이면 화면 안으로 옮긴다(별도 쿼리 창과 같은 `QueryWindowFrame.fitToScreen`).

### 코드 편집 설정 (S45, S31)

- Options &gt; Editor의 Font 다음 Code Editing 구역: Close single quotes, Close double quotes, Close brackets, Tab width, Insert spaces for
  tabs, Folding. SWT의 Code Editor 페이지에서 읽는 곳이 있는 것만 옮겼다. 토글은 누르면 저장되고, 탭 너비는 페이지의 저장을 따른다.
  저장하면 열린 모든 편집 영역(쿼리 창, DDL 탭, 대화상자)에 바로 적용한다(`SqlEditorSettings.applyToAll`).
- 기본값은 지금까지의 편집기 동작이다: 따옴표 닫기 켬(RSyntaxTextArea가 이미 닫았다), 괄호 닫기 끔, 탭 너비 4, 탭 문자, 접기 켬.
  괄호 닫기의 SWT 기본은 켬이지만 Swing 편집기는 닫지 않았기 때문에 끔으로 둔다. 따옴표·괄호·접기 키는 SWT 키 이름과 같다.
- 따옴표를 켜 두면 RSyntaxTextArea의 동작 그대로다(문자열·주석 안, 단어 앞에서는 하나만, 선택은 따옴표로 쌈). 끄면 글자 하나만 들어간다.
- 괄호 닫기는 SWT `SQLSymbolInserter` 규칙이다: 문자열·주석 안이 아니고, 뒤가 공백이나 줄 끝이며, 같은 줄의 다음 글자가 같은 괄호가
  아닐 때 `()`·`[]`를 넣고 커서를 가운데 둔다. 선택이 있으면 괄호로 싸고 선택을 남긴다. 넣은 닫는 괄호 앞에서 같은 닫는 괄호를 치면
  넘어가고, 바로 뒤에서 Backspace를 누르면 둘 다 지운다. 짝 넣기는 실행 취소 한 번에 되돌아간다. 열 선택 중에는 열 선택의 입력이 받는다.

### 결과 배치 (S44)

- 숨기기(Ctrl+R)는 이미 있었다. 새로 Results를 편집기 오른쪽에 놓기와 최대화를 넣었다.
- 놓는 방향은 전역이고 저장한다(`results.beside`). 저장하는 크기는 아래일 때 높이, 옆일 때 폭이다. 사용자가 방향을 바꾸면 반씩 나눈다.
- 최대화는 문서 쪽에 최소 크기(탭 줄 정도)만 남기고, 다시 누르면 전의 크기로 돌린다. 최대화 상태는 저장하지 않는다(끝낼 때는 전의 크기를 저장).
  Window &gt; Reset Window Layout은 아래·기본 높이로 되돌린다.

### 아주 긴 줄 (작업 1232)

한 줄이 아주 긴 글에서 앱이 멈췄다. 줄바꿈 없이 만든 `INSERT`나 JSON, 긴 문자열 값에서 난다. 값 패널에 공백 없는 20만 자 값을 열면 40초 넘게, 쿼리 창에
50만 자 `INSERT` 한 줄을 넣어도 40초 넘게 응답이 없었다. 원인은 RSyntaxTextArea에 있다. 줄바꿈 모드에서 낱말 하나를 나누는 시간과, 한 줄의 토큰 목록을 늘리는
시간이 길이의 제곱으로 는다.

`LongLineTokenMaker`가 토큰을 만드는 클래스를 감싸 이런 줄을 64자 조각으로 화면에 준다. 두 문자로 된 글자, 결합 문자, 이어 붙인 이모지는 조각 사이에서 갈리지 않는다.

| 줄 | 보이는 것 |
|---|---|
| 20만 자까지, 낱말은 1,000자까지 | 전과 같음 |
| 1,000자가 넘는 낱말(문자열, 주석 포함)이 있는 줄 | 색은 같고 그 낱말만 조각으로 나눔 |
| 20만 자가 넘는 줄 | 구문 색 없이 조각으로 나눔 |

- **글은 그대로다.** 토큰은 화면에만 쓴다. 저장, 복사, 찾기, 실행, 문장 나누기, 읽기 전용·위험한 문장 검사, 매개 변수, 자동 완성은 편집기의 글을 모델의 파서로 읽는다.
- **토큰으로 SQL을 읽는 기능은 진짜 토큰을 받는다.** 접기, 개요, 소스 코드로 복사, 서식 없는 복사, 따옴표 자동 넣기, Ctrl+클릭은 `LongLineTokenMaker.getTokens`와
  `getTokenAt`을 쓴다. 줄을 2만 자씩 읽어 만들므로 시간이 길이에 비례한다. 줄 끝에서 열린 문자열과 주석도 같은 방법으로 찾아 다음 줄의 색이 맞다.
- 20만 자가 넘는 줄에는 괄호 짝 표시와 같은 이름 강조가 없다. 그보다 짧은 줄은 긴 낱말이 있어도 다른 이름을 전처럼 강조한다.
- 적용 범위: `SqlTextArea`를 쓰는 곳(쿼리 창, DDL 탭, 스크립트 미리 보기, 실행 확인, Agent의 코드와 확인, 글 비교), 값 패널, 실행 계획 원문.
- 줄 수로 자르거나 앞부분만 보이는 방법은 고르지 않았다. 편집하고 저장하는 글이라 잘린 채 저장될 수 있다.
- 잰 값(쿼리 창, 줄바꿈 켬/끔): 100만 자 `INSERT` 한 줄을 넣는 데 0.14초/0.07초, 가운데에 한 글자를 치는 데 0.4초/0.08초. 상한 바로 아래인 19만 9천 자는 한 글자에 0.3초/0.07초.
  값 패널은 공백 없는 100만 자에 0.4초.
- 남은 것: 이모지나 결합 문자가 많은 긴 줄은 글자 폭을 재는 일(JDK)이 느려 18만 자 줄에서 한 글자에 2.5초가 든다. 줄바꿈 자리에서 이모지가 갈려 상자로 보일 수 있다(라이브러리가 폭만 보고 나눔).

### 긴 글의 접기

줄바꿈과 접기가 모두 켜진 긴 글에서 키 하나에 몇 초씩 걸렸다. RSyntaxTextArea는 배치할 때마다 줄마다 접혀 숨은 줄인지 묻고, 라이브러리의 접기 관리자는 그때마다 모든
접기 범위를 훑는다. 줄 수와 접기 수를 곱한 만큼 걸린다.

`FoldingTextArea`가 `getFoldManager()`를 덮어써 숨은 줄을 한 번 모아 두고 답한다. 글, 접힘, 접기 범위, 문서, 문법 스타일이 바뀌면 다시 모은다. 접기 범위를 만드는 일과
나머지 답은 라이브러리의 관리자가 그대로 한다. 화면, 여백, 캐럿은 모두 `getFoldManager()`로 묻기 때문에 이 한 곳이면 된다.

- 적용 범위: `SqlTextArea`를 쓰는 곳(쿼리 창, DDL 탭, 미리 보기 등)과 값 패널. 실행 계획 원문은 접기를 쓰지 않는다.
- 줄 수가 많으면 접기를 끄는 방법은 고르지 않았다. 긴 스크립트일수록 접기가 필요하다.
- 라이브러리는 숨은 줄의 수를 따로 더해 두는데, 접힌 범위 안의 글이 바뀌면 이 수가 틀어진다. 접힌 곳이 없으면 0으로 답하므로 모두 펴면 맞게 돌아온다.
- 잰 값(줄바꿈 켬): `BEGIN…END` 블록 2,000개(1만 줄)를 넣는 데 5초에서 0.08초, 한 글자를 치는 데 4–8초에서 0.05초. 8,000개(4만 줄)는 0.2초와 0.2초.
  값 패널의 JSON 16만 줄은 여는 데 0.4초, 한 글자에 0.7–0.9초.

### 많은 줄의 실행 취소

모두 바꾸기처럼 여러 줄을 한 번에 바꾼 뒤 실행 취소나 다시 실행을 누르면 바꾼 곳마다 화면을 다시 쟀다. 26.6.0까지 줄바꿈을 켜면 500줄에 3.5초, 꺼도 1만 줄에 6–11초 창이 멈췄다.

- 까닭: 실행 취소는 한 단계 안의 변경을 하나씩 되돌리고, 캐럿은 그때마다 그 자리로 간다. 자리를 찾으려면 글을 배치해야 하는데 줄바꿈을 켜면 모든 줄이다.
- `FoldingTextArea`는 첫 변경만 캐럿이 따라가게 하고, 나머지 동안은 글의 처음에 세워 두었다가 마지막 변경의 자리로 한 번 옮긴다. 캐럿이 서는 자리와 화면이 움직이는 곳은 전과 같다.
  한 단계에 변경이 하나면 전과 똑같이 움직인다. 마지막 자리가 접힌 곳이면 라이브러리의 규칙(내려가면 접힌 곳 다음 줄, 올라가면 앞 줄)을 그대로 따른다.
- 잰 값: 줄바꿈 켬 500줄 0.04초, 1,000줄 0.08초. 끔 1만 줄 0.2초, 3만 줄 0.6초.

## upstream 대비 변경점

- Outline은 SWT처럼 문장 안 구조의 나무다(2026-12-15). 글자 색이 없고, 조인 노드 이름이 `JOIN`이며, 분석은 작업 스레드에서 하고 결과를 문장 글자별로 기억한다.
- Ctrl+클릭한 데이터베이스 개체는 개체 편집기 대신 Object Details(F7과 같은 문서)를 열고, Object Explorer에서도 그 노드를 고른다.
  SWT의 F3(개체 열기)은 SSMS의 Find Next라 넣지 않았다.
- 소스 코드로 복사는 형식별 메뉴로 바로 복사하고, 대화상자는 메뉴 끝의 Options다.
- 결과 탭을 따로 창에 옮기면 되돌릴 수 있다(SWT Detach Tab은 결과 편집기를 열고 되돌리지 못했다). 명령 이름은 쿼리 탭과 같은 Move to New Window다.
  "새 탭에서 실행"(SWT `run.statementNew`) 명령은 없다(제외 X21).
- 괄호 닫기의 기본값은 끔이다(SWT는 켬).

## 확인 (2026-11-08)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`. `python tools/rename/gate.py` → `ALL GATES PASSED`.
- 앱: 빌드 결과물 한 벌을 `CHROMITE_DATA`와 작업 공간을 scratch에 두고 `-nl en`, `-nl ko`로 띄웠다. 입력은 모두 같은 프로세스 안의
  Swing API 호출(EDT)이었고 화면 좌표·전경 창 입력은 쓰지 않았다. Docker 테스트 DB(PostgreSQL 17, SQL Server 2022)에 scratch 개체
  (`p4_ergo` 스키마, `p4_ergo_db` 데이터베이스: 테이블 2개, 한글 열 `이름`, 한글 주석, 함수·프로시저)를 만들고 끝난 뒤 지웠다.
- 접기: PostgreSQL 스크립트에서 블록 주석(2-3), 문장(4-16) 안의 `CASE`(7-10)·괄호(13-16), `DO $$` 문장(20-26) 안의 `BEGIN`(21-25, `END IF` 무시).
  SQL Server 스크립트에서 문장(2-6), `IF EXISTS`(10-19) 안의 `BEGIN`(11-19)·`BEGIN TRY`(13-15)·`BEGIN CATCH`(16-18), `BEGIN TRAN`은 블록 아님.
  모두 접기는 19줄·14줄을 숨기고 모두 펴기는 0줄. 빈 줄·`GO` 문장 경계와 Outline 목록(6개, 5개)이 같고, Outline에서 고르면 그 문장을 선택.
- 마우스 올림: PostgreSQL `employees`(종류 Table, 시스템 열을 뺀 열 4개, 한글 주석), 별칭 `e.salary`(Column, `numeric(12,2) DEFAULT 0`, 열 주석),
  `"이름"`, 함수 `p4_ergo.raise_salary`(매개변수). SQL Server `employees`, `[이름]`, 프로시저 `dbo.raise_salary`.
- Ctrl+클릭: 열·테이블·함수·프로시저는 Object Explorer에서 그 노드를 고름(`postgres.p4_ergo.employees.emp_id` 등). 별칭 `e`·`d`는 FROM의 정의를 선택.
  `avg`는 상태 줄에 "No database object found…"(한국어 "…찾지 못했습니다").
- 제안 설명 창: `p4_ergo.`·`dbo.` 뒤 제안에서 테이블 설명(열, 주석)이 목록 오른쪽 창에 보임.
- 결과 고정: 실행 → 고정 → 다시 실행에서 탭 `[Results] [Pinned 1 (…)]`(한국어 `[결과] [고정 1 (…)]`), 고정 결과는 그대로 남음.
  옆에 놓기(분할 400/800), 최대화(문서 쪽 50px), 되돌리기.
- 글자 도구: 블록 주석 넣기·빼기(선택, 커서 줄), 뒤·앞 공백 다듬기, 자동 줄 바꿈 켜고 끄기, 구분 목록(`('a', 'b', 'c', 'd')`, 12열 줄 바꿈),
  소스 코드 변환(Java, Python, C/C++, Delphi)이 SWT 변환기와 같은 결과. 구분 목록 대화상자(기본 단추 Cancel).
- 밝은·어두운 테마, 영어·한국어 메뉴(Edit &gt; Advanced, View, Query)를 캡처로 확인. 클립보드에 쓰는 "소스 코드로 복사"와 브라우저를 여는
  "웹에서 찾기"는 사용자 PC에 영향이 있어 변환 함수만 확인했다.
- 회귀 테스트는 실행하지 않았다(요청 없음).

## 확인 (2026-12-04, 앱 변경 242)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`.
- 앱 사본(빈 작업 공간)에서 테스트 에이전트로 편집 영역의 `LinkGenerator`(Ctrl+클릭 때 RSyntaxTextArea가 부르는 것)를 직접 실행했다.
  SQL Server 2022, PostgreSQL 17, MariaDB 11.8, MySQL 8.4, Oracle 23ai(1521)에서 임시 개체(`chr_242_*`)로 확인하고 지웠다.

| 경우 | 전 | 후 |
|---|---|---|
| 테이블·뷰·열·프로시저·함수(5개 DB), PostgreSQL 시퀀스 | 트리에서 노드만 고름 | 트리에서 고르고 그 노드의 세부 정보 탭이 열려 앞에 옴(테이블은 속성·열·인덱스… 탭, 열은 속성 탭) |
| 같은 개체를 다시 Ctrl+클릭 | 같음 | 새 탭 없이 열린 세부 정보 탭을 앞으로 |
| 다른 DB 창의 세 부분 이름(SQL Server `chr_242.dbo.chr_242_t`를 master 창에서, PostgreSQL `chr_242.public.…`를 postgres 창에서), MySQL·MariaDB·Oracle의 `chr_242.…` | 노드를 고름 | 세부 정보가 열림. 창의 데이터베이스·스키마는 그대로(master, postgres, mysql, SYSTEM) |
| 별칭 `t`, CTE `c` | 편집기에서 정의를 고름 | 같음(세부 정보 안 열림) |
| 없는 이름 | 상태 줄 "…찾지 못했습니다" | 같음 |
| SQL Server 시퀀스·시노님·인덱스, Oracle 시퀀스·시노님·인덱스, PostgreSQL 인덱스 | "찾지 못했습니다" | 같음(이름 찾기가 이 종류를 찾지 않았음. 2026-12-05 고침, 아래 "확인 (2026-12-05, 앱 변경 246)") |

- 모든 경우 창의 세션에 `USE`·`ALTER SESSION`·`SET search_path`·커밋·롤백이 가지 않았고(쿼리 관리자 기록), 열린 트랜잭션은 없었다.
- 연결 새로 고침 뒤에도 같다. 회귀 테스트는 작성·실행하지 않았다.

## 확인 (2026-12-05, 앱 변경 247·248)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(고치기 전·후 둘 다).
- 고치기 전(`origin/command` c41cf62ddf)과 후의 앱 사본(빈 작업 공간, 150%)에서 테스트 에이전트로 Ctrl+클릭(편집 영역의 `LinkGenerator`), 별도 창 옮기기,
  메인 창 최소화(`Frame.setExtendedState`), Window 메뉴 항목, Database Tasks 실행을 Swing API로 했다. 창의 앞뒤 순서는 앱 JVM 프로세스의 창만
  `EnumWindows`로 읽었다. SQL Server 2022, PostgreSQL 17의 임시 개체(`chr_247` 데이터베이스, `chr_247_t`)로 확인하고 지웠다.

| 경우 | 전 | 후 |
|---|---|---|
| 메인 창 탭의 쿼리 창에서 Ctrl+클릭(새 탭, 열린 탭) | 세부 정보 탭이 앞에, 메인 창 그대로 | 같음(창을 옮기지 않음) |
| 별도 창에서 Ctrl+클릭, 세부 정보 탭이 아직 없음(SQL Server 열, PostgreSQL 테이블·열) | 메인 창이 앞으로 | 같음 |
| 별도 창에서 Ctrl+클릭, 같은 노드의 탭이 이미 열림(SQL Server·PostgreSQL 테이블) | 메인 창 뒤에서 탭만 골라짐, 별도 창이 맨 앞·활성 | 메인 창이 앞으로·활성, 그 탭이 골라짐 |
| 메인 창을 최소화한 채 별도 창에서 Ctrl+클릭(열린 탭) | 메인 창이 최소화된 채로 남음 | 메인 창이 되살아나 앞으로 |
| 메인 창을 최소화한 채 별도 창에서 Ctrl+클릭(새 탭) | 되살아나 앞으로 | 같음 |
| 별도 창 Window 메뉴의 탭 항목 | 메인 창 뒤에서 탭만 골라짐 | 메인 창이 앞으로 |
| 별도 창이 활성일 때 이미 열린 작업 모니터를 다시 엶 | (확인 안 함) | 메인 창이 앞으로 |
| SWT 형식 복사 작업(SQL Server `chr_247_t` → PostgreSQL 새 테이블 `chr_247_copy`, "끝나면 테이블 열기" 켜짐)을 Database Tasks에서 실행 | 성공, 트리에서 `chr_247_copy`만 골라짐 | 성공, 골라지고 그 세부 정보 탭이 열림 |
| `openEntityEditor`(노드 판, 객체 판)를 이미 열린 노드로 | 트리에서만 골라짐 | 열린 세부 정보 탭이 앞으로 |
| `openEntityEditor`에 노드가 없는 객체 | 오류 없이 아무것도 안 함 | 같음 |

- 모든 경우 쿼리 창의 세션(데이터베이스 `chr_247`, 스키마)은 그대로였고 열린 트랜잭션은 없었다. 연결 새로 고침 뒤에도 별도 창의 Ctrl+클릭이 메인 창을 앞으로 가져왔다.
- 두 번째 모니터는 이 PC에서 흉내 내지 못해 확인하지 않았다. 회귀 테스트는 작성·실행하지 않았다.

## 확인 (2026-12-05, 앱 변경 246)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(고치기 전 `origin/command` c41cf62ddf, 고친 뒤 둘 다).
- 앱 사본(빈 작업 공간)에서 테스트 에이전트로 편집 영역의 `ToolTipSupplier`(마우스 올림)와 `LinkGenerator`(Ctrl+클릭)를 직접 불렀다.
  SQL Server 2022, PostgreSQL 17, MariaDB 11.8, MySQL 8.4, Oracle 23ai(1521)에서 임시 개체(`chr_246_*`, Oracle 사용자 `CHR_246`과 공용 시노님
  `CHR_246_PSYN`)로 확인하고 지웠다. 같은 이름 확인용으로 SQL Server·MariaDB·MySQL·Oracle에 뷰와 이름이 같은 인덱스 `chr_246_v`를 두었다.

| 종류 × DB | 전 | 후 |
|---|---|---|
| 테이블·뷰(5개 DB, 한 부분·스키마 한정·SQL Server 세 부분) | 설명, 세부 정보 열림 | 같음 |
| 시퀀스: SQL Server `NEXT VALUE FOR s`/`dbo.s`/`chr_246.dbo.s`, Oracle `s.NEXTVAL`/`chr_246.s.NEXTVAL`, MariaDB `NEXT VALUE FOR s`/`NEXTVAL(chr_246.s)` | 설명 없음, "찾지 못했습니다" | "시퀀스" 설명, 시퀀스 세부 정보 |
| 시퀀스: PostgreSQL(`FROM s`, 세 가지 이름) | 찾음(테이블 캐시) | 같음 |
| 시노님: SQL Server `FROM syn`/`dbo.syn`/`chr_246.dbo.syn`, Oracle 개인 시노님 `syn`/`chr_246.syn` | 설명 없음, "찾지 못했습니다" | "동의어" 설명, 시노님 세부 정보 |
| 인덱스: SQL Server `ALTER INDEX ix ON …`·`WITH (INDEX(ix))`, Oracle `ALTER INDEX ix`·`DROP INDEX chr_246.ix`, PostgreSQL `REINDEX INDEX ix`·`DROP INDEX public.ix`, MariaDB·MySQL `USE INDEX (ix)`·`DROP INDEX ix ON …` | 설명 없음, "찾지 못했습니다" | "인덱스" 설명, 인덱스 세부 정보 |
| 뷰와 같은 이름의 인덱스가 있는 `chr_246_v`(SQL Server 세 부분, MariaDB·MySQL·Oracle 두 부분) | 뷰 | 뷰(바뀌지 않음) |
| Oracle 공용 시노님 `chr_246_psyn`, `dual`, `NVL` | 찾지 못함 | 같음(의도, 위 S35) |
| 없는 이름 | "찾지 못했습니다" | 같음 |

- 질의(쿼리 관리자 기록): 테이블·뷰·루틴에서 찾지 못한 이름을 처음 찾을 때 그 스키마의 시퀀스·시노님·인덱스 목록을 한 번씩 읽는다
  (SQL Server `sys.sequences`·`sys.synonyms`·`sys.indexes`, Oracle `ALL_SEQUENCES`·`ALL_SYNONYMS`·`ALL_INDEXES`). 목록은 모델 캐시에 남아
  그 뒤의 마우스 올림(없는 이름, `getdate`, `NVL` 포함)은 질의를 더 보내지 않았다. Object Explorer에서 그 폴더를 펼쳐 이미 읽었으면 질의가 없다.
  연결을 새로 열지 않고(마우스 올림은 연결된 창에서만), 창의 세션에 `USE`·`ALTER SESSION`·커밋·롤백이 가지 않았으며 열린 트랜잭션은 없었다.
- 연결 새로 고침 뒤(SQL Server, Oracle)와 다시 연결 뒤(SQL Server)에도 시퀀스·시노님·인덱스를 찾았다. 새로 고침은 캐시를 비우므로 처음처럼 한 번 읽는다.
- 회귀 테스트는 작성·실행하지 않았다.

## 확인 (2026-12-05, 앱 변경 252·257)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(고치기 전 `origin/command` 125e0e8012, 고친 뒤).
- 앱 사본(빈 작업 공간, 150%)에서 테스트 에이전트로 편집 영역의 `ToolTipSupplier`(마우스 올림)와 `LinkGenerator`(Ctrl+클릭)를 직접 불렀다.
  창은 연결의 기본 데이터베이스(PostgreSQL `postgres`, SQL Server `master`, MariaDB·MySQL `mysql`, Oracle `SYSTEM`)에 두고 임시 데이터베이스
  `chr_252`(Oracle은 사용자 `CHR_252`)의 테이블을 다른 데이터베이스 이름으로 가리켰다. 열린 세션은 모델의 인스턴스 문맥과 서버의
  `pg_stat_activity`로 확인했다.

| 경우 | 전 | 후 |
|---|---|---|
| PostgreSQL `chr_252.public.chr_252_t` 마우스 올림, `chr_252` 아직 안 엶 | 설명이 뜨고 `chr_252`가 열림(`Main <chr_252>`·`Metadata <chr_252>`) | 설명 없음, `chr_252` 열리지 않음(서버 세션 그대로) |
| 같은 이름 Ctrl+클릭, 아직 안 엶 | 찾음(위 조회가 열어서) | 찾음: 그때 `Main <chr_252>`·`Metadata <chr_252>`가 열리고 테이블 세부 정보 |
| Ctrl+클릭 뒤 같은 이름 위 마우스 올림(앞서 아무것도 없던 자리) | — | 설명이 뜸 |
| 데이터베이스 부분 `chr_252` Ctrl+클릭 | 데이터베이스 세부 정보 | 같음 |
| 다시 연결 뒤(그 데이터베이스의 세션이 닫힘) 마우스 올림 → Ctrl+클릭 | — | 열지 않음 → 열고 찾음 |
| SQL Server `chr_252.dbo.t`, MariaDB·MySQL `chr_252.t`, Oracle `CHR_252.T`(마우스 올림·Ctrl+클릭) | 찾음 | 같음 |
| 257: 없는 이름 Ctrl+클릭 뒤 찾는 이름 Ctrl+클릭(5개 DB) | "…찾지 못했습니다"가 남음 | "준비" |
| 257: 없는 이름 뒤 캐럿 이동·글 고침 | 남음 | 남음(다른 알림과 같은 기존 흐름) |
| 257: 없는 이름 → 실행("쿼리를 실행했습니다.") → 찾는 이름 Ctrl+클릭 | — | 실행 글 그대로 |

- 모든 경우 쿼리 창의 세션(데이터베이스·스키마)은 그대로였고 열린 트랜잭션은 없었다. 쿼리 관리자 기록에 창의 세션으로 간 `USE`·`ALTER SESSION`·
  커밋·롤백은 창을 열 때의 것뿐이었다. 연결 새로 고침 뒤에도 같았다(새로 고침은 연 데이터베이스의 세션을 닫지 않음).
- "모든 데이터베이스 표시"를 끈 PostgreSQL 연결은 앱에서 확인하지 않았다(코드: 목록에 기본 데이터베이스만 있어 `getChild`가 null, 전과 같음).
- 회귀 테스트는 작성·실행하지 않았다.

## 확인 (2026-12-06, 앱 변경 262·263)

- 빌드: 제품 전체 빌드(`-Pproduct-chromite-swing`) → `BUILD SUCCESS`(고치기 전 `origin/command` 415c4c57ac, 고친 뒤).
- 앱 사본(빈 작업 공간)에서 테스트 에이전트로 편집 영역의 `ToolTipSupplier`(마우스 올림)와 `LinkGenerator`(Ctrl+클릭)를 직접 불렀다. 연결은 모두
  "시스템 개체 표시" 꺼짐(기본값)이고, 창은 연결의 기본 데이터베이스(PostgreSQL `postgres`의 `public`, SQL Server `master`, MariaDB·MySQL `mysql`,
  Oracle `SYSTEM`)에 두었다. 비교용 이름은 임시 스키마·데이터베이스 `chr_262`(Oracle은 사용자 `CHR_262`)의 테이블 `chr_262_t`다.

| 경우 | 전 | 후 (Ctrl+클릭 시간) |
|---|---|---|
| PostgreSQL `pg_class` | 마우스 올림 보임, Ctrl+클릭 "찾지 못했습니다" | `pg_catalog.pg_class` 세부 정보 (43ms) |
| SQL Server `sys.objects` | 같음 | `master.sys.objects` 세부 정보 (103ms) |
| MariaDB `information_schema.TABLES` | 같음 | 세부 정보 (58ms) |
| MySQL `information_schema.TABLES` | 같음 | 세부 정보 (57ms) |
| Oracle `sys.dual` | 같음 | `SYS.DUAL` 세부 정보 (30ms, 앞의 마우스 올림 1,396ms가 SYS 목록을 읽음) |
| 부모 폴더 새로 고침 뒤 다시 Ctrl+클릭 (PG·MS·MA·MY·ORA) | — | 시스템 스키마가 트리에서 빠짐 → 다시 찾음 (148·119·163·219·1,067ms) |
| 연결 새로 고침 뒤 다시 Ctrl+클릭 | — | 같음 (124·116·137·164·1,158ms) |
| 비교 이름 `chr_262_t` (5개 DB) | 찾음 | 같음 |
| 없는 이름 `chr_262_nosuch` (5개 DB) | "찾지 못했습니다" | 같음 |

- 원인 확인: 고치기 전 앱에서 PostgreSQL 연결의 "시스템 개체 표시"를 켜면 `pg_class` Ctrl+클릭이 `pg_catalog.pg_class`를 열었다.
- 연결의 "시스템 개체 표시"는 확인 내내 꺼짐 그대로였고, 작업 공간의 `data-sources.json`은 Ctrl+클릭 전후 SHA-256이 같았다(쓰지 않음).
- 쿼리 창의 데이터베이스·스키마는 그대로였고 열린 트랜잭션은 없었다. 쿼리 관리자 기록의 `USE`·`ALTER SESSION`·`SET search_path`는 창을 열 때의
  것뿐이었다. 마우스 올림의 종류 글은 노드를 `addFiltered` 없이 찾아(`SqlObjectNavigation.describe`) 이번 변경과 관계없다.
- 263의 시간은 위 S35 "Oracle에서 없는 이름을 처음 찾으면"에 적었다(고치기 전 앱에서 3,379ms, 이번 변경 뒤 앱에서 다시 잰 첫 마우스 올림은 3,308ms).
- ERD "Object Explorer에서 보기"와 가상 외래 키의 바뀐 동작은 앱에서 확인하지 않았다(코드로만 확인).
- 회귀 테스트는 작성·실행하지 않았다.

## 확인 (2026-12-11, 앱 변경 274)

- 빌드: 제품 전체 빌드(`-Pproduct-chromite-swing`) → `BUILD SUCCESS`(고치기 전 `origin/command` e1abb0abff, 고친 뒤).
- 앱 사본 하나(빈 작업 공간)에서 고치기 전·뒤를 같은 스크립트로 쟀다. 테스트 에이전트가 편집 영역의 `ToolTipSupplier`(마우스 올림)와
  `LinkGenerator`(Ctrl+클릭)를 직접 부르고, 조회 수·시간은 쿼리 관리자 기록이다. 창은 연결의 기본 데이터베이스(PostgreSQL `postgres`의 빈 `public`,
  SQL Server `master`, MariaDB·MySQL `mysql`, Oracle `SYSTEM`)에 두었고, 임시 개체는 `chr_274`(빈 것 `chr_274_empty`, PostgreSQL 인덱스 없는 스키마
  `chr_274_noix`)이다.

| 경우 (조회 수, 쿼리 시간 합) | 전 | 후 |
|---|---|---|
| PostgreSQL 없는 이름 첫 마우스 올림 | 13개 244ms | 9개 143ms |
| PostgreSQL 다른 없는 이름·같은 이름 Ctrl+클릭 (빈 기본 스키마) | 매번 8개 74~96ms | 매번 4개 34~45ms |
| PostgreSQL `chr_274_noix.없는이름` (처음 / 다시) | 9개 / 매번 4개 | 7개 / 매번 2개 |
| PostgreSQL `chr_274.없는이름` (처음 / 다시) | 6개 / 0개 | 6개 / 0개 |
| MariaDB 빈 데이터베이스의 없는 이름 (처음 / 다시) | 20개 677ms / 매번 16개 370~424ms | 12개 367ms / 매번 8개 230~243ms |
| MySQL 빈 데이터베이스의 없는 이름 (처음 / 다시) | 20개 847ms / 매번 16개 716~780ms | 12개 495ms / 매번 8개 354~360ms |
| MariaDB·MySQL·SQL Server 없는 이름 첫 마우스 올림 / 두 번째부터 | 7·7·15개 / 0개 | 같음 / 0개 |
| Oracle 없는 이름 첫 마우스 올림 (263) | 17개, 마우스 올림 3,012ms | 17개, 2,019ms (조회 수 같음, 시간은 DB 쪽 차이) |
| 있는 이름 `chr_274.chr_274_t` (5개 DB) | 찾음 | 찾음 (마우스 올림 92~112ms, Ctrl+클릭 39~58ms) |

| 키워드 색의 이름 | 전 | 후 |
|---|---|---|
| MariaDB·MySQL `FROM user` (창 `mysql`) | 아무 일 없음(조회 0개) | `mysql.user` (MariaDB 뷰, MySQL 테이블), 마우스 올림·Ctrl+클릭 |
| MariaDB·MySQL `` FROM type, event, status, data, `order`, user `` (창 `chr_274`) | 키워드 색인 `type`·`status`·`data`·`user`는 찾지 않음(이 창으로는 재지 않음, 위 `user`와 같은 토큰 규칙) | 모두 `chr_274`의 테이블 |
| 열 `data`, `type`, `level` (5개 DB) | 찾지 못함 | 열 |
| `SELECT`, `FROM`, `AS`, `int4`, `CHAR`, `int`, `NUMBER` | 아무 일 없음 | 같음, 마우스 올림에 메타데이터 조회 0개 |

- 키워드 색 단어의 Ctrl+클릭: 마우스 올림 없이 곧바로 누르면 첫 번은 밑줄이 없고(분석 시작), 두 번째는 찾았다(5개 DB).
- 다른 앱 변경의 경우(한 번씩): 246 PostgreSQL 인덱스 `chr_274_t_pkey`, SQL Server 시퀀스 `chr_274.dbo.chr_274_s`, Oracle 시노님 `chr_274.chr_274_syn` 찾음.
  252 열지 않은 PostgreSQL 데이터베이스 `chr_274_db.public.chr_274_t2`: 마우스 올림은 열지 않고 아무것도 없음, Ctrl+클릭은 열고 찾음.
  257 "찾지 못했습니다" 뒤 찾은 Ctrl+클릭에서 "준비". 262 `pg_class`, `sys.objects`, `sys.dual` Ctrl+클릭이 세부 정보.
- 쿼리 창의 데이터베이스·스키마는 그대로였고 열린 트랜잭션은 없었다. 쿼리 관리자 기록의 `USE`·`ALTER SESSION`·`SET search_path`는 창을 열 때의 것뿐이었다.
- PostgreSQL `now()` 마우스 올림은 전처럼 찾지 못하고(아래 "남긴 것"), 이제 빈 기본 스키마에서 조회 4개(전 8개)를 보낸다.
- 회귀 테스트는 작성·실행하지 않았다.

## 확인 (2026-12-19, 앱 변경 448)

앱 안 시험 에이전트(내 앱 창에만 합성 이벤트, 창을 그려 캡처), 150%, 어두운 테마, 한국어·영어, SQLite 시험 파일(자동 커밋 연결과 수동 커밋 연결).

- 결과 탭 메뉴 이름 바꾸기 │ 새 창으로 이동(영어 Rename… │ Move to New Window). 문장 두 개를 실행하고 Result 1을 옮기면 창 `Result 1 (시각) - SQLQuery1.sql - SQA* - Chromite`,
  12행 그대로, 쿼리 창 Grid에는 Result 2만 남음. 옮기기·되돌리기 동안 QM에 문장 0개.
- 다시 실행: 새 결과 두 개가 쿼리 창 Grid에 나오고 결과 창(저장하지 않은 변경 1개)은 그대로. 지울 결과에 변경이 없어 "버리고 실행" 질문 없음.
- 탭 끌기: 조금 끌면 그대로, 탭 줄 밖으로 끌면 놓은 자리에 창. 결과 창 탭을 자기 창 위에 놓으면 그대로, 쿼리 창 결과 위로 끌면 테두리, 놓으면 마지막 고정 탭으로
  돌아와 변경 1개 그대로. 메뉴의 주 창으로 이동도 같음.
- 변경이 있는 결과 창 닫기: "버리고 닫기 / 취소", 취소는 남고 버리고 닫기는 창과 변경을 지움. 쿼리 창 닫기: 결과 변경 저장 질문(1개), 취소는 모두 남고,
  저장 안 함이면 결과 창도 닫힘. 연결 바꾸기: 버리고 변경 질문, 취소는 남고, 버리고 변경이면 결과 창이 닫히고 창이 새 연결로.
- 수동 커밋: 결과 창에서 고친 행을 저장하면 쿼리 창 상태 줄에 열린 트랜잭션(변경 있음), 다른 연결에서는 바뀌지 않은 값. 그 쿼리 창을 닫아도
  트랜잭션은 연결의 세션에 열린 채(커밋·롤백 없음)이고, 같은 연결의 다른 쿼리 창에서 롤백하면 값 그대로.
- 실행 중에는 새 창으로 이동이 꺼짐. 별도 쿼리 창의 결과도 그 창에서 계단식으로 열리고 끌어 놓기로 돌아옴.

## 남긴 것

- Oracle 공용 시노님은 이름 찾기에서 찾지 않는다(위 S35). 찾으려면 연결의 공용 시노님 목록 전체를 읽어야 해서 이름 하나씩 묻는 조회가 필요하다.
  그래서 Oracle의 한정하지 않은 `dual`, `all_tables`, `NVL`은 마우스 올림·Ctrl+클릭 모두 찾지 못한다(앱 변경 262 확인).
- 앱 변경 262에서 남긴 것(마우스 올림·Ctrl+클릭 모두 찾지 못함):
  - 암묵 스키마의 함수(PostgreSQL `now()`, `pg_sleep`, `pg_backend_pid`): 이름으로 찾는 길이 연결의 공용 스코프(`pg_catalog`)를 보지 않는다.
  - SQL Server의 한정하지 않은 `sys` 객체(`sysobjects`, `sp_who`, `getdate`): 공용 스코프가 `tempdb.dbo`뿐이다.
  - MariaDB·MySQL 소문자 `information_schema.tables`: 이름 비교가 대소문자를 가린다.
  - 데이터 형식(`int4`, `text`).

- Outline의 연결 방언 파서 기반 문장 경계.
- "새 탭에서 실행"(제외 X21).
- 자동완성의 변수·명령 제안, 세부 설정(S34의 나머지).

## 변경 이력

- 2026-11-08 최초 작성: S3, S28, S31, S33, S34, S35, S37, S44 (`chromite/p4-editor-ergonomics`)
- 2026-11-08 결과 고정(S3): 결과 집합마다 탭이 되어 고른 결과 탭 하나를 고정(핀 아이콘, 고정 시각), 새 결과는 고정 탭 앞(앱 변경 #7, `chromite/result-tabs`)
- 2026-11-08 Outline 기본 자리를 새 기본 배치(앱 변경 #12)에 맞춤: Properties 위 대신 Query Library 탭 → Properties 탭 → Chromite Agent 위(`chromite/ui-layout`)
- 2026-11-09 블록 주석 토글의 macOS 키 ⌥⌘/(⇧⌘/는 도움말 메뉴 검색, 앱 변경 #24, `chromite/mac-ui`, [shortcuts.md](shortcuts.md))
- 2026-11-12 결과 고정(S3): 결과 탭이 Grid 안의 자식 탭(Result 1…)이 되어 Grid에서 고른 탭을 고정(앱 변경 #54, `chromite/result-area-2`)
- 2026-11-12 결과 최대화 키를 Ctrl+Shift+T에서 Ctrl+Shift+R(⇧⌘R)로: Ctrl+Shift+T는 닫은 탭 다시 열기(앱 변경 #66, `chromite/small-fixes-r2`, [shortcuts.md](shortcuts.md))
- 2026-11-22 Ctrl+클릭·마우스 올림의 노드: 트리에 없는 목록 객체는 탐색기가 대신 보이는 객체의 노드(`DBSNavigatorObjectProvider`), 항목 형식이 없는 폴더의 객체도 찾음
  (앱 변경 #166, `chromite/nav-list-object`, [shardsphere.md](shardsphere.md) "목록 객체의 탐색기 노드")
- 2026-12-04 Ctrl+클릭한 데이터베이스 개체는 Object Explorer에서 고른 뒤 F7과 같은 길로 Object Details를 엶(같은 노드면 열린 탭). 사용자: "쿼리편집창에서
  객체를 Ctrl한 상탱에서 클릭하면 기존 DBeaver같이 상세 페이지를 표시해 달라". 별칭·CTE·찾지 못함은 그대로(앱 변경 242, `chromite/ctrl-click-details`)
- 2026-12-05 별도 창에서 Ctrl+클릭한 개체의 세부 정보 탭이 이미 열려 있으면 메인 창이 뒤에 남던 것: 열린 탭을 고를 때도 새 탭처럼 메인 창을 앞으로
  (`MainFrame.showDocumentTab`, 같은 자리의 Window 메뉴 탭 항목·다이어그램·테이블 디자이너·작업 모니터·도구 문서도). "별도 창에서 Ctrl+클릭",
  "확인 (2026-12-05, 앱 변경 247·248)" 절(앱 변경 247, `chromite/open-object-details-paths`)
- 2026-12-05 마우스 올림·Ctrl+클릭의 이름 찾기가 시퀀스·시노님·인덱스도 찾음(SQL Server·Oracle·MariaDB·MySQL·PostgreSQL). 테이블·뷰·루틴을 찾지 못했을 때만
  이름이 가리키는 컨테이너의 목록을 봄, Oracle 공용 시노님은 제외(앱 변경 246, `chromite/name-lookup-kinds`, [model-fixes.md](model-fixes.md))
- 2026-12-05 아직 열지 않은 PostgreSQL 데이터베이스의 이름: 마우스 올림은 열지 않고(#445의 시퀀스·시노님·인덱스 조회가 열던 것), Ctrl+클릭은 Object Explorer가
  펼칠 때처럼 그 데이터베이스를 열고 찾음. 성공한 Ctrl+클릭이 앞의 "찾지 못했습니다"를 지움(다른 글이 대신했으면 둠). "아직 열지 않은 데이터베이스의 이름",
  "확인 (2026-12-05, 앱 변경 252·257)" 절(앱 변경 252·257, `chromite/ctrl-click-unopened-db`)
- 2026-12-06 "시스템 개체 표시"가 꺼져 있어도 Ctrl+클릭한 시스템 객체(`pg_class`, `sys.objects`, `information_schema.TABLES`, `SYS.DUAL`)의 노드를 더해
  세부 정보를 엶(설정은 바꾸지 않음). Oracle에서 없는 이름의 첫 찾기 시간(263, 보고 5초 넘음, 측정 약 3.4초)은 이유와 함께 그대로 둠. "시스템 객체", "확인 (2026-12-06,
  앱 변경 262·263)" 절, "남긴 것"(앱 변경 262·263, `chromite/name-lookup-catalog-oracle`)
- 2026-12-11 키워드·자료형 색의 단어(MariaDB·MySQL `user`, 열 `data`·`type`·`level`)도 의미 분석이 이름이라 하면 찾음. 없는 이름의 두 번째 찾기를
  이름이 같으면 하지 않아 PostgreSQL 없는 이름의 조회가 8개에서 4개로. 빈 목록을 다시 읽는 캐시 원인은 "남긴 것". "키워드·자료형 색의 단어",
  "없는 이름의 메타데이터 조회", "확인 (2026-12-11, 앱 변경 274)" 절(앱 변경 274, `chromite/name-lookup-not-found`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 마우스 올림, Ctrl+클릭, `findObjectsByFQN`을 쓰는 자동완성·의미 분석의 이름 찾기
- 2026-12-12 S35 "없는 이름의 메타데이터 조회"의 원인 2를 고침: 모델 캐시가 오류 없이 끝난 빈 목록 읽기도 기억해 빈 스키마에서 없는 이름마다 목록을 다시
  읽지 않음. "남긴 것"에서 그 항목을 지움(앱 변경 323, `chromite/jdbc-cache-empty-read`, [model-fixes.md](model-fixes.md) "성공한 빈 읽기").
  회귀 테스트는 실행하지 않았다.
- 2026-12-15 Outline을 나무로 바꾸고 SWT의 문장 안 구조(SELECT 목록, FROM의 표·조인·하위 쿼리·CTE, 절, DML 대상)를 의미 모델로 보임. 분석은 작업 스레드, 문장 글자별 기억,
  연결 안 된 창은 표준 방언(앱 변경 410, P24, `chromite/port-outline-structure-load-plan`). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 FROM 없는 쿼리에 FROM을 보이지 않음, 방언 구문별 구조/문장만 표와 분석 세션 확인(앱 변경 410, 검토 뒤). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Outline 도구 창.
- 2026-12-15 코드 편집 설정(S45·S31: 따옴표·괄호 닫기, 탭 너비, 탭 대신 공백, 접기 켜기·끄기), 대소문자를 가리지 않는 같은 이름 강조(S35),
  소스 코드로 복사 옵션 대화상자(S37), 결과 탭 이름 바꾸기(S3). "코드 편집 설정", "결과 고정", "블록 주석 토글과 글자 도구" 절
  (앱 변경 412, P09, `chromite/port-editor-small-tools`)
- 2026-12-16 Outline·자동완성의 열 형식을 열이 선언한 그대로, 인자를 쓴 형 변환은 쓴 그대로(결함 418, `chromite/outline-column-type-length`,
  모델 `SQLQueryExprType`·`SQLQuerySemanticUtils`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Outline, 자동완성의 형식 칸, 의미 분석 오류 글.
- 2026-12-19 결과 탭을 따로 창으로(S3, P44, 결정 D31): 결과 탭 메뉴·끌기로 옮기고 결과 창 탭 메뉴·끌어 놓기로 되돌림, 따로 창의 결과는 고정 결과, 닫기 규칙과
  질문은 고정 탭·쿼리 창과 같음. "결과 탭을 따로 창으로", "확인 (2026-12-19, 앱 변경 448)" 절(앱 변경 448, `chromite/port-detach-result-tab`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 고정, 결과 탭 이름 바꾸기, 쿼리 창 닫기·연결 바꾸기의 결과 저장 질문, 문서 탭 끌기.
- 2026-12-19 결과 탭 이름 바꾸기의 메뉴 이름을 앱에 보이는 Rename…(한국어 이름 바꾸기, `DocumentTabMessages.tab_rename`)으로 고침. Rename Tab은 SWT의 이름이다
  (앱 변경 461, 문서만).
- 2026-12-29 작업 1232(`chromite/task-1232-long-lines`): 아주 긴 줄에서 앱이 멈추지 않음(`LongLineTokenMaker`). "아주 긴 줄" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창과 미리 보기의 구문 색, 접기와 개요, 서식 없는 복사, Ctrl+클릭, 값 패널, 실행 계획 원문.
- 2026-12-29 작업 1276(`chromite/task-1276-fold-lines`): 줄바꿈을 켠 긴 글에서 접기 때문에 느려지지 않음(`FoldingTextArea`). "긴 글의 접기" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창·미리 보기·값 패널의 접기와 펴기, 줄바꿈, 줄 번호, 캐럿 이동.
- 2026-12-30 작업 1341(`chromite/task-1341-outline-type`): 연결하지 않은 창의 개요에서 식에 쓴 `i.*`의 표시가 앱을 시작할 때마다 바뀌지 않음. "Outline (S28)" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 개요, 자동완성의 설명, 의미 분석의 오류 글.
- 2027-01-02 작업 1394(`chromite/task-1394-occurrence-limit`): 한 줄에 200개를 넘게 있는 이름은 강조하지 않아 창이 멈추지 않음. "같은 이름 강조" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창, DDL 탭과 그 밖의 SQL 편집기의 같은 이름 강조.
- 2027-01-02 작업 1397(`chromite/task-1397-undo-wrap`): 여러 줄을 한 번에 바꾼 뒤의 실행 취소와 다시 실행이 창을 멈추지 않음(`FoldingTextArea`). "많은 줄의 실행 취소" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창·DDL 탭·값 패널의 실행 취소와 다시 실행, 그 뒤의 캐럿 자리.
