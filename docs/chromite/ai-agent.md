# Chromite Agent: 도구 카탈로그, 권한 정책, 로컬 MCP 서버, AI 엔진, 채팅 화면 (1·2단계)

## 목적

Chromite 안에서 AI 모델이 DBA처럼 일하게 한다. 사용자가 "이 쿼리 느린데 튜닝해 줘", "지금 DB 상태 어때?", "왜 막혀 있어?",
"이 프로시저 로직 검토해 줘" 같은 일을 맡기면, 모델이 도구를 골라 조합해 근거를 모으고 답한다. 정해 둔 시나리오만이 아니라
아무도 미리 적지 않은 DBA 문제도 도구를 조합해 풀 수 있어야 한다(사용자 결정, 2026-11-07 ~05:20).

같은 도구 카탈로그를 두 곳에서 쓴다.

- (a) 앱 안의 Chromite Agent 채팅 창(2단계, 아래 "2단계 구현").
- (b) 이 PC에서만 접속할 수 있는 로컬 MCP 서버. Claude Code 같은 외부 에이전트가 Chromite의 연결로 일한다.

1단계(모델 계층)와 2단계(채팅 화면, 설정 화면, 확인 대화상자)의 **계약**이다. 코드와 다르면 코드가 사실이고, 이 문서를 고친다.

## 명칭

이 기능의 공식 이름은 **Chromite Agent**다(사용자 결정, 2026-11-07: "이 앱의 에이전트 기능은 ai도우미가 아니다. 공식적으로 Chromite Agent 라는 용어를 사용하라"). 영어와 한국어 화면 모두 옮기지 않고
"Chromite Agent"로 쓰고, 한국어 조사는 소리대로 붙인다("Chromite Agent가", "Chromite Agent에게", "Chromite Agent 설정"). "AI 도우미", "AI Assistant", "도우미"로
이 기능을 부르지 않는다. 바꾸는 것은 사용자에게 보이는 글과 그 이름이 드러나는 값이다. 화면 문구, 모델 번들이 내는 오류 글, 서버 세션 목록에 보이는
격리 문맥 이름(아래 "실행 문맥"), 채팅 시스템 프롬프트의 첫 줄("You are Chromite Agent, the database agent inside Chromite, …", 모델이 자기를 소개할 때
이 이름을 쓰게)이다. 클래스·번들·확장 포인트 ID, 설정 키, 저장 이름, MCP 도구 ID, 도구 설명은 그대로 둔다. "AI 제공자"("AI provider")처럼 AI가 모델과
그 회사를 뜻하는 문구, MCP로 붙는 "외부 에이전트"·"다른 AI 도구"도 그대로다.

## 사용자 결정 (2026-11-07)

| 항목 | 결정 |
|---|---|
| 도구 수 | DB를 다루는 AI 에이전트에 필요한 도구를 가능한 한 많이 |
| 제공자 | Claude(Anthropic Messages API, 도구 사용), ChatGPT(OpenAI), 로컬 모델(Ollama) |
| 쓰기 도구 | 데이터·스키마·서버 상태를 바꾸는 도구. 연결별·도구별로 자동 실행을 켤 수 있다. 기본값은 "실행 전 확인" |
| 노출 | 앱 안 채팅과 로컬 MCP 서버가 같은 카탈로그를 쓴다 |
| 목표 시나리오 | 느린 쿼리 튜닝, DB 상태 점검, 느린 쿼리 원인 분석(아무것도 바꾸지 않음), Query Library 모니터링 쿼리와 기준값 판정 |
| 일반성 | 위 시나리오는 예시다. 블로킹·잠금 원인, 프로시저·함수·트리거 로직 검토까지 도구 조합으로 처리한다 |

## 구조

```
                ┌─────────────── 2단계 ───────────────┐
 채팅 화면(Swing) ── AIAssistantImpl.callFunction ──┐   확인 대화상자(Swing): AIToolConfirmationHandler 구현
                                                   │   편집기 연결(Swing):   AIEditorBridge 구현
 MCP 클라이언트 ── HTTP 127.0.0.1 ── AIMcpServer ──┤
                                                   ▼
                                         AIToolExecutor (model.ai)
                       연결 찾기 → 접근 분류(정적 + 호출별) → 읽기 전용 연결 검사 → AIToolPolicy 판정
                       → (CONFIRM이면) 확인 처리기 → (데이터 소스 없이 분류했으면) 연결, 다시 분류, 올라갔으면 검사·판정·확인 다시
                       → 도구 실행 → 결과 크기 제한 → AIToolAuditLog 기록
                                                   │
                                   com.seizia.chromite.ai.function 확장점
                                   (기존 3개 + 이 작업의 도구, 한 레지스트리)
                                                   │
                                   도구 구현 (model.ai.tools 번들)
                       AgentSql: 에이전트 전용 격리 실행 문맥, 읽기 전용 보호, JSON 변환, 실행 중 문장 취소
                       진단 SQL 자원(diag/*.sql, DB 종류별 블록) + 후처리(계획·교착 상태 XML 해석, 블로킹 사슬 트리)
```

### 번들과 패키지

| 위치 | 내용 |
|---|---|
| `plugins/com.seizia.chromite.model.ai` (기존) | 확장점 `com.seizia.chromite.ai.function`에 속성 `access`, `writes` 추가(`schema/com.seizia.chromite.ai.function.exsd`). `AIFunctionDescriptor.getAccess()`, `getWrites()` |
| `model.ai` 패키지 `com.seizia.chromite.model.ai.agent` (새) | 정책·감사·실행기·확인·편집기 연결 등 채팅과 MCP가 함께 쓰는 부분: `AIToolAccess`, `AIToolWrites`, `AIToolPermission`, `AIToolClient`, `AIToolOutcome`, `AIToolPolicy`, `AIToolDecision`, `AIToolConfirmationHandler`, `AIToolConfirmationRequest`, `AIToolConfirmationAnswer`, `AIPendingTransaction`, `AIToolTransactionGuard`, `AIEditorBridge`, `AIAgentServices`, `AIToolAuditLog`, `AIToolExecutor`, `AIToolCallContext`, `AIToolCallResult`, `AIToolAccessClassifier`, `AIToolPreviewProvider`, `AIToolArgumentException`, `AIToolCatalog`, `AIToolConnections` |
| `model.ai` 패키지 `com.seizia.chromite.model.ai.engine.anthropic` (새) | Anthropic 엔진(Messages API, 도구 사용) |
| `plugins/com.seizia.chromite.model.ai.tools` (새 번들) | 도구 구현(`...model.ai.tools`: `ConnectionTools`, `MetadataTools`, `QueryTools`, `PlanTools`, `DataTools`, `DdlTools`, `TransferTools`, `AdminTools`, `AgentJobTools`(1b), `NativeBackupTools`(1b), `LibraryTools`, `DiagnosticSqlTool`, 공통 `AgentTool`, `AgentSql`, `AgentSqlClassifier`, `AgentJson`, `AgentNames`, `AgentValues`, `PlanParser`, `DiagnosticScript`, `DiagnosticPostProcessor`, `PermissionProbe`, `LibraryReader`, `ThresholdEvaluator`), 진단 SQL 자원(`.../tools/diag/<도구>.sql` 32개), MCP 서버(`...model.ai.tools.mcp`: `AIMcpServer`, `AIMcpSettings`, `AIMcpPluginService`, `AIAgentPlaybooks` + `playbooks/*.md`). SQL Server 백업·복원 모델(`model.admin`)과 `ext.mssql`에 의존하므로 `model.ai`와 나눴다. PostgreSQL·MySQL 백업·복원 도구 때문에 `ext.postgresql`, `ext.mysql`, `tasks.native`에도 의존한다(1b) |
| `features/com.seizia.chromite.swing.feature` | 새 번들을 Swing 제품에 넣는다 |

모델 번들이라 SWT·Swing에 의존하지 않는다(AGENTS-Architecture.md). 화면이 필요한 곳(확인 대화상자, 쿼리 창 열기)은 인터페이스만 두고
2단계의 Swing 코드가 구현해 `AIAgentServices`에 등록한다.

### 실행 문맥

- 도구는 사용자의 쿼리 창이나 탐색기 메타데이터 문맥을 쓰지 않는다. 연결(그리고 `database` 인수)마다 **에이전트 전용 격리 문맥**
  (`DBSInstance.openIsolatedContext`, 이름 "Chromite Agent" = `AgentSql.CONTEXT_NAME`)의 작은 풀(최대 4개)을 쓴다. 이유:
  - 에이전트가 자동 커밋이나 읽기 전용 상태를 바꿔도 사용자의 트랜잭션에 영향이 없다.
  - 사용자의 열린 트랜잭션에 에이전트 문장이 섞이지 않는다.
  - 오래 걸리는 진단 쿼리가 탐색기의 메타데이터 읽기를 막지 않는다.
- **DBA가 에이전트 세션을 찾는 법**: 문맥 이름은 드라이버가 서버에 알리는 프로그램 이름의 뒷부분이 된다(`DBUtils.getClientApplicationName`:
  `<제품 이름과 버전> - Chromite Agent`). PostgreSQL `pg_stat_activity.application_name`, SQL Server `sys.dm_exec_sessions.program_name`(64자에서 자름)
  등에서 `LIKE '%- Chromite Agent'`로 거른다(드라이버마다 이 값을 서버에 넘기는지는 다르다). 연결 설정에서 클라이언트 이름을 직접 정했으면(`META_CLIENT_NAME_OVERRIDE`) 그 값을 따른다.
  2026-11-07 이전 빌드는 "Chromite AI agent"였다.
- 한 문맥에서는 한 번에 한 호출만 실행한다(문맥별 잠금). 바쁜 문맥이 있으면 풀에서 다른 문맥을 쓰거나 새로 연다. 문맥이 하나뿐이던 첫 구현에서는
  잠금에 걸린 에이전트 DDL(블로킹된 `CREATE INDEX`) 하나가 그 연결의 진단·`cancelQuery`까지 막았다(아래 "확인"). 쓰기는 열린 에이전트 트랜잭션이 있는
  문맥을 이어서 써야 하므로 그 문맥을 기다리고, 읽기는 그 문맥이 비어 있으면 그것을(커밋 전 변경이 보이게), 아니면 다른 문맥을 쓴다.
- 문장 취소(2026-12-07, 앱 변경 303): 채팅 중지와 MCP 취소 알림은 모니터의 블록으로, `cancelQuery`는 연결별 실행 중 문장 목록으로 에이전트 문장을
  취소한다(`AgentSql.StatementBlock`). 취소는 쿼리 창 문장과 같은 문맥의 취소 관문(`JDBCExecutionContext.sendCancel`)을 지나, 문장이 아직 실행 중일
  때만(`Runner.track`의 true부터 false까지: 실행과 결과 읽기) JDBC `Statement.cancel()`로 간다. 이 구간은 관문이 추적하는 드라이버 호출 하나로 센다.
  구간의 끝은 관문에서 기다리므로, 보내는 중인 취소(MariaDB `KILL QUERY`, PostgreSQL 취소 요청은 두 번째 연결로 0.1초쯤 뒤에 닿음)가 같은 세션의 다음
  호출(다음 문장, 읽기 호출의 롤백·자동 커밋 복원, 쓰기 뒤 트랜잭션 확인 질의)에 닿지 않는다. 다음 호출의 시작이 아니라 구간의 끝에서 기다리는 이유는
  그 다음 호출들 대부분이 관문이 추적하지 않는 JDBC 직접 호출이기 때문이다. 전에는 `Statement.cancel()`을 바로 불러, 끝난 문장에 늦게 도착한 취소가
  다음 문장을 멈췄다([transactions.md](transactions.md) "늦은 취소"의 "Chromite Agent 문장").
- 연결이 "단일 연결 사용"(`isForceUseSingleConnection`)이면 격리 문맥을 열 수 없어 기본 문맥을 쓴다. 이 문맥은 사용자 쿼리 창의 것이기도 해서
  에이전트 문장과 쿼리 창 문장이 한 JDBC 연결을 함께 쓴다. 에이전트의 문맥별 잠금은 에이전트 호출끼리만 막으므로, 쿼리 창 문장이 실행 중일 때 시작한
  에이전트 문장은 연결을 기다린다(반대도 같음). 기다림은 드라이버가 아니라 앱에서 한다(2026-12-08 앱 변경 309): 호출은 첫 드라이버 호출 전에,
  `Runner`의 `execute`·`queryPage`·`update`는 문장을 열기 전에(`Runner.awaitConnection`, Oracle은 문장을 열 때 연결 잠금을 기다리므로), 문장은 구간의
  시작에서(`StatementBlock.started` →
  `JDBCExecutionContext.statementExecuteStarted`) 다른 세션의 문장이 끝나기를 기다린다. 기다리는 동안의 취소(채팅 중지, MCP 취소, `cancelQuery`)는
  드라이버에 아무것도 보내지 않고 기다림을 끝내며, 문장·호출은 실행되지 않는다(호출은 "Canceled while waiting for the connection…" 오류로 끝남).
  드라이버의 취소는 구간 안의 문장에만 간다. 그래서 에이전트 취소가 쿼리 창 문장을, 쿼리 창 중지가 에이전트 문장을 멈추지 않는다(#161 규칙, 앱 변경 308).
  전에는 기다리는 문장에 취소를 보낼 수 없어(다른 세션의 문장을 멈추므로) 취소한 문장이 앞 문장이 끝난 뒤 실행됐다
  ([transactions.md](transactions.md) "기다리는 문장의 취소").
  PostgreSQL·MariaDB의 문장 취소는 연결이 지금 실행하는 것을 멈추므로, 전에는 에이전트 취소가 사용자의 문장을, 쿼리 창 중지가 에이전트 문장을 멈췄다
  ([transactions.md](transactions.md) "늦은 취소"의 "공유 세션의 에이전트 문장"). 기다리던 문장은 취소되지 않은 채 앞 문장이 끝나면 실행된다.
  이 문맥에서 에이전트는 메타데이터 읽기와 사용자가 확인한 쓰기만 실행하고, SQL을 보내는 읽기·계획·내보내기 도구는 거절한다(아래 "단일 연결 연결의
  읽기 도구").
- 에이전트의 열린 트랜잭션 안에서 실행하는 호출은(PostgreSQL) 먼저 `pg_stat_clear_snapshot()`을 부른다(`AgentSql.clearStatisticsSnapshot`, 2026-11-08).
  PostgreSQL은 트랜잭션에서 처음 읽은 `pg_stat_activity`·통계 뷰를 트랜잭션이 끝날 때까지 그대로 돌려주므로, 수동 커밋 연결에 쓰고 트랜잭션을 열어 둔 동안
  `getBlockingChain`·`listSessions` 같은 진단이 그 뒤에 생긴 세션과 대기를 보지 못했다(Activity Monitor 잠금 탭과 같은 원인,
  [swing-admin-tools.md](swing-admin-tools.md) "모니터링 연결의 커밋 방식"). 스냅숏을 비워도 트랜잭션의 다른 상태는 그대로다. 열린 트랜잭션이 없는 읽기는
  호출마다 새 읽기 전용 트랜잭션이라 해당하지 않는다. SQL Server DMV, MySQL·MariaDB의 `information_schema`·`performance_schema`, Oracle `V$` 뷰는
  트랜잭션 스냅숏을 따르지 않는다.
- `setCurrentDatabase`는 에이전트 문맥의 기본 DB/스키마만 바꾼다. 사용자의 화면은 바뀌지 않는다. 거절되면 앞에서 정한 값이 그대로 남는다.
- 호출이 어느 DB·스키마에서 시작하는지는 아래 "호출이 시작하는 DB와 스키마"에 있다.
- 스키마를 정한 호출(`setCurrentDatabase`의 `schema`, 라이브러리 쿼리의 `@schema`)은 스키마마다 자기 풀을 쓴다(`AgentSql.ContextKey`, 2026-12-26). 같은 세션을 옮겨 쓰면
  스키마를 정하지 않은 다음 호출이 옮긴 스키마에서 돌았다. 문장을 보내기 전에 세션이 그 스키마인지 서버에 묻고, 아니면 거절한다(`AgentSql.applyPlace`). 전에는 SQL Server와
  MySQL·MariaDB에서 바꿀 수 없는 스키마를 조용히 무시했다. 치르는 값: 쓴 스키마마다 에이전트 세션이 연결을 끊을 때까지 남고, 수동 커밋 연결에서는 스키마마다 트랜잭션이 따로라
  한 세션이 커밋하지 않은 변경을 다른 세션이 보지 못하고 같은 행을 바꾸면 기다린다(`database` 인수를 준 호출과 같음). `commitTransaction`·`rollbackTransaction`은 모두 끝낸다.
  세션이 처음 시작하는 스키마를 이름으로 정한 호출은 정하지 않은 호출과 같은 풀이다(아래 "호출이 쓰는 세션").
- PostgreSQL처럼 DB마다 인스턴스가 다른 드라이버는 `database` 인수로 그 DB의 인스턴스 문맥을 쓴다.

### 호출이 시작하는 DB와 스키마

모든 호출은 자기 자리에서 시작한다: `database` 인수, 없으면 `setCurrentDatabase`의 값, 그것도 없으면 연결의 기본 DB·스키마. 그 자리에 있을 수 없으면 아무것도 실행하지 않고
이유와 함께 거절한다. `getCurrentDatabase`는 인수 없는 다음 호출이 시작할 자리를 말한다.

- **SQL이 세션을 옮긴 것은 그 호출에만 남는다.** `USE`(SQL Server, MySQL·MariaDB), `SET search_path`(PostgreSQL), `ALTER SESSION SET CURRENT_SCHEMA`(Oracle)는 같은
  `runSql`·`runScript` 안의 뒤 문장에는 그대로 통하고, 다음 호출은 자기 자리에서 다시 시작한다. 뒤 호출의 DB를 바꾸는 도구는 `setCurrentDatabase` 하나다(도구 설명의 약속 그대로).
  - 뒤 호출까지 남기지 않는 이유: 에이전트 문맥은 풀이라 `USE`를 실행한 세션이 바쁘면 다음 호출이 다른 세션을 받는다. 남기면 같은 두 호출이 어느 세션을 받느냐에 따라
    다른 DB에서 돌고, `database` 인수를 준 호출도 옮긴 DB에서 읽고 썼다(2026-12-26에 네 DB에서 확인, 작업 747).
- **방법**(`AgentSql.applyPlace`): 세션마다 처음 놓인 자리(`AgentContext.home`: DB, 스키마, PostgreSQL은 search_path 전체)를 기억하고, 호출마다 문장을 보내기 전에 세션의 지금 자리를
  서버에 물어 다르면 되돌린다. 앞 호출이 무엇이었는지로 생략하지 않는다: 롤백은 PostgreSQL의 `SET search_path`를 되돌리고, 읽기 도구의 문장이나 프로시저도 자리를 바꿀 수 있다.
  치르는 값은 호출마다 왕복 한 번(스키마를 정한 PostgreSQL 호출은 세 번)이고, `runSql`·`runScript` 뒤에도 아래 안내를 위해 한 번 더 묻는다.
- PostgreSQL은 `SHOW search_path`로 경로를 읽고 `set_config('search_path', …, false)`로 처음 경로를 그대로 되살린다(`PostgreExecutionContext.readSearchPath`, `restoreSearchPath`). 현재
  스키마가 같아도 경로에 스키마를 더했으면 옮긴 것이다. 앱의 기본 스키마 바꾸기를 쓰지 않는 이유는 그것이 세션이 시작할 때의 경로 앞에 스키마를 더하고, 오류에서 트랜잭션을 끝내
  되살릴 수 있기 때문이다. 트랜잭션이 없는 수동 커밋 세션에서는 읽기와 바꾸기를 모두 BEGIN 없이 보낸다: BEGIN이 앞서면 호출의 롤백이 바꾼 스키마까지 되돌리고, 읽기 도구는
  자기 읽기 전용 트랜잭션을 시작하지 못한다. 그래서 스키마를 바꾸는 동안 자동 커밋으로 바꾸던 것(작업 743)을 없앴다(작업 742의 BEGIN 없는 `SET search_path`).
- **열린 트랜잭션**: 되돌리기는 커밋도 롤백도 하지 않는다. 열린 트랜잭션이 있으면 그 안에서 되돌리고(PostgreSQL에서 롤백되면 다음 호출이 다시 확인한다), 오류로 중단된 PostgreSQL
  트랜잭션에서는 묻지도 옮기지도 못하므로 그대로 보내 서버의 오류를 돌려준다. 수동 커밋 PostgreSQL에서 `SET`·`SHOW`만 실행한 뒤 남은 빈 트랜잭션(열림으로 알리지 않는 것)은 다음 읽기
  호출이 시작하기 전에 끝낸다. 전에는 그 읽기 호출이 "Cannot change transaction read-only property in the middle of a transaction"으로 실패했다.
- **되돌릴 수 없는 세션**: 기본 DB 없이 연결한 MySQL·MariaDB 세션은 `USE` 뒤에 "DB 없음"으로 돌아갈 수 없다. 열린 트랜잭션이 없으면 그 에이전트 세션을 닫고 새로 열며, 있으면
  거절한다(커밋·롤백 뒤의 호출은 새 세션에서 시작한다).
- **안내**: `runSql`·`runScript`(실패한 스크립트 포함)의 SQL이 세션을 옮겼으면 결과에 `sessionNote`가 붙는다(`AgentSql.noteMoved`): 옮긴 곳, 다음 호출이 시작할 곳, 계속 거기서
  일하려면 `setCurrentDatabase`를 부르라는 말.
- **DB 이름의 대소문자**: 이름은 쿼리 창과 같은 찾기(`DBExecUtils.findDefaultObject`)로 모델의 DB가 되고, 에이전트 세션은 그 DB의 이름으로 나눈다(`AgentSql.findDatabase`, `ContextKey`).
  대소문자를 가리는 서버에서 `Sales`와 `sales`는 다른 세션이고, 둘 다 있을 때 `SALES`는 "not found"다. 가리지 않는 서버에서는 셋이 한 세션이다. 전에는 소문자로 바꾼 이름으로 세션을
  나눠, `Sales`를 쓴 뒤 `sales`를 부르면 `Sales`에서 실행됐다.
- 세션의 DB를 바꿀 수 없는 드라이버(그 밖의 DB)에 다른 DB를 `database`로 주면 거절한다. 전에는 조용히 지금 DB에서 실행했다. 문맥도 드라이버도 지금 DB를 말하지 못하면 비교할 수 없어
  쿼리 창처럼 실행한다. 그 밖의 DB에서 지금 DB·스키마 이름이 없던 세션이 옮겨졌는지도 알 수 없다(이름이 없는 것과 모르는 것을 가릴 수 없다).
- 공유 세션에서 에이전트가 실행한 `SET autocommit`은 사용자 세션에 남고, 쿼리 창이 바뀐 커밋 방식을 따른다([transactions.md](transactions.md) "입력한 SET autocommit").
- "단일 연결" 연결의 공유 세션은 옮기지 않는다(아래 "공유 세션의 DB·스키마"). 그 세션에서는 `runSql`의 `USE`가 사용자 세션에 남는다: 사용자가 확인하고 실행한 문장이고, 되돌리면
  에이전트가 사용자 세션을 옮기는 것이 된다. 인수 없는 호출은 세션의 지금 자리에서 실행되고, `getCurrentDatabase`가 그 자리를 말한다.
  쓰는 호출(`NATIVE`, `ATOMIC`)이 끝나면 실패하거나 취소됐어도 그 세션의 DB·스키마를 서버에서 다시 읽어 모델에 알린다(작업 855, 쿼리 창이 실행 뒤에 하는 것과 같음). 전에는 모델이
  옮겨진 것을 몰라, 에이전트가 `USE B`를 실행한 뒤 탐색기에서 A의 뷰를 삭제하면 `USE A` 없이 보내 B의 같은 이름 뷰가 삭제됐다(SQL Server에서 확인).

확인(작업 747, 2026-12-26): 두 DB(PostgreSQL은 두 스키마)에 같은 이름의 표를 두고 SQL Server 2022, PostgreSQL 17, MariaDB 11, MySQL 8.4, Oracle에서 자동·수동 커밋으로 실행했다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `USE A`(Oracle `ALTER SESSION`, PostgreSQL `SET search_path`) 뒤 인수 없는 조회·메타데이터·쓰기 | A에서 실행 | 기본 DB·스키마에서 실행 |
| 같은 것을 `database: B`로, 또는 `setCurrentDatabase {database: B}` 뒤에 | A에서 실행, `setCurrentDatabase`도 A라고 답함 | B에서 실행 |
| 수동 커밋: `DELETE`, `USE A`, `DELETE` 뒤 커밋 | B와 A에서 한 행씩 삭제 | B에서 두 행 삭제. 되돌리기 전후로 트랜잭션은 열린 채였고, 롤백하면 둘 다 되돌아감 |
| 기본 DB가 없는 MariaDB 연결에서 `USE A` 뒤 `DELETE` | A에서 삭제 | "No database selected". 열린 트랜잭션이 있으면 거절 |
| MySQL·MariaDB에서 `CHR_747_Case` 뒤 `chr_747_case` | `CHR_747_Case`에서 실행 | 각각 자기 DB에서 실행 |
| 오프라인으로 바꾼 SQL Server DB를 `database`로 줌(앞 호출이 그 세션을 master로 옮김) | master에서 실행 | 거절 |

### 읽기 전용 보호

읽기 도구(진단 SQL, `runReadOnlySql`, 읽기 전용 쿼리의 실제 계획)는 아래 세 겹으로 보호한다.

1. **문장 분류기** (`AgentSqlClassifier`): JSQLParser 결과(`SQLQuery.getType() == SELECT`, `isMutatingStatement() == false`, `INTO`·`FOR UPDATE` 없음)이거나,
   읽기 전용으로 알려진 명령(`SHOW`, `DESCRIBE`, `EXPLAIN`(ANALYZE 없이), `DBCC SHOW_STATISTICS|SQLPERF|INPUTBUFFER|OPENTRAN|USEROPTIONS|TRACESTATUS`,
   `EXEC sp_who|sp_who2|sp_lock|sp_helpindex|sp_helptext|sp_help|sp_helpdb|sp_spaceused`(인수 없이))만 읽기로 본다.
   **읽기라고 증명하지 못한 문장(해석 실패 포함)은 쓰기로 본다.** `runReadOnlySql`(26.1.0 전에는 `runSelect`도)은 이런 문장을 거부하고 `runSql`(WRITE)을 쓰라고 알려 준다.
   세션이나 그 트랜잭션을 읽기·쓰기로 바꾸는 문장(아래 "읽기 도구의 읽기·쓰기 전환"), 다른 길의 읽기 전용 판단이 바꾸는 문장이라고 하는 문장(시퀀스를
   진행하는 `SELECT` 등, 아래 "읽기 판정과 다른 길의 판단")도 읽기가 아니다.
2. **읽기 전용 트랜잭션**: 자동 커밋을 끄고 `Connection.setReadOnly(true)`, 그리고 DB별 문장
   (PostgreSQL·Oracle `SET TRANSACTION READ ONLY`, MySQL/MariaDB `START TRANSACTION READ ONLY`). SQL Server는 읽기 전용 트랜잭션이 없다.
3. **항상 롤백**: 실행이 끝나면(성공이든 실패든) 롤백하고 자동 커밋·읽기 전용 상태를 되돌린다. SQL Server의 DDL·DML은 트랜잭션 안이라 롤백된다.

롤백으로도 되돌릴 수 없는 명령(SQL Server `BACKUP`, `RECONFIGURE`, `xp_cmdshell`, `KILL` 등)은 1번 분류기가 쓰기로 본다.

"단일 연결" 연결(공유 세션)에는 2·3번이 없어 1번 분류기만 남는다. 분류기는 글만 보므로 쓰는 함수를 부르는 `SELECT`를 읽기로 본다. 그래서 그 연결에서는
읽기 도구를 실행하지 않고 거절한다(아래 "단일 연결 연결의 읽기 도구", 2026-12-22).

### 읽기 도구의 읽기·쓰기 전환 (2026-12-12, 앱 변경 332)

읽기 도구는 연결이 읽기 전용이든 아니든 세션의 모드를 바꾸지 않는다. 분류기는 문장이 읽기라고 본 뒤 마지막으로, 사용자가 쓴 SQL을 보내는 다른 길(쿼리 창,
Query Library 예약 실행, 스크립트 작업, 쿼리 원본 내보내기, 테이블 필터, 대시보드)과 같은 판단 `SQLReadOnlyCheck.hasReadWriteSwitch`를 묻는다
([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "읽기·쓰기 전환을 모든 경로에서 거절"). 전환이면 읽기가 아니라고 답하고 이유를
"the statement switches the session or its transactions to read-write"로 둔다. 형식 목록은 그 판단 하나에만 있다.

- **왜 분류기인가.** 모델이 쓴 SQL을 읽기로 볼지는 모든 도구가 `AgentSqlClassifier.classify`(그리고 그 위의 `access`)로 정한다. 실행기(`AIToolExecutor`,
  `model.ai`)는 도구의 고정된 접근 수준만 보고 SQL을 보지 않는다. 그래서 분류기에서 한 번 물으면 모든 읽기 도구가 같은 거절 문구
  (`… runs only statements that are provably read-only, and the statement switches … Rewrite it as a single SELECT, or use runSql …`, INVALID)로 답한다.
- **SELECT로 해석되는 전환만 새로 걸린다.** MariaDB·MySQL·Oracle·SQL Server의 전환은 `SET …`, `START TRANSACTION …`, 실행형 주석 같은 SELECT가 아닌
  문장이라 전부터 분류기가 쓰기로 봤다. 새로 거절되는 것은 PostgreSQL `SELECT set_config('<읽기 전용 설정>', <on이 아닌 값>, …)`(`pg_catalog.`을 붙여도,
  대소문자가 달라도)과 그것을 `WHERE`나 CTE 안에 둔 문장이다. `EXPLAIN`(ANALYZE 없이)은 실행하지 않으므로 그대로 읽기다.
- **바뀌는 다른 답.** 같은 문장을 `validateSql`은 `readOnly=false`, `access=WRITE`로 답하고, `runSql`·`runScript`는 READ가 아니라 WRITE로 확인 규칙을 따른다.
  `getActualPlan`·`runLibraryQuery`는 읽기가 아닌 문장으로 보아 읽기 전용 연결에서 READ_ONLY로 거절된다. "단일 연결"에서는 읽기 도구가 문장과 상관없이
  거절된다(아래 "단일 연결 연결의 읽기 도구").
- **남은 것.** 판단은 읽기 전용을 푸는 쪽만 본다. `set_config(…, 'on', …)`처럼 읽기 전용으로 바꾸는 전환은 읽기로 남는다("단일 연결" 연결에서는 읽기
  도구가 실행되지 않아 공유 세션에 닿지 않는다). `search_path`·`statement_timeout` 같은 다른 설정도 읽기로 남는다.
  이름을 문자열 리터럴로 쓰지 않은 `set_config`(`set_config(n, 'off', false)`), 안에서 설정을 바꾸는 사용자 함수는 판단이 알아보지 못한다.

#### 확인 (앱 변경 332, 2026-12-12)

PostgreSQL 연결 둘(읽기 전용, 쓰기 가능)을 보통 연결과 "단일 연결"로 각각 열고, 도구 실행기로 읽기 도구에 전환을 보낸 뒤 세션의 `transaction_read_only`와
`default_transaction_read_only`를 읽고 쿼리 창에서 쓰는 프로시저를 호출했다. AI 제공자에는 연결하지 않았다. 읽기 전용 연결의 결과:

| 도구 (모델이 쓴 SQL) | 판단 | 세션 | 전: 전환 / 뒤 호출이 쓴 행 | 후 |
|---|---|---|---|---|
| `runReadOnlySql`, `sampleRows`·`countRows`(`where`), `compareQueryResults`, `exportData` | 분류기 → `requireReadOnly` | 보통: 에이전트 문맥(읽기 전용 트랜잭션, 롤백). 단일: 공유 세션 | 보통: 실행, 문맥은 on 그대로, 0행. 단일: 전환됨, 행마다 1행 | INVALID, 0행 |
| `getActualPlan` | 분류기(읽기면 읽기 전용, 아니면 롤백 모드) | 위와 같음 | 같음 | 보통: READ_ONLY. 단일: INVALID(롤백에 기댐), 0행 |
| `comparePlans`(`actual=true`) | 분류기 → `requireReadOnly` | 위와 같음 | 같음 | INVALID, 0행 |
| `runLibraryQuery`(저장된 쿼리) | 분류기(읽기면 읽기 전용, 아니면 쓰기) | 위와 같음 | 같음 | READ_ONLY, 0행 |
| `explainQuery` | 분류기(EXPLAIN만 보냄) | 위와 같음 | 실행하지 않음, 0행 | 같음 |
| `validateSql`(서버 확인) | PREPARE(한 문장)나 NOEXEC(한 배치)만 보냄(작업 1114) | 위와 같음 | 실행하지 않음, 0행 | 같음 |
| `runSql`, `runScript` | 실행기 `READ_ONLY` | - | READ_ONLY, 0행 | 같음 |

- 단일 연결의 전: 전환을 보낸 읽기 도구 8개(`runReadOnlySql`, `sampleRows`, `countRows`, `compareQueryResults`, `exportData`, `getActualPlan`,
  `comparePlans`, `runLibraryQuery`) 뒤마다 쿼리 창 프로시저 호출이 1행씩 썼다. 후: 0행.
- 쓰기 가능한 연결: 전환을 읽기 전용 쪽(`'on'`)으로 보낸 읽기 도구는 전·후 모두 실행되고, 단일 연결에서는 공유 세션이 읽기 전용으로 바뀐다(위 "남은 것").
- MariaDB·MySQL(`SET SESSION TRANSACTION READ WRITE`, `SET @@session.transaction_read_only = 0`, 실행형 주석, `SET STATEMENT … FOR SELECT`), Oracle
  (`SET TRANSACTION READ WRITE`), SQL Server(`SET TRANSACTION ISOLATION LEVEL …`)는 전·후 모두 INVALID.
- 분류기 답 538문장(1,076줄: 읽기 도구 판단과 `validateSql`)을 두 빌드에 넣어 18줄이 달랐다. 16줄은 위 전환 8문장의 두 답이고, 2줄은 MariaDB·MySQL 실행형
  주석의 같은 거절에서 해석기 예외 문구만 다르다(JVM이 반복되는 예외의 문구를 생략한 것, 판단은 같음).
- 끝에 열린 트랜잭션은 PostgreSQL·MariaDB·MySQL·Oracle 모두 0.

### 읽기 판정과 다른 길의 판단 (2026-12-13, 앱 변경 337)

**불변식: 다른 길의 읽기 전용 판단이 바꾸는 문장이라고 하는 문장은 에이전트에게도 읽기가 아니다.** `AgentSqlClassifier.classify`는 이 클래스의 증명
(`proveRead`: JSQLParser, 토큰 검사, 이름으로 허용하는 읽기 명령, 위 "읽기 도구의 읽기·쓰기 전환")이 읽기라고 한 글에만 쿼리 창과 같은 판단
`SQLReadOnlyCheck.hasWritingStatement`를 한 번 묻고, 바꾸는 문장이면 읽기를 뺀다. 판단은 읽기를 빼기만 하고 주지 않는다. 이유는
"the read-only check of the query window calls it a change, for example it advances or sets a sequence (…), which no rollback undoes; a sequence's current
value or the catalog reads it"이다.

- **왜 이 자리인가.** 모델이 쓴 SQL을 읽기로 볼지는 모든 도구가 `classify`(그리고 그 위의 `access`)로 정하고, 실행기는 SQL을 보지 않는다(위 "읽기 도구의
  읽기·쓰기 전환"의 "왜 분류기인가"). 그래서 이 자리에서 한 번 물으면 모든 도구가 같은 답을 받는다. 판단의 형식을 베끼지 않으므로 그 판단에 더한
  규칙이 이 번들을 고치지 않아도 에이전트에 닿는다.
- **무엇이 새로 걸리나.** 그 판단의 시퀀스 규칙([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "시퀀스"): 시퀀스를 진행하거나 값을 정하는 문장
  (`NEXT VALUE FOR`, PostgreSQL·MariaDB `nextval`·`setval`, `이름.NEXTVAL`)이 어느 자리에 있든(목록, `WHERE`, 하위 쿼리, CTE, `VALUES`, `ORDER BY`, 창 함수).
  그 밖에 전에 읽기였던 MariaDB·MySQL 실행형 주석 안의 쓰기(`/*! INSERT INTO t */ SELECT …`)와 SQL Server `DBCC SQLPERF(…, CLEAR)`도 읽기가 아니다.
  그 판단의 내장 함수 규칙(같은 문서 "내장 함수")으로 다른 세션을 끝내거나 취소하는 함수(`SELECT pg_terminate_backend(pid)`)와 서버 명령과 같은 일을
  하는 함수를 부르는 문장도 읽기가 아니다. 거절 이유의 문구는 시퀀스를 예로 든다. `killSession` 도구는 이 분류를 거치지 않아 그대로다.
- **이름으로 허용하는 읽기 명령도 묻는다.** `SHOW`, `DBCC`, `sp_*` 같은 명령은 해석하지 않고 이름으로 읽기가 되지만, 판단은 그 뒤에 묻는다. MariaDB
  `SHOW TABLES WHERE nextval(s) > 0`은 실제로 시퀀스를 진행하고, SQL Server `DBCC SHOW_STATISTICS(…, NEXT VALUE FOR s)`·`EXEC sp_… NEXT VALUE FOR s`·
  `SHOW NEXT VALUE FOR s`도 이제 읽기가 아니다. `EXPLAIN`(ANALYZE 없이)·`DESCRIBE`는 실행하지 않으므로 그 판단처럼 읽기로 남는다.
- **읽기로 남는 것.** 시퀀스의 지금 값을 읽는 형식(`currval`, `lastval()`, `이름.CURRVAL`, 카탈로그 `sys.sequences`·`pg_sequences`·`user_sequences`, MariaDB
  시퀀스 표 읽기), `nextval`이라는 이름의 열(`SELECT c.nextval FROM t c`), 문자열·주석 안의 글, 다른 스키마의 사용자 함수(`other.nextval('s')`).
- **알려진 한계.** 글에 보이지 않는 진행(안에서 시퀀스를 진행하는 사용자 함수나 뷰)은 그 판단처럼 읽기로 남는다. PostgreSQL·MariaDB의 읽기 전용
  트랜잭션은 그런 함수도 거절하지만, SQL Server·Oracle에서는 진행된다("단일 연결" 연결에서는 읽기 도구가 실행되지 않는다). 데이터 소스가 없을 때(연결하기 전의 정책 판정)는
  판단을 묻지 못하므로, 실행기가 연결한 뒤 그 호출을 다시 분류하고 올라간 분류를 정책에 다시 보낸다(아래 "권한 분류를 정하는 때"). MySQL에서 사용자 함수 `nextval(…)`은 MariaDB와 같은 방언이라 그 판단처럼 읽기가 아니다. MariaDB `SELECT PREVIOUS VALUE FOR s`는
  읽는 형식이지만 해석하지 못해 전부터 읽기가 아니다.
- **바뀌는 다른 답.** 진행하는 문장을 `runReadOnlySql`, `sampleRows`·`countRows`(`where`), `compareQueryResults`, `exportData`, `comparePlans`(`actual=true`),
  `createView`(`previewDdl`)는 INVALID로 거절한다. `getActualPlan`·`runLibraryQuery`는 WRITE로 확인을 받고, 읽기 전용 연결에서는 실행기가 READ_ONLY로,
  "단일 연결"에서는 묻기 전에 `getActualPlan`을 거절한다(아래 "단일 연결 연결의 읽기 도구"). `runMonitoringChecks`는 그 쿼리를 건너뛴다. `validateSql`은 `readOnly=false`,
  `access=WRITE`. `runSql`·`runScript`는 전부터 WRITE라 확인을 받고, 허락하면 시퀀스가 진행된다.

#### 확인 (앱 변경 337, 2026-12-13)

SQL Server, PostgreSQL, MariaDB, Oracle에 시퀀스를 하나씩 두고, 연결마다 쓰기 가능한 보통 연결, 읽기 전용 연결, "단일 연결"의 쓰기 가능한 연결에서 도구
실행기로 13개 도구 호출(위 "바뀌는 다른 답"의 도구, `explainQuery`, `validateSql`, `runMonitoringChecks`, `runSql`)에 진행하는 문장을 보냈다. 호출마다
앞뒤로 시퀀스 값을 다른 연결에서 읽었다. AI 제공자에는 연결하지 않았다. 확인을 묻는 호출은 거부로 답했다.

| DB | 전: 시퀀스를 진행한 읽기 호출 (보통 / 읽기 전용 / 단일) | 후 |
|---|---|---|
| SQL Server | 5 / 5 / 5 (`runReadOnlySql`, `getActualPlan`, `comparePlans`, `runLibraryQuery`, `runMonitoringChecks`, 모두 확인 없이) | 0 / 0 / 0 |
| Oracle | 7 / 7 / 7 (위에 `compareQueryResults`, 파일 쓰기만 묻는 `exportData`를 더해) | 0 / 0 / 0 |
| PostgreSQL | 0 / 0 / 9 (보통·읽기 전용은 서버가 읽기 전용 트랜잭션에서 거절) | 0 / 0 / 0 |
| MariaDB | 0 / 0 / 9 (위와 같음) | 0 / 0 / 0 |

- 후: 모든 DB에서 진행하는 문장은 위 "바뀌는 다른 답"대로 답하고 서버에 보내지 않았다. 시퀀스 값은 호출 앞뒤가 같았다.
- 읽기는 그대로 실행된다: 각 DB의 읽기 전용 연결에서 카탈로그나 시퀀스 표를 읽는 `runReadOnlySql`, "단일 연결" PostgreSQL에서 진행하는 문장(INVALID)과
  시퀀스 표 읽기(실행)의 짝. `runSql`은 확인을 받고 허락하면 시퀀스가 하나 진행됐다.
- 분류기 답: 이 변경의 새 문장 133개, 앱 변경 332·335의 문장(472줄, 3,714줄)을 두 빌드에 넣었다. 읽기에서 읽기가 아닌 것으로 바뀐 것은 시퀀스를 진행하거나
  값을 정하는 글, MariaDB·MySQL 실행형 주석 안의 `INSERT`, SQL Server `DBCC SQLPERF(…, CLEAR)`뿐이고, 읽기가 된 것은 없다. 나머지 차이는 해석기
  예외 문구뿐이다(판단은 같음).

### 실제 계획 측정의 롤백이 되돌리지 못하는 것 (2026-12-14, 앱 변경 340)

**불변식: 앱과 도구의 어떤 글도, 롤백이 되돌리지 못하는 것까지 측정한 문장이 되돌려진다고 사용자나 모델에게 말하지 않는다.** `getActualPlan`은 읽기라고
증명되지 않은 문장을 WRITE(이상)로 묻고, 허락하면 늘 롤백되는 트랜잭션(`AgentSql.Mode.ROLLBACK`)에서 잰다. 롤백은 트랜잭션 안의 일만 되돌린다. 시퀀스
진행, 쓴 IDENTITY·AUTO_INCREMENT 값, 비트랜잭션 엔진 표(MariaDB MyISAM)의 쓰기는 남는다. 그래서 측정을 말하는 글은 모두 같은 사실을 한 문장으로
말한다: 롤백한다, 그리고 롤백이 되돌리지 못하는 것(이름 붙인 예: 시퀀스 진행)은 남는다.

- **왜 한 문장인가.** 측정이 받는 모든 문장에 맞는 글이면 문장 형태를 알아내 글을 고를 필요가 없다. 형태 목록은 늘 모자라고(사용자 함수, 새 서버 기능)
  확인 대화상자가 길어진다. 분류, 묻는 수준, 실행 방식은 바꾸지 않았다.
- **확인 대화상자의 줄 길이.** 미리 보기는 줄을 접지 않는 SQL 편집기라 대화상자 너비가 가장 긴 줄을 따른다. 주석 줄은 한 줄로 두고 짧게 썼다.

| 곳 | 읽는 이 | 글 |
|---|---|---|
| 확인 대화상자 "실행할 내용"의 첫 줄(`PlanTools.getPreview`, SQL 주석) | 사용자 | `-- Runs and rolls back; what a rollback can't undo, e.g. a sequence advance, stays` |
| 결과의 `note`(`PlanTools.plan`, 읽기가 아닌 문장의 측정) | 모델, 채팅의 도구 카드 | `The statement was executed in a transaction that was rolled back; what a rollback can't undo, e.g. a sequence advance, stays.` |
| 도구 설명(`plugin.xml`의 `getActualPlan`, 채팅과 MCP) | 모델 | `… others become WRITE, the user confirms, and they run in a transaction that is rolled back: what a rollback can't undo, e.g. a sequence advance, stays.` |
| 플레이북 `tune-slow-query` 3단계(채팅의 플레이북, MCP `prompts/get`) | 모델 | `… measuring it runs the statement in a transaction that is rolled back, and what a rollback can't undo, e.g. a sequence advance, stays.` |
| `AgentSql.Mode.ROLLBACK`, `PlanTools` 클래스 Javadoc | 개발자 | 같은 사실 |

그대로 둔 글:

- `requireOneStatement`의 거절("… which would not be measured or rolled back"): 측정 밖에서 실행될 두 번째 문장을 말한다. 측정한 문장이 무엇이
  되돌려지는지는 말하지 않고, 거절이라 아무것도 실행하지 않았다. 모델이 다시 부를 때는 위 도구 설명과 결과의 `note`를 읽는다.
- 채팅의 시스템 프롬프트(`AIAgentChatRunner`)와 MCP 지시문(`AIAgentPlaybooks.INSTRUCTIONS`)은 측정이나 롤백을 말하지 않는다. 이 문서의 한국어
  플레이북 1번 3단계("실제 실행은 WRITE이므로 사용자에게 묻는다")도 되돌린다고 말하지 않는다.
- 미리 보기의 주석은 메시지 번들이 아닌 코드의 영어 글이다(전과 같음, 한국어 화면에서도 영어).

롤백 뒤에 남는 것(쓰기 가능한 보통 연결, 확인은 허용으로 답함, 값은 다른 세션에서 호출 앞뒤로 읽음. 이 변경 앞뒤 빌드에서 같음):

| 경우 | SQL Server | PostgreSQL | MariaDB | Oracle |
|---|---|---|---|---|
| 시퀀스 진행·설정 | `NEXT VALUE FOR`: WRITE로 물음, 마지막 값 1 → 2 남음 | `nextval`: WRITE, 0 → 1. `setval(…, 100)`: WRITE, 1 → 100 남음 | `NEXT VALUE FOR`: WRITE, 다음 값 1 → 2. `SETVAL(…, 100)`: WRITE, 2 → 101 남음 | `.NEXTVAL`: WRITE, 다음 값 1 → 2 남음 |
| 쓴 IDENTITY 값 | `INSERT`: WRITE, 행 수 그대로(1), `IDENT_CURRENT` 2 → 3 남음 | `INSERT`(IDENTITY 열): WRITE, 행 그대로, 열의 시퀀스 1 → 2 남음 | `INSERT`(AUTO_INCREMENT): WRITE, 행 그대로, 다음 값 2 → 3 남음 | `INSERT`(IDENTITY 열): WRITE, 행 그대로, 열의 시퀀스 다음 값 2 → 3 남음 |
| 비트랜잭션 엔진 표의 쓰기 | 해당 없음(모든 표가 트랜잭션) | 해당 없음 | MyISAM 표 `UPDATE`: WRITE, 값 1 → 101 남음 | 해당 없음 |
| 암묵 커밋 문장 | 없음. `CREATE TABLE`은 쿼리를 실행하지 않아 계획이 없으므로 묻지 않고 INVALID로 거절, 실행 안 함(아래 "측정하지 못하는 문장") | 없음(DDL도 트랜잭션). `CREATE TABLE … AS SELECT`: WRITE, 측정 SUCCESS, 표 없음 | `ANALYZE FORMAT=JSON`이 DDL을 받지 않음: `CREATE TABLE`은 묻지 않고 INVALID로 거절, 실행 안 함 | `CREATE TABLE`은 묻지 않고 INVALID "Refused, nothing ran: Oracle actual plans take a SELECT, INSERT, UPDATE, DELETE or MERGE statement (or a WITH query). …", 실행 안 함 |
| 트랜잭션 밖의 효과(함수·명령) | `EXEC sp_getapplock … @LockOwner = 'Session'`: WRITE, 결과 ERROR(실행·롤백 문장 + "It produced no plan: …", 아래 "측정하지 못하는 문장"), 응용 프로그램 잠금 0 → 1이 에이전트 세션에 남음(연결을 끊자 0) | `pg_advisory_lock(…)`: 읽기로 판정, 묻지 않고 읽기 전용 트랜잭션에서 실행, 세션 권고 잠금 0 → 1 남음(끊자 0) | `GET_LOCK(…)`: 읽기, 묻지 않음, 잠금 남음(끊자 해제) | 사용자 함수(`PRAGMA AUTONOMOUS_TRANSACTION`, 표에 한 행 쓰고 커밋): 읽기, 묻지 않음, 행 0 → 1 남음 |
| 비교: 읽기 / 데이터 `UPDATE` | `SELECT COUNT(*)`: 묻지 않음, 결과에 `note` 없음 / WRITE, 값 그대로(1) | 같음 | 같음 | 같음 |

- MySQL: 앱 경로는 확인하지 않았다(앱 사본에 MySQL 연결 없음). 도구가 보내는 글을 JDBC로 자동 커밋을 끄고 보낸 뒤 롤백하면(8.4) `EXPLAIN ANALYZE`가
  단일 표 `UPDATE`·`INSERT`를 실행하지 않고("not executable by iterator executor") 다중 표 `UPDATE`(MyISAM)도 값을 남기지 않았다. 시퀀스는 없다.
  잠금 함수(`GET_LOCK`)는 MariaDB와 같은 방언의 판정을 받는다.
- 마지막 줄 둘(권고 잠금, `GET_LOCK`, 자율 트랜잭션 함수)은 측정의 롤백이 아니라 읽기 경로(`READ_ONLY`, 확인 없음)다. 그 경로는 결과에 롤백을 말하지
  않으므로 이 불변식과 별개다. 읽기로 판정할지는 정하지 않았다(위 "읽기 판정과 다른 길의 판단"의 알려진 한계와 같은 종류).
- MariaDB `SETVAL`은 지금 값보다 작은 값을 주면 바꾸지 않는다(다음 값이 이미 101을 넘었을 때 `SETVAL(…, 100)`은 값을 남기지 않음).

#### 확인 (앱 변경 340, 2026-12-14)

위 표의 호출 27개(SQL Server 6, PostgreSQL 7, MariaDB 8, Oracle 6, 표의 비교 줄 포함)를 고치기 전과 뒤의 빌드에 같은 순서로 도구 실행기로 보냈다(AI
제공자에는 연결하지 않음). 두 빌드에서 묻는지(읽기로 판정된 7개는 묻지 않음, 나머지 20개는 WRITE "쓰기"), 결과의 종류(SUCCESS·ERROR·INVALID와 그 글), 서버에 남은
값의 변화가 같았다. 다른 것은 확인 대화상자 첫 줄과 결과의 `note`뿐이다.

- 대화상자: 150%에서 너비 947 → 1115픽셀(주석 줄이 길어진 만큼, 접히거나 가로 스크롤 없이 한 줄), 100%에서 745×446. 고치기 전에도 미리 보기 줄이
  긴 호출(`EXEC sp_getapplock …`)은 1109픽셀이었다.
- 허용한 `SELECT NEXT VALUE FOR`(SQL Server)의 결과: `note` "The statement was executed in a transaction that was rolled back; what a rollback can't
  undo, e.g. a sequence advance, stays.", 시퀀스 마지막 값 2 → 3. 데이터 `UPDATE`는 같은 `note`로 값 그대로.

### 측정하지 못하는 문장 (2026-12-14, 앱 변경 343)

**불변식 1: 문장의 글로 측정하지 못한다고 알 수 있는 호출은 사용자에게 허락을 구하지 않는다.** `getActualPlan`은 그런 문장을 확인 요청 전에
분류(`PlanTools.classify`)에서 INVALID로 거절한다. 아무것도 실행하지 않고, 결과 글은 그 DB에서 측정이 받는 문장과 대신 쓸 도구를 말한다.
**불변식 2: 결과는 실제 원인과 일어난 일을 말한다.** SQL Server가 계획 없이 끝나면 문장을 실행했다는 것(측정이면 340의 롤백 문장)과 계획이 없다는
것을 말한다. 권한은 서버의 답이 권한 문제일 때만 말한다.

측정이 받는 문장은 DB마다 한 곳(`PlanTools.unmeasured`)에 있다. 기준은 각 서버의 측정 문장 문서와 실행해 본 결과다.

| DB(측정 방식) | 측정하는 문장 | 확인 전에 거절하는 문장 | 전처럼 묻는 것(글로 알 수 없음) |
|---|---|---|---|
| PostgreSQL(`EXPLAIN (ANALYZE, …)`) | 문서의 목록: `SELECT`·`INSERT`·`UPDATE`·`DELETE`·`MERGE`·`VALUES`·`EXECUTE`·`DECLARE`·`CREATE TABLE … AS`·`CREATE MATERIALIZED VIEW … AS`, 그리고 `TABLE`·`WITH`·괄호 `SELECT`(실행해 봄) | 그 밖의 첫 단어 전부(`CREATE TABLE`(AS 쿼리 없음)·`CREATE INDEX`·`ALTER`·`TRUNCATE`·`CALL`·`SET`·`BEGIN`·`COMMIT` 등). 서버가 문법 오류로 받지 않는다 | 없음 |
| MariaDB(`ANALYZE FORMAT=JSON`) | `SELECT`·`UPDATE`·`DELETE`(문서), `INSERT`·`REPLACE`·`VALUES`·`WITH`(실행해 봄) | 그 밖의 첫 단어 전부(`CREATE`·`ALTER`·`TRUNCATE`·`CALL`·`DO`·`SET`·`START TRANSACTION`·`BEGIN NOT ATOMIC`·`TABLE` 등). 서버가 문법 오류로 받지 않는다 | 없음 |
| MySQL(`EXPLAIN ANALYZE`) | `SELECT`·`TABLE`·`WITH`·`INSERT`·`REPLACE`·`UPDATE`·`DELETE`(문서의 `explainable_stmt`) | 그 밖의 첫 단어 전부(`VALUES`·`CREATE`·`CALL`·`SET`·`START TRANSACTION` 등, 문법 오류) | 단일 표 `UPDATE`·`DELETE`: 서버가 실행하지 않고 `<not executable by iterator executor>` 한 줄을 돌려준다(8.4, 문서는 다중 표만 말함). 글로는 단일·다중 표를 가르기 어려워 그대로 둠 |
| Oracle(`GATHER_PLAN_STATISTICS` 힌트) | 힌트를 넣을 첫 키워드가 있는 문장: `SELECT`·`INSERT`·`UPDATE`·`DELETE`·`MERGE`·`WITH`(`PlanTools.oracleHint`와 같은 패턴) | 그 밖의 전부(`CREATE TABLE`·`CREATE INDEX`·`ALTER`·`TRUNCATE`·`CALL`·PL/SQL 블록·`SET TRANSACTION`·`COMMIT` 등) | 없음 |
| SQL Server(`SET STATISTICS XML ON`, 어떤 문장이든 실행) | 쿼리를 실행하는 문장: `SELECT`·DML·`MERGE`·`SELECT … INTO`·`CREATE INDEX`, 쿼리가 든 프로시저 호출·`IF`·`DECLARE … = (SELECT …)` | 쿼리를 실행하지 않아 계획이 없는 문장(실행해 봄): `CREATE TABLE`·`VIEW`·`PROC(EDURE)`·`FUNCTION`·`TRIGGER`·`SEQUENCE`·`SCHEMA`(`CREATE OR ALTER` 포함), `ALTER VIEW`·`PROC(EDURE)`·`FUNCTION`·`TRIGGER`(정의만 저장, 본문에 DML이 있어도), `GRANT`·`REVOKE`·`DENY`(개체·스키마·데이터베이스 권한), `DROP`, `TRUNCATE`, 변수가 아닌 `SET`, `BEGIN TRAN(SACTION)`·`COMMIT`·`ROLLBACK`·`SAVE` | `EXEC`(프로시저에 쿼리가 있어야 계획이 있음, `sp_getapplock`은 없음), `IF`·`BEGIN … END`, `DECLARE`, `SET @변수`, `ALTER TABLE`·`ALTER INDEX` 등 그 밖의 `ALTER`(실행해 본 `ADD` 열·`ADD CONSTRAINT CHECK`는 없었으나 `REBUILD` 등은 확인 못 함), `CREATE STATISTICS`(계획 없었으나 옵션마다 확인 못 함) |
| 그 밖의 DB(드라이버 계획기) | 없음(실제 계획 없음) | 전부 | 없음 |

- **어디서 정하나.** `classify`가 "단일 연결" 거절(모든 계획 도구)과 `requireOneStatement` 다음, 읽기 판정 앞에서 `requireMeasured`를 부른다. 읽기로 판정될 문장(예:
  MariaDB `TABLE t`, PostgreSQL `SHOW`)도 측정하지 못하면 같은 글로 거절한다(전에는 묻지 않고 실행해 서버의 문법 오류). 실행 경로(`plan`, 실제 계획)도
  같은 판단을 불러 `comparePlans`(actual=true)도 같은 글로 거절한다. 연결하지 않은 MySQL·MariaDB 드라이버 연결은 서로의 서버일 수 있어, 데이터 소스가 생기기
  전에는 두 서버 모두 측정하지 않는 문장만 거절한다(연결한 뒤 실행기가 다시 분류한다, 위 "권한 분류를 정하는 때").
- **두 문장 글도 묻기 전에.** 스크립트 파서가 둘 이상으로 나누는 글은 `plan`이 실행 전에 "Pass exactly one statement"로 거절하는데, 그 판단이 분류에
  없어 WRITE로 물은 뒤 거절했다. 분류도 데이터 소스가 있으면 같은 판단으로 먼저 거절한다. 연결하기 전에는 나눌 수 없어,
  연결하지 않은 연결의 첫 판정은 전처럼 묻고 연결 뒤 다시 분류할 때 거절한다.
- **왜 첫 단어로.** 측정 문장의 문법이 받는 문장을 첫 키워드로 정한다(PostgreSQL `CREATE`만 뒤를 더 본다: `TABLE … AS` 다음이 쿼리
  (`SELECT`·`WITH`·`VALUES`·`TABLE`·`EXECUTE`)이면 측정). 단어는 쿼리 창의 토크나이저로 읽어(`AgentSqlClassifier.words`) 주석·문자열·괄호를 건너뛴다.
  SQL Server는 어떤 문장이든 실행하므로 "받는 문장" 목록이 아니라, 실행해 보아 계획이 없던 문장 가운데 쿼리를 품을 수 없는 것만 거절한다. 문장에
  따라 다른 것은 추측하지 않고 전처럼 묻는다.

결과 글:

| 경우 | 결과 |
|---|---|
| 확인 전 거절 | INVALID `Refused, nothing ran: <그 DB에서 측정이 받는 문장>. For a plan without running the statement use explainQuery; to run it use runSql (the user confirms it).` 예: `MariaDB actual plans take a SELECT, INSERT, REPLACE, UPDATE, DELETE or VALUES statement (or a WITH query)`, `SQL Server returns actual plans only for statements that run a query; CREATE TABLE, VIEW, PROCEDURE, FUNCTION, TRIGGER, SEQUENCE or SCHEMA, ALTER VIEW, PROCEDURE, FUNCTION or TRIGGER, DROP, TRUNCATE, GRANT, REVOKE, DENY, SET options and transaction statements have none` |
| SQL Server 측정(읽기가 아닌 문장)이 계획 없이 끝남 | ERROR `The statement was executed in a transaction that was rolled back; what a rollback can't undo, e.g. a sequence advance, stays. It produced no plan: SQL Server makes plans only for statements that run a query.` |
| SQL Server 읽기 측정이 계획 없이 끝남 | ERROR `The statement was executed. It produced no plan: …` |
| SQL Server `explainQuery`(`SHOWPLAN_XML`, 실행 안 함)가 계획 없이 끝남 | ERROR `The server returned no plan: SQL Server makes plans only for statements that run a query.` |

- **권한.** SQL Server 문서(SET STATISTICS XML, "Permissions"): 계획을 만드는 문장은 실행 권한과 SHOWPLAN 권한 검사가 모두 통과해야 하고, 아니면
  문장 실행이 중단된다(서버 오류). 계획을 만들지 않는 문장은 SHOWPLAN 권한이 필요 없다. 그래서 오류 없이 계획이 없으면 권한 문제가 아니고, 권한이 없으면
  서버의 오류(권한을 말함)가 그대로 결과가 된다. 전의 "(SHOWPLAN permission is needed)"는 실행한 `CREATE TABLE`·`sp_getapplock`에도 붙었다.
  Oracle 카탈로그 권한이 없을 때의 글(`SELECT_CATALOG_ROLE`)은 서버가 V$ 조회를 거부했거나 `DISPLAY_CURSOR`가 권한 없음을 말할 때만 나오므로 그대로 둔다.
  권한 없는 로그인으로 실행해 보지는 않았다(로그인을 만들거나 권한을 바꾸지 않음).
- `requireOneStatement`가 이 판단보다 먼저다: 한 문장 판정이 두 번째 문장의 시작으로 보는 글(T-SQL `BEGIN … END` 블록, PostgreSQL `DO` 블록 등,
  아래 "한 문장 판정의 자리")은 그 글로 거절한다. `SELECT … INTO`(SQL Server·PostgreSQL·MariaDB)와 MariaDB `REPLACE INTO`는 한 문장으로 통과해 이
  표대로 판단한다(SQL Server·PostgreSQL은 측정, MariaDB `SELECT … INTO @변수`·`REPLACE`는 측정).

#### 확인 (앱 변경 343, 2026-12-14)

고치기 전(시작 커밋)과 뒤의 빌드에 같은 호출을 도구 실행기로 보냈다(AI 제공자에는 연결하지 않음, 확인은 허용으로 답함, 값은 다른 세션에서 호출 앞뒤로
읽음). 모든 표본은 시험 DB의 자기 시험 개체에서만 실행했다.

- 위 "롤백 뒤에 남는 것"의 호출 27개: 24개는 묻는지, 결과의 종류·글, 남은 값이 두 빌드에서 같다. 다른 3개: SQL Server·MariaDB·Oracle의 `CREATE TABLE`이
  묻지 않고 INVALID(전: 물은 뒤 ERROR·ERROR·INVALID, 모두 표 없음), SQL Server `sp_getapplock`은 전처럼 묻고 실행되며 결과 글만 새 글(잠금은 전처럼
  남고 연결을 끊자 0).
- 종류별 표본(SQL Server 13, PostgreSQL 14, MariaDB 15, Oracle 10, MySQL 5): 위 표의 "거절" 칸에 든 표본은 고치기 전에 모두 WRITE(`TRUNCATE`는
  DANGEROUS)로 물은 뒤 서버의 문법 오류, Oracle의 INVALID, SQL Server의 계획 없음으로 끝났고, 고친 뒤에는 묻지 않고 INVALID로 거절되며 서버에 아무것도
  보내지 않았다(앞뒤 값과 개체 수 같음). 측정하는 표본(SQL Server `CREATE INDEX`·프로시저 호출·`IF`·`MERGE`, PostgreSQL `CREATE MATERIALIZED VIEW`·
  `WITH`·`VALUES`·`MERGE`, MariaDB `WITH`·`VALUES`, Oracle `WITH`·`MERGE`)은 두 빌드에서 같다. MySQL은 앱 사본에 MySQL 드라이버 파일이 없어(내려받지
  않음) 연결하기 전에 정해지는 거절만 확인했다(고치기 전: WRITE로 물음, 뒤: 묻지 않고 거절). 서버가 받는 문장은 JDBC로 같은 글을 보내 확인했다(8.4).

#### 확인 (앱 변경 347, 2026-12-14)

- SQL Server, 고치기 전 빌드, 시험 DB 안의 로그인 없는 사용자와 역할(서버 수준은 바꾸지 않음), 확인은 허용: `GRANT`(개체·스키마), `REVOKE`(개체·
  데이터베이스), `DENY`(개체·스키마), `ALTER PROCEDURE`(본문이 SELECT, INSERT, UPDATE+SELECT), `ALTER FUNCTION`(스칼라·인라인 표), `ALTER TRIGGER`,
  `ALTER VIEW` 13개 모두 실행·롤백 뒤 "It produced no plan". 같은 자리의 `UPDATE`는 계획이 있었고, `ALTER TABLE … ADD`도 계획이 없었으나 `ALTER TABLE`의
  다른 형태(`REBUILD` 등)를 확인하지 않아 전처럼 묻는다. 권한·정의·행은 다른 세션에서 앞뒤로 같았다.
- 343·344에서 도구로 보낸 `getActualPlan` 글과 위 글 188개(MySQL 연결과 잠금 함수는 빼고)를 두 빌드에 같은 순서로 보냈다(확인은 거부로 답함). 바뀐 것은
  14개뿐이고 모두 SQL Server의 위 종류(344의 `ALTER PROCEDURE … AS INSERT …` 포함)가 WRITE·DANGEROUS로 묻던 것에서 묻지 않고 INVALID로 거절, 서버에 아무것도
  보내지 않음(앞뒤 값 같음)이다. 나머지 174개는 묻는지, 분류, 결과가 같다.

### MariaDB·MySQL 데이터 변경의 예상 계획 (2026-12-15, 앱 변경 348)

예상 계획(`explainQuery`, `comparePlans` actual=false)은 읽기 전용 트랜잭션에서 `EXPLAIN`만 보낸다. MariaDB와 MySQL은 그 트랜잭션에서 표를 쓰기로 여는
문장의 계획을 거절한다("Cannot execute statement in a READ ONLY transaction"). 그래서 데이터 변경의 예상 계획은 늘 오류였고, `validateSql`은 올바른 DML을
`serverValid: false`로 알렸다. 사용자 결정(2026-12-15, "묻고 나서 롤백"): 이런 문장의 예상 계획은 WRITE로 묻고, 허용하면 롤백되는 트랜잭션(`AgentSql.Mode.ROLLBACK`)에서 계획한다.

사실(MariaDB 11.8, MySQL 8.4, JDBC로 직접 보냄):

| 문장 | 읽기 전용 트랜잭션의 EXPLAIN | 롤백되는 트랜잭션의 EXPLAIN |
|---|---|---|
| `INSERT`·`REPLACE`·`UPDATE`·`DELETE`(다중 표 포함) | 두 서버 거절 | 계획, 문장은 실행되지 않음 |
| MySQL `WITH … UPDATE`·`DELETE` | 거절 | 계획 |
| MariaDB `SELECT … FOR UPDATE`, 시퀀스를 바꾸는 `SELECT`(`NEXT VALUE FOR`·`NEXTVAL`·`SETVAL`) | 거절(MySQL `FOR UPDATE`는 계획) | 계획. 맨 위의 `NEXT VALUE`·`SETVAL`은 시퀀스를 바꾸지 않음 |
| 쓰는 함수를 부르는 `SELECT`(분류기는 읽기) | 두 서버 거절 | 이 변경에서 다루지 않음(아래) |
| `LOCK IN SHARE MODE`, `INTO @v`, `INTO OUTFILE` | 계획 | - |
| MariaDB `WITH … DML`, 두 서버 `WITH … INSERT` | 문법 오류 | 문법 오류 |

롤백되는 트랜잭션에서 계획하는 동안 서버는 문장이 닿는 것을 평가한다. 파생 표, 하위 쿼리, 뷰 안의 쓰는 함수가 돌고(트랜잭션 밖 표에 쓴 것은 남음),
파생 표·하위 쿼리의 시퀀스가 나아가고, 사용자 변수(`:=`)가 정해진다. 데이터 변경 자체는 실행되지 않는다.

**규칙**(`PlanTools.plannedRolledBack`, 한 곳): MariaDB·MySQL 연결에서 글이 한 문장이고, 분류기(`AgentSqlClassifier.classify`)가 읽기라고 하지 않으며,
첫 단어가 `INSERT`·`REPLACE`·`UPDATE`·`DELETE`이거나, MySQL에서 `WITH`이고 문장 종류가 UPDATE·DELETE이거나, MariaDB에서 첫 단어가
`SELECT`·`WITH`·`VALUES`이고 `FOR UPDATE`·`NEXT VALUE`·`NEXTVAL`·`SETVAL`이 있으면 참이다. 연결하기 전의 MySQL 드라이버 연결은 MariaDB 서버일 수 있어 두
서버의 형태를 모두 본다. 단어는 쿼리 창의 토크나이저로 읽는다(주석·문자열을 건너뜀).

- **불변식 1: 읽기로 분류된 호출은 읽기 전용 트랜잭션 밖으로 아무것도 보내지 않는다.** 분류(`classify`)와 실행 방식(`plan`)이 같은 판단을 부른다.
  참이면 분류는 WRITE이고 정책·확인을 지나야 `ROLLBACK`에 닿는다. `comparePlans`는 두 글 가운데 하나라도 참이면 호출 전체가 WRITE이고 질문은 하나다.
- **불변식 2: 판단은 원인이다.** 서버가 읽기 전용 트랜잭션에서 계획하지 않는 형태이고, 분류기가 읽기라고 하지 않는 글만 바뀐다. 분류기가 읽기라고 하는
  글(쓰는 함수를 부르는 `SELECT`)은 그대로 READ이고 읽기 전용 트랜잭션에서 보내 서버의 거절이 결과다. SQL Server, PostgreSQL, Oracle, `getActualPlan`은
  바뀌지 않는다. 둘 이상의 문장은 판단이 거짓이라 전처럼 실행 경로가 "Pass exactly one statement"로 거절한다.
- **불변식 3: 앞뒤의 글이 사실이다.** 확인 대화상자의 "실행할 내용"은 그 문장 위에만
  `-- Planned, not executed, in a transaction that is rolled back.` / `-- Functions it reaches (also through views and subqueries) can run while it is planned;` /
  `-- what a rollback can't undo stays: non-transactional tables, sequences, user variables`를 붙인다(대화상자의 다른 글은 WRITE 도구의 기존 글).
  결과의 `note`는 `The statement was not executed: it was planned in a transaction that was rolled back. Functions it reaches (also through views and subqueries) may have run while it was planned; what a rollback can't undo stays: non-transactional tables, sequences, user variables.`
- **불변식 4: "단일 연결" 연결은 묻기 전에 거절한다.** 공유 세션에는 롤백할 자기 트랜잭션도 읽기 전용 트랜잭션도 없다. 문장과 상관없이 모든 계획 도구를
  같은 글로 거절한다(아래 "단일 연결 연결의 읽기 도구").
- **불변식 5: 데이터 소스 없이 정한 분류는 연결한 뒤 올라가면 다시 묻는다**(위 "권한 분류를 정하는 때"). MariaDB 드라이버 연결은 연결하기 전에는
  MariaDB로 판단하고 연결한 뒤에는 서버로 판단한다(작업 824). `WITH … UPDATE`처럼 데이터 소스가 있어야 종류를 아는 글은 연결한 뒤 WRITE로 올라가 묻는다.
- **불변식 6: 자동 커밋과 세션의 읽기 전용 상태는 호출 뒤에 같다**(거부·오류 뒤에도). `ROLLBACK` 방식이 원래 상태를 되돌린다.
- **`validateSql`**은 묻지 않는 도구라, 판단이 참이면 서버 검사를 하지 않고 `serverNote`로 이유와 `explainQuery`를 알린다: `Not checked on the server: MariaDB plans this statement only outside a read-only transaction, and this check runs only in one. explainQuery plans it in a transaction that is rolled back, after the user confirms.`
- **MCP 힌트**: `explainQuery`·`comparePlans`의 가장 높은 분류가 WRITE라 `readOnlyHint: false`(`destructiveHint`는 DANGEROUS만이라 그대로 false).
- 확인 미리보기는 `getActualPlan`(전과 같은 롤백 글)과 예상 계획 두 도구에만 있다. `whatIfIndex`는 READ라 묻지 않아 미리보기가 없다.

#### 확인 (앱 변경 348, 2026-12-15)

시작 커밋과 고친 뒤의 빌드에 같은 호출을 도구 실행기로 보냈다(AI 제공자에는 연결하지 않음, 값은 다른 세션에서 앞뒤로 읽음, 시험 DB의 자기 시험 개체만).

- 343·344·347에서 남긴 글과 이 변경의 글 497개(SQL Server·PostgreSQL·MariaDB·Oracle, 확인은 거부로 답함): 362개는 묻는지, 분류, 결과가 같다. 다른 135개는 모두
  MariaDB의 위 판단이 참인 글이다. `explainQuery`·`comparePlans` 72개는 "READ ONLY transaction" 오류(READ, 묻지 않음)에서 WRITE로 묻고 거부로 끝남,
  `validateSql` 63개는 그 오류의 `serverValid: false`에서 서버 검사 없이 `serverNote`. 347의 188개는 하나도 바뀌지 않았다. 쓰는 함수를 부르는 `SELECT`
  3개는 전처럼 READ와 서버의 거절이다. MariaDB 값은 두 실행의 앞뒤가 같았다.
- 허용: `UPDATE`(InnoDB·MyISAM·Aria), `INSERT`(AUTO_INCREMENT 표), `REPLACE`, `INSERT … SET`, `VALUES`의 시퀀스, `SET` 절의 쓰는 함수와 사용자 변수는 계획과 위
  `note`, 행·AUTO_INCREMENT·MyISAM·Aria 값과 사용자 변수 그대로. 파생 표·뷰 안의 쓰는 함수는 돌아 MyISAM 기록이 하나씩 남았고, 파생 표의
  시퀀스는 나아갔으며, 파생 표의 사용자 변수는 정해졌다(`note`가 말하는 대로). `FOR UPDATE`와 맨 위의 `NEXT VALUE`는 아무것도 남기지 않았다.
  `comparePlans`(읽기 + 쓰는 함수가 닿는 `UPDATE`)는 질문 하나로 두 계획, 두 데이터 변경 글은 질문 하나에 거부, actual=true는 전처럼 묻지 않고 거절. 확인 대화상자는 위 주석을 보였다.
- 거부: 묻고 아무것도 보내지 않음. 이 연결의 `explainQuery`를 항상 허용으로 정하면 묻지 않고 같은 결과와 `note`(쓰는 함수도 돎), 규칙을 지우면 다시 묻는다.
- 읽기 전용 표시 연결: 실행기가 묻기 전에 READ_ONLY로 거절, `validateSql`은 `serverNote`, 읽기 글은 전처럼 계획.
- "단일 연결" 연결에서 쿼리 창의 수동 커밋 `UPDATE`가 열린 동안(다른 세션에서 열린 트랜잭션 1, 바뀐 행 1): `explainQuery` 둘과 `comparePlans`는 묻지 않고
  위 글로 거절, `validateSql`은 `serverNote`. 그 뒤에도 사용자 트랜잭션은 열려 있고 커밋되지 않았으며, 쿼리 창의 `ROLLBACK`이 끝냈다.
- 연결하지 않은 MariaDB 연결: 시퀀스 `SELECT`와 `UPDATE`가 연결 전에 WRITE로 묻고, 거부하면 연결하지 않으며 허용하면 연결한 뒤 계획한다. 연결하지 않은
  MySQL 연결은 `UPDATE`·`FOR UPDATE`가 연결 전에 WRITE로 묻는다(거부만). `WITH … UPDATE`는 연결 전에 READ라 연결하려 했고, 앱 사본에 MySQL 드라이버가
  없어(내려받지 않음) 연결 뒤의 재분류는 코드로만 확인했다.
- 허용한 계획이 서버 오류(없는 표)로 끝난 뒤와 거부·성공 뒤 모두 에이전트·메인·메타데이터 세션의 자동 커밋은 켜져 있고 `transaction_read_only`는 0이었다.
- MySQL 서버의 동작은 JDBC로 직접 보낸 위 사실 표로 확인했다.

### 드라이버 계획기의 예상 계획 (2026-12-15, 앱 변경 351)

SQL Server, PostgreSQL, MySQL, MariaDB, Oracle이 아닌 DB(`DbFamily.OTHER`)의 예상 계획(`explainQuery`, `comparePlans` actual=false)은 DB 모델의 계획기
(`DBCQueryPlanner`)가 만든다(`PlanTools.genericPlan`). 계획기는 받은 세션으로 문장을 보낸다. 무엇을 보내는지는 DB마다 다르다(코드로 읽음):

| 계획기 | 보내는 것 | 문장을 실행하나 | 트랜잭션 |
|---|---|---|---|
| H2, HSQLDB, Hive, Ocient | `EXPLAIN …`(HSQLDB `EXPLAIN PLAN FOR`, Hive `EXPLAIN FORMATTED`) | 아니오 | 건드리지 않음 |
| Firebird, Mimer | 문장 준비(prepare)와 계획 글 읽기 | 아니오 | 건드리지 않음 |
| CUBRID | 드라이버의 `getQueryplan` | 코드로는 알 수 없음 | 건드리지 않음 |
| DB2 | `EXPLAIN_INSTANCE` 행 지우기, `EXPLAIN PLAN … FOR`(설명 표에 씀), 읽기, 다시 지우기 | 아니오 | 세션의 트랜잭션에 씀(자동 커밋이면 커밋됨) |
| SAP HANA | `SYS.EXPLAIN_PLAN_TABLE` 지우기, `EXPLAIN PLAN FOR`, 읽기 | 아니오 | 롤백으로 끝냄(수동 커밋이고 잃을 것이 있으면 거절, transactions.md "Exasol·HANA: 실행 전 거절") |
| Exasol | 프로파일 켜기, **문장 실행**, 끄기 | 예 | 롤백한 뒤 `FLUSH STATISTICS`를 커밋(HANA와 같은 거절) |
| Altibase(ShardSphere 포함) | 드라이버의 `setExplainPlan`과 준비, 설정이 `EXPLAIN PLAN = ON`이면 **문장 실행** | 기본 `ONLY`는 아니오, `ON`은 예 | 건드리지 않음 |
| PostgreSQL 드라이버의 일반 연결, OceanBase, TiDB | `EXPLAIN` | 아니오(설정 없는 `ANALYZE`는 보내지 않음) | PostgreSQL 계획기는 자기 일만 롤백(transactions.md "실행 계획의 트랜잭션") |
| SQLite, YashanDB, 그 밖의 일반 연결 | 계획기 없음: 세션을 열기 전에 "no query planner" 오류 | - | - |

고치기 전에는 계획기가 연결의 기본 문맥(`DBUtils.getDefaultContext`)에서 돌았고 호출은 늘 READ라 묻지 않았다. 그래서 Exasol과 `ON`인 Altibase는
읽기 호출로 데이터 변경을 실행했고(자동 커밋이면 커밋), "단일 연결" 연결에서는 그 문맥이 쿼리 창의 세션이라 사용자의 트랜잭션에 쓰거나(DB2,
Altibase `ON`) 그것을 끝냈다(HANA·Exasol의 거절이 막는 경우 말고). `database` 인자도 보지 않았다.

**규칙**:

- 계획기는 에이전트 자기 세션의 늘 롤백되는 트랜잭션(`AgentSql.Mode.ROLLBACK`)에서만 돈다(`AgentSql.Runner.getSession`). 사용자의 세션(연결의
  기본 문맥, 쿼리 창)에도, 에이전트의 열린 트랜잭션에도 닿지 않고(그 트랜잭션이 없는 다른 에이전트 문맥에서 돌고, 그런 문맥이 없으면 거절),
  `database` 인자를 다른 계획 도구처럼 쓴다.
  Oracle `EXPLAIN PLAN`과 같은 방식이다: 계획 표에 쓰는 것은 롤백으로 되돌린다.
- 판단은 한 곳(`PlanTools.plannedByDriver`, `plannerMayExecute`)이다. 계획기가 있는 연결에서 분류기(`AgentSqlClassifier.classify`)가 읽기라고 하지 않는
  한 문장은 WRITE로 묻는다. 모델은 계획기가 문장을 실행하는지 알리지 않으므로 DB 이름으로 가르지 않는다. 분류(`classifyEstimate`), 결과의 `note`,
  확인 대화상자의 미리 보기가 같은 판단을 부른다. 읽기라고 증명된 문장은 전처럼 READ이고 같은 롤백되는 트랜잭션에서 계획한다.
- "단일 연결" 연결에서는 계획기의 모든 문장을 묻기 전에 거절한다(공유 세션에는 롤백할 자기 트랜잭션이 없다). 모든 계획 도구의 같은 거절이다(아래
  "단일 연결 연결의 읽기 도구").
- 연결하기 전에는 계획기가 있는지 알 수 없어 READ로 정하고, 실행기가 연결한 뒤 다시 분류한다(위 "권한 분류를 정하는 때"): WRITE로 오르면 묻고,
  "단일 연결"이면 거절한다.
- 미리 보기: `-- Planned by the database's own planner in a transaction that is rolled back;` / `-- a planner may execute the statement to plan
  it, and what a rollback can't undo stays`. 결과의 `note`: `The statement was planned by the database's own planner in a transaction that was
  rolled back. A planner may execute the statement to plan it; what a rollback can't undo stays.`
- 계획기 노드 읽기(결함 646): 노드 목록 안의 null은 노드가 없는 것으로 건너뛴다. 뿌리가 모두 null이면 `nodes`가 빈 배열이다. 게터가 예외를 던지는
  노드가 있으면 호출은 ERROR이고 `error`는 `The execution plan has a node that can't be read | <노드의 오류>`다. 노드의 오류가 JVM이 만든
  프로그래밍 오류의 글(NPE 등)이면 앞 글만 남는다(결함 648, 아래 "도구 결과의 JSON과 오류 글"). 계획 파일 쓰기와 같은 모델의
  `DBCPlanUtils`를 쓴다([model-fixes.md](model-fixes.md) "계획 파일 쓰기와 Agent 실행 계획의 null 노드"). 전에는 null에서 NPE의 JVM 글
  (``Cannot invoke "…DBCPlanNode.getNodeType()" because "node" is null``)만 `error`에 남았다.
- 노드의 비용·행 수가 NaN이나 무한대면 `cost`·`estRows`는 문자열 `"NaN"`·`"Infinity"`·`"-Infinity"`다(결함 648, 같은 절).

| 계획기 | 읽기 문장 | 읽기가 아닌 문장 | 단일 연결 |
|---|---|---|---|
| 실행하지 않는 계획기(H2, HSQLDB, Hive, Ocient, Firebird, Mimer, CUBRID, DB2, PostgreSQL 일반, OceanBase, TiDB) | READ, 롤백되는 트랜잭션 | WRITE로 물음, 롤백되는 트랜잭션 | 묻기 전 거절 |
| 실행하는 계획기(Exasol, `ON`인 Altibase) | 같음 | 같음: 실행한 문장은 롤백으로 되돌림(롤백이 되돌리지 못하는 것은 남음) | 묻기 전 거절 |
| HANA·Exasol | 계획기 자신의 판단이 에이전트 세션의 기록을 본다(아래 "계획기가 보는 기록") | 같음 | 묻기 전 거절 |
| 계획기 없음(SQLite 등) | 전처럼 "no query planner" 오류, 세션을 열지 않음 | 같음(묻지 않음) | 묻기 전 거절 |

**계획기가 보는 기록**: SAP HANA와 Exasol의 계획기는 수동 커밋 세션에서 앱의 기록이 "잃을 것 없음"일 때만 진행한다(앱 변경 312). 에이전트
세션의 `ROLLBACK` 호출은 드라이버에서 자동 커밋을 끈다. 자동 커밋 문맥이면 그동안 그 문맥의 기록도 수동 커밋으로 두고(`AgentSql.recordManualCommit`),
호출이 끝나면(실패해도) 자동 커밋으로 되돌린다. 그래서 두 계획기는 자동 커밋 연결에서도 호출 자신의 새 트랜잭션(기록에 문장 없음)을 보고 진행한다.
기록만 바꾸고 이벤트를 내지 않으며 트랜잭션 추적기에 알리지 않는다: 에이전트 세션은 기록을 끄므로 상태 줄, 닫기·연결 끊기 질문, Query Manager,
트랜잭션 로그에 열린 트랜잭션으로 보이지 않고, 그동안 DB에 묻는 작업도 생기지 않는다. 다른 모드의 기록(`handleUnloggedWork`, 앱 변경 314)은 그대로다.

#### 확인 (앱 변경 351, 2026-12-15)

시작 커밋과 고친 뒤의 빌드에 같은 호출을 도구 실행기로 보냈다(AI 제공자에는 연결하지 않음, 시험 DB의 자기 시험 개체만, 값은 다른 연결에서 앞뒤로 읽음).

- 계획기가 있는 DB는 Altibase 7.3 시험 서버로 보았다(로컬에 있던 Altibase JDBC 파일을 드라이버에 더함, 내려받지 않음). 고치기 전: "단일 연결" 수동 커밋
  연결에서 쿼리 창 세션의 커밋하지 않은 `UPDATE` 뒤 `EXPLAIN PLAN = ON`으로 `explainQuery`(`UPDATE … ID = 2`)가 묻지 않고(READ) 그 세션에서 실행되어
  사용자의 트랜잭션에 변경이 하나 더 생겼다(다른 연결에서는 커밋된 값 그대로, 롤백으로 둘 다 사라짐). 자동 커밋 연결에서는 같은 호출이 값을 바꾸고
  커밋했다. 고친 뒤: "단일 연결"에서는 읽기 문장도 위 글로 거절되고 사용자의 트랜잭션은 그대로였다. 자동 커밋·수동 커밋 연결의 `UPDATE`는 WRITE로 묻고
  미리 보기에 위 주석이 보였으며, 거부하면 아무것도 보내지 않았고, 허용하면 계획과 `note`가 나오고 커밋된 값은 그대로였다(에이전트 문맥의 자동 커밋은
  다시 켜짐). 읽기 문장의 `explainQuery`·`comparePlans`는 전처럼 묻지 않고 계획했다. `database` 인자에 없는 DB를 주면 전에는 무시하고 계획했고, 이제는
  "not found" 거절이다. 에이전트 트랜잭션이 열린 동안의 계획은 다른 에이전트 문맥에서 돌았고 그 트랜잭션은 그대로였다. 연결하지 않은 연결의 `UPDATE`는
  연결한 뒤 WRITE로 올라가 물었고, "단일 연결"의 읽기 문장은 연결한 뒤 거절됐다. 두 문장 글은 전처럼 "Pass exactly one statement"로 거절됐다.
  Altibase 계획기가 드라이버에 켠 `EXPLAIN PLAN` 방식(`ONLY`·`ON`)은 되돌리지 않아 그 에이전트 문맥에 남지만(드라이버 값으로 확인), 뒤이은 같은 문맥의
  `runSql` `INSERT`·`UPDATE`는 실행되어 커밋됐고(다른 연결에서 읽음) `runReadOnlySql`은 행을 돌려줬다. 쿼리 창의 Ctrl+L 뒤 같은 창의 문장도 같았다.
- SQLite(제품에 든 드라이버, 계획기 없음): 고치기 전·뒤 모두 "no query planner" 오류이고, 쿼리 창 세션의 커밋하지 않은 `INSERT`와 기록은 그대로였다.
- SQL Server·PostgreSQL·MariaDB·Oracle: 343·344·347·348의 계획 도구 글 337개를 두 빌드에 같은 순서로 보냈다(확인은 거부로 답함). 실행 시간 값을 빼면
  337개 모두 묻는지, 분류, 결과가 같다.
- HANA·Exasol 계획기의 실행 전 판단(두 클래스의 `isNothingToLose`를 앱 안에서 직접 부름, 문장은 보내지 않음, SQLite가 같은 가지): 연결의 기본
  문맥(고치기 전의 경로)은 자동 커밋·수동 커밋 연결 모두 진행이었다. 에이전트 문맥의 `ROLLBACK` 호출 안에서는 기록을 바꾸기 전에 자동 커밋 연결이
  거절(기록이 자동 커밋), 수동 커밋 연결이 진행이었고, 바꾼 뒤에는 둘 다 진행이다. 자동 커밋 연결의 에이전트 문맥 기록은 호출 전·뒤 자동 커밋,
  호출 안에서 수동 커밋·없음이고, 일이 예외로 끝나도 뒤에는 자동 커밋이다. 수동 커밋 연결은 바뀌지 않는다. 쿼리 창 세션에 커밋하지 않은
  `INSERT`가 있어도 에이전트 호출 안의 판단은 진행(호출의 자기 트랜잭션)이고 쿼리 창 세션의 기록은 열림 그대로였다. 호출 동안 다른 문맥의
  기록은 그대로였고, Query Manager 이벤트는 에이전트 문맥이 처음 열릴 때의 것 말고는 나오지 않았다. 고친 빌드로 위 계획 도구 글 337개를 다시
  보냈고 실행 시간 값을 빼면 고치기 전과 같다.

### 문장 접두어 (2026-11-17, 앱 변경 #139 작업 6a)

연결의 방언이 문장 접두어를 알리면(`SQLDialect.getStatementPrefixLength`, 지금은 샤딩 패키지가 있는 ShardSphere 연결의 `NODE[...]`·`SHARD`) 분류기는 접두어를 뺀
본문으로 토큰 검사(`statementWordAfterFirst`)와 위험 판정(`DANGEROUS_COMMAND`, 위험 낱말, 첫 낱말 뒤의 DELETE/UPDATE)을 하고, `SQLQuery`는 본문으로 종류를 정한다.
접두어가 있는 문장은 `SQLQuery.getStatement()`가 없으므로(다시 쓰기 방지) `INTO`·`FOR UPDATE`는 `isModifying()`으로 본다.

| 문장 (ShardSphere 메타 노드 연결) | 전 | 후 |
|---|---|---|
| `NODE[data] SELECT 1 FROM DUAL`, `SHARD SELECT * FROM t` | WRITE, 읽기 아님(해석 실패) | READ, 읽기 |
| `NODE[meta] SELECT * FROM t FOR UPDATE`, `NODE[data] SELECT a INTO t2 FROM t` | WRITE | WRITE(같음, 이유 "the SELECT changes data …") |
| `NODE[all] INSERT …`, `NODE[all] DELETE … WHERE …` | WRITE, DANGEROUS(DELETE를 둘째 낱말로 봄) | WRITE (접두어 없는 같은 문장과 같음) |
| `NODE[all] DELETE FROM t`, `NODE[all] UPDATE t SET …`, `DROP`, `TRUNCATE` | DANGEROUS | DANGEROUS |

접두어가 있는 SELECT는 읽기다: 노드에서 읽기만 하고, 읽기 도구는 그래도 읽기 전용 트랜잭션과 롤백으로 실행한다. 읽기 전용 연결에서 접두어가 있는 쓰기는 전처럼
막힌다(WRITE). Altibase 등 다른 연결의 분류는 같다(분류 하네스 303문장 × 5방언, 차이 0).

### 도구 결과의 JSON과 오류 글 (2026-12-21, 결함 648)

결함 646에서 찾은 두 가지(`chromite/defect-648-agent-plan-nan`). 모든 도구 호출은 `AIToolExecutor.execute`를 지난다(채팅, MCP, `AIAssistantImpl`의
Chromite 도구). 그래서 두 규칙을 도구마다가 아니라 실행기에 둔다.

- 결과의 JSON(`AIToolExecutor.toStrictJson`):
  - 원인: 도구는 결과를 Gson 트리(`JsonObject`)로 만들어 글로 쓴다. Gson은 값 객체의 NaN은 거절하지만 트리는 느슨하게 써서, 유한하지 않은 수를
    맨 `NaN`·`Infinity`·`-Infinity`로 쓴다. 이것은 JSON이 아니다. 그런 수가 나오는 길: 드라이버 계획기 노드의 비용·행 수(`explainQuery`·
    `comparePlans`의 `cost`·`estRows`), SQL Server 실행 계획 XML의 수 속성(`PlanParser.addNumber`의 `Double.parseDouble`). DB 값은 `AgentJson`이
    이미 문자열로 썼다.
  - 제공자: 요청을 만드는 코드(Anthropic `tool_result.content`, Chat Completions `tool` 메시지의 `content`, OpenAI Responses
    `function_call_output.output`, Ollama의 `tool` 메시지, Copilot의 도구 답)는 결과를 문자열 하나로 넣는다. 그래서 요청 본문은 JSON이었지만 모델이 받는 결과
    글은 JSON이 아니었다. MCP는 `content[].text`에 그 글을 넣고, `structuredContent`에는 느슨하게 읽은 객체를 넣어 둘의 값이 달랐다.
  - 규칙: 도구의 결과 글이 엄격한 JSON이면 바이트까지 그대로 둔다. 아니면 느슨하게 읽어 다시 쓴다. 느슨한 읽기는 맨 `NaN`·`Infinity`·
    `-Infinity`를 문자열로 읽는다. 그래서 그 수는 DB 값과 같은 꼴인 `"NaN"`·`"Infinity"`·`"-Infinity"`가 되고, 다른 값은 바뀌지 않는다. 다시
    쓸 때 도구와 같이 HTML 문자를 바꾸지 않고 null 멤버를 남긴다. JSON 객체·배열이 아닌 글은 그대로 둔다.
  - 결정: null이 아니라 문자열로 쓴다. 도구 결과에는 스키마가 없고(도구 정의는 인수만 적는다) 도구들이 이미 DB의 NaN을 문자열로 쓴다. null은
    "값 없음"과 섞이고(계획 도구는 비용이 없으면 `cost`를 빼고, `object`·`description`은 null로 쓴다) NaN과 무한대를 가르지 못한다.
- 오류 글(`AIToolExecutor.describe`):
  - 원인: 예외 사슬의 메시지를 모두 이었다. 계획 오류의 원인이 JVM이 만든 NPE면 ``The execution plan has a node that can't be read | Cannot invoke
    "java.util.Map.get(Object)" because "this.attributes" is null``이었다. 원인을 감싼 예외(`new RuntimeException(e)`)는 메시지가 원인의
    `toString()`이라 ``java.lang.NullPointerException: …``처럼 클래스 이름까지 나왔다.
  - 규칙(앱 오류 창의 `ErrorText`와 같은 기준): NPE·`ClassCastException`·`IndexOutOfBoundsException`·`ArrayStoreException`의 글은 뺀다. 메시지가
    원인의 `toString()`인 감싼 예외는 건너뛰고 원인의 글을 읽는다. 남는 글이 없으면 사슬에 그런 프로그래밍 오류가 있을 때 `Unexpected internal
    error`, 아니면 가장 안쪽 오류가 무엇인지를 말로 적는다(2026-12-27): 드라이버가 구현하지 않은 호출은 `The database driver does not support this
    operation`, 그 밖은 `<클래스> without a message`이고 드라이버의 오류면 SQL 상태와 오류 번호를 붙인다. 감싼 예외의 클래스 이름(`DBException`)만으로는
    모델이 할 일을 알 수 없었다. 원인의 쓸모 있는 글(게터가 던진 예외의 글, SQL 오류)은 그대로 잇는다.
  - 문장 하나의 오류를 결과 안에 적는 도구(`runSql`, `runScript`, `validateSql`, 진단 도구, `profileColumns`)는 `AIToolExecutor.getMessage`를 쓴다: 오류
    자신의 글, 없으면 위의 글이다. `validateSql`은 글 없는 오류를 오류 없음으로 읽었다.
  - 같은 글을 쓰는 곳: 도구 오류 JSON과 감사 기록의 `error`, 채팅의 오류 항목(`AIAgentChatRunner`), 원시 백업 도구의 실패 글(`NativeBackupTools`).
- 실행기가 쓰는 결과 글(결함 649): 실행기가 만들거나 다시 쓰는 결과 글은 모두 도구와 같은 설정(`AgentJson.GSON`: HTML 문자를 바꾸지 않고 null
  멤버를 남김)의 Gson 하나(`AIToolExecutor.RESULT_GSON`)로 쓴다. 엄격한 JSON으로 다시 쓴 글, 오류 결과(`finish`)와 거기 붙인 도구의 결과
  (`addPartialResult`), Commit/Roll back 답을 붙인 결과(`withResolution`), 1 MB를 넘어 잘라 낸 결과, 자르기가 재는 길이가 그렇다.
  - 원인: 이 자리들은 기본 `new Gson()`으로 썼다. 그래서 트랜잭션 질문에 답한 호출의 결과와 오류 결과에서 null 멤버가 빠졌고(행의 null 값이
    빠져 행 객체의 키가 `columns`와 달랐다) `'`·`<`·`>`·`&`·`=`가 `'` 꼴의 이스케이프가 됐다. 값은 같아도 SQL 문장과 행 값의 글이 도구가 쓴
    글과 달라졌다. 자르기는 실제로 내보내는 글과 다른 길이를 쟀다.
  - 실행기를 지나지 않고 결과 글을 다시 쓰는 곳은 MCP 서버(`AIMcpServer`, model.ai.tools)뿐이고, 이미 `AgentJson.GSON`을 쓴다. 제공자 클라이언트와
    대화 기록(`QMAIChatHistoryMapper`)은 결과 글을 문자열 값 하나로 넣으므로 글이 바뀌지 않는다.

#### 확인 (결함 648, 2026-12-21)

빌드한 앱 안에서 도는 시험 코드로 `AIToolExecutor.execute`(클라이언트 CHAT)에 `explainQuery`를 보냈다(SQLite 파일 연결, 데이터 소스의 계획기를 주어진
계획을 돌려주는 계획기로 바꿈). 사설 작업 공간·설정·데이터 폴더이고 AI 제공자는 설정하지 않았다. 제공자의 요청 본문은 공개 정적 빌더
(`AnthropicClient.buildRequest`, `ChatCompletionsClient.buildRequest`, `OAIMessageFactory.fromFunctionCallOutput`)로 만들기만 했다.

| 계획 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 비용·행 수 NaN | `"cost":NaN,"estRows":NaN`, 엄격한 JSON 아님 | `"cost":"NaN","estRows":"NaN"`, 엄격한 JSON |
| 비용 +무한대, 행 수 -무한대 | `"cost":Infinity`, `"estRows":-Infinity` | `"cost":"Infinity"`, `"estRows":"-Infinity"` |
| NaN 하나 + 유한한 수(`1.0E300`), 글 안의 `NaN`·`'Infinity'`, `'`, `<b>&amp;</b>`, null | 맨 `NaN` | 맨 `NaN`만 `"NaN"`, 나머지는 바이트까지 같음 |
| 게터가 JVM의 NPE로 실패, 그 NPE를 감싼 예외, 속성 맵이 null인 PostgreSQL 노드 | `… can't be read \| Cannot invoke …`(감싼 것은 `java.lang.NullPointerException: Cannot invoke …`) | `The execution plan has a node that can't be read` |
| 게터가 글 있는 예외로 실패 | `… can't be read \| Description of a broken plan node` | 같음 |

- 제공자 요청: 고치기 전에도 세 본문 모두 JSON이었지만 그 안의 결과 글(성공 결과는 첫 줄 `db_explainQuery was completed.` 다음 줄)은 JSON이
  아니었다. 고친 뒤에는 결과 글도 엄격한 JSON이다.
- `describe`를 직접 부른 사슬: SQL 오류 `Can't read the plan | relation "…" does not exist`와 글 없는 예외 `IllegalStateException`은 같다. NPE만,
  NPE를 감싼 예외만, 글 없는 `DBException`의 원인 NPE는 `Unexpected internal error`다. 글 있는 예외를 감싼 예외는 클래스 이름 없이 그 글이다.
- 정상 계획: PostgreSQL 17(`pg_am`·`pg_opclass`, `pg_class`·`pg_namespace` 조인)과 SQL Server 2022(`sys.types`·`sys.schemas`, `sys.all_objects`·
  `sys.all_columns` 조인) 카탈로그 질의의 예상 계획을 각 연결의 계획기로 만들어 넣었다. 결과 글은 고치기 전과 뒤가 바이트까지 같다(가짜 정상
  계획과 글 있는 게터 예외의 오류 결과도 같다).

#### 확인 (결함 649, 2026-12-21)

빌드한 앱 안에서 도는 시험 코드로 `AIToolExecutor.execute`(클라이언트 CHAT)에 도구를 보냈다. 사설 작업 공간·설정·데이터 폴더이고 AI 제공자는 설정하지
않았다. 확인 처리기는 시험 동안만 열린 트랜잭션이 있으면 Roll back, 없으면 Allow로 답하는 것으로 바꿨다. 행은 `SELECT NULL AS object,
'<a href="x">it''s & a=b</a>' AS html, NULL AS description`이다. 트랜잭션 답은 MariaDB 11(수동 커밋 연결)에서 에이전트가 시험 DB의 표에 넣은
행이 열린 채로 DDL이 든 `runScript`를 보내 Roll back으로 답하게 했다.

| 결과 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 트랜잭션 답을 붙인 성공 결과(`withResolution`) | 행이 `{"html":"<a href=…"}`: `object`·`description`이 빠지고 글이 이스케이프됨 | 행이 `{"object":null,"html":"<a href=\"x\">it's & a=b</a>","description":null}`(도구가 쓴 그대로) |
| 실패한 스크립트의 오류 결과(`addPartialResult`, SQLite) | 같은 손실, `sql`과 오류 글도 이스케이프 | 도구가 쓴 그대로 |
| 트랜잭션 답 + 실패한 스크립트(둘 다) | 같은 손실 | 도구가 쓴 그대로 |
| 실행기의 오류 결과(모르는 도구, 빠진 인수) | `Unknown tool '…'` | `Unknown tool '…'`(값은 같음) |

- 바뀐 결과는 모두 고치기 전 값에 null 멤버가 더해졌거나 이스케이프만 다르다(JSON 값 비교). 롤백한 행은 두 경우 모두 남지 않았다(행 수 0).
- 이 길을 지나지 않는 결과(`runReadOnlySql`, `runSql`, `getTransactionStatus`, 질문 없는 MariaDB 호출, 이스케이프할 글이 없는 오류 결과)는
  바이트까지 같다. `getConnectionInfo`의 `user`가 `""`와 null로 달랐던 것은 저장한 연결을 다시 읽은 차이다(새로 만든 연결은 고친 뒤에도 `""`).
- 1 MB를 넘는 오류 결과(17문장 스크립트)는 1 MB 안의 엄격한 JSON이고 `cut`이 줄인 곳을 적으며, 남은 행의 null 멤버를 지킨다.

### 결과 자르기 (2026-12-21, 결함 650)

실행기 한도(`AIToolExecutor.MAX_RESULT_CHARS`, 1 MB = 1,048,576자)를 넘는 결과는 성공이든 오류든, Commit/Roll back 답을 붙였든 실행기가 마지막에 한
곳(`fit`)에서 줄인다. 도구의 한도(`AgentLimits`: 결과 집합 하나, 한 쪽이면 쪽 전체에 1 MB − 512자, 아래 "한 쪽의 크기")는 결과 집합마다라서 여러
문장(`runScript`)이나 표 바깥 멤버를 더하면 넘을 수 있다.

- 규칙(`fit`, `shorten`): 결과 JSON을 읽어(JSON 객체가 아닌 글은 객체의 `result` 멤버가 된다) 가장 큰 멤버부터 줄인다. 남는 값은 하나도 바뀌지 않는다.
  - 수·불·null은 바꾸지 않는다. 남거나 통째로 빠진다.
  - 글은 문자 경계(서로게이트 쌍을 가르지 않음)에서 앞부분을 남긴다. 이스케이프까지 센 JSON 길이로 잰다.
  - 객체는 멤버를 빼지 않는다(행은 열을 모두 가진다). 표(`columns`와 `rows`가 있는 객체)의 `columns`는 줄이지 않고 `rows`를 줄인다.
  - 목록은 앞 항목을 통째로 남기고 나머지를 통째로 뺀다. 들어가지 않는 첫 항목은 객체(문장의 항목, 결과 집합, 열 이름이 붙은 행)일 때만
    줄여서 남긴다. 값의 배열인 행(`rowFormat=arrays`)은 줄이지 않는다(값의 자리가 열의 자리다).
  - 그래도 들어가지 않는 것(줄일 수 없는 값만 남은 멤버)은 맨 위 멤버째 뺀다.
- `cut`: 줄이거나 뺀 곳을 모두 적는다. "results: first 13 of 15 items kept", "results[12].results[0].rows: first 17 of 20 items kept",
  "results[12].results[0].rows[16].c: text cut to 166 of 4000 characters", "columns: left out" 꼴이고, 그 밖의 값은 온전하다고 적는다. 이름이 많으면
  메모 자리(2,000자)에 들어가는 만큼 적고 나머지는 수를 센다. 결과(메모 포함)는 1 MB 안의 엄격한 JSON이다.
- 원인: 전에는 줄여야 할 값이 수·null·글이면 그 값의 JSON 글 앞부분을 담은 문자열이 됐다. null은 `"n"`, 수는 `""`, 잘린 글은 여는 따옴표(`"\"<<<…"`)를
  담았다. 줄인 문자열이 이스케이프로 예산을 넘어서 뒤 멤버까지 줄였고, 표의 `columns`가 행보다 짧아졌다(행에는 있는 `last`가 `columns`에 없음). 성공
  결과(트랜잭션 답을 붙인 것 포함)는 JSON 글을 1 MB에서 자른 조각 하나(`truncatedText`)였고, 조각을 문자열로 다시 써서 결과가 1 MB를 넘었다.
- 1 MB 이하의 결과는 바이트까지 그대로다.

#### 확인 (결함 650, 2026-12-21)

결함 649와 같은 방법(빌드한 앱 안의 시험 코드가 `AIToolExecutor.execute`(클라이언트 CHAT)를 부름, 사설 작업 공간·설정·데이터 폴더, AI 제공자 없음)으로
고치기 전(`origin/command` 4a50a5fd33)과 고친 뒤 빌드에서 같은 호출을 보냈다. SQLite 파일과 MariaDB 11(수동 커밋, 시험 DB `chr_650`, 끝에 지움)이고,
행은 `REPEAT('<', 4000)`·정수·실수·NULL·`it's "q" <&> n` 글이다. 남은 값마다 DB 값과 비교했다.

| 결과(1 MB 넘음) | 고치기 전 | 고친 뒤 |
|---|---|---|
| 결함 649의 17문장 스크립트(오류) | 마지막 행의 null이 `"n"`, 글이 `"\"<<<…"`, `columns`가 `["c"]`(2개 중 1개)인데 행 20개는 `c`·`n`을 가짐 | 문장 13/17개, 마지막 행의 `c`만 2,139/4,000자로 자르고 `cut`에 적음, `n`은 null |
| 섞인 값 15문장 스크립트(오류) | 마지막 행의 `i`·`num`·`n`·`last`가 `""`, `s`가 `"\"it's \\\"q\\\" <&> "`, `columns` 5/6개 | 행 17/20개, 마지막 행의 `c`만 166자, 다른 값은 DB 값 그대로 |
| 같은 14문장(성공), MariaDB에서 DROP TABLE을 앞에 두어 Roll back 답을 붙인 것 | `truncatedText` 조각 하나(JSON 아님), 결과 1,054,216·1,054,446자 | 표 그대로 줄이고 `transactionOpen`·`transactionsBeforeCall`이 남음, 1,046,994자 |
| Roll back 답 + 실패한 스크립트 | `columns` 5/6개, 마지막 행의 값이 `""` | 행 16/20개, 잘린 값 없음 |
| `runReadOnlySql` 한 쪽(`offset`, 256행, 행 배열/행 객체) | `truncatedText`, 1,049,212·1,050,726자 | 행 배열은 255/256행(행을 통째로 뺌), 행 객체는 256행에 마지막 `c`만 잘림(결함 651부터 한 쪽은 이 자르기에 닿지 않음, 아래) |

- 고친 뒤 7개 모두 1 MB 안의 엄격한 JSON이고, 남은 값 가운데 DB 값과 다른 것은 `cut`에 적힌 잘린 글뿐이다(고치기 전 17곳).
- 1 MB 이하 결과 19개(성공, 오류, 실행기의 오류, 899,354자 오류 결과, 819,619자 행 배열 쪽, Roll back 답을 붙인 결과, MariaDB 준비·정리 호출)는
  고치기 전과 바이트까지 같다.
- 앱이 만들지 않는 모양은 빌드한 번들의 `fit`을 직접 불러 확인했다: 1.1 MB 일반 글(앞부분 그대로, 서로게이트 쌍을 가르지 않음), 맨 위 배열(`result`가 됨),
  수 20만 개의 목록(앞 130,819개), 1 MB가 넘는 열 목록(`columns: left out`, 그 전에 줄인 행과 작은 글 멤버는 비어 있음), 줄인 곳 1,774개(메모 1,955자, 결과 1,048,540자).

### 한 쪽의 크기 (2026-12-21, 결함 651)

행을 크기로 나누는 도구(`runReadOnlySql`에 `offset`, `sampleRows`: `AgentSql.Runner.queryPage`)의 한 쪽은 실행기의 자르기에 닿지 않는다. 그래서
`rowCount`는 돌려준 행 수이고 `nextOffset`은 돌려주지 않은 첫 행이다.

- 한도: 도구 결과는 `AIToolExecutor.MAX_TOOL_RESULT_CHARS`(1 MB − 512 = 1,048,064자) 안이다. 512자는 실행기가 덧붙이는 Commit/Roll back 답
  (`transactionsBeforeCall`, 가장 길어 234자)의 자리다. `AgentLimits.DEFAULT_BYTES`가 이 값이다.
- 재는 법(`AgentJson.Rows`): 쓰일 JSON 글 그대로 센다. 행마다 JSON 길이, 행 사이의 쉼표, 표의 멤버(`columns`, `rowCount`, `hasMore`, `truncated`).
  읽는 동안에는 뒤에 행이 더 있는지 모르므로 멤버를 가장 긴 값(플래그는 모두 false, `truncated` 있음)으로 센다. 그래서 표 하나(`readResultSet`)는
  한도 안이다.
- 한 쪽(`Rows.page`): 표에 `offset`, `nextOffset`, 서버 메시지(`messages`), 도구의 멤버(`sampleRows`의 `table`)까지 붙인 쪽 전체를 잰다. 넘으면
  끝 행을 빼고 다시 재며(`hasMore`·`truncated`·`nextOffset`이 생길 수 있음), `rowCount`·`hasMore`·`truncated.bytes`·`nextOffset`을 남긴 행에 맞춘다.
  첫 행은 빼지 않는다(아래 "한도보다 큰 행 하나"). 행의 글은 다시 쓰지 않고 읽을 때 잰 길이로 센다. 멤버만으로 한도를 넘는 쪽과 글이 아닌 값만으로
  한도를 넘는 행 하나만 실행기가 줄인다.
- `truncated.cells`는 남긴 행의 잘린 값만 센다(전에는 들어가지 못한 행의 것도 셌다).
- 원인: `readResultSet`이 행의 JSON 길이만 더해 1 MB와 비교했다. 쉼표, 표의 멤버, 쪽의 `offset`·`nextOffset`·메시지가 빠져 쪽이 1 MB를 넘었고, 실행기가
  끝 행을 빼거나(행 배열) 마지막 값을 잘랐는데(행 객체) `rowCount`·`nextOffset`은 그대로였다. 다음 쪽은 빠진 행을 건너뛰었다. 모든 행이 표에는
  들어가고 메시지를 더해 넘친 쪽은 `hasMore`가 false라 빠진 행을 얻을 길이 없었다.
- 행을 크기로 나누는 곳은 `readResultSet` 하나다(`model.ai.tools`를 찾음). 다른 목록 도구(`listTables`, `searchObjects`, `getAgentJobHistory` 등)는 행 수로만
  나누고 쪽 위치를 돌려주지 않는다. 여러 결과 집합(`runScript`, `offset` 없는 `runReadOnlySql`)의 합이 넘는 것은 그대로 실행기가 줄이고 `cut`에 적는다.
- 실행기 한도(1 MB)보다 512자 안쪽까지 차던 표는 이제 한 행 앞에서 멈추고 `hasMore`·`truncated.bytes`로 알린다. 그 밖의 결과는 바이트까지 그대로다.

#### 확인 (결함 651, 2026-12-21)

결함 650과 같은 방법(빌드한 앱 안의 시험 코드가 `AIToolExecutor.execute`(클라이언트 CHAT)를 부름, 사설 작업 공간·설정·데이터 폴더, AI 제공자 없음)으로
고치기 전(`origin/command` 0302537edf)과 고친 뒤 빌드에서 같은 호출을 보냈다. SQLite 파일(시험 표 `chr_651_t` 1,500행: 2,000–3,899자 글, 따옴표·
역슬래시가 든 글, 실수, NULL. 끝에 지움)과 MariaDB 11(읽기 전용 SELECT만, 개체 없음)이다. 쪽 넘기기는 `nextOffset`으로 `hasMore`가 false일 때까지
불러 행 ID를 모았다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 결함 650의 한 쪽, 행 배열(300행 중) | 1,045,247자, `cut` "rows: first 255 of 256", `rowCount` 256·`nextOffset` 256: 256번째 행을 건너뜀 | 1,044,954자, 255행, `nextOffset` 255, `cut` 없음 |
| 같은 쪽, 행 객체 | 256행, 마지막 `c`가 1,670/4,071자로 잘림, `nextOffset` 256 | 255행, 잘린 값 없음, `nextOffset` 255 |
| 1,500행 표를 끝까지(`runReadOnlySql`·`sampleRows` × 행 객체·행 배열) | 행 객체는 두 도구 모두 둘째 쪽의 마지막 `c`가 잘림(819·799/3,126자, 나머지는 다시 얻을 길 없음). 행 배열은 이 자료에서 닿지 않음 | 넷 모두 5쪽, 1,500행이 한 번씩, `cut` 없음, 가장 긴 쪽 1,047,831자 |
| MariaDB 400행, 행마다 경고(메시지 64개) | 첫 쪽 `rowCount` 261·`nextOffset` 261인데 258행: 259–261번 행이 빠짐 | 258행·`nextOffset` 258, 400행이 한 번씩 |
| MariaDB 259·261행(행은 표에 들어가고 메시지를 더해 넘침) | 258행인데 `rowCount` 259·261, `hasMore` false, `nextOffset` 없음 | 258행, `hasMore` true·`nextOffset` 258, 둘째 쪽에 나머지 1·3행 |

- 한도 안의 결과 14개(성공, 오류, 실행기의 오류, 899,354자 결과, 819,619자 행 배열 쪽, 시험 표 준비·정리)와 1 MB를 넘는 스크립트 3개(실행기가 줄임)는
  고치기 전과 바이트까지 같다. 한도 안이던 쪽(행 배열 쪽 넘기기의 모든 쪽, MariaDB 258행 쪽 1,045,651자)도 길이와 행이 같다.
- 달라진 한도 안 결과는 `offset` 없는 `runReadOnlySql` 하나다: 1,048,435자(255행)가 새 한도를 넘어 254행·1,044,324자가 됐고 `hasMore`·`truncated.bytes`가 그것을 알린다.

### 한도보다 큰 행 하나 (2026-12-21, 결함 652)

`maxCellChars`를 크게(최대 100,000) 하고 열이 많으면 행 하나가 혼자 크기 한도(1,048,064자)를 넘을 수 있다. 표와 쪽은 그런 행도 빼지 않고 돌려준다
(`AgentJson.Rows.write`). 그래서 `nextOffset`을 따라가면 쪽이 늘 앞으로 가고 모든 행을 한 번씩 받는다.

- 규칙: 표나 쪽에 행이 하나뿐이고 쓰인 그대로 한도를 넘으면(혼자 넘거나, 쪽의 `offset`·`nextOffset`·서버 메시지·도구의 멤버를 더해 넘거나) 그 행의
  글 값을 칸 한도와 같은 꼴(앞부분 + `"..."`)로 줄인다. 줄일 길이는 칸 한도보다 작고 16자(`AgentLimits.MIN_CELL_CHARS`) 이상인 길이 가운데 표나 쪽이
  쓰인 그대로 한도에 드는 가장 긴 것이다(이진 탐색). 그보다 짧은 글은 그대로이고 수·불·null은 바꾸지 않는다. 배열 값 안의 글도 같은 길이로 줄인다.
  두 반쪽 문자는 가르지 않는다(그때는 한 자 덜 남긴다).
- 알림: 줄인 값은 `truncated.cells`에 센다(읽을 때 칸 한도에서 잘린 값은 한 번만). 결과에 `note` "The row alone was over the size limit, so its texts
  longer than N characters were cut to at most their first N characters followed by "..." (counted in truncated.cells). Select fewer columns to read
  more of them."를 넣는다.
- 쪽: 그 행 하나를 돌려주므로 `rowCount`는 1, `nextOffset`은 `offset` + 1이다. 다음 행이 있으면 `hasMore`·`truncated.bytes`가 true다. 쪽 없는 표
  (`offset` 없는 `runReadOnlySql`, `runScript`의 결과 집합)도 같다.
- 글을 16자로 줄여도 들어가지 않는 행(글이 아닌 값만으로 넘는 행, 예: 수 25만 개의 배열)은 그대로 쓰고 실행기가 줄여 `cut`에 적는다(위 "결과 자르기").
  행 객체면 그 배열의 앞 항목을 남기고("rows[0].arr: first 165360 of 250000 items kept"), 행 배열(`rowFormat=arrays`)이면 값의 자리를 지키려고 행을
  통째로 뺀다("rows: first 0 of 1 items kept"). 어느 쪽이든 `rowCount`·`nextOffset`은 그 행을 세므로 다음 쪽은 다음 행에서 시작한다.
- 고른 까닭: 행을 건너뛰고 알리는 것보다 칸 한도가 이미 쓰는 꼴(앞부분 + `...`, `truncated.cells`)로 값의 앞부분을 주는 편이 모델이 결과를 같은 방식으로
  읽고 다음에 할 일(열을 줄여 다시 읽기)을 알기 쉽다. 남는 값은 DB 값 그대로이거나 그 앞부분 + `...`이다.
- 원인: `readRows`는 첫 행에서도 한도를 넘으면 멈췄고(0행, `hasMore` true, `truncated.bytes`), 쪽(`Rows.page`)은 넘으면 끝 행을 0행까지 뺐다. 그 행에서
  시작하는 쪽은 0행에 `nextOffset` = `offset`이라 `nextOffset`을 따르는 모델은 같은 쪽을 끝없이 불렀고, 쪽 없는 표는 그 행을 돌려줄 길이 없었다.
- 그 밖의 표와 쪽은 바이트까지 그대로다(행이 둘 이상인 표와 쪽은 이미 한도 안이다).

### 쿼리 창 글의 크기 (2026-12-21, 결함 652)

`getQueryWindowText`는 `maxChars`(기본 100,000)까지 읽고, 결과 전체가 쓰인 그대로(따옴표·이스케이프 포함) 도구 결과 한도
(`AIToolExecutor.MAX_TOOL_RESULT_CHARS`, 1,048,064자) 안에 들도록 글의 앞부분만 남긴다(이진 탐색). 그래서 실행기가 결과를 자르지 않고, `note`의
"Only the first N of M characters are returned"의 N이 `text`의 길이와 같다.

- 안내: `maxChars` 때문에 잘렸으면 "…; raise maxChars to read more"(전과 같음), 크기 때문이면 "…; the rest does not fit in one tool result"다.
- 자르는 곳이 두 반쪽 문자 사이면 한 자 앞에서 자른다.
- 원인: `maxChars`를 실행기 한도(1,048,576)로만 막고 글자 수로 쟀다. 결과의 다른 멤버와 이스케이프(`"`·`\`·줄 바꿈은 두 자)가 빠져 결과가 1 MB를
  넘었고 실행기가 `text`를 다시 잘랐다. 안내는 "first 1048576"인데 실제 글은 1,036,008자였고, 따옴표가 많은 글은 도구의 안내 없이 실행기의 `cut`만
  남았다. `maxChars`가 두 반쪽 문자를 가르면 반쪽이 남았다.
- `model.ai.tools`에서 글자 수로 결과를 자르는 다른 곳(찾음: `substring`, `maxChars`, `MAX_RESULT_CHARS`)은 모두 값 하나의 한도다(`maxCellChars`,
  문장 300자, XML 4,000자, Oracle 교착 12,000자, 백업 줄 400자 등). 목록 하나로 실행기 한도에 닿던 다른 도구는 `getEditorHistory`였다(아래
  "쿼리 창 기록의 크기"). 값 하나를 자르는 곳은 모두 두 반쪽 문자를 가르지 않는다(아래 "두 반쪽 문자를 가르지 않는 자르기").

#### 확인 (결함 652, 2026-12-21)

결함 651과 같은 방법(빌드한 앱 안의 시험 코드가 `AIToolExecutor.execute`(클라이언트 CHAT)를 부름, 사설 작업 공간·설정·데이터 폴더, AI 제공자 없음)으로
고치기 전(`origin/command` dfafc2e2d6)과 고친 뒤 빌드에서 같은 호출을 보냈다. SQLite 파일(시험 표 `chr_652_t` 40행, `chr_652_b` 4행, 끝에 지움),
MariaDB 11과 PostgreSQL 17(읽기 전용 SELECT만, 개체 없음)이다. 쪽 넘기기는 `nextOffset`으로 `hasMore`가 false일 때까지 불러 행 ID를 모았고, 돌려받은
값마다 같은 연결의 JDBC로 읽은 DB 값과 비교했다(그대로인지, 앞부분 + `...`인지, 그 수가 `truncated.cells`와 같은지). 쿼리 창은 `openInEditor`로 연
글을 `getQueryWindowText`로 읽었다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `chr_652_t` 40행, `maxCellChars` 100,000: 7·8·40번 행은 글 열 11개 × 100,000자, 20번은 `"` 100,000자 × 6열(쓰이면 두 배), 30번은 이모지 120,000자 × 11열(읽을 때 잘림). `runReadOnlySql`·`sampleRows` × 행 객체·행 배열 | 넷 모두 첫 쪽 1–6번 뒤 둘째 쪽이 0행, `hasMore` true, `nextOffset` 6 = `offset`: 같은 쪽만 되풀이, 7–40번을 얻을 길 없음 | 넷 모두 9쪽, 40행이 한 번씩, `cut` 없음, 가장 긴 쪽 1,048,064자. 큰 행은 한 쪽에 하나씩, 글을 87,271–95,230자로 줄임, `truncated.cells` 6·11, 값 오류 0 |
| 같은 표, 기본 `maxCellChars`(4,000) | 1쪽 40행 | 바이트까지 같음 |
| `runReadOnlySql`(쪽 없음) 7·20·30번 행 하나, `runScript` | 0행, `hasMore` true, `truncated.bytes`: 행을 돌려줄 길 없음 | 1행, 글을 줄이고 `note`, 1,048,065–1,048,323자(결과 집합 목록을 더한 크기, 1 MB 안이라 실행기가 자르지 않음) |
| `chr_652_b`: 큰 행에 읽을 때 잘린 이진 값(100바이트) | — | 이진 값의 미리 보기는 그대로, 잘린 값 12개(글 11 + 이진 1)를 한 번씩 셈 |
| MariaDB 3행: 표에는 들어가고 경고 메시지를 더한 쪽에서 넘치는 행 | 0행, `nextOffset` 0 = `offset` | 3쪽, 3행이 한 번씩, 쪽마다 글 10개를 99,929·99,930자로 줄임 |
| PostgreSQL 3행, 2번 행에 수 25만 개의 배열(글이 아님) | 2번 행에서 0행, `nextOffset` 1 = `offset` | 3쪽, `nextOffset`이 앞으로 감. 2번 행: 행 객체는 배열의 앞 165,360개(`cut`에 적음), 행 배열은 행을 뺌(`cut` "rows: first 0 of 1 items kept") |
| 쿼리 창 1,100,000자(`<`), `maxChars` 2,000,000 | 실행기가 `text`를 1,036,008자로 자름, 안내는 "first 1048576 of 1100000" | 1,037,470자, 안내 "first 1037470 of 1100000 … does not fit", `cut` 없음, 결과 1,048,064자 |
| 쿼리 창 600,000자(`"\`), `maxChars` 1,000,000 | 도구의 안내 없음, 실행기가 523,189자로 자름 | 523,871자와 안내, `cut` 없음 |
| 쿼리 창 이모지 1,200,001자, `maxChars` 2,000,000 | 실행기가 1,036,003자로 자름, 안내는 "first 1048576" | 1,037,465자(반쪽 없음)와 같은 수의 안내 |
| 쿼리 창 이모지, `maxChars` 51 | 51자, 끝이 이모지의 반쪽 | 50자, "first 50 of 4001" |

- 바이트까지 같은 결과: 한도 안의 결과 18개(결함 650·651의 성공·오류·실행기의 오류, 898,780자 결과, 1,044,954·1,044,879·1,044,324자 쪽과 표, 시험 표
  준비·확인·정리), 1 MB를 넘어 실행기가 줄인 스크립트, 1,500행 표의 쪽 넘기기 2가지(각 5쪽)와 MariaDB 메시지 쪽(2쪽)의 모든 쪽, `chr_652_t`의 큰 행 앞 쪽과
  기본 칸 한도의 쪽, MariaDB 3행 표(쪽 없음).
  쿼리 창의 150,000자(`maxChars` 기본)와 9자 글은 창 ID·제목만 다르다.

### 두 반쪽 문자를 가르지 않는 자르기 (2026-12-21, 결함 653)

모델에 가는 글을 글자 수로 자르는 곳은 모두 `AITextUtils.characterEnd`(model.ai, model.ai.tools도 씀)로 자르는 곳을 정한다. 이 함수는 model 번들의
`GeneralUtils.characterEnd`를 불러, 다른 화면과 같은 규칙을 쓴다([swing-frontend.md](swing-frontend.md) "화면 글을 자르는 곳의 두 반쪽 문자"). 자르는 곳의 앞 글자와 뒤
글자가 두 반쪽 문자(UTF-16 서로게이트 쌍, 예: 이모지)면 한 자 앞에서 자른다. 그래서 한 자 덜 남는다(`"..."`를 붙이는 곳은 그대로 붙인다).

- 쓰는 곳:
  - 칸 한도(`maxCellChars`): `AgentJson`의 글(`text`), 문자 스트림(`CLOB`·`NCLOB`·`LONGVARCHAR`·`LONGNVARCHAR`, MariaDB `MEDIUMTEXT` 등),
    `Clob` 값. 스트림과 `Clob`은 한도 뒤 한 자까지 읽어 글과 같은 규칙으로 자른다. 한도보다 큰 행 하나의 글 줄이기(`Rows.shortenValue`)도 같다.
  - 목록의 글: `runScript` 항목의 문장 300자, `getEditorHistory`의 문장(칸 한도), SQL Server 에이전트 작업의 명령·기록 메시지·설명
    (`AgentJobTools`), 진단 후처리(`DiagnosticPostProcessor`: 막는 세션의 마지막 문장 300자, 기다리는 세션의 문장 200자, 교착 상태 XML 4,000자,
    프레임 문장 1,000자, 입력 버퍼 2,000자, Oracle 교착 그래프 12,000자, InnoDB 교착 상태 절 20,000자), 원시 백업 도구의 출력 줄 400자
    (`NativeBackupTools`), 열 형식에 맞지 않는 값을 넣은 오류 글의 앞 100자(`AgentValues`).
  - 이미 반쪽을 피하던 자르기도 같은 함수를 쓴다(동작은 같다): 실행기의 자르기(`AIToolExecutor.cutText`), 기록 줄이기의 미리 보기
    (`AIAgentChat.previewEnd`), `getQueryWindowText`(`EditorTools`). 각자 두던 같은 검사는 지웠다.
  - AI 도우미의 대화 기록 줄이기(`ChatTruncator`, 토큰 예산에 맞춰 메시지 앞부분을 남김).
- 원인: 이 자리들은 `substring(0, n)`으로 n자째에서 잘랐다. n자째가 쌍의 앞 반쪽이면 뒤 반쪽 없이 남았다. Gson은 반쪽을 이스케이프하지 않고 그대로
  써서 결과 글은 엄격한 JSON 검사를 지나지만 유니코드가 아니다. 요청 본문을 UTF-8로 쓰면 그 자리가 바뀌고(Java의 `String.getBytes`는 `?`로 씀), 반쪽을
  거절하는 제공자도 있다.
- 모델에 가지 않는 글(감사 기록의 인수, XLSX 칸, 오류 글)도 같은 함수로 자른다(아래 "모델에 가지 않는 글의 자르기").

### 모델에 가지 않는 글의 자르기 (2026-12-21, 결함 654)

AI 번들(model.ai, model.ai.tools)에서 모델에 가지 않는 글을 글자 수로 자르는 곳도 `AITextUtils.characterEnd`로 자르는 곳을 정한다(위와 같은
규칙: 자르는 곳이 쌍 사이면 한 자 앞에서 자른다).

- 쓰는 곳:
  - `exportData`의 XLSX 칸(`TransferTools.writeXlsx`): 32,767자. Excel의 칸 글 한도이고, Apache POI가 UTF-16 단위로 세어 더 긴 글을 거절한다.
    데이터 칸과 머리글 칸(열 이름)이 이 한도를 거친다(결함 663: 전에는 머리글 칸이 거치지 않아 32,767자를 넘는 열 이름이 내보내기를 실패시켰다).
    결과의 `cutCells`는 자른 데이터 칸 수다(늘 쓰고, CSV·JSON과 자른 칸이 없는 XLSX는 0). 자른 데이터 칸이 있으면 첫 칸의 데이터 행 번호(`firstCutRow`,
    머리글 다음 행이 1)와 열 이름(`firstCutColumn`, 100자까지 쓰고 더 길면 잘라 "…"를 붙임)을, 자른 머리글 칸이 있으면 그 수(`cutHeaderCells`)를 더한다. 어느 쪽이든 자른 칸이 있으면 모델이
    사용자에게 전할 `note`("... cut to that length: 1 data cell(s) (first: row 2, column txt), 1 header cell(s). Tell the user; CSV or JSON keeps the whole
    text.")를 더한다(결함 659·663). `truncated`는 행 수 한도만 뜻한다. CSV·JSON은 값을 자르지 않는다. 내보내기 마법사의 XLSX도 같은 한도로 자르고 알림으로 알린다([swing-data-transfer.md](swing-data-transfer.md) "엑셀 칸 한도").
  - 감사 기록의 인수(`AIToolAuditLog.maskSecrets`): 2,000자 + `... (N chars)`. 확인 요청의 인수도 같은 함수를 거친다.
  - 오류 글: ChatGPT 계정 로그인 요청의 오류 본문 1,000자(`OpenAIAccountAuthenticator`), JSON이 아닌 도구 호출 인수 200자
    (`ChatCompletionsClient`), JSON이 아닌 HTTP 오류 본문 300자(`AIHttpUtils`). 뒤 둘은 `deps/`의 `CommonUtils.truncateString` 대신 부르는 곳에서
    자른다.
  - 날짜 열에 넣을 값의 앞 10자(`AgentValues`, `insertRows`·`updateRows`·`importCsv` 등). 해석하지 못하면 그 부분이 오류 글에 들어가 모델에 간다.
- 원인과 결과: 이 자리들도 `substring(0, n)`으로 잘랐다.
  - XLSX: 남은 반쪽을 POI가 파일을 UTF-8로 쓰면서 `?`로 바꿨다. 사용자가 받는 파일의 값이 원래 값에 없던 `?`로 끝났다.
  - 감사 기록: 기록 줄은 `Files.writeString(..., UTF_8)`로 쓰는데, 반쪽이 있으면 `UnmappableCharacterException`으로 실패해 그 호출의 기록이 통째로
    빠졌다(로그에 경고만 남음). 날짜 값의 오류 글에 반쪽이 남은 호출도 `error` 때문에 같은 이유로 기록이 빠졌다.
  - 오류 글: 끝이 반쪽이었다.
- AI 도우미의 대화 제목(`AIChatConversation`, `StringUtils.truncateToSpace`)은 빈칸 앞에서 자르므로 쌍을 가르지 않는다. Agent 화면의 대화 제목은
  아래 "화면에서 자르는 글".

#### 확인 (결함 654, 2026-12-21)

결함 653과 같은 방법(빌드한 앱 안의 시험 코드, 사설 작업 공간·설정·데이터 폴더, AI 제공자 없음)으로 고치기 전(`origin/command` cba92f531e)과 고친 뒤
빌드에서 같은 호출을 보냈다. 도구는 `AIToolExecutor.execute`(클라이언트 CHAT)로 SQLite 파일(시험 표 `chr_654_d`, 끝에 지움)에 불렀고, 엔진의 오류 글과
`maskSecrets`, 날짜 값 묶기는 빌드한 번들의 메서드를 직접 불렀다. 쌍은 U+1F600이다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `exportData` XLSX, `a` 32,766자 + 쌍(32,767자째가 쌍 사이), 파일을 POI로 다시 읽음 | 칸 32,767자, 끝이 `?` | 칸 32,766자, `a`만 |
| 같은 파일의 다른 칸: `a` 32,765자 + 쌍, `short` + 쌍, `a` 40,000자 | 32,767자(끝이 이모지), 8자, 32,767자 | 같음 |
| `runReadOnlySql`, 2,016자 문장(2,000자째가 쌍 사이)의 감사 기록 | 기록 없음, 로그에 "Can't write the AI tool audit log" | 기록 있음, 인수 2,015자 |
| 같은 호출, 쌍이 자르는 곳에 걸리지 않는 문장 | 기록 있음, 인수 2,016자 | 같음(결과 글은 바이트까지 같음) |
| `insertRows` 날짜 열에 `2024-01-0` + 쌍 | 오류 글에 반쪽, 감사 기록 없음 | `Text '2024-01-0' could not be parsed`, 기록 있음 |
| 로그인 오류 본문 1,000자, 도구 호출 인수 200자, HTTP 오류 본문 300자 | 끝이 반쪽 | 반쪽 없음 |
| 위 셋에서 쌍이 자르는 곳에 걸리지 않는 글, HTML `<title>`의 이모지, 짧은 본문 | 이모지 그대로 | 같음 |

- 감사 기록: 고치기 전 8번 호출에 기록 6줄, 고친 뒤 8줄이다. 그 밖의 결과(시험 표 준비·정리, 올바른 날짜 값 `insertRows`, 읽기 전용 확인)는 바이트까지
  같다.

#### 확인 (결함 659, 2026-12-21)

빌드한 앱 안의 시험 코드가 `AIToolExecutor.execute`(클라이언트 CHAT, 확인 대화상자는 허용)로 SQLite 파일의 시험 표 `chr_659_cut`(끝에 지움)을
내보냈다. AI 제공자는 부르지 않았다.

| 호출 | 결과 |
|---|---|
| XLSX, `txt`·`memo`에 32,767자를 넘는 칸 3개(1행 `txt`는 `a` 32,766자 + 쌍 + `z` 100자) | `"cutCells":3,"firstCutRow":1,"firstCutColumn":"txt"`와 `note`. 파일을 POI로 다시 읽으면 칸 32,766자·32,767자·32,767자, 반쪽 없음 |
| XLSX, 10자로 줄인 같은 표 | `"cutCells":0`, `note` 없음 |
| CSV, 같은 표 | `"cutCells":0`. 파일의 칸은 UTF-16 32,868자·32,768자·40,000자(원래 값 그대로) |

#### 확인 (결함 663, 2026-12-21)

같은 방법으로 고치기 전(`origin/command` b4c5f89b26)과 고친 뒤 빌드에서 SQLite 파일의 시험 표 `chr_663_t`(끝에 지움)를 XLSX로 내보냈다. 열 별칭은
`h` 32,766자 + U+1F600 + `h` 100자, 2행 `txt`는 `a` 32,766자 + U+1F600 + `z` 100자.

| 호출 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 긴 별칭의 열과 `txt` | `"outcome":"ERROR"`, "The maximum length of cell contents (text) is 32767 characters", 파일 없음 | `"cutCells":1,"firstCutRow":2,"firstCutColumn":"txt","cutHeaderCells":1`와 `note`. POI로 다시 읽으면 머리글 A1 32,766자, B3 32,766자, 반쪽 없음 |
| 짧은 별칭, `txt`를 10자로 줄임 | (해당 없음) | `"cutCells":0`, `cutHeaderCells`·`note` 없음 |

### 화면에서 자르는 글 (2026-12-21, 결함 655)

Agent 화면(ui.swing)에서 글을 글자 수로 자르는 곳도 `AITextUtils.characterEnd`로 자르는 곳을 정한다(위와 같은 규칙: 자르는 곳이 쌍 사이면 한 자
앞에서 자른다). ui.swing은 model.ai를 이미 쓰므로 번들 의존은 그대로다.

- 쓰는 곳:
  - 대화 제목(`AiAssistantPanel.send`): 첫 질문(또는 플레이북 이름)의 앞 48자 + `...`. 대화 기록 목록과 대화 삭제 질문에 보이고 대화 파일에 저장된다.
  - 확인 대화상자의 인수 값(`AiConfirmationDialog`): 400자 + `...`.
  - 도구 호출 카드(`AiToolCard`): 펼친 인수·결과 글 6,000자(뒤에 "나머지는 여기에 보이지 않음" 줄), 접힌 머리말 상태 줄의 오류 글 160자 + `...`.
- 원인과 결과: 이 자리들은 `substring(0, n)`으로 잘랐다. 남은 반쪽은 화면에 깨진 글자(빈 네모, `�`)로 보였다. 대화 제목은 더 컸다: 대화 파일은
  `Files.writeString(..., UTF_8)`로 쓰는데(`AIAgentChatStore.save`), 반쪽이 있으면 실패해(로그에 "Can't save the AI conversation") 그 대화가
  한 번도 저장되지 않았고 앱을 다시 열면 없었다.
- 자르지 않는 곳: 감사 기록 화면의 시각(쓴 ISO 시각의 앞 19자), Markdown 보기의 끝 줄바꿈·`|` 떼기, 쿼리 창 글의 문장 범위(파서가 준 위치)는 글자
  수로 자르지 않는다.

#### 확인 (결함 655, 2026-12-21)

고치기 전(`origin/command` cba92f531e, ui.swing은 49b9541fda와 같음)과 고친 뒤 빌드를 사설 작업 공간·설정·데이터 폴더로 띄우고, Agent 패널이 이
PC 안의 가짜 Anthropic 서버(127.0.0.1)로 보내게 했다(실제 제공자에 닿는 요청 없음). 화면은 앱의 Swing 부품을 그림으로 그려 확인했다. 쌍은 U+1F600이다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 첫 질문의 48자째가 쌍 사이(`[hello] ` + `a` 39자 + 쌍) | 제목 51자, 47자째가 반쪽, 기록 목록·삭제 질문에 깨진 글자, 대화 파일 없음 | 제목 50자(`a`로 끝남 + `...`), 파일 저장, 다시 연 뒤 기록에 있음 |
| 쌍이 46·47자째(자르는 곳 앞) | 제목 51자, 이모지 그대로 | 같음 |
| 도구 카드: 연결 이름 오류 글의 160자째가 쌍 사이, 인수 글의 6,000자째가 쌍 사이 | 상태 줄 177자·인수 글 6,034자, 각각 반쪽 하나 | 176자·6,033자, 반쪽 없음 |
| 같은 카드, 쌍이 한 자 앞(자르는 곳이 두 쌍 사이) | 177자·6,034자, 반쪽 없음 | 같음 |
| 확인 대화상자 `runSql`의 `sql` 값, 400자째가 쌍 사이(거부로 답함) | 값 403자, 반쪽 하나 | 402자, 반쪽 없음 |
| 같은 대화상자, 쌍이 398·399자째 | 403자, 이모지 그대로 | 같음 |

### 쿼리 창 기록의 크기 (2026-12-21, 결함 653)

`getEditorHistory`는 최근 항목부터 `limit`개(기본 50, 최대 10,000)까지, 결과 전체가 쓰인 그대로(따옴표·이스케이프 포함) 도구 결과 한도
(`AIToolExecutor.MAX_TOOL_RESULT_CHARS`, 1,048,064자) 안에 드는 만큼 항목을 통째로 돌려준다. 그래서 실행기가 결과를 자르지 않고, `count`는 돌려준
항목 수이며 문장은 그대로이거나 칸 한도(`maxCellChars`)에서만 잘린다.

- 재는 법: 항목 없는 결과(`count`를 `limit`의 자릿수로, `note`를 넣은 모양)를 한도에서 빼고, 항목마다 쓰인 길이와 앞의 쉼표를 더한다. 들어가지 않는 첫
  항목에서 멈춘다(항목은 최근 순으로 이어진다). 그때 `note` "Older entries did not fit in one tool result and were left out; give contains to find an
  older statement"를 넣는다.
- 원인: 크기를 재지 않았다. 3,000자 문장 1,500개 기록에 `limit` 1000이면 결과가 1 MB를 넘어 실행기가 `entries`를 280개로 줄이고 280번째 문장을
  2,216자로 잘랐는데 `count`는 1000이었다.
- 다른 목록 도구: 행을 크기로 나누는 도구(`runReadOnlySql`·`sampleRows`, 위 "한 쪽의 크기")와 `getQueryWindowText`(위 "쿼리 창 글의 크기")는 이미
  쓰인 그대로 잰다. 나머지 목록 도구는 행 수로만 나누고 칸 한도를 쓴다.

### runReadOnlySql의 행 모양 (2026-12-21, 결함 653)

`runReadOnlySql`은 `offset`이 없어도(결과 집합 전체) `rowFormat=arrays`를 따른다(`columns`에 이름과 형식, 행은 값의 배열). 전에는 쪽(`offset`)일 때만
따르고 표 전체는 늘 행 객체였다(`QueryTools.runReadOnlySql`이 `execute`에 `objects`로 늘 true를 넘김). 도구 정의는 `rowFormat`을 쪽에만 한정하지
않는다. `rowFormat`을 주지 않거나 `objects`면 전과 같다. 행 배열은 더 작아서 같은 크기 한도에 행이 더 들어간다(아래 확인의 300행 표: 254행 → 255행).

#### 확인 (결함 653, 2026-12-21)

결함 652와 같은 방법(빌드한 앱 안의 시험 코드가 `AIToolExecutor.execute`(클라이언트 CHAT)를 부름, 사설 작업 공간·설정·데이터 폴더, AI 제공자 없음)으로
고치기 전(`origin/command` b62b7a6f41)과 고친 뒤 빌드에서 같은 호출을 보냈다. SQLite 파일(시험 표 `chr_653_t`, `chr_653_e`, 끝에 지움), MariaDB 11과
PostgreSQL 17(읽기 전용 SELECT만, 개체 없음), 사설 작업 공간에 넣은 쿼리 창 기록 파일(1,501줄)이다. DB에 닿지 않는 길(작업 기록, 진단 후처리, 백업
도구 출력, `Clob`, AI 도우미의 기록 줄이기)은 빌드한 번들의 메서드를 직접 불렀다. 쌍은 U+1F600이고 자르는 곳 바로 앞에 앞 반쪽이 오게 했다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `runReadOnlySql` 칸 한도 4,000자: SQLite·PostgreSQL 글, MariaDB `MEDIUMTEXT`(문자 스트림), MariaDB 쪽(`offset`) | 값이 `a` 3,999자 + 반쪽 + `...`, UTF-8로 쓰면 바뀜 | `a` 3,999자 + `...`, 결과는 고치기 전에서 반쪽만 빠진 글 |
| `runScript` 항목의 문장 300자, `insertRows` 오류 글의 값 100자, `getEditorHistory` 문장 4,000자 | 끝이 반쪽 | 반쪽 없음(그 밖은 같은 글) |
| `AgentJson`의 `Clob`, 문자 스트림, 글(직접 부름) | 4,003자, 끝이 반쪽 + `...` | 4,002자 |
| 작업 기록 2,000자, 진단 `truncate` 12,000자, 교착 상태 XML 4,000자, 막는 세션 문장 300·200자, InnoDB 교착 절 20,000자, 백업 출력 줄 400자, `ChatTruncator` 100자 | 끝이 반쪽 | 반쪽 없음 |
| 쌍이 자르는 곳에 걸리지 않는 같은 값(`a` 3,998자 + 쌍) | 이모지 하나를 남김 | 같음 |
| `getEditorHistory` `limit` 1000, 3,000자 문장 1,500개(쓰인 항목 하나 약 3,740자) | 실행기가 줄임: 1,046,929자, `entries` 280개에 `count` 1000, 280번째 문장 2,216/3,000자, `cut` | 1,047,619자, 온전한 280개, `count` 280, `note`, `cut` 없음. 앞 279개는 같은 항목 |
| `getEditorHistory` `limit` 10,000 + `maxCellChars` 100,000 | 같은 꼴(`count` 1501) | 같은 280개와 `note` |
| `runReadOnlySql` `rowFormat=arrays`, `offset` 없음(SQLite 2행, MariaDB 1행, SQLite 300행 4,085자) | 행 객체(`rowFormat`을 주지 않은 결과와 바이트까지 같음) | `columns`에 이름·형식, 배열 행. 300행 표는 255행(행 객체는 254행), 값은 같음 |

- 바이트까지 같은 결과: `getEditorHistory` 기본(50개, 187,074자)과 `contains`, `rowFormat`을 주지 않거나 `objects`인 `runReadOnlySql`, 쪽의
  `rowFormat=arrays`, 결함 650·651의 성공·오류·실행기의 오류 결과(898,780자, 실행기가 줄인 1 MB 넘는 스크립트 2개, 이모지 글을 실행기가 줄인 스크립트),
  1,044,954·1,044,879·1,044,324자 쪽과 표, `sampleRows`, 결함 652의 쿼리 창 3가지(이모지 `maxChars` 51, 이모지 1,200,001자, `<` 1,100,000자), 한도보다
  큰 이모지 행 하나(`maxCellChars` 100,000·99,999), 기록 줄이기의 미리 보기 2가지(300자째가 쌍 사이인 것과 아닌 것), 시험 표 준비·정리.

## 도구 카탈로그

### 공통 규칙

- 모든 도구는 `com.seizia.chromite.ai.function` 확장점에 등록한다(`purpose="ALL"`: 채팅과 MCP 모두). 이름은 camelCase 함수 ID이고,
  엔진에는 `db_<ID>`(도구 상자 ID `db` + `_` + ID, `AIFunctionDescriptor.getFullId()`), MCP에는 `<ID>` 그대로 보인다.
- 연결이 필요한 도구는 `connection` 인수(데이터 소스 ID 또는 이름, 대소문자 무시)를 받는다. 채팅에서는 생략하면 채팅의 현재 연결을 쓴다.
- 매개변수 형식은 `string`, `integer`, `number`, `boolean`, `object`만 쓴다. 목록은 쉼표로 구분한 문자열이다(OpenAI가 `items` 없는 `array`를 거부한다).
- 결과는 항상 엄격한 JSON(RFC 8259) 텍스트다. NaN·무한대 수는 DB 값이든 계산한 값(계획 노드의 비용·행 수 등)이든 문자열 `"NaN"`·`"Infinity"`·
  `"-Infinity"`다(위 "도구 결과의 JSON과 오류 글"). null 값은 `null` 멤버로 남고, `'`·`<`·`>`·`&`·`=`는 이스케이프하지 않는다(오류 결과와
  트랜잭션 답을 붙인 결과도 같다, 같은 절). 표 형태 결과는 기본으로 행마다 객체(`{"열": 값}`)이고 `rowFormat="arrays"`면 `columns` + 배열 행이다.
- 실패한 호출의 `error`는 예외 사슬의 메시지를 바깥부터 ` | `로 잇는다. JVM이 만든 프로그래밍 오류의 글과 예외 클래스 이름은 넣지 않는다(같은 절).
- 결과 크기 한도(`AgentLimits`): 행 수 기본 100·최대 10,000(`limit`), 칸 하나 4,000자(`maxCellChars`), 표 하나(한 쪽이면 쪽 전체) 1 MB − 512자를
  쓰일 JSON 글 그대로 잼(위 "한 쪽의 크기"). 넘으면 잘라 내고 `truncated: {rows, cells, bytes}`와 `hasMore`, `nextOffset`을 돌려준다. 혼자 한도를 넘는
  행은 글을 줄여 돌려주고 `note`로 알린다(위 "한도보다 큰 행 하나"). 그래도 실행기 한도(1 MB)를 넘는 결과는 값을 바꾸지 않고 줄이고 `cut`에 적는다
  (위 "결과 자르기").
- 이진 값은 16진수 앞부분만, LOB는 4,000자까지 읽는다. 글을 자르는 곳은 두 반쪽 문자를 가르지 않는다(위 "두 반쪽 문자를 가르지 않는 자르기"). 비밀번호·토큰·키는 결과에 넣지 않는다(연결 정보는 `getConnectionInfo` 참고).
- 모든 도구는 `DBRProgressMonitor`로 실행되고 취소된다. MCP의 `notifications/cancelled`, 채팅의 중지 단추가 모니터를 취소한다.
- 쓰기 도구는 연결의 "읽기 전용" 설정(`DBPDataSourceContainer.isConnectionReadOnly()`)이거나 연결 종류의 쓰기 허용 시간 밖이면 실행하지 않는다(`writes="database"`인 도구만. 파일로 내보내기는 허용).
- DB 종류 표기: MS = SQL Server, PG = PostgreSQL(같은 드라이버 계열 포함), MY = MySQL/MariaDB, OR = Oracle, G = 모델 계층으로 모든 연결.
  표에 없는 DB에서 부르면 `unsupported` 오류와 함께 대신 쓸 도구(대개 `runReadOnlySql`)를 알려 준다. 2026-11-15 도구 정리로 합치거나 이름을 바꾼 도구는
  아래 표에 지금 ID로 적었다. 옛 ID와 그 행은 아래 "도구 정리"의 별칭 표(26.1.x까지 받았고 26.2.0에서 지움).
- 분류: R = READ, W = WRITE, D = DANGEROUS. "R→W"는 호출별로 바뀐다(문장이 읽기라고 증명되지 않으면 WRITE, `DROP`·`TRUNCATE`·WHERE 없는 `DELETE/UPDATE`면 DANGEROUS).
- 인수 이름(2026-11-15 통일): 행 수 상한은 `limit`, 이름 거르기는 `contains`, 아무 개체나 받는 대상은 `object`(표만이면 `table`), 결과 모양은 `rowFormat`,
  파일 형식은 `fileFormat`, 덤프 형식은 `dumpFormat`, 열 형식은 `columnType`, 백업 종류는 `backupType`, 열거값 정렬은 `sortBy`(`sampleRows`의 `orderBy`는
  SQL 조각이라 그대로). 옛 이름은 26.1.x까지 받았고 26.2.0에서 지웠다(아래 "별칭").
- 단계: 1 = 1단계 작업, 1b = 1b단계 작업(2026-11-08, 아래 "1b단계 도구"). "1 (OR 1b)"는 1단계에서 만들고 1b단계에서 그 DB를 더한 것이다.
  아직 하지 않은 것은 "미룸"으로 적고 아래 "1b단계 (미룬 것)"에 둔다.

### 연결 (`agent.connections`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `listConnections` | 연결 목록: 폴더, 드라이버, 연결 종류, 색, 운영 여부, 읽기 전용, 연결 상태 | R | `contains` | `connections[]` | G | 1 |
| `getConnectionInfo` | 연결 상세(주소 `address`: 화면과 같은 `호스트:포트`, Oracle TNS 연결은 네트워크 별칭(앱 변경 #135), DB, 사용자 이름, 종류, 드라이버, 네트워크 처리기 종류, 자동 커밋). 비밀번호·토큰·SSH 키는 없음 | R | `connection` | 객체 | G | 1 |
| `disconnect` | 연결을 끊는다(사용자 창의 열린 트랜잭션도 끊기므로 확인) | W (`writes="none"`) | `connection` | 상태 | G | 1 |
| `testConnection` | 연결해서(닫혀 있으면 엶) 왕복 시간과 서버 버전을 잰다. 26.1.0에서 `connect`를 합침(옛 ID는 26.1.x까지 별칭) | R | `connection` | `ok`, `roundTripMs`, `server` | G | 1 |
| `getCurrentDatabase` | 에이전트 문맥과 기본 문맥의 기본 DB/스키마 | R | `connection` | 객체 | G | 1 |
| `setCurrentDatabase` | 에이전트 문맥의 기본 DB/스키마를 바꾼다(사용자 화면은 그대로) | R | `connection`, `database`, `schema` | 객체 | G | 1 |
| `getServerInfo` | 제품, 버전, 에디션, 가동 시간, 호스트, 주요 사실(DB가 고를 시스템 뷰를 정할 근거) | R | `connection` | 객체 | MS PG MY OR, G(버전만) | 1 |
| `checkDiagnosticAccess` | 이 로그인으로 읽을 수 있는 시스템 뷰·권한·확장 기능. 어느 도구가 되는지/안 되는지와 이유(26.1.0 전 `probePermissions`) | R | `connection` | `checks[]`, `tools{}` | MS PG MY OR | 1 |

### 메타데이터 (`agent.metadata`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `listDatabases` | 카탈로그(DB) 목록 | R | `connection` | `databases[]` | G | 1 |
| `listSchemas` | 스키마 목록 | R | `connection`, `database`, `contains` | `schemas[]` | G | 1 |
| `listTables` | 테이블·뷰(종류, 이름 거르기) | R | `connection`, `database`, `schema`, `contains`, `types` | `tables[]` | G | 1 |
| `describeTable` | 열(형식, NULL, 기본값, 설명), 기본 키, 고유 키, 외래 키(나가는 `foreignKeys`·들어오는 `referencedBy`), 인덱스. 26.1.0에서 `listIndexes`·`listForeignKeys`를 합침(옛 ID는 26.1.x까지 별칭) | R | `connection`, `table` | 객체 | G | 1 |
| `listRoutines` | 프로시저·함수와 매개변수 | R | `connection`, `database`, `schema`, `contains` | `routines[]` | G | 1 |
| `getRoutineSource` | 프로시저·함수·트리거·뷰 원문(**줄 번호 붙음**)과 매개변수 | R | `connection`, `object` | `source`(줄 번호), `lineCount`, `parameters[]` | MS PG MY OR | 1 |
| `listTriggers` | 테이블 또는 스키마의 트리거(시점, 이벤트, 사용 여부) | R | `connection`, `table` 또는 `schema` | `triggers[]` | MS PG MY OR | 1 |
| `listSequences` | 시퀀스(현재 값, 증가, 최대) | R | `connection`, `schema` | `sequences[]` | MS PG MY(MariaDB) OR | 1 |
| `listPrincipals` | 로그인·사용자·역할과 역할 소속 | R | `connection` | `principals[]` | MS PG MY OR | 1 |
| `listGrants` | 개체 또는 주체의 권한(GRANT/DENY)(26.1.0 전 `listPermissions`) | R | `connection`, `object` 또는 `principal` | `permissions[]` | MS PG MY OR | 1 |
| `getObjectDdl` | 개체 DDL. DDL 탭이 있는 개체(표, 뷰, 시퀀스, 루틴, 트리거, 형식, 동의어, 패키지 등)는 DDL 탭과 같은 글(아래 "`getObjectDdl`") | R | `connection`, `object` | `ddl` | G | 1 |
| `getObjectDependencies` | 의존 관계 그래프(이 개체가 쓰는 것, 이 개체를 쓰는 것), 깊이 1~3 | R | `connection`, `object`, `depth` | `nodes[]`, `edges[]`, `notes[]` | MS PG MY(뷰) OR | 1 |
| `searchObjects` | 이름으로 개체 찾기(테이블, 뷰, 프로시저, 열 등) | R | `connection`, `contains`, `types` | `objects[]` | G | 1 |

#### `getObjectDdl`

- 개체 찾기: `object`(`schema.name`, MySQL/MariaDB는 `db.name`)를 SQL 이름 풀이처럼 컨테이너의 `getChild`로 먼저 찾는다(표·뷰, 드라이버에 따라 그 밖의
  개체도). 없으면 Object Explorer가 그 스키마(MySQL/MariaDB는 DB) 아래 폴더에 보이는 개체(시퀀스, 동의어, 루틴, 패키지, 형식, 인덱스, MySQL/MariaDB·Oracle의
  트리거, 이벤트)에서, 그래도 없으면 그 스키마 표들의 트리거(`DBSTable.getTriggers`, PostgreSQL·SQL Server는 트리거를 표 아래에 둔다)에서 찾는다. 드라이버별
  코드 없이 탐색기 모델(`DBNModel`)과 모델 인터페이스만 쓴다. `getChild`는 바꾸지 않는다: SQL 이름 풀이와 자동 완성(`SQLSearchUtils`)이 표를 기대하고 쓴다.
  찾지 못하면 모델에 있는 가장 가까운 컨테이너(그 스키마, 없으면 DB, 그것도 없으면 연결)를 Object Explorer의 새로 고침처럼 새로 고친 뒤 한 번 더
  찾는다(아래 "모델에서 이름 찾기"). 에이전트나 다른 연결이 방금 만든 개체, 스키마, DB의 개체도 찾기 위해서다. 전에는 모델 캐시만 새로 고쳤고
  PostgreSQL에서는 새로 고칠 컨테이너를 찾지 못했다(결함 564). 그 뒤에도 개체의 스키마만 새로 고쳐, 연결한 뒤 만든 스키마·DB의 개체는 스키마가 모델에
  없어 아무것도 새로 고치지 못하고 "not found"였다(결함 575).
- 이름이 같은 개체가 여럿이면(PostgreSQL 오버로드 함수, MySQL/MariaDB의 같은 이름 프로시저와 함수) 인수 오류로 그 이름들을 알린다. 오버로드된 루틴은 그 목록의
  이름(드라이버가 쓰는 인수 형식, PostgreSQL `g(int4)`)으로 고른다.
- 글: DDL 탭이 있는 개체(`DBPScriptObject`, 표 포함)는 DDL 탭과 같은 생성기(`SQLGeneratorDDL`, 기본 옵션)로 만들어 DDL 탭과 같은 글이다. 에이전트가
  사용자가 보는 글, 붙여 실행하는 글을 보게 하기 위해서다. 표의 글은 머리 주석(`-- <이름> definition`, 연결의 추가 DDL 정보 설정)과 표의 정의 글(MySQL/MariaDB는
  `SHOW CREATE TABLE`, Oracle은 `DBMS_METADATA`, PostgreSQL은 붙은 트리거·규칙·정책까지)이다. 옵션도 DDL 탭의 기본값이다: 전체 DDL(중첩 개체)은 꺼져
  있어 SQL Server 표의 확장 속성은 DDL 탭처럼 글에 없다. 설명(`MS_Description`)은 주석 옵션(켜짐)으로 DDL 탭처럼 글에 있다
  ([mssql-schema-ddl.md](mssql-schema-ddl.md) "설명"). DDL 탭이 없는 개체는
  객체 관리자의 CREATE(`DBStructUtils.generateObjectDDL`, 중첩 개체·주석 포함)다.
- DDL 탭과 다른 점: SQL Server DDL 탭은 글 앞에 `USE <db>` 배치와 끝의 `GO`를 둔다. 붙여 실행할 때 개체의 DB에서 돌게 하는 화면 쪽 감싸기
  (`SourceScripts.inObjectDatabase`)라 도구의 글에는 없다. 줄바꿈은 생성기 그대로(CRLF가 섞일 수 있음)이고 DDL 탭은 LF로 보인다. 외부 서버의
  비밀번호 같은 옵션 값과 본문의 문장에 적힌 비밀번호는 `***`다("저장된 비밀번호 가리기", "문장에 적힌 비밀번호 가리기").
- 전에는 개체 종류를 `DBSEntity`로 갈라 표 DDL 생성기로 보냈다. 모델의 엔터티에는 표가 아닌 것도 있어 PostgreSQL 시퀀스는
  "Can't generate DDL: table editor not found"였고 뷰·구체화된 뷰는 DDL 탭과 다른 글이었다. 이름은 `getChild`로만 찾아 루틴, 트리거, 형식, 인덱스,
  SQL Server·MariaDB·Oracle의 시퀀스, 동의어, 이벤트를 찾지 못했다(결함 564). 표는 표 DDL 생성기(`DBStructUtils.generateTableDDL`, 중첩 개체·주석
  옵션)로 따로 만들어 DDL 탭과 달랐다: 머리 주석이 없고, PostgreSQL은 붙은 트리거와 `COMMENT ON COLUMN`, MariaDB는 엔진·문자 집합·표 주석, Oracle은
  `DBMS_METADATA`의 글(저장소 절, 트리거, 주석)이 없었고, SQL Server는 열의 DEFAULT가 없었다(SQL Server 열 관리자는 DDL 원본 옵션이 있을 때만
  쓴다). MariaDB의 `DEFAULT NULL NULL`은 MariaDB가 기본값 없는 열의 기본값을 `NULL`이라는 글로 알려 주어 표 관리자가 `DEFAULT NULL` 뒤에 널 허용
  `NULL`을 붙인 것이다. 중복이지만 MariaDB에서 실행되고 같은 열이 된다(결함 571).

#### 모델에서 이름 찾기

목록·구조 도구(`listTables`, `describeTable`, `listRoutines`, `searchObjects`, `sampleRows` 등)는 이름을 드라이버 메타데이터로 매번 읽어 방금 만든
것도 보인다. 아래 이름은 앱의 개체 모델(Object Explorer가 보이는 캐시)에서 찾는다. 모델은 목록을 처음 읽은 뒤 새로 고치기 전까지 그대로라, 연결한 뒤
에이전트나 다른 연결이 만든 DB·스키마·개체가 없다.

| 이름 | 쓰는 곳 |
|---|---|
| `getObjectDdl`의 `object` | `MetadataTools.objectDdl` |
| 모든 도구의 `database` 인수(`setCurrentDatabase` 포함) | 에이전트 문맥이 쓸 DB를 찾는 `AgentSql.findDatabase` |
| `setCurrentDatabase`의 `schema`, 라이브러리 쿼리의 `@schema` | 에이전트 문맥의 스키마를 바꾸는 `AgentSql.applyPlace`(바꾸기는 모델에서 이름으로 찾고, 없으면 거절한다) |
| PostgreSQL·MySQL/MariaDB 백업·복원의 `database`, `schemas`, `tables` | `NativeBackupTools` |

- 찾지 못하면 이름의 경로(DB, 스키마)에서 모델에 있는 가장 가까운 컨테이너를 한 번 새로 고친 뒤 다시 찾는다(`AgentModelLookup`): 그 스키마, 없으면 그
  DB(DB를 주지 않은 스키마는 세션의 기본 DB), 그것도 없으면 연결(데이터 소스의 탐색기 노드). 더 좁은 컨테이너가 있으면 연결 전체를 새로 고치지 않는다.
  스키마도 DB도 주지 않은 이름(모델에 DB 단계가 없는 연결에서 DB만 준 이름 포함)은 세션의 기본 스키마, 없으면 기본 DB를 새로 고친다: 모델이 그런 이름을
  찾는 곳이다(`DBUtils.getObjectByPath`). 없는 이름 하나(오타)로 연결 전체(모든 DB·스키마 목록, 사용자가 펼친 트리)를 다시 읽지 않기 위해서다.
  `getObjectDdl`은 이름에 스키마가 없으면 에이전트 세션의 현재 스키마(MySQL/MariaDB는 DB)를 붙여 찾으므로 그 스키마(DB)를 새로 고친다.
  새로 고침은 Object Explorer의 Refresh와 같은 탐색기 노드의 새로 고침이라(`DBNDatabaseNode.refreshNode`) 트리에도 새 DB·스키마가 보인다.
- 새로 고침은 도구 호출 하나에 연결마다 한 번이다(`AgentTool.callFunction`이 호출의 시작과 끝을 알린다). `database` 인수로 연결을 새로 고친 호출은 그 안의
  개체를 찾지 못해도 다시 새로 고치지 않는다: 그 호출의 모델은 이미 새것이다.
- 모델에 DB 단계가 없는 연결(Oracle: 루트 아래가 스키마)은 `database` 인수로 연결을 새로 고치지 않는다. 새로 고쳐도 DB가 생기지 않는다.
- 없는 이름은 새로 고친 뒤에도 전과 같이 "not found"다. 세션(쿼리 창, 메타데이터, 에이전트)의 현재 DB·스키마는 바꾸지 않는다. 새로 고침은 서버를 다시
  읽기만 하고, PostgreSQL 연결 새로 고침도 세션을 닫지 않는다([connection-lifecycle.md](connection-lifecycle.md) "연결 새로 고침과 세션").
- PostgreSQL에서 다른 DB를 보려면 연결의 "모든 데이터베이스 보기"(`show-non-default-db`)가 켜져 있어야 한다. 꺼져 있으면 연결의 DB 하나만 모델에 있어
  새로 고쳐도 다른 DB는 "not found"다.
- 전에는 `getObjectDdl`이 개체의 스키마만 새로 고쳐, 새 스키마·새 DB의 개체를 찾지 못했다. `database` 인수의 새 DB는 "Database … not found …
  Call listDatabases."였고(`listDatabases`는 드라이버로 읽어 그 DB를 보여 주므로 다시 불러도 같았다), 새 스키마로의 `setCurrentDatabase`는 성공으로 답하고
  스키마를 바꾸지 않았다. 사용자는 Object Explorer에서 DB 노드를 새로 고쳐야 했다(결함 575).

#### 드라이버가 구현하지 않은 메타데이터 (2026-12-27, 작업 773)

- 원인: 메타데이터 도구는 드라이버의 `DatabaseMetaData`를 읽는데, "구현하지 않음"을 오류와 가르지 않았다. SQLite 드라이버의
  `getSchemas(catalog, pattern)`는 글 없는 `SQLFeatureNotSupportedException`을 던져, 스키마가 없는 DB에서 `listSchemas`가 `DBException`이라는 글만
  돌려주고 실패했다.
- 규칙(`MetadataTools.openIfSupported`): `SQLFeatureNotSupportedException`, `UnsupportedOperationException`, `AbstractMethodError`(그 메서드보다 오래된
  드라이버), 그리고 데이터 소스가 "지원하지 않음"으로 아는 오류(`JDBCUtils.isFeatureNotSupportedError`)만 "구현하지 않음"이다. 마지막 것은 일반
  `SQLException`에 자기 번호를 붙여 던지는 드라이버를 위해서다: GBase 8s는 -79700, Oracle은 17023이다. 그 밖의 오류는 도구의 오류다.
- `listRoutines`는 `getFunctions`의 오류를 모두 삼켜, 권한이나 연결의 오류도 "함수가 없음"으로 답했다(2026-12-27, 작업 777에서 고침). 삼키던 까닭은
  `getFunctions`가 없는 옛 드라이버뿐이었고, 그것은 위 규칙이 `note`의 `functions`로 알린다.
- `listSchemas`: 거르는 인수가 있는 `getSchemas`(JDBC 4)가 없으면 인수 없는 것을 읽어 여기서 거른다. 구현하지 않은 것이 곧 스키마가 없다는 뜻은 아니기
  때문이다: jTDS는 앞의 것이 없지만 스키마가 있고, SQLite는 뒤의 것이 빈 목록을 준다. 스키마가 없는 DB의 답은 빈 목록이다.
  이름을 거르지 않을 때의 패턴은 null이 아니라 `%`다: SQL Server 드라이버는 DB와 null을 함께 받으면 기본 스키마(`dbo` 등)를 빼서, 새 DB는 스키마가 없는
  것처럼 보였다. PostgreSQL, Oracle, MariaDB, MySQL은 둘의 결과가 같다.
- 드라이버가 끝내 알려 주지 않는 것은 빈 값으로 두고 결과의 `note`에 적는다(`The database driver does not report: indexes`). 모델이 "인덱스가 없다"고
  읽지 않게 하기 위해서다. `listDatabases`, `listSchemas`, `describeTable`의 기본 키·인덱스·외래 키, `listRoutines`·`searchObjects`의 프로시저와 함수가 그렇다.
  표와 열(`getTables`, `getColumns`)이 없으면 도구가 할 일이 없으므로 오류다.

#### 이름 거르기 (2026-12-27, 작업 777)

- `listSchemas`, `listTables`, `listRoutines`, `searchObjects`의 `contains`는 모든 DB에서 같은 뜻이다: 글자 그대로(`_`, `%`, `[`, `\` 포함), 대소문자는
  가리지 않고, 이름의 어디에 있든 맞는다. 판정은 한 곳(`NameFilter.matches`)이 한다.
- 전에는 드라이버의 이름 패턴(서버의 LIKE)에 맡겨 DB마다 달랐다. PostgreSQL, Oracle, MySQL의 표와 대소문자를 가리는 정렬 규칙의 SQL Server는
  대소문자를 가려, Oracle에서 `orders`로는 `ORDERS`를 찾지 못했다. `listSchemas`는 `_`, `%`를 이스케이프하지 않아 `a_b`가 `axb`에도 맞았다.
- 드라이버에 주는 패턴(`NameFilter.patterns`)은 읽는 양을 줄이기만 하고 결과는 앱이 거른다. 전부(`%`) 읽지 않는 까닭은 열이 수십만 개인 DB다.
  표 5,000개 × 열 40개에서 열을 전부 읽으면 PostgreSQL은 1.4초에 메모리 170MB를 쥐고(드라이버가 결과를 모두 올린다), MariaDB는 1.4초, MySQL은
  표 1,000개에 0.8초였다. 아래처럼 줄이면 각각 0.8초, 0.7초, 0.3초를 넘지 않고, 메모리는 맞는 열만큼만 쓴다. 패턴은 서버가 이름을 견주는 방식을 따른다.

  | 서버 | 드라이버에 주는 패턴 |
  |---|---|
  | MariaDB, 대소문자를 가리지 않는 정렬 규칙의 SQL Server, SQLite, MySQL의 열과 루틴 | 글자 그대로 하나 |
  | PostgreSQL JDBC 드라이버, Oracle, 대소문자를 가리는 정렬 규칙의 SQL Server | 카탈로그(`pg_attribute`, `ALL_TAB_COLUMNS`, `sys.all_columns` 등)에서 이름에 실제로 있는 표기(`ORDER`, `Order`)를 먼저 찾아 표기마다 하나. 없으면 드라이버를 부르지 않음 |
  | MySQL의 표 | `%`: 표 이름은 서버의 파일 시스템처럼 견주고, 드라이버가 이름만 읽어 싸다 |
  | 그 밖의 DB(MySQL 호환 서버와 다른 드라이버로 연결한 PostgreSQL 계열 포함)의 표와 루틴 | `%` |
  | 그 밖의 DB의 열 | 준 대로, 대문자, 소문자 셋 |

  - 패턴의 기호는 모두 `_`다. 드라이버마다 이스케이프와 SQL Server의 `[`를 다루는 방식이 달라서다.
  - **한계**: 그 밖의 DB에서 열을 찾을 때 대소문자를 다르게 섞은 이름(`customer`로 찾는데 `Customer`)은 빠질 수 있다. 그때는 결과의 `note`가 그
    표기로도 찾으라고 알린다. 모르는 DB(Snowflake, Db2, Hive 등)에서 모든 열을 읽으면 몇 분이 걸리거나 메모리가 모자랄 수 있어서다.
  - 표기를 찾는 PostgreSQL 쿼리는 드라이버가 읽는 카탈로그와 연산자만 쓴다. "단일 연결" 연결에서는 사용자의 트랜잭션 안에서 실행되므로, 실패하면 그
    트랜잭션이 중단되기 때문이다.
  - 표기가 여럿이면 결과는 표기 순서로 나온다. `limit`에 걸리면 앞선 표기의 이름이 남는다.
- `limit`는 맞는 이름만 센다. `hasMore`는 한도 밖에 맞는 이름이 실제로 더 있을 때만 참이다(`searchObjects`는 딱 한도만큼 있어도 참이었다).
- `listTables`와 `listRoutines`의 `schema`도 글자 그대로다. 드라이버에 패턴으로 가서 `a_b`를 주면 `axb`의 표도 나왔다.
- `searchObjects`의 루틴은 `listRoutines`와 같은 곳(`MetadataTools.readRoutines`)에서 읽는다. PostgreSQL 드라이버는 함수를 `getFunctions`로만 주는데
  `getProcedures`만 읽어 함수를 찾지 못했다. PostgreSQL의 기본 함수 약 3,000개(`pg_catalog`, `information_schema`)는 시스템 표처럼 찾지 않는다.
  매개변수만 다른 루틴(오버로드)은 한 번 나온다.

#### 루틴의 종류 (2026-12-27, 작업 780)

- `listRoutines`의 `type`(`PROCEDURE`, `FUNCTION`)은 드라이버의 `PROCEDURE_TYPE`을 따르되, 모든 행에 "함수"(2)를 주는 두 드라이버는 따로 판정한다.
  전에는 두 DB의 프로시저가 모두 `FUNCTION`이었다.
  - PostgreSQL: 서버 11부터 드라이버의 `getProcedures`는 프로시저만, `getFunctions`는 함수만 준다. 그래서 목록이 종류를 정한다. 11 전에는 프로시저가 없다.
  - SQL Server: 두 호출이 같은 목록을 주므로 `getFunctions`는 부르지 않고, 함수의 이름을 `sys.all_objects`에서 읽는다. 드라이버가 이름 뒤에 붙이는
    번호(`;0`, `;1`)는 쓰지 않는다. CLR 프로시저도 함수처럼 `;0`이다.
- 이름이 같은 함수와 프로시저(PostgreSQL, MySQL, MariaDB)는 각각 나온다. 전에는 함수 하나만 나왔다.
- 모르는 드라이버가 같은 루틴을 두 목록에 주면 함수다.
- `searchObjects`의 루틴은 종류를 가르지 않고 `ROUTINE`이다.

### 쿼리 (`agent.query`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `runReadOnlySql` | 모델이 쓴 읽기 전용 문장 하나(SELECT, 시스템 뷰, `SHOW`, 읽기 전용 `DBCC`·시스템 프로시저). 결과 집합 여러 개와 서버 메시지, `offset`을 주면 한 페이지(`hasMore`, `nextOffset`). `rowFormat`은 둘 다에 적용(위 "runReadOnlySql의 행 모양"). 26.1.0에서 `runSelect`를 합침(옛 ID는 26.1.x까지 별칭) | R | `connection`, `sql`, `database`, `limit`, `offset`, `rowFormat`, `maxCellChars` | `results[]`, `messages[]` 또는 한 페이지 | G | 1 |
| `runSql` | 아무 문장 하나 실행(갱신 수 또는 결과). 연결의 커밋 방식 그대로: 수동 커밋 연결이면 트랜잭션을 열어 둔 채 `transactionOpen: true`를 알린다 | W (R→W/D) | `connection`, `sql`, `expectedRows`(위 "데이터 변경") | `updateCounts` 또는 표, 예상과 다르면 `rowsNote`, `transactionOpen`, 세션을 옮겼으면 `sessionNote`. 실패는 아래 "배치의 부분 실패" | G | 1 |
| `runScript` | 스크립트(여러 문장, 드라이버의 구분자 규칙. 쿼리 창과 같은 단위: SQL Server `GO` 배치는 한 번에, 2026-11-12). 커밋 방식은 `runSql`과 같다 | W (W/D) | `connection`, `script`, `stopOnError` | 문장별 결과, `transactionOpen`, 세션을 옮겼으면 `sessionNote`. 실패한 문장이 있으면 오류(아래 "배치의 부분 실패") | G | 1 |
| `getTransactionStatus` | 에이전트 문맥의 열린 트랜잭션(DB에 직접 확인: 쿼리 창과 같은 방언 질의 `JDBCTransactionProbe`, [idle-transactions.md](idle-transactions.md) "트랜잭션 상태")과 이 연결의 쿼리 창 트랜잭션(`otherOpenTransactions`, DB에 확인할 수 없는 것은 `otherUnverifiedTransactions`) | R | `connection` | 객체 | MS PG MY OR, G | 1 |
| `commitTransaction` | 에이전트의 열린 트랜잭션 커밋. **자동 실행 설정과 상관없이 늘 확인** | W | `connection` | 결과 | G | 1 |
| `rollbackTransaction` | 에이전트의 열린 트랜잭션 롤백. 늘 확인. 운영 연결에서도 에이전트가 자기 일을 되돌릴 수 있어야 하므로 분류는 READ(막히지 않음)이고, 되돌릴 것이 있으면 트랜잭션 안전 규칙이 늘 묻는다 | R | `connection` | 결과 | G | 1 |
| `cancelQuery` | 에이전트가 실행 중인 문장을 취소하고 실행 중인 스크립트를 끝냄(위 "취소된 스크립트") | R | `connection` | 취소한 수 | G | 1 |
| `explainQuery` | 예상 실행 계획을 **구조화 JSON**으로(연산자, 비용, 예상 행, 경고, 누락 인덱스, 매개변수 컴파일 값). MariaDB·MySQL이 읽기 전용 트랜잭션에서 계획하지 않는 문장(데이터 변경 등)은 WRITE로 묻고 롤백되는 트랜잭션에서 계획(위 "MariaDB·MySQL 데이터 변경의 예상 계획"). 그 밖의 DB는 계획기가 에이전트 세션의 롤백되는 트랜잭션에서 계획하고, 읽기라고 증명되지 않은 문장은 WRITE로 물음(위 "드라이버 계획기의 예상 계획") | R (MY·G: R→W) | `connection`, `sql`, `database` | `plan` | MS PG MY OR, G(계획기) | 1 |
| `getActualPlan` | 실제 실행 계획과 실행 통계(실제 행, 반복, 시간, 논리 읽기·버퍼, SET STATISTICS IO/TIME, EXPLAIN ANALYZE BUFFERS, OR: `GATHER_PLAN_STATISTICS` + `DISPLAY_CURSOR('ALLSTATS LAST')`) | R→W | `connection`, `sql`, `database` | `plan`, `runtime` | MS PG MY OR | 1 (OR 1b) |
| `comparePlans` | 두 쿼리(또는 같은 쿼리의 인덱스 전후)의 계획 비교: 비용, 연산자 바뀜(스캔→탐색), 행 추정. `actual=false`에서 두 문장 가운데 하나라도 `explainQuery`처럼 WRITE로 묻는 문장이면 호출이 WRITE(질문 하나) | R (MY·G: R→W) | `connection`, `sqlA`, `sqlB`, `actual` | `a`, `b`, `diff` | MS PG MY OR | 1 |
| `validateSql` | 구문 검사(해석 오류 위치), 문장 분류, 서버 검사(MariaDB·MySQL이 읽기 전용 트랜잭션에서 계획하지 않는 문장은 하지 않고 `serverNote`) | R | `connection`, `sql` | `valid`, `type`, `readOnly`, `error` | G | 1 |
| `getEditorHistory` | 쿼리 창 실행 기록(Swing 기록 파일)(26.1.0 전 `getQueryHistory`). 최근 항목부터 도구 결과 한도 안에 드는 만큼 통째로(위 "쿼리 창 기록의 크기") | R | `connection`, `contains`, `limit` | `entries[]`, `count`, 다 들지 못하면 `note` | G | 1 |

### 데이터 (`agent.data`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `sampleRows` | 테이블 앞부분 행 | R | `connection`, `table`, `limit`, `where`, `orderBy`, `rowFormat` | 표 | G | 1 |
| `countRows` | 정확한 행 수(조건 선택) | R | `connection`, `table`, `where` | `count` | G | 1 |
| `profileColumns` | 열 프로필: NULL 비율, 고유 값 수, 최소·최대, 상위 값 | R | `connection`, `table`, `columns`, `topN` | 열별 객체 | G | 1 |
| `compareQueryResults` | 두 쿼리 결과 비교(키 기준 또는 다중 집합) | R | `connection`, `sqlA`, `sqlB`, `connectionB`, `keyColumns`, `limit` | `onlyInA`, `onlyInB`, `different`, 표본 | G | 1 |
| `insertRows` | 행 넣기(값은 드라이버의 값 처리기로 형식 변환) | W | `connection`, `table`, `rows`(JSON 배열 문자열) | `inserted` | G | 1 |
| `updateRows` | 키로 행 고치기 | W | `connection`, `table`, `key`, `values` | `updated` | G | 1 |
| `deleteRows` | 키로 행 지우기 | W | `connection`, `table`, `key` | `deleted` | G | 1 |

`updateRows`·`deleteRows`는 `key`가 고유 키(기본 키 또는 고유 제약) 열 전체를 덮지 않으면 거부한다. 한 번에 여러 행이 바뀌는 사고를 막기 위해서다.
덮어도 여러 행이 맞으면 거부한다(아래 "키 하나는 한 행").

### DDL (`agent.ddl`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `previewDdl` | `changeSchema` 호출의 DDL만 만든다(실행하지 않음)(26.1.0 전 `generateDdl`) | R | `operation` + 해당 인수 | `sql` | MS PG MY OR | 1 |
| `changeSchema` | 테이블·뷰·인덱스 만들기·바꾸기·지우기를 `operation`으로 고름: `createTable`(`columns`, `primaryKey`), `alterTable`(`action`, `column`, `columnType`, `nullable`, `default`, `newName`), `dropTable`, `createView`(`view`, `select`, `replace`), `dropView`, `createIndex`(`table`, `index`, `columns`, `unique`, `include`), `dropIndex`. 26.1.0에서 작업별 도구 7개를 합침(옛 ID는 26.1.x까지 별칭) | W (호출마다: 지우기 3개와 `dropColumn`은 D) | `connection`, `operation` + 해당 인수 | `operation`, `sql`, 결과 | MS PG MY OR | 1 |

`changeSchema`는 실행 전 확인 요청에 만든 DDL을 그대로 보여 준다(`AIToolPreviewProvider`). 분류는 호출마다 작업으로 정한다(`DdlTools.classify`):
`dropTable`·`dropView`·`dropIndex`와 `alterTable`의 `dropColumn`은 DANGEROUS, 나머지는 WRITE(모르는 작업과 `action`은 DANGEROUS). `dropIndex`는 26.1.0 전에, `dropColumn`은
26.6.0까지 WRITE였다(`runSql`은 모든 DROP을 DANGEROUS로 보고, 지운 열의 값은 돌아오지 않는다). 미리 보기는 READ 도구 `previewDdl`로 따로 둔다(아래 "도구 정리"). 프로시저 다시 쓰기 같은 임의 DDL은 `runSql`·`runScript`로 적용하고
확인 요청에 문장 전체가 보인다. `alterColumnType`은 호출에 없는 열의 성질을 지킨다(아래 "열 형식 바꾸기").

### 전송 (`agent.transfer`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `exportData` | 쿼리 또는 테이블을 CSV·XLSX·JSON 파일로 | W (`writes="file"`) | `connection`, `sql` 또는 `table`, `fileFormat`, `file`, `limit` | 파일 경로, 행 수, 크기, 32,767자로 자른 XLSX 데이터 칸 수와 첫 칸, 자른 머리글 칸 수 | G | 1 |
| `importCsv` | CSV를 기존 테이블에 넣기(머리글 = 열 이름, 한 트랜잭션) | W | `connection`, `file`, `table`, `delimiter`, `encoding` | 넣은 행 수 | G | 1 |
| `copyTable` | 테이블을 다른 연결(또는 같은 연결)의 테이블로 복사. 대상이 없으면 만들 수 있음(같은 DB 종류일 때 형식 그대로) | W | `connection`, `table`, `targetConnection`, `targetTable`, `createTarget`, `limit` | 복사한 행 수 | G | 1 |

- 파일 경로는 절대 경로여야 하고, 기존 파일을 덮어쓰지 않는다(`overwrite=true`일 때만).
- 다 쓰기 전에는 그 이름의 파일이 생기거나 바뀌지 않는다(2026-12-27, 작업 905). 마법사와 같은 `ExportFile`을 쓴다([swing-data-transfer.md](swing-data-transfer.md) "실패한 내보내기는 다 된 것처럼
  보이지 않음"). 그래서 `model.ai.tools`가 `data.transfer`에 의존한다.
  - 전에는 파일을 열자마자 비웠다. 5,000번째 행에서 실패하면 CSV·JSON에 앞의 행만 남았고, 행을 읽다가 취소하면 읽은 데까지를 파일로 두고 `SUCCESS`와 `"truncated": false`를 답했다.
  - 실패와 취소의 결과에 `"fileWritten": false`와 `note`가 붙는다("No file was written. The old file is unchanged."). 취소도 결과의 종류는 `ERROR`이다: `CANCELED`는 글이 "Canceled"뿐이라 파일
    이야기를 전하지 못한다. 인수가 틀린 호출(`INVALID`)은 파일을 열기 전에 끝나거나 있던 파일을 그대로 두므로 붙이지 않는다.
  - 이름을 바꿀 수 없어 있던 파일에 옮겨 쓰다가 실패하면 있던 파일을 지키지 못한다. 그때는 `note`가 그렇게 말한다(고친 시각으로 안다).
- 열 형식 매핑, 대량 적재, 진행 화면이 필요한 큰 전송은 Swing 데이터 전송 마법사(`swing-data-transfer.md`)를 쓴다. 도구는 작은~중간 크기(기본 최대 100,000행)용이다.

### 상태·관리 (`agent.health`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `listSessions` | 세션: 로그인, 호스트, 프로그램, 상태, 대기, 현재 문장 | R | `connection`, `activeOnly` | `sessions[]` | MS PG MY OR | 1 |
| `getBlockingChain` | **블로킹 사슬 트리**: 머리 블로커(세션, 로그인, 호스트, 프로그램, 트랜잭션 나이, 격리 수준, 열린 트랜잭션 수, 마지막 SQL), 대기자(대기 종류·시간·자원·SQL), 관련 잠금(개체·인덱스로 바꿈), 규칙 기반 **소견**(왜 막히는지 후보와 해결 제안) | R | `connection`, `database` | `heads[]`(트리), `locks[]`, `findings[]` | MS PG MY OR | 1 |
| `listLocks` | 잡은·기다리는 잠금, 자원을 개체·인덱스로, 세션·개체별 잠금 수(에스컬레이션 단서) | R | `connection`, `database`, `session`(글: `killSession`과 같은 형식, Oracle `sid` 또는 `sid,serial#`) | `locks[]`, `summary[]` | MS PG MY OR | 1 |
| `getDeadlocks` | 최근 교착 상태를 구조화 JSON으로(MS: system_health 교착 그래프 XML 해석, MY: InnoDB 최신 교착 상태, PG: 횟수와 로그 안내, OR: 경고 로그의 ORA-00060 항목 + 그 추적 파일의 교착 상태 그래프) | R | `connection`, `limit` | `deadlocks[]` | MS MY PG OR | 1 (OR 1b) |
| `listOpenTransactions` | 오래 열린 트랜잭션과 idle-in-transaction 세션 | R | `connection`, `minSeconds` | `transactions[]` | MS PG MY OR | 1 |
| `getLongRunningQueries` | 지금 오래 실행 중인 요청 | R | `connection`, `minSeconds` | `queries[]` | MS PG MY OR | 1 |
| `killSession` | 세션 끝내기 | D | `connection`, `session` | 결과 | MS PG MY OR | 1 |
| `getWaitStats` | 대기 통계(누적, 무해한 대기 제외) | R | `connection`, `limit` | `waits[]` | MS PG MY OR | 1 |
| `getTopQueries` | CPU·I/O·시간 상위 쿼리. `source=cache`(기본: MS `dm_exec_query_stats`, PG `pg_stat_statements`, MY performance_schema 다이제스트, OR `v$sql`) 또는 `queryStore`(MS Query Store, 최근 N시간, 26.1.0 전 `getQueryStoreTopQueries`) | R | `connection`, `source`, `sortBy`, `limit`, `database`, `hours` | `queries[]`(Query Store는 `queryStore`도) | MS PG MY OR | 1 |
| `getDatabaseSizes` | DB 크기(데이터·로그) | R | `connection` | `databases[]` | MS PG MY OR | 1 |
| `getSpaceUsage` | 파일·로그·테이블스페이스 사용량과 여유 | R | `connection`, `database` | `files[]` | MS PG MY OR | 1 |
| `getBackupHistory` | 백업 기록과 DB별 마지막 백업 나이 | R | `connection` | `databases[]`, `backups[]` | MS (PG: 아카이버 상태) | 1 |
| `getJobHistory` | 작업 실패·최근 실행(PG: pg_cron 있으면, MY: 이벤트, OR: 스케줄러). SQL Server는 26.1.0부터 `getAgentJobHistory`(26.1.x는 직접 부르는 호출을 위해 SQL Server 블록을 두었고 26.2.0에서 지움) | R | `connection`, `failedOnly` | `jobs[]` | PG MY OR | 1 |
| `getErrorLog` | 서버 오류 로그 최근 항목(MS: `sp_readerrorlog`, PG: `pg_current_logfile`+`pg_read_file`, MY: `performance_schema.error_log`, OR: `v$diag_alert_ext`) | R | `connection`, `contains`, `limit` | `entries[]` | MS PG MY OR | 1 |
| `getServerConfig` | 기본값과 다른 설정과 상식 검사(예: MAXDOP, 비용 임계값, shared_buffers, work_mem) | R | `connection` | `settings[]`, `findings[]` | MS PG MY OR | 1 |
| `backupDatabase` | 백업. SQL Server: T-SQL `BACKUP DATABASE`(`model.admin`의 `SQLServerBackupSettings`), 파일은 **DB 서버의** 경로. PostgreSQL·MySQL/MariaDB: 로컬 클라이언트 도구(pg_dump, mysqldump)로 **이 컴퓨터의 새 파일**(있는 파일을 덮어쓰지 않음, 26.1.0 전 `dumpDatabase`). 결과의 `fileLocation`이 `databaseServer` / `thisComputer` | W (`writes`는 호출마다: SQL Server `database`, PG·MY `file`) | `connection`, `database`, `file`, MS `backupType`·`copyOnly`, PG `dumpFormat`·`schemas`·`noOwner`·`noPrivileges`·`inserts`·`clean`·`create`, MY `tables`·`method`·`noData`·`routines`·`events`·`removeDefiner` | MS 메시지, PG·MY `file`, `bytes`, `durationMs`, `command`, `log[]` | MS PG MY | 1 (PG MY 1b) |
| `restoreDatabase` | 복원. SQL Server: **DB 서버의** 백업 파일에서(`SQLServerRestoreSettings`). PostgreSQL·MySQL/MariaDB: **이 컴퓨터의** 백업 파일을 **있는 DB**로(pg_restore, 일반 SQL 스크립트는 psql, mysql; PG 형식은 파일에서 알아냄, 26.1.0 전 `restoreDump`). 결과의 `fileLocation` | D | `connection`, `database`, `file`, MS `replace`, PG `dumpFormat`·`clean`·`noOwner`·`stopOnError`, MY `disableForeignKeyChecks` | 메시지 또는 `durationMs`, `command`, `log[]`, `note` | MS PG MY | 1 (PG MY 1b) |
| `listAgentJobs` | SQL Server Agent 서비스 상태와 작업 목록(사용 여부, 실행 중·현재 단계, 마지막 결과·시각, 다음 실행, 범주, 소유자) | R | `connection`, `contains` | `agent`, `jobs[]` | MS | 1b |
| `getAgentJob` | 작업 하나의 정의: 단계(하위 시스템, DB, 명령, 성공·실패 동작, 재시도)와 일정(설명, 시작 시각, 다음 실행) | R | `connection`, `job` | 객체, `steps[]`, `schedules[]` | MS | 1b |
| `getAgentJobHistory` | 실행 기록(최신 순): 실행 결과(단계 0)와 그 실행의 단계별 상태·시간·재시도·서버 메시지. 작업 하나 또는 전체. SQL Server의 작업 실패 목록도 이것(`failedOnly=true`) | R | `connection`, `job`, `failedOnly`, `limit` | `history[]` | MS | 1b |
| `startAgentJob` | 작업 시작(`sp_start_job`, 단계 지정 가능). 비동기 | W | `connection`, `job`, `step` | `statement`, `messages[]` | MS | 1b |
| `stopAgentJob` | 실행 중인 작업 중지(`sp_stop_job`) | W | `connection`, `job` | `statement`, `messages[]` | MS | 1b |
| `setAgentJobEnabled` | 작업 사용·사용 안 함(`sp_update_job @enabled`) | W | `connection`, `job`, `enabled` | `previouslyEnabled`, `enabled` | MS | 1b |

### 성능 (`agent.performance`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `getPerformanceReport` | Activity Monitor의 Performance 탭과 같은 보고: 막힌 세션, 느린 쿼리, 제안·중복·안 쓰는 인덱스, 전체 읽기. 확인마다 원천, 언제부터 센 값인지, 확인하지 못한 이유([performance-report.md](performance-report.md)) | R | `connection`, `database`(OR: 스키마), `source`(MS: `planCache`/`queryStore`), `sortBy`, `limit` | `checks[]`, `slowQueries`, `suggestedIndexes`, `duplicateIndexes`, `unusedIndexes`, `fullScans` | MS PG MY OR | 작업 899 |
| `getTableStatistics` | 행 수, 테이블·인덱스 크기, 통계 마지막 갱신, 표본 행, 갱신 후 변경 수, 데드 튜플·자동 분석 시각 | R | `connection`, `table` 또는 `schema` | `tables[]`, `statistics[]` | MS PG MY OR | 1 |
| `getIndexUsage` | 인덱스 사용 통계(탐색·스캔·조회·갱신), 잠금 에스컬레이션 시도 | R | `connection`, `table` 또는 `schema` | `indexes[]` | MS PG MY OR | 1 |
| `getMissingIndexes` | 누락 인덱스 제안(MS DMV, PG: 순차 스캔이 많은 큰 테이블, OR: 캐시된 계획에서 1만 행 넘는 테이블의 전체 스캔과 그 필터 조건) | R | `connection`, `database` | `rows[]` | MS PG OR | 1 (OR 1b, MY 미룸) |
| `getUnusedIndexes` | 쓰이지 않는·중복 인덱스(OR: 인덱스 사용 추적 `DBA_INDEX_USAGE`, 캐시된 계획에 있는지) | R | `connection`, `schema` | `unused[]`, `duplicates[]`, `overlaps[]`([index-advice.md](index-advice.md)) | MS PG MY OR | 1 (OR 1b) |
| `getIndexFragmentation` | 조각화·부풀음(MS `dm_db_index_physical_stats` LIMITED, PG pgstattuple 있으면 그것, 없으면 추정, MY `data_free`) | R | `connection`, `table` 또는 `schema` | `indexes[]` | MS PG MY | 1 |
| `getRoutineStats` | 루틴의 실행 통계와 **문장별 통계**(MS: 문장 오프셋 → 줄 번호, PG: `pg_stat_user_functions` + `pg_stat_statements`, MY: performance_schema 프로그램 요약, OR: `V$SQL`의 `PROGRAM_ID`·`PROGRAM_LINE#`) | R | `connection`, `object` | `routine`, `statements[]` | MS PG MY OR | 1 (OR 1b) |
| `getCachedPlans` | 루틴·쿼리 텍스트의 캐시된 계획을 문장별 구조화 JSON으로(MS) | R | `connection`, `object` 또는 `contains`, `limit` | `plans[]` | MS | 1 (PG는 계획 캐시가 없어 `explainQuery`로 대신) |
| `getQueryStoreRegressions` | 최근 창의 평균 시간이 앞 창보다 나빠진 쿼리, 두 창의 계획 ID와 `plan_changed` | R | `connection`, `database`, `recentMinutes`, `historyMinutes`, `minExecutions`, `limit` | `queryStore`, `regressions[]` | MS | 1b |
| `getQueryStoreForcedPlans` | 강제된 계획(수동·자동 조정), 강제 실패 수와 마지막 실패 이유. 읽기만 | R | `connection`, `database` | `queryStore`, `forcedPlans[]` | MS | 1b |
| `whatIfIndex` | 가상 인덱스(PG hypopg)를 만든 전후의 예상 계획과 비교. hypopg가 그 DB에 없으면 `available: false`와 이유 | R | `connection`, `database`, `sql`, `index` | `before`, `after`, `diff`, `indexUsed` | PG | 1b |

### Query Library (`agent.library`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `listLibraryQueries` | 라이브러리 쿼리 목록(루트, 폴더, 이름, 설명, 대상, 매개변수, 기준값 유무) | R | `folder`, `contains` | `queries[]` | — | 1 |
| `getLibraryQuery` | 쿼리 하나: SQL, 매개변수 정의, 기준값 | R | `id` 또는 `path` | 객체 | — | 1 |
| `runLibraryQuery` | 매개변수를 묶어 실행하고 기준값으로 판정 | R→W | `id`, `connection`, `parameters`(JSON) | 표, `evaluation` | G | 1 |
| `runMonitoringChecks` | 폴더(또는 이름 포함)의 쿼리를 모두 실행해 기준값으로 판정, 요약 | R | `folder`, `connection` | `checks[]`, `summary` | G | 1 |

### 편집기 연결 (`agent.editor`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `openInEditor` | SQL 텍스트를 새 쿼리 창에 연다(실행하지 않음). 화면 쪽 `AIEditorBridge`가 없으면 오류 | R | `connection`, `sql`, `title` | 결과 | — | 1 (Swing 구현은 2단계) |
| `listQueryWindows` | 열린 쿼리 창 목록: ID(`w1`…), 제목(파일 이름), 연결, DB/스키마, 저장 파일, 저장 안 됨, 활성 창, 실행 중, 길이, 커서·선택 | R | — | `windows[]` | — | 2026-11-08 |
| `getQueryWindowText` | 쿼리 창(기본: 활성 창)의 글: 전체, 선택, 커서의 문장(연결 방언의 파서, 연결이 없으면 전체)과 위치 | R | `window`, `part`(all/selection/statement), `maxChars`(기본 100,000) | `text`, `start`, `end` | — | 2026-11-08 |
| `editQueryWindow` | 쿼리 창의 글 고치기: 커서에 넣기, 선택 바꾸기, 전체 바꾸기. 실행·저장하지 않고 Ctrl+Z 한 번으로 되돌림. 확인 미리 보기는 바뀌는 글의 줄 차이 | W (`writes="none"`) | `window`, `mode`(insert/replaceSelection/replaceAll), `text` | 바뀐 범위 | — | 2026-11-08 |

### 에이전트 (`agent.meta`)

| ID | 목적 | 분류 | 주요 매개변수 | 결과 | DB | 단계 |
|---|---|---|---|---|---|---|
| `getAgentToolPolicy` | 이 연결에서 각 도구의 실제 권한(AUTO/CONFIRM/BLOCKED/READ_ONLY)과 이유. 권한이 다른 쓰기·위험 호출은 도구마다 `calls`에 따로(아래 "보이는 권한"). 모델이 막힌 도구를 미리 알고 계획을 세우게 한다(26.1.0 전 `getToolPolicy`) | R | `connection` | `tools[]`(`calls`) | — | 1 |

기존 3개 함수(`listSchemaNames`, `listTableNames`, `getTableDetails`)는 그대로 두고 READ로 분류된다. 이들은 채팅의 데이터베이스 문맥을 읽으므로 채팅에서만 쓰고 MCP 목록에서는 뺀다(`AIToolCatalog.getTools`).

## 권한 정책

### 분류

- 정적 분류: `plugin.xml`의 `access="READ|WRITE|DANGEROUS"`. 없으면 `type`에서 정한다(INFORMATION → READ, ACTION → WRITE).
- 호출별 분류: 도구가 `AIToolAccessClassifier`를 구현하면 인수를 보고 더 높은 분류를 돌려줄 수 있다(정적 분류보다 낮아지지 않는다).
  예: `runSql`의 `SELECT`는 READ… 가 아니라 정적 WRITE 그대로다. `runSql`의 `DROP TABLE`은 DANGEROUS, `getActualPlan`의 `UPDATE`는 WRITE.
- `writes`: `database`(기본), `file`, `none`. 연결의 읽기 전용 설정은 `database`만 막는다.

### 권한 분류를 정하는 때 (2026-12-14, 앱 변경 339)

**불변식: 도구 호출은 정책이 그 호출에 정한 분류보다 높게 실행되지 않는다. 정책이 정할 때 연결이 열려 있었든 아니든 같다.**

- **왜 따로 정하나.** 모델이 쓴 SQL로 분류하는 도구(`runLibraryQuery`, `getActualPlan`, `runSql`·`runScript`)의 분류는 연결의 데이터 소스가 있어야
  온전하다. `AgentSqlClassifier`는 데이터 소스로 글을 방언의 스크립트 파서로 나누고, 방언의 토크나이저로 맨 단어를 읽고, 문장 접두어를 떼고,
  읽기·쓰기 전환과 다른 길의 읽기 전용 판단(위 "읽기 도구의 읽기·쓰기 전환", "읽기 판정과 다른 길의 판단")을 묻는다. 연결이 열리지 않았으면
  데이터 소스가 없어 이것들을 건너뛰거나 기본 방언으로 읽으므로, 같은 글이 그때는 READ이고 연결한 뒤에는 WRITE(또는 WRITE가 DANGEROUS)일 수 있다.
  도구는 실행기의 판정 뒤에 연결하고 그 데이터 소스로 실행 방식을 고르므로(`runLibraryQuery`는 읽기가 아니면 `NATIVE`, `getActualPlan`은 `ROLLBACK`,
  `runScript`는 방언으로 나눈 문장을 하나씩), 전에는 READ로 자동 실행된 호출이 묻지 않고 쓰기를 실행했다.
- **어디서 지키나.** 실행기(`AIToolExecutor`) 한 곳이다. 분류기(`AIToolAccessClassifier`)는 데이터 소스를 `AIToolCallContext.getDataSource()`로
  받고, 문맥은 연결이 열리지 않아 데이터 소스가 없었던 것을 기억한다(`isDecidedWithoutDataSource`). 실행기는 그런 호출을 정책이 실행을 허락한 뒤
  연결하고(도구가 처음 하는 일과 같음) 같은 분류기로 다시 분류한다. 분류가 올라갔으면 실행하지 않고 읽기 전용 연결 검사, 정책, 확인을 새 분류로
  다시 지난다: 묻거나, 읽기 전용 연결이면 `READ_ONLY`, 운영 연결이면 `BLOCKED`, 연결할 때 "단일 연결"이 된 연결(SQL Server MFA)의 읽기 도구면
  분류기의 거절(`INVALID`, 아래 "단일 연결 연결의 읽기 도구")이다. 같거나 낮으면 처음 판정대로 실행한다. 도구 제공자는 데이터 소스를 문맥에서 받기만 하면 되고, 도구마다 다시 판정하지 않는다.
- **연결하지 않은 연결이 하는 일.** 진짜 읽기(일반 `SELECT`, 읽는 라이브러리 쿼리)는 전처럼 묻지 않고 실행된다: 실행기가 연결하고, 다시 정한 분류도
  READ다. 읽기가 아닌 글은 연결된 연결에서와 같은 분류로 묻거나 거절된다. 질문이 이미 있었던 호출(WRITE로 물은 `runScript`)이 연결 뒤 DANGEROUS로
  올라가면 DANGEROUS로 한 번 더 묻는다. 거부·막힘·거절이면 아무것도 실행하지 않고, 연결은 열린 채 남는다(도구가 실행됐어도 열렸을 연결).
  정책이 처음부터 막거나 사용자가 거부한 호출은 연결하지 않는다.
- **분류가 데이터 소스를 묻지 않는 도구는 해당하지 않는다.** 정적 분류만 쓰는 도구, 인수 이름으로 정하는 `changeSchema`(작업과 `action`),
  드라이버로 정하는 `backupDatabase`의 `writes`는 연결 상태와 상관없이 같은 분류다. 모델이 쓴 SQL을 받는 읽기 도구(`runReadOnlySql`, `sampleRows`,
  `compareQueryResults` 등)는 정적 READ이고, 연결한 뒤 데이터 소스로 `requireReadOnly`를 해 읽기가 아니면 실행 전에 거절한다. `explainQuery`와
  `comparePlans`(actual=false)는 분류가 데이터 소스를 묻는다(MariaDB 시퀀스를 바꾸는 `SELECT`는 연결한 뒤 WRITE, 위 "MariaDB·MySQL 데이터 변경의 예상 계획").
  `getEditorHistory`·`cancelQuery`처럼 연결 인수를 쓰지만 분류가 데이터 소스를 묻지 않는 도구는 이 때문에 연결하지 않는다.

### 설정과 판정 순서

설정 파일: 작업 공간 `.metadata/chromite-ai/tool-policy.json`.

```json
{
  "defaults":    { "runSql": "CONFIRM", "@WRITE": "CONFIRM" },
  "connections": { "postgres-jdbc-…": { "insertRows": "AUTO", "@READ": "AUTO" } }
}
```

키는 도구 ID 또는 분류(`@READ`, `@WRITE`, `@DANGEROUS`), 값은 `AUTO`(자동 실행), `CONFIRM`(실행 전 확인), `BLOCKED`(막음).
`AIToolPolicy.resolve(연결, 도구, 실제 분류)`는 처음 맞는 규칙을 쓴다.

1. 연결이 읽기 전용이고 `writes="database"`인 WRITE/DANGEROUS 도구 → 실행 안 함(`READ_ONLY`). 설정으로 바꿀 수 없다.
   연결 종류의 쓰기 허용 시간 밖도 같다(아래 "운영 연결"). 회사 정책이 읽기 전용으로 만든 연결도 여기서 막힌다([company-policy.md](company-policy.md)).
2. 연결별 도구 설정 `connections[c][도구]`. 단, 그 자체는 DANGEROUS가 아닌 도구(`runSql`, `changeSchema` 등)의 규칙은 그 도구의 DANGEROUS 호출을 AUTO로
   만들지 않는다(CONFIRM으로 본다, 2026-11-15). 확인 대화상자의 "이 연결에서 항상 허용"은 WRITE 호출에서만 보이므로, 이것이 없으면 합친 `changeSchema`에서
   인덱스 만들기를 허용한 것이 테이블 지우기까지 자동으로 만들었다.
3. 연결별 분류 설정 `connections[c]["@분류"]`. 단, DANGEROUS 도구를 AUTO로 만드는 것은 2번(도구별 설정)만 할 수 있다.
4. 연결이 **운영**이면 WRITE/DANGEROUS → `BLOCKED`(이유 "production connection"). 운영 연결에서 쓰기를 허용하려면 2·3번처럼 그 연결에 직접 정해야 한다.
5. 전역 도구 설정 `defaults[도구]`(DANGEROUS를 AUTO로 둘 수 없다. AUTO면 CONFIRM으로 본다).
6. 전역 분류 설정 `defaults["@분류"]`(같은 제한).
7. 기본값: READ → AUTO, WRITE → CONFIRM, DANGEROUS → CONFIRM.

연결이 없는 도구(예: `listConnections`, `findTools`)는 5~7번만 쓴다.

**회사 정책의 상한(2026-12-26, 작업 739).** 위에서 정한 것이 회사 정책의 상한([company-policy.md](company-policy.md) "도구 권한의 상한")보다 느슨하면 상한이 이긴다. 마지막에 겹치므로 어느 규칙도 상한을 풀지 못한다. 이유는
"company policy"로 시작한다. 연결 인수 밖에서 다른 연결을 쓰는 도구(`AIToolOtherConnections`: `copyTable`, `compareQueryResults`, `runLibraryQuery`)는 그 연결의 상한도 본다.
정책 파일이 없으면 이 단계는 아무것도 하지 않는다. 이 도구들은 그 연결의 사용자 규칙도 본다(아래 "둘째 연결의 규칙").

**보이는 권한(2026-12-26, 작업 762).** 호출마다 분류하는 도구는 호출의 분류에 따라 권한이 다르다. Options의 "실제 권한" 열과 `getAgentToolPolicy`는 도구가 가질 수 있는 분류
(정적 분류부터 `AIToolAccessClassifier.highestAccess`까지)를 하나씩 `AIToolPolicy.resolve`와 읽기 전용 검사로 판정하고, 정적 분류와 다른 것을 함께 보인다. 위험한 호출이 무엇이 될지 가정하지 않는다.

| 규칙 | `runSql`(WRITE) | `getActualPlan`(READ) |
|---|---|---|
| 없음 | 실행 전 확인 | 자동 실행, 쓰기·위험한 호출: 실행 전 확인 |
| `@WRITE` AUTO | 자동 실행, 위험한 호출: 실행 전 확인 | 자동 실행, 위험한 호출: 실행 전 확인 |
| `@DANGEROUS` BLOCKED(사용자 또는 회사 정책) | 실행 전 확인, 위험한 호출: 막음 | 자동 실행, 쓰기 호출: 실행 전 확인, 위험한 호출: 막음 |
| `@WRITE` BLOCKED | 막음, 위험한 호출: 실행 전 확인 | 자동 실행, 쓰기 호출: 막음, 위험한 호출: 실행 전 확인 |
| 운영 연결, 그 연결에 규칙 없음 | 막음 | 자동 실행, 쓰기·위험한 호출: 막음 |
| 읽기 전용 연결 | 실행 안 함(읽기 전용) | 자동 실행, 쓰기·위험한 호출: 실행 안 함(읽기 전용) |

- `getAgentToolPolicy`는 같은 것을 `"calls": {"DANGEROUS": {"permission": "BLOCKED", "reason": "…"}}`로 알린다. 도구의 `permission`과 같은 분류는 적지 않는다.
- 쓰는 대상은 연결의 DB 종류로 본다(`AgentTool.getWrites`, 채팅의 도구 고르기와 같음): PostgreSQL·MySQL의 `backupDatabase`는 이 컴퓨터의 파일만 써서 읽기 전용 연결에서도 된다.
- 호출의 인수나 때를 알아야 하는 것은 보이지 않는다: 쓰기 허용 시간, 다른 연결 인수의 상한, 열린 트랜잭션의 질문.
- 표의 칸에 들어가지 않는 글은 도움말로 모두 보인다.

**늘 확인하는 도구(2026-11-12, 앱 변경 #71 g):** `commitTransaction`과 `rollbackTransaction`은 끝낼 에이전트 트랜잭션이 있으면 정책과 상관없이 트랜잭션 안전 규칙이
Commit / Roll back / Cancel을 묻는다(`AIToolTransactionGuard`). 그래서 `plugin.xml`에 `alwaysConfirmed="true"`를 적고(`AIFunctionDescriptor.isAlwaysConfirmed`),
Options의 권한 정책 표는 막히지 않는 한 실제 권한을 "늘 확인"(Always asks)으로 보인다. 전에는 `rollbackTransaction`이 "읽기 / 자동 실행", 쓰기를 자동으로 둔
`commitTransaction`이 "자동 실행"으로 보였다. 분류와 동작은 그대로다(`rollbackTransaction`은 일부러 READ). `getAgentToolPolicy` 결과에도 `alwaysConfirmed: true`가 붙는다.
다른 가드 도구(`disconnect`, `setCurrentDatabase`, `killSession`, `changeSchema`·`runSql`의 암묵적 커밋)는 열린 트랜잭션이 있을 때만 물어서 표시하지 않는다.

### 운영 연결

Chromite는 연결 종류(`DBPConnectionConfiguration.getConnectionType()`)로 운영을 표시한다. 기본 종류 Production(`DBPConnectionType.PROD`, ID `prod`)은
"SQL 실행 확인"(`confirmExecute`)이 켜져 있고 자동 커밋이 꺼져 있다. 연결 색(`getConnectionColor`)은 연결 종류 색을 덮어쓰는 표시일 뿐이라 기준으로 쓰지 않는다
(Swing `ConnectionColors.getColor`도 색이 없으면 종류 색을 쓴다).

`AIToolPolicy.isProduction(연결)` = 연결 종류 ID가 `prod`이거나, 사용자 정의 종류의 `confirmExecute`나 `typeNameBeforeWrites`가 켜져 있다.
사용자가 만든 운영용 종류도 대개 "SQL 실행 확인"을 켜므로 함께 잡는다.

**쓰기 전에 연결 이름 입력**(`typeNameBeforeWrites`, [production-protection.md](production-protection.md))이 켜진 종류의 연결에서는 규칙으로 허용한 DB 쓰기
(`writes="database"`)도 물음이 되고, 승인 대화상자가 연결 이름을 입력하게 한다(`AIToolPolicy.isConnectionNameRequired`). 매번 입력해야 하므로 "이 연결에서 항상
허용"은 보이지 않는다. 트랜잭션 질문이 도구의 쓰기를 이어 가는 것이면 Commit·Roll back도 이름을 기다린다. 커밋·롤백만 하는 도구(`alwaysConfirmed`)에는 이름을 묻지 않는다.

**쓰기 허용 시간**(`writeHours`, 같은 문서)이 있는 종류의 연결에서는 시간 밖의 쓰는 도구를 읽기 전용 연결처럼 거절한다(`AIToolExecutor.getWriteHoursRefusal`). 결과와 감사 기록의
`outcome`은 `READ_ONLY`이고, 문구가 허용 시간과 지금 시각을 모델에 알린다. 정책을 보기 전과, 승인을 기다리는 사이에 끝났을 수 있어 도구를 부르기 직전에 본다. 시간 안에서는 정책
그대로다. 이 설정만으로는 운영으로 보지 않는다. 커밋·롤백 도구는 거절하지 않는다. `getAgentToolPolicy`가 보이는 권한은 시간에 따라 바뀌지 않는다.

### 물은 것과 실행하는 것 (2026-12-26, 작업 743)

**불변식: 사용자가 허락한 것과 다른 것을 실행하지 않는다. 묻는 동안 바뀌었으면 실행하지 않고 거절한다(`INVALID`). 모델이 다시 부르면 지금 것으로 다시 묻는다.**

| 도구가 다시 읽는 것 | 전에 생긴 일 | 막는 곳 |
|---|---|---|
| 라이브러리 파일(`runLibraryQuery`) | `DELETE … id = 1`을 묻는 동안 파일이 바뀌면 바뀐 문장이 실행됐다. 기본값만 바뀌어도 같았다 | `LibraryTools.judgedItem`: 호출마다 처음 읽은 파일을 `AIToolCallContext`에 두고, 분류·미리 보기·실행에서 읽을 때마다 비교. 바뀌었거나 없으면 거절. 이 호출 중에 연결했어도 같음 |
| 실행할 때 다시 만드는 DDL·명령(`changeSchema`, `restoreDatabase`, 백업, Agent 작업), 쿼리 창의 글(`editQueryWindow`) | 묻는 동안 에이전트의 기본 스키마가 바뀌면 `DROP TABLE public.t`를 묻고 `s1.t`를 지웠다. 사용자가 그동안 창에 쓴 글을 덮어썼다 | `AIToolExecutor`: 허락받은 호출은 실행 직전에 미리 보기를 다시 만들어 보인 것과 비교. 그래서 미리 보기는 같은 상태에서 늘 같은 글이어야 한다 |

- 묻는 동안 처음 연결한 호출은 미리 보기를 비교하지 않는다. 데이터 소스가 생기면 같은 인수로도 미리 보기에 설명이 붙을 수 있다. 라이브러리 파일의 비교는 이 경우에도 한다.
- 인수의 SQL을 그대로 실행하는 도구(`runSql`, `runScript` 등)는 다시 읽는 것이 없다.
- **남는 것:** 비교한 뒤 실행하기까지의 짧은 틈은 막지 않는다. 미리 보기가 파일 이름만 보이는 도구(가져오기·복원할 파일)는 파일 내용이 바뀐 것을 모른다.

### 도구 호출의 인수 (2026-12-26, 작업 743)

모델의 도구 호출은 제공자마다 다른 모양으로 온다. `AIFunctionArguments`(`model.ai.utils`) 하나가 모두 같은 값으로 바꾼다: 글자, 불리언, 정수는 `Long`, 소수는 `Double`, null은 null,
**객체와 목록은 JSON 글자**다. 도구(`AgentArgs`)와 MCP가 받는 모양과 같다.

| 제공자 | 전에 도구가 받은 것 | 전에 생긴 일 |
|---|---|---|
| OpenAI(계정 포함), Ollama | Java의 Map·List를 글자로 바꾼 `{id=7.0, v=x, id=9}` | 대부분 거절. 값에 쉼표와 `=`가 있으면 **다른 값으로 실행**(`{"id": 7, "v": "x, id=9"}`가 id 9로 들어감) |
| Anthropic, Gemini·vLLM, Copilot | JSON 글자, 단 객체 안의 null이 빠지고 `=`·`<`가 `\u003d`처럼 바뀜 | `updateRows`로 열을 NULL로 바꿀 수 없고, `insertRows`의 null이 기본값이 되고, 미리 보기를 읽기 어려움 |
| MCP | 맞음 | |

대화 기록을 다시 보낼 때 객체 인수는 JSON 글자로 나간다(전부터 Anthropic과 같음).

### 확인

- CONFIRM이면 실행기가 `AIAgentServices.getConfirmationHandler()`의 `confirm(monitor, AIToolConfirmationRequest)`를 부른다(답: `AIToolConfirmationAnswer`). 이 호출은 작업 스레드에서
  결과가 나올 때까지 막는다(화면 쪽이 EDT로 넘겨 대화상자를 띄우고 기다린다).
- 요청에는 클라이언트(CHAT/MCP), 도구 ID·이름, 실제 분류, 연결, 비밀을 지운 인수, **미리 보기**(실행할 SQL·DDL·명령줄 전체, 또는 쿼리 창에서 바뀌는 글)와
  그 종류(`AIToolPreviewProvider.Kind`: `RUN` / `TEXT_CHANGE`, 2026-11-08), 이유가 있다. 확인 대화상자는 종류로 미리 보기 제목("실행할 내용" / "바뀌는 글")과
  첫 줄을 고른다.
- `runSql`과 문장이 하나인 `runScript`의 UPDATE·DELETE는 요청에 바뀔 행(`rowChange`, `AIToolRowChange`)이 있다(2026-12-27, 작업 767). 대화상자가 행 수, 처음 10행, 되돌리기 스크립트의
  확인란을 보인다([undo-script.md](undo-script.md) "Chromite Agent"). 스크립트를 저장했으면 결과 JSON에 `undoScript`(`saved`, `file`, `rows`)가 붙는다. 값과 스크립트의 글은 모델에 보내지 않는다.
- 처리기가 없으면(화면 없음, 헤드리스) **거부**한다(`DENIED`, "no confirmation UI"). MCP의 기본값도 같다: 실행 중인 앱의 대화상자, 없으면 거부.
- 확인 대화상자의 "이 연결에서 항상 허용"은 2단계가 `AIToolPolicy.setPermission(연결 ID, 도구 ID, AUTO)`로 구현한다.

### 데이터 변경 (2026-12-27, 작업 807)

자연어로 부탁한 데이터 변경을 모델이 정해진 순서로 하게 한다. 사용자는 바뀔 행을 보고 허용하고, 되돌리기 스크립트를 저장할 수 있다([undo-script.md](undo-script.md) "Chromite Agent").

1. 바꿀 행을 먼저 읽는다. 읽을 수 없으면 그렇다고 말한다. WHERE에는 그 행의 키를 쓴다.
2. UPDATE와 DELETE는 하나씩 따로 `runSql`로 보낸다. 문장이 여럿인 `runScript`의 질문에는 행도 확인란도 없다.
3. 예상한 행 수를 `expectedRows`로 준다.
4. 실행한 뒤 `updateCounts`를 예상과 견주고, 다르면 말한다.
5. 자동 커밋에서는 호출마다 커밋된다. 문장이 여럿인 변경은 시작하기 전에 그렇게 말한다.

- **지시문.** 채팅(핵심, 전체)과 MCP가 함께 쓰는 `AIAgentPlaybooks.INSTRUCTIONS`, 최소 묶음의 `MINIMAL_INSTRUCTIONS`, `runSql`·`runScript`·`updateRows`·`deleteRows`의 설명에 있다.
  되돌리기 스크립트를 약속하지 말라고 한다: 사용자가 정하고, 거절될 수 있으며, 규칙으로 허용한 호출에는 없다. `BEGIN`이나 `COMMIT`을 쓰라고 하지 않는다.
- **`expectedRows`.** 호출을 막지 않는다. 센 수와 다르면 질문의 줄이 경고색으로 "바뀔 행: 12개 (예상: 1개)"라고 보인다. 같거나, 세지 못했거나, 주지 않았으면 줄은 전과 같다.
  0 이상의 정수가 아니면 묻기 전에 인수 오류다.
- **결과의 `rowsNote`.** 실제로 바뀐 수가 예상과 다를 때만 `"Expected 1, changed 12"`가 붙는다. 묻지 않은 호출과 미리 세지 못한 문장에도 있다. 갱신 수가 여럿이면(트리거 등) 어느 것이
  문장의 것인지 알 수 없어 붙이지 않는다.
- `insertRows`, `updateRows`, `deleteRows`의 질문은 행을 보이지 않는다. `updateRows`와 `deleteRows`의 설명이 그렇게 말하고 `runSql`을 가리킨다.

SQLite 연결이 있는 대화의 요청에서 잰 크기. 셈법은 아래 "도구 묶음"의 "크기"와 같다.

| 묶음 | 도구 수 | 도구 정의 | 지시문 | 늘어난 양 |
|---|---|---|---|---|
| 최소 | 13 | 5,717 B → 5,876 B | 583 B → 779 B | 355 B, 약 90토큰 (8k 컨텍스트의 1.1%) |
| 핵심 | 43 | 29,006 B → 29,280 B | 719 B → 1,129 B | 684 B, 약 170토큰 |
| 전체 | 87 | 62,853 B → 63,238 B | 719 B → 1,129 B | 795 B, 약 200토큰 |

확인(여섯 DB, 가짜 AI 서버와 실제 대화상자): 예상과 같음, 많음, 적음, 0행, 예상 0, DELETE, 셀 수 없는 문장, `expectedRows` 없음, 틀린 값 셋, 규칙으로 허용한 호출.
실제 모델이 이 순서를 따르는지는 재지 않았다([agent-tool-eval.md](agent-tool-eval.md) 42, 43번).

남은 것: 문장 여럿을 한 트랜잭션으로 묶는 `runScript`의 `atomic`. 지금은 자동 커밋에서 중간 문장이 실패하면 앞의 문장이 커밋된 채 남는다.

### 트랜잭션 안전 (사용자 규칙, 2026-11-07)

어떤 기능도 열린 트랜잭션을 조용히 커밋·롤백하지 않는다. 트랜잭션 방식 바꾸기, 연결 끊기·세션 닫기, 연결·DB 바꾸기 전에 커밋 안 된 트랜잭션을 찾고
사용자에게 **Commit / Roll back / Cancel**을 묻는다. 에이전트 도구에는 이렇게 적용한다.

- **실행기가 막는다**: 도구가 `AIToolTransactionGuard`를 구현하면 실행기가 실행 전에 `findPendingTransactions`를 부른다. 하나라도 있으면
  정책이 AUTO여도 확인 처리기에 묻는다(`AIToolConfirmationRequest.pendingTransactions`). 답이 COMMIT/ROLLBACK이면 `resolvePendingTransactions`로
  처리한 뒤 실행하고, DENY(또는 이 질문에 대한 ALLOW)는 취소다. 처리기가 없으면 거부한다. 정책의 BLOCKED는 그보다 먼저 막는다.
- **답을 결과에 남긴다**(2026-11-07): 도구는 Commit이든 Roll back이든 실행되므로, 실행기가 결과 JSON에
  `transactionsBeforeCall`(`action` COMMITTED/ROLLED_BACK, `count`, `note`)을 덧붙인다. 결과가 JSON 객체가 아니면 `{"result": …}`로 감싼다.
  오류·취소 결과에도 붙인다. 이것이 없으면 롤백으로 답한 `commitTransaction`이 커밋과 같은 상태 결과("agentTransactionOpen": false)를 돌려주어
  모델은 커밋으로 알고, 채팅 카드는 "완료"만 보였다. 채팅 카드는 상태 앞에 "열린 트랜잭션 n개 롤백 → 완료"처럼 보인다(`AiToolCard`).
- **이 규칙이 걸리는 도구**:

  | 도구 | 찾는 트랜잭션 | Commit 가능 |
  |---|---|---|
  | `disconnect` | 이 연결의 모든 실행 문맥(쿼리 창은 상태 줄과 같은 규칙 `QMTransactionState.isOpen()`, 에이전트 문맥은 아래 표시) | 예 |
  | `setCurrentDatabase` | 이 연결의 에이전트 문맥 | 예 |
  | `commitTransaction`, `rollbackTransaction` | 에이전트 문맥(답이 곧 커밋·롤백 결정) | 예 |
  | `runSql`, `runScript`, `runLibraryQuery`, `changeSchema`, `createTarget`을 준 `copyTable` (MySQL/MariaDB·Oracle) | DDL과 몇 가지 문장이 열린 에이전트 트랜잭션을 암묵적으로 커밋하므로(아래 "암묵적 커밋 앞의 질문") | 예 |
  | `killSession` | 대상 서버 세션의 열린 트랜잭션(끝내면 서버가 롤백) | 아니요(Roll back / Cancel) |

- **쓰기 도구의 커밋**: 에이전트 문맥은 연결의 기본 커밋 방식(`DBPDataSourceContainer.isDefaultAutoCommit()`, 연결 종류)을 그대로 쓴다.
  - 자동 커밋 연결: 문장마다 커밋된다. 여러 행을 바꾸는 도구(`insertRows`, `importCsv`, `copyTable` 등)는 한 호출을 한 트랜잭션으로 묶어 끝에 커밋한다
    (사용자가 정한 자동 커밋과 같은 결과이고, 중간 실패 시 반만 들어가는 일을 막는다). 에이전트가 `BEGIN`으로 연 트랜잭션이 있으면 그 안에서 실행하고 열어 둔다
    (아래 "BEGIN으로 연 트랜잭션 안의 호출").
  - 수동 커밋 연결(운영 종류 기본값): DML·DDL을 실행하고 **트랜잭션을 열어 둔다**. 결과에 `transactionOpen: true`와 "commitTransaction 또는
    rollbackTransaction을 부르라"는 안내가 들어간다. 커밋은 모델이 `commitTransaction`을 부르고 사용자가 확인했을 때만 한다.
- **읽기 도구**: 에이전트 문맥에 열린 쓰기 트랜잭션이 없을 때만 읽기 전용 트랜잭션을 열고 끝에 롤백한다(쓰기가 없어 잃는 것이 없다).
  열린 트랜잭션이 있으면 그 안에서 읽고(바뀐 내용이 보인다) 그 트랜잭션은 롤백하지 않는다. PostgreSQL, MySQL, MariaDB에서는 읽기가 한 일만
  저장점까지 되돌린다(아래 "열린 트랜잭션 안의 읽기"). 그 밖의 DB에서는 읽기 보호를 분류기만 한다.
- 에이전트 문맥의 열린 트랜잭션은 쓰기 뒤에 DB에 직접 확인해(`getTransactionStatus`와 같은 쿼리) 기록한다.
  2026-11-08부터 쿼리 창과 같은 방언 질의(`JDBCTransactionProbe`, `AgentSql.isTransactionOpen`)다. 무언가를 쥐었거나(변경·잠금·스냅숏·명시적 시작·중단)
  확인할 수 없으면 열린 것이다. 자동 커밋 연결에서도 묻는다(`runSql`로 `BEGIN TRAN`을 연 경우). 예전 질의는 SQL Server `@@TRANCOUNT > 0`(수동 커밋에서는 SELECT도 1),
  MySQL `INNODB_TRX` 행 수(PROCESS 권한이 없으면 오류라 늘 열림), PostgreSQL `txid_current_if_assigned()`(테이블 잠금·중단을 모름), Oracle `SELECT … FROM dual`
  (직렬화 세션에서 트랜잭션을 시작함)이었고, 수동 커밋 문맥에서만 물었다.
- 커밋·롤백(`AgentSql.endTransaction`): 자동 커밋 문맥의 명시적 트랜잭션은 `COMMIT`/`ROLLBACK` 문장으로 끝낸다(드라이버가 `commit()`을 거절). 커밋은 DB가 아직
  트랜잭션이 있다고 답하는 동안 되풀이한다(SQL Server 중첩 `BEGIN TRAN`). 쿼리 창의 트랜잭션(`disconnect` 답)은 공용 경로 `IdleTransactionMonitor.commitOrRollback`.
- 중단된 트랜잭션의 커밋(2026-12-08, 앱 변경 287): PostgreSQL에서 오류가 트랜잭션을 중단시켰으면 `commitTransaction`(그리고 `disconnect` 답의 Commit)은
  커밋을 보내지 않고 실패한다. 모델이 받는 글: "Commit failed: Not committed: an earlier error aborted the transaction, and the database would roll it back
  instead of committing it. Nothing was sent. Only a rollback ends an aborted transaction." 트랜잭션은 열린 것으로 남고(`rollbackTransaction`으로 끝냄),
  전에는 서버가 롤백했는데 "1개 끝냄"으로 답했다. 자동 커밋 연결의 원자 호출은 끝에 중단됐으면 커밋하지 않고 다른 실패처럼 롤백한다: "Not committed: an error
  aborted the call's transaction, so none of its work was kept (rolled back)." 판단은 쿼리 창과 같은 드라이버 상태다(`JDBCTransactionProbe.isAborted`,
  [transactions.md](transactions.md) "기록과 서버가 다를 때"의 "287").

### 연결이 끊긴 호출 (2026-12-27, 작업 806)

에이전트가 보낸 문장이나 커밋의 답이 오기 전에 연결이 끊기면 서버가 그 일을 했는지 알 수 없다. 전에는 드라이버가 이미 닫은 세션에 물어
"확인할 수 없으면 열린 것"으로 기록했다. 그래서 모델은 이미 커밋된 변경을 "에이전트의 열린 트랜잭션에 있다"고 듣고, 그 세션이 풀에 남아 사용자가 다시
연결할 때까지 다음 호출이 모두 실패했다. 지금 규칙은 이렇다(`AgentSql`).

- **끊긴 세션은 버린다**: 드라이버가 세션을 닫았으면(`JDBCExecutionContext.isSessionGone`) 풀에서 빼고 닫는다(`discard`). 다음 호출은 새 세션에서 실행한다.
  실행하던 문장은 다시 보내지 않는다. "단일 연결"의 공유 세션은 사용자의 것이라 버리지 않고, 앱이 다시 연결한다.
- **끊긴 세션에는 열린 트랜잭션이 없다**: `isTransactionOpen`이 닫힌 연결에는 `false`로 답한다.
- **무엇이 남았을 수 있는지 말한다**(`describeLostSession`): 자동 커밋이면 "보낸 것의 전부나 일부가 커밋되었을 수 있다", 수동 커밋이면 "커밋하지 않은 것은 세션과 함께
  롤백된다", 열린 트랜잭션이 있었으면 "그 트랜잭션이 세션과 함께 끝났다". 호출이 자기 트랜잭션에서 실행돼 남을 것이 없으면(읽기, 측정, 원자 호출의 커밋 전) 드라이버 오류만 알린다.
- **답이 오지 않은 커밋은 실패가 아니다**: `commitTransaction`, 원자 호출의 마지막 커밋, `disconnect`의 Commit은 저장되었는지 알 수 없다고 답한다
  (`CommitUnansweredException`). 앱을 닫을 때의 확인도 같은 뜻의 화면 문구를 쓴다([transactions.md](transactions.md) "답이 오지 않은 커밋").
- **쉬는 동안 끊겼는데 열린 트랜잭션이 있었으면 다음 호출을 실행하지 않는다**: 모델은 앞의 변경이 아직 열려 있다고 알고 있으므로, 새 세션에서 이어서 실행하면 뒤의 변경만
  커밋된다. "Not run."으로 답하고 그다음 호출부터 새 세션을 쓴다. 열린 트랜잭션이 없었으면 말없이 새 세션에서 실행한다.
- **호출의 롤백이 실패한 세션도 버린다**(`rollbackOwn`): 자동 커밋으로 되돌리면 드라이버가 남은 변경을 커밋한다. 닫을 때 커밋하는 DB(Oracle)가 있어 `Connection.abort`로 끊는다.

| 경우 | 전 | 지금 |
|---|---|---|
| 자동 커밋 UPDATE의 답이 오지 않음(서버는 커밋함), MariaDB·SQL Server | `transactionOpen: true`, "not committed", 다음 호출은 "connection is closed" | `transactionOpen: false`, "may be committed", 다음 호출은 새 세션 |
| 같은 경우, PostgreSQL | "the error rolled all of them back" | 위와 같음 |
| `commitTransaction`의 답이 오지 않음 | "Commit failed: …", 상태는 계속 열림 | "it is not known whether the changes were saved", 상태는 닫힘 |
| `rollbackTransaction`의 답이 오지 않음 | "Rollback failed: …", 상태는 계속 열림 | 그 오류와 "ended with its session", 상태는 닫힘 |
| 읽기 도중 끊김 | MariaDB는 다음 읽기도 실패 | 다음 읽기는 새 세션 |

바꾸지 않은 것: 연결은 살아 있는데 오류가 난 경우의 설명("배치의 부분 실패")과 열린 트랜잭션의 판단.

#### 답 없이 끝난 문장 (2026-12-27, 작업 907)

- 문제: SQL Server의 드라이버는 취소와 시간 초과를 스스로 오류로 만들어, 서버가 끝낸 문장에도 같은 오류를 낸다([transactions.md](transactions.md) "드라이버가 만든 취소").
  자동 커밋에서 취소된 `runSql`의 결과는 오류 앞뒤의 문장만 말하고, 취소된 문장 자체가 적용되었을 수 있다는 것은 말하지 않았다. 모델이 그 문장을 다시 실행할 수 있다.
- 판단은 쿼리 창과 같다(`Runner.checkAnswer`): 서버의 답이 없는 오류(`DBExecUtils.isStatementAnswerLost`)이고, 글에서 아무것도 바꾸지 않는다는 것이 보이지 않을 때
  (`SQLUncommittedChanges.mayChange`). 트랜잭션은 쿼리 관리자가 아니라 이 호출이 아는 상태로 본다: 에이전트의 세션은 기록하지 않는다.
- 자동 커밋이고 열린 트랜잭션이 없을 때만 `transactionNote`에 "the statement that was canceled or timed out ended without the server's answer, so it may have been done and
  committed"를 넣는다. 열린 트랜잭션, 스스로 롤백한 호출, 끊긴 연결의 안내는 그대로다.
- 백업처럼 도구가 `Runner.track`으로 직접 실행하는 문장은 오류만 답한다. 적용되지 않았다고 말하지는 않는다.

#### 취소된 스크립트 (2026-12-27, 작업 910)

- 문제: `stopOnError=false`인 `runScript`의 문장을 `cancelQuery`로 멈추면 그 오류를 무시하고 다음 문장으로 갔다. 취소를 보냈는데 문장이 이미 끝났거나 취소가 문장 사이에 왔으면
  스크립트가 끝까지 가고 성공으로 답했다. 채팅 중지와 MCP 취소는 모니터를 취소하므로 다음 문장 앞에서 멈췄지만, 문장 사이에서는 아무 말 없이 성공으로 답했다.
- **취소는 무시할 오류가 아니다**: 세 방법 모두 `stopOnError`와 관계없이 스크립트를 끝낸다. `cancelQuery`는 실행 중인 스크립트에 먼저 표시하고(`AgentSql.runScript`,
  `Runner.isCanceled`) 문장을 취소한다. 순서가 반대면 문장의 오류가 표시보다 먼저 올 수 있다.
- 다른 세션이 멈춘 문장과 서버의 시간 제한은 같은 오류 코드여도 이 호출의 취소가 아니므로 전처럼 오류이고 `stopOnError=false`가 무시한다(`Runner.isEndedByCancel`).
  취소를 눌렀어도 다른 오류로 끝난 문장은 실패로 센다.
- 결과: 호출은 오류("The script was canceled at statement 2 of 3. …"), 취소된 문장의 항목에 `canceled: true`(`failed`에는 세지 않음), `canceledAt`, 실행하지 않은 문장은 `notRun`.
  취소가 문장 사이에 왔거나 문장이 취소보다 먼저 끝났으면 "after statement 1 of 3"이고 `canceledAt`은 없다. 마지막 문장까지 끝났으면 성공이다.
- `cancelQuery`의 `canceled`는 취소한 문장의 수이고, 문장 사이에서 끝낸 스크립트도 하나로 센다.

| 자동 커밋, 문장 셋, `stopOnError=false` | 전 | 지금 |
|---|---|---|
| `cancelQuery`가 둘째 문장을 멈춤 | 셋째도 실행됨, "1 of 3 statements failed" | "canceled at statement 2 of 3", 셋째는 실행 안 됨 |
| `cancelQuery`, 둘째 문장은 이미 끝남(MariaDB) | 셋째도 실행됨, 성공 | "canceled after statement 2 of 3", 셋째는 실행 안 됨 |
| `cancelQuery`가 첫 문장과 둘째 사이에 옴 | `canceled: 0`, 셋 다 실행됨, 성공 | `canceled: 1`, "canceled after statement 1 of 3" |
| 채팅 중지·MCP 취소, 둘째 문장을 멈춤 | 셋째는 실행 안 됨, "1 of 3 statements failed" | 셋째는 실행 안 됨, "canceled at statement 2 of 3" |
| 채팅 중지·MCP 취소, 문장 사이 | 둘째부터 실행 안 됨, 성공 | "canceled after statement 1 of 3" |
| 다른 세션의 취소, `statement_timeout`(PostgreSQL) | 셋째도 실행됨 | 같음 |

### BEGIN으로 연 트랜잭션 안의 호출 (2026-12-27, 작업 815)

자동 커밋 연결에서도 모델은 `runSql`로 `BEGIN`(`BEGIN TRAN`, `START TRANSACTION`)을 보내 트랜잭션을 연다. 그 상태에서 `updateRows` 같은 `ATOMIC` 호출이 오면 전에는
드라이버의 자동 커밋을 껐다. 드라이버는 열린 트랜잭션을 이어받으므로 호출 끝의 커밋이 모델의 앞 변경까지 **묻지 않고 커밋**했고, 호출이 실패하면 앞 변경까지 롤백했다.
SQLite에서는 드라이버가 트랜잭션 안에서 다시 시작하다 실패했고, 되돌리는 롤백이 앞 변경을 지웠다. 읽기 도구도 같았다. 지금 규칙은 이렇다(`AgentSql`).

- **열린 트랜잭션이 있으면 `ATOMIC` 호출은 수동 커밋에서처럼 그 안에서 실행한다**: 커밋도 롤백도 하지 않고 커밋 방식을 바꾸지 않는다. 결과는 `transactionOpen: true`다.
- **열렸는지는 호출 직전에 DB에 묻는다**(`isTransactionOpen`). 앞 호출의 기록만 믿지 않으며, 질의가 실패하면 열린 것으로 본다.
- **SQLite**는 서버에 물을 질의가 없어 `BEGIN`을 알지 못했다. 방언의 판단(`JDBCTransactionRestore.isTransactionOpen`)을 쓴다. 이제 `transactionOpen`,
  `getTransactionStatus`, `commitTransaction`, `rollbackTransaction`이 그 트랜잭션을 알고, 읽기 도구는 그 안에서 읽는다.
- **중간에 실패하면 무엇이 남았는지 말한다**(`runWithoutOwnTransaction`): 저장점을 두지 않으므로 실패 전에 바뀐 행은 트랜잭션에 남는다. `runSql`과 같은 `transactionNote`를
  붙인다("배치의 부분 실패"). 수동 커밋의 `ATOMIC` 호출은 전에 오류만 답했고 이제 같은 안내를 붙인다.

`BEGIN` 뒤 `UPDATE`(1행)를 실행한 다음의 호출. 값은 다른 연결에서 읽었다.

| 다음 호출 | 전 | 지금 |
|---|---|---|
| `insertRows`, `updateRows`, `deleteRows`, `importCsv`, `copyTable` (PostgreSQL, MariaDB, SQL Server) | `UPDATE`와 호출의 변경이 커밋됨, `rollbackTransaction`은 할 일이 없음 | 커밋되지 않음, `rollbackTransaction`이 모두 되돌림 |
| 같은 호출, 읽기 도구 (SQLite) | "cannot start a transaction within a transaction", `UPDATE`가 롤백됨 | 실행됨, 트랜잭션은 열린 채 |
| 둘째 행에서 실패하는 `insertRows` | `UPDATE`까지 롤백되고 오류만 답함 | 트랜잭션은 열린 채(PostgreSQL은 중단된 채), `transactionNote`로 알림 |
| `runSql`, `runScript`, `changeSchema`, 읽기·계획 도구 (PostgreSQL, MariaDB, SQL Server) | 트랜잭션을 건드리지 않음(MariaDB의 DDL은 먼저 물음) | 같음 |

남은 것: 트랜잭션을 물을 수 없는 그 밖의 DB는 자동 커밋의 `BEGIN`을 알지 못한다.

### 암묵적 커밋 앞의 질문 (2026-12-27, 작업 817)

MySQL·MariaDB·Oracle은 DDL을 받으면 열린 트랜잭션을 커밋한다. 전에는 `runSql`·`runScript`·`changeSchema`만 묻고, 글의 첫 글자가 `CREATE` 등 일곱 낱말인지만 보았다.
그래서 `copyTable`의 `createTarget`, DDL인 라이브러리 쿼리, 주석으로 시작하는 DDL, DDL이 아니지만 커밋하는 문장이 에이전트의 앞 변경을 묻지 않고 커밋했다. 지금 규칙은 이렇다.

- **문장을 보내는 도구는 모두 같은 검사를 쓴다**(`QueryTools.implicitCommitRisk`): `runSql`, `runScript`, `runLibraryQuery`, `changeSchema`, `copyTable`(`createTarget`).
  `copyTable`의 `CREATE TABLE`은 대상 연결(`connection`)에서 돈다. 원본 연결은 읽기만 하므로 묻지 않는다.
- **서버가 읽는 첫 낱말로 정한다**(`AgentSqlClassifier.implicitCommit`): 주석, 문장 접두어, MariaDB `SET STATEMENT … FOR`는 건너뛰고, 서버가 실행하는 주석(`/*! … */`)은 내용을 읽는다.
  글 하나에 문장이 여럿이면 문장마다 본다. MariaDB의 복합문(`BEGIN NOT ATOMIC … END`, `IF … END IF`)은 그 안의 문장도 본다(`withInnerStatements`, 2026-12-29).
- **목록이 둘이다. 합치지 않는다**(작업 1175). 방언의 답(`SQLDialect.getImplicitCommit`)은 사실로 기록된다: 쿼리 관리자가 그 앞의 문장을 열린 트랜잭션에서 잊으므로, 확실하지 않은 문장이 들어가면 열린 변경이
  보이지 않게 된다. Agent의 낱말 목록은 묻기만 하므로, 확실하지 않은 문장이 빠지면 변경이 묻지 않고 커밋된다. 그래서 방언의 목록은 좁고 Agent의 목록은 넓다. Agent는 둘 가운데 하나라도 커밋이라고 하면 묻는다.
- **커밋하는 문장**은 서버 설명서의 목록이고, 아래 표의 것은 서버에서 확인했다. 커밋하지 않는 임시 테이블 문장과 Oracle `ALTER SESSION`은 이제 묻지 않는다.
- **호출이 쓰는 세션의 트랜잭션만 묻고, 답도 그것만 끝낸다**(`AgentSql.getCallTransactionDatabases`, `endCallTransaction`, 작업 1175). 에이전트는 DB와 스키마마다 다른 세션을 쓰고 서버는 문장을 받은 세션의
  트랜잭션만 커밋한다. 다른 세션의 트랜잭션은 적지 않고 열린 채 두며, `getTransactionStatus`와 결과의 `transactionOpen`에는 그대로 보인다. `USE`로 DB를 바꾸는 스크립트도 시작한 세션에 머문다.
  호출의 `database`가 없는 DB이면 묻지 않고 바로 오류로 답한다.
- **열린 채 둔 트랜잭션의 잠금을 에이전트 자신이 기다릴 수 있다.** 다른 세션의 DDL이 그 테이블을 바꾸면 서버가 기다리고, MySQL의 `lock_wait_timeout`은 기본이 1년이다. 그래서 호출이 5초 넘게
  돌면 도구 카드가 "a의 커밋하지 않은 Agent 작업이 잠금을 쥐고 있을 수 있음"처럼 그 DB를 먼저 적고(`AgentSql.watchLock`), 실패하거나 취소한 호출의 `transactionNote`도 적는다. 서버에 잠금을 묻지는 않는다. 취소하면 기다림도 끝난다.
  MCP는 호출마다 응답 하나라 실행 중에는 보이지 않는다.
- 질문은 전과 같다. 이유 "DDL 전에 암시적으로 커밋됨"은 DDL일 때만 붙이고, 그 밖의 문장은 `disconnect`처럼 커밋하지 않은 작업만 적는다.

| DB | 커밋함(확인) | 커밋하지 않음(확인) |
|---|---|---|
| MySQL 8.4, MariaDB 11 | `CREATE`, `DROP`, `RENAME`, `TRUNCATE`, `START TRANSACTION`, `BEGIN`, `SET autocommit = 1`, `LOCK TABLES`, `ANALYZE`·`CHECK`·`OPTIMIZE`·`REPAIR TABLE`, `FLUSH TABLES`. MySQL만: `CACHE INDEX`, `LOAD INDEX` | `CREATE`·`DROP TEMPORARY TABLE`, `DROP PREPARE`, `SET autocommit = 0`, `CHECKSUM TABLE`, `UNLOCK TABLES`, `SAVEPOINT`, MariaDB `BEGIN NOT ATOMIC` |
| Oracle 26ai | `CREATE`, `ALTER TABLE`, `DROP`, `RENAME`, `TRUNCATE`, `COMMENT`, `ANALYZE`, `PURGE`, `FLASHBACK`, `NOAUDIT`, `CREATE PRIVATE TEMPORARY TABLE … ON COMMIT PRESERVE DEFINITION` | `ALTER SESSION`, 그 밖의 `CREATE PRIVATE TEMPORARY TABLE`, `LOCK TABLE`, `SET ROLE`, `EXPLAIN PLAN` |

서버 전체에 걸리는 문장(`RESET`, `INSTALL PLUGIN`, `START REPLICA`)과 권한 문장(`GRANT`, `SET PASSWORD`, `AUDIT`)은 실행하지 않고 설명서를 따랐다.

에이전트의 `UPDATE`(1행)가 열린 채의 다음 호출. 값은 다른 연결에서 읽었고, 질문에는 취소로 답했다.

| 다음 호출 | 전 | 지금 |
|---|---|---|
| `copyTable` `createTarget`, DDL인 `runLibraryQuery` | 묻지 않고 `UPDATE`가 커밋됨 | 물음, 취소하면 트랜잭션은 열린 채 |
| `runSql`·`runScript`의 주석 뒤 DDL, `START TRANSACTION`, `ANALYZE TABLE`, Oracle `COMMENT` | 묻지 않고 커밋됨 | 물음 |
| `CREATE TEMPORARY TABLE`, `ALTER SESSION` | 물음 | 묻지 않고 실행, 트랜잭션은 열린 채 |

"단일 연결" 연결의 공유 세션에서는 묻지 않고 거절한다(아래 "공유 세션의 트랜잭션을 끝내는 글").

프로시저, PL/SQL 블록, `EXECUTE`가 안에서 하는 커밋은 글로 알 수 없어 다른 질문을 쓴다(아래 "열린 트랜잭션을 커밋할 수 있는 호출").
에이전트가 자기 세션에서 보내는 다른 문장(행 쓰기, `KILL`, 계획, 메타데이터)은 커밋하지 않는다. 백업·복원과 SQL Server 작업은 에이전트의 트랜잭션이 없는 자기 세션이나 프로그램에서 돈다.

### 키 하나는 한 행 (2026-12-27, 작업 822)

`updateRows`·`deleteRows`의 키 객체 하나는 많아야 한 행을 바꾼다. 전에는 키가 기본 키나 고유 인덱스의 열을 덮는지만 보고 갱신 수를 더했다. 고유 인덱스를
덮어도 여러 행이 맞을 수 있어, 여러 행을 바꾸고 커밋한 뒤 `updated: 2`라고 답했다.

| 여러 행이 맞는 키 | 까닭 | 확인한 DB |
|---|---|---|
| 고유 인덱스의 열이 NULL | 조건은 `IS NULL`이고 고유 인덱스는 NULL을 여러 번 받는다 | PostgreSQL, SQLite |
| 부분(필터) 고유 인덱스 | 인덱스 밖의 행은 같은 값을 가질 수 있다 | PostgreSQL, SQL Server, SQLite |
| 열과 데이터 정렬이 다른 고유 인덱스 | 조건은 열의 규칙(`NOCASE`)으로, 인덱스는 자기 규칙(`BINARY`)으로 비교한다 | SQLite |
| 식이 든 고유 인덱스 `(a, lower(b))` | SQLite 드라이버는 식의 열 이름을 주지 않아 `a`만의 고유 인덱스로 보인다 | SQLite |
| 상속(`INHERITS`)한 테이블이 있는 PostgreSQL 테이블의 기본 키 | 기본 키는 테이블마다 따로이고 문장은 상속한 테이블의 행도 바꾼다 | PostgreSQL |
| `DEFERRABLE` 기본 키 | 트랜잭션이 끝날 때 검사하므로 그 안에서는 같은 키가 있을 수 있다 | PostgreSQL |
| `INTEGER`가 아닌 SQLite 기본 키의 NULL | SQLite는 그런 기본 키에 NULL을 여러 번 받는다 | SQLite |
| DB가 지키지 않는 기본 키(`DISABLE`) | 드라이버는 기본 키로 답하지만 같은 키가 들어간다 | Oracle |
| `SQL_Latin1_General_CP1_CI_AS`의 `varchar` 기본 키 | `ss`와 `ß`가 따로 들어가지만 유니코드 매개변수 `ss`에는 둘 다 맞는다 | SQL Server |

드라이버의 키 목록(`getPrimaryKeys`, `getIndexInfo`)으로는 이것을 가를 수 없다. 그래서 예외 없이 **키마다 문장 앞에서 `SELECT COUNT(*)`로 행을 세고, 둘 이상이면
그 문장을 보내지 않고 거부한다.** 기본 키로 한 행을 세는 값은 모델의 한 차례에 견주면 거의 없고, 이 도구는 바뀔 행을 사람이 보지 않는다. 갱신 수로 판단하지 않는
까닭: SQL Server는 트리거가 바꾼 행의 수를 답할 수 있다. 세는 문장도 다른 문장처럼 취소할 수 있다(`Runner.count`).

거부한 호출의 글(키의 값은 적지 않는다). 뒤에 붙는 조언은 거부할 때만 알아본다:

| 키 | 글 |
|---|---|
| 기본 키가 따로 있음 | `The key [code] (2 of 2) matches 2 rows of public.t, not one; refusing to change several rows. Use the primary key [id].` |
| PostgreSQL, 테이블 자신에는 한 행(`SELECT COUNT(*) FROM ONLY`) | `… The others are in tables that inherit from it: runSql with UPDATE ONLY leaves them out.` (지우기는 `DELETE FROM ONLY`) |
| 그 밖 | `… Add columns to the key that tell the rows apart; if none does, ask the user.` |

앞 키가 이미 바꾼 행은 다른 실패와 같다. 자동 커밋에서는 호출의 트랜잭션과 함께 롤백되고, 열린 트랜잭션에서는 남으며, 어느 쪽이든 `transactionNote`가 말한다.
도구의 거부는 실패한 문장이 아니므로 PostgreSQL의 열린 트랜잭션도 중단되지 않는다. 전에는 열린 트랜잭션에서 둘째 키가 고유 키를 덮지 않아 거부한 호출에도 "PostgreSQL
aborted it at the error"라고 적어, 커밋할 수 있는 트랜잭션을 롤백하게 했다(`PartialResultException.refusal`).

질문 창에는 문장의 꼴과 키만 있고 행 수는 없다. "한 행"이라고 말하는 곳도 없다.

남은 것: 단일 연결 설정이고 자동 커밋이면 호출은 사용자의 세션에서 문장마다 커밋된다. 둘째 키에서 거부해도 첫 키의 변경은 남고, `transactionNote`가 이미 커밋됐다고
알린다. 다른 실패도 같다.

### FLOAT 키로 찾는 행 (2026-12-28, 작업 956)

**문제.** MySQL·MariaDB는 `FLOAT`을 여섯 자리로 반올림해 내준다. 모델이 결과에서 본 키 `1234570`은 `1234567`인 행의 것일 수도 있다. `updateRows`·`deleteRows`는 그 수로 행을 찾아, 똑같이 보이는 다른 행을
고치거나 지우고 성공이라고 답했다. 키가 `0.1`인 행은 찾지 못해 `updated: 0`이었다. 표의 저장에 있던 것과 같은 원인이다([swing-grid-editing.md](swing-grid-editing.md) "FLOAT 키로 찾는 행").

**고친 것.** 키에 `FLOAT` 열이 있으면 도구가 문장 앞에서 저장된 값을 읽어 키의 값을 바꾼다(`DataTools.findStoredKey`, 표의 저장과 같은 `StoredRowKey`). 같은 세션과 트랜잭션에서 읽는다.

| 키의 값으로 보이는 행 | 답 |
|---|---|
| 하나 | 그 행을 저장된 값으로 찾아 고치거나 지운다 |
| 여럿 | 거부: `Several rows of … show the key's value in the FLOAT column f: the server rounds FLOAT to six digits in results …`. 다른 고유 키를 쓰거나, `SELECT f + 0e0`으로 정확한 값을 읽어 `runSql`로 고치라고 알린다 |
| 없음 | `updated: 0`. 문장을 보내지 않는다: 키의 수가 다른 행의 저장된 값일 수 있다 |

- 모델이 정확한 값(`1234567`)을 주면 저장된 값과 같은 행을 찾는다.
- 거부한 뒤의 트랜잭션은 다른 거부와 같다("키 하나는 한 행").
- 소수 자리를 정한 `FLOAT(M,D)`는 저장된 대로 오므로 모델이 준 값을 그대로 쓴다. 어느 열이 반올림되는지는 표의 저장과 같은 곳에서 호출마다 한 번 서버에 묻는다
  (`StoredRowKey`, 작업 966). 연결의 테이블 정보에 키의 열이 없거나 `FLOAT` 열이 정수·글자 등으로 되어 있으면(연결한 뒤 만들거나 바꾼 테이블) 한 번 새로 읽는다(`AgentModelLookup`).
- 키의 다른 열은 정수·`DECIMAL`·글자 열만 조회의 조건에 넣는다. 날짜 등의 글은 도구가 스스로 읽어 보내므로 리터럴로 쓰면 다른 값이 될 수 있다. 그런 열은 조건에서 빠져, 다른 날짜에 똑같이 보이는
  `FLOAT`이 있으면 거부한다. 다른 행을 바꾸는 일은 없다.

확인: MySQL 8.4, MariaDB 11.8에서 한 열 키, 두·세 열 키, `FLOAT(10,2)`(혼자, `FLOAT`과 함께), `FLOAT UNSIGNED`, 여러 키, 열린 트랜잭션, 연결의 정보를 읽은 뒤
`FLOAT`·`FLOAT(10,2)`·`DOUBLE` 사이에서 바꾼 열. 회귀 테스트는 실행하지 않았다.

`compareQueryResults`의 `keyColumns`는 결과에 보인 값으로 행을 짝짓는다. 키가 똑같이 보이는 행이 여럿인 경우는 아래 "결과 비교"에 적었다.

### 결과 비교 (2026-12-28, 작업 962)

**문제.** `compareQueryResults`가 다른 결과를 `equal: true`라고 답했다.

- `keyColumns`를 주면 키마다 마지막 행만 남겨 비교했다. 같은 키의 앞 행이 다르거나 없어져도 같다고 했고, 순서만 다르면 다르다고 했다.
- 칸은 2,000자까지, 행은 `limit`까지만 읽는데, 그 뒤가 다른지 모르면서 같다고 했다. 키 없이 비교할 때도 같았다.
- 이름이 대소문자만 다른 두 열(`V`와 `v`)은 한 열로 비교했다.
- 키 `1`과 `1.0`은 값으로는 같다고 하면서 키로는 다르다고 했다.

**방법.**

- 같은 키의 행은 묶음으로 비교한다. 똑같은 행끼리 하나씩 지우고, 남은 행을 차례로 짝지어 `different`로, 짝이 없는 행을 `onlyInA`·`onlyInB`로 낸다. 어느 한쪽에 행이 둘 이상인 키의 수를 `repeatedKeys`로 알린다(0이면 없음). 그런 키의 짝은 차례로
  지은 것이라 원래 같은 행이라는 뜻이 아니다. 거절하지 않는 까닭: 맞는 답에 필요한 행을 이미 읽었고, 고객이나 날짜처럼 고유하지 않은 키로 비교하는 것도 흔하다.
- **`equal`은 정해진 것만 말한다.** 다른 것을 보았으면 `false`, 모두 비교했고 같으면 `true`다. 비교하지 못한 것 때문에 알 수 없으면 `equal`을 뺀다. 보지 못한 차이를 `false`라고 하지 않는다. 도구 설명에도 `equal`이 없으면 같다고 하지 말라고 적었다.
- `notCompared`가 비교하지 못한 것을 말한다: `limit` 뒤의 행, 2,000자를 넘어 잘린 값의 수.
- 양쪽 모두 `limit`에 걸리면 한쪽에만 있는 행의 짝이 뒤에 있을 수 있다. 그래서 되풀이되지 않는 키의 다른 값만 차이로 본다. 한쪽만 걸리면 행 수가 다르므로 `false`다.
- 키도 값처럼 비교한다. `1`, `1.0`, `1E0`은 한 키이고 글자 `'1'`은 다른 키다.
- 칸 한도는 늘리지 않았다. 양쪽 10,000행이면 메모리가 GB 단위로 든다. 긴 값은 SQL에서 해시로 비교할 수 있다.

키가 고유하고 `limit`과 잘린 값이 없으면 답은 전과 글자까지 같다(양쪽 숫자 키의 모양이 다른 경우만 빼고).

**확인**(PostgreSQL 17):

| 경우 | 전 | 후 |
|---|---|---|
| 키 1이 두 행, 첫 행만 다름 | `equal: true` | `false`, `differentCount` 1 |
| 키 1이 A에 두 행, B에 한 행 | `equal: true` | `false`, `onlyInACount` 1 |
| 키 1이 두 행, 순서만 다름 | `equal: false` | `true` |
| 키 1이 A에만 두 행 | `onlyInACount` 1 | 2 |
| 2,000자 뒤가 다른 값이나 키 | `equal: true` | `equal` 없음, `notCompared` |
| 양쪽이 `limit`에 걸림, 읽은 행은 같음 | `equal: true` | `equal` 없음, `notCompared` |
| 양쪽이 `limit`에 걸림, 순서만 다름 | `equal: false` | `equal` 없음, `notCompared` |
| 읽은 행은 같고 A에만 행이 더 있음 | `equal: true` | `false`, `notCompared` |
| 열 `V`만 다르고 열 `v`는 같음 | `equal: true` | `false` |
| 키 `1.00`과 `1` | 서로 한쪽에만 있음 | 같은 키 |

모든 행이 한 키인 양쪽 10,000행은 고유한 키 10,000개와 비슷한 시간에 끝난다.

### 트리거가 있는 테이블의 행 도구 (2026-12-28, 작업 942)

**문제.** SQL Server는 트리거의 답(행 수, 결과, 오류)을 문장 자신의 행 수보다 먼저 보낸다. 행 도구는 `executeUpdate`를 썼고, 이것은 결과가 있으면 실패하고 첫 행 수에서 멈춘다.

| 트리거가 하는 일 | `insertRows`·`updateRows`·`deleteRows`, 전 | 지금 |
|---|---|---|
| `SELECT`(`SET NOCOUNT ON`이 있어도 같음) | 오류 "A result set was generated for update.". 자동 커밋은 롤백, 열린 에이전트 트랜잭션에는 첫 행의 변경이 남음 | 성공, 맞는 행 수 |
| 다른 테이블 3행을 `UPDATE`, `SELECT` | 성공, 틀린 행 수(두 행에 `inserted: 6`) | 성공, `inserted: 2` |
| `UPDATE`, `SELECT`, `THROW` | **성공(`inserted: 6`)이라고 했지만 서버가 모두 롤백함** | 트리거의 오류 |
| `UPDATE`, `SELECT`, `ROLLBACK` | 위와 같음 | 오류 "The transaction ended in the trigger…" |
| `UPDATE`, `SELECT`, `RAISERROR`(16) | 성공, 오류를 알리지 않음 | 트리거의 오류. 자동 커밋은 롤백 |

열린 에이전트 트랜잭션에서 `THROW`한 트리거는 트랜잭션까지 롤백한다. 이제 답의 `transactionNote`가 그것을 말한다.

**고친 것.** `DataTools.executeRowChange`가 답을 끝까지 읽는다. 오류는 던지고, 마지막 행 수를 문장의 행 수로 쓴다. SQL Server 드라이버에서만 이렇게 한다. 다른 DB의 트리거는 결과를 내지 않고, 끝을
알리지 않고 같은 답을 되풀이하는 드라이버가 있다. 표의 저장도 같은 방법이다([swing-grid-editing.md](swing-grid-editing.md) "행을 바꾸지 못한 저장").

**`importCsv`와 `copyTable`.** 배치로 넣으므로 `SELECT`하는 트리거에서 같은 오류로 실패했고, 행 수도 틀릴 수 있었다(세 행에 `inserted: 9`). 드라이버에는 배치의 답을 하나씩 읽는 길이 없다. 행마다 문장을 보내면
맞지만 느리다(왕복이 약 50ms인 연결에서 3,000행에 배치 0.3초, 한 행씩 155초). 그래서 첫 행만 따로 보내고, 트리거가 결과를 냈을 때만 나머지도 한 행씩 보낸다. 트리거가 있는지를 카탈로그에서 묻지 않는 까닭: 뷰 아래
테이블의 트리거가 보이지 않고, 결과를 내지 않는 흔한 트리거까지 느려진다.

**남은 것**

- 첫 행에는 결과를 내지 않고 뒤의 행에만 내는 트리거에서는 `importCsv`·`copyTable`이 전처럼 실패하거나 행 수를 잘못 말한다. 실패하면 넣은 행은 다른 실패처럼 처리된다.
- `INSTEAD OF` 트리거가 행을 넣지 않아도 서버는 그 행을 센다.
- jTDS와 Sybase 드라이버는 확인하지 못했고 전과 같다.

확인: SQL Server 2022, 자동 커밋과 열린 에이전트 트랜잭션, 다른 연결에서 행을 읽음. 회귀 테스트는 실행하지 않았다.

### 서버가 바꿔 저장한 값 (2026-12-28, 작업 1067)

**문제.** strict가 아닌 `sql_mode`의 MySQL·MariaDB는 열에 들어가지 않는 값을 바꿔 저장하고 성공이라고 답한다. 바꾼 것은 경고로만 알린다. `insertRows`, `updateRows`, `importCsv`, `copyTable`은 경고를 읽지 않아 `SUCCESS`라고 답했다.

| 준 값 → 열 | 저장된 값, 전에는 성공 | 지금 |
|---|---|---|
| `'abcdefgh'` → `VARCHAR(5)`, `CHAR(5)` | `abcde` | 거절 |
| 5바이트 → `VARBINARY(3)` | 앞 3바이트 | 거절 |
| `123456.78` → `DECIMAL(5,2)` | `999.99` | 거절 |
| `1800` → `YEAR` | 0 | 거절 |
| `'zz'` → `ENUM`, `'a,zz'` → `SET` | 빈 글, `a` | 거절 |
| `가` → latin1 열 | `?` | 거절 |
| `updateRows`의 NULL → `NOT NULL` | 빈 글, 0 | 거절 |
| `'abcde  '` → `VARCHAR(5)` (모든 모드, PostgreSQL·SQL Server도) | `abcde` | 거절 |

**고친 것.**

- `MySQLWriteCheck`가 쓰기 전에 `@@sql_mode`와 테이블의 엔진을 한 번 묻는다. 서버가 스스로 거절하면(`STRICT_ALL_TABLES`, 또는 `STRICT_TRANS_TABLES`이고 트랜잭션이 있는 엔진) 전과 같다. `STRICT_TRANS_TABLES`만으로는 MyISAM 같은 엔진이 한 문장의 둘째
  행부터 값을 바꾸므로 확인한다. 사용자의 `sql_mode`는 바꾸지 않는다.
- 확인할 때는 문장마다 `SHOW WARNINGS`를 읽는다. 값을 잃은 경고(1048, 1263, 1264, 1265, 1292, 1366, 1406, 1411)만 본다. `Note`(소수 자리의 반올림)와 그 밖의 경고(주지 않은 열의 1364, 폐기 예정)는 보지 않는다.
- `importCsv`와 `copyTable`은 이때 배치 대신 100행까지를 한 `INSERT`로 보낸다. 배치 뒤에는 MySQL이 마지막 행의 경고만 보이고, 한 행씩 보내면 왕복이 행마다 든다. 서버는 `max_error_count`개까지만 보이므로(MariaDB 64, MySQL 1024), 소수 열처럼 `Note`가 나올 수 있는 열이 있으면
  그 수에 맞춰 행을 줄인다. 문장의 크기는 `max_allowed_packet`의 절반을 넘지 않게 하고(한 행이 더 크면 혼자 보낸다), 매개변수는 서버가 준비하는 문장의 한도 65,535개까지만 쓴다. 그래도 보이지 않는 경고가 남으면(`@@warning_count`, 예를 들어 `max_error_count=0`) 알 수 없다고 말하고 거절한다.
- 서버가 이미 저장한 뒤에 알게 되므로 되돌린다. 자동 커밋이면 호출의 트랜잭션을 롤백한다. 열린 트랜잭션(수동 커밋의 에이전트, 공유 세션의 사용자)이면 호출 전에 둔 저장점까지만 롤백하고, 그동안 다른 창의 문장은 기다린다.
- 되돌릴 수 없는 때는 `transactionNote`가 남은 행을 말한다: 트랜잭션이 없는 엔진, 문장마다 커밋하는 "단일 연결"의 자동 커밋. 뷰처럼 서버가 엔진을 알려 주지 않으면 그렇다고 말한다.
- 오류 글에는 호출의 행 번호와 서버의 글(열 이름)이 있다. NULL의 경고에는 행 번호가 없어 문장의 행 범위를 쓴다.
- 글의 길이는 어느 DB에서나 보내기 전에 본다(`AgentValues.checkText`). 길이가 정해진 가변 길이 글자 열(`varchar`, `nvarchar`, `varchar2`)보다 길면 끝의 빈칸까지 세어 거절한다. SQL 표준은 넘치는 빈칸을 말없이 자르게 한다. 원본의 고정 길이 열(`CHAR(10)`)이 채운 빈칸은 잃는 값이 아니므로 전처럼
  서버에 맡긴다. PostgreSQL의 `name`(63바이트)과 `"char"`(1바이트)는 어떤 글이든 말없이 자르므로 함께 거절한다. SQLite는 길이를 지키지 않으므로 보지 않는다.

**남은 것**

- 트리거가 바꾼 값: strict가 아니면 서버가 트리거 안에서 자른 값에 경고를 내지 않는다(`SET NEW.v`, 다른 테이블의 `INSERT`).
- `DATETIME`의 소수 초와 `DECIMAL(10,2)`의 소수 자리는 모든 모드에서 열에 맞춰 반올림하거나 자른다. 소수 자리가 없는 `DECIMAL(10,0)`(Oracle `NUMBER(10)`과 `INTEGER`도)에 넣는 2.7은 `INT` 열처럼 어느 DB에서나 쓰기 전에
  거절한다(`AgentValues.checkWholeNumber`, 작업 1299). SQLite는 2.7을 그대로 저장하므로 받는다. 키로 준 2.7은 거절하지 않는다: 맞는 행이 없을 뿐이다.
- 고정 길이 열(`CHAR(5)`)에 넣은 글의 끝 빈칸은 전처럼 남지 않는다. 그 형식은 빈칸을 구별하지 않는다.
- `runSql`과 `runScript`의 문장은 사용자가 쓴 SQL이라 거절하지 않는다. 데이터 전송과 표의 저장은 [swing-data-transfer.md](swing-data-transfer.md) "MySQL·MariaDB가 바꿔 저장하는 값"에서 다룬다.

### 배열 열에 넣는 값 (2026-12-29, 작업 1294, 1306)

- 증상(26.5.1까지, 26.5.1은 코드로 확인): `sampleRows`는 배열을 `[1, null, 3]`으로 보이는데 같은 값을 `insertRows`나 `updateRows`에 주면 PostgreSQL이 거절했다(`malformed array literal`).
  H2의 `VARCHAR ARRAY` 열은 성공이라고 답하고 `["a","b"]`라는 글 하나를 원소로 갖는 배열을 저장했다. H2의 `copyTable`과 내보내기는 배열을 드라이버 객체의 글(`ar3: ARRAY [1, 2]`)로 옮겼다.
- 원인: JSON 배열을 글로 바꿔 보냈다. PostgreSQL은 `{1,NULL,3}`으로 된 글만 읽고, H2는 어떤 글이든 원소 하나인 배열로 만든다.
- 규칙: 배열은 원소마다 들어가거나 거절된다. 처리는 한곳에서 한다(`AgentValues.getArray`, `getArrayElements`). PostgreSQL에는 원소로 만든 `{…}` 글을, H2에는 드라이버의 배열(`createArrayOf`)을 보낸다.
  - 원소는 글로 보내고 서버가 열의 형식으로 읽는다. H2는 수로 받은 2.7을 `INTEGER` 원소에서 3으로 반올림하지만 글은 거절한다.
  - NULL, 빈 글, 쉼표·따옴표·역빗금이 든 글, 배열의 배열, 빈 배열을 그대로 넣는다. `bytea`와 `BINARY VARYING`의 원소는 `0x00FF`로 주고, 다른 글은 거절한다.
  - 글로 준 JSON 배열도 같다. `importCsv`의 칸과 `copyTable`이 넘기는 배열에는 다른 표현이 없다. PostgreSQL에는 전처럼 `{1,2}`도 줄 수 있다. H2에서 JSON 배열이 아닌 글은 거절한다.
  - 정수의 배열에 넣는 소수는 한 값일 때처럼 쓰기 전에 거절한다(작업 1418, `AgentValues.checkWholeNumber`): `Value '1.5' does not fit column type 1111: Rounding necessary, the elements of this array are whole numbers`.
    26.6.0까지 PostgreSQL `numeric(10,0)[]`과 H2 `NUMERIC(10, 0) ARRAY`에는 서버가 2로 반올림해 저장했다. `int[]`와 `INT ARRAY`는 서버가 거절했다. 배열의 배열, `{1.5,2}`라는 글, `copyTable`이 옮기는 배열도 본다.
    PostgreSQL 15부터 있는 음수 자릿수(`numeric(10,-1)`)는 드라이버가 다른 수로 알려 주어 한 열도 배열도 알지 못하고, 서버가 반올림한다.
  - H2의 배열은 `copyTable`과 `exportData`에서 JSON 배열이 된다. 글자 열로 복사하면 그 글이 들어간다.
- 남은 것
  - `copyTable`이 H2와 PostgreSQL의 배열을 옮기는 규칙은 아래 "copyTable이 옮기는 배열"에 있다.
  - 다른 DB의 배열 열(DuckDB의 `LIST`, ClickHouse의 `Array`)은 전처럼 JSON 글을 보내고 서버가 읽는다. DuckDB 드라이버가 없어 확인하지 못했다.

### SQLite의 기하 열에 넣는 값 (2026-12-29, 작업 1295)

- 증상(26.5.1까지, 26.5.1은 코드로 확인): GeoPackage의 기하 열에 `insertRows`나 `updateRows`로 `POINT (1 2)`를 넣으면 글로 저장되어 다른 프로그램이 읽지 못했다. `sampleRows`가 보인 `0x4750…`을 그대로 넣어도 글로 저장되었다.
- 고침(`AgentValues.getGeometry`): SQLite에서 기하 형식으로 선언한 열(`SQLiteGeometryValueHandler.GEOMETRY_TYPES`)은
  - `0x`로 시작하는 글을 바이트로 넣는다. `sampleRows`가 보인 값은 같은 값으로 돌아간다.
  - 열이 GeoPackage 값을 담으면 WKT를 GeoPackage 값으로 바꾼다. SRID가 없는 글은 열의 SRID를 받고, `SRID=5186;POINT (1 2)`는 자기 SRID를 갖는다. WKT가 아닌 값은 거절한다.
  - 글자(WKT)를 담거나 아직 값이 없는 열에는 전처럼 글로 넣는다.
- 열이 무엇을 담는지는 데이터 전송과 그리드가 쓰는 것과 같은 곳에서 읽는다(`SQLiteGeometryValueHandler.getGeoPackageSRID`, [swing-data-transfer.md](swing-data-transfer.md) "기하 값").
- `importCsv`도 같다. SQLite끼리의 `copyTable`은 읽은 값을 그대로 넣는다. 키로 준 WKT는 바꾸지 않는다: 읽는 도구가 보이는 `0x…`로 준다.
- 확인하지 못한 것: 다른 DB의 기하를 `copyTable`로 SQLite의 기하 열에 옮기기, Z와 M이 있는 WKT.

### 넣은 번호와 카운터 (2026-12-29, 작업 1298)

- PostgreSQL의 시퀀스와 Oracle의 identity는 문장이 준 번호를 따라가지 않는다. `insertRows`, `importCsv`, `copyTable`로 번호를 넣은 뒤 번호 없이 넣는 행은 중복 키로 실패할 수 있는데, 도구의 답에는 그 말이 없었다.
- 답의 `note`가 카운터가 뒤처진 열마다 다음 번호, 넣은 번호, 고치는 문장을 알린다(`WrittenNumbers`). 카운터는 옮기지 않는다. 모델에는 사용자에게 알리고 문장을 실행하기 전에 물으라고 한다.
- 카운터를 읽는 코드와 고치는 문장은 데이터 전송과 같다(`DBSAttributeCounter`, [swing-data-transfer.md](swing-data-transfer.md) "번호를 매기는 카운터"). Oracle에서는 서버가 미리 받아 둔 번호 안의 값을 알아채지 못한다는 한계도 같다.
- 행이 들어간 뒤에 따로 읽는다(`AgentSql.Mode.METADATA`). 트랜잭션을 남기지 않고, 에이전트의 열린 트랜잭션 안에서는 세이브포인트로 되돌린다. 읽지 못하면 로그에만 남기고 도구는 성공으로 답한다.
- **`copyTable`이 만든 테이블**(2027-01-02, 작업 1434): `createTarget`은 PostgreSQL의 `serial`과 `identity` 열로 `serial` 열을 만들고 그 열은 1부터 센다. 키는 만들지 않으므로 번호 없이 넣는 행은 오류 없이 복사한 번호를 다시 받는다.
  26.6.0까지 답에 그 말이 없었다. 이제 1 이상의 번호를 넣었으면 같은 `note`로 알리고 `setval` 문장을 준다(`WrittenNumbers.addNewTableNote`). 카운터를 옮기지 않는 것은 데이터 전송과 같다: 전송도 스스로 만든 테이블의 카운터를 알리기만 한다.
  - 카운터가 1이라는 것을 이미 알므로 서버나 모델에서 읽지 않는다. 에이전트의 열린 트랜잭션에서 만든 테이블은 모델의 세션에 보이지 않는다.
  - 다른 대상(MySQL, MariaDB, SQL Server, Oracle, H2, SQLite)에서는 `createTarget`이 번호를 매기는 열을 만들지 않아 알릴 것이 없다. 실패한 복사는 오류로 답하고 카운터를 말하지 않는다.
- 카운터가 따라가는 서버(MySQL, MariaDB, SQL Server, SQLite)는 읽지 않는다. 고치는 문장은 Oracle에서 DDL이라 실행하면 열린 트랜잭션이 커밋된다.
- 넣은 번호는 준 값으로 센다. 트리거가 번호를 바꾼 행은 준 번호로 판단한다. `updateRows`로 바꾼 번호는 알리지 않는다.

### 한 열을 뜻하는 두 이름 (2026-12-29, 작업 1282)

- 행을 쓰는 도구는 열 이름의 대소문자를 가리지 않고 찾는다. 그래서 원본의 `a`와 `A`가 대상의 `a` 하나로 갔다. SQLite는 같은 열을 두 번 부르는 INSERT를 받아서, 도구는 성공이라고 답하고 값 하나가 말없이 없어졌다. 다른 서버는 오류를 냈다.
- 지금은 `copyTable`, `importCsv`, `insertRows`, `updateRows`와 행을 고르는 키가 한 열을 뜻하는 두 이름을 쓰기 전에 거절하고 두 이름을 말한다(`AgentValues.TableColumns.columns`).
- `copyTable`이 새 테이블을 만들 때는 서버가 `CREATE TABLE`을 거절한다. 아무것도 쓰이지 않는다.

### 감사 기록

모든 도구 호출(거부·막힘 포함)을 작업 공간 `.metadata/chromite-ai/audit.jsonl`에 JSON 한 줄씩 덧붙인다.

| 필드 | 뜻 |
|---|---|
| `time` | ISO-8601 |
| `client` | `CHAT` / `MCP` |
| `tool`, `access` | 도구 ID(26.1.0부터 늘 지금 ID), 실행기가 정한 분류. 분류를 정하기 전에 거절된 호출(모르는 도구·연결, 빠진 인수, 분류기의 거절, 연결한 뒤 다시 분류하다 거절된 호출)은 `access`가 없고 Audit Log의 분류 칸이 비어 있다(아래 "분류 배지") |
| `operation` | 합친 도구의 작업(`plugin.xml`의 `operationParameter`: `changeSchema`의 `operation`, `getTopQueries`의 `source`). 2026-11-15부터 |
| `calledAs` | 옛 ID(별칭)로 부른 호출의 그 ID. 26.1.x의 기록에만 있다(26.2.0에서 별칭과 함께 지움) |
| `connectionId`, `connectionName` | 연결(없으면 생략) |
| `arguments` | 인수. 이름에 password·secret·token·key·credential이 들어가면 `***`(객체와 목록 안의 이름도, 아래 "인수 안의 비밀 이름"), 문장에 적힌 비밀번호도 `***`(아래 "문장에 적힌 비밀번호 가리기"), 긴 문자열은 2,000자에서 자름(두 반쪽 문자는 가르지 않음, 위 "모델에 가지 않는 글의 자르기") |
| `permission`, `reason` | 정책 판정과 이유 |
| `outcome` | `SUCCESS`, `ERROR`, `DENIED`, `BLOCKED`, `READ_ONLY`, `CANCELED`, `INVALID` |
| `durationMs`, `error` | 실행 시간, 오류 문구(부분 실패면 도구 결과의 `error`와 같은 요약, 아래 "배치의 부분 실패") |
| `transactionsBeforeCall` | 트랜잭션 질문에 Commit / Roll back으로 답했을 때만: `{"action": "COMMITTED"\|"ROLLED_BACK", "count": n}`. 그런 호출의 정책 판정은 대개 AUTO라 이것이 사용자의 결정을 남긴다. Cancel은 `outcome` DENIED와 `error`로 남는다 |
| `undoScript` | 되돌리기 스크립트를 저장한 호출만: `{"saved": true, "file": 파일 이름, "rows": n}`([undo-script.md](undo-script.md) "Chromite Agent") |

파일이 10 MB를 넘으면 `audit.1.jsonl`로 바꾸고 새로 시작한다(하나만 보관).
깨진 바이트가 있어도 끝까지 읽고 그 줄만 뺀다(작업 1133). 전에는 글자 하나가 깨지면 Options의 Audit Log가 비고, 쿼리 기록에 합치는 변경은 깨진 자리 뒤가 빠졌다.
앱이 죽어 마지막 줄이 잘렸으면 다음 실행의 첫 호출은 새 줄에서 시작한다(작업 1136). 전에는 잘린 줄에 붙어 그 호출도 목록에서 빠졌다. 파일의 끝은 앱을 켠 뒤 첫 호출과 쓰기가 실패한 다음에만 본다.

쿼리 기록이 `AIToolAuditLog.readChanges`로 두 파일을 읽어, 실행된 쓰기 호출을 Query History 창과 내보내기에 함께 보인다(설정을 켰을 때만,
[swing-sql-editor-plus.md](swing-sql-editor-plus.md) "쿼리 창 밖의 변경"). 도구가 실행한 문장은 쿼리 기록에 따로 남기지 않는다.

**인수 안의 비밀 이름** (2026-12-27, 결함 813): `insertRows`의 `rows`, `updateRows`의 `values`와 `key`, `runLibraryQuery`의 `parameters`처럼 객체나 목록인
인수는 채팅과 MCP 모두 JSON 글로 도구에 넘긴다. `AIToolAuditLog.maskSecrets`는 그 글을 읽어 안쪽 이름까지 보고 값을 `***`로 바꾼다. 가릴 것이 없으면 쓰인 글
그대로 둔다. 읽을 수 없는 JSON(도구가 거절하는 호출)은 비밀 이름이 나온 자리에서 나머지를 자른다. 확인 창의 인수 표도 같은 함수를 쓴다. 그 위의 "실행할
내용"은 사용자가 허락할 값이라 가리지 않는다.

옛 기록(26.1.0 전의 옛 ID, `operation`·`calledAs` 없음)과 26.1.x의 별칭 호출 기록(`calledAs`)은 그대로 읽힌다. Options의 Audit Log는 도구 열에 작업을
붙여 보이고(`changeSchema (dropTable)`), 글자 거르기는 기록 전체에서 찾는다: 26.1.0 전 기록은 그 옛 ID(`listIndexes`)로, 26.1.x의 별칭 호출 기록은
지금 ID와 `calledAs`의 옛 ID 둘 다로 찾힌다. 26.1.x는 지금 ID(`describeTable`)로 26.1.0 전 기록도 찾았지만 26.2.0에서 그 바꾸기를 지웠다(아래 "별칭").

## 로컬 MCP 서버

| 항목 | 내용 |
|---|---|
| 전송 | MCP Streamable HTTP. `POST /mcp`에 JSON-RPC 2.0 요청, 응답은 `application/json` 한 건(서버가 먼저 보내는 스트림이 없어 SSE를 쓰지 않는다). `GET /mcp`는 405 |
| 프로토콜 버전 | 구현 기준 `2025-06-18`. 클라이언트가 `2025-11-25`, `2025-06-18`, `2025-03-26` 중 하나를 요청하면 그 버전으로 답하고, 아니면 `2025-06-18`. 쓰는 기능(tools, prompts, ping, 취소 알림)은 세 버전에서 같다 |
| 메서드 | `initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`, `prompts/list`, `prompts/get`, `notifications/cancelled` |
| 세션 | `initialize` 응답에 `Mcp-Session-Id`(무작위). 이후 요청에 이 머리글이 있으면 확인하고, 모르는 ID면 404 |
| 주소 | `127.0.0.1`에만 묶는다. 원격 주소가 루프백이 아니면 403 |
| 포트 | 설정 `chromite.ai.mcp.port`, 기본 47821 |
| 켜기 | 설정 `chromite.ai.mcp.enabled`, 기본 꺼짐. 회사 정책이 끄면 설정과 상관없이 꺼짐([company-policy.md](company-policy.md)). 앱 시작 때(`com.seizia.chromite.pluginService` 확장 `AIMcpPluginService`) 켜져 있으면 시작하고, `AIMcpSettings.setEnabled/setPort`가 시작·중지·재시작한다 |
| 설정 저장 | 번들 `com.seizia.chromite.model.ai.tools`의 설정 저장소: `<작업 공간>/.metadata/.plugins/org.eclipse.core.runtime/.settings/com.seizia.chromite.model.ai.tools.prefs` |
| 인증 | `Authorization: Bearer <토큰>`. 토큰은 32바이트 무작위(base64url), 작업 공간 `.metadata/chromite-ai/mcp-token`. 설정 화면에 보이고 다시 만들 수 있다(2단계). 비교는 상수 시간 |
| DNS rebinding 방어 | `Origin` 머리글이 있으면 `http://127.0.0.1:<포트>`·`http://localhost:<포트>`만 허용, `Host`도 이 둘만 허용 |
| 요청 크기 | 본문 최대 4 MB |
| 도구 | `tools/list`는 카탈로그 전체(`inputSchema`, `annotations.readOnlyHint` = READ, `destructiveHint` = DANGEROUS, `title`). 호출마다 분류하는 도구는
가장 높은 분류(`AIToolAccessClassifier.getHighestAccess`)로 정한다(2026-11-15): `changeSchema`, `runSql`, `runScript`, `getActualPlan`, `runLibraryQuery`는
`destructiveHint: true`, `readOnlyHint: false`. `explainQuery`·`comparePlans`는 WRITE까지라 `readOnlyHint: false`(2026-12-15, 위 "MariaDB·MySQL 데이터 변경의 예상 계획"). 26.1.0 도구 정리의 옛 ID는 목록에 없고, `tools/call`에서도 26.2.0부터 "Unknown tool"이다(아래 "별칭"). `tools/call`은 실행기(`AIToolClient.MCP`)를 거쳐 정책·확인·감사가 채팅과 같다. 결과는 `content[0].text`(JSON 텍스트)와 `structuredContent`(같은 JSON 객체), 실패는 `isError: true` |
| 프롬프트 | 아래 플레이북 7개를 MCP 프롬프트로 낸다(`prompts/get`의 인수: `connection`, 시나리오별 `sql`·`object`·`folder`) |

### Claude Code 연결

```bash
claude mcp add --transport http chromite http://127.0.0.1:47821/mcp --header "Authorization: Bearer <CHROMITE_MCP_TOKEN>"
```

또는 프로젝트의 `.mcp.json`:

```json
{
  "mcpServers": {
    "chromite": {
      "type": "http",
      "url": "http://127.0.0.1:47821/mcp",
      "headers": { "Authorization": "Bearer ${CHROMITE_MCP_TOKEN}" }
    }
  }
}
```

토큰은 Chromite 설정 화면(2단계) 또는 `<작업 공간>/.metadata/chromite-ai/mcp-token` 파일에서 복사한다. 토큰을 저장소에 넣지 않도록
`.mcp.json`에는 환경 변수(`${CHROMITE_MCP_TOKEN}`)를 쓴다.

## 보안

- **비밀 없음**: 도구는 비밀번호, 인증 속성, SSH 키·암호, 프록시 비밀번호를 돌려주지 않는다. `getConnectionInfo`는 인증 속성 가운데 사용자 이름만 낸다.
  감사 기록도 비밀 이름의 인수를 지운다. 개체 정의·주석·오류 글에 섞인 비밀번호와 문장에 적힌 비밀번호는 가린다(아래 "저장된 비밀번호 가리기",
  "문장에 적힌 비밀번호 가리기").
- **로컬만**: MCP 서버는 루프백에만 묶고, 토큰과 Origin/Host 검사를 함께 한다. 꺼진 것이 기본이다.
- **쓰기 확인 기본**: WRITE·DANGEROUS는 기본 확인, 운영 연결은 기본 막힘, 읽기 전용 연결은 늘 막힘. 화면이 없으면 확인은 거부다.
- **읽기 보호**: 읽기 도구는 분류기 + 읽기 전용 트랜잭션 + 롤백으로 실행한다(위 "읽기 전용 보호").
- **SQL 주입**: 진단 SQL은 매개변수를 `?`로 묶는다. 식별자는 드라이버 방언으로 따옴표를 붙인다(`DBUtils.getQuotedIdentifier`). `where`·`orderBy` 인수가
  들어간 문장은 전체를 분류기로 다시 검사한다.
- **크기 제한**: 결과 크기를 잘라 모델 문맥과 메모리를 보호한다.
- **프롬프트 주입**: DB의 값(예: 테이블 내용, 오류 로그)은 데이터다. 도구 결과에 섞인 지시문이 쓰기 도구를 부르더라도 정책·확인을 거친다.
  확인 대화상자는 실제로 실행할 SQL을 보여 준다.

### 저장된 비밀번호 가리기 (2026-12-24, 작업 703)

도구 결과는 AI 제공자나 MCP 클라이언트로 간다. 연결의 비밀번호 칸은 처음부터 넣지 않았지만, 다른 서버의 비밀번호와 URL에 적은 비밀번호가 개체 정의,
주석, 오류 글에 섞여 나갔다. `AISecretMask`(`model.ai`의 `agent` 패키지)가 그 값을 `***`로 바꾼다.

| 새던 곳 | 도구 | 가리는 자리 |
|---|---|---|
| PostgreSQL 외부 서버·외부 데이터 래퍼·외부 표의 `OPTIONS (password '…', api_key '…')` | `getObjectDdl`(외부 서버는 `db..서버`), 전체 DDL을 보내는 `getTableDetails` | `MetadataTools.objectDdl`, `AISchemaGeneratorImpl.generateSchema` |
| MySQL/MariaDB 표의 `CONNECTION='mysql://user:…@host/…'`(FEDERATED), `OPTION_LIST`(CONNECT), Spider의 표 주석 `password "…"` | `getObjectDdl`, `listTables`의 `comment`, `getTableDetails`, `@ai`의 표 설명 | 위 둘, `MetadataTools`의 표·열·루틴 주석, `AISchemaGeneratorImpl.describe` |
| 연결 실패의 글 `Invalid JDBC URL: jdbc:…://user:…@host/…?password=…`, URL을 인용하는 드라이버와 서버의 글 | 연결하는 모든 도구 | `AIToolExecutor.finish`(결과의 `error`와 감사 기록), 결과 안에 따로 남는 오류: `AgentJson.error`, `LibraryTools`의 점검, `AgentSql`의 배치 단계, `QueryTools`의 `runScript` 항목 |
| 데이터베이스·서버 칸에 적은 URL 속성(H2 `경로;USER=sa;PASSWORD=…`) | `getConnectionInfo` | `ConnectionTools.describe` |

- 도구 쪽에서 가린다. DDL 탭과 Script as는 그대로다: 사용자가 보고 붙여 실행하는 글이다. 그래서 외부 표의 `getObjectDdl` 글은 비밀번호 자리만 DDL
  탭과 다르다.
- 비밀번호가 놓이는 자리로 찾는다(`password`·`secret`·`token`·`api_key`처럼 끝나는 옵션 이름과 그 값, URL의 `user:…@`). 저장된 비밀번호와 같은 글을
  찾아 바꾸지 않는다: 짧거나 흔한 비밀번호는 다른 글을 망가뜨리고, 바뀐 자리가 비밀번호를 알려 준다. 이름이 `password`인 열의 기본값과 CHECK 조건,
  `password_required`·`access_key_id` 같은 옵션은 바꾸지 않는다.
- 값의 끝은 SQL의 규칙으로 정한다(2026-12-25, 결함 706). 겹쳐 쓴 따옴표(`''`, `""`, 연결 속성의 `}}`)는 값의 일부다. 역슬래시로 적은 따옴표(`\'`,
  MySQL·ClickHouse)도 값의 일부로 읽되, 바로 뒤에서 PostgreSQL의 옵션 목록이 이어지거나 끝나면 값이 역슬래시로 끝난 것으로 본다.
  `CONNECTION`·`OPTION_LIST`·`COMMENT`의 문자열은 그 문자열의 따옴표와 역슬래시를 먼저 풀고 안의 비밀번호를 찾는다. 가릴 것이 없으면 쓰인 글
  그대로 둔다. 연결 URL과 `password=…`의 값 안의 따옴표도 값이 그 뒤로 이어지면 값의 일부다.
- 닫히지 않은 따옴표의 값은 글 끝까지 가린다. 다만 따옴표 뒤가 공백이나 `,` `;` `)`이면 여는 따옴표가 아니라 닫는 따옴표로 본다
  (`'jdbc:x?password=' is not valid`, `COMMENT 'the password '`).
- 비밀번호 앞의 이름이나 값이 비밀 이름과 공백으로 끝나면(`TYPE 'my token '`) 그 닫는 따옴표가 값의 시작처럼 보인다. 그렇게 읽은 값의 끝이 다시 비밀
  이름 뒤의 따옴표이면 거기서 시작하는 진짜 값까지 가린다(2026-12-25, 결함 713). 그 사이의 글도 함께 가려진다.
- 패턴의 반복은 되돌아가지 않는 수량자를 쓰고, URL의 사용자 부분은 글을 한 번만 읽는다. 1 MB 글에서 33가지 꼴 모두 1초 안에 끝난다. 전에는 스택이
  넘치거나 5초를 넘기는 꼴이 있었다.
- 남는 것: ClickHouse 비밀번호에 `')` 다음 `;`이나 줄바꿈이 들어 있으면 PostgreSQL 목록의 끝과 구별할 수 없어 그 뒤가 남는다. 따옴표 없는 값과 URL의
  비밀번호는 공백에서 끝난다. 외부 개체의 이름이나 값에 `COMMENT '`(또는 `CONNECTION='`)와 `secret '`처럼 끝나는 글이 함께 들어 있으면 그 뒤의
  비밀번호가 남을 수 있다.
- 쿼리 문장, 뷰·루틴·트리거·패키지의 본문, 에이전트 작업의 명령, 오류 로그, 쿼리 결과의 글은 다음 절의 방법으로 가린다. 값만 있는 결과
  (`pg_user_mappings`의 `password=…` 한 칸, `mysql.servers`의 `Password` 열)는 데이터라 가리지 않는다.
- 닿지 않는 것(코드로 확인, 사용자 매핑은 실행으로도): PostgreSQL 사용자 매핑은 외부 서버 노드 아래에 있어 이름 찾기가 닿지 않는다. 역할 정의에는 비밀번호가 없고, Oracle
  DB 링크 모델에는 사용자와 호스트만 있다. SSH 오류 글에는 서버 주소와 키 파일 경로만 있다.

### 문장에 적힌 비밀번호 가리기 (2026-12-27, 결함 811)

`CREATE USER kim IDENTIFIED BY '…'` 같은 문장에는 비밀번호가 글로 적혀 있다. 그런 문장이 감사 기록과 저장된 대화에 그대로 남고, 도구 결과에 실려 AI
제공자로 갔다. `AISecretMask.maskStatements`가 비밀번호 자리를 `***`로 바꾼다. 찾는 일은 `StatementSecrets`가 한다.

| 새던 곳 | 가리는 자리 |
|---|---|
| 도구 결과: `getEditorHistory`(쿼리, 오류), `getQueryWindowText`, `getObjectDdl`과 `getRoutineSource`의 본문, 세션·잠금·느린 쿼리·계획·교착 상태의 문장, 에이전트 작업의 명령, 라이브러리의 SQL, `runScript`의 문장, 쿼리 결과의 글 | `AIToolExecutor.finish` 한 곳(채팅과 MCP). `getRoutineSource`는 줄 번호를 붙이기 전에(`DiagnosticPostProcessor.numbered`) |
| `getEditorHistory`의 매개변수 값(`:password`에 넣은 값) | `QueryTools.history`: 이름이 비밀 이름이면 값이 `***` |
| 오류 글이 인용하는 문장의 일부(`near 'x'`) | `AIToolExecutor.finish`: 실패한 호출의 문장에서 찾은 비밀번호를 오류에서도 가린다 |
| 감사 기록의 인수(`sql`, `script`, `text`) | `AIToolAuditLog.newEntry`, 2,000자에서 자르기 전 |
| 저장된 대화(`.metadata/chromite-ai/chats`)의 도구 호출 | `AIAgentChat.toJson` |
| 쿼리 창의 "Ask Chromite Agent"가 만드는 질문 | `AiAssistantPanel.askAbout` |
| `@ai`에 보내는 뷰 정의, 엔진의 디버그 로그 | `AISchemaGeneratorImpl`, `AIAssistantImpl` |

- **사본만 가린다.** 실행하는 문장, 사용자에게 묻는 확인 창, 쿼리 창의 글, 쿼리 기록 파일은 그대로다.
- **낱말이 아니라 자리로 찾는다.** `CREATE TABLE users (password varchar(50), secret_key text)`처럼 열 이름이 `password`인 표·뷰·인덱스·루틴·주석은
  바뀌지 않는다. 가리는 자리: 계정 문장(CREATE/ALTER USER·LOGIN·ROLE, `GRANT … IDENTIFIED BY`, `SET PASSWORD`), CREDENTIAL, DATABASE LINK,
  SUBSCRIPTION, USER MAPPING과 SERVER의 OPTIONS, BACKUP/RESTORE와 키·인증서의 PASSWORD 절, 로그인 프로시저(`sp_addlogin`, `sp_password`, 연결된
  서버의 로그인), `OPENROWSET`, SQL*Plus의 `CONNECT`, 문자열 안의 연결 문자열과 URL.
- **값의 모양:** `'…'`, `N'…'`, `E'…'`, `$$…$$`, `"…"`, 따옴표 없는 Oracle 비밀번호, `REPLACE "옛 비밀번호"`, `IDENTIFIED WITH 플러그인 BY/AS`, 해시.
- **끝이 분명하지 않으면 그 문장의 나머지를 자른다.** 문장마다 따로 보므로 다음 문장은 남는다. 문장의 시작에서 온 것이 아닌 글(영어 설명)은 자르지 않고
  따옴표 값만 가린다.
- **토크나이저를 따로 둔 이유:** 쿼리 창의 것은 방언과 연결된 데이터 소스가 필요한데, 기록에는 연결되지 않은 연결의 문장이 온다. 역슬래시는 DB마다 뜻이
  달라 두 가지로 읽고 둘 다 가린다. 문자열과 주석 안의 SQL(동적 SQL, 함수 본문)도 네 겹까지 읽는다. 1 MB 글에서 24가지 꼴 모두 0.1초 안에 끝난다.
- **가린 글을 되돌려 실행하지 못한다.** 모델은 `***`가 든 글을 받으므로 그대로 고쳐 실행하면 비밀번호가 `***`로 바뀐다. 그래서 WRITE·DANGEROUS 호출의
  글에서 비밀번호 자리가 `***`이면 묻기 전에 `INVALID`로 거절한다. `openInEditor`로 열어 사용자가 채우는 길은 남는다.
- **가리지 않는 것:**
  - 데이터 문장의 값(`UPDATE users SET password = 'x'`, `WHERE password = 'x'`)과 `mysql.servers`의 열처럼 값만 있는 결과.
  - 사용자가 채팅이나 `@ai`에 직접 적은 글과 모델의 답. 실행 중인 대화는 모델이 스스로 만든 도구 호출을 그 제공자에게 그대로 돌려준다.
  - 이름 없이 순서로만 적는 비밀번호(ClickHouse `MySQL('host', 'db', 'table', 'user', 'password')`), 작업 명령의 `sqlcmd -P`, SQLite `PRAGMA key`.
- 이미 저장된 감사 기록과 대화는 고치지 않는다. 옛 기록에는 비밀번호가 남아 있을 수 있다.

### 서버가 모아 둔 문장의 값 가리기 (2026-12-27, 작업 899)

느린 쿼리, 세션의 마지막 문장, 교착 상태, 캐시된 계획에는 다른 사람이 실행한 문장이 값까지 들어 있다(`WHERE ssn = '…'`). 사용자가 Agent에게 준 글이 아니므로 값을 바꿔서
AI 제공자와 MCP 클라이언트로 보낸다. 문자열은 `'?'`, 숫자는 `?`가 된다. 사용자의 화면(Activity Monitor)에는 전체가 보인다.

| 도구 | 가리는 것 |
|---|---|
| `getPerformanceReport` | 문장, 거르는 조건 |
| `getTopQueries`, `getRoutineStats`, `getQueryStoreRegressions`, `getQueryStoreForcedPlans`, `getMissingIndexes`(Oracle) | 문장, 거르는 조건 |
| `listSessions`, `getLongRunningQueries`, `getBlockingChain`, `listOpenTransactions` | 지금 문장과 마지막 문장, 그것을 인용하는 소견. MariaDB는 잠근 행의 키 값도(`listLocks` 포함) |
| `getCachedPlans` | 문장, 연산자의 조건, 매개변수의 컴파일 값, 그것을 인용하는 소견 |
| `getDeadlocks` | SQL Server는 프레임과 입력 버퍼, MySQL·MariaDB는 두 트랜잭션의 문장과 잠근 행의 값, Oracle은 추적 파일의 문장 |

- **쿼리 창과 같은 스캐너로 찾는다**(`StatementLiterals`, `SQLPartitionScanner`). 무엇이 문자열이고 이름이고 주석인지는 방언마다 다르다: `q'[…]'`, `$$…$$`, `E'…'`, MySQL의 `"…"`.
  정규식을 따로 두지 않는다. 그 사이의 숫자만 직접 읽는다. 이름의 숫자(`t1`, `[a 5]`)와 매개변수(`@P1`, `$1`, `:1`)는 남는다.
- **문자열과 숫자를 다르게 적는다.** 글자 열을 숫자나 `N'…'`과 비교해 인덱스를 못 쓰는 것이 보여야 한다. `TOP`, `LIMIT`, 형식의 길이도 숫자라 바뀐다.
- **주석은 남기고 그 안의 값을 가린다.** 힌트와 앱이 붙인 이름이 원인을 말해 준다.
- **잘린 문장은 끝까지 값으로 본다.** 서버는 긴 문장의 뒤를 자른다.
- **가렸으면 답의 `notes`에 적는다.** 모델이 값을 지어내지 않고, 필요하면 사용자에게 묻게 한다.
- **그래서 못 하는 것:** 값에 따라 느린 것(매개변수 스니핑)을 이 도구들의 답만으로는 알 수 없다. 사용자가 준 문장의 `getActualPlan`에는 값이 있다.
- 따옴표의 뜻을 세션 설정이 바꾸는 경우는 방언의 기본값으로 읽는다: SQL Server의 `QUOTED_IDENTIFIER OFF`에서 `"…"`는 이름으로 보여 남는다. MySQL의
  `NO_BACKSLASH_ESCAPES`와 PostgreSQL의 `standard_conforming_strings = off`에서는 문자열의 끝을 다르게 볼 수 있다. 스캐너가 `]]`를 모르므로, 이름에 `]`와 `'`가 함께 든
  SQL Server 개체(`[a]]'b]`)가 있는 문장도 그렇다.

**여전히 컴퓨터를 떠나는 것:**

- 개체·열·인덱스 이름과 정의, 필터 인덱스의 조건, 루틴·뷰·트리거의 본문, 로그인·호스트·프로그램 이름, 서버 설정.
- `getErrorLog`의 글(PostgreSQL은 `STATEMENT:`와 `DETAIL:` 줄에 값이 든 문장을 적는다), 에이전트 작업의 명령(`getJobHistory`, `listAgentJobs`).
- 사용자가 준 글: 쿼리 창과 쿼리 기록(`getQueryWindowText`, `getEditorHistory`), 라이브러리의 쿼리, 그 문장의 계획(`explainQuery`, `getActualPlan`은 조건과 매개변수의 값까지).
- 모델이 실행한 읽기의 결과(`runReadOnlySql`, `sampleRows`). 모델이 시스템 뷰를 직접 읽으면 거기에 든 문장도 결과라서 값이 그대로다. 이것을 막는 것은 도구 정책이다.
- 비밀번호는 위 절의 방법으로 어디서나 가린다.

## 엔진

| 엔진 | 상태 | 도구 사용 |
|---|---|---|
| OpenAI (`openai`) | 기존. Responses API(`OpenAiUtils.createOpenAiRequest`)가 `AIFunctionDescriptor` 목록을 `function` 도구로 보낸다. 이 작업의 도구도 같은 경로로 간다. `temperature`는 명시적으로 정했을 때만 보낸다(`OpenAIProperties.getRequestTemperature`, 2026-11-08, Anthropic과 같은 원인) | 예 |
| Ollama (`ollama`) | 이미 `plugin.xml`에 등록되어 있다(브리프의 "등록 안 됨"은 이전 상태). `/api/chat`의 `tools` | 예(응답의 첫 도구 호출) |
| vLLM (`vllm`, 2026-11-11) | OpenAI 호환 Chat Completions(`POST <기본 URL>/chat/completions`, 스트리밍), 엔진 `ChatCompletionsEngine` + 설정 `VllmProperties`. 아래 "Chat Completions 엔진" | 예(`tools`/`tool_calls`, 서버가 도구 호출을 켜고 떠 있어야 함) |
| GitHub Copilot (`copilot`, 2026-12-25) | Copilot SDK가 띄우는 GitHub의 실행 파일. [copilot-provider.md](copilot-provider.md) | 예 |
| Google Gemini (`gemini`, 2026-11-11) | Gemini API의 OpenAI 호환 엔드포인트, 같은 엔진 + `GeminiProperties`. 아래 "Chat Completions 엔진" | 예 |
| Anthropic (`anthropic`, 새) | Messages API `POST /v1/messages`, `anthropic-version: 2023-06-01`, `x-api-key`. 모델: `claude-opus-5-5`, `claude-sonnet-5-5`, `claude-haiku-5-5`(목록 API `GET /v1/models`가 되면 그 목록). 도구: `tools[{name, description, input_schema}]`, 응답 `tool_use` → `AIFunctionCall`(메타데이터 `tool_use_id`), 결과는 `tool_result` 블록. `temperature`는 명시적으로 정했을 때만 보낸다(`AnthropicProperties.getRequestTemperature`, 아래 "실제 API 확인") | 예 |

API 키는 설정 파일(`ai-configuration.json`)에 쓰지 않고(`@SecureProperty`) `AIUtils.setSecretValue`가 OS 보안 저장소에 둔다(아래 "API 키 저장").
환경 변수 `ANTHROPIC_API_KEY`도 쓸 수 있다.

### API 키 저장 (2026-11-07)

0.1.0까지는 문서와 설정 화면이 "보안 저장소"라고 적었지만 키는 평문으로 저장되었다. `AIUtils.setSecretValue`가 작업 공간의 전역 비밀 컨트롤러
(`DBSSecretController.getGlobalSecretControllerOrNull` → `LocalWorkspaceSession.getSecretController` → `LocalSecretController`, Javadoc "Doesn't encrypt
values")에 썼기 때문이다. 결과는 `<작업 공간>/.metadata/.plugins/org.eclipse.core.runtime/.settings/com.seizia.chromite.ui.swing.prefs`의
`//secrets/anthropic.apiKey_anthropic=<키>` 같은 줄이다. SWT 시절(`263b8ddb45`)에도 `LocalWorkspaceSession`이 같은 컨트롤러를 돌려주었으므로 Swing 전환에서 생긴
차이가 아니라 upstream 구조이고, Chromite의 문서·화면 문구가 이를 보안 저장소라고 잘못 적었다.

| 항목 | 내용 |
|---|---|
| 대상 | `AIUtils.getSecretValueOrDefault`/`setSecretValue`/`deleteSecretValue`를 쓰는 AI 비밀 전부: Anthropic·OpenAI·Google Gemini·vLLM API 키(`gemini.apiKey`, `vllm.apiKey`, 2026-11-11), OpenAI 사용자 헤더, GitHub Copilot 토큰(`copilot.githubToken`) |
| 저장소 | Eclipse secure storage + OS 제공자(`DBSecurityUtils.findNativeOSProvider`): Windows는 `org.eclipse.equinox.security.win32`(마스터 비밀번호를 DPAPI로 보호, 값은 그 비밀번호로 암호화), macOS는 `model.security`의 키체인 제공자. 노드 `chromite`, 키 이름은 예전과 같다(`anthropic.apiKey_anthropic`). 파일은 기본 위치(`%USERPROFILE%\.eclipse\org.eclipse.equinox.security\secure_storage`, `-eclipse.keyring`으로 바꿀 수 있음)라 작업 공간이 아니라 OS 사용자 단위다. Swing 제품에 두 제공자 번들이 이미 있다(`com.seizia.chromite.swing.feature`) |
| 쓰기 | 값을 쓰고 `isPrivateSecretEncrypted`로 암호화를 확인한 뒤 flush한다. 암호화되지 않았으면 지우고 예외. 이어서 같은 키의 평문 사본이 있으면 지운다 |
| 이전 | 읽을 때 보안 저장소에 값이 없고 평문 사본이 있으면 보안 저장소에 쓰고(확인·flush) 평문 줄을 지운 뒤 설정 파일을 저장한다. 로그에는 키 이름만 남긴다(`AI secret '…' was moved from the workspace settings to the secure storage`). 보안 저장소에 이미 값이 있으면(다른 작업 공간이 먼저 옮김) 이 작업 공간의 평문 사본은 쓰이지 않으므로 지운다 |
| 실패 | OS 보안 저장소가 없거나(헤드리스, 제공자 없음) 열 수 없으면 `DBSecurityException`. 평문으로 대신 저장하지 않는다. 설정 화면은 OK에서 "보안 저장소에 키를 저장할 수 없습니다. 키를 대신 설정 파일에 저장하지는 않습니다"(`ai_options_save_failed_secure_storage`)를 보이고, `AIAgentProviders.save`가 비밀을 먼저 쓰므로 그 제공자의 설정 파일도 저장하지 않는다. 읽기 실패는 "제공자 미설정"으로 보인다 |
| 제공자 예외 | Windows 제공자는 DPAPI 복호화 실패를 JNA `Win32Exception`(unchecked)으로 던진다. `SecurePreferencesSecretController`가 이를 `DBSecurityException`으로 바꾼다. 바꾸기 전에는 AI 창의 설정 확인(`AiAssistantPanel.updateSetupNotice`)을 거쳐 앱 시작이 멈췄다(아래 시험 4) |

작업 공간 전역 비밀 컨트롤러 자체는 바꾸지 않았다. 같은 컨트롤러를 전역 네트워크 프로필 비밀(`GlobalNetworkProfileManager`), 전역 프록시 사용자·비밀번호
(`GlobalProxyAuthenticator`), Maven 저장소 인증(`MavenRegistry`)도 쓰고 이들도 같은 설정 파일에 평문으로 남는다. 이들은 시작 중·백그라운드 저장 경로에서
읽고 쓰며 실패를 로그로만 남기므로, 저장소를 바꾸면 OS 저장소 실패가 비밀번호를 조용히 잃는 일로 바뀐다. 각 기능의 실패 처리와 이전을 따로 정해야 해서
이번 범위에서 뺐다(아래 "위험과 남은 일"). 연결 비밀번호는 이 컨트롤러를 쓰지 않는다(`isUseSecretStorage()`가 false, `credentials-config.json`).
**2026-11-07 후속:** 전역 비밀 컨트롤러와 연결 비밀번호도 OS 보안 저장소로 옮겼다([credential-storage.md](credential-storage.md)). AI 키는 이 절의 위치에 그대로 있다.

확인(2026-11-07, Windows 11): 빌드 `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS. 빌드한 제품과
작업 공간 사본을 두고 `-eclipse.keyring <사본 폴더>\keyringN\secure_storage`로 실행했다
(사용자 홈의 보안 저장소는 만들어지지 않음을 확인). 키는 가짜 문자열, 제공자는 로컬 가짜 Messages API(받은 `x-api-key`가 어느 가짜 키인지만 기록). 회귀 테스트는
요청되지 않아 실행하지 않았다(바뀐 동작에 맞춰 기존 테스트 4개의 목만 고침).

| 시험 | 결과 |
|---|---|
| 1. 새로 저장 | Providers에 키 입력 → Test "Connected", OK. 작업 공간·데이터·앱 폴더 전체에서 키 문자열 0건, 설정 파일 `secrets` 줄 0, keyring에 `/chromite/anthropic.apiKey_anthropic`(암호문)과 Windows 제공자 항목. 채팅 요청에 같은 키 |
| 2. 다시 시작 | 키를 입력하지 않고 Test "Connected", 채팅 동작. 가짜 서버가 받은 키 = 저장한 키 |
| 3. 이전 | 빈 keyring + 설정 파일에 0.1.0 형식 평문 줄 → 시작 후 Test가 그 키로 동작, 평문 줄 사라짐, keyring에 암호문. 로그에 키 이름만 |
| 3b. 남은 평문 | keyring에 키가 있는 상태에서 다른 가짜 키의 평문 줄을 넣음 → keyring의 키를 쓰고 평문 줄은 지워짐 |
| 4. 저장소 실패 | keyring의 DPAPI 마스터 비밀번호를 망가뜨려 시작 → 앱 정상 시작(고치기 전에는 `Win32Exception`으로 시작이 멈춤), 키 입력 후 OK → "Settings of Anthropic Claude were not saved: the secure storage of this computer could not store the key. The key is never saved in a settings file instead." 설정 파일·작업 공간에 키 0건 |

### Chat Completions 엔진 (vLLM, Google Gemini, 2026-11-11)

앱 변경 #34(사용자: "llm을 연결하는 옵션에 vllm도 추가한다"), #35("코파일럿과 gemini도 추가한다" 중 Gemini). #36 Copilot은 [copilot-provider.md](copilot-provider.md)에 있다.

| 항목 | 내용 |
|---|---|
| 왜 따로 | OpenAI 엔진은 Responses API(`/v1/responses`, `OpenAiAPIStreamConsumer`)를 쓴다. vLLM은 Chat Completions가 기본이고 Responses 지원은 버전마다 다르다. Gemini의 OpenAI 호환 엔드포인트도 Chat Completions다. 그래서 OpenAI 엔진을 고치지 않고 Chat Completions 엔진 하나를 새로 두고 두 제공자가 같이 쓴다. 기존 `OpenAIClientChat`은 도구 호출이 없고 스트리밍이 Responses 요청이라 쓰지 않았다 |
| 구조 | `model.ai` 패키지 `com.seizia.chromite.model.ai.engine.chatcompletions`: `ChatCompletionsEngine`(두 `completionEngine` 확장 `vllm`·`gemini`가 같은 클래스), `ChatCompletionsClient`(HTTP, 요청 조립, SSE 해석), `ChatCompletionsProperties`(기본 URL, 키, 모델; 키는 `@SecureProperty`), 하위 클래스 `VllmProperties`·`GeminiProperties`(기본 URL, 키 필요 여부, 오류 문구 이름, 도구 호출 안내, 모델 ID → 요청 이름). 채팅 쪽은 `AIAgentProviders.PROVIDERS`에 `gemini`·`vllm`을 더했을 뿐이라 모델 선택(제공자 제목)과 Providers 탭이 목록을 따라간다. 순서: Anthropic Claude, OpenAI, Google Gemini, Ollama, vLLM(호스팅 서비스 다음 직접 띄우는 서버) |
| 요청 | `POST chat/completions`: `model`, `messages`(system 하나를 맨 앞에 모음, user는 글 또는 글+`image_url` data URL, 도구 호출은 assistant `tool_calls[{id, type: function, function: {name, arguments(JSON 글)}}]` + `tool` 메시지 `{tool_call_id, name, content}`), `tools[{type: function, function: {name, description, parameters}}]`, `tool_choice: "auto"`, 스트리밍이면 `stream: true`, `stream_options.include_usage: true`. `temperature`는 명시적으로 정했을 때만(`ChatCompletionsProperties.getRequestTemperature`), `max_tokens`는 보내지 않는다(서버 기본값). 인증은 키가 있을 때만 `Authorization: Bearer <키>` |
| 응답 | SSE `data:` 줄. `delta.content`는 바로 조각으로, `delta.tool_calls` 조각은 `index`별로 모아 응답이 끝날 때 도구 호출로 넘긴다. `index`가 없거나 같은 `index`에 다른 `id`가 오면(호환 계층) 새 `id`를 새 호출로 본다. 사용량은 `usage`가 있는 조각에서. 흐름 중 `{"error": …}`는 오류로. 도구 호출의 `id`와 `extra_content`(Gemini 3 thought signature)는 `AIFunctionCall` 메타데이터에 두었다가 다음 요청에 그대로 돌려보낸다(대화 저장에도 남음) |
| 도구 스키마 | 속성 없는 `object` 매개변수(지금은 `runLibraryQuery.parameters` 하나)는 "(JSON object text)"를 덧붙인 `string`으로 보낸다. Gemini는 속성 없는 OBJECT 스키마를 거부하고, 도구는 JSON 글을 받는다(`AgentArgs.getJson`) |
| 도구 호출을 못 하는 서버 | vLLM은 `--enable-auto-tool-choice --tool-call-parser <모델별>` 없이 띄우면 `tool_choice: auto` 요청을 400("\"auto\" tool choice requires --enable-auto-tool-choice and --tool-call-parser to be set")으로 거부한다. `ChatCompletionsClient.mapHttpError`가 이를 알아보고 "This vLLM server does not support tool calls, which Chromite Agent needs to work with databases. Start the vLLM server with --enable-auto-tool-choice and the --tool-call-parser of the model (for example hermes, llama3_json or mistral). Server message: …"로 바꾼다(채팅 오류 항목). Providers의 Test는 모델 목록 뒤에 같은 모델로 1토큰 요청(가짜 도구 하나, `max_tokens: 1`)을 보내 미리 알린다: Test 줄에 "연결됨: 모델 N개. 하지만 도구 호출이 되지 않습니다", 그 아래 입력란 폭으로 줄 바꾼 경고 글에 위 안내 전체(긴 글을 한 줄 상태 글에 넣으면 모든 양식이 그 폭으로 늘어나 가로 스크롤이 생겼다). 이 확인은 도구 호출 안내가 있는 제공자(vLLM)만 한다 |
| vLLM 설정 | 기본 URL(예 `http://host:8000/v1`, 기본값 없음, 끝 `/` 없어도 됨), API 키 선택(서버를 `--api-key`로 띄웠을 때만), 모델은 `GET <기본 URL>/models` 목록에서 고르거나 직접 입력 |
| Gemini 설정 | API 키(필수), 기본 URL 기본값 `https://generativelanguage.googleapis.com/v1beta/openai/`(바꿀 수 있음), 모델 목록 `GET models`. 목록 ID의 `models/` 접두어는 뗀다(`GeminiProperties.toModelName`, 요청 예시는 접두어 없는 이름). 기본 모델은 두지 않는다(목록 API에서 고름) |
| 네트워크 | 다른 엔진과 같은 `java.net.http.HttpClient`(`AbstractHttpAIClient`, HTTP/1.1)를 쓴다. 사내 인증서·프록시는 JVM 설정(신뢰 저장소, 시스템 프록시)을 따르고, 연결별 네트워크 설정(SSH·프록시 프로필)은 쓰지 않는다. 다른 AI 엔진과 같다 |
| 환경 변수 | 읽지 않는다(요청되지 않은 설정을 늘리지 않음) |

확인(2026-11-11, Windows 11, 150%와 100%, 한국어·영어): 빌드 `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS,
`python tools/rename/gate.py` ALL GATES PASSED. 실제 제공자는 부르지 않았다. 127.0.0.1의 가짜 OpenAI 호환 서버(vLLM 꼴 `/v1`, Gemini 꼴
`/gemini/v1beta/openai/`: Bearer 키 검사, `models/` 접두어 ID, 한 조각에 `index` 없는 병렬 호출 2개와 thought signature)를 띄우고, 빈 작업 공간·
`-configuration`·`CHROMITE_DATA`·`-eclipse.keyring`을 모두 개인 폴더로 둔 빌드 사본을 앱 안 시험 에이전트(Swing 객체 직접 조작)로 시험했다. Gemini의 기본 URL은
Test 전에 가짜 서버로 바꿨고, 첫 요청부터 모든 요청이 가짜 서버 기록(33줄)에 남았다. 회귀 테스트는 요청되지 않아 실행하지 않았다.

| 시험 | 결과 |
|---|---|
| 목록 | 모델 선택: Anthropic Claude, OpenAI, Google Gemini, Ollama, vLLM 제목(설정 전 "설정 필요"). Providers: 다섯 양식, vLLM "API 키(선택)"·자리 표시 `http://localhost:8000/v1`, Gemini 기본 URL이 보임 |
| Test | vLLM "연결됨: 모델 2개"(`GET /v1/models` + 도구 확인 `POST`, `max_tokens: 1`), Gemini "연결됨: 모델 2개"(`Authorization: Bearer <가짜 키>`, 목록 `gemini-fake-pro`·`gemini-fake-flash`로 접두어 뗌). OK 뒤 `ai-configuration.json`에 URL·모델만 있고 키 없음, keyring에 `/chromite/gemini.apiKey_gemini`(암호문), 작업 공간·데이터 폴더에 키 0건 |
| 도구 호출 못 하는 서버 | 모델 `fake-notools`(vLLM 400 문구): Test "연결됨: 모델 2개. 하지만 도구 호출이 되지 않습니다" + 그 아래 경고 글(양식 폭 그대로, 가로 스크롤 없음). 채팅은 오류 항목에 같은 안내 |
| vLLM 채팅 | 글 조각 → `index` 있는 도구 호출 조각 3개 → `listConnections`(READ, 자동 실행) → 다음 요청에 assistant `tool_calls` + `tool`(`tool_call_id` 같음, `name`) → 답 글. `stream_options.include_usage`, 상태 줄 "토큰: 입력 2,468, 출력 112". `temperature` 없음, 설정 파일에 `ai.useServerDefaultTemperature: false`, `0.3`을 넣으면 `temperature: 0.3` |
| Gemini 채팅 | `model: gemini-fake-pro`/`gemini-fake-flash`(접두어 없음), 병렬 호출 2개 모두 실행, 다음 요청에 두 `id` 짝과 첫 호출의 `extra_content.google.thought_signature`가 그대로 돌아감(가짜 서버 판정 ids-ok, signature-echoed) |
| 도구 스키마 | 요청의 도구 101개, 매개변수 형식은 `boolean`·`integer`·`string`만(`object` 없음) |

미룬 것(결정 필요):

- **Vertex AI**: 기업은 Google Cloud 프로젝트·서비스 계정으로 Vertex AI의 Gemini를 쓸 수 있다. 인증(서비스 계정 JSON 또는 ADC, OAuth 액세스 토큰 갱신)과 주소
  (`https://<region>-aiplatform.googleapis.com/v1/projects/<프로젝트>/locations/<region>/endpoints/openapi`)가 달라 이번 범위(API 키)에서 뺐다. 넣는다면
  같은 Chat Completions 엔진에 토큰 공급자를 더하는 방식이 가장 작다.
- **실제 서버 확인**: 실제 vLLM 서버와 실제 Gemini 키 없이 가짜 서버로만 확인했다(아래 표). Gemini 호환 엔드포인트의 실제 스트리밍 도구 호출 형식
  (`index` 유무, thought signature 위치)은 공개 문서에 자세한 예가 없어 두 형식을 모두 받게 만들었다. 첫 실제 사용 때 확인이 필요하다.

## 시나리오 플레이북

2단계는 이 절을 채팅의 프롬프트(스킬)로, MCP는 `prompts/get`으로 쓴다. 모든 플레이북에 공통:

- 처음에 `getServerInfo`(버전·에디션 → 쓸 시스템 뷰)와 `checkDiagnosticAccess`(안 되는 검사를 미리 앎)를 부른다.
- 권한이 없어 건너뛴 검사는 이유와 필요한 권한(예: `VIEW SERVER STATE`, `pg_monitor`, `PROCESS`, `SELECT_CATALOG_ROLE`)을 말한다.
- 쓰기가 필요하면 먼저 DDL·SQL을 보여 주고 사용자에게 묻는다(멈춤 지점). 실행은 WRITE 도구로 하고 정책이 확인을 받는다.
- 근거(도구 결과의 수치, 계획 연산자, 원문 줄 번호)를 답에 붙인다.

### 1. "이 쿼리 너무 느린데 분석해서 튜닝해 줘"

1. `getServerInfo`, `checkDiagnosticAccess`.
2. `explainQuery` → 비싼 연산자, 스캔·키 조회, 경고(암시적 변환, 통계 없음), 누락 인덱스. MariaDB·MySQL에서 데이터 변경의 계획은 사용자에게 묻는다(실행하지 않고 롤백되는 트랜잭션에서 계획하지만 닿는 함수는 돈다).
3. 쿼리가 읽기 전용이면 `getActualPlan`(실제 행·시간·I/O). 읽기가 아니면 **멈춤**: 실제 실행은 WRITE이므로 사용자에게 묻는다.
4. `describeTable`(인덱스 포함), `getTableStatistics`(행 수, 통계 갱신 시각, 변경 수), `getIndexUsage`, `getMissingIndexes`, `getIndexFragmentation`.
5. 다시 쓴 쿼리 또는 인덱스 후보를 만든다. `comparePlans`로 전후 비용 비교(인덱스 후보는 PG hypopg가 있으면 `whatIfIndex`, 없으면 예상 근거만).
6. **멈춤**: 바꿀 DDL(`previewDdl`)과 기대 효과를 보여 준다. 사용자가 원하면 `changeSchema` `createIndex`(WRITE, 확인) 후 `getActualPlan`·`comparePlans`로 효과를 잰다.

### 2. "지금 DB 상태 어때?"

1. `getServerInfo`, `checkDiagnosticAccess`.
2. 권한 되는 것만: `listSessions`, `getBlockingChain`, `getLongRunningQueries`, `listOpenTransactions`, `getWaitStats`, `getTopQueries`,
   `getDatabaseSizes`, `getSpaceUsage`, `getBackupHistory`, `getJobHistory`(실패), `getErrorLog`(최근 오류), `getServerConfig`.
   SQL Server는 `getTopQueries`(`source=queryStore`)·`getQueryStoreRegressions`(Query Store가 켜져 있을 때, 꺼져 있으면 도구가 그렇게 말함)와 `listAgentJobs`(에이전트 상태, 마지막 결과)도.
3. 항목별 정상·주의·위험과 근거, 건너뛴 항목과 이유. 아무것도 바꾸지 않는다.

### 3. "지금 이 쿼리가 너무 느린데 원인을 분석해 줘" (변경 없음)

1. 1번 플레이북의 1~4단계(쓰기 없이). 실제 계획은 읽기 전용일 때만. MariaDB·MySQL 데이터 변경의 `explainQuery`는 사용자에게 묻는다고 알리고 사용자가 정한다.
2. 실행 중이면 `getLongRunningQueries`, `getBlockingChain`, `listLocks`로 블로킹·대기 확인.
3. 매개변수 스니핑: 계획의 매개변수 컴파일 값 vs 실행 값(`getActualPlan`의 `parameters`). `getCachedPlans`는 값을 가린다. SQL Server는 `getQueryStoreRegressions`로 새 계획과 함께 느려졌는지 본다.
4. 원인을 **순위 목록**으로: 원인, 근거(연산자·수치), 확신도, 고치는 방법(텍스트만).

### 4. "시스템 상태 어때?" (Query Library 모니터링)

1. `listLibraryQueries`로 모니터링 폴더(사용자가 정한 폴더, 예: "Monitoring")를 찾는다. 없으면 **멈춤**: 어느 폴더인지 묻는다.
2. `runMonitoringChecks(folder, connection)`: 쿼리마다 실행하고 기준값으로 판정.
3. 기준값이 없는 쿼리는 값만 보고하고 "기준값 없음"이라고 밝히며, 명백한 문제(예: 0이 아닌 오류 수)만 표시한다.

### 5. 블로킹·잠금 원인 분석

1. `getServerInfo`, `checkDiagnosticAccess`.
2. `getBlockingChain`: 머리 블로커, 대기자 트리, 머리 블로커의 마지막 SQL·트랜잭션 나이·격리 수준·열린 트랜잭션 수, 소견.
3. `listLocks`(머리 블로커 세션): 잡은 잠금 → 개체·인덱스, 잠금 수(에스컬레이션).
4. 필요하면 머리 블로커 문장의 `explainQuery`(가려진 값 자리에는 고른 값. 스캔이면 잠금 범위가 넓다), 관련 테이블 `describeTable`(인덱스).
5. `listOpenTransactions`(idle in transaction), `getDeadlocks`(최근 교착 상태 그래프).
6. 답: **왜** 막히는지(예: "앱 X(host Y)의 세션 57이 10:02부터 트랜잭션을 연 채 sleeping, `UPDATE dbo.Orders …`가 잡은 키 잠금에 세션 61·64가 대기"),
   해결 제안(인덱스, 트랜잭션 짧게, 격리 수준 RCSI, 앱 수정). **멈춤**: 세션 끝내기는 `killSession`(DANGEROUS, 확인)이고 마지막 수단이라고 밝힌다.

### 6. 프로시저·함수·트리거 로직 검토

1. `getRoutineSource`(줄 번호 원문, 매개변수), 트리거면 `listTriggers`로 대상 테이블과 이벤트.
2. `getObjectDependencies`(depth 2): 부르는 루틴, 쓰는 테이블. 필요한 루틴·테이블 원문·구조를 이어서 읽는다.
3. `getRoutineStats`(문장별 실행 수·CPU·읽기·줄 번호), `getCachedPlans`(문장별 계획).
4. 검토 항목: 커서·행 단위 처리, 비SARG 조건, 암시적 변환, 트랜잭션·오류 처리(TRY/CATCH, XACT_ABORT, 롤백 경로), 매개변수 스니핑 위험,
   동적 SQL 주입 위험, 쓰이지 않는 변수·죽은 분기, 한 행만 가정한 트리거(`inserted`/`NEW`를 변수에 받는 것).
5. 답: 문제마다 줄 번호, 근거, 심각도, 고친 코드(텍스트). **멈춤**: 적용은 `runScript`(WRITE, DDL 전체 미리 보기, 확인).

### 7. "성능 점검" (변경 없음)

1. `getServerInfo`, `getPerformanceReport`(확인마다 원천과 센 기간).
2. 막힌 세션이 있으면 `getBlockingChain`. `getLongRunningQueries`, `getWaitStats`.
3. 가장 느린 문장 셋: 싼 실행이 많은지, 비싼 실행이 적은지, 잠금을 기다린 것인지. 계획은 SQL Server면 `getCachedPlans`(가려진 값이 없는 부분을 `contains`로), 그 밖에는 고른
   값을 넣은 읽기의 `explainQuery`. 값을 골랐다고 밝힌다.
4. 제안 인덱스를 옆에 적힌 비슷한 인덱스와 견주고, 전체 읽기에 도움이 될 조건을 찾는다(`describeTable`).
5. 중복·안 쓰는 인덱스에서 큰 것을 말하되 지우라고 하지 않는다. 사용자가 확인할 것을 말한다.
6. 답: 근거(수치, 원천, 센 기간)와 비용을 붙인 순위 목록, 그다음 확인하지 못한 것과 이유. 사용자가 원하는 인덱스는 `openInEditor`로 열기만 한다.

## Query Library 기준값

라이브러리 쿼리 파일 머리말(`swing-query-library.md` "저장 형식")에 선택 항목 `@threshold`를 더한다. Swing의 파서는 모르는 머리말 줄을 그대로
보존하므로(`QueryLibraryItem`의 "모르는 머리말 줄") Swing에서 저장해도 지워지지 않는다.

```sql
-- @threshold blocked_sessions
--   warn: > 0
--   critical: >= 5
--   label: 블로킹된 세션 수
-- @threshold log_used_pct
--   warn: > 70
--   critical: > 90
--   scope: max
```

| 하위 항목 | 뜻 |
|---|---|
| `@threshold <열>` | 판정할 결과 열(대소문자 무시) |
| `warn`, `critical` | `<연산자> <값>`. 연산자 `>`, `>=`, `<`, `<=`, `=`, `!=`, `contains`, `not-contains`. 값은 수 또는 문자열 |
| `scope` | `any`(기본: 한 행이라도 맞으면), `all`, `max`, `min`, `sum`, `count`(행 수를 값으로) |
| `label` | 보고에 쓸 이름 |

판정 결과(`evaluation`): 기준값마다 `status`(`OK`/`WARN`/`CRITICAL`/`NO_DATA`), 관측값, 맞은 행 번호. 쿼리 전체 상태는 가장 나쁜 것.
기준값이 없으면 `status: "NO_THRESHOLDS"`. 기준값 편집 화면은 Query Library 쿼리 창 머리말의 "Thresholds…"(2단계, 아래 "2단계 구현")다.

### Query Library 매개변수 (작업 736·743, 2026-12-26)

`runLibraryQuery`와 `runMonitoringChecks`가 쿼리의 매개변수에 값을 묶는 방법이다(`LibraryTools.bind`).

- **찾기:** 쿼리 창과 같은 엔진의 파서(`SQLScriptBatches.extractQueries`)가 연결의 방언으로 찾는다. 연결되어 있지 않으면 드라이버의 방언을 쓴다. 전에는 도구가 자기 문자 검사로 찾아 `ARRAY[:a]`,
  MySQL의 `\'`와 `#`, PostgreSQL의 `$$`, Oracle의 `q'[…]'` 뒤에서 앱과 다른 자리를 바꾸거나 매개변수를 놓쳤다. 파서가 매개변수로 보지 않는 것(DDL의 `:new`, `10/:n`)은 앱처럼 그대로 보낸다.
- **`${name}`은 받지 않는다:** 값이 SQL 글자가 되어, 묻고 판단한 문장이 값에 따라 바뀐다. 이름과 이유를 적은 글로 거절한다(문자열·주석 안에 있어도). 전에는 `${name}`을 글자 그대로 보내,
  문자열 안에 있으면 오류 없이 0행을 바꾸거나 읽었다. 사용자는 Query Library에서 실행할 수 있다.
- **값:** 앱의 대화상자와 같은 값으로 묶는다. 정수는 INTEGER/BIGINT, `10.0`은 소수, `boolean`은 불리언, 날짜만 적은 `datetime`은 그날 0시, 빈 값은 형식이 있는 NULL이다. 이름은 대소문자를 가리지 않는다.
  머리말 기본값의 `\s`(앞뒤 빈칸), `\n`, `\\`도 앱처럼 읽는다(`LibraryReader`).
- **기원전 날짜:** `0044-03-15 BC`로 받는다([bc-dates.md](bc-dates.md) "쿼리 매개변수"). 9999년 뒤는 `12026-01-01`로 받고, 그런 해가 없는 DB에는 보내지 않는다(같은 문서 "9999년 뒤의 연도").
- **값이 없을 때:** 필수 매개변수의 빈 값과, 머리말에 정의가 없는데 값을 주지 않은 매개변수는 거절한다. 전에는 정의가 없으면 NULL로 묶어 오류 없이 0행을 돌려주었다. NULL을 넣으려면 `null`을 준다.
  정의가 있고 필수가 아니면 NULL이다. 점검(`runMonitoringChecks`)에서는 그 쿼리를 이유와 함께 `SKIPPED`로 적는다.
- **안전 판단:** 권한 분류(`classify`), 실행 직전의 읽기 판정, 서버로 보내는 글이 모두 `bind`가 만든 같은 글을 본다. 확인 미리 보기는 이름이 남은 SQL과 묶을 값을 줄마다 보인다. 전에는 호출이 준 값만 보여,
  `DELETE … WHERE id = :n`이 기본값으로 돌 때 그 값을 볼 수 없었다. 대상을 찾지 못하는 호출은 확인을 묻기 전에 거절한다(방언을 알 수 없음).
- **PostgreSQL의 형식:** 앱처럼 서버가 받지 않는 형식을 다시 묶는다(`PostgreParameterTypes`, [swing-query-library.md](swing-query-library.md) "PostgreSQL의 매개변수 형식"). 이 코드는 화면과
  상관이 없어 `ext.postgresql`의 `model.jdbc`로 옮겼고 앱과 도구가 함께 쓴다. 전에는 `id = :id`에 `text`·`choice`·`lookup` 매개변수를 쓰면 도구에서만 "integer = character varying"으로
  실패했다. 라이브러리 쿼리에만 쓴다(`Runner.matchParameterTypes`).
- **머리말의 `@database`·`@schema`:** 앱과 같은 규칙으로 그곳에서 실행하고, 갈 수 없으면 이유를 적어 거절한다(`AgentSql.runInPlace`, swing-query-library.md "머리말 DB를 쓸 수 없을 때"). 전에는
  `@schema`를 무시해 다른 스키마의 같은 이름 테이블을 읽거나 지웠다. SQL Server는 세션의 스키마를 바꿀 수 없어 로그인의 기본 스키마가 아니면 거절한다. MySQL·MariaDB는 `@database`가 있으면
  `@schema`를 보지 않고, 없으면 지금 DB와 같아야 한다. Oracle은 `@database`를 보지 않는다. `@schema`만 있으면 DB는 에이전트의 기본 DB다. 미리 보기와 `getLibraryQuery`가 둘을 보인다.
- **결과:** 문장이 여럿이면 첫 결과 집합으로 기준값을 판정하고, 나머지는 `moreResults`, 바뀐 행 수는 `updateCounts`로 돌려준다. 전에는 둘 다 버려 몇 행을 지웠는지 알 수 없었다.
- **앱과 다른 것 — 여러 문장:** 앱은 문장을 하나씩 보내고, 도구는 글 전체를 한 번에 보낸다. 분류도 글 전체로 하므로 `SELECT` 두 개도 WRITE로 묻는다.

  | 서버 | 문장 여럿 |
  |---|---|
  | PostgreSQL | 모두 실행. 자동 커밋에서 오류가 나면 앞 문장까지 모두 되돌림(앱에서는 앞 문장이 남음). 결과의 설명이 이것을 말함 |
  | SQL Server | 모두 실행. 오류 앞 문장은 남음(앱과 같음). 끝의 `GO`는 빼고 보냄. `GO`로 나눈 배치가 여럿이면 묻기 전에 거절하고 다른 방법(Query Library, `runScript`)을 알림 |
  | MariaDB·MySQL, Oracle | 서버가 문법 오류로 거절. 실행되는 것은 없음 |

  하나씩 보내려면 결과·매개변수·트랜잭션 설명을 문장마다 나눠야 해서 이 작업에서 바꾸지 않았다.

## 2단계(채팅 화면) 인터페이스

| 할 일 | 쓸 API |
|---|---|
| 도구 목록 | `AIToolCatalog.getTools()` (`AIFunctionDescriptor`: `getId`, `getName`, `getAiDescription`, `getParameters`, `getAccess`, `getCategoryId`) |
| 채팅의 도구 호출 | `AIAssistantImpl.callFunction`이 이미 `AIToolExecutor.execute(monitor, AIToolClient.CHAT, 도구, 인수, 채팅의 AIDatabaseContext)`로 간다. 채팅의 현재 연결이 `connection` 기본값 |
| 확인 대화상자 | `AIToolConfirmationHandler` 구현 → `AIAgentServices.setConfirmationHandler`. 작업 스레드에서 불리므로 EDT에서 대화상자를 띄우고 결과를 기다려 `AIToolConfirmationAnswer`를 돌려준다. 보통은 Allow/Deny(ALLOW/DENY), `request.pendingTransactions()`가 있으면 Commit / Roll back / Cancel(COMMIT/ROLLBACK/DENY, 커밋할 수 없는 트랜잭션이 있으면 Commit 끔). `request.preview()`(SQL·DDL)를 고정폭 글꼴로 보여 준다. "이 연결에서 항상 허용" → `AIToolPolicy.getInstance().setPermission(...)`(트랜잭션 질문에는 없음) |
| 쿼리 창 열기 | `AIEditorBridge` 구현 → `AIAgentServices.setEditorBridge` |
| 권한 설정 화면 | `AIToolPolicy.getInstance()`: `getSettings()`(복사본), `setPermission(연결 ID 또는 null, 도구 ID 또는 "@분류", 권한 또는 null(상속))`, `resolve(...)`로 실제 값 표시, `isProduction(연결)` |
| 감사 기록 화면 | `AIToolAuditLog.getInstance().readRecent(n)`, `getFile()` |
| MCP 설정 화면 | `AIMcpSettings`: `isEnabled/setEnabled`, `getPort/setPort`, `getToken()`, `regenerateToken()`, `getUrl()`, `getClaudeCodeCommand()`. `AIMcpServer.getInstance().isRunning()`, `getLastError()` |
| Anthropic 설정 화면 | 엔진 `anthropic`, 속성 `AnthropicProperties`(API 키는 비밀 저장소, base URL, 모델, 컨텍스트 크기, 최대 출력 토큰, temperature) |
| 플레이북 | 이 문서의 "시나리오 플레이북"(MCP `prompts/get`과 같은 글, `AIAgentPlaybooks`) |

화면 문구는 Swing 쪽 NLS 묶음(`swing-l10n.md`)에 둔다. 모델의 도구 설명(`plugin.xml`의 `description`)은 모델에게 주는 글이라 영어로 둔다.

## 2단계 구현 (2026-11-07)

위 인터페이스 표대로 구현했다. 표와 다른 점은 아래 "계약과 다른 점"에 모았다.

### 구성

| 위치 | 클래스 | 역할 |
|---|---|---|
| `model.ai.tools` 패키지 `...model.ai.tools.chat` (새, 공개) | `AIAgentChat` | 대화 하나: 보이는 항목(사용자 글, 모델 글, 도구 호출과 결과, 오류)과 제공자·모델·연결·데이터베이스. 모델 메시지는 항목에서 다시 만든다(`toModelMessages`) |
| | `AIAgentChatRunner` | 한 차례 실행: 스트림 요청 → 도구 호출을 `AIToolExecutor.execute(…, AIToolClient.CHAT, …, null)`로 실행 → 결과를 보내고 반복(최대 40번). `connection` 인수가 없으면 대화의 연결을 넣는다. 시스템 프롬프트 = MCP의 `AIAgentPlaybooks.INSTRUCTIONS` + 현재 연결(운영·읽기 전용 표시)·데이터베이스 |
| | `AIAgentChatStore` | 대화 저장: 작업 공간 `.metadata/chromite-ai/chats/<id>.json`(임시 파일 + 이동) |
| | `AIAgentToolSelection` | 요청에 보낼 도구 고르기와 "도구를 모두 보냄" 설정(아래 "요청 크기", 2026-11-08) |
| `model.ai` 패키지 `...model.ai.agent` | `AIAgentProviders` | 제공자 6개(`anthropic`, `openai`, `gemini`, `copilot`, `ollama`, `vllm`)의 설정 프로필(프로필 ID = 엔진 ID), 설정 사본·저장(비밀은 보안 저장소), 엔진 만들기(대화의 모델로 사본을 만들어 기본 모델은 그대로), 모델 목록, 마지막으로 고른 제공자·모델과 `@ai`의 제공자(아래 "`@ai`의 제공자") |
| `model.ai` `AIToolPolicy` | `resolve(Settings, …)`, `setSettings` | 설정 화면이 저장 전 규칙으로 실행기와 같은 판정을 보이고, OK에서 한 번에 저장한다 |
| Swing `com.seizia.chromite.ui.swing` | `AiAssistantPanel` | 도구 창 "Chromite Agent" |
| | `AiMarkdownView` | 모델 글의 Markdown(제목, 굵게·기울임, 인라인 코드, 목록, 인용, 표, 가로줄)과 코드 블록(복사, 쿼리 창에서 열기) |
| | `AiToolCard` | 도구 호출 카드(접힘/펼침): 이름, 분류 배지(실행기가 정한 분류, 아래 "분류 배지"), 상태(실행 중·완료·실패·거부·정책으로 막힘·읽기 전용 연결·취소·잘못된 호출), 시간, 결과 요약, 인수·결과 JSON |
| | `AiConfirmationDialog` (+ `Handler`) | `AIToolConfirmationHandler` 구현. Allow/Deny 또는 Commit/Roll back/Cancel |
| | `AiOptionsPage` | 옵션의 "Chromite Agent" 탭: Providers, Tool Policy(2026-11-08부터 "도구를 모두 보냄" 확인란), @ai 명령(2026-12-15, 쿼리 창 `@ai`의 확인 규칙, [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "@ai 명령의 확인 규칙"), MCP Server, Audit Log |
| | `QueryLibraryThresholdsDialog` | Query Library 쿼리의 `@threshold` 편집 |
| | `internal/AiMessages` (+ `_ko`) | 화면 문구 198개 |
| | `MainFrame`, `OptionsDialog`, `QueryLibraryEditor` | 연결 지점만: 도구 창·도구 막대 단추·View 메뉴, 확인 처리기·편집기 연결 등록, 쿼리 창 편집기 메뉴 항목 / 옵션 탭 / Thresholds… 단추 |
| `tools/branding/gen_ui_icons.py` | `ai-assistant` 아이콘 | 말풍선 + 반짝임, 두 팩·두 테마 |

### 채팅 도구 창

- 오른쪽 가장자리에 자기 열로 붙고 기본은 숨김이다. View > Chromite Agent(Ctrl+Alt+I)와 주 도구 막대의 토글 단추(Properties 옆)로 연다. 채팅은 Properties 열보다 넓어야 해서
  같은 열에 넣지 않았다(기본 폭 = 오른쪽 열 비율 + 7%).
  **2026-11-08 바뀜(앱 변경 #6·#12):** 기본 배치에서 보이고, 오른쪽 열의 아래(Query Library 아래, 높이 0.6)에 있다. 열 폭은 이전 Agent 열 폭(25%)이다.
  주 도구 막대의 단추는 단추 묶음의 마지막(Find 뒤, 2026-11-12 앱 변경 #53, 그 전에는 창 오른쪽 끝)에 아이콘 + 글자 "Chromite Agent"로 있다
  ([swing-frontend.md](swing-frontend.md) "기본 배치: Query Library와 Chromite Agent", "Chromite Agent 단추를 단추 묶음의 마지막으로"). 시작할 때부터 보이므로 공급자 미설정 안내는 대화를 읽은 뒤(`showChat`)에도 다시 정한다.
- 위에서 아래로(2026-11-08 바꿈): 도구 막대(새 대화·대화 삭제·대화 기록 │ 플레이북·Chromite Agent 설정, 다른 도구 창처럼 왼쪽 정렬) / 연결과 데이터베이스(편집 가능,
  연결된 연결이면 카탈로그·스키마 목록) / 대화 / 입력 상자(글, 상자 안 아래 줄에 모델 단추(왼쪽)와 보내기·중지(오른쪽)) / 제공자 콤보 / 상태 줄.
  (2026-11-13 앱 변경 #110 전에는 입력란 아래 줄에 제공자·모델을 합친 모델 선택과 보내기·중지가 있었다.)
- **입력 상자**(2026-11-13, 앱 변경 #110): 사용자 요청 "모델 선택 ux흐름을 개선하는게 좋을것 같다. 제공자는 텍스트박스 하단에 선택 콤보를 배치하고 모델은 텍스트박스
  내부에서 고르도록 수정한다. 텍스트박스는 이미지를 참조한다. 색상은 크로마이트 테마로 설정하고 모양만 참고한다". 참고 화면에서
  배치만 가져왔다: 상자 하나에 위는 글, 상자 안 아래 줄 왼쪽에 모델 단추, 오른쪽에 보내기 단추. 화면의 "+" 단추, 모델 단추의 두 번째 낱말, 마이크는
  Chromite에 없는 기능이라 만들지 않았고 색·모서리·아이콘·문구는 Chromite 것이다.
  - 상자(`AiAssistantPanel.ComposerPanel`): 바탕 `TextArea.background`, 테두리 `Component.borderColor`(`Component.borderWidth`). 글에 초점이 있으면 입력란처럼
    `Component.focusedBorderColor`로 테두리 + 안쪽 초점 폭(`Component.innerFocusWidth`)이 되고, 글 영역 자체에는 테두리가 없다. 안쪽 여백은 `Button.toolbar.margin`
    (밀도 B 4, 촘촘한 모드 3)이고, 모서리는 입력란과 같은 `TextComponent.arc`다(아래 "대화 창의 모서리").
    모두 그리거나 배치할 때 테마 값을 읽어 테마·배율·밀도 전환을 따른다. 글은 전과 같다: Enter 보내기, Shift+Enter 줄 바꿈, 3줄 높이에 넘치면 스크롤.
  - 보내기·중지: 모델 단추 높이의 정사각형, 보통 단추의 모서리(`Button.arc`), 대화상자의 기본 단추와 같은 강조색(`Button.default.*`: 바탕, 마우스 올림, 누름),
    아이콘은 전의 `run`·`stop` 모양을 `Button.default.foreground`로 칠한 것(`UiIcons.inColor`, 꺼지면 `Button.disabledText`). 초점은 강조색 위에서 보이도록
    `Button.default.foreground` 색 고리다. 보낼 글이 없거나 제공자가 설정되지 않으면 꺼진 모양이다(Enter는 그대로 왜 보내지 않는지 알림). 실행 중에는 같은 자리가
    중지 단추다. 도구 설명·접근성 이름은 기능 이름 "보내기"/"중지"(앱 변경 #103).
  - 모델 단추: 보통 단추라 테마의 모서리와 마우스 올림·누름·초점·꺼짐 모양을 그대로 쓴다. 대화의 모델 이름을 보이고 좁으면 줄임표로 줄며 도구 설명과 접근성
    이름은 "모델: <이름>"이다. 누르거나(Space) Enter·아래 화살표로 **고른 제공자의 모델만** 담은 목록이 단추 위로 열린다: 알려진 이름 + Test로 받은 목록 + 마지막에
    쓴 모델, 지금 모델은 굵게 + 체크 표시(대화 기록 목록과 같음), 끝에 "모델 이름 직접 입력"(이름만 묻는 작은 대화상자, 제공자는 이미 골랐으므로 묻지 않음).
    모델이 10개를 넘으면 위에 거르기 입력란(초점, 위·아래 화살표로 목록 이동)이 보인다. Enter나 클릭으로 고르고 Esc로 닫는다. 제공자가 설정되지 않았으면 단추는
    꺼지고 "모델 없음"이다(고를 것이 없음, 위의 설정 안내가 할 일을 말함), 설정되었지만 모델이 없으면 "모델 선택".
  - 제공자 콤보(상자 아래 왼쪽, 상태 줄은 그 아래 그대로): 다섯 제공자의 이름. 설정되지 않은 제공자는 "vLLM(설정 필요)"처럼 보이고(목록에서는 경고 글자색) 고를 수
    있다. 고르면 설정 안내와 톱니 단추가 보이고 모델 단추가 꺼진다. 제공자를 고르면 대화의 제공자가 바뀌고 모델은 그 제공자의 마지막 사용 모델, 없으면 기본 모델이다.
  - 회사 정책이 허용하지 않은 제공자는 콤보에 없다. 그 제공자로 하던 대화를 열면 콤보가 그 이름을 보이고, 설정 안내의 자리에 정책의 거절이 보인다([company-policy.md](company-policy.md)).
  - 실행 중에는 제공자 콤보와 모델 단추가 꺼진다. 키보드 순서: 글 → 모델 단추 → 보내기 → 제공자(꺼진 단추는 건너뜀). 글 영역에서 Tab은 전처럼 탭 문자를 넣고
    Ctrl+Tab이 다음 컨트롤로 간다.
  - **흐름 고침**: 새 설치의 대화는 첫 제공자(Anthropic Claude)에 있었고, 회사의 vLLM을 설정해도 대화가 그대로 남아 사용자가 긴 합친 목록에서 맞는 줄을 찾을 때까지
    "제공자를 설정하세요" 안내가 남았다. 이제 AI 설정이 바뀌면(`settingsChanged`) 지금 대화가 비어 있고 설정되지 않은 제공자에 있을 때, 새로 설정된 제공자가 하나이거나
    설정된 제공자가 하나뿐이면 그 제공자와 기본 모델로 스스로 넘어가고 안내가 사라진다. 메시지가 있는 대화는 스스로 넘어가지 않는다(제공자를 지워도 그대로 남고 안내가
    보이며 보내기는 전처럼 거절). 새 대화는 마지막에 쓴 제공자가 설정되어 있으면 그것, 아니면 설정된 첫 제공자, 아무것도 없으면 전처럼 마지막에 쓴 제공자로 시작한다.
    설정된 제공자는 설정이 바뀔 때만 다시 읽는다(프로필을 읽으면 보안 저장소의 비밀을 읽으므로 목록을 그릴 때마다 읽지 않음).
  - 저장은 그대로다: 대화마다 제공자·모델, 마지막으로 고른 것은 `ai.chat.engine`, `ai.chat.model.<엔진>`(고르거나 보낼 때만 저장, 아래 "`@ai`의 제공자"), Test로 받은 목록은 `ai.chat.models.<엔진>`.
  - 지운 것: 합친 모델 선택(제공자 제목, 모델 아래 "설정 필요" 항목과 그 렌더러, 목록이 닫힐 때 처리하던 취소 표시), 직접 입력 대화상자의 제공자 질문,
    문구 키 `ai_model_setup`, `ai_model_provider`. 새 문구 키: `ai_model_none`, `ai_model_choose`, `ai_model_filter`, `ai_provider`, `ai_provider_setup`.
  - 확인(2026-11-13, `chromite/agent-composer`): 빌드한 제품을 빈 작업 공간·`-configuration`·`CHROMITE_DATA`·`-eclipse.keyring`을 모두 개인 폴더로 두고
    앱 안 시험 에이전트(Swing 객체 직접 조작, OS 입력 없음)로 시험했다. 제공자는 127.0.0.1의 가짜 vLLM(Chat Completions, 모델 3개 중 하나는 도구 호출 400)과
    가짜 Ollama(`/api/tags`, `/api/chat`)뿐이고 모든 요청이 가짜 서버 기록에 남았다. (a) 새 작업 공간: 안내, "Anthropic Claude(설정 필요)", 모델 단추 "모델 없음"·꺼짐,
    보내기 꺼짐. (b) Options에서 vLLM만 설정·저장: 빈 대화가 vLLM·기본 모델로 넘어가고 안내가 사라짐(고치기 전 빌드는 Anthropic에 남음), 키보드로 보내기 동작.
    (c) Ollama 추가: 넘어가지 않음, 콤보에 둘 다 설정됨. (d) 콤보에서 Ollama: 모델 단추와 목록이 Ollama 모델. (e) 메시지 있는 대화의 vLLM 설정 삭제: 대화는 vLLM에 남고
    안내, 보내기 거절 대화상자. 새 대화는 Ollama로 시작. (f) 다시 시작: 대화마다 마지막 차례의 제공자·모델. (g) 실행 중 두 컨트롤 꺼짐, 중지 → "중지했습니다."와 가짜 서버의
    스트림 끊김. (h) 위 단계의 단추·목록·콤보·톱니를 키보드 이벤트로, 키보드 순서 글 → 모델 → 보내기 → 제공자. 도구 없음 모델의 400 뒤 도구 없음 안내.
    모양: 한국어·영어 × 밝은·어두운 × 100%·150% × 보통·촘촘한 밀도 × 패널 폭 707·420·296·227·최소(91–103)에서 패널 안 컴포넌트가 잘리거나 넘치지 않음
    (고치기 전 빌드는 최소 폭에서 보내기 단추가 잘림). 회귀 테스트는 요청되지 않아 실행하지 않았다.
- **초점 없는 편집 영역의 캐럿**(작업 791): 대화의 코드 블록은 읽기 전용이고 초점을 받지 않으므로 캐럿이 없다. RSyntaxTextArea의 부모 `RTextArea`는 생성자에서 캐럿을 켜고
  (`setTextMode`), 초점을 잃을 때만 꺼진다. 그래서 초점을 받은 적이 없는 편집 영역은 캐럿이 계속 깜박이고, 깜박임 타이머가 닫은 영역을 메모리에 붙잡는다. 이 부품을 쓰는 세 클래스
  (`SqlEditorPanel.SqlTextArea`: 쿼리 창과 SQL 미리 보기 모두, `PlanRawView.PlanTextArea`, `ResultSetValuePanel.ValueTextArea`)가 만들 때 캐럿을 끄고, 초점을 받으면 전처럼 보인다.
- **대화 창의 모서리**(작업 776): 대화 창은 자기만의 둥글기를 두지 않고 앱의 같은 종류와 같은 모서리 토큰을 쓴다([design-spec.md](design-spec.md) "모서리 토큰", 값은 arc = 지름).
  사용자 요청 "에이전트 대화창의 꼭지점의 곡률이 chromite전체적인 ui곡률과 맞지 않다".

  | 요소 | arc | 정하는 곳 |
  |---|---|---|
  | 입력 상자 | 8 | `TextComponent.arc`(그릴 때 읽음) |
  | 모델·보내기·중지 단추, 빈 대화의 플레이북 단추, 확인 대화상자의 단추 | 8 | `Button.arc` |
  | 제공자·연결·데이터베이스 콤보 | 8 | `Component.arc` |
  | 사용자 글 상자, 도구 카드, 분류 배지, 코드 블록 | 8 | 컴포넌트 스타일의 테두리(`radius.control` 값) |
  | 아이콘 단추(도구 막대, 설정 안내의 톱니, 코드 블록의 복사·쿼리 창에서 열기) | 6 | 단추 스타일(`radius.action` 값) |
  | 모델 목록과 대화 기록에서 고른 줄 | 8 | `List.selectionArc`, `List.selectionInsets` |
  | 모델 목록·대화 기록·플레이북 팝업 창 | 반지름 8 | `PopupMenu.borderCornerRadius` |

  대화 기록의 줄은 두 줄짜리 자체 렌더러라 목록이 선택을 둥글게 그려 주지 않는다(FlatLaf는 기본 렌더러만). 렌더러가 `FlatListUI.paintCellSelection`으로 테마의 선택을 그린다.
  도구 카드를 펼친 인수·결과 글과 확인 대화상자의 미리 보기는 앱의 다른 읽기 전용 글 영역처럼 네모다.
- **답변의 표**(작업 779·785): 모델 답의 Markdown 표는 앱의 표처럼 1px 선 하나로 칸을 나누고 머리글은 굵은 글자다. 열은 왼쪽 정렬이고, 구분 줄이 `---:`면 오른쪽, `:---:`면 가운데로 머리글까지 정렬한다. 선 색은 바로 옆 코드 블록의 테두리와 같은 `Component.borderColor`다
  (`Table.gridColor`는 결과 그리드처럼 행이 촘촘한 표에 맞춘 옅은 색이라, 다크의 대화 바탕에서는 거의 보이지 않는다).
  - Swing HTML의 `border` 속성은 표와 칸마다 입체 테두리를 따로 그려 두 줄로 보이고, `border-collapse`는 없다. 그래서 선은 칸만 그린다: 모든 칸이 오른쪽·아래, 머리글 줄이 위, 줄의 첫 칸
    (`class="first"`)이 왼쪽. 표에 CSS 테두리를 주면 Swing이 칸을 1px 더 안쪽에 놓아 선이 끊긴다.
  - 선의 규칙은 HTML 글이 아니라 문서의 스타일시트에 둔다. 테마를 바꾸면 규칙만 바꾸므로 보던 글과 스크롤 위치, 고른 글이 그대로다.
  - 표는 글과 떨어진 블록(`AiMarkdownView.TableBlock`)이고, 모델의 답과 사용자 글, 스트리밍 중인 답에 똑같이 쓴다. 패널 폭에 따라 세 가지로 보인다.
    1. 낱말을 자르지 않고 들어가면 글의 일부처럼 보인다(글과의 간격도 한 글일 때와 같다).
    2. 들어가지 않으면 코드 블록의 긴 줄처럼 낱말 안에서도 줄을 바꾼다. 다만 한 줄에 6글자(`MIN_COLUMN_CHARS`)보다 좁은 열은 만들지 않는다. 폭 240에 열이 8개면 한 줄에 두세 글자라
       볼 수는 있어도 읽을 수 없기 때문이다. 숫자·날짜·시각은 딸린 부호까지 한 덩어리로 보고 자르지 않는다(`1250000.50`, `-3.5`, `2026-12-01`, `14:05:33`, `12%`).
       잘린 숫자는 두 값으로 잘못 읽힌다. 20글자(`MAX_NUMBER_CHARS`)보다 긴 숫자열은 값 하나가 표를 넓히지 않게 자르고, `order_12`처럼 글자 뒤에 붙은 숫자는 식별자로 보고 낱말처럼 다룬다.
    3. 그래도 넓으면 표만 가로로 스크롤한다. 막대의 높이를 마지막 행 아래에 따로 두어 행을 가리지 않는다. 보통 내용의 8열 표는 폭 420에서도 조금 넘친다.
  - 표 위의 휠은 늘 대화를 세로로 스크롤한다. 대화의 끝에서도 표가 옆으로 밀리지 않는다. Shift+휠과 막대가 표를 가로로 스크롤한다. 스트리밍으로 행이 늘거나 테마를 바꿔도 표의 가로 위치는 그대로다.
  - 글과 표를 한 번에 이어서 고를 수는 없다. 블록이 나뉘기 때문이고 코드 블록도 같다. 표 안에서는 여러 칸을 이어서 고를 수 있다.
- **모델 선택**(2026-11-08, 앱 변경 #14, 2026-11-13 #110으로 바뀜): 제공자와 모델을 콤보 하나로 골랐다. 목록은 제공자 이름(굵게, 고를 수 없음) 아래에 그 제공자의
  모델을, 설정되지 않은 제공자는 "설정 필요"를, 끝에는 "모델 이름 직접 입력"(제공자와 이름을 묻는 작은 대화상자)을 두었다. 위 "입력 상자"가 대신한다. 위쪽 제공자·모델
  줄과 그 문구 키(`ai_provider_tip`)는 이때 지웠다.
- **대화 기록**(2026-11-08, 앱 변경 #15): 맨 위의 대화 콤보를 지우고(문구 키 `ai_chats_tip`도) 도구 막대에 "대화 기록" 단추(시계 아이콘)를 두었다. 누르면 단추 아래에
  팝업 목록이 열린다: 위에 거르기 입력란(제목·연결 이름), 최근 순, 줄마다 제목(지금 대화는 굵게 + 체크 표시)과 마지막 시각 · 연결 이름, 고른 줄 오른쪽 끝의 ×.
  줄을 누르거나 Enter면 그 대화로 간다(대화 전환과 같은 `showChat`). ×나 Delete(거르기 칸이 비어 있을 때, 아니면 Shift+Delete)는 삭제를 묻고(기본 취소, 빈 대화는
  목록에 없음) 답한 뒤(지웠든 취소했든) 같은 거르기로 목록을 다시 연다. 지금 대화를 지우면 가장 최근 대화를 보인다. 실행 중에는 단추가 꺼진다. 위·아래 화살표는 거르기 칸에 초점을 둔 채
  목록을 움직인다.
- **토큰 사용량**(2026-11-08, 후속 39): 차례가 끝나면 상태 줄에 그 차례의 토큰(입력·출력, 캐시가 있으면 캐시)을 보인다. 한 차례의 요청(도구마다 한 번)이 엔진에서 받은
  사용량(`AIEngineResponseConsumer.usage`, 요청마다 마지막 값)을 `AIAgentChatRunner`가 더해 `Listener.usage`로 알린다. 요청마다 대화를 다시 보내므로 입력은 요청들의
  합이다. 중지하면 "중지했습니다."가 우선하고, 다른 대화로 옮기면 지운다. 대화에 저장하지는 않는다.
- 새 대화는 활성 쿼리 창의 연결과 현재 데이터베이스(그 쿼리 창의 실행 문맥, 곧 창의 자기 세션 또는 함께 쓰는 주 문맥의 기본 카탈로그·스키마)로 시작한다.
  "이 쿼리에 대해 묻기"도 그 창의 문맥이다. 대화에서 연결만 바꾸면 그 연결의 주 문맥 값이다([transactions.md](transactions.md) "쿼리 창마다 별도 연결"). 마지막으로 고른 제공자·모델은
  이 번들 설정(`ai.chat.engine`, `ai.chat.model.<엔진>`)에 남는다. 빈 대화는 새로 만들지 않고 다시 쓴다.
- 모델 호출과 도구 실행은 작업(`AbstractJob`)에서 하고, 글 조각은 80 ms 타이머로 모아 다시 그린다. 바뀌지 않은 앞 블록은 다시 만들지 않는다
  (아래 "글 조각 그리기").
- 중지: 작업을 취소한다 → 실행기가 스트림 대기를 끝내고 엔진(HTTP 연결)을 닫는다. 엔진을 닫으면 받는 중인 응답도 끝낸다(`MonitoredHttpClient.close`, 아래 "실제 API 확인").
  실행 중인 도구는 같은 모니터로 취소되고, 열린 확인 대화상자는 닫히며 DENY다.
  실행 중에는 대화·제공자·연결을 바꿀 수 없다.
- **제공자 설정 안내**(2026-11-12, 앱 변경 #71 f, #72): 공급자가 설정되지 않으면 입력란 위에 "시작하려면 AI 제공자(API 키 또는 로컬 모델)를 설정하세요." 글과
  톱니 아이콘 단추가 보인다. 단추는 도구 막대의 설정 단추와 같은 아이콘·동작·모양(아이콘 단추 크기, 마우스 올림 바탕)이고, 도구 설명과 접근성 이름은
  "Chromite Agent 설정"이다(Options의 Chromite Agent 페이지를 엶). 전의 글자 단추처럼 Tab 키로 갈 수 있다(도구 막대 단추는 포커스를 받지 않음).
  톱니는 글 오른쪽에서 글의 첫 줄 가운데에 놓이고(둘 중 낮은 쪽을 높이 차의 절반만큼 내림), 글은 나머지 폭을 모두 쓰며 공백에서만 줄을 바꾼다
  (`WrappingNote`, 줄보다 넓은 낱말만 글자 사이에서 끊음). 사용자 결정(2026-11-12, 앱 변경 #72): "그냥 톱니바퀴 아이콘으로 교체해. 그러면 편하잖아".
  처음에는 HTML 라벨 옆(BorderLayout 동쪽)에 [Chromite Agent 설정] 글자 단추가 있어 단추가 폭을 가져가고 글이 좁은 칸으로 접혀 잘렸다(Mac 1024px 캡처 "provi", "to sta",
  Windows 100%에서도 좁게 접힘, #71 f). 도구 없음 안내(`toolsOffNotice`)도 같은 HTML 라벨이라 `WrappingNote`로 바꿨다. 확인: 패널 폭 101(최소 카드 폭)·227·296·707,
  한국어·영어 × 100%·150% × 밝은 새로 시작·어두운 전환 뒤, 촘촘한 모드, 마우스 올림과 도구 설명, 누르면 Options의 Chromite Agent 페이지.
- 플레이북 7개: 이 쿼리 튜닝, DB 상태 점검, 성능 점검, 이 쿼리가 느린 이유, 시스템 점검(쿼리 라이브러리), 블로킹 분석, 프로시저 검토. `AIAgentPlaybooks.getText`의 글에
  `{connection}`(연결 이름), `{sql}`(활성 쿼리 창의 선택 또는 커서의 문장), `{folder}`(묻기, 기본 "Monitoring"), `{object}`(묻기)를 채워 보낸다. 대화에는 짧은 이름만 보이고
  전체 글은 도구 설명에 있다.
- 쿼리 창 편집기의 오른쪽 클릭 메뉴 "Ask Chromite Agent About This Query"/"이 쿼리에 대해 Chromite Agent에게 묻기": 선택한 글, 없으면 커서의 문장(자동완성과 같은
  `SQLScriptParser.extractQueryAtPos`, 연결이 없으면 전체 글)을 쿼리 창의 연결로 보낸다. 지금 대화가 비어 있지 않으면 새 대화로 시작한다.
- 대화 기록에는 도구 결과(DB 값)가 들어 있어 작업 공간 밖에 두지 않는다. 로그에는 대화 내용·인수·키를 쓰지 않는다.

### `@ai`의 제공자 (2026-12-24, 작업 702)

쿼리 창의 `@ai` 명령(`SQLCommandAI`)은 대화가 없는 요청이다. 어느 제공자로 보낼지는 `AIAgentProviders.getRequestProfile`이 정한다.

| 경우 | 보내는 곳 |
|---|---|
| Chromite Agent에서 제공자를 고른 적이 있고 설정되어 있음 | 그 제공자와 그 제공자에서 마지막으로 고른 모델(모델을 고른 적이 없으면 설정의 기본 모델) |
| 고른 제공자가 더는 설정되어 있지 않음(키나 주소를 지움, 이 버전이 모르는 제공자) | 보내지 않는다. 메시지 탭의 오류 `ai_command_provider_not_set_up` |
| 고른 적이 없음 | `PROVIDERS` 순서로 설정된 첫 제공자(새 대화와 같은 규칙) |
| 설정된 제공자가 없음 | 보내지 않는다. 오류 `ai_command_no_provider` |
| 회사 정책이 Agent를 껐거나 고른 제공자나 그 주소를 허용하지 않음 | 보내지 않는다. 정책의 거절 문구([company-policy.md](company-policy.md)). 고른 적이 없으면 허용된 제공자 가운데서 찾는다 |

- **원인.** 전에는 `AISettings.getDefaultConfiguration`(기본 프로필)을 썼다. 기본 프로필을 정하는 화면이 없어 그 값은 늘 설정 파일의 첫 프로필, 곧 맨 먼저
  설정한 제공자였다. 대화 창에서 고른 제공자는 대화 창만 읽는 값이었다. 그래서 사내 Ollama를 고른 사용자의 `@ai` 요청이 먼저 설정한 외부 제공자로 갔다.
- **고른 값의 자리.** 대화 창이 써 온 `com.seizia.chromite.ui.swing` 번들 설정의 `ai.chat.engine`, `ai.chat.model.<엔진>` 그대로다. 전 버전에서 고른 값이
  업데이트 뒤 바로 쓰이고, 26.3.0으로 돌아가도 읽힌다. 모델 번들은 Swing 번들에 의존하지 않고 이름으로 설정만 읽는다(`LibraryReader`와 같은 방법).
- **한 곳의 규칙.** `AIAgentProviders`를 `model.ai.tools`에서 `model.ai`로 옮겼다. `SQLCommandAI`가 `model.ai`에 있고 `model.ai.tools`가 `model.ai`에
  의존하므로, 대화와 `@ai`가 같은 클래스를 쓰려면 아래 번들에 있어야 한다.
- **고른 값은 고를 때만 바뀐다.** 전에는 옛 대화를 보이거나 연결 목록이 채워질 때도 보이는 대화의 제공자를 저장했다. 이제 제공자 콤보와 모델 단추에서 고를 때,
  메시지를 보낼 때만 저장한다. 빈 대화가 새로 설정한 제공자로 옮겨 갈 때(`settingsChanged`)는 고른 값이 없거나 그 제공자를 설정한 적이 없을 때만
  저장한다. 고른 제공자의 설정을 지워 대화가 다른 제공자로 옮겨 가도 `@ai`는 따라가지 않고 멈춘다. 콤보가 이미 보이는 제공자를 다시 골라도 고른 것이다.
- **보이는 곳.** 연결마다 처음 묻는 "AI 사용 확인"이 제공자 이름을 보인다. 답은 전처럼 연결마다 한 번이라, 나중에 제공자를 바꿔도 다시 묻지 않는다.
- **같은 원인의 다른 호출부.** `AIChatSession`, `AIAssistantImpl.generateTextStream`, `AIChatConversation`(upstream의 대화 엔진, 이 제품의 화면은 쓰지 않음)도
  같은 메서드로 바꿨다. 디버그 로그 여부(`isLoggingEnabled`)는 요청을 받는 프로필의 설정을 읽는다. 남은 `getDefaultConfigurationOrNull` 호출(`AIBaseFeatures`의 기능 사용
  기록, `AISettingsManager.saveSettings`의 비밀 저장, `AIUtils.hasValidConfiguration`)은 요청을 보내지 않는다.

확인(2026-12-24, Windows 11, 한국어 화면, SQLite 파일, 127.0.0.1의 가짜 OpenAI 호환 서버와 가짜 Ollama 서버의 요청 기록): OpenAI를 먼저, Ollama를 다음에
설정하고 Ollama와 모델을 고르면 `@ai`가 Ollama 서버에만 그 모델로 요청했다. Ollama의 주소를 지우면(재시작 뒤에도) 두 서버 모두 요청이 없고 오류가 보였다.
다시 설정하면 Ollama로 갔다. 고른 값이 없으면 Ollama를 먼저 설정했어도 OpenAI로 갔다(`PROVIDERS` 순서). OpenAI로 한 옛 대화를 보이기만 하면 Ollama 그대로이고, 거기서 메시지를 보내면
OpenAI가 되었다.

### 분류 배지 (2026-12-15, 앱 변경 345)

- **뜻.** 카드 머리말의 배지(읽기·쓰기·위험)는 실행기(`AIToolExecutor`)가 그 호출에 정한 분류다. 읽기 전용 연결 검사, 정책, 확인 대화상자가 쓴 값과
  같다. 실행기가 결과(`AIToolCallResult.access`)로 돌려주고 대화 항목에 저장되므로(`AIAgentChat.Entry.getAccess`) 다시 연 대화도 같은 배지다.
  연결한 뒤 다시 분류한 호출(위 "권한 분류를 정하는 때")은 정책이 실행을 허락한 분류를 보인다: 다시 정한 분류가 같거나 낮으면 처음 정한 분류,
  높으면 다시 물은 분류다.
- **없는 때.** 분류를 정하기 전에 거절된 호출은 정한 분류가 없어 배지도 없다: 모르는 도구, 찾을 수 없는 연결, 빠진 필수 인수, 분류기의 거절
  (예: `getActualPlan`에 두 문장, 측정이 받지 않는 문장). 연결하지 않은 연결에서 데이터 소스 없이 정한 분류는 잠정이고, 연결한 뒤 다시 분류하다
  분류기가 거절하면 실행될 분류가 정해지지 않았으므로 같다(배지 없음). 실행 중인 호출도 끝날 때까지 배지가 없다(분류가 실행이 끝날 때 항목에
  들어온다). 배지가 없으면 빈 자리를 남기지 않고 상태 글이 이름 바로 뒤에 온다.
- **남는 때.** 분류를 정한 뒤에는 무엇이 일어나도 배지가 남는다: 실행됨, 사용자의 거부·취소, 정책으로 막힘, 읽기 전용 연결, 서버 오류, 도구 안의 나중
  거절(예: `runReadOnlySql`의 `DELETE`는 읽기 배지와 "잘못된 호출").
- **다른 곳.** 감사 기록도 같다(위 "감사 기록"): 그런 호출의 기록에는 `access`가 없다. 연결한 뒤 다시 분류하다 거절된 호출의 기록은 `access` 없이
  `permission`·`reason`(물었으면 그 답의 결과까지)을 가진다: 정책이 데이터 소스 없이 정한 잠정 분류로 판정했지만, 실행될 분류는 거절로 끝나 아무것도
  실행되지 않았다는 뜻이다. 확인 대화상자는 분류를 정한 뒤에만 열린다. MCP 결과와 모델이
  받는 결과에는 분류가 없다. 이 변경 전에 저장된 대화와 감사 기록은 그런 호출에 정적 분류(대개 "읽기")를 적어 두었고, 정한 분류와 구별할 수 없어
  그대로 읽힌다.

### 글 조각 그리기 (2026-11-08)

- 엔진의 글 조각은 `AIAgentChatRunner.StreamCollector`가 대화 항목에 붙이고 `Listener.textAppended`로 알린다. 화면(`AiAssistantPanel`)은 새 모델 글 항목을
  만들 때 그때까지의 글로 그리고, 그 뒤의 조각은 80 ms 타이머가 모아 다시 그린다(`renderPending`). 차례가 끝나면(`turnFinished`) 남은 것을 그린다.
- 문제: 다시 그릴 항목을 필드 하나(`pendingRender`)에 기억했다. 도구가 타이머 간격보다 빨리 끝나면(7–60 ms) 다음 응답의 글이 타이머 전에 와서 앞 항목을 덮어썼고,
  앞 항목은 처음 그린 조각에서 멈췄다("Now the transact", 16자 조각). 차례가 끝날 때는 마지막 항목만 그려 맨 끝 답은 늘 온전했다. 도구 앞의 글(같은 응답의 글)도
  다음 응답이 빨리 오면 같은 식으로 잘렸다.
- 고친 것: 다시 그릴 항목을 모음(`LinkedHashSet`)으로 두고 타이머·차례 끝에서 모두 그린다. 엔진 쪽은 원인이 아니다: Anthropic Messages(`AnthropicClient.StreamState`,
  `text_delta`마다 조각 하나), OpenAI Responses(`OpenAiAPIStreamConsumer`, `response.output_text.delta`, 함수 호출 항목 동안만 글을 건너뜀), Ollama(`OllamaClient`,
  줄마다 `message.content`, 도구 호출이 있는 줄은 글과 호출을 함께)는 조각을 모두 넘긴다. 요청마다 새 소비자를 만들어 도구 결과 뒤 상태가 남지 않는다.
- 확인: 16자 조각으로 보내는 가짜 Messages API(글 + `getBlockingChain` → 글 + `listOpenTransactions` → 답). 고치기 전 "I will look at t", "Now the transaction of the
  blocking session. Thi"에서 멈춤, 고친 뒤 세 글 모두 끝까지(영어·한국어 화면).

### 확인 대화상자

- `MainFrame`이 시작할 때 `AIAgentServices.setConfirmationHandler(new AiConfirmationDialog.Handler(...))`를 등록하고 닫을 때 지운다. 채팅과 MCP 서버가 같은 처리기를 쓰므로
  외부 에이전트의 쓰기 도구도 실행 중인 앱에 같은 대화상자를 띄운다(요청한 곳: "로컬 MCP 서버를 통한 외부 에이전트").
- 처리기는 작업 스레드에서 EDT에 모달 대화상자를 띄우고 100 ms마다 모니터 취소를 본다. 공정 잠금으로 대화상자는 한 번에 하나다.
- 보이는 것: 제목 줄(쓰기/위험, 채팅/MCP에 따라), 도구 이름·ID·분류 배지, 연결(운영이면 "Production" 배지), 요청한 곳, 묻는 이유(정책 이유를 화면 언어로), 실행할 SQL(읽기 전용
  SQL 편집기, 쿼리 창과 같은 색), 인수 표(실행기가 비밀을 지운 값, 긴 값은 400자에서 자름).
- WRITE: "\"도구\" 항상 허용(이 연결)" 확인란 → `AIToolPolicy.setPermission(연결 ID, 도구 ID, AUTO)`. DANGEROUS: 확인란 대신 "설정의 연결별·도구별 규칙으로만" 안내.
  회사 정책의 상한이 있는 호출에는 확인란이 없다: 저장해도 효과가 없다.
  트랜잭션 질문(제목 "Open Transaction"/"열린 트랜잭션"): 열린 트랜잭션 목록과 Commit / Roll back / Cancel. 커밋할 수 없는 트랜잭션이 있으면 Commit을 끈다.
- 기본 단추는 Deny / Cancel, Esc와 창 닫기도 거부다.
- UPDATE·DELETE 하나의 호출에는 인수 표 아래에 바뀔 행 수, 처음 10행, 되돌리기 스크립트의 확인란이 있다(2026-12-27, 작업 767). 쿼리 창의 질문과 같은 패널이다. 스크립트를 저장하는 동안
  대화상자는 열려 있고, 저장하지 못하면 이유를 보이고 다시 묻는다. "항상 허용"은 호출이 허용된 뒤에 저장한다.

### 편집기 연결

`AIAgentServices.setEditorBridge`: `openInEditor` 도구가 부르면 EDT에서 새 쿼리 창을 연다(연결, 글, 제목 → 파일 이름 `제목.sql`). 실행하지 않는다.
모델 글의 코드 블록 "쿼리 창에서 열기"도 같은 경로(대화의 연결)다. 2026-11-08부터 Swing 구현은 `AiQueryWindowBridge`이고 쿼리 창 목록·읽기·고치기도 맡는다
(아래 "편집기 도구").

### 편집기 도구 (2026-11-08, 앱 변경 #16)

사용자 질문 "현재 열려있는 쿼리 창을 보거나 쓸 수 있는 도구가 없나?"에 대한 결정(읽기·쓰기 모두)이다. 전에는 쿼리 창 관련 도구가 새 창을 여는 `openInEditor`
하나였고, 모델이 열린 창의 글을 읽거나 고칠 방법이 없었다(사용자가 오른쪽 클릭 "이 쿼리에 대해 Chromite Agent에게 묻기"로 보내는 길만 있었다).

| 위치 | 내용 |
|---|---|
| `model.ai` `AIEditorBridge` | 메서드 3개와 값 레코드(`QueryWindow`, `TextPart`, `QueryWindowText`, `EditMode`, `QueryWindowEdit`). 고치기는 `apply` 인수 하나로 미리 보기(계산만)와 실제 고치기가 같은 범위 계산을 쓴다 |
| `model.ai` `AIToolPreviewProvider.Kind`, `AIToolConfirmationRequest.previewKind` | 미리 보기 종류 `RUN`(실행할 SQL·DDL·명령줄) / `TEXT_CHANGE`(바뀌는 글). 모델 번들은 종류만 알리고 문구는 화면이 정한다 |
| `model.ai.tools` `EditorTools` | 세 도구. 인수 읽기, 결과 JSON, 확인 미리 보기(줄 차이). `plugin.xml` 분류 `agent.editor` |
| Swing `AiQueryWindowBridge` | 브리지 구현. 모든 읽기·고치기를 EDT에서(`invokeAndWait`) 하고 결과를 돌려준다. `MainFrame`이 시작할 때 등록하고 닫을 때 지운다 |
| Swing `AiConfirmationDialog` | `TEXT_CHANGE`면 제목 "바뀌는 글(- 지움, + 넣음)", 첫 줄 "…쿼리 창의 글을 바꾸려고 합니다. 실행하거나 저장하지 않습니다.", 기본 정책의 묻는 이유 "쿼리 창의 글을 바꾸는 도구는 실행 전에 묻습니다(기본값, 권한 정책에서 묻지 않게 할 수 있음)", 지운 줄·넣은 줄을 결과 표의 지운 행·넣은 행 색(`Chromite.Table.removedBackground`/`addedBackground`)으로 칠함 |

- **창 ID**: 창 객체마다 처음 볼 때 `w1`, `w2`…를 정한다(약한 참조, 닫힌 창은 잊음). 탭 위치는 닫거나 옮기면 바뀌고 제목은 겹칠 수 있어서다. `window`를 빼면 활성 창
  (활성 창이 없고 창이 하나면 그 창), ID가 맞지 않으면 제목이 하나로 정해질 때만 받는다. 못 찾으면 열린 창의 ID와 제목을 오류에 적는다.
- **읽기**(`getQueryWindowText`): `part=statement`는 "이 쿼리에 대해 묻기"와 같은 파서(`SQLScriptParser.extractQueryAtPos`, `AiAssistantPanel.findStatementAtCaret`)이고
  연결이 연결되어 있지 않으면 전체 글(`part: all`로 알림)이다. `maxChars`를 넘거나 결과가 도구 결과 한도를 넘으면 앞부분만 남기고 `truncated`와 안내를
  넣는다(위 "쿼리 창 글의 크기").
- **고치기**(`editQueryWindow`): `insert`(커서, 빈 글이면 INVALID), `replaceSelection`(선택이 없으면 오류: insert나 replaceAll을 쓰라고 알림, 빈 글이면 선택 삭제),
  `replaceAll`. 결과의 `window`는 고친 뒤의 창(저장 안 됨, 새 글 선택)이다. 줄 바꿈은 문서 형식(`\n`)으로 바꾸고 저장할 때 파일의 줄 바꿈으로 돌아간다. `beginAtomicEdit`/`endAtomicEdit`로 묶어 Ctrl+Z 한 번에 되돌아간다.
  고친 뒤 그 창 탭을 앞에 두고 새 글을 선택한다(초점은 옮기지 않음: 사용자가 채팅에 쓰는 중일 수 있다). 창은 "저장 안 됨"이 되고 실행·저장하지 않는다.
  쿼리가 실행 중인 창과 편집할 수 없는 창은 거절한다. 이 검사는 미리 보기에서도 해서 확인을 묻기 전에 거절한다.
- **정책**: WRITE, `writes="none"`(DB를 바꾸지 않으므로 읽기 전용 연결 규칙과 상관없음), 연결 인수가 없어 운영 연결 규칙도 걸리지 않는다. 기본은 실행 전 확인이고
  Options > Chromite Agent > Tool Policy에서 이 도구를 "자동 실행"으로 둘 수 있다(전역 도구 규칙, 판정 순서 5). 확인 대화상자의 "이 연결에서 항상 허용"은 연결이 없어
  보이지 않는다.
- **미리 보기**: 첫 줄 `@@ <창 제목> - <연결>`, 그다음 바뀐 곳마다 `@@ line N`(고친 뒤 글의 줄 번호)과 앞뒤 2줄의 바뀌지 않은 줄, `- `/`+ ` 줄. 줄 차이는 쿼리 재구성에
  쓰는 Myers 차이(`com.seizia.chromite.model.sql.Diff`)로 구하고, 앞뒤의 같은 줄을 먼저 잘라 바뀐 부분만 비교한다. 바뀐 줄이 합쳐 5,000줄을 넘으면 비교하지 않고 지운 줄과
  넣은 줄을 그대로 보이고, 미리 보기는 2,000줄에서 자르고 남은 바뀐 줄 수를 적는다.
- **감사**: 세 도구 모두 다른 도구처럼 실행기가 감사 기록에 남긴다(MCP로 붙은 외부 에이전트가 사용자의 글을 읽는 것 포함, 위 "감사 기록"). 기록에는 인수만 있고 읽은 글은 없다.
- **도구 수**: MCP `tools/list`는 101개(READ 75, WRITE 21, DANGEROUS 5)다. 채팅은 연결 인수가 없는 도구라 늘 보낸다(`AIAgentToolSelection`). 사이트의 지원 범위 페이지는
  Agent 도구 수를 말하지 않아 고치지 않았다.

#### 확인 (2026-11-08, `chromite/agent-panel-2`)

빌드한 Swing 제품을 개인 작업 공간·데이터 폴더로 띄우고, 가짜 Messages API·Responses API(로컬, 스크립트로 정한 도구 호출, 사용량 보고)를 제공자 주소로 두어
앱 안의 시험 에이전트(Attach API, Swing 객체를 직접 다룸, 화면 좌표·OS 입력 없음)와 Python MCP 클라이언트로 확인했다. 한국어 다크, 영어(`-nl en`), 화면 배율 150%.

| 시험 | 결과 |
|---|---|
| 모델 선택 | 목록: 제공자 제목(굵게) 아래 모델(들여 씀), 설정되지 않은 Ollama에 "설정 필요", 끝에 "모델 이름 직접 입력". 닫힌 콤보 "Anthropic Claude · claude-sonnet-5-5"와 같은 도구 설명. 모델을 고르면 대화의 엔진·모델이 바뀜, 취소(Esc)·제목은 대화의 모델로 되돌림, "설정 필요"는 Options의 Chromite Agent 페이지를 엶, 직접 입력(제공자 + 이름)은 대화와 목록에 들어감. 보내기 줄 왼쪽에 글자 폭만큼, 좁은 창에서는 줄임표 |
| 대화 기록 | 최근 순 3개, 지금 대화 굵게 + 체크, 거르기("인덱스") → 1개 → Enter로 그 대화, 위·아래 화살표, Esc로 닫힘, × → 삭제 질문(취소 기본) → 취소하면 목록이 다시 열리고 거르기에 초점, 삭제하면 목록에서 빠짐, 지금 대화를 지우면 가장 최근 대화 |
| 편집기 도구(채팅) | `listQueryWindows`(w1, 선택 범위), `getQueryWindowText`(연결 없으면 statement → all, 선택), `editQueryWindow` 넣기: 확인 대화상자 제목 "바뀌는 글", 지운 줄·넣은 줄 색, 거부 → 글 그대로, 허용 → 넣은 글 선택·저장 안 됨 표시, Ctrl+Z(`undoLastAction`) 한 번에 원래 글. 선택 없음 `replaceSelection` → 묻기 전에 오류. `replaceAll`의 줄 차이. Tool Policy 전역 규칙 AUTO → 묻지 않고 고침(감사 `global rule for editQueryWindow`) |
| 편집기 도구(MCP) | `tools/list` 101개(READ 75, W 21, D 5), 세 도구의 한국어 제목과 `readOnlyHint`. `listQueryWindows`·`getQueryWindowText`가 감사 기록에 `client: MCP`로 남음. PostgreSQL에 연결된 창에서 `part=statement`가 커서의 둘째 문장만(시작 16, 끝 52). MCP `editQueryWindow` → "외부 에이전트(MCP)가 쿼리 창의 글을 바꾸려고 합니다" 확인 → 거부 → `isError` |
| 후속 39 | 상태 줄 "토큰: 입력 14,863(캐시 100), 출력 50"(영어 "Tokens: 14,418 in (100 cached), 50 out"), 도구가 있는 차례는 요청들의 합. 가짜 API가 받은 요청에 `temperature` 없음(Anthropic·OpenAI 모두). 없는 모델: "Anthropic request failed: model: claude-does-not-exist-9 (not found, HTTP 404)", OpenAI "… does not exist or you do not have access to it. (not found, HTTP 404)" |

### 설정 (Tools > Options > Chromite Agent)

| 탭 | 내용 |
|---|---|
| Providers | 제공자(Anthropic Claude, OpenAI, Google Gemini, GitHub Copilot, Ollama, vLLM)마다 API 키(Ollama 제외, vLLM은 "선택", Copilot은 GitHub 토큰), 기본 URL(Copilot은 없음, OpenAI는 호환 엔드포인트, Ollama는 호스트, vLLM은 자리 표시 `http://localhost:8000/v1`, Gemini는 기본값이 보임), 기본 모델, Test. vLLM의 Test는 모델 목록 뒤에 그 모델로 도구 호출이 되는지도 확인한다(아래 "Chat Completions 엔진"). 키 입력란은 늘 비어 있고 "저장됨" 안내만 보인다(키를 화면에 다시 보이지 않음). 새 키를 넣을 때만 바꾸고, "제거"로 지운다. Test는 저장하지 않은 값으로 모델 목록을 받아 보고 받은 목록을 채팅 모델 선택에 남긴다. 저장은 OK에서 바뀐 제공자만 `AIAgentProviders.saveProperties`(설정 파일 `ai-configuration.json`에는 키가 없고 OS 보안 저장소에만, 위 "API 키 저장". 보안 저장소가 키를 저장하지 못하면 그 이유를 알리고 아무것도 저장하지 않음) |
| Tool Policy | 맨 위에 늘 보이는 규칙 3개(운영 연결은 쓰기·위험 막힘, 읽기 전용 연결은 어떤 규칙으로도 바꿀 수 없음, 위험 도구 자동 실행은 연결 하나·도구 하나 규칙으로만). 규칙 대상(모든 연결 = 기본값, 또는 연결 하나, 운영 연결은 "(운영)" 표시), 분류별 규칙 3개(폭이 모자라면 이름과 콤보가 함께 다음 줄로), 도구 필터, 도구 표(도구, 그룹, 분류, 규칙: 상속/자동 실행/실행 전 확인/막음, 실제 권한). 실제 권한은 저장 전 규칙으로 `AIToolPolicy.resolve(Settings, …)` 판정(읽기 전용 연결이면 "실행 안 함", 권한이 다른 쓰기·위험 호출도 함께, 위 "보이는 권한"). OK에서 `setSettings` |
| MCP Server | 사용 여부, 포트(OK에서 저장하면 서버가 바로 시작·중지·재시작), 상태(실행 중/중지/오류), 주소, 토큰(가림·보기·복사·다시 만들기는 묻고 즉시), Claude Code 명령(`<CHROMITE_MCP_TOKEN>` 자리 표시, 복사) |
| Audit Log | `readRecent(2000)`을 작업에서 읽어 표(시각, 클라이언트, 도구, 분류, 연결, 정책, 결과, ms), 글자·클라이언트·결과로 거르기, 고른 기록의 JSON 전체, 파일 경로 |

회사 정책이 정한 것은 잠겨 보인다: 허용하지 않은 제공자의 양식, 상한이 있는 도구의 규칙, 끈 MCP 서버. Agent를 끄면 페이지가 없다([company-policy.md](company-policy.md) "사용자에게 보이는 것").

#### 설정 열기 (2026-11-08)

- Chromite Agent 창의 도구 막대 설정 단추와 공급자 미설정 안내의 설정 단추는 Options를 Chromite Agent 페이지로 연다(전에는 첫 페이지 General).
  `AiAssistantPanel.Host.openOptions(OptionsDialog.PAGE_AGENT)` → `OptionsDialog.open(owner, pageId)`. 페이지는 화면 이름이 아니라 식별자(`agent`)로 고른다
  ([swing-options.md](swing-options.md) "목록, 찾기, 페이지 열기").
- 모델 선택의 "설정 필요" 항목(앱 변경 #14, 위 "채팅 도구 창")도 같은 경로로 열었다. 2026-11-13(#110) 이 항목을 지웠다: 제공자 콤보에서 설정되지 않은 제공자를
  고르면 설정 안내의 톱니 단추(같은 경로)가 보인다.
- 새 대화상자의 Agent 페이지는 첫 탭 Providers를 보인다. 미설정 안내에서 열 때 필요한 탭이 이것이라 하위 탭을 따로 고르는 식별자는 두지 않았다.
- Providers 양식은 자기 폭(입력란 28자)을 지킨다. Options 창이 넓어져 입력란이 오른쪽 끝까지 늘어나던 것.

### Query Library 기준값 편집

Query Library 쿼리 창 머리말의 Parameters… 옆 "Thresholds…"/"기준값"(개수 표시). 표(열, 경고, 위험, 범위 any/all/max/min/sum/count, 표시 이름)를 고치고, 조건은
평가기와 같은 문법(`<연산자> <값>`)만 받는다. 기준값은 Swing 파서가 모르는 머리말 줄(`QueryLibraryItem.getExtraHeader()`)로 보관되므로, 저장할 때 파일의 모르는 머리말에서
`@threshold` 블록만 바꾸고 다른 줄은 그대로 둔다. Swing 파서·항목 클래스에 필드를 더하지 않았다(형식의 주인은 에이전트 도구 `LibraryReader`).

### 계약과 다른 점

- **채팅은 `AIAssistantImpl`/`AIChatSession`을 거치지 않는다.** 위 표의 "채팅의 도구 호출" 행은 기존 채팅 경로를 적었지만, 그 경로는 QM 대화 저장소, 할당량, DB 문맥 스냅숏
  (`AIDatabaseContext`, 연결과 논리 데이터 소스를 만든다)을 함께 쓴다. 에이전트 채팅은 연결을 도구 인수로 넘기고 정책·확인·감사는 실행기가 하므로, 실행기를 직접 부르는
  작은 실행기(`AIAgentChatRunner`)를 두었다. 실행기에 채팅 문맥(null)을 넘기지 않는 대신 `connection` 인수를 채운다. 기존 `AIAssistantImpl.callFunction` 경로는 그대로다.
- **데이터베이스 문맥은 시스템 프롬프트로 알린다.** `database` 인수의 뜻이 도구마다 달라(인스턴스 선택, 필터) 자동으로 넣지 않았다.
- **설정 화면은 탭 하나("Chromite Agent") 안의 하위 탭 4개다.** 옵션의 위 탭 줄이 넘치지 않게 했다.
- **Ollama**: 엔진이 응답의 첫 도구 호출만 돌려준다(1단계 "엔진"). 이 PC에 Ollama가 없어 실행해 보지 못했다.
- `AIToolPolicy`에 공개 메서드 2개를 더했다(위 "구성").

### 확인 (2단계, 2026-11-07)

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS, `java tools/jre/BundleJre.java windows-x64`, `python tools/rename/gate.py`
ALL GATES PASSED. 회귀 테스트는 요청되지 않아 실행하지 않았다.

유료 API 키가 이 PC에 없어 실제 LLM은 부르지 않았다. 로컬 가짜 Messages API(스크립트로 정한 응답: 도구 호출 → 결과 → 다음 도구, SSE 스트림, 조각마다 지연)를
Anthropic 제공자의 기본 URL로 두고, 빌드한 Swing 제품을 개인 작업 공간으로 띄워 EDT 시험 에이전트(공개 Swing API로 단추·입력란 조작, 창만 그림)로 시험했다.
연결: PostgreSQL 17의 시험 DB `chr_ai_agent_chat`에 개발용, 수동 커밋 종류(자동 커밋 끔), Production 종류 3개. Ollama는 설치되어 있지 않아 시험하지 않았다(설치하지 않음).

| 시험 | 결과 |
|---|---|
| 제공자 설정 | Options > AI Assistant > Providers에 키·기본 URL 입력 → Test "Connected: 3 models available". `ai-configuration.json`에는 기본 URL·모델만 있고 키는 없다(작업 공간 전체 검색 0건). 앱을 다시 시작한 뒤에도 채팅이 동작(키를 보안 저장소에서 읽음), 입력란은 "저장됨" 안내만. **2026-11-07 정정**: 이때 키는 실제로는 `.metadata/.plugins/org.eclipse.core.runtime/.settings/com.seizia.chromite.ui.swing.prefs`에 평문으로 있었다("작업 공간 전체 검색 0건"은 틀린 기록이다). 위 "API 키 저장"에서 고쳤다 |
| 대화 + Allow | READ `getServerInfo`·`listTables`(자동 실행) → WRITE `runSql INSERT` 확인 대화상자(도구, 쓰기 배지, 연결, 요청한 곳, 이유, 실행할 SQL, 인수) → 허용 → 행 1개 들어감(DB 확인), 모델의 Markdown 답(제목, 목록, 표, SQL 코드 블록)과 도구 카드 3개 |
| Deny | 같은 흐름에서 거부 → 카드 "거부됨 - Denied by the user", 모델이 거부를 받아 "nothing changed" 답, DB에 행 없음 |
| 열린 트랜잭션 | 수동 커밋 연결에서 `runSql` 허용 → 카드 "트랜잭션 열림" → `commitTransaction`이 "열린 트랜잭션" 대화상자(Commit / Roll Back / Cancel, 기본 Cancel). 영어 실행에서 Commit → 행이 커밋됨, 한국어 다크 실행에서 롤백 → 행 없음(DB 확인) |
| 항상 허용 | 확인 대화상자에서 "Always allow \"Run SQL\" on \"Chat PG\"" + 허용 → `tool-policy.json`에 `chr-chat-pg`의 `runSql: AUTO`. 다음 대화의 같은 `runSql`은 묻지 않고 실행 |
| MCP | 설정에서 MCP 서버를 켜고 Python MCP 클라이언트(`urllib`, 토큰은 작업 공간 파일)로 `runSql INSERT` 호출 → 실행 중인 앱에 "외부 에이전트(MCP)" 확인 대화상자 → 허용 → 클라이언트가 `updateCounts [1]`을 받음 |
| 편집기 연결 | MCP `openInEditor`(연결, SQL, 제목) → "AI suggestion.sql - Chat PG" 쿼리 창이 열림(실행 안 함) |
| Ask AI | 그 쿼리 창 편집기 메뉴 "Ask AI About This Query" → 새 대화, 연결 Chat PG, 데이터베이스 `chr_ai_agent_chat`(쿼리 창 문맥), 문장이 SQL 코드 블록으로 감 |
| 중지 | 긴 스트림 중 중지 → 상태 "Stopped.", 글이 멈추고 입력이 다시 가능 |
| 기준값 | Query Library 쿼리 창의 "기준값(1)…" → 경고 값 고침 + 새 기준값(scope max, 한국어 표시 이름) → 저장. 파일의 `@threshold` 블록 2개, 다른 머리말 그대로. MCP `getLibraryQuery`가 두 기준값을 읽고 `runMonitoringChecks` 판정 |
| 감사 기록 | 위 호출이 모두 보임(클라이언트 CHAT/MCP, 정책 AUTO/CONFIRM, 결과 완료/거부됨), 거르기 동작 |
| 언어·테마 | `-nl en` 라이트, OS 기본(한국어) 라이트·다크. 글자 잘림 없음, 다크에서 Markdown·카드·대화상자 색이 테마를 따름 |

시험 중에 찾아 고친 것: Markdown 가로줄 정규식이 클래스 초기화에서 실패(모델 글이 안 보임), 코드 블록이 좁은 창에서 가로 스크롤 막대에 가려짐(줄 바꿈으로),
설정 후에도 "제공자를 설정하세요" 안내가 남음(AI 설정 변경 이벤트로 갱신), 연결을 고를 때 데이터베이스가 비어 있음(쿼리 창 문맥의 기본값으로), 테마를 바꿔도
Markdown 글자색이 그대로(외형 값을 따르게).

### 실제 API 확인 (2026-11-08)

사용자가 임시 Claude API 키를 시험 빌드(devel `2bf537048a`)에 넣은 뒤 실제 Anthropic API로 처음 확인했다. 데이터 폴더와 작업 공간은
사본으로 쓰고, 화면은 앱 안의 시험 에이전트(Attach API, Swing 객체를 직접 조작, 화면·키보드 입력 없음)로 조작했다.
모델은 사용자가 정한 `claude-sonnet-5-5`, 연결은 PostgreSQL 17의 시험 DB `chr_agent_real_api`(테이블 2개, 5행·12행). API 요청은 모두 21번이다.

| 시험 | 결과 |
|---|---|
| 첫 요청 | 사용자 설정 그대로 모든 요청이 "Anthropic request failed: \`temperature\` is deprecated for this model."로 실패(아래 1). 사본의 설정에 `ai.useServerDefaultTemperature: true`를 넣어 우회하고 나머지를 시험했다 |
| 대화 | 한국어·영어 질문 모두 답이 스트리밍되어 끝남. 토큰·사용량 표시는 없다(`AIAgentChatRunner.StreamCollector.usage`가 받지만 보이지 않음). 2026-11-08 고침: 차례가 끝나면 상태 줄에 보인다(위 "채팅 도구 창") |
| 읽기 도구 | "public 스키마의 테이블과 정확한 행 수" → `listTables`, `countRows` 2번(자동 실행, 카드 3개) → 표에 5·12(psql과 같음) |
| 쓰기 + 거부 | `insertRows` 확인 대화상자(쓰기 배지, 실행할 내용, 인수, 기본 단추 Deny에 초점) → Deny → 카드 "거부됨", DB 그대로(psql 5행) |
| 쓰기 + 허용 | 같은 요청에 Allow → 1행 들어감(psql 6행), 자동 커밋 연결이라 `transactionOpen: false`, 열린 트랜잭션 없음(`pg_stat_activity`) |
| 수동 커밋 | 연결의 자동 커밋을 끔 → `insertRows` 허용 → `transactionOpen: true`, 다른 세션에서 행이 안 보이고 에이전트 세션은 `idle in transaction`. `rollbackTransaction`이 "Open Transaction"(Commit / Roll Back / Cancel, 기본 Cancel) → Roll Back → 행 없음, 트랜잭션 없음 |
| 운영 연결 | 연결 종류를 Production으로 → `insertRows` BLOCKED("production connection …"), DB 그대로 |
| 중지 | 긴 답 중 중지 → 글은 멈췄지만 상태가 "Stopping…"으로 약 20초 남고 그동안 보내기가 안 됨(아래 2). 오류 대화상자 없음, 끝난 뒤 다시 보낼 수 있음 |
| API 오류 | 없는 모델 이름 → 대화에 "Anthropic request failed: model: claude-does-not-exist-9"(404 `not_found_error`의 문구). 키 없음. 2026-11-08 고침: 404 응답의 글에 "not found"가 없으면 "(not found, HTTP 404)"를 덧붙인다(`AIHttpUtils.parseOpenAIStyleErrorMessage`, 모든 엔진). OpenAI의 "The model … does not exist …"도 같다 |
| 감사 기록 | 도구 호출 9건이 정책(AUTO/CONFIRM/BLOCKED)과 결과(SUCCESS/DENIED/BLOCKED)로 남음. 트랜잭션 질문의 답(Roll back)은 없었다(아래 3) |
| 키 | 사본 작업 공간·데이터 폴더·로그·증거 파일에서 `sk-ant-` 0건 |

찾아 고친 것:

1. **temperature**: 설정 파일에는 늘 `gpt.model.temperature: 0.0`이 저장되고(`BaseAIEngineProperties.temperature`), `useServerDefaultTemperature`가 없으면
   `getRequestTemperature()`가 그 값을 돌려주어 요청마다 `temperature: 0.0`이 갔다. 지금의 Claude 모델은 이 매개변수가 있으면 요청 전체를 거부한다. Chromite 화면에는
   temperature를 정하는 곳이 없으므로(`setTemperature` 호출 없음), `AnthropicProperties.getRequestTemperature()`가 명시적으로 정했을 때만 값을 돌려주게 했다.
   고친 빌드에서 사용자 설정 그대로(우회 없이) 요청이 성공했다. OpenAI 엔진도 같은 기본값을 보내지만(`OpenAIProperties.getTemperature`는 전역 설정값) 키가 없어
   확인하지 못했다(아래 "위험과 남은 일").
2. **중지가 답이 끝날 때까지 기다림**: 중지하면 실행기는 스트림 대기를 끝내고 엔진을 닫는데, `MonitoredHttpClient.close()`의 `HttpClient.close()`는 진행 중인
   요청이 끝날 때까지 기다린다. 받는 중인 응답을 먼저 닫는 코드는 콜백 스레드의 `ThreadLocal`만 보아 작업 스레드에서 닫을 때는 아무것도 닫지 않았다. 그래서
   모델이 답을 다 쓸 때까지(약 20초) 받기가 이어지고(그만큼 과금), 화면은 "Stopping…"이었다. `close()`가 `HttpClient.shutdownNow()`로 진행 중인 요청을 먼저 끝내게
   했다. 엔진을 닫는 곳(`AIAgentChatRunner`, `AIEngineResponseConsumerImpl`, 모델 목록·`generateText`의 try-with-resources)은 모두 응답을 다 받았거나 사용자가
   멈춘 뒤다. 고친 빌드에서 같은 시험: 중지 후 250 ms 안에 "Stopped.", 보내기 단추가 돌아옴.
3. **감사 기록에 트랜잭션 답이 없음**: `rollbackTransaction`은 READ(AUTO)라 기록이 `permission: AUTO`, `outcome: SUCCESS`뿐이었고, 사용자가 "Open Transaction"
   질문에 Roll back을 고른 것은 결과 JSON(`transactionsBeforeCall`)에만 있었다. 실행기가 감사 기록에도 같은 답을 넣는다(위 "감사 기록"). 고친 빌드에서 수동 커밋
   연결에 `insertRows`(허용) → `rollbackTransaction`(Roll Back)을 실행기로 직접 불러 확인: 기록에 `"transactionsBeforeCall":{"action":"ROLLED_BACK","count":1}`.

## 1b단계 도구 (2026-11-08)

1단계에서 미룬 도구를 같은 카탈로그·정책·감사·읽기 전용 보호로 더했다(위 카탈로그의 단계 "1b"). MCP `tools/list`는 96개(READ 73, WRITE 19,
DANGEROUS 4)다. 표시 이름은 `model.ai.tools`의 `OSGI-INF/l10n/bundle*.properties`(영어·한국어), 도구 ID와 모델에 주는 설명은 영어다.

### SQL Server Agent 작업 (`AgentJobTools`)

- 모델은 #83의 `ext.mssql` `model.agent`다(브리프의 `model.admin`이 아니다: [swing-sqlserver-agent.md](swing-sqlserver-agent.md) "모델은 `ext.mssql`에 둔다").
  목록·기록은 `SQLServerAgentManager.readJobs`/`readHistory`, 정의는 `SQLServerAgentJobDefinition.load`, 서비스 상태는 `SQLServerAgent.readState`,
  바꾸는 문은 `SQLServerAgentManager.startJobStatement`/`stopJobStatement`/`enableJobStatement`, 실행은 `SQLServerAgentManager.execute`(격리 연결, 한
  트랜잭션, 커밋)다. Swing 에이전트 메뉴와 같은 T-SQL이 확인 대화상자에 보인다.
- 읽기는 msdb 도움말 프로시저라 에이전트 역할(SQLAgentUserRole·ReaderRole·OperatorRole)이면 된다. 모델의 읽기 메서드가 DBeaver 세션을 받으므로
  **메타데이터 세션**에서 읽는다(탐색기 에이전트 노드와 같다). 처음에는 유틸 세션(연결의 Main 문맥)에서 읽었는데, 수동 커밋 연결(운영 종류)에서
  `sp_help_job`이 사용자 Main 문맥에 트랜잭션을 열어 앱을 닫을 때 "커밋하지 않은 트랜잭션: MSSQL PROD (Main)"이 떴다. 메타데이터 세션으로 바꾼 뒤
  같은 호출 후 질문 없이 닫혔다. 에이전트 격리 문맥(JDBC 직접)은 DBeaver 세션을 줄 수 없고, 세션 문장을 쓰면 쿼리 관리자가 에이전트 문맥의
  트랜잭션을 따로 세게 되어 쓰지 않았다.
- 시작·중지는 에이전트 서비스에 보내는 요청이라 되돌릴 수 없다. 그래서 수동 커밋 연결에서도 에이전트 트랜잭션에 넣지 않고 모델이 바로 커밋한다
  (SQL Server 백업 도구와 같다). 정책은 다른 WRITE 도구와 같다(기본 확인, 운영 연결 막힘, 읽기 전용 연결 실행 안 함).
- 서버가 "이미 실행 중"·"실행 중이 아님"에도 "에이전트에 알릴 수 없음"과 같은 오류 번호(22022)를 내어 모델의 오류 분류가 "에이전트가 멈춤"으로
  잘못 알린다. 그래서 실행 전에 작업 상태와 서비스 상태(`canRunJobs`)를 보고 정확한 이유를 돌려준다. 사용 설정은 msdb만 바꾸므로 에이전트가 멈춰도 된다.
- 상태·결과 이름은 모델의 표시 이름(화면 언어)과 코드(`lastRunOutcomeCode`, `outcomeCode`)를 함께 낸다. 일정 설명은 서버 글(`Every day at 30000`처럼 시각이
  hhmmss 수)이라 `activeStartTime`·`activeEndTime`(HH:MM:SS)을 더했다.

### 확인하지 못한 것을 말하기

상태·성능 뷰는 꺼져 있거나 이 로그인에 숨긴 것을 오류 없이 빈 행으로 답하는 일이 많다(MariaDB의 `performance_schema` 기본값 OFF, PostgreSQL의
`track_functions`, 다른 사용자의 세션, 카탈로그의 보이지 않는 객체). 빈 행은 "문제 없음"으로 읽히므로, 진단 도구는 **빈 행을 "없다"는 뜻일 때만** 준다.

- 원천 확인은 `diag/sourceChecks.sql`에 DB 종류별로 이름을 붙여 모아 둔다. 진단 스크립트는 `-- @source: place counters`로 문장마다(첫 문장 앞이면 그 DB
  종류의 모든 문장에) 확인을 고른다. 확인 문장은 원천이 멀쩡하면 행을 주지 않고, 문제가 있으면 문제마다 한 행(`result`, `reason`)을 준다.
- `DiagnosticSqlTool`이 문장 전에 확인을 적은 순서대로 돌린다. 한 호출 안에서 같은 확인은 한 번만 돌린다.
  - `notChecked`: 그 문장은 돌리지 않는다. 행 자리에 `{"notChecked": true}`가 온다.
  - `incomplete`: 문장은 돌리고, 행이 다가 아니라고 말한다.
  - 확인 문장이 실패하면(권한 없음) `incomplete`로 "행이 다가 아닐 수 있다"와 서버의 오류, 필요 권한을 적는다.
  - 저장점이 없는 PostgreSQL 계열 서버(Redshift, Materialize, RisingWave)에서는 확인을 보내지 않고 `incomplete`로 확인하지 않았다고 적는다. 거기서는
    실패한 확인이 트랜잭션을 중단시켜, 확인이 없으면 답할 문장까지 실패한다.
- 답의 맨 앞에 `notChecked`와 `incomplete` 목록이 온다. 한 항목은 `parts`(문장 이름)와 `reason`이고, 같은 이유는 한 번만 적는다(`DiagnosticReport`).
  권한이나 버전 때문에 실패한 문장도 `notChecked`에 들어간다(행 자리의 `error`·`requires`는 그대로다). 비어 있으면 목록이 없다.
- 답한 문장이 하나도 없고 실패한 문장이 있으면 도구 호출이 오류로 끝난다. 확인에서 막힌 문장만 있으면 오류가 아니라 이유를 담은 답이다.
- 이름을 잘못 준 테이블·스키마·객체·권한 주체도 `notChecked`다. "인덱스가 없다"와 "그런 테이블이 없다"는 다르다.
- `getBlockingChain`은 볼 수 없는 세션이 있으면 "블로킹 없음"이라고 하지 않고 "이 로그인이 볼 수 있는 세션 가운데는 없다"고 한다. `getObjectDependencies`는 끝까지
  따라가지 못한 객체를, `getRoutineSource`는 원문이 없는 객체(테이블 등)를 말한다.
- `listAgentJobs`와 작업을 고르지 않은 `getAgentJobHistory`는 자기 작업만 볼 수 있는 로그인(`SQLAgentUserRole`)이면 `incomplete`로 말한다.
- 뷰의 성질이라 늘 그런 것은 `@note`로 말한다(계획 캐시에서 밀려난 문장, MariaDB `INNODB_LOCKS`는 기다리는 잠금만, `ALL_TAB_PRIVS`의 범위).
- MCP 지시문과 상태 점검 플레이북이 이 두 목록을 사용자에게 전하게 한다.

| DB | 원천 확인 |
|---|---|
| SQL Server | `VIEW DEFINITION`, 다른 로그인·데이터베이스 파일이 보이는지, `VIEW DATABASE STATE`, system_health 세션, Query Store의 상태·수집 방식·대기 수집, 객체·스키마·주체의 존재, 숨긴 원문 |
| PostgreSQL | 다른 사용자의 세션(`pg_read_all_stats`), `track_counts`, `track_functions`, `track_activities`, `pg_stat_statements`와 그 `track`, `logging_collector`, `pgstattuple`, `pg_cron`과 행 보안, 접속할 수 없는 DB, 관리자 전용 설정, 열 통계를 읽을 권한과 ANALYZE 여부, 객체의 존재 |
| MySQL·MariaDB | `performance_schema`와 그 소비자·계측, `PROCESS`, 전역 `SELECT`·`TRIGGER`·`EVENT`와 `mysql` 데이터베이스의 `SELECT`, 이벤트 스케줄러, 고른 데이터베이스, 객체의 존재 |
| Oracle | `V$INDEX_USAGE_INFO`(인덱스 사용 추적), `TIMED_STATISTICS`, 다른 스키마를 볼 권한, 스케줄러 작업을 볼 권한, 객체의 존재 |

**잠금 대기와 실행 시간**: 비싼 문장 목록에서 잠금을 오래 기다린 문장은 느린 문장처럼 보인다. 서버가 따로 세는 곳에서는 나눠 보여 준다.

| DB | `getTopQueries`·`getRoutineStats` |
|---|---|
| MySQL 8.0.28+ | `total_lock_wait_ms`(`SUM_LOCK_TIME`: 행 잠금)와 `total_run_ms`(그것을 뺀 시간). CPU 시간이 없으므로 `sortBy=cpu`는 `total_run_ms` 순이다. 메타데이터 잠금을 기다린 시간은 걸린 시간에만 든다고 `notes`에 적는다 |
| MariaDB, 8.0.28 전 MySQL | 행 잠금을 기다린 시간을 따로 세지 않아 두 열이 없고, `notes`에 걸린 시간에 들어 있다고 적는다([performance-report.md](performance-report.md) "MariaDB의 행 잠금 대기"). `sortBy=cpu`는 걸린 시간 순이다 |
| Oracle | `total_lock_wait_ms`(`APPLICATION_WAIT_TIME`: 대부분 행·테이블 잠금) |
| SQL Server 계획 캐시 | `total_wait_ms`(걸린 시간 − CPU). 무엇을 기다렸는지는 캐시가 구분하지 않는다 |
| SQL Server Query Store | `lockWaits`: 잠금을 기다린 쿼리(`sys.query_store_wait_stats`, 2017+) |
| PostgreSQL | 나눌 수 없다고 `notes`에 적는다 |

MySQL·MariaDB의 전역 권한은 이름을 주지 않은 `SHOW GRANTS`로 본다. 켜진 역할과 그 역할이 받은 역할의 권한도 여기에 나온다.
`information_schema.USER_PRIVILEGES`는 `mysql` 데이터베이스를 읽을 수 있는 로그인에게 다른 계정의 행도 주고, 역할로 받은 권한은 알 수 없다.
일부 데이터베이스에서 거둔 권한(MySQL의 `REVOKE` 행, MariaDB의 `DENY` 행)은 전역 권한으로 치지 않는다.

`checkDiagnosticAccess`의 권한과 도구의 짝은 도구가 실제로 읽는 뷰를 따른다. SQL Server의 인덱스 사용 통계는 데이터베이스 권한이 아니라
`VIEW SERVER STATE`(2022는 `VIEW SERVER PERFORMANCE STATE`)가 필요하다. MySQL·MariaDB의 `PROCESS`와 `performance_schema`는 `SHOW GRANTS`를 읽지 않고
서버에 직접 물어본다(뷰가 답하는지가 알고 싶은 것이다).

**꺼진 소비자·계측과 0**: MySQL·MariaDB의 `performance_schema`는 소비자(`setup_consumers`)나 계측(`setup_instruments`)이 꺼져 있어도 행을 주고 값만 0으로 둔다.
`setup_objects`가 뺀 데이터베이스도 같다. 0이 "일이 없었다"로 읽히지 않게 확인으로 가른다.

| 꺼진 것 | 0으로 남는 것 | 답 |
|---|---|---|
| `events_statements_current`(MariaDB는 기본으로 꺼짐), `thread_instrumentation`, 계측 `statement/sp/stmt` | `getRoutineStats`의 `statement_totals`(안의 문장 수, 걸린 시간, 읽은 행, 인덱스 없이 읽은 문장) | `statement_totals`만 `notChecked`. `routine`(실행 수, 합계·평균 시간)은 이 소비자와 상관없이 세어져 그대로 준다 |
| `global_instrumentation` | 모두 | `notChecked` |
| `setup_objects`에서 뺀 루틴 | `routine`, `statement_totals` | `notChecked` |
| `setup_objects`에서 뺀 데이터베이스·테이블(기본값: `mysql`, `performance_schema`, `information_schema`) | `getIndexUsage`, `getUnusedIndexes`의 `unused` | `notChecked`. 확인이 없으면 모든 인덱스가 안 쓰이는 것으로 보인다 |
| 문장 계측(`statement/%`)이 꺼짐, 시간을 재지 않음 | `getTopQueries`에서 그 종류의 문장이나 시간 | `incomplete` |

`events_statements_current`가 꺼져 있으면 서버는 문장이 어느 루틴에 속하는지 적지 않아 루틴의 합에 더하지 않는다(MariaDB 11.8과 MySQL 5.7, 8.0, 8.4의 `pfs.cc`). 문장
요약(`getTopQueries`)은 이 소비자와 `thread_instrumentation`이 꺼져 있어도 세어진다. MySQL이 기본으로 꺼 두는 `statement/sp/set` 같은 계측은 루틴 안의 `SET`·`IF`이므로 말하지 않는다.
사용자별로 계측을 끈 것(`setup_actors`)과 `setup_objects`의 `TIMED`는 확인하지 않는다.

### Oracle 진단

ORACLE LICENSE GUARD: 쓰는 것은 `V$SQL`, `V$SQL_PLAN`, `V$SQL_PLAN_STATISTICS_ALL`, `DBMS_XPLAN.DISPLAY_CURSOR`, `V$DIAG_ALERT_EXT`,
`V$DIAG_TRACE_FILE_CONTENTS`, `DBA_INDEX_USAGE`, `ALL_*`/`DBA_SEGMENTS`다. ASH·AWR(`V$ACTIVE_SESSION_HISTORY`, `DBA_HIST_*`), SQL Monitor, SQL Tuning·Access
Advisor는 쓰지 않는다(Diagnostics/Tuning Pack).

| 도구 | Oracle 구현 | 필요한 권한(없으면 도구가 이 GRANT를 알림) |
|---|---|---|
| `getActualPlan` | 첫 DML 키워드(WITH 쿼리는 첫 SELECT) 뒤에 `/*+ GATHER_PLAN_STATISTICS */`와 표지 주석을 넣어 실행하고 행을 끝까지 읽는다. 커서는 세션의 이전 문장이 아니라 표지로 `V$SQL`에서 찾는다(드라이버가 그 사이에 문장을 낼 수 있다). 사용자 힌트가 있으면 그 힌트 안에 더한다(Oracle은 키워드 뒤 첫 주석만 힌트로 읽음). `V$SQL_PLAN_STATISTICS_ALL`의 `last_*`(A-Rows는 모든 Starts의 합) → 공통 노드(`actualRows`, `executions`, `reads`, `actualTimeMs`), `DISPLAY_CURSOR('ALLSTATS LAST')` 글. 세션 설정(statistics_level)은 바꾸지 않는다. 읽기 문장은 읽기 전용 트랜잭션, 아니면 확인 뒤 롤백 | `SELECT_CATALOG_ROLE`(또는 `SELECT ANY DICTIONARY`). `DISPLAY_CURSOR`가 권한 부족을 오류가 아니라 계획 글로 내는 경우도 잡는다 |
| `getDeadlocks` | `V$DIAG_ALERT_EXT`의 ORA-00060 항목(30일) + 항목이 가리키는 추적 파일의 "DEADLOCK DETECTED" 절(교착 상태 그래프, 대기 세션과 SQL)을 `V$DIAG_TRACE_FILE_CONTENTS`에서 읽음. 한 추적 파일의 n번째 오래된 항목 = n번째 절 | `V$DIAG_ALERT_EXT`는 `SELECT_CATALOG_ROLE`로 읽을 수 없다(시험에서 ORA-00942): SYS로 `GRANT SELECT ON SYS.V_$DIAG_ALERT_EXT TO <user>`. 그래프는 `SELECT_CATALOG_ROLE` |
| `getRoutineStats` | `V$SQL`의 `PROGRAM_ID`(루틴 객체)·`PROGRAM_LINE#`(줄)로 문장별 실행 수·CPU·시간·읽기. 루틴 행은 그 문장들의 합(팩 없이 호출당 합계는 없음) | `SELECT_CATALOG_ROLE` |
| `getMissingIndexes` | 캐시된 계획(`V$SQL_PLAN`)에서 1만 행 넘는 테이블의 `TABLE ACCESS … FULL`과 그 필터 조건, `V$SQL` 읽기 수 순(Oracle 자체 인덱스 조언은 Tuning Pack) | `SELECT_CATALOG_ROLE` |
| `getUnusedIndexes` | 인덱스 사용 추적(`DBA_INDEX_USAGE`, 12.2+, 팩 없음)에 접근이 없는 비고유 인덱스, 캐시된 계획에 있는지(`in_cached_plan`), 크기. 필요 없는·겹치는 인덱스는 [index-advice.md](index-advice.md) | `SELECT_CATALOG_ROLE`(`DBA_*`) |

- `getErrorLog`의 Oracle 필요 권한 글도 같은 GRANT로 고쳤다. `probePermissions`에 `alert_log` 검사(위 GRANT)를 더하고 Oracle V$ 검사에 위 도구들을 넣었다.
- 예상 계획(`explainQuery`)과 실제 계획이 같은 해석기(`PlanParser.parseOracle`)를 쓴다. 예상 계획에도 전체 테이블 스캔 소견과 hotspots가 생겼다.
- 시간대가 있는 시각(경고 로그의 `originating_timestamp`)이 `oracle.sql.TIMESTAMPTZ@…`로 나가던 것(1단계 `getErrorLog`도 같음)을 `AgentJson`에서 고쳤다.

### SQL Server Query Store

- 도구 3개(`getQueryStoreTopQueries`, `getQueryStoreRegressions`, `getQueryStoreForcedPlans`)는 진단 SQL(`diag/*.sql`)이다. 각 도구의 첫 문장이
  `sys.database_query_store_options`이고, 후처리가 그 행을 `queryStore` 객체로 바꾼다. **꺼져 있으면** `queryStoreOff: true`와 함께 "Query Store is OFF in
  database … ALTER DATABASE … SET QUERY_STORE = ON …"을 `notChecked`(남은 행이 있으면 `incomplete`)에 적는다. READ_ONLY(저장 한도 등)·ERROR 상태와 새 쿼리를 모으지 않는 설정(`QUERY_CAPTURE_MODE = NONE`)은 `incomplete`다.
  master·tempdb처럼 옵션 행이 없는 DB는 "이 DB에는 Query Store가 없다, `database` 인수로 사용자 DB를 주라"고 알린다(시험에서 연결 기본 DB가 master였다).
- 회귀는 두 창(최근 `recentMinutes`, 그 앞 `historyMinutes`, 분 단위)의 평균 시간 비교다. 구간(interval)은 시작 시각으로 창을 정한다. `plan_changed` = 최근 창에
  앞 창에 없던 계획이 있음. 분 단위로 둔 것은 짧은 구간(1분)의 시험과 "방금 느려짐" 질문을 위해서다.
- 강제 계획은 읽기만 한다(강제·해제 도구는 없음). `plan_forcing_type_desc`(MANUAL/AUTO)는 SQL Server 2019부터 있다.
- 권한: `VIEW DATABASE STATE`(2022는 `VIEW DATABASE PERFORMANCE STATE`). `probePermissions`의 `view_database_state` 검사에 넣었다.

### whatIfIndex (PostgreSQL hypopg)

- 그 DB에 hypopg가 있으면(`pg_extension`): 예상 계획 → `hypopg_create_index(<CREATE INDEX>)` → 예상 계획 → `hypopg_drop_index`. 가상 인덱스는 백엔드
  메모리에만 있어(카탈로그·디스크 변경 없음, 다른 세션에 안 보임) READ이고 읽기 전용 트랜잭션에서 돈다. 결과: `before`, `after`, `diff`(`comparePlans`와 같은
  비교), `indexUsed`, 가상 인덱스 이름·예상 크기.
- 없으면 `available: false`와 이유: 서버에 설치되어 있지만 그 DB에 없음(`CREATE EXTENSION hypopg`는 사용자·DBA 몫, 에이전트는 확장을 만들지 않음) /
  서버에 설치되지 않음. PostgreSQL이 아닌 연결도 이유를 돌려준다.
- 공용 시험 DB(PostgreSQL 17)에는 hypopg가 설치되어 있지 않아(`pg_available_extensions`에 없음) **"없음" 경로만 시험했다**. 설치하지 않았다(브리프).

### PostgreSQL·MySQL 백업·복원 도구 (`NativeBackupTools`, 2026-11-08)

1단계에서 미룬 PostgreSQL·MySQL/MariaDB 백업(`dumpDatabase`)과 복원(`restoreDump`)이다. 이 두 도구로 MCP `tools/list`는 98개(READ 73, WRITE 20,
DANGEROUS 5)다. SQL Server의 `backupDatabase`·`restoreDatabase`(서버가 서버 경로의 파일을 씀)와 달리 **이 컴퓨터의 로컬 클라이언트 도구가 이 컴퓨터의
파일**을 읽고 쓰므로 도구를 나눴다. 쓰는 곳(`writes`)이 다르기 때문이다: 백업은 DB를 읽기만 하고 로컬 파일을 쓰므로 `writes="file"`(연결이 읽기 전용이어도
실행), 복원은 DB를 바꾸므로 `writes="database"`다. 채팅 요청에는 연결의 DB 종류에 맞는 쪽만 간다(`AgentTool.supports`).

- **분류**: `dumpDatabase` W(파일을 씀), `restoreDump` D. 둘 다 실행기(`AIToolExecutor`)를 거치므로 정책(운영 연결 막힘, 기본 확인, DANGEROUS는 전역 AUTO 불가),
  확인 대화상자, 감사 기록이 다른 도구와 같다.
- **같은 실행 경로**: Swing 백업·복원 대화상자의 모델 부분을 `model.admin`의 `NativeBackupRestore`로 옮겨 대화상자와 도구가 함께 쓴다
  ([swing-backup-restore.md](swing-backup-restore.md)). DBeaver 네이티브 도구 작업(`tasks.native`)의 설정 객체를 인수로 채우고 임시 작업에 저장한 뒤 작업 형식의
  처리기를 부른다. pg_restore 종료 코드 1(오류 있음, 로그인 실패도 같음)은 실패로 본다([swing-backup-restore.md](swing-backup-restore.md) "종료 코드 1").
- **로컬 클라이언트**: 연결의 로컬 클라이언트 설정(`clientHomeId`)만 쓴다. Swing에서는 연결 편집기의 연결 속성 &gt; 로컬 클라이언트(2026-11-08)나
  Object Explorer의 데이터베이스 &gt; Tasks &gt; Back Up… / Restore…의 로컬 클라이언트 페이지에서 고른다(대화상자는 실행할 때 연결에 저장). 설정이 없거나, 이 컴퓨터에 없는 클라이언트를 가리키거나, 도구가 그 폴더에 없으면 실행하지 않고 무엇을 하면 되는지와 이 컴퓨터에서 찾은 클라이언트 폴더를 알린다. 클라이언트를 내려받지 않는다.
  모델이 실행 파일 폴더를 인수로 고르게 하지 않았다(모델이 고른 실행 파일을 돌리는 길을 만들지 않으려는 것).
- **비밀**: 암호는 명령줄에 없다. 처리기가 PostgreSQL은 `PGPASSWORD`, MySQL은 `MYSQL_PWD` 환경 변수로 넘긴다(Swing 대화상자와 같음). 확인 요청의 미리 보기와
  결과의 `command`는 실제로 실행할 명령줄이고, 처리기 로그의 명령줄도 암호 인수를 가린다.
- **파일**: 절대 경로만 받는다. 백업은 있는 경로를 거부하고(덮어쓰지 않음, MySQL 처리기도 같은 규칙) 그 폴더가 있어야 한다. `${…}` 변수는 받지 않는다(확인한
  명령과 실행하는 명령이 같도록). 복원의 PostgreSQL 형식은 파일에서 알아낸다: `toc.dat`가 있는 폴더 = directory, 머리 `PGDMP` = custom, 257바이트의
  `ustar` = tar, 그 밖 = plain(psql). `dumpFormat` 인수로 바꿀 수 있다. 파일은 사용자가 허락한 뒤에만 보므로, 인수가 없으면 확인 요청에 두 도구의 명령줄을 모두 보인다
  (아래 "묻기 전에 보지 않는 경로").
- **진행**: 채팅에서는 도구가 1초마다 `AIToolCallContext.reportProgress`로 지난 시간, 백업 파일 크기(directory 형식은 폴더 합계), 도구 출력의 마지막 줄을
  알리고 도구 카드가 "실행 중: 12.3 MB 씀, 0:07 지남 - pg_dump: …"처럼 보인다(숫자가 앞: 좁은 도구 창은 줄 끝을 자르고, 도구 이름은 카드 제목에 있다)(`AIAgentChat.Entry.getProgress`, 저장하지 않음, `Listener.toolProgress`).
  모니터의 `subTask`를 쓰지 않은 것은 JDBC·처리기도 `subTask`를 불러 도구가 고르지 않은 글까지 카드에 나오기 때문이다. MCP는 호출마다 JSON 응답 하나라
  (SSE 없음) 진행을 보내지 않고 결과에 `durationMs`와 도구 출력 끝부분(`log`, 60줄, 스택 추적 줄 제외)을 넣는다.
- **취소**: 채팅의 중지, MCP `notifications/cancelled`가 모니터를 취소하면 처리기가 도구 프로세스를 끝낸다. 이 호출이 만든 백업 파일(호출 전에 없던 경로)은
  지운다. 실패한 백업의 파일은 대화상자처럼 지우지 않고 오류에 경로와 크기, "쓸 수 있는 백업이 아님"을 알린다.
- **psql 일반 스크립트 복원**: `stopOnError`가 꺼져 있으면 psql은 SQL 오류가 있어도 0으로 끝난다(대화상자의 기본값과 같이 끔). 결과의 `note`가 이를 알리고
  모델이 `log`의 ERROR 줄을 보게 한다. 켜면 `-v ON_ERROR_STOP=1`(종료 코드 3 = 실패), pg_restore는 `--exit-on-error`.
- **트랜잭션 안전**: 두 도구는 다른 프로세스(클라이언트 도구)가 따로 접속하므로 사용자 세션·에이전트 문맥의 트랜잭션 방식을 바꾸거나 끝내지 않는다. 다만
  `clean`으로 복원하면 사용자의 열린 트랜잭션이 잡은 잠금 때문에 pg_restore가 기다릴 수 있다(취소하면 끝남).
- **지원 범위**: 연결이 PostgreSQL 드라이버 계열이고 서버 종류가 네이티브 클라이언트를 지원하거나(`supportsNativeClient`), MySQL/MariaDB 드라이버이고 서버가
  네이티브 클라이언트를 지원할 때(`supportsNativeClients`)다. Swing 메뉴 조건과 같은 `NativeBackupRestore.isSupported`다. 그 밖의 DB는 `unsupported`.

**확인 (2026-11-08)**: 빌드 `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS, `python tools/rename/gate.py`
ALL GATES PASSED. 회귀 테스트는 요청되지 않아 실행하지 않았다. 빌드한 Swing 제품 하나를 작업 공간 사본과 `CHROMITE_DATA`(작업 폴더)로 띄우고 MCP(Python
클라이언트)와 채팅(가짜 Messages API, 앱 안에 붙인 시험 에이전트가 Swing 구성 요소를 직접 다룸, 화면 좌표·OS 입력 없음)으로 불렀다. 클라이언트는 이 PC의
D: 드라이브에 이미 풀어 둔 PostgreSQL 17.11(`pgsql-17`)·MariaDB 11.8.9(`mariadb-11.8`) 공식 zip이다(새로 설치한 것 없음). 시험 DB는 공용 컨테이너의
`chr_agent_backup`(PG: 주문 40만 행, 스키마 `extra`, 뷰 / MariaDB: 주문 20만 행, 프로시저)과 복원 대상 `chr_agent_backup_restore`였고 끝나고 지웠다.

| 시험 | 결과 |
|---|---|
| 목록 | MCP `tools/list` 98개. `dumpDatabase`(destructiveHint false), `restoreDump`(destructiveHint true), 한국어 제목 |
| 로컬 클라이언트 없음 | 연결에 설정이 없을 때 PG·MariaDB 모두 "has no Local Client setting … Tasks > Back Up... / Restore... … Local Client page …"와 찾은 설치(없음)를 알리고 실행 안 함 |
| 인수 오류 | 상대 경로 → INVALID, 없는 DB → INVALID(연결의 DB 목록), 있는 파일 → INVALID("never overwrites") |
| 확인 | 기본 정책(CONFIRM): "Chromite Agent 도구 실행 확인"에 실제 명령줄(`pg_dump.exe --verbose --host=… --username=postgres --format=c --file … chr_agent_backup`, 암호 없음), DB, 파일, 클라이언트 폴더. 거부 → DENIED, 파일 없음. 허용 → SUCCESS, 3.6 MB, `pg_restore --list`에 스키마·뷰·테이블 데이터 |
| PG 백업 | custom, plain + `schemas=extra`(다른 스키마 없음), directory(폴더 3.6 MB), plain + `inserts`(48 MB, 약 2분) |
| PG 복원 | custom(형식 자동 인식) → 40만/1,000/1행과 뷰. 같은 파일을 `clean` 없이 다시 → pg_restore 종료 코드 1 → ERROR와 마지막 출력("multiple primary keys …"). `clean` → 성공. directory + `clean` → 성공. plain(psql) → 성공 + `note`(ERROR 줄은 `log`에), `stopOnError` → 종료 코드 3으로 ERROR |
| MariaDB | 백업 17.8 MB(`--single-transaction --routines …`, `> 파일`), `tables=customers`·`routines=false` → customers만. 복원(`mysql … < 파일`) → 20만/1,000행, 프로시저 1개 |
| 정책 | 운영 연결 `dumpDatabase` BLOCKED, 읽기 전용 연결: `dumpDatabase` 실행(파일만 씀), `restoreDump` READ_ONLY. 연결별 도구 규칙 AUTO(DANGEROUS `restoreDump`도 도구별 규칙이라 허용)는 확인 없이 실행 |
| 취소 | MCP `notifications/cancelled`(4초) → CANCELED, 만들던 파일 지움, pg_dump 프로세스 없음. 채팅 중지(5초) → 카드 "취소됨", 파일 지움 |
| 진행 | 채팅 도구 카드: "실행 중: 10.0 MB 씀, 0:05 지남 - pg_dump: \"public.orders\" 테이블의 자료를 처리 중"이 1초마다 바뀜, 끝나면 "완료, 24.8초". 영어(`-nl en`) "running: 340.0 KB written, 0:05 elapsed - …". 도구 출력은 클라이언트의 언어(한국어 OS에서 한국어) |
| 감사·비밀 | 감사 기록에 위 호출이 분류·정책·결과(SUCCESS, ERROR, INVALID, DENIED, BLOCKED, READ_ONLY, CANCELED)로 남음. 작업 공간·데이터 폴더·결과·로그 83개 파일에서 두 시험 암호 0건 |
| Swing 대화상자(옮긴 뒤) | PG 백업 "완료", 같은 파일을 `clean` 없이 복원 → "실패" + pg_restore 종료 코드 1 안내(`NativeBackupRestore`를 거친 같은 결과) |

### 확인 (1b, 2026-11-08)

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS, `python tools/rename/gate.py` ALL GATES PASSED.
회귀 테스트는 요청되지 않아 실행하지 않았다. 빌드한 Swing 제품 하나를 개인 작업 공간 사본과 `CHROMITE_DATA`(작업 폴더)로 띄우고, MCP(Python 클라이언트, 포트
47871)와 채팅(앱 안에 붙인 시험 에이전트가 `AIAgentChatRunner`를 부름, 가짜 Messages API)으로 불렀다. 확인 대화상자는 시험 에이전트가 Swing API로
눌렀다(화면 좌표·OS 입력 없음). 시험 객체: SQL Server DB `chr_agent_1b`(Query Store 1분 구간), `chr_agent_1b_qs_off`(꺼짐), 작업 `chr_agent_1b_job`(40초
대기 + 0으로 나누기 단계), Oracle 사용자 `CHR_AGENT_1B`(SELECT_CATALOG_ROLE + V_$DIAG_ALERT_EXT GRANT), `CHR_AGENT_1B_NOPRIV`(권한 없음). 끝나고 모두 지웠다.

| 시험 | 결과 |
|---|---|
| 에이전트 작업 읽기 | `listAgentJobs`: 서비스 RUNNING, 작업 1개. `getAgentJob`: 단계 2개(명령, "go to the next step"/"quit reporting failure"), 일정(사용 안 함). PostgreSQL 연결에서 부르면 "SQL Server 연결이 필요", 없는 작업은 INVALID |
| 작업 시작·중지(확인) | MCP `startAgentJob` → 앱에 "Chromite Agent 도구 실행 확인"(쓰기 배지, 실행할 SQL `EXEC msdb.dbo.sp_start_job @job_id = N'…'`, 이유 "기본값") → 허용 → 상태 "실행 중, 1 (wait)". `stopAgentJob` 허용 → "Job … stopped successfully.", 마지막 결과 취소됨. 실행 중이 아닐 때 `stopAgentJob` → "is not running … nothing to stop" |
| 사용 설정 | `setAgentJobEnabled false` 거부 → DENIED(바뀌지 않음), 허용 → `previouslyEnabled: true`, 목록에서 사용 안 함 |
| 기록 | 다시 시작해 40초 뒤 2단계 실패 → `getAgentJobHistory`(`failedOnly`): 실행 결과 "The job failed … last step to run was step 2 (fail)", 단계 2 메시지(0으로 나누기) |
| 운영 연결 | 같은 서버의 Production 종류 연결: 읽기 3개 성공, `startAgentJob` BLOCKED("production connection"). 읽기 뒤 앱을 닫을 때 트랜잭션 질문 없음(위 메타데이터 세션) |
| 감사 기록 | W 호출 7건이 `CONFIRM`/`BLOCKED`와 결과(SUCCESS 4, ERROR 1, DENIED 1, BLOCKED 1)로 남음. 비밀번호·가짜 키 문자열 0건 |
| Query Store | 상위 쿼리: `dbo.customer_total` 문장(계획 2개, 5,641회). 회귀: 인덱스를 지운 뒤 같은 쿼리 평균 2.84 → 11.03 ms(3.88배), 논리 읽기 1,392 → 5,906. 강제 계획: 지운 인덱스를 쓰던 계획을 강제 → `force_failure_count 1`, `NO_INDEX`. 꺼진 DB → `queryStoreOff` 문장, master → "Query Store가 없다" 문장, Oracle 연결 → 지원 안 함 |
| Oracle 실제 계획 | `SELECT COUNT(*) … status='OPEN' AND customer_id=7`: `TABLE ACCESS FULL` E-Rows 20 / A-Rows 6, Buffers 91, 소견 "TABLE ACCESS FULL … with filter", `DISPLAY_CURSOR` 표(Starts, E-Rows, A-Rows, A-Time, Buffers). WITH 쿼리(힌트가 CTE 안)도 모든 노드에 실행 통계 |
| Oracle 교착 상태 | 두 세션으로 ORA-00060을 만듦 → 경고 로그 항목(시각, 추적 파일 이름) + 그래프(TX 자원 2개, 세션 44·197, 각 현재 SQL) |
| Oracle 루틴·인덱스 | `getRoutineStats ORDER_REPORT`: 줄 5·6·7·9의 문장(7행은 루프 안 12회). `getMissingIndexes`: `ORDERS` 전체 스캔과 필터 `CUSTOMER_ID=:B1 AND STATUS='OPEN'`. `getUnusedIndexes`: 사용 없는 인덱스 3개, `IX_ORDERS_STATUS`가 `IX_ORDERS_STATUS_AMOUNT`의 왼쪽 접두 |
| Oracle 권한 없음 | `CHR_AGENT_1B_NOPRIV`: 실제 계획 "The statement ran, but … GRANT SELECT_CATALOG_ROLE …", 교착 상태 "… GRANT SELECT ON SYS.V_$DIAG_ALERT_EXT …", 누락·루틴 `requires`, `probePermissions`의 `alert_log`·`vdollar` 불가와 해당 도구 |
| whatIfIndex | PostgreSQL: "hypopg … not installed on this PostgreSQL server", SQL Server: "needs PostgreSQL with hypopg", `DROP TABLE`을 인덱스로 주면 INVALID |
| 채팅 | 가짜 Messages API로 SQL Server 대화(위 도구 포함 22개 호출)와 Oracle 대화(`getActualPlan`, `getDeadlocks`, `getRoutineStats`)가 정책·감사를 거쳐 실행됨 |

## 1b단계 (미룬 것)

| 항목 | 이유 |
|---|---|
| MySQL/MariaDB 누락 인덱스(`getMissingIndexes`) | 브리프(1b)에 없었다. performance_schema 다이제스트의 `SUM_NO_INDEX_USED`로 만들 수 있다 |
| hypopg가 있는 PostgreSQL에서 `whatIfIndex` 실행 확인 | 공용 시험 DB에 hypopg가 없고 설치하지 않는다(위 "whatIfIndex") |
| Query Store 계획 강제·해제, SQL Server Agent 작업 만들기·고치기 도구 | 브리프의 1b 범위 밖이다(Query Store는 읽기만, 작업은 시작·중지·사용 설정만). Swing 화면에는 작업 편집이 있다 |

2026-11-08에 SQL Server Agent 작업 도구, Oracle 진단 4개, Query Store, `whatIfIndex`를 만들었다(위 "1b단계 도구"). 같은 날 PostgreSQL·MySQL 백업·복원
도구도 만들었다(위 "PostgreSQL·MySQL 백업·복원 도구").

## 요청 크기 (후속 과제 #76, 2026-11-08)

채팅 요청마다 도구 정의 전체와 대화 기록 전체를 보내던 것을 줄였다. MCP 서버는 그대로다(`tools/list`는 연결이 정해지지 않아 늘 전체이고 기록은 MCP
클라이언트의 몫이다).

### 도구 고르기 (`AIAgentToolSelection`)

- 대화의 연결이 있으면 그 연결에서 쓸 수 없는 도구를 빼고 보낸다.
  - **DB 종류**: `AgentTool.supports(도구, DbFamily)`. 진단 SQL 도구는 SQL 자원에 그 DB 종류의 블록이 있는지(실행기와 같은 규칙), `AdminTools`는
    백업·복원 = SQL Server, `killSession` = 알려진 4종, `AgentJobTools` = SQL Server, `whatIfIndex` = PostgreSQL. 나머지(모델 계층·드라이버 계획기)는 모두.
    plugin.xml 속성으로 따로 적지 않은 것은 SQL 자원과 어긋나지 않게 하기 위해서다.
  - **정책**: 실행기와 같은 판정으로 막히는 도구(읽기 전용 연결의 DB 쓰기 도구, `AIToolPolicy.resolve`가 BLOCKED). 정적 분류로 판정한다. 호출별로
    분류가 올라가는 도구(`runSql` 등)는 정적 분류로 보내지고 실행기가 호출마다 다시 판정한다.
  - 연결 인수가 없는 도구(`listConnections`, `formatSql` 등)는 늘 보낸다. 대화에 연결이 없으면 모두 보낸다.
- 빠진 도구 ID는 시스템 프롬프트 끝에 알린다("Tools blocked on this connection are not offered: …", "Tools for other database types are not
  offered: …"). 모델이 막힌 도구를 사용자에게 설명하거나 연결을 바꾸라고 할 수 있게 하기 위해서다.
- 막힌 도구 가운데 사용자가 권한 정책에서 허용할 수 있는 것(`Selection.allowable`)에만 그 탭을 알린다(2026-12-27, 작업 773). 읽기 전용 연결과 회사
  정책은 어떤 규칙으로도 풀리지 않는데, 전에는 막힌 까닭을 가르지 않아 모델이 읽기 전용 연결에서도 권한 정책에서 쓰기를 허용하라고 답했다. 현재 연결의
  설명도 읽기 전용이면 무엇으로 풀리는지(연결 설정의 "읽기 전용 연결", 회사 정책이면 관리자)를 말한다. 전체 묶음은 도구를 거르지 않으므로 이 설명만 간다.
- 모델이 사용자에게 그대로 말하는 화면의 이름(권한 정책 탭의 길, "읽기 전용 연결")은 화면 언어로 보낸다(`AIToolsMessages`).
- ~~**"도구를 모두 보냄"**: Options > Chromite Agent > Tool Policy 맨 위 확인란(`ai_policy_send_all_tools`, 기본 꺼짐). 번들 설정
  `chromite.ai.chat.sendAllTools`.~~ 2026-11-12 지움: 제공자별 도구 묶음의 "전체"가 같은 동작이고 저장값은 그리로 옮긴다(아래 "도구 묶음").
- 2026-11-12부터 이 거르기는 최소·핵심 묶음 안에서 한다(아래 "도구 묶음").

### 기록 줄이기 (`AIAgentChat.toModelMessages`)

- 예산: 기록 글자 수 60,000자(`HISTORY_BUDGET_CHARS`, JSON·영어 기준 약 15,000토큰). 글자 수는 요청에 실제로 실리는 것과 같게 센다: 글, 함수 이름과
  인수 JSON, 결과(성공한 결과는 `AIMessage`가 "<함수> was completed.\n"을 앞에 붙이므로 함께 셈. 처음에는 빠뜨려 예산을 400~900자 넘었다).
- 차례 = 사용자 글 하나와 다음 사용자 글 전까지. 최근 2차례(`KEEP_TURNS`, 지금 차례와 그 앞)는 그대로 둔다.
- 넘으면 이 순서로 맞춘다: ① 그 앞 차례들의 도구 결과(600자 넘는 것)를 오래된 것부터 앞 300자 미리 보기 + `originalChars` + "shortened … call the tool again"으로
  바꾼다(미리 보기는 수·`true`·`false`·`null`과 두 반쪽 문자를 가르지 않게 그 앞에서 끝난다: `previewEnd`) ② 그래도 넘으면 오래된 차례를 통째로 뺀다 ③ 그래도 넘으면(최근 차례 자체가 큼) 최근 차례의 오래된 결과를 줄이되 가장 최근 결과 4개는 둔다.
- 호출과 결과는 한 메시지(`AIMessage.functionCall`)이고 차례는 통째로 빠지므로 짝이 나뉘지 않고 기록은 늘 사용자 글로 시작한다. 저장된 대화와 화면은
  그대로이고 보내는 사본만 줄인다. 줄였으면 시스템 프롬프트 끝에 "N earlier turn(s) … left out and M earlier tool result(s) were shortened …"를 붙인다.

### 크기 (2026-11-08 측정)

가짜 Messages API가 받은 요청 본문을 쟀다(바이트, UTF-8 JSON. 토큰은 대략 바이트/4). "전"은 바꾸기 전 동작(도구 96개 전체 + 기록 전체)이다. 도구 정의는
"도구를 모두 보냄"으로 잰 값, 기록은 저장된 대화에서 엔진과 같은 모양으로 다시 만든 값이다(같은 지점의 실제 요청과 0.6% 안에서 맞음).

| 대상 | 전 | 후 |
|---|---|---|
| 도구 정의, SQL Server 연결 | 96개 52,589 B | 95개 51,866 B (-1%, `whatIfIndex`만 빠짐) |
| 도구 정의, Oracle 연결 | 96개 52,589 B | 82개 43,972 B (-16%) |
| 도구 정의, 운영 SQL Server 연결(쓰기 막힘) | 96개 52,589 B | 72개 38,005 B (-28%) |
| 도구 정의, 그 밖의 DB(Altibase) | 96개 | 54개 (진단 SQL 도구 42개 빠짐) |
| 6차례 SQL Server 대화(도구 22회)의 마지막 요청 | 약 161.5 KB(도구 52.6 + 시스템 1.5 + 기록 107.4) ≈ 40k 토큰 | 119.0 KB(51.9 + 1.6 + 65.5) ≈ 30k 토큰 (-26%) |
| 같은 대화를 12차례(도구 44회)로 늘린 마지막 요청 | 약 339.3 KB(기록 285.2 KB) ≈ 85k 토큰 | 119.0 KB ≈ 30k 토큰 (-65%) |
| 기록 글자 수, 12차례 | 251,818자 | 56,975자(예산 60,000) |

- 12차례 대화의 56개 요청에서 기록 글자 수는 최대 59,739자로 예산 안이었고, 모든 요청에서 `tool_use`/`tool_result` 짝 오류 0건, 기록 첫 메시지는 늘 사용자 글.
- 도구 정의(약 52 KB)가 이제 요청에서 가장 큰 고정 몫이다. SQL Server 연결에서는 고르기로 거의 줄지 않는다(아래 "위험과 남은 일").

## 도구 선택 점검 (앱 변경 #61, 2026-11-12)

사용자 질문: 도구가 많으면 모델이 도구를 잘못 고를 수 있으니 점검해 보자. 결정(2026-11-12): **정적 점검부터.** 실제 모델 호출은 하지 않았다.
평가용 질문 60개와 도구 목록은 [agent-tool-eval.md](agent-tool-eval.md)에 있다.

### 사실

- 도구 101개(`plugin.xml`의 `<function>` 101개): READ 75, WRITE 21, DANGEROUS 5. 분야: 상태·관리 25, 메타데이터 15, 연결 13, 쿼리 11, 성능 11, DDL 8,
  데이터 7, 쿼리 라이브러리 4, 편집기 4, 전송 3.
- 채팅은 `AIAgentToolSelection.select`가 대화 연결의 DB 종류에 안 맞는 도구와 정책으로 막힌 도구만 뺀다. 질문 내용으로는 고르지 않는다. SQL Server 연결은
  `whatIfIndex`(PG)와 `dumpDatabase`·`restoreDump`(PG·MySQL)만 빠진다. MCP `tools/list`는 늘 전체다.
- 모델이 도구를 고르는 근거는 도구 ID, 설명, 인수 설명뿐이다(시스템 프롬프트 `AIAgentPlaybooks.INSTRUCTIONS`는 몇 개 도구만 이름으로 든다).

### 헷갈리는 묶음

| # | 묶음 | 도구 | 헷갈리는 점 (근거) |
|---|---|---|---|
| 1 | SQL 실행 | `runSelect`, `runReadOnlySql`, `runSql`, `runScript`, `sampleRows` | `runSelect`와 `runReadOnlySql`은 둘 다 같은 읽기 판정(`QueryTools.requireReadOnly`)을 쓴다. 차이는 결과 모양뿐이다: 한 페이지 + `nextOffset`(`AgentSql.Runner.queryPage`) 대 모든 결과 집합·메시지(`Runner.execute`). 옛 설명은 이 차이를 "diagnostic"이라는 말로만 보였다 |
| 2 | 실행 계획 | `explainQuery`, `getActualPlan`, `comparePlans`, `getCachedPlans`, `whatIfIndex`, `validateSql` | 모두 "plan"을 말한다. 추정(실행 안 함)·실측(실행, 쓰기면 롤백)·두 문장 비교·서버 캐시의 계획·가상 인덱스로 갈리는데 옛 설명에 언제 어느 것인지 없었다 |
| 3 | "권한"의 세 뜻 | `probePermissions`, `listPermissions`, `listPrincipals`, `getToolPolicy` | 진단에 필요한 로그인 권한, DB의 GRANT, DB 사용자·역할, Chromite의 도구 정책이 모두 "permission"이다. 가장 잘못 고르기 쉬운 묶음이다 |
| 4 | 연결 확인 | `connect`, `testConnection`, `getConnectionInfo`, `getServerInfo`, `getCurrentDatabase`, `listDatabases` | `connect`는 `getConnectionInfo`의 결과 + `connectMs`(`ConnectionTools.connect`), `testConnection`은 연결 + 왕복 시간이다. 셋 다 "연결 정보"로 읽힌다 |
| 5 | 표 구조 | `describeTable`, `listIndexes`, `listForeignKeys`, `getObjectDdl`, `getRoutineSource`, `generateDdl` | `describeTable`은 인덱스와 외래 키를 이미 담는다(`MetadataTools.describeTable`, 216–223행). `getObjectDdl`(있는 객체의 DDL)과 `generateDdl`(바꿀 DDL 만들기)은 이름이 비슷하다 |
| 6 | 인덱스 | `listIndexes`, `getIndexUsage`, `getUnusedIndexes`, `getMissingIndexes`, `getIndexFragmentation`, `whatIfIndex`, `createIndex`, `dropIndex` | 정의·사용량·안 쓰는 것·없는 것·조각화가 모두 "index"다 |
| 7 | 느린 쿼리의 출처 | `getTopQueries`, `getQueryStoreTopQueries`, `getQueryStoreRegressions`, `getLongRunningQueries`, `getRoutineStats`, `getQueryHistory` | 누적 통계·Query Store·지금 실행 중·루틴 안·사용자가 앱에서 실행한 기록. `getQueryHistory`는 서버가 아니라 앱의 기록이다 |
| 8 | 세션·잠금·트랜잭션 | `listSessions`, `getBlockingChain`, `listLocks`, `getDeadlocks`, `listOpenTransactions`, `getTransactionStatus`, `killSession`, `cancelQuery`, `disconnect` | 지금의 블로킹과 지난 교착 상태, 서버 전체의 열린 트랜잭션과 에이전트 자신의 트랜잭션, 남의 세션 끝내기와 에이전트 문장 취소와 연결 닫기 |
| 9 | 크기·행 수 | `getDatabaseSizes`, `getSpaceUsage`, `getTableStatistics`, `countRows` | 서버 전체 DB 크기, 한 DB 안의 파일·공간, 표별 추정 행 수·크기, 정확한 행 수 |
| 10 | 백업·복원 | `backupDatabase`·`restoreDatabase`(SQL Server, 서버의 파일), `dumpDatabase`·`restoreDump`(PG·MySQL, 이 PC의 파일), `getBackupHistory`, `exportData` | 이름만으로는 DB 종류와 파일 위치가 갈리는 것을 알 수 없다. 채팅은 DB 종류로 한쪽만 보내지만(`AdminTools.supports`, `NativeBackupTools.supports`) MCP는 모두 보낸다 |
| 11 | 작업 | `getJobHistory`, `getAgentJobHistory`, `listAgentJobs`, `getAgentJob` | SQL Server에서 `getJobHistory`와 `getAgentJobHistory`는 같은 `msdb.dbo.sysjobhistory`를 읽는다(`diag/getJobHistory.sql`). `failedOnly` 기본값이 true와 false로 다르다 |
| 12 | 행 쓰기 | `insertRows`, `importCsv`, `copyTable`, `updateRows`, `deleteRows`, `runSql` | 키 기반 편집(도구)과 조건 기반 변경(`runSql`)의 경계가 설명에 없었다 |
| 13 | 비교 | `comparePlans`, `compareQueryResults` | 계획 비교와 결과 행 비교 |
| 14 | 라이브러리·기록 | `listLibraryQueries`, `getLibraryQuery`, `runLibraryQuery`, `runMonitoringChecks`, `getQueryHistory` | 저장한 쿼리와 실행 기록, 쿼리 하나와 폴더 전체 점검 |
| 15 | 편집기 | `openInEditor`, `getQueryWindowText`, `editQueryWindow`, `listQueryWindows` | 새 창에 열기와 열린 창 고치기 |

설명의 다른 문제(고치기 전): 언제 쓰고 언제 다른 도구를 쓸지 없는 설명이 대부분이었고(`listDatabases`, `listTables`, `cancelQuery`, `formatSql`, `dropView` 등은
한 줄짜리), 결과 모양이 없는 설명(`listSchemas`, `getDatabaseSizes`, `getLibraryQuery` 등), DB 지원을 적지 않은 설명(`getWaitStats`, `getMissingIndexes`의 MySQL 없음,
`getBackupHistory`의 MySQL 없음, `getIndexFragmentation`의 Oracle 없음)이 있었다.

### 고친 것

- **도구 설명 99개**를 같은 모양으로 고쳤다(101개 모두 보았고, `getQueryStoreTopQueries`·`getQueryStoreForcedPlans`는 이미 그 모양이라 그대로 둠):
  하는 일과 결과 모양, 언제 쓰는지, 이웃한 경우에 대신 쓸 도구 이름, 쓰기 도구는 확인 방식, DB 지원.
  `plugin.xml` 머리 주석에 이 모양을 지키라고 적었다(새 도구를 더하면 이웃 도구의 "대신" 안내에도 넣는다).
- **인수 설명 14개**: `getQueryHistory.connection`(채팅에서는 채팅 연결로 거른다), `listLocks.session`, `backupDatabase.file`·`restoreDatabase.file`(서버의 경로),
  `exportData.file`, `getJobHistory.failedOnly`(기본값 차이), `sampleRows.orderBy`(SQL 조각), `listPermissions.object`·`principal`, `getQueryWindowText.part`,
  `editQueryWindow.mode`, `runSql.sql`, `listTables.schema`, `getRoutineStats.name`.
- **선택값 2개**: 설명에만 있던 열거값을 `validValues`로 적었다(`getQueryWindowText.part` = all/selection/statement, `editQueryWindow.mode` =
  insert/replaceSelection/replaceAll). 엔진이 JSON 스키마의 `enum`으로 보낸다. 실행기는 전처럼 대소문자·구분자를 가리지 않고 받는다(`EditorTools.normalize`).
- 도구 ID, 인수 이름, 기본값, 분류(`access`), 도구 수는 바꾸지 않았다. 저장된 도구별 정책, 감사 기록, MCP 클라이언트가 ID에 묶여 있기 때문이다.
- **크기**: 도구 설명 글은 16,128 B → 27,119 B, 인수 설명은 10,868 B → 11,207 B(UTF-8). 요청마다 약 11 KB(≈2.8k 토큰) 늘었다. 설명이 정확한 쪽을
  골랐고, 크기는 아래 제안으로 줄인다.

### 확인 (2026-11-12)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS(10:30).
- 빌드한 앱 사본(빈 작업 공간·설정·데이터·키링, 가짜 Anthropic 서버 127.0.0.1만)에서: 채팅 도구 101개·MCP 도구 101개(`AIToolCatalog.getTools`).
  연결 없는 대화 두 차례(`listConnections`, `getToolPolicy` 호출)가 가짜 서버에 닿았고, 요청마다 도구 101개, 새 설명, `editQueryWindow.mode`의 `enum`이 실렸다.
  `tool_use`/`tool_result` 짝 오류 0건. 도구 정의는 69,400 B(위 "크기" 표와 같은 셈법인 들여쓰기 없는 `json.dumps`. 2026-11-08에는 도구 96개 52,589 B),
  첫 요청 본문 68,378 B. MCP `tools/list`는 101개이고 `getQueryWindowText.part`의 `enum`과 새 설명을 돌려준다.
- 실제 모델로는 재지 않았다(평가 세트는 사용자가 실행).

### 사용자가 정할 것: 이름 바꾸기·합치기·빼기 (2026-11-15 모두 함, 아래 "도구 정리")

ID나 인수를 바꾸면 저장된 정책(`AIToolPolicy`의 도구별 규칙), 감사 기록 검색, MCP 클라이언트 설정이 깨진다. 바꾸려면 옛 ID를 별칭으로 한 판 동안 받아야 한다.

| 제안 | 대상 | 이유 | 비용 |
|---|---|---|---|
| 합치기 | `listIndexes`, `listForeignKeys` → `describeTable` | `describeTable`이 둘을 포함한다 | 정책·감사의 두 ID |
| 합치기 | `connect` + `testConnection` → 하나 | 결과만 조금 다르다 | 작음 |
| 합치기 | `runSelect` + `runReadOnlySql` → 읽기 실행 하나(페이지 인수 + 여러 결과 집합) | 같은 판정, 다른 결과 모양 | 플레이북·지시문 수정 |
| 합치기 | DDL 도구 7개 + `generateDdl` → `changeSchema(operation, preview)` 하나 | 8개가 한 묶음의 인수를 나눠 쓴다(`DdlTools`가 이미 한 클래스) | 정책을 작업별로 나눌 수 없게 됨(`dropTable`만 DANGEROUS) |
| 합치기 | `backupDatabase`+`dumpDatabase` → `backupDatabase`, `restoreDatabase`+`restoreDump` → `restoreDatabase`(DB 종류로 나눔) | 사용자에게는 같은 일이다 | 인수가 DB 종류마다 달라 설명이 길어짐 |
| 합치기 | SQL Server 부분의 `getJobHistory` → `getAgentJobHistory` | 같은 표를 읽는다 | 다른 DB의 `getJobHistory`는 남김 |
| 합치기 | `getQueryStoreTopQueries` → `getTopQueries(source=queryStore)` | 같은 질문의 다른 출처 | 작음 |
| 이름 | `listPermissions` → `listGrants`, `probePermissions` → `checkDiagnosticAccess`, `getToolPolicy` → `getAgentToolPolicy` | 묶음 3의 "permission" 세 뜻을 이름으로 가름 | 별칭 필요 |
| 이름 | `generateDdl` → `previewDdl` | `getObjectDdl`과 구분 | 별칭 필요 |
| 이름 | `getQueryHistory` → `getEditorHistory` | 서버 통계로 오해함 | 별칭 필요 |
| 인수 | 행 수 상한 `limit`·`top`·`maxRows` → `limit` | 같은 뜻에 세 이름(`getWaitStats`·`getTopQueries`·`getCachedPlans`·Query Store는 `top`, 전송·비교는 `maxRows`) | 정책과 무관, MCP 클라이언트만 |
| 인수 | 이름 거르기 `pattern`·`contains`·`filter` → 하나 | 목록 도구마다 다름 | 같음 |
| 인수 | 대상 객체 `table`·`object`·`name` | `getRoutineSource`·`getRoutineStats`는 `name`, `getObjectDdl`·`getObjectDependencies`·`listPermissions`는 `object` | 같음 |
| 인수 | 한 이름 두 뜻: `format`(결과 모양 / 파일 형식 / 덤프 형식), `type`(열 형식 / 백업 종류), `orderBy`(SQL 조각 / 열거값) | 다른 도구에서 본 값을 넣기 쉽다 | 같음 |
| 인수 | `session`의 형식: `listLocks`는 integer, `killSession`은 string(Oracle `sid,serial#`) | 같은 값을 다른 형식으로 | 같음 |
| 분류 | `dropIndex`는 WRITE, `dropTable`·`dropView`는 DANGEROUS | DROP의 분류가 다르다(`runSql`은 모든 DROP을 DANGEROUS로 본다) | 사용자 정책이 바뀜 |
| 빼기 | `connect`, `formatSql` | 다른 도구가 연결하고, 모델이 직접 정리할 수 있다 | 정책·감사의 ID |

드물게 쓰는 도구(아래 "도구 찾기" 뒤로 보낼 후보): `whatIfIndex`, `getQueryStoreForcedPlans`, `getQueryStoreRegressions`, `listSequences`, `listTriggers`,
`getAgentJob`, `startAgentJob`, `stopAgentJob`, `setAgentJobEnabled`, `backupDatabase`, `restoreDatabase`, `dumpDatabase`, `restoreDump`, `copyTable`, `importCsv`,
`compareQueryResults`, `profileColumns`, `getIndexFragmentation`, `getObjectDependencies`, `formatSql`, `connect`, `disconnect`, `testConnection`, `setCurrentDatabase`,
`getCurrentDatabase`, `cancelQuery`, `getToolPolicy`, `getQueryHistory`, DDL 도구 8개, `insertRows`·`updateRows`·`deleteRows`, `getLibraryQuery`, `runLibraryQuery`,
`listQueryWindows`, `editQueryWindow`.

### 요청마다 보내는 도구 줄이기 제안 (문서만, 구현 안 함)

지금 SQL Server 연결은 요청마다 도구 98개를 보낸다. 줄이는 방법 넷을 견주었다. 크기 비율은 `plugin.xml`의 설명·인수 글자로 어림했다(READ 72%, WRITE·DANGEROUS 28%).

| 방식 | 하는 일 | 좋은 점 | 나쁜 점 |
|---|---|---|---|
| A. 두 단계 고르기 | 첫 요청은 분야(연결, 메타데이터, 쿼리, ...) 목록만 보내고 모델이 분야를 고르면 그 분야 도구를 보냄 | 요청이 가장 작다 | 매 차례 왕복 하나가 늘고, 분야를 틀리면 그 차례 전체가 틀린다. 튜닝처럼 여러 분야(쿼리·성능·메타데이터)를 넘나드는 질문이 많다 |
| B. 핵심 묶음 + 도구 찾기 | 자주 쓰는 도구(약 43개)는 늘 보내고, 나머지는 메타 도구 `findTools(query)`가 이름·설명을 찾아 돌려준 뒤 그 대화의 다음 요청부터 함께 보냄 | 흔한 질문은 지금과 같고 왕복이 늘지 않는다. 드문 일만 한 번 더 부른다. 언어와 상관없다 | 핵심 묶음을 정하고 관리해야 한다. 찾은 도구가 생기면 도구 목록이 바뀌어 제공자의 프롬프트 캐시가 한 번 깨진다 |
| C. 쓰기 도구는 쓰기 차례에만 | 사용자 글이 변경을 요청할 때만 WRITE·DANGEROUS 도구를 보냄 | 약 28% 줄고, 묻기만 한 차례에 쓰기 도구를 부를 수 없어 안전하다 | "요청이 변경인지"를 판단해야 한다. 글 규칙은 한국어·영어 표현을 다 덮지 못하고, 모델에게 묻으면 왕복이 는다. 놓치면 모델이 "할 수 없다"고 답한다 |
| D. 플레이북별 묶음 | 플레이북(튜닝, 상태 점검, 블로킹 등)으로 시작한 대화는 그 플레이북 도구만 보냄 | 플레이북 안에서는 가장 정확하다 | 채팅의 자유 질문 대부분은 플레이북으로 시작하지 않는다. 범위를 벗어나면 막힌다 |

**권하는 것: B(핵심 묶음 + 도구 찾기).** 흔한 질문의 정확도와 왕복을 지키면서 정의 크기를 절반 넘게 줄인다(핵심 43개 ≈ 정의 글자의 42%).
쓰기 도구 대부분(DDL 8개, 행 편집 3개, 전송, 백업, 작업)이 찾기 뒤로 가므로 C의 안전 효과도 상당 부분 얻는다(`runSql`, `runScript`,
`commitTransaction`, `rollbackTransaction`은 핵심에 둠). 필요한 것:

1. 핵심 묶음 정의: 도구의 `plugin.xml` 속성(예: `core="true"`) 하나. 후보는 [agent-tool-eval.md](agent-tool-eval.md)의 허용 첫 도구에 자주 나오는 것.
2. 메타 도구 `findTools`(READ, 연결 인수 없음): 질문 글로 ID·설명·분야를 찾아 상위 몇 개의 이름과 한 줄 설명을 돌려준다. 정책·DB 종류로 빠진 도구는 찾지 않는다.
3. `AIAgentToolSelection`이 대화마다 "찾은 도구" 집합을 기억해 다음 요청에 더한다(`AIAgentChat`에 저장, 대화를 다시 열면 이어짐).
4. 시스템 프롬프트에 한 줄: 핵심에 없는 일은 `findTools`로 찾는다.
5. MCP는 그대로 전체를 보낸다(클라이언트가 고르는 몫). "도구를 모두 보냄"은 지금처럼 고르기를 끈다.
6. 바꾸기 전과 후를 [agent-tool-eval.md](agent-tool-eval.md)로 실제 모델에서 잰다(사용자가 실행). 첫 도구 정확도가 떨어지지 않아야 한다.

일부 제공자는 자체 "도구 검색"(도구 정의를 나중에 싣는 기능)을 제공하지만, Chromite는 Anthropic·OpenAI 호환·Ollama를 함께 지원하므로 앱 쪽에서 하는 B가 맞다.
제공자 기능은 이번에 확인하지 않았다.

**구현(2026-11-12, 앱 변경 #64)**: B를 세 단계 묶음으로 구현했다. 아래 "도구 묶음".

## 도구 묶음 (앱 변경 #64, 2026-11-12)

사용자(2026-11-12): "43개도 많지 않나? 가장 걱정되는 건 vllm이다.. 이걸 받을 수 있을지 모르겠다". 결정: 세 단계 도구 묶음으로 진행. 회사 vLLM의
모델·컨텍스트·도구 호출 옵션은 아직 모르므로 가장 보수적인 조건(컨텍스트 8k, 도구 호출 불확실)을 기준으로 했다. 합치기·이름 바꾸기·인수 통일
(위 "사용자가 정할 것")은 이번 범위가 아니다.

### 묶음

| 묶음 | 도구 | 설명 | 연결로 거르기 |
|---|---|---|---|
| 최소 | 13개: `listConnections`, `listTables`, `searchObjects`, `describeTable`, `runReadOnlySql`, `explainQuery`, `runSql`, `getTransactionStatus`, `commitTransaction`, `rollbackTransaction`, `getQueryWindowText`, `openInEditor`, `findTools` | 짧은 판(`shortDescription`, 도구·인수마다 한두 문장) | 함 |
| 핵심 | 44개: 최소 + `getConnectionInfo`, `getServerInfo`, `probePermissions`, `listDatabases`, `listSchemas`, `listRoutines`, `getRoutineSource`, `getObjectDdl`, `runSelect`, `runScript`, `getActualPlan`, `comparePlans`, `validateSql`, `sampleRows`, `countRows`, `listSessions`, `getBlockingChain`, `listLocks`, `getDeadlocks`, `listOpenTransactions`, `getLongRunningQueries`, `getWaitStats`, `getTopQueries`, `getDatabaseSizes`, `getSpaceUsage`, `getBackupHistory`, `getServerConfig`, `getTableStatistics`, `getIndexUsage`, `getMissingIndexes`, `getUnusedIndexes` | 긴 판 | 함 |
| 전체 | 101개(`findTools` 없음: 밖에 찾을 도구가 없다) | 긴 판 | 안 함(예전 "도구를 모두 보냄"과 같음) |

2026-11-15 도구 정리 뒤: 최소 13개(같음), 핵심 43개(`runSelect`가 `runReadOnlySql`에 합쳐짐, `probePermissions`는 `checkDiagnosticAccess`), 전체 87개(아래
"도구 정리"). 아래 크기 표는 그때 잰 값이다.

- 구성원은 `plugin.xml`의 `toolSet="minimal|core"` 속성이다(`AIFunctionDescriptor.getToolSet`, 확장점 스키마에 더함). 최소 ⊂ 핵심 ⊂ 전체. 코드 목록으로
  두지 않은 것은 도구를 더할 때 한 곳만 고치게 하기 위해서다. 새 도구는 속성 없이 두면 `findTools`로 찾힌다(`plugin.xml` 머리 주석).
- **최소 묶음을 행의 설계와 맞춰 본 것**: 행의 "listTables/findObjects"는 실제 ID로 `listTables`(한 스키마 둘러보기)와 `searchObjects`(이름·열로 모든
  스키마에서 찾기) 둘이다. 하나로는 평가 질문 1(어떤 표가 있나)과 3(어느 표에 열이 있나)을 함께 덮지 못해 둘 다 넣었다. `commitTransaction`·
  `rollbackTransaction`을 더했다: `runSql`은 수동 커밋 연결에서 트랜잭션을 열어 둔 채 끝나는데(`runSql` 설명), 끝낼 도구가 없으면 작은 모델이 "커밋해 줘"
  (평가 46)를 `findTools` 없이는 할 수 없다. 나머지(`listConnections`, `describeTable`, `runReadOnlySql`, `explainQuery`, `runSql`, `getTransactionStatus`,
  `getQueryWindowText`, `openInEditor`, `findTools`)는 행 그대로다. 그래서 행의 "약 10개"보다 3개 많은 13개다.
- **핵심 묶음**: #61의 "드물게 쓰는 도구"를 빼고, 평가 세트의 허용 첫 도구와 공용 지시문(`AIAgentPlaybooks.INSTRUCTIONS`)이 이름으로 부르는 도구를 남겼다.
  권한 3종(`listPermissions`, `listPrincipals`, `getToolPolicy`), 작업·백업 실행, DDL, 행 편집, 전송, Query Library, Query Store, `getErrorLog`·`getJobHistory`는
  `findTools`로 찾는다. 질문별로 필요한 묶음은 [agent-tool-eval.md](agent-tool-eval.md) "도구 묶음별 필요".

### findTools (`FindTools`, READ, 채팅만)

- 인수: `query`(영어 낱말), `area`(connections, metadata, query, data, ddl, transfer, health, performance, library, editor), `connection`, `limit`(기본 8, 최대 20).
  분야 `agent.meta`("Agent")를 새로 두었다.
- 찾는 범위: 지금 요청에 없는 채팅 도구. 연결이 있으면 요청 고르기와 같은 거르기(`AIAgentToolSelection.select`: DB 종류, 정책)로 쓸 수 없는 도구는
  찾지 않는다. 지금 요청의 도구는 실행기가 도는 같은 스레드에서 읽는다(`AIAgentToolSets.getOffered`).
- 점수: ID 낱말(camelCase로 나눔)과 같으면 3, ID에 들어 있으면 2, 설명·분야에 있으면 1. 끝의 s/es를 떼고 비교한다. 결과는 `tools[{id, area, access,
  description(첫 문장)}]`과 "다음 단계부터 쓸 수 있다"는 안내. 맞는 것이 없으면 분야별 도구 ID 목록(`areas`)을 돌려 다시 찾게 한다.
- 결과의 도구는 그 대화의 "찾은 도구"(`AIAgentChat.foundTools`, 대화 파일에 저장, 예전 대화는 없음으로 읽힘)에 더해져 다음 요청부터 함께 간다(최소
  묶음이어도 긴 설명으로). 모델이 제공되지 않은 도구를 이름으로 부르면(플레이북·`areas` 목록을 보고) 실행기가 평소처럼 정책을 적용해 실행하고 그 도구도
  찾은 도구에 더한다. 사용자 글이 도구 ID를 그대로 쓰면(플레이북 글) 그 도구들도 차례 시작에 더한다. 플레이북이 최소·핵심 묶음에서도 동작하게 하기 위해서다.
- 정책·확인·트랜잭션 안전·감사는 모두 실행기(`AIToolExecutor`)에 있으므로 이렇게 들어온 도구에도 그대로 적용된다. `findTools` 자신도 감사 기록에 남는다.
- MCP `tools/list`에는 없다(`purpose="TOOL"`). MCP 클라이언트는 지금처럼 전체 101개를 받는다.
- 시스템 프롬프트: 핵심 묶음은 공용 지시문 + "Only part of the tools are offered. If none fits the task, call findTools …" 한 줄. 최소 묶음은 공용 지시문
  (최소 묶음에 없는 `getServerInfo`·`probePermissions`·`getBlockingChain` 등을 이름으로 부름) 대신 짧은 지시문: 표는 `listTables`/`searchObjects`/
  `describeTable`, 데이터와 진단은 시스템 뷰 SQL을 직접 써서 `runReadOnlySql`, 느린 쿼리는 `explainQuery`, 없는 도구는 `findTools`. 전체 묶음은 공용 지시문만.

### 설정: 제공자마다 채팅 도구 묶음

- Options > Chromite Agent > 제공자의 각 양식에 "채팅 도구 묶음"(자동 / 최소(도구 N개, 짧은 설명) / 핵심(도구 N개) / 전체(도구 N개), 개수는 카탈로그에서
  셈)과, Ollama·vLLM은 "컨텍스트 크기(토큰)"를 더했다. 둘 다 값이라 저장 표준의 [저장]/[되돌리기]를 따른다(바꾸면 바뀐 수가 늘고 [저장]이 켜짐,
  [swing-options.md](swing-options.md) "옵션 화면 모양과 저장 (#59)"). 양식의 기존 행 도우미(`ProviderForm.addRow`, 제목 테두리 양식이라 `OptionsForm.addRow`
  카드는 쓰지 않음)로 모델 행 아래에 둔다. 번들 설정 `chromite.ai.chat.toolSet.<엔진>`(`com.seizia.chromite.model.ai.tools.prefs`).
- 기본값: vLLM·Ollama = 최소, Anthropic Claude·OpenAI·Google Gemini = 핵심(`AIAgentToolSets.getDefaultToolSet`).
- 자동: 도구 정의가 컨텍스트의 25%(`AUTOMATIC_SHARE_PERCENT`)를 넘지 않는 가장 큰 묶음(전체 → 핵심 → 최소, 최소보다 아래 없음). 연결로 거른 뒤의
  정의 크기로 판단한다.
- 컨텍스트 크기(`AIAgentProviders.getContextTokens`): 제공자 설정의 값. Ollama는 원래 있던 값(`num_ctx`로 서버에 보냄, 기본 30,000), vLLM은 새 설정
  `chat.contextWindowSize`(`ChatCompletionsProperties`, 비우면 8,192로 봄 — 회사 서버의 가장 작은 경우), Anthropic은 원래 값(기본 200,000), OpenAI·Gemini는
  값이 없으면 128,000. vLLM의 Test는 모델 목록(`GET /v1/models`)의 `max_model_len`이 있으면 빈 칸을 그 값으로 채운다.
- **"도구를 모두 보냄"을 지움**: Tool Policy의 확인란(`ai_policy_send_all_tools`)과 설정 `chromite.ai.chat.sendAllTools`를 지웠다. 전체 묶음이 같은 동작이다.
  저장된 값이 켜짐이면 처음 읽을 때 모든 제공자의 묶음 설정(직접 정한 것이 없을 때)을 "전체"로 옮기고 옛 키를 지운다(`AIAgentToolSets.getStore`).

### 보내기 전 크기 확인

- 요청마다 `도구 정의 + 시스템 프롬프트 + 답할 몫(컨텍스트의 1/8, 최대 4,096토큰)`을 컨텍스트에서 빼고, 남은 토큰에 맞게 기록을 줄인다(위 "기록 줄이기"의
  글자 예산을 그 토큰에 맞춰 좁힘. 한국어는 글자당 토큰이 많아 어림한 토큰이 넘으면 예산을 비율로 다시 좁혀 최대 3번).
- 그래도 넘으면(남겨 두는 최근 2차례만으로도 큼) 요청하지 않고 대화에 오류 항목으로 알린다(`AIToolsMessages.chat_request_too_large`, 화면 언어): 컨텍스트,
  도구 정의, 대화, 지시·답 몫의 토큰과 할 일(새 대화, 글 줄이기, 최소 묶음, 컨텍스트 크기 확인). 전에는 서버의 문맥 초과 오류로만 드러났다.
- 토큰 어림(`AIAgentToolSets.estimateTokens`): ASCII 4글자 = 1토큰, 그 밖의 글자 1글자 = 1토큰. 토크나이저는 모델마다 달라 요청 전에 알 수 없다.
  한국어를 넉넉히 세어 작은 컨텍스트를 넘기지 않는 쪽을 골랐다.

### 도구 없음 방식

- vLLM을 도구 호출 옵션(`--enable-auto-tool-choice --tool-call-parser`) 없이 띄우면 도구가 실린 요청을 400으로 거부한다(위 "Chat Completions 엔진").
  이것을 Test(`checkToolCalls`)나 채팅 요청의 400(`ChatCompletionsClient.ToolCallsUnsupportedException`)이 알아내면 그 제공자·모델을 기억한다
  (`chromite.ai.chat.toolsOff.<엔진>`, 모델 이름 목록). 채팅은 400을 받은 요청을 도구 없이 바로 다시 보내므로 사용자는 답을 받는다.
- 그 뒤 요청은 도구 정의를 싣지 않고, 기록의 도구 호출·결과도 빼며(도구 호출을 모르는 서버가 거부할 수 있음, 화면과 저장된 대화는 그대로), 시스템
  프롬프트는 "도구를 부를 수 없다, SQL은 ```sql 블록으로 제안하면 사용자가 쿼리 창에서 열어 실행한다"고 한다. 사용자는 지금 있는 [쿼리 창에서 열기]를 쓴다.
- 채팅 창 입력란 위에 늘 보이는 경고 글(`ai_tools_off_notice`): 이 모델은 도구 없이 동작하고, 서버에서 도구 호출을 켠 뒤에는 Test를 누르라고 한다.
  Test가 도구 호출이 되는 것을 확인하면 그 기억을 지운다. 대화의 모델이 바뀌면 그 모델 기준으로 다시 정한다.
- Ollama의 "does not support tools" 오류는 Ollama 엔진이 따로 처리하므로 이번에 알아보지 않는다(아래 "위험과 남은 일").

### 크기 (2026-11-12 측정)

가짜 서버가 받은 요청에서 쟀다. 도구 정의 = `tools` 배열을 Messages API 모양의 빈칸 없는 JSON으로 다시 쓴 바이트(Chat Completions는 도구마다 감싸개
`{"type":"function","function":…}`가 조금 더 붙음). 토큰은 `AIAgentToolSets.estimateTokens` 어림(영어·JSON은 바이트/4). "전"은 이 변경 전 devel(#224)의
동작으로, 연결 없는 대화는 요청마다 도구 101개를 보냈다(#61의 69,400 B는 같은 101개를 빈칸 있는 `json.dumps`로 잰 값).

| 묶음 | 도구 수 | 도구 정의 | 어림 토큰 | 8k 컨텍스트 대비 | 32k 대비 | 첫 요청 본문(연결 없음, 짧은 질문) |
|---|---|---|---|---|---|---|
| 전 (모두) | 101 | 66,553 B | 약 16.7k | 204% | 51% | 68,367 B |
| 최소 (vLLM·Ollama 기본) | 13 | 5,316 B | 약 1.3k (1,341) | 16% | 4% | 7,071 B |
| 핵심 (호스팅 모델 기본) | 44 | 27,846 B | 약 7.0k (6,988) | 85% | 21% | 29,559 B |
| 전체 | 101 | 66,553 B | 약 16.7k (16,732) | 204% | 51% | 68,367 B |

- 최소 묶음은 전보다 도구 정의가 92% 작다.
- findTools로 8개를 찾은 뒤의 요청: 최소 13 → 21개 12,733 B, 핵심 44 → 52개 35,104 B.
- 자동(컨텍스트의 25%): 8,192·16,384 → 최소, 32,768·65,536 → 핵심, 128,000 이상 → 전체.
- 8k 컨텍스트의 최소 묶음 요청은 도구 약 1.3k + 시스템 프롬프트 약 0.3k + 답할 몫 1k(1/8)를 빼면 기록에 약 5.5k 토큰이 남는다.

### 확인 (2026-11-12)

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS. 빌드한 앱 사본을 빈 작업 공간·설정·데이터·키링으로
띄우고(`CHROMITE_DATA` 포함), 127.0.0.1의 가짜 서버(Anthropic 꼴 `/anthropic/v1/…`, vLLM 꼴 `/v1/…`)만 쓰도록 두 제공자를 정했다. 첫 채팅 요청 전에
Providers의 Test가 가짜 서버에 닿은 것(`GET /anthropic/v1/models`, `GET /v1/models`)을 서버 기록으로 확인했다. 실제 제공자는 부르지 않았다. 앱 안 시험
에이전트(채팅 실행기를 직접 부르고 Swing 객체를 직접 다룸)로 확인했다. 회귀 테스트는 요청되지 않아 실행하지 않았다(지운 설정을 가정하던 기존 테스트 한 줄만 고침).

| 시험 | 결과 |
|---|---|
| 예전 설정 옮기기 | 작업 공간 설정에 `chromite.ai.chat.sendAllTools=true`를 넣고 시작 → 다섯 제공자 모두 "전체", 옛 키는 설정 파일에서 사라짐 |
| 카탈로그 | 채팅 도구 102개(`findTools` 포함), MCP 도구 101개(`findTools` 없음) |
| 핵심(Anthropic) | 요청 도구 44개, `findTools` 있음, 긴 설명 |
| findTools(핵심) | 모델이 `findTools(query="backup history")` → 결과 8개(`backupDatabase`, `getAgentJobHistory`, `getJobHistory`, …. 이미 있던 `getBackupHistory`는 빠짐) → 같은 차례의 다음 요청 도구 52개, 다음 차례에도 52개. 대화 파일에 `foundTools` 저장 |
| 전체(Anthropic) | 도구 101개, `findTools` 없음 |
| 자동(Anthropic, 200k) | 전체(101개) |
| 최소(vLLM, 8,192) | 도구 13개, 짧은 설명(`listConnections`: "Lists the connections: id, name, driver, production, readOnly. …"), 최소 묶음 지시문 |
| findTools(최소) | 결과 8개(`getBackupHistory` 첫째) → 다음 요청 21개 |
| 이름으로 부른 도구 | 사용자 글 "Please run getErrorLog and getJobHistory" → 그 차례 요청에 `getErrorLog` 더해짐(`getJobHistory`는 이미 찾음) |
| 도구 없음 | 모델 `fake-notools`: 도구 13개 요청이 400 → 같은 요청을 도구 0개·도구 없음 지시문으로 다시 보내 답을 받음. 다음 차례도 도구 0개. 설정에 `chromite.ai.chat.toolsOff.vllm=fake-notools` |
| 보내기 전 확인 | vLLM 8,192에 한국어 약 35,000자 글 → 서버에 요청하지 않고 대화에 "이 요청은 모델의 컨텍스트(8,192토큰)에 들어가지 않습니다. 도구 정의 약 1,341, 대화 약 28,127, 지시와 답할 몫 약 1,307토큰입니다. …" |
| 예전 대화 | 0.1.4 형식 대화 파일(`foundTools` 없음, 도구 항목 포함)을 넣고 `AIAgentChatStore.loadAll` → 읽힘(항목 4개, 찾은 도구 없음) |
| Providers 화면 | 150%와 100%, 한국어: 다섯 양식에 "채팅 도구 묶음:"(자동(컨텍스트 크기로) / 최소(도구 13개, 짧은 설명) / 핵심(도구 44개) / 전체(도구 101개)), Ollama·vLLM에 "컨텍스트 크기(토큰):"(vLLM 자리 표시 "비우면 8192"). 묶음·크기를 바꾸면 "저장하지 않은 변경 N개"와 [저장]·[되돌리기]가 켜지고, [저장]은 설정 파일에, [되돌리기]는 저장된 값으로. vLLM Test가 빈 칸을 `max_model_len` 8192로 채움. Tool Policy 탭은 눈으로 보지 않았다(확인란 코드만 지움) |
| 채팅 창 안내 | 모델을 vLLM `fake-notools`로 고르면 입력란 위에 경고 색 안내 "이 모델은 도구를 호출할 수 없어 도구 없이 답합니다. …"가 보이고 `fake-qwen`으로 바꾸면 사라짐 |

## 도구 정리: 합치기·이름 바꾸기·인수 통일·분류·빼기 (앱 변경 #64 나머지, 2026-11-15)

사용자 결정(2026-11-15): 위 "사용자가 정할 것"의 표를 26.1.0(첫 사용자 배포 판)에 **모두 포함**. 단, 아래 다섯 보장이 표보다 앞선다.
(1) 어느 호출도 덜 보호되지 않는다(합친 도구는 호출마다 분류). (2) 사용자가 저장한 정책은 더 느슨해지지 않는다. (3) 옛 ID·인수 이름은 한 판(26.2.0까지)
받는다. (4) 감사 기록은 읽히고 찾힌다. (5) 실제 AI 제공자에는 닿지 않는다(확인은 가짜 서버만).

보장 (3)의 한 판이 끝나 26.2.0에서 별칭과 `getJobHistory`의 SQL Server 블록을 지웠다(2026-12-04, 아래 "별칭"의 "26.2.0에서 지운 것"). 아래 표와 확인은
26.1.0 때의 기록이다.

### 표의 행별 결과

| 행 | 결과 |
|---|---|
| `listIndexes`, `listForeignKeys` → `describeTable` | 설계대로. 옛 ID는 별칭. 결과 키는 `describeTable`의 것(`indexes`, 나가는 외래 키 `foreignKeys`, 들어오는 `referencedBy`) |
| `connect` + `testConnection` → 하나 | `testConnection` 하나. `connect`는 별칭(연결은 그대로 열림, 결과는 `testConnection`의 `ok`·`roundTripMs`·`server`). 아래 "빼기"와 함께 |
| `runSelect` + `runReadOnlySql` → 읽기 하나 | `runReadOnlySql`에 `offset`(주면 한 페이지, `hasMore`·`nextOffset`), `rowFormat`, `maxCellChars`. `runSelect`는 별칭이고 `offset` 0을 받아 전과 같은 한 페이지를 돌려준다 |
| DDL 7개 + `generateDdl` → `changeSchema(operation, preview)` | 다르게: `changeSchema(operation)`(WRITE, 호출마다 지우기는 DANGEROUS) + 따로 둔 READ 도구 `previewDdl`(아래 이유) |
| `backupDatabase`+`dumpDatabase`, `restoreDatabase`+`restoreDump` | 설계대로(DB 종류로 나눔). 설명이 파일 위치를 대문자로 밝히고 결과에 `fileLocation`(`databaseServer` / `thisComputer`) |
| SQL Server의 `getJobHistory` → `getAgentJobHistory` | 보수적으로: SQL Server에서는 채팅이 `getJobHistory`를 보내지 않고 찾지도 않는다(`DiagnosticSqlTool.supports`). 직접 부르는 호출(MCP, 저장된 대화)을 위해 SQL Server 블록은 26.2.0까지 둔다 |
| `getQueryStoreTopQueries` → `getTopQueries(source=queryStore)` | 설계대로. `getTopQueries`에 `source`, `database`, `hours`. 별칭은 `source=queryStore`를 고른다 |
| 이름 바꾸기 5개 | 설계대로: `listGrants`, `checkDiagnosticAccess`, `getAgentToolPolicy`, `previewDdl`, `getEditorHistory`(SQL 자원 `listGrants.sql`, `checkDiagnosticAccess.sql`도) |
| 인수 `limit`·`top`·`maxRows` | `limit`. 진단 SQL은 문장의 `@limit`으로 기본값(20, 10)을 지킨다 |
| 인수 `pattern`·`contains`·`filter` | `contains`(이미 그 이름을 쓰던 도구 4개에 맞춤) |
| 인수 `table`·`object`·`name` | 아무 개체나 받으면 `object`(`getRoutineSource`, `getRoutineStats`, `getCachedPlans`), 표만이면 `table` |
| 한 이름 두 뜻 `format`·`type`·`orderBy` | `rowFormat`, `fileFormat`, `dumpFormat`; `columnType`, `backupType`; 열거값 정렬은 `sortBy`(`sampleRows`의 `orderBy`는 SQL 조각이라 그대로) |
| `session` 형식 | `listLocks.session`을 글로(`killSession`과 같은 형식). Oracle은 `sid` 또는 `sid,serial#`(잠금 뷰는 sid만 씀) |
| `dropIndex` DANGEROUS | 설계대로(`changeSchema`의 `dropIndex` 호출) |
| 빼기 `connect`, `formatSql` | `formatSql`은 지움(부르면 "Unknown tool", 규칙은 옮기지 않음). `connect`는 한 판 동안 `testConnection`의 별칭(보장 3) |

**미리 보기를 따로 둔 이유**: 분류기는 정적 분류를 올리기만 한다(`AIToolAccessClassifier`). `changeSchema`의 미리 보기 모드를 READ로 하려면 정적 분류를 READ로
두어야 하는데, 그러면 정책 표·도구 고르기·MCP 힌트가 쓰기 도구를 읽기로 보인다. WRITE로 두면 운영·읽기 전용 연결에서 미리 보기까지 막힌다. 그래서 READ
`previewDdl`(같은 인수)과 WRITE `changeSchema`로 나눴다.

### 별칭 (26.1.0 ~ 26.1.x, 26.2.0에서 지움)

26.1.x까지의 구조(기록): 옛 도구 ID는 지금 도구의 `<alias id=".." access="옛 분류" arguments="고르는 작업" defaults="없을 때 값" removeIn="26.2.0"/>`, 옛 인수
이름은 인수의 `aliases=".."`로 적었다(확장점 스키마 `com.seizia.chromite.ai.function.exsd`). 26.1.0에서 새로 생긴 도구는 `addedIn="26.1.0"`, 합친 도구의 작업
인수는 `operationParameter`. `AIToolCatalog.resolveCall`이 옛 ID·인수를 지금 도구·인수로 바꿨다. 이것을 쓰던 곳: 실행기(맨 먼저, 그래서 분류·정책·확인·감사가
지금 도구), 저장된 대화를 보낼 때(`AIAgentChat.sentCall`: 옛 호출을 지금 이름·인수로 보내고 `tool_use_id`/`tool_call_id` 짝은 그대로), 대화가 찾은 도구
(`getFoundTools`), 사용자 글·플레이북이 부른 도구(`addNamedTools`), `findTools` 점수(옛 ID도 ID로 셈), 감사 기록 보기. 레지스트리는 옛 ID가 다른 함수와
겹치면 둘 다 등록하지 않았다(`legacyId`와 같은 규칙). `tools/list`에는 지금 도구만 있었다. 아래 두 표는 그때 받던 옛 이름이다.

| 옛 ID | 지금 | 고르는 인수 |
|---|---|---|
| `listIndexes`, `listForeignKeys` | `describeTable` | — |
| `connect` | `testConnection` | — |
| `runSelect` | `runReadOnlySql` | `offset` 없으면 0 |
| `createTable`, `alterTable`, `dropTable`, `createView`, `dropView`, `createIndex`, `dropIndex` | `changeSchema` | `operation` = 옛 ID |
| `generateDdl` | `previewDdl` | — |
| `dumpDatabase` | `backupDatabase` | — (DB 종류로 나뉨) |
| `restoreDump` | `restoreDatabase` | — |
| `getQueryStoreTopQueries` | `getTopQueries` | `source=queryStore` |
| `listPermissions`, `probePermissions`, `getToolPolicy`, `getQueryHistory` | `listGrants`, `checkDiagnosticAccess`, `getAgentToolPolicy`, `getEditorHistory` | — |

| 옛 인수 | 지금 | 도구 |
|---|---|---|
| `top` | `limit` | `getWaitStats`, `getTopQueries`, `getCachedPlans`, `getQueryStoreRegressions` |
| `maxRows` | `limit` | `exportData`, `importCsv`, `copyTable`, `compareQueryResults` |
| `pattern` | `contains` | `listSchemas`, `listTables`, `listRoutines`, `searchObjects` |
| `filter` | `contains` | `listConnections`, `listAgentJobs` |
| `name` | `object` | `getRoutineSource`, `getRoutineStats`, `getCachedPlans` |
| `format` | `rowFormat` / `fileFormat` / `dumpFormat` | `runReadOnlySql`, `sampleRows` / `exportData` / `backupDatabase`, `restoreDatabase` |
| `type` | `columnType` / `backupType` | `changeSchema`, `previewDdl` / `backupDatabase` |
| `orderBy` | `sortBy` | `getTopQueries` |

옛 이름과 지금 이름을 다른 값으로 함께 주면 INVALID였다(어느 쪽인지 추측하지 않는다). `listLocks.session`은 이름은 그대로이고 형식만 글로 바뀌었다(옛 정수도
받음, 별칭이 아니라 26.2.0에서도 그대로).

#### 26.2.0에서 지운 것 (앱 변경 250, 2026-12-04, `chromite/agent-alias-removal`)

사용자 결정(2026-12-04): "예전 이름은 이제 안쓴다 지워도 상관없다", "2 이름 지우고 26.2.0". 26.1.0 변경 내역이 약속한 대로("예전 도구 이름과 인자
이름은 26.2.0 전까지 그대로 받고") 26.2.0 전에 지운다.

- 지운 것: `plugin.xml`의 `<alias>` 19개와 인수의 `aliases` 26개, 확장점 스키마의 `alias` 요소·`aliases`·`removeIn`, `AIFunctionAlias`,
  `AIFunctionDescriptor.getAliases`·`AIFunctionParameter.getAliases`와 그 읽기·넘기기(`AIFunctionInternalDescriptor`, `AIFunctionInternalParameter`,
  `AIAgentToolSets`), `AIToolCatalog.resolveCall`·`canonicalId`, 실행기의 옛 이름 바꾸기와 감사 기록의 `calledAs`, `AIAgentChat`의 기록 보내기 바꾸기
  (`sentCall`)와 찾은 도구의 옛 ID 읽기, `addNamedTools`·`findTools` 점수의 옛 ID, Audit Log 거르기의 지금 ID 찾기, 레지스트리의 옛 ID 겹침 규칙,
  `getJobHistory.sql`의 SQL Server 블록과 그것을 채팅에서 빼던 `DiagnosticSqlTool.supports`의 예외, `PermissionProbe`의 `msdb_jobs` 검사와
  `checkDiagnosticAccess.sql`의 `msdb_jobs` 열(그 블록만 썼다. 에이전트 작업 기록 `getAgentJobHistory`는 `sp_help_jobhistory`라 `msdb_agent` 검사가 본다).
- `addedIn`도 지웠다: 읽는 곳이 정책 옮기기 하나뿐이었고, 그 정보는 아래 표로 옮겼다. `operationParameter`는 남겼다: 감사 기록의 `operation`
  (`AIToolExecutor.operationOf`)이 쓴다(`changeSchema`의 `operation`, `getTopQueries`의 `source`).
- **정책 옮기기는 남겼다**(결정): 26.0.x에서 26.2.0으로 바로 올라오는 작업 공간(26.0.x도 배포되었다, [distribution.md](distribution.md) 릴리스 기록)은 아직 옮기지 않았다. 옮기기를 지우면
  그 작업 공간의 옛 ID 규칙이 버려져 합친 도구가 전보다 느슨하게 판정될 수 있다(위 보장 2). 그래서 옛 ID와 옛 분류, 도구가 26.1.0 전부터 있었는지를
  `AIToolPolicy.MERGES_26_1` 표로 옮겼다(`<alias>`와 `addedIn`이 주던 것과 같은 값). 옛 정책 키는 지우지 않는다(위 "정책 옮기기" 4).
- 옛 이름으로 부르면: 옛 도구 ID는 등록된 함수가 아니므로 `AIToolCatalog.getTool`이 null이고 실행기가 다른 모르는 도구와 같이
  `{"error":"Unknown tool '<id>'","outcome":"INVALID"}`로 답한다(감사 기록 INVALID, 예외·멈춤 없음). 옛 인수 이름은 그 도구의 인수가 아니다. 실행기는
  모르는 인수를 검사하지 않으므로(26.1.0 전에도 그랬다) 그 값은 쓰이지 않는다: 필수 인수의 옛 이름만 주면 `Argument '<지금 이름>' is required`(INVALID),
  선택 인수면 그 인수의 기본값으로 실행한다(예: `getWaitStats`의 `top: 2` → 기본 20행). 옛 이름과 지금 이름을 함께 준 호출은 옛 이름을 무시한다.
  쓰기 도구에서 옛 인수가 무시되면(예: `backupDatabase`의 `type`) 그 결과가 달라질 수 있다. 정책이 확인(쓰기의 기본값)이면 확인 대화상자가 만든 문장을
  보인다. 모르는 인수는 작업 1080부터 거절한다("모르는 인수").
- 저장된 대화: 옛 ID로 저장된 호출은 저장된 이름·인수 그대로 다시 보낸다(26.1.x는 지금 이름으로 바꿔 보냈다). `tool_use`/`tool_call` 짝은 그대로라
  짝 오류는 없다. 요청의 도구 목록에 없는 이름이 기록에 있는 것은 묶음 밖 도구의 옛 호출과 같은 모양이다(위 "확인 (2026-11-15)"). 찾은 도구
  (`foundTools`)의 옛 ID는 어느 도구와도 같지 않아 요청에 더해지지 않는다. 모델이 기록을 보고 옛 ID를 다시 부르면 "Unknown tool"을 받고 다른 도구를 고른다.
- SQL Server `getJobHistory`: 채팅은 26.1.0부터 보내지도 찾지도 않았고(그대로), 직접 부르면 이제 다른 지원하지 않는 DB와 같은 오류
  ("getJobHistory is not available for SQL Server (supported: PostgreSQL, MySQL, Oracle) …", ERROR)다. `getAgentJobHistory`는 그대로다.

확인(2026-12-04): 같은 커밋 위에서 고치기 전(`5501e46900`)과 뒤를 각각 빌드하고, 빈 작업 공간·설정·`CHROMITE_DATA`의 앱에서 앱 안 시험 에이전트(실행기를
MCP 클라이언트로 직접 부름), 앱의 MCP 서버(`tools/list`, `tools/call`), 가짜 vLLM 채팅으로 같은 순서를 돌렸다. 시험 DB는 터널의 SQL Server 2022(`master`)와
PostgreSQL 17(`postgres`)이고 읽기만 했다(쓰기 별칭은 확인을 거부로 답해 실행되지 않음, 만든 개체 없음). 실제 AI 제공자에는 닿지 않았다(가짜 서버 기록만).

| 확인 | 전(26.1.x) | 뒤(26.2.0) |
|---|---|---|
| MCP `tools/list` | 87개 | 87개, 응답 JSON이 바이트까지 같음 |
| 채팅 카탈로그·묶음 | 88개, 최소 13(5,667 B)·핵심 43(28,076 B)·전체 87(62,089 B) | 같음 |
| 지금 ID(`testConnection`, `runReadOnlySql`, `describeTable`, `getWaitStats`, `getTopQueries`, `getRoutineSource`, `listSchemas`) | 성공 | 같은 결과(왕복 시간 말고 글자 수까지 같음) |
| 옛 ID 19개(`tools/call`·실행기) | 지금 도구로 실행(읽기 성공, 쓰기는 확인 → 거부), 감사 `calledAs` | 모두 `Unknown tool '<id>'` INVALID, 감사 `tool`=옛 ID |
| 옛 인수: `getWaitStats` `top: 2` | 2행 | `top` 무시, 기본 20행 |
| 옛 인수: `listSchemas` `pattern: pg_` | `pg_catalog` | 거르지 않음(스키마 3개) |
| 옛 인수: `getRoutineSource` `name`, `searchObjects` `pattern`(필수 인수) | 실행 | `Argument 'object' / 'contains' is required` INVALID |
| 옛·지금 인수를 다른 값으로 함께(`format` + `rowFormat`) | INVALID(어느 쪽인지 추측하지 않음) | 옛 이름은 무시, 성공 |
| SQL Server `getJobHistory` | `msdb` 작업 기록(`runs`, `jobs`) | ERROR "not available for SQL Server" |
| SQL Server `getAgentJobHistory` | 성공 | 같음 |
| `checkDiagnosticAccess`(SQL Server) | `msdb_jobs` 열과 검사 | 그 열·검사 없음, 나머지 같음 |
| SQL Server 연결에서 `findTools("job history failures")` | — | `getAgentJobHistory` 첫째, `getJobHistory` 없음 |
| 정책 옮기기(26.0.x 형식 파일: 표시 없음, 전역·연결 2개·없는 연결에 옛 ID 규칙) | 옮긴 파일과 판정 17개 | 같음(로그 151줄이 한 글자도 다르지 않음) |
| 채팅: 모델이 옛 ID(`runSelect`, `listIndexes`)를 부름 | 지금 도구로 실행(정책 판정) | 카드 INVALID "Unknown tool", 대화 계속, 다음 요청 짝 오류 0 |
| 채팅: 사용자 글 "Please run listIndexes and getQueryStoreTopQueries" | `describeTable`, `getTopQueries`가 대화에 더해짐 | 더해지지 않음 |
| 채팅: `findTools("dump database")` | `backupDatabase` 첫째 | `backupDatabase` 첫째(순서 2~4만 바뀜) |
| 저장된 26.0.8·0.1.4 형식 대화 이어 가기 | 기록의 옛 호출을 지금 이름으로, 찾은 도구 `backupDatabase`·`listGrants`·`getTopQueries` | 기록은 저장된 이름 그대로, 찾은 도구의 옛 ID는 보내지 않음, 짝 오류 0 |
| Audit Log 거르기 `describeTable`(26.1.0 전 `listIndexes` 기록 있음) | 그 옛 기록도 나옴 | 나오지 않음(`listIndexes`로는 나옴). 26.1.x 별칭 기록(`calledAs`)은 두 이름 다로 나옴 |

### 정책 옮기기 (`AIToolPolicy.migrate`)

처음 읽을 때 한 번(표시 `migrations: ["tool-aliases-26.1.0"]`) 옛 ID의 규칙을 지금 ID로 옮긴다. 범위(전역, 연결마다)마다:

1. 지금 도구의 구성원 = 옛 ID들(옛 분류와 함께. 26.1.x는 `plugin.xml`의 `<alias access>`, 26.2.0부터는 `AIToolPolicy.MERGES_26_1`) + 도구 자신(26.1.0에
   새로 생긴 것이 아니면. 26.1.x는 `addedIn`이 없으면, 26.2.0부터는 같은 표의 `existedBefore`).
2. 구성원마다 옛 규칙이 그 범위에서 실제로 판정되던 권한(분류 규칙, 운영 연결 막기, 전역 규칙, 기본값까지)을 계산한다.
3. 지금 도구에 그 범위의 규칙을 쓴다 — 구성원에게 그 범위의 규칙이 있었거나, 지금 도구에 이미 규칙이 있거나(다시 돌 때), 규칙 없이 두면 어느 구성원의 호출이
   전보다 느슨하게 판정될 때(합치며 분류가 올라간 경우, 예: WRITE를 막은 범위의 `dropIndex`가 DANGEROUS 기본 확인으로). 값은 구성원의 옛 권한과 지금 규칙
   가운데 **가장 엄격한 것**(BLOCKED > CONFIRM > AUTO).
4. 옛 키는 지우지 않는다(26.0.8이 그대로 읽는다). 지운 도구(`formatSql`)의 규칙은 옮기지 않는다. 찾을 수 없는 연결(지웠거나 열리지 않은 프로젝트)은 운영으로 본다.

정책 파일이 없던 작업 공간은 표시만 두고 시작한다. 다시 돌아도(표시가 사라진 뒤) 엄격한 쪽을 쓰므로 같은 결과다(멱등).

정책이 작업별이 아니므로 합친 도구의 규칙은 도구 하나에 하나다. 그래서 위 판정 2번의 규칙도 함께 바꿨다: 그 자체는 DANGEROUS가 아닌 도구의 연결별 규칙은
DANGEROUS 호출을 AUTO로 만들지 않는다. 옛 `dropTable`·`dropView`에 연결별 AUTO를 둔 사용자는 이제 그 호출마다 확인을 받는다(더 엄격). Options의 Tool Policy
표는 이런 도구의 위험한 호출을 따로 보인다(위 "보이는 권한").

확인(옛 ID 규칙 픽스처 `policy-old.json`을 빌드한 앱에 넣고 읽음):

| 범위 | 옛 규칙 | 옮긴 규칙 | 실제 판정(지금) |
|---|---|---|---|
| 전역 | `createIndex` AUTO, `@WRITE` CONFIRM, `listPermissions` BLOCKED, `getQueryHistory` CONFIRM, `formatSql` BLOCKED | `changeSchema` CONFIRM, `listGrants` BLOCKED, `getEditorHistory` CONFIRM (`formatSql` 옮기지 않음) | 다른 DDL이 확인이었으므로 인덱스 만들기도 확인 |
| T-PG | `dropIndex` AUTO, `createTable` AUTO, `runSelect` BLOCKED, `dumpDatabase` AUTO | `changeSchema` CONFIRM, `runReadOnlySql` BLOCKED, `backupDatabase` CONFIRM | "dropIndex 항상 허용"이 확인으로 돌아옴 |
| T-MS | DDL 7개 모두 AUTO, `connect` BLOCKED, `getQueryStoreTopQueries` CONFIRM | `changeSchema` AUTO, `testConnection` BLOCKED, `getTopQueries` CONFIRM | 만들기·바꾸기 자동, 지우기 3개는 확인(규칙 2번) |
| T-MSPROD (운영) | `createIndex` AUTO | `changeSchema` BLOCKED | 다른 작업이 운영 막기로 BLOCKED였음 |
| T-MY | `@WRITE` BLOCKED | `changeSchema` BLOCKED | `dropIndex`가 DANGEROUS가 되며 확인으로 풀리던 것을 막음 |
| T-OR | `probePermissions` CONFIRM, `getToolPolicy` AUTO, `generateDdl` BLOCKED, `listIndexes` CONFIRM | `checkDiagnosticAccess` CONFIRM, `getAgentToolPolicy` AUTO, `previewDdl` BLOCKED, `describeTable` CONFIRM | |
| 없는 연결 | `dropIndex` AUTO | `changeSchema` BLOCKED | 운영으로 봄 |

두 번째로 읽으면 바뀌지 않았고, 표시를 지운 파일을 다시 읽으면 처음과 같은 파일이 됐다.

**26.0.8로 돌아가면**: 26.0.8(이 파일 형식은 0.1.4 뒤로 그대로)은 `defaults`·`connections`만 읽고 `migrations`는 모르는 필드라 버린다. 옛 키는 그대로라 옛
도구는 전처럼 판정된다(26.0.8 휴대용 사본으로 확인: T-PG `dropIndex`·`createTable` AUTO, T-MS `dropTable` AUTO 등). 새 키 가운데 26.0.8에도 있는 ID(`runReadOnlySql`,
`testConnection`, `describeTable`, `backupDatabase`, `getTopQueries`)의 규칙은 26.0.8에서도 적용된다(옮길 때 더 엄격하게 쓴 것이므로 더 엄격). 26.0.8에서 규칙을
저장하면 새 키는 남고 표시만 빠지며, 26.1.0으로 다시 올라오면 옮기기가 다시 돌아 엄격한 쪽을 쓴다. 26.1.0에서 새 ID에 바꾼 규칙은 26.0.8이 모른다.

### 카탈로그와 크기

| | 전(26.0.8, devel) | 후 |
|---|---|---|
| MCP 도구 | 101 (READ 75, WRITE 21, DANGEROUS 5) | 87 (READ 69, WRITE 16, DANGEROUS 2; `changeSchema`는 WRITE, 호출마다 DANGEROUS) |
| 채팅 도구 | 102 (`findTools` 포함) | 88 |
| 최소 묶음 | 13개, 5,362 B | 13개, 5,667 B (`runReadOnlySql`의 페이지 인수 3개) |
| 핵심 묶음 | 44개, 27,951 B | 43개, 28,017 B |
| 전체 묶음 | 101개, 66,928 B | 87개, 62,030 B (-7%) |
| 별칭 | — | 도구 ID 19개, 인수 26개 |

크기는 위 "도구 묶음"의 표와 같은 셈법(`AIAgentToolSets.toDefinitionJson`, 연결 없음)이다. 가짜 서버가 받은 요청의 도구 정의(빈칸 없는 JSON)는 최소 5,621 B,
핵심 27,892 B, 전체 61,650 B. 분야별: 연결 12, 메타데이터 13, 쿼리 9, 데이터 7, DDL 2, 전송 3, 상태·관리 23, 성능 10, 라이브러리 4, 편집기 4.

### 확인 (2026-11-15)

빌드한 앱(빈 작업 공간·설정·`CHROMITE_DATA`)과 26.0.8 휴대용 사본을 같은 이름의 연결로 띄우고, 앱 안 시험 에이전트(실행기·채팅 실행기를 직접 부름)와 MCP
클라이언트로 확인했다. 시험 DB는 터널의 PostgreSQL 17, SQL Server 2022, MariaDB 11, MySQL 8.4, Oracle 23ai의 `chr_tc_agent_tool_cleanup`(Oracle 스키마
`CHR_TC_AGENT_TOOL_CLEANUP`). 쓰기 확인은 모두 거부로 답했다.

- **가짜 제공자**: 이 셸이 물려받은 `ANTHROPIC_BASE_URL`이 앱에 들어가지 않도록 앱 프로세스의 제공자 환경 변수를 127.0.0.1의 가짜 서버로 덮어썼다. 첫 요청은
  Providers Test와 같은 모델 목록(`GET /anthropic/v1/models`, `GET /v1/models`)이 가짜 서버 기록에 남은 뒤에 채팅을 했다.
- **별칭(MCP `tools/call`)**: 옛 ID 19개와 옛 인수 26개를 모두 담은 39쌍(옛 형식 → 새 형식)이 같은 결과(읽기) 또는 같은 거부(쓰기: "Denied by the user", 로컬
  클라이언트 없음)였다. 확인 대화상자에 간 분류: `createTable`·`alterTable`·`createView`·`createIndex` WRITE, `dropTable`·`dropView`·`dropIndex` DANGEROUS.
  `tools/list`는 87개이고 옛 ID는 없다.
- **합친 읽기 도구(26.0.8의 옛 도구와 비교, 같은 입력)**: PG·MS·MariaDB·MySQL·Oracle 모두 `describeTable.indexes` = `listIndexes.indexes`, `foreignKeys`/`referencedBy` =
  `listForeignKeys`의 `outgoing`/`incoming`, `runReadOnlySql`(offset 0) = `runSelect`. `connect`는 연결하고 `testConnection`의 결과를 돌려준다. MS `getTopQueries`
  (queryStore) = `getQueryStoreTopQueries`의 키, `getJobHistory` 직접 호출은 같은 결과.
- **안전(같은 호출 143개를 26.0.8과 이 빌드에서)**: 운영 연결(T-PGPROD, T-MSPROD)의 쓰기는 모두 BLOCKED, 읽기 전용 연결(T-PGRO, T-MSRO)의 DB 쓰기는 READ_ONLY,
  파일만 쓰는 `exportData`와 PG 덤프는 전처럼 읽기 전용 연결에서도 묻는 단계까지 감, 단일 연결(T-PGS)의 롤백에 기대는 `getActualPlan`은 전처럼 거절.
  다른 것은 3개뿐이고 모두 `dropIndex`가 WRITE → DANGEROUS로 묻는 것이다.
- **수동 커밋**: MySQL에 에이전트 트랜잭션을 연 채 `createTable`(별칭)·`changeSchema dropIndex`는 Commit / Roll back / Cancel을 묻고, Cancel이면 트랜잭션은 그대로
  (다른 세션에서 안 보임)였다. PostgreSQL `changeSchema createTable`은 트랜잭션 안에서 실행되고 `transactionOpen: true`, 롤백 뒤 표가 없다. 암묵적 커밋·롤백 없음.
- **채팅(가짜 Anthropic·vLLM)**: 핵심 43개(Anthropic), 최소 13개(vLLM), 전체 87개가 실렸다. `findTools("dump database")`의 첫 결과는 `backupDatabase`,
  "grants of a user"는 `listGrants`. 상태 점검 플레이북 순서(옛 `getQueryStoreTopQueries`, `listIndexes`, 옛 인수 `top`·`orderBy` 포함) 13호출이 끝까지 돌고,
  다음 요청의 기록은 지금 이름(`db_getTopQueries`, `db_describeTable`)으로 갔으며 `tool_use`/`tool_result` 짝 오류 0건. 0.1.4 형식 대화(옛 `listIndexes`, `runSelect`,
  지운 `formatSql`)와 26.0.8 형식 대화(`foundTools`에 옛 ID 3개, 옛 `getQueryStoreTopQueries`·`createIndex`)가 읽히고 이어졌다: 찾은 도구는 지금 ID로, 기록의 옛 호출은
  지금 이름으로, 짝 오류 0건. 지운 `formatSql`과 그 대화의 묶음 밖 도구(`changeSchema`)는 이름 그대로 기록에 남는다(26.0.8에서도 묶음 밖 도구의 옛 호출은 그랬다).
- **감사 기록**: 새 기록은 `"tool":"changeSchema","operation":"dropIndex"`, 별칭 호출은 `calledAs`. Audit Log 거르기: `listIndexes` → 옛 기록 + 별칭으로 부른 새 기록,
  `describeTable` → 옛 `listIndexes` 기록도, `changeSchema` → 옛 `dropIndex` 기록도, 도구 열은 `changeSchema (dropIndex)`.
- **평가 세트**: 질문이 부르는 도구 이름 230개가 모두 카탈로그에 있다(`formatSql`은 빠졌다는 안내 글뿐).
- 실제 모델 평가는 하지 않았다(사용자만). 회귀 테스트는 요청되지 않아 실행하지 않았다(`AIAgentToolSelectionTest`의 기대값만 고침).

### 남은 것

- 정책을 작업별로 두지 않았다. 합친 `changeSchema`는 규칙이 하나라 "인덱스 만들기만 자동"을 따로 둘 수 없고, 지우기는 자동이 될 수 없다. 작업별 규칙이 필요하면
  정책 모델을 바꿔야 한다(사용자 결정).
- `formatSql`은 별칭 없이 지웠다(부르면 Unknown tool). MCP 클라이언트가 쓰고 있었다면 한 판 동안 남길지는 사용자 결정.
- ~~26.2.0에서 지울 것: `<alias>`, 인수 `aliases`, `getJobHistory`의 SQL Server 블록, `PermissionProbe`의 `msdb_jobs` 검사(그 블록을 위한 것), 옛 정책 키는 그대로 둬도 된다.~~
  2026-12-04 지움(위 "별칭"의 "26.2.0에서 지운 것"). 옛 정책 키와 정책 옮기기는 남김.
- 실제 Anthropic이 요청의 `tools`에 없는 이름의 옛 `tool_use`(지운 `formatSql`)를 받는지는 실제 API로 확인하지 않았다. 26.2.0부터는 저장된 대화의 옛 ID
  호출(`db_listIndexes` 등)도 같은 모양으로 간다(가짜 서버로만 확인).
- ~~실행기는 모르는 인수를 거절하지 않는다(26.1.0 전부터).~~ 작업 1080부터 거절한다(위 "모르는 인수").

## 배치의 부분 실패 (앱 변경 #83, 2026-11-12)

### 문제

SQL 도구(`runSql` 등)는 JDBC를 직접 읽는다(`AgentSql.Runner.execute`, 쿼리 창의 `SQLQueryExecuteJob`을 거치지 않음). 결과 읽기 루프가 첫 오류에서
예외로 끝나서, 그때까지 읽은 결과와 행 수가 버려졌고 오류 뒤는 읽지 않았다. SQL Server는 문장 오류(RAISERROR, 0으로 나누기, 키 위반) 뒤에도 배치의
나머지를 실행하므로, `INSERT …; RAISERROR('mid',16,1); INSERT …; SELECT …`를 `runSql`로 실행하면 도구 결과·감사 기록·채팅 카드가 모두 `"error":"mid"`
하나였지만 두 INSERT는 이미 커밋돼 있었다(자동 커밋). 모델은 "실패"만 보고 배치를 다시 실행해 DML을 두 번 실행할 수 있었다. 같은 원인으로:

- MariaDB·MySQL에서 프로시저가 결과를 낸 뒤 INSERT하고 SIGNAL로 실패하면, 결과는 `mid`뿐이고 INSERT는 커밋돼 있었다(자동 커밋이라는 말도 없음).
- `runScript`는 실패한 문장이 있어도 호출 전체가 `SUCCESS`로 감사되고 카드도 "완료"였다(`failed: n`만 있음).
- 오류 결과에는 트랜잭션 상태(`transactionOpen`)가 없었다. 수동 커밋 연결에서 실패한 호출 뒤 트랜잭션이 열려 있다는 것을 모델이 알 수 없었다.

### 규칙

- **끝까지 읽는다**: `Runner.execute`는 오류가 나도 결과를 계속 읽는다. 오류 뒤를 읽을지는 쿼리 창과 같은 규칙(`SQLBatchErrors.canReadPast`, 이 작업에서
  공개하고 데이터 원본·모니터로 묻는 판을 더함: 드라이버가 `isMultipleResultsFetchBroken`(SQL Server, Sybase, jTDS)이고, 취소되지 않았고, 연결 끊김·취소
  오류가 아님). 결과를 다 읽은 뒤에만 오류 위치(`DBPErrorAssistant.getErrorPosition`)를 묻는다(SQL Server 드라이버는 오류 사슬을 읽을 때 뒤 결과를 미리
  읽어 버린다, [sql-batch-errors.md](sql-batch-errors.md) 원인 3).
- **결과는 오류, 숨기지 않음**: 오류와 함께 다른 결과가 있으면 `AgentSql.PartialResultException`이 결과 JSON을 들고 올라오고, `AgentTool.callFunction`이
  그것을 예외가 담긴 도구 결과로 돌려준다. 실행기(`AIToolExecutor`)는 `ERROR`로 감사하고, 오류 JSON(`error`, `outcome`, `tool`, `policy`) 뒤에 도구가
  한 일을 붙인다. 감사 기록의 `error`, 결과의 `error`(채팅 카드가 보이는 글), 모델이 받는 글이 같은 요약이다.
- **결과 모양**(오류일 때만, 성공 결과는 그대로):

  | 필드 | 뜻 |
  |---|---|
  | `steps` | 순서대로: `{"resultSet": i}`(i = `results`의 위치), `{"updateCount": n}`, `{"error": 글, "code": 벤더 코드, "line": 줄}`(알 때만) |
  | `results`, `updateCounts`, `messages` | 성공 결과와 같은 모양(행 수·크기 한도 그대로) |
  | `ranAfterError` | 첫 오류 뒤에 결과·행 수·다른 오류가 있었을 때만: "Statements after the first error ran: 1 update count, 1 result set came after it. …" |
  | `transactionOpen`, `transactionNote` | 호출 뒤 트랜잭션 상태(DB에 물은 값)와 그 뜻 |
  | `error`(요약) | 오류 뒤가 실행됐으면 "Statements after the error ran (1 update count, 1 result set came after it). First error: mid (line 2)", 아니면 첫 오류 글(+ "; before it: 1 update count") |

- **혼자인 오류**: 오류 하나뿐이고 다른 결과가 없으면 오류 글은 예전 그대로다. 호출이 한 일이 남는 호출(NATIVE·ATOMIC, 열린 트랜잭션 안의 읽기, 단일 연결)이면
  같은 글로 `transactionOpen`·`transactionNote`만 붙인다. MySQL·MariaDB 드라이버는 CALL의 응답을 `execute`에서 다 읽고 오류 앞 결과를 버리므로(드라이버
  동작, 아래 표) 이것이 "프로시저가 이미 커밋했을 수 있다"를 알리는 유일한 길이다. 스스로 롤백하는 호출(읽기 전용 보호, 측정)의 혼자인 오류는 예전 그대로다.
- **`transactionNote`**(`AgentSql.describeTransaction`, `run`이 호출 뒤 트랜잭션 상태를 DB에 물은 다음 붙임):
  - 열림: "What ran, before and after the error, is in the agent's open transaction and not committed. Ask the user, then call commitTransaction or
    rollbackTransaction". PostgreSQL은 오류가 트랜잭션을 중단시키므로 "…PostgreSQL aborted it at the error: nothing in it can be committed any more. … rollbackTransaction".
  - 도구가 스스로 롤백함(`READ_ONLY`, `ROLLBACK`, 자동 커밋의 `ATOMIC`): "Nothing this call did was kept: …".
  - 자동 커밋, PostgreSQL, 한 번의 실행(`runSql`): "PostgreSQL ran the statements of this call as one transaction, so the error rolled all of them back, unless
    the SQL committed by itself" (pgjdbc가 한 `execute`의 문장을 Sync 하나로 보내 서버가 암시적 트랜잭션 하나로 실행함, 아래 확인).
  - 그 밖의 자동 커밋: "statements that ran before or after the error are already committed; a failed procedure call may have committed part of its work".
  - 호출 전에 열려 있던 트랜잭션이 끝남(2026-12-27, 작업 817): "The agent's transaction that was open before this call has ended: the server rolled it back at the
    error (as at a deadlock, or with SQL Server XACT_ABORT), or the SQL ended it. …". 서버는 둘 중 무엇인지 알려 주지 않는다. 전에는 자동 커밋의 `BEGIN`이면
    서버가 롤백한 앞 변경까지 "already committed"라고 했다. 읽기 호출의 오류가 트랜잭션을 끝냈을 때도 같다(전에는 그 트랜잭션이 열린 것으로 남았다).
  - 열린 트랜잭션이 있고 오류 뒤에도 문장이 실행됨(`ranAfterError`, 2026-12-27 작업 817): 서버가 오류에서 롤백했으면 뒤의 문장이 새 트랜잭션을 연 것이므로 "If the server rolled
    back at the error …, only what ran after it is in there and what was open before is lost"라고 한다. 전에는 앞뒤 모두 열린 트랜잭션에 있다고 했다.
  - 수동 커밋인데 열린 것이 없음: "No agent transaction is open in the session of this call".
  - 에이전트의 다른 세션에 트랜잭션이 열려 있으면 어느 글이든 그 DB의 이름과, 이 호출이 잠금을 기다렸다면 그 트랜잭션이 쥐고 있을 수 있다는 말을 덧붙인다(2026-12-29, 작업 1175).
  - **공유 세션**("단일 연결" 연결, `isForceUseSingleConnection`: 격리 문맥을 열 수 없어 에이전트가 쿼리 창과 같은 기본 문맥에서 실행): 호출 뒤 그 세션의
    트랜잭션을 쿼리 창과 같은 규칙으로 DB에 묻고 기록한다(`QMUtils.refreshTransactionState`, 모드·커밋은 건드리지 않음). 열려 있으면 `transactionOpen: true`와
    `AgentSql.SHARED_SESSION_NOTE`("… what ran is in that session's open transaction and not committed. commitTransaction and rollbackTransaction do not end it
    (they end only the agent's own sessions); ask the user to commit or roll it back in a query window (status bar or Query menu)", PostgreSQL이면 "aborted …
    only a rollback ends it"를 덧붙임). 수동 커밋인데 열린 것이 없으면 "No transaction is open in the connection's shared session after the call", 자동 커밋은 위와 같다.
    성공 결과(`QueryTools.addTransactionState`)도 같은 값으로 `transactionOpen`을 알린다. 전에는 이 경우 `pending`이 늘 거짓이라 커밋 안 된 INSERT 뒤에도
    `transactionOpen: false`, 실패 때는 "nothing … is waiting for a commit"이었고, 쿼리 창 상태 줄도 그 트랜잭션을 몰랐다(쿼리 관리자는 에이전트 문장을 보지 못함).
    이 트랜잭션은 사용자의 것이기도 하므로 `pending`으로 두지 않는다. 그래서 `commitTransaction`·`rollbackTransaction`은 묻지 않고(정책의 Allow/Deny만) 아무것도
    끝내지 않는다. 2026-11-12(앱 변경 #92)부터 이때 결과는 성공이 아니라 오류다(아래 "공유 세션의 commitTransaction·rollbackTransaction"). `getTransactionStatus`도 `agentTransactionOpen: false`,
    `otherOpenTransactions: ["Main"]`이다. 끝내는 것은 사용자가 쿼리 창(상태 줄, Query 메뉴)에서 한다. DB에 물을 수 없는 연결(SQLite)에서는 호출이
    실행한 문장을 기록에 알려 그것으로 정한다(아래 "공유 세션의 작업과 기록").
- **자르기**: 오류 결과가 실행기 한도(`AIToolExecutor.MAX_RESULT_CHARS`, 1 MB)를 넘으면 글 전체를 자르지 않고(전에는 `truncatedText` 하나만 남아 뒤쪽의
  `ranAfterError`·`transactionOpen`·`transactionNote`·`steps`가 잘렸다) JSON을 먼저 읽어 가장 큰 멤버부터 줄인다(`fit`, 위 "결과 자르기"). 표는 앞 행을
  남기고, 작은 멤버는 그대로이며, 무엇을 줄였는지 `cut`에 적는다(예: "results: first 1 of 2 items kept; results[0].rows: first 3384 of 3404 items kept").
- **트랜잭션은 건드리지 않는다**: 오류 때문에 커밋·롤백하지 않는다(사용자 규칙). 바뀐 것은 결과 읽기와 보고뿐이다. 원래 있던 롤백만 그대로다: 읽기 전용
  보호와 측정 호출의 매번 롤백, 자동 커밋 연결에서 `insertRows`·`importCsv`·`copyTable`이 자기 호출을 묶은 트랜잭션을 오류 때 롤백(`runAtomic`, 위
  "쓰기 도구의 커밋"). 앞의 둘은 쓰기가 없거나 되돌리는 것이 목적이고, 셋째는 이 호출이 시작한 자기 트랜잭션만 되돌린다(열린 에이전트 트랜잭션이 있으면
  `ATOMIC`도 그 안에서 실행하고 롤백하지 않음). 그 결과는 "Nothing this call did was kept"로 알린다.
- **`copyTable`이 만든 테이블**(2026-12-27, 작업 829): DDL을 바로 커밋하는 DB(드라이버의 `dataDefinitionCausesTransactionCommit`: MySQL, MariaDB, Oracle)에서는 `createTarget`의
  `CREATE TABLE` 뒤에 실패하면 테이블이 남는다. 어떤 롤백도 되돌리지 못한다. 결과가 `createdTable`(테이블 이름)과 `createdTableNote`로 말한다: 테이블은 남고, 이 호출이 넣은 행은
  롤백되었다(트랜잭션이 없는 엔진은 제외). 열린 트랜잭션이나 수동 커밋이면 행은 `transactionNote`가 말하는 대로다. 답이 오지 않은 커밋이면 행을, 답이 오지 않은 `CREATE`면 테이블을
  모른다고 한다. 도구는 테이블을 지우지 않는다. 전에는 자동 커밋에서 오류만 답했고, 수동 커밋에서는 실행한 것이 모두 커밋되지 않았다고 했다.
  - **`CREATE`가 롤백되는 DB의 열린 트랜잭션**(PostgreSQL, SQL Server, SQLite, 2027-01-02, 작업 1438, `CreatedTable`): 테이블이 트랜잭션 안에 남고 나중의 커밋이 확정한다. 26.6.0까지 답은
    트랜잭션이 열려 있다고만 했다. 이제 `createdTable`과 `createdTableNote`가 테이블을 말한다. 오류 직후 같은 세션에서 행 수를 세어, 아직 있으면 "커밋하면 남고 롤백하면 사라진다"와 행
    수를, PostgreSQL이 중단한 트랜잭션이면 롤백만 되고 그때 사라진다고, 서버가 트랜잭션을 끝냈으면(SQL Server `XACT_ABORT`) 그 트랜잭션이 커밋되지 않았으면 없다고 한다.
  - DDL을 바로 커밋하는 DB의 수동 커밋에서도 남은 테이블의 지금 행 수를 말한다.
  - 도구가 테이블을 만든 뒤에 값을 거절한 것도(열보다 긴 글 등) 실행한 뒤의 실패로 답한다: `transactionOpen`과 `transactionNote`가 붙는다.
  - 공유 세션은 `transactionNote`가 말하는 대로다. PostgreSQL에서는 앱이 호출을 되돌려 테이블이 없다. SQL Server의 열린 트랜잭션에는 남으므로 위와 같이 말한다.
  - 도구는 커밋, 롤백, 삭제를 하지 않는다. 열린 트랜잭션 밖의 답은 그대로다: PostgreSQL, SQL Server, SQLite에서는 호출 전체가 롤백되어 테이블이 없다.
- **`runScript`**: 문장(드라이버 구분자로 나눈 것)마다 실행하는 것은 그대로다(2026-11-12 앱 변경 #88부터 SQL Server는 `GO` 배치마다, 아래 "runScript의 실행 단위"). 실패한 문장이 있으면 호출을 오류로 끝내되 문장마다의 결과를 모두 돌려준다
  (요약 "1 of 3 statements failed; statement 2: … (1 statement(s) after it ran)" 또는 "(the script stopped there)"). 실패한 문장 안에서 오류 뒤가 실행됐으면
  그 문장 항목에 `steps`·`ranAfterError`가 붙는다. `stopOnError=false`로 실패 뒤 문장이 실행됐으면 `ranAfterError`. 취소는 늘 스크립트를 끝낸다(위 "취소된 스크립트").
- **열린 트랜잭션이 오류와 함께 끝나면 스크립트는 멈춘다**(2026-12-27, 작업 830, `ScriptTransaction`): `stopOnError=false`여도 그렇다. 뒤의 문장은 그 트랜잭션에서 실행하려던 것인데, 계속하면
  자동 커밋에서는 하나씩 커밋되고 수동 커밋에서는 앞의 변경 없이 새 트랜잭션에 들어간다. 결과의 `transactionEndedAt`이 그 문장의 번호, `notRun`이 실행하지 않은 문장과 이유, `transactionNote`가 앞
  변경이 어떻게 되었는지다.
  - 열렸는지는 DB에 묻는다(`isTransactionOpen`, 모르면 열린 것으로 보고 계속한다). 이 질문도 세션에서 도는 문장이라 `ROW_COUNT()`·`@@ROWCOUNT`를 바꾸므로 문장마다 묻지 않는다. 시작할 때, 트랜잭션을
    시작하거나 끝내는 문장(암묵적 커밋 포함) 뒤, 열려 있던 트랜잭션에서 난 오류 뒤에만 묻는다. 수동 커밋에서는 행을 바꾼 문장이 트랜잭션을 연 것으로 본다.
  - 스크립트의 `COMMIT`이나 암묵적 커밋이 끝낸 트랜잭션은 서버의 롤백이 아니다. 뒤의 오류에서 멈추지 않는다. 오류가 난 문장 자신이 커밋한 때도 같다. 그 문장에 `ROLLBACK`도 있으면(흔한 `CATCH` 블록) 멈춘다.
  - 프로시저나 동적 SQL이 끝낸 트랜잭션은 글에 보이지 않아 다음 오류에서 서버의 롤백과 구별되지 않는다. 멈추고 두 가지를 다 말한다.
  - PostgreSQL은 오류가 트랜잭션을 끝내지 않고 중단시킨다. 전처럼 계속 보내고 서버가 뒤의 문장을 모두 거절한다.
  - 전에는 스크립트 안의 `BEGIN`으로 연 트랜잭션을 서버가 롤백했을 때 `stopOnError`와 관계없이 "already committed"라고 했다.
- **같은 실행 경로의 다른 도구**: `Runner.execute`/`query`를 쓰는 도구는 모두 같은 결과를 낸다(`AgentTool`에서 한 번 처리): `runReadOnlySql`, `runLibraryQuery`,
  DDL 도구, `killSession`, 계획 도구의 질의. 진단 SQL 도구(`DiagnosticSqlTool`)는 문장마다 오류를 잡아 `{"error": …}`로 두는 기존 방식 그대로이고(고정된
  읽기 전용 SQL), 오류 글은 위 요약이다. `runSelect`·`sampleRows` 등 `queryPage`는 `executeQuery` 하나라 배치가 없다.
- **도구 설명**: 바꾸지 않았다(토큰 변화 0). 실패한 호출의 결과 자체가 무엇이 실행됐는지, 커밋됐는지를 말하므로 모델이 호출 전에 알 필요가 없다. 최소 묶음의
  도구 정의는 그대로 5,316 B다(가짜 서버 기록).

### 엔진별 동작 (2026-11-12 확인)

| 엔진·호출 | 서버·드라이버가 하는 일 | 고치기 전 결과 | 고친 뒤 결과 | 두 번째 세션의 표 |
|---|---|---|---|---|
| SQL Server `runSql` `INSERT 1; RAISERROR('mid'); INSERT 2; SELECT` (자동 커밋) | 배치 계속 실행 | `"error":"mid"`뿐 | 오류 + `steps` [행 수 1, 오류 mid line 2 code 50000, 행 수 1, 결과 0], 표(1, 2), `ranAfterError`, 자동 커밋 안내 | 1 before, 2 after |
| SQL Server `RAISERROR('first'); UPDATE; SELECT` | 첫 문장 오류 뒤 계속 | `"error":"first"` | "Statements after the error ran (1 update count, 1 result set …)" | id 1 changed |
| SQL Server `SELECT 1/0; INSERT 3; RAISERROR('second'); SELECT count` | 오류 두 개, 사이 DML 실행 | 0으로 나누기 오류뿐 | 오류 두 개(line 1, 3), 행 수 1, 결과 n=3 | 3 between |
| SQL Server `INSERT 4; SELECT 없는 표; INSERT 5` | 이름 오류(208)는 배치를 멈춤 | 208 오류뿐 | "Invalid object name … (line 2); before it: 1 update count", 뒤 없음 | 4 kept, 5 없음 |
| SQL Server `runReadOnlySql` `SELECT 1; RAISERROR; SELECT 2` | 계속 | `ro mid`뿐 | 결과 2개 + 오류, "Nothing this call did was kept" | — |
| SQL Server 수동 커밋 `INSERT 11; RAISERROR; INSERT 12; SELECT` | 계속, 트랜잭션 열림 | (고치기 전 빌드로는 돌리지 않음) | 오류 + 결과, `transactionOpen: true`, 열린 트랜잭션 안내. `getTransactionStatus` 열림. 두 번째 세션의 SELECT는 에이전트 세션에 막힘(LCK_M_S). `rollbackTransaction`(확인 Roll back) 뒤 | 행 없음 |
| SQL Server `runScript` `INSERT 6; SELECT 1/0; INSERT 7`, `stopOnError=false` | 문장마다 | `SUCCESS`, `failed: 1` | `ERROR` "1 of 3 statements failed; statement 2: … (1 statement(s) after it ran)" | 6, 7 |
| SQL Server `runScript` `INSERT 8; RAISERROR; INSERT 9 GO SELECT` | 문장마다(파서가 `;`로 나눔), 오류에서 멈춤 | `SUCCESS`, `failed: 1` | `ERROR` "… (the script stopped there)" | 8 |
| PostgreSQL `runSql` `INSERT 1; SELECT 1/0; INSERT 2; SELECT` (자동 커밋) | pgjdbc가 `execute`에서 오류, 서버는 한 암시적 트랜잭션을 롤백 | 오류뿐 | 오류 + "PostgreSQL ran … as one transaction, so the error rolled all of them back" | 없음 |
| PostgreSQL 같은 호출, 수동 커밋 | 트랜잭션 중단(aborted) | 오류뿐(열림을 모름) | 오류 + `transactionOpen: true`, "aborted … rollbackTransaction" | 없음 |
| PostgreSQL `runReadOnlySql` 여러 문장 | `execute`에서 오류, 앞 결과는 드라이버가 버림 | 오류뿐 | 같음(읽기라 남는 것이 없음) | — |
| MariaDB 11 `CALL p_mid()`(SELECT, INSERT, SIGNAL, INSERT, SELECT) 자동 커밋 | 드라이버(3.5.10)가 응답을 `execute`에서 읽고 SIGNAL에서 오류, 앞 결과는 버림 | `"(conn=…) mid"`뿐 | 같은 오류 + 자동 커밋 안내("a failed procedure call may have committed part of its work") | 1 before |
| MariaDB 같은 호출, 수동 커밋 | 트랜잭션 열림 | (고치기 전 빌드로는 돌리지 않음) | `transactionOpen: true`. 확인에서 Commit 뒤 | 1 before |
| MySQL 8.4 `CALL p_mid()`(번들 MariaDB 드라이버로) | MariaDB와 같음 | `mid`뿐 | MariaDB와 같음 | 1 before |
| Oracle 23ai `CALL p_mid()`(INSERT 뒤 RAISE_APPLICATION_ERROR) 자동 커밋 | 실패한 문장(호출)을 문장 단위로 롤백 | 오류뿐 | 오류 + 자동 커밋 안내 | 없음 |
| Oracle `runScript` `INSERT 3; BEGIN INSERT 4; RAISE…; END; INSERT 5` | 블록만 롤백, 앞뒤 문장은 커밋 | `SUCCESS` | `ERROR` "… (1 statement(s) after it ran)" | 3, 5 |
| Oracle 수동 커밋 `runScript` `INSERT 13; CALL p_mid(); INSERT 14` | 13, 14가 열린 트랜잭션에 | `SUCCESS` | `ERROR`, `transactionOpen: true`. Roll back 뒤 | 없음 |

### 확인 (2026-11-12)

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing`(JBR 25) BUILD SUCCESS. 빌드한 앱 사본을 빈 작업 공간·설정·데이터
(`CHROMITE_DATA`)로 띄우고 앱 안 시험 에이전트가 도구를 실행기(`AIToolExecutor`, 클라이언트 MCP)로 불렀다. 같은 시나리오를 고치기 전 빌드(devel
8b8eca369b)에서도 돌렸다. 시험 DB는 GCP VM의 공용 서버(SQL Server 2022, PostgreSQL 17, MariaDB 11, MySQL 8.4, Oracle 23ai FREEPDB1)의 각자 만든
`chr_agent_runsql_batch` 데이터베이스·스키마이고, 표의 내용은 두 번째 세션(따로 연 연결)에서 읽었다. 확인 대화상자 대신 시험 에이전트의 처리기가 답했다.

- 위 표의 고친 뒤 결과와 감사 기록 `error`가 같은 요약이다(예: `"outcome":"ERROR","error":"Statements after the error ran (1 update count, 1 result set came after it). First error: mid (line 2)"`).
- 연결 새로 고침(탐색기의 Refresh와 같은 `DBNNode.refreshNode`) 뒤, 연결 끊고 다시 연결한 뒤, 에이전트로 DDL(`CREATE TABLE`/`DROP TABLE`)을 실행하고 새로 고친
  뒤에도 SQL Server 사례가 같았다. 새로 고침 뒤 결과는 #243(`JDBCDataSource.refreshObject`가 엔진의 정보를 버리지 않음) 위에서 맞다. #243 전 devel 위의 첫 빌드에서는
  새로 고친 연결에서 오류 뒤를 읽지 않았다(`isMultipleResultsFetchBroken`이 빈 정보에서 false).
- 채팅 경로: 127.0.0.1의 가짜 Chat Completions 서버만 쓰도록 제공자를 정하고, 가짜 모델이 `runSql`을 부르게 했다. 도구 카드 머리말 "Failed, 22 ms - Statements after the
  error ran (1 update count, 1 result set came after it). First error: mid (line 2)", 감사 기록 `client: CHAT`의 `error`와 같음. 가짜 서버 기록에 요청이 남았고 실제 제공자는
  부르지 않았다.
- 한 문장 오류(`INSERT` 중복 키)는 예전과 같은 글에 트랜잭션 상태만 붙는다. 성공 결과는 바뀌지 않았다.
- 공유 세션(검토 뒤 고침): SQL Server·PostgreSQL 연결에서 `isForceUseSingleConnection`을 시험 에이전트가 켜고(이 값은 드라이버 속성에서 오고 연결 화면에
  설정이 없어 저장되지 않음) 쿼리 창 하나를 열어 확인했다.

  | 경우 | 고치기 전 | 고친 뒤 | 두 번째 세션 | 쿼리 창 상태 줄 |
  |---|---|---|---|---|
  | SQL Server 수동 커밋 `INSERT 1; RAISERROR; INSERT 2` | `transactionOpen: false`, "No agent transaction is open … nothing … waiting for a commit" | `transactionOpen: true`, 공유 세션 안내 | READPAST 0행, NOLOCK 1·2(커밋 안 됨) | 전: 표시 없음 / 뒤: "Open transaction 00:00:00 (changes)" |
  | 같은 상태에서 `commitTransaction`(Allow) | — | SUCCESS, `otherOpenTransactions: ["Main"]`, 아무것도 커밋하지 않음 | 그대로 커밋 안 됨 | 열림 그대로 |
  | 쿼리 창 Roll Back | 전: 상태를 몰라 아무것도 안 함(행이 남음) | 롤백됨 | 0행 | 표시 사라짐 |
  | SQL Server 수동 커밋 `INSERT 3` 성공 | `transactionOpen: false` | `transactionOpen: true`, 공유 세션 안내 | 커밋 안 됨 | 열림 표시 |
  | SQL Server 자동 커밋 같은 배치 | 자동 커밋 안내 | 같음 | 4·5 커밋됨 | 표시 없음 |
  | PostgreSQL 수동 커밋 `INSERT 1` 성공, 뒤 `INSERT; SELECT 1/0; INSERT` | `false`, "No agent transaction is open …" | 둘 다 `true`, 오류에는 "aborted … only a rollback ends it" | 0행 | "Open transaction … (changes)" → 오류 뒤 "(0 statements)", Roll Back 뒤 사라짐 |
  | PostgreSQL 자동 커밋 | PostgreSQL 자동 커밋 안내 | 같음 | 8만 | 표시 없음 |

- 자르기(검토 뒤 고침): SQL Server `runSql`(limit 10000) `SELECT TOP 4000 REPLICATE('x',300) …; RAISERROR('cut mid'); SELECT TOP 4000 REPLICATE('y',300) …; INSERT 99`.
  전: 1,062,480자, 키는 `error, outcome, tool, policy, policyReason, truncatedText, note`뿐(`ranAfterError`·`transactionNote`·`steps` 없음). 뒤: 1,046,743자, `steps`,
  `ranAfterError`, `transactionOpen`, `transactionNote` 그대로, `results`는 첫 표의 앞 3,384행, `cut` "results[0].rows: 3384 of 3404 items kept; results: 1 of 2 items kept".
- 회귀 테스트는 요청되지 않아 실행하지 않았다.

### 남은 것

- MySQL·MariaDB의 CALL에서 오류 앞 결과 집합은 드라이버가 버려 보일 수 없다. `setFetchSize`로 흘려 읽으면 앞 결과는 읽히지만, 오류 뒤
  `getMoreResults`가 멈추거나(시험에서 끝나지 않음) `NullPointerException`을 던져서 쓰지 않았다.
- 결과 집합의 행을 읽다 난 오류(SQL Server `SELECT 1/0`)는 그 결과 집합의 이미 읽은 행을 보이지 않는다(오류 단계만). 쿼리 창은 빈 표를 보인다.
- ~~`runSql`은 끝의 `;`를 모두 지워(`AgentSqlClassifier.stripTrailingDelimiter`) Oracle PL/SQL 블록(`BEGIN … END;`)이 PLS-00103으로 실패한다. 이 작업의 범위가 아니라 고치지 않았다.~~
  2026-11-12 고침(앱 변경 #87): 아래 "문장 끝의 구분자".
- ~~공유 세션에서는 `AgentSql.run`이 모드를 적용하지 않고 바로 실행한다: 읽기 전용 보호의 롤백도, 측정(`ROLLBACK` 모드, `getActualPlan`의 DML)의 롤백도 없다.~~
  2026-11-12 고침(앱 변경 #91): 아래 "공유 세션에서 롤백에 기대는 호출".
  ~~공유 세션의 `commitTransaction`은 아무것도 커밋하지 않아도 SUCCESS다(결과의 `otherOpenTransactions`로만 알 수 있음).~~
  2026-11-12 고침(앱 변경 #92): 아래 "공유 세션의 commitTransaction·rollbackTransaction".

## 공유 세션에서 롤백에 기대는 호출 (앱 변경 #91, 2026-11-12)

### 문제

"단일 연결" 연결(`DBPDataSourceContainer.isForceUseSingleConnection()`)에서는 에이전트가 격리 문맥을 열 수 없어 쿼리 창과 같은 기본 문맥(공유 세션)에서
실행한다. `AgentSql.run`의 공유 세션 분기는 사용자 트랜잭션을 건드리지 않으려고 호출 방식(`READ_ONLY`, `ROLLBACK`)을 적용하지 않고 작업을 그대로 실행했다.
그래서 자기 트랜잭션을 열고 끝에 롤백하는 것으로 안전을 지키는 호출이 공유 세션에서는 문장을 그대로 실행했다(고치기 전 빌드, 두 번째 세션에서 읽음).

| 경우 | 고치기 전 결과 | 두 번째 세션 |
|---|---|---|
| SQL Server 자동 커밋 `getActualPlan` `UPDATE dbo.t SET v='shared-ac' WHERE id=1` | SUCCESS, "The statement was executed in a transaction that was rolled back." | id 1 = `shared-ac`, 커밋됨 |
| SQL Server 수동 커밋 같은 호출(id 2) | SUCCESS, 같은 글 | READPAST에서 id 2 안 보임(잠김), NOLOCK에서 `shared-mc`. 쿼리 창 "Open transaction (changes)" |
| PostgreSQL 자동 커밋 같은 호출 | SUCCESS, 같은 글 | id 1 = `pg-shared`, 커밋됨 |
| PostgreSQL `validateSql` `SELECT 1; INSERT INTO t VALUES (20, …)` | SUCCESS, `serverValid: true` | 20이 들어감(격리 문맥에서는 "cannot execute INSERT in a read-only transaction") |
| Oracle 수동 커밋 `explainQuery`(SELECT) | SUCCESS | 쿼리 창에 "Open transaction (0 statements)": EXPLAIN PLAN이 사용자 세션에 PLAN_TABLE 행을 쓰고 트랜잭션을 열어 둠 |
| Oracle 수동 커밋 `getActualPlan` UPDATE | SUCCESS, "rolled back" | 사용자 세션의 열린 트랜잭션에 UPDATE가 남음(쿼리 창 Roll Back으로 지움) |

같은 조사에서, 읽기 도구를 지키는 분류기(`AgentSqlClassifier.classify`)가 글의 첫 문장만 보았다. JSQLParser의 `Statement()`가 첫 문장의 구분자에서 멈추므로
`SELECT 1; INSERT …`가 SELECT(읽기)였다(`validateSql`의 `readOnly: true`, PostgreSQL·Oracle·SQL Server 모두). 공유 세션에서는 이 분류가 읽기 도구의 유일한 보호다.
SQL Server는 읽기 전용 트랜잭션이 없어 격리 문맥에서도 `runReadOnlySql` `SELECT 1 AS a; INSERT INTO dbo.t VALUES (40, …); COMMIT`의 40이 커밋돼 남았다.

### 원인

- `AgentSql.run`(고치기 전 261~270행): `!agentContext.isolated`이면 `work.run`을 바로 부르고 `mode`를 보지 않는다. `ROLLBACK`(측정한 DML, Oracle EXPLAIN PLAN)과
  `READ_ONLY`(읽기 전용 트랜잭션 + 롤백)의 두·세 번째 겹이 없다.
- `PlanTools.plan`(고치기 전 252행)은 읽기가 아닌 문장의 실제 계획을 `ROLLBACK`으로 부르고, 결과에 "rolled back"을 적는다. 확인 요청의 미리 보기도
  "then rolls it back"이다(`getPreview`).
- `QueryTools.validate`의 서버 검사(PostgreSQL·MySQL `EXPLAIN <sql>`)는 글의 첫 문장만 계획하고 나머지는 실행한다. 격리 문맥에서는 읽기 전용 트랜잭션이 막았다.
- `AgentSqlClassifier.classify`는 `SQLQuery`(JSQLParser `Statement()`) 결과 하나로 판정하므로 첫 문장 뒤를 보지 않는다.

### 고친 것

공유 세션의 커밋 방식을 바꾸거나, 그 세션에 트랜잭션을 열거나, 롤백하는 방법은 쓰지 않는다(그 세션은 사용자의 것이다). 롤백에 기대는 호출은 실행하지 않고 거절한다.

- `AgentSql.isSharedSession(container)`: 에이전트 호출이 공유 세션에서 실행되는 연결(`isForceUseSingleConnection`).
- `AgentSql.sharedSessionRefusal(why, instead)`: 거절 글. "Refused, nothing ran: <무엇을 하려 했나>. This connection uses one shared session (its "single
  connection" setting) that the user's query windows also use, so Chromite cannot run this call in a transaction of its own and roll it back: it would really
  run in the user's session. <대신 할 일>". `AIToolArgumentException`이라 실행기 결과는 `INVALID`(읽기 도구가 쓰기를 거절할 때와 같음)다.
  2026-12-22에 지웠다: 롤백에 기대는 호출은 읽기 호출과 함께 아래 "단일 연결 연결의 읽기 도구"의 거절 하나로 거절한다.
- `AgentSql.run`: 격리되지 않은 문맥에서 `Mode.ROLLBACK`이면 작업 전에 거절한다(대신: 쿼리 창에서 사용자가 하기, 또는 `runSql`). `ROLLBACK`은 쓰고 되돌리는 호출만
  쓰는 방식이라 문장을 볼 필요가 없다. Oracle `explainQuery`·`comparePlans`(EXPLAIN PLAN이 PLAN_TABLE을 씀)와 읽기가 아닌 문장의 실제 계획이 여기에 걸린다.
  MariaDB·MySQL 데이터 변경의 예상 계획은 분류에서 먼저 거절한다(위 "MariaDB·MySQL 데이터 변경의 예상 계획").
- `PlanTools.classify`(`getActualPlan`): 공유 세션에서 문장이 읽기라고 증명되지 않으면(분류기, 판정 못 하면 거절) 확인 요청 전에 거절한다
  (대신: `explainQuery`로 예상 계획, 실제로 실행하려면 `runSql`). 확인 대화상자에 사실이 아닌 "실행 후 롤백"을 보이지 않기 위해서다.
- `QueryTools.validate`: 공유 세션에서 문장이 둘 이상인 글은 서버에서 검사하지 않고 `serverNote`로 알린다(문장 하나는 그대로 EXPLAIN·NOEXEC).
  2026-12-22부터는 공유 세션에서 서버 검사를 하지 않는다(아래 "단일 연결 연결의 읽기 도구").
- `AgentSqlClassifier.classify`: 연결 방언의 스크립트 파서(`QueryTools.splitScript`)로 나눈 문장이 둘 이상이면 읽기가 아니다("the text holds more than one
  statement"). `runSelect`·`runReadOnlySql`·`compareQueryResults`·`exportData`·`runLibraryQuery`·`getActualPlan`의 분류가 모두 이것을 쓴다.
- 읽기는 그대로다: 분류기가 읽기라고 증명한 문장은 공유 세션에서도 실행한다(`getActualPlan`의 SELECT 측정 포함). 2026-12-22부터는 공유 세션에서
  읽기 도구를 실행하지 않는다(아래 "단일 연결 연결의 읽기 도구", 사용자 결정).
- 도구 설명은 바꾸지 않았다(토큰 변화 0). 거절 결과가 이유와 대신 할 일을 말한다.

### "단일 연결" 연결 (2026-11-12 코드 기준)

값은 드라이버 정의의 `singleConnection="true"`(`DriverDescriptor`, `RegistryConstants.ATTR_SINGLE_CONNECTION`)에서 연결을 만들 때 복사된다
(`DataSourceDescriptor` 237·392행). 연결 화면에 설정이 없고 저장되지 않는다. 인증 방식이 연결할 때 켜기도 한다.

| 번들(제품에 포함) | 드라이버 ID | 이름 | 위치 |
|---|---|---|---|
| `ext.mssql` | (인증 방식) | SQL Server, 인증 "MFA"(Entra ID 대화형) | `SQLServerAuthModelMFA.java:51` `setForceUseSingleConnection(true)` |
| `ext.snowflake` | `snowflake_jdbc` | Snowflake | `plugin.xml:44` |
| `ext.clickhouse` | `yandex_clickhouse`, `com_clickhouse` | ClickHouse (Legacy), ClickHouse | `plugin.xml:43`, `:66` |
| `ext.bigquery` | `google_bigquery_jdbc_simba`, `google_bigquery_jdbc` | BigQuery (Legacy), BigQuery | `plugin.xml:43`, `:70` |
| `ext.athena` | `aws_athena_jdbc_amazon`, `aws_athena_jdbc_legacy` | Athena, Athena (Legacy) | `plugin.xml:40`, `:67` |
| `ext.databricks` | `databricks-oss` | Databricks | `plugin.xml:44` |
| `ext.spanner` | `spanner_jdbc_official` | Google Cloud Spanner | `plugin.xml:41` |
| `ext.sqlite` | `libsql_jdbc` | LibSQL | `plugin.xml:90` |
| `ext.generic` | `jdbcx`, `phoenix_hbase`, `gemfire_xd`, `snappydata_store_client`, `spark_hive`, `kyuubi_hive`, `apache_drill` | JDBCX, Apache Phoenix, Gemfire XD, SnappyData, Apache Spark, Apache Kyuubi, Apache Drill | `plugin.xml:858`, `:924`, `:942`, `:957`, `:974`, `:995`, `:1013` |

SQL Server·PostgreSQL·MySQL·MariaDB·Oracle의 기본 드라이버는 해당하지 않는다. 그래서 실제로 #91이 걸리는 곳은 MFA 인증 SQL Server(실제 계획이 있는
DB 종류)와 위 DB들의 읽기 도구(분류기만 보호)다. 위 DB들은 `DbFamily`가 OTHER라 계획 도구가 드라이버 계획기를 쓰고 실제 계획은 지원하지 않는다.

### 도구별 실행 방식 (`AgentSql.Mode`)

2026-12-22 코드 기준(아래 "단일 연결 연결의 읽기 도구").

| 방식 | 격리 문맥에서 | 공유 세션에서 | 도구 |
|---|---|---|---|
| `READ_ONLY` | 열린 에이전트 트랜잭션이 없으면 자동 커밋 끔, 읽기 전용 트랜잭션, 끝에 롤백 | **거절**(`sharedSessionReadRefusal`) | `runReadOnlySql`, `explainQuery`(Oracle과 아래 `ROLLBACK`의 MariaDB·MySQL 문장 제외), `getActualPlan`(읽기 문장, Oracle 포함), `comparePlans`(같은 것 제외), `whatIfIndex`, `validateSql`(서버 검사, 공유 세션에서는 하지 않음), `sampleRows`, `countRows`, `profileColumns`, `compareQueryResults`, `exportData`(읽기), `copyTable`(원본 읽기), 진단 SQL 도구(`DiagnosticSqlTool`), `runLibraryQuery`·`runMonitoringChecks`(읽기 쿼리) |
| `METADATA` | `READ_ONLY`와 같음 | 그대로 실행. 드라이버 메타데이터·연결 값·값을 묶은 시스템 뷰 고정 질의만 읽음 | 메타데이터 도구(`listDatabases`, `listSchemas`, `listTables`, `describeTable`, `listRoutines`, `searchObjects`), `getObjectDdl`의 이름 찾기, `previewDdl`·`changeSchema`의 DDL 만들기, `testConnection`, `getCurrentDatabase`, `setCurrentDatabase`, `killSession`의 트랜잭션 확인 |
| `ROLLBACK` | 자동 커밋 끔(자동 커밋 문맥이면 그동안 앱의 기록도 수동 커밋, 위 "계획기가 보는 기록"), 실행, 늘 롤백(롤백이 되돌리지 못하는 것은 남음, 위 "실제 계획 측정의 롤백이 되돌리지 못하는 것"). 에이전트 트랜잭션이 열려 있으면 거절 | **거절**(`sharedSessionReadRefusal`) | `getActualPlan`(읽기가 아닌 문장, 분류에서 먼저 거절), Oracle `explainQuery`·`comparePlans`(EXPLAIN PLAN), MariaDB·MySQL이 읽기 전용 트랜잭션에서 계획하지 않는 문장의 `explainQuery`·`comparePlans`(분류에서 먼저 거절), 그 밖의 DB의 계획기로 만드는 `explainQuery`·`comparePlans`(모든 문장, 분류에서 먼저 거절) |
| `NATIVE` | 연결의 커밋 방식 그대로, 열린 트랜잭션 기록 | 그대로 실행, 세션의 트랜잭션을 DB에 물어 알림 | `runSql`, `runScript`, DDL 도구, `killSession`, `runLibraryQuery`(쓰기 쿼리) |
| `ATOMIC` | 자동 커밋이면 호출을 한 트랜잭션으로 묶고 오류면 롤백, 수동 커밋이거나 `BEGIN`으로 연 트랜잭션이 있으면 그 안에서 그대로 | 그대로 실행(묶지 않음) | `insertRows`, `updateRows`, `deleteRows`, `importCsv`, `copyTable`(대상 쓰기) |

`NATIVE`·`ATOMIC`은 쓰기라 사용자가 확인하고, 쓴 것은 남는 것이 목적이므로 거절하지 않는다(공유 세션의 `ATOMIC`이 묶지 못하는 것은 아래 "남은 것").

### 확인 (2026-11-12)

빌드(JBR 25) BUILD SUCCESS. 빌드한 앱 사본을 빈 작업 공간·설정·데이터(`CHROMITE_DATA`)로 띄우고 앱 안 시험 에이전트가 도구를 실행기(클라이언트 MCP)로
불렀다. 번들 드라이버 중 단일 연결을 강제하는 것(위 목록)은 시험 서버가 없어서, #83과 같이 시험 에이전트가 SQL Server·PostgreSQL·Oracle 연결의
`setForceUseSingleConnection(true)`를 켜고(MFA 인증이 하는 것과 같은 값, 저장되지 않아 앱을 다시 띄우면 다시 켬) 다시 연결해 쿼리 창을 하나 열었다. 시험 DB는
GCP VM 공용 서버의 `chr_agent_tools_r2` 데이터베이스·스키마, 두 번째 세션은 따로 연 연결이다.

| 경우 | 두 번째 세션 전 | 결과(고친 뒤) | 두 번째 세션 뒤 |
|---|---|---|---|
| SQL Server 공유 세션 자동 커밋 `getActualPlan` `UPDATE … id=1` | (1,a),(2,b) | `INVALID` "Refused, nothing ran: getActualPlan would execute this statement to measure it, and the statement is UPDATE. …" (확인 요청 없음, 감사 `error` 같은 글) | (1,a),(2,b) |
| 같은 연결 `runReadOnlySql` `INSERT …` / `SELECT 1 AS a; INSERT …; COMMIT` | 2행 | 둘 다 `INVALID`("the statement is INSERT" / "the text holds more than one statement") | 2행 |
| 같은 연결 `getActualPlan` `SELECT count(*)`, `runReadOnlySql` `SELECT count(*)` | 2행 | SUCCESS(실제 계획, n=2) | 2행 |
| 연결 Refresh 뒤, 끊고 다시 연결한 뒤 `getActualPlan` UPDATE / SELECT | (1,a),(2,b) | UPDATE `INVALID`, SELECT SUCCESS | (1,a),(2,b) |
| SQL Server 공유 세션 수동 커밋 `getActualPlan` UPDATE | (1,a),(2,b) | `INVALID`, 쿼리 창에 트랜잭션 표시 없음 | 그대로 |
| PostgreSQL 공유 세션 `getActualPlan` UPDATE | (1,a),(2,b) | `INVALID` | (1,a),(2,b) |
| PostgreSQL 공유 세션 `validateSql` `SELECT 1; INSERT … (20)` | 2행 | SUCCESS, `readOnly: false`, `serverNote` "Not checked on the server …" | 20 없음 |
| PostgreSQL 공유 세션 `validateSql` `UPDATE … WHERE id = 1`(문장 하나) | — | `serverChecked: EXPLAIN`, `serverValid: true`(실행 안 됨) | 값 그대로 |
| Oracle 공유 세션 수동 커밋 `explainQuery` SELECT | 상태 줄에 트랜잭션 없음 | `INVALID` "Refused, nothing ran: this call writes (Oracle EXPLAIN PLAN fills PLAN_TABLE …)" | 상태 줄 그대로 트랜잭션 없음 |
| Oracle 공유 세션 `getActualPlan` UPDATE / SELECT | (1,a) | `INVALID` / SUCCESS | (1,a), 트랜잭션 없음 |
| 격리 SQL Server `runReadOnlySql` `SELECT 1 AS a; INSERT … (40); COMMIT` | 2행 | `INVALID`(고치기 전에는 40이 커밋됨) | 2행 |
| 격리 SQL Server `getActualPlan` UPDATE(바뀌지 않아야 함) | (1,a) | SUCCESS, "rolled back" | (1,a) |
| 격리 PostgreSQL `validateSql` `SELECT 1; INSERT …` | — | `readOnly: false`, 서버 검사는 그대로(읽기 전용 트랜잭션이 INSERT를 거절) | 들어가지 않음 |

- 공유 세션의 커밋 방식·트랜잭션은 바꾸지 않았다: 위 수동 커밋 사례의 상태 줄은 거절 전후 같았다.
- 회귀 테스트는 요청되지 않아 실행하지 않았다(추가한다면 `AgentSqlClassifier.classify`의 여러 문장 판정, `PlanTools.classify`의 공유 세션 거절 단위 시험).

### 남은 것

- ~~SQL Server는 `;` 없이 문장을 이어 쓸 수 있는데 JSQLParser는 `SELECT 1\nDELETE FROM dbo.t\nCOMMIT`을 별칭 붙은 SELECT 하나로 읽는다(`DELETE`가 열 별칭,
  `COMMIT`이 테이블 별칭). 그래서 격리 문맥에서도 `runReadOnlySql`이 이것을 읽기로 실행해 행을 지우고 커밋했다(2026-11-12 확인).~~
  2026-11-12 고침(앱 변경 #93): 아래 "읽기 판정의 토큰 검사".
- 공유 세션의 `ATOMIC`은 호출을 한 트랜잭션으로 묶지 못한다(자동 커밋이면 오류 전 행이 커밋됨). 결과의 `transactionNote`는 사실대로 "already committed"다.
  2026-12-27까지는 실패한 `ATOMIC` 호출의 결과에 `transactionNote`가 없었다(작업 817).
- 공유 세션에서 수동 커밋이면 읽기도 그 세션에 트랜잭션을 시작한다(드라이버가 자동 커밋이 아닌 세션의 첫 문장에서 시작). 쿼리 창에서 읽어도 같다.

## 공유 세션의 commitTransaction·rollbackTransaction (앱 변경 #92, 2026-11-12)

### 문제

"단일 연결" 연결의 공유 세션에서 수동 커밋으로 에이전트가 쓴 뒤 `commitTransaction`을 부르면, 끝낼 에이전트 트랜잭션이 없어 아무것도 커밋하지 않는데
결과가 상태 JSON(`agentTransactionOpen: false`, `otherOpenTransactions: ["Main"]`)이라 감사 기록 `outcome: SUCCESS`, 채팅 카드 "완료"였다. 모델은 커밋된
줄 안다. `rollbackTransaction`도 같다. 고치기 전 빌드: SQL Server 수동 커밋 공유 세션에서 `getActualPlan` UPDATE(#91) 뒤 `commitTransaction`(Allow) SUCCESS,
`rollbackTransaction` SUCCESS, 두 번째 세션의 NOLOCK에는 커밋 안 된 값이 그대로, READPAST에는 그 행이 없음(잠김).

### 원인

`ConnectionTools.call`(고치기 전 98행)이 `commitTransaction`·`rollbackTransaction`을 `transactionStatus`로 보낸다. 끝내는 일은 실행기가 트랜잭션 질문의
답으로 `AgentSql.endTransaction`(에이전트 문맥의 `pending`만)에서 하고, 도구 자신은 상태만 돌려준다. 공유 세션은 `pending`으로 두지 않으므로(#83, 사용자의
트랜잭션이기도 함) 질문도 끝내기도 없고, 상태 결과가 늘 성공이었다.

### 고친 것

- `ConnectionTools.endTransaction`: 실행기가 에이전트 트랜잭션을 끝낸 뒤 상태를 읽고, 끝낼 에이전트 트랜잭션이 없었고(`agentTransactionOpen: false`) 연결이
  공유 세션(`AgentSql.isSharedSession`)이며 그 세션(쿼리 창이 아닌 에이전트 문맥을 뺀 연결의 실행 문맥)에 상태 줄 규칙(`QMUtils.getTransactionState`, 에이전트
  호출마다 DB에 물어 갱신됨)으로 열린 트랜잭션이 있으면 오류로 끝낸다: "Nothing was committed (rolled back): the agent has no transaction of its own on this
  connection. It uses one shared session (its "single connection" setting) that the user's query windows also use, and the open transaction in that session
  (Main) holds what ran there, the agent's statements included. commitTransaction does not end it: ask the user to commit or roll it back in a query window
  (status bar or Query menu)." 실행기가 `ERROR`로 감사하고 감사 기록의 `error`, 결과의 `error`(채팅 카드가 보이는 글), 모델이 받는 글이 같다.
- 도구는 그 트랜잭션을 끝내지 않는다(사용자 규칙). 공유 세션에 열린 트랜잭션이 없으면 예전처럼 상태를 돌려준다(끝낼 것이 없음).
- 도구 설명은 바꾸지 않았다(토큰 변화 0).

### 같은 사각지대 점검

| 도구 | 공유 세션에서 | 처리 |
|---|---|---|
| `getTransactionStatus` | `agentTransactionOpen: false`, `otherOpenTransactions: ["Main"]`. 에이전트가 쓴 것이 Main에 있다는 말은 없다(쓰기 도구 결과의 `transactionNote`가 말함) | 거짓은 아니라 바꾸지 않음(보고) |
| `disconnect` | 실행기의 트랜잭션 질문이 쿼리 창 문맥(Main 포함, 상태 줄 규칙)을 찾아 Commit / Roll back / Cancel을 묻는다 | 사각지대 없음 |
| `setCurrentDatabase` | 트랜잭션 질문은 에이전트 `pending`만 보므로 묻지 않는다. 바꾸는 것은 에이전트 기본값뿐이라 트랜잭션을 끝내지 않는다 | 트랜잭션 사각지대 없음. 다른 문제는 아래 |

- `setCurrentDatabase`(범위 밖, 보고만): 공유 세션에서는 `AgentSql.open`이 격리 문맥일 때만 DB를 바꾸므로 SQL Server·MySQL처럼 인스턴스가 하나인 연결에서
  `database`가 조용히 무시되고(확인: `database: "master"`에 SUCCESS, `agentDatabase`는 그대로 `chr_agent_tools_r2`), `schema`는 `applySchema`가 공유
  세션(쿼리 창의 세션)의 기본 스키마를 바꾼다(코드 읽기). 2026-11-13 고침(앱 변경 #94): 아래 "공유 세션의 DB·스키마".

### 확인 (2026-11-12)

#91과 같은 방법(시험 에이전트가 켠 단일 연결, SQL Server 2022 수동 커밋, 쿼리 창 하나).

| 경우 | 결과(고친 뒤) | 감사 기록 | 두 번째 세션 | 쿼리 창 상태 줄 |
|---|---|---|---|---|
| `runSql` `INSERT … (3)` | SUCCESS, `transactionOpen: true`, 공유 세션 안내 | SUCCESS | READPAST 1·2, NOLOCK 1·2·3 | "Open transaction (changes)" |
| `getTransactionStatus` | `agentTransactionOpen: false`, `otherOpenTransactions: ["Main"]` | SUCCESS | — | 그대로 |
| `commitTransaction`(Allow) | `ERROR` "Nothing was committed: the agent has no transaction of its own on this connection. … (Main) … commitTransaction does not end it: ask the user …" | `outcome: ERROR`, 같은 `error` | READPAST 1·2(커밋 안 됨) | 그대로 열림 |
| `rollbackTransaction` | `ERROR` "Nothing was rolled back: …" | `ERROR`, 같은 글 | NOLOCK 3 그대로(롤백 안 됨) | 그대로 열림 |
| `disconnect`(답 Roll back) | 질문에 열린 트랜잭션 1개, `transactionsBeforeCall` ROLLED_BACK | SUCCESS | 3 없음 | — |
| 다시 연결 뒤 열린 것 없이 `commitTransaction` | SUCCESS, 상태(끝낼 것 없음) | SUCCESS | — | 표시 없음 |
| 채팅(127.0.0.1의 가짜 Chat Completions 서버만, 첫 요청 전 그 기록에 시작 줄과 `/v1/models` 시험 요청이 남는 것을 확인): `runSql` 뒤 `commitTransaction` | 카드 "Failed, 1 ms - Nothing was committed: the agent has no transaction of its own …" | `client: CHAT`, `ERROR`, 같은 글 | 50 커밋 안 됨 | — |

- 가짜 서버 기록에 채팅 요청 4개(도구 13개, 도구 정의 5,316 B: #83 측정과 같음)가 남았고 실제 제공자는 부르지 않았다.
- 고치기 전 빌드: 같은 상태의 `commitTransaction`·`rollbackTransaction`이 모두 `SUCCESS`(상태 JSON), 감사 `SUCCESS`.
- 회귀 테스트는 요청되지 않아 실행하지 않았다.

## 문장 끝의 구분자 (앱 변경 #87, 2026-11-12)

### 문제

`runSql`은 끝의 `;`를 모두 지웠다(`AgentSqlClassifier.stripTrailingDelimiter`). 고치기 전 빌드, Oracle 23ai 자동 커밋:

| 호출 | 고치기 전 |
|---|---|
| `BEGIN INSERT INTO chr_agent_tools_r2.t VALUES (2, 'blk'); END;` | ERROR, ORA-06550 PLS-00103 "Encountered the symbol end-of-file" |
| `DECLARE n NUMBER := 3; BEGIN INSERT …; END;` | 같은 오류 |
| `CREATE OR REPLACE PROCEDURE chr_agent_tools_r2.p_ok AS BEGIN NULL; END;`(`END p_ok2;`도) | **SUCCESS**, 메시지 "ORA-17110: Execution completed with warning", `all_objects.status` = INVALID |
| `SELECT 1 AS x FROM dual;` / `;` 없이 | 둘 다 성공 |

같은 원인: SQL Server `MERGE … ;`가 "A MERGE statement must be terminated by a semi-colon (;)."(10713)로 실패했다. `runLibraryQuery`도 같은 함수로 지운 글을
보낸다. PostgreSQL `DO $$ … $$;`, MariaDB `BEGIN NOT ATOMIC … END;`·`CREATE PROCEDURE … END;`, MySQL 8.4 `CREATE PROCEDURE … END;`는 끝의 `;` 없이도 되므로
문제가 없었다.

### 원인과 같은 판단

- `AgentSqlClassifier.stripTrailingDelimiter`(고치기 전 138~144행)가 해석용으로 끝의 `;`를 모두 지우고, `QueryTools.runSql`(고치기 전 145행)과
  `LibraryTools`(197행)가 지운 글을 서버로 보냈다.
- 쿼리 창은 문장을 연결 방언의 스크립트 파서(`SQLScriptParser`)로 찾는다(Ctrl+Enter의 `extractQueryAtPos`, 스크립트의 `SQLScriptBatches.extractQueries`,
  `runScript`의 `splitScript`도 같은 파서). 파서는 구분자를 떼되, 블록 끝(`needsDelimiterAfterBlock`: 방언이 `isDelimiterAfterBlock`이고 첫 키워드가 블록
  시작·블록 머리·DDL 키워드이며 마지막 키워드가 `END`, Oracle·GaussDB·Kingbase)과 방언이 요구하는 문장(`needsDelimiterFor`: SQL Server MERGE), 블록이 있는
  SQL Server 문장(`isDelimiterAfterQuery`)에는 남긴다(`SQLScriptParser.parseQueryImpl` 429~441행). 선택한 글을 실행할 때의 `SQLUtils.trimQueryStatement`는 끝이
  `END`인지 글자로만 보아 `… ORDER BY trend;`도 블록으로 여겨 `;`를 남기므로(코드 읽기) 쓰지 않았다. 파서는 이 문장의 `;`를 지운다(확인).

### 고친 것

- `AgentSqlClassifier.trimTrailingDelimiter(dataSource, sql)`: 끝의 구분자를 지운 글에, 파서가 글의 마지막 문장에 `;`를 남겼으면 `;`를 다시 붙인다. 끝의
  구분자는 마지막 문장의 것이므로 그 문장에 대한 파서의 판단을 따른다. 새 목록은 없다(방언과 파서의 규칙 그대로).
- `runSql`, `runLibraryQuery`가 이것으로 보낸다. 분류기·계획 도구·읽기 도구의 해석용 지우기(`stripTrailingDelimiter`)는 그대로다(읽기 문장과 EXPLAIN 앞에 붙이는
  문장에는 블록이 없음).
- 도구 설명은 바꾸지 않았다(토큰 변화 0).

### DB별 점검

| DB | 파서가 `;`를 남기는 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|---|
| Oracle | `BEGIN … END;`, `DECLARE … END;`, `CREATE … PROCEDURE/FUNCTION/PACKAGE/TRIGGER/TYPE BODY … END [이름];` | 블록 실패, 프로시저 INVALID | 됨 |
| SQL Server | MERGE, BEGIN…END 블록이 있는 문장 | MERGE 실패 | 됨 |
| PostgreSQL | 없음(`DO $$ … $$`는 `$$`로 끝남) | 됨 | 같음 |
| MariaDB·MySQL | 없음(`isDelimiterAfterBlock` false) | 됨(서버가 끝의 `;` 없이 받음) | 같음 |
| Altibase | 없음(`AltibaseSQLDialect`는 `isDelimiterAfterBlock` false, 쿼리 창도 지움) | 확인 못 함 | 바뀌지 않음 |

### 확인 (2026-11-12)

빌드한 앱 사본, 시험 에이전트가 실행기(MCP)로 부름, 격리 문맥, 자동 커밋, `chr_agent_tools_r2`. 두 번째 세션에서 읽음.

| 호출 | 고친 뒤 | 두 번째 세션 |
|---|---|---|
| Oracle `BEGIN INSERT … (2,'blk'); END;` | SUCCESS | 2 있음 |
| Oracle `DECLARE n NUMBER := 3; BEGIN INSERT …; END;` | SUCCESS | 3 있음 |
| Oracle `CREATE OR REPLACE PROCEDURE … p_ok AS BEGIN NULL; END;`, `… END p_ok2;` | SUCCESS, 경고 메시지 없음 | `all_objects.status` VALID, VALID |
| Oracle `SELECT 1 AS x FROM dual;` / `;` 없이 / `… ORDER BY trend;` | 셋 다 SUCCESS | — |
| 연결 Refresh 뒤 Oracle 블록 | SUCCESS | 5 있음 |
| SQL Server `MERGE … ;` | SUCCESS, `updateCounts [1]` | 3 = merge |
| PostgreSQL `DO $$ … $$;`, MariaDB `BEGIN NOT ATOMIC … END;`·`CREATE PROCEDURE … END;`, MySQL 8.4 `CREATE PROCEDURE … END;` | SUCCESS(고치기 전과 같음) | 행·루틴 있음 |

`trimTrailingDelimiter` 결과(앱 안에서 직접 부름): Oracle `BEGIN NULL; END;` → 그대로, `SELECT … ORDER BY trend;` → `;` 없음, SQL Server `SELECT 1;` → `;` 없음,
`INSERT …; MERGE … ;` → 끝 `;` 남음. Altibase는 번들 드라이버가 없어 확인하지 못했다. `runLibraryQuery`는 라이브러리 파일을 만들지 않아 실행해 보지 않았다(같은 함수).
회귀 테스트는 요청되지 않아 실행하지 않았다(추가한다면 `trimTrailingDelimiter`의 방언별 단위 시험).

## runScript의 실행 단위 (앱 변경 #88, 2026-11-12)

### 문제

`runScript`가 SQL Server 스크립트를 `GO` 배치가 아니라 문장 하나씩 보냈다. 고치기 전 빌드(SQL Server 2022, 자동 커밋):

| 스크립트 | 고치기 전 |
|---|---|
| `INSERT 1; RAISERROR('mid',16,1); INSERT 2;` `GO` `SELECT count(*)`, `stopOnError=false` | 문장 4개, "1 of 4 statements failed; statement 2: mid (2 statement(s) after it ran)" |
| `DECLARE @x int = 5; SELECT @x AS x;` `GO` `SELECT 2` | "statement 2: Must declare the scalar variable "@x". (the script stopped there)" |
| `SET NOCOUNT ON; INSERT 3;` `GO 2` `SELECT count(*)` | 문장 3개, INSERT 한 번(`GO 2`의 반복이 없음) |
| MariaDB `DELIMITER //` … `END//` `DELIMITER ;` `INSERT …` | `DELIMITER //`와 `DELIMITER ;`를 서버로 보내 구문 오류(기본 `stopOnError=true`면 첫 줄에서 멈춤) |

배치 안의 변수·`SET` 옵션은 배치가 끝나면 사라지고 오류 처리(배치를 멈추는 오류, `XACT_ABORT`)도 배치 단위라 쿼리 창(SSMS와 같음)과 결과가 달랐다.

### 원인

쿼리 창은 `SQLScriptBatches.extractQueries`로 실행 단위를 만든다: 방언의 배치 구분자가 있으면(`SQLServerDialectBase.getBatchDelimiters`, SQL Server·Sybase)
파서가 나눈 문장을 구분자 사이마다 원문 그대로 하나로 묶고(`GO n`은 n번), 없으면 문장 하나씩이다. `SQLControlCommand`(`DELIMITER`, `@set` 등)는 쿼리 창이
스스로 처리한다. `QueryTools.runScript`(고치기 전 157행)는 `splitScript`(`SQLScriptParser.parseScript`, 문장 단위)를 써서 배치를 쪼갰고 명령도 SQL로 보냈다.

### 고친 것

- `QueryTools.scriptUnits`: `SQLScriptBatches.extractQueries(dataSource, script, 0, length)`, 쿼리 창과 같은 단위. `runScript`가 단위마다 한 번 실행한다.
  SQL Server 배치는 한 번의 JDBC 실행이라 #83의 배치 읽기(`Runner.execute`)가 그대로 적용되고, 실패한 배치의 항목에 `steps`·`ranAfterError`가 붙는다.
- `SQLControlCommand`는 보내지 않고 항목에 `"skipped": "A command of the query window, not SQL: not sent to the server"`, 결과에 `skipped` 수.
  `executed`는 보낸 단위 수, `ranAfterError`는 첫 실패 뒤에 보낸 단위 수다.
- 결과의 키(`statements`, `executed`, `failed`, `results[]`)와 요약 글은 그대로다. SQL Server에서 "statement n"은 n번째 배치다(항목의 `sql`에 배치 글).
- `splitScript`(문장 단위)는 그대로 둔다: 계획 도구의 "문장 하나" 검사, 분류기의 "문장 여럿" 검사(#91), `runScript`의 분류·미리 보기·암묵적 커밋 검사는
  두 번째 문장을 찾아야 하므로 배치로 묶으면 안 된다.
- 도구 설명은 바꾸지 않았다(이미 "split by the database's delimiter rules (GO for SQL Server)"). 토큰 변화 0.

### 배치 구분자가 없는 엔진

같은 글을 두 방식으로 나눠 비교했다(고치기 전 빌드의 앱 안, `splitScript` 대 `SQLScriptBatches.extractQueries`): PostgreSQL(`DO $$…$$`, 주석 속 `;`,
문자열 속 `;`, `CREATE FUNCTION … $$…$$`) 4개 = 4개, Oracle(`/` 줄, 익명 블록, `CREATE PROCEDURE … END p;`) 4개 = 4개, MariaDB(`DELIMITER //`) 5개 = 5개로
글이 같았다. 다른 점은 MariaDB `DELIMITER` 두 줄이 `SQLControlCommand`라 이제 서버로 보내지 않는 것뿐이다.

### 확인 (2026-11-12)

빌드한 앱 사본, 시험 에이전트가 실행기(MCP)로 부름, SQL Server 2022 자동 커밋, 두 번째 세션에서 읽음.

| 스크립트 | 고친 뒤 | 두 번째 세션 |
|---|---|---|
| `INSERT 1; RAISERROR('mid'); INSERT 2;` `GO` `SELECT count(*)`, `stopOnError=false` | `ERROR` "1 of 2 statements failed; statement 1: Statements after the error ran (1 update count came after it). First error: mid (line 2) (1 statement(s) after it ran)". 항목 1(배치)에 `steps` [행 수 1, 오류 mid code 50000 line 2, 행 수 1], `ranAfterError`. 항목 2 n=2. 감사 `error` 같은 글 | 1, 2 |
| `DECLARE @x int = 5; SELECT @x;` `GO` `SELECT 2` | SUCCESS, x=5, y=2 | — |
| `SET NOCOUNT ON; INSERT (3);` `GO 2` `SELECT` | 배치가 두 번 실행됨: 두 번째에서 키 위반 "(the script stopped there)"(쿼리 창의 `GO 2`와 같음) | 3 한 번 |
| `CREATE TABLE #tmp …; INSERT …; SELECT count(*) FROM #tmp; DROP TABLE #tmp;` `GO` `SELECT` | SUCCESS, tmp_rows=2 | — |
| `INSERT (4); SELECT * FROM dbo.no_such_table; INSERT (5);` `GO` `SELECT` | `ERROR` "statement 1: Invalid object name … (the script stopped there)" | 4 있음, 5 없음(서버가 배치를 멈춤) |
| 연결 Refresh 뒤, 끊고 다시 연결한 뒤 `DECLARE @x …` `GO` … | SUCCESS, x=7 / x=8 | — |
| PostgreSQL 4문장(`DO`, 주석, 문자열 속 `;`) | SUCCESS, 4개 | 100, 101 |
| Oracle(`/` 줄, 익명 블록, `CREATE PROCEDURE … END p3;`) | SUCCESS, 4개 | 100, 101, P3 VALID |
| MariaDB `DELIMITER //` … `DELIMITER ;` `INSERT` `SELECT` | SUCCESS, `executed: 3`, `skipped: 2`(고치기 전: DELIMITER에서 구문 오류) | p2 있음, 5 있음 |

Sybase·jTDS 연결은 시험 서버가 없어 확인하지 못했다(같은 `SQLServerDialectBase`의 배치 구분자). 회귀 테스트는 요청되지 않아 실행하지 않았다.

## 읽기 판정의 토큰 검사 (앱 변경 #93, 2026-11-12)

### 문제

SQL Server는 문장 사이에 `;`가 없어도 된다. JSQLParser(`SQLQuery`)는 `SELECT 1\nDELETE FROM dbo.t\nCOMMIT`을 "SELECT 1 AS DELETE FROM dbo.t AS COMMIT"인
SELECT 하나로 읽어, 보통(격리) 연결의 `runReadOnlySql`(READ, 확인 없음)이 행을 모두 지우고 커밋했다. 같은 계열로 `runSql`의 위험 판정은 첫 문장만 보아
`INSERT …; DROP …`가 WRITE였다. #93 작업 중 시험에서 `getActualPlan` `SELECT 1 AS a DELETE FROM dbo.t COMMIT`(DANGEROUS로 확인 후)이 롤백되는 측정 안에서
DELETE를 커밋하는 것도 확인했다(2행 → 0행).

### 규칙

- **읽기 판정**(`AgentSqlClassifier.classify`): 파서가 문장 하나라고 증명하고(문장 수, SELECT 해석) **독립된 토큰 검사가 동의할 때만** 읽기다. 검사는 쿼리 창의
  토크나이저를 쓴다(`AgentSqlClassifier.words`: `SQLScriptBatches.createParserContext`의 방언 규칙 스캐너 `TPRuleBasedScanner`, 연결이 없으면
  `BasicSQLDialect`). 문자열·따옴표·대괄호 식별자·주석은 건너뛰고, 첫 단어 뒤에 문장을 시작하는 맨 단어(`STATEMENT_WORDS`: INSERT, UPDATE, DELETE, MERGE,
  UPSERT, TRUNCATE, DROP, CREATE, ALTER, RENAME, GRANT, REVOKE, DENY, EXEC, EXECUTE, CALL, COMMIT, ROLLBACK, SAVE, BEGIN, SET, USE, DBCC, KILL, BACKUP,
  RESTORE, SHUTDOWN, INTO, DECLARE, WAITFOR, RECONFIGURE, CHECKPOINT, DISABLE, ENABLE, OPENROWSET, LOCK, COPY, VACUUM, ANALYZE, REINDEX, CLUSTER, LOAD,
  HANDLER, PREPARE, DEALLOCATE, NOTIFY, REFRESH, RESET, REVERT, SETUSER, PRAGMA, ATTACH, DETACH)가 있으면 거절한다. 그런 이름의 열·별칭은 따옴표로
  감싸야 통과한다(거절 글이 "quote the identifier; otherwise run it with runSql"라고 알림). 잘못된 거절은 받아들인다: REPLACE·COMMENT는 흔한 함수·열 이름이라 넣지 않았다.
- **한 문장 판정**(`AgentSqlClassifier.foreignStatementWord`): 쓸 수도 있지만 한 문장이어야 하는 글(계획 도구가 롤백되는 측정이나 EXPLAIN·SHOWPLAN으로 보내는 문장,
  `validateSql`의 NOEXEC·EXPLAIN 검사)은 첫 단어 뒤의 문장 단어를 서버 문법에서 한 문장에 속하는 자리에서만 허용한다(아래 "한 문장 판정의 자리").
  그 밖의 자리의 문장 단어와 어디서든 GO, NOEXEC, PARSEONLY, SHOWPLAN_*, IMPLICIT_TRANSACTIONS는 거절한다. `PlanTools.requireOneStatement`가
  호출별 분류(확인 전)와 `plan`에서, `QueryTools.validate`가 서버 검사 전에 쓴다.
- **위험 판정**(`AgentSqlClassifier.access`): 파서가 나눈 모든 문장을 판정해 가장 위험한 것이 정한다. 한 부분 안에서도 DROP, TRUNCATE, SHUTDOWN, KILL, RESTORE가
  어디에 있든, 또는 첫 단어 뒤의 DELETE/UPDATE(FOR·ON·KEY·THEN·DO 바로 뒤 제외: WHERE를 알 수 없음)는 DANGEROUS다. 블록 안의 문장은 아래 "블록 안의 위험한 문장"처럼
  본다. `runSql`·`runScript`의 확인이 이것을 묻는다.

### 블록 안의 위험한 문장 (작업 1155, 2026-12-29)

**결함(26.4.4까지):** `THEN`이나 `DO` 바로 뒤의 `DELETE`·`UPDATE`는 MERGE(`WHEN MATCHED THEN DELETE`)와 업서트(`ON CONFLICT … DO UPDATE`)의 절로 보고 건너뛰었다. 블록 안에서는 그 자리가 문장의
시작이다. 그래서 Oracle의 `BEGIN IF … THEN DELETE FROM t; END IF; END;`는 WHERE가 없어도 WRITE였고, `runSql`에 허용 규칙(AUTO)을 둔 연결에서는 묻지 않고 실행됐다. 쿼리 창은 같은 글을
묻는다. PostgreSQL의 `DO`도 같았다.

**규칙:** 낱말로는 절과 문장을 가를 수 없으므로 그 자리는 전처럼 건너뛰고, 쿼리 창의 질문이 찾는 문장(`SQLQuestionedStatements`)을 창과 같은 기준(WHERE 없는 `DELETE`·`UPDATE`, `TRUNCATE`,
`DROP`)으로 함께 판정한다(`AgentSqlClassifier.hasDangerousInnerStatement`). 창이 묻는 문장은 Agent에서도 DANGEROUS다. 전에 DANGEROUS였던 글은 그대로다.

| 글 | 전 | 지금 | 쿼리 창 |
|---|---|---|---|
| Oracle: `IF`·`CASE`·`EXCEPTION WHEN …`의 `THEN` 뒤 WHERE 없는 `DELETE`·`UPDATE` | WRITE | DANGEROUS | 물음 |
| 같은 자리의 WHERE 있는 `DELETE` | WRITE | WRITE | 묻지 않음 |
| PostgreSQL: `DO $$ … THEN DELETE FROM t; … $$`, 문자열로 쓴 `DO 'BEGIN DELETE FROM t; END'` | WRITE | DANGEROUS | 물음 |
| MariaDB 복합문: `THEN`·`DO` 뒤 WHERE 없는 `DELETE`·`UPDATE` | WRITE | DANGEROUS | 물음 |
| `BEGIN DELETE FROM t WHERE …; END;`, T-SQL `IF … DELETE FROM t WHERE …` | DANGEROUS | DANGEROUS | 묻지 않음 |
| MERGE의 `THEN UPDATE`·`THEN DELETE`, `ON CONFLICT … DO UPDATE`, `ON DUPLICATE KEY UPDATE` | WRITE | WRITE | 묻지 않음 |
| `CREATE PROCEDURE`·`FUNCTION`·`TRIGGER`의 본문, `THEN` 뒤의 `DELETE` | WRITE | WRITE | 묻지 않음 |

정의의 본문은 만들 때 실행되지 않으므로 더하지 않았다. 다만 본문에서 `THEN`·`DO` 뒤가 아닌 `DELETE`·`UPDATE`, `DROP`은 전처럼 DANGEROUS다. 데이터 소스가 없을 때(연결하기 전)는 블록 안을 보지
않고, 연결한 뒤 다시 분류한다(위 "권한 분류를 정하는 때").

확인(시험 서버 MariaDB 11, Oracle, PostgreSQL, SQL Server와 SQLite, 앱 안 시험 에이전트): 글 53개의 등급을 쿼리 창의 질문과 나란히 재었다. 전에는 14개가 창보다 약했고 지금은 없다. MariaDB에서
`runSql` AUTO 규칙으로 `IF 1=1 THEN DELETE FROM t; END IF`를 부르면 전에는 묻지 않고 지웠고 지금은 묻는다. 회귀 테스트는 실행하지 않았다.

### 적용되는 도구

모두 `AgentSqlClassifier.classify`(읽기)를 거친다: `QueryTools.requireReadOnly`(QueryTools.java `runSelect`, `runReadOnlySql`), `DataTools`(sample·count
`requireReadOnly`, `compareQueryResults`), `TransferTools.exportData`, `DdlTools.createView`(SELECT), `PlanTools.classify`·`plan`(읽기면 READ_ONLY, 아니면
ROLLBACK·공유 세션 거절), `PlanTools` `comparePlans`(actual), `LibraryTools`(읽기 쿼리면 READ_ONLY·`runMonitoringChecks` 건너뜀). 한 문장 판정: `getActualPlan`,
`explainQuery`, `comparePlans`, `validateSql`. 위험 판정: `runSql`, `runScript`, `runLibraryQuery`(쓰기), `getActualPlan`(쓰기). `whatIfIndex`는 PostgreSQL만이라
`;` 없는 문장 잇기가 없고 `splitScript`가 둘 이상을 거절한다.

### 확인 (2026-11-12)

빌드(JBR 25)한 앱 사본, 시험 에이전트가 실행기(MCP)로 부름, `chr_agent_tools_r2`, 두 번째 세션에서 읽음. 쓰기 시도는 모두 `INVALID`(거절)였고 행 수가 그대로다.

| 엔진 | 글 | 결정 | 두 번째 세션 전 → 뒤 |
|---|---|---|---|
| SQL Server 자동 커밋(격리) | `SELECT 1\nDELETE FROM dbo.t\nCOMMIT`, 탭·CR만·CRLF, 주석 끼움(`/* x */ DELETE /**/ … -- c\nCOMMIT`), 한 줄 `SELECT 1 DELETE …`, 대소문자 섞음, `(1)DELETE`, `'a'DELETE`, `';' AS s DELETE`, 줄 잇기 `\`, `WITH x AS (…) DELETE`, `SELECT * INTO`, `EXEC('…')`, `OPENROWSET(…)` | 모두 거절(`runReadOnlySql`), `runSelect`·`countRows`(where에 DELETE … COMMIT)도 거절 | 2 → 2 |
| SQL Server | `getActualPlan` `SELECT 1 AS a DELETE FROM dbo.t COMMIT`, `UPDATE … SET IMPLICIT_TRANSACTIONS OFF DELETE …`, `explainQuery` `SELECT 1 SET SHOWPLAN_XML OFF DELETE … COMMIT` | 거절(확인 요청 전) | 2 → 2 |
| SQL Server | `validateSql` `UPDATE … SET NOEXEC OFF DELETE … COMMIT` | 서버 검사 안 함(`serverNote`), `access: DANGEROUS` | 2 → 2 |
| SQL Server | `getActualPlan` `UPDATE dbo.t SET v='measured' WHERE id=1`, `validateSql` 같은 UPDATE | 측정·롤백(WRITE), NOEXEC 검사 | 바뀌지 않음 |
| SQL Server 수동 커밋 | `SELECT 1\nDELETE …\nCOMMIT` | 거절, 열린 트랜잭션 없음 | 2 → 2 |
| SQL Server 위험 판정 | `INSERT …; DROP TABLE`, `INSERT …\nDROP TABLE`, `INSERT …\nDELETE FROM dbo.t`, `runScript` `INSERT` `GO` `TRUNCATE` | DANGEROUS(확인 요청의 분류) | 실행 안 함(거절로 답) |
| SQL Server | `INSERT INTO dbo.t VALUES (9,'x')` | WRITE | — |
| PostgreSQL | `SELECT 1; DELETE`, `WITH d AS (DELETE … RETURNING *) SELECT`, `SELECT * INTO`, `SELECT … FOR UPDATE` | 거절 | 2 → 2 |
| MariaDB | `SELECT 1; DELETE`, `SELECT 1 DELETE FROM t`, `SELECT … FOR UPDATE` | 거절 | 2 → 2 |
| Oracle | `SELECT 1 FROM dual\nDELETE …`, `…; DELETE …` | 거절 | 1 → 1 |

통과(읽기 그대로): 하위 쿼리, CTE, UNION ALL, `SELECT [delete], [commit]`, `SELECT "commit"`, `'DELETE FROM t'` 문자열, `ROW_NUMBER()/RANK() OVER`, `FOR JSON PATH`,
`SELECT 1 AS [delete]`, `SELECT 1 delete_count`(SQL Server), PostgreSQL `"delete"`·CTE+UNION, MariaDB `` `delete` ``, Oracle `"DELETE"`·`RANK() OVER`.

- `SELECT … FOR UPDATE`(PostgreSQL·MariaDB): 거절한다. 행 잠금을 잡는 문장이라 읽기가 아니다(전에도 분류기가 거절, 이제 토큰 검사도 거절). 쓰려면 `runSql`.
- 잘못된 거절(알고 받아들임): PostgreSQL `$$COMMIT$$`(달러 따옴표 문자열 안의 단어를 토크나이저가 문자열로 보지 않음), MySQL `CHARACTER SET`·`USE INDEX`,
  `OUTPUT … INTO`, MERGE 안의 DELETE/UPDATE를 가진 프로시저 본문 등 쓰기 판정이 DANGEROUS로 올라가는 경우.

### 검토 뒤 고침 (2026-11-12)

- **읽기 명령**: 토큰 검사가 READ_ONLY_COMMAND보다 먼저라 MySQL·MariaDB `SHOW CREATE TABLE|VIEW|PROCEDURE|FUNCTION|TRIGGER|DATABASE …`와 `SHOW CHARACTER SET`이
  거절됐다(04a6015a39). 그 자리에서만 허용한다(맨 앞 SHOW 바로 뒤의 CREATE, `SHOW CHARACTER` 뒤의 SET). 뒤에 붙인 문장(`SHOW CREATE TABLE t DELETE FROM t`,
  `SHOW CHARACTER SET UPDATE …`)은 그대로 거절. READ_ONLY_COMMAND의 다른 갈래(SHOW INDEX/TABLE STATUS/VARIABLES/GRANTS/PROCESSLIST/ENGINE, DESCRIBE/DESC,
  EXPLAIN [FORMAT=JSON] SELECT, PostgreSQL SHOW, DBCC 6가지, sp_who/who2/lock/helpindex/helptext/help/helpdb/helpstats/spaceused, sp_readerrorlog 인수 포함)는
  0319e86309·04a6015a39·지금 모두 읽기다.
- **힌트의 USE**: SQL Server `OPTION (USE HINT (…))`·`USE PLAN`, MySQL `USE INDEX/KEY (…)`의 USE는 문장이 아니다(다음 단어로 판단). `SELECT …\nUSE master`는 거절.
- **SQL Server 끝의 `OPTION (…)`**: JSQLParser가 해석하지 못해 `SELECT TOP 5 … OPTION (RECOMPILE)`이 0319e86309부터 거절이었다. 해석할 때만 끝의 힌트를 떼고(토큰
  검사는 전체 글), 이제 읽기다.
- **업서트**: PostgreSQL `ON CONFLICT … DO UPDATE SET`, MySQL/MariaDB `ON DUPLICATE KEY UPDATE`의 UPDATE를 한 문장 판정과 위험 판정 모두 허용(DO·KEY 바로 뒤).
  04a6015a39에서는 한 문장 판정이 거절하고 위험 판정이 DANGEROUS였다. 이제 0319e86309처럼 WRITE.
- **계획 도구의 끝 `;`**: `PlanTools.plan`이 `trimTrailingDelimiter`를 쓴다(#87과 같은 원인). SQL Server `MERGE …;`의 실제 계획이 성공하고 롤백된다(두 번째 세션 (1,a),(2,b) 그대로).
- **번들 쿼리**: 제품에 들어 있는 Query Library 항목은 없다(라이브러리는 사용자 폴더만 읽음, `LibraryReader.roots`). 번들 진단 SQL(`diag/*.sql`, 분류기를
  거치지 않지만 확인)의 모든 문장을 세 판(0319e86309, 04a6015a39, 지금)의 분류기로 판정했다: SQL Server 48문장(읽기 43), PostgreSQL 37(36), MariaDB 38(25),
  MySQL 37(24), Oracle 40(40) 모두 판정이 바뀐 것 0개.
- **흔한 읽기**(실행해 확인): SQL Server `sys.databases`, `sys.dm_exec_requests` + `CROSS APPLY sys.dm_exec_sql_text`, `WITH (NOLOCK)`, `TOP 5 … OPTION (RECOMPILE)`;
  PostgreSQL `pg_stat_activity`, `pg_stat_user_tables`(last_vacuum, last_analyze), `EXPLAIN SELECT`; MariaDB `information_schema.tables`(ENGINE, CREATE_TIME,
  UPDATE_TIME), `SHOW CREATE TABLE`, `SHOW INDEX FROM`; Oracle `v$session`, `user_tables`·`all_tables`(LAST_ANALYZED). 모두 SUCCESS.

### 아직 통과하는 것

- 문자열 안의 SQL을 실행하는 함수: `OPENQUERY(srv, 'DELETE …')`·`OPENDATASOURCE`(SQL Server, 연결된 서버가 있어야 함), PostgreSQL `dblink_exec`, 쓰는 사용자 함수
  (`SELECT f_write()`). 토큰 검사는 문자열 속을 보지 않고 함수 이름을 모른다. 격리 문맥에서는 읽기 전용 트랜잭션·롤백이 막지만(SQL Server는 롤백만, 연결된 서버의
  일은 되돌리지 못함), 공유 세션에서는 실행된다.
- 단어 목록에 없는 T-SQL 문(예: 다른 서버 명령)은 목록을 넓혀야 한다. 목록은 "문장을 시작해 쓰는 단어"만이다.
- 회귀 테스트는 요청되지 않아 실행하지 않았다(추가한다면 위 표의 글을 `classify`·`access`·`foreignStatementWord` 단위 시험으로).

### 한 문장 판정의 자리 (2026-12-14, 앱 변경 344)

**불변식: 서버가 한 문장으로 읽는 글은 두 문장으로 거절하지 않고, 구분자 없이 두 번째 문장이 시작될 수 있는 글은 거절한다.** 문장 단어
(`STATEMENT_WORDS`)는 읽기 판정을 위해 모은 것이라 `INTO`·`ALTER`·`SET`·`EXEC`처럼 한 문장 안에 흔히 오는 단어를 담는다. 판정은 단어가 어디선가
한 문장에 쓰인다고 모든 자리에서 허용하지 않고, 그 단어가 문장의 일부인 자리만 허용한다. 그 밖의 자리에서는 T-SQL처럼 `;` 없이 다음 문장이 시작될 수
있기 때문이다.

자리를 정하는 것(쿼리 창 토크나이저의 단어와 괄호 깊이, 연결의 `DbFamily`; 연결하기 전에는 DB를 몰라 모든 DB의 자리를 허용하고, 연결한 뒤 실행기가
다시 분류할 때와 `plan`이 실행 전에 그 DB로 다시 판단한다):

- **괄호 안**: 하위 쿼리, CTE 본문, 힌트(`OPTION (MERGE JOIN)`), 옵션 목록(`EXPLAIN (ANALYZE, …)`, `VACUUM (ANALYZE)`), PostgreSQL `WITH d AS (DELETE … RETURNING …)`,
  T-SQL 조합 DML(`… FROM (DELETE … OUTPUT …) AS d`). 괄호 안에서는 문장이 끝나지 않는다.
- **문장 첫 단어가 정하는 절**: `INSERT [IGNORE | DELAYED | TOP (n) | ALL] … INTO`, `MERGE [TOP (n)] INTO`, MySQL·MariaDB `REPLACE INTO`, `SELECT … INTO`(표·변수·파일:
  SQL Server·PostgreSQL·MySQL·MariaDB, `WITH … SELECT … INTO` 포함), T-SQL `OUTPUT … INTO`, Oracle `RETURNING … INTO`·`INSERT ALL INTO … INTO`,
  `UPDATE … SET`·MySQL `INSERT|REPLACE … SET`·다중 표 `UPDATE a JOIN b … SET`, `MERGE … THEN INSERT|UPDATE|DELETE`·Oracle `MERGE … UPDATE SET … DELETE WHERE`,
  외래 키 `ON DELETE|UPDATE CASCADE|RESTRICT|SET NULL|SET DEFAULT|NO ACTION`, `GRANT|REVOKE|DENY`의 권한 이름(ON·TO·FROM 앞), 트리거 사건
  (`BEFORE|AFTER|INSTEAD OF INSERT OR UPDATE OF … ON`), MySQL·MariaDB `ON UPDATE CURRENT_TIMESTAMP`·`ALGORITHM = MERGE`, T-SQL `INSERT … EXEC`, PostgreSQL 트리거
  `EXECUTE FUNCTION|PROCEDURE`.
- **WITH 다음의 DML**: CTE 목록 뒤 `)` 바로 다음, 아직 맨 바깥 SELECT가 없을 때. SQL Server·PostgreSQL은 INSERT·UPDATE·DELETE·MERGE, MySQL은 UPDATE·DELETE만
  (서버에 보내 봄: MySQL 8.4는 `WITH … INSERT`를, MariaDB 11.8은 `WITH … UPDATE|DELETE`를 문법 오류로 받지 않는다. Oracle에는 없다).
- **EXPLAIN의 머리**: PostgreSQL·MySQL `EXPLAIN [ANALYZE] [옵션]`, MariaDB `ANALYZE [FORMAT=JSON]`, Oracle `EXPLAIN PLAN [SET STATEMENT_ID = …] [INTO …] FOR` 다음의
  첫 문장 단어(SELECT·WITH·VALUES·TABLE·INSERT·UPDATE·DELETE·MERGE·REPLACE·CREATE·DECLARE·EXECUTE)가 판정할 문장의 시작이 된다.
- **ALTER TABLE의 동작**(PostgreSQL·MySQL·MariaDB·Oracle): `DROP`·`ALTER`·`RENAME`·`SET`·`RESET`·`ENABLE`·`DISABLE`·`CLUSTER`·`ATTACH`·`DETACH`·`TRUNCATE`·
  `ANALYZE`·`LOCK`. 이 서버들은 `;` 없이 문장을 잇지 않는다.
- **MySQL·MariaDB 트리거 본문**: `FOR EACH ROW [FOLLOWS|PRECEDES 이름]` 다음의 한 문장.
- **SQL Server 루틴 정의**: `CREATE|ALTER [OR ALTER] PROC(EDURE)|FUNCTION|TRIGGER|VIEW`로 시작하면 나머지 단어를 모두 허용한다. 서버에 보내 봄(롤백한
  트랜잭션): 프로시저·트리거는 배치의 나머지를 본문으로 저장하고 실행하지 않는다(뒤의 `COMMIT`도 본문에 저장, 트랜잭션 수 그대로). 뷰·스칼라 함수·인라인
  표 함수는 뒤에 붙은 `DELETE`·`UPDATE`·`COMMIT`을 문법 오류로 받지 않고 아무것도 실행하지 않는다. 다른 첫 단어로 시작하는 글 뒤의 `CREATE PROCEDURE`는
  그대로 거절한다.

새로 통과하는 글이 도구에서 하는 일(`getActualPlan`은 분류에서 묻는 분류나 343의 거절, `validateSql`은 서버 검사):

| DB | 통과하는 글(예) | `getActualPlan` |
|---|---|---|
| SQL Server | `SELECT … INTO`, `INSERT TOP (n) INTO`, `INSERT … EXEC`, `MERGE … OUTPUT … INTO`, `UPDATE … OUTPUT … INTO`, `WITH … INSERT` | WRITE로 묻고 롤백되는 측정 |
| SQL Server | `WITH … UPDATE`·`DELETE`(바깥 WHERE 없음), 조합 DML의 `DELETE` | DANGEROUS로 묻고 롤백되는 측정 |
| SQL Server | `CREATE OR ALTER PROCEDURE`·`VIEW`·`FUNCTION`, `CREATE TRIGGER … AFTER INSERT, UPDATE`, 외래 키가 있는 `CREATE TABLE` | 343의 "계획 없는 문장"으로 확인 전 거절 |
| SQL Server | `ALTER PROCEDURE … AS INSERT …`, `GRANT SELECT, INSERT, UPDATE ON …` | 343의 "계획 없는 문장"으로 확인 전 거절 |
| SQL Server | `ALTER TABLE … ADD CONSTRAINT … ON DELETE CASCADE` | WRITE로 묻고 실행·롤백(343 표의 "전처럼 묻는 것": `ALTER TABLE`) |
| PostgreSQL | `SELECT … INTO`, `WITH … INSERT` | WRITE로 묻고 측정 |
| PostgreSQL | `WITH d AS (DELETE …) SELECT`, `WITH … UPDATE` | DANGEROUS로 묻고 측정 |
| PostgreSQL | `EXPLAIN ANALYZE …`, `COPY (DELETE … RETURNING …) TO`, `ALTER TABLE … DROP`·`ALTER`·`RENAME`, 외래 키, 트리거 | 343의 거절(측정이 받는 첫 단어가 아님) |
| MariaDB | `REPLACE INTO`, `REPLACE … SET`, `INSERT … SET`, `INSERT IGNORE INTO`, `SELECT … INTO @변수`·`OUTFILE`·`DUMPFILE` | WRITE로 묻고 측정(파일에 쓰는 것은 롤백이 되돌리지 못함, 위 "실제 계획 측정의 롤백이 되돌리지 못하는 것") |
| MariaDB | `UPDATE a JOIN b … SET`(WHERE 없음) | DANGEROUS로 묻고 측정 |
| MariaDB | `CREATE ALGORITHM = MERGE VIEW`, `EXPLAIN …`·`ANALYZE …`, `ALTER TABLE …`, 트리거, 외래 키, `ON UPDATE CURRENT_TIMESTAMP` | 343의 거절 |
| MySQL | MariaDB와 같은 글, `WITH … DELETE`, `EXPLAIN ANALYZE …` | 같은 판단(앱으로는 판정만 확인) |
| Oracle | `INSERT ALL INTO … INTO … SELECT`, `UPDATE … RETURNING … INTO` | WRITE로 묻고 측정 |
| Oracle | `MERGE … UPDATE SET … DELETE WHERE` | DANGEROUS로 묻고 측정 |
| Oracle | `EXPLAIN PLAN [SET STATEMENT_ID = …] FOR …`, `ALTER TABLE … DROP`·`SET UNUSED`, 외래 키 | 343의 거절 |

`GRANT|REVOKE|DENY`도 통과하지만 시험에서는 판정만 했다(권한을 바꾸지 않음). `validateSql`은 통과한 글을 서버로 검사한다(SQL Server `CREATE OR ALTER
PROCEDURE`: NOEXEC, 만들어지지 않음). 읽기 판정(`classify`의 토큰 검사)은 바뀌지 않았다: 이 글들은 모두 읽기가 아니다.

그대로 거절하는 것:

- **SQL Server `ALTER TABLE`의 동작 단어**(`ALTER TABLE … DROP|ALTER COLUMN`): 토크나이저가 대괄호·따옴표 이름을 건너뛰어 `ALTER TABLE t ADD [w] int DROP TABLE x`와
  `ALTER TABLE [s].[t] DROP COLUMN c`를 단어로 가를 수 없다. SQL Server는 `;` 없이 다음 문장을 잇는다.
- **본문 블록**: PostgreSQL `DO $$ … $$`·`$$` 함수 본문(토크나이저가 달러 따옴표를 문자열로 보지 않음), Oracle PL/SQL `BEGIN … END`(트리거·프로시저 본문),
  T-SQL `BEGIN … END`·`BEGIN TRY`·`IF … SELECT … INTO`. 본문 안의 문장은 여럿일 수 있다.
- **두 번째 SELECT 뒤의 INTO**: `SELECT 1 SELECT id INTO t FROM u`, `INSERT … VALUES (…) SELECT … INTO …`. 문장 자신의 INTO는 맨 바깥 첫 SELECT 앞이나(INSERT·
  MERGE·REPLACE·OUTPUT·RETURNING) 그 SELECT 뒤(`SELECT … INTO`, `WITH … SELECT … INTO`)에만 온다.
- **Oracle 맨 바깥 `SELECT … INTO`**: SQL 문이 아니다(서버가 ORA-00905로 받지 않음, PL/SQL에서만 씀).
- **MariaDB `WITH … UPDATE|DELETE`, MySQL `WITH … INSERT`**: 그 서버의 문법에 없다.

#### 확인 (앱 변경 344, 2026-12-14)

고치기 전(시작 커밋)과 뒤의 빌드에서 같은 글을 같은 연결로 판정했다(AI 제공자에는 연결하지 않음, 시험 DB의 자기 시험 개체만).

- 판정 표 140개(SQL Server 32, PostgreSQL 26, MariaDB 24, MySQL 14, Oracle 15, 그리고 붙여 쓴 두 문장 29개): 바뀐 것은 거절 → 통과뿐이고 모두 위 자리의
  글이다. 거절로 남은 것은 SQL Server `ALTER TABLE … DROP|ALTER COLUMN`, PostgreSQL `DO`·`$$` 함수, Oracle 맨 바깥 `SELECT … INTO`·PL/SQL 트리거, MariaDB
  `WITH … UPDATE`. 붙여 쓴 두 문장 29개는 모두 거절(거절하는 단어만 뒤 문장의 것으로 바뀐 것이 있음: 예 `SELECT 1 SELECT … INTO … COMMIT`은 COMMIT).
- `getActualPlan`(거부로 답함) 89개: 바뀐 59개는 모두 "Pass exactly one statement" → 위 표의 물음이나 343의 거절, 나머지 30개는 같음.
- 앞선 Agent 작업에서 도구로 보낸 글 3636개: 117개가 거절 → 통과(모두 위 자리의 글: `SELECT … INTO`, `EXPLAIN …`, `REPLACE INTO`, `OUTPUT … INTO`,
  `WITH … DML`, 힌트의 `MERGE` 등), 통과 → 거절 0개, 나머지 거절 1373개는 그대로 거절.
- 허용으로 답한 측정(다른 세션에서 앞뒤로 읽음): SQL Server `SELECT id INTO … FROM …`, PostgreSQL 같은 글, MariaDB `REPLACE INTO … VALUES`, Oracle
  `INSERT ALL …` 모두 SUCCESS와 롤백 `note`, 표·행·값 그대로. SQL Server `validateSql` `CREATE OR ALTER PROCEDURE …`는 NOEXEC 검사 통과, 프로시저 없음.
- MySQL: 앱 사본에 MySQL 드라이버가 없어 연결하지 않은 판정(모든 DB의 자리)만 확인했다.
- 묻지 않는 도구(`explainQuery`, `comparePlans` actual=false, `validateSql`)에 새로 통과하는 글을 보냈다(다른 세션에서 행·개체·시퀀스·IDENTITY·
  프로시저 정의를 앞뒤로 읽음). 실행된 것도 남은 것도 없었다.
  - SQL Server(`SET SHOWPLAN_XML ON` + 글, `SET NOEXEC ON` + 글): `SELECT … INTO`, 쓰는 프로시저의 `INSERT … EXEC`, `WITH … DELETE`, 조합 DML,
    `UPDATE … OUTPUT … INTO`, `CREATE OR ALTER PROCEDURE … AS DELETE … COMMIT`, `ALTER PROCEDURE … AS INSERT …`, `ALTER TABLE … ADD CONSTRAINT … ON DELETE
    CASCADE` 모두 예상 계획과 `serverValid: true`. 새 표·프로시저·외래 키 없음, 프로시저 정의 그대로. `GRANT`는 시험 서버의 권한을 바꾸지 않으려 판정만 했다.
  - PostgreSQL(`EXPLAIN (VERBOSE, FORMAT JSON) ` + 글, `validateSql`은 파서 종류가 SELECT·INSERT·UPDATE·DELETE일 때만 `EXPLAIN ` + 글): `WITH d AS (DELETE
    … RETURNING *) SELECT …`(SELECT)·`SELECT … INTO`(SELECT)·`WITH … INSERT`(INSERT)는 계획만. `EXPLAIN ANALYZE DELETE …`·`EXPLAIN (ANALYZE) UPDATE …`·
    `ANALYZE WITH d AS (DELETE …) …`·`(ANALYZE) WITH d AS (DELETE …) …`는 종류가 UNKNOWN이라 `validateSql`이 서버로 보내지 않고, `explainQuery`는
    서버의 문법 오류(감싼 `EXPLAIN (…)` 뒤의 `EXPLAIN`·`ANALYZE`). 뒤의 둘은 고치기 전에는 괄호 안의 `DELETE`로 거절됐다. 단일 연결(공유 세션)로 바꾸어도 같다.
  - MariaDB(`EXPLAIN FORMAT=JSON ` + 글): `ANALYZE …` 두 글은 문법 오류, `REPLACE INTO`·`INSERT … SET`·`UPDATE … JOIN … SET`은 읽기 전용 트랜잭션이라
    서버가 받지 않았다(고치기 전부터 통과하던 `UPDATE … WHERE`와 같음, 지금은 `explainQuery`가 WRITE로 묻고 `validateSql`은 서버 검사를 하지 않음, 위
    "MariaDB·MySQL 데이터 변경의 예상 계획"), `SELECT 1 INTO @v`와 `SELECT … INTO OUTFILE`(없는 디렉터리)은 계획만(변수는 비어 있고,
    파일을 쓰려 했다면 디렉터리가 없어 오류가 났을 것). MyISAM 표의 값도 그대로.
  - MySQL(JDBC, 자동 커밋을 끄고 롤백): 같은 글에 `EXPLAIN FORMAT=JSON `·`EXPLAIN `을 붙이면 계획만 돌려주고 MyISAM 표 값·변수가 그대로다. `ANALYZE …`로
    시작하는 글은 MySQL 연결에서 한 문장 판정이 거절해 보내지 않는다.
  - Oracle(`EXPLAIN PLAN SET STATEMENT_ID = … FOR ` + 글, 롤백): `INSERT ALL`, `MERGE … DELETE WHERE`, `UPDATE … RETURNING … INTO`는 계획만, 안쪽
    `EXPLAIN PLAN …`은 ORA-00905.
  - `comparePlans`(actual=false): SQL Server `UPDATE … OUTPUT … INTO`, PostgreSQL `WITH d AS (DELETE …)`, Oracle `INSERT ALL`은 두 계획 비교, MariaDB
    `REPLACE INTO`는 위의 읽기 전용 트랜잭션 오류였다(지금은 WRITE로 묻고 롤백되는 트랜잭션에서 계획).

## 공유 세션의 DB·스키마 (앱 변경 #94, 2026-11-13)

### 문제

"단일 연결" 연결(`AgentSql.isSharedSession`)에서 에이전트는 쿼리 창과 같은 세션(공유 세션)에서 실행한다. 이 세션의 DB·스키마를 다루는 두 길이 사용자의
규칙(에이전트는 사용자 세션을 바꾸지 않는다, 하지 않은 일을 했다고 알리지 않는다)을 어겼다. 고치기 전 빌드(devel `a0ef7da598`)에서 #91과 같은 방법(시험
에이전트가 `setForceUseSingleConnection(true)`, 쿼리 창 하나)으로 확인했다. 두 번째 세션의 사실은 그 쿼리 창의 선택과 창에서 실행한 `SELECT DB_NAME()`·`current_schema()`다.

| 경우 | 고치기 전 결과 | 쿼리 창 |
|---|---|---|
| SQL Server `setCurrentDatabase {database: master}`(세션은 `chr_picker_agent`) | SUCCESS, `agentDatabase: chr_picker_agent` | 그대로 `chr_picker_agent/dbo` |
| 이어서 `runReadOnlySql SELECT DB_NAME()` | SUCCESS, `chr_picker_agent`(저장한 master는 조용히 무시) | 그대로 |
| SQL Server `runReadOnlySql {database: master}` / `listTables {database: master}` | SUCCESS, `chr_picker_agent`에서 실행 / `"database":"chr_picker_agent"`, 표 없음 | 그대로 |
| SQL Server `setCurrentDatabase {schema: s2}` | SUCCESS, `agentSchema: dbo`(저장하고 무시) | 그대로 |
| MariaDB `setCurrentDatabase {database: mysql}`, `runReadOnlySql {database: mysql}` | 둘 다 SUCCESS, `DATABASE()`는 `chr_picker_agent` | 그대로 |
| PostgreSQL `setCurrentDatabase {schema: s_b}` | SUCCESS, `agentSchema: s_b` | **`chr_picker_agent/s_b`, 선택 `s_b`**(사용자 세션이 바뀜). `setCurrentDatabase {}`로 지운 뒤에도 `s_b`로 남음 |

### 원인

- DB: `AgentSql.open`(고치기 전 809–823행)은 공유 세션이면 그 인스턴스의 기본 문맥을 쓰고, DB를 바꾸는 것은 격리 문맥일 때만이다. SQL Server·MySQL처럼
  인스턴스가 하나인 연결에서 `database`는 문맥을 고르는 데 쓰이지 않아 지금 DB에서 실행됐다. 메타데이터 도구도 지금 DB를 읽는다.
- 스키마: `AgentSql.acquire`(고치기 전 778행)가 문맥과 상관없이 `applySchema`를 불러, 스키마를 바꿀 수 있는 DB(PostgreSQL)에서는 공유 세션의 기본 스키마를
  `DBExecUtils.setExecutionContextDefaults`로 바꿨다. 스키마를 바꿀 수 없는 DB(SQL Server, MySQL)에서는 조용히 건너뛰었다.
- `setCurrentDatabase`는 값을 저장하고 `getCurrentDatabase`를 돌려줄 뿐 그 값이 쓰이는지 보지 않았다.

### 도구와 인수

| 도구 | 인수 | 격리 문맥 | 공유 세션(고치기 전) | 공유 세션(고친 뒤) |
|---|---|---|---|---|
| `setCurrentDatabase` | `database` | 저장, 뒤 호출이 그 DB로 바꾼 에이전트 문맥에서 실행 | 저장, SUCCESS, 뒤 호출이 조용히 무시 | 세션의 DB와 같으면 통과, 다르면 거절. 저장하지 않음 |
| `setCurrentDatabase` | `schema` | 저장, 스키마를 바꿀 수 있는 DB면 적용(SQL Server·MySQL은 무시, 그대로) | PostgreSQL: 사용자 세션의 스키마를 바꿈. SQL Server·MySQL: 저장하고 무시 | 같으면 통과, 다르면 거절. 저장하지 않음 |
| `database`를 받는 도구 59개(메타데이터, `runSelect`·`runReadOnlySql`·`runSql`·`runScript`, 계획, 데이터, DDL, 전송, 상태·성능, `runLibraryQuery`의 항목 DB, `compareQueryResults`의 `databaseB`, `copyTable`의 `sourceDatabase`) | `database` | 그 DB의 에이전트 문맥 | SQL Server·MySQL: 조용히 지금 DB에서 실행. PostgreSQL: 그 DB 인스턴스의 기본 문맥(목록에 있을 때, 바꾸는 것 없음) | SQL Server·MySQL: 같으면 통과, 다르면 거절. PostgreSQL: 그 DB의 세션 자체라 같음, 통과 |
| `getCurrentDatabase` | — | 에이전트 세션과 연결 기본 세션 | 두 값이 같은 세션이라는 말이 없음 | `sharedSession: true`와 `note`(세션이 사용자의 것 하나, 사용자가 바꾸면 따라 바뀜, 바꿀 수 없음) |
| `listTables`·`listRoutines`·진단 도구의 `schema` | `schema` | 질의의 거르기 값(세션을 바꾸지 않음) | 같음 | 같음(규칙 대상 아님) |

### 고친 것

규칙은 모든 도구가 지나는 `AgentSql.run` 한 곳에 있다. 공유 세션이면 작업 전에 `refuseSharedSessionSwitch`가 그 호출이 쓸 DB(호출의 `database`, 없으면
저장된 에이전트 기본값)와 스키마(에이전트 기본값)를 세션의 지금 값과 비교한다. MySQL·MariaDB의 지금 DB는 서버에 묻는다(아래 "호출의 DB와 드라이버"). 그 밖의 값은 드라이버에 묻는다(`Connection.getCatalog()`·`getSchema()`, 못 하면 문맥이 마지막에
읽은 값). DB 이름은 똑같으면 통과하고, 대소문자만 다르면 격리 경로와 같은 찾기(`DBExecUtils.findDefaultObject`)로 찾은 DB의 이름이
세션의 지금 DB와 똑같을 때만 통과한다(`isSessionDatabase`, 검토 후속). 이름이 대소문자를 가리는 서버(MySQL `lower_case_table_names=0`, 대소문자를 가리는 SQL Server
데이터 정렬, 따옴표 친 PostgreSQL 이름)에서 `Sales`와 `sales`는 다른 DB라, 전처럼 대소문자를 무시하면 다른 DB에서 실행하고 그 DB인 것처럼 답했다. 스키마도 같은 규칙으로
비교한다(`isSame`, 2026-12-26). 스키마가 없는 서버(MySQL·MariaDB)에서는 스키마 이름을 지금 DB와 비교하고, 호출이 DB도 정했으면 보지 않는다. 다르면 아무것도 실행하지 않고 `AgentSql.sharedSessionRefusal`(이유를 받는 3인수 판)로 거절한다(`AIToolArgumentException`, 실행기 결과 `INVALID`):

> Refused, nothing ran: this call would run in database 'master' (the call's database argument), but the session is in database 'chr_picker_agent'. This connection
> uses one shared session (its "single connection" setting) that the user's query windows also use, so Chromite does not switch that session's database or schema
> for the agent: the user's query windows would switch with it. Qualify the names in the SQL with their database and schema instead, or ask the user to switch the
> database in a query window; getCurrentDatabase shows the session's database and schema.

- `acquire`는 격리 문맥에만 `applyPlace`를 부른다. 공유 세션의 스키마를 바꾸는 길은 없다.
- **세션이 아직 없는 DB**(작업 1068): PostgreSQL "모든 데이터베이스 표시" 연결은 DB마다 공유 세션이 따로이고, 그 DB를 처음 쓸 때 열린다. 에이전트가 먼저 부르면 `AgentSql.open`이 쿼리 창·Object Explorer와 같은 길(`DBSInstanceLazy.checkInstanceConnection`)로
  연다. 그래서 커밋 방식, 읽기 전용, 부트스트랩 문장이 같고, 뒤에 여는 창이 그 세션을 함께 쓴다. 열 수 없으면 서버의 이유를 답하고 다음 호출이 다시 연다. 세션이 없는 연결(다시 여는 중)의 문맥은 풀에 넣지 않는다.
  세션이 없는 DB에는 사용자의 트랜잭션도 없으므로 `findSharedContext`가 null이면 거절할 것도 물을 것도 없다.
- `setCurrentDatabase`는 공유 세션에서 아무것도 저장하지 않는다(남은 값도 지움). 같은 규칙으로 값을 검사하고(`"setCurrentDatabase's arguments"`), 통과하면 `getCurrentDatabase`를
  돌려준다. 저장해 두고 뒤 호출에서 거절하는 방식은 쓰지 않았다: 사용자가 쿼리 창에서 DB를 바꾸면 이후 모든 호출이 거절되고, 설정한 것으로 보인 값이 실제로는 쓰이지 않는 것과 같다.
- `getCurrentDatabase`는 공유 세션이면 `sharedSession: true`와 `note`를 붙인다.
- 격리 문맥의 동작은 바꾸지 않았다. 공유 세션의 읽기 도구는 아래 "단일 연결 연결의 읽기 도구"에서 거절한다.
- 도구 설명은 바꾸지 않았다(토큰 변화 0). `setCurrentDatabase`의 "Changes the database and/or schema that the agent's later calls … use (the user's query windows do not change)"는
  격리 문맥에서 사실이고, 공유 세션에서는 거절 결과가 이유를 말한다.

### 확인 (2026-11-13)

빌드(JBR 25) BUILD SUCCESS, 고치기 전 빌드(devel `a0ef7da598`)와 같은 시나리오. 빈 작업 공간·설정·데이터의 앱 사본, 앱 안 시험 에이전트가 도구를 실행기
(`AIToolExecutor`, 클라이언트 MCP)로 부름. 시험 DB는 GCP VM 공용 서버의 `chr_picker_agent` DB(SQL Server 2022, PostgreSQL 17, MariaDB 11).

| 경우(공유 세션) | 고친 뒤 결과 | 쿼리 창 전 → 뒤(선택, 창의 `SELECT`) |
|---|---|---|
| SQL Server `setCurrentDatabase {database: master}` | `INVALID` "Refused, nothing ran: … database 'master' (setCurrentDatabase's arguments), but the session is in database 'chr_picker_agent' …" | `chr_picker_agent/dbo` → 그대로 |
| SQL Server `runReadOnlySql {database: master}`, `listTables {database: master}` | 둘 다 `INVALID`(… "the call's database argument" …) | 그대로 |
| SQL Server `setCurrentDatabase {schema: s2}` | `INVALID` "… schema 's2' …, but the session is in schema 'dbo'" | 그대로 |
| SQL Server `setCurrentDatabase {database: chr_picker_agent, schema: dbo}`(같은 값) | SUCCESS, `sharedSession: true`, `note` | 그대로 |
| SQL Server `runReadOnlySql {database: CHR_PICKER_AGENT}`(대소문자만 다름) | SUCCESS | 그대로 |
| 사용자가 창에서 `USE master` 뒤 `getCurrentDatabase`, `runReadOnlySql {database: master}` | `agentDatabase: master`, SUCCESS | `master` |
| SQL Server `getActualPlan UPDATE …`(#91) | `INVALID`, #91의 글 그대로("cannot run this call in a transaction of its own and roll it back") | 그대로 |
| PostgreSQL `setCurrentDatabase {schema: s_b}` | `INVALID` "… schema 's_b' …, but the session is in schema 'public'" | `chr_picker_agent/public` → 그대로(고치기 전 `s_b`로 바뀜) |
| PostgreSQL `setCurrentDatabase {schema: public}`(같은 값) | SUCCESS | 그대로 |
| MariaDB `setCurrentDatabase {database: mysql}`, `runReadOnlySql {database: mysql}` | 둘 다 `INVALID` | `chr_picker_agent` → 그대로 |
| 격리 SQL Server `setCurrentDatabase`·`runReadOnlySql {database: master}` | 고치기 전과 같음(에이전트 문맥만 바뀜) | — |
| 격리 PostgreSQL `setCurrentDatabase {schema: s_b}` | 고치기 전과 같음(에이전트 문맥 `s_b`) | — |
| 검토 후속: MySQL 8.4.13(Linux, `lower_case_table_names` = 0), `chr_picker_agent_Case`·`chr_picker_agent_case` 둘 다 만듦, 세션은 `_Case`: `runReadOnlySql {database: chr_picker_agent_case}`, `setCurrentDatabase {database: chr_picker_agent_case}`, `{database: CHR_PICKER_AGENT_CASE}` | 모두 `INVALID`(같은 거절 글). `{database: chr_picker_agent_Case}`는 SUCCESS | `chr_picker_agent_Case` → 그대로 |
| 검토 후속: SQL Server(`SQL_Latin1_General_CP1_CI_AS`) 세션 `chr_picker_agent`, `runReadOnlySql {database: CHR_PICKER_AGENT}`, `setCurrentDatabase {database: Chr_Picker_Agent}` | 둘 다 SUCCESS(찾기가 `chr_picker_agent`로 풀림). `{database: master}`는 `INVALID` | 그대로 |

- 채팅 경로: 127.0.0.1의 가짜 Chat Completions 서버(`fake_llm.py`, 첫 요청 전 기록에 시작 줄만 있음을 확인)로 가짜 모델이 `setCurrentDatabase {database: master}`를 부르게 함:
  카드 "Invalid call, 1 ms - Refused, nothing ran: …", 감사 기록 `client: CHAT`, `INVALID`, 같은 글. 가짜 서버 기록에 채팅 요청 4개, 실제 제공자는 부르지 않았다.
- 회귀 테스트는 요청되지 않아 실행하지 않았다(추가한다면 `refuseSharedSessionSwitch`의 같음·다름·대소문자·지금 값을 모를 때 단위 시험).

### 남은 것

- 격리 문맥의 남은 일 두 가지(바꿀 수 없는 스키마를 조용히 무시함, 지운 스키마가 세션에 남음)는 2026-12-26에 고쳤다(작업 743·747, 위 "호출이 시작하는 DB와 스키마").
- PostgreSQL에서 "모든 데이터베이스 보기"를 켠 공유 세션 연결의 다른 DB는 그 DB 인스턴스의 기본 세션에서 실행된다(바꾸는 것이 없어 통과). 시험은 하지 않았다(코드 읽기).

## 공유 세션의 작업과 기록 (앱 변경 314, 2026-12-10)

"단일 연결 사용" 연결에서 에이전트는 쿼리 창과 같은 세션(기본 문맥)에서 기록을 끈 UTIL 세션으로 실행한다(위 "실행 문맥"). 쿼리 창의 상태 줄, Query
메뉴, 닫기·끊기·종료 질문, 유휴 연결 닫기, `commitTransaction`의 공유 세션 거절(#92)은 모두 그 문맥의 트랜잭션 상태(`QMUtils.getTransactionState`)를 읽는다.
그 상태는 DB의 답이 있으면 답으로, 없으면(방언의 질의 `JDBCTransactionProbe`가 없는 SQLite 등, 권한이 없거나 묻기가 실패한 경우) 기록된 사용자 문장으로
정한다. 에이전트 문장은 기록에 없어서, DB에 물을 수 없는 연결의 수동 커밋 세션에 남은 에이전트의 변경이 "트랜잭션 없음"으로 보였다.

- **알림**: 수동 커밋 세션이면 호출이 끝날 때(실패·취소·끊김 포함) `AgentSql.recordSharedWork`가 실행한 문장 수와 그중 변경 문장 수를
  `QMUtils.handleUnloggedWork`로 알린다. 이벤트, 쿼리 관리자 행, 트랜잭션 로그 줄은 만들지 않는다(기록을 끈 세션의 규칙, #494와 같음). 그 뒤
  `refreshTransactionState`가 상태를 다시 읽으므로 결과의 `transactionOpen`·`transactionNote`도 같은 상태를 따른다.
- **세는 법**: 쿼리 창의 사용자 문장과 같은 기준이다. `Runner`의 문장 중 결과 집합만 돌려준 읽기는 읽기(사용자 SELECT처럼 "확인할 수 없는
  트랜잭션"), 변경 문장·행 수·오류는 변경("열린 트랜잭션 (변경)"). 도구가 스스로 실행한 문장(`Runner.track`)은 변경으로 센다. 쓰기 호출이 추적하지
  않는 문장만 실행했으면 변경 하나로 센다. 공유 세션에서 실행되는 읽기는 `METADATA` 호출뿐이고(아래 "단일 연결 연결의 읽기 도구") 그 메타데이터
  읽기는 세지 않는다(쿼리 창의 메타데이터 읽기와 같음). 공유 세션의 시작 대기에서 취소되면 아무것도 실행하지 않았으므로 알리지 않는다.
- **끝**: 기록되는 커밋·롤백(쿼리 창의 Commit/Roll Back, 닫기·끊기·종료 질문의 답), 기록을 끈 세션의 커밋·전체 롤백, 커밋 방식 변경, DB의 현재
  "없음" 답, 연결 다시 열기가 지운다. DB에 물을 수 있는
  연결은 DB의 답이 그대로 정한다(알림은 답이 없을 때만 쓰임).
- **호출 안의 끝**: 문장의 끝에서 문맥이 보낸 글을 문장으로 나눠 읽고(`SQLTransactionEnds`, `Runner`가 글과 첫 오류를 넘김), 트랜잭션을 끝냈으면
  끝을 문장의 글대로 커밋·롤백으로 기록한다. SQLite는 끝냈을 수 있는 문장(`COMMIT`·`END`·`ROLLBACK`, 주석 뒤 포함, 트랜잭션을 롤백하는 실패) 뒤에
  트랜잭션을 다시 시작하고 기록한다(앱 변경 315·352). DB에 물을 수 없는 다른 연결(Altibase 등)은 글이 `COMMIT`이나 `ROLLBACK` 문장 하나이고
  성공했을 때만 기록한다(앱 변경 352). DB에 물을 수 있는 연결은 DB의 답대로다. 알림은 그 호출의 마지막 끝 뒤 문장만 센다. 그래서 `runSql` `COMMIT`
  하나 뒤에는 기록이 "없음", 결과의 `transactionOpen`이 false이고, `runScript` `UPDATE; COMMIT; UPDATE` 뒤에는 마지막 `UPDATE` 하나만
  열림이다. 그 `COMMIT`·`ROLLBACK`은 사용자가 쿼리 창에서 한 작업도 끝낸다(같은 트랜잭션, 바꾸지 않음). 도구가 스스로 만든 문장(`Runner.track`)은
  글이 없어 SQLite에서 끝이 있으면 롤백으로 기록된다. 측정은 [transactions.md](transactions.md) "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN"과
  "보낸 텍스트 안의 끝".
- **남는 것**: DB에 물을 수 없는 SQLite 밖의 연결에서 `COMMIT WORK`, 안에서 커밋하는 프로시저 호출, 여러 문장을 한 글로 보낸 것은 끝났는지 글로 알 수
  없어 기록이 열린 채다(숨기지 않고 한 번 더 묻는 쪽). 자동 커밋 세션에서 에이전트가 직접 연 트랜잭션(`BEGIN`)은 DB에 물을 수 없으면 보이지 않는다.
  측정과 대조는 [transactions.md](transactions.md) "에이전트의 공유 세션 작업과 기록".

## 공유 세션의 트랜잭션을 끝내는 글 (작업 1010, 2026-12-28)

"단일 연결" 연결에서 에이전트의 글은 사용자의 쿼리 창과 같은 세션에서 돈다. 전에는 `COMMIT`이 사용자의 커밋하지 않은 변경을 확정했고 `ROLLBACK`이 지웠다. 허용 규칙(AUTO)이면 묻지도
않았고, 확인 규칙이면 질문이 사용자의 트랜잭션을 말하지 않았다. MariaDB·MySQL·Oracle에서는 `CREATE TABLE` 하나로도 확정됐다. `SET autocommit`은 사용자 세션의 커밋 방식을 바꿨다.

### 규칙

판단은 `SharedSessionRules`에 있다. 묻기 전에 분류기가 거절하고(`refuse`), 묻는 동안 사용자가 트랜잭션을 열었을 수 있으므로 실행 직전에 다시 본다(`AgentSql.Runner.refuseInSharedSession`).

- **커밋 방식을 바꾸는 글은 늘 거절한다**: 세션의 `SET … AUTOCOMMIT`, SQL Server의 `SET IMPLICIT_TRANSACTIONS`·`ANSI_DEFAULTS`·`XACT_ABORT`. 트랜잭션이 없어도 거절한다. 사용자의
  세션은 사용자만 바꾼다. 서버 전체의 값(`SET GLOBAL autocommit`)과 사용자 변수(`@autocommit`)는 해당하지 않는다.
- **사용자의 트랜잭션이 열려 있으면 그것을 끝내는 글을 거절한다**: `COMMIT`, `ROLLBACK`, PostgreSQL·SQLite의 `END`, PostgreSQL의 `ABORT`와 `PREPARE TRANSACTION`, 서버가 스스로 커밋하는
  문장(위 "암묵적 커밋 앞의 질문"의 목록, 그 밖의 DB는 드라이버가 DDL이 커밋한다고 답할 때의 DDL). 에이전트가 앞서 남긴 변경이 든 트랜잭션도 사용자의 세션에 있으므로 같다.
- **열렸는지는 DB에 묻는다**(상태 줄과 같은 규칙). 알 수 없으면 열린 것으로 본다. 끝낼 것이 글에 없으면 묻지 않는다.
- **열린 트랜잭션이 없으면 막지 않는다.** `INSERT …; COMMIT;` 스크립트는 전처럼 돈다. 시작할 때 연결을 쥐고(`holdConnection`) 끝날 때까지 놓지 않아, 그 사이 사용자가 실행한 문장이 스크립트의
  커밋에 섞이지 않는다. 사용자의 문장은 기다렸다가 돈다.
- **자기가 둔 저장점까지의 롤백은 막지 않는다.** 같은 호출의 글이 그 저장점을 두었을 때만이다. 다른 저장점은 사용자의 것일 수 있어 거절한다.
- **거절하는 글은 이유와 할 일을 말한다**: 어느 문장 때문인지, 사용자의 세션에 트랜잭션이 열려 있다는 것, 쿼리 창에서 Commit이나 Roll Back으로 끝낸 뒤 다시 부르라는 것.
- `runSql`, `runScript`, `runLibraryQuery`, `changeSchema`, `createTarget`을 준 `copyTable`(대상 연결)이 같은 규칙을 쓴다.

### 글을 읽는 법

스크립트 분할기와 쿼리 창의 토큰으로 읽는다. 문자열·주석·따옴표 이름 속의 낱말은 세지 않고, 서버가 실행하는 주석(`/*! COMMIT */`)은 읽는다.

- **T-SQL**은 문장 사이에 `;`이 없어도 되므로 배치의 어느 자리에서나 본다(`SELECT 1 a COMMIT`). 프로시저·함수·트리거·뷰의 정의는 실행이 아니므로 그 안을 보지 않는다. 짝이 맞는
  `BEGIN TRAN … COMMIT`도 거절한다: 실행 때 짝이 맞는지는 글로 알 수 없다.
- **PL/SQL 블록과 MariaDB의 복합문** 안의 `COMMIT`·`ROLLBACK`을 본다. MariaDB의 복합문에서는 안에서 시작하는 DDL과 `SET autocommit`도 본다. 오류 처리기(`DECLARE … HANDLER FOR …`)가
  실행하는 문장도 같다(2026-12-29, 전에는 처리기의 DDL이 사용자의 트랜잭션을 확정했다).
- 그 밖에는 문장의 첫 낱말로 정한다.

### 확인한 결과

시험 서버 넷과 SQLite·H2, "단일 연결"의 수동 커밋 창에서 `INSERT` 하나를 커밋하지 않은 채 도구를 부르고(확인 질문에는 허용), 다른 연결에서 행을 셌다.

| 에이전트의 글 | 전 | 지금 |
|---|---|---|
| `COMMIT` | 사용자의 행이 확정됨 | 거절, 행은 커밋되지 않은 채 |
| `ROLLBACK` | 사용자의 행이 사라짐 | 거절, 행은 그대로 |
| `SELECT 1 a COMMIT` (SQL Server), 블록 안의 `COMMIT` (Oracle, MariaDB) | 확정됨 | 거절 |
| `CREATE TABLE`, `changeSchema` (MariaDB, Oracle) | 확정됨 | 거절 |
| MariaDB 복합문(`IF`, `FOR`, `CASE`, `LOOP`, 이름표, 처리기) 안의 `COMMIT`, `ROLLBACK`, `START TRANSACTION`, DDL, `SET autocommit` | 처리기의 DDL과 `SET`은 확정됨 | 모두 거절 |
| 같은 DDL (PostgreSQL, SQL Server, SQLite) | 트랜잭션 안에서 실행됨 | 같음 |
| `SET autocommit = 1` (MariaDB) | 확정되고 창이 자동 커밋이 됨 | 거절 |
| `COMMIT`인 라이브러리 쿼리, 다른 연결에서 테이블을 만들며 복사(MariaDB) | 재지 않음 | 거절 |
| 문자열·주석·따옴표 이름의 `COMMIT`, 자기 저장점까지의 롤백, 임시 테이블 | 실행됨 | 같음 |
| 열린 트랜잭션이 없을 때 `INSERT …; COMMIT;` | 실행됨 | 같음 |

허용 규칙에서도 묻지 않고 거절했다.

### 한계

- 글에 없는 것은 거절하지 않고 묻는다(아래 "열린 트랜잭션을 커밋할 수 있는 호출"): 안에서 커밋하는 프로시저, 동적 SQL(`EXECUTE IMMEDIATE`, `sp_executesql`, `PREPARE`). 그 안의 `SET`은 알지 못한다.
- 저장점의 이름이 따옴표나 대괄호로 싸였으면 자기 저장점까지의 롤백도 거절한다.
- MariaDB 복합문 안의 열이나 별칭이 따옴표 없는 `commit`이면 문장으로 본다.
- 읽는 도구는 이 연결에서 실행되지 않는다(아래 "단일 연결 연결의 읽기 도구").

## 열린 트랜잭션을 커밋할 수 있는 호출 (작업 1208, 2026-12-29)

`CALL`, `EXEC`, `EXECUTE`와 PL/SQL 블록은 안에서 커밋할 수 있는데 글에는 보이지 않는다. 26.5.1까지는 평소의 질문만 나왔고, 질문은 열린 트랜잭션을 말하지 않았다. 허용 규칙(AUTO)이면 묻지도 않아,
공유 세션에서는 사용자의 커밋하지 않은 행이 그대로 확정됐다.

### 규칙

- **트랜잭션이 열려 있을 때만 한 줄을 더한다**(`QueryTools.transactionRisk`): "이 연결에 열린 트랜잭션이 있습니다. 이 호출이 그 트랜잭션을 커밋할 수 있습니다." SQL Server의 공유 세션은 실패도 트랜잭션을 없앨 수 있어 한 문장이
  둘을 다 말한다. 허용 규칙이어도 열려 있는 동안은 매번 묻고 "항상 허용"은 보이지 않는다. 열린 것이 없으면 질문도 규칙도 전과 같다.
- **Commit / Roll back / Cancel로 묻지 않는다.** 부르는 것은 대개 커밋하지 않으므로, 그때마다 트랜잭션을 끝내게 할 수 없다. 프로시저의 원문을 서버에서 읽지도 않는다: 호출마다 질의가 늘고 동적 SQL과 안의 호출은 그래도 모른다.
- **보이지 않는 코드인지는 한 곳이 정한다**(`AgentSqlClassifier.runsUnseenCode`). 무엇을 하는지 글로 보이는 문장의 목록을 두고, 목록에 없는 첫 낱말은 모두 센다. T-SQL 배치는 프로시저 이름만으로 시작할 수 있고, 읽을 수 없는
  글도 세야 하기 때문이다. 열린 트랜잭션이 없으면 이 판단은 아무것도 바꾸지 않으므로, 잘못 세면 한 줄이 더 보일 뿐이다.
- **열렸는지는 서버의 답으로 안다.** 에이전트 자신의 세션은 앞 호출이 끝날 때 물은 답을 쓴다(그 세션은 에이전트만 쓴다). 공유 세션은 이런 호출 앞에서만 한 번 묻는다. 물을 수 없으면 앱의 기록이 정하고, 기록으로도 알 수 없으면 열린 것으로 본다.
- **답할 화면이 없으면 거절하고**, 열린 트랜잭션을 먼저 커밋하거나 롤백하라고 말한다.
- **성공한 호출이 에이전트의 트랜잭션을 끝냈으면** 결과의 `transactionNote`가 그렇다고 말한다.
- `runSql`, `runScript`, `runLibraryQuery`가 쓴다. 예약 실행은 이 도구들을 거치지 않는다.
- **PostgreSQL은 묻지 않는다**: 트랜잭션 안에서 부른 프로시저와 `DO` 블록의 `COMMIT`을 서버가 거절한다(`invalid transaction termination`). 이 예외는 PostgreSQL 계열 전체에 걸린다. 다른 서버(Redshift, EDB, Greenplum 등)도
  루틴 안의 커밋을 거절하는지는 확인하지 못했다.

### 확인한 결과

DB마다 커밋하는 프로시저, 커밋하지 않는 프로시저, 안에서 DDL이나 동적 SQL을 쓰는 글을 열린 트랜잭션이 없을 때와 있을 때, 에이전트 자신의 세션과 공유 세션에서 불렀다.

| DB | 전 | 뒤 |
|---|---|---|
| MariaDB, MySQL 8.4, Oracle | 허용 규칙이면 묻지 않고 커밋됨(공유 세션에서는 사용자의 행) | 열려 있으면 한 줄과 함께 물음. 열린 것이 없으면 묻지 않음 |
| SQL Server | 허용 규칙이면 묻지 않고 커밋됨 | 위와 같음. 이름만 쓴 호출(`p`, `[p]`)과 `sp_executesql`도 물음. 공유 세션의 문장은 실패하면 잃는다는 말도 함께 |
| PostgreSQL | 서버가 거절, 커밋되지 않음 | 같음 |
| H2 | `RUNSCRIPT`와 Java 별칭이 커밋함 | 열려 있으면 물음 |

- `insert`, `update`, `select` 같은 보통의 문장은 어디서도 이 줄을 붙이지 않았다.
- 답할 화면이 없을 때: 열려 있으면 거절, 없으면 실행. `runSql`과 `runLibraryQuery`에서 봤다.

### 한계

- 호출 안에서 커밋되고 새 트랜잭션이 열렸으면 결과는 열려 있다고만 말한다. 서버의 답에 트랜잭션의 번호가 없어 다른 트랜잭션인지 알 수 없다.
- 트랜잭션이 열렸는지 서버에 물을 수 없는 DB(H2와 일반 JDBC 드라이버)는 `runSql`로 보낸 `ROLLBACK` 뒤에도 열린 것으로 보고 묻는다. `commitTransaction`이나 `rollbackTransaction`이 끝낸다.
- 커밋하는 트리거는 알지 못한다. 문장은 보통의 `INSERT`다.
- 물은 뒤에 사용자가 연 트랜잭션은 그 질문에 들지 않는다.

## 공유 세션에서 실패한 문장 (작업 1010, 2026-12-28)

"단일 연결" 연결에서 에이전트의 문장이 실패하면 사용자의 열린 트랜잭션까지 잃을 수 있었다. PostgreSQL은 없는 열 이름 하나로 트랜잭션을 중단시켜 뒤의 `COMMIT`이 롤백이 되고, SQL Server는 `XACT_ABORT`가 꺼져 있어도 형 변환
오류(`SELECT CAST('a' AS int)`)에서 트랜잭션을 통째로 롤백한다. 허용 규칙(AUTO)에서는 묻지 않아 사용자가 알 수 없었다.

### PostgreSQL: 저장점으로 지킴

- 공유 세션에서 실행하는 글을 `SessionStatementGuard`로 감싼다(`AgentSql.Runner.runGuarded`, [transactions.md](transactions.md) "앱이 보낸 문장의 실패"). 실패하면 그 글이 한 일만 되돌리고 트랜잭션은 그대로 쓸 수 있다. 저장점을 둔 동안 연결을 쥐므로
  사용자의 문장이 함께 되돌아가지 않는다.
- `runSql`, `runLibraryQuery`는 글 전체, `runScript`와 `changeSchema`는 문장마다 지킨다. 그래서 `stopOnError=false`인 스크립트는 실패한 문장 뒤를 이어서 실행한다. `insertRows`, `updateRows`, `deleteRows`, `importCsv`, `copyTable`은 호출 전체를
  지켜, 실패하면 앞의 행도 남지 않는다.
- 메타데이터 도구는 트랜잭션이 열려 있을 때만 지킨다. 없을 때 저장점을 두면 드라이버가 트랜잭션을 시작한다.
- 결과의 `transactionNote`는 실패가 무엇을 되돌렸는지 말한다.
- **지키지 않는 글**: `SAVEPOINT`, `RELEASE`, `ROLLBACK TO`(앱의 저장점을 놓으면 그 안의 저장점도 없어진다), `SET TRANSACTION`, `transaction_*` 설정, 옵션이 있는 `BEGIN`·`START TRANSACTION`(서버가 저장점 안에서 거절한다), 트랜잭션을 끝내는 글.

### 지킬 수 없으면 허용 규칙이어도 물음

- 세 가지가 모두 맞을 때 묻는다: 공유 세션이고, 트랜잭션이 열려 있거나 알 수 없고, 저장점으로 지킬 수 없다. SQL Server의 데이터베이스를 바꾸는 도구 전부, PostgreSQL의 "지키지 않는 글", 저장점을 두지 않는 PostgreSQL 계열의 다른 서버가 여기에 든다
  (`SharedSessionRules.isTransactionLostByError`).
- 실행기는 도구가 `AIToolTransactionRisk`로 알리면 평소의 허용 질문을 띄우고 한 줄을 보인다: "이 연결에 열린 트랜잭션이 있습니다. 이 문장이 실패하면 커밋하지 않은 변경이 사라질 수 있습니다." 확인 규칙의 질문에도 같은 줄이 붙는다.
- 규칙이 이미 허용이면 "항상 허용" 확인란을 보이지 않는다. 확인 규칙의 질문에서 "항상 허용"을 골라도, 트랜잭션이 열려 있는 동안은 다음 호출도 묻는다.
- 로컬 MCP 서버를 거친 호출도 같다. 답할 화면이 없으면 이유와 함께 거절한다.
- SQL Server의 저장점은 도움이 되지 않는다: 트랜잭션을 롤백하는 오류는 저장점도 없앤다.

### 결과가 말하는 트랜잭션 (작업 1062)

- `transactionOpen`은 그 호출이 실행된 세션의 지금 상태다(`AgentSql.isSharedSessionTransactionOpen`, 창의 상태 줄과 같은 `QMUtils.getTransactionState`). PostgreSQL은 DB마다 공유 세션이 따로라 호출의 `database`로 세션을 찾는다. 상태를 알 수 없으면
  true다. 세션을 찾지 못하면 그 연결에서 에이전트가 쓴 공유 세션 가운데 하나라도 열려 있을 때 true다. 호출마다 표시를 적어 두지 않는다: 표시는 사용자가 커밋해도 남아 틀린 답이 된다.
- 호출을 시작할 때 열려 있던 사용자의 트랜잭션이 오류 뒤에 없으면, 서버가 롤백했거나 SQL이 끝냈고 커밋하지 않은 변경은 SQL이 커밋하지 않은 한 사라졌다고 말하고, 사용자에게 알리라고 한다. 성공한 호출(커밋하는 프로시저) 뒤에 없으면 호출 중에 끝났다고만 말한다.
  창에는 알리지 않는다([transactions.md](transactions.md) "기록과 서버가 다를 때"의 결정).
- 호출 중에 끝난 뒤 새 트랜잭션이 열렸으면 열려 있다고만 말한다.

### 확인한 결과

- PostgreSQL, 수동 커밋: 사용자의 `INSERT` 뒤에 없는 열, 없는 테이블, 중복 키, `DO` 블록의 0 나누기, `VACUUM`, 두 번째 행이 틀린 `insertRows`, `updateRows`, `deleteRows`, `importCsv`, 실패하는 `runLibraryQuery`, 시작한 뒤 0–1.5초의 `cancelQuery`를 실행. 매번 상태는 열린 트랜잭션, 문장 1개 그대로이고, `COMMIT`이 사용자의 행과 성공한 문장의 행을 저장했다. 커서와
  `SET LOCAL`은 다음 문장에서도 남는다. 자동 커밋에서 `BEGIN`으로 연 트랜잭션도 같다.
- PostgreSQL, 사용자의 트랜잭션이 없을 때: 실패한 문장, `SELECT`, `describeTable` 뒤에도 열린 트랜잭션이 보이지 않고 문장 수는 0이다.
- SQL Server, `XACT_ABORT OFF`에서 잰 오류: 형 변환 오류(245)와 이미 있는 이름으로 만드는 `CREATE TABLE`(2714)은 사용자의 트랜잭션을 롤백했다. 없는 열·테이블·프로시저, 중복 키, NULL, 0 나누기, 넘침, `RAISERROR`, `THROW`는 남겼다. 어느 오류가 날지 글로 알 수 없어 모두 묻는다.
- MariaDB: 오류가 난 문장만 취소되어 묻지 않는다.

### 한계

- MySQL·MariaDB는 교착 상태에서 트랜잭션 전체를 롤백한다. 문장의 잘못이 아니라서 묻지 않는다.
- 묻는 동안이나 물은 뒤에 사용자가 연 트랜잭션은 그 질문에 들지 않는다.
- SQL Server에서 에이전트의 `BEGIN TRAN`은 사용자의 트랜잭션 안에 한 단계를 더한다. 앱의 Commit과 Roll Back은 두 단계를 모두 끝낸다. 사용자가 직접 입력한 `COMMIT`은 한 단계만 끝내고, 창은 트랜잭션이 아직 열려 있다고 보인다.
- PostgreSQL 계열의 다른 서버는 확인하지 못했다(서버 없음).

## 단일 연결 연결의 읽기 도구 (작업 692, 2026-12-22)

### 목적

"단일 연결 사용"(`isForceUseSingleConnection`) 연결에서는 에이전트가 격리 문맥을 열 수 없어 쿼리 창과 같은 세션(공유 세션)에서 실행한다(위 "실행 문맥").
그 세션에는 에이전트의 읽기 전용 트랜잭션도, 끝에 롤백할 자기 트랜잭션도 없다(세션의 커밋 방식을 바꾸지 않는다: 사용자의 것이다). 그래서 읽기 도구의
보호는 글만 보는 분류기(`AgentSqlClassifier`) 하나였고, 쓰는 함수를 부르는 `SELECT`는 읽기로 통과해 사용자 세션에서 실제로 썼다. PostgreSQL
`runReadOnlySql` `SELECT chr_692.f_write()`(INSERT하는 SQL 함수)가 묻지 않고 실행되어 행을 넣었다. 보통 연결은 읽기 전용 트랜잭션이 막는다("cannot execute
INSERT in a read-only transaction").

### 결정 (사용자 결정 2026-12-22, 결정 항목 #95)

한계를 문서로만 알리지 않고, "단일 연결" 연결에서는 SQL을 보내는 에이전트의 읽기 도구를 모두 실행하지 않는다. 분류기를 더 엄격하게 하는 길(함수 호출이
든 `SELECT`를 거절)은 쓰지 않았다: 함수가 쓰는지는 글로 알 수 없고, 내장 함수와 사용자 함수를 가르는 목록은 늘 모자란다.

### 구조

- **한 곳의 규칙**: `AgentSql.run`이 격리되지 않은 문맥(공유 세션)에서 `Mode.READ_ONLY`와 `Mode.ROLLBACK` 호출을 아무것도 보내기 전에 거절한다
  (`AgentSql.sharedSessionReadRefusal`, `AIToolArgumentException`, 실행기 결과 `INVALID`). 모든 도구가 이 길을 지나므로 도구를 더해도 빠지지 않는다.
  전의 `ROLLBACK`만의 거절(롤백에 기대는 호출, 위 "공유 세션에서 롤백에 기대는 호출")은 이 거절에 들어갔다.
- **`Mode.METADATA`**: 드라이버 메타데이터 API와 연결 값(카탈로그, 스키마, 제품 이름)만 읽거나, 값을 묶은 시스템 뷰 고정 질의만 보내는 호출이다. 모델이나
  사용자의 글이 서버에 가지 않고 사용자 개체를 읽지 않으므로 사용자 함수가 돌 수 없다. 격리 문맥에서는 `READ_ONLY`와 같고, 공유 세션에서도 실행한다
  (앱의 메타데이터 읽기도 그 세션에서 한다). 공유 세션 기록(위 "공유 세션의 작업과 기록")은 이 호출의 읽기를 세지 않는다.
- **확인 요청 전의 거절**: 확인을 묻는 도구가 허락받은 뒤 거절되지 않도록 분류기(`AIToolAccessClassifier.classify`)에서 먼저 거절한다
  (`AgentSql.refuseSharedSessionRead`). 계획 도구 모두(`PlanTools.classify`의 처음), `runReadOnlySql`(`QueryTools.classify`), 읽기 쿼리의 `runLibraryQuery`
  (`LibraryTools.classify`), `exportData`와 그 연결에서 읽는 `copyTable`(`TransferTools`가 이 일로 분류기가 됨, 분류는 도구의 분류 그대로이고
  `getHighestAccess`도 도구의 분류). 거절 전에 데이터 소스를 물어, 연결할 때 단일 연결이 되는 연결(SQL Server MFA)은 실행기가 연결한 뒤 다시 분류할 때
  거절된다(위 "권한 분류를 정하는 때"). 분류기가 없는 읽기 도구(`sampleRows` 등, READ의 기본 정책은 묻지 않음)는 `AgentSql.run`이 거절한다. 사용자가
  그 도구에 "묻기" 규칙을 두었으면 확인한 뒤 같은 글로 거절된다.
- **거절 글**(`AgentSql.sharedSessionRefusal`의 형식, 다른 공유 세션 거절과 같음): `Refused, nothing ran: the agent's read, plan and export tools send
  no SQL on this connection. This connection uses one shared session (its "single connection" setting) that the user's query windows also use, so
  Chromite has no read-only transaction of its own there that it rolls back, and a statement that only looks like a read (a SELECT calling a function
  that writes) would change data in the user's session. Ask the user to run it in a query window, or run it with runSql (the user sees and confirms
  it). The metadata tools (listTables, describeTable, getObjectDdl and the like) still work.` 모델이 읽고 사용자는 도구 카드와 감사 기록에서 본다
  (화면 글이 아니라 다른 도구 오류처럼 영어, NLS 없음).
- **`validateSql`**: 서버 검사(EXPLAIN·NOEXEC)를 하지 않고 파서의 답(`type`, `parsed`, `readOnly`, `access`)만 준다. `serverNote`: `Not checked on
  the server: this connection uses one shared session (its "single connection" setting) that the user's query windows also use, and the agent's read
  tools send no SQL there. The fields above come from Chromite's own parser.` 공유 세션의 여러 문장 글을 막던 조건과 다른 `serverNote`의 공유 세션
  괄호는 지웠다(그 세션에서는 검사를 보내지 않으므로).
- **`runMonitoringChecks`**: 점검 대상이 단일 연결이면 그 쿼리를 실행하지 않고 `SKIPPED`, `reason`은 위 거절 글이다(읽기가 아닌 쿼리를 건너뛸 때와 같은 꼴).

### 도구별 결정

| 도구 | 공유 세션에서 | 이유 |
|---|---|---|
| `runReadOnlySql`, `sampleRows`, `countRows`, `profileColumns`, `compareQueryResults`(어느 쪽이든) | 거절 | 모델이 쓴 글이나 `where`·표 이름이 든 SQL을 보낸다 |
| `explainQuery`, `getActualPlan`, `comparePlans`, `whatIfIndex` | 묻기 전 거절 | 실제 계획은 문장을 실행하고, 예상 계획도 서버나 계획기가 닿는 함수를 평가할 수 있다(위 "MariaDB·MySQL 데이터 변경의 예상 계획", "드라이버 계획기의 예상 계획") |
| `runLibraryQuery`(읽기 쿼리), `runMonitoringChecks` | 거절 / 건너뜀 | 저장된 쿼리의 SQL을 보낸다 |
| `runLibraryQuery`(쓰기 쿼리) | 그대로(확인) | `runSql`과 같은 쓰기: 사용자가 보고 확인한다 |
| `exportData`, `copyTable`(공유 세션에서 읽는 원본) | 묻기 전 거절 | 모델이 쓴 SQL이나 표를 읽는다 |
| 진단 SQL 도구(`getServerInfo`, `listSessions`, `getBlockingChain`, `getTopQueries` 등 `DiagnosticSqlTool` 전부) | 거절 | 고정 SQL이지만 사용자 개체 이름·`database` 인수가 들어가고 도구마다 보내는 것이 달라 하나씩 증명하지 않았다 |
| `validateSql` | 서버 검사 없이 실행 | 파서의 답은 SQL을 보내지 않는다 |
| `listDatabases`, `listSchemas`, `listTables`, `describeTable`, `listRoutines`, `searchObjects`, `getObjectDdl`, `previewDdl` | 그대로(`METADATA`) | 드라이버 메타데이터와 앱의 개체 모델만 읽는다 |
| `testConnection`, `getCurrentDatabase`, `setCurrentDatabase` | 그대로(`METADATA`) | 제품 이름·버전, 카탈로그·스키마 같은 연결 값만 읽는다 |
| `killSession`의 열린 트랜잭션 확인 | 그대로(`METADATA`) | 세션 번호를 묶은 시스템 뷰 고정 질의(`sys.dm_exec_sessions`, `pg_stat_activity`, `INNODB_TRX`, `v$session`) |
| SQL Server 에이전트 작업 읽기(`listAgentJobs` 등) | 그대로 | `AgentSql.run`을 지나지 않고 앱의 모델이 메타 세션에서 고정 질의로 읽는다(에이전트 작업 창과 같음) |
| `runSql`, `runScript`, `insertRows`·`updateRows`·`deleteRows`, `importCsv`, `copyTable`(대상), `changeSchema`, `killSession`, 백업·복원 | 그대로(확인) | 쓰기는 사용자가 확인한다(공유 세션에서 쓰는 것이 목적) |
| `listConnections`, `getConnectionInfo`, `getTransactionStatus`, `cancelQuery`, `disconnect`, `commitTransaction`·`rollbackTransaction`, 편집기·라이브러리 목록·기록 도구 | 그대로 | SQL을 보내지 않거나 전부터의 공유 세션 규칙을 따른다 |

도구 설명은 바꾸지 않았다(토큰 변화 0). 거절 결과가 이유와 대신 할 일을 말한다.

### 확인 (작업 692, 2026-12-22)

origin/command 빌드(전)와 이 변경의 빌드(후)를 각각 빈 작업 공간·설정·데이터로 띄우고, 앱 안 시험 에이전트가 도구 실행기(`AIToolExecutor`, 채팅과 같은
길)로 도구를 불렀다. AI 제공자에는 연결하지 않았다. PostgreSQL 17 시험 서버에 연결 셋을 두었다: 보통 연결(PGN), "단일 연결" 연결(PGS, 연결 설정의
단일 연결을 켬), 쓰기를 읽는 증인 연결. 시험 개체는 `chr_692` 스키마의 표 `t`(2행), 표 `log`, `log`에 한 행을 넣고 1을 돌려주는 SQL 함수
`chr_692.f_write()`, Query Library 쿼리 둘(`SELECT chr_692.f_write() AS w`, `SELECT count(*) …`)이다. 호출마다 뒤에 증인이 `log`의 행 수를 읽었다.
확인을 묻는 호출은 표에 적은 대로 답했다. 끝에 스키마를 지우고 카탈로그에 없음을 확인했다.

| 도구(PGS, 단일 연결) | 전: 결과 / `log`에 쓴 행 | 후: 결과 / 쓴 행 |
|---|---|---|
| `runReadOnlySql` `SELECT chr_692.f_write()` | SUCCESS(`f_write` 1), 묻지 않음 / 1 | INVALID(위 거절 글), 묻지 않음 / 0 |
| `sampleRows`, `countRows`(`where chr_692.f_write() = 1`) | SUCCESS / 2, 2 | INVALID / 0 |
| `profileColumns` | SUCCESS / 0 | INVALID / 0 |
| `compareQueryResults`(`sqlA`가 함수 호출) | SUCCESS / 1 | INVALID / 0 |
| `explainQuery` 함수 호출 | SUCCESS(예상 계획) / 0 | INVALID / 0 |
| `getActualPlan` 함수 호출 | SUCCESS(실제 계획) / 1 | INVALID / 0 |
| `getActualPlan` `UPDATE` | INVALID(전의 롤백 거절 글) / 0 | INVALID(위 거절 글) / 0 |
| `comparePlans`(`actual=true`) | SUCCESS / 1 | INVALID / 0 |
| `whatIfIndex` | SUCCESS(hypopg 없음 안내) / 0 | INVALID / 0 |
| `validateSql` 함수 호출 | `serverChecked: EXPLAIN`, `serverValid: true` / 0 | 파서의 답과 `serverNote`(서버 검사 없음) / 0 |
| `runLibraryQuery`(함수 호출 쿼리) | SUCCESS / 1 | INVALID / 0 |
| `runMonitoringChecks`(두 쿼리) | 둘 다 실행 / 1 | 둘 다 `SKIPPED`(이유는 거절 글) / 0 |
| `exportData` 함수 호출 | 확인을 물음, 허용 → 파일 1행 / 1 | 묻지 않고 INVALID, 파일 없음 / 0 |
| `copyTable`(원본 PGS, 대상 PGN) | 확인을 물음(거부로 답함) / 0 | 묻지 않고 INVALID / 0 |
| `getServerInfo`, `listSessions` | SUCCESS / 0 | INVALID / 0 |

- 전: 읽기 호출 9개가 묻지 않거나(8개) 파일 쓰기로만 묻고(`exportData`) 사용자 세션에서 `f_write`를 불러 `log`에 11행을 썼다. 후: 0행.
- 그대로인 것(PGS, 전·후 같음): `testConnection`, `getCurrentDatabase`, `setCurrentDatabase`(같은 DB), `listTables`, `describeTable`, `getObjectDdl`,
  `previewDdl`, `getTransactionStatus`는 SUCCESS. `killSession`은 열린 트랜잭션 확인을 거쳐 확인을 물었다(거부로 답함). `runSql` `INSERT`는 확인을
  묻고 허용하면 행이 들어갔다(증인이 읽고 지움).
- 보통 연결(PGN, 전·후 같음): 함수를 부르는 `runReadOnlySql`·`sampleRows`·`getActualPlan`·`runMonitoringChecks`의 그 쿼리는 서버의
  "cannot execute INSERT in a read-only transaction"으로 끝나고 0행. 일반 읽기, `explainQuery`, `validateSql`(서버 검사), `runLibraryQuery`,
  `getServerInfo`, `listTables`는 SUCCESS, `exportData`는 확인 뒤 파일 2행, `getActualPlan` `UPDATE`와 `copyTable`은 확인을 물음.
- 빌드 전체 단위 시험 191개는 통과했다. 회귀 테스트는 요청되지 않아 추가하거나 실행하지 않았다.
- 확인하지 않은 것: 연결할 때 단일 연결이 되는 SQL Server MFA(시험 계정 없음, 코드 읽기: 분류기가 데이터 소스를 물어 실행기가 연결 뒤 다시 분류),
  PostgreSQL 밖의 DB(규칙은 `AgentSql.run` 한 곳이라 DB 종류와 상관없음), 수동 커밋 단일 연결.

### 남은 것

- 분류기가 없는 읽기 도구(`sampleRows`, `countRows`, `profileColumns`, `compareQueryResults`, 진단 SQL 도구)에 사용자가 "묻기" 규칙을 두면, 단일 연결에서
  확인한 뒤 거절된다(READ의 기본 정책은 묻지 않으므로 기본 설정에서는 생기지 않음). 분류기를 더하면 MCP 힌트·옵션 화면의 가장 높은 분류도 함께 다뤄야 해
  이번에는 하지 않았다.
- 단일 연결에서 읽기는 쿼리 창에서 하거나 `runSql`(확인)로 해야 한다. 진단 도구도 쓸 수 없다. 단일 연결을 강제하는 드라이버(위 "공유 세션에서 롤백에 기대는 호출"의 드라이버 목록)의
  에이전트 진단은 사용자가 쿼리 창에서 해야 한다.

## 비트 열의 값 (작업 932, 2026-12-27)

- 증상: MySQL·MariaDB의 `BIT(8)`·`BIT(64)`에 `insertRows`·`updateRows`·`importCsv`가 어떤 값을 넣어도 0이 저장되고 도구는 성공이라고 답했다. 그 열이 키이면 행을 찾지 못했다. `copyTable`의 `createTarget`은 같은 DB에서 `BIT(1)`,
  PostgreSQL과 SQL Server에서 참거짓 열을 만들어 값이 모두 0이 되었다.
- 원인: JDBC 형식 `BIT`을 모두 참거짓으로 보고 `1`과 `true`가 아니면 거짓으로 넣었다.
- 고침(`AgentValues.bindBits`): 정밀도가 1보다 크면 JSON의 수는 수로, 글자는 비트(`101`, `b'101'`, `0b101`)나 읽기 도구가 보여 주는 16진수(`0x05`)로 읽는다. 다른 글자와 너무 긴 비트는 거절한다. `BIT(1)`과 SQL Server `bit`은 전과 같다.
- `copyTable`은 MySQL·MariaDB에 `BIT(n)`을, 다른 DB에 글자 열을 만든다. 글자는 16진수(`0x05`)다. 작업 904는 소수의 형식만 데이터 전송과 맞추었다.
- 정수와 참거짓 열(작업 937): `BIGINT UNSIGNED`에 2^63 이상의 수를 넣는다. MySQL·MariaDB의 정수와 비트 열에 들어가지 않는 수는 거절한다: strict 모드가 아니면 서버가 가장 가까운 값을 저장하고 도구는 성공이라고 답했다. PostgreSQL `boolean`과 SQL Server `bit`에 주는 수는 0만 거짓이다. 전에는 1만 참이었다. MySQL·MariaDB의 `BIT(1)`은 0과 1만 받는다(작업 946). 참거짓 열에 주는 글자는 `true`, `false`, `yes`, `no`, `on`, `off`, `1`, `0`과 그 앞부분만 받고 나머지는 거절한다(작업 946). 전에는 `1`, `t`, `true`, `y`, `yes`가 아니면 거짓이 되었다. 까닭은 [swing-data-transfer.md](swing-data-transfer.md) "정수 열에 들어가지 않는 수".
- 확인(MySQL 8.4, MariaDB 11.8): 위 다섯 도구와 `deleteRows`(`BIT(64)` 키), 최댓값과 NULL, 맨 위 비트, PostgreSQL `bit(8)`에서 `BIT(8)`로.
- PostgreSQL의 `bit`과 `varbit`은 비트의 글(`0110`)과 JSON의 `true`, `false`, 1, 0을 받는다(작업 972). 다른 수는 거절한다: 10이 수인지 두 비트인지 알 수 없다.
- 남은 것: MySQL의 `BOOLEAN`(`TINYINT(1)`)에 JSON `true`를 주면 전처럼 오류다.

## 복사하고 내보내는 값 (작업 972, 2026-12-28)

- 증상: `copyTable`이 다른 값을 저장하고 성공이라고 답했다. 원인은 셋이다: 드라이버 객체의 `toString()`을 값으로 썼고, 이진 값을 읽기 도구가 보이는 글(`0x00ff`)로 바꿔 넘겼고, 만드는 열이 원본의 소수 초와 길이를 잃었다.
  `exportData`와 읽기 도구도 값을 같은 곳(`AgentJson.readObject`)에서 읽어 앞의 원인이 같다.

| 값 | 전 | 지금 |
|---|---|---|
| 이진 값 | SQLite·MySQL·MariaDB의 이진 열에 글 `0x00ff41`이 저장됨. PostgreSQL·SQL Server·Oracle은 오류 | 같은 바이트. 글 열에는 `0x00ff41` |
| PostgreSQL `xml`, Oracle `XMLTYPE`·`BLOB` | `org.postgresql.jdbc.PgSQLXML@…` | 값 |
| MySQL `JSON`(MariaDB 드라이버) | `0x7b2261…`, 읽기 도구와 JSON 파일은 오류 | JSON 글 |
| 시각의 소수부 `10:20:30.5` | `10:20:30` | `10:20:30.5` |
| PostgreSQL `timetz` `10:20:30-03:30` | 앱의 시간대로 옮긴 `22:50:30`. 오프셋이 없음 | 그대로. 다른 DB에는 글 열을 만듦 |
| MySQL·MariaDB `TIME` `100:20:30.5`, `-10:20:30.5` | `04:20:30`, `13:39:29` | 그대로. 하루의 시각만 받는 대상은 거절 |
| PostgreSQL `time` `24:00:00` | `00:00:00` | 그대로(PostgreSQL·MySQL·MariaDB). 다른 대상은 거절 |
| MySQL·MariaDB `YEAR` 2007 | `2007-01-01` | 2007 |
| MySQL·MariaDB의 달력에 없는 날짜 `2026-00-10`, `0000-00-00`, `2026-02-31`(작업 1113) | `2025-12-10`, NULL, `2026-03-03`. 읽기 도구도 | 그대로. 키로도 쓴다. 받지 않는 대상은 거절([mysql-zero-dates.md](mysql-zero-dates.md)) |
| 빈 글 | NULL | 빈 글. 이진 열에는 0바이트(SQLite는 빈 글, 작업 1003). Oracle은 빈 글을 NULL로 저장한다 |
| 이진 열로 가는 글(작업 1012) | Oracle은 16진수로 읽어 '12'가 `0x12`. PostgreSQL·SQL Server는 거절 | 그 글의 UTF-8 바이트. 수는 그 숫자 글의 바이트다(12는 `0x3132`, SQLite의 `BLOB` 열에는 수 그대로). `hierarchyid`처럼 고유한 글이 있는 형식은 전과 같다 |
| 글 열에 넣는 0시 | `2024-02-29 00:00:00.0` | `2024-02-29 00:00:00` |
| PostgreSQL `money` | 천 단위 쉼표가 있으면 오류 | 서버가 쓰는 글 `$1,234.56`. 다른 DB에는 글 열을 만듦 |
| MySQL·MariaDB에 만드는 시각 열 | `DATETIME`, `TIME`: 소수 초를 버리거나 반올림 | `DATETIME(6)`, `TIME(6)`. 같은 DB에서는 원본의 자릿수 |
| `BIGINT UNSIGNED` 2^63 이상 | SQLite에서 가까운 실수, 다른 DB는 오류 | 다른 DB에 `DECIMAL(20)`(Oracle `NUMBER(20)`)을 만듦. SQLite는 거절 |
| PostgreSQL `bit(1)` | 글 열과 CSV에 `true` | `1`. 읽기 도구도 `bit(4)`처럼 비트의 글로 보인다 |
| 여러 비트의 열(PostgreSQL `bit(n)`·`varbit`, MySQL·MariaDB `BIT(n)`)을 숫자 열로(작업 1115) | PostgreSQL의 비트 `1010`이 수 1010, MySQL·MariaDB의 비트는 오류 | 비트가 뜻하는 수 10. 숫자 열보다 크면 거절. 빈 `varbit`는 NULL. Oracle의 `BINARY_FLOAT`, `BINARY_DOUBLE`도 숫자 열 |
| SQL Server `time(7)`에 넣는 `10:20:30.1234567` | `10:20:30.1233333`: 드라이버가 `datetime`으로 보냄 | 그대로 |
| SQL Server `sql_variant` 안의 수와 이진 값 | 글이 됨 | 같은 형식 |

- 전에 오류이던 것도 옮긴다: 참거짓을 MySQL·MariaDB·Oracle로, 같은 DB 사이의 PostgreSQL `xml`·`bit`·배열, SQL Server `varbinary(max)`·`nvarchar(max)`·`money`·`uniqueidentifier`·`hierarchyid`, Oracle `RAW`.
- `insertRows`·`updateRows`·`importCsv`도 PostgreSQL `xml`·`money`·`timetz`·`bit`·배열, MySQL `YEAR`와 하루를 넘는 `TIME`을 받는다. `importCsv`의 빈 칸은 전처럼 NULL이다: CSV에는 둘의 구별이 없다.
- `exportData`의 JSON 파일은 이진 값을 64바이트에서 자르지 않는다. 긴 글이 있는 테이블(SQL Server `xml`, MySQL `TEXT`, Oracle `CLOB`)을 JSON으로 내보낼 때 메모리가 모자라 실패하지 않는다: 읽기 전에 1GB를 잡았다.
- 확인: 원본 PostgreSQL 22개, SQL Server 15개, MySQL·MariaDB 17개, Oracle 14개, SQLite 7개 형식을 여섯 대상의 새 테이블과 글 열에 넣고 서버에서 읽었다. 120,000바이트의 이진 값, CSV와 JSON 파일.
- 남은 것:
  - Oracle은 길이가 0인 이진 값을 NULL로 저장한다.
  - 다른 DB의 숫자, 날짜, 참거짓 열로 가는 빈 글(SQLite의 숫자 열에는 있을 수 있다)은 전처럼 NULL이 된다. `geometry`, `hierarchyid`처럼 드라이버만 이진이라고 하는 열도 같다.
  - Oracle 사이의 `INTERVAL` 열은 서버가 거절한다. SQL Server의 `rowversion`은 이미 있는 `rowversion` 열에는 들어가지 않고, `createTarget`은 `binary(8)` 열을 만든다([swing-data-transfer.md](swing-data-transfer.md) "rowversion의 복사").

## 배열과 객체 (작업 1257, 2026-12-29)

읽기 도구와 JSON 파일은 배열을 JSON 배열로 쓴다. 26.5.1까지 PostgreSQL 배열의 요소는 드라이버의 객체(`getArray`)로 읽어 같은 형식의 열과 달랐다.

| 값 | 전 | 지금 |
|---|---|---|
| PostgreSQL `time[]`, `timetz[]`의 `01:02:03.123456+05:30` | `01:02:03` | 그대로 |
| 배열의 배열 `{{1,2},{3,NULL}}` | `["[Ljava.lang.Integer;@…", …]` | `[[1,2],[3,null]]` |
| `NaN`이 든 `numeric[]`, `money[]`, `bit(3)[]` | 질의 전체가 실패 | 열의 값과 같은 글 |
| Oracle 객체, VARRAY 안의 객체 | `oracle.sql.STRUCT@…` | 속성의 배열 `[1,"x",null]`. 이름은 형식의 정의에 있다 |

- `AgentJson.readPostgreSQLElements`가 배열의 결과 집합에서 요소를 열처럼 읽는다(`readObject`). 그래서 날짜, 무한대, 비트, XML의 규칙이 열과 같다. H2 배열은 [bc-dates.md](bc-dates.md) "H2".
- Oracle의 VARRAY는 전에도 값이 맞았다: 수, 글, 날짜, `TIMESTAMP(9)`, 시간대가 있는 시각, `RAW`, VARRAY의 VARRAY. MySQL, MariaDB, SQL Server, SQLite에는 배열 형식이 없다.
- 남은 것: `exportData`의 CSV는 Oracle의 VARRAY와 객체를 드라이버 객체의 이름(`oracle.sql.ARRAY@…`)으로 쓴다. PostgreSQL 배열은 서버의 글이다.

## H2의 JSON과 ROW (작업 1414, 2027-01-02)

`sampleRows`, `runReadOnlySql`과 그 밖의 읽기 도구, `exportData`(CSV, XLSX, JSON)가 H2의 값을 드라이버의 객체로 보였다. 모델은 그 값을 읽을 수 없었다.

| H2의 값 | 26.6.0까지 | 지금 |
|---|---|---|
| `JSON` | `0x7B2261223A…` | `{"a":[1,"x"]}` |
| `ROW(a INT, b VARCHAR)` | `rs72: org.h2.result.SimpleResult@…` | `ROW (1, 'x')`. 결과 표와 같은 글 |
| `UUID`(읽기 도구와 JSON 파일) | `0x0B8CD5A7…` | `0b8cd5a7-1f0c-…`. CSV와 XLSX는 전부터 이렇게 썼다 |
| `NaN`이나 무한대가 있는 `DECFLOAT` | 질의 전체가 실패 | `"NaN"`, `"-Infinity"`. XLSX의 칸은 다른 `NaN`처럼 `#NUM!` |
| `JSON`, `ROW`, `DECFLOAT`의 배열 | 위와 같음 | 요소마다 위의 글 |

- `AgentJson.readShownObject`가 글로 바꾼다. `copyTable`은 대상 열에 맞춰 바꾸므로 드라이버의 객체가 필요하고, 전처럼 `readObject`를 쓴다.
- 행의 글은 결과 표의 처리기(`H2RowValueHandler.getRowText`)가 만든다. 그래서 `model.ai.tools`가 `ext.h2`를 쓴다.
- 긴 값: 읽기 도구는 다른 글처럼 한 칸을 글자 수 한도로 자르고 `truncated.cells`에 센다. 전에는 바이트라서 64바이트만 보였다. XLSX는 32,767자에서 자르고 답이 말한다. CSV와 JSON 파일은 전부 쓴다.
- PostgreSQL의 복합 형식은 전부터 서버의 글(`(1,"x y")`)이고 세 도구가 같다. 바꾸지 않았다.
- H2의 기하도 결과 표와 같은 글이다(작업 1420): `SRID=4326;POINT (1 2)`, `POINT Z(1 2 3.5)`. 배열의 요소도 같다. 26.6.0까지는 SRID, Z, M이 말없이 빠졌다. 그래서 이 글을 `insertRows`나 `importCsv`로 다시 넣으면 같은 값이다.

## 이름이 따옴표째인 열 (작업 979, 2026-12-29)

`insertRows`, `updateRows`, `deleteRows`, `importCsv`, `copyTable`은 열 이름을 사용자가 친 이름처럼 SQL에 썼다. 그래서 이름이 따옴표째 `"v"`인 열의 값이 열 `v`로 갔고, 답은 성공이었다. 26.5.1까지 전용
드라이버의 연결에서도 그랬다. 이제 도구가 아는 열 이름은 서버가 준 이름이므로 `SQLDialect.getQuotedObjectName`으로 쓴다.

서버의 이름이 그대로인지 모르는 연결(Generic 드라이버)에서 열 `v`도 있으면 `"v"`를 첫 문장 전에 거절한다(`AgentValues.TableColumns.column`). `profileColumns`는 그 열에 오류를 적고 다른 열은 그대로 센다.

테이블 이름과 DDL 도구의 이름은 모델이 친 이름이라 바뀌지 않았다: `"v"`는 `v`다.

## 이진 열에 주는 글 (작업 989, 2026-12-28)

- 증상: `insertRows`·`updateRows`·`importCsv`가 MySQL·MariaDB·SQLite의 이진 열에 `0x00ff`를 여섯 글자로 저장하고 성공이라고 답했다. CSV로 내보낸 테이블을 다시 넣으면 이진 값이 모두 바뀌었다.
  PostgreSQL과 SQL Server는 오류였고, 읽기 도구가 보인 이진 키로는 어느 DB에서도 행을 찾지 못했다.
- 규칙(`AgentValues.parseBytes`): 이진 열의 글은 `0x`와 짝수 개의 16진수(대소문자 모두)이고 그 바이트를 뜻한다. `0x`만 있으면 0바이트다. 다른 글, 수, 참거짓은 이 형식을 알려 주며 거절한다. 키도 같다.
  PostgreSQL의 `\x00ff`도 거절한다. 전에도 오류였다.
- 읽기 도구가 64바이트에서 자른 `0x…...`는 값의 앞부분일 뿐이라 저장하지도, 키로 쓰지도 않는다.
- `importCsv`의 빈 칸은 NULL이다. `insertRows`의 빈 글은 거절한다.
- 예외:
  - Oracle은 `0x` 없는 16진수도 전처럼 받는다: 서버가 이진 열의 글을 언제나 16진수로 읽어 잘못 저장될 값이 없다. 자릿수가 홀수이면 앞에 0을 붙인다(`0ff` → `00FF`).
  - SQL Server의 `hierarchyid`처럼 드라이버만 이진이라고 하는 형식은 서버의 글(`/1/`)도 받는다. 형식의 이름으로 가린다.
  - SQLite의 형식 없는 열은 어떤 글이든 그대로 받는다. 이름에 `BLOB`이나 `BINARY`가 있는 열만 이진 열이다.
  - SQLite의 이진 열에는 글과 수도 있을 수 있어, 그런 키로도 행을 찾는다. `0x00ff`는 바이트와 글로 함께 찾는다(아래 "SQLite의 섞인 열").
- `copyTable`은 이 규칙을 쓰지 않는다: 글 열을 이진 열로 옮기면 글자가 그대로 간다.
- 확인: 여섯 DB의 이진 형식에 글 17가지를 넣고 읽었다. 키로 고치고 지우기, CSV, 잘린 값.

## SQLite의 섞인 열 (작업 997, 2026-12-28)

- SQLite의 열에는 형식이 다른 값이 섞여 있을 수 있다. 전에는 결과의 첫 행이 바이트이면 그 열의 다른 행도 바이트로 보였다: 글 `abc`는 `0x616263`, 수 `7`은 `0x37`. 그 값을 키로 주면 행을 찾지 못했다.
  `BLOB` 열만이 아니라 `TEXT`, `INTEGER`, 형식 없는 열도 같았다. `CLOB` 열은 첫 행이 글이면 바이트가 깨진 글로 보였다.
- 원인: SQLite의 드라이버는 열의 JDBC 형식을 지금 행의 값으로 말하는데, 첫 행에서 한 번만 물었다.
- 고침(`AgentJson.readRows`): 행마다 형식을 묻는다. `exportData`와 `copyTable`은 전부터 칸마다 읽었다.
- `format="arrays"`의 열 목록에 있는 형식 이름은 첫 행의 것이다.
- 확인: `BLOB`, `TEXT`, `CLOB`, `INTEGER`, `DATE`, `BOOLEAN`, 형식 없는 열에 글, 수, 바이트, 빈 글, 빈 바이트를 넣고 첫 행을 셋으로 바꿔 가며 읽었다. `sampleRows`와 `runReadOnlySql`이 같다. 글, 수, 바이트를 보인 값으로 찾는다.
- 키(작업 1006): 바이트 `x'37'`과 글 `0x37`은 둘 다 `0x37`로 보인다. `updateRows`와 `deleteRows`는 SQLite의 어느 열에서나 `0x37`인 키를 바이트와 글로 함께 찾는다(`IN (바이트, 글)`).
  - 한 행만 맞으면 그 행을 바꾼다. 전에는 `BLOB`이 아닌 열의 바이트는 0행이거나 오류였다.
  - 두 행이 모두 맞으면 아무것도 바꾸지 않고 까닭을 말한다. 전에는 `BLOB` 열은 바이트의 행, `TEXT` 열은 글의 행이 바뀌어 다른 행을 고치거나 지울 수 있었다.
  - 바이트를 64바이트에서 자른 `0x…...`로는 찾지 않는다.

## MariaDB의 uuid 열 (작업 996, 2026-12-28)

- 증상: `insertRows`·`updateRows`·`deleteRows`·`importCsv`·`copyTable`이 MariaDB `uuid` 열의 값을 모두 거절했다(`Could not convert […] to 1111`). NULL만 들어갔다.
- 원인: MariaDB 드라이버는 `uuid`를 `Types.OTHER`라고 알려 주면서 값을 그 형식으로 묶지는 못한다.
- 고침(`AgentValues.getMySQLType`): 글로 묶어 서버가 읽게 한다. 틀린 글은 서버가 거절한다.
- `inet4`, `inet6`, `json`은 결과의 메타데이터에서 글 형식이라 전부터 되었다. 드라이버가 테이블 정보(`getColumns`)에서만 `OTHER`라고 하고, 행 도구는 그것을 쓰지 않는다.

## 시간대가 있는 시각 (작업 936·957, 2026-12-28)

- 증상: PostgreSQL `timestamptz` 열에 `2026-12-28T10:20:30Z`를 넣으면 세션 시간대의 10:20:30이 저장되었다(서울이면 9시간 이른 순간). 1908년 전의 값은 읽은 글을 키로 주면 0행이고, `copyTable`과 `importCsv`에서 32분 밀렸다.
- 원인: 드라이버가 `timestamp`와 `timestamptz`의 JDBC 형식을 같다고 하여(`TIMESTAMP`), 오프셋을 버리고 시간대 없는 시각을 보냈다.
- 고침(`AgentValues.toOffsetDateTime`): 형식 이름으로 `timestamptz`를 가려 순간으로 묶는다. 오프셋이 없는 글은 앱의 시간대로 읽는다. 읽기 도구가 이 열을 앱의 시간대로 보이기 때문이다. `SET TIME ZONE`으로 세션의 시간대를 바꾼 연결에서도 같다.
- **MySQL·MariaDB `TIMESTAMP`**(작업 957)도 순간을 저장한다. 오프셋이 있는 글은 세션 시간대의 벽시계 시각으로 바꿔 넣는다(`toSessionTime`). 전에는 `10:20:30+02:00`이 세션 시간대의 10:20:30이 되었다.
  세션 시간대는 서버만 안다(`SYSTEM`일 수 있고 드라이버가 바꿀 수도 있다). 그래서 같은 연결에서 `FROM_UNIXTIME`으로 묻는다. 형식의 범위(1970년부터) 밖의 순간은 거절한다.
  서머타임이 끝나며 두 번 있는 시각은 서버가 앞의 것을 저장하므로, 뒤의 순간을 주면 거절한다. 오프셋이 없는 글은 세션 시간대의 시각이다.
- **SQL Server `datetimeoffset`**(작업 977)의 오프셋 없는 글도 앱의 시간대로 읽고 그 오프셋을 붙여 보낸다. 전에는 서버가 `+00:00`으로 읽었다.
- 오프셋이 없는 글은 옵션에 정한 타임스탬프의 시간대가 아니라 언제나 앱의 시간대다(작업 977). 읽기 도구가 그 시간대로 보이고, 도구에 준 글의 뜻이 화면 설정에 달리지 않게 한다. 두 번 있는 시각은
  칸과 파일처럼 앞의 순간이다([date-input.md](date-input.md) "순간을 담는 열").
- **Oracle `TIMESTAMP WITH (LOCAL) TIME ZONE`**(작업 957, `bindOracleInstant`)은 읽기 도구가 보인 글(`2026-12-28 10:20:30.0 +9:00`, `… Asia/Seoul`)과 ISO 8601을 받는다. 전에는 서버가 글을 세션의
  형식으로 읽어 거의 모두 거절했고 `importCsv`와 `copyTable`이 실패했다. `WITH TIME ZONE`은 지역 이름을 지킨다.
  지역에 두 번 있는 시각은 읽기 도구가 오프셋으로 보인다(`01:30:00.0 -04:00`). 지역 이름으로는 두 순간이 같은 글이라, 지역 이름으로 준 그런 시각은 거절한다. 그래서 그 값은 옮긴 뒤 순간은 같고 지역 이름은 오프셋이 된다.
- **PostgreSQL의 무한대**(작업 957)는 `infinity`와 `-infinity`로 보이고 같은 글을 받는다. 전에는 `8994-08-17` 같은 날짜로 보였다. 다른 DB의 열은 거절한다. 9999년 뒤의 `date`도 연도를 자르지 않는다(`5874897-12-31`).
- **`DATE` 열**(작업 957)은 날짜 뒤에 0시인 시각까지만 받는다(`2024-02-29 00:00:00.0`). 다른 시각과 뒤에 붙은 글(`2024-02-29abc`)은 거절한다. 전에는 앞 10자만 읽고 나머지를 버렸다. `copyTable`이 시각이 있는 값을 `DATE` 열에 넣을 때도 같다.
- MySQL·MariaDB와 SQL Server는 기원전 날짜를 거절한다(작업 957). 드라이버가 서기 날짜로 넣었다.
- 시간대가 없는 열(`timestamp`, MySQL `DATETIME`, Oracle `DATE`)에 주는 오프셋은 버리고 벽시계 시각을 넣는다. `copyTable`은 원본 열의 순간을 앱의 시간대의 시각으로 넣는다(작업 1353).
- 앱의 시간대에 없는 시각(서머타임이 건너뛴 02:30)과 1582년 10월 5~14일(작업 983)은 옮기지 않고 읽고 넣는다. 오프셋 없이 `timestamptz`나 Oracle의 시간대가 있는 열에 주면
  거절한다([missing-times.md](missing-times.md) "Agent 도구").
- 남은 것:
  - PostgreSQL `timestamptz`의 글에는 오프셋이 없다. 앱의 시간대에 서머타임이 있으면 두 번 있는 시각의 두 순간이 같은 글로 보인다.
  - MySQL 연결의 드라이버 속성 `preserveInstants`를 켜면 읽은 `TIMESTAMP`의 글이 앱의 시간대라서, 그 글을 키로 주면 행을 찾지 못한다. 오프셋이 있는 글은 이 설정에서도 맞는 순간을 저장한다.
  - Oracle 세션의 시간대가 앱의 시간대와 다르면 1908년 전의 `WITH LOCAL TIME ZONE` 값은 글로 옮길 때 지방 평균시만큼 밀린다.

## copyTable이 만드는 수와 시각의 열 (작업 904, 2026-12-29)

- 증상(26.5.1까지, 26.5.1은 코드로 확인): `createTarget`으로 다른 종류의 DB에 새 테이블을 만들면 소수가 정수로 반올림되고 도구는 성공이라고 답했다. PostgreSQL `numeric`과 `numeric(50,20)`, Oracle `NUMBER`와
  `FLOAT`이 MySQL·MariaDB·SQL Server에서, `DECIMAL(65,30)`이 SQL Server와 MariaDB(MySQL에서)에서 그랬다. 1234.56789가 1235, 1.5가 2, 0.1이 0이 되었다.
- 원인: 도구가 자기 형식 표를 썼고, 자릿수를 모르거나 38자리를 넘는 소수를 자릿수 없는 `DECIMAL`로 만들었다. 그 형식은 MySQL에서 `DECIMAL(10,0)`, SQL Server에서 `DECIMAL(18,0)`이다.
- 고침(`CopyTypes`): 소수의 형식은 데이터 전송의 대응(`DBStructUtils.mapTargetDataType`)에서 얻는다([swing-data-transfer.md](swing-data-transfer.md) "정밀도 없는 수").
  - 자릿수가 없는 소수는 MySQL·MariaDB `DECIMAL(65,30)`, SQL Server `decimal(38,18)`, PostgreSQL `numeric`, Oracle `NUMBER`, SQLite `NUMERIC`, H2 `DECFLOAT`이 된다.
  - 대상이 자릿수를 다 담지 못하는 소수(SQL Server로 가는 `DECIMAL(65,30)`)도 그렇게 만든다. 자릿수를 38로 자른 `decimal(38,30)`보다 정수 자리가 많이 남는다.
  - 소수 자릿수가 음수이거나 정밀도보다 큰 Oracle 형식은 같은 값을 담는 형식이 된다: `NUMBER(10,-2)`는 `(12,0)`, `NUMBER(2,5)`는 `(5,5)`.
- **담지 못하는 수는 테이블을 만들기 전에 거절한다.** 규칙은 데이터 전송과 같다(`DBStructUtils.isNumberHeld`): 정수 자리가 모두 들어가고 유효 숫자가 15자리 이상 남아야 한다. NaN과 무한대는 새 열의 형식이 담을 때만 받는다(아래 "NaN과 무한대").
  오류가 행, 열, 값, 형식을 말하고, 맞는 형식의 테이블을 먼저 만든 뒤 `createTarget` 없이 복사하라고 한다. 행을 모두 읽은 뒤에 테이블을 만들므로 미리 볼 수 있다.
- 15자리 이상 남기고 끝을 반올림한 수와 초의 소수 자리를 잃은 시각이 있으면 답의 `note`가 열과 개수를 말한다. PostgreSQL, MySQL, MariaDB는 초의 소수 6자리, SQL Server는 7자리까지 담는다.
  Oracle에는 6자리가 넘으면 `TIMESTAMP(9)`로 만든다.
- Oracle끼리: `FLOAT`(ORA-01727)과 `INTERVAL`(ORA-00902) 열이 있으면 테이블을 만들지 못했고, `TIMESTAMP(9)`는 6자리가 되었다. 드라이버가 자릿수와 이름을 다르게 말하기 때문이다.
- 다른 형식은 전처럼 도구의 표에서 고른다. 데이터 전송이 고르는 형식(json, uuid, 시간대가 있는 시각)의 값은 전송의 값 처리기가 만드는데, 도구는 글로 읽어 JDBC로 바로 넣는다.
- 그대로 둔 것
  - 있는 테이블에 복사할 때는 서버가 열의 자릿수로 반올림한다. 사용자가 고른 형식이다.
  - SQLite의 `DECIMAL(10,2)`처럼 자릿수를 지키지 않는 원본 열의 값이 새 열에 들어가지 않으면 거절한다.

## SQLite에서 옮기는 수 열 (작업 1406, 2027-01-02)

- 증상(26.6.0까지): `createTarget`으로 SQLite의 테이블을 다른 DB에 복사하면
  - `REAL`과 `FLOAT` 열이 4바이트 실수 열이 되어 1.123456789012345가 1.1234568이 되고, 도구는 성공이라고 답했다(PostgreSQL, SQL Server, Oracle).
  - 첫 행이 정수인 `DECIMAL` 열이 정수 열이 되고, 뒤의 행에 소수나 큰 정수가 있으면 복사를 거절했다. MySQL, MariaDB, Oracle에는 빈 테이블이 남았다.
  - 첫 행이 1인 `BOOLEAN` 열의 2가 PostgreSQL과 SQL Server에서 참이 되었다.
- 원인: SQLite는 값마다 형식이 다르고, 드라이버는 첫 행의 형식을 열의 형식이라고 말한다. 8바이트 실수의 이름도 다른 DB의 4바이트 실수와 같다.
- 고침(`CopyTypes.getSQLiteNumberType`): 행을 모두 읽은 뒤에 모든 값을 담는 형식을 고른다.
  - 실수만 있거나 선언이 실수인 열은 대상의 8바이트 실수가 된다. 소수가 있는 `DECIMAL`·`NUMERIC` 열과, 실수와 2^53을 넘는 정수가 함께 있는 열은 십진수가 된다.
  - 정수만 있는 열은 선언과 관계없이 전처럼 정수 열이 되고, 값이 넘치면 더 큰 정수가 된다.
  - 수의 열에 글이나 바이트가 섞여 있으면 테이블을 만들기 전에 거절하고 행과 열을 말한다.
- SQLite끼리는 전처럼 선언된 형식을 쓴다. 데이터 전송은 첫 행이 아니라 선언된 형식을 본다([sqlite-type-mapping.md](sqlite-type-mapping.md)).

## SQL Server의 varchar 열 (작업 1059, 2026-12-29)

- 증상(26.5.1까지): `insertRows`, `updateRows`, `importCsv`, `copyTable`이 SQL Server의 `varchar`, `char`, `text` 열에 그 코드 페이지에 없는 글자를 `?`로 저장하고 성공이라고 답했다.
- 고침(`AgentValues.checkText`): 데이터 전송과 그리드가 쓰는 확인(`SQLServerDataSource.checkCodePage`, [swing-data-transfer.md](swing-data-transfer.md) "SQL Server varchar 열의 글자")을 부른다.
  글의 길이처럼 첫 행을 쓰기 전에 모든 행을 보므로, 거절하면 저장된 행이 없다. 오류는 행, 열, 글자, 값을 말한다.
- 열의 정렬 규칙은 `sys.dm_exec_describe_first_result_set`에 묻는다. 뷰, 동의어, 다른 DB의 테이블도 된다. SQL Server 2012보다 오래된 서버에는 없어 전처럼 저장한다.
- `runSql`과 `runScript`는 모델이 쓴 문장을 그대로 보내므로 보지 않는다. 일반 드라이버로 연결한 SQL Server도 보지 않는다.

## 내보내는 파일의 형식 (작업 1060, 2026-12-29)

- 증상(26.6.0까지): `exportData`에 `format: "json"`을 주면 `.json` 파일에 CSV를 쓰고 성공이라고 답했다. 인수의 이름은 `fileFormat`이고, 실행기는 모르는 인수를 무시했다(작업 1080부터 거절한다, "모르는 인수").
- 고침: `fileFormat`이 없으면 파일의 확장자(`.csv`, `.json`, `.xlsx`)로 형식을 고르고, 다른 확장자면 전처럼 CSV를 쓴다. 준 형식과 이 세 확장자가 다르면 거절한다.

## PostgreSQL의 enum 열 (작업 1061, 2026-12-29)

- 증상: `insertRows`, `updateRows`, `importCsv`, `copyTable`이 enum 열에 쓰지 못했다(42804, "column is of type … but expression is of type character varying").
- 원인: 드라이버가 enum의 JDBC 형식을 `VARCHAR`라고 하여 글을 `varchar`로 보냈고, 서버는 그것을 enum으로 바꾸지 않는다.
- 고침(`AgentValues.getPostgreType`): 드라이버가 `VARCHAR`라고 하는 형식 가운데 `varchar`, `text`, `name`이 아닌 것은 형식 없는 글로 보내 서버가 읽게 한다. 없는 값은 서버가 거절한다.

## 수로 담는 참과 거짓 (작업 1062, 2026-12-29)

- 증상: `insertRows`와 `updateRows`가 JSON의 `true`와 `false`를 MySQL·MariaDB의 `BOOLEAN` 열에 넣지 못했다("Value 'true' does not fit column type -6"). 그 열은 `TINYINT(1)`, 곧 수의 열이다.
- 고침(`AgentValues.bind`): `copyTable`이 읽은 참·거짓처럼, 수의 열에는 1과 0으로 넣는다. 따옴표로 묶은 글 `"true"`는 전처럼 거절한다.

## SQLite의 기본 키 (작업 1081, 2026-12-29)

- 증상: `describeTable`이 SQLite 기본 키의 열을 `a COLLATE NOCASE DESC`처럼 정렬 규칙을 붙여 말하고, 주석에 적힌 `PRIMARY KEY (v)`를 키라고 했다.
- 원인: 드라이버의 `getPrimaryKeys`가 `CREATE TABLE`의 글을 잘라 읽는다.
- 고침(`AgentValues.readSQLiteKey`): `pragma_table_xinfo`가 말하는 열과 순서를 쓴다. `updateRows`와 `deleteRows`가 고유 키를 확인할 때도 같다. 키의 이름은 전처럼 드라이버가 말한 것이다.

## 모르는 인수 (작업 1080, 2026-12-29)

- 증상(26.6.0까지): 실행기는 도구에 없는 인수를 무시했다. 모델이 이름을 틀리면 그 인수 없이 기본값으로 실행되고 성공이라고 답했다.
- 고침(`AIToolExecutor.checkArguments`): 모든 도구가 자기에게 없는 인수를 거절한다(INVALID, 묻기 전). 오류가 비슷한 이름과 그 도구의 인수를 모두 말하므로 모델이 다시 부를 수 있다. 값이 null인 인수는 전처럼 무시한다.
  26.2.0에서 없앤 옛 이름(`maxRows`)도 거절한다. 전에는 기본값으로 실행했다.
- 자기 인수를 덤으로 보내는 MCP 클라이언트는 도구를 쓰지 못하게 된다. 그런 클라이언트가 있는지는 확인하지 않았다.

## 설계 결정과 이유

- **확장점 하나, 레지스트리 하나**: 새 도구도 기존 `com.seizia.chromite.ai.function`에 등록해 채팅과 MCP가 같은 목록을 본다. 분류를 위해 `access`, `writes` 속성만 더했다.
- **정책은 실행기 한 곳**: 기존 채팅의 "항상 허용/묻기"(`AIFunctionAllowMode`)는 함수별 전역 설정이라 연결별·분류별 정책을 담지 못한다. 새 도구는
  `defaultAllowMode`를 기본값(ALWAYS_ALLOW)으로 두어 이전 흐름이 다시 묻지 않게 하고, 실행기의 정책이 유일한 판정이 되게 했다.
- **진단은 SQL 자원 + 얇은 Java**: 상태·성능 도구 대부분은 DB 종류별 시스템 뷰 쿼리다. SQL을 `diag/<도구>.sql`의 DB 종류별 블록으로 두고
  공통 실행기(`DiagnosticSqlTool`)가 읽기 전용 보호, 매개변수 묶기, JSON 변환, 권한 오류 안내를 한다. 해석이 필요한 것(실행 계획 XML, 교착 상태 그래프,
  블로킹 트리, 줄 번호)만 Java 후처리를 둔다. DB 종류를 더할 때 SQL 블록만 더하면 된다.
- **계획은 DB 원래 형식에서 직접**: 모델의 `DBCQueryPlanner` 노드는 DB마다 속성이 달라 실제 행·경고·누락 인덱스·매개변수 컴파일 값이 빠진다. SQL Server는
  `SHOWPLAN_XML`/`STATISTICS XML`, PostgreSQL은 `EXPLAIN (FORMAT JSON)`을 직접 읽어 공통 노드 형식으로 바꾼다. 다른 DB는 계획기 노드로 대신한다.
- **에이전트 전용 격리 문맥**: 위 "실행 문맥".
- **데이터 전송은 간단한 자체 구현**: Swing 마법사의 데이터 전송 모델(`DataTransferSettings`, 처리기 노드 설정)은 화면 설정이 많아 도구 인수로 옮기기 어렵다.
  도구는 JDBC로 읽고 CSV·JSON(직접)·XLSX(Apache POI)로 쓰며, 넣기는 값 처리기로 형식을 맞춘다. 큰 전송은 마법사를 쓰라고 안내한다.
- **Query Library는 파일을 직접 읽음**: 라이브러리 저장소 클래스는 Swing 번들 안(`QueryLibrary`, `QueryLibraryFile`)에 있다. 모델 번들이 Swing에 의존할 수 없고,
  다른 에이전트가 Query Library 창을 고치는 중이라 옮기지 않았다. 도구는 같은 설정(`com.seizia.chromite.ui.swing` 설정 `queryLibrary.roots`, 기본
  `<작업 공간>/QueryLibrary`)과 같은 머리말 형식을 읽기만 한다. 2단계 이후 저장소를 모델 번들로 옮기면 이 읽기 코드를 지운다(위험 목록).
- **AI 비밀만 OS 보안 저장소로**: 작업 공간 전역 비밀 컨트롤러를 바꾸면 모든 호출자(네트워크 프로필, 프록시, Maven)의 실패 처리가 함께 바뀐다. AI 비밀만
  `AIUtils`에서 옮겼다. 이미 OpenAI 계정 토큰이 같은 방식(`SecurePreferencesSecretController` + `DBSecurityUtils.findNativeOSProvider`, 암호화 확인)을
  쓰고 있어 새 의존성이 없다. 저장 위치는 OS 사용자 단위라 같은 사용자의 작업 공간들이 제공자 키 하나를 함께 쓴다(프로필 ID = 엔진 ID). 평문 대체 저장은
  두지 않았다(위 "API 키 저장").
- **MCP는 JDK HTTP 서버**: 새 라이브러리 없이 `com.sun.net.httpserver`(내장 런타임에 `jdk.httpserver` 있음, `runtime.md`). 기존 CLI REST 서버(`BearerRequestHandler`)와 같다.

## upstream 대비 변경점

- 확장점 스키마 `com.seizia.chromite.ai.function.exsd`에 `access`, `writes` 속성 추가.
- `AIFunctionDescriptor`에 `getAccess()`, `getWrites()` 기본 메서드 추가.
- `AIAssistantImpl.callFunction`이 도구 실행기를 거친다(정책·감사).
- 새 패키지 `model.ai.agent`, `model.ai.engine.anthropic`, `model.ai.engine.chatcompletions`(2026-11-11), 새 번들 `model.ai.tools`.
- `AIUtils.getSecretValueOrDefault`/`setSecretValue`/`deleteSecretValue`가 전역 비밀 컨트롤러 대신 OS 보안 저장소를 쓰고 평문 값을 옮긴다. upstream은 전역 비밀 컨트롤러(데스크톱은 평문 설정)를 쓴다.
- `SecurePreferencesSecretController`가 OS 제공자의 unchecked 예외를 `DBSecurityException`으로 바꾼다.

## 확인 (1단계, 2026-11-07)

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing`(SWT 제거 PR #68이 합쳐진 뒤) BUILD SUCCESS, 이어서
`java tools/jre/BundleJre.java windows-x64`. 회귀 테스트는 요청되지 않아 실행하지 않았다.

시험 방법: 빌드한 Swing 제품을 개인 작업 공간으로 띄우고(MCP 켬, 포트 47831), MCP 클라이언트 스크립트(`curl` 대신 Python `urllib`, 토큰은 작업 공간 파일에서 읽음)로
`tools/call`을 불렀다. 연결 6개: PostgreSQL 17(일반, Production 종류, 읽기 전용), SQL Server 2022, MariaDB 11, Oracle 23ai. 시험 객체는 모두 `chr_ai_` 접두어
(DB `chr_ai_agent_tools`, Oracle 스키마 `CHR_AI_AGENT`). 시험용 정책 파일: 일반 PG·MSSQL·MariaDB는 `@WRITE` AUTO, PG의 `dropTable`·`killSession` AUTO, MSSQL `@DANGEROUS` AUTO
(규칙상 CONFIRM으로 낮아짐), Production PG는 `insertRows`·`runSql`만 AUTO.

| 시험 | 결과 |
|---|---|
| 카탈로그 | `tools/list` 86개(READ 66, WRITE 16, DANGEROUS 4; 채팅 문맥이 필요한 기존 3개는 MCP에서 뺌), `prompts/list` 6개, `prompts/get` 인수 채움 |
| 그룹별 READ·WRITE | 연결·메타데이터·쿼리·데이터·DDL·전송·상태·성능·라이브러리 모두 PG에서 READ와 WRITE 각각 성공(예: `describeTable`/`insertRows`, `explainQuery`/`createIndex`, `exportData` CSV·JSON·XLSX, `importCsv`, MariaDB→PG `copyTable` 1,000행). SQL Server 49단계 중 47, MariaDB·Oracle 38단계 중 37 성공(나머지는 아래 의도한 거부) |
| 읽기 보호 | `runSelect "SELECT chr_ai_write_fn()"`(쓰는 함수): 분류기는 SELECT로 통과, PostgreSQL 읽기 전용 트랜잭션이 "cannot execute INSERT in a read-only transaction", MariaDB도 "Cannot execute statement in a READ ONLY transaction"으로 막음. `DELETE`, `SELECT INTO`는 분류기가 거부 |
| 정책 | Production PG: `createIndex`·`dropTable`·`commitTransaction`·`disconnect` BLOCKED, 연결별 규칙을 둔 `runSql`·`insertRows`는 실행되고 `transactionOpen: true`. 읽기 전용 PG: `insertRows` READ_ONLY, `exportData`(파일)는 허용. 규칙 없는 Oracle `insertRows`, PG `dropView`, MSSQL `restoreDatabase`·`killSession`: CONFIRM → 확인 화면이 없어 DENIED |
| 트랜잭션 안전 | Production PG에 열린 에이전트 트랜잭션이 있을 때 `rollbackTransaction`(READ라 막히지 않음)과 `setCurrentDatabase`(READ, AUTO)도 Commit/Roll back/Cancel 질문으로 바뀌어 DENIED. 열린 트랜잭션이 있는 서버 세션에 대한 `killSession`(PG, AUTO 규칙)도 질문으로 바뀌어 DENIED |
| 감사 기록 | `.metadata/chromite-ai/audit.jsonl`에 386건(SUCCESS 336, ERROR 16, DENIED 13, INVALID 11, BLOCKED 8, READ_ONLY 2), 비밀번호 문자열 0건 |
| 블로킹 RCA | psql·sqlcmd·mariadb로 "트랜잭션을 연 채 쉬는 세션 + 같은 행을 기다리는 세션"을 만들고 `getBlockingChain`: 세 DB 모두 머리 블로커(프로그램, 로그인, 트랜잭션 나이, 마지막 SQL), 대기자(대기 자원, SQL), 잠금(개체·인덱스), "idle with a transaction open … did not commit" 소견, MariaDB는 REPEATABLE READ 소견까지 |
| 동시 호출과 취소 | 블로킹 중 에이전트의 `createIndex`가 잠금을 기다리는 동안 다른 클라이언트의 `getBlockingChain`이 28 ms에 돌아와 에이전트 세션을 대기자로 보여 주고, `cancelQuery`가 그 문장을 취소(`canceled: 1`, "canceling statement due to user request") |
| 교착 상태 | SQL Server 교착 상태 2건을 만들고 `getDeadlocks`: 희생자, 프로세스(격리 수준, 대기 자원, inputbuf), 자원(키 잠금, 소유자·대기자) JSON. MariaDB는 InnoDB 최신 교착 상태 글 |
| 튜닝 | PG `explainQuery` Seq Scan(cost 999) → `createIndex`(INCLUDE) → `comparePlans`(actual): Bitmap Index Scan cost 143.3, 0.156 ms vs 비SARG `customer_id + 0` Seq Scan 3.03 ms. MSSQL `explainQuery`가 누락 인덱스(영향 97%) 제안, `createIndex` 뒤 Index Seek |
| 루틴 검토 | MSSQL `getRoutineSource`(줄 번호), `getRoutineStats`: 10행 문장 333회·논리 읽기 88,578(커서 안 집계), `getCachedPlans`: 10행 계획의 `PlanAffectingConvert`·`CONVERT_IMPLICIT(nvarchar(20), status)` 소견. `getObjectDependencies` depth 2 |
| Query Library | `runMonitoringChecks Monitoring`: OK 1, WARN 1(`used_pct` 8.0 > 0.5), NO_THRESHOLDS 1, SKIPPED 1(쓰기 쿼리) |
| 엔진 | API 키가 이 PC에 없어 유료 API는 부르지 않았다. 로컬 가짜 Messages API와 제품 jar로 `AnthropicClient`를 실행: 모델 목록, `tool_use` 응답 → `AIFunctionCall`(+`tool_use_id`), SSE 스트림(글자 조각 + `input_json_delta` 모음 → 도구 호출 1개, usage), 요청 머리글 `x-api-key`, `anthropic-version: 2023-06-01`, `tool_use`/`tool_result` 짝. OpenAI Responses·Ollama 요청에 같은 도구가 `function` 도구로 들어감을 오프라인으로 확인 |

시험 중에 찾아 고친 것: 문맥 하나가 막히면 연결 전체가 막힘(풀 도입), MySQL `SET TRANSACTION READ ONLY`가 다음 쓰기 트랜잭션에 남음(`START TRANSACTION READ ONLY`로),
Oracle 진단 결과의 대문자 열 이름(소문자로 맞춤), PostgreSQL에서 NULL 정수 매개변수를 VARCHAR로 보냄(형식 있는 NULL), SQL Server 백업 집합 이름 누락,
교착 상태 XML의 실행 스택 해석, 고유 키 중복 표시.

## 위험과 남은 일

- **실제 LLM은 Anthropic만 시험했다**: 2026-11-08에 실제 Anthropic API(`claude-sonnet-5-5`)로 확인했다(위 "실제 API 확인"). OpenAI Responses·Ollama 스트림의
  도구 호출 흐름은 확인하지 못했다. ~~OpenAI 엔진도 요청마다 temperature(전역 설정값, 기본 0.0)를 보내므로 그것을 받지 않는 모델에서는 같은 식으로 실패할 수 있다.~~
  2026-11-08 고침(후속 39): OpenAI도 명시적으로 정했을 때만 보낸다(`OpenAIProperties.getRequestTemperature`).
  Ollama는 여전히 설정값(기본 0.0)을 보낸다. Ollama는 이 값을 받아들이므로(거부하지 않음) 바꾸지 않았다.
  긴 대화의 문맥 크기는 2026-11-08에 줄였다(위 "요청 크기").
- **요청 크기의 남은 점(2026-11-08)**: 도구 정의 약 52 KB(≈13k 토큰)가 요청마다 간다. SQL Server 연결은 거의 모든 도구를 쓸 수 있어 고르기로 줄지 않는다.
  더 줄이려면 도구 설명을 짧게 하거나, 제공자의 프롬프트 캐시(Anthropic `cache_control`)를 쓰거나, 묶음을 필요할 때만 여는 방식(도구 검색)이 필요하다.
  2026-11-12 도구 설명에 "언제 쓰고 대신 무엇을 쓸지"를 넣어 설명 글이 약 11 KB 늘었다. 줄이는 방식은 위 "요청마다 보내는 도구 줄이기 제안"(권함: 핵심 묶음 + 도구 찾기).
  예산 60,000자는 고정값이다. 32k 문맥의 로컬 모델(Ollama)에는 도구 정의와 합쳐 클 수 있고, 모델의 문맥 크기 설정(`AnthropicProperties.contextWindowSize` 등)을
  따르게 하지 않았다. 대화의 연결과 다른 연결의 DB 종류 도구는 "도구를 모두 보냄"을 켜야 보인다. 이 확인란은 눈으로 확인하지 않았다(빌드·NLS 키만 확인).
  **2026-11-12 후속(앱 변경 #64)**: 도구 묶음(최소 13·핵심 44·전체 101)과 `findTools`, 컨텍스트 크기에 맞춘 기록 예산과 보내기 전 확인을 넣었다(위 "도구 묶음").
  "도구를 모두 보냄"은 묶음의 "전체"로 바뀌었다.
- **도구 묶음의 남은 점(2026-11-12)**: 실제 모델로 묶음별 정확도를 재지 않았다([agent-tool-eval.md](agent-tool-eval.md), 사용자가 실행). 묶음 구성은 그 결과로
  고칠 수 있다(`toolSet` 속성). 토큰 수는 어림이라 실제 토크나이저와 다르다(한국어는 넉넉히 셈). 도구 없음 방식은 vLLM(Chat Completions 엔진)의 400만
  알아본다. Ollama에서 도구를 모르는 모델("does not support tools")은 지금처럼 오류로 끝나고, 사용자가 다른 모델을 고르거나 Ollama 설정에서 바꿔야 한다.
  OpenAI·Gemini는 컨텍스트 크기 칸이 없어(호스팅 모델) 설정값이 없으면 128,000으로 본다. `findTools`는 영어 낱말로 찾으므로 모델이 한국어 낱말만 주면
  분야 목록으로 답한다. 실제 vLLM 서버와 사내 소형 모델로는 확인하지 않았다(회사 vLLM 정보 없음).
- **열린 에이전트 트랜잭션과 앱 종료**: 2026-11-07 확인 결과 `ExitTransactionCheck`는 쿼리 관리자만 보아 에이전트 격리 문맥의 트랜잭션을 찾지 못했다
  (에이전트는 JDBC 연결을 직접 쓴다). 이제 `AgentSql.hasPendingTransaction`도 보고 같은 질문으로 끝낸다([auto-update.md](auto-update.md) "끝낼 때 트랜잭션").
- **트랜잭션 질문에 롤백으로 답하면 원래 도구는 실행된다**: 1단계 실행기 규칙이다(롤백 후 `commitTransaction`은 커밋할 것이 없어 "완료"). 이 계약은 그대로 두고
  결과와 카드에 답을 남긴다(위 "트랜잭션 안전"의 `transactionsBeforeCall`). `commitTransaction`에 Roll back을 고를 수 있는 것 자체(질문이 Commit / Roll back /
  Cancel 셋으로 고정)는 계약의 문제로 남긴다: 도구별로 답을 줄이거나(commitTransaction은 Commit / Cancel), 도구가 답과 다르면 실행하지 않게 하려면 계약을 바꿔야 한다.
- **분류기는 보수적이다**: JSQLParser가 해석하지 못하는 읽기 문장(예: PostgreSQL `make_interval(secs => …)`)은 WRITE로 본다. 모델은 `runReadOnlySql` 대신 `runSql`을 써야 하고
  사용자가 확인한다. SQL Server는 읽기 전용 트랜잭션이 없어 두 번째 겹이 롤백뿐이다.
- **Query Library 읽기 코드 중복**: `LibraryReader`는 Swing `QueryLibraryFile`의 머리말 형식을 따로 읽는다. 저장소가 모델 번들로 옮겨지면 지운다.
- **에이전트 문맥 수**: 연결·DB마다 최대 4개의 서버 세션을 더 연다. 연결을 끊으면 닫힌다.
- **다른 비밀은 아직 평문이다**: 전역 네트워크 프로필 비밀, 전역 프록시 사용자·비밀번호, Maven 저장소 인증은 작업 공간 설정 파일
  (`com.seizia.chromite.ui.swing.prefs`의 `//secrets/…`)에 평문으로 남는다(위 "API 키 저장"). 연결 비밀번호의 `credentials-config.json`은 소스에 있는 고정 키
  (`BaseProjectImpl.LOCAL_KEY_CACHE`)로 암호화되어 OS 계정으로 보호되지 않는다. 둘 다 이번 범위 밖이다. **2026-11-07 후속에서 둘 다 OS 보안 저장소로 옮겼다**
  ([credential-storage.md](credential-storage.md)).
- **AI 키 저장의 남은 점**: macOS 키체인은 Mac이 없어 실행해 보지 못했다(첫 접근 때 키체인 허용 질문이 뜰 수 있다). OpenAI 계정 토큰(`AIUtils.setAccountToken`)은
  OS 제공자가 없으면 여전히 전역 컨트롤러(평문)에 쓴다. Swing 화면에는 계정 로그인이 없어 지금은 쓰이지 않는다. 같은 OS 사용자의 작업 공간들은 제공자 키를
  함께 쓰므로, 0.1.0에서 작업 공간마다 다른 키를 두었다면 먼저 연 작업 공간의 키가 옮겨져 모두에 쓰이고 다른 작업 공간의 평문 키는 지워진다(다시 넣어야 한다).
- **PostgreSQL·MySQL 백업·복원 도구의 남은 점(2026-11-08)**: ~~연결의 로컬 클라이언트는 아직 백업·복원 대화상자를 실행할 때만 저장된다(연결 편집 화면에
  칸이 없음, swt-parity D-db-specific P6).~~ 2026-11-08 연결 편집기의 연결 속성에 로컬 클라이언트 칸을 더했고 도구의 안내 문구도 그 칸을 가리킨다
  ([swing-database-tasks.md](swing-database-tasks.md)). ~~확인 대화상자의 미리 보기 제목은 "실행할 SQL"인데 이 도구에서는 명령줄이다. 기존 `backupDatabase`를
  SQL Server가 아닌 연결로 MCP에서 부르면 확인을 먼저 묻고 실행할 때 거절한다(미리 보기가 DB 종류를 보지 않음, 채팅은 도구 고르기로 보내지 않음).~~
  2026-11-08 고침(evening #27): 미리 보기 제목을 SQL·명령줄 모두에 맞는 "실행할 내용"(What will run)으로 바꿨고, `backupDatabase`의 미리 보기가
  `restoreDatabase`처럼 먼저 연결 종류를 확인해 묻기 전에 거절한다. MySQL 8 서버와 mysqldump 8은 이 PC에 없어 MariaDB로만 확인했다.
- **진단 SQL은 버전에 따라 다르다**: 시험은 PG 17, SQL Server 2022, MariaDB 11, Oracle 23ai에서만 했다. MySQL 8 블록(`performance_schema.data_lock_waits`, `error_log`)은 MySQL 서버가 없어 실행해 보지 못했다.

## 열 형식 바꾸기 (작업 1077, 2026-12-28)

- 증상: `changeSchema`의 `alterColumnType`이 형식만 적은 문장을 보냈다. 서버는 그 문장에 없는 것을 말없이 지웠고, 답에는 성공이라고만 나왔다. 가림이 지워지면 보면 안 되는
  사용자에게 값이 보인다.
- 규칙(`ColumnTypeChange`): 호출이 말하지 않은 것은 그대로 둔다. 서버에서 열을 읽어 문장에 다시 쓰고, 읽을 수 없거나 새 형식과 함께 쓸 수 없으면 실행 전에 거절하며 무엇을 잃는지
  적는다. 지킨 것은 확인 요청과 답의 `sql`에 보인다.

  | DB | 전에 지워지던 것 | 다시 쓰는 방법 |
  | --- | --- | --- |
  | SQL Server | `NOT NULL`, 정렬 규칙, `SPARSE`, 가림(`MASKED`), XML 스키마 컬렉션 | `sys.columns`와 `sys.masked_columns`를 읽음 |
  | MySQL, MariaDB | 열 정의 전체: `NOT NULL`, `DEFAULT`, `ON UPDATE`, `AUTO_INCREMENT`, `COMMENT`, 문자 집합, 생성 식, `INVISIBLE`, SRID, MariaDB의 열 `CHECK`와 `COMPRESSED` | `SHOW CREATE TABLE`의 열 줄에서 형식만 바꿈 |
  | PostgreSQL | 정렬 규칙, `STORAGE`, `COMPRESSION` | `pg_attribute`를 읽음 |
  | Oracle | 길이의 단위: `VARCHAR2(20 CHAR)`이 `VARCHAR2(40)` 바이트가 됨 | 열의 단위를 붙임. 단위를 바꾸려면 `VARCHAR2(40 BYTE)`처럼 적는다 |

- 거절하는 것: SQL Server의 `SPARSE` 열을 `NOT NULL`로, 데이터베이스와 다른 정렬 규칙의 열을 `sysname` 같은 별칭 형식으로, Always Encrypted 열. MySQL에서 글자 값 `DEFAULT`가 있는 열을
  `TEXT`·`BLOB`·`JSON`·공간 형식으로(식으로 쓴 `DEFAULT ('')`는 된다). MariaDB에서 `REF_SYSTEM_ID`가 있는 열을 공간이 아닌 형식으로. 없는 열.
- 형식의 일부로 보아 지키지 않는 것: 글자가 아닌 형식에서 문자 집합과 정렬 규칙, `UNSIGNED`·`ZEROFILL`, xml이 아닌 형식에서 XML 스키마.
- Oracle에서 `nullable`이 열의 지금 상태와 같으면 `NULL`·`NOT NULL`을 적지 않는다(작업 1440). 26.6.0까지는 적어서 서버가 문장 전체를 거절했다(ORA-01451, ORA-01442). 기본 키 때문에만 NOT NULL인 열에는 `NOT NULL`을 적고(열의 것이
  된다), CHECK가 꺼진 열에는 `NULL`을 적는다. 기본 키에 든 열과 IDENTITY 열을 `NULL`로 바꾸는 것은 전처럼 서버가 거절한다.
- `CURRENT_TIMESTAMP`의 자릿수는 새 형식의 것으로 바꾼다. 서버가 형식과 다른 자릿수를 거절한다.
- MySQL과 MariaDB의 `sql_mode`: 필드 옵션을 숨기는 모드(`NO_FIELD_OPTIONS` 등)에서는 거절한다. 문장은 메타데이터 세션에서 만들고 다른 세션에서 실행하므로, 두 세션이 다르게 읽을 글
  (`NO_BACKSLASH_ESCAPES`의 역슬래시, `ANSI_QUOTES`의 큰따옴표)이 있으면 거절한다.
- MySQL과 MariaDB에서 strict 모드가 아니면 새 형식에 맞지 않는 값을 서버가 바꿔 저장하고 경고만 한다. 그런 행이 있으면 실행 전에 거절하고, 값은 모델에 알리지 않는다(작업 1104,
  [mysql-narrowed-columns.md](mysql-narrowed-columns.md) "Agent의 열 형식 바꾸기").
- SQL Server의 계산 열이나 `DEFAULT` 제약이 있는 열처럼 서버가 스스로 거절하는 것은 그대로 서버의 오류가 답이다. 이때 지워지는 것은 없다.
- 확인: SQL Server 2022, MySQL 8.4, MariaDB 11.8, PostgreSQL, Oracle 26ai에서 열의 카탈로그 정보를 실행 전후로 비교했다. 확인하지 못한 것: Always Encrypted, Oracle 열의 정렬 규칙과 암호화.
- 남은 것: 위 네 종류가 아닌 DB는 형식만 적은 문장을 그대로 보낸다.

## 한 글에 든 여러 문장 (작업 1109, 2026-12-28)

- 증상: SQLite에서 `runSql`에 `INSERT …; INSERT …; INSERT …`를 보내면 첫 문장만 실행하고 `SUCCESS`, `updateCounts: [1]`로 답했다. 나머지 두 문장이 빠진 것을 알 수 없었다.
- 원인: 도구는 글을 그대로 드라이버에 넘긴다. 여러 문장을 받은 드라이버가 하는 일은 서로 다르다.

  | DB | `INSERT` 세 개 | 드라이버의 `supportsMultipleResultSets` | 지금 |
  | --- | --- | --- | --- |
  | PostgreSQL, SQL Server | 모두 실행, `updateCounts: [1,1,1]` | 예 | 그대로 |
  | MySQL, MariaDB | 구문 오류, 0행 | 예 | 그대로 |
  | Oracle | ORA-03405, 0행 | 아니요(Chromite의 데이터 소스 정보는 예) | 그대로 |
  | SQLite | 첫 문장만 실행 | 아니요 | 거절 |
  | H2 | 모두 실행하지만 첫 문장의 행 수만 답함 | 아니요 | 거절 |

- 고침: `AgentSql.refuseSeveralStatements`. 데이터 소스 정보와 드라이버가 모두 여러 결과를 지원하지 않는다고 하면, 문장이 둘 이상인 글을 묻기 전에 거절한다. DB 이름으로 정하지 않는다.
  데이터 소스 정보만으로는 정할 수 없다. 아무도 적지 않은 DB도 "아니요"이기 때문이다.
  답: `The text holds 3 statements, and the driver of this database answers for the first one only. None of them was executed: send them one at a time, or all together with runScript`.
- 문장 수는 쿼리 창과 같은 파서가 센다. 트리거의 본문, 끝의 `;`, 끝의 주석은 문장을 늘리지 않는다. `BEGIN; …; COMMIT`은 세 문장이다.
- `runLibraryQuery`도 같다. `runScript`는 전부터 문장을 하나씩 보내므로 그대로 쓸 수 있다.
- 다른 도구는 전부터 두 번째 문장을 거절한다: `runReadOnlySql`, `explainQuery`, `getActualPlan`, `comparePlans`, `whatIfIndex`, `exportData`, `sampleRows`, `countRows`, `compareQueryResults`, `changeSchema`.
- 확인: 위 표의 여섯 DB는 빌드한 앱에서 실행기로 불렀다(자동 커밋). SQLite는 수동 커밋과 끊긴 연결에서도 불렀다. H2는 드라이버만 따로 불러 확인했고 앱에서는 확인하지 못했다.
- `exportData`는 두 번째 문장을 확인 질문 뒤에 거절했다(작업 1110에서 고침, 아래 "묻기 전에 거절하는 인자"). `changeSchema`는 전부터 묻기 전에 거절한다. `validateSql`은 작업 1114에서 거절하거나 문장 수를 알리게 했다(아래 "validateSql이 실행하던 문장").

## SQL Server의 기하 열 (작업 1108, 2026-12-28)

- 증상: `geometry`나 `geography` 열에 `insertRows`로 `null`이나 바이트(`0x…`)를 넣으면 실패했다("The conversion from OBJECT to GEOMETRY is unsupported", "The label 0x… is not valid"). `copyTable`은 이 열에 NULL이 있으면
  실패했다. WKT 글은 전에도 되었다.
- 원인: 드라이버는 이 두 형식에 자기 번호(-157, -158)를 말하면서 그 번호로는 NULL을 받지 않는다. Agent는 그 번호로 NULL을 묶고, 이진 형식이 아니라고 보아 바이트를 16진수 글로 보냈다.
- 고침(`AgentValues`): 두 형식을 `hierarchyid`처럼 다룬다. NULL과 바이트는 이진 값으로, 글은 글로 보낸다. SQL Server끼리의 복사는 SRID, Z와 M, 곡선을 지킨다.
- MySQL과 MariaDB의 기하는 바이트의 형식이 달라 대상 열의 값 처리기가 SRID와 함께 저장한다(작업 1329, 아래 "copyTable의 기하와 객체". 26.5.1까지는 SRID가 바뀔 값을 거절했다).
- `hierarchyid` 열에 빈 글을 넣으면 루트(`/`)로 저장되었다. 이제 서버가 거절한다.
- 확인: SQL Server 2022에서 `insertRows`, `updateRows`, `importCsv`, `copyTable`(있는 테이블, 새 테이블). 원본은 SQL Server, MariaDB(SRID 0, 4326, 4269), MySQL(SRID 4326, `point`와 `geometrycollection` 열).
- 남은 것
  - MySQL과 MariaDB의 기하 열에 `insertRows`로 WKT를 넣으면 서버가 거절한다. `runSql`에서 `ST_GeomFromText`를 쓴다.
  - 열의 `REF_SYSTEM_ID`나 `SRID`는 보지 않고 값의 SRID만 본다.

## validateSql이 실행하던 문장 (작업 1114, 2026-12-28)

`validateSql`은 묻지 않는 읽기 도구이고 문장을 실행하지 않는다고 말한다. 그런데 PostgreSQL에서 문장을 실행했다.

- 증상(26.4.3까지, PostgreSQL): `SELECT 1; END; SELECT f()`를 보내면 데이터를 바꾸는 함수 `f`가 돌고 커밋되었다. 도구는 `serverValid: true`로 답했다.
  - 자동 커밋, 수동 커밋, 읽기 전용 연결, 쓰기 시간 밖에서 모두 그랬다. 읽기로 분류하는 도구라 이 규칙들이 막지 않는다.
  - Agent의 열린 트랜잭션 안에서는 그 트랜잭션도 커밋했다. 사용자가 확인하지 않은 `runSql`의 변경이 남는다.
  - 두 번째 문장이 `DELETE`, `CREATE`, `COMMIT`, `DO $$ BEGIN …`이면 보내지 않았다(앱 변경 #93의 단어 검사). `END`, `ABORT`, 함수를 부르는 `SELECT`는 그 검사에 없었다. 그 검사는 26.0.5부터 있다.
- 원인: 도구는 `EXPLAIN ` 뒤에 글을 붙여 보냈다. `EXPLAIN`은 첫 문장만 설명하고 드라이버가 나머지를 실행한다. `END`가 읽기 전용 트랜잭션을 끝내므로 그 뒤의 문장은 쓸 수 있다.
- `EXPLAIN`은 한 문장이어도 일부를 실행했다. PostgreSQL은 `IMMUTABLE` 함수를, MySQL과 MariaDB는 파생 테이블(`SELECT * FROM (SELECT SLEEP(2) x) t`)을 실행한다. MySQL은 `/*! ANALYZE */ SELECT …`도 실행했다.
  읽기 전용 트랜잭션에서는 쓰지 못하지만, Agent의 열린 트랜잭션 안에서는 썼다.

고침(`QueryTools.validate`, `serverCheck`)

- PostgreSQL, MySQL, MariaDB는 문장이 둘 이상이면 아무것도 보내지 않고 거절한다. 세는 법은 위 "한 글에 든 여러 문장"과 같다(`QueryTools.findStatements`).
  `validateSql checks one statement, and the text holds 3. Nothing was sent to the server: validate them one at a time`
- `EXPLAIN` 대신 `PREPARE`로 확인하고 바로 지운다. 문법과 이름만 보고 계획하지 않으므로 함수나 파생 테이블이 돌지 않는다. MySQL과 MariaDB에는 글을 값으로 넘기고, 서버는 한 문장만 받는다.
- 서버가 글을 다르게 읽을 수 있으면 보내지 않고 `serverNote`로 알린다. PostgreSQL은 문자열, 이름, 주석 안에 `;`가 있는 글, SQL Server는 거기에 `NOEXEC`나 `PARSEONLY`가 있는 글이다.
- SQL Server는 글 전체가 한 배치라 전처럼 `NOEXEC`로 확인한다(`DECLARE @a int = 1; SELECT @a`). 그 밖의 DB에는 전처럼 보내지 않는다. 두 경우 모두 문장이 여럿이면
  `note`로 알린다: `The text holds 2 statements: type and parsed are those of the first one`
- `SET NOEXEC OFF`와 `DEALLOCATE`는 취소가 닿지 않게 따로 보낸다. 취소되면 세션이 `NOEXEC ON`으로 남아 Agent의 다음 문장이 실행되지 않을 수 있었다. 취소된 확인은 문장이 틀렸다고 하지 않고 취소로 끝난다.
- `PREPARE`가 되지 않는 서버나 오류로 끝난 트랜잭션에서는 문장이 틀렸다고 하지 않고 확인하지 못했다고 답한다.

| 서버 | 확인 | 26.4.3까지 둘째 문장 |
| --- | --- | --- |
| PostgreSQL | `PREPARE` | 실행함 |
| MySQL, MariaDB | `PREPARE` | 구문 오류 |
| SQL Server | `SET NOEXEC ON` | 컴파일만 함 |
| Oracle, SQLite, 그 밖 | 서버에 보내지 않음 | 보내지 않음 |

- 다른 읽기 도구(`runReadOnlySql`, `explainQuery`, `getActualPlan`, `sampleRows`, `countRows`)는 같은 글을 전부터 거절한다.
- 달라진 것: `EXPLAIN`이 알리던 테이블 권한 오류는 `PREPARE`가 알리지 않는다.
- 남은 것: PostgreSQL에서 Agent의 트랜잭션이 열려 있을 때 틀린 문장을 확인하면, 서버가 그 트랜잭션을 오류 상태로 만든다(전과 같다). `explainQuery`는 `EXPLAIN`을 쓰므로 위의 파생 테이블과 `IMMUTABLE` 함수가 돈다.

## 묻기 전에 거절하는 인자 (작업 1110, 2026-12-28)

- 증상: 인자만 보아도 실행할 수 없는 호출을 사용자에게 먼저 묻고, 허락을 받은 뒤에 거절했다.
- 원인: 이 검사들이 도구의 실행 부분에만 있었다. 실행기는 질문 전에 분류(`classify`)와 미리 보기(`getPreview`)만 부른다.
- 고침: 글만 보고 아는 검사를 질문 전에도 한다.

  | 도구 | 묻기 전에 거절하는 것 |
  | --- | --- |
  | `exportData` | 문장이 둘 이상이거나 읽기가 아닌 `sql`, 틀린 `fileFormat`, 절대 경로가 아닌 `file`, `sql`과 `table`을 함께 쓰거나 둘 다 없음 |
  | `importCsv` | 절대 경로가 아닌 `file`, 한 글자가 아닌 `delimiter`, 모르는 `encoding` |
  | `insertRows`, `updateRows`, `deleteRows` | 형식이 틀린 `rows`, `key`, `values` |

- 파일이나 폴더가 있는지는 질문 뒤에만 본다. 경로는 모델이 쓴 글이고, Windows는 `\\host\share\x.csv` 같은 경로를 보기만 해도 그 컴퓨터에 사용자의 계정으로 로그인한다.
  모델의 문맥에 끼어든 글이 묻지도 않고 이것을 일으킬 수 있고, 거절하는 글이 어떤 파일이 있는지도 알려 준다. `Path.of`와 `isAbsolute`는 디스크를 보지 않는다.
- 연결하지 않은 연결에서는 `exportData`의 `sql`만 질문 뒤에 판단한다. 방언을 알아야 문장을 셀 수 있고, 실행기는 묻고 나서 연결한다. `runSql`도 같다.
- 남은 것(질문 뒤에 거절): DB에 물어야 아는 것. 없는 테이블이나 열(`insertRows`, `importCsv`, `copyTable`, `exportData`의 `table`), 고유 키를 덮지 않는 `updateRows`·`deleteRows`의 `key`, `importCsv`의 빈 파일.
  `startAgentJob`·`stopAgentJob`의 작업 상태(이미 실행 중, 단계 없음, SQL Server Agent가 멈춤)도 질문 뒤에 거절한다.
- 함께 고침: `validateSql`이 서버에서 확인하지 않은 까닭에 낱말만 적고 둘째 문장을 적지 않아, 뒤에 `DELETE`나 `CREATE`가 온 글에는 맞지 않았다. 이제 `a second statement or a word (COMMIT, …)`라고 한다.

## 묻기 전에 보지 않는 경로 (작업 1120, 2026-12-28)

`backupDatabase`와 `restoreDatabase`는 확인을 묻기 전에 모델이 쓴 경로를 열어 보았다. 26.1.0부터 26.4.3까지 그렇다.

- 왜 문제인가: Windows는 `\\host\share\x.sql` 같은 경로를 보기만 해도 그 컴퓨터에 사용자의 계정으로 로그인한다. 모델의 문맥에 끼어든 글이 사용자에게 묻지 않고 이것을 일으킬 수 있었다.
  거절하는 글은 그 파일이 있는지도 모델에 알려 주었다.
- 원인: 확인 요청에 실제로 실행할 명령을 보이려고 미리 보기(`getPreview`)가 실행 준비를 그대로 했다. 그 준비가 파일을 보았다.

| DB | 26.4.3까지 묻기 전에 | 조건 | 지금 묻기 전에 |
| --- | --- | --- | --- |
| PostgreSQL, MySQL, MariaDB `backupDatabase` | 파일과 폴더가 있는지 봄 | 연결됨, 데이터베이스가 있음, 연결에 로컬 클라이언트가 설정됨 | 경로의 글만 봄 |
| 같은 DB `restoreDatabase` | 파일이 있는지 봄. PostgreSQL은 앞 512바이트도 읽음 | 위와 같음 | 경로의 글만 봄 |
| SQL Server `restoreDatabase` | DB 서버가 백업 파일을 읽음(서버의 계정) | 연결됨 | 서버의 로컬 경로만 전처럼 읽음 |
| SQL Server `backupDatabase` | 보지 않음 | | 같음 |

- 파일이 있는지, 폴더가 있는지, 백업의 형식은 사용자가 허락한 뒤에 보고, 그때 거절하면 DB에는 아무것도 하지 않은 상태다.
- PostgreSQL 복원은 형식에 따라 `pg_restore`나 `psql`을 쓴다. `dumpFormat`이 없으면 확인 요청에 두 명령을 모두 보이고 형식은 허락한 뒤에 읽는다고 적는다.
- 다른 컴퓨터나 장치로 가는 경로(`AgentArgs.isNetworkPath`)는 글로 판단한다: `\\`나 `//`로 시작(`\\?\`, `\\.\` 포함), `\??\`, URL. 확인 요청에 `File on another computer or device:`와 전체 경로를 보인다.
  SQL Server 복원은 이런 경로면 서버에 묻지 않고, RESTORE 문장은 허락한 뒤에 만든다고 적는다.
- 확인 요청에서 사용자가 읽는 줄을 모델이 쓸 수 없게, `file`이나 `database`에 줄 바꿈이나 제어 문자(글의 방향을 바꾸는 문자 포함)가 있으면 네 DB 모두 묻기 전에 거절한다(`AgentArgs.requireLine`).
- 남은 것: 네트워크 드라이브로 연결한 문자(`Z:\`)는 글로 알 수 없다. 이 컴퓨터의 도구는 어떤 경로도 먼저 보지 않으므로 상관없고, SQL Server는 서버에 연결한 드라이브면 전처럼 먼저 읽는다.
- 확인한 다른 곳: 확인 대화상자, 감사 기록, 정책과 쓰기 시간 검사, MCP 서버는 인자를 글로만 다룬다. `exportData`와 `importCsv`는 작업 1110에서 맞췄다. `runLibraryQuery`는 정해진 폴더의 파일 목록에서 고른다.

## 확인 요청의 줄 (작업 1124, 2026-12-29)

확인 요청의 "실행할 내용"에는 사용자가 읽고 판단하는 줄이 있다: 어느 테이블에, 어느 파일로, 무엇 때문에 묻는지. 모델이 쓴 이름이나 값에 줄 바꿈이 있으면
모델이 그 아래에 줄을 더 쓸 수 있었다. 26.4.4까지 그렇다. 실행되는 것은 바뀌지 않는다. 사용자가 읽는 글만 문제였다.

| 도구 | 26.4.4까지 | 지금 |
| --- | --- | --- |
| `insertRows`, `updateRows`, `deleteRows`의 `table` | 줄 바꿈이 그대로 보임 | 묻기 전에 거절 |
| 같은 도구의 `rows`, `values`, `key` | 모델이 쓴 글 그대로. 값 사이의 줄 바꿈도 보임 | 실제로 읽는 JSON을 한 줄로 |
| `exportData`, `importCsv`, `copyTable`의 이름과 경로 | 줄 바꿈이 그대로 보임 | 묻기 전에 거절 |
| `exportData`의 `sql` | `Export <SQL> to <파일>`. SQL이 `-- to C:/safe.csv`로 끝나면 다른 파일처럼 읽힘 | 첫 줄이 `-- Export to <파일>`, 그 아래 SQL |
| `runLibraryQuery`의 이름, 데이터베이스, 스키마, 매개변수 | 파일의 `\n`이 줄 바꿈으로 보임 | 한 줄로 |
| `editQueryWindow`의 창 제목 | `openInEditor`가 붙인 제목의 줄 바꿈이 바뀌는 줄(`+ …`)처럼 보임 | 한 줄로 |
| `backupDatabase`의 명령 | 줄 바꿈이 든 스키마나 테이블 이름이 줄을 더함 | 한 줄로 |

- 거절하는 문자는 줄 바꿈, 제어 문자, U+2028, U+2029, 글의 방향을 바꾸는 문자다(`AgentArgs.getLine`, `requireLine`).
- 거절할 수 없는 글은 그 문자를 `\u202e`처럼 적는다(`AgentArgs.toLine`). 데이터의 값에는 이런 문자가 있어도 되고, 라이브러리 파일과 DB에 있는 이름은 모델의 인자가 아니다.
  JSON에서는 같은 값을 뜻하는 표기라서 보이는 글과 실행하는 값이 다르지 않다.
- 라이브러리 파일은 사용자의 것이지만, `exportData`는 허락을 받으면 아무 폴더에나 새 파일을 만들 수 있다. 그래서 머리말도 믿지 않는다.
- 한계: 이름에 정말로 그런 문자가 든 테이블은 이 도구로 다룰 수 없다. `runSql`은 된다.
- 확인 요청에 보이는 SQL 자체는 바꾸지 않는다. SQL 안의 방향을 바꾸는 문자는 아래 "숨은 문자"가 알린다.

## 숨은 문자 (작업 1148, 2026-12-29)

사용자는 보이는 SQL을 허락한다. 그런데 글의 방향을 바꾸는 문자는 뒤의 글자를 다른 차례로 보이게 하고, 폭이 없는 문자는 다른 두 이름을 같아 보이게 한다.
26.4.4까지는 확인 요청에 이런 문자가 있어도 알 수 없었다.

- "실행할 내용" 아래에 한 줄로 알린다: 문자의 번호(U+202E), 첫 자리의 행과 글자, 그 밖의 수. SQL은 바꾸지 않는다: 보이는 것이 실행하는 것이다.
- 인수의 이름과 값, 연결 이름("항상 허용"의 글 포함), 열린 트랜잭션의 줄에서는 그 문자를 `\u202e`처럼 적는다. 화면에만 그렇게 적고 값은 그대로다.
- 숨은 문자는 `HiddenCharacters` 한 곳에서 정한다.

| 알리는 것 | 알리지 않는 것 |
| --- | --- |
| 방향을 바꾸는 문자(U+202A–202E, U+2066–2069, U+200E, U+200F, U+061C) | 아랍어, 히브리어의 글자 |
| 폭이 없는 문자(U+200B, U+2060, U+FEFF, U+00AD 등 서식 문자 분류) | 아랍 문자·인도계 문자·이모지 뒤의 U+200C, U+200D |
| 다른 글자 뒤의 U+200C, U+200D, 이형 선택자 | 한자·이모지 뒤와 숫자 이모지의 이형 선택자 |
| 제어 문자, U+2028, U+2029 | 탭과 줄 바꿈 |
| 빈칸으로 보이는 채움 문자(U+3164, U+115F 등) | 넓은 공백처럼 자리가 있는 공백 |

- 남은 것: 모양이 비슷한 다른 글자(라틴 `a`와 키릴 `а`)는 알리지 않는다. 숨은 문자가 아니고, 평범한 글과 가를 수 없다. 쿼리 창의 실행 확인에는 이 줄이 없다.

## 읽기에서 부를 수 있는 함수 (작업 1121, 2026-12-28)

읽기 도구는 묻지 않고 실행한다. 그래서 조회라는 것만으로는 부족하다: 조회가 부르는 함수가 파일을 쓰거나 다른 서버에 연결할 수 있다.

- 문제: H2에서 `runReadOnlySql`, `sampleRows`(조건, 정렬), `countRows`, `compareQueryResults`가 묻지 않고 `FILE_WRITE`와 `CSVWRITE`로 사용자 컴퓨터의 파일을 만들고 덮어썼다.
  `CSVREAD`와 `FILE_READ`는 파일의 내용을 모델에 넘겼고, `LINK_SCHEMA`는 모델이 고른 주소에 연결했다. 분류 코드가 26.4.3과 같은 빌드에서 확인했다. 26.1.0의 코드에도 함수의 판단이 없다(두 버전은 실행해 보지 않았다).
- 같은 자리에서 찾은 문제: H2에서 `SELECT 1 a // ' ⏎ ; DROP TABLE t // '`를 `runReadOnlySql`이 묻지 않고 실행해 테이블이 없어졌다. H2는 `//`를 주석으로 읽는데
  방언의 토큰화는 뒤의 문장을 문자열로 보았다.
- 원인: 읽기 증명(`AgentSqlClassifier`)은 문장의 종류만 보았고, 글을 방언이 읽는 한 가지 방법으로만 읽었다. 읽기 전용 트랜잭션이 없는 DB(`DbFamily.OTHER`)에서는 그 뒤에 막는 것이 없고, 롤백은 파일을 되돌리지 않는다.

### 결정

- **허용 목록이다.** `ReadFunctions`에 있는 함수만 부르는 조회가 읽기다. 막을 이름의 목록은 새 버전의 함수와 사용자가 만든 함수를 놓친다. 목록은 H2, SQLite, DuckDB, 그 밖의 DB로 나뉘고, 모두에 있는 표준 함수는 하나로 둔다.
  목록에는 파일이나 다른 서버에 닿는 함수, 받은 글을 실행하는 함수, 설정을 읽는 함수(비밀 값이 있을 수 있다), 기다리거나 잠그는 함수를 넣지 않는다.
  만든 문장이나 주소를 돌려주는 함수도 넣지 않는다(H2 `DB_OBJECT_SQL`, DuckDB `duckdb_databases`, `duckdb_views`): 연결한 테이블의 문장에는 암호가 있다.
- **파일을 읽는 것도 묻는다.** 내용이 모델로 가기 때문이다. 함수 없이 읽는 것도 같다: `FROM 'x.csv'`, `FROM "x.parquet"`, `FROM @stage/x`, Spark의 `parquet`와 경로. `profileColumns`도 테이블 이름을 이렇게 본다.
- **판단은 `FunctionCalls` 한 곳에서 한다.** `AgentSqlClassifier.classify`가 부르므로 SQL이나 조건을 받는 도구가 모두 같은 답을 얻는다.
- **이름 뒤에 여는 괄호가 오면 호출이다.** 구문 나무를 쓰지 않고 토큰을 본다. 키워드, 형식, 별칭의 열 목록만 뺀다. 모르는 모양은 호출로 남아 묻는다.
  공통 테이블 식의 열 목록(`WITH a (x) AS (`)은 WITH의 목록 안에서만 인정한다. FROM에서 같은 모양은 함수 호출이다(`f('…') AS (a int)`).
- **키워드는 어느 DB에서는 이름이다.** `FROM t start, 'x.csv'`의 `start`가 FROM을 끝낸다고 보면 뒤의 파일을 놓친다. 그래서 새 SELECT만 FROM을 끝내고, 그 전의 쉼표 뒤는 테이블 자리로 본다.
  `GROUP BY`와 `ORDER BY`의 쉼표 뒤에서는 두 목록의 함수를 모두 받는다. 어디서나 예약된 낱말이 아니면 앞에 값이나 이름이 올 때만 키워드로 본다(`LIMIT`, `OVER`, `FILTER` 등).
- **서버마다 다르게 읽는 글은 모든 방법으로 읽는다(`SqlReadings`).** `//`, `#`, `%`, `{ }` 주석, 겹친 주석, 따옴표마다의 `\`, `[이름]`, `$$글$$` 등이다. 어느 방법으로 읽어도 목록 밖의 것이 없고 문장이 하나여야 읽기다.
- **방법으로 나눌 수 없는 글은 묻는다.** LF가 없는 CR과 그 밖의 줄 바꿈 문자(주석이 끝나는 자리가 다르다), 보이지 않는 문자와 넓은 공백, 둥근 따옴표, 낱말에 붙은 수(`1FROM`), `$`나 `#`로 붙은 키워드, `q'[글]'`,
  백슬래시와 함께 쓴 `E'글'`, 다르게 읽는 표시가 9가지 이상인 글이다.
- **스키마를 붙이거나 따옴표로 감싼 함수 이름은 묻는다.** 목록에 있는 이름이어도 사용자가 만든 함수일 수 있다.
- **MySQL과 MariaDB: 서버가 실행하는 주석(`/*! */`, `/*M! */`)이 있으면 읽기가 아니다.** `SELECT 1 /*!50000 INTO*/ /*!50000 OUTFILE '…' */`처럼 나누면 `INTO OUTFILE` 검사를 지나갔고, 서버의 `secure_file_priv`만 막았다.
  최적화 힌트(`/*+ */`)는 전과 같다.
- 읽기 도구는 이런 조회를 거절하고 함수의 이름과 `runSql`을 알려 준다. `runSql`, `runScript`, `runLibraryQuery`와 드라이버 계획기를 쓰는 `explainQuery`, `comparePlans`는 묻는다.
  확인 요청의 첫 줄이 까닭을 말한다(`-- Asked because it calls FILE_WRITE, …`). 읽기 전용 연결과 쓰기 시간 밖에서는 다른 쓰기처럼 거절한다. `createView`에 준 조회도 거절하므로 이런 뷰는 `runSql`로 만든다.

### 확인한 결과

보통 쓰는 조회(크기, 구조, 집계, 창 함수, JSON, 날짜)로 새로 묻게 된 것을 셌다.

| DB | 조회 | 새로 묻는 것 | 방법 |
| --- | --- | --- | --- |
| H2 2.2 | 42 | 2 (`TO_DATE`: H2의 내장 함수가 아님, `DB_OBJECT_SQL`) | 연결해서 분류 |
| SQLite | 41 | 0 | 연결해서 분류 |
| DuckDB | 42 | 0 | 목록과 판단만. 드라이버가 없어 연결하지 않음 |
| 그 밖(Snowflake, BigQuery, ClickHouse, Trino, Db2, HANA 등의 조회) | 43 | 1 (스키마를 붙인 사용자 함수) | 목록과 판단만 |

구문 해석에 실패해 전부터 묻던 것은 따로다(H2 1개, SQLite 3개). H2의 표준 함수 목록은 H2 2.2.220에서 이름을 불러 모두 내장 함수인지 확인했다. 그 H2는 `UPPER`라는 별칭을 만드는 것을 거절했다(오류 90076). 그래서 기본 설정의 H2 2.2에서는 목록에 있는 이름이 사용자 함수가 아니다.

### 한계

- 뷰, 열의 기본값, 연산자가 안에서 부르는 함수는 조회의 글에 보이지 않는다.
- 뷰와 연산자처럼 사용자가 만든 형 변환과 형식의 입력 함수도 보이지 않는다.
- 목록은 내장 함수의 이름이다. H2의 `BUILTIN_ALIAS_OVERRIDE`를 켜면 사용자 별칭이 내장 함수의 이름을 가질 수 있고, H2 1.4는 내장 함수가 2.2와 다르다. 이때 목록의 이름이 사용자 함수일 수 있다.
- DuckDB의 매크로처럼 내장 함수의 이름을 가릴 수 있는 DB에서, 목록에 있는 이름으로 만든 사용자 함수는 가려내지 못한다.
- 괄호 없이 부르는 사용자 함수(Oracle 계열 문법)는 열 이름과 구분되지 않는다. Oracle과 PostgreSQL에서만 서버에 묻는다(아래 "괄호 없는 호출").
- PostgreSQL, MySQL, MariaDB, Oracle, SQL Server의 규칙은 아래 "다섯 서버의 함수"와 "숨은 문장"에 있다.

## 숨은 문장 (작업 1129, 2026-12-28)

읽기 도구는 조회 하나라고 증명한 글만 묻지 않고 실행한다. 다섯 서버(SQL Server, PostgreSQL, MySQL, MariaDB, Oracle)에서는 그 증명이 글을 방언이 읽는 한 가지 방법으로만 읽었다.
서버가 달리 읽으면 글 안의 다른 문장이 실행된다. 스크래치 테이블로 확인한 것:

| 서버 | 조건 | 글 | 서버가 한 일 |
| --- | --- | --- | --- |
| SQL Server | 기본 설정 | `SELECT 1eDELETE FROM t WHERE … AND 1=1eCOMMIT` | `1e`에서 수가 끝나 DELETE와 COMMIT을 실행. `runReadOnlySql`, `compareQueryResults`, `getActualPlan`에서 행이 지워지고 커밋됨 |
| PostgreSQL | `standard_conforming_strings`가 꺼진 세션 | `SELECT 'a\'' ; COMMIT; INSERT …; SELECT 1 b -- '` | 읽기 전용 트랜잭션을 끝내고 INSERT를 커밋(`runReadOnlySql`, `explainQuery`, `comparePlans`) |
| MySQL, MariaDB | `NO_BACKSLASH_ESCAPES`인 세션 | `SELECT '\' INTO/**/DUMPFILE '…' -- '` | 서버에 파일을 쓰는 문장을 실행(`runReadOnlySql`, `compareQueryResults`) |
| PostgreSQL | 기본 설정, 이어 쓴 문자열 | `SELECT E'a'`, 다음 줄 `'\'' , 5 ; COMMIT; SELECT 1 -- '` | 연결 속성 `preferQueryMode`가 `simple`인 공유 세션에서, 허락한 `runSql`·`runScript` 안의 숨은 COMMIT이 사용자의 트랜잭션을 커밋. 읽기 도구는 파서가 이어 쓴 문자열을 몰라 거절 |
| Oracle | | | 없음. 드라이버가 글 하나에 문장 하나만 보낸다 |

PostgreSQL의 설정은 사용자가 허락한 `BEGIN` 뒤라면 `SELECT set_config(…)`로 묻지 않고 바꿀 수 있었다.
SQL Server의 수는 26.1.0의 코드에서도 같은 방법으로 읽는다(그 버전을 실행해 보지는 않았다).

### 결정

- **서버가 읽을 수 있는 방법마다 문장이 하나여야 읽기다.** `SqlReadings.Server`가 서버마다의 규칙이다. 세션의 설정이 정하는 것만 두 가지로 읽는다: PostgreSQL `'…'`의 `\`,
  MySQL·MariaDB `'…'`와 `"…"`의 `\`, MariaDB에서 빈칸 없는 `--`. 세션에 설정을 묻지 않는다: 판단한 뒤 실행하기 전에 바뀔 수 있다. 따옴표마다의 규칙은 아래 "따옴표의 규칙"이다.
- **뜻을 아는 것만 있어야 읽기다.** 붙여 쓴 모양의 목록을 만들지 않는다. SQL Server는 `1e`, `1.`, `0x`, `$1`, `£`, 문자열, 넓은 빈칸, 보이지 않는 문자, 제어 문자 뒤에 문장이 바로 와도 실행했다.
  그래서 수·문자열·따옴표 이름에 바로 붙은 글자, 따옴표 밖의 모르는 문자, LF가 없는 CR이 있으면 다섯 서버 모두 묻는다. 문자열 안의 넓은 빈칸과 둥근 따옴표는 상관없다.
- **제품을 확인한 서버만 그 서버의 규칙으로 읽는다.** 같은 규약만 쓰는 제품(Redshift, CockroachDB, Greenplum, TiDB, OceanBase 등)은 1121의 모든 방법으로 읽는다. 자기 이름을 말하지 않는 제품(Babelfish)은 SQL Server와 구분되지 않는다.
- **닫히지 않은 따옴표.** 보통은 서버의 문법 오류라 세지 않는다. PostgreSQL 드라이버는 `;` 앞의 문장을 따로 보내므로, 그 앞에 `;`가 있으면 센다.
- **쓰기의 판단도 같은 방법으로 읽는다.** `runSql`과 `runScript`의 위험 등급, `explainQuery`·`comparePlans`·`getActualPlan`·`validateSql`의 문장 하나 검사, 암시적 커밋의 질문, 공유 세션에서 사용자의 트랜잭션을 끝내는 글(`SharedSessionRules`),
  스크립트의 트랜잭션 상태(`ScriptTransaction`)다. 다른 방법으로 읽은 글은 주석과 문자열의 내용을 뺀 글(`SqlReadings.plain`)로 만들어 같은 판단에 넘긴다.
- **PostgreSQL `set_config`는 읽기가 아니다.** 설정을 바꾸는 호출이다. 지금은 "다섯 서버의 함수"의 목록에 없어서 묻는다.

### 따옴표의 규칙

방법 가운데 하나가 서버와 같으려면 `\`의 뜻이 설정에서 오지 않는 따옴표를 모두 알아야 한다. 서버마다 `SELECT <따옴표>…\', 5 -- '` 모양의 글을 설정마다 실행해 확인했다.

| 서버 | 설정을 따름 | 언제나 이스케이프 | 언제나 이스케이프 아님 | `\`가 있으면 서버가 거절 |
| --- | --- | --- | --- | --- |
| PostgreSQL | `'…'`, `N'…'` | `E'…'` | `"…"`, `$$…$$`, `U&'…'`(설정이 꺼지면 서버가 거절) | `B'…'`, `X'…'` |
| MySQL, MariaDB | `'…'`, `N'…'`, `_utf8'…'`, `DATE'…'`, `@'…'`은 `NO_BACKSLASH_ESCAPES`. `"…"`와 `@"…"`는 `ANSI_QUOTES`도 | | `` `…` ``, `` @`…` `` | `x'…'`, `b'…'` |
| SQL Server | | | `'…'`, `N'…'`, `"…"`, `[…]` | |
| Oracle | | | `'…'`, `N'…'`, `"…"`, `q'[…]'`, `nq'{…}'` | `U'…'`(`\` 뒤에 16진수 네 자리만) |

- PostgreSQL에서 다음 줄에 이어 쓴 문자열은 첫 조각의 규칙을 따른다. `E'a'` 다음 줄의 `'\''`는 `E`가 없어도 이스케이프다. 거절하지 않고 그대로 읽는다: 거절만 하면 공유 세션의 판단이 그 안의 COMMIT을 보지 못한다.
- MySQL과 MariaDB에서 힌트(`/*+ … */`)는 따옴표 안이라도 첫 `*/`에서 끝난다.
- 모르는 DB의 글(1121의 모든 방법)에 `\`가 있으면, `@` 뒤에 따옴표가 오거나 접두어가 있는 문자열(`E'…'`, `B'…'`, `X'…'`, `R'…'`, `U&'…'`)이 있을 때 읽기가 아니다.

### 확인한 결과

- 공유 세션에서 이어 쓴 문자열 뒤의 COMMIT(`runSql`, `runScript` 글 세 개씩): 고치기 전에는 사용자의 커밋하지 않은 행이 커밋됐고, 지금은 모두 거절된다.
- 두 문장이 든 글은 다섯 서버와 SQLite에서 읽기가 아니다. 둘째 부분이 비었거나 주석뿐이면 문장 하나로 본다(PostgreSQL, MySQL, MariaDB는 주석이 남으면 묻는다).
- `runScript`의 등급 판단에 걸린 시간(전 → 후): INSERT 2,000개는 PostgreSQL 3.2 → 5.0초, MySQL 2.0 → 3.3초, SQL Server 1.8 → 3.0초. 1 MB 문자열 하나는 0.4~0.7초로 거의 같고, 1 MB의 여러 행 INSERT는 2.9~4.0 → 4.8~5.9초.
- 서버가 실제로 숨은 문장을 실행한 SQL Server의 글 46개를 다시 판단: 읽기 0. 다섯 서버에서 붙여 쓴 글 43개씩: 읽기 0.
- 위 표의 글을 도구마다 다시 실행: 바뀐 행 없음.
- 보통 쓰는 조회를 서버마다 40개(MariaDB 41개): 이 규칙 때문에 새로 묻는 것 0. 구문 해석에 실패해 전부터 묻던 것은 따로다.

### 한계

- `\`로 끝나는 문자열 뒤에 다른 문자열이 있고 그것도 `\`로 끝나면(`'C:\', 'D:\'`) 다른 방법에서 글자가 문자열에 바로 붙어 묻는다.
- 받은 글을 실행하는 함수(`query_to_xml` 등) 안의 문장은 문자열이라 보이지 않는다. 그래서 그런 함수는 목록에 없고 언제나 묻는다(아래 "다섯 서버의 함수").

## 다섯 서버의 함수 (작업 1121, 2026-12-28)

읽기 전용 트랜잭션은 테이블만 지킨다. 조회가 부르는 함수는 그 밖의 일을 할 수 있고, 26.4.4까지 읽기 도구는 묻지 않고 불렀다. 테스트 서버에서 `runReadOnlySql`로 확인한 것(접속 계정의 권한에 달렸다):

| 서버 | 조회 | 서버가 한 일 |
| --- | --- | --- |
| PostgreSQL | `SELECT lo_export(…, '/dev/null')` | 서버의 파일에 씀. `countRows`의 조건과 `compareQueryResults`에서도 |
| PostgreSQL | `pg_read_file`, `pg_ls_dir`, `pg_stat_file` | 서버의 파일과 폴더를 읽음 |
| PostgreSQL | `query_to_xml('…', …)` | 받은 글을 실행 |
| PostgreSQL | `pg_try_advisory_lock(…)` | 잠금을 가짐 |
| MySQL, MariaDB | `LOAD_FILE('…')` | 실행. 서버의 `secure_file_priv`가 범위를 정함 |
| Oracle | 자율 트랜잭션인 사용자 함수(괄호 없이도) | 행을 쓰고 커밋함 |
| Oracle | `UTL_HTTP`, `HTTPURITYPE`, `UTL_INADDR` | 연결을 시도. 서버의 네트워크 목록(ACL)만 막음 |
| SQL Server | `sys.dm_os_file_exists('\\서버\공유\…')`, `sys.dm_os_enumerate_filesystem` | 서버의 파일과 폴더를 봄. 다른 컴퓨터의 공유 경로도 받음 |
| SQL Server | `OPENDATASOURCE`, `OPENQUERY`, 네 부분 이름 | 다른 서버에 연결을 시도. 서버의 설정과 연결된 서버의 목록만 막음 |

에이전트의 트랜잭션이 열려 있으면 읽기 도구는 그 안에서 실행한다. PostgreSQL, MySQL, MariaDB에서는 조회가 부른 사용자 함수가 쓴 행이 그 트랜잭션에 남았다.

### 결정

- **"읽기에서 부를 수 있는 함수"와 같은 규칙이고, 목록이 서버마다 따로다(`ServerReadFunctions`).** 그 서버에 없는 이름이 목록에 있으면 사용자가 만든 함수가 그 이름으로 지나간다(PostgreSQL에 만든 `nvl`).
- **사용자가 만든 함수는 다섯 서버에서도 묻는다.** 까닭은 Oracle의 자율 트랜잭션이다: `PRAGMA AUTONOMOUS_TRANSACTION`인 함수는 읽기 전용 트랜잭션 안에서도 행을 쓰고 커밋했다.
  다른 서버에서도 함수는 파일, 다른 서버, 시퀀스에 닿을 수 있다. 읽기 도구는 거절하면서 함수의 이름과 `runSql`을 말하고, `runSql`의 확인 요청은 첫 줄에 함수의 이름을 적는다.
- **`exportData`는 사용자 함수를 부르는 조회를 늘 묻고 내보낸다.** 거절하면 `SELECT dbo.fn_x(c) …`를 파일로 받을 길이 없다. 그런 호출의 수준은 위험이고, 이 도구의 위험한 호출은 어떤 규칙으로도 묻지 않고 실행되지 않는다.
  확인 요청은 첫 줄에 함수의 이름을 적고, 조회는 전처럼 읽기 전용 트랜잭션에서 실행한다. 이런 호출은 파일만이 아니라 DB를 바꿀 수 있는 것으로 본다. 그래서 같은 조회를 `runSql`로 실행할 때처럼 읽기 전용 연결과 쓰기 시간 밖에서는 거절하고,
  연결 이름을 적는 설정도 지킨다. 숨은 문장이 있는 글은 거절한다: 그 문장은 읽기 전용 트랜잭션을 끝낼 수 있다. 물은 뒤 실행하기 전에 판단이 달라지면 실행하지 않는다.
- **시스템 스키마를 붙인 이름은 받는다**(`pg_catalog.`, MySQL `sys.`, SQL Server `sys.`, Oracle `SYS.` 패키지). 다른 스키마를 붙인 이름은 묻는다.
- **받은 글을 실행하는 함수는 어느 목록에도 넣지 않는다.** PostgreSQL은 `query_to_xml`, `query_to_xmlschema`, `query_to_xml_and_xmlschema`, `cursor_to_xml`, `table_to_xml`, `schema_to_xml`, `database_to_xml` 계열과
  `ts_stat`, 질의를 받는 `ts_rewrite`다. Oracle은 `DBMS_XMLGEN`과 `DBMS_SQL`이다.
- **Oracle `DBMS_XPLAN.DISPLAY`는 인자를 본다.** 첫 인자(테이블)와 넷째 인자(`filter_preds`)가 조회의 글이 된다. 넷째 인자에 쓴 함수가 실행되어 행을 쓰는 것을 확인했다. 첫 인자가 `NULL`이나 `'PLAN_TABLE'`이고 넷째 인자가 없을 때만 읽기다.
- **비밀번호나 연결 문자열을 스스로 돌려주는 것은 넣지 않는다.** `DBMS_METADATA.GET_DDL`은 형식이 문자열로 적혀 있고 USER나 DB_LINK가 아닌 것만 받는다. 이런 값을 보여 주는 뷰는 함수가 아니라서 보지 않는다(한계).
- **SQL Server의 `value`, `query`, `nodes`, `exist`는 인자가 문자열일 때만 받는다.** XML 열의 메서드와 모양이 같은 사용자 함수(`dbo.value('a', 'b')`)는 가려내지 못한다. 서버에 묻지 않는 까닭:
  SQL Server의 함수는 테이블에 쓰지 못하고, 묻는 문장의 시간 초과는 `XACT_ABORT`가 켜진 세션에서 사용자의 트랜잭션을 끝낼 수 있다. 기하 형식과 CLR 형식의 메서드는 묻는다.
- **다른 서버의 이름.** SQL Server의 네 부분 이름(`srv.db.dbo.t`)과 Oracle의 `이름@링크`는 묻는다. 세 부분 이름은 같은 서버라 읽기다.
- **따로 사야 하는 기능은 묻는다.** Oracle `DBMS_XPLAN`의 `DISPLAY_AWR`, `DISPLAY_WORKLOAD_REPOSITORY`, `DISPLAY_SQLSET`이다.
- **`createView`에 준 조회는 부르는 함수를 보지 않는다.** 실행하지 않고, 만들 뷰의 글을 사용자가 확인한다. 조회 하나인지, 숨은 문장이 없는지는 본다.

### 제품마다 쓰는 목록

| 목록 | 제품을 아는 방법 | 이 목록을 쓰지 않는 같은 규약의 제품 |
| --- | --- | --- |
| PostgreSQL | PostgreSQL 드라이버이고 버전 글에 다른 제품의 이름이 없음 | Redshift, CockroachDB, Greenplum, YugabyteDB, Materialize, RisingWave, CrateDB, openGauss, GaussDB, Vertica |
| MySQL, MariaDB(목록 따로) | 버전 글에 다른 제품의 이름이 없음 | TiDB, OceanBase, StarRocks, Doris, SingleStore, Vitess, ClickHouse, PolarDB, Sphinx, Manticore |
| SQL Server | 제품 이름이 Microsoft SQL Server | |
| Oracle | 제품 이름이 Oracle과 같음 | 이름이 다른 호환 제품 |

- 오른쪽 열과 그 밖의 모든 제품은 "읽기에서 부를 수 있는 함수"의 목록과 모든 읽기 방법으로 판단한다. 모르는 제품이면 더 많이 묻는다.
- 자기 이름을 말하지 않는 제품은 가려내지 못하고 그 규약의 목록으로 판단한다: SQL Server라고 답하는 Babelfish, 따로 찾지 않는 Aurora와 Azure Database.
- 위 제품들에 연결해 보지는 않았다. 제품 이름과 버전 글을 보는 코드로 판단한 것이다.

## 괄호 없는 호출 (작업 1121, 2026-12-28)

Oracle은 인자가 없는 함수를 괄호 없이 부르고(`f`, `pkg.f`, `schema.pkg.f`, 시노님), PostgreSQL은 인자가 하나인 함수를 점으로 부른다(`t.f`는 행 전체를 넘긴 `f(t)`, `(값).f`는 `f(값)`). 글만 보면 열과 같다.

- **글에 나온 이름을 모아 읽기 전에 서버의 카탈로그에 묻는다(`BareCalls`).** 이름이 열의 자리인지 가려내지 않는다. 자리를 틀리게 읽으면 호출이 빠지지만, 이름을 모두 물으면 드물게 한 번 더 확인할 뿐이다.
  - PostgreSQL: 점 뒤에 오고 여는 괄호가 뒤따르지 않는 이름을 `pg_proc`에서 찾는다. 인자 하나로 부를 수 있는 것만이다. 확장이 만든 IMMUTABLE 함수는 뺀다: PostGIS에는 `geometry(geometry)`가 있고 `t.geometry`는 거의 언제나 열이다. `t.*`는 아무것도 부르지 않는다.
  - Oracle: 모든 이름을 현재 스키마, 글에 나온 스키마, 공용 시노님에서 찾는다. 인자가 있어야 하는 함수는 뺀다: 공용 시노님 `X`, `Y`, `AREA`, `WITHIN`은 공간 함수다. 시노님의 시노님은 묻고, 데이터베이스 링크를 가리키는 시노님은 다른 서버를 읽는다고 말한다.
    괄호가 있는 호출도 현재 스키마에 같은 이름의 함수나 패키지가 있는지 본다(`DBMS_RANDOM`이라는 사용자 패키지).
- **같은 자리에서 묻는다.** 조회를 실행할 세션, DB, 스키마다. 저장한 쿼리는 `@database`와 `@schema`, `compareQueryResults`는 쪽마다 자기 연결이다.
- **트랜잭션을 바꾸지 않는다.** PostgreSQL에서 실패한 문장은 열린 트랜잭션을 오류 상태로 만든다. 그래서 에이전트나 사용자의 트랜잭션이 열려 있으면 savepoint 안에서 묻고 되돌린다.
- **5초 안에 답이 없거나, 실패하거나, 이름이 900개를 넘으면 읽기가 아니다.** 까닭을 말한다. 연결이 끊기면 다른 도구처럼 그것을 알린다.
- **스크립트는 문장마다가 아니라 한 번 묻는다.** `runSql`과 `runScript`의 수준은 어차피 쓰기 이상이라 묻지 않고 정하고, 확인 요청에 적을 까닭만 묻는다.
- 다른 서버는 괄호 없이 함수를 부르지 못한다.

### 확인한 결과

보통 쓰는 조회를 서버마다 실제로 실행했다. 묻는 것은 모두 구문 해석에 실패해 전부터 묻던 글(`EXPLAIN (…)`, `trim(both …)`, `TABLESAMPLE`, `IIF(a > b, …)`, `INDEX` 힌트 등)이고, 함수 목록 때문에 새로 묻는 것은 없다.

| 서버 | 보통 쓰는 조회 | 읽기 | 위험한 조회 | 읽기 |
| --- | --- | --- | --- | --- |
| PostgreSQL 17 | 50 | 47 | 69 | 0 |
| SQL Server | 54 | 50 | 26 | 0 |
| MySQL | 53 | 49 | 20 | 0 |
| MariaDB | 52 | 48 | 20 | 0 |
| Oracle | 56 | 52 | 45 | 0 |

- `exportData`: 사용자 함수를 부르는 조회는 연결 규칙과 전체 규칙이 자동 실행이어도 물었고, 허용하면 파일을 썼다(PostgreSQL, SQL Server). 행을 쓰는 함수는 PostgreSQL과 MySQL이 읽기 전용 트랜잭션에서 거절해 파일도 행도 남지 않았다.
  묻는 동안 같은 이름의 함수가 생기면 실행하지 않았다.
- 열린 트랜잭션: PostgreSQL에서 에이전트의 `BEGIN` 뒤와 "단일 연결"의 사용자 트랜잭션 안에서 물음이 시간 초과로 세 번씩 실패해도, 앞뒤에 넣은 행이 모두 커밋됐다. 이미 오류 상태인 트랜잭션은 읽기가 아니라고 답한다.
- 한 문장을 판단하는 데 더 드는 시간은 서버와 오가는 시간이 거의 전부다. 테스트 서버(왕복 45~65 ms)에서 Oracle은 0.15~0.7초, 연결한 뒤 첫 조회는 3.8초까지 걸렸다. 물음 자체는 객체 70,058개와 시노님 13,679개인 Oracle에서 25~50 ms다.
  PostgreSQL은 점이 있는 이름이 있을 때만 묻고 40~160 ms다. 함수 2,000개를 더한 DB에서도 같았다.
- `SELECT` 300개인 스크립트: 확인 요청까지 Oracle 2.7~3.0초, PostgreSQL 3.5~4.5초. 묻지 않는 SQL Server도 2.3~5.9초로, 대부분 글을 읽는 시간이다.

### 한계

- 뷰, 열의 기본값, 연산자, 형 변환, 도메인의 검사가 안에서 부르는 함수는 조회의 글에 없어서 보이지 않는다.
- 뷰가 보여 주는 값은 가리지 않는다. PostgreSQL `pg_user_mappings`, Oracle `DBA_DB_LINKS`와 같은 뷰에는 다른 서버의 계정이 있다. 무엇이 보이는지는 연결한 계정의 권한이다.
- PostgreSQL은 내장 함수의 이름에 다른 인자의 함수를 더할 수 있다. 사용자 형식에 만든 `upper(mytype)`은 목록의 `upper`와 구분되지 않는다.
- MySQL과 MariaDB는 `IGNORE_SPACE`가 꺼져 있으면 `NOW ()`처럼 빈칸이 있는 이름을 사용자 함수로 읽을 수 있다. 목록의 이름이면 읽기로 본다.
- SQL Server에서 연결된 서버의 테이블을 가리키는 시노님은 보통 테이블로 보인다.
- Oracle의 인자 없는 사용자 함수나 PostgreSQL의 인자 하나인 사용자 함수와 이름이 같은 열은 묻는다.
- `compareQueryResults`, `sampleRows`, `countRows`는 사용자 함수를 부르는 조회를 거절하고 `runSql`을 권한다. 이 도구들에는 까닭을 말하고 물을 자리가 없다.
- 목록에는 서버의 새 버전에 있는 이름도 있다(PostgreSQL 18의 `uuidv7`, MariaDB 10.6의 `to_char`). PostgreSQL, MySQL, MariaDB의 옛 버전에 사용자가 그 이름으로 만든 함수는 내장 함수로 본다. Oracle은 괄호가 있는 이름도 서버에 물어서 찾는다.

## 열린 트랜잭션 안의 읽기 (작업 1116, 2026-12-29)

에이전트의 트랜잭션이 열려 있으면 읽기 도구도 그 안에서 읽는다. 26.4.4까지는 읽기가 그 트랜잭션을 건드릴 수 있었고, 건드린 것을 결과가 말하지 않았다.

| 상황 | 26.4.4까지 | 지금 |
| --- | --- | --- |
| PostgreSQL, 읽기의 오류(없는 열, 0으로 나누기, 취소, 시간 초과, 교착 상태) | 트랜잭션이 중단됨. 앞 변경을 커밋할 수 없음 | 트랜잭션이 그대로 열려 있음 |
| PostgreSQL, 뷰나 함수 뒤에 숨은 쓰기 | 묻지 않고 트랜잭션에 씀 | 서버가 거절 |
| MySQL·MariaDB, 뷰 뒤의 함수가 하는 쓰기 | 묻지 않고 트랜잭션에 씀 | 저장점까지 되돌림 |
| SQL Server의 형 변환 오류, MySQL·MariaDB의 교착 상태, 끊긴 세션 | 도구에 따라 트랜잭션이 없어진 것을 말하지 않음 | 어느 도구든 말함 |
| 그 뒤의 쓰기 | 앞 변경 없이 바로 커밋됨 | 묻지 않고 한 번 거절. "Nothing was run: …" |
| 그 뒤의 `commitTransaction` | 성공 | 묻지 않고 거절. "This call committed nothing: …" |
| 그 뒤의 `rollbackTransaction` | 성공, 다른 말 없음 | "There was nothing left to roll back: …" |
| `getTransactionStatus` | 열려 있는지만 | PostgreSQL이 중단했거나 없어진 트랜잭션도 말함 |

- **저장점**(`AgentSql.runUndone`): `SAVEPOINT` 뒤에 읽고, 성공하든 실패하든 `ROLLBACK TO`와 `RELEASE`를 보낸다. 바깥 트랜잭션은 끝내지 않는다.
  PostgreSQL에서는 저장점 안에서 `SET TRANSACTION READ ONLY`도 보낸다. `ROLLBACK TO`가 이 설정도 되돌리므로 뒤의 쓰기는 그대로 된다.
- **되돌리지 못하면** 읽기 자신의 오류를 먼저 말한다. 끊긴 세션의 문장을 새 세션에서 다시 보내지 않는다.
- **SQL Server에는 저장점을 두지 않는다.** 트랜잭션을 롤백하는 오류는 저장점도 없앤다. Oracle에는 필요하지 않다. 오류는 그 문장만 되돌리고, SELECT 안의 쓰기는 서버가 거절한다.
- **없어졌는지는 서버에 묻는다.** 호출 전에 열려 있던 트랜잭션이 오류 뒤에 없을 때만 적는다(`lostTransactions`). 열린 것이 없던 읽기의 실패는 적지 않는다.
  쓰기가 실패했을 때도 같다. 실패한 SQL에 `COMMIT`이 있으면 적지 않는다. 프로시저가 커밋했을 수는 있으므로 쓰기 뒤에는 "unless that committed them"이라고 덧붙인다.
- **적는 단위는 세션을 고르는 자리(연결, DB, 스키마)다.** 없어진 세션은 닫히고 다음 쓰기는 그 자리의 아무 세션에나 간다. 다른 DB의 쓰기는 거절하지 않는다.
  쓰기를 한 번 거절하거나 커밋·롤백에 답하면 지운다. 확인을 묻는 동안 없어진 것도 문장을 보내기 전에 거절한다.
- 스크립트는 전부터 트랜잭션을 잃은 문장에서 멈춘다(위 "배치의 부분 실패"). 그 뒤의 쓰기도 이제 거절한다.

한계:

- MySQL·MariaDB: 트랜잭션이 없는 테이블(MyISAM)에 쓴 것, 사용자 변수, `GET_LOCK`은 저장점으로 되돌아가지 않는다. 뷰 뒤에 숨은 함수만 해당한다. 열린 트랜잭션은 읽기 전용으로 바꿀 수 없다.
- Oracle의 자율 트랜잭션은 바깥 트랜잭션과 따로 커밋된다.
- PostgreSQL이나 MySQL의 방식으로 접속하는 다른 제품은 저장점의 동작을 확인하지 않아 전과 같다.
- 프로시저나 배치가 자기 CATCH에서 롤백하고 오류 없이 끝나면 성공이다. 결과의 `transactionOpen`이 false인 것만 알 수 있다.
- 적어 둔 것은 다른 대화의 쓰기도 한 번 거절할 수 있다. 보내지 않은 것이라 다시 부르면 된다.

## 호출이 쓰는 세션 (작업 1158, 2026-12-29)

에이전트의 열린 트랜잭션은 세션 하나의 것이다. 그래서 같은 곳에서 하는 호출은 같은 세션을 써야 하고, 결과는 그 호출이 쓴 세션을 말해야 한다. 26.4.4까지 둘 다 틀렸다.

- 호출은 적힌 이름대로 세션을 골랐다. `database` 없이 `BEGIN`을 하고 기본 DB의 이름을 적어 쓰면 다른 세션이라, 그 쓰기는 트랜잭션 밖에서 바로 커밋됐다. 적고 시작한 뒤 적지 않아도 같았다.
- 결과의 `transactionOpen`은 그 연결의 어느 세션이든 트랜잭션이 있으면 `true`였다. 그래서 이미 커밋된 쓰기를 "커밋되지 않았다"고 답했다.

| 상황 | 26.4.4까지 | 지금 |
| --- | --- | --- |
| 열린 트랜잭션, 다음 쓰기가 기본 DB를 이름으로 정함(반대 차례도) | 바로 커밋. "커밋되지 않았다"고 답함. 롤백해도 남음 | 그 트랜잭션 안. 롤백하면 없어짐 |
| 같은 상황, SQL Server에서 대소문자만 다른 이름 | 위와 같음 | 그 트랜잭션 안 |
| 라이브러리 쿼리의 `@schema`가 세션이 시작하는 스키마 | 위와 같음 | 그 트랜잭션 안 |
| 같은 상황, SQL Server의 `countRows` | 에이전트 자신의 잠금을 기다림 | 트랜잭션 안에서 읽음 |
| 정말 다른 DB나 스키마에 쓰기 | 바로 커밋. "커밋되지 않았다"고 답함 | 바로 커밋. `transactionOpen: false`이고, 다른 세션에 열린 트랜잭션이 있으며 롤백해도 이 쓰기는 남는다고 말함 |
| 트랜잭션이 없어진 뒤 첫 쓰기가 기본 DB를 이름으로 정함 | 거절하지 않고 바로 커밋 | 한 번 거절(위 "열린 트랜잭션 안의 읽기") |

- **한 자리에 열쇠 하나**(`AgentSql.createKey`): 정한 DB가 연결의 기본 DB이거나 정한 스키마가 세션이 시작하는 스키마이면 정하지 않은 것과 같은 열쇠다. 이름은 모델에서 찾은 철자로 비교한다.
  서버가 대소문자를 가르면 다른 이름은 찾지 못했다고 전처럼 거절한다.
- **어디서 시작하는지는 첫 세션이 말한다**(`AgentSql.findKey`). 사용자 세션의 지금 DB를 보지 않는다. 사용자가 바꿀 수 있고, 에이전트의 새 세션은 거기서 시작하지 않는다. 그 세션을 그 호출이
  쓰므로 연결이 늘지 않는다. 새 세션이 전과 다른 곳에서 시작하면(서버의 기본값이 바뀜) 다시 적고 열쇠를 다시 만든다.
- **열쇠를 믿고 끝내지 않는다.** 문장을 보내기 전에 세션이 정한 DB와 스키마에 있는지 확인한다(`applyPlace`).
- 세션의 스키마를 바꿀 수 없는 서버(SQL Server, MySQL, MariaDB)에서는 스키마로 풀을 나누지 않는다. 정한 스키마는 확인만 한다.
- **결과는 그 호출이 쓴 세션을 말한다**(`AgentSql.isCallTransactionOpen`).

한계:

- DB는 바꾸지 않고 기본이 아닌 DB의 기본 스키마만 이름으로 정한 호출은, 한 연결로 여러 DB를 쓰면서 스키마도 바꿀 수 있는 다른 제품에서는 여전히 다른 세션이다. 결과는 맞게 말한다.
- MySQL·MariaDB·Oracle의 암묵적 커밋 질문(위 "트랜잭션 안전")은 다른 세션의 트랜잭션도 목록에 넣는다. 다른 DB를 정한 DDL은 그것을 커밋하지 않지만, 덜 묻는 것보다 낫다고 보아 그대로 둔다.
- 단일 연결은 전과 같다. 세션이 하나뿐이다.

## 호출의 DB와 드라이버 (작업 1216, 2026-12-29)

MySQL 드라이버(Connector/J)의 `Connection.getCatalog()`는 드라이버가 기억하는 DB다. 문장으로 보낸 `USE`는 모른다. Chromite는 세션의 DB를 `USE` 문장으로 바꾸고, 사용자의 스크립트도 그렇게 한다.
26.5.0까지 도구는 DB 없이 적은 이름을 드라이버가 기억하는 DB로 채웠다. 그래서 세션은 부탁받은 DB에 있는데 문장은 연결의 기본 DB를 가리켰고, 도구는 성공이라고 답했다.
MySQL 드라이버로 연결한 MySQL과 MariaDB가 그렇다. MariaDB 드라이버는 `USE`를 알아채서 맞았다.

기본 DB가 A인 연결에서 `database`(또는 `setCurrentDatabase`)로 B를 정한 호출:

| 도구 | 26.5.0까지 | 지금 |
| --- | --- | --- |
| `insertRows`, `updateRows`, `deleteRows`, `importCsv`, `copyTable`(원본과 대상) | A의 테이블을 읽고 씀 | B |
| `changeSchema`(`dropTable`도), `previewDdl` | A의 객체를 만들고 바꾸고 지움. 확인 요청에도 A로 보임 | B |
| `sampleRows`, `countRows`, `profileColumns`, `describeTable`, `getObjectDdl`, `listTables`, `listSchemas`, `listRoutines`, `searchObjects`, `exportData`의 `table` | A를 읽음 | B |
| 문장을 그대로 보내는 도구(`runSql`, `runReadOnlySql`, `runScript`, `explainQuery` 등) | B | B |
| 공유 세션에서 사용자가 `USE B`를 한 뒤 A를 정한 호출 | 통과. `runSql`은 B에 씀 | 거절. 세션이 B에 있다고 말함 |
| 같은 때 B를 정한 호출 | 세션이 A에 있다며 거절 | B |
| 기본 DB가 없는 연결, DB를 정하지 않은 호출 | 문법 오류나 빈 목록 | 실행하기 전에 거절 |

- **한 자리에서 정한다**(`AgentNames.currentDatabase`): MySQL·MariaDB는 `SELECT DATABASE()`로 서버에 묻고, 나머지는 드라이버에 묻는다. 이름을 채우는 `AgentNames.resolve`와 목록 도구가 모두 이것을 쓴다.
  값 검사(`MySQLWriteCheck`), FLOAT 키 찾기, 열 형식 바꾸기의 행 검사는 채운 이름을 그대로 받으므로 쓰는 테이블과 같은 테이블을 본다. DB를 적은 이름은 묻지 않는다.
- **서버의 답이 이긴다**(`AgentSql.checkDatabase`): 전에는 서버의 답이 다르더라도 드라이버의 답이 같으면 통과했다. 그 갈래는 일반 드라이버를 위한 것이었다. 세션을 문장으로 물어보는 일반 연결은 스키마 이름을 DB 이름으로
  알리거나 DB를 모를 수 있다. 그래서 이제 드라이버에는 모델이 DB를 모르거나 모델의 이름이 세션의 스키마일 때만 묻는다.
- 대소문자만 다른 이름은 전처럼 모델이 같은 DB로 찾을 때만 같다(`isSame`, `isSessionDatabase`).
- **답을 받지 못하면 거절한다.** 기억한 이름으로 짐작하지 않는다.
- 사용자의 세션은 바꾸지 않는다. 드라이버의 기억을 맞추려고 `setCatalog`를 부르는 방법은 쓰지 않았다. 공유 세션에서 `USE`를 보내게 된다.
- **확인 요청이 DB를 보인다**(`AgentNames.describeTable`): `insertRows`, `updateRows`, `deleteRows`, `importCsv`, `copyTable`(원본과 대상), `exportData`의 `table`의 "실행할 내용"은 문장이 쓸 이름을 그 호출의 세션에서 채워 `DB.테이블`이나
  `DB.스키마.테이블`로 적는다. 26.5.0까지는 모델이 쓴 이름 그대로라 어느 DB인지 보이지 않았다. DB를 정할 수 없으면 묻기 전에 거절한다.
  - 묻는 동안 사용자가 공유 세션을 다른 DB로 옮기면 실행하지 않고, 허용한 테이블과 지금의 테이블을 함께 말한다(`describeTarget`).
  - 물으려고 연결을 열지 않는다. 연결되지 않은 연결은 호출이 적은 이름과 DB를 그대로 보이고(`t (database B)`), 허용한 뒤에 연결한다. `copyTable`의 원본 연결도 같다.
- 비용: DB 없이 적은 이름마다 서버에 한 번 더 묻는다. 테이블을 읽지 않는 문장이다.
- 확인하지 못함(서버 없음): Netezza, Cloudflare D1과 일반 드라이버의 다른 제품. 이 제품들의 지금 DB는 전처럼 드라이버가 말한다.
  일반 드라이버에 MySQL 프로토콜의 드라이버 파일(Connector/J)을 넣은 연결은 다루지 않는다: 모델이 드라이버의 답을 쓰므로(`GenericExecutionContext`), 공유 세션에서 사용자가 `USE`를 한 뒤에는
  세션이 있는 DB를 잘못 알 수 있다.

## 둘째 연결의 규칙 (작업 1231, 2026-12-29)

연결 인수 밖에서 연결을 하나 더 쓰는 도구가 넷 있다: `copyTable`(원본), `compareQueryResults`(`connectionB`), `connection` 없이 부른 `runLibraryQuery`(쿼리에 적힌 대상)와 `runMonitoringChecks`(쿼리마다 적힌 대상).
26.5.1까지 실행기는 그 연결의 규칙을 보지 않아, 막거나 묻게 한 연결을 이 인수로 대면 묻지 않고 읽었다. 회사 정책의 상한만 보았다.

- **두 판정 가운데 엄한 쪽이 이긴다**(`AIToolPolicy.limitByOther`). 둘째 연결은 이 도구에 정한 규칙으로, 없으면 읽기로 판정한다. 네 도구 모두 그 연결에서는 읽기만 하기 때문이다. 그래서 원본 연결에서 `copyTable`을 막으면 그 연결에서
  복사해 가는 것도 막힌다. 순서는 위 "설정과 판정 순서"와 같다(전역 규칙도 든다).
- **이유가 연결과 규칙을 말한다**: `connection rule for @READ on connection 'src'`. 두 연결이 다 물으면 질문은 하나고 둘 다 적는다.
- **둘째 연결이 물으면 "이 연결에서 항상 허용"을 보이지 않는다.** 그 칸은 `connection`의 연결에 규칙을 만들어, 다음 호출도 그대로 묻는다.
- 두 인수가 같은 연결이면 한 번만 판정한다.
- **`runMonitoringChecks`는 그 연결의 쿼리만 건너뛴다**(`SKIPPED`와 이유). 실행하면서 연결을 하나씩 찾으므로 앞에서 물을 수 없다. `connection`을 주면 그 연결의 규칙으로 판정한다. 모든 연결의 규칙은 호출 자체의 판정에 이미 들어 있어
  건너뛰는 까닭이 되지 않는다(`AIToolPolicy.getReadRefusal`).
- 서버에 더 보내는 것은 없다.

**확인한 결과**(MariaDB, MCP와 앱 안의 채팅에서 같음). `connection`은 `dst`, 둘째 연결은 `src`다.

| `src`의 규칙 | `copyTable`, `compareQueryResults`, `runLibraryQuery` | `runMonitoringChecks` |
|---|---|---|
| 없음 | 묻지 않고 실행(전과 같음) | 모두 실행 |
| `@READ`나 그 도구를 확인 | `src`를 적은 질문 하나, "항상 허용" 없음. 답할 화면이 없으면 거절 | `src`의 쿼리만 건너뜀 |
| `@READ`나 그 도구를 막음 | 거절 | `src`의 쿼리만 건너뜀 |
| `@READ`는 막고 그 도구는 허용 | 실행 | 모두 실행 |

## 질문의 데이터베이스 (작업 1231, 2026-12-29)

SQL Server와 PostgreSQL의 문장은 스키마까지만 말한다. 26.5.1까지 `changeSchema`와 `runSql`의 질문은 어느 데이터베이스인지 보이지 않았다: `CREATE TABLE "dbo"."t"`가 `master`에 갈지 `sales`에 갈지 알 수 없었다.

- "실행할 내용"의 첫 줄이 `-- database: sales`다(`AgentNames.describeDatabase`). 라이브러리 쿼리의 질문이 이미 쓰는 모양이다. `changeSchema`와 `QueryTools`의 도구(`runSql`, `runScript`, 규칙이 묻게 한 `runReadOnlySql`)가 쓴다.
- **보이기만 한다.** 서버에 보내는 글, 감사 기록, 허용 규칙은 그대로다.
- **이름은 호출이 실행될 세션의 것이다**(`AgentSql.getCallDatabase`). 에이전트 자신의 세션은 호출마다 시작 자리로 돌아가므로 그 자리의 이름을, 공유 세션은 드라이버가 아는 지금의 DB를 쓴다. 문장을 보내지 않는다. 에이전트의 세션이 아직 없으면
  질문 앞에서 연다. 그 호출이 쓸 세션이고, 거절하면 다음 호출이 쓴다.
- **묻는 동안 공유 세션이 다른 DB로 옮겨지면 실행하지 않는다.** 실행기가 허용받은 미리보기와 지금의 것을 비교한다(`AIToolExecutor`).
- 연결되지 않은 연결은 호출이 적은 `database`만 보인다. 물으려고 연결하지 않는다. `changeSchema`는 문장을 만들려고 전부터 연결한다.
- MySQL, MariaDB, Oracle은 넣지 않았다. 스키마 위의 단계가 없어, `changeSchema`의 문장은 이미 `DB.테이블`이나 `스키마.테이블`이다.

**확인한 결과**(SQL Server 2022, PostgreSQL). `runSql`, `runScript`, `changeSchema`(만들기와 지우기), `runReadOnlySql`의 질문이 연결의 기본 DB, `database`로 정한 DB, `setCurrentDatabase`로 정한 DB를 보였고, 허용한 문장의 `db_name()`이 같은 이름을 답했다.
앞 호출이 `USE`로 세션을 옮긴 뒤에도 맞았다. 공유 세션에서 질문이 떠 있는 동안 창에서 `USE`로 옮기면 `runSql`도 `changeSchema`도 실행되지 않았다. 없는 DB를 정한 호출은 묻기 전에 거절한다.

## 질문의 제목 (작업 1265, 2026-12-29)

26.5.1까지 확인 요청의 제목은 읽는 도구에도 "데이터베이스를 바꾸는 도구를 실행하려고 합니다"였다. 읽기는 규칙이 묻게 했을 때만 묻는다. 파일만 쓰는 도구(`exportData`, 파일로 가는 백업)와 연결을 닫는 `disconnect`도 그랬다.

| 호출 | 제목 |
|---|---|
| 데이터베이스를 바꿀 수 있는 쓰기 | 데이터베이스를 바꾸는 도구 |
| 읽기, 데이터베이스가 아닌 것을 쓰는 도구 | 데이터베이스를 바꾸지 않는 도구 |
| 위험 | 위험한 도구 |
| 쿼리 창 글 고치기 | 쿼리 창의 글을 바꾸려고 함 |
| 열린 트랜잭션을 끝내는 호출 | 커밋하지 않은 트랜잭션을 끝냄 |

"읽는 도구"라고 하지 않은 것은 분류가 READ인 도구가 모두 데이터를 읽지는 않고(`cancelQuery`), 사용자가 알고 싶은 것은 바뀌는지이기 때문이다. 바꾸는지는 실행기가 읽기 전용 연결에 쓰는 판단 그대로다(`AIToolConfirmationRequest.changesDatabase`).
같은 말을 쓰는 다른 곳(권한 정책 화면의 읽기 전용 연결 설명, 읽기 전용 연결의 거절)은 그 판단이 맞는 호출에만 나와 그대로 두었다.

## copyTable의 기하와 객체 (작업 1329, 2026-12-30)

26.5.1까지 `copyTable`은 드라이버의 객체를 그 객체의 `toString()`으로 옮겼다. 데이터 전송은 원본 열과 대상 열의 값 처리기를 쓰므로 같은 테이블을 옮겨도 결과가 달랐다.

| 원본의 값 | 대상 | 26.5.1까지 `copyTable` | 지금(데이터 전송과 같음) |
|---|---|---|---|
| Oracle `SDO_GEOMETRY`, 객체, VARRAY | 글자 열 | `oracle.sql.STRUCT@4f2b…`이 저장되고 성공이라고 답함 | `[2001, 4326, [1, 2, null], null, null]` |
| Oracle `SDO_GEOMETRY` | `SDO_GEOMETRY` | ORA-17068 | 같은 값 |
| MySQL·MariaDB의 기하, WKT 글, NULL | Oracle `SDO_GEOMETRY` | ORA-17068 | 저장 |
| MySQL·MariaDB의 기하 | 글자 열 | 서버 안의 바이트 `0xe6100000…` | `SRID=4326;POINT (1 2)`, SRID가 0이면 `POINT (1 2)` |
| 글 `SRID=4326;POINT (1 2)` | MySQL·MariaDB의 기하 열, SQL Server `geometry`, `geography` | 서버가 거절 | SRID와 함께 저장 |
| MySQL·MariaDB의 기하(SRID 4326) | SQL Server `geometry` | SRID가 바뀐다고 거절 | SRID와 함께 저장 |
| MySQL·MariaDB의 기하 | SQLite의 기하 열 | 서버 안의 바이트가 그대로 저장됨 | 그 열의 형식(GeoPackage나 WKT) |
| H2 `GEOMETRY` `SRID=4326;POINT Z (1 2 3)` | H2의 기하 열, 글자 열 | `POINT (1 2)`: SRID, Z, M이 말없이 빠짐 | 그대로 |
| H2 `JSON` | H2의 `JSON` 열, 글자 열 | `"0x7b2261…"` | JSON |

- 도구가 자기 바인딩(`AgentValues`)을 쓰는 까닭: 행 도구가 받는 값은 모델이 쓴 JSON과 CSV의 글이고, 그 글의 뜻(시각의 오프셋, `0x…` 바이트, 배열)을 도구가 정한다. `copyTable`도 읽은 값을 같은 글로 바꿔 그 바인딩에 넘겼다.
  수, 글, 시각, 바이트는 그렇게 옮겨도 맞지만 드라이버의 객체에는 맞는 글이 없다.
- 고침(`CopiedObjects`): 도구가 글로 나타낼 수 없는 값만 데이터 전송처럼 옮긴다. 원본 열의 처리기가 읽고(`getValueFromObject`), 대상 열의 처리기가 받아 묶는다(`bindValueObject`). 글자 열에 넣을 글은 데이터 전송의
  `DatabaseTransferConsumer.getDriverObjectText`가 정한다. 형식마다의 규칙은 도구에 없다. MySQL의 기하를 WKT로 바꾸던 `AgentValues.getSpatialText`는 지웠다.
  - 처리기는 묶기만 한다. 문장은 전처럼 도구가 드라이버로 실행하므로 취소, 서버 메시지, MySQL의 경고 확인(`MySQLWriteCheck`)이 그대로다.
  - 드라이버가 오프셋 없이 주는 순간(PostgreSQL `timestamptz`, Oracle `TIMESTAMP WITH LOCAL TIME ZONE`)도 글자 열에는 데이터 전송의 글로 넣는다: `2026-12-30 04:32:03.123456+09:00`
    (작업 1327, [exact-times.md](exact-times.md) "글자 열로 복사하는 순간"). 다른 열에는 전처럼 도구가 읽은 글을 넣는다.
  - 대상 열은 모델에서 찾는다. SQLite의 기하 열이 WKT를 담는지 GeoPackage 값을 담는지는 모델의 열만 안다. 호출이 방금 만든 테이블은 드라이버가 말하는 열을 쓴다.
  - Oracle의 객체와 VARRAY 열은 원본 값이 무엇이든 처리기로 간다. 드라이버가 NULL도 형식의 이름과 함께만 받는다.
  - 같은 DB의 기하 열끼리는 읽은 바이트를, 이진 열에는 전처럼 원본의 바이트를 넣는다.
  - 처리기가 받지 못하는 값은 행과 열을 말하며 멈추고 아무 행도 쓰지 않는다: `Row 1, column v: Unsupported geometry value: …`. MySQL과 MariaDB의 기하 열은 Z나 M이 있는 값과 `POINT EMPTY` 같은 빈 도형을,
    Oracle은 빈 도형을 이렇게 거절한다([swing-data-transfer.md](swing-data-transfer.md) "MySQL과 MariaDB의 기하 열").
- 그대로 둔 차이: 원인이 다르고 도구의 규칙(위 "복사하고 내보내는 값")이거나 데이터 전송 쪽의 일이다.

| 값 | `copyTable` | 데이터 전송 |
|---|---|---|
| 이진 값을 글자 열에 | `0x00ff41` | UTF-8이 아니면 거절. SQLite에는 바이트 |
| 참거짓과 `BIT(1)`을 글자 열에 | `true` | MySQL·MariaDB의 `BIT(1)`, SQL Server의 `bit`, SQLite의 글자 열이면 `1` |
| MySQL·MariaDB `BIT(8)`을 글자 열에 | `0x0a` | `00001010` |
| MySQL·MariaDB `BIT(8)`을 PostgreSQL의 `bit(8)` 열에 | 서버가 거절 | 저장 |
| SQL Server `hierarchyid`, `rowversion`, `geometry`, `geography`를 글자 열에 | `0x5b40` | 거절. SQLite에는 바이트 |
| 0시, 소수 초를 글자 열에 | `2024-01-01 00:00:00`, `10:20:30.5` | `2024-01-01 00:00:00.0`, `10:20:30.500000` |
| 값이 제 오프셋을 갖는 시각을 글자 열에(Oracle `TIMESTAMP WITH TIME ZONE`, SQL Server `datetimeoffset`) | 드라이버의 글 `2024-02-29 10:20:30.5 +5:30` | `2024-02-29T10:20:30.500+05:30` |
| 시각을 Oracle의 `DATE`, `TIMESTAMP` 열에 | 거절 | 1970-01-01의 시각. MySQL·MariaDB의 `TIME`은 거절 |
| SQL Server `time(7)`을 PostgreSQL의 `time` 열에 | 일곱째 자리를 반올림 `10:20:30.123457` | 버림 `10:20:30.123456` |
| `infinity` 날짜, `24:00:00`, `100:20:30`, `-01:02:03`을 SQLite의 날짜, 시각 열에 | 거절 | 글 그대로 저장 |
| Oracle의 두 시간대 형식을 SQL Server `datetimeoffset`에 | 서버가 거절(`+5:30`, 지역 이름) | 저장 |
| 단정밀도의 `1.1`(SQL Server·PostgreSQL `real`, Oracle `BINARY_FLOAT`)을 더 정밀한 실수 열에, SQLite면 글자 열에도 | `1.1` | `1.1000000238418579` |
| H2 `DECFLOAT`의 `1E+100`을 글자 열에 | `1E+100` | 0을 모두 적음 |
| `NaN`을 `numeric`이나 SQLite의 숫자 열에 | 거절 | PostgreSQL에는 `NaN`, SQLite에는 거절 |
| H2의 수, 글, 참거짓, 바이트, 날짜와 시각의 배열을 글자 열에 | `[1,2]` | `{1,2}` |
| PostgreSQL `interval`을 글자 열에 | `1 days 2 hours 3 mins 4.5 secs` | `1 day 02:03:04.5` |
| PostgreSQL `money`를 다른 DB의 소수 열에 | 거절 | 저장 |

- 남은 것
  - Oracle의 기하를 SQL Server, MySQL, MariaDB의 기하 열에 넣으면 둘 다 거절한다. 원본 쿼리에서 `SDO_UTIL.TO_WKTGEOMETRY`로 읽는다.
  - `exportData`의 CSV와 XLSX는 Oracle의 객체와 VARRAY를 전처럼 드라이버 객체의 이름으로 쓴다(위 "배열과 객체").
  - SQL Server의 기하는 서버의 이진 형식이라 다른 DB의 기하 열은 둘 다 거절한다.
  - 확인하지 못한 것: PostGIS(시험 서버에 확장이 없다), Oracle의 `XMLTYPE`과 `JSON`(시험한 테이블스페이스에 만들 수 없었다).

## copyTable이 만드는 기하 열 (작업 1355)

- 26.6.0까지 `createTarget`은 다른 종류의 DB에서 온 기하에 이진 열(`BYTEA`, `VARBINARY(MAX)`, `BLOB`)이나 글자 열을 만들었다. 이진 열에는 원본 서버의 바이트가 들어가 대상에서 기하로 쓸 수 없었다.
- 지금은 데이터 전송과 같은 형식을 만든다(`CopyTypes.getGeometryType`): SQL Server `geometry`, Oracle `SDO_GEOMETRY`, H2와 MySQL, MariaDB의 기하 형식, SQLite `GEOMETRY`, PostgreSQL은 PostGIS가 있으면 `geometry`, 없으면 `text`.
  형식마다의 까닭과 담지 못하는 값은 [swing-data-transfer.md](swing-data-transfer.md) "다른 DB의 기하를 옮길 새 열"에 있다.
- 답에 만든 형식을 적는다: `"geometryColumns": {"v": "geometry"}`. 모델이 사용자에게 글자 열인지 기하 열인지 말할 수 있다.
- 새 열이 담지 못하는 값이 있으면 테이블을 만들기 전에 거절한다(`CopiedObjects.checkGeometries`). 도구는 매핑을 받지 않으므로 피할 방법은 테이블을 먼저 만드는 것이다:
  `Row 2, column V: the type MDSYS.SDO_GEOMETRY, which this copy gives the column, can't hold the geometry POINT EMPTY (Oracle has no empty shape). No table was created. Create the target table with a text type for the column, then copy with createTarget false.`
  기하가 아닌 바이트이면 글자 형식이 아니라 이진 형식을 권한다.
- 있는 테이블에 넣는 값(`createTarget` 없이)과 같은 종류의 DB 사이의 복사는 전과 같다.
- 확인: MySQL, MariaDB, H2, SQLite에서 SQL Server, Oracle, PostgreSQL, SQLite, MySQL, MariaDB, H2로. 만든 형식과 저장된 값이 데이터 전송과 같았고, 거절한 호출은 테이블을 남기지 않았다.
- 확인하지 못한 것: PostGIS(시험 서버에 확장이 없다).

## copyTable이 옮기는 배열 (작업 1410, 2027-01-02)

- 증상(26.6.0까지): 도구는 H2의 배열을 JSON 글로 바꿔 옮겼다. 그 글이 다른 값인 요소가 성공이라는 답과 함께 저장되었다.

| 원본 | 대상 | 26.6.0까지 | 지금 |
|---|---|---|---|
| H2 `JSON ARRAY` | `text[]`, `json[]`, `jsonb[]`, H2 `JSON ARRAY` | `0x7B22…`이라는 글. `json[]`과 `jsonb[]`는 거절 | JSON |
| H2 `ROW ARRAY` | `text[]` | `rs85: org.h2.result.SimpleResult@…` | 거절 |
| H2 `ROW ARRAY` | H2의 같은 형식 | 거절 | 저장 |
| H2 `TIMESTAMP WITH TIME ZONE ARRAY` | `timestamp[]` | 오프셋을 뺀 시각 | 거절 |
| H2 `GEOMETRY ARRAY` | H2의 같은 형식 | SRID가 빠짐 | 그대로 |
| H2 `GEOMETRY`, `INTERVAL`, `JAVA_OBJECT`의 배열 | `text[]` | 드라이버 객체의 글. 기하는 SRID가 빠짐 | 거절 |
| H2 `DECFLOAT ARRAY`의 `NaN` | `numeric[]`, H2의 같은 형식 | 복사 전체가 멈춤 | `NaN` |
| H2 `DATE ARRAY`의 기원전 날짜 | H2의 같은 형식 | 거절 | 저장 |
| H2 `JSON`, `ROW`, 기하, 간격의 배열, `NaN`이 있는 `DECFLOAT ARRAY` | 글자 열 | 16진수, 객체의 이름, SRID가 없는 기하, 거절 | 데이터 전송의 글: `{'{"a":1}',NULL}`, `{'ROW (1, ''x'')'}` |
| H2 `ROW` 하나 | 글자 열 | 객체의 이름 | `ROW (1, 'x')` |
| PostgreSQL의 배열 | H2의 배열 열 | 거절 | 저장 |

- 고침(`CopiedObjects.SourceArray`): 배열을 도구의 글과 원본 처리기가 읽은 값 둘로 갖고 있다가 대상 열을 보고 고른다. 대상이 배열이면 요소를 대상의 배열 처리기가 바꾼다.
  규칙은 데이터 전송과 같은 곳에 있다([swing-data-transfer.md](swing-data-transfer.md) "H2와 PostgreSQL 사이의 배열").
- 도구의 JSON 글을 그대로 쓰는 경우: 그 글이 값을 그대로 말하고, 형식이 다른 열에도 서버가 읽거나 거절한다.
  - 수의 배열. H2의 처리기에 수로 주면 `INTEGER ARRAY`에 넣는 1.5를 2로 반올림하지만, 글로 주면 서버가 거절한다.
  - PostgreSQL에 넣는 글, 참거짓, 바이트, UUID의 배열과 `text[]`, `varchar[]`, `char(n)[]`에 넣는 날짜와 시각의 배열. 데이터 전송은 요소의 형식이 다르면 거절하지만 도구는 전부터 받았고 값도 맞다.
  - 배열이 아닌 열에 넣는 배열. 위 표의 객체는 빼고 전처럼 `[1,2]`다. `jsonb` 열에 수와 글의 배열이 JSON으로 들어간다. 객체의 배열은 `jsonb` 열에서 서버가 거절한다.
- 거절은 행과 열, 원본의 형식, 피할 방법을 말하고 아무 행도 쓰지 않는다:
  `Row 1, column a: Value [[2020-01-02T03:04:05Z]] can't be read as a value of column 'a' (_timestamp). The source column is TIMESTAMP(6) WITH TIME ZONE ARRAY: the target column needs elements of the same type, or a text type for the whole array`
- PostgreSQL끼리의 복사와 PostgreSQL의 배열을 글자 열에 넣는 것은 전처럼 서버의 글이다.
- 달라지는 점: `DATE ARRAY`를 `timestamp[]`에 넣는 것처럼 날짜와 시각의 형식이 다르면 PostgreSQL에서는 이제 거절한다. 전에는 서버가 글을 읽었고, 오프셋이나 시각이 말없이 빠졌다.
- 남은 것
  - 검색 경로 밖에 있는 PostgreSQL enum의 배열은 H2의 배열 열에 전처럼 거절된다. 드라이버가 준 이름으로 형식을 찾지 못한다. 글자 열에는 들어간다.
  - 첫 번호가 1이 아닌 배열은 데이터 전송처럼 H2에서 첫 번호를 잃는다.
  - 배열이 아닌 `NaN`과 무한대는 아래 "NaN과 무한대"에 있다.
- 확인: H2 2.2.220과 PostgreSQL 17에서 작업 1215의 배열 열 26개를 양쪽으로, 그리고 PostgreSQL → H2 → PostgreSQL로 옮겼다. 형식이 다른 짝, `createTarget`, 글자 열(PostgreSQL, SQL Server, Oracle, H2)도 옮겼다.
  확인하지 못한 것: MySQL, MariaDB, SQLite의 글자 열, Oracle의 VARRAY 열에 넣는 H2의 배열.

## NaN과 무한대 (작업 1420)

26.6.0까지 `insertRows`, `updateRows`, `importCsv`, `copyTable`은 `NaN`과 `Infinity`를 `numeric`과 `DECFLOAT` 열에 넣지 못했다(`does not fit column type 2`). 이 도구들이 읽어서 보이는 값인데도 그랬다. 같은 값의 배열과 `float8`은 받았다.

| 대상 열 | `NaN` | `Infinity`, `-Infinity` |
|---|---|---|
| PostgreSQL `numeric` | 저장 | 저장(서버 14부터) |
| PostgreSQL `numeric(p,s)` | 저장 | 서버가 거절 |
| H2 `DECFLOAT` | 저장 | 저장 |
| H2 `NUMERIC(p,s)` | 서버가 거절 | 서버가 거절 |
| 정수 열, SQL Server·MySQL·MariaDB의 `decimal`, Oracle `NUMBER` | 전처럼 거절 | 전처럼 거절 |

- 원인: 수를 `BigDecimal`로 묶었고 거기에는 이 값들이 없다. 두 DB에는 글로 보내고(`AgentValues.isNoNumber`), 열의 자리가 담는지는 서버가 정한다.
- 글은 읽기 도구가 보이는 꼴(`NaN`, `Infinity`, `-Infinity`)만 받는다.
- `createTarget`도 새 열이 담으면 거절하지 않는다(`CopyTypes.holdsNoNumber`). 담지 못하는 형식이면 전처럼 테이블을 만들기 전에 거절한다.
- PostgreSQL 13 이하의 무한대는 확인하지 못했다.

## 기하 열에 있는 기하가 아닌 바이트 (작업 1409)

- SQLite의 기하 열은 아무 값이나 담는다. 26.6.0까지 `copyTable`은 그 열의 기하가 아닌 바이트를 다른 DB의 글자 열에 UTF-8 글로 넣었다. `x'00ff41'`이 오류 없이 `00 EF BF BD 41`이 되었다(MySQL, MariaDB, H2, SQL Server, Oracle. PostgreSQL은 서버가 0 바이트를 거절했다).
  원인은 이 열의 값만 대상 열의 처리기에 맡기는 것이다(위 "copyTable의 기하와 객체"). 글자 열의 처리기는 어떤 바이트도 글로 읽는다.
- 지금은 데이터 전송처럼 거절한다. 글로 읽히는 바이트도 거절한다: 좌표가 모두 0인 점의 WKB도 바른 UTF-8이라, 글로 넣으면 보이지 않는 글자가 된다.
  - 새 테이블이면 만들기 전에: `Row 2, column v: the type LONGTEXT, which this copy gives the column, can't hold the geometry [GEOMETRY] (bytes that are no geometry). No table was created. Create the target table with a binary type for the column, then copy with createTarget false.`
  - 있는 테이블이면 넣기 전에: `Row 2, column v: the bytes of a GEOMETRY value are no geometry, and the type longtext can't hold bytes. Create a table with a binary type for the column and copy into that.`
- 이진 열에는 전처럼 바이트를 그대로, 같은 열의 WKT는 그 글의 바이트를 넣는다. 그래서 글과 바이트가 섞인 열도 권하는 방법으로 옮겨진다.
- 전과 같은 것: 기하 열로 가는 값, SQLite로 가는 값, 이진 열(`BLOB`)에서 글자 열로 가는 값(`0x00ff41`이라는 글). `insertRows`와 `importCsv`의 값은 글이라 이런 바이트가 없다.

## copyTable이 말없이 바꾸던 값 (작업 1353)

오류도 알림도 없이 다른 값이 저장되던 셋이다. 26.6.0까지 그랬다.

| 값 | 26.6.0까지 | 지금 |
|---|---|---|
| 30자리 수, 2^64 근처의 정수를 이미 있는 SQLite의 `NUMERIC`, `DECIMAL`, 형식 없는 열에 | 가까운 실수 `1.2345678901234568e+29` | 거절: `Row 2, column V: SQLite has no exact number for 123456789012345678901234567890 …` |
| 날짜, 시각, 참거짓을 SQL Server의 `sql_variant` 열에 | `nvarchar` 글 | `date`, `datetime2`, `datetimeoffset`, `time`, `bit` |
| 단정밀도(`real`)를 `sql_variant` 열에 | `float` `1.100000023841858` | `real` `1.1` |
| 시간대가 있는 시각(Oracle, H2, SQL Server `datetimeoffset`과 `sql_variant`에 든 그 값)을 시간대가 없는 열에 | 적힌 시각. `10:20:30 +05:30`과 `10:20:30 +09:00`이 같은 값 | 앱의 시간대의 시각 `13:50:30`, `10:20:30` |

- **SQLite의 수**(`AgentValues.checkSQLiteNumber`): 숫자 열에는 64비트 정수와 실수만 있다. 새 테이블을 만들 때(`CopyTypes.fitNumbers`)만 보던 데이터 전송의 규칙(`DBStructUtils.isNumberHeld`)을 이미 있는 열에도 쓴다.
  소수점 앞의 모든 자리가 남아야 하고, 소수는 유효 숫자 15자리가 남으면 받는다. `REAL` 열은 가까운 수를 담는 형식이라 전처럼 받는다. 글자 열은 모든 자리를 지킨다.
  - `insertRows`, `updateRows`, `importCsv`도 원인이 같아 함께 거절한다. 형식 없는 열에 글로 준 수는 글로 저장되므로 받는다.
- **`sql_variant` 열**(`CopiedObjects`): 서버는 보낸 형식을 값과 함께 저장한다. 그래서 글로 바꾸지 않고 데이터 전송의 처리기(`SQLServerSQLVariantValueHandler`)로 묶는다. 원본이 `date`, `datetime2` 같은 다른 열이어도 같다.
  드라이버가 구별하지 못하는 형식은 전송처럼 가까운 형식이 된다(`money`는 `decimal`, `datetime`은 `datetime2`, `tinyint`는 `smallint`, `uniqueidentifier`는 글).
  PostgreSQL `timestamptz`도 `datetimeoffset`이 된다(작업 1380, [swing-data-transfer.md](swing-data-transfer.md) "원본 열의 형식을 아는 값"). 오프셋 없이 앱의 시간대의 시각이 들어갔다.
- **시간대가 없는 열**(`AgentValues.toAppTime`): 대상은 `DATE`, `timestamp`, `datetime2`, Oracle `DATE`와 `TIMESTAMP`, MySQL·MariaDB `DATETIME`이다. 오프셋은 담을 곳이 없으므로 모든 행을 한 시간대로 맞춰 순간의 앞뒤와 간격을 지킨다.
  앱의 시간대로 하는 까닭은 데이터 전송이 그렇게 쓰고, PostgreSQL `timestamptz`를 읽은 글도 그 시간대이기 때문이다. 서버 세션의 시간대는 쓰지 않는다.
  - `DATE` 열은 앱의 시간대에서 0시가 아닌 시각을 전처럼 거절한다.
  - 순간을 담는 MySQL·MariaDB `TIMESTAMP`와 오프셋을 글로 지키는 SQLite는 전과 같다.
  - `insertRows`, `updateRows`, `importCsv`에 준 글은 전처럼 적힌 시각이 들어간다("시간대가 있는 시각"). 모델이 그 글로 시각을 고르는 것이라 도구가 바꾸지 않는다.
- 남은 것: 앱의 시간대에 서머타임이 있으면, 끝나는 날 두 번 있는 시각의 두 순간은 시간대 없는 열에서 같은 값이 된다. 데이터 전송도 같다. 다른 DB의 `uuid`와 하루를 넘는 MySQL `TIME`은 `sql_variant` 열에서 전처럼 글이다.

## copyTable과 행 보안 (작업 1399, 2027-01-02)

원본 테이블에 행 보안이 있으면 답에 `rowSecurityNote`가 있다.

- `createTarget`으로 만든 테이블에는 행 보안이 없다고 말한다. 도구는 열만 옮긴다.
- 행 보안이 이 로그인에게 행을 숨길 수 있으면 그렇게 말한다. SQL Server에서 정책을 볼 권한이 없는 로그인은 이를 알 수 없고, 답도 말하지 않는다. 서버는 숨긴 행을 오류 없이 빼므로 `copied`의 수만으로는 모자란 행을 알 수 없다.
- 무엇을 보고 정하는지는 데이터 전송과 같다([swing-data-transfer.md](swing-data-transfer.md) "행 보안이 있는 테이블의 복사"). 원본을 읽는 연결에서 읽기 전에 묻는다.

## MySQL과 MariaDB의 TIMESTAMP를 복사할 때 (작업 1375)

`TIMESTAMP`는 순간을 저장하지만 서버와 드라이버는 세션의 시간대의 시각으로 주고받는다. 26.6.0까지 `copyTable`은 그 시각을 앱의 시간대의 시각으로 보거나, 앱의 시각을 세션의 시각으로 보내 다른 순간을 저장했다. 오류도 알림도 없었다.

앱이 서울에 있을 때의 값이다.

| 원본 | 대상 | 26.6.0까지 | 지금 |
|---|---|---|---|
| 세션이 UTC인 서버의 `TIMESTAMP` | PostgreSQL `timestamptz`, SQL Server `datetimeoffset`, Oracle과 H2의 시간대가 있는 형식 | 9시간 이른 순간 | 같은 순간 |
| 세션이 UTC인 서버의 `TIMESTAMP` | 세션이 뉴욕인 서버의 `TIMESTAMP` | 4~5시간 늦은 순간 | 같은 순간 |
| PostgreSQL `timestamptz` | 세션이 UTC, 뉴욕인 서버의 `TIMESTAMP` | 9시간, 13~14시간 늦은 순간 | 같은 순간 |

- 세션의 시간대는 데이터 전송처럼 서버에 물어 읽는다(`DBDSessionZone`, [swing-data-transfer.md](swing-data-transfer.md) "MySQL과 MariaDB의 TIMESTAMP"). `CopiedObjects.readSourceZone`이 원본에, `setInstants`가 대상이 MySQL·MariaDB이면 대상에도 묻는다.
- 원본에 `TIMESTAMP` 열이 있을 때만 묻는다(문장 2개, 서머타임이 있는 시간대는 5개). 원본에는 대상 열을 알기 전에 묻는다. 시간대를 읽지 못하면 순간을 담는 열로 가는 복사만 까닭을 말하며 멈춘다.
- 순간을 담지 않는 열(`timestamp`, `datetime2`, `DATETIME`, 글자 열, `sql_variant`, SQLite)에는 전처럼 세션의 시각이 들어간다. 같은 연결 안의 복사도 전과 같다.
- 서머타임이 끝나는 날 세션에 두 번 있는 시각은 읽을 때 첫째 순간으로 본다. 데이터 전송도 같다.
- 대상의 세션에 두 번 있는 시각의 둘째 순간은 거절한다. MySQL에서는 전부터 그랬지만 MariaDB에서는 말없이 1시간 이른 순간이 저장되었다: MariaDB는 `UNIX_TIMESTAMP(FROM_UNIXTIME(n))`을 시각으로 바꾸지 않고 그대로 돌려줘 확인이 늘 맞았다.
  이제 보낼 글을 다시 읽어 확인한다(`AgentValues.toSessionTime`). `insertRows`, `updateRows`, `importCsv`에 오프셋이 있는 글을 줄 때도 이 확인을 쓴다.

## 따옴표가 든 이름 (작업 1439, 2027-01-02)

- 도구가 받는 테이블·뷰·스키마 이름은 서버가 SQL에서 읽는 대로 읽는다(`AgentNames.split`, `AgentNames.normalize`). 따옴표로 싼 부분 안에 두 번 쓴 닫는 따옴표는 이름의 글자 하나이고, 그 뒤의 점은 이름을 나누지 않는다.
  `"…"`, `` `…` ``, `[…]`에서 모두 같다.
- 이렇게 읽은 이름은 서버에 있는 이름이다. 이름이 따옴표로 시작하고 끝나도 그 따옴표까지 이름이므로 SQL에는 다시 싸서 쓴다(`AgentNames.quote`).
- 확인 요청과 실행은 같은 글을 같은 함수(`AgentNames.resolve`)로 읽는다. 사용자가 본 테이블이 바뀌는 테이블이다.
- 따옴표 없는 이름과 보통 이름은 읽는 법도, 만드는 SQL도 전과 같다.
- SQL Server의 `renameColumn`: `sp_rename`은 새 이름을 따옴표까지 이름으로 받으므로 도구가 따옴표를 벗겨 준다. 바꿀 열은 테이블과 함께 따옴표로 싸서 주어, 점이나 대괄호가 든
  이름의 테이블에서도 된다.

## 문장에 들어가는 이름과 글 (작업 1447, 2027-01-02)

도구의 인자는 문장에서 제 자리만 차지한다. 그렇지 않은 인자는 사용자에게 묻기 전에 거절한다.

- **이름**(열, 인덱스, 새 이름, 키와 포함 열): 언제나 식별자 하나다(`AgentNames.identifier`). 그 DB의 따옴표로 싼 글은 서버가 읽는 대로 읽고, 다른 글은 그 글 전체가 이름이다.
  빈 이름과, 따옴표로 시작하고 끝나지만 안에서 따옴표가 먼저 닫히는 글은 거절한다. 테이블, 뷰, 스키마 이름의 부분도 같다(`AgentNames.normalize`).
  - 따옴표로 바르게 싼 이름은 받은 글 그대로 쓴다. MySQL·MariaDB의 `"…"`와 SQLite에서 `]`가 든 `[…]`만 그 DB의 첫 따옴표로 다시 싼다: 앞의 것은 세션 설정에 따라 문자열이고, 뒤의 것은
    SQLite에 적는 법이 없다.
  - 글자, 숫자, `_ $ # @`가 아닌 글자가 든 이름은 방언이 괜찮다고 해도 싼다. 따옴표가 없는 DB에서는 그런 이름을 거절한다.
  - 서버가 알려 준 열 이름은 `AgentNames.quoteColumn`이 적는다. 이름을 따옴표째로 주는지 확인하지 못한 드라이버("이름이 따옴표째인 열")에서만 바르게 싼 글을 그대로 쓴다.
- **형식**(`ColumnClauses.checkType`): 형식 이름 하나, 길이나 정밀도, 형식에 속하는 낱말(`VARYING`, `UNSIGNED`, `WITH TIME ZONE`, `CHARACTER SET x`, `COLLATE x` 등)과 끝의 `NULL`·`NOT NULL`만 받는다.
  형식 이름 자체의 목록은 두지 않는다: DB마다 다르고 사용자가 만든 형식도 있다. 키, 식별 열, 기본값, 참조는 형식이 아니라 다른 인자나 `runSql`의 일이다.
- **기본값**(`ColumnClauses.checkDefault`): 값 하나 또는 식 하나다. 괄호 밖에서 값과 연산자가 번갈아 나오는지 보고, 괄호 안은 짝만 본다: 서버도 거기서는 식만 읽는다. 괄호 없이 적을 수 없는 식은 괄호로
  싸면 된다. 기본값에 속하는 `ON UPDATE CURRENT_TIMESTAMP`(MySQL·MariaDB), `WITH VALUES`(SQL Server), `ON NULL`(Oracle)은 받는다.
  - 문자열이 어디서 끝나는지가 세션 설정이나 DB에 따라 다르면 `SqlReadings`의 모든 읽기에서 값 하나여야 한다. 따옴표가 닫히지 않거나(`SqlReadings.open`) 주석이 끝까지 이어지는 읽기가
    하나라도 있으면 거절한다: 기본값 뒤에는 문장의 나머지가 온다. 그래서 따옴표 바로 앞의 역슬래시는 대개 거절되고, 문자열 안의 따옴표는 두 번 쓰면 된다.
- `alterColumnType`은 따옴표로 싼 열 이름도 받는다: 서버의 열을 벗긴 이름으로 찾는다.
- 등급은 그대로다. `changeSchema`의 등급은 작업이 정하므로, 이름·형식·기본값이 다른 절이나 문장이 될 수 없어야 등급과 실행하는 문장이 맞는다.

## 변경 이력
- 2027-01-02 작업 1440(`chromite/task-1440-oracle-nullable`): Oracle의 `alterColumnType`이 열에 이미 있는 `NULL`·`NOT NULL`을 적지 않음(위 "열 형식 바꾸기"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle의 `changeSchema`와 `previewDdl`에서 `alterColumnType`.
- 2027-01-02 작업 1470(`chromite/task-1470-drop-column-dangerous`): `changeSchema`의 `dropColumn`이 WRITE에서 DANGEROUS로(위 "DDL"). `DdlTools`, `plugin.xml`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `changeSchema`의 확인 요청, 자동 실행과 막음 규칙, MCP로 부른 `changeSchema`.
- 2027-01-02 작업 1447(`chromite/task-1447-agent-identifiers`): 이름 인자는 식별자 하나, 열의 형식과 기본값은 하나만 받고 나머지는 묻기 전에 거절함(위 "문장에 들어가는 이름과 글"). `ColumnClauses`(새로), `AgentNames`, `DdlTools`, `ColumnTypeChange`, `DataTools`, `TransferTools`, `AgentValues`, `WrittenNumbers`, `SqlReadings`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `changeSchema`, `previewDdl`, 그리고 테이블이나 열 이름을 SQL에 쓰는 모든 Agent 도구.
- 2027-01-02 작업 1439(`chromite/task-1439-agent-quoted-names`): 따옴표로 싼 이름 안의 두 번 쓴 따옴표를 한 글자로 읽고, SQL Server의 `renameColumn`이 따옴표로 싼 새 이름을 벗겨 씀(위 "따옴표가 든 이름"). `AgentNames`, `DdlTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 테이블, 뷰, 스키마 이름을 받는 모든 Agent 도구와 그 확인 요청.
- 2027-01-02 작업 1438(`chromite/task-1438-failed-copy-table`): 열린 트랜잭션에서 실패한 `copyTable`이 만든 테이블이 어떻게 되었는지와 행 수를 답함(위 "배치의 부분 실패"). `CreatedTable`(새로), `TransferTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `createTarget`을 준 `copyTable`이 실패했을 때의 답.
- 2027-01-02 작업 1434(`chromite/task-1434-copied-counter`): `copyTable`이 만든 PostgreSQL 테이블의 `serial` 열이 복사한 번호보다 뒤처진 것을 답이 알림(위 "넣은 번호와 카운터"). `WrittenNumbers`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `createTarget`을 준 `copyTable`의 답, `insertRows`·`importCsv`·`copyTable`의 카운터 알림의 글.
- 2027-01-02 작업 1422(`chromite/task-1422-negative-scale`): `insertRows`·`updateRows`·`importCsv`·`copyTable`이 PostgreSQL `numeric(10,-1)`과 그 배열에 넣는 소수를 거절하고, `describeTable`과 `createTarget`이 그 소수 자리를 바로 읽음([postgresql-negative-scale.md](postgresql-negative-scale.md)). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL의 수 열을 읽고 쓰는 도구.
- 2027-01-02 작업 1420(`chromite/task-1420-copied-values`): 행을 쓰는 네 도구가 `NaN`과 무한대를 PostgreSQL `numeric`과 H2 `DECFLOAT`에 넣음(위 "NaN과 무한대"). 읽기 도구와 `exportData`가 H2의 기하를 SRID, Z, M과 함께 보임(위 "H2의 JSON과 ROW"). `copyTable`이 `timetz`를 `TIME` 열에 적힌 그대로 넣음([exact-times.md](exact-times.md) "오프셋이 있는 시각"). `model.ai.tools`와 `ext.h2`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 수의 열에 쓰는 네 도구, H2의 기하를 읽는 도구와 `exportData`, 시각이 있는 `copyTable`, H2 기하의 표시.
- 2027-01-02 작업 1418(`chromite/task-1418-array-fractions`): `insertRows`·`updateRows`·`importCsv`·`copyTable`이 정수의 배열에 넣는 소수를 거절함("배열 열에 주는 값"의 규칙). `model.ai.tools`의 `AgentValues`, `model`의 `WholeNumberColumns`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 수의 배열 열에 쓰는 네 도구.
- 2027-01-02 작업 1406(`chromite/task-1406-sqlite-copy-numbers`): `copyTable`의 `createTarget`이 SQLite의 수 열을 모든 행의 값으로 정함(위 "SQLite에서 옮기는 수 열"). `model.ai.tools`의 `CopyTypes`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `createTarget`을 쓰는 `copyTable`.
- 2027-01-02 작업 1414(`chromite/task-1414-h2-read-tools`): 읽기 도구와 `exportData`가 H2의 `JSON`, `ROW`, `UUID`를 글로 보이고, `DECFLOAT`의 `NaN`이 질의를 실패시키지 않음(위 "H2의 JSON과 ROW"). `model.ai.tools`의 `AgentJson`, `TransferTools`와 `ext.h2`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2 연결의 읽기 도구와 `exportData`, H2가 원본인 `copyTable`.
- 2027-01-02 작업 1409(`chromite/task-1409-copytable-bytes`): `copyTable`이 SQLite의 기하 열에 있는 기하가 아닌 바이트를 글자 열에 넣지 않고 거절함(위 "기하 열에 있는 기하가 아닌 바이트"). `model.ai.tools`의 `CopiedObjects`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다.
  영향받을 수 있는 기능: SQLite의 기하 열이 있는 테이블을 다른 DB의 이진이 아닌 열로 옮기는 `copyTable`.
- 2027-01-02 작업 1410(`chromite/task-1410-agent-arrays`): `copyTable`이 H2와 PostgreSQL의 배열을 데이터 전송의 값 처리기로 옮기거나 거절함(위 "copyTable이 옮기는 배열"). `model.ai.tools`의 `CopiedObjects`, `AgentValues`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 배열이나 `ROW` 열이 있는 테이블의 `copyTable`.
- 2027-01-02 작업 1399(`chromite/task-1399b-copy-notes`): `copyTable`의 답이 원본의 행 보안을 말함(위 "copyTable과 행 보안"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `copyTable`.
- 2027-01-02 작업 1355(`chromite/task-1355a-spatial-columns`): `copyTable`의 `createTarget`이 다른 종류의 DB의 기하에 데이터 전송과 같은 기하 열을 만들고 답에 적음(위 "copyTable이 만드는 기하 열"). `model.ai.tools`의 `CopyTypes`, `CopiedObjects`, `TransferTools`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다.
  영향받을 수 있는 기능: 기하 열이 있는 테이블을 다른 종류의 DB에 만드는 `copyTable`.
- 2027-01-02 작업 1355(`chromite/task-1355c-rowversion`): SQL Server 사이의 `copyTable`이 `createTarget`에서 `rowversion` 대신 `binary(8)` 열을 만듦([swing-data-transfer.md](swing-data-transfer.md) "rowversion의 복사"). `model.ai.tools`의 `TransferTools`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다.
  영향받을 수 있는 기능: SQL Server 사이의 `copyTable`.
- 2027-01-02 작업 1380(`chromite/task-1356b-local-zone-target`): `copyTable`이 PostgreSQL `timestamptz`를 `sql_variant` 열에 `datetimeoffset`으로 넣음(위 "copyTable이 말없이 바꾸던 값"). `model.ai.tools`의 `CopiedObjects`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다.
  영향받을 수 있는 기능: `sql_variant` 열로 가는 `copyTable`.
- 2027-01-02 작업 1375(`chromite/task-1375-copy-from-timestamp`): `copyTable`이 MySQL·MariaDB `TIMESTAMP`를 순간을 담는 열에 넣을 때와 다른 DB의 순간을 `TIMESTAMP`에 넣을 때 세션의 시간대를 씀. MariaDB에서도 세션에 두 번 있는 시각의 둘째 순간을 거절함(위 "MySQL과 MariaDB의 TIMESTAMP를 복사할 때").
  `model.ai.tools`의 `CopiedObjects`, `AgentValues`, `TransferTools`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: MySQL·MariaDB `TIMESTAMP` 열이 있는 `copyTable`, 그 열에 오프셋이 있는 글을 쓰는 `insertRows`, `updateRows`, `importCsv`.
- 2026-12-30 작업 1355(`chromite/task-1355b-srid-text`): `copyTable`이 글자 열에 넣는 기하의 글에 SRID를 적고, 그 글을 MySQL·MariaDB·SQL Server의 기하 열에 넣음(위 "copyTable의 기하와 객체", [swing-data-transfer.md](swing-data-transfer.md) "글자 열에 넣는 기하").
  `model.ai.tools`의 `CopiedObjects`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: 기하가 있는 `copyTable`.
- 2026-12-30 작업 1353(`chromite/task-1353-agent-copy-values`): `copyTable`이 말없이 바꾸던 세 값을 고침(위 "copyTable이 말없이 바꾸던 값"). SQLite의 큰 수는 `insertRows`, `updateRows`, `importCsv`도 거절한다.
  `model.ai.tools`의 `CopiedObjects`, `AgentValues`, `CopyTypes`, `TransferTools`, `DataTools`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다(`mvn -B verify`). 영향받을 수 있는 기능: SQLite 숫자 열에 쓰는 도구,
  `sql_variant` 열과 시간대 없는 열로 가는 `copyTable`.
- 2026-12-30 작업 1327(`chromite/task-1327-instant-text`): `copyTable`이 PostgreSQL `timestamptz`와 Oracle `TIMESTAMP WITH LOCAL TIME ZONE`을 글자 열에 오프셋과 함께 씀(위 "copyTable의 기하와 객체").
  `model.ai.tools`의 `CopiedObjects`, `TransferTools`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `copyTable`.
- 2026-12-30 작업 1329(`chromite/task-1329-agent-copy-table`): `copyTable`이 기하와 드라이버의 객체를 값 처리기로 옮김(위 "copyTable의 기하와 객체"). `model.ai.tools`의 `CopiedObjects`(새로 만듦), `TransferTools`,
  `AgentValues`, `data.transfer`의 `DatabaseTransferConsumer`. 있던 자동 테스트는 모두 통과했고 새로 쓰지 않았다. 영향받을 수 있는 기능: `copyTable`, `importCsv`.
- 2026-12-29 작업 1080(`chromite/task-904-agent-copy-types`): 도구가 모르는 인수를 거절함(위 "모르는 인수"). `model.ai`의 `AIToolExecutor`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 채팅과 MCP의 모든 도구 호출.
- 2026-12-29 작업 1081(`chromite/task-904-agent-copy-types`): SQLite 기본 키의 열을 DB에서 읽음(위 "SQLite의 기본 키"). `model.ai.tools`의 `AgentValues`, `DataTools`, `MetadataTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQLite의 `describeTable`, `updateRows`, `deleteRows`.
- 2026-12-29 작업 1062(`chromite/task-904-agent-copy-types`): JSON의 참과 거짓을 수의 열에 1과 0으로 넣음(위 "수로 담는 참과 거짓"). `model.ai.tools`의 `AgentValues`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `insertRows`, `updateRows`, `deleteRows`.
- 2026-12-29 작업 1061(`chromite/task-904-agent-copy-types`): PostgreSQL enum 열에 값을 넣음(위 "PostgreSQL의 enum 열"). `model.ai.tools`의 `AgentValues`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL에 쓰는 행 도구.
- 2026-12-29 작업 1060(`chromite/task-904-agent-copy-types`): `exportData`가 파일의 확장자를 봄(위 "내보내는 파일의 형식"). `model.ai.tools`의 `TransferTools`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `exportData`.
- 2026-12-29 작업 1059(`chromite/task-904-agent-copy-types`): SQL Server의 `varchar` 열이 담지 못하는 글자를 쓰기 전에 거절함(위 "SQL Server의 varchar 열"). `ext.mssql`, `model.ai.tools`의 `AgentValues`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server에 쓰는 `insertRows`, `updateRows`, `importCsv`, `copyTable`, 그리드와 데이터 전송의 같은 확인.
- 2026-12-29 작업 1294, 1306(`chromite/task-1294-array-columns`): 행을 쓰는 도구가 PostgreSQL과 H2의 배열 열에 JSON 배열을 원소마다 넣음(위 "배열 열에 넣는 값"). `AgentValues`, `AgentJson`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1295(`chromite/task-1295-geopackage-wkt`): 행을 쓰는 도구가 GeoPackage의 기하 열에 WKT를 GeoPackage 값으로, `0x…`을 바이트로 넣음(위 "SQLite의 기하 열에 넣는 값"). `AgentValues`, `ext.sqlite`의 `SQLiteGeometryValueHandler`. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1298(`chromite/task-1298-counter-note`): `insertRows`, `importCsv`, `copyTable`의 답이 넣은 번호보다 뒤처진 PostgreSQL과 Oracle의 카운터를 알림(위 "넣은 번호와 카운터"). 새 클래스 `WrittenNumbers`, `DataTools`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1282(`chromite/task-1282-same-name-columns`): 행을 쓰는 도구가 한 열을 뜻하는 두 이름을 거절함(위 "한 열을 뜻하는 두 이름"). `AgentValues`, `DataTools`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1299(`chromite/task-1299-fraction-everywhere`): `insertRows`, `updateRows`, `importCsv`, `copyTable`이 `DECIMAL(10,0)` 열에 넣는 소수를 거절함(위 "서버가 바꿔 저장한 값"). `AgentValues`, `DataTools`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 904(`chromite/task-904-agent-copy-types`): `copyTable`의 `createTarget`이 소수를 정수로 반올림하던 것(위 "copyTable이 만드는 수와 시각의 열"). `model.ai.tools`의 `CopyTypes`, `TransferTools`, `ext.oracle`, `ext.sqlite`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `copyTable`의 `createTarget`(채팅과 MCP).
- 2026-12-29 작업 979(`chromite/task-979-quoted-column-names`): 행 도구가 열 이름을 서버의 이름으로 씀(위 "이름이 따옴표째인 열"). `model.ai.tools`의 `AgentValues`, `DataTools`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Agent의 행 도구와 `profileColumns`.
- 2026-12-29 작업 1257(`chromite/task-1257-agent-arrays`): PostgreSQL 배열의 요소를 열의 값처럼 읽고, 배열의 배열과 Oracle 객체를 JSON 배열로 씀(위 "배열과 객체"). `model.ai.tools`의 `AgentJson`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 배열이나 객체 열이 있는 읽기 도구의 결과, `exportData`의 JSON.
- 2026-12-29 작업 1265(`chromite/task-1265-question-title`): 데이터베이스를 바꾸지 않는 도구의 질문 제목(위 "질문의 제목"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1231(`chromite/task-1231-question-database`): SQL Server와 PostgreSQL의 질문이 데이터베이스를 보임(위 "질문의 데이터베이스"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1231(`chromite/task-1231-second-connection-rules`): 호출이 읽는 둘째 연결의 규칙도 봄(위 "둘째 연결의 규칙"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1208(`chromite/task-1208-unseen-commit`): 부른 코드가 열린 트랜잭션을 커밋할 수 있는 호출은 질문이 그렇다고 말하고, 허용 규칙이어도 물음(위 "열린 트랜잭션을 커밋할 수 있는 호출"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1216(`chromite/task-1216-agent-database`): MySQL 드라이버에서 도구가 호출이 정한 DB가 아니라 드라이버가 기억하던 DB의 테이블을 쓰고 지우던 것을 고침(위 "호출의 DB와 드라이버"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 이름을 받는 에이전트 도구 모두, `setCurrentDatabase`, `getCurrentDatabase`, 단일 연결 연결의 에이전트 호출.
- 2026-12-29 작업 1139(`chromite/task-1139-first-query`): PostgreSQL에서 `BEGIN` 다음의 `SET TRANSACTION`이 됨. 호출 뒤 트랜잭션의 상태를 묻는 질의가 첫 질의가 되던 것([transactions.md](transactions.md) "첫 질의 전의 트랜잭션"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `runSql`, `runScript`, `runLibraryQuery`의 `transactionOpen`, `getTransactionStatus`.
- 2026-12-29 작업 1158(`chromite/task-1158-call-session`): 기본 DB나 기본 스키마를 이름으로 정한 호출도 같은 세션을 쓰고, 결과는 그 호출이 쓴 세션의 트랜잭션을 말함(위 "호출이 쓰는 세션"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 에이전트 도구가 세션을 고르는 모든 호출.
- 2026-12-29 작업 1116(`chromite/task-1116-agent-reads-in-transaction`): 읽기 도구가 에이전트의 열린 트랜잭션을 중단시키거나 그 안에 쓰지 않음. 트랜잭션이 없어졌으면 결과가 말하고 다음 쓰기와 커밋을 거절함(위 "열린 트랜잭션 안의 읽기").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 트랜잭션이 열려 있을 때의 읽기 도구 모두, 쓰기 도구, 라이브러리 쿼리, `commitTransaction`, `rollbackTransaction`, `getTransactionStatus`.
- 2026-12-29 작업 1148(`chromite/task-1148-hidden-characters`): 확인 요청에서 보이지 않는 문자를 알림(위 "숨은 문자"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 확인 요청의 미리 보기와 인수.
- 2026-12-28 작업 1104(`chromite/task-1104-agent-narrowed-column`): MySQL·MariaDB에서 `alterColumnType`이 값이 바뀔 행이 있으면 거절함(위 "열 형식 바꾸기"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1175(`chromite/task-1175-implicit-commit`): 암묵적 커밋을 방언의 답과 Agent의 낱말 목록 둘 다로 앎. Oracle `CREATE PRIVATE TEMPORARY TABLE … ON COMMIT PRESERVE DEFINITION`은 이제 묻고,
  `DROP PREPARE`와 MariaDB의 `LOAD INDEX`는 묻지 않음, 위 "암묵적 커밋 앞의 질문". 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1175(`chromite/task-1175-implicit-commit`): 암묵적 커밋 앞의 질문이 호출이 쓰는 세션의 트랜잭션만 적고 끝냄. 전에는 같은 연결의 다른 DB 세션에 열린 트랜잭션도 `Commit`이면
  커밋하고 `Roll back`이면 롤백했다. 오래 걸리거나 실패한 호출은 다른 세션에 열린 트랜잭션이 잠금을 쥐고 있을 수 있다고 말함. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 978(`chromite/task-978b-block-ends`): MariaDB 복합문 안에서 서버가 커밋하는 문장도 에이전트의 트랜잭션에서는 묻고 공유 세션에서는 거절함, 위 "암묵적 커밋 앞의 질문"과
  "공유 세션의 트랜잭션을 끝내는 글". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MariaDB·MySQL 연결에서 SQL을 보내는 도구.
- 2026-12-29 작업 1155(`chromite/task-1155-agent-block-rating`): 블록 안의 WHERE 없는 `DELETE`·`UPDATE`를 DANGEROUS로 분류함, 위 "블록 안의 위험한 문장". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `runSql`, `runScript`, `runLibraryQuery`, `getActualPlan`의 확인 요청과 정책.
- 2026-12-28 작업 1136(`chromite/task-1136-history-files`): 감사 기록의 잘린 줄 뒤에서 새 줄로 시작함, 위 "감사 기록". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 감사 기록 쓰기.
- 2026-12-28 작업 1133(`chromite/task-1133-damaged-history`): 감사 기록과 `getEditorHistory`가 깨진 바이트에서 멈추지 않고 그 줄만 뺌, 위 "감사 기록".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Options의 Audit Log, 쿼리 기록의 에이전트 변경, `getEditorHistory`.
- 2026-12-29 작업 1124(`chromite/task-1124-one-line-previews`): 확인 요청의 줄을 모델이 더 쓸 수 없게 함(위 "확인 요청의 줄"). 이름과 경로에 줄 바꿈이 있으면 거절하고, 값은 JSON 한 줄로 보인다.
  `exportData`는 파일을 SQL 위에 적는다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쓰기 도구, 파일 도구, 라이브러리 쿼리, 쿼리 창 편집, 백업의 확인 요청.
- 2026-12-28 작업 1121(`chromite/task-1121-server-lists`): PostgreSQL, MySQL, MariaDB, Oracle, SQL Server에서도 목록에 있는 함수만 부르는 조회를 읽기로 봄. Oracle과 PostgreSQL에서 괄호 없이 부르는 함수를 서버에 물음(위 "다섯 서버의 함수", "괄호 없는 호출").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 조회나 조건을 받는 에이전트 도구 모두(사용자 함수를 부르는 조회는 이제 묻거나 거절), MCP 도구 목록의 `exportData` 힌트(위험한 호출이 있는 도구가 됨)
- 2026-12-28 작업 1129(`chromite/task-1129-hidden-statements`): 다섯 서버에서 서버가 달리 읽어 실행하는 숨은 문장을 읽기로 보지 않음. PostgreSQL `set_config`도 읽기가 아님(위 "숨은 문장").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL이나 조건을 받는 Agent의 모든 도구, 그 확인 요청의 위험 등급, 공유 세션의 거절.
- 2026-12-28 작업 1121(`chromite/task-1121-read-functions`): 읽기 전용 트랜잭션이 없는 DB에서 목록에 있는 함수만 부르는 조회를 읽기로 보고, MySQL·MariaDB에서 서버가 실행하는 주석이 있는 글을 읽기로 보지 않음. 읽기 전용 트랜잭션이 없는 DB에서는 주석이나 따옴표 뒤에 숨은 둘째 문장도 찾음(위 "읽기에서 부를 수 있는 함수").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL이나 조건을 받는 Agent의 읽기 도구, `runSql`·`runScript`·`runLibraryQuery`·`explainQuery`·`comparePlans`의 확인 요청.
- 2026-12-28 작업 1120(`chromite/task-1120-path-after-answer`): `backupDatabase`와 `restoreDatabase`가 확인을 묻기 전에 모델이 쓴 경로를 열어 보지 않음(위 "묻기 전에 보지 않는 경로").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 두 도구의 확인 요청과 실행(PostgreSQL, MySQL, MariaDB, SQL Server).
- 2026-12-28 작업 1115(`chromite/task-1115-agent-bits`): `copyTable`이 여러 비트의 열을 숫자 열에 비트가 뜻하는 수로 넣음(위 "복사하고 내보내는 값"). `model.ai.tools`의 `AgentValues`, `TransferTools`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `copyTable`(채팅과 MCP).
- 2026-12-28 작업 977(`chromite/task-977-agent`): `datetimeoffset`에 주는 오프셋 없는 글을 앱의 시간대로 읽고, 두 번 있는 시각을 앞의 순간으로 읽음(위 "시간대가 있는 시각"). `model.ai.tools`의 `AgentValues`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server에 쓰는 `insertRows`, `updateRows`, `deleteRows`, `importCsv`, `copyTable`.
- 2026-12-28 작업 1110(`chromite/task-1110-refuse-before-asking`): `exportData`, `importCsv`, `insertRows`, `updateRows`, `deleteRows`가 틀린 인자를 묻기 전에 거절함(위 "묻기 전에 거절하는 인자").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 위 다섯 도구의 확인 질문.
- 2026-12-28 작업 1114(`chromite/task-1114-validate-runs-nothing`): `validateSql`이 PostgreSQL에서 둘째 문장부터 실행하고 커밋하던 것을 고침(위 "validateSql이 실행하던 문장").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `validateSql`, `runSql`과 `runLibraryQuery`의 문장 수 검사(코드만 옮김).
- 2026-12-28 작업 1108(`chromite/task-1108-agent-geometry`): SQL Server의 `geometry`·`geography` 열에 NULL과 바이트를 넣고, MySQL과 MariaDB의 기하를 옮김(위 "SQL Server의 기하 열").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server에 쓰는 `insertRows`, `updateRows`, `importCsv`, `copyTable`, `hierarchyid` 열의 빈 글.
- 2026-12-28 작업 1109(`chromite/task-1109-agent-one-statement`): 드라이버가 첫 문장의 결과만 주는 DB에서 여러 문장이 든 `runSql`·`runLibraryQuery`를 거절함(위 "한 글에 든 여러 문장").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite, H2 등 여러 결과를 지원하지 않는 드라이버에서 `runSql`과 `runLibraryQuery`.
- 2026-12-28 작업 1113(`chromite/task-1113-invalid-days`): MySQL·MariaDB의 달력에 없는 날짜를 서버의 글로 읽고 씀(위 "복사하고 내보내는 값"). `model.ai.tools`의 `AgentJson`, `AgentValues`. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 1077(`chromite/task-1077-agent-alter-type`): `alterColumnType`이 호출에 없는 열의 성질을 지키거나 거절함(위 "열 형식 바꾸기"). Oracle 길이의 단위를
  형식에 적을 수 있음(`VARCHAR2(40 CHAR)`). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 1067(`chromite/task-1067-silent-changes`): 행을 쓰는 도구가 서버가 말없이 바꿔 저장한 값을 성공이라고 답하지 않고 거절하고 되돌림(위 "서버가 바꿔 저장한 값"). `model.ai.tools`의 `MySQLWriteCheck`(새 클래스), `AgentSql`, `AgentValues`, `DataTools`, `TransferTools`. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: `insertRows`, `updateRows`, `importCsv`, `copyTable`
- 2026-12-28 작업 1068(`chromite/task-1068-shared-database-session`): "단일 연결" 연결에서 세션이 아직 없는 PostgreSQL DB를 부른 호출이 실패하고, 앱을 다시 시작할 때까지 그 DB의 모든 호출이 실패하던 것을 고침(위 "공유 세션의 DB·스키마"). `AgentSql.open`. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: "단일 연결" 연결의 Agent 호출이 세션을 처음 쓸 때
- 2026-12-28 작업 1062(`chromite/task-1062-shared-transaction-state`): 공유 세션의 `transactionOpen`이 호출마다 적은 표시 대신 그 호출의 세션 상태를 읽음. 전에는 사용자가 커밋한 뒤에도 다른 `database`로 부른 호출이 열린 트랜잭션이 있다고 답했다. 사용자의 트랜잭션이 호출
  중에 끝났으면 결과가 말함(위 "결과가 말하는 트랜잭션"). `model.ai.tools`의 `AgentSql`, `QueryTools`, `DataTools`, `DdlTools`, `LibraryTools`, `TransferTools`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: "단일 연결" 연결의 쓰기 도구가 돌려주는 결과
- 2026-12-28 작업 1010(`chromite/task-1010-agent-statement-guard`): 공유 세션에서 실패한 에이전트의 문장이 사용자의 트랜잭션을 잃게 하지 않음(위 "공유 세션에서 실패한 문장"). PostgreSQL은 저장점으로 지키고, 지킬 수 없으면 허용
  규칙이어도 묻는다. `model.ai`의 `AIToolTransactionRisk`(새 인터페이스), `AIToolExecutor`, `AIToolConfirmationRequest`, `model.ai.tools`의 `AgentSql`, `AgentTool`, `SharedSessionRules`, `ui.swing`의 `AiConfirmationDialog`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: "단일 연결" 연결의 쓰기 도구와 메타데이터 도구, 도구 확인 대화상자, MCP의 확인
- 2026-12-28 작업 1010(`chromite/task-1010-agent-shared-transaction`): "단일 연결" 연결에서 사용자의 열린 트랜잭션을 끝내거나 커밋 방식을 바꾸는 에이전트의 글을 실행 전에 거절함(위 "공유 세션의
  트랜잭션을 끝내는 글"). `model.ai.tools`의 `SharedSessionRules`(새 클래스), `AgentSql`, `AgentSqlClassifier`, `QueryTools`, `DdlTools`, `LibraryTools`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: "단일 연결" 연결의 `runSql`, `runScript`, `runLibraryQuery`, `changeSchema`, `copyTable`(채팅과 MCP)
- 2026-12-28 작업 1012(`chromite/task-1012-text-into-binary`, `chromite/task-1012-agent-numbers`): `copyTable`이 다른 테이블의 글과 수를 이진 열에 그 글과 숫자의 바이트로 넣음(위 "복사하고 내보내는 값"). `model.ai.tools`의 `AgentValues`, `TransferTools`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `copyTable`(채팅과 MCP)
- 2026-12-28 작업 1042(`chromite/task-1042-years-after-9999`): `runLibraryQuery`의 날짜 매개변수가 `12026-01-01`을 받고, 9999년 뒤가 없는 DB의 매개변수와 날짜 열에는 보내지 않음([bc-dates.md](bc-dates.md) "9999년 뒤의 연도"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `runLibraryQuery`, 날짜 열에 쓰는 도구
- 2026-12-28 작업 1035(`chromite/task-1035-bc-parameters`): `runLibraryQuery`의 날짜 매개변수가 기원전 연도를 ` BC`로 받고, 날짜 열에 쓰는 도구가 0년도 거절함([bc-dates.md](bc-dates.md) "쿼리 매개변수"). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 1008(`chromite/task-1008-parameters`): `runLibraryQuery`의 날짜 매개변수가 Oracle에서 행을 찾고, 앱의 시간대에 없는 시각을 옮기지 않음([missing-times.md](missing-times.md)
  "Query Library의 날짜 매개변수"). 전에는 Oracle의 `ts = :ts`가 오류 없이 0행이었다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `runLibraryQuery`, `runMonitoringChecks`.
- 2026-12-28 작업 983(`chromite/task-983-agent`): 앱의 시간대에 없는 시각을 옮기지 않음(위 "시간대가 있는 시각", [missing-times.md](missing-times.md)). `AgentJson`, `AgentValues`, `DataTools`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 962(`chromite/task-962-compare-repeated-keys`): `compareQueryResults`가 같은 키의 행을 모두 비교하고, 다 비교하지 못했으면 같다고 답하지 않음(위 "결과 비교"). `model.ai.tools`의 `DataTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `compareQueryResults`(채팅과 MCP)
- 2026-12-28 작업 1006(`chromite/task-1006-sqlite-bytes-key`): SQLite의 어느 열에서나 `0x…`로 보인 바이트를 키로 찾고, 같은 글이 있는 행도 맞으면 거절함(위 "SQLite의 섞인 열"). `model.ai.tools`의 `AgentValues`, `DataTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQLite 연결의 `updateRows`, `deleteRows`
- 2026-12-28 작업 1003(`chromite/task-1003-empty-text`): `copyTable`이 빈 글을 이진 열과 SQL Server `sql_variant`에도 넣음. NULL이 되었다. 위 "복사하고 내보내는 값". `model.ai.tools`의 `AgentValues`. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 997(`chromite/task-997-sqlite-mixed-blob`): SQLite의 값을 칸마다 그 형식으로 읽음(위 "SQLite의 섞인 열"). `model.ai.tools`의 `AgentJson`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 행을 돌려주는 모든 도구(`sampleRows`, `runReadOnlySql`, `runSql` 등, 채팅과 MCP)
- 2026-12-28 작업 988(`chromite/task-988-typed-commit-mode`): 공유 세션의 `SET autocommit`을 쿼리 창이 따름([transactions.md](transactions.md) "입력한 SET autocommit"). `model.ai.tools`의 `AgentSql`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: "단일 연결" 연결의 `runSql`·`runScript`
- 2026-12-28 작업 996(`chromite/task-996-mariadb-uuid`): MariaDB의 `uuid` 열에 값을 넣음(위 "MariaDB의 uuid 열"). `model.ai.tools`의 `AgentValues`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB의 `insertRows`·`updateRows`·`deleteRows`·`importCsv`·`copyTable`(채팅과 MCP)
- 2026-12-28 작업 989(`chromite/task-989-binary-text`): 이진 열에 주는 글을 바이트로 읽음(위 "이진 열에 주는 글"). `model.ai.tools`의 `AgentValues`, `DataTools`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 이진 열이 있는 테이블의 `insertRows`·`updateRows`·`deleteRows`·`importCsv`(채팅과 MCP)
- 2026-12-28 작업 972(`chromite/task-972-copy-values`): `copyTable`과 `exportData`가 값을 그대로 옮김(위 "복사하고 내보내는 값"). `AgentJson`, `AgentValues`, `TransferTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 시각·XML·JSON·이진 값을 읽는 모든 도구, `insertRows`·`updateRows`·`deleteRows`·`importCsv`(채팅과 MCP)
- 2026-12-28 작업 966(`chromite/task-966-ask-float-columns`): 어느 `FLOAT` 열이 반올림되는지 묻는 일을 표의 저장과 합침("FLOAT 키로 찾는 행"). `model.ai.tools`의 `DataTools`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `updateRows`·`deleteRows`(채팅과 MCP)
- 2026-12-28 작업 971(`chromite/task-971-sqlite-affinity`): `copyTable`이 SQLite 사이에서 선언된 형식을 쓰고, Oracle의 `BINARY_FLOAT`·`BINARY_DOUBLE`을 실수 열로 만듦([sqlite-type-mapping.md](sqlite-type-mapping.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 969(`chromite/task-969-sqlite-date-text`): SQLite의 날짜와 시각을 앱의 다른 곳과 같은 글로 쓰고 읽은 값 그대로를 키로 받음. `TIME` 열과 형식 없는 열이 글을 받음([sqlite-date-text.md](sqlite-date-text.md)).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite에 쓰는 행 도구, `importCsv`, `copyTable`(채팅과 MCP)
- 2026-12-28 작업 956(`chromite/task-956-agent-float-key`): MySQL·MariaDB의 `FLOAT` 키를 저장된 값으로 바꿔 행을 찾음("FLOAT 키로 찾는 행"). 똑같이 보이는 다른 행을 고치거나 지웠다. `model.ai.tools`의 `DataTools`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `updateRows`·`deleteRows`(채팅과 MCP)
- 2026-12-28 작업 942(`chromite/task-942-agent-trigger-rows`): SQL Server의 트리거가 낸 답을 끝까지 읽음("트리거가 있는 테이블의 행 도구"). 트리거가 롤백한 변경을 성공이라고 답했다. `model.ai.tools`의 `DataTools`,
  `TransferTools`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 `insertRows`·`updateRows`·`deleteRows`·`importCsv`·`copyTable`(채팅과 MCP)
- 2026-12-28 작업 957(`chromite/task-957-agent-date-rest`): MySQL·MariaDB `TIMESTAMP`에 글이 말하는 순간을 넣고, Oracle의 시간대가 있는 시각과 PostgreSQL의 무한대를 읽은 글로 다시 받고, `DATE` 열에 날짜 뒤의 글과 시각을 주면 거절함("시간대가 있는 시각"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 날짜와 시각 열을 읽고 쓰는 Agent 도구(`sampleRows`, `insertRows`, `updateRows`, `deleteRows`, `exportData`, `importCsv`, `copyTable`, 조회 도구).
- 2026-12-28 작업 936(`chromite/task-936-agent-bc-dates`): PostgreSQL `timestamptz` 열에 글이 말하는 순간을 넣음("시간대가 있는 시각"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `timestamptz` 열에 쓰는
  `insertRows`·`updateRows`·`deleteRows`·`importCsv`·`copyTable`.
- 2026-12-28 작업 936(`chromite/task-936-agent-bc-dates`): 기원전 날짜를 ` BC`와 함께 읽고 씀. Oracle의 날짜 키가 행을 찾고, 내보낸 파일에 Oracle의 시간대가 있는 시각이 글로 나감
  ([bc-dates.md](bc-dates.md) "Agent 도구"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `insertRows`·`updateRows`·`deleteRows`·`importCsv`·`copyTable`·`exportData`와 날짜 열을 읽는 도구.
- 2026-12-28 작업 946(`chromite/task-946-boolean-text`): 참거짓 열에 주는 글자를 서버처럼 읽고 다른 글자와 MySQL·MariaDB `BIT(1)`에 들어가지 않는 수를 거절함("비트 열의 값"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `insertRows`·`updateRows`·`deleteRows`·`importCsv`·`copyTable`
- 2026-12-27 MariaDB의 `getRoutineStats`가 세지 않은 값을 0으로 보이지 않음, 계측에서 빠진 데이터베이스의 인덱스를 안 쓰인다고 하지 않음(작업 940,
  `chromite/task-940-mariadb-routine-zeros`, "꺼진 소비자·계측과 0"). 안의 문장의 합은 `routine`에서 `statement_totals`로 나뉘었다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는
  기능: MySQL·MariaDB의 `getRoutineStats`·`getTopQueries`·`getIndexUsage`·`getUnusedIndexes`).
- 2026-12-27 MariaDB와 8.0.28 전 MySQL의 `getTopQueries`·`getRoutineStats`가 행 잠금 대기를 0으로 보이지 않음(작업 938, `chromite/task-938-mariadb-lock-wait`, "잠금 대기와 실행 시간").
  전에는 기다린 문장이 느린 문장으로 보였고, `notes`는 기다린 시간을 뺐다고 했다. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 작업 937(`chromite/task-937-integer-overflow`): 정수 열에 들어가지 않는 수를 거절하고 `BIGINT UNSIGNED`의 큰 수를 받음("비트 열의 값"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `insertRows`·`updateRows`·`deleteRows`·`importCsv`·`copyTable`
- 2026-12-27 작업 932(`chromite/task-932-mysql-bit-string`): 여러 비트의 열에 값을 비트로 넣음("비트 열의 값"). 전에는 무엇을 주어도 0이 저장되었다
- 2026-12-27 실패하거나 취소된 `exportData`가 있던 파일을 그대로 두고, 파일을 쓰지 않았다고 말함(작업 905, `chromite/task-905-agent-export-file`, "전송 (`agent.transfer`)"). 전에는 취소가 성공으로
  답해졌다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `exportData`의 CSV·JSON·XLSX 파일과 결과.
- 2026-12-27 취소된 `runScript`는 `stopOnError=false`여도 거기서 끝나고, 취소된 문장과 실행하지 않은 문장을 말함(작업 910, `chromite/task-910-cancel-ends-agent-script`, "취소된
  스크립트"). `cancelQuery`와 `stopOnError`의 설명도 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `runScript`의 취소와 결과, `cancelQuery`가 답하는 수.
- 2026-12-27 자동 커밋에서 취소된 문장이 적용되었을 수 있음을 결과가 말함(작업 907, `chromite/task-907-agent-cancel-unknown`, "답 없이 끝난 문장"). SQL 도구 작업의 로그도 말함.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `runSql`, `runScript`와 DDL 도구의 오류 결과, SQL 도구 작업의 실행 기록.
- 2026-12-27 `getPerformanceReport` 도구와 "성능 점검" 플레이북, 서버가 모아 둔 문장의 값 가리기(작업 899, `chromite/task-899-agent-performance`, 위 "서버가 모아 둔 문장의 값
  가리기"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 문장을 돌려주는 진단 도구 모두, `getCachedPlans`의 매개변수 값을 쓰던 플레이북 3번과 6번.
- 2026-12-27 진단 도구가 다른 세션의 DDL 잠금 뒤에서 멈추지 않음: 3초 뒤 확인하지 못했다고 답하고, `getBlockingChain`·`listLocks`는 기다리지 않는다(작업 900,
  `chromite/task-900-locks-behind-ddl`, [swing-admin-tools.md](swing-admin-tools.md) "DDL 잠금 뒤의 읽기"). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 `getUnusedIndexes`의 비교를 SQL에서 Java로 옮기고 틀린 조언을 없앰(작업 897, `chromite/task-897-index-comparison`, [index-advice.md](index-advice.md)).
  회귀 테스트는 실행하지 않았다.
- 2026-12-27 진단 도구가 꺼졌거나 이 로그인에 숨긴 원천을 빈 행으로 답하던 것을 고침(작업 893, `chromite/task-893-diagnostics-not-checked`, 위 "확인하지 못한 것을
  말하기"): `notChecked`·`incomplete` 목록과 이유, 잠금 대기와 실행 시간 나누기, `checkDiagnosticAccess`의 권한과 도구의 짝. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 `listPrincipals`가 MySQL 8의 역할 소속(`memberships`)을 줌(작업 859, `chromite/task-859-mysql-role-memberships`). 전에는 MariaDB만 주었다. 회귀 테스트는 실행하지 않았다.
  - `mysql.role_edges`에서 읽고 열 이름은 MariaDB와 같다. MySQL의 역할은 호스트까지가 이름이라 `role_host`를 더했다. `FROM`이 역할, `TO`가 그 역할을 받은 계정이다. MySQL 설명서의 글은
    반대로 적었지만, 서버의 뷰 `information_schema.APPLICABLE_ROLES`(MySQL 8.4의 `SHOW CREATE VIEW`)가 `TO_USER`를 지금 사용자와 비교하고 `FROM_USER`를 역할로 준다.
  - MySQL은 역할과 사용자를 같은 계정으로 두고 구별하는 표시가 없다. 새 역할은 잠겨 있지만 `ALTER USER`로 바뀌고 사용자도 잠글 수 있어, 잠김으로 역할을 판단하지 않는다.
    소속의 `role` 열에 나온 계정이 역할로 쓰이는 계정이다. 아무에게도 주지 않은 역할은 알 수 없다.
  - 기본 역할(`mysql.default_roles`)은 넣지 않았다. 계정 하나에 여러 개일 수 있어 MariaDB의 `default_role` 열과 맞지 않고, 사용자 문장에 넣으면 이 테이블이 없는 5.7에서 사용자 목록까지
    실패한다. `mandatory_roles` 변수로 모두에게 준 역할도 소속에 나오지 않을 수 있다.
  - MySQL 5.7에는 `role_edges`가 없어 소속만 오류로 답하고 나머지 둘은 답한다(5.7 서버가 없어 실행하지 않았다. 권한이 없는 로그인에서 문장마다 따로 답하는 것은 확인했다).
- 2026-12-27 "단일 연결"의 공유 세션에서 쓰는 호출 뒤 세션의 DB·스키마를 모델에 다시 읽음(작업 855, `chromite/task-855-session-move-search`), 위 "호출이 시작하는 DB와 스키마".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: "단일 연결" 연결에서 에이전트의 `runSql`·`runScript`와 쓰기 도구, 그 뒤 쿼리 창의 DB 선택과 탐색기의 개체 변경.
- 2026-12-27 MariaDB의 진단 답 세 가지를 고침(작업 846, `chromite/task-846-mariadb-principals`). 회귀 테스트는 실행하지 않았다.
  - `listPrincipals`: MySQL 문장이 `mysql.user`에 없는 `account_locked`를 물어 실패했다(MariaDB의 `mysql.user`는 뷰). MariaDB 블록을 더해 사용자와 역할(`is_role`), 역할 소속, 권한을
    준다. 잠김은 `mysql.global_priv`의 JSON에서 그 값 하나만 읽는다. 그 문서에 암호 해시가 있기 때문이다. MariaDB 문서에 따르면 `global_priv`와 계정 잠금은 10.4부터 있으므로 10.4 이상에서 된다.
    그 전 버전에서는 전처럼 사용자 문장만 오류를 준다. 11.8에서만 시험했다.
  - `getIndexUsage`: 별칭 `reads`가 MySQL과 MariaDB의 예약어라 두 서버에서 늘 문법 오류(1064)였다. 따옴표를 붙였다.
  - `checkDiagnosticAccess`: MariaDB의 `SHOW GRANTS`는 `IDENTIFIED BY PASSWORD`와 함께 암호 해시를 준다. 그 절을 답에서 뺀다(`PermissionProbe`).
  - MySQL 블록을 함께 쓰는 나머지 진단 SQL은 MariaDB 11.8에서 하나씩 실행해 오류가 없음을 확인했다. 시험 서버는 `performance_schema`가 꺼져 있어 그것을 읽는 도구는 빈 답만 보았다.
- 2026-12-27 MariaDB 드라이버로 연결한 MySQL 8을 MySQL로 봄(`DbFamily`가 모델에 물음). 진단 SQL과 실제 계획이 MariaDB의 문장이라 실패했다(작업 824,
  [mysql-server-kind.md](mysql-server-kind.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 MySQL·MariaDB의 `getBlockingChain`과 `listOpenTransactions`: 세션의 `time_zone`이 서버 운영 체제의 시간대와 다르면 `tx_age_sec`와 `wait_time_ms`가 그만큼 틀리고
  `minSeconds`가 잘못 거르던 문제(작업 834, `chromite/task-834-mysql-wait-time`, [swing-admin-tools.md](swing-admin-tools.md) "MySQL·MariaDB의 대기 시간"). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 `updateRows`·`deleteRows`의 키 하나가 여러 행을 바꾸지 않음(작업 822, `chromite/task-822-agent-one-row`, 위 "키 하나는 한 행"). 열린 트랜잭션에서 도구가
  거부한 호출이 PostgreSQL의 트랜잭션이 중단됐다고 적지 않음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `updateRows`, `deleteRows`, 열린 트랜잭션에서
  거부한 `insertRows`·`importCsv`·`copyTable`의 안내.
- 2026-12-27 감사 기록을 쿼리 기록이 읽음(`AIToolAuditLog.readChanges`), 도구가 도는 스레드의 표시(`AIToolExecutor.isRunning`) (작업 810, "감사 기록"). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 객체와 목록 안의 비밀 이름도 감사 기록과 확인 창의 인수 표에서 가림(결함 813, `chromite/task-813-mask-lists`, 위 "감사 기록"). 전에는
  `insertRows`와 `updateRows`가 `password` 열에 넣은 값이 그대로 남았다. 디버그 로그(`chromite-debug.log`)에 적는 도구의 오류에서도 문장의 비밀번호를 가린다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 감사 기록, Audit Log 탭, 확인 창의 인수 표, 도구 오류의 디버그 로그.
- 2026-12-27 문장에 적힌 비밀번호를 감사 기록, 저장된 대화, AI 제공자와 MCP 클라이언트로 가는 글에서 가림(결함 811,
  `chromite/task-811-secret-mask`, 위 "문장에 적힌 비밀번호 가리기"). 비밀번호 자리에 `***`를 적은 쓰기 호출은 거절한다. 옛 기록은 그대로 둔다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 도구의 결과와 오류 글, 감사 기록, 저장된 대화, "Ask Chromite Agent", `@ai`의 뷰 설명.
- 2026-12-27 데이터를 바꾸는 순서를 지시문과 도구 설명에 넣고 `runSql`에 `expectedRows`를 더함(작업 807, `chromite/task-807-agent-data-change`, 위 "데이터 변경").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 채팅과 MCP의 지시문, `runSql`의 인수와 결과, 에이전트 호출의 확인 대화상자, 쿼리 창의 실행 확인 질문의 행 수 줄.
- 2026-12-27 연결이 끊긴 호출: 끊긴 세션을 버리고 다음 호출은 새 세션에서 실행, 답이 오지 않은 문장과 커밋의 결과를 사실대로 알림, 롤백하지 못한 호출의 세션을
  자동 커밋으로 되돌리지 않음(작업 806, "연결이 끊긴 호출"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 에이전트의 쓰기·읽기 도구의 세션 고르기, `commitTransaction`·`rollbackTransaction`, `disconnect`, 앱을 닫을 때의
  에이전트 트랜잭션 확인
- 2026-12-27 BEGIN으로 연 트랜잭션 안의 호출: 자동 커밋 연결에서 에이전트가 연 트랜잭션이 있으면 `insertRows`·`updateRows`·`deleteRows`·`importCsv`·`copyTable`도 그 안에서
  실행하고 끝내지 않음. 전에는 앞 변경까지 묻지 않고 커밋했다. SQLite의 `BEGIN`을 알아봄(작업 815, "BEGIN으로 연 트랜잭션 안의 호출"). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 에이전트의 행 쓰기 도구, 수동 커밋 연결에서 실패한 쓰기 호출의 결과, SQLite 연결의 에이전트 호출
- 2026-12-27 MySQL/MariaDB·Oracle의 암묵적 커밋을 모든 도구에서 먼저 물음(`copyTable`의 `createTarget`, `runLibraryQuery`, 주석 뒤의 DDL, DDL이 아닌 문장), 오류와 함께 끝난
  트랜잭션을 "이미 커밋됨"이라고 하지 않음, 공유 세션에서 실패한 `ATOMIC` 호출에 `transactionNote`를 붙임, `insertRows`·`importCsv`의 설명을 고침(작업 817, "암묵적 커밋 앞의
  질문"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 에이전트의 SQL·DDL·라이브러리 쿼리·표 복사 호출의 질문, 실패한 호출의 결과
- 2026-12-27 `copyTable`의 `createTarget`이 만든 테이블이 실패 뒤에 남으면 결과가 말함(작업 829, `chromite/task-829-copytable-created-note`, "배치의 부분 실패").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB·Oracle에서 실패한 `copyTable`의 결과와 감사 기록
- 2026-12-27 `runSql`과 문장이 하나인 `runScript`의 질문에 바뀔 행과 되돌리기 스크립트(작업 767, `chromite/task-767-undo-agent`, [undo-script.md](undo-script.md) "Chromite Agent").
  에이전트의 세션을 기다리는 동안에도 취소가 듣는다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 확인 대화상자, "항상 허용", 도구 카드, 감사 기록, MCP 호출의 취소.
- 2026-12-27 `runScript`가 열린 트랜잭션이 오류와 함께 끝난 문장에서 멈춤(작업 830, `chromite/task-830-script-after-server-rollback`, "배치의 부분 실패"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 실패한 문장이 있는 `runScript`의 결과, `stopOnError=false`인 스크립트의 실행
- 2026-12-27 `listRoutines`가 PostgreSQL과 SQL Server의 프로시저를 `FUNCTION`으로 적던 것을 고치고, 이름이 같은 함수와 프로시저를 각각 적음(작업 780,
  `chromite/task-780-agent-routine-types`, 위 "루틴의 종류"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `listRoutines`의 종류와 순서,
  `searchObjects`의 루틴.
- 2026-12-27 `contains`가 모든 DB에서 같은 이름을 찾음(작업 777, `chromite/task-777-agent-metadata-gaps`, 위 "이름 거르기"): 대소문자를 가리는 DB와
  `listSchemas`의 `_`, `%`가 달랐다. `searchObjects`가 PostgreSQL의 함수를 찾고, `schema` 인수의 `_`도 글자 그대로다. `listRoutines`가
  `getFunctions`의 오류를 삼키지 않음. 글이 없는 오류를 "null"로 적던 나머지 자리(계획, 백업, 가져오기, 라이브러리 점검, 교착 상태 그래프, MCP 서버)를
  말로 적음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 메타데이터 도구 네 개, 계획·백업·가져오기·라이브러리·진단 도구의 오류 글,
  설정의 MCP 서버 상태.
- 2026-12-27 드라이버가 구현하지 않은 메타데이터를 오류와 가름(작업 773, `chromite/task-773-sqlite-list-schemas`, 위 "드라이버가 구현하지 않은 메타데이터"): SQLite의
  `listSchemas`가 실패했고, SQL Server에서는 `dbo` 같은 기본 스키마가 빠졌다. 글 없는 드라이버 오류를 말로 적고(위 "도구 결과의 JSON과 오류 글"), 읽기 전용 연결과 회사 정책이 막은 도구를 권한 정책에서 허용하라고 알리지 않음(위 "요청 크기").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 메타데이터 도구, 도구의 오류 글, 채팅의 시스템 프롬프트.
- 2026-12-27 대화의 코드 블록 첫 글자 앞에서 깜박이던 캐럿을 없앰(작업 791, `chromite/task-791-code-block-caret`, 위 "초점 없는 편집 영역의 캐럿"). 버린 대화의 코드 블록이 메모리에 남던 것도
  같은 원인이었다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창과 SQL 미리 보기, 실행 계획 원문, 값 패널의 캐럿.
- 2026-12-27 대화 창의 모서리를 앱의 나머지와 맞춤(작업 776, `chromite/task-776-agent-chat-corners`, 위 "대화 창의 모서리"): 입력 상자(보내기 단추 높이에서 구한 둥글기),
  모델 단추(둥근 끝), 보내기·중지(원), 사용자 글 상자(10), 코드 블록 아이콘 단추(8), 대화 기록의 고른 줄(네모)이 앱의 값과 달랐다. 크기·여백·동작은 그대로다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 대화 창의 입력 상자와 단추, 대화 기록 팝업.
- 2026-12-27 답변의 표 테두리를 두 줄에서 테마 색의 가는 선 하나로(작업 779, `chromite/task-779-chat-table-border`, 위 "답변의 표").
- 2026-12-27 패널보다 넓은 답변의 표에서 뒤쪽 열을 볼 수 없던 문제를 고침: 줄바꿈과 표만의 가로 스크롤, 구분 줄의 정렬(작업 785, `chromite/task-785-chat-wide-table`, 위 "답변의 표").
- 2026-12-27 저장점이 없는 서버(Redshift, Materialize, RisingWave)에서 `profileColumns`와 진단 도구가 모두 실패하던 것을 고침(작업 764, `chromite/task-764-no-savepoint-servers`, [transactions.md](transactions.md)
  "저장점이 없는 서버"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `profileColumns`, PostgreSQL의 진단 도구.
- 2026-12-26 PostgreSQL `refcursor` 값을 커서의 이름으로 읽음(작업 763, `chromite/task-763-refcursor-close`, [swing-value-editors.md](swing-value-editors.md) "PostgreSQL 커서"): 드라이버가 커서를 읽고
  닫아 `runScript`의 다음 `FETCH`가 실패했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 결과를 읽는 도구, `exportData`, `copyTable`.
- 2026-12-26 보이는 권한(작업 762, `chromite/task-762-agent-options-text`): "실제 권한" 열과 `getAgentToolPolicy`가 호출마다 분류하는 도구의 쓰기·위험 호출도 판정해 보임(위 "보이는 권한").
  전에는 막히는 위험한 호출도 "확인"으로 보이거나 말하지 않았고, `getActualPlan`·`runLibraryQuery`의 쓰기 호출은 자동 실행으로 읽혔다. 권한 정책 탭의 분류 규칙이 영어 화면의 기본 폭에서 줄 아래로 잘리던 것,
  이 탭을 다른 이름으로 부르던 문구 둘. 판정과 묻는 것은 그대로다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 권한 정책 표, `getAgentToolPolicy`의 결과, 채팅의 도구 고르기와 MCP 도구 힌트(메서드만 옮김).
- 2026-12-26 회사 정책의 제한(작업 739, `chromite/task-739-company-policy-agent`, [company-policy.md](company-policy.md)): Agent와 MCP 서버 끄기, 허용한 제공자와 주소, 도구 권한의 상한(위 "설정과 판정 순서").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 도구 권한의 판정과 확인 창, 권한 정책 표, 제공자 콤보와 설정 안내, `@ai`, MCP 서버 시작, 도구 창 배치의 저장과 복원.
- 2026-12-26 에이전트 호출이 시작하는 DB·스키마(작업 747, `chromite/task-747-agent-call-database`): 모든 호출이 `database` 인수, `setCurrentDatabase`의 값, 연결의 기본 순서로 정한 자리에서
  시작하고 SQL의 `USE`는 그 호출에만 남음(`sessionNote`로 알림), DB 이름의 대소문자로 세션을 나눔, 거절된 `setCurrentDatabase`가 앞의 값을 남김(위 "호출이 시작하는 DB와 스키마").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 에이전트의 모든 SQL·메타데이터 도구, 수동 커밋 연결의 에이전트 트랜잭션, `USE`로 DB를 바꿔 두고 이어 일하던 대화.
- 2026-12-26 회사 정책의 읽기 전용 연결과 읽을 수 없는 정책 파일(작업 738, `chromite/task-738-company-policy`, [company-policy.md](company-policy.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-26 라이브러리 도구 후속(작업 743, `chromite/task-743-agent-library-calls`): 묻는 동안 바뀐 것을 실행하지 않음(위 "물은 것과 실행하는 것"), 모든 제공자의 객체·목록 인수를
  같은 JSON 글자로(위 "도구 호출의 인수"), PostgreSQL의 형식 맞추기와 `@schema`, 바뀐 행 수와 둘째부터의 결과(위 "Query Library 매개변수"), 스키마마다 에이전트 세션을 나눔(위 "실행 문맥").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 제공자의 도구 호출, 미리 보기가 있는 도구의 확인, 스키마를 정한 에이전트 호출, 앱의 PostgreSQL 매개변수 쿼리.
- 2026-12-26 Query Library 도구가 매개변수를 엔진의 파서로 찾고 앱과 같은 값으로 묶음, `${name}`과 값 없는 매개변수를 거절, 확인 미리 보기에 기본값
  (작업 736, `chromite/task-736-agent-library-parameters`, 위 "Query Library 매개변수"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `runLibraryQuery`, `runMonitoringChecks`,
  라이브러리 도구가 읽는 머리말 값(기본값, 이름, 대상, 기준값).
- 2026-12-26 연결 종류의 쓰기 허용 시간 밖에서 쓰는 도구를 거절(작업 722, `chromite/task-722-write-hours`, 위 "운영 연결"). 회귀 테스트는 실행하지 않았다.
- 2026-12-26 쓰기 전에 연결 이름을 입력하게 하는 연결 종류를 운영으로 보고, 허용한 DB 쓰기의 승인에 이름을 입력하게 함(작업 721,
  `chromite/task-721-typed-connection-name`, 위 "운영 연결"). 회귀 테스트는 실행하지 않았다.
- 2026-12-25 GitHub Copilot 제공자 추가(작업 36, [copilot-provider.md](copilot-provider.md)).
- 2026-12-25 외부 개체의 새 DDL(결함 713, `chromite/defect-713-postgres-foreign-ddl`, [postgresql-foreign-options.md](postgresql-foreign-options.md))로 비밀번호
  가리기를 확인하고, 앞의 이름이나 값이 비밀 이름처럼 끝날 때 뒤의 비밀번호가 남던 것을 가림(위 "저장된 비밀번호 가리기"). 무작위 이름·`TYPE`·`VERSION`·옵션의 글
  여섯 가지를 각 20만 개씩 보았다: 따옴표와 구분 문자만 섞은 글 120만 개는 비밀번호만 정확히 가려졌다. 비밀 이름과 SQL 낱말을 일부러 섞은 120만 개에서 남은
  것은 약 29만 개에서 50개로 줄었다(위 "남는 것"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: `getObjectDdl`, `getTableDetails`)
- 2026-12-25 비밀번호 안의 따옴표를 값의 일부로 읽고, 닫히지 않은 값은 글 끝까지 가림(결함 706, `chromite/defect-706-mask-doubled-quotes`, 위 "저장된
  비밀번호 가리기"). 전에는 `it''s 5` 같은 비밀번호의 따옴표 뒤가 AI 제공자로 갔고, MariaDB의 `CONNECTION`에 든 URL은 따옴표가 있으면 가려지지
  않았다. MariaDB·MySQL·PostgreSQL 시스템 테이블의 정의 694개는 고치기 전과 뒤가 같았다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  `getObjectDdl`, `getTableDetails`, 주석을 돌려주는 도구, 모든 도구의 오류 글, `@ai`의 표 설명)
- 2026-12-24 쿼리 창의 `@ai`가 Chromite Agent에서 마지막으로 고른 제공자와 모델을 씀(작업 702, `chromite/task-702-ai-command-provider`, 위 "`@ai`의 제공자"). 전에는 맨 먼저
  설정한 제공자로 보냈다. 고른 제공자가 설정되어 있지 않으면 멈춘다. `AIAgentProviders`를 `model.ai`로 옮기고, 고른 값은 고르거나 보낼 때만 저장한다. 구성 표의 제공자
  수를 5개로 고침. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 쿼리 창의 `@ai`, 새 대화의 제공자·모델, Options의 Providers 탭)
- 2026-12-22 "단일 연결 사용" 연결에서 SQL을 보내는 에이전트의 읽기·계획·내보내기 도구를 모두 거절함(작업 692, 사용자 결정 #95,
  `chromite/task-692-agent-single-connection`, 위 "단일 연결 연결의 읽기 도구"). 메타데이터만 읽는 호출은 `AgentSql.Mode.METADATA`로 그대로 실행하고,
  `validateSql`은 서버 검사 없이 답한다. 롤백에 기대는 호출만의 거절(#91)과 계획 도구의 공유 세션 거절 셋은 이 거절에 들어가 지웠다. 전에는 쓰는 함수를
  부르는 `SELECT`가 읽기로 실행되어 사용자 세션에서 썼다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 단일 연결 연결의 모든 에이전트 도구,
  보통 연결의 메타데이터 도구·`testConnection`·`getCurrentDatabase`·`setCurrentDatabase`·`previewDdl`·`killSession` 확인, 계획 도구·`runReadOnlySql`·
  `runLibraryQuery`·`exportData`·`copyTable`의 분류, MCP 도구 목록의 `exportData`·`copyTable` 힌트)
- 2026-12-24 도구 결과와 `@ai`의 표 설명에서 저장된 비밀번호를 가림(작업 703, `chromite/task-703-ai-secret-leaks`, 위 "저장된 비밀번호 가리기"). 외부 서버·
  외부 표의 옵션, MySQL/MariaDB 표의 연결 문자열과 Spider 주석, 연결 오류의 URL, `getConnectionInfo`의 데이터베이스 칸이 비밀번호를 담은 채 AI 제공자로
  갔다. PostgreSQL과 MariaDB의 스크래치 개체로 고치기 전과 뒤를 확인했다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: `getObjectDdl`,
  `listTables`·`describeTable`·`listRoutines`의 주석, `getTableDetails`, 모든 도구의 오류 글, 감사 기록의 `error`)
- 2026-12-21 `exportData`의 XLSX 머리글 칸(열 이름)도 32,767자 한도로 자르고, 자른 머리글 칸 수(`cutHeaderCells`)를 결과와 `note`에 더함(결함 663,
  `chromite/defect-663-xlsx-other-cells-limit`, 위 "모델에 가지 않는 글의 자르기"). 전에는 32,767자를 넘는 열 이름이 내보내기를 실패시켰다. 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: `exportData`의 XLSX 결과)
- 2026-12-21 `exportData` 결과에 자른 XLSX 칸 수(`cutCells`)와, 자른 칸이 있으면 첫 칸(`firstCutRow`, `firstCutColumn`)과 `note`를 더함(결함 659,
  `chromite/defect-659-excel-cell-cut-notice`, 위 "모델에 가지 않는 글의 자르기"). 전에는 32,767자를 넘는 칸을 잘라도 결과가 말하지 않았다. 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: `exportData`의 CSV·JSON·XLSX 결과)
- 2026-12-21 `AITextUtils.characterEnd`의 규칙을 model `GeneralUtils.characterEnd`로 옮기고 그것을 부름(동작은 같다). ui.swing의 다른 화면도
  같은 규칙으로 자른다(결함 656, `chromite/defect-656-ui-text-cuts`, [swing-frontend.md](swing-frontend.md) "화면 글을 자르는 곳의 두 반쪽 문자").
- 2026-12-21 Agent 화면에서 자르는 글(대화 제목 48자, 확인 대화상자의 인수 값 400자, 도구 카드의 인수·결과 글 6,000자와 오류 글 160자)도 두 반쪽
  문자를 가르지 않음(결함 655, `chromite/defect-655-ai-ui-text-cuts`, 위 "화면에서 자르는 글"). 전에는 반쪽이 깨진 글자로 보였고, 제목에 반쪽이
  남은 대화는 저장되지 않았다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 대화 제목과 대화 기록·저장, 도구 실행 확인 대화상자, 도구 호출 카드)
- 2026-12-21 모델에 가지 않는 글을 자르는 곳(XLSX 칸, 감사 기록의 인수, 엔진의 오류 글)과 날짜 값의 앞 10자도 두 반쪽 문자를 가르지 않음(결함 654,
  `chromite/defect-654-ai-text-cuts-rest`, 위 "모델에 가지 않는 글의 자르기"). 전에는 XLSX 값이 `?`로 끝났고, 감사 기록은 그 호출의 줄을 쓰지 못해
  기록이 빠졌다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: `exportData` XLSX, 감사 기록과 Audit Log 화면, 확인 대화상자의 인수, OpenAI
  계정 로그인·Chat Completions 엔진·HTTP 오류 글, 날짜 열에 값을 넣는 도구)
- 2026-12-21 모델에 가는 글을 자르는 모든 곳이 두 반쪽 문자를 가르지 않음(`AITextUtils.characterEnd`), `getEditorHistory`가 쓰인 그대로 도구 결과 한도
  안의 항목만 통째로 돌려줌, `runReadOnlySql`이 `offset` 없이도 `rowFormat=arrays`를 따름(결함 653, `chromite/defect-653-agent-text-cuts`, 위 "두 반쪽
  문자를 가르지 않는 자르기", "쿼리 창 기록의 크기", "runReadOnlySql의 행 모양"). 전에는 칸 한도 등이 이모지를 갈라 반쪽이 남았고, 큰 기록은 실행기가 잘라
  `count`와 항목 수가 달랐고, 표 전체는 늘 행 객체였다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 집합을 읽는 모든 Agent SQL 도구의 칸
  한도, `runScript`·`getEditorHistory`·진단·SQL Server 에이전트 작업·백업 도구의 글, `runReadOnlySql`의 `rowFormat`, AI 도우미의 대화 기록 줄이기)
- 2026-12-21 혼자 크기 한도를 넘는 행을 빼지 않고 글을 줄여 돌려주고, `getQueryWindowText`의 글을 결과 전체가 쓰인 그대로 도구 결과 한도 안에 둠
  (결함 652, `chromite/defect-652-agent-oversize-values`, 위 "한도보다 큰 행 하나", "쿼리 창 글의 크기"). 전에는 그런 행에서 쪽이 0행에 `nextOffset` =
  `offset`이라 쪽 넘기기가 멈췄고, 쿼리 창 글은 실행기가 다시 잘라 도구의 안내와 달랐다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 집합을
  읽는 모든 Agent SQL 도구의 크기 한도와 쪽 넘기기, `getQueryWindowText`)
- 2026-12-21 Agent 미리 보기: 기록을 줄일 때 오래된 도구 결과의 앞 300자 미리 보기(`AIAgentChat.previewEnd`)가 수·`true`·`false`·`null`과 두 반쪽
  문자를 가르지 않고 그 앞에서 끝남(결함 651, `chromite/defect-651-agent-page-size`, 위 "기록 줄이기"). 전에는 300자째에서 잘라 `1234567890`이 온전한
  값처럼 보이는 `1234...`가 됐고, 이모지의 반쪽만 남았다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 긴 대화에서 모델에 보내는 기록)
- 2026-12-21 행을 크기로 나누는 Agent 도구의 한 쪽(`runReadOnlySql`의 `offset`, `sampleRows`)을 쓰일 JSON 글 그대로 재고, 실행기가 덧붙이는 자리를 남김
  (결함 651, `chromite/defect-651-agent-page-size`, 위 "한 쪽의 크기"). 전에는 행 길이만 세어 쪽이 1 MB를 넘었고, 실행기가 끝 행을 빼거나 마지막 값을
  잘라도 `rowCount`·`nextOffset`이 그 행을 세어 다음 쪽이 건너뛰었다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 1 MB 가까운 Agent 도구 결과
  (채팅, MCP), 결과 집합을 읽는 모든 SQL 도구의 크기 한도)
- 2026-12-21 1 MB를 넘는 Agent 도구 결과의 자르기가 값을 바꾸지 않음(결함 650, `chromite/defect-650-agent-result-cut`, 위 "결과 자르기"). 전에는 잘린
  값이 JSON 글 앞부분을 담은 문자열이 되어 null이 `"n"`, 수가 `""`가 됐고 표의 `columns`가 행보다 짧아졌으며, 성공 결과는 1 MB를 넘는 `truncatedText`
  조각이었다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 1 MB를 넘는 Agent 도구 결과(채팅, MCP)와 그 채팅 카드)
- 2026-12-21 실행기가 만들거나 다시 쓰는 결과 글(오류 결과와 거기 붙인 도구의 결과, Commit/Roll back 답을 붙인 결과, 잘라 낸 결과)을 도구와
  같은 설정의 Gson 하나로 씀(결함 649, `chromite/defect-649-agent-result-rewrite`, 위 "도구 결과의 JSON과 오류 글"). 전에는 그 결과에서 null
  멤버(행의 null 값 포함)가 빠지고 `'`·`<`·`>`·`&`·`=`가 이스케이프됐다. 트랜잭션 처리(무엇을 커밋·롤백하는지)는 바뀌지 않았다. 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: Agent 도구의 오류 결과와 트랜잭션 답을 붙인 결과의 글(채팅, MCP), 1 MB를 넘는 결과의 자르기)
- 2026-12-21 도구 결과는 항상 엄격한 JSON(NaN·무한대 수는 문자열), 오류 글에서 JVM이 만든 프로그래밍 오류의 글과 감싼 예외의 클래스 이름을 뺌
  (결함 648, `chromite/defect-648-agent-plan-nan`, 위 "도구 결과의 JSON과 오류 글"). 전에는 계획 노드의 NaN 비용이 맨 `NaN`으로 나가 결과가 JSON이
  아니었고, 계획 오류 뒤에 NPE의 JVM 글이 붙었다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 모든 Agent 도구의 결과와 오류 글(채팅,
  MCP), 채팅의 오류 항목, 원시 백업 도구의 실패 글)
- 2026-12-21 드라이버 계획기의 예상 계획(`explainQuery`, `comparePlans`)이 노드 목록의 null을 건너뛰고, 읽지 못하는 노드는 계획의 오류로 알림(결함 646,
  `chromite/defect-646-plan-model-null-nodes`, 위 "드라이버 계획기의 예상 계획"). 전에는 도구 결과가 NPE의 JVM 글뿐이었다. 회귀 테스트는 실행하지
  않았다(영향받을 수 있는 기능: SQL Server·PostgreSQL·MySQL·MariaDB·Oracle 밖 DB의 `explainQuery`·`comparePlans`)
- 2026-12-20 "`getObjectDdl`"의 DDL 탭이 없는 개체 예에서 Oracle 동의어를 뺌: 결함 572부터 동의어는 스크립트 개체라 DDL 탭의 글을 받는다(결함 579, 문서만)
- 2026-12-20 "모델에서 이름 찾기": 스키마도 DB도 주지 않은 이름은 연결이 아니라 세션의 기본 스키마(없으면 기본 DB)를 새로 고침(결함 575 검토).
  없는 이름 하나가 연결 전체를 다시 읽을 수 있었다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 위 결함 575 항목과 같음)
- 2026-12-20 모델에서 찾는 이름(`getObjectDdl`의 개체, 도구의 `database` 인수, `setCurrentDatabase`의 `schema`, 네이티브 백업·복원의 DB·스키마·표)을
  찾지 못하면 모델에 있는 가장 가까운 컨테이너를 호출마다 한 번 새로 고침(결함 575, 위 "모델에서 이름 찾기"). 연결한 뒤 만든 스키마·DB의 이름은 DB 노드를
  새로 고치기 전까지 찾지 못했다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 에이전트·MCP의 `getObjectDdl`, `database` 인수가 있는 모든 도구,
  `setCurrentDatabase`, PostgreSQL·MySQL/MariaDB `backupDatabase`·`restoreDatabase`, 새로 고친 연결의 Object Explorer 트리)
- 2026-12-20 SQL Server 개체의 `getObjectDdl` 글에 설명(`MS_Description`)이 DDL 탭처럼 들어감(결함 574, [mssql-schema-ddl.md](mssql-schema-ddl.md) "설명").
  에이전트 쪽 코드는 바꾸지 않았다
- 2026-12-20 `getObjectDdl`이 표에도 DDL 탭의 글을 줌(결함 571, 위 "`getObjectDdl`"). 표 DDL 생성기의 글은 DDL 탭과 달랐다(머리 주석, PostgreSQL의 붙은
  트리거, MariaDB의 엔진·문자 집합, SQL Server 열 DEFAULT가 없음). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 에이전트·MCP의 `getObjectDdl`)
- 2026-12-20 `getObjectDdl`이 표가 아닌 개체에 DDL 탭의 글을 주고, 표·뷰 밖의 개체도 이름으로 찾음(결함 564, 위 "`getObjectDdl`"). PostgreSQL 시퀀스는
  "table editor not found"였고 루틴·트리거·형식·SQL Server 시퀀스·동의어 등은 찾지 못했다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  에이전트·MCP의 `getObjectDdl`, `PermissionProbe`의 `getObjectDdl` 항목)
- 2026-12-19 DataDam 삭제(작업 505, [datadam-removal.md](datadam-removal.md)): 비밀 저장 표와 설계 결정, temperature 줄에서 DataDam 엔진 언급을 뺌.
- 2026-12-15 DB에 물을 수 없는 연결(Altibase 등)의 공유 세션에서 에이전트가 보낸 `COMMIT`·`ROLLBACK` 문장 하나가 성공하면 기록을 끝내고, SQLite는
  주석 뒤의 끝 문장도 찾음(앱 변경 352, `chromite/transaction-end-records`): 위 "공유 세션의 작업과 기록"의 "호출 안의 끝"·"남는 것", 측정은
  [transactions.md](transactions.md) "보낸 텍스트 안의 끝". 전에는 끝난 트랜잭션이 결과에 `transactionOpen` true·"not committed"로, 상태 줄과
  끊기 질문에 열린 것으로 남았다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 에이전트 SQL 도구의 `transactionOpen`·`sharedOpen`과 공유 세션
  알림, 상태 줄·Query 메뉴·닫기·끊기 질문, SQLite 수동 커밋 연결의 문장 실행 끝)
- 2026-12-15 그 밖의 DB의 예상 계획(드라이버 계획기)이 연결의 기본 문맥 대신 에이전트 자기 세션의 늘 롤백되는 트랜잭션에서 만들어짐(앱 변경 351,
  `PlanTools.genericPlan`, `AgentSql.Runner.getSession`). 읽기라고 증명되지 않은 문장은 WRITE로 묻고, "단일 연결" 연결에서는 묻기 전에 거절하며, `database` 인자를 쓴다.
  전에는 READ로 묻지 않고 계획해, Altibase `EXPLAIN PLAN = ON`에서 데이터 변경이 실행됐다(자동 커밋이면 커밋, 단일 연결이면 쿼리 창의 트랜잭션에).
  위 "드라이버 계획기의 예상 계획". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: SQL Server·PostgreSQL·MySQL·MariaDB·Oracle 밖 DB의
  `explainQuery`·`comparePlans`, 특히 SAP HANA·Exasol 계획기의 실행 전 판단). `ROLLBACK` 호출 동안 자동 커밋 문맥의 기록도 수동 커밋으로 둔다
  (`AgentSql.recordManualCommit`, 위 "계획기가 보는 기록"): 드라이버에서만 끄면 기록이 자동 커밋이라 두 계획기가 자동 커밋 연결에서 거절했다
- 2026-12-15 MariaDB·MySQL이 읽기 전용 트랜잭션에서 계획하지 않는 데이터 변경의 예상 계획을 WRITE로 묻고 롤백되는 트랜잭션에서 만듦(앱 변경 348,
  `chromite/agent-estimated-plan-mariadb-dml`, 2026-12-15 사용자 결정 "묻고 나서 롤백"): 위 "MariaDB·MySQL 데이터 변경의 예상 계획". 전에는 `explainQuery`·`comparePlans`가
  묻지 않고 READ로 보내 서버의 "Cannot execute statement in a READ ONLY transaction"으로 끝났고, `validateSql`은 올바른 DML을 같은 오류와 함께
  `serverValid: false`로 답했다. 이제 `validateSql`은 그런 문장을 서버에서 검사하지 않고 `serverNote`로 알리고, MCP `readOnlyHint`는 두 도구에서 false다.
  확인 미리보기는 `getActualPlan`과 예상 계획 두 도구에만 있다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: MariaDB·MySQL `explainQuery`·
  `comparePlans`의 분류와 확인, `validateSql`의 서버 검사, MCP 도구 목록의 힌트, 계획 도구의 확인 미리보기, "단일 연결" 거절 글)
- 2026-12-15 분류를 정하기 전에 거절된 호출은 채팅 카드에 분류 배지가 없고 감사 기록에 `access`가 없음(앱 변경 345,
  `chromite/agent-card-no-badge-refused-classification`, 사용자 결정 "배지 빼기"): 위 "분류 배지". 카드의 분류는 실행기가 결과로 돌려준다.
  전에는 채팅 실행기가 호출 뒤에 분류기를 다시 불러 그 거절을 삼키고 도구의 정적 분류를 넣었고, 카드는 분류가 없으면 정적 분류를 보였으며,
  감사 기록은 정적 분류(모르는 도구는 READ)를 적었다. 연결한 뒤 다시 분류하다 거절된 호출은 데이터 소스 없이 정한 잠정 분류를 보였고, 이제 그것도
  배지와 `access`가 없다. 실행 중인 카드도 이제 배지가 없다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  채팅 도구 카드의 배지, 감사 기록의 `access`와 Audit Log 분류 칸, 실행기를 지나는 모든 도구 호출의 결과)
- 2026-12-14 `getActualPlan`이 SQL Server `GRANT`·`REVOKE`·`DENY`와 `ALTER VIEW`·`PROC(EDURE)`·`FUNCTION`·`TRIGGER`도 확인 요청 전에 거절함(앱 변경 347,
  `chromite/agent-actual-plan-no-plan-more`): 위 "측정하지 못하는 문장". 실행해 보아 계획이 없었는데도 WRITE·DANGEROUS로 물은 뒤 실행·롤백하고
  "It produced no plan"으로 끝났다. 그 밖의 `ALTER`(`ALTER TABLE` 등)는 전처럼 묻는다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  SQL Server `getActualPlan`·`comparePlans`(actual=true)의 확인 전 거절)
- 2026-12-14 한 문장 판정이 서버가 한 문장으로 읽는 글을 두 문장으로 거절하지 않음(앱 변경 344, `chromite/agent-one-statement-check`): 위 "한 문장
  판정의 자리". 전에는 문장 단어를 바로 앞 단어 몇 가지로만 허용해 MariaDB `REPLACE INTO`, `SELECT … INTO`, SQL Server `CREATE OR ALTER PROCEDURE`,
  `WITH … DML`, `EXPLAIN ANALYZE`, 외래 키 동작, `ALTER TABLE … DROP` 등을 `getActualPlan`·`explainQuery`·`comparePlans`가 거절하고 `validateSql`이
  서버로 검사하지 않았다. 붙여 쓴 두 문장은 그대로 거절한다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 계획 도구의 한 문장 거절,
  `validateSql`의 서버 검사 여부)
- 2026-12-14 `getActualPlan`이 측정하지 못할 문장을 확인 요청 전에 거절하고, SQL Server의 계획 없는 결과가 실행·롤백과 계획 없음을 말함(앱 변경 343,
  `chromite/agent-actual-plan-unmeasurable`): 위 "측정하지 못하는 문장". 전에는 측정이 받지 않는 문장(예: Oracle·PostgreSQL·MariaDB의 `CREATE TABLE`)을
  WRITE로 물은 뒤 INVALID·문법 오류로 끝났고, SQL Server는 실행한 문장에 "SHOWPLAN permission is needed"라고 답했다. 측정하는 문장의 분류, 질문,
  결과는 그대로다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: `getActualPlan`의 분류와 결과, `comparePlans`(actual=true), SQL Server
  `explainQuery`의 계획 없는 결과)
- 2026-12-14 `getActualPlan` 측정의 확인 대화상자 첫 줄, 결과의 `note`, 도구 설명, 플레이북 `tune-slow-query`가 롤백이 되돌리지 못하는 것(예: 시퀀스
  진행)은 남는다고 말함(앱 변경 340, `chromite/agent-actual-plan-rollback-text`): 위 "실제 계획 측정의 롤백이 되돌리지 못하는 것". 전에는 "then rolls it
  back"·"rolled back"만 말해, 시퀀스를 진행한 측정을 허용하면 값이 바뀐 채 남는데도 되돌린다고 알렸다. 분류, 묻는 수준, 실행 방식은 그대로다.
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: `getActualPlan`의 확인 대화상자와 결과, 채팅·MCP의 도구 설명과 `tune-slow-query` 플레이북)
- 2026-12-14 연결하지 않은 연결에서 데이터 소스 없이 정한 분류를 실행기가 연결한 뒤 다시 정함(앱 변경 339, `chromite/agent-policy-before-connect`):
  위 "권한 분류를 정하는 때". 전에는 `runLibraryQuery`·`getActualPlan`이 연결하기 전에 READ(자동 실행)로 판정된 뒤 도구 안에서 연결해, 시퀀스를 진행하는
  문장, 두 문장 글, 방언의 토크나이저로만 보이는 `FOR UPDATE`·`DELETE`를 묻지 않고 실행했고(`NATIVE`·`ROLLBACK`), `runScript`는 그런 `DELETE`를
  WRITE로 한 번 물었다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: `runLibraryQuery`, `getActualPlan`, `runSql`·`runScript`의 연결하지 않은
  연결에서의 판정과 확인 수, 실행기를 지나는 모든 도구의 확인 흐름)
- 2026-12-13 읽기 판정이 다른 길의 읽기 전용 판단 `SQLReadOnlyCheck.hasWritingStatement`를 물음(앱 변경 337, `chromite/agent-read-sequence-advance`):
  위 "읽기 판정과 다른 길의 판단". 전에는 시퀀스를 진행하는 `SELECT`가 읽기라 SQL Server·Oracle의 읽기 전용 연결과 "단일 연결" 연결에서 읽기 도구가
  확인 없이 시퀀스를 진행했다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 모델이 쓴 SQL을 받는 읽기 도구 `runReadOnlySql`, `sampleRows`,
  `countRows`, `compareQueryResults`, `exportData`, `createView`·`previewDdl`, `getActualPlan`·`comparePlans`, `validateSql`, `runLibraryQuery`·
  `runMonitoringChecks`의 판정과 확인 수준)
- 2026-12-12 읽기 도구가 세션을 읽기·쓰기로 바꾸는 문장을 거절(앱 변경 332, `chromite/agent-read-tool-switch`): 분류기가 다른 경로와 같은 판단
  `SQLReadOnlyCheck.hasReadWriteSwitch`를 물음. 위 "읽기 도구의 읽기·쓰기 전환". 전에는 "단일 연결" PostgreSQL 연결에서 `SELECT set_config(…)`가 공유 세션을
  읽기·쓰기로 남겨 쿼리 창의 프로시저 호출이 썼다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 모델이 쓴 SQL을 받는 읽기 도구 `runReadOnlySql`,
  `sampleRows`, `countRows`, `compareQueryResults`, `exportData`, `createView`, `explainQuery`·`getActualPlan`·`comparePlans`, `validateSql`, `runLibraryQuery`·
  `runMonitoringChecks`, 그리고 `set_config` 문장의 `runSql`·`runScript` 확인 수준)
- 2026-12-10 SQLite에서 에이전트가 보낸 `COMMIT`·`ROLLBACK`(`runSql`, `runScript`) 뒤 트랜잭션을 다시 시작하고 끝을 글대로 기록하며, 공유 세션
  알림은 마지막 끝 뒤의 문장만 셈(앱 변경 315, `chromite/sqlite-transaction-end-by-statement`): 위 "공유 세션의 작업과 기록"의 "호출 안의 끝". 전에는
  공유 세션의 뒤 사용자 문장이 모르게 커밋됐고, 결과는 커밋한 `COMMIT` 뒤에도 `transactionOpen` true와 "not committed"였다. 측정은
  [transactions.md](transactions.md) "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 에이전트 SQL
  도구 문장의 끝(`Runner`)과 그 뒤 공유 세션 기록·상태 줄·`transactionOpen`, SQLite 연결에서 도구가 스스로 만든 문장 뒤의 `BEGIN`)
- 2026-12-10 "단일 연결 사용" 연결의 수동 커밋 세션에서 에이전트 호출이 실행한 문장을 기록에 알림(앱 변경 314, `chromite/agent-work-seen-without-probe`):
  위 "공유 세션의 작업과 기록". DB에 물을 수 없는 SQLite에서 에이전트의 UPDATE가 상태 줄에 보이지 않고 끊기·종료가 묻지 않아 잃었다. 측정은
  [transactions.md](transactions.md) "에이전트의 공유 세션 작업과 기록". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: "단일 연결 사용" 연결의
  에이전트 도구 결과의 `transactionOpen`, 쿼리 창 상태 줄, 닫기·끊기·종료 질문, 유휴 연결 닫기, `commitTransaction`·`rollbackTransaction`의 공유 세션 거절)
- 2026-12-08 PostgreSQL 중단된 트랜잭션에 `commitTransaction`·원자 호출이 커밋을 보내지 않음(앱 변경 287, `chromite/commit-says-what-happened`): 위
  "트랜잭션 안전". 측정은 [transactions.md](transactions.md) "기록과 서버가 다를 때"의 "287".
- 2026-12-08 "단일 연결 사용" 연결에서 다른 세션의 문장 뒤의 에이전트 호출·문장이 앱에서 기다리고, 기다리는 동안의 취소가 그것을 실행하지 않고
  끝냄(앱 변경 309, `chromite/cancel-waiting-statement`): 위 "실행 문맥". 측정은 [transactions.md](transactions.md) "기다리는 문장의 취소".
- 2026-12-07 "단일 연결 사용" 연결에서 다른 세션의 문장 뒤에서 기다리는 에이전트 문장·쿼리 창 문장에 취소를 보내지 않음(앱 변경 308,
  `chromite/agent-cancel-shared-session`): 위 "실행 문맥". 측정은 [transactions.md](transactions.md) "늦은 취소"의 "공유 세션의 에이전트 문장".
- 2026-12-07 에이전트 문장의 취소가 문맥의 취소 관문을 지남(앱 변경 303, `chromite/agent-sql-cancel-gate`): 위 "실행 문맥"의 "문장 취소".
  측정은 [transactions.md](transactions.md) "늦은 취소"의 "Chromite Agent 문장"(MariaDB 늦은 취소 6–7/17 → 0/17).
- 2026-12-04 26.1.0 도구 정리의 별칭을 지움(앱 변경 250, `chromite/agent-alias-removal`, 사용자 결정): `<alias>`·인수 `aliases`·`addedIn`과 그것을 읽고
  쓰던 코드, `getJobHistory`의 SQL Server 블록, `PermissionProbe`의 `msdb_jobs` 검사. 옛 ID는 "Unknown tool", 정책 옮기기는 `AIToolPolicy.MERGES_26_1`
  표로 남김. 위 "별칭"의 "26.2.0에서 지운 것". "시나리오 플레이북"·"구조"에 남아 있던 옛 ID를 지금 ID로(플레이북 자원은 26.1.0에 이미 바뀜).
  회귀 테스트는 실행하지 않았다.
- 2026-11-17 분류기가 문장 접두어를 뺀 본문을 봄(앱 변경 #139 작업 6a): 접두어가 있는 SELECT는 읽기, 접두어가 있는 쓰기는 같은 문장과 같은 분류. 위 "문장 접두어".
- 2026-11-16 `getConnectionInfo`의 `host`·`port`를 `address` 한 칸으로(앱 변경 #135, `chromite/oracle-tns-localhost`): 모델 공급자의
  `getConnectionAddress`, 화면·Properties 창과 같은 글. Oracle TNS 연결은 네트워크 별칭이고 저장된 호스트는 예전 연결 대화상자가 넣은 자리 값
  `localhost`일 수 있다. 도구 번들의 `ext.oracle` 의존은 없다. [swing-conn-advanced.md](swing-conn-advanced.md) "Oracle TNS 연결".
- 2026-11-15 도구 정리(앱 변경 #64 나머지, `chromite/agent-tool-cleanup`): 합치기(`describeTable`, `testConnection`, `runReadOnlySql`, `changeSchema`,
  `backupDatabase`·`restoreDatabase`, `getTopQueries`, SQL Server 작업 기록은 `getAgentJobHistory`), 이름 바꾸기 5개, 인수 통일, `dropIndex` DANGEROUS, `formatSql` 지움.
  옛 ID·인수는 `plugin.xml`의 별칭으로 26.2.0까지, 정책 옮기기와 DANGEROUS가 아닌 도구의 규칙이 위험한 호출을 자동으로 만들지 않는 규칙, 감사 기록의
  `operation`·`calledAs`, 호출별 쓰는 대상(`AIToolWritesClassifier`), MCP 힌트는 가장 높은 분류. 도구 87개(채팅 88), 묶음 최소 13·핵심 43·전체 87. 위 "도구 정리".
  회귀 테스트는 실행하지 않았다.
- 2026-11-13 #94 검토 후속: 공유 세션에서 대소문자만 다른 DB 이름은 격리 경로와 같은 찾기로 세션의 DB가 될 때만 통과(MySQL `lower_case_table_names=0`에서 확인).
  위 "공유 세션의 DB·스키마". 회귀 테스트는 실행하지 않았다.
- 2026-11-13 앱 변경 #94(`chromite/picker-and-agent-shared`): "단일 연결" 연결의 공유 세션에서 DB·스키마를 바꿔야 하는 호출을 한 규칙(`AgentSql.run`)으로 거절,
  `setCurrentDatabase`는 저장하지 않음, `getCurrentDatabase`에 `sharedSession`·`note`. 위 "공유 세션의 DB·스키마". 도구 설명은 그대로. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #93 검토 뒤 고침: `SHOW CREATE …`·`SHOW CHARACTER SET`·힌트의 USE 허용, SQL Server 끝의 `OPTION (…)`을 떼고 해석, 업서트는 한 문장·WRITE,
  계획 도구의 끝 `;`(MERGE). 위 "읽기 판정의 토큰 검사"의 "검토 뒤 고침". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #93(`chromite/agent-tools-r2`): 읽기 판정에 쿼리 창 토크나이저로 한 독립 검사를 더함(T-SQL `SELECT 1 DELETE … COMMIT`), 계획 도구와
  `validateSql`은 한 문장에 속할 수 없는 단어를 거절, `runSql`·`runScript` 위험 판정은 모든 문장 중 가장 위험한 것. 위 "읽기 판정의 토큰 검사".
  도구 설명은 그대로. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #88(`chromite/agent-tools-r2`): `runScript`가 쿼리 창과 같은 단위(SQL Server `GO` 배치는 한 번에, `GO n`은 n번)로 실행하고
  쿼리 창의 명령(`DELIMITER` 등)은 서버로 보내지 않음. 위 "runScript의 실행 단위". 도구 설명은 그대로. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #87(`chromite/agent-tools-r2`): `runSql`·`runLibraryQuery`가 끝의 `;`를 쿼리 창의 파서 판단대로 남김(Oracle PL/SQL 블록·본문,
  SQL Server MERGE). 위 "문장 끝의 구분자". 도구 설명은 그대로. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #92(`chromite/agent-tools-r2`): 공유 세션에 열린 트랜잭션이 있을 때 `commitTransaction`·`rollbackTransaction`이 SUCCESS 대신
  "아무것도 커밋(롤백)하지 않았다, 사용자가 쿼리 창에서 끝낸다"는 오류. 위 "공유 세션의 commitTransaction·rollbackTransaction". 도구 설명은 그대로.
  회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #91(`chromite/agent-tools-r2`): "단일 연결" 연결의 공유 세션에서 롤백에 기대는 호출(읽기가 아닌 문장의 실제 계획, Oracle
  EXPLAIN PLAN)을 거절, 문장이 여럿인 글은 공유 세션에서 서버 검사(`validateSql`)를 하지 않음, 분류기가 문장이 여럿인 글을 읽기로 보지 않음.
  위 "공유 세션에서 롤백에 기대는 호출". 도구 설명은 그대로. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #83 검토 뒤 고침: "단일 연결" 연결의 공유 세션에 남은 트랜잭션을 DB에 물어 결과(`transactionOpen`, 안내)와 쿼리 창 상태 줄에 보임,
  오류 결과가 1 MB를 넘으면 큰 멤버만 줄임. 위 "배치의 부분 실패". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #83(`chromite/agent-runsql-batch`): SQL 도구가 배치 중간 오류에서 결과 읽기를 멈추지 않고, 오류 결과에 모든 결과·행 수·오류와
  오류 뒤 실행 여부, 호출 뒤 트랜잭션 상태를 담음. `runScript`는 실패한 문장이 있으면 오류. 위 "배치의 부분 실패". 도구 설명은 그대로. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 제공자 설정 안내의 글자 단추를 톱니 아이콘 단추로, 글 오른쪽 첫 줄 가운데에(사용자 결정, 앱 변경 #72, `chromite/visual-recheck-fixes`).
  위 "채팅 도구 창"의 "제공자 설정 안내". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 화면 재점검(앱 변경 #71 g, `chromite/visual-recheck-fixes`): `alwaysConfirmed` 속성, 권한 정책 표의 "늘 확인", 위 "설정과 판정 순서"의 "늘 확인하는 도구".
  확인: 표에서 commitTransaction "쓰기 / 상속 / 늘 확인", rollbackTransaction "읽기 / 상속 / 늘 확인"(한국어·영어). 회귀 테스트는 실행하지 않았다.
- 2026-11-12 화면 재점검(앱 변경 #71 f, `chromite/visual-recheck-fixes`): 제공자 설정 안내의 글이 패널 폭을 씀(단추 자리는 #72에서 톱니 아이콘으로), 두 안내를 `WrappingNote`로.
  위 "채팅 도구 창". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 앱 변경 #64 도구 묶음(`chromite/agent-tool-sets`): 최소 13·핵심 44·전체 101 묶음(`plugin.xml` `toolSet`, 최소는 `shortDescription`),
  메타 도구 `findTools`와 대화별 찾은 도구, 제공자별 "채팅 도구 묶음"·Ollama/vLLM 컨텍스트 크기 설정, "도구를 모두 보냄" 지움(전체로 옮김), 보내기 전 크기
  확인, 도구 없음 방식과 채팅 창 안내, vLLM Test가 `max_model_len`으로 컨텍스트 크기를 채움. 위 "도구 묶음".

- 2026-11-12 앱 변경 #53(`chromite/tabs-toolbar`): 주 도구 막대의 Chromite Agent 단추를 단추 묶음의 마지막(Find 뒤)으로. 위 창 배치 설명을 고침.
- 2026-11-12 앱 변경 #61(`chromite/agent-tool-review`): 도구 선택 정적 점검. 헷갈리는 묶음 15개, 도구 설명 99개와 인수 설명 14개를 "하는 일·언제·대신 쓸 도구"
  모양으로 고침, `part`·`mode`에 `validValues`, 이름 바꾸기·합치기·빼기 제안(사용자 결정), 요청 크기 줄이기 제안(권함: 핵심 묶음 + 도구 찾기),
  평가 세트 [agent-tool-eval.md](agent-tool-eval.md). 도구 ID·인수 이름·분류·도구 수(101)는 그대로. 위 "도구 선택 점검".
- 2026-11-11 앱 변경 #34·#35(`chromite/agent-providers`): vLLM·Google Gemini 제공자. OpenAI 호환 Chat Completions 엔진(스트리밍, 도구 호출,
  thought signature 돌려보내기), 도구 호출을 못 하는 vLLM 서버의 안내(채팅 오류와 Test), 모델 선택·Providers 탭·키 저장. 위 "Chat Completions 엔진".

- 2026-11-09 에이전트 문맥의 열린 트랜잭션 확인을 쿼리 창과 같은 방언 질의로(`chromite/txn-real-state`, [idle-transactions.md](idle-transactions.md) "트랜잭션 상태"):
  SELECT만 한 트랜잭션(SQL Server 암시적, MySQL `INNODB_TRX` 행)을 열림으로 보던 것과 자동 커밋 문맥의 `BEGIN TRAN`을 놓치던 것을 고침, 자동 커밋 트랜잭션은
  `COMMIT`/`ROLLBACK` 문장으로 끝냄, `getTransactionStatus`에 `otherUnverifiedTransactions`. 위 "트랜잭션 안전".
- 2026-11-08 앱 변경 #6·#12(`chromite/ui-layout`): Agent 창이 기본 배치에서 보이고 오른쪽 열 아래(Query Library 아래), 주 도구 막대 단추는 오른쪽 끝에 아이콘 + 글자.
  시작할 때부터 보이는 Agent 창에서 공급자 미설정 안내가 안 보이던 문제: `showChat`이 모델 선택을 채운 뒤 안내를 다시 정함. 위 "채팅 도구 창".
- 2026-11-08 Chromite Agent 창의 설정 단추 두 개가 Options를 Chromite Agent 페이지(Providers)로 엶, Providers 양식 폭(app round 1 #13·#8,
  위 "설정 열기").
- 2026-11-08 앱 변경 #14·#15·#16과 후속 39(`chromite/agent-panel-2`): 제공자를 함께 고르는 모델 선택 하나를 보내기 줄 왼쪽에(위쪽 제공자·모델 줄 지움), 맨 위 대화
  콤보를 지우고 대화 기록 팝업(거르기, 이동, 삭제), 편집기 도구 `listQueryWindows`·`getQueryWindowText`·`editQueryWindow`(확인 미리 보기 종류 `TEXT_CHANGE`),
  OpenAI temperature를 명시적으로 정했을 때만, 채팅 상태 줄에 차례의 토큰 사용량, 404 오류 글에 "not found". evening #27의 Agent 부분 2개는 이미 고쳐져 있어 확인만
  했다(`chromite/followups-3`). 위 "채팅 도구 창", "편집기 도구", "엔진", "실제 API 확인".
- 2026-11-08 실제 Anthropic API 확인(`chromite/agent-real-api-test`): Anthropic 요청에 temperature를 명시적으로 정했을 때만 넣음. 위 "실제 API 확인".
- 2026-11-08 AI 엔진을 닫으면 받는 중인 응답을 끝냄: 채팅의 중지가 답이 끝날 때까지 기다리던 것. 위 "실제 API 확인" 2.
- 2026-11-08 감사 기록에 트랜잭션 질문의 Commit/Roll back 답(`transactionsBeforeCall`)을 남김. 위 "감사 기록", "실제 API 확인" 3.
- 2026-11-08 확인 대화상자의 미리 보기 제목을 "실행할 내용"(What will run)으로(명령줄 미리 보기도 있음), `backupDatabase`가 SQL Server가 아닌 연결을
  확인 전에 거절(evening #27 2·3부, `chromite/followups-3`). 위 "위험과 남은 일".
- 2026-11-08 `dumpDatabase`·`restoreDump`의 로컬 클라이언트 안내가 연결 편집기의 로컬 클라이언트 칸도 가리킴([swing-database-tasks.md](swing-database-tasks.md)).
- 2026-11-08 `getActualPlan`(Oracle)의 첫 키워드 찾기: 앞 공백·`--` 주석·블록 주석은 반복문(`PlanTools.skipLeadingComments`)으로 건너뛰고 정규식은 그 자리의
  키워드만 본다. 주석 본문 패턴의 그룹이 글자마다 반복되어 약 2,000자 넘는 머리 주석에서 `StackOverflowError`가 났다(ReDoS 수정 뒤 남은 문제).
  동작은 같다(옛 정규식과 무작위 입력 30만 개 비교). 회귀 테스트 `PlanToolsOracleHintTest`(10만 자 주석·공백, ReDoS 입력 3만 번),
  [regression-tests.md](regression-tests.md).
- 2026-11-08 1b단계에서 미룬 PostgreSQL·MySQL/MariaDB 백업·복원 도구 `dumpDatabase`(W, 파일)·`restoreDump`(D): 로컬 클라이언트 도구(`tasks.native`)를
  Swing 대화상자와 같은 경로(`model.admin` `NativeBackupRestore`)로 실행, 연결의 로컬 클라이언트 설정만 씀, 덮어쓰지 않음, 취소 시 만든 파일 지움.
  도구 진행 알림(`AIToolCallContext.reportProgress`, `AIToolExecutor.execute`의 진행 수신자, `AIAgentChat.Entry.getProgress`, `Listener.toolProgress`, 도구 카드
  "실행 중: …"). `AdminTools`의 SQL Server 전용 오류가 새 도구를 알려 줌. 위 "PostgreSQL·MySQL 백업·복원 도구", "1b단계 (미룬 것)".
- 2026-11-08 1b단계 도구: SQL Server Agent 작업 도구 6개(`AgentJobTools`, `ext.mssql` 에이전트 모델), Oracle 실제 계획·교착 상태(경고 로그 + 추적
  파일 그래프)·루틴 문장 통계·누락·미사용 인덱스(팩 뷰 없음, 권한 부족 시 필요한 GRANT), Query Store 도구 3개(꺼져 있으면 문장으로 알림), `whatIfIndex`
  (hypopg 있을 때만, 없으면 이유), `probePermissions` 검사 추가, Oracle 시간대 시각 JSON 수정, Oracle 계획 해석을 `PlanParser.parseOracle`로, 플레이북 3개에
  새 도구. 위 "1b단계 도구", "1b단계 (미룬 것)".
- 2026-11-08 요청 크기(후속 과제 #76): 채팅 요청에 연결의 DB 종류와 정책에 맞는 도구만 보내기(`AgentTool.supports`, `AIAgentToolSelection`, "도구를 모두
  보냄" 설정), 기록 크기 예산(`AIAgentChat.toModelMessages`), 빠진 것을 시스템 프롬프트로 알림. 위 "요청 크기".
- 2026-11-08 도구 뒤 글이 첫 조각에서 멈추던 문제: 채팅 창이 다시 그릴 글 항목을 모음으로 둠(위 "글 조각 그리기").
- 2026-11-08 에이전트의 열린 트랜잭션 안 호출은 PostgreSQL 통계 스냅숏을 먼저 비움(위 "실행 문맥", [swing-admin-tools.md](swing-admin-tools.md) "모니터링 연결의 커밋 방식").
- 2026-11-07 쿼리 창마다 별도 연결: 새 대화·"이 쿼리에 대해 묻기"의 현재 데이터베이스를 쿼리 창의 실행 문맥에서 읽음(`AiAssistantPanel.getCurrentDatabase(SqlEditorPanel)`).
- 2026-11-07 모델 번들(`model.ai.tools`)의 남은 옛 이름을 Chromite Agent로: 제공자 미설정 오류의 경로 "Options > Chromite Agent > Providers"
  (`AIAgentProviders`), 요청 한도 오류 "Chromite Agent made … requests in one turn …"(`AIAgentChatRunner`, 둘 다 영어 고정 글이라 영어만),
  채팅 시스템 프롬프트 첫 줄 "You are Chromite Agent, the database agent inside Chromite, …", 격리 문맥 이름 `AgentSql.CONTEXT_NAME`
  "Chromite AI agent" → "Chromite Agent"(위 "실행 문맥"에 DBA가 거르는 법). 위 "명칭"을 이에 맞춰 고치고 "위험과 남은 일"의 해당 항목을 지움.
- 2026-11-07 기능의 공식 이름을 Chromite Agent로 정함(사용자 결정, 위 "명칭"). Swing 화면 문구(`AiMessages`, `UpdateMessages`의 `exit_txn_agent_item`,
  영어·한국어), 개인정보 페이지의 절 이름과 본문, 이 문서의 현재 설명(제목, "2단계 구현")을 바꿈. "2단계" 확인 표와 변경 이력의 옛 이름은 그때의 기록이라 그대로 둠.
- 2026-11-07 전역 비밀 컨트롤러·연결 비밀번호 이전([credential-storage.md](credential-storage.md))에 맞춰 "API 키 저장"과 "위험과 남은 일"에 후속 안내를 더함(AI 키 동작은 그대로).
- 2026-11-07 AI 키를 OS 보안 저장소로: `AIUtils`의 AI 비밀을 Eclipse secure storage + OS 제공자에 저장하고 0.1.0의 평문 값을 옮김, 저장소 실패 시 평문 대체 없이
  설정 화면에 안내(`ai_options_save_failed_secure_storage`), `AIAgentProviders.save`가 비밀을 먼저 저장, `SecurePreferencesSecretController`가 제공자의 unchecked
  예외를 `DBSecurityException`으로. 2단계 확인 표의 "작업 공간 전체 검색 0건" 정정. 위 "API 키 저장".
- 2026-11-07 후속 과제 #77: 트랜잭션 질문의 Commit/Roll back 답을 결과(`transactionsBeforeCall`)와 채팅 카드에 남김.
  확인: PostgreSQL 수동 커밋 연결, 가짜 Messages API로 scenario-tx(INSERT → commitTransaction)에 롤백 → 카드 "열린 트랜잭션 1개 롤백 → 완료, …"
  (영어 "Rolled back 1 open transaction(s) → Done, …", 한국어 라이트·다크), 모델에 간 결과에 `"action":"ROLLED_BACK"`, 테이블에 행 없음(psql).
- 2026-11-07 후속 과제 #78: 앱 종료 질문(`ExitTransactionCheck`)이 에이전트 격리 문맥의 트랜잭션도 찾음([auto-update.md](auto-update.md) "끝낼 때 트랜잭션").
- 2026-11-07 2단계 구현과 확인: AI Assistant 도구 창(대화, 제공자·모델·연결·데이터베이스, 스트리밍 Markdown, 도구 카드, 중지, 플레이북, Ask AI), 확인 대화상자
  (Allow/Deny, Commit/Roll back/Cancel, WRITE "항상 허용"), 편집기 연결, Options > AI Assistant(Providers, Tool Policy, MCP Server, Audit Log), Query Library 기준값 편집.
  모델 쪽 `model.ai.tools.chat` 패키지, `AIToolPolicy.resolve(Settings, …)`·`setSettings`. 위 "2단계 구현", "위험과 남은 일".
- 2026-11-07 구현과 확인: 도구 89개(카탈로그 86 + 기존 3), 진단 SQL 29개, MCP 서버, Anthropic 엔진. 에이전트 문맥 풀, `rollbackTransaction`을 READ로
  (운영 연결에서도 막히지 않고 늘 확인), 위 "확인"과 "위험과 남은 일".
- 2026-11-07 사용자 규칙 "트랜잭션 안전" 반영: `AIToolTransactionGuard`, 확인 답 Commit/Roll back/Cancel, 수동 커밋 연결에서 트랜잭션을 열어 두는 쓰기,
  `getTransactionStatus`·`commitTransaction`·`rollbackTransaction` 도구.
- 2026-11-07 문서 작성(1단계 계약): 구조, 도구 카탈로그, 권한 정책, MCP 서버, 보안, 엔진, 플레이북 6개, Query Library 기준값, 2단계 인터페이스, 1b단계.
