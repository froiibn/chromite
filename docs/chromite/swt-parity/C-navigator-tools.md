# SWT → Swing 기능 대조: 영역 C (탐색기와 도구)

- 기준: SWT는 `263b8ddb45`의 트리(`git show`/`git ls-tree`/`git grep`), Swing은 작업 트리(HEAD `8e8aaaef60`).
- 읽기 전용 조사다. 저장소 파일은 고치지 않았고, 빌드·실행·회귀 테스트는 하지 않았다. 아래 판정은 코드와 문서를 읽은 결과이고 실제 화면으로 확인하지 않았다.
- 상태: **있음** / **일부** / **없음** / **의도적 제외** / **조용히 끊김**. 이 밖에 **해당 없음**을 따로 두었다.
  "해당 없음"은 SWT 제품에도 기능이 없었거나, 번들이 SWT 제품에 들어가지 않아 사용자가 볼 수 없던 경우다(집계에서 따로 셈).
- 영향: 높음(매일 쓰는 DB 작업, 데이터 안전, 잠금·트랜잭션) / 중간 / 낮음.

## 먼저 알아 둘 사실 (근거)

1. **SWT 제품에 실제로 들어 있던 번들.** `product/community/Chromite.product`는 `ce.feature` 하나를 쓰고, 그 아래 피처는
   `ui.feature`(`ui.navigator`, `ui.search`, `ui.ai`, `ui.charts`, `data.transfer.ui`, `data.gis.view`, `net.ssh.ui` 등),
   `ui.extra.feature`(`tasks.ui`, `tasks.ui.view`, `tasks.native.ui`, `tasks.sql.ui`, `cmp.simple.ui`, `ui.dashboard`)다.
   `debug.feature`, `git.feature`, `ext.office.feature`(`data.office.ui`), `ui.test.feature`(`ui.app.devtools`)는 `features/pom.xml`의 빌드 모듈일 뿐
   어느 제품·p2 카테고리(`product/community/category.xml`은 ui, runtime, db, db.ui 피처만)에도 들어 있지 않았다.
   `ui.datadam`은 어떤 피처에도 없다(docs/chromite/telemetry.md "3. DataDam").
   → **PostgreSQL 디버거, Git, "Open in Excel", 개발자 Test 메뉴, DataDam은 Chromite SWT 제품 사용자도 쓸 수 없던 기능이다.**
2. **"의도적 제외" 근거가 있는 것은 AI 모델 카탈로그뿐이다.** 디버거와 Git은 문서에 "삭제 결정"이 아니라 "Swing으로 옮길 때까지 없는 기능"
   (docs/chromite/swt-removal.md:95, 103, 109)으로 적혀 있다. 브리프가 말한 "이식 대기"라는 낱말은 저장소 문서·브리프·메모리 어디에도 없다
   (`grep -rn '이식'` 0건). 그래서 이 둘은 "없음(이식 대기 목록에 있음)"으로 판정했다.
   (2026-12-15 사용자 결정으로 Git(63)을 비롯한 일곱 행이 의도적 제외가 되었다. 집계 참고.)
3. **SWT CE에는 작업 스케줄러 구현이 없었다.** 모델에 `DBTScheduler` 인터페이스와 레지스트리, `tasks.ui.view`에 속성 검사기(`TaskPropertyTester.java:54-58`)만 있고,
   어느 `plugin.xml`에도 `<scheduler` 기여가 없다(`git grep '<scheduler' 263b8ddb45 -- 'plugins/*/plugin.xml'` 0건). 예약 실행은 DBeaver 상용판 기능이다.
4. **"즐겨찾기(favorites)"는 SWT CE에 없던 기능이다.** `git grep -il favorite 263b8ddb45 -- plugins`는 샘플 DB(`Chinook.db`), 단어 목록(`DDBip39Wordlist`),
   Swing의 `DatabaseTypeCombo`만 나온다.
5. **"최근 연결"은 SWT에서 별도 목록이 아니었다.** SWT는 도구 막대의 활성 연결 콤보와 연결 선택 대화상자(`SelectActiveDataSourceHandler`, `SelectDataSourceDialog`)였고,
   `ui.navigator`/`core`/`ui`에서 `recent`로 찾으면 드라이버 기록과 `openRecentScript`(연결별 최근 스크립트)뿐이다.
6. **swt-removal.md의 표 한 줄이 낡았다.** `swt-removal.md:111`은 "AI 채팅·AI 자동완성 … `model.ai` 참조 0"이라고 하지만,
   #92(`d00afd8827`)로 AI Assistant 도구 창(`AiAssistantPanel`, `AiOptionsPage`)이 들어왔다. 보고만 한다(이 조사는 문서를 고치지 않음).

