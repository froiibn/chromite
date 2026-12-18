# PostgreSQL 계열 개체의 DDL: 이름 바꾸기 뒤의 정의

## 목적

개체 탐색기에서 함수·프로시저·트리거·인덱스·제약·이벤트 트리거·뷰나 그 테이블·스키마의 이름을 바꾼 뒤에도, 개체 세부 정보의 DDL 탭,
DDL 보기, Generate SQL의 DDL, 테이블 DDL, Modify(Script as ALTER)가 서버의 지금 이름을 쓰게 한다. 옛 이름이 남은 DDL을 복사해 실행하거나
Modify 창을 실행하면 옛 개체가 다시 만들어진다(`CREATE OR REPLACE FUNCTION public.옛이름`, 트리거는 새 이름을 지우고 옛 이름으로 만든다).

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreProcedure` | 정의(`pg_get_functiondef`, 집계 함수는 모델이 만든 글)를 `body`에 둠. 이름을 바꾸면(`setName`, 저장된 개체) 버리고, `OPTION_REFRESH`면 다시 읽음 |
| `ext.postgresql` | `PostgreTrigger` | 정의(`pg_get_triggerdef`)를 `body`에 둠. 이름을 바꾸면 버리고, `OPTION_REFRESH`면 다시 읽음 |
| `ext.postgresql` | `PostgreEventTrigger` | 모델이 이름·사건·함수로 만든 정의를 `body`에 둠. 이름을 바꾸면 버림(다음 읽기에서 새 이름으로 다시 만듦) |
| `ext.postgresql` | `PostgreViewBase` | 정의(`pg_get_viewdef`로 만든 `CREATE … VIEW`)를 `source`에 둠. 원래부터 `OPTION_REFRESH`면 다시 읽고, 이제 이름을 바꾸면 버림 |
| `ext.postgresql` | `PostgreIndex` | 정의(`pg_get_indexdef`)를 `indexDDL`에 둠. `OPTION_REFRESH`면 다시 읽음 |
| `ext.postgresql` | `PostgreTableConstraintBase` | 정의(`CONSTRAINT 이름` + `pg_get_constraintdef`)를 `constrDDL`에 둠. `OPTION_REFRESH`면 다시 읽음 |
| `ext.postgresql` | `PostgreIndexManager`, `PostgreConstraintManager` | 테이블 DDL 안의 저장된 인덱스·제약 정의를 그 DDL의 옵션(새로 읽기 포함)으로 읽음 |
| `ui.swing` | `ObjectDetailsPanel` | 열린 개체 세부 정보 문서는 위·아래 노드(스키마, 테이블, 제약, 인덱스 등)의 내비게이터 사건에 DDL 탭을 다시 읽음(그때 보이지 않으면 다시 보일 때) |

- `OPTION_REFRESH`(`DBPScriptObject`)는 DDL 생성기(`SQLGeneratorDDL`)가 늘 넣는 옵션이다. DDL 탭(`ObjectScripts.generateCreate`), DDL 보기,
  Generate SQL의 DDL이 이 생성기를 쓴다. Modify(`SourceScripts.generateAlter`)는 이 옵션 없이 `OPTION_DDL_SOURCE`로 읽는다.
- 이름 바꾸기는 `SQLObjectEditor`의 `RenameObjectReflector`가 저장 뒤 `setName`을 부르고 탐색기 사건(`DBPEvent.RENAME` → 노드 갱신)을 보낸다.
  개체 자신의 문서는 이 사건에 탭을 다시 만들어 DDL을 생성기로 다시 읽는다.

## 설계 결정과 이유

- **원인.** 정의는 처음 읽을 때 서버에서 가져와 모델 객체에 두고 다시 쓴다. 이름 바꾸기는 모델에서 이름만 바꾸므로(`setName`, 캐시 키) 둔 정의에는
  옛 이름이 남는다. DDL 생성기는 새로 읽기(`OPTION_REFRESH`)를 청하지만 뷰만 따랐다(`PostgreViewBase`). 그래서 뷰의 DDL 탭은 맞고 함수·프로시저·
  트리거·인덱스·이벤트 트리거·제약은 옛 이름이었다. Modify는 새로 읽기를 청하지 않으므로 뷰도 정의를 그 전에 읽었으면 옛 이름이었다(코드로 확인; 시험에서는 열린 DDL 탭이 먼저 다시 읽어 드러나지 않았다).
- **두 길로 고친다.** (1) 개체 자신의 이름이 바뀌면 그 정의를 버린다(루틴, 트리거, 이벤트 트리거, 뷰: Modify가 있는 종류). Modify처럼 새로 읽기를
  청하지 않는 길도 새 이름을 쓴다. 저장되지 않은 새 개체의 글(사용자가 쓴 정의, 틀)은 버리지 않는다. (2) DDL 생성기가 새로 읽기를 청하면 서버에서
  다시 읽는다(루틴, 트리거, 인덱스, 제약: 뷰가 이미 하던 것). 테이블·스키마 이름 바꾸기처럼 개체 자신이 아닌 이름이 바뀐 것도, 다른 곳에서 바뀐 것도
  DDL에 맞게 보인다. 새 옵션이나 새 새로 고침 길을 만들지 않고 DDL 생성기의 기존 옵션을 따른다.
- **테이블 DDL 안의 인덱스·제약.** 테이블 DDL은 저장된 인덱스·제약의 정의를 관리자가 빈 옵션으로 읽어 새로 읽기가 닿지 않았다. 테이블 DDL의 옵션을
  넘겨(제약은 `OPTION_EMBEDDED_SOURCE`와 그 DDL의 `OPTION_REFRESH`) 같은 규칙을 따른다. 트리거는 원래 테이블 DDL의 옵션으로 읽혔다.
- **열린 DDL 탭.** 개체 세부 정보 문서는 자기 노드나 바로 아래 자식의 사건에만 탭을 다시 만들어, 트리거 문서는 테이블의 이름 바꾸기를, 루틴 문서는
  스키마의 이름 바꾸기를, 테이블 문서는 Constraints 폴더 아래 제약의 이름 바꾸기를 모른 채 앞의 글을 보였다. 위·아래 노드의 사건이면 DDL 탭만 다시
  읽는다(보이는 중이면 바로, 다른 문서나 탭이 앞에 있으면 DDL 탭이 다시 보일 때: `DdlView`가 보이게 될 때 읽기를 확인한다). 목록 탭은 그대로다.
- **SqlMetadataRefresh와 겹치지 않는다.** 쿼리 창에서 `ALTER … RENAME`을 실행하면 앱이 그 노드를 서버에서 다시 읽는다(새 객체라 둔 정의가 없다). 이번
  고침은 개체 탐색기의 이름 바꾸기처럼 모델에서 이름만 바꾸는 길에 해당한다.

## upstream 대비 변경점

- upstream은 함수·트리거·인덱스·제약의 정의를 처음 읽은 뒤 이름이 바뀌어도, DDL 생성기가 새로 읽기를 청해도 다시 읽지 않았다. 테이블 DDL은 인덱스·제약
  정의를 빈 옵션으로 읽었다.

## 남은 것

- 테이블·스키마의 이름을 바꾼 뒤, 그 아래 트리거·루틴의 DDL 탭을 읽지 않고 곧바로 Modify를 열면 옛 테이블·스키마 이름이 남는다(Modify는 새로 읽기를 청하지
  않고, 위 노드의 이름 바꾸기는 아래 개체의 정의를 버리지 않는다). 트리거의 Modify는 새 테이블에서 지운 뒤 옛 테이블에 만들려다 실패한다. 고치려면 이름
  바꾸기 뒤 노드를 서버에서 다시 읽거나(앱이 다른 저장 뒤에 하는 `DBNNode#refreshNode`) Modify가 새로 읽기를 청해야 하며, 둘 다 `ui.swing`의 명령 흐름이다.
