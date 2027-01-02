# 첫 사용자 배포 판(26.1.0) 이후 로드맵

## 목적

첫 사용자 배포 판(26.1.0, 2026-11-12 버전 체계 변경 전에는 "1.0.0")을 낸 뒤에 넣을 기능을 미리 정해 둔다. 2026-11-08 사용자와 논의해 합의했다("이 로드맵 사항은 1.0.0 이후 진행할 것으로 기록해둔다").
지금 진행 중인 로드맵(SWT 기능 이식과 [swt-parity-audit.md](swt-parity-audit.md)의 남은 빈자리)을 마친 뒤의 일이며, 첫 사용자 배포 판 전에는 사용자가 따로 정하지 않는 한 시작하지 않는다.

## 기준

사이트의 약속 "누구나 편하고 안전하게 다루는 데이터베이스 도구"를 기능으로 보여 준다.
대상은 DBA만이 아니라 시스템·애플리케이션 운영자까지이고, 핵심은 운영 데이터를 고칠 때(DML) 실수하지 않게 하는 것이다.

## 기능 목록

### 안전

| # | 기능 | 내용 |
|---|---|---|
| 1 | 영향 행 수 미리 보기 | UPDATE·DELETE를 실행하기 전에 바뀔 행 수와 대상 행 일부를 먼저 보여 주고 확인받는다. **2026-12-25 구현**([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "바뀔 행 미리 보기"): 이미 묻는 자리(문장마다 묻는 연결 유형, WHERE 없는 UPDATE·DELETE)에 붙는다. 조인과 `WITH`가 있는 문장은 2026-12-27([undo-script.md](undo-script.md) "조인"). 남은 것: `TOP`·`LIMIT` 등이 있는 문장, SQL Server·MariaDB·MySQL의 열린 트랜잭션 안, 결과 표 저장. Chromite Agent와 `@ai`의 질문은 2026-12-27([undo-script.md](undo-script.md) "Chromite Agent") |
| 2 | 되돌리기 스크립트 자동 생성 | 실행 직전에 바뀔 행의 원래 값을 로컬에 저장하고, 되돌리는 UPDATE·INSERT 스크립트를 만든다. 커밋 뒤에도 복구할 길을 남긴다. **2026-12-26 구현**([undo-script.md](undo-script.md)): 1번이 행 수를 세는 문장에 붙는다. 조인과 `WITH`가 있는 문장, 결과 표의 저장, Chromite Agent와 `@ai`가 물어보는 UPDATE·DELETE는 2026-12-27. 남은 것: 1번이 세지 못하는 문장과 트랜잭션, 키 없는 테이블의 UPDATE, 키를 바꾸는 UPDATE 문장. DELETE가 외래 키로 함께 지우는 행은 2026-12-27([undo-script.md](undo-script.md) "함께 지워지는 행") |
| 3 | 운영 DB 보호 모드 | 운영 연결의 쓰기는 연결 이름을 직접 입력해 확인, 시간대 제한, 읽기 전용 기본값(연결 유형 설정의 확장). **2026-12-26 구현**([production-protection.md](production-protection.md)): 쓰기 전에 연결 이름 입력, 쓰기 허용 시간, 새 연결을 읽기 전용으로 |
| 4 | 작업 기록 내보내기 | 누가·언제·어떤 연결에서·어떤 DML을 실행했는지 남기고 내보낸다(운영 감사 대응). **2026-12-27 구현**([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "기록 내보내기", "쿼리 창 밖의 변경"): 쿼리 창에서 실행한 문장을 CSV·엑셀로 내보내고, 설정을 켜면 쿼리 창 밖의 변경, 로그인과 컴퓨터, 트랜잭션이 커밋되었는지도 남긴다. 남은 것: 가져오거나 복사한 행, 회사 정책으로 강제 |

### 편의

| # | 기능 | 내용 |
|---|---|---|
| 5 | 쿼리 라이브러리 입력 폼 | 매개 변수를 목록 선택·날짜 고르기·필수 표시가 있는 폼으로 받는다. SQL을 몰라도 저장된 쿼리를 쓴다. **2026-12-26 구현**([swing-query-library.md](swing-query-library.md) "입력 폼"): 정의(형식, 필수, 선택 목록, 조회 쿼리)와 실행 대화상자는 전부터 있었고, 날짜 고르기, 조회 목록의 이름, 칸마다 오류 표시, 예약에서 같은 폼을 더했다. 상대 날짜(어제, 지난달 첫날)는 2026-12-29. 남은 것: 여러 값 고르기, 이름으로 찾기, 고정 선택 목록의 이름 |
| 6 | 데이터 비교·동기화 | 두 테이블·DB의 행 차이와 동기화 스크립트(스키마 비교의 다음 단계). **2026-12-27 구현**([data-compare.md](data-compare.md)): 두 테이블의 행을 키로 맞추어 비교하고, 차이를 대상에 반영하는 스크립트를 만든다. 두 스키마의 여러 테이블을 한 번에 비교한다 |
| 7 | 시각적 쿼리 작성기 | 테이블을 끌어다 JOIN·조건을 만들고 SQL을 같이 보여 준다 |
| 8 | 결과 보고서 내보내기 | 서식 있는 엑셀·PDF, 정해진 쿼리를 정해진 시간에 파일로 저장. **2026-12-29 첫 부분**([swing-data-transfer.md](swing-data-transfer.md) "제목과 내보내기 정보"): 엑셀 시트의 제목, 내보낸 시각·연결·행 수. **2026-12-29**: 쿼리 창의 여러 결과를 한 파일로(같은 문서 "여러 결과 내보내기"), 날짜 매개변수의 상대 날짜([swing-query-library.md](swing-query-library.md) "상대 날짜"). 정해진 시간의 저장은 12번으로 된다. 남은 것: PDF |
| 17 | 쿼리 라이브러리 Git 강화 | 앱 안에서 저장소 clone·새로 만들기, 자동 fetch와 받지 않은 커밋 표시, 충돌을 화면에서 합치기(양쪽 비교), 브랜치 전환. 지금은 기존 작업 사본을 루트로 쓰고 Pull·Commit & Push만 하며, 시스템 git을 쓰고 자격 증명은 저장하지 않는다([swing-query-library.md](swing-query-library.md) "Git 루트") |

### Chromite Agent

| # | 기능 | 내용 |
|---|---|---|
| 9 | 자연어로 안전한 데이터 수정 | 요청을 SQL + 영향 행 미리 보기 + 되돌리기 스크립트로 묶어 제안(1·2번 위에). **2026-12-27 구현**([ai-agent.md](ai-agent.md) "데이터 변경"): 대상 행을 먼저 읽고, UPDATE와 DELETE를 하나씩 보내고, 예상한 행 수가 센 수와 다르면 질문이 알린다. 남은 것: 문장 여럿을 한 트랜잭션으로 묶기(`runScript`의 `atomic`), `insertRows`·`updateRows`·`deleteRows`의 질문에 바뀔 행, 실제 모델로 재기 |
| 10 | 성능 진단 리포트 | 느린 쿼리, 인덱스 제안, 잠금 현황을 한 번에 점검 |

### 관리

| # | 기능 | 내용 |
|---|---|---|
| 11 | 알림 | 오래 열린 트랜잭션, 차단 체인, 디스크·세션 임계치. **2026-12-28 구현 끝**: 차단 체인, 오래 열린 트랜잭션, 세션 임계치, 디스크(SQL Server 볼륨, Oracle 테이블스페이스)([server-alerts.md](server-alerts.md), 연결 유형 옵션, 기본 꺼짐) |
| 12 | 범용 작업 예약 | 백업·스크립트·내보내기를 정해진 시간에 실행. **2026-11-12 앞당겨 구현**([task-scheduling.md](task-scheduling.md), 앱 변경 #104): 모든 저장된 작업 형식, Chromite가 실행 중일 때만. 남은 것: OS 스케줄러(Chromite가 꺼져 있어도 실행, 2026-11-06 기각), 활성 프로젝트 밖의 작업, 실행 기록 여러 개 보기 |
| 13 | 감사 표 남은 항목 | 열린 세션의 격리 수준 바꾸기는 **2026-12-15 구현**([transactions.md](transactions.md)). 다른 도구에서 연결 가져오기에 SQL Server Management Studio, HeidiSQL, `data-sources.json`은 **2026-12-28 구현**([connection-transfer.md](connection-transfer.md)). MySQL·MariaDB의 실제 실행 계획은 하지 않는다: 문장을 한 번 더 실행해야만 얻을 수 있다. PostgreSQL도 하지 않는다: 한 번만 실행하고 얻는 길은 `auto_explain`뿐인데 슈퍼유저만 쓸 수 있고, 실행 엔진에 이것만을 위한 경로를 따로 두어야 한다. 13번에 남은 것은 없다 |

### 조직 배포

| # | 기능 | 내용 |
|---|---|---|
| 14 | 회사용 정책 배포 | 연결 템플릿, 쓰기 금지, Agent 허용 범위를 정책 파일로 나눠 주고 사용자는 바꾸지 못하게 잠금. **2026-12-26 구현**([company-policy.md](company-policy.md)): 정책 파일, 연결 유형의 보호 옵션, 연결 규칙(유형과 읽기 전용 강제), Chromite Agent와 MCP 서버의 허용 범위(끄기, 제공자와 주소, 도구 권한의 상한), 회사가 주는 연결 |
| 15 | 폐쇄망 업데이트 묶음 | 인터넷 없이 파일 하나로 업데이트. **2027-01-02 구현**([auto-update.md](auto-update.md) "파일에서 업데이트"): 옮긴 설치 파일(macOS는 업데이트 zip)을 옵션에서 골라 확인하고 설치 |
| 16 | Linux 판 | 지금은 Windows와 macOS만 |

## 순서

권장 순서: **1 → 2 → 5 → 3 → 14**, 그다음 1·2번 위에 9번.
1·2·5는 "편하고 안전하게"를 그대로 기능으로 보여 주고, 3·14는 회사 안에 퍼뜨릴 때 필요하다. 세부 일정은 첫 사용자 배포 판 뒤에 다시 정한다.

## 변경 이력

- 2026-11-08 처음 작성. 사용자와 1.0.0 이후 기능 16개와 권장 순서를 합의.
- 2026-11-08 편의 17번 "쿼리 라이브러리 Git 강화" 추가(사용자: Git 관련 사항은 1.0.0 이후 로드맵으로 기록). 1.0.0 전에는 구현하지 않는다.
- 2026-11-12 12번 범용 작업 예약을 앞당겨 구현(앱 변경 #104, `chromite/task-scheduling`). 표에 한 것과 남은 것.
- 2026-11-12 버전 체계 변경(앱 변경 #63, `chromite/release-26-0-5`): "1.0.0"을 첫 사용자 배포 판(26.1.0)으로. 사용자의 말을 옮긴 따옴표 안과 지난 이력의 "1.0.0"은 26.1.0을 뜻하며 그대로 둠. 파일 이름은 그대로.
- 2026-12-25 1번 영향 행 수 미리 보기 구현(`chromite/task-717-affected-rows-preview`). 표에 한 것과 남은 것.
- 2026-12-26 2번 되돌리기 스크립트 구현(`chromite/task-718-undo-script`). 표에 한 것과 남은 것.
- 2026-12-26 5번 쿼리 라이브러리 입력 폼 구현(`chromite/task-719-query-parameter-form`). 표에 한 것과 남은 것.
- 2026-12-27 1번과 2번이 조인과 `WITH`가 있는 UPDATE·DELETE에도 붙음(`chromite/task-765-undo-joins`). 표에 한 것과 남은 것.
- 2026-12-27 2번이 결과 표의 저장에도 붙음(`chromite/task-766-undo-grid-save`). 표에 한 것과 남은 것.
- 2026-12-27 1번과 2번이 Chromite Agent의 질문에도 붙음(`chromite/task-767-undo-agent`). 표에 한 것과 남은 것.
- 2026-12-27 1번과 2번이 `@ai`의 질문에도 붙음(`chromite/task-767b-undo-ai-command`). 표에 한 것과 남은 것.
- 2026-12-27 9번 자연어로 안전한 데이터 수정 구현(`chromite/task-807-agent-data-change`). 표에 한 것과 남은 것.
- 2026-12-27 4번 작업 기록 내보내기의 첫 부분(`chromite/task-810-history-export`). 표에 한 것과 남은 것.
- 2026-12-27 4번 작업 기록의 쿼리 창 밖의 변경, 로그인과 컴퓨터, 트랜잭션 결과(`chromite/task-810-record-changes`).
- 2026-12-27 11번 알림의 공통 부분과 차단된 세션(`chromite/task-816-alerts-blocking`). 표에 한 것과 남은 것.
- 2026-12-27 11번 알림의 오래 열린 트랜잭션(`chromite/task-816-alerts-transactions`).
- 2026-12-27 11번 알림의 세션 임계치(`chromite/task-816-alerts-sessions`).
- 2026-12-27 6번 데이터 비교의 첫 부분(`chromite/task-833-data-compare`). 표에 한 것과 남은 것.
- 2026-12-27 6번 차이를 반영하는 스크립트(`chromite/task-833b-data-compare-script`).
- 2026-12-27 6번 여러 테이블을 한 번에 비교(`chromite/task-833c-data-compare-tables`). 6번에 남은 것은 없다.
- 2026-12-28 13번의 한 것과 남은 것을 고침(`chromite/task-944-import-ssms-heidisql`): 격리 수준은 이미 구현됨, MySQL·MariaDB의 실제 실행 계획은 하지 않음, SQL Server Management Studio와 HeidiSQL에서 가져오기.
- 2026-12-28 13번 `data-sources.json`에서 가져오기(`chromite/task-945-import-data-sources`). PostgreSQL의 실제 실행 계획은 하지 않기로 함. 13번에 남은 것은 없다.
- 2026-12-29 8번 결과 보고서의 첫 부분(`chromite/roadmap8-xlsx-title`). 표에 한 것과 남은 것.
- 2026-12-29 8번의 여러 결과를 한 파일로(`chromite/roadmap8-workbook`).
- 2026-12-29 8번의 상대 날짜(`chromite/roadmap8-relative-dates`). 표에 한 것과 남은 것.
- 2027-01-02 15번 폐쇄망 업데이트(`chromite/task-1442-offline-update`).
