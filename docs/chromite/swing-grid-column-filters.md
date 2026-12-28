# Swing 결과 그리드 열 필터 (머리글 필터·정렬 아이콘, 열 필터 팝업)

## 목적

사용자 요청(2026-11-07): "쿼리결과의 필터 입력 항목을 제거하고 그리드의 각 컬럼에 필터 아이콘을 배치하여 컬럼별 필터를 설정할 수 있도록 수정한다."

- 결과 뷰어 위의 WHERE 입력 줄(`ResultSetFilterBar`)을 없앤다.
- 열 머리글마다 DataGrip 결과 그리드처럼 열 아이콘, 이름, 오른쪽 끝에 필터(깔때기)·정렬 아이콘을 둔다. 깔때기를 누르면 그 열의 필터 팝업이 열린다.
- 필터는 예전 필터 줄처럼 서버에서 건다(쿼리를 다시 읽는다). 읽어 둔 행만 거르지 않는다.

참고 화면: 사용자가 준 DataGrip 결과 그리드 캡처(저장소에 넣지 않음).

## 구조

```
ResultSetViewerPanel (결과 하나)
 ├ JSplitPane
 │  ├ ResultSetGrid
 │  │   └ JTableHeader ← ResultSetHeaderRenderer (열 아이콘 | 이름 … 깔때기 정렬)
 │  └ ResultSetValuePanel
 └ 상태 줄: 행 수, Fetch next/all, [깔때기 "필터: 열1, 열2" ✕] … 선택 집계, [값 패널] [레코드]

깔때기 클릭 → ResultSetColumnFilterPopup (꾸밈 없는 모달리스 JDialog)
  ├ 열 이름·형식, 값 검색
  ├ 값 목록: [ ] NULL 12 / [ ] 값 34 …  모두 선택 · 모두 선택 해제 · "값 N개" 또는 "가장 많은 값 1,000개 · 더 읽기"
  ├ 조건: [선택한 값 | = | ≠ | 포함 | 다음으로 시작 | 다음으로 끝남 | LIKE | > | ≥ | < | ≤ | 범위 | IS NULL | IS NOT NULL] [값] (~ [값])
  └ 모든 필터 지우기 ………… [열 필터 지우기] [적용]
값 목록 읽기 → SQLQueryColumnValues (모델, com.seizia.chromite.model.sql.data)
```

| 클래스·파일 | 새/변경 | 역할 |
|---|---|---|
| `ResultSetHeaderRenderer` (ui.swing) | 새 | Look and Feel 머리글 렌더러를 감싸 열 아이콘을 넣고, 안쪽 테두리로 오른쪽 끝에 깔때기·정렬 아이콘을 그린다. 누른 자리(이름·필터·정렬) 계산, 마우스 올림 바탕 |
| `ResultSetColumnFilterPopup` (ui.swing) | 새 | 열 필터 팝업: 값 목록(서버), 조건, 적용·지우기. 열 제약(`DBDAttributeConstraint`)을 만든다 |
| `ColumnCondition` (ui.swing) | 새 | 형식에 맞는 연산자와, 칸의 글자로 조건 만들기. [쿼리 디자이너](query-designer.md)와 같이 쓴다 |
| `SQLQueryColumnValues` (model.sql) | 새 | 결과 쿼리를 감싼 `GROUP BY`로 열의 서로 다른 값과 행 수를 읽는다(다른 열 필터·검색어 반영, 저장점) |
| `GridFilterMessages` (+ `_ko`) | 새 | 이 기능의 화면 문구 |
| `SQLSemanticProcessor` (model) | 변경 | 드라이버가 결과 열의 테이블 이름을 주지 않을 때(SQL Server) 바인딩이 묶은 테이블로 필터를 원래 SELECT에 넣음(아래 "SQL Server 열 필터") |
| `ResultSetViewerPanel` | 변경 | 필터 줄 제거, 머리글 설치(클릭 자리별 동작, 도구 설명, 2026-11-08 이름 자리 열 선택, 2026-12-19부터 `ResultSetGrid.selectColumns`), 상태 줄의 필터 요약, 값 패널·레코드 단추를 상태 줄 오른쪽으로, 모든 필터 지우기 |
| `ResultSetFilterBar` | 삭제 | WHERE 입력 줄과 기록 |
| `EditorMessages` (+ properties, `_ko`) | 변경 | 필터 줄 문구 `editor_filter_*` 5개 삭제 |
| `UiSizes`, `ChromiteLightLaf/DarkLaf.properties` | 변경 | `Chromite.size.filterBar.padding` 삭제, `Chromite.size.gridHeader.action`(16)·`gap`(4), 색 `Chromite.Table.headerIconForeground`·`headerIconActiveForeground` 추가 |
| `QueryResultsView` | 변경(주석) | 결과 최소 높이 주석에서 필터 줄을 뺌(값 220은 그대로, 아래 "남긴 것") |

`ResultSetGrid`는 고치지 않았다(다른 작업과 겹치는 파일). 머리글 렌더러는 뷰어가 표를 끼울 때 바꾸고, 처음 열 너비가 아이콘 몫보다 좁으면
뷰어가 넓힌다(최대 320, 그리드의 처음 너비 상한과 같음).

## 설계 결정과 이유

### 머리글

- **배치:** 열 아이콘(16) – 이름 – 깔때기(16) – 정렬(16). DataGrip 캡처와 같은 순서다. 아이콘은 늘 보이고 흐린 색(`text.secondary`)이며,
  필터가 걸린 열의 깔때기는 강조색으로 채워 그린다. 정렬한 열의 화살표도 강조색이다(정렬 방향이 보여야 하므로 정렬 아이콘이 상태를 겸한다).
- **그리는 방법:** 렌더러의 테두리 안쪽에 오른쪽 여백을 잡는 테두리를 겹쳐 그 자리에 아이콘을 그린다. Look and Feel의 머리글 테두리(구분선)는 그대로라
  모양이 바뀌지 않고, 열이 좁아지면 이름만 "…"로 준다. 열 너비 맞춤(`ResultSetColumnFit`)도 아이콘 몫을 잰다.
- **아이콘을 Java2D로 그린 이유:** 상태(평소, 필터 있음, 정렬 방향, 마우스 올림, 끔)마다 색이 바뀌어야 하는데 아이콘 팩 SVG는 색이 파일에 들어 있다.
  16 격자 1px 선(0.5 좌표)으로 그려 팩 아이콘과 굵기를 맞췄다. 열 아이콘은 팩의 `column`, 기본 키 열은 `column-pk`(결과의 행 식별자가 기본 키이고 그 열이 키에 들 때).
  DataGrip도 머리글에 자료형 대신 열 아이콘을 쓴다(design-spec "아이콘 요구 사항").
- **누르기:** 깔때기 → 팝업. 정렬 아이콘 → 정렬(오름차순 → 내림차순 → 없음, Ctrl은 정렬에 더함). 이름 자리 → 열 전체 선택(2026-11-08부터, 아래 "머리글 누르기").
  머리글 오른쪽 클릭 메뉴(정렬, 너비 맞춤)와 경계 두 번 누르기(너비 맞춤)는 그대로다.
- **도구 설명:** 이름 자리 "열 이름 (형식) — 누르면 열 선택(Ctrl+클릭하면 선택에 더함, Shift+클릭하면 범위 선택)", 깔때기 "열 필터" 또는 "필터: <SQL 조건>",
  쿼리를 다시 읽을 수 없으면 그 이유, 정렬 아이콘은 다음 동작.
- 쿼리를 다시 읽을 수 없는 결과(GO 배치, 여러 문장, 프로시저 호출)와 다시 읽는 중에는 깔때기를 흐리게(40%) 그리고 누르지 못한다.

### 필터 팝업

- **서버에서 필터:** 팝업은 뷰어의 `DBDDataFilter` 사본에서 그 열의 제약만 바꿔 넘기고, 뷰어는 예전 필터 줄과 같은 경로(`requery` → `DBSDataContainer.readData`,
  방언의 `addFiltersToQuery`)로 첫 행부터 다시 읽는다. 저장하지 않은 편집이 있으면 먼저 버릴지 묻는다(SWT `checkForChanges`).
- **열마다 조건 하나:** 모델의 열 제약이 하나라 조건 콤보의 첫 항목 "선택한 값"이면 값 목록이, 다른 연산자면 값 칸이 필터가 된다. 확인란을 누르면 콤보가
  "선택한 값"으로 돌아간다. 열 사이는 AND다.
- **값 목록 의미:** 고른 값만 남긴다(`IN`). DataGrip 열 필터와 같다. 아무것도 고르지 않으면 이 열의 필터가 없다. 목록을 다 읽었고 모든 값을 골랐으면 같은 결과이므로
  필터를 두지 않는다. NULL은 따로 맨 위에 두고, 고르면 모델이 `IS NULL OR 열 IN (…)`을 만든다. 1,000개보다 많이 고를 수 없다(Oracle `IN` 목록 한도).
- **조건:**

  | 형식 | 연산자 |
  |---|---|
  | 모든 형식 | =, ≠(열의 값 처리기가 지원하면, SWT 필터 메뉴와 같은 기준), IS NULL, IS NOT NULL(늘) |
  | 문자열 | 포함, 다음으로 시작, 다음으로 끝남, LIKE(직접 쓴 패턴). 값 처리기가 LIKE를 지원할 때 |
  | 숫자·날짜 | >, ≥, <, ≤, 범위(BETWEEN). 값 처리기가 > 또는 <를 지원할 때 모두 |

  값 처리기의 지원 목록을 그대로 쓰지 않은 이유: JDBC 숫자·날짜 처리기는 `>`와 `<`만, 대부분의 처리기는 NULL 검사를 목록에 두지 않는다(2026-11-07 SQL Server
  `decimal`·`nvarchar` 열에서 확인). 비교할 수 있는 열이면 ≥, ≤, BETWEEN도 SQL 표준이고, NULL 검사는 어느 열에나 된다.

- **SQL 주입 방지:** 사용자가 쓴 글자는 그대로 SQL에 들어가지 않는다.
  - =, ≠, >, ≥, <, ≤, LIKE, IN은 모델 연산자로 넣고, 모델이 값 처리기와 방언으로 리터럴을 만든다(`SQLUtils.convertValueToSQL`, 문자열은 방언의 `getQuotedString`:
    작은따옴표 두 번, MySQL은 역슬래시도, SQL Server는 `N'…'`).
  - 값은 먼저 열의 값 처리기로 만든다(`getValueFromObject`, 셀 편집기와 같음). 숫자·날짜가 아니면 팝업에 "값이 올바르지 않습니다"를 보이고 적용하지 않는다.
  - 모델 연산자로 나타낼 수 없는 것은 같은 함수로만 조건 글자를 만든다: 포함·시작·끝은 `LIKE <방언 따옴표 패턴> ESCAPE '!'`(PostgreSQL처럼 열이 `ILIKE`를
    지원하면 대소문자 무시), 범위는 `BETWEEN <리터럴> AND <리터럴>`. 모델의 `BETWEEN` 연산자는 두 자리에 같은 값을 넣으므로(`StandardSQLDialectQueryGenerator.getConstraintCondition`) 쓰지 않았다.
  - 포함·시작·끝은 `%`, `_`, `[`(SQL Server 글자 묶음), `!`를 `!`로 이스케이프해 글자 그대로 찾는다. `ESCAPE`는 SQL 표준이라 PostgreSQL·SQL Server·MySQL·Oracle 모두 쓴다.
- **팝업 상태 보관:** 고른 연산자와 입력한 글자는 열 제약의 옵션(`chromite.columnFilter`)에 둔다. 포함·시작·끝·범위는 조건 글자만으로 다시 알아낼 수 없기 때문이다.
  옵션은 SQL에 쓰이지 않고(`DBDAttributeConstraintBase.isDirty`에만 쓰임) 다시 읽을 때 열 이름으로 옮긴다. 오른쪽 클릭 "Filter by Value"나 열 필터 지우기는 옵션도 지운다.
  옵션이 없으면 `IN` 값 배열(확인란), 단일 연산자(값 칸)로 보인다.
- **채운 값 칸**(결함 464, 480): 값 칸은 한 줄 `JTextField`라 LF를 공백으로 바꿔 받는다. Filter by Value로 건 `lf1⏎lf2`의 팝업을 열면 칸에 `lf1 lf2`가
  보인다. 그래서 칸을 채운 글자(Filter by Value로 건 값의 편집 글자, 팝업이 둔 조건 글자)는 칸에 아무것도 치지 않은 동안 칸이 뜻하는 글자다
  (`ResultSetColumnFilterPopup.getText1`). 그대로 적용해도 `= 'lf1 lf2'`로 다른 행을 거르지 않고, 앞뒤를 자르지 않으며(`tail⏎`, ` x `), 빈 문자열 값의
  조건도 다시 걸린다(빈 칸이지만 채운 글자이므로 "값을 입력하십시오."가 아님). 연산자만 바꿔도(≠, 포함 등) 같은 글자다. 칸에 치면(보이는 글자를 다시 쳐도)
  친 글자가 조건이다. 인자가 없는 조건(IS NULL)의 팝업 글자는 칸을 채우지 않으므로 그 뒤 =로 바꾸면 값을 묻는다. 팝업 글자(옵션)에 줄바꿈·공백이 남으므로
  다시 열어도 같다. 저장한 필터의 값과 팝업 글자는 한 줄 칸을 거치지 않고 JSON에 그대로 들어간다(`ResultSetSavedFilters.encodeScalar`, 코드로 확인).
  연산자 조건(Filter by Value, 팝업의 =·≠·>·≥·<·≤)으로 채운 칸은 치기 전까지 글자가 아니라 그 조건의 **값**이다(결함 490, `ColumnCondition.parseValue`).
  칸 편집기가 고치지 않은 글자의 값을 그대로 두는 것과 같다. 글자를 값 처리기로 다시 읽으면 같은 값이 되지 않는 형식이 있기 때문이다: 텍스트 이진 표시 형식은
  제어 바이트를 공백으로 보이고, 16진수로 건 조건을 텍스트 형식에서 다시 열면 칸의 16진수 글자가 그 글자들의 바이트로 읽혔다.
- **친 글자**(결함 480): 문자열 열의 값은 글자 그대로라 친 글자의 앞뒤 공백·탭도 값이다(` x `로 거르면 ` x `인 행). 공백만 친 칸도 값이고 빈 칸만 값이 없다
  (`requireText`). 다른 형식은 값 처리기가 글자를 읽는데 앞뒤 공백을 받지 않으므로 친 글자의 앞뒤를 자른다(`parseValue`): 숫자는 ` 5 `를 읽지 못하고
  (`DBValueFormatting.convertStringToNumber`, `Long.valueOf`), 참거짓은 ` true `가 거짓이 된다(`JDBCBooleanValueHandler`, `Boolean.valueOf`).
  공백만 친 숫자·날짜 칸은 전처럼 "값을 입력하십시오."다. 칸 편집기도 글자를 자르지 않고 값 처리기에 넘긴다(`ResultSetEditModel.parseObject`).
  LIKE·포함·시작·끝은 전에도 자르지 않았다.
- **값 목록의 글자**(결함 480): 값은 결과 표의 칸과 같은 한 줄 글자로 보인다(`ResultSetDisplayOptions.toCellText`: 줄바꿈은 공백, "공백 문자 표시"를 켜면
  `¶`·`·`·`»`, 결과 연결의 설정). 확인란 글자는 줄바꿈을 그리지 않아 `a⏎b`가 `ab`인 값과 같아 보였다. 검색과 고른 값은 원래 값이다.
