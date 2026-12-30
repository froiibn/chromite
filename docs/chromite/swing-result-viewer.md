# Swing 결과 뷰어 (값 패널, 정렬·필터, 페이지, 레코드 보기)

## 목적

DBeaver SWT 결과 뷰어(`com.seizia.chromite.ui.editors.data`의 `ResultSetViewer`, 패널, 값 보기)의 주요 기능을 Swing 결과 그리드
([swing-frontend.md](swing-frontend.md) C·G단계의 `ResultSetGrid`)에 옮긴다. 우선순위는 다음과 같다.

1. 값 패널: 고른 칸의 값을 표 옆에서 크게 보기(줄 바꿈 글자, JSON·XML 정리, 이진 이미지 미리 보기, 16진수), 편집할 수 있는 표에서는 고치기
2. 정렬·필터: 머리글의 정렬 아이콘을 눌러 정렬(서버 또는 표 안), 칸 값으로 거르기. WHERE 필터 줄과 기록은 2026-11-07 열 머리글 필터로 바뀜([swing-grid-column-filters.md](swing-grid-column-filters.md))
3. 다음 페이지: 끝까지 내리면 더 읽기, 모두 읽기, 읽은 행 수 표시
4. 레코드 보기: 한 행을 세로로
5. 표 편의 기능: 열 너비 맞춤, 복사 형식(CSV·TSV·SQL IN·Markdown), 선택 집계, NULL 표시, 날짜·숫자 형식

## 구조

모든 클래스는 `com.seizia.chromite.ui.swing` 번들(패키지 같음)에 있다. 새 번들·새 의존은 없다(JSON 정리에 쓰는 Gson은
`com.seizia.chromite.model` → `org.jkiss.utils`가 다시 내보내는 `com.google.gson`이다).

```
QueryResultsView (결과 창, 결과마다 하나씩 쌓음)
 └ ResultSetViewerPanel (결과 하나, SWT ResultSetViewer에 해당)
    ├ JSplitPane
    │  ├ CardLayout: ResultSetGrid (C·G단계 표, 머리글은 ResultSetHeaderRenderer) | ResultSetRecordView (레코드 보기)
    │  │             | ResultSetChartView (차트) | ResultSetSpatialView (공간, 2026-11-08 swing-result-charts-spatial.md)
    │  └ ResultSetValuePanel  값 패널 (F7)
    └ 상태 줄                   읽은 행 수, Fetch next / Fetch all, 필터 요약 | 선택 집계(ResultSetAggregates), 값 패널·레코드 단추
   (머리글 깔때기 → ResultSetColumnFilterPopup, 2026-11-07 swing-grid-column-filters.md)
```

| 클래스 | 새/변경 | 역할 |
|---|---|---|
| `ResultSetViewerPanel` | 새 | 표를 감싸고 정렬·필터·페이지·패널·상태 줄을 가진다. 행이 바뀌면 새 `ResultSetGrid`를 만들어 바꿔 끼운다 |
| `ResultSetSource` | 새 | 결과를 어디서 읽었는지(데이터 컨테이너, 실행 문맥, 한 번에 읽는 행 수, 다시 읽을 수 없는 이유)와 값 패널용 칸 값 |
| `ResultSetCellContent` | 새 | 칸 하나의 LOB 내용. 메모리에 있는 내용은 바로, 없는 LOB는 값 패널이 처음 볼 때 백그라운드에서 읽음 |
| `ResultSetValuePanel` | 새 | 값 패널(Auto/Text/JSON/XML/Image/Hex, 줄 바꿈, Apply/Revert) |
| `ResultSetFilterBar` | 삭제(2026-11-07) | 필터 줄과 기록. 열 머리글 필터로 바꿈([swing-grid-column-filters.md](swing-grid-column-filters.md)) |
| `ResultSetRecordView` | 새 | 레코드 보기(열 이름 · 자료형 · 값, 이전·다음 행, 고치기) |
| `ResultSetAggregates` | 새 | 고른 칸 집계(개수, 합계, 평균, 최솟값, 최댓값) |
| `ResultSetCopyFormats` | 새 | "Copy As" 메뉴(CSV, TSV, Markdown 표, SQL IN 목록) |
| `ResultSetColumnFit` | 새 | 열 너비를 내용에 맞추기 |
| `ResultSetGridReceiver` | 변경 | 칸 값(원래 값, LOB 내용)과 `ResultSetSource`를 함께 넘김, 다음 페이지용 수신기(`forNextSegment`) |
| `ResultSetGrid` | 변경(작은 연결점) | `Fetched`에 `source` 추가, `getTable()`, `setCellText()` |
| `QueryResultsView` | 변경(작은 연결점) | 결과마다 `ResultSetViewerPanel`로 감쌈, 지울 때 `dispose()`(남긴 LOB 값 놓기), 결과를 쌓을 때의 최소 높이 140 → 220px(필터 줄·상태 줄 몫) |

## 설계 결정과 이유

### 표를 고치지 않고 감싼 이유

`ResultSetGrid`는 Job 스레드에서 표시 문자열을 미리 만들어 받는 구조(C단계)와 편집 모델(G단계)을 갖고 있고, 다른 작업과 함께 고치는 파일이다.
행을 다시 정렬하거나 다음 페이지를 붙이려고 표 안의 데이터 구조를 바꾸면 변경이 커진다. 그래서 표는 그대로 두고, 행이 바뀌면
바뀐 행으로 `Fetched`를 새로 만들어 새 표를 끼운다(열 너비, 스크롤 위치, 선택은 이어받음). 표에 더한 것은 표 접근(`getTable`)과
글자로 칸 값 바꾸기(`setCellText`, 셀 편집기와 같은 값 처리기 호출) 둘뿐이다. 오른쪽 클릭 메뉴 항목은 표의 메뉴에 밖에서 더한다.

편집할 수 있는 결과를 다시 만들 때는 저장하지 않은 변경이 없어야 한다(SWT `checkForChanges`와 같은 조건). 그때 편집 모델의 행(저장된 값, 저장 뒤 다시 읽은 값,
추가·삭제가 반영된 행)으로 새 편집 모델을 만든다.

### 값 패널

SWT: `ValueViewerPanel`(panel/valueviewer/ValueViewerPanel.java:60), `ContentPanelEditor`(data/editors/ContentPanelEditor.java:68).

- **보기 방식:** Auto, Text, JSON, XML, Image, Hex. Auto는 LOB의 내용 형식(`DBDContent.getContentType`, 예: PostgreSQL json은 `application/json`)과
  글자 모양으로 고른다. 이진 값은 이미지로 읽히면(JDK `ImageIO`: PNG, JPEG, GIF, BMP, TIFF) Image, 아니면 Hex다. 글자는 JSON이나 XML로 읽히면 그 보기, 아니면 Text다.
- **JSON:** Gson으로 다시 들여쓴다. 숫자는 원래 글자 그대로 남고(Gson의 지연 숫자), `<`, `&` 같은 글자를 `<`로 바꾸지 않게 HTML 이스케이프를 끈다.
  엄격 모드로 읽어 JSON이 아니면 원래 글자와 이유("not valid JSON: …")를 보인다.
- **XML:** JDK 파서와 변환기로 들여쓴다. DTD·외부 엔터티·XInclude를 막는다(XXE). SQL Server `xml` 열처럼 뿌리 요소가 여럿인 조각은 감싸서 읽고 자식마다 쓴다.
- **이미지:** 처음에는 칸 크기에 맞게 줄여 가운데에 그린다(늘리지는 않음). 아래 줄에 크기(바이트)와 가로×세로.
  이미지가 보일 때 머리 줄에 축소·비율·확대·맞추기 단추가 나온다(계획·ER 다이어그램의 확대 단추와 같은 아이콘). 비율 단추를 누르면 실제 크기(100%)다.
  Ctrl+휠, Ctrl+= / Ctrl+- / Ctrl+0도 같다(이미지를 한 번 누르면 키를 받음). 5%~800%를 1.2배씩 바꾸고, 마우스(휠) 또는 보이는 곳 가운데 아래의 점이 제자리에 있게
  스크롤한다. 칸보다 작으면 가운데, 크면 스크롤한다. 1배보다 크면 가장 가까운 픽셀로 그린다(확대한 픽셀이 흐려지지 않게). 맞추기 상태에서는 패널 크기가 바뀌면 다시 맞춘다.
  이미지일 때 줄 바꿈 확인란은 숨는다. SWT `ImageViewer`의 확대·축소·맞추기·원래 크기와 같다(회전 단추는 SWT에서도 동작이 비어 있었다).
  좁은 패널에서는 단추가 머리 줄의 제목(열 이름과 형식)을 "…"로 줄인다. 제목의 도구 설명이 전체 글이다(다른 잘린 글처럼).
  약 240 px(논리 폭)보다 좁으면 제목 칸이 남지 않는다.
- **커서:** 커서 칸은 그 행들을 탭으로 나눈 글자(머리글 포함, NULL은 `NULL`)로, 아래 줄에 행 수를 보인다([swing-value-editors.md](swing-value-editors.md) "커서 보기").
  PostgreSQL `refcursor` 칸은 행 대신 행을 읽는 `FETCH ALL` 문장을 보인다([swing-value-editors.md](swing-value-editors.md) "PostgreSQL 커서").
- **Hex:** 오프셋, 16바이트, ASCII 덤프. 256 KiB까지 보인다.
- **스레드:** LOB 읽기, JSON·XML 정리, 이미지 디코딩, 16진수 덤프는 모두 백그라운드 Job(`AbstractJob`)에서 한다. 칸을 빨리 옮기면 마지막 요청의 결과만 보인다.
- **LOB 값 남기기(`ResultSetCellContent`):** 지금까지 수신기는 LOB 값 객체를 표시 문자열로 바꾼 뒤 바로 놓아 주었다. 값 패널은 내용 전체가 필요하므로
  - 드라이버가 이미 바이트·문자열로 준 내용(`DBDContentCached`: PostgreSQL bytea·json·jsonb, SQL Server varbinary·image, MariaDB BLOB·JSON)은 그 배열·문자열만 남기고 값 객체는 지금처럼 놓아 준다(추가 읽기 없음).
  - 메모리에 없는 LOB(BLOB·CLOB 로케이터, SQLXML)는 SWT 결과 모델처럼 값 객체를 남겨 두었다가 값 패널이 처음 보여 줄 때 `DBDContent.getContents`로 읽는다.
    1,000,000바이트(SWT 기본 `content.cache.maxsize`)까지 읽고 넘으면 "showing the first …"로 알린다. 결과를 지우거나 다시 읽을 때 놓아 준다.