- 이벤트 트리거의 정의는 모델이 만든 글이라 `WHEN TAG IN (…)` 조건을 담지 않는다(이름과 상관없는 기존 동작).

## 확인 (2026-12-19, 결함 473)

PostgreSQL 17, 시험용 데이터베이스에 함수, 프로시저, 다른 스키마의 함수, 뷰, 구체화된 뷰, 트리거, 인덱스, 시퀀스, 이벤트 트리거를 두고 앱(개체 탐색기의
이름 바꾸기: 입력 창 → 스크립트 미리 보기 → 실행)에서 각각 이름을 바꾼 뒤 열린 문서의 DDL 탭을 새로 고치지 않고 읽었다. 두 번째 연결의
`pg_get_functiondef`·`pg_get_viewdef`·`pg_get_triggerdef`·`pg_get_indexdef`와 견주었다.

- 고치기 전: 함수·프로시저·트리거·인덱스·이벤트 트리거의 DDL 탭이 옛 이름이었다(`CREATE OR REPLACE FUNCTION public.chr_473_fn(…)` 등).
  Modify는 함수·프로시저를 옛 이름으로 `CREATE OR REPLACE`했고, 트리거·이벤트 트리거는 새 이름을 지우고 옛 이름으로 만들었다. 테이블 이름 바꾸기 뒤
  트리거·인덱스, 스키마 이름 바꾸기 뒤 함수의 DDL 탭과 테이블 DDL이 옛 테이블·스키마 이름이었다. 뷰·구체화된 뷰·시퀀스는 맞았다.
- 기본 키 제약: 제약 고침이 없는 중간 빌드에서 이름을 바꾸자 제약의 DDL 탭과 테이블 DDL이 옛 제약 이름이었다.
- 고친 뒤: 위 DDL 탭, Modify, 테이블 DDL이 모두 두 번째 연결의 정의와 같은 이름이었다. 테이블·스키마 이름을 바꿀 때 열려 있던(앞에 없던) 트리거·인덱스·
  함수 문서도 다시 보일 때 새 이름이었고, 열린 테이블 문서는 제약·인덱스 이름 바꾸기 뒤 새 이름이었다. 문서를 열지 않은 채 이름을 바꾸고 곧바로 연
  Modify(뷰, 함수, 트리거, 이벤트 트리거)도 새 이름이었다. 연결을 끊고 다시 연결한 뒤에도 같았다. 시퀀스와 뷰의 DDL 탭은 전후 같다.

## 변경 이력

- 2026-12-19 최초 작성: 정의를 이름 바꾸기에서 버리고 DDL 생성기의 새로 읽기에서 다시 읽음, 테이블 DDL의 인덱스·제약, 열린 DDL 탭의 위·아래 노드 사건 (결함 473,
  `chromite/defect-473-ddl-after-rename`)
