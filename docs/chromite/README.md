# Chromite 설계 문서

Chromite는 DBeaver Community를 포크해 Apache License 2.0에 따라 재구성한 데이터베이스 워크벤치다.
이 폴더에는 upstream(DBeaver)과 달라진 부분의 설계와 변경 이력을 기능 단위로 정리한다.
upstream의 전체 구조는 [AGENTS.md](../../AGENTS.md)와 [AGENTS-Architecture.md](../../AGENTS-Architecture.md)를 본다.

## 작성 규칙

- 기능이나 모듈 하나에 문서 하나를 둔다.
- 각 문서에는 목적, 구조, 설계 결정과 이유, upstream 대비 변경점, 변경 이력을 적는다.
- 코드를 바꾸면 같은 커밋에서 관련 문서도 갱신한다.
- 저장소가 공개라서 이 PC의 폴더 경로, 개인 이름, 서명 인증서의 팀 ID, 계정·저장소의 숫자 ID(OIDC subject 포함), 키 지문, 시험 환경의 내부 주소는 적지 않는다. 개발자 명령의 도구 폴더는 `<JDK 폴더>`처럼, 그 밖의 값은 `<저장소 ID>`처럼 자리 표시로 쓰고 처음 나오는 곳에 뜻을 적는다.
- 작업 규칙 전체는 [CLAUDE.md](../../CLAUDE.md)의 "작업 원칙"을 따른다.

## 문서 목록