- **편집:** 표가 편집할 수 있는 칸이고 글자 값이면 패널에서 고친 뒤 Apply(Ctrl+Enter)로 표에 넣는다. 값은 셀 편집기처럼 열의 값 처리기가 만들고(`ResultSetGrid.setCellText`),
  틀린 값이면 아래 줄에 빨간 글자로 이유를 쓴다. 저장은 표의 저장(Ctrl+S, Save)이다. 2026-11-08부터 글자 LOB(JSON·XML·CLOB)도 패널에서 고치고(JSON·XML 정리·검사),
  LOB는 파일에서 불러오기·파일로 저장을 한다([swing-grid-editing.md](swing-grid-editing.md) "LOB 편집과 파일").
- **글꼴과 색:** 구문 색은 SQL 편집기 테마 파일(`SqlEditorLight/Dark.xml`), 글꼴은 Messages·오류 상세와 같은 코드 글꼴 `monospaced.font`
  ([design-spec.md](design-spec.md) `font.code`)다. SQL 편집기 글꼴(`EditorFont`, Options에서 바꿈)은 따르지 않는다.
- **열고 닫기:** F7, 상태 줄 오른쪽 "Value" 단추(2026-11-07 전에는 필터 줄 오른쪽), 오른쪽 클릭 "Value Panel". 연 상태는 이 실행 동안 다음 결과에도 이어진다.
  값 전체를 보이지 않는 LOB 칸은 링크로 그려지고, 칸 글자를 누르거나 두 번 누르거나 F2를 누르면 패널이 열린다(2026-11-22, 아래 "긴 LOB 칸").

### 정렬과 필터

SWT: `ResultSetViewer.toggleSortOrder`(ResultSetViewer.java:2700), `reorderLocally`(:2768), `ResultSetModel.resetOrderingImpl`(ResultSetModel.java:1170),
`ResultSetModel.createDataFilter`(:183), `ResultSetFilterPanel.setCustomDataFilter`(ResultSetFilterPanel.java:618), `addFiltersHistory`(:651),
`ResultSetViewer.fillFiltersMenu`(:3893), `FilterByAttributeAction.run`(:42).

- **정렬 순서:** 머리글의 정렬 아이콘을 누르면 오름차순 → 내림차순 → 정렬 없음(2026-11-08 전에는 이름 자리를 눌러도 정렬했고, 지금 이름 자리는 열 선택이다). Ctrl을 누른 채 누르면 다른 열의 정렬을 두고 이 열을 더한다(여러 열 정렬).
  SWT는 그냥 눌러도 열을 더하지만, Swing은 한 열 정렬을 기본으로 했다(다른 데이터베이스 도구에서 흔한 방식). 머리글 오른쪽 클릭에 Sort Ascending / Sort Descending / Clear Sorting.
  정렬 상태는 2026-11-07부터 머리글 오른쪽 끝의 정렬 아이콘(정렬 없음: 흐린 ⇅, 정렬: 강조색 화살표)이 보이고, 그 아이콘을 눌러도 같은 순서로 바뀐다
  (전에는 Look and Feel의 정렬 화살표 `Table.ascendingSortIcon`/`descendingSortIcon`, [swing-grid-column-filters.md](swing-grid-column-filters.md)).
- **서버 또는 표 안:** SWT 설정 `resultset.order.mode`(`OrderingStrategy`)를 그대로 따른다. SMART(기본)는 아직 읽지 않은 행이 있으면 서버, 다 읽었으면 표 안,
  CLIENT_SIDE는 항상 표 안, SERVER_SIDE는 항상 서버다. DB가 결과 정렬을 지원하지 않거나(`supportsResultSetOrdering`) 쿼리를 다시 읽을 수 없으면 표 안에서 정렬한다.
  서버 정렬은 `DBDDataFilter`의 열 정렬로 쿼리를 다시 읽는다(방언의 `addFiltersToQuery`가 ORDER BY를 넣음). SWT의 서버 정렬 확인 대화상자는 띄우지 않는다.
  2026-11-08부터 서버 정렬은 쿼리의 ORDER BY를 바꾸고(TOP·LIMIT처럼 ORDER BY가 행을 고르면 감싸서 정렬), 상태 줄에 "정렬: 열 ↓ ✕"와 쿼리 순서로 되돌리기가 있다
  ([swing-grid-column-filters.md](swing-grid-column-filters.md) "정렬과 쿼리의 ORDER BY").
- **표 안 정렬:** SWT처럼 먼저 읽은 순서로 되돌린 뒤 정렬 열마다 값 처리기의 비교기, 둘 다 문자열이면 대소문자 무시, 그 밖에는 `DBUtils.compareDataValues`(NULL은 뒤)로 비교한다.
  SWT는 모든 열에 누른 열의 비교기를 쓰지만 Swing은 열마다 그 열의 비교기를 쓴다. LOB처럼 표시 문자열만 아는 칸은 표시 문자열로 비교한다.
- **열 필터(2026-11-07, 필터 줄 대신):** 머리글의 깔때기로 열마다 값 목록(서버에서 읽은 서로 다른 값과 행 수)이나 조건(=, ≠, 포함, >, 범위, IS NULL 등)을 건다.
  필터는 열 조건(`DBDAttributeConstraint`)으로 쿼리를 다시 읽는다. 지금 조건은 상태 줄 요약의 도구 설명(`SQLUtils.appendConditionString`)으로 보인다.
  자세한 것은 [swing-grid-column-filters.md](swing-grid-column-filters.md). 예전 WHERE 필터 줄(`setWhere`, 쿼리별 기록 20개)은 없앴다.
- **칸 값으로 거르기:** 오른쪽 클릭 "Filter by Value"에 SWT 필터 메뉴처럼 고른 칸의 값으로 `=`, `<>`, `>`, `<`와 `IS NULL`, `IS NOT NULL`(열의 값 처리기가 지원하는 연산자만),
  그 열의 필터 지우기가 있다. 열 조건(`DBDAttributeConstraint`의 연산자와 값)으로 넣으므로 별칭 열도 방언이 맞는 이름으로 바꾼다. LOB 칸 값으로는 거르지 않는다.
  "Clear Filter"는 모든 조건을 지운다.
- **다시 읽을 수 있는 결과:** 컨테이너가 `FEATURE_DATA_FILTER`를 지원하고 쿼리가 SELECT 하나(`SQLQuery.getType() == SELECT`, `isModifying()` 거짓)일 때만
  필터·서버 정렬·다음 페이지를 한다(`ResultSetSource.getRequeryBlocker`). SWT는 쿼리를 다시 실행하기 전에 데이터가 바뀌는 쿼리인지 묻지만(`verifyQuerySafety`, :4463),
  Swing의 프로시저 호출은 다시 실행하면 다른 문장까지 실행되고 두 번째 이후 결과 집합은 `readData`로 다시 얻을 수 없으므로 막는다. GO 배치·선택한 여러 문장의
  결과는 그 결과를 만든 SELECT만 다시 읽고, 그 문장을 정할 수 없으면 막는다(이유 "this result can't be read again without running the whole batch again",
  [sql-batch-reread.md](sql-batch-reread.md)).
  막힌 결과는 머리글의 깔때기가 흐려지고(2026-11-07 전에는 필터 줄이 꺼짐) 도구 설명에 이유("not a single SELECT query")가 보인다. 정렬은 표 안에서 된다.
- **저장하지 않은 변경:** 정렬·필터 전에 "변경을 버릴까요?"를 묻는다(SWT `checkForChanges`). 저장 중에는 하지 않는다.
- **다시 읽기:** 백그라운드 `DataSourceJob`에서 `DBSDataContainer.readData(…, FLAG_REFRESH, …)`로 한다. `FLAG_REFRESH`는 쿼리 매개변수를 다시 묻지 않고 지난 값을 쓰게 한다.
  실패하면 상태 줄에 "Read failed: …", Messages에 오류를 쓰고 표는 그대로 둔다.

### 다음 페이지

SWT: `ResultSetViewer.readNextSegment`(:4422), `readAllData`(:4471), `ResultSetDataReceiver`의 `nextSegmentRead`.

- 한 번에 읽는 행 수는 처음 실행에서 엔진이 쓴 최대 행 수(연결 설정 `resultset.maxrows`, 기본 200)다. 받은 행이 그 수에 닿으면 "200 rows fetched — more available"로 보이고
  상태 줄에 "Fetch next 200", "Fetch all" 링크가 나온다.
- 표를 끝까지 내리면(SWT 설정 `resultset.autofetch.next.segment`, 기본 켬) 다음 행을 읽는다. 같은 쿼리를 지금 행 수를 오프셋으로, 최대 행 수만큼 `readData`로 읽는다
  (오프셋·행 수는 모델 계층 `DBUtils.makeStatement`가 방언의 행 제한 변환이나 JDBC 행 건너뛰기로 처리).
- 다음 페이지 수신기(`ResultSetGridReceiver.forNextSegment`)는 첫 결과의 열 바인딩을 그대로 쓰고 테이블 메타데이터에 다시 묶지 않는다(SWT와 같음). 열 수가 다르면 오류로 멈춘다.
- 편집할 수 있는 결과에 저장하지 않은 변경이 있으면 자동 읽기는 건너뛰고 상태 줄에 "Save or cancel the changes to fetch more rows."를 쓴다. 링크로 읽을 때는 같은 이유를 알린다.
- "Fetch all"은 확인한 뒤 나머지를 모두 읽는다(SWT `CONFIRM_RS_FETCH_ALL`과 같은 확인).
- 표 안에서 정렬한 상태면 붙인 뒤 같은 정렬을 다시 적용한다.
- 다시 읽거나(필터, 서버 정렬) 다음 행을 붙이면 뷰어가 `ResultSetGrid.Host.rowsChanged()`로 알리고, 쿼리 창이 쿼리 상태 줄의 행 수를
  모든 결과 표에 지금 보이는 행의 합(`QueryResultsView.getRowCount()`)으로 바꾼다. 처음에는 실행 때 받은 행 수만 세어 필터·다음 페이지 뒤에도 그대로였다.
  실행 중에는 실행이 세는 값을 그대로 쓴다.

