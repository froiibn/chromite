# Swing 결과 값 편집기 나머지 (참조 값, SET, 배열·구조체·hstore, 16진수, 외부 편집기, UUID)

## 목적

#154([swing-grid-editing.md](swing-grid-editing.md))가 남긴 SWT 값 편집기를 Swing 결과 그리드로 옮긴다. SWT 대조 B-R14의 나머지, D-P28, D-M18이다
([swt-parity/B-editors.md](swt-parity/B-editors.md), [swt-parity/D-db-specific.md](swt-parity/D-db-specific.md)).

| 기능 | SWT | Swing |
|---|---|---|
| 참조 값 고르기(외래 키, 검색) | `ReferenceValueEditor` | `ResultSetReferencePicker` |
| 테이블의 설명 열(사전) | `EditDictionaryPage` | `DictionaryColumnsDialog` |
| MySQL/MariaDB `SET` 여러 값 고르기 | `MySQLEnumValueManager` | `ResultSetValueDialogs` (SET) |
| 배열·구조체 편집 | `ComplexObjectEditor`, `ArrayValueManager`, `StructValueManager` | `ResultSetValueDialogs` (배열, 구조체) |
| PostgreSQL hstore | (SWT는 값 관리자를 주석 처리, 글자) | `ResultSetValueDialogs` (hstore 키·값 표) |
| PostgreSQL money, bit string | `StringValueManager`(주석 처리), `BitStringValueManager` | 글자 편집, 비트 문자열은 0·1만 |
| `OBJECT` 열 글자 편집(PostgreSQL uuid, inet 등) | `ObjectValueManager`(= `StringValueManager`) | `ResultSetEditModel` 편집 대상에 `OBJECT` |
| Oracle 객체 형식 편집 | `ComplexObjectEditor`, `StructValueManager` | `ResultSetValueDialogs` (구조체, 속성 값으로 새 구조체) |
| 커서(REFCURSOR) 보기 | `CursorViewDialog` | `ResultSetCursorView` (값 보기) |
| 이진 값 16진수 편집(찾기·바꾸기, 오프셋으로 이동, 삽입·덮어쓰기) | `ui.editors.hex` `HexEditControl` | `ResultSetHexEditor` |
| 외부 편집기 | `ContentValueManager` "Open in external editor"(열기만) | `ResultSetExternalEditor`(저장하면 셀에 넣음) |
| UUID 만들기 | `GenerateUUIDHandler` (Ctrl+Shift+Alt+U) | 그리드 "UUID 만들기" (같은 단축키) |

모든 편집기는 셀 값만 바꾼다. DB는 #154처럼 Save 또는 저장하고 커밋으로 바뀐다(수동 커밋 연결의 Save는 열린 트랜잭션에 둠, 저장하고 커밋은 그 전 변경을 먼저 묻고
기본 단추는 Cancel). 실행 취소, 변경 미리 보기, 저장 뒤 다시 읽기도 그대로다.

## 구조

`com.seizia.chromite.ui.swing` 번들이고, 모델은 표 끝의 두 곳만 바꿨다(앱 변경 414). 새 번들·새 의존은 없다(PostgreSQL·MySQL 모델 번들 의존은 원래 있었다).

| 클래스 | 새/변경 | 역할 |
|---|---|---|
| `ResultSetValueDialogs` | 새 | 칸 형식 판단(`getKind`), SET·배열·구조체·hstore 대화상자, hstore 글자 읽기·만들기 |
| `ResultSetReferencePicker` | 새 | 참조 값 고르기 대화상자(사전 접근기, 검색, 더 읽기, 설명 열 단추) |
| `DictionaryColumnsDialog` | 새(2026-12-15) | 테이블의 설명 열 대화상자(열 고르기·순서, 자동으로 되돌리기, 가상 모델에 저장) |
| `internal/DictionaryMessages` (+ `.properties`, `_ko.properties`) | 새(2026-12-15) | 설명 열 대화상자와 메뉴·단추의 문구(영어·한국어) |
| `ObjectExplorerPanel` | 변경(2026-12-15) | 테이블·뷰 메뉴의 Description Columns…(Object Details 목록 탭의 행 메뉴도 같은 항목) |
| `ResultSetHexEditor` | 새 | 16진수 편집 대화상자(찾기·바꾸기 줄, 오프셋으로 이동, 삽입·덮어쓰기) |
| `ResultSetCursorView` | 새(2026-12-15) | 커서의 행 읽기(`Snapshot`)와 읽기 전용 표 대화상자, PostgreSQL 커서의 행을 읽는 문장 |
| `ResultSetExternalEditor` | 새 | 임시 파일로 기본 프로그램 열기, 저장 감지, 셀에 넣기 |
| `internal/ValueEditMessages` (+ `.properties`, `_ko.properties`) | 새 | 이 기능의 화면 문구(영어·한국어) |
| `ResultSetGrid` | 변경 | "값 편집"(Shift+Enter), "UUID 만들기", 글자 편집기 끝의 대화상자 단추, 비트 문자열 입력 거르기, `showStatus`, Oracle 객체 형식 칸의 편집은 대화상자로 |
| `ResultSetViewerPanel` | 변경 | "16진수로 편집", "외부 편집기로 열기", "값 보기" 메뉴, 결과를 닫을 때 외부 편집 멈춤, 배열·구조체·커서 값은 "값으로 필터"에 넣지 않음 |
| `ResultSetEditModel` | 변경 | `OBJECT`·`ARRAY`·`STRUCT`(PostgreSQL, Oracle) 열 편집, Oracle 객체 형식은 대화상자로만(`isDialogOnlyColumn`), SET 열 표시(`isMultiValueColumn`) |
| `ResultSetGridReceiver` | 변경 | 배열·구조체 값(`isComplexValue`)을 놓아 주지 않고 원래 값으로 남김, 커서의 행을 읽어 칸 값으로 남김(PostgreSQL `refcursor`는 읽지 않고 문장만) |
| `ResultSetEditPersister` | 변경 | 저장 뒤 다시 읽은 행의 배열·구조체 값도 남김 |
| `ResultSetEnumValues` | 변경 | MySQL `SET` 허용 값도 읽음, `isMultiple` |
| `ResultSetValuePanel` | 변경 | NULL 배열·구조체(값 없는 값 객체)를 NULL로 보임, 커서의 행을 탭으로 나눈 글자로 보임, 머리글 제목의 도구 설명이 전체 글 |
| `JDBCStructValueHandler` (`model.jdbc`) | 변경(2026-12-16) | NULL 구조체를 형식 이름과 함께 바인딩(`setNull(i, STRUCT, 형식 이름)`), NULL 구조체는 읽어 온 구조체 없이 형식의 속성만 가진 값(`isNull` 참, 결함 423) |
| `PostgreRefCursor` (`ext.postgresql`) | 변경(2026-12-26) | 이름만 가진 값(`DBDCursor`가 아님)과 행을 읽는 문장 `getFetchStatement` |
| `PostgreResultSetImpl` (`ext.postgresql`) | 새(2026-12-26) | `refcursor` 칸의 `getObject`를 이름으로(드라이버는 커서를 읽고 닫음). `PostgreJdbcFactory`가 만든다 |

## 설계 결정과 이유

### 어떤 칸이 대화상자를 여나

SWT는 값 관리자 확장점이 형식마다 편집기를 골랐다. Swing에는 그 확장점이 없어 `ResultSetValueDialogs.getKind`가 모델 정보만으로 정한다(DB를 읽지 않음).

