# SWT → Swing 미이관 기능 전수 조사

## 목적

SWT 프런트엔드를 지울 때(#68) 기능 전체 목록과 맞춰 보지 않았다. 그 사이에 사라지거나 동작이 멈춘 기능을 빠짐없이 찾아,
옮길 순서를 정하기 위한 조사다. 사용자 요청(2026-11-07): "전수 조사해서 누락된 기능에 대해 미이관된 항목을 확인하는게 필요하겠다".

## 왜 누락됐나 (근본 원인)

1. **SWT를 먼저 지웠다.** 사용자 결정에 따라 "기능이 모두 옮겨지기를 기다리지 않고" 지웠다([swt-removal.md](swt-removal.md) "목적").
   남길 번들은 의존 관계로만 골랐다. 그 문서의 "없는 기능" 표는 큰 화면 단위 17줄뿐이다.
2. **Swing은 화면 목록을 기준으로 만들었다.** [swing-frontend.md](swing-frontend.md) "MVP 범위"가 기준이었다. 보이는 화면은 하나씩 옮겼다.
3. **화면 없이 UI 계층에 기대던 동작이 소리 없이 멈췄다.** 모델 코드는 남았지만 SWT 앱이 제공하던 연결 지점이 함께 없어졌다.
   - 연결 지점: `UIService*` 구현 등록, `DBPPlatformUI` 메서드, `DBPApplication` 재정의, 시작 때 초기화, 모델 알림 처리기.
   - 남은 코드는 대부분 `if (service != null)` 형태라 오류도 경고도 없이 건너뛴다. 그 결과 아무 일도 안 하거나, 더 나쁘게는 확인 질문을 건너뛴다.
   - 예: 유휴 트랜잭션 자동 정리. 활동 시각과 확인 창이 없어서 한 번도 동작하지 않았다.

이 조사에서 이런 경우를 **조용히 끊김**으로 따로 분류했다. 화면만 봐서는 드러나지 않아 가장 위험하다.

## 방법

- **기준점:** SWT는 삭제 직전 커밋 `263b8ddb45`, Swing은 devel `8e8aaaef60`.
- **영역:** 넷으로 나눠 코드와 `plugin.xml`, 문서를 직접 대조했다.
- **분류:** 항목마다 다섯 가지 중 하나로 나누고 근거(파일:줄, 검색 결과)와 사용자 영향(높음·중간·낮음)을 붙였다.
  - 있음
  - 일부
  - 없음
  - 의도적 제외: 문서에 결정 기록이 있는 것
  - 조용히 끊김
- **한계:** 빌드와 실행 없이 코드만 읽고 판단했다. 실행으로 확인이 필요한 항목은 각 보고서에 적어 두었다.

| 영역 | 보고서 | 대상 |
|---|---|---|
| A | [swt-parity/A-platform.md](swt-parity/A-platform.md) | `core`, `ui`, 앱 번들. 서비스 등록, 시작 초기화, 설정 페이지 62개(설정 키 단위) |
| B | [swt-parity/B-editors.md](swt-parity/B-editors.md) | SQL 편집기, 결과 뷰어, 개체 편집기, 연결 편집기, 세션·잠금, ERD, JSON/XML/HEX/이미지 |
| C | [swt-parity/C-navigator-tools.md](swt-parity/C-navigator-tools.md) | 탐색기, 검색, 대시보드, 차트, 데이터 전송, 작업, 스키마 비교, SSH, AI, 디버거, Git |
| D | [swt-parity/D-db-specific.md](swt-parity/D-db-specific.md) | `ext.*.ui` 32개. PostgreSQL, SQL Server, MySQL/MariaDB, Oracle, Altibase는 자세히 |

## 결과 요약

| 영역 | 있음 | 일부 | 없음 | 조용히 끊김 | 의도적 제외 | 계 |
|---|---|---|---|---|---|---|
| A 플랫폼·설정 | 39 | 7 | 10 | 0 | 17 | 73 |
| B 편집기 | 83 | 24 | 6 | 0 | 4 | 117 |
| C 탐색기·도구 | 34 | 16 | 6 | 1 | 8 | 65 (+해당 없음 4) |
| D DB별 화면 | 102 | 10 | 2 | 0 | 10 | 124 |
| **합계** | **258** | **57** | **24** | **1** | **39** | **379** |

2026-12-15 앱 변경 378: #562~#568 병합 뒤 네 영역 보고서의 요약 표를 옮겼다. 네 요약 표 모두 행 상태로 센 수와 같다.
바로 전 표(있음 253, 일부 60, 없음 25, 조용히 끊김 2, 의도적 제외 39)에서 바뀐 행은 A-C9(일부 → 있음, #567), B-R28(조용히 끊김 → 없음, #564), C-4(#566)·C-38(#563)(일부 → 있음), D-P7·D §7 `ext.h2.ui`(없음 → 있음, #562)다.

2026-12-15 사용자 결정(앱 변경 367) 뒤 네 영역 보고서의 요약 표를 행 상태로 다시 셌다. 남은 빈자리 전부가 제외(X1~X58)에 드는 행 31개를 의도적 제외로 바꿨다(A 15, C 7, D 9).
바로 전 표(있음 251, 일부 77, 없음 41, 의도적 제외 8)에는 그 사이 병합된 D-A8(없음 → 있음, #551), C-33(없음 → 일부, #557), C-15(일부 → 있음, #558)가 빠져 있었다.

2026-12-15 다시 셈(앱 변경 353): 네 영역 보고서의 일부·없음 행과 남은 것을 적은 있음 행을 `command` 코드와 다시 대조하고 각 보고서의 요약 표를 행 상태로 다시 셌다("수정함"은 있음으로 셈). 바로 전 표는 있음 242, 일부 80, 없음 48, 조용히 끊김 0, 의도적 제외 8(계 378)이었고, 계가 하나 늘어난 것은 C-43a 행이 새로 생겼기 때문이다.
조사 당시(#95)는 있음 89, 일부 105, 없음 148, 조용히 끊김 29, 의도적 제외 7이었다.

같은 문제가 두 영역에 함께 잡힌 것이 있다(예: 연결 끊기 때 트랜잭션 확인 = A-S3·B, 유휴 트랜잭션 = A-S1·B-S24). 그래서 합계는 항목 수의 상한이다.

## 남은 빈자리 (우선순위)

2026-12-15 다시 셈(앱 변경 353)의 결과로 다시 썼다. 처음 제안한 1~3순위와 2026-11-08 상위 목록에서 고친 것은 영역 보고서의 상태 칸과 아래 변경 이력에 있다.
여기에는 지금 남은 것만 둔다. 같은 것이 두 영역에 잡혔으면 한 번만 적고 행을 모두 적는다.
사용자가 2026-12-15에 결정 D1~D62와 제외 X1~X58을 정했다("결정한 것", "제외한 것"). 영역 보고서의 행에도 결정과 제외를 적었다.

### 조용히 끊김 (1건)

2026-12-15 코드로 판단했고, 앱에서 실행해 확인하지는 않았다.
B-R28(효과 없는 "중첩 값(배열, 구조체)을 열로 펼쳐 보기" 설정)은 P40으로 설정을 지워 없음이 되었다(#564).

| 행 | 끊긴 것 | 다음 |
|---|---|---|
| C-43a | 작업 변수와 "실행 때 묻기"가 있는 저장된 작업이 묻지 않고 저장된 값으로 돈다. SWT 제품이나 손으로 고친 작업 파일에서 온 작업만 해당한다 | 편집해 저장할 때 변수와 묻기 설정을 지키는 것은 고쳤다(#550, P06). 저장된 값을 썼다고 실행 기록에 적기는 P46(D45) |

### 만들 것 (51개)

P01~P28은 결정 없이 만들 수 있는 것을 매일 쓰는 사용자에게 주는 가치 순으로 둔 것이다. P29~P51은 2026-12-15 결정("결정한 것")에서 나온 것으로, 결정 번호 순이다. 하나가 에이전트 하나, 브랜치 하나다.
크기: S 하루·번들 하나, M 이삼일·화면과 모델, L 그 이상. P29~P51의 크기는 작업을 맡길 때 정한다(-).
병합한 것은 PR 번호를 적었다.

| 번호 | 사용자가 얻는 것 | 행 | 크기 |
|---|---|---|---|
| P01 | 자동완성: `@set` 변수와 `@` 명령, PL/SQL `BEGIN … END` 안의 프로시저 호출, 값 자리의 `스키마.함수`. **일부 병합 #565**(방언 스크립트 변수, `@` 명령, 값 자리의 `스키마.함수`. `@set` 변수는 SWT도 제안하지 않았다). PL/SQL 블록 안 프로시저 호출은 만들지 않았고 범위 결정을 기다린다 | B-S34 | M |
| P02 | Object Explorer 개체 명령: Script as &gt; DROP To, 열 삭제 때 의존 개체 목록, 붙여 넣어 개체 복제, 속성 값의 개체 링크. **일부 병합 #558**(Script as &gt; DROP To, 열 삭제 때 의존 개체, 속성 값의 개체 링크). 붙여 넣어 개체 복제는 만들지 않았고 범위 결정을 기다린다 | C-11, C-12, C-15 | M |
| P03 | 결과 표: 열 고정, 표에서 이진 값 표시 형식 바꾸기, 표시 설정(값에 맞춘 열 너비, 홀수 행 색 등) | B-R24, B-R15, B-R26 | M |
| P04 | Query Manager: 열 머리글로 정렬, 행 하나씩 지우기. **병합 #553** | A-C6, B-S26 | S |
| P05 | Altibase 계열(ShardSphere 포함): New Procedure·Function·Typeset·Sequence. **병합 #551** | D-A8 | S |
| P06 | 저장한 작업: 편집해 저장해도 작업 변수와 묻기 설정을 지킴, 작업 복사, 작업 변수 편집. **일부 병합 #550**(다시 저장할 때 변수 지킴, 작업 복사). 작업 변수 편집은 P46으로 옮김 | C-43a, C-43 | S–M |
| P07 | 테이블 디자이너: Generic 계열(SQLite, Altibase 계열, H2, DuckDB 등)에서 인덱스·외래 키 추가 | D §7 `ext.generic.ui`, B-E2 일부 | M |
| P08 | Object Explorer: 고른 개체로 포함·제외 필터 추가, 이름 붙인 필터 저장·불러오기, 연결 두 번 누르기로 최근 스크립트 열기. **병합 #566** | C-4, C-7 | S |
| P09 | 편집기 작은 도구: 따옴표·괄호 자동 닫기와 탭 너비, 접기 켜고 끄기, 대소문자 무시 강조, 템플릿의 테이블·열 변수, "소스 코드로 복사" 옵션, SQL 만들기 옵션, 결과 탭 이름 바꾸기, `@include` 파일 안 오류 위치 | B-S45, B-S31, B-S35, B-S29, B-S37, B-S41, B-S3, B-R27 | M |
| P10 | 데이터 전송: 새 테이블 속성, 기존 대상 테이블 고르기, 외래 키 옮기기, 마법사에서 선택 행·열만 내보내기, 동시 추출 수, 대체 출력 폴더 | C-36, C-37, C-40 | M |
| P11 | 값 보기·편집: 커서 값 보기, Oracle 객체 형식 편집, 16진수 편집기 찾기·바꾸기·오프셋 이동, 이미지 확대 | B-R14, B-O4, B-O5 | M |
| P12 | 연결 대화상자: 연결별 탐색기 설정, 붙여 넣은 JDBC URL로 새 연결, 드라이버 라이브러리 내보내기 | B-C2, B-C20, B-C18 | M |
| P13 | Oracle 개체 권한: 패키지·형식의 EXECUTE·DEBUG, 열 단위 권한. **병합 #556** | B-O3, D-O16 | M |
| P14 | MariaDB 패키지: View DDL에 본문, Modify, 패키지 아래 노드 | D-M12 | M |
| P15 | MySQL/MariaDB 백업: 여러 데이터베이스를 한 번에. **병합 #555** | D-M13 | S–M |
| P16 | SQL Server 시퀀스 속성 편집, MariaDB 시퀀스 속성 편집, SQL Server 의존 관계 탭 | B-E2, B-E7 | M–L |
| P17 | 다른 도구에서 연결 가져오기 1: DataGrip, DbVisualizer, pgAdmin | A-X4 | M |
| P18 | 플랫폼 나머지: HTML 형식 내보내기의 클립보드 복사를 표로, 끝내는 중 대화상자 막기. 모델 대기가 EDT에서 도는 경로가 있는지 먼저 조사하고, 있으면 `readAndDispatchEvents`·`createLoadingService`도 채움 | A §3, A §4 | S |
| P19 | Options의 PostgreSQL 페이지(새 연결의 기본값), H2 페이지(허용 Java 클래스)와 그 페이지를 가리키는 오류 글. **병합 #562** | D-P7, D §7 `ext.h2.ui` | S |
| P20 | 네트워크 프로필을 쓰는 연결에서 SSH 사용자·비밀번호만 따로 입력 | C-52 | S |
| P21 | 사전(설명 열) 편집기: 참조 값 고르기에 보일 설명 열 지정 | B-E9 | S–M |
| P22 | 대시보드 차트: 큰 창으로 보기, 이미지로 저장·복사. **병합 #557** | C-33 | S |
| P23 | Scripts 창: 스크립트·폴더를 파일 탐색기에서 보기. **병합 #560** | C-22, A-C13 | S |
| P24 | Outline에 문장 안 구조(SELECT 목록, FROM 테이블), 저장한 실행 계획 파일 불러오기 | B-S28, B-S27 | M |
| P25 | 결과의 메타데이터 패널(열 형식, 테이블, 키) | B-R5 | M |
| P26 | 다른 도구에서 연결 가져오기 2: Navicat, SQuirreL, SQL Workbench/J | A-X4 | M |
| P27 | 아이콘만 있는 단추에 화면 낭독기용 이름 | A-U11 | M |
| P28 | MySQL/MariaDB 열 순서를 탐색기에서 위·아래로 옮기기 | C-26 | S |
| P29 | 쿼리 창: 격리 수준 바꾸기, 문장 시간 제한, 커밋·롤백 알림 설정(D1, D3, D4) | A-C5, B-S19, A §6 SQL Processing·Transactions, B-C15 | - |
| P30 | 연결 메뉴: 읽기 전용 켜고 끄기(D2). **병합 #567** | A-C9 | - |
| P31 | 있는 연결의 드라이버 바꾸기(D6) | B-C20 | - |
| P32 | Tools: 열린 SSH 터널 목록, 하나씩 닫기(D7) | C-53 | - |
| P33 | 가벼운 질문의 "다시 묻지 않음"과 Options의 되돌리기, 끝내기 확인(D8, D9) | A-C27, A-U8, A-S2 | - |
| P34 | 알림 설정: 정보 알림 끄기, 닫힘 시간, 소리(D10) | A-U6, A §6 Notifications, C-43 | - |
| P35 | 앱 안에서 작업 공간 바꾸기, 잠겼으면 다른 것 고르기(D11) | A-S3 | - |
| P36 | 단일 인스턴스(두 번째 실행이 떠 있는 앱을 앞으로 가져오고 파일을 넘김), 명령줄·두 번 누르기로 `.sql` 열기, 설치 파일의 파일 연결(D12, D13) | A-S4, A-S5 | - |
| P37 | SQLite·DuckDB·Access 파일 열기: File &gt; Open과 끌어 놓기가 연결을 만듦(D14) | D §7 `ext.sqlite.ui`, `ext.duckdb.ui`, `ext.generic.ui` | - |
| P38 | 지원 도구: 지원용 진단 정보 묶기(비밀 값 없음), 다음 시작 때 설정·배치 초기화(백업 먼저), 기록 지우기(D16, D17, D18) | A-S7, A-S6, A-S8 | - |
| P39 | Options: IP 버전과 네트워크 디버그 설정(D20). **일부 병합 #568**(SSL/TLS 디버그), 앱 변경 377(선호 IP 주소, 시작의 맨 앞에서 적용). 선호 IP 스택은 JDK가 애플리케이션 코드보다 앞서 읽어 앱에서 정할 수 없어 두지 않음(시작 인수 `-Djava.net.preferIPv4Stack=true`로만) | A §6 Expert Settings | - |
| P40 | 효과 없는 "중첩 값을 열로 펼쳐 보기" 설정 지우기(D22). **병합 #564** | B-R28 | - |
| P41 | 행을 자식 행과 함께 지우기(기본은 끔, 미리 보기에 보임)(D26) | B-R20 | - |
| P42 | 결과 표: 여러 칸 찾아 바꾸기(D28) | B-R25 | - |
| P43 | 결과를 Excel로 열기(D29) | C-42 | - |
| P44 | 결과 탭을 따로 창으로 떼기(D31) | B-S3 | - |
| P45 | 포매터 세부 설정, SQL 방언 설정 페이지(효과 있는 설정만)(D33, D35) | B-S30, B-S45 | - |
| P46 | 저장한 작업: 저장된 변수 값을 썼다고 실행 기록에 적기, 최근 작업 메뉴, 작업 변수 편집(P06의 나머지)(D45, D47) | C-43a, C-43 | - |
| P47 | 데이터 전송 마법사: 내보내기 뒤 실행할 명령(D48). **병합 #563** | C-38 | - |
| P48 | `@ai` 확인 규칙 설정 화면(D50) | C-58 | - |
| P49 | PostgreSQL 예상 계획 옵션, TRUNCATE·트리거·구체화된 뷰 명령의 옵션, 외부 데이터 래퍼 스크립트 템플릿(D53, D54, D55) | D-P26, D-P23, D-O21, D-M17, D-P24 | - |
| P50 | SQLite: 확장 불러오기 오류에 "확장 설정" 단추(D57) | D §7 `ext.sqlite.ui` | - |
| P51 | Oracle 사용자: 기본 테이블스페이스, 할당량, 프로필. SWT에 있었는지 먼저 확인하고 있었을 때만(D58) | D-O16 | - |

### 결정한 것 (62개)

2026-12-15 사용자 답: "전체 권장대로". 결정마다 권장 그대로 정했다.
"만든다"는 아래 번호의 작업으로 만든다. "보류"와 "만들지 않는다"는 지금 만들지 않고 행 상태(일부·없음)를 그대로 둔다. "열어 둠"은 조건이 채워질 때 다시 정한다.

| 번호 | 행 | 내용 | 결과 |
|---|---|---|---|
| D1 | A-C5, B-S19 | 실행 중인 창 세션의 격리 수준 바꾸기 | 만든다 P29: Query 메뉴의 Auto-Commit 옆, 열린 트랜잭션이 있으면 Commit / Roll back / Cancel을 묻는다 |
| D2 | A-C9 | 연결 읽기 전용을 한 번에 켜고 끄는 명령 | 만든다 P30: 연결 메뉴에만 둔다(있는 흐름 재사용) |
| D3 | A §6 SQL Processing | 쿼리 창 실행의 문장 시간 제한 | 만든다 P29: 시간 초과 뒤에도 트랜잭션은 그대로 두고 사용자가 정한다 |
| D4 | A §6 Transactions, B-C15 | 커밋·롤백 뒤 알림과 그 설정 | 만든다 P29(작은 설정 하나) |
| D5 | B-C4 | "셸 명령" 비밀번호 인증(연결 때마다 프로그램 실행) | 보류 |
| D6 | B-C20 | 있는 연결의 드라이버 바꾸기 | 만든다 P31 |
| D7 | C-53 | 열린 SSH 터널 목록과 닫기 | 만든다 P32: 새 도구 창 대신 Tools 메뉴의 대화상자 |
| D8 | A-C27, A-U8 | 질문의 "다시 묻지 않음"과 기억한 답을 되돌리는 화면 | 만든다 P33: 끝내기·드라이버 내려받기·시험한 연결 저장만. 트랜잭션·위험 SQL 질문은 늘 묻는다. Options에서 되돌린다 |
| D9 | A-S2 | "Chromite를 끝낼까요?" 질문 | 만든다 P33(D8의 "다시 묻지 않음"과 함께) |
| D10 | A-U6, A §6 Notifications, C-43 | 알림 끄기·닫힘 시간·소리(작업 완료 소리 포함) | 만든다 P34: 정보 알림만 끌 수 있고 경고·오류 알림은 끌 수 없다 |
| D11 | A-S3 | 앱 안에서 작업 공간 바꾸기, 잠긴 작업 공간일 때 고르기 | 만든다 P35: "잠금 무시"는 두지 않는다 |
| D12 | A-S4 | 두 번째 실행이 떠 있는 Chromite를 앞으로 가져오고 파일을 넘김 | 만든다 P36: 이 PC 안 통로만, 다른 작업 공간이면 따로 뜬다([exit-process.md](exit-process.md)의 남은 결정) |
| D13 | A-S5 | 명령줄·두 번 누르기로 `.sql` 파일 열기, 설치 파일의 파일 연결, SWT 명령줄 명령 | 파일 열기와 파일 연결은 만든다 P36. 명령줄 명령은 보류 |
| D14 | D §7 `ext.sqlite.ui`, `ext.duckdb.ui`, `ext.generic.ui` | SQLite·DuckDB·Access 파일을 열면 연결 만들기 | 만든다 P37: File &gt; Open과 끌어 놓기. 명령줄은 D13과 함께 |
| D15 | A-X3 | 처음 쓰는 사람용 예제 데이터베이스 만들기 | 보류(라이선스가 분명한 예제를 고른 뒤) |
| D16 | A-S7 | 지원용 진단 정보 묶기(로그·설정) | 만든다 P38: 비밀 값은 빼고, 저장 전에 담길 파일을 보인다 |
| D17 | A-S6 | 다음 시작 때 설정·화면 배치 초기화 | 만든다 P38: 먼저 설정을 백업한다 |
| D18 | A-S8 | 기록 지우기(쿼리 기록, 최근 파일, 연결 기록) | 만든다 P38: 무엇을 지울지 한 대화상자에서 고른다 |
| D19 | A-C11 | 연결 이벤트 셸 명령의 출력 창과 중지 | 보류 |
| D20 | A §6 Expert Settings | IP 스택·네트워크 디버그 설정을 Options에 보이기(지금은 시작 때 적용만 됨) | 만든다 P39 |
| D21 | A-C26 | 도구 막대 사용자 지정 | 만들지 않는다 |
| D22 | B-R28 | 효과 없는 "중첩 값을 열로 펼쳐 보기" 설정 | 설정을 지운다 P40. 중첩 열은 복합 형식을 쓰는 사용자가 있을 때 |
| D23 | B-R28 | 참조 힌트, 자료형 색, 열마다 변환기 고르기 | 보류 |
| D24 | B-R8 | 묶기 패널(GROUP BY 보기, 중복만) | 보류 |
| D25 | B-R9, C-64 | 공간 데이터의 SRID 변환과 설정, 도형 값 편집기(새 투영 라이브러리 필요) | 보류 |
| D26 | B-R20 | 행 삭제 때 자식 행 연쇄 삭제 | 만든다 P41: 미리 보기에 지울 자식 행을 보이고 기본은 끈다 |
| D27 | B-R23 | 값에 따른 색, 행 색, 묶음 줄무늬 | 보류 |
| D28 | B-R25 | 결과 표에서 바꾸기(여러 칸 한꺼번에 편집) | 만든다 P42: 다른 편집처럼 저장 전까지 되돌릴 수 있게 |
| D29 | C-42 | 결과를 Excel로 바로 열기(SWT 제품에는 없던 기능) | 만든다 P43 |
| D30 | B-S14 | 문장 오류 때 Stop / Retry / Ignore / Ignore all 대화상자 | 만들지 않는다: SSMS처럼 Messages 탭을 유지하고, 결과를 모르는 문장은 다시 보내지 않는다 |
| D31 | B-S3 | 결과 탭을 따로 창으로 떼기 | 만든다 P44: 쿼리 탭 떼기를 재사용한다 |
| D32 | B-S36 | 모르는 테이블·열 표시와 빠른 수정 | 보류 |
| D33 | B-S30 | 포매터 세부 설정, 외부 포매터(프로그램 실행) | 세부 설정은 만든다 P45. 외부 포매터는 만들지 않는다 |
| D34 | B-S10 | `@set` 변수를 창을 닫아도 드라이버별로 남기기 | 보류 |
| D35 | B-S45 | SQL 방언 설정 페이지 | 만든다 P45: 아직 읽는 곳이 있는 키만 |
| D36 | B-S45 | 스크립트 설정(스크립트 폴더, 이름 규칙) | 보류 |
| D37 | C-5 | 개체 종류로 거르기 | 보류 |
| D38 | C-8 | 남은 탐색기 설정(연결 때 펼치기, 트리 상태 복원, 통계·호스트·설명·자식 수 보이기, 도구 설명) | 열어 둠: 사용자가 키를 고를 때까지 만들지 않는다. "드라이버별 묶기"는 제외(X39) |
| D39 | C-9 | 트리에 테이블 크기 막대 | 만들지 않는다. Disk Usage 탭이 대신한다 |
| D40 | A-C12, C-20 | 북마크 | 보류 |
| D41 | C-21 | 여러 프로젝트와 활성 프로젝트 바꾸기 | 만들지 않는다. Registered Servers 묶음이 대신한다 |
| D42 | C-49 | 개체 여러 개의 속성 비교 보고서(Simple compare) | 보류(구조 비교는 Schema Compare가 함) |
| D43 | B-E2 | P07 다음, 테이블 디자이너를 더 넓힐 DB(DB2 등) | 열어 둠: 필요한 DB가 생길 때 정한다 |
| D44 | B-E6 | ERD 나머지(.erd 파일 열기, 테이블 더하기·빼기, 메모, 꺾은 선, 색·글꼴, 인쇄, 관계 이름) | 보류 |
| D45 | C-43a | 작업 변수가 있는 저장된 작업을 실행 때 묻지 않고 돌리기 | 만든다 P46: 저장된 값을 썼다고 실행 기록에 적는다. 예약 실행도 묻지 않는다 |
| D46 | C-43 | 작업 폴더, 범주·형식별 묶기 | 보류 |
| D47 | C-43 | 최근 작업 메뉴 | 만든다 P46 |
| D48 | C-38 | 내보내기 뒤 셸 명령 실행을 마법사에서 설정 | 만든다 P47: 실행 때 지금의 승인 대화상자를 거친다 |
| D49 | C-32, C-33 | 이름 붙인 여러 대시보드, 차트 목록·정의 편집, `.dashboard` 파일, 차트 인쇄 | 보류 |
| D50 | C-58 | `@ai` 확인 규칙 설정 화면과 기본값 | 만든다 P48: 지금의 더 엄격한 기본값을 유지한다 |
| D51 | C-56 | AI 대화에 이미지 첨부 | 보류(이미지를 받는 공급자 계정으로 확인할 수 있을 때) |
| D52 | C-59 | AI 프로필, 프롬프트 편집 | 보류 |
| D53 | D-P26 | PostgreSQL 예상 계획의 EXPLAIN 옵션(VERBOSE, COSTS, SETTINGS, SUMMARY, BUFFERS) | 만든다 P49: 실행하는 옵션(ANALYZE 등)은 2026-11-08 결정대로 뺀다 |
| D54 | D-P23, D-O21, D-M17 | TRUNCATE·트리거·구체화된 뷰 명령의 옵션 | 만든다 P49: 지금 확인·미리 보기 흐름 안에 둔다 |
| D55 | D-P24 | PostgreSQL 외부 데이터 래퍼 만들기 | 만든다 P49: 스크립트 템플릿 |
| D56 | D-P25 | pgAgent 일정 편집 표 | 만들지 않는다. pg_cron 편집기가 있다 |
| D57 | D §7 `ext.sqlite.ui` | SQLite 확장 불러오기 오류에 "확장 설정" 단추 | 만든다 P50 |
| D58 | D-O16 | Oracle 사용자 기본·임시 테이블스페이스, 할당량, 프로필 | P51: SWT에 있었는지 먼저 확인하고, 있었으면 만든다 |
| D59 | D-A7 | Altibase 복제 시작·중지·동기화를 복제가 켜진 서버에서 확인 | 열어 둠: 사용자가 그런 서버를 마련할 때까지 |
| D60 | B-O2 | 잠금 그래프 보기 | 보류 |
| D61 | B-O1, B-O2, D §7 `ext.exasol.ui`, `ext.clickhouse.ui`, `ext.spanner.ui` | 시험 서버가 없는 것: Exasol 문장 끊기·잠금 관리자, YashanDB 세션 거르기, ClickHouse ENUM 값 고르기, Spanner 프로젝트·인스턴스·DB 칸 | 열어 둠: 서버가 생길 때까지 일부·없음으로 둔다 |
| D62 | B-C8, D-P5 | PostgreSQL SSL factory를 목록으로 고르기 | 만들지 않는다. 직접 입력이 된다 |

### 제외한 것 (58개)

2026-12-15 사용자 결정으로 제외했다. 영역 보고서에서는 행의 남은 빈자리 전부가 제외에 들면 행을 의도적 제외로 바꿨고, 일부만 들면 상태를 두고 비고에 제외를 적었다.

#### 여기서 확인할 수 없음

| 번호 | 행 | 무엇 | 필요한 것 |
|---|---|---|---|
| X1 | A-C19, A-U10, A §2, B-C4, D §7 `ext.clickhouse.ui` | ClickHouse Cloud SSO·OIDC 인증 | ClickHouse SSO 서버. 새 연결에서는 숨기고 모델은 분명한 오류를 낸다 |
| X2 | A-X6 | macOS 마우스 휠 설정 | Mac |
| X3 | C-44, D §7 `ext.db2.ui`, `ext.exasol.ui` | DB2·Exasol 도구(RUNSTATS, REORG, TRUNCATE, 가져오기·내보내기)와 화면(추적, 사용자, 그룹, 키 대화상자) | DB2·Exasol 서버 |
| X4 | D-P27 | plpgsql_check 함수 검사 | 공유 시험 PostgreSQL에 확장 설치(공유 컨테이너가 바뀜) |
| X5 | D-S12 | Sybase(jTDS) 프로시저 템플릿 | Sybase 서버 |
| X6 | D §7 `ext.athena.ui` | Athena 지역을 주 양식에 | AWS |
| X7 | D §7 `ext.cloudflare.d1.ui` | Cloudflare D1 데이터베이스 고르기 | Cloudflare 계정 |
| X8 | D §7 `ext.snowflake.ui` | Test 뒤 데이터베이스·창고·스키마 목록 채우기 | Snowflake 계정 |
| X9 | D §7 `ext.cubrid.ui` | CUBRID 프로시저 만들기, OID 검색, 권한 편집기, 정보 패널, 계획 전문 보기 | CUBRID 서버 |
| X10 | D §7 `ext.gaussdb.ui` | GaussDB 패키지 선언·본문 편집기 | GaussDB 서버 |
| X11 | D §7 `ext.iotdb.ui` | IoTDB 사용자 관리와 권한 | IoTDB 서버 |
| X12 | D §7 `ext.mimer.ui` | Mimer 만들기 페이지 약 80개, online·shadow 명령, XML 계획 보기 | Mimer 서버 |

#### Swing에서 다른 방법으로 해결

| 번호 | 행 | 무엇 | 어디서 해결 |
|---|---|---|---|
| X13 | A-C10 | 따로 된 서버 출력(Output) 보기 | 쿼리 창 Messages 탭에 PRINT·NOTICE와 순서대로([swing-server-output.md](swing-server-output.md)) |
| X14 | A-C23 | 활성 연결·스키마 표시 막대 | 쿼리 창 상태 줄, 탐색기의 편집기 맞추기 |
| X15 | A-C25 | 내장 브라우저 | 시스템 브라우저로 링크를 연다 |
| X16 | A-C28, A §2, A §4 | Eclipse 프록시 서비스와 전역 프록시 | 연결 프록시와 네트워크 프로필, Options &gt; Drivers의 내려받기 프록시 |
| X17 | A-U7 | 트레이 알림 | 모든 OS에서 알림 창([swing-frontend.md](swing-frontend.md)) |
| X18 | A-S14 | 창 최소화 명령, 비상 끝내기 | OS 자체 기능, 끝내기 경로가 작업·트랜잭션을 묻는다 |
| X19 | A-X1 | 첫 시작 마법사 | 테마는 OS를 따른다. 사용 통계 페이지는 이미 제외(A-X2) |
| X20 | A §6 User Interface, Editors, Error Logs, Miscellaneous, Accessibility | Swing에 대응이 없는 SWT 설정 키 | 창 복구는 늘 묻고(A-S17), 디버그 로그 위치는 고정 |
| X21 | B-S3 | "새 탭에서 실행" 명령 | Pin Results(Ctrl+Shift+P) |
| X22 | B-S20 | 끝난 트랜잭션 목록 | Query Manager 도구 창 |
| X23 | B-S25 | 출력 패널 심각도 거르기·자동 보이기 | Server Output 탭과 새 출력 점([swing-server-output.md](swing-server-output.md)) |
| X24 | B-S26 | 쿼리 창 안의 실행 로그 패널 | 세션·창 이름으로 거르는 Query Manager 창 하나([swing-query-manager.md](swing-query-manager.md)) |
| X25 | B-S39 | 열린 창의 연결을 탐색기 선택으로 바꾸기, 자동 맞추기 | 사용자 결정 2026-11-28: 명령은 열린 세션을 옮기지 않는다. 개체에서 New Query, Ctrl+9 |
| X26 | B-S43 | SQL Terminal 설정 | 옮기지 않기로 함([swing-sql-terminal.md](swing-sql-terminal.md)) |
| X27 | B-S44 | 창마다 결과 패널 위치 | 전체 설정 하나로 설계 |
| X28 | B-R6 | 숫자처럼 보이는 글자의 합·평균 | 숫자만 더한다(더 엄격함) |
| X29 | B-R7 | 참조 패널 안에서 편집 | 참조 패널의 Open으로 편집 |
| X30 | B-R10 | 모든 열 필터를 한 화면에서 고치는 대화상자 | 사용자 요청으로 열 머리글 필터([swing-grid-column-filters.md](swing-grid-column-filters.md)) |
| X31 | B-R19 | "저장 전 확인" 도구 막대 단추 | Options의 같은 설정 |
| X32 | B-R21 | Esc로 칸 되돌리기 | Esc는 표 편집을 취소한다 |
| X33 | B-R22 | 가상(계산) 열로 서버에서 거르기·정렬 | 가상 열은 앱이 계산하는 값이라 서버로 보낼 수 없다 |
| X34 | B-E2 | 여러 속성 변경을 모아 한 번에 저장(Save/Revert) | 하지 않기로 함([swing-object-properties.md](swing-object-properties.md)) |
| X35 | B-E5, B-E6 | Object Details 안의 Data·ER 탭 | 사용자 결정 2026-12-04 "DDL 탭과 메뉴만". Select Top 1000, View Diagram |
| X36 | B-C7 | HTTP 프록시 | 모델에 SOCKS만 있다. SOCKS 프록시와 SSH 터널 |
| X37 | D-P12, D-S8 | PostgreSQL·SQL Server 소스 제자리 편집·저장 | Modify가 쿼리 창에 실행할 스크립트를 연다([swing-source-editor.md](swing-source-editor.md)) |
| X38 | D-M1 | MySQL 서버 시간대 목록 | 직접 입력 |
| X39 | C-5, C-8 | "연결된 것만" 거르기, 드라이버별 묶기 | Object Explorer에는 연 서버만 보이고, Registered Servers 묶음이 있다 |
| X40 | C-14 | 열 노드에서 인덱스·제약 만들기 | 테이블 디자이너와 Indexes·Keys 폴더의 New |
| X41 | C-22, A-C13 | Scripts 창의 파일·폴더 링크, 파일 시스템 탐색기, 새 파일 | Query Library 루트로 아무 폴더나 보고, 새 쿼리 창을 Scripts 폴더에 저장 |
| X42 | C-24 | 연결 행의 작은 단추 | 메뉴와 연결 대화상자 |
| X43 | C-25 | Database Browser 보기 | Object Details(F7) |
| X44 | C-29 | 데이터 검색의 "인덱스 열만", "외부 테이블" | 일부러 옮기지 않음([swing-data-search.md](swing-data-search.md)) |
| X45 | C-30 | 작업 공간 파일 빠른 검색 | Query Library의 검색 칸 |
| X46 | C-57 | 편집기 안 AI 번역 명령 | AI 대화의 쿼리 창 편집 도구([ai-agent.md](ai-agent.md)) |
| X47 | C-60 | 연결별 AI 범위(보낼 테이블) | 연결별 에이전트 도구 정책 |

#### 더 이상 쓰는 사람이 없음

| 번호 | 행 | 무엇 | 이유 |
|---|---|---|---|
| X48 | A-P1 | SWT 전역 설정 넘기기 | SWT Chromite는 첫 사용자 릴리스(26.1.0) 전에 지웠다. 넘길 설정이 없다 |
| X49 | A-C24 | 라이선스 동의 대화상자 | DBeaver 라이선스용이었다. Chromite는 Apache 2.0이고 드라이버 라이선스는 이미 묻는다 |
| X50 | B-S34 | SWT 자동완성 설정 나머지(활성 키, 단어 완성 등) | Swing 자동완성 엔진은 이 키를 읽지 않는다 |
| X51 | C-40 | 데이터 전송 설정 "마지막 DB로 다시 연결", "저장 안 한 작업 로그 남기기" | SWT 화면만 읽던 키다 |
| X52 | C-43 | SQL 도구 작업, SWT 여러 파일 가져오기 작업 편집 | Swing은 이 형식을 만들지 않는다. 실행·삭제는 된다 |
| X53 | C-63 | 프로젝트 Git | SWT 제품에도 없었다. SQL 파일 공유는 Query Library Git |

#### Chromite에 없는 내용·서비스가 필요함

| 번호 | 행 | 무엇 | 이유 |
|---|---|---|---|
| X54 | A-S11 | 오늘의 팁 | Chromite용 팁 내용이 없다(상용 팁은 지움) |
| X55 | A-S12 | 도움말 | SWT 도움말은 DBeaver 위키였다. Chromite 도움말 사이트가 생기면 다시 본다 |
| X56 | B-R9, C-64 | 공간 데이터 아래 지도 타일 | 온라인 타일 서비스가 필요하다. 폐쇄망 제품이라 쓰지 않기로 함 |
| X57 | C-59 | Copilot, ChatGPT 계정 로그인 | 공급자는 Claude·OpenAI·Ollama로 정함([ai-agent.md](ai-agent.md)) |

#### 안전 질문을 약하게 함

| 번호 | 행 | 무엇 | 이유 |
|---|---|---|---|
| X58 | B-S6 | Production 연결 실행 확인의 "건너뛰기", "모두 예" | 위험한 실행의 확인을 한 번에 넘기게 된다 |

## 원래 SWT 제품에 없던 것 (해당 없음)

디버거, Git, Office("Excel에서 열기"), 개발 도구 번들은 빌드는 됐지만 SWT 제품 피처에 들어 있지 않았다([C 보고서](swt-parity/C-navigator-tools.md) 참고).
SWT 사용자가 잃은 기능은 아니다. 2026-12-15 결정: 프로젝트 Git은 제외(X53), Excel에서 열기는 P43으로 만든다(D29).
PostgreSQL 디버거는 2026-11-07 사용자 요청으로 Swing에 옮겼다(C-62, D-P29 → 있음, [procedure-debugger.md](procedure-debugger.md)).
같은 날 SWT에 없던 Oracle PL/SQL 디버거(`DBMS_DEBUG`)를 더했다(C-62 비고).

## 앞으로

- 우선순위는 사용자가 정한다. 항목을 옮기면 해당 보고서 표의 상태와 이 문서의 표를 같은 커밋에서 고친다.
- 열어 둔 결정(D38, D43, D59, D61)은 조건이 채워질 때, 보류한 결정은 사용자가 다시 꺼낼 때 다시 정한다. 제외한 행은 다시 정하기 전까지 옮기지 않는다.
- 새 Swing 기능을 만들 때는 남은 모델 코드의 `DBWorkbench.getService(...)`와 `DBWorkbench.getPlatformUI()` 호출을 먼저 검색해, 연결 지점이 필요한지 확인한다.

## 변경 이력

- 2026-11-07 최초 작성. 영역 A~D 조사(읽기 전용, 코드 대조), 근본 원인, 우선순위 제안.
- 2026-11-07 2순위 A-S6(Windows 인증서 저장소), A-S14(macOS 끝내기·정보·환경설정) 고침([platform-startup.md](platform-startup.md)).
- 2026-11-07 1순위 남은 두 줄 고침: A-S2 유휴 연결 닫기, A-S7 모델 알림([idle-transactions.md](idle-transactions.md)). #97로 고친 A-S1·A-S3·B-S23·B-S24의 상태도 영역 보고서에 반영.
- 2026-11-07 A-C14 없음 → 일부: 연결 내보내기·가져오기(비밀번호는 암호로 암호화한 파일)([connection-transfer.md](connection-transfer.md)).
- 2026-11-07 C-62·D-P29 없음 → 있음: PostgreSQL 프로시저 디버거(모델 복원, Swing 디버거 탭)([procedure-debugger.md](procedure-debugger.md)).
- 2026-11-07 3순위 탐색기 줄: C-10·C-11·C-17 일부 → 있음, C-12 없음 → 일부(개체 삭제·이름 바꾸기, 이름 복사, 여러 개 선택, SQL 생성)
  ([swing-explorer-object-actions.md](swing-explorer-object-actions.md)). 결과 요약의 C 줄과 합계를 고침.
  결과 요약의 C·D·합계 수를 고침.
- 2026-11-07 Oracle 프로시저 디버거 추가(SWT에 없던 기능, 수 변화 없음, C-62 비고)([procedure-debugger.md](procedure-debugger.md)).
- 2026-11-07 3순위 1차: 트랜잭션 줄(커밋/롤백 명령과 도구 단추, 트랜잭션 로그, 열린 트랜잭션 목록, [transactions.md](transactions.md))과 `@export` 줄([swing-data-transfer.md](swing-data-transfer.md) "@export 명령") 고침. 영역 A-C1·A-C2·A-C3·A-C4, B-S12·B-S17·B-S20·B-S21 상태 갱신.
- 2026-11-07 3순위 설정 화면 일부: SWT 설정 키의 Swing 효과 전수, Query Execution·Connection Types·Oracle 탭, 결과 형식, 격리 수준, 오류 뒤 무확인 롤백 고침
  ([swing-options.md](swing-options.md)). A-platform §6, B-S14·B-S15 상태 갱신.
- 2026-11-08 3순위 Oracle·Altibase 관리 줄 고침: D-P23·S14·M17·O5·O16·O21·A2 → 있음(결과 요약 D·합계 갱신), C #44·B O2 비고 갱신.
- 2026-11-07 3순위 쿼리 창마다 별도 연결 고침([transactions.md](transactions.md) "쿼리 창마다 별도 연결"). B-S22, A-platform §6 SQL Editor 줄 상태 갱신.
- 2026-11-08 4순위 루틴 묶음: B-S42, D-O11·O12·O13·O14·O20·A5·A6 → 있음([swing-routines.md](swing-routines.md)). 결과 요약 수는 devel 병합 뒤 다시 센다.
- 2026-11-08 4순위 차트·공간 데이터: B-R9·C-64 없음 → 일부(결과 공간 보기), 결과 표 차트 보기는 CE에 없던 기능이라 수 변화 없음
  ([swing-result-charts-spatial.md](swing-result-charts-spatial.md)). 결과 요약 B·C·합계 갱신.
- 2026-11-08 설정 화면 나머지 1차: 연결별 설정, Data Formats·Errors and Timeouts·Metadata·Client Identification([swing-options.md](swing-options.md)).
  A-platform §6의 해당 줄과 §7 집계 문단 갱신.
- 2026-11-08 4순위 결과 편집([swing-grid-editing.md](swing-grid-editing.md)): B-R14·R16·R20·R21·O6·O7, D-P28·M18 상태 갱신. 결과 요약은 메인 세션이 다시 셈.
- 2026-11-08 C-49 없음 → 일부: Schema Compare(두 스키마의 구조 비교와 마이그레이션 스크립트, [schema-compare.md](schema-compare.md)). 결과 요약 C·합계 갱신.
- 2026-11-08 devel 병합 때 영역 C 집계를 행 상태에서 다시 셈: C-29(데이터 검색, 2026-11-08 옮김)가 행은 있음인데 집계에는 없음으로 남아 있었다. 결과 요약 C·합계 갱신.
- 2026-11-08 후속 #55·#62·#69(`chromite/drivers-oracle-batch`): B-C18·C19 일부 → 있음(결과 요약 B·합계 갱신), A-platform §6 Classpath 없음 → 있음·Maven 비고,
  D-O9·O10 비고(Oracle Cancel Query, RAC). [swing-driver-manager.md](swing-driver-manager.md), [drivers.md](drivers.md) "로컬 파일 우선", [swing-admin-tools.md](swing-admin-tools.md) "Oracle RAC와 쿼리 취소". devel 병합 때 결과 요약 B를 영역 보고서의 지금 행 상태로 다시 세고("수정함"은 있음) 합계를 다시 냄.
- 2026-11-08 4순위 SQL 터미널: B-S43 없음 → 있음(Query > SQL Terminal, [swing-sql-terminal.md](swing-sql-terminal.md)), A-platform §6 SQL Terminal 설정 줄 갱신. 결과 요약은 메인 세션이 다시 셈.
- 2026-11-08 4순위 스크립트 탐색기: C-22·A-C13 없음 → 일부(Scripts 도구 창, 스크립트와 연결 묶기, [swing-scripts-explorer.md](swing-scripts-explorer.md)), B-S38 근거 갱신(일부 그대로). 결과 요약은 메인 세션이 다시 셈.
- 2026-11-08 설정 화면 나머지 2차(`chromite/settings-rest-2`): 남은 키 47개 화면, 효과 없는 키 6개 재판정([swing-options.md](swing-options.md) "남은 키 (2026-11-08 오후)").
  A-platform §6의 해당 줄과 S12 근거 갱신(집계 수는 고치지 않음).
- 2026-11-08 4순위 쿼리 편집기 편의(B6): B-S31·S35·S37 없음 → 있음, B-S28 없음 → 일부, B-S44 일부 → 있음, B-S3·S33·S34 비고 갱신
  ([swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md)). 결과 요약 수는 병합 때 다시 셈.
- 2026-11-08 4순위 연결 칸(`chromite/p4-connection-fields`, [swing-conn-advanced.md](swing-conn-advanced.md)): 공급자 속성 선언, ClickHouse·Databend·TiDB Lake SSL, BigQuery·Snowflake·Spanner·HANA·Firebird·Mimer 칸, 연결 설명.
  D-P3·S4·S5·O7과 번들 줄 9개 갱신, B-C2·C4·C8 비고 갱신. 결과 요약 수는 고치지 않음(공통 규칙: 메인 세션이 다시 셈).
- 2026-11-08 4순위 B2 연결 수명 주기([connection-lifecycle.md](connection-lifecycle.md)): A-S8·S10·S11(조용히 끊김) 수정, A-C4·A-C7·A-C8·A-C15·A-U3 → 있음, A-S2 → 일부,
  B-S16 → 있음, B-C15 → 일부, D-K4·K5 수정. 닫기 경로 전수 점검(절전 닫기·깨어남 다시 초기화의 무확인 롤백을 고침).
- 2026-11-08 4순위 연결 도구(`chromite/p4-connection-tools`, [swing-conn-advanced.md](swing-conn-advanced.md), [platform-startup.md](platform-startup.md)): A-S9·S12·S13 수정함, A §6 Network Profiles·General 비고, B-C6·C9·C12·C21, C-51·52 행 갱신. 결과 요약 수는 고치지 않음(메인 세션이 다시 셈).
- 2026-11-08 집계 다시 셈(`chromite/audit-recount`): 네 영역 보고서의 모든 행을 devel #165 코드와 대조해 낡은 상태를 고치고(A 12줄(집계 대상 3줄), B 8줄, C 3줄, D 7줄), 결과 요약을 행 상태로 다시 셈. 우선순위를 남은 빈자리만 사용자 가치 순으로 다시 씀(고친 1~3순위 표는 지움, 기록은 영역 보고서와 이 변경 이력).
- 2026-11-08 5순위 스크립트 자동 저장(`chromite/script-autosave`, [swing-query-window-recovery.md](swing-query-window-recovery.md)): B-S38 일부 → 있음, A-S17 없음 → 있음,
  C-22 근거 갱신(연결별 최근 스크립트, 일부 그대로). #166 집계에 두 행의 변화만 더함(A 있음 +1·없음 −1, B 있음 +1·일부 −1, 합계 같이).
  남은 빈자리 상위 목록의 2번(B-S38·A-S17·C-22)을 빼고 번호를 당김, C-22 나머지는 "그다음 > 탐색기"로.
- 2026-11-08 5순위 결과에서 SQL 만들기(`chromite/sql-from-results`, [swing-result-generate-sql.md](swing-result-generate-sql.md)): B-S41 일부 → 있음.
  집계에 한 행의 변화만 더함(B 있음 +1·일부 −1, 합계 같이). 남은 빈자리 상위 목록의 4번(B-S41)을 빼고 번호를 당김.
- 2026-11-08 5순위 값 편집기 나머지(`chromite/value-editors-rest`, [swing-value-editors.md](swing-value-editors.md)): B-R14 근거 갱신(일부 그대로), D-P28 일부 → 있음,
  D-M18 비고, A-platform §6 Dictionaries 줄 일부(§6 줄 단위 집계만, A 영역 수는 그대로). 집계에 한 행의 변화만 더함(D 있음 +1·일부 −1, 합계 같이).
  상위 목록 4번의 남은 것을 고침(커서 보기·Oracle 객체 형식).
- 2026-11-08 모델 DDL 수정과 연결 제한(`chromite/model-ddl-fixes`, [swing-conn-advanced.md](swing-conn-advanced.md) "연결별 제한과 연결 잠금",
  [model-fixes.md](model-fixes.md) "모델 DDL 수정"): B-C13 일부 → 있음, B-E2 비고. 집계에 한 행의 변화만 더함(B 있음 +1·일부 −1, 합계 같이).
  남은 빈자리 상위 목록의 10번(B-C13)을 빼고 번호를 당김.
- 2026-11-08 데이터 전송 작업과 SQL 스크립트 작업(`chromite/transfer-tasks`, [swing-database-tasks.md](swing-database-tasks.md)): C-39·C-41 없음 → 있음,
  C-43 근거 갱신(일부 그대로), B-E12 조용히 끊김 → 수정함(있음으로 셈). 집계에 이 행들의 변화만 더함(B 있음 +1·조용히 끊김 −1, C 있음 +2·없음 −2,
  합계 같이). 남은 조용히 끊김이 0건이 됨. 상위 목록 5번의 상태·남은 것을 고침.
- 2026-11-08 실행 중 커밋 방식 전환(`chromite/commit-mode-toggle`, [transactions.md](transactions.md) "커밋 방식 전환"): B-S18 없음 → 있음, 상위 목록 1번의 상태를 고침. 집계는 고치지 않음(합치는 쪽에서 다시 셈).
- 2026-11-08 5순위 설정 내보내기·가져오기(`chromite/settings-export-import`, [settings-transfer.md](settings-transfer.md)): A-C14 일부 → 있음.
  집계에 한 행의 변화만 더함(A 있음 +1·일부 −1, 합계 같이). 남은 빈자리 상위 목록의 9번(A-C14)을 빼고 번호를 당김.
- 2026-11-08 Query Manager 도구 창(`chromite/query-manager-view`, [swing-query-manager.md](swing-query-manager.md)): A-C6·B-S26 일부 → 있음.
  집계에 이 행들의 변화만 더함(A 있음 +1·일부 −1, B 있음 +1·일부 −1, 합계 같이). 상위 목록 10번의 상태·남은 것을 고침.
- 2026-11-08 5순위 권한 세부와 Altibase 복제(`chromite/privileges-replication`, [swing-security.md](swing-security.md), [altibase.md](altibase.md)): D-P10·D-M5 일부 → 있음,
  D-A7 없음 → 있음. 집계에 이 행들의 변화만 더함(D 있음 +3·일부 −2·없음 −1, 합계 같이). 상위 목록 12번의 상태·남은 것을 고침.
  집계에 이 행들의 변화만 더함(A 있음 +1·일부 −1, B 있음 +1·일부 −1, 합계 같이). 상위 목록 9번의 상태·남은 것을 고침.
- 2026-11-08 저장한 필터·최근 필터와 가상(계산) 열(`chromite/saved-filters-virtual-columns`, [swing-saved-filters-virtual-columns.md](swing-saved-filters-virtual-columns.md)):
  B-R10·B-R22 일부 → 있음. 집계에 이 행들의 변화만 더함(B 있음 +2·일부 −2, 합계 같이). 상위 목록 9번의 상태·남은 것을 고침.
- 2026-11-08 시작 화면(`chromite/startup-splash`, [branding.md](branding.md) "시작 화면"): A-S15 없음 → 있음. 결과 요약 수는 고치지 않음(메인 세션이 다시 셈).
- 2026-12-15 앱 변경 354: 결과 요약을 네 영역 보고서의 2026-12-15 다시 셈(앱 변경 353)으로 고침(있음 251, 일부 77, 없음 41, 조용히 끊김 2, 의도적 제외 8, 계 379). "남은 빈자리"를 지금 상태로 다시 씀: 조용히 끊김 2건(B-R28, C-43a, 코드로 판단), 만들 것 28개(두 영역에 잡힌 것은 하나로 합침), 결정이 필요한 것 62개, 제외를 제안하는 것 58개. 상위 11 표와 "그다음" 목록은 지움. 영역 보고서의 행 상태는 바꾸지 않음.
- 2026-12-15 앱 변경 367: 사용자 답 "전체 권장대로"를 기록. "결정이 필요한 것"을 "결정한 것"(결과 표)으로, "제외를 제안하는 것"을 "제외한 것"으로 바꿈. 만들 것에 P29~P51을 더하고 병합한 P04(#553)·P05(#551)·P15(#555)·P22(#557)·P13(#556)·P23(#560), 일부 병합한 P06(#550)·P02(#558)를 표시. 남은 빈자리 전부가 제외에 드는 행 31개(A 15, C 7, D 9)를 영역 보고서에서 의도적 제외로 바꾸고 결과 요약을 행 상태로 다시 셈(있음 253, 일부 60, 없음 25, 조용히 끊김 2, 의도적 제외 39, 계 379).
- 2026-12-15 앱 변경 378: #561 뒤 병합된 이관 작업을 반영. 만들 것에 병합한 P19(#562)·P47(#563)·P40(#564)·P08(#566)·P30(#567), 일부 병합한 P01(#565)·P39(#568)을 표시. 결과 요약을 네 영역 보고서의 요약 표로 고침(네 표 모두 행 상태와 같음, 있음 258, 일부 57, 없음 24, 조용히 끊김 1, 의도적 제외 39, 계 379). B-R28이 없음이 되어 조용히 끊김은 C-43a 1건.
- 2026-12-15 앱 변경 377(`chromite/network-ip-preference`): P39에 선호 IP 주소를 더하고 IP 스택은 시작 인수로만 정한다고 적음. A-S13이 수정함 → 일부. 앱 변경 379(#572)의 A-U6 일부 → 있음이 이 표에 아직 없어 함께 반영: 결과 요약 A는 있음 39, 일부 7(합계 있음 258, 일부 57).
