# PostgreSQL 계열 개체의 DDL: 이름 바꾸기 뒤의 정의

## 목적

개체 탐색기에서 함수·프로시저·트리거·인덱스·제약·이벤트 트리거·뷰나 그 테이블·스키마의 이름을 바꾼 뒤에도, 개체 세부 정보의 DDL 탭,
DDL 보기, Generate SQL의 DDL, 테이블 DDL, Modify(Script as ALTER)가 서버의 지금 이름을 쓰게 한다. 옛 이름이 남은 DDL을 복사해 실행하거나
Modify 창을 실행하면 옛 개체가 다시 만들어진다(`CREATE OR REPLACE FUNCTION public.옛이름`, 트리거는 새 이름을 지우고 옛 이름으로 만든다).
다른 연결이 개체를 지우거나 지우고 다시 만들어(새 OID) 모델이 둔 OID로 정의를 찾지 못하면, 글 `null` 대신 새로 고치라는 오류를 보인다(결함 503).
테이블 DDL의 덧붙임 부분(트리거, 규칙, 정책, 권한 등)을 읽지 못하면 말없이 빠뜨리지 않고 그 자리에 이유를 주석으로 쓰고 나머지를 이어 쓴다(결함 508).
KingbaseES·GaussDB 루틴도 PostgreSQL 루틴의 정의 필드를 써서 같은 규칙을 따르고(결함 532), OID로 정의를 찾지 못하면 같은 오류다(결함 534).

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreProcedure` | 정의(`pg_get_functiondef`, 집계 함수는 모델이 만든 글)를 `body`에 둠. 이름을 바꾸면(`setName`, 저장된 개체) 버리고, `OPTION_REFRESH`면 다시 읽음 |
| `ext.kingbase`, `ext.gaussdb` | `KingbaseProcedure`, `GaussDBProcedure` | 정의(KingbaseES는 `sys_get_functiondef`, 집계 함수는 `sys_aggregate`로 만든 글, GaussDB는 `pg_get_functiondef` 기록의 정의)를 `PostgreProcedure`의 `body`에 둠. 이름을 바꾸면 버리고(`PostgreProcedure.setName`), `OPTION_REFRESH`면 다시 읽음. 함수 정의를 OID로 찾지 못하면(KingbaseES는 NULL, GaussDB는 기록 대신 NULL) 같은 오류 |
| `ext.postgresql` | `PostgreTrigger` | 정의(`pg_get_triggerdef`)를 `body`에 둠. 이름을 바꾸면 버리고, `OPTION_REFRESH`면 다시 읽음 |
| `ext.postgresql` | `PostgreEventTrigger` | 모델이 카탈로그 행(`pg_event_trigger`: 이름, 사건, `evttags`의 `WHEN TAG IN (…)`, 함수)으로 만든 정의를 `body`에 둠. 이름을 바꾸면 버리고, `OPTION_REFRESH`면 다시 만듦 |
| `ext.postgresql` | `PostgreViewBase` | 정의(`pg_get_viewdef`로 만든 `CREATE … VIEW`)를 `source`에 둠. 원래부터 `OPTION_REFRESH`면 다시 읽고, 이제 이름을 바꾸면 버림 |
| `ext.postgresql` | `PostgreIndex` | 정의(`pg_get_indexdef`)를 `indexDDL`에 둠. `OPTION_REFRESH`면 다시 읽음 |
| `ext.postgresql` | `PostgreTableConstraintBase` | 정의(`CONSTRAINT 이름` + `pg_get_constraintdef`)를 `constrDDL`에 둠. `OPTION_REFRESH`면 다시 읽음 |
| `ext.postgresql` | `PostgreIndexManager`, `PostgreConstraintManager` | 테이블 DDL 안의 저장된 인덱스·제약 정의를 그 DDL의 옵션(새로 읽기 포함)으로 읽음. 키(기본 키·고유·배제 제약)나 그 인덱스의 이름 바꾸기가 실행되면 짝의 이름도 모델에서 바꿈(`ConstraintRenameCommand`·`IndexRenameCommand`의 `updateModel`) |
| `ext.postgresql` | `PostgreUtils.makeDefinitionNotFoundError`, `PostgreSQLMessages.error_definition_not_found` | 위 모델이 OID로 정의(이벤트 트리거는 상태·설명)를 찾지 못했을 때의 오류. 루틴·트리거·이벤트 트리거·뷰·인덱스·제약이 같은 오류를 낸다 |
| `ext.postgresql` | `PostgreTableManagerBase` | 테이블 DDL의 덧붙임 부분(설명, 열 저장 방식, 트리거, 규칙, 정책, 파티션, 권한)을 부분마다 따로 읽는다. 읽지 못한 부분(트리거·파티션은 하나하나)은 그 자리에 이유를 한 줄 주석으로 쓰고 뒤 부분을 이어 쓴다 |
| `model` | `SQLDatabasePersistActionComment.makeReadErrorComment` (`ext.postgresql` `PostgreProcedureManager`) | 위 한 줄 주석(`-- 부분 이름: 이유`). 모든 드라이버의 테이블 DDL과 함께 쓴다([table-ddl-read-errors.md](table-ddl-read-errors.md)). 함수 관리자의 DDL 권한 부분도 읽지 못하면 이 주석을 쓴다 |
| `ext.postgresql` | `PostgreSchema.ProceduresCache` | 루틴 노드의 새로 고침(`reloadObject`)이 스키마 안의 이름으로 행을 읽고 그중 인자 형식(`PostgreProcedure.hasSameSignature`)이 같은 오버로드를 고른다. 다시 읽은 매개변수도 받는다(`deepCopyCachedObject` → `setParametersFrom`). 없으면 일반 캐시가 null을 주어 노드가 빠진다 |
| `ext.postgresql` | `PostgreDataTypeCache.refreshObject`, `PostgreDataType.refreshObject` | 형식 노드의 새로 고침이 `pg_type` 행을 스키마와 이름으로 다시 읽고 OID 지도를 새 OID로 옮긴 뒤 멤버·열거 값·도메인 검사를 버린다 |
| `ext.postgresql` | `PostgreTrigger.refreshObjectState`, `PostgreEventTrigger.refreshObjectState` | 발동 상태를 테이블 + 이름(이벤트 트리거는 이름)으로 읽는다 |
| `ui.swing` | `SourceScripts` | Modify(Script as ALTER, Go to Source, Go to Error)의 정의를 `OPTION_REFRESH`로 읽음(`generateAlter`) |
| `ui.swing` | `ObjectDetailsPanel` | 열린 개체 세부 정보 문서는 위·아래 노드(스키마, 테이블, 제약, 인덱스 등)의 내비게이터 사건에 DDL 탭을 다시 읽음(그때 보이지 않으면 다시 보일 때) |

- `OPTION_REFRESH`(`DBPScriptObject`)는 DDL 생성기(`SQLGeneratorDDL`)가 늘 넣는 옵션이다. DDL 탭(`ObjectScripts.generateCreate`), DDL 보기,
  Generate SQL의 DDL이 이 생성기를 쓴다. Modify(`SourceScripts.generateAlter`)는 `OPTION_DDL_SOURCE`에 이 옵션을 더해 읽는다.
- 이름 바꾸기는 `SQLObjectEditor`의 `RenameObjectReflector`가 저장 뒤 `setName`을 부르고 탐색기 사건(`DBPEvent.RENAME` → 노드 갱신)을 보낸다.
  개체 자신의 문서는 이 사건에 탭을 다시 만들어 DDL을 생성기로 다시 읽는다.

## 설계 결정과 이유

- **원인.** 정의는 처음 읽을 때 서버에서 가져와 모델 객체에 두고 다시 쓴다. 이름 바꾸기는 모델에서 이름만 바꾸므로(`setName`, 캐시 키) 둔 정의에는
  옛 이름이 남는다. DDL 생성기는 새로 읽기(`OPTION_REFRESH`)를 청하지만 뷰만 따랐다(`PostgreViewBase`). 그래서 뷰의 DDL 탭은 맞고 함수·프로시저·
  트리거·인덱스·이벤트 트리거·제약은 옛 이름이었다. Modify는 새로 읽기를 청하지 않으므로 뷰도 정의를 그 전에 읽었으면 옛 이름이었다(코드로 확인; 시험에서는 열린 DDL 탭이 먼저 다시 읽어 드러나지 않았다).
- **두 길로 고친다.** (1) 개체 자신의 이름이 바뀌면 그 정의를 버린다(루틴, 트리거, 이벤트 트리거, 뷰: Modify가 있는 종류). 새로 읽기를 청하지
  않는 길(관리자가 둔 정의를 쓰는 곳)도 새 이름을 쓴다. 저장되지 않은 새 개체의 글(사용자가 쓴 정의, 틀)은 버리지 않는다. (2) DDL 생성기가 새로 읽기를 청하면 서버에서
  다시 읽는다(루틴, 트리거, 인덱스, 제약: 뷰가 이미 하던 것). 테이블·스키마 이름 바꾸기처럼 개체 자신이 아닌 이름이 바뀐 것도, 다른 곳에서 바뀐 것도
  DDL에 맞게 보인다. 새 옵션이나 새 새로 고침 길을 만들지 않고 DDL 생성기의 기존 옵션을 따른다.
- **테이블 DDL 안의 인덱스·제약.** 테이블 DDL은 저장된 인덱스·제약의 정의를 관리자가 빈 옵션으로 읽어 새로 읽기가 닿지 않았다. 테이블 DDL의 옵션을
  넘겨(제약은 `OPTION_EMBEDDED_SOURCE`와 그 DDL의 `OPTION_REFRESH`) 같은 규칙을 따른다. 트리거는 원래 테이블 DDL의 옵션으로 읽혔다.
- **열린 DDL 탭.** 개체 세부 정보 문서는 자기 노드나 바로 아래 자식의 사건에만 탭을 다시 만들어, 트리거 문서는 테이블의 이름 바꾸기를, 루틴 문서는
  스키마의 이름 바꾸기를, 테이블 문서는 Constraints 폴더 아래 제약의 이름 바꾸기를 모른 채 앞의 글을 보였다. 위·아래 노드의 사건이면 DDL 탭만 다시
  읽는다(보이는 중이면 바로, 다른 문서나 탭이 앞에 있으면 DDL 탭이 다시 보일 때: `DdlView`가 보이게 될 때 읽기를 확인한다). 목록 탭은 그대로다.
- **Modify도 새로 읽는다.** 위 (1)만으로는 테이블·스키마의 이름을 바꾼 뒤 그 아래 트리거·루틴·뷰의 Modify가 옛 이름을 썼다(위 개체의 이름 바꾸기는
  아래 개체의 정의를 버리지 않는다). 트리거의 Modify는 새 테이블에서 지운 뒤 옛 테이블에 만들다 실패해 트리거를 잃었다. 두 길을 견주었다. (가) 이름 바꾸기
  뒤 노드를 서버에서 다시 읽기: 탐색기의 이름 바꾸기 명령에만 닿고(속성 창, 다른 연결이 바꾼 이름은 남음), 스키마 이름 하나에 스키마 전체를 다시 읽는다.
  (나) Modify가 DDL 생성기처럼 새로 읽기를 청하기: Modify로 가는 모든 길(Modify, Script as ALTER, Go to Source, Go to Error)이 지나는
  `generateAlter` 한 줄이고, 모델은 이미 이 옵션을 따른다(결함 473). (나)를 골랐다. 이 옵션을 따르는 다른 모델(SQL Server 뷰, 일반 드라이버 뷰)도
  Modify에서 정의를 한 번 더 읽을 뿐 글은 같다.
- **키와 그 인덱스의 이름.** 서버는 기본 키·고유·배제 제약의 이름을 바꾸면 그 인덱스(`conindid`)도 같은 새 이름으로 바꾸고, 그 인덱스의 이름을 바꾸면
  제약도 바꾼다. 모델은 제약과 인덱스를 따로 두어(스키마의 제약 캐시, 인덱스 캐시) 탐색기의 Indexes(또는 Constraints) 목록이 새로 고침 전까지 옛 이름이었다.
  이름 바꾸기가 실행된 뒤(`updateModel`, 실패하거나 취소하면 부르지 않음) 짝을 OID로 찾아 이름, 캐시의 이름 키를 바꾸고 이름 바꾸기 사건을 보낸다(키를
  지울 때 인덱스를 빼는 앱 변경 382와 같은 자리). 외래 키의 `conindid`는 참조한 키의 인덱스라 뺀다. 테이블을 통째로 다시 읽지 않는다.
- **이벤트 트리거의 `WHEN TAG`.** 서버에는 이벤트 트리거의 정의를 쓰는 함수가 없어 모델이 글을 만든다. 그 글에 명령 태그 조건이 없어, Modify(지우고
  다시 만듦)를 실행하면 트리거가 그 사건의 모든 명령에 걸렸다. 목록을 읽는 질의(`pg_event_trigger.*`)에 이미 있는 `evttags`를 읽어
  `WHEN TAG IN ('…', …)`으로 쓴다. 새로 읽기면 글을 다시 만들어, 함수나 그 스키마의 이름이 바뀐 뒤에도 함수의 지금 이름을 쓴다(태그·사건·함수 OID는
  `ALTER EVENT TRIGGER`로 바꿀 수 없어 목록을 읽은 값이 서버와 같다).
- **다른 곳에서 지우거나 다시 만든 개체(결함 503).** 새로 읽기는 모델이 둔 OID로 읽는다. 다른 연결이나 스크립트가 개체를 지우거나 지우고 다시
  만들면 그 OID가 서버에 없고, PostgreSQL 17의 `pg_get_functiondef`·`pg_get_indexdef`·`pg_get_constraintdef`·`pg_get_viewdef`는 NULL을 주며
  트리거·이벤트 트리거의 질의는 행이 없다. 전에는 이것이 빈 정의로 읽혀 DDL 탭이 `null;`(트리거, 함수), `ADD CONSTRAINT 이름 null`(제약), 빈 글(인덱스)을
  보였고, 테이블 DDL에 `CONSTRAINT 이름 null`과 트리거마다 `null;`이, 구체화된 뷰 DDL에 인덱스 자리 `null;`이 들어갔다. 트리거의 Modify 글은
  `DROP TRIGGER IF EXISTS`만 담은 블록이라 실행하면 다시 만든 트리거를 지웠다. 이벤트 트리거는 목록에서 읽은 옛 정의를 그대로 보였다.
  - 두 길을 견주었다. (가) OID로 못 찾으면 이름(테이블 + 이름)으로 다시 읽기: 정의 글만 새 개체의 것이 되고 모델의 OID·함수·속성은 옛 값으로
    남아(개체 세부 정보의 속성 탭, 상태 읽기 `refreshObjectState`) 한 화면에 두 개체가 섞인다. 지우기만 한 개체에는 여전히 다른 처리가 필요하다.
    (나) 새로 고치라는 오류: 이 번들의 뷰가 이미 하던 것(정의가 없으면 `DBException`)이고, DDL 탭은 오류 문구를, Modify는 기존 오류 창을 보인다.
    탐색기의 새로 고침은 이름으로 다시 읽어 새 OID를 얻는다. (나)를 골랐다. 모델이 서버와 다르다는 것을 숨기지 않고, 새 화면 요소가 없다.
  - 오류 문구는 개체의 전체 이름과 "새로 고치십시오"를 앞에 둔다(DDL 탭의 한 줄 문구가 창 너비에서 잘려도 할 일이 보이게). 뷰의 "doesn't exist"도
    같은 문구로 바꿨다(다시 만든 뷰에 "없다"는 틀린 말이었다).
  - 부모의 DDL: 테이블 DDL 안의 제약·인덱스는 원래대로 관리자가 오류를 받아 모델이 만든 선언을 쓴다(`PostgreConstraintManager`,
    `PostgreIndexManager`). 트리거는 그 트리거 자리에 이유를 한 줄 주석으로 쓰고 이어 간다(아래 "테이블 DDL의 덧붙임 부분"). 뷰의 트리거와
    구체화된 뷰의 인덱스는 오류가 그대로 올라가 그 DDL 탭이 같은 오류를 보인다.
  - 규칙·정책은 정의를 목록 질의에서 함께 읽어 두고 OID로 다시 읽지 않으므로 이 오류가 없다(다른 곳에서 다시 만든 뒤에도 같은 글을 보인다).
- **테이블 DDL의 덧붙임 부분(결함 508).** 테이블 DDL은 `CREATE TABLE`과 인덱스 뒤에 설명, 열 저장 방식, 트리거, 규칙, 행 수준 보안과 정책, 파티션,
  권한을 덧붙인다(`PostgreTableManagerBase.addObjectExtraActions`). 부분마다 서버에서 목록이나 정의를 읽는데, 전에는 하나의 `try`가 모든 부분을
  감싸 한 부분이 실패하면 오류를 로그에만 남기고 그 뒤 부분을 모두 빠뜨렸다. DDL 탭은 오류 없이 끝나 완전해 보였다. 예: 규칙을 읽는 질의가 잠금
  시간 초과로 실패하면 규칙, `ENABLE ROW LEVEL SECURITY`, 정책, 권한이 말없이 없었다.
  - 부분마다 따로 잡는다. 실패한 부분은 그 자리에 `-- 부분 이름: 이유` 한 줄 주석을 쓰고(부분 이름은 그 부분의 머리 주석과 같은 글: `Table Rules`,
    `Table Policies`, `Permissions` 등), 뒤 부분을 이어 쓴다. 트리거와 파티션은 하나하나가 자기 정의를 읽으므로 하나씩 잡는다(트리거는 오류 문구가
    트리거를 가리키므로 문구만, 파티션은 파티션 이름을 앞에 둔다). 오류를 DDL 탭 전체의 오류로 올리지 않는 것은 읽은 부분까지 버리지 않기 위해서다.
  - 주석은 실행되지 않으므로 이 DDL을 실행해도 읽지 못한 부분만 빠진다. 새 테이블을 저장할 때(같은 단계를 지난다)도 주석은 실행 목록에서 빠진다.
  - 함수 관리자(`PostgreProcedureManager`)의 DDL 권한 부분도 같은 식으로 오류를 로그에만 남겼다. 같은 주석을 쓴다.
  - 같은 꼴을 다른 PostgreSQL DDL에서 찾아보았다. 뷰·구체화된 뷰(`PostgreViewBase`), 시퀀스(`PostgreSequence`), 함수(`PostgreProcedure`), 스키마
    (`PostgreSchema`, 안의 개체 포함)의 DDL은 덧붙임 부분의 오류를 잡지 않고 올려 DDL 탭이 오류를 보인다(말없이 빠지는 것은 없다). 뷰·구체화된 뷰·
    시퀀스 관리자의 덧붙임 단계는 서버를 읽지 않는다(설명만). 테이블 DDL 안의 제약·인덱스(`PostgreConstraintManager`, `PostgreIndexManager`)는 서버의
    정의를 읽지 못하면 모델이 만든 선언을 쓴다(위 "부모의 DDL").
- **노드 새로 고침은 OID가 아닌 이름으로 다시 읽는다(결함 509).** 결함 503은 "탐색기의 새로 고침은 이름으로 다시 읽어 새 OID를 얻는다"를 전제로
  했지만 종류마다 달랐다. 테이블·뷰·구체화된 뷰·시퀀스(테이블 캐시: `relnamespace` + `relname`), 트리거(`tgrelid` + `tgname`), 이벤트 트리거
  (`evtname`), 인덱스·제약(테이블을 통째로 다시 읽음)은 이름으로 읽었다. 루틴은 캐시의 다시 읽기 질의가 `p.oid=?`(`ProceduresCache.prepareLookupStatement`)여서
  다시 만든 루틴을 못 찾고 캐시에서 뺐다. 형식은 새로 고침이 `pg_type` 행을 읽지 않고 멤버·열거 값만 비워, 옛 OID로 다시 읽어 빈 정의(`AS ()`,
  `ENUM ()`)와 옛 도메인 검사를 보였다. 트리거·이벤트 트리거의 상태만 읽는 `refreshObjectState`도 옛 OID로 읽어 상태가 null이 되었다.
  - 루틴의 정체는 스키마 + 이름 + 입력 인자 형식(`proargtypes`: IN, INOUT, VARIADIC 인자의 형식 OID 순서)이다. 서버도 이 셋으로 오버로드를 가른다.
    이름으로 읽은 행 중 인자 형식이 같은 것만 받고, 없으면 지워진 것으로 본다. 같은 이름의 다른 오버로드를 받지 않는다(인자 이름·본문·반환 형식은
    정체가 아니어서 새 값을 받는다). 캐시 키(`f(int4)`)도 인자 형식으로 만들어 바뀌지 않는다.
  - 이 번들은 루틴 캐시의 `reloadObject`만 바꿨다. 일반 캐시의 개체 복사(`deepCopyCachedObject`)는 목록 필드를 건너뛰어 매개변수가 처음 읽은
    것으로 남으므로, 루틴 캐시에서만 매개변수를 새 루틴 것으로 바꾼다(일반 복사를 바꾸지 않은 이유는
    [navigator-refresh-dropped-object.md](navigator-refresh-dropped-object.md) "목록 필드는 복사하지 않는다").
  - 루틴이 서버에 없으면(같은 이름의 다른 오버로드만 남은 경우 포함) 일반 캐시(`JDBCObjectLookupCache.refreshObject`)가 null을 주어 노드가 빠진다
    (결함 512, [navigator-refresh-dropped-object.md](navigator-refresh-dropped-object.md)). 형식도 행이 없으면 null을 준다.
  - 형식은 일반 개체 캐시(`JDBCObjectCache`)라 다시 읽기 단계가 없다. 형식 캐시에 이름으로 한 행을 읽는 `refreshObject`를 두고, OID 지도
    (`dataTypeMap`, 열·인자 형식 찾기에 씀)의 키를 새 OID로 옮긴다. 별칭(serial 등)은 행이 없어 전처럼 둔다.
- **KingbaseES·GaussDB 루틴(결함 532).** 두 드라이버의 루틴(`KingbaseProcedure`, `GaussDBProcedure`)은 PostgreSQL 루틴을 물려받지만 `body` 필드를
  따로 선언해 부모의 필드를 가렸다. 부모의 `setName`은 부모의 필드만 버리고 두 클래스의 DDL은 자기 필드를 읽어, 이름을 바꾼 뒤 DDL 탭과 Modify가 옛
  이름을 썼다. 두 클래스의 DDL은 `OPTION_REFRESH`도 따르지 않아 스키마 이름 바꾸기나 다른 곳의 `ALTER` 뒤에도 처음 읽은 정의를 보였다. GaussDB는
  `getBody`·`setObjectDefinitionText`를 물려받아 부모의 필드를 썼으므로, 편집기가 넣은 글(새 루틴의 글 포함)을 관리자의 CREATE 문은 쓰지만 DDL 탭은
  보이지 않았다. 자기 필드(와 KingbaseES의 같은 `getBody`·`setObjectDefinitionText` 사본)를 지우고 부모의 필드를 쓴다. 두 클래스가 쓰는 DDL 글
  (KingbaseES의 `sys_get_functiondef`, GaussDB의 기록 자르기, 서버가 정의를 주지 않을 때의 선언)은 그대로이고, 버리고 다시 읽는 조건만 PostgreSQL과 같다.
  - KingbaseES 함수의 정의를 OID로 찾지 못하면(NULL) 글 `null` 대신 PostgreSQL과 같은 새로 고치라는 오류다(KingbaseES 집계 함수는 이미 그랬다).
    새로 읽기가 정의를 늘 다시 읽게 되어, 다른 곳에서 지운 루틴의 DDL 탭이 처음 읽은 글 대신 `null;`을 보이게 되기 때문이다.
  - GaussDB 함수도 정의가 NULL이면 같은 오류다(결함 534). 전에는 함께 읽어 둔 본문(`prosrc`)을 정의 자리에 써서, 다른 곳에서 지운 루틴의 DDL 탭이
    새로 읽기 뒤 `SELECT a + 1;`처럼 본문만 보였다. openGauss의 `pg_get_functiondef`는 OID의 `pg_proc` 행(과 그 스키마 행)이 없을 때만 기록 대신
    NULL을 주므로(`IsFunctionVisible`), NULL은 루틴이 서버에 없다는 뜻이다.
- **SqlMetadataRefresh와 겹치지 않는다.** 쿼리 창에서 `ALTER … RENAME`을 실행하면 앱이 그 노드를 서버에서 다시 읽는다(새 객체라 둔 정의가 없다). 이번
  고침은 개체 탐색기의 이름 바꾸기처럼 모델에서 이름만 바꾸는 길에 해당한다.

## upstream 대비 변경점

- upstream은 함수·트리거·인덱스·제약의 정의를 처음 읽은 뒤 이름이 바뀌어도, DDL 생성기가 새로 읽기를 청해도 다시 읽지 않았다. 테이블 DDL은 인덱스·제약
  정의를 빈 옵션으로 읽었다.
- upstream의 SWT 소스 탭은 정의를 새로 읽기 없이 읽었다. Chromite의 Modify는 새로 읽기를 더한다.
- upstream은 키나 그 인덱스의 이름을 바꾼 뒤 짝의 이름을 모델에서 바꾸지 않았고, 이벤트 트리거의 정의에 `WHEN TAG IN`을 쓰지 않았다.
- upstream은 OID로 정의를 찾지 못하면 빈 정의로 이어 글 `null`을 썼다(뷰만 오류). Chromite는 루틴·트리거·이벤트 트리거·뷰·인덱스·제약 모두
  새로 고치라는 오류를 내고, 테이블 DDL의 그런 트리거는 주석이 된다.
- upstream은 테이블 DDL의 덧붙임 부분 하나가 실패하면 로그에만 남기고 그 뒤 부분을 모두 빠뜨렸고, 함수 DDL의 권한도 그랬다. Chromite는 실패한 부분을
  주석으로 쓰고 나머지를 이어 쓴다.
- upstream의 KingbaseES·GaussDB 루틴은 `body` 필드를 따로 두어 이름 바꾸기와 새로 읽기가 정의에 닿지 않았고, GaussDB의 DDL 탭은 편집기가 넣은 글을
  보이지 않았다. Chromite는 PostgreSQL 루틴의 필드를 쓴다.

## 남은 것

- ~~트리거·이벤트 트리거의 Modify가 설명과 사용 안 함 상태를 잃음~~ 2026-12-19 결함 478이 고침: 설명과 발동 상태를 만든 뒤 다시 주고, 서버 14 이상의 보통
  트리거는 `CREATE OR REPLACE TRIGGER`로 바꾼다([swing-source-editor.md](swing-source-editor.md) "PostgreSQL 트리거·이벤트 트리거").
- 키와 인덱스의 짝 이름 바꾸기는 PostgreSQL의 규칙이다. 같은 관리자를 쓰는 다른 PostgreSQL 계열 서버(CockroachDB 등)에서는 확인하지 않았다.
- ~~다른 곳에서 지우고 다시 만든 함수의 노드를 새로 고치면 함수가 탐색기 목록에서 빠진다(옛 OID로 다시 읽어 없다고 봄). 스키마나 함수 폴더를
  새로 고치면 다시 나타난다. 결함 503 전부터 그랬다.~~ 2026-12-19 결함 509가 고침: 이름과 인자 형식으로 다시 읽는다(형식, 트리거 상태도).
- 개체 탐색기의 Refresh는 펼치지 않은 노드와 자식이 없는 노드(시퀀스, 인덱스, 제약, 트리거, 형식 등)에서 모델을 다시 읽지 않고 그리기만 한다
  (`ui.swing` `ObjectExplorerPanel.refreshSelection`). 그런 개체는 개체 세부 정보의 새로 고침이 다시 읽는다. 결함 509 범위 밖으로 보고했다.
- Greenplum의 함수 캐시(`ext.greenplum` `GreenplumFunctionsCache`)는 다시 읽기 질의를 따로 두어 여전히 OID로 읽는다. 결함 509 범위 밖으로 보고했다.
- ~~GaussDB 루틴의 정의가 NULL이면(`pg_get_functiondef`가 그 OID를 찾지 못함) 오류 대신 `prosrc`를 쓴다(upstream 그대로).~~ 2026-12-20 결함 534가
  고침: PostgreSQL·KingbaseES와 같은 새로 고치라는 오류다.
- `KingbaseProcedure`는 `kind`·`procSrc`, `GaussDBProcedure`는 `procSrc`를 따로 선언해 부모의 필드를 가린다. 부모에서 그 필드를 직접 읽는 메서드
  (`getKind`·`getProcedureType`·`getProcedureTypeName`, `getObjectDefinitionText`)를 두 클래스가 모두 덮어써 지금은 글이 틀리지 않는다(결함 532에서
  확인). 두 클래스의 `prokind`(글) 필드는 아무 곳에서도 읽지 않는다.
- 새 루틴(`new PostgreProcedure(schema)`, KingbaseES·GaussDB도)은 종류가 null이라 `getProcedureTypeName`과 DDL이 NullPointerException이다. 앱의
  New Procedure·New Function은 고정 틀을 쓰고 모델의 새 루틴을 만들지 않아(`SourceScripts.generateNew`, `NewObjectCommands`는 루틴을 뺌) 닿지 않는다.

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

## 확인 (2026-12-19, 결함 476)

PostgreSQL 17, 시험용 데이터베이스에 스키마, 기본 키·인덱스·트리거(`UPDATE OF`, `WHEN`)를 가진 테이블, 함수, 뷰, `WHEN TAG IN`이 있는 이벤트 트리거와
없는 이벤트 트리거(함수는 그 스키마)를 두었다. 트리거·함수·뷰·이벤트 트리거의 DDL 탭을 한 번 읽고 문서를 닫은 뒤, 앱에서 이름을 바꾸고(입력 창 → 스크립트
미리 보기 → 실행) 새로 고침 없이 개체 탐색기의 Modify를 열어 그 쿼리 창을 F5로 실행했다(DROP 확인 창은 실행). 두 번째 연결의 `pg_get_triggerdef`·
`pg_get_functiondef`·`pg_get_viewdef`·`pg_event_trigger`·`pg_constraint`와 견주었다.

- 고치기 전: 테이블 이름 바꾸기 뒤 트리거의 Modify가 `ON 스키마.옛테이블`로 만들다 실패해 트리거가 없어졌다. 스키마 이름 바꾸기 뒤 함수·뷰의 Modify가
  옛 스키마 이름으로 실패했고, 이벤트 트리거의 Modify는 지운 뒤 옛 스키마의 함수로 만들다 실패해 이벤트 트리거가 없어졌다. 이벤트 트리거의 DDL 탭과
  Modify에 `WHEN TAG IN`이 없었다. 기본 키 이름을 바꾼 뒤 모델과 탐색기의 Indexes 목록이 옛 이름이었고, 그 이름의 인덱스를 찾을 수 없었다.
- 고친 뒤: 위 Modify가 모두 서버의 지금 이름으로 실행되었고, 트리거·함수·뷰·이벤트 트리거가 남았다(두 번째 연결의 정의와 같음, 이벤트 트리거는
  `evttags`도 같음). 기본 키 이름을 바꾸자 Indexes 목록이, 그 인덱스 이름을 바꾸자 Constraints 목록이 서버와 같은 새 이름이었다. 트리거 자신의 이름
  바꾸기 뒤 Modify, 태그 없는 이벤트 트리거의 Modify, 연결을 끊고 다시 연결한 뒤의 목록·DDL 탭·Modify도 맞았다.

## 확인 (2026-12-19, 결함 503)

PostgreSQL 17, 시험용 데이터베이스에 테이블(검사 제약, 인덱스, 트리거 둘, 규칙, 정책), 함수, 뷰, 인덱스가 있는 구체화된 뷰, 이벤트 트리거를 두었다.
앱에서 각 개체의 DDL 탭을 한 번 읽고 문서를 닫은 뒤, 두 번째 연결(컨테이너의 psql)에서 한 트랜잭션으로 모두 지우고 같은 정의로 다시 만들었다(트리거 하나는
지우기만). 그 뒤 새로 고침 없이 DDL 탭을 다시 열고 Modify를 만들었고, 개체를 새로 고친 뒤 다시 읽었다.

- 고치기 전: 트리거 둘과 함수의 DDL 탭이 `null;`, 제약이 `ALTER TABLE … ADD CONSTRAINT t_v_check null;`, 인덱스 둘이 `;`, 구체화된 뷰가
  `-- View indexes:` 아래 `null;`, 테이블 DDL이 `CONSTRAINT t_v_check null`과 트리거 자리 `null;` 둘이었다. 뷰는 "View 'v' doesn't exist",
  이벤트 트리거는 옛 정의를 오류 없이 보였다. 트리거의 Modify 글은 `DO $chr$ BEGIN DROP TRIGGER IF EXISTS t_trg ON chr_503.t; END $chr$;`(만들기 없음),
  함수의 Modify 글은 비어 있었다.
- 고친 뒤: 트리거 둘·함수·뷰·구체화된 뷰(인덱스 때문)·인덱스 둘·제약·이벤트 트리거의 DDL 탭이 "스크립트를 생성할 수 없습니다. 서버에 t.t_trg 개체가
  없습니다. 새로 고치십시오(…)"였다(영어·한국어). 테이블 DDL은 제약을 모델의 선언(`CHECK (((v > 0)))`)으로, 인덱스를 모델의 선언으로 쓰고 트리거 자리에
  같은 문구의 주석 두 줄을 둔 채 규칙·정책까지 이어졌다. 트리거·함수·이벤트 트리거·뷰의 Modify는 스크립트를 만들지 않고 같은 문구의 오류 창을 띄웠다.
  규칙·정책은 전후 같다.
- 새로 고친 뒤(전후 같음): 트리거·뷰·인덱스·제약·이벤트 트리거·구체화된 뷰·테이블의 DDL 탭이 새 OID의 정의였고, 트리거·함수·이벤트 트리거의
  Modify 글도 맞았다. 함수 노드만 새로 고치면 함수가 목록에서 빠져(아래 "남은 것") 스키마를 새로 고친 뒤 읽었다. 연결을 끊고 다시 연결한 뒤에도
  DDL 탭이 맞았다.

## 확인 (2026-12-19, 결함 508)

PostgreSQL 17, 시험용 데이터베이스에 설명·열 설명·인덱스·트리거·규칙·행 수준 보안·정책을 가진 테이블 둘(`t`, `n`)을 두었다. 앱의 연결은 부트스트랩
질의 `SET lock_timeout = '3s'`를 썼다. 두 번째 연결(컨테이너의 psql)이 `t`에 `ACCESS EXCLUSIVE` 잠금을 쥔 동안 앱을 새로 띄워 `t`의 DDL 탭을 처음
열었다. 규칙 목록 질의(`pg_get_ruledef`)와 정책 목록 질의가 그 테이블을 잠그려다 잠금 시간 초과로 실패한다.

- 고치기 전: DDL 탭이 트리거에서 오류 없이 끝났다. 규칙, `ENABLE ROW LEVEL SECURITY`, 정책이 없었고 로그에만 `canceling statement due to lock timeout`이
  남았다.
- 고친 뒤: 트리거 뒤에 `-- Table Rules: SQL Error [55P03]: ERROR: canceling statement due to lock timeout`, `ENABLE ROW LEVEL SECURITY`,
  `-- Table Policies: …` 주석이 이어졌다. 잠금이 풀린 뒤 다시 연 DDL 탭과 연결을 끊고 다시 연결한 뒤의 DDL 탭은 규칙·정책까지 모두 있었다.
- 잠금 없는 테이블 `n`의 DDL은 고치기 전, 고친 뒤, 다시 연결한 뒤 글자 하나까지 같았다.
- 함수 관리자의 권한 부분은 코드로만 확인했다(함수의 DDL 탭은 모델의 정의를 쓰고 이 단계를 지나지 않는다).

## 확인 (2026-12-19, 결함 509)

PostgreSQL 17, 시험용 데이터베이스에 테이블(검사 제약, 인덱스, 트리거), 오버로드 둘(`f(int)`, `f(text)`), 함수 `g(int)`, 프로시저, 뷰, 구체화된 뷰,
시퀀스, 복합 형식, 열거 형식, 도메인, 이벤트 트리거를 두었다. 종류마다 앱에서 노드를 한 번 읽은 뒤 두 번째 연결(컨테이너의 psql)에서 한 트랜잭션으로
지우고 다르게 다시 만들었다(`f(int)`는 인자 이름과 본문, `g`는 `g(bigint)`로, 트리거·이벤트 트리거는 사용 안 함까지). 그 노드만 새로 고쳤다(개체 탐색기의
Refresh, 그것이 그리기만 하는 노드는 개체 세부 정보의 새로 고침) 뒤 모델의 OID, 트리, DDL 탭을 읽었다.

- 고치기 전: `f(int4)`, `g(int4)`, `p(int4)`가 모델에서 빠졌는데 트리에는 남았고, 그 노드의 DDL 탭은 옛 OID라 새로 고치라는 오류였다(다시 새로 고쳐도 같음).
  복합 형식은 옛 OID에 멤버가 없어 `CREATE TYPE chr_509.ct AS ();`, 열거 형식은 `ENUM ()`, 도메인은 옛 검사(`VALUE > 0`)였다. 트리거·이벤트 트리거의
  `refreshObjectState`는 상태를 O에서 null로 만들었다. 뷰·구체화된 뷰·시퀀스·트리거·이벤트 트리거·제약·인덱스는 새 OID와 새 정의였다.
- 고친 뒤: `f(int4)`가 새 OID, 매개변수 `b`, 본문 `b + 2`였고 `f(text)`는 그대로였다. `g(int4)`는 모델과 트리에서 빠졌고 `g(bigint)`를 받지 않았다(다시
  연결한 뒤 `g(int8)`로 나타남). 프로시저는 새 본문, 형식 셋은 새 멤버(`z date`), 새 값(`'c'`), 새 검사(`VALUE > 1`)였다. 트리거·이벤트 트리거의 상태는
  D였다. 나머지 종류는 전후 같다. `f(text)`만 다시 만들고 새로 고치면 `f(text)`만 새 OID였고 `f(int4)`는 그대로, `f(text)`를 지우고 새로 고치면 `f(text)`만
  빠졌다. 연결을 끊고 다시 연결한 뒤에도 목록과 DDL 탭이 맞았다.

## 확인 (2026-12-20, 결함 532)

KingbaseES·GaussDB 서버가 없어 PostgreSQL 17 시험용 데이터베이스에서 흉내 냈다. 두 클래스의 개체를 실제 `pg_proc` 행(캐시가 읽는 열)으로 만들고, 그
데이터베이스에 KingbaseES 카탈로그 이름(`sys_proc`, `sys_get_functiondef`, `sys_aggregate`, `sys_operator`, `sys_identify_object`,
`sys_catalog.sys_language`)을 PostgreSQL 카탈로그 위의 뷰·함수로, GaussDB의 기록(`(n,"정의")`)을 주는 `pg_get_functiondef`를 메타 세션이 먼저 찾는
스키마의 함수로 두었다. 앱 안에서 DDL 탭의 옵션(새로 읽기 포함)으로 정의를 읽었다: 처음, 서버에서 이름을 바꾸고 `setName`(이름 바꾸기 반영과 같음)을
부른 뒤, 서버에서 본문을 바꾼 뒤, 편집기처럼 글을 넣은 뒤(`setObjectDefinitionText`), 서버에서 지운 뒤, 새 루틴의 틀. 고치기 전·뒤 빌드에서 같은 순서다.

- 고치기 전: KingbaseES 함수·프로시저·집계 함수와 GaussDB 함수의 이름을 바꾼 뒤 DDL 글이 `-- DROP FUNCTION s.새이름(…)` 아래 `CREATE OR REPLACE
  FUNCTION s.옛이름(…)`이었다(새로 읽기여도). 서버에서 본문을 바꾸고 새로 읽어도 옛 본문이었다. GaussDB는 편집기가 넣은 글을 DDL이 보이지 않고
  (관리자의 `getBody`는 그 글), 새 루틴에 글을 넣어도 DDL은 틀이었다. 서버에서 지운 KingbaseES 함수는 새로 읽어도 처음 읽은 글이었다.
- 고친 뒤: 이름을 바꾼 뒤에는 새로 읽기와 관계없이 새 이름, 새로 읽기에서 바뀐 본문이었다. GaussDB DDL이 편집기의 글과 새 루틴의 글을 보였다. 지운
  KingbaseES 함수는 새로 고치라는 오류였다. 처음 읽은 정의, 새 루틴의 틀, KingbaseES에서 편집한 글은 전후 글자 하나까지 같았다.
- PostgreSQL 함수·프로시저·집계 함수의 DDL과 새 루틴의 틀은 전후 글자 하나까지 같았다. 종류를 주지 않은 새 루틴은 PostgreSQL·KingbaseES 모두 전후
  같은 NullPointerException이었다.
- KingbaseES·GaussDB 서버에서의 동작(`sys_get_functiondef`가 없는 OID에 NULL을 주는지, GaussDB 기록의 꼴, 화면의 DDL 탭)은 확인하지 못했다.

## 확인 (2026-12-20, 결함 534)

GaussDB·KingbaseES 서버가 없어 결함 532처럼 PostgreSQL 17 시험용 데이터베이스에서 흉내 냈다. GaussDB 루틴을 실제 `pg_proc` 행으로 만들고, GaussDB의 기록을 주는
`pg_get_functiondef`(정의가 NULL이면 NULL)를 메타 세션이 먼저 찾는 스키마의 함수로 두었다. DDL 탭의 옵션(새로 읽기 포함)으로 읽었다. 고치기 전·뒤 빌드에서
같은 순서다.

- 고치기 전: 서버에서 지운 GaussDB 함수, 지우고 다시 만든 함수(새 OID)의 DDL이 새로 읽기 뒤 `-- DROP FUNCTION s.f(int4);` 아래 `SELECT a + 1;`(본문)이었다.
- 고친 뒤: 두 경우 모두 PostgreSQL·KingbaseES 함수와 같은 새로 고치라는 오류였고, 새로 읽기 없이 다시 읽어도 같은 오류였다. 처음 읽은 정의와 새 루틴의
  틀은 전후 글자 하나까지 같았다. PostgreSQL 함수의 DDL도 전후 같았다.
- 같은 실행에서 KingbaseES 집계 함수의 읽기 오류도 확인했다([postgresql-schema-ddl.md](postgresql-schema-ddl.md) "집계 함수의 읽기 오류"). 메타 세션이
  먼저 찾는 스키마에 두 줄 오류를 내는 `pg_aggregate`·`sys_aggregate` 뷰를 두었다. 고치기 전 KingbaseES DDL은 `-- Aggregate function …`,
  `-- ERROR: …` 아래 오류의 둘째 줄이 주석 밖에 남고 끝에 `;`가 붙었다. 고친 뒤에는 PostgreSQL 집계 함수의 DDL과 글자 하나까지 같았다(한 줄 주석, 구분자
  없음). 오류가 사라진 뒤 새로 읽기는 전후 같은 정의였다.
- GaussDB·KingbaseES 서버에서의 동작(화면의 DDL 탭, Huawei GaussDB가 openGauss와 같이 NULL을 주는지, KingbaseES 오류 글의 꼴)은 확인하지 못했다.

## 변경 이력

- 2026-12-19 최초 작성: 정의를 이름 바꾸기에서 버리고 DDL 생성기의 새로 읽기에서 다시 읽음, 테이블 DDL의 인덱스·제약, 열린 DDL 탭의 위·아래 노드 사건 (결함 473,
  `chromite/defect-473-ddl-after-rename`)
- 2026-12-19 Modify가 정의를 새로 읽음, 키와 그 인덱스의 이름 바꾸기를 서로 모델에 반영, 이벤트 트리거 정의의 `WHEN TAG IN` (결함 476,
  `chromite/defect-476-pg-rename-leftovers`)
- 2026-12-19 "남은 것"의 트리거·이벤트 트리거 Modify 항목을 고침으로 표시 (결함 478, `chromite/defect-478-pg-trigger-modify`)
- 2026-12-19 OID로 정의를 찾지 못한 루틴·트리거·이벤트 트리거·뷰·인덱스·제약은 새로 고치라는 오류, 테이블 DDL의 그런 트리거는 주석 (결함 503,
  `chromite/defect-503-trigger-ddl-null`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 개체의 DDL 탭·DDL 보기·
  Generate SQL ▸ DDL·테이블 DDL·구체화된 뷰 DDL·스키마 DDL(중첩 개체 포함)·Modify·스키마 비교(지워진 개체를 읽을 때)
- 2026-12-19 테이블 DDL의 덧붙임 부분을 부분마다 따로 읽고, 읽지 못한 부분은 이유를 주석으로 쓰고 나머지를 이어 씀(함수 DDL의 권한 포함) (결함 508,
  `chromite/defect-508-pg-table-ddl-extras`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 테이블·외부 테이블·파티션의 DDL 탭·
  DDL 보기·Generate SQL ▸ DDL(파티션 포함)·스키마 DDL·새 테이블 저장
- 2026-12-19 노드 새로 고침이 루틴은 이름과 인자 형식으로, 형식은 이름으로 다시 읽고 없는 루틴은 노드를 뺌, 트리거·이벤트 트리거 상태를 이름으로 읽음 (결함 509,
  `chromite/defect-509-pg-refresh-recreated`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 루틴·형식 노드의 새로 고침,
  그 DDL 탭·Modify, 트리거·이벤트 트리거의 상태 읽기, Greenplum 함수의 새로 고침(다시 읽기 질의는 그대로 OID)
- 2026-12-19 읽지 못한 부분의 주석 함수를 `model`의 `SQLDatabasePersistActionComment.makeReadErrorComment`로 옮김. 테이블 DDL의 앞부분(제약, 검사
  제약, 외래 키, 인덱스)도 같은 주석을 씀([table-ddl-read-errors.md](table-ddl-read-errors.md)) (결함 511, `chromite/defect-511-table-ddl-silent-drop`)
- 2026-12-19 루틴 캐시의 `refreshObject` 덮어쓰기를 지움: 일반 캐시가 서버에 없는 개체에 null을 준다 (결함 512,
  `chromite/defect-512-refresh-dropped-object`, [navigator-refresh-dropped-object.md](navigator-refresh-dropped-object.md)). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 계열 루틴 노드의 새로 고침
- 2026-12-20 KingbaseES·GaussDB 루틴이 PostgreSQL 루틴의 `body`를 씀: 이름 바꾸기 뒤 버리고 새로 읽기에서 다시 읽음, GaussDB DDL이 편집기의 글을
  보임, OID로 찾지 못한 KingbaseES 함수 정의는 오류 (결함 532, `chromite/defect-532-kingbase-gaussdb-body-field`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: KingbaseES·GaussDB 루틴의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·Modify·스키마 DDL, 그 루틴의 저장(관리자의 CREATE 문)
- 2026-12-20 GaussDB 함수 정의를 OID로 찾지 못하면(`pg_get_functiondef`가 NULL) 본문 대신 새로 고치라는 오류 (결함 534,
  `chromite/defect-534-gaussdb-kingbase-read-errors`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: GaussDB 루틴의 DDL 탭·DDL 보기·
  Generate SQL ▸ DDL·Modify·스키마 DDL