### 다시 읽는 동안의 표시 (2026-12-04, 앱 변경 #243)

**사용자(2026-12-03, Oracle):** "쿼리를 실행한 후 최초에는 200개만 조회가 되었는데, 전체 데이터 조회를 누르면 조회 표시가 제대로 안나오는 현상을
수정해야 한다", "뭐가됐든 조회를 한다면 최초 조회와 같이 현재 조회중이라는걸 사용자가 인지해야 한다".

**첫 실행이 보이는 것(코드 기준, `SqlEditorPanel`):** 상태 표시줄 상태 칸의 회전 스피너와 "실행 중 · 00:00:03"(`showRunState`, 250ms마다),
실행 중에는 숨긴 경과 시간 칸(끝나면 전체 시간), 쿼리 창 탭의 스피너(`getTabIcon`), Stop 켬·실행 꺼짐(`canCancel`, `canExecute`),
DB 선택·실행 계획·연결 바꾸기·커밋 방식 꺼짐. 끝나면 "쿼리를 실행했습니다." / "쿼리가 완료되었지만 오류가 있습니다." / "쿼리가 취소되었습니다."와 시간.

**근본 원인:** 결과 뷰어의 다시 읽기(`ResultSetViewerPanel.startRead`: 다음 행·모두 가져오기·필터·서버 정렬·외래 키 따라가기)와 행 수 세기
(`countRows`)는 뷰어가 직접 `DataSourceJob`을 예약하고 뷰어 안의 `reading`/`counting` 값만 바꿨다. 쿼리 창의 실행 중 표시는 모두 F5 실행
객체(`SqlEditorPanel.execution`)에만 묶여 있었고, 뷰어가 창에 읽기를 알릴 길(`ResultSetGrid.Host`)이 없었다. 그래서 읽는 동안 바뀌는 것은 결과 아래
작은 "읽는 중" 글자뿐이었고, 상태 표시줄은 앞 실행의 "쿼리를 실행했습니다."와 그 시간에 머물렀으며, Stop은 꺼져 있어 오래 걸리는 모두 가져오기를
멈출 수 없었고, 실행은 켜져 있었다. 같은 원인이 모든 DB와 위의 모든 읽기에 있었다(Oracle·SQL Server는 100,000행에 11~24초 걸려 눈에 띔).

**고침(Swing 번들 하나, 모델 변경 없음):**

- `ResultSetGrid.Host`에 `readStarted(job, text)`·`readFinished(job, failed, canceled)`. 뷰어는 읽기·세기 Job을 예약할 때(`scheduleRead`) 알리고,
  끝날 때 알린다. 끝은 Job의 done 이벤트로 받는다: Stop이 Job이 돌기 전에 취소하면 `run`이 오지 않기 때문이다.
  `QueryResultsView`가 쿼리 창(`Listener.resultReadStarted/Finished`)에 넘긴다. 참조 패널 안 뷰어의 다시 읽기도 같은 호스트라 같다.
- 쿼리 창(`SqlEditorPanel`)은 읽기를 실행처럼 보인다: `resultReads`(읽는 Job과 시작 시각), `isSessionBusy()`(실행 또는 읽기).
  상태 칸은 첫 실행의 "연결하는 중 · 00:00:01"과 같은 꼴로 "읽는 중 · 00:00:05"(행 수 세기는 "세는 중", Stop 뒤에는 "취소하는 중"),
  경과 시간 칸은 숨김, 탭 스피너, Stop 켬, 실행·실행 계획·DB 선택·연결 바꾸기·커밋 방식 꺼짐. 끝나면 실행이 끝날 때와 같은 상태 문구와 읽기에 걸린 시간.
  새 문구는 없다(기존 `editor_common_reading`, `gridnav_counting`, `editor_sql_*`).
- Stop(`cancel`)은 실행과 함께 읽기 Job도 취소한다(엔진처럼 실행 중인 문장 취소). 취소한 읽기는 행의 일부만 읽었을 수 있다(JDBC 가져오기 루프는
  취소되면 오류 없이 멈춘다, `SQLQueryDataContainer`). 그래서 보이지 않고 표는 읽기 전 행과 "더 있음"을 그대로 두며, 뷰어 상태 줄과 상태 표시줄은
  "쿼리가 취소되었습니다.", Messages는 실행 취소와 같은 "사용자가 쿼리를 취소했습니다."를 쓴다. 보이지 않은 행(취소·실패)의 LOB 칸 값은 놓아 준다.
- 실행 중에 다른 결과의 읽기를 시작하면(다중 문장 실행 중 첫 결과의 모두 가져오기) 실행 표시가 앞서고, 실행이 끝난 뒤 읽기가 남아 있으면 이어서 읽기로 보인다.
- 실행 중 결과에서 읽기를 막지는 않았다(전과 같음, 아래 "하지 않은 것").

**하지 않은 것:** 참조 패널이 고른 행마다 스스로 읽는 것(`ResultSetReferencesPanel`의 "Read references")은 창의 실행 표시에 넣지 않았다.
패널 안에 "읽는 중" 문구가 따로 있고, 표에서 행을 고를 때마다 창 전체가 실행 중이 되어 실행이 꺼지면 방해가 된다(결정). 관계 목록 읽기(메타데이터)도 넣지 않았다.

**전·후(2026-12-04, 한 앱 사본, 시험 에이전트로 뷰어의 실제 메서드를 불러 0.15초마다 상태를 기록):**

| 경우 | DB | 전 | 후 |
|---|---|---|---|
| 모두 가져오기 100,000행(좁은 행) | Oracle 1521 | 11.7초 동안 상태 "쿼리를 실행했습니다." 00:00:03.374, 탭 아이콘 그대로, Stop 꺼짐, 실행 켜짐, 뷰어 "읽는 중"만 | 스피너 "읽는 중 · 00:00:00"→"· 00:00:11", 경과 칸 숨김, 탭 스피너, Stop 켬, 실행 꺼짐 → 끝에 "쿼리를 실행했습니다." 00:00:11.915, 100,000행 |
| 모두 가져오기 중 Stop(1.5초) | Oracle | Stop 꺼져 누를 수 없음, 끝까지 읽음 | 0.15초 안에 "쿼리가 취소되었습니다." 00:00:01.496, 표 200행·"더 있음" 유지, Messages "사용자가 쿼리를 취소했습니다." 다시 모두 가져오기 → 100,000행 |
| 다음 200행 ×2, 넓은 행(31열) | Oracle | 상태 칸 그대로 | "읽는 중" 스피너 → 400, 600행, 경과 00:00:00.201 |
| 행 수 세기, 서버 정렬 | Oracle | 상태 칸 그대로 | "세는 중"·"읽는 중" 스피너 → "전체 20,000행 중 600행 읽음", 정렬 뒤 200행 |
| 모두 가져오기 100,000행 | SQL Server | 23.7초 동안 그대로 | 24초 동안 "읽는 중" 스피너, 끝에 00:00:24.153 |
| `GO` 배치 결과 2(20,000행, 31열), 결과를 편집기 옆에 | SQL Server | 그대로 | 스피너 5초 → 20,000행. 결과 1의 세기·다음 행도 표시 |
| 실행 중(2/3 `WAITFOR`) 결과 1 모두 가져오기 | SQL Server | (확인 안 함) | "실행 중 2/3"·"3/3" 유지 → 실행 끝난 뒤 "읽는 중 · 00:00:17"로 이어짐 → 끝에 00:00:42.620 |
| 모두 가져오기 100,000행, 다음 행, 세기 | PostgreSQL, MariaDB, MySQL 8.4 | 그대로(읽기 0.4초) | 시작 순간 스피너 "읽는 중"/"세는 중", 끝에 읽기 시간 |
| 다음 행이 실패(표를 지운 뒤) | PostgreSQL | (확인 안 함) | 스피너 → "쿼리가 완료되었지만 오류가 있습니다.", 뷰어 "읽기 실패: … 42P01 …", Messages에 오류, 표 200행 유지 |

전·후 모두 같은 것: 표 행 수·행 번호(마지막 100,000)·세로 스크롤 범위(2,400,000), 상태 표시줄 행 수, "더 있음"과 링크, 열 너비, Text 탭(20,000행 한도 문구),
첫 200행과 다시 실행.

### 레코드 보기

SWT: 결과 뷰어의 레코드 모드(`ResultSetViewer.toggleMode`).

- 상태 줄 오른쪽 "Record" 단추(2026-11-07 전에는 필터 줄 오른쪽)나 오른쪽 클릭 "Record"로 바꾼다. 표의 선택 행을 "Column | Type | Value"로 보여 주고 ◀ ▶(Alt+←/→)로 행을 옮긴다(표의 선택도 옮겨 돌아와도 같은 행).
- 편집할 수 있는 결과는 값 칸을 두 번 누르거나 F2로 고친다(표의 셀 편집기와 같은 값 처리기, 틀린 값은 빨간 테두리와 ◀ ▶ 오른쪽의 이유. 이유는 남은 폭에서 "…"로 줄고 전체 글은 도구 설명이다. 이유는 편집기가 열려 있는 동안만 보이고 Esc나 포커스 이동으로 편집이 끝나면 지운다). 바뀐 칸은 표처럼 노란 바탕이고, Ctrl+S가 표의 변경을 저장한다.
  편집 글자에 줄바꿈이 있는 값은 표처럼 두 번 누르기·F2가 값 패널을 연다([swing-grid-editing.md](swing-grid-editing.md) "줄바꿈이 있는 값").
- 값 칸의 글자는 표의 칸과 같은 한 줄 글자다(`ResultSetDisplayOptions.toCellText`, 표가 만들어질 때 읽은 설정, 결함 486). 같은 행을 세워 보이는 것이라
  Options > Query Results의 "공백 문자 표시"도 표를 따른다(`a⏎b`는 기본 `a b`, 켜면 `a¶b`). SWT 레코드 모드도 같은 표 그리기(`SpreadsheetPresentation`)라 같은 설정을 따랐다.
- 값의 정렬은 표의 판단(`ResultSetGrid.isRightAligned`)이다: "숫자 오른쪽 정렬"(기본 켬)과 "날짜·시각 오른쪽 정렬"(기본 끔)을 표처럼 따르고, 이름·자료형은 왼쪽이다(결함 489).
  SWT 레코드 모드는 두 설정과 관계없이 값을 모두 왼쪽에 두었다(`getCellAlign`이 레코드 모드면 왼쪽). Swing은 처음부터 숫자를 오른쪽에 두었으므로
  기본 모양은 그대로 두고 설정을 끄고 켜는 것이 표와 같게 했다.
