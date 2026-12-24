# Swing 개체 탐색기 생산성 (필터, 빠른 거르기, 편집기와 연결, 두 번 클릭, 긴 폴더, 선택하여 복사, 연결 복제, 개체 세부 정보, 기본 스키마)

## 목적

SWT 전수 조사([swt-parity-audit.md](swt-parity-audit.md)) 4순위 B8 묶음이다. 영역 C([swt-parity/C-navigator-tools.md](swt-parity/C-navigator-tools.md))의
#4, #5, #6, #7, #9, #12, #16, #18, #19와 영역 B([swt-parity/B-editors.md](swt-parity/B-editors.md))의 E7을 옮긴다.

| 줄 | 기능 | 화면 |
|---|---|---|
| C-4 | 필터 대화상자: 폴더마다 표시·숨길 이름 마스크 여러 개, 필터 적용 켜기/끄기, 이 폴더만/연결 전체 범위, 연결에 저장, 이름 붙인 저장한 필터(2026-12-15). 선택한 개체로 거르기(숨기기 / 만 표시, 2026-12-15) | 폴더의 "필터"(도구 막대·오른쪽 클릭), 필터 폴더 안 개체의 오른쪽 클릭 "'이름' 숨기기"·"'이름'만 표시" |
| C-5 | 빠른 거르기: 이미 읽은 객체 폴더에서 이름에 글자가 든 객체만 보이기 | 도구 막대 아래 입력란(트리에서 Ctrl+F, Esc로 지움). 빈 칸의 안내 글자는 "찾기(Ctrl+F)" |
| C-6 | 편집기와 연결(Link with Editor): 활성 문서의 객체·연결을 트리에서 고르기 | 도구 막대 토글 단추(연결 고리 아이콘) |
| C-7 | 두 번 클릭 설정: 객체(펼치기 / 편집기 열기 / 데이터 열기), 연결(연결하고 펼치기 / 새 쿼리 창 / 최근 스크립트(2026-12-15) / 연결 편집) | 옵션 > 일반 > 개체 탐색기 |
| C-9 | 긴 폴더 나눠 보이기: 자식이 N개(기본 5000, 최소 100)보다 많으면 N개와 "더 읽기… (전체 중 보인 수)" 행 | 같은 옵션 절, "더 읽기" 행 두 번 클릭·Enter |
| C-12 | 선택하여 복사(이름·정규화된 이름·DDL, 구분자)와 연결 복제 | 오른쪽 클릭 "선택하여 복사", 연결의 "연결 복제" |
| C-16 | 폴더 내용 표(SSMS "개체 탐색기 세부 정보"): 자식 목록을 속성 열로 | 오른쪽 클릭 "개체 세부 정보", F7 |
| B-E7 | 개체 편집기의 목록 탭: 테이블이면 열·제약·외래 키·인덱스·참조·종속성·트리거·파티션 탭, 목록의 오른쪽 클릭 메뉴(2026-12-04) | 객체의 "개체 세부 정보"(F7), 쿼리 창에서 개체 이름 Ctrl+클릭(2026-12-04, [swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md)) |
| B-E3 | 개체 편집기의 DDL 탭(2026-12-04) | 객체의 "개체 세부 정보"(F7) 마지막 탭 "DDL" |
| C-18 | 트리에서 기본 데이터베이스·스키마 지정, 기본값은 굵게 | 데이터베이스·스키마의 "기본값으로 설정" |
| C-19 | Ctrl+9 연결 선택·Ctrl+0 데이터베이스/스키마 선택(걸러 고르는 목록) | 쿼리 메뉴 |

## 구조

| 위치 | 역할 |
|---|---|
| `ObjectExplorerPanel` | 트리 밖 노드의 메뉴·키(`createContextMenu`, `runKey`, `runFor`: 개체 세부 정보 목록이 씀), 메뉴 항목·키(F7, Ctrl+F, Enter), 도구 막대(편집기와 연결 토글), 빠른 거르기 입력란, 두 번 클릭(`openDefault`), 자식 나누기·거르기(`setTreeChildren`, `replaceChildrenPreserving`, `ExplorerNode.allChildren`), "더 읽기" 행(`MoreItem`), `activeDocumentChanged`, 기본 데이터베이스·스키마 굵게, 필터가 걸린 폴더의 "필터됨", 선택한 개체로 거르기(`filterBySelection`), 연결 두 번 클릭의 최근 스크립트(`openRecentScript`) |
| `ObjectFilterDialog`(새 파일) | 필터 대화상자. 모델 `DBSObjectFilter`를 폴더(`DBNDatabaseNode#setNodeFilter`) 또는 연결 전체(`DBPDataSourceContainer#setObjectFilter`의 부모 null)에 저장. 저장한 필터 목록·저장·지우기(`DBPDataSourceRegistry#getSavedFilters`·`updateSavedFilter`·`removeSavedFilter`) |
| `ExplorerPreferences`(새 파일) | 두 번 클릭·긴 폴더·편집기와 연결 설정(SWT와 같은 키 이름) |
| `ObjectDetailsPanel`(새 파일) | 개체 세부 정보 문서 탭(`ToolDocument`): 폴더면 목록 하나, 객체면 속성 탭, 자식 폴더·항목 묶음마다 탭, DDL 탭(`DdlView`). 목록의 메뉴·키(`ListView.showMenu`), 내비게이터 사건으로 목록 다시 읽기, 노드의 갱신 사건마다 머리글·탭 다시 읽기(`showHeader`, `ToolDocument.TAB_PROPERTY`) |
| `CopySpecialDialog`(새 파일) | 선택하여 복사 |
| `DefaultObjectCommands`(새 파일) | 기본값으로 설정(연결 주 세션) |
| `DBNUtils.isDefaultElement`, `DBCExecutionContextDefaults.isDefaultSchemaLoaded`(Oracle·SQL Server·Snowflake 구현) | 기본값 굵게 표시: DB를 읽지 않고 답함("기본값 굵게 표시") |
| `ObjectChooserDialog`(새 파일) | Ctrl+9 / Ctrl+0의 걸러 고르는 목록 |
| `ConnectionCommands.duplicate` | 연결 복제 |
| `ExitTransactionCheck.confirmDefaultChange` | 기본값을 다른 데이터베이스 인스턴스로 옮기기 전 트랜잭션 질문 |
| `MainFrame` | 개체 세부 정보 탭 열기(같은 노드면 열린 탭, 탐색기를 넘김), 활성 문서를 탐색기에 알림, 쿼리 > 연결 선택(Ctrl+9)·데이터베이스/스키마 선택(Ctrl+0), 기본값 변경 뒤 쿼리 창 DB 콤보 다시 읽기, 도구 문서가 알리면 탭의 제목·도구 설명·아이콘 다시 읽기(`updateToolDocumentTab`) |
| `OptionsDialog` | 일반 탭의 개체 탐색기 절 |
| `internal/ObjectExplorerMessages`(+`_ko`, 새 파일) | 화면 문구(`oe_*`). 같은 파일을 고치는 다른 작업과 메시지 파일에서 부딪히지 않게 따로 둠 |
| `icons/ui/*/*/link.svg`, `tools/branding/gen_ui_icons.py` | 편집기와 연결 아이콘(Tabler "link"를 16px 격자에, 생성기로 만듦) |

`CoreMessages`의 `explorer_filter_title`·`explorer_filter_prompt`(한 줄 입력 창)는 쓰지 않게 되어 지웠다.

## SWT에서 옮긴 것 (근거, 커밋 `263b8ddb45`)

- 필터: `EditObjectFilterDialog`(포함·제외 표, 켜기, 전역 필터 링크, 이름 붙인 저장 필터 "Filter template"), `NavigatorHandlerFilterConfig`,
  `NavigatorHandlerFilterExclude/Include`(`NavigatorUtils.filterSelection`: 고른 노드 이름을 부모 폴더 필터에 `addExclude`/`addInclude`, 켜고 저장, 폴더 새로 고침). 모델 `DataSourceDescriptor.getObjectFilter`/`FilterMapping.getFilter`:
  폴더 자신의 필터가 적용 가능하면 그것, 아니면 형식의 전역 필터.
- 빠른 거르기: `NavigatorHandlerFocusFilter`, `DatabaseNavigatorTreeFilter`(연결·컨테이너·객체 종류 거르기).
- 편집기와 연결: `NavigatorHandlerLinkEditor`, 설정 `navigator.sync.editor.datasource`.
- 두 번 클릭: `NavigatorViewBase`의 처리, `NavigatorPreferences.DoubleClickBehavior`(EDIT, CONNECT, SQL_EDITOR, EXPAND, SQL_EDITOR_NEW), 키 `navigator.object.doubleClick`(기본 EDIT)·`navigator.connection.doubleClick`(기본 EXPAND).
  연결의 SQL_EDITOR는 `SQLEditorHandlerOpenEditor.openRecentScript`: 연결의 가장 최근 스크립트를 열고, 없으면 새 스크립트를 만들어 열었다.