1. `SET` 열(`MySQLTableColumn.isTypeSet`)
2. 외래 키 열: 바인딩이 이미 아는 관계(`DBDAttributeBinding.getReferrers`, 실제·가상 외래 키, #164의 `ResultSetReferences.getCellAssociations`)
3. 자료형 `ARRAY`, `STRUCT`
4. 값 처리기가 `PostgreHStoreValueHandler`

여는 길은 세 가지다: 오른쪽 클릭 "값 편집", Shift+Enter(SWT "Open value editor"와 같은 키), 셀 글자 편집기 끝의 단추(외래 키는 돋보기, 나머지는 "…").
대화상자가 없는 칸에서 "값 편집"은 상태 줄에 "글자로 편집하세요"를 쓴다. LOB 칸은 #154처럼 값 패널을 연다.
대화상자는 셀만 바꾸므로 OK가 기본 단추이고 Esc는 취소다(날짜 선택기와 같음).

### 참조 값 고르기

- 값 목록은 모델의 사전 접근기(`DBSDictionary.getDictionaryAccessor`)가 읽는다. 어느 외래 키인지는 SWT처럼 `DBStructUtils.getEnumerableConstraint`,
  참조되는 열은 `DBUtils.getReferenceAttribute`. 설명 열·정렬·검색 SQL도 접근기가 만든다. 그래서 실제·가상 외래 키 모두이고 DB마다 다른 코드는 없다.
- 여러 열 외래 키는 같은 행의 다른 키 열 값을 조건으로 준다(SWT `restColumns`). 열의 짝은 외래 키의 것이다([generic-keys.md](generic-keys.md) "외래 키의 참조 열").
- 한 번에 읽는 수는 연결 설정 `dictionary.max.rows`(기본 200). 검색어가 없으면 처음부터(`getValues`), 있으면 값·설명에서 대소문자 없이(`getSimilarValues`).
  "더 읽기"가 다음 묶음을 붙인다. SWT의 지금 값 주변 읽기(`getValuesNear`)는 접근기마다 지원이 달라 쓰지 않았고, 읽은 목록에 지금 값이 있으면 고른다.
- **고른 값 유지:** "더 읽기"는 행을 끝에 붙였다고만 표에 알린다(`fireTableRowsInserted`). 데이터 전체가 바뀌었다는 알림(`fireTableDataChanged`)은 `JTable`이
  선택을 지워 확인이 꺼졌다. 그래서 고른 행과 스크롤 위치가 그대로다. 새 목록(찾기, 설명 열 저장)은 그때까지 고른 값이 새 목록에 있으면 그 값을, 없으면 셀의 지금 값을
  고르고 그 행으로 스크롤한다. 둘 다 없으면 고른 것 없이(확인 꺼짐) 목록 맨 위를 보인다. 새 목록은 첫 묶음만 읽으므로 "더 읽기"로 읽었던 뒤쪽 값은 다시 고른 상태로
  돌아오지 않는다. 고르기에는 정렬이 없다(머리글 정렬 없음).
- 읽기는 백그라운드 Job, 입력이 바뀌면 0.3초 뒤 다시 읽고 늦게 끝난 이전 결과는 버린다(세대 번호).
- 고른 키는 열의 값 처리기가 셀 값으로 바꾼다(`parseObject`).
- 값과 설명은 결과 표의 칸과 같은 한 줄 글자로 보인다(`ResultSetDisplayOptions.toCellText`, 결함 480): 표의 칸 그리기는 줄바꿈을 그리지 않아 `a⏎b`가
  `ab`인 값과 같아 보였다. 고른 값과 복사되는 글자는 그대로다.
- 아래 줄 왼쪽 "더 읽기" 다음의 "설명 열" 단추가 참조하는 테이블의 설명 열 대화상자를 연다(아래). 저장하면 목록을 다시 읽는다. 단추는 첫 읽기가 외래 키를 푼 뒤 켜진다.

### 설명 열

다른 테이블의 외래 키가 이 테이블을 가리킬 때 키 값 옆에 보일 열이다(SWT `EditDictionaryPage`, 모델 이름은 사전 `DBVEntity.descriptionColumnNames`).

- **여는 곳:** 개체 탐색기에서 테이블·뷰의 오른쪽 클릭 Description Columns…(View Diagram 다음, Object Details 목록 탭의 행 메뉴에도 같은 항목), 참조 값 고르기의 "설명 열" 단추(아래 줄, "더 읽기" 다음).
  SWT는 테이블 편집기의 Virtual 탭, 결과의 가상 엔터티 대화상자, 참조 값 편집기의 단추, 필터 값 목록의 링크, 참조 힌트 Alt+클릭에서 열었다. Swing에는 테이블 편집기 탭과
  가상 엔터티 대화상자가 없어 테이블 자체의 메뉴(사용자가 테이블 설정을 찾는 곳)와, 틀린 설명을 보는 자리인 고르기 대화상자에 두었다. Swing의 필터 값 목록은 사전을 읽지 않는다.
- **대화상자:** 위에 자동 값("자동: 열"), 아래에 테이블의 열(확인란, 이름, 형식. PostgreSQL `ctid`·`xmin` 같은 숨은 열과 의사 열은 빼되 저장된 것은 보임)과 위로 이동·아래로 이동. 저장한 설명 열이 고른 채 그 순서로 맨 위, 나머지 열이 테이블 순서로 뒤에 온다.
  단추는 확인 / 자동으로(설정이 있을 때) / 취소이고 기본 단추는 취소다(가상 키 대화상자처럼 연결 설정을 바꾸므로). 아무 열도 고르지 않은 확인은 받지 않는다:
  빈 글자는 모델이 질의에 그대로 넣어 참조 값 읽기가 실패한다.
- **자동 값:** 설정이 없으면 모델이 키 열마다 길이가 맞는 글자 열을 고른다(`DBVEntity.getDefaultDescriptionColumn`, 이름 패턴 `resultset.reference.value.description.column.patterns`).
  대화상자의 자동 값은 SWT처럼 테이블의 가장 좋은 키(`DBUtils.getBestTableIdentifier`)의 첫 열로 셈한 것이다. 키가 없는 테이블은 "자동: 없음(테이블에 키가 없음)"이다.
  "자동으로"는 설정을 지운다(`null`). 다른 가상 모델 설정이 없는 테이블이면 저장 파일에서 그 테이블 항목이 사라진다(`hasValuableData`).
- **저장:** 고른 열을 따옴표 친 이름(`DBUtils.getQuotedIdentifier`)으로 쉼표로 이어 `DBVEntity.setDescriptionColumnNames`에 넣고 `DBPDataSourceContainer.persistConfiguration()`으로
  연결 설정 파일(`data-sources.json`의 `virtual-models`, 테이블 항목의 `description`)에 쓴다. 열 이름만 남고 데이터는 없다. **DB에는 아무 문장도 보내지 않는다**(열 목록과 키는
  모델의 메타데이터에서 읽음). 그래서 트랜잭션·읽기 전용 연결과 관계없다. SWT로 정한 설정도 같은 곳·같은 형식이라 그대로 읽힌다.
- **읽는 곳:** 모델의 `DBVUtils.getDictionaryDescriptionColumns`. Swing에서는 참조 값 고르기(사전 접근기)와 SQL 자동 완성의 값 제안(`SQLCompletionAnalyzer`, 외래 키 열의 값)이다.
  결과 그리드 칸·툴팁·참조 패널·필터 값 목록은 사전을 읽지 않는다.
- **없는 열:** 저장한 이름을 열에 맞추는 것은 모델의 규칙(`DBVEntity.getDescriptionColumns`: 쉼표로 나누고 따옴표를 벗겨 대소문자 없이)을 그대로 쓴다. 맞는 열이 없는 이름(나중에 지우거나
  이름을 바꾼 열, SWT에서 직접 쓴 식)은 형식 칸이 "없음"인 행으로 고른 채 보인다. 고른 채 두면 그 글자를 그대로 다시 쓰고, 끄면 빠진다. 모델은 설정 글자를 질의에 그대로 넣으므로
  그런 설정이 남아 있으면 참조 값 고르기는 값을 읽지 못하고 확인이 꺼진다(창은 열려 있고 "설명 열" 단추로 고칠 수 있음). 첫 읽기나 찾기에서 읽지 못한 이유(DB 오류 전체,
  원인마다 한 줄)는 목록 자리에 줄을 바꾸는 글로 보인다(관리 표의 "읽을 수 없음" 안내와 같은 방식). 글이 목록 자리보다 길면 목록의 스크롤 막대로 보고, 다음 읽기가
  되면 목록이 돌아온다. "더 읽기"가 실패하면 이미 읽은 목록과 선택은 그대로이고, 이유는 상태 줄에 오류 색 한 줄(전체 글은 도구 설명)로 보이며 "더 읽기"가 다시 켜져
  다시 시도할 수 있다. 다음 읽기에서 상태 줄은 보통 색으로 돌아온다.
- **상태 줄:** 상태 글(값 수, 읽는 중)은 목록 바로 아래 제 줄에 대화상자 폭 전체로 있고, 그 아래가 단추 줄(왼쪽 더 읽기·설명 열, 오른쪽 확인·취소)이다. 단추 줄에
  끼우면 기본 크기에서 남는 폭이 영어로 몇 글자뿐이라 값 수가 잘렸다. 대화상자보다 긴 글만 "…"로 줄고 전체 글은 도구 설명이다. 흐름 배치(`FlowLayout`)는 긴 글을
  줄 높이가 보여 주지 않는 둘째 줄로 넘기므로 쓰지 않는다. 대화상자의 최소 크기는 배치한 크기에서 셈한다: 폭은 두 단추 묶음이 겹치지 않는 만큼, 높이는 목록이
  몇 줄 남고 상태 한 줄이 들어가는 만큼이다.
- **SWT와 다른 점:** SWT의 직접 입력 식 칸(사용자가 쓴 SQL 식을 모델 질의에 넣음)과 열 구분자 칸(앱 전체 설정 `resultset.dictionary.columnDivider`를 이 대화상자에서 바꿈)은
  옮기지 않았다. 구분자는 기본값(공백)대로 쓰인다. SWT에도 미리 보기는 없었다.

### SET

허용 값을 확인란으로 고른다. 결과 글자는 고른 값을 선언 순서로 쉼표로 이은 것(MySQL이 쓰는 형식). NULL 열이면 "값 전체가 NULL" 확인란이 있다.
허용 값은 서버가 저장하는 값 그대로다(모델이 `COLUMN_TYPE`의 이스케이프를 풂, 결함 488, [swing-grid-editing.md](swing-grid-editing.md) "ENUM").
확인란의 글자는 결과 표의 칸과 같은 한 줄 글자다(`ResultSetDisplayOptions.toCellText`, 결함 486): 확인란은 줄바꿈을 그리지 않아 `a⏎b`가 `ab`인 값과 같아 보인다.
그래서 결과 글자는 확인란의 글자가 아니라 허용 값으로 만든다("공백 문자 표시"를 켜도 `a·b`가 아니라 `a b`).
글자 편집(F2)도 그대로다. ENUM 콤보는 SET 열에는 쓰지 않는다(`ChoiceCellEditor.hasChoices`).

### 배열·구조체

- **값을 남긴다.** #154까지 수신기는 배열·구조체 값 객체를 표시 문자열로 바꾸고 놓아 주어 이 열은 읽기 전용이었다. 그런데 `JDBCCollection`·`JDBCComposite`는
  읽을 때 요소를 단순 값으로 바꿔 갖고(드라이버의 `Array`·`Struct`를 붙잡지 않음) `release`는 그 배열을 비울 뿐이다. 그래서 놓아 주지 않고 편집 모델에 남긴다
  (`ResultSetGridReceiver.isComplexValue`). 저장 뒤 다시 읽은 행도 같다. XLSX용 값에는 넣지 않는다. 칸 값(`cellValues`)에는 구조체(아래 "값 보기")와
  배열(2026-12-17, 읽기 전용 결과의 SQL 생성·Copy As SQL, [swing-result-generate-sql.md](swing-result-generate-sql.md) "결과 칸의 SQL 값")을 넣는다.
- **글자 편집:** 값 처리기의 편집 형식(PostgreSQL `{a,"b c"}`, `(1,2,"x")`)으로 고치고 처리기가 값으로 바꾼다(SWT `StringValueManager`의 인라인 편집과 같음).
- **대화상자:** 항목마다 한 줄. 글자는 항목 형식의 값 처리기가 편집 형식으로 만들고 값으로 바꾼다(SWT `ComplexObjectEditor`와 같은 호출). 새 값은 원래 값 객체를
  복제해(`DBDValueCloneable`) 항목만 바꾼다: 요소 형식과 처리기가 그대로라 PostgreSQL 처리기가 배열 문자열·복합 형식 문자열로 바인딩한다.
  배열은 추가·제거·위로·아래로, 구조체는 속성 이름과 형식을 보인다. 안에 든 배열·구조체는 여기서 고치지 않는다: 글자로 고치는 열(PostgreSQL)은 셀 글자로(F2)
  고치고, 대화상자로만 고치는 열(Oracle 컬렉션·객체)에서는 고칠 수 없다. 빈 글자는 빈 문자열, NULL은 "항목을 NULL로".
  글자를 바꾸지 않은 항목은 읽어 온 값 그대로 남는다(`EntriesEditor.parseItem`). 편집 글자는 표시 형식이라(시각은 `HH:mm:ss`, 타임스탬프는 밀리초까지)
  모든 항목을 그 글자에서 다시 읽으면 다른 항목만 고쳐도 시각의 소수 초가 잘려 저장되었다. 고친 항목의 글자는 그 처리기가 읽는다
  (PostgreSQL 시각은 아래처럼 소수 초를 다 받는다).
- **대화상자를 열지 못하는 까닭은 열에 맞게 쓴다.** 요소가 배열·구조체인 배열은 글자로 고치는 열이면 "Nested arrays and structures are not edited here; edit
  the cell as text (F2)", 대화상자로만 고치는 열이면 "Nested arrays and structures can't be edited"다(그 열에서 F2는 같은 대화상자를 다시 연다).
  속성이 없는 구조체(PostgreSQL `CREATE TYPE … AS ()`, 형식을 모르는 값)는 안에 든 값이 아니므로 글자로 고치는 열이면 "This cell has no value editor; edit it as
  text (F2)", 대화상자로만 고치는 열이면 "The type of this structure is not known…"이다.
- **줄바꿈이 있는 항목은 표에서 고치지 않는다**(`ResultSetValueDialogs.keepLineBreakEntries`, 결함 464). 항목 편집기는 한 줄 `JTextField`라 그 문서가 LF를
  공백으로 바꿔 받는다. 그래서 `a⏎b` 항목을 열면 `a b`가 보이고, 아무것도 치지 않아도 편집이 끝나면(Enter, OK, 다른 칸 누르기) 공백이 값이 되어
  저장되었다(CRLF는 CR과 공백). 편집 글자에 LF나 CR이 있는 항목(hstore는 키도)은 안에 든 배열·구조체처럼 읽기 전용(흐리게)이고 읽어 온 값 그대로 저장된다.
  도구 설명이 까닭을 쓴다: 글자로 고치는 열은 "Values with line breaks are not edited here; edit the cell in the value panel (F2)"(그 칸의 F2는 값 패널을 연다,
  [swing-grid-editing.md](swing-grid-editing.md) "줄바꿈이 있는 값"), 대화상자로만 고치는 열(Oracle 컬렉션·객체)은 "Values with line breaks can't be edited".
  그런 항목도 지우기·옮기기는 되고 "항목을 NULL로"는 건너뛴다. SWT `ComplexObjectEditor`는 항목의 Enter로 한 줄 `Text`, Shift+Enter로 여러 줄 편집기
  (`StringInlineEditor`의 편집기 형식)를 열었다. 이 대화상자에는 여러 줄 편집기가 없어 새로 만들지 않고 값 패널로 보낸다.
- **항목의 글자**(결함 480): 항목 표의 칸은 결과 표의 칸과 같은 한 줄 글자로 그린다(`ResultSetDisplayOptions.toCellText`, `EntryRenderer`): 줄바꿈은 공백,
  결과 연결의 "공백 문자 표시"를 켜면 `¶`·`·`·`»`. 칸을 그리는 레이블은 줄바꿈을 그리지 않아 `a⏎b` 항목이 `ab` 항목과 같아 보였다(`c␍⏎d`는 `cd`).
  표의 값과 복사되는 글자는 항목 글자 그대로다. 값 보기(구조체 속성, 읽기 전용)도 같다.
- **배열·구조체 안 요소의 글자**(`JDBCComplexValueHandler.getElementFormat`): 그리드·레코드 보기·복사 같은 표시 글자(UI)에서 요소(배열 요소,
  구조체 속성)는 그 값의 편집 글자(EDIT)로 쓴다. 혼자 있는 값의 표시 글자는 숫자에 지역 설정의 자릿수 묶음·소수점 기호를 붙이고 끝의 0을 버려
  (`100,000`, `1.50` → `1.5`) 요소 사이의 쉼표와 헷갈리고(`{100,000}`) 대화상자의 요소와 다른 수로 보였다. 편집 글자는 배열·구조체
  대화상자가 그 요소에 보이는 글자다: 숫자는 자릿수 묶음 없이 제 자릿수(`100000`, `1.50`), 날짜·시간은 표시 형식(같은 형식 열의 칸과 같음),
  SQL 리터럴의 따옴표·`TIMESTAMP`는 없다. 안에 든 배열·구조체는 같은 규칙을 다시 따른다. 열 칸 하나의 숫자는 전처럼 표시 형식(`100,000`)이다.
  SQL 글자(NATIVE: SQL 생성, Copy As SQL, SQL 내보내기, 저장)는 바뀌지 않는다. PostgreSQL의 SQL 글자에서 `bytea`, XML, JSON, 날짜 요소는 서버가 읽는 글이다
  ([swing-data-transfer.md](swing-data-transfer.md) "PostgreSQL 값의 글").
  - PostgreSQL 배열은 서버의 배열 글자처럼 요소를 큰따옴표로 묶는다(빈칸·탭·줄 바꿈·쉼표가 든 요소, `{"2020-05-17 10:11:12.123",NULL}`).
    탭·줄 바꿈이 든 요소는 SQL 글자와 저장에서도 묶는다: 빈칸만 묶던 때는 끝의 탭·줄 바꿈을 서버가, 가운데 것은 편집 글자를 다시 읽을 때
    `PostgreValueParser`가 버렸다(`E'\tlead'` → `lead`).
  - PostgreSQL 복합 형식의 그리드 글자와 편집 글자는 SQL 글자처럼 속성을 큰따옴표로 묶는다(`(100000,1.50,2020-05-17,"a,b ""q""","(1,2020-05-17)")`).
  - PostgreSQL 배열·복합 형식의 편집 글자(값 패널, 칸 편집 F2, 대화상자의 안에 든 복합 형식)에서 날짜·시간 요소는 서버 글자다
    (`PostgreArrayValueHandler.getElementText` → `PostgreDateTimeValueHandler.getServerText`: `23:59:59.5`, `10:11:12.5+09:00`,
    `"2020-05-17 10:11:12.123456"`, timestamptz는 JVM 시간대의 오프셋을 붙인 `"2020-05-17 10:11:12.000001+09:00"`, `2020-05-17`, `24:00:00`).
    나머지 요소는 제 편집 글자다. 편집 글자를 고쳐 적용하면 처리기가 글자 전체를 요소마다 다시 읽으므로 고치지 않은 요소도 이 글자에서 읽힌다.
    그래서 이 글자는 읽으면 읽어 온 값과 똑같은 값이 되어야 한다. 표시 형식(`HH:mm:ss`, 밀리초)으로 쓰던 때는 요소 하나만 고쳐도 다른 시각 요소의
    소수 초가 잘려 저장되었다(`23:59:59.5` → `23:59:59`, `….123456` → `….123`, timetz·timestamptz도). 복합 형식은 속성의 SQL 글자를 따옴표 없이 써서
    (`(7.2500,'23:59:59.5',…,a,b "q" (x) \ y,…)`) 쉼표·따옴표·괄호·백슬래시가 든 글자 속성이 갈라져 저장이 실패하거나(`invalid input syntax`),
    복합 형식 배열에서는 고치지 않은 요소가 조용히 바뀌어 저장되었다(`x,y "z"` → `x`, 빈 문자열 → NULL). 서버 글자의 날짜(`2020-05-17`)는 표시
    형식과 상관없이 날짜로 읽는다. 복합 형식의 편집 글자는 서버 글자처럼 줄 바꿈이 든 속성도 묶는다. 서버와 Chromite 모두 묶지 않은 줄 바꿈도
    그대로 읽으므로 SQL 글자는 묶지 않는다. `bytea`, XML, JSON 요소는 그리드 글자(UI)에서도 서버 글자다(`\x00ff`).
  - PostgreSQL 복합 형식의 글자(읽어 온 값, 익명 레코드 `ROW(…)`, 복합 형식 배열의 요소, 안에 든 복합 형식, 값 패널·F2에서 고친 편집 글자)는 서버의
    레코드 입력 규칙으로 속성을 나눈다(`PostgreValueParser.parseRecordFields`): 빈 칸은 NULL, `""`는 빈 문자열, 큰따옴표 안의 `""`는 `"`, 백슬래시는
    다음 글자를 그대로 넣고, 나머지 글자(CR·LF·탭·빈칸)는 다 지킨다. 전에는 CSV 한 줄로 읽혀(줄 단위 읽기) 속성의 CR LF와 홀로
    있는 CR이 LF가 되었다. 그래서 줄 바꿈이 CR LF인 속성을 가진 복합 형식은 다른 속성 하나만 고쳐 저장해도 그 속성이 LF로 바뀌어 저장되었다
    (복합 형식 열, 복합 형식 배열, 안에 든 복합 형식 모두). 글자 배열(`text[]`)은 따로 읽어(`parseArrayString`) CR을 지켰다. 따옴표 밖 줄 바꿈에서
    끝나 뒤의 속성을 잃던 것도 같은 원인이었다. 편집 글자에 손으로 친 백슬래시도 서버처럼 다음 글자를 그대로 넣는다(`"c:\dir"`은 `c:dir`,
    값 패널은 백슬래시를 `\\`로 보인다). 함수 인수 기본값 목록은 값이 아니라 SQL 식 목록이라 따로 나눈다
    ([postgresql-routine-defaults.md](postgresql-routine-defaults.md)).
  - 일반 배열(`JDBCCollection.makeArrayString`: Oracle 컬렉션, 등록된 처리기가 없는 DB)과 일반 구조체(`JDBCStructValueHandler`: Oracle 객체,
    DuckDB STRUCT)는 데이터베이스의 글자 형식이 없다. 표시 글자(UI)에서 숫자·논리값·안에 든 배열·구조체는 그대로, 날짜·시간도 그대로(표시 형식에
    쉼표·따옴표·괄호가 있으면 묶음), 나머지는 작은따옴표로 묶고 안의 작은따옴표는 두 번 쓴다. NULL 요소는 배열에서 `NULL`, 구조체에서 `null`이다
    (Oracle: `{2020-05-17 00:00:00.000,NULL}`, `{'a,b','O''Brien',NULL}`, `[100000, 1.5, 2020-05-17 00:00:00.000, 'a,b', {100000,1.5}]`).
    편집 글자(EDIT: 값 패널, F2)와 SQL 글자는 전과 같다: 배열은 요소의 원래 형식 글자(날짜·시간은 이미 SQL 리터럴 `TIMESTAMP '…'`, 안에 든
    컬렉션·구조체는 그대로, 숫자·논리값 밖은 작은따옴표), 구조체는 속성 값의 Java 글자(`JDBCComposite.getStringRepresentation`). 편집 글자를
    바꾸지 않은 까닭: 칸에 친 글자는 요소로 나누지 않고 글자째(`JDBCArrayValueHandler.getValueFromObject` → `JDBCCollection.makeCollectionFromString`)
    드라이버에 넘어가므로, 고치지 않은 요소의 글자가 바뀌면 저장되는 값이 바뀔 수 있다. 그래서 일반 배열·구조체의 값 패널은 그리드와 글자가 다르다.
    Oracle 문장의 값은 형식 생성자다([swing-result-generate-sql.md](swing-result-generate-sql.md) "구조체 값").
  - ClickHouse 배열·`Map`(`ClickhouseArrayValueHandler`; 서버 기본 설정 `flatten_nested=1`에서는 `Nested` 열의 하위 열도 배열)과
    튜플(`ClickhouseStructValueHandler`)의 글자는 ClickHouse가 값을 쓰는 글자다(배열·튜플 글자는 그대로 SQL 리터럴). 배열 `[…]`, 튜플 `(…)`,
    `Map` `{'k':1}`, 요소 사이는 쉼표만. 문자열·날짜·시간 요소는 작은따옴표로 묶고 안의 작은따옴표·백슬래시·제어 문자는 ClickHouse처럼
    백슬래시로 이스케이프한다(`['a,b','O\'Brien','back\\slash','tab\there']`). SQL 문자열 하나(`'O''Brien'`)는 방언의 규칙대로 두 번 쓴다:
    둘 다 ClickHouse가 읽는다. 그리드 글자에서 숫자 요소는 편집 글자다(`[1234,5,-1000000,NULL]`, Decimal `[1.50,1234.00]`, 안에 든 배열
    `[[1234,5],[100000]]`). 문자열·날짜·시간·논리값 요소는 표시 글자와 편집 글자가 같다. 편집 글자와 SQL 글자는 요소마다 그 형식(EDIT,
    NATIVE)의 글자이고, 날짜·시간 요소의 SQL 글자는 처리기의 리터럴(이미 따옴표 안)을 그대로 쓴다(`['2020-05-17','2020-05-17 10:11:12.123']`).
    SQL 글자(NATIVE: 데이터로 SQL 만들기, Copy As SQL, 값으로 필터)에서 `Map`은 `Map`을 만드는 함수 호출 `map('k',1,'l',NULL)`이고, 요소가 하나이거나
    없는 튜플은 `tuple('x')`다(`('x')`는 문자열). 안에 든 배열·튜플·`Map`은 제 괄호가 있어 묶지 않는다(`[(1,'a'),NULL]`, `map('k',[1,2])`).
  - ClickHouse `DateTime`·`DateTime64` 값의 SQL 글자(`ClickHouseDateTimeValueHandler`)는 소수 초가 있을 때만 쓴다(`'2020-05-17 10:11:12.123'`,
    `'….123456789'`, 소수 초가 없으면 `'2020-05-17 10:11:12'`). 소수 초를 읽지 않는 `DateTime` 열의 글자는 그대로이고, 전에는 `DateTime64`
    값도 소수 초를 버려 만든 문장이 다른 값을 썼다. 열 하나와 배열 요소 모두 같다.
  - ClickHouse 배열 칸에 친 글자(F2, 값 패널)는 위 글자 규칙으로 요소를 나눈다(`ClickhouseArrayValueHandler.ValueTextReader`): 작은따옴표·큰따옴표
    안의 쉼표와 괄호는 요소 안 글자, 백슬래시 이스케이프(`\'`, `\\`, `\t`, `\n`, `\xHH` 등)와 두 번 쓴 따옴표는 그 글자, 따옴표 없는 `NULL`은
    NULL(전에는 문자열 `NULL`), 안에 든 배열·튜플·`Map`은 제 괄호까지 쓴 그대로의 글자 하나. 요소 값은 전처럼 문자열이고, 배열은 전처럼 DB의 문자열 형식 배열이다
    (모델 `JDBCCollection.makeCollectionFromString`과 같은 형식·처리기): 드라이버에 넘기는 값을 서버 없이 바꾸지 않았다. 그래서 숫자 배열도 칸을
    고친 뒤에는 문자열 요소로 보인다(`['1234','5']`, 전과 같음). 전에는 글자를 모든 쉼표에서 나누고 큰따옴표만 벗겨(모델
    `DBUtils.convertArrayStringToList`) `['a,b']`가 두 요소, 작은따옴표와 이스케이프는 값에 남았다. 닫히지 않은 따옴표·괄호 같은 잘못된 글자는
    오류로 알린다.
  - ClickHouse `Map` 열 칸에 친 글자(F2, 값 패널, 붙여넣기, NULL 칸의 배열 대화상자가 만드는 `{}`)는 값으로 만들지 않고 오류로 알린다
    (`ClickhouseArrayValueHandler.getValueFromObject`, "ClickHouse Map values can't be changed as text; change them with an SQL statement").
    까닭: `Map` 값(`ClickhouseMapValue`)은 저장할 때 `Map`이 아니라 항목 객체의 목록으로 바인딩된다(모델 `JDBCArrayValueHandler.bindParameter`가
    JDBC 배열이 아닌 컬렉션은 `getRawValue()`를 `setObject`로 넘김). 드라이버가 그 목록을 `Map`으로 받지 못하고, `Map`으로 바인딩하는 길은 서버와
    드라이버 없이 확인할 수 없다. 전에는 형식 파서(`ClickhouseTypeParser.makeValue`)가 글자를 `Map`으로 바꾸다 `ClassCastException`이 났다
    (`DBCException`이 아니라 칸 편집기가 오류를 보이지 못하고, 붙여넣기는 도중에 멈춤). 값으로 필터의 `Map` 글자는 전처럼 "잘못된 값"이다.
    튜플 열은 결과 표에서 고치는 열이 아니어서(구조체는 PostgreSQL 복합 형식·Oracle 객체만) 칸 글자가 들어오지 않는다.
  - ClickHouse 튜플 값(`ClickhouseTupleValue`)은 드라이버가 튜플로 주는 요소 값으로만 만든다(`ClickhouseTypeParser.makeValue`): `Object[]`나
    목록, 요소마다 하나씩 요소 순서대로. 튜플 글자는 값으로 만들지 않고 오류로 알린다(`ClickhouseStructValueHandler.getValueFromObject`,
    "ClickHouse Tuple values can't be made from text"). 글자가 들어오는 길은 값으로 필터의 입력("잘못된 값", 전과 같음), 저장한 필터(글자
    그대로 조건에 씀, 전과 같음), 데이터 가져오기·옮기기에서 튜플 열로 가는 글자 값(CSV 칸, 다른 DB의 글자 열: 전송 오류)이다. 글자로 만든
    튜플을 드라이버가 어떻게 바인딩하는지 서버 없이 확인할 수 없어 `Map` 글자와 같이 거절한다. `java.util.Map`이나 요소 수가 다른 값은 튜플
    값이 아니어서 처리기가 형식을 읽지 못한 값처럼 일반 구조체 값으로 둔다.
    전에는 형식 파서가 글자를 JSON으로 읽어 열쇠와 값을 한 줄로 늘어놓았다: `{"1":1,"2":"a"}`는 요소 2개에 값 4개라
    `ArrayIndexOutOfBoundsException`, `(1,'a')`는 `JsonSyntaxException`이었다(둘 다 `DBCException`이 아님). `java.util.Map`도 같게 늘어놓았다.
    이 두 분기는 `Map` 형식이 열쇠·값 두 요소의 튜플이던 때(upstream 2023-10 #20958, `ClickhouseMapType`이 `ClickhouseTupleType`을 이음)
    `Array(Map(…))`의 요소, 곧 항목 하나짜리 `Map`과 옛 드라이버의 `Map` 글자(`{'k':'v'}`, Gson이 작은따옴표도 읽음)를 `(Key, Value)`로 읽던 것이다.
    `Map` 형식은 2026-08(upstream #41700)부터 튜플이 아니고(`ClickhouseTuplesArrayType`) `Map` 분기가 따로 읽으므로 두 분기를 지웠다.
- **PostgreSQL 복합 형식은 속성마다 제 형식으로 읽고 쓴다.** 읽기(`PostgreValueParser.convertStringToValue`): numeric은 정확한 수(`BigDecimal`,
  NaN·Infinity만 실수로, 드라이버가 numeric 열을 읽는 것과 같음)다. 실수로 읽으면 `127`이 `127.0`, `1.50`이 `1.5`가 되고 긴 값이 잘린다.
  안에 든 배열·복합 형식, 익명 레코드(`ROW(…)`)의 속성, numeric 배열 열의 요소도 같은 변환이다. 쓰기: 처리기의 NATIVE 글자
  (`PostgreStructValueHandler.getValueDisplayString`)가 속성마다 그 처리기의 글자를 서버가 쓰는 대로 따옴표로 묶는다(안의 `"`는 `""`, `\`는 `\\`,
  NULL은 빈 칸, 빈 문자열은 `""`). SQL 생성·Copy As SQL·SQL 내보내기와 편집한 행의 저장(매개변수)이 모두 이 글자를 쓴다. 따로 있던 저장용 글자
  (속성 값 `toString`의 CSV)는 배열을 따옴표 없이 써서(`{a,b,null,q"q}`) 글자 배열을 가진 복합 형식을 저장하지 못했다(`malformed array literal`).
- **PostgreSQL 시각은 소수 초를 다 지킨다**(`PostgreDateTimeValueHandler`, time·timetz·timestamp·timestamptz). 서버 글자(복합 형식 속성, 배열 요소,
  칸·대화상자에 친 글자)는 드라이버가 열을 읽는 것처럼 읽는다: time은 `LocalTime`, timetz는 `OffsetTime`, timestamp는 같은 벽시계 시각, timestamptz는
  같은 순간의 `Timestamp`, `24:00:00`은 하루의 끝. 전에는 표시 형식(`HH:mm:ss`, `….SSS`)으로 읽혀 `23:59:59.5`가 `23:59:59`, `….123456`이 `….123`이 되었고
  timetz·timestamptz 속성은 글자로 남았다. 무한대(`infinity`)·BC·표시 형식 글자는 전처럼 표시 형식이 읽는다. SQL 글자(NATIVE)는 밀리초보다 고운
  소수 초를 다 쓰고(밀리초까지인 값은 전과 같음) timestamptz에 JVM 시간대의 오프셋을 붙인다. time·timetz는 `setTime`(`java.sql.Time`, 소수 초도
  오프셋도 없음) 대신 글자로 바인딩한다. 열의 그리드·값 패널 글자는 표시 형식 설정을 따른다(기본 `HH:mm:ss`). 배열·복합 형식의 편집 글자에서는
  서버 글자다(위 "배열·구조체 안 요소의 글자").
- **안에 든 NULL은 NULL로 보인다.** 일반 JDBC 구조체 처리기의 글자(그리드 글자와 `JDBCComposite.getStringRepresentation`, Oracle 객체 형식)는 NULL인 안의
  구조체·컬렉션을 다른 NULL 속성처럼 `null`로 쓴다(어느 깊이든). 전에는 안의 NULL 구조체가 제 속성 `[null, null]`, NULL 컬렉션이 `[NULL]`로 보였다.
  읽어 온 값인 안의 구조체는 속성이 모두 NULL이어도 `[null, null]`이다(위 "NULL 구조체는 NULL이다"와 같음). PostgreSQL은 처리기가 따로 쓰며 안의 NULL은 빈 칸이다.
- **구조체는 PostgreSQL 복합 형식과 Oracle 객체 형식을 편집한다.** 일반 JDBC 구조체 처리기(`JDBCStructValueHandler`)는 읽어 온 `Struct`를 그대로 바인딩해
  (`JDBCComposite.getStructValue`가 원래 구조체를 돌려줌) 복제한 값의 속성을 바꿔도 저장되지 않는다. 읽어 온 구조체가 없는 값은 지금 속성 값으로
  `Connection.createStruct(형식 이름, 속성)`을 만들어 바인딩한다. 그래서 Oracle 객체 형식 열(Oracle 연결의 `STRUCT` 열, 처리기 `JDBCStructValueHandler`)은
  대화상자가 복제하지 않고 같은 형식의 새 구조체(`JDBCCompositeStatic`, 읽어 온 구조체 없음)를 만들어 모든 속성을 넣는다(`rebuildStruct`).
  이 열에는 Oracle 처리기 `OracleObjectValueHandler`(일반 구조체 처리기를 이음)가 붙는다. 형식 이름은 `OracleDataType.getTypeName`(스키마를 붙인 이름)이다.
  안에 컬렉션이나 객체가 든 값은 속성 값을 드라이버가 받는 값으로 바꿔 만든다(아래 "Oracle 컬렉션"). 그 밖의 값은 일반 처리기와 같다.
- **Oracle 객체 형식은 대화상자로만 고친다**(`ResultSetEditModel.isDialogOnlyColumn`). 글자는 처리기가 형식을 모르는 구조체로 바꾸므로 받지 않는다(이유를 상태 줄에).
  칸 편집(F2, 두 번 클릭)도 대화상자를 연다. 모든 속성이 NULL인 새 구조체는 바인딩이 NULL로 하므로(`isNull`) 거절하고 "값 전체가 NULL"을 쓰라고 한다.
- **NULL 저장:** Set NULL이나 "값 전체가 NULL"은 처리기가 `setNull(i, Types.STRUCT, 형식 이름)`으로 바인딩한다. Oracle 드라이버는 사용자 정의 형식의
  이름 없는 `setNull`을 거절한다(`ORA-17068`). 형식 이름이 없는 형식은 전처럼 두 인수 `setNull`이다. 같은 일반 처리기를 쓰는 다른 DB(ClickHouse, DuckDB,
  등록된 처리기가 없는 일반 JDBC 구조체)도 이 바인딩을 거친다. PostgreSQL 복합 형식(`PostgreStructValueHandler`)과 커서 처리기는 `bindParameter`를
  따로 두어 바뀌지 않는다.
- **NULL 구조체는 NULL이다.** 처리기는 NULL 객체(읽은 값 NULL, 새 행의 `createNewValueObject`)를 읽어 온 구조체 없이 형식의 속성만 가진 값
  (`JDBCCompositeStatic`, 속성 모두 NULL)으로 만든다. 그래서 `isNull`이 참이라 그리드(회색 NULL), 값 패널, 복사, 내보내기, SQL 생성(`NULL`)이
  NULL로 다루고 저장은 NULL로 바인딩한다(새 행은 그 열을 `INSERT`에 넣지 않고, 행 복제는 NULL을 그대로 복사). 속성이 있어 대화상자가 값을 채울 수 있다.
  PostgreSQL 처리기의 NULL 표현과 같다. 읽어 온 구조체가 있는 값은 속성이 모두 NULL이어도 값이다(Oracle `TYPE(NULL, NULL)`은 `IS NULL`이 거짓):
  그리드에 `[null, null]`로 보이고, 다른 열을 고쳐 저장해도(객체 열은 `UPDATE`에 없음) 행 복제로 넣어도(읽어 온 구조체를 바인딩) 그대로 남는다.
- 구조체 대화상자는 NULL 값을 "값 전체가 NULL"이 켜진 채 연다(NOT NULL 열은 확인란이 없어 속성을 바로 고침). NULL로 둔 칸(Set NULL이나
  "값 전체가 NULL" 뒤에는 값 객체가 없음)도 열의 처리기가 만든 NULL 구조체로 열어 값으로 바꿀 수 있다.
  형식을 모르는 구조체(`JDBCCompositeDynamic`)는 같은 형식을 만들 수 없어 이유를 쓰고 열지 않는다.
- 다른 DB의 일반 JDBC 구조체는 이 길을 확인하지 않아 읽기 전용으로 둔다(값 보기로 속성을 본다).
  배열은 일반 처리기도 지금 요소로 `createArrayOf`를 만들어 바인딩하므로 편집 대상이다(드라이버가 거절하면 저장 오류가 Messages에 나옴).
- **Oracle 컬렉션(VARRAY, 중첩 테이블).** Oracle 드라이버는 `createArrayOf`를 구현하지 않는다(`ORA-17023`). 그래서 Oracle 처리기 공급자가
  `ARRAY`·`STRUCT`를 등록하고(plugin.xml) 컬렉션 열에 `OracleCollectionValueHandler`가 붙는다. 바인딩은 컬렉션 형식 자체의 이름(열·속성의 형식 이름)으로
  드라이버의 `OracleConnection.createOracleArray(형식 이름, 요소)`를 리플렉션으로 부른다(드라이버는 번들 의존성이 아님). 요소는 드라이버가 받는 값으로
  바꾼다: 안의 컬렉션은 다시 Oracle 배열(이름은 요소 형식), 객체는 구조체(안에 컬렉션·객체가 없으면 일반 처리기처럼 읽어 온 구조체, 있으면 속성 값을
  바꿔 `createStruct`), NULL 요소는 NULL. 같은 변환으로 객체 열 안의 컬렉션 속성도 저장된다. NULL 컬렉션은 `setNull(i, ARRAY, 형식 이름)`이다.
  새 행의 컬렉션 칸은 NULL로 시작한다(객체 형식 열과 같음, 새 행의 `INSERT`에 넣지 않음).
  글자로는 컬렉션을 만들지 않는다: 일반 변환은 글자 전체를 문자열 요소 하나로 만들어(`{'q','r'}` → 요소 하나) 잘못된 값이 조용히 저장될 수 있었다.
  처리기가 글자를 거절하고, 결과 표에서는 객체 형식처럼 대화상자로만 고친다(칸 편집·두 번 클릭이 배열 대화상자를 열고, 붙여넣기·값 패널 글자는
  "Collection values are changed in the value editor…"로 거절). 값 객체가 없는 칸(Set NULL 뒤)은 열의 NULL 컬렉션(요소 형식을 가짐)으로 연다.
  요소가 객체인 컬렉션은 대화상자가 항목을 고치지 않는다(전과 같음, "Nested arrays and structures can't be edited"): NULL로 두기, 행 복제, 객체 열 안에 든 채
  저장만 된다.
  저장 실패(VARRAY 최대 개수 초과, 잘못된 숫자 등)는 다른 저장 오류와 같다: 이 저장의 문만 저장점까지 롤백하고 바뀐 내용은 그리드에 남으며 커밋하지 않는다.
- **NULL 컬렉션과 빈 컬렉션은 다른 값이다.** 컬렉션 값의 같음(`AbstractDatabaseList.equals`)은 목록처럼 항목만 비교해 NULL(항목 수 0)과 빈 컬렉션을 같다고
  보았다. 그래서 구조체 대화상자로 다시 만든 객체의 빈 컬렉션 속성이 NULL로 남아 저장되었고(`JDBCComposite.setAttributeValue`가 같은 값으로 보고 건너뜀),
  NULL 배열 칸을 빈 배열로 바꾼 편집은 "바뀐 것 없음"이 되었다. 이제 한쪽이 NULL이면 둘 다 NULL일 때만 같다(모든 DB의 컬렉션 값).
- **배열 처리기의 오류는 원인을 남긴다.** 배열 형식을 풀지
  못한 오류(`ClickhouseArrayValueHandler`, ClickHouse 형식 파서의 오류)는 잡은 예외를 원인으로 넘겨 오류 대화상자와 로그에 실제 까닭이 남는다.

#### H2 배열의 글

H2에는 배열의 글이 없어, 칸을 고칠 때의 글은 앱이 만든 `{1,NULL,'it''s'}`다. 26.5.1까지는 이 글을 다시 읽지 못했다. `VARCHAR ARRAY`와 `JSON ARRAY`에는 글 전부가 요소 하나로 말없이 저장되고, 수와
날짜의 배열은 저장할 때 거절되었다. 칸 편집, 붙여 넣기, 값 패널, CSV 가져오기가 모두 같았다.

- `H2ArrayTextReader`가 글을 요소로 나눈다. `[a, b]`, 큰따옴표, `{{1,2},{3}}`도 읽는다. 요소는 열의 형식 이름이 말하는 형식으로 바꾼다(`H2ArrayValueHandler`).
- **읽지 못하는 글은 거절한다.** 괄호 없는 글, 빈 요소(`{a,,b}`), 닫지 않은 따옴표, 따옴표 없는 글 안의 따옴표와 괄호, 요소 형식이 될 수 없는 글이다. 오류에 자리와 예가 있다.
- **`JSON` 요소는 JSON의 글로 보인다**(`{'{"a":2}'}`). 전에는 16진수(`{'7B2261223A327D'}`)였다. 16진수로는 `31`이 수 31인지 `1`의 바이트인지 알 수 없다. 저장할 때는 바이트로 보낸다. 글로 보내면 드라이버가 JSON
  문자열로 만든다. 배열 대화상자의 항목, CSV, 복사도 같은 글이다. 배열이 아닌 `JSON` 열도 작업 909부터 같은 처리기(`H2JSONValueHandler`)로 읽어 글로 보인다([swing-data-transfer.md](swing-data-transfer.md) "H2의 JSON과 ROW").
- **기하 요소의 글에는 SRID, Z, M이 있다**(`SRID=4326;POINT ZM(1 2 3 4)`). 전에는 없어서, 글을 고치면 다른 요소의 것도 잃었다.
- **값으로 바꿀 수 없는 글은 거절한다.** `CLOB`과 `BLOB`은 요소의 글이 `[CLOB]`, `[BLOB]`이라 값이 없다. `ROW`의 글에는 값이 있지만(작업 909) H2가 글을 행으로 바꾸지 못한다.
- **`TIME`의 배열은 글로 보낸다.** 드라이버가 배열 안의 `LocalTime`을 밀리초까지 자른다.
- 배열의 요소 형식을 알려 주지 않는 H2 1.x에서는 요소를 글로 보내고 서버가 바꾼다.

### 값 보기

- 결과 오른쪽 클릭 "값 보기…"는 편집하지 않는 구조체(읽기 전용 결과, 저장하지 못하는 구조체 형식)와 커서 칸에서 켜진다. 편집할 수 있는 구조체는 "값 편집"이 연다.
  편집할 수 있는 결과의 읽기 전용 칸(커서, 저장하지 못하는 구조체)에서 "값 편집"(Shift+Enter)을 누르면 같은 보기를 연다.
- 구조체: 속성·형식·값 표(구조체 대화상자와 같은 표, 모두 읽기 전용)와 왜 고칠 수 없는지(읽기 전용 결과의 이유, 저장하지 못하는 형식). 단추는 닫기 하나다.
  그래서 수신기는 구조체 값을 읽기 전용 결과에서도 칸 값(`cellValues`)에 남긴다(놓아 주지 않는 값이라 자원은 그대로).

#### 긴 JSON과 XML (작업 1271, 1276)

값 패널은 JSON과 XML을 여러 줄로 정리해 보이고, 줄바꿈과 접기가 모두 켜져 있다. 작은 객체 4만 개짜리 배열(800KB, 16만 줄) 칸을 누르면 앱이 몇 분 멈췄다.
지금은 0.4초에 보이고 접기도 그대로 쓴다. 원인과 방법은 [swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md) "긴 글의 접기"에 있다.

### 커서 보기

- 커서 값(`DBDCursor`: Oracle `SYS_REFCURSOR`·`CURSOR(…)`)은 결과 집합·세션에 묶여 결과를 다 읽은 뒤에는 읽을 수 없다.
  그래서 수신기가 그 행을 읽을 때 커서를 연 같은 세션으로 행을 읽어(`ResultSetCursorView.read`, 처음 200행) 칸 값에 남기고 커서는 전처럼 놓아 준다.
  열린 커서·결과 집합이 남지 않는다. PostgreSQL `refcursor`는 읽지 않는다(아래 "PostgreSQL 커서").
- **취소:** 쿼리 창의 중지는 읽고 있는 커서 문장을 취소한다. 그 뒤의 커서는 읽지 않고 이름만 보인다.
- **비용:** Oracle `CURSOR(…)`는 커서 칸마다 행을 읽는 왕복이 약 1번 는다(왕복 60 ms 연결에서 커서 칸 200개: 11–12초, 읽지 않으면 0.8–2초). 결과를 읽는 동안 창은
  실행 중이고 중지할 수 있다.
- 값은 칸의 표시 문자열 그대로 그리드에 보이고, 값 패널은 탭으로 나눈 머리글·행(NULL은 `NULL`)과 "4행"·"처음 200행(나머지는 읽지 않음)"을, "값 보기"는 읽기 전용 표 대화상자를 연다.
  표는 결과 표처럼 Ctrl+C로 복사한다.
- 값 보기 표의 칸은 결과 표의 칸과 같은 한 줄 글자다(`ResultSetDisplayOptions.toCellText`, 결과 연결의 "공백 문자 표시"를 따름, 결함 486): 칸을 그리는 레이블은
  줄바꿈을 그리지 않아 `a⏎b`가 `ab`인 값과 같아 보였다. 표의 값(복사되는 글자)과 값 패널의 글자는 그대로다.
- 읽지 못한 커서는 그 오류를 보인다. 커서를 읽는 데 실패해도 결과는 그대로 보인다.
- 트랜잭션: 커서를 읽은 문장은 결과를 낸 문장과 같은 트랜잭션에 든다. 앱은 커밋·롤백하지 않는다.

### PostgreSQL 커서

- 앱은 `refcursor`를 읽지도, 옮기지도, 닫지도 않는다. 커밋 모드와 관계없다. 함수가 연 커서는 사용자의 트랜잭션에 있고 사용자가 `FETCH`로 읽는 것이라
  (PostgreSQL 문서의 "Returning Cursors": `BEGIN; SELECT f(…); FETCH ALL IN …; COMMIT;`), 앱이 손대면 사용자의 다음 `FETCH`가 실패하거나 다른 행을 준다.
- 되돌릴 방법이 없다. 앞으로만 가는 커서(`NO SCROLL`, 또는 뒤로 읽을 수 없는 쿼리)는 읽은 행을 되돌릴 수 없고, 저장점까지 롤백해도 커서의 위치는 돌아오지 않는다.
  뒤로 옮기는 데 실패한 커서는 그 뒤로 쓸 수 없고, 다시 읽으면 쿼리의 함수가 다시 실행된다.
- `PostgreRefCursor`는 행을 여는 `DBDCursor`가 아니라 이름만 가진 `DBDValue`다. 결과 표의 칸은 이름을, 값 패널과 "값 보기"는 읽지 않았다는 한 줄과 사용자가 실행할
  문장 `FETCH ALL IN "이름";`을 보인다(`ResultSetCursorView.unread`, 이름 안의 큰따옴표는 두 번 쓴다). 문장은 골라서 복사할 수 있다. NULL은 NULL로 보인다.
- 눌러서 읽는 단추는 두지 않았다. 누를 때는 이름이 같은 다른 커서일 수 있고, 앞으로만 가는 커서에서는 사용자의 행을 가져간다.
- **드라이버의 `getObject`도 커서를 읽고 닫는다.** PostgreSQL과 Redshift의 드라이버는 `refcursor` 칸(`Types.REF_CURSOR`)의 `getObject`에서 `FETCH ALL`과 `CLOSE`를 보낸다.
  `getString`은 이름만 준다. 그래서 `PostgreResultSetImpl`이 그 칸의 `getObject`·`getAttributeValue`에 이름을 준다. 값 처리기를 거치지 않는 기능(스크립트 작업의 로그
  `SQLScriptDataReceiver`, 예약 실행의 결과 `QueryScheduler`, 기본 값 처리기를 쓰는 일반 PostgreSQL 연결)이 모두 이 길을 지난다. 드라이버의 결과 집합을 바로 읽는
  Agent 도구는 `AgentJson.readObject`가 같은 일을 한다(쿼리 결과, CSV·JSON·XLSX 내보내기, 테이블 복사의 원본 읽기).
- 내보내기와 데이터 전송은 커서의 이름을 쓴다. 커서의 행을 내보내려면 `FETCH ALL IN …`을 실행한 결과를 내보낸다.

### hstore, money, bit string, OBJECT 열

- PostgreSQL의 `uuid`, `inet` 같은 형식은 열 자료형이 `OBJECT`(JDBC `OTHER`)이고 값 처리기가 글자로 값을 만든다(`PostgreStringValueHandler`, 바인딩은 `Types.OTHER` 문자열).
  SWT는 `OBJECT` 열을 글자로 편집했다(`ObjectValueManager` = `StringValueManager`). #154는 문자열·숫자·불리언·날짜만 칸에서 편집해 이 열들이 읽기 전용이었다.
  이제 `OBJECT`도 편집한다. 값 객체(`DBDValue`)로 오는 열(공간 값 등)은 그대로 읽기 전용이다.
- 실제 결과(PostgreSQL 17, 이 확인 DB): `uuid`는 `OBJECT`, `hstore`는 테이블 열에 묶이면 `STRING`, `money`·`bit`·`varbit`은 `NUMERIC`이었다. 그래서 hstore·money·bit string은
  #154에서도 글자로 편집되었고(SWT처럼 처리기가 문자열로 바인딩), 이번에 더한 것은 hstore 대화상자와 비트 문자열 입력 거르기다.
- **hstore:** 키·값 표로 고친다. PostgreSQL 입력 형식(`"키"=>"값", "키"=>NULL`, 큰따옴표·역슬래시는 역슬래시로)으로 만든다. 같은 키나 빈 키는 거절한다(빈 키는 hstore에
  쓸 수 있지만 대개 실수라서).
- **money:** 글자로 고친다(`$15.75`처럼 DB의 `lc_monetary` 형식 또는 숫자). 서버가 읽는다. SWT도 money 전용 관리자를 주석 처리해 두었다.
- **bit string:** 칸 편집기가 0과 1만 받는다(SWT `BitStringInlineEditor`). 길이(`bit(8)`)는 입력 때 막지 않고 저장할 때 DB가 검사한다
  (SWT는 형식의 정밀도·최대 길이로 입력 길이를 막았다).

### 16진수 편집

- SWT 16진수 편집기는 바이트 칸마다 커서가 움직이는 전용 컨트롤이었다. Swing에는 그런 컨트롤이 없어 16진수 글자를 고치는 글 상자로 했다: 한 줄 16바이트,
  왼쪽 오프셋, 오른쪽 글자(ASCII) 미리 보기. 공백·줄 바꿈은 무시하고, 16진수가 아닌 글자나 홀수 개 숫자는 이유를 쓰고 OK를 끈다. "정리"가 16바이트 줄로 다시 맞춘다.
- 결과 오른쪽 클릭 "16진수로 편집"(파일 불러오기·저장 옆). 이진 값(바이트, 이진 LOB)이나 편집할 수 있는 이진 LOB 칸(NULL이면 새 바이트를 입력)에서 켜진다.
  이진 열(이진 LOB·바이트 열)이 아니고 이진 값도 없는 칸에서는 보이지 않는다(2026-11-16, 작업 1014, [context-menus.md](context-menus.md) "결과 그리드"). 외부 편집기는 모든 칸에 해당한다(글자 값도 연다).
- 값 패널이 읽는 크기(1,000,000바이트)까지 연다. 더 큰 값은 파일 불러오기나 외부 편집기를 안내한다.
- OK는 바이트를 열의 값 처리기에 준다(파일 불러오기와 같은 길). 읽기 전용 칸은 보기만 한다. Enter는 줄 바꿈이라 OK는 Ctrl+Enter다.
- **찾기·바꾸기**(Find… 단추, Ctrl+F·Ctrl+H, 2026-12-15): 글 상자 위에 찾기 줄이 열린다. 찾는 값은 16진수 바이트(공백 무시) 또는 UTF-8 글자로 읽고,
  지금 바이트에서 찾는다(글 상자의 숫자 위치가 아니라 바이트 단위라 줄·공백에 걸린 값도 찾음). 다음·이전(F3, Shift+F3)은 끝에서 처음으로 이어 찾고 그렇다고 쓴다.
  찾은 바이트는 칠하고 상태에 오프셋(10진수·16진수)을 쓴다. 바꾸기는 찾은 바이트를 바꿀 값으로 갈아 끼워 길이가 달라져도 되고, 모두 바꾸기는 바꾼 수를 쓴다.
  바꾼 뒤에는 16바이트 줄로 다시 맞춘다. 바이트가 틀린 동안(홀수 숫자 등)은 찾지 않고 먼저 고치라고 쓴다. 읽기 전용 칸은 찾기만 한다. Esc는 찾기 줄을 닫는다.
  SWT는 찾기·바꾸기 대화상자(`FindReplaceDialog`)였다. Swing은 쿼리 창의 찾기처럼 같은 창 안의 줄로 했다.
- **오프셋으로 이동**(Go to Offset… 단추, Ctrl+G): 10진수나 `0x` 16진수로 받아 그 바이트로 커서를 옮기고 칠한다. 범위 밖이면 이유와 범위를 알린다.
- **삽입·덮어쓰기**: Insert 키로 바꾸고 크기 옆에 지금 모드를 쓴다(편집할 수 있을 때). 덮어쓰기에서 16진수 숫자 하나를 치면 커서 뒤의 다음 숫자를 바꾼다(공백·줄 바꿈은 건너뜀,
  끝이면 붙임). 그 밖의 입력(붙여넣기, 지우기)은 삽입과 같다. SWT 16진수 편집기도 Insert 키로 바꿨다.

### 외부 편집기

- 결과 오른쪽 클릭 "외부 편집기로 열기". 값을 플랫폼 임시 폴더(`DBPPlatform.getTempFolder`, 이름 `value-editor`)의 파일로 쓰고 `Desktop.open`으로 그 형식의 기본 프로그램을 연다.
  확장자는 파일 불러오기·저장과 같은 규칙(JSON, XML, 글자 txt, 이진 bin)에, 이진 값은 첫 바이트로 PNG·JPEG·GIF·PDF·ZIP·BMP를 알아본다.
- 편집할 수 있는 칸이면 1초마다 파일의 수정 시각·크기를 보고, 바뀐 뒤 한 번 더 같으면(쓰기가 끝남) 파일을 읽어 셀에 넣는다(글자는 [swing-grid-editing.md](swing-grid-editing.md) "글 파일의 문자 집합"의 규칙). 상태 줄에
  "저장된 파일 …을 셀에 넣었습니다"를 쓴다. SWT의 "Open in external editor"는 열기만 했다.
- 고치지 않고 저장한 파일은 셀에 넣지 않는다(앱이 쓴 내용과 SHA-256으로 비교, 2026-12-28, 작업 1061). 전에는 Oracle `CLOB` 칸이 바뀐 것으로 남아 저장하면 UPDATE가 나갔고,
  첫 글자가 U+FEFF인 값은 그 글자가 BOM으로 떼어졌다. 고친 내용을 한 번 넣은 뒤에는 저장할 때마다 넣는다(처음 내용으로 되돌린 저장도 넣어야 한다).
- 결과 뷰어가 표를 새로 만들거나(다시 실행, 정렬·필터·다음 페이지. 저장 뒤 행 다시 읽기는 같은 표라 계속됨), 행이 없어지거나, 결과 창을 닫으면
  지켜보기를 멈추고 파일을 지운다. 읽기 전용 칸은 열기만 하고 그렇다고 알린다.
- 글자 칸(문자열·`OBJECT`)도 연다(값 처리기의 편집 형식). 편집기가 끝에 줄 바꿈을 더하면 그것도 값에 들어간다.

### UUID 만들기

SWT `GenerateUUIDHandler`처럼 고른 셀마다 새 무작위 UUID를 넣는다. 단축키도 같다(Ctrl+Shift+Alt+U). SWT는 열 형식을 보지 않았지만, 숫자·날짜 칸에 UUID 글자를
넣는 실수를 막으려고 글자 열(`STRING`: SQL Server `uniqueidentifier`, MariaDB `UUID`, 문자 열), `OBJECT` 열(PostgreSQL `uuid`), UUID 값 처리기 열만 바꾸고
나머지는 건너뛴 수를 상태 줄에 쓴다. 한 번에 한 실행 취소 단계다.

## upstream 대비 변경점

- upstream(SWT) 코드는 바꾸지 않았다. 모델은 앱 변경 414의 두 곳, 결함 434의 네 곳, 결함 457의 요소 글자, 결함 472의 ClickHouse 배열 요소 글자, 결함 474의 ClickHouse 배열·튜플·`Map` 글자를
  바꿨다(아래). 결함 485는 ClickHouse `Map` 칸 글자를 거절한다(아래).
- SWT와 다른 동작: 16진수 편집기는 글 상자, 외부 편집기는 저장하면 셀에 넣음, UUID 만들기는 글자·UUID 열만, 참조 값은 지금 값 주변 읽기 대신 처음부터·검색,
  구조체 편집은 PostgreSQL·Oracle만(Oracle은 대화상자로만), bit string 길이를 입력 때 막지 않음, hstore 키·값 표.
- 2026-12-15(앱 변경 414): 16진수 찾기·바꾸기는 대화상자 대신 창 안의 줄, 커서는 결과를 읽을 때 처음 200행만 읽어 둔다
  (SWT `CursorViewDialog`는 열 때 결과 집합 뷰어로 읽었다).
- 2026-12-16(앱 변경 414 검토), 모델 두 곳: `JDBCStructValueHandler.bindParameter`의 NULL 바인딩이 형식 이름이 있으면 `setNull(i, Types.STRUCT, 형식 이름)`
  (upstream은 늘 두 인수라 Oracle 객체 형식 칸을 NULL로 저장하지 못함, `ORA-17068`).
- 2026-12-26(작업 763), 모델: `PostgreRefCursor`는 행을 열지 않는다(upstream은 `openResultSet`이 `FETCH ALL`로 열고 `release`가 `CLOSE`를 보냄). `refcursor` 칸의
  `getObject`는 이름을 준다(`PostgreResultSetImpl`).
- 설명 열 대화상자(2026-12-15): 모델은 바꾸지 않았다. SWT의 직접 입력 식 칸과 열 구분자 칸이 없고, 열 순서를 위로·아래로 정하며, 아무 열도 고르지 않은 저장은 받지 않는다.
- 2026-12-19(결함 434), 모델: `PostgreValueParser`가 numeric을 `BigDecimal`로 읽고 `generateObjectString`을 지움, `PostgreStructValueHandler`가 저장할
  복합 형식을 NATIVE 글자로 바인딩하고 따옴표 친 속성의 백슬래시를 두 번 씀, `JDBCComposite.getStringRepresentation`이 안의 NULL 값을 `null`로 씀
  (upstream은 `Arrays.toString`), `PostgreDateTimeValueHandler`가 서버 글자의 시각을 소수 초까지 읽고 NATIVE 글자에 다 쓰며(timestamptz는 오프셋도)
  time·timetz를 글자로 바인딩함(upstream은 표시 형식으로 읽고 `setTime`으로 바인딩).
- 2026-12-19(결함 457), 모델: 배열·구조체의 표시 글자(UI)에서 요소는 편집 글자(`JDBCComplexValueHandler.getElementFormat`·`getElementDisplayString`).
  고치기 전에는 PostgreSQL 배열 요소를 표시 글자로(`{100,000}`), PostgreSQL 복합 형식 속성을 SQL 글자로(`'2020-05-17'`), 일반 배열 요소를 SQL
  글자로, 일반 구조체 속성을 Java 글자로 썼다. 편집 글자(EDIT)와 SQL 글자(NATIVE)는 바꾸지 않았다.
- 2026-12-19(결함 472), ClickHouse 모델: ClickHouse 배열의 그리드 글자(UI)에서 요소도 같은 규칙(`getElementFormat`). 고치기 전에는 숫자 요소를
  표시 글자로 썼다(`[1,234,5]`). 편집 글자와 SQL 글자는 바꾸지 않았다.
- 2026-12-19(결함 474), ClickHouse 모델: 배열 문자열 요소의 작은따옴표·제어 문자 이스케이프(upstream은 `\`와 `"`만), SQL 글자의 날짜·시간
  요소를 한 번만 묶음, `DateTime64` SQL 글자의 소수 초, 배열 칸 글자를 따옴표·괄호를 알고 나눔(upstream은 모델
  `JDBCCollection.makeCollectionFromString`, 요소 값은 그대로 문자열), 튜플·`Map`의 ClickHouse 글자(upstream은 Java 글자). 모델(`DBUtils`)은
  바꾸지 않았다.
- 2026-12-19(결함 485), ClickHouse 모델: `Map` 열 칸에 친 글자는 오류로 알림(upstream은 형식 파서가 글자를 `Map`으로 바꾸다
  `ClassCastException`). 모델(`JDBCArrayValueHandler`)은 바꾸지 않았다.
- 2026-12-19(결함 495), ClickHouse 모델: 형식 파서의 튜플 분기에서 `java.util.Map`과 JSON 글자를 읽던 두 분기를 지우고, 튜플이 아닌 값은
  `DBException`, 튜플 글자는 처리기에서 오류로 알림(upstream은 열쇠와 값을 늘어놓아 `ArrayIndexOutOfBoundsException`·`JsonSyntaxException`).

## 확인 (2026-11-08)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`, `python tools/rename/gate.py` → `ALL GATES PASSED`.
- 실행: 빌드한 Swing 제품을 시험 폴더에 복사해 `CHROMITE_DATA`와 작업 공간을 그 폴더에 두고 열었다. 화면 조작은 실행 중인 앱 안의
  시험용 Java 에이전트(제품에 들어가지 않음)가 Swing API로 했다(OS 입력·앞 창 없음). 외부 편집기 확인에서는 에이전트가 `Desktop.open`을 가로채 파일 경로만 기록하고
  (실제 프로그램을 띄우지 않음) 파일을 직접 고쳐 "다른 프로그램의 저장"을 대신했다. DB 값은 앱 밖의 다른 세션(`docker exec`의 psql·sqlcmd·mariadb)으로 확인했다.
  시험 DB는 공용 Docker에 만든 `chr_value_editors`(PostgreSQL·SQL Server·MariaDB)이고 끝난 뒤 지웠다.
- **PostgreSQL**(자동 커밋, 한국어): `uuid`·`hstore`·`money`·`bit(8)`·`varbit`·`ve.pt` 복합 형식·`int[]`·`text[]`가 편집 가능. UUID 만들기(빈 셀 2개),
  배열 대화상자(항목 고치기, 추가 `new "q"`, 항목 NULL), 잘못된 항목(`abc`)은 "2행: …"으로 거절 → 고쳐 확인, 위로, hstore(같은 키 거절, `quote"key`=>`back\slash`),
  구조체(`x=10`, `label=p, "two"`), money `$15.75`, bit `1x` 거절·`11110000`, varbit `1101`, NULL 배열에 "값 전체가 NULL"을 끄고 항목 추가, 배열을 NULL로,
  참조 값 고르기(40개, "Music" 검색 → 4개 → 12 선택), 16진수(`2G` 거절, 정리, 20바이트, NULL bytea에 `CAFEBABE`), 외부 편집기(글자 셀 → 저장 → 셀,
  bytea → PNG 머리 바이트 저장 → 셀) → 저장 → psql에서 모두 기대 값(`tags {reddish,NULL,"x,y","new \"q\""}`, `pos (10,2,"p, ""two""")`, `data 89504e47…` 등).
  저장 뒤 다시 읽은 배열을 다시 대화상자로 열어 항목이 그대로임, `dictionary.max.rows=15`로 더 읽기 15 → 30 → 40(끝에서 꺼짐),
  결과를 다시 읽으면 외부 편집 파일이 지워짐, 읽기 전용 결과(조인)에서 16진수는 보기만·외부 편집기는 열기만 알림.
- **MariaDB**(자동 커밋, 한국어): `SET` 확인란(글자 편집기 단추, 값 편집…), `UUID` 형식 열에 UUID 만들기, 참조 값 고르기("Tools" 검색 8개), varbinary 16진수,
  외부 편집기(한글 글자) → 저장 → mariadb에서 확인.
- **SQL Server**(자동 커밋, 한국어): `uniqueidentifier`에 UUID 만들기, 참조 값 고르기("Movies"), money `99.25`, varbinary 16진수 `DEADBEEF`, 외부 편집기 → 저장 → sqlcmd에서 확인.
- **수동 커밋 연결**(`bootstrap.autocommit = false`, 영어 `-nl en`):
  - PostgreSQL: 배열·hstore 대화상자 → Save → 다른 세션에서 이전 값 → 참조 값 고르기로 하나 더 → 저장하고 커밋 → "열린 트랜잭션에 먼저 한 변경 2개…"(기본 단추 Cancel)
    → 확인 → 다른 세션에서 세 값 모두.
  - MariaDB(다크 테마): SET 대화상자·16진수 → Save → 다른 세션에서 이전 값 → 쿼리 > 커밋 → 새 값.
- **언어·테마:** 한국어(OS 언어)와 영어, 라이트·다크에서 오른쪽 클릭 메뉴, 배열·구조체·hstore·SET·참조 값·16진수 대화상자, 셀 편집기의 돋보기 단추를 화면으로 확인했다.
- 확인하지 못한 것: macOS, Oracle·Altibase 등 다른 DB의 배열(VARRAY)·객체 형식, 실제 외부 프로그램(메모장 등)으로 연 뒤 저장(에이전트가 파일을 고쳐 대신함),
  1,000,000바이트보다 큰 값의 16진수 거절(코드 경로만).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드 편집·저장, 값 패널(배열·구조체 표시), "값으로 필터", 저장 뒤 다시 읽기,
  `OBJECT` 열을 가진 결과(이제 편집 가능, 다른 DB의 `OBJECT` 열은 저장 때 드라이버가 거절할 수 있음).

## 확인 (2026-12-15, 설명 열)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`, `python tools/rename/gate.py` → `ALL GATES PASSED`.
- 실행: 빌드한 앱을 시험 작업 공간·`CHROMITE_DATA`로 열고 앱 안의 시험용 Java 에이전트(제품에 들어가지 않음)가 Swing API로 조작했다. 영어(`-nl en`)와 한국어(`-nl ko`).
  시험 DB는 PostgreSQL 17의 `chr_407` 스키마와 SQL Server 2022의 `chr_407` 데이터베이스이고 끝난 뒤 지웠다.
- PostgreSQL: 개체 탐색기 메뉴에 Description Columns…(View Diagram 다음), 참조 값 고르기 자동 설명 `Rock` → 단추로 `code`·`name` 고름 → `RCK Rock`, 앱을 다시 시작한 뒤 설정이 그대로이고
  탐색기 메뉴로 연 대화상자에서 `name`을 위로 → `Rock RCK`, 연결 끊고 다시 연결해도 같음. 저장한 `name`을 DB에서 `gname`으로 바꾸면 고르기는 값을 읽지 못하고(확인 꺼짐),
  대화상자에는 `name`이 "Not found" 행으로 고른 채 보임 → 끄고 `gname`을 고르면 `RCK Rock`. "Use Automatic" → `Rock`으로 돌아오고 설정 파일에서 그 테이블 항목이 빠짐.
  여러 열 키(`(country, code)`)를 가리키는 외래 키: `country`·`name` → `KR Busan`. 키 없는 테이블: "Automatic: none (the table has no key)", 아무 열도 고르지 않은 OK는 거절.
  설정 파일에는 `"description":"country,\"name\""`처럼 이름만 있다.
- SQL Server(한국어): 탐색기 메뉴 "설명 열" → `label` → 고르기 `Rock music`, 고르기의 "설명 열" 단추로 `code` 더함 → `Rock music RCK`.
- 참조 값 고르기의 자리(영어·한국어, PostgreSQL): "설명 열" 단추는 아래 줄 "더 읽기" 다음, 위 줄은 출처 글 전체. 기본 크기에서 긴 외래 키 이름(61자)은 위 줄 끝이 말줄임으로 잘리고,
  상태 글("3 values"·"값 3개")은 목록 아래 제 줄에 있다. 읽지 못한 이유(DB 오류)는 목록 자리나 상태 줄에 보이며(아래 "확인 (2026-12-15, 결함 413)"), 확인·취소는 제자리에 있다.
- 확인하지 못한 것: SQL 자동 완성의 값 제안(같은 모델 함수를 읽음, 화면으로 보지 않음), Object Details 목록 탭의 행 메뉴(트리 메뉴의 사본, 코드 경로만), MariaDB·Oracle 등 다른 DB, macOS.
- 회귀 테스트는 실행하지 않았다(요청 없음).

## 확인 (2026-12-15, 결함 413)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`.
- 실행: 위와 같은 방법(시험 작업 공간·`CHROMITE_DATA`, 앱 안의 시험용 에이전트), 영어와 한국어, 150%. 시험 DB는 PostgreSQL의 `chr_413` 스키마이고 끝난 뒤 지웠다.
- 고치기 전: 부모 테이블의 설명 열을 `label`로 정하고 DB에서 `label_renamed`로 바꾸면 고르기는 빈 목록만 보였다. 오류 글은 아래 줄(`FlowLayout`)의 둘째 줄
  (높이 밖)에 있었다. 기본 크기에서 두 단추와 확인·취소 사이에 남는 폭은 영어 45px, 한국어 148px였다.
- 고친 뒤: 같은 순서에서 목록 자리에 "Could not read the referenced values: SQL Error [42703]: ERROR: column "label" does not exist / Position: 12"
  (한국어 "참조 값을 읽지 못했습니다: SQL 오류 [42703]: …")가 줄을 바꿔 보이고 확인은 꺼져 있다. 짧은 오류, 한 줄로 아주 긴 오류(642자), 여러 줄 오류,
  목록 자리보다 긴 오류(42줄, 세로 스크롤 막대)를 기본 크기·넓힌 크기(1000×520)에서 보았다. 대화상자 폭은 글 길이와 관계없이 그대로다.
  같은 창의 "설명 열" 단추로 없는 열을 끄고 바뀐 열을 고르면 목록이 다시 읽히고(값 200개, 더 읽기 켜짐) 표 머리글이 돌아온다.
- 상태 줄(기본 크기, 영어·한국어): "200 values (more available)"·"값 200개(더 있음)", "Loading…"·"읽는 중", 찾기 결과 없음의 "0 values"·"값 0개",
  더 읽은 뒤 "250 values"·"값 250개"가 목록 아래 제 줄에 다 보인다. 단추 줄에 있던 때는 영어 남은 폭이 45px라 값 수와 "Loading…"가 잘렸다.
- 더 읽기 실패: 목록 200개에서 넷째 행을 고른 채 DB에서 설명 열 이름을 바꾸고 "더 읽기" → 목록 200개와 선택이 그대로이고, 상태 줄에 오류 색으로
  "Could not read the referenced values: SQL Error [42703]: …"(대화상자보다 길어 "…"로 줄고 도구 설명이 전체 글), "더 읽기"가 다시 켜짐. 이름을 되돌리고
  다시 "더 읽기" → 250개, 상태 줄은 보통 색. 아주 긴 오류(한 줄로 3천 px 넘음)도 상태 한 줄로만 보인다.
- 첫 읽기·찾기 실패: 이름을 바꾼 채 찾기 → 이유가 목록 자리에 보이고(위와 같음) 상태 줄은 비어 있다.
- 최소 크기: 배치한 크기에서 셈한 값이 영어 473×263, 한국어 370×263(150%의 논리 px)이다. 그 크기에서 두 단추 묶음은 겹치지 않고(영어에서 설명 열 단추와
  확인 사이 20px) 목록 두 줄과 상태 한 줄이 보이며, 더 줄이려 해도 그 크기에 머문다.
- 같은 원인: 결과 표 위 상태 줄과 레코드 보기의 틀린 값 이유(숫자 열에 긴 글)가 고치기 전에는 보이지 않았고, 고친 뒤 남은 폭에서 "…"로 줄고 도구 설명이 전체 글이다.
  짧은 이유("abc")는 다 보인다. 고유 키 없는 테이블의 "read-only: no unique key" 뒤 Define Virtual Key… 단추는 그 글 바로 뒤에 그대로 있다.
- 회귀 테스트는 실행하지 않았다(요청 없음).

## 확인 (2026-12-16, 결함 421)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`.
- 실행: 위와 같은 방법, 영어와 한국어, 150%. PostgreSQL 스키마 `chr_421`과 SQL Server 데이터베이스 `chr_421`(참조되는 테이블 450행, 한 묶음 200)이고 끝난 뒤 지웠다.
- 고치기 전: 151번째 값을 고르고 "더 읽기" → 400개, 고른 행 없음, 확인 꺼짐(스크롤 위치는 그대로). 찾기 "42"의 새 목록에 고른 값 151이 있어도 고른 행 없음.
  설명 열 저장 뒤에는 고른 121 대신 셀 값 4가 골라짐. 고른 값이 없는 찾기 결과는 이전 스크롤 위치(목록 중간)에 남았다.
- 고친 뒤(두 DB, 두 언어 같음): "더 읽기" 두 번(400개, 450개) 뒤에도 151이 골라진 채 확인 켜짐, 스크롤 위치 그대로. 찾기 "42" → 151이 골라지고 그 행이 보임.
  찾기 "300"(151도 셀 값 4도 없음) → 고른 행 없음, 확인 꺼짐, 목록 맨 위. 찾기를 지우면 셀 값 4. 설명 열 저장 → 고른 121 그대로.
  "더 읽기" 뒤 확인 → 셀이 151이 되고 다시 연 고르기에서 151이 골라져 있다(바꾼 셀은 취소함). "더 읽기" 실패(#606)는 목록·선택을 그대로 두고, 다시 읽으면 선택이 남는다.
- 회귀 테스트는 실행하지 않았다(요청 없음).

## 확인 (2026-12-15, 앱 변경 414: 커서 보기, Oracle 객체 형식, 16진수 찾기·이동, 이미지 확대)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(단위 테스트 263개 통과), `python tools/rename/gate.py` → `ALL GATES PASSED`.
- 실행: 빌드한 앱을 시험 작업 공간·설정·`CHROMITE_DATA`로 열고 앱 안의 시험용 Java 에이전트(제품에 들어가지 않음)가 Swing API로 조작했다. 영어(`-nl en`)와 한국어(`-nl ko`).
  시험 DB는 PostgreSQL 17과 Oracle 26ai Free(AL32UTF8)의 `chr_414` 스키마이고 끝난 뒤 지웠다.
- 커서: PostgreSQL 수동 커밋에서 `refcursor` 함수 3개(2·4·6행)와 250행 → 값 패널 "4 rows", 값 보기 표, "First 200 rows (the rest was not read)".
  자동 커밋 연결은 모델의 거절 글 "Ref cursors are not available in auto-commit mode"를 보인다. Oracle `CURSOR(SELECT …)`(4행), `SYS_REFCURSOR` 함수(3행, 300행 → 200행).
- PostgreSQL 수동 커밋의 트랜잭션(관찰): 결과를 낸 문장 뒤 트랜잭션 로그에 `MOVE ABSOLUTE 0`, `FETCH`, `CLOSE`가 커서마다 붙는다. `pg_cursors`에는 확인하는 문장 자신의
  이름 없는 포털 하나뿐이라 커서는 남지 않는다. 트랜잭션은 열린 채 남는다(`xact_start < query_start`, 앱은 커밋·롤백하지 않음). 테이블을 읽는 커서는 상태 줄에
  "Open transaction (4 statements)"로 보이고, 테이블을 읽지 않는 커서(`generate_series`)는 잠금이 없어 다른 잠금 없는 조회처럼 상태 줄에 보이지 않는다. 사용자가 실행한 ROLLBACK 뒤 문장 0개.
- Oracle 객체 형식(수동 커밋): 칸의 글자 편집은 "Object type values are changed in the value editor (Shift+Enter), not as text"로 거절, F2가 구조체 대화상자를 엶,
  CITY `Seoul` → `Incheon` → 그리드에 바뀐 값과 "1 pending change" → Save → `UPDATE CHR_414.PEOPLE x SET x.ADDR=… WHERE x.ID=1`(열린 트랜잭션, "changes") → 다른 연결은 아직 `Seoul` →
  사용자 COMMIT → 다른 연결에서 `Incheon`. 원래 값으로 되돌렸다. NULL 객체의 대화상자에서 그대로 OK → 모든 속성 NULL 거절 글. 키 없는 결과의 값 보기는 읽기 전용 속성 표와
  결과의 이유 "read-only: no unique key"(PostgreSQL 복합 형식도 같음). 저장하지 못하는 구조체 형식의 이유 글은 그런 열을 가진 시험 DB가 없어 화면으로 보지 않았다.
- 16진수(PostgreSQL bytea 296바이트): 글자 `chr414` 찾기 → 오프셋 6, 다음 33, 다음은 처음부터 이어 6. `zzz` → "Not found". 16진수 `FE FF` 이전 찾기 → 294(끝에서 이어 찾음),
  `GG` → 16진수 아님. 바꾸기 `CHROMITE-414`(296 → 302바이트), 모두 바꾸기(→ 308), `CHR`로 모두 바꾸기(2개, 296 → 290) → OK → 칸에 "1 pending change" → 취소.
  오프셋 `0x40` → 64번째 바이트, `99999` → 범위 글. 덮어쓰기에서 `A` → 첫 숫자만 바뀜(크기 그대로), 삽입에서 `B` → 숫자가 늘어 홀수 숫자 오류(OK 꺼짐).
- 이미지: PNG 320×200은 패널에 맞춰 51%, 확대 61%·73%, 실제 크기 100%, 축소 83%, 맞추기 51%, Ctrl+휠 위·아래. JPEG 3200×2400(231 KB)은 4%로 맞춰지고 실제 크기는 가운데가 보이게
  스크롤(크기 3216×2416), 축소·확대·Ctrl+=. 이미지가 아닌 칸으로 가면 확대 단추가 숨고 줄 바꿈 확인란이 돌아옴.
- 확인하지 못한 것: 실제 키보드·마우스 입력(OS 입력 없이 Swing 동작과 사건으로 확인), 다른 DB의 커서·구조체, 다크가 아닌 테마, macOS. 화면 판독은 영어·한국어 캡처로.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드 편집(구조체 열), 값 패널(이미지·커서), 결과 수신(커서·구조체 칸 값), 16진수 편집.

## 확인 (2026-12-16, 앱 변경 414 검토: 커서 읽기의 비용과 트랜잭션, Oracle 객체 NULL 저장, 값 패널 제목)

- 빌드: 위와 같음 → `BUILD SUCCESS`(단위 테스트 263개 통과), 이름 게이트 통과. 같은 방법으로 실행(영어·한국어), 시험 DB는 PostgreSQL 17과 Oracle 26ai Free의
  `chr_414` 스키마(끝난 뒤 지움). DB 왕복은 터널로 60 ms(`select 1` 20번 평균). 비교는 같은 쿼리를 이 변경 전 기본 브랜치로 빌드한 앱에서 실행한 값이다.
  시간은 실행부터 창이 다시 쉴 때까지(재는 쪽이 0.7초 기다린 뒤부터 살피므로 0.7초가 가장 짧은 값), 힙은 실행 중 10 ms마다 잰 최고값이다.
- 큰 커서(PostgreSQL `refcursor`, `generate_series` 200만 행, 수동 커밋): 전 0.7초·56–59 MB, `FETCH ALL`로 읽을 때 4.3–4.7초·326 MB,
  `FETCH FORWARD 201`로 읽는 지금 0.95–0.96초·61–72 MB(세 번, 더한 0.25초는 왕복 약 4번). 값 패널 "First 200 rows (the rest was not read)".
  250행 → "First 200 rows (the rest was not read)", 200행 → "200 rows", 4행 → "4 rows"(모두 보임). 모델의 `openResultSet(session)`으로 같은 커서를
  끝까지 읽으면 200만 행 모두(4.0초), 250행도 모두. Oracle `SYS_REFCURSOR`(200만 행): 전 0.8초·88 MB, 뒤 0.7초·84 MB.
- 취소: PostgreSQL에서 저장하지 않은 `UPDATE`를 둔 채 커서 칸 200개 쿼리를 실행하고 3.0초에 중지 → 3.7초에 창이 돌아옴("Query was canceled"), 읽은 10행만 보임.
  같은 창에서 `UPDATE`한 값이 보이고 다른 연결은 옛 값, 세션은 `idle in transaction`(중단 아님), 상태 줄은 열린 트랜잭션(changes). Oracle도 같음(0.3초에 중지 → 1.0초).
- 커서 칸 200개(왕복 60–61 ms): PostgreSQL 함수가 행마다 연 `refcursor` 58.8–59.5초(칸마다 약 0.3초 = 왕복 약 5번, 전 12.8–16.3초),
  Oracle `CURSOR(SELECT …)` 11.2–11.8초(칸마다 왕복 약 1번, 전 0.8–2.0초).
- 실패한 읽기(수동 커밋, 저장하지 않은 `UPDATE`를 둔 채 `select 1/(n-3) …`의 커서): 칸에 "SQL Error [22012]: ERROR: division by zero", 같은 창에서 바뀐 값이 보이고
  다른 연결은 옛 값, 세션은 `idle in transaction`, 상태 줄은 열린 트랜잭션(changes). 사용자의 ROLLBACK 뒤 원래 값. 저장점 없이 같은 문장을 보내면
  다음 문장이 "current transaction is aborted"로 실패한다(드라이버로 직접 확인). Oracle은 `ORA-01476`을 칸에 보이고 트랜잭션은 그대로(저장점 없음).
  Oracle에서 커서를 읽은 조회 뒤 상태 줄은 "-"(열린 트랜잭션 없음).
- Oracle 객체 NULL 저장(수동 커밋): Set NULL → "1 pending change" → Save → "1 updated", 다른 연결은 아직 옛 값 → 사용자 COMMIT → 다른 연결에서 NULL.
  "값 전체가 NULL" → OK → Save도 같음. 새 행에 ID·이름을 넣고 객체 칸을 Set NULL → "1 inserted" → COMMIT 뒤 `addr IS NULL`. 객체 칸을 그대로 둔 새 행은
  저장이 `ORA-17059`로 실패하고 변경은 그리드에 남음(아래 "남긴 것"). 되돌려 놓았다.
- 값 패널 제목: 이미지 칸을 고른 좁은 패널(논리 폭 246 px)에서 제목이 "i…"로 줄고 도구 설명이 전체 글 "image_with_a_long_column_name  bytea"(영어·한국어).
  더 좁으면(약 240 px 아래) 확대 단추와 보기 형식 상자가 머리 줄을 다 차지해 제목 칸이 없다.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 커서 칸이 있는 결과 읽기(PostgreSQL·Oracle), 구조체 NULL 저장(일반 구조체 처리기를 쓰는 DB),
  PostgreSQL 커서 열기(커서의 `openResultSet`을 부르는 곳은 지금 `ResultSetCursorView`뿐), 값 패널 머리 줄.

## 확인 (2026-12-16, 결함 423: NULL 객체 값)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(단위 테스트 263개 통과). 같은 방법으로 실행(영어·한국어),
  시험 DB는 Oracle 26ai Free(AL32UTF8)와 PostgreSQL 17의 `chr_423` 스키마(끝난 뒤 지움). 수동 커밋 창과 자동 커밋 두 번째 연결로 커밋 전후를 봤다.
- 원인(같은 앱, 실제 드라이버): 고치기 전의 자리표시 값(빈 `JDBCStructImpl` 위의 `JDBCCompositeStatic`)은 `isNull` 거짓, 표시 `[null, null]`,
  처리기로 바인딩한 `INSERT`는 `ORA-17059`. 지금 처리기가 만든 NULL 값은 `isNull` 참, 표시 `[NULL]`, 같은 `INSERT`는 1행이고 `addr IS NULL`.
- 표시: `TYPE('Seoul','04524')` → `[Seoul, 04524]`, NULL → 회색 NULL, `TYPE(NULL, NULL)` → `[null, null]`(다른 연결의 `IS NULL`: 거짓·참·거짓).
  값 패널은 NULL 칸에 "NULL", `TYPE(NULL, NULL)`에 두 속성. 머리글 있는 복사·CSV 내보내기·SQL 생성 INSERT는 NULL 칸을 각각 `NULL`·빈 칸·`NULL`로 쓴다.
- 객체 칸을 그대로 둔 새 행 → "1 pending change" → Save → "1 inserted"(`INSERT … (ID,NAME)`), 열린 트랜잭션(changes), 다른 연결에는 아직 없음 →
  사용자 COMMIT → 다른 연결에서 `addr IS NULL`.
- 행 복제: NULL 객체 행 → NULL(새 행 `INSERT`에 객체 열 없음), 실제 객체 행 → 같은 값, `TYPE(NULL, NULL)` 행 → `TYPE(NULL, NULL)`(`IS NULL` 거짓).
  같은 저장에서 `TYPE(NULL, NULL)` 행의 이름만 고침 → `UPDATE … SET NAME` → COMMIT 뒤에도 `[null, null]`, `IS NOT NULL`.
- 대화상자: NULL 칸은 "값 전체가 NULL"이 켜진 채 열림(속성 CITY·ZIP NULL, 영어·한국어) → 끄고 `Daegu`·`41940` → Save → 다른 연결은 아직 NULL → COMMIT →
  `ADDR_T('Daegu','41940')`. 다시 "값 전체가 NULL" → OK → 같은 칸을 저장 전에 다시 열면 켜진 채로 열림 → Save(`SET x.ADDR=NULL`) → COMMIT → NULL.
  `TYPE(NULL, NULL)` 칸은 꺼진 채 열리고 그대로 OK → 모든 속성 NULL 거절 글(전과 같음).
- 실패한 저장: 이름을 고쳐 저장한 열린 트랜잭션 위에서 키가 겹치는 새 행 저장 → `ORA-00001`, "이 저장의 문장만 되돌림", 상태 줄은 열린 트랜잭션(changes) 그대로,
  다른 연결은 옛 값. 사용자 ROLLBACK 뒤 원래 값.
- PostgreSQL 복합 형식(되풀이): `(10,a)`·NULL·`(,)` 표시, 대화상자로 `x` 10 → 20, NULL 칸은 "값 전체가 NULL"이 켜진 채 열림 → 끄고 `(7,seven)`,
  `(,)` 칸 Set NULL, 객체 칸을 그대로 둔 새 행 → "1 inserted, 3 updated" → 다른 연결은 옛 값 → COMMIT → `(20,a)`·`(7,seven)`·NULL·NULL.
- 확인하지 못한 것: ClickHouse·DuckDB·일반 JDBC 구조체(같은 처리기를 쓰나 시험 DB 없음), 데이터 전송 마법사의 내보내기(Export Data…, 코드 경로만: 처리기 표시·`isNullValue`), macOS.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 일반 JDBC 구조체 처리기를 쓰는 열(Oracle 객체 형식, ClickHouse Tuple, DuckDB STRUCT, 등록된
  처리기가 없는 구조체)의 NULL 표시·바인딩·내보내기, 구조체 대화상자(PostgreSQL 포함)의 처음 NULL 상태.

## 확인 (2026-12-17, 결함 432: Oracle 컬렉션 저장)

- 환경: Oracle 23 시험 DB(수동 커밋 창), 스키마의 VARRAY·중첩 테이블(문자열·숫자·날짜), 객체의 VARRAY·중첩 테이블, 컬렉션 속성을 가진 객체.
  저장 뒤 창에서 COMMIT하고 다른 연결로 읽어 `SELECT 형식(...) FROM dual`과 비교했다.
- 고치기 전: 대화상자 편집·빈 컬렉션·행 복제 저장은 `ORA-17023`(`createArrayOf`), Set NULL은 `ORA-17068`, 새 행 추가는 "Error creating JDBC array",
  컬렉션 속성을 가진 객체 편집은 `ORA-17059`, 빈 컬렉션 속성은 NULL로 저장, 붙여넣은 글자는 요소 하나짜리 문자열 컬렉션. 저장 미리보기 스크립트도 같은 오류.
- 고친 뒤(모두 다른 연결에서 같음): 여섯 컬렉션 대화상자 편집, 아홉 열 Set NULL, NULL→빈 컬렉션·항목→빈 컬렉션(객체 VARRAY 포함), 새 행(컬렉션은 NULL로
  시작, 고친 칸만 `INSERT`에), 모든 열이 든 행 복제, 객체 라벨 편집(안의 VARRAY·객체 VARRAY·중첩 테이블 유지, 빈 컬렉션 속성은 빈 채로).
  미리보기 스크립트는 `SCHEMA.TYPE(...)` 생성자로 보인다. 붙여넣기·칸 글자는 "Collection values are changed in the value editor…"로 거절되고 F2는 대화상자를 연다.
- 실패: VARRAY 최대 개수 초과(`ORA-17071`)와 요소 길이 초과(`ORA-17072`)는 저장 실패로 Messages에 나오고 "Save failed: 1 pending changes kept",
  트랜잭션은 열린 것 없음(이 저장의 문만 롤백), 다른 연결의 값은 그대로. 숫자 요소의 잘못된 글자는 대화상자가 OK에서 거절한다.
- PostgreSQL: NULL 배열을 빈 배열로 바꾼 편집이 `SET ia='{}'`로 저장되고 `ia IS NULL`이 거짓이다. 배열 편집·Set NULL은 전과 같다.
  고치기 전의 PostgreSQL 동작은 실행해 보지 않았다(코드상 NULL과 빈 배열이 같다고 보여 바뀐 것 없음이 되었음).
- 확인하지 못한 것: 한국어 화면의 새 문구(메시지 파일만), 요소가 객체인 중첩 테이블의 객체 안 중첩, ClickHouse Map 값(`AbstractDatabaseList`를 이음, 시험 DB 없음), macOS.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: Oracle 객체 형식 열(이제 Oracle 처리기), 모든 DB의 컬렉션 값 같음(NULL과 빈 컬렉션).

## 확인 (2026-12-19, 결함 441)

- 환경: Oracle 23 시험 DB(AL32UTF8, 수동 커밋 창)의 DATE·TIMESTAMP·VARCHAR2·NUMBER VARRAY, DATE 중첩 테이블, 객체 VARRAY. PostgreSQL 17의 `date[]`·`timestamp[]`·
  `timestamptz[]`·`time[]`·`text[]`·`int[]`·복합 형식 배열, 속성 없는 복합 형식 열.
- 고치기 전: Oracle 컬렉션 칸의 글자가 `{'TIMESTAMP '2020-01-02 00:00:00.000000'',''}`(날짜를 두 번 묶음, NULL 요소는 `''`), `{'a','O'Brien','',''}`, `{1,2.5,}`.
  객체 VARRAY 칸의 Edit Value와 F2 모두 "…edit the cell as text (F2)"(F2가 같은 대화상자를 엶). 속성 없는 PostgreSQL 구조체에 "Nested arrays and structures…".
- 고친 뒤: 그리드·복사 글자는 위 "컬렉션의 글자"대로. 객체 VARRAY는 "Nested arrays and structures can't be edited", PostgreSQL 복합 형식 배열은 전과 같은 F2 안내
  (F2로 고쳐 저장됨을 다른 연결에서 확인), 속성 없는 구조체는 "This cell has no value editor; edit it as text (F2)".
- SQL 생성·Copy As SQL의 Oracle 컬렉션은 #631 뒤로 형식 생성자(`SYSTEM.T(TIMESTAMP '…', NULL)`)라 이 글자를 쓰지 않으며 바뀌지 않았다.
  PostgreSQL 날짜·시간 배열의 SQL 값(`'{''2020-01-02'',NULL}'`)과 저장 바인딩은 요소의 따옴표를 그대로 넣지만 PostgreSQL이 날짜·시간 입력에서 따옴표를
  건너뛰어 같은 값으로 읽는다(대화상자 편집 저장과 SQL 실행으로 확인). 그래서 PostgreSQL 처리기는 고치지 않았다.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 일반 배열 처리기를 쓰는 모든 DB(Oracle 외 H2·HSQLDB 등)의 배열 칸 글자와 그 원래 형식 글자,
  배열·구조체 대화상자의 오류 안내.

## 확인 (2026-12-19, 결함 434: PostgreSQL 복합 형식의 값)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(단위 테스트 263개 통과).
  시험 DB는 PostgreSQL 17의 `chr_434` 스키마와 Oracle 26ai Free의 `CHR_434*` 형식·테이블(끝난 뒤 지움). 수동 커밋 창과 자동 커밋 두 번째 연결.
- 시험 형식: smallint·int·bigint·numeric·numeric(10,2)·real·double·boolean·date·timestamp·time·text(쉼표·따옴표·괄호·백슬래시)·varchar·안의 복합·
  int[]·numeric[]·text[] 속성 17개, 세 단계로 든 복합 형식, numeric 배열 열. 값 있는 행, NULL 행, 모든 속성이 NULL인 행, 극값 행(긴 numeric, NaN, Infinity, 빈 글자).
- 고치기 전: numeric 속성 `127` → `127.0`, `1.50` → `1.5`, `0.000123…` → `1.2345678901234567E-4`, `12345678901234567890.123456789` → `12345678901234567000`
  (그리드·값 대화상자·값 패널·레코드·글 보기·SQL 생성·Copy As SQL 모두). numeric 배열 열도 `{127.0,1.5,-0.5}`. SQL 생성 INSERT를 다시 실행하면
  `malformed record literal`(따옴표 친 속성의 백슬래시), 대화상자로 고친 행의 저장은 `malformed array literal`(이 저장의 문만 롤백, 값은 그대로).
- 고친 뒤: 모든 보기와 리터럴이 서버 글자와 같은 수(`127`, `1.50`, `0.000123456789012345678901234567890`, `{127,1.50,-0.5}`). Copy As SQL INSERT와
  SQL 생성 INSERT를 지운 행에 다시 실행하고 원본 사본과 `::text`로 비교 → numeric·글자·배열·안의 복합은 모두 같음 → ROLLBACK.
  대화상자로 네 행을 고쳐 저장 → "4 updated", 열린 트랜잭션, 다른 연결은 옛 값 → COMMIT → 사본에 같은 고침을 한 값과 비교해 고친 속성만 바뀜.
  익명 레코드(`ROW(…)`)는 전처럼 `127`·`1.50`, 백슬래시 글자는 `"a\\b"`로 쓴다.
- 시각(같은 날, `chr_434`를 다시 만듦): 복합 형식 `(n int, t time(6), tz timetz, ts timestamp(6), tstz timestamptz, d date)`와 같은 형식의 열,
  `time(6)[]`·`timestamp(6)[]` 열. 소수 초가 있는 행, 초까지인 행, `24:00:00`·infinity 행, NULL 행, 속성이 모두 NULL인 행.
  - 고치기 전: 복합 형식의 `23:59:59.5` → `23:59:59`, `….123456` → `….123`(timetz·timestamptz 속성은 글자로 남아 그대로), 열의 리터럴도 time `'23:59:59'`,
    timestamp `'….123'`, timestamptz `'….000'`(`.000001`을 잃음), 배열 요소도 같음. Copy As SQL·SQL 생성 INSERT를 다시 실행하면 열 두 개와 배열 두 개,
    속성 두 개가 달라짐. 대화상자로 `n`만 고쳐 저장해도 `t`·`ts` 속성이 잘려 저장되고, 칸에 친 `23:59:59.25`는 `23:59:59`, `….654321`은 `….654`로 저장.
  - 고친 뒤: 리터럴이 서버 글자와 같음(`'23:59:59.5'`, `'00:00:00.000001'`, `'2020-05-17 10:11:12.123456'`, timestamptz `'… 19:11:12.000001 +0900'`,
    배열 `'{''23:59:59.5'',''00:00:00.000001'',NULL}'`, `24:00:00`·infinity는 전과 같음). Copy As SQL·SQL 생성 INSERT를 다시 실행해 사본과 `::text`로
    비교 → 다른 값 0개 → ROLLBACK. 대화상자로 `n`만 고침, 다른 행은 `t`에 `01:02:03.000004`·`ts`에 `2021-02-03 04:05:06.789012`를 침, 배열 대화상자로
    요소 하나만 고침, 칸에 `23:59:59.25`·`2020-05-17 10:11:12.654321`·`12:34:56.5+00`을 침 → Save → "4 updated", 다른 연결은 옛 값 →
    창에서 사본과 속성마다 `::text`로 비교 → 고친 속성·열·요소만 정확히 그 값으로 바뀌고 나머지 소수 초는 그대로 → ROLLBACK.
    대화상자·값 패널·열의 그리드 글자는 표시 형식(`HH:mm:ss`, 밀리초)이다.
- 안의 NULL: Oracle 세 단계 객체(안의 객체와 VARRAY)에서 고치기 전 `[null, [null, [null, null], [NULL]]]`·`[1, [2, [null, null], [NULL]]]` →
  고친 뒤 `[null, null]`·`[1, [2, null, null]]`. 속성이 모두 NULL인 안의 객체는 `[1, [null, [null, null], {}]]` 그대로. 다시 연결해도 같다.
- 확인하지 못한 것: DuckDB·ClickHouse 구조체의 글자(같은 `JDBCComposite` 글자, 시험 DB 없음), 데이터 전송 마법사의 SQL 내보내기(같은 NATIVE 글자, 코드 경로만),
  Oracle 객체 대화상자에서 고치지 않은 속성(같은 `parseItem`, 이번에는 실행하지 않음), JVM과 다른 시간대의 세션, macOS.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: PostgreSQL 복합 형식·numeric 배열의 표시·편집·저장·SQL 생성·Copy As SQL·내보내기,
  PostgreSQL time·timetz·timestamp·timestamptz 열과 배열의 SQL 글자·바인딩·칸에 친 글자, 배열·구조체 대화상자(모든 DB)의 고치지 않은 항목,
  일반 JDBC 구조체 글자(Oracle 객체 형식, DuckDB STRUCT, ClickHouse Tuple)의 안의 NULL.

## 확인 (2026-12-19, 결함 457: 배열·구조체 안 요소의 그리드 글자)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(단위 테스트 263개 통과).
  시험 DB는 PostgreSQL 17의 `chr_457` 스키마와 Oracle 26ai Free의 `CHR_457*` 형식·테이블(끝난 뒤 지움). 고치기 전과 뒤의 앱에서 같은 순서로 봤다.
- PostgreSQL: `numeric[]`·`int[]`·`date[]`·`timestamp(6)[]` 열, numeric·numeric(10,2)·bigint·real·boolean·date·timestamp(6)·time(6)·timestamptz·text·안의 복합·
  numeric[]·date[] 속성을 가진 복합 형식 열, 복합 형식 배열 열, 같은 값의 단일 열.
  - 고치기 전 그리드: `{100,000,1.5,-0.5,1,234,567.891}`, `{100,000,2}`, 복합 형식 `(100000,1.50,…,'2020-05-17','2020-05-17 10:11:12.123456','23:59:59.5',…,a,b "q",(1,'2020-05-17'),…)`,
    복합 형식 배열 `{"(1,'2020-05-17')",NULL}`. 레코드 보기와 일반 복사도 같은 글자.
  - 고친 뒤 그리드·레코드 보기·일반 복사: `{100000,1.50,-0.5,1234567.891}`, `{100000,2}`, `(100000,1.50,9000000000,1.5,true,2020-05-17,2020-05-17 10:11:12.123,
    23:59:59,2020-05-17 10:11:12.000 +0900,"a,b ""q""","(1,2020-05-17)","{100000,1.50}",{2020-05-17})`, `{"(1,2020-05-17)",NULL}`. 단일 열은 그대로
    (`100,000`, `1.5`, `2020-05-17 10:11:12.123`). 대화상자 요소(`100000`, `1.50`)와 배열 값 패널은 전과 같다. 다시 연결해도 같다.
  - 대화상자로 배열 요소 하나와 복합 형식 속성 하나를 고침 → 그리드 `{100000,2.75,…}`·`(100000,3.25,…)` → Save → 다른 연결은 옛 값 → COMMIT →
    같은 고침을 한 사본과 `::text`가 같음(시각 속성의 소수 초 그대로).
- Oracle: NUMBER·DATE·TIMESTAMP(6)·VARCHAR2 VARRAY와 NUMBER·DATE·TIMESTAMP(6)·VARCHAR2·VARRAY 속성을 가진 객체 형식 열.
  - 고치기 전: `{TIMESTAMP '2020-05-17 00:00:00.000000',NULL}`, `{TIMESTAMP '2020-05-17 10:11:12.123456'}`,
    `[100000, 1.5, 2020-05-17 00:00:00.0, 2020-05-17 10:11:12.123456, a,b, {100000,1.5}]`(그리드·레코드 보기·복사·값 패널).
  - 고친 뒤: `{2020-05-17 00:00:00.000,NULL}`, `{2020-05-17 10:11:12.123}`, `{'a,b','O''Brien',NULL}`(전과 같음),
    `[100000, 1.5, 2020-05-17 00:00:00.000, 2020-05-17 10:11:12.123, 'a,b', {100000,1.5}]`(그리드·레코드 보기·복사). 같은 열 칸 하나는
    `2020-05-17 00:00:00.000`. 값 패널(편집 글자)은 고치기 전과 한 글자도 같다(`{TIMESTAMP '2020-05-17 10:11:12.123456'}`, 객체는 Java 글자).
- 편집 글자를 그대로 둔 까닭: 일반 배열 처리기는 칸에 친 글자를 요소로 나누지 않고 글자째 드라이버에 넘긴다(위 "배열·구조체 안 요소의 글자").
  이 글자를 되읽는 드라이버(H2 등)의 F2 왕복은 시험할 수 없었다(H2 드라이버가 제품에 없고 내려받지 않음). 그래서 일반 배열·구조체는 표시 글자만 바꿨다.
- SQL 글자: 두 DB에서 칸마다 `SQLUtils.convertValueToSQL`의 글자, Copy As SQL INSERT, SQL 생성 INSERT를 고치기 전과 뒤에 비교 → 모두 같음.
- 확인하지 못한 것: DuckDB·ClickHouse(시험 DB 없음, 코드로만), 지역 설정이 다른 앱(소수점이 쉼표인 지역), 데이터 전송 마법사의 CSV 등 표시 형식 내보내기, macOS.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 배열·구조체 열의 그리드·레코드 보기·일반 복사·값으로 필터·찾기·표시 형식 내보내기 글자
  (PostgreSQL 배열·복합 형식, Oracle 컬렉션·객체, 일반 배열 처리기를 쓰는 DB, DuckDB STRUCT).

## 확인 (2026-12-19, 결함 459: PostgreSQL 배열·복합 형식의 편집 글자)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(단위 테스트 263개 통과).
  시험 DB는 PostgreSQL 17의 `chr_459` 스키마(끝난 뒤 지움). 수동 커밋 연결에서 고치고 Save한 뒤 자동 커밋인 다른 연결로 옛 값인 것을 보고, 남은 변경을
  버리고 COMMIT을 직접 실행했다. 같은 고침을 서버에서 한 사본과 모든 열을 `::text`로 비교했다.
- 열: `time(6)[]`, `timestamp(6)[]`, `timestamptz[]`, `timetz[]`, `numeric(12,4)[]`, `numeric[]`, 쉼표·따옴표·백슬래시·빈 문자열·NULL·`"NULL"`·앞 빈칸·
  탭·중괄호가 든 `text[]`, numeric(12,4)·time(6)·timetz·timestamp(6)·timestamptz·date·text(쉼표·따옴표·괄호·백슬래시, 빈 문자열, NULL)·안의 복합 형식·
  `text[]`·`time(6)[]`·`numeric[]` 속성을 가진 복합 형식, 복합 형식 배열. 모두 NULL인 행, 빈 배열·속성이 모두 NULL인 복합 형식의 행, 줄 바꿈이 든 요소·속성의 행.
- 고치기 전 편집 글자: `{23:59:59,00:00:00,12:00:00,NULL}`, `{"2020-05-17 10:11:12.123","2021-01-01 00:00:00.000",NULL}`, `{"10:11:12 +0900",…}`,
  복합 형식 `(7.2500,'23:59:59.5',…,a,b "q" (x) \ y,,,(1,'2020-05-17',"c,d ""e"""),…)`, 복합 형식 배열 `{"(41,'2020-05-17',x,y \"z\")",NULL,"(42,,)"}`.
  - F2로 배열 요소 하나씩 고쳐 저장: `time(6)[]`·`timestamp(6)[]`·`timestamptz[]`·`timetz[]`의 고치지 않은 요소 소수 초가 잘림, `text[]`의 탭이 빠짐
    (사본과 다름). numeric 배열은 같음.
  - F2·값 패널로 복합 형식 속성 하나를 고쳐 저장: `invalid input syntax for type time: "'2020-05-17'"`로 저장 실패. 복합 형식 배열은 저장되었지만
    고치지 않은 요소가 바뀜(`x,y "z"` → `x`, 빈 문자열 → NULL).
- 고친 뒤 편집 글자: `{23:59:59.5,00:00:00.000001,12:00:00,NULL}`, `{"2020-05-17 10:11:12.123456","2021-01-01 00:00:00",NULL}`,
  `{"2020-05-17 10:11:12.000001+09:00",…}`, `{10:11:12.5+09:00,23:59:59.999999-05:30,08:00:00+00:00}`, `{…,"tab	here","	lead",plain}`,
  `(7.2500,23:59:59.5,10:11:12.5+09:00,2020-05-17 10:11:12.123456,…,"a,b ""q"" (x) \\ y","",,"(1,2020-05-17,""c,d """"e"""""")",…)`,
  `{"(41,2020-05-17,\"x,y \"\"z\"\"\")",NULL,"(42,,\"\")"}`, 줄 바꿈 속성 `"line1⏎line2"`.
  - F2(배열 7열, 복합 형식, 복합 형식 배열), 값 패널(복합 형식, 배열, 줄 바꿈이 든 행의 세 열), 대화상자(복합 형식의 글자 속성)로 하나씩 고쳐 저장 →
    다섯 번 모두 모든 행·열이 사본과 `::text`로 같음.
- 그리드 글자는 고치기 전과 같다. 다른 것은 탭이 든 배열 요소의 따옴표뿐이다.
- SQL 글자: 칸마다 `SQLUtils.convertValueToSQL`의 글자, Copy As SQL INSERT, SQL 생성 INSERT를 고치기 전과 뒤에 비교 → 탭이 든 배열 요소의 따옴표 말고는 같음.
  서버는 묶지 않은 배열 요소 끝의 탭을 버린다(`E'{\tlead}'::text[]`의 요소는 `lead`).
- 확인하지 못한 것: BC 날짜, `infinity` 시각, bytea·interval·money·json 요소, JVM 시간대가 다른 앱, macOS.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: PostgreSQL 배열·복합 형식 열의 F2·값 패널 편집과 저장, 탭·줄 바꿈이 든 배열 요소의
  그리드 글자와 SQL 글자.

## 확인 (2026-12-19, 결함 465: PostgreSQL 복합 형식 속성의 CR)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(단위 테스트 263개 통과).
  시험 DB는 PostgreSQL 17의 `chr_465` 스키마(끝난 뒤 지움). 열은 복합 형식 `(n int, t text)`, `text[]`, 복합 형식 배열, 복합 형식을 속성으로 가진
  복합 형식. 행마다 같은 글자를 모든 열에 넣었다: CR LF, 홀로 있는 CR, LF, 탭, 따옴표·쉼표·괄호, 백슬래시, 앞뒤 CR LF·CR과 따옴표·백슬래시·LF 두 개를
  섞은 글자, 빈 문자열, NULL. 열마다 다른 속성(요소) 하나만 값 패널(줄 바꿈이 든 행)이나 F2(나머지)로 고쳐 저장하고, 같은 고침을 서버에서 한 사본과
  모든 열을 `::text`로 비교했다.
- 고치기 전: 편집 글자와 값 패널에 CR LF가 LF로, CR이 LF로 보였고(`(41,"r⏎s")` 10글자), 저장하면 CR이 든 세 행의 복합 형식·복합 형식 배열·안에 든
  복합 형식이 사본과 달랐다(`(42,"r<LF>s")`). `text[]`은 같았다. 익명 레코드(`SELECT row(1, …)`)의 값 패널도 CR을 잃었다.
- 고친 뒤: 편집 글자·값 패널이 CR을 보이고(11글자), 9행 4열 36칸이 모두 사본과 같다. 익명 레코드도 CR을 지킨다. 그리드 글자는 CR이 든 값만 바뀌어
  글자 배열처럼 CR을 빈칸으로 보인다. 나머지 행의 그리드 글자는 같다. SQL 글자를 쓰는 코드는 바꾸지 않았다.
- 서버 규칙 확인: `'(1, "x" )'`의 속성은 ` x `, `'(1,a\,b)'`는 `a,b`, `'(1,"c:\dir")'`는 `c:dir`, `'(1,)'`는 NULL, `'(1,"")'`는 빈 문자열.
- 확인하지 못한 것: 줄 바꿈이 든 칸의 F2는 이 빌드에서 한 줄 입력 상자라(위 "남긴 것") 줄 바꿈이 든 행은 값 패널로만 고쳤다. macOS.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: PostgreSQL 복합 형식(열, 배열 요소, 안에 든 복합 형식, 익명 레코드)의 읽기·표시·
  편집 글자와 저장.

## 확인 (2026-12-19, 결함 464: 대화상자 항목의 줄바꿈)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0).
- PostgreSQL 17, 시험용 데이터베이스 `chr_464`(끝에 지움). 행 1: `text[]` `{"a⏎b",one,"c␍⏎d"}`, 복합 형식 `(1,"p⏎q")`, hstore `"k1"=>"v⏎w", "k2"=>"plain", "k⏎3"=>"z"`.
  앱 안의 시험용 에이전트가 값 편집(Shift+Enter)으로 대화상자를 열어 한 줄 항목만 고치고(`one` → `oneX`, `n` 1 → 11, `k2` → `plain2`) 저장했다.
  같은 편집을 SQL로 한 참고 테이블과 다른 연결에서 비교했다.

  | | 고치기 전 | 고친 뒤 |
  |---|---|---|
  | 줄바꿈 항목의 편집기 | 열림, `a b`·`c␍ d`·`p q`·`v w`로 보임 | 열리지 않음(읽기 전용, 도구 설명) |
  | 편집기를 열었다 닫고 OK, 저장 | `{"a b",oneX,"c␍ d"}`, `(11,"p q")`, `"k1"=>"v w"` | 참고 테이블과 같음(배열·복합 형식·hstore 모두 `true`) |
  | 한 줄 항목 | 고쳐짐 | 고쳐짐(전과 같음) |
  | "항목을 NULL로"(세 행 선택) | | 줄바꿈 행은 그대로, 한 줄 행만 NULL |

- 대화상자 뒤 그 칸의 F2는 값 패널을 연다(결함 462): 값 패널 글자에 줄바꿈이 그대로다. 한국어 화면(`-nl ko`)의 도구 설명도 확인했다.
- 확인하지 못한 것: Oracle 컬렉션·객체(대화상자로만 고치는 열의 다른 도구 설명, 코드로만), 도구 설명이 실제 포인터 아래 뜨는 모습(렌더러가 돌려주는
  글을 읽음, OS 입력 없음).

## 확인 (2026-12-19, 결함 472: ClickHouse 배열 요소의 그리드 글자)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0), 고치기 전과 뒤.
- ClickHouse 시험 서버가 없고 드라이버는 제품에 없어(내려받지 않음) 서버의 값으로는 보지 못했다. 고치기 전과 뒤의 앱 안에서 시험용 에이전트가
  ClickHouse 처리기 공급자(`ClickhouseValueHandlerProvider`)가 고른 처리기로 Java 값의 배열·튜플·`Map`을 UI·EDIT·NATIVE 글자로 썼다(연결하지 않은
  ClickHouse 연결의 형식 설정, 영어 지역 설정). 요소의 Java 형식(`Long`, `BigInteger`, `Double`, `BigDecimal`, `LocalDate`·`java.sql.Date`,
  `LocalDateTime`·`Timestamp`)은 드라이버가 주는 형식으로 짐작한 것이다.

  | 열 | 고치기 전 그리드 | 고친 뒤 그리드 |
  |---|---|---|
  | `Array(Int64)` | `[1,234,5,-1,000,000,NULL]` | `[1234,5,-1000000,NULL]` |
  | `Array(UInt64)` | `[18,446,744,073,709,551,615,1,234]` | `[18446744073709551615,1234]` |
  | `Array(Float64)` | `[1.5,1,234.5678,0.0000001,12,345,678.9]` | `[1.5,1234.5678,0.0000001,12345678.9]` |
  | `Array(Decimal(10,2))` | `[1.5,1,234,-0.05]` | `[1.50,1234.00,-0.05]` |
  | `Array(Array(Int64))` | `[[1,234,5],[100,000],NULL]` | `[[1234,5],[100000],NULL]` |

- 그대로인 것: 문자열·`Date`·`DateTime64`·`Bool` 배열, 튜플 열, 튜플 배열, `Map`의 그리드 글자, 모든 경우의 편집 글자와 SQL 글자(고치기 전과 뒤가
  글자마다 같음). 숫자 열 하나의 그리드 글자는 표시 형식이다(`1,234,567`, `1,234.5`).
- 확인하지 못한 것: ClickHouse 서버의 실제 값과 결과 표 화면, 칸 편집·저장(편집 글자를 바꾸지 않아 이 고침과 상관없음), 소수점이 쉼표인 지역 설정.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: ClickHouse 배열 열의 그리드·레코드 보기·일반 복사·값으로 필터·찾기·표시 형식 내보내기 글자.

## 확인 (2026-12-19, 결함 474: ClickHouse 배열·튜플·Map의 SQL 글자와 칸 글자 다시 읽기)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0).
- ClickHouse 시험 서버가 없고 드라이버는 제품에 없어(내려받지 않음) 서버로는 확인하지 못했다. 만든 SQL을 ClickHouse가 읽는지도 서버로 보지
  못했다. 앱 안에서 시험용 에이전트가 연결하지 않은 ClickHouse 데이터 원본 객체(연결하지 않은 ClickHouse 연결, ClickHouse 기본 형식, ClickHouse
  방언)를 만들어 처리기 공급자가 고른 처리기, ClickHouse 형식 파서, `SQLUtils.convertValueToSQL`(데이터로 SQL 만들기·Copy As SQL·값으로 필터가
  쓰는 함수)로 Java 값의 글자를 쓰고, 칸에 친 글자를 열의 처리기(`getValueFromObject`)로 다시 읽었다. 요소의 Java 형식은 드라이버가 주는 형식으로
  짐작한 것이다. 고치기 전 글자는 결함 472의 확인과 같은 소스다.

  | 값 | 고치기 전 (SQL 글자) | 고친 뒤 SQL 글자 | 고친 뒤 그리드 글자 |
  |---|---|---|---|
  | `Array(String)` `a,b`, `O'Brien` | `['a,b','O'Brien']` | `['a,b','O\'Brien']` | 같음 |
  | `Array(Date)` | `[''2020-05-17'']` | `['2020-05-17']` | 같음 |
  | `Array(DateTime64(3))` | `[''2020-05-17 10:11:12'']` | `['2020-05-17 10:11:12.123']` | `['2020-05-17 10:11:12.123000000']` |
  | `DateTime64(3)` 열 | `'2020-05-17 10:11:12'` | `'2020-05-17 10:11:12.123'` | 그대로 |
  | 튜플 | `{1:1234, 2:1.50, 3:a,b, 4:2020-05-17, 5:[1234, 5]}` | `(1234,1.50,'a,b\'c','2020-05-17',[1234,5])` | 같음 |
  | 요소 하나 튜플 | Java 글자 | `tuple('x')` | `('x')` |
  | 튜플 배열 | `['{1:1234, …}']` | `[(1234,1.50,…,[1234,5]),NULL]` | 같음 |
  | `Map(String, Int64)` | `[{Key:a,b, Value:1234}, …]` | `map('a,b',1234,'O\'Brien',5,'n',NULL)` | `{'a,b':1234,'O\'Brien':5,'n':NULL}` |

- 칸 글자 다시 읽기(요소는 고치기 전과 뒤 모두 문자열, 배열 형식은 DB의 문자열 형식): `['a,b','O\'Brien','q"q','','back\\slash','NULL',NULL]`는
  고치기 전 8개(`'a`, `b'`, 따옴표·이스케이프 남은 글자)였고 고친 뒤 7개(`a,b`, `O'Brien`, …, 문자열 `NULL`, NULL)다. `[(1,'a,b'),(2,'O\'Brien')]`
  (튜플 배열)은 5개였고 글자 2개(`(1,'a,b')`, `(2,'O\'Brien')`), `[{'a,b':1,'k':NULL},{}]`(`Map` 배열)는 4개였고 글자 2개, `[[1234,5],[],NULL]`은
  4개(`[1234`, `5]`, …)였고 글자 2개(`[1234,5]`, `[]`)와 NULL이다. 문자열 배열(제어 문자 포함)의 편집 글자를 다시 읽으면 편집 글자와 SQL 글자가
  같다. `['a,b]`, `[(1,'a']`는 오류다.
- 확인하지 못한 것: ClickHouse 서버의 실제 값, 결과 표 화면, 만든 SQL의 실행, 다시 읽은 값의 저장(드라이버가 바인딩하는 모습).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: ClickHouse 배열·튜플·`Map` 열의 그리드·레코드 보기·값 패널·일반 복사 글자,
  데이터로 SQL 만들기·Copy As SQL·SQL 내보내기·값으로 필터의 값(배열·튜플·`Map`·`DateTime64`), 배열 칸 편집(F2, 값 패널, 붙여넣기)과 드라이버가
  배열을 글자로 준 열(IPv4·IPv6·UUID 배열)의 읽기.

## 확인 (2026-12-19, 결함 485: ClickHouse Map 칸 글자)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0).
- ClickHouse 시험 서버가 없고 드라이버는 제품에 없어(내려받지 않음) 서버와 드라이버로는 확인하지 못했다. 결함 474의 확인과 같은 방법이다: 앱 안에서
  시험용 에이전트가 연결하지 않은 ClickHouse 데이터 원본 객체를 만들어 열의 처리기에 글자를 넘기고(`ResultSetEditModel.parseObject`가 하는 호출),
  저장할 때의 바인딩은 문장 대신 호출을 기록하는 `JDBCPreparedStatement`로 보았다. 고치기 전 동작은 전의 `Map` 분기가 하던 호출
  (`ClickhouseStructValueHandler.getValueFromObject`, 바꾸지 않음)을 같은 글자로 불러 보았다.

  | 입력 | 고치기 전 | 고친 뒤 |
  |---|---|---|
  | `Map(String, Int64)` 칸 `{'k':1,'l':NULL}` | `ClassCastException`(`ClickhouseTypeParser.makeValue`) | 오류(`DBCException`) "ClickHouse Map values can't be changed as text; …" |
  | `{}`(NULL 칸의 배열 대화상자), `map('k',1)`, `abc`, 빈 글자, `Map(String, String)`·`Map(String, Array(Int64))` 글자 | 같은 `ClassCastException` | 같은 오류 |
  | 드라이버의 `java.util.Map`, `Map` 값 객체, NULL | `ClickhouseMapValue`, 값 그대로, NULL | 같음(글자 `{'a,b':1234,'O\'Brien':5,'n':NULL}`, SQL `map('a,b',1234,…)`) |

- 저장할 때의 바인딩(거절한 까닭): 읽어 온 `Map(String, Int64)` 값은 `setObject(1, ArrayList[EntryComposite «{a,b : 1234}», …])`, NULL은
  `setNull(1, ARRAY)`다. `Map` 값은 항목 객체의 목록으로 넘어간다.
- 튜플: `(1,'a')` 글자는 `JsonSyntaxException`(형식 파서가 글자를 JSON으로 읽음)이지만 튜플 열은 결과 표에서 고치지 않아 칸 글자가 들어오지 않고, 값으로
  필터는 그 오류를 "잘못된 값"으로 알린다. 드라이버의 `Object[]`·목록, 안에 `Map`이 든 튜플은 전과 같다. 배열 칸 글자(결함 474의 읽기)도 같다.
- 확인하지 못한 것: 결과 표 화면에서 칸 편집기가 보이는 오류(처리기만 불렀다), ClickHouse 서버와 드라이버(0.10.0, 옛 드라이버 0.3.2)가 `Map` 열에 주는 값.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: ClickHouse `Map` 열의 칸 편집·붙여넣기·값 패널·NULL 칸의 배열 대화상자, 값으로 필터와
  저장한 필터의 `Map` 글자.

## 확인 (2026-12-19, 결함 495: ClickHouse 튜플의 JSON 글자)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0).
- ClickHouse 시험 서버가 없고 드라이버(0.10.0, 옛 드라이버 0.3.2)는 제품과 이 PC에 없어(내려받지 않음) 서버와 드라이버로는 확인하지 못했다.
  결함 474·485의 확인과 같은 방법이다: 앱 안에서 시험용 에이전트가 연결하지 않은 ClickHouse 데이터 원본 객체를 만들어 열의 처리기에 값을 넘겼다
  (`ResultSetEditModel.parseObject`·값으로 필터가 하는 호출, 데이터 전송이 하는 `copy=false, validate=false` 호출). 고치기 전은 같은 코드에서 한
  결함 485의 확인 기록이다.
- JSON 글자가 오는 길: 드라이버가 튜플을 JSON 글자로 주는 길은 코드에서 찾지 못했다. 이 저장소의 코드는 튜플을 `Object[]`(jdbc-v2,
  `ClickhouseArrayValueHandler`의 튜플 배열)와 목록으로 받는다. 지운 분기는 upstream 2023-10(#20958 "array of map parsing for old driver")에
  `Map` 형식이 `Tuple(Key, Value)`이던 때 넣은 것이다: Gson은 `{'k':'v'}`를 `{k=v}`로 읽고 분기는 `[k, v]` 값 2개를 만들어 `(Key, Value)` 튜플과
  맞았다. 지금 `Map(String, Int64)`는 `ClickhouseMapType`(튜플 아님)으로 풀린다. `{"1":1,"2":"a"}`는 값 4개였다.

  | 입력(`Tuple(Int64, String)`) | 고치기 전 | 고친 뒤 |
  |---|---|---|
  | `{"1":1,"2":"a"}` | `ArrayIndexOutOfBoundsException`(`ClickhouseTypeParser.java:109`) | 오류(`DBCException`) "ClickHouse Tuple values can't be made from text" |
  | `(1,'a')` | `JsonSyntaxException` | 같은 오류 |
  | `[1,"a"]`, 이름 있는 튜플의 `{"a":1,"b":"x"}`, `{"1":5}`(요소 하나), `tuple(1,'a')`, 빈 글자, 데이터 전송의 같은 글자 | (같은 JSON 읽기) | 같은 오류 |
  | 드라이버의 `Object[]`·목록, 이름 있는 튜플, 안에 튜플·`Map`·배열이 든 튜플, 요소 하나 튜플, NULL, 튜플 값 객체 | 튜플 값 | 같음(`(1,'O\'Brien')`, `(1,('a',2))`, `(1,{'k':1,'l':2})`, `tuple('x')`) |
  | `Array(Tuple)`의 `java.sql.Array`(요소 `Object[]`), 배열 글자 `[(1,'a,b'),(2,'x')]` | 튜플 값 배열, 글자 요소 | 같음 |
  | `java.util.Map`, 요소 수가 다른 `Object[]`, `Long` | 열쇠·값을 늘어놓음 / 같은 예외 / `ClassCastException` | 일반 구조체 값(`JDBCCompositeUnknown`), 형식 파서는 `DBException` |

- `Map` 열은 그대로다(글자는 결함 485의 오류, 읽어 온 `Map`은 `{'a,b':1234,'n':NULL}`).
- 확인하지 못한 것: ClickHouse 서버와 드라이버가 튜플 열에 주는 값(특히 옛 드라이버 0.3.2), 데이터 가져오기 마법사 화면에서 보이는 오류(처리기만 불렀다).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: ClickHouse 튜플 열과 튜플 배열 열의 읽기와 표시, 튜플 열의 값으로 필터·저장한 필터,
  튜플 열로 가는 데이터 가져오기·옮기기.

## 확인 (2026-12-19, 결함 480: 항목과 참조 값의 줄바꿈 글자)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0).
- PostgreSQL 17, 시험용 데이터베이스 `chr_480`(끝에 지움). `text[]` `{"a⏎b",ab,"a b"," x ","c␍⏎d","⇥t"}`, 복합 형식 `(1,"p⏎q")`, hstore
  `"k⏎1"=>"v⏎w", "k2"=>"ab"`, 외래 키가 가리키는 `text` 키 `a⏎b`(설명 `first⏎line`), `a b`, `ab`, ` x `(설명 `⇥tabbed`).

  | | 고치기 전 | 고친 뒤(기본) | 고친 뒤(공백 문자 표시) |
  |---|---|---|---|
  | 배열 항목 `a⏎b` | `ab`(아래 `ab` 항목과 같음) | `a b`(흐리게, 도구 설명) | `a¶b` |
  | 배열 항목 `c␍⏎d` | `cd` | `c  d` | `c¶d` |
  | 구조체 `p⏎q`, hstore 키·값 `k⏎1`·`v⏎w` | `pq`, `k1`·`vw` 모양 | `p q`, `k 1`·`v w` | (같은 함수) |
  | 참조 값 고르기 `a⏎b` / `first⏎line` | (안 찍음, 같은 레이블 그리기) | `a b` / `first line` | (같은 함수) |

  항목의 표 값(편집·복사되는 글자)은 그대로다(`a\nb`). 회귀 테스트는 실행하지 않았다.

## 확인 (2026-12-19, 결함 486: 커서 행, ENUM 목록, SET 확인란의 줄바꿈 글자)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0).
- PostgreSQL 17, 시험용 데이터베이스 `chr_486`(끝에 지움): `text` 열과 ENUM 형식 열에 `a⏎b`, `ab`, `a b`, `x⇥y`, `c␍⏎d`, NULL, ` x `, 그 테이블을 여는
  `refcursor` 함수(수동 커밋 연결, 끝에 ROLLBACK). MySQL 8.4, 시험용 데이터베이스 `chr_486`(끝에 지움): 같은 값의 `ENUM`·`SET` 열.

  | | 고치기 전 | 고친 뒤(기본) | 고친 뒤(공백 문자 표시) |
  |---|---|---|---|
  | 커서 값 보기 `a⏎b` / `c␍⏎d` | `ab`(아래 `ab` 행과 같음) / `cd` | `a b` / `c  d`(결과 표와 같음) | `a¶b` / `c¶d`, `a·b`, `x»y`, `·x·` |
  | PostgreSQL ENUM 목록 `a⏎b` | `ab` | `a b` | `a¶b` |
  | MySQL `SET` 확인란 `a b`, `x⇥y` | `a b`, `xy` | 같음 | `a·b`, `x»y` |

  고른 값은 그대로다: ENUM `c¶d`를 고르면 `c␍⏎d`, `SET`의 `a·b`·`x»y`를 고르면 `a b,x⇥y`. 회귀 테스트는 실행하지 않았다.
- 이때 MySQL `ENUM`·`SET`의 허용 값 `a⏎b`는 모델이 `a\nb`(역슬래시와 n) 글자로 읽어 고치기 전과 뒤 모두 `a\nb`로 보였다. 결함 488에서 고쳤다
  ([swing-grid-editing.md](swing-grid-editing.md) "확인 (2026-12-19, 결함 488 …)").

## 남긴 것

- 시각 칸(열 하나)의 그리드·값 패널, 대화상자 항목과 배열·구조체 그리드 글자의 시각은 표시 형식(기본 `HH:mm:ss`, 타임스탬프는 밀리초)이라 소수 초가
  보이지 않는다. 칸·항목의 글자를 고치면 친 글자가 값이 된다. PostgreSQL 배열·복합 형식의 편집 글자(값 패널, F2)는 서버 글자라 다 보인다.
- 결과 표의 칸 편집(F2)은 한 줄 입력 상자라 줄 바꿈이 든 PostgreSQL 배열·복합 형식 값을 고치면 줄 바꿈이 빈칸이 된다. 값 패널은 줄 바꿈을 지킨다.
- ClickHouse 배열·튜플·`Map`의 글자와 다시 읽기는 ClickHouse 시험 서버가 없어 서버에서 확인하지 못했다(위 "확인 (2026-12-19, 결함 474 …)").
  `Map` 열 칸에 친 글자는 값이 되지 않고 오류로 알린다(위 "배열·구조체 안 요소의 글자"). `Map` 값을 결과 표에서 고치려면 `Map`으로 바인딩하는 길을
  ClickHouse 서버와 드라이버로 확인해야 한다(읽어 온 `Map` 값도 저장할 때 항목 목록으로 바인딩된다).
- Oracle 커서 칸이 많은 결과는 느리다: 커서 칸마다 왕복 약 1번(위 "비용", 왕복 60 ms에서 칸 200개 약 12초).
  커서 칸을 처음 몇 개만 미리 읽거나, 설정으로 끄는 일은 하지 않았다.
- 값 패널이 약 240 px보다 좁으면 이미지 칸의 머리 줄에 제목이 보이지 않는다(열 이름은 결과 표의 열 머리글에 있다).
- 다른 DB의 일반 JDBC 구조체 편집(이 길을 확인하지 않음, 값 보기만).
- 안에 든 배열·구조체(다차원 배열, 구조체 안의 배열)의 대화상자 편집. 셀 글자로는 고칠 수 있다(Oracle은 글자로도 고치지 않음: 요소가 객체인 컬렉션과
  객체 안의 컬렉션은 결과 표에서 바꿀 수 없다).
- 커서의 200행 넘는 행(읽지 않음), 커서 안의 커서·LOB 내용(표시 문자열로만).
- 설명 열의 직접 입력 식과 열 구분자(위 "설명 열"의 SWT와 다른 점).

## 변경 이력

- 2026-11-08 최초 작성(`chromite/value-editors-rest`): 참조 값 고르기, SET, 배열·구조체·hstore 대화상자, `OBJECT`·배열·구조체 열 편집, 비트 문자열 입력,
  16진수 편집, 외부 편집기, UUID 만들기.
- 2026-11-16 결과 메뉴의 "16진수로 편집"은 이진 열에서만 보임(앱 변경 #137, `chromite/result-grid-menu`, [context-menus.md](context-menus.md) "결과 그리드").
- 2026-11-28 배열·구조체·hstore 대화상자의 항목 표와 참조 값 고르기 표의 Ctrl+C가 결과 표처럼 복사(필요할 때 큰따옴표, 이스케이프한 HTML 표)
  (앱 변경 #189, `chromite/grid-copy-excel`, [swing-grid-editing.md](swing-grid-editing.md) "엑셀로 붙여넣는 복사").
- 2026-12-15 테이블의 설명 열(사전) 대화상자: 개체 탐색기 테이블·뷰 메뉴의 Description Columns…와 참조 값 고르기의 "설명 열" 단추(앱 변경 407, SWT 대조 P21·B-E9,
  `chromite/port-dictionary-columns`).
- 2026-12-15 참조 값 고르기에서 값을 읽지 못한 이유가 보이지 않던 것: 첫 읽기·찾기의 이유는 목록 자리에 줄을 바꾸는 글로, "더 읽기"의 이유는 목록을 둔 채
  상태 줄에 오류 색으로. 상태 글은 목록 아래 제 줄로 옮기고 최소 크기는 배치한 크기에서 셈함("설명 열"의 "없는 열"·"상태 줄").
  같은 원인이던 결과 표 위 상태 줄([swing-frontend.md](swing-frontend.md) "편집 동작")과 레코드 보기의 오류 글([swing-result-viewer.md](swing-result-viewer.md) "레코드 보기")도
  같이 고침(결함 413, `chromite/picker-error-text-hidden`).
- 2026-12-16 참조 값 고르기에서 "더 읽기"가 고른 행을 지워 확인이 꺼지던 것: 붙인 행만 표에 알리고, 찾기·설명 열 저장의 새 목록은 고른 값이 있으면 그 값을
  다시 고름("참조 값 고르기"의 "고른 값 유지", 결함 421, `chromite/picker-load-more-keeps-selection`).
- 2026-12-15 커서 보기, Oracle 객체 형식 편집(대화상자로만), 값 보기(읽기 전용 구조체·커서), 16진수 찾기·바꾸기·오프셋으로 이동·삽입/덮어쓰기
  (앱 변경 414, P11, SWT 대조 B-R14·B-O4, `chromite/port-value-viewers-leftovers`). 이미지 확대는 [swing-result-viewer.md](swing-result-viewer.md) "값 패널".
- 2026-12-16 앱 변경 414 검토: PostgreSQL 커서는 보일 행보다 한 행 더만 엶(`PostgreRefCursor.openResultSet(session, maxRows)`, `FETCH FORWARD n`), `refcursor` 읽기 앞 저장점(실패·취소한 읽기가 사용자의 트랜잭션을
  중단시키지 않게), 취소 뒤 남은 커서는 읽지 않음, Oracle 객체 칸의 NULL 저장(`JDBCStructValueHandler`의 형식 이름 있는 `setNull`), 값 패널 제목의 도구 설명,
  가져온 행 내보내기는 커서 칸을 그 글자로. 비용·한계는 "커서 보기"와 "확인 (2026-12-16 …)".
- 2026-12-16 NULL 객체 값: 일반 JDBC 구조체 처리기가 NULL을 자리표시 구조체 대신 속성만 가진 NULL 값으로 만듦(그리드의 `[null, null]`, 객체 칸을 그대로 둔 새 행의
  `ORA-17059`), 구조체 대화상자는 NULL 값을 "값 전체가 NULL"이 켜진 채 열고 NULL로 둔 칸도 엶("배열·구조체", 결함 423, `chromite/null-object-values`).
- 2026-12-17 읽기 전용 결과의 배열 값도 칸 값에 남김(SQL 생성·Copy As SQL, 결함 431, `chromite/copy-as-sql-structure-values`, [swing-result-generate-sql.md](swing-result-generate-sql.md) "결과 칸의 SQL 값").
- 2026-12-17 Oracle 컬렉션 저장: `OracleCollectionValueHandler`(`createOracleArray`, 형식 이름 있는 NULL, 새 행은 NULL), 객체 안의 컬렉션·객체
  (`OracleObjectValueHandler`), Oracle 컬렉션 열은 대화상자로만, NULL과 빈 컬렉션 구분("배열·구조체", "확인 (2026-12-17, 결함 432)", `chromite/oracle-collection-binding`).
- 2026-12-19 컬렉션 글자의 따옴표(날짜·시간을 두 번 묶음, NULL 요소, 안의 작은따옴표), 대화상자를 열지 못하는 까닭이 열에 맞게(대화상자로만 고치는 열에 F2를
  권하지 않음), 배열 만들기 오류의 원인 유지와 "struct" 대신 "array", 주석으로 막아 둔 옛 코드 삭제("배열·구조체", "확인 (2026-12-19, 결함 441)",
  `chromite/defect-441-collection-followups`).
- 2026-12-19 ClickHouse 배열 형식을 풀지 못한 오류의 원인 유지, 쓰지 않게 된 `OracleObjectValue` 삭제("배열·구조체", 결함 451,
  `chromite/defect-451-cleanup-followups`).
- 2026-12-19 PostgreSQL 복합 형식의 numeric 속성과 numeric 배열 요소를 정확한 수로 읽음, 편집한 복합 형식을 NATIVE 글자로 저장하고 따옴표 친 속성의
  백슬래시를 두 번 씀, 일반 구조체 글자에서 안의 NULL 구조체·컬렉션을 `null`로 씀, PostgreSQL 시각(열·속성·요소)의 소수 초를 읽기·SQL 글자·바인딩에서
  지키고 timestamptz에 오프셋, 대화상자에서 고치지 않은 항목은 읽어 온 값 그대로("배열·구조체", "확인 (2026-12-19, 결함 434)",
  `chromite/defect-434-pg-composite-values`).
- 2026-12-19 배열·구조체의 그리드 글자에서 요소는 편집 글자: PostgreSQL 배열 요소의 자릿수 묶음(`{100,000}`)과 끝의 0(`1.5`), PostgreSQL 복합 형식의
  날짜·시간 따옴표, Oracle 컬렉션 요소의 `TIMESTAMP '…'`, Oracle 객체 속성의 Java 글자(`….0`, 따옴표 없는 쉼표 글자)가 없어짐. SQL 글자는 그대로
  ("배열·구조체 안 요소의 글자", "확인 (2026-12-19, 결함 457)", `chromite/defect-457-collection-grid-text`).
- 2026-12-19 PostgreSQL 배열·복합 형식의 편집 글자(값 패널, F2, 대화상자의 안에 든 복합 형식)에서 날짜·시간 요소는 서버 글자, 복합 형식 속성은
  서버처럼 따옴표로 묶음(줄 바꿈 포함), 배열 요소의 탭·줄 바꿈을 묶음: 요소 하나를 고쳐 저장하면 다른 요소의 소수 초가 잘리거나 쉼표가 든 속성이
  갈라지던 것을 고침. "남긴 것"의 복합 형식 편집 글자 줄을 지움("배열·구조체 안 요소의 글자", "확인 (2026-12-19, 결함 459)",
  `chromite/defect-459-pg-edit-text`).
- 2026-12-19 PostgreSQL 복합 형식의 글자를 CSV 한 줄 대신 서버의 레코드 입력 규칙으로 나눔(`PostgreValueParser.parseRecordFields`): 속성의 CR LF와
  홀로 있는 CR이 LF가 되어, 다른 속성 하나만 고쳐 저장해도 그 속성이 바뀌던 것을 고침(복합 형식 열, 복합 형식 배열, 안에 든 복합 형식, 익명 레코드)
  ("배열·구조체 안 요소의 글자", "확인 (2026-12-19, 결함 465)", `chromite/defect-465-pg-composite-cr`).
- 2026-12-19 줄바꿈이 있는 대화상자 항목(hstore는 키도)은 읽기 전용, 까닭은 도구 설명: 한 줄 항목 편집기가 LF를 공백으로 바꿔, 열었다 닫기만 해도
  줄바꿈이 공백으로 저장되었다("배열·구조체", "확인 (2026-12-19, 결함 464: 대화상자 항목의 줄바꿈)", `chromite/defect-464-dialog-element-line-breaks`).
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 배열·구조체·hstore 대화상자의 항목 편집·NULL로·저장).
- 2026-12-19 "배열·구조체 안 요소의 글자"의 함수 인수 기본값 문장을 고침: CSV 줄 읽기(`parseSingleObject`)를 지우고 기본값은 SQL 식 목록으로 나눔
  ([postgresql-routine-defaults.md](postgresql-routine-defaults.md), 결함 467).
- 2026-12-19 ClickHouse 배열의 그리드 글자에서 숫자 요소는 편집 글자: 자릿수 묶음(`[1,234,5]`)과 Decimal 끝의 0(`1.5`)이 없어짐. 편집 글자와 SQL
  글자는 그대로. "남긴 것"의 ClickHouse 줄을 남은 글자 문제로 바꿈("배열·구조체 안 요소의 글자", "확인 (2026-12-19, 결함 472)",
  `chromite/defect-472-clickhouse-array-text`).
- 2026-12-19 ClickHouse 배열·튜플·`Map`의 글자를 ClickHouse SQL이 읽는 글자로: 문자열 요소의 작은따옴표·제어 문자 이스케이프, SQL 글자의
  날짜·시간 요소를 한 번만 묶음, `DateTime64` SQL 글자의 소수 초, 튜플 `(…)`·`tuple(…)`, `Map` `{…}`·`map(…)`. 배열 칸 글자를 따옴표·괄호를
  알고 나눔, 요소 값은 전처럼 문자열("배열·구조체 안 요소의 글자", "확인 (2026-12-19, 결함 474 …)", `chromite/defect-474-clickhouse-array-sql`).
- 2026-12-19 항목 표와 참조 값 고르기의 칸이 결과 표처럼 한 줄 글자로 보임("배열·구조체"의 "항목의 글자", "참조 값 고르기", "확인 (2026-12-19, 결함 480 …)",
  `chromite/defect-480-filter-value-text`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 배열·구조체·hstore 대화상자와 값 보기의 칸 표시,
  참조 값 고르기의 표시)
- 2026-12-19 ClickHouse `Map` 열 칸에 친 글자를 오류로 알림: 전에는 형식 파서가 글자를 `Map`으로 바꾸다 `ClassCastException`. `Map` 값은 저장할 때
  항목 목록으로 바인딩되어 글자로 만든 값을 서버 없이 안전하게 저장할 수 없다("배열·구조체 안 요소의 글자", "확인 (2026-12-19, 결함 485 …)",
  `chromite/defect-485-clickhouse-map-input`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 값 보기의 커서 행, `SET` 확인란이 결과 표처럼 한 줄 글자로 보임. `SET`의 결과 글자는 허용 값으로 만듦("커서 보기", "SET", "확인 (2026-12-19, 결함 486 …)",
  `chromite/defect-486-cursor-view-text`). ENUM 목록은 [swing-grid-editing.md](swing-grid-editing.md) "ENUM", 레코드 보기는 [swing-result-viewer.md](swing-result-viewer.md)
  "레코드 보기". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 커서 값 보기, `SET` 고르기의 표시와 결과 글자)
- 2026-12-19 "SET": 허용 값이 서버가 저장하는 값 그대로임(MySQL·MariaDB `COLUMN_TYPE`의 이스케이프를 풂, 결함 488, `chromite/defect-488-mysql-enum-escapes`,
  [swing-grid-editing.md](swing-grid-editing.md) "ENUM"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 ClickHouse 튜플 값은 드라이버가 주는 요소 값으로만 만들고 튜플 글자는 오류로 알림: 형식 파서가 JSON 글자와 `java.util.Map`의 열쇠와
  값을 늘어놓아 `ArrayIndexOutOfBoundsException`·`JsonSyntaxException`이 나던 두 분기(`Map` 형식이 튜플이던 때의 것)를 지움("배열·구조체 안 요소의
  글자", "확인 (2026-12-19, 결함 495 …)", `chromite/defect-495-clickhouse-tuple-json`). 회귀 테스트는 실행하지 않았다.
- 2026-12-26 PostgreSQL `refcursor`: 앱이 행을 읽은 커서만 닫음. 없는 커서의 이름이 든 열을 읽으면 실패한 `CLOSE`가 사용자의 트랜잭션을 중단시켰다("커서 보기", 작업 759).
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: PostgreSQL 커서 값 보기, `refcursor` 열이 있는 결과의 내보내기)
- 2026-12-26 "PostgreSQL 커서"(작업 763, `chromite/task-763-refcursor-close`): 앱이 `refcursor`의 행을 읽지도 닫지도 않고, 행을 읽는 `FETCH ALL` 문장을 보임. 전에는 수동 커밋에서 결과 표가 커서를
  읽고 닫아, 사용자가 이어서 실행한 `FETCH`가 실패하고 트랜잭션이 중단되었다. 스크립트 작업, 예약 실행, Agent 도구, 일반 PostgreSQL 연결은 드라이버가 커서를 읽고 닫았다.
  앞의 두 항목(저장점, `FETCH FORWARD n`, 읽은 커서만 닫기)은 없앴다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: PostgreSQL `refcursor` 열이 있는 결과의 보기·내보내기·
  스크립트 작업·예약 실행·Agent 도구, Oracle 커서 값 보기)
- 2026-12-28 작업 1061(`chromite/task-1061-cell-file-encoding`): 외부 편집기의 글 파일을 대체 문자로 읽지 않고, 고치지 않은 저장은 셀에 넣지 않음("외부 편집기"). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 외부 편집기
- 2026-12-28 PostgreSQL 배열과 복합 칸에서 `bytea`, XML, JSON 요소를 서버 글자로 보이고 읽음(작업 1063, [swing-data-transfer.md](swing-data-transfer.md) "PostgreSQL 값의 글").
  회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1172(`chromite/task-1172-fk-column-pairs`): 참조 값 고르기가 외래 키 자신의 열 짝을 씀. 키의 열을 다른 순서로 가리키는 외래 키에서 다른 열의 값을 보이고 넣었다([generic-keys.md](generic-keys.md) "외래 키의 참조 열").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 참조 값 고르기
- 2026-12-29 작업 1244(`chromite/task-1244-h2-array-text`): H2 배열 칸의 글을 요소로 나눠 읽고, 읽지 못하는 글은 거절. 글 전부가 요소 하나로 저장되었다. `JSON`과 기하 요소의 글이 값 전부를 가짐("H2 배열의 글").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: H2 배열 칸의 편집과 붙여 넣기, 배열 대화상자, CSV 가져오기, H2 배열의 파일과 SQL 내보내기
- 2026-12-29 작업 1271(`chromite/task-1271-value-folds`): 값 패널이 줄바꿈을 켠 긴 JSON·XML에서 접기를 끔. "긴 JSON과 XML" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 값 패널의 줄바꿈, 접기, 서식 정리.
- 2026-12-29 작업 1276(`chromite/task-1276-fold-lines`): 줄 수에 따라 접기를 끄던 것(작업 1271)을 없앰. 값 패널의 편집 영역도 `FoldingTextArea`다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 값 패널의 줄바꿈, 접기, 서식 정리.