- 레코드 보기로 바꾸면 표에서 고른 열의 줄이 선택된다(값 패널이 같은 칸을 계속 보인다).
- SWT의 Tab 단축키는 쓰지 않았다(표에서 Tab은 다음 칸으로 가는 키라서).

### 표 편의 기능

- **열 너비 맞춤:** 머리글 오른쪽 클릭 "Fit Column Width"/"Fit All Column Widths", 머리글 경계 두 번 누르기, 표 오른쪽 클릭 "Fit All Column Widths".
  표의 실제 렌더러로 머리글과 5,000행까지 재어 최대 900px로 맞춘다(처음 너비는 C단계 규칙: 200행, 최대 320px).
  Options > Query Results의 "열 너비를 값에만 맞추기"를 켜면 두 경우 모두 머리글 이름 대신 한 글자를 잰다([swing-options.md](swing-options.md) "결과 표 표시").
- **열 고정:** 머리글·표 오른쪽 클릭의 "이 열까지 고정"·"열 고정 풀기". 앞쪽 열이 가로로 스크롤해도 남는다([swing-grid-navigation.md](swing-grid-navigation.md) "열 고정").
- **표시 설정:** 한 행 걸러 배경색, 고른 칸이 있는 행 강조, 숫자·날짜 오른쪽 정렬, 공백 문자 표시는 Options > Query Results의 "결과 표" 절이다
  ([swing-options.md](swing-options.md) "결과 표 표시"). 이진 칸의 오른쪽 클릭 "이진 표시 형식"은 텍스트·16진수·Base64를 바꾸고 다시 읽는다.
- **Copy As:** CSV(RFC 4180 따옴표), TSV(머리글 포함, 탭·줄바꿈은 공백), Markdown 표(숫자 열 오른쪽 정렬), SQL IN 목록(중복 없이, 값은 SQL 생성과 같은 리터럴, [swing-result-generate-sql.md](swing-result-generate-sql.md) "결과 칸의 SQL 값").
  파일 내보내기(`ResultSetExport`, CSV·XLSX)는 바꾸지 않았다.
- **Export Data…(데이터 전송, [swing-data-transfer.md](swing-data-transfer.md)):** 정렬·필터·다음 페이지로 다시 읽은 결과도 처음 결과의
  다시 실행할 쿼리(`ResultSetGrid.Fetched#exportQuery`)를 이어받아 메뉴가 켜진 채로 남는다. 내보내기는 그 쿼리를 필터·정렬 없이 다시 실행해 모든 행을 쓴다.
  지금 필터·서버 정렬을 내보내기에 넘기려면(`DatabaseTransferProducer(컨테이너, DBDDataFilter)`) 마법사와 표의 메뉴에 필터를 넘기는 길이 더 필요해 남겼다(아래 "남긴 것").
- **선택 집계:** 칸을 둘 이상 고르면 상태 줄 오른쪽에 `Count: 6   Sum: …   Avg: …   Min: …   Max: …`. 모델 계층의 집계 함수(`FunctionSum`, `FunctionAvg`, `FunctionMin`, `FunctionMax`,
  SWT `AggregateColumnsPanel`(panel/aggregate/AggregateColumnsPanel.java:60)이 쓰는 것)를 쓰고 숫자 값만 넣는다. 선택이 바뀌고 100ms 뒤에 계산한다(SWT `ResultSetStatListener`와 같은 지연).
  상태 줄이 좁으면 집계는 정렬·필터 요약 다음으로 줄임표로 줄어든다(집계 패널이 같은 값을 보임, [swing-grid-column-filters.md](swing-grid-column-filters.md) "상태 줄이 좁을 때").