- 긴 폴더: `TreeNodeLazyExpander`("More ... (보인 수/전체)"), 키 `navigator.long.list.fetch.size`(기본 5000, 최소 100).
- 선택하여 복사: `NavigatorHandlerCopySpecial`(`CopyMode.ADVANCED`, 정규화된 이름). 연결 복제: `DataSourceDescriptorManager.createNewObject`의 복사(`copyFrom`, 이름은 `DataSourceUtils.generateUniqueDataSourceName`).
- 폴더 내용 표·목록 탭: `FolderEditor`, `ItemListControl`, 개체 편집기의 `ObjectListControl` 탭. 종속성·참조는 드라이버 `plugin.xml`의 가상 폴더(`virtual="true"`, 예: PostgreSQL 테이블의 Dependencies·References, Oracle의 Dependencies).
- 기본값 지정: `NavigatorHandlerSetDefaultObject`(주 문맥과 활성 편집기 문맥의 기본 카탈로그·스키마), 굵게: `DBNUtils.isDefaultElement`.
- Ctrl+9 / Ctrl+0: `SelectActiveDataSourceHandler`·`SelectDataSourceDialog`, `SelectActiveSchemaHandler`.

## 설계 결정과 이유

- **필터 범위를 대화상자 하나에.** SWT는 폴더 필터 대화상자와 전역 필터 대화상자가 따로였다. 범위 선택(이 폴더만 / 연결의 모든 같은 폴더) 하나로 합쳤다.
  전역으로 저장하면 이 폴더 자신의 필터를 지운다. 모델은 폴더 자신의 필터를 먼저 쓰므로 남겨 두면 전역 필터가 이 폴더에 적용되지 않는다.
  전역 필터를 바꾸면 같은 연결에서 읽어 둔 같은 형식의 폴더를 모두 다시 읽는다.
- **선택한 개체로 거르기.** 필터를 걸 수 있는 폴더(필터 명령이 보이는 폴더) 안 개체에서 "'이름' 숨기기"·"'이름'만 표시"(여러 개면 "개체 N개 숨기기"·"선택한 개체 N개만 표시")가
  필터 명령 바로 아래에 보인다. 개체 세부 정보 목록 탭의 행에서도 같다. 숨기기는 이름을 제외 목록에 더하고, 만 표시는 포함 마스크를 고른 이름들로 바꾼다(SWT는 포함 목록에 더했지만,
  "만 표시"라는 이름과 맞게 바꾼다. 제외 마스크는 그대로). 바꾸는 바탕은 지금 그 폴더에 적용되는 필터다(폴더 자신의 것, 없거나 꺼져 있으면 연결 전체의 것):
  다른 개체는 보이던 그대로 남는다. 결과는 필터 대화상자의 "이 폴더만"처럼 폴더 자신의 필터로 저장하고(연결 설정), 폴더를 다시 읽는다. 그래서 연결 전체 필터를 따르던 폴더는
  그 뒤 연결 전체 필터를 바꿔도 따르지 않고, 꺼 둔 폴더 자신의 필터는 새 필터로 바뀐다. 이름은 모델이 필터를 맞춰 보는 이름(오버로드된 루틴은 시그니처, 그 밖에는 객체 이름)이고,
  마스크 규칙을 그대로 따르므로 이름에 든 `_`는 글자 하나와 맞는다(SWT·대화상자와 같음). 서버에는 다시 읽기 말고 아무것도 보내지 않는다.
- **저장한 필터.** 대화상자 맨 위 "저장한 필터:" 목록과 저장·지우기 단추. 이름 붙인 필터는 SWT와 같은 프로젝트 레지스트리 목록(`data-sources.json`의 `saved-filters`)이라
  SWT에서 저장한 것도 보인다. 목록에서 고르면 표시·숨김 마스크를 채우고 OK에 적용한다. 저장은 이름을 묻고 곧바로 레지스트리에 쓴다(같은 이름은 바꿀지 묻고, 지우기도 묻는다. 둘 다 취소가 기본,
  결과 그리드의 저장한 필터와 같은 흐름). 마스크가 없으면 저장 단추가 꺼진다(빈 필터는 저장되지 않음). 적용한 필터는 고른 이름을 지녀 다음에 열 때 그 이름이 골라져 있다(SWT와 같음).
  지우기는 이름 붙인 필터만 지우고, 그것으로 적용한 폴더 필터는 남는다.
- **마스크는 적은 그대로.** 전의 한 줄 입력 창은 `%`가 없으면 앞뒤에 `%`를 붙였다. 여러 마스크에서는 SWT·모델 규칙(와일드카드가 없으면 이름 전체가 같아야 함)대로 저장하고 대화상자에 규칙을 적었다.
  모델 필터는 저장되는 서버 쪽 필터이고, 이름 일부로 빨리 찾는 일은 빠른 거르기가 맡는다.
- **빠른 거르기는 화면에서만.** SWT의 객체 거르기는 서버에서 다시 읽는 경로가 있었다. Swing은 이미 읽은 객체 폴더의 자식만 거른다(DB를 읽지 않고, 저장하지 않음).
  연결·데이터베이스·스키마·폴더는 거르지 않아 어느 폴더든 펼쳐 볼 수 있다. 글자는 이름에 들어 있으면 맞고(대소문자 무시) `*`·`%`는 아무 글자다.
  폴더 개수 글자는 거를 때 "보인 수/전체"다. 빠른 거르기가 숨긴 노드의 트리 노드는 버리지 않아(`ExplorerNode.childNodes`) 다시 보일 때 읽은 자식이 남는다.
  Find Objects·다이어그램에서 고른 노드가 거르기에 가려 있으면 거르기를 지우고 고른다. 편집기와 연결은 거르기를 지우지 않는다.
- **편집기와 연결은 이 창에 연 서버만.** Object Explorer는 SSMS처럼 연 서버만 보인다. 탭을 바꿀 때마다 서버 목록이 늘지 않게, 이 창에 없는 서버의 문서는 선택을 바꾸지 않는다.
  연결되지 않은 연결은 연결하지 않고 연결 노드만 고른다. 객체 노드는 탐색기 모델에 이미 있을 때만 찾는다(`DBNModel#getNodeByObject`, DB를 읽지 않음). 초점은 옮기지 않는다.
  알리는 객체: 쿼리 창은 수정(Modify) 창의 루틴, 아니면 창의 기본 데이터베이스·스키마. 테이블 디자이너는 테이블, 다이어그램은 시작 객체, 개체 세부 정보는 그 노드, 작업 모니터는 연결.
- **두 번 클릭 기본값은 지금 동작(펼치기).** SWT 객체 기본값은 편집기 열기였지만 Swing 트리는 처음부터 SSMS처럼 펼쳤다. 기본값을 바꾸면 손에 익은 동작이 바뀌므로 그대로 두고 설정으로 바꾸게 했다.
  트리 자체의 두 번 클릭 펼치기(`setToggleClickCount(0)`)는 끄고 설정에 따라 펼친다. SQL Server 에이전트·작업 스케줄러 노드의 기본 명령은 전처럼 먼저다.
  편집기 열기 = 디자인(테이블) → 수정(뷰·루틴·트리거·패키지) → 자식이 있으면 개체 세부 정보, 없으면 펼치기. 데이터 열기 = 상위 1000개 행 선택(테이블·뷰), 아니면 펼치기.
  폴더·연결·데이터베이스·스키마는 늘 펼친다(편집기 열기로 스키마 탭이 열리면 트리를 탐색하기 어렵다).
  연결의 "최근 스크립트 열기"는 Recent Scripts 하위 메뉴와 같은 목록(`ScriptFiles.findLinkedScripts`, 연결에 묶은 스크립트를 고친 시각 순)의 맨 위를 그 메뉴처럼 연다
  (파일 > 열기와 같은 길: 이미 열린 창이면 그 창을 보이기만 하고 연결·데이터베이스를 옮기지 않으며, 아니면 묶인 연결로 새 창). 묶인 스크립트가 없으면 "새 쿼리 창 열기"와 같다.
  SWT는 이때 새 스크립트 파일을 만들었지만 Swing의 새 쿼리 창이 같은 자리다.
- **긴 폴더는 트리 행만 나눈다.** 모델은 자식을 한 번에 읽는다(SWT도 같음). 나누는 목적은 수천 행 트리의 느린 그리기와 스크롤을 막는 것이다.
  "더 읽기"는 다음 묶음을 더해 보이고 새로 보인 첫 행을 고른다. 빠른 거르기와 함께 쓰면 거른 뒤의 수로 나눈다. 고르려는 노드가 묶음 뒤에 있으면 그 묶음까지 보인다.