| 문서 | 내용 |
|---|---|
| [product-direction.md](product-direction.md) | 제품 정의, 주요 결정 사항, 진행 단계, 미결정 사항 (먼저 읽을 문서) |
| [roadmap-post-1.0.md](roadmap-post-1.0.md) | 첫 사용자 배포 판(26.1.0) 이후 로드맵: 안전(영향 행 미리 보기, 되돌리기 스크립트, 운영 DB 보호, 작업 기록), 편의, Chromite Agent, 관리, 조직 배포 16개 기능과 권장 순서 |
| [branding.md](branding.md) | 제품명, 아이콘, 스플래시, About 화면, 라이선스 고지 등 Chromite 브랜딩 |
| [commercial-upsell.md](commercial-upsell.md) | DBeaver 상용판 홍보 기능과 문구 제거, 다른 판을 가리키는 문구의 일반화 |
| [cdata-removal.md](cdata-removal.md) | CData 연동 제거 이유, 제거한 항목, 기존 CData 연결의 동작 |
| [datadam-removal.md](datadam-removal.md) | DataDam(DBeaver Corp 상용 클라우드 서비스: 팀 공유·동기화, 팀 AI, 사설망 연결) 제거: 결정과 이유, 지운 번들·`deps/datadam-api`·빌드 연결, 확인한 참조, 출하 번들에서 지운 DataDam 전용 공통 코드(동기화 틀, 설치 ID) |
| [telemetry.md](telemetry.md) | 사용 통계(텔레메트리) 제거, DBeaver 소유 서버로 나가는 요청 현황 |
| [ai.md](ai.md) | AI 제공자별 모델 목록과 모델 정보의 출처, dbeaver.com 모델 카탈로그 제거, 구독·API 키 연결 계획 |
| [ai-agent.md](ai-agent.md) | Chromite Agent(에이전트 기능의 공식 이름): DBA 도구 카탈로그, 연결·도구별 권한 정책과 감사 기록, 로컬 MCP 서버, Anthropic·OpenAI·Google Gemini·GitHub Copilot·Ollama·vLLM 엔진, 시나리오 플레이북(1단계), Chromite Agent 채팅 창·확인 대화상자·설정·기준값 편집(2단계) |
| [copilot-provider.md](copilot-provider.md) | GitHub Copilot 제공자(Copilot SDK): 실행 파일을 처음 쓸 때 내려받기, 자식 프로세스, 도구는 설명만 넘기고 Chromite가 실행, 토큰과 로그인 |
| [performance-report.md](performance-report.md) | 성능 보고: Activity Monitor의 Performance 탭(막힌 세션, 느린 쿼리, 제안·중복·안 쓰는 인덱스, 전체 읽기), DB별 원천과 권한, "확인하지 못함"의 이유 |
| [index-advice.md](index-advice.md) | 필요 없는 인덱스 찾기: 안 쓰임·필요 없음·겹침의 규칙, DB별 카탈로그 읽기, `getUnusedIndexes` |
| [agent-tool-eval.md](agent-tool-eval.md) | Chromite Agent 도구 선택 평가 세트: 대표 질문 60개(한국어·영어)와 질문별 허용·틀린 첫 도구, 재는 방법, 도구 101개 목록 |
| [swing-frontend.md](swing-frontend.md) | Swing 프런트엔드 구조, 재사용 분석, MVP 범위, 쿼리 실행(F5) 사양, 쿼리 실행 계층(SWT 없는 실행 API), A–G단계 구현 현황(D단계: 범용 연결 화면, 연결 명령, G단계: 결과 편집·저장) |
| [swing-registered-servers.md](swing-registered-servers.md) | Swing Registered Servers 창(서버 그룹·서버 트리, 연결 폴더 재사용), 연 서버만 보이는 Object Explorer |
| [swing-admin-tools.md](swing-admin-tools.md) | Swing 관리 도구: Activity Monitor(세션 목록·끝내기, 잠금 대기, 공간 사용량, 서버 로그, 유지 관리, 복제 상태, 성능), Find Objects(이름으로 객체 찾기), 서버 대시보드를 미룬 이유 |
| [swing-data-search.md](swing-data-search.md) | Swing 데이터 검색(Search Data…): 스키마나 고른 테이블의 행에서 값 찾기, 매개 변수 쿼리, 테이블당 행 수 제한·취소, 자기 자동 커밋 컨텍스트, 열별 결과와 쿼리 창에서 행 열기 |
| [swing-dashboard.md](swing-dashboard.md) | Swing 서버 대시보드(Activity Monitor 개요 탭): 연결별 실시간 차트(세션, 초당 트랜잭션·요청, CPU, I/O, 잠금·대기, 캐시 적중률), 갱신 로직의 모델 번들 이전, Java2D 차트를 고른 이유 |
| [swing-data-transfer.md](swing-data-transfer.md) | Swing 데이터 가져오기·내보내기 마법사(Export Data: 테이블·뷰·결과 표 → 모든 스트림 형식, Import Data: CSV → 기존 테이블, Copy Tables: 다른 연결·DB로 테이블 복사), 모델 실행 경로와 SWT 대비 변경점 |
| [swing-backup-restore.md](swing-backup-restore.md) | Swing 데이터베이스 백업·복원(Tasks ▸ Back Up… / Restore…): SQL Server T-SQL 대화상자(진행 메시지, 복원 계획, 파일 위치), PostgreSQL·MySQL 로컬 클라이언트 도구 |
| [swing-database-tasks.md](swing-database-tasks.md) | Swing 저장된 작업(Database Tasks 보기: 목록·실행·편집·삭제·마지막 결과와 로그, 작업으로 저장), 데이터 전송 작업(내보내기·가져오기·테이블 복사 저장·편집, SWT 작업 포함), SQL 스크립트 작업(여러 스크립트 순서대로, 연결마다 정한 DB·스키마의 자기 세션에서, 묻지 않고 커밋·롤백하지 않음), 네이티브 클라이언트로 스크립트 실행(psql, mysql, sqlplus: 별도 세션, 실행 전 명령줄 확인, SQL*Plus 암호를 표준 입력으로), 저장된 네이티브 작업의 명령줄 승인, 연결 편집기의 로컬 클라이언트 |
| [swing-result-viewer.md](swing-result-viewer.md) | Swing 결과 뷰어: 값 패널(JSON·XML·이미지·16진수), 정렬·필터, 다음 페이지, 레코드 보기, 복사 형식, 선택 집계 |
| [swing-grid-editing.md](swing-grid-editing.md) | Swing 결과 그리드 편집: 저장하고 커밋(수동 커밋, `BEGIN`으로 연 트랜잭션), 변경 미리 보기, 자식 행과 함께 지우기(연쇄 삭제), 행 복제·위아래 값 복사·기본값·셀 되돌리기·실행 취소, 붙여넣기·특수 붙여넣기, 고급 복사·JSON/XML/HTML/INSERT 복사, 불리언·ENUM·날짜 편집기, LOB 값 패널 편집·파일 불러오기/저장, JSON·XML 편집기 |
| [swing-value-editors.md](swing-value-editors.md) | Swing 결과 값 편집기 나머지: 참조 값 고르기(외래 키, 검색), MySQL/MariaDB SET 고르기, 배열·구조체·hstore 편집, OBJECT 열(PostgreSQL uuid·inet 등) 글자 편집, 비트 문자열, 16진수 편집, 외부 편집기(저장하면 셀에 넣음), UUID 만들기 |
| [swing-result-generate-sql.md](swing-result-generate-sql.md) | Swing 결과에서 SQL 만들기: 결과 표 "SQL 생성"(고른 행의 SELECT·INSERT·UPDATE·DELETE, MERGE, 중복 키 INSERT, 결과를 담을 CREATE TABLE), 실행하지 않고 복사·쿼리 창에서 열기 |
| [swing-grid-navigation.md](swing-grid-navigation.md) | Swing 결과 탐색: 외래 키 따라가기(Ctrl+B, 참조·참조하는 테이블)와 뒤로·앞으로, 참조 패널, 집계 패널, 가상 고유 키·가상 외래 키, 열 숨기기·순서·빈 열, 행·열로 가기, 확대·축소, 결과 안 찾기, 텍스트 보기, 전체 행 수, 오류 위치로 가기 |
| [swing-saved-filters-virtual-columns.md](swing-saved-filters-virtual-columns.md) | Swing 결과의 저장한 필터(열 필터와 정렬을 이름으로 저장·적용, 테이블별 최근 필터)와 가상(계산) 열(JEXL 식, 쿼리 결과에도 붙음, 고칠 수 없음, 표 안 정렬), 연결의 가상 모델에 저장 |
| [swing-result-charts-spatial.md](swing-result-charts-spatial.md) | Swing 결과 차트·공간 보기: 선·막대·원형 차트(축·값 열·행 고르기, PNG 저장, Java2D), 기하 값 그리기(DBGeometry, SQL Server geometry/geography 바이트 해석, 밑그림 없음) |
| [swing-sql-exec-safety.md](swing-sql-exec-safety.md) | Swing 쿼리 실행 안전 확인: WHERE 없는 UPDATE/DELETE·DROP 확인(한 번에 목록, `GO` 배치 재분할), 연결의 스크립트 실행 제한, `@ai`가 만든 SQL을 보여 주는 실행 확인(`UIServiceSQL`), 읽기 전용 연결의 변경 문 거절, 읽기 전용 연결의 작업 거절(네이티브 도구·복원·유지 관리), 시작 쿼리의 읽기 전용 거절, UPDATE·DELETE 실행 전 바뀔 행 미리 보기, 읽기만 하는 글의 증명(운영 연결의 실행 확인) |
| [undo-script.md](undo-script.md) | 되돌리기 스크립트: UPDATE·DELETE 직전에 바뀔 행의 원래 값을 저장, 만들지 않는 경우, 저장 폴더와 개인 정보, 모두 실행 |
| [production-protection.md](production-protection.md) | 운영 DB 보호: 연결 유형의 쓰기 전에 연결 이름 입력, 쓰기 허용 시간, 새 연결을 읽기 전용으로. 무엇이 쓰기인가, 쓰는 길의 표, 막지 못하는 것 |
| [company-policy.md](company-policy.md) | 회사 정책 파일(`policy.json`): 자리, 예와 키 표, 연결 유형의 보호 옵션과 연결 규칙(강제된 유형과 읽기 전용), Chromite Agent와 MCP 서버의 제한(제공자, 주소, 도구 권한의 상한), 회사가 주는 연결, 업데이트가 오는 폴더, 쓸 수 없는 파일, 피해 가는 길과 막는 것 |
| [callable-out-parameters.md](callable-out-parameters.md) | 호출문의 OUT 매개 변수 자리: 드라이버 매개 변수 메타데이터가 선언된 매개 변수를 설명할 때(MariaDB, SQL Server) `{ CALL p(5, ?) }`의 OUT을 인수 위치의 `?` 자리로 등록하고 읽기 |
| [sql-batch-errors.md](sql-batch-errors.md) | 배치의 문장 오류: SQL Server `GO` 배치·프로시저·SQL 스크립트 작업에서 뒤 문장 오류를 경고가 아니라 쿼리 오류로(줄 번호와 함께 모두, 실행은 실패), 오류 뒤에 실행된 문장의 결과 읽기, 드라이버 오류 사슬의 미리 읽기 피하기, 연결 새로 고침 뒤에도 엔진의 데이터 원본 정보 유지 |
| [sql-batch-reread.md](sql-batch-reread.md) | 배치 결과 다시 읽기: `GO` 배치·선택한 여러 문장의 결과를 필터·정렬·다음 행·행 수·값 목록·저장 뒤 새로 고침·Export Data로 다시 읽으면 그 결과를 만든 SELECT만 실행, 문장을 정할 수 없으면 다시 읽기를 끄고 이유를 보임 |
| [swing-sql-terminal.md](swing-sql-terminal.md) | Swing SQL 터미널(Query > SQL Terminal, Ctrl+T): 쿼리 창마다 켜는 Terminal 탭에 문장·글자 표·메시지를 명령줄처럼 쌓음, 결과 표는 그대로 |
| [swing-query-commands.md](swing-query-commands.md) | Swing 쿼리 창 문장 명령(현재 문장 Ctrl+Enter, 커서부터 Alt+P, 행 수, 식, 이전·다음 문장, 현재 문장 복사), 창 단위 `@set` 변수와 Variables 대화상자, `@include`·MySQL `SOURCE`(상대 경로, 중첩, 고리 거절, 위험한 문 확인), DDL 뒤 탐색기 갱신 |
| [swing-scripts-explorer.md](swing-scripts-explorer.md) | Swing Scripts 도구 창(View > Scripts, Ctrl+Alt+L): 활성 프로젝트 Scripts 폴더 트리, 열기·새 폴더·이름 바꾸기·삭제(휴지통, 취소가 기본), 스크립트와 연결 묶기(SWT와 같은 자원 속성), 묶은 연결로 열기, Object Explorer의 연결별 Recent Scripts |
| [swing-query-window-recovery.md](swing-query-window-recovery.md) | Swing 쿼리 창 자동 저장과 다시 시작할 때 복원: 10초마다·닫을 때 작업 공간 복원 파일에 저장(저장하지 않은 글 포함), 시작할 때 한 번 "쿼리 창 N개를 복원할까요?"(Restore 기본), 연결하지 않고 열고 첫 실행 때 예전 DB/스키마 적용, 창의 실행 기준(프로시저 실행·수정 등 창의 자기 세션 자리)도 복원, 아무것도 다시 실행하지 않음 |
| [oracle-sqlplus-commands.md](oracle-sqlplus-commands.md) | Oracle 쿼리 창의 SQL*Plus 명령: `SET SERVEROUTPUT`(창 세션만, 설정 그대로), `SET DEFINE OFF`(매개변수 묻지 않음), 화면 `SET`·`SPOOL` 무시 안내, `PROMPT`, `EXEC`(익명 블록), `/` 줄, Altibase·Tibero 확인 |
| [swing-server-output.md](swing-server-output.md) | Swing 쿼리 창의 서버 출력: Oracle·CUBRID `DBMS_OUTPUT`, Altibase `PRINT`를 문장마다 읽어(버퍼를 비움) Server Output 탭에 씀(2026-11-12까지 Messages 탭), 경고 중 PRINT·NOTICE를 출력으로 가름, PRINT·NOTICE 중복 방지, Altibase 기본값 초기화 |
| [swing-sql-editor-plus.md](swing-sql-editor-plus.md) | Swing SQL 편집기 확장: 실행 계획(예상·실제, SQL Server 계획기, 그래픽·트리·원본 세 보기, Oracle 적응 계획, 실제 계획 토글 점검), 쿼리 기록, SQL 서식·편집 명령, 템플릿, 매개변수 대화상자 |
| [idle-transactions.md](idle-transactions.md) | 트랜잭션 상태(DB에 묻는 DB별 질의, 실제로 쥐고 있을 때만 열림, 확인할 수 없음, DB별 경우표), 열린 트랜잭션 표시(쿼리 창 상태 줄, 커밋·롤백 메뉴)와 유휴 트랜잭션 처리(마지막 문장 기준 유휴, 알림·열어 두기, 연결에서 켰을 때만 자동 롤백), 업스트림 유휴 롤백 경로 교체, 연결 끊기 전 열린 트랜잭션 질문, 유휴 연결 닫기(기본 꺼짐, 연결별 마지막 사용 기준, 열린 트랜잭션이면 닫지 않음), 모델 알림 표시 |
| [server-alerts.md](server-alerts.md) | 서버 알림(연결 유형 옵션, 기본 꺼짐): 연결된 서버의 차단된 세션(15초마다)과 다른 세션의 오래 열린 트랜잭션, 세션 수 한도(1분마다), 디스크 공간(5분마다)을 알림 세션 하나로 확인해 알리고 잠금 탭, 막고 있는 쿼리 창, 프로세스 탭, 공간 사용량 탭으로 이끔. 언제 알리고 언제 끝나는지, 세션을 잃었을 때와 느린 서버, DB별 필요한 권한 |
| [swing-notifications.md](swing-notifications.md) | Swing 알림(메인 창 오른쪽 아래 알림 창, 정보·경고·오류, 닫을 때까지 남는 알림)과 Tools > Options > Notifications: 정보 알림만 끄기(경고·오류는 늘 보임), 닫힘 시간, 작업이 끝나면 시스템 소리(기본 끔) |
| [transactions.md](transactions.md) | 트랜잭션 명령과 화면: Query 메뉴·SQL Editor 도구 막대·단축키(SWT와 같음)의 Commit / Roll Back(상태 줄과 같은 커밋 경로), 트랜잭션 로그(현재 트랜잭션의 문장), Tools > Open Transactions…(모든 연결의 열린 트랜잭션, 거기서 커밋·롤백), 쿼리 창마다 별도 연결(창마다 세션, 닫기·연결 바꾸기 전 트랜잭션 질문, 설정), 한 연결을 함께 쓸 때 다른 세션이 결과를 읽는 동안의 문장과 취소 |
| [swing-query-manager.md](swing-query-manager.md) | Swing Query Manager 도구 창(View > Query Manager): 쿼리 관리자가 기록한 모든 실행(내부·메타데이터 쿼리, 커밋·롤백, 연결), 연결·종류·글자 필터(종류는 Options > Logs와 같은 `qm.*` 키), 문장 복사, 쿼리 창에서 열기(실행 안 함), 트랜잭션 보기, 지우기 |
| [connection-lifecycle.md](connection-lifecycle.md) | 연결 수명 주기: 함께 온 연결 요청, 여러 연결 끊기, 무효화·다시 연결, 연결 끊김·드라이버 오류 대화상자, 끝낼 때 실행 중인 작업, 스마트 커밋, 트랜잭션 로그의 지난 트랜잭션, H2 초기화 SQL·SQLite 확장 승인, 절전, 세션을 닫는 모든 경로의 트랜잭션 질문 점검, 연결 새로 고침과 세션, 메타데이터 세션의 수와 닫힌 세션을 다시 열 때 |
| [cancel-busy-connection.md](cancel-busy-connection.md) | 바쁜 메타데이터 연결에서의 취소: 연결을 기다리는 요청의 취소가 다른 세션의 문장(쿼리 창 포함)을 멈추지 않음, 진행 창은 취소 1.5초 뒤 메타데이터 호출 안이면 닫고 작업은 버림, DB별 측정과 대안. Invalidate/Reconnect와 배경 작업의 교착(세션을 다시 열 때 기본 스키마를 이름으로) |
| [swing-grid-column-filters.md](swing-grid-column-filters.md) | Swing 결과 그리드 열 필터: 머리글 필터·정렬 아이콘, 열 필터 팝업(서버 값 목록·조건, SQL 주입 방지), 필터 줄 삭제, SQL Server 열 필터 수정, 머리글 정렬이 쿼리의 ORDER BY를 바꿈·감싼 쿼리의 ORDER BY 옮기기 |
| [swing-conn-advanced.md](swing-conn-advanced.md) | Swing Connect 대화상자의 고급 연결 설정: 인증 방식별 칸, SSH·프록시·SSL 탭, SQL Server·Oracle 주 칸, 연결 색, 연결 직후 SQL, SSH 터널 목록 |
| [design-spec.md](design-spec.md) | Swing 화면 디자인 사양: 배치·동작은 SSMS, 모양은 DataGrip New UI. 요소별 비교, 디자인 토큰과 FlatLaf 키, 아이콘 요구 사항, 적용 현황(Islands, 아이콘 팩, 글꼴, 촘촘한 모드, 글자 선명도와 대비, 측정값) |
| [swing-table-designer.md](swing-table-designer.md) | Swing 테이블 디자이너(Design, New Table…): 열·키·외래 키·인덱스 편집, 변경 스크립트 미리 보기와 저장, 드라이버별 부분(어댑터) |
| [swing-explorer-object-actions.md](swing-explorer-object-actions.md) | Swing 개체 탐색기 개체 작업: DB 객체 삭제(여러 개, 연쇄 옵션)·이름 바꾸기(객체 관리자, 스크립트 미리 보기, 열린 트랜잭션 질문), 이름·정규화된 이름 복사, 여러 개 선택, SQL 생성 메뉴, 쿼리 창으로 끌어서 이름 넣기 |
| [navigator-refresh-dropped-object.md](navigator-refresh-dropped-object.md) | 노드 새로 고침과 서버에서 지워진 개체: 다른 연결이 지운 개체의 노드만 새로 고치면 일반 캐시가 null을 주고 그 개체와 딸린 개체의 노드가 모두 빠짐(모든 드라이버), 다시 만든 개체는 같은 노드에 새 정의, 목록 필드를 복사하지 않는 이유, Oracle 패키지·Java 클래스·스케줄러 작업·파티션의 새로 고침, 모든 번들의 `refreshObject` 감사 표 |
| [navigator-refresh-second-node.md](navigator-refresh-second-node.md) | 두 곳에 보이는 개체의 새로 고침: 같은 객체의 다른 노드도 자식을 다시 읽음(상속한 PostgreSQL 테이블), 맞지 않는 채 남는 목록 |
| [navigator-children-read.md](navigator-children-read.md) | 내비게이터 노드의 자식 읽기: 같은 노드를 동시에 처음 읽으면 먼저 끝난 읽기의 목록 하나를 모두에게 줌(잠금 밖에서 읽고 목록 번호로 둘지 판단, 교착 없음), 두지 못한·취소된·연결이 닫힌 뒤 끝난 읽기와 새로 고침은 만든 노드를 버림 |
| [context-menus.md](context-menus.md) | 오른쪽 클릭 메뉴의 규칙(노드·대상의 종류에 해당하는 명령만 보임, 지금 할 수 없으면 꺼짐, 구분선 정리, 메뉴 막대는 숨기지 않음), `ContextMenus` 도우미, 개체 탐색기 명령별 분류와 실행 덤프로 만든 전·후 행렬, 다른 오른쪽 클릭 메뉴 점검 |
| [swing-explorer-productivity.md](swing-explorer-productivity.md) | Swing 개체 탐색기 생산성: 필터 대화상자(포함·제외 마스크, 범위), 빠른 거르기, 편집기와 연결, 두 번 클릭 설정, 긴 폴더 "더 읽기", 선택하여 복사, 연결 복제, 개체 세부 정보(F7, 종속성·참조 탭, DDL 탭, 목록의 오른쪽 클릭 메뉴), 기본 데이터베이스·스키마 지정, Ctrl+9 / Ctrl+0 |
| [swing-security.md](swing-security.md) | Swing 보안 편집기: 로그인·사용자·역할 속성(일반, 역할 멤버 자격, SQL Server 사용자 매핑, 사용 권한), 새로 만들기·삭제, 개체 사용 권한(허용·권한 부여·거부), 스크립트 미리 보기 후 실행 |
| [task-scheduling.md](task-scheduling.md) | 저장된 작업의 예약 실행(앱 변경 #104): 쿼리 예약과 스케줄러 하나, 작업과 함께 저장, 일정 대화상자, 켤 때 한 번 받는 확인과 동의 지문, 무인 실행(묻지도 대신 답하지도 않음), 놓친 실행·겹침·서머타임, OS 스케줄러를 쓴다면 |
| [swing-query-library.md](swing-query-library.md) | Swing Query Library: 자주 쓰는 쿼리 트리(파일 하나 = 쿼리 하나, 여러 루트), 실행, 매개변수 매핑(안전한 바인딩), 예약 실행, 공유(공유 폴더 자동 새로 고침, Git, 내보내기·가져오기, 저장 충돌) |
| [swing-erd.md](swing-erd.md) | Swing ER 다이어그램(View Diagram): 스키마·테이블의 관계도, 자동 배치, 확대·이동, PNG·SVG·.erd 내보내기, SWT와 같은 곳에 배치 저장 |
| [query-designer.md](query-designer.md) | 쿼리 디자이너: 고르거나 끌어 놓은 테이블의 열, 조인, 조건, 정렬, 그룹으로 SELECT 만들기, 선 긋기, 쿼리 창의 SELECT를 열고 적용하기, 서버에 있는 조인 |
| [text-compare.md](text-compare.md) | 텍스트 비교(앱 변경 #105): SQL Editor 도구 막대·Query 메뉴의 비교 단추, 열린 두 창(쿼리 창, Modify 창, DDL 탭) 고르기, 나란히 비교하는 문서 탭(줄·낱말 칠하기, 이전/다음 차이, 좌우 바꾸기, 새로 고침, 공백·대소문자·빈 줄 무시), 스키마 비교와 함께 쓰는 보기, Myers 줄 비교와 크기 제한 |
| [generic-refresh.md](generic-refresh.md) | Generic·MySQL 연결의 새로 고침: 다 읽은 뒤 구조를 한 번에 바꾸는 까닭, 다른 데이터 소스의 같은 틈 |
| [sqlite-metadata.md](sqlite-metadata.md) | SQLite 기본 키, 외래 키와 인덱스 읽기: 드라이버 대신 pragma로 읽는 까닭, UNIQUE 열을 가리키는 외래 키, 외래 키 이름, 인덱스 열의 DESC |
| [generic-keys.md](generic-keys.md) | Generic 드라이버의 키 읽기: 외래 키가 키 아닌 열을 가리킬 때 만든 키를 테이블의 키로 쓰지 않는 까닭, 그때 읽기 전용이 되는 테이블, 열을 다 읽지 못한 키 |
| [sqlite-untyped-columns.md](sqlite-untyped-columns.md) | SQLite의 형식 없는 열과 `ANY`: 데이터 전송과 스키마 비교가 만드는 열, `'007'`이 7이 되던 것, 이진 값, 수 기본값 |
| [sqlite-date-text.md](sqlite-date-text.md) | SQLite의 날짜와 시각: 앱이 쓰는 한 가지 글, 밀리초가 든 열, `date_class`, Agent의 날짜 키 |
| [sqlite-text-length.md](sqlite-text-length.md) | SQLite `VARCHAR(5)`의 길이: 다른 DB의 열이 되는 형식, 선언보다 긴 값의 거절, MySQL의 행 한도와 키 열 |
| [sqlite-type-mapping.md](sqlite-type-mapping.md) | 다른 DB의 형식을 SQLite 열로: enum과 도메인의 `'007'`이 7이 되던 것, CLOB·XML·JSON을 글로, 15자리가 넘는 십진수 |
| [schema-compare.md](schema-compare.md) | 스키마 비교(Tools > Compare Schemas…): 같은·다른 연결의 두 스키마 비교(테이블·열·키·인덱스·뷰·루틴·트리거·시퀀스), 결과 트리와 DDL 나란히 보기, 대상 드라이버의 객체 관리자로 만드는 마이그레이션 스크립트(실행하지 않음, DROP은 처음에 꺼짐) |
| [data-compare.md](data-compare.md) | 데이터 비교(Tools > Compare Data…): 같은·다른 연결의 두 테이블이나 두 스키마의 테이블들을 키로 맞추어 행의 차이를 보이고 대상을 맞추는 스크립트를 만듦. 여러 테이블의 짝과 외래 키 순서, 키의 순서, 같은 값의 기준, 가려진 값과 숨은 행, 잠금, 중지, 거절하는 경우 |
| [procedure-debugger.md](procedure-debugger.md) | 프로시저 디버거: PostgreSQL pldbgapi(중단점, 단계 실행, 변수·호출 스택, attach 모드), Oracle DBMS_DEBUG(디버그 컴파일 질문, 프로시저 나가기, 권한 안내), 복원한 디버그 모델, 끝낼 때 트랜잭션 질문, SQL Server·MySQL·Altibase 가능성과 추정 |
| [sqlserver-execution-trace.md](sqlserver-execution-trace.md) | SQL Server 실행 추적(Trace Execution…): 프로시저를 인수와 함께 실행하고 확장 이벤트로 문장마다 줄·시간·행·읽기를 기록, 원본 옆 타임라인·줄별 표와 실행된 줄 표시, 권한 안내(GRANT), XE 세션 정리, 끝날 때 트랜잭션 질문 |
| [swing-source-editor.md](swing-source-editor.md) | Swing 개체 정의 편집: Modify·Script as ALTER(SWT 소스 탭 저장과 같은 객체 관리자 스크립트), New View/Procedure/Function 템플릿, 실행 뒤 노드 다시 읽기 |
| [swing-create-objects.md](swing-create-objects.md) | Swing 새 개체 만들기: 폴더의 New &lt;종류&gt;…(객체 관리자, 스크립트 미리 보기, 열린 트랜잭션 질문), 새 데이터베이스(PostgreSQL·SQL Server·MySQL/MariaDB), PostgreSQL 스키마·테이블스페이스·확장, 시퀀스·트리거·패키지·형식 등 CREATE 틀, 테이블 자식 폴더 → 디자이너, Oracle 디자이너 인덱스·외래 키·CHECK, 새 사용자의 필수 암호(Exasol 고정 암호 제거, 미리 보기에서 가림) |
| [swing-object-properties.md](swing-object-properties.md) | Swing 개체 속성 편집: Properties 창과 Object Details 속성 탭에서 객체 관리자가 고칠 수 있다고 하는 속성(주석, 테이블스페이스, 시퀀스 설정, 열 형식, PostgreSQL 테이블스페이스 소유자·옵션 등)을 고침, 값마다 스크립트 미리 보기(취소가 기본)·열린 트랜잭션 질문, 취소·오류면 모델을 되돌림. Object Details 목록 탭의 칸도 같은 규칙으로 고침 |
| [swing-routines.md](swing-routines.md) | Swing 루틴 명령: Execute Procedure…(방언별 호출 스크립트, OUT 값), Oracle·Altibase 컴파일과 오류 목록, 쿼리 창의 Oracle 컴파일 오류 줄, 패키지 루틴의 Go to Source Code, View DDL의 Oracle DDL 형식, 구조 검증, Altibase TRUNCATE·구체화된 뷰 새로 고침 |
| [postgresql-routine-defaults.md](postgresql-routine-defaults.md) | PostgreSQL 계열 루틴의 인수 기본값: 서버가 쓴 기본값 식 목록을 SQL 따옴표·괄호 규칙으로 나눠 매개 변수마다 붙임(Object Details의 Default, 서버 정의가 없을 때의 머리글) |
| [postgresql-routine-signature.md](postgresql-routine-signature.md) | PostgreSQL 계열 루틴의 SQL 시그니처: 인수 형식 이름을 DDL처럼 따옴표·스키마와 함께 씀(DDL 탭의 DROP 줄, COMMENT ON, 소유자 변경, GRANT, 이름 바꾸기, 삭제, 역할 DDL의 루틴 권한), 앱이 쓰는 머리글의 RETURNS·TABLE 열 형식 |
| [postgresql-ddl-permissions.md](postgresql-ddl-permissions.md) | PostgreSQL 계열 DDL의 권한: 만든 DDL을 실행하면 원본과 같은 권한이 되게 `GRANT`·`REVOKE`를 씀(권한마다 `WITH GRANT OPTION`, 열 권한, 빈 ACL, `PUBLIC`과 같은 이름의 역할) |
| [postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md) | PostgreSQL 계열 개체의 DDL과 Modify가 이름 바꾸기 뒤에 서버의 지금 이름을 씀: 처음 읽은 정의를 이름을 바꾸면 버리고(루틴·트리거·이벤트 트리거·뷰) DDL 생성기의 새로 읽기에서 다시 읽음(루틴·트리거·인덱스·제약, 테이블 DDL 안 포함), 열린 DDL 탭은 테이블·스키마 이름 바꾸기에 다시 읽힘, 테이블 DDL의 덧붙임 부분을 읽지 못하면 그 자리에 이유를 주석으로 쓰고 나머지를 이어 씀 |
| [table-ddl-read-errors.md](table-ddl-read-errors.md) | 모든 드라이버의 테이블 DDL: 서버에서 읽지 못한 제약·검사 제약·외래 키·인덱스(묶음이나 개체 하나)는 말없이 빠지지 않고 `CREATE TABLE` 앞에 이유를 한 줄 주석으로 쓰고 나머지를 이어 씀, 주석으로 끝나는 DDL·정의의 구분자는 주석 안이 아니라 마지막 문의 끝에 둠, 개체 하나의 정의(MySQL·MariaDB, Oracle)를 읽지 못하면 오류 글·자리 글을 정의로 두지 않고 오류를 올림, Oracle 테이블 DDL의 의존 부분·사용자 권한도 주석 |
| [script-comments.md](script-comments.md) | 앱이 만드는 스크립트의 주석: 이름이나 서버의 글에 든 줄바꿈(LF·CR·CRLF)과 `*/`가 주석을 끝내지 않음(`SQLUtils.toCommentLines`가 줄마다 주석 기호를 붙임, 이름만 알리는 주석은 한 줄), 서버마다 잰 주석의 끝, 드라이버가 스스로 쓰는 주석 |
| [quoted-names.md](quoted-names.md) | 앱이 만드는 문장에 든 서버의 이름을 필요하면 따옴표로 쌈: PostgreSQL의 도메인 제약조건·확장·테이블스페이스·연산자 클래스·정렬 규칙·함수의 언어, Oracle의 중복 키 힌트·테이블스페이스·현재 스키마 |
| [unread-table-parts.md](unread-table-parts.md) | 테이블에서 읽지 못한 열·키·외래 키·인덱스를 테이블이 기억하고, Schema Compare는 지우는 문장 대신 주석을, DDL은 이유를, 테이블 디자이너는 안내를 보임. 목록을 읽은 뒤 생긴 열은 한 번 더 읽어 더함 |
| [table-list-ddl.md](table-list-ddl.md) | 여러 테이블·뷰의 DDL(Generate SQL ▸ DDL 등) 순서: 외래 키 순서의 테이블, 읽는 뷰 뒤의 뷰, 그다음 딸린 개체(PostgreSQL 트리거·규칙·정책, 옵션 `OPTION_DDL_SKIP_ATTACHED_OBJECTS`·`OPTION_DDL_ONLY_ATTACHED_OBJECTS`)를 모든 테이블·뷰 뒤에 씀 |
| [swing-sqlserver-agent.md](swing-sqlserver-agent.md) | Swing SQL Server 에이전트 관리: 개체 탐색기의 에이전트 노드(서비스 상태), 작업(속성·단계·일정·알림, 시작·중지·사용·기록·스크립트), 작업 활동 모니터, 경고, 운영자, 오류 로그, 프록시(읽기), 권한·에이전트 멈춤 처리 |
| [swing-job-schedulers.md](swing-job-schedulers.md) | Swing 작업 스케줄러: Oracle DBMS_SCHEDULER(일정, 작업 실행 기록, 실행 중인 작업, 작업 창, 지금 실행·중지), PostgreSQL pg_cron(설치 여부 노드, 작업, 기록), MySQL/MariaDB 이벤트(창, event_scheduler 상태), 권한·스케줄러 중지 처리 |
| [swing-options.md](swing-options.md) | Swing 옵션과 SWT 설정 페이지: 키 306개의 Swing 효과 전수(키별 상태 표), Query Execution(구분 기호·매개 변수·오류 처리, 오류 뒤 무확인 롤백 고침)·Connection Types(연결 유형 편집, 열린 세션의 커밋 방식 적용)·Oracle 탭, 결과 형식, 격리 수준, 연결별 설정(연결 대화상자 Settings 탭), Data Formats·Errors and Timeouts·Metadata·Client Identification 탭, Binary and LOB·Connections·Drivers(프록시, Maven 저장소)·Logs·Object Explorer·Notifications·Data Transfer·Code Completion·Altibase·CUBRID·Mimer SQL 탭, 남은 키 목록, 옵션 화면 모양(카드 행·스위치·묶음 목록)과 저장 표준(토글은 바로, 값은 [저장], #59) |
| [swing-driver-manager.md](swing-driver-manager.md) | Swing 드라이버 관리자(Tools > Driver Manager…, Connect 대화상자의 Edit Driver…): 드라이버 만들기·복사·편집·삭제, 로컬 jar·폴더 라이브러리와 상태, 클래스 찾기, 오프라인 모드에서 다운로드 막기 |
| [swing-l10n.md](swing-l10n.md) | Swing 화면 언어: OS 언어를 따르는 영어/한국어 NLS 묶음, 영역 나눔, 용어집, 영어로 남긴 것, 한글 굵은 글꼴(합성 글꼴 대체 칸) |
| [swing-followup-fixes.md](swing-followup-fixes.md) | Swing 후속 수정(2026-11-07): 자동완성 프로시저 제안 설정, SQL Server 열 COLLATE, 날짜/시간 소수 초, 남은 영어 문구, 전송 대상 이름, 네이티브 백업 실패. 작은 화면 수정(2026-11-08): 쿼리 상태 줄 폭, 잠금 나무 폭, 테마 전환 뒤 탭 넘침 단추, 연결 중 중지, 감사 기록 열, 줄임표 |
| [swing-sql-completion.md](swing-sql-completion.md) | SQL 자동완성의 프로시저 제안: CALL/EXEC 뒤 부를 수 있는 루틴(방언 규칙, SQL Server 스칼라 함수 포함)·패키지·스키마, 이름만 넣기, `EXEC dbo.`의 NullPointerException(끝나지 않은 이름), 값 자리 스키마 이름 뒤 루틴, 방언 스크립트 변수와 `@` 제어 명령 |
| [sql-parser-memory.md](sql-parser-memory.md) | SQL 문법 분석의 메모리: ANTLR이 기억하는 예측 결과에 한도(상태 25,000개)를 두고 통째로 바꿈, 예측의 둘째 단계도 기억해 긴 본문을 고친 뒤가 빠름, 잰 값, 앞에 읽은 글에 따라 다르게 읽히는 글 |
| [swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md) | 쿼리 편집기 편의: 코드 접기, Outline, 같은 이름 강조, 마우스 올림 설명·Ctrl+클릭 이동, 자동완성 설명 창, 블록 주석 토글·글자 도구, 결과 고정, 결과 배치(옆에 놓기·최대화) |
| [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) | 쿼리 창 세션 표시와 실행 중 표시: USE·SET search_path 뒤 DB 선택·상태 줄 따라가기(#33), 다시 연결 뒤 DB 지키기, 다른 곳(수정·프로시저 실행)에서 바뀐 세션의 DB 따라가기, 개체에서 연 창의 DB, 회전 스피너·문장 n/m·실행 중 문장 강조(#44), 자동완성 창 바깥 누름으로 닫기(#40), 도구 설명에 단축키(#50), 닫기 단추 ×(#57) |
| [swing-sql-column-selection.md](swing-sql-column-selection.md) | 쿼리 편집기 열(사각형) 선택(#49): Alt+끌기(macOS Option+끌기), Shift+Alt+방향키, 모든 줄에 입력·Backspace·Delete, 세로 캐럿, 줄마다 복사·붙여넣기, 되돌리기 한 번, 탭·한글 폭, 접힌 줄 |
| [sqlserver-server-kind.md](sqlserver-server-kind.md) | SQL Server 계열에서 드라이버와 서버를 따로 묻기: Babelfish, Azure SQL Database, Fabric을 서버의 답으로 알아봄. 복사한 드라이버 |
| [mysql-server-kind.md](mysql-server-kind.md) | MySQL 계열에서 드라이버와 서버를 따로 묻기: MariaDB 드라이버로 연결한 MySQL 8을 MySQL로 봄. 서버를 알아보는 방법, 프로토콜만 맞춘 서버, 만료된 암호 |
| [mysql-generated-columns.md](mysql-generated-columns.md) | MySQL·MariaDB 생성 열의 선언: VIRTUAL·STORED의 식을 읽고 다시 씀, MySQL이 바꿔 적은 식 되돌리기, 옮기기, Schema Compare |
| [mysql-zero-dates.md](mysql-zero-dates.md) | MySQL·MariaDB의 달력에 없는 날짜(`0000-00-00`, `2026-00-10`, `2026-02-31`): 서버가 준 글자 그대로 읽고 쓰기, 다른 DB로 옮길 때, 드라이버 속성 |
| [mysql-narrowed-columns.md](mysql-narrowed-columns.md) | MySQL·MariaDB에서 열을 줄일 때 들어가지 않는 값: strict가 아닌 서버가 값을 바꾸기 전에 저장을 거절함, 저장의 첫 문장 전에 묻는 자리(`checkBeforeSave`), 스크립트의 주석, 문자 집합이 담지 못하는 `ENUM`과 `SET`의 값 |
| [mariadb-column-check.md](mariadb-column-check.md) | MariaDB 열의 CHECK(JSON 열 포함): 열을 바꾸거나 옮기거나 이름을 바꾸는 문장이 서버의 CHECK를 다시 씀, 읽지 못하면 거절함, 이름은 `RENAME COLUMN`으로 바꿈 |
| [bc-dates.md](bc-dates.md) | 기원전 날짜(PostgreSQL, Oracle): 글 뒤의 ` BC`, DB별 SQL 리터럴, 확인한 일과 한계 |
| [offset-seconds.md](offset-seconds.md) | 초가 있는 시간대 오프셋(1908년 전 서울의 `+08:27:52`)과 1582년 전 날짜: 글로 쓰고 읽기, DB별로 보내는 글, 확인한 일과 한계 |
| [missing-times.md](missing-times.md) | Java에 없는 시각(서머타임이 건너뛴 02:30, 1582년 10월 5~14일): 읽기, 행 찾기, 복사, 드라이버가 모를 때의 거절, 한계 |
| [exact-times.md](exact-times.md) | 소수 초를 지키는 시각: SQL Server `time(7)`·`datetime2(7)`의 복사, 키, SQL 글자, 두 시각의 같음, 한계 |
| [date-input.md](date-input.md) | 입력한 날짜와 CSV의 날짜: 읽는 순서, 앱이 거절하는 글, 보인 글을 다시 읽기, 옵션의 시간대, 한계 |
| [model-fixes.md](model-fixes.md) | 모델 후속 수정(2026-11-07): SQL Server 매개변수 종류, MariaDB 패키지 캐시, PostgreSQL Block IO 단위, PostgreSQL 복사한 열의 COLLATE·STORAGE, MySQL/MariaDB 계획 비용. 작은 수정(2026-11-08): 변경을 하는 모델 확인의 기본 단추, Oracle DBMS_OUTPUT을 열린 세션에도 적용, 슬래시 Windows 경로, 연결 유형 이름의 언어, MySQL 5·StarRocks 라이선스 표기, LICENSE.md의 JFreeChart. 후속 수정 3(2026-11-08): Oracle 계획 노드 부모 번호, Oracle 형식 컴파일 종류·SQL Server 루틴 매개변수 길이, SQL 로그 파일 핸들·Options 저장 실패, Oracle View DDL ORA-38802 조사(2026-11-22 고침: 23ai 이상 메타데이터 세션의 옵티마이저 기본 11.2.0.4). 호출 문 OUT 매개변수의 NULL이 0으로 보이던 것(2026-12-03). 이름 찾기(마우스 올림·Ctrl+클릭)의 시퀀스·시노님·인덱스(2026-12-05). 목록 캐시가 성공한 빈 읽기를 기억(2026-12-12) |
| [postgresql-table-ddl-constraints.md](postgresql-table-ddl-constraints.md) | PostgreSQL 계열 테이블 DDL의 제약: 제약 트리거의 `pg_constraint` 행(contype 't')은 제약이 아니라 트리거로만(테이블 DDL·Constraints 폴더·개체 찾기), 배제 제약의 인덱스는 키의 인덱스로(테이블 DDL에 `CREATE INDEX`로 다시 쓰지 않음, 삭제는 제약으로) |
| [postgresql-object-search.md](postgresql-object-search.md) | PostgreSQL 계열 개체 찾기(Find Objects): 찾은 항목이 열리도록 질의를 모델 캐시의 조건에 맞춤(도메인 제약, 인덱스·복합 형식·시퀀스의 열, 시스템 열·지운 열, 테이블·뷰의 행 형식은 찾지 않음), 찾기가 Data types 폴더를 바꾸지 않음 |
| [postgresql-schema-ddl.md](postgresql-schema-ddl.md) | PostgreSQL 계열 스키마 DDL(안의 개체 포함)의 실행 순서: 형식(서로 쓰는 순서, 독립 복합 형식, `pg_range`로 쓴 범위 형식), 시퀀스, 트리거·규칙·정책을 뺀 테이블, 뷰와 루틴(`pg_depend` 의존 순서), 트리거, 테이블·뷰의 규칙, 정책. 서버가 함께 만드는 형식·범위 생성자·identity·serial 시퀀스는 쓰지 않음, 읽지 못한 집계 함수의 한 줄 주석, 루틴을 OID로 찾음(오버로드된 집계 함수, 일반 드라이버의 루틴 정의, 의존 항목의 대상), pg_dump처럼 쓰는 시퀀스 DDL(`AS 형식`, 형식과 방향의 기본값), 열이 만들지 않는 소유 시퀀스의 `OWNED BY`는 테이블 DDL에, 열은 serial로 다시 만들어 같을 때만(소유·기본값·이름·옵션) serial |
| [mssql-schema-ddl.md](mssql-schema-ddl.md) | SQL Server 스키마 DDL(안의 개체 포함)의 실행 순서: 소유자(`AUTHORIZATION`), 별칭·테이블 형식, 시퀀스, 시노님, 테이블, 뷰와 루틴(`sys.sql_expression_dependencies` 의존 순서), 트리거. 개체마다 `GO` 배치, 모든 DB에 있는 스키마는 `CREATE SCHEMA` 없음, 읽지 못한 개체의 한 줄 주석, 파티션된 테이블·인덱스의 `ON [구성표]([열])` |
| [oracle-schema-ddl.md](oracle-schema-ddl.md) | Oracle 스키마 DDL의 개체와 실행 순서: 동의어, 형식 명세(서로 쓰는 순서), 시퀀스(IDENTITY 시스템 시퀀스 제외), 테이블(외래 키 순서, 구체화된 뷰의 테이블 제외), 패키지 명세·독립 루틴·뷰·구체화된 뷰(`ALL_DEPENDENCIES` 의존 순서), 형식 본문, 패키지 본문, 스키마 트리거. 읽지 못한 개체는 주석 한 줄. 동의어의 DDL과 동의어 목록 질의 |
| [postgresql-type-names-in-sql.md](postgresql-type-names-in-sql.md) | PostgreSQL 계열의 SQL에 쓰는 형식 이름: format_type처럼 씀(카탈로그 `"char"`·`"any"`와 길이 없는 `"bit"`에 따옴표, 다른 형식은 스키마·따옴표). 테이블 DDL·ALTER COLUMN TYPE·복합 형식 DDL(멤버의 형식 수식자 포함, 수식자 있는 배열은 `varchar(5)[]`)·Generate SQL ▸ CALL의 캐스트, KingbaseES 머리글의 매개 변수 이름 |
| [postgresql-unlisted-types.md](postgresql-unlisted-types.md) | PostgreSQL 계열에서 스키마 필터가 가렸거나 목록보다 새로운 스키마의 형식(enum, 도메인, 복합 형식, 범위, 배열)을 번호로 읽음: 전에는 `varchar`로 써서 DDL과 Schema Compare가 형식을 바꿨음. 읽지 못하면 서버의 `format_type` 이름, 그것도 없으면 읽지 못한 열 |
| [postgresql-column-type-change.md](postgresql-column-type-change.md) | PostgreSQL 열의 형식 바꾸기: 새 길이보다 긴 값을 자르지 않고 서버가 거절하게 하는 `USING`, 속성에 친 `char(5)`, 서버가 거절하지 않는 변경 |
| [postgresql-negative-scale.md](postgresql-negative-scale.md) | PostgreSQL `numeric(10,-1)`과 `numeric(3,5)`: 소수 자리를 2047로 읽던 것, 그 열에 넣는 소수의 거절, 다른 DB에 만드는 새 열의 자릿수 |
| [postgresql-references-after-refresh.md](postgresql-references-after-refresh.md) | 새로 고친 뒤 PostgreSQL 테이블의 References: 참조 테이블을 OID로 비교하는 까닭 |
| [column-key-icons.md](column-key-icons.md) | 열 목록의 열쇠 아이콘: 열을 보일 때 그 테이블의 키를 백그라운드에서 함께 읽음(PostgreSQL 계열, Generic, SQL Server, Oracle 등), 드라이버별 상태 |
| [postgresql-foreign-options.md](postgresql-foreign-options.md) | PostgreSQL 계열 외부 개체(래퍼, 서버, 사용자 매핑, 외부 테이블과 열)의 DDL: 이름과 `OPTIONS`의 따옴표, `TYPE`·`VERSION`, 처리기와 검증 함수, `PUBLIC` 매핑 |
| [altibase.md](altibase.md) | Altibase: Object Explorer의 테이블 저장 방식 표시(메모리 빨강, 휘발성 주황빨강 테이블 아이콘, 디스크는 보통 테이블, 툴팁·속성), 목록 질의에서 함께 읽는 카탈로그 근거, 테이블스페이스 관리(만들기·삭제·온라인/오프라인·자동 확장·데이터 파일, 확인한 문법), 서버 확장 지점(연결마다 카탈로그로 감지) |
| [oracle-unique-foreign-keys.md](oracle-unique-foreign-keys.md) | UNIQUE 키를 가리키는 Oracle 외래 키: 참조 테이블을 찾는 방법과 조회 시간 |
| [oracle-index-columns.md](oracle-index-columns.md) | Oracle 인덱스의 내림차순 열: 숨은 열 `SYS_NC…$` 대신 진짜 열로 읽기 |
| [materialized-view-data-changes.md](materialized-view-data-changes.md) | 구체화된 뷰의 데이터 변경: 드라이버마다 서버가 받는 것과 모델의 답 |
| [oracle-materialized-view-names.md](oracle-materialized-view-names.md) | Oracle 구체화된 뷰와 이름이 같은 테이블: 캐시가 둘을 구별하는 방법 |
| [oracle-long.md](oracle-long.md) | Oracle `LONG`과 `LONG RAW`: `LONG`을 글로 다루는 까닭, 비교할 수 없는 열의 필터와 검색, 다른 DB로 옮길 때의 형식 |
| [oracle-new-types.md](oracle-new-types.md) | Oracle 객체 형식의 값: 연결한 뒤에 만들거나 바꾼 형식, 물려받은 속성, 객체 안의 LOB |
| [array-text.md](array-text.md) | 배열 처리기가 없는 일반 드라이버에서 글을 배열로 읽을 때: 저장하는 글과 거절하는 글, 요소 형식을 아는 방법 |
| [oracle-storage.md](oracle-storage.md) | Oracle 테이블스페이스·데이터 파일 관리(앱 변경 #127): 만들기(영구·임시·언두, 빅파일)·삭제·이름 바꾸기·온라인/오프라인·읽기 전용/읽기 쓰기·데이터 파일 추가·설정·삭제, 명령을 보이지 않는 저장소(SYSTEM·SYSAUX·기본·활성 언두), PDB와 루트, 확인한 문법 |
| [mssql-storage.md](mssql-storage.md) | SQL Server 파일·파일 그룹 관리: 데이터베이스 아래 Storage(Filegroups·Files·Log Files) 노드, 파일 그룹 추가·이름·삭제·기본값·읽기 전용, 파일 추가·설정(크기·자동 증가·최대)·이름·삭제, 확인한 문법 |
| [swing-auth-prompts.md](swing-auth-prompts.md) | 연결할 때의 질문: 기본 방식이 아닌 인증 방식(SQL Server Authentication, Oracle Username/password 등)의 자격 증명 질문, JSch SSH의 호스트 키·비밀번호·개인 키 암호·키보드 대화형(OTP) 질문(안전 쪽 실패) |
| [variables.md](variables.md) | 설정에 쓰는 변수(`${host}` 등): 값을 넣는 한 함수와 부르는 곳, 기본값과 값 안의 변수, 자기를 가리키는 변수에서 멈춤 |
| [shell-command-approval.md](shell-command-approval.md) | 저장된 설정의 셸 명령(연결 이벤트, 셸 명령 암호, 전송 뒤 명령) 실행 전 승인: Swing 대화상자(이번만 실행·항상 허용·취소), 연결별·정확한 명령과 변수의 값별 기억, 승인 서비스가 없으면 실행 거부 |
| [shardsphere.md](shardsphere.md) | ShardSphere 기능 플러그인: 별도 번들·feature가 Altibase 공급자에 얹음(드라이버·저장된 연결 그대로), Altibase 서버 확장 지점, 서버 카탈로그로 감지(GEMINI·샤딩 패키지·메타 노드), 기능을 뺀 제품, 메타 노드의 읽기 전용 샤딩 탐색기 |
| [driver-copies.md](driver-copies.md) | 복사한 드라이버: 원본 기억(`copyOf`), 다시 시작한 뒤 원본의 설정, 전에 복사한 드라이버 알아보기 |
| [drivers.md](drivers.md) | JDBC 드라이버 내장(SQL Server, Oracle, PostgreSQL, MariaDB, SQLite, ShardSphere만 내장하는 단일 배포판, MySQL 내장 취소), 오프라인 우선 조회와 오프라인 모드 |
| [driver-licenses.md](driver-licenses.md) | JDBC 드라이버별 라이선스·버전·크기 목록, 내장 가능 여부 분류, MySQL Connector/J 결정 기록 |
| [third-party-licenses.md](third-party-licenses.md) | 내장 서드파티 라이브러리의 라이선스 글과 `NOTICE` 목록: 설치 폴더의 위치, 라이브러리를 더하거나 바꿀 때 할 일 |
| [driver-offline-bundle.md](driver-offline-bundle.md) | 폐쇄망용 오프라인 드라이버 설치 묶음: 인터넷 PC에서 드라이버를 골라 파일 하나로 만들고 폐쇄망 PC에서 설치, 형식(`.chromite-drivers`, 매니페스트·SHA-256), 드라이버 폴더 설치와 로더 등록, 검사·zip-slip·상한, 라이선스 메모 |
| [runtime.md](runtime.md) | 내장 런타임(JBR 25 + jlink, `tools/jre/`): 모듈 목록과 근거, 크기, 시작 시간 측정, 갱신 절차, 지원 플랫폼 |
| [shortcuts.md](shortcuts.md) | 단축키: 명령 키를 한 곳에서(`UiKeys`, Windows Ctrl, macOS Command), macOS에서 다른 키(⌥⌘F, ⇧⌘M, ⇧⌘Z, ⌥⌘/, ⌃`, ⇧⌘D, ⌃Space), 도움말 글자를 단축키에서 만들기, 텍스트 편집기 기본 키, Windows·macOS 단축키 표 |
| [mac-ui.md](mac-ui.md) | macOS 화면 메뉴 막대: 원인(런처의 `NSApplication` → AWT 내장 상태), `vmArgsMac`과 `MacOSScreenMenuBar`, 앱 메뉴와 겹치는 Exit·Options·About 빼기, 업데이트 단추를 상태 표시줄로, FlatLaf 제목 표시줄, 통합 제목 줄(`MacOSUnifiedTitleBar`, 도구 막대가 신호등 단추 줄로) |
| [platform-startup.md](platform-startup.md) | 플랫폼 시작·종료: Windows 인증서 저장소(`WINDOWS-ROOT`)를 기본 신뢰 저장소로 쓰기, macOS 앱 메뉴의 끝내기(Cmd+Q)·정보·환경설정을 메인 창 경로로 연결 |
| [versioning.md](versioning.md) | 제품 버전 체계(`YY.seq.dev`, 0.1.4 다음이 26.0.5, 첫 사용자 배포 판 26.1.0): 규칙, 버전이 있는 곳과 유일한 원본, 번들 버전을 따로 두는 이유, `tools/release/bump-version.ps1`, 릴리스 태그 검사 |
| [build.md](build.md) | 빌드 의존 저장소(`deps/dbeaver-common`) 구성, 빌드 명령, 빌드하는 제품, 갱신 방법 |
| [swt-removal.md](swt-removal.md) | SWT(Eclipse RCP) 프런트엔드 삭제: 남길 번들 판별, 삭제·이동한 것, Swing으로 옮길 때까지 없는 기능 목록 |
| [swt-parity-audit.md](swt-parity-audit.md) | SWT → Swing 미이관 기능 전수 조사: 누락 원인, 영역별 대조(플랫폼·편집기·탐색기·DB별, `swt-parity/`), "조용히 끊김" 분류, 우선순위 |
| [internal-rename.md](internal-rename.md) | 내부 이름 변경(DBeaver 패키지·번들 이름 → `com.seizia.chromite`): 이름 규칙, 유지하는 이름, 도구(`tools/rename/`), 새로 시작(데이터 폴더), 검증 게이트 |
| [ci.md](ci.md) | GitHub Actions CI: 플랫폼별 빌드와 결과물, CodeQL, `.github` 파일 정리, 린트를 뺀 이유 |
| [workspace-location.md](workspace-location.md) | 작업 공간 위치: `-data`가 없으면 `ChromiteData\workspace6`(현재 폴더와 무관), 원인(jdb 추적), 고치기 전 `workspace\` 한 번 복사와 이름 변경 이전과의 순서 |
| [distribution.md](distribution.md) | 배포: Windows 설치 프로그램(NSIS, 사용자별, 조용한 업그레이드), 업데이트 피드 `releases.json`, 배포 스크립트와 Docker 리허설, 다운로드 사이트, 되돌리기 |
| [release-harness.md](release-harness.md) | 릴리스 하네스 `tools/release/release.ps1`: 릴리스·운영 배포의 단계(준비, 병합, 태그, 서명 빌드, 리허설, 배포, 확인, 공개, 기록), 단계 기록과 잠금, 사용자 승인 문구, 멈추는 조건, 처음 쓰는 에이전트를 위한 순서 |
| [signing.md](signing.md) | 릴리스 서명: Windows(Azure Artifact Signing)·macOS(Developer ID 서명·공증) 흐름, 서명 대상 파일, 제3자 정책, 사용자가 할 일 |
| [launcher-name.md](launcher-name.md) | 실행 파일 이름 `Chromite.exe`(전 `chromite-swing.exe`, 앱 변경 #65): 이름이 있던 곳, 0.1.4 업데이터의 다시 시작을 위한 옛 이름 시작 파일(한 버전만), 작업 표시줄 고정, 실제 업데이트 확인, 다음 버전에서 지울 것 |
| [auto-update.md](auto-update.md) | 앱 안의 자동 업데이트: 업데이트 목록 확인(고정 User-Agent, 1 MB, 10초), 뒤에서 받기, Windows·macOS 파일 확인(서명·게시자·버전), 끝날 때 적용(도우미), 실패 처리, 옵션, 끝낼 때 트랜잭션 질문, 개발 빌드 시험 모드 |
| [exit-process.md](exit-process.md) | 창을 닫은 뒤 남는 프로세스(앱 변경 #96): 재현 결과(연결·업데이트 확인·말없는 서버·두 번째 시작), 끝날 때 업데이트 확인을 기다리지 않음, 두 번째 시작의 안내 창, 설치 프로그램의 "아직 실행 중" 안내 |
| [workspace-switch.md](workspace-switch.md) | 작업 영역 전환(File > Switch Workspace, 런처의 다시 실행, 끝내기 경로의 질문), 최근 작업 영역 `.workspaces`와 마지막에 쓴 작업 영역으로 시작, 잠긴 작업 영역의 다른 작업 영역 / 끝내기(잠금 무시 없음) |
| [single-instance.md](single-instance.md) | 시작 인수의 파일 열기(`Chromite.exe <파일>`), 같은 작업 영역의 두 번째 실행이 떠 있는 Chromite를 앞으로 가져오고 파일을 넘김(루프백 통로, 비밀, 크기 제한, 대화상자·끝내는 중일 때), 설치 프로그램의 `.sql` "연결 프로그램" 선택 항목 |
| [connection-files.md](connection-files.md) | 읽을 수 없는 연결과 연결 파일: 손상된 연결은 알리고 파일과 비밀번호를 그대로 둠, 파일을 읽지 못했으면 저장하지 않음, 실행 중에 밖에서 바뀐 파일은 덮어쓰지 않고 다시 읽을지 물음, 겹치는 ID |
| [settings-files.md](settings-files.md) | 설정 파일과 내보낸 파일 쓰기: 임시 파일에 쓰고 한 번에 바꿔, 끊겨도 옛 파일이나 새 파일이 온전함. 다른 프로그램이 파일을 잡고 있을 때, 남은 임시 파일, 권한, 한계 |
| [connection-transfer.md](connection-transfer.md) | 연결 내보내기·가져오기: 비밀번호를 사용자 암호로 암호화한 파일(AES-256-GCM, PBKDF2 600,000번, 형식 버전 1), 내보내는 것, 충돌(건너뛰기·바꾸기·사본), 연결 중인 연결 보호, OS 보안 저장소 이전과의 관계, 다른 도구(Oracle SQL Developer, SQL Server Management Studio, HeidiSQL 등, `data-sources.json`, CSV)에서 가져오기와 드라이버 고르기 |
| [regression-tests.md](regression-tests.md) | 회귀 테스트: 실행 방법(`mvn verify`, 시험 데이터 폴더), PR #95–#133의 모델 기능 JUnit 테스트 목록(트랜잭션 안전, SQL 실행 안전, 자격 증명·연결 파일, 드라이버 묶음, 데이터, 자동완성, Chromite Agent, Query Library), 화면 확인 목록, 실행 결과 |
| [settings-transfer.md](settings-transfer.md) | 설정 내보내기·가져오기(File 메뉴): 옵션 설정 값·SQL 템플릿·연결 유형·데이터 형식, 드라이버 설정, 쿼리 라이브러리, 스크립트와 연결 묶기, 연결(#108 암호화 파일). 파일 형식, 비밀 걸러내기, 이 PC의 상태 키, 미리 보기와 충돌(건너뛰기·바꾸기·둘 다 두기), 가져오기 전 백업과 되돌리기 |
| [support-tools.md](support-tools.md) | Help 메뉴의 지원 도구: 진단 정보 모으기(담는 파일, 빼는 것, 로그·값 거르기, zip 하나에만 저장), 다음 시작 때 설정 초기화(백업 먼저, 되돌리는 파일과 두는 키), 기록 지우기(쿼리 기록·최근 파일·연결 기록 고르기) |
| [credential-storage.md](credential-storage.md) | 저장된 비밀번호의 OS 보안 저장소(Windows DPAPI, macOS 키체인) 이전: 연결 자격 증명과 작업 공간 비밀(전역 네트워크 프로필, 프록시, Maven), Chromite 전용 저장 파일과 범위, 시작할 때 이전(중간에 죽어도 안전), 저장 실패 표시, 옮기지 않은 것 |
| [password-handling.md](password-handling.md) | 암호를 넣는 SQL과 화면: 드라이버별 암호 따옴표(Oracle·YashanDB·Exasol·HANA 암호 바꾸기, Oracle 새 스키마), 암호가 든 문장의 쿼리 관리자 기록 끄기(Mimer·Exasol CONNECTION·CUBRID), Exasol LDAP·Kerberos 작은따옴표와 New Connection…, Swing 속성 표의 암호 가리기 |
| [outside-text.md](outside-text.md) | 밖에서 온 글(값, 이름, 서버 메시지, 파일, 모델의 글)은 글자 그대로: HTML로 읽지 않게 하는 UI와 앱의 HTML 표시(`UiHtml.own`), HTML 문서를 보이는 컴포넌트 |
| [script-file-charset.md](script-file-charset.md) | 스크립트 파일의 문자 집합: 쿼리 창, `@include`, SQL 스크립트 작업, Agent의 라이브러리 도구가 함께 쓰는 읽기 규칙(`SQLFileText`), 바이트를 그대로 보내는 MySQL 스크립트 도구와 그 확인 |
| [history-cleanup.md](history-cleanup.md) | 이력 정리(2026-11-17): 그때까지의 이력을 커밋 하나로 합치고 기본 브랜치를 `command`로 바꾼 이유와 절차, 남긴 것(릴리스 태그, 저작권 표시), 옛 이력을 찾는 방법 |