- **행 번호 열:** 맨 왼쪽(SSMS·DataGrip처럼), 그리드 바탕에 보조 글자색(`Chromite.secondaryForeground`)이다. 2026-11-08부터 선택한 행의 번호도 선택색으로 칠하지 않는다:
  셀 하나만 골라도 번호 칸이 함께 칠해져 선택이 번호 열까지 이어졌다가 끊긴 것처럼 보였다(사용자 #4). 그 칠하기만을 위해 있던 표의 선택·포커스 리스너도 지웠다.
  번호를 누르면 그 행 전체를 고른다(가로 스크롤 없이). 열 전체 선택은 머리글 이름 자리를 누른다([swing-grid-column-filters.md](swing-grid-column-filters.md) "머리글 누르기").
  여러 행은 열 머리글과 같은 규칙으로 고른다(`ResultSetGrid.selectRows`, 2026-12-18 결함 442):

  | 누르기 | 그냥 | Ctrl(macOS Command) | Shift |
  |---|---|---|---|
  | 행 번호 | 그 행 전체 | 행을 선택에 더함, 이미 행 전체가 선택돼 있으면 뺌 | 기준 행(마지막으로 누른 행이나 칸)부터 이 행까지 |
  | 행 번호 위로 끌기 | 누른 행부터 포인터 아래 행까지 | 누르기 전의 행에 그 범위를 더함 | 기준 행부터 포인터 아래 행까지 |

  Ctrl+Shift는 범위를 더한다. 끌다가 표 위나 아래로 나가면 첫 행이나 마지막 행까지 고른다.
  번호는 늘 표의 행 옆에 있다: 누르거나 끈 행으로 표가 세로로만 스크롤하고 번호 열이 표를 따른다. 스크롤 창은 행 머리글을 표에 맞출 뿐 반대로는 하지 않는데,
  번호 표는 반쯤 보이는 행의 번호를 누르면 그 행이 다 보이게, 번호 위로 끌다 밖으로 나가면 계속 스스로 스크롤한다. 전에는 그때 번호만 움직여
  번호가 다른 행 옆에 섰고(끌기 한 번에 1행 옆에 17이 보임), 그 뒤 번호를 누르면 옆의 행이 아닌 행(화면 밖일 수도 있음)이 골라졌다.
  선택 모델을 직접 바꿔(`changeSelection`은 고른 칸으로 스크롤해 표가 오른쪽 끝으로 간다) 가로 스크롤하지 않는다. 열 기준과 현재 칸은 첫 열이다:
  열 머리글로 고른 열의 현재 칸이 첫 행인 것처럼 화살표, 값 패널·레코드 보기, 붙여넣기가 줄 앞에서 시작한다. `JTable`의 선택은 행 선택 × 열 선택이라 일부 열만 고른 상태에서 Ctrl+번호를 누르면 원래 고른 행도 모든 열로 넓어진다
  (열 머리글의 Ctrl+클릭과 같은 제약). 전에는 번호 누르기가 수정 키를 보지 않고 늘 그 한 행만 골랐고, 번호 위로 끌어도 표 선택은 누른 행 하나였다.
  확인(2026-11-08, 앱 안 시험 에이전트): 칸 3행×3열 선택, 행 번호 클릭(그 행 7열 모두 선택), 표가 포커스를 잃은 상태에서 번호 칸 렌더러 바탕이 모두 그리드 바탕(#ffffff),
  글자 #73767c.
- **머리글로 고른 줄과 Shift 키(2026-12-19, 결함 443·445):** 행 번호나 열 머리글 이름 자리로 고른 행·열 전체는 키보드로 넓혀도 전체로 남는다(엑셀·스프레드시트와 같은 규칙).
  Shift가 붙은 선택 키 모두(화살표, Page Up/Down, Home/End, 그 Ctrl+Shift 조합, Shift+Space)에 같은 규칙을 쓴다(`ResultSetGrid.extendHeaderSelection`).

  | 머리글 선택 뒤 | 위·아래 키(↑/↓, Page Up/Down, Home/End, Ctrl+Shift+↑/↓) | 왼쪽·오른쪽 키(←/→, Ctrl+Shift+Home/End, Ctrl+Shift+Page Up/Down) |
  |---|---|---|
  | 행 번호로 고른 행 | 기준 행부터 행 전체로 넓히고 줄임, 세로로만 스크롤 | 선택도 스크롤도 바뀌지 않음 |
  | 열 머리글로 고른 열 | 선택도 스크롤도 바뀌지 않음 | 기준 열부터 열 전체로 넓히고 줄임, 가로로만 스크롤 |

  머리글 선택은 칸을 누르거나 끌기, Shift 없는 화살표, Ctrl+A 같은 다른 선택이 끝낸다. 그 뒤의 Shift 키는 전처럼 기준 칸부터 사각형을 고른다.
  Shift+칸 누르기·Shift+행 번호·Shift+머리글은 바뀌지 않았다(열을 고른 뒤 Shift+칸 누르기는 마지막 행부터, [swing-grid-column-filters.md](swing-grid-column-filters.md) "머리글 누르기").
  원인: Shift 키는 모두 Look and Feel(`BasicTableUI`)의 동작으로 `JTable.changeSelection(현재 행±n, 현재 열±n, false, true)`을 부르고, 이것은 기준 칸부터 옮긴 현재 칸까지의
  사각형을 고른 뒤 그 칸으로 스크롤한다. 머리글 선택은 행 기준·현재 칸을 양 끝(열을 고르면 마지막 행·첫 행, 행을 고르면 첫 열·마지막 열)에 두어 전체 줄을 흉내 냈을 뿐이라,
  줄을 따라가는 키는 그 끝을 옮겨 줄을 잘랐고(열을 고른 뒤 Shift+↓ → 2–60행), 줄을 가로지르는 키는 줄 끝의 현재 칸으로 스크롤했다(행을 고른 뒤 Shift+↓ → 마지막 열로
  가로 스크롤, 열을 고른 뒤 Shift+→ → 맨 위로 세로 스크롤). 같은 원인으로 행을 고른 뒤 Shift+←가 마지막 열을 빼고, Ctrl로 더한 두 열 뒤 Shift+↓가 나중 열만 남겼으며,
  Shift 없는 ↓와 값 패널·붙여넣기가 마지막 열에서 시작했다.
  고친 것: 표가 마지막 머리글 선택(행인지 열인지)을 기억하고, Shift 키 동작을 감싸 그 키가 부른 `changeSelection`만 머리글 규칙으로 처리한다(`installShiftKeys`).
  마우스의 Shift+칸 누르기도 같은 `changeSelection`을 부르므로 키에만 걸었다. 행·열 선택 모델은 머리글 누르기와 같이 직접 바꾸고, 스크롤은 움직이는 쪽만 한다.
  행 번호로 고른 행의 현재 칸을 첫 열로 옮겨 화살표·값 패널·붙여넣기가 줄 앞에서 시작한다.
  확인(2026-12-19, SQLite 60행 × 21열, 배율 150%, 앱 안 시험 에이전트가 표에 합성 키 이벤트를 보냄. 행은 번호, 열은 이름으로 적음):
  열 `c03` 뒤 Shift+↓·↑·Page Down·Ctrl+Shift+↓ → 모든 행 그대로(전: 2–60행, 60행 하나), Ctrl+Shift+End → `c03`–`c20`, 가로로만 스크롤.
  900px 내린 상태에서 열 `c02` 뒤 Shift+→ → `c02`–`c03`, 세로 위치 그대로(전: 맨 위로). Ctrl로 더한 `c02`, `c05` 뒤 Shift+↓ → 둘 다 그대로(전: `c05`만, 2–60행).
  번호 6 뒤 Shift+↓ → 6–7행 × 모든 열, 가로 위치 0 그대로(전: 마지막 열로 3241px). Shift+←·Ctrl+Shift+Home/End·Ctrl+Shift+Page Down → 그대로(전: Shift+←가 `c20`을 뺌).
  Shift 없는 ↓ → (7행, `id`)(전: (7행, `c20`)으로 가로 스크롤). 값 패널의 칸은 (6행, `id`). 번호 끌기 뒤, 다시 실행·정렬로 새로 만든 표에서도 같다.
  칸에서의 Shift 키, Shift+칸 누르기(열 뒤 마지막 행부터, 행 뒤 첫 열부터)는 전과 같다. 번호 뒤 Ctrl+A를 누르면 머리글 선택이 끝나므로 그 뒤 Shift+↓는
  칸에서처럼 현재 칸(첫 열)까지의 사각형이다(전: 현재 칸이 마지막 열이어서 모든 열).
- **NULL 표시:** C단계 그대로 `NULL`을 보조 글자색으로 그린다(문자열 "NULL"과 구분). 레코드 보기와 값 패널도 같다.
- **날짜·숫자 형식:** 표의 표시 문자열은 C단계부터 열의 값 처리기 `getValueDisplayString(…, DBDDisplayFormat.UI)`로 만들고, 값 처리기는 연결의 데이터 형식 프로필
  (`DBDDataFormatterProfile`, SWT 설정 화면의 Data Formats)을 쓴다. 그래서 SWT 그리드와 같은 형식이다. 값 패널은 SWT 패널처럼 편집 형식(`DBDDisplayFormat.EDIT`, 전체 정밀도)이다.
- **열 고정(freeze):** 하지 않았다(아래 "남긴 것").

### 아주 작은 수의 표시 (2026-11-07)

- 증상: `double precision` 값 `-2.5E-300`이 표에 `-0`, `2.5E-300`이 `0`으로 보임. 값 패널과 칸 편집기도 `-0`·`0`이었다.
- 원인 1(표, UI 형식): 숫자 형식기(`NumberDataFormatter`)는 최대 소수 자릿수(기본 10)로 반올림한다. 그보다 작은 0이 아닌 값을 지수로 보이는 설정
  `scientificSmallValues`(Data Formats의 "Use scientific notation for small numbers")가 있지만 기본값이 꺼짐이었다(`NumberFormatSample`). 음수는 반올림해도 부호가 남아 `-0`.
- 원인 2(편집·원래 형식, EDIT·NATIVE): `DBValueFormatting.convertNumberToNativeString`은 지수 표기를 피하려고 `Double`을 소수 16자리(`Float`은 8자리)로 고쳐 썼다.
  그보다 작은 자리의 값은 0이 되었고, 이 글자가 칸 편집기·값 패널의 처음 값이 되고 생성한 SQL(INSERT 등, `SQLUtils.convertValueToSQL`)의 값이 되었다.
  편집기를 열고 그대로 저장하거나 SQL을 만들면 값이 0으로 바뀔 수 있었다. `1.2345678901234567E-5` 같은 값도 끝자리를 잃었다.
- 고친 것: `scientificSmallValues` 기본값을 켬(표에 `-2.5E-300`). 원래 형식은 소수 자릿수 안에 들어갈 때만 지수 없이 쓰고, 아니면 Java의 글자(지수 포함)를 그대로 쓴다.
  작업 공간에 이미 저장한 형식 프로필의 값은 그대로다(바꾼 적 없는 설정만 새 기본값을 따름). SWT에도 같은 모델이라 함께 바뀐다.
- 다시 확인(2026-11-08, 후속 과제 #53, 고칠 것 없음): 새 작업 공간과 데이터 폴더로 띄운 빌드에서 표에 `-2.5E-300`, `1E-12`, `0.000123`이 보였다
  (PostgreSQL `double precision`, SQL Server `float`, Oracle `BINARY_DOUBLE`). Oracle `NUMBER` 리터럴 `1E-120`·`-2.5E-11`도 지수로 보였다.
  Oracle에서 `-2.5E-300`을 `NUMBER` 리터럴로 넣으면 `NUMBER` 범위(약 1E-130) 밖이라 저장 전에 0이 된다(`-2.5E-300d`로 넣어야 함, DB 동작).

### 긴 LOB 칸 (2026-11-22, 앱 변경 #160)

- 증상(실사용자, Oracle): DDL을 가져오는 쿼리(`SELECT DBMS_METADATA.GET_DDL('TABLE', …) FROM DUAL`)의 결과가 `[CLOB]`로만 보이고, 칸에서 전문을 열 길이 보이지 않았다.
- 원인:
  - 모델은 `content.cache.clob`(켬)이면 `content.cache.maxsize`(1,000,000)보다 짧은 CLOB을 읽을 때 미리 읽는다(`JDBCContentValueHandler.getValueFromObject`).
    `content.memory.maxsize`(10,000자)보다 짧으면 메모리 문자열, 길면 로컬 임시 파일에 둔다(`JDBCContentCLOB.getContents`). 표시 문자열은 메모리 문자열일 때만
    값이고, 임시 파일과 읽지 않은 CLOB은 `[CLOB]`이다(`JDBCContentCLOB.getDisplayString`, 수정 전 JDBCContentCLOB.java:253). BLOB(`[BLOB]`, JDBCContentBLOB.java:279,
    `content.cache.blob` 기본 끔이라 읽지 않음), SQLXML(`[XML]`, JDBCContentXML.java:192, 읽지 않음. PostgreSQL의 `xml`은 작업 1193부터 글을 가진 값), Oracle XMLTYPE 등(`OracleContentOpaque`)도 같다.
    수신기는 이 표시 문자열을 그대로 칸 글자로 썼다(`ResultSetGridReceiver.fetchRow`).
  - 값 패널은 이런 칸도 읽어 보인다(1,000,000자까지). 그러나 칸에서 패널로 가는 키(F2, 두 번 누르기, Shift+Enter)는 편집할 수 있는 결과의 LOB 칸에만 있었다
    (수정 전 ResultSetGrid.java:1306–1329, 편집 모델이 있을 때만 묶음). DDL 쿼리 결과는 테이블 열이 없어 읽기 전용이라 F7, 상태 줄 "값 패널", 오른쪽 클릭 "Value Panel"뿐이었고
    칸은 보통 글자와 같은 모양이라 열 수 있다는 표시가 없었다.
- 고친 것(모든 DB, 모든 LOB 종류):
  - 칸의 LOB가 값 전체를 보이지 않으면(`ResultSetCellContent.isPartial`: 자리 표시, 임시 파일의 앞부분, 이진 값의 앞 바이트) 앱의 링크 색(`Component.linkColor`,
    [design-spec.md](design-spec.md) `text.link`)으로 그린다. 칸 글자 위에서 손 모양 커서, 글자를 누르면 값 패널이 열리고 그 칸의 값 전체를 보인다(읽는 동안 "읽는 중",
    1,000,000자 넘으면 "처음 1,000,000만 표시"는 그대로). 글자 밖을 누르면 고르기만 한다. Ctrl(macOS Command)·Shift 누르기는 고르기다. 두 번 누르기와 F2는 칸 어디서나 연다.
    읽기 전용 결과에는 F2를 따로 묶었다(편집 결과는 Edit Cell의 F2가 같은 일을 함). 그리드에 이미 있던 링크 규칙은 없었다(외래 키는 Ctrl+B).
  - 링크는 칸 값이 받은 LOB일 때만이다: 패널·파일로 바꾼 값은 보통 칸으로 그리고, 바꾼 것을 되돌리면 다시 링크다.
  - 모델이 로컬 임시 파일에 읽어 둔 LOB(10,000자 이상 1,000,000자 미만 CLOB, 설정을 켰을 때의 큰 BLOB 등)는 `[CLOB]` 대신 앞부분을 칸 글자로 쓴다
    (`ResultSetCellContent.readPreview`, 수신기의 Job 스레드). 글자는 `content.memory.maxsize`만큼 + `...`, 이진은 표의 이진 표시 길이(`resultset.binary.stringMaxLength`)만큼.
    읽은 적 없는 LOB(1,000,000자 이상 CLOB, 기본 설정의 BLOB, SQLXML·XMLTYPE)는 칸마다 서버를 부르지 않도록 자리 표시를 둔다.
  - 모델의 `JDBCContentLOB.getLoadedContents`(새 메서드): 읽어 둔 내용을, 읽지 않았으면 null을 준다. `getContents`와 달리 DB를 읽지 않는다.
- 미리 보기 결정과 비용: 링크만(자리 표시 유지)과 미리 보기+링크 가운데 미리 보기+링크를 골랐다.
  - 임시 파일 CLOB: 칸마다 로컬 파일에서 최대 10,000자를 읽는다(서버 호출 없음). 칸 하나가 메모리에 두는 글자는 10,000자 미만 CLOB이 이미 두는 만큼을 넘지 않는다.
    500행×20,000자 CLOB: 읽기 24.5초 → 25.4초(같은 네트워크로 잰 한 번씩, 대부분 서버에서 임시 파일로 받는 시간), 힙 +2MB → +6MB, 끝까지 내리기 55 → 65ms, 내리는 동안 문장 0개.
  - 읽지 않은 LOB: 미리 보기에는 칸마다 서버 왕복이 필요하다. 하지 않는다.
  - `content.memory.maxsize`를 키우는 대안(임시 파일 대신 메모리)은 바꾸지 않았다: 칸마다 최대 그 크기의 문자열을 메모리에 둔다(1,000,000으로 하면 행마다 최대 2MB).
- 복사·내보내기(2026-11-22 사용자 결정 "권장대로": 미리 보기와 링크는 그대로, 이미 읽은 LOB는 전문 복사):
  - Ctrl+C(편집 > 복사), 머리글 포함 복사, Copy As(CSV·TSV·Markdown·SQL IN·JSON·XML·HTML·SQL INSERT), 고급 복사, 결과 CSV 내보내기는 칸 글자가 값의 일부인 LOB 칸에
    DB 없이 얻을 수 있는 전문을 쓴다(`ResultSetCellContent.readFullText`): 로컬 임시 파일(`JDBCContentLOB.getLoadedContents`), 모델의 메모리 글자, 값 패널이 다 읽은 글자.
  - 서버는 부르지 않는다: 읽지 않은 LOB(1,000,000자 이상 CLOB, 기본 설정의 BLOB, SQLXML·XMLTYPE)는 전처럼 칸 글자(`[CLOB]`·`[BLOB]`·`[XML]`)를 복사한다.
    값 패널이 그 값을 다 읽었으면(예: XMLTYPE 53,171자) 그 글자를 복사한다. 패널이 1,000,000자에서 자른 값은 자리 표시 그대로다.
  - 한계: 칸 하나에 1,000,000자(값 패널과 같은 `MAX_LOAD_SIZE`). 모델은 `content.cache.maxsize`(기본 1,000,000)보다 짧은 LOB만 임시 파일에 두지만, 설정을 키웠어도
    더 긴 파일은 메모리로 읽지 않고 칸 글자(앞부분과 `...`)를 둔다.
  - 이진 값은 짧아도 `0x…`로 전부 복사한다(작업 1223, 2026-12-29 사용자 결정). 표 메뉴의 CSV·Excel 내보내기와 같은 규칙이다([swing-data-transfer.md](swing-data-transfer.md) "잘린 글").
    26.5.1까지는 칸 글자가 복사되었다: `abab…...`은 값처럼 보이고, 글자로 보이는 바이트는 되돌릴 수 없다. SQL Server `sql_variant`의 이진 값도 `0x…`로 복사한다(작업 1254): 그 칸에 다시 붙여넣으면 이진 값이다. 파일에는
    `0x` 없는 16진수 전부를 쓰므로 복사한 글과 다르다. H2 `JSON`의 이진 값은 표에 보이는 형식대로 `0x` 없는 16진수 전부다.
    MySQL·MariaDB의 비트열은 이미 전부 보이므로 보이는 글(`b'101'`)을 복사한다: 그 열이 읽는 글이라 다시 붙여넣을 수 있다. `0x…`는 이진 열에 붙여넣으면 같은 바이트가 된다([swing-grid-editing.md](swing-grid-editing.md) "붙여넣기").
    레코드 보기의 Ctrl+C도 표의 복사와 같은 값을 쓴다(`ResultSetGrid.getCopyValue`).
    읽지 않은 값은 칸 글자(`[BLOB]`)다. SQL INSERT와 SQL IN은 전처럼 DB의 리터럴이다.
  - 표 밖의 복사(작업 1253): 결과 값을 보이는 다른 표의 Ctrl+C도 이진 값을 같은 규칙으로 전부 복사한다(`ResultSetCopyFormats.getCopyText`). 화면에는 전처럼 앞부분이 보인다.

    | 표 | 26.5.1까지 | 지금 |
    |---|---|---|
    | 커서의 행(Oracle), 참조 값 고르기의 키, 집계의 최솟값·최댓값·최빈값 | 화면의 글: 앞 16바이트와 `...`, 보이지 않는 글자는 공백 | `0x01FF…` 전부 |
    | 배열·구조체 대화상자의 2,000바이트가 넘는 항목 | 앞 2,000바이트와 `...` | 같은 형식으로 전부 |
    | Data Compare의 값 표 | 내부 표현(`Text[text=1, size=0, …]`) | 값. 화면에서 줄바꿈과 공백을 나타내는 기호는 넣지 않는다 |

    - Data Compare는 긴 값의 다른 부분만 메모리에 두므로 줄인 쪽에 `…`이 붙어 복사된다. 전부 필요하면 테이블을 조회해 복사한다.
    - 커서의 값은 행을 읽은 뒤 놓으므로 읽을 때 복사할 글을 함께 만든다(화면의 글과 다른 칸만). 읽지 않은 LOB는 칸 글자(`[BLOB]`)다.
  - **집계는 이진 값을 바이트로 비교한다**(작업 1253). 전에는 화면의 글로 비교해 앞 16바이트가 같거나 보이지 않는 바이트로만 된 다른 값을 하나로 셌다: 서로 다른 값 세 개의 "서로 다른 값"이 1이었고
    최솟값도 아무 값이나 나왔다. `sql_variant`의 이진 값은 반대로 같은 값도 다르게 셌다. 순서는 부호 없는 바이트 순서다(데이터베이스와 같음).
  - 파일은 백그라운드 Job에서 읽는다(`ProgressDialog.runTask`: 300ms 넘으면 진행 대화상자, 취소하면 아무것도 복사하지 않음). Ctrl+C는 머리글 포함 복사와 같이
    전문을 넣은 복사용 행(`ResultSetGrid.getCopyData`)으로 글자와 HTML 표를 만든다(2026-11-28부터, 그 전에는 표의 기본 전송 처리기가 복사하는 동안만 표 모델이 전문을 줌).
    여러 줄 글자는 다른 여러 줄 값처럼 큰따옴표로 감싼다([swing-grid-editing.md](swing-grid-editing.md) "엑셀로 붙여넣는 복사").
    CSV 내보내기는 쓰는 동안 한 칸씩 읽어 한 칸의 글자만 메모리에 둔다.
  - XLSX 내보내기도 전문을 쓴다(2026-12-29, 작업 1209). 엑셀 칸 하나는 32,767자까지라 더 긴 글은 거기서 잘리고 알림이 뜬다([swing-data-transfer.md](swing-data-transfer.md) "잘린 글").
  - 시간과 메모리(Oracle 1521, 디스크 캐시가 따뜻한 상태): 500칸×20,000자 Ctrl+C 85ms(EDT 최대 응답 지연 72ms, 복사본이 잡은 힙 +23MB),
    20칸×900,000자 61ms(지연 53ms, +36MB, 일반 글자와 HTML 두 벌), 진행 대화상자는 뜨지 않았다. 복사하는 동안 Query Manager 문장 0개.
  - 확인: `GET_DDL` 14,668자와 CLOB 50,000자를 Ctrl+C(표의 전송 처리기 → 앱 안의 개인 클립보드 객체)로 복사해 길이와 SHA-256이 앱 밖 JDBC로 읽은 서버 값과 같았다
    (`4d1120cd7e0fd782`, `e4936548cdb3c555`). 900,000자 칸과 500칸 묶음도 길이가 맞고 `...`가 없었다. CSV의 DDL 칸을 풀어 읽은 값도 같았다.
- 오늘의 동작(전·후, 2026-11-22, 시험 VM, 앱 안 시험 에이전트). "링크"는 링크 색·손 커서·누르기/두 번/F2로 패널. 패널 값의 길이와 SHA-256은 앱 밖 JDBC로 읽은 서버 값과 같았다.

  | DB · 형식(길이) | 칸(전) | 칸(후) | 누르기·두 번·F2·Shift+Enter(전) | (후) | 복사·CSV(전 → 후) |
  |---|---|---|---|---|---|
  | Oracle `GET_DDL` 672자(읽기 전용) | 전문 한 줄 | 같음, 보통 칸 | 없음 | 없음(전문이 칸 글자) | 전문 |
  | Oracle `GET_DDL` 14,668자(읽기 전용) | `[CLOB]` | 앞 10,000자…, 링크 | 아무 일 없음(F7만) | 패널 14,668자 | `[CLOB]` → 전문 14,668자 |
  | Oracle CLOB 100자 / 50,000 / 1,200,000(편집 결과) | 전문 / `[CLOB]` / `[CLOB]` | 전문 / 앞부분…, 링크 / `[CLOB]`, 링크 | 두 번·F2·Shift+Enter로 패널, 누르기 없음 | 누르기도 패널 | `[CLOB]` → 전문 50,000자 / `[CLOB]`(읽지 않음) |
  | Oracle BLOB 100 / 50,000 / 1,200,000바이트 | `[BLOB]`(읽지 않음) | `[BLOB]`, 링크 | 위와 같음 | 누르기도 패널(Hex) | `[BLOB]`(그대로) |
  | Oracle XMLTYPE, JSON(23ai) | `[XML]`, JSON 전문 | `[XML]` 링크, JSON 그대로 | 위와 같음 | XML 누르기 패널 | 같음 |
  | Oracle 읽기 전용 연결의 CLOB 표 | `[CLOB]` | 링크 | 아무 일 없음 | 패널(1,000,000자, "처음 1,000,000만 표시") | 위와 같음 |
  | SQL Server `varchar(max)`·`nvarchar(max)`·`xml` | 전문(문자열, 1,200,000자도) | 같음 | 없음 | 없음 | 전문 |
  | SQL Server `varbinary(max)` | 앞 32바이트 글자… | 같음, 링크 | 두 번·F2·Shift+Enter로 패널(편집 결과의 이진 칸, 코드로 판단)¹ | 누르기도 패널(Hex) | 앞 32바이트… |
  | PostgreSQL `text`·`json` | 전문 | 같음 | 없음 | 없음 | 전문 |
  | PostgreSQL `bytea` | 앞 32바이트… | 같음, 링크 | 위와 같음¹ | 누르기도 패널 | 앞 32바이트… |
  | PostgreSQL `xml` | `[XML]`(읽지 않음) | `[XML]`, 링크 | 위와 같음¹ | 누르기도 패널 50,005자 | `[XML]` |
  | MariaDB `longtext`(JSON 포함) | 전문 | 같음 | 없음 | 없음 | 전문 |
  | MariaDB `longblob` | 앞 32바이트… | 같음, 링크 | 위와 같음¹ | 누르기도 패널 | 앞 32바이트… |
  | Altibase CLOB(자동 커밋) | 오류 글자(ERR-11104 "LobLocator cannot span the transaction", 100자도) | 같음, 보통 칸 | 두 번·F2로 패널(오류 글자) | 같음 | 오류 글자 |
  | Altibase BLOB(자동 커밋) | `[BLOB]` | `[BLOB]`, 링크 | F7 패널이 "읽는 중"에서 60초 넘게 멈춤 | 링크도 같음 | `[BLOB]` |
  | Altibase CLOB·BLOB(수동 커밋) | (후만 확인) | 100자 전문 / 앞부분…, 링크 / `[CLOB]`, 링크 / `[BLOB]` 링크 | – | 패널 50,000·1,000,000자·Hex | – |

  - PostgreSQL `xml`은 2026-12-30(작업 1193)부터 `json`처럼 전문을 보이고 복사한다([swing-data-transfer.md](swing-data-transfer.md) "PostgreSQL의 `xml`"). 표의 줄은 그 전의 것이다.
  - ¹ 수정 전 빌드에서 이 칸은 누르지 않았다(전 빌드에서 누른 것은 Oracle CLOB·DDL과 각 DB의 긴 문자열 칸). 편집할 수 있는 결과의 LOB·이진 칸은 F2·두 번 누르기·Shift+Enter가 값 패널을 여는 코드(ResultSetGrid.isPanelEditedCell)라 그렇게 적었다.
  - 연결을 끊은 뒤(결과는 남음): 읽지 않은 CLOB·BLOB 링크는 패널에 기존 문구 "값을 읽지 못했습니다: … ORA-17008"을 보이고 예외는 없다. 임시 파일 CLOB은 그대로 읽힌다.
  - 정렬(표 안)·필터(서버 다시 읽기) 뒤에도 링크가 맞는 칸에 남고 눌러 열린다. 글자 밖 누르기·Ctrl+누르기는 고르기만, 보통 칸의 F2(읽기 전용)는 아무 일 없음, Shift+Enter는 위 행으로(전과 같음).
  - 편집: 링크 칸을 패널에서 고쳐 Apply하면 보통 칸(바뀐 바탕), 변경 취소로 다시 링크. 파일로 저장은 값 전체(50,000·1,200,000자, 서버와 같은 SHA-256).
  - 테마: 라이트 `#315fbd`, 다크 `#6b9bfa`(design-spec `text.link`).
- 찾았지만 고치지 않은 것(범위 밖): Altibase 자동 커밋 연결에서 CLOB이 길이와 관계없이 칸 오류가 되는 것(`AltibaseCLOBValueHandler`의 안내 문구 대신 읽기 오류)과
  BLOB 패널이 멈추는 것. SQL Server·PostgreSQL·MariaDB의 긴 문자열 형식은 드라이버가 문자열로 주어 1,200,000자도 칸 글자로 메모리에 둔다(기존 동작).

## upstream 대비 변경점

- upstream(SWT) 코드는 바꾸지 않았다. Swing 번들만 바뀌었다. 모델은 2026-11-07에 SQL Server `datetimeoffset` 편집 글자 처리(`SQLServerDateTimeOffsetHandler`)와 아주 작은 수의 표시(`NumberFormatSample`의 기본값, `DBValueFormatting.convertNumberToNativeString`)를 고쳤다(SWT에도 적용).
  2026-11-22에 `JDBCContentLOB.getLoadedContents`(읽어 둔 LOB 내용, DB를 읽지 않음)를 더했다(긴 LOB 칸).
- SWT와 다른 동작: 정렬 아이콘 클릭은 한 열 정렬(Ctrl로 더하기), 머리글 이름 클릭은 열 전체 선택, 서버 정렬 확인 대화상자 없음, 표 안 정렬에서 열마다 그 열의 비교기, 다시 실행해도 안전한지 묻는 대신 SELECT 하나만 다시 읽음,
  선택 집계는 숫자 값만, 필터 기록은 메모리에만.

## 확인 (2026-11-06)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C '-Pproduct-chromite-swt,product-chromite-swing'` → `BUILD SUCCESS`.
  Swing 제품 `plugins/`에 `swt`·`jface`·`org.eclipse.ui`·`e4.ui` 번들 0개(새 번들 의존 없음).
- 실행: 빌드한 Swing 제품을 따로 복사해 별도 작업 공간으로 열고, 로컬 Docker DB(PostgreSQL 17, SQL Server 2022, MariaDB 11)에 시험용 DB `chr_result_viewer`를 만들어 확인했다
  (`items` 1,000행: 숫자·날짜·json·jsonb·xml·이미지·이진·여러 줄 글자 열). 같은 PC에서 다른 앱 창과 Windows 방화벽 알림이 앞 창을 잡고 있어,
  키보드·마우스 대신 시험용 Java 에이전트(제품에 들어가지 않음)로 EDT에서 단추·메뉴·머리글을 눌렀고 화면은 창 캡처로 확인했다.
  - **값 패널:** SQL Server `nvarchar(max)` JSON → JSON 들여쓰기, `xml`(뿌리 둘인 조각) → XML 들여쓰기, `image` → PNG 미리 보기(48×32, 1,871 bytes), `varbinary` → Hex.
    PostgreSQL `json`·`jsonb`(`text/json`), `xml`(그리드에 `[XML]`로 보이는 메모리에 없는 LOB, 패널이 백그라운드에서 읽음), `bytea` 이미지·Hex. MariaDB `json`(longtext), `blob` 이미지.
  - **값 패널 편집:** SQL Server 편집 결과에서 이름 칸을 패널에서 고쳐 Apply → `1 pending change` → Save → `sqlcmd`로 DB 값 확인(`Item 0998 edited in panel`).
  - **정렬:** SQL Server 200행(더 있음)에서 `price` 머리글 두 번 → 서버 정렬(내림차순, 편집 가능 유지), PostgreSQL에서 모두 읽은 뒤 `name`·`note` 머리글 → 표 안 정렬, GO 배치 결과 → 표 안 정렬.
  - **필터:** `qty > 45 and name like 'Item 09%'` → 8행, 칸 값으로 거르기 `name = 'Item 0998'` → 필터 줄에 `name = N'Item 0998'`, 1행. MariaDB `qty = 7 and id > 900` → 2행. 지우기 → 원래 결과.
    `declare … GO` 배치 결과는 필터 줄이 꺼진다.
  - **다음 페이지:** SQL Server 서버 정렬 상태에서 끝까지 내리기 → `400 rows fetched — more available`, 200·201번째 행이 정렬 순서대로 이어짐(Copy As CSV로 확인).
    PostgreSQL "Fetch all" → 확인 대화상자 → `1,000 rows`.
  - **레코드 보기, 선택 집계, Copy As(CSV), 라이트·다크 테마**를 화면으로 확인했다. CSV·TSV·Markdown·SQL IN 형식과 JSON·XML·Hex 정리, XXE 차단은 같은 클래스를 직접 부르는 시험 코드로도 확인했다.
- 확인하면서 고친 것: 서버 정렬 뒤 편집할 수 없게 되던 것(다시 읽을 때 쿼리를 실행 원본 설명자로 넘기지 않아 SQL Server에서 열의 테이블을 찾지 못함),
  값 패널을 열고 닫으면 표의 키보드 포커스가 빠지던 것, Hex가 줄 바꿈되던 것, Record 단추가 두 번 바뀌어 동작하지 않던 것, 새 결과에서 값 패널이 너무 좁게 열리던 것.
- 확인하지 못한 것: 메모리에 없는 BLOB·CLOB(Oracle 등) 지연 읽기의 오류 경로, 수동 커밋 연결에서의 다음 페이지, macOS.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드 편집·저장(G단계), 결과 복사·CSV·XLSX 내보내기, 결과가 여러 개인 실행의 결과 창 높이.

## 남긴 것

- 열 고정(freeze), 필터 편집 대화상자, 자동완성되는 필터 입력. 열 숨기기·순서 바꾸기와 행 수 세기는 2026-11-08에 했다
  ([swing-grid-navigation.md](swing-grid-navigation.md)). 저장한 필터·필터 기록과 가상(계산) 열도 2026-11-08에 했다
  ([swing-saved-filters-virtual-columns.md](swing-saved-filters-virtual-columns.md)).
- 이진 값 형식 바꾸기(SWT의 Binary format 메뉴). LOB·JSON 열 편집과 파일로 저장·파일에서 불러오기는 2026-11-08에 했다([swing-grid-editing.md](swing-grid-editing.md)).
- 그룹 패널. 결과 안 찾기(찾기만)와 참조 패널은 2026-11-08에, 메타데이터 패널은 2026-12-15에 했다([swing-grid-navigation.md](swing-grid-navigation.md)).

## 변경 이력

- 2026-11-06 최초 작성: 값 패널, 정렬·필터·기록·칸 값 거르기, 다음 페이지·모두 읽기, 레코드 보기, 열 너비 맞춤, Copy As, 선택 집계.
- 2026-11-06 데이터 전송과 합침: `ResultSetGrid.Fetched`에 두 기능의 항목(`source`, `exportQuery`)을 함께 두고, 다시 읽은 결과도 Export Data…의 쿼리를 이어받음.
- 2026-11-06 필터·다음 페이지 뒤 쿼리 상태 줄의 행 수가 바뀌지 않던 문제: 뷰어가 행 수 변경을 알리고 쿼리 창이 지금 보이는 행 수로 바꿈.
- 2026-11-07 날짜/시간 값을 소수 초까지 보이고 편집해도 남게 하는 Tools > Options 설정(SWT "Disable date/time formatting"과 같은 설정),
  SQL Server `datetimeoffset` 편집이 NULL로 저장되던 것. [swing-followup-fixes.md](swing-followup-fixes.md) "날짜/시간 소수 초".
- 2026-11-07 WHERE 필터 줄(`ResultSetFilterBar`)과 기록을 없애고 열 머리글의 필터·정렬 아이콘과 열 필터 팝업으로 바꿈(사용자 요청). 값 패널·레코드 단추는 상태 줄로.
  [swing-grid-column-filters.md](swing-grid-column-filters.md).
- 2026-11-07 값 패널 글꼴 설명을 코드에 맞춤: `ResultSetValuePanel` 설계 주석이 "SQL 편집기와 같은 글꼴"이라 했지만 코드와 design-spec.md는 `monospaced.font`(코드는 그대로).
- 2026-11-07 아주 작은 수의 표시(#53): `scientificSmallValues` 기본값을 켜고, 원래 형식(편집·생성 SQL)이 값을 반올림하면 지수 표기를 둠. 위 "아주 작은 수의 표시".
- 2026-11-08 값 패널에서 글자 LOB 편집, JSON·XML 정리·검사, LOB 파일 불러오기·저장, Copy As의 JSON·XML·HTML·SQL INSERT와 고급 복사. 값 패널 "편집"과 "남긴 것" 갱신.
  [swing-grid-editing.md](swing-grid-editing.md).
- 2026-11-08 #53을 PostgreSQL·SQL Server·Oracle에서 다시 확인함(고칠 것 없음). 서버 정렬이 쿼리의 ORDER BY를 바꾸고 상태 줄에 정렬 요약을 보임(#75, swing-grid-column-filters.md).
- 2026-11-08 상태 줄에 Chart·Spatial 단추, 표 자리에 차트·공간 보기(레코드 보기와 같은 방식, 한 번에 하나). 기하 값(`DBGeometry`)을 칸 값에 남겨 값 패널이
  편집 형식(WKT)으로 보임. 선택 집계는 표가 보일 때만. [swing-result-charts-spatial.md](swing-result-charts-spatial.md).
- 2026-11-08 결과 탐색(B4): 외래 키 따라가기와 뒤로·앞으로, 참조·집계 패널, 가상 키, 열 숨기기·순서·빈 열, 행·열로 가기, 확대·축소, 찾기, 텍스트 보기,
  전체 행 수. "남긴 것" 갱신. [swing-grid-navigation.md](swing-grid-navigation.md).
- 2026-11-08 "남긴 것"에서 저장한 필터를 지움(저장한 필터·최근 필터·가상 열, [swing-saved-filters-virtual-columns.md](swing-saved-filters-virtual-columns.md)).
- 2026-11-08 배치 결과 다시 읽기: 결과를 만든 SELECT만 실행, 정할 수 없으면 막고 이유를 보임. [sql-batch-reread.md](sql-batch-reread.md).
- 2026-11-08 행 번호 칸을 선택·포커스와 관계없이 늘 그리드 바탕으로("표 편의 기능"), 머리글 이름 자리는 정렬 대신 열 선택(swing-grid-column-filters.md "머리글 누르기").
- 2026-11-22 긴 LOB 칸(앱 변경 #160): 값 전체를 보이지 않는 LOB 칸을 링크로 그리고 누르기·두 번 누르기·F2로 값 패널을 엶, 로컬 임시 파일에 읽은 LOB는 `[CLOB]` 대신 앞부분.
  위 "긴 LOB 칸"(전·후 표, 비용, 복사·내보내기)과 "값 패널"의 "열고 닫기".
- 2026-11-22 긴 LOB 칸 후속(사용자 결정 "권장대로"): 복사·머리글 포함 복사·Copy As·고급 복사·CSV 내보내기가 DB 없이 얻을 수 있는 LOB 전문을 씀(칸 하나 1,000,000자까지),
  읽지 않은 LOB와 이진 값은 칸 글자 그대로(이진 값은 작업 1223이 바꿈). 위 "긴 LOB 칸"의 "복사·내보내기"와 표의 복사 열.
- 2026-11-28 Ctrl+C가 복사용 행으로 따옴표 붙인 글자와 HTML 표를 만듦, 레코드 보기의 Ctrl+C도 결과 표처럼 복사(앱 변경 #189, `chromite/grid-copy-excel`,
  [swing-grid-editing.md](swing-grid-editing.md) "엑셀로 붙여넣는 복사"). 위 "긴 LOB 칸"의 "복사·내보내기".
- 2026-12-04 다시 읽는 동안의 표시(앱 변경 #243, `chromite/fetch-all-display`): 모두 가져오기·다음 행·필터·정렬·외래 키 따라가기·행 수 세기를
  쿼리 창이 첫 실행처럼 실행 중으로 보이고(상태 칸 스피너와 경과 시간, 탭 스피너, Stop) Stop이 취소함. 위 "다시 읽는 동안의 표시".
- 2026-12-12 "선택 집계": 좁은 상태 줄에서 집계가 가장 먼저 줄임표로 줄어듦(앱 변경 #331, [swing-grid-column-filters.md](swing-grid-column-filters.md) "상태 줄이 좁을 때").
- 2026-12-12 "선택 집계": 좁은 상태 줄에서 정렬·필터 요약이 집계보다 먼저 줄어들게 바꿈(앱 변경 #331 검토).
- 2026-12-12 상태 줄의 행 수·링크·요약이 집계·보기 단추보다 몇 픽셀 위에 그려지던 것을, 모든 칸을 줄 한가운데 한 선에 맞춰 고침(앱 변경 #333,
  [swing-grid-column-filters.md](swing-grid-column-filters.md) "상태 줄이 좁을 때").
- 2026-12-15 "남긴 것": 메타데이터 패널을 결과 옆 패널로 함(앱 변경 401, P25, [swing-grid-navigation.md](swing-grid-navigation.md) "메타데이터 패널").
- 2026-12-15 "레코드 보기": 틀린 값의 긴 이유가 ◀ ▶ 줄의 보이지 않는 둘째 줄로 넘어가던 것을 남은 폭에서 "…"로 줄이고 전체 글을 도구 설명으로(결함 413,
  [swing-value-editors.md](swing-value-editors.md) "설명 열").
- 2026-12-16 "레코드 보기": 틀린 값의 이유가 Esc나 포커스 이동으로 편집을 끝낸 뒤에도 남던 것을 편집기가 없어질 때 지움(결함 417,
  [swing-frontend.md](swing-frontend.md) "편집 동작").
- 2026-12-15 "값 패널": 이미지 확대·축소·실제 크기·맞추기, 커서 칸의 행(앱 변경 414, P11, SWT 대조 B-O5, `chromite/port-value-viewers-leftovers`).
- 2026-12-16 "값 패널": 확대 단추가 줄인 제목의 도구 설명이 전체 글(앱 변경 414 검토).
- 2026-12-17 Copy As SQL IN 목록의 값이 SQL 생성과 같은 리터럴(결함 431, `chromite/copy-as-sql-structure-values`).
- 2026-12-18 "표 편의 기능"의 행 번호 열: Ctrl+클릭·Shift+클릭·번호 위로 끌기로 여러 행을 고르고, 번호 열이 혼자 스크롤해 다른 행 옆에 서던 것을
  표를 따르게 고침(결함 442, `chromite/grid-row-selection`).
- 2026-12-19 "표 편의 기능"의 "머리글로 고른 줄과 Shift 키": 행 번호·열 머리글로 고른 줄이 Shift 키에 전체로 남고 움직이는 쪽으로만 스크롤,
  행 번호로 고른 행의 현재 칸이 첫 열(결함 443·445, `chromite/defect-443-grid-shift-arrows`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  머리글·행 번호 누르기 뒤의 키보드 선택과 스크롤, Shift+칸 누르기, 값 패널·레코드 보기·붙여넣기의 시작 칸, Ctrl+A)
- 2026-12-19 "표 편의 기능"에 열 고정, 표시 설정(Options > Query Results "결과 표"), 이진 표시 형식 메뉴(앱 변경 452, P03, `chromite/port-grid-display-settings`).
  회귀 테스트는 실행하지 않았다.
- 2026-12-19 "레코드 보기": 줄바꿈이 있는 값의 두 번 누르기·F2는 값 패널을 연다(결함 462, `chromite/defect-462-f2-line-breaks`,
  [swing-grid-editing.md](swing-grid-editing.md) "줄바꿈이 있는 값"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "레코드 보기": 값 칸이 표의 "공백 문자 표시" 설정을 따름(결함 486, `chromite/defect-486-cursor-view-text`). 확인: PostgreSQL 17에서 `a⏎b`·`c␍⏎d` 행이
  설정을 끈 채 `a b`·`c  d`, 켜면 전에는 그대로 `a b`·`c  d`, 뒤에는 `a¶b`·`c¶d`(표와 같음). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "레코드 보기": 값의 정렬이 표의 숫자·날짜 오른쪽 정렬 설정을 따름(결함 489, `chromite/defect-489-record-view-align`). 텍스트 보기도 같은 원인이라
  함께 고침([swing-grid-navigation.md](swing-grid-navigation.md) "텍스트 보기"). 확인: PostgreSQL 17의 정수·numeric·date·timestamp·time·text 열에서 두 설정의 네 조합마다
  표·레코드 보기·텍스트 보기의 정렬이 같음(전에는 레코드·텍스트 보기가 숫자는 늘 오른쪽, 날짜는 늘 왼쪽). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1223(`chromite/task-1223-copy-binary`): 복사·머리글 포함 복사·Copy As·고급 복사와 레코드 보기의 Ctrl+C가 이진 값을 파일처럼 `0x…`로 전부 씀(위 "긴 LOB 칸"의 "복사·내보내기"). `abab…...`이 값처럼 복사되었다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표의 모든 복사 형식, 행 복제와 위·아래 행 값 복사(LOB를 읽는 코드를 함께 씀), Excel 내보내기의 이진 칸.
- 2026-12-29 작업 1253(`chromite/task-1253-copy-binary-tables`): 커서의 행, 참조 값 고르기, 집계, 배열·구조체 대화상자, Data Compare의 복사가 이진 값을 전부 씀. 집계가 이진 값을 바이트로 비교함(위 "긴 LOB 칸"의 "복사·내보내기").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 그 표들의 Ctrl+C, 집계 패널의 서로 다른 값·최솟값·최댓값·최빈값, 실행 전 바뀔 행 미리 보기(커서와 같은 코드로 행을 읽음).
- 2026-12-29 작업 1254(`chromite/task-1254-variant-bytes`): SQL Server `sql_variant`의 이진 값을 `0x…`로 복사함(위 "긴 LOB 칸"의 "복사·내보내기"). 파일은 그대로다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 그 열의 모든 복사 형식과 집계 패널의 Ctrl+C.
- 2026-12-30 작업 1193(`chromite/task-1193-postgresql-xml`): PostgreSQL의 `xml` 칸이 `[XML]` 대신 글을 보이고 복사함(위 "긴 LOB 칸"의 표 아래). 회귀 테스트는 실행하지 않았다.