- **선택하여 복사.** 이름 복사(Ctrl+C)와 정규화된 이름 복사(Ctrl+Shift+C)는 이미 있으므로 대화상자는 구분자(줄마다, 쉼표, 쉼표와 줄 바꿈)와 DDL(객체마다 DDL 보기와 같은 CREATE 문, 빈 줄로 나눔)을 더한다.
  DDL이 없는 객체가 섞이면 DDL을 끈다. 마지막 선택은 실행 중에 기억한다.
- **연결 복제는 레지스트리 복사로.** SWT의 `copyFrom`은 연결별 설정 저장소를 복사하지 않는다. `DBPDataSourceRegistry#createDataSource(원본)`(새 ID)은 연결 정보·저장한 자격 증명·네트워크 처리기·필터·연결별 설정·서버 그룹까지 복사한다.
  이름은 SWT처럼 겹치지 않는 이름(`이름 1`)이다. 만든 연결은 이 창에 넣고 고른다(연결하지 않음).
- **개체 세부 정보 = 폴더 내용 표 + 목록 탭.** 이 앱에는 SWT 개체 편집기가 없어 같은 문서가 두 줄(C-16, B-E7)을 맡는다. 탭은 드라이버 모델의 탐색기 구성이 정하므로 DB마다 다르다:
  PostgreSQL 테이블은 Columns·Constraints·Foreign Keys·Indexes·Dependencies·References·Partitions·Triggers 등, Oracle은 Dependencies 포함, SQL Server는 References·Dependencies(테이블·뷰·프로시저·함수, 아래 "SQL Server 종속성").
  열은 `ObjectListTable`과 같은 규칙(`@Property`의 viewable, 숨김 아님, 연결의 속성 필터)이고, 첫 열(노드 글자와 아이콘)과 겹치는 `name` 속성은 뺀다.
  인라인 자식(`inline="true"`: 인덱스·키 열, Oracle 종속성 묶음의 개체)은 그 항목 아래 들여 쓴 행으로 넣는다(SWT 목록도 항목 아래에 보였다). 그런 목록은 정렬하지 않는다.
  값은 작업 스레드에서 읽고, 게으른 속성(값마다 DB 조회)은 두 번째로 읽어 행이 먼저 보인다.
  행을 두 번 누르거나 Enter를 누르면 트리에서 그 노드를 고른다(고칠 수 있는 값의 칸을 두 번 누르면 그 값을 고친다, 아래). 연결 노드의 세부 정보는 연결된 연결에서만 켠다(데이터베이스 목록을 읽으면 연결되므로).
- **머리글과 탭은 노드를 따른다(결함 581).** 머리글(이름·아이콘, 종류·연결)과 문서 탭(제목·도구 설명·아이콘)은 이 노드나 위 노드(스키마, 데이터베이스, 연결)의
  갱신 사건(`DBNEvent` UPDATE)마다 모델에서 다시 읽는다. 개체 탐색기는 행을 그릴 때마다 같은 값을 읽으므로, 열 때 한 번만 읽으면 이름 바꾸기(F2)·연결 끊기와 연결
  (아이콘의 상태 점)·연결 이름 바꾸기 뒤에 탐색기와 어긋난다. 문서 자신의 새로 고침 뒤에도 다시 읽는다. 탭은 문서가 `ToolDocument.TAB_PROPERTY`를 알리면 메인 창이
  다시 읽고, 고정한 탭은 핀을 그대로 둔다. 연결이 닫히면 모델은 그 아래 노드를 버리고 이름도 지우므로, 그런 노드의 문서는 마지막에 보인 머리글과 탭을 두고, 다시 연결하면 새 노드를 따른다(아래).
  사건 리스너는 문서를 닫을 때 뗀다.
- **연결을 다시 열면 문서가 새 노드를 따른다(결함 585).** 연결을 닫으면 모델은 그 아래 노드를 모두 버리고(`DBNDataSource`의 UNLOAD 뒤 `clearNode`,
  자식마다 REMOVE 사건은 없음), 다시 연결하면 같은 객체에 새 노드를 만든다. 개체 탐색기는 연결을 접고 다시 펼칠 때 새 노드를 읽지만, 문서는 연 노드를
  들고 있어 버려진 노드에 F2·새로 고침을 했다(F2는 아무것도 하지 않고, 새로 고침은 연결의 목록을 보였다). 그래서 문서는 노드의 자리 — 연결 ID와 연결
  노드 아래부터 그 노드까지의 노드 ID(`DBNNode.getNodeId`) — 를 들고 있다.
  - 연결이 닫히면(연결 노드의 UNLOAD) 목록·속성·DDL 탭을 내리고 "pg에 연결되어 있지 않습니다." 꼴의 글을 보이며, 새로 고침·디자인 단추를 끈다.
    버려진 노드로는 아무것도 하지 않는다. 머리글과 탭은 마지막 것을 둔다.
  - 연결이 열리면(연결 노드의 LOAD·AFTER_LOAD 갱신) 작업 스레드에서 연결 노드부터 그 자리를 한 단계씩 따라가 노드 ID가 같은 자식을 찾고, 찾은 새 노드로
    머리글·탭·목록을 다시 만든다. 이름이 아니라 자리 전체로 찾으므로 다른 스키마·데이터베이스의 같은 이름 객체를 고르지 않는다. 노드 ID에는 객체 번호
    (PostgreSQL OID, SQL Server object_id)가 들어 있어, 지우고 같은 이름으로 다시 만든 객체도 다른 객체로 본다. 연결이 닫혀 있으면 따라가지 않는다
    (연결 노드의 자식을 읽으면 연결하므로).
  - 그 자리에 노드가 없으면(연결이 닫힌 사이에 지운 객체) 문서는 열린 채 "pg에 t_drop이(가) 더 이상 없습니다." 꼴로 보인다. 연결된 채 노드가 버려진 때
    (지운 뒤 폴더 새로 고침)도 같은 길로 다시 찾는다.
  - 한 연결의 문서들은 연결이 열리면 한꺼번에 찾는다. 같은 노드의 자식을 동시에 읽어도 모델은 먼저 끝난 읽기의 목록 하나를 모두에게 주므로
    ([navigator-children-read.md](navigator-children-read.md)), 문서마다 탐색기와 같은 노드를 받는다.
  - 이름을 바꾸면 노드 ID도 바뀌므로 노드나 그 위 노드의 갱신 사건마다 자리를 다시 읽는다. 연결 노드 자신의 문서도 같은 길을 탄다(연결 시각 등 속성이
    연결 상태에 따라 바뀜, [swing-object-properties.md](swing-object-properties.md) "연결 상태와 속성").
  - 스크립트로 바꾼 이름은 탐색기를 새로 고칠 때 모델에 들어온다. 그때 모델은 옛 노드를 버리고 새 이름의 노드를 새로 만들어 노드 ID가 다르므로, 그 단계에서
    노드 ID가 같은 자식이 없으면 객체 번호(PostgreSQL OID, SQL Server object_id)가 같은 같은 종류의 자식을 고른다(결함 595). 번호가 없는 드라이버의
    객체는 이름이 바뀌면 찾지 못하고 "더 이상 없습니다"를 보인다.
  - 자리 기억, 풀기, 다시 찾기, 없어진 객체 판단은 `DocumentNodeBinding` 하나에 있고, 테이블 디자이너와 ER 다이어그램도 같은 코드로 따른다(결함 592,
    [swing-table-designer.md](swing-table-designer.md)·[swing-erd.md](swing-erd.md) "연결을 끊었다 다시 연결하면"). 문서마다 내비게이터 리스너는
    그 바인딩의 것 하나이고, 바인딩이 사건을 먼저 처리한(풀기·다시 찾기·자리 다시 읽기) 뒤 문서에 넘긴다. 문서가 따로 들으면 리스너 순서에 따라
    버려진 노드로 목록·DDL을 다시 읽을 수 있다. 다른 노드 문서는 연결 닫힘에 반응하지 않는다: 수정으로 연 쿼리 창은 실행 뒤
    버려진 노드를 새로 고치지 않으며, 활동 모니터는 "연결되어 있지 않음"을 보인다. 개체 세부 정보는 마지막 것처럼 보이되 같은 객체로 다시 붙는다.