- **이진 값**(결함 481): binary·varbinary·SQL Server `rowversion`(`timestamp`) 열의 값 칸 글자는 열의 값 처리기가 지금의 이진 표시 형식(텍스트 / 16진수 / Base64,
  [swing-options.md](swing-options.md))으로 바이트로 만들고, 조건은 방언의 이진 리터럴이다(SQL Server `rv = 0x00000000000007D4`). 16진수·Base64 형식에서는 그리드에 보이는 글자를 그대로 넣으면 같은 행이다(텍스트 형식은 아래).
  SQL Server `timestamp`는 이름과 달리 binary(8)이므로 그 형식 번호는 드라이버가 알리는 `BINARY`다(`SQLServerDataType.getDataTypeIDByName`).
  - 16진수 형식의 글자는 앞에 `0x`·`0X`가 있어도 된다(결함 490, `BinaryFormatterHex.toBytes`). SQL Server·MySQL이 이진 값을 `0x…`로 보여 그렇게 치기 때문이다
    (전에는 `x`를 숫자로 읽어 `0x07D1`이 `0xFF07D1` 같은 다른 바이트였다). 같은 읽기를 저장한 필터 읽기와 데이터 가져오기(글자를 이진 열에 넣기)도 쓴다.
    이진 칸에는 칸 편집기가 없고, 값 패널은 16진수 덤프를 읽기 전용으로 보이며, 붙여넣기는 이진 칸을 건너뛴다. 결과 표에서 친 글자가 이 읽기에 닿는 곳은 열 필터 팝업이다.
  - 16진수 숫자가 아닌 글자(공백, 다른 문자의 숫자, 전각 글자 포함)와 홀수 개의 숫자는 받지 않는다(결함 492, `BinaryFormatterHex.toBytes`가
    `IllegalArgumentException`, `JDBCContentBytes`가 `DBCException`으로 알림). 팝업은 "값이 올바르지 않습니다: 0x12G4"를 보이고 조건을 걸지 않는다.
    전에는 아닌 글자를 다른 바이트로(`0x12G4` → `0x12F4`), 홀수 개는 마지막 숫자를 버리고(`0x123` → `0x12`) 읽어 조용히 0행이었다.
    홀수 개를 앞에 0을 붙여 읽지 않는 것은 서버가 글자를 이진 값으로 바꿀 때와 같다: SQL Server `CONVERT(varbinary(4), '0x123', 1)`, PostgreSQL
    `decode('123', 'hex')`·`'\x123'::bytea`, MySQL `X'123'`은 오류다. SQL 리터럴 `0x123`(SQL Server·MySQL)과 Oracle `HEXTORAW('123')`은 `0x0123`이지만,
    잘못 친 숫자 하나를 짐작으로 채우지 않는다. 저장한 필터의 글자가 지금 형식으로 읽히지 않으면 전처럼 글자 그대로 둔다(`ResultSetSavedFilters.decodeScalar`,
    데이터베이스가 바꿀 수 있으면 바꿈). 데이터 가져오기는 그 값을 오류로 알린다(코드로 확인).
    방언의 16진수 하위 형식(`x'…'`, DB2·Firebird·HANA의 `BinaryFormatterHexString`)은 앞뒤를 둘 다 있을 때만 떼고 읽는다(결함 492: 끝을 두 글자 더 잘라
    `x'0102'`이 `01`이었다). 지금 이 형식으로 글자를 읽는 곳은 없다(방언 형식은 SQL 글자를 만들 때만 쓴다).
  - Base64 형식의 글자는 RFC 4648 기본 문자(`A-Z a-z 0-9 + /`)만 받는다(결함 510, `BinaryFormatterBase64.toBytes`가 `IllegalArgumentException`,
    `JDBCContentBytes`가 `DBCException`). 팝업은 "값이 올바르지 않습니다: AQ#D"를 보이고 조건을 걸지 않으며, 칸 값 설정은 "vb의 값이 잘못됨: Invalid
    Base64 character '#' at position 3"이다. 전에는 아닌 글자를 건너뛰고 네 글자가 안 되는 끝 묶음을 버려, 오타 `AQ#D`·한 글자 `A`·`가나`·`=` 없는 `AQI`가
    빈 값(`vb = 0x`, 빈 값의 행만 보임)이 되고 `AQ==AQ==`는 `0x0101`, `AR==`는 `0x01`이었다.
    - 공백·탭·줄바꿈은 건너뛴다. 이 앱은 Base64를 한 줄로 보이지만 PostgreSQL `encode(…, 'base64')`는 76글자마다 줄을 바꾸고, PostgreSQL `decode`와
      SQL Server `xs:base64Binary`도 이 글자를 건너뛴다. 팝업의 한 줄 칸은 붙여 넣은 줄바꿈을 공백으로 바꾼다(`JTextField`의 `filterNewlines`).
      다른 공백(줄바꿈 없는 공백 U+00A0 등)은 받지 않는다.
    - 네 글자가 안 되는 끝 묶음은 `=`로 채워야 한다(`AQI=`는 `0x0102`, `AQI`는 "Missing Base64 padding"). 이 형식이 보이는 글자는 늘 채워져 있고,
      PostgreSQL `decode`("invalid base64 end sequence")와 SQL Server `xs:base64Binary`도 채우지 않은 글자를 받지 않는다. 받으면 글자 하나를 빠뜨린
      오타가 다른 바이트가 된다(`AQID`에서 하나 빠진 `AQI`가 `0x0102`). 16진수 형식이 홀수 개의 숫자를 받지 않는 것과 같다(결함 492). `=`는 마지막
      묶음을 네 글자로 채우는 개수여야 하고(`AQ=`·`AQID====`는 아님) 끝에만 올 수 있다(`AQ==AQ==`를 PostgreSQL은 `0x0101`, SQL Server는 `0x01`로
      달리 읽는다).
    - 마지막 묶음이 한 글자이거나(`A`), 마지막 글자가 마지막 바이트 뒤에 0이 아닌 비트를 가지면(`AR==`, 바른 글자는 `AQ==`) 받지 않는다. 형식이
      보이는 글자로는 생기지 않는 글자이고 SQL Server `xs:base64Binary`도 받지 않는다(PostgreSQL은 `AR==`를 `0x01`로 읽는다, RFC 4648 3.5).
  - 오른쪽 클릭 "Filter by Value"는 이진 칸에서 표가 가진 바이트로 =·≠를 건다(결함 490, `ResultSetViewerPanel.fillFilterMenu`, 내보내기와 같은
    `ResultSetCellContent.getCompleteBytes`). 칸의 값이 값 패널용 내용이라 전에는 값 항목이 없었다(SQL Server는 빈 하위 메뉴, PostgreSQL은 IS NULL만).
    LOB처럼 표에 바이트가 다 없는 칸은 전처럼 값 항목이 없다. 메뉴 글자는 칸 글자이지만 조건은 바이트다.
  - **텍스트 형식에서 친 글자**는 바이트를 다 나타내지 못한다(텍스트 형식에 남는 한계. SQL Server 연결은 기본값이 16진수라 텍스트를 고르지 않으면
    해당하지 않는다, 결함 500, [swing-options.md](swing-options.md) "이진 값 표시 형식의 기본값"). 글자 하나가 바이트 하나이고
    `GeneralUtils.convertToString`이 0x00–0x1F·0x7F–0xA0을 공백으로 보이므로, 그 바이트가 든 값은 칸 글자로 다시 만들 수 없다(`0x01`과 `0x20`이 같은
    공백). 0x20–0x7E와 0xA1–0xFF만 든 값은 같은 바이트가 된다(결함 492: `GeneralUtils.convertToBytes`가 글자 c를 바이트 c로 바꾸는 `convertToString`의 역.
    전에는 128 이상을 `-(c-127)`로 바꿔 `Ñ` 0xD1이 0xAE였다). 0xFF보다 큰 글자(한글 등)는 바이트 하나가 아니라 받지 않는다(결함 510,
    `GeneralUtils.convertToBytes`가 `IllegalArgumentException`. 팝업은 "값이 올바르지 않습니다: 가". 전에는 아래 바이트만 남아 `가`가 `0x00`이었다).
    숫자가 아닌 형식이라 친 글자의 앞뒤 공백도 잘린다. 결과 표가 줄여 보인 긴 값(끝의 `...`, "이진 값 길이")은 어느 형식이든 칸 글자로 같은 값을 만들 수 없다.
    이런 값은 Filter by Value나 16진수·Base64 형식으로 건다.
- **창:** 꾸밈 없는 모달리스 `JDialog`(테두리 `PopupMenu.border`, 바탕 `PopupMenu.background`). `JPopupMenu` 안의 콤보는 목록을 고르는 순간 메뉴가 닫히는 문제가 있어서다.
  앱 안의 다른 곳을 누르거나 Esc로 닫히고(다른 앱으로 갔다 와도 남음, 고른 값을 잃지 않게), Enter는 적용이다. 같은 열의 깔때기를 다시 누르면 닫힌다(포커스를 잃어 닫힌 직후의 클릭으로 다시 열지 않음). 한 번에 하나만 연다.
  머리글 칸 아래 오른쪽 끝에 맞춰 열고, 화면 아래가 모자라면 위로 연다.

### 값 목록을 서버에서 읽는 방법 (`SQLQueryColumnValues`)

- SWT 값 목록(`GenericFilterValueEdit.loadAttributeEnum`, 2026-11-07 삭제 전 `plugins/…ui.editors.data/…/valuefilter/GenericFilterValueEdit.java:335`)은
  테이블 열의 `DBSAttributeEnumerable.getValueEnumeration`(`JDBCTableColumn.java:180`, `SELECT 열, count(*) FROM 테이블 GROUP BY 열`)을 쓴다.
  이것은 테이블 전체의 값이라 쿼리의 WHERE·조인·다른 열 필터를 따르지 않아, 고르면 0행이 되는 값이 섞이고 계산 열·별칭 열에는 쓸 수 없다.
- 그래서 **지금 결과의 쿼리를 감싸 묶는다**(SWT 그룹 패널 `GroupingResultsContainer`가 쓰는 모델 `SQLGroupingQueryGenerator` 재사용):
  1. 다른 열의 조건(이 열의 조건은 뺌)과 검색어(이 열의 `LIKE`/`ILIKE` 제약, 값은 방언 따옴표)를 결과를 다시 읽을 때와 같은 `addFiltersToQuery`로 쿼리에 넣는다.
     엑셀 자동 필터처럼 다른 열의 필터를 따른 값만 보인다.
  2. 바깥 `ORDER BY`를 JSQLParser로 지운다(TOP·LIMIT·OFFSET·FETCH가 없을 때). SQL Server가 파생 테이블 안의 ORDER BY를 거부하기 때문이다(`SQLQueryTransformerCount`와 같은 처리).
  3. `SELECT src.열, COUNT(*) FROM (쿼리) src GROUP BY src.열 ORDER BY count DESC`(CTE는 생성기가 쿼리 안에 넣음). 행이 많은 값부터 1,000개 + 1행을 읽어 더 있는지 안다.
  4. 새 `SQLQueryDataContainer`로 결과와 같은 실행 문맥·스크립트 문맥에서 `FLAG_REFRESH`로 읽는다. 쿼리 매개변수를 다시 묻지 않고, 행 수 제한은 방언 경로(`DBUtils.makeStatement`)다.
     값은 열의 값 처리기로 읽으므로(`fetchValueObject`) 그대로 필터 값(`IN`)이 된다.
- **같은 실행 문맥인 이유:** 임시 테이블, 세션 설정, 현재 DB가 결과와 같아야 한다. 수동 커밋 문맥에서 값 읽기가 실패하면 그 읽기만 되돌린다.
  PostgreSQL이 문장 하나가 실패하면 열린 트랜잭션 전체를 못 쓰게 만들기 때문이다. 방법은 결과 표 저장(앱 변경 290)·데이터 전송 원본(291)과 같다.
  - 읽기 전 트랜잭션에 잃을 것이 없었으면(`QMUtils.isNothingToLose`, [transactions.md](transactions.md) "앱이 통째로 롤백해도 되는 트랜잭션") 저장점 없이 읽고, 끝에서
    트랜잭션 전체를 롤백한다. 그 트랜잭션은 앱의 읽기만 든 것이라 잃는 것이 없고, 손대지 않은 창에 열린 트랜잭션이나 중단된 트랜잭션을 남기지 않는다.
    저장점을 두지 않는 이유: 저장점 자체가 Oracle에서는 ACTIVE 트랜잭션을, SQL Server에서는 `BEGIN TRAN`(확인 질의가 "변경 있음"으로 봄)을 남겨, 아무것도
    없던 창에서 값 목록을 열 때마다 열린 트랜잭션이 보이고 닫을 때 물었다(아래 표).
  - 쥐었으면 저장점을 드라이버에 직접 만들어 보고(`supportsSavepoints()`는 JDBC에서 늘 거짓), 실패하면 그 저장점까지만 되돌린다. 만들 수 없는 드라이버에서는
    아무것도 되돌리지 않는다. 놓기가 없는 드라이버(Oracle·SQL Server)에서 놓기 실패는 디버그 로그만 남긴다.
  - 수동 커밋에서는 읽는 동안 연결을 쥐어, 같은 세션에서 사용자가 실행하는 문장이 그 뒤로 기다린다([transactions.md](transactions.md) "앱의 저장점과 그 사이의 문장").
  - 자동 커밋에서 사용자가 `BEGIN`으로 연 트랜잭션은 PostgreSQL에서만 저장점으로 지킨다([transactions.md](transactions.md) "앱이 보낸 문장의 실패").
  - 사용자 트랜잭션의 변경을 커밋하거나 되돌리지 않는다(트랜잭션 안전 규칙: 모드·연결은 바꾸지 않음). 판단에 확인 질의 1번이 든다(이미 변경을 쥔 것으로
    알려진 트랜잭션은 질의 없음).
  - 2026-12-07 앱 변경 294 B 전에는 `supportsSavepoints()`가 참일 때만 저장점을 두어 실제로는 없었고, PostgreSQL에서 값 읽기가 실패하면 사용자의 트랜잭션이
    중단된 채 남았다.
- **확인(앱 변경 294 B, 2026-12-07, 시험 VM, 앱 변경 294 A와 함께 빌드).** 실패하는 읽기: 다른 연결이 하위 질의 표에 둘째 행을 커밋해 값 읽기
  (`(SELECT d FROM …) AS z` 열)가 "하위 질의가 둘 이상의 행" 오류로 실패하게 함. 실패 뒤 창에서 SELECT를 실행했다.

  저장한 변경(커밋하지 않음)이 있는 창, 실패하는 읽기:

  | DB | 고치기 전 | 고친 뒤 |
  |---|---|---|
  | PostgreSQL | 서버 `idle in transaction (aborted)`, 다음 SELECT가 25P02로 실패, 저장한 변경은 쓸 수 없음 | 서버 `idle in transaction`, 같은 트랜잭션 ID, 변경과 잠금 그대로, 다음 SELECT 성공 |
  | Oracle(ORA-01427)·SQL Server(512) | 변경 그대로, 다음 SELECT 성공 | 같음, 같은 트랜잭션(놓기 실패의 처리는 코드로만 확인) |
  | MariaDB | 대조만: 저장 뒤 다시 읽기의 스냅숏 때문에 값 읽기가 실패하지 않음. 변경 그대로 | 같음 |

  아무것도 열리지 않은 창(조회 → 쿼리 > 커밋 뒤). 294 A만, 늘 저장점을 둔 첫 B(294 A와 함께), 고친 B(294 A와 함께):

  | DB | 경우 | 294 A만 | 첫 B | 고친 B |
  |---|---|---|---|---|
  | PostgreSQL | 성공 | 조회 트랜잭션 · 잠금 유지(서버 `idle in transaction`, 표 AccessShareLock) | 같음 | 같음 |
  | PostgreSQL | 실패 | "열린 트랜잭션 (문장 0개)", 서버 `idle in transaction (aborted)`, 다음 SELECT 25P02 | 없음(서버 `idle in transaction`, 잠금 없음) | 없음, 서버에 트랜잭션 없음, 다음 SELECT 성공 |
  | Oracle | 성공·실패 | 없음(`v$transaction` 없음) | "열린 트랜잭션 (문장 0개)", 닫을 때 물음, `v$transaction` ACTIVE | 없음(`v$transaction` 없음) |
  | SQL Server | 성공·실패 | 없음(`@@TRANCOUNT` 1, 잠금 0, 확인 질의는 비었다고 봄) | "열린 트랜잭션 (변경 있음)", 닫을 때 물음(잠금 0) | 없음(실패 뒤에는 `@@TRANCOUNT` 0) |
  | MariaDB | 성공 | 조회 트랜잭션 · 잠금 유지(`innodb_trx` RUNNING) | 같음 | 같음 |
  | MariaDB | 실패 | "열린 트랜잭션 (문장 0개)", ALTER 대기 | "열린 트랜잭션 (문장 0개)", ALTER 통과 | 없음, ALTER 통과 |
