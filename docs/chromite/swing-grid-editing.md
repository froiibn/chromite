# Swing 결과 그리드 편집 (저장하고 커밋, 형식별 편집기, 행·셀 명령, 붙여넣기, LOB, JSON·XML, 고급 복사)

## 목적

SWT 결과 뷰어의 편집 기능 중 Swing 결과 그리드(G단계, [swing-frontend.md](swing-frontend.md) "구현 현황 — G단계")에 없던 것을 옮긴다.
SWT 대조 4순위 B3 작업이고 대상 항목은 다음과 같다([swt-parity/B-editors.md](swt-parity/B-editors.md), [swt-parity/D-db-specific.md](swt-parity/D-db-specific.md)).

| 항목 | 내용 |
|---|---|
| B-R20 | 저장하고 커밋, 변경 스크립트 보기, 자식 행과 함께 지우기(연쇄 삭제, 2026-12-19) |
| B-R21 | 행 복제, 위·아래 행 값 복사, 기본값으로, 셀 되돌리기, 실행 취소·다시 실행 |
| B-R16 | 고급 복사(설정 대화상자), JSON·XML·HTML·SQL INSERT 복사, 여러 칸 붙여넣기, 특수 붙여넣기 |
| B-R14 | 날짜·시각 선택기, 불리언 편집기, LOB 파일에서 불러오기·파일로 저장 |
| B-O6, B-O7 | JSON·XML 값 편집기(정리·검사) |
| D-P28, D-M18 | ENUM 열 콤보 편집(PostgreSQL ENUM 형식, MySQL/MariaDB `ENUM`) |

사용자 규칙 "트랜잭션 안전"(묻지 않고 커밋·롤백하지 않음)과 "변경을 실행하는 확인은 Cancel이 기본 단추"를 따른다.

## 구조

아래 표의 마지막 줄(모델 번들)을 빼면 모두 `com.seizia.chromite.ui.swing` 번들이다. 새 번들·새 의존은 없다(PostgreSQL·MySQL 모델 번들 의존은 원래 있었다).

| 클래스 | 새/변경 | 역할 |
|---|---|---|
| `ResultSetGrid` | 변경 | 저장하고 커밋 단추·메뉴, 변경 미리 보기, 행·셀 명령과 단축키, 붙여넣기, 불리언·ENUM 편집기(`ChoiceCellEditor`), 글자 편집기의 날짜 선택 단추, 줄바꿈이 있는 칸 → 값 패널(2026-12-19) |
| `ResultSetRecordView` | 변경(2026-12-19) | 줄바꿈이 있는 값 → 값 패널("줄바꿈이 있는 값") |
| `ResultSetEditModel` | 변경 | LOB 열 편집(읽지 않은 값), ENUM 값, 실행 취소 기록, 행 복제, 위·아래 값 복사, 기본값, 셀 되돌리기 |
| `ResultSetEditPersister` | 변경 | 저장하고 커밋(같은 Job에서 커밋), 커밋 오류를 따로 넘김, 생성된 키가 행 위치(ROWID)이면 그 위치로 새 행의 키 값을 읽음(2026-12-06) |
| `ResultSetGridReceiver` | 변경 | 편집할 수 있는 결과의 ENUM 값을 Job 스레드에서 읽어 넘김, LOB 값 객체로 받은 열을 알림 |
| `ResultSetViewerPanel` | 변경 | LOB 칸 F2·두 번 누르기 → 값 패널, 파일에서 불러오기·파일로 저장(메뉴, 값 패널 단추), 레코드 보기는 LOB를 칸에서 고치지 않음, 레코드 보기의 줄바꿈이 있는 값 → 값 패널(2026-12-19) |
| `ResultSetValuePanel` | 변경 | 글자 LOB 편집, JSON·XML 정리(Format)와 검사, 파일 단추 자리 |
| `ResultSetCellContent` | 변경 | 칸 값 전체를 파일로 쓰기, 글자 내용 판단 |
| `ResultSetCopyFormats` | 변경 | JSON·XML·HTML·SQL INSERT 형식, 고급 복사 대화상자, 결과 표 복사의 글자·HTML 표와 전송 처리기(2026-11-28, "엑셀로 붙여넣는 복사") |
| `ResultSetDateTimePicker` | 새 | 날짜·시각 선택 대화상자(쿼리 매개변수의 날짜 칸도 씀) |
| `ResultSetEnumValues` | 새 | ENUM 열의 값(PostgreSQL·MySQL 모델에서 읽음) |
| `ResultSetPaste` | 새 | 클립보드 글자 나누기, 특수 붙여넣기 설정 |
| `ResultSetLobFiles` | 새 | LOB 파일 대화상자(마지막 폴더 기억), 파일 읽기·쓰기 |
| `internal/GridEditMessages` (+ `.properties`, `_ko.properties`) | 새 | 이 기능의 화면 문구(영어·한국어) |
| `internal/EditorMessages*.properties` | 변경 | 수동 커밋 안내 문구가 새 명령을 가리킴. 실패한 저장이 무엇을 되돌렸는지 알리는 글(2026-12-06). 저장점이 없는 드라이버의 롤백 / 유지 질문과 그 뒤의 글(2026-12-07) |
| `DBDResultSetDataUpdater` (model) | 변경(2026-12-06, 2026-12-07) | 저장 앞 저장점(잃을 것이 없던 트랜잭션은 저장점 없이 통째로), 실패하면 저장의 문만 롤백, 무엇을 되돌렸는지(`FailedSaveRollback`). 저장점이 없으면 아무것도 롤백하지 않음(`KEPT`). 취소한 저장도 같은 규칙으로 되돌림(`cancelStatements`) ("실패한 저장의 롤백", "취소한 저장") |
| `ResultSetEditPersister` | 변경(2026-12-07) | 엔진이 모든 문장을 실행한 뒤의 취소: 저장 트랜잭션은 통째로 롤백, 수동 커밋은 저장된 것으로 반영하고 저장하고 커밋의 커밋만 하지 않음 ("취소한 저장") |
| `DeleteCascadePlanner` (model) | 새(2026-12-19) | 지운 행을 참조하는 자식 행을 모든 단계에서 읽어 지울 순서(자식 먼저)를 정함, 순환·읽기 전용 거절 ("자식 행과 함께 지우기") |
| `DBDResultSetDataUpdater`, `DBDDataStatementInfo` (model) | 변경(2026-12-19) | 연쇄 삭제 자리에서 계획을 문장으로 바꿈, 계획 오류를 저장 오류로, 미리 보기 계획을 저장에 다시 씀, 스크립트 주석 |
| `ResultSetEditPersister`, `ResultSetGrid`, `ScriptPreviewDialog` | 변경(2026-12-19) | 미리 보기의 "자식 행도 삭제" 상자와 스크립트 다시 만들기, 자식 문장은 표의 행으로 세지 않음 |
| `ResultSetGrid`, `SwingIdleTransactionService` | 변경(2026-12-07) | `KEPT` 뒤 롤백 / 유지 질문(`askAfterFailedSave`), 롤백은 쿼리 > 롤백의 공용 경로가 끝냈는지 알려 줌 ("실패한 저장의 롤백") |
| `DBSAttributeGenerated` (model) | 새(2026-12-19) | 데이터베이스가 늘 값을 만드는 열(`isGeneratedAlways`). PostgreSQL·MySQL·MariaDB·SQL Server·Oracle·SQLite 열이 구현 ("데이터베이스가 만드는 열") |
| `DBExecUtils`, `DBDResultSetDataUpdater` (model) | 변경(2026-12-19) | 그런 열은 읽기 전용(`isAttributeReadOnly`), 새 행의 INSERT에서 뺌 ("데이터베이스가 만드는 열") |

## 설계 결정과 이유

### 저장하고 커밋 (B-R20)

SWT: `ResultSetHandlerMain` `CMD_APPLY_AND_COMMIT_CHANGES`(저장 뒤 `ConnectionCommands.CMD_COMMIT` 실행).

- **수동 커밋 연결의 Save는 커밋하지 않는다(바뀌지 않음).** 저장 문장은 열린 트랜잭션에 들어가고 Messages가 커밋 방법(저장하고 커밋, 쿼리 > 커밋)을 알린다.
  자동 커밋 연결의 Save는 G단계처럼 한 트랜잭션으로 저장하고 커밋한다(사용자가 고른 연결 방식이 자동 커밋이므로).
- **저장하고 커밋**은 저장이 열린 트랜잭션에 드는 세션에서만 보인다(표 위 단추, 오른쪽 클릭 메뉴): 수동 커밋이거나, 자동 커밋에서 `BEGIN`으로 연 트랜잭션이 있을 때다(아래 "자동 커밋에서 BEGIN으로 연 트랜잭션 안의 저장").
  쿼리 관리자 기록(`QMUtils.getTransactionState`, 드라이버 호출 없음)으로 판단한다(`ResultSetGrid.isSavedInOpenTransaction`).
- 커밋은 트랜잭션 전체에 적용된다. 그래서 트랜잭션에 그 전 데이터 변경(같은 쿼리 창의 다른 문장, 이전 저장)이 있으면
  "열린 트랜잭션에 이 세션에서 먼저 한 변경 N개가 있습니다… 함께 커밋됩니다"를 먼저 묻는다. 기본 단추는 취소다. 그 전 변경이 없으면 묻지 않는다(명령 자체가 답).
- **같은 Job에서 커밋한다.** 저장 Job(`DataUpdaterJob`, 문맥의 `DataSourceJob`)이 끝나기 전에 Query > Commit 경로(`IdleTransactionMonitor.endTransaction`)를 부르면
  "문맥에서 Job이 실행 중"이라 아무것도 하지 않는다. 그래서 저장 문장이 모두 성공한 뒤 같은 Job에서 `IdleTransactionMonitor.commitOrRollback`을 부른다.
  SQL Server의 중첩 `BEGIN TRAN`도 끝까지 커밋하고, SQL Server가 트랜잭션이 끝났다고 답할 때만 커밋했다고 쓴다([transactions.md](transactions.md) "중첩 트랜잭션의 커밋").
  저장 문장이 실패하면 저장 앞에 잡은 저장점까지만 롤백하고 커밋하지 않는다(아래 "실패한 저장의 롤백". 2026-12-06 전에는 저장점이 없어 열린 트랜잭션 전체를 롤백했다.
  저장점을 만들 수 없는 드라이버는 2026-12-07부터 롤백하지 않고 롤백 / 유지를 묻는다).
- **커밋이 실패하면** 같은 Job에서 DB에 트랜잭션이 남았는지 묻는다(아래 "커밋이 실패한 저장하고 커밋", 2026-12-07 앱 변경 300). 남았으면 저장 문장은 열린
  트랜잭션에 있다. 표는 그 행들을 저장된 것으로 반영하고(바뀐 내용으로 두면 다시 저장할 때 같은 INSERT가 두 번 실행됨), Messages에 "열린 트랜잭션에
  저장했지만 커밋하지 못했습니다. 쿼리 > 커밋 또는 롤백으로 끝내세요"와 오류를 빨간색으로 쓴다. DB가 트랜잭션을 롤백했으면 저장하지 못한 것으로 알리고 변경을
  표에 남긴다. 알 수 없으면 둘 중 어느 것도 주장하지 않는 글을 쓴다.
- **변경 미리 보기(SWT "Generate Script")**: 설정·연결 유형과 관계없이 저장할 문장을 #98의 미리 보기 대화상자(`ScriptPreviewDialog.confirmSave`, 기본 단추 Cancel)로 보여 주고
  Save를 누르면 저장한다. #98의 저장 전 미리 보기는 그대로다(같은 경로).
  SQL과 단추 사이의 "되돌리기 스크립트 저장"은 저장이 바꾼 행을 되돌리는 스크립트를 남긴다([undo-script.md](undo-script.md) "결과 표의 저장").
- 연쇄 삭제는 아래 "자식 행과 함께 지우기". SWT `ResultSetPersister.prepareDeleteCascade`는 한 단계만, 외래 키 열을 지울 행의 키 열과 이름으로만 맞췄다
  (`DBDAttributeValue.getAttributeValue`가 이름 비교, 이름이 다른 외래 키는 건너뜀). 그 규칙은 옮기지 않고 외래 키의 열 대응으로 새로 만들었다.

### 자식 행과 함께 지우기 (B-R20, 2026-12-19, 앱 변경 453)

SWT: `SavePreviewDialog`·`SaveScriptDialog`의 "Delete cascade"(기본 끔)와 "Deep cascade"(만들지 않아 늘 꺼짐),
`ResultSetPersister.prepareDeleteCascade`(기준 커밋 `263b8ddb45`). 결정 D26: 기본은 끄고, 저장 미리 보기가 지울 자식 행을 보인다.

- **켜는 곳: 변경 미리 보기의 "자식 행도 삭제" 체크 상자.** 결과 표 오른쪽 클릭 > 변경 미리 보기(또는 설정·연결 유형이 요구하는 저장 전 미리 보기)에서
  지울 행이 있고 그 테이블을 외래 키로 참조하는 테이블이 있을 때만 보인다. 기본은 꺼져 있고 저장마다 다시 고른다(기억하지 않음).
  SWT도 미리 보기 대화상자의 선택이었고, 앱에는 미리 보기에 선택을 두는 흐름(객체 유지 관리의 TRUNCATE 옵션, `ScriptPreviewDialog`의 옵션 자리)이 있어
  그 흐름을 따랐다. 미리 보기 없이 그냥 저장하면 자식 행을 지우지 않는다(참조된 행은 DB가 거절해 "실패한 저장의 롤백" 규칙을 따른다).
- 상자를 켜면 Job(진행 대화상자)이 자식 행을 읽어 스크립트를 다시 만든다. 읽기가 실패하거나 거절되면 오류를 보이고 상자를 끈 스크립트로 되돌린다.
  되돌리기 스크립트에는 이렇게 지운 자식 행도 든다([undo-script.md](undo-script.md) "결과 표의 저장").
- **늘 모든 단계.** SWT의 "Deep cascade"는 만들어지지 않았다. 자식의 자식까지 지우지 않으면 자식 삭제가 다시 외래 키로 실패하므로 한 단계만 두는 선택은 없다.
- **스크립트는 실행할 문장 그대로다.** 자식 행은 자기 테이블의 고유 키(`DBUtils.getBestTableIdentifier`)로 한 행씩 지운다. 자식이 먼저, 결과에서 지운 행이
  나중에 오고, 테이블·외래 키 묶음마다 `-- 자식 테이블: 부모 테이블을(를) 참조하는 행(외래 키)` 주석이 붙는다. 저장은 미리 보기에서 만든 계획을 그대로 쓴다
  (같은 `ResultSetEditPersister`). 미리 보기 뒤에 새 자식 행이 생기면 부모 삭제가 외래 키로 실패하고 저장은 "실패한 저장의 롤백" 규칙을 따른다(확인함).
- **키 없는 자식 테이블**은 외래 키 값으로 한 문장(`DELETE … WHERE fk=값`)으로 지우고, 주석에 그때 센 행 수를 적는다. 그런 테이블을 다른 테이블이 다시
  참조하면 그 행들을 하나씩 가리킬 수 없어 거절한다.
- **ON DELETE CASCADE 외래 키도 따라간다.** DB가 어차피 지울 행이지만 미리 보기에 보이게 하려고 직접 지운다(SWT는 건너뛰었다).
  ON DELETE SET NULL·SET DEFAULT 외래 키는 따라가지 않는다(DB가 행을 남기고 값만 바꾼다).
- **자기 참조와 순환.** 한 행이 자기 자신을 참조하는 것은 순환이 아니다(그 행 하나로 지운다). 같은 행에 여러 길로 닿으면 한 번만 지운다. 행끼리 순환이면
  (A의 행이 B의 행을, B의 그 행이 다시 A의 행을 참조) 한 문장씩 지울 순서가 없으므로 "Rows of … reference each other in a cycle" 오류로 거절한다.
  테이블끼리 순환해도 실제 행이 순환하지 않으면 지운다. 읽기는 행 단위로 한 번씩만 하므로 끝없이 돌지 않는다.
- **트랜잭션.** 자식 행 읽기는 쿼리 창의 세션에서 열 값 읽기(`SQLQueryColumnValues`)와 같은 규칙으로 한다: 수동 커밋 연결에 잃을 것이 있으면 저장점을 잡고
  실패하면 그 저장점까지만 되돌린다. 아무것도 커밋하거나 롤백하지 않는다. 삭제는 다른 저장과 같다: 자동 커밋은 저장 트랜잭션으로 저장하고 커밋하고,
  수동 커밋은 열린 트랜잭션에 남기고 커밋 방법을 알린다. 실패하면 이번 저장의 문만 롤백한다("실패한 저장의 롤백", "B: 실패 뒤 묻기").
- **읽기 전용 연결**은 결과 표를 편집할 수 없어 상자가 나오지 않는다. 모델 계획도 읽기 전용 연결이면 거절한다.
- 저장 뒤 Messages의 삭제 수에는 자식 행이 들어간다. 0행을 지운 자식 문장은 기존 0행 알림을 따른다.
- **모델에 둔 이유.** 연쇄 삭제의 자리(`DBDResultSetDataUpdater.prepareDeleteCascade`)가 모델 엔진에 있었지만 기본 구현은 빈 목록이었고, 그 오류는
  `log.debug`로 삼켜졌다. 계획은 새 클래스 `DeleteCascadePlanner`가 만들고, 엔진은 그 계획을 기존 DELETE 생성(`DBSDataManipulator.deleteData`)으로 실행한다.
  계획이 실패하면 저장(또는 미리 보기)이 그 오류로 실패한다.
- 파티션이 있는 테이블과 상속하는 테이블(PostgreSQL)은 아래 "파티션과 상속하는 테이블"을 따른다.

확인(PostgreSQL, SQLite `PRAGMA foreign_keys = ON`, 150%): 부모·자식·손자, ON DELETE CASCADE·SET NULL·키 없는 자식, 자기 참조 트리(자기 자신을 참조하는
행 포함), 행 순환, 테이블 순환이지만 행은 순환하지 않는 경우, 자동 커밋 저장, 수동 커밋 저장(열린 트랜잭션, 그 전 변경 유지, 쿼리 > 롤백), 자식 삭제가
트리거로 실패하는 저장(자동: 저장 트랜잭션 롤백, 수동: 이번 저장의 문만 롤백), 미리 보기 뒤 생긴 자식 행, 읽기 전용 연결, 다시 연결 뒤, 참조가 없는 테이블
(상자 없음), 상자 없이 한 저장(바뀌지 않음).

#### 파티션과 상속하는 테이블

PostgreSQL 메타데이터의 참조 목록(`getReferences`)에는 외래 키와 함께 파티션·상속(`INHERITS`)의 연결도 들어 있다. 그 연결은 열이 없고 종류가
`DBSEntityConstraintType.INHERITANCE`다. ER 다이어그램과 의존 관계는 이 연결을 일부러 보이므로 목록에서 빼지 않고, 외래 키로 읽는 쪽이 종류로 가른다.

- **연결은 따라가지 않는다.** 파티션의 행은 파티션 테이블(부모)의 행 그 자체라 지울 자식 행이 아니다. 파티션만 있고 외래 키로 참조하는 테이블이 없으면
  "자식 행도 삭제" 상자도 나오지 않는다.
- **같은 외래 키는 맨 위 테이블로 한 번만.** 파티션된 자식의 외래 키는 PostgreSQL이 단계마다 모든 파티션에 다시 만든다. 위 테이블에 같은 열의 같은 키가 있으면
  파티션의 키는 건너뛴다. 한 파티션에만 만든 외래 키는 그 파티션으로 따라간다. 두 길로 닿은 같은 행은 고유 키가 같은 맨 위 테이블의 이름으로 견주어 한 번만 지운다.
- **부모가 파티션되어 있으면** 결과 표가 위 테이블이든 파티션이든 그 테이블을 참조하는 키로 자식을 찾는다(파티션마다 다시 만든 키도 자식 쪽은 같은 테이블이다).
- **`INHERITS`로 만든 테이블이 있는 테이블은 거절한다.** 위 테이블의 문장은 상속하는 테이블의 행에도 닿는데, 위 테이블의 고유 키와 외래 키는 그 행에 걸리지 않는다. 같은 키 값의
  행이 두 테이블에 있으면 한 문장이 둘 다 지운다. 고친 테이블이나 지울 행이 있는 자식 테이블(모든 단계)이 그런 테이블이면 이름을 적은 한 줄로 거절한다.
  지울 행이 없는 자식은 거절하지 않는다.
- **파티션인지 가르는 법.** 파티션은 `DBSTablePartition`이거나, 위 테이블에서 물려받은(`DBPInheritedObject`) 기본·고유·외래 키가 있다. `INHERITS`로 만든 테이블은 이 키를 물려받지
  않는다. 파티션을 다시 나눈 파티션은 메타데이터에서 일반 테이블이라 뒤의 규칙이 필요하다. 다시 나눈 파티션에 물려받은 키가 하나도 없으면 상속으로 보고 거절한다.
- 한계: 자식의 한 파티션만 직접 참조하는 외래 키는 그 자식 행을 위 테이블로 찾으면 따라가지 않는다. 그런 행이 있으면 데이터베이스가 삭제를 거절하고 저장은 "실패한 저장의
  롤백" 규칙을 따른다.
- 되돌리기 스크립트는 한 파티션에만 만든 외래 키로 닿은 행과, 파티션의 결과 표에서 지울 때 같은 파티션 테이블의 다른 행을 저장하지 않고 그 테이블의 이름을 적는다
  ([undo-script.md](undo-script.md)).

확인(PostgreSQL 17, 자동·수동 커밋): 파티션된 자식(두 단계, 키 없는 자식 포함), 파티션된 부모의 결과 표와 그 파티션·다시 나눈 파티션의 결과 표, 한 파티션에만 만든 외래 키, 파티션된 자기 참조,
상속하는 테이블이 있는 자식·손자·고친 테이블의 거절, 파티션만 있는 테이블(상자 없음). 위의 경우를 뺀 저장은 되돌리기 스크립트로 차이 0.

### 행·셀 명령 (B-R21)

SWT 명령과 단축키(`ui.editors.data/plugin.xml`, 기준 커밋 `263b8ddb45`)를 따랐다.

| 명령 | 단축키 | 동작 |
|---|---|---|
| 행 복제 | Ctrl+Alt+Insert | 고른 행의 사본을 아래에 새 행으로 더함. 값은 값 처리기로 복사(`getValueFromObject(…, copy=true)`), 의사·자동 생성 열은 새 행 값. 앱이 다 가지고 있지 않은 값은 비워 두고 표시한다(아래 "복사하지 못한 값") |
| 위 행 값 복사 / 아래 행 값 복사 | Ctrl+D / Ctrl+Alt+D (macOS ⌘D / ⇧⌘D) | SWT `copyRowValues`와 같은 규칙: 한 행이면 이웃 행, 이어진 여러 행이면 그 묶음의 첫(위)·마지막(아래) 행의 값. 고른 열만. 건너뛴 칸 수를 상태 줄에 알림 |
| 기본값으로 설정 | Ctrl+Backspace | 값 처리기의 기본값(`DBDValueDefaultGenerator`: 날짜는 지금, 숫자 0, 불리언 false, 문자열 빈 값). DB의 DEFAULT가 아니다(SWT와 같음) |
| 셀 되돌리기 | (메뉴만) | DB에서 읽은 값으로. SWT의 Esc는 표에서 셀 편집 취소 키라 쓰지 않았다 |
| 실행 취소 / 다시 실행 | Ctrl+Z / Ctrl+Y (macOS ⌘Z / ⇧⌘Z) | 셀 값 변경만(SWT `ResultSetUndoRedoManager`와 같음). 한 동작(붙여넣기, NULL로, 위 행 값 복사…)은 한 번에. 기록 200단계(SWT 기본). 저장·취소하면 기록을 지움 |

- 행 추가·삭제는 실행 취소 대상이 아니다(SWT와 같음). 지운 새 행이나 삭제 표시된 행의 변경은 되돌릴 때 건너뛴다.

### 복사하지 못한 값 (2026-12-28, 작업 975)

**문제.** 행을 복제하면 `json`, `jsonb`, `xml`, `bytea`, `BLOB`, `VARBINARY`, `RAW`, 기하 값의 칸이 사본에서 NULL이 되었다. 저장은 "저장했습니다"로 끝나고, 그 열에 값이 없다는 글은
복제할 때 상태 줄에 잠깐 보인 것뿐이었다. 위·아래 행 값 복사는 그런 칸을 말없이 건너뛰었다.

**원인.** 수신기는 LOB·이진·기하 값을 표시 글자로 바꾸고 값 객체를 놓아 주므로, 편집 모델의 행에는 값이 없다("읽지 않은 값"). 복제는 행의 값만 보았다. 그러나 그 값의 대부분은 결과 뷰어가
다 가지고 있다: 드라이버가 통째로 준 바이트와 글자, 모델이 로컬 임시 파일에 읽은 LOB, 값 패널이 읽은 내용, 기하 값.

**규칙.**

- 앱이 값 전체를 가지고 있으면 그것으로 **새 값 객체**를 만들어 복사한다(`ResultSetGrid.readReceivedValues`, `ResultSetCellContent.toCopyValue`). 원래 행을 고치거나 새로 고치거나 지워도 사본은 바뀌지
  않는다. 서버에서 다시 읽지 않는다.
- 읽기 한도에서 잘린 값과 서버만 가진 값(읽지 않은 `[BLOB]`, `[CLOB]`, `[XML]`)은 복사하지 않는다. 사본의 그 칸은 NULL이고, 글자를 경고 색으로 그리며 "복사하지 않은 값"이라는 도구 설명이 붙는다.
  값 패널에서 그 값을 먼저 읽었으면 복사된다.
- 표시는 사용자가 그 칸에 값을 넣으면 사라진다. 사용자가 친 NULL도 값이다. 실행 취소와 셀 되돌리기는 표시를 되살리고, 표시가 있는 행을 다시 복제하면 표시도 따라간다.
- 저장 확인 창이 뜨면 그 창에 열 이름을 적고, 확인 없이 저장하면 저장 뒤의 메시지에 적는다. 새로 묻지 않는다. INSERT는 값이 없는 열을 빼므로(아래 "새 행의 NULL") 그 열에는 DB의 기본값이나 NULL이 들어간다.
  그래서 "NULL로 저장"이 아니라 "값이 없는 열"이라고 쓴다.
- 앱이 계산하는 가상 열과 DB가 만드는 열(생성 열, 자동 증가)은 세지 않는다. 복사하지 않아도 잃는 것이 없다.
- 위·아래 행 값 복사는 복사하지 못한 칸과 고칠 수 없는 칸(기하 값)을 건너뛰고 몇 개인지 상태 줄에 쓴다. 대상 칸의 값은 그대로다.
- 글자 내용은 글자로, 이진 내용은 바이트로 값 처리기에 넘긴다. 이진 열의 처리기는 글자를 16진수로 읽기 때문이다. SQLite의 `BLOB` 열에 든 글자와 수도 저장된 형식 그대로 복사된다.
- 저장한 새 행은 모든 값을 앱이 보냈으므로 "아는 값"이 된다. 저장한 사본을 곧바로 다시 복제해도 값이 남는다.

| 열 | 전 | 후 |
|---|---|---|
| PostgreSQL `json`, `jsonb`, `bytea` | NULL | 복사 |
| PostgreSQL `xml` | NULL, 저장 뒤 알림 없음 | 값 패널에서 읽었으면 복사, 아니면 표시하고 열 이름을 알림 |
| MySQL·MariaDB `json`, `BLOB`, `VARBINARY`, `GEOMETRY` | NULL | 복사(SRID도 같음) |
| SQL Server `varbinary`, `varbinary(max)`, `xml`, `hierarchyid`, `image` | NULL | 복사 |
| Oracle `RAW`, `CLOB`(임시 파일에 읽은 40,000자 포함) | NULL | 복사 |
| Oracle `BLOB`, 120만 자 `CLOB` | NULL, 저장 뒤 알림 없음 | `BLOB`은 값 패널에서 읽었으면 복사. 아니면 표시하고 열 이름을 알림 |
| SQLite 기하 값 | NULL | 복사 |
| SQLite `BLOB`(이진 값, 수, 글자) | 재지 않음 | 복사(저장된 형식도 같음) |

**남은 점.**

- SQL Server `geometry`가 든 새 행은 저장되지 않았다("binding not supported", 저장 전체를 롤백). 작업 1056부터 저장된다([swing-data-transfer.md](swing-data-transfer.md) "SQL Server의 기하 열").
- Oracle `XMLTYPE`과 중첩 테이블 열은 앱이 생성 열로 잘못 다뤄, 복제한 행의 그 칸이 알림 없이 비어 있었다. 작업 1055부터 다른 열과 같다: 읽지 않은 `XMLTYPE`은 표시하고 열 이름을 알린다
  (아래 "Oracle의 XMLTYPE과 중첩 테이블").

### 새 행의 NULL (2026-12-29, 작업 1194)

- 증상(26.5.1까지): 기본값이 있는 열을 새 행에서 NULL로 두면 표는 NULL을 보였는데 저장하면 열의 기본값이 들어갔다. 복제한 행도 원본의 NULL이 기본값이 되었다. 저장은 성공으로 끝났다.
- 원인: INSERT는 NULL인 열을 모두 뺐다. 편집 모델은 사용자가 넣은 NULL과 아직 값이 없는 칸을 알지만 저장 엔진에 알리지 않았다. DBeaver에서 온 동작이다.
- 고친 것: 저장 엔진이 새 행의 NULL마다 값인지 묻는다(`DBDResultSetDataUpdater.isNullGiven`, `ResultSetEditModel.Row.isGiven`). 값이면 전송과 같은 선택(`OPTION_WRITE_NULLS`)으로 보내고, 값이 없는
  칸의 열은 전처럼 뺀다.

| 새 행의 칸 | 저장되는 것 |
|---|---|
| 건드리지 않은 칸, 셀 되돌리기나 실행 취소로 돌아간 칸 | 기본값, 없으면 NULL(전과 같음) |
| "NULL로 설정", 목록이나 대화상자에서 고른 NULL, 붙여넣은 NULL | NULL |
| 복제한 행에서 원본이 NULL인 칸 | NULL |
| 저장하지 않은 새 행을 복제하거나 그 행의 값을 복사했고, 원본에서 건드리지 않은 칸 | 기본값, 없으면 NULL |
| 복사하지 못한 칸(위 "복사하지 못한 값") | 기본값, 없으면 NULL(전과 같음) |
| `NOT NULL` 열, 데이터베이스가 값을 만드는 열, 뷰의 열, NULL을 받는지 알 수 없는 열 | 기본값이나 만든 값(전과 같음) |

- 마지막 줄은 전송의 규칙과 같다([swing-data-transfer.md](swing-data-transfer.md) "기본값이 있는 열의 NULL"). `NOT NULL` 열에 넣은 NULL은 서버가 거절할 값이고, 저장 뒤 다시 읽은 행이 들어간 기본값을 보인다.
- 값이 없는 칸과 NULL인 칸은 전처럼 똑같이 보인다. "SQL 생성"의 스크립트와 저장 전 미리 보기는 보낼 `NULL`을 적는다.
- 불리언과 ENUM 칸의 목록을 열었다가 고르지 않고 떠나면 칸은 그대로다. 전에는 보이던 NULL을 넣은 것이 되었는데, 이제는 저장되는 값이 달라지므로 고른 것만 넣는다(글자 편집기와 같은 규칙).
- 확인: PostgreSQL, MariaDB, MySQL, SQL Server, Oracle, SQLite, H2에서 건드리지 않은 칸, "NULL로 설정", 셀 되돌리기와 실행 취소, 저장한 행과 저장하지 않은 새 행의 복제, 위 행의 값 복사, `NOT NULL` 열과
  번호를 만드는 열을 저장하고 다른 세션으로 읽음. 붙여넣은 NULL과 뷰에 넣는 행은 실행하지 않았다.

### 붙여넣기 (B-R16)

SWT: `ResultSetHandlerPasteSpecial`, `ResultSetPasteSettings`.

- Ctrl+V: 클립보드 글자를 고른 셀부터 넣는다. 줄은 행, 탭은 칸이다(스프레드시트·결과 표 복사 형식). 엑셀처럼 큰따옴표로 감싼 값은 탭·줄 바꿈을 품을 수 있고 `""`는 따옴표 하나다.
  값 하나를 여러 셀이 골라진 곳에 붙이면 고른 셀 모두에 넣는다. 일반 붙여넣기는 SWT 기본처럼 있는 행에만 넣는다.
- 특수 붙여넣기(Ctrl+Shift+V): 행이 모자라면 새 행 추가(기본 켬), 따옴표를 글자로 취급, NULL로 넣을 글자. 설정은 이 실행 동안 기억한다.
- 값은 셀 편집기처럼 열의 값 처리기가 만든다. 읽기 전용 셀, 표 밖의 칸, 열이 거부한 값은 건너뛰고 상태 줄에 "값 N개를 붙여 넣고 M개는 건너뜀: 이유"를 쓴다.
  LOB 셀은 글자 LOB(JSON·XML·CLOB)일 때 글자를 받는다. 이진 열은 복사가 쓰는 `0x…`(짝수 자리 16진수)만 그 바이트로 받고(작업 1223), 다른 글자는 건너뛴다. 글자 열은 `0x…`도 글자로 받는다.
  SQL Server `sql_variant`는 칸에 든 값에 따라 다르다([swing-data-transfer.md](swing-data-transfer.md) "sql_variant의 값", 작업 1254). 붙여넣기 하나는 실행 취소 한 단계다.
  이진 값은 바이트로 비교한다(작업 1254): 칸에 든 것과 같은 값을 붙여넣거나, 16진수로 편집이나 파일에서 불러오기로 넣으면 바뀐 칸이 아니다. 26.5.1까지는 같은 값의 UPDATE를 보냈다.
  표가 읽지 않은 LOB는 비교할 수 없으므로 바뀐 칸이 된다. 다른 값을 넣은 뒤에 처음 값을 다시 넣은 이진 열의 칸도 그렇다: 그때는 실행 취소나 셀 되돌리기를 쓴다.
- 붙여넣기는 표만 바꾸고 DB는 저장할 때 바뀐다. 그래서 설정 대화상자는 OK가 기본 단추다.

### 고급 복사와 복사 형식 (B-R16)

- Copy As 메뉴에 JSON(객체 배열, 숫자·불리언은 JSON 값), XML(`<rows><row><column name="…">`), HTML 표, SQL INSERT를 더했다.
  SWT는 데이터 전송 처리기를 다시 실행했지만 Swing은 표가 가진 값(숫자·불리언·날짜 원래 값과 표시 문자열)으로 바로 만든다: 쿼리를 다시 실행하지 않고, 저장하지 않은 변경도 복사된다.
  LOB 값은 표에 보이는 글자다(저장 미리 보기와 같은 한계). 2026-11-22부터 칸 글자가 값의 일부인 LOB는 DB 없이 얻을 수 있으면 전문이다
  ([swing-result-viewer.md](swing-result-viewer.md) "긴 LOB 칸" "복사·내보내기").
- SQL INSERT: 테이블은 결과의 단일 원본 테이블(`DBExecUtils.detectSingleSourceTable`), 없으면 `table`. 열 이름은 방언의 따옴표, 값은 SQL 생성과 같은 칸 값을 `SQLUtils.convertValueToSQL`로 쓴다(2026-12-17, 결함 431,
  [swing-result-generate-sql.md](swing-result-generate-sql.md) "결과 칸의 SQL 값"). 칸 값이 없는 칸만 글자를 `SQLUtils.quoteString`으로 쓴다.
  고른 열 가운데 데이터베이스가 늘 값을 만드는 열(아래 "데이터베이스가 만드는 열", `DBExecUtils.isGeneratedAlways`)은 열 목록과 값에서 뺀다. 그 값을 넣는
  INSERT는 서버가 거절해 복사한 글이 실행되지 않았다(2026-12-19, 결함 466). 값을 받는 자동 생성 열(BY DEFAULT identity, serial)과 보통 열은 그대로 쓴다.
  결과 열이 테이블 열로 이어지지 않으면(테이블 메타데이터를 읽지 못한 결과) 그 판단을 할 수 없어 그 열도 쓴다.
- 고급 복사…(Copy As 메뉴 끝): 열 이름, 행 번호, 구분자(`\t`, `,`, `;`, `|` 또는 입력), 따옴표(필요할 때·항상·쓰지 않음), NULL 글자. 설정은 이 실행 동안 기억한다.
  SWT의 Ctrl+Shift+C는 Swing에서 이미 Copy with Headers라 고급 복사에는 단축키를 두지 않았다.

### 엑셀로 붙여넣는 복사 (2026-11-28, 앱 변경 #189)

사용자 보고: 쿼리 결과를 복사해 엑셀에 붙여넣으면 개행 문자 때문에 칸이 깨진다. 사용자 결정: 기본 복사에 고급 복사의 "필요할 때" 따옴표를 넣는다.

- 원인: Ctrl+C·편집 ▸ 복사·메뉴 Copy는 Swing 기본 표 전송 처리기(`BasicTableUI.TableTransferHandler`)였다. 글자(`text/plain`)는 값을 따옴표 없이 탭·줄로 이어
  줄바꿈·탭·`"`가 든 값이 여러 칸·여러 행으로 나뉘었고(앱 자신의 붙여넣기도 2행을 3줄로 읽음), HTML 표(`text/html`)는 값을 이스케이프하지 않아 엑셀(HTML을 먼저 읽음)에서
  줄바꿈이 공백이 되고 `x<b>&y`가 `x&y`가 되었다. 머리글 포함 복사도 같은 글자(따옴표 없음)였다.
