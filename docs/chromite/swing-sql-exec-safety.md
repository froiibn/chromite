# Swing 쿼리 실행 안전 확인

쿼리 창(F5)과 스크립트의 `@ai` 명령이 SQL을 실행하기 전에 묻거나 막는 네 가지를 정리한다.
SWT → Swing 전수 조사([swt-parity-audit.md](swt-parity-audit.md))의 1순위 항목 B-S7, B-S8, C-58을 고친 기록과,
읽기 전용 연결의 변경 문 거절(앱 변경 213, 아래 "읽기 전용 연결의 변경 문 거절"),
쿼리 창 밖에서 데이터베이스를 바꾸는 작업(네이티브 도구, 복원, 유지 관리)의 거절(앱 변경 226, 아래 "읽기 전용 연결의 작업 거절"),
저장된 SQL 도구 작업의 거절과 실행 문맥(앱 변경 233·235, 아래 "저장된 SQL 도구 작업"),
SQL 스크립트 작업의 문장 거절(앱 변경 234, 아래 "SQL 스크립트 작업의 읽기 전용 연결"),
읽기 전용 연결의 시작 쿼리 거절(앱 변경 284·317, 아래 "시작 쿼리의 읽기 전용 거절", "읽기·쓰기로 바꾸는 시작 쿼리"),
모든 경로의 읽기·쓰기 전환 거절(앱 변경 326, 아래 "읽기·쓰기 전환을 모든 경로에서 거절"),
MariaDB·MySQL 실행 주석 안의 문장 판단(앱 변경 327, 아래 "MariaDB·MySQL 실행 주석과 SET STATEMENT"), `@ai` 확인 규칙 설정(앱 변경 393, 아래 "@ai 명령의 확인 규칙")과 그 트랜잭션 문장 확인(앱 변경 397, 아래 "트랜잭션 문장"),
UPDATE·DELETE 질문의 바뀔 행 수와 처음 몇 행(작업 717, 아래 "바뀔 행 미리 보기"),
운영 연결의 실행 확인을 건너뛰는 조건(작업 724, 아래 "읽기만 하는 글의 증명")이다.
연결 유형이 쓰기 전에 연결 이름을 입력하게 하면 문장마다 묻는 질문이 이름을 받는다([production-protection.md](production-protection.md)).
연결 유형의 쓰기 허용 시간 밖에서는 읽기 전용 연결의 판단이 읽기 전용이 아닌 연결의 문장도 거절한다(같은 문서 "쓰기 허용 시간"). 아래의 "읽기 전용 연결"을 거절하는 길이 모두 여기에 든다.

## 목적

- **위험한 문 확인(B-S7).** SWT SQL 편집기는 WHERE 없는 UPDATE/DELETE와 DROP을 실행하기 전에 물었다(`SQLEditor.java:3264-3390`, 기준 `263b8ddb45`).
  Swing 쿼리 창은 묻지 않고 실행했다. 모델의 판단 도우미(`SQLQuery.isDeleteUpdateDangerous`, `isDropDangerous`)는 AI 도구 분류기(`AgentSqlClassifier`)만 썼다.
- **연결의 "스크립트 실행 제한"(B-S8).** 연결이나 연결 유형의 보안 제한 `PERMISSION_EXECUTE_SCRIPTS`(`edit.execute`)는 SWT 편집기만 검사했다
  (`SQLEditor.java:3106`). Swing에는 검사가 없어 제한해 둔 연결에서도 실행됐다(조용히 끊김).
- **`@ai` 명령 실행 확인(C-58).** AI가 만든 SQL을 실행하기 전 `AIUtils.confirmExecute`(`AIUtils.java:332-346`)는 `UIServiceSQL`이 있으면
  SQL을 보여 주는 확인을, 없으면 `confirmAction(제목, 문구)`를 쓴다. Swing에는 이 서비스가 없어 SQL 없이 "계속할까요"만 물었다.
- **읽기 전용 연결의 변경 문 거절(앱 변경 213).** SWT 편집기는 읽기 전용 연결에서 데이터나 개체를 바꾸는 문장을 실행 전에 거절했다
  (`SQLEditor.java:3115-3124`). Swing 쿼리 창은 그 검사 없이 JDBC `setReadOnly`에만 맡겨, SQL Server·Oracle에서 쓰기와 DDL이 실행됐다.

## 구조

| 파일 | 역할 |
|---|---|
| `ui.swing/SqlExecutionSafety.java` (새 파일) | 실행 제한 검사, 위험한 문 찾기와 확인, 확인 설정 읽기·쓰기 |
| `ui.swing/SqlConfirmDialog.java` (새 파일) | 질문 문구 + 읽기 전용 SQL(편집기와 같은 구문 강조) + 실행/취소. 기본 단추와 Esc는 취소 |
| `ui.swing/SwingSqlService.java` (새 파일) | `UIServiceSQL`의 Swing 구현. `confirmQueryExecution`만 구현 |
| `model.sql/exec/SQLQuestionedStatements.java` (새 파일) | 위험한 문 확인이 볼 문장: 실행의 문장과 그 안의 문장(2026-12-28, 아래 "블록 안의 문장과 이어 쓴 T-SQL 문장") |
| `ui.swing/plugin.xml` | `com.seizia.chromite.service` 확장에 `UIServiceSQL` → `SwingSqlService` 등록 |
| `ui.swing/SqlEditorPanel.java` | `execute()`에서 실행 제한 검사, 준비 Job(`prepareAndSchedule`)에서 문장을 나눈 뒤 읽기 전용 연결 검사와 위험한 문 확인 |
| `ui.swing/QueryScheduler.java` | Query Library 예약 실행에도 읽기 전용 연결 검사(2026-12-02) |
| `model.sql/exec/SQLReadOnlyCheck.java` (새 파일), `model.sql/exec/SQLScriptProcessor.java`, `ModelSQLMessages` | 읽기 전용 연결의 바꾸는 문장 판단과 거절 글(쿼리 창에서 옮김), SQL 스크립트 작업의 문장마다 거절(2026-12-05, 앱 변경 234) |
| `registry/task/ReadOnlyConnectionGuard.java` (새 파일), `TaskRunJob` | 데이터베이스를 바꾸는 작업 형식(`requiresMutability`)·관리 작업의 읽기 전용 연결 거절(2026-12-02, 앱 변경 226) |
| `tasks.native` `AbstractNativeToolHandler`, `model.admin` `NativeBackupRestore`·`SQLServerBackupRestore`·`MaintenanceRunner`·`MaintenanceCommand`·방언 넷 | 작업의 연결 알림, 복원·스크립트·유지 관리 경로의 같은 거절(앱 변경 226) |
| `ext.postgresql`·`ext.mysql`·`ext.oracle`·`ext.mssql` `plugin.xml` | 바꾸는 작업 형식에 `requiresMutability="true"`(앱 변경 226) |
| `model.sql` `SQLToolExecuteHandler`, `ext.altibase`·`ext.db2`·`ext.exasol` `plugin.xml`, `ext.postgresql` `PostgreToolBaseVacuum` | 저장된 SQL 도구 작업의 연결 알림, 바꾸는 도구 형식의 `requiresMutability`, 도구만의 격리된 자동 커밋 문맥(앱 변경 233·235) |
| `ui.swing/OptionsDialog.java` | 일반 ▸ 쿼리 편집기에 확인란 두 개 |
| `ui.swing/AiOptionsPage.java` (`CommandRulesTab`), `AiMessages` (+ `_ko`) | Chromite Agent ▸ @ai 명령 탭: `@ai` 확인 규칙 넷(2026-12-15, 아래 "@ai 명령의 확인 규칙") |
| `model.ai/internal/AIMessages_ko.properties` (새 파일) | `@ai` 명령을 실행할 때 쿼리 창이 보이는 질문·알림·오류의 한국어(2026-12-15, 아래 "@ai 명령의 한국어 문구") |
| `EditorMessages`, `CoreMessages` (+ `_ko`) | 화면 문구(영어, 한국어) |
| `model/SQLQuery` | `isDropDangerous`, `isDeleteUpdateDangerous`, `isTruncate`(2026-11-07) — JSQLParser 판단 |
| `model.sql/SQLObjectOperationRecognizer`, `model.lsm/STMKnownRuleNames` | `isDropStatement`(2026-11-07) — LSM 파서의 DROP 문 판단 |

### 실행 흐름

1. F5(선택 또는 전체) → `SqlEditorPanel.execute()`(EDT): 연결을 고른 뒤 `SqlExecutionSafety.checkExecutePermission`.
   연결(또는 연결 유형)이 `edit.execute`를 막으면 오류 대화상자("쿼리를 실행할 수 없음")를 띄우고 끝낸다. 연결하지 않는다.
2. 준비 Job: 연결 → 실행 문맥 → `SQLScriptBatches.extractQueries`로 문장(또는 `GO` 배치)을 나눔 → Query Library 바인딩
   → 읽기 전용 연결이면 `SqlExecutionSafety.checkReadOnly`(바꾸는 문장이 있으면 엔진을 예약하지 않고 오류로 끝냄) → `SqlExecutionSafety.confirmDangerousStatements`. 위험한 문이 있으면 EDT에서 `SqlConfirmDialog`를 띄우고 기다린다.
   문장마다 묻는 연결 유형이면 엔진이 문장을 보내기 전에 한 번 더 묻는다(아래 "바뀔 행 미리 보기").
   취소하면 엔진을 예약하지 않고 실행을 취소 상태로 끝낸다(상태 줄 "쿼리가 취소되었습니다.", 메시지 탭 "사용자가 쿼리를 취소했습니다.").
3. 엔진(`SQLQueryExecuteJob`) 안에서 `@ai` 명령 → `SQLCommandAI` → `AIUtils.confirmExecutionIfNeeded` → `SwingSqlService.confirmQueryExecution`
   → `SqlConfirmDialog`(AI가 만든 SQL을 보여 줌). 취소하면 명령이 실패 결과를 돌려주고 생성된 SQL은 실행되지 않는다. 문장 종류마다 물을지는
   확인 규칙이 정한다(아래 "@ai 명령의 확인 규칙", 기본값은 모두 물음). 트랜잭션 문장이 있으면 규칙과 상관없이 묻는다(아래 "트랜잭션 문장").

## 설계 결정과 이유

- **실행 제한은 문장 수와 관계없이 쿼리 창의 실행을 모두 막는다.** 작업 지시서는 "스크립트만 막고 단일 문장은 허용"이었지만 SWT 코드는 그렇지 않았다.
  `SQLEditor.processQueries`는 단일 문장 실행(Ctrl+Enter)도 지나가는 경로이고, 제한이 있으면 문장 수와 관계없이 "Query execution was restricted by
  connection configuration"으로 거절했다(`SQLEditor.java:3106-3112`). 권한 설명도 "사용자 스크립트(SQL) 실행을 제한합니다"다(`ModelResources_ko.properties:107`).
  Swing 쿼리 창도 2026-11-08부터 문장 명령(Ctrl+Enter 등, [swing-query-commands.md](swing-query-commands.md))이 있지만 같은 확인을 거친다. 문장 수로
  나누면 위험한 문을 한 문장씩 실행해 제한을 우회할 수 있다.
  그래서 SWT 동작(모두 거절, 안전 쪽)을 따랐다. 단일 문장을 허용하려면 `checkExecutePermission` 호출을 문장 수를 아는 준비 Job으로 옮기면 된다.
- **위험한 문은 실행 한 번에 한 번만 묻고 목록을 보여 준다.** SWT는 문장마다 물었다(여러 개면 "모두 예"). 스크립트 전체를 보고 한 번에 결정하는 편이
  안전하고 덜 번거롭다. 목록에는 줄 번호(편집기 기준, 문장 앞 주석이 있으면 그 주석의 줄), 종류, 문장 원문을 SQL 주석과 함께 보여 준다.
- **판단은 모델의 파서만 쓴다.** 새 파서를 만들지 않았다. `isDropDangerous`는 JSQLParser의 `Drop`과 객체 작업(DROP)을,
  `isDeleteUpdateDangerous`는 WHERE 없는 `Delete`/`Update`를, `isTruncate`는 `Truncate`를 본다. JSQLParser가 읽지 못한 문장은
  LSM 파서가 DROP 문으로 읽는지 보고(`SQLObjectOperationRecognizer.isDropStatement`, 아래 "DROP 판단의 근본 원인"), WHERE 없는 DELETE·UPDATE인지는
  JSQLParser의 토큰으로 본다(아래 "파서가 읽지 못하는 DELETE·UPDATE"). SWT 편집기도 두 파서를 함께 썼다. 파서가 읽지 못하는 글에서 그 문장을 잘라 내는 것만
  따로 한다(아래 "블록 안의 문장과 이어 쓴 T-SQL 문장").
- **TRUNCATE도 묻는다(2026-11-07, SWT와 다름).** SWT는 TRUNCATE를 묻지 않았다(`getDropQueries`, `isDeleteUpdateDangerous` 모두 `Truncate`를 보지 않음).
  그러나 TRUNCATE는 WHERE 없는 DELETE처럼 표의 모든 행을 지우고, MySQL·MariaDB·Oracle에서는 암시적으로 커밋되어 롤백할 수도 없다.
  Chromite Agent의 분류(`AgentSqlClassifier`)도 이미 위험으로 본다. 그래서 같은 설정("위험한 SQL", `confirm.dangerous_sql`)으로 묻는다.
  Options의 이름을 "WHERE 절이 없는 UPDATE·DELETE와 TRUNCATE 실행 전에 확인"으로 바꿨다. 끄려면 그 설정을 끈다.
- **`GO` 배치는 다시 문장으로 나눠 검사한다(근본 원인).** SQL Server처럼 배치 구분자가 있는 방언은 실행 요소가 배치 하나로 합쳐진 `SQLQuery`라
  (`SQLScriptBatches.addBatch`) 그대로 파서에 넘기면 여러 문장이어서 위험한 문을 찾지 못한다. 배치 구분자가 있는 방언이면 각 배치를
  `SQLScriptParser.extractScriptQueries`(편집기와 같은 파서 문맥 `SQLScriptBatches.createParserContext`)로 다시 나눈다. 반복 배치(`GO 2`)는 한 번만 본다.
- **설정 키와 값은 SWT와 같다.** `com.seizia.chromite.core.confirm.dangerous_sql`, `…drop_sql`(`ConfirmationConstants`, 플랫폼 설정 저장소).
  `always`·`never`면 묻지 않고, 그 밖의 값(없음, `prompt`)이면 묻는다(SWT `ConfirmationDialog.open`, `PrefPageConfirmations`). 기본값은 묻기.
  Options ▸ 일반 ▸ 쿼리 편집기의 "WHERE 절이 없는 UPDATE와 DELETE 실행 전에 확인", "DROP 문 실행 전에 확인"으로 켜고 끈다(끄면 `always`, 켜면 `prompt`).
  확인 대화상자에는 "다시 묻지 않음"을 두지 않았다. 끄는 곳을 Options 한 곳으로 두어 실수로 끄지 않게 했다.
- **확인 대화상자는 새로 만들었다(`SqlConfirmDialog`).** `ScriptPreviewDialog`는 머리말이 고정되어 있고 "쿼리 창으로 열기" 단추가 있는 미리 보기라
  질문 문구와 경고 아이콘을 넣을 수 없다. 위험한 문 확인과 `@ai` 확인이 같은 대화상자를 쓴다. 기본 단추는 취소다(SWT 기본 응답 No).
  대화상자를 기다리다 끊기거나 실패하면 실행하지 않는다.
- **`UIServiceSQL`은 `confirmQueryExecution`만 구현한다.** 남은 코드에서 이 서비스를 찾는 곳은 `AIUtils.confirmExecute` 하나다(`grep UIServiceSQL`).
  나머지 10개 메서드(`openSQLViewer`, `openSQLEditor`, `openGeneratedScriptViewer`, `openSQLConsole`, `createSQLPanel`, `setSQLPanelText`,
  `getSQLPanelText`, `openNewScript`, `openRecentScript`, `useIsolatedConnections`)는 SWT 편집기 부품을 돌려주는 것이라 Swing에 대응하는 것이 없고
  부르는 곳도 없다. 빈 값을 돌려주면 호출자가 성공으로 오해할 수 있어 `UnsupportedOperationException`을 던진다. 새 호출자를 만들면 먼저 구현해야 한다.

## DROP 판단의 근본 원인 (2026-11-07)

MariaDB에서 `DROP DATABASE`가 묻지 않고 실행되었다(설정 작업 에이전트가 발견).

- **원인.** Swing의 확인은 `SQLQuery.isDropDangerous`(JSQLParser 5.3)만 썼다. JSQLParser의 DROP 문법은 객체 종류 자리에 일반 식별자와 몇 가지 키워드만
  받는다. 종류가 JSQLParser의 키워드인 DROP은 "Encountered unexpected token"으로 읽지 못해 문장이 없고(`statement == null`), 그래서 DROP이 아니라고 판단했다.
  SWT 편집기는 `isDropDangerous`에 더해 LSM 파서의 `SQLObjectOperationRecognizer`로 DROP을 찾았는데(`SQLEditor.getDropQueries`, 기준 `263b8ddb45`),
  #100이 Swing으로 옮길 때 이 두 번째 판단을 빠뜨렸다.
- **고친 것.** JSQLParser가 읽지 못한 문장은 LSM 파서가 DROP 문 규칙(`dropCatalogDatabaseStatement`, `dropSchemaStatement`, `dropTableStatement`,
  `dropViewStatement`, `dropIndexStatement`, `dropProcedureStatement`, `dropTriggerStatement`, `dropCharacterSetStatement`, `dropNamedObjectStatement`)으로
  읽는지 본다(`SQLObjectOperationRecognizer.isDropStatement`, `SqlExecutionSafety.isDrop`). 문자열을 비교하지 않고 파서가 고른 문장 규칙을 쓴다.
  - 객체 이름의 문법 오류는 무시한다. `DROP USER 'u1'@'%'`(MariaDB 계정 이름)는 LSM 파서도 이름을 읽지 못하지만 `DROP USER`로 이미 `dropNamedObjectStatement`를 골랐다.
    `recognizeAll`(정확한 객체 이름이 필요한 쪽)은 오류가 있으면 아무것도 돌려주지 않으므로 그것을 쓰지 않고 새 메서드를 두었다.
  - `DROP TRIGGER`는 LSM 문법에 규칙이 있지만 `STMKnownRuleNames`에 이름이 없어 `recognizeAll`도 찾지 못했다. 이름(`dropTriggerStatement`)을 더했다.
  - LSM 파서는 JSQLParser가 읽지 못한 문장에만 돌린다. JSQLParser가 읽은 문장은 DROP이면 이미 `Drop`이고, 긴 INSERT 스크립트마다 두 번 파싱하지 않기 위해서다.
- **같은 원인의 다른 경우(파서 직접 확인).** JSQLParser 5.3과
  LSM 문장 규칙(PostgreSQL·MySQL(MariaDB)·Oracle·Altibase 방언)을 실제로 돌린 결과다.

  | 문장 | JSQLParser | LSM 규칙 | 이제 묻는가 |
  |---|---|---|---|
  | `DROP DATABASE x`, `IF EXISTS`, `` `x` `` | 읽지 못함 | `dropCatalogDatabaseStatement` | 예(전에는 아니요) |
  | `DROP USER u1`, `DROP USER 'u1'@'%'`, `DROP USER u1 CASCADE` | 읽지 못함 | `dropNamedObjectStatement` | 예(전에는 아니요) |
  | `DROP TABLESPACE ts1 [INCLUDING CONTENTS AND DATAFILES]` | 읽지 못함 | `dropNamedObjectStatement` | 예(전에는 아니요) |
  | `DROP PROCEDURE p1` | 읽지 못함 | `dropProcedureStatement` | 예(전에는 아니요) |
  | `DROP TRIGGER tr1 [ON t1]` | 읽지 못함 | `dropTriggerStatement` | 예(전에는 아니요) |
  | `DROP TYPE`, `DROP SYNONYM`, `DROP PUBLIC SYNONYM`, `DROP TABLE a, b` | 읽지 못함 | `dropNamedObjectStatement`, `dropTableStatement` | 예(전에는 아니요) |
  | `DROP SCHEMA`, `ROLE`, `LOGIN`, `INDEX`, `VIEW`, `MATERIALIZED VIEW`, `FUNCTION`, `PACKAGE [BODY]`, `SEQUENCE`, `TABLE`, `EVENT`, `EXTENSION` | `Drop` | - | 예(전에도) |
  | `ALTER TABLE t DROP COLUMN c` | `Alter` | `alterTableStatement` | 아니요(SWT와 같음) |
  | `SELECT 'DROP TABLE x'`, `CALL drop_all()` | 읽음 | DROP 아님 | 아니요 |
  | `TRUNCATE [TABLE] t [CASCADE]` | `Truncate` | - | 예(새로, 위 "TRUNCATE도 묻는다") |

  SQL Server의 `DROP DATABASE [x]`는 방언의 대괄호 인용을 써야 해서 앱 안에서 확인했다(아래 검증).

## 문장 접두어 (2026-11-17, 앱 변경 #139 작업 6a)

어떤 서버는 문장 앞에 문장의 일부가 아닌 접두어를 받는다(ShardSphere 샤딩의 `NODE[meta|data|data('n')|all]`, `SHARD`: 실행할 노드를 고름). 전에는 JSQLParser가
접두어에서 실패해 종류가 UNKNOWN이 되고 위험 판단이 모두 거짓이라, `NODE[all] DELETE FROM t`·`… DROP TABLE t`·`… TRUNCATE TABLE t`가 이 확인 없이 서버로 갔다
(접두어 없는 같은 문장은 멈춤). 모델의 중립 자리 `SQLDialect.getStatementPrefixLength(text)`(기본 0)로 방언이 접두어 길이를 알리고, 종류를 정하는 곳은
본문(`text.substring(length)`)을 본다: `SQLQuery`(종류·`isModifying`·`isDeleteUpdateDangerous`·`isTruncate`·`isDropDangerous`), LSM의 DROP 판단
(`SQLObjectOperationRecognizer`, 이 확인의 `isDrop`), 트랜잭션을 바꾸는 문장인지(`AbstractSQLDialect.isTransactionModifyingQuery`), 운영 연결의 실행 확인
(`SQLSemanticProcessor.isSelectQuery`), 문장 나누기의 블록 규칙(`SQLScriptParser`), Agent 분류기. 확인 대화상자는 접두어까지 문장 그대로 보인다. 서버로 보내는 글은
바뀌지 않는다. 접두어가 있는 문장은 다시 쓰는 코드가 본문만 쓰지 못하게 `SQLQuery.getStatement()`가 없다(결과 편집, 자동 행 제한은 꺼짐).
행 수·필터·정렬·값 목록은 문장 전체를 방언이 주는 하위 질의 형태(`SQLDialect.getPrefixedStatementSubquery`, ShardSphere 메타 노드의 `NODE[x](…)`·`SHARD (…)`)로
감싸고(2026-11-17 작업 6b), 형태가 없으면 다시 읽기는 전처럼 막힌다. 규칙은 그대로다: **무엇도 접두어 없이 접두어 문장을 다시 쓰지 않는다.**
접두어가 있는 COMMIT·ROLLBACK은 UNKNOWN으로 둔다(쿼리 창이 세션 전체를 커밋·롤백하지 않게). 규칙과 확인: [shardsphere.md](shardsphere.md) "문장 접두어",
"접두어 문장 다시 읽기".

## 읽기 전용 연결의 변경 문 거절 (2026-12-02, 앱 변경 213)

연결의 설정이 아니라 회사 정책이 읽기 전용으로 만든 연결도 같은 판단으로 거절하고, 거절하는 글이 정책을 말한다([company-policy.md](company-policy.md)).

교차 확인(앱 변경 206)에서 SQL Server의 "읽기 전용 연결"에 묶인 쿼리 창이 `ALTER PROCEDURE`를 실행한 것이 발견됐다.

- **연결 옵션이 뜻하는 것.** 연결 설정의 "읽기 전용 연결"(`ConnectionMessages.settings_read_only`, `DataSourceDescriptor.connectionReadOnly`)은
  데이터 편집과 구조 편집 권한을 없애고(`DataSourceDescriptor.hasModifyPermission`: `PERMISSION_EDIT_DATA`·`PERMISSION_EDIT_METADATA`),
  JDBC 연결에 `setReadOnly(true)`를 건다(`JDBCDataSource.openConnection`, PostgreSQL은 `readOnlyMode=always`). SWT 편집기는 그에 더해
  데이터나 개체를 바꾸는 문장을 실행 전에 거절했다("Mutating statement execution is prohibited in read-only connection",
  `SQLEditor.java:3115-3124`, 판단 `isMutatingStatement() || isDDL`(LSM `SQLObjectOperationRecognizer.recognizeAll`), 기준 `c6253e0c61^`).
- **원인.** #100이 쿼리 창을 Swing으로 옮길 때 그 검사를 옮기지 않았고, 이 문서도 "드라이버의 읽기 전용 연결 설정이 서버에서 막는다"고 적었다.
  드라이버마다 다르다(앱과 같은 드라이버로 `setReadOnly(true)`, 수동 커밋, 끝에 롤백해 확인):

  | DB(드라이버) | `isReadOnly()` | INSERT·UPDATE·DELETE | CREATE·ALTER·DROP·TRUNCATE | 프로시저 호출 |
  |---|---|---|---|---|
  | SQL Server(mssql-jdbc 13.4) | 거짓(무시) | 실행됨 | 실행됨 | 실행됨 |
  | Oracle(ojdbc11 23.2) | 참 | 실행됨 | 실행됨(DDL은 바로 커밋) | 실행됨 |
  | PostgreSQL(pgjdbc 42.7) | 참 | 서버가 거절(25006) | 서버가 거절 | 서버가 거절 |
  | MariaDB 11.8·MySQL 8.4(MariaDB 드라이버 3.5) | 참 | 서버가 거절(1792) | 서버가 거절 | 서버가 거절 |

  PostgreSQL은 트랜잭션 첫 문장으로 `SET TRANSACTION READ WRITE`, MariaDB·MySQL은 트랜잭션 밖에서 `SET SESSION TRANSACTION READ WRITE`를
  실행하면 그 뒤의 쓰기가 실행된다(쿼리 창에서도 확인).
- **고친 것.** 준비 Job이 문장을 나눈 뒤 `SqlExecutionSafety.checkReadOnly`가 읽기 전용 연결이면 문장마다(`GO` 배치는 다시 문장으로) SWT와 같은 판단에
  TRUNCATE와 위험한 문 확인의 DROP 판단을 더해 본다: `SQLQuery.isMutatingStatement()`(INSERT, UPDATE, DELETE, MERGE, CREATE, ALTER, DROP, `SELECT … INTO`,
  쓰는 WITH), `isTruncate()`, `isDrop`, LSM 파서가 객체 작업으로 읽는 문장(`recognizeAll`: JSQLParser가 읽지 못하는 `ALTER PROCEDURE`, `CREATE PACKAGE`,
  `RENAME` 등), 그리고 `GRANT`·`REVOKE`·`DENY`(문장 접두어와 앞의 공백·주석을 한 번 훑어 건너뛴 첫 낱말, `isPermissionStatement`, 사용자 결정 2026-12-02: 두 파서 모두 바꾸는 문장으로 보지 않음).
  하나라도 있으면 아무 문장도 보내지 않고 실행을 오류로 끝낸다(메시지 탭과 상태 줄). 문구는 따로 둔 짧은 글이다(`editor_sql_read_only_refused`,
  2026-12-05부터 모델의 `model_sql_exec_read_only_refused`, 사용자 결정 2026-12-02): `읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다.` / `Read-only connection: statements that change data or
  objects are not run.` 처음에는 실행 제한 글에 설정 이름을 넣어 빌려 썼는데, 읽기는 실행되므로 "쿼리 실행이 제한"이 맞지 않았다.
  위험한 문 질문보다 먼저 보므로 거절될 실행은 묻지 않는다.
  `@include` 파일의 문장도 끼우기 전에 같은 검사를 하고(파일 이름을 붙인 오류로 멈춤), Query Library 예약 실행(`QueryScheduler`)도
  같은 검사로 실행하지 않고 오류로 기록한다.
- **분류하지 못하는 문장은 서버로 보낸다(SWT와 같음, 사용자 결정 2026-12-02).** 위 판단에 걸리지 않는 문장(프로시저 호출 `EXEC`·`CALL`,
  PostgreSQL `DO` 블록, `DECLARE`·`SET`·`USE`·`SHOW`·읽는 `DBCC` 등)은 막지 않는다. 읽기(SELECT, 진단 명령, 세션 설정)를 계속 쓸 수 있게 하기 위해서다.
  **읽기 전용 설정은 불린 프로시저나 블록이 하는 일을 막지 못한다**: SQL Server·Oracle에서는 쓰는 프로시저의 호출, 블록 안의 쓰기가 실행된다.
  PostgreSQL·MariaDB·MySQL은 서버가 막는다(그 세션이 읽기 전용인 동안). 구분자 없이 이어 쓴 T-SQL 문장(`SELECT 1` 다음 줄 `INSERT …`)은
  앱 변경 320부터 판단한다(아래 "구분자 없이 이어 쓴 T-SQL 문장"). T-SQL 블록·조건 안의 쓰기는 2026-12-12부터 판단한다(아래 "T-SQL 블록과 조건
  안의 문장"). PL/SQL 익명 블록 안의 쓰기는 2026-12-14부터 판단한다(아래 "PL/SQL 블록 안의 문장"). 다른 방언의 블록과 동적 SQL(`EXEC('…')`,
  `EXECUTE IMMEDIATE`)은 그대로 보낸다.
- **다른 쓰기 경로.** 결과 그리드 편집(`DBExecUtils.getResultSetReadOnlyStatus`), Object Explorer의 삭제·이름 바꾸기·새 개체(`ExplorerObjectCommands.checkModifiable`,
  `NewObjectCommands`), 속성 편집(`ObjectPropertyEdits`), 테이블 디자이너 저장(`TableDesignSession.save`, `PERMISSION_EDIT_METADATA`), 유지 관리 명령
  (`ObjectMaintenanceCommands`, Object Explorer의 TRUNCATE·트리거·컴파일 등. 유지 관리 대화상자와 네이티브 도구는 아래 "읽기 전용 연결의 작업 거절"), Chromite Agent의 DB 쓰기 도구(`AIToolExecutor`, `READ_ONLY`)는 전부터 읽기 전용 연결을 막는다. 프로시저 실행·Modify·
  Schema Compare 스크립트는 쿼리 창에 열리므로 이 검사를 탄다.
- **데이터 가져오기(사용자 결정 2026-12-02).** 읽기 전용 연결은 데이터 가져오기 권한도 없다(`DataSourceDescriptor.hasModifyPermission`: 데이터 편집·구조 편집과
  함께 `PERMISSION_IMPORT_DATA`). DB로 가는 모든 전송(데이터 가져오기 CSV·Excel·JSON·XML 등, 데이터베이스·테이블 복사, 저장된 가져오기 작업)은
  `DatabaseTransferConsumer.initExporter`에서 그 권한을 보고 행을 쓰기 전에 멈춘다("Data transfer to database [이름] restricted by connection configuration").
  전에는 읽기 전용이 그 권한을 없애지 않아 SQL Server에서 가져온 행이 커밋됐다. 결과 그리드 편집이 막히는 것과 같은 자리다.

### 확인 (2026-12-02)

`origin/command` `f421f9cee0`의 빌드(전)와 이 브랜치의 빌드(후)를 같은 작업 공간에서 실행하고, 앱 안 시험 에이전트(Swing 개체를 직접 부름)가 쿼리 창에
문장마다 F5를 했다. 연결은 모두 "읽기 전용 연결", 수동 커밋, 공유 세션(쿼리 창마다 별도 연결 안 함)과 자기 세션(항상) 둘씩: SQL Server 2022, PostgreSQL 17,
MariaDB 11.8, MySQL 8.4(MariaDB 드라이버), Oracle 26ai(1521). 실행마다 연결의 모든 트랜잭션을 명시적으로 롤백했다.

| 문장 | SQL Server 전 → 후 | Oracle 전 → 후 | PostgreSQL 전 → 후 | MariaDB·MySQL 전 → 후 |
|---|---|---|---|---|
| SELECT, `SHOW`, `EXEC sp_who`, `DBCC USEROPTIONS`, `DECLARE`+SELECT, `SET`, `USE`, `ALTER SESSION`, `BEGIN NULL; END;`, COMMIT | 실행 → 실행 | 실행 → 실행 | 실행 → 실행 | 실행 → 실행 |
| INSERT, UPDATE, DELETE, MERGE | **실행됨** → 거절 | **실행됨** → 거절 | 서버 거절 → 앱 거절 | 서버 거절 → 앱 거절 |
| CREATE TABLE, ALTER TABLE/PROCEDURE, TRUNCATE, DROP, `SELECT … INTO`, CTAS | **실행됨** → 거절 | **실행되고 커밋됨** → 거절 | 서버 거절 → 앱 거절 | 서버 거절 → 앱 거절 |
| `SET [SESSION] TRANSACTION READ WRITE` 뒤 INSERT(한 실행) | - | - | **실행됨** → 거절 | **실행됨** → 거절 |
| 쓰는 프로시저 호출(`EXEC`, `CALL`, PL/SQL 블록 안의 호출) | **실행됨** → **실행됨** | **실행됨** → **실행됨** | 서버 거절 → 서버 거절 | 서버 거절 → 서버 거절 |
| `GRANT`, 구분자 없는 `SELECT 1` + `INSERT`(T-SQL) | **실행됨** → **실행됨** | - | 서버 거절 → 서버 거절 | - |
| 쓰는 함수의 `SELECT f()`(PostgreSQL), `REPLACE INTO`(MariaDB·MySQL) | - | - | 서버 거절 → 서버 거절 | 서버 거절 → 서버 거절 |

공유 세션과 자기 세션은 결과가 같았다. 그 밖에(SQL Server, 후 빌드): SELECT와 UPDATE가 섞인 스크립트·`GO` 배치 속 `ALTER PROCEDURE`는 아무것도
보내지 않고 거절, `@include` 파일의 INSERT는 앞의 SELECT만 실행한 뒤 파일 이름을 붙인 거절, 읽기 전용이 아닌 연결의 INSERT·`ALTER PROCEDURE`는 그대로 실행.
전 빌드의 SQL Server에서 결과 그리드는 "Connection is in read-only state"로 편집이 꺼졌고, Object Explorer 삭제·이름 바꾸기·새 테이블은
`navigator_change_restricted`로 멈췄고, 테이블 디자이너는 "읽기 전용 연결" 상태였다. 데이터 가져오기(CSV 한 줄)는 **성공해 커밋됐다**(바로 지움).

사용자 결정 뒤 확인(2026-12-02, 같은 방식, 한국어 150%): SQL Server 읽기 전용 연결에서
INSERT·`ALTER PROCEDURE`·`GRANT`·주석 뒤 `REVOKE`·`DENY`와 `@include` 파일의 INSERT는 새 글로 거절,
SELECT, 문자열에 GRANT가 든 SELECT, `EXEC dbo.chr_213_r`은 실행, 읽기 전용이 아닌 연결의 INSERT·GRANT는 실행. PostgreSQL 읽기 전용 연결의 `GRANT`·`REVOKE`는
거절, SELECT는 실행. CSV 가져오기는 SQL Server·PostgreSQL 모두 "Error initializing exporter / Data transfer to database [이름] restricted by connection
configuration"으로 멈추고 행 수는 그대로.

## 읽기 전용 연결의 작업 거절 (2026-12-02, 앱 변경 226)

앱 변경 213의 검토에서 읽기 전용 PostgreSQL 연결의 "네이티브 클라이언트로 스크립트 실행"이 `psql`로 테이블을 만든 것이 재현됐다.
쿼리 창 밖에서 데이터베이스를 바꾸는 작업 전체를 재고 같은 자리에서 막았다.

- **원인.** 읽기 전용 설정은 Chromite의 JDBC 연결에 `setReadOnly(true)`로만 걸린다. (1) 네이티브 도구(psql, mysql, sqlplus, pg_restore)는 따로 접속하는 새
  세션이라 그 설정을 모른다. (2) 작업 실행기를 거치지 않는 관리 경로(SQL Server 복원 `SQLServerBackupRestore.execute`, 유지 관리 대화상자
  `MaintenanceRunner.run`)에는 검사가 없었고, SQL Server·Oracle 드라이버는 읽기 전용을 무시하거나 DDL을 막지 않으며, PostgreSQL의 VACUUM·ANALYZE·REINDEX는
  자동 커밋 연결에서 읽기 전용 설정과 상관없이 실행됐다. (3) 작업 형식의 `requiresMutability`(`TaskTypeDescriptor.requiresMutableDatabase()`)는 DBeaver에서 온
  속성인데 두 형식(`pgDatabaseRestore`, `mysqlDatabaseRestore`)에만 붙어 있었고 아무도 읽지 않았다. 두 복원은 처리기의 `validateTaskParameters`
  (`DBUtils.isReadOnly`, 작업 ID를 코드에 적음)가 막았지만, 화면에는 "Task parameters validation failed"만 나왔고 저장된 작업은 그 전에 "데이터베이스가 손상될 수
  있습니다. 계속하시겠습니까?"를 물었다.
- **고친 것.**
  - `registry` `ReadOnlyConnectionGuard`(새 파일): `checkWritable(연결)`은 읽기 전용 연결이면 `DBException`(`RegistryMessages.task_read_only_refused`)을 던진다.
    `checkTask(작업, 처리기)`는 작업 형식이 `requiresMutability`이면 처리기가 알려 주는 연결(`DBTTaskInfoCollector`, 저장된 설정에서 읽음, 연결하지 않음)을
    `checkWritable`로 본다. 코드에 작업 ID를 적지 않는다.
  - 작업 실행기(`TaskRunJob.executeTask`)가 처리기를 만든 뒤 예약 실행의 사전 확인·작업 확인보다 먼저 `checkTask`를 부른다. Database Tasks 창의 실행과
    예약 실행이 모두 이 길이다. 거절된 실행은 묻지 않는다(확인 질문, 셸 명령 승인 모두).
  - 네이티브 도구 처리기(`tasks.native` `AbstractNativeToolHandler`)가 `DBTTaskInfoCollector`를 구현해 저장된 설정의 `dataSource`로 연결을 알려 준다.
  - 작업 실행기를 거치지 않는 경로: 백업·복원·스크립트 대화상자와 Chromite Agent 도구의 `NativeBackupRestore.execute`가 `checkReadOnly`(작업 형식의
    `requiresMutability`를 보고 `checkWritable`)를, SQL Server 복원 대화상자가 새 `SQLServerBackupRestore.restore`(검사 + `execute`)를, 유지 관리 대화상자의
    `MaintenanceRunner.run`이 `checkReadOnly`(명령의 `MaintenanceCommand.changesDatabase`가 참일 때만)를 부른다. 연결을 열거나 도구를 시작하기 전이다.
  - `requiresMutability="true"`: `pgScriptExecute`, `mysqlScriptExecute`, `oracleScriptExecute`와 바꾸는 SQL 도구 형식 전부(`pgTool*` 중 MView 새로 고침·
    ANALYZE·VACUUM·TRUNCATE·트리거 사용/사용 안 함, `mysqlTool*` 중 REPAIR·ANALYZE·OPTIMIZE·TRUNCATE, `oracleTool*` 중 TRUNCATE·통계 수집 둘·MView 새로 고침·
    트리거 둘, `mssqlTool*` 셋). 검사만 하는 `mysqlToolCheckTable`, `oracleToolValidateStructure`와 백업 형식에는 붙이지 않는다.
  - 유지 관리 명령은 각 방언이 바꾸는 명령인지 정한다: 검사(SQL Server DBCC CHECKDB, MySQL·MariaDB CHECK TABLE, Oracle VALIDATE STRUCTURE)만 아니고
    나머지(VACUUM·ANALYZE·REINDEX·CLUSTER, 인덱스 다시 작성·다시 구성·통계 업데이트, ANALYZE·OPTIMIZE·REPAIR TABLE, 통계 수집·인덱스 다시 작성·컴파일)는 바꾼다.
- **문구.** 쿼리 창 거절(`editor_sql_read_only_refused`)과 같은 꼴: `읽기 전용 연결이라 데이터나 개체를 바꾸는 작업은 실행하지 않습니다.` /
  `Read-only connection: tasks that change data or objects are not run.` 모델 번들에서 던지므로 `registry`의 `RegistryMessages`에 두었다(영어, 한국어).
- **화면(켜 두고 거절, 기존 흐름).** 메뉴 항목(작업 ▸ 복원, 네이티브 클라이언트로 스크립트 실행, 유지 관리, Database Tasks의 실행)은 읽기 전용 연결에서도
  켜져 있고 실행할 때 거절한다. Object Explorer의 삭제·이름 바꾸기·TRUNCATE·트리거 명령과 데이터 가져오기(앱 변경 213)가 그렇게 한다.
  대화상자는 실행을 시작해 거절을 진행 상태 "실패"와 메시지 페이지(유지 관리는 메시지 칸)에 보인다. 스크립트 실행의 명령줄 확인과 유지 관리의 실행 확인은
  거절될 실행이면 묻지 않는다(`NativeBackupRestore.checkReadOnly`, `MaintenanceRunner.checkReadOnly`를 먼저 봄). 저장된 작업은 실패한 실행으로 기록되고
  실패 알림에 같은 문구가 나온다.
- **그대로 둔 것.** 백업(pg_dump, mysqldump, SQL Server BACKUP)과 검사는 읽기 전용 연결에서도 실행된다. 처리기의 `validateTaskParameters` 복원 검사는
  `DBUtils.isReadOnly`(메타데이터 변경 권한이 없는 연결 유형도 포함)라 남겼다. 읽기 전용 연결에서는 그 전에 위 검사가 거절한다.

### 작업 형식별 전·후

"전"은 `origin/command` `aeab6fd22d`, "후"는 이 브랜치. 연결은 모두 "읽기 전용 연결"(자동 커밋).

| 형식 / 경로 | DB | 전 | 후 |
|---|---|---|---|
| 스크립트 실행(대화상자) `pgScriptExecute` | PostgreSQL | 명령줄 확인 뒤 psql이 `CREATE TABLE` 실행 | 묻지 않고 거절, 도구 시작 안 함 |
| 스크립트 실행(대화상자) `mysqlScriptExecute` | MariaDB | mysql이 테이블 만듦 | 거절 |
| 스크립트 실행(대화상자) `mysqlScriptExecute` | MySQL 8.4 | mysql 시작(이 PC의 MariaDB 클라이언트가 `caching_sha2_password`가 없어 로그인 실패) | 거절, 도구 시작 안 함 |
| 저장된 스크립트 작업 `pgScriptExecute`·`mysqlScriptExecute` | PostgreSQL, MariaDB(후는 MySQL 8.4도) | 셸 명령 승인 뒤 테이블 만듦 | 승인을 묻지 않고 거절(실패한 실행) |
| 읽기 전용을 끈 같은 연결의 저장된 스크립트 작업, 유지 관리 인덱스 다시 작성 | PostgreSQL, SQL Server | 실행 | 실행(다시 켜고 다시 연결한 뒤에는 거절) |
| 저장된 스크립트 작업 `oracleScriptExecute` | Oracle | 거절 없이 sqlplus 명령줄을 만듦(이 PC에 sqlplus가 없어 실패) | 거절 |
| 복원(대화상자) `pgDatabaseRestore`·`mysqlDatabaseRestore` | PostgreSQL, MariaDB | "Task parameters validation failed" | 새 거절 문구 |
| 저장된 복원 작업 | PostgreSQL, MariaDB | "데이터베이스가 손상될 수 있습니다" 확인 뒤 "Task parameters validation failed" | 묻지 않고 거절 |
| SQL Server 복원(대화상자) | SQL Server | 새 데이터베이스로 RESTORE 완료 | 거절, RESTORE 보내지 않음 |
| 백업 pg_dump·SQL Server BACKUP | PostgreSQL, SQL Server | 실행 | 실행 |
| 유지 관리 VACUUM·ANALYZE·REINDEX | PostgreSQL | 실행됨 | 거절 |
| 유지 관리 인덱스 다시 작성·통계 업데이트·모든 통계 업데이트 | SQL Server | 실행됨 | 거절 |
| 유지 관리 DBCC CHECKDB | SQL Server | 실행 | 실행 |
| 유지 관리 ANALYZE TABLE | MariaDB, MySQL | 실행됨 | 거절 |
| 유지 관리 OPTIMIZE·REPAIR TABLE | MariaDB, MySQL | 서버가 거절(1792) | 거절(서버에 보내지 않음) |
| 유지 관리 CHECK TABLE | MariaDB, MySQL | 실행 | 실행 |
| 유지 관리 통계 수집·스키마 컴파일 | Oracle | 실행됨 | 거절 |
| 유지 관리 VALIDATE STRUCTURE | Oracle | 실행 | 실행 |
| Object Explorer TRUNCATE·트리거 사용 안 함 | PostgreSQL, SQL Server | 전부터 거절(`navigator_change_restricted`) | 같음 |
| 저장된 SQL 도구 작업(`mssqlToolTriggerDisable`, `oracleToolTriggerDisable`) | SQL Server, Oracle | 트리거를 끔 | **같음**(아래 "남은 것") |
| 저장된 SQL 도구 작업(`pgToolTableTruncate`, `mysqlToolTruncateTable`) | PostgreSQL, MariaDB | 서버가 거절(25006, 1792) | 같음 |

### 남은 것 (이 작업의 번들 밖)

- **저장된 SQL 도구 작업.** 2026-12-02 앱 변경 233에서 고쳤다(아래 "저장된 SQL 도구 작업").
- **다른 번들의 작업 형식.** `ext.altibase`·`ext.db2`·`ext.exasol`의 도구 형식은 앱 변경 233에서 붙였다(아래). `data.transfer`의 SQL 스크립트 작업
  (`scriptExecute`)에는 붙이지 않았다. SQL 스크립트 작업은 형식 전체를 막기보다 쿼리 창처럼 문장마다 판단해야 한다(읽기만 하는 스크립트도 있음).
  2026-12-05 앱 변경 234에서 그렇게 고쳤다(아래 "SQL 스크립트 작업의 읽기 전용 연결").
- **Chromite Agent의 SQL Server 복원.** `model.ai.tools` `AdminTools`는 여전히 `execute`를 부른다. 에이전트 실행기가 데이터베이스를 쓰는 도구를 읽기 전용
  연결에서 먼저 거절하므로(`AIToolExecutor`, `READ_ONLY`) 지금 길은 막혀 있다.
- 일정을 켤 때의 경고(`TaskScheduler.getWarnings`)는 읽기 전용 연결을 말하지 않는다. 예약 실행은 실패한 실행으로 기록되고 실패 알림이 뜬다.

## 저장된 SQL 도구 작업 (2026-12-02, 앱 변경 233·235)

SQL 도구 작업은 `model.sql` `SQLToolExecuteHandler`를 처리기로 쓰는 작업 형식이다(TRUNCATE, 트리거 사용/사용 안 함, MView 새로 고침, 통계 수집, VACUUM·ANALYZE,
SQL Server·MySQL·PostgreSQL·DB2 도구, Altibase, Exasol). Swing에는 이 작업을 만드는 화면이 없다. SWT 도구 마법사가 저장했거나 옮겨 온 `tasks.json`의 작업이
Database Tasks 창과 예약 실행(`TaskRunJob`)으로 실행된다. Chromite Agent는 작업을 만들거나 실행하지 않는다(`model.ai*`에 작업 관리자 호출 없음).
Object Explorer의 TRUNCATE·트리거 명령(`ObjectMaintenanceActions`)과 유지 관리 대화상자(`MaintenanceRunner`)는 이 처리기의 실행을 쓰지 않는다(문장 모양만 빌림).

### 저장된 SQL 도구 작업의 읽기 전용 연결

- **원인.** 앱 변경 226의 `ReadOnlyConnectionGuard.checkTask`는 처리기가 `DBTTaskInfoCollector`로 알려 주는 연결만 본다. `SQLToolExecuteHandler`는 그 인터페이스가
  없어 `requiresMutability`를 붙인 형식도 판단하지 못하고 실행했다.
- **고친 것.** `SQLToolExecuteHandler.collectTaskInfo`가 저장된 `objects`의 개체 ID(`SQLToolExecuteSettings.saveConfiguration`이 쓰는 `연결 ID/…`)의 첫 부분으로
  연결을 알려 준다. 연결하지 않는다. 작업 ID를 코드에 적지 않는다.
- **`requiresMutability="true"`를 새로 붙인 형식.** `ext.altibase`: TRUNCATE, MView 새로 고침, 뷰·프로시저·패키지 컴파일, 복제 시작·중지.
  `ext.db2`: TRUNCATE, REORG 인덱스(`ADMIN_CMD 'REORG INDEXES …'`), RUNSTATS(`ADMIN_CMD 'RUNSTATS …'`, 카탈로그 통계를 바꿈). `ext.exasol`: TRUNCATE.
  ext.postgresql·mysql·oracle·mssql의 바꾸는 형식은 앱 변경 226에서 붙였다.
- **검사만 하는 형식은 그대로 실행한다.** `mysqlToolCheckTable`(CHECK TABLE), `oracleToolValidateStructure`(VALIDATE STRUCTURE), `db2ToolTableReorgCheck`
  (`SYSPROC.REORGCHK_TB_STATS`: 현재 통계로 재구성 필요 여부를 계산해 세션 임시 표에 돌려줌, 카탈로그를 바꾸지 않음. DB2 서버가 없어 문서로만 판단).

### SQL 도구 작업의 실행 문맥

- **원인.** `executeTool`은 개체마다 `DBUtils.openUtilSession`을 열었다. 이 함수는 메타데이터 연결 설정과 상관없이 인스턴스의 주 문맥
  (`getOrOpenDefaultContext(object, false)`)을 쓴다. 측정: "별도 메타데이터 연결" 기본값이면 도구 문맥 = 주 문맥 ≠ 메타데이터 문맥, 끄면 셋이 같다.
  쿼리 창마다 별도 연결을 끈 연결(그리고 단일 연결)의 쿼리 창은 이 주 문맥을 쓴다. 그래서 도구가 그 창의 열린 트랜잭션에 닿았다.
  - `isRunInAutoCommit()`(PostgreSQL VACUUM)이면 주 문맥을 자동 커밋으로 바꿨다가 되돌렸다. 바꾸는 순간 창의 트랜잭션이 커밋됐다.
  - MySQL·MariaDB·Oracle의 DDL 도구(TRUNCATE 등)는 같은 세션에서 열린 트랜잭션을 암시적으로 커밋한다. 앱은 여전히 트랜잭션이 열려 있다고 표시했다.
  - SQL Server·PostgreSQL의 도구 문장은 창의 트랜잭션에 들어갔다. 작업은 성공으로 기록되지만 커밋되지 않았고, 창에서 롤백하면 도구의 변경도 되돌려졌다.
  - PostgreSQL TRUNCATE의 "Run in separate transaction"(`run_in_separate_transaction`)은 실행 전에 주 문맥을 커밋했다(`PostgreToolTableTruncate.commitChanges`).
- **고친 것.** 도구 문장은 대상 인스턴스마다 그 실행만의 격리된 문맥(`DBSInstance.openIsolatedContext`, 이름 "SQL tool")에서 자동 커밋으로 실행하고 실행이 끝나면 닫는다.
  `isRunInAutoCommit`은 쓸 곳이 없어 지웠다(`SQLToolExecuteHandler`, `PostgreToolBaseVacuum`). PostgreSQL TRUNCATE의 "Run in separate transaction"도
  뜻이 없어져(도구 문맥은 늘 새 자동 커밋 연결이라 커밋할 것이 없고 TRUNCATE는 늘 자기 트랜잭션) 설정, 커밋 코드(`commitChanges`), 모든 언어의 문구 키
  (`…PostgreToolTableTruncateSettings.running.*`)를 지웠다. 예전 작업에 남은 `run_in_separate_transaction` 키는 읽지 않는다
  (`PostgreToolTableTruncateSettings.loadConfiguration`은 아는 키만 읽음). 참조는 이 두 클래스와 `bundle*.properties`뿐이었다(plugin.xml·다른 번들 없음).
  `SQLToolExecuteHandler.isRunInSeparateTransaction`은 이 변경 전부터 부르는 곳이 없던 메서드라 그대로 두었다.
- **묻기 대신 격리를 고른 이유.** 작업은 예약 실행처럼 화면 없이 돌 수 있어 커밋/롤백/취소를 물을 자리가 없고, 물어도 사용자의 트랜잭션을 끝내야만 작업이 돈다.
  격리하면 사용자의 트랜잭션은 건드리지 않고 작업도 돈다. 유지 관리 대화상자(`MaintenanceRunner`, 격리 + 자동 커밋)와 Object Explorer 유지 관리 명령
  (`ObjectMaintenanceActions`, 격리)도 같은 이유로 이미 그렇게 한다. 자동 커밋을 고른 이유: 처리기는 문장마다 성공·오류를 기록하고 다음 문장을 계속하므로,
  끝에서 한 번 커밋하면 PostgreSQL처럼 오류 뒤 트랜잭션이 중단되는 DB에서 기록된 성공이 되돌려진다. VACUUM은 트랜잭션 블록 안에서 실행할 수 없다.
  쿼리 창의 실행 문맥이 수동 커밋이어도 도구의 변경은 문장마다 커밋된다(전에는 그 창의 커밋을 기다렸다).
- **그대로 둔 것.** 사용자의 열린 트랜잭션이 도구가 바꾸는 표의 잠금을 쥐고 있으면 도구 세션은 그 잠금을 기다린다(작업 취소로 멈춤). 데이터를 바꾸지는 않는다.

### SQL 도구 작업의 취소

- 취소로 문장을 남긴 작업의 상태는 "취소됨"이고(그 밖의 끝은 [swing-database-tasks.md](swing-database-tasks.md) "실행을 취소했을 때의 결과") 실행 기록의 마지막 줄도 `canceled after … ms`다(`TaskRunJob`). 이미 실행한 문장은 자동 커밋이라 남고, 문장 수가 기록에 남는다.
- 전에는 취소한 뒤에도 남은 개체마다 `Process [개체]`를 기록에 적었다. 실행하지 않은 개체를 처리했다고 읽혔다. 이제 개체 사이에서 멈춘다(2026-12-27, 작업 838).

### 확인 (2026-12-02)

"전"은 `origin/command` `5362dffac6`의 빌드, "후"는 이 브랜치의 빌드. 앱 안 시험 에이전트(Swing 개체를 직접 부름)로 `tasks.json`에 옮겨 온 모양의 작업
(`objects`/`objectId`)을 만들고 작업 관리자(`scheduleTask`, Database Tasks 창의 길)로 실행했다. 데이터베이스 상태는 앱 밖의 별도 세션에서 읽었다.

읽기 전용 연결(자동 커밋):

| 형식 | DB | 전 | 후 |
|---|---|---|---|
| `pgToolTableVacuum` | PostgreSQL 17 | **실행됨**(`vacuum_count` 0→1) | 거절, 문장 보내지 않음 |
| `pgToolTableAnalyze` | PostgreSQL 17 | **실행됨**(`analyze_count` 0→1) | 거절 |
| `pgToolTableTruncate`, `pgToolTriggerDisable` | PostgreSQL 17 | 서버가 거절(25006) | 거절(서버에 보내지 않음) |
| `mssqlToolTriggerDisable` | SQL Server 2022 | **트리거 꺼짐**(`is_disabled` 0→1) | 거절, 0 그대로 |
| `mssqlToolTableRebuild` | SQL Server 2022 | **`ALTER INDEX ALL … REBUILD` 성공** | 거절 |
| `mysqlToolTruncateTable` | MariaDB 11.8 | 서버가 거절(1792, 앱 변경 226 표) | 거절, 100행 그대로 |
| `mysqlToolCheckTable` | MariaDB 11.8 | (검사, 거절 대상 아님) | 실행(`CHECK TABLE`, 도구 문맥) |

수동 커밋, 쿼리 창마다 별도 연결 안 함(창 = 주 문맥). 창에서 `chr_233_u`에 INSERT(커밋 안 함) 뒤 다른 표 `chr_233_t`에 작업 실행:

| 형식 | DB | 전 | 후 |
|---|---|---|---|
| `pgToolTableVacuum` | PostgreSQL 17 | **창의 INSERT가 커밋됨**(밖에서 0→1행, 세션 `idle in transaction`→`idle`) | VACUUM은 "SQL tool" 세션에서 실행(`vacuum_count` +1), 창 트랜잭션 그대로(밖에서 0행), 창 ROLLBACK 뒤 0행 |
| `pgToolTableTruncate` + `run_in_separate_transaction` | PostgreSQL 17 | (코드) 실행 전 주 문맥을 커밋 | 도구 세션에서 TRUNCATE, 창 트랜잭션 그대로(밖에서 0행). 이 확인 뒤 설정 자체를 지움 |
| `mssqlToolTriggerDisable` | SQL Server 2022 | **창의 트랜잭션에 들어감**(작업 성공, `sys.triggers` 잠김), 창 ROLLBACK이 트리거 끄기도 되돌림 | 도구 세션에서 커밋(`is_disabled` 1, 잠금 없음), 창 INSERT는 커밋 안 됨, 창 ROLLBACK 뒤 0행·트리거는 꺼진 그대로 |
| `mysqlToolTruncateTable` | MariaDB 11.8 | **창의 INSERT가 암시적으로 커밋됨**(밖에서 1행), 앱은 트랜잭션이 열렸다고 표시 | 도구 세션에서 TRUNCATE(0행), 창 INSERT 커밋 안 됨(밖에서 0행), ROLLBACK 뒤 0행 |
| `pgToolTableVacuum`, 쿼리 창 기본 설정(창마다 자기 세션) | PostgreSQL 17 | 창 트랜잭션 그대로(도구는 주 문맥) | (같은 경로, 도구 세션) |

Oracle·Altibase·DB2·Exasol은 실행해 보지 않았다(같은 처리기 코드).

## SQL 스크립트 작업의 읽기 전용 연결 (2026-12-05, 앱 변경 234)

앱 변경 226의 남은 것: 데이터 전송 번들의 SQL 스크립트 작업(`scriptExecute`, Database Tasks의 새 SQL 스크립트 작업)에는 읽기 전용 검사가 없었다.

- **원인.** 작업은 `data.transfer` `SQLScriptExecuteHandler.processScript`가 만든 모델의 `SQLScriptProcessor`(`model.sql`)로 문장을 하나씩 보낸다.
  쿼리 창의 판단(`SqlExecutionSafety.checkReadOnly`)은 `ui.swing` 안의 package-private 코드라 모델 번들이 부를 수 없었고, `SQLScriptProcessor.executeSingleQuery`는
  읽기 전용 설정을 보지 않고 모든 `SQLQuery`를 `executeStatement`로 보냈다. 작업 형식에는 `requiresMutability`가 없어(`data.transfer` `plugin.xml`의 `scriptExecute`)
  `ReadOnlyConnectionGuard.checkTask`도 막지 않았다. 그래서 읽기 전용 연결의 JDBC `setReadOnly`만 남아 SQL Server·Oracle에서 쓰기·DDL이 실행되고 커밋됐다.
- **고친 것(근본).** 쿼리 창의 판단을 모델로 옮겼다: `model.sql` `exec/SQLReadOnlyCheck`(새 파일)에 쓰는 문장 판단(`isWriting`), DROP 판단(`isDrop`),
  GRANT·REVOKE·DENY, `GO` 배치 다시 나누기(`getStatements`), 거절 글(`getRefusedMessage`, 키 `ModelSQLMessages.model_sql_exec_read_only_refused`, 영어·한국어)을 두고,
  `SqlExecutionSafety`(쿼리 창, `@include`, Query Library 예약 실행)는 그것을 부른다. 판단과 글은 전과 같다. 옛 키 `EditorMessages.editor_sql_read_only_refused`는 지웠다.
  `SQLScriptProcessor`는 읽기 전용 연결이면 문장마다(`@include` 파일의 문장, 스크립트 안 스크립트 포함) 보내기 전에 같은 판단을 하고 바꾸는 문장은 보내지 않는다.
- **동작(사용자 결정 2026-12-05 "권장대로 진행": 쿼리 창을 따르되 문장마다).** 쿼리 창은 바꾸는 문장이 하나라도 있으면 실행 전체를 보내지 않지만, 작업은 그 문장만 거절한다.
  - 거절한 문장은 그 문장의 오류로 다룬다. "첫 오류에서 멈춤"(기본)이면 앞의 읽기는 실행되고 거기서 멈춘다(다음 스크립트도 실행하지 않음, 다른 오류와 같음).
    끄면 읽기는 모두 실행되고 바꾸는 문장은 모두 거절된다.
  - 거절이 있으면 작업은 실패로 끝난다("첫 오류에서 멈춤"을 꺼도). 마지막 결과·실패 알림에 쿼리 창과 같은 글이 나온다:
    `읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다.`(Database Tasks의 알림은 가장 안쪽 원인을 보임, `DatabaseTasksPanel.describeError`).
  - 작업 로그에는 거절한 문장마다 `-----------------> Not executed (read-only connection)`과 그 문장이 남는다(실행한 문장의 `Execute query`와 같은 자리).
  - 커밋·롤백하지 않는다. 거절한 문장은 서버에 가지 않으므로 트랜잭션이 생기지 않는다. 실행 전·후 열린 트랜잭션 질문은 전과 같다.
  - 분류하지 못하는 문장(프로시저 호출, 동적 SQL)은 쿼리 창처럼 서버로 보낸다(사용자 결정 2026-12-02). SQL Server·Oracle에서 쓰는 프로시저는 여전히 실행된다.
    T-SQL·PL/SQL 블록 안에 보이는 쓰는 문장은 쿼리 창과 같은 판단으로 거절한다(아래 "T-SQL 블록과 조건 안의 문장", "PL/SQL 블록 안의 문장").
  - 작업이 포함한 SQL Server `@include` 파일도 문장마다 거절한다(2026-12-28 작업 963부터, 그 전에는 배치 전체).
- **번들.** 코드는 `model.sql`(새 판단, 작업의 거절, 글)과 `ui.swing`(판단을 부르도록 줄임, 옛 키 삭제) 둘이다. `registry` `ReadOnlyConnectionGuard`는 주석의 키 이름만,
  시험 `ui.swing.test` `SqlExecutionSafetyTest`(옮긴 `isDrop`을 부름)와 `model.sql.test` `SqlExecutionDangerDetectionTest`(주석)는 옮김에 맞췄다. `data.transfer`는 바뀌지 않았다.
- **대화상자.** SQL 스크립트 작업 대화상자(`SqlScriptTaskDialog`)는 저장만 하고 실행하지 않는다(저장 / 취소). 실행은 Database Tasks의 실행과 예약 실행이고 둘 다 `TaskRunJob`을 거친다.

### SQL을 실행하는 다른 길 (2026-12-05 조사, 코드 기준)

| 길 | 읽기 전용 검사 |
|---|---|
| 쿼리 창 F5, `@include` 파일 | 있음(`SqlEditorPanel` `prepareAndSchedule`·`@include`의 `SqlExecutionSafety.checkReadOnly`) |
| Query Library 예약 실행 | 있음(`QueryScheduler.execute`의 `checkReadOnly`) |
| 저장된 SQL 도구 작업, 네이티브 스크립트·복원 작업 | 있음(작업 형식 `requiresMutability` + `ReadOnlyConnectionGuard.checkTask`, `TaskRunJob.executeTask`) |
| 유지 관리 대화상자, 네이티브 도구 대화상자, SQL Server 복원 | 있음(`MaintenanceRunner.checkReadOnly`, `NativeBackupRestore.checkReadOnly`, `SQLServerBackupRestore.restore`) |
| Chromite Agent의 SQL 도구 | 있음(쓰는 도구는 `AIToolExecutor`의 `READ_ONLY`, 읽기 도구는 분류기 + 읽기 전용 트랜잭션 `AgentSql.Mode.READ_ONLY`) |
| 데이터 가져오기·테이블 복사(저장된 작업 포함) | 있음(`PERMISSION_IMPORT_DATA`, `DatabaseTransferConsumer.initExporter`) |
| **SQL 스크립트 작업 `scriptExecute`** | **없었음 → 이 변경** |
| 쿼리를 원본으로 한 데이터 내보내기(저장된 작업 포함) | 없었음 → 2026-12-06 앱 변경 266(아래 "쿼리 원본 내보내기의 읽기 전용 연결") |
| 연결의 부트스트랩 초기 쿼리 | 없음. 문맥을 열 때마다 `AbstractExecutionContext.initContextBootstrap`이 실행한다(사용자가 연결 설정에 적은 글). 앱 변경 266에서 조사만 함 → 2026-12-06 앱 변경 284(아래 "시작 쿼리의 읽기 전용 거절") |

마지막 두 줄은 이 작업 범위 밖이라 고치지 않았다. 이 표에 없던 길(Query Library 조회 쿼리, 대시보드 사용자 정의 차트, 테이블 필터 조건)은
2026-12-11 앱 변경 277(아래 "사용자가 쓴 SQL을 보내는 다른 길").

### 확인 (2026-12-05)

"전"은 `origin/command` `125e0e8012`의 빌드, "후"는 이 브랜치의 빌드. 같은 작업 공간에서 앱 안 시험 에이전트(Swing 개체를 직접 부름)가 연결 다섯 개(모두
"읽기 전용 연결", 자동 커밋)에 SQL 스크립트 작업을 대화상자와 같은 저장 경로(`DTSavedTasks.saveScriptTask`, 첫 오류에서 멈춤, 결과를 로그에)로 만들고
작업 관리자(`scheduleTask`, Database Tasks의 실행과 같은 길)로 실행했다. SQL Server의 혼합 스크립트는 Database Tasks 창의 실행(확인 대화상자 → 실행)으로도 돌렸다.
보낸 문장은 쿼리 관리자 기록으로, 데이터는 앱 밖의 별도 세션에서 읽었다. 실행마다 표를 처음 상태(1 a, 2 b, 3 c)로 되돌렸다.

스크립트: 읽기(SELECT 셋), DML(INSERT·UPDATE·DELETE), DDL(CREATE TABLE), 프로시저 호출(`EXEC`·`CALL`·PL/SQL 블록, 프로시저는 행 하나를 넣음),
혼합(SELECT, INSERT, SELECT, CREATE TABLE, SELECT).

| 스크립트 | SQL Server 2022 전 → 후 | Oracle 26ai(1521) 전 → 후 | PostgreSQL 17 전 → 후 | MariaDB 11.8·MySQL 8.4 전 → 후 |
|---|---|---|---|---|
| 읽기 | 성공 → 성공 | 성공 → 성공 | 성공 → 성공 | 성공 → 성공 |
| DML | **세 문장 실행·커밋, 작업 성공** → INSERT를 보내지 않고 거절, 실패, 행 그대로 | **같음(실행·커밋)** → 거절 | 서버 거절(25006) → 앱 거절(보내지 않음) | 서버 거절(1792) → 앱 거절 |
| DDL | **표가 생김, 성공** → 거절, 표 없음 | **표가 생김** → 거절 | 서버 거절 → 앱 거절 | 서버 거절 → 앱 거절 |
| 프로시저 호출 | 실행(행 100) → **실행**(분류하지 못함, 사용자 결정) | 실행 → **실행** | 서버 거절 → 서버 거절 | 서버 거절 → 서버 거절 |
| 혼합(첫 오류에서 멈춤) | **다섯 문장 모두 실행, 성공** → 첫 SELECT만 실행, INSERT에서 거절·멈춤, 실패 | **같음** → 같음(후) | 첫 SELECT, INSERT 서버 거절 → 첫 SELECT, INSERT 앱 거절 | 같음(PostgreSQL과 같은 꼴) |
| 혼합(오류 무시, 후만) | - | - | - | SELECT 셋 실행, INSERT·CREATE 거절, 작업 실패(다섯 DB 모두) |

그 밖에(후): SQL Server `@include`로 DML 파일을 넣은 스크립트(오류 무시)는 앞뒤 SELECT만 실행하고 포함 파일의 배치를 거절, 작업 실패.
읽기 전용을 끈 같은 연결의 DML 작업은 세 문장을 실행하고 성공(되돌림). 쿼리 창(SQL Server)은 전처럼 INSERT와 SELECT+INSERT 실행을 아무것도 보내지 않고 같은 글로 거절했다.
Database Tasks 창: 전("작업을 마쳤습니다", INSERT·CREATE가 실행됨), 후(실패 알림에 거절 글, 마지막 결과 열 "실패: 읽기 전용 연결이라…").
실행 뒤 앱 밖에서 본 SQL Server·PostgreSQL 세션에 열린 트랜잭션은 없었다.

## 쿼리 원본 내보내기의 읽기 전용 연결 (2026-12-06, 앱 변경 266)

앱 변경 234의 "SQL을 실행하는 다른 길"에 남은 것: 원본이 쿼리인 데이터 내보내기에는 읽기 전용 검사가 없었다.

- **원인.** 결과 표의 Export Data…는 바꾸지 않는 SELECT 하나일 때만 켜진다(`DataExportWizard.canExportQuery`, [swing-data-transfer.md](swing-data-transfer.md) "내보내기").
  이것은 메뉴의 조건일 뿐이다. 저장된 내보내기 작업은 작업 파일의 쿼리 글(`DatabaseTransferProducer`의 `query`, 손으로 고치거나 가져온 `tasks.json`)을
  `deserializeObject`가 새 `SQLQueryDataContainer`로 만들고, `readData`(행 수 세기 `countData`도 이것을 부름)가 그 글을 `DBUtils.makeStatement`로 그대로 보냈다.
  쿼리를 실제로 보내는 곳에 판단이 없었으므로 메뉴를 거치지 않는 길은 모두 열려 있었다.
- **고친 것(근본, `model.sql` 하나).** `SQLQueryDataContainer.readData`가 필터·변수·바인딩을 넣은 최종 글을 보내기 직전에, 연결이 읽기 전용이면
  `SQLReadOnlyCheck.hasWritingStatement`로 판단하고 바꾸는 문장이면 `DBCException(SQLReadOnlyCheck.getRefusedMessage())`로 실패한다(문장을 보내지 않음).
  쿼리 창·Query Library 예약 실행·SQL 스크립트 작업과 같은 판단, 같은 글이다. SQL Server `GO` 배치처럼 문장이 여럿이면 다시 나눠 하나라도 바꾸면 거절한다.
- **동작.** 작업은 실패로 끝나고 Database Tasks의 알림·마지막 결과에 쿼리 창과 같은 글이 나온다. 파일은 만들어지지 않는다(이미 연 출력은 닫힘).
  커밋·롤백하지 않는다: 문장이 서버에 가지 않아 트랜잭션이 생기지 않는다. 생산자의 기존 트랜잭션 처리(새 연결이면 끝에 롤백)는 바꾸지 않았다.
  결과 뷰어의 다시 읽기·열 값 목록·저장 뒤 새로 고침도 같은 메서드를 거치지만, 그것들은 이미 실행해 읽은 SELECT를 다시 읽으므로 판단에 걸리지 않는다.
- **분류하지 못하는 문장은 그대로 보낸다**(사용자 결정 2026-12-02): `EXEC`, `CALL`, PL/SQL 블록 안의 호출과 동적 SQL, 쓰는 함수를 부르는 `SELECT`.
  이 변경 때 SQL Server의 `INSERT … OUTPUT`과 `WITH … DELETE … OUTPUT`은 JSQLParser가 형식을 주지 못해(구문 오류도 없음) 쓰는 문장으로 판단되지
  않았다(아래 표의 "판단 못 함", 쿼리 창도 같음). 앱 변경 276에서 판단을 고쳐 둘 다 거절한다(아래 "형식을 받지 못한 쓰는 문장").

### 확인 (2026-12-06)

"전"은 `origin/command` `415c4c57ac`의 빌드, "후"는 이 브랜치의 빌드. 앱 안 시험 에이전트가 읽기 전용 연결 다섯 개(자동 커밋)에서 SELECT 결과의
내보내기 마법사로 작업을 저장한 뒤, 그 작업을 복사해 저장된 쿼리 글만 바꾼 작업(손으로 고친 `tasks.json`과 같음)을 작업 관리자로 실행했다.
각 문장을 생산자의 기본값(새 연결, n)과 연결 자신(`openNewConnections=false`, s)으로 두 번씩 돌렸다. 보낸 문장은 쿼리 관리자 기록으로, 데이터는 앱 밖의 별도 세션으로 봤다.

| 저장된 쿼리 | SQL Server 2022 전 → 후 | Oracle 26ai(1521) 전 → 후 | PostgreSQL 17 전 → 후 | MariaDB 11.8·MySQL 8.4 전 → 후 |
|---|---|---|---|---|
| 기준 SELECT | 5행 내보냄 → 같음 | 같음 → 같음 | 같음 → 같음 | 같음 → 같음 |
| INSERT(SQL Server는 `OUTPUT`, PostgreSQL·MariaDB는 `RETURNING`) | **실행, 성공**(n 롤백, s 커밋) → **같음**(판단 못 함) | **실행, 성공**(n 롤백, s 커밋) → 앱 거절, 실패 | 서버 거절(25006) → 앱 거절 | 서버 거절(1792) → 앱 거절 |
| UPDATE(`OUTPUT`/`RETURNING`) | **실행**(s 커밋) → 앱 거절 | **실행**(s 커밋) → 앱 거절 | 서버 거절 → 앱 거절 | 서버 거절 → 앱 거절 |
| `SELECT … INTO` / `CREATE TABLE … AS` | **표가 생김**(n·s 모두, SQL Server n은 롤백) → 앱 거절 | **표가 생김**(DDL이라 n도 남음) → 앱 거절 | 서버 거절 → 앱 거절 | 서버 거절 → 앱 거절 |
| 쓰는 CTE / DELETE | SQL Server `WITH … DELETE … OUTPUT`: **실행**(s 커밋) → **같음**(판단 못 함) | DELETE **실행**(s 커밋) → 앱 거절 | 서버 거절 → 앱 거절 | 서버 거절 → 앱 거절 |
| 프로시저 호출(`EXEC`·`CALL`·블록) | 실행 → 실행(분류하지 못함) | 실행 → 실행 | 서버 거절 → 서버 거절 | 서버 거절 → 서버 거절 |
| 쓰는 함수 `SELECT f()`(PostgreSQL만, 메뉴도 켜짐) | - | - | 서버 거절 → 서버 거절 | - |
| 쓰기 뒤 SELECT(`INSERT …; SELECT …`) | **실행**(s 커밋) → 앱 거절 | - | 서버 거절 → 앱 거절 | 구문 오류(1064) → 앱 거절 |
| 쿼리 창의 같은 INSERT | **실행·커밋**(`OUTPUT`, 판단 못 함) → 같음 | 앱 거절 → 같음 | 앱 거절 → 같음 | 앱 거절 → 같음 |

Database Tasks 창(SQL Server, s의 UPDATE … OUTPUT): 전("작업을 마쳤습니다"), 후(실패 알림에 거절 글).
후 실행 뒤 앱 밖에서 본 SQL Server·PostgreSQL 세션에 열린 트랜잭션은 없었다.
"판단 못 함"인 세 칸(SQL Server `INSERT … OUTPUT`, `WITH … DELETE … OUTPUT`, 쿼리 창의 같은 INSERT)은 앱 변경 276 뒤 앱 거절이다(아래 "확인 (앱 변경 276)").

### 부트스트랩 초기 쿼리 (조사만, 바꾸지 않음 → 앱 변경 284에서 선택지 1로 고침)

연결 설정의 초기 쿼리는 문맥(Main, Metadata, 쿼리 창마다의 세션, 내보내기의 새 연결)을 열 때마다 `AbstractExecutionContext.initContextBootstrap`이
실행한다. 드라이버의 `setReadOnly`는 그 전에 걸린다(`JDBCDataSource.openConnection`). 판단은 없다.

- **판단기가 말하는 것.** 흔한 세션 설정은 모두 쓰는 문장이 아니다: SQL Server `SET NOCOUNT ON`·`SET LOCK_TIMEOUT`·`SET TRANSACTION ISOLATION LEVEL`·`USE`·`SET LANGUAGE`,
  PostgreSQL `SET search_path`·`SET TIME ZONE`·`SET statement_timeout`·`SET SESSION CHARACTERISTICS AS TRANSACTION READ WRITE`·`SET default_transaction_read_only = off`,
  MariaDB·MySQL `SET NAMES`·`SET SESSION sql_mode`·`SET time_zone`·`USE`·`SET SESSION TRANSACTION READ WRITE`, Oracle `ALTER SESSION SET …`·`SET ROLE ALL`
  (모두 형식 UNKNOWN, 쓰지 않음). `INSERT`는 다섯 DB 모두 쓰는 문장이다.
- **재현(전 빌드, 읽기 전용 연결).** 초기 쿼리 `설정; INSERT`로 다시 연결하면 SQL Server는 문맥 넷(Main, Metadata, 쿼리 창 둘)에서, Oracle은 셋에서 INSERT가 실행되고
  커밋됐다(행 4·3). PostgreSQL·MariaDB·MySQL은 서버가 거절했고 연결은 그대로 됐다(오류는 경고로만 남음). 그러나 초기 쿼리 앞에
  `SET SESSION CHARACTERISTICS AS TRANSACTION READ WRITE`(PostgreSQL)나 `SET SESSION TRANSACTION READ WRITE`(MariaDB·MySQL)를 두면 드라이버의 읽기 전용이 풀려
  INSERT가 문맥마다 실행·커밋됐다(각 3행). 그 세션은 이후에도 읽기·쓰기이므로 판단이 보내는 프로시저 호출도 서버가 막지 않는다.
- **선택지(결정 필요).**
  1. 연결할 때 쓰는 초기 쿼리를 거절: `model` 번들의 `initContextBootstrap`은 `model.sql`을 볼 수 없으므로 판단을 부를 수 없다. `model.jdbc`의
     `JDBCExecutionContext`가 `validateBootstrapQueries`(H2가 이미 쓰는 훅)를 재정의해 `SQLReadOnlyCheck`를 부르면 된다(`model.jdbc` 하나, 이미 `model.sql`에 의존함).
     `READ WRITE`로 바꾸는 설정은 판단기가 쓰는 문장으로 보지 않으므로 따로 막아야 한다(DB별 문장).
  2. 경고만: 연결 설정 대화상자(ui.swing)에서 읽기 전용과 쓰는 초기 쿼리를 함께 저장할 때 알림. 연결 때 동작은 그대로.
  3. 그대로 둠: 초기 쿼리는 연결 소유자가 적는 설정이라고 보고 문서에만 적는다.

  사용자 결정(2026-12-06): 1. 고친 내용은 아래 "시작 쿼리의 읽기 전용 거절". 위 1의 "`validateBootstrapQueries` 재정의"는 그대로 쓰지 않았다
  (목록 전체를 한 번에 받아 "SQL 오류 무시"를 지킬 수 없음).

## 형식을 받지 못한 쓰는 문장 (2026-12-06, 앱 변경 276)

읽기 전용 판단(`SQLReadOnlyCheck.isWriting`)이 SQL Server `INSERT … OUTPUT`을 쓰는 문장으로 보지 않아 쿼리 창이 읽기 전용 연결에서 실행·커밋했다(앱 변경 266에서 찾음).

- **근본 원인.** 판단은 JSQLParser가 준 형식에 기댄다: `SQLQuery.isMutatingStatement`(`model` `SQLQuery.java:913-931`)는 파서가 돌려준 문장 객체의
  종류(Insert, Update, Delete, Merge, Create…)를 본다. JSQLParser 5.3의 `CCJSqlParser.Statement()`(`SQLSemanticProcessor.parseQuery`, `SQLSemanticProcessor.java:151-154`)는
  읽지 못한 문장 여럿에 **문장도 오류도 없이** null을 돌려주고, `SQLQuery.parseQuery`(`SQLQuery.java:194-336`)는 그것을 형식 UNKNOWN, 구문 오류 없음으로 둔다.
  또 파서가 읽었어도 `SQLQuery`가 형식을 두지 않는 종류(`Upsert`=REPLACE·UPSERT, `Comment`)도 UNKNOWN이다. 판단의 나머지 길은 이것을 받지 못했다:
  `isDrop`의 LSM 판단은 구문 오류가 있을 때만 돌고(`SQLReadOnlyCheck.isDrop`), LSM 객체 작업 인식(`SQLObjectOperationRecognizer.recognizeAll`)은
  CREATE·DROP·ALTER 같은 DDL 머리만 읽는다. 그래서 형식을 받지 못한 DML은 어디에도 걸리지 않았다.
- **고친 것(`model.sql` `SQLReadOnlyCheck` 하나).** 파서가 형식을 주지 못한 문장(`getType() == UNKNOWN`)만 문장의 머리 말로 판단한다(`isUntypedWriting` → `isWritingHead`).
  - 첫 낱말이 데이터·개체·데이터베이스 설정을 바꾸는 문장만 시작하는 낱말: INSERT, UPDATE, DELETE, MERGE, UPSERT, REPLACE, TRUNCATE, RENAME, CREATE, DROP,
    VACUUM, CLUSTER, REINDEX, OPTIMIZE, FLASHBACK, PURGE, AUDIT, NOAUDIT. 또는 두 낱말 COMMENT ON, BULK INSERT, LOAD DATA, LOAD XML, REFRESH MATERIALIZED,
    SECURITY LABEL, SET IDENTITY_INSERT, DISABLE TRIGGER, ENABLE TRIGGER.
  - ALTER는 둘째 낱말이 SESSION이 아니면 바꾸는 문장이다(아래 "바꾸는 문장과 보내는 문장의 선").
  - COPY는 괄호 밖 첫 방향 낱말이 FROM일 때(표에 행을 넣음). `COPY (SELECT …) TO`·`COPY t TO`는 읽기.
  - WITH는 CTE 목록 뒤의 문장 머리와 각 CTE 본문(AS·MATERIALIZED 뒤 괄호)의 머리를 같은 규칙으로 본다. 문자열·따옴표 이름·주석은 건너뛴다.
  - **SELECT·읽는 CTE를 잘못 거절할 수 없는 이유.** 파서가 형식을 준 문장(SELECT, 읽는 CTE)은 이 규칙을 타지 않는다(T-SQL에서 구분자 없이 이어 쓴
    다음 문장의 머리만 따로 본다, 아래 "구분자 없이 이어 쓴 T-SQL 문장"). 형식을 받지 못한 읽는 CTE
    (SQL Server `… OPTION (MAXRECURSION n)`)는 본문과 본문 뒤 문장의 머리가 SELECT라 읽기로 남는다. 규칙의 낱말로 시작하는 읽는 문장은 지원 DB에 없다
    (REPLACE 함수, `"insert"` 같은 이름은 문장 머리가 아님).
  - **분류하지 못하는 문장은 그대로 보낸다**(사용자 결정 2026-12-02): EXEC, CALL, BEGIN 블록, DO, 쓰는 함수를 부르는 SELECT는 머리가 규칙의 낱말이 아니라 전처럼 서버로 간다.
    UNKNOWN을 거절로 바꾸지 않았다.
- **쓰는 곳.** 같은 판단을 쓰는 쿼리 창(F5, `@include`), Query Library 예약 실행, SQL 스크립트 작업, 원본이 쿼리인 내보내기가 모두 바뀐다. 번들은 `model.sql` 하나.
- **함께 바뀌는 것.** PostgreSQL `CREATE EXTENSION`, MySQL `CREATE USER`, `UPSERT`도 이제 거절된다(개체를 바꿈). SQL Server `UPDATE STATISTICS`는
  통계만 써서 보낸다(아래 "DBCC와 서버 명령").
- **보내는 것(사용자 결정 2026-12-11).** 잠그기만 하거나 통계·실행 계획만 쓰는 문장: `LOCK TABLE(S)`, `SELECT … FOR UPDATE`(SELECT로 읽힘),
  `ANALYZE`(PostgreSQL·MySQL·MariaDB·Oracle), Oracle `EXPLAIN PLAN FOR`(`PLAN_TABLE`에 행을 씀), MySQL·MariaDB `HANDLER`, SQL Server `UPDATE STATISTICS`.
  SQL Server `DBCC`는 읽기만 하는 하위 명령만 보낸다(아래 "DBCC와 서버 명령"). 유지 관리 화면의 바꾸는 동작은 앱 변경 226이 따로 막는다.

### 바꾸는 문장과 보내는 문장의 선 (2026-12-11, 앱 변경 279)

앱 변경 276이 남긴 것: 파서가 형식을 주지 못하고 머리 말에도 없던 `ALTER USER`(SQL Server), `ALTER DEFAULT PRIVILEGES`(PostgreSQL), 유지 관리 문 등이
읽기 전용 연결에서 서버로 갔다. 사용자 결정(2026-12-11): 데이터·개체·데이터베이스 설정을 **바꾸는** 문장은 거절하고, 잠그기만 하거나 통계·실행 계획만 쓰는
문장은 보낸다.

- **근본 원인(276과 같음).** JSQLParser 5.3은 이 문장들을 형식 없이 돌려준다: ALTER TABLE·VIEW·SEQUENCE 밖의 ALTER는 `UnsupportedStatement`, `ALTER SYSTEM`은
  `AlterSystemStatement`, `PURGE`는 `PurgeStatement`, `REFRESH MATERIALIZED VIEW`는 `RefreshMaterializedViewStatement`, `VACUUM`·`CLUSTER`·`REINDEX`·`OPTIMIZE`·
  `FLASHBACK`·`AUDIT`·`SET IDENTITY_INSERT`·`DISABLE TRIGGER`·`SECURITY LABEL`은 문장도 오류도 없음(null). 모두 형식 UNKNOWN, 구문 오류 없음이다(아래 표의 시험
  에이전트 기록). LSM 인식기는 ALTER 중 `ALTER DATABASE`, `ALTER SCHEMA`, `ALTER PROCEDURE`, PostgreSQL·Oracle `ALTER INDEX`, `ALTER MATERIALIZED VIEW`만 객체
  작업으로 읽고, `ALTER USER`·`ROLE`·`LOGIN`·`AUTHORIZATION`·`SERVER CONFIGURATION`·`SYSTEM`·`DEFAULT PRIVILEGES`·`EVENT`·`SERVER`·`INSTANCE`·`PROFILE`, Oracle
  `ALTER TRIGGER`, SQL Server `ALTER INDEX ALL`은 읽지 못한다.
- **ALTER의 규칙.** 다섯 방언의 ALTER 가운데 세션만 바꾸는 것은 Oracle(과 Altibase)의 `ALTER SESSION` 하나다. SQL Server·PostgreSQL·MySQL·MariaDB는 세션
  설정을 SET으로 하고 ALTER는 모두 개체·계정·데이터베이스나 서버 설정을 바꾼다(`ALTER SYSTEM`도 인스턴스 설정을 바꾸므로 거절). 그래서 예시 두 개가 아니라
  "ALTER이고 둘째 낱말이 SESSION이 아님"으로 정했다. 파서가 형식을 준 ALTER(TABLE·VIEW·SEQUENCE, DDL)는 전처럼 `isMutatingStatement`가 거절한다.
- **새 낱말과 방언 확인.** 한 낱말: VACUUM·CLUSTER·REINDEX(PostgreSQL만 문장 머리로 씀, 표나 인덱스를 다시 씀), OPTIMIZE(MySQL·MariaDB `OPTIMIZE TABLE`, 표를
  다시 씀), FLASHBACK(Oracle `FLASHBACK TABLE/DATABASE`, 되돌리는 질의는 `SELECT … AS OF`라 머리가 SELECT), PURGE(Oracle 휴지통 비움, MySQL·MariaDB
  `PURGE BINARY LOGS`는 로그 파일을 지움), AUDIT·NOAUDIT(Oracle 감사 설정. 다섯 방언에서 읽는 문장을 시작하지 않음). 두 낱말(첫 낱말만으로는 읽는 문장도
  시작함): `REFRESH MATERIALIZED`(PostgreSQL. 다른 DB의 캐시 `REFRESH`는 그대로), `SET IDENTITY_INSERT`(SQL Server. 다른 SET은 그대로), `SECURITY LABEL`
  (PostgreSQL), `DISABLE TRIGGER`·`ENABLE TRIGGER`(SQL Server). ANALYZE는 넣지 않았다(통계만 씀, 사용자 결정).
- **바뀌지 않는 것.** 판단은 여전히 형식 UNKNOWN인 문장만 머리 말로 본다(T-SQL에서 구분자 없이 이어 쓴 다음 문장은 앱 변경 320에서 따로 본다). SELECT, 읽는 CTE, SET(IDENTITY_INSERT 밖), USE, SHOW, EXPLAIN, EXEC·CALL, 블록,
  `ALTER SESSION`, 읽기 전용이 아닌 연결은 전과 같다. 거절 글도 같다.
- **쓰는 곳.** 판단은 `SQLReadOnlyCheck.isWriting` 하나이고 쿼리 창(`SqlExecutionSafety.checkReadOnly`), Query Library 예약 실행, SQL 스크립트 작업
  (`SQLScriptProcessor.isRefusedOnReadOnly`), 원본이 쿼리인 내보내기(`SQLQueryDataContainer.readData`), 시작 쿼리(`JDBCExecutionContext.filterBootstrapQueries`)가
  모두 `hasWritingStatement`로 부른다. 그래서 모두 같이 바뀐다. 번들은 `model.sql` 하나.
- **영향받을 수 있는 기능.** 읽기 전용 연결의 쿼리 창(F5, `@include`), Query Library 예약 실행, SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리
  (`SET IDENTITY_INSERT`나 ALTER를 시작 쿼리에 둔 읽기 전용 연결은 이제 연결할 때 거절된다).

#### 확인 (앱 변경 279, 2026-12-11)

"전"은 `origin/command` `e1abb0abff`의 빌드, "후"는 이 변경의 빌드. 같은 시험 설정(임시 작업 공간·설정·데이터 폴더)에서 읽기 전용 연결 다섯 개(SQL Server 2022,
PostgreSQL 17, MariaDB 11.8, MySQL 8.4, Oracle 26ai 1521, 자동 커밋)와 읽기 전용이 아닌 연결 넷을 만들고, 앱 안 시험 에이전트가 문장마다 판단(파서 결과 포함)을
적은 뒤 쿼리 창 실행 길로 실행했다. 보낸 문장은 쿼리 관리자 기록으로, 개체 상태는 앱 밖 별도 세션으로 봤다. 시험 서버에 보내면 안 되는 문장(`ALTER SYSTEM`,
`AUDIT`, `PURGE RECYCLEBIN`, 데이터베이스 전체 `VACUUM` 등)은 앱이 거절할 때만 실행했다(전에는 건너뜀).

| DB | 문장 | 파서 | 전 | 후 |
|---|---|---|---|---|
| SQL Server | `ALTER USER … DEFAULT_SCHEMA`, `ALTER ROLE … ADD MEMBER` | Unsupported | **실행됨(기본 스키마·역할이 바뀜)** | 앱 거절, 보낸 것 없음 |
| SQL Server | `ALTER INDEX ALL … REBUILD` | Unsupported | **실행됨** | 앱 거절 |
| SQL Server | `SET IDENTITY_INSERT … ON`, `DISABLE TRIGGER`, `ENABLE TRIGGER` | 없음 | **실행됨** | 앱 거절 |
| SQL Server | `ALTER LOGIN`, `ALTER AUTHORIZATION`, `ALTER SERVER CONFIGURATION` | Unsupported | 쓰지 않음(보내지 않고 판단만) | 앱 거절 |
| PostgreSQL | `ALTER DEFAULT PRIVILEGES`, `ALTER ROLE … SET`, `REFRESH MATERIALIZED VIEW`, `SECURITY LABEL` | Unsupported·Refresh…·없음 | 보냄, 서버 거절(25006) | 앱 거절 |
| PostgreSQL | `VACUUM t`, `VACUUM (ANALYZE) t`, `CLUSTER t USING …`, `REINDEX TABLE t` | 없음 | **실행됨(자동 커밋, 표·인덱스 파일이 바뀜)** | 앱 거절 |
| PostgreSQL | `ALTER SYSTEM`, 인자 없는 `VACUUM` | AlterSystem·없음 | 쓰지 않음(판단만) | 앱 거절 |
| MariaDB·MySQL | `ALTER USER`, `OPTIMIZE [NO_WRITE_TO_BINLOG] TABLE` | Unsupported·없음 | 보냄, 서버 거절(1792) | 앱 거절 |
| MariaDB·MySQL | `ALTER EVENT`, `ALTER SERVER`, `ALTER INSTANCE`, `PURGE BINARY LOGS` | Unsupported·없음 | 쓰지 않음(판단만) | 앱 거절 |
| Oracle | `ALTER USER … QUOTA`, `ALTER TRIGGER … DISABLE/ENABLE` | Unsupported | **실행됨(할당량이 바뀜)** | 앱 거절 |
| Oracle | `FLASHBACK TABLE … TO BEFORE DROP`, `PURGE TABLE` | 없음·Purge | **실행됨(표가 되살아나고 휴지통에서 지워짐)** | 앱 거절 |
| Oracle | `ALTER SYSTEM`, `ALTER PROFILE`, `PURGE RECYCLEBIN/DBA_RECYCLEBIN`, `AUDIT`, `NOAUDIT`, `FLASHBACK DATABASE` | AlterSystem·Unsupported·Purge·없음 | 쓰지 않음(판단만) | 앱 거절 |
| 모두 | `ALTER TABLE`(형식 DDL), LSM이 읽는 ALTER(`ALTER DATABASE`, `ALTER SCHEMA`, `ALTER PROCEDURE`, PostgreSQL·Oracle `ALTER INDEX`, `ALTER MATERIALIZED VIEW`) | | 앱 거절 | 같음 |

- 보내는 것(전·후 같음, 쓰지 않음): `LOCK TABLE(S)`(PostgreSQL은 자동 커밋이라 서버 오류 25P01), `SELECT … FOR UPDATE`(PostgreSQL·MariaDB·MySQL은 서버 거절
  25006/1792, Oracle·SQL Server `WITH (UPDLOCK)`는 실행), `ANALYZE`(PostgreSQL·MariaDB·MySQL·Oracle, 통계가 갱신됨), `EXPLAIN`, Oracle `EXPLAIN PLAN FOR`, `HANDLER … OPEN/READ/CLOSE`.
- 그대로인 것(전·후 같음): SELECT, 읽는 CTE, `SET NOCOUNT ON`, `SET search_path`, `SET NAMES`, `USE`, `SHOW`, `EXEC`·`EXECUTE`·`CALL`, `DO`, Oracle 블록,
  `ALTER SESSION SET`. 후 실행 뒤 앱 밖 세션에서 본 개체 상태는 처음 그대로였다(ANALYZE의 통계 시각만 바뀜).
- SQL 스크립트 작업(SQL Server 읽기 전용, `SELECT`; `ALTER USER`; `SELECT`): 전에는 셋 다 실행돼 기본 스키마가 바뀌고 작업 성공, 후에는 첫 SELECT만 보내고
  `ALTER USER`에서 거절 글로 작업 실패("Not executed (read-only connection)"), 기본 스키마 그대로.
- 시작 쿼리(SQL Server 읽기 전용, `SET NOCOUNT ON` / `ALTER USER …`, "SQL 오류 무시" 꺼짐): 전에는 주 문맥과 쿼리 창 세션에서 `ALTER USER`가 실행됐다. 후에는
  아무것도 보내지 않고 연결 실패 대화상자("'MS'에 연결하지 못했습니다." / 거절 글 / "실행하지 않은 시작 쿼리: ALTER USER …").
- 읽기 전용이 아닌 연결(SQL Server, PostgreSQL, MariaDB, Oracle): 거절 대상이 된 문장을 전·후 모두 서버로 보냈다(후의 판단은 "쓰는 문장"이지만 검사하지 않음).
- 쿼리 창(SQL Server 읽기 전용, `DISABLE TRIGGER`): 전에는 메시지 탭에 "명령이 완료되었습니다."가 나왔고, 후에는 메시지 탭에 빨간 거절 글이 나오고
  상태 줄이 "쿼리가 완료되었지만 오류가 있습니다."다.

### 확인 (앱 변경 276, 2026-12-06)

"전"은 `chromite/readonly-query-export`(`b7ef810a38`)의 빌드, "후"는 이 브랜치의 빌드. 읽기 전용 연결 다섯 개(자동 커밋)에서 앱 안 시험 에이전트가 문장마다
판단(`SQLReadOnlyCheck.isWriting`, 파서 결과 포함)을 적고 같은 문장을 쿼리 창 실행 길로 실행했다. 보낸 문장은 쿼리 관리자 기록으로, 데이터는 앱 밖 별도 세션으로 봤다.

쓰는 문장(판단 전 → 후, 쿼리 창에서 일어난 일 전 → 후):

| DB | 문장 | 파서 | 전 | 후 |
|---|---|---|---|---|
| SQL Server 2022 | `INSERT … OUTPUT … VALUES` | 없음 | 쓰지 않음, **실행·커밋(행 101)** | 쓰는 문장, 앱 거절 |
| SQL Server | `INSERT … OUTPUT … INTO tbl` | Insert | 앱 거절 | 같음 |
| SQL Server | `UPDATE … OUTPUT` | Update | 앱 거절 | 같음 |
| SQL Server | `DELETE … OUTPUT` | 없음 | **실행·커밋(id 2 지워짐)** | 앱 거절 |
| SQL Server | `MERGE … OUTPUT $action` | 없음 | **실행·커밋(행 103)** | 앱 거절 |
| SQL Server | `WITH … INSERT` / `WITH … UPDATE` | Insert/Update | 앱 거절 | 같음 |
| SQL Server | `WITH … DELETE … OUTPUT` | 없음 | **실행·커밋(id 4 지워짐)** | 앱 거절 |
| SQL Server | `WITH … MERGE` | 없음 | 보냄(서버 오류 10713: 세미콜론 없음) | 앱 거절 |
| SQL Server | `SELECT … INTO`, `TRUNCATE` | Select/Truncate | 앱 거절 | 같음 |
| SQL Server | `BULK INSERT … FROM 'file'` | 없음 | 보냄(서버 오류 4860: 파일 없음) | 앱 거절 |
| PostgreSQL 17 | 쓰는 CTE, `ON CONFLICT … RETURNING`, `TRUNCATE`, `SELECT … INTO`, `MERGE`, `WITH … INSERT` | 형식 있음 | 앱 거절 | 같음 |
| PostgreSQL | `COPY t FROM STDIN` | 없음 | 보냄, 서버 거절(25006) | 앱 거절 |
| PostgreSQL | `COMMENT ON TABLE` | Comment | 보냄, 서버 거절(25006) | 앱 거절 |
| MariaDB 11.8·MySQL 8.4 | `REPLACE INTO` | Upsert | 보냄, 서버 거절(1792) | 앱 거절 |
| MariaDB·MySQL | `ON DUPLICATE KEY UPDATE`, `TRUNCATE`, `RENAME TABLE`, `INSERT … RETURNING`, 다중 표 DELETE | 형식 있음 | 앱 거절 | 같음 |
| MariaDB·MySQL | `LOAD DATA INFILE` | 없음 | 보냄, 서버 거절(1792) | 앱 거절 |
| Oracle 26ai(1521) | `INSERT ALL … SELECT` | 없음 | **실행·커밋(행 110, 111)** | 앱 거절 |
| Oracle | `INSERT FIRST …` | 없음 | **실행·커밋(행 113)** | 앱 거절 |
| Oracle | `MERGE`, `TRUNCATE` | 형식 있음 | 앱 거절 | 같음 |
| Oracle | `COMMENT ON TABLE` | Comment | **실행(주석이 남음)** | 앱 거절 |
| Oracle | `SELECT … FOR UPDATE` | Select | 읽기, 실행 | 같음(바꾸지 않음) |

읽는 문장(전·후 모두 판단 "쓰지 않음", 쿼리 창에서 실행됨): SQL Server `SELECT id AS [output], v AS inserted`, 읽는 CTE 셋(열 목록, `OPTION (MAXRECURSION)`로
파서가 형식을 주지 못한 것 포함), 문자열 안의 `'INSERT INTO x'`, `SET NOCOUNT ON`, `USE`, `EXEC sp_help`. PostgreSQL `EXPLAIN SELECT`, `SHOW`, `SET search_path`
(파서 결과 없음), 읽는 CTE(`MATERIALIZED`, `RECURSIVE`), `SELECT 1 AS "insert"`, `COPY (SELECT …) TO STDOUT`(판단은 읽기, 드라이버가 0A000으로 못 함, 전과 같음).
MariaDB·MySQL `SHOW TABLES`, `EXPLAIN`, `SET NAMES`, `USE`, `SELECT REPLACE(…)`, 읽는 CTE. Oracle SELECT, 읽는 CTE·재귀 CTE, `ALTER SESSION SET`, `EXPLAIN PLAN FOR`.

원본이 쿼리인 내보내기(SQL Server, 저장된 작업을 연결 자신으로): `INSERT … OUTPUT`·`WITH … DELETE … OUTPUT` 작업이 앱 변경 266 뒤에도 실행·커밋됐는데, 후에는 같은 글로 실패하고
파일을 만들지 않는다. 기준 SELECT 작업은 5행을 내보낸다. 후 실행 뒤 다섯 DB의 표·행·주석은 처음 그대로이고 SQL Server·PostgreSQL에 열린 트랜잭션은 없었다.

## 시작 쿼리의 읽기 전용 거절 (2026-12-06, 앱 변경 284)

연결 설정의 시작 쿼리(Bootstrap queries, `bootstrap.initQueries`)는 문맥을 열 때마다 판단 없이 실행됐다. 읽기 전용 연결에서 SQL Server·Oracle은 시작 쿼리의
INSERT를 문맥(Main, Metadata, 쿼리 창마다의 세션)마다 실행·커밋했다(앱 변경 266의 조사, 위 "부트스트랩 초기 쿼리"). 사용자 결정(2026-12-06): 선택지 1, 연결할 때 거절.

- **시작 쿼리가 가는 길(코드 기준).** `AbstractExecutionContext.initContextBootstrap`(`model`)이 변수를 바꾼 목록을 만들고, 보내기 전에
  `validateBootstrapQueries`(H2만 재정의)를 부르고, 한 쿼리씩 `prepareStatement(SCRIPT)`로 보낸다. 서버 오류는 "SQL 오류 무시"면 경고 로그를 남기고 다음으로,
  아니면 `DBCException`을 던져 뒤 쿼리를 보내지 않는다. 이것을 부르는 곳은 `JDBCExecutionContext.connect` 하나이고, 모든 문맥이 거친다: 주 문맥
  (`JDBCRemoteInstance.initializeMainContext`), 메타데이터 문맥(`initializeMetaContext`), 격리 문맥(`openIsolatedContext`: 쿼리 창 세션, 내보내기·전송의
  새 연결), Invalidate/Reconnect(`invalidateContext`), 닫힌 세션 다시 열기(`getConnection(monitor, true)`), 다른 DB로 옮기기(`reconnectTo`).
  `connect`는 시작 쿼리의 오류를 모두 잡아 경고 로그만 남겼다. 그래서 오늘까지 시작 쿼리 오류는 "SQL 오류 무시"와 관계없이 연결을 막지 않았고 사용자에게는
  쿼리 관리자의 ERROR 줄로만 보였다. 보내기 전에 거절한 문장은 쿼리 관리자에도 남지 않으므로 같은 길로는 사용자에게 아무것도 보이지 않는다.
  그래서 거절만 이 길에서 꺼냈다(사용자가 고른 안 A).
- **고친 것(`model`, `model.jdbc` 두 번들).**
  - `model` `AbstractExecutionContext.filterBootstrapQueries(queries, ignoreErrors)`: 보내기 전에 보낼 목록을 정하는 자리(기본은 그대로). `model` 번들은
    `model.sql`의 판단기를 볼 수 없어 자리만 둔다. `validateBootstrapQueries`는 거절하고 남은 목록을 받는다.
  - `model.jdbc` `JDBCExecutionContext.filterBootstrapQueries`: 읽기 전용 연결이면 시작 쿼리마다 `SQLScriptParser.parseScript`로 문장을 나눠
    `SQLReadOnlyCheck.hasWritingStatement`로 판단한다(쿼리 창과 같은 판단, 한 시작 쿼리에 문장이 여럿일 수 있음). 쓰는 문장이 있는 시작 쿼리는 보내지 않고
    문장마다 경고 로그(`Read-only connection: bootstrap query not run: …`)를 남긴다.
    - "SQL 오류 무시"가 꺼져 있으면 `BootstrapRefusedException`(알림과 같은 글: 거절 글 + `model_connection_bootstrap_refused`, 데이터베이스 오류 없음)을 던진다.
      시작 쿼리는 하나도 보내지 않은 상태다. `connect`는 이 예외만 삼키지 않고, 열린 JDBC 연결을 롤백 없이 닫은 뒤 다시 던진다(보낸 사용자 문장이 없으므로
      끝낼 작업도 없음). 실패 글이 시작 쿼리를 적는 것은, 오래전에 연결 설정에 넣은 쿼리가 원인임을 거절 글만으로는 알 수 없기 때문이다(검토 반영).
    - 쿼리 관리자: 닫혔다고 알린 문맥(`disconnect(true)` 뒤: 닫힌 세션 다시 읽기, `reconnectTo`)이 다시 열다 거절되면, `connect`가 이미 알린 열림을
      닫힘으로 알리고 다음 연결에서 다시 열림을 알리게 한다(`disconnect(true)`와 같은 상태). 새 문맥의 열림(생성자에서 알림)은 호출한 곳이 닫는다:
      `JDBCRemoteInstance`의 주·메타데이터·격리 문맥은 모두 `DBExecUtils.tryOpenContext`로 열고, 이것이 실패한 문맥을 `close()`한다. Invalidate/Reconnect는
      원래 쿼리 관리자에 닫힘도 열림도 알리지 않으므로(`disconnect(false)`) 거절 뒤 기록은 서버 오류로 실패한 Invalidate 뒤와 같다(열림으로 남고, 다음
      Invalidate가 성공하면 그대로 이어짐).
    - 켜져 있으면 그 시작 쿼리만 빼고 나머지를 보낸다. 알림(`showWarningNotification`, 제목은 연결 이름, 글은 거절 글 + `model_connection_bootstrap_refused`
      "실행하지 않은 시작 쿼리: …" / "Bootstrap queries not run: …")은 연결마다 한 번이다(`JDBCDataSource.bootstrapRefusalShown`). 연결하면 주 문맥과
      메타데이터 문맥이 함께 열리고 쿼리 창은 나중에 열리는데, 설정은 연결할 때 복사본(`resolvedConnectionInfo`)으로 고정되어 같은 연결의 문맥은 모두 같은
      시작 쿼리를 받는다. 문맥마다 알리면 같은 글이 겹쳐 뜬다. 연결(다시 연결 포함)은 새 데이터 원본을 만드므로 다시 한 번 알리고,
      Invalidate/Reconnect와 나중의 쿼리 창은 같은 데이터 원본이라 로그만 남긴다.
  - 서버가 거절한 시작 쿼리(오류)는 전처럼 경고 로그만 남고 연결은 된다. 읽기 전용이 아닌 연결은 `filterBootstrapQueries`가 목록을 그대로 돌려준다(같은 객체).
- **판단이 보내는 것(바꾸지 않음).** 세션 설정(`SET …`, `ALTER SESSION`, `USE`)과 분류하지 못하는 문장(EXEC, CALL, 블록, 사용자 결정 2026-12-02)은 전처럼 보낸다.
- **읽기·쓰기로 바꾸는 문장.** 판단기는 이것을 쓰는 문장으로 보지 않는다(형식 UNKNOWN, 머리가 SET). 시작 쿼리에서는 아래 "읽기·쓰기로 바꾸는 시작 쿼리"
  (앱 변경 317)가 같은 흐름으로 거절한다. 아래 표 (c)의 "후"는 이 변경(284)만의 결과다.
- **연결 뒤의 커밋(`JDBCExecutionContext.connect`, 시작 쿼리 뒤 수동 커밋 모드면 `commit`).** 그대로 둔다. 거절된 쓰기는 보내지 않으므로 이 커밋이 커밋할 것은
  보낸 시작 쿼리(세션 설정, 분류하지 못한 프로시저 호출)뿐이다. 분류하지 못한 호출이 쓴 것은 전처럼 이 커밋으로 남는다(위 "분류하지 못하는 문장" 결정).
- **문맥 종류마다 사용자가 보는 것("SQL 오류 무시" 꺼짐).** 설정은 연결할 때 고정되어 같은 연결의 문맥은 같은 판단을 받으므로, 실제로는 연결(주 문맥)에서 실패하고
  다른 문맥까지 가지 않는다. 아래는 연결 뒤 설정 복사본을 시험 에이전트가 바꿔 문맥마다 확인한 것이다.
  - 주 문맥(연결, 다시 연결): 연결 대화상자의 오류 "'이름'에 연결하지 못했습니다." 다음에 "읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지
    않습니다." / "실행하지 않은 시작 쿼리: …"(`DBServiceConnections.initConnection`, 자세히·복사·확인). 연결은 끊긴 상태로 남는다(반쯤 열린 연결 없음). 다시 연결도 연결과 같은 길이다.
  - 메타데이터 문맥: 연결할 때는 주 문맥 다음에 열리므로 위와 같다. 닫힌 메타데이터 세션을 다시 열 때(`getConnection(monitor, true)`)는
    `SQLException`(원인은 거절)으로 그 읽기만 실패하고 창은 뜨지 않는다. 메타데이터 문맥은 닫힌 채로 남는다.
  - 쿼리 창 세션(격리 문맥, `openIsolatedContext`): 창을 열 때는 배경 작업이 디버그 로그만 남겨 창의 DB 표시가 `< N/A >`로 남는다. 실행하면 그 창의
    메시지 탭에 거절 글과 "실행하지 않은 시작 쿼리: …"가 빨간 줄로 나오고 상태 표시줄이 "쿼리가 완료되었지만 오류가 있습니다."가 된다. 쿼리는 보내지 않는다. 창을 열 때 배경 작업
    셋(기본값 읽기, 커밋 방식 읽기 등)이 각각 세션을 열려다 거절되지만 같은 판단이라 매번 아무것도 보내지 않는다.
  - Invalidate/Reconnect: "연결 끊김: 이름" 대화상자(연결 끊기, 다시 시도, 닫기)에 거절 글과 "실행하지 않은 시작 쿼리: …"가 붙는다. 문맥은 모두 닫힌 채로 남는다. 다시 시도는 같은 거절로
    같은 대화상자를 다시 띄울 뿐 아무것도 보내지 않고, 사용자가 누르지 않으면 다시 시도하지 않는다(30초 동안 추가 시도 없음).
  - 다른 DB로 옮기기(PostgreSQL 쿼리 창의 데이터베이스 선택): 새 데이터베이스의 주 문맥을 열 때 거절되어, 선택 상자 오류 대화상자
    (`editor_sql_change_schema_error`)에 "Error changing default database" ← 거절 글과 시작 쿼리가 나온다. 창은 원래 세션과 데이터베이스에 그대로 남고 거기서 계속 실행된다.
  - 재시도: `DBExecUtils.tryExecuteRecover`는 연결 끊김·트랜잭션 중단으로 판단한 오류만 다시 하는데, 거절은 데이터베이스 오류가 없어 일반 오류로 끝난다.
    keep-alive(`KeepAlivePingJob`, 간격을 켠 연결만)는 살아 있는 문맥을 확인하다 끊긴 것을 찾으면 Invalidate를 부르고, 실패가 5번을 넘으면 연결을 끊는다
    (`DataSourceMonitorJob.MAX_FAILED_ATTEMPTS_BEFORE_DISCONNECT`, 코드로 확인, 실행하지 않음). 어느 시도도 거절된 문장을 보내지 않는다.
- **번들.** `model`(`AbstractExecutionContext`, `ModelMessages`·`ModelResources`(+`_ko`)), `model.jdbc`(`JDBCExecutionContext`, `JDBCDataSource`).
- **영향받는 기능.** 읽기 전용 연결의 연결·다시 연결·Invalidate/Reconnect, 쿼리 창 세션 열기, 데이터 내보내기·전송의 새 연결, 닫힌 세션 다시 열기.
  읽기 전용이 아닌 연결과 시작 쿼리가 없는 연결은 바뀌지 않는다.

### 확인 (앱 변경 284, 2026-12-06)

시작 커밋 776dff6e63(#469 포함) 빌드(전)와 이 변경의 빌드(후)를 같은 시험 설정(임시 작업 공간·설정·데이터 폴더)에서 띄워 비교했다. 연결은 모두 읽기 전용,
자동 커밋. 경우마다 연결 설정의 시작 쿼리와 "SQL 오류 무시"를 바꾸고 다시 연결해 주 문맥, 메타데이터 문맥, 쿼리 창 하나를 열었다. 쓰는 곳은 시험용 표
`chr_284_b(note)`와 그 표에 한 행을 넣는 프로시저 `chr_284_p`다. 행 수는 그 경우의 note 값을 가진 행 수(문맥마다 한 행).

| 경우 | 시작 쿼리 |
|---|---|
| (a) | 세션 설정 하나(SQL Server `SET NOCOUNT ON`, PostgreSQL `SET search_path`, MariaDB `SET SESSION sql_mode`, Oracle `ALTER SESSION SET NLS_DATE_FORMAT`) |
| (b) | 세션 설정, `INSERT INTO chr_284_b …`, 세션 설정 |
| (c) | 읽기·쓰기로 바꾸는 문장, 프로시저 호출(SQL Server에는 없음) |
| (d) | 프로시저 호출(`EXEC`/`CALL`)만 |
| (e) | 파서가 형식을 주지 못하는 쓰는 문장(#469): SQL Server `INSERT … OUTPUT inserted.note …`, Oracle `INSERT ALL … SELECT 1 FROM dual` |

| DB·경우 | 전(꺼짐 / 켜짐) | 후 "SQL 오류 무시" 꺼짐 | 후 켜짐 |
|---|---|---|---|
| SQL Server (a) | 보냄, 연결됨 | 같음 | 같음 |
| SQL Server (b) | INSERT 실행·커밋, 3행 / 3행 | 아무것도 보내지 않음, 연결 실패 대화상자, 0행 | SET 둘만 보냄, 알림 한 번, 0행 |
| SQL Server (d) | 3행 / 3행 | 3행(분류하지 못하는 호출, 그대로) | 3행 |
| SQL Server (e) | 3행 / 3행 | 연결 실패 대화상자, 0행 | 보낼 것 없음, 알림 한 번, 0행 |
| PostgreSQL (b) | INSERT가 서버 오류(25006), 꺼짐이면 뒤 SET 안 보냄 / 켜짐이면 보냄, 0행 | 연결 실패 대화상자, 아무것도 보내지 않음 | SET 둘 보냄, 알림 한 번 |
| PostgreSQL (c) | 3행 / 3행 | 3행(이 변경 밖) | 3행 |
| PostgreSQL (d) | 서버 오류, 0행 | 같음 | 같음 |
| MariaDB (b) | INSERT가 서버 오류(1792), 0행 | 연결 실패 대화상자 | SET 둘 보냄, 알림 한 번 |
| MariaDB (c) | 3행 / 3행 | 3행(이 변경 밖) | 3행 |
| MariaDB (d) | 서버 오류, 0행 | 같음 | 같음 |
| Oracle (b) | 3행 / 3행 | 연결 실패 대화상자, 0행 | ALTER SESSION 둘 보냄, 알림 한 번, 0행 |
| Oracle (c) | 3행 / 3행 | 3행(이 변경 밖) | 3행 |
| Oracle (d) | 3행 / 3행 | 3행 | 3행 |
| Oracle (e) | 3행 / 3행 | 연결 실패 대화상자, 0행 | 보낼 것 없음, 알림 한 번, 0행 |

- 전에는 어느 경우에도 대화상자나 알림이 없었다. 후의 연결 실패 대화상자는 "연결" 제목에 "'이름'에 연결하지 못했습니다." / "읽기 전용 연결이라
  데이터나 개체를 바꾸는 문장은 실행하지 않습니다." / "실행하지 않은 시작 쿼리: …"이고(아래 "검토 반영" 뒤의 글), 실패 뒤 시작 쿼리를 고치고 다시 연결하면 정상으로 열린다. 켜짐의 알림은 "읽기 전용 연결이라 … 실행하지
  않습니다." 다음 줄에 "실행하지 않은 시작 쿼리: …"이고, 경고 로그는 문맥마다(세 줄) 남지만 알림은 연결마다 한 번 떴다.
- 문맥 종류(SQL Server, 연결 뒤 설정 복사본에 `INSERT`를 넣고 "SQL 오류 무시" 꺼짐): 전에는 나중에 연 쿼리 창 1행, 메타데이터 세션 다시 열기 1행,
  Invalidate 5행(문맥 다섯)이 써지고 아무것도 보이지 않았다. 후에는 0행이고 사용자가 보는 것은 위 "문맥 종류마다 사용자가 보는 것"과 같다(쿼리 창 실행의
  메시지 탭, "연결 끊김" 대화상자와 다시 시도, 메타데이터 다시 열기의 `SQLException`). PostgreSQL 쿼리 창의 데이터베이스 옮기기도 거절되고 창은 원래
  데이터베이스에 남았다.
- 읽기 전용이 아닌 연결(PostgreSQL, (b)와 같은 시작 쿼리, 꺼짐·켜짐): 전과 후의 쿼리 관리자 기록(문맥, 문장, 결과 65줄)이 쿼리 창 번호를 빼고 같고,
  각각 3행이 써졌다.
- 끝난 뒤 열린 트랜잭션은 SQL Server·PostgreSQL 모두 0. 시험 표·프로시저·데이터베이스는 지우고 카탈로그에서 없음을 확인했다.

검토 반영(2026-12-06, 같은 시험 설정, SQL Server, "SQL 오류 무시" 꺼짐, 시작 쿼리 `SET NOCOUNT ON` / `INSERT INTO chr_284.dbo.chr_284_b …` / `SET LOCK_TIMEOUT 1000`):

- 실패 글이 거절한 시작 쿼리를 적는다. 연결 대화상자: "'MS'에 연결하지 못했습니다." / "읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다." /
  "실행하지 않은 시작 쿼리: INSERT INTO chr_284.dbo.chr_284_b (note) VALUES ('r-off')". 쿼리 창 실행의 메시지 탭과 "연결 끊김: MS" 대화상자에도 같은 두 줄이
  나온다. "SQL 오류 무시" 켜짐의 알림은 전과 같은 글이고 한 번 떴다. 시험 표에 쓰인 행은 없고 열린 트랜잭션은 0.
- 쿼리 관리자(쿼리 관리자의 문맥 기록, 세션·열린 트랜잭션 목록이 읽는 것):

  | 경우 | 고치기 전 | 고친 뒤 |
  |---|---|---|
  | 닫힌 쿼리 창 세션을 다시 열다 거절(`close()` 뒤 `getConnection(monitor, true)`) | 기록이 열림으로 남음(세션 없음, 문맥 목록에도 없음). 시작 쿼리를 고친 뒤 다시 열기에 성공해도 새 열림을 알리지 않고 거절된 시도의 여는 시각이 남음 | 거절 뒤 기록은 닫힘(지워짐). 다시 열기에 성공하면 새 열림과 새 여는 시각을 알림 |
  | 새 쿼리 창 세션이 거절(`openIsolatedContext`) | 기록 없음(`tryOpenContext`가 닫음) | 같음 |
  | Invalidate가 거절 | 세 문맥 기록 모두 열림으로 남음(서버 오류로 실패한 Invalidate와 같음). 시작 쿼리를 고친 뒤 Invalidate가 성공하면 같은 기록으로 이어짐 | 같음(바꾸지 않음) |


## 사용자가 쓴 SQL을 보내는 다른 길 (2026-12-11, 앱 변경 277)

앱 변경 234의 "SQL을 실행하는 다른 길" 표 뒤에 남은 세 길: 사용자가 쓴 SQL 글을 읽기 전용 연결에 판단 없이 보냈다.
SQL Server는 연결의 읽기 전용 설정을 무시하고(드라이버가 `setReadOnly`를 받기만 함), Oracle은 자동 커밋 연결의 DML·DDL을 막지 않는다.
그래서 세 길 모두 SQL Server·Oracle에서 쓰는 글이 실행·커밋됐다. PostgreSQL·MariaDB·MySQL은 서버가 거절했다(25006·1792).

- **원인.** 읽기 전용 판단(`SQLReadOnlyCheck`)은 쿼리 창, 예약 실행, 작업, 쿼리 원본 데이터(`SQLQueryDataContainer`), 시작 쿼리에만 있었다.
  아래 세 길은 사용자가 쓴 글을 `prepareStatement`로 바로 보낸다.
- **고친 것.** 세 길 모두 보내기 전에 같은 판단(`hasWritingStatement`, 글을 스크립트로 나눠 문장마다)을 묻고 같은 거절 글
  (`SQLReadOnlyCheck.getRefusedMessage()`, "읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다.")을 그 길이 오류를 보이던 자리에 보인다.
  새 대화상자나 새 문구는 없다. 읽기 글과 읽기 전용이 아닌 연결은 전과 같다. 판단은 연결이 읽기 전용일 때만 한다.

| 길 | 사용자가 쓴 글 | 고친 곳 | 거절이 보이는 곳 |
|---|---|---|---|
| Query Library 매개 변수의 조회 쿼리(LOOKUP) | 쿼리 파일의 매개 변수 설정 | `QueryParameterForm`(ui.swing, `SqlExecutionSafety.checkReadOnly`) | 대화상자의 오류 줄과 목록 칸의 도구 설명 "값을 읽지 못했습니다: 읽기 전용 연결이라…" |
| 대시보드 사용자 정의 차트 | 작업 공간 설정의 `dashboards.xml` | `DashboardSampler.checkReadOnly`(model.admin, 새로 고칠 때마다 같은 글이라 판단을 글마다 기억) | 그 차트의 "이 차트를 읽지 못했습니다. 읽기 전용 연결이라…" |
| 테이블 데이터의 필터 조건(저장한 필터·최근 필터, FK 이동·참조 패널로 연 테이블) | 연결 설정의 `chromite.savedFilters`(가져오거나 고칠 수 있음) | `JDBCTable.checkReadOnly`(model.jdbc, `readData`·`countData`, 필터가 있을 때만) | 결과 표 상태 줄 "읽기 실패: 읽기 전용 연결이라…", 행 수 세기 오류 |

부르는 곳이 없던 `DBUtils.countDataFromQuery`(쿼리 글을 판단 없이 보내는 행 수 세기)는 지웠다.

### 조사한 길 (코드 기준, 2026-12-11)

| 길 | 판정 | 근거 |
|---|---|---|
| 쿼리 창 F5·`@include`, Query Library 예약 실행, SQL 도구·스크립트 작업, 쿼리 원본 내보내기, 시작 쿼리 | 확인됨(이미 판단) | 위 앱 변경 213·226·234·266·284 |
| 쿼리 결과의 필터·값 목록(`SQLQueryColumnValues`)·쿼리 결과 내보내기 | 확인됨 | `SQLQueryDataContainer.readData`가 판단 |
| Chromite Agent의 SQL 도구 | 확인됨(바꾸지 않음) | 쓰는 도구 `READ_ONLY`, 읽기 도구는 분류기 + 읽기 전용 트랜잭션 |
| 그리드 편집, 개체 탐색기·디자이너, 유지 관리, 가져오기, 네이티브 도구 | 확인됨 | 각자의 읽기 전용 검사(위 표) |
| 예상 실행 계획 | 닿지 않음 | 문장을 실행하지 않음. 실제 계획은 F5 길(확인됨) |
| 데이터 검색(DataSearch) | 닿지 않음 | 찾는 값은 매개 변수(`?`)로 묶임 |
| FK 값 고르기(`JDBCTable` 사전 읽기) | 닿지 않음 | 그리드 편집에서만 열리고, 읽기 전용 연결에서는 편집이 꺼짐 |
| Generic 드라이버의 활성 DB 질의(`query-get/set-active-db`) | 닿지 않음 | 드라이버 정의 값이며 다섯 DB에서 쓰지 않음 |
| 대시보드 맵 질의(`DBDashboardMapQuery`) | 닿지 않음 | 플러그인 정의(`plugin.xml`)에만 있어 사용자가 쓸 수 없음 |
| PostgreSQL `SELECT f()` | 바꾸지 않음 | 사용자 결정 2026-12-02(위 앱 변경 213) |
| Query Library 조회 쿼리, 대시보드 사용자 차트, 테이블 필터 조건 | 없었음 → 이 변경 | 위 표 |

### 남은 것

- 문장 구분자 없는 T-SQL(`… WHERE id = 1 INSERT INTO …`)은 이 변경 때 공유 판단이 문장 하나(형식 UNKNOWN)로 보아 거절하지 않았다. 앱 변경 320에서
  판단을 고쳐 필터 조건·쿼리 창 모두 거절한다(아래 "구분자 없이 이어 쓴 T-SQL 문장").

### 확인 (2026-12-11)

"전"은 `origin/command` `e1abb0abff`의 빌드, "후"는 이 브랜치의 빌드. 앱 안 시험 에이전트가 연결 다섯 개(MS·ORA·PG·MA는 "읽기 전용 연결", MSW는
같은 SQL Server의 읽기 전용이 아닌 연결, 모두 자동 커밋)에서 화면과 같은 길을 불렀다: `QueryParameterDialog.open`(LOOKUP 매개 변수 하나),
`dashboards.xml`에 사용자 정의 차트를 쓰고 작업 모니터의 개요 탭을 10초 열기, 결과에서 FK로 테이블을 연 뒤 저장한 필터를 적용하고 행 수 세기.
쓰인 행은 앱 밖의 별도 연결로 `chr_277_w`를 세어 확인했다(Oracle은 1521만).

| 경우 | SQL Server 전 → 후 | Oracle 전 → 후 | PostgreSQL·MariaDB 전 → 후 |
|---|---|---|---|
| 조회 쿼리 `INSERT` | **실행·커밋** → 거절, 행 없음 | **실행·커밋** → 거절 | 서버 거절 → 앱 거절 |
| 조회 쿼리 `INSERT … OUTPUT`, `SELECT …; INSERT …` | **실행·커밋(값 1개·2개)** → 거절 | - | - |
| 조회 쿼리 `CREATE TABLE … AS SELECT` | - | **표가 생김** → 거절, 표 없음 | - |
| 차트 질의 `INSERT` | **10초에 6행** → 차트 오류로 거절, 행 없음 | **6행** → 거절 | 서버 거절 → 앱 거절 |
| 필터 `= 1; INSERT …`(읽기·행 수) | **읽기와 셀 때 실행(2행)** → 읽기 실패로 거절, 행 없음 | ORA-03405 → 앱 거절 | 서버 거절(25006)·구문 오류(1064) → 앱 거절 |
| `countData`에 같은 필터(직접) | - → 거절 | - → 거절 | - |
| 읽기 조회·읽기 차트·`= 1` 필터 | 그대로 | 그대로 | 그대로 |
| MSW(읽기 전용 아님) | 실행 → 실행(그대로) | - | - |

모든 실행 뒤 SQL Server·PostgreSQL에 열린 트랜잭션은 0.

## 구분자 없이 이어 쓴 T-SQL 문장 (2026-12-12, 앱 변경 320)

T-SQL은 문장 사이에 구분자가 없어도 된다. 그래서 `SELECT 1 INSERT INTO t …`(쿼리 창)나 테이블 필터 `= 1 INSERT INTO t …`는 스크립트 요소 하나가 되고,
읽기 전용 판단이 첫 문장만 보아 보냈다. SQL Server는 연결의 읽기 전용 설정을 따르지 않으므로 INSERT가 실행·커밋됐다.

- **근본 원인.** 판단(`SQLReadOnlyCheck.isWriting`)은 요소 하나를 문장 하나로 본다. JSQLParser 5.3은 구분자 없이 이어 쓴 글 대부분에 문장도 오류도 없이
  null을 돌려주고(형식 UNKNOWN), 머리 말 판단(`isUntypedWriting` → `isWritingHead`)은 첫 문장의 머리만 본다. `SELECT 1 DELETE FROM t WHERE …`는 파서가
  `DELETE`를 별칭으로 읽어 형식 SELECT(`PlainSelect`)를 주므로 머리 말 판단도 타지 않는다. 두 경우 모두 같은 결함이라 함께 고쳤다.
- **고친 것(`model.sql` `SQLReadOnlyCheck` 하나).** `isWriting`에 `hasWritingNextStatement`를 더했다. T-SQL 방언에서는 파서가 준 형식과 상관없이
  글 전체를 처음부터 훑어, 괄호 밖에서 첫 문장 뒤에 나온 낱말이 바꾸는 문장의 머리이면 그 자리부터 기존 머리 말 판단(`isWritingHead`, 권한 문은
  `startsWithPermissionWord`)으로 본다. 문자열, 따옴표·대괄호 이름, 주석은 건너뛴다.
  - 다음 문장의 머리로 보는 낱말: INSERT, UPDATE, DELETE, MERGE, TRUNCATE, CREATE, DROP, ALTER, BULK, SET, DISABLE, ENABLE, GRANT, REVOKE, DENY
    (아래 서버 명령 낱말도).
    DISABLE·ENABLE 밖은 모두 T-SQL 예약어라 따옴표 없는 이름이나 별칭이 될 수 없다. 그래서 첫 문장 뒤 괄호 밖에 나오면 다음 문장의 머리다.
    DISABLE·ENABLE은 예약어 TRIGGER가 뒤따를 때만(머리 말 판단의 두 낱말 규칙) 거절된다. SET은 IDENTITY_INSERT만 거절된다(다른 SET은 그대로).
  - 머리가 아닌 자리: 바로 뒤에 `(`가 오는 낱말(함수 `UPDATE(col)`, `REPLACE(…)`), FOR 바로 뒤(`FOR UPDATE`), MERGE JOIN 힌트(`INNER MERGE JOIN`,
    `OPTION (MERGE JOIN)`은 괄호 안), 점으로 이어진 이름의 한 부분(`k.update`).
  - **T-SQL만.** 방언이 배치 구분자(GO)를 선언하면 T-SQL로 본다(`SQLDialect.getBatchDelimiters()`). SQL Server(Azure 포함)와 Sybase 방언만 선언한다.
    드라이버 ID를 쓰지 않았다. 구문 관리자의 배치 구분자는 "네이티브 구분자 무시" 설정으로 비므로 쓰지 않았다(설정은 편집기가 나누는 방식만 바꾸고
    서버가 실행하는 것은 바꾸지 않는다). PostgreSQL·MySQL·MariaDB·Oracle 방언은 배치 구분자를 선언하지 않으므로 판단이 바뀌지 않는다.
  - **블록과 조건.** 이 변경 때는 괄호 밖에서 `BEGIN`(뒤가 TRAN·TRANSACTION·DISTRIBUTED가 아닐 때), `IF`, `WHILE`을 만나면 훑기를 멈춰
    블록·조건 안과 뒤의 문장을 판단하지 않았다(사용자 결정 2026-12-02, 아래 표). 2026-12-12 결정으로 멈추지 않는다(아래 "T-SQL 블록과 조건 안의 문장").
  - 예약어인 서버 명령 BACKUP, RESTORE, RECONFIGURE, SHUTDOWN, KILL, CHECKPOINT, DBCC, WRITETEXT, UPDATETEXT, ADD도 다음 문장의 머리로 본다
    (아래 "DBCC와 서버 명령"). 따로 쓴 문장과 같은 판단이라 읽는 DBCC·`RESTORE HEADERONLY`·`UPDATE STATISTICS`는 이어 써도 보낸다.
- **쓰는 곳.** 판단은 `SQLReadOnlyCheck.hasWritingStatement` 하나이고 쿼리 창(`SqlExecutionSafety.checkReadOnly`: F5, `@include`, Query Library 예약 실행,
  매개 변수 대화상자), SQL 스크립트 작업(`SQLScriptProcessor`), 원본이 쿼리인 내보내기(`SQLQueryDataContainer`), 시작 쿼리(`JDBCExecutionContext`),
  테이블 필터 읽기·행 수 세기(`JDBCTable`), 조회 쿼리, 대시보드 차트(`DashboardSampler`)가 모두 부른다. 그래서 모두 같이 바뀐다.

### 확인 (2026-12-12)

"전"은 `origin/command` `9e065f954d`와 같은 트리의 빌드, "후"는 이 변경의 빌드. 같은 시험 설정(임시 작업 공간·설정·데이터 폴더)에서 SQL Server 2022
읽기 전용 연결(자동 커밋)의 시험용 데이터베이스에, 앱 안 시험 에이전트가 글마다 판단(파서 결과 포함)을 적고 쿼리 창 실행 길로 실행했다.
보낸 문장은 쿼리 관리자 기록으로, 행·개체 수는 앱 밖 별도 세션으로 봤다. 전 실행 뒤마다 데이터를 처음 상태로 되돌렸다.

| 글(SQL Server 읽기 전용, 쿼리 창) | 파서 | 전 | 후 |
|---|---|---|---|
| `SELECT 1 INSERT INTO w …`, 줄바꿈·주석 사이 같은 글, `SELECT id FROM t INSERT …`, `SELECT v FROM t WHERE id = 1 INSERT …` | 없음 | **실행·커밋(행이 들어감)** | 앱 거절, 보낸 것 없음 |
| `SELECT 1 SELECT 2 DELETE FROM d …` | 없음 | **실행(행 지워짐)** | 앱 거절 |
| `SELECT 1 DELETE FROM d WHERE id = 2` | **SELECT**(PlainSelect) | **실행(행 지워짐)** | 앱 거절 |
| `SELECT id FROM t UPDATE t SET …` | 없음 | **실행(값이 바뀜)** | 앱 거절 |
| `DECLARE @x int SET @x = 1 INSERT …`, `USE db INSERT …`, `EXEC p INSERT …`, `WAITFOR DELAY … INSERT …`, `BEGIN TRAN INSERT … COMMIT` | 없음 | **실행·커밋** | 앱 거절 |
| `SET NOCOUNT ON TRUNCATE TABLE x`, `PRINT 'x' DROP TABLE y` | 없음 | **실행(행이 비고 표가 지워짐)** | 앱 거절 |
| `SELECT 1 CREATE TABLE …`, `SELECT 1 ALTER TABLE … ADD …`, `SELECT 1 GRANT …`, `SELECT 1 SET IDENTITY_INSERT … ON`, `SELECT 1 UPDATE STATISTICS …` | 없음 | **실행(표·열·권한·설정이 바뀜)** | 앱 거절 |
| `SELECT 1 DISABLE TRIGGER …`, `SELECT 1 MERGE …` | 없음 | 보냄, 서버 오류(156, 10713) | 앱 거절 |
| `SELECT 1 BULK INSERT`, `DENY`, `REVOKE`, `ENABLE TRIGGER`, `DROP INDEX`, `TRUNCATE TABLE`, `BEGIN DISTRIBUTED TRANSACTION INSERT` | 없음 | 쓰는 문장 아님(판단만) | 쓰는 문장 |

- 테이블 필터(외래 키로 연 시험 표, 읽기 전용): `= 1 INSERT INTO w …`로 읽기·행 수 세기를 하면 전에는 둘 다 실행돼 행이 두 번 들어갔고, 후에는
  데이터 창 아래에 "읽기 실패: 읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다."가 나오고 보낸 것이 없다. 직접 행 수 세기
  (`id = 1 INSERT …`, `id = 1 SELECT 2 DELETE …`)도 전에는 실행, 후에는 같은 글로 실패.
- SQL 스크립트 작업(`SELECT 1 INSERT …` / `SELECT 2`): 전에는 실행돼 행이 들어가고 작업 성공, 후에는 "Not executed (read-only connection)"로 작업 실패, 행 없음.
- 시작 쿼리(`SET NOCOUNT ON` / `SELECT 1 INSERT …`, "SQL 오류 무시" 꺼짐): 전에는 문맥마다 실행돼 행 다섯 개가 들어갔고, 후에는 아무것도 보내지 않고 연결 실패.
- 그대로인 것(전·후 모두 보냄, 판단 "쓰지 않음"): `INNER MERGE JOIN`, `LEFT OUTER MERGE JOIN`, `OPTION (MERGE JOIN)`, `WITH (UPDLOCK)`, `WITH (NOLOCK) SELECT 2`,
  `DECLARE c CURSOR … FOR UPDATE [OF v]`, 커서 열고 닫기, `SELECT REPLACE(…)`, `SELECT UPDATE(v)`, `[delete]`·`insert_date`·`AS [update]`·`"insert"` 같은 이름,
  `k.update`, 문자열·주석·괄호 안의 낱말, `FOR XML`/`FOR JSON`, `SET NOCOUNT/LOCK_TIMEOUT/TRANSACTION ISOLATION LEVEL … SELECT`, `SET SHOWPLAN_ALL OFF SELECT`,
  `DECLARE @update int = 1 SELECT`, `EXEC p SELECT`, `EXEC('SELECT …')`, `USE db SELECT`, `WAITFOR … SELECT`, `PRINT … SELECT`, `OPTION (MAXRECURSION n)`의 읽는 CTE,
  `OPTION (RECOMPILE)`, `HAS_PERMS_BY_NAME(…, 'UPDATE')`. 앱 변경 276·279의 SQL Server 판단(형식 문장, ALTER, DBCC 등 59개)은 위 표의 구분자 없는 글 일곱 개만 바뀌었다.
- 읽기 전용이 아닌 SQL Server 연결: 같은 쓰는 글을 전·후 모두 보냈고 행 수가 같았다.
- PostgreSQL 17, MariaDB 11.8, Oracle 26ai(1521) 읽기 전용: 앱 변경 279의 판단 96개가 전·후 같고, SELECT 한 개는 전·후 모두 실행됐다.

블록·조건·동적 SQL 안의 쓰기(SQL Server 읽기 전용, 사용자 결정 2026-12-02로 보냄, 전·후 같음; 동적 SQL 밖의 줄은 2026-12-12부터 거절,
아래 "T-SQL 블록과 조건 안의 문장"):

| 글 | 파서 | 판단 | 서버에서 일어난 일 |
|---|---|---|---|
| `BEGIN INSERT … END` | 없음 | 쓰지 않음 | 실행·커밋 |
| `BEGIN TRY INSERT … END TRY BEGIN CATCH … END CATCH` | 없음 | 쓰지 않음 | 실행·커밋 |
| `IF 1 = 1 INSERT …` | IfElseStatement | 쓰지 않음 | 실행·커밋 |
| `WHILE 1 = 1 BEGIN INSERT … BREAK END` | 없음 | 쓰지 않음 | 실행·커밋 |
| `EXEC('INSERT …')`, `EXEC sp_executesql N'INSERT …'` | 없음·Execute | 쓰지 않음 | 실행·커밋 |
| `SELECT 1 IF 1 = 1 INSERT …`, `IF 1 = 1 SELECT 1 INSERT …`, `SELECT 1 BEGIN INSERT … END` | 없음·IfElseStatement | 쓰지 않음(블록에서 훑기를 멈춤) | 실행·커밋 |

## 읽기·쓰기로 바꾸는 시작 쿼리 (2026-12-12, 앱 변경 317)

앱 변경 284 뒤에도 읽기 전용 연결의 시작 쿼리에 세션(또는 그 트랜잭션)을 읽기·쓰기로 바꾸는 문장을 두면 그대로 보냈다. PostgreSQL·MariaDB·MySQL은
드라이버가 세션을 읽기 전용으로 두므로 그 뒤의 프로시저 호출은 서버가 막았는데, 이 문장이 그것을 풀어 연결의 모든 문맥(주, 메타데이터, 쿼리 창마다의 세션)이
읽기·쓰기가 되고 프로시저 호출이 문맥마다 썼다. 시작 쿼리에서 막는다(사용자 결정 2026-12-11). 쿼리 창과 다른 경로도 막는다(앱 변경 326, 아래
"읽기·쓰기 전환을 모든 경로에서 거절").

- **서버가 읽기 전용을 지키는가(관찰).** 연결의 읽기 전용은 `JDBCDataSource.openConnection`의 `setReadOnly(true)`다.
  - PostgreSQL: pgjdbc가 세션의 `default_transaction_read_only`를 on으로 두고(연결 속성 `readOnly=true`, `readOnlyMode=always`, `PostgreDataSource`)
    서버가 쓰기를 거절한다(25006). pgjdbc의 `isReadOnly()`는 서버 값이 off가 된 뒤에도 true를 돌려준다.
  - MariaDB·MySQL: 드라이버가 `SET SESSION TRANSACTION READ ONLY`를 보내 서버가 거절한다(1792). MySQL Connector/J는 세션이 바뀐 뒤 `isReadOnly()`가 false다.
  - SQL Server, Oracle: 드라이버가 세션에 아무것도 걸지 않아 서버가 쓰기를 막지 않는다(앱 변경 284에서 INSERT와 프로시저 호출이 썼다). 풀 것이 없다.
- **바꾸는 형식(관찰, 읽기 전용·자동 커밋 연결, 문장 뒤 프로시저 호출이 썼는지).**
  - PostgreSQL 17: `SET [SESSION] CHARACTERISTICS AS TRANSACTION [ISOLATION LEVEL …,] READ WRITE`, `SET [SESSION] default_transaction_read_only = off | TO false | = DEFAULT`,
    `RESET default_transaction_read_only`, `RESET ALL`, `DISCARD ALL`, `SELECT set_config('default_transaction_read_only', 'off', false)`,
    `BEGIN READ WRITE`·`START TRANSACTION … READ WRITE`(그 트랜잭션 안). 자동 커밋에서는 `SET transaction_read_only = off`, `SET TRANSACTION READ WRITE`,
    `SET LOCAL …`은 다음 문장에 남지 않았다. 이 셋은 열린 트랜잭션 하나를 바꾸는 문장이라(수동 커밋에서는 시험하지 않음) 같이 거절한다.
    수동 커밋 연결에서는 pgjdbc가 트랜잭션마다 읽기 전용으로 시작해 `SET SESSION CHARACTERISTICS … READ WRITE` 뒤에도 주 문맥과 쿼리 창은 읽기 전용이었고,
    자동 커밋인 메타데이터 문맥만 풀려 프로시저 호출이 한 행을 썼다.
  - MariaDB 11.8: `SET [SESSION] TRANSACTION [ISOLATION LEVEL …,] READ WRITE`, `SET TRANSACTION READ WRITE`(다음 트랜잭션만), `SET [SESSION] transaction_read_only = 0 | OFF | DEFAULT`,
    `SET @@[session.]transaction_read_only = …`, `SET SESSION tx_read_only = 0`(옛 이름), 여러 변수를 한 SET에 적은 것, `START TRANSACTION READ WRITE`,
    `SET STATEMENT transaction_read_only = 0 FOR <문장>`(그 문장만).
  - MySQL 8.4: MariaDB와 같다. `tx_read_only`는 없는 변수(1193), `SET STATEMENT`는 시험하지 않았다.
  - Oracle: `SET TRANSACTION READ WRITE`. 세션이 읽기 전용이 아니어서 이것으로 바뀌는 것은 없지만 읽기 전용 연결에 둘 이유가 없는 문장이라 같이 거절한다.
  - SQL Server: 해당 문장 없음.
- **고친 것(`model.sql`, `model.jdbc`).**
  - `SQLReadOnlyCheck.hasReadWriteSwitch`: 문장마다(접두어 뒤) 머리말과 낱말을 본다. 머리가 SET·START·BEGIN이고 `READ WRITE`가 있으면, 머리가 SET이고
    `default_transaction_read_only`·`transaction_read_only`·`tx_read_only`(앞의 `@@` 무시)에 on·true·yes·1이 아닌 값을 주면(`=`, `:=`, `TO`),
    `RESET ALL`·`RESET <그 변수>`·`DISCARD ALL`, `set_config('<그 변수>', <on이 아닌 값>, …)`이면 바꾸는 문장이다. 문자열과 주석 안의 낱말은 보지 않는다.
    `SET GLOBAL …`도 거절된다(서버 설정이라 원래 쓸 일이 없음).
  - `isWriting`에 넣지 않았다. 바꾸는 문장은 그 자체로 데이터를 바꾸지 않아 거절 글이 달라야 한다. 다른 경로도 거절하는 것은
    `SQLReadOnlyCheck.getRefusal`이 두 판단을 함께 묻기 때문이다(앱 변경 326).
  - `JDBCExecutionContext.filterBootstrapQueries`: 읽기 전용 연결이면 시작 쿼리마다 한 번 나눠 쓰는 문장이 있는지, 없으면 바꾸는 문장이 있는지 본다.
    거절 흐름("SQL 오류 무시" 꺼짐 → 연결 실패, 켜짐 → 그 시작 쿼리만 빼고 연결마다 한 번 알림)은 앱 변경 284와 같다. 글만 다르다:
    "읽기 전용 연결이라 세션을 읽기·쓰기로 바꾸는 문장은 실행하지 않습니다." / "Read-only connection: statements that switch the session to read-write are not run."
    (`ModelSQLMessages.model_sql_exec_read_only_switch_refused`). 두 종류를 함께 거절하면 두 글을 모두 적는다.
  - 읽기 전용이 아닌 연결은 바뀌지 않는다. 읽기 전용으로 바꾸는 문장(`READ ONLY`, `= on`)과 다른 SET·RESET·DISCARD는 전처럼 보낸다.
- **실행 주석.** MariaDB·MySQL의 실행 주석 안의 바꾸는 문장(`/*!50605 SET SESSION TRANSACTION READ WRITE */`)도 거절한다(앱 변경 327, 아래
  "MariaDB·MySQL 실행 주석과 SET STATEMENT"). Oracle 블록 안의 `SET TRANSACTION READ WRITE`(`BEGIN … END;`)는 `BEGIN` 머리 때문에 바꾸는 문장으로 잡힌다.

### 확인 (앱 변경 317, 2026-12-12)

시작 커밋 a02c8cc37d 빌드(전)와 이 변경의 빌드(후)를 같은 시험 설정에서 비교했다. 연결은 읽기 전용·자동 커밋(PostgreSQL은 수동 커밋 연결 하나 더),
읽기·쓰기 연결(PostgreSQL, MySQL) 하나씩. 경우마다 시작 쿼리와 "SQL 오류 무시"를 바꾸고 다시 연결해 주 문맥, 메타데이터 문맥, 쿼리 창 둘(MySQL 셋)을 열었다.
쓰는 곳은 시험용 표 `chr_317_b(note)`와 그 표에 한 행을 넣는 프로시저 `chr_317_p`. 행 수는 그 경우의 note 값을 가진 행 수(문맥마다 한 행).

| DB·시작 쿼리(뒤에 프로시저 호출) | 전(꺼짐 / 켜짐) | 후 "SQL 오류 무시" 꺼짐 | 후 켜짐 |
|---|---|---|---|
| PostgreSQL `SET SESSION CHARACTERISTICS AS TRANSACTION READ WRITE`, `SET default_transaction_read_only = off`, `RESET ALL`, `SELECT set_config('default_transaction_read_only', 'off', false)` | 문맥마다 풀림(서버 값 off), 4행 / 4행 | 연결 실패 대화상자, 아무것도 보내지 않음, 0행 | 바꾸는 문장만 빼고 보냄, 알림 한 번, 호출은 서버 오류(25006), 세션 on, 0행 |
| MariaDB `SET SESSION TRANSACTION READ WRITE`, `SET @@session.transaction_read_only = OFF` | 풀림(0), 4행 / 4행 | 연결 실패 대화상자, 0행 | 알림 한 번, 호출은 서버 오류(1792), 세션 1, 0행 |
| MariaDB `SET TRANSACTION READ WRITE`, `SET STATEMENT transaction_read_only = 0 FOR CALL …` | 세션은 1 그대로, 호출이 문맥마다 씀, 4행 / 4행 | 연결 실패 대화상자, 0행 | 알림 한 번(뒤의 것은 보낼 것 없음), 0행 |
| MySQL `SET SESSION TRANSACTION READ WRITE`, `SET @@session.transaction_read_only = OFF`, `SET TRANSACTION READ WRITE` | 풀림(앞의 둘, `isReadOnly()`도 false), 5행 / 5행 | 연결 실패 대화상자, 0행 | 알림 한 번, 호출은 서버 오류(1792), 세션 1, 0행 |
| PostgreSQL 수동 커밋 `SET SESSION CHARACTERISTICS … READ WRITE` | 메타데이터 문맥만 풀림, 1행 / 1행 | 연결 실패 대화상자, 0행 | 알림 한 번, 0행 |
| Oracle `SET TRANSACTION READ WRITE` | 3행 / 3행 | 연결 실패 대화상자, 0행 | 그것만 빼고 보냄, 알림 한 번, 호출은 그대로 씀, 3행 |
| Oracle `ALTER SESSION SET NLS_DATE_FORMAT`(대조) | 3행 / 3행 | 같음 | 같음 |
| SQL Server `SET NOCOUNT ON`(대조) | 3행 / 3행 | 같음 | 같음 |
| 읽기·쓰기 연결 PostgreSQL·MySQL, 같은 바꾸는 문장 | 3행 / 3행 | 같음(보냄) | 같음 |

- 앱 변경 284의 경우는 그대로다: 세션 설정 하나는 보내고, `INSERT`가 있는 시작 쿼리는 "데이터나 개체를 바꾸는 문장" 글로 거절되고, 프로시저 호출만 있는
  시작 쿼리는 보내 서버가 거절했다(PostgreSQL, MariaDB, MySQL).
- 연결 실패 대화상자는 "연결" 제목에 "'이름'에 연결하지 못했습니다." / "읽기 전용 연결이라 세션을 읽기·쓰기로 바꾸는 문장은 실행하지 않습니다." /
  "실행하지 않은 시작 쿼리: …"이고, 켜짐의 알림은 연결 이름 제목에 같은 두 줄이다.
- 판단 확인(후 빌드, 실행하지 않고 판단만): 위 "바꾸는 형식"은 다섯 DB에서 모두 바꾸는 문장으로, `READ ONLY`·`= on`·`TO 'on'`, 다른 변수의 SET·`set_config`,
  `SET @transaction_read_only`(사용자 변수), `SELECT 'READ WRITE'`, `BEGIN`, `START TRANSACTION [READ ONLY]`, `RESET search_path`, `DISCARD PLANS`, `USE`,
  SQL Server의 SET 넷은 바꾸지 않는 문장으로 나왔다. 실행 주석 형식만 놓쳤다(앱 변경 327에서 고침, 아래 "MariaDB·MySQL 실행 주석과 SET STATEMENT").
- 끝난 뒤 열린 트랜잭션은 SQL Server·PostgreSQL·MariaDB·MySQL 모두 0. 시험 표·프로시저·데이터베이스·사용자는 지우고 카탈로그에서 없음을 확인했다.

## MariaDB·MySQL 실행 주석과 SET STATEMENT (2026-12-12, 앱 변경 327)

MariaDB·MySQL은 `/*! … */`(뒤에 버전 번호가 붙을 수 있음)의 내용을 문장으로 실행하고, MariaDB는 `/*M! … */`도 실행한다. 덤프 파일이 쓰는 형식이다.
판단기(`SQLReadOnlyCheck`)는 이것을 주석으로 건너뛰어, 읽기 전용 연결에서 그 안의 쓰는 문장과 읽기·쓰기 전환을 모든 경로(쿼리 창, 예약 실행, 스크립트 작업,
내보내기, 조회 쿼리, 대시보드 차트, 테이블 필터, 시작 쿼리)에서 보냈다. MariaDB `SET STATEMENT 변수=값 FOR <문장>`도 머리가 SET이라 뒤의 문장을 보지 않았다.

- **서버가 실행하는가(관찰, MariaDB 11.8, MySQL 8.4, 읽기·쓰기 세션, 쓴 행 수).**

  | 글 | MariaDB | MySQL |
  |---|---|---|
  | `/*! INSERT … */`, `/*!50605 INSERT … */`, `/*!*/ INSERT …` | 씀 | 씀 |
  | `/*!80000 INSERT … */` | 건너뜀(MariaDB는 MySQL 5.7 이후 번호 50700–99999를 건너뜀) | 씀 |
  | `/*!110800 INSERT … */` | 씀 | 건너뜀(서버보다 높은 번호) |
  | `/*!99999 INSERT … */`, `/*M!999999 INSERT … */` | 건너뜀 | 건너뜀 |
  | `/*M! INSERT … */`, `/*M!100100 INSERT … */` | 씀 | 건너뜀(보통 주석) |
  | `/*m! …`, `/*+ … */` | 건너뜀 | 건너뜀 |
  | `INSERT /*! INTO t */ VALUES …`, `/*! INSERT INTO t */ SELECT …` | 씀 | 씀 |
  | `SET STATEMENT max_statement_time=10 FOR INSERT …` | 씀 | 문법 오류(1064, 없는 문장) |
  | `SELECT /*! STRAIGHT_JOIN */ …`, `SELECT /*+ MAX_EXECUTION_TIME(1000) */ …`, `/*!40101 SET NAMES utf8mb4 */`, `SET STATEMENT … FOR SELECT …` | 실행(쓰지 않음) | 실행(`SET STATEMENT`는 1064) |

- **근본 원인.** 두 파서 모두 실행 주석을 주석으로 읽는다. JSQLParser는 `/*! INSERT … */`에 문장을 주지 못하고(형식 없음, 머리말 판단도 주석 뒤를 본다),
  `/*! INSERT INTO t */ SELECT …`는 SELECT로 읽는다. 머리말 판단(`skipSpaceAndComments`)은 닫힌 블록 주석을 모두 건너뛴다. `hasReadWriteSwitch`도 같은
  건너뛰기를 쓴다. 그래서 형식이 있는 문장도, 없는 문장도, 전환 판단도 주석 안을 보지 못했다.
- **고친 것.**
  - 방언 속성 `SQLDialect.getExecutableCommentPrefixes()`(기본은 없음)와 `MySQLDialect`의 `/*!`, `/*M!`. MariaDB와 MySQL은 같은 방언 클래스를 쓰므로 둘 다
    두 형식을 알린다(TiDB 방언도 물려받는다). 드라이버 이름으로 가르지 않는다.
  - `SQLReadOnlyCheck.getExecutedQuery`: 실행 주석이 있으면 주석 표시(여는 표시, 버전 번호, 닫는 `*/`)만 공백으로 바꾼 글을 다시 파싱해 판단한다.
    문자열(방언의 이스케이프 문자 포함), 따옴표 이름, 방언의 한 줄 주석, 보통 블록 주석 안의 `/*!`는 보지 않는다. 쓰는 문장 판단 전체(`isWriting`),
    DROP 판단(`isDrop`), 전환 판단(`hasReadWriteSwitch`)이 이 글을 본다.
  - 버전 번호는 보지 않는다. 서버 종류와 버전을 묻지 않고는 어느 주석을 건너뛸지 알 수 없어, 실행 주석은 늘 실행되는 것으로 판단한다. 서버가 건너뛸
    주석(위 표의 "건너뜀")의 쓰는 문장도 읽기 전용 연결에서 거절된다. 놓치는 쪽이 아니라 많이 거절하는 쪽이다.
  - `SET STATEMENT … FOR <문장>`: 괄호·문자열·주석 밖의 첫 `FOR` 뒤를 한 문장으로 판단한다(`hasWritingSetStatementTarget`). 전환(`transaction_read_only=0`,
    `FOR SET SESSION TRANSACTION READ WRITE`)은 앱 변경 317의 판단이 이미 글 전체에서 찾는다. MySQL 등에서는 서버가 이 문장을 거절하므로 바뀌는 것이 없다.
  - 사용자 결정은 그대로다: 프로시저 호출은 실행 주석 안에서도 보낸다(2026-12-02). 읽기·쓰기 전환은 `isWriting`에 넣지 않고 따로 판단한다
    (시작 쿼리 2026-12-11, 다른 경로 앱 변경 326).
- **그대로 보내는 것(대조, 전·후 같음).** `/* INSERT … */ SELECT 1`, `-- DROP …`, `# DELETE …`(MySQL 한 줄 주석), `SELECT /*+ MAX_EXECUTION_TIME(1000) */ …`,
  `SELECT /*! STRAIGHT_JOIN */ …`, `/*!40101 SET NAMES utf8mb4 */`, `/*!40103 SET TIME_ZONE='+00:00' */`, `SET STATEMENT max_statement_time=1 FOR SELECT …`,
  ``SELECT `/*!` FROM …``(따옴표 이름), `SELECT 1 /*! INTO OUTFILE '…' */`(주석 없는 `SELECT … INTO OUTFILE`도 보내므로 같음), `/*!50605 CALL … */`.
- **다른 DB.** PostgreSQL·SQL Server·Oracle은 방언이 실행 주석을 알리지 않아 판단이 그대로다. 앱 변경 279·320의 판단 글 전부(192개)와 세 DB의 `/*!` 대조를
  전·후 빌드에서 판단만 해 비교했다: 바뀐 것은 MariaDB·MySQL의 실행 주석과 `SET STATEMENT … FOR` 줄(42개)뿐이다.
- **다른 읽는 곳.**
  - 쿼리 창의 위험한 문 확인(`SqlExecutionSafety.confirmDangerousStatements`)의 DROP은 `SQLReadOnlyCheck.isDrop`이라 이제 실행 주석 안의 DROP도 묻는다.
    WHERE 없는 UPDATE·DELETE와 TRUNCATE는 `SQLQuery`(JSQLParser)의 판단이라 주석 안을 보지 않는다("남은 것").
  - 스크립트 파서(`SQLScriptParser`)는 실행 주석을 주석 토큰으로 읽는다. MySQL 방언은 주석만 있는 문장도 문장으로 두므로(`supportsCommentQuery`)
    `/*! INSERT … */`는 자기 문장으로 나뉘어 판단을 받는다. 문장 나누기는 바꾸지 않았다.

### 확인 (앱 변경 327, 2026-12-12)

시작 커밋 5c46466d9e 빌드(전)와 이 변경의 빌드(후). 읽기 전용·자동 커밋 연결 MariaDB 11.8(MariaDB 드라이버), MySQL 8.4(Connector/J), 시험용 데이터베이스
`chr_327`의 표와 한 행을 넣는 프로시저.

| 경로·글 | 전 | 후 |
|---|---|---|
| 쿼리 창 MariaDB `/*! INSERT … */`, `/*!50605 …`, `/*M!100100 …`, `/*! INSERT INTO t */ SELECT …`, `SET STATEMENT max_statement_time=10 FOR INSERT …` | 보냄, 서버 거절(1792) | 거절 글, 보내지 않음 |
| 쿼리 창 MariaDB `SET STATEMENT transaction_read_only=0 FOR INSERT …`, `/*M!100100 SET STATEMENT transaction_read_only=0 FOR INSERT … */` | 보냄, **씀** | 거절 글, 0행 |
| 쿼리 창 MariaDB `INSERT /*! INTO t */ VALUES …` | 거절 글 | 거절 글 |
| 쿼리 창 MySQL `/*! INSERT … */`, `/*! INSERT INTO t */ SELECT …` | 보냄, 드라이버 거절(S1009) | 거절 글 |
| 쿼리 창 `/*!50605 SET SESSION TRANSACTION READ WRITE */` 뒤 `/*! INSERT … */` | 보냄, 씀 | 전환은 보냄(이때는 시작 쿼리에서만 거절), INSERT는 거절 글, 뒤의 `CALL`은 씀. 앱 변경 326부터 전환도 거절 |
| 테이블 필터 `id = 1; /*! INSERT … */`(MariaDB) | 보냄, 서버 문법 오류 | 거절 글 |
| SQL 스크립트 작업 `/*! INSERT … */; SELECT 1`(MariaDB) | 보냄, 서버 거절, 작업 실패 | 거절 글, 작업 실패 |
| 시작 쿼리 `/*!50605 SET SESSION TRANSACTION READ WRITE */` + `CALL`(MariaDB·MySQL, "SQL 오류 무시" 꺼짐) | 문맥마다 풀림, 3행씩 | 연결 실패 대화상자(전환 거절 글), 0행 |
| 시작 쿼리 `/*! INSERT … */`, `SET STATEMENT … FOR INSERT …` | 보냄, 서버 오류 | 연결 실패 대화상자(바꾸는 문장 거절 글) |
| 대조(위 "그대로 보내는 것") | 보냄 | 보냄 |

- 끝난 뒤 열린 트랜잭션은 MariaDB·MySQL 모두 0. 시험 데이터베이스는 지우고 카탈로그에서 없음을 확인했다.

## 읽기·쓰기 전환을 모든 경로에서 거절 (2026-12-12, 앱 변경 326)

앱 변경 317은 세션(또는 그 트랜잭션)을 읽기·쓰기로 바꾸는 문장을 시작 쿼리에서만 거절했다. 사용자가 쓴 SQL을 보내는 다른 길은 같은 문장을 보내,
PostgreSQL·MariaDB·MySQL에서 그 길이 쓰는 세션의 읽기 전용이 풀리고 뒤의 프로시저 호출이 썼다. 화면은 여전히 읽기 전용 연결로 보인다.
결정(2026-12-12): 모든 경로에서 거절한다. 읽기 전용 연결로 쓰려는 사용자는 연결 설정의 읽기 전용을 끈다.

- **고친 것(`model.sql`, `model.jdbc`, `model.admin`, `ui.swing`).**
  - `SQLReadOnlyCheck.getRefusal`: 쓰는 문장이 있으면(`hasWritingStatement`) "데이터나 개체를 바꾸는 문장" 글, 없고 바꾸는 문장이 있으면(`hasReadWriteSwitch`)
    "읽기 전용 연결이라 세션을 읽기·쓰기로 바꾸는 문장은 실행하지 않습니다." / "Read-only connection: statements that switch the session to read-write are not run."
    (`model_sql_exec_read_only_switch_refused`, 시작 쿼리와 같은 글), 둘 다 없으면 null. 판단을 부르는 곳은 모두 이 하나를 부른다.

    | 부르는 곳 | 경로 |
    |---|---|
    | `SqlExecutionSafety.checkReadOnly`(`ui.swing`) | 쿼리 창(F5, `@include`), Query Library 예약 실행, 매개 변수의 조회 쿼리 |
    | `SQLScriptProcessor.getReadOnlyRefusal` | SQL 스크립트 작업(그 문장만 거절, 오류 처리 설정을 따름. 끝의 실패 글은 거절한 종류의 글을 모두 적음) |
    | `SQLQueryDataContainer.readData` | 원본이 쿼리인 내보내기와 그 저장된 작업, 쿼리 결과의 필터 |
    | `JDBCTable.checkReadOnly` | 테이블 데이터의 필터 조건(읽기, 행 수 세기) |
    | `DashboardSampler.checkReadOnly` | 대시보드 사용자 정의 차트(그 차트의 오류, 글을 질의 글마다 기억) |

  - 시작 쿼리(`JDBCExecutionContext.filterBootstrapQueries`)는 그대로 두 판단을 따로 묻는다. 두 종류를 함께 거절하면 두 글을 모두 알리기 때문이다.
  - 전환은 `isWriting`에 넣지 않았다. `isWriting`을 부르는 곳은 이 클래스 안(`hasWritingStatement`, `SET STATEMENT … FOR` 뒤 문장)뿐이라 넣어도
    같은 경로가 바뀌지만, 그러면 전환이 "데이터나 개체를 바꾸는 문장" 글로 거절된다. 판단은 위 "읽기·쓰기로 바꾸는 시작 쿼리"의 `hasReadWriteSwitch` 그대로다.
- **그대로인 것.** 읽기 전용이 아닌 연결. 읽기 전용을 지키는 문장(`SET SESSION CHARACTERISTICS … READ ONLY`, `SET default_transaction_read_only = on`,
  `SET TRANSACTION READ ONLY`, `START TRANSACTION READ ONLY`, `SET transaction_read_only = 1`), `READ WRITE` 없는 `BEGIN`·`START TRANSACTION`, 다른 SET
  (`search_path`, `statement_timeout`, `NAMES`, `sql_mode`, 사용자 변수), 프로시저 호출과 블록, 앱이 스스로 보내는 문장(판단하지 않음).
- **판단을 쓰지 않는 다른 곳.** 위험한 문 확인(`isDrop`, `SQLQuery`), 결과 편집·내보내기의 `isModifying`, 유지 관리·네이티브 도구의 `checkReadOnly`는
  이 판단과 상관없어 바뀌지 않는다.
- **Chromite Agent 도구(`model.ai.tools`의 분류기 `AgentSqlClassifier`).** 읽기 도구는 SELECT 하나와 알려진 읽기 명령만 받아 `SET …`은
  INVALID로 거절된다. SELECT로 해석되는 전환(`SELECT set_config('default_transaction_read_only', 'off', false)`)은 분류기가 같은 판단(`hasReadWriteSwitch`)을
  물어 읽기가 아니라고 보고, 읽기 도구는 연결이 읽기 전용이 아니어도 거절한다. 쓰기 도구(`runSql`, `runScript`)는 읽기 전용 연결에서 READ_ONLY로 거절된다.
  전에는 "단일 연결"(쿼리 창과 세션을 함께 쓰는) PostgreSQL 연결에서 그 SELECT가 읽기 전용 트랜잭션 없이 공유 세션에서 실행돼 세션을 풀고, 뒤의 쿼리 창
  프로시저 호출이 썼다(앱 변경 332, [ai-agent.md](ai-agent.md) "읽기 도구의 읽기·쓰기 전환").

### 확인 (앱 변경 326, 2026-12-12)

시작 커밋 ec80c940fc 빌드(전)와 이 변경의 빌드(후)를 같은 시험 설정에서 비교했다. 읽기 전용·자동 커밋 연결 PostgreSQL 17(pgjdbc), MariaDB 11.8(MariaDB 드라이버),
MySQL 8.4(Connector/J), Oracle(포트 1521), SQL Server(판단만), 읽기·쓰기 연결 PostgreSQL·MariaDB 하나씩. 시험용 데이터베이스(Oracle은 스키마) `chr_326`의
표와 한 행을 넣는 프로시저. 행 수는 그 경우의 note 값을 가진 행 수(다른 읽기·쓰기 세션에서 셈).

| 경로(전환 뒤 프로시저 호출) | 전 | 후 |
|---|---|---|
| 쿼리 창 PostgreSQL `SET SESSION CHARACTERISTICS … READ WRITE`, `set_config('default_transaction_read_only', 'off', false)`, `RESET ALL`, 전환과 `CALL`을 한 실행에 | 보냄, 쿼리 창 세션 off, 호출이 씀(4행) | 전환 거절 글, 보내지 않음, 호출은 서버 오류(25006), 0행 |
| 쿼리 창 MariaDB `SET SESSION TRANSACTION READ WRITE`, `SET @@session.transaction_read_only = OFF`, `SET TRANSACTION READ WRITE`, `START TRANSACTION READ WRITE`, `SET STATEMENT transaction_read_only=0 FOR CALL …`, 전환과 `CALL`을 한 실행에 | 보냄, 호출이 씀(6행) | 전환 거절 글, 호출은 서버 오류(1792), 0행 |
| 쿼리 창 MySQL `SET SESSION TRANSACTION READ WRITE`, `SET @@session.transaction_read_only = OFF` | 보냄, 호출이 씀(2행) | 전환 거절 글, 호출은 오류, 0행 |
| 쿼리 창 Oracle `SET TRANSACTION READ WRITE` | 보냄, 호출이 씀(1행) | 전환 거절 글. 호출은 전처럼 씀(1행): Oracle은 연결의 읽기 전용을 지키지 않고 프로시저 호출은 보낸다 |
| Query Library 예약 실행 `전환;\nCALL …`(PostgreSQL 둘, MariaDB, MySQL, Oracle) | 보냄, 호출이 씀(5행) | 실행 전체를 전환 거절 글로 실패, 0행 |
| SQL 스크립트 작업 `전환;\nCALL …`(PostgreSQL, MariaDB, MySQL, Oracle) | 보냄, 작업의 쿼리 창 세션이 풀리고 호출이 씀(4행) | 전환 문장에서 거절("오류 시 멈춤"), 작업 실패, 0행 |
| 쿼리 원본 내보내기 작업(연결의 주 문맥) MariaDB `SET SESSION TRANSACTION READ WRITE` 뒤 `CALL` 내보내기 | 보냄, 주 문맥 0, 다음 내보내기의 호출이 씀(1행) | 전환 거절 글로 작업 실패, 호출은 서버 오류(1792), 0행 |
| 쿼리 원본 내보내기 PostgreSQL `SELECT set_config(…)` 뒤 `CALL` 내보내기 | 보냄, 주 문맥은 on 그대로, 호출은 서버 오류(25006), 0행 | 전환 거절 글로 작업 실패, 0행 |
| 조회 쿼리 PostgreSQL `set_config(…)`, MariaDB `SET SESSION TRANSACTION READ WRITE` 뒤 `CALL` 조회 쿼리 | 보냄, 메타데이터 문맥이 풀리고 호출이 씀(2행) | 목록 칸 도구 설명에 전환 거절 글, 호출은 서버 오류, 0행 |
| 조회 쿼리 PostgreSQL `전환; CALL …`(한 번에 보냄) | 서버 오류(25006, 같은 트랜잭션에는 적용되지 않음), 0행 | 전환 거절 글, 0행 |
| 테이블 필터 `id = 1; 전환; CALL …`(PostgreSQL), `id = 1; 전환`(MariaDB) | 서버 오류(25006, MariaDB 1064), 0행 | 전환 거절 글, 보내지 않음 |
| 대시보드 사용자 정의 차트 `전환` 다음 질의 `CALL …`(PostgreSQL, MariaDB, 10초 동안 2초마다) | 차트 세션이 풀리고 새로 고칠 때마다 씀(각 6행) | 차트에 "이 차트를 읽지 못했습니다." + 전환 거절 글, 0행 |
| Chromite Agent `runReadOnlySql` `set_config`(보통 연결) / `SET …` / `runSql` `CALL` | 실행(격리, 롤백) / INVALID / READ_ONLY, 0행 | 같음 |
| Chromite Agent `runReadOnlySql` `set_config`("단일 연결" PostgreSQL) 뒤 쿼리 창 `CALL` | 공유 세션이 풀리고 호출이 씀(1행) | 같음(1행). 앱 변경 332부터 거절, 0행 |
| 읽기·쓰기 연결(PostgreSQL: 쿼리 창, 예약 실행, 스크립트 작업, 조회 쿼리, 필터, MariaDB: 쿼리 창, 예약 실행) | 보냄, 씀(7행) | 같음(7행) |

- 대조(위 "그대로인 것")는 전·후 모두 쿼리 창·예약 실행·스크립트 작업·조회 쿼리·내보내기에서 보냈다. 판단만의 대조 77개(다섯 DB의 바꾸는 형식과
  바꾸지 않는 문장): 바꾸는 형식은 모두 전환 거절 글, `전환; INSERT …`와 `INSERT …`는 바꾸는 문장 글, 나머지는 null.
- 앱 변경 279·320·327과 앱 변경 317의 판단 글 전부(406줄, 쓰는 문장·전환·위험한 문 판단)를 전·후 빌드에서 판단만 해 비교했다: 바뀐 줄 0.
- 끝난 뒤 열린 트랜잭션은 PostgreSQL·MariaDB·MySQL·Oracle·SQL Server 모두 0. 시험 데이터베이스·표·프로시저는 지우고 카탈로그에서 없음을 확인했다.

## DBCC와 서버 명령 (2026-12-12, 앱 변경 320 둘째)

앱 변경 279의 머리 말 목록에 없는 바꾸는 문장이 읽기 전용 연결에서 서버로 갔다. SQL Server `DBCC CHECKIDENT … RESEED`·`CLEANTABLE`·`UPDATEUSAGE`는
실행됐고(식별 값이 바뀜), `KILL`, `CHECKPOINT`, `RECONFIGURE`, `BACKUP`·`RESTORE`, MySQL·MariaDB `FLUSH`·`SET GLOBAL`·복제 명령 등도 앱이 보냈다
(서버의 읽기 전용은 이들 대부분을 막지 않는다). 사용자 결정(2026-12-12 "권장대로"): `DBCC`는 읽기만 하는 하위 명령의 허용 목록만 보내고, 데이터·개체·
데이터베이스나 서버 설정을 바꾸는 나머지 문장도 거절한다. 선은 앱 변경 279 그대로다: 다른 세션이 보는 서버의 것을 바꾸면 거절, 통계나 실행 계획만
쓰면 보냄, 세션 설정과 프로시저 호출·블록은 보냄. 이 변경 때는 블록·IF·WHILE·`EXEC('…')` 안의 쓰기를 판단하지 않았다(T-SQL 블록·조건 안은
2026-12-12부터 판단, 아래 "T-SQL 블록과 조건 안의 문장").

- **근본 원인(276·279와 같음).** 이 문장들은 JSQLParser가 형식을 주지 않고(UNKNOWN) 머리 말 목록(`WRITING_WORDS`와 두 낱말 규칙)에도 없었다.
  Oracle `ROLLBACK FORCE 'id'`는 파서가 ROLLBACK 형식을 주어 머리 말 판단을 타지 않았다. 표는 다섯 서버의 문장 목록(MariaDB 11.8·MySQL 8.4
  `HELP` 주제, PostgreSQL 17 `\h`, Oracle 26ai `V$SQLCOMMAND`, SQL Server 2022 `DBCC HELP('?')`와 하위 명령마다의 `DBCC HELP`)으로 만들었다.
- **고친 것(`model.sql` `SQLReadOnlyCheck` 하나).**
  - `isUntypedWriting`: 형식 UNKNOWN과 함께 COMMIT·ROLLBACK 형식도 머리 말로 본다(그 세션의 COMMIT·ROLLBACK은 머리 말 규칙에 걸리지 않음).
  - `isWritingHead`의 한 낱말(`WRITING_WORDS`): CHECKPOINT, KILL, SHUTDOWN, RESTART, RECONFIGURE, BINLOG, CHANGE, CLONE,
    IMPORT, REPAIR, REASSIGN, NOTIFY, WRITETEXT, UPDATETEXT, SEND, RECEIVE, ADMINISTER, DISASSOCIATE.
    판단은 다섯 서버만이 아니라 제품이 함께 배포하는 모든 방언에 쓰인다. 그래서 한 낱말에는 어느 방언에서도 읽기·세션 문장을 시작하지 않는 낱말만 둔다
    (아래 "함께 배포하는 다른 방언"). 다른 방언에서 세션 문장을 시작하는 낱말은 둘째 낱말 규칙이다.
  - 둘째 낱말이나 옵션까지 보는 것:

    | 머리 | 거절 | 보냄 |
    |---|---|---|
    | `ADD` | SIGNATURE·COUNTER(SQL Server `ADD [COUNTER] SIGNATURE`) | Hive·Spark `ADD JAR`·`FILE`·`ARCHIVE`(세션 자원) |
    | `INSTALL`·`UNINSTALL` | PLUGIN·COMPONENT·SONAME(MySQL·MariaDB 서버 플러그인·컴포넌트) | DuckDB `INSTALL 확장`(사용자 폴더에 확장 파일을 받음) |
    | `ASSOCIATE` | STATISTICS(Oracle) | DB2 `ASSOCIATE [RESULT SET] LOCATORS`(프로시저 결과 위치 지정) |
    | `FLUSH` | STATISTICS가 아닌 모든 FLUSH(MySQL·MariaDB·TiDB) | Exasol `FLUSH STATISTICS`(모은 통계를 내보냄) |
    | `BACKUP` | 그 밖의 모든 BACKUP(SQL Server DATABASE·LOG·CERTIFICATE·MASTER KEY 등) | MariaDB `BACKUP STAGE`·`BACKUP LOCK`·`BACKUP UNLOCK`(잠금) |
    | `RESTORE` | DATABASE·LOG·MASTER KEY 등, LOADHISTORY가 있는 VERIFYONLY | `HEADERONLY`·`FILELISTONLY`·`LABELONLY`·`VERIFYONLY`(백업 설명 읽기) |
    | `RESET` | MASTER·SLAVE·REPLICA·QUERY CACHE·BINARY LOGS·PERSIST(MySQL·MariaDB) | PostgreSQL `RESET 설정`(세션; `RESET ALL`은 앱 변경 317의 전환 판단) |
    | `START`·`STOP` | SLAVE·REPLICA·GROUP_REPLICATION·ALL SLAVES(복제) | `START TRANSACTION` |
    | `COMMIT`·`ROLLBACK` | PREPARED(PostgreSQL)·FORCE(Oracle): 다른 세션의 준비된·불확실 트랜잭션 | 그 세션의 COMMIT·ROLLBACK, SAVEPOINT |
    | `PREPARE` | `PREPARE TRANSACTION '…'`(PostgreSQL) | 문장 준비(`PREPARE s AS …`, MySQL `PREPARE s FROM …`) |
    | `XA` | PREPARE·COMMIT·ROLLBACK | START·BEGIN·END·RECOVER |
    | `CACHE` | `CACHE INDEX`(키 캐시 배정, 서버 전체) | |
    | `MOVE`·`END` | `… CONVERSATION`(SQL Server Service Broker) | PostgreSQL `MOVE` 커서, `END`(COMMIT) |
    | `CHECK` | 괄호 밖에 FOR 바로 뒤 UPGRADE(주석·공백은 건넘, `CHECK TABLE … FOR UPGRADE`, 표에 버전을 씀) | 그 밖의 `CHECK TABLE`(검사, `CHECK TABLE upgrade`, ClickHouse `CHECK TABLE`) |
    | `SET` | IDENTITY_INSERT, PASSWORD, DEFAULT ROLE, FOR가 있는 RESOURCE GROUP, SET 바로 뒤나 괄호 밖 쉼표 뒤의 GLOBAL·PERSIST·PERSIST_ONLY·`@@global.`·`@@persist.`(FOR 앞까지) | 세션 SET 전부, `SET RESOURCE GROUP`(자기 스레드), `SET STATEMENT … FOR`(뒤 문장은 따로 판단) |
    | `EXPLAIN`·`DESCRIBE`·`DESC` | ANALYZE(PostgreSQL `ANALYSE`, `(ANALYZE …)`, 값이 FALSE·OFF·0이 아님)가 있고 그 뒤 문장이 바꾸는 문장(실행함) | ANALYZE 없는 EXPLAIN, 읽는 문장의 EXPLAIN ANALYZE, Oracle `EXPLAIN PLAN` |
    | `ANALYZE` | MariaDB `ANALYZE [FORMAT=…] INSERT/UPDATE/DELETE/REPLACE/WITH …`(그 문장을 실행함) | 표 통계 ANALYZE(PostgreSQL·MySQL·MariaDB·Oracle) |
    | `UPDATE` | | T-SQL `UPDATE STATISTICS`(통계만 씀. STATISTICS가 예약어라 T-SQL에서만, 다른 방언의 `UPDATE statistics SET …`는 표를 바꿈) |
    | `DBCC` | 아래 허용 목록 밖의 하위 명령, 고치는 인자 | 아래 허용 목록 |

  - T-SQL 다음 문장 머리(`TSQL_WRITING_HEADS`): 예약어인 BACKUP, RESTORE, RECONFIGURE, SHUTDOWN, KILL, CHECKPOINT, DBCC, WRITETEXT, UPDATETEXT, ADD를 더했다.
    SEND, RECEIVE, MOVE, END는 예약어가 아니거나(END는 CASE … END) 이름·별칭이 될 수 있다. 지금 목록에는 이 넷과 SELECT도 있지만 별칭 뒤에 올 수
    없는 Service Broker 꼴과 `SELECT … INTO 표`일 때만 머리다(아래 "T-SQL 블록과 조건 안의 문장").
  - 방언마다 뜻이 다른 낱말은 UPDATE STATISTICS 하나이고, T-SQL인지(방언의 배치 구분자, `isTransactSql`)만 본다. 새 방언 속성과 드라이버 ID는 쓰지 않았다.
- **DBCC 허용 목록(`READING_DBCC`, `isWritingDbcc`).** 하위 명령 뒤 첫 괄호의 둘째 인자부터를 문자열·주석 밖에서 읽는다. 첫 인자는 데이터베이스·표·제약 이름이고
  REPAIR_*·FIX·CLEAR·NORESEED는 어느 하위 명령에서도 첫 인자가 아니므로, 따옴표 없는 표 이름 `clear`·`fix`(`DBCC CHECKTABLE(clear)`)는 이름으로 본다.
  문서에 없거나 모르는 하위 명령은 거절한다.

  | 하위 명령 | 보냄 | 거절 |
  |---|---|---|
  | CHECKALLOC, CHECKCATALOG, CHECKCONSTRAINTS, CHECKDB, CHECKFILEGROUP, CHECKTABLE | 검사(WITH 옵션은 출력만 바꿈) | 둘째 인자부터에 REPAIR_ALLOW_DATA_LOSS·REPAIR_FAST·REPAIR_REBUILD(Sybase FIX·FIX_SPACEBITS) |
  | CHECKIDENT | 둘째 인자에 NORESEED | RESEED, 인자가 표 하나뿐인 것(식별 값을 고침) |
  | SQLPERF | LOGSPACE 등 읽기 | 둘째 인자에 CLEAR(대기·래치 통계를 지움) |
  | HELP, INPUTBUFFER, OPENTRAN, OUTPUTBUFFER, PROCCACHE, SHOW_STATISTICS, SHOWCONTIG, TRACESTATUS, USEROPTIONS | 모두 | |
  | CLEANTABLE, DBREINDEX, DROPCLEANBUFFERS, FLUSHAUTHCACHE, `dll(FREE)`, FREEPROCCACHE, FREESESSIONCACHE, FREESYSTEMCACHE, INDEXDEFRAG, PINTABLE, UNPINTABLE, SHRINKDATABASE, SHRINKFILE, TRACEON, TRACEOFF, TUPLEMOVER, UPDATEUSAGE | | 모두(공간·인덱스·캐시·추적 플래그를 바꿈) |
  | 문서에 없는 것(PAGE, IND, LOG, DBINFO, LOGINFO, WRITEPAGE, MEMORYSTATUS, CLONEDATABASE 등)과 모르는 것 | | 모두 |

  Sybase·Azure의 하위 명령은 문서로만 정했다(서버 없음). Sybase `checkalloc`·`checktable`·`tablealloc`의 `fix`는 거절, 그 밖의 Sybase 전용 하위 명령은 목록 밖이라 거절된다.
- **판단이 갈리던 것과 정한 것.** 선("다른 세션이 보는 서버의 것을 바꾸면 거절, 통계·실행 계획만 쓰면 보냄")을 그대로 적용했다.
  - `KILL`: 다른 세션을 끝낸다 → 거절. `CHECKPOINT`: 데이터 파일을 쓰는 서버 전체 동작 → 거절(PostgreSQL은 읽기 전용 트랜잭션에서도 받는다).
  - `FLUSH STATUS`·`FLUSH TABLES … FOR EXPORT`: 서버 전체의 상태 값을 지우거나 표를 잠그고 파일을 만든다 → MySQL·MariaDB FLUSH 전부 거절.
  - `NOTIFY`: 다른 세션이 받는 알림을 보낸다 → 거절(PostgreSQL은 읽기 전용 트랜잭션에서도 보낸다, 아래 확인). `LISTEN`·`UNLISTEN`은 그 세션만 → 보냄.
  - T-SQL `UPDATE STATISTICS`: 통계만 쓴다 → 보냄(전에는 거절). ANALYZE와 같다.
  - `PREPARE TRANSACTION`·`COMMIT/ROLLBACK PREPARED`·`COMMIT/ROLLBACK FORCE`·`XA PREPARE/COMMIT/ROLLBACK`: 다른 세션의 트랜잭션을 끝내거나 서버에 남긴다 → 거절.
  - `CHECK TABLE … FOR UPGRADE`: 표에 서버 버전을 쓴다 → 거절. 그냥 `CHECK TABLE`은 검사 → 보냄.
  - `LOAD INDEX INTO CACHE`: 인덱스를 캐시에 미리 읽기만 한다 → 보냄. `CACHE INDEX`는 키 캐시 배정을 서버 전체에 바꾼다 → 거절.
  - Oracle `ANALYZE … LIST CHAINED ROWS`(표에 행을 씀)·`VALIDATE STRUCTURE`: ANALYZE의 통계·검사 → 보냄.
  - `BACKUP … COPY_ONLY`: 백업 파일을 쓰고 백업 기록을 남긴다 → 거절. MariaDB `BACKUP STAGE`·`LOCK`은 잠금 → 보냄.
  - MySQL `SET RESOURCE GROUP … FOR 스레드`: 다른 스레드 → 거절. FOR 없이 자기 스레드 → 보냄.
  - `SELECT … INTO OUTFILE`·`DUMPFILE`, PostgreSQL `COPY … TO '파일'`: 서버에 파일을 쓰지만 데이터·개체·설정을 바꾸지 않고 서버의 읽기 전용도 받는다 → 전처럼 보냄.
    사용자 결정(2026-12-28): 서버에 파일만 쓰는 문장은 읽기 전용 연결에서 계속 보낸다. 파일을 올리고 받는 `PUT`·`GET`도 같다.
- **함께 배포하는 다른 방언.** 판단은 방언 속성과 드라이버 ID를 보지 않으므로 같은 머리 말 규칙이 Hive·Spark·Impala, DuckDB, ClickHouse, Snowflake, Trino,
  DB2, H2, HSQLDB, SQLite, Derby, Informix, Vertica, Exasol, HANA, Teradata, Athena, BigQuery, Firebird, Altibase, Greenplum, TiDB, Generic에도 쓰인다.
  각 방언의 문장 목록(제조사 문서)으로 새 낱말과 규칙을 다시 보았다. 서버로는 확인하지 않았다(문서로만 정함).

  | 방언 | 문장 | 판단 | 이유 |
  |---|---|---|---|
  | Hive·Spark | `ADD JAR`·`FILE`·`ARCHIVE`, `CACHE [LAZY] TABLE`, `RESET`, `ANALYZE TABLE … COMPUTE STATISTICS`, `DESCRIBE EXTENDED`·`FORMATTED`, `EXPLAIN EXTENDED`·`CODEGEN` | 보냄 | 세션 자원·세션 캐시·세션 설정·통계·설명 |
  | Hive·Spark | `REPAIR TABLE`, `IMPORT TABLE`, `KILL QUERY` | 거절 | 메타스토어의 파티션을 쓰거나 표를 만들거나 다른 질의를 끝냄 |
  | DuckDB | `INSTALL 확장`, `LOAD`, `SET`·`SET SESSION`, `RESET`, `EXPORT DATABASE`, `ATTACH`, `SUMMARIZE` | 보냄 | 사용자 폴더의 확장 파일, 세션, 파일 내보내기 |
  | DuckDB | `CHECKPOINT`, `IMPORT DATABASE`, `SET GLOBAL` | 거절 | 데이터베이스 파일을 쓰거나 개체를 만들거나 인스턴스 설정을 바꿈 |
  | ClickHouse | `CHECK TABLE`, `EXPLAIN SYNTAX`·`PLAN`·`ESTIMATE` | 보냄 | 검사·설명 |
  | ClickHouse | `KILL QUERY`·`MUTATION` | 거절 | 다른 질의·변경을 끝냄 |
  | Trino | `RESET SESSION`, `START TRANSACTION`, `PREPARE … FROM`, `EXPLAIN (TYPE …)` | 보냄 | 세션·문장 준비·설명 |
  | Trino·Spark | `EXPLAIN ANALYZE` 뒤 바꾸는 문장 | 거절 | 그 문장을 실행함 |
  | H2 | `SET MODE`, `SCRIPT TO` | 보냄 | 세션, 파일 내보내기 |
  | H2 | `BACKUP TO`, `SHUTDOWN`, `CHECKPOINT [SYNC]`, `SET PASSWORD` | 거절 | 백업 파일, 데이터베이스를 닫음, 파일을 씀, 계정 암호 |
  | HSQLDB | `SET SCHEMA` | 보냄 | 세션 |
  | HSQLDB | `BACKUP DATABASE`, `SHUTDOWN [COMPACT]`, `CHECKPOINT [DEFRAG]` | 거절 | 백업 파일, 데이터베이스를 닫음, 파일을 씀 |
  | DB2 | `ASSOCIATE [RESULT SET] LOCATORS`, `ALLOCATE … CURSOR`, `SET CURRENT …` | 보냄 | 프로시저 결과 위치 지정, 세션 |
  | Vertica·Teradata | `END`, `END TRANSACTION`, `BT`·`ET`, `PROFILE`, `COLLECT STATISTICS`, `HELP` | 보냄 | 그 세션의 트랜잭션, 통계, 진단 |
  | Teradata | `CHECKPOINT 표, NAMED …` | 거절 | 영구 저널에 체크포인트 행을 씀 |
  | Exasol | `FLUSH STATISTICS`, `EXPORT` | 보냄 | 통계를 내보냄, 파일 내보내기 |
  | Exasol·HANA·TiDB | `IMPORT INTO`·`IMPORT FROM`, `KILL SESSION`·`STATEMENT`·`TIDB`, `BACKUP DATA`·`DATABASE`, `RESTORE DATABASE`, `FLUSH PRIVILEGES`, `CHANGE PUMP` | 거절 | 행을 넣거나 세션을 끝내거나 백업·복원·서버 상태 |
  | SQLite·Derby·Firebird·Informix | `ANALYZE`, `EXPLAIN [QUERY PLAN]`, `ATTACH`, `PRAGMA`, `CALL`, `SET STATISTICS INDEX`, `SET EXPLAIN` | 보냄 | 통계·설명·세션·호출 |
  | Snowflake·BigQuery·Athena·Greenplum·Altibase·Generic | 새 낱말로 시작하는 읽기·세션 문장 없음(Greenplum은 PostgreSQL과 같음) | | |

- **알려진 거짓 거절(그대로 둠).**
  - DBCC는 첫 인자를 건너뛰므로 표·인덱스 이름 `clear`·`fix`(`DBCC CHECKTABLE(clear)`)는 거절되지 않는다. 남는 것은 둘째 인자가 이름인
    `DBCC SHOW_STATISTICS(표, clear)`처럼 통계·인덱스 이름이 따옴표 없이 FIX·CLEAR·REPAIR_*인 경우다(따옴표나 대괄호로 쓰면 보낸다).
    `DBCC CHECKIDENT(noreseed)`는 표 이름이 noreseed인 RESEED라서 맞게 거절된다.
  - T-SQL이 아닌 방언의 `UPDATE STATISTICS`(Informix)는 UPDATE 머리로 거절된다(앱 변경 279부터 같음). STATISTICS가 예약어인지 방언마다 달라 T-SQL에서만 보낸다.
- **판단하지 않는 바꾸는 문장(다른 방언, 전처럼 보냄).** DuckDB `FORCE CHECKPOINT`·`RESET GLOBAL`, ClickHouse `SYSTEM …`, Spark·Athena `MSCK REPAIR TABLE`,
  Snowflake `UNDROP`, HSQLDB `SET DATABASE …`, Firebird `SET GENERATOR`, Informix `START`·`STOP VIOLATIONS TABLE`, Teradata `END QUERY LOGGING`,
  H2 `COMMIT TRANSACTION 이름`(불확실 트랜잭션). 머리 말이 다섯 서버의 목록에 없거나 둘째 낱말이 세션 문장과 겹친다.
- **그대로 보내는 것.** 세션 설정(SET, USE, `ALTER SESSION`, `SET ROLE`, `EXECUTE AS`·`REVERT`·`SETUSER`, `OPEN`·`CLOSE MASTER KEY`·`SYMMETRIC KEY`),
  잠금(LOCK, `LOCK INSTANCE FOR BACKUP`, HANDLER, `SELECT … FOR UPDATE`), 통계·계획(ANALYZE, EXPLAIN, `EXPLAIN PLAN`, `UPDATE STATISTICS`), 진단(SHOW, HELP,
  CHECKSUM TABLE, `CHECK TABLE`, 읽는 DBCC, `RESTORE HEADERONLY`), `WAITFOR`, `GET CONVERSATION GROUP`, `LISTEN`·`UNLISTEN`, PostgreSQL `LOAD '라이브러리'`·`PREPARE`,
  프로시저 호출과 동적 SQL(EXEC, CALL, `EXEC('…')`), 다른 방언의 블록(DO; T-SQL 블록 안의 문장은 아래 "T-SQL 블록과 조건 안의 문장",
  PL/SQL 블록 안의 문장은 아래 "PL/SQL 블록 안의 문장", MariaDB `BEGIN NOT ATOMIC` 등의 안은
  [swing-query-commands.md](swing-query-commands.md) "본문 안의 END IF와 MariaDB의 단독 복합문"),
  읽기 전용이 아닌 연결의 모든 문장.
- **다른 판단 사용처.** 쿼리 창의 위험한 문 확인(`SqlExecutionSafety.confirmDangerousStatements`)은 `isDrop`과 `SQLQuery`만 써서 바뀌지 않는다.
  Chromite Agent 도구의 분류(`model.ai.tools`)는 `SQLReadOnlyCheck`를 부르지 않아 바뀌지 않는다. 바뀌는 것은 읽기 전용 거절(`getRefusal`)을 부르는 모든 길이다
  (위 "읽기·쓰기 전환을 모든 경로에서 거절"의 표).

### 확인 (앱 변경 320 둘째, 2026-12-12)

시작 커밋 78c811ed48 빌드(전)와 이 변경의 빌드(후)를 같은 시험 설정에서 비교했다. 읽기 전용·자동 커밋 연결 SQL Server 2022, PostgreSQL 17(pgjdbc),
MariaDB 11.8(MariaDB 드라이버), MySQL 8.4(Connector/J), Oracle(포트 1521), 읽기·쓰기 연결 SQL Server·PostgreSQL·MariaDB 하나씩. 시험용 데이터베이스
(Oracle은 표) `chr_320b`. 서버 전체에 미치는 문장(SHUTDOWN, RECONFIGURE, FLUSH, RESET MASTER, SET GLOBAL, 캐시를 비우는 DBCC 등)은 전·후 모두
판단만 했고 보내지 않았다. 앞의 것은 시험 데이터베이스에만 닿거나 서버가 오류로 끝내는 글만 보냈다.

| 글(읽기 전용 연결, 쿼리 창 F5) | 전 | 후 |
|---|---|---|
| SQL Server `DBCC CHECKIDENT(…, RESEED, 100)`, 구분자 없이 `SELECT 1 … DBCC CHECKIDENT(…, RESEED, 200)` | **실행, 식별 값 3 → 100 → 200** | 거절 글, 보내지 않음, 값 그대로 |
| SQL Server `DBCC CLEANTABLE`, `DBCC UPDATEUSAGE` | **실행** | 거절 글, 보내지 않음 |
| SQL Server `DBCC CHECKTABLE(…, REPAIR_REBUILD)` | 보냄, 서버 오류(7919 단일 사용자 모드 필요) | 거절 글, 보내지 않음 |
| SQL Server `DBCC CHECKIDENT` 표만, NORESEED가 문자열·주석 안, `DBCC DBREINDEX`·`INDEXDEFRAG`·`SHRINKDATABASE`·`PAGE`, `CHECKPOINT`, `KILL`, `BACKUP`, `RESTORE`, `WRITETEXT`, `ADD SIGNATURE`, `SEND`, `END CONVERSATION` | 판단만(보냄으로 판단) | 거절 글, 보내지 않음 |
| PostgreSQL `EXPLAIN ANALYZE DELETE …` | 보냄, 서버 오류(25006) | 거절 글, 보내지 않음(`(ANALYZE, BUFFERS)`, `ANALYSE`도) |
| PostgreSQL `NOTIFY chr_320b` | **실행**(서버가 읽기 전용 트랜잭션에서도 받음) | 거절 글, 보내지 않음 |
| PostgreSQL `COMMIT/ROLLBACK PREPARED`, `PREPARE TRANSACTION`, `REASSIGN OWNED`, `IMPORT FOREIGN SCHEMA` | 판단만(보냄으로 판단) | 거절 글, 보내지 않음 |
| MariaDB `REPAIR TABLE`, `ANALYZE DELETE …` | 보냄, 서버 오류(1792) | 거절 글, 보내지 않음 |
| MariaDB `CHECK TABLE … FOR UPGRADE` | **실행** | 거절 글, 보내지 않음 |
| MySQL `REPAIR TABLE` | 보냄, 드라이버가 거절 | 거절 글, 보내지 않음 |
| MySQL `CHECK TABLE … FOR UPGRADE`, `EXPLAIN ANALYZE DELETE …` | 보냄, 서버 오류(1792) | 거절 글, 보내지 않음 |
| MariaDB·MySQL `KILL`, `XA COMMIT/ROLLBACK`, `CACHE INDEX`, `INSTALL`, `IMPORT TABLE`, Oracle `COMMIT/ROLLBACK FORCE`, `(DIS)ASSOCIATE STATISTICS` | 판단만(보냄으로 판단) | 거절 글, 보내지 않음 |
| SQL Server `UPDATE STATISTICS 표 통계` | 거절 글 | 실행 |
| 대조: 읽는 DBCC(CHECKDB, CHECKTABLE, CHECKIDENT NORESEED, SHOW_STATISTICS, OPENTRAN, SQLPERF(LOGSPACE), USEROPTIONS, `SELECT 1 DBCC OPENTRAN`), `RESTORE HEADERONLY`, PostgreSQL EXPLAIN·`EXPLAIN ANALYZE SELECT`·`EXPLAIN (ANALYZE false) DELETE`·ANALYZE·LISTEN·UNLISTEN, MariaDB·MySQL CHECK TABLE·ANALYZE TABLE·`ANALYZE SELECT`·`EXPLAIN ANALYZE SELECT` | 실행 | 실행(출력 그대로) |
| 읽기·쓰기 연결: SQL Server `DBCC CHECKIDENT … RESEED`·`UPDATEUSAGE`, PostgreSQL `NOTIFY`, MariaDB `CHECK TABLE … FOR UPGRADE`·`REPAIR TABLE` | (보내지 않음) | 실행 |

- 거절된 글은 쿼리 관리자에 보낸 문장이 없다(앱 안 시험 에이전트가 기록). 거절 글은 앱 변경 213의 글 그대로다.
- 판단만의 비교(쿼리 창이 나누는 대로, 같은 글을 전·후 빌드에서):
  - 이 변경의 머리 표 872줄: 155줄이 바뀌었고 모두 위 표의 거절이 늘거나 `UPDATE STATISTICS` 3줄이 보냄으로 바뀐 것이다.
  - 앞 변경(279·320·317·327·326)의 판단 글 483줄: 14줄이 바뀌었다. 279의 DBCC 10줄과 PostgreSQL `EXPLAIN ANALYZE DELETE`는 거절로, 320의
    `SELECT 1 UPDATE STATISTICS …`는 보냄으로, MariaDB·MySQL `SET GLOBAL transaction_read_only = OFF`는 전환 글에서 바꾸는 문장 글로(둘 다 거절).
  - 다른 DB 낱말 확인 95줄: 13줄이 바뀌었고 모두 의도한 것이다. 새 낱말이 다른 DB의 읽기·세션 문장을 거절하지 않음을 확인했다
    (PostgreSQL `RESET search_path`·`MOVE`·`END`·`PREPARE`·`ANALYZE update`·`SELECT 1 AS checkpoint`, MySQL `SET @global = 1`·`SET sql_mode = 'GLOBAL'`·`LOAD INDEX`·
    `XA START`, SQL Server `SELECT add_date FROM t`·`COMMIT`, Oracle `COMMIT`·`ROLLBACK TO SAVEPOINT` 등).
- `BEGIN DIALOG`·`BEGIN CONVERSATION TIMER`(SQL Server)는 스크립트 파서가 블록 시작으로 읽어 실행 요소가 없다. 쿼리 창 F5는 아무 것도 보내지 않는다(전·후 같음).
- 다른 방언을 위해 좁힌 규칙(ADD, INSTALL·UNINSTALL, ASSOCIATE, FLUSH, CHECK의 FOR UPGRADE, DBCC 둘째 인자)의 빌드와 바로 앞 빌드를 같은 방법으로 비교했다.
  머리 표 872줄, 판단 글 483줄, 다른 DB 낱말 99줄은 한 줄도 바뀌지 않았다. 다른 방언 문장 121줄(위 표)은 PostgreSQL 연결과 서버 없는 SQLite 파일 연결
  (SQLite 방언)에서 판단만 했고 두 결과가 같다. 다섯 서버에서 답이 바뀐 글은 앱에서 다시 실행했다: MariaDB·MySQL `CHECK TABLE chr_320b.upgrade`는
  서버로 가 "doesn't exist" 검사 행을 받았고, SQL Server `DBCC CHECKTABLE(clear)`는 서버로 가 오류 2501(개체 없음)을 받았다. `CHECK TABLE … FOR /* x */ UPGRADE`,
  `DBCC CHECKIDENT(noreseed)`, `DBCC SQLPERF('…', CLEAR)`는 거절 글이고 보내지 않았다.
- Sybase·Azure SQL·TiDB는 서버가 없어 확인하지 못했다. 판단은 같은 방언 속성(배치 구분자, MySQL 방언)을 따른다.
- 끝난 뒤 열린 트랜잭션은 다섯 DB 모두 0. 시험 데이터베이스와 표는 지우고 카탈로그에서 없음을 확인했다.

## T-SQL 블록과 조건 안의 문장 (2026-12-12, 앱 변경 320 셋째)

읽기 전용 SQL Server 연결에서 블록이나 조건 안에 쓴 쓰는 문장(`IF 1 = 1 INSERT …`, `BEGIN … END`, `BEGIN TRY … END CATCH`, `WHILE … BEGIN UPDATE … END`)과
그런 블록 뒤에 이어 쓴 문장, 첫 문장이 아닌 자리의 `SELECT … INTO 표`(`IF 1 = 1 SELECT … INTO t`, `SELECT 1 SELECT … INTO t`)가 서버로 가 실행·커밋됐다.
SQL Server에는 앱이 기댈 읽기 전용 세션이 없다. 사용자 결정(2026-12-12): 블록·조건 안과 첫 문장 뒤에 글로 보이는 쓰는 문장은 그 문장만 쓴 글처럼
거절한다. `EXEC('…')`·`sp_executesql`의 문자열과 프로시저 호출은 그대로 보낸다(결정 2026-12-02: 판단이 볼 수 없는 것은 보낸다).

- **근본 원인.** T-SQL의 첫 문장 뒤 문장 머리 훑기(`SQLReadOnlyCheck.hasWritingNextHead`, 앱 변경 320)에 두 가지 빈틈이 있었다.
  - 괄호 밖의 `BEGIN`(TRAN 등이 아닐 때)·`IF`·`WHILE`에서 멈췄다. 첫 낱말이 그런 낱말이면 아무것도 판단하지 않았다. JSQLParser는 이런 글을
    `IfElseStatement`·`Block`으로 읽거나 읽지 못하고(형식 UNKNOWN), 그 안의 문장은 어느 판단도 보지 않았다. 레이블·GOTO, 배치 구분자 뒤의 블록,
    중첩 블록, TRY/CATCH, `IF … ELSE`가 모두 같은 원인이다.
  - 첫 문장이 아닌 자리에서 SELECT의 INTO 절과 Service Broker 문장(SEND, RECEIVE, MOVE·END CONVERSATION)을 보지 않았다. 이것들은 첫 문장일 때만
    파서(`SELECT … INTO`)나 두 낱말 규칙(Service Broker)이 잡았다.
- **고친 것(`model.sql` `SQLReadOnlyCheck` 하나).** 훑기가 블록 낱말에서 멈추지 않는다(`TSQL_BLOCK_WORDS`, `TSQL_TRANSACTION_WORDS` 삭제). 블록·조건의
  낱말(BEGIN, TRY, CATCH, IF, ELSE, WHILE, 레이블, 블록을 닫는 END)은 머리가 아니고, 그 안과 뒤의 낱말은 첫 문장 뒤에 이어 쓴 문장과 같은 머리 판단
  (`isWritingHead`, `startsWithPermissionWord`)을 받는다. 머리 목록(`TSQL_WRITING_HEADS`)은 하나이고 블록용 목록은 따로 없다. 예외도 같다: 읽는 DBCC,
  `UPDATE STATISTICS`, `RESTORE HEADERONLY`, 세션 SET, `SET @변수`, 그 세션의 `BEGIN TRAN`·`COMMIT`·`ROLLBACK`. 거절 글도 같다.
- **머리 목록의 SELECT와 Service Broker 낱말.** 목록에는 예약어인 쓰는 문장의 첫 낱말과 함께 SELECT, SEND, RECEIVE, MOVE, END가 있고, 이 다섯은
  아래 꼴일 때만 쓰는 문장이다.
  - `SELECT … INTO 표`(`selectIntoTarget`): SELECT 목록의 맨 위 수준(괄호·문자열·따옴표 이름·주석 밖)에서 FROM, WHERE, GROUP, HAVING, ORDER,
    UNION·EXCEPT·INTERSECT, OPTION, FOR, 다음 SELECT, `;` 앞에 INTO가 있을 때. 대상이 세션에만 있는 개체(`#t`, 변수)이면 아래 "세션에만 있는 개체"
    규칙으로 보낸다. 전역 임시 표 `##t`는 다른 세션이 보므로 표로 본다. `SELECT (SELECT …) AS a INTO t`처럼
    괄호가 뒤따라도 SELECT는 함수 호출이 아니다. 커서의 `FOR SELECT`는 FOR 바로 뒤라 머리가 아니다.
  - Service Broker(`isServiceBrokerStatement`): `SEND ON CONVERSATION`, `MOVE CONVERSATION`, `END CONVERSATION` 뒤에 대화 핸들(변수, 문자열,
    SEND의 괄호 목록)이 올 때, `RECEIVE * FROM`, `RECEIVE TOP (n)`, `RECEIVE @v = 열`. SEND, RECEIVE, MOVE는 예약어가 아니어서 별칭이 될 수 있고
    END는 블록과 CASE를 닫는다. 별칭이나 블록 끝 뒤에는 이런 것이 올 수 없다(`CASE … END conversation FROM t`, `SELECT v receive FROM t`,
    `SELECT receive * 2 …`는 보냄).
- **머리가 아닌 자리.** 함수 호출(`IF UPDATE(col)`), FOR 바로 뒤(`DECLARE c CURSOR FOR SELECT … FOR UPDATE OF v`), THEN 바로 뒤(MERGE의 동작
  `WHEN MATCHED THEN UPDATE SET …`: MERGE의 대상을 쓰고 MERGE와 함께 판단한다), `MERGE JOIN`·`MERGE UNION` 힌트, 점으로 이은 이름,
  따옴표·대괄호 이름, 문자열, 주석, 괄호 안(`IF EXISTS (SELECT …)`, `WITH (UPDLOCK)`). `CASE … ELSE … END`, `OUTPUT DELETED.*`의 낱말은 머리가 아니다.
- **그대로 보내는 것.**
  - 읽기만 하는 블록(`IF EXISTS (SELECT …) SELECT …`, `IF … PRINT`, `WHILE @i < 10 BEGIN SET @i += 1 END`, SELECT를 감싼 TRY/CATCH, THROW, RAISERROR,
    RETURN, WAITFOR, BREAK, CONTINUE, GOTO), 읽는 커서 루프(DECLARE … CURSOR, OPEN, `FETCH … INTO @v`, CLOSE, DEALLOCATE), `SELECT @v = …`,
    `FOR XML`·`FOR JSON`, 프로시저 호출과 동적 SQL(`EXEC p`, `EXEC('DELETE …')`, `EXEC sp_executesql N'UPDATE …'`, `EXEC (@sql)`, 블록 안에서도),
    블록 밖에서 보내던 모든 것.
  - 세션에만 있는 개체만 쓰는 문장(`#t`, `@t`): 자리와 관계없이 아래 "세션에만 있는 개체"의 규칙 하나로 판단한다.
  - 열 이름으로 시작하는 `RECEIVE 열 FROM 큐`: 별칭 `receive` 뒤에 예약어가 아닌 낱말로 시작하는 문장이 올 수 있어
    (`SELECT * FROM t receive THROW 50000, 'x', 1`) 글로 가를 수 없다.
- **다른 방언(이 훑기를 쓰지 않음).** Oracle 익명 PL/SQL 블록(`BEGIN INSERT …; END;`, `DECLARE … BEGIN … END;`)은 이 훑기가 아니라 아래 "PL/SQL 블록
  안의 문장"의 판단으로 거절한다(2026-12-14). PostgreSQL `DO $$ … $$`는 앱이 보내고 서버가 거절한다(25006). MariaDB `BEGIN NOT ATOMIC … END`는 그 안의
  문장마다 판단해 거절한다([swing-query-commands.md](swing-query-commands.md) "본문 안의 END IF와 MariaDB의 단독 복합문"). MySQL은 익명 블록이 없다(1064). PostgreSQL PL/pgSQL·Oracle `SELECT … INTO 변수`,
  MySQL·MariaDB `SELECT … INTO @v`·`INTO OUTFILE`의 판단도 그대로다.
- **쓰는 곳.** `getRefusal`을 부르는 모든 길(쿼리 창, 예약 실행, 조회 쿼리, SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리, 테이블 필터, 대시보드 차트).
  Sybase·Azure SQL은 같은 방언 속성(배치 구분자)을 따른다(문서로만, 서버 없음).

### 확인 (앱 변경 320 셋째, 2026-12-12)

시작 커밋 b20f9777e9 빌드(전)와 이 변경의 빌드(후), SQL Server 2022 읽기 전용·자동 커밋 연결과 읽기·쓰기 연결, 시험용 데이터베이스 `chr_320c`.
행은 앱 밖 별도 세션으로 세었고 보낸 문장은 쿼리 관리자 기록으로 봤다. 표 위 여섯 줄의 "후"와 아래 첫 네 항목은 이 변경을 만드는 중의 빌드에서
실행했다. `SELECT … INTO`·Service Broker 규칙만 없던 빌드이고, 그 글들의 판단은 마지막 빌드와 같다(같은 글 판단만 비교, 바뀐 줄 없음).
`SELECT … INTO` 줄들의 "후"는 마지막 빌드에서 실행했다.

| 글(SQL Server, 쿼리 창 F5) | 전: 읽기 전용 | 후: 읽기 전용 | 후: 읽기·쓰기 |
|---|---|---|---|
| 첫 문장인 블록 `BEGIN INSERT … END`, 읽는 문장 뒤 블록 `SELECT 1 BEGIN INSERT … END`, `IF 1 = 1 INSERT …`, `IF 1 = 0 SELECT … ELSE INSERT …`, `IF EXISTS (…) UPDATE …` | **실행·커밋(행이 들어가거나 바뀜)** | 거절 글, 보낸 것 없음 | 실행 |
| 중첩 `IF … BEGIN IF … BEGIN INSERT … END END`, `BEGIN TRY INSERT … END TRY BEGIN CATCH … END CATCH`, CATCH 안 INSERT | **실행·커밋** | 거절 글, 보낸 것 없음 | 실행 |
| `DECLARE @i … WHILE @i < 2 BEGIN … INSERT … END`(행 둘), `WHILE (SELECT COUNT(*) …) < 1 INSERT …` | **실행·커밋** | 거절 글, 보낸 것 없음 | 실행 |
| `IF … BEGIN GOTO l END l: INSERT …`, `BEGIN l2: INSERT … END`, `SELECT 1`·GO 뒤 `IF 1 = 1 INSERT …`, `BEGIN DELETE … END` | **실행·커밋(행이 들어가거나 지워짐)** | 거절 글, 보낸 것 없음 | 실행 |
| `IF 1 = 0 SELECT 1 INSERT …`(블록 뒤 문장), `IF OBJECT_ID(…) IS NULL CREATE TABLE …`, `;`로 끝낸 `IF … INSERT …;`, `BEGIN SELECT …; UPDATE …; END;` | **실행(행·표가 생김)** | 거절 글, 보낸 것 없음 | 실행 |
| 대조: 레이블로 시작하는 `l3: INSERT …` | 거절 글 | 거절 글 | 실행 |
| `IF 1 = 1 SELECT … INTO 새 표` | **실행(표가 생김)** | 거절 글, 보낸 것 없음 | 실행(표가 생김) |
| `SELECT 1 SELECT … INTO 새 표` | 판단만: 보냄 | 거절 글, 보낸 것 없음 | 실행(표가 생김) |
| `IF 1 = 1 SELECT … INTO ##전역 임시 표` | 확인하지 않음 | 거절 글, 보낸 것 없음 | 실행 |
| `IF 1 = 1 SELECT … INTO #t … SELECT COUNT(*) FROM #t` | 확인하지 않음 | 실행 | 실행 |
| `FETCH … INTO @v` 커서 루프 | 확인하지 않음 | 실행 | 실행 |
| Service Broker `SEND ON CONVERSATION`, `RECEIVE TOP (1) * FROM`, `MOVE CONVERSATION`, `END CONVERSATION`(블록 안, 첫 문장 뒤) | 확인하지 않음 | 판단만: 거절 | 실행하지 않음 |

- 후에는 시험 표에 읽기 전용 연결이 넣은 행과 만든 표가 없다. 동적 SQL `BEGIN EXEC sp_executesql N'INSERT …' END`만 행을 넣었다(결정대로 보냄).
- 읽기 블록 23개(위 "그대로 보내는 것": IF EXISTS, PRINT, WHILE, TRY/CATCH, THROW, RAISERROR, RETURN, WAITFOR, BREAK·CONTINUE, GOTO, `FOR UPDATE OF` 커서 루프,
  CASE, MERGE JOIN 힌트, 대괄호·따옴표 이름, 문자열·주석, `EXEC p`, `EXEC('DELETE … id = -1')`, `sp_executesql`, `EXEC (@sql)`, 세션 SET, 읽는 DBCC,
  `UPDATE STATISTICS`)는 후에도 실행됐다.
- SQL 스크립트 작업: `IF 1 = 1 INSERT …`는 "읽기 전용 연결이라 …" 글로 실패, 행 없음. 읽는 `IF EXISTS … SELECT`는 성공.
- 읽기·쓰기 연결: 쓰는 블록 20개가 후에도 모두 실행됐다. 연결을 다시 연 뒤에도 `IF 1 = 1 INSERT …`는 거절, 읽는 블록은 실행.
- Service Broker 문장은 서버에서 실행하지 않았다(큐·서비스 없음). 판단만 확인했다.
- 판단만의 비교(같은 글, 전·후 빌드): 앞 작업의 머리 표 872줄, 판단 글 483줄, 다른 DB 낱말 99줄, 다른 방언 146줄, SQLite 방언 121줄과 이 변경의
  블록 글 126줄, 다른 방언 블록 9줄. 바뀐 줄은 65줄이고 모두 T-SQL 블록·조건 안이나 첫 문장 뒤에 쓰는 문장이 있는 글이 거절로 바뀐 것이다(판단 글 7줄,
  블록 글 58줄). 다른 줄 모음은 바뀐 줄이 없다.
- 감싼 글(후 빌드만): SQL Server 글 276개를 `SELECT 1 …`, `IF 1 = 1 BEGIN … END`, `IF 1 = 1 …`, `BEGIN TRY … END TRY BEGIN CATCH END CATCH`로 감싸
  판단하면 네 자리의 답이 모두 같고 그 글만 썼을 때의 답과도 같다(한 줄 주석이 블록 끝을 가린 글 하나만 다름).
- `SELECT … INTO`·Service Broker 글 72줄(후 빌드): 34줄 거절, 38줄 보냄. 거절: 표·`dbo.`·세 부분 이름·대괄호·따옴표·`##`·`[##]` 대상의
  `SELECT … INTO`(블록·조건·WHILE·TRY 안, 첫 문장 뒤, FROM 없음, 괄호 열, DISTINCT, 주석, 소문자, UNION의 첫 SELECT), 그 글만 쓴 `SELECT … INTO`
  (`#t`·`##t`·표), Service Broker 꼴, `INSERT … EXEC`, PostgreSQL `SELECT … INTO 새 표`. 보냄: 첫 문장이 아닌 자리의 `#t`·`[#t]`, `FETCH … INTO @v`,
  `SELECT @v = …`, `[into]`·`"into"` 이름, 문자열·주석·괄호 안 INTO, `FOR XML`·`FOR JSON`, 커서 선언, UNION ALL, `EXEC('… INTO …')`,
  별칭 `receive`·`send`·`move`·`conversation`, `RECEIVE 열 FROM`, 다른 방언의 `SELECT … INTO 변수`·`INTO OUTFILE`.

## 세션에만 있는 개체 (2026-12-13, 앱 변경 334)

읽기 전용 SQL Server 연결에서 로컬 임시 표(`#t`)와 표 변수(`@t`)에 중간 결과를 담는 읽는 스크립트가 거절됐다(`CREATE TABLE #t`, `INSERT INTO #t`,
`DECLARE @t TABLE … INSERT @t …`, 그 글만 쓴 `SELECT … INTO #t`). 첫 문장이 아닌 자리의 `SELECT … INTO #t`만 보냈다. 사용자 결정(2026-12-13, "허용"):
T-SQL 계열에서 세션에만 있는 개체만 쓰는 문장은 보낸다. 전역 임시 표 `##t`와, 다른 세션도 보는 것을 함께 쓰는 문장은 그대로 거절한다.

- **서버가 이름을 읽는 방법(SQL Server 2022에서 확인).**
  - 로컬 임시 표: 마지막 부분이 `#` 하나로 시작하는 이름. `#t`, `[#t]`, `"#t"`, `#`만, `#t#x`. 앞에 둘까지 붙는 데이터베이스·스키마는 무시한다
    (`tempdb..#t`, `tempdb.dbo.#t`, `dbo.#t`, `다른db.dbo.#t`, `[dbo].[#t]`; 데이터베이스가 붙으면 "Database name … ignored" 경고). 네 부분은 오류다.
    다른 세션에서는 보이지 않는다(`OBJECT_ID`가 NULL, "Invalid object name").
  - 전역 임시 표 `##t`·`[##t]`·`tempdb..##t`는 다른 세션이 보고 읽는다.
  - `[@v]`, `t#1`, `[이름 #x]`는 사용자 데이터베이스의 표다. 표 변수는 대괄호 없는 한 부분 이름 `@t`다.
  - 별칭과 CTE 이름도 `#`로 시작할 수 있다. `UPDATE #x SET … FROM 표 #x`, `DELETE #x FROM 표 #x`, `WITH #c AS (SELECT … FROM 표) UPDATE #c …`는
    그 표를 바꾼다. 같은 이름의 임시 표 `#x`가 있어도 그렇다. `@`로 시작하는 별칭과 CTE 이름은 서버가 받지 않는다.
  - 별칭 앞의 표 이름: FROM, JOIN, UPDATE, DELETE, INSERT, INTO, MERGE, TABLE, EXISTS, ON, PERCENT, STATISTICS, IDENTITY_INSERT, CROSS, OUTER, TOP, SET은
    예약어라 따옴표 없이 표 이름이 될 수 없고, APPLY와 USING은 된다. `UPDATE #x … FROM apply #x`, `… FROM dbo.using #x`, `… JOIN using #x ON …`,
    `DELETE #x FROM apply #x`는 그 표를 바꾸고 임시 표 `#x`는 그대로였다. 조인 힌트 뒤도 같다(`… INNER MERGE JOIN using #x ON …`,
    `LEFT MERGE JOIN using #x`, `INNER MERGE JOIN apply #x`, `DELETE #x FROM … INNER MERGE JOIN using #x …`). 시간 표의 `FROM 표 FOR SYSTEM_TIME AS OF '…' #x`로 `UPDATE #x`를 하면
    서버는 `#x`를 그 별칭으로 읽고 "Derived table '#x' is not updatable" 오류를 낸다(임시 표를 쓰지 않음).
- **규칙(`SQLReadOnlyCheck.writesOnlySessionLocal`).** 쓰는 개체에 대한 규칙 하나다. 문장마다 쓰는 개체를 이름이 서는 자리에서 읽는다.
  - `INSERT [TOP (n) [PERCENT]] [INTO] 이름`, `UPDATE [TOP …] 이름`, `DELETE [TOP …] [FROM] 이름`, `MERGE [TOP …] [INTO] 이름`.
  - `CREATE TABLE 이름`, `ALTER TABLE 이름`(SWITCH는 행을 다른 표로 옮기므로 아님), `TRUNCATE TABLE 이름`, `DROP TABLE [IF EXISTS] 이름[, 이름 …]`(모두).
  - `SELECT … INTO 이름`(`selectIntoTarget`), WITH는 CTE 목록 뒤의 문장.
  - 이름이 세션에만 있는 개체(`sessionLocalNameEnd`)이면 그 문장은 바꾸는 문장이 아니다. 판단이 문장을 보는 두 자리, 곧 첫 문장(파서가 형식을
    정한 문장, `isWritingFirstStatement`)과 첫 문장 뒤·블록과 조건 안·괄호 안의 머리(`hasWritingNextHead`)가 같은 규칙을 부른다. GO로 나눈 글은
    조각마다 첫 문장이다.
- **함께 쓰는 것.** 문장이 다른 곳에도 쓰면 거절한다. 첫 문장 뒤 훑기는 글 안의 모든 INTO의 대상(`OUTPUT … INTO`, 괄호 안 포함)과 괄호 바로 안의
  INSERT·UPDATE·DELETE·MERGE(`INSERT … SELECT … FROM (DELETE … OUTPUT …) d`)도 같은 규칙으로 본다. `THEN` 뒤의 MERGE 동작(`UPDATE SET`, `DELETE`,
  `INSERT (…)`·`INSERT VALUES`·`INSERT DEFAULT VALUES`, `isMergeAction`)은 표 이름 없이 MERGE의 대상을 쓰므로 머리로 보지 않는다. `THEN` 뒤에 표를
  가리키는 문장이 오면 다른 머리와 같이 판단한다. T-SQL 방언(SQL Server, Azure SQL, Sybase)에는 MERGE 말고 `THEN` 뒤에 문장이 오는 문법이 없다
  (IF에는 THEN이 없고 CASE의 THEN 뒤는 식이다).
- **보내는 것.** `#t`(위 이름 꼴 모두)와 `@t`에 쓰는 CREATE·ALTER·TRUNCATE·DROP TABLE, INSERT(`INSERT … EXEC p` 포함, 프로시저가 하는 일은 결정
  2026-12-02대로 보지 않음), UPDATE·DELETE(다른 표와 조인해도 대상이 `#t`이면), MERGE(`USING 표`), `SELECT … INTO #t`, `OUTPUT … INTO #t`·`@t`,
  CTE 뒤의 그런 문장. 첫 문장, 이어 쓴 문장, BEGIN·IF·WHILE·TRY 안, GO 뒤 어디서나 같다. 다만 시퀀스를 진행하는 문장
  (`INSERT INTO #t SELECT NEXT VALUE FOR s`, `SELECT NEXT VALUE FOR s AS n INTO #t`)은 세션에만 있는 개체만 써도 거절한다(아래 "시퀀스").
- **거절하는 것.** `##t` 꼴 모두, `[@v]`, `t#1`, `tempdb.dbo.표`, 네 부분 이름, `OUTPUT … INTO 표`나 `##t`를 함께 쓰는 문장,
  `DROP TABLE #t, 표`, `MERGE 표 USING #t`, `INSERT INTO 표 SELECT … FROM #t`, `SELECT … INTO 표 FROM #t`, `ALTER TABLE #t SWITCH TO 표`,
  괄호 안에서 표를 쓰는 문장, 세션에만 있는 개체를 쓴 뒤 표를 쓰는 문장, `THEN` 뒤에 표를 가리키는 문장.
  - 별칭이나 CTE로 쓰는 대상(`UPDATE a SET … FROM #t a`, `DELETE a FROM #t a`, `WITH c AS (SELECT … FROM #t) DELETE FROM c`): 이름이 무엇을
    가리키는지 글만으로는 풀지 않는다(애매하면 거절).
  - 글 안에서 별칭이나 CTE 이름으로도 정의된 `#` 이름(`getRedefinedNames`): `UPDATE #x … FROM 표 #x`, `… FROM 표 AS #x`, `… FROM 표 [#x]`,
    `… FROM apply #x`, `… FROM dbo.using #x`, `… JOIN using #x`, `… INNER MERGE JOIN using #x`, `… FOR SYSTEM_TIME AS OF '…' #x`, `… WITH (NOLOCK) #x`,
    `WITH #c AS (…) UPDATE #c`, `WITH d AS (…), #c (열) AS (…) DELETE FROM #c`. `#` 이름은 글이 표를 가리킨다고 보여 주는 자리에서만 표를
    가리킨다(`isTableReferencePosition`): 예약어 FROM·JOIN·UPDATE·DELETE·INSERT·INTO·MERGE·TABLE·EXISTS·ON·STATISTICS·IDENTITY_INSERT 뒤,
    CROSS·OUTER 뒤의 APPLY 뒤, MERGE 문장의 대상(과 별칭) 바로 뒤의 USING 뒤(조인·합집합 힌트 `MERGE JOIN`·`MERGE UNION`은 MERGE 문장이
    아니므로 USING 자리를 만들지 않는다, `isMergeStatement`), `TOP (n) [PERCENT]` 뒤, 쉼표 뒤, 여는 괄호 뒤. 그 밖의 자리(문자열·숫자·
    연산자·다른 낱말·닫는 괄호·따옴표 이름·점으로 이은 이름 뒤)와 `[(열)] AS (` 앞에서는 정의로 본다. 애매하면 정의로 보아 거절한다. 같은 글의
    다른 문장이 정의해도 거절한다.
- **덮지 않는 것(그대로 거절).** 표 이름이 다른 자리에 서는 `CREATE INDEX … ON #t`, `CREATE STATISTICS … ON #t`, `SET IDENTITY_INSERT #t ON`,
  `DBCC CHECKIDENT('#t')`, `BULK INSERT #t FROM …`과 임시 프로시저(`CREATE PROCEDURE #p`, `DROP PROCEDURE #p`). `EXEC #p`는 프로시저 호출이라 보낸다.
- **트랜잭션.** 보낸 문장은 읽기·쓰기 연결과 같이 실행된다. 수동 커밋 연결에서 `INSERT INTO #t` 뒤에는 열린 트랜잭션이 읽기·쓰기 연결과 같게 보인다.
- **다른 방언(바꾸지 않음).** 이름으로 임시 표를 알 수 없다. PostgreSQL·MariaDB·MySQL `CREATE TEMPORARY TABLE`과 Oracle 전역 임시 표·개인 임시 표는
  전처럼 앱이 거절한다. PostgreSQL `SELECT … INTO TEMP`는 앱이 보내고 서버가 거절한다(25006). Sybase·Azure SQL은 같은 방언 속성(배치 구분자)을
  따른다(문서로만, 서버 없음).
- **쓰는 곳.** `getRefusal`을 부르는 모든 길(쿼리 창, 예약 실행, 조회 쿼리, SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리, 테이블 필터, 대시보드 차트).
  쿼리 창의 위험한 문 확인은 따로 정한다(아래 "임시 표만 지우거나 비우는 문장"). WHERE 없는 `UPDATE #t`는 읽기·쓰기 연결에서처럼 읽기 전용 연결에서도 확인을 묻는다.

### 확인 (앱 변경 334, 2026-12-13)

시작 커밋 133fd3742e 빌드(전)와 이 변경의 빌드(후), SQL Server 2022 읽기 전용·자동 커밋 연결과 읽기·쓰기 연결, 시험용 데이터베이스 `chr_334`.
시험 표의 행은 앱 밖 별도 세션으로 세었고 보낸 문장은 쿼리 관리자 기록으로 봤다.

| 글 (읽기 전용 SQL Server) | 전 | 후 |
|---|---|---|
| `CREATE TABLE #t`, `INSERT INTO #t`, 그 글만 쓴 `SELECT … INTO #t` | 거절 글, 보낸 것 없음 | 실행 |
| `DECLARE @t TABLE … INSERT @t … SELECT … FROM @t` | 거절 글 | 실행, 행 반환 |
| 보통 스크립트(`IF OBJECT_ID('tempdb..#t') … DROP`, CREATE, INSERT … SELECT, SELECT) | 거절 글 | 실행, 3행 |
| `UPDATE #t … FROM #t JOIN 표 … WHERE`, `MERGE #t USING 표`, 이름 꼴 세 가지, `IF … BEGIN DELETE #t END`, `OUTPUT … INTO @t`, GO로 나눈 스크립트 | 거절 글 | 실행 |
| `INSERT INTO tempdb . dbo . #t …`(점 앞뒤 공백) | 거절 글 | 실행 |
| `UPDATE #x … FROM apply #x`, `UPDATE #x … FROM 표 FOR SYSTEM_TIME AS OF '…' #x`, `UPDATE #x … INNER MERGE JOIN using #x …` | (판단 없음) | 거절 글, 보낸 것 없음 |
| `INSERT INTO ##g`, `OUTPUT … INTO 표`, `UPDATE #x … FROM 표 #x`, `WITH #c AS (…) UPDATE #c`, `UPDATE a … FROM #t a`, `DROP TABLE #t, 표`, `INSERT INTO 표 SELECT … FROM #t`, `MERGE 표 USING #t`, `SELECT … INTO 표 FROM #t`, `#t` 뒤에 표를 쓰는 글, `[@v]` | 거절 글 | 거절 글, 보낸 것 없음 |

- 실행한 글 뒤에도 시험 표는 바뀌지 않았다(3행, 값 그대로). 임시 표는 그 창의 세션에서만 보였다.
- 다른 길(조회 쿼리): `SET NOCOUNT ON DECLARE @t TABLE … INSERT INTO @t SELECT … SELECT … FROM @t`는 값 3개, `UPDATE #x … FROM 표 #x …`는 거절 글.
- 수동 커밋: 읽기 전용 연결과 읽기·쓰기 연결 모두 `CREATE TABLE #t`, `INSERT INTO #t` 뒤 그 창의 트랜잭션이 열림(변경·잠금)으로 같게 보였다.
  시험 트랜잭션은 명시적으로 롤백했다.
- 읽기·쓰기 연결의 `DROP TABLE #t`, `DROP TABLE IF EXISTS #t`는 위험한 문 확인을 묻는다(확인하지 않고 닫음).
- 판단만의 비교(같은 글, 전·후 빌드): 앞 작업들의 줄 모음(머리 표 872줄, 판단 글 483줄, 다른 DB 낱말 99줄, 다른 방언 146줄, SQLite 방언 121줄,
  블록 글 126줄, 감싼 글 1104줄, 다른 방언 블록 9줄, `SELECT … INTO`·Service Broker 72줄, 실행 글 130줄)과 이 변경의 글 174줄. 바뀐 줄은 105줄이다.
  104줄은 세션에만 있는 개체만 쓰는 T-SQL 글이 거절에서 보냄으로, 또는 그런 첫 조각을 가진 GO 스크립트의 조각 판단이 바뀐 것이다. 나머지 한 줄
  `IF 1 = 1 SELECT a FROM (SELECT v AS a INTO 표 FROM t) s`는 보냄에서 거절로 바뀌었다. 괄호 안의 INTO도 보기 때문이고, 서버가 구문 오류로 받지 않는 글이다.
  별칭·CTE 글 28줄, 표를 가리키는 자리·`THEN` 뒤 문장 글 57줄, 조인 힌트 `MERGE JOIN` 글 14줄은 후 빌드에서만 판단했다: 보내야 할 글(보통 스크립트,
  `DROP TABLE #a, #b`, `FROM 표 r, #t`, `MERGE #t USING #s`, `MERGE #t AS t USING 표 AS s`, `INSERT TOP (2) INTO #t`, `(#t JOIN #u ON …)`,
  `CROSS APPLY`, `#t INNER MERGE JOIN 표`, `OPTION (MERGE JOIN)`, 이름 꼴)은 보내고, `apply`·`using`·문자열·`WITH (NOLOCK)`·`TABLESAMPLE (…)`·
  `MERGE JOIN using` 뒤의 `#x`와 `THEN` 뒤에 표를 가리키는 문장은 거절한다.
- 다른 방언: PostgreSQL·MariaDB·MySQL·Oracle·SQLite의 임시 표 글은 전·후 모두 거절 글이다. PostgreSQL `SELECT … INTO TEMP`는 앱이 보내고 서버가 거절한다(25006).
- Sybase·Azure SQL은 서버가 없어 확인하지 못했다. 시험 데이터베이스와 표는 지우고 카탈로그에서 없음을 확인했다.

## 시퀀스 (2026-12-13, 앱 변경 335)

읽기 전용 연결에서 시퀀스를 진행하거나 값을 정하는 `SELECT`를 보냈다. 판단(`SQLReadOnlyCheck.isWriting`)은 문장의 머리, 형식, 쓰는 개체만 보고
식 안의 시퀀스 함수는 보지 않았기 때문이다. SQL Server는 드라이버의 읽기 전용 설정을 서버에 전하지 않고, Oracle은 `setReadOnly(true)`를 받아도
서버에서 막지 않아 시퀀스가 진행됐다. PostgreSQL·MariaDB는 세션이 읽기 전용이라 서버가 거절했다(25006, 1792). 사용자 결정(2026-12-11): 데이터,
개체, 설정을 바꾸는 문장은 거절하고, 시퀀스 진행과 값 정하기는 개체를 바꾸는 것이다. 다른 세션이 그 값을 보고 롤백으로 되돌아가지 않는다.
결정 2026-12-02는 그대로다. `EXEC`, `CALL`, 프로시저·사용자 함수 호출, 동적 SQL 문자열은 보낸다.

- **규칙(`SQLReadOnlyCheck.advancesSequence`).** 코드가 시퀀스를 진행하거나 값을 정하는 문장은 바꾸는 문장이다. 판단에 더한 규칙 하나이고
  문장 전체를 한 번 읽는다. 그래서 선택 목록, WHERE, 하위 쿼리, CTE, VALUES, 창 함수의 `ORDER BY`, 구분자 없이 이어 쓴 문장, T-SQL
  `IF`·`BEGIN … END`·`WHILE`·`TRY` 안, `DECLARE @v = …`, `SET @v = …`, 실행 주석(`/*! … */`) 안 어디서나 같다. 세션에만 있는 개체만 쓰는
  문장도 시퀀스를 진행하면 거절한다.
  - 무엇이 코드인지는 방언 자신의 읽기로 정한다. SQL 편집기와 스크립트 파서가 쓰는 나눔(`SQLPartitionScanner`)이다. 방언이 문자열과 따옴표 이름에 쓰는
    문자(`getStringQuoteStrings`, `getIdentifierQuoteStrings`, 다른 쓰임이 없으면 `"…"`는 따옴표 이름)와 이스케이프 문자, 방언의 주석, 방언 규칙
    (Oracle `q'[…]'`·`nq'…'`, PostgreSQL `E'…'`, `$$…$$`·`$태그$…$태그$`는 늘 문자열)을 따른다. 방언이 따옴표로 쓰지 않는 문자는 코드다:
    PostgreSQL의 `[`는 첨자라 `ARRAY[nextval('s')]`를 거절한다. 따옴표 이름 문자를 내지 않는 방언에서는 `"…"`만 따옴표 이름이고 `` ` ``·`[`는 코드다.
    T-SQL·MySQL·MariaDB에는 q 문자열이 없어 `q'x'`는 낱말 q와 문자열이다.
  - 따옴표 이름은 서버가 같은 이름으로 읽는 곳에서만 그 이름이다. 따옴표 없는 이름을 한 가지 대소문자로 저장하는 방언(PostgreSQL 소문자,
    Oracle 대문자, `storesUnquotedCase`)에서 그 꼴일 때만 그렇다.
  - 실행하지 않는 머리는 ANALYZE 없는 `EXPLAIN`·`DESCRIBE`·`DESC`뿐이다. MariaDB `ANALYZE`는 뒤의 문장을 실행하므로(`ANALYZE SELECT (…)`,
    `ANALYZE FORMAT=JSON SELECT …` 모두 진행) 다른 문장처럼 읽는다. 다른 서버의 `ANALYZE` 뒤에는 표가 오므로 형식이 없다.
- **형식(서버가 그렇게 읽는 곳에서만).**

  | 형식 | 읽는 서버 | 판단 |
  |---|---|---|
  | `NEXT VALUE FOR 이름` | SQL Server, MariaDB(표준) | 모든 방언. PostgreSQL·Oracle·MySQL은 구문 오류라 다른 뜻이 없다 |
  | `nextval(…)`, `setval(…)`(따옴표 없음, `pg_catalog.` 붙은 꼴) | PostgreSQL, MariaDB | 함수 목록에 그 이름이 있는 방언(PostgreSQL과 그 위의 방언)과 MySQL 계열 방언(MariaDB도 씀, 실행 주석으로 안다) |
  | `이름.NEXTVAL`(`스키마.이름.NEXTVAL`, `이름.NEXTVAL@링크`) | Oracle, MariaDB의 Oracle 모드 | 그 이름이 문장의 표 자리에 서지 않을 때. 서면 표나 표 별칭이고 NEXTVAL은 열이다 |

  - 표 자리(`getTablePositionNames`): FROM 목록에서 표 이름의 마지막 부분과, 표나 파생 표 뒤의 별칭(`AS` 포함). CTE는 FROM에서 그 이름으로 쓰인다.
    FROM·JOIN·APPLY는 쿼리가 서는 자리에서만 FROM 목록을 연다. 문장 단계와, `SELECT`·`WITH`로 시작하는 괄호(그 앞에 여는 괄호가 더 있어도 됨,
    `opensQuery`)다. 함수 안의 FROM(`EXTRACT(YEAR FROM x)`, `TRIM(' ' FROM x)`, `SUBSTRING(x FROM 1 FOR 2)`, `OVERLAY(… FROM …)`)과
    `IS [NOT] DISTINCT FROM` 뒤에는 식이 온다. 목록은 WHERE·GROUP·ORDER·ON·UNION·FOR 같은 낱말, Oracle `AS OF`·`VERSIONS`, 그 괄호 단계의 끝에서 끝난다.
    스키마(뒤에 점), 함수 이름(뒤에 괄호), 조인과 표 옵션 낱말(LEFT·INNER·CROSS·NATURAL·LATERAL·ONLY·SAMPLE·PARTITION·USE INDEX 등)은 표가 아니다.
    그래서 `SELECT c.nextval FROM 표 c`, `SELECT 표.nextval FROM 표`, `스키마.표`를 쓴 꼴, 조인한 표, `FROM (SELECT 1 AS nextval) c`,
    `WITH c AS (…) SELECT c.nextval FROM c`, 바깥 FROM의 별칭을 쓰는 하위 쿼리 `SELECT (SELECT c.nextval FROM dual) FROM 표 c`는 보낸다.
    `SELECT s.NEXTVAL, EXTRACT(YEAR FROM s) FROM 표`, `TRIM(' ' FROM s)`처럼 이름이 함수 안 FROM 뒤에만 서면 거절한다(Oracle에서 열 `s`와 시퀀스 `s`가
    함께 있으면 진행한다).
  - 이름이 열, 열 별칭, 스키마, 함수, 변수로만 쓰이면 표를 보여 주지 않으므로 시퀀스로 본다. Oracle에서 `SELECT s.NEXTVAL AS s FROM dual`,
    `SELECT s.NEXTVAL s FROM dual`, `SELECT s.NEXTVAL, t.s FROM (…) t`, 변수 `s`가 있는 PL/SQL 블록의 `system.s.NEXTVAL`은 시퀀스를 진행한다.

  - 다른 스키마로 한정한 `nextval`·`setval`(PostgreSQL `스키마.nextval(…)`, MariaDB `db.nextval(…)`)은 사용자 함수라 보낸다. MariaDB에서 백틱으로
    감싼 `` `nextval`(…) ``도 저장 함수다.
  - `PREVIOUS VALUE FOR`, `currval`, `lastval`, `이름.CURRVAL`, `SELECT last_value FROM 시퀀스`, `sys.sequences`, `pg_sequences`,
    `user_sequences`는 읽는 것이라 보낸다.
  - `NEXTVAL FOR`(DB2·Informix)는 네 서버 모두 구문 오류라 판단하지 않는다.
- **거절하는 것(읽기 전용 연결).** 위 형식이 코드에 든 문장. 예: SQL Server `SELECT NEXT VALUE FOR s`, `DECLARE @v bigint = NEXT VALUE FOR s`,
  `IF … SELECT NEXT VALUE FOR s`, `INSERT INTO #t SELECT NEXT VALUE FOR s`, `SELECT NEXT VALUE FOR s AS n INTO #t`, `UPDATE #t SET n = NEXT VALUE FOR s`.
  PostgreSQL `SELECT nextval('s')`, `pg_catalog."nextval"('s')`, `setval('s', 100)`, `EXPLAIN ANALYZE SELECT nextval('s')`. MariaDB `NEXTVAL(s)`,
  `setval(s, 100)`, `ANALYZE SELECT NEXT VALUE FOR s`, `SET STATEMENT … FOR SELECT NEXT VALUE FOR s`. Oracle `SELECT s.NEXTVAL FROM dual`,
  `s."NEXTVAL"`, `SELECT s.NEXTVAL AS s FROM dual`, `q'[it's]'` 뒤의 `s.NEXTVAL`, PL/SQL 블록 안의 `s.NEXTVAL`. PostgreSQL `ARRAY[nextval('s')]`,
  `E'it\'s'` 뒤의 `nextval('s')`. 서버가 이미 거절하는 PostgreSQL·MariaDB도 앱이 같은 글로 먼저 거절한다. 서버 거절은 그 뒤의 둘째 막이다.
- **보내는 것.** 시퀀스를 읽는 문장, 문자열·주석·따옴표 이름 안의 낱말, 열이나 별칭 이름 `nextval`·`setval`, 다른 스키마의 같은 이름 사용자 함수,
  Oracle 사용자 함수 `setval(…)`, ANALYZE 없는 `EXPLAIN`, Oracle `EXPLAIN PLAN … FOR`.
- **알려진 한계(글에 보이지 않는 것, 결정 2026-12-02대로 보냄).** `EXEC sp_sequence_get_range`, `EXEC('…')`, `sp_executesql`, 프로시저와
  안에서 시퀀스를 진행하는 사용자 함수(`SELECT f()`), PostgreSQL `DO $$ … $$` 본문, Oracle `EXECUTE IMMEDIATE '…'`. PostgreSQL·MariaDB에서는
  서버가 읽기 전용 세션이라 이것도 거절한다. SQL Server·Oracle에서는 진행된다.
- **두 가지로 읽히는 꼴.**
  - MySQL(시퀀스 없음)의 저장 함수 `nextval(…)`·`setval(…)`: MySQL과 MariaDB가 한 방언이라 MariaDB의 내장 함수로 읽어 거절한다. MySQL에서는 사용자
    함수 호출이다(결정 2026-12-02대로라면 보낼 것). `db.nextval(…)`로 한정하면 보낸다.
  - 표 자리가 아닌 이름의 열 `NEXTVAL`은 시퀀스로 보아 거절한다. PL/SQL 레코드의 필드(`r.nextval`, `r`이 `표%ROWTYPE` 변수), T-SQL `OUTPUT inserted.nextval`,
    PostgreSQL `excluded.nextval`처럼 FROM 목록 없이 쓰는 이름이 그렇다(뒤의 둘은 이미 바꾸는 문장). Oracle `AS OF …`·`VERSIONS …` 뒤의 별칭, 열 목록을 붙인
    별칭(`AS g(x)`), 조인·옵션 낱말과 같은 이름의 표나 별칭도 표로 보지 않아 그 `NEXTVAL` 열을 거절한다.
  - 첫 문장이 실행하지 않는 `EXPLAIN`이면 그 문장 전체를 보낸다. 스크립트는 `;`로 나눈 뒤 문장마다 판단하므로 `EXPLAIN …; SELECT nextval(…)`의
    둘째 문장은 거절한다.
- **다른 것.** Chromite Agent의 읽기 분류(`AgentSqlClassifier.classify`)는 이 판단(`hasWritingStatement`)을 물어, 여기서 바꾸는 문장인 글은
  읽기가 아니다([ai-agent.md](ai-agent.md) "읽기 판정과 다른 길의 판단"). 쿼리 창의 위험한 문장 확인(`isDrop`)은 바뀌지 않는다.

### 확인 (앱 변경 335, 2026-12-13)

시작 커밋 889537dc6a 빌드(전)와 이 변경의 빌드(후). SQL Server 2022, PostgreSQL, MariaDB, Oracle 읽기 전용·자동 커밋 연결과 읽기·쓰기 연결,
시험용 시퀀스·표·함수 `chr_335_*`. 시퀀스 값은 카탈로그(`sys.sequences.current_value`, `last_value`, `next_not_cached_value`,
`user_sequences.last_number`)로 봤고, 보낸 문장은 쿼리 관리자 기록으로 봤다.

| 읽기 전용 연결 | 전 | 후 |
|---|---|---|
| SQL Server `SELECT NEXT VALUE FOR s`, `CREATE TABLE #t … INSERT INTO #t SELECT NEXT VALUE FOR s …` | 실행, 값 진행 | 거절 글, 보낸 것 없음, 값 그대로 |
| PostgreSQL `nextval('s')`, `setval('s', 500)`, `pg_catalog."nextval"('s')` | 보냄, 서버 거절(25006), 값 그대로 | 거절 글, 보낸 것 없음, 값 그대로 |
| MariaDB `NEXT VALUE FOR s`, `nextval(s)`, `ANALYZE SELECT NEXT VALUE FOR s` | 보냄, 서버 거절(1792), 값 그대로 | 거절 글, 보낸 것 없음, 값 그대로 |
| Oracle `SELECT s.NEXTVAL FROM dual`, `"S"."NEXTVAL"` | 실행, 값 진행 | 거절 글, 보낸 것 없음, 값 그대로 |
| Oracle `SELECT s.NEXTVAL AS s FROM dual`, `SELECT q'[it's]' x, s.NEXTVAL FROM dual` | 실행, 값 진행 | 거절 글, 보낸 것 없음, 값 그대로 |
| MariaDB `ANALYZE SELECT 1, nextval(s)`, `ANALYZE FORMAT=JSON SELECT 1, nextval(s)` | 보냄, 서버 거절(1792) | 거절 글, 보낸 것 없음, 값 그대로 |
| PostgreSQL `SELECT ARRAY[nextval('s')]`, `SELECT E'it\'s' AS a, nextval('s')` | 보냄, 서버 거절(25006) | 거절 글, 보낸 것 없음, 값 그대로 |
| Oracle `SELECT s.NEXTVAL, EXTRACT(YEAR FROM s) FROM 표`, `SELECT s.NEXTVAL, TRIM(' ' FROM s) FROM 표`(열 `s`가 있는 표) | 실행, 값 진행 | 거절 글, 보낸 것 없음, 값 그대로 |
| 시퀀스·카탈로그 읽기, 열 `nextval`·`setval`, 문자열·주석·`$$…$$` 안의 낱말, 다른 스키마의 사용자 함수, `PREVIOUS VALUE FOR`, `EXPLAIN SELECT nextval(…)`, 시퀀스 없는 `#t` 스크립트, Oracle `SELECT c.nextval FROM 표 c`·`SELECT (SELECT c.nextval FROM dual) FROM 표 c`·`SELECT c.nextval, EXTRACT(YEAR FROM c.d) FROM 표 c`·`q'[x', s.NEXTVAL, ']'`, PostgreSQL `ARRAY['nextval(…)']` | 실행 | 실행 |

- 읽기·쓰기 연결에서 서버가 하는 일: Oracle `SELECT s.NEXTVAL AS s FROM dual`, `SELECT s.NEXTVAL s FROM dual`, `SELECT s.NEXTVAL, t.s FROM (…) t`,
  `SELECT system.s.NEXTVAL FROM dual`, 변수 `s`가 있는 블록의 `system.s.NEXTVAL`, `q'[it's]'`·`q'{…}'`·`nq'<…>'`·`q'!…!'`·`q'(…)'` 뒤의 `s.NEXTVAL`은
  진행하고, `q'[x', s.NEXTVAL, ']'`는 문자열만 돌려준다. 변수 `s`로 `s.NEXTVAL`을 쓰면 PLS-00487, WHERE의 `s.CURRVAL`은 ORA-02287이다. `FROM 표 AS c`는
  Oracle이 받지 않는다(ORA-03048). MariaDB `ANALYZE SELECT (NEXT VALUE FOR s)`, `ANALYZE SELECT 1, nextval(s)`, `ANALYZE SELECT * FROM (SELECT nextval(s) n) x`,
  `ANALYZE FORMAT=JSON SELECT …`은 진행하고 `EXPLAIN FORMAT=JSON SELECT …`은 진행하지 않는다(읽기 전용 세션에서는 서버가 1792로 거절). PostgreSQL
  `ARRAY[nextval('s')]`, `(ARRAY[1,2])[nextval('s')]`, `E'it\'s'`·`'C:\'` 뒤의 `nextval('s')`는 진행한다(`standard_conforming_strings` on).
  Oracle에서 시퀀스와 같은 이름의 열 `s`가 있는 표로 `SELECT s.NEXTVAL, EXTRACT(YEAR FROM s) FROM 표`, `TRIM(' ' FROM s)`, `TRIM(BOTH '2' FROM s)`는
  진행하고, `IS DISTINCT FROM`(ORA-00908)과 `SUBSTRING(… FROM …)`(ORA-00907)은 받지 않는다. 열 `nextval`이 있는 표 `c`로
  `SELECT (SELECT c.nextval FROM dual) FROM 표 c`와 `SELECT c.nextval, EXTRACT(YEAR FROM c.d) FROM 표 c`는 열 값을 돌려주고 시퀀스는 그대로다.

- 다른 길(조회 쿼리): SQL Server와 Oracle에서 시퀀스를 진행하는 글은 거절 글, 카탈로그를 읽는 글은 값 1개. 값은 그대로였다.
- 읽기·쓰기 연결: 네 서버 모두 같은 진행 글이 실행되고 값이 진행됐다.
- 읽기 전용 PostgreSQL에서 `pg_advisory_lock`·`set_config`·`pg_terminate_backend`는 서버가 실행하고 `lo_unlink`는 서버가 거절한다. MariaDB `GET_LOCK`과
  `LAST_INSERT_ID(식)`은 실행된다. 이 변경은 이 함수들을 판단하지 않았다(전·후 같음). `pg_terminate_backend`는 아래 "내장 함수"에서 거절한다.
  SQL Server `DBCC CHECKIDENT … NORESEED`는 값을 읽기만 하고, RESEED와
  `SET IDENTITY_INSERT`는 전처럼 거절한다.
- 판단만의 비교(같은 글, 전·후 빌드): 앞 작업들의 줄 모음(머리 표 872줄, 판단 글 483줄, 다른 DB 낱말 99줄, 다른 방언 146줄, SQLite 방언 121줄, 블록 글
  126줄, 감싼 글 1104줄, 다른 방언 블록 9줄, `SELECT … INTO`·Service Broker 72줄, 실행 글 130줄, 세션에만 있는 개체 글 174줄, 별칭 글 28줄, 검토 글 57줄,
  조인 힌트 글 14줄)과 이 변경의 글 279줄. 바뀐 줄은 136줄이고 모두 보냄에서 거절로 바뀌었다. 앞 모음에서는 `SELECT NEXT VALUE FOR 시퀀스` 한 줄이다.
  이 변경의 글에서 바뀐 135줄은 모두 위 형식이 코드에 든 글이다. 대부분 그 서버에서 시퀀스를 진행하거나 값을 정한다. 서버가 오류로 답하는 글
  (SQL Server·Oracle의 WHERE·하위 쿼리·CTE·VALUES 자리, SQL Server·PostgreSQL `s.nextval`, PostgreSQL·Oracle·MySQL `NEXT VALUE FOR`, Oracle에서 변수로
  쓴 `s.NEXTVAL`)도 거절 글이 된다. MySQL 사용자 함수 `nextval(1)`·`setval(1, 2)`와 PL/SQL 레코드 필드 `r.nextval`은 위 "두 가지로 읽히는 꼴"이다.
  함수 안의 FROM(`EXTRACT`, `TRIM`, `SUBSTRING`, `OVERLAY`)과 `IS [NOT] DISTINCT FROM` 뒤에 시퀀스와 같은 이름을 쓴 글도 거절 글이 된다.
  보내는 글(표 자리의 별칭·표 이름·파생 표·CTE·조인, 바깥 쿼리 별칭을 쓰는 하위 쿼리, 별칭 열을 함수 안 FROM에 쓴 글, 문자열·따옴표 이름·q 문자열·
  `E'…'` 안의 형식, ANALYZE 없는 EXPLAIN·DESCRIBE)은 전·후 모두 보낸다.
- 시험 시퀀스, 표, 함수, 데이터베이스는 지우고 카탈로그에서 없음을 확인했다.

## 내장 함수 (2026-12-14, 앱 변경 338)

읽기 전용 PostgreSQL 연결에서 `SELECT pg_terminate_backend(pid)`를 보냈고, 서버는 읽기 전용 트랜잭션에서도 그것을 실행해 다른 세션이 끝났다. 같은 일의
문장 꼴(`KILL`)은 이미 거절한다. 판단(`SQLReadOnlyCheck.isWriting`)이 문장 안에서 보는 함수가 시퀀스 함수뿐이라, 그 밖의 함수를 부르는 `SELECT`는 무엇을
부르든 읽는 문장이었기 때문이다. 사용자 결정(2026-12-14): 다른 세션을 끝내거나 취소하는 내장 함수는 거절하고, 잠그는 함수는 보낸다. 결정 2026-12-11(서버
명령의 선)과 2026-12-02(글에 보이지 않는 호출은 보냄)는 그대로다.

- **규칙(`SQLReadOnlyCheck.callsServerFunction`).** 코드가 다른 세션을 끝내거나 그 문장을 취소하는 내장 함수, 또는 이 판단이 거절하는 서버 명령과
  같은 일을 하는 내장 함수를 부르는 문장은 바꾸는 문장이다. 시퀀스 규칙과 같은 자리(`isWriting`)에서 문장 전체의 코드를 한 번 읽는다
  (`getCodeTokens`, 위 "시퀀스"). 그래서 선택 목록, WHERE, 하위 쿼리, CTE, `VALUES`, `ORDER BY`, `LATERAL`, FROM의 함수, `CREATE TABLE … AS`, 실행 주석
  안 어디서나 같다. ANALYZE 없는 `EXPLAIN`은 실행하지 않아 보내고(`explainsWithoutRunning`, 시퀀스와 같은 답), `EXPLAIN ANALYZE`는 거절한다.
- **이름은 서버 계열마다 데이터로 둔다**(`POSTGRESQL_SERVER_FUNCTIONS`, `MYSQL_SERVER_FUNCTIONS`). 서버가 그 이름을 내장 함수로 읽는 곳에서만 판단한다.
  - PostgreSQL 계열: 함수 목록에 이 이름 가운데 하나가 있는 방언(PostgreSQL과 그 위의 방언). 따옴표 없는 호출과 `pg_catalog.`으로 한정한 호출, 소문자로
    쓴 따옴표 이름(`"pg_terminate_backend"(…)`)이다. 다른 스키마로 한정하면(`app.pg_terminate_backend(1)`) 사용자 함수라 보낸다. 대문자 따옴표 이름은
    서버가 다른 이름으로 읽는다(함수 없음).
  - MySQL 계열: 실행 주석이 있는 방언(MySQL, MariaDB, TiDB). 한정하지 않은 호출이고, 따옴표(`` ` ``)를 붙이거나 대소문자가 달라도 서버는 같은 함수로
    부른다. 데이터베이스로 한정하면(`db.innodb_set_open_files_limit(…)`) 저장 함수라 보낸다.

  | 서버 | 함수 | 같은 일의 명령·결정 |
  |---|---|---|
  | PostgreSQL | `pg_terminate_backend`, `pg_cancel_backend` | `KILL`(다른 세션을 끝내거나 그 문장을 취소, 결정 2026-12-14) |
  | PostgreSQL | `pg_reload_conf`, `pg_rotate_logfile` | 서버 설정 다시 읽기(`RECONFIGURE`, `SET GLOBAL`), 로그 파일 바꾸기(`FLUSH LOGS`) |
  | PostgreSQL | `pg_switch_wal`, `pg_create_restore_point`, `pg_backup_start`, `pg_backup_stop` | WAL·백업 제어(`FLUSH`, `BACKUP`) |
  | PostgreSQL | `pg_promote`, `pg_wal_replay_pause`, `pg_wal_replay_resume`, `pg_create_physical_replication_slot`, `pg_create_logical_replication_slot`, `pg_drop_replication_slot`, `pg_copy_physical_replication_slot`, `pg_copy_logical_replication_slot`, `pg_logical_slot_get_changes`, `pg_logical_slot_get_binary_changes`, `pg_replication_slot_advance`, `pg_sync_replication_slots`, `pg_replication_origin_create`, `pg_replication_origin_drop`, `pg_replication_origin_advance` | 승격과 복제 명령(복제 슬롯·원점을 만들고 지우고 진행) |
  | PostgreSQL | `pg_notify` | `NOTIFY` |
  | PostgreSQL | `brin_summarize_new_values`, `brin_summarize_range`, `brin_desummarize_range`, `gin_clean_pending_list` | `VACUUM`이 하는 인덱스 정리(`VACUUM`, `REINDEX`) |
  | PostgreSQL | `pg_import_system_collations` | `CREATE COLLATION` |
  | MySQL | `asynchronous_connection_failover_add_source`, `…_delete_source`, `…_add_managed`, `…_delete_managed`, `…_reset` | `CHANGE REPLICATION SOURCE`(복제 채널의 원본 목록) |
  | MySQL | `innodb_redo_log_archive_start`, `innodb_redo_log_archive_stop` | `BACKUP`(백업을 위한 redo 로그 보관) |
  | MySQL | `innodb_set_open_files_limit` | `SET GLOBAL innodb_open_files`(`SET`으로는 서버가 받지 않고 이 함수로만 바꾼다) |

  SQL Server와 Oracle에는 이런 내장 함수가 없다. 세션 끝내기는 `KILL`, `ALTER SYSTEM KILL SESSION` 문장이고(이미 거절), 서버 일을 하는 나머지는
  `sp_*`·`xp_*`·`DBMS_*` 프로시저 호출이라 결정 2026-12-02대로 보낸다. MariaDB에도 없다(함수 플러그인은 `inet_*`·`uuid` 같은 계산 함수뿐).
- **보내는 것.** 잠그기만 하는 함수(`pg_advisory_lock`·`…_shared`·`…_xact_lock`·`pg_try_advisory_…`·`pg_advisory_unlock…`, `GET_LOCK`, `RELEASE_LOCK`,
  `RELEASE_ALL_LOCKS`, `IS_FREE_LOCK`), 통계만 쓰는 함수(`pg_stat_reset…`, `pg_stat_clear_snapshot`), 자기 세션만 바꾸는 함수(
  `set_config`, `pg_sleep`, `pg_export_snapshot`, `LAST_INSERT_ID(식)`, `SLEEP`), 세션 목록 읽기(`pg_stat_activity`, `SHOW PROCESSLIST`,
  `sys.dm_exec_sessions`, `v$session`), 문자열·주석·`$$…$$` 안의 이름, 같은 이름의 열·별칭, 다른 스키마의 같은 이름 사용자 함수, 호출하지 않은 이름
  (`'pg_terminate_backend'::regproc`). 안에서 세션을 끝내는 프로시저·사용자 함수(`SELECT 내_함수(pid)`), `DO $$ … $$`, 동적 SQL은 글에 보이지 않아
  보낸다(알려진 한계, 결정 2026-12-02).
- **더하지 않은 함수(어느 쪽인지 두 결정으로 정해지지 않거나 서버로 확인하지 못함).**
  - PostgreSQL `lo_create`·`lo_unlink`·`lo_import` 같은 큰 개체 함수: 데이터를 바꾸지만 서버가 읽기 전용 트랜잭션에서 거절한다("cannot execute lo_create()
    in a read-only transaction").
  - PostgreSQL `pg_log_backend_memory_contexts`(다른 세션의 메모리 사용을 서버 로그에만 씀), `pg_logical_emit_message`(논리 디코딩에 메시지를 씀),
    `pg_log_standby_snapshot`(WAL에 스냅숏 기록), `pg_replication_origin_session_setup`·`pg_replication_origin_xact_setup`(자기 세션·트랜잭션을 원점의
    재생으로 표시): 거절하는 명령과 같은 일인지 정해지지 않는다.
  - PostgreSQL 14 이하의 이름 `pg_start_backup`·`pg_stop_backup`, 9.6 이하의 `pg_switch_xlog`·`pg_xlog_replay_pause`: 시험 서버(17)에 없어 확인하지 못했다.
  - MySQL `innodb_redo_log_archive_flush`, `innodb_redo_log_sharp_checkpoint`, `innodb_redo_log_consumer_register`·`…_unregister`·`…_advance`: 서버가
    등록한 함수지만 참조 설명서에 없다. Group Replication 플러그인의 `group_replication_*` 함수: 시험 서버에 플러그인이 없다.
- **두 가지로 읽히는 꼴.**
  - PostgreSQL에서 한정하지 않은 이름은 검색 경로에서 `pg_catalog`보다 앞에 둔 스키마에 같은 이름 함수가 있으면 그 사용자 함수다
    (`SET search_path = app, pg_catalog`). 글에 보이지 않으므로 내장 함수로 보아 거절한다.
  - MariaDB에는 MySQL의 이 함수들이 없어 한정하지 않은 같은 이름은 저장 함수를 부른다. MySQL과 MariaDB가 한 방언이라 거절한다.
- **다른 것.** Chromite Agent의 읽기 분류는 이 판단(`hasWritingStatement`)을 묻으므로 이런 문장은 에이전트에게도 읽기가 아니다
  ([ai-agent.md](ai-agent.md) "읽기 판정과 다른 길의 판단"). 에이전트의 `killSession` 도구는 이 판단을 묻지 않는 다른 길이라 바뀌지 않는다. 쿼리 창의
  위험한 문장 확인(DROP, WHERE 없는 UPDATE·DELETE, TRUNCATE)은 바뀌지 않는다.

### 확인 (앱 변경 338, 2026-12-14)

시험 서버: PostgreSQL 17, MariaDB 11.8, MySQL 8.4, SQL Server 2022, Oracle 23 Free. 끝내거나 취소한 세션은 모두 시험하려고 따로 연 세션이다.

- 서버가 실행하는지: 읽기 전용 트랜잭션(`transaction_read_only = on`)의 PostgreSQL 세션에서 `pg_terminate_backend(따로 연 세션)`는 그 세션을 끝냈고
  (57P01), `pg_cancel_backend`는 그 세션의 `pg_sleep`을 취소했다(57014, 세션은 남음). `brin_summarize_new_values`·`brin_summarize_range`·
  `brin_desummarize_range`·`gin_clean_pending_list`·`pg_notify`·`pg_import_system_collations`도 시험 개체에 실행됐다. 서버 전체에 미치는 함수(설정
  다시 읽기, 로그 바꾸기, WAL·백업, 승격·재생, 복제 슬롯·원점, MySQL의 복제 원본·redo 로그 보관·`innodb_set_open_files_limit`)는 실행하지 않았다. 각
  서버 설명서와 판단만 본 결과가 근거다.
- 서버가 이름을 읽는 방식: PostgreSQL에서 다른 스키마로 한정하면 그 스키마의 함수, 대문자 따옴표 이름은 함수 없음, 소문자 따옴표 이름과 대문자로 쓴
  이름은 내장 함수였다. `EXPLAIN`은 함수를 실행하지 않고 `EXPLAIN ANALYZE`는 실행했다. MySQL은 같은 이름 저장 함수를 만들면 "부르려면 스키마로
  한정해야 한다"고 알리고, 백틱·대소문자·이름 뒤 공백이 있어도 서버 함수를 불렀다.
- 판단만 본 줄(앞 변경들의 줄 모음 3,714줄과 이 변경의 232줄, 에이전트 분류 17줄)을 변경 전후 빌드에서 비교했다. 바뀐 줄은 위 목록의 함수를 부르는
  줄뿐이다: 앞 모음 1줄(`SELECT pg_terminate_backend(0), pg_cancel_backend(0)`), 이 변경의 94줄(보냄 → 거절), 에이전트 분류 6줄(읽기 → 쓰기).
  위험한 문장 확인 결과는 한 줄도 바뀌지 않았다. 함수 목록 밖의 함수, 다른 스키마·저장 함수, 열·별칭·문자열·주석, ANALYZE 없는 EXPLAIN, 세션 목록
  읽기, SQL Server·Oracle·SQLite 연결의 같은 글은 보낸다(전·후 같음).
- 앱에서(읽기 전용 PostgreSQL): 변경 전에는 쿼리 창의 `SELECT pg_terminate_backend(따로 연 세션)`이 보내져(Query Manager에 사용자 문장) 그 세션이
  끝났고, 에이전트 `runReadOnlySql`도 같은 문장을 실행해 세션을 끝냈다. 변경 뒤에는 쿼리 창(선택 목록, WHERE)과 매개 변수의 조회 쿼리가
  "읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다."로 거절하고 Query Manager에 사용자 문장이 없으며 그 세션은 살아 있었다. 에이전트
  `runReadOnlySql`은 INVALID, `getActualPlan`은 READ_ONLY로 거절했다. `pg_advisory_lock`·`pg_advisory_unlock`, ANALYZE 없는 `EXPLAIN`, 세션 목록을 읽는
  조회 쿼리는 보냈다. 읽기·쓰기 PostgreSQL 연결에서는 쿼리 창의 같은 문장이 그대로 실행되어 따로 연 세션이 끝났고, 에이전트 `runSql`은 쓰기 도구로
  사용자에게 물었다(전과 같음).

## PL/SQL 블록 안의 문장 (2026-12-14, 앱 변경 341)

읽기 전용 Oracle 연결에서 익명 PL/SQL 블록(`BEGIN INSERT …; END;`, `DECLARE … BEGIN … END;`)이 보내져 실행·커밋됐다. 블록은 스크립트 파서가 한 문장으로
주고, JSQLParser는 형식을 주지 않거나 `Block`으로 읽으며, 그 머리(BEGIN, DECLARE, 레이블)는 쓰는 머리가 아니다. 첫 문장 뒤를 보는 판단
(`hasWritingNextStatement`)은 T-SQL에만 있어 블록 안의 문장은 어느 판단도 보지 않았다(`SQLReadOnlyCheck.isWriting`). 사용자 결정(2026-12-14): 블록 안에
글로 보이는 쓰는 문장은 블록 밖의 같은 문장처럼 거절한다. 2026-12-12에 T-SQL에서 막은 것과 같은 틈이다. 결정 2026-12-02(호출과 동적 SQL은 보냄)와
2026-12-11(잠그거나 통계·계획만 쓰는 문장은 보냄)은 그대로다.

- **규칙(`SQLReadOnlyCheck.getBlockStatements`).** PL/SQL 계열 방언의 익명 블록 안의 SQL 문장을 블록에 쓴 그대로 잘라, 블록 밖과 같은 판단
  (`isWriting`: 머리, 예외, 시퀀스, 내장 함수)과 읽기·쓰기 전환 판단(`isReadWriteSwitch`)에 넘긴다. 쓰는 낱말 목록이 따로 없고 거절 글도 같다.
  - 방언은 방언 모델로 안다. 하위 프로그램의 선언을 AS·IS로 여는 방언(`SQLDialect.getInnerBlockPrefixes`가 있음)이 그 계열이다: Oracle, Altibase(ShardSphere도 이
    방언), YashanDB. 이 방언에서 BEGIN·DECLARE는 늘 블록이다. PostgreSQL·MySQL·MariaDB·SQLite의 BEGIN은 트랜잭션 시작이고 뒤의 문장은 따로 요소가 되며,
    이 방언들에는 이 값이 없다.
  - 블록은 첫 낱말이 BEGIN·DECLARE이거나 레이블 `<<이름>>`이 앞에 선 글이다. `/`가 있든 없든, 읽는 문장 뒤의 블록, 블록 둘은 스크립트 파서가 요소를
    나누고 요소마다 판단한다. 실행 하나에 거절할 요소가 하나라도 있으면 아무것도 보내지 않는다(전과 같음).
  - 코드는 방언의 나눔(`getCodeTokens`)으로 읽는다. 문자열, `q'[…]'`, 주석, 따옴표 이름은 낱말이 아니다. 문장은 토큰의 자리로 글에서 그대로 자른다.
  - 구조는 PL/SQL이 주는 낱말로만 따라간다. BEGIN·DECLARE·EXCEPTION·ELSE·LOOP·레이블 뒤에 문장이 선다. END IF·END LOOP·END CASE는 문장을 끝내고, 그 밖의
    END는 블록을 끝낸다. IF·ELSIF·WHEN은 THEN까지, CASE는 첫 WHEN까지, WHILE·FOR는 LOOP까지가 조건과 반복 범위다(식이고, 커서 반복의 괄호 속 SELECT는
    읽기). 선언 부분의 항목은 세미콜론까지 건너뛴다. 지역 프로시저·함수는 AS·IS 뒤의 선언과 블록을 같은 방법으로 읽는다(호출 명세 `AS LANGUAGE`·
    `AS EXTERNAL`에는 블록이 없다). FORALL 뒤에서는 범위가 끝나고 DML이 시작하는 자리를 낱말마다 본다.
  - 이름 뒤에 `:=`, 점, 세미콜론, 쿼리가 아닌 괄호가 오는 문장은 대입·호출·컬렉션 메서드라 판단하지 않는다. 따옴표 이름으로 시작하는 문장도 같다.
    `UPDATE (SELECT …) SET …`은 판단한다.
  - 쿼리(SELECT·WITH로 시작)의 INTO 절(`BULK COLLECT INTO` 포함, 낱말과 변수 목록)은 빼고 판단한다(`getIntoTargetsEnd`). PL/SQL에서 그 이름은 쿼리가 채우는
    변수인데, 블록 밖의 판단은 그 이름을 쓰는 표로 읽는다. 변수는 이름과 그 필드·첨자(`n`, `r.a`, `c(1)`)나 바인드 변수(`:x`)이고 쉼표로 이어진다. 목록 뒤에는
    FROM이 오거나, FROM 없는 쿼리(Oracle 23ai부터)에서는 WHERE, GROUP BY, ORDER BY, 집합 연산자, FETCH가 오거나 문장이 끝난다(시험 서버가 모두 실행함).
    나머지(선택 목록의 `s.NEXTVAL` 등)는 그대로 판단한다. `INSERT INTO t SELECT …`는 쿼리로 시작하지 않아 통째로 판단한다.
- **거절하는 것(블록 밖에서 거절하는 문장이 블록 안에 보일 때).** 본문, 중첩 블록, IF·ELSIF·ELSE, CASE 문, FOR·WHILE·LOOP, 커서 반복, 예외 처리,
  지역 프로시저·함수(앞선 선언 포함), FORALL(`INDICES OF`, `SAVE EXCEPTIONS`)의 INSERT·UPDATE·DELETE·MERGE(`INSERT ALL`, `UPDATE (SELECT …)`,
  `WHERE CURRENT OF`, `RETURNING … INTO`, FROM 없는 `DELETE t`), 자율 트랜잭션 블록의 쓰기, 레이블 뒤의 쓰기, `COMMIT FORCE`, TRUNCATE·CREATE·GRANT 같은
  머리(PL/SQL이 정적으로 받지 않아 서버가 컴파일 오류를 내지만 블록 밖처럼 거절), 블록 안의 `SET TRANSACTION READ WRITE`(전환 글). 읽는 문장 뒤의 블록과
  블록 둘에서도 같다. Altibase 블록도 같은 판단이다.
- **보내는 것.**
  - 읽는 블록: `SELECT … INTO`·`BULK COLLECT INTO`·`WITH … SELECT … INTO`(FROM이 있든 없든: `SELECT SYSDATE INTO d`), 커서 반복과 `OPEN`·
    `FETCH … [BULK COLLECT] INTO … [LIMIT n]`·`CLOSE`, `DBMS_OUTPUT`, NULL, RAISE, RETURN, GOTO, EXIT·CONTINUE, 대입과 CASE 식, 조건 안의 CASE 식,
    읽기만 하는 지역 하위 프로그램(중첩 포함), 자율 트랜잭션 선언만 있는 블록, 문자열 안의 쓰는 낱말, `"INTO"` 같은 따옴표 이름.
  - 머리가 아닌 낱말: 컬렉션 메서드(`t.DELETE`, `t.DELETE(1)`, `t.EXTEND`, `t.TRIM`), 커서와 쿼리의 `FOR UPDATE [OF]`, `UPDATING`·`INSERTING`·`DELETING`,
    쓰는 낱말 이름의 변수·레코드 필드·레이블(`merge := 1`, `r.merge`, `<<merge>>`), `%ROWTYPE`·`%TYPE`, 이름 붙인 인수(`p(merge => 1)`), 따옴표 이름
    (`"INSERT" := 1`), `OPEN c FOR SELECT`.
  - 호출과 동적 SQL(알려진 한계, 결정 2026-12-02): `p;`, `p(1)`, `CALL`, `EXEC p`, `EXECUTE IMMEDIATE '…'`(리터럴·`q'[…]'`·변수, `INTO`·`USING OUT` 포함), `DBMS_SQL`,
    `OPEN c FOR '…'`, FORALL의 `EXECUTE IMMEDIATE`.
  - 블록 밖에서 보내는 문장은 블록 안에서도 보낸다: `LOCK TABLE`, `SELECT … FOR UPDATE`, COMMIT·ROLLBACK·SAVEPOINT·`ROLLBACK TO`,
    `SET TRANSACTION READ ONLY`, `ALTER SESSION`.
  - PostgreSQL `DO $$ … $$`는 바꾸지 않았다(그 방언에는 이 값이 없음). T-SQL 블록은 위 "T-SQL 블록과 조건 안의 문장"의 판단이다.
- **두 가지로 읽히는 꼴(분명한 쪽만 판단).**
  - 쓰는 낱말 이름의 프로시저 호출(`kill(1);`, `purge;`, `rename(1, 2);`, `merge;`): PL/SQL은 호출로 읽어 보낸다. 블록 밖의 같은 글은 머리로 거절된다.
  - `WITH FUNCTION … BEGIN … END; SELECT …`: 스크립트 파서가 세미콜론에서 조각으로 나눈다. BEGIN으로 시작하는 조각에 쓰기가 보이면 거절된다.
  - Oracle 밖의 PL/SQL 계열(Altibase, YashanDB): 판단만 보았고, 서버가 블록 안의 쓰기를 실행하는지는 Oracle에서만 확인했다.
- **다른 것.** 이름 붙은 단위(`CREATE PROCEDURE`·`CREATE FUNCTION`)는 전처럼 DDL로 같은 글로 거절한다. 쿼리 창의 `EXEC 문장`은 SQL*Plus 명령으로
  실행 중에 `BEGIN 문장; END;`로 바뀌고, 바뀐 문장은 보내기 전에 같은 판단을 거친다(아래 "명령이 만든 문장"). Chromite Agent의 읽기 도구(`runReadOnlySql`, `getActualPlan`)는
  블록을 전후 모두 INVALID로 받지 않고, `runSql`은 쓰기 도구로 묻는다(바뀌지 않음). 쿼리 창의 위험한 문장 확인은 바뀌지 않는다.

### 확인 (앱 변경 341, 2026-12-14)

시험 서버: Oracle 23.26 Free(읽기 전용 연결과 읽기·쓰기 연결), 판단만: Altibase, PostgreSQL, MariaDB, MySQL, SQLite, SQL Server.

- 변경 전(쿼리 창, 읽기 전용 Oracle): 쓰는 블록 44개가 모두 Query Manager에 사용자 문장으로 남고 행을 넣거나 바꿨다(본문, `/` 유무, DECLARE, 중첩,
  IF·ELSIF·ELSE, CASE, 반복, 예외 처리, 지역 프로시저·함수, FORALL, MERGE, `WHERE CURRENT OF`, COMMIT, 자율 트랜잭션, 레이블, 읽는 문장 뒤, 블록 둘).
  `EXEC 프로시저`, `CALL`, `EXEC INSERT …`, `EXECUTE IMMEDIATE`도 썼다. `LOCK TABLE`과 읽는 블록은 행을 바꾸지 않았다.
- 판단만 본 줄(앞 변경들의 줄 모음 3,963줄과 이 변경의 158줄)을 변경 전후 빌드에서 비교했다. 바뀐 줄은 67줄이고 모두 Oracle·Altibase 블록 안에 쓰는 문장이
  있는 줄이다: 앞 모음 3줄(T-SQL 블록 판단 때 넣은 Oracle 블록), 이 변경의 64줄. 66줄은 보냄 → 바꾸는 문장 거절, 1줄(`DECLARE … BEGIN SET TRANSACTION READ
  WRITE; END;`)은 보냄 → 전환 거절. 위험한 문장 확인과 에이전트 분류는 한 줄도 바뀌지 않았다. 따로 33줄(FROM 없는 `SELECT … INTO`, `EXECUTE IMMEDIATE …
  INTO`·`USING OUT`, `FETCH … INTO`, `OPEN … FOR SELECT … FOR UPDATE`, CASE 식, 중첩 지역 프로시저, 문자열·따옴표 이름의 INTO)로 INTO 절을 보았다. FROM 없는
  쿼리의 블록은 시험 서버가 모두 실행했고 판단도 보낸다. 쓰는 문장이 함께 있거나 `s.NEXTVAL`을 부르는 블록, `INSERT INTO t SELECT …`는 거절한다.
- 변경 뒤(쿼리 창, 읽기 전용 Oracle): 쓰는 블록 44개가 "읽기 전용 연결이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다."로 거절되고 Query Manager에
  사용자 문장이 없으며 행 수와 값이 그대로였다. 매개 변수의 조회 쿼리도 쓰는 블록을 같은 글로 거절했다. 읽는 블록(`SELECT … INTO`, 커서 반복,
  `BULK COLLECT`, `DBMS_OUTPUT`)은 보냈다. 프로시저 호출과 `EXECUTE IMMEDIATE`는 보내져 썼다(알려진 한계). 읽기·쓰기 Oracle 연결에서는 쓰는 블록
  (본문, 지역 프로시저, FORALL, IF)이 실행되어 행이 들어갔다.
- 시험 표, 로그 표, 시퀀스, 프로시저는 지우고 카탈로그에서 없음을 확인했다.

## 명령이 만든 문장 (2026-12-14, 앱 변경 346)

읽기 전용 Oracle 연결의 쿼리 창과 Query Library 예약 실행에서 `EXEC INSERT INTO t VALUES (…)`가 보내져 썼다. 두 길은 실행 전에 요소를 판단하는데
(`SqlExecutionSafety.checkReadOnly`), 그때 SQL*Plus `EXEC`는 명령 요소라 판단할 문장이 아니다. 명령은 실행 중에 문장을 만들어 돌려주고
(`SQLControlResult.transform`), 엔진(`SQLQueryExecuteJob.executeSingleQuery`)은 그 문장을 판단하지 않고 보냈다. 같은 원인으로 예약 실행은
`@include`(MySQL·MariaDB `source`)로 읽은 파일의 쓰는 문장도 보냈다. 쿼리 창은 포함한 파일을 끼우기 전에 판단한다(`confirmIncludedScript`).
지킬 것: 읽기 전용 연결에서 문장은 누가 글을 만들었든(사용자, 포함한 파일, 명령) 보내기 전에 같은 판단을 거친다.

- **판단하는 곳(`SQLQueryExecuteJob.getReadOnlyRefusal`).** 명령이 문장을 돌려주면 엔진이 보내기 전에 그 문장들을 `SQLReadOnlyCheck.getRefusal`에
  묻는다. 판단 규칙은 따로 없다. 만든 이마다 고치지 않고 엔진의 한 자리에서 본다.
  - Oracle `EXEC`·`EXECUTE`(`OracleSqlPlusCommandHandler`가 `BEGIN 문장; END;`로 바꿈): 블록 안의 문장으로 판단된다(위 "PL/SQL 블록 안의 문장").
  - `@ai`(`SQLCommandAI`가 만든 문장 하나나 스크립트): 스크립트면 그 문장 전부.
  - `@include`·`source`(`SQLIncludedScript`): 파일의 문장 전부를 끼우기 전에(프런트엔드의 `confirmIncludedScript` 다음). 파일 안의 명령은 그 명령이
    실행될 때 같은 자리에서 판단된다.
- **거절.** 거절 글은 쿼리 창의 글과 같고 그 문장은 보내지 않는다(Query Manager에 사용자 문장이 없음). 명령이 실패할 때와 같은 길로 실행을 멈춘다
  (엔진의 오류, 프런트엔드의 `handleExecutionError`). 쿼리 창은 Messages에 거절 글을 오류로 쓰고 "쿼리가 완료되었지만 오류가 있습니다."로 끝나며,
  예약 실행은 그 글로 오류 기록을 남긴다. 쿼리 창의 엔진 설정(오류에서 멈춤 또는 건너뛰기, 커밋 안 함)에서는 커밋도 롤백도 하지 않아 수동 커밋 세션의
  트랜잭션은 열린 채 남는다. 포함한 파일을 쿼리 창이 거절할 때도 같은 길이다(`confirmIncludedScript`의 예외).
- **거절하는 때.** 명령의 글은 실행 중에만 생긴다(`EXEC`는 명령 처리의 결과, `@ai`는 모델의 답). 그래서 실행 전체를 미리 거절하는 쿼리 창의 방식은
  이 문장에 쓸 수 없고, 같은 실행에서 명령보다 앞의 문장은 거절 전에 보낸다(`SELECT …; EXEC INSERT …`는 SELECT의 결과 뒤 거절,
  `EXEC 프로시저; EXEC INSERT …`는 호출 뒤 거절).
- **보내는 것(전·후 같음).** 프로시저 호출(`EXEC 프로시저`, 결정 2026-12-02), 읽는 문장(`EXEC DBMS_OUTPUT.PUT_LINE(…)`), 읽기·쓰기 연결의 모든
  문장.
- **SQL 스크립트 작업(`SQLScriptProcessor`)은 바꾸지 않았다.** 바뀐 문장과 포함한 파일의 문장을 문장마다 판단해 왔다(위 "SQL 스크립트 작업의 읽기
  전용 연결").

### 확인 (앱 변경 346, 2026-12-14)

시험 서버: Oracle 23 Free(읽기 전용 연결, 수동 커밋 읽기 전용 연결, 읽기·쓰기 연결), SQL Server 2022(읽기 전용 연결). 시작 커밋 빌드(전)와 이 변경의
빌드(후)에서 앱으로 실행했다. 행 수는 매번 쿼리 창의 읽는 문장으로, 끝에 다른 세션에서 다시 보았다.

| 길 | 글 | 전 | 후 |
|---|---|---|---|
| 쿼리 창 | `EXEC INSERT …`, `EXECUTE UPDATE …`, `EXEC BEGIN INSERT …; END` | 보냄, 행이 들어가고 바뀜 | 거절, Query Manager에 사용자 문장 없음, 행 그대로 |
| 쿼리 창 | `SELECT …;` 다음 줄 `EXEC INSERT …` | 둘 다 보냄 | SELECT만 보내고 거절 |
| 쿼리 창 | `EXEC 프로시저;` 다음 줄 `EXEC INSERT …` | 둘 다 보냄 | 호출만 보내고 거절 |
| 쿼리 창 | `@include` 파일 안의 `EXEC INSERT …` | 보냄 | 거절 |
| 쿼리 창 | `@include` 파일 안의 `INSERT`(Oracle, SQL Server) | 거절(파일 이름과 거절 글) | 같음 |
| 쿼리 창 | `EXEC 프로시저`, `EXEC DBMS_OUTPUT.PUT_LINE(…)`, `@include` 파일 안의 `EXEC 프로시저` | 보냄 | 보냄 |
| 쿼리 창, 읽기·쓰기 연결 | `EXEC INSERT …` | 보냄 | 보냄 |
| 예약 실행 | `EXEC INSERT …`, `SELECT …;` 다음 `EXEC INSERT …`, `@include` 파일 안의 `INSERT`·`EXEC INSERT …` | 보냄, 성공 기록 | 거절 글로 오류 기록, 행 그대로(SELECT는 보냄) |
| 예약 실행(SQL Server) | `@include` 파일 안의 `INSERT` | 보냄, 행이 들어감 | 거절 글로 오류 기록 |
| 예약 실행 | `EXEC 프로시저`, 읽는 문장 | 보냄 | 보냄 |
| SQL 스크립트 작업 | `EXEC INSERT …`, `EXECUTE UPDATE …` | 거절(로그 "Not executed (read-only connection)") | 같음 |
| SQL 스크립트 작업 | `EXEC 프로시저`, `EXEC DBMS_OUTPUT.PUT_LINE(…)` | 보냄 | 보냄 |

- 수동 커밋 읽기 전용 연결의 쿼리 창에서 `EXEC 프로시저;` 다음 `EXEC INSERT …`: 호출만 보내고 거절했고, 커밋·롤백 없이 창의 트랜잭션이 열려 있었다
  (다른 세션에서 호출의 행이 보이지 않음).
- 판단만 본 줄(앞 변경들의 줄 모음과 앱 변경 341의 줄, 4,121줄)은 전·후 빌드에서 한 줄도 바뀌지 않았다. 판단(`SQLReadOnlyCheck`)은 바꾸지 않았다.
- `@ai`는 AI 제공자에 묻지 않으려고 실행하지 않고 코드로만 보았다(아래 "남은 것").
- 시험 표, 로그 표, 프로시저, SQL Server 시험 데이터베이스는 지우고 카탈로그에서 없음을 확인했다.

## 연결 메뉴의 읽기 전용 켜고 끄기 (2026-12-15, 앱 변경 372)

SWT의 읽기 전용 전환 명령(`DataSourceReadonlyHandler`)을 옮겼다. 사용자 결정 D2(2026-12-15): 연결 메뉴에만 두고 있는 흐름을 다시 쓴다.

- **자리.** Object Explorer 연결 노드 메뉴의 Edit Connection… 다음, Registered Servers 서버 메뉴의 Properties… 다음에 체크 항목
  "Read-only connection" / "읽기 전용 연결"(연결 대화상자 체크 상자와 같은 글 `ConnectionMessages.settings_read_only`). 체크는 저장된 설정이다
  (메뉴를 열 때마다 읽음). Object Details 목록의 메뉴 사본도 체크를 보인다. 도구 막대 단추, 새 대화상자, Options 페이지는 없다.
- **하는 일(`ConnectionCommands.toggleReadOnly`).** 연결 대화상자의 체크 상자가 바꾸는 값(`DataSourceDescriptor.connectionReadOnly`)을 뒤집어
  `persistConfiguration`으로 저장한다. 저장 앞뒤는 대화상자와 같다: 잠긴 연결은 잠금 비밀번호를 먼저 묻고(`ConnectionDialog.checkLockPassword`, 취소하면
  바꾸지 않음), 연결되어 있으면 "연결이 변경되었습니다. 다시 연결하시겠습니까?"를 묻는다. 예는 기존 다시 연결(`ConnectionCommands.reconnect`)이라
  열린 트랜잭션을 커밋 / 롤백 / 취소로 먼저 묻는다. 명령이 스스로 세션을 닫거나 다시 열거나 옮기지 않고, 커밋·롤백하지 않는다.
  SWT는 묻지 않고 무효화(세션 다시 열기)했다.
- **설정을 읽는 곳과 적용 시점.** 읽기 전용은 두 층이다.
  - 실행할 때 연결 설정을 읽는 곳(바꾸면 열린 쿼리 창에도 바로 적용): 쿼리 창의 실행 전 거절(`SqlExecutionSafety.checkReadOnly`), Query Library 예약 실행,
    SQL 스크립트·SQL 도구 작업과 작업 실행기(`ReadOnlyConnectionGuard`, `SQLScriptProcessor`, `SQLQueryExecuteJob`), 원본이 쿼리인 내보내기
    (`SQLQueryDataContainer`), 편집·가져오기 권한(`DataSourceDescriptor.hasModifyPermission`: 결과 편집, 테이블 디자이너, 가져오기), Object Explorer의
    삭제·이름 바꾸기·새 개체·유지 관리·속성 편집, Chromite Agent의 쓰기 도구.
  - 세션을 열 때 읽는 곳(그 뒤 연 세션부터 적용): JDBC `setReadOnly`(`JDBCDataSource.openConnection`), PostgreSQL `readOnly`·`readOnlyMode=always`
    연결 속성, 시작 쿼리 거르기(`JDBCExecutionContext.filterBootstrapQueries`), DB별 연결 속성(SQLite, DB2, HANA, ClickHouse, MySQL 기본 DB).
    결과 그리드의 편집 가능 여부는 결과를 읽을 때 정한다.
- **그래서 다시 연결하지 않으면.** 켜기: 판단에 걸리는 문장은 열린 창에서도 바로 거절되고, 판단이 보내는 문장(프로시저 호출, 블록)은 다시 연결할 때까지
  읽기·쓰기 세션에서 실행된다. 끄기: 앱의 거절은 바로 풀리지만, 읽기 전용으로 연 PostgreSQL·MariaDB·MySQL 세션은 서버가 쓰기를 거절한다
  (25006, 1792). 둘 다 다시 연결하면 맞춰진다. 이것이 대화상자와 같이 다시 연결을 묻는 이유다.
- **열린 트랜잭션.** 켜도 끝낼 수 있다: 세션의 COMMIT·ROLLBACK 문장은 읽기 전용 판단이 보내고(위 "읽기 전용 연결의 변경 문 거절" 표),
  Query &gt; Commit / Roll Back과 상태 줄의 트랜잭션 칸은 읽기 전용을 보지 않는다. 트랜잭션 칸은 그대로 남는다.
- **연결 유형의 제한.** 연결 유형에는 읽기 전용 값이 없고 제한(데이터 편집, 구조 편집, 스크립트 실행, 가져오기)은 따로 있다. 끄기는 연결 자신의 값만 바꾸고
  `hasModifyPermission`은 연결 유형(또는 연결별 제한)을 그대로 보므로 약해지지 않는다. 대화상자 체크 상자처럼 항목은 늘 켜져 있다.

### 확인 (앱 변경 372, 2026-12-15)

이 변경의 빌드를 빈 작업 공간에서 실행하고 앱 안 시험 에이전트가 메뉴 항목을 눌렀다. PostgreSQL 17과 MariaDB 11.8, 수동 커밋 연결과 값을 보는 다른 자동 커밋
연결, 이 작업이 만든 `chr_372` 스키마·데이터베이스의 `chr_372_t`만 썼다.

| 단계 | PostgreSQL | MariaDB |
|---|---|---|
| 열린 창에서 UPDATE(트랜잭션 열림) 뒤 켜기, 다시 연결 질문에 아니요 | 설정 저장(`read-only: true`), 같은 세션·같은 JDBC 연결, 트랜잭션 열림 | 같음 |
| 같은 창의 UPDATE | 앱이 거절(보내지 않음), 다른 세션 값 그대로 | 같음 |
| 같은 창의 SELECT | 실행 | 실행 |
| 열린 트랜잭션 끝내기 | `COMMIT` 문장 실행, 다른 세션에 값이 보임 | Query &gt; Commit, 다른 세션에 값이 보임 |
| 끄기(아니요), 같은 세션의 UPDATE | 실행(읽기·쓰기로 연 세션) | - |
| 열린 트랜잭션에서 켜기, 질문에 예 | 트랜잭션 질문(Commit / Roll Back / Cancel), 취소하면 연결·트랜잭션 그대로, 설정은 켜짐 | - |
| Reconnect 뒤 | 세션 셋 모두 `isReadOnly=true` | 같음 |
| 끄기(아니요), 같은 세션의 UPDATE | 서버 거절 25006 | 서버 거절 1792 |
| 끄기(예: 다시 연결) 뒤 UPDATE·Commit | 실행, 다른 세션에 값이 보임 | 같음 |
| 잠긴 연결 | 잠금 비밀번호 질문, 취소하면 그대로, 맞는 비밀번호면 바뀜 | - |
| Registered Servers 서버 메뉴 | 체크가 설정을 따르고 누르면 바뀜, Object Explorer 메뉴도 같은 체크 | - |
| 앱을 다시 시작한 뒤(한국어) | 체크 켜짐, 새 세션 `isReadOnly=true`, UPDATE 거절, 메뉴·질문 한국어 | 끈 값 그대로 |

시험 스키마와 데이터베이스는 지우고 카탈로그에서 없음을 확인했다.

## 트랜잭션 안에서 실행할 수 없는 문장 (2026-12-05, 앱 변경 #231)

### 문제

수동 커밋 쿼리 창에서는 드라이버가 문장마다 트랜잭션을 먼저 연다. PostgreSQL은 `VACUUM`, `CREATE DATABASE`, `DROP DATABASE`,
`CREATE INDEX CONCURRENTLY` 등을 트랜잭션 블록 안에서 거절한다(SQLSTATE 25001 "cannot run inside a transaction block"). 사용자는 서버의 오류만 보았고
무엇을 하면 되는지(창을 자동 커밋으로 바꾸기) 알 수 없었다. 거절 자체는 맞다. 그 세션의 트랜잭션도 이 오류로 중단된다(다음 문장은 25P02).

### 바꾼 것 (사용자 결정 2026-12-05: 거절은 그대로, 안내만 더함)

- 메시지 탭의 오류 글(`ErrorText.describeMessages`, 메시지 탭만 씀)에 한 줄을 더한다: "쿼리 창을 자동 커밋으로 바꾼 뒤 실행하십시오(쿼리 > 자동 커밋)."
  / "Switch the query window to auto-commit, then run it (Query > Auto-Commit)."(`ErrorMessages.error_needs_auto_commit`).
- 조건(2026-12-06부터, 앱 변경 #268): 그 문장이 돈 세션(`DBCException.getExecutionContext`)이 수동 커밋이고(쿼리 관리자의 메모리 기록,
  `QMTransactionState.isTransactionMode`, 서버를 부르지 않음), 그 세션의 데이터 원본이 오류를 "트랜잭션 안에서 실행할 수 없음"으로 가른다
  (`DBExecUtils.discoverErrorType` = `DBPErrorAssistant.ErrorType.TRANSACTION_NOT_ALLOWED`). 가르는 것은 서버의 답이다(아래 "원인으로 가름"). 오류 글을 읽지 않는다.
  자동 커밋 창에서 `BEGIN` 뒤의 거절은 자동 커밋으로 바꿔도 풀리지 않으므로 안내하지 않는다. 세션을 모르면 안내하지 않는다.
  2026-12-05의 처음 조건은 "원인 사슬에 SQLSTATE 25001"이었다.
- 대화상자, 자동 전환, 다시 실행은 없다. 자동 커밋으로 바꾸는 것은 사용자가 쿼리 메뉴나 도구 막대의 커밋 방식 단추로 하고, 그 전환은 전처럼 열린(중단된) 트랜잭션을
  커밋 / 롤백 / 취소로 먼저 묻는다([transactions.md](transactions.md) "커밋 방식 전환"). 앱이 스스로 자동 커밋으로 실행하면 묵시적 커밋이 되므로 하지 않는다.

### 원인으로 가름 (2026-12-06, 앱 변경 #268)

처음(#231) 조건인 SQLSTATE 25001은 두 원인을 하나로 묶고, SQL Server의 같은 거절은 놓쳤다. 2026-12-06 수동 커밋 쿼리 창과 JDBC로 서버의 답을 확인했다
(SQL Server 2022, PostgreSQL 17, MySQL 8.4, MariaDB 11.8, Oracle 26ai).

- PostgreSQL: 25001이 둘이다. 오류 번호는 없다(0).
  - 트랜잭션 블록 안에서 실행할 수 없음: `VACUUM`, `CREATE`·`DROP DATABASE`, `CREATE INDEX CONCURRENTLY`, `ALTER SYSTEM` 등. 서버 루틴(오류 필드 R)은 `PreventInTransactionBlock`.
    자동 커밋에서 실행된다. 안내가 맞다.
  - 트랜잭션의 첫 문장이어야 함: 첫 문장 뒤의 `SET TRANSACTION ISOLATION LEVEL`(루틴 `call_enum_check_hook`), `… [NOT] DEFERRABLE`(`call_bool_check_hook`),
    `… SNAPSHOT`(`ImportSnapshot`), "must be called before any query". 자동 커밋에서는 경고(25P01 "SET TRANSACTION can only be used in transaction blocks")만 내고
    효과가 없다. 안내가 틀렸다. 수동 커밋 창에서 롤백·커밋 바로 뒤 첫 문장으로 실행하면 된다(확인: 그 뒤 `SHOW transaction_isolation` = serializable).
  - 루틴 이름은 메시지와 달리 번역되지 않는 서버의 값이라 그것으로 가른다(`PostgreDataSource.discoverErrorType`, `PostgreConstants.ROUTINE_PREVENT_IN_TRANSACTION_BLOCK`).
    드라이버(pgjdbc)의 `ServerErrorMessage.getRoutine()`을 리플렉션으로 읽는다(드라이버는 번들 의존이 아님, `PostgreServerOutputReader`와 같은 방식).
- SQL Server: 이런 거절은 25001이 아니라 오류 번호로 온다. 드라이버(mssql-jdbc)의 SQLSTATE는 "S000" + 오류의 상태 번호라 원인을 말하지 않는다
  (#231 때 이 절은 226을 "SQLSTATE `S0005`"라고 적었으나, 그것은 `CREATE DATABASE`의 상태 5일 뿐이다. `ALTER DATABASE`의 226은 `S0006`).
  수동 커밋 창(`SELECT` 뒤, `@@TRANCOUNT` = 1)에서 확인한 번호와 `sys.messages`의 글:
  - 226 "%ls statement not allowed within multi-statement transaction." (`CREATE DATABASE` → S0005, `ALTER DATABASE … SET RECOVERY` → S0006)
  - 574 "%ls statement cannot be used inside a user transaction." (`DROP DATABASE`, `CREATE FULLTEXT CATALOG` → S0000)
  - 3021 "Cannot perform a backup or restore operation within a transaction." (`BACKUP DATABASE`, 뒤에 3013; JDBC로만 확인)
  - 15002 "The procedure '%s' cannot be executed within a transaction." (`sp_monitor` → S0001; `master`의 시스템 프로시저 53개의 정의에 이 번호가 있음)

  `SQLServerDataSource.discoverErrorType`이 이 네 번호(`SQLServerConstants`)를 가른다. 거절 뒤에도 트랜잭션은 열린 채다(`@@TRANCOUNT` = 1, PostgreSQL처럼 중단되지 않음).
- MySQL·MariaDB: DDL이 바로 커밋되어 이런 거절이 없다. 25001은 트랜잭션 중의 `SET TRANSACTION`(1568 "Transaction characteristics can't be changed while
  a transaction is in progress")뿐이다. #231 때 이 절은 "자동 커밋에서는 실행되므로 안내가 맞다"고 적었으나 틀렸다. 자동 커밋에서 `SET TRANSACTION`(SESSION 없음)은
  다음 트랜잭션, 곧 다음 문장 하나에만 걸린다(바로 뒤 `@@transaction_isolation`이 다시 REPEATABLE-READ). PostgreSQL의 둘째 경우와 같은 원인이다.
  `MySQLDataSource`는 이 오류를 따로 가르지 않으므로 이제 안내가 붙지 않는다(ext.mysql은 바꾸지 않음). 트랜잭션 중의 `SET @@SESSION.sql_log_bin`(1694, HY000)도 같은 종류다.
- Oracle: DDL이 묵시적으로 커밋되어 이런 거절이 없다. 첫 문장 뒤 `SET TRANSACTION`은 ORA-01453(SQLSTATE 72000), 트랜잭션 중 `ALTER SESSION ENABLE PARALLEL DML`은
  ORA-12841(72000)이고 둘 다 전에도 후에도 안내가 없다.
- 둘째 원인("첫 문장이어야 함")에 따로 안내를 두지 않았다. 맞는 안내는 "커밋하거나 롤백한 뒤 첫 문장으로 실행하십시오"이지만 새 글 키가 들고, 서버의 오류 글이 이미
  그것을 말한다("must be called before any query", "can't be changed while a transaction is in progress").
- 다른 드라이버(분류가 없는 데이터 원본)의 25001에는 이제 안내가 붙지 않는다.
- 묵시적 커밋(MySQL·MariaDB·Oracle의 DDL): 쿼리 창의 트랜잭션 상태가 맞게 바뀐다. INSERT 뒤 열림(CHANGES) → `CREATE TABLE` 뒤 닫힘, 이어진 `ROLLBACK` 뒤에도
  INSERT가 남음(커밋됨). 이 동작은 바꾸지 않았다.

### 확인

| 경우(PostgreSQL 17, 수동 커밋 쿼리 창) | 전 | 후 |
|---|---|---|
| `VACUUM t2` | "SQL 오류 [25001]: ERROR: VACUUM cannot run inside a transaction block"만 | 같은 오류 + "쿼리 창을 자동 커밋으로 바꾼 뒤 실행하십시오(쿼리 > 자동 커밋)." |
| `CREATE INDEX CONCURRENTLY`, `CREATE DATABASE`, `DROP DATABASE` | 오류만 | 오류 + 같은 안내 |
| `SELECT 1/0`(22012) | 오류만 | 오류만(바뀌지 않음) |
| 쿼리 > 자동 커밋으로 바꾼 뒤 `VACUUM t2` | — | 실행됨 |
| 자동 커밋 창에서 `BEGIN; VACUUM t2;` | — | 25001 오류만(안내 없음) |
| SQL Server 수동 커밋 창, `SELECT` 뒤 `CREATE DATABASE` | 226 오류만 | 같음 |


### 확인 (2026-12-06, 앱 변경 #268)

"전"은 `415c4c57ac`의 빌드, "후"는 이 브랜치의 빌드. 수동 커밋 쿼리 창, 앱 안 시험 에이전트. "안내"는 "쿼리 창을 자동 커밋으로 바꾼 뒤 실행하십시오(쿼리 > 자동 커밋)."
SQL Server의 후 문장은 `IF @@TRANCOUNT > 0 …`로 감쌌다(트랜잭션이 없으면 아무것도 실행하지 않게; 서버의 답은 같은 번호·상태).

| DB | 문장 | 서버의 답 | 전 | 후 |
|---|---|---|---|---|
| PostgreSQL 17 | `SELECT` 뒤 `SET TRANSACTION ISOLATION LEVEL SERIALIZABLE` | 25001, 루틴 `call_enum_check_hook` | 오류 + 안내(틀림) | 오류만 |
| PostgreSQL 17 | `SELECT` 뒤 `SET TRANSACTION DEFERRABLE` | 25001, `call_bool_check_hook` | 오류 + 안내(틀림) | 오류만 |
| PostgreSQL 17 | `VACUUM chr_268_t` | 25001, `PreventInTransactionBlock` | 오류 + 안내 | 오류 + 안내 |
| PostgreSQL 17 | `CREATE DATABASE chr_268_x` | 25001, `PreventInTransactionBlock` | (#231에서 안내) | 오류 + 안내 |
| PostgreSQL 17 | 롤백 뒤 첫 문장 `SET TRANSACTION ISOLATION LEVEL SERIALIZABLE` | 성공(`SHOW` = serializable) | 성공 | 성공 |
| PostgreSQL 17 | `SELECT 1/0` | 22012 | 오류만 | 오류만 |
| PostgreSQL 17 | 다시 연결 뒤 `VACUUM chr_268_t` | 25001 | — | 오류 + 안내 |
| SQL Server 2022 | `SELECT`(`@@TRANCOUNT` = 1) 뒤 `CREATE DATABASE chr_268_x` | 226 / S0005 | 오류만 | 오류 + 안내 |
| SQL Server 2022 | `ALTER DATABASE chr_268 SET RECOVERY FULL` | 226 / S0006 | 오류만 | 오류 + 안내 |
| SQL Server 2022 | `EXEC sp_monitor` | 15002 / S0001 | 오류만 | 오류 + 안내 |
| SQL Server 2022 | `CREATE FULLTEXT CATALOG chr_268_ft` | 574 / S0000 | 오류만 | 오류 + 안내 |
| SQL Server 2022 | `SELECT * FROM chr_268_nope` | 208 / S0002 | 오류만 | 오류만 |
| SQL Server 2022 | 끊고 다시 연결한 뒤 `CREATE DATABASE chr_268_x` | 226 / S0005 | — | 오류 + 안내 |
| MySQL 8.4 | `INSERT` 뒤 `SET TRANSACTION ISOLATION LEVEL SERIALIZABLE` | 1568 / 25001 | 오류 + 안내(틀림) | 오류만 |
| MariaDB 11.8 | 같음 | 1568 / 25001 | 오류 + 안내(틀림) | 오류만 |
| Oracle 26ai(1521, 대조) | `INSERT` 뒤 `SET TRANSACTION READ ONLY` | ORA-01453 / 72000 | 오류만 | 오류만 |
| MySQL·MariaDB·Oracle | `INSERT` 뒤 `CREATE TABLE`, `ROLLBACK` | 묵시적 커밋 | 창 상태 열림 → 닫힘, INSERT 남음 | 같음 |

BACKUP(3021)은 공유 서버에서 실행하지 않기로 하여 앱에서 확인하지 않았다(JDBC로 트랜잭션 안의 3021·3013만 확인). SQL Server에서 자동 커밋으로 바꾼 뒤의 실행은
새 DB를 만들게 되므로 확인하지 않았다.

## @ai 명령의 확인 규칙 (2026-12-15, 앱 변경 393)

감사 표 P48·D50(C-58). 스크립트의 `@ai` 명령이 만든 SQL을 실행하기 전에 무엇을 물을지 정하는 규칙 넷을 Options > Chromite Agent >
**@ai 명령** 탭(`AiOptionsPage.CommandRulesTab`)에서 바꾼다. 규칙의 기본값은 바꾸지 않았다. 트랜잭션을 끝내거나 바꾸는 문장은 규칙과
상관없이 늘 묻는다(앱 변경 397, 아래 "트랜잭션 문장").

### 키와 기본값

모델(`model.ai`)이 플랫폼 설정 저장소에서 읽는다. 만든 스크립트의 문장 종류(`SQLQueryCategory.categorizeScript`)마다 키 하나다.
값이 없거나 모르는 값이면 `CONFIRM`으로 읽는다(`AIUtils.isConfirmationNeeded`, `CommonUtils.valueOf(…, CONFIRM)`).

| 키 | 문장 | SWT 기본값 (`AIPreferencesInitializer`) | 지금 기본값 | 읽는 곳 |
|---|---|---|---|---|
| `ai.confirmation.sql` | 읽기뿐임이 증명된 SELECT(아래 "읽기만 하는 글의 증명") | `EXECUTE`(묻지 않음) | 값 없음 → 물음 | `confirmExecutionIfNeeded` |
| `ai.confirmation.dml` | INSERT, UPDATE, DELETE, MERGE | `CONFIRM` | 값 없음 → 물음 | `confirmExecutionIfNeeded`, `disableAutoCommitIfNeeded`(`DISABLE_AUTOCOMMIT`일 때 세션을 수동 커밋으로) |
| `ai.confirmation.ddl` | DDL, USE | `CONFIRM` | 값 없음 → 물음 | `confirmExecutionIfNeeded` |
| `ai.confirmation.other` | 종류를 모르는 문장, 읽기뿐임이 증명되지 않은 SELECT | `CONFIRM` | 값 없음 → 물음 | `confirmExecutionIfNeeded` |

- SWT 기본값은 `ui.ai` 번들의 설정 초기화가 넣었고 그 번들은 SWT와 함께 지워졌다. 그래서 지금은 조회도 묻는다(SWT보다 엄격). 결정 D50에 따라
  이 엄격한 기본값을 그대로 두고 초기화를 다시 만들지 않았다.
- 네 키 모두 지금 읽는 곳이 있어 네 행을 모두 두었다. COMMIT·ROLLBACK(`TCL`)은 어느 규칙에도 들지 않고, 키 없이 늘 묻는다(아래 "트랜잭션 문장").

### 화면

| 행 | 고를 수 있는 값 |
|---|---|
| 조회 / Queries | 자동 실행 / 실행 전 확인 |
| 데이터 변경 / Data changes | 자동 실행 / 실행 전 확인 / 수동 커밋으로 바꾸고 실행 |
| 구조 변경 / Schema changes | 자동 실행 / 실행 전 확인 |
| 그 밖의 문장 / Other statements | 자동 실행 / 실행 전 확인 |

- 고를 수 있는 값은 SWT 화면(`DefaultFormattingConfigurator`)과 같다. SWT도 데이터 변경·구조 변경을 "묻지 않음"으로 바꾸게 했으므로 그대로 두었다.
  "자동 실행"·"실행 전 확인"은 같은 페이지 권한 정책의 낱말을 쓴다. 행의 도구 설명은 그 행에 드는 문장이다.
- 화면은 모델과 같은 읽기로 값을 보인다(`getSavedRule`): 손대지 않은 행은 "실행 전 확인"이다. 데이터 변경이 아닌 키에 손으로 넣은
  `DISABLE_AUTOCOMMIT`은 모델이 묻지 않고 실행하므로(그 키의 수동 커밋 전환은 읽지 않음) "자동 실행"으로 보인다.
- 콤보라 [저장]으로 저장한다(Options 저장 표준, 같은 페이지의 정책·도구 묶음 콤보와 같음). 바뀐 행만 저장하므로 손대지 않은 키는 값 없이 남는다.
- "수동 커밋으로 바꾸고 실행"은 자동 커밋 세션을 수동 커밋으로 바꾼 뒤 묻지 않고 실행하고 "자동 커밋 꺼짐"(영어 "Auto-Commit Disabled") 알림을 띄운다(모델 그대로).
  자동 커밋 중에는 열린 트랜잭션이 없어 커밋·롤백 없이 바뀐다. 이미 수동 커밋이면 그대로다. 변경은 열린 트랜잭션으로 남아 사용자가 커밋하거나 롤백한다.

### 확인 (2026-12-15)

빈 작업 공간, 이 브랜치의 빌드, 앱 안 시험 에이전트(Swing 객체를 직접 다룸, OS 입력 없음), 150%, 영어·한국어. AI는 127.0.0.1의 가짜 Ollama 서버
(프롬프트의 `##` 뒤 SQL을 답함) 하나만 제공자 설정으로 저장했고 서버 기록으로 요청이 그곳에만 간 것을 확인했다. 데이터베이스는 시험용 SQLite 파일.

| 확인 | 결과 |
|---|---|
| 새 작업 공간의 @ai 명령 탭 | 네 행 모두 "실행 전 확인", 바뀐 수 0, 설정 저장소에 네 키 값 없음 |
| 손대지 않은 규칙으로 SELECT, INSERT, CREATE TABLE, PRAGMA를 만드는 `@ai`, 취소 | 넷 모두 SQL을 보이는 확인 창(종류별 문구), 취소 뒤 행 수와 테이블 그대로 |
| 손대지 않은 규칙으로 INSERT, 실행 | 행이 들어감 |
| 두 행을 바꾸고 저장하지 않고 닫기 | "저장하지 않은 변경" 질문, 버리기 뒤 키 그대로 없음 |
| 조회 "자동 실행", 데이터 변경 "수동 커밋으로 바꾸고 실행" 저장 | 두 키만 저장(`EXECUTE`, `DISABLE_AUTOCOMMIT`), 다시 열면 그 값 |
| 그 뒤 SELECT `@ai` | 확인 창 없이 실행 |
| 그 뒤 INSERT `@ai`(자동 커밋 연결) | 확인 창 없이 실행, "Auto-Commit Disabled" 알림, 상태 줄 수동 커밋·열린 트랜잭션. ROLLBACK 뒤 행 수가 실행 전으로 |
| 그 뒤 DROP TABLE `@ai` | 구조 변경 규칙은 손대지 않아 확인 창, 취소 뒤 테이블 그대로 |
| 두 행을 "실행 전 확인"으로 되돌려 저장, SELECT `@ai` | 다시 확인 창 |

### 트랜잭션 문장 (2026-12-15, 앱 변경 397)

AI가 만든 스크립트에 트랜잭션을 끝내거나 바꾸는 문장이 있으면 네 규칙과 상관없이 실행 전에 SQL을 보이는 같은 확인 창으로 묻는다
(`AIUtils.confirmExecutionIfNeeded` → `controlsTransaction`). 트랜잭션은 묻지 않고 커밋하거나 롤백하지 않는다는 제품 규칙이라 끄는 설정이 없다.
전에는 AI가 `COMMIT`이나 `ROLLBACK`만 만들면 어느 규칙에도 들지 않아 묻지 않고 실행해 열린 트랜잭션을 끝냈다(SWT도 같았다).

- **판단.** 파서의 분류가 `SQLQueryCategory.TCL`이거나, 문장의 첫 낱말이 COMMIT·END·ROLLBACK이면(`SQLTransactionEnds.read(…).mayEnd()`, 쿼리 창 밖의
  경로가 보낸 텍스트를 읽는 그 판단) 트랜잭션 문장이다. 파서는 맨 `COMMIT`과 `ROLLBACK [WORK]`만 `TCL`로 분류하고 아래 표의 다른 형태는 `UNKNOWN`으로
  두므로, 첫 낱말 판단이 없으면 "그 밖의 문장" 규칙을 "자동 실행"으로 바꾼 사용자에게서 `COMMIT WORK`·`END`가 묻지 않고 실행된다.
- **질문은 한 번.** 트랜잭션 문장이 있으면 이 질문만 하고 다른 규칙은 묻지 않는다(INSERT와 COMMIT이 함께 있어도 한 번). 문구는 그 스크립트가
  커밋하거나 롤백한다고 말한다("The AI-generated script commits or rolls back the current transaction.", `AIMessages.ai_execute_confirm_transaction_message`,
  한국어는 아래 "@ai 명령의 한국어 문구"). 취소하면 아무것도 실행하지 않는다.
- **규칙은 그대로.** 네 규칙, 기본값, Options 탭, `disableAutoCommitIfNeeded`, 다중 사용자 모드의 바로 돌아감은 바꾸지 않았다.

| 문장 | 파서의 분류 | 묻는가 |
|---|---|---|
| `COMMIT`, `ROLLBACK`, `ROLLBACK WORK`, 주석 뒤의 `COMMIT` | `TCL` | 물음 |
| `COMMIT WORK`, `COMMIT TRANSACTION`, `COMMIT TRAN`, `COMMIT AND CHAIN`, `END`, `END TRANSACTION`, `END WORK`, `ROLLBACK TRANSACTION`, `ROLLBACK TRAN`, `ROLLBACK AND NO CHAIN`, `ROLLBACK TO [SAVEPOINT] s`, `COMMIT/ROLLBACK PREPARED`, `COMMIT FORCE` | `UNKNOWN` | 물음(첫 낱말) |
| `ABORT`(PostgreSQL의 ROLLBACK), `SAVEPOINT`, `RELEASE SAVEPOINT`, `BEGIN`, `START TRANSACTION`, `SET autocommit = 1`(MariaDB·MySQL은 커밋함), `SET TRANSACTION …`, `XA COMMIT` | `UNKNOWN` | "그 밖의 문장" 규칙대로(아래 "남은 것") |

분류는 JSQLParser가 하고 방언은 따옴표·이스케이프만 바꾼다(`SQLSemanticProcessor.buildParser`). 앱에서 PostgreSQL·SQLite 연결, Oracle·MySQL·H2 방언으로 같은
결과를 보았다. 접두어가 붙은 COMMIT·ROLLBACK(ShardSphere)은 위 "문장 접두어"대로 `UNKNOWN`이고 첫 낱말이 접두어라 "그 밖의 문장" 규칙을 따른다(코드로만 보았다).

#### 확인 (앱 변경 397, 2026-12-15)

빈 작업 공간, 이 브랜치의 빌드, 앱 안 시험 에이전트, 150%, 영어·한국어. AI는 127.0.0.1의 가짜 Ollama 서버(프롬프트의 `##` 뒤 SQL을 답함)만 썼다.
데이터베이스는 시험용 PostgreSQL 데이터베이스와 SQLite 파일, 둘 다 수동 커밋 쿼리 창. 커밋 여부는 따로 연 JDBC 연결(두 번째 세션)의 행 수로 보았다.

| 확인 | 고치기 전(`origin/command`) | 고친 뒤 |
|---|---|---|
| 커밋하지 않은 행 하나, `@ai`가 `COMMIT` | 묻지 않고 커밋(두 번째 세션 0 → 1) | 트랜잭션 문구의 확인 창. 취소: 상태 줄 열린 트랜잭션 그대로, 두 번째 세션 0. 실행: 1 |
| 커밋하지 않은 행 하나, `@ai`가 `ROLLBACK` | 묻지 않고 롤백 | 확인 창. 취소: 쿼리 창 안 열린 트랜잭션 그대로, 두 번째 세션 그대로. 실행: 롤백 |
| `@ai`가 `INSERT …; COMMIT` | - | 확인 창 한 번(데이터 변경 문구 없음). 취소: 아무것도 실행 안 함. 실행: 두 행 커밋 |
| `@ai`가 `COMMIT WORK` | - | 확인 창, 취소 뒤 커밋 안 됨 |
| 네 규칙 모두 "자동 실행": SELECT / `COMMIT` / `END` | - | SELECT는 묻지 않고 실행. `COMMIT`·`END`는 확인 창, 취소 뒤 커밋 안 됨, `COMMIT` 실행 뒤 커밋 |
| 규칙을 되돌린 뒤 `INSERT`만 | - | 전처럼 데이터 변경 문구의 확인 창 |
| SQLite: `COMMIT` 취소 / 실행 | 묻지 않고 커밋 | 취소 뒤 두 번째 세션 0, 실행 뒤 1 |

### @ai 명령의 한국어 문구 (2026-12-15, 앱 변경 403)

`model.ai`의 `AIMessages`에 한국어 파일(`AIMessages_ko.properties`)을 두었다. 쿼리 창이 `@ai` 명령을 실행하는 길
(`SqlEditorPanel.prepareAndSchedule` → `SQLQueryExecuteJob` → `SQLCommandAI.handleCommand` → `AIUtils`)에서 화면에 나오는 문구만 옮겼다.
단추(실행/취소, 예/아니오)는 Swing 번들의 문구라 이미 한국어였다. 영어 문구와 동작은 그대로다.

| 키 | 보이는 곳 | 한국어 |
|---|---|---|
| `ai_execute_query_title` | SQL을 보이는 확인 창(`SqlConfirmDialog`)의 제목, 다섯 질문 모두 | 쿼리 실행 확인 |
| `ai_execute_command_confirm_sql_message` | 조회 규칙의 질문 | 이 명령은 AI로 스크립트를 만들어 실행합니다. 계속하시겠습니까? |
| `ai_execute_command_confirm_dml_message` | 데이터 변경 규칙의 질문 | 이 명령이 만든 스크립트는 기존 데이터를 바꿀 수 있습니다. … |
| `ai_execute_command_confirm_ddl_message` | 구조 변경 규칙의 질문 | 이 명령이 만든 스크립트는 기존 구조를 바꿀 수 있습니다. … |
| `ai_execute_command_confirm_other_message` | 그 밖의 문장 규칙의 질문 | 이 명령이 만든 스크립트는 종류를 알 수 없는 문장입니다(NoSQL일 수 있음). … |
| `ai_execute_confirm_transaction_message` | 트랜잭션 문장의 질문 | AI가 만든 스크립트가 현재 트랜잭션을 커밋하거나 롤백합니다. … |
| `ai_execute_query_auto_commit_disabled_title`, `…_message` | "수동 커밋으로 바꾸고 실행"의 알림(`showWarningNotification` → 주 창의 알림) | 자동 커밋 꺼짐 / AI가 만든 데이터 변경 문장을 실행하므로 자동 커밋을 껐습니다. |
| `ai_command_confirm_usage_title`, `…_message` | 연결에서 처음 `@ai`를 쓸 때의 질문(`confirmAction`) | AI 사용 확인 / '{0}'에 AI({1})를 사용하시겠습니까?({1}은 요청을 받을 제공자) |
| `ai_command_provider_not_set_up` | Chromite Agent에서 고른 제공자가 설정되어 있지 않을 때 메시지 탭의 오류 | Chromite Agent에서 고른 제공자({0})가 설정되어 있지 않습니다. … |
| `ai_command_no_provider` | 설정된 제공자가 없을 때 메시지 탭의 오류 | 설정한 AI 제공자가 없습니다. … |
| `ai_command_services_restricted` | 그 질문에 아니오를 고른 뒤 메시지 탭의 오류 | '{0}'에서 AI 사용이 제한되었습니다 |
| `ai_command_empty_prompt` | `@ai` 뒤가 공백뿐일 때 메시지 탭의 오류 | AI 프롬프트가 비어 있습니다 |
| `ai_command_empty_response` | AI가 빈 답을 보냈을 때 메시지 탭의 오류 | '{0}'에 대한 AI 응답이 비어 있습니다 |
| `ai_empty_engine_response` | OpenAI 제공자가 빈 출력을 보냈을 때 메시지 탭의 오류(`OpenAIEngine.requestCompletion`) | AI 엔진의 응답이 비어 있습니다 |

옮기지 않은 문구(이 길에서 보이지 않음, 코드 기준):

- `ai_execute_query_confirm_*` 넷: `confirmExecutionIfNeeded`를 부르는 곳은 `SQLCommandAI` 하나이고 늘 `isCommand = true`다.
- `ai_command_not_connected`: 쿼리 창은 연결되지 않으면 실행 전에 멈춘다(`prepareAndSchedule`의 `editor_sql_not_connected_to_short`).
- `ai_command_generate_sql`, `ai_command_process_generated_sql`: 작업 모니터의 하위 작업 이름이고, 쿼리 창의 상태 줄은 자기 문구(`showRunState`)만 보인다.
- `ai_warning_chat_history_truncated*`(스트림 대화 `generateTextStream`만), `ai_error_request_timed_out*`(`AIMessage.error`, 대화만),
  `ai_scope_*`, `ai_settings_save_error_title`(설정 저장), `AIChatMessages`(대화 취소).
- 코드에 박힌 예외 글("AI integration is disabled", "Too many AI function calls", "Request failed after … attempts", "Error requesting
  completion")은 예외 글은 영어로 둔다는 규칙(AGENTS.md)에 따라 그대로 두었다. 확인 질문과 알림 중 코드에 박힌 문구는 없었다.

#### 확인 (앱 변경 403, 2026-12-15)

빈 작업 공간, 이 브랜치의 빌드, 앱 안 시험 에이전트, 150%, 한국어(`-nl ko`)와 영어(`-nl en`). AI는 127.0.0.1의 가짜 Ollama 서버(프롬프트의 `##` 뒤
SQL을 답하고, `##!empty`면 빈 답)만 썼고 서버 기록으로 요청이 그곳에만 간 것을 확인했다. 데이터베이스는 시험용 SQLite 파일(자동 커밋 연결).

| 확인 | 한국어 | 영어 |
|---|---|---|
| `@ai   `(공백뿐) | 메시지 "AI 프롬프트가 비어 있습니다" | "Empty AI prompt" |
| 처음 `@ai`, 아니오 | "AI 사용 확인" 창, 메시지 "'chr_403 SQLite'에서 AI 사용이 제한되었습니다" | 전과 같은 영어 |
| 조회·INSERT·CREATE TABLE·PRAGMA·COMMIT을 만드는 `@ai`, 취소 | "쿼리 실행 확인" 창, 규칙별 한국어 질문, 취소 뒤 행 수 0 | 전과 같은 영어 |
| 빈 답 | 메시지 "'…'에 대한 AI 응답이 비어 있습니다" | "Empty AI response for '…'" |
| 데이터 변경 "수동 커밋으로 바꾸고 실행", INSERT | 알림 "자동 커밋 꺼짐", 상태 줄 수동 커밋·열린 트랜잭션, ROLLBACK 뒤 0 | "Auto-Commit Disabled" |

OpenAI 제공자의 빈 출력(`ai_empty_engine_response`)은 앱에서 일으키지 않았다. 실행 중인 앱이 그 키를 한국어로 읽은 것만 확인했다.

## 바뀔 행 미리 보기

UPDATE·DELETE를 실행하기 전의 질문이 바뀔 행의 수와 처음 10행을 보여 준다([roadmap-post-1.0.md](roadmap-post-1.0.md) 1번). 조건이 뜻보다 넓은
문장을 실행 전에 알아보게 하려는 것이다. 새 질문이나 설정은 없다. 이미 묻는 자리에만 붙는다.

### 보이는 곳

| 질문 | 조건 |
|---|---|
| "쿼리 실행 확인" | 문장마다 묻는 연결 유형(`isConfirmExecute`)의 쿼리 창에서 실행하는 UPDATE·DELETE. 다른 문장은 행이 없는 같은 대화상자 |
| "위험한 문 실행 확인" | 실행이 WHERE 없는 UPDATE·DELETE 하나뿐일 때. 문장이 둘 이상이면 앞 문장이 행을 바꿀 수 있어 목록만 보인다 |

SQL 아래에 한 줄("바뀔 행: 1,234개", "지워질 행: 1,234개")과 처음 10행의 읽기 전용 표가 온다. 값의 모양은 결과 표와 같다(NULL, 날짜, LOB 자리
표시). 0행이면 표가 없다. 셀 수 없으면 같은 자리에 이유 한 줄이 오고 질문은 전처럼 쓸 수 있다.

| 한 줄 | 때 |
|---|---|
| 행 수를 미리 셀 수 없는 문장입니다. | 아래 "세는 문장"이 아니거나, 조인한 문장이 바꾸는 테이블을 확실히 알 수 없거나(이유는 확인란 아래), SQL Server 세션에 `SET ROWCOUNT`가 켜져 있음 |
| 열린 트랜잭션에서는 행 수를 미리 세지 않습니다. | 아래 "트랜잭션"의 이유 |
| 쿼리 창들이 함께 쓰는 세션의 트랜잭션에서는 행 수를 미리 세지 않습니다. | 위와 같음. "단일 연결"과 내장 데이터베이스 |
| 서버에서 자동 커밋이 꺼져 있으면 행 수를 미리 세지 않습니다. | 앱은 자동 커밋인데 서버의 세션은 아님: SQL Server에서 `SET IMPLICIT_TRANSACTIONS ON`을 실행함(`SET autocommit = 0`은 창이 따라 수동 커밋이 됨) |
| 앞에서 실행한 문장이 다음 트랜잭션의 설정을 바꿨을 수 있어 행 수를 세지 않습니다. | 아래 "다음 트랜잭션에만 듣는 설정" |
| 행 수를 세지 못했습니다: (서버 오류) | 세는 SELECT가 실패함. 대개 문장도 같은 오류로 실패한다 |

행 수만 알고 행을 보일 수 없으면 수는 그대로 두고 표 자리에 이유 한 줄이 온다. MariaDB·MySQL의 `character_set_results`가 `utf8mb4`도 NULL도 아니면
서버가 없는 글자를 `?`로 바꾸므로 표 대신 그 설정을 보이고, 행을 읽다 실패하면 서버의 오류를 보인다.

1MB가 넘는 값은 표에 "큰 값(4.8MiB)"처럼 크기만 보인다(큰 값을 담을 수 있는 열이 셋 이상이면 한도가 더 작다). 드라이버가 셀 하나를 통째로
메모리에 담으므로 서버가 빼고 보낸다. Oracle의 LOB은 자리만 읽어 그대로이고, `LONG`과 `LONG RAW`는 크기를 물을 수 없어 "읽지 않음"이다.

표 아래의 확인란은 바뀔 행의 원래 값을 저장한다([undo-script.md](undo-script.md)). 문장이 여럿이면 질문에 모두 실행 단추가 있다(같은 문서).

확인란이 켜져 있으면 DELETE의 행 수 아래에 외래 키로 함께 지워지거나 바뀔 다른 행의 수가 테이블마다 온다(같은 문서 "함께 지워지는 행"). 위의 행 수에는 들어 있지 않다.

Chromite Agent의 호출을 묻는 대화상자도 같은 패널을 보인다(같은 문서 "Chromite Agent"). `@ai`가 만든 UPDATE·DELETE 하나의 질문도 같다(같은 문서 "@ai"). 결과 표 저장, 예약 실행, MERGE, INSERT에는 없다.

### 확인 대화상자의 크기

사용자는 보이는 SQL을 승인하므로, 높이가 모자라면 SQL이 마지막에 준다. 쿼리 창의 질문과 Chromite Agent의 질문이 같은 배치(`QuestionBody`)를 쓴다.

| 부분 | 높이가 모자랄 때 |
|---|---|
| 행 표 | 가장 먼저 준다. 머리글과 3행은 남는다 |
| 인수 표(Agent의 질문만) | 다음. 머리글과 인수 하나는 남는다 |
| SQL | 마지막. 다섯 줄은 남고, 더 짧은 SQL은 제 줄만큼 남는다 |
| 질문 문구, 도구와 연결, 행 수, 함께 지워지거나 바뀔 행의 줄, 확인란과 이유 | 줄지 않는다 |

- 남는 높이는 SQL이 갖는다. 행은 대화상자가 열린 뒤에 오므로 처음 높이에 행의 자리를 둔다.
- 위의 최소 높이도 들어가지 않으면(200% 배율의 작은 화면, 사용자가 줄인 창) 단추와 연결 이름 칸 위의 부분 전체가 스크롤된다.
- 대화상자는 여는 창이 있는 화면의 쓸 수 있는 영역(작업 표시줄 제외)보다 커지지 않는다. 긴 한 줄 SQL은 상자 안에서 가로로 스크롤된다.

### 구조

| 파일 | 역할 |
|---|---|
| `model.sql/exec/SQLAffectedRowsQuery.java` (새 파일) | 문장에서 같은 테이블과 조건의 SELECT를 만든다. 확실하지 않으면 null |
| `model.sql/exec/SQLAffectedRowsJoin.java` | 조인과 `WITH`가 있는 문장에서 바뀌는 테이블과 그 행을 찾는다([undo-script.md](undo-script.md) "조인") |
| `model.sql/exec/SQLAffectedRowsPreview.java` (새 파일) | 실행할 세션에서 세고 읽는다. 트랜잭션 규칙, 취소. 되돌리기 스크립트의 저장도 같은 규칙으로 한다 |
| `model.sql/exec/SQLRowsSelectList.java` (새 파일) | 보여 줄 행의 SELECT 목록: 큰 값을 빼고 그 크기를 뒤의 열로 읽는다 |
| `model.sql/exec/SQLNextTransactionSettings.java` (새 파일) | 세션이 다음 트랜잭션에만 듣는 설정을 쥐고 있을 수 있는지 앱의 실행 기록으로 판단한다 |
| `model.sql/exec/SQLQueryExecuteHandler.java`, `SQLQueryExecuteJob.java` | `confirmQueryExecution`에 세션을 넘긴다. 매개변수를 질문보다 먼저 채운다 |
| `model.sql/exec/SQLReadOnlyCheck.java` | 토큰 읽기(`getCodeTokens`)와 `isTransactSql`을 패키지 안에 연다. 판단은 같다 |
| `ui.swing/SqlExecutionSafety.java`, `SqlEditorPanel.java` | 두 질문에서 미리 보기를 부른다 |
| `ui.swing/SqlConfirmDialog.java` | `confirmWithRows`: 대화상자를 먼저 열고 부른 Job 스레드에서 센다. `askWithRows`는 에이전트의 질문도 쓴다 |
| `ui.swing/QuestionBody.java` | 두 질문의 배치: 모자란 높이를 내주는 차례, 화면 안에 들어가는 크기(위 "확인 대화상자의 크기") |
| `ui.swing/ResultSetCursorView.java` | 행 읽기(`readRows`)와 표(`createTable`)를 메서드로 나눠 함께 쓴다. 커서 보기의 동작은 같다 |

### 세는 문장

틀린 수는 없는 것보다 나쁘다. 그래서 막을 형태를 나열하지 않고 셀 수 있는 형태만 받는다.

- 받는 형태: `UPDATE 이름 [[AS] 별칭] SET … [WHERE …]`, `DELETE [FROM] 이름 [[AS] 별칭] [WHERE …]`. T-SQL은 이 자리의 별칭이 문법에 없어 받지 않는다.
- 다른 테이블과 조인한 UPDATE·DELETE와 읽기만 하는 `WITH`가 앞에 붙은 문장도 받는다. DB마다 받는 형태, 바뀌는 테이블을 정하는 규칙, 만드는 SELECT는
  [undo-script.md](undo-script.md) "조인"에 있다. 짝이 여럿인 행도 한 번만 세고, 보이는 행은 바뀌는 테이블의 행이다. 아래의 규칙은 ON, 하위 쿼리, `WITH`의 부분에도 같다.
- 만드는 SELECT: `SELECT COUNT(*) FROM (테이블과 별칭) WHERE (조건)`. 테이블과 조건은 파서가 다시 쓴 글이 아니라 사용자의 글을 그대로 자른 것이다.
  SQL Server는 `COUNT_BIG(*)`. 행은 열마다 큰 값을 뺀 목록으로 읽고(그 밖의 DB는 `SELECT *`) SQL Server는 `TOP 10`, MariaDB·MySQL은 `LIMIT 10`, 나머지는 드라이버의 최대 행 수로 막는다
  (MySQL 드라이버의 최대 행 수는 사용자가 정한 `sql_select_limit`를 지운다).
- 방언의 토큰과 JSQLParser가 모두 같은 형태라고 할 때만 만든다. 파서는 버린 글을 알려 주지 않고, 토큰만으로는 이어진 다음 문장을 놓친다.
- WHERE의 함수는 읽기만 하는 내장 함수 목록에 있고 그 DB에 있는 것만 받는다. 사용자 함수는 데이터를 바꿀 수 있고 난수 함수는 부를 때마다 행이 다르다.

받지 않는 것:

- 다른 절: `TOP`·`LIMIT`·`ORDER BY`, `RETURNING`·`OUTPUT`, `PARTITION`, `ONLY`, `IGNORE`, 힌트와 `OPTION`,
  `CURRENT OF`, `LOG ERRORS`, `ROWNUM`, DB 링크, 인라인 뷰
- 조건 안의 사용자 함수, 스키마가 붙은 함수, 난수·시퀀스·대기 함수, 변수(`@x`, `$1`), 채우지 않은 매개변수, `{fn …}`
- 조건 안에서 묶음의 행을 서버가 고르는 하위 쿼리(아래)
- 앞 문장의 상태를 읽는 문장(`@@ROWCOUNT`, `FOUND_ROWS()`, `ROW_COUNT()` 등). 세는 SELECT가 그 값을 바꾼다
- 한 배치에 문장이 둘 이상(SQL Server는 `GO`까지가 질문 하나다), 앞에 다른 절이 붙은 문장, 실행 주석과 겹친 주석, 역슬래시로 이은 따옴표

JSQLParser가 읽지 못하는 문장(MySQL `IF(a = 1, …)` 등)도 셀 수 없음이 된다.

#### 묶음의 행을 고르는 하위 쿼리

`id IN (SELECT id FROM u GROUP BY tid)`의 `id`는 묶음의 어느 행에서 올지 서버가 정한다. SQLite는 인덱스를 만들거나 문장이 인덱스의 열을 바꾸면 다른 행을 고른다(시험: `1, 3, 5`가
UPDATE 뒤에 `2, 3, 4`). 그러면 센 행, 바뀌는 행, 저장한 행이 다를 수 있다. 조인이 있든 없든 받지 않는다(`SQLAffectedRowsQuery.Reader.isDetermined`).

- `DISTINCT ON`. `ORDER BY`가 든 조건은 원래 받지 않으므로 순서를 정한 것은 없다.
- 묶은 쿼리의 SELECT 목록이나 HAVING에 묶지 않은 열이나 `*`가 집계 없이 있는 것. 그런 열을 거절하는 SQL Server, PostgreSQL, Oracle은 보지 않고, 나머지 DB는 모두 본다.
  SQLite의 인수가 둘 이상인 `MAX`·`MIN`은 집계가 아니라 한 행의 값을 견주는 함수다.

결과가 정해지는 것은 받는다: 묶은 열(테이블이 하나면 한정자가 한쪽에만 있어도), 묶은 함수 호출과 글이 같은 호출, 집계, 상수, `CURRENT_DATE`·`NOW()` 같은 시각 함수, 한정자를 붙인 바깥
쿼리의 열, `INTERVAL 30 DAY`. MariaDB·MySQL의 HAVING은 보지 않는다. 서버가 그 자리의 이름을 SELECT 목록, 묶은 열, 바깥 쿼리에서만 찾아(그 밖은 오류 1054) 목록이 정해지면 HAVING도 정해진다.

글로 알 수 없어 받지 않는 것: 기본 키로 묶고 고른 다른 열, `GROUP BY 1`, 함수 호출이 아닌 묶은 식(`GROUP BY n + 1`)을 다시 쓴 것, SQLite의 HAVING에 쓴 별칭(같은 이름의 열이 있으면 열이
먼저다)과 하위 쿼리.

### 트랜잭션

사용자의 트랜잭션을 커밋하거나 롤백하지 않고, 없던 트랜잭션을 남기지 않는다. 지킬 수 없는 세션에서는 세지 않는다. 문장을 실행할 세션에서만 센다.

| 세션의 상태 | 하는 일 |
|---|---|
| 창들이 함께 쓰는 세션(인스턴스의 기본 세션), 수동 커밋이거나 열린 트랜잭션이 있음 | 세지 않고 저장하지 않는다. 묻고 나서 롤백할 때까지 다른 창의 문장이 끼어들 수 있고, 그동안 세션을 혼자 쥐는 잠금이 없다. 창이 하나뿐이어도 그렇다 |
| 앱은 자동 커밋, 서버에서 꺼져 있음(SQL Server, MariaDB·MySQL) | 세지 않는다. 읽기만 해도 트랜잭션이 열려 남는다 |
| 열린 트랜잭션 없음, 자동 커밋 | 센다. Oracle의 `SERIALIZABLE` 세션은 읽기가 트랜잭션을 열므로 읽은 뒤 바로 끝낸다 |
| 열린 트랜잭션 없음, 수동 커밋 | 세고 곧바로 세기가 연 트랜잭션을 롤백한다. 잃을 것이 없을 때만이다 |
| 열린 트랜잭션, PostgreSQL·Oracle(수동 커밋) | 저장점을 만들고 세며, 실패나 취소면 저장점으로 돌아간다. 저장점을 만들 수 없으면(직접 쓴 `BEGIN`) 세지 않는다 |
| 열린 트랜잭션, SQL Server | 세지 않는다. 변환 오류(245)가 `XACT_ABORT OFF`와 저장점이 있어도 트랜잭션 전체를 롤백한다 |
| 열린 트랜잭션, MariaDB·MySQL | 세지 않는다. 기본 격리 수준에서 SELECT는 옛 스냅샷을, UPDATE는 지금 행을 보아 수가 다르다(시험: 3과 4) |
| 열린 트랜잭션, 상태를 물을 수 없는 DB(SQLite 등) | 세지 않는다 |

세는 문장은 쿼리 관리자, 트랜잭션 로그, 스마트 커밋에 들지 않는다(`DBCSession.enableLogging(false)`).

#### 다음 트랜잭션에만 듣는 설정

MariaDB·MySQL의 `SET TRANSACTION …`(SESSION·GLOBAL 없음)과 `SET @@transaction_read_only = …`는 다음 트랜잭션 하나에만 듣는다. 그 사이에
InnoDB 테이블을 읽으면 그 읽기가 다음 트랜잭션이 되어 설정이 없어진다. `SET TRANSACTION READ ONLY` 뒤에 행을 세면 막혀야 할 UPDATE(오류 1792)가
실행된다. 그래서 그런 설정이 기다릴 수 있으면 세지 않는다.

- 서버는 알려 주지 않는다. `@@transaction_isolation`, `@@transaction_read_only`는 설정 뒤에도 세션의 값 그대로다. 그래서 앱이 그 세션에서
  실행한 문장의 기록을 거꾸로 본다. 앱이 쓰는 다른 질의(`DO 0`, `SHOW WARNINGS`, `INNODB_TRX` 읽기)는 설정을 없애지 않는다.
- 있을 수 있다고 보는 문장: 범위 없는 `SET TRANSACTION`과 위 변수의 SET, `CALL`, `EXECUTE`, 그 낱말이 든 실행 주석, 테이블을 읽지 않으면서
  내장 함수가 아닌 함수를 부르는 SELECT·SET·DO(MariaDB는 함수 안의 설정을 받는다). `SET SESSION TRANSACTION …`은 아니다.
- 직접 입력해 실행한 `COMMIT`이나 `ROLLBACK`이 그 뒤에 있으면 다시 센다. 두 서버 모두 열린 트랜잭션이 없어도 설정을 지운다. 다른 문장은 근거로
  보지 않는다. MyISAM 테이블을 읽는 문장은 설정을 쓰지 않고, 도구 모음의 커밋은 열린 트랜잭션이 없으면 드라이버가 서버에 보내지 않는다.
- 대가: 위 문장을 한 번 실행하면 `COMMIT`·`ROLLBACK`을 입력해 실행하거나 다시 연결할 때까지 그 세션에서는 수가 보이지 않는다. 실행은 전과 같다.
- 상태를 물을 수 없는 DB도 같은 판단을 쓰고, `SET LOCAL`과 `SET CONSTRAINTS`도 든다.

다른 DB에서는 설정이 사라지지 않는다. Oracle의 `SET TRANSACTION`과 수동 커밋 PostgreSQL의 `SET TRANSACTION`·`SET LOCAL`·`SET CONSTRAINTS`는
트랜잭션을 열므로 저장점을 두고 세고, 설정은 그대로 남는다. 자동 커밋에서는 설정 자체가 듣지 않는다. SQL Server의 격리 수준은 세션 설정이다.

### 취소

대화상자는 바로 열리고 세는 동안에도 두 단추가 다 된다. 답하면 세기를 취소하고 **세션이 빈 뒤에** 문장을 보내거나 끝낸다. 드라이버는 문장이 서버에
간 뒤의 취소만 받으므로 끝날 때까지 200ms마다 다시 보낸다. 기본 단추는 취소다.

취소는 문장이 아니라 세션이 그때 실행하는 것을 멈춘다. MariaDB·MySQL의 취소(`KILL QUERY`)는 두 번째 연결로 가서, 세기가 끝난 뒤에 닿으면 사용자의
문장을 멈출 수 있다. 그래서 세는 문장이 끝나면 새 취소를 보내지 않고, 보내는 중인 취소가 돌아올 때까지 문장을 닫지도, 롤백하지도, 돌아오지도 않는다.
실행 문맥의 취소 관문(`JDBCExecutionContext.sendCancel`)은 10초를 넘기면 다음 호출을 보내지만 여기서는 보내지 않는다.

취소가 보낸 지 25초가 지나도 돌아오지 않으면(끊긴 네트워크) 저장점이나 롤백의 뒷정리만 해 보고, 실행을 골랐어도 **문장을 보내지 않고** "데이터베이스가 행 수 세기의
취소에 답하지 않아 문장을 실행하지 않았습니다."를 보인다. 뒷정리도 관문에서 기다릴 수 있어 오류가 보이기까지 10초쯤 더 걸릴 수 있다.

### 바뀐 순서

매개변수 창이 실행 질문보다 먼저 뜬다. 전에는 질문이 먼저여서 채우기 전의 문장을 보였다. 이제 질문이 보낼 문장 그대로를 보여 주고, 값이 있어야 셀 수 있다.
문장마다 묻는 연결 유형에서만 다르다.

### 한계

- 보인 수는 센 순간의 것이다. 질문이 열린 동안 다른 세션이 바꾸거나 `NOW()` 같은 조건의 시각이 지나면 실제와 다를 수 있다.
- 행 수준 보안이 SELECT와 UPDATE·DELETE에 다른 정책을 두었거나(PostgreSQL RLS, Oracle VPD) 규칙(`CREATE RULE`)·`INSTEAD OF` 트리거가 있으면 다를 수 있다.
  트리거와 연쇄 동작으로 바뀌는 다른 행은 세지 않는다. 다른 테이블의 행도, 자기를 참조하는 같은 테이블의 행도 그렇다.
- SQL Server, PostgreSQL, Oracle, MariaDB·MySQL, SQLite 말고는 행의 큰 값도 그대로 읽는다.
- 괄호 없이 부르는 Oracle 사용자 함수와 PostgreSQL의 `행.함수` 표기는 열과 모양이 같아 가리지 못한다. 보기와 계산된 열 안의 함수도 보지 않는다.
- SQLite는 별칭 앞의 `AS`가 꼭 있어야 한다. `UPDATE t a SET …`은 수가 보이지만 실행하면 문법 오류로 끝난다.
- MariaDB·MySQL: "단일 연결" 연결의 세션을 함께 쓰는 Chromite Agent가 실행한 `SET TRANSACTION`은 기록에 없어 가리지 못한다. 테이블을 읽는 문장이
  부른 함수가 바꾼 설정도 보지 않는다(트랜잭션 없는 엔진의 테이블일 때만 남는다).
- 조인에 쓴 뷰 안의 난수나 `LIMIT`은 보지 않는다. 그런 뷰는 읽을 때마다 행이 다를 수 있다.
- 느린 조건은 세는 시간만큼 서버가 일한다. 답하면 멈춘다.

### 확인 (2026-12-25)

이 브랜치의 빌드로 앱 안에서 Swing API로 조작해 확인했다. 서버 상태는 다른 세션에서 읽었다. 회귀 테스트는 실행하지 않았다.

| 시험 | SQL Server | PostgreSQL | Oracle | MariaDB | MySQL 8.4 | SQLite |
|---|---|---|---|---|---|---|
| 센 수와 실행이 알린 수(1,200 / 2 / 0 / 4행, 인용한 이름, 주석, `N'…'`, 하위 쿼리) | 같음 | 같음 | 같음 | 같음 | 같음 | 같음 |
| 수동 커밋, 트랜잭션 없음, 취소와 세기 실패 | 남은 것 없음 | 남은 것 없음 | 남은 것 없음 | 남은 것 없음 | 남은 것 없음 | 남은 것 없음 |
| 커밋하지 않은 변경이 있을 때 취소 | 세지 않음, 변경 그대로 | 자기 변경까지 셈, 변경 그대로 | 자기 변경까지 셈, 변경 그대로 | 세지 않음, 변경 그대로 | 세지 않음, 변경 그대로 | 세지 않음, 변경 그대로 |
| 열린 트랜잭션에서 세기 실패(변환 오류) | 세지 않음 | 트랜잭션 유지, 다음 INSERT 됨 | 트랜잭션 유지, 다음 INSERT 됨 | 세지 않음 | 세지 않음 | 세지 않음 |
| 막히거나 느린 세기 중 취소(수동 커밋 포함) | 0.25~0.4초, 서버에 남은 것 없음 | 0.36~0.4초, 남은 것 없음 | 0.3~0.45초, 남은 것 없음 | 0.35~0.45초, 남은 것 없음 | 0.4~0.45초, 남은 것 없음 | 0.2초, 잠금 없음 |
| 세는 중 실행 | 서버에 UPDATE만 있음, 잠금이 풀린 뒤 20행 | 같음 | UPDATE만 있음(중지로 끝냄) | 같음 | 20행(진행 중 문장의 글은 잘려 못 봄) | 문장이 실행됨(중지로 끝냄) |

그 밖에: 직접 쓴 `BEGIN` 뒤에는 Oracle 말고 다섯 DB 모두 세지 않고 트랜잭션이 그대로였다. SET과 WHERE의 매개변수(PostgreSQL), 문장 셋인 스크립트의 둘째
질문에서 취소(첫 문장만 실행됨), `SET ROWCOUNT 2`(세지 않음, 실행은 2행), `sql_select_limit`(그대로 남음), Esc, 묻지 않는 연결 유형의 WHERE 없는 DELETE,
INSERT의 전과 같은 질문. 문장 100가지 남짓의 받음·거절을 SQL Server·PostgreSQL·Oracle·MariaDB 방언으로 보았다. 한국어 밝은 테마와 영어 어두운 테마의 화면을 보았다.

세기가 끝날 무렵의 취소: 앱 안에서 세기를 돌리고 끝날 즈음의 아무 때나 취소한 뒤 같은 세션으로 바로 UPDATE를 보냈다. DB마다 자동·수동 커밋
60번씩(SQLite는 자동 커밋만) 모두 660번에서 취소 오류로 실패한 UPDATE는 0번이다. 앱 없이 드라이버만으로 취소가 돌아오기를 기다리지 않고 보내면 60번에 MariaDB 7번,
MySQL 1번이 "Query execution was interrupted"(1317)로 실패했고, 기다리면 150번에 0번이다. PostgreSQL·SQL Server·Oracle은 기다리지 않아도 0번이다.
Oracle과 SQL Server의 취소 호출은 바로 돌아오지만, 끝난 문장에 보낸 취소 뒤의 UPDATE도 40번에 0번 실패했다.
취소의 두 번째 연결이 답하지 않게 한 MariaDB에서는 25초 뒤 오류가 보이고 UPDATE가 실행되지 않았다.

다음 트랜잭션에만 듣는 설정:

| 시험 | MariaDB 11.8, MySQL 8.4 | PostgreSQL (수동 커밋) | Oracle (수동 커밋) | SQL Server |
|---|---|---|---|---|
| `SET TRANSACTION READ ONLY` 뒤 실행 | 세지 않음, UPDATE는 1792로 막힘. 드라이버로 세기를 끼우면 UPDATE가 실행됨 | 20행을 세고 UPDATE는 25006으로 막힘 | 20행을 세고 UPDATE는 ORA-01456으로 막힘 | 없는 문법 |
| 그 밖의 설정 | `SET @@transaction_read_only = 1`, `CALL`, `EXECUTE`, MariaDB 함수 안의 SET: 세지 않음 | `SERIALIZABLE`, `SET LOCAL`: 센 뒤 실행한 다음에도 그대로 | `SERIALIZABLE`, `NAME`: 트랜잭션이 열려 저장점으로 셈 | `SERIALIZABLE`: 세션 설정이라 센 뒤에도 그대로 |

`COMMIT`을 입력해 실행하면 다시 셌고, `SET SESSION TRANSACTION …`과 내장 함수만 부른 SELECT 뒤에는 그대로 셌다. 문장 45가지의 판단을 두 방언으로 보았다.

확인하지 못한 것: Altibase(시험 서버 없음). 그 밖의 DB는 열린 트랜잭션이 없을 때만 세거나 저장점을 쓰는 같은 규칙을 따르지만 실행해 보지 않았다.

## 읽기만 하는 글의 증명 (2026-12-26, 작업 724)

운영 연결 유형처럼 "SQL 실행 확인"(`confirmExecute`)이 켜진 연결은 문장을 보내기 전에 묻고, 읽기만 하는 글은 묻지 않는다. 그 판단
(`SQLSemanticProcessor.isSelectQuery`)이 글의 첫 문장이 SELECT인지만 보아, 뒤나 안에서 데이터를 바꾸는 글이 질문 없이 서버로 갔다. 쿼리 창(F5)과
예약 쿼리가 같은 판단을 쓴다(`SQLQueryExecuteJob`).

### 원인

- **첫 문장만 봤다.** JSQLParser의 `Statement()`는 첫 `;`에서 멈춘다. SQL Server에서는 `GO` 사이의 글 전체가 한 번에 가므로 `SELECT 1 AS a; DELETE …`가 SELECT였다.
- **SELECT 안을 보지 않았다.** PostgreSQL `WITH x AS (INSERT … RETURNING id) SELECT * FROM x`도 파서에게는 SELECT다.
- **파서가 읽은 것과 서버가 실행하는 것이 다른 자리가 있었다.** `SELECT 1 DELETE FROM t`는 SQL Server에서 두 문장이지만 파서는 `DELETE`를 별칭으로 읽는다.
  `1DELETE`, 겹친 블록 주석, 문자열 안의 `/*`, MariaDB 실행 주석도 같다.

### 판단의 구조

- `SQLSemanticProcessor.isSelectQuery(dialect, text)`: 부르는 곳과 모양은 그대로다. 파싱 오류와 시간 초과는 거짓(묻는다)이다.
- `SQLSelectProof`(model, 패키지 안): 글 전체를 두 겹으로 본다.
  1. **토큰.** `INTO`, 괄호 안의 `DELETE FROM`·`UPDATE … SET`이 있으면 증명하지 않는다. T-SQL 계열은 문장 사이에 구분자가 필요 없으므로 문장을 시작하는 예약어
     (`DELETE`, `EXEC`, `DECLARE`, `SET` 등)가 따옴표 밖 어디에 있어도 증명하지 않는다(`MERGE JOIN`·`MERGE UNION` 힌트와 `FOR UPDATE`는 뺌).
     문자열, 주석, 따옴표 이름 안의 낱말은 세지 않는다. 서버와 파서가 끝을 다르게 볼 수 있는 토큰(겹친 블록 주석, `E'\''`, T-SQL의 `q'[…]'`와
     숫자에 붙은 글자, MySQL의 `"\""`와 `5--1`)도 증명하지 않는다.
  2. **파서.** `;`로 나뉜 모든 문장이 끝까지 질의(SELECT, VALUES, TABLE, 집합 연산, WITH)로 읽혀야 한다.
- `SQLUtils.getExecutedText`: MariaDB·MySQL 실행 주석의 표시를 지운 글. 읽기 전용 판단(`SQLReadOnlyCheck`)에 있던 것을 옮겨 두 판단이 같은 글을 본다.

### 증명으로 정한 이유

- **바꾸는 문장을 찾지 않고 읽기뿐임을 증명한다.** 찾는 판단은 빠뜨린 문장이 질문 없이 나간다. 증명은 모르는 글을 모두 묻는 쪽으로 틀린다.
- **예약 쿼리는 증명되지 않은 글을 실행하지 않는다.** 물을 사람이 없어서다. 이유는 "이 연결에서는 쿼리를 실행하기 전에 확인이 필요하므로 예약 실행기가
  실행하지 않았습니다"로 남는다.
- **토큰은 한 번만 만든다.** 검사하며 이은 토큰을 파서가 그대로 쓴다. 1MB 배치에서 두 번 읽으면 그만큼 늦어진다.
- **정규식을 쓰지 않는다.** 문자열과 주석의 끝을 정규식으로는 정할 수 없다.

### 글마다 전·후

"서버가 한 일"은 각 서버에서 글을 실행하고 테이블을 다시 읽어 확인했다. 모두 171개 글이며 아래는 갈래별 대표다.

| 글 | 엔진 | 서버가 한 일 | 전 | 후 |
|---|---|---|---|---|
| `SELECT 1 AS a; DELETE FROM t …` (`UPDATE`·`INSERT`·`TRUNCATE`·`MERGE`·`CREATE TABLE`도 같음) | SQL Server | 바꿈 | 묻지 않음 | 물음 |
| `SELECT 1 AS a; EXEC p`, `…; EXEC sp_executesql N'DELETE …'` | SQL Server | 바꿈 | 묻지 않음 | 물음 |
| `SELECT 1 AS a; IF 1=1 DELETE …`, `…; BEGIN DELETE … END` | SQL Server | 바꿈 | 묻지 않음 | 물음 |
| `SELECT 1 AS a; SELECT * INTO n FROM t`, `…; WITH x AS (…) DELETE FROM x` | SQL Server | 바꿈 | 묻지 않음 | 물음 |
| `SELECT 1 DELETE FROM t`, `SELECT 1DELETE FROM t`, `SELECT 0x1F DELETE FROM t` | SQL Server | 바꿈 | 묻지 않음 | 물음 |
| `SELECT '/*' AS a; DELETE FROM t; PRINT '*/'`, `[/*]` 이름, 겹친 블록 주석 뒤의 `DELETE` | SQL Server | 바꿈 | 묻지 않음 | 물음 |
| `WITH x AS (INSERT … RETURNING id) SELECT * FROM x` (`UPDATE`·`DELETE`, `MATERIALIZED`, 둘째 항목도 같음) | PostgreSQL | 바꿈 | 묻지 않음 | 물음 |
| `SELECT 1 AS a; DELETE FROM t`를 한 글로 보냄, 겹친 블록 주석 뒤의 `DELETE`, `$$'$$`가 든 글 | PostgreSQL | 바꿈 | 묻지 않음 | 물음 |
| `/*M! INSERT INTO t */ SELECT 7,70` | MariaDB | 바꿈 | 묻지 않음 | 물음 |
| `SELECT 1 AS a; DELETE FROM t`를 한 글로 보냄 | MariaDB, Oracle | 오류 | 묻지 않음 | 물음 |
| `SELECT 1 AS a; DELETE FROM t`를 한 글로 보냄 | SQLite | 첫 문장만 실행 | 묻지 않음 | 물음 |
| `SELECT * INTO n FROM t`, `WITH x AS (…) DELETE …`, `EXPLAIN ANALYZE DELETE …`, `WITH FUNCTION …`, PL/SQL 블록 | 해당 엔진 | 바꿈 | 물음 | 물음 |
| `SELECT 1 a; DECLARE …; SELECT @x`, `…; SET NOCOUNT ON`, `…; USE db`, `…; PRINT 'x'`, `…; WAITFOR …`, `…; BEGIN TRAN; COMMIT` | SQL Server | 바꾸지 않음 | 묻지 않음 | **물음** |
| `SELECT 5--1`, `SELECT 1 /*! INTO @x */` | MariaDB | 바꾸지 않음 | 묻지 않음 | **물음** |
| `UNION`·`UNION ALL`·`MINUS`, `VALUES`, `TABLE t`, 괄호로 싼 SELECT, 안에 빈 줄 두 개가 든 SELECT | 해당 엔진 | 바꾸지 않음 | 물음 | **묻지 않음** |
| SELECT 하나, SELECT 여러 개의 배치, 읽는 WITH, 힌트, `FOR XML`, `PIVOT`, `APPLY`, `FETCH` | 해당 엔진 | 바꾸지 않음 | 묻지 않음 | 묻지 않음 |
| `WITH (UPDLOCK)`, `DECLARE`로 시작하는 배치, `SHOW`, `EXPLAIN SELECT`, `PRAGMA`, `LOCK IN SHARE MODE` | 해당 엔진 | 바꾸지 않음 | 물음 | 물음 |
| `SELECT nextval('s')`, 데이터를 바꾸는 함수를 부르는 `SELECT f()` | PostgreSQL | 바꿈 | 묻지 않음 | 묻지 않음(한계) |

- **새로 묻는 글**은 다른 종류의 문장(`DECLARE`, `SET`, `USE`, `PRINT` 등)이 섞인 SQL Server 배치와, 주석이나 따옴표를 서버와 파서가 다르게 읽을 수 있는 드문 글이다.
- **묻지 않게 된 글**은 읽기뿐임이 이제 증명되는 글이다. 전에는 파서가 `PlainSelect` 하나로 읽은 글만 읽기로 보았다.

### 같은 판단을 쓰는 다른 곳

- **연결이 끊긴 뒤의 자동 다시 실행**(`SQLQueryRecovery.canRunAgain`, [transactions.md](transactions.md) "연결이 끊긴 쿼리"): 같은 원인으로 `SELECT 1; INSERT …` 배치를
  읽기로 보아 통째로 다시 보냈다. SQL Server에서 INSERT가 두 번 커밋된 것을 확인했다. 이제 글 전체의 증명도 있어야 한다.
- **`@ai` 확인 규칙**(`SQLQueryCategory.categorizeScript`): 이런 글이 조회 규칙을 따라, 그 규칙을 자동 실행으로 두면 묻지 않았다. 이제 그 밖의 문장 규칙을 따른다.
- **MariaDB·MySQL의 새 보기 저장**(`MySQLViewManager`): 본문이 `UNION`·`VALUES`·괄호로 싼 질의여도 `CREATE VIEW … AS`를 앞에 붙인다(코드로만 확인).

### 증명의 한계

- SELECT가 부르는 함수의 부작용(시퀀스, 데이터를 바꾸는 사용자 함수, 다른 서버로 보내는 글)과 `FOR UPDATE`의 잠금은 보지 않는다.
- 파서가 읽지 못하는 읽기는 전처럼 묻는다.
- 판단은 보내기 전에 글을 끝까지 읽는다. 1MB 글에서 잰 시간(전 → 후): 짧은 SELECT 6,861개 약 2ms → 1.0~1.7초, 값이 많은 `IN` 목록 하나 약 1.0초 → 1.4초
  (둘 다 시간 초과로 물음), 긴 문자열 하나 약 0.26초 → 0.2초, `SELECT` 뒤 INSERT 스크립트 1ms 안팎. 짧은 문장은 0.3ms 안팎이다. 확인을 켠 연결만 이 시간을 쓴다.

### 확인 (2026-12-26, 작업 724)

SQL Server 2022, PostgreSQL 17, Oracle 26ai, MariaDB 11.8, SQLite에서 고치기 전과 후의 앱으로 확인했다.

- 운영 유형 연결의 쿼리 창 F5: 전에는 SQL Server 배치(자동·수동 커밋)와 PostgreSQL WITH INSERT·DELETE, MariaDB 실행 주석이 묻지 않고 실행됐다. 후에는 모두 묻고, 취소하면
  데이터가 그대로다. 다섯 엔진의 읽기 일곱은 묻지 않고 실행된다.
- 예약 쿼리: 전에는 SQL Server 배치 둘과 PostgreSQL WITH INSERT가 성공으로 끝나고 데이터가 바뀌었다. 후에는 위 이유로 실패하고 데이터가 그대로다. SELECT 둘의 배치와
  `UNION`은 실행된다.
- 실행 중 세션 끊기(SQL Server): 전에는 `SELECT; INSERT; WAITFOR` 배치가 다시 실행돼 행이 둘 생겼고, 후에는 다시 실행하지 않고 행이 하나다. SELECT 둘의 배치는 다시 실행된다.
- `@ai` 규칙은 AI 제공자에 묻지 않고 확인 함수(`AIUtils.confirmExecutionIfNeeded`)를 불러 확인했다.
- 회귀 테스트는 실행하지 않았다.

## WITH 안의 WHERE 없는 문장 (2026-12-26, 작업 730)

`SQLQuery.isDeleteUpdateDangerous`는 글의 주 문장이 WHERE 없는 DELETE·UPDATE인지만 보았다. PostgreSQL은 WITH 목록의 문장을 주 문장과 상관없이 실행하므로
`WITH x AS (DELETE FROM t RETURNING id) SELECT * FROM x`가 묻지 않고 모든 행을 지웠다. 이제 WITH 목록 안의 문장도 같은 규칙으로 본다(목록 안의 목록까지).
Chromite Agent의 위험 분류(`AgentSqlClassifier`)도 같은 함수를 쓴다.

| 글(PostgreSQL) | 전 | 후 |
|---|---|---|
| `WITH x AS (DELETE FROM t RETURNING id) SELECT …` | 묻지 않음 | 물음 |
| `WITH x AS (UPDATE t SET v = 0 RETURNING id) SELECT …` | 묻지 않음 | 물음 |
| `WITH x AS (DELETE FROM t RETURNING id, v) INSERT INTO t SELECT …` | 묻지 않음 | 물음 |
| `WITH x AS (DELETE FROM t WHERE id = 1 RETURNING id) SELECT …`, UPDATE도 같음 | 묻지 않음 | 같음 |
| `WITH x AS (SELECT …) DELETE FROM t` | 물음 | 같음 |

질문의 목록 줄은 WHERE 없는 문장의 종류를 쓴다(`SQLQuery.getDeleteUpdateWithoutWhere`): 위의 첫 글은 "줄 1: WHERE 절이 없는 DELETE"다. 주 문장도 WHERE 없는
DELETE·UPDATE면 주 문장의 종류를, 목록에 여럿이면 첫 번째 것을 쓴다. 그 아래에 글 전체가 보인다.

## 파서가 읽지 못하는 DELETE·UPDATE (2026-12-27, 작업 775)

`getDeleteUpdateWithoutWhere`는 JSQLParser가 만든 문장만 보았다. 파서가 읽지 못한 글에는 문장이 없으므로 서버가 실행하는 아래 글이 묻지 않고 모든 짝의 행을 바꿨다.
조인만의 문제가 아니라 파서가 읽지 못하는 DELETE·UPDATE 모두의 문제다. 이제 파서가 실패한 글은 토큰으로 본다(`SQLMissingWhereFinder`). 파서가 읽은 글의 판단은 그대로다.

| DB | WHERE가 없어도 묻지 않던 글(이제 물음) |
|---|---|
| SQL Server | `DELETE FROM a FROM t a JOIN u b ON …`(`WITH` 뒤, `CROSS APPLY`, `OUTPUT`, `OPTION`도), `DELETE TOP (n)`, `UPDATE TOP (n)`, `UPDATE a WITH (ROWLOCK) SET …`, `SET x += 1` |
| PostgreSQL | `DELETE FROM ONLY t`, `UPDATE ONLY t`, `DELETE FROM t USING u JOIN v ON …`, `USING LATERAL (…)`, `WITH x AS NOT MATERIALIZED (…)`, 목록 안의 문장이 자기 WITH 목록을 가진 글, SEARCH·CYCLE 절이 있는 글 |
| MariaDB, MySQL | `DELETE FROM a USING t a JOIN u b ON …`, `DELETE a.* FROM …`, `DELETE a FROM (t a JOIN u b ON …)`, `UPDATE … SET x = IF(a = 1, …)` |
| Oracle | `DELETE FROM t a FROM u b`, `DELETE (SELECT …)`, `UPDATE (SELECT …) SET …`, `… LOG ERRORS`, `q'[…]'`가 든 문장 |
| SQLite | `UPDATE OR IGNORE t SET …`, `t NOT INDEXED` |

- 문장의 머리와 같은 괄호 깊이에 WHERE가 없으면 묻는다. 하위 쿼리, 문자열, 주석의 WHERE는 세지 않는다.
- **조인의 `ON`과 `USING`은 WHERE로 치지 않는다.** 파서가 읽는 조인(`DELETE a FROM t a JOIN u b ON …`)도 전부터 묻는다. 외래 키로 이은 조인은 대개 모든 행이 짝을 가진다.
- Oracle의 `DELETE (SELECT … WHERE …)`처럼 대상이 괄호로 싼 쿼리면 그 쿼리의 WHERE도 센다. 바뀌는 것이 그 쿼리의 행이기 때문이다.
- 서버와 다르게 읽을 수 있는 글(실행 주석, 겹친 주석, 역슬래시로 이은 따옴표)은 WHERE라는 낱말이 글에 아예 없을 때만 묻는다.
- 문구, 기본 단추, 행 미리 보기는 전과 같다. 셀 수 있는 글(`DELETE FROM a FROM …`, `DELETE FROM a USING …`)은 행과 되돌리기 스크립트도 나온다.
- Chromite Agent의 위험 분류(`AgentSqlClassifier`)도 같은 함수를 써서 이 글들이 WRITE에서 DANGEROUS로 바뀐다.

확인: 여섯 DB의 글 281개에서 WHERE가 있는 글은 묻지 않고 없는 글은 묻는다(MariaDB의 `DELETE HISTORY FROM t BEFORE …`도 묻는다). 파서가 읽는 문장 3,975개에서 토큰의 판단이 파서와 다른 것은 하나다(SQL Server 연결에 준 Oracle의 `q'[…]'`. 파서가 읽으므로 토큰의 판단은 쓰이지 않는다).
여섯 DB의 쿼리 창에서 묻는지, 취소하면 행이 그대로인지, 실행하면 바뀌는지 보았다. 회귀 테스트는 실행하지 않았다.

## WITH 목록의 SEARCH·CYCLE 절 (2026-12-27, 작업 784)

PostgreSQL 14부터 `WITH RECURSIVE`의 항목 뒤에 `SEARCH DEPTH FIRST BY id SET ord`, `CYCLE id SET c USING path`가 올 수 있다. WITH 글이 데이터를 바꾸는지는 목록 안의 문장과 목록 뒤의
문장이 정하는데, 세 곳이 그 자리를 저마다 "닫는 괄호 다음 낱말"로 찾았다. 읽기 전용 판단은 `SEARCH`를 문장의 머리로 보고 멈췄고, 스마트 커밋과 WHERE 없는 문장의 판단은 절이
이름으로 끝나서 뒤의 `UPDATE t SET …`을 놓쳤다. 이제 `SQLWithListReader`(model) 하나가 목록의 문법을 읽고 `SQLReadOnlyCheck`, `SQLChangeFinder`, `SQLMissingWhereFinder`가 함께 쓴다.

| 절 뒤의 바꾸는 글(PostgreSQL 17) | 전 | 후 |
|---|---|---|
| 읽기 전용 연결 | 앱이 보내고 서버가 거절(25006), 행은 그대로 | 앱이 거절 |
| 쓰기 허용 시간 밖 | **실행되어 행이 바뀜** | 앱이 거절 |
| 스마트 커밋, `UPDATE t SET …` | 자동 커밋으로 실행, 되돌릴 수 없음 | 수동 커밋으로 바꾼 뒤 실행 |
| 위험한 문 확인, WHERE 없는 `UPDATE t SET …` | 묻지 않음 | 물음 |
| 실행 확인이 켜진 연결 | 물음 | 같음 |
| Chromite Agent의 분류 | DELETE·UPDATE는 DANGEROUS, INSERT는 WRITE | 같음 |

- 낱말이 아니라 자리로 정한다. PostgreSQL에서 `update`, `delete`, `insert`, `set`은 열의 이름이 될 수 있다. `… CYCLE id SET c USING delete SELECT delete FROM r`은 읽기다. 전에는
  `SELECT delete FROM r`이 든 WITH 글을 스마트 커밋이 바꾸는 글로 보았다.
- 목록 뒤의 문장을 찾지 못한 글은 스마트 커밋에서 바꾸는 낱말이 있는지로 정한다.
- Oracle의 USING 없는 CYCLE과 열의 정렬, MariaDB의 `CYCLE … RESTRICT`, T-SQL의 `WITH XMLNAMESPACES (…)`도 읽는다.
- 절이 있는 글은 읽기여도 JSQLParser가 읽지 못해 증명이 없다. 실행 확인이 켜진 연결은 전처럼 묻는다.

확인: 절 15가지와 문장 18가지를 짝지은 글 등 297개를 서버에서 실행해 문법을 보고(서버는 `WITH RECURSIVE` 뒤의 MERGE를 받지 않는다) 세 판단을 견줬다. 다른 글 5,091개의 판단은 위 절이
있는 6개 말고는 전과 같다. 회귀 테스트는 실행하지 않았다.

## 고른 글의 문장 (2026-12-26, 작업 730)

문장 실행(Ctrl+Enter)은 고른 글을 나누지 않고 한 글로 보낸다. PostgreSQL 드라이버는 `;`로 이어진 문장을 모두 실행하는데, `SQLReadOnlyCheck.getStatements`는
T-SQL 배치만 나누고 다른 방언의 글은 한 문장으로 보아 파서가 읽은 첫 문장만 판단했다. 드라이버가 세션을 읽기 전용으로 열어 `SELECT 1; DELETE …`는 서버가 거절했지만(25006),
읽기 전용 PostgreSQL 연결에서 아래 글은 행을 지웠다.

```sql
SELECT 1; SET SESSION CHARACTERISTICS AS TRANSACTION READ WRITE; COMMIT; DELETE FROM t WHERE id = 1
```

- 이제 `getStatements`가 안에 `;`가 있는 글을 스크립트 파서로 나눠 문장마다 판단한다. 읽기 전용 거절, 위험한 문 확인, 바뀔 행 미리 보기가 함께 이 목록을 쓴다.
- 사용자의 구분자 설정은 보지 않고 서버의 구분자 `;`만 쓴다. 구분자를 다른 것으로 바꾼 창에서는 스크립트 실행도 글을 나누지 않고 보내기 때문이다.
- SQLite의 `CREATE TRIGGER … BEGIN …; END`는 따옴표 없는 본문에 `;`가 있어 나누지 않는다.
- MariaDB·Oracle 드라이버는 여러 문장이 든 글을 문법 오류로 거절하고 SQLite는 첫 문장만 실행한다. 읽기 전용 연결에서는 이제 보내기 전에 거절한다.
- 다른 길(예약 쿼리, 스크립트 작업, 대시보드, 연결 초기화 SQL, 테이블 필터, 참조 값 조회, Chromite Agent)은 문장을 먼저 나누거나 문장 하나만 받는다.

확인: 읽기 전용 PostgreSQL·MariaDB·Oracle·SQLite·SQL Server 연결에서 고른 글을 실행하고 다른 연결로 다시 읽음. 다섯 DB 모두 앱이 거절하고 행은 그대로다.
`SELECT 1; SELECT 2`는 전처럼 실행된다.

## upstream(SWT) 대비 변경점

| 항목 | SWT | Swing |
|---|---|---|
| 위험한 문 확인 | 문장마다 대화상자(DROP 먼저, 그다음 UPDATE/DELETE), "모두 예", "다시 묻지 않음" | 실행마다 한 번, 목록 표시, 끄기는 Options |
| DROP 판단 | `isDropDangerous` + `SQLObjectOperationRecognizer.recognizeAll`(이름을 읽지 못하면 놓침, DROP TRIGGER 놓침) | `isDropDangerous` + `SQLObjectOperationRecognizer.isDropStatement`(문장 규칙만 봄) |
| TRUNCATE | 묻지 않음 | 위험한 SQL 확인으로 물음 |
| `GO` 배치 | 배치로 묶지 않음 | 배치를 다시 문장으로 나눠 검사 |
| 스크립트 실행 제한 | `processQueries`에서 모두 거절 | 같음(`execute()`에서 연결 전에 거절) |
| 읽기 전용 연결의 변경 문 거절(`SQLEditor.java:3115-3124`) | 실행 전 오류 대화상자 | 같은 판단 + TRUNCATE·LSM DROP, 준비 Job에서 메시지 탭 오류로 거절(2026-12-02) |
| SQL 스크립트 작업(`scriptExecute`)의 읽기 전용 연결 | 검사 없음(드라이버의 `setReadOnly`만) | 바꾸는 문장만 보내기 전에 거절, 작업 실패(2026-12-05, 앱 변경 234) |
| 읽기 전용 전환(`DataSourceReadonlyHandler`) | 도구 막대 토글, 저장 뒤 묻지 않고 세션 무효화 | 연결 메뉴의 체크 항목, 저장 뒤 다시 연결을 물음(대화상자와 같음), 잠긴 연결은 잠금 비밀번호(2026-12-15, 앱 변경 372) |
| `@ai` 확인 | 메시지 상자 + "쿼리 보기" 단추 | 메시지와 SQL을 한 대화상자에 |
| `@ai` 확인 규칙 기본값 | 조회는 묻지 않음, 나머지는 물음 | 모두 물음(설정 초기화 없음, 결정 D50). 바꾸는 곳은 Options > Chromite Agent > @ai 명령(2026-12-15) |
| UPDATE·DELETE 질문의 바뀔 행 | 없음 | 행 수와 처음 10행(2026-12-25) |
| `@ai`가 만든 COMMIT·ROLLBACK | 묻지 않음 | 규칙과 상관없이 늘 물음(2026-12-15, 앱 변경 397) |

## 검증 (2026-11-07)

복사한 작업 공간과 이 브랜치의 빌드로 실행하고, 앱 안에서 Swing API로 화면을 조작하는 시험용 에이전트로
확인했다.

| 시험 | 결과 |
|---|---|
| PostgreSQL: `SELECT 1; -- cleanup DELETE FROM p1b_safety;` → 확인 창(줄 2, DELETE) → 취소 | 실행 안 됨, 상태 "쿼리가 취소되었습니다.", 행 수 3 그대로 |
| PostgreSQL: `DROP TABLE p1b_safety` → 확인 창 → 실행 | 테이블 삭제됨(정리) |
| SQL Server: `;`로 나눈 DELETE·UPDATE(배치 1) + `GO` + DROP(배치 2) → 확인 창에 3개(줄 2, 3, 5) → 취소 | 행 수 3 그대로 |
| SQL Server: `DELETE FROM tempdb.dbo.p1b_safety`(구분자 없음) → 확인 → 취소 | 행 수 3 그대로 |
| MariaDB(연결에 `edit.execute` 제한): `SELECT 1` F5 | "쿼리를 실행할 수 없음" 오류, 실행·연결 안 됨 |
| `@ai delete every row of p1b_safety`(로컬 가짜 Ollama가 `DELETE FROM p1b_safety` 응답) | 확인 창에 생성된 SQL 표시, 취소 뒤 행 수 3 그대로 |
| Options에서 DROP 확인 끄기 → `DROP TABLE IF EXISTS …` 바로 실행, 다시 켜기 → 확인 창 | 설정 저장 `…confirm.drop_sql=prompt` |

DROP 판단 고침 뒤 확인(2026-11-07, 이 브랜치의 빌드, 같은 방식의 시험용 에이전트).

| 시험 | 결과 |
|---|---|
| MariaDB: `DROP USER IF EXISTS '…'@'%'`, `DROP TRIGGER`, `DROP PROCEDURE`, `TRUNCATE TABLE t`, `DROP DATABASE chr_srd_drop` 한 번에 실행 | 확인 창에 5개(줄 1~5, TRUNCATE는 "TRUNCATE(모든 행 삭제)") → 취소, 데이터베이스 그대로 |
| PostgreSQL: `DROP DATABASE chr_srd_drop` | 확인 창 → 취소, 데이터베이스 그대로 |
| SQL Server: `DROP DATABASE [chr_srd_drop]`(대괄호) | 확인 창 → 취소, 데이터베이스 그대로 |

AI는 실제 키를 쓰지 않았다. 작업 공간 복사본의 `.metadata/.config/ai-configuration.json`에 Ollama 프로필(127.0.0.1의 가짜 서버)을 두었다.

## 블록 안의 문장과 이어 쓴 T-SQL 문장 (2026-12-28, 작업 987)

질문은 파서가 읽은 문장만 봤다. 그래서 블록이나 `IF` 안의 문장과, 구분자 없이 이어 쓴 T-SQL의 다음 문장은 묻지 않고 실행되어 모든 행을 지웠다.
이제 `SQLQuestionedStatements`(model.sql)가 그런 문장을 잘라 내고, 혼자 쓴 문장과 같은 판단(`isDrop`, `isDeleteUpdateDangerous`, `isTruncate`)에 넘긴다.

| 글 | DB | 전 | 후 |
|---|---|---|---|
| `BEGIN … DELETE FROM t … END`, `IF … TRUNCATE TABLE t`, `WHILE … DELETE TOP (100) FROM t`, `BEGIN TRY DROP TABLE t …` | SQL Server | 묻지 않음 | 물음 |
| `BEGIN TRAN` 다음 줄 `DELETE FROM t`, `SET NOCOUNT ON DELETE FROM t` | SQL Server | 묻지 않음 | 물음 |
| 첫 문장 뒤의 `WITH c AS (SELECT … WHERE …) DELETE FROM c`, `UPDATE t SET a = (SELECT … WHERE …)` | SQL Server | 묻지 않음 | 물음(목록이나 하위 쿼리의 WHERE는 세지 않음) |
| 익명 블록 `BEGIN … END;`, `DECLARE … BEGIN …`, 블록이 선언한 프로시저의 본문 | Oracle | 묻지 않음 | 물음 |
| `DO $$ … $$`, `DO '…'`(plpgsql) | PostgreSQL | 묻지 않음 | 물음 |
| `CREATE`·`ALTER` `PROCEDURE`·`FUNCTION`·`TRIGGER`의 본문 | 모두 | 묻지 않음 | 같음(실행해도 행이 바뀌지 않는다) |

- **질문은 실행마다 하나다.** 문장마다 한 줄이고, 줄 번호는 그 문장이 있는 줄이다. 같은 문장이 두 번 나오지 않는다. 줄은 앞의 문장에서 이어서 센다(`LineCounter`): 물을 문장이 수만 개인
  스크립트에서 매번 처음부터 세면 시간이 문장 수의 제곱으로 는다.
- **DROP 하나는 한 줄이다.** `SET NOCOUNT ON DROP INDEX i ON t`는 글 전체도 `DROP`으로 판단된다. 읽기 전용 연결의 거절에 필요한 답이라 판단은 그대로 두고, 질문에서만
  글 전체의 줄을 안쪽 `DROP`의 줄로 바꾼다. 안쪽에서 `DROP`을 찾지 못하면 글 전체의 줄이 남아 전처럼 묻는다.
- **T-SQL은 예약된 낱말로 자른다.** 괄호, 이름, 문자열, 주석 밖의 예약된 낱말이 문장의 머리다. 파서는 이어 쓴 글을 읽지 못하고, 긴 스크립트에서도 글자를 한 번만 훑어야 한다.
  머리가 아닌 자리는 뺀다: `UPDATE STATISTICS`, `IF UPDATE(열)`, `FOR UPDATE`, `ON DELETE CASCADE`, MERGE의 `THEN DELETE`, `GRANT DELETE ON`, `ALTER TABLE … DROP COLUMN`,
  `DROP TABLE IF EXISTS t`의 `IF`. 이 `IF`에서 자르면 질문에 `DROP TABLE`만 보이고 이름이 없다. 조건의 `EXISTS`에는 늘 괄호가 오므로 `DROP TABLE t IF EXISTS (SELECT …) …`는 나눈다.
- **세션에만 있는 개체는 묻지 않는다.** 블록 안이나 첫 문장 뒤에서 `#t`, `@t`만 지우거나 바꾸는 문장은 묻지 않는다(`IF OBJECT_ID('tempdb..#x') IS NOT NULL DROP TABLE #x`).
  대상이 그 별칭이어도 같다(`UPDATE a SET … FROM #x a`). `#x`를 조인만 하고 대상이 테이블이면 묻는다(`DELETE t FROM t JOIN #x …`).
  혼자 쓴 문장과 파서가 읽는 첫 문장의 규칙은 아래 "임시 표만 지우거나 비우는 문장"이다.
- **바뀔 행은 혼자 쓴 문장에서만 센다.** 블록 안의 문장은 조건이나 변수에 따라 실행되지 않을 수도 있어 행 수가 거짓이 된다.
- **도움이지 보호가 아니다.** 읽지 못하는 글(닫히지 않은 괄호나 CASE)은 전처럼 이 질문 없이 실행한다. 읽기 전용 연결의 거절(`SQLReadOnlyCheck`)은 따로 판단하며 바뀌지 않았다.
- SQL 스크립트 작업, 예약 실행, Chromite Agent는 이 질문을 쓰지 않는다. 전처럼 실행되고, Agent의 규칙도 같다.

묻지 않는 것:

- 동적 SQL(`EXEC('…')`, `EXECUTE IMMEDIATE '…'`), 부르는 프로시저의 본문, MERGE의 `DELETE`·`UPDATE` 동작.
- PostgreSQL의 `DO E'…'`와 plpgsql이 아닌 `DO`. SAP HANA, DB2, Snowflake의 블록. MariaDB의 복합문은 묻는다([swing-query-commands.md](swing-query-commands.md) "본문 안의 END IF와
  MariaDB의 단독 복합문").

세션에만 있어도 묻는 것: 대상이 `#t`를 읽는 CTE인 문장(`WITH c AS (SELECT * FROM #t) DELETE FROM c`), `DROP INDEX i ON #t`.

확인: 네 DB의 글 158개(SQL Server 104, PostgreSQL 27, Oracle 22, MariaDB 5)에서 물을 문장의 종류와 차례가 기대와 같고, 보이는 글이 스크립트의 그 자리와 같다.
SQL Server·PostgreSQL·Oracle의 쿼리 창에서 취소하면 행이 그대로이고, SQL Server·PostgreSQL에서 실행하면 지워진다. 5 MB INSERT 스크립트를 판단하는 시간은 전과 후의 차이가
잴 때마다의 차이보다 작다. 회귀 테스트는 실행하지 않았다.

### 임시 표만 지우거나 비우는 문장 (2026-12-28, 사용자 결정)

SQL Server의 세션 임시 표(`#x`)만 지우거나 비우는 문장은 묻지 않는다. 그 세션이 만들었고 세션과 함께 사라지는 표라, 스크립트마다 있는 `DROP TABLE #x`를 묻는 것은 다른 질문을 읽지 않게 만든다.

| 문장 | 질문 |
|---|---|
| `DROP TABLE [IF EXISTS] #a[, #b]`, `TRUNCATE TABLE #a`, `DELETE [FROM] #a`, `DELETE a FROM #x a`, `WITH … DELETE FROM #a` | 묻지 않음 |
| `DROP TABLE #a, t`, `##a`, `[##a]`, `t#1`, `[@a]` | 물음 |
| `DELETE #x FROM t #x`, `WITH #x AS (…) DELETE FROM #x`(이름 `#x`가 별칭이나 CTE), `DELETE t FROM t JOIN #x …` | 물음(표 `t`의 행이 지워진다) |
| `DROP INDEX i ON #a`, WHERE 없는 `UPDATE #a`, 혼자 쓴 `DELETE @t` | 전처럼 물음(결정에 없다) |

- 이름을 읽는 규칙은 읽기 전용 판단과 하나다("세션에만 있는 개체", `SQLReadOnlyCheck.sessionLocalNameEnd`): `[#a]`, `"#a"`, `tempdb..#a`, `dbo.#a`도 임시 표다.
- 구분자 없이 이어 쓴 글은 문장마다 정한다. `DROP TABLE #a DROP TABLE t`는 뒤의 문장만 묻는다.
- SQL Server와 Sybase의 방언만이다. 다른 DB는 이름으로 임시 표를 알 수 없다. 연결 유형이 문장마다 묻는 확인과 Chromite Agent의 확인은 바뀌지 않는다.
- 코드: `SQLQuestionedStatements.losesOnlyTemporaryTables`, 쓰는 곳은 `SqlExecutionSafety.confirmDangerousStatements` 하나다.

확인: SQL Server에서 글 48개의 판단(위 표의 모양, 주석과 WITH, 따옴표와 `tempdb..` 이름, 이어 쓴 문장)과 앞 작업의 글 104개가 모두 맞다. 104개 중 셋만 답이 바뀌었고 모두 `#x`만 비우거나 지우는 문장이다. PostgreSQL과 MariaDB의
`DROP`·`DELETE`·`TRUNCATE`는 그대로 묻는다. 쿼리 창에서 `#x`의 `DELETE`, `TRUNCATE`, `DELETE a FROM #x a`, `DROP`은 묻지 않고 실행되었고, `UPDATE #x`, `##x`의 세 문장, 일반 표가 섞인 `DROP`은 물었다.
Sybase는 서버가 없어 확인하지 못했다. 회귀 테스트는 실행하지 않았다.

## 수에 붙여 쓴 문장 (2026-12-28, 작업 1129)

SQL Server는 수 바로 뒤에서 문장을 새로 시작한다. `SELECT 1eDELETE FROM t`는 SELECT와 DELETE이고, `SELECT 0xUPDATE t SET …`은 SELECT와 UPDATE다. `e`나 `0x` 뒤에 숫자가 없어도 수로 읽는다.
두 판단은 `eDELETE`를 한 낱말로 보았다. 그래서 이런 글은 읽기 전용 연결과 쓰기 허용 시간 밖에서도 보내졌고, WHERE 없는 DELETE도 묻지 않았다.

- 수의 끝을 서버처럼 찾는다(`SQLReadOnlyCheck.numberEnd`). 읽기 전용 연결의 거절과 쓰기 허용 시간(`hasWritingNextHead`), 실행 전 질문(`SQLQuestionedStatements`)이 함께 쓴다.
- `1.DELETE`의 점은 이름의 점이 아니다. `t.delete`는 전처럼 이름이다.
- T-SQL 계열만 바뀌었다. 다른 방언은 구분자 없이 문장을 이어 쓸 수 없다.

확인: SQL Server가 실제로 실행한 글 46개 중 다른 문장을 숨긴 `EXEC` 2개(전부터 보내는 문장)를 뺀 44개를 모두 바꾸는 문장으로 본다.
`SELECT 1eDELETE …`와 `SELECT 0xUPDATE …`를 쿼리 창과 SQL 스크립트 작업에서 실행하면 읽기 전용 연결과 허용 시간 밖에서 거절하고 행이 그대로다. 보통 연결에서는 WHERE 없는 `SELECT 1eDELETE FROM t`를 묻는다.
회귀 테스트는 실행하지 않았다.
## 파서 없이 종류를 아는 문장 (2026-12-28, 작업 1107)

실행 전 질문과 실행은 문장마다 파서를 돌렸다. 문장이 수만 개인 스크립트는 거의 모두 `INSERT … VALUES`와 WHERE가 있는 UPDATE·DELETE인데, 그 종류 하나를 알려고 문장마다
0.1 ms쯤을 썼다. 이제 `SQLPlainChangeScan`(model)이 그 흔한 모양을 글자를 한 번 훑어 알아보고, `SQLQuery`가 종류와 위험 판단을 파싱 없이 답한다.

| 잰 것 | 전 | 후 |
|---|---|---|
| 5 MB의 `UPDATE t SET a = 1 WHERE id = n;` 134,503개를 판단(SQL Server) | 13.1초 | 0.12초 |
| 같은 글, `;` 없음(문장으로 자른 뒤 판단) | 13.5초 | 0.12초 |
| 5 MB의 `DELETE #t WHERE id = n;` 153,595개를 판단 | 13.8초 | 같음(`#`은 읽지 않는다) |
| INSERT 20,000개 실행, 질문 켬(SQLite) | 8.5~8.9초 | 4.9~5.2초 |
| INSERT 20,000개 실행, 질문 끔(SQLite) | 6.1~6.3초 | 4.7~5.9초 |
| WHERE가 있는 UPDATE 5,000개 실행, 질문 켬 / 끔(SQLite) | 2.2초 / 1.4~1.5초 | 1.1~1.4초 / 0.9~1.2초 |
| 한 배치로 보낸 INSERT 20,000개, 질문 켬 / 끔(SQL Server) | 10.3초 / 4.4초 | 7.9~9.3초 / 5.3~5.5초 |

서버가 멀어 문장 하나에 수십 ms가 걸리면 실행 시간은 통신이 정하고 차이는 보이지 않는다(PostgreSQL, INSERT 1,000개에 33초).

- **답은 "INSERT·UPDATE·DELETE 하나다"뿐이다.** SELECT나 읽기, "쓰기가 아니다"라고는 말하지 않는다. 모르면 전처럼 파서가 정한다. 그래서 읽기 전용 검사는 이 답으로 느슨해질 수 없다.
- **UPDATE와 DELETE는 그 문장의 WHERE까지 증명한다.** 식은 피연산자와 연산자가 번갈아 와야 하므로 끝난 식 뒤의 낱말은 무엇이든 증명을 깬다. `UPDATE t SET a = 1 DELETE FROM u WHERE x = 1`의
  WHERE는 첫 문장의 것이 아니다. WITH, OUTPUT, RETURNING, `ON CONFLICT`, `ON DUPLICATE KEY`, `INSERT … SELECT`, 하위 쿼리, 테이블 여럿, `CASE`, 끝의 `;` 뒤의 글은 모두 파서로 간다.
- **DB마다 다르게 읽는 글은 파서로 간다.** 주석, 문자열 안의 백슬래시와 `${`, 숫자·문자열·따옴표 이름에 바로 붙은 글자, `$ @ # : ? {`, ASCII 밖의 이름과 빈칸, 방언에 없는 이름 따옴표.
- **답은 부른 순서와 무관하다.** 이미 파싱한 문장에도 증명이 먼저다(`SQLQuery.isPlainChange`). 단일 원본 테이블, 개체 작업, 파싱한 문장이 필요한 코드는 전처럼 파서를 부른다.
- **파서가 읽지 못하지만 증명된 글이 있다**(`WHERE a = 1 IN (1, 2)`, 방언의 이름을 예약어로 보는 `UPDATE low_priority SET …`). 종류가 UNKNOWN이던 문장이 INSERT·UPDATE·DELETE가 된다.
  - 읽기 전용 검사: 쓰기인 것은 같다. `isMutatingStatement`도 증명을 먼저 본다. 이 글은 파서로는 "바꾸지 않음"이 되고 첫 낱말 검사는 UNKNOWN만 보므로, 그러지 않으면 읽기로 새어 나간다.
  - Chromite Agent: 권한 분류(WRITE)는 같다. `validateSql`은 종류를 알려 주고 PostgreSQL·MySQL·MariaDB에서 PREPARE로 확인한다. AI 채팅의 실행 확인은 "그 밖" 대신 "DML" 설정을 따른다.
  - 실행: 행 수 제한을 걸지 않고, 실행 뒤 세션의 기본 데이터베이스를 다시 읽지 않는다. 서버가 트랜잭션을 중단했을 때(25P02) 쿼리 창이 다시 실행하지 않는다(파서가 읽는 INSERT·UPDATE·DELETE와 같다).

파서의 답과 비교했다(SQL Server, PostgreSQL, Oracle, MariaDB, SQLite의 방언, MySQL 방언, 방언 없음): 글 40만 개씩(작업 987과 1129의 글, 스크립트 150개, 만든 글)에서 증명된 서로 다른 글이
약 32,000개였고 종류와 판단이 다른 것은 없었다. 약 340개는 파서가 읽지 못했다. SQL Server, PostgreSQL, MariaDB, Oracle에서 증명된 글 20,000개씩의 읽기 전용 검사, 질문, Agent의 분류도 모두 같았다.

## 남은 것

- **두 파서가 모두 DROP으로 읽지 못하는 문장.** 파서 확인에서 DROP으로 시작하는 문장은 모두 찾았지만(위 표), 앞에 다른 키워드가 붙는 방언 문법
  (예: 문장 앞 레이블, `EXEC('DROP …')` 같은 동적 SQL)은 찾지 못한다. 동적 SQL은 SWT도 찾지 못했다. Oracle·Altibase는 앱 안에서 실행해 보지 않았다(파서 확인만).
- **`ALTER TABLE … DROP COLUMN`은 묻지 않는다.** 열의 데이터를 잃지만 SWT도 묻지 않았고 이 작업 범위(문장 단위 DROP) 밖이다.
- **`@ai` 확인을 취소하면** 엔진이 명령 실패(`SQLControlResult.failure()`, `SQLQueryExecuteJob.java:467`)를 오류 없이 멈춤으로 처리해 상태 줄이
  "쿼리를 실행했습니다."로 끝나고 취소 메시지가 없다. 데이터는 바뀌지 않는다.
- **`@ai`의 트랜잭션 문장 중 첫 낱말로도 잡지 못하는 것.** COMMIT·END·ROLLBACK으로 시작하는 문장은 늘 묻는다(위 "트랜잭션 문장", 앱 변경 397).
  PostgreSQL `ABORT`(ROLLBACK과 같음), MariaDB·MySQL `SET autocommit = 1`(열린 트랜잭션을 커밋), `XA COMMIT`은 파서가 `UNKNOWN`으로 두고 첫 낱말도
  다르므로 "그 밖의 문장" 규칙을 따른다(기본값은 물음, "자동 실행"으로 바꾸면 묻지 않음). 파서(`SQLQuery`)의 분류를 넓히면 쿼리 창의 트랜잭션 끝 처리와
  읽기 전용 판단도 함께 바뀌므로 이 작업에서 고치지 않았다. DDL이 암묵적으로 커밋하는 DB(Oracle, MariaDB·MySQL)의 DDL은 구조 변경 규칙을 따른다.
- **읽기 전용 연결에서 분류하지 못하는 쓰기(사용자 결정 2026-12-02: 그대로 둠).** 위 "읽기 전용 연결의 변경 문 거절"의 프로시저 호출, 동적 SQL
  (`EXEC('…')`, `sp_executesql`, `EXECUTE IMMEDIATE`, `DBMS_SQL`)은 SQL Server·Oracle에서 실행된다(블록 안에 보이는 쓰기는 거절: T-SQL은 2026-12-12부터,
  위 "T-SQL 블록과 조건 안의 문장", PL/SQL은 2026-12-14부터, 위 "PL/SQL 블록 안의 문장"). PostgreSQL·MariaDB·MySQL에서는 세션을 읽기·쓰기로 바꾸는 문장을
  사용자가 쓴 SQL을 보내는 길과 Chromite Agent 읽기 도구가 모두 거절한다(위 "읽기·쓰기 전환을 모든 경로에서 거절", 앱 변경 332).
- **명령이 만든 문장(위 "명령이 만든 문장").** 명령의 글은 실행 중에만 생겨, 같은 실행에서 명령보다 앞의 문장은 거절 전에 보낸다. `@ai`는 AI 제공자에
  묻지 않으려고 앱에서 실행해 보지 않았다(코드로만: 만든 문장이 엔진의 같은 판단을 거침). `@ai`는 그 판단 전에 AI 확인 대화상자를 띄우고, AI DML 규칙이
  "자동 커밋 끄기"이면 세션을 수동 커밋으로 바꾼다(`AIUtils.disableAutoCommitIfNeeded`, model.ai). 예약 실행은 엔진의 기본 오류 처리(멈추고 롤백)를
  쓰므로, 수동 커밋 연결에서 거절로 멈춘 실행은 격리된 세션을 롤백한다(그 세션은 실행 뒤 닫히며 닫을 때도 롤백한다).
- **MariaDB·MySQL 실행 주석의 버전 번호.** 판단은 실행 주석의 버전 번호를 보지 않고 늘 실행되는 것으로 본다(아래 "MariaDB·MySQL 실행 주석과
  SET STATEMENT"). 서버가 건너뛰는 주석(`/*!99999 INSERT … */`, MariaDB의 `/*!80000 …`, MySQL의 `/*M! …`)도 읽기 전용 연결에서 거절된다.
- **위험한 문 확인의 WHERE 없는 UPDATE·DELETE와 TRUNCATE는 실행 주석 안을 보지 않는다.** 이 둘은 `SQLQuery`(JSQLParser)의 판단이라 주석 안의
  `DELETE`를 묻지 않는다. DROP은 읽기 전용 판단과 같은 `SQLReadOnlyCheck.isDrop`이라 실행 주석 안도 묻는다.
- **판단하지 않는 바꾸는 문장(앱 변경 320 셋째 뒤).** `EXEC('…')`·`sp_executesql`·`EXECUTE IMMEDIATE` 안의 쓰기, 다른 방언의 블록(PostgreSQL `DO`), PostgreSQL `PREPARE p AS 쓰는 문장`(실행은 EXECUTE)은 전처럼 보낸다. T-SQL에서 열 이름으로 시작하는
  `RECEIVE 열 FROM 큐`도 보낸다(위 "T-SQL 블록과 조건 안의 문장"의 "그대로 보내는 것"). SQL Server `BEGIN DIALOG`·`BEGIN CONVERSATION TIMER`는 스크립트 파서가 블록으로 읽어 쿼리 창이 보내지 않는다. Sybase의 `DUMP`·`LOAD
  DATABASE`는 머리 말에 없다(서버 없음). MariaDB·MySQL `DROP PREPARE`(세션의 준비된 문장만 지움)는 DROP이라 거절된다.
- **`EXPLAIN ANALYZE` 안의 WHERE 없는 DELETE·UPDATE.** PostgreSQL `EXPLAIN ANALYZE DELETE FROM t`는 위험한 문 확인이 묻지 않는다. 실행 확인이 켜진 연결은
  읽기의 증명이 없어 묻는다.
- 실행 제한은 쿼리 창에만 적용했다. Query Library 예약 실행, 테이블 디자이너 저장, AI 에이전트 도구는 SWT에서도 이 검사가 없었다.
- 제한을 편집하는 화면(연결 보안 제한, C13)은 없다. `data-sources.json`의 `security.permission-restrictions`나 연결 유형 설정으로만 정한다.

## 변경 이력

- 2026-11-07 최초 작성: 위험한 문 확인(B-S7), 스크립트 실행 제한(B-S8), `@ai` 실행 확인에 SQL 표시(C-58)
- 2026-11-07 DROP 판단의 근본 원인을 고침: JSQLParser가 읽지 못한 문장은 LSM 파서의 DROP 문 규칙으로 판단(`SQLObjectOperationRecognizer.isDropStatement`,
  `STMKnownRuleNames.dropTriggerStatement`). `DROP DATABASE`·`USER`·`TABLESPACE`·`PROCEDURE`·`TRIGGER` 등을 묻지 않던 것을 고침.
  TRUNCATE도 위험한 SQL 확인으로 물음(`SQLQuery.isTruncate`). MariaDB·PostgreSQL·SQL Server에서 확인
- 2026-11-08 `@include`로 읽은 파일의 문장도 끼우기 전에 위험한 문을 묻고 목록에 파일 이름을 붙임(`SQLQueryExecuteHandler.confirmIncludedScript`),
  실행 제한 설명을 문장 명령에 맞춤 ([swing-query-commands.md](swing-query-commands.md))
- 2026-11-17 문장 접두어(`SQLDialect.getStatementPrefixLength`): 접두어가 있는 WHERE 없는 UPDATE·DELETE, TRUNCATE, DROP도 묻는다(앱 변경 #139 작업 6a), 위 "문장 접두어"
- 2026-11-17 접두어 SELECT의 다시 읽기는 방언의 하위 질의 형태로 감쌈(앱 변경 #139 작업 6b), 위 "문장 접두어"의 규칙 문구를 맞춤
- 2026-12-02 읽기 전용 연결의 변경 문 거절(앱 변경 213, `chromite/readonly-connection-exec`): SWT에 있던 실행 전 검사를 쿼리 창·`@include`·Query Library 예약 실행에 옮김
  (`SqlExecutionSafety.checkReadOnly`). 전에는 SQL Server·Oracle에서 쓰기와 DDL이 실행됐다. 분류하지 못하는 문장과 데이터 가져오기는 "남은 것".
- 2026-12-02 읽기 전용 연결의 거절 글을 따로 둠(`editor_sql_read_only_refused`, 사용자 결정): 실행 제한 글을 빌려 쓰던 것을 바꿈. 쿼리 창·`@include`·예약 실행이 같은 글
- 2026-12-02 읽기 전용 연결에서 `GRANT`·`REVOKE`·`DENY`도 거절(`SqlExecutionSafety.isPermissionStatement`, 사용자 결정). 프로시저 호출과 블록은 그대로 서버로 보냄("분류하지 못하는 문장")
- 2026-12-02 읽기 전용 연결은 데이터 가져오기도 막음(`DataSourceDescriptor.hasModifyPermission`의 `PERMISSION_IMPORT_DATA`, 사용자 결정), 연결 설정의 제한 도구 설명을 맞춤
- 2026-12-02 `GRANT`·`REVOKE`·`DENY` 판단의 앞 공백·주석 건너뛰기를 정규식에서 한 번 훑는 코드로 바꿈(CodeQL `java/redos`: 반복 안의 반복이 긴 공백이나 블록 주석이 이어진 글에서 지수 시간). 판단은 같음
- 2026-12-02 읽기 전용 연결의 작업 거절(앱 변경 226, `chromite/readonly-native-tasks`): 네이티브 스크립트 실행·복원, SQL Server 복원, 유지 관리의 바꾸는 동작을
  시작하기 전에 거절(`ReadOnlyConnectionGuard`, `TaskRunJob`, 작업 형식의 `requiresMutability`). 전에는 psql·mysql이 테이블을 만들고 SQL Server RESTORE, VACUUM, 통계 갱신이 실행됐다.
  저장된 SQL 도구 작업과 다른 번들의 작업 형식은 "남은 것 (이 작업의 번들 밖)"
- 2026-12-02 저장된 SQL 도구 작업(앱 변경 233·235, `chromite/sql-tool-task-safety`): `SQLToolExecuteHandler`가 작업의 연결을 알려 주어 읽기 전용 연결에서 바꾸는
  형식을 거절(전에는 PostgreSQL VACUUM·ANALYZE, SQL Server 트리거 끄기·인덱스 다시 작성이 실행됨), `ext.altibase`·`ext.db2`·`ext.exasol`의 바꾸는 도구 형식에
  `requiresMutability`. 도구 문장은 실행만의 격리된 자동 커밋 문맥에서 실행(전에는 주 문맥에서 실행해 그 문맥을 쓰는 쿼리 창의 열린 트랜잭션을 VACUUM·MySQL TRUNCATE가
  커밋하고 SQL Server 도구 문장이 그 트랜잭션에 섞임), `isRunInAutoCommit` 삭제. 위 "저장된 SQL 도구 작업"
- 2026-12-02 PostgreSQL TRUNCATE 도구의 "Run in separate transaction"(설정, `commitChanges`, 모든 언어의 문구 키) 삭제: 도구가 늘 실행만의 자동 커밋 문맥에서 돌아
  뜻이 없어짐. 예전 작업의 키는 무시. 위 "SQL 도구 작업의 실행 문맥"
- 2026-12-05 SQL 스크립트 작업(`scriptExecute`)의 읽기 전용 연결(앱 변경 234, `chromite/transfer-script-readonly`): 쿼리 창의 판단과 거절 글을 모델(`SQLReadOnlyCheck`,
  `model_sql_exec_read_only_refused`)로 옮기고 `SQLScriptProcessor`가 바꾸는 문장을 보내기 전에 그 문장만 거절(작업은 실패로 끝남). 전에는 SQL Server·Oracle에서
  작업의 INSERT·UPDATE·DELETE·CREATE TABLE이 실행되고 커밋됐다. 위 "SQL 스크립트 작업의 읽기 전용 연결"
- 2026-12-05 수동 커밋 세션에서 SQLSTATE 25001로 거절된 문장의 메시지 탭 오류에 자동 커밋 안내 한 줄(`ErrorText`, `ErrorMessages.error_needs_auto_commit`,
  `chromite/pg-manual-commit-guidance`, 앱 변경 #231). 위 "트랜잭션 안에서 실행할 수 없는 문장". 회귀 테스트는 실행하지 않았다.
- 2026-12-06 원본이 쿼리인 내보내기(저장된 작업 포함)의 읽기 전용 연결(앱 변경 266, `chromite/readonly-query-export`): `SQLQueryDataContainer.readData`가
  보내기 전에 `SQLReadOnlyCheck`로 판단해 바꾸는 문장을 보내지 않고 같은 글로 실패. 전에는 SQL Server·Oracle에서 저장된 작업의 쓰는 쿼리가 실행되고
  연결 자신으로 돌리면 커밋됐다. 부트스트랩 초기 쿼리는 조사만 하고 선택지를 적음. 위 "쿼리 원본 내보내기의 읽기 전용 연결". 회귀 테스트는 실행하지 않았다.
- 2026-12-06 파서가 형식을 주지 못한 쓰는 문장(앱 변경 276, `chromite/readonly-classifier-output`): `SQLReadOnlyCheck.isUntypedWriting`이 문장 머리 말로 판단.
  전에는 SQL Server `INSERT/DELETE/MERGE … OUTPUT`, `WITH … DELETE … OUTPUT`, Oracle `INSERT ALL/FIRST`·`COMMENT ON`이 읽기 전용 연결의 쿼리 창에서 실행·커밋됐다.
  위 "형식을 받지 못한 쓰는 문장". 회귀 테스트는 실행하지 않았다.
- 2026-12-06 자동 커밋 안내를 원인으로 붙임(앱 변경 #268, `chromite/transaction-error-guidance`, 사용자 결정 "권장대로"): SQLSTATE 25001 대신
  `DBPErrorAssistant.ErrorType.TRANSACTION_NOT_ALLOWED`(PostgreSQL 루틴 `PreventInTransactionBlock`, SQL Server 226·574·3021·15002). SET TRANSACTION의 25001
  (PostgreSQL, MySQL·MariaDB 1568)에 붙던 틀린 안내를 없애고 SQL Server에 안내를 붙임. 226의 "SQLSTATE S0005"와 "1568 안내가 맞다"는 틀린 줄을 고침.
  위 "원인으로 가름". 회귀 테스트는 실행하지 않았다.
- 2026-12-06 시작 쿼리의 읽기 전용 거절(앱 변경 284, `chromite/readonly-bootstrap-queries`): 읽기 전용 연결이면 `JDBCExecutionContext`가 시작 쿼리를
  보내기 전에 `SQLReadOnlyCheck`로 판단. "SQL 오류 무시" 꺼짐이면 문맥을 열지 못하고 거절 글로 실패, 켜짐이면 그 쿼리만 빼고 연결마다 한 번 알림.
  전에는 SQL Server·Oracle에서 시작 쿼리의 쓰기가 문맥마다 실행·커밋됐다. 위 "시작 쿼리의 읽기 전용 거절". 회귀 테스트는 실행하지 않았다.
- 2026-12-06 시작 쿼리 거절의 검토 반영(앱 변경 284): 실패 글(연결 대화상자, 쿼리 창 메시지, "연결 끊김", DB 옮기기 오류)이 알림처럼 거절한 시작 쿼리를 적음.
  닫힌 문맥을 다시 열다 거절되면 쿼리 관리자에 닫힘을 알리고 다음 연결에서 다시 열림을 알림(전에는 세션 없이 열림으로 남음). 회귀 테스트는 실행하지 않았다.
- 2026-12-11 바꾸는 문장과 보내는 문장의 선(앱 변경 279, `chromite/readonly-more-writing-statements`, 사용자 결정): `SQLReadOnlyCheck.isWritingHead`에 ALTER
  (`ALTER SESSION` 제외), VACUUM, CLUSTER, REINDEX, OPTIMIZE, FLASHBACK, PURGE, AUDIT, NOAUDIT, REFRESH MATERIALIZED, SECURITY LABEL, SET IDENTITY_INSERT,
  DISABLE/ENABLE TRIGGER. 전에는 SQL Server `ALTER USER`·`ALTER ROLE`·`SET IDENTITY_INSERT`·`DISABLE TRIGGER`, PostgreSQL `VACUUM`·`CLUSTER`·`REINDEX`,
  Oracle `ALTER USER`·`ALTER TRIGGER`·`FLASHBACK TABLE`·`PURGE TABLE`이 읽기 전용 연결에서 실행됐다. LOCK, ANALYZE, HANDLER, EXPLAIN PLAN은 그대로 보냄.
  위 "바꾸는 문장과 보내는 문장의 선". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 읽기 전용 연결의 쿼리 창, 예약 실행, SQL 스크립트 작업,
  쿼리 원본 내보내기, 시작 쿼리
- 2026-12-11 사용자가 쓴 SQL을 보내는 다른 길(앱 변경 277, `chromite/readonly-other-query-paths`): 읽기 전용 연결에서 Query Library 조회 쿼리,
  대시보드 사용자 정의 차트, 테이블 데이터의 필터 조건(읽기·행 수 세기)이 데이터나 개체를 바꾸면 보내기 전에 같은 글로 거절. 부르는 곳이 없던
  `DBUtils.countDataFromQuery` 삭제. 전에는 SQL Server·Oracle에서 실행·커밋됐다. 위 "사용자가 쓴 SQL을 보내는 다른 길". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 매개 변수 대화상자의 조회 목록, 작업 모니터의 대시보드 차트, 필터를 건 테이블 데이터 읽기·행 수 세기(읽기 전용 연결에서만).
- 2026-12-12 구분자 없이 이어 쓴 T-SQL 문장(앱 변경 320, `chromite/readonly-tsql-no-separator`): `SQLReadOnlyCheck.hasWritingNextStatement`가 T-SQL 방언
  (배치 구분자를 선언한 SQL Server·Sybase)에서 첫 문장 뒤 괄호 밖의 바꾸는 문장 머리도 판단. 전에는 읽기 전용 SQL Server 연결에서 `SELECT 1 INSERT …`,
  `SELECT 1 DELETE …`(파서가 SELECT로 읽음), 필터 `= 1 INSERT …` 등이 실행·커밋됐다. 블록·조건·EXEC 안의 쓰기는 그대로 보냄. 위 "구분자 없이 이어 쓴
  T-SQL 문장". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능(SQL Server·Sybase 읽기 전용 연결에서만): 쿼리 창(F5, `@include`), Query Library
  예약 실행, SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리, 조회 쿼리, 대시보드 차트, 테이블 필터 읽기·행 수 세기.
- 2026-12-12 읽기·쓰기로 바꾸는 시작 쿼리(앱 변경 317, `chromite/readonly-bootstrap-read-write-switch`, 사용자 결정 2026-12-11):
  `SQLReadOnlyCheck.hasReadWriteSwitch`, `JDBCExecutionContext.filterBootstrapQueries`가 읽기 전용 연결의 시작 쿼리에서 세션·트랜잭션을 읽기·쓰기로 바꾸는 문장을
  앱 변경 284와 같은 흐름으로 거절(글 `model_sql_exec_read_only_switch_refused`). 전에는 PostgreSQL·MariaDB·MySQL에서 이 시작 쿼리가 모든 문맥의 읽기 전용을
  풀어 프로시저 호출이 문맥마다 썼다. 쿼리 창·스크립트 작업은 결정 대기. 위 "읽기·쓰기로 바꾸는 시작 쿼리". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 읽기 전용 연결의 연결·다시 연결·Invalidate/Reconnect, 쿼리 창 세션 열기, 데이터 내보내기·전송의 새 연결(시작 쿼리가 있는 연결만)
- 2026-12-12 MariaDB·MySQL 실행 주석과 SET STATEMENT(앱 변경 327, `chromite/readonly-executable-comments`): 방언 속성 `SQLDialect.getExecutableCommentPrefixes`
  (MySQL 방언 `/*!`, `/*M!`), `SQLReadOnlyCheck.getExecutedQuery`가 실행 주석의 내용을 문장으로 판단(쓰는 문장, DROP, 읽기·쓰기 전환),
  `hasWritingSetStatementTarget`이 `SET STATEMENT … FOR` 뒤 문장을 판단. 전에는 읽기 전용 MariaDB에서 `SET STATEMENT transaction_read_only=0 FOR INSERT …`가 쿼리 창에서
  쓰고, 시작 쿼리의 `/*!50605 SET SESSION TRANSACTION READ WRITE */`가 MariaDB·MySQL의 모든 문맥을 풀어 프로시저 호출이 썼다. 버전 번호는 보지 않는다.
  위 "MariaDB·MySQL 실행 주석과 SET STATEMENT". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능(MariaDB·MySQL·TiDB 연결): 읽기 전용 연결의 쿼리 창,
  예약 실행, SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리, 조회 쿼리, 대시보드 차트, 테이블 필터, 모든 연결의 쿼리 창 DROP 확인
- 2026-12-12 읽기·쓰기 전환을 모든 경로에서 거절(앱 변경 326, `chromite/readonly-switch-all-paths`, 결정 2026-12-12): `SQLReadOnlyCheck.getRefusal`이
  쓰는 문장과 읽기·쓰기 전환을 함께 판단해 거절 글을 돌려주고, 쿼리 창·예약 실행·조회 쿼리(`SqlExecutionSafety.checkReadOnly`), SQL 스크립트 작업,
  원본이 쿼리인 내보내기, 테이블 필터, 대시보드 차트가 이것을 부름. 전에는 이 경로들이 전환을 보내 PostgreSQL·MariaDB·MySQL에서 그 세션이 읽기·쓰기가 되고
  뒤의 프로시저 호출이 썼다. 위 "읽기·쓰기 전환을 모든 경로에서 거절". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능(읽기 전용 연결에서만):
  쿼리 창(F5, `@include`), Query Library 예약 실행, 매개 변수의 조회 쿼리, SQL 스크립트 작업, 원본이 쿼리인 내보내기와 쿼리 결과 필터, 테이블 필터 읽기·행 수 세기,
  대시보드 사용자 정의 차트
- 2026-12-12 Chromite Agent 읽기 도구의 읽기·쓰기 전환 거절(앱 변경 332, `chromite/agent-read-tool-switch`): 위 "읽기·쓰기 전환을 모든 경로에서 거절"의
  에이전트 줄과 "남은 것"을 맞춤. 고친 내용과 측정은 [ai-agent.md](ai-agent.md) "읽기 도구의 읽기·쓰기 전환". 회귀 테스트는 실행하지 않았다.
- 2026-12-12 DBCC와 서버 명령(앱 변경 320 둘째, `chromite/readonly-dbcc-and-more-verbs`, 사용자 결정 2026-12-12 "권장대로"): `SQLReadOnlyCheck`가 SQL Server
  `DBCC`는 읽는 하위 명령의 허용 목록만 보내고(`isWritingDbcc`), 서버 명령(KILL, CHECKPOINT, SHUTDOWN, RECONFIGURE, FLUSH, 복제, 플러그인), BACKUP·RESTORE,
  REPAIR, `CHECK … FOR UPGRADE`, `SET GLOBAL`·`PERSIST`·`PASSWORD`, 다른 세션의 트랜잭션 끝내기, 실행하는 `EXPLAIN ANALYZE`·MariaDB `ANALYZE` 등을 거절.
  T-SQL `UPDATE STATISTICS`는 통계만 써서 보냄. 전에는 읽기 전용 SQL Server에서 `DBCC CHECKIDENT … RESEED`·`CLEANTABLE`·`UPDATEUSAGE`, PostgreSQL `NOTIFY`,
  MariaDB `CHECK TABLE … FOR UPGRADE`가 실행됐다. 위 "DBCC와 서버 명령". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능(읽기 전용 연결에서만):
  쿼리 창(F5, `@include`), Query Library 예약 실행, 조회 쿼리, SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리, 테이블 필터, 대시보드 차트
- 2026-12-12 DBCC와 서버 명령의 새 머리 말을 함께 배포하는 다른 방언의 문장 목록으로 다시 봄(같은 브랜치): ADD·INSTALL·UNINSTALL·ASSOCIATE·FLUSH를
  둘째 낱말 규칙으로 좁힘(Hive·Spark `ADD JAR`, DuckDB `INSTALL`, DB2 `ASSOCIATE LOCATORS`, Exasol `FLUSH STATISTICS`는 보냄), CHECK는 `FOR UPGRADE` 짝일 때만,
  DBCC 인자는 둘째부터 봄(`DBCC CHECKTABLE(clear)` 보냄). 위 "함께 배포하는 다른 방언". 회귀 테스트는 실행하지 않았다.
- 2026-12-12 T-SQL 블록과 조건 안의 문장(앱 변경 320 셋째, `chromite/readonly-tsql-blocks`, 사용자 결정 2026-12-12): `SQLReadOnlyCheck.hasWritingNextHead`가
  BEGIN·IF·WHILE에서 훑기를 멈추지 않아 블록·조건 안과 뒤의 쓰는 문장을 이어 쓴 문장과 같은 머리로 판단(`TSQL_BLOCK_WORDS`·`TSQL_TRANSACTION_WORDS` 삭제).
  머리 목록의 SELECT는 INTO가 있을 때(`##t`는 거절, 세션에만 있는 대상은 아래 2026-12-13 줄), SEND·RECEIVE·MOVE·END는 별칭 뒤에 올 수 없는
  Service Broker 꼴일 때(`isServiceBrokerStatement`; 열 이름으로 시작하는 RECEIVE는 보냄) 머리다. 전에는 읽기 전용 SQL Server에서 `IF … INSERT`,
  `BEGIN … END`, TRY/CATCH, WHILE, 레이블 뒤의 쓰기가 실행·커밋됐고 `IF 1 = 1 SELECT … INTO t`가 표를 만들었다. 동적 SQL·프로시저 호출·다른 방언의 블록은
  그대로 보냄. 위 "T-SQL 블록과 조건 안의 문장". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능(SQL Server·Azure SQL·Sybase 읽기 전용 연결에서만):
  쿼리 창(F5, `@include`), Query Library 예약 실행, 조회 쿼리, SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리, 테이블 필터, 대시보드 차트
- 2026-12-13 세션에만 있는 개체(앱 변경 334, `chromite/readonly-local-temp-objects`, 사용자 결정 2026-12-13 "허용"): `SQLReadOnlyCheck.writesOnlySessionLocal`이
  T-SQL에서 로컬 임시 표(`#t`, 서버가 무시하는 데이터베이스·스키마가 붙은 꼴 포함)와 표 변수(`@t`)만 쓰는 문장을 첫 문장, 이어 쓴 문장, 블록·조건 안,
  GO 뒤, CTE 뒤 어디서나 바꾸지 않는 문장으로 봄. 첫 문장 뒤에만 있던 `SELECT … INTO #t` 예외(`isCreatedTable`)는 지우고 `selectIntoTarget`으로 바꿈.
  첫 문장 뒤 훑기는 모든 INTO의 대상과 괄호 안의 INSERT·UPDATE·DELETE·MERGE도 보고, THEN 뒤의 표 이름 없는 MERGE 동작(`isMergeAction`)과
  `MERGE UNION`은 머리로 보지 않음. `##t`, 별칭·CTE로 쓰는 대상, 글 안에서 별칭·CTE 이름으로도 정의된 `#` 이름은 거절. `#` 이름은 표를 가리킨다고
  보이는 자리(`isTableReferencePosition`, MERGE 문장의 USING은 `getMergeUsingStart`, 힌트 `MERGE JOIN`은 아님)에서만 표로 보고 그 밖에서는 정의로 봄(`… FROM apply #x`).
  위 "세션에만 있는 개체". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능(SQL Server·Azure SQL·Sybase 읽기 전용 연결에서만): 쿼리 창(F5, `@include`), Query Library 예약 실행, 조회 쿼리, SQL 스크립트 작업,
  원본이 쿼리인 내보내기, 시작 쿼리, 테이블 필터, 대시보드 차트
- 2026-12-13, 앱 변경 335 시퀀스(`chromite/readonly-sequence-advance`, 사용자 결정 2026-12-11): `SQLReadOnlyCheck.advancesSequence`가 코드로 시퀀스를
  진행하거나 값을 정하는 문장(`NEXT VALUE FOR`, PostgreSQL·MariaDB `nextval`·`setval`, `이름.NEXTVAL`)을 모든 자리에서 바꾸는 문장으로 봄. 세션에만 있는
  개체만 쓰는 문장도 시퀀스를 진행하면 거절. 코드는 방언의 나눔(`SQLPartitionScanner`)으로 읽고, `이름.NEXTVAL`은 그 이름이 표 자리에 설 때만 열로 봄.
  실행하지 않는 머리는 ANALYZE 없는 EXPLAIN·DESCRIBE·DESC뿐. 전에는 읽기 전용 SQL Server·Oracle에서 시퀀스가 진행됐다.
  위 "시퀀스". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능(읽기 전용 연결에서만): 쿼리 창(F5, `@include`), Query Library 예약 실행, 조회 쿼리,
  SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리, 테이블 필터, 대시보드 차트
- 2026-12-13, 앱 변경 337: Chromite Agent의 읽기 분류가 `hasWritingStatement`를 물어, 이 판단이 바꾸는 문장(시퀀스를 진행하는 `SELECT` 등)은 에이전트에게도
  읽기가 아님(위 "시퀀스"의 "다른 것", [ai-agent.md](ai-agent.md) "읽기 판정과 다른 길의 판단"). 이 판단은 바뀌지 않았다
- 2026-12-14, 앱 변경 338 내장 함수(`chromite/readonly-session-ending-functions`, 사용자 결정 2026-12-14): `SQLReadOnlyCheck.callsServerFunction`이
  다른 세션을 끝내거나 취소하는 내장 함수(`pg_terminate_backend`, `pg_cancel_backend`)와 거절하는 서버 명령과 같은 일을 하는 내장 함수(PostgreSQL 설정
  다시 읽기·WAL·백업·복제·`pg_notify`·BRIN·GIN 정리·`pg_import_system_collations`, MySQL 복제 원본·redo 로그 보관·`innodb_set_open_files_limit`)를 부르는
  문장을 모든 자리에서 바꾸는 문장으로 봄. 이름은 서버가 그 내장 함수로 읽는 곳에서만 판단. 전에는 읽기 전용 PostgreSQL에서 `SELECT
  pg_terminate_backend(pid)`가 보내져 다른 세션이 끝났다. 위 "내장 함수". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능(PostgreSQL 계열과
  MySQL·MariaDB 읽기 전용 연결에서만): 쿼리 창(F5, `@include`), Query Library 예약 실행, 조회 쿼리, SQL 스크립트 작업, 원본이 쿼리인 내보내기, 시작 쿼리,
  테이블 필터, 대시보드 차트, Chromite Agent의 읽기 분류
- 2026-12-14, 앱 변경 341 PL/SQL 블록(`chromite/readonly-plsql-blocks`, 사용자 결정 2026-12-14): `SQLReadOnlyCheck.getBlockStatements`가 PL/SQL 계열
  (`getInnerBlockPrefixes`가 있는 방언) 익명 블록 안의 SQL 문장을 잘라 블록 밖과 같은 판단(`isWriting`, 읽기·쓰기 전환)에 넘김. 대입·호출·컬렉션 메서드는
  판단하지 않고, 쿼리의 INTO 절은 변수라 빼고 판단. `CodeToken`에 글 안의 자리를 더함. 전에는 읽기 전용 Oracle에서 `BEGIN INSERT …; END;`와 DECLARE·
  중첩·조건·반복·예외 처리·지역 하위 프로그램·FORALL 안의 쓰기가 실행·커밋됐다. 위 "PL/SQL 블록 안의 문장". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능(Oracle·Altibase·YashanDB 읽기 전용 연결에서만): 쿼리 창(F5, `@include`), Query Library 예약 실행, 조회 쿼리, SQL 스크립트 작업, 원본이 쿼리인
  내보내기, 시작 쿼리, 테이블 필터, 대시보드 차트, Chromite Agent의 읽기 분류
- 2026-12-14, 앱 변경 346 명령이 만든 문장(`chromite/readonly-command-produced-statements`): `SQLQueryExecuteJob.getReadOnlyRefusal`이 명령이 실행 중에
  만든 문장(Oracle `EXEC`·`EXECUTE`, `@ai`, `@include`·`source`로 읽은 파일)을 보내기 전에 `SQLReadOnlyCheck.getRefusal`로 판단하고, 거절이면 명령의
  오류로 실행을 멈춤. 전에는 읽기 전용 Oracle 연결의 쿼리 창과 예약 실행에서 `EXEC INSERT …`가 보내져 썼고, 예약 실행은 포함한 파일의 쓰는 문장도
  보냈다. 위 "명령이 만든 문장". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능(읽기 전용 연결에서만): 쿼리 창(F5, 명령 `EXEC`·`@ai`·
  `@include`·`source`), Query Library 예약 실행
- 2026-12-15, 앱 변경 372 연결 메뉴의 읽기 전용 켜고 끄기(`chromite/port-connection-readonly-toggle`, SWT `DataSourceReadonlyHandler`, 사용자 결정 D2):
  Object Explorer 연결 노드와 Registered Servers 서버 메뉴의 체크 항목 "Read-only connection"(`ConnectionCommands.toggleReadOnly`). 연결 대화상자와 같은 값과 같은
  저장 뒤 단계(잠금 비밀번호, 연결 중이면 다시 연결 질문). 위 "연결 메뉴의 읽기 전용 켜고 끄기". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  연결 대화상자의 저장(잠금 비밀번호 질문을 함께 씀), Object Explorer와 Object Details 목록의 오른쪽 클릭 메뉴, Registered Servers 서버 메뉴
- 2026-12-15, 앱 변경 393 `@ai` 확인 규칙 설정(`chromite/port-ai-confirm-rule-settings`, 감사 표 P48·D50, C-58): Options > Chromite Agent > @ai 명령 탭
  (`AiOptionsPage.CommandRulesTab`)에서 조회·데이터 변경·구조 변경·그 밖의 문장 규칙을 바꿈. 기본값과 확인 코드는 그대로(손대지 않으면 모두 물음).
  "남은 것"의 AI 설정 항목을 고치고 COMMIT·ROLLBACK을 묻지 않는 것을 적음. 위 "@ai 명령의 확인 규칙". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Options > Chromite Agent 페이지의 저장·되돌리기·떠날 때 질문, 쿼리 창의 `@ai` 명령
- 2026-12-15, 앱 변경 397 `@ai`가 만든 COMMIT·ROLLBACK을 묻지 않고 실행해 열린 트랜잭션을 끝내던 결함(`chromite/ai-command-confirm-transaction-control`):
  트랜잭션 문장(`TCL`이나 첫 낱말 COMMIT·END·ROLLBACK)이 있으면 규칙과 상관없이 한 번 묻는다(`AIUtils.controlsTransaction`, 새 문구
  `ai_execute_confirm_transaction_message`). 위 "트랜잭션 문장", "남은 것"의 해당 항목을 고침. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창의 `@ai` 명령(트랜잭션 문장이 있는 스크립트는 다른 규칙 대신 이 질문 하나)
- 2026-12-15, 앱 변경 403 `@ai` 명령의 한국어 문구(`chromite/ai-command-korean-texts`): `model.ai`에 `AIMessages_ko.properties`를 두어
  쿼리 창의 `@ai`가 보이는 확인 창·알림·오류 14개를 한국어로. 영어와 동작은 그대로. 위 "@ai 명령의 한국어 문구". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 한국어 화면의 쿼리 창 `@ai` 명령 문구
- 2026-12-19 작업 507(`chromite/remove-507-sync-framework`): "@ai 명령의 한국어 문구"의 옮기지 않은 문구 목록에서 지운 문구 `ai_sync_unit_name`을 뺌
  ([datadam-removal.md](datadam-removal.md))
- 2026-12-24 작업 702(`chromite/task-702-ai-command-provider`): `@ai`가 Chromite Agent에서 마지막으로 고른 제공자를 씀([ai-agent.md](ai-agent.md) "`@ai`의 제공자").
  처음 쓸 때의 질문에 제공자 이름, 새 오류 문구 둘. "남은 것"의 "`@ai`가 쓰는 AI 설정" 항목을 뺌. 회귀 테스트는 실행하지 않았다
- 2026-12-25 작업 717(`chromite/task-717-affected-rows-preview`): UPDATE·DELETE를 실행하기 전의 질문에 바뀔 행 수와 처음 10행. 매개변수 창이 실행 질문보다 먼저 뜸.
  "바뀔 행 미리 보기". 세기의 취소가 돌아온 뒤에만 문장을 보내고,
  MariaDB·MySQL에서 다음 트랜잭션의 설정이 기다릴 수 있으면 세지 않음. 회귀 테스트는 실행하지 않았다
- 2026-12-26 작업 718(`chromite/task-718-undo-script`): 두 질문에 되돌리기 스크립트의 확인란, 문장마다 묻는 질문에 모두 실행. 다른 문장의 질문도 SQL을 보이는
  같은 대화상자로([undo-script.md](undo-script.md)). 회귀 테스트는 실행하지 않았다
- 2026-12-26 작업 724(`chromite/task-724-confirm-every-write`): 운영 연결의 실행 확인을 글 전체가 읽기뿐임이 증명될 때만 건너뜀(위 "읽기만 하는 글의 증명").
  SQL Server `SELECT …; DELETE …` 배치와 PostgreSQL WITH 안의 INSERT를 쿼리 창과 예약 쿼리가 묻지 않고 실행하던 것을 고침. 끊긴 뒤 다시 실행과 `@ai` 규칙도
  같은 판단을 씀. 회귀 테스트는 실행하지 않았다
- 2026-12-26 작업 721(`chromite/task-721-typed-connection-name`): 문장마다 묻는 질문에 연결 이름을 입력하는 줄(그런 연결 유형에서만, "SQL 실행 확인"이
  꺼져 있어도 물음, [production-protection.md](production-protection.md)). 회귀 테스트는 실행하지 않았다
- 2026-12-26 작업 730(`chromite/task-730-smart-commit-batches`): WITH 안의 WHERE 없는 DELETE·UPDATE도 물음, 고른 글의 모든 문장을 읽기 전용 판단이 봄(위 "WITH 안의
  WHERE 없는 문장", "고른 글의 문장"). 스마트 커밋이 배치 뒤쪽의 변경을 놓치던 것은 [connection-lifecycle.md](connection-lifecycle.md) "바꾸는 글의 판단". 회귀 테스트는
  실행하지 않았다
- 2026-12-26 작업 722(`chromite/task-722-write-hours`): 읽기 전용 연결의 판단(`SQLReadOnlyCheck`)을 연결 유형의 쓰기 허용 시간 밖에도 씀. 부르는 곳은 `isRefusing(연결)`로 거절하는 연결인지
  보고, 읽기 전용이 아닌 연결의 읽기·쓰기 전환은 거절하지 않음([production-protection.md](production-protection.md)). 회귀 테스트는 실행하지 않았다
- 2026-12-26 작업 733(`chromite/task-733-typed-rollback`): 위험한 문 질문의 목록 줄이 WITH 안의 WHERE 없는 문장의 종류를 적음(전에는 "WHERE 절이 없는 SELECT").
  회귀 테스트는 실행하지 않았다
- 2026-12-26 작업 737(`chromite/task-737-script-task-reason`): 쿼리 창이 거절한 `@include` 파일도 취소가 아니라 오류로 멈춤
  ([swing-query-commands.md](swing-query-commands.md) "거절은 예외, 취소는 false"). 회귀 테스트는 실행하지 않았다
- 2026-12-26 작업 723(`chromite/task-723-undo-preview-defects`): "바뀔 행 미리 보기"의 결함 수정. 함께 쓰는 세션의 트랜잭션에서 다른 창의 변경을 롤백했고, 서버에서
  자동 커밋을 끈 세션에 트랜잭션을 남겼고, 큰 값의 행이 메모리를 채웠고, 결과 문자 집합이 잃은 글자를 그대로 보였다. 회귀 테스트는 실행하지 않았다
- 2026-12-26 작업 738(`chromite/task-738-company-policy`): 회사 정책으로 읽기 전용인 연결의 거절 문구([company-policy.md](company-policy.md)). 회귀 테스트는 실행하지 않았다
- 2026-12-27 작업 765(`chromite/task-765-undo-joins`): "바뀔 행 미리 보기"가 조인한 UPDATE·DELETE와 `WITH`가 앞에 붙은 문장도 셈([undo-script.md](undo-script.md) "조인").
  회귀 테스트는 실행하지 않았다
- 2026-12-27 작업 774(`chromite/task-774-undetermined-preview`): "바뀔 행 미리 보기"가 묶음의 행을 서버가 고르는 하위 쿼리를 조인이 없는 문장에서도 받지 않음(위 "묶음의 행을 고르는
  하위 쿼리"). 조인에서 거절하던 정해지는 형태(MariaDB·MySQL의 HAVING 별칭, 묶은 함수 호출, SET의 값)는 받음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 두 실행 확인 질문의
  행 수와 되돌리기 스크립트
- 2026-12-27 작업 775(`chromite/task-775-delete-join-no-where`): 파서가 읽지 못하는 WHERE 없는 DELETE·UPDATE도 위험한 문으로 물음(위 "파서가 읽지 못하는 DELETE·UPDATE").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 위험한 문 확인, Chromite Agent의 위험 분류
- 2026-12-27 작업 784(`chromite/task-784-with-search-cycle-change`): PostgreSQL의 SEARCH·CYCLE 절 뒤의 문장을 읽기 전용 거절, 쓰기 허용 시간, 스마트 커밋, 위험한 문 확인이 봄
  (위 "WITH 목록의 SEARCH·CYCLE 절"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `WITH`로 시작하는 글의 위 네 판단, 쿼리 관리자의 트랜잭션 기록
- 2026-12-27 작업 767(`chromite/task-767-undo-agent`): "바뀔 행 미리 보기"를 Chromite Agent의 질문도 씀. 앱의 기록에 문장이 없는 세션은 부른 쪽이 열린 트랜잭션과 다음 트랜잭션의 설정을
  알린다. 쿼리 창의 질문은 그대로다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 두 실행 확인 질문
- 2026-12-27 작업 767(`chromite/task-767b-undo-ai-command`): `@ai`가 만든 UPDATE·DELETE 하나의 질문이 "바뀔 행 미리 보기"를 씀. 규칙, 제목, 글, 다른 문장의 질문은 그대로다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창의 `@ai`, `@include`
- 2026-12-27 작업 808(`chromite/task-808-agent-question-size`): 두 실행 확인 질문의 배치를 `QuestionBody` 하나로 함("확인 대화상자의 크기"). 전에는 행 10개가 보이면 Agent의 질문에
  SQL이 반 줄만 남았고, 쿼리 창의 질문도 긴 이유와 연결 이름 칸이 있으면 같았다. 긴 한 줄 SQL은 Agent의 질문을 화면보다 넓혔다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창의 실행 확인, `@ai`가 만든 SQL의 확인, Chromite Agent의 확인과 트랜잭션 질문
- 2026-12-27 작업 768(`chromite/task-768a-undo-cascades`): "바뀔 행 미리 보기"가 DELETE와 함께 외래 키로 지워지거나 바뀔 행의 수를 보임. 행 수와 보이는 행은 그대로다. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 두 실행 확인 질문, `@ai`와 에이전트의 확인 질문
- 2026-12-27 취소한 SQL 도구 작업의 기록이 실행하지 않은 개체를 처리했다고 적지 않음(작업 838, `chromite/task-838-job-cancel`), 위 "SQL 도구 작업의 취소". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 
  저장된 SQL 도구 작업(TRUNCATE, 통계, VACUUM 등)의 실행과 취소.
- 2026-12-28 작업 987(`chromite/task-987-dangerous-in-blocks`): 블록 안의 문장과 구분자 없이 이어 쓴 T-SQL의 다음 문장도 위험한 문이면 물음(`SQLQuestionedStatements`), 위 "블록 안의 문장과 이어 쓴 T-SQL 문장".
  전에는 묻지 않고 실행되었다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창의 실행과 `@include`의 위험한 문 확인, 바뀔 행 미리 보기
- 2026-12-28 작업 1129(`chromite/task-1129-hidden-statements`): 수에 바로 붙여 쓴 T-SQL 문장도 찾음(위 "수에 붙여 쓴 문장"). 파일만 쓰는 문장을 보내는 사용자 결정을 적음(위 "DBCC와 서버 명령").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 계열 연결의 읽기 전용 거절, 쓰기 허용 시간, 위험한 문 확인.
- 2026-12-28 작업 1107(`chromite/task-1107b-plain-change-scan`): 흔한 모양의 INSERT·UPDATE·DELETE는 종류와 위험 판단에 파서를 돌리지 않음(`SQLPlainChangeScan`), 위 "파서 없이 종류를 아는 문장".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창과 작업의 스크립트 실행, 위험한 문 확인, 읽기 전용 검사, Chromite Agent의 문장 분류와 `validateSql`.
- 2026-12-28 SQL Server의 세션 임시 표만 지우거나 비우는 문장은 묻지 않음(작업 1132, 사용자 결정, `chromite/task-1132-temp-tables`), 위 "임시 표만 지우거나 비우는 문장".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server·Sybase 쿼리 창과 `@include`의 위험한 문 확인.
- 2026-12-29 MariaDB의 루틴 밖 복합문(`BEGIN NOT ATOMIC` 등) 안의 문장도 읽기 전용, 쓰기 허용 시간, 위험한 문 확인에서 판단(작업 978, `chromite/task-978b-block-ends`),
  [swing-query-commands.md](swing-query-commands.md) "본문 안의 END IF와 MariaDB의 단독 복합문". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MariaDB 쿼리 창과 작업의 실행.
- 2026-12-30 다른 문장 뒤에 이어 쓴 T-SQL의 `DROP` 하나를 질문이 두 개로 세지 않음(작업 1303, `chromite/task-1303-drop-count`), 위 "블록 안의 문장과 이어 쓴 T-SQL 문장".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창과 `@include`의 위험한 문 확인.
- 2027-01-02 다른 문장 뒤에 이어 쓴 T-SQL의 `DROP … IF EXISTS`를 질문이 이름까지 보임(작업 1386, `chromite/task-1386-drop-if-exists`), 위 "블록 안의 문장과 이어 쓴 T-SQL 문장".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창과 `@include`의 위험한 문 확인.