## 1. `ui.navigator` (Database Navigator, 프로젝트·자원, 탐색기 동작)

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 1 | DB 탐색기 트리(연결 → DB → 스키마 → 객체, 백그라운드 지연 읽기, 새로 고침 F5, 모델 이벤트 반영, 아이콘·보조 글자·툴팁) | `DatabaseNavigatorView`, `DatabaseNavigatorTree`, `NavigatorHandlerRefresh` | 있음 | `ObjectExplorerPanel.java:100-160`(설계 주석), `:1607`(노드 설명 툴팁) | 높음 | SSMS식으로 "연 서버만" 보인다(`swing-registered-servers.md:5-7`) |
| 2 | 연결 노드 명령: 새 연결, 연결·끊기·다시 연결, 연결 편집, 이름 바꾸기(F2), 삭제(Delete) | `DataSourceHandler`(core), `NavigatorHandlerObjectRename/Delete` | 있음 | `ObjectExplorerPanel.java:124-126, 553-569`, `ConnectionCommands` | 높음 | |
| 3 | 연결 폴더 만들기·이름 바꾸기·삭제·옮기기(끌어 놓기 포함) | `NavigatorHandlerLocalFolderCreate`, `DBNLocalFolder.dropNodes`, `NavigatorObjectsDeleter.deleteLocalFolder` | 있음 | Registered Servers의 서버 그룹(`swing-registered-servers.md:36-46`, `RegisteredServerCommands`) | 중간 | 저장 형식은 같은 연결 폴더 |
| 4 | 탐색기 필터: 필터 편집 대화상자(포함·제외 마스크 여러 개, 전역 필터), 선택 객체로 포함/제외 추가, 필터 켜기/끄기, 지우기 | `EditObjectFilterDialog`, `NavigatorHandlerFilterConfig/Include/Exclude/Toggle/Clear` | 있음(2026-12-15, 앱 변경 369) | 2026-11-08 필터 대화상자(`ObjectFilterDialog`): 포함·제외 마스크 여러 개, 필터 적용 켜기/끄기, 이 폴더만/연결 전체(전역) 범위, 필터 제거, 필터가 걸린 폴더의 "필터됨" 보조 글자. [swing-explorer-productivity.md](../swing-explorer-productivity.md). 조사 당시: 일부(포함 마스크 하나) | 중간 | 같은 `DBSObjectFilter`라 저장된 필터는 그대로 적용된다. 2026-12-15(앱 변경 369): 필터 폴더의 개체 메뉴 Hide / Show Only(`ObjectExplorerPanel.filterBySelection`, Show Only는 포함 목록을 바꿈, 이름은 SWT처럼 이스케이프 안 함), 대화상자의 저장한 필터 목록·저장·지우기(레지스트리 `saved-filters`). 2026-11-08 다시 확인 때는 선택한 개체로 더하는 명령이 없어 일부였다 |
| 5 | 트리 빠른 거르기(검색 상자, `navigator.filter.focus`), "연결된 것만" 필터, 객체 종류 필터 | `NavigatorHandlerFocusFilter`, `NavigatorHandlerConnectionFilter`, `NavigatorHandlerFilterObjectType`, `TreeNodeFilterSearch` | 일부 | 2026-11-08 도구 막대 아래 빠른 거르기 입력란(Ctrl+F, Esc): 이미 읽은 객체 폴더에서 이름에 글자가 든 객체만(`*`·`%` 와일드카드), 연결·데이터베이스·스키마·폴더는 거르지 않음. [swing-explorer-productivity.md](../swing-explorer-productivity.md). 조사 당시: 없음 | 낮음 | "연결된 것만"·객체 종류 거르기, 서버에서 다시 읽는 거르기는 없음. 제외 2026-12-15(X39): "연결된 것만". 결정 2026-12-15(D37): 보류(객체 종류 거르기) |
| 6 | 편집기와 연결(Link with editor, 편집기 바꿀 때 탐색기 선택 동기화) | `NavigatorHandlerLinkEditor`, `NAVIGATOR_SYNC_EDITOR_DATASOURCE` | 있음 | 2026-11-08 도구 막대 토글(설정 `navigator.sync.editor.datasource`): 활성 문서(쿼리 창의 루틴·기본 DB/스키마, 테이블 디자이너, 다이어그램, 개체 세부 정보, 작업 모니터)의 노드를 초점을 옮기지 않고 고름. [swing-explorer-productivity.md](../swing-explorer-productivity.md). 조사 당시: 없음 | 낮음 | 이 창에 연 서버만, 연결하지 않음 |
| 7 | 두 번 클릭 동작 설정(연결: 편집/연결/최근 스크립트/새 스크립트, 객체: 편집기 열기/펼치기, 기본 편집기 페이지) | `NavigatorViewBase.java:157-221`, `NavigatorPreferences.DoubleClickBehavior` | 있음 | 2026-11-08 옵션 > 일반 > 개체 탐색기: 객체(펼치기 / 편집기 = 디자인·수정·개체 세부 정보 / 데이터 = 상위 1000개 행), 연결(연결하고 펼치기 / 새 쿼리 창 / 연결 편집), SWT와 같은 키. [swing-explorer-productivity.md](../swing-explorer-productivity.md). 조사 당시: 없음 | 낮음 | 기본값은 펼치기(Swing 동작 유지). 연결의 "최근 스크립트"는 없음. 2026-12-15 다시 확인: 스크립트-연결 묶기와 연결별 최근 스크립트 목록은 생겼지만(C-22, `ScriptFiles.findLinkedScripts`) 연결 두 번 클릭 선택지는 그대로 셋(`ExplorerPreferences.java`:80-83). 2026-12-15(앱 변경 369): 연결 선택지 "최근 스크립트 열기"(`ConnectionDoubleClick.RECENT_SCRIPT`, 연결된 최신 스크립트, 이미 열린 창은 보이기만 하고 옮기지 않음, 없으면 새 쿼리 창; SWT는 새 스크립트 파일을 만들었음) |
| 8 | 탐색기 환경설정(연결 시 펼치기, 상태 복원 깊이, 드라이버별 묶기, 통계·호스트·설명·자식 수 표시, 툴팁, 긴 목록 크기 등) | `PrefPageDatabaseNavigator`, `NavigatorPreferences` | 일부 (2026-11-08 다시 확인: Options &gt; Object Explorer의 정렬 3키(`NavigatorOptionsPage.java`:45-93), 일반 페이지의 두 번 클릭·긴 목록 크기·편집기와 연결(`ExplorerPreferences.java`:41-44). 연결 시 펼치기, 상태 복원 깊이, 드라이버별 묶기, 통계·호스트·설명·자식 수 표시, 툴팁은 없음). 조사 당시: 없음 | `OptionsDialog.java:178-183` 탭은 General, Editor, Editor Colors, Templates, Updates, AI뿐 | 낮음 | 결정 2026-12-15(D38): 열어 둠(사용자가 키를 고를 때까지). 제외 2026-12-15(X39): 드라이버별 묶기 |
| 9 | 긴 목록 나눠 읽기("더 보기" 노드), 통계 렌더러(테이블 크기 막대) | `TreeNodeLazyExpander`, `StatisticsNavigatorNodeRenderer` | 일부 | 2026-11-08 긴 폴더는 N개(옵션, 기본 5000, 최소 100)와 "더 읽기… (전체 중 보인 수)" 행(두 번 클릭·Enter로 다음 묶음). 모델은 SWT처럼 한 번에 읽음. [swing-explorer-productivity.md](../swing-explorer-productivity.md). 조사 당시: 없음 | 낮음 | 통계 렌더러(테이블 크기 막대)는 없음. 크기는 Disk Usage 탭에 있음. 결정 2026-12-15(D39): 만들지 않음(크기 막대) |
| 10 | DB 객체 이름 바꾸기(F2, `DBEObjectRenamer`: 테이블·열·뷰 등) | `NavigatorHandlerObjectRename` | 있음 | 2026-11-07 옮김: F2·메뉴 "이름 바꾸기"가 객체 관리자가 이름을 바꿀 수 있는 DB 객체에서 켜진다(`ExplorerObjectCommands.canRename`/`rename`: `DBEObjectRenamer`, 원자적 명령 묶음, 늘 스크립트 미리 보기, 실행 전 열린 트랜잭션 질문). [swing-explorer-object-actions.md](../swing-explorer-object-actions.md) | 중간 | 트리 안 인라인 편집이 아니라 입력 창(연결 이름 바꾸기와 같음) |
| 11 | DB 객체 삭제(DROP, 여러 개, 연쇄 옵션, 스크립트 미리 보기) | `NavigatorHandlerObjectDelete`, `NavigatorObjectsDeleter`, `NavigatorNodesDeletionConfirmations` | 있음 | 2026-11-07 옮김: Delete 키·메뉴 "삭제"가 객체 관리자가 지울 수 있는 DB 객체(여러 개, 한 연결)에서 켜진다(`ExplorerObjectCommands.canDelete`/`delete`): 목록 확인, 연쇄 삭제·기존 연결 닫기 옵션, 늘 스크립트 미리 보기, 실행 전 열린 트랜잭션 질문. [swing-explorer-object-actions.md](../swing-explorer-object-actions.md). 2026-12-15(앱 변경 360) 열 삭제가 그 열을 쓰는 키·외래 키·인덱스를 확인 창에 보이고 열보다 먼저 지움(`ExplorerObjectCommands.findDependents`, `DBEObjectWithDependencies`), 스크립팅 ▸ DROP 대상 ▸ 새 쿼리 편집기 창·클립보드(`scriptDrop`, 보내지 않음), 같은 문서 "열 삭제의 종속 개체"·"Script as ▸ DROP 대상" | 중간 | SWT는 종속 개체를 두 번째 확인 창에서 물었고, Swing은 한 확인 창에 함께 보인다 |
| 12 | 복사(Ctrl+C: 객체 이름·정규화 이름), Copy Special(고급 복사), 붙여넣기로 객체·연결 복제 | `NavigatorHandlerCopyObject`, `NavigatorHandlerCopySpecial`, `NavigatorHandlerObjectCreateCopy` | 일부 | 2026-11-07: Object Explorer의 "이름 복사"(Ctrl+C, Edit > 복사)·"정규화된 이름 복사"(Ctrl+Shift+C, 방언 따옴표), 여러 개 선택(`ExplorerObjectCommands`, 트리 `DISCONTIGUOUS_TREE_SELECTION`). [swing-explorer-object-actions.md](../swing-explorer-object-actions.md). 2026-11-08 선택하여 복사…(이름·정규화된 이름·DDL, 구분자)와 연결 복제(연결별 설정·자격 증명까지), [swing-explorer-productivity.md](../swing-explorer-productivity.md) | 중간 | 붙여넣기로 DB 객체 복제는 없음. 결정 2026-12-15(앱 변경 387, 사용자 답 "둘 다 권장대로"): 만들지 않음(P02의 남은 것) |
| 13 | 끌어 놓기: 객체를 SQL 편집기로(이름 넣기), 연결을 폴더로 | `NavigatorDragSourceListener`, `NavigatorDropTargetListener` | 있음(2026-11-13) | 트리 끌기(`ObjectExplorerPanel.java`:830-832, 전송 처리기 `ExplorerObjectCommands.java`:322-358, 복사만), 쿼리 창이 놓은 자리에 이름을 넣음(`SqlEditorPanel.java`:4198 `ExplorerDropHandler`), [swing-explorer-object-actions.md](../swing-explorer-object-actions.md) "끌어서 이름 넣기"(앱 변경 #112). 서버 → 그룹 끌어 놓기는 `RegisteredServersPanel`(:716). 조사 당시: 일부(Object Explorer에 끌기 없음) | 낮음 | 2026-12-15 다시 확인: 행에 적은 두 경로(객체 → 쿼리 창, 연결 → 폴더)가 모두 있음 |
| 14 | 새 객체 만들기(모든 폴더의 "Create New …": 스키마·시퀀스·트리거·인덱스·데이터베이스 등), 열에서 인덱스·제약 만들기 | `NavigatorHandlerObjectCreateNew`, `NavigatorHandlerCreateColumnIndex/Constraint` | 있음(2026-11-08) | 폴더의 "New &lt;종류&gt;…" 한 항목(`NewObjectCommands`): 객체 관리자가 있는 종류는 대화상자(데이터베이스, PostgreSQL 스키마·테이블스페이스·확장) 또는 이름 → 스크립트 미리 보기(취소가 기본) → 열린 트랜잭션 질문 → 실행(삭제와 같은 `ExplorerObjectCommands.runChange`). 본문이 필요한 종류는 CREATE 틀, 테이블의 열·키·외래 키·인덱스 폴더는 테이블 디자이너. [swing-create-objects.md](../swing-create-objects.md) | 중간 | 조사 당시: 일부. 열 노드에서 바로 인덱스·제약을 만드는 명령은 없고 디자이너에서 한다. 제외 2026-12-15(X40): 열 노드에서 인덱스·제약 만들기 |
| 15 | 객체 편집기(엔터티 편집기: 속성 편집·저장·되돌리기·미리 보기, 폴더 탭, 하이퍼링크) | `EntityEditor`, `ObjectPropertiesEditor`, `FolderEditor`(이 번들 안) | 있음 | 2026-11-08 Object Details가 객체 편집기 역할: 첫 탭이 속성 탭(고칠 수 있는 속성 편집, 값마다 스크립트 미리 보기(취소가 기본)·트랜잭션 질문, 취소·오류면 되돌림), 그 뒤 폴더 탭. Properties 창에서도 고침. [swing-object-properties.md](../swing-object-properties.md). 조사 당시: 읽기 전용 Properties 창 | 중간 | 2026-12-15 다시 확인: `openEntityEditor`가 그 노드의 Object Details를 엶(`SwingPlatformUI.java`:641-669, 2026-12-05 앱 변경 248), Object Details에 DDL 탭·탐색기 메뉴(2026-12-04)와 목록 탭의 칸 편집·디자인 단추(2026-12-09, [swing-object-properties.md](../swing-object-properties.md) "목록 탭의 칸 편집"). Save/Revert는 값마다 바로 저장으로 바꾼 설계(같은 문서 "upstream 대비 변경점"). 2026-12-15(앱 변경 360) 하이퍼링크: 값이 DB 객체인 속성을 링크 색으로 보이고 Ctrl+클릭·읽기 전용 값의 두 번 클릭으로 그 객체의 Object Details를 엶(`PropertiesPanel.openLink`, [swing-object-properties.md](../swing-object-properties.md) "객체 값 링크"). 조사 당시·2026-12-15 재집계: 일부. 남은 것: 링크 밑줄·URL 값, 목록 탭 칸의 링크, 노드가 없는 객체(테이블스페이스 등)는 열리지 않음(SWT와 같음) |
| 16 | 폴더 내용 표(폴더를 열면 객체 목록을 속성 열로) | `FolderEditor`, `ItemListControl` | 있음 | 2026-11-08 개체 세부 정보 문서 탭(F7, `ObjectDetailsPanel`): 폴더의 자식을 `@Property` 열로, 객체는 자식 폴더마다 탭, 게으른 속성은 나중에 채움, 행을 두 번 누르면 트리에서 고름. [swing-explorer-productivity.md](../swing-explorer-productivity.md). 조사 당시: 없음 | 낮음 | SSMS "Object Explorer Details"에 해당 |
| 17 | Generate SQL 메뉴(SELECT, INSERT, UPDATE, DELETE, MERGE, SIMPLE/INNER JOIN, CALL, DDL, PG `INSERT ON CONFLICT`·`UPDATE FROM`·`DELETE USING`, Firebird 2종) | `ui.editors.sql` `SQLGeneratorContributor` + `model.sql` 생성기 | 있음 | 2026-11-07 옮김: 메뉴 "SQL 생성"이 생성기 확장점에서 선택(여러 개 포함)에 맞는 생성기를 모두 보인다(`ObjectScripts.getGenerators`, SWT와 같은 순서·구분선). 결과는 새 쿼리 창(실행하지 않음). [swing-explorer-object-actions.md](../swing-explorer-object-actions.md) | 중간 | 결과 행에서 만드는 생성기(`dataInsert` 등)는 결과 영역(B-S41, 2026-11-08 결과 표 "SQL 생성"). 생성기 옵션 화면은 없음 |
| 18 | 트리에서 기본 스키마·카탈로그 지정 | `NavigatorHandlerSetDefaultObject` | 있음 | 2026-11-08 데이터베이스·스키마의 "기본값으로 설정"(연결 주 세션, 다른 인스턴스로 옮길 때 열린 트랜잭션 질문), 기본값은 굵게. [swing-explorer-productivity.md](../swing-explorer-productivity.md). 조사 당시: 일부(쿼리 창 콤보) | 낮음 | SWT와 달리 활성 편집기 세션은 바꾸지 않음(쿼리 창마다 별도 세션) |
| 19 | 활성 연결·스키마 고르기(도구 막대 콤보, Ctrl+9 연결 선택·Ctrl+0 스키마 선택 대화상자) ― 브리프의 "최근 연결" | `SelectActiveDataSourceHandler`, `SelectActiveSchemaHandler`, `SelectDataSourceCombo` | 있음 | 콤보(`SqlEditorToolBar`), Connect 대화상자의 최근 서버 기록. 2026-11-08 쿼리 > 연결 선택(Ctrl+9)·데이터베이스/스키마 선택(Ctrl+0): 걸러 고르는 목록으로 활성 쿼리 창의 콤보를 바꿈. [swing-explorer-productivity.md](../swing-explorer-productivity.md) | 낮음 | 위 "먼저 알아 둘 사실" 5 |
| 20 | 북마크(Ctrl+Alt+Shift+D로 추가, 프로젝트의 Bookmarks 폴더, 북마크로 이동) | `core` `AddBookmarkHandler`, `NavigateBookmarkHandler`, `model.rcp` 자원 형식 `bookmark` | 없음 | Swing에서 `bookmark`는 주석 한 줄뿐(`ObjectExplorerPanel.java:1093`) | 낮음 | swt-removal.md:108에 포함. 결정 2026-12-15(D40): 보류 |
| 21 | 프로젝트 관리(Projects 보기, 새 프로젝트 마법사, 활성 프로젝트 바꾸기, 프로젝트 설정·자원 위치 설정 페이지) | `ProjectNavigatorView`, `ProjectCreateWizard`, `NavigatorHandlerProjectSetActive/Select`, `PrefPageProjectResourceSettings` | 없음 | Swing은 `getActiveProject()`만 쓰고 `setActiveProject` 호출 0. swt-removal.md:108 | 낮음 | 프로젝트가 하나면 영향 없음. 다른 프로젝트의 연결은 Swing에서 볼 수 없음. 결정 2026-12-15(D41): 만들지 않음 |
| 22 | 자원 탐색기(Scripts 폴더·파일 트리, 새 파일·폴더, 파일·폴더 링크, 파일 시스템 탐색기, 스크립트와 연결 묶기, 시스템 탐색기에서 보기, 연결별 최근 스크립트 열기) | `ProjectExplorerView`, `FileSystemExplorerView`, `NavigatorHandlerCreateFile/Folder`, `LinkFile/FolderHandler`, `NavigatorHandlerAssociateScript`, `NavigatorHandlerShowInExplorer` | 의도적 제외 (2026-12-15, X41: 새 파일, 파일·폴더 링크, 파일 시스템 탐색기. 시스템 탐색기에서 보기는 P23(#560)으로 있음). 그 전: 일부(2026-11-08. 조사 당시: 없음) | Scripts 도구 창(`ScriptsPanel`): 활성 프로젝트 Scripts 폴더 트리, 열기·새 폴더·이름 바꾸기·삭제, 스크립트와 연결 묶기(SWT와 같은 자원 속성, `ScriptFiles`), 시스템 탐색기에서 보기(2026-12-15, 오른쪽 클릭 > Open Containing Folder, SWT와 같은 `showInSystemExplorer`). 연결별 최근 스크립트(2026-11-08, Object Explorer > Recent Scripts: 연결에 묶은 스크립트를 최근 고친 순으로, `ScriptFiles.findLinkedScripts`). 조사 당시: File > Open / Save / Save As / Recent Files만, 묶기 grep 0 | 중간 | 남은 것: 새 파일, 파일·폴더 링크, 파일 시스템 탐색기. [swing-scripts-explorer.md](../swing-scripts-explorer.md). 2026-12-15 다시 확인: 그대로 일부. 새 파일은 새 쿼리 창을 스크립트 폴더에 저장하는 것으로 대신함(같은 문서 "upstream 대비 변경점"), 아무 폴더의 `.sql` 파일 트리는 Query Library 루트(`QueryLibraryRootsDialog`, Chromite 고유)로 볼 수 있음 |
| 23 | 스크립트를 네이티브 클라이언트로 실행(psql·mysql 등) | `NavigatorHandlerExec`, `SQLNativeExecutorRegistry` | 있음(2026-11-08) | Object Explorer Tasks &gt; Run Script with Native Client…, Query &gt; Run with Native Client…(저장된 쿼리 창 파일), [swing-database-tasks.md](../swing-database-tasks.md) | 낮음 | 조사 당시: 없음. PostgreSQL·MySQL/MariaDB·Oracle만(모델 작업 형식이 있는 DB) |
| 24 | 연결 노드 인라인 단추(연결 설정, 터널, 읽기 전용, 연결 보기) | `NNAHDataSourceConfiguration/Tunnel/ReadOnly/ConnectionView` | 의도적 제외 (2026-12-15, X42: 연결 행의 작은 단추). 그 전: 일부 | 같은 일은 메뉴·연결 대화상자로(읽기 전용은 `ConnectionSettingsPanel`) | 낮음 | |
| 25 | Database Browser 보기(하위 트리를 따로 연 보기) | `DatabaseBrowserView` | 의도적 제외 (2026-12-15, X43). 그 전: 없음 | 해당 클래스·명령 없음 | 낮음 | |
| 26 | 노드 이동 명령(맨 위·아래·위·아래로) | `NavigatorHandlerObjectMove` | 있음(2026-12-16. 그 전: 2026-12-15 일부, 조사 당시 없음) | `ExplorerObjectCommands.move` | 낮음 | 순서가 있는 객체에만 쓰이던 명령. 맨 위로·위로·아래로·맨 아래로 이동(MySQL·MariaDB·Firebird 열, 한 표의 여러 열을 함께, 고른 열의 순서를 지킴, [swing-explorer-object-actions.md](../swing-explorer-object-actions.md) "열 순서 바꾸기"). Firebird는 서버가 없어 코드로만 확인. SWT의 맨 위·맨 아래가 떨어진 여러 열을 끝에 모으지 못하던 것은 따르지 않음 |
| 27 | 객체로 가기(이름으로 찾아 열기) | `GotoObjectDialog`, `NavigatorHandlerObjectGoto` | 있음 | Find Objects 문서 탭(`ObjectSearchPanel`, 결과에서 `revealNode`) | 중간 | |
| — | 즐겨찾기 | — | 해당 없음 | SWT CE에 기능 없음(위 사실 4) | — | |

## 2. `ui.search`

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 28 | 메타데이터 검색(이름·종류·대소문자, 여러 연결, 범위) | `SearchMetadataPage`, `SearchMetadataQuery` | 있음 | `ObjectSearchPanel` 설계 주석(같은 `DBSStructureAssistant#findObjectsByMask`) | 중간 | |
| 29 | 데이터 검색(여러 테이블의 값 찾기) | `SearchDataPage`, `SearchDataQuery` | 있음 | 2026-11-08 옮김: Object Explorer "Search Data…" 문서 탭(`DataSearchPanel`, 모델 `DataSearch`, [swing-data-search.md](../swing-data-search.md)) | 중간 | 인덱스 열만 찾기·외부 테이블 옵션은 옮기지 않음. 제외 2026-12-15(X44): 인덱스 열만, 외부 테이블 |
| 30 | Quick Search(작업 공간 파일 글자 찾기) | `OpenQuickSearchAction`(`org.eclipse.text.quicksearch`) | 의도적 제외 (2026-12-15, X45). 그 전: 없음 | grep 0. 파일 트리 자체가 없음(#22) | 낮음 | |

## 3. `ui.dashboard`, `ui.charts`

`ui.charts`는 JFreeChart의 SWT 연결부이고 쓰는 곳은 `ui.dashboard`뿐이다(`git grep com.seizia.chromite.ui.charts 263b8ddb45 -- '*/MANIFEST.MF'`). 결과 표의 차트 보기는 CE에 없었다.
2026-11-08 Chromite가 결과 표의 차트 보기를 새로 더했다(선·막대·원형, PNG 저장, [swing-result-charts-spatial.md](../swing-result-charts-spatial.md)). 아래 33(대시보드 차트 상호작용)과는 별개다.

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 31 | 연결의 서버 대시보드(기본 차트, 실시간 갱신, 간격, 차트 고르기, 일시 중지) | `DataSourceDashboardView`, `DashboardUpdater` | 있음 | Activity Monitor 개요 탭(`DashboardPanel`, `swing-dashboard.md:9-15, 22-41`) | 중간 | 차트 정의는 같은 `DashboardRegistry` |
| 32 | 사용자 정의 대시보드(만들기·삭제, 여러 대시보드, 항목 추가·제거·초기화, 카탈로그, 항목 구성 편집, 보기 설정, 브라우저 보기, `.dashboard` 자원, 대시보드 환경설정) | `HandlerDashboard*`, `DashboardItemConfigurationDialog`, `DashboardManagerDialog`, `DashboardCatalogPanel`, `PrefPageDashboards` | 일부(2026-12-15 다시 셈) | 연결 대시보드 하나의 항목 추가·제거·초기화와 배치: 차트 고르기, 카드 숨기기·옮기기·넓게, 배치 초기화(`DashboardPanel.java`:63-64, 436-500, 드라이버마다 `dashboard.layout.<드라이버>`에 저장, 2026-11-07부터). 조사 당시 근거: `swing-dashboard.md:159-160`, swt-removal.md:107 | 낮음 | 조사 당시와 2026-11-08에는 없음으로 셌지만 위 항목은 그때도 있었다. 없는 것: 대시보드 만들기·삭제·여러 개, 카탈로그, 항목 구성(차트 정의) 편집, 보기 설정, 브라우저 보기, `.dashboard` 자원, 대시보드 환경설정([swing-dashboard.md](../swing-dashboard.md) "미룬 것"). 결정 2026-12-15(D49): 보류 |
| 33 | 차트 상호작용(큰 창으로 보기, 이미지 저장·복사·인쇄, 차트 속성 편집, 범례·격자·축 끄기, 막대·원형) | `DashboardItemViewDialog`, `ui.charts` `SWTChartEditor`, `ChartPrintJob` | 일부(2026-12-15, 앱 변경 364) | 카드 옵션 메뉴의 큰 창으로 보기(차트 두 번 누르기도, 모달, 계속 갱신), 이미지 복사, PNG로 저장(`DashboardPanel.showCardMenu`·`showLargeView`, 그림 `DashboardChart.createImage`, 저장·복사는 결과 차트와 같이 쓰는 `ChartImages`), [swing-dashboard.md](../swing-dashboard.md) "화면". 조사 당시: 없음(`DashboardChart`에 저장·인쇄 코드 없음) | 낮음 | 없는 것: 인쇄, 차트 속성 편집, 범례·격자·축 끄기, 막대·원형. 결정 2026-12-15(D49): 보류(인쇄 등) |

## 4. `data.transfer.ui`, `data.office.ui`

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 34 | 내보내기 마법사(테이블·뷰·스키마·쿼리 결과 → CSV, DbUnit, HTML, JSON, Markdown, SQL, Source code, TXT, XML, XLSX; 형식 속성; 폴더·이름 패턴·문자 집합·BOM·한 파일·ZIP·클립보드; 결과 표의 필터·정렬 반영) | `DataTransferWizard`, `StreamConsumerPageSettings/Output`, `DataExportHandler` | 있음 | `DataExportWizard`, `swing-data-transfer.md:34-60, 79-100` | 높음 | |
| 35 | 가져오기(CSV → 기존·새 테이블, 열 매핑, 미리 보기) | `DataImportHandler`, `StreamProducerPageSettings`, `PreviewMappingDialog` | 있음 | `DataImportWizard`(미리 보기 `DataImportWizard.java:447-455`), `swing-data-transfer.md:135-145` | 높음 | XLSX 가져오기는 모델에 처리기가 없어 SWT에도 없음 |
| 36 | DB 간 테이블 복사(대상 고르기, 매핑 종류, 새 테이블 형식, 참조 무결성 끄기, 대량 로드) | `DatabaseConsumerPageMapping`, `ColumnsMappingDialog`, `ConfigureMetadataStructureDialog`, `DatabaseConsumerPageLoadSettings` | 있음 | `DatabaseCopyPages`. 2026-11-08 매핑 규칙(이름 대소문자·공백·최대 형식 길이, `DataTransferOptionDialogs`), 열 값(NULL·상수·식 변환기), 중복 키일 때의 INSERT 변형, 고유 키 위반 행 건너뛰기, 값 직접 쓰기, 쿼리 관리자 기록, 원본 읽기 설정(`DataTransferExtractPage`), 비우기·다시 만들기를 DDL 탭·요약에 보이고 Finish에서 한 번 묻기([swing-data-transfer.md](../swing-data-transfer.md) "고급 옵션"). 2026-12-15 새 테이블 속성 탭, 기존 테이블 고르기(앱 변경 411, "데이터 전송 남은 이식"). 외래 키 옮기기는 모델에 빈 연결 고리만 있어(`DatabaseConsumerSettings.hasPostTransferActions` 거짓, SWT CE도 같음) 만들지 않았다. 매핑 저장은 작업 저장(C-39). 조사 당시 없던 것: 매핑 규칙, 열 변환기, 중복 키 처리 | 중간 | |
| 37 | 내보내기 고급(열 고르기, 값 형식 프로필, 파일 분할, 추출 설정: 별도 연결·가져오기 크기·선택 행만) | `ConfigureColumnsDialog`, `ValueFormatSelector`, `DatabaseProducerPageExtractSettings` | 있음 | 2026-11-08 열 고르기, 데이터 형식 프로필, 파일 나누기(최대 크기), 시각 형식, 원본 읽기 설정(별도 연결·행 수 세기·가져오기 크기·구간 읽기)([swing-data-transfer.md](../swing-data-transfer.md) "고급 옵션"). 2026-12-15 결과 표 마법사의 가져온 행·선택한 행·선택한 열, 동시에 읽는 테이블 수(앱 변경 411, "데이터 전송 남은 이식"). 조사 당시: 마법사에 없음 | 낮음 | |
| 38 | 끝난 뒤 처리기: 폴더 열기, 실패한 파일 지우기, 명령 실행 | `ShowInExplorer…`, `FailedExportFileCleaner…`, `ExecuteCommandEventProcessorConfigurator` | 있음(2026-12-15, 앱 변경 #371, `chromite/port-export-command`) | 셋 다 내보내기 출력 단계에 있음(2026-12-27 작업 892부터 실패한 파일은 늘 남지 않아 "실패한 파일 지우기"를 지움). 명령 실행: "Run a command when done", 명령, 작업 폴더(SWT 구성 대화상자의 두 칸), 파일 출력일 때만, 빈 명령은 다음으로 넘어가지 않음. 저장된 작업을 편집하면 칸에 들어옴(`DataExportWizard.applyTaskCommand`). [swing-data-transfer.md](../swing-data-transfer.md) "끝나면 명령 실행". 조사 당시: 일부(명령 실행 없음) | 낮음 | 마법사는 저장만 하고 실행마다 `SwingShellCommandsService`가 묻는다(범위 없음, 항상 허용 없음). 예약 실행은 일정을 켤 때의 동의로 실행되고 명령·작업 폴더가 바뀌면 쉰다. SWT와 달리 명령을 다음 내보내기에 기억하지 않음. 승인을 거절하면 파일은 남고 전송은 실패로 끝남(모델 동작). `@export`는 명령 옵션을 계속 거절. 결정 2026-12-15(D48): 만든다 P47 → 앱 변경 371 |
| 39 | 데이터 전송을 작업으로 저장·편집 | `DataTransferTaskConfigurator` | 있음(2026-11-08, `chromite/transfer-tasks`) | 내보내기·가져오기·테이블 복사 마법사의 작업으로 저장…(`DataTransferWizard.saveAsTask`, 모델 `DTSavedTasks.saveTransferTask`, SWT와 같은 형식), Database Tasks 편집…이 그 마법사를 작업 설정으로 엶(`DataExportWizard.openForTask`, `DataImportWizard.openForTask`, `DatabaseCopyPages.applyTask`), SWT에서 저장한 작업도 같음([swing-database-tasks.md](../swing-database-tasks.md) "데이터 전송 작업"). 조사 당시: 없음(`swing-data-transfer.md:431, 528`, Swing은 임시 작업만) | 중간 | 여러 파일 가져오기 SWT 작업은 편집 화면 없음(실행·삭제만). 결과 표 필터가 걸린 쿼리는 저장하지 않음(모델이 필터를 다시 읽지 않음) |
| 40 | 데이터 전송 환경설정(대체 출력 폴더, 새 이름 대소문자·공백 바꾸기 규칙, 다시 연결, 작업 로그) | `PrefPageDataTransfer` | 있음 (2026-11-08, Options &gt; Data Transfer와 연결별 값: 새 이름 대소문자·공백 바꾸기·최대 형식 길이(`DataTransferOptionsPage`), [swing-options.md](../swing-options.md). 2026-12-15 대체 출력 폴더(전역 페이지, 앱 변경 411). 다시 연결, 작업 로그 키는 X51 제외). 조사 당시: 없음 | Options 탭에 없음(`OptionsDialog.java:178-183`) | 낮음 | 제외 2026-12-15(X51): 다시 연결, 작업 로그 키. 대체 출력 폴더는 P10(앱 변경 411에서 옮김) |
| 41 | SQL 스크립트 실행 작업(여러 스크립트 × 여러 연결) | `SQLScriptTaskConfigurator`, `SQLScriptTaskPageSettings` (작업 형식 `scriptExecute`) | 있음(2026-11-08, `chromite/transfer-tasks`) | Database Tasks의 새 SQL 스크립트 작업…·편집…(`SqlScriptTaskDialog`: 연결 목록, 스크립트 순서, 첫 오류에서 멈춤, 자동 커밋, 결과를 로그에), 실행은 모델 `SQLScriptExecuteHandler`([swing-database-tasks.md](../swing-database-tasks.md) "SQL 스크립트 작업"). 조사 당시: 없음(swt-removal.md:104, grep `scriptExecute` 0) | 낮음 | SWT와 다름: 세션의 커밋 방식을 바꾸지 않고 끝에 묻지 않고 커밋·롤백하지 않음. 수동 커밋 세션은 실행 전(이미 열린 트랜잭션)·후(남긴 트랜잭션)에 커밋 / 롤백을 물음 |
| 42 | 결과를 스프레드시트로 바로 열기(Open in Excel) | `data.office.ui` `OpenSpreadsheetHandler` | 있음(2026-12-19, 앱 변경 447, `chromite/port-open-results-in-excel`) | 결과 표 오른쪽 클릭 Open in Excel(Excel에서 열기, Export to Excel (XLSX)… 다음): 표가 가져온 행을 Export to Excel과 같은 XLSX 쓰기(`ResultSetExport.openXlsx`)로 플랫폼 임시 폴더 `office-files`의 새 파일에 쓰고 .xlsx의 기본 앱으로 엶. 열지 못하면(연결된 앱 없음) 파일을 지우고 오류 창, 남은 파일은 Chromite가 끝날 때(열려 있었으면 다음 시작 때) 지움. [swing-data-transfer.md](../swing-data-transfer.md) "Excel에서 열기". 조사 당시: 일부(Export to Excel (XLSX)로 파일을 만든 뒤 사용자가 엶) | 낮음 | `ext.office.feature`는 SWT 제품에 없었다(위 사실 1). 결정 2026-12-15(D29): 만든다 P43 → 앱 변경 447. SWT는 쿼리를 다시 실행해 썼고 두 행 이상 고르면 고른 행·열만 썼다. 여기서는 Export to Excel과 같은 가져온 행 규칙(선택은 보지 않음) |

## 5. `tasks.ui`, `tasks.ui.view`, `tasks.sql.ui`, `tasks.native.ui`

작업 형식(`263b8ddb45`의 `<task id=`): 데이터 `dataExport`, `dataImport`, `scriptExecute`; 네이티브 `pgDatabaseBackup`, `pgDatabaseBackupAll`, `pgDatabaseRestore`,
`pgScriptExecute`, `mysqlDatabaseBackup`, `mysqlDatabaseRestore`, `mysqlScriptExecute`, `oracleScriptExecute`; SQL 도구 PostgreSQL(VACUUM·ANALYZE 데이터베이스/테이블,
MView 새로 고침, TRUNCATE, 트리거 켜기/끄기), MySQL(ANALYZE·CHECK·OPTIMIZE·REPAIR·TRUNCATE), Oracle(통계 수집 테이블/인덱스, MView 새로 고침, TRUNCATE,
트리거 켜기/끄기, 구조 검증), SQL Server(테이블 다시 작성, 트리거 켜기/끄기), DB2(RUNSTATS, REORG 인덱스·검사, TRUNCATE), Exasol(TRUNCATE), Altibase(7종).

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 43 | Database Tasks 보기(저장한 작업 목록, 폴더, 범주·형식별 묶기, 만들기·편집·복사·삭제·실행, 최근 작업 메뉴, 실행 기록·로그, 작업 변수, 완료 알림·소리) | `DatabaseTasksView`, `TaskHandler*`, `RecentTasksMenuContributor`, `EditTaskVariablesDialog`, `NewTaskConfigurationWizard`, `tasks.ui` 알림 `task.execute.success/failure` | 일부(2026-11-08) | `DatabaseTasksPanel`: 목록, 실행(저장된 네이티브 작업은 명령줄 승인), 편집(백업·복원·스크립트 실행 7형식, 2026-11-08 `chromite/transfer-tasks`부터 데이터 전송·SQL 스크립트 작업도), 삭제(취소가 기본), 마지막 결과·로그, 완료 알림. 작업으로 저장은 백업·복원·스크립트 대화상자와 데이터 전송 마법사, 만들기는 새 SQL 스크립트 작업…. 복사는 2026-12-15(앱 변경 355) 오른쪽 클릭 메뉴의 복사…(새 이름, 설정 깊은 복사, 일정은 빼고, 편집 화면이 있으면 엶, `DatabaseTasksPanel.copySelected`). 완료 소리는 2026-12-15(앱 변경 379) 실행이 끝나면(성공·실패) Options > Notifications의 "작업이 끝나면 소리 내기"를 켰을 때 시스템 소리(`DatabaseTasksPanel.taskDone`, [swing-notifications.md](../swing-notifications.md)). 최근 작업 메뉴와 작업 변수 편집은 2026-12-15(앱 변경 385): 도구 > 최근 작업(최근 실행 순 5개, 패널의 실행과 같은 길, `DatabaseTasksPanel.fillRecentTasksMenu`·`runTask`), SQL 스크립트 작업 대화상자의 변수 표와 내보내기 마법사의 변수…(`TaskVariablesPanel`). 없는 것: 폴더, 묶기, 그 밖의 형식 편집([swing-database-tasks.md](../swing-database-tasks.md) "작업 복사", "작업 변수", "최근 작업"). 조사 당시: 없음 | 중간 | 조사 당시 근거: swt-removal.md:104. Swing의 `DBTTask`는 화면 없는 임시 작업뿐(`DataTransferWizard.java:524-533`, `NativeBackupRestoreDialog.java:649-653`). 반복 내보내기·백업을 저장해 두고 다시 돌리는 흐름이 없음. 결정 2026-12-15(D47): 만든다 P46(최근 작업 메뉴, 작업 변수 편집). 결정 2026-12-15(D10): 만든다 P34(소리, 2026-12-15 만듦). 결정 2026-12-15(D46): 보류(폴더, 묶기). 제외 2026-12-15(X52): 그 밖의 형식 편집(SQL 도구, 여러 파일 가져오기) |
| 43a | **저장된 작업의 작업 변수: 실행 때 묻기(`promptTaskVariables`)와 편집 때 보존** | `tasks.ui.view` `TaskHandlerRun.confirmTaskVariables`(실행 전 `EditTaskVariablesDialog`), `tasks.ui` `TaskConfigurationWizard`(묻기 칸, 변수 저장) | 있음(2026-12-15, 앱 변경 385: 실행 때 묻지 않고 작업 로그에 적음, D45). 조사 당시: 조용히 끊김(2026-12-15 찾음) | SWT는 묻기가 켜진 작업을 실행하기 전에 변수 값을 물었다(`263b8ddb45`의 `TaskHandlerRun.java`:72, 99-127). 지금은 `DBTaskUtils.TASK_PROMPT_VARIABLES`를 읽는 곳이 없어(`DBTaskUtils.java`:60 상수뿐) 묻지 않고 저장된 값으로 돈다(SQL 스크립트 작업 `SQLScriptExecuteHandler.java`:256, 데이터 전송 `DatabaseTransferProducer.java`:638). 2026-12-15(앱 변경 385) 손 실행·최근 작업·예약 실행의 작업 로그 처음에 저장된 값으로 쓴 변수 이름 줄이 남고, 묻기가 켜진 작업이면 묻지 않았다고 적는다(`DatabaseTasksPanel.logStoredVariables`, 실행 감시자의 `checkBeforeRun`, 값은 비밀일 수 있어 적지 않음). 그 전에는 줄이 없고 바뀐 문장만 남았다. 편집 때 보존: 2026-12-15(앱 변경 355) 고침. 전에는 저장이 속성을 새 상태로 통째로 바꿔 작업 변수·묻기 설정·실행 문맥(`taskContext`)이 사라졌고(데이터 전송·SQL 스크립트 두 저장 길, SQLite·PostgreSQL에서 재현), 이제 `DTSavedTasks.storeTask`가 고친 작업의 세 값을 새 상태에 옮긴다([swing-database-tasks.md](../swing-database-tasks.md) "작업 변수") | 낮음 | 묻기 설정은 SWT 제품이나 손으로 고친 작업 파일에서만 온다(Swing에는 묻기 칸이 없음, D45로 묻지 않기 때문). 변수 편집은 43. 결정 2026-12-15(D45): 실행 때 묻지 않고, 저장된 값을 썼다고 실행 기록에 적는다(P46). 변수 편집 화면도 P46 |
| — | 작업 예약(스케줄러) | `DBTScheduler`(모델 인터페이스만) | 해당 없음 | 위 사실 3. 2026-11-12(`chromite/task-scheduling`, 앱 변경 #104) Chromite 고유의 저장된 작업 예약 실행을 더함: Database Tasks의 일정, Query Library 예약과 같은 스케줄러, Chromite가 켜져 있을 때만([task-scheduling.md](../task-scheduling.md)). `DBTScheduler`는 구현하지 않음. 서버 쪽 스케줄러 화면(`swing-job-schedulers.md`, `swing-sqlserver-agent.md`)은 따로 | — | |
| 44 | DB 도구 메뉴와 SQL 도구 마법사(Tools 하위 메뉴, 여러 객체 고르기, 설정, 결과 상태 페이지) | `tasks.ui` `ToolsRegistry`/`ExecuteToolHandler`, `tasks.ui.view` `DataSourceToolsContributor`, `tasks.sql.ui` `SQLToolTaskWizard` | 일부 | Maintenance 대화상자(`MaintenanceDialog`, `swing-admin-tools.md:13, 346-353`)가 PG(VACUUM·ANALYZE·REINDEX·CLUSTER), MySQL(ANALYZE·OPTIMIZE·CHECK·REPAIR), Oracle(통계·다시 작성·컴파일), SQL Server(다시 작성·재구성·통계·CHECKDB)를 덮는다(방언 `OP_*` 상수). **없는 것:** Oracle 구조 검증, DB2·Exasol·Altibase 도구(TRUNCATE, 트리거 켜기/끄기, MView 새로 고침은 2026-11-08 Object Explorer 메뉴로 더함, swing-explorer-object-actions.md "유지 관리 명령") | 중간 | DB별 `ext.*.ui` 조사와 겹침. 2026-11-08 다시 확인: Oracle 구조 검증(D-O20)과 Altibase TRUNCATE·MView 새로 고침·컴파일(D-A5·A6, `ObjectMaintenanceActions`)이 생김. DB2·Exasol 도구와 도구 옵션 화면은 없음. 제외 2026-12-15(X3): DB2·Exasol 도구 |
| 45 | 네이티브 백업·복원 PostgreSQL·MySQL/MariaDB(형식, 압축, 인코딩, 주요 옵션, 로그, 로컬 클라이언트) | `tasks.native.ui` `AbstractNativeToolWizard`, `NativeToolWizardDialog`, `ext.*.ui` 마법사 | 있음 | `NativeBackupRestoreDialog`, `swing-backup-restore.md:96-111` | 높음 | SQL Server 백업·복원은 Chromite에서 새로 만듦 |
| 46 | 네이티브 백업 고급: 스키마·테이블 고르기, 전체 클러스터 백업(`pgDatabaseBackupAll`, pg_dumpall), 도구 계정 따로, 추가 인수 | 같은 마법사의 객체 선택·설정 페이지 | 있음 | 2026-11-08 (`chromite/native-backup-advanced`) 백업·복원 대화상자의 개체 페이지(PostgreSQL 스키마·테이블, 클러스터 데이터베이스, 역할·테이블스페이스, MySQL 테이블), 백업 범위(pg_dumpall 전역 개체·전체 클러스터), 로컬 클라이언트 페이지의 도구 계정·추가 인수. 작업으로 저장·편집(`pgDatabaseBackupAll` 포함). [swing-backup-restore.md](../swing-backup-restore.md) "고급 백업·복원". 조사 당시: 없음 | 낮음 | 도구 계정 암호는 작업에 저장하지 않음(환경 변수로만 넘김) |
| 47 | 네이티브 클라이언트로 스크립트 실행(psql, mysql, sqlplus) | `AbstractNativeScriptExecuteWizard`, 작업 `pgScriptExecute`·`mysqlScriptExecute`·`oracleScriptExecute` | 있음(2026-11-08) | `NativeBackupRestoreDialog` 스크립트 방식(별도 세션 안내, 실행 전 명령줄 확인, 작업으로 저장), SQL*Plus는 암호를 표준 입력으로(명령 만들기만 확인, Instant Client 없음), [swing-database-tasks.md](../swing-database-tasks.md). 조사 당시: 일부 | 낮음 | 조사 당시 근거: MySQL 복원과 PostgreSQL 평문 복원이 같은 처리기를 쓴다(`NativeBackupRestoreDialog.java:516-521`). 임의 스크립트 실행 화면과 Oracle SQL*Plus 실행은 없음 |
| 48 | 네이티브 클라이언트 위치 고르기·더하기 | `NativeToolWizardDialog.NativeClientConfigDialog` | 있음 | `swing-backup-restore.md:106-111` | 낮음 | |

## 6. `cmp.simple.ui`

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 49 | 객체 비교(Compare/Migrate > Simple compare: 두 개 이상 객체의 속성·구조 비교 보고서, 파일 출력) | `CompareObjectsHandler`, `CompareObjectsWizard` (명령 `com.seizia.chromite.core.compare.simple`) | 일부(2026-11-08) | 조사 당시: swt-removal.md:110, `ui.swing`에서 `CompareObjects`·`cmp.simple` grep 0. 2026-11-08 Schema Compare(Tools > Compare Schemas…, 두 스키마의 구조 비교와 마이그레이션 스크립트, `cmp.simple`의 새 패키지 `tools.compare.schema`)를 더함([schema-compare.md](../schema-compare.md)). 여러 객체의 속성 보고서·HTML 파일 출력은 없음 | 중간 | Schema Compare는 SWT CE에 없던 기능(상용판 기능)이다. 결정 2026-12-15(D42): 보류 |

## 7. `net.ssh.ui`

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 50 | SSH 터널 설정(호스트·포트·사용자, 비밀번호/공개 키/에이전트, 비밀번호 저장, 구현 선택, Keep-alive·시간 초과, 로컬·원격 주소, 호스트 키 확인 건너뛰기, 터널 공유, Test tunnel) | `SSHTunnelDefaultConfiguratorUI` | 있음 | `SshTunnelPanel.java:47-63`, `swing-conn-advanced.md:94-103` | 높음 | |
| 51 | 점프 서버 목록 편집 | `SSHTunnelDefaultConfiguratorUI`의 점프 서버 표 | 있음 (2026-11-08). 조사 당시: 일부 | SSH 탭의 Jump servers → Edit…(`SshJumpServersDialog`: 추가·편집·삭제·순서, [swing-conn-advanced.md](../swing-conn-advanced.md) "SSH 점프 서버") | 낮음 | |
| 52 | 네트워크 프로필을 쓰는 연결의 SSH 자격 증명만 입력 | `SSHTunnelCredsOnlyConfiguratorUI` | 해당 없음 (2026-12-19 확인, 앱 변경 433. 그 전: 없음) | SWT 제품에서 이 화면은 열리지 않았다. `SSHTunnelConfiguratorUI`는 편집 의도가 `CREDENTIALS_ONLY`일 때만 이 화면을 만드는데, `263b8ddb45`에서 의도를 정하는 곳은 인증 방식 고르기(`AuthModelSelector.java`:287)뿐이고 연결 페이지의 의도는 늘 `DEFAULT`다(`ConnectionPageWithAuth.java`:150). SWT 네트워크 처리기 페이지는 프로필을 쓰면 칸을 끄고 프로필 설정을 보였다(`ConnectionPageNetworkHandler.java`:146-176). Swing도 프로필을 쓰면 칸을 끄고 프로필 이름을 보이고, 프로필 편집은 2026-11-08부터 있음(`NetworkProfilesDialog`). 모델은 연결할 때 프로필의 처리기로 연결의 처리기를 바꾼다(`DataSourceDescriptor.resolvePropertiesFromProfile`) | 낮음 | 연결할 때 프로필 처리기의 비밀번호를 묻는 질문은 있음(그 연결 한 번에만 씀, [swing-conn-advanced.md](../swing-conn-advanced.md) "SSH 터널 비밀번호를 물을 때") |
| 53 | SSH 터널 탐색기 보기(열린 터널 목록) | `SSHTunnelView` | 있음 (2026-12-16). 조사 당시: 없음 | Tools > SSH Tunnels…(`SshTunnelsDialog`, 모달 대화상자): 서버·사용자·점프 서버·로컬 포워딩·쓰는 연결, 1초마다·새로 고침. SWT에 없던 터널 닫기(쓰는 연결을 앱의 연결 끊기 흐름으로 끊음, 열린 트랜잭션은 한 번 물음). [swing-conn-advanced.md](../swing-conn-advanced.md) "SSH 터널 목록" | 낮음 | 결정 2026-12-15(D7): 도구 창이 아니라 대화상자, P32 |
| 54 | **JSch 구현의 호스트 키 확인 질문과 키보드 대화형(OTP) 입력** | `JSCHUIPromptProviderAdapterFactory` → `JSCHUIPromptProvider`(`org.eclipse.jsch.ui.UserInfoPrompter`, `promptYesNo` → `confirmAction`) | **수정함** (2026-11-07, [swing-auth-prompts.md](../swing-auth-prompts.md): `JschPromptAdapterFactory` → `JschUserInfoPrompter`). 조사 당시: 조용히 끊김 | 어댑터가 없어 `GeneralUtils.adapt`가 null을 주고 모델 기본 `JschUserInfo`를 쓴다(`JSCHSessionController.java:90-99`). 이것은 `promptYesNo`가 늘 false, 키보드 대화형 질문마다 저장된 비밀번호를 돌려준다(`:178-220`). 호스트 키 확인은 `StrictHostKeyChecking=ask`(`:126-151`) | 중간 | 결과: JSch를 고른 연결은 known_hosts에 없거나 바뀐 호스트에 묻지 않고 거절(연결 실패), OTP를 묻는 서버에는 로그인 불가. 확인을 건너뛰는 방향은 아니다. 기본 구현 SSHJ는 `KnownHostsVerifier`가 `getPlatformUI().confirmAction`을 써서 Swing에서도 묻는다(`KnownHostsVerifier.java:64-84`). JSch는 `runtime.feature`에 들어 있고 Swing 구현 콤보에 보인다(`SshTunnelPanel.java:116`) |

## 8. `ui.ai`

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 55 | AI 채팅 창(대화 목록, 새로·삭제, 제공자·모델 고르기, 연결 문맥, 함수 호출 허용) | `AIChatView`, `AIChatControl`, `AIFunctionAllowMenu` | 있음 | AI Assistant 도구 창(`AiAssistantPanel`, `ai-agent.md:521-575`). 에이전트 도구·확인·감사로 새로 설계 | 중간 | swt-removal.md:111은 낡음(위 사실 6) |
| 56 | 채팅 이미지 첨부·붙여넣기 | `AIImageAttachments*`, `AIImageClipboardTransfer` | 없음 | `AiAssistantPanel`에 `image`·`attach` grep 0 | 낮음 | 결정 2026-12-15(D51): 보류 |
| 57 | SQL 편집기 안 AI 번역(자연어 → SQL, `ui.ai.showCompletion`, SQL 편집기 메뉴·도구 막대) | `AITranslateHandler` | 의도적 제외 (2026-12-15, X46: 편집기 안 AI 번역 명령). 그 전: 일부 | "Ask AI About This Query"(`ai-agent.md:558`), 채팅의 `openInEditor` 도구(`ai-agent.md:575`). 편집기에서 바로 SQL을 만들어 넣는 명령은 없음 | 중간 | |
| 58 | **SQL 스크립트의 `@ai` 명령 실행 확인** | `ui.editors.sql` `UIServiceSQL.confirmQueryExecution`(SQL을 보여 주는 확인창), `ui.ai` `AIPreferencesInitializer` | 있음(2026-12-15, 앱 변경 393: Options > Chromite Agent > @ai 명령 탭의 확인 규칙 넷, [swing-sql-exec-safety.md](../swing-sql-exec-safety.md) "@ai 명령의 확인 규칙". 2026-11-07: 확인창에 SQL 표시, `SwingSqlService`. 기본값 초기화는 결정 D50으로 두지 않음) | `@ai` 명령은 모델에 남아 Swing 실행 엔진에서도 돈다(`model.ai/plugin.xml:60-64`, `SQLQueryExecuteJob.java:454-460`). AI가 만든 문장을 실행하기 전 `AIUtils.confirmExecutionIfNeeded`(`SQLCommandAI.java:167`) → `UIServiceSQL`이 없어 `confirmAction(제목, 메시지)`로 떨어진다(`AIUtils.java:342-345`): **실행할 SQL을 보여 주지 않고** "데이터를 바꿀 수 있다, 계속?"만 묻는다. 확인 규칙 설정 화면(`AIPreferencePageMain`)도 없다. 기본값 초기화가 없어져 `AI_SEND_TYPE_INFO`가 true→false(`AISchemaGenerationOptions.java:64`), `AI_CONFIRM_SQL`이 EXECUTE→CONFIRM(더 보수적) | 중간 | 사용자는 AI가 만든 DML·DDL을 보지 않고 승인하게 된다. 에이전트 채팅 경로(`AiConfirmationDialog`)와 다른 경로라 정책·감사를 거치지 않는다(실행은 일반 편집기 실행). 실제로 돌려 보지는 않았다. 결정 2026-12-15(D50): 만든다 P48. 2026-12-15(앱 변경 393): SWT `DefaultFormattingConfigurator`의 네 콤보(조회·데이터 변경·구조 변경·기타, 데이터 변경만 "수동 커밋으로 바꾸고 실행")를 옮김. 손대지 않은 규칙은 지금처럼 모두 묻는다(SWT 기본값은 조회만 묻지 않음). 로컬 가짜 AI 서버와 SQLite로 앱에서 확인 |
| 59 | AI 설정: 제공자 설정(OpenAI, Ollama, Copilot), ChatGPT 계정 로그인, 여러 프로필, 채팅 설정, 프롬프트 사용자 정의 | `AIPreferencePageEngines/Configuration/Chat/Prompts`, `OpenAiConfigurator`, `OpenAIAuthMethodDialog`, `CopilotConfigurator`, `AIProfileCreateDialog` | 일부 | Options > AI Assistant(`AiOptionsPage.java:154-260`): OpenAI·Ollama·Anthropic의 키·주소·모델·Test. **없는 것:** GitHub Copilot, ChatGPT 계정 로그인, 프로필, 프롬프트 편집 | 낮음 | 사용자 결정의 제공자는 Claude·OpenAI·Ollama(`ai-agent.md:21`). Copilot을 뺀다는 명시적 결정 문구는 없음. 2026-12-15 다시 확인: 2026-11-11 Google Gemini·vLLM 양식이 더해졌다(`AiOptionsPage.java`:112). 모델의 Copilot 엔진(`model.ai/plugin.xml`:22-26)은 Swing 제공자 목록(`AIAgentProviders`)에 없음. 없는 것은 그대로. 제외 2026-12-15(X57): Copilot, ChatGPT 계정 로그인. 결정 2026-12-15(D52): 보류(프로필, 프롬프트 편집) |
| 60 | 연결별 AI 설정(AI 사용 여부, 보낼 범위·테이블 고르기) | `PrefPageDataSourceAI`, `ScopeSelectorDialog`, `connectionPageConfigurator` | 의도적 제외 (2026-12-15, X47: 연결별 AI 범위). 그 전: 일부 | 연결별 도구 정책(`AiOptionsPage.java:409-476`). 범위 고르기는 도구 방식이라 해당 개념이 없음 | 낮음 | |
| 61 | DBeaver가 운영하는 AI 모델 카탈로그(dbeaver.com) | `model.ai` `AIModelCatalog`(설정 화면이 사용) | 의도적 제외 | `ai.md:7, 11, 67` | 낮음 | |

## 9. 디버거, Git, 개발자 도구, DataDam, GIS

| # | 기능 | SWT 출처 | 상태 | 근거 | 영향 | 비고 |
|---|---|---|---|---|---|---|
| 62 | PostgreSQL 프로시저 디버거(중단점, 단계 실행, 변수, 호출 스택, 디버그 구성·실행 바로 가기) | `debug.ui`, `debug.core`, `ext.postgresql.debug.ui/core` | 있음(2026-11-07) | 모델 복원(`debug.core`, `ext.postgresql.debug.core`), Swing `ProcedureDebuggerPanel`·`DebugStartDialog`·`DebugCommands`([procedure-debugger.md](../procedure-debugger.md)) | 낮음 | 디버그 구성·실행 바로 가기(Eclipse 실행 구성)는 옮기지 않고 Debug… 메뉴와 시작 대화상자로 바꿈. attach(Global) 모드는 SWT에서 꺼져 있던 것을 켬. Step Out은 pldbgapi에 없음. SWT에 없던 Oracle 디버거(`ext.oracle.debug.core`, DBMS_DEBUG, Step Out 있음)를 2026-11-07 더함 |
| 63 | Git 연동(프로젝트 공유, Git에서 프로젝트 가져오기, 커밋, 갱신, 기록, Repositories 보기) | `team.git.ui` (+EGit) | 의도적 제외 (2026-12-15, X53: 프로젝트 Git). 그 전: 없음(이식 대기) | swt-removal.md:109, build.md:82-85 | 낮음 | `git.feature`는 SWT 제품에 없었다. 삭제 결정 문서는 없음(위 사실 2). 2026-12-15 다시 확인: 프로젝트 Git은 그대로 없음. Chromite 고유의 Query Library가 Git 작업 사본 루트에서 상태·Pull·Commit &amp; Push를 시스템 `git`으로 한다(`QueryLibraryGit`, [swing-query-library.md](../swing-query-library.md) "공유 (④)") |
| 64 | 공간 데이터(GIS) 보기: 결과의 지도 보기(Leaflet, 타일 고르기, SRID), 기하 값 패널, GIS 환경설정 | `data.gis.view` `GeometryValueManager`, `results.geometry` 프레젠테이션, `PrefPageGIS` | 일부 (2026-11-08) | 결과 공간 보기 `ResultSetSpatialView`, 값 패널의 WKT([swing-result-charts-spatial.md](../swing-result-charts-spatial.md)). 조사 당시: 없음(swt-removal.md:106, `DBGeometry` grep 0) | 낮음 | 밑그림 없는 평면(폐쇄망), 타일 고르기·SRID 변환·GIS 환경설정 없음. 제외 2026-12-15(X56): 지도 타일. 결정 2026-12-15(D25): 보류(SRID 변환, GIS 환경설정) |
| — | 개발자 Test 메뉴(노드·연결 검증, 연결 스트레스 시험, 대화상자·아이콘·색 보기) | `ui.app.devtools` | 해당 없음 | `ui.test.feature`(테스트 제품)에만 포함 | — | |
| — | DataDam(프로젝트 공유·동기화, DataDam AI 엔진, MCP 연결) | `ui.datadam` | 해당 없음 | 어떤 피처에도 없음(telemetry.md "3. DataDam", swt-removal.md:29, 140) | — | 2026-12-19 모델 번들(`model.datadam`)과 `deps/datadam-api`를 지움([datadam-removal.md](../datadam-removal.md)) |

## 집계

| 상태 | 수 | 번호 |
|---|---|---|
| 있음 | 42 | 1, 2, 3, 4, 6, 7, 10, 11, 13, 14, 15, 16, 17, 18, 19, 23, 26, 27, 28, 29, 31, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43a, 45, 46, 47, 48, 50, 51, 53, 54, 55, 58, 62 |
| 일부 | 11 | 5, 8, 9, 12, 32, 33, 43, 44, 49, 59, 64 |
| 없음 | 3 | 20, 21, 56 |
| 의도적 제외 | 8 | 61, 2026-12-15 제외: 22, 24, 25, 30, 57, 60, 63 |
| 조용히 끊김 | 0 | 43a(2026-12-15 찾음)는 같은 날 있음이 됨. 조사 당시 54, 58: 54는 있음(수정함), 58은 일부를 거쳐 있음(2026-12-15) |
| 해당 없음 | 5 | 즐겨찾기, 작업 스케줄러, 개발자 Test 메뉴, DataDam, 52 |

22(자원 탐색기)는 2026-11-08 Scripts 도구 창으로 일부가 되었다([swing-scripts-explorer.md](../swing-scripts-explorer.md)).
64(GIS)는 2026-11-08 결과 공간 보기로 일부가 되었다([swing-result-charts-spatial.md](../swing-result-charts-spatial.md)).
29(데이터 검색)는 2026-11-08 옮겼고([swing-data-search.md](../swing-data-search.md)), 49는 Schema Compare로 일부가 되었다([schema-compare.md](../schema-compare.md)). 위 집계는 행 상태에서 다시 센 것이다.
조사 당시 없음 27개 중 63(Git)은 SWT 제품에도 없던 번들이라 실제 사용자 손실은 없다. 62(디버거)는 2026-11-07 옮겼다([procedure-debugger.md](../procedure-debugger.md)).
10, 11, 17은 2026-11-07 옮겼고 12는 일부가 되었다([swing-explorer-object-actions.md](../swing-explorer-object-actions.md)).
4, 6, 7, 16, 18, 19는 2026-11-08 있음, 5, 9는 일부가 되었고 12에 선택하여 복사·연결 복제를 더했다([swing-explorer-productivity.md](../swing-explorer-productivity.md)).
2026-11-08 devel(#165) 코드와 모든 행을 다시 대조해 위 집계를 행 상태로 다시 셌다. 그 전 집계 줄은 이미 바뀐 14·23·47·51·54(있음), 22·43·58(일부)를 옛 칸에 두고 있었다.
4는 기능 목록의 "선택 객체로 포함/제외 추가"가 없어 있음 → 일부, 8(탐색기 설정 일부)과 40(데이터 전송 설정 일부)은 없음 → 일부.
조사 당시 수는 있음 12, 일부 20, 없음 29, 조용히 끊김 2, 의도적 제외 1이었다.
2026-12-15 `736a275bb0` 코드와 다시 대조(앱 변경 353): 13 일부 → 있음, 32 없음 → 일부, 43a(조용히 끊김)를 새로 둠. 46은 행이 2026-11-08부터 있음인데 집계는 없음 칸에 두고 있었다(바로 앞 집계는 있음 29, 일부 22, 없음 12, 조용히 끊김 0, 의도적 제외 1, 계 64).
2026-12-15 앱 변경 360: 15 일부 → 있음(속성 하이퍼링크).
2026-12-15 사용자 결정(앱 변경 367, [swt-parity-audit.md](../swt-parity-audit.md) "결정한 것", "제외한 것"): 남은 빈자리 전부가 제외(X)에 드는 22·24·57·60(일부)과 25·30·63(없음)을 의도적 제외로 바꿨다. 결정(D)이나 제외가 일부만 덮는 행은 상태를 두고 비고에 적었다. 바로 앞 집계는 있음 32, 일부 22, 없음 9, 조용히 끊김 1, 의도적 제외 1이었다.
2026-12-15 앱 변경 411: 36, 37, 40 일부 → 있음(데이터 전송 남은 이식, 바로 앞 집계는 있음 36, 일부 16).
2026-12-16 앱 변경 428: 53 없음 → 있음(SSH 터널 목록, 바로 앞 집계는 있음 40, 없음 5).
2026-12-19 앱 변경 447: 42 일부 → 있음(Excel에서 열기, 바로 앞 집계는 있음 41, 일부 12).
2026-12-19 앱 변경 461: 52 없음 → 해당 없음(SWT 제품에서 열리지 않던 화면, 앱 변경 433에서 확인). 계 65 → 64, 해당 없음 4 → 5.

## 영향순 상위 10 (없음·일부·조용히 끊김)

이 영역에는 "높음"인 빈칸이 없다. 매일 쓰는 내보내기·가져오기·백업·탐색·SSH 설정은 옮겨졌다. 아래는 모두 "중간"이고, 조용히 끊긴 두 개를 앞에 두었다.

1. **(조용히 끊김) `@ai` 명령의 실행 확인에 SQL이 보이지 않음** (#58) — AI가 만든 DML·DDL을 내용 없이 승인. 확인 규칙 설정도 없음. 2026-11-07 확인 창에 SQL을 보임([swing-sql-exec-safety.md](../swing-sql-exec-safety.md)), 2026-12-15 확인 규칙 설정(앱 변경 393).
2. **(조용히 끊김) JSch SSH 구현의 호스트 키 질문·OTP 입력 없음** (#54) — JSch를 고른 연결은 새·바뀐 호스트에서 묻지 않고 실패, 2단계 인증 서버에 로그인 불가. 2026-11-07 수정함([swing-auth-prompts.md](../swing-auth-prompts.md)).
3. DB 객체 삭제(DROP) 명령 없음 (#11) — 2026-11-07 옮김([swing-explorer-object-actions.md](../swing-explorer-object-actions.md))
4. 객체 이름 복사·연결 복제·붙여넣기 없음 (#12) — 2026-11-07 이름 복사만 옮김(일부), 2026-11-08 선택하여 복사·연결 복제 옮김(붙여넣기 복제만 남음)
5. Generate SQL의 INSERT/UPDATE/DELETE/MERGE/JOIN/CALL/DROP 없음 (#17) — 2026-11-07 옮김(DROP은 삭제의 스크립트 미리 보기)
6. 저장한 작업(Task) 보기·재실행·실행 기록 없음 (#43), 데이터 전송을 작업으로 저장 없음 (#39) — 2026-11-08 #43 일부(Database Tasks, [swing-database-tasks.md](../swing-database-tasks.md)), #39 남음
7. DB 도구 일부 없음: TRUNCATE, 트리거 켜기/끄기, MView 새로 고침, DB2·Exasol·Altibase 도구 (#44) — 2026-11-08 TRUNCATE·트리거·MView·Altibase 도구 옮김, DB2·Exasol 남음
8. 데이터 검색(여러 테이블 값 찾기) 없음 (#29) — 2026-11-08 옮김([swing-data-search.md](../swing-data-search.md))
9. 객체 비교(Simple compare) 없음 (#49) — 2026-11-08 Schema Compare(구조 비교·마이그레이션 스크립트)를 더해 일부가 됨([schema-compare.md](../schema-compare.md))
10. 자원 탐색기(Scripts 폴더, 스크립트-연결 묶기, 연결별 최근 스크립트) 없음 (#22) — 2026-11-08 Scripts 도구 창으로 일부([swing-scripts-explorer.md](../swing-scripts-explorer.md)), 연결별 스크립트 목록 남음

그다음: 범용 새 객체 만들기 일부(#14, 2026-11-08 옮김 [swing-create-objects.md](../swing-create-objects.md)), 필터 편집(#4, 2026-11-08 옮김), 테이블 복사 고급 옵션(#36), 편집기 안 AI 번역(#57), 객체 편집기(#15, 편집기 영역과 겹침).

## 확인하지 못한 것

- 앱을 띄워 확인하지 않았다. #54(JSch)와 #58(`@ai`)은 코드 경로를 읽어 판단했다.
- #9의 큰 스키마 성능, #64의 결과 표 기하 값 표시는 확인하지 않았다.
- DB별 SWT UI(`ext.*.ui`)의 도구 화면과 SQL 편집기·결과 영역의 Generate SQL(결과 행)은 다른 영역 조사에 맡겼고, 여기서는 틀(#44, #17)만 보았다.

## 변경 이력

- 2026-11-08 devel(#165) 코드와 모든 행을 다시 대조(`chromite/audit-recount`): 4 있음 → 일부, 8·40 없음 → 일부, 13·38·44 비고 갱신, 집계를 행 상태로 다시 셈(있음 27, 일부 22, 없음 14, 의도적 제외 1, 조용히 끊김 0), 상위 10 목록에 고친 것 표시.
- 2026-11-08 `chromite/transfer-tasks`: 39·41 없음 → 있음, 43 근거 갱신(데이터 전송·SQL 스크립트 작업 편집). 집계: 있음 27 → 29, 없음 14 → 12.
- 2026-11-12 `chromite/task-scheduling`(앱 변경 #104): 작업 예약 행에 Chromite의 저장된 작업 예약 실행을 적음(상태는 해당 없음 그대로).
- 2026-12-15 `chromite/parity-recount-c`(앱 변경 353): 일부·없음 행과 남은 것을 적은 있음 행을 `736a275bb0` 코드와 다시 대조. 13 일부 → 있음(끌어서 이름 넣기), 32 없음 → 일부(항목 추가·제거·초기화는 2026-11-07부터 있었음),
  43a 새 행(조용히 끊김: 작업 변수 묻기를 읽지 않고, 편집해 저장하면 변수가 사라짐), 7·15·22·59·63 비고 갱신, 집계를 행 상태로 다시 셈(46을 있음 칸으로). 집계: 있음 29 → 31, 일부 22 → 22, 없음 12 → 10, 조용히 끊김 0 → 1, 의도적 제외 1, 계 64 → 65.
- 2026-12-15 `chromite/port-saved-task-variables-copy`(앱 변경 355): 43에 작업 복사(일부 그대로), 43a 편집 때 보존 고침(실행 때 묻기가 남아 조용히 끊김 그대로). 집계 변화 없음.
- 2026-12-15 `chromite/port-dashboard-chart-view-image`(앱 변경 364): 33 없음 → 일부(대시보드 차트 큰 창, 이미지 복사, PNG로 저장). 집계: 일부 22 → 23, 없음 10 → 9.
- 2026-12-15 `chromite/port-explorer-object-commands`(앱 변경 360, P02 W7): 11의 남은 것(열 삭제의 종속 개체, Script as의 DROP)을 옮겨 비고 갱신. 상태는 있음 그대로, 집계 변화 없음.
- 2026-12-15 `chromite/port-notification-settings`(앱 변경 379, D10·P34): 43에 작업 완료 소리(일부 그대로: 폴더·묶기·작업 변수 편집·최근 작업 메뉴가 남음). 43a는 작업 변수 묻기라 이 작업과 상관없어 그대로. 집계 변화 없음.
- 2026-12-15 `chromite/port-explorer-object-commands`(앱 변경 360, P02 W10): 15 일부 → 있음(속성 값의 객체 링크), 비고 갱신. 집계: 있음 31 → 32, 일부 23 → 22.
- 2026-12-15 `chromite/port-scripts-show-in-explorer`(앱 변경 366): 22에 시스템 탐색기에서 보기(Scripts 창 오른쪽 클릭 > Open Containing Folder). 새 파일·링크·파일 시스템 탐색기가 남아 일부 그대로, 집계 변화 없음.
- 2026-12-15 사용자 결정 기록(앱 변경 367, `chromite/parity-decisions-record`): 22·24·25·30·57·60·63 → 의도적 제외(22는 앱 변경 366 뒤 남은 것이 모두 X41), 결정·제외 비고(5, 8, 9, 14, 20, 21, 29, 32, 33, 38, 40, 42, 43, 43a, 44, 49, 53, 56, 58, 59, 64). 집계: 일부 22 → 18, 없음 9 → 6, 의도적 제외 1 → 8.
- 2026-12-15 `chromite/port-export-command`(앱 변경 371): 38 일부 → 있음(내보내기 출력 단계의 끝나면 명령 실행, 저장된 작업 편집 때 칸에 들어옴, 실행마다 승인). 집계: 있음 32 → 33, 일부 18 → 17.
- 2026-12-15 `chromite/port-explorer-filters-double-click`(앱 변경 369): 4 일부 → 있음(선택한 개체로 Hide / Show Only, 저장한 필터), 7 비고 갱신(연결 두 번 클릭 "최근 스크립트 열기", 있음 그대로). 집계: 있음 33 → 34, 일부 17 → 16.
- 2026-12-15 `chromite/port-mysql-column-order`(앱 변경 368): 26 없음 → 일부(MySQL·MariaDB·Firebird 열 위로 이동·아래로 이동). 집계: 일부 16 → 17, 없음 6 → 5.
- 2026-12-15 `chromite/port-saved-task-variables`(앱 변경 385, D45·D47·P46): 43에 최근 작업 메뉴와 작업 변수 편집(폴더·묶기가 남아 일부 그대로), 43a 조용히 끊김 → 있음(실행 때 묻지 않고 작업 로그에 저장된 값으로 쓴 변수 이름을 적음). 집계: 있음 34 → 35, 조용히 끊김 1 → 0.
- 2026-12-15 `chromite/port-ai-confirm-rule-settings`(앱 변경 393, P48·D50): 58 일부 → 있음(Options > Chromite Agent > @ai 명령 탭, 지금의 엄격한 기본값 유지). 집계: 있음 35 → 36, 일부 17 → 16.
- 2026-12-15 `chromite/port-data-transfer-leftovers`(앱 변경 411, P10): 36 일부 → 있음(새 테이블 속성 탭, 기존 테이블 고르기. 외래 키는 모델에 길이 없어 만들지 않음), 37 일부 → 있음(결과 표 마법사의 가져온 행·선택한 행·열, 동시에 읽는 테이블 수), 40 일부 → 있음(대체 출력 폴더, 다시 연결·작업 로그는 X51 제외). 집계: 있음 36 → 39, 일부 16 → 13.
- 2026-12-16 `chromite/port-column-order-top-bottom`(앱 변경 426, P28): 26 일부 → 있음(맨 위로·맨 아래로 이동, 여러 열을 함께 옮기기). 집계: 있음 39 → 40, 일부 13 → 12.
- 2026-12-16 `chromite/port-ssh-tunnel-list`(앱 변경 428, P32·D7): 53 없음 → 있음(Tools > SSH Tunnels… 대화상자, 터널 닫기는 쓰는 연결을 연결 끊기 흐름으로 끊음). 집계: 있음 40 → 41, 없음 5 → 4.
- 2026-12-19 `chromite/port-open-results-in-excel`(앱 변경 447, P43·D29): 42 일부 → 있음(결과 표 Open in Excel: 임시 .xlsx를 기본 앱으로 엶). 집계: 있음 41 → 42, 일부 12 → 11.
- 2026-12-19 문서 정리(앱 변경 461, 문서만): 52 없음 → 해당 없음. SWT `SSHTunnelCredsOnlyConfiguratorUI`는 편집 의도 `CREDENTIALS_ONLY`에서만 만들어지는데 SWT 제품에서 그 의도로 연 곳이 없었다(앱 변경 433 조사, P20 만들 것 없음).
  12 비고에 P02의 남은 것(붙여넣기로 DB 객체 복제)을 만들지 않기로 한 결정(2026-12-15, 앱 변경 387)을 적음(일부 그대로). 집계: 없음 4 → 3, 해당 없음 4 → 5(있음 42, 일부 11, 의도적 제외 8, 조용히 끊김 0, 계 64).
- 2026-12-19 9절 DataDam 줄 비고에 DataDam 삭제를 적음(작업 505, [datadam-removal.md](../datadam-removal.md)). 상태(해당 없음)와 집계는 바뀌지 않음.