- **화면 순서:** 값 순서(문자열은 대소문자 무시, 그 밖은 `DBUtils.compareDataValues`), NULL은 맨 위. 표시 글자는 그리드와 같은 `DBDDisplayFormat.UI`.
- **검색:** 문자열 열은 서버에서 다시 읽는다(입력 뒤 300ms). 다른 형식은 읽은 값의 표시 글자에서 찾는다. 고른 값은 검색과 관계없이 남는다.
- **더 읽기:** 1,000개를 넘으면 "가장 많은 값 1,000개 · 더 읽기", 누르면 1,000개씩 늘려 다시 읽는다.
- **값 목록을 보이지 않는 경우:** LOB·이진·구조·배열 형식(묶거나 같음 비교를 못 함), 이름이 같은 열이 있는 결과(바깥 쿼리에서 가리킬 수 없음), 쿼리가 아닌 결과. 이유를 보이고 조건만 쓴다.
  쿼리를 감쌀 수 없어 실패하면(예: SQL Server에서 이름 없는 열) 오류를 목록 아래에 보이고 조건은 그대로 쓸 수 있다.
- 읽기는 결과의 실행 문맥에서 `DataSourceJob`으로 하고, 팝업을 닫거나 다시 검색하면 앞의 읽기를 취소한다.

### 필터 요약

- 필터가 있을 때만 상태 줄(행 수 옆)에 강조색 깔때기와 "필터: 열1, 열2", ✕(모든 필터 지우기)를 보인다. 도구 설명은 전체 SQL 조건이다.
- 줄을 새로 두지 않은 이유: 필터 줄을 없앤 자리에 다시 줄을 두면 결과 영역이 그만큼 줄고, 상태 줄은 이미 "(필터됨)" 행 수를 보이는 곳이라 함께 읽힌다.
  (폭이 모자라도 상태 줄은 한 줄이고 요약이 줄임표로 줄어든다, 아래 "상태 줄이 좁을 때".)
  어느 열에 필터가 있는지는 머리글의 강조색 깔때기로도 보인다.
- 그리드 오른쪽 클릭의 "Filter by Value"와 "Clear Filter"는 그대로 두었다(Clear Filter = 모든 필터 지우기).

### 필터 줄과 함께 없앤 것

- `ResultSetFilterBar`(WHERE 입력, 쿼리별 기록 20개), 문구 `editor_filter_hint`·`editor_filter_apply`·`editor_filter_apply_tip`·`editor_filter_clear_tip`·`editor_filter_not_available`
  (영어·한국어), 치수 키 `Chromite.size.filterBar.padding`(`UiSizes.FILTER_BAR_PADDING`), 뷰어의 `applyWhere`·`getQueryText`(기록 키),
  다시 읽을 때 `DBDDataFilter.setWhere`를 옮기던 줄(이제 WHERE 글자를 넣는 곳이 없음). `filter` 아이콘은 개체 탐색기 필터가 계속 쓴다.
- 값 패널·레코드 단추는 필터 줄 오른쪽에 있었으므로 상태 줄 오른쪽(선택 집계 뒤)으로 옮겼다. F7과 오른쪽 클릭 메뉴는 그대로다.

## upstream 대비 변경점

- upstream(SWT) 결과 뷰어의 필터는 필터 줄(WHERE 글자, `ResultSetFilterPanel`)과 열 머리글 메뉴의 값 필터(`FilterValueEditPopup`)다. Chromite Swing은 WHERE 줄을 없애고
  열마다 머리글 팝업으로만 건다. 값 목록은 테이블 열 열거 대신 지금 쿼리를 감싸 읽는다(위 이유).
- 모델에 `SQLQueryColumnValues`(새 Chromite 파일)를 더했다.
- upstream 모델 파일 `SQLSemanticProcessor`를 고쳤다(아래 "SQL Server 열 필터").

### SQL Server 열 필터 (모델 수정, 근본 원인)

- 증상: SQL Server에서 `SELECT * FROM dbo.chr_colfilter_items ORDER BY id` 결과에 열 필터를 걸면 "The ORDER BY clause is invalid in views, inline functions,
  derived tables…"로 다시 읽기가 실패했다. 예전 그리드 오른쪽 클릭 "Filter by Value"도 같았다(WHERE 글자 필터 줄은 열 조건이 없어 이 경로를 타지 않았다).
- 원인(근거: EDT 에이전트로 결과 바인딩을 읽음): SQL Server JDBC 드라이버는 결과 열의 테이블 이름을 주지 않는다(`getMetaAttribute().getEntityName()` = 빈 글자,
  `getEntityMetaData()` = null). 결과 바인딩은 쿼리에서 테이블을 찾아 열을 묶었지만(`getEntityAttribute()` = `id`, `name` …),
  `SQLSemanticProcessor.getConstraintTable`·`isValidTableColumn`은 드라이버의 테이블 이름만 보고 "열의 테이블을 모름"으로 판단해 WHERE를 넣지 않고 쿼리를 감쌌다
  (`SELECT * FROM (원래 쿼리) z_q WHERE …`). SQL Server는 파생 테이블 안의 ORDER BY를 거부한다.