- 지금: 결과 표의 전송 처리기는 `ResultSetCopyFormats.TableCopyHandler`다. 복사와 머리글 포함 복사는 `ResultSetCopyFormats.copySelection`이 두 형식을 만든다.
  - 글자: 고급 복사와 같은 코드(`appendDelimited`)에 탭, 따옴표 "필요할 때", NULL 글자 `NULL`(전과 같음)을 넘긴다. 탭·줄바꿈(`\n`, `\r`)·`"`가 든 값만 큰따옴표로 감싸고
    안의 `"`는 두 번 쓴다. 다른 값, 열 순서, 마지막 줄 끝에 줄바꿈 없음(칸 하나는 값만)은 전과 같다. 머리글 줄도 같은 규칙.
  - HTML 표: 모든 값을 이스케이프(`& < > "`)하고 줄바꿈(`\r\n`, `\n`, `\r`)은 `<br style="mso-data-placement:same-cell">`로 쓴다. 그냥 `<br>`은 엑셀이 다음 행으로
    넘기고, 날 줄바꿈은 공백이 된다. 머리글은 `<th>`. 전송 객체는 SQL 편집기의 HTML 복사와 같은
    `SqlTextTools.HtmlSelection`(HTML과 글자 두 형식).
  - 칸 글자가 값의 일부인 LOB는 전처럼 DB 없이 얻을 수 있는 전문(`getCopyData`)이다. 복사하는 동안 모델이 전문을 주던 `copyTexts`는 지웠다.
- 같은 원인의 다른 표: 결과 값을 보이는 레코드 보기, 집계 패널, 배열·구조체·hstore 대화상자의 항목 표, 참조 값 고르기 표도 Swing 기본 표 복사였다.
  같은 처리기(`TableCopyHandler`, 표의 `getValueAt`, Swing처럼 행·열을 고르지 않는 표는 모든 행·열, null 칸은 빈 글자)를 단다.
  결과 값이 아닌 표(쿼리 기록, 관리 표 `AdminGridTable` 등)는 바꾸지 않았다. Query Manager의 Ctrl+C는 원래 문장을 복사한다.
- 엑셀에서 값 종류별(HTML로 읽음, 전 → 후): 줄바꿈 LF·CRLF `a b` → 한 칸 `a`↵`b`, `x<b>&y` → `x&y`에서 `x<b>&y`로. 탭 `a b`(공백), 앞뒤 공백 잘림(`pad`),
  `say "hi"`, `"lead`, NULL·`NULL` 글자, 숫자(`1,234,567.891` → 1234567.891, `#,##0.00`), 큰 수(1.23456789012345E+19), 앞의 0(`007` → 7), 날짜(`yyyy-mm-dd`),
  시각(`mm:ss.0` 형식)은 전과 같다(엑셀의 HTML 읽기 그대로).
- Windows의 Java 클립보드는 넣는 순간 모든 형식을 만든다(`sun.awt.windows.WClipboard.setContentsNative`: 지연 렌더링을 쓰지 않고 형식마다
  `translateTransferable` → `publishClipboardData`, JBR 25 `src.zip`). 그래서 형식을 나중에 만들게 해도 줄지 않는다. 형식은 HTML Format, UNICODE TEXT, TEXT,
  UniformResourceLocator(JDK가 글자를 이 형식으로도 넣음)이고, 전에는 Swing 전송 객체의 JVM 지역 객체 형식(글자 한 벌 더)도 있었다.
- 측정(PostgreSQL 17, `generate_series`로 만든 16열: 줄바꿈 10%·CRLF 5%·탭 14%·`"` 20%·NULL 33%·숫자·날짜·시각·md5·불리언, 전체 선택, 앱 `-Xmx1024m`.
  같은 PC에서 다른 빌드가 돌아 시간은 흔들림이 크다. 힙 최고는 1ms마다 본 사용량이라 거두지 않은 쓰레기를 포함):

  | | 10만 행 전 | 10만 행 후 | 30만 행 전 | 30만 행 후 |
  |---|---|---|---|---|
  | 전송 처리기(첫 복사) | 201 ms | 373 ms | 929 ms | 1,664 ms |
  | 전송 처리기(되풀이, 전은 같은 모델의 Swing 처리기) | 132~245 ms | 279~319 ms | 521~566 ms | 973~1,104 ms |
  | 클립보드 형식 만들기 | 1,105 ms | 1,176 ms | 4,660 ms | 5,199 ms |
  | Ctrl+C 합계(EDT가 멈춘 시간) | 1,306 ms | 1,550 ms | 5,590 ms | 6,863 ms |
  | text/plain · text/html 글자 수 | 16.1M · 34.8M | 16.2M · 35.8M | 49.0M · 105.1M | 49.4M · 108.3M |
  | 클립보드 형식 바이트 | 117.5 MB (5개) | 103.0 MB (4개) | 356.9 MB (5개) | 312.7 MB (4개) |
  | 힙: 결과 / 복사본이 잡은 것 | 185 / +50 MB | 185 / +51 MB | 457 / +138 MB | 457 / +142 MB |
  | 힙 최고: 처리기 / 형식 만들기 | +159 / +629 MB | +179 / +586 MB | +356 / +424 MB | +459 / +362 MB |
  | 할당: 처리기 / 형식 만들기 | 173 / 617 MB | 183 / 580 MB | 629 / 1,901 MB | 665 / 1,757 MB |

  - 글자만 만들면(같은 코드, HTML 없음): 10만 행 처리기 151~162 ms(복사용 행 30~45 ms 포함) + 형식 3개 456~617 ms(65.4 MB), 30만 행 712 ms + 1,619 ms(199.0 MB).
    글자 만들기는 전의 처리기(글자와 HTML)보다 느리지 않고, 처리기에서 늘어난 시간은 HTML 표(이스케이프)다.
  - 지금도 무겁다: 30만 행 Ctrl+C는 전에도 5.6초 동안 화면이 멈추고 클립보드에 357 MB를 넣으며, 힙 사용량이 1,019 MB(최대 1,024 MB)까지 올랐다.
  - 엑셀(직접 띄운 인스턴스에서 파일로 연 대용 측정, `Workbooks.Open`·`OpenText`): HTML 10만 행 11~23초(전)·16~20초(후), 30만 행 42초(전)·48초(후).
    따옴표 글자 10만 행 6~7초, 30만 행 15~19초. 파일의 글자 읽기(`OpenText`)는 따옴표 안의 탭·`"`·앞뒤 공백은 지키지만 따옴표 안의 줄바꿈에서 행을 나눴다
    (10만 행이 115,000행). 그래서 따옴표 글자만으로 엑셀 칸이 지켜지는지는 확인하지 못했고(실제 붙여넣기는 시스템 클립보드를 쓰지 않아 시험하지 못함), HTML을 남겼다.
- 남은 선택(사용자 결정 대기): HTML을 빼면 Ctrl+C가 30만 행에서 6.9초 → 2.3초, 클립보드 313 MB → 199 MB가 되지만, 엑셀의 실제 붙여넣기에서 따옴표 안 줄바꿈이
  한 칸에 남는지 확인해야 하고, Word·메일에 표로 붙던 것이 글자가 된다.

### 형식별 편집기 (B-R14, D-P28, D-M18)

- **불리언:** 두 번 누르기·F2로 목록(true, false, NULL)을 연다. 글자는 값 처리기의 편집 형식이다. NOT NULL 열은 NULL이 없다. 클릭이나 Enter로 고르면 편집이 끝난다.
  SWT는 체크 상자·콤보(`BooleanInlineEditor`)였다. 그리드 셀 안의 체크 상자는 NULL을 나타낼 수 없어 목록으로 했다.
  모델 자료형이 `BOOLEAN`인 열(PostgreSQL `boolean`, Oracle 23ai `BOOLEAN`)이 대상이다. SQL Server `bit`과 MariaDB `BOOLEAN`(`TINYINT(1)`)은
  모델이 숫자 열로 다루므로(`SQLServerDataType`의 `bit` → `NUMERIC`) SWT처럼 0·1 글자로 고친다.
- **ENUM:** PostgreSQL ENUM 형식(`PostgreDataType.getEnumValues`, 형식 범주 E)과 MySQL/MariaDB `ENUM` 열(`MySQLTableColumn.getEnumValues`)은 허용 값 목록으로 고친다.
  SWT의 `PostgreEnumValueManager`, `MySQLEnumValueManager`와 같은 모델 값이다. PostgreSQL 값 읽기는 형식 캐시가 비면 질의하므로 결과를 받는 Job 스레드에서 읽어 편집 모델에 넘긴다.
  MySQL `SET`은 여러 값이라 콤보로 다루지 않는다(확인란 고르기는 [swing-value-editors.md](swing-value-editors.md)).
  목록의 값은 칸과 같은 한 줄 글자로 보인다(`ResultSetDisplayOptions.toCellText`, 결함 486): 목록은 줄바꿈을 그리지 않아 `a⏎b`가 `ab`인 값과 같아 보였다.
  고른 값은 허용 값 그대로다.
  MySQL·MariaDB의 허용 값은 `information_schema.COLUMNS.COLUMN_TYPE` 글자에서 읽는다(`MySQLTableColumn.parseEnumValues`). 두 서버(MySQL 8.4, MariaDB 11)는
  값마다 작은따옴표로 감싸고, 작은따옴표는 두 개(`''`)로, 역슬래시·줄바꿈(LF)·CR·NUL은 `\\`·`\n`·`\r`·`\0`으로 쓴다. 탭, Ctrl+Z, 한글 같은 다른 글자는 그대로다.
  세션의 `sql_mode`(`NO_BACKSLASH_ESCAPES` 포함)와 관계없이 같다. 모델은 이 이스케이프를 풀어 서버가 저장하는 값을 허용 값으로 갖는다(결함 488).
  그래서 목록과 `SET` 확인란은 저장된 `a⏎b`를 고른 채 열리고, 고른 값이 그대로 저장된다.
  DDL(DDL 탭의 `SHOW CREATE TABLE`, 열 순서 바꾸기 등의 `ALTER … CHANGE`)은 서버가 쓴 `COLUMN_TYPE` 글자를 그대로 쓰므로 바뀌지 않는다.
- **날짜·시각:** 글자 편집기 오른쪽의 달력 단추나 Alt+↓로 선택기를 연다. 월 달력(주의 첫 요일·요일 이름은 OS 지역), 시:분:초, 오늘/지금, OK, Cancel.
  `DATE`는 날짜만, `TIME`은 시각만, 그 밖은 둘 다다. 고른 값은 `java.sql.Date/Time/Timestamp`로 열의 값 처리기에 넘긴다(SWT 달력 방식과 같음).
  값 처리기가 `Date`를 다루지 않는 열(예: SQL Server `datetimeoffset` 처리기)과 원래 형식 보이기 설정의 글자 값은 단추가 없고 글자로 고친다. 시각을 바꾸지 않으면 소수 초는 남는다.
  선택기는 모달 대화상자다: 같은 창의 팝업이면 포커스가 셀 편집기를 떠날 때 편집이 끝난다(`terminateEditOnFocusLost`).

### LOB 편집과 파일 (B-R14, B-O6, B-O7)

- **LOB 열도 편집한다.** G단계는 LOB를 읽기 전용으로 두었다. 수신기가 LOB 값 객체를 표시 문자열로 바꾸고 놓아 주므로 행에 값이 없기 때문이다.
  이제 값 전체를 바꾸는 방식으로 편집한다. 대상 열(`ResultSetEditModel.isWholeValueColumn`):
  - 자료형 `CONTENT`(JSON, XML, CLOB, BLOB 등)와 `BINARY`(PostgreSQL bytea 등),
  - 값 처리기가 LOB 값을 만드는 열,
  - 드라이버가 LOB 값으로 준 문자열 열(MariaDB `LONGTEXT`, MariaDB의 `JSON`은 `LONGTEXT`다). 이 열은 테이블 메타데이터에 묶은 뒤의 처리기가 문자열 처리기라
    자료형만으로는 알 수 없어서, 수신기가 값 객체로 받은 열을 편집 모델에 알린다(`lobColumns`).
  편집 방식:
  - 행에 값이 없는 LOB 셀은 "읽지 않은 값"으로 두고(`ResultSetEditModel.hasValue`), 원래 값을 모르므로 "처음 값으로 돌아감" 판단을 하지 않는다.
    되돌리면 다시 읽지 않은 상태가 되고 값 패널은 받은 내용(`ResultSetCellContent`)을 보인다.
  - 저장 엔진은 바뀐 열의 지금 값과 키 열만 쓰므로 읽지 않은 값이 문장에 들어가지 않는다. 값은 열의 값 처리기가 만든 값 객체
    (PostgreSQL json은 `PostgreContentJSON`, 그 밖은 `JDBCContentChars`·`JDBCContentBytes`·`JDBCContentXML`)이고 바인딩도 그 처리기가 한다.
  - 저장한 LOB 값은 행이 계속 알고 있다(저장 뒤 다시 읽기가 LOB 값을 놓아 주어도). 그래야 값 패널이 처음 받은 내용이 아니라 저장한 값을 보인다.
- 그리드 셀과 레코드 보기에서는 LOB를 글자로 고치지 않는다(시작 글자가 비어 값을 지울 수 있음). F2·두 번 누르기·Edit Cell은 값 패널을 연다.
  2026-11-22부터 값 전체를 보이지 않는 LOB 칸은 읽기 전용 결과에서도 링크로 그려지고, 칸 글자를 누르거나 두 번 누르거나 F2를 누르면 값 패널을 연다
  ([swing-result-viewer.md](swing-result-viewer.md) "긴 LOB 칸"). 패널·파일로 바꾼 칸은 보통 칸으로 그린다.
- **값 패널:** 글자 LOB(JSON, XML, CLOB, 텍스트)는 패널에서 고치고 Apply(Ctrl+Enter)로 넣는다. 값 패널이 1,000,000자까지만 읽은 LOB는 고치면 뒷부분을 잃으므로 고치지 않는다(파일로 바꿈).
  이진 LOB는 패널에서 고치지 않는다.
- **JSON·XML 편집기(SWT `JSONPanelEditor`, `XMLPanelEditor`):** Format(Ctrl+Shift+F)이 지금 글자를 들여쓴다(보기와 같은 Gson·JDK 변환, XXE 차단 그대로).
  고치는 동안 0.4초 뒤 "올바른 JSON"·"올바른 XML" 또는 이유를 아래 줄에 보인다. JSON·XML 형식 열(형식 이름이나 LOB 내용 형식)은 읽히지 않는 글자를 Apply하지 않는다.
  NULL인 JSON·XML 셀은 처음부터 그 편집기로 연다. 다른 글자 열은 보기 방식이 JSON·XML이어도 검사 없이 넣는다.
- **파일에서 불러오기·파일로 저장(SWT `ContentValueManager.loadFromFile`/`saveToFile`):** 오른쪽 클릭 메뉴와 값 패널 아래 단추.
  - 대화상자는 사용자가 마지막으로 고른 폴더에서 열고 그 폴더를 Swing 설정 저장소(`resultset.lob.lastFolder`)에 남긴다. 처음에는 JDK의 사용자 기본 폴더(Windows: 문서)다. 고정 경로를 쓰지 않는다.
  - 글자 LOB는 UTF-8로 쓰고 아래 "글 파일의 문자 집합"의 규칙으로 읽는다. 이진 LOB는 바이트 그대로. 불러온 파일은 메모리로 읽어 값 처리기가 값을 만든다(SWT는 파일을 저장 때까지 열어 두는 저장소를 썼지만 그 사이 파일이 바뀌면 저장 값이 달라짐).
  - 저장은 값 전체다: 값 패널이 잘라 읽은 LOB도 DB 값에서 끝까지 읽는다. 있는 파일은 덮어쓰기 전에 묻고 기본 단추는 Cancel이다.
  - 저장은 읽기 전용 결과에서도 된다. 불러오기는 편집할 수 있는 LOB 셀에서만.

### 글 파일의 문자 집합 (2026-12-28, 작업 1061)

**문제.** 글자 칸에 넣는 파일(파일에서 불러오기, 외부 편집기에서 저장한 파일)을 늘 UTF-8로 읽고, 맞지 않는 바이트는 대체 문자(U+FFFD)로 바꿨다. CP949로 저장한 파일은
알리는 말 없이 망가진 글이 되어 저장되었다. Oracle `CLOB`, MySQL `LONGTEXT`, SQL Server `nvarchar(max)`, PostgreSQL `json`에서 확인했다. BOM이 있는 UTF-16도 같았다
(PostgreSQL은 NUL 때문에 저장을 거절했다).

**규칙.** `.sql` 파일을 여는 규칙과 같다(`SqlFileContent.decode`를 함께 쓴다, [script-file-charset.md](script-file-charset.md)). 어느 단계에서도 대체 문자로 읽지 않는다.

1. BOM(UTF-8, UTF-16 LE·BE)이 있으면 그것을 따른다. BOM은 값에 넣지 않는다.
2. 올바른 UTF-8이면 UTF-8이다.
3. 올바른 시스템 문자 집합(`native.encoding`, 한국어 Windows는 보통 MS949)이면 그것이다.
4. 아니면 거절하고 칸을 그대로 둔다. 불러오기는 오류 대화상자, 외부 편집기는 상태 줄에 이유를 쓴다. 외부 편집기의 파일은 계속 지켜보므로 UTF-8로 다시 저장하면 된다.

- 줄바꿈은 파일에 있는 그대로 넣는다(`.sql` 창은 `\n`으로 바꾼다).
- BOM이 없는데 NUL 문자가 있으면 거절한다(칸에 넣는 파일만). BOM 없는 UTF-16은 영문만 있으면 올바른 UTF-8이기도 하고, Windows-1252는 거의 모든 바이트를 받는다.
- 글과 바이트를 다 받는 칸(형식 없는 SQLite 열, 작업 1014)에 불러오는 파일은 전과 같다: 올바른 UTF-8이면 글, 아니면 바이트다.
- 시스템 문자 집합이 UTF-8이면(Windows의 "세계 언어 지원을 위해 Unicode UTF-8 사용") "UTF-8도 UTF-8도 아니다" 대신 "올바른 UTF-8 텍스트가 아니다"라고 알린다. `.sql` 파일도 같다.

**한계.**

- 시스템 문자 집합이 UTF-8인 PC에서는 CP949 파일이 거절된다. 파일을 UTF-8로 바꿔서 넣는다. 문자 집합을 고르는 칸은 두지 않았다.
- 시스템 문자 집합이 거의 모든 바이트를 받으면(Windows-1252) 바이트 하나가 깨진 UTF-8 파일이나 CP949 파일이 알리는 말 없이 그 문자 집합으로 읽힐 수 있다. `.sql` 파일도 전부터 같다. 아래 표에 있다.
- NUL이 든 글자 값(MySQL, SQL Server, Oracle이 받는다)을 외부 편집기에서 고쳐 저장하면 거절된다. 값 패널에서 고친다.

확인한 결과(2026-12-28). `native.encoding`을 바꿔 가며 앱의 읽기 코드를 불러 쟀다. "글"은 원래 글과 같다는 뜻이다.

| 파일 | 시스템 UTF-8 | 시스템 MS949 | 시스템 Windows-1252 |
|---|---|---|---|
| UTF-8, BOM 있음·없음 | 글 | 글 | 글 |
| UTF-16 LE·BE, BOM 있음 | 글 | 글 | 글 |
| CP949(한글, CRLF·LF·CR 섞임) | 거절 | 글, 줄바꿈 그대로 | **다른 글자로 읽힘** |
| UTF-16 LE, BOM 없음(한글) | 거절 | 거절 | 거절(NUL) |
| UTF-16 LE, BOM 없음(영문만) | 거절(NUL) | 거절(NUL) | 거절(NUL) |
| Latin-1 `café naïve` | 거절 | 거절 | 글 |
| 이진(0~255) | 거절 | 거절 | 거절 |
| UTF-8에 깨진 바이트 하나(`한글 값 ÿ end`, `café ÿ end`) | 거절 | 거절 | **다른 글자로 읽힘** |

### 줄바꿈이 있는 값 (2026-12-19, 결함 462)

- 편집 글자(값 처리기의 편집 형식)에 줄바꿈(LF 또는 CR)이 있는 칸은 칸 안에서 고치지 않는다. 표와 레코드 보기에서 F2·두 번 누르기·Edit Cell은
  LOB 칸처럼 값 패널을 연다. 글 열, 그리고 요소·속성에 줄바꿈이 있는 PostgreSQL 배열·복합 형식 칸이 대상이다. 값 패널에서 고치고 Apply(Ctrl+Enter)로 넣는다.
- 이유: 칸 편집기는 한 줄 `JTextField`다. 그 문서(`PlainDocument`, `filterNewlines`)는 받은 글자의 LF를 공백으로 바꾼다(CR과 탭은 그대로).
  편집기가 연 글자가 처음 글자와 달라지므로, 아무것도 치지 않아도 편집이 끝나면(Enter, 다른 칸 누르기, 포커스 이동) 공백이 든 글자가 새 값이 되어 저장되었다.
  CRLF는 CR과 공백이 되었다. 값 패널의 글 칸(RSyntaxTextArea)은 LF·CRLF·CR·탭을 그대로 둔다.
- 판단은 표의 `editCellAt`(F2·Edit Cell·두 번 누르기가 모두 지나는 곳)과 레코드 보기 표의 `editCellAt`에서 한다(`ResultSetGrid.isLineBreakCell`,
  `ResultSetEditModel.hasLineBreak`). 줄바꿈이 없는 칸은 전과 같다: 한 줄 편집기, Enter는 넣기, Esc는 취소, Tab은 다음 칸.
  탭이 든 값도 한 줄 편집기가 탭을 그대로 두므로 칸에서 고친다. 불리언·ENUM 목록 칸은 글자 편집기를 쓰지 않으므로 대상이 아니다.
- SWT: 칸 편집기는 한 줄 `Text`(`StringInlineEditor`, `SWT.BORDER`)였고, 칸 편집기를 만들지 않는 값은 값 패널을 열었다
  (`SpreadsheetPresentation.openValueEditor`). 이 흐름을 따라 새 편집기나 설정을 더하지 않고 값 패널로 보낸다.
- 같은 한 줄 칸을 쓰는 다른 곳(결함 464): 배열·구조체·hstore 대화상자(Shift+Enter)의 줄바꿈이 있는 항목은 읽기 전용이고 도구 설명이 값 패널로 보낸다
  ([swing-value-editors.md](swing-value-editors.md) "배열·구조체"). 열 필터 팝업의 값 칸은 채운 글자를 치기 전까지 그대로 쓴다
  ([swing-grid-column-filters.md](swing-grid-column-filters.md) "필터 팝업"의 "채운 값 칸").

### 오른쪽 클릭 메뉴에 보이는 편집 명령 (2026-11-16, 앱 변경 #137)

앱의 오른쪽 클릭 메뉴 규칙([context-menus.md](context-menus.md) "결과 그리드")을 따른다. 사용자 결정: "결과 그리드도 고친다."

- 편집 명령(셀 편집 … 변경 취소)은 결과가 종류로 편집할 수 있을 때(`ResultSetEditModel.appliesEditing`: 테이블 하나, 완전한 고유 키, 편집할 수 있는 열,
  데이터를 바꿀 수 있는 DB) 보인다. 그 결과를 읽을 때 연결이 편집을 막았으면(닫힘, 읽기 전용 연결, 데이터 편집 권한 없음) 편집 모델이 없으므로 명령이
  꺼진 채 보이고 키는 묶지 않는다(전처럼 표의 기본 키와 창의 단축키로 간다). 연결을 읽기 쓰기로 바꾼 뒤에는 다시 실행해야 켜진다(편집할 수 있는지는 읽을 때 정함).
- 행 추가·복제는 테이블이 INSERT를, 행 삭제는 DELETE를 받을 때(`DBSDataManipulator` 기능)만 보인다. 전에는 꺼진 채 보였다.
- 파일에서 불러오기는 편집할 수 있는 LOB·이진 열, 파일로 저장은 LOB·이진 열, 16진수로 편집은 이진 열에서만 보인다. 뒤의 둘은 이진 값이 든 다른 열의 칸에서도 보인다(SQLite, 작업 1014). NULL 값·지운 행·저장 중이면 꺼진다.
- 저장하고 커밋은 자동 커밋 모드에서 숨는다(예외: 커밋 방식은 바뀔 수 있는 "지금"이지만 그 모드에서는 Save가 커밋하므로 쓸모가 없음).
- 단축키와 Save·Cancel 단추의 켜짐은 바뀌지 않았다(숨은 명령은 전에도 꺼져 있었음).

### 새 행의 생성된 키와 행 위치 (2026-12-06, 앱 변경 #288)

**증상:** Oracle에서 결과 표에 행을 추가하고 키(ID)를 비운 채 저장하면 INSERT는 성공하지만 새 행의 ID 칸에 ROWID(`AAAVUd…`)가 보이고,
저장 뒤 다시 읽기가 `SELECT * FROM … WHERE ID = AAAVUd… ORDER BY ID` → ORA-00904로 실패했다. 이어서 그 행을 고치거나 지울 수 없었다.

**원인:** `ResultSetEditPersister.KeyDataReceiver.fetchRow`는 드라이버가 돌려준 생성된 키 결과를 늘 "키 열의 값"으로 보고
① 이름이 같은 열 → ② 자동 생성 열 → ③ 값이 하나면 새 행에 없는 키 열(SQLite `last_insert_rowid()`용) 순서로 넣었다(②·③은 작업 798에서 없앰, 아래).
모델은 INSERT를 키 열 이름 없이 `Statement.RETURN_GENERATED_KEYS`로 준비한다(`JDBCConnectionImpl.prepareStatement`). 이렇게 요청하면 Oracle 드라이버는
키 값이 아니라 새 행의 ROWID 하나(열 이름 `ROWID`, 형식 `ROWID`/-8)를 돌려준다(ojdbc11 23.2로 확인). 결과에 `ROWID` 열이 없으니 ①은 맞지 않고,
②는 #285 전에는 자동 생성 열이 없어 건너뛰며(#285 뒤에는 ID 열이 자동 생성이라 ②가 ROWID를 ID에 넣음), ③이 ROWID를 비어 있는 ID 칸에 넣었다.
다른 DB는 같은 요청에 키 값을 준다: PostgreSQL은 행 전체를 열 이름으로(①), MariaDB는 `insert_id`, SQL Server는 `GENERATED_KEYS`로 숫자 하나(② 자동 증가·IDENTITY 열),
Altibase는 키 열 이름으로 값을 준다.

**고침(Swing 번들만):** 생성된 키 열의 자료형이 `DBPDataKind.ROWID`이면 행 위치로 본다. 결과에 같은 이름의 열이 있을 때만(①) 그 칸에 넣고 ②·③은 쓰지 않는다.
그리고 그 위치로 새 행의 빈 키 열과 자동 생성 열을 읽는다: `SELECT ID FROM CHR_288_S.CHR_288_RA WHERE ROWID = ?`.
- 저장의 실행 문맥에서 연 UTIL 세션으로 실행한다. INSERT와 같은 연결·트랜잭션이라 커밋 전 행도 보이고, 커밋·롤백은 하지 않는다. 사용자 문장으로 기록되지 않는다(쿼리 관리자에 `UTIL`).
- 위치 열 이름은 드라이버가 붙인 이름(`ROWID`) 그대로 쓴다. 따옴표로 감싸면 의사 열이 아니라 보통 열 이름이 된다.
- 읽기가 실패하면 저장은 그대로 두고 칸은 비운다(키 값이 없으니 다시 읽지 않음, 경고 로그).
- SELECT가 하나 더 실행된다(새 행마다 하나). 쓰기 문장은 늘지 않는다.

**키 열 이름으로 요청하지 않은 이유:** `prepareStatement(sql, String[] columnNames)`로 요청하면 Oracle은 키 값을 준다. 그러나 모델의 문장 준비 API
(`DBCSession.prepareStatement(…, boolean returnGeneratedKeys)`)를 바꾸면 모델·JDBC 모델·데이터 전송 번들이 바뀌고, PostgreSQL·SQL Server·MariaDB가 돌려주는 키도 바뀐다.

**확인:** 아래 "확인 (2026-12-06, #288)".

**생성된 키를 다른 열에 넣지 않는다 (2026-12-27, 작업 798).** 위 ①~③의 ②와 ③은 값이 어느 열의 것인지 모르고 넣는 짐작이었다. PostgreSQL은 행 전체를 돌려주므로 `id`(serial), `a`, `b`가 있는
테이블을 `SELECT id, a`로 열고 행을 추가하면, 결과에 없는 `b`의 값이 ②로 `id` 칸에 들어갔다. 새 행은 그 값을 키로 가진 다른 행으로 다시 읽혔고, 그 행을 고쳐 저장하면
**다른 행이 바뀌었다**. 같은 일이 `id`에 별칭을 쓴 결과, MariaDB·SQL Server에서 자동 증가 열이 결과에 없고 키가 기본값으로 만들어지는 테이블, SQLite에서 키가 rowid가 아닌 테이블에서 일어났다.

값은 이제 자기 테이블 열의 칸에만 들어간다. 열은 결과의 이름이 아니라 묶인 테이블 열로 찾으므로 별칭과 관계없다. 열을 모르면 칸을 비워 둔다(그 행은 다시 읽지 않는다).

| 드라이버가 준 것 | 넣는 곳 |
|---|---|
| 테이블 열의 이름이 붙은 값(PostgreSQL 행 전체, 키 열 이름을 주는 DB) | 그 열의 칸. 결과에 그 열이 없으면 버림 |
| 드라이버가 지은 이름의 숫자 하나(MariaDB `insert_id`, SQL Server `GENERATED_KEYS`) | 테이블의 자동 생성 숫자 열. 여럿이면(SQL Server 계산 열) 드라이버가 자동 증가로 표시한 열. 결과에 없으면 버림 |
| 같은 값인데 테이블에 자동 생성 열이 없고 행 위치 의사 열이 있음(SQLite `last_insert_rowid()`) | 행 위치로 보고 `WHERE rowid = ?`로 빈 키 열을 읽음(Oracle ROWID와 같은 길). `WITHOUT ROWID` 테이블은 읽지 않음 |

SQLite는 INSERT가 `ON CONFLICT IGNORE`로 무시되어도 그 전에 넣은 행의 rowid를 준다. 행 위치 의사 열이 있는 테이블의 INSERT가 0행이면 그 INSERT가 받은 값만 버린다.

### 키가 한 행을 가리키지 않을 때 (2026-12-27, 작업 798)

**문제.** 기본 키가 없거나 결과에 없으면 유니크 인덱스가 행의 키가 된다. 그 인덱스가 테이블 전체에서 고유하지 않을 수 있다: 조건이 있는 인덱스(PostgreSQL·SQLite `WHERE`, SQL Server 필터),
열과 다른 콜레이션의 인덱스(SQLite `NOCASE` 열의 `BINARY` 인덱스). 이런 키로 한 행을 고치거나 지우면 `WHERE`에 맞는 다른 행까지 바뀌거나 지워졌다. 자식 행과 함께 지우기는 다른 부모의
자식 행까지 지웠다.

**고침(모델의 저장 엔진).** 기본 키가 아닌 고유 키로 고치거나 지우는 문장은 실행하기 전에 같은 연결에서 그 키의 행 수를 센다(`DBDResultSetDataUpdater.checkKey`). 여럿이면 문장을 보내지 않고
실패한 문장처럼 저장을 되돌린다: "변경한 행 하나의 키(code)에 orders의 행 2개가 해당합니다. 이 키는 테이블 전체에서 고유하지 않습니다." 키가 한 행만 가리키는 행은 전처럼 저장된다.

- 문장이 바꾼 행 수로 판단하지 않는다. 뷰와 `INSTEAD OF` 트리거에서는 그 수가 테이블의 행을 말하지 않는다(아래 "행을 바꾸지 못한 저장"). 세지 않는 키는 그 수가 테이블의 행을 말하는 곳에서 문장 뒤에
  확인한다(아래 "여러 행을 바꾼 저장").
- **상속하는 테이블이 있는 테이블(PostgreSQL `INHERITS`)은 기본 키도 센다**(작업 820). 부모 테이블의 문장은 상속하는 테이블의 행에도 닿는데 부모의 기본 키는 그 행에 걸리지 않아, 같은 키 값의 행이
  양쪽에 있으면 한 행을 고치거나 지울 때 둘 다 바뀌었다. 테이블은 이 사실을 `DBSDataManipulator.FEATURE_DATA_INHERITED_ROWS`로 알린다. 테이블 목록과 함께 읽은 값(`relhassubclass`, 파티션 키)이라
  문장이 늘지 않는다. 파티션 테이블의 기본 키는 파티션 전체에서 고유하므로 세지 않는다.
  - 문장에 `ONLY`를 붙이지 않는다. 결과 표에는 상속하는 테이블의 행도 나오므로, 그 행을 고치면 `ONLY`는 같은 키의 부모 행을 바꾸거나 아무 행도 바꾸지 않는다.
  - 테이블 목록을 읽은 뒤 다른 세션이 상속하는 테이블을 만들면 새로 고칠 때까지 알지 못한다.
  - 거절된 행을 바꾸는 길: 상속하는 테이블의 행은 그 테이블의 결과 표에서(키가 없으면 가상 키를 정함), 부모의 행은 쿼리 창에서 `UPDATE ONLY`·`DELETE FROM ONLY`로 바꾼다. `SELECT … FROM ONLY`의 결과 표도
    저장 문장에는 `ONLY`가 없어 같은 규칙으로 거절한다.
  - "SQL 생성"의 UPDATE·DELETE·MERGE는 글만 만들고 행 수를 세지 않는다.
  - 확인(PostgreSQL 17, 자동·수동 커밋): 같은 키가 양쪽에 있는 행의 수정·삭제(거절, 두 행 그대로), 한쪽에만 있는 행의 수정·삭제와 부모의 결과 표에서 고친 상속 행(한 행만 바뀜), 섞인 저장(모두 롤백),
    파티션 테이블과 일반 테이블(행 수를 세는 문장 없음).