- **목록 칸 편집과 디자인 단추(2026-12-09, 앱 변경 #310).** 사용자 결정(2026-12-09, "B+A"): 12-04의 "목록 안 편집 없음"을 바꿔 목록 탭의 칸을 그 자리에서 고치고,
  테이블 문서의 도구 막대에 개체 탐색기의 "디자인"을 둔다. 규칙은 "칸은 그 행 객체의 속성 탭에서 같은 속성을 고칠 수 있을 때만 고칠 수 있고, 고치면 속성 탭에서
  고친 것과 똑같다"이다. 자세한 설계는 [swing-object-properties.md](swing-object-properties.md) "목록 탭의 칸 편집", 디자인 단추는
  [swing-table-designer.md](swing-table-designer.md) "구조"의 진입점에 있다.
- **DDL 탭(2026-12-04, 앱 변경 #249).** 사용자 결정(2026-12-04): upstream 개체 편집기와 견주어 "DDL 탭과 메뉴만" 더한다(데이터 탭·ER 탭·목록 안 편집·저장 흐름은 없음;
  목록 안 편집은 2026-12-09 앱 변경 #310에서 더함).
  DDL 보기로 DDL을 볼 수 있는 객체(`ObjectScripts.canScriptCreate`, 폴더 아님)는 마지막 탭이 "DDL"이다. 새 생성기를 쓰지 않고 DDL 보기와 같은
  `ObjectScripts.generateCreate`와 `DdlViewerPanel`(Oracle 테이블·뷰의 DDL 형식 콤보 포함, `ObjectExplorerPanel.createDdlFormats`)을 쓴다. 그래서 글이 같고
  SQL Server는 `USE`/`GO`로 시작한다. 처음 볼 때 작업 스레드에서 읽고, 문서를 닫거나 새로 고치면 읽기를 취소하며, 새로 고침이 다시 읽는다. 객체 자신의 이름을
  바꾸면 탭을 다시 만들고, 위·아래 노드(스키마, 테이블, 제약, 인덱스 등)의 사건이면 DDL 탭만 다시 읽는다(트리거·인덱스의 `ON 테이블`, 루틴의 스키마, 테이블 DDL 안의
  제약·인덱스·트리거처럼 DDL이 그 이름을 쓴다. 그때 보이지 않던 탭은 다시 보일 때, [postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md)). 오류는 탭 가운데에
  DDL 보기 오류 창처럼 첫 줄(권한이 없으면 "권한이 없어 개체 정의를 읽을 수 없습니다", 아니면 "스크립트를 생성할 수 없습니다")과 그 아래 서버의 글(오류 번호·SQLSTATE
  포함)로 보인다. 탭 자리의 안내(읽는 중, 항목 없음, 오류)는 줄을 바꾸는 `WrappingNote`라 탭보다 넓은 오류도 잘리지 않는다
  ([table-ddl-read-errors.md](table-ddl-read-errors.md) "DDL을 보이는 곳의 오류").
  DDL이 없는 객체(탐색기에 DDL 보기가 없는 것)는 탭이 없다. 탭 이름은 `oe_details_ddl`("DDL", 두 언어 같음).
- **DDL 탭의 쿼리 창에서 열기(2026-12-25, 작업 705).** 사용자 결정(2026-12-22). 탭의 도구 막대(속성 탭처럼 탭 맨 위)에 아이콘과 글자가 있는 단추 하나를 둔다.
  탭에 지금 보이는 글을 새 쿼리 창에 열기만 하고 실행하지 않는다. DDL을 다시 만들지 않고 보이는 글을 넘기므로 고른 Oracle DDL 형식도 그대로다.
  창은 스크립팅 ▸ CREATE 대상 ▸ 새 쿼리 편집기 창과 같은 길(`ObjectExplorerPanel.openCreateScript`)로 연다: 창 자신의 세션이 개체의 DB/스키마에서 열리고,
  `USE`로 시작하는 SQL Server 글은 주 세션을 함께 쓰는 창에서도 그 세션을 옮기지 않고 자기 세션에서 돈다([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)
  "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창"). 단추는 글이 보일 때만 켜진다: 읽는 중, 읽기 오류, 새로 고침 중에는 꺼지고, 연결이 닫히거나 노드가 버려지면
  탭이 내려간다. DDL 보기 탭과 함께 쓰는 `DdlViewerPanel`이 아니라 `DdlView`에 둔 것은 읽는 중과 오류에도 단추가 꺼진 채 자리를 지키게 하고, DDL 보기는
  바꾸지 않기 위해서다(결정은 DDL 탭에 관한 것이다).
- **목록 탭의 메뉴(2026-12-04, 앱 변경 #249).** 행을 오른쪽 클릭하면 개체 탐색기가 그 노드에 보이는 메뉴, 빈 곳이면 그 탭 폴더의 메뉴(새 열 등)가 뜬다.
  메뉴를 따로 만들지 않고 탐색기가 그 노드들에 맞춰 정한 트리 메뉴를 복사해 준다(`ObjectExplorerPanel.createContextMenu`). 항목을 누르면 트리 메뉴의 같은 명령이
  그 노드들에 대해 돈다(`runFor`: 메뉴를 만들 때와 명령이 도는 동안만 트리 선택 대신 그 노드들). 그래서 보이는 항목·켜짐·여러 개 선택 규칙·삭제 확인·스크립트
  미리 보기·열린 트랜잭션 질문·연 쿼리 창의 세션이 트리와 같고, 트리의 선택·속성 창·도구 막대는 바뀌지 않는다.
  다른 길을 쓰지 않은 이유: 노드를 트리에서 고른 뒤 트리 메뉴를 띄우면 트리가 그 노드를 아직 읽지 않았거나 필터로 숨겼을 때 고를 수 없고 트리 선택과 속성 창이 바뀐다.
  메뉴가 닫힌 뒤에도 바꾼 선택을 두면 그동안 탐색기 도구 막대(연결 끊기 등)와 주 창 명령이 다른 노드에 닿는다. 따로 만든 메뉴는 탐색기 메뉴가 바뀔 때마다 어긋난다.
  그 노드들의 새로 고침·필터는 트리 노드 대신 내비게이터에서 노드를 다시 읽는다(트리가 그 노드를 읽었으면 트리의 새로 고침과 같음).
  메뉴 키·Shift+F10은 고른 첫 행 아래에서 메뉴를 연다. F2·Delete는 트리가 그 키에 묶은 명령(이름 바꾸기·삭제)을 부른다(`runKey`). 메뉴에는 이 두 키만 보인다:
  트리의 다른 키(F5·F7·Ctrl+C)는 목록에서 다른 일을 하거나 아무 일도 하지 않는다. 행은 여러 개 고를 수 있다(전에는 하나).
  폴더 없이 묶인 항목 탭(루틴 매개 변수 등)의 빈 곳에는 메뉴가 없다: 그 자리의 폴더가 없고, 객체 자신의 메뉴(삭제 등)를 빈 곳에 두면 잘못 누르기 쉽다.
- **명령 뒤 목록(2026-12-04).** 문서는 개체 탐색기처럼 내비게이터 사건을 받는다. 사건의 노드가 목록의 폴더·행이거나 폴더의 새 자식이면 그 목록을 모델에서
  다시 읽고(DB를 다시 읽지 않음), 그 객체 자신이나 바로 아래 자식이면 탭을 다시 만든다. 이 문서의 새로 고침이 낸 사건과 연결 끊기·잠금 사건은 뺀다.
  그래서 메뉴로 지우거나 이름을 바꾼 행, 다른 곳(탐색기, 디자이너, 쿼리 창의 DDL 뒤 새로 고침)에서 바뀐 객체가 목록에 반영된다.
- **기본값으로 설정은 주 세션만.** Swing 쿼리 창은 대개 자기 세션을 가지며(쿼리 창마다 별도 연결) 창의 DB 콤보와 Ctrl+0이 그 세션을 바꾼다.
  그래서 이 명령은 SWT와 달리 활성 편집기 문맥은 바꾸지 않고 주 세션만 바꾼다. 주 세션을 같이 쓰는 쿼리 창과 새로 여는 쿼리 창(주 세션의 기본값을 복사)이 따른다. 바꾼 뒤 그 연결의 쿼리 창 DB 콤보를 다시 읽는다.
- **기본값 굵게 표시(2026-11-22, 앱 변경 #164).** 트리는 줄을 그릴 때마다(이벤트 스레드) `DBNUtils.isDefaultElement`로 그 데이터베이스·스키마가
  주 세션의 기본값인지 묻는다. **그리기는 DB를 읽지 않는다.** 전에는 Oracle(`OracleExecutionContext.getDefaultSchema` → 스키마 목록)과
  SQL Server·Snowflake(기본 데이터베이스의 스키마 목록)가 목록이 비어 있으면 그 자리에서 서버에서 읽었다. 목록은 연결 Refresh(`OracleDataSource.refreshObject`가
  먼저 비우고 `initialize` 뒤에 다시 읽음)와 쿼리 창의 DDL 뒤 새로 고침(`SqlMetadataRefresh`가 탐색기 노드를 둔 채 모델을 새로 고침) 동안 비어 있다.
  그 사이에 트리가 다시 그려지면 이벤트 스레드가 메타데이터 연결을 기다렸다. 연결이 바쁘면 창 전체(모든 취소 단추 포함)가 그동안 멈추고(시험: 메타데이터
  연결을 서버 쪽 sleep으로 붙잡고 Oracle 연결을 모델에서 새로 고침 → 이벤트 스레드 18 085 ms 멈춤, SQL Server 데이터베이스 노드 Refresh → 6 510 ms),
  무효화(`InvalidateJob`)와 겹치면 잠금 순서가 엇갈려 영영 멈췄다(#162 중에 본 교착을 지연 프록시로 그대로 재현: 이벤트 스레드는 `SchemaCache`
  모니터를 쥐고 인스턴스의 배타 잠금을 기다림, 무효화 스레드는 배타 잠금을 쥐고 `initializeContextState`에서 `SchemaCache`를 기다림).
  이제 `DBCExecutionContextDefaults.isDefaultSchemaLoaded`(읽지 않고 답할 수 있는지)가 거짓이면 기본 스키마를 묻지 않고 그 줄을 보통 글꼴로 그린다.
  기본 카탈로그(데이터베이스)는 모든 공급자가 메모리에서 답하므로 그대로 비교한다. 목록을 다시 읽으면 탐색기가 그 가지를 다시 그리며(새로 고침 끝, 펼치기)
  굵게 돌아온다. 따로 읽는 작업은 두지 않았다: 목록은 새로 고침 자신이 곧 다시 읽고, 무효화 중에 다른 스레드가 같은 목록을 읽으면 같은 교착에 끼기 때문이다.
  공급자별: Oracle은 데이터 소스의 스키마 목록, SQL Server·Snowflake는 기본 데이터베이스의 스키마 목록을 읽었는지 본다. PostgreSQL·MySQL/MariaDB·Generic
  (Altibase 계열, SQLite)·DB2·Exasol·Dameng 등은 원래 메모리에서만 찾아 바뀌지 않는다. "기본값으로 설정" 메뉴의 켜기(`DefaultObjectCommands.canSetDefault`)도
  같은 질문을 써서, 목록을 읽기 전 잠깐은 지금 기본값에서도 켜져 있을 수 있다(고르면 같은 값을 다시 설정할 뿐).
- **트랜잭션(사용자 규칙).** 같은 인스턴스 안의 스키마·카탈로그 바꾸기(PostgreSQL `SET search_path`, Oracle `ALTER SESSION SET CURRENT_SCHEMA`, SQL Server `USE`)는 열린 트랜잭션을 끝내지 않는다.
  다른 데이터베이스 인스턴스로 옮기면(PostgreSQL 데이터베이스) 주 세션이 다른 서버 세션이 되어 열린 트랜잭션이 보이지 않게 남는다. 그때만 커밋 / 롤백 / 취소를 묻는다(쿼리 창 DB 콤보의 판단과 같음).
  Ctrl+0은 쿼리 창의 콤보를 지나므로 그 창의 기존 질문(자기 세션을 다른 인스턴스로 다시 연결할 때)을 그대로 쓴다.
- **Ctrl+9 / Ctrl+0은 걸러 고르는 목록.** 콤보보다 긴 목록을 키보드로 빨리 고르게 한다. 고른 값은 활성 쿼리 창의 콤보에 넣어 그 창의 기존 경로(세션 질문, 기본값 바꾸기)를 지난다.
  2026-11-12부터 Ctrl+9는 서버가 없는 쿼리 창의 서버를 한 번 고를 때만 쓴다. 서버가 있는 창에서는 아무것도 바꾸지 않고 상태 줄에 바꾸는 방법(연결 변경)을 알린다
  (앱 변경 #69·#73, [swing-frontend.md](swing-frontend.md) "쿼리 창은 한 서버의 창", "쿼리 창의 연결 변경"). 열린 창의 서버는 Query > Change Connection…(단축키 없음)이 바꾼다.
  쿼리 창이 없거나 DB를 바꿀 수 없으면(연결 안 됨, 실행 중, 지원 안 함) 이유를 알린다.

## upstream 대비 변경점

- SWT 번들(`ui.navigator`)은 지웠으므로 위 기능은 Swing에 새로 만든 것이다. 모델 코드는 고치지 않았다.
- 설정 키 이름은 SWT와 같지만 저장소는 Swing 번들 설정이다(SWT 값은 지운 번들에 있었음).
- 연결 복제는 SWT보다 연결별 설정을 더 복사한다. 기본값으로 설정은 활성 편집기 문맥을 바꾸지 않는다. 두 번 클릭 기본값은 펼치기다.

## 확인 (2026-11-08)

`-Pproduct-chromite-swing` 빌드를 작업 공간·데이터 폴더를 scratch에 둔 앱 하나로 띄우고, 같은 프로세스 안의 스크립트(OS 입력 없음)로 눌러 확인했다.
Docker 테스트 DB에 만든 자기 객체만 썼다(PostgreSQL 스키마 `p4_explorer`·테이블 152개·데이터베이스 `chr_p4_explorer`, SQL Server 데이터베이스 `chr_p4_explorer`,
Oracle 스키마 `CHR_P4_EXPLORER`). 끝난 뒤 모두 지웠다. 한국어(OS 언어)로 모두, 영어(`-nl en`)로 메뉴·옵션·대화상자·세부 정보 탭 이름을 보았다.

- 긴 폴더: 한 번에 100개로 두면 테이블 152개 폴더가 `bulk_001`…`bulk_100`과 "더 읽기… (152개 중 100개 표시)", 두 번 클릭하면 나머지가 보이고 `bulk_101`이 골라진다.
  Oracle 스키마 47개는 한 묶음이다.
- 빠른 거르기: `PAR` → 데이터베이스 목록·스키마는 그대로, 테이블 폴더는 `parent_t`만, 개수 `1/152`. Esc → 152개와 펼친 상태가 돌아온다.
  처음 만든 판은 데이터베이스 폴더의 데이터베이스까지 걸렀다(`데이터베이스 [0/1]`). 연결·데이터베이스·스키마·폴더는 거르지 않게 고쳤다.
- 필터 대화상자: 표시 `bulk_14%`·`parent_t`, 숨김 `bulk_145` → `테이블 [10 · 필터됨]`, `data-sources.json`에 `"include": ["bulk_14%","parent_t"]`, `"exclude": ["bulk_145"]`.
  범위를 "연결의 모든 테이블 폴더"로 `parent%` → 폴더 자신의 필터가 지워지고 형식의 전역 필터로 저장, `테이블 [1 · 필터됨]`. 필터 제거 → 152개, 설정 파일에서 사라짐.
- 개체 세부 정보(F7): PostgreSQL `parent_t` → 탭 열·제약 조건·외래 키·인덱스·종속성·참조·파티션·트리거·규칙·정책. 종속성 탭에 `child_t_parent_id_fkey`·`parent_t_pkey`·뷰 규칙,
  참조 탭에 `child_t.child_t_parent_id_fkey`(참조 제약 `parent_t_pkey`). SQL Server `parent_t` → 참조 탭에 `child_t`의 외래 키. Oracle `P4X_PARENT` → 종속성 탭에
  "종속성"·"종속 개체"와 그 아래 들여 쓴 `P4X_V | VIEW | CHR_P4_EXPLORER | HARD`(인라인 자식을 넣기 전에는 묶음 두 줄만 보였다), 인덱스 탭에 인덱스와 그 열.
- 편집기와 연결: 켜고 Oracle 쿼리 창 → `Oracle 테스트` 노드, 세부 정보 탭 → `parent_t`, SQL Server 쿼리 창 → `master`. 초점은 편집기에 남는다.
- 두 번 클릭: 데이터 열기 → 상위 1000개 행 쿼리 창, 연결 = 새 쿼리 창 → 새 창, 편집기 열기 → 테이블은 디자이너 탭, 뷰는 수정 스크립트 창. 다시 펼치기로 되돌림.
- 선택하여 복사: 이름 → `parent_t`, DDL → `CREATE TABLE p4_explorer.parent_t (…)`.
- 연결 복제: `PostgreSQL 테스트 (1)`이 저장되고, 펼치면 비밀번호를 묻지 않고 연결된다(자격 증명 복사). 확인한 뒤 지웠다.
- 기본값으로 설정: SQL Server `chr_p4_explorer` → 굵게, `master`는 보통 글꼴. PostgreSQL(모든 데이터베이스 표시, 수동 커밋, 쿼리 창이 주 세션을 같이 씀)에서
  `INSERT` 뒤 데이터베이스 `chr_p4_explorer`를 기본값으로 → "커밋하지 않은 트랜잭션" 질문(커밋 / 롤백 / 취소, 취소가 기본). 취소 → `postgres`가 그대로 굵게.
  롤백 → 기본값이 바뀌고 행이 남지 않음(`count = 0`). 같은 인스턴스의 스키마 `p4_explorer`를 기본값으로 → 질문 없이 바뀌고 서버의 세션은 계속 `idle in transaction`(트랜잭션이 끝나지 않음),
  쿼리 > 롤백으로 끝냄.
- Ctrl+9 / Ctrl+0: 편집기에서 Ctrl+0 → 목록에서 `p4_ex` → `chr_p4_explorer` → 창의 DB 콤보가 바뀜. Ctrl+9 → `postgre` → 창의 연결이 PostgreSQL로 바뀜.

## 확인 (2026-12-04, 앱 변경 #249)

`-Pproduct-chromite-swing` 빌드를 scratch 작업 공간·설정·데이터 폴더의 앱 하나로 띄우고(한국어, 150%), 같은 프로세스 안의 스크립트로 Swing 객체를 눌러 확인했다(OS 입력 없음).
테스트 VM의 자기 객체만 썼다: SQL Server 데이터베이스 `chr_249`, PostgreSQL 스키마 `chr_249`, MariaDB 데이터베이스 `chr_249`, Oracle 스키마 전용 사용자 `CHR_249`
(`NO AUTHENTICATION`)에 테이블 `chr_249_t`(기본 키 `chr_249_pk`, 인덱스 `chr_249_ix`)·뷰·프로시저(PostgreSQL은 함수)·시퀀스. 끝난 뒤 모두 지웠다.

- 전: 테이블의 탭에 DDL이 없고(SQL Server `[속성, 열, 고유 키, 제약 조건, 외래 키, 인덱스, 참조, 트리거, 확장 속성]`), 열 행·빈 곳 오른쪽 클릭에 메뉴가 없고,
  Shift+F10·Delete 바인딩이 없고 F2는 표의 `startEditing`이었다. 선택은 한 행만.
- DDL 탭: 네 DB의 테이블·뷰·프로시저/함수·시퀀스 16개 중 탭이 있는 15개에서 탭 글이 DDL 보기 문서 글과 바이트까지 같았다(SQL Server 테이블은 `USE chr_249`/`GO`로 시작).
  SQL Server 시퀀스는 그때 DDL 보기가 해당하지 않아 탭도 없었다(결함 560부터는 둘 다 있다). 폴더(테이블 폴더)에는 탭이 없고, 스키마(SQL Server `dbo`, Oracle `CHR_249`)에는 DDL 보기처럼 있다.
  Oracle 테이블은 DDL 형식 콤보가 보인다. PostgreSQL 테이블에 밖에서 열을 더하고 새로 고치면 DDL 탭이 그 열을 담아 다시 읽힌다.
- 메뉴: 네 DB의 열·인덱스 행(PostgreSQL·Oracle은 제약 조건 행도)과 열 탭 빈 곳에서, 문서의 메뉴 항목·순서·켜짐이 같은 노드를 트리에서 골랐을 때의 트리 메뉴와 같았다(키 표시만 F2·Delete).
  MariaDB 열 두 개를 함께 고른 메뉴도 트리에서 둘을 고른 메뉴와 같았다(SQL 생성·이름 복사·삭제 등). 빈 곳 메뉴는 "새 열"·"필터"를 보이고 "새 열"은 테이블 디자이너를 연다.
  메뉴 키·Shift+F10은 고른 행에서 메뉴를 연다.
- 명령: 열의 "개체 세부 정보"는 열의 세부 정보를 열고, 인덱스의 "스크립팅 ▸ CREATE 대상 ▸ 새 쿼리 편집기 창"은 `chr_249`에서 도는 자기 세션 쿼리 창을 연다.
  이름 바꾸기(메뉴, F2)는 입력 → 미리 보기 → 실행 뒤 행 이름이 바뀌고, 삭제(메뉴, Delete)는 확인 → 미리 보기에서 취소하면 그대로, 실행하면 행이 빠진다
  (SQL Server 열, PostgreSQL 인덱스, Oracle 열; Oracle 미리 보기에는 DDL이 바로 커밋된다는 줄). 각 결과는 카탈로그 조회로 확인했고, SQL Server·PostgreSQL에서 조회한 열린 트랜잭션은 0이었다.

## 확인 (2026-12-15, 앱 변경 369)

`-Pproduct-chromite-swing` 빌드를 scratch 작업 공간·설정·데이터 폴더의 앱 하나로 띄우고(150%, 영어 밝은·어두운 테마, 한국어 어두운 테마), 같은 프로세스 안의 스크립트로 Swing 객체를 눌러 확인했다(OS 입력 없음).
scratch SQLite 파일(테이블 `apple`·`banana`·`cherry`·`date_1`·`dateX1`)과 테스트 서버 PostgreSQL의 자기 스키마 `chr_369`(테이블 `alpha`·`beta`·`gamma`·`delta_x`·`deltayx`, 뷰, 오버로드 함수 `f(int)`·`f(text)`)를 썼고, 스키마는 끝난 뒤 지웠다.

- 메뉴: 테이블 하나를 고르면 "Filter…" 자리 아래에 `Hide 'banana'`·`Show Only 'banana'`(한국어 `'cherry' 숨기기`·`'cherry'만 표시`), 둘이면 `Hide 2 Objects`·`Show Only the 2 Selected Objects`(`개체 2개 숨기기`·`선택한 개체 2개만 표시`)가 보인다.
  폴더와 연결 노드에는 없다.
- Hide는 폴더의 제외 목록에 이름을 더하고, Show Only는 포함 목록을 고른 이름으로 바꾸며 제외 목록은 그대로 둔다. 폴더는 Filter 대화상자의 확인처럼 다시 읽힌다.
  PostgreSQL에서 연결 전체 필터(제외 `gamma`) 위에 `delta_x`를 숨기면 폴더 필터가 `exclude=[gamma, delta_x]`가 되고 전체 필터는 그대로다. 함수 `f(int4)`를 숨기면 `f(text)`만 남는다.
- 이름은 이스케이프하지 않는다(SWT와 같음): `date_1`을 숨기면 `_`가 한 글자와 맞아 `dateX1`도 숨고, `delta_x`를 숨기면 `deltayx`도 숨는다.
- 저장한 필터: Save…(저장)는 이름을 묻고 목록에 더하며, 같은 이름이면 바꿀지 묻는다(Cancel 기본). 목록에서 고르면 두 마스크 칸만 바뀐다. Delete(지우기)는 묻고 지운다(Cancel 기본).
  확인하면 적용한 필터에 이름이 남는다. `data-sources.json`의 `saved-filters`에 바로 쓰이고, 앱을 다시 띄워도 목록과 폴더 필터가 그대로다.
- 두 번 클릭 "Open the recent script (else a new query window)"(`최근 스크립트 열기(없으면 새 쿼리 창)`): 스크립트가 없는 SQLite는 새 쿼리 창을 열고,
  PostgreSQL은 연결된 두 스크립트 중 새 것을 연다. 그 창을 스키마 `chr_369`로 옮긴 뒤 다시 두 번 클릭해도 창 하나가 그 스키마에 그대로 있다.
  다른 선택(새 쿼리 창, 연결하고 확장, 연결 편집)도 전과 같다.
- 이웃: Filter 대화상자의 확인·필터 제거·연결 전체 범위, 빠른 거르기 입력란(`alp`), 같은 스키마의 Views 폴더는 전과 같다. 두 번째 연결(psql)로 본 서버 객체는 바뀌지 않았다.

## SQL Server 종속성 (2026-12-15, 앱 변경 400 P16)

SWT 기준 트리(`263b8ddb45`)에도 SQL Server 종속성 탭은 없었다(`ext.mssql`에 종속성 모델이 없고 `ext.mssql.ui` 편집기는 소스 보기와 세션 관리자뿐).
PostgreSQL·Oracle과 같은 자리(탐색기의 가상 폴더 → 개체 세부 정보의 탭)에 Oracle 모양으로 더했다. UI 코드는 바꾸지 않았다: 개체 세부 정보는 자식 폴더마다 탭을 만들고, 인라인 자식은 들여 쓴 행으로 넣는다.

- 폴더: 테이블·뷰·프로시저·함수 아래 "Dependencies"(한국어 "종속성"). 그 안에 두 묶음 "Depends On"(이 개체가 쓰는 개체, "이 개체가 쓰는 개체")과
  "Dependents"(이 개체를 쓰는 개체, "이 개체를 쓰는 개체"), 묶음 아래에 개체가 인라인 자식으로 온다.
- 모델: `SQLServerDependencyGroup`(묶음, 소유 개체와 방향), `SQLServerDependency`(행: 이름·개체 유형·스키마·DB·개체 링크). 둘 다 `ext.mssql`.
  `sys.sql_expression_dependencies`를 개체의 DB의 `sys.objects`·`sys.schemas`와 이어 읽는다(`referencing_class = 1`, 개체 단위).
  쓰는 쪽은 `referenced_id`가 이 개체인 행, 쓰이는 쪽은 `referencing_id`가 이 개체인 행이다. 다른 DB를 가리키는 이름은 DB 칸이 차고 링크가 없다.
- 개체 유형은 `SQLServerObjectType`의 이름("Table", "View", "SQL Stored Procedure" 등)이고, 그 열거형에 없는 유형(시퀀스 등)은 서버의 `type_desc`(`SEQUENCE_OBJECT`)다.
  링크(Object 칸)는 그 열거형이 찾을 수 있는 개체(테이블·뷰·루틴·동의어)만이다.
- 행의 고유 이름(트리 노드 ID)은 DB·스키마·이름 중 있는 부분을 점으로 이은 것이다(`chr_400b.dbo.t`, `dbo.t`, 스키마 없이 확인되지 않은 이름은 `t`).
  같은 개체를 `dbo.t`와 `t`로 쓰면 서버가 찾은 스키마로 채워 한 행이 된다. 같은 DB의 개체를 세 부분 이름(`DB.dbo.t`)으로도 쓰면 카탈로그가 다른 행으로 적으므로
  고유 이름이 다른 두 행(`dbo.t`, `DB.dbo.t`)으로 보인다. 같은 고유 이름의 두 행은 형식만 다른 행이어야 하는데 한 모듈 안에서는 생기지 않는다.

### 확인 (2026-12-15, 이 브랜치 빌드, scratch 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·한국어)

SQL Server 2022 시험 서버의 scratch DB `chr_400`에 테이블 `chr_400_t`, 그 테이블을 쓰는 뷰 `chr_400_v`와 함수 `chr_400_f`, 뷰와 시퀀스 `chr_400_s`를 쓰는 프로시저 `chr_400_p`를 만들고
둘째 연결(`sqlcmd`)로 `sys.sql_expression_dependencies`를 읽어 비교했다. DB는 끝난 뒤 지웠다.

| 개체 | 쓰는 개체(Depends On) | 쓰는 쪽(Dependents) | 카탈로그 |
|---|---|---|---|
| 테이블 `chr_400_t` | 없음 | `chr_400_f`(SQL scalar function), `chr_400_v`(View) | 같음 |
| 뷰 `chr_400_v` | `chr_400_t`(Table) | `chr_400_p`(SQL Stored Procedure) | 같음 |
| 프로시저 `chr_400_p` | `chr_400_s`(SEQUENCE_OBJECT, 링크 없음), `chr_400_v`(View) | 없음 | 같음 |
| 함수 `chr_400_f` | `chr_400_t`(Table) | 없음 | 같음 |

개체 세부 정보의 탭: 테이블 `[Properties] [Columns] [Unique Keys] [Check constraints] [Foreign Keys] [Indexes] [References] [Dependencies] [Triggers] [Extended Properties] [DDL]`,
프로시저 `[Properties] [Dependencies] [DDL]`. 링크 칸의 테이블·뷰·루틴은 개체다.
한국어: 탭 "종속성", 묶음 "이 개체가 쓰는 개체"·"이 개체를 쓰는 개체", 열 이름·개체 유형·스키마·데이터베이스·개체, 행은 영어와 같다.

고유 이름(검토 뒤): 프로시저가 `chr_400_missing`, `dbo.chr_400_t`와 `chr_400_t`, `chr_400.dbo.chr_400_t`, 다른 DB의 `chr_400b.dbo.chr_400_t`를 쓰면
카탈로그 5행이 Depends On 4행이 되고, 노드 ID는 `chr_400_missing`, `dbo.chr_400_t`, `chr_400.dbo.chr_400_t`, `chr_400b.dbo.chr_400_t`다(전에는 `null.null.chr_400_missing` 꼴). 연결 새로 고침 뒤에도 4행이다.

## 확인 (2026-12-20, 결함 581)

이 브랜치 빌드, scratch 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, PostgreSQL 17·SQL Server 2022, scratch 객체 `chr_581`(끝에 지움).

- 고치기 전: 테이블·뷰의 개체 세부 정보를 연 채 F2로 이름을 바꾸면 탐색기 행은 새 이름인데 머리글·탭 제목·도구 설명은 옛 이름이었다. 연결 노드의 문서는 연결을 끊어도
  머리글·탭 아이콘에 연결됨 점이 남았다.
- 고친 뒤: PostgreSQL·SQL Server의 테이블과 뷰를 F2로 바꾸고 되돌리면 머리글·탭 제목·도구 설명이 그때마다 탐색기 행과 같다. F5(새로 고침) 뒤에도 같다.
  고정한 탭은 핀이 남는다. 연결 노드의 문서는 끊기·연결 때마다 아이콘이 탐색기 행과 같고, 연결 이름을 바꾸면 뷰 문서의 종류·연결 줄과 도구 설명, 연결 문서의 제목이 따른다.
  연결을 다시 연 뒤 버려진 노드의 문서는 마지막 머리글을 둔다(`[NULL]`로 바뀌지 않음). 문서를 닫으면 내비게이터 리스너가 하나 줄고, 닫은 뒤 다시 이름을 바꿔도 로그에 예외가 없다.

## 확인 (2026-12-20, 결함 585)

이 브랜치 빌드, scratch 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, PostgreSQL 17·SQL Server 2022, scratch 객체 `chr_585`(끝에 지움).
테이블·뷰·스키마·폴더(PostgreSQL Tables)·연결 노드의 문서와, 연결이 닫힌 사이에 다른 연결로 지운 테이블의 문서를 열고 끊었다 다시 연결했다.

- 고치기 전: 끊은 뒤에도 문서는 버려진 노드(`isDisposed`)로 모든 탭을 보였고 새로 고침이 켜져 있었다. 다시 연결한 뒤에도 같은 버려진 노드였고(탐색기의 새 노드와
  다름), 테이블 문서에서 새로 고침을 누르면 연결의 탭(Databases, Administer, System Info)이 보였고 F2는 이름 묻기 창을 열지 않았다. 지운 테이블의 문서는 탭을
  그대로 보였고, 폴더 문서의 도구 설명은 `[NULL].[NULL].Tables (pg)`가 되었다. 연결 문서와 Properties 창은 끊은 뒤에도 Connect Time을 보였다(모델 값은 비어 있음).
- 고친 뒤(첫 빌드): 끊으면 문서마다 "Not connected to pg.", 새로 고침 꺼짐. 다시 연결하면 탭은 돌아왔지만 항목 문서의 새 노드가 탐색기의 노드와 달랐다
  (폴더 문서는 같음). 여러 문서가 같은 자식 목록을 동시에 읽은 것이라 찾기를 한 번에 하나씩 하게 고쳤다(결함 591에서 모델을 고치고 이 잠금을 지움).
- 고친 뒤(마지막 빌드): 두 DB 모두 끊으면 문서마다 "Not connected to pg."/"Not connected to ms."(한국어 "ms에 연결되어 있지 않습니다.")와 새로 고침 꺼짐,
  머리글·탭은 그대로. 다시 연결하면 테이블·뷰·스키마·폴더 문서가 탐색기와 같은 새 노드로 머리글·탭·목록을 다시 보였다. 새로 고침이 켜지고 같은 객체의 탭을
  다시 보였다. 다시 붙은 문서에서 F2로 테이블과 스키마 이름을 바꾸고 되돌리면 머리글·탭이 따랐고, 이름을 바꾼 채 다시 연결해도 새 이름의 노드로 다시 붙었다.
  연결이 닫힌 사이에 지운 테이블과 연결된 채 지우고 폴더를 새로 고친 테이블의 문서는 "t_drop is no longer in pg."(한국어 "ms에 t_drop이(가) 더 이상 없습니다.")를
  보였다. 연결 문서와 Properties 창의 Connect Time은 끊으면 비고 다시 연결하면 새 시각이었다. 문서 수만큼 내비게이터 리스너가 있고 문서를 닫으면 하나씩 줄었다.
  작업 공간 로그와 디버그 로그에 예외가 없었다.

## 확인 (2026-12-25, 작업 705)

이 브랜치 빌드, scratch 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, SQLite·SQL Server 2022·PostgreSQL 17·Oracle 26ai, scratch 객체 `chr_705`(끝에 지움), 영어·한국어, 밝은·어두운 테마.

- 네 DB 모두 연 창의 글이 탭의 글과 같다(SQL Server 테이블·뷰는 `USE chr_705`/`GO`로 시작, Oracle은 "저장소 정보 제외"·"간단히"로 바꾼 뒤의 글). 연 창은 실행하지 않는다.
- 창의 세션: SQL Server `chr_705`(주 세션은 `master` 그대로), PostgreSQL `chr_705`/`s1`(주 세션은 `postgres`/`public` 그대로), Oracle은 개체의 스키마. 스크립팅 ▸ CREATE 대상으로 연
  창과 DB·스키마·실행 기준이 같다. 주 세션을 함께 쓰는 설정의 SQL Server 창은 실행하면 `chr_705`의 자기 세션에서 돌고 주 세션은 `master`에 남는다.
- 단추: 읽는 중과 새로 고침 중, 읽기 오류(지운 Oracle 시퀀스)에 꺼진다. 연결을 끊으면 탭이 내려가고, 다시 연결하면 다시 켜진다.

## 남긴 것

- 개체 세부 정보의 데이터 탭·ER 탭과 여러 값을 모아 두는 저장 흐름(사용자 결정 2026-12-04 "DDL 탭과 메뉴만"; 목록 안 편집은 2026-12-09 앱 변경 #310에서 값마다 바로 저장으로 더함). 지운 객체의 세부 정보 문서는 열린 채 그 객체가 더 없다고 보인다.
- 필터: "연결된 것만"·객체 종류 거르기.
- 긴 폴더: 통계 렌더러(테이블 크기 막대).
- 붙여넣기로 DB 객체 복제(C-12의 나머지).
- 작업 스레드끼리의 교착(앱 변경 #164에서 확인): Oracle·SQL Server는 앱 변경 #165에서 고쳤다(세션을 다시 열 때 기본 스키마를 이름으로 받음,
  [cancel-busy-connection.md](cancel-busy-connection.md) "세션을 다시 열 때의 교착"). PostgreSQL은 앱 변경 #170에서 고쳤다(기본 스키마를 이름으로 기억, 세션을 여는 길은 목록을 읽지 않음).
- PostgreSQL에서 열린 트랜잭션 안의 스키마 바꾸기(`SET search_path`)는 롤백하면 서버에서도 되돌아가지만, 모델의 문맥은 바꾼 스키마를 기억한다(쿼리 창 DB 콤보도 같음, 모델 동작).

## 변경 이력

- 2026-11-08 최초 작성(`chromite/p4-explorer`): C-4·C-6·C-7·C-16·C-18·C-19·B-E7 → 있음, C-5·C-9 → 일부, C-12 일부(선택하여 복사·연결 복제 추가).
- 2026-11-08 객체의 Object Details 첫 탭이 속성 탭(속성 편집), 자식이 없는 객체(시퀀스)에서도 F7이 켜짐([swing-object-properties.md](swing-object-properties.md)).
- 2026-11-12 서버가 있는 창의 Ctrl+9 안내가 연결 변경을 알려 줌, Query > Change Connection…(앱 변경 #73, `chromite/change-connection`)
- 2026-11-12 빠른 거르기 입력란의 안내 글자를 "읽은 개체 거르기(Ctrl+F)"에서 "찾기(Ctrl+F)"(영어 "Find (Ctrl+F)")로 바꿈(앱 변경 #101). 사용자: "읽은 개체 거르기는 그냥 '찾기'라고 표시한다". 이미 읽은 개체만 거른다는 설명은 도구 설명(`oe_quick_filter_tip`)에 그대로 있고, 동작은 바뀌지 않음.
- 2026-11-22 "기본값 굵게 표시"(앱 변경 #164): 트리 그리기가 기본 스키마 목록을 서버에서 읽지 않음(`DBCExecutionContextDefaults.isDefaultSchemaLoaded`, Oracle·SQL Server·Snowflake). 바쁜 메타데이터 연결에서 창이 멈추던 것과 무효화와의 교착을 고침. 작업 스레드끼리의 교착은 "남긴 것".
- 2026-11-22 "남긴 것"의 작업 스레드끼리 교착: Oracle·SQL Server는 고침(앱 변경 #165, [cancel-busy-connection.md](cancel-busy-connection.md)), PostgreSQL은 남김.
- 2026-11-22 PostgreSQL의 같은 교착을 고침(앱 변경 #170, [cancel-busy-connection.md](cancel-busy-connection.md) "세션을 다시 열 때의 교착"). 그리기는 그대로 메모리의 목록만 본다.
- 2026-12-04 개체 세부 정보의 DDL 탭과 목록 탭의 오른쪽 클릭 메뉴·메뉴 키·F2·Delete(개체 탐색기의 명령), 여러 행 선택, 내비게이터 사건으로 목록 다시 읽기(앱 변경 #249, `chromite/object-details-ddl-menu`). "확인 (2026-12-04)".
- 2026-12-04 쿼리 창에서 개체 이름을 Ctrl+클릭하면 F7과 같은 길(`openObjectDetails`, 열린 탭이면 그 탭)로 Object Details가 열림(앱 변경 242, [swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md)).
- 2026-12-09 개체 세부 정보 목록 탭의 칸 편집(속성 탭과 같은 규칙·저장)과 테이블 문서의 디자인 단추(앱 변경 #310, `chromite/details-list-edit`). 12-04의 "목록 안 편집 없음"을 사용자가 바꿈.
- 2026-12-15 선택한 개체로 거르기(Hide / Show Only), Filter 대화상자의 저장한 필터, 연결 두 번 클릭 "최근 스크립트 열기"(앱 변경 369, `chromite/port-explorer-filters-double-click`). "남긴 것"의 이름 붙인 저장 필터를 지움.
- 2026-12-15 SQL Server 종속성 폴더·탭(앱 변경 400 P16, `chromite/port-sequence-edit-mssql-dependencies`). "SQL Server 종속성", "남긴 것"의 SQL Server 종속성 탭 줄을 지움.
- 2026-12-15 SQL Server 종속성 행의 고유 이름을 있는 부분(DB·스키마·이름)만으로 만듦(앱 변경 400 검토). 같은 개체가 두 행으로 보이는 경우를 적음. 회귀 테스트는 실행하지 않았다.
  회귀 테스트는 실행하지 않았다.
- 2026-12-19 개체 세부 정보의 DDL 탭이 위·아래 노드의 사건에 다시 읽힘(결함 473, `chromite/defect-473-ddl-after-rename`). 회귀 테스트는 실행하지 않았다.
- 2026-12-20 개체 세부 정보의 탭 자리 안내를 줄을 바꾸는 글로, DDL 탭의 오류를 DDL 보기 오류 창처럼 여러 줄로(결함 514,
  `chromite/defect-514-ddl-column-read-error`). 회귀 테스트는 실행하지 않았다.
- 2026-12-20 DDL 탭이 없는 객체의 예에서 SQL Server 시퀀스를 빼고, 확인 기록에 결함 560 뒤의 상태를 적음: 그 시퀀스는 스크립트 개체라 DDL 보기와
  DDL 탭이 있다(결함 579, 문서만).
- 2026-12-20 개체 세부 정보의 머리글과 문서 탭이 노드의 갱신 사건(이름 바꾸기, 연결 상태, 연결 이름)을 따름(결함 581,
  `chromite/defect-581-object-details-header-refresh`). "머리글과 탭은 노드를 따른다", "확인 (2026-12-20, 결함 581)", "남긴 것". 회귀 테스트는 실행하지 않았다.
- 2026-12-20 "남긴 것"에서 테이블 디자이너 탭이 다른 곳의 이름 바꾸기를 따르지 않던 줄을 뺌: 결함 584(`chromite/defect-584-table-designer-follows-rename`)에서 고침,
  [swing-table-designer.md](swing-table-designer.md) "다른 곳에서 바꾼 이름".
- 2026-12-20 연결을 끊었다 다시 연결하면 개체 세부 정보 문서가 노드의 자리(연결 ID + 노드 ID 경로)로 새 노드를 찾아 다시 붙음, 끊긴 동안과 찾지 못한 객체는
  그렇다고 보임(결함 585, `chromite/defect-585-documents-after-reconnect`). "연결을 다시 열면 문서가 새 노드를 따른다", "확인 (2026-12-20, 결함 585)",
  "남긴 것"의 다시 연결 줄을 지우고 지운 객체·디자이너·모델 줄을 고침. 회귀 테스트는 실행하지 않았다.
- 2026-12-20 개체 세부 정보 문서의 다시 찾기를 한 번에 하나씩 하던 잠금을 지움: 모델이 같은 노드의 자식을 동시에 읽어도 목록 하나를 모두에게 준다(결함 591,
  `chromite/defect-591-navigator-children-race`, [navigator-children-read.md](navigator-children-read.md)). "남긴 것"의 모델 줄을 지움. 회귀 테스트는 실행하지 않았다.
- 2026-12-20 테이블 디자이너와 ER 다이어그램도 다시 연결하면 노드의 자리로 새 객체를 따름(결함 592, `chromite/defect-592-designer-er-after-reconnect`).
  개체 세부 정보의 자리 기억·풀기·다시 찾기를 `DocumentNodeBinding`으로 옮겨 세 문서가 같은 코드를 씀(사건은 바인딩이 먼저 처리하고 문서에 넘김).
  위 절의 "다른 노드 문서" 줄을 고치고 "남긴 것"의 디자이너·다이어그램 줄을 지움. 회귀 테스트는 실행하지 않았다.
- 2026-12-20 다시 찾을 때 노드 ID가 같은 자식이 없으면 객체 번호가 같은 자식을 고름: 스크립트로 이름을 바꾼 뒤 탐색기를 새로 고치면 열린 문서가 "더 이상
  없습니다"를 보였다(결함 595, `chromite/defect-595-erd-rename-title`, [swing-erd.md](swing-erd.md) "이름을 바꾸면"). 회귀 테스트는 실행하지 않았다.
- 2026-12-25 개체 세부 정보 DDL 탭의 "쿼리 창에서 열기" 단추(작업 705, `chromite/task-705-ddl-open-in-query-window`). 회귀 테스트는 실행하지 않았다.