- 수정: 드라이버 테이블 이름이 없으면 바인딩이 묶은 테이블 열의 테이블을 쓰고, 그 열 이름이 결과 열 이름과 같을 때만(별칭이 아닐 때, upstream #6927의 뜻) 원래 SELECT에 WHERE를 넣는다.
  PostgreSQL처럼 드라이버가 테이블 이름을 주는 경우는 그대로다.
- ~~남은 것: 별칭·계산 열에 필터를 걸면 여전히 감싸므로 SQL Server에서 원래 쿼리에 ORDER BY가 있으면 실패한다.~~ 2026-11-08 고침: 감쌀 때 ORDER BY를
  바깥으로 옮긴다(아래 "정렬과 쿼리의 ORDER BY").
- ~~정렬 관찰(바꾸지 않음): 원래 쿼리에 ORDER BY가 있으면 머리글 정렬은 그 뒤에 덧붙는다.~~ 2026-11-08 고침: 머리글 정렬이 쿼리의 ORDER BY를 바꾼다(아래).

### 별칭이 있는 열 (2026-12-28, 작업 967)

- 증상: 테이블에 자기 열 `b`가 있는데 쿼리가 `SELECT id, a AS b`처럼 다른 열에 그 이름을 주면, 필터가 오류 없이 다른 행을 보였다. 원인은 다섯이고 모두 한 열의
  이름을 자리마다 따로 정한 것이다.

  | 자리 | 전 | 지금 |
  |---|---|---|
  | 값 여럿이나 값과 NULL을 고른 조건의 둘째 항(PostgreSQL, SQL Server, 값 여럿의 `=`는 MySQL·MariaDB도) | `a IS NULL OR f.b IN (10)` | `a IS NULL OR a IN (10)` |
  | 감싼 쿼리의 조건과 정렬(MySQL, MariaDB) | `SELECT * FROM (… a AS b …) z_q WHERE a = 10`(드라이버가 주는 테이블 열 이름) | `WHERE b = 10` |
  | `WITH`가 있는 쿼리(모든 DB) | 바깥 SELECT에 `WHERE b = 10`을 넣음: `b`는 `WITH` 쿼리의 열 b | 이름이 결과와 같은 열을 가리킬 때만 넣고, 아니면 `WITH … SELECT * FROM (SELECT …) z_q WHERE b = 10` |
  | 다시 읽은 결과가 필터를 이어받기 | 테이블 열 이름만 견줌: `a+0 AS b, b AS x`에서 x의 필터를 잃어 새로 고치면 모든 행이 보임 | 이름과 별칭을 견주고, 없으면 이름만 |
  | 저장한 필터·최근 필터 | 저장은 테이블 열 이름, 찾기는 결과 열 이름: `a AS b`의 조건이 빠지고, `a AS b, b AS a`에서는 다른 열에 붙음 | 같은 이름끼리 견주고 별칭도 저장함([swing-saved-filters-virtual-columns.md](swing-saved-filters-virtual-columns.md) "저장 형식") |

- 규칙: 한 조건의 모든 항은 첫 항의 이름(형 변환 포함)을 그대로 쓴다. `getConstraintCondition`이 테이블 이름 대신 그 이름을 받는다. 감싼 쿼리의 바깥에는 결과 열의
  이름만 있으므로 드라이버가 준 이름이 아니라 별칭을 쓴다.
- `WITH`를 앞에 둔 채 그 뒤의 SELECT만 감싸는 까닭: SQL Server는 파생 테이블 안의 `WITH`를 받지 않는다.
- 확인: 여섯 DB(PostgreSQL, SQL Server, MariaDB, MySQL, Oracle, SQLite)에서 열 `id, b, a`인 표로, 조건 아홉 가지(IN, 값과 NULL, 값 여럿의 `=`, `=`, `<>`, IS NULL,
  IS NOT NULL, BETWEEN, 글자는 LIKE도)와 정렬을 넣은 쿼리와 감싼 쿼리로 실행해 고른 열의 값으로 셈한 행과 견줌. 값 목록과 행 수 세기, 다시 읽기, 최근 필터도 같은 DB에서 확인.
- 남은 것:
  - 조인한 두 테이블에 같은 이름의 열이 있으면 조건은 "열이 모호함" 오류로 거절된다(Oracle은 감싸서 됨). 오류가 보이고 결과는 그대로다. 첫 테이블의 이름을 붙이면
    자기 조인에서 말없이 다른 쪽을 고르므로 붙이지 않았다.
  - `WITH` 쿼리가 읽는 테이블과 이름이 같고 열 이름을 서로 바꾸는 경우(`WITH t AS (SELECT a AS b, b AS a FROM t) SELECT b FROM t`)는 확인하지 않았다.
  - SQL Server에서 `WITH`가 있는 결과의 "행 수 세기"는 전처럼 실패한다(전체를 감쌈).
  - `WITH q AS (SELECT id, a AS c …) SELECT id, c AS b FROM q`처럼 `WITH` 쿼리의 열에 다른 이름을 주면 그 열의 값 목록은 전처럼 "열 b가 없음" 오류로 거절된다(MariaDB와 MySQL은
    됨). 필터는 된다.

## 정렬과 쿼리의 ORDER BY (2026-11-08)

후속 과제 #73(SQL Server 별칭·계산 열 필터)과 #75(머리글 정렬이 ORDER BY 뒤에 붙어 순서가 그대로)다.

### 증상과 근본 원인

- **#73:** SQL Server에서 `SELECT id, name, price * qty AS total FROM … ORDER BY id DESC` 결과의 `total`에 필터를 걸면 "The ORDER BY clause is invalid in views,
  inline functions, derived tables…"(오류 1033)로 다시 읽기가 실패했다. 계산 열·별칭 열은 WHERE에 넣을 수 없어 모델이 쿼리를 감싸는데
  (`StandardSQLDialectQueryGenerator.getWrappedFilterQuery`: `SELECT * FROM (원래 쿼리) z_q WHERE …`), 원래 쿼리의 ORDER BY가 파생 테이블 안에 남았다.
  SQL Server는 TOP·OFFSET·FOR XML 없는 파생 테이블의 ORDER BY를 거부한다. PostgreSQL·Oracle은 받아들이지만 바깥 결과의 순서는 SQL이 보장하지 않는다.
  같은 원인으로 실패하던 다른 경로: 설정 "필터를 늘 하위 쿼리로"(`SQL_FILTER_FORCE_SUBSELECT`), UNION 쿼리의 필터(평범한 SELECT가 아니라 늘 감쌈).
- **#75:** 머리글 정렬은 `SQLSemanticProcessor.addOrderByClause`가 쿼리의 ORDER BY **뒤에** 덧붙였다(upstream). `ORDER BY id` 결과를 `name`으로 정렬하면
  `ORDER BY id, "name"`이 되어 보이는 순서가 바뀌지 않았다. 쿼리를 감싸는 경로도 안쪽 ORDER BY를 남기고 바깥에 정렬을 붙였다.

### 결정과 설계

- **머리글 정렬은 쿼리의 ORDER BY를 바꾼다**(주 에이전트 결정). 그 결과를 다시 읽는 동안에만 바꾸고, 쿼리 글자(편집기)는 그대로다. 정렬을 없애면 쿼리의 순서로 돌아간다.
- **정렬은 쿼리가 돌려주는 행을 바꾸지 않는다.** ORDER BY가 행을 고르는 쿼리(TOP·LIMIT·OFFSET·FETCH, PostgreSQL `DISTINCT ON`,
  `SQLSemanticProcessor.isOrderDecidingRows`)는 ORDER BY를 바꾸면 다른 행이 나온다. 그래서 그 ORDER BY는 그대로 두고 쿼리를 감싸 바깥에서 정렬한다
  (`SELECT * FROM (SELECT TOP 300 … ORDER BY id) z_q ORDER BY z_q.price DESC`, `getQueryWithAppliedFilters`). 필터 조건은 예전처럼 쿼리 안에 넣는다
  (정렬 여부에 따라 필터가 거르는 행이 달라지지 않게). WITH 절이 있는 쿼리는 SQL Server가 파생 테이블로 받지 않아 예전처럼 ORDER BY 뒤에 덧붙인다(`isSortedOutside`).
- **감쌀 때 ORDER BY를 바깥으로 옮긴다**(`SQLSemanticProcessor.moveOrderByOutside`): 안쪽 쿼리에서 ORDER BY를 지우고, 각 항목을 파생 테이블의 결과 열 참조로 바꿔
  바깥에 둔다. 이름은 SQL과 같은 순서로 찾는다: 결과 별칭 → 고른 열(`p.id`처럼 테이블 이름·별칭이 붙으면 그 테이블의 열) → `*`·`t.*`의 열 → 별칭이 있는 같은 식 → 열 번호(`ORDER BY 2`).
  UNION은 ORDER BY가 이미 결과 열 이름이라 그대로 옮긴다. 머리글 정렬이 있으면 옮기지 않고 지운다(정렬이 바꾸므로).
  ORDER BY가 행을 고르면 안쪽에 남긴다(TOP·OFFSET이 있으면 SQL Server도 받음).
- **결과에 없는 것으로 정렬하는 ORDER BY**(`ORDER BY name`인데 `name`을 고르지 않음, 2026-11-08 evening #23): 정렬 값을 안쪽 SELECT의 숨은 열
  (`name AS z_o1`)로 더하고 바깥은 그 열로 정렬한다. 숨은 열이 결과에 보이지 않도록 바깥 열 목록을 `SELECT *` 대신 원래 결과 열로 쓴다
  (`SELECT z_q.id, z_q.total FROM (SELECT id, price * qty AS total, name AS z_o1 FROM …) z_q WHERE total > 3000.0 ORDER BY z_q.z_o1`,
  `SQLSemanticProcessor.WrappedQuery.outerColumns`). `TOP 100 PERCENT`나 `OFFSET 0 ROWS`로 안쪽 ORDER BY를 살리는 방법은 SQL Server가 받지만
  바깥 결과의 순서를 보장하지 않아 쓰지 않았다. 바깥 열 목록을 만들 수 없는 쿼리(UNION, DISTINCT, `*`·`t.*`, 별칭 없는 식)와 SQL을 읽지 못하는 쿼리는
  예전처럼 ORDER BY를 안쪽에 남긴다. DISTINCT는 숨은 열이 행을 바꾸고, 이름 없는 식은 SQL Server 파생 테이블이 어차피 받지 않는다(오류 8155).
- **상태 줄 정렬 요약:** 정렬이 있으면 필터 요약 옆에 강조색 정렬 화살표와 "정렬: name ↓ ✕"를 보인다. 서버에서 다시 읽은 정렬이 쿼리의 ORDER BY를 바꿨으면
  "정렬: name ↓ · ORDER BY 대신"이고 도구 설명이 바뀐 ORDER BY를 보인다("… 쿼리의 ORDER BY id 대신 이 열로 정렬해 다시 읽었습니다…"). 표 안 정렬(모두 읽은 결과)과 행을 고르는
  쿼리의 정렬은 "정렬: …"만 보이고 도구 설명이 그 방식(표 안에서 / 다시 읽음)을 말한다. ✕("쿼리 순서로 되돌리기")는 정렬을 없애고 쿼리를 그 순서로 다시 읽는다
  (머리글 오른쪽 클릭의 "Clear Sorting"과 같은 동작). 바꾼 ORDER BY는 모델의 `SQLSemanticProcessor.getReplaceableOrderBy`로 알아낸다(UI는 SQL을 직접 파싱하지 않음).
  문구는 짧게 했다("· replaces ORDER BY").
- **상태 줄이 좁을 때**(2026-12-12, 앱 변경 #331): 상태 줄은 폭과 관계없이 한 줄이다(`ResultSetViewerPanel.StatusLineLayout`). 앞쪽(←·→와 따라간
  테이블 이름, 행 수, 다음 행·모두 가져오기·행 수 세기 링크, 필터 요약, 정렬 요약)은 왼쪽부터, 뒤쪽(선택 집계, 값 패널·레코드·텍스트·차트·공간·참조·집계
  단추)은 오른쪽 끝부터 놓는다. 다 들어가면 가로 자리와 간격은 전과 같다(왼쪽 간격 4, 오른쪽 간격 2). 세로로는 양쪽의 모든 칸이 줄 안쪽 높이의
  한가운데 한 선에 맞춘다(앱 변경 #333). 쪽마다 그 쪽의 가장 높은 칸에 맞추면, 보기 단추로 줄만큼 높은 오른쪽보다 글자와 링크뿐인 왼쪽이 3~4픽셀 위에
  그려진다. 한 선에 맞추면 같은 종류의 칸(글자, 링크 단추, 보기 단추)은 어느 쪽에 있든, 요약 안에 있든 글자 기준선이 같고, 나중에 더하는 칸도 같은 선을 따른다.
  줄의 높이는 그대로다(가장 높은 칸과 여백).
  모자라면 아래 순서로 하나씩, 앞의 것이 다 없어진 뒤 다음 것을 줄인다. 글자는 Swing의 줄임표(`...`)로 잘린다. 순서는 이 줄이 다른 곳에서도 보이는 것부터다.
  1. 정렬 요약, 2. 필터 요약: 바로 위 머리글의 정렬 화살표·강조 깔때기가 늘 같은 것을 보이고, "(필터링됨)"은 행 수에 남는다. 필터 조건은 깔때기
     도구 설명, ✕는 머리글 메뉴 Clear Sorting과 표 메뉴 Clear Filter. 요약 안에서는 글자가 먼저 줄고 아이콘·✕가 마지막에 오른쪽부터 잘린다.
  3. 선택 집계: 집계 패널(집계 단추)이 같은 값을 열마다 보인다. 그 패널은 기본으로 닫혀 있어 늘 보이는 머리글보다 뒤다.
  4. 따라간 테이블 이름: 도구 설명에 전체 이름.
  5. 보기 단추, 오른쪽 끝(집계)부터 값 패널까지: 표의 오른쪽 클릭 메뉴에 같은 항목이 있다.
  6. 행 수 세기·모두 가져오기·다음 행 링크, →·←: 행 수 세기와 ←·→는 Navigate 메뉴에, 다음 행은 표 끝까지 내리기로도 읽는다.
  7. 행 수: 무엇이든 보이는 동안은 읽힌다. 같은 행 수가 쿼리 창 아래 상태 표시줄에도 있다.
- 바꾸기 전: 줄 왼쪽은 줄 수를 세는 흐름 배치(`WrapFlowLayout`), 오른쪽은 `BorderLayout.EAST`의 `FlowLayout`이었다. `BorderLayout`은 오른쪽에 늘
  선호 폭을 주고 왼쪽에 남는 폭만 주었다. 그래서 선택 집계가 보이면 왼쪽이 몇 픽셀로 줄어 행 수와 정렬 요약이 한 줄에 하나씩 두세 줄로 늘어나고
  (표가 위로 움직임) 각 글자는 줄임표 없이 글자 중간에서 잘려 집계 글자 바로 앞에 붙었다. 더 좁으면 줄 높이는 돌아오지만 행 수가 사라지고 집계의 앞부분이 잘렸다.
  한국어, 150%, 결과 5행에 정렬과 칸 15개 선택(집계 298, 단추 300 논리 px)일 때 결과 폭(50 논리 px 간격으로 잼) 1,167px은 한 줄, 1,092px은 두 줄,
  1,017px에서 정렬 요약, 942px에서 행 수가 잘렸고 867px부터 줄은 한 줄로 돌아오지만 집계의 앞이 잘렸다. 더 읽을 행이 있는 결과(링크 셋)는 966px에서 네 줄이었다.

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `SQLSemanticProcessor` (model) | `addOrderByClause`가 ORDER BY를 바꿈(행을 고르는 ORDER BY는 그대로), `isOrderDecidingRows`·`isSortedOutside`·`getReplaceableOrderBy`·`moveOrderByOutside` |
| `StandardSQLDialectQueryGenerator` (model) | `getWrappedFilterQuery`가 ORDER BY를 바깥으로 옮김, `getQueryWithAppliedFilters`가 행을 고르는 쿼리의 정렬을 감싸서 함 |
| `ResultSetViewerPanel` | 상태 줄 정렬 요약과 ✕ |
| `ResultSetHeaderRenderer` | 강조색 정렬 화살표 아이콘(`createActiveSortIcon`) |
| `GridFilterMessages` (+ `_ko`) | `gridfilter_sort_*` 6개 |

### 확인 (2026-11-08)

빌드한 Swing 제품(`-vm` JBR 25, `CHROMITE_DATA`와 작업 공간은 scratch)에 EDT 에이전트를 붙여 머리글·팝업·상태 줄 단추를 눌렀다(OS 입력 없음).
DB마다 `chr_results_plan`(시험 사용자 `chr_results_plan`)에 `chr_rpf_items` 500행(`price` = id × 1.5, 한 번에 읽는 행 200)을 만들었다. "읽은 쿼리"는 뷰어의 필터로 방언이 만든 SQL이다.

| 확인 | SQL Server 2022 | PostgreSQL 17 | Oracle 23ai |
|---|---|---|---|
| #73 `… price * qty AS total … ORDER BY id DESC`, `total > 3000` | 69행, id 496·495·494…(내림차순 유지). 읽은 쿼리 `SELECT * FROM ( … ) z_q WHERE total > 3000.0 ORDER BY z_q.id DESC`. 고치기 전 감싸기를 `sqlcmd`로 실행하면 오류 1033 | 같음(69행, 같은 순서) | 같음 |
| 별칭 `name AS item_name … ORDER BY item_name DESC`, 시작 `Item 4` | 100행, Item 499부터(테이블 열이라 WHERE에 넣음) | 같음 | - |
| `p.price * 2 AS dbl … ORDER BY p.id DESC`, `dbl < 100` | 33행, `ORDER BY z_q.id DESC` | - | - |
| UNION … `ORDER BY qty DESC, name`, `qty < 3` | 8행, `ORDER BY z_q.qty DESC, z_q.name` | - | - |
| #75 `… ORDER BY id`, 머리글 `name` 내림차순 | 읽은 쿼리 `ORDER BY name DESC`, Item 499부터. 요약 "Sort: name ↓ · replaces ORDER BY", 도구 설명에 `ORDER BY id` | 같음(오름차순 → 내림차순 → 없음 = id 1부터) | 같음 |
| ✕ 쿼리 순서로 되돌리기 | id 1, 2, 3…, 요약 사라짐 | 같음 | 같음 |
| 행을 고르는 쿼리 `TOP 300` / `LIMIT 300` / `FETCH FIRST 300 ROWS ONLY` + `price` 내림차순 | 첫 행 id 300(그 300행 안에서 정렬, 고치기 전 방식이면 id 500). `SELECT * FROM (SELECT TOP 300 … ORDER BY id) z_q ORDER BY z_q.price DESC` | 같음 | 같음 |
| 위 + 필터 `qty = 3` | 조건은 안쪽 WHERE(정렬 없을 때와 같음), 72행 | - | - |
| 결과에 없는 열로 정렬 `… ORDER BY name`(name 안 고름) + 계산 열 필터 | 오류 1033(남긴 것). 2026-11-08 고침, 아래 "확인 (2026-11-08, evening #23)" | - | - |
| 필터 + 정렬을 함께(계산 열 `total > 1000`, `name` 정렬, 1500px 창에 오른쪽 속성 창) | 감싼 쿼리 `… z_q WHERE total > 1000.0 ORDER BY z_q.name`, 요약 "Sort: name ↑ · replaces ORDER BY" | 한국어: 상태 줄이 두 줄(높이 25 → 38), "정렬: name ↑ · ORDER BY 대신", 도구 설명 "쿼리의 ORDER BY id DESC 대신 …". ✕ 뒤 한 줄(25)로 돌아오고 id 500부터. 라이트·다크 | - |

- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드 서버 정렬·필터·다음 페이지, Export Data…의 필터·정렬 전달(같은 생성기),
  열 필터 값 목록(감싸기 경로, 정렬 없음), "필터를 늘 하위 쿼리로" 설정.

### 확인 (2026-11-08, evening #23)

`chromite/followups-3` 빌드, 작업 공간 사본과 별도 데이터 폴더, 프로세스 안 드라이버(OS 입력 없음). SQL Server 2022의 `chr_followups_3` DB에 `fu3_items` 500행
(`price` = id × 1.5, `qty` = id % 7 + 1).

| 확인 | 결과 |
|---|---|
| 고치기 전 감싸기 `SELECT * FROM (… ORDER BY name) z_q WHERE total > 3000.0`(sqlcmd) | 오류 1033 |
| 한국어: `SELECT id, price * qty AS total … ORDER BY name DESC`, `total` > 3000 | 69행, id 496·495·494·489·488…(name 내림차순 유지). 읽은 쿼리 `SELECT z_q.id, z_q.total FROM ( SELECT id, price * qty AS total, name AS z_o1 FROM dbo.fu3_items ) z_q WHERE total > 3000.0 ORDER BY z_q.z_o1 DESC`, 결과 열은 id·total 둘 |
| 영어: `SELECT p.id, p.price * 2 AS dbl … ORDER BY p.name, p.qty DESC`, `dbl` < 100 | 33행, id 1·2·3…. 숨은 열 둘(`p.name AS z_o1, p.qty AS z_o2`), `ORDER BY z_q.z_o1, z_q.z_o2 DESC`, "33 rows (filtered)" |

## 머리글 누르기 (2026-11-08)

사용자 요청(app-changes #5): "헤더를 클릭하면 해당 열이 전체 선택되도록 변경한다. 필터와 정렬은 헤더의 아이콘을 클릭할 경우 동작하도록 한다".

### 동작

| 누른 곳 | 그냥 누르기 | Ctrl+누르기 | Shift+누르기 |
|---|---|---|---|
| 이름 자리(열 아이콘과 이름) | 그 열 전체 선택 | 열을 선택에 더함, 열 전체가 이미 선택돼 있으면 뺌(2026-12-12) | 기준 열(마지막으로 누른 열)부터 이 열까지 선택 |
| 정렬 아이콘 | 오름차순 → 내림차순 → 없음 | 다른 열 정렬을 두고 이 열을 더함 | (그냥 누르기와 같음) |
| 깔때기 | 열 필터 팝업 | (같음) | (같음) |

끌어서 열 옮기기, 경계 두 번 누르기(너비 맞춤), 오른쪽 클릭 메뉴는 바뀌지 않았다. 경계 4px 안의 한 번 누르기는 전처럼 아무것도 하지 않는다.

### 설계 결정과 이유

- **이름 자리 = 열 선택:** 전에는 이름 자리와 정렬 아이콘이 똑같이 정렬했다. 열을 고르려고 머리글을 누르면 쿼리를 다시 읽어 순서가 바뀌었다.
  엑셀과 SSMS처럼 머리글은 선택, 정렬과 필터는 눈에 보이는 아이콘에서만 하게 나눴다.
- **선택 모델을 직접 바꾼다**(`ResultSetGrid.selectColumns`): `JTable.changeSelection`은 고른 칸으로 스크롤하고(열을 고르면 표가 마지막 행으로 뛴다),
  Ctrl이면 이미 선택된 칸을 끈다. 그래서 행 선택은 0~마지막 행, 열 선택은 그 열(또는 더하기·범위)로 정하고 스크롤하지 않는다. 행 번호 누르기도
  같은 이유로 선택 모델을 직접 바꾼다(`ResultSetGrid.selectRows`, [swing-result-viewer.md](swing-result-viewer.md) "표 편의 기능").
- **현재 칸은 맨 위:** 현재 칸(행 선택의 lead)을 첫 행에 둔다(엑셀의 활성 셀). 화살표 키, 값 패널, 여러 줄 붙여넣기가 열의 맨 위에서 시작하고, 포커스 테두리가 화면 밖 마지막 행에 가지 않는다.
  행 선택의 기준(anchor)은 마지막 행이다(아래 "열 여러 개 고르기").
- **Shift는 다른 선택을 지운다:** 표의 Shift+클릭처럼 기준 열부터 범위만 남긴다(Ctrl+Shift는 범위를 더함). `JTable`의 선택은 행 선택 × 열 선택이라
  엑셀처럼 영역 여러 개를 따로 기억할 수 없다. 같은 이유로 일부 행만 고른 상태에서 Ctrl+머리글을 누르면 원래 고른 열도 모든 행으로 넓어진다.
- **행이 없으면** 아무것도 하지 않는다. 선택한 뒤 표에 포커스를 줘 Ctrl+C(편집 메뉴의 복사 → 표의 `TransferHandler`)가 고른 열을 복사한다.
  표의 복사는 선택한 행 × 선택한 열을 탭으로 나눠 쓰므로 떨어진 열(Ctrl로 더한 열)도 그 열들만 복사된다.
- **수정 키:** 주변 코드처럼 `InputEvent.CTRL_DOWN_MASK`·`SHIFT_DOWN_MASK`를 쓴다. Mac에서 Command로 바꾸는 일(#24)은 모든 단축키를 한 번에 옮긴다.
- 정렬 아이콘을 누르면 표를 새로 만들어 바꿔 끼우므로 열 전체 선택은 이어지지 않고 현재 칸만 이어진다(전과 같음).

### 확인 (2026-11-08)

이 브랜치 제품을 사본 작업 공간(SQLite, 40행 7열 `t`)으로 띄우고, 앱 안 시험 에이전트(Attach API)가 머리글에 합성 마우스 이벤트를 보내 확인했다(OS 입력 없음).

| 확인 | 결과 |
|---|---|
| 이름 자리 도구 설명 | `name (TEXT)  —  누르면 열 선택(Ctrl+클릭하면 선택에 더함, Shift+클릭하면 범위 선택)`. 정렬 아이콘·깔때기 설명은 그대로 |
| 이름 자리 `name` 누르기(표를 239px 내린 상태) | 40/40행 × 열 [1], 정렬 없음, 스크롤 위치 그대로(0,239) |
| Ctrl+누르기 `qty` → Shift+누르기 `note` | [1, 3] → [3, 4, 5](기준 열 3) |
| `id` 누르기 → Shift `city` → Ctrl `price` | [0, 1, 2, 4], 선택 집계 "개수: 160"(40 × 4) |
| 복사(표의 `TransferHandler`를 시스템 클립보드 대신 별도 클립보드로) | 40줄, 첫 줄 `1\tname01\tBusan\t1.25`(떨어진 열 4개만) |
| 열 선택 뒤 현재 칸 | 행 0, 그 열. 창이 활성이 아니어도 다음 포커스 대상이 표(`getMostRecentFocusOwner`) |
| 정렬 아이콘 `name` → Ctrl+정렬 아이콘 `qty` → 정렬 아이콘 `name` | 정렬 [name] → [name, qty] → [name](순환은 전과 같음) |
| 깔때기 `name` | 열 필터 팝업이 열림(320×318) |
| 경계 한 번 누르기 / 두 번 누르기 | 선택 바뀌지 않음 / 너비 30 → 95 |
| 오른쪽 클릭 | 머리글 메뉴(정렬 3, 너비 맞춤 2, 열 숨기기 등, 확대·축소), 선택 바뀌지 않음 |
| `id`를 끌어 오른쪽으로 | 열 순서 [name, id, …], 선택·정렬 바뀌지 않음 |
| 0행 결과에서 이름 누르기, Shift+누르기 | 선택 없음, 오류 없음 |

창이 앞에 있지 않아 선택은 비활성 선택색으로 찍혔다.

### 열 여러 개 고르기 (2026-12-12, 앱 변경 329)

사용자: "결과 grid에서 컬럼을 여러개 선택하는게 안된다. Ctrl로 컬럼을 지정하여 지정된 컬럼을 선택하고 선택된 컬럼을 복사하는 것과 같은
작업이 되게 한다. Shift와 함께 클릭하면 범위를 선택한다. 현재 Row는 되는데 컬럼이 안된다."

**원인:** 이름 자리의 선택은 `mouseClicked`에서 했고, 누르고 떼는 사이에 `mouseDragged`가 하나라도 오면 그 클릭을 버렸다(열 이동과 구별하려고).
Windows의 AWT는 누르고 떼는 사이 포인터가 한 장치 픽셀이라도 움직이면 클릭 이벤트를 아예 보내지 않는다. 그래서 손으로 누를 때 조금 움직인 클릭은
그냥 누르기든 Ctrl·Shift 누르기든 아무것도 하지 않았다. 칸과 행 번호는 누를 때(`mousePressed`) 고르므로 이 문제가 없었다.
움직이지 않은 합성 클릭으로는 전에도 Ctrl·Shift가 됐다(위 2026-11-08 확인). 같은 원인이 정렬 아이콘과 깔때기에도 있다(아래 "남긴 것").

**바꾼 것**(`ResultSetViewerPanel.installHeader`, `selectColumns`):

- 이름 자리의 선택을 단추를 뗄 때(`mouseReleased`) 한다. 누른 자리에서 플랫폼 끌기 문턱(`DragSource.getDragThreshold()`, 탭 끌기 `DocumentTabDrag`와 같은 값)
  안에 머문 누르기는 클릭이고, 문턱을 넘은 누르기는 열 이동이라 선택하지 않는다. 열·자리·경계는 누른 자리로 판단한다. 두 번 누르기의 두 번째는 전처럼 무시한다.
  정렬 아이콘, 깔때기, 경계 두 번 누르기, 너비 끌기, 오른쪽 클릭, 열 이동 끌기는 바뀌지 않았다.
- Ctrl+클릭(macOS Command)이 열 전체가 이미 선택된 열을 선택에서 뺀다. 칸의 Ctrl+클릭이 선택된 칸을 빼는 것과 같다. 일부 행만 선택된 열은 전처럼 더한다(모든 행으로 넓어짐).
- 열을 고른 뒤 행 선택의 기준을 마지막 행, 현재 칸을 첫 행에 둔다. 기준도 첫 행이면 Shift+←/→가 `changeSelection(…, extend)`로 행을 기준~현재 칸
  = 첫 행 하나로 줄인다. 이제 Shift+←/→는 모든 행을 둔 채 열 범위를 넓히고 줄인다. 행 번호를 누른 뒤 Shift+↑/↓가 모든 열을 두는 것과 같다.

**행 번호(행 머리글)의 규칙**(`ResultSetGrid.selectRows`, 결함 442, [swing-result-viewer.md](swing-result-viewer.md) "표 편의 기능"): 누를 때 고른다.
그냥 누르기는 그 행 × 모든 열, Ctrl은 더하기·빼기, Shift는 기준 행부터 범위, Ctrl+Shift는 범위 더하기, 번호 위로 끌기는 지나간 행. 열 기준은 첫 열,
현재 칸은 (그 행, 첫 열)이다(2026-12-19, 결함 445). 표는 세로로만 스크롤하고 표에 포커스를 준다.

**열의 규칙**(90도 돌린 것): 단추를 뗄 때 고른다. 그냥 누르기는 그 열 × 모든 행만 남기고(앞의 칸 선택 지움), Ctrl은 더하기·빼기, Shift는 기준 열부터 범위
(보이는 순서, 숨긴 열은 열 모델에 없으므로 들지 않는다), Ctrl+Shift는 범위 더하기. 기준 열은 Shift 없이 마지막으로 누른 열이다. 스크롤하지 않고 표에 포커스를 준다.
머리글 끌기는 열 이동(또는 아래 "열 이름을 편집기로 끌기")이라 행 번호처럼 끌어서 여러 열을 고르지는 않는다.
현재 칸은 (첫 행, 누른 열)이다. 행 번호의 현재 칸이 첫 열인 것처럼 끝(마지막 행)으로 보내지 않는 것은 값 패널·레코드 보기·찾기 줄이 첫 행을 보이고, 화살표가 맨 위에서 시작하며,
고른 열에 여러 줄을 붙여넣으면 첫 행부터 채우기 때문이다(붙여넣기는 현재 칸에서 시작한다).

**선택을 읽는 곳**(떨어진 열 1·3·4번째 `id, city, Unit Price`로 확인):

| 읽는 곳 | 읽는 방법 | 전 | 후 |
|---|---|---|---|
| 복사(Ctrl+C, 편집 > 복사) | `getSelectedRows` × `getSelectedColumns` | 세 열만 | 같음 |
| 머리글 포함 복사, Copy As(CSV, TSV, Markdown, JSON, XML, HTML, SQL INSERT), 고급 복사 | 같음 | 세 열만 | 같음 |
| Copy As SQL IN 목록 | 같음, 고른 칸을 한 목록으로 펼침 | 세 열의 값이 한 목록 | 같음(열이 붙어 있어도 같은 동작) |
| 상태 줄·집계 패널 집계 | 같음 | 개수 15, 합계 26.25 | 같음 |
| 차트 보기의 축 고르기 | 같음 | 고른 열 | 같음 |
| 열 숨기기(머리글 메뉴) | 누른 열이 선택에 있으면 `getSelectedColumns` | 고른 열들 | 같음 |
| 열 너비 맞춤(머리글 메뉴), 경계 두 번 누르기 | 누른 열 하나 | 같음 | 같음 |
| NULL로, 기본값, 칸 되돌리기, UUID, 위·아래 값 복사, 값 하나 붙여넣기 | 행 × 열 | 고른 칸만 | 같음 |
| 여러 줄 붙여넣기 | 현재 칸에서 시작 | 첫 행, 누른 열 | 같음 |
| 행 삭제, 행 복제, SQL 생성 | 선택한 행(열은 보지 않음) | 모든 행(열을 고르면 모든 행이 선택됨) | 같음(2026-11-08부터, 더 넓어지지 않음) |
| 값 패널, 레코드 보기, 찾기 줄 | 현재 칸 | 첫 행, 누른 열 | 같음 |
| CSV·XLSX 내보내기, Export Data | 결과 전체 | 선택을 보지 않음 | 같음 |
| Shift+←/→ | 기준~현재 칸 | 첫 행 하나로 줄어듦 | 모든 행, 열 범위 |
| Shift+↑/↓ | 기준~현재 칸 | 열이 행 [0–1]로 줄어듦(코드) | 열이 행 [1–4]로 줄어듦(위에서부터, 행 번호 뒤 Shift+←와 같은 꼴) |
| Ctrl+A | 모두 선택 | 모두 | 같음 |
| Shift+칸 누르기 | 기준 칸~누른 칸 | 첫 행~누른 행(코드) | 누른 행~마지막 행(`city` 뒤 Shift+(2, qty) → 행 [2–4], 열 [2–4]) |
| Shift+행 번호 | 기준 행~누른 행(`ResultSetGrid.selectRows`) | 첫 행~누른 행(코드) | 누른 행~마지막 행, 모든 열 |

열을 따로 고르는 단축키는 없다. 직사각형(첫 열~마지막 열)을 가정한 곳은 없었다: 모두 `JTable`의 행·열 선택 배열을 읽는다.
앱에서 돌려 본 것은 복사 네 가지(Ctrl+C, 머리글 포함, Copy As CSV·Markdown·SQL IN·JSON·SQL INSERT, 고급 복사), 상태 줄 집계, 열 숨기기, Shift+화살표, Ctrl+A,
Shift+칸 누르기다. 나머지(집계 패널, 차트, 편집 명령, 값 패널, 레코드 보기, 찾기 줄, 내보내기)는 코드로 확인했다. 편집 명령은 시험에서 편집을 시작하지 않으려고 돌리지 않았다.

Shift+칸 누르기와 Shift+행 번호가 마지막 행부터 고르는 것은 행 기준을 마지막 행에 둔 결과다. 현재 칸을 마지막 행에 두면 값 패널·레코드 보기가
마지막 행을 보이고, 화살표가 맨 아래에서 시작하며, 고른 열에 붙여넣은 여러 줄이 마지막 행부터 들어가므로 현재 칸은 첫 행에 둔다.
위 표의 Shift+↑/↓(열이 행 [1–4]로 줄어듦)는 2026-12-19에 고쳤다: 머리글로 고른 열 뒤의 Shift 키는 열 전체를 두고, Shift+↑/↓는 선택을 바꾸지 않는다
(결함 443, [swing-result-viewer.md](swing-result-viewer.md) "표 편의 기능"의 "머리글로 고른 줄과 Shift 키").

**결과 표가 쓰이는 곳:** 쿼리 창의 결과(`QueryResultsView`, 개체 탐색기 "상위 N개 행 선택"으로 연 창과 따로 띄운 쿼리 창 포함)와 참조 패널 안의 결과
(`ResultSetReferencesPanel`). 모두 `ResultSetViewerPanel.installHeader`를 쓰므로 머리글 동작이 같다.

**확인**(PostgreSQL 17, 시험 DB `chr_329`, 8열 5행 결과 `id, name, city, "Unit Price", qty, note, created, qty * 2 AS doubled`, 앱 안 시험 에이전트가
머리글에 합성 마우스 이벤트를 보냄, OS 입력 없음, 복사는 별도 `Clipboard` 객체로):

| 확인 | 전 | 후 |
|---|---|---|
| 이름 누르기 `name` → Ctrl `qty` → Ctrl `Unit Price` | [1] → [1, 4] → [1, 3, 4] | 같음 |
| 다시 Ctrl `qty` | [1, 3, 4](그대로) | [1, 3] |
| Shift `note`(기준 열 `qty`) → Ctrl+Shift `id` | — | [4, 5] → [0–5] |
| 누르고 1px 움직여 떼기(그냥, Ctrl) | 무시(코드: 끌기 이벤트 하나면 버림, 2px로 확인) | [1] / [1, 4] |
| 누르고 2px(문턱 2) 이상 움직여 떼기 | 무시 | 무시(열 이동) |
| 행 번호 1 → Ctrl 3 → Shift 4 → 다시 Ctrl 3, 번호 0~2 끌기, Ctrl+끌기 4~3 | (결함 442의 동작) | [1] → [1, 3] → [3–4] → [4], [0–2], [0–4](바뀌지 않음) |
| 열 `city` 뒤 Shift+행 번호 2 | 행 [0–2](코드) | 행 [2–4], 모든 열(기준이 마지막 행) |
| 열 선택 뒤 Shift+↓, 이어서 Shift+↑ | 행 [0–1](코드) | 행 [1–4] → [0–4] |
| 행 번호 1 뒤 Shift+↓, Shift+→ | — | 행 [1–2] × 모든 열, Shift+→ 뒤에도 같음(바뀌지 않음) |
| 열 선택 뒤 Shift+→, Shift+→, Shift+← | 행 [0]만 남음 | 행 [0–4], 열 [3–4] → [3–5] → [3–4] |
| 열 선택 뒤 Ctrl+A | 모두 | 모두 |
| 정렬 아이콘, Ctrl+정렬 아이콘 | 정렬, 정렬 더함 | 같음, 열은 선택되지 않음 |
| 깔때기, 경계 두 번 누르기(40 → 100), 오른쪽 클릭 메뉴, 열 끌어 옮기기 | — | 그대로 |
| `name`을 숨기고 `id` → Shift `Unit Price` | — | [0–2] = id, city, Unit Price(숨긴 열 빠짐) |
| "상위 N개 행 선택" 창에서 `id` → Ctrl `city`(1px) → Ctrl `Unit Price` | — | 세 열, 복사도 세 열 |

2026-12-18 결함 442(행 번호의 여러 행 선택) 위에 다시 맞춘 뒤 같은 확인을 SQLite 결과(같은 8열 5행, `SELECT … UNION ALL`)로 다시 했다: 머리글 누르기·Ctrl·Shift·Ctrl+Shift,
행 번호 누르기·Ctrl·Shift·끌기, 복사, 열 선택 뒤와 행 번호 뒤의 Shift+화살표가 위 표와 같다.

## 확인 (2026-11-07)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`, `java tools/jre/BundleJre.java windows-x64`.
  번들 JRE로 `-vm` 없이 실행. `python tools/rename/gate.py` → `ALL GATES PASSED`.
- 실행: 빌드한 Swing 제품을 별도 작업 공간으로 열고 EDT 에이전트(제품에 들어가지 않음)로 머리글·팝업을 눌렀다. 화면은 창 캡처(PrintWindow).
  로컬 Docker DB(SQL Server 2022, PostgreSQL 17)에 `chr_grid_column_filters` DB와 `chr_colfilter_items` 1,000행(글자·한글·`%`·`_`·작은따옴표, 숫자, 날짜, 날짜 시간,
  불리언, NULL)을 만들었다. 한 번에 읽는 행 수는 200이다. 기대 행 수는 같은 조건을 `psql`로 세어 맞췄다.

  | 확인 | DB·언어 | 결과 |
  |---|---|---|
  | 머리글 아이콘·도구 설명(이름 "category (nvarchar(30))", 깔때기, 정렬 다음 동작) | SQL Server 한국어 | 맞음 |
  | 값 목록: NULL 111 + 값 5개와 행 수, 다른 열 필터를 따른 목록(name 288개) | SQL Server | 맞음 |
  | 값 고르기 `음료`+NULL → `category IS NULL OR category IN (N'음료')`, 289행(읽은 200행 + 더 있음) | SQL Server | 맞음 |
  | 두 열: + name 포함 `100%`(글자 `%`) → `LIKE N'%100!%%' ESCAPE '!'`, 22행 | SQL Server | 맞음 |
  | 서버 필터 증명: 값 검색 `0951` → 읽은 200행 밖의 `Item 0951` 1개, 적용하면 id 951 한 행 | SQL Server | 맞음 |
  | 한글 검색 `상품 05` → 14개, 모두 선택 → 14행 | SQL Server, PostgreSQL | 맞음 |
  | `>` 400 → 134, 범위 100–200 → 201(더 있음), IS NULL → 76, `=` 7 → 17, `abc` → "값이 올바르지 않습니다: abc" | SQL Server | 맞음 |
  | 열 필터 지우기(다른 열 유지), 모든 필터 지우기(팝업 링크, 상태 줄 ✕) | SQL Server, PostgreSQL | 맞음 |
  | 날짜 값 목록 120개(날마다 8–9행), `≥ 2026-04-01` → 240(더 있음), + `Books` → 42 | PostgreSQL 영어 | 맞음 |
  | 다음으로 시작 `Item 09` → 76, 다음으로 끝남 `0007` → 1, LIKE `한글%` → 140, 포함 `item_`(글자 `_`, ILIKE) → 77 | PostgreSQL | 맞음 |
  | `=` `O'Brien's` → `'O''Brien''s'`(오류 없음), `≠` 7 → 983(더 있음), `<` 날짜 시간 → 39, IS NOT NULL → 924, `≤` 0.5 → 2, 불리언 `false` → 333 | PostgreSQL | 맞음 |
  | 정렬 아이콘: 오름차순 → 내림차순 → 없음(서버 ORDER BY, NULL 위치는 DB대로), 이름 자리 클릭도 정렬 | SQL Server, PostgreSQL | 맞음 |
  | 다시 읽을 수 없는 결과(`DECLARE …` + `SELECT`): 깔때기 흐림, 도구 설명 "필터를 쓸 수 없음: 단일 SELECT 쿼리가 아님", 팝업 안 열림 | SQL Server | 맞음 |
  | 라이트·다크 테마의 머리글(흐린 아이콘, 강조색 깔때기·화살표), 팝업, 상태 줄 요약 | 둘 다 | 맞음 |

- 에이전트가 그린 합성 캡처(`shotmain`)는 `column-pk` 아이콘의 SVG 마스크가 깨져 보이지만 실제 화면(창 캡처)은 정상이다.
- 확인하지 못한 것: 수동 커밋 연결에서 값 목록 읽기 실패 시 저장점 되돌리기(코드 경로만 확인, 2026-12-07 앱 변경 294 B에서 위 "같은 실행 문맥인 이유"의 표로 확인), MySQL·Oracle, macOS, 1,000개가 넘는 값의 "더 읽기"(가장 많은 값 목록 자체는 925개 열에서 확인).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드 정렬·다음 페이지, 오른쪽 클릭 Filter by Value, Export Data…의 필터 전달,
  SQL Server 결과의 필터·서버 정렬(모델 수정), 값 패널·레코드 단추(위치 이동).

## 열 이름을 편집기로 끌기 (2026-12-12, 앱 변경 330)

사용자: "그리드에서 컬럼을 드래그하여 쿼리 편집기에 놓으면 컬럼 이름이 입력되게 한다."

결과 표 머리글의 이름 자리를 눌러 머리글 줄 위나 아래로 끌어 SQL 편집 영역에 놓으면 놓은 자리에 열 이름이 들어간다. 새 명령·메뉴·설정·문구는 없다.

| 끈 열 | 들어가는 글 |
|---|---|
| 선택되지 않은 열, 또는 그 열 하나만 선택됨 | 그 열의 이름 |
| 여러 열을 고른 선택 안의 열 | 고른 열 모두를 보이는 순서로 ", "로 이은 한 줄(끈 열이 어디든) |
| 따옴표가 필요한 이름(`Unit Price`, 대소문자 섞인 이름 등) | 데이터 소스의 규칙으로 따옴표(`"Unit Price"`, `DBUtils.getQuotedIdentifier`), 필요 없으면 그대로 |
| 식 열(`qty * 2 AS doubled`) | 머리글에 보이는 이름(별칭 `doubled`) |

- **넘겨받기.** 머리글 줄 안에서는 전처럼 열 이동이다(`BasicTableHeaderUI`가 포인터가 옆 열의 반을 지날 때 옮김). 이름 자리에서 누른 끌기의 포인터가 줄 위나 아래로
  줄 높이보다 멀리 가면 이름 끌기로 넘어간다. 이때 그 끌기가 옮긴 열을 누를 때의 자리로 되돌리고, 머리글의 끌기 상태(`draggedColumn`, 거리)를 지운 뒤
  머리글의 전송 처리기로 끌기를 시작한다(`exportAsDrag`, 복사만). 그래서 놓든 취소하든 열 순서는 누르기 전과 같다.
  줄 높이만큼의 여유는 열을 옮기다 조금 벗어난 포인터가 이름 끌기가 되지 않게 하려는 것이다. 줄의 왼쪽·오른쪽 끝을 지나치는 것은 세지 않는다:
  머리글은 열을 끄는 동안 스크롤하지 않아, 끝 열로 옮기려고 지나친 포인터가 이름 끌기가 되면 이동이 되돌아가기 때문이다.
  정렬 아이콘·깔때기·경계(너비)에서 누른 끌기, 오른쪽 단추 끌기는 넘어가지 않는다. 넘어간 누르기는 클릭이 아니므로 열을 고르지 않고, 선택은 그대로다.
- **글과 놓는 길.** 이름은 개체 탐색기의 끌기 데이터(`ExplorerObjectCommands.DragNames`, DB 부분 없는 `DragName`)에 실어
  편집기의 기존 놓기 처리(`SqlEditorPanel.ExplorerDropHandler`)를 그대로 쓴다: 개체 탐색기에서 여러 개를 끈 것과 같은 ", " 형식이고,
  놓은 자리에 한 실행 취소 단계로 들어가며 캐럿은 넣은 글 뒤, 편집기가 초점을 받는다. 끄는 동안 캐럿이 놓일 자리를 따라간다(`DropMode.USE_SELECTION`).
  선택된 글은 바뀌지 않는다: 끌기가 들어오는 순간 선택이 풀리고 놓은 자리에 끼워 넣는다(선택 안에 놓아도 같다, 개체 탐색기 끌기와 같음,
  [swing-explorer-object-actions.md](swing-explorer-object-actions.md) "끌어서 이름 넣기").
  읽기 전용 편집 영역은 받지 않는다. 끌기 데이터는 보통 글(`StringSelection`)이기도 해서, 개체 탐색기 끌기처럼 다른 편집 가능한 글 칸과 다른 프로그램도 글로 받을 수 있다.
  머리글의 전송 처리기는 내보내기만 하고 받지 않는다(놓아도 아무것도 바뀌지 않음).
- **이름 고르기.** 끄기 시작할 때(이벤트 스레드) 표의 선택과 머리글 이름만 읽는다. 끈 열이 선택돼 있고 선택된 열이 둘 이상이면 `getSelectedColumns`(보이는 순서,
  숨긴 열은 없음), 아니면 그 열 하나. 따옴표는 결과의 데이터 소스로 고른다(데이터 소스가 없으면 이름 그대로).

### 확인 (2026-12-12)

PostgreSQL 17, 시험 DB `chr_329`, 위 8열 결과. 앱 안 시험 에이전트가 머리글에 합성 마우스 이벤트(누르기, 끌기, 떼기)를 이벤트 스레드에서 보냈다.
OS 끌어 놓기 세션은 열지 않았다: 머리글의 전송 처리기를 잠시 기록용으로 바꿔 `exportAsDrag`가 오면 원래 처리기가 만드는 전송 객체를
별도 `Clipboard` 객체로 받아 두었다. 놓기는 편집 영역의 `DropTarget`에 `dragEnter`·`dragOver`·`drop`을 그 전송 객체로 불러서 했다.

| 확인 | 결과 |
|---|---|
| `name`만 고른 채 `city`를 위로 120px 끌기 | `city`, 선택 그대로([1]) |
| `Unit Price` / `doubled` | `"Unit Price"` / `doubled` |
| `id, city, Unit Price`를 고르고 `city` 끌기 | `id, city, "Unit Price"`, 선택 그대로 |
| 같은 선택에서 고르지 않은 `qty` 끌기 | `qty` |
| `id`를 줄 안에서 오른쪽으로 250px(열이 두 칸 옮겨짐) 뒤 위로 | 넘겨줄 때 순서가 원래대로, 글 `id, city, "Unit Price"`, 뗀 뒤 순서 그대로 |
| 줄 안에서만 끌기(250px, 다시 −150px) | 전처럼 열 이동 |
| 줄의 오른쪽 끝(보이는 너비 613px)을 지나 700px 끌기 | 넘어가지 않고 끝 열로 이동(전과 같음) |
| 줄 아래로 30px(줄 높이 26px 안) | 넘어가지 않음, 순서 그대로 |
| `SELECT  FROM chr_329_items`의 7에 놓기 | 끄는 동안 캐럿 7, `SELECT id, city, "Unit Price" FROM chr_329_items`, 캐럿 29, 실행 취소 한 번에 원래 글 |
| `SELECT`를 선택한 채 선택 밖(9)·선택 안(3)에 놓기 | 선택이 풀리고 그 자리에 끼워 넣음(선택한 글은 남음), 실행 취소 한 번 |
| 읽기 전용 편집 영역 | `dragOver`·`drop` 거절, 글 그대로 |
| 보통 글(`StringSelection`) 놓기 | 전처럼 들어감, 실행 취소 한 번 |

2026-12-18 결함 442 위에 다시 맞춘 뒤 SQLite 결과로 다시 했다: 여러 열 `id, city, "Unit Price"`, 고르지 않은 열 `qty`, 줄 안에서 옮긴 뒤 넘김(순서 그대로),
줄 안 이동, 편집기 7에 놓기와 실행 취소 한 번이 위 표와 같다.

실제 포인터로 한 OS 끌어 놓기(넘겨받은 뒤 OS가 포인터를 따라 끌기를 이어 가는 것, 다른 창·다른 프로그램에 놓기, 끄는 동안의 커서 모양)는 해 보지 않았다.

## 확인 (2026-12-19, 결함 464: 줄바꿈이 있는 값의 필터)

PostgreSQL 17(시험용 데이터베이스 `chr_464`)과 SQLite(시험 파일)의 같은 행 `lf1⏎lf2`·`lf1 lf2`, `tail⏎`·`tail`, `cr1␍⏎cr2`·`cr1␍ cr2`에서
첫 행에 Filter by Value(=)를 건 뒤 열 필터 팝업을 열고 아무것도 치지 않고 적용했다. 두 DB가 같다.

| | 고치기 전 | 고친 뒤 |
|---|---|---|
| `lf1⏎lf2` 적용 | `lf1 lf2` 행 | `lf1⏎lf2` 행 |
| 다시 열어 적용 | `lf1 lf2` 행 | `lf1⏎lf2` 행 |
| ≠로 바꿔 적용 | `lf1 lf2`가 아닌 행 | `lf1⏎lf2`가 아닌 행 |
| `tail⏎` 적용 | `tail` 행 | `tail⏎` 행 |
| `cr1␍⏎cr2` 적용 | `cr1␍ cr2` 행 | `cr1␍⏎cr2` 행 |

칸에 `lf1 lf2`를 쳐서 적용하면 `lf1 lf2` 행이다(친 글자). 회귀 테스트는 실행하지 않았다.

## 확인 (2026-12-19, 결함 481: SQL Server rowversion 필터)

SQL Server 2022(시험용 데이터베이스 `chr_481`, 표 `t(id, name, rv rowversion, b8 binary(8), vb varbinary(16))`, `t2(id, ts timestamp, name)`)의 쿼리 창 결과에서
열 필터 팝업의 = / ≠에 그리드 글자를 넣고 적용했다. 비교는 다른 연결의 `CONVERT(varchar(20), CAST(rv AS binary(8)), 1)`과 행 수다
(`CONVERT(varchar(20), rv, 1)`은 `timestamp`에 형식 1을 쓰지 않아 바이트를 그대로 준다).

| 열 · 이진 표시 형식 16진수 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `rv = 00000000000007D4` | `rv = 00000000000007D4` 102 "Incorrect syntax near 'D4'" | `rv = 0x00000000000007D4`, 1행(다른 연결 1행) |
| `rv ≠ 00000000000007D4` | (돌리지 않음) | 2행(다른 연결 2행) |
| `ts = 00000000000007D5`(`timestamp`로 만든 열) | 102 | 1행(다른 연결 1행), ≠는 1행 |
| `b8 = 00000000000007D1`, `vb = 0102` | 1행 | 1행(그대로) |

연결을 다시 연 뒤에도 같다. 그리드·레코드·값 패널·복사 글자·SQL 생성·Copy As SQL에서 `rv`는 고치기 전에도 `b8`과 같은 이진 표시 형식을 따랐다
(16진수 `00000000000007D4`, 텍스트는 두 열 모두 바이트를 글자로 보임). SQL 생성·Copy As SQL INSERT는 `rv`를 빼고, 키가 없는 표의 WHERE는 `rv=0x00000000000007D7`이다.
`name`을 고쳐 저장하면 `UPDATE … SET name=N'a3' WHERE id=1`이고 `rv`는 서버가 새로 만든다. 회귀 테스트는 실행하지 않았다.
## 확인 (2026-12-19, 결함 480: 값의 앞뒤 공백, 빈 문자열, 값 목록의 줄바꿈)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0).
- PostgreSQL 17, 시험용 데이터베이스 `chr_480`(끝에 지움). `text` 열에 `x`, ` x `, `x `, ` x`, `⇥x`, `x⇥`, `a⏎b`, `ab`, `a b`, 빈 문자열, NULL, 공백 둘,
  `x⏎` 13행, 숫자·날짜 열. 앱 안의 시험용 에이전트로 열 필터 팝업을 다루고, 행 수는 다른 연결의 SQL(`count(*)`)과 비교했다.

  | 경우 | SQL 행 수 | 고치기 전 | 고친 뒤 |
  |---|---|---|---|
  | ` x ` 쳐서 = | 1 | `x` 행(값 `x`) | ` x ` 행 |
  | ` x ` 쳐서 ≠ | 11 | 11(`x`가 빠짐) | 11(` x `가 빠짐) |
  | ` x%` 쳐서 LIKE | 2 | 2 | 2 |
  | `⇥x` 쳐서 = | 1 | `x` 행 | `⇥x` 행 |
  | 공백 둘 쳐서 = | 1 | "Enter a value." | 공백 둘인 행 |
  | 공백 하나 쳐서 = | 0 | (안 봄) | 0 |
  | ` x` 쳐서 포함 | 2 | (안 봄) | 2 |
  | 숫자 열에 ` 5 `, 날짜 열에 ` 2024-01-02 ` | 2, 2 | 2, 2 | 2, 2(자름) |
  | ` x ` 행 Filter by Value 뒤 팝업 그대로 적용 | 1 | `x` 행 | ` x ` 행 |
  | `x ` 행 Filter by Value ≠ 뒤 그대로 적용 | 11 | 값 `x` | 값 `x `, 11 |
  | `⇥x` 행 Filter by Value 뒤 그대로 적용 | 1 | `x` 행 | `⇥x` 행 |
  | 빈 문자열 행 Filter by Value 뒤 그대로 적용 | 1 | "Enter a value." | 빈 문자열 행 |
  | `x⏎` 행(결함 464) | 1 | `x⏎` 행 | `x⏎` 행 |
  | NULL 행 Filter by Value(IS NULL) 뒤 그대로 적용 | 1 | 1 | 1 |
  | 값 목록에서 ` x `, `x ` 골라 IN | 2 | (안 봄, 값은 글자가 아님) | 2 |

  빈 칸을 =로 적용, 숫자 열에 공백만 쳐서 적용, IS NULL 조건을 다시 열어 =로만 바꿔 적용하면 고친 뒤에도 "Enter a value."다. 팝업 조건 `x `를 다시 열면 칸에
  `x `가 있고 ≠로 바꿔 적용하면 11행이다. 값 처리기에 자르지 않은 글자를 주면 숫자 ` 5 `는 "Can't parse numeric value", 참거짓 ` true `는 false,
  날짜 ` 2024-01-02 `는 읽히고 문자열 ` x `는 그대로다(숫자 외 형식의 자르기 근거).
- 값 목록 글자: 고치기 전 `a⏎b`·`x⏎`의 확인란 글자가 `ab`·`x`로 그려졌다. 고친 뒤 기본 설정에서 `a b`·`x `, "공백 문자 표시"를 켜면 `a¶b`·`x¶`·`·x·`·`»x`.
- 회귀 테스트는 실행하지 않았다.

## 확인 (2026-12-19, 결함 490: 이진 값의 필터)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0). 고치기 전은 같은 명령으로 만든 `command` 빌드.
- SQL Server 2022(시험용 데이터베이스 `chr_490`, `t(id, name, b8 binary(8), vb varbinary(16))`)와 PostgreSQL 17(스키마 `chr_490`, `t(id, name, b bytea)`), 끝에 지움.
  값: `ABCDEFGH`·`ABC`(보이는 바이트), `0x00000000000007D1`·`0x0102`, `0xA1B2C3D4E5F6FFAE`, `0x01…`, `0x20…`, NULL. 앱 안의 시험용 에이전트로 오른쪽 클릭
  메뉴와 열 필터 팝업을 다루고, 보낸 SQL은 쿼리 관리자 기록, 행 수는 다른 연결의 SQL과 비교했다. 두 연결을 다시 연 뒤에도 같았다.

  | 경우 | 다른 연결 | 고치기 전 | 고친 뒤 |
  |---|---|---|---|
  | 16진수 형식, `0x00000000000007D1` 쳐서 = (SQL Server·PostgreSQL) | 1 | `0xFF00000000000007D1`, 0행 | `0x00000000000007D1`, 1행 |
  | 16진수 형식, `0X…07d1` = / `0x0102` ≠ / `0X01` ≠ | 1 / 4 / 4 | `0xFF…`, 0 / 5 / 5행 | 1 / 4 / 4행 |
  | 텍스트 형식, `0x…07D1` 칸 Filter by Value | 1 | 하위 메뉴가 비었음(SQL Server), IS NULL만(PostgreSQL) | `b8 = 0x00000000000007D1`, 1행 |
  | 그 뒤 팝업에서 ≠로만 바꿔 적용 / 다시 =로 | 4 / 1 | (걸 수 없음) | 4 / 1행, 바이트 그대로 |
  | 텍스트 형식, `0x01` 칸(공백으로 보임) Filter by Value, 팝업 다시 적용 | 1 | (걸 수 없음) | `vb = 0x01`, 1행 |
  | 텍스트 형식, `0xA1B2…FFAE` 칸 Filter by Value, 팝업 다시 적용 | 1 | (걸 수 없음) | 1행 |
  | 16진수로 친 `b8 = …07D1`, 텍스트 형식으로 바꾼 뒤 팝업에서 ≠로 적용 | 4 | `b8 <> 0x3030…374431`, 5행 | `b8 <> 0x00000000000007D1`, 4행 |
  | 텍스트 형식 Filter by Value, 16진수로 바꾼 뒤 팝업에서 ≠로 적용 | 4 | (걸 수 없음) | 4행 |
  | 텍스트 형식, 칸 글자를 쳐서 = (`…07D1` / `A1B2…` / `ABCDEFGH`) | 1 / 1 / 1 | `0xAE` 0 / `0xDECDBCAB9A8980D1` 0 / 1행 | 같음(바꾸지 않음, "이진 값") |

  칸 편집기(16진수 형식): `vb`에 `0x0A0B`를 넣으면 변경 미리 보기가 `SET vb=0x0A0B`, `0A0C`는 `SET vb=0x0A0C`(저장하지 않고 취소). 숫자·문자열 열의
  Filter by Value 뒤 팝업 ≠(`id <> 3` 5행, `name <> N'nonprint'`), 친 문자열 조건을 다시 열어 ≠로 적용(`name <> N'high'`)은 전과 같다.
- 회귀 테스트는 실행하지 않았다.

## 확인 (2026-12-19, 결함 492: 이진 값 글자 읽기)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0). 고치기 전은 같은 명령으로 만든 `command` 빌드.
- 형식 단위: 앱 안의 시험용 에이전트로 실제 형식 객체(텍스트·16진수·Base64, `BinaryFormatterHexNative`, `BinaryFormatterHexString`, SQL Server·PostgreSQL·MySQL·Oracle
  방언의 형식)에 바이트 0x00–0xFF를 하나씩, 그리고 256바이트 한 값으로 글자로 바꿨다 다시 읽었다.

  | 형식 | 고치기 전 | 고친 뒤 |
  |---|---|---|
  | 텍스트 | 95/256 같음(0x20–0x7E만, 0xA1–0xFF는 다른 바이트) | 190/256 같음(0x00–0x1F·0x7F–0xA0만 0x20, 공백으로 보이는 바이트) |
  | `x'…'`(DB2·Firebird·HANA) | 0/256(`x'0102'` → `01`, `x''`는 예외) | 256/256 |
  | 16진수, `0x…`, MySQL·Oracle·PostgreSQL 방언 | 256/256 | 256/256 |

  잘못된 글자: `0x12G4` → `0x12F4`, `0x123`·`123` → `0x12`, `01 02` → `0x01F0`, `٣٣`(아랍 숫자) → `0x33`, `ＡＡ`(전각) → `0xAA`, `0xx1` → `0xF1`이던 것이
  모두 `IllegalArgumentException`("Invalid hexadecimal digit 'G' at position 5", "Odd number of hexadecimal digits (3)"). 빈 글자·`0x`·`x''`·MySQL `X''`는 빈 값.
- 홀수 개의 숫자(다른 연결의 SQL): SQL Server `SELECT 0x123` → `0x0123`, `CONVERT(varbinary(4), '0x123', 1)`·`CONVERT(varbinary(4), '123', 2)` → 오류,
  PostgreSQL `decode('123', 'hex')`·`'\x123'::bytea` → "odd number of digits", MySQL `0x123` → `0123`, `X'123'` → 문법 오류, Oracle `HEXTORAW('123')` → `0123`.
- SQL Server 2022(시험용 데이터베이스 `chr_492`, `t(id, name, vb varbinary(300))`)와 PostgreSQL 17(스키마 `chr_492`, `t(id, name, b bytea)`), 끝에 지움.
  값: `0x0102`, `0xA1…FF`(95바이트), `0xD1`, `0x41D1E9FF`, NULL, `0xA1…C0`·`0xC1…E0`·`0xE1…FF`(32·32·31바이트). 보낸 SQL은 쿼리 관리자 기록,
  행 수는 다른 연결의 SQL과 비교했다. 두 연결을 다시 연 뒤에도 같았다.

  | 경우 (SQL Server·PostgreSQL 같음) | 다른 연결 | 고치기 전 | 고친 뒤 |
  |---|---|---|---|
  | 16진수 형식, 팝업에 `0x12G4` = | — | `vb = 0x12F4`, 0행 | "값이 올바르지 않습니다: 0x12G4", 조건 없음 |
  | 16진수 형식, 팝업에 `0x123` = | — | `vb = 0x12`, 0행 | "값이 올바르지 않습니다: 0x123", 조건 없음 |
  | 16진수 형식, `0x0102` = | — | 1행 | 1행(같음) |
  | Base64 형식, `AQI=` = (다시 연 뒤) | — | (보지 않음) | 1행 |
  | 칸 값 설정(`ResultSetGrid.setCellText`)에 `0x12G4` / `0x123` | — | 변경 미리 보기 `SET vb=0x12F4` / `0x12` | "vb의 값이 잘못됨: Invalid hexadecimal digit …" / "… Odd number …", 변경 없음 |
  | 텍스트 형식, 칸 글자 `Ñ` / `AÑéÿ`를 쳐서 = | — | `0xAE` / `0x41AE9680`, 0행 | `0xD1` / `0x41D1E9FF`, 1행 |
  | 텍스트 형식, `0xA1…C0`·`0xC1…E0`·`0xE1…FF` 칸 글자를 쳐서 = | 1·1·1 | 0·0·0행 | 1·1·1행 |
  | 텍스트 형식, `0xE1…FF` 칸 글자를 쳐서 ≠ | 6 | 7행 | 6행 |
  | 텍스트 형식, 칸 값 설정에 `¡Ñÿ`(SQL Server) | — | `SET vb=0xDEAE80` | `SET vb=0xA1D1FF` |
  | 저장한 필터 글자 `ABCDEFGH`를 16진수 형식으로 읽기(`decodeScalar`) | — | 바이트 `0xABCDEFEF` | 글자 `ABCDEFGH` 그대로 |

  이진 칸은 결과 표에서 칸 편집기가 열리지 않고, 값 패널은 16진수 덤프를 읽기 전용으로 보이며(Apply 없음), 붙여넣기 단계는 이진 칸을 건너뛰었다(고치기 전과 같음).
  `0xA1…FF`(95바이트)처럼 결과 표가 줄여 보인 값은 칸 글자에 `...`가 붙어 어느 쪽이든 0행이다.
- 회귀 테스트는 실행하지 않았다.

## 확인 (2026-12-19, 결함 510: Base64·텍스트 형식 글자 읽기)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 191, 실패 0). 고치기 전은 같은 명령으로 만든 `command` 빌드.
- 서버가 Base64 글자를 읽는 방법(다른 연결의 SQL): PostgreSQL `decode(…, 'base64')`는 공백·탭·CR·LF를 건너뛰고 `AQI`·`AQ=`·`A`는 "invalid base64 end
  sequence", `AQ*I=`·`AQ#D`·`AQ-_`는 "invalid symbol", `AQ==AQ==`는 `0x0101`, `AR==`는 `0x01`. `encode`는 60바이트 값을 76글자에서 줄을 바꾼다.
  SQL Server `xs:base64Binary`는 공백·탭·CR·LF를 건너뛰고 `AQI`·`AQ*I=`·`AR==`는 오류, `AQ==AQ==`는 `0x01`. `FOR XML … BINARY BASE64`는 줄을 바꾸지 않는다.
- SQL Server 2022(시험용 데이터베이스 `chr_510`, `t(id, name, vb varbinary(100))`)와 PostgreSQL 17(스키마 `chr_510`, `t(id, name, b bytea)`), 끝에 지움.
  값: `0x0102`(`AQI=`), `0x010203`(`AQID`), `0x01`(`AQ==`), `0xFBFF`(`+/8=`), NULL, `A` 60바이트, 빈 값. 결과 표의 이진 표시 형식을 Base64로 바꾸고 앱 안의
  시험용 에이전트로 열 필터 팝업과 칸 값 설정(`ResultSetGrid.setCellText`)을 다뤘다. 보낸 SQL은 쿼리 관리자 기록이다. 두 데이터베이스가 같았고, 두 연결을
  다시 연 뒤에도 같았다.

  | 경우 (SQL Server·PostgreSQL 같음) | 고치기 전 | 고친 뒤 |
  |---|---|---|
  | 팝업에 `AQ#D` / `A` / `가나` / `AQI` = | `vb = 0x`, 빈 값의 행 1행 | "값이 올바르지 않습니다: …", 조건 없음 |
  | 팝업에 `AQ==AQ==` / `AR==` = | `vb = 0x0101` 0행 / `vb = 0x01` 1행 | "값이 올바르지 않습니다: …", 조건 없음 |
  | 팝업에 `AQI=` / `AQ I=` =, `+/8=` ≠, 그리드 글자 `+/8=` = | 1 / 1 / 5 / 1행 | 같음 |
  | 팝업에 60바이트 값의 글자(76글자 뒤 공백) = | 1행 | 1행 |
  | Filter by Value `AQID` = | 1행 | 1행(같음) |
  | 칸 값 설정에 `AQ#D` / `AQ==AQ==` | 변경 미리 보기 `SET vb=0x` / `0x0101` | "vb의 값이 잘못됨: Invalid Base64 character '#' at position 3" / "… after the padding …", 변경 없음 |
  | 칸 값 설정에 `AQI` / `AQ I=` | `SET vb=0x` / `0x0102` | "vb의 값이 잘못됨: Missing Base64 padding …", 변경 없음 / `SET vb=0x0102` |
  | 다시 연 뒤 칸 값 설정에 `AR==` / `A` | — | "… has bits after the last byte" / "Incomplete Base64 text …", 변경 없음 |
  | 저장한 필터 글자 `AQ#D` 읽기(`decodeScalar`) | 바이트 빈 값 | 글자 `AQ#D` 그대로 |
  | 데이터 가져오기의 값 처리기 호출(`getValueFromObject`, 검사 없음)에 `AQ#D` | 바이트 빈 값 | `DBCException` |
  | 텍스트 형식, 팝업에 `가` = | `vb = 0x00` | "값이 올바르지 않습니다: 가", 조건 없음 |
  | 텍스트 형식, 칸 값 설정·가져오기 호출에 `가` | `SET vb=0x00`, 바이트 `0x00` | "… is not a single byte (above U+00FF)", 변경 없음 |
  | 텍스트 형식 `Ñ` = | `vb = 0xD1`, 0행 | 같음 |
  | 텍스트 형식 `ûÿ` =, 16진수 형식 `0x010203` = / `0x12G4` = (SQL Server) | — | 1행, 1행 / "값이 올바르지 않습니다: 0x12G4" |

  형식 단위(실제 형식 객체): 바이트 0x00–0xFF 하나씩과 256바이트 한 값의 글자→바이트 왕복은 고친 뒤에도 Base64·16진수 256/256, 텍스트 190/256이다.
  `AQ⏎⇥I=`(CR·LF·탭)은 `0x0102`, `AQ=`·`AQID====`는 "Wrong number of Base64 padding characters", `AQ-_`(URL용 문자)는 받지 않는다.
  `=` 없는 글자를 받지 않게 바꾼 뒤 PostgreSQL에서 다시 확인했다: 팝업의 `AQI`는 "값이 올바르지 않습니다: AQI"(조건 없음), `AQI=`는 `b = decode('0102', 'hex')`
  1행, 칸 값 설정의 `AQI`는 "b의 값이 잘못됨: Missing Base64 padding '=' after the last 3 characters"(변경 없음).
- 회귀 테스트는 실행하지 않았다.

## 남긴 것

- 결과 창 기본 높이(280)에서는 결과 표의 최소 높이(220)가 커서 뷰어 상태 줄(행 수, 필터 요약)이 바깥 스크롤 밑에 있다(전부터 그랬음, 필터 줄 34px가 빠져 조금 나아짐).
  결과 창을 키우면 보인다. 필터가 걸린 열은 머리글의 강조색 깔때기로도 보인다.
  (2026-11-08 다시 확인: 지금 기본 배치에서는 결과 영역이 224로 220보다 커서 상태 줄이 보인다. 고치지 않음,
  [swing-followup-fixes.md](swing-followup-fixes.md) "결과 상태 줄과 결과 영역 높이")

- DataGrip 캡처에 있는 것 중 이번 요청 밖: 그리드 아래 가운데 떠 있는 페이지 이동 알약(`1-500 ▾ 501+`), 결과 도구 막대의 "Tx: 자동" 표시. 요청하면 만든다.
- 열마다 조건 둘 이상(예: `> 10 AND < 20` 대신 범위로 됨, `OR` 조합), 열 사이 OR. ~~저장한 필터, 필터 기록~~ 2026-11-08 함
  ([swing-saved-filters-virtual-columns.md](swing-saved-filters-virtual-columns.md): 저장한 필터, 테이블별 최근 필터).
- 값 목록의 행 수 정렬 전환(지금은 값 순서), 대소문자 구분 선택.
- ~~결과에 없는 값으로 정렬하는 쿼리(`SELECT id, price * qty AS total … ORDER BY name`)에 계산 열·별칭 열 필터를 걸면 SQL Server에서 여전히 오류 1033이다.~~
  2026-11-08 고침(evening #23): 정렬 값을 숨은 열로 더하고 바깥 열 목록을 따로 쓴다(위 "결정과 설계"). 남은 경우: UNION·DISTINCT·`*`가 든 쿼리가
  결과에 없는 것으로 정렬하면 바깥 열 목록을 만들 수 없어 예전처럼 SQL Server에서 오류 1033이다.
- 행을 고르는 쿼리(TOP·LIMIT)에 필터를 걸면 조건이 쿼리 안에 들어가 "조건에 맞는 행 중 처음 N개"가 된다(upstream 그대로, 정렬해도 같음). "보이는 N개 중 거르기"로 바꿀지는 정하지 않았다.
- 같은 "ORDER BY가 행을 고름" 판단이 값 목록(`SQLQueryColumnValues.removeOrdering`, `DISTINCT ON`을 보지 않음)과 행 수 세기(`SQLQueryTransformerCount`, LIMIT이 있어도 ORDER BY를 지움)에도 따로 있다.
  두 곳 모두 세는 데에만 쓰여 결과 순서에는 영향이 없어 고치지 않았다.
- 이진 값(결함 490에서 본 것, 고치지 않음): 저장한 필터는 이진 값을 지금 형식의 편집 글자로 저장하고 읽을 때 그때 형식으로 다시 읽는다
  (`ResultSetSavedFilters.encodeScalar`·`decodeScalar`, 코드로 확인). 텍스트 형식이면 제어 바이트를 잃고, 저장과 읽기 사이에 형식을 바꾸면 다른 바이트가 된다.
  저장 형식을 바꾸는 일이라 따로 정한다. SQL Server의 NULL 이진 칸은 Filter by Value 하위 메뉴가 비어 있다(값 처리기가 IS NULL을 알리지 않음, 팝업은 늘 둠).
- 정렬 아이콘과 깔때기는 아직 `mouseClicked`에서 동작해, 누르고 떼는 사이 포인터가 움직이면 Windows에서 아무것도 하지 않는다(이름 자리와 같은 원인,
  "열 여러 개 고르기"). 앱 변경 329는 이 둘을 바꾸지 말라는 범위라 그대로 두었다.

## 변경 이력

- 2026-11-07 최초 작성: 결과 필터 줄 삭제, 열 머리글 필터·정렬 아이콘, 열 필터 팝업(서버 값 목록, 조건), 상태 줄 필터 요약,
  SQL Server 열 필터가 ORDER BY 쿼리에서 실패하던 모델 문제 수정.
- 2026-11-08 "남긴 것"의 결과 영역 높이를 다시 확인함(지금 기본 배치에서는 생기지 않음).
- 2026-11-08 정렬과 쿼리의 ORDER BY(#73, #75): 감싼 필터 쿼리의 ORDER BY를 바깥으로 옮김, 머리글 정렬이 쿼리의 ORDER BY를 바꿈(행을 고르는 쿼리는 감싸서 정렬),
  상태 줄 정렬 요약과 쿼리 순서로 되돌리기.
- 2026-11-08 결과에 없는 것으로 정렬하는 쿼리의 계산 열·별칭 열 필터: 정렬 값을 숨은 열로 더하고 바깥 열 목록을 따로 씀(SQL Server 오류 1033, evening #23,
  `chromite/followups-3`).
- 2026-11-08 "남긴 것"의 저장한 필터·필터 기록을 지움([swing-saved-filters-virtual-columns.md](swing-saved-filters-virtual-columns.md)). 가상(계산) 열은
  머리글 깔때기가 꺼진다(같은 문서 "가상 열").
- 2026-11-08 Query Library가 값을 바인딩한 결과에서도 열 필터와 값 목록이 됨: `SQLQueryColumnValues`가 결과 컨테이너의 바인딩 방법을 넘겨받음
  ([swing-query-library.md](swing-query-library.md) "매개변수 대화상자와 바인딩 하나로").
- 2026-11-08 머리글 이름 자리를 누르면 정렬 대신 열 전체 선택(Ctrl+클릭 더하기, Shift+클릭 범위), 정렬은 정렬 아이콘에서만, 이름 자리 도구 설명 갱신
  (사용자 요청 #5, 위 "머리글 누르기", `chromite/grid-header`).
- 2026-11-17 다시 읽을 수 없는 결과에서 흐린 깔때기를 누르면(또는 필터를 적용하면) 팝업 대신 상태 줄에 도구 설명과 같은 이유("필터를 쓸 수 없음: …")가 보인다.
  전에는 아무 일도 없었다(앱 변경 #139 작업 6b, [shardsphere.md](shardsphere.md) "접두어 문장 다시 읽기").
- 2026-12-07 "같은 실행 문맥인 이유"의 저장점 문장을 코드에 맞게 고침: `supportsSavepoints()`가 JDBC에서 늘 거짓이라 값 읽기에는 저장점이 없다(앱 변경 291에서 확인, 코드는 고치지 않음).
- 2026-12-07 값 읽기 앞의 저장점을 드라이버에 직접 만들어 봄(앱 변경 294 B, `chromite/column-values-savepoint`): PostgreSQL에서 값 읽기가 실패해도 사용자의
  트랜잭션이 중단되지 않음, 저장점 놓기 실패(Oracle·SQL Server)는 값 목록의 실패로 만들지 않음. 읽기 전 트랜잭션이 잃을 것을 쥐지 않았으면 저장점을 두지 않고
  실패할 때 트랜잭션 전체를 롤백(검토 반영: 저장점이 Oracle·SQL Server에서 아무것도 없던 창에 열린 트랜잭션을 남김). 네 DB 확인 표 둘. 회귀 테스트는 실행하지
  않았다(영향받을 수 있는 기능: 수동 커밋 연결의 열 필터 값 목록과 검색, 결과 문맥의 트랜잭션 상태)
- 2026-12-12 결과 상태 줄을 늘 한 줄로(앱 변경 #331, `chromite/grid-status-line-overlap`): 좁은 결과에서 선택 집계가 보이면 줄이 두세 줄로 늘고 행 수가
  글자 중간에서 잘려 집계 글자에 붙던 것을, 정한 순서로 줄임표가 붙으며 줄어드는 한 줄 배치로 바꿈(`WrapFlowLayout`과 좌우 패널 삭제). 위 "상태 줄이 좁을 때".
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 뷰어 상태 줄의 모든 항목 배치, 필터·정렬 요약의 ✕, 다음 행·모두 가져오기·행 수 세기 링크, 보기 단추)
- 2026-12-12 "상태 줄이 좁을 때"의 순서를 바꿈(앱 변경 #331 검토): 정렬·필터 요약이 선택 집계보다 먼저 줄어든다. 요약은 바로 위 머리글이 늘 보이지만
  집계는 기본으로 닫힌 패널에만 있어서다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 뷰어 상태 줄의 요약·집계 배치)
- 2026-12-12 상태 줄의 모든 칸을 줄 한가운데 한 선에 맞춤(앱 변경 #333, `chromite/grid-status-line-vertical-align`): 왼쪽(행 수, 링크, 요약)이 오른쪽(집계,
  보기 단추)보다 3~4픽셀(배율 1 기준) 위에 그려지던 것. 원인은 쪽마다 그 쪽에서 가장 높은 칸에 맞춰 가운데에 두던 배치였다. 밝은·어두운 테마, 배율 100·125·150%에서
  모든 칸의 가운데와 글자 기준선이 하나로 모이고, 줄과 표의 높이·자리는 그대로임을 확인했다. 위 "상태 줄이 좁을 때". 회귀 테스트는 실행하지 않았다
  (영향받을 수 있는 기능: 결과 뷰어 상태 줄과 필터·정렬 요약의 세로 자리)
- 2026-12-18 "설계 결정과 이유"의 행 번호 설명을 코드에 맞춤: 행 번호 누르기도 선택 모델을 직접 바꾼다(결함 442, `chromite/grid-row-selection`).
- 2026-12-18 머리글 이름 자리의 열 선택을 단추를 뗄 때 함(끌기 문턱 안의 움직임은 클릭): 조금 움직인 클릭은 Windows가 클릭을 보내지 않아 아무것도 하지
  않았다. Ctrl+클릭이 이미 선택된 열을 뺌, 열을 고른 뒤 현재 칸은 첫 행에 둔 채 행 기준을 마지막 행에 두어 Shift+←/→가 모든 행을 유지(앱 변경 329,
  위 "열 여러 개 고르기"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 머리글 누르기·정렬 아이콘·깔때기·열 이동, 열 선택 뒤 키보드 선택·
  Shift+칸 누르기·Shift+행 번호)
- 2026-12-18 머리글 이름을 줄 위나 아래로 끌어 SQL 편집기에 놓으면 열 이름(고른 열이면 고른 열 모두, 필요할 때만 따옴표)이 들어감(앱 변경 330,
  위 "열 이름을 편집기로 끌기"). 개체 탐색기 끌기의 데이터와 편집기 놓기 처리를 그대로 씀. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  머리글 열 이동, 개체 탐색기에서 편집기로 끌기, 편집기의 다른 글 놓기)
- 2026-12-19 머리글로 고른 열 뒤의 Shift 키(화살표, Page Up/Down, Home/End, Ctrl+Shift 조합)가 열 전체를 둠: Shift+↓가 행을 둘째 행부터로 줄였다.
  열 선택을 `ResultSetGrid.selectColumns`로 옮김. 행 번호로 고른 행의 현재 칸이 첫 열(결함 443·445, `chromite/defect-443-grid-shift-arrows`,
  [swing-result-viewer.md](swing-result-viewer.md) "표 편의 기능"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 머리글·행 번호 누르기 뒤의
  키보드 선택과 스크롤, Shift+칸 누르기, 값 패널·붙여넣기의 시작 칸)
- 2026-12-19 줄바꿈이 있는 글자로 채운 값 칸은 치기 전까지 그 글자를 뜻함: 한 줄 칸이 LF를 공백으로 바꿔, 줄바꿈이 있는 값의 필터를 팝업에서 그대로
  적용해도 다른 행을 걸렀다("필터 팝업"의 "줄바꿈이 있는 값", "확인 (2026-12-19, 결함 464: 줄바꿈이 있는 값의 필터)",
  `chromite/defect-464-dialog-element-line-breaks`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 열 필터 팝업의 값 칸 조건, 저장한 필터·최근 필터의 팝업 글자)
- 2026-12-19 SQL Server `rowversion`(`timestamp`) 열의 필터가 102로 실패하던 것: `timestamp`의 형식 번호가 `TIMESTAMP`라 값 처리기가 칸 글자를 글자 내용으로 만들고
  따옴표 없이 썼다. 형식 번호를 `BINARY`로 바꿔 binary처럼 이진 리터럴이 된다("필터 팝업"의 "이진 값", "확인 (2026-12-19, 결함 481: SQL Server rowversion 필터)",
  `chromite/defect-481-mssql-rowversion-text`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: SQL Server `rowversion` 열의 값 처리, 데이터 옮기기의 형식 대응)
- 2026-12-19 문자열 열의 친 글자는 앞뒤를 자르지 않고 공백만 친 칸도 값, 채운 글자는 줄바꿈이 없어도 그대로(빈 문자열 값 포함), 값 목록은 결과 표처럼
  한 줄로("필터 팝업"의 "채운 값 칸"·"친 글자"·"값 목록의 글자", "확인 (2026-12-19, 결함 480 …)", `chromite/defect-480-filter-value-text`).
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 열 필터 팝업의 값 칸 조건(문자열·숫자·날짜·참거짓), Filter by Value 뒤 팝업 적용, 저장한 필터·최근 필터의 팝업 글자,
  값 목록 표시)
- 2026-12-19 이진 값의 필터: 16진수 글자의 `0x`·`0X`를 받음(`BinaryFormatterHex.toBytes`, 칸 편집기·값 패널에도 적용, `BinaryFormatterHexNative`의 같은 처리는 지움),
  이진 칸의 Filter by Value가 표의 바이트로 =·≠를 둠, 연산자 조건으로 채운 팝업 칸은 치기 전까지 그 조건의 값("필터 팝업"의 "채운 값 칸"·"이진 값",
  "확인 (2026-12-19, 결함 490 …)", `chromite/defect-490-binary-filter-text`). 텍스트 형식에서 친 글자의 한계는 "이진 값"에 적음(바꾸지 않음).
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 16진수 형식의 칸 편집기·값 패널·붙여넣기·저장한 필터 읽기, MySQL·Oracle·PostgreSQL 등 16진수 하위
  형식의 글자 읽기, Filter by Value 메뉴, Filter by Value 뒤 팝업 적용(모든 형식), 팝업 조건을 다시 열어 적용)
- 2026-12-19 이진 값 글자 읽기: 16진수 형식은 숫자가 아닌 글자와 홀수 개의 숫자를 받지 않고(팝업은 "값이 올바르지 않습니다"), 텍스트 형식은 0xA1–0xFF 글자를
  같은 바이트로 읽으며(`GeneralUtils.convertToBytes`), `x'…'` 형식은 끝을 더 자르지 않음("필터 팝업"의 "이진 값", "확인 (2026-12-19, 결함 492 …)",
  `chromite/defect-492-binary-text-parsers`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 이진 열의 열 필터 팝업 조건(16진수·텍스트 형식),
  저장한 필터·최근 필터의 이진 값 읽기, 데이터 가져오기로 글자를 이진 열에 넣기, MySQL·Oracle·PostgreSQL 등 16진수 하위 형식의 글자 읽기)
- 2026-12-19 "이진 값"의 텍스트 형식 한계: SQL Server 연결은 이진 표시 형식의 기본값이 16진수라 고르지 않으면 해당하지 않음(결함 500,
  `chromite/defect-500-mssql-binary-hex`, 문서만 이 파일에서 고침). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 Base64·텍스트 형식 글자 읽기: Base64 형식은 아닌 글자, `=`로 채우지 않은 끝 묶음, 끝이 아닌 `=`, 맞지 않는 `=` 개수, 한 글자 끝 묶음,
  마지막 바이트 뒤 비트를 받지 않고(공백·줄바꿈은 건너뜀), 텍스트 형식은 0xFF보다 큰 글자를 받지 않음("필터 팝업"의 "이진 값", "확인 (2026-12-19, 결함 510 …)",
  `chromite/defect-510-base64-parse`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Base64·텍스트 형식에서 이진 열의 열 필터 팝업 조건과 칸 값 설정,
  저장한 필터·최근 필터의 이진 값 읽기, 데이터 가져오기로 글자를 이진 열에 넣기)
- 2026-12-27 수동 커밋의 값 읽기가 연결을 쥠(작업 799, `chromite/task-799-own-savepoint-statement`): 실패한 읽기의 되돌리기가 그 사이 사용자가 실행한 문장을 말없이 되돌렸다. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: 열 필터의 값 목록, 같은 연결을 쓰는 다른 문장의 기다림
- 2026-12-28 별칭이 있는 열의 필터가 말없이 다른 행을 보이던 것을 고침(작업 967, `chromite/task-967-filter-names`, "별칭이 있는 열"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 열 필터 팝업과 Filter by Value, 머리글 정렬, 값 목록과 그룹 패널, 행 수 세기, 외래 키 이동의 조건, 저장한 필터·최근 필터, 필터가 걸린 결과의 내보내기
- 2026-12-29 연산자와 값 처리를 `ColumnCondition`으로 나눔: 쿼리 디자이너의 조건과 같이 쓴다. 만드는 조건은 같다