- **기본 키라도 여러 행에 맞을 수 있으면 센다**(작업 828, 사용자 결정 2026-12-27). 전에는 한 행을 고치거나 지우면 같은 키의 다른 행까지 바뀌었다.

  | 경우 | 어떻게 아는가 |
  |---|---|
  | 키 값이 NULL(SQLite는 `INTEGER`가 아닌 기본 키에 NULL을 여럿 받음) | 문장의 키 값 |
  | Oracle 기본 키가 `DISABLE`, `NOVALIDATE`, `DEFERRABLE` | 제약 조건 목록의 `STATUS`, `VALIDATED`, `DEFERRABLE` |
  | SQL Server 기본 키의 인덱스가 꺼짐(`ALTER INDEX … DISABLE`). `sys.key_constraints.is_enforced`는 켜진 채다 | 인덱스 목록의 `is_disabled` |
  | PostgreSQL 기본 키의 인덱스가 유효하지 않음(파티션 테이블의 `ALTER TABLE ONLY … ADD PRIMARY KEY`)이거나 `DEFERRABLE` | 인덱스 목록의 `indisvalid`, `indimmediate` |
  | 기본 키를 선언만 받고 지키지 않는 DB: 아래 "기본 키를 지키지 않는 DB"(작업 849) | 드라이버의 매개변수 `primary-keys-enforced="false"`(`plugin.xml`) |
  | 지킬지를 키마다 정하는 DB: Vertica(기본이 꺼짐), Exasol의 `DISABLE`, Db2의 `NOT ENFORCED`(작업 849) | 키와 함께 읽던 `is_enabled`, `CONSTRAINT_ENABLED`, `ENFORCED` |
  | SQL Server 계열의 `NOT ENFORCED` 기본 키(Fabric, Synapse)(작업 849) | 키 목록의 `sys.key_constraints.is_enforced`. 그 열이 없는 서버의 키는 지키는 것으로 봄 |

  - 키가 스스로 답한다(`DBSEntityConstraint.canMatchSeveralRows`). 저장 엔진은 드라이버를 모른다. 기본 답은 드라이버의 매개변수가 정하고, 매개변수가 없으면 지키는 DB로
    보아 NULL만 본다. 새 드라이버를 넣을 때 그 DB가 기본 키를 지키지 않으면 이 매개변수를 넣는다.
  - 어느 DB가 지키지 않는지는 제조사 문서로 정했다. **그 DB들의 서버가 없어 서버에서는 확인하지 못했다.** 매개변수가 켜는 길은 PostgreSQL과 SQLite 연결의 드라이버에 넣어, 키마다 정하는
    DB는 값을 정한 키 객체로 확인했다.
  - 세는 문장은 저장과 같은 연결, 같은 트랜잭션에서 바꾸는 문장 바로 앞에 간다. 바꾸거나 지우는 행마다 한 번이고(한 행의 셀 여럿은 한 번), 넣는 행은 세지 않는다. 세는 문장이 실패하면
    바꾸는 문장을 보내지 않고, 실패한 문장처럼 이 저장이 한 일만 되돌린다.
  - 값은 행마다 왕복 한 번이다. 원격 PostgreSQL에서 100행을 고칠 때 세는 문장 하나가 43~54 ms(UPDATE 하나는 42~56 ms)여서, 첫 문장부터 마지막 문장까지 5.0초가 8.5~11.0초가 됐다.
  - **기본 키를 지키지 않는 DB**(제조사 문서, 2026-12-28에 읽음):

    | DB | 문서 |
    |---|---|
    | Redshift | [CREATE TABLE](https://docs.aws.amazon.com/redshift/latest/dg/r_CREATE_TABLE_NEW.html) |
    | Yellowbrick | [CREATE TABLE](https://docs.yellowbrick.com/6.6.0/ybd_sqlref/create_table.html) |
    | Snowflake(하이브리드 테이블은 지킴) | [Constraints](https://docs.snowflake.com/en/sql-reference/constraints-overview) |
    | BigQuery | [Primary and foreign keys](https://docs.cloud.google.com/bigquery/docs/primary-foreign-keys) |
    | Databricks | [Constraints](https://docs.databricks.com/aws/en/tables/constraints) |
    | Apache Hive | [Hive constraints](https://docs.cloudera.com/runtime/7.3.5/using-hiveql/topics/hive_constraints.html) |
    | Apache Spark | [PrimaryKey](https://spark.apache.org/docs/latest/api/java/org/apache/spark/sql/connector/catalog/constraints/PrimaryKey.html) |
    | Impala(Kudu 테이블은 Kudu가 지킴) | [CREATE TABLE](https://impala.apache.org/docs/build/plain-html/topics/impala_create_table.html) |
    | Netezza | [CREATE INDEX](https://www.ibm.com/support/pages/how-and-when-use-create-index) |
    | Dremio | [ALTER TABLE](https://docs.dremio.com/current/reference/sql/commands/apache-iceberg-tables/apache-iceberg-alter/) |
    | ClickHouse | [MergeTree](https://clickhouse.com/docs/engines/table-engines/mergetree-family/mergetree) |
    | Doris(Duplicate Key 테이블) | [Data model](https://doris.apache.org/docs/3.x/table-design/data-model/overview/) |
    | StarRocks(Duplicate Key 테이블) | [Table types](https://docs.starrocks.io/docs/table_design/table_types/) |
    | Ocient | [Informational referential integrity](https://docs.ocient.com/informational-referential-integrity.md) |
    | Denodo | [Primary keys of views](https://community.denodo.com/docs/html/accessible/9.1/vdp/administration/restful_architecture/primary_keys_of_views/primary_keys_of_views.html) |

    - 매개변수는 드라이버 전체의 답이다. 키를 지키는 종류의 테이블(Snowflake의 하이브리드, Kudu, Doris의 Unique Key, StarRocks의 Primary Key)에서도 센다. 그런 DB에서는 바꾸거나 지우는 행마다 조회 하나가 더 가고, 조회에 요금이 붙는 DB에서는 그만큼 든다.
    - **문서가 분명히 말하지 않아 매개변수를 넣지 않은 DB: Apache Kyuubi**(문서에 기본 키 이야기가 없음. 뒤의 엔진이 정함), **Timeplus**(mutable stream은 키마다 한 행이라고 적혔고 다른 스트림은 말하지 않음).
      전처럼 세지 않는다.
  - 답은 테이블과 함께 읽은 메타데이터에서 온다. 문장이 늘지 않지만 그만큼 오래된 것일 수 있다: 메타데이터를 읽은 뒤 다른 세션이나 쿼리 창에서 제약을 끄면 테이블이나 연결을 새로 고치고 결과를 다시 읽을 때까지
    알지 못한다. 저장할 때마다 서버에 물으면 보통 테이블의 저장에도 문장이 하나 늘어 묻지 않는다.
  - 거절된 행을 바꾸는 길: 쿼리 창에서 다른 열을 더한 조건으로 바꾼다.
  - 키 열이 NULL을 받는 꺼진 기본 키(Oracle)는 전처럼 키로 쓰지 않아 결과가 읽기 전용이다.
  - 되돌리기 스크립트는 첫 문장 앞에서 같은 키로 행을 읽다가 그런 키에서 먼저 실패한다. 그때도 키의 오류(행 수와 까닭)를 알린다. 저장은 어느 쪽이든 되돌려진다.
  - 레코드 보기, 붙여넣기, 바꾸기, 값 패널은 모두 결과 표의 변경에 넣고 같은 저장을 쓰므로 규칙이 같다. INSERT에는 셀 키가 없다. "SQL 생성"과 변경 미리 보기는 글만 만들고 세지 않는다.
  - 확인(자동·수동 커밋, 두 번째 연결로 읽음): 표의 네 경우마다 같은 키의 행이 둘인 행의 수정·삭제는 거절되고 두 행이 그대로이며 변경은 표에 남음, 한 행에만 맞는 키의 행은 저장됨. `nvarchar`와 `Latin1_General_CI_AS`의
    `varchar` 기본 키, 유효한 파티션 테이블, 다섯 DB의 보통 테이블에는 행 수를 세는 문장이 없음(실행 기록). 메타데이터를 읽은 뒤 끈 인덱스는 새로 고치기 전에는 두 행이 바뀌고, 새로 고친 뒤에는 거절됨.
- 자식 행과 함께 지우기의 자식 행도 같은 규칙으로 센다. 자식 행은 기본 키로 찾고, 기본 키가 없으면 다른 고유 키로 찾는다. 기본 키가 있어도 다른 고유 인덱스(부분 인덱스일 수 있음)로 찾아 세지 않고 지우던 것을
  고쳤다(작업 828).
- 그 밖의 기본 키, 행 위치(ROWID), 사용자가 고른 가상 키는 문장 앞에서 세지 않는다. 바꾼 행이 여럿이면 저장이 실패한다(작업 1032, 아래 "여러 행을 바꾼 저장").
- 세는 행마다 읽기가 하나 늘어난다. 기본 키가 결과에 있으면 늘지 않는다(상속하는 테이블이 있거나 기본 키가 위 표에 들 때는 늘어난다).
- 저장한 행을 키로 다시 읽어 여러 행이 오면 어느 행인지 알 수 없으므로 입력한 값을 그대로 둔다. 조인으로 한 행이 여러 번 나오는 결과도 같다.
- 드라이버가 인덱스의 조건과 콜레이션을 알려 처음부터 키로 쓰지 않는 방법은 PostgreSQL·SQL Server·SQLite 번들을 바꿔야 해서 하지 않았다.

### 여러 행을 바꾼 저장 (2026-12-28, 작업 1032)

**문제.** 한 행을 고치거나 지우는 문장이 여러 행을 바꾸어도 저장됨으로 끝났다. 앱이 고유하다고 아는 키는 행 수를 세지 않으므로("키가 한 행을 가리키지 않을 때"), 그 키가 틀리면 다른 행까지
바뀌고 아무도 알지 못했다. 사용자가 고른 가상 키가 두 행에 맞을 때도 두 행이 모두 바뀌었다.

**고침.** 서버가 바꾼 행이 둘 이상이라고 답하면 저장은 실패로 끝나고, 실패한 저장의 규칙으로 되돌린다("실패한 저장의 롤백"): "변경한 행 하나의 키(a = 1)에 orders의 행 2개가 해당합니다. …"
변경은 결과 표에 남는다. 오류에는 키 열과 값, 행 수가 있어 사용자가 더 나은 키를 고를 수 있다(`DBDResultSetDataUpdater.checkChangedRows`).

- **문장이 끝난 뒤의 수를 본다.** 문장 앞에 세면 저장마다 행마다 읽기가 하나 늘어난다. 보통 테이블의 저장이 보내는 문장은 전과 같다.
- **그 수가 그 문장이 찾은 행의 수가 아닌 곳에서는 쓰지 않는다.** 맞는 저장이 실패하면 안 된다. 바꾼 행이 하나일 때 서버의 답(드라이버로 직접 잼):

  | 경우 | 답 |
  |---|---|
  | 한 행, 같은 값, 파티션 사이로 옮겨진 행, `ON DELETE CASCADE`로 자식이 지워진 행 | 1 (여섯 DB 모두. 같은 값은 MySQL `useAffectedRows`에서 0) |
  | `AFTER` 트리거가 다른 네 행을 고침 | 1. SQL Server는 `NOCOUNT`가 없으면 4가 먼저 오고 1이 마지막이다(앱은 마지막 것을 읽음) |
  | PostgreSQL `INSTEAD` 규칙이 다른 네 행을 고침 | 4 |
  | 뷰의 `INSTEAD OF` 트리거 | PostgreSQL·Oracle 1, SQLite 0, SQL Server 4 다음 1 |

  - 뷰, `INSTEAD OF` 트리거가 있는 테이블, `INSTEAD` 규칙이 있는 PostgreSQL 테이블(`DBSDataManipulator.isRowChangeReplaced`)은 확인하지 않는다. 규칙은 둘 이상이라는 답이 왔을 때만 테이블마다 한 번
    읽는다. 트리거나 규칙을 읽지 못하면 있는 것으로 보고 로그에 남긴다.
  - 트리거가 있거나 있는지 모르는 테이블은 수만으로 정하지 않는다. 고친 뒤에는 그 키의 행을 다시 세고, 지울 때는 첫 문장 앞에서 읽은 행으로 정한다. 그 읽기는 트리거가 있으면 전에도 했다("행을 바꾸지 못한 저장").
    트리거를 읽을 줄 모르는 드라이버에서는 가상 키로 지울 때만 이 읽기가 는다.
  - 키 없는 자식 테이블의 행은 외래 키로 한 문장에 지우므로 여러 행이 맞는 답이다(`DBDDataStatementInfo.isForSeveralRows`).
  - 행 수가 오지 않으면(`NOCOUNT`) 확인하지 않는다.
- **되돌릴 수 없는 곳에서는 첫 문장 앞에서 센다**(`checkLastingChanges`). 행마다 읽기가 하나 늘어난다.
  - 트랜잭션이 없는 데이터 원본, 저장점이 없는 드라이버의 열린 트랜잭션
  - 엔진에 트랜잭션이 없는 MySQL·MariaDB 테이블(MyISAM, Aria, MEMORY)과 엔진을 모르는 테이블(`DBSDataManipulator.canRollBackRows`). 이런 테이블의 롤백은 오류 없이 끝나고 행은 바뀐 채로 남는다.
    엔진은 테이블의 상태(`SHOW TABLE STATUS`)로 알고, 앱이 아직 읽지 않았으면 테이블마다 한 번 읽는다.
  - 센 뒤에 다른 세션이 같은 키의 행을 넣어 그래도 여러 행이 바뀌면, 오류가 행이 바뀐 채로 남았다고 말한다.
- 되돌리기 스크립트는 저장이 성공한 뒤에만 남으므로, 여러 행을 바꾼 저장의 스크립트는 생기지 않는다. 스크립트 자체는 SQL 글이라 행 수를 확인하지 못한다.
- Agent의 `updateRows`·`deleteRows`는 문장마다 앞에서 행을 세고 여럿이면 거절한다. 바꾸지 않았다.

**한계.** 뷰와 `INSTEAD` 규칙이 있는 테이블에서는 키가 여러 행에 맞아도 알지 못한다. 트리거가 있는 테이블의 자식 행과 함께 지우기, 트리거를 읽을 줄 모르는 드라이버의 기본 키로 지우기도 같다.
트리거를 읽은 뒤 다른 세션이 트리거나 규칙을 만들면 새로 고칠 때까지 알지 못한다.

### 결과 열이 어느 테이블의 열인지 (2026-12-28, 작업 1021)

**증상:** 쿼리 결과의 열이 이름만 같은 다른 열에 이어졌다. 저장하면 화면과 다른 열이나 다른 행이 바뀌고 저장됨으로 끝났다.

| 쿼리(`t`의 키는 `id`) | 한 일 | 전에 보낸 문장 |
|---|---|---|
| `SELECT id, i FROM (SELECT u AS id, i FROM t) x` | 행 삭제 | `u`의 값으로 `DELETE … WHERE id=…`: 다른 행을 지움 |
| `SELECT id, i FROM (SELECT id, u AS i FROM t) x` | `i` 편집 | `UPDATE t SET i=…`: 화면의 열은 `u` |
| `SELECT u AS id, id AS u, i FROM t` | 행 삭제 | `WHERE u=…`: `u`가 같은 행을 모두 지움 |
| `SELECT a AS b, b AS a, s FROM c`(키 `a, b`) | `s` 편집 | `WHERE a=1 AND a=1`: 두 행이 바뀜 |
| `SELECT a.id, b.i FROM t a JOIN t b ON …` | `b.i` 편집 | `a`의 키로 `UPDATE`: 다른 행 |

- 하위 쿼리·CTE·`DISTINCT`·`GROUP BY`를 지난 삭제와 수정은 SQLite, PostgreSQL, MySQL에서, `DISTINCT`·`GROUP BY`·창 함수를 지난 것은 MariaDB에서도 틀렸다.
  자기 조인은 모든 DB, 한 테이블 쿼리의 바깥 별칭은 SQLite, PostgreSQL, SQL Server, Oracle에서 틀렸다.

**원인은 둘이다.**
1. `DBExecUtils.bindAttributes`가 드라이버가 준 테이블 이름과 결과 열의 이름만 보고 이었다. 드라이버는 하위 쿼리를 지난 열에도 실제 테이블의 이름을 주지만
   열 이름은 안쪽 별칭을 준다. 이름이 맞는 것은 증명이 아니다.
2. 이은 뒤에도 키 열을 화면의 이름으로 찾았다(`DBDRowIdentifier.reloadAttributes` → `DBDAttributeBinding.matches`).

**규칙:**
- 열의 증명은 실행한 쿼리의 글이 한다(`SQLResultColumnOrigins`). 선택 목록의 항목이 FROM에 있는 테이블의 열이거나 그 테이블의 `*`여야 한다. 별칭이 있으면 테이블 열의 이름은 별칭이 아니라 쓴 이름이다.
- 드라이버의 테이블 이름은 글이 말하는 테이블을 확인하고(PostgreSQL `search_path`, 같은 이름의 임시 테이블), 조인의 `*`가 어느 테이블의 열인지 고르는 데만 쓴다(`ResultColumnTables`).
- 하위 쿼리와 CTE의 열은 잇지 않는다. `SELECT * FROM (쿼리) x`만은 안쪽 쿼리로 본다. 결과 표의 필터와 정렬이 이 모양으로 감싼다.
- 조인에서 테이블 이름 없이 쓴 열은 그 이름을 가진 것이 FROM에 하나뿐이면 그것의 열이다. 테이블과 뷰의 열은 메타데이터에서, 하위 쿼리와 CTE의 열은 그 선택 목록에서 읽는다.
  이름이 둘에 있거나, 선택 목록의 별칭이거나, 하위 쿼리의 열을 다 알 수 없거나(`*`, 이름 없는 식, UNION), `NATURAL JOIN`·`USING`이 있으면 이 방법으로는 정하지 않는다.
- 한 테이블이 FROM에 두 번 나오면 열이 많은 쪽(같으면 먼저 쓴 쪽)만 잇는다. 키는 한쪽 행의 것이다.
- 이은 열만 편집된다. 키의 열은 이은 테이블 열로 찾는다. 키의 열이 하나라도 결과에 없으면 수정도 삭제도 되지 않는다("고유 키 없음").
- 글을 분석하지 못한 쿼리는 전에도 읽기 전용이었고, 이제 그 이유를 "쿼리를 분석하지 못함"으로 보인다.
- 테이블의 데이터 탭은 사용자의 쿼리를 지나지 않으므로 전과 같다.
- 쿼리의 데이터 전송(Export Data)은 서버에 보낸 문장의 글로 같은 규칙을 쓴다. 전처럼 드라이버가 테이블 이름을 주는 열만 잇는다(SQL Server와 Oracle은 주지 않음). 하위 쿼리를 지난 열은 이어지지 않아
  새 테이블의 형식을 결과의 형식에서 정한다.

**전에는 편집되고 이제 읽기 전용인 쿼리:**

| 모양 | 이유 |
|---|---|
| 하위 쿼리나 CTE의 열을 골라 쓴 결과(`SELECT id, i FROM (SELECT … FROM t) x`) | 안쪽 열이 증명되지 않음 |
| `SELECT * FROM (SELECT u AS id, i FROM t) x`처럼 키가 다른 이름 뒤에 숨은 결과 | 키의 열이 결과에 없음 |
| 자기 조인의 `SELECT *` | 어느 쪽 열인지 모름 |
| 하위 쿼리와 `USING`으로 조인하고 테이블 이름 없이 쓴 열 | 두 쪽의 열이 하나로 합쳐짐 |
| `t.*`와 하위 쿼리를 조인했을 때 하위 쿼리 쪽 열 | 안쪽 열이 증명되지 않음(`t`의 열은 전처럼 편집됨) |

**증명을 하위 쿼리 안으로 넓히지 않은 이유:** 안쪽 글을 읽어 열은 증명해도 행은 증명되지 않는다. `GROUP BY`, `DISTINCT`, 창 함수, 행을 되풀이하는 조인이 안에 있으면 같은 키의 값이 다른 행의 것이다.
틀린 거절은 불편이고 틀린 열은 데이터 손실이라 거절하는 쪽을 골랐다. PostgreSQL은 드라이버가 실제 열 이름을 주므로 따로 다룬다(아래 "PostgreSQL이 알려 주는 열").

**테이블 이름 없는 열을 서버의 거절에 기대지 않는 이유:** 같은 이름이 테이블과 하위 쿼리에 함께 있으면 SQLite, PostgreSQL, MySQL, MariaDB, SQL Server, Oracle은 `JOIN`, `LEFT JOIN`, 쉼표, CTE, 뷰,
(있는 곳은) `LATERAL`에서 모두 거절한다. 재지 않은 DB가 말없이 한쪽을 고를 수 있어, 거절됐으리라 여기지 않고 하위 쿼리의 열 이름을 읽어 확인한다.

**열의 이름이지만 열이 아닌 것 (2026-12-29, 작업 1047):** 쓴 이름이 테이블의 열과 같아도 서버가 다르게 읽는 두 경우가 있다. 방언이 알리고, 그런 열은 잇지 않는다.

- **MySQL·MariaDB의 큰따옴표(`SQLDialect.isQuotedNameText`):** `ANSI_QUOTES`가 없는 세션에서 `"code"`는 글이다. 그 이름이 열이면 드라이버가 테이블 이름을 주므로, 주지 않으면 잇지 않는다.
  역따옴표로 쓴 이름은 전과 같다.

  | 쿼리(`s`의 키는 `code`, 글자 열) | 한 일 | 26.5.1까지 |
  |---|---|---|
  | `SELECT "code" AS code, v FROM s` | `one` 행의 `v` 편집 | `WHERE code='code'`: 키가 `code`인 다른 행이 바뀜 |
  | `SELECT code, "v" AS v FROM s` | `v`로 보이는 글을 편집 | 보이지 않는 열 `v`에 씀 |

  이제 앞의 결과는 읽기 전용이고(키가 결과에 없음), 뒤의 결과는 `v`만 편집되지 않는다. 숫자 열은 글과 형식이 달라 전에도 이어지지 않았다.
- **ClickHouse의 별칭(`SQLDialect.isAliasBeforeColumn`):** ClickHouse는 선택 목록의 별칭을 같은 이름의 열보다 먼저 읽는다(ClickHouse 문서의 `prefer_column_name_to_alias`). `SELECT u AS id, id AS k FROM t`의 `k`는
  `id`가 아니라 `u`다. 테이블 이름 없이 쓴 이름이 다른 항목의 별칭이면 잇지 않는다. 식의 별칭(`u+1 AS id`)과, 별칭과 이름이 같은 `*`의 열도 같다. `prefer_column_name_to_alias`를 켠 쿼리에서도 잇지 않는다. 서버가 없어 실제 ClickHouse에서는 확인하지 못했다.
- **한계:** SQL Server의 `SET QUOTED_IDENTIFIER OFF` 세션에서도 `"code"`는 글이지만 열로 잇는다. 드라이버가 테이블 이름을 주지 않아 글로는 가릴 수 없고, 기본(켜짐)에서는 큰따옴표가 열의 이름이라 막지 않았다.

### PostgreSQL이 알려 주는 열 (2027-01-02, 작업 1027)

PostgreSQL은 결과의 열마다 그것이 어느 테이블의 몇 번째 열인지 함께 보낸다. 별칭, 하위 쿼리, CTE, `DISTINCT`, `GROUP BY`, `LATERAL`을 지나도 맞고, 식·집계·`UNION`·재귀 CTE·함수의 열에는 보내지 않는다.
드라이버의 `getBaseColumnName`이 그 이름이다(`DBCAttributeMetaData.getBaseColumnName`). 그래서 열은 서버가 증명한다. 행은 증명하지 않는다: 하위 쿼리 안의 자기 조인은 한 결과 행에 두 행의 열을 준다.

**규칙:** 쿼리의 글이 증명하지 못한 열도, 그 열의 테이블을 쿼리가 한 번만 읽으면 잇는다(`ResultColumnTables.addBaseColumns`). 한 번만 읽은 테이블의 열은 한 결과 행에서 모두 한 행의 것이다.

- 세는 일은 글이 한다(`SQLResultColumnOrigins.isReadOnce`). 행을 만드는 곳(FROM, 조인, 그 안의 하위 쿼리)만 센다. 조건과 선택 목록의 하위 쿼리는 값만 준다. CTE는 쓰는 곳마다 그 안의 테이블을 센다.
- 스키마가 달라도 이름이 같으면 같은 테이블로 센다.
- 데이터를 바꾸는 CTE, `WITH RECURSIVE`, `UNION` 같은 집합 연산, 여러 묶음의 `GROUP BY`(아래 "여러 묶음의 쿼리")가 행을 만드는 곳에 있는 쿼리는 세지 않고 전의 규칙만 쓴다.
- 글이 증명한 열이 있으면 그 테이블의 열만 더한다. 두 테이블의 열이 이어진 결과는 편집되지 않으므로, 전에 편집되던 조인이 읽기 전용이 되지 않게 한다.
- 키의 열이 결과에 없으면 전처럼 읽기 전용이다. 바깥 조인이 만든 빈 행은 키가 NULL이라 저장이 실패하고 아무 행도 바뀌지 않는다.
- PostgreSQL 서버 형식(TimescaleDB, Google Cloud SQL 포함)만 쓴다(`PostgreServerExtension.supportsBaseColumnsInResults`). 다른 계열 서버가 같은 답을 주는지는 확인하지 않았다.
- 서버에 보내는 질의는 늘지 않는다. 드라이버가 테이블 이름을 읽을 때 함께 읽어 둔 값이다.

| 쿼리(`t`의 키는 `id`) | 26.6.0까지 | 지금 |
|---|---|---|
| `SELECT id, i FROM (SELECT id, u AS i FROM t) x` | 읽기 전용 | 편집됨. `i`는 `u`에 쓴다 |
| `WITH c AS (SELECT id AS k, i FROM t) SELECT k, i FROM c` | 읽기 전용 | 편집됨. 키는 `k`에서 읽는다 |
| `SELECT id, i FROM (SELECT DISTINCT id, i FROM t) x` | 읽기 전용 | 편집됨 |
| `SELECT a, b FROM t AS x(a, c, b)` | 읽기 전용 | 편집됨 |
| `SELECT id, i FROM (SELECT u AS id, i FROM t) x` | 읽기 전용 | 읽기 전용(키가 결과에 없음) |
| `SELECT id, i FROM (SELECT a.id, b.i FROM t a JOIN t b ON …) x` | 읽기 전용 | 읽기 전용(`t`를 두 번 읽음) |
| `WITH c AS (SELECT id, i FROM t) SELECT a.id, b.i FROM c a JOIN c b ON …` | 읽기 전용 | 읽기 전용(`c`를 두 번 씀) |

이은 열은 직접 읽은 테이블의 열과 같다: 저장, 삭제, 새 행, SQL 생성이 테이블의 열 이름을 쓰고, 쿼리의 데이터 전송은 새 테이블의 열 형식을 그 열에서 정한다.

데이터를 바꾸는 CTE를 FROM에 쓴 쿼리는 26.6.0까지 글을 읽다가 내부 오류가 나서 다른 테이블의 열도 읽기 전용이었다. 이제 그 CTE의 열만 잇지 않는다.

### 여러 묶음의 쿼리 (2027-01-02, 작업 1425)

`ROLLUP`, `CUBE`, `GROUPING SETS`, MySQL·MariaDB의 `WITH ROLLUP`은 열을 빼고 묶은 행도 준다. 빠진 열은 그 행에서 NULL로 보인다. 키가 함께 보이는 행이면 그 칸을 고칠 수 있었고, 저장은 보이지 않던 실제 값을 덮어썼다.
PostgreSQL과 MariaDB의 결과가 그랬다(드라이버가 묶은 쿼리의 열에도 테이블 이름을 준다). MySQL, SQL Server, Oracle의 결과는 전에도 읽기 전용이었고, H2는 이런 묶음을 거절한다.

**규칙:** 이런 묶음이 있는 쿼리의 열은 하나도 잇지 않는다(`SQLResultColumnOrigins.isTableRowQuery`). 결과는 읽기 전용이고, 삭제, 새 행, 행으로 만드는 SQL도 되지 않는다.

- 맨 위의 쿼리와, 그것을 감싼 쿼리, 그것을 읽는 하위 쿼리와 CTE에 모두 적용한다.
- 모든 묶음에 드는 열도 잇지 않는다(`GROUP BY id, ROLLUP(i)`의 `id`). 키가 맞아도 편집할 수 있는 값이 남지 않는다.
- 묶음 열이 하나의 조합뿐인 `GROUP BY`는 전과 같다.
- 이런 쿼리를 테이블과 조인하면 그 테이블의 열은 전처럼 편집된다. 테이블의 행은 비워지지 않는다.
- `GROUP BY id, GROUPING SETS (…)`과 SQL Server의 `WITH CUBE`는 글을 분석하지 못해 전에도 읽기 전용이었다.
- 쿼리의 데이터 전송에서도 잇지 않으므로 새 테이블의 열 형식을 결과의 형식에서 정한다.

| 쿼리(`t`의 키는 `id`) | 26.6.0까지 | 지금 |
|---|---|---|
| `SELECT id, i FROM t GROUP BY ROLLUP(id, i)`(PostgreSQL) | 편집됨 | 읽기 전용 |
| `SELECT id, i FROM t GROUP BY id, i WITH ROLLUP`(MariaDB) | 편집됨 | 읽기 전용 |
| `SELECT id, i FROM t GROUP BY id, i` | 편집됨 | 편집됨 |

### 다른 연결이 만든 테이블의 결과 (2026-12-28, 작업 1011)

**증상:** 앱이 테이블 목록을 읽은 뒤에 다른 연결(다른 프로그램이나 사용자)이 만든 테이블을 쿼리하면 결과가 읽기 전용이었다. 다시 실행해도 같고,
새로 고치거나 다시 연결해야 편집됐다. 그 이름을 만들기 전에 한 번 물은 경우(이름에 마우스 올리기, 실패한 쿼리)도 같았다. 다섯 DB 모두 그랬다.

**원인:** 다 읽은 목록에 없는 이름은 서버에 없는 이름으로 답한다. 자동완성과 이름 강조가 없는 이름을 끊임없이 묻기 때문이다([model-fixes.md](model-fixes.md) "성공한 빈 읽기").
그런데 결과를 준 쿼리의 테이블은 서버에 있는 것이 확실한 이름이다.

**고침:** 결과의 열을 잇는 쪽(`ResultColumnTables`)만 `MissingObjectReadMonitor`로 묻는다. 이름 하나를 읽을 줄 아는 목록(`JDBCStructLookupCache`, `JDBCObjectLookupCache`)은 이 모니터를 보면
없는 이름 하나를 서버에서 읽어 목록의 제자리에 넣는다(`JDBCObjectCache.readMissingObject`, `AbstractObjectCache.insertObject`). 목록 전체를 다시 읽지 않는다. 자동완성, 이름 강조, 탐색기는 전과 같다.

- 묻는 이름은 서버가 읽는 이름과 드라이버가 알려 준 이름뿐이다. 대소문자를 바꿔 시도하는 이름은 전처럼 목록에서만 찾는다.
- 읽지 못한 이름은 1분 동안 다시 묻지 않는다. 같은 쿼리를 되풀이해도 문장이 늘지 않고, 열린 트랜잭션이 만든 테이블은 커밋한 뒤에 찾는다. 새로 고침과 다시 연결은 이 기억을 지운다.
- 오류는 로그에 적고 결과는 전처럼 읽기 전용이다. 쿼리의 취소가 이 읽기도 멈춘다.
- 읽기는 메타데이터 세션이 한다. "단일 연결"에서는 자동 커밋이고 열린 트랜잭션이 없을 때만 읽는다. PostgreSQL은 문장 하나가 실패하면 트랜잭션 전체를 잃는다.
- 읽기는 2초까지만 기다린다(`JDBCLimitedReadMonitor`). SQL Server의 메타데이터 읽기는 커밋하지 않은 DDL의 잠금을 기다린다. 창의 트랜잭션이 만든 테이블이면 창은 읽기를, 읽기는 그 트랜잭션을 기다려 끝나지 않는다.
- 연결 설정에서 추가 메타데이터 읽기를 끄면 읽지 않는다.
- 탐색기에서 이미 펼친 폴더에는 새로 고친 뒤에 보인다. 이름 순서의 제자리에 한 번 보이고, 폴더의 필터도 그대로 적용된다.

**느는 문장:** 새 테이블마다 처음 한 번, 테이블을 읽는 1개와 열·키를 읽는 몇 개(PostgreSQL 5~6, SQL Server 5, MariaDB 6, Oracle 5)다. 그 뒤의 실행에는 늘지 않는다. 찾지 못한 이름은 1분에 1개,
Oracle은 2개(테이블, 패키지)다.

**새 데이터베이스와 스키마 (2026-12-29, 작업 1183):** 이름 하나를 읽을 줄 모르는 짧은 목록(`JDBCObjectCache.isReadAgainForMissingObject`)은 같은 조건에서 목록을 한 번 다시 읽고 없던 이름 하나만 넣는다. MariaDB와 MySQL의 데이터베이스,
SQL Server의 데이터베이스와 스키마다. 26.5.1까지는 그 테이블의 결과가 읽기 전용이었고, SQL 내보내기가 서버가 만드는 열까지 써서 서버가 거절했다. 탐색기의 필터나 연결 설정이 숨긴 데이터베이스는 목록에 없으므로 전과 같다.

- 위의 규칙이 그대로 든다: 메타데이터 세션이 읽고, "단일 연결"의 열린 트랜잭션에서는 읽지 않고, 2초까지만 기다리고, 없는 이름은 1분에 한 번만 읽는다.
- 같은 이름을 동시에 묻는 창이 여럿이어도 한 번 읽는다(`readAgainSync`). 뒤의 창은 앞의 답을 쓴다.
- 느는 문장: 새 데이터베이스마다 목록 읽기 1개. SQL Server에는 새 데이터베이스의 스키마 목록을 처음 읽는 1개가 더 있다. 찾지 못한 이름은 1분에 1개다.
- 창의 트랜잭션이 만들고 커밋하지 않은 SQL Server의 스키마에서는 이 읽기가 잠금을 1초 기다리다 그만둔다(1분에 한 번).

**남은 것:** 목록에서 이름 하나를 찾지 않는 것은 전과 같다: Oracle의 새 스키마와 동의어, Exasol의 테이블, SQL Server와 MariaDB·MySQL이 아닌 DB의 새 데이터베이스와 스키마. PostgreSQL의 새 스키마는 찾는다.
지우고 같은 이름으로 다시 만든 데이터베이스는 새로 고칠 때까지 옛것으로 안다.

### 읽은 뒤 바뀐 열 (2026-12-28, 작업 1127)

**증상:** 결과 표를 연 뒤 Object Explorer에서 그 테이블을 새로 고치고 두 열의 이름을 맞바꾸면(`a→x`, `c→a`도), 표의 저장이 오류 없이 다른 열에 썼다. 키 열이면 다른 행에 썼다. 여섯 DB 모두 그랬다.

**원인:** 표의 열은 모델의 열 객체를 가리키고 문장은 그 객체의 이름을 쓴다. 새로 고치지 않았으면 앱에서 바꾼 이름이 객체를 따라와 맞는 열에 쓴다. 새로 고치면 모델은 새 객체를 만들고 표의 객체에는 옛 이름이 남는다.

**고침(`ResultSetEditPersister.checkTableColumns`):** 문장을 만들기 전에(미리 보기와 저장 모두) 표의 열을 모델의 지금 테이블과 견준다. 틀릴 수 있으면 문장 없이 거절하고 고친 내용은 표에 남긴다. 모델이 테이블의 열을
이미 갖고 있으면 서버에 묻지 않는다.

- 표와 모델이 열 객체를 함께 쓰면 이름은 늘 맞다. 모델에 없는 열은 지웠거나 디자이너에서 지우려는 열이고, 다른 열이 그 이름을 받았을 때만 거절한다(`a`를 지우고 `c→a`).
- 앱이 지운 열은 객체에 표시가 남아(`SQLObjectEditor.ObjectDeleteCommand.updateModel`) 테이블을 다시 읽은 뒤에도 같은 규칙을 쓴다. 디자이너의 저장은 테이블을 다시 읽는다.
- 테이블을 다시 읽어 객체가 다르면, 행을 읽을 때 테이블에 있던 열 전체(`ResultSetEditModel.getTableColumns`, 결과에 없는 열 포함)와 견준다. 지운 열을 뺀 나머지가 지금 테이블의 앞쪽 열과 이름도 순서도 같고, 순번이 그때보다 크지
  않아야 한다. Oracle에서는 탐색기의 Rename이 테이블을 다시 읽어 늘 이쪽이다.
- 결과의 열만 견주면 모자란다: `SELECT id, a`에서 `a`와 `c`가 이름을 맞바꾸면 `id`, `a`는 여전히 그 순서로 있다. 결과에 있는 열의 순번까지 견주어도, 지운 뒤 순번을 다시 매기는 서버에서는 지운 `a`의 자리를 `c`에서 이름을 바꾼 `a`가
  받는다.
- 지운 뒤 순번을 다시 매기는 서버(MySQL, MariaDB, Oracle, SQLite)가 있어 순번이 작아진 것은 허용한다. 커진 순번은 지운 이름으로 새로 만든 열이다(PostgreSQL, SQL Server는 번호를 다시 쓰지 않는다).

- **새 이름으로 이어 주지 않는 이유:** 새로 고친 뒤에 바꾼 이름은 표의 객체에 오지 않는다. 이름만으로는 `a`를 지우고 `c`를 `a`로 바꾼 것과 관계없는 열을 지운 것을 가를 수 없다. 틀린 거절은 새로 고침 한 번이고 틀린 열은 데이터 손실이다.
- **맞는데도 거절하는 것:** 새로 고친 뒤 결과에 없는 열까지 포함해 다른 열의 이름을 바꾸거나 지운 경우, 열을 끝이 아닌 자리에 넣거나 옮긴 경우(MySQL, MariaDB). 결과를 새로 고치면 저장된다. 끝에 더한 열은 거절하지 않는다.
- **남은 것:** 다른 프로그램이 바꾼 이름은 테이블을 새로 고치기 전에는 모른다. MySQL, MariaDB, Oracle, SQLite에서는 새로 고친 뒤에 `a`를 지우고 `c`를 `a`로 바꾸고 끝에 새 `c`를 만들어 열 이름과 순서가 그때와 똑같아진 것도 모른다(`c`가 마지막 열이었을
  때).

### 행을 바꾸지 못한 저장 (2026-12-27, 작업 930)

**문제.** 다른 사람이 지우거나 키를 바꾼 행을 고쳐 저장하면 UPDATE가 0행에 닿는데, 표는 고친 값을 저장된 것으로 보이고 "보류 중인 변경 없음"이라고 했다. 서버에는 그 값이 없었다. 표 뒤의 메시지 탭에만
경고가 남았다. 지우기도 같아 서버에 남은 행이 표에서 사라졌고, 아무것도 하지 않는 `INSTEAD OF` 트리거가 있으면 경고도 없이 "1개 업데이트"라고 했다.

**근본 원인.** 저장 엔진은 오류 없이 끝난 문장을 모두 저장된 것으로 넘겼다. 드라이버가 알린 행 수는 세기만 하고 어느 행의 것인지 남기지 않았다.

**고침.** 엔진이 문장마다 저장된 것으로 아는지를 정한다(`DBDDataStatementInfo.Result`: 저장됨, 저장되지 않음, 알 수 없음). 저장된 행만 받아들이고 나머지는 보류로 남긴다. 화면은 실패한 저장과 같다:
메시지 탭이 앞으로 나오고, 상태는 "저장 실패" 또는 "저장 여부를 알 수 없음"이다.

행 수는 증거의 하나일 뿐이다. 0은 같은 값이 이미 있다는 뜻일 수 있고(MySQL·MariaDB `useAffectedRows`), 수가 오지 않을 수 있으며(SQL Server `SET NOCOUNT ON`), `INSTEAD OF` 트리거의 1은 행이 바뀌었다는 뜻이
아니다. 그래서 행 수로 정할 수 없을 때만 행을 키로 다시 읽어 보낸 값, 처음 읽은 값과 비교한다(`SavedRowCheck`).

- 읽는 때: 행 수가 0이거나 없을 때, 그리고 뷰이거나 트리거가 있는 테이블일 때. **그 밖의 저장에는 읽기가 늘지 않는다.**
- 읽는 곳: 저장과 같은 세션, 같은 트랜잭션. 트랜잭션을 열거나 끝내지 않고, 읽기가 실패해도 저장의 트랜잭션은 그대로다(`SessionStatementGuard`).

| 문장 | 다시 읽은 것 | 결과 |
|---|---|---|
| UPDATE | 보낸 값 | 저장됨 |
| | 처음 읽은 값 | 저장되지 않음 |
| | 둘 다 아님 | 행 수 0이면 알 수 없음, 아니면 저장됨(서버가 반올림하거나 트리거가 정한 값) |
| | 행이 없음 | 저장되지 않음. 행 수가 1 이상이면 알 수 없음 |
| | 옛 키의 행이 없고 새 키의 행이 있음(키를 고침) | 행 수가 1 이상이면 저장됨, 아니면 알 수 없음(전부터 있던 다른 행일 수 있음) |
| DELETE | 행이 있음 | 저장되지 않음 |
| | 행이 없음 | 행 수 0이면 저장되지 않음(이미 지워졌거나 키가 바뀜), 아니면 저장됨 |
| INSERT(행 수 0, 또는 뷰와 트리거) | 보낸 값 | 저장됨 |
| | 다른 값 | 행 수 0이면 알 수 없음, 아니면 저장됨 |
| | 행이 없음 | 행 수 0이면 저장되지 않음, 아니면 알 수 없음(트리거가 키를 바꿈) |
| 모두 | 읽지 못함, 키를 모름 | 행 수가 1 이상이면 저장됨, 아니면 알 수 없음. 새 행은 `INSTEAD OF` 트리거가 있을 수 있으면 알 수 없음 |

- 반올림되어 보이는 열(MySQL·MariaDB의 `FLOAT`, "FLOAT 키로 찾는 행")은 저장된 값을 따로 읽어 보낸 값과 4바이트 수로 비교한다. 보이는 값으로 비교하면, 트리거가 있는 테이블에서 `1234567`을 `1234569`로 고친 것은 둘 다
  `1234570`으로 보여 저장되고도 "저장되지 않음"이었고 다시 저장해도 같았다(작업 961). 트리거가 옛 값을 되돌린 것은 여전히 저장되지 않은 것으로 안다. 읽기는 그런 열을 고쳤고 행 수로 정할 수 없을 때만 는다.
- 새 행의 키는 친 값과 데이터베이스가 만든 값에서 얻는다.
- 트리거가 있거나, 한 DELETE가 다른 행까지 지울 수 있으면(자기 참조 `ON DELETE CASCADE`) 첫 DELETE 앞에서 행이 있는지 읽어 둔다. 있던 행이 없어졌으면 이 저장이 지운 것이다.
- 트랜잭션이 없는 데이터베이스는 문장을 나중에 적용할 수 있어(ClickHouse) "저장되지 않음" 대신 "알 수 없음"이라고 한다.
- 한 행에 문장이 여럿이면(조인한 결과) 모두 저장되어야 저장된 행이다.
- **자동 커밋**: 저장된 행은 커밋하고 나머지만 보류로 남긴다.
- **저장하고 커밋**: 저장되지 않은 행이 있으면 커밋하지 않는다. 커밋은 되돌릴 수 없다. 저장된 문장은 열린 트랜잭션에 남고 사용자가 커밋이나 롤백을 고른다.
- 창을 닫으며 저장할 때 저장되지 않은 행이 있으면 창을 닫지 않는다.
- 함께 지운 자식 행은 확인하지 않는다. 0행이면 전처럼 경고를 쓴다. 부모 행의 DELETE가 결과를 말해 준다.
- 되돌리기 스크립트는 저장되지 않은 행을 0행이 바뀐 행으로 다룬다(전과 같음).

**SQL Server의 답**(mssql-jdbc 13.4에서 잰 것). 서버는 트리거가 낸 행 수와 결과, 문장 자신의 행 수, 새 키의 차례로 답한다. `execute`는 첫 답만 본다. 트리거가 행을 고치면 그 수가 문장의 것으로 쓰였고, 그 뒤에 온 트리거의
오류는 아무도 읽지 않았다. 드라이버는 바로 다음 결과를 새 행의 키로 보므로, 트리거가 `SELECT`하면 그 값이 키가 되었다. 연결 속성 `lastUpdateCount`는 `executeUpdate`에만 듣는다.

- 한 행씩 실행하는 문장은 답을 끝까지 넘겨 마지막 행 수를 쓴다(`SQLServerPreparedStatement.readOwnUpdateCount`). 뒤에 온 오류는 문장의 실패다. 데이터 전송도 같은 길이다. 매개 변수 없는 문장은 `SQLServerStatement`가 같은 방법으로 읽는다.
- 새 행의 키는 드라이버가 붙이는 이름 `GENERATED_KEYS`로 찾는다.
- **Microsoft 드라이버만 이렇게 읽는다.** 다른 드라이버는 전처럼 첫 행 수를 쓰고 다음 결과를 묻지 않는다(`DBCStatement.readOwnUpdateCount`의 기본). 끝을 알리지 않고 같은 답을 되풀이하거나 다음 결과를 묻는 것을 거절하는
  드라이버가 있어서, 물으면 이미 실행한 문장이 끝나지 않거나 실패로 보일 수 있다.
- 읽기는 취소하면 멈추고, 한 문장에서 답 1,000,000개까지만 넘긴다. 그보다 많으면 행 수를 모르는 것으로 하고 행을 다시 읽어 정한다. 그 뒤의 오류는 읽지 않는다.
- jTDS와 Sybase 드라이버는 이 문장을 쓰지 않아 첫 행 수와 드라이버가 준 키 그대로다. 트리거가 있는 테이블은 행을 다시 읽어 정하므로 트리거의 행 수가 틀려도 저장되지 않은 행은 보류로 남는다. 그러나 뒤에 온 트리거의
  오류는 전처럼 읽지 않아, 그 오류가 앞 행의 저장까지 되돌렸으면 앞 행은 저장됨으로 남는다. 서버와 드라이버가 없어 확인하지 못했다.
- `executeUpdate`를 쓰지 않은 이유: 트리거가 `SELECT`하면 문장이 실행된 뒤에 드라이버가 오류를 낸다.
- 서버에 보내는 요청은 늘지 않는다(1개, 이미 받은 답을 읽는다). 한 행씩 넣는 데이터 전송에서 행마다 몇 µs다. 트리거가 있는 테이블과 뷰로 보내는 데이터 전송은 [swing-data-transfer.md](swing-data-transfer.md) "트리거가 결과를 내는 테이블"에 적었다. Agent의 행 도구는 JDBC를 직접 쓰고 `executeUpdate`로 실행해
  처음부터 자기 행 수와 트리거의 오류를 받는다.

**확인**(두 번째 연결로 서버의 값을 읽음):

| 경우 | 전 | 후 |
|---|---|---|
| 다른 세션이 지웠거나 키를 바꾼 행의 수정(PostgreSQL, MySQL, MariaDB, SQL Server, SQLite, Oracle) | 고친 값이 저장된 것으로 보임, 보류 0개 | 저장 실패, 보류 1개 |
| 세 행 중 하나가 없음, 자동 커밋 | 세 행 모두 저장된 것으로 보임 | 두 행 저장, 한 행 보류 |
| 이미 지워진 행의 삭제 | 삭제된 것으로 보임 | 저장 실패, 보류 |
| 키를 바꾸는데 그 행은 없고 새 키의 다른 행이 있음 | 다른 행의 값을 보임 | 알 수 없음 |
| 수동 커밋, 한 행이 없음 | 모두 저장된 것으로 보임 | 저장된 행은 열린 트랜잭션에, 한 행 보류. 쿼리 > 롤백으로 되돌아감 |
| 저장하고 커밋, 한 행이 없음 | 커밋함 | 커밋하지 않음 |
| MySQL·MariaDB `useAffectedRows`, 다른 세션이 이미 같은 값을 넣음 | 저장됨과 경고 | 저장됨 |
| SQL Server 트리거가 0행이나 3행을 고침(`NOCOUNT` 있음과 없음): 수정, 삭제, 삽입 | 저장됨, 수가 0이나 3 | 저장됨, 수가 1 |
| SQL Server 트리거가 행을 고친 뒤 `THROW` | 저장된 것으로 보이는데 서버는 되돌림 | 저장 실패와 트리거의 오류 |
| SQL Server 트리거가 `SELECT`, 자동 증가 키의 새 행 | 새 행에 다른 행의 키가 들어가고, 고치면 그 다른 행이 바뀜 | 자기 키 |
| SQL Server 아무것도 하지 않는 `INSTEAD OF` 트리거: 수정, 삭제 | "1개 업데이트", 표에서 사라짐 | 저장 실패, 보류 |
| 〃 삽입(자동 증가 키) | "1개 삽입" | 알 수 없음 |
| SQL Server `SET NOCOUNT ON`, 없는 행 | 경고도 없이 저장된 것으로 보임 | 저장 실패, 보류 |
| PostgreSQL `BEFORE` 트리거가 `NULL`을 돌려줌: 수정, 삭제, 삽입 | 저장된 것으로 보임 | 저장 실패, 보류 |
| PostgreSQL 자기 참조 `ON DELETE CASCADE`, 부모와 자식을 함께 지움 | 저장됨과 경고 | 저장됨 |
| SQLite `ON CONFLICT IGNORE`로 무시된 새 행 | 저장된 것으로 보임 | 알 수 없음 |
| Oracle 트리거가 새 행의 키를 바꿈 | 친 키로 저장된 것으로 보임 | 알 수 없음 |

레코드 보기, 값 패널, 단일 연결, 창을 닫을 때의 저장도 같은 저장을 지나며 결과가 같다. 회귀 테스트는 실행하지 않았다.

**남은 것**

- 트리거와 자기 참조 외래 키가 있는지는 테이블과 함께 읽은 메타데이터로 안다. 그 뒤에 만든 것은 다른 세션이 만들었든 같은 창에서 만들었든 모르며, 테이블을 새로 고치거나 다시 연결하면 안다. 그동안 트리거가 행의 값을 되돌리면 전처럼 저장됨으로 보고 서버의
  값을 보이며, 외래 키로 함께 지워진 행은 이미 없는 행처럼 저장되지 않았다고 한다.
- MySQL·MariaDB의 수동 커밋(`REPEATABLE READ`)에서 이미 읽은 트랜잭션은 다른 세션의 뒤 변경을 보지 못한다. `useAffectedRows`이면서 그 세션이 같은 값을 넣었으면 저장되지 않았다고 한다.
- 서버가 친 값을 처음 값으로 되돌리면(반올림, 트리거) 저장되지 않았다고 한다. 서버에 친 값이 없는 것은 맞다. 트리거가 없고 행 수가 1인 테이블은 전처럼 저장됨으로 보고 서버의 값을 표에 보인다.
- `INSTEAD OF INSERT` 트리거가 행을 스스로 넣으면 서버가 키를 알려 주지 않아, 저장되었어도 알 수 없다고 한다.
- SQL Server `NOCOUNT`에서는 저장된 행도 메시지의 수가 0이다(전과 같음).

### FLOAT 키로 찾는 행 (2026-12-28, 작업 931)

**문제.** MySQL·MariaDB의 `FLOAT` 열이 키이면 저장이 다른 행을 고치거나 지웠다. 키가 `1234567`인 행과 `1234570`인 행은 표에 똑같이 `1,234,570`으로 보인다. 앞 행을 고치거나 지우면 뒤 행이
바뀌거나 지워지고 저장됨으로 끝났다. 자식 행과 함께 지우기는 뒤 행의 자식 행까지 지웠다. 똑같이 보이는 행이 없으면 키가 `0.1`, `1234567`, `16777216`인 행은 찾지 못해 저장되지 않았다.

**원인.** 서버는 `FLOAT`을 여섯 자리로 반올림해 내주고, `WHERE f = 0.1`은 배정밀도로 비교한다. 표의 값은 저장된 값이 아니므로 그 값으로는 행을 가리킬 수 없다.
연결 속성 `useServerPrepStmts`를 켜도 표의 조회는 준비된 문장이 아니라서 같다.

**고친 것.** 저장은 첫 문장 앞에서, 자기 세션과 트랜잭션에서 저장된 값을 읽는다(`StoredRowKey`). 보이는 값 둘레의 좁은 범위를 인덱스로 읽고, 표가 읽는 방법으로 읽은 값이 보이는 값과 같은 행을 고른다.

| 똑같이 보이는 키 | 저장 |
|---|---|
| 하나 | 저장된 값과 같은 행만 고치거나 지운다 |
| 여럿 | 아무 문장도 보내지 않고 실패한다. 변경은 보류로 남는다 |
| 없음 | 전처럼 "저장되지 않음"("행을 바꾸지 못한 저장") |

- 어느 열이 반올림되는지는 저장할 때 서버에 묻는다(아래 "읽은 뒤에 형식이 바뀐 열"). 범위와 저장된 값을 읽는 글은 테이블이 알려 준다(`DBSEntityRounded`, `MySQLTableBase`). 소수 자리를 정한 `FLOAT(M,D)`는 값을 찾아보지 않는다.
- 저장된 값으로 행 수를 세고, 다시 읽어 확인하고, 되돌리기 스크립트의 행을 읽고, 저장한 행을 표에 다시 읽는다. 자식 행은 계획할 때 읽은 행마다 저장된 값으로 바꾼다.
- 범위를 `UPDATE`의 조건으로 쓰고 행 수를 먼저 세는 방법은 쓰지 않았다. MySQL의 `REPEATABLE READ`에서 세는 문장은 트랜잭션이 시작된 때의 행을 보고 고치는 문장은 지금의 행을 본다. 그 사이 다른 세션이
  `1234570`을 넣으면 1행으로 세고 2행을 고쳤다(MariaDB 11.8은 오류 1020).
- 저장된 값까지 같은 행이 여럿이면(가상 키) 문장이 여러 행을 바꾸므로 저장이 실패한다(작업 1032, "여러 행을 바꾼 저장").
- 친 값은 모든 자리가 있으므로 저장된 값과 같아도 맞는 것으로 본다. 새 행과 고친 키를 다시 읽을 때 쓴다.
- 미리 보기, SQL 생성, Copy As SQL IN의 키 값은 배정밀도로 쓴다(`f = 0.10000000149011612`, `MySQLDialect.getRowKeyOperand`).

**확인**(MySQL 8.4, MariaDB 11.8, 저장 뒤 다른 연결에서 배정밀도로 읽음). 회귀 테스트는 실행하지 않았다.

| 저장 | 전 | 지금 |
|---|---|---|
| `1234567` 고치기, `1234570`이 있음 | `1234570`이 바뀜, 저장됨 | 거절, 바뀐 행 없음 |
| `1234567` 지우기, `1234570`이 있음 | `1234570`이 지워짐, 저장됨 | 거절, 지워진 행 없음 |
| `1234567`을 자식 행과 함께 지우기, `1234570`이 있음 | `1234570`과 그 자식 행이 지워짐 | 거절, 지워진 행 없음 |
| `0.1`, `1234567`, `16777216`, 가장 큰 `FLOAT` 고치기·지우기 | 저장되지 않음 | 저장됨 |

`useServerPrepStmts`, 수동 커밋, 두 열 키, 고유 키, 가상 키, `FLOAT(10,2)`, 키 고치기와 새 행, 트리거가 있는 테이블, 지운 행의 되돌리기 스크립트도 확인했다.

**남은 것**

- 다른 세션이 보이는 행을 지우고 똑같이 보이는 행이 하나 남았으면 저장은 그 행을 고른다. 표에는 저장된 값이 없어 알 수 없다.
- 미리 보기, SQL 생성, Copy As의 글에는 보이는 값만 있다. 그 글을 창에서 실행하면 `1234567`인 행은 찾지 못하거나 `1234570`인 행을 찾는다. 글을 만들 때 범위로 쓰면 두 행이 함께 바뀌므로 쓰지 않았다.
- Agent의 `updateRows`·`deleteRows`는 작업 956에서 같은 방법으로 고쳤다([ai-agent.md](ai-agent.md) "FLOAT 키로 찾는 행").
- 열 필터의 `f = 0.1`은 전처럼 행을 찾지 못한다.

#### 읽은 뒤에 형식이 바뀐 열 (작업 966)

**문제.** 앱은 테이블의 열을 한 번 읽어 둔다. 그 뒤에 다른 연결이 `FLOAT(10,2)`, `DOUBLE`, `INT` 등을 `FLOAT`으로 바꾸면 앱은 여전히 옛 형식으로 알아, 키가 `1234567`인 행을 고치면 `1234570`인 행이 바뀌고 저장됨으로
끝났다. 정수로 읽어 둔 키 열이 소수를 갖게 되면(`FLOAT`, `DOUBLE`, `DECIMAL`) 소수를 잘라 보내, 키가 `0.5`인 행 대신 `0`인 행이 바뀌었다. 뒤의 것은 MySQL에서 확인했고, 자르는 코드는 모든 JDBC 드라이버가 같이 쓴다.

**고친 것.**

- 저장은 `SHOW COLUMNS`로 어느 열이 반올림되는지 묻는다(`MySQLTableBase.readRoundedColumns`). 저장 하나에 테이블마다 한 번이고, 저장한 행을 다시 읽을 때와 자식 행을 계획할 때 한 번씩 더 묻는다. `information_schema`를 쓰지 않은 이유:
  테이블이 없거나 권한이 없으면 오류 대신 0행을 주고, 임시 테이블을 모른다.
- 키에 근삿값 형식의 열이 있을 때만 묻는다. 읽어 둔 열, 결과의 열(조회한 때의 형식), 값 가운데 하나라도 그런 형식이면 묻는다. 그래서 `INT`, `DECIMAL`, `VARCHAR`로 읽어 둔 열도 알아본다.
- 서버가 답하지 않으면 첫 문장 앞에서 실패하고 서버의 오류를 보인다(없는 테이블, 권한, 끊긴 연결). 변경은 보류로 남는다. 읽어 둔 형식으로 대신하지 않는다.
- 정수로 읽어 둔 키 열의 값이 소수이고 그 열의 값 처리기가 소수를 자르면 저장을 거절하고 새로 고치라고 한다(`WholeNumberColumns.isCut`). 처리기가 다루는 값의 형식으로 알므로 데이터베이스를 가리지 않고, 서버에 묻지
  않는다. SQLite(LibSQL, D1)의 `INT` 열은 정말로 `0.5`를 가질 수 있고 처리기가 그대로 보내므로 거절하지 않는다. 소수를 자르지 않고 보내는 방법은 쓰지 않았다: 같은
  처리기(`JDBCNumberValueHandler`)가 열에 쓰는 값도 보내므로, 데이터 전송이 정수 열에 넣는 소수까지 달라진다.
- 트리거가 있는 테이블의 확인("행을 바꾸지 못한 저장")과 되돌리기 스크립트도 같은 답을 쓴다. Agent의 행 도구도 같다([ai-agent.md](ai-agent.md) "FLOAT 키로 찾는 행").
- 미리 보기, SQL 생성, Copy As SQL IN은 묻지 않고 결과의 형식을 쓴다(`MySQLDialect.getRowKeyOperand`). 읽어 둔 형식을 쓰던 때에는 `FLOAT`에서 `DOUBLE`로 바뀐 열의 키 `0.1`이 `0.10000000149011612`가 되어, 저장 뒤에 그 행이 다른 행의 값으로 보였다.
  미리 보기는 저장된 값을 찾지 않으므로 키가 `1234567`인 행에 `1234570.0`을 보인다. 저장은 저장된 값을 쓴다.
- 뷰도 같다. `SHOW COLUMNS`는 식으로 만든 열의 형식도 안다.

**확인**(MySQL 8.4, MariaDB 11.8. 앱이 테이블을 읽은 뒤 다른 연결에서 열을 바꾸고 행을 넣은 다음 다시 조회하고 고침). 회귀 테스트는 실행하지 않았다.

| 바뀐 열 | 전 | 지금 |
|---|---|---|
| `FLOAT(10,2)`, `DOUBLE` → `FLOAT`, 똑같이 보이는 행이 있음 | 다른 행이 바뀌고 저장됨 | 거절, 변경은 보류 |
| `FLOAT(10,0)`, `INT`, `DECIMAL`, `VARCHAR` → `FLOAT`, 〃 | 재지 않음 | 거절, 변경은 보류 |
| 〃, 키 `0.1` | 재지 않음 | 그 행이 바뀜. `INT`이면 거절하고 새로 고치라고 함 |
| `INT` → `FLOAT`·`DOUBLE`·`DECIMAL`, `TINYINT(1)` → `FLOAT`, 키 `0.5`와 `0` | 키가 `0`인 행이 바뀌고 저장됨 | 거절. 새로 고치고 다시 조회하면 저장됨 |
| `FLOAT` → `FLOAT(10,2)`·`DOUBLE`·`DECIMAL` | `FLOAT(10,2)`는 맞음, 나머지는 재지 않음 | 그 행이 바뀜 |
| 조회한 뒤 저장하기 전에 `FLOAT`이 됨 | 재지 않음 | 그 행이 바뀜 |
| 저장하기 전에 테이블이 없어짐 | 재지 않음 | 실패, `Table … doesn't exist` |

권한이 없는 계정으로는 확인하지 않았다.

### 한 행을 찾는 조건의 문자 값 (2026-12-27, 작업 848)

**문제.** SQL Server 드라이버는 문자 값을 모두 `nvarchar`로 보낸다. `char`·`varchar` 키 열의 콜레이션이 `SQL_…`이면 비교가 유니코드 규칙으로 바뀐다. 인덱스의 규칙과 달라 두 가지가 틀어졌다.

- 인덱스에 따로 들어 있는 `ss`와 `ß`(`ae`와 `æ`)가 같아져, 한 행을 고치거나 지우는 문장이 두 행에 맞았다.
- 인덱스로 찾지 못하고 처음부터 끝까지 읽었다(10만 행 테이블에서 행마다 312쪽, 약 66 ms).

**고침.** 행의 키로 찾는 조건은 값을 서버에서 `varchar`로 바꿔 비교한다. 방언이 답한다(`SQLDialect.getRowKeyOperand`, 기본은 값 그대로). UPDATE와 DELETE의 WHERE, 행 수 세기, 저장한 행 다시 읽기,
자식 행 찾기, 되돌리기 스크립트를 만들며 읽는 조건이 모두 이것을 쓴다. 다른 DB의 문장은 그대로다.

| SQL Server 키 열 | 값 | 조건 |
|---|---|---|
| `char`·`varchar`, `SQL_…` 콜레이션(별칭 형식 포함) | ASCII 문자만 | `k = CAST(? AS varchar(8000))` |
| 〃 | 열의 코드 페이지에 있는 문자 | `k = CAST(? COLLATE <열의 콜레이션> AS varchar(8000))` |
| 〃 | 코드 페이지에 없는 문자 | `k = ? COLLATE Latin1_General_BIN2` |
| 그 밖의 콜레이션(Windows, UTF-8, 이진)과 형식(`nvarchar` 등) | | `k = ?` |

- 드라이버 설정(`sendStringParametersAsUnicode=false`)을 쓰지 않는다. 드라이버가 열이 아니라 데이터베이스의 코드 페이지로 바꾸어, 거기 없는 문자가 `?`가 되고 다른 행에 맞는다. `setString`에 `VARCHAR` 형식을
  알려도 `nvarchar`로 간다(mssql-jdbc 13.4).
- 코드 페이지에 없는 문자를 `varchar`로 바꾸면 `?`나 비슷한 글자(`ａ`는 `a`)가 되어 다른 행에 맞는다. 그런 값은 바이트가 같은 값만 맞는 비교를 쓴다. 맞는 행이 없으면 저장되지 않은 변경으로 남는다("행을 바꾸지 못한 저장").
- 코드 페이지는 콜레이션 이름의 `_CP<번호>_`에서 얻는다(`CP1`은 1252). SQL Server 2022의 `SQL_…` 콜레이션 77개가 모두 서버의 `CodePage`와 같고, 그 코드 페이지들에서 Java가 받는 문자는 모두 서버도 잃지 않았다.
- 길이를 8000으로 쓰는 것은 `varchar`의 최대 길이이기 때문이다. 짧게 쓰면 잘린 값이 다른 행에 맞는다. 8000자보다 긴 값은 `varchar(max)`로 쓴다.
- Windows 콜레이션은 두 형식의 규칙이 같아 `ss`와 `ß`가 처음부터 함께 들어가지 않고, `nvarchar` 값으로도 인덱스로 찾는다.
- **일반 모델(jTDS)** 도 같은 문제가 있어 같은 규칙을 쓴다. 이 모델은 열의 콜레이션을 모르므로 ASCII 값은 `CAST`로, 나머지는 바이트 비교(SQL Server 2000에도 있는 `Latin1_General_BIN`)로 찾는다. 바이트 비교는 인덱스로
  찾지 못해, ASCII가 아닌 키는 Windows 콜레이션에서도 인덱스를 끝까지 읽는다. Sybase는 이 문법이 없어 그대로다.
- 결과 표의 필터와 필터 줄의 글은 행의 키가 아니므로 바뀌지 않는다(`DBDAttributeConstraint.isRowKey`).
- SET의 값은 그대로 보낸다. 코드 페이지에 없는 문자를 `varchar` 열에 쓰면 저장을 거절한다(작업 1242, [swing-data-transfer.md](swing-data-transfer.md) "SQL Server varchar 열의 글자"). 일반 모델에서는 전처럼 서버가 `?`나
  비슷한 글자로 저장한다. 키 열을 그렇게 바꾸면 저장한 행을 다시 읽지 못해 표에는 입력한 값이 남고, 되돌리기 스크립트에 들지 않은 행으로 알린다.
- 코드 페이지에서 정의되지 않은 바이트(1252의 `0x81` 등)가 든 키는 드라이버가 `U+FFFD`로 읽어 원래 값을 알 수 없다. 그런 행의 저장은 아무 행도 바꾸지 않고, 변경은 보류로 남는다. 전에는 `SQL_…` 콜레이션에서 다른 행까지 바뀔 수 있었다.
- 값이 글로 들어가는 곳(SQL 생성, Copy As SQL IN, 저장 미리 보기, 저장한 행 다시 읽기)은 ASCII 값을 `CAST` 대신 `'ss'`로 쓴다
  ([swing-result-generate-sql.md](swing-result-generate-sql.md) "키 조건의 문자 값").
- Agent의 행 도구는 이 조건을 쓰지 않는다. 모든 키의 행 수를 먼저 세므로 여러 행을 바꾸지 않고 거절한다.

**확인**(SQL Server 2022, mssql-jdbc 13.4, 자동·수동 커밋, 두 번째 연결로 읽음): `ss`와 `ß`가 함께 든 `varchar`·`char`·별칭 형식·유니크 키의 수정·삭제·자식 행과 함께 지우기에서 한 행만 바뀜, CP1251 열의 `жж`는
`??` 행을 건드리지 않음, UTF-8·Windows 콜레이션과 `nvarchar`의 문장은 그대로. 10만 행에서 150행 저장(되돌리기 스크립트 끔): `SQL_…` 콜레이션 14.6–16.2초에서 1.3–1.5초, Windows 콜레이션은 1.4–2.6초.
일반 모델은 jTDS 대신 Microsoft 드라이버를 붙여 확인했다. jTDS 드라이버와 SQL Server 2000에서는 확인하지 못했다.

### 소수 칸에 친 값 (2026-12-27, 작업 916)

- 증상: MySQL·MariaDB·SQL Server의 `DECIMAL(30,4)` 칸에 친 `922337203685477.5807`이 `…477.6000`(MariaDB), `…477.6250`(SQL Server)으로, `12345678901234567.89`가 `12345678901234568.0000`으로
  알림 없이 저장되었다. 붙여 넣기, CSV 가져오기, 글 열에서 옮긴 값, 열 필터의 값도 같은 길이라 같았다.
- 원인: `JDBCNumberValueHandler.getNumberType`이 소수 자리가 있는 `DECIMAL`(JDBC 형식 3)의 글자를 `Double`(약 16자리)로 바꾸었다. PostgreSQL과 Oracle은 `NUMERIC`(2)으로 알려 주어 처음부터 정확했다.
  그 분기에 적힌 Oracle #3062(dbeaver/dbeaver)는 `FLOAT(126)` 열의 문제였다. 그때 고친 것은 소수 자리가 없는 경우를 `BigDecimal`로 바꾼 것이고, `DECIMAL`은 같은 `case`에 묶여 있었을 뿐이다.
- 고침: `DECIMAL`도 `NUMERIC`처럼 `BigDecimal`로 바꾼다. 데이터베이스도 어림값으로 저장하는 `FLOAT`·`REAL`·`DOUBLE`은 그대로다.
- `BigDecimal`은 `Double`과 달리 앞뒤 공백을 받지 않는다. CSV의 `a, 12.5`가 새로 거절되지 않도록 `DBValueFormatting.convertStringToNumber`가 공백을 떼고 읽는다. `NUMERIC` 칸도 이제 공백을 받는다.
- 저장 미리 보기와 만든 문장의 값은 친 자리 그대로다: `12.50`은 `12.50`, `1e3`은 `1000`. 되돌리기 스크립트는 데이터베이스에서 읽은 값을 쓴다.
- 지나지 않는 길: SQL Server `money`·`smallmoney`(`SQLServerMoneyValueHandler`)와 SQLite(`SQLiteValueHandler`)는 친 글자를 그대로 보낸다. 데이터 비교는 이 처리기를 쓰지 않는다.
- 남은 것
  - Oracle `FLOAT`·`REAL`: 작업 917에서 고쳤다(아래 "Oracle FLOAT 칸에 친 값").
  - 글자를 그대로 보내는 두 곳은 사용자의 숫자 형식을 읽지 않았다: 작업 918에서 고쳤다(아래 "글자를 그대로 보내는 열의 수 형식").
  - SQLite의 `DECIMAL`은 값을 배정밀도 실수로 저장하므로 `922337203685477.5807`이 `…477.6`이 된다. 앱에서 바꿀 수 없다.
- 확인(표의 칸 편집기에 한 글자씩 쳐서 저장하고 다른 연결에서 글로 읽음): MariaDB 11.8, MySQL 8.4, SQL Server 2022, PostgreSQL, Oracle 26ai에서 `922337203685477.5807`, `12345678901234567.89`, `-0.0001`, `1e3`,
  `12.50`이 그대로이고, 다른 열을 고친 행의 소수는 바뀌지 않는다. 독일어(`1.234.567.890.123.456,7891`)와 한국어 형식, 여러 칸 붙여 넣기의 칸 처리, 소수 기본 키를 고치고 넣기와 되돌리기 스크립트,
  `DECIMAL UNSIGNED`와 `DECIMAL(65,30)`, 열 필터, CSV 가져오기, 글 열에서 옮기기도 같다. SQLite는 고친 열의 정렬과 `SUM`이 숫자로 맞다.

### 글자를 그대로 보내는 열의 수 형식 (2026-12-29, 작업 918)

- 증상(26.5.1까지): SQL Server `money`·`smallmoney`와 SQLite의 수 열은 친 글자를 그대로 보냈다. 독일어처럼 소수점이 쉼표인 수 형식에서 `1.234,5`는 `money`에 `1.2345`로, `1,5`는 `15`로 저장되었다. 서버는 쉼표를
  자리 구분으로만 본다. SQLite의 `DECIMAL` 열에는 수가 아니라 글로 저장되어 합계에서 빠졌다.
- 고침: 앱의 수 형식이 읽는 글은 그 수로 저장하고, 읽지 못하는 글은 친 그대로 보낸다. `$12.34`는 전처럼 SQL Server가 읽는다. 순서는 `DECIMAL` 칸과 같다: SQL이 쓰는 모양(`1234.5`)으로 먼저 읽고, 아니면 사용자의 형식으로
  읽는다. 그래서 독일어 형식에서도 `1.234`는 1.234다.
- `money`는 테이블 복사와 CSV 가져오기의 글도 그렇게 읽는다. 다른 DB의 `DECIMAL` 열이 전부터 그렇다.
- SQLite는 셀과 필터에 친 글만 그렇게 읽는다. 수 열에도 글이 저장될 수 있어, 읽거나 옮기거나 행을 찾는 글까지 바꾸면 다른 값이 된다. 그래서 CSV의 `1.234,5`는 SQLite의 수 열에 여전히 글로 들어간다.
- 형식 없는 SQLite 열: [sqlite-untyped-columns.md](sqlite-untyped-columns.md) "친 글과 숫자"

### Oracle FLOAT 칸에 친 값 (2026-12-27, 작업 917)

- 증상: Oracle `FLOAT(126)`·`REAL`·`DOUBLE PRECISION` 칸에 친 `1073741823`이 `1073741800`으로, `922337203685477.5807`이 `922337200000000`으로 알림 없이 저장되었다. 붙여 넣기, CSV 가져오기,
  글 열에서 옮긴 값, 열 필터의 값도 같은 길이다. 읽기와 Oracle 사이의 데이터 전송은 처음부터 정확했다(드라이버가 `BigDecimal`을 준다). 다른 DB의 정수와 실수: [swing-data-transfer.md](swing-data-transfer.md) "FLOAT 열로 옮기는 정수".
- 원인: Oracle `FLOAT(p)`는 이진 126자리(십진 약 38자리)까지의 십진수인데 드라이버는 JDBC의 이진 실수 `FLOAT`, 소수 자리 -127로 알려 준다. 일반 처리기는 소수 자리가 있는 `FLOAT`의 글자를 `Float`(약 7자리)로 바꾸었다.
  `REAL`과 `DOUBLE PRECISION`으로 만든 열도 테이블에는 `FLOAT(63)`, `FLOAT(126)`으로 남으므로 같다.
- 고침: `ext.oracle`의 `OracleFloatValueHandler`가 `FLOAT`의 글자를 `BigDecimal`로 바꾼다. YashanDB는 Oracle 드라이버 정의를 물려받아 이 처리기를 쓴다(서버가 없어 확인하지 못함).
- 이 규칙을 공통 처리기에 두지 않은 이유: 이진 실수 열에 보낸 `BigDecimal`은 서버가 십진수로 읽은 뒤 바꾸므로 지수가 크거나 작으면 값이 달라진다(아래 "실수 칸의 아주 크거나 작은 수").
  공통 처리기는 소수 자리가 있는 `FLOAT`을 `Double`로 바꾸고, 정밀도가 7자리 이하로 알려진 열만 `Float`으로 둔다. PostgreSQL `float4`(정밀도 6)가 그렇다.
  `Double` 0.1은 `float4` 열에 저장된 0.1과 다른 수라 `WHERE f = 0.1::float8`은 그 행을 찾지 못한다.
- `BINARY_FLOAT`은 `Float`, `BINARY_DOUBLE`은 `Double` 그대로다(`OracleBinaryFloatValueHandler`).
- 소수 자리를 알려 주지 않는 이진 실수 열(MySQL·MariaDB `DOUBLE`·`FLOAT`, SQL Server `float`·`real`)의 `BigDecimal`은 작업 922에서 고쳤다(아래 "실수 칸의 아주 크거나 작은 수").
- 확인(칸 편집기에 쳐서 저장하고 `TO_CHAR`로 읽음, Oracle 26ai): `FLOAT(126)`·`FLOAT(10)`·`REAL`·`DOUBLE PRECISION`에 `1073741823`, `922337203685477.5807`, 38자리 수, `0.1`, `12.50`, `-1e-30`, `9e125`(새 행)가 그대로이고,
  저장 미리 보기도 친 자리 그대로다. 47자리 수는 서버가 126비트로 반올림한다. 열 필터가 같은 행을 찾고, 붙여 넣기, 독일어 형식, CSV 가져오기, Oracle끼리의 데이터 전송도 같다.
  `BINARY_FLOAT`·`BINARY_DOUBLE`과 PostgreSQL `float4`·`float8`에 친 값은 전과 같다.

### 실수 칸의 아주 크거나 작은 수 (2026-12-27, 작업 922)

- 증상 1: MySQL·MariaDB `DOUBLE` 칸에 친 `1.2e300`이 `1.0E65`로, `4.9e-320`이 0으로, SQL Server `float` 칸의 `1.23e-40`과 `real` 칸의 `1e-40`이 0으로 알림 없이 저장되었다. SQL Server는 `1.5e39`나 `real`의 `3.4e38`처럼
  맞는 값도 거절했다. 글 열이나 `numeric` 열에서 옮긴 값과 CSV 가져오기도 같았다(MySQL은 알림 없이 바뀌고, MariaDB와 SQL Server는 배치가 실패).
- 원인 1: 소수 자리를 알려 주지 않는 이진 실수 열의 글자를 `BigDecimal`로 바꿨다. 서버는 그것을 십진수로 먼저 읽는데 그 십진수는 지수가 큰 수를 담지 못한다.
- 증상 2: PostgreSQL `float8` 칸의 `1e400`과 `float4` 칸의 `1e40`이 `Infinity`로, `1e-400`과 `1e-50`이 0으로 알림 없이 저장되었다.
- 원인 2: 범위를 벗어난 글자를 Java의 `Float.valueOf`·`Double.valueOf`가 오류 없이 `Infinity`나 0으로 바꾼다.
- 고침:
  - `JDBCNumberValueHandler`: JDBC 형식 `DOUBLE`은 늘 `Double`, `REAL`은 늘 `Float`(JDBC가 정한 4바이트 실수). 이 열에 `BigDecimal`이 오면(`numeric` 열에서 옮긴 값) 보내기 전에 같은 형식으로 바꾼다.
  - SQL Server `float`은 JDBC 형식이 `FLOAT`이라 `SQLServerFloatValueHandler`가 `Double`로 바꾼다. `float(24)`까지는 서버가 `real`로 알려 준다.
  - `DBValueFormatting`: 숫자가 `Infinity`가 되거나 0이 아닌 수가 0이 되면 거절한다. `Infinity`, `NaN`이라고 친 것과 `0`은 받는다. Oracle `BINARY_FLOAT`·`BINARY_DOUBLE`도 같은 검사를 지난다.
- 사용자가 보는 것: 칸 편집기는 닫히지 않고 "a의 값이 잘못되었습니다: Number [1e40] is out of the range of a float"를 보이며, 여러 칸 붙여 넣기는 그 칸을 건너뛰고 같은 이유를 적는다.
  데이터 전송과 CSV 가져오기는 같은 글로 "실행 오류 / 일괄 삽입" 대화 상자를 띄운다. 다른 삽입 오류와 같이 멈추거나, 일괄 삽입을 끄고 그 행을 건너뛸 수 있다.
- `REAL`을 `Double`로 하지 않은 이유: `Double` 0.1은 4바이트 열에 저장된 0.1과 다른 수다. SQL Server는 지금 `real` 열에서 0.1을 찾는데, `float` 매개 변수로 비교하면 찾지 못하게 된다.
- 소수 자리를 알려 주지 않는 `FLOAT`은 공통 처리기에서 `BigDecimal` 그대로다. Oracle처럼 십진수인 데이터베이스가 있을 수 있고, 시험할 서버가 없다.
- Oracle 객체 형식의 속성은 `REAL`·`DOUBLE PRECISION`이라는 이름을 그대로 가지므로 두 이름도 `OracleFloatValueHandler`가 맡는다(십진수. 이 갈래는 서버에서 확인하지 못함).
- 열 필터(전과 후, `0.1`과 `16777217`): SQL Server `real`·`float`·`float(24)`·`float(53)`은 전부터 찾았고 지금도 찾는다. MySQL·MariaDB는 `DOUBLE`, `FLOAT(10,2)`, `DOUBLE(20,5)`에서 찾던 행을 모두 찾고,
  `FLOAT`과 MariaDB `FLOAT(10,2)`의 `16777217`을 새로 찾는다(저장된 `16777216`과 비교).
- 남은 것: MySQL·MariaDB `FLOAT`의 `0.1`은 전처럼 찾지 못한다. 서버가 `FLOAT` 열을 배정밀도 0.1과 비교하기 때문이다.
- MySQL·MariaDB의 `FLOAT` 기본 키로 행을 고치면 값에 따라 0행이던 것은 작업 931에서 고쳤다("FLOAT 키로 찾는 행").
- 남은 것: 드라이버가 8바이트 열을 `REAL`로 알려 주면 그 열에 친 값은 약 7자리가 된다. SQLite의 `REAL`도 8바이트지만 모든 형식을 `SQLiteValueHandler`가 맡아 이 규칙을 지나지 않는다. Snowflake는 `REAL`이 8바이트인데
  형식 목록(`SnowflakeDataTypeCache`)이 그 이름을 `Types.REAL`로 둔다. 시험할 서버가 없어 열이 그렇게 오는지 확인하지 못했다.
- 남은 것: 4바이트 열에 보내는 `Double`(`float8` 열에서 옮긴 값)은 그대로 보낸다. 범위를 벗어나면 SQL Server, MySQL, MariaDB가 거절한다(확인함).
- 확인(칸에 쳐서 저장하고 서버에서 읽음, SQL Server 2022, MySQL 8.4, MariaDB 11.8, PostgreSQL): 8바이트 열의 `1.2e300`, `-1.7976931348623157e308`, `4.9e-320`, `1.2345678901234567e-40`, `1.5e39`와
  4바이트 열의 `3.4e38`, `1e-40`이 친 그대로이고, `1e400`, `1e-400`, `1e40`, `1e-50`은 거절된다. 독일어 형식(`1,5E40`), CSV 가져오기, 글 열과 `numeric` 열에서 옮기기, 4바이트 기본 키를 두 번 고치기,
  Oracle `BINARY_FLOAT`·`BINARY_DOUBLE`과 작업 917의 확인도 다시 했다.

### 비트 칸에 친 값 (2026-12-27, 작업 932)

- 증상: MySQL·MariaDB `BIT(n)`(n > 1)은 비트(`b'00000101'`)로 보이는데 쓸 때는 글자를 십진수로 읽었다. `BIT(64)` 칸에 `101`을 치면 5가 아니라 101(`0x65`)이 저장되고, 열 필터 `101`은 5인 행을 찾지 못했다.
  테이블 복사는 읽은 글자를 그대로 쓰므로 값 5가 101로 알림 없이 바뀌었다. 맨 위 비트가 1인 `BIT(64)`는 음수로 읽혀 SQL·CSV 내보내기에 `-`가 든 글자가 나가고, 그 열이 키이면 행을 저장하지 못했다. 26.4.1에도 있는 문제다.
- 원인: `JDBCNumberValueHandler`가 `BIT(n)`을 이진 글자로 읽으면서, 쓸 때는 다른 숫자 열처럼 십진수로 풀었다.
- 고침: 여러 비트의 열에서 글자는 늘 비트다(`DBValueFormatting.parseBitString`). `101`, `b'101'`, `0b101`을 받고 왼쪽을 0으로 채운다. 다른 글자(`5`, `-1`)와 열보다 긴 비트는 자르지 않고 거절하며, 오류가 바라는 형태를 보여 준다.
  길이는 첫 1부터 센다. `000000100`은 `BIT(8)`에 들어간다.
- 수는 수다. 정수 열에서 옮긴 값은 그 수의 비트가 되고, 음수나 넘치는 수는 서버가 판단한다(`-1`은 `BIT(8)`에서 거절되고 `BIT(64)`에는 1이 64개로 들어간다).
  맨 위 비트가 1인 `BIT(64)`는 부호 없는 수로 보낸다. 음수로 보내면 저장은 되지만 `WHERE`가 그 행을 찾지 못한다.
- `5`를 수 5로 받지 않은 이유: `10`과 `101`은 어느 쪽인지 알 수 없다. 칸이 비트로 보이므로 비트로 읽는다.
- `BIT(1)`과 SQL Server `bit`은 0과 1인 수 그대로다. PostgreSQL `bit(n)`은 자기 처리기(`PostgreBitStringValueHandler`)를 쓴다.
- 확인(MySQL 8.4, MariaDB 11.8, 서버에서 `HEX`로 읽음, 값 0, 5, `b'1000…0'`, `b'1000…1'`, 1이 64개, NULL): 칸 편집, 새 행, 붙여 넣기, `BIT(64)` 키로 고치기와 키 바꾸기, 열 필터, SQL 내보내기(나온 INSERT를 실행함), CSV 내보내기와
  가져오기, "SQL 생성", 저장의 되돌리기 스크립트(실행함), 데이터 비교. SQL Server `bit`과 `BIT(1)`은 전과 같다. 데이터 전송과 Agent 도구는 [swing-data-transfer.md](swing-data-transfer.md) "비트 열", [ai-agent.md](ai-agent.md) "비트 열의 값".
- 확인하지 못한 곳: 형식을 `Types.BIT`과 1보다 큰 정밀도로 알려 주는 다른 DB도 같은 규칙을 따른다. 코드로 보면 Manticore의 `bit` 열, MySQL 처리기를 쓰는 TiDB와 OceanBase(MySQL 모드), 자기 처리기가 없는 일반 JDBC 드라이버다.

### 정수 열에 넣은 소수 (2026-12-28, 작업 981)

**문제.** 정수 열의 칸에 `2.7`을 넣고 저장하면 앱이 `2`를 보내고 "저장됨"으로 끝났다. 저장 뒤의 표에는 `2`가 보이지만 알리는 글이 없었다. 새 행, 행 복제, 위 행에서 복사도 같았다.
앱이 정수로 읽어 둔 뒤 다른 연결이 `DOUBLE`이나 `DECIMAL`로 바꾼 열에서도 그랬다: 서버는 `2.7`을 담을 수 있는데 `2`가 저장되었다.

**원인.** 값 처리기(`JDBCNumberValueHandler`)는 정수 형식의 열에 `setInt`처럼 정수로 보낸다. 키와 검색 조건의 값도 이 처리기가 보내므로 처리기는 바꾸지 않았다. 데이터 전송은 따로 거절한다([swing-data-transfer.md](swing-data-transfer.md) "정수 열로 옮기는 소수").

**고친 것.**

- 저장이 쓰는 값(새 행의 값, 바꾼 칸의 값) 가운데 처리기가 소수를 자를 값이 있으면 저장하지 않고 열과 값을 말한다. 변경은 표에 남는다. 문장을 준비할 때 보므로(`DBDResultSetDataUpdater.checkWrittenValues`) 트랜잭션을 건드리기 전이고,
  미리 보기도 같은 곳을 지나 저장할지 묻기 전에 알린다.
- 자르는지는 키의 확인(작업 966)과 같은 방법으로 안다(`WholeNumberColumns.isCut`). SQLite, LibSQL, D1의 정수 열은 소수를 그대로 받으므로 저장된다.
- 결과가 알려 준 형식이 정수가 아니면 앱이 읽은 뒤에 바뀐 열이므로 새로 고치고 쿼리를 다시 실행하라고 덧붙인다. 진짜 정수 열에는 그 말을 하지 않는다. 결과를 읽은 뒤에 바뀐 열은 구별하지 못한다.
- 앱이 2.7을 그대로 보내고 서버가 3으로 반올림하는 열도 거절한다(작업 1299): `numeric(10,0)`, Oracle `NUMBER(10)`과 `INTEGER`. 981에서는 `DECIMAL(10,2)`의 반올림과 같다고 보아 두었다.
  데이터 전송이 이런 열을 정수 열로 거절하므로(작업 1251) 저장도 같은 규칙을 따른다. Oracle에는 그 밖의 정수 형식이 없다.
  - 앱이 읽은 형식과 결과가 알려 준 형식이 모두 정수일 때만 거절한다(`WholeNumberColumns.isRounded`). 앱이 읽은 뒤에 `DECIMAL(10,2)`가 된 열은 다시 조회한 결과에서 2.7을 저장한다. 앱이 값을 자르지 않으므로 막을 까닭이 없다. 결과를 읽은
    뒤에 바뀐 열은 구별하지 못해 거절하고, 다시 조회하면 저장된다.
  - 키와 검색 조건은 보지 않는다. `NaN`은 PostgreSQL `numeric(10,0)`의 값이므로 보낸다.
- 정수의 배열의 칸에 넣거나 붙여 넣은 소수도 거절한다(작업 1418, 2027-01-02). 26.6.0까지 PostgreSQL `numeric(10,0)[]`, H2 `INT ARRAY`와 `NUMERIC(10, 0) ARRAY`에 `{1.5,2}`를 저장하면 알림 없이 `{2,2}`가 되었다. PostgreSQL `int[]`는 서버가 거절했다.
  형식을 아는 방법은 데이터 전송과 같다(`WholeNumberColumns.isWholeNumberArray`, [swing-data-transfer.md](swing-data-transfer.md) "정수 열로 옮기는 소수"). 배열은 앱이 읽은 열의 형식만 본다: 그 뒤에 `numeric[]`이 된 열은 테이블을 새로 고쳐야 저장된다.
- `2.0`처럼 소수 자리가 0인 값은 전과 같이 저장된다. 바꾸지 않은 칸은 쓰지 않으므로 보지 않는다.
- 칸 편집을 끝낼 때 거절하지 않은 이유: 붙여넣기, 바꾸기, 행 복제, 위 행에서 복사, 값 패널의 길이 모두 다르고, 저장은 한곳을 지난다. 범위를 넘는 수(작업 937)도 저장할 때 거절한다.

**그대로인 것.**

- `DECIMAL(10,2)`에 넣은 `1.239`는 서버가 반올림한다.
- Oracle `NUMBER(10,-2)`에 넣은 `2`는 서버가 `0`으로 반올림하고 알리지 않는다. 소수가 아니므로 이 규칙에 들지 않는다.
- 정수 열에 범위를 넘는 수는 자르지 않고 보내 서버나 열이 거절한다. NaN과 무한대도 거절한다.
- 되돌리기 스크립트는 서버의 값을 읽어 만들므로 바뀐 열의 `2.7`을 그대로 되돌린다.
- 열 필터의 값(`v > 2.5`), Agent의 행 도구가 `INT` 열에 하는 거절(SQLite의 정수 열도 거절). `numeric(10,0)`에는 작업 1299부터 거절한다([ai-agent.md](ai-agent.md) "서버가 바꿔 저장한 값").

**확인**(SQL Server 2022, PostgreSQL 17, MySQL 8.4, MariaDB 11.8, Oracle, SQLite. 다른 연결로 서버의 값을 읽음). 회귀 테스트는 실행하지 않았다.

| 넣은 것 | 전 | 지금 |
|---|---|---|
| `INT`에 `2.7`(고친 칸), `3.7`(새 행) | SQL Server·PostgreSQL·MySQL·MariaDB는 `2`·`3`이 저장됨. Oracle은 `3`·`4`, SQLite는 그대로 | 앞의 넷은 거절, 변경은 표에 남음. Oracle과 SQLite는 전과 같음 |
| 읽은 뒤 `DOUBLE`·`FLOAT`·`DECIMAL`이 된 열에 `2.7`: 고친 칸, 행 복제, 위 행에서 복사 | `2`가 저장됨 | 거절하고 새로 고치라고 함. 새로 고치고 다시 조회하면 저장됨(MySQL·MariaDB) |
| 〃, `2.7`인 행의 다른 칸을 고침 | 저장됨 | 저장됨 |
| `INT`에 `2.0`, `3.00` | `2`, `3` | 같음 |
| `INT`에 `3000000000` | 거절(범위를 넘음) | 같음. SQLite는 저장됨 |
| `INT`에 `NaN` | 거절(코드로 확인) | 거절. `Infinity`는 칸이 받지 않음 |
| MySQL `TINYINT(1)`, SQL Server `bit`에 `0.5`, `BIGINT`에 `1.5` | 재지 않음 | 거절. `0`, `1`, `9007199254740993`은 저장됨 |
| 저장 확인을 켬 | 재지 않음 | 확인 창이 열리기 전에 거절 |

위 표의 Oracle은 981 때의 값이다. 작업 1299에서 다시 잰 것(MySQL, MariaDB, PostgreSQL, SQL Server, Oracle):

| 넣은 것 | 전 | 지금 |
|---|---|---|
| `DECIMAL(10,0)`, `numeric(10,0)`, `NUMBER(10,0)`, Oracle `INTEGER`에 `2.7`(고친 칸), `3.5`(새 행) | 서버가 반올림한 수가 저장되고 "저장됨"으로 끝남(PostgreSQL에서 잼) | 거절, 변경은 표에 남음 |
| 〃에 `2.0`, `DECIMAL(10,2)`에 `1.239` | `2`, `1.24` | 같음 |
| PostgreSQL `numeric(10,0)`에 `NaN`, Oracle `FLOAT`에 `2.5` | 재지 않음 | 저장됨 |
| 읽은 뒤 `DECIMAL(12,2)`가 된 열에 `2.7`(다시 조회한 결과) | 재지 않음 | 저장됨 |
| 〃, 키 열이 `2.7`인 행의 다른 칸을 고침(SQL Server는 재지 않음) | 재지 않음 | 저장됨 |
| SQLite `DECIMAL(10,0)`과 `INT`에 `3.7`, `2.7` | 그대로 저장됨 | 같음 |

### 데이터베이스가 만드는 열 (2026-12-19, 결함 460)

**증상:** PostgreSQL 생성 열(`GENERATED ALWAYS AS (…) STORED`)과 `GENERATED ALWAYS AS IDENTITY` 열을 그리드가 편집할 수 있는 열로 다뤘다.
칸 편집기·바꾸기·값 패널·레코드 보기가 값을 받았고, 저장은 428C9(`column "total" can only be updated to DEFAULT`, `cannot insert a non-DEFAULT value
into column "id"`)로 실패해 저장의 문이 롤백되고 변경은 표에 남았다. MariaDB·MySQL 생성 열(1906·3105), SQL Server 계산 열·IDENTITY·rowversion,
Oracle 가상 열(ORA-54017)도 같았다.

**원인:** 열을 고칠 수 있는지는 모델의 `DBExecUtils.isAttributeReadOnly`가 정한다. 이 판단은 결과 집합 메타데이터의 읽기 전용 표시만 보는데
`JDBCColumnMetaData.isReadOnly`는 늘 거짓이다(드라이버 값을 읽지 않음). 테이블 열의 "자동 생성"(`isAutoGenerated`)은 serial·BY DEFAULT identity·AUTO_INCREMENT처럼
값을 받는 열도 덮으므로 읽기 전용의 근거가 될 수 없고, 값을 늘 서버가 만드는 열을 알리는 모델 속성이 없었다(SWT도 같은 판단이라 같은 결함이 있었다).

**고침:**
- 모델에 `DBSAttributeGenerated.isGeneratedAlways()`를 두고 드라이버 열이 구현한다. `DBExecUtils.isGeneratedAlways`가 결과 열의 테이블 열을 보고,
  `isAttributeReadOnly`·`getAttributeReadOnlyStatus`가 그런 열을 읽기 전용으로 본다. 그리드는 이 판단으로 열의 편집 여부를 정하므로(`ResultSetEditModel.isEditableColumn`)
  칸 편집기·붙여넣기·바꾸기·기본값·위 행 값 복사·값 패널·레코드 보기가 모두 막히고, 값 패널·레코드 보기는 기존 "읽기 전용 셀" 이유를 보인다. 메타데이터 패널은 그 열을 읽기 전용으로 보인다.
- `DBDResultSetDataUpdater`는 새 행의 INSERT에 그런 열을 넣지 않는다. 행 복제는 자동 생성 열이 아닌 생성 열(MySQL·MariaDB, Oracle 가상 열)의 값도 복사하므로
  그 값이 INSERT에 들어가 서버가 거절했다. 저장 뒤 다시 읽기가 서버가 만든 값을 보인다.
- 열마다:

  | DB | 늘 서버가 만드는 열 | 값을 받는 자동 생성 열(편집 가능) |
  |---|---|---|
  | PostgreSQL | 생성 열(`attgenerated`), `GENERATED ALWAYS AS IDENTITY` (`OVERRIDING SYSTEM VALUE`는 그리드가 쓰지 않음) | serial, `BY DEFAULT` identity |
  | MySQL·MariaDB | `EXTRA`가 `VIRTUAL GENERATED`·`STORED GENERATED` (`DEFAULT_GENERATED`는 식 기본값이라 아님) | `AUTO_INCREMENT` |
  | SQL Server | 계산 열, rowversion(`timestamp`), IDENTITY(`IDENTITY_INSERT`는 그리드가 쓰지 않고, UPDATE는 늘 거절) | 없음 |
  | Oracle | 가상 열(`ALL_TAB_COLS.VIRTUAL_COLUMN`, `XMLTYPE`과 중첩 테이블은 아님: 아래 작업 1055), `GENERATED ALWAYS AS IDENTITY` | `BY DEFAULT [ON NULL]` identity |
  | SQLite | 생성 열(2026-12-29, 작업 853) | `INTEGER PRIMARY KEY` |

**확인:** 아래 "확인 (2026-12-19, 결함 460)".

### Oracle의 XMLTYPE과 중첩 테이블 (2026-12-28, 작업 1055)

**문제.** Oracle의 `XMLTYPE` 열은 그리드에서 고칠 수 없었고, 앱이 만드는 INSERT와 UPDATE에서 말없이 빠졌다. 행 복제, SQL 생성, Copy As SQL INSERT, SQL 내보내기, 되돌리기 스크립트가 모두 그랬다.
지운 행을 되돌리는 스크립트는 "행을 되돌렸다"고 하면서 XML을 NULL로 남겼다. 중첩 테이블 열도 같았다.

**원인.** 데이터 사전(`ALL_TAB_COLS`)의 `VIRTUAL_COLUMN`은 "계산하는 열"이 아니라 "자기 자리에 저장하지 않는 열"이라는 뜻이다. `XMLTYPE`과 중첩 테이블의 값은 숨긴 열이나 다른 테이블에 있어서 `YES`다.
앱은 이것을 가상 열(`GENERATED ALWAYS AS (식) VIRTUAL`)로 읽었다.

Oracle 26ai에서 읽은 값:

| 열 | `VIRTUAL_COLUMN` | `DATA_TYPE_OWNER` | `SEGMENT_COLUMN_ID` | `DATA_DEFAULT` |
|---|---|---|---|---|
| `XMLTYPE`(CLOB, 이진, 개체 관계형 저장) | YES | SYS 또는 PUBLIC | 없음 | 기본값이 있을 때만 |
| 중첩 테이블 | YES | 형식의 소유자 | 없음 | 기본값이 있을 때만 |
| 개체 형식, VARRAY, REF, ANYDATA, `SDO_GEOMETRY` | NO | 형식의 소유자 | 있음 | 기본값이 있을 때만 |
| 진짜 가상 열(숫자, 글, 보이지 않는 열) | YES | 없음 | 없음 | 식 |

**규칙.** 형식의 이름이 아니라 **`VIRTUAL_COLUMN`이 `YES`이고 `DATA_TYPE_OWNER`가 비어 있으면** 가상 열이다. `SEGMENT_COLUMN_ID`는 둘 다 없고, `DATA_DEFAULT`는 기본값이 있는 `XMLTYPE`에도 있어 가르지 못한다.
개체 형식, VARRAY, `XMLTYPE`을 주는 가상 열은 서버가 거절한다(ORA-54003, ORA-54004). 가상 열은 전과 같이 읽기 전용이고 INSERT에서 빠진다.

Oracle 11g는 문서로만 확인했다. 두 열은 11g의 `ALL_TAB_COLS`에도 있다. 11g의 CREATE TABLE 문서는 가상 열이 Oracle 제공 형식이나 사용자 형식일 수 없다고 하면서 같은 쪽에서 `XMLType`은 된다고도 쓴다. 그런 열이
정말 있다면 앱은 쓸 수 있는 열로 보고, 서버가 값을 거절한다. 값이 말없이 사라지지는 않는다.

**값을 쓰는 방법.**

- 파라미터는 값의 글로 그 연결의 `XMLType`을 만들어 넘긴다(`OracleContentXML.bindXml`). 다른 연결에서 읽은 객체를 그대로 넘기면 ORA-17004였고, 그래서 Oracle에서 Oracle의 있는 테이블로 복사하지 못했다.
  바이트로 만들면 서버가 XML 선언의 인코딩으로 읽어, `encoding="EUC-KR"`이라고 적힌 글의 한글이 깨질 수 있다.
- 서버가 받지 않는 XML은 저장이 실패하고 서버의 이유를 보인다. 저장은 롤백되고 변경은 그리드에 남는다.
- SQL 글에서는 [swing-result-generate-sql.md](swing-result-generate-sql.md) "Oracle의 긴 글과 XML".

| 경로 | 전 | 후 |
|---|---|---|
| 그리드에서 고치기, 파일에서 불러오기 | 안 됨 | 됨(5KB, 40KB, 5.2MB, 한글, NULL) |
| 행 복제 | `XMLTYPE`과 중첩 테이블이 말없이 NULL | 중첩 테이블은 복사. `XMLTYPE`은 값 패널 등에서 읽었으면 복사, 아니면 표시하고 열 이름을 알림 |
| SQL 생성, Copy As SQL INSERT, SQL 내보내기 | 열이 말없이 빠짐 | 들어감. 복사는 읽지 않은 값을 주석으로 남김 |
| 테이블 복사, Oracle에서 Oracle의 있는 테이블 | ORA-17004로 실패 | 됨 |
| 테이블 복사, PostgreSQL에서 Oracle, Oracle에서 PostgreSQL | 됨 | 됨 |
| 되돌리기 스크립트 | 말없이 열이 빠짐 | 만들지 않고 열 이름을 알림([undo-script.md](undo-script.md)) |
| 스키마 비교 | 기본값이 있는 `XMLTYPE`을 "원본이 계산하는 열"이라고 알림 | 기본값을 복사하지 않았다고 알림 |
| Agent의 insertRows, updateRows | 됨 | 됨 |

### 실패한 저장의 롤백 (2026-12-06, 앱 변경 290)

**문제.** 수동 커밋 쿼리 창에서 결과 표 저장이 실패하면, 그 저장의 문장뿐 아니라 그 세션의 열린 트랜잭션 전체(그 전에 표에서 저장한 행, 창에서 실행한
UPDATE)가 묻지 않고 롤백되었다. 알림은 "이번 저장의 문을 롤백했습니다"라고 했고, 표는 사라진 앞 저장의 행을 저장된 것으로 계속 보였다.

**근본 원인.** 저장 엔진 `DBDResultSetDataUpdater.executeStatements`는 `txnManager.supportsSavepoints()`가 참일 때만 저장점을 잡는데, JDBC 데이터 소스는
업스트림부터 늘 거짓이다(`JDBCDataSourceInfo.supportsSavepoints`). 그래서 저장점이 늘 null이었고, 실패한 문장 뒤 `rollbackChanges`가
`rollback(session, null)`을 불러 `JDBCExecutionContext.rollback`이 `Connection.rollback()`(트랜잭션 전체)을 했다. 저장점 필드도 실행마다 비우지 않았다.

**바꾼 것(모델 `DBDResultSetDataUpdater`, Swing `ResultSetEditPersister`·`ResultSetGrid`·`EditorMessages`).**
- 트랜잭션 안의 저장(수동 커밋, 또는 저장이 자동 커밋을 잠시 끈 경우)은 문장 앞에 저장점을 **만들어 보고** 잡는다(데이터 전송의 `setInsertSavepoint`와 같은 방법).
  `supportsSavepoints()`는 바꾸지 않았다. 열 값 목록(`SQLQueryColumnValues`)도 2026-12-07(앱 변경 294 B)부터 그 값을 묻지 않고, 트랜잭션이 잃을 것을
  쥐었을 때만 저장점을 만들어 보며, 쥐지 않았으면 저장점 없이 읽고 실패하면 트랜잭션 전체를 롤백한다.
  데이터 전송 원본 읽기(`DatabaseTransferProducer`)는 2026-12-07(앱 변경 291)부터 이 값을 묻지 않고 같은 방법으로 저장점을 만들어 본다.
- 문장이 실패하면 저장점까지만 롤백한다. 그 전에 DB에 트랜잭션이 아직 있는지 묻고(`DBCTransactionProbe`), 서버가 이미 끝냈으면(SQL Server
  `XACT_ABORT ON` 등) 롤백하지 않는다(SQL Server 드라이버는 트랜잭션이 없으면 저장점 롤백을 건너뛰어 성공처럼 보인다). 저장점 롤백이 실패해도 트랜잭션 전체를
  롤백하지 않는다. 성공했거나 저장점까지 롤백한 뒤에는 저장점을 놓는다(Oracle·SQL Server 드라이버에는 놓기가 없어 트랜잭션이 끝날 때까지 남는다).
- 저장 전 트랜잭션이 잃을 것을 쥐지 않았으면 저장점을 잡지 않고, 실패하면 트랜잭션 전체를 롤백한다(아래 "저장 전에 잃을 것이 없던 트랜잭션").
- 엔진이 무엇을 되돌렸는지(`FailedSaveRollback`: `OWN`, `SERVER_ENDED`, `KEPT`, `FAILED`)를 `Outcome.rollback`으로 넘기고, 그리드가 알림을 고른다.

| 되돌린 것 | 알림(한국어) |
|---|---|
| 저장의 문만(저장점까지, 또는 잃을 것이 없던 트랜잭션 전체) | 이번 저장의 문만 롤백했습니다. 저장 전에 한 변경은 그대로 있습니다. 변경 내용은 표에 남아 있습니다. |
| 서버가 트랜잭션을 끝냄 | 서버가 트랜잭션 전체를 롤백했습니다(이 저장 전의 변경 포함). 변경 내용은 표에 남아 있습니다. |
| 저장점 없음(드라이버가 거절): 아무것도 되돌리지 않고 롤백 / 유지를 물음 | 아래 "저장점을 만들 수 없는 드라이버" |
| 롤백 실패 | 이번 저장의 문을 롤백하지 못했습니다. 오류 전의 문이 열린 트랜잭션에 남아 있을 수 있습니다. 변경 내용은 표에 남아 있습니다. |

자동 커밋 연결의 저장(저장만의 트랜잭션)은 전과 같다: 저장점까지 롤백한 뒤 저장 트랜잭션 전체를 롤백하고 자동 커밋을 되돌린다("아무것도 저장하지 않았습니다").
롤백이 정말 되었을 때만 그렇다(아래 "결과를 알 수 없는 저장").
저장점이 없어도 같다(엔진은 `KEPT`를 알리지만 저장 Job이 저장만의 트랜잭션을 통째로 롤백하므로 묻지 않는다).

**저장점을 만들 수 없는 드라이버 (2026-12-07, 앱 변경 293).** 사용자에게 "저장점을 못 잡는 드라이버에서 저장이 실패하면 어떻게 할까요?"를 A(롤백하지
않고 무엇이 적용되었는지 알리기), B(실패 뒤 "롤백 / 유지" 묻기), C(저장 전에 확인)로 물었고, 답은 **"B: 실패 뒤 묻기"**였다.
- 엔진(`rollbackChanges`)은 저장점이 없고 저장 전 트랜잭션이 잃을 것을 쥐었을 수 있으면 아무것도 롤백하지 않고 `KEPT`를 알린다. 되돌릴 수 있는 것은 트랜잭션
  전체뿐이고 그것은 사용자의 그 전 작업까지 지우므로, 그 선택을 사용자에게 넘긴다. DB가 트랜잭션이 이미 없다고 답하면 저장점이 있을 때처럼 `SERVER_ENDED`다.
  전에는(`TRANSACTION`) 묻지 않고 `Connection.rollback()`을 했다. 그 값과 그 경우의 글은 지웠다.
- 저장 Job은 오류 전에 실행된 문의 행(`Outcome.executedRows`)과 생성된 키(`Outcome.generatedKeys`)를 넘기고(트랜잭션 없는 연결의 `keepExecuted`와 같은 판단),
  받아들일지는 그리드가 답에 따라 정한다.
- 그리드(`ResultSetGrid.askAfterFailedSave`)는 실패 뒤 EDT에서 묻는다. 끝내기·연결 끊기 전 질문과 같은 구성 요소(`JOptionPane.showOptionDialog`, 경고 아이콘,
  제목 "커밋하지 않은 트랜잭션", 단추 문구 "롤백")이고 단추는 **롤백 / 유지**(English: Roll Back / Keep), 기본 단추는 유지다.
  질문: "{표}에 변경 내용을 저장하지 못했습니다. 드라이버에 저장점이 없어 롤백하면 이 저장 전의 변경을 포함해 열린 트랜잭션 전체가 롤백됩니다."
  그 아래 빈 줄 하나 뒤에 DB 오류의 짧은 글(`ErrorText.summary`: 가장 안쪽 원인의 메시지 한 줄, SQL 없음)이 온다. 어느 답이 맞는지는 오류에 달렸다(값을 고치면
  되는 오류면 유지, 그 밖에는 롤백). 글은 앱의 메시지 구성 요소(`SwingPlatformUI.createMessageComponent`: 너비 480 고정, 낱말 사이에서 줄 바꿈, 한 줄보다 긴 낱말은
  글자 사이에서, 20줄이 넘으면 스크롤 막대)에 넣어 긴 오류에도 창이 화면보다 넓어지지 않는다. 오류 전문은 답한 뒤 Messages에 쓴다(검토 반영 2026-12-07).
  - **롤백**: 쿼리 > 롤백과 같은 공용 경로(`SwingIdleTransactionService.endTransactionAndReport` → `IdleTransactionMonitor.endTransaction` → `commitOrRollback`,
    작업 스레드)로 질문을 띄운 때의 트랜잭션만 롤백한다. 쿼리 관리자와 트랜잭션 상태는 사용자의 롤백으로 기록한다. 표의 변경은 모두 저장하지 않은 변경으로
    남는다. 그 경로가 끝내지 못했으면(그 사이 트랜잭션이 바뀜, 실행 중, 오류: 그 경로의 알림이 먼저 뜬다) 저장의 문은 트랜잭션에 남았으므로 유지와 같이 보인다.
  - **유지**: 아무것도 보내지 않는다. 오류 전에 실행된 저장의 문은 그 전 작업과 함께 열린 트랜잭션에 남으므로 그 행은 저장된 것(커밋 전)으로, 실패한 행과
    실행되지 않은 행은 저장할 변경으로 남는다. 저장 뒤 다시 읽기도 하지 않는다(문장을 보내지 않으므로, 입력한 값과 생성된 키가 보인다).
  - Esc나 창 닫기(×)로 답하지 않고 닫으면 유지다.
  - 저장하고 커밋: 저장 문이 실패하면 커밋하지 않고(전과 같음) 같은 질문을 한다.
  - 질문은 EDT, DB에 보내는 일은 작업 스레드다. 답을 실행할 때까지 표는 저장 중 상태(편집 막힘)다.

| 답 | 트랜잭션 | 표 | 알림(한국어) |
|---|---|---|---|
| 롤백 | 전체 롤백(이 저장 전의 변경 포함) | 모든 변경이 저장할 변경으로 남음 | 열린 트랜잭션 전체를 롤백했습니다(이 저장 전의 변경 포함). 변경 내용은 표에 남아 있습니다. |
| 유지(Esc, 닫기 포함), 오류 전에 실행된 문 있음 | 그대로(그 전 작업과 저장의 앞 문) | 실행된 행은 저장됨, 나머지는 남음 | 열린 트랜잭션을 그대로 두었습니다. 오류 전의 문은 그 트랜잭션에 저장되었고, 나머지 변경 내용은 표에 남아 있습니다. |
| 유지, 실행된 문 없음 | 그대로 | 모든 변경이 남음 | 열린 트랜잭션을 그대로 두었습니다. 변경 내용은 표에 남아 있습니다. |

질문이 뜨지 않는 호출: 결과 표 저장 엔진의 실제 저장(`ResultSetEditPersister`)은 `ResultSetGrid.save` 하나에서만 시작하고 저장 뒤 처리(`finishSave`)도 하나라
모든 경로가 같은 질문을 한다. 레코드 보기 저장(`ResultSetViewerPanel` 레코드 보기 → `grid.save(false)`), 값 편집기(칸 값을 바꾸고 표의 저장을 씀), 쿼리 창 닫기·
앱 끝내기의 저장(`MainFrame.confirmResultChanges`·`requestExit` → `SqlEditorPanel.saveResultChanges` → `QueryResultsView.saveChanges` → `grid.save(true)`)은 저장이
실패하면 닫기·끝내기를 멈추고 같은 질문을 띄운다. 묻지 못하고 롤백하는 경로는 없다. 묶어 둔 드라이버(Oracle, PostgreSQL, SQL Server, MariaDB, Altibase)는
모두 저장점을 만드므로(2026-12-06 드라이버로 직접 확인) 이 질문은 다른 JDBC 드라이버에서만 나온다.

**저장 전에 잃을 것이 없던 트랜잭션(2026-12-06 검토 반영).** 저장점까지만 롤백하면, 저장 전에 트랜잭션이 없던 세션(또는 조회만 한 세션)에 쥔 것 없는 트랜잭션이
열린 채 남았다. Oracle·SQL Server에서는 앱이 그것을 "변경 있음"으로 보여 창을 닫거나 자동 커밋으로 바꿀 때 커밋·롤백을 물었고, SQL Server에서는 저장점 자체가
트랜잭션을 열었다. 그런 트랜잭션은 저장의 것이므로 "저장의 문만 되돌리기"는 그 트랜잭션을 끝내는 것이다.
- 판단: 저장 전에 `QMUtils.isNothingToLose`(2026-12-07까지 `isNothingToLoseBeforeSave`, 데이터 전송 원본 읽기와 함께 씀)가 묻는다. 참이 되는 것은 (1) DB가 트랜잭션이 없거나 쥔 것이 없다고 답했을 때(`QMTransactionState` 상태
  NONE이고 서버의 답, 즉 `DBCServerTransaction` NONE 또는 EMPTY이고 명시적 BEGIN이 보이지 않음), (2) DB와 쿼리 관리자가 둘 다 조회만 했다고 할 때
  (`QMTransactionState.isReadOnly()`: DB가 읽기 잠금·스냅숏만 쥐었다고 확인했고 쿼리 관리자가 본 문장에 데이터 변경·잠그는 읽기·명시적 BEGIN이 없음.
  연결 종류 설정에 따라 앱이 이미 스스로 끝내는 트랜잭션과 같은 기준)뿐이다. 그 밖의 모든 경우(질의가 없는 DB, 권한 없음, 질의 실패, 답 뒤에 실행된 문장이
  답을 덮음, 쿼리 관리자 없음)는 "쥔 것이 있을 수 있음"으로 보고 저장점 길을 그대로 간다. 위험한 쪽(그 전 작업이 있는데 없다고 봄)으로 틀리지 않게,
  "없음"은 DB의 답으로만 정한다.
- 출처와 비용: DB에 묻는 것(`QMUtils.refreshTransactionState`, 질의 하나)을 고른 것은 앱이 들고 있는 상태(`QMUtils.getTransactionState`)는 마지막 사용자
  작업 뒤의 답이라 그 뒤의 일을 모를 수 있고, 쿼리 관리자가 없거나 질의가 없는 DB에서는 "없음"을 문장 분류로 정하기 때문이다. 다만 앱이 들고 있는 상태가
  이미 "쥔 것이 있음(조회만이 아님)"이면 묻지 않는다: 그 경우 답이 무엇이든 저장점 길이고, 그 전에 변경한 트랜잭션의 두 번째 저장부터는 왕복이 늘지 않는다.
  측정(시험 VM, 같은 연결의 `SELECT 1` 왕복 중앙값 약 60 ms)은 아래 표.

  | DB | 조회만 한 트랜잭션(저장이 묻는 경우) | 트랜잭션 없음 | 변경을 쥔 트랜잭션(저장은 묻지 않음) |
  |---|---|---|---|
  | Oracle | (조회는 트랜잭션을 열지 않음) | 중앙값 60 ms(PL/SQL 호출 1번, 왕복 1) | 61 ms |
  | PostgreSQL | 121 ms(저장점·질의·놓기, 왕복 약 2) | 0.003 ms(드라이버의 연결 상태, 왕복 없음) | 121 ms |
  | SQL Server | (조회가 연 쥔 것 없는 트랜잭션: 11 ms, 왕복 1) | 8 ms(왕복 1) | 11 ms |
  | MariaDB | 272 ms(`DO 0`, `innodb_trx` 두 번 읽기와 그 사이 0.11초 대기) | 60 ms(왕복 1) | 121 ms |

  같은 측정에서 `SELECT 1` 왕복 중앙값은 네 DB 모두 약 60 ms(최솟값 8~60 ms, 시험 VM 터널). 20번 반복의 중앙값.
  조회만 한 트랜잭션은 질문 하나로 판단하지 않는다(`isReadOnly`는 DB의 답과 쿼리 관리자의 문장을 함께 본다).
- 실패하면 `rollback(session, null)`로 트랜잭션 전체를 롤백하고 `OWN`을 알린다(서버가 이미 끝냈어도 끝낼 것이 저장의 것뿐이므로 같다). 성공한 저장은 전처럼
  저장의 변경을 쥔 열린 트랜잭션을 남긴다(사용자가 커밋).
- 저장점을 놓을 수 없는 Oracle·SQL Server: 성공한 저장의 저장점은 트랜잭션이 끝날 때까지 남는다. 한 트랜잭션에서 이름 없는 저장점 + UPDATE를 2000번 해도
  오류가 없었고, 첫 저장점으로 롤백도 되었다(Oracle은 커밋 뒤 그 저장점이 ORA-01086으로 사라짐, SQL Server는 커밋 뒤 드라이버가 저장점 롤백을 건너뜀).
  두 DB 모두 저장점 수의 상한은 보이지 않았다. 이 변경으로 트랜잭션이 없던 세션의 첫 저장은 저장점을 아예 만들지 않는다.

**DB별.**

| DB | 저장점 | 실패 뒤 트랜잭션 |
|---|---|---|
| Oracle | 만듦, 놓기 없음(ORA-17023) | 같은 트랜잭션 ID, 그 전 작업 남음 |
| PostgreSQL | 만듦·놓음 | 실패가 트랜잭션을 중단시키지만 저장점 롤백으로 다시 쓸 수 있음(그다음 SELECT·저장·UPDATE 성공), 같은 xid |
| SQL Server | 만듦, 놓기 없음. 트랜잭션이 없으면 저장점이 트랜잭션을 연다(`@@TRANCOUNT` 1) | `XACT_ABORT OFF`(기본): 그 전 작업 남음. `XACT_ABORT ON`: 서버가 실패한 문장과 함께 트랜잭션 전체를 롤백(`@@TRANCOUNT` 0) → 엔진은 롤백하지 않고 "서버가 트랜잭션 전체를 롤백"을 알림 |
| MariaDB | 만듦·놓음 | 같은 `trx_id`, 그 전 작업 남음 |

#### 확인 (2026-12-06)

전 = `origin/command` 4781719e72 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트(OS 입력 없음), 한국어. 시험 VM의 Oracle(1521)
`CHR_290_S.CHR_290_T`, PostgreSQL·SQL Server·MariaDB DB `chr_290`의 `chr_290_t`(`id` 기본 키, `v`에 `'bad'`를 거부하는 CHECK). 저장 실패 = 행 2의 `v`를
`'bad'`로 고친 UPDATE. (a) 그 UPDATE 하나, (b) 새 행 50의 INSERT(성공) 뒤 그 UPDATE. 그 전 작업 = 표에서 저장한 새 행 10, 또는 창에서 실행한
`UPDATE … SET v = 'typed' WHERE id = 3`. 세션이 보는 값과 서버 트랜잭션(Oracle `dbms_transaction.local_transaction_id`, PostgreSQL
`pg_current_xact_id_if_assigned()`, SQL Server `@@TRANCOUNT`, MariaDB `information_schema.innodb_trx`)은 창의 JDBC 연결에서 직접 읽었다(쿼리 관리자 기록 없음).

| 경우(수동 커밋) | 전(네 DB 같음) | 후(네 DB 같음) |
|---|---|---|
| 표 저장 행 10 → 실패 (a) | 행 10 사라짐, 서버 트랜잭션 없음, 앱 "트랜잭션 없음". 표는 행 10을 저장된 행으로 보임. 알림 "이번 저장의 문을 롤백했습니다" | 행 10 남음, 같은 트랜잭션(ID 같음), 알림 "이번 저장의 문만 롤백 … 저장 전에 한 변경은 그대로"(검토 전 빌드는 "그 전의 변경은 열린 트랜잭션에 그대로") |
| 표 저장 행 10 → 실패 (b) | 행 10·50 모두 사라짐, 트랜잭션 없음 | 행 10 남음, 행 50 되돌려짐, 같은 트랜잭션 |
| 실행한 UPDATE → 실패 (a) | `typed` 사라짐(표는 `typed`를 보임), 트랜잭션 없음 | `typed` 남음, 같은 트랜잭션 |
| 실행한 UPDATE → 실패 (b) | `typed`·행 50 사라짐 | `typed` 남음, 행 50 되돌려짐 |
| 자동 커밋, 실패 (b) | 행 50 되돌려짐, "아무것도 저장하지 않았습니다"(맞음) | 같음 |
| 실행한 UPDATE → 저장 성공 | — | 둘 다 열린 트랜잭션에 있음, 같은 트랜잭션 |
| 실행한 UPDATE → 저장하고 커밋 | — | 그 전 변경 1개를 묻고(답: 저장하고 커밋) 둘 다 커밋, 서버 트랜잭션 없음, "변경 내용을 커밋했습니다" |
| 그 전 작업 없음(조회만) → 실패 (a)·(b) | (MariaDB) 트랜잭션 없음 | 검토 반영 뒤: 값은 그대로(행 50 되돌려짐), 서버에 트랜잭션 없음(Oracle 트랜잭션 ID 없음, SQL Server `@@TRANCOUNT` 0, PostgreSQL 연결 상태 IDLE, MariaDB `innodb_trx` 행 없음), 앱 "트랜잭션 없음", 창 닫기·자동 커밋 전환이 묻지 않음. 알림 "이번 저장의 문만 … 저장 전에 한 변경은 그대로". (검토 전 빌드는 쥔 것 없는 트랜잭션이 남았다) |
| 저장 → 실패한 저장 → 고쳐 다시 저장 → 실행한 UPDATE | (MariaDB) 실패에서 행 10 사라짐, 표는 행 10을 계속 보임 | 행 10·`fixed`·`typed` 모두 같은 트랜잭션에 있음(PostgreSQL도 실패 뒤 계속 쓸 수 있음) |
| 그 전 작업 없음(조회만) → 저장 성공 | — | 저장의 변경을 쥔 열린 트랜잭션(앱 `열림, 변경 있음`), 창 닫기·자동 커밋 전환이 물음(전과 같음) |
| SQL Server `SET XACT_ABORT ON` → 실행한 UPDATE → 실패 (b) | — | 서버가 전체 롤백(`@@TRANCOUNT` 0, `typed` 사라짐), 알림 "서버가 트랜잭션 전체를 롤백했습니다(이 저장 전의 변경 포함)" |

쿼리 관리자 기록:
- 저장점 만들기·놓기·저장점 롤백은 쿼리 관리자에 남지 않는다(`JDBCExecutionContext.setSavepoint`·`releaseSavepoint`는 기록하지 않고, 저장점 롤백의
  `handleTransactionRollback(context, savepoint)`는 기록된 저장점이 없어 트랜잭션 행을 만들지 않는다). 성공한 저장 뒤 기록은 전과 같다(저장 문장만).
- 실패한 저장 뒤 트랜잭션 상태(`QMUtils.getTransactionState`)는 열림이고, 데이터 변경 수에 되돌려진 INSERT와 실패한 UPDATE까지 센다(예: 그 전 작업 1개 + (b) 저장
  → 3개). 서버의 답(변경 있음)은 그 전 작업이 있으므로 맞다. 앱 변경 287과 관련된 부분이라 이 변경에서는 고치지 않았다.
- 회귀 테스트는 실행하지 않았다.

#### 확인 (2026-12-07, #293)

전 = `origin/command` 5025e64b1d 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트(OS 입력 없음), 한국어(질문은 영어로도).
저장점을 만들 수 없는 드라이버는 시험용으로만 만든 JDBC 대리 드라이버다(커밋하지 않음,
시험 뒤 등록 지움). 시험 VM PostgreSQL에 위임하고 `setSavepoint`에서 `SQLFeatureNotSupportedException`을 던진다. 실패한 문장만 실패하는 드라이버
(`autosave=always`를 넣음, "px")와 실패가 트랜잭션을 중단시키는 드라이버(넣지 않음, "pa") 둘이다. DB `chr_293`의 `chr_293_t`(`v`에 `'bad'`를 거부하는 CHECK),
수동 커밋. c1 = 창에서 실행한 `UPDATE … SET v = 'typed' WHERE id = 3` 뒤 행 2를 `'bad'`로 고친 저장(첫 문장에서 실패), c2 = 같은 UPDATE 뒤 새 행 50의
INSERT(성공)와 그 UPDATE, c3 = 그 전 작업 없이 c1의 저장(c3b: c2의 저장). 서버 상태는 창의 JDBC 연결에서 `pg_current_xact_id_if_assigned()`로 읽었다.

| 경우(px) | 전 | 후 |
|---|---|---|
| c1, c2, c3, c3b, 저장하고 커밋(c2의 저장) | 묻지 않고 트랜잭션 전체 롤백(xid 없음, `typed`·행 50 사라짐), "열린 트랜잭션 전체를 롤백했습니다" | 아무것도 롤백하지 않고 롤백 / 유지를 물음(같은 xid, `typed`·행 50 남음) |
| 롤백 | — | 공용 경로로 롤백(쿼리 관리자 트랜잭션 끝 committed=false), xid 없음, `typed` → `three`, 행 50 없음. 표의 변경(행 2 `bad`, 행 50 추가)은 저장할 변경으로 남음 |
| 유지, Esc, 창 닫기(×) | — | 같은 xid, `typed`·행 50 남음. c2: 행 50은 저장됨(추가 표시 없어짐), 행 2는 저장할 변경. 알림 "오류 전의 문은 그 트랜잭션에 저장되었고 …", c1·c3: "열린 트랜잭션을 그대로 두었습니다" |
| 저장하고 커밋 → 유지 | (커밋 안 함, 전체 롤백) | 커밋하지 않음(같은 xid, 열린 트랜잭션) |
| c2 → 유지 → 행 2를 `fixed`로 고쳐 저장 → 커밋 | — | 두 번째 저장은 UPDATE 하나만 보냄(INSERT 다시 안 보냄). 커밋 뒤 1 `one`, 2 `fixed`, 3 `typed`, 50 `first` 한 번씩 |
| 자동 커밋, c3b의 저장 | "아무것도 저장하지 않았습니다" | 같음(묻지 않음, 행 50은 추가할 행으로 남음, DB 값 그대로) |

중단 드라이버(pa, c2): 실패 뒤 트랜잭션이 중단되어 창의 조회가 "current transaction is aborted"로 실패한다. 롤백은 위와 같다. 유지하면 표는 행 50을 저장된 것으로
보이지만 그 트랜잭션은 롤백으로만 끝나고, 행 2를 고쳐 다시 저장해도 같은 이유로 실패해 질문이 다시 뜬다("남긴 것").

저장점을 만드는 드라이버(묶어 둔 PostgreSQL, MariaDB)의 c1·c2·c3·저장하고 커밋과 PostgreSQL 자동 커밋 저장은 전과 같다(묻지 않음, "이번 저장의 문만 롤백했습니다 …",
같은 xid·`trx_id`, 그 전 작업 남음, c3은 트랜잭션 없음). 질문은 EDT에서 띄우고 롤백은 작업 Job에서 보낸다(코드로 확인, EDT에서 DB를 기다리는지는 재지 않음).
회귀 테스트는 실행하지 않았다.

### 취소한 저장 (2026-12-07, 앱 변경 295)

**문제.** 수동 커밋 쿼리 창에서 결과 표 저장을 문장 사이에서 취소하면(진행 대화상자의 취소, 끝내기의 "멈추고 끝내기"), 이미 실행된 저장 문장이 열린
트랜잭션에 남았다. 그런데 알림은 "이번 저장의 문만 롤백했습니다"였고, 표는 모든 변경을 저장할 변경으로 남겨 다시 저장하면 같은 INSERT를 또 보냈다(중복 키).
저장하고 커밋을 취소해도 같았다(커밋은 하지 않음).

**근본 원인.** 엔진 `DBDResultSetDataUpdater.executeStatements`는 각 문장 앞에서 `monitor.isCanceled()`이면 오류 없이 `null`을 돌려주었고
`rollbackChanges`를 부르지 않았다(되돌린 것 `NONE`). 저장 Job(`ResultSetEditPersister.SaveJob.executeUpdate`)은 그것을 "Save was canceled" 오류로 바꾸었지만,
수동 커밋 트랜잭션에서 오류 + `NONE`이면 실행된 행을 넘기지 않으므로(`executedRows` 비어 있음) 표는 모든 변경을 남기고, 그리드(`ResultSetGrid.reportSaveError`)는
수동 커밋의 `OWN`·`NONE`에 "이번 저장의 문만 롤백" 글을 골랐다. 미리 보기 스크립트 Job(`createScriptJob`)도 같은 이른 반환을 스스로 오류로 바꾸고 있었다(스크립트는
트랜잭션을 바꾸지 않음). 마지막 문장 뒤의 취소는 finally의 저장점 놓기(`RELEASE SAVEPOINT`)를 멈출 수 있었고, PostgreSQL은 그때 트랜잭션을 중단시키는데 엔진은 성공으로
돌아갔다(전 빌드 PostgreSQL "마지막 뒤" 경우: 트랜잭션 중단, 다음 저장이 늦은 취소로 실패).

**바꾼 것(모델 `DBDResultSetDataUpdater`, Swing `ResultSetEditPersister`).** 새 대화상자·설정·글은 없다. 290·293의 규칙을 그대로 쓴다.
- 엔진: 문장 사이, 마지막 문장 뒤의 취소, 그리고 취소가 저장점 놓기를 멈춘 경우를 실패한 저장으로 끝낸다(`cancelStatements` → `rollbackChanges` + 취소 오류).
  저장점까지 되돌리고, 잃을 것이 없던 트랜잭션은 통째로, 저장점이 없으면 아무것도 되돌리지 않고 `KEPT`(롤백 / 유지 질문), 서버가 끝냈으면 `SERVER_ENDED`.
  실행 중인 문장을 멈춘 취소(드라이버 오류)는 전처럼 실패한 문장 길(`processStatementError`)이다.
- 성공한 저장의 저장점은 finally가 아니라 성공 길에서 놓는다: 놓기 전에 취소를 보고, 놓기가 취소로 실패하면 저장점까지 되돌린다. finally는 실패·취소 뒤 저장점이
  남았을 때만 놓는다.
- 저장 Job: 취소를 오류로 바꾸는 일은 엔진이 오류 없이 모든 문장을 끝낸 뒤 온 취소만 남겼다. 저장 트랜잭션(자동 커밋을 끈 저장)은 통째로 롤백("아무것도 저장하지
  않았습니다", 전과 같음). 수동 커밋의 저장하고 커밋은 문장을 열린 트랜잭션에 둔 채 저장된 것으로 반영하고 커밋만 하지 않는다(커밋 실패와 같은 길, `commitError`
  "Commit was canceled"). 수동 커밋의 저장은 성공이다(문장은 열린 트랜잭션에 있고 표가 받아들임). 미리 보기 스크립트 Job의 변환은 엔진이 하므로 지웠다.

드라이버가 실행 중인 문장의 취소에 하는 일(전·후 같음): PostgreSQL 57014, MariaDB 1317, SQL Server HY008, Oracle ORA-01013. 네 DB 모두 그 문장만 되돌리고
저장점 롤백으로 저장의 앞 문장도 되돌린다. 다만 SQL Server에서 트리거 안의 문장을 취소하면 서버가 트랜잭션 전체를 롤백했다(아래 표, "서버가 트랜잭션 전체를
롤백" 알림이 사실대로 나옴).

#### 확인 (2026-12-07, #295)

전 = `origin/command` 7b573e2d48 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트(OS 입력 없음), 한국어(PostgreSQL 첫 경우는
영어로도). 시험 VM의 Oracle(1521) `CHR_295_S.CHR_295_T`, PostgreSQL·SQL Server·MariaDB DB `chr_295`의 `chr_295_t`(행 1~3, 행 `v = 'slow'`의 INSERT는 트리거가
5초 잠). 경우마다 새 행 30개(id 100~129)를 저장하고 취소한 뒤, 표가 남긴 변경을 다시 저장했다. 그 전 작업 = 창에서 실행한 `UPDATE … SET v = 'typed' WHERE id = 3`.
취소는 저장 Job의 `cancel()`(진행 대화상자 경우는 그 대화상자의 취소 단추)로, 사이 = 저장 시작 1초 뒤(SQL Server 후 빌드는 0.12초: 30문장이 약 0.3초에 끝남),
실행 중 = 첫 문장(트리거) 1.5초 뒤, 마지막 뒤 = 모든 문장이 실행된 직후. 세션이 보는 값과 서버 트랜잭션은 창의 JDBC 연결에서 직접 읽었다.

| 경우(수동 커밋, 그 전 작업 있음) | 전 | 후 |
|---|---|---|
| 사이에서 취소 | PostgreSQL 18행, MariaDB 16행, Oracle 19행이 같은 트랜잭션에 남음, 알림 "이번 저장의 문만 롤백", 표 30개 남음 → 다시 저장이 중복 키(23505, 1062, ORA-00001). SQL Server는 1초면 저장이 이미 끝나 재현 안 됨 | 네 DB 모두 0행, 같은 트랜잭션 ID, `typed` 남음, 같은 알림(이제 사실), 다시 저장이 30행을 한 번씩 |
| 사이에서 취소, 그 전 작업 없음 | PostgreSQL 11행, MariaDB 13행, Oracle 19행이 새 트랜잭션에 남음, 같은 알림, 다시 저장 중복 키 | 0행, 트랜잭션 없음(PostgreSQL xid 없음, Oracle ID 없음, SQL Server `@@TRANCOUNT` 0, MariaDB `innodb_trx` 없음), 다시 저장 30행 |
| 자동 커밋, 사이에서 취소 | 0행, "아무것도 저장하지 않았습니다"(맞음) | 같음 |
| 실행 중 취소 | 드라이버 오류로 실패한 저장 길, 0행(맞음). Oracle 전 빌드의 한 번은 트리거 문장이 끝난 뒤 취소가 닿아 1행이 남음 | 0행, 같은 트랜잭션. SQL Server: 서버가 트랜잭션 전체를 롤백(`typed` 사라짐, 전·후 같음, 알림이 그렇게 말함) |
| 마지막 문장 뒤 취소 | 30행이 남았는데 알림 "이번 저장의 문만 롤백", 표 30개 남음, 다시 저장 중복 키. PostgreSQL은 놓기가 취소되어 트랜잭션 중단 | 엔진이 취소를 보면 0행·같은 알림(SQL Server, Oracle), 저장이 끝난 뒤 닿으면 저장 성공으로 30행이 저장된 것(PostgreSQL, MariaDB). 둘 다 표와 DB가 맞음 |
| 저장하고 커밋, 사이에서 취소 | 18~21행이 커밋되지 않고 남음, 다시 저장 중복 키 | 0행, 커밋 안 함(같은 트랜잭션 ID), 다시 저장 30행 |
| 진행 대화상자의 취소 | 18~19행 남음, 다시 저장 중복 키 | 0행, 다시 저장 30행(SQL Server는 대화상자가 뜨기 전에 저장이 끝남) |

대조(후 빌드): 290의 실패한 저장(그 전 작업 있음·없음: 6번째 문장에서 중복 키) — 0행, `typed` 남음, "이번 저장의 문만 롤백"(전과 같음). 292의 저장하고 커밋 —
커밋, 트랜잭션 없음(Oracle·PostgreSQL), "변경 내용을 커밋했습니다". 293의 저장점 없는 대리 드라이버(PostgreSQL `chr_295`): 사이에서 취소하면 롤백 / 유지를
묻고, 롤백 = 트랜잭션 전체(`typed` 사라짐, 알림 "열린 트랜잭션 전체를 롤백"), 유지 = 실행된 17행이 그 트랜잭션에 저장된 것으로 남고 다시 저장은 남은 13행만 보냄.
유지 뒤 알림은 293의 글 "오류 전의 문은 그 트랜잭션에 저장되었고 …"를 그대로 쓴다(새 글을 넣지 않음).
회귀 테스트는 실행하지 않았다.

### 자동 커밋에서 BEGIN으로 연 트랜잭션 안의 저장 (2026-12-26, 작업 751)

자동 커밋 세션에서 사용자가 `BEGIN`(SQL Server `BEGIN TRANSACTION`)으로 연 트랜잭션이 있으면, 저장은 수동 커밋의 열린 트랜잭션에서처럼 그 안에서 한다.

- 저장 Job은 자동 커밋을 끄기 전에 묻는다(`QMUtils.isAutoCommitTransactionOpen`, [transactions.md](transactions.md) "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능"). 열려 있으면 끄지 않고 문장을
  실행한다. 커밋하지 않으며, Messages가 변경이 열린 트랜잭션에 있다고 알린다. 없으면 전처럼 저장만의 트랜잭션으로 저장하고 커밋한다.
- 실패하거나 취소하면 저장 앞에 잡은 저장점까지만 롤백한다. 저장점은 문장으로 만든다(`SessionSavepoints`). 사용자가 연 트랜잭션이므로 쥔 것이 없어도 통째로 롤백하지 않는다.
  저장점을 만들지 못하면 `KEPT`이고 롤백 / 유지를 묻는다(위 "저장점을 만들 수 없는 드라이버"). 자식 행 읽기(`DeleteCascadePlanner`)도 같다.
- 저장하고 커밋은 `COMMIT` 문장을 보낸다(`IdleTransactionMonitor.commitOrRollback`). 그 전 변경이 있으면 함께 커밋된다고 먼저 묻는 것은 같다.

자동 커밋을 껐다 켜면 안 되는 이유: 드라이버는 열린 트랜잭션을 이어받는다. 저장의 커밋은 사용자의 변경까지 커밋하고, 저장이 실패하면 사용자의 변경까지 롤백한다. SQLite는 바꾸기를 거절해 저장할 수
없었다. PostgreSQL에서는 바꾼 것을 안 쿼리 관리자의 확인 질의가 저장과 함께 같은 연결에서 돌아 저장점을 지웠고, 성공할 저장도 트랜잭션을 중단시켰다.

확인(실제 앱, 고치기 전 → 뒤, 스마트 커밋 끔. `BEGIN`; `UPDATE` 행 1; 표에서 행 2를 고치고 행 5를 넣어 저장. 다른 연결에서 읽은 값):

| 상황 | DB | 고치기 전 | 고친 뒤 |
| --- | --- | --- | --- |
| 저장 성공 뒤 `ROLLBACK` | SQL Server, MariaDB | 저장 때 행 1, 2, 5가 모두 커밋됨. `ROLLBACK`은 되돌리지 못함 | 저장 뒤 다른 연결은 전의 값, `ROLLBACK` 뒤에도 전의 값 |
| 같음 | PostgreSQL | 저장이 "an earlier error aborted the transaction"으로 실패하고 행 1의 변경도 사라짐 | 위와 같음 |
| 같음 | SQLite | 저장을 거절("A transaction is open in this session") | 위와 같음 |
| 저장 실패(CHECK 위반) 뒤 `COMMIT` | SQL Server, PostgreSQL, MariaDB | 행 1의 변경까지 롤백됨. "nothing was saved"로만 알림 | 저장의 문만 롤백되고 `COMMIT`이 행 1을 저장 |
| 같음 | SQLite | 저장을 거절 | 위와 같음 |
| 저장하고 커밋 | 네 DB | 단추가 없음 | 먼저 한 변경을 묻고 함께 커밋 |
| `XACT_ABORT ON`에서 저장 실패 | SQL Server | 보지 않음 | 서버가 트랜잭션 전체를 롤백했다고 알림 |
| `BEGIN`을 두 번 한 뒤 저장하고 커밋 | SQL Server | 보지 않음 | 바깥 트랜잭션까지 커밋 |
| 자식 행과 함께 지우기 뒤 `ROLLBACK` | 네 DB | 보지 않음 | 부모와 자식이 모두 되돌아옴. 열린 트랜잭션이 없으면 바로 저장 |
| `BEGIN`; `UPDATE`; `COMMIT` 뒤 저장 | 네 DB | 보지 않음 | 저장만의 트랜잭션으로 커밋 |
| 열린 트랜잭션 없음: 저장 성공, 실패 | 네 DB, Oracle | 저장하고 커밋, 저장의 트랜잭션만 롤백 | 같음 |
| 수동 커밋: 저장 성공, 실패 | 네 DB | 보지 않음 | 열린 트랜잭션에 남음, 저장의 문만 롤백. `BEGIN`으로 연 트랜잭션과 같은 안내 |

SQLite에서 스마트 커밋을 켜고도 열린 트랜잭션이 없을 때와 `BEGIN` 뒤의 저장 성공·실패가 위와 같았다.

### 저장 뒤 다시 읽기와 트랜잭션 상태 (2026-12-07, 앱 변경 292)

**문제.** PostgreSQL·MariaDB 수동 커밋 쿼리 창에서 표를 고쳐 "저장하고 커밋"하면, 앱은 트랜잭션이 없다고 보이는데 DB는 그 세션에 조회 트랜잭션을 쥐고
있었다(PostgreSQL `idle in transaction`, 표의 AccessShareLock, xmin / MariaDB `innodb_trx` RUNNING, 메타데이터 잠금). 다른 세션의
`ALTER TABLE … ADD COLUMN`이 잠금 대기로 끝났고, 상태 줄·창 닫기 질문·쿼리 > 커밋은 아무것도 없다고 보았다. "조회만 한 트랜잭션 자동으로 끝내기"를
켜도 끝나지 않았다. 원칙([idle-transactions.md](idle-transactions.md) "트랜잭션 상태")의 "쥐고 있는데 안 보임"이다.

**근본 원인.**
- 저장하고 커밋은 저장 Job 안에서 커밋하고(`ResultSetEditPersister.SaveJob.executeUpdate`), 저장한 행의 다시 읽기는 그 Job이 끝난 뒤 그리드가 새 Job으로
  한다(`ResultSetGrid.finishSave` → `ResultSetEditPersister.refreshRows`). 그래서 다시 읽기는 커밋 **뒤**, 트랜잭션 밖에서 실행되고, 수동 커밋 세션에서
  새 트랜잭션을 연다(pgjdbc는 트랜잭션 밖의 문장 앞에 BEGIN을 보내고, InnoDB는 표를 읽으면 읽기 뷰와 메타데이터 잠금을 트랜잭션 끝까지 쥔다).
- 다시 읽기 세션은 내부 작업(`DBCExecutionPurpose.UTIL`)이었다. 쿼리 관리자의 트랜잭션 추적(`QMTransactionTracker.handleStatementExecuteBegin`)은
  META·UTIL 문장을 건너뛰어 "다시 물을 것"으로 표시하지 않는다. 커밋 직후 추적은 "없음"으로 두고 한 번 묻는데, 그 답이 다시 읽기보다 먼저 오면
  그 뒤에는 아무도 묻지 않는다.
- 쿼리 > 커밋은 결과를 다시 읽지 않으므로(아래 표 b) 같은 문제가 없다. 그냥 저장(수동 커밋)은 다시 읽기가 이미 열린 저장의 트랜잭션 안이라 상태가 맞다.

**바꾼 것.** 다시 읽기 세션의 목적을 `USER_FILTERED`(사용자 쿼리에 조건을 더한 것, 모델 열거의 뜻 그대로)로 바꿨다. 다시 읽기는 사용자의 쿼리를
키 조건으로 다시 실행하는 것이고, 그리드의 다른 읽기(결과 더 읽기·정렬·필터, `ResultSetViewerPanel` "Read result rows")도 사용자 문장이다.
이제 추적이 그 문장을 보고 읽기 세션이 닫힐 때 DB에 묻는다. 남은 조회 트랜잭션은 사용자의 SELECT가 연 것과 똑같이 보이고(상태 줄 "조회 트랜잭션 · 잠금 유지"),
연결 유형 설정 "조회만 한 트랜잭션은 문장이 끝나면 자동으로 끝내기"가 켜져 있으면 그 자리에서 끝난다. 커밋·롤백을 하나도 더하지 않았다.

이것만 바꾼 첫 실행에서 MariaDB는 "열린 트랜잭션 (문장 0개)"로 보였고 자동으로 끝내기가 듣지 않았다: 커밋 직후의 확인 답("없음")이 다시 읽기가 시작된
뒤에 와서 추적의 시작 시각을 지웠다. 그래서 추적(`QMTransactionTracker.probe`, 모델 번들)이 현재가 아닌 "없음" 답으로는 시작 시각을 지우지 않게 했다
([idle-transactions.md](idle-transactions.md) "저장하고 커밋 뒤 표의 다시 읽기").

**고르지 않은 것과 이유.**
- 커밋 앞에서 다시 읽기(트랜잭션을 남기지 않음): 다시 읽기가 실패하거나 사용자가 취소하면 PostgreSQL은 트랜잭션을 중단시키고, 그 뒤 커밋은 롤백이 되어
  저장(과 함께 커밋하려던 그 전 변경)이 사라진다. 저장점으로 감싸면 왕복이 두 번 늘고 SQL Server `XACT_ABORT ON`의 중단된 트랜잭션은 저장점으로도 살릴 수 없다.
- 다시 읽은 뒤 앱이 롤백·커밋으로 끝내기: 트랜잭션 안전 규칙(묻지 않고 끝내지 않음)이 막는다. 메타데이터 연결로 읽기: 창 세션의 기본 DB·스키마·임시 표를
  모른다.
- 추적이 UTIL 문장 뒤에도 묻게 하기: 모든 내부 작업에 왕복이 늘고, 사용자 문장이 0개라 조회 트랜잭션으로 판단되지 않는다(`isReadOnly`는 사용자 문장 1개
  이상을 요구) — 자동으로 끝내기 설정이 듣지 않는다.

**비용.** 다시 읽기가 끝날 때 트랜잭션 확인 질의 1번(시험 VM 터널에서 PostgreSQL 20~130 ms, MariaDB 약 100~300 ms, SQL Server 약 10 ms, Oracle 약 60 ms.
`probetime` 측정값). 다시 읽기가 없는 저장(삭제만, 다시 읽을 수 없는 결과)은 그대로다. 추적의 고침은 왕복을 더하지 않는다.

**한계.** 쿼리 관리자 화면과 트랜잭션 로그에 다시 읽기 SELECT가 사용자 문장으로 보인다(그리드의 다른 읽기와 같다). 자동으로 끝내기가 꺼져 있으면
저장하고 커밋 뒤에도 조회 트랜잭션이 보인다: DB가 실제로 쥐고 있기 때문이다.

**같은 원인의 다른 경로**(수동 커밋 세션에서 표를 읽는 UTIL 문장, 이 변경에서 고치지 않았고 실행으로 확인하지 않음, 코드로 찾음):
- 실행 계획(`SqlPlanExplainer.explain`, 창 문맥의 "Explain query" UTIL 세션): PostgreSQL `EXPLAIN`도 pgjdbc가 BEGIN을 보내고 계획이 표 잠금을 잡는다.
- 열 값 목록(`SQLQueryColumnValues`, "Read column values" UTIL 세션, 필터 팝업): 결과 문맥에서 표를 읽는다.
- 쿼리 매개변수 값 목록(`QueryParameterForm`, 연결 기본 문맥의 "Read parameter values" UTIL 세션).
- 같은 원인이 아닌 것: 새 행의 위치 읽기(`readByRowLocator`, UTIL)는 저장의 트랜잭션 안이라 남기는 것이 없다.

위 세 경로는 앱 변경 294에서 추적기 한 곳으로 고쳤다(수동 커밋 문맥의 내부 세션이 끝날 때 DB에 물음,
[idle-transactions.md](idle-transactions.md) "앱의 내부 읽기가 연 트랜잭션").

**확인 (2026-12-07, #292).** 시험 VM(PostgreSQL 17, MariaDB 11.8, SQL Server 2022, Oracle 26ai Free)의 내 시험 표 하나(id 키, v, 지연 고유 w)에 수동 커밋
쿼리 창으로 실행했다. 각 순서 뒤에 앱 상태(`QMUtils.getTransactionState`, 상태 줄 열린 트랜잭션 칸, 창 닫기 질문)와 다른 연결에서 본 서버(PostgreSQL
`pg_stat_activity`·`pg_locks`, MariaDB `processlist`·`innodb_trx`, SQL Server `dm_exec_sessions`·`dm_tran_locks`, Oracle `v$transaction`·`v$lock`)를 적고,
둘째 세션이 `ALTER TABLE … ADD COLUMN`을 2초 잠금 제한으로 시도했다(Oracle은 `LOCK TABLE … EXCLUSIVE MODE WAIT 2`, 시도 뒤 되돌림).
순서: a 조회·편집·저장하고 커밋(자동으로 끝내기 끔), b 조회·편집·저장(= 그냥 저장) 뒤 쿼리 > 커밋, c a와 같되 자동으로 끝내기 켬, f 커밋에서 실패하는
저장하고 커밋(지연 고유 위반, PostgreSQL·Oracle), g 문장에서 실패하는 저장(CHECK 위반), h 연결 새로 고침·끊기·연결 뒤 새 창에서 a, e 자동 커밋 연결(대조).

| DB | 순서 | 고치기 전: 앱 / 서버 / 둘째 세션 ALTER | 고친 뒤: 앱 / 서버 / 둘째 세션 ALTER |
|---|---|---|---|
| PostgreSQL | a | 없음, 닫을 때 묻지 않음 / `idle in transaction`, 표·키·고유 인덱스 AccessShareLock, xmin / 잠금 대기 | 조회 트랜잭션 · 잠금 유지(readOnly), 닫을 때 물음 / 같음 / 잠금 대기 |
| PostgreSQL | c | 없음(끝나지 않음) / a와 같음 / 잠금 대기 | "조회 트랜잭션을 끝냈습니다" / idle / 통과 |
| PostgreSQL | f | 없음 / a와 같음 / 잠금 대기 | 조회 트랜잭션 · 잠금 유지 / a와 같음 / 잠금 대기 |
| PostgreSQL | b | 저장 뒤 열린 트랜잭션(변경 있음) / 행 잠금 / 대기 → 커밋 뒤 없음 / idle / 통과 | 같음 |
| PostgreSQL | g, e | 없음 / idle / 통과 | 같음 |
| PostgreSQL | h | (실행하지 않음) | a와 같음 |
| MariaDB | a | 없음 / `innodb_trx` RUNNING(trx_id 0) / 1205 잠금 대기 | 조회 트랜잭션 · 잠금 유지(readOnly) / 같음 / 1205 |
| MariaDB | c | 없음(끝나지 않음) / RUNNING / 1205 | "조회 트랜잭션을 끝냈습니다" / 트랜잭션 없음 / 통과 |
| MariaDB | b | 저장 뒤 열린 트랜잭션(변경 있음) / 대기 → 커밋 뒤 없음 / 통과 | 같음 |
| MariaDB | g, e | 없음 / 없음 / 통과 | 같음 |
| MariaDB | h | (실행하지 않음) | a와 같음 |
| SQL Server | a, c, g, e, h | 없음 / open_transaction_count 1, 잠금 0(암시적 트랜잭션의 빈 트랜잭션, 설계대로 없음) / 통과 | 같음 |
| SQL Server | b | 저장 뒤 열린 트랜잭션(변경 있음) / 대기 → 커밋 뒤 없음 / 통과 | 같음 |
| Oracle | a, c, f, g, e, h | 없음 / 트랜잭션 없음(읽기는 트랜잭션을 열지 않음) / 통과 | 같음 |
| Oracle | b | 저장 뒤 열린 트랜잭션(변경 있음) / TM 잠금 / (둘째 세션의 `ALTER TABLE`이 `ddl_lock_timeout`을 넘겨 멈춰 내 세션을 끊고 `LOCK TABLE … WAIT 2`로 바꿈) → 커밋 뒤 없음 / 통과 | 저장 뒤 같음 / 대기 → 커밋 뒤 없음 / 통과 |

- 다시 읽기는 쿼리 관리자에 `[PG/USER_FILTERED] SELECT * FROM chr_292_t WHERE id = 2 ORDER BY id`로 기록된다.
- 앱 변경 290의 실패 알림은 그대로다(f의 글은 2026-12-07 앱 변경 300에서 DB가 롤백한 경우의 글로 바뀜, 아래 "커밋이 실패한 저장하고 커밋"): f "변경 내용은 열린 트랜잭션에 저장했지만 커밋하지 못했습니다"(PostgreSQL 23505, Oracle ORA-02091), g "이번 저장의 문만
  롤백했습니다. 저장 전에 한 변경은 그대로 있습니다"(4개 DB). 그리드의 행 값도 고치기 전과 같다.
- MariaDB a·c는 다시 읽기 목적만 바꾼 첫 실행에서 "열린 트랜잭션 00:00:05 (문장 0개)"(readOnly 아님)였고 c에서 끝나지 않았다. 추적을 고친 뒤 위 표대로다.
- 시험 도구가 연결 새로 고침 뒤 다시 연결에서 암호 대화상자에 막혀 h는 끊기·연결·새 창으로 바꿨다(연결이 암호를 저장하지 않으므로 앱 동작이 아님).

### 커밋이 실패한 저장하고 커밋 (2026-12-07, 앱 변경 300)

**문제.** 수동 커밋 쿼리 창의 저장하고 커밋이 커밋에서 실패하면(PostgreSQL 지연 제약 23505·23503, Oracle ORA-02091) Messages는 "변경 내용은 열린 트랜잭션에
저장했지만 커밋하지 못했습니다. 쿼리 > 커밋 또는 롤백으로 트랜잭션을 끝내세요"라고 했다. 그런데 두 DB는 실패한 COMMIT에서 트랜잭션을 롤백한다. 저장한 행도,
그 전에 창에서 한 변경도 사라졌는데 표는 행을 저장된 것으로 받아들여 보류 중인 변경이 없어졌다(다시 저장할 길이 없음). 그 뒤 표의 다시 읽기는 0행을 읽고 새
조회 트랜잭션을 열었다. 쿼리 > 커밋이 실패할 때의 오류 대화상자("트랜잭션을 끝내지 못했습니다")와 창 닫기·끊기·끝내기 질문에서 고른 커밋이 실패할 때의 오류도
트랜잭션이 남은 것처럼 말했다.

**근본 원인.** 커밋 실패 뒤에 DB에 트랜잭션이 남았는지 묻지 않고 "남았다"고 가정했다.
- 그리드: `ResultSetGrid.finishSave`가 `commitError`면 늘 `gridedit_commit_failed`를 썼고, 저장 Job(`ResultSetEditPersister.SaveJob.handleCompletion`)은
  문장 오류가 없으면 실행된 행을 넘겨(`keepExecuted`) 표가 받아들였다.
- 쿼리 > 커밋(`SwingIdleTransactionService.endTransaction`)과 끝내기 질문(`ExitTransactionCheck`)은 실패하면 "끝내지 못했습니다"를 쓰고 트랜잭션을 열린 것으로
  두었다.
- 쿼리 관리자는 커밋 이벤트를 `JDBCExecutionContext.commit`의 finally에서 실패해도 보내고, 추적이 DB에 다시 묻는다. 그래서 DB의 답은 이미 있다(`QMUtils.refreshTransactionState`,
  [idle-transactions.md](idle-transactions.md) "트랜잭션 상태"). 고칠 곳은 그 답을 읽지 않은 UI뿐이었다.

**바꾼 것(Swing 번들만).** 커밋이 실패하면 같은 작업 스레드에서 `QMUtils.refreshTransactionState`로 DB에 묻고(`SwingIdleTransactionService.checkFailedCommit`)
셋으로 나눈다. 커밋·롤백을 하나도 더하지 않았다.
- DB가 트랜잭션이 없다고 답함(`ROLLED_BACK`): 그리드는 저장 실패로 알린다("chr_…에 변경 내용을 저장하지 못했습니다. 커밋하지 못해 DB가 트랜잭션을
  롤백했습니다(이 저장 전의 변경 포함). 변경 내용은 표에 남아 있습니다.", 상태 "저장 실패: 보류 중인 변경 내용 N개를 유지함"). 실행된 행을 받아들이지 않으므로
  변경은 보류 중으로 남아 다시 저장할 수 있다. 쿼리 > 커밋과 끝내기 질문의 오류는 "{0}의 트랜잭션을 커밋하지 못해 DB가 트랜잭션을 롤백했습니다. 변경 내용은
  저장되지 않았습니다."이고, 쿼리 > 커밋은 트랜잭션을 열린 것으로 두지 않는다.
- 트랜잭션이 남았다고 답함(`OPEN`): 전과 같다(그리드 `gridedit_commit_failed`, "끝내지 못했습니다").
- DB에 물을 수 없음(`UNKNOWN`, 확인 질의가 없는 드라이버. 연결 끊김은 2026-12-27부터 아래 "결과를 알 수 없는 저장"): 그리드는 행을 저장된 것으로 두되(전과 같은 표, 같은 INSERT를 두 번 보내지 않으려고)
  "커밋하지 못했고, 변경 내용이 열린 트랜잭션에 남아 있는지 확인하지 못했습니다. 표에는 저장된 것으로 보이니 테이블의 데이터를 확인하세요."를 쓴다. 쿼리 > 커밋은
  "트랜잭션이 아직 열려 있는지 확인하지 못했습니다"를 쓴다. 묶어 둔 네 DB는 모두 확인 질의가 있어 이 글은 그 DB에서 나오지 않는다.
- 취소한 커밋("Commit was canceled", 앱 변경 295)은 커밋을 보내지 않았으므로 묻지 않고 전과 같다(`OPEN`).

**고르지 않은 것.** 오류 코드(23505, ORA-02091)로 롤백을 판단하기: DB와 드라이버마다 다르고 같은 코드가 문장 실패에도 나온다. DB의 답은 드라이버와 관계없다.
실패한 커밋 뒤에 앱이 롤백해 상태를 맞추기: 트랜잭션 안전 규칙(묻지 않고 끝내지 않음)이 막는다.

#### 확인 (2026-12-07, #300)

전 = `origin/command` 438a20f6af 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트(OS 입력 없음), 한국어. 시험 VM의 Oracle
`CHR_300_S.CHR_300_T`, PostgreSQL DB `chr_300`의 `chr_300_t`(행 1~3, `v`에 `DEFERRABLE INITIALLY DEFERRED` 고유 제약), SQL Server·MariaDB DB `chr_300`의
`chr_300_t`(지연 제약 없음). 경우마다 창에서 `UPDATE … SET v = 'typed' WHERE id = 3`(그 전 작업)을 실행하고, 새 행 100('one', 지연 고유 위반)·101을 넣었다.
세션이 보는 값과 트랜잭션은 창의 JDBC 연결에서, 표는 다른 연결에서 읽었다.

| 경우 | 전 | 후 |
|---|---|---|
| 수동 커밋, 저장하고 커밋이 커밋에서 실패(PostgreSQL 23505, Oracle ORA-02091) | "저장했습니다 … 열린 트랜잭션에 저장했지만 커밋하지 못했습니다 … 끝내세요", 행 100·101 저장된 것(보류 0개). DB: 트랜잭션 없음(xid·트랜잭션 ID 없음), 100·101 없음, id 3 = `three`(그 전 작업도 롤백). PostgreSQL은 다시 읽기가 0행을 읽고 조회 트랜잭션을 엶 | "저장하지 못했습니다. 커밋하지 못해 DB가 트랜잭션을 롤백했습니다(이 저장 전의 변경 포함). 변경 내용은 표에 남아 있습니다.", 상태 "저장 실패: 보류 중인 변경 내용 2개를 유지함", 행 ADDED, 트랜잭션 없음, 창 닫기 질문 없음. DB는 전과 같음 |
| 수동 커밋, 저장 뒤 쿼리 > 커밋이 실패(PostgreSQL, Oracle) | 오류 대화상자 "{연결}의 트랜잭션을 끝내지 못했습니다." DB: 트랜잭션 없음, 저장한 행 없음 | "{연결}의 트랜잭션을 커밋하지 못해 DB가 트랜잭션을 롤백했습니다. 변경 내용은 저장되지 않았습니다." 트랜잭션 없음 |
| 수동 커밋, 저장 뒤 창 닫기 질문에서 커밋이 실패(PostgreSQL, Oracle, 후 빌드만) | (코드: `window_txn_error` "끝내지 못했습니다. 세션을 그대로 둡니다") | 위와 같은 글, 창은 닫히지 않음 |
| 자동 커밋, 저장이 커밋에서 실패(PostgreSQL, Oracle) | "저장 트랜잭션을 롤백하여 아무것도 저장하지 않았습니다", 행 ADDED(맞음) | 같음 |
| SQL Server: 저장 뒤 서버가 트랜잭션을 롤백하게 한 뒤(`XACT_ABORT ON` 배치) 쿼리 > 커밋 | 커밋이 실패하지 않음(오류·알림 없음), 저장한 행 없음 | 같음(아래 "남긴 것") |
| MariaDB | 커밋이 실패하는 경우를 만들지 못함(지연 제약 없음) | — |

대조(전·후 같음, 네 DB): 성공한 저장하고 커밋 — "변경 내용을 커밋했습니다", 다른 연결에 100·101·`typed`. 문장에서 실패한 저장(id 1 중복) — "이번 저장의 문만
롤백했습니다 …", 보류 3개, `typed`는 열린 트랜잭션에 남음. 저장 중 취소(30행, #295) — PostgreSQL·Oracle·MariaDB "이번 저장의 문만 롤백", 보류 30개, 열린
트랜잭션에 `typed`만. SQL Server는 취소 전에 저장이 끝나 커밋됨(#295와 같음).
쿼리 > 커밋으로 실패한 경우 표의 행은 전처럼 저장된 것으로 남는다(그냥 저장이 이미 받아들인 행, 아래 "남긴 것"의 롤백 줄과 같은 한계).
회귀 테스트는 실행하지 않았다.

#### 확인 (2026-12-19, 결함 460)

시험 객체는 `chr_460`(PostgreSQL 스키마, MariaDB·MySQL·SQL Server 데이터베이스, Oracle `CHR_460_T`·`CHR_460_D`), 끝에 지웠다. 앱은 한국어, 150%.
값은 그리드의 칸 설정 경로(`ResultSetGrid.setCellText`: 값 패널·레코드 보기가 쓰는 길)와 F2(칸 편집기)로 넣었고, 저장 결과는 다른 연결로 읽었다.

- **고치기 전(같은 시험):** PostgreSQL `total`(STORED)·`id`(ALWAYS)·`bd`(BY DEFAULT)에 값이 들어가고 저장은 428C9로 실패, 저장의 문 롤백, 보류 4개 유지.
  새 행에 `id`·`total`을 넣으면 INSERT가 428C9(`OVERRIDING SYSTEM VALUE` 힌트). MariaDB 1906, MySQL 3105, SQL Server(계산 열·IDENTITY·timestamp 갱신 거절),
  Oracle ORA-54017.
- **고친 뒤:**
  - PostgreSQL: 열 편집 여부 `id`·`total` 거짓, `bd`·보통 열 참. `id`·`total`은 F2로 편집기가 열리지 않고 칸 설정은 "읽기 전용 셀". UPDATE는 `bd`·`name`만,
    새 행 INSERT는 `bd, name, qty, price`(행 복제는 `name, qty, price`), 저장 뒤 다시 읽은 행에 서버가 만든 `id`·`total`. 행 삭제 저장. 레코드 보기도 `id`·`total`만 편집 안 됨.
    수동 커밋 연결: 저장은 열린 트랜잭션에 두고(다른 연결에는 안 보임) 저장하고 커밋 뒤 다른 연결에 보임.
  - SQL Server: `id`(IDENTITY)·`total`·`total_p`(PERSISTED)·`rv`(rowversion) 읽기 전용. 새 행과 복제 행의 INSERT는 `name, qty, price`, 저장 뒤 계산 값이 보임.
  - MariaDB 11.8, MySQL 8.4(묶은 MariaDB 드라이버로 연결): `total`(STORED)·`v`(VIRTUAL) 읽기 전용, `id`(AUTO_INCREMENT)는 편집됨. 복제한 행은 생성 열 값을 복사하지만 INSERT에는 들어가지 않는다.
  - Oracle 26ai: `ID`(ALWAYS)·`TOTAL`(가상) 읽기 전용, BY DEFAULT 표의 `ID`는 고치고 새 행에 넣어 저장됨.
  - 변경 미리 보기, SQL 생성 UPDATE는 생성 열을 쓰지 않는다. SQL 생성 INSERT는 아래 "남긴 것".

### 결과를 알 수 없는 저장 (2026-12-27, 작업 797)

**문제.** 저장이 커밋하는 중에 연결이 끊기면 서버는 커밋했을 수 있는데 Messages는 "저장 트랜잭션을 롤백하여 아무것도 저장하지 않았습니다"라고 했다. 다시 저장하면 같은
INSERT가 두 번 들어간다. 같은 글이 롤백이 실패했을 때, 그리고 커밋은 되었고 자동 커밋만 되돌리지 못했을 때도 나왔다. 롤백이 실패하면 저장 Job이 바로 자동 커밋을 켰고,
드라이버는 그때 열린 트랜잭션을 커밋한다. 그래서 MariaDB와 SQL Server에서는 실패한 저장의 앞 문장이 커밋되었는데 "아무것도 저장하지 않았습니다"라고 했다.
수동 커밋의 저장하고 커밋은 연결이 끊긴 때도 행을 저장된 것으로 받아들여, 저장되지 않았으면 고친 값을 다시 저장할 길이 없었다.

**근본 원인.** 저장 트랜잭션을 끝내는 `endSaveTransaction`이 커밋·롤백·자동 커밋 되돌리기의 실패를 모두 하나의 오류로 넘겼고, 그리드는 저장 트랜잭션의 오류를 늘 롤백으로 읽었다.

**바꾼 것(Swing 번들만).** 아는 것만 넘기고 아는 것만 쓴다. 다시 보내는 문장은 없다. 바뀐 내용은 표에 남고 사용자가 저장을 골라야 다시 보낸다.

| 일어난 일 | Messages | 바뀐 내용 |
|---|---|---|
| 서버가 커밋을 거절(지연 제약, 직렬화 실패)하고 롤백이 됨 | 저장 트랜잭션을 롤백하여 아무것도 저장하지 않았습니다(전과 같음) | 보류 |
| 커밋의 답이 오지 않음(연결 끊김, 시간 초과). 자동 커밋의 저장과 저장하고 커밋 | {표}의 변경 내용을 커밋했지만 서버의 응답이 없어 저장되었는지 알 수 없습니다. 다시 저장하기 전에 테이블을 확인하십시오. 상태 "저장 여부를 알 수 없음" | 보류 |
| 문장이 도는 동안, 커밋을 보내기 전에 연결이 끊김 | 저장을 커밋하기 전에 연결이 끊겼습니다 | 보류 |
| 트랜잭션이 없는 연결에서 문장이 도는 동안 끊김 | 실행 중이던 문이 처리되었는지 알 수 없습니다. 상태 "저장 여부를 알 수 없음" | 실행된 행은 저장됨, 나머지는 보류 |
| 롤백 실패 | 이번 저장의 문을 롤백하지 못했습니다(수동 커밋의 글과 같음) | 보류 |
| 커밋됨, 자동 커밋을 되돌리지 못함 | 저장했다는 글 | 저장됨 |

- 롤백이 실패하면 자동 커밋을 켜지 않는다. 켜면 롤백하지 못한 문장이 커밋된다. 세션은 수동 커밋으로 남고 상태 줄이 열린 트랜잭션을 보이므로 사용자가 끝낸다.
- 자동 커밋을 되돌리지 못한 모든 경우에 "저장한 뒤 자동 커밋을 다시 켜지 못했습니다. 세션이 수동 커밋 모드입니다."를 덧붙인다. 저장하는 중에 연결이 끊긴
  세션에는 덧붙이지 않는다. 다시 열리는 세션이 자동 커밋이다([transactions.md](transactions.md) "연결이 끊긴 세션의 커밋 방식", 작업 802).
- 답이 오지 않은 것은 오류 글이 아니라 증거로 가른다: SQLState 08, 드라이버의 오류 분류(`DBExecUtils.discoverErrorType`), `SQLTimeoutException`, 연결 확인(`checkContextAlive`).
  자세한 것: [transactions.md](transactions.md) "답이 오지 않은 커밋".
- 문장이 도는 동안 끊긴 저장에는 복구가 붙이는 "앞에 보낸 것은 저장되었을 수 있습니다"를 보이지 않고 드라이버의 오류를 보인다(작업 803, PostgreSQL에서만 나왔다). 커밋을 보내지 않은 저장 트랜잭션은 저장되지
  않는다. 트랜잭션이 없는 연결에는 그대로 보인다.
- 저장점이 없는 드라이버의 저장이 연결이 끊겨 실패하면 롤백 / 유지를 묻지 않는다. 끝낼 트랜잭션이 없다.
- 자식 행과 함께 지우기, 붙여넣기, 값 패널, 레코드 보기의 저장은 같은 저장 Job을 지난다.

**확인.** 앱과 서버 사이에 시험용 TCP 중계를 두고 COMMIT을 서버에 넘긴 뒤 답을 버리고 끊거나(서버는 커밋함), 넘기기 전에 끊거나, UPDATE에서 끊었다. 저장된 값은 다른 연결로 읽었다.

| 경우 | 전 | 후 |
|---|---|---|
| 자동 커밋, 커밋의 답이 버려짐(PostgreSQL·MariaDB·SQL Server). DB에는 저장됨 | "아무것도 저장하지 않았습니다" | "저장되었는지 알 수 없습니다", 보류 1개 |
| 자동 커밋, 커밋이 서버에 가기 전에 끊김(같은 DB). DB에는 없음 | "아무것도 저장하지 않았습니다" | 위와 같음(앱은 둘을 가릴 수 없다) |
| 수동 커밋의 저장하고 커밋, 위의 두 경우 | "저장했습니다 … 표에는 저장된 것으로 보이니", 보류 0개 | "저장되었는지 알 수 없습니다", 보류 1개 |
| UPDATE가 도는 동안 끊김, 자동 커밋 | "아무것도 저장하지 않았습니다" | "커밋하기 전에 연결이 끊겼습니다" |
| UPDATE가 도는 동안 끊김, 수동 커밋 | "오류 전의 문이 열린 트랜잭션에 남아 있을 수 있습니다" | "커밋하기 전에 연결이 끊겼습니다" |
| 두 행 저장, 둘째 행이 CHECK 위반, 롤백 실패(주입) | "아무것도 저장하지 않았습니다"인데 MariaDB·SQL Server에는 첫 행이 저장됨 | "롤백하지 못했습니다", 첫 행은 열린 트랜잭션에만 있고 쿼리 > 롤백으로 없어짐(네 DB) |
| 커밋됨, 자동 커밋을 켜지 못함(주입, 네 DB) | "아무것도 저장하지 않았습니다", 보류 1개, DB에는 저장됨 | "저장했습니다"와 "세션이 수동 커밋 모드입니다" |
| 서버가 커밋을 거절(PostgreSQL 지연 UNIQUE. SQLite 지연 외래 키는 고친 뒤만 확인) | "아무것도 저장하지 않았습니다", DB에 없음 | 같음 |
| 저장점 없음(주입), 끊김(PostgreSQL·MariaDB) | 롤백 / 유지를 묻고 "열린 트랜잭션을 그대로 두었습니다" | 묻지 않고 "커밋하기 전에 연결이 끊겼습니다" |
| 트랜잭션 없는 연결(드라이버 정보를 바꿔 흉내), 끊김(MariaDB) | "아무것도 저장하지 않았습니다" | "실행 중이던 문이 처리되었는지 알 수 없습니다" |

답이 오지 않은 저장 뒤 그대로 다시 저장하면 첫 번째는 끊긴 연결에서 실패하며 다시 연결하고("커밋하기 전에 연결이 끊겼습니다"), 두 번째는 저장된다(작업 802 전에는 수동 커밋으로 열린 세션의 트랜잭션에 저장되었다). 앱이 스스로 다시 보내는
저장은 없다. 회귀 테스트는 실행하지 않았다.

### 확인 (2026-12-27, 작업 798)

값은 다른 연결로 읽었다. "새 행"은 행을 추가해 저장하고, 그 행의 다른 열을 고쳐 다시 저장한 것이다.

| DB·테이블·결과 | 전 | 후 |
|---|---|---|
| PostgreSQL `id` serial, `a`, `b` · `SELECT id, a` | 새 행이 (1, 10)으로 보이고 고치면 1번 행이 바뀜 | 새 행 3, 고치면 3번 행 |
| PostgreSQL 키가 첫 열이 아님, 복합 키, `id AS n`, 서로 바꾼 별칭 | 같은 잘못 | 자기 행 |
| MariaDB·SQL Server 자동 증가 열이 결과에 없고 키는 `uuid()`·`newid()` | 자동 증가 값 3이 키 칸에 들어가 키가 '3'인 행이 바뀜 | 키 칸이 비고, 고치면 0행 경고. 다른 행은 그대로 |
| SQL Server 계산 열이 `id`보다 앞 | 계산 열 칸에 3, `id` 빔 | `id` 3, 계산 값도 읽음 |
| SQLite 문자 키, 복합 키, `INT` 키 | rowid가 키 칸에 들어가 다른 행이 바뀜 | rowid로 키를 읽어 자기 행 |
| SQLite `WITHOUT ROWID` | 다른 행이 바뀜 | 키 칸이 비고 0행 경고 |
| SQLite `ON CONFLICT IGNORE`로 무시된 INSERT | 앞 행의 키를 받아 고치면 앞 행이 바뀜 | 키 칸이 비고 0행 경고 |
| PostgreSQL·SQL Server·SQLite 조건 있는 유니크 인덱스, SQLite 다른 콜레이션: 한 행 수정·삭제 | 2행이 바뀌거나 지워짐 | 저장 실패, 0행 바뀜 |
| SQLite 자식 행과 함께 지우기, 자식의 키가 조건 있는 인덱스 | 다른 부모의 자식까지 지움 | 저장 실패, 아무것도 지우지 않음 |
| SQL Server 다른 테이블 3행을 바꾸는 트리거가 있는 테이블 | 저장됨 | 저장됨 |

자동 커밋에서 전과 후를, 수동 커밋에서는 후를 네 DB에서 보았다(수동 커밋의 전은 PostgreSQL 조건 있는 인덱스만). 수동 커밋에서 실패한 저장은 자기 문장만 되돌리고 앞의 변경은 남겼다.
재현되지 않은 것: PostgreSQL 비결정적 콜레이션(그 인덱스는 키로 쓰지 않아 결과가 읽기 전용), 값이 NULL인 유니크 열(읽기 전용), 파티션 테이블의 `ctid`(편집할 수 없음).

남은 것:

- SQLite `UNIQUE ON CONFLICT REPLACE` 테이블에서 한 칸을 고치면 충돌한 다른 행이 지워지지만 표에는 다시 조회할 때까지 남아 보인다.
- 테이블 전체에서 고유하지 않은 키의 행을 다른 세션이 지웠고 그 키에 맞는 다른 행이 하나 남았으면, 행 수가 1이라 그 다른 행이 바뀐다.

## upstream 대비 변경점

- upstream(SWT) 코드와 모델은 바꾸지 않았다. Swing 번들만 바뀌었다. 예외: 2026-12-06 모델의 `DBDResultSetDataUpdater`(실패한 저장의 저장점 롤백, 위 절),
  2026-12-19 모델의 연쇄 삭제 계획(`DeleteCascadePlanner`, 위 "자식 행과 함께 지우기"), 2026-12-19 데이터베이스가 만드는 열의 읽기 전용과 INSERT 제외
  (`DBSAttributeGenerated`, `DBExecUtils`, `DBDResultSetDataUpdater`, 드라이버 열, 위 "데이터베이스가 만드는 열").
  2026-12-19 MySQL·MariaDB `ENUM`·`SET` 허용 값의 이스케이프 풀기(`MySQLTableColumn.parseEnumValues`, 위 "ENUM").
- 생성된 키가 ROWID이면 그 위치로 키 값을 읽는다(위 "새 행의 생성된 키와 행 위치"). SWT `ResultSetPersister.KeyDataReceiver`에는 이 규칙이 없다.
- SWT와 다른 동작:
  - 불리언은 체크 상자 대신 목록(NULL 포함).
  - 복사 형식은 데이터 전송 처리기 대신 표의 값으로 만듦.
  - 셀 되돌리기에 Esc를 쓰지 않음.
  - 저장하고 커밋은 그 전 변경이 트랜잭션에 있으면 먼저 묻고, 같은 Job에서 커밋.
  - 불러온 파일은 저장 때까지 열어 두지 않고 메모리로 읽음.
  - 연쇄 삭제는 미리 보기의 상자 하나(늘 모든 단계), 자식 행을 고유 키로 한 행씩, ON DELETE CASCADE도 보이게 지움, 행 순환은 거절.
  - 줄바꿈이 있는 값은 칸 편집기 대신 값 패널에서 고침(위 "줄바꿈이 있는 값").

## 확인 (2026-11-08)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`, `python tools/rename/gate.py` → `ALL GATES PASSED`.
- 실행: 빌드한 Swing 제품을 작업 폴더에 복사해 `CHROMITE_DATA`와 작업 공간을 그 폴더에 두고 열었다.
  화면 조작은 실행 중인 앱 안의 시험용 Java 에이전트(제품에 들어가지 않음)가 Swing API로 했다(OS 입력·앞 창 없음). DB 값은 앱 밖의 다른 세션
  (`docker exec`의 psql·sqlcmd·mariadb·sqlplus)으로 확인했다. 시험 객체는 공용 Docker DB에 만들고(PostgreSQL 스키마 `p4ge`, SQL Server DB `chr_p4ge`,
  MariaDB DB `chr_p4ge`, Oracle `SYSTEM.CHR_P4GE_ITEMS`) 끝난 뒤 지웠다. 확인 중 고친 것은 패치한 같은 번들로 다시 확인한 뒤 마지막에 전체 빌드했다.
- **자동 커밋 연결:**
  - PostgreSQL: ENUM 콤보(`sad·ok·happy`), 불리언 목록(NULL 포함), DATE·TIMESTAMP 선택기 → 저장 → DB `born 2026-01-20`, `seen 2026-01-21 10:20:30.123456`(시각을 바꾸지 않아 소수 초 남음),
    `mood sad`, `flag NULL`. 값 패널 jsonb: 잘못된 JSON을 고치는 중 "올바른 JSON이 아님: …", Apply 거부 → 정리(Format) → Apply. xml: 잘못된 XML 표시 → 고쳐 Apply.
    파일에서 불러오기: BOM 붙은 UTF-8 JSON(한글) → jsonb, 이진 파일 → bytea. 파일로 저장: bytea 8바이트, jsonb 글자, 저장 뒤 bytea 17바이트가 원본과 같음.
    위 행 값 복사 → 실행 취소 → 다시 실행 → 셀 되돌리기, 기본값으로(오늘 날짜), 행 복제(LOB 1개 건너뜀 안내, 자동 증가 키는 DB가 4를 줌),
    붙여넣기(두 줄 → 두 행), 특수 붙여넣기(새 행 2개, 세 줄), 붙여넣기 거부 값("abc" → id) → "값 1개를 붙여 넣고 1개는 건너뜀: …".
    Copy As JSON·XML·HTML·SQL INSERT(`INSERT INTO p4ge.items (id, "name", flag, born) VALUES (1, 'alpha', true, '2026-01-20');`), 고급 복사(탭·머리글).
    변경 미리 보기(INSERT 3, UPDATE 3, 기본 단추 취소) → 저장 → DB 6행이 모두 기대 값.
  - SQL Server: 날짜 선택기(오늘, 22일), `datetime2` 소수 7자리 유지(`10:20:30.1234567`), xml 값 패널(뿌리 둘인 조각 정리·Apply), varbinary 파일 불러오기·저장, 행 복제,
    변경 미리 보기 → 저장 → DB 확인. `bit`은 숫자 열(0·1 글자).
  - MariaDB: ENUM 콤보, DATE·DATETIME(3) 선택기, BLOB 파일 불러오기·저장, 붙여넣기 → 실행 취소 → 다시 실행 → 저장 → DB 확인. `JSON`(LONGTEXT) 열은 처음에 편집되지 않아
    원인(묶은 뒤 처리기가 문자열 처리기)을 고쳤다(`lobColumns`), 아래 수동 커밋에서 확인.
  - Oracle: `BOOLEAN` 목록, DATE(시각 포함)·TIMESTAMP 선택기, CLOB JSON을 값 패널에서 정리·Apply, CLOB 글(한글), BLOB 파일 불러오기·저장(로케이터 LOB를 끝까지 읽어 씀) → 저장 → DB 확인
    (`seen …10:20:30.123456`).
- **수동 커밋 연결**(작업 공간 사본의 연결 4개에 `bootstrap.autocommit = false`):
  - 표 위에 "저장하고 커밋" 단추가 보임(자동 커밋 연결에서는 숨김).
  - PostgreSQL: Save → 다른 세션에서 이전 값(커밋 안 됨) → 쿼리 > 롤백 → 이전 값. 저장하고 커밋 → 다른 세션에서 새 값.
    같은 창에서 `UPDATE … WHERE id = 2`를 실행해 트랜잭션을 연 뒤 표를 고쳐 저장하고 커밋 → "열린 트랜잭션에 이 세션에서 먼저 한 변경 1개가 있습니다…"(기본 단추 취소)
    → 취소: 아무것도 저장·커밋되지 않고 변경이 표에 남음 → 다시 저장하고 커밋 → 확인: UPDATE와 표의 변경이 함께 커밋.
  - SQL Server: Save 뒤 다른 세션의 읽기가 잠금 대기로 끝남(`Lock request time out period exceeded`, 커밋 안 됨) → 다른 행을 고쳐 저장하고 커밋 →
    그 전 저장 1개를 묻고 함께 커밋 → 다른 세션에서 두 값.
  - MariaDB: JSON(LONGTEXT) 셀 두 번 누르기 → 값 패널, 잘못된 JSON 표시, Apply → Save → 다른 세션에서 이전 값 → 롤백 → 이전 값 → ENUM과 JSON을 고쳐 저장하고 커밋 → 새 값.
  - Oracle: Save → 다른 세션에서 이전 값 → 롤백 → 이전 값 → 이름과 CLOB을 고쳐 저장하고 커밋 → 새 값.
- **언어·테마:** 한국어(OS 언어)와 영어(`-nl en`), 라이트·다크에서 오른쪽 클릭 메뉴(단축키 표시), 저장하고 커밋 단추, ENUM 목록, 날짜 선택기(주의 첫 요일·달 이름이 언어를 따름),
  JSON 편집기(검사 줄, Format), 특수 붙여넣기·고급 복사·변경 미리 보기 대화상자를 화면으로 확인했다. 값 패널 아래 단추가 좁은 패널에서 잘려 보여 정보 줄과 단추 줄을 나누고
  파일 단추를 아이콘으로 바꿨다. 대화상자 제목의 말줄임표를 뺐다.
- 확인하지 못한 것: macOS, Altibase 등 다른 DB, 1,000,000자보다 큰 LOB의 편집 거부(코드 경로만), 연결이 끊긴 상태의 저장하고 커밋 실패 경로(커밋 오류 알림).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드 편집·저장(G단계), 저장 전 미리 보기(#98), 값 패널, 레코드 보기, Copy As,
  정렬·다음 페이지 뒤 그리드 다시 만들기(편집 모델을 다시 만듦).

### 확인하면서 고친 것

- PostgreSQL bytea(`BINARY` 자료형)가 LOB로 잡히지 않아 파일에서 불러오기가 꺼져 있었다 → `BINARY`도 값 전체 편집 열.
- 편집할 수 없는 LOB 열(읽기 전용 열)에서 값 패널이 받은 내용 대신 빈 값을 보이던 것 → "읽지 않은 값"을 편집 여부와 관계없이 수신기가 놓아 준 열 모두로 판단.
- 다시 만든 그리드(정렬·다음 페이지)에 읽을 수 있는 이진 값(byte[])이 빠지던 것 → LOB 값 객체만 패널 내용으로 옮김.
- MariaDB JSON(LONGTEXT)이 편집되지 않던 것 → 위 `lobColumns`.
- 값 패널 아래 단추가 좁은 패널에서 잘리던 것, 대화상자 제목의 말줄임표.

## 확인 (2026-12-06, #288)

- 빌드: 시작 커밋 `4781719e72`와 고친 뒤 모두 `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`.
- 앱 사본(작업 공간·구성·`CHROMITE_DATA` 모두 임시 폴더)을 앱 안의 시험 에이전트(Swing 객체 조작, OS 입력 없음)로 움직였다. Oracle 1521에
  시험 사용자 `CHR_288_S`의 표 7개, 대조용으로 PostgreSQL·MariaDB·SQL Server의 `chr_288` DB를 만들고 끝난 뒤 지웠다.
- 드라이버가 주는 생성된 키(같은 드라이버 판으로 앱 밖에서 확인): Oracle `RETURN_GENERATED_KEYS` → `ROWID`(ROWID/-8) 하나,
  키 열 이름을 주면 `ID`(NUMBER). PostgreSQL `id`·`v`(행 전체), MariaDB `insert_id`, SQL Server `GENERATED_KEYS`, Altibase `ID`.

| 경우 | 고치기 전 칸 / 다시 읽기 | 고친 뒤 칸 / 다시 읽기 (자동 커밋, 수동 커밋) |
|---|---|---|
| IDENTITY ALWAYS | `AAAVUd…` / `WHERE ID = AAAVUd…` ORA-00904 | 6, 9 / `SELECT ID … WHERE ROWID = '…'` → `WHERE ID = 6` 성공, 이어서 UPDATE `WHERE x.ID=6` |
| IDENTITY BY DEFAULT | `AAAVUg…` / ORA-00904 | 4, 5 / 성공 |
| BEFORE INSERT 트리거 + 시퀀스 | `AAAVUj…` / ORA-00904 | 1006, 1008 / 성공 |
| `DEFAULT seq.NEXTVAL` | `AAAVUm…` / ORA-00904 | 1007, 1009 / 성공 |
| 사용자가 키 입력 | 2 / 성공 | 10, 20 / 성공(위치 읽기 없음, 전과 같음) |
| 키 없는 표 | 결과가 읽기 전용("고유 키 없음"), 행 추가 불가 | 같음 |
| 두 열 키(A 입력, B 생성) | B = `AAAVUr…` / `(A = 1) AND (B = AAAVUr…)` ORA-00904 | B = 5, 6 / `SELECT B … WHERE ROWID = '…'` → 성공 |
| 새 행 두 개 한 번에 | — | 7·8, 10·11 / INSERT마다 위치 읽기 하나, 다시 읽기 둘 다 성공 |
| INSERT 실패(키 중복) | — | 행이 추가된 상태로 남음("저장 실패: 보류 중인 변경 내용 1개를 유지함"), 위치 읽기 없음 |

- 수동 커밋: 저장 뒤 쿼리 창 세션의 트랜잭션은 열린 채(`txOpen=true holds=[CHANGES]`)이고 위치 읽기는 같은 세션에서 커밋 전 행을 찾았다. 커밋·롤백 없음.
- 연결 새로 고침 뒤(12)와 다시 연결 뒤(13)에도 같다. 대조(PostgreSQL, MariaDB, SQL Server)의 문장은 고치기 전과 같다(INSERT 뒤 키로 다시 읽기, 위치 읽기 없음).
- 확인하지 못한 것: #285(Oracle IDENTITY 열을 자동 생성으로 표시)와 함께 쓴 경우. 코드로는 ROWID에는 ② 규칙을 쓰지 않고 위치 읽기가 자동 생성 열도 읽으므로 같은 결과다.
  인덱스 구성 테이블(IOT, 드라이버가 UROWID를 줄 것으로 보임), 뷰에 INSTEAD OF 트리거로 넣는 경우.

## 확인 (2026-12-19, 결함 488: MySQL·MariaDB ENUM·SET 허용 값의 이스케이프)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`(테스트 263, 실패 0).
- MySQL 8.4와 MariaDB 11.8(묶은 MariaDB 드라이버로 연결, 자동 커밋), 시험용 데이터베이스 `chr_488`(끝에 지움): 허용 값이 `a⏎b`, `it's`, `b\c`, `x⇥y`,
  `c,d`(ENUM만), `s p`, `c␍⏎d`, `plain`인 `ENUM`·`SET` 열. 서버 글자 확인용 표에는 ` sp`(끝 공백은 서버가 지움), `q"q`, Ctrl+Z, NUL, `한글`, 백스페이스, `%_`도 넣었다.
- 서버의 `COLUMN_TYPE`(HEX로 읽음): 두 서버가 같다. `\n`·`\r`·`\\`·`\0`과 `''`만 이스케이프이고 탭(09)·Ctrl+Z(1A)·백스페이스(08)·`"`·`%`·한글은 그대로다.
  `NO_BACKSLASH_ESCAPES`로 바꾼 세션에서 읽어도, 그 모드에서 만든 표도 같은 규칙이다.
- 모델의 허용 값(HEX): 고치기 전 `a\nb` → `615C6E62`, `b\c` → `625C5C63`, `c␍⏎d` → `635C725C6E64`, NUL → `6E5C306E`. 고친 뒤 `610A62`, `625C63`, `630D0A64`, `6E006E`로
  서버에 저장되는 값과 같다(두 서버 모두).
- 결과 그리드: 고치기 전 `a⏎b` 칸의 ENUM 목록은 아무 항목도 고르지 않았고 `SET` 대화상자는 `a⏎b`를 켜지 않았다. 고친 뒤 목록은 `a⏎b`·`c␍⏎d`를 고른 채 열리고,
  `SET` 대화상자는 저장된 값을 모두 켠 채 열린다. ENUM에서 `a⏎b`, `it's`, `b\c`, `c␍⏎d`를, `SET`에서 `a⏎b,b\c,x⇥y,c␍⏎d`와 `it's,s p,plain`을 골라 저장 →
  다른 연결에서 `HEX()`가 `610A62`, `69742773`, `625C63`, `630D0A64`, `610A622C625C632C7809792C630D0A64`, `697427732C7320702C706C61696E`. MariaDB도 같다.
- DDL: DDL 탭 글(두 서버)을 다른 연결에서, 원래 표 이름을 바꿔 둔 뒤 실행 → 새 표와 원래 표의 `COLUMN_TYPE`이 같다. 열 순서 바꾸기의 `ALTER TABLE … CHANGE s s set(…) … AFTER id`
  (실행하지 않고 만든 글)을 다른 연결에서 실행 → 열 순서만 바뀌고 `COLUMN_TYPE`과 값의 HEX는 그대로다.
- 캡처: 고치기 전·뒤의 MySQL ENUM 목록과 SET 대화상자, 고친 뒤 MariaDB ENUM 목록과 SET 대화상자. 회귀 테스트는 실행하지 않았다.

## 남긴 것

- 커서 보기. 참조 값 고르기, 배열·구조체 편집기, 외부 편집기, UUID 만들기, MySQL `SET` 다중 선택,
  hstore·bit string 편집기, 16진수 편집은 2026-11-08 [swing-value-editors.md](swing-value-editors.md)에서 넣었다.
- 수동 커밋 연결에서 Save 뒤 쿼리 > 롤백을 하면 DB는 되돌아가지만 표는 저장한 값을 그대로 보인다(G단계부터 같음, 다시 실행하면 DB 값). 롤백 명령이 결과 표에 알리는 길이 필요하다.
  Save 뒤 쿼리 > 커밋이 실패해 DB가 롤백한 경우도 같다(대화상자는 2026-12-07부터 롤백되었다고 알림, 앱 변경 300).
- SQL Server에서 서버가 트랜잭션을 스스로 롤백한 뒤(`XACT_ABORT ON`의 오류) 쿼리 > 커밋은 실패하지 않고 아무 알림도 없다. 저장한 행은 이미 없다
  (위 "확인 (2026-12-07, #300)", 보고만 함).
- 실패한 저장(2026-12-06, 위 "실패한 저장의 롤백"): 저장점을 만들 수 없는 드라이버는 2026-12-07부터 실패 뒤 롤백 / 유지를 묻는다(앱 변경 293).
  그런 드라이버에서 서버가 실패한 문장과 함께 트랜잭션을 중단시키면(PostgreSQL처럼, 드라이버가 서버 상태를 알려 주지 않을 때) 유지한 트랜잭션은 롤백으로만
  끝나고 그 안의 행도 커밋되지 않지만, 표는 유지한 행을 저장된 것으로 보인다. 고쳐 다시 저장해도 "current transaction is aborted"로 실패해 같은 질문이 다시
  뜬다(위 "확인 (2026-12-07, #293)"의 중단 드라이버). 묶어 둔 드라이버는 모두 저장점을 만들어 이 경우가 없다.
- 데이터 전송 원본 읽기(앱 변경 291)는 저장점을 만들 수 없는 드라이버에서 아무것도 롤백하지 않고 묻지도 않는다. 읽기 실패가 트랜잭션을 중단시키는
  드라이버면 사용자의 트랜잭션이 중단된 채 남는다(확인하지 않음, [transactions.md](transactions.md) "데이터 전송 원본의 트랜잭션").
- 취소(위 "취소한 저장"): 취소 요청이 늦게 닿으면(PostgreSQL의 취소 키, `AbstractJob`의 `JobCanceler`는 블록이 끝난 뒤에도 비동기로 돈다) 같은 세션의
  다음 문장(다음 저장의 저장점 등)이 취소될 수 있다. 취소 뒤 쿼리 관리자는 적용된 문장을 `ERROR 0`으로 기록한다. 둘 다 보고만 했다.
- 불리언 값 처리기는 글자를 너그럽게 읽는다(예: 붙여넣은 `not-bool` → false). 셀 편집기와 같은 모델 동작이라 바꾸지 않았다.
- 날짜·시각 값 처리기(모델 `DateTimeCustomValueHandler`, `TemporalAccessorValueHandler`)는 편집 형식으로 읽지 못한 글자를 오류 없이 글자 그대로
  돌려주고(서버가 다른 날짜로 읽을 글자는 숫자 칸처럼 막는다, [date-input.md](date-input.md)), 드라이버가 그 글자를 DB에 넘긴다. 그래서 날짜·시각 칸에 날짜가
  아닌 글자를 넣으면 숫자 칸과 달리 빨간 테두리 없이 보류 변경이 되고, 저장하면 DB가 거절해 저장 트랜잭션이 롤백되고 변경은 표에 남는다
  (2026-12-16 확인: PostgreSQL 22007, SQL Server 241, MariaDB 1292, Oracle ORA-01858. 결함 417). 같은 길로 편집 형식과 다른 맞는 글자(소수 초 없는
  `2026-12-20 08:09:10`, PostgreSQL `infinity`)는 DB가 읽어 저장된다. Oracle `DATE` 칸에 날짜만(`2026-12-20`) 넣으면 세션의 NLS 형식과 달라
  ORA-01861로 거절된다. `2026-13-45`는 PostgreSQL 칸에서 글자로 남아 DB가 거절했다. 셀 편집기에서 막으려면 모델 값 처리기를 바꿔야 해서 바꾸지 않았다.
- 데이터베이스가 만드는 열(위 절): SQL 생성은 그런 열을 늘 빼고, SQL 내보내기는 "생성된 열 포함"이 꺼져 있을 때 뺀다(결함 463, [swing-result-generate-sql.md](swing-result-generate-sql.md)
  "데이터베이스가 만드는 열"). 다른 형식으로 복사 > SQL INSERT(`ui.swing`의 `ResultSetCopyFormats`)도 그런 열을 뺀다(결함 466, 위 "고급 복사와 복사 형식").
- 자식 행과 함께 지우기: 자기 참조 테이블에서 자식으로 지운 행이 같은 결과에 보이면 저장 뒤에도 표에 남는다(DB에는 없음, 다시 실행하면 사라짐).
  표는 결과에서 지운 행만 뺀다. 행끼리 순환하는 행과, 다른 테이블이 참조하는 키 없는 자식 테이블의 행은 거절한다(위 절).
- 연결한 뒤 다른 곳(다른 연결, 다른 도구)에서 만든 데이터베이스·테이블을 읽은 결과는 "테이블 열 없음"으로 읽기 전용이다. Object Explorer의 새로 고침이나
  다시 연결 뒤 편집된다(이유와 결정: [swing-frontend.md](swing-frontend.md) "편집 가능 판단").

## 변경 이력

- 2026-12-29 작업 918(`chromite/task-918-number-format`): SQL Server `money`와 SQLite 수 열의 칸에 친 글을 사용자의 수 형식으로 읽음(위 "글자를 그대로 보내는 열의 수 형식"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  두 DB의 셀 편집·붙여넣기·필터, `money` 열로의 테이블 복사와 CSV 가져오기
- 2026-11-08 최초 작성(`chromite/p4-grid-editing`): 저장하고 커밋, 변경 미리 보기, 행·셀 명령, 실행 취소, 붙여넣기·특수 붙여넣기, 고급 복사·복사 형식,
  불리언·ENUM·날짜 편집기, LOB 편집·파일, JSON·XML 편집기.
- 2026-11-08 "남긴 것"의 값 편집기는 [swing-value-editors.md](swing-value-editors.md)에서 넣었다고 표시, SET 설명 고침(`chromite/value-editors-rest`).
- 2026-11-09 macOS 키: 아래 행 값 복사 ⇧⌘D(⌥⌘D는 Dock), 다시 실행 ⇧⌘Z(앱 변경 #24, `chromite/mac-ui`, [shortcuts.md](shortcuts.md)).
- 2026-11-16 오른쪽 클릭 메뉴에 해당하는 편집 명령만 보임, 읽기 전용 연결에서 읽은 결과는 편집 명령이 꺼진 채 보임(앱 변경 #137, `chromite/result-grid-menu`,
  위 "오른쪽 클릭 메뉴에 보이는 편집 명령").
- 2026-11-22 값 전체를 보이지 않는 LOB 칸은 링크, 누르기·두 번 누르기·F2로 값 패널(읽기 전용 결과 포함, 앱 변경 #160, `chromite/grid-lob-full-text`,
  위 "LOB 편집과 파일").
- 2026-11-22 고급 복사·복사 형식이 이미 읽은 LOB의 전문을 씀(앱 변경 #160 후속, 위 "고급 복사와 복사 형식").
- 2026-11-28 결과 표의 복사·머리글 포함 복사가 고급 복사의 "필요할 때" 따옴표 글자와 이스케이프한 HTML 표를 넣음, 결과 값을 보이는 다른 표(레코드 보기, 집계,
  값 대화상자 항목, 참조 값 고르기)도 같게, 10만·30만 행 측정(앱 변경 #189, `chromite/grid-copy-excel`, 위 "엑셀로 붙여넣는 복사").
- 2026-12-06 새 행의 생성된 키가 ROWID(Oracle)이면 키 칸에 넣지 않고 그 위치로 DB가 정한 키 값을 읽음: 키 칸에 ROWID가 보이고 다시 읽기가
  ORA-00904로 실패하던 것(앱 변경 288, `chromite/oracle-new-row-generated-key`, 위 "새 행의 생성된 키와 행 위치", "확인 (2026-12-06, #288)").
  회귀 테스트는 실행하지 않았다.
- 2026-12-06 실패한 저장은 저장 앞에 잡은 저장점까지만 롤백하고 무엇을 되돌렸는지 알림(앱 변경 290, `chromite/result-set-save-own-rollback`, 위 "실패한 저장의
  롤백"). "저장하고 커밋"의 "G단계처럼 저장점까지 롤백" 문장을 고침(그때까지는 열린 트랜잭션 전체를 롤백했다). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  결과 표 저장·저장하고 커밋·변경 미리 보기 뒤 저장, 레코드 보기 저장, 창 닫기·끝내기의 저장, 트랜잭션 상태 표시).
- 2026-12-06 저장 전 트랜잭션이 잃을 것을 쥐지 않았으면(DB가 없다거나 쥔 것이 없다고, 또는 조회만 했다고 답함) 저장점 없이 실패할 때 트랜잭션 전체를 롤백해
  쥔 것 없는 트랜잭션을 남기지 않음, 알림 "저장 전에 한 변경은 그대로"(앱 변경 290 검토 반영, 위 "저장 전에 잃을 것이 없던 트랜잭션").
- 2026-12-07 저장점을 만들 수 없는 드라이버에서 실패한 저장은 롤백하지 않고 롤백 / 유지를 물음(사용자 결정 "B: 실패 뒤 묻기", 앱 변경 293,
  `chromite/save-no-savepoint-ask`, 위 "저장점을 만들 수 없는 드라이버", "확인 (2026-12-07, #293)"). `FailedSaveRollback.TRANSACTION`과 그 알림을 지우고
  `KEPT`를 넣음. "남긴 것"의 결정 대기 줄을 고침. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 표 저장·저장하고 커밋·변경 미리 보기 뒤 저장,
  레코드 보기 저장, 창 닫기·끝내기의 저장, 쿼리 > 롤백, 트랜잭션 상태 표시).
- 2026-12-07 그 질문에 DB 오류의 짧은 글을 넣음(앱 변경 293 검토 반영, 위 "저장점을 만들 수 없는 드라이버", "확인 (2026-12-07, #293)"). 창 닫기·끝내기의 저장은
  답과 관계없이 닫기·끝내기를 멈춤을 코드로 확인. 회귀 테스트는 실행하지 않았다.
- 2026-12-07 저장 뒤 다시 읽기를 사용자 문장(`USER_FILTERED`)으로 실행하고, 커밋 뒤 늦게 온 "없음" 답이 그 사이 시작한 문장의 시작 시각을 지우지 않게 함:
  저장하고 커밋 뒤 다시 읽기가 연 조회 트랜잭션(PostgreSQL·MariaDB)이 "없음"으로 보이던 것(앱 변경 292, `chromite/save-commit-read-transaction-state`, 위
  "저장 뒤 다시 읽기와 트랜잭션 상태"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 표 저장·저장하고 커밋 뒤 상태 줄·창 닫기 질문·조회만 한
  트랜잭션 자동으로 끝내기, 쿼리 관리자·트랜잭션 로그에 보이는 문장, 커밋·롤백 직후 실행한 문장의 트랜잭션 상태).
- 2026-12-07 "잃을 것 없음" 판단을 `QMUtils.isNothingToLose`로 옮기고 `supportsSavepoints()` 문장을 고침: 데이터 전송 원본 읽기가 같은 판단과 저장점을 씀
  (앱 변경 291, [transactions.md](transactions.md) "데이터 전송 원본의 트랜잭션"). 저장 동작은 그대로다.
- 2026-12-07 취소한 저장을 실패한 저장의 규칙으로 되돌림: 문장 사이에서 취소하면 실행된 문이 열린 트랜잭션에 남았는데 "이번 저장의 문만 롤백"이라 알리고
  다시 저장이 같은 문을 또 보내던 것(앱 변경 295, `chromite/canceled-save-own-statements`, 위 "취소한 저장", "확인 (2026-12-07, #295)"). 성공한 저장의 저장점은
  성공 길에서 놓음. "남긴 것"의 취소 줄을 고침. 단위 테스트 `DBDResultSetDataUpdaterTest`의 취소 경우를 새 계약(오류 없이 멈춤 → "Save was canceled" 오류)으로
  고침(검토 반영, 실행하지 않음). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 표 저장·저장하고 커밋·변경 미리 보기 뒤 저장과 그
  취소, 미리 보기 스크립트 취소, 레코드 보기 저장, 창 닫기·끝내기의 저장과 "멈추고 끝내기", 트랜잭션 상태 표시).
- 2026-12-07 커밋이 실패한 저장하고 커밋: DB에 물어 롤백되었으면 저장하지 못했다고 알리고 변경을 표에 남김, 알 수 없으면 둘 다 주장하지 않음(앱 변경 300,
  `chromite/commit-failed-says-what-is-true`, 위 "커밋이 실패한 저장하고 커밋", "확인 (2026-12-07, #300)"). "저장하고 커밋"의 커밋 실패 줄과 #292 확인의 f 줄,
  "남긴 것"의 롤백 줄을 고치고 SQL Server 줄을 더함. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 저장하고 커밋, 쿼리 > 커밋, 창 닫기·끊기·끝내기
  질문의 커밋, 트랜잭션 상태 표시).
- 2026-12-16 "남긴 것"의 날짜 값 처리기 줄을 확인한 동작으로 고침: 읽지 못한 글자는 보류 변경이 되고 저장할 때 DB가 거절한다(결함 417,
  `chromite/grid-invalid-value-status`, [swing-frontend.md](swing-frontend.md) "편집 동작"). 코드는 바꾸지 않았다.
- 2026-12-17 Copy As SQL INSERT의 값이 SQL 생성과 같은 칸 값과 변환(결함 431, `chromite/copy-as-sql-structure-values`, [swing-result-generate-sql.md](swing-result-generate-sql.md) "결과 칸의 SQL 값").
- 2026-12-19 "자식 행과 함께 지우기": 변경 미리 보기의 "자식 행도 삭제"(기본 끔, 모든 단계, 자식 먼저, 행 순환 거절), 모델의 연쇄 삭제 계획(`DeleteCascadePlanner`)과
  `DBDResultSetDataUpdater` 연쇄 삭제 자리(SWT 이식 P41, 결정 D26, 앱 변경 453, `chromite/port-delete-with-child-rows`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "데이터베이스가 만드는 열": 생성·계산 열과 `GENERATED ALWAYS` identity(SQL Server IDENTITY·rowversion, Oracle 가상 열)는 그리드에서 읽기 전용이고
  새 행의 INSERT에 들어가지 않음(`DBSAttributeGenerated`, 결함 460, `chromite/defect-460-generated-columns-readonly`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "줄바꿈이 있는 값": 편집 글자에 줄바꿈이 있는 칸은 표·레코드 보기의 F2·두 번 누르기·Edit Cell이 값 패널을 연다. 한 줄 칸 편집기가
  LF를 공백으로 바꿔 아무것도 치지 않아도 저장했다(결함 462, `chromite/defect-462-f2-line-breaks`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  칸 편집 시작(F2, 두 번 누르기, Edit Cell), 레코드 보기 편집, 값 패널 열기).
- 2026-12-19 "줄바꿈이 있는 값"에 같은 한 줄 칸을 쓰는 값 대화상자 항목과 열 필터 팝업의 값 칸을 적음(결함 464,
  `chromite/defect-464-dialog-element-line-breaks`).
- 2026-12-19 Copy As SQL INSERT가 데이터베이스가 늘 값을 만드는 열을 빼고 씀(결함 466, `chromite/defect-466-copy-sql-merge`, 위 "고급 복사와 복사 형식").
  확인: PostgreSQL 17(ALWAYS identity 키, BY DEFAULT identity, STORED 생성 열), Oracle 26ai(ALWAYS identity, 가상 열), SQL Server 2022(IDENTITY,
  계산 열, PERSISTED 계산 열, rowversion)에서 모든 열을 고른 복사가 전에는 428C9·ORA-32795·271로 실패하고, 뒤에는 `(bd, "name", qty)`·`(NAME, QTY)`·
  `(name, qty)`로 실행되어 서버가 새 키와 계산 값을 매김(두 번째 연결로 읽음). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Copy As SQL INSERT).
- 2026-12-19 "줄바꿈이 있는 값"의 열 필터 팝업 줄: 채운 글자는 줄바꿈이 없어도 그대로 씀(결함 480, `chromite/defect-480-filter-value-text`).
- 2026-12-19 "ENUM": 목록의 값이 칸처럼 한 줄 글자로 보임(결함 486, `chromite/defect-486-cursor-view-text`, 확인은 [swing-value-editors.md](swing-value-editors.md)
  "확인 (2026-12-19, 결함 486 …)"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "ENUM": MySQL·MariaDB `ENUM`·`SET` 허용 값을 `COLUMN_TYPE`의 이스케이프를 풀어 읽음(`MySQLTableColumn.parseEnumValues`). 줄바꿈·CR·역슬래시·NUL이 든 값이
  목록·확인란에서 저장된 값과 맞지 않고 고르면 이스케이프 글자가 저장되던 것(결함 488, `chromite/defect-488-mysql-enum-escapes`, "확인 (2026-12-19, 결함 488 …)").
  "남긴 것"에 연결한 뒤 다른 곳에서 만든 데이터베이스·테이블의 결과가 읽기 전용인 것을 적음. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: MySQL·MariaDB ENUM 목록,
  `SET` 고르기).
- 2026-12-19 "남긴 것"의 다른 곳에서 만든 데이터베이스·테이블 줄을 [swing-frontend.md](swing-frontend.md) "편집 가능 판단"으로 옮기고 여기에는 가리키는 줄만 둠
  (문서 작업 501, `chromite/docs-501-readonly-results`). 코드는 바꾸지 않았다.
- 2026-12-26 "자동 커밋에서 BEGIN으로 연 트랜잭션 안의 저장"(작업 751, `chromite/task-751-typed-begin-features`): 저장이 사용자가 `BEGIN`으로 연 트랜잭션을 커밋하거나 롤백하던 것을 고침. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 결과 표 저장, 저장하고 커밋, 자식 행과 함께 지우기, 레코드 보기 저장, 창 닫기·끝내기의 저장
- 2026-12-27 "결과를 알 수 없는 저장"(작업 797, `chromite/task-797-save-commit-unknown`): 답이 오지 않은 커밋과 실패한 롤백을 "아무것도 저장하지 않음"이라고 하던 것, 롤백하지 못한 저장을 자동 커밋을
  되돌리며 커밋하던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표 저장, 저장하고 커밋, 자식 행과 함께 지우기, 레코드 보기·값 패널 저장, 창 닫기·끝내기의 저장
- 2026-12-27 작업 766(`chromite/task-766-undo-grid-save`): 저장 전 미리 보기에 되돌리기 스크립트의 확인란, 저장 엔진에 첫 문장 앞과 마지막 문장 뒤의 자리
  ([undo-script.md](undo-script.md) "결과 표의 저장"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표 저장, 저장하고 커밋, 자식 행과 함께 지우기, 레코드 보기 저장
- 2026-12-27 "생성된 키를 다른 열에 넣지 않는다", "키가 한 행을 가리키지 않을 때"(작업 798, `chromite/task-798-new-row-key`): 새 행이 다른 행의 키를 받아 다음 저장이 그 다른 행을 바꾸던 것, 테이블 전체에서
  고유하지 않은 유니크 인덱스로 여러 행을 바꾸거나 지우던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표의 행 추가·수정·삭제 저장, 저장 뒤 다시 읽기, 자식 행과 함께 지우기
- 2026-12-27 작업 802(`chromite/task-802-reconnect-commit-mode`): 자동 커밋의 저장이 연결을 잃으면 다시 열리는 세션도 자동 커밋이고 수동 커밋으로 남았다는 글이 나오지 않음("결과를 알 수 없는 저장").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표 저장, 저장하고 커밋, 끊긴 뒤의 다시 연결
- 2026-12-27 작업 803(`chromite/task-803-unanswered-commit-model`): 저장 트랜잭션이 커밋 전에 끊기면 "앞에 보낸 것은 저장되었을 수 있습니다"를 붙이지 않음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 연결이 끊긴
  저장의 Messages
- 2026-12-27 작업 768(`chromite/task-768b-undo-grid-cascades`): "자식 행도 삭제"를 켜도 되돌리기 스크립트를 만들고, 저장 전 미리 보기가 외래 키로 함께 지워지거나 바뀔 행을 알림
  ([undo-script.md](undo-script.md) "결과 표의 저장"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표 저장, 변경 미리 보기, 자식 행과 함께 지우기
- 2026-12-27 작업 819(`chromite/task-819-partition-foreign-key`): 파티션·상속의 연결을 외래 키로 읽지 않음("파티션과 상속하는 테이블"). 전에는 자식 테이블에 파티션이 있으면 "자식 행도 삭제"가
  "Can't read the columns of foreign key" 오류로 실패했다. `INHERITS`로 만든 테이블이 있는 테이블은 거절. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 자식 행과 함께 지우기,
  변경 미리 보기의 "자식 행도 삭제" 상자
- 2026-12-27 작업 820(`chromite/task-820-inherits-one-row`): PostgreSQL에서 `INHERITS`로 상속하는 테이블이 있는 테이블은 기본 키로 고치거나 지우기 전에도 행 수를 셈("키가 한 행을 가리키지 않을 때"). 전에는 같은
  키 값의 상속 행까지 바뀌거나 지워졌다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 결과 표의 행 수정·삭제 저장
- 2026-12-27 작업 828(`chromite/task-828-grid-unenforced-key`): 기본 키라도 값이 NULL이거나 DB가 한 행을 보장하지 않으면 행 수를 셈, 자식 행과 함께 지우기가 자식 행을 기본 키로 찾음("키가 한 행을 가리키지 않을
  때"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표·레코드 보기의 행 수정·삭제 저장, 자식 행과 함께 지우기, Oracle 제약 조건 목록
- 2026-12-27 작업 848(`chromite/task-848-varchar-key-binding`): SQL Server의 `char`·`varchar` 키를 `varchar`로 비교("한 행을 찾는 조건의 문자 값"). `SQL_…` 콜레이션에서 `ss`와 `ß`가 한 행씩 맞고 인덱스로 찾는다. 그런 키의
  행 수는 세지 않는다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 결과 표의 행 수정·삭제 저장, 저장한 행 다시 읽기, 자식 행과 함께 지우기, 되돌리기 스크립트
- 2026-12-27 작업 856(`chromite/task-856-generated-sql-key`): 글로 쓰는 키 조건의 ASCII 값을 `CAST` 대신 `'ss'`로 씀("한 행을 찾는 조건의 문자 값"). 실행하는 UPDATE·DELETE는 그대로다. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 작업 916(`chromite/task-916-decimal-exact`): 소수 자리가 있는 `DECIMAL` 칸에 친 값을 `Double`을 거치지 않고 그대로 저장("소수 칸에 친 값"). `model.jdbc`의 `JDBCNumberValueHandler`, `model`의
  `DBValueFormatting`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 `DECIMAL` 칸 편집·붙여 넣기·새 행, 열 필터, CSV 가져오기, 글 열에서 옮기기
- 2026-12-27 작업 917(`chromite/task-917-oracle-float-exact`): Oracle `FLOAT` 칸에 친 값을 `Float`을 거치지 않고 그대로 저장("Oracle FLOAT 칸에 친 값"). `ext.oracle`의 `OracleFloatValueHandler`(새 파일),
  `OracleValueHandlerProvider`, `OracleBinaryFloatValueHandler`, `plugin.xml`, `model.jdbc`의 `JDBCNumberValueHandler`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle `FLOAT`·`BINARY_FLOAT`·
  `BINARY_DOUBLE` 칸 편집·붙여 넣기·열 필터·CSV 가져오기, 드라이버가 `FLOAT`과 소수 자리를 알려 주는 다른 DB의 실수 칸
- 2026-12-27 작업 922(`chromite/task-922-binary-float-range`): 이진 실수 칸에 친 아주 크거나 작은 수를 그대로 저장하고 범위를 벗어난 수는 거절("실수 칸의 아주 크거나 작은 수"). `model`의 `DBValueFormatting`,
  `model.jdbc`의 `JDBCNumberValueHandler`, `ext.mssql`의 `SQLServerFloatValueHandler`(새 파일)·`SQLServerStandardValueHandlerProvider`·`plugin.xml`, `ext.oracle`의 `OracleFloatValueHandler`·
  `OracleBinaryFloatValueHandler`·`OracleValueHandlerProvider`·`plugin.xml`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 JDBC DB의 `REAL`·`DOUBLE` 칸 편집·붙여 넣기·열 필터·CSV 가져오기·
  데이터 전송, SQL Server `float`. 드라이버가 8바이트 열을 `REAL`로 알려 주는 DB(Snowflake는 확인하지 못함)
- 2026-12-27 작업 932(`chromite/task-932-mysql-bit-string`): MySQL·MariaDB `BIT(n)` 칸의 글자를 십진수가 아니라 비트로 읽고, 맨 위 비트가 1인 `BIT(64)`를 음수로 보이지 않음("비트 칸에 친 값"). `model`의 `DBValueFormatting`,
  `model.jdbc`의 `JDBCNumberValueHandler`, `ext.mysql`의 `MySQLNumberValueHandler`, `model.ai.tools`의 `AgentValues`·`DataTools`·`TransferTools`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB `BIT(n)` 칸 편집·
  붙여 넣기·열 필터·CSV 가져오기·데이터 전송·내보내기, Agent의 행 도구와 `importCsv`·`copyTable`, 같은 처리기를 쓰는 다른 DB의 여러 비트 열
- 2026-12-27 작업 930(`chromite/task-930-edit-changed-no-row`): 서버의 행을 바꾸지 못한 저장을 저장된 것으로 보이지 않고 보류로 남김("행을 바꾸지 못한 저장"). `model`의 `SavedRowCheck`(새 파일), `DBDResultSetDataUpdater`,
  `DBDDataStatementInfo`, `ExecuteBatchImpl`, `DBCStatement`, `DBSTrigger`, `model.jdbc`의 `JDBCPreparedStatementImpl`, `ext.mssql`의 `SQLServerPreparedStatement`(새 파일), `SQLServerDataSource`, `ui.swing`의 `ResultSetEditPersister`, `ResultSetGrid`, `EditorMessages*`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 표 편집·삽입·삭제와 저장하고 커밋, 자식 행과 함께 지우기,
  창을 닫을 때의 저장, 되돌리기 스크립트, 뷰와 트리거가 있는 테이블의 저장, 일괄 처리를 끈 데이터 전송의 행 수, SQL Server 새 행의 키
- 2026-12-28 작업 849(`chromite/task-849-unenforced-keys`): 기본 키를 지키지 않는 DB에서도 기본 키로 고치거나 지우기 전에 행 수를 셈("키가 한 행을 가리키지 않을 때"). 드라이버의 매개변수
  `primary-keys-enforced`(Redshift, Yellowbrick)와 키마다의 답(Vertica, Exasol, Db2, SQL Server 계열의 `NOT ENFORCED`). `model`의 `DBSEntityConstraint`·`DBPDriverConstants`, `ext.postgresql`,
  `ext.vertica`, `ext.exasol`, `ext.db2`, `ext.mssql`. 그 DB들의 서버가 없어 서버에서는 확인하지 못했고 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표의 저장, 자식 행과 함께 지우기
- 2026-12-28 작업 931(`chromite/task-931-mysql-float-key`): MySQL·MariaDB의 `FLOAT` 키로 고치거나 지울 때 똑같이 보이는 다른 행이 바뀌던 것을 고침("FLOAT 키로 찾는 행"). `model`의 `StoredRowKey`·`DBSAttributeRounded`(새 파일),
  `DBDResultSetDataUpdater`, `DeleteCascadePlanner`, `ExecuteBatchImpl`, `DataMessages*`, `ext.mysql`의 `MySQLTableColumn`, `MySQLDialect`, `MySQLNumberValueHandler`, `ui.swing`의 `ResultSetEditPersister`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 모든 DB의 저장 미리 보기에 쓰는 키 값, 저장한 행 다시 읽기, 자식 행과 함께 지우기, MySQL·MariaDB의 `FLOAT` 칸 편집과 데이터 전송, SQL 생성(결과 행), Copy As SQL IN
- 2026-12-28 작업 961(`chromite/task-961-saved-float-check`): 트리거가 있는 MySQL·MariaDB 테이블에서 `FLOAT`을 똑같이 보이는 값으로 고친 저장을 저장되지 않았다고 하던 것을 고침("행을 바꾸지 못한 저장"). `model`의 `SavedRowCheck`,
  `StoredRowKey`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB의 `FLOAT` 칸 편집과 새 행(뷰와 트리거가 있는 테이블, 행 수가 0이거나 없을 때)
- 2026-12-28 작업 966(`chromite/task-966-ask-float-columns`): 앱이 읽은 뒤 `FLOAT`으로 바뀐 키 열로 고치면 똑같이 보이는 다른 행이 바뀌고, 정수로 읽어 둔 키 열이 소수를 가지면 소수를 자른 키의 행이 바뀌던 것을 고침
  ("읽은 뒤에 형식이 바뀐 열"). `model`의 `StoredRowKey`·`SavedRowCheck`·`DBDResultSetDataUpdater`·`DeleteCascadePlanner`·`DBSEntityRounded`(`DBSAttributeRounded`를 대신함), `ext.mysql`의 `MySQLTableBase`·`MySQLTableColumn`·`MySQLDialect`,
  `ui.swing`의 `ResultSetEditPersister`, `model.ai.tools`의 `DataTools`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 데이터베이스의 그리드 저장(키에 소수가 든 정수 열), MySQL·MariaDB의 `FLOAT`·`DOUBLE` 키로 하는 그리드 저장·자식 행과
  함께 지우기·되돌리기 스크립트·미리 보기·SQL 생성·Copy As SQL IN, Agent의 `updateRows`·`deleteRows`
- 2026-12-28 작업 981(`chromite/task-981-cut-fraction`): 정수 열에 넣은 소수를 잘라 저장하지 않고 거절함("정수 열에 넣은 소수"). `WholeNumberColumns`, `DBDResultSetDataUpdater`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 결과 표의 저장과 미리 보기, 정수 키 열로 찾는 저장
- 2026-12-28 작업 1021(`chromite/task-1021-unproven-columns`): 결과의 열을 쿼리 글이 증명한 테이블 열에만 잇고, 키를 화면의 이름이 아니라 이은 열로 찾음("결과 열이 어느 테이블의 열인지").
  `SQLResultColumnOrigins`, `ResultColumnTables`(새로 만듦), `DBExecUtils.bindAttributes`, `DBDAttributeBinding`, `DBDRowIdentifier`. 쓰는 곳이 없던 `SQLSelectItem`과
  `SQLQuery.getSelectItem*`을 지움. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 쿼리 결과 편집·삭제·행 복제, 되돌리기 스크립트, SQL 생성, Copy As SQL INSERT,
  결과 표의 필터와 정렬, 참조된 행 열기, 쿼리 결과의 데이터 전송(새 테이블의 열 형식)
- 2026-12-28 작업 1011(`chromite/task-1011-results-of-new-tables`): 목록을 읽은 뒤에 다른 연결이 만든 테이블의 결과를 편집할 수 있게 함("다른 연결이 만든 테이블의 결과"). 전체 빌드 성공,
  시험용 실행에서 PostgreSQL·SQL Server·MariaDB·Oracle·SQLite로 편집과 저장, 보낸 문장 수, 탐색기의 자리와 필터, 두 창의 동시 실행, 단일 연결의 자동 커밋과 열린 트랜잭션, SQL Server의 잠금 대기와 중지를
  확인함. DB2·Vertica·Altibase는 같은 목록을 쓰지만 서버가 없어 확인하지 못함. 회귀 테스트는 실행하지 않음(영향받을 수 있는 기능: 쿼리 결과의 편집, 이름으로 찾는 테이블·스키마 목록)
- 2026-12-28 작업 975(`chromite/task-975-duplicate-values`): 행 복제와 위·아래 행 값 복사가 앱이 다 가지고 있는 LOB·이진·기하 값을 복사하고, 복사하지 못한 칸을 표시해 저장할 때 열 이름을 알림
  ("복사하지 못한 값"). `ResultSetEditModel`, `ResultSetGrid`, `ResultSetCellContent`, `GridEditMessages`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 행 복제, 위·아래 행 값 복사,
  새 행의 저장과 저장 뒤 새로 고침, 저장 확인 창
- 2026-12-28 작업 1032(`chromite/task-1032-several-rows`): 한 행을 바꾸는 문장이 여러 행을 바꾸면 저장이 실패하고 되돌림. 되돌릴 수 없는 곳에서는 문장 앞에서 셈("여러 행을 바꾼 저장").
  `DBDResultSetDataUpdater`, `SavedRowCheck`, `DeleteCascadePlanner`, `DBSDataManipulator`(`canRollBackRows`, `isRowChangeReplaced`), `MySQLTable`, `PostgreTableReal`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 모든 DB의 결과 표 저장(가상 키, 트리거가 있는 테이블, 뷰, 자식 행과 함께 지우기), MyISAM 같은 트랜잭션 없는 엔진의 저장
- 2026-12-28 작업 1055(`chromite/task-1055-oracle-xmltype`): Oracle의 `XMLTYPE`과 중첩 테이블 열을 가상 열로 보지 않음("Oracle의 XMLTYPE과 중첩 테이블"). `OracleTableColumn`, `OracleContentXML`,
  `OracleXMLValueHandler`, `SQLUndoTableOracle`, `SQLDataCompareOracle`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle의 그리드 저장과 행 복제, 테이블 복사, 스키마 비교, 되돌리기 스크립트, 데이터 비교
- 2026-12-28 작업 1061(`chromite/task-1061-cell-file-encoding`): 글자 칸에 넣는 파일을 `.sql` 파일과 같은 규칙으로 읽고, 맞는 문자 집합이 없으면 거절함("글 파일의 문자 집합").
  외부 편집기에서 고치지 않고 저장하면 칸을 바꾸지 않음([swing-value-editors.md](swing-value-editors.md) "외부 편집기"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 파일에서 불러오기, 외부 편집기, `.sql` 파일 열기와 Query Library(읽는 코드를 나눔)
- 2026-12-28 저장하고 커밋이 중첩 `BEGIN TRAN`을 끝까지 커밋하고, SQL Server에서는 서버의 답으로만 커밋했다고 함(`chromite/nested-commit`, [transactions.md](transactions.md) "중첩 트랜잭션의 커밋"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 수동 커밋과 열린 트랜잭션에서의 저장하고 커밋
- 2026-12-28 작업 849 둘째 부분(`chromite/task-849b-unenforced-drivers`): 드라이버의 매개변수 `primary-keys-enforced`를 Snowflake, BigQuery, Databricks, Hive, Spark, Impala, Netezza, Dremio, ClickHouse, Doris,
  StarRocks, Ocient, Denodo에도 넣음("기본 키를 지키지 않는 DB"). 그 DB들의 서버가 없어 서버에서는 확인하지 못했고 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 그 DB들의 결과 표 저장, 자식 행과 함께 지우기.
- 2026-12-28 작업 1127(`chromite/task-1127-pending-column-names`): 행을 읽은 뒤 테이블의 열이 바뀌었으면 저장을 거절함("읽은 뒤 바뀐 열"). 저장하지 않은 이름 바꾸기는 표에 영향이 없음
  ([swing-table-designer.md](swing-table-designer.md) "열·키·인덱스의 새 이름도 저장까지 디자이너에만"). `ResultSetEditPersister`, `SQLObjectEditor`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표의 저장과 미리 보기
- 2026-12-29 작업 1183(`chromite/task-1183-new-databases`): 목록을 읽은 뒤에 다른 연결이 만든 데이터베이스(MariaDB, MySQL, SQL Server)와 스키마(SQL Server)의 테이블도 결과에서 편집되게 함
  ("새 데이터베이스와 스키마"). `JDBCObjectCache`, `SQLServerDataSource`, `SQLServerDatabase`, `MySQLDataSource`. SQL Server와 MariaDB에서 확인했고 MySQL에서는 실행하지 않았다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 결과의 편집, 결과에서 하는 SQL 내보내기, 데이터베이스와 스키마 목록
- 2026-12-29 작업 1047(`chromite/task-1047-result-column-names`): MySQL·MariaDB에서 큰따옴표로 쓴 글과 ClickHouse에서 별칭이 가리는 이름을 테이블의 열로 잇지 않음(위 "결과 열이 어느 테이블의 열인지"의 "열의 이름이지만 열이 아닌 것").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 결과의 편집과 행 삭제, 결과에서 만드는 SQL, 쿼리의 데이터 전송
- 2026-12-29 작업 1194(`chromite/task-1194-grid-null`): 새 행에 넣거나 복제한 NULL을 열의 기본값이 아니라 NULL로 저장함("새 행의 NULL"). `DBDResultSetDataUpdater`, `DBDDataStatementInfo`, `ResultSetEditModel`,
  `ResultSetEditPersister`, `ResultSetGrid`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 새 행과 복제한 행의 저장과 미리 보기, 위·아래 행 값 복사, 불리언·ENUM 칸의 목록 편집기, 저장의 되돌리기 스크립트
- 2026-12-29 작업 1223(`chromite/task-1223-copy-binary`): 이진 열에 붙여넣은 `0x…`를 바이트로 받음("붙여넣기"). 전에는 이진 열이 모든 붙여넣기를 건너뛰었다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 붙여넣기와 특수 붙여넣기.
- 2026-12-29 작업 1299(`chromite/task-1299-fraction-everywhere`): 서버가 반올림하는 `numeric(10,0)`, Oracle `NUMBER(10)`·`INTEGER` 열에 넣은 소수도 거절함("정수 열에 넣은 소수"). `WholeNumberColumns`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 이런 열이 있는 표의 그리드 저장(고친 칸, 새 행, 행 복제, 붙여넣기, 바꾸기, 레코드 보기).
- 2026-12-29 작업 853(`chromite/task-853-compare-generated`): SQLite의 생성 열을 읽기 전용으로 봄("데이터베이스가 만드는 열"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1254(`chromite/task-1254-variant-editor`): 같은 이진 값을 넣은 칸은 바뀐 칸이 아님("붙여넣기"). `ResultSetEditModel`, `ResultSetGrid`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 이진 열과 LOB 열의 붙여넣기, 16진수로 편집, 파일에서 불러오기, 실행 취소.
- 2027-01-02 작업 1418(`chromite/task-1418-array-fractions`): 정수의 배열에 넣은 소수를 저장하지 않고 거절함("정수 열에 넣은 소수"). `model`의 `WholeNumberColumns`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 수의 배열 열이 있는 결과 표의 저장과 미리 보기.
- 2027-01-02 작업 1027(`chromite/task-1027-postgresql-column-origin`): PostgreSQL에서 하위 쿼리와 CTE를 지난 열도 서버가 알려 주는 테이블 열에 잇고, 그 테이블을 한 번만 읽는 쿼리만 편집함("PostgreSQL이 알려 주는 열").
  데이터를 바꾸는 CTE를 쓴 쿼리의 내부 오류도 고침. `model`의 `SQLResultColumnOrigins`·`ResultColumnTables`·`DBCAttributeMetaData`, `ext.postgresql`의 `PostgreColumnMetaData`(새로 만듦)·
  `PostgreResultSetMetaDataImpl`·`PostgreServerExtension`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL의 쿼리 결과 편집·삭제·새 행, SQL 생성, Copy As SQL INSERT, 쿼리 결과의 데이터 전송(새 테이블의 열 형식)
- 2027-01-02 작업 1425(`chromite/task-1425-empty-groups`): `ROLLUP`·`CUBE`·`GROUPING SETS`로 묶은 쿼리의 결과를 읽기 전용으로 함("여러 묶음의 쿼리"). `model`의 `SQLResultColumnOrigins`·`ResultColumnTables`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 묶은 쿼리 결과의 편집·삭제·새 행, SQL 생성, 그 결과의 데이터 전송(새 테이블의 열 형식)
