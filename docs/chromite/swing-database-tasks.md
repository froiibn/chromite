# 저장된 작업(Database Tasks)과 네이티브 클라이언트 스크립트 실행

## 목적

- **Database Tasks 보기**: 백업·복원·스크립트 실행 설정을 작업으로 저장해 두고 다시 돌린다. 저장한 작업의 목록, 실행, 편집, 삭제, 마지막 결과와 로그를
  한 도구 창에서 본다. SWT의 Database Tasks 보기(`DatabaseTasksView`)에서 매일 쓰는 부분이다(swt-parity C-43).
- **네이티브 클라이언트로 스크립트 실행**: SQL 스크립트 파일을 DB의 명령줄 클라이언트(`psql`, `mysql`/`mariadb`, `sqlplus`)로 실행한다.
  큰 덤프 파일이나 클라이언트 전용 명령(`\copy`, `SOURCE`, `@file`)이 든 스크립트를 쿼리 창이 아니라 그 도구로 돌릴 때 쓴다
  (swt-parity C-23, C-47, P21, M15, O22).
- **연결 편집기의 로컬 클라이언트**: 도구의 클라이언트 폴더를 연결 설정에서 고른다. 전에는 백업·복원 대화상자에서만 정할 수 있었다(follow-up 27).
- **데이터 전송 작업**: 데이터 내보내기·가져오기·테이블 복사 마법사의 설정(원본, 대상, 매핑, 설정)을 작업으로 저장하고, Database Tasks에서
  실행·편집(마법사를 그 설정으로 다시 엶)·삭제한다. SWT에서 저장한 데이터 전송 작업도 같은 마법사로 열린다(swt-parity C-39, C-43, B-E12).
- **SQL 스크립트 작업**: 여러 SQL 스크립트 파일을 연결에서 순서대로 실행하는 작업, 연결마다 시작할 DB·스키마, 첫 오류에서 멈춤. 수동 커밋 세션의 트랜잭션은 묻지 않고
  커밋·롤백하지 않는다(swt-parity C-41).

지원 범위: 네이티브 도구는 DB마다 다르다. 이 기능이 다루는 것은 PostgreSQL(`psql`), MySQL·MariaDB(`mysql`/`mariadb`), Oracle(`sqlplus`)의 스크립트 실행과
PostgreSQL·MySQL/MariaDB의 백업·복원([swing-backup-restore.md](swing-backup-restore.md))이다. Chromite가 연결할 수 있는 DB(JDBC로 100개 넘음) 가운데
이 셋만 해당한다. 클라이언트 도구는 사용자가 이 컴퓨터에 설치한 것만 쓰고, Chromite가 내려받거나 설치하지 않는다.

## 사용법

### 네이티브 클라이언트로 스크립트 실행

- Object Explorer에서 PostgreSQL 데이터베이스, MySQL/MariaDB 데이터베이스, Oracle 스키마 또는 Oracle 연결을 오른쪽 클릭 → **Tasks > Run Script with Native Client…**.
  데이터베이스가 하나뿐인 연결 노드에서도 켜진다(Import/Export와 같은 규칙).
- 쿼리 창에서는 **Query > Run with Native Client…**: 저장된 쿼리 창 파일을 그 창의 현재 데이터베이스(PostgreSQL, MySQL/MariaDB)나 스키마(Oracle)에서 실행한다.
  도구는 파일을 읽으므로 저장하지 않은 창은 먼저 저장하라고 알린다(SWT도 편집기의 파일을 넘겼다).
- 대화상자(백업·복원과 같은 틀):
  - **일반**: 실행할 곳, 스크립트 파일. "스크립트는 Chromite와 따로 도구의 새 세션에서 실행되고 쿼리 창의 세션이나 트랜잭션을 쓰지 않는다"는 안내.
  - **옵션**: PostgreSQL "첫 오류에서 멈춤"(`-v ON_ERROR_STOP=1`), MySQL "외래 키 검사 끄기"·"자세한 출력(-v)", Oracle은 안내만(아래).
  - **로컬 클라이언트**: 클라이언트 폴더, 찾아보기, 명령줄 미리 보기. Oracle은 표준 입력으로 보내는 로그온 명령도 보인다(암호는 `******`).
  - **확인**을 누르면 실행 전에 **명령줄과 별도 세션 안내를 보이고 묻는다**(실행 / 취소, 취소가 기본). 실행하면 메시지 페이지에 도구 출력이 줄마다 나온다.
- 커밋은 도구가 원래 하는 대로다: psql과 mysql은 스크립트가 트랜잭션을 시작하지 않으면 문장마다 커밋하고, SQL*Plus는 끝날 때 커밋한다.
  Chromite는 이 세션에 커밋이나 롤백을 하지 않는다.

### 작업으로 저장, Database Tasks 보기

- 백업, 복원, 네이티브 클라이언트로 스크립트 실행 대화상자의 **스크립트 > 작업으로 저장**: 이름을 물은 뒤 지금 설정을 프로젝트의 작업으로 저장한다.
  고른 로컬 클라이언트는 연결의 클라이언트 홈으로도 저장한다(실행할 때와 같음). 그 대화상자에서 다시 저장하면(**작업 저장**) 같은 작업을 고친다.
- **보기 > 데이터베이스 작업**(Database Tasks): 오른쪽 열에서 Query Library와 같은 탭 묶음으로 열린다(처음에는 숨김). 2026-11-08부터 Query Library가 없으면
  Properties의 탭, 둘 다 없으면 Chromite Agent 위에 열린다([swing-frontend.md](swing-frontend.md) "기본 배치: Query Library와 Chromite Agent").
  - 열: 이름, 형식, 연결, 마지막 실행, 마지막 결과(성공 / 실패: 오류 / 취소됨 / 실행 중 / 아직 실행하지 않음), 걸린 시간.
  - 도구 막대·오른쪽 클릭: **실행**, **편집**(두 번 클릭), **마지막 로그 보기**, **삭제**(Delete 키), **새로 고침**(F5). 오른쪽 클릭에만 **복사**(아래 "작업 복사").
  - 실행은 백그라운드로 돌고, 끝나면 행을 다시 읽고 알림(성공 / 실패와 오류)을 띄운다.
  - 네이티브 도구 작업을 실행하면 처리기가 도구를 시작하기 전에 **실제 명령줄을 셸 명령 승인 대화상자로 묻는다**(이번만 실행 / 항상 허용 / 취소, 취소가 기본).
    저장된 설정은 사용자가 방금 입력한 것이 아니기 때문이다([shell-command-approval.md](shell-command-approval.md) "저장된 네이티브 도구 작업").
    취소하면 실행하지 않고 마지막 결과에 "Shell command was not approved…"가 남는다.
  - 네이티브 도구가 아닌 작업(데이터 전송, SQL 스크립트 등)은 이 창이 먼저 "실행할까요?"를 묻는다(취소가 기본). 데이터 전송이 대상 테이블을
    비우거나 다시 만들면, SQL 스크립트 작업이면 어떤 스크립트를 어느 연결에서 돌리는지를 같은 질문에 적는다(아래 두 절).
  - 편집 화면이 없는 형식(예: SWT의 다른 작업 형식)은 실행·삭제만 된다. 오른쪽 클릭 메뉴에 편집이 보이지 않고 도구 막대의 편집 단추는 꺼진다
    (2026-11-17, 앱 변경 #141, [context-menus.md](context-menus.md) "작은 메뉴 5곳").
  - 삭제는 삭제 / 취소로 묻는다(취소가 기본).
  - **일정**(2026-11-12, 앱 변경 #104): 고른 작업을 정해진 시각에 저절로 실행한다(Chromite가 실행 중일 때만). 열 **일정**·**다음 실행**, 마지막 결과의
    "(예약)", 목록 아래 사용 중인 일정 줄. 손 실행이 매번 묻는 확인은 일정을 켤 때 한 번 받는다. 자세한 것은 [task-scheduling.md](task-scheduling.md).
  - 연결에 로컬 클라이언트가 정해져 있지 않은 네이티브 도구 작업은 실행하지 않고 어디서 정하는지 알린다(아래 "로컬 클라이언트를 정하지 않으면").

### 연결 편집기의 로컬 클라이언트

- 연결 편집 > 옵션 >> > **연결 속성**의 **로컬 클라이언트**: 이 드라이버의 로컬 클라이언트 폴더 목록, 찾아보기로 폴더 더하기,
  "(정하지 않음)". 저장한 값이 이 컴퓨터에 없으면 "(이 컴퓨터에 없음)"으로 남겨 두고 바꾸지 않는다.
- 네이티브 클라이언트가 있는 드라이버(드라이버 공급자가 클라이언트를 찾거나 드라이버에 클라이언트 위치가 있는 것: PostgreSQL, MySQL/MariaDB, Oracle 등)에서만 보인다.
- 백업·복원, 스크립트 실행, 저장된 작업, Chromite Agent의 `dumpDatabase`·`restoreDump`가 모두 이 값(`clientHomeId`)을 쓴다.

### 데이터 전송 작업

- **작업으로 저장**: 데이터 내보내기, 데이터 가져오기, 테이블 복사(개체 탐색기 > 작업, 결과 표의 내보내기, `@export` 명령) 마법사의
  아래 왼쪽 단추. 마침처럼 모든 단계를 떠나 설정을 만들지만 실행하지 않고, 이름을 물은 뒤 프로젝트의 작업으로 저장한다.
  - 저장하는 것: 원본(테이블·뷰 또는 쿼리), 대상(파일 형식·형식 속성·출력 폴더·파일 이름 패턴 등, 또는 대상 연결·스키마), 테이블·열 매핑
    (대상 이름, 새로 만들기·기존·다시 만들기·건너뛰기, 새 열의 형식), 넣기 설정(비우기, 트랜잭션·커밋 간격, 여러 행 INSERT 등).
  - 저장할 때는 실행 확인(테이블 비우기 확인)을 묻지 않고, Export Data…의 기본값(폴더, 형식)도 바꾸지 않는다. 실행할 때 묻는다(아래).
  - 한 번 저장하거나 작업에서 연 마법사의 단추는 **작업 저장**이 되어 같은 작업을 고친다(이름도 바꿀 수 있음). 제목 끝에 작업 이름이 붙는다.
  - 결과 표의 필터나 정렬이 걸린 결과는 저장할 수 없다(단추가 꺼지고 도구 설명이 이유를 말함). 모델이 필터를 저장하지만 다시 읽지 않아
    작업이 다른 행을 내보내게 되기 때문이다.
- **Database Tasks**에서:
  - **실행**: "실행할까요?"(실행 / 취소, 취소가 기본). 대상 테이블을 비우는 작업이면 "넣기 전에 다음 대상 테이블을 비웁니다: 이름…", 다시 만드는 매핑이 있으면
    그 테이블 이름을 대상(연결 / 데이터베이스 / 스키마)과 함께 보이고 경고 아이콘으로 묻는다. 이미 돌고 있으면(예약 실행 포함) 실행할 수 없다. 실행은 모델의 처리기가 하고 마지막 결과·로그·알림은 다른 작업과 같다.
  - **편집**: 작업의 설정을 모델이 읽은 뒤(원본·대상 객체를 찾으므로 연결함) 그 작업의 마법사를 연다. 파일 원본이면 데이터 가져오기,
    아니면 데이터 내보내기(파일) 또는 테이블 복사(데이터베이스). 마침은 그 설정으로 실행하고, 작업 저장은 같은 작업을 고친다.
    - 내보내기: 작업의 테이블이 체크된 채 같은 스키마의 다른 테이블·뷰도 목록에 나온다. 형식·형식 속성·출력 칸이 작업의 값이다.
      쿼리 작업은 쿼리 페이지로 열리고 저장한 카탈로그·스키마에서 다시 실행한다.
    - 테이블 복사: 대상 단계에 작업의 연결·데이터베이스·스키마가 골라져 있고, 매핑 단계에 작업의 매핑(대상 이름·형식·다시 만들기)이 그대로 보인다.
      다른 대상이나 원본을 고르면 처음 열 때처럼 다시 매핑한다.
    - 가져오기: 파일·형식·형식 설정·넣기 설정이 작업의 값이다. 대상 테이블이 있으면 그 테이블로, 아직 없는 새 테이블이면 첫 단계에 그 스키마와
      이름이 골라진 채 열린다. 열 매핑은 파일을 읽을 때 다시 만들고 작업의 열 선택(건너뛰기, 대상 열, 새 열의 이름·형식)을 그 위에 적용한다.
    - 이 마법사들이 보여 주지 않는 작업(여러 파일 가져오기, 다른 원본 종류)은 "이 창이 보여 주지 않는 방식"이라고 알리고 열지 않는다. 실행·삭제는 된다.
  - **삭제**: 다른 작업과 같다(삭제 / 취소, 취소가 기본).
- **SWT에서 저장한 작업**: 저장 형식이 같아 목록에 나오고 위와 같이 실행·편집·삭제된다. SWT 작업의 "끝나면 테이블 열기"(Swing 마법사는 끔)는
  그 테이블을 개체 탐색기에서 고르고 Object Details를 연다(F7과 같은 문서, 2026-12-05부터. 그 전에는 고르기만 했고 2026-11-08 전에는 아무 일도
  하지 않음, swt-parity B-E12). SWT 작업의 데이터 형식 프로필(2026-11-08부터)과 내보낸 뒤 명령(2026-12-15부터)은 마법사의 칸에 들어오고
  그 칸대로 저장된다([swing-data-transfer.md](swing-data-transfer.md) "고급 옵션", "끝나면 명령 실행").
- 연결 열: 내보내기·복사는 원본 연결, 가져오기는 대상 연결(저장된 설정에서 읽음, 연결하지 않음).

### SQL 스크립트 작업

- **새 SQL 스크립트 작업**: Database Tasks 도구 막대와 오른쪽 클릭 메뉴. 대화상자에서 정하는 것:
  - 이름, 연결(목록, 위의 콤보에서 골라 추가), 스크립트 파일(파일 추가, 제거, 위로·아래로; 이 순서로 실행).
  - 목록에서 고른 연결의 **데이터베이스**와 **스키마**(목록 아래 두 칸, Query Library 머리말과 같은 칸). 비우면 연결의 기본값이다. 정한 값은 목록의 연결 이름 옆에
    보인다("ms (chr_742_b)"). 연결이 쓰지 않는 칸은 꺼진다(SQL Server의 스키마 등).
  - **첫 오류에서 멈춤**(기본 켬): 스크립트 안의 오류에서 멈추고 다음 스크립트도 실행하지 않는다. 끄면 오류 문장을 건너뛰고 계속한다.
    건너뛴 오류는 작업 로그에 문장(첫 줄)과 서버 오류로 남고, 스크립트 끝에 실패한 문장 수(`Script executed with errors: N statement(s) failed,
    errors ignored`)가 남는다. 실행은 성공으로 끝나고 실행 결과 글 맨 앞에 "무시한 오류: N"이 온다(아래 "건너뛴 오류").
  - **문장마다 커밋(자동 커밋)**(기본 끔): SWT의 같은 옵션. 켜면 수동 커밋 연결에서도 문장마다 커밋한다(사용자가 고른 것).
  - **쿼리 결과를 작업 로그에 쓰기**(기본 끔).
  - 저장(기본 단추, 실행하지 않음) / 취소. 편집…은 같은 대화상자로 작업을 연다(연결하지 않음).
- 실행(Database Tasks의 실행): 확인에 스크립트 목록과 연결, 연결마다 시작할 DB를 보인다(취소가 기본). 각 스크립트를 연결마다 연 **작업 자신의 세션**에서 그
  DB·스키마부터 차례로 실행한다(아래 "스크립트가 도는 세션과 DB"). 쿼리 창과 주 세션은 움직이지 않는다.
  - 단일 연결 연결과 내장 DB는 연결의 하나뿐인 세션에서 실행한다. 그 세션이 작업에도 연결에도 정하지 않은 DB에 있으면 실행하지 않는다: "스크립트를 실행하지 않았습니다: 연결 my에는 세션이 하나뿐이고 지금 db_b에 있습니다.
    작업에서 데이터베이스를 고르거나 연결에 기본 데이터베이스를 정하십시오."
  - DB·스키마를 쓸 수 없으면 아무 연결에도 아무것도 보내지 않고 실패로 남긴다: "스크립트를 실행하지 않았습니다: 연결 'pg'에서 데이터베이스 'x'을(를) 찾을 수 없습니다."
  - 세션의 커밋 방식을 바꾸지 않는다. 작업의 세션은 연결 설정의 커밋 방식으로 열린다. 자동 커밋 세션은 문장마다 커밋된다.
  - 열린 트랜잭션: 같은 작업의 지난 실행이 열어 둔 트랜잭션이 있거나, 세션이 하나뿐인 연결의 세션에 열린 트랜잭션이 있으면 실행하기 전에 **커밋 / 롤백 / 취소**를 묻는다(취소가
    기본, 취소하면 실행하지 않고 마지막 결과가 "취소됨"). 끝나면(오류로 멈춰도) 스크립트가 남긴 트랜잭션에 대해 **커밋 / 롤백 / 열어 두기**를 묻는다(열어 두기가 기본).
    열어 둔 트랜잭션은 도구 > 열린 트랜잭션, 유휴 트랜잭션 알림, 연결 끊기 질문이 보인다. 고른 답은 작업 로그에 남는다.
    수동 커밋 세션의 트랜잭션과, 자동 커밋 세션에서 `BEGIN TRAN`·`BEGIN`·`START TRANSACTION`으로 열고 끝내지 않은 트랜잭션 모두다(아래 "열린 트랜잭션 찾기").
  - Chromite는 묻지 않고 커밋하거나 롤백하지 않는다. SWT는 끝에 커밋하고 오류면 롤백했다(아래 "설계 결정").
  - 읽기 전용 연결(2026-12-05, 앱 변경 234): 데이터나 개체를 바꾸는 문장은 보내지 않고 그 문장만 거절한다(쿼리 창과 같은 판단과 글). 읽는 문장은 실행된다.
    거절은 그 문장의 오류라 "첫 오류에서 멈춤"이면 거기서 멈추고, 거절이 있으면 작업은 실패로 끝난다. 작업 로그에 거절한 문장이 남는다
    ([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "SQL 스크립트 작업의 읽기 전용 연결").
  - 실패하면 마지막 결과, 알림, 실행 기록에 까닭과 스크립트 파일이 남는다: "실패: SQL 오류 [208] [S0002]: Invalid object name 'x'. (…/b.sql)"(아래 "실패의 까닭").

### 작업 복사

- Database Tasks에서 작업을 오른쪽 클릭 → **복사…**(한국어 "복사"): 새 이름을 묻는다(처음 값은 원래 이름). 같은 이름의 작업이 있으면 알리고 다시 묻는다.
- 새 작업은 원래 작업의 형식·설명·폴더와 설정 전체(작업 변수·묻기 설정·실행 문맥 포함)를 깊은 복사로 가진다. 일정은 복사하지 않는다.
- 만든 뒤 새 작업을 목록에서 고르고, 편집 화면이 있는 형식이면 그 편집을 연다(SWT의 Copy task와 같음). 편집을 취소해도 복사본은 남는다.
- 모든 작업 형식에서 켜진다(편집 화면이 없는 형식도 복사한 뒤 실행·삭제할 수 있다).

### 작업 변수

SWT 제품의 작업 설정 마법사는 데이터 내보내기·SQL 스크립트 작업에 작업 변수(`taskVariables`), "실행 때 변수 묻기"(`promptTaskVariables`), 실행 문맥
(`taskContext`: 기본 카탈로그·스키마)을 설정 옆에 저장했다. Swing은 작업 변수를 편집 화면에서 고친다. 묻기 설정과 실행 문맥은 넣는 화면이 없고
SWT 제품이나 손으로 고친 작업 파일에서 온다.

- **변수 편집**(2026-12-15, 앱 변경 385):
  - SQL 스크립트 작업 대화상자의 **변수** 표(이름 / 값, 추가 / 제거). 저장할 때 표의 변수가 작업에 저장된다(표가 비면 변수를 지움).
  - 데이터 내보내기 마법사의 **변수…** 단추(한국어 "변수", 작업 저장 옆): 저장된 작업을 고칠 때만 보인다. 작은 대화상자(이름 / 값, 추가 / 제거,
    확인 / 취소)에서 고친 값은 **작업 저장**에서 저장된다(SWT와 같음). 가져오기·테이블 복사는 작업 변수를 쓰지 않아 단추가 없다.
  - 이름이 비었거나 같은 이름이 두 번 있으면 알리고 저장하지 않는다. 고치지 않은 값은 원래 값(숫자 등)으로 남는다.
  - "실행 때 변수 묻기" 칸은 두지 않는다. 실행 때 묻지 않기로 했기 때문이다(사용자 결정 D45).
- **편집해 저장해도 남는다.** 데이터 전송 마법사의 작업 저장과 SQL 스크립트 작업 대화상자의 저장은 묻기 설정과 실행 문맥을 그대로 두고,
  변수는 위 편집에서 고친 것만 바뀐다.
- **매개변수가 있는 쿼리의 내보내기는 값도 함께 저장한다**(2026-12-27, 작업 895). 결과 표의 내보내기 마법사에서 **작업으로 저장**을 누르면 그 결과가 나온 값이 작업
  변수가 된다: 매개변수 대화상자에 친 값, 스크립트의 `@set` 변수, Query Library 쿼리의 값. 전에는 쿼리의 원문(`:이름`)만 저장되어 실행이 NULL로 읽었다.
  - 값은 SQL 글자다. 쿼리 창에서 친 값은 친 그대로, Query Library의 값은 서버의 리터럴로 저장한다(글자 `'O''Brien'`, 날짜 `DATE '2026-11-06'`,
    SQL Server는 `CAST('2026-11-06' AS date)`, SQLite는 드라이버가 바인딩하는 밀리초).
  - 상대 날짜([swing-query-library.md](swing-query-library.md) "상대 날짜")는 리터럴 안에 중괄호로 저장한다: `DATE '{first day of last month}'`. 돌 때마다 중괄호가 그날의 날짜로 바뀐다
    (`RelativeDate.resolveMarks`). 변수… 단추와 SQL 스크립트 작업의 변수 표에서 직접 써도 된다. 변수에는 형식이 없어 중괄호 없는 `yesterday`는 그냥 글자다.
  - 이미 있는 작업 변수는 바꾸지 않는다. 변수… 단추에서 고친 값이 남는다.
  - 대화상자에서 "무시"를 고른 쿼리는 매개변수가 아니라고 한 표식(`:이름`)이 그대로 값이 되어, 실행이 같은 글을 보낸다.
  - 연결의 변수(`${database}`, `${user}` 등)로 채워진 값은 저장하지 않는다. 실행이 그 연결에서 다시 찾는다.
  - **값은 평문이다.** 다른 작업 변수와 같이 작업 파일(`tasks.json`)과 변수 화면에 그대로 보인다. 비밀로 해야 할 값을 매개변수로 쓰는 쿼리는 작업으로 저장하지 않는다.
- **값이 없는 매개변수**(2026-12-27, 작업 895): 손 실행이든 예약 실행이든 실패하고 까닭에 그 이름이 나온다("매개변수에 값이 없습니다: :minimum. 작업의 변수에 값을
  넣으십시오."). 전에는 조용히 NULL이 들어가 `WHERE id > NULL`이 0행짜리 파일을 "성공"으로 남기고, 스크립트의 `INSERT`는 NULL을 넣었다.
  - 값은 쿼리 창과 같은 곳에서 찾는다: 작업 변수, 스크립트의 `@set`(`@include`한 파일은 바깥 스크립트의 변수도), 연결의 변수와 시스템·환경
    변수. 그래서 `:username`처럼 환경 변수와 이름이 같은 매개변수는 값을 넣지 않아도 실패하지 않고, 쿼리 창과 똑같이 그 값으로 돈다.
  - 값을 비워 둔 변수는 값이 있는 것이고 NULL이다. 주석 안의 `${이름}`은 값이 없어도 된다. 문자열 안의 `${이름}`은 값이 있어야 한다.
  - SQL 스크립트 작업은 그 문장을 보내지 않는다. "오류를 무시하고 계속"이면 나머지 문장은 실행하지만 작업은 실패로 끝난다(읽기 전용 거절과 같음).
- **실행은 저장된 값으로 돈다.** SQL 스크립트 작업의 `${이름}`은 저장된 변수 값으로 바뀌고(SQL 스크립트 처리기), 내보내기의 쿼리 원본도 같은 변수를 받는다.
  데이터 전송 원본은 실행 문맥의 카탈로그·스키마에서 돈다. "실행 때 변수 묻기"가 켜져 있어도 묻지 않는다(손 실행, 최근 작업 메뉴, 예약 실행 모두).
- **작업 로그에 남긴다**(2026-12-15, 앱 변경 385): 변수가 있는 작업은 실행 처음(처리기 시작 전)에 한 줄을 남긴다.
  - `Task variables used with their stored values: chr_v, chr_other`(한국어 "저장된 값으로 쓴 작업 변수: …").
  - 묻기 설정이 켜진 작업은 `Task variables used with their stored values, not asked (the task is set to ask before a run): …`
    (한국어 "묻지 않고 저장된 값으로 쓴 작업 변수(작업은 실행 전에 묻도록 저장됨): …").
  - 이름만 적고 값은 적지 않는다. 작업 변수에는 비밀 값 표시가 없어 어느 값이든 비밀번호일 수 있기 때문이다. 바뀐 뒤의 문장은 지금처럼 로그에 남는다.
  - 다른 작업을 품은 작업이면 그 작업의 변수는 `이름: `을 앞에 붙여 따로 적는다.

### 최근 작업

- **도구 > 최근 작업**(Recent Tasks, 2026-12-15, 앱 변경 385): 마지막으로 실행한 작업 5개, 최근에 실행한 것부터. 항목은 `1 이름`(번호가 니모닉),
  도구 설명은 작업 형식. 아직 실행하지 않은 작업은 나오지 않고, 하나도 없으면 메뉴가 꺼진다. 도구 메뉴를 열 때마다 다시 채우므로 새 실행·삭제가 바로 보인다.
- 고르면 Database Tasks의 **실행**과 같은 길로 돈다: 같은 확인(취소가 기본), 읽기 전용·연결 형식 제한, 네이티브 도구의 명령 승인, 작업 로그와 변수 줄,
  끝나면 알림과 완료 소리. Database Tasks 창이 숨어 있어도 되고 알림은 주 창에 뜬다. 실행 중인 작업은 꺼진다.

## 구조

| 위치 | 내용 |
|---|---|
| `model` `runtime/ui/UIServiceShellCommands` | `getTaskScope(DBTTask)`: 저장된 작업의 승인 범위(`task:<프로젝트 경로>\|<작업 ID>`) |
| `model` `messages/ModelMessages` | 승인 문맥 `model_shell_command_context_task`, `model_shell_command_event_saved_task`(영어·한국어) |
| `tasks.native` `AbstractNativeToolHandler` | `executeProcess`: 임시가 아닌 작업이면 시작 전에 실제 명령줄을 승인받음(`approveSavedTaskCommand`), 거절하면 `InterruptedException` |
| `ext.oracle` `tasks/OracleScriptExecuteHandler` | `sqlplus /nolog`로 시작하고 로그온 명령을 표준 입력으로 보냄(`getLogonScript`). 암호가 명령줄에 없음 |
| `model.admin` `nativetool/NativeBackupRestore` | 스크립트 실행(`isScriptSupported`, `getScriptToolName`, `createScriptSettings`, 작업 형식, 명령줄, `getStandardInputPreview`), 저장된 작업(`isEditableTaskType`, `isNativeToolTask`, `loadTaskSettings`, `getTaskTarget`, `getTaskConnection`, `saveTask`), 로컬 클라이언트(`hasNativeClients`, `addLocalClient`, `findConnectionClient`) |
| `ui.swing` `NativeBackupRestoreDialog` | 스크립트 방식(세 번째 방식), 실행 전 확인(`confirmRun`), 작업으로 저장·작업 저장(`saveAsTask`), 저장된 작업 열기(`openTask`, `applySettings`) |
| `ui.swing` `BackupRestoreCommands` | Run Script with Native Client…(Object Explorer), Run with Native Client…(쿼리 창, `findEditorTarget`) |
| `ui.swing` `ObjectExplorerPanel` | Tasks 메뉴 항목, 대상(`getScriptTarget`) |
| `ui.swing` `MainFrame` | Database Tasks 도구 창(`databaseTasks`), Query 메뉴 항목, 도구 > 최근 작업(도구 메뉴를 열 때 채움) |
| `ui.swing` `DatabaseTasksPanel` (새) | Database Tasks 도구 창. 2026-11-08 데이터 전송·SQL 스크립트 작업 편집, 새 SQL 스크립트 작업, 실행 확인의 작업 내용. 작업 복사(`copySelected`). 실행 길(`runTask`, 최근 작업 메뉴도 씀), 최근 작업 메뉴 채우기(`fillRecentTasksMenu`), 작업 로그의 변수 줄(`logStoredVariables`, 실행 감시자의 `checkBeforeRun`에서) |
| `ui.swing` `TaskVariablesPanel` (새) | 작업 변수 표(이름 / 값, 추가 / 제거, 검사), 작은 대화상자(`edit`), 작업에 저장(`store`) |
| `ui.swing` `TaskScheduler` | 예약 실행의 `checkBeforeRun`에서도 변수 줄을 남김 |
| `ui.swing` `ConnectionSettingsPanel` | 연결 속성의 로컬 클라이언트 칸 |
| `ui.swing` `internal/DatabaseTasksMessages` (새), `BackupRestoreMessages`, `ConnectionMessages` | 화면 문구(영어·한국어) |
| `model.ai.tools` `NativeBackupTools` | 로컬 클라이언트 안내 문구에 연결 편집기의 칸을 더함 |
| `data.transfer` `tools/transfer/task/DTSavedTasks` (새) | 데이터 전송 작업 저장(`saveTransferTask`, SWT 형식)·읽기(`loadTransferTask`), SQL 스크립트 작업 저장·읽기, 목록용 연결(`findTaskConnection`)·대상 변경(`getTargetChanges`). 고친 작업을 저장할 때 작업 변수·묻기 설정·실행 문맥 보존(`storeTask`, `KEPT_TASK_KEYS`). 내보내는 쿼리의 매개변수 값을 작업 변수로(`collectVariables`) |
| `model.sql` `SQLScriptContext`, `data/SQLQueryDataContainer` | 물을 수 없는 실행의 매개변수 값 찾기와 실패(`assignKnownValues`), 저장할 값(`getScriptValue`, `getParameterValues`) |
| `ui.swing` `QueryParameterBinder` | Query Library의 바인딩한 값을 서버의 SQL 리터럴로(`getParameterSql`) |
| `data.transfer` `tools/sql/SQLScriptExecuteSettings` | 작업의 연결마다 DB·스키마 저장(`getPlace`, `setPlace`), 실제로 시작할 곳(`getStartPlace`) |
| `data.transfer` `tools/sql/SessionPlace` (새) | 세션을 DB·스키마로 옮기고 확인(`apply`), 옮기지 않고 확인(`check`), 되돌리기(`putBack`). Query Library의 `QueryDefaults`도 씀 |
| `ext.postgresql` `PostgreExecutionContext` | `setSearchPath`: 트랜잭션이 없는 수동 커밋 세션에서는 BEGIN 없이 스키마를 바꿈 |
| `registry` `DataSourceDescriptor` | `getStartDefaults`: 연결할 때 주 세션이 있던 DB·스키마(연결의 기본값) |
| `data.transfer` `tools/sql/task/SQLScriptExecuteHandler` | 연결마다 작업의 세션을 열고 닫음(`openSession`, `endSession`), 커밋 방식을 바꾸지 않음, 묻지 않고 커밋·롤백하지 않음, 실행 전·후 열린 트랜잭션 질문 |
| `data.transfer` `internal/DTMessages` | 스크립트 작업의 트랜잭션 질문과 거절 문구(`sql_script_task_*`, 영어·한국어) |
| `ui.swing` `DataTransferWizard` | 작업으로 저장 단추(`saveAsTask`), 편집 중인 작업(`setSavedTask`), `prepareTransfer(run)`, 작업 설정을 진행 페이지와 돌리는 `ReportingSettings`·`loadTaskSettings`. 변수… 단추(`editVariables`, 작업 저장에서 저장) |
| `ui.swing` `DataExportWizard` | 내보내기·복사 작업 편집(`openForTask`, 작업의 값을 `ExportCommand`로), 필터 걸린 쿼리는 저장하지 않음 |
| `ui.swing` `DatabaseCopyPages` | 복사 작업의 설정·매핑을 그대로 씀(`applyTask`), 대상 미리 고르기, 건너뛴 테이블 파이프 되살리기 |
| `ui.swing` `DataImportWizard`, `DataImportTargetPage` | 가져오기 작업 편집(`openForTask`, 열 선택 다시 적용), 새 테이블 이름·스키마 미리 고르기 |
| `ui.swing` `DataTransferObjects` | 저장된 형식 속성을 속성 형식으로 바꾸기(`convertProcessorProperties`) |
| `ui.swing` `SqlScriptTaskDialog` (새) | SQL 스크립트 작업 만들기·고치기, 연결마다 DB·스키마(`QueryLibraryDefaultsPicker`), 변수 표 |
| `ui.swing` `SwingPlatformUI` | `openEntityEditor`: 개체 탐색기에서 그 객체를 고르고 Object Details를 엶(B-E12, `MainFrame.openObjectDetails`) |

작업은 모델의 작업 관리자(`DBTTaskManager`, 프로젝트의 `.chromite/tasks.json`)에 저장되고, 실행 기록과 로그도 모델이 남긴다(`TaskRunJob`, 작업 통계 폴더).
작업 형식은 모델에 이미 있는 것을 그대로 쓴다: `pgDatabaseBackup`, `pgDatabaseRestore`, `pgScriptExecute`, `mysqlDatabaseBackup`, `mysqlDatabaseRestore`,
`mysqlScriptExecute`, `oracleScriptExecute`, 데이터 전송 `dataExport`(내보내기·테이블 복사)·`dataImport`(가져오기), SQL 스크립트 `scriptExecute`.
그래서 SWT에서 저장한 같은 형식의 작업도 편집·실행된다.

## 설계 결정과 이유

- **백업·복원 대화상자에 세 번째 방식으로 넣었다.** 스크립트 실행은 복원처럼 입력 파일을 읽고, 로컬 클라이언트 고르기·명령줄 미리 보기·메시지 페이지·
  pg_restore처럼 모델 처리기를 부르는 경로가 같다. 따로 대화상자를 만들면 같은 코드가 두 벌이 된다. 모델 쪽도 `NativeBackupRestore`에 더했다
  (Chromite Agent 도구와 같은 실행 경로).
- **별도 세션이라는 것을 화면에서 말한다.** 도구는 Chromite의 연결과 상관없이 새로 접속한다. 일반 페이지의 안내와 실행 전 확인에 적어,
  쿼리 창의 열린 트랜잭션과 섞일 것이라고 오해하지 않게 한다. Chromite는 그 세션에 커밋·롤백하지 않는다(트랜잭션 규칙).
- **실행 전 확인에 명령줄을 보인다.** 명령줄은 로컬 클라이언트 페이지에 있는데 사용자가 그 페이지를 열지 않을 수 있다. 확인 대화상자(취소가 기본)가
  실제로 실행할 명령과 표준 입력으로 보내는 것을 보인다. 백업·복원은 전과 같이 묻지 않는다(바뀐 것 없음).
- **SQL*Plus 암호를 명령줄에서 뺐다(근본 원인 수정).** 모델의 Oracle 처리기는 `user/"암호"@url`을 인수로 넘겼다. 이 컴퓨터의 다른 사용자가 프로세스 목록에서
  볼 수 있고, 실행 로그의 가리기(`NativeToolUtils.isSecureString`, 암호로 *끝나는* 인수만 가림)도 이 인수를 가리지 못해 작업 로그에 암호가 남았다.
  SQL*Plus에는 PGPASSWORD·MYSQL_PWD 같은 환경 변수가 없으므로 `sqlplus /nolog`로 시작하고, 스크립트 앞에 표준 입력으로 다음을 보낸다.
  ```
  WHENEVER SQLERROR EXIT FAILURE
  CONNECT user/"암호"@연결 식별자 [AS SYSDBA]
  WHENEVER SQLERROR CONTINUE NONE
  ALTER SESSION SET CURRENT_SCHEMA = "스키마";   -- 스키마에서 실행할 때만
  ```
  로그온이 실패하면 SQL*Plus가 실패 코드로 끝나 스크립트를 세션 없이 실행하지 않게 했다(아래 "남긴 것": 실행해 보지는 못했다).
  이 명령에 쓸 수 없는 사용자 이름, 암호, 주소([quoted-names.md](quoted-names.md))는 거절하고, 그 이유를 미리 보기와 실행 전 검사, 작업의 로그에 보인다.
  이 가운데 하나에 `&`가 있으면 이 명령들을 `SET DEFINE OFF`와 `SET DEFINE ON`으로 감싼다(작업 1351, 같은 문서).
  처리기 자체를 고쳤으므로 대화상자, 저장된 작업, SWT에서 저장한 작업 모두 같다. 스키마를 고르면 그 스키마를 현재 스키마로 정한다(SWT는 스키마를 골라도 무시했다).
- **저장된 네이티브 도구 작업은 실행할 때마다 명령줄 승인을 받는다(#99와 같은 승인).** 작업 설정은 `tasks.json`에 있어 가져온 프로젝트나 다른 사람이 고친
  파일일 수 있다. 승인은 처리기(`AbstractNativeToolHandler`)에서 받으므로 이 창뿐 아니라 작업을 실행하는 모든 경로에 적용된다. 범위는 작업마다(프로젝트 경로 + 작업 ID)이고,
  항상 허용은 [범위, 작업 폴더, 명령] 그대로 기억한다. `${timestamp}`가 든 백업 파일 이름처럼 실행마다 명령이 바뀌면 매번 다시 묻는다(정확한 명령을 승인하는 것이 원칙).
  대화상자와 Chromite Agent 도구가 만든 임시 작업은 묻지 않는다: 사용자가 그 자리에서 설정을 보고(에이전트는 자기 확인 대화상자에서) 실행한다.
- **로컬 클라이언트를 정하지 않으면 저장된 작업을 실행하지 않는다.** 처리기는 연결의 클라이언트 홈이 없으면 찾은 첫 클라이언트를 고르는데, 그것은
  사용자가 고른 것이 아니다. 실행 전에 막고 어디서 정하는지 알린다(`tasks_no_client`).
- **편집은 같은 대화상자로 한다.** 저장된 설정을 모델 설정 객체로 읽어(`loadTaskSettings`, 처리기가 읽는 것과 같은 `loadSettings`) 칸을 채운다. 그 뒤의
  저장은 같은 작업을 고친다(이름도 바꿀 수 있음). 이 화면이 다루지 않는 SWT 설정(백업할 스키마·테이블 고르기, 도구 계정, 추가 인수)은 그대로 저장되지 않으니,
  SWT에서 그런 설정으로 저장한 작업을 여기서 다시 저장하면 그 설정은 빠진다(아래 "남긴 것").
- **삭제는 작업 설정만 지운다.** 모델의 `deleteTaskConfiguration`과 같다(실행 기록 폴더는 SWT처럼 남는다).
- **연결 편집기의 칸은 Connection Properties에 둔다.** SWT는 PostgreSQL·MySQL 연결 페이지의 "로컬 클라이언트" 고르기였다. Swing 연결 대화상자는 DB별 페이지
  대신 공통 탭을 쓰므로, 드라이버에 네이티브 클라이언트가 있을 때만 공통 탭에 한 줄을 더했다. 찾아보기로 더한 폴더는 백업·복원 대화상자와 같은 모델
  코드(`addLocalClient`)로 드라이버의 사용자 위치에 저장한다.

### 데이터 전송 작업

- **저장 형식은 SWT와 같다.** `producers`·`consumers`(노드 직렬화기의 위치), `configuration`(노드 설정 절, 노드·처리기 ID, 고른 처리기의 속성).
  모델의 처리기(`DTTaskHandlerTransfer`)가 그대로 돌리고, SWT 작업과 Swing 작업이 서로 열린다. 다른 점: SWT는 대화상자 설정에서 읽은 노드만
  저장하지만(`DataTransferSettings.saveNodeSettings`는 읽지 않은 노드의 원래 절을 복사), Swing 마법사는 노드 설정을 대화상자 설정에서 읽지 않고
  화면 값을 직접 넣으므로 고른 producer·consumer의 설정 객체를 그대로 저장한다(`DTSavedTasks.saveConfiguration`). 모델 쪽에 둔 이유: 저장·읽기에
  화면이 필요 없고, Chromite Agent 같은 다른 프런트엔드도 같은 코드를 쓸 수 있게.
- **저장은 마침과 같은 설정을 만든다.** 모든 단계를 떠나 `prepareTransfer(false)`로 설정을 만들므로 저장한 작업은 마침이 실행할 것과 같다.
  실행 확인(테이블 비우기)과 Export Data… 기본값 기억은 `run`이 true일 때만 한다. 저장은 아무것도 바꾸지 않고, 실행 확인은 작업을 실행할 때
  Database Tasks가 한다(저장된 JSON에서 비우기·다시 만들기를 읽어 질문에 적음).
- **편집은 같은 마법사를 그 설정으로 연다.** 새 편집 화면을 만들지 않았다. 마법사마다 채우는 방법이 다르다.
  - 파일 내보내기: 작업의 형식·형식 속성·출력·원본 옵션을 `@export` 명령과 같은 `ExportCommand`로 만들어 넘긴다. 이미 있는 길이라 칸이 있는 옵션은
    칸에, 없는 옵션(파일 나누기, 가져오기 크기 등)은 설정에 들어가고, Export Data…의 기본값은 바뀌지 않는다. 그 밖의 SWT 설정(형식 프로필, 끝난 뒤 명령)은
    읽은 출력 설정에서 그대로 옮긴다.
  - 테이블 복사: 모델이 읽은 설정과 매핑을 그대로 복사 단계의 설정으로 쓴다(`DatabaseCopyPages.applyTask`). 다시 매핑하면 작업에서 고친 대상 이름·
    형식·다시 만들기가 사라지기 때문이다. 진행 페이지는 마법사가 만든 설정의 파이프 가져가기(`acquireDataPipe`)로 진행을 알았는데, 읽은 설정은 마법사보다
    먼저 생기므로 같은 하위 클래스(`ReportingSettings`)로 읽고 실행할 때 마법사를 이어 준다(`DTSavedTasks.SettingsFactory`).
  - 가져오기: 마법사는 파일 단계를 떠날 때마다 파일의 열을 읽어 매핑을 새로 만든다. 읽은 매핑을 그대로 쓰면 그 흐름과 어긋나므로, 작업의 열 선택을
    원본 열 이름으로 기억해 두었다가 새 매핑 위에 적용한다.
- **작업 단위 값은 저장할 때 원래 작업에서 옮긴다(앱 변경 355).** 저장은 화면 값으로 상태를 새로 만들어 작업 속성을 통째로 바꾼다. Swing 화면이 다루지 않는
  작업 변수·묻기 설정·실행 문맥이 그 상태에 없어, SWT나 손으로 넣은 값이 알림 없이 사라졌다(데이터 전송·SQL 스크립트 두 저장 길 모두
  `DTSavedTasks.storeTask`). 값마다 화면을 만들지 않고, 저장이 고친 작업의 세 값을 새 상태에 옮긴다(새 상태에 같은 키가 있으면 그것이 이긴다).
  SWT 마법사도 고친 작업의 변수와 문맥을 다시 저장했다(`TaskConfigurationWizard.saveConfigurationToTask`). 네이티브 도구 작업의 저장
  (`NativeBackupRestore.saveTask`)도 속성을 바꾸지만, 그 형식은 변수를 받지 않고(`supportsVariables` 없음) 처리기가 실행 문맥을 읽지 않아 잃는 것이 없다.
- **복사는 SWT의 Copy task를 따른다.** 새 작업에 설정을 깊은 복사하고(설정은 중첩된 맵·목록이라 얕은 복사면 두 작업이 같은 객체를 나눠 가짐) 편집을 연다.
  일정은 옮기지 않는다: 일정까지 복사하면 두 작업이 같은 시각에 돈다. 이름 묻기는 작업으로 저장…과 같은 입력 대화상자다.
- **복사 단계의 건너뛴 테이블.** 전에는 마침에서 건너뛴 테이블의 파이프를 설정에서 지웠다(모델이 그 원본도 읽기 때문). 작업으로 저장한 뒤에도 마법사를
  계속 쓰므로, 지우기 전 파이프를 기억해 단계로 돌아오거나 다시 저장·실행할 때 되살린다.
- **B-E12.** 모델은 새 테이블로 옮긴 뒤 "끝나면 테이블 열기"가 켜져 있으면 객체 편집기를 연다(`openEntityEditor`). Swing에는 객체 편집기가 없어
  디버그 로그만 남겼고, SWT에서 저장한 작업은 이 옵션이 켜져 있어 조용히 아무 일도 하지 않았다. 2026-11-08에는 Swing에서 객체를 여는 가장 가까운
  동작인 개체 탐색기에서 보이기로 바꿨다(오류 탐색기의 "개체 탐색기에서 보기"와 같은 `revealNode`).
  2026-12-05(앱 변경 248)부터는 Swing의 개체 편집기에 해당하는 Object Details가 있으므로, F7과 Ctrl+클릭이 쓰는 같은 길로 연다: 트리에서 노드를
  고른 뒤 `MainFrame.openObjectDetails`(같은 노드의 탭이 열려 있으면 그 탭을 앞으로). 두 번째 문서 화면을 만들지 않는다. 노드를 찾지 못한 객체는
  전과 같이 디버그 로그만 남긴다. 노드 판(`openEntityEditor(DBNNode, pageId)`)도 같고, 페이지 ID(SWT 편집기의 페이지)는 쓰지 않는다. 예약 실행(무인)은
  전과 같이 열지 않고 로그에만 남긴다.

### SQL 스크립트 작업

- **스크립트가 도는 세션과 DB(2026-12-26, 작업 742).** 전에는 SWT와 같이 연결의 주 세션에서, 그 세션이 그때 있던 DB에서 돌았고 작업에는 DB가 없었다. 주 세션은 쿼리
  창의 `USE`, "기본값으로 설정", 다른 작업의 스크립트가 옮긴다. 그래서 같은 예약 작업이 실행마다 다른 DB의 같은 이름 테이블을 바꿀 수 있었고, 스크립트의 `USE`도 주
  세션을 옮긴 채 끝났다.
  - **저장.** `state.dataSources`의 연결 항목에 `database`, `schema`를 더한다. 정하지 않으면 쓰지 않는다. 그래서 DB가 없는 작업은 저장 글자가 같고 예약의 동의도
    그대로다([task-scheduling.md](task-scheduling.md) "동의 지문과 한 번만 묻는 확인"). 작업 가져오기와 복사는 이 값을 그대로 옮긴다.
  - **정하지 않은 DB는 연결의 기본값이다.** 연결할 때 주 세션이 있던 DB·스키마를 기억해 쓴다(`DataSourceDescriptor.getStartDefaults`). 지금 주 세션이 있는 곳이 아니다.
    새 세션을 여는 것만으로는 모자란다: PostgreSQL은 "기본값으로 설정"이 새 세션의 DB도 바꾼다. DB만 정했고 그것이 기본 DB가 아니면 스키마는 그 DB의 기본값이다.
  - **세션은 연결마다 하나다.** 모든 연결의 세션을 열어 확인한 뒤에 첫 문장을 보낸다. 한 연결의 DB가 없으면 다른 연결도 바뀌지 않는다. 한 작업의 스크립트들은 그 세션을 이어
    쓰므로 앞 스크립트의 `USE`와 임시 테이블이 다음 스크립트에 남는다(전과 같음).
  - **스크립트의 롤백은 시작한 스키마를 되돌리지 않는다.** PostgreSQL의 `SET search_path`는 트랜잭션 안에서 보내면 롤백과 함께 되돌아간다. 수동 커밋 세션에서는 드라이버가
    BEGIN을 먼저 보내, 첫 `ROLLBACK` 뒤의 문장이 기본 스키마에서 돌았다. `PostgreExecutionContext.setSearchPath`는 세션에 트랜잭션이 없으면 BEGIN 없이 보낸다. 쿼리 창의 스키마
    선택과 Query Library 머리말도 같은 길이다. 이미 열린 트랜잭션 안에서 바꾸거나 스크립트가 스스로 보낸 `SET search_path`는 그 트랜잭션과 함께 되돌아간다.
  - **끝나면 닫는다.** 트랜잭션이 남았으면 전과 같이 묻고, 열어 두기면 세션을 닫지 않는다(닫으면 롤백된다). 남은 세션은 "SQL script task <이름>"으로 열린 트랜잭션 목록·유휴
    알림·끊기 질문에 보인다. 같은 작업을 다시 실행하면 그 트랜잭션을 먼저 묻고 닫으므로 세션이 쌓이지 않고, 새 세션이 그 잠금을 기다리며 멈추지도 않는다. 예약 실행은
    시작하지 않는다.
  - **세션이 하나뿐인 연결**("단일 연결 사용", SQLite 같은 내장 DB)은 주 세션에서 돈다. 그 세션이 작업의 DB에 있을 때만 돌고, 아니면 옮기지 않고 거절하며 지금 있는 곳과
    작업의 DB를 말한다. 세션은 사용자의 창이 함께 쓰는 것이기 때문이다. 스크립트의 `USE`가 옮긴 세션은 끝날 때 있던 곳으로 되돌린다.
  - **세션이 어디 있는지는 서버의 답이 정한다(2026-12-29, 작업 1219).** 26.5.0까지는 모델이 서버에서 읽은 DB가 다르더라도 JDBC 드라이버의 답이 같으면 통과했다. MySQL 드라이버는 문장으로 보낸 `USE`를
    모르고 전의 DB를 답한다. 그래서 사용자가 쿼리 창에서 `USE B`를 한 뒤에는, A에서 시작해야 하는 작업의 스크립트가 거절되지 않고 B에 썼다. 작업에 DB를 정하지 않아도 그랬다. 이제 드라이버에는 모델이 DB를 모르거나
    일반 JDBC 연결이 스키마 이름을 DB 이름으로 알린 때만 묻는다(`SessionPlace.readDatabase`). 뒤의 것은 수동 커밋 세션에서는 묻지 않고 거절한다. 드라이버가 스키마를 읽으며 트랜잭션을 열 수 있다.
    MySQL·MariaDB·TiDB(방언으로 구분)에서는 드라이버에 묻지 않는다. 세션이 어느 DB에도 있지 않거나(쓰던 DB를 지움) 서버가 답하지 않으면 거절한다. 전에는 드라이버가 기억하던 이름이나 전에 알던 이름으로 통과했다.
    일반 드라이버에 MySQL 프로토콜의 드라이버 파일을 넣은 연결은 다루지 않는다: 모델이 드라이버의 답을 쓰므로 `USE`를 모른다.
    새 세션에서 도는 작업과 Query Library 머리말은 옮긴 뒤 서버의 답을 비교하므로 전에도 맞았다. 다른 제품의 일반 연결은 확인하지 못했다(서버 없음).
  - **하나뿐인 세션이 아무도 정하지 않은 DB에 있으면 거절한다(2026-12-29, 작업 1237).** MySQL 계열은 DB 없이 연결할 수 있다. 그런 연결에서 작업에도 DB를 정하지 않으면 비교할 곳이 없어 그대로 통과했고, 작업은
    사용자가 쿼리 창에서 `USE B`로 옮겨 둔 B에 썼다. 앞에 돈 작업의 `USE A`도 세션을 A에 남긴다: MySQL의 세션은 DB에서 나올 수 없어 되돌릴 수 없다. 이제 첫 문장을 보내기 전에 거절하고 세션이 있는 DB를 말한다
    (`SessionPlace.findUnchosen`). 작업에서 DB를 고르거나 연결에 기본 데이터베이스를 정하면 돈다. 세션이 어느 DB에도 있지 않으면 전과 같이 돌고, DB가 필요한 문장은 서버가 거절한다(오류 1046).
    - 첫 스크립트의 첫 문장이 `USE 이름`이면 그 DB가 작업에 적힌 것이므로 돈다. 앞의 주석은 괜찮다. 그 밖에는 모두 거절한다: `USE`가 둘째 문장이거나 둘째 스크립트에 있음, 이름이 변수(`${db}`), MySQL의 실행 주석(`/*! … */`)이
      있음, "첫 오류에서 멈춤"을 끔(`USE`가 실패하면 다음 문장이 세션이 있던 DB로 간다).
    - 이름을 모두 `db.table`로 쓴 스크립트도 거절한다. 문장을 읽어 알아내려 하지 않는다: 하나라도 놓치면 다시 다른 DB에 쓴다.
    - PostgreSQL에서 연결할 때 있는 스키마가 없으면(`search_path`가 없는 스키마를 가리킴) 스키마에 같은 규칙을 쓴다. 맨 앞의 `SET search_path`는 예외가 아니다.
    - SQL Server의 세션은 항상 어느 DB에 있다. 연결할 때 그 DB를 서버도 드라이버도 말하지 못했으면 기본 DB를 모르는 것이므로 같이 거절한다. 모델이 지금 DB도 모르면 드라이버에 묻는다.
    - 실행 확인은 이런 MySQL 계열 연결에 "(데이터베이스 없음)"을 보인다. 연결하지 않았으면 연결 설정에 DB가 없을 때 그렇게 보이고, URL로 적은 연결은 "(기본 데이터베이스)"다.
    - 남은 것: 작업이 연결의 기본 DB가 아닌 DB만 정하면 그 DB의 기본 스키마를 모르므로, 세션이 그 DB의 다른 스키마에 있어도 돈다.
    - 세션을 새로 여는 보통 연결은 달라지지 않는다. SQLite와 H2도 전과 같다.
- **커밋 방식을 바꾸지 않는다.** SWT 처리기는 자동 커밋을 끄면 `AT_END`(끝에 커밋, 오류면 롤백)로 돌렸고, 자동 커밋 세션에서는 세션을 수동으로 바꿨다가
  되돌리며 JDBC가 커밋했다. 트랜잭션 규칙("세션의 트랜잭션 모드를 바꾸는 기능은 먼저 트랜잭션을 찾아 묻는다, 묻지 않고 커밋·롤백하지 않는다")에 맞게
  세션이 자동 커밋이면 `AUTOCOMMIT`, 수동이면 `NO_COMMIT`로 돌리고, 오류에서 멈춤은 `STOP_COMMIT`(`NO_COMMIT`과 함께면 멈추기만 함)이다.
  처리기 자체를 고쳤으므로 SWT에서 저장한 작업도 같다.
- **"문장마다 커밋"은 남겼다.** SWT 작업의 설정이고 사용자가 고른 커밋이다. 끝낼 트랜잭션이 없을 때만 세션을 자동 커밋으로 바꿨다 되돌린다. 앞 스크립트가
  트랜잭션을 남겼으면 다음 스크립트는 그 안에서 돌고 끝에서 함께 묻는다([transactions.md](transactions.md) "입력한 SET autocommit").
- **열린 트랜잭션 찾기(2026-11-12, 앱 변경 #106).** 데이터 가져오기(`DatabaseTransferConsumer.endOpenTransaction`)와 같은 규칙이다:
  쿼리 관리자의 수동 커밋 기록(`QMUtils.isTransactionActive`) 또는 상태 줄·열린 트랜잭션 목록이 보이는 DB의 답(`QMUtils.getTransactionState(…).isOpen()`,
  [idle-transactions.md](idle-transactions.md) "트랜잭션 상태"). 전에는 앞의 것만 보아 자동 커밋 세션의 명시적 트랜잭션을 놓쳤다(상태 줄은 열림, 질문 없음).
  끝내기는 다른 질문과 같은 공용 경로(`IdleTransactionMonitor.commitOrRollback`)다. 자동 커밋에서는 `COMMIT`/`ROLLBACK` 문장으로 끝내야 한다
  (드라이버가 `commit()`을 거절함, 같은 문서 "커밋·롤백 공용 경로"). 예약 실행은 이 처리기를 바꾸지 않고 작업 예약 쪽에서 실패로 다룬다.
- **연결은 목록이다.** 브리프는 한 연결이지만 SWT 작업은 여러 연결을 저장할 수 있고, 한 개만 받으면 그런 작업을 고쳐 저장할 때 연결이 빠진다.
- **건너뛴 오류(2026-12-06, 앱 변경 267).** "첫 오류에서 멈춤"을 끄면(`SQLScriptErrorHandling.IGNORE`) 실패한 문장의 오류가 작업 로그 어디에도
  없고 작업이 성공으로 끝나, 문장이 실패한 것을 알 수 없었다. 원인: `SQLScriptProcessor.executeSingleQuery`가 무시일 때 오류가 있어도 "계속"을
  돌려주어, `executeScript`에서 오류를 쓰는 분기(`log.warn("Query failed…")`)에 닿지 않았다(죽은 코드라 지웠다). 이제 `executeScript`가 문장마다
  새 오류를 한 번 쓰고(`reportIgnoredError`: 문장 첫 줄과 서버 오류, 포함한 스크립트의 문장은 안쪽 실행이 씀) 스크립트 끝에 실패한 문장 수를 쓴다.
  읽기 전용 연결에서 거절한 문장도 같이 센다(작업은 전처럼 실패로 끝남).
  - **끝 상태는 성공 그대로다.** 작업 실행에는 성공·실패·취소만 있다(`DBTTaskRun.isRunSuccess`, `DBTTaskRunRecord.Status` = RUNNING·SUCCESS·FAILED·
    CANCELED, "경고와 함께 끝남" 같은 상태 없음). 새 상태를 만들지 않고, 사용자가 고른 "오류 무시"가 뜻하는 성공을 두고 실행 결과 글
    (`DBTTaskRunStatus.resultMessage`, 실행 기록의 `extraMessage`) 맨 앞에 "무시한 오류: N"(`DTMessages.sql_script_task_errors_ignored`)을 두고
    통계를 뒤에 붙인다: "무시한 오류: 2, 가져온 행: 1, 수정한 행: 2, 쿼리: 3"(영어 "2 error(s) ignored, rows fetched: 1, …").
  - **수가 맨 앞인 까닭(2026-12-11, 앱 변경 318).** 마지막 결과 칸은 "성공: 결과 글"을 한 줄로 보이고 기본 너비에서 끝을 자른다. 수가 통계 뒤에
    있으면 기본 크기의 창에서 "성공: 가져온 행: 1, 수정"까지만 보여, 오류를 건너뛴 실행이 깨끗한 성공처럼 보였다. 사용자가 놓치면 안 되는 것은 수다.
    영어 문구도 같은 까닭으로 수가 먼저 오는 꼴("{0} error(s) ignored")이다. "errors ignored: 2"를 앞에 두면 기본 너비에서 "Succeeded: errors ignor"까지만
    보여 수가 잘린다. 결과 글을 쓰는 곳은 처리기 하나이고 칸, 도구 설명, 실행 기록이 모두 그 글을 그대로 쓰므로 처리기만 고쳤다. 고치기 전에 저장된
    실행 기록은 옛 순서 그대로다(다시 쓰지 않음).
  - 커밋·롤백은 바꾸지 않았다. 처리기는 `AUTOCOMMIT`·`NO_COMMIT`만 쓰므로 프로세서의 끝 커밋 분기는 작업에서 돌지 않는다.
- **실패의 까닭(2026-12-26, 작업 737).** 실행 기록(`DBTTaskRun.getErrorMessage`)은 처리기가 던진 오류의 글 하나다. 스크립트 작업은 모든 오류를
  "Error executing script '파일'"로 감싸서 기록에 까닭이 없었고, Database Tasks 창은 저장된 호출 기록의 가장 안쪽 원인을 대신 보여 파일과 오류 번호·상태가 없었다
  (Oracle은 드라이버 안쪽 오류의 긴 영어 글이 보였다).
  - **기록의 글(`SQLScriptExecuteHandler.describeFailure`)은 "까닭 (파일)"이다.** `@include`로 포함한 파일에서 났으면 그 파일과 줄이 사이에 있다([swing-query-commands.md](swing-query-commands.md) "`@include`"). 까닭은 서버 오류면 앱의 다른 곳과 같은 글(`SQL 오류 [번호] [상태]: 서버 글`,
    `DBDatabaseException`), 아니면 가장 안쪽 원인의 글(읽기 전용·쓰기 허용 시간의 거절, 파일을 찾지 못함)이다. 연결하지 못한 오류는 그 아래에 네트워크 오류를 한 줄 더 쓴다.
    글만으로 뜻이 없는 파일 오류는 종류를 앞에 붙인다("MalformedInputException: Input length = 1").
  - **까닭이 먼저, 파일이 뒤다.** 표는 첫 줄만 보이고 끝을 자른다(위 "수가 맨 앞인 까닭"과 같음). 파일은 첫 줄 끝에 두고, 까닭에 파일이 이미 있으면 다시 쓰지 않는다.
    거절의 문장은 그대로이고 뒤에 파일만 붙는다. "첫 오류에서 멈춤"을 끈 실행의 결과 글("무시한 오류: N, …")은 바뀌지 않는다.
  - **길이.** 이 창의 실행 기록은 길이 제한이 없다. Query Manager에 남는 작업 기록은 줄 바꿈을 공백으로 바꾸고 1024자에서 자른다
    (`DBTTaskRunRecord.normalizeResultSummary`). 까닭이 앞이라 잘려도 남는다.
  - **창이 보이는 글(`DatabaseTasksPanel.describeError`).** 기록의 글이 원인 하나의 글을 담고 그보다 많이 말하면 기록의 글을 보인다. 아니면 전처럼 가장 안쪽 원인을 보인다:
    네이티브 도구의 기록은 "Error executing process"뿐이다. 원인의 글에 예외 이름만 붙은 글도 더 말하는 것이 없다(작업 883). 데이터 전송과 SQL 도구 작업은 받은 오류를 그대로 던지므로, 서버 오류면 이 창에도 번호와 상태가 보인다.
- **"Node … not found in parent node" 줄(2026-12-06, 앱 변경 267).** `SQLScriptExecuteHandler.readScriptContents`가 스크립트 파일을 먼저 탐색기
  노드로 찾는데(`DBNProject.findNodeByRelativePath`, SWT 작업의 프로젝트 자원 경로), Swing 대화상자는 절대 파일 경로를 저장하므로 찾기가 늘 실패하고
  `DBNModel.findNodeByPath`의 디버그 줄이 남았다. 작업 실행 중에는 `TaskRunJob`이 그 스레드의 로그를 모두 작업 로그로 보내므로(`Log.setLogWriter`,
  스레드별) 디버그 줄도 작업 로그에 들어갔다. 절대 경로는 탐색기에서 찾지 않게 고쳤다(파일은 전처럼 파일 경로로 읽음). 로그 보내기 자체는 바꾸지 않았다.

## upstream 대비 변경점

| 항목 | DBeaver(SWT) | Chromite |
|---|---|---|
| 작업 목록 | Database Tasks 보기(폴더, 범주·형식별 묶기, 만들기 마법사, 작업 변수, 최근 작업 메뉴, 완료 소리) | 한 표(이름, 형식, 연결, 마지막 실행·결과·시간), 실행·편집·복사·로그·삭제. 도구 > 최근 작업(최근 실행 순 5개, SWT는 Database > Tasks에 고친 시각 순). 폴더·묶기 없음 |
| 저장된 네이티브 작업 실행 | 묻지 않고 실행 | 실행할 때 실제 명령줄 승인(이번만 / 항상 허용 / 취소) |
| 로컬 클라이언트 없을 때 | 드라이버의 첫 클라이언트(내려받을 수 있음) | 실행하지 않고 안내 |
| SQL*Plus 로그온 | `user/"암호"@url` 인수 | `/nolog` + 표준 입력 `CONNECT`, 실패하면 종료, 스키마를 현재 스키마로 |
| 스크립트 실행 화면 | 마법사(작업 설정 페이지) + 편집기 "네이티브 클라이언트로 실행"(`sql.executors`) | 백업·복원 대화상자의 스크립트 방식, Query 메뉴 항목, 실행 전 확인 |
| 로컬 클라이언트 고르기 | PostgreSQL·MySQL 연결 페이지 | 연결 속성의 로컬 클라이언트 칸(네이티브 클라이언트가 있는 드라이버) + 대화상자의 로컬 클라이언트 페이지 |
| 데이터 전송 작업 저장·편집 | 작업 설정 마법사(작업 페이지, 작업 변수) | 각 마법사의 작업으로 저장…(이름만 물음), 편집은 같은 마법사. 저장 형식은 같음. 작업 변수는 내보내기 마법사의 변수…와 스크립트 작업 대화상자의 변수 표로 고침. 실행 때 묻지 않고 작업 로그에 쓴 변수 이름을 남김. 폴더 없음 |
| 작업 실행 확인 | 묻지 않음 | 실행 / 취소(취소가 기본), 대상 비우기·다시 만들기와 스크립트 목록을 적음 |
| SQL 스크립트 작업의 커밋 | 자동 커밋을 끄면 끝에 커밋, 오류면 롤백. 자동 커밋 세션은 수동으로 바꿨다 되돌림 | 세션의 커밋 방식을 바꾸지 않음. 쓰는 세션에 열린 트랜잭션(자동 커밋의 명시적 트랜잭션 포함)이 있으면 실행 전·후에 커밋 / 롤백을 물음 |
| SQL 스크립트 작업의 세션 | 연결의 주 세션, 그때 있던 DB | 작업 자신의 세션, 작업에 정한 DB·스키마나 연결의 기본값 |
| SWT 작업의 "끝나면 테이블 열기" | 객체 편집기 | 개체 탐색기에서 그 테이블을 고르고 Object Details를 엶 |

## 확인 (2026-11-08)

같은 빌드의 Swing 제품을 개인 작업 공간(`CHROMITE_DATA`와 `-data`가 스크래치 폴더)으로 한 벌 실행하고, 그 프로세스에 붙인 스크래치 시험 도구가
Swing 부품을 직접 눌렀다(화면 좌표·OS 입력 없음). 한국어(OS 기본)와 `-nl en`. 공용 Docker 컨테이너에 만든 시험 DB `chr_p4_tasks`(PostgreSQL 17, MariaDB 11)만 썼고
끝나고 지웠다. 클라이언트는 D: 드라이브에 푼 PostgreSQL 17.11과 MariaDB 11.8 zip.

| 순서 | 동작 | 결과 |
|---|---|---|
| 1 | 연결 편집 > 연결 속성 > 로컬 클라이언트에서 PostgreSQL 클라이언트 폴더를 고르고 저장 | 연결의 `clientHomeId`가 그 폴더. 다시 열면 그대로 선택됨 |
| 2 | PostgreSQL DB > 네이티브 클라이언트로 스크립트 실행, 확인 | 일반 페이지에 별도 세션 안내. 실행 전 확인에 `psql.exe --host=… --username=postgres --echo-errors chr_p4_tasks < …\pg-ok.sql`, 기본 단추 취소 |
| 3 | 확인에서 취소 | psql을 실행하지 않음(`to_regclass('p4_native')`가 NULL) |
| 4 | 다시 확인 → 실행 | 메시지 페이지에 psql 출력(`CREATE TABLE`, `INSERT 0 2`, `rows_now 2`), 완료. 테이블 행 2개 |
| 5 | 오류가 있는 스크립트, 첫 오류에서 멈춤, 작업으로 저장 | 작업 `pgScriptExecute`, 속성에 `-v ON_ERROR_STOP=1`·입력 파일·DB ID, 암호 없음. Database Tasks에 "아직 실행하지 않음" |
| 6 | Database Tasks > 실행 | 셸 명령 승인 대화상자(프로젝트, 작업, 연결, "저장된 작업 실행", 작업 폴더, 명령), 기본 단추 취소 |
| 7 | 취소 | 실행 안 함, 마지막 결과 "실패: Shell command was not approved …" |
| 8 | 다시 실행 → 이번만 실행 | psql이 둘째 문장에서 멈춤(종료 코드 3), 마지막 결과 "실패: Process failed (exit code = 3) …", 행 3만 들어감(1·2·3). 마지막 로그 보기에 psql 오류 줄 |
| 9 | 편집… | 같은 대화상자가 저장된 파일·옵션으로 열림. 파일과 옵션을 바꾸고 이름을 고쳐 작업 저장 → 같은 작업 ID, 새 이름과 설정 |
| 10 | 삭제… → 취소 / 삭제 | 기본 단추 취소, 취소하면 남고 삭제하면 목록과 `tasks.json`에서 빠짐 |
| 11 | MariaDB 스크립트(`mysql.exe --no-beep -u root … chr_p4_tasks < …`) 실행, 작업으로 저장, 작업 실행 → 항상 허용 | `confirmed_shell_commands.json`에 `task:<작업 공간>\General\|<작업 ID>` 항목. 다시 실행하면 묻지 않음, 성공 |
| 12 | PostgreSQL 백업을 작업으로 저장 → 실행 → 이번만 실행 | `pg_dump.exe … --format=c --file …\pg-task-backup.dump`, 성공, 파일 생김 |
| 13 | 연결의 로컬 클라이언트를 지우고 MariaDB 작업 실행 | 실행하지 않고 "로컬 클라이언트가 정해져 있지 않습니다 …" 안내 |
| 14 | Oracle 스키마 SYSTEM, Oracle 연결(시험용 빈 `sqlplus.exe` 폴더, 실행하지 않음) | 명령줄 `sqlplus.exe /nolog < …\ora.sql`, 표준 입력 미리 보기 `WHENEVER SQLERROR EXIT FAILURE` / `CONNECT system/"******"@//127.0.0.1:51521/FREEPDB1` / `WHENEVER SQLERROR CONTINUE NONE` / (스키마일 때) `ALTER SESSION SET CURRENT_SCHEMA = SYSTEM;` |
| 15 | 쿼리 창: 저장하지 않은 PostgreSQL·MariaDB 창, 저장된 파일을 연 창에서 Query > Run with Native Client… | 저장하지 않은 창은 "먼저 저장하십시오", 대상은 PostgreSQL `chr_p4_tasks`·MariaDB 카탈로그 `chr_p4_tasks`. 파일을 연 창은 그 파일로 대화상자가 열림 |

확인 중 고친 것: 실행을 시작할 때 표 전체를 다시 그려 선택이 풀리던 것(행 갱신으로 바꿈), 마지막 결과가 바깥 오류 "Error executing process"만 보이던 것
(저장된 스택 추적의 가장 안쪽 원인을 보임), 좁은 열에서 결과가 안 보이던 열 순서(이름 다음에 결과), 실행 확인의 명령 칸 높이, 승인 대화상자에
스크립트 파일이 나오지 않던 것(스크립트 실행은 `< 파일`을 붙여 승인).

회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 백업·복원 대화상자(같은 클래스), Chromite Agent `dumpDatabase`·`restoreDump`(같은 모델 클래스,
임시 작업이라 승인 대상 아님), 예전에 저장된 네이티브 도구 작업(이제 실행할 때 승인), Oracle SQL*Plus 작업(로그온 방식이 바뀜, 실행 확인 못 함).

## 확인: 데이터 전송·SQL 스크립트 작업 (2026-11-08)

`chromite/transfer-tasks` 빌드의 Swing 제품을 개인 작업 공간(`CHROMITE_DATA`와 `-data`가 스크래치 폴더)으로 한 벌 실행하고, 그 프로세스에 붙인 스크래치
시험 도구가 Swing 부품을 직접 눌렀다(화면 좌표·OS 입력 없음). `-nl en`과 한국어(OS 기본). 공용 Docker 컨테이너에 만든 시험 DB `chr_transfer_tasks`
(PostgreSQL 17, SQL Server 2022, MariaDB 11)만 썼고 끝나고 지웠다.

| 순서 | 동작 | 결과 |
|---|---|---|
| 1 | PostgreSQL `public.src_a` 데이터 내보내기(CSV), 출력 폴더·패턴을 바꾸고 작업으로 저장… | 작업 `dataExport`: producers(엔티티 ID), consumers, configuration(`DatabaseTransferProducer`, `StreamTransferConsumer` 출력 설정, `processor=stream.csv`, 처리기 속성). 단추가 "작업 저장"으로 바뀜. 목록 연결 열 = 원본 연결 |
| 2 | Database Tasks > 실행 → 취소 / 다시 실행 → 실행 | 질문의 기본 단추 취소, 취소하면 파일 없음. 실행하면 성공, `src_a_task.csv` 생김 |
| 3 | 편집… | "데이터 내보내기 - 작업 이름" 마법사, src_a 체크, 형식 CSV, 폴더·패턴·문자 집합·실패 시 지우기가 작업 값. 패턴을 바꾸고 이름을 바꿔 작업 저장 → 같은 작업 ID에 새 이름·패턴 |
| 4 | SQL Server `dbo.src_a` 테이블 복사 → MariaDB `chr_transfer_tasks`(새 테이블), 작업으로 저장, 실행 | 매핑 `create`, 실행 성공, MariaDB에 3행(한글 값 포함) |
| 5 | 그 작업 편집… | 대상 단계에 MA 연결·데이터베이스가 골라져 있음, 매핑 `existing`(이제 테이블이 있음). 대상 비우기를 켜고 작업 저장 → `truncateBeforeLoad=true` |
| 6 | 다시 실행 | 질문에 "넣기 전에 대상 테이블을 비웁니다", 경고 아이콘, 기본 단추 취소. 실행하면 여전히 3행 |
| 7 | PostgreSQL `tgt.imp`에 CSV 가져오기, `amount` 열을 건너뛰고 작업으로 저장, 실행 | `dataImport`, 매핑 `amount=skip`. 실행 성공, 3행(`amount` 비어 있음) |
| 8 | 그 작업 편집… → 다음 | 파일·형식·넣기 설정이 작업 값, 열 매핑에 `amount → [skip]`이 다시 적용됨 |
| 9 | 데이터베이스 노드에서 가져오기, 새 테이블 `tgt.imp_new`, 저장만(실행 안 함) → 편집… | 첫 단계에 스키마 `tgt`, "새 테이블", 이름 `imp_new`가 골라져 열림. 열 매핑 `create` |
| 10 | SWT 형식으로 만든 복사 작업(PostgreSQL → MariaDB 새 테이블 `src_swt`, "끝나면 테이블 열기" 켜짐) | 목록에 나오고 편집…이 테이블 복사 마법사로 엶(대상·매핑 `create`). 실행 성공, 개체 탐색기에서 `src_swt`가 골라짐(B-E12) |
| 11 | 그 작업을 편집해 마침으로 실행(대상 비우기 켬) | 잘라내기 / 취소 확인(취소가 기본) 뒤 진행 페이지에 행마다 성공·3행(읽은 설정도 진행이 보임) |
| 12 | 새 SQL 스크립트 작업…: 빈 이름으로 저장 | "작업 이름을 입력하십시오" 경고 |
| 13 | 수동 커밋 PostgreSQL 연결에 스크립트 두 개(`CREATE TABLE`+INSERT, INSERT 둘), 저장, 실행 | 실행 질문에 스크립트 순서와 연결, 기본 취소. 끝에 커밋 / 롤백 / 열어 두기(기본 열어 두기) → 커밋 → 1·2·3행이 다른 세션에서 보임. 로그에 "Committed the transaction…" |
| 14 | 주 세션에 INSERT(100)를 해 두고 오류 스크립트 작업 실행 | 실행 전 커밋 / 롤백 / 취소(기본 취소) → 취소: 실행 안 함, 마지막 결과 "취소됨", 트랜잭션 그대로 |
| 15 | 다시 실행 → 실행 전 롤백 | 100 롤백, 첫 스크립트가 INSERT(4) 뒤 오류에서 멈춤, 둘째 스크립트(6) 실행 안 함. 끝 질문 → 롤백 → 4 없음. 결과 "실패: relation "no_such_table" does not exist" |
| 16 | SQL Server·MariaDB 두 연결(자동 커밋)에 스크립트 두 개 | 질문 없이 성공, 두 DB 모두 2행. 편집…이 연결 2개·스크립트·옵션을 보이고, 첫 오류에서 멈춤을 꺼 저장하면 `ignoreErrors=true` |
| 17 | 한국어: 목록 열, 실행 확인(비우기 줄), 편집 마법사 제목·"작업 저장", 저장 이름 질문, 스크립트 대화상자, 실행 전·후 질문 | 모두 한국어. 기본 단추는 영어와 같음(실행 확인 취소, 실행 전 취소, 끝 열어 두기) |

확인 중 고친 것: 트랜잭션 질문 문구가 첫 줄만 보이던 것(속성 파일의 줄바꿈), 스크립트 대화상자의 목록이 한 줄 높이로 줄던 것(목록 행 높이와 두 번 `pack`).

회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 데이터 내보내기·가져오기·테이블 복사 마법사(마침 경로가 `leavePages`·`prepareTransfer(true)`로 바뀜,
복사 단계의 파이프 되살리기), `@export` 명령(같은 `ExportCommand` 길), SWT에서 저장한 SQL 스크립트 작업(이제 끝에 커밋하지 않고 물음), 모델의
`openEntityEditor`를 부르는 곳(데이터 전송 뒤 테이블 열기뿐).

## 스크립트 작업 중의 중단된 트랜잭션 (2026-12-06, 앱 변경 282)

PostgreSQL 수동 커밋 연결에서 "첫 오류에서 멈춤"을 끈 SQL 스크립트 작업은 문장이 실패한 뒤 다음 문장의 25P02를 실행 복구가 묻지 않고 롤백하고 다시 보냈다
(앞의 INSERT가 사라지고 작업은 이어짐). 실행 중 세션이 끊기면 앞 문장의 트랜잭션을 보지 않고 데이터 소스 전체를 다시 연결하고 다시 실행했다.

- 원인: 작업은 스크립트 전체를 세션 하나로 실행하고(`SQLScriptProcessor`), 열린 트랜잭션은 작업이 끝날 때 DB에 묻는다. 실행 중에는 시작 전의 "트랜잭션
  없음" 답이 남아 복구의 멈춤(`TransactionRecoveryGuard`)이 열린 트랜잭션을 보지 못했다.
- 고침: 모델의 `QMUtils.getTransactionState`가 그 답 뒤의 변경·실패한 문장·잠그는 읽기·명시적 BEGIN을 문장 분류로 센다. 작업 코드는 바꾸지 않았다.
- 바뀐 동작: 오류 무시 실행은 이후 문장이 25P02로 실패하고(다시 보내지 않음) 알림 "서버가 트랜잭션을 중단함"이 뜨며, 작업 로그에 "Transaction aborted by the
  server … not rolled back automatically"와 "Script executed with errors. Changes were not committed."가 남는다. 끝 질문은 전처럼 묻는다. 끊긴 세션은
  다시 연결·다시 실행하지 않고 오류로 끝난다. SELECT만 한 작업과 자동 커밋 연결은 전처럼 다시 연결해 다시 실행한다.
- 끝 질문의 커밋 로그(2026-12-06, 둘째): 커밋을 고르면 커밋 직전에 DB에 물어, 서버가 중단한 트랜잭션은 "Not committed: the server rolled back …",
  변경을 쥔 트랜잭션이 없으면(SQL Server `XACT_ABORT`가 이미 롤백) "Nothing to commit …"으로 쓴다. 보내는 것은 그대로 고른 커밋이다.
- 전·후 표, 확인 방법, 남긴 것(끊긴 세션의 끝 질문 등)은 [transactions.md](transactions.md) "실행 중인 작업의 트랜잭션 상태"에 있다. 회귀 테스트는 실행하지 않았다.

## 확인: 자동 커밋 세션의 명시적 트랜잭션 (2026-11-12, 앱 변경 #106)

`chromite/task-defects` 빌드의 앱 한 벌(스크래치 `-data`·`-configuration`·`CHROMITE_DATA`, `-nl en`)에서 앱 안 시험 도구가 저장된 SQL 스크립트 작업을
손으로 실행하고(모델의 작업 실행, 예약 아님) 질문 대화상자의 단추를 눌렀다. 서버의 사실은 다른 세션에서 읽었다. 시험 DB `chr_task_defects`(GCP 테스트 VM).

| 엔진(자동 커밋) | 스크립트 | 고치기 전 | 고친 뒤 |
|---|---|---|---|
| SQL Server | `BEGIN TRAN; INSERT` | 질문 없음. 상태 열림(변경·잠금·명시적), `sys.dm_exec_sessions.open_transaction_count` 1 | 끝 질문. 열어 두기 → 로그 "left open", 서버 1, 상태 열림. 커밋 → 서버 0, 행이 남음. 롤백 → 서버 0, 행 없음 |
| SQL Server | 트랜잭션이 열린 채 `BEGIN TRAN; INSERT; COMMIT` | 실행 전 질문 없음. 스크립트의 `COMMIT`은 안쪽만 끝내 서버 1로 남음(스크립트의 행이 사용자 트랜잭션에 섞임) | 실행 전 질문. 취소 → 실행 안 함, 로그 "Not run", 서버 1. 롤백 → 실행, 끝 질문 없음, 서버 0 |
| PostgreSQL | `BEGIN; INSERT` | 질문 없음. `pg_stat_activity.state` idle in transaction | 끝 질문, 커밋 → idle, 행 남음. `BEGIN; INSERT; COMMIT`은 질문 없음 |
| MariaDB | `START TRANSACTION; INSERT` | 질문 없음. `INNODB_TRX` RUNNING 1행 | 끝 질문, 롤백 → `INNODB_TRX` 행 없음. `START TRANSACTION; …; COMMIT`은 질문 없음 |
| Oracle | `SET TRANSACTION NAME …; INSERT` | 질문 없음, `V$TRANSACTION` 행 없음 | 같음: 드라이버가 자동 커밋 모드에서 문장마다 커밋해 트랜잭션이 남지 않는다(자동 커밋에서 명시적 트랜잭션이 없음) |

수동 커밋 SQL Server 연결의 `INSERT` 스크립트는 고치기 전과 같았다: 끝 질문(열어 두기 → 서버 1), 다시 실행하면 실행 전 질문(커밋) → 끝 질문(커밋) → 서버 0.
연결 Refresh 뒤, 끊었다 다시 연결한 뒤에도 SQL Server `BEGIN TRAN` 스크립트에 끝 질문이 떴다. 질문 뒤 상태(`QMUtils.getTransactionState`, 상태 줄과 열린 트랜잭션
목록이 읽는 값)는 매번 서버와 같았다. 상태 줄과 열린 트랜잭션 목록 화면 자체는 보지 않았다(같은 값을 읽음).

## 확인: 오류 무시로 건너뛴 오류 (2026-12-06, 앱 변경 267)

`chromite/script-task-ignored-errors` 빌드의 앱 한 벌(고치기 전 = `origin/command` 415c4c57ac, 고친 뒤 같은 작업 공간, 스크래치 `-data`·`-configuration`·
`CHROMITE_DATA`, `-nl ko`)에서 앱 안 시험 도구가 저장된 SQL 스크립트 작업을 작업 관리자로 실행했다(Database Tasks의 실행과 같은 길). 끝 질문은 "커밋"을 눌렀다.
표의 행은 다른 세션에서 읽었다. 시험 DB `chr_267`(GCP 테스트 VM, 끝나고 지움). 스크립트(실행마다 표를 `(1, a)` 한 행으로 되돌림):

```sql
INSERT INTO chr_267_t (id, v) VALUES (10, 'before');
INSERT INTO chr_267_missing (id) VALUES (1);      -- 없는 테이블
INSERT INTO chr_267_t (id, v) VALUES (1, 'dup');  -- 기본 키 중복
INSERT INTO chr_267_t (id, v) VALUES (11, 'after');
SELECT COUNT(*) AS cnt FROM chr_267_t;
```

| 연결(작업 커밋 방식) | 오류 무시 | 고치기 전: 로그 / 끝 상태 / 결과 글 | 고친 뒤 | 남은 행(전·후 같음) |
|---|---|---|---|---|
| SQL Server 자동 커밋(`AUTOCOMMIT`) | 끔 | 208 오류 로그, 실패 | 같음 | 1, 10 |
| SQL Server 자동 커밋 | 켬 | 오류 없음, 성공, "가져온 행: 1, 수정한 행: 2, 쿼리: 3" | 두 문장의 "Query failed, error ignored"(첫 줄 + 208, 2627), "2 statement(s) failed", 성공, 결과 글 맨 앞 "무시한 오류: 2, " | 1, 10, 11 |
| SQL Server 수동 커밋(`NO_COMMIT`) | 끔 | 208 오류, 끝 질문 → 커밋, 실패 | 같음 | 1, 10 |
| SQL Server 수동 커밋 | 켬 | 오류 없음, 끝 질문 → 커밋, 성공 | 두 오류와 수, 성공 | 1, 10, 11 |
| PostgreSQL 자동 커밋 | 끔 | 42P01 오류, 실패 | 같음 | 1, 10 |
| PostgreSQL 자동 커밋 | 켬 | 오류 없음, 성공 | 두 오류(42P01, 23505)와 수, 성공, "무시한 오류: 2" | 1, 10, 11 |
| PostgreSQL 수동 커밋 | 끔 | 42P01 오류, 끝 질문 → 커밋, 로그 "Committed", 실패 | 같음 | **1**(10 없음) |
| PostgreSQL 수동 커밋 | 켬 | 오류 없음, 끝 질문 → 커밋, 성공 | 두 오류와 수, 성공, "무시한 오류: 2" | **1, 11**(10 없음) |

- 모든 실행에서 고치기 전 로그에 있던 `Node '…\ms.sql' not found in parent node 'node://General'.` 두 줄이 고친 뒤 없다(파일은 같이 읽힘).
- PostgreSQL 수동 커밋의 행 10은 고치기 전에도 없다(커밋·롤백 동작은 바꾸지 않음). 아래 "남긴 것" 참고.
- Database Tasks의 마지막 결과 칸은 전·후 모두 "성공"이었다. 그 칸은 실행 기록의 결과 글을 보이지 않았다(같은 날 고침, 아래 "마지막 결과 칸의 결과 글").
- 회귀 테스트는 실행하지 않았다.

## 마지막 결과 칸의 결과 글 (2026-12-06, 앱 변경 267 둘째)

- **무엇:** 성공한 실행이 결과 글을 남겼으면 마지막 결과 칸이 "성공: 결과 글"(`tasks_result_success_text`, 실패의 "실패: {0}"과 같은 꼴, 한 줄)을 보인다.
  결과 글이 없으면 전처럼 "성공". 실패·취소·실행 중·실행하지 않음, 예약 표시("(예약)")는 그대로다.
- **결과 글은 어디서 오나:** `TaskRunJob`이 처리기가 돌려준 `DBTTaskRunStatus.getResultMessage()`를 실행 기록의 `extraMessage`로 남긴다(정상으로 돌아왔을 때만,
  예외면 남기지 않음). 쓰는 처리기: SQL 스크립트 작업(`SQLScriptExecuteHandler`, "무시한 오류: N" + 통계), 데이터 전송(`DTTaskHandlerTransfer`, 통계),
  SQL 도구 작업(`SQLToolExecuteHandler`, 통계). 네이티브 도구(`AbstractNativeToolHandler`)는 빈 상태를 돌려주므로 "성공" 그대로다. 예약 실행도 같은
  `TaskRunJob`을 지나므로 같다. 그래서 특정 작업 형식만 다루지 않고 기록에 결과 글이 있는 모든 성공에 붙였다.
- **취소에는 붙이지 않는다.** 취소된 실행의 결과 글은 `TaskRunJob`이 쓰는 영어 고정 글("by user")이라 한국어 화면에서 오히려 나빠진다.
- **긴 글:** 이 표는 실패 문구도 한 줄로 자르고 전체는 알림과 로그에 두었다. 좁은 오른쪽 창에서 결과 글 끝이 잘리므로 결과 칸의
  도구 설명을 그 줄 전체로 했다(칸 렌더러, 실패 문구도 같이). 새 문구는 없다. 무시한 오류 수는 결과 글 맨 앞이라 기본 너비에서도 보인다(위 "건너뛴 오류").
- **정렬:** 열의 값은 전처럼 글이고 자동 정렬기(`setAutoCreateRowSorter`)가 그대로 글로 비교한다. 성공들이 "성공…"으로 시작하므로 실패와의 묶음은 전과 같고,
  성공끼리는 결과 글 순서가 된다. 이 창에는 걸러 보기가 없다.

| 작업(PostgreSQL, 자동 커밋) | 고치기 전 | 고친 뒤 |
|---|---|---|
| 스크립트, 오류 무시(오류 2개) | 성공 | 성공: 무시한 오류: 2, 가져온 행: 1, 수정한 행: 2, 쿼리: 3 |
| 스크립트, 오류 없음 | 성공 | 성공: 가져온 행: 1, 수정한 행: 1, 쿼리: 2 |
| 스크립트, 첫 오류에서 멈춤(실패) | 실패: ERROR: duplicate key value violates unique constraint "chr_267_t_pkey" | 같음 |
| SQL 도구 작업(테이블 분석, `pgToolTableAnalyze`) | 성공 | 성공: 쿼리: 1 |

확인: 앱 한 벌씩(고치기 전 = `origin/command` e9ee027963, 고친 뒤 같은 작업 공간, `-nl ko`), 앱 안 시험 도구가 작업 관리자로 실행하고 패널 표의 값·도구 설명·
정렬(결과 열 머리 두 번)을 읽었다.
도구 설명이 실제로 뜨는 모습은 OS 입력 없이 띄우지 않아 렌더러가 만든 값만 확인했다. 데이터 전송·네이티브 도구 작업은 실행하지 않았다(코드로 확인). 회귀 테스트는 실행하지 않았다.

## 확인: 무시한 오류 수를 맨 앞에 (2026-12-11, 앱 변경 318)

앱 한 벌씩(고치기 전 = `origin/command` e1abb0abff, 고친 뒤 같은 작업 공간, 스크래치 `-data`·`-configuration`·`CHROMITE_DATA`, 150%), `-nl ko`와 `-nl en`에서
앱 안 시험 도구가 저장된 SQL 스크립트 작업을 작업 관리자로 실행하고, Database Tasks 창을 기본 자리·기본 크기로 열어 표의 값·도구 설명·실행 기록
(`DBTTask.getAllRuns`)을 읽고 창을 찍었다. 시험 DB `chr_318`(PostgreSQL 17, SQL Server 2022, 끝나고 지움). 스크립트는 위 "확인: 오류 무시로 건너뛴 오류"와 같다.

| 작업(PostgreSQL·SQL Server 같음) | 고치기 전 마지막 결과 | 고친 뒤 마지막 결과 |
|---|---|---|
| 오류 무시(오류 2개) | 성공: 가져온 행: 1, 수정한 행: 2, 쿼리: 3, 무시한 오류: 2 | 성공: 무시한 오류: 2, 가져온 행: 1, 수정한 행: 2, 쿼리: 3 |
| 같은 작업, 영어 | Succeeded: rows fetched: 1, rows modified: 2, queries: 3, errors ignored: 2 | Succeeded: 2 error(s) ignored, rows fetched: 1, rows modified: 2, queries: 3 |
| 오류 없음 | 성공: 가져온 행: 1, 수정한 행: 1, 쿼리: 2 | 같음 |
| 첫 오류에서 멈춤(실패) | 실패: ERROR: duplicate key value violates unique constraint "chr_318_t_pkey" | 같음 |

- 기본 너비의 칸에 보인 글: 고치기 전 "성공: 가져온 행: 1, 수정" / "Succeeded: rows fetche"(수 안 보임), 고친 뒤 "성공: 무시한 오류: 2, 가" /
  "Succeeded: 2 error(s) ig"(수 보임). 도구 설명과 실행 기록의 결과 글은 칸과 같은 글이다. 작업 로그는 결과 글을 쓰지 않으므로 바뀌지 않았다
  (건너뛴 오류 줄과 "Script executed with errors: 2 statement(s) failed, errors ignored"는 그대로).
- 실패한 실행은 결과 글이 없고(`extraMessage` 없음) 마지막 결과·알림은 오류 글이라 전과 같다. 예약 실행의 알림은 실패일 때만 뜨고 오류 글을 쓴다.
  회귀 테스트는 실행하지 않았다.

## 실행 기록의 시작 시각 (2026-12-12, 앱 변경 321)

- **저장 위치:** 작업마다 작업 공간 메타데이터의 `task-stats/<작업 ID>/meta.json`(`{"runs":[…]}`, 최근 100개)과 실행마다 `run_<실행 ID>.log`.
  쓰는 곳은 `TaskRunJob` 하나다(손 실행·예약 실행 모두 `TaskManagerImpl.runTask`/`scheduleTask` → `TaskRunJob` → `TaskImpl.addNewRun`/`updateRun`).
  읽는 곳: `TaskImpl.loadRunStatistics`(시작 시각, 같으면 실행 ID 순으로 정렬), `getLastRun`(정렬의 끝)을 쓰는 마지막 결과·마지막 실행·걸린 시간 칸,
  로그 창 제목, 작업이 끝난 알림, 예약의 `TaskScheduler.findLastScheduledRun`(간격 일정이 다시 시작한 뒤에도 마지막 예약 실행을 기준으로 돎).
  로그 파일 이름은 실행 ID(UUID)라 시각과 상관없다. 실행 기록 저장소(`DBTTaskRunStorage`)의 구현은 Chromite에 없어 이 파일만 쓴다.
- **원인:** 작업의 Gson이 날짜를 `GeneralUtils.DEFAULT_TIMESTAMP_PATTERN`(`yyyyMMddHHmm`, upstream에서 온 저장 형식)으로 써서 시작 시각의 초가 사라졌다.
  다시 읽으면(앱 재시작) 10:13:31에 시작한 실행이 10:13:00이 됐고, 같은 분에 시작한 실행들은 실행 ID(무작위 UUID) 순으로 정렬돼 `getLastRun`이
  실제 마지막 실행이 아닐 수 있었다(확인: 같은 분의 손 실행 두 번(성공)과 예약 실행(실패) 뒤 재시작하면 마지막 결과 칸이 "성공").
- **고침:** 실행 기록에 `startTimeMillis`(epoch 밀리초)를 더해 쓴다(`TaskRunImpl`). `startTime`은 예전 형식 그대로 쓴다.
  `getStartTime`은 `startTimeMillis`가 있으면 그것을, 없으면(이 필드 전의 기록) `startTime`을 돌려준다. 날짜 형식 상수는 다른 저장 형식과 파일 이름
  (`tasks.json`의 만든·고친 시각, 내보내기의 `${timestamp}`, 빌드 시각)에도 쓰이므로 바꾸지 않았다. 시작할 때 예전 기록을 다시 쓰지 않는다.

  ```
  전: {"id":"…","startTime":"202612121013","startUser":"…","startedBy":"Chromite","duration":13}
  후: {"id":"…","startTime":"202612121013","startTimeMillis":1797038011456,"startUser":"…","startedBy":"Chromite","duration":13}
  ```
- **예전 기록:** `startTimeMillis`가 없으므로 전과 같은 값(분)으로 읽는다. 새 실행이 파일을 다시 쓸 때도 예전 기록은 그 필드 없이 그대로 남는다.
- **이전 버전(26.2.4까지):** 같은 Gson 설정이 모르는 필드 `startTimeMillis`를 건너뛰고 `startTime`을 분으로 읽는다. 실행 목록은 그대로 읽히고 값은 고치기 전과 같다.
  이전 버전이 새 실행을 더하며 파일을 다시 쓰면 그 필드가 빠져, 그 뒤 이 버전에서 그 기록들은 분으로 읽힌다(그 밖에 잃는 것 없음).
  `startTime` 자체를 초까지 쓰는 방법은 쓰지 않았다: 이전 버전의 느슨한 날짜 읽기(`SimpleDateFormat`, 마지막 숫자 칸이 남은 숫자를 모두 읽음)가
  `20261212101331`을 분 1331로 읽어 다음 날 08:11로 조용히 잘못 읽는다.
- **화면:** 마지막 실행 칸과 로그 창 제목은 원래 초까지 보이는 형식(`DateFormat.MEDIUM`)이라 고친 뒤 초가 보인다. 다음 실행·놓침 칸("11-13 02:00")은
  설계상 분까지 보이므로 그대로다.

## 확인: 작업 변수 보존과 작업 복사 (2026-12-15, 앱 변경 355)

빌드한 앱(빈 작업 공간)에서 번들 SQLite와 PostgreSQL로 확인했다. 작업 네 개(SQL 스크립트 작업과 테이블 내보내기 작업을 DB마다 하나씩)를 앱에서
저장한 뒤, 앱을 닫고 작업 파일에 `taskVariables`(`chr_v`), `promptTaskVariables: true`, `taskContext`를 손으로 넣었다. 스크립트는
`INSERT … VALUES ('${chr_v}')`다.

| # | 한 것 | 고치기 전 | 고친 뒤 |
|---|---|---|---|
| 1 | 손으로 넣은 작업 실행(SQL 스크립트 작업, 두 DB) | 묻지 않고 저장된 값으로 돎: 다른 연결에서 `v = from-variables` 행. 로그에는 바뀐 문장만 | 같음(묻기는 이번 범위 밖) |
| 2 | 네 작업을 편집해 저장(스크립트 작업 대화상자의 저장, 내보내기 마법사의 작업 저장) | 네 작업 모두 세 값이 사라짐(작업 파일 비교) | 네 작업 모두 세 값이 그대로(키 순서만 뒤로, 값 비교 같음) |
| 3 | 저장 뒤 다시 실행(PostgreSQL 스크립트 작업, 내보내기) | — | 변수 값으로 돎, 내보내기 성공 |
| 4 | 복사: 같은 이름 → 알림 뒤 다시 물음, 새 이름 → 새 작업과 편집 화면 | — | 스크립트 작업은 대화상자, 내보내기는 마법사가 열림. 설정·변수가 같고 중첩 객체는 따로(깊은 복사), 일정 없음 |
| 5 | 복사본 실행·삭제, 이름 묻기 취소 | — | 실행 성공, 삭제 확인 뒤 지워짐, 취소하면 아무것도 만들지 않음. 한국어 메뉴·대화상자 문구 확인 |

회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 데이터 내보내기·가져오기·테이블 복사 마법사의 작업 저장, SQL 스크립트 작업 대화상자의 저장,
Database Tasks의 오른쪽 클릭 메뉴.

## 확인: 작업 변수 편집, 작업 로그의 변수 줄, 최근 작업 (2026-12-15, 앱 변경 385)

빌드한 앱(빈 작업 공간, 앱 안의 시험 에이전트로 조작)에서 번들 SQLite로 확인했다. 스크립트는 `INSERT INTO chr_385_t (v) VALUES ('${chr_v}')`다.

| # | 한 것 | 결과 |
|---|---|---|
| 1 | 아무것도 실행하지 않은 작업 공간에서 도구 메뉴 | 최근 작업이 꺼짐 |
| 2 | 새 SQL 스크립트 작업의 변수 표에 `chr_v=first`를 넣고 저장, 실행 | 작업 파일에 변수. 로그 둘째 줄 `Task variables used with their stored values: chr_v`, 행 `first` |
| 3 | 편집에서 `chr_v=second`, `chr_other=x`로 고쳐 저장, 실행 | 로그에 `chr_v, chr_other`, 행 `second` |
| 4 | 작업 파일에 `promptTaskVariables: true`를 넣고 실행 | 묻지 않고 돎. 로그에 "not asked" 줄 |
| 5 | 묻기 설정이 있는 작업을 편집해 변수 하나를 지우고 저장 | 변수는 표대로, 묻기 설정은 그대로 |
| 6 | 같은 이름 두 번(한국어) | "'chr_a' 변수가 두 번 있습니다." 알림, 대화상자가 열린 채 남고 작업은 바뀌지 않음 |
| 7 | 작업 둘을 실행한 뒤 최근 작업 | 최근 실행 순, `1 이름`·`2 이름`, 도구 설명은 형식 |
| 8 | Database Tasks 창을 숨기고 최근 작업에서 실행 | 같은 확인(실행 / 취소), 로그의 변수 줄, 주 창의 알림 "Task 'chr385-script' finished". 실행 뒤 순서가 바뀜 |
| 9 | 최근 작업에서 고른 뒤 확인에서 취소 | 실행하지 않음(행 수 그대로) |
| 10 | 작업을 삭제한 뒤, 모든 작업을 삭제한 뒤 | 삭제한 작업이 빠짐, 모두 지우면 메뉴가 꺼짐 |
| 11 | 예약 실행(스케줄러의 자기 작업으로 바로 실행, OS 예약 작업 없음) | 로그에 변수 줄, 그 뒤에 일정을 켤 때 받은 확인 줄 |
| 12 | 내보내기 작업을 저장한 뒤 변수…(`chr_q=alpha`), 작업 저장, Database Tasks의 편집에서 다시 고쳐 저장, 실행 | 단추는 저장된 작업일 때만 보임. 작업 파일에 변수, 로그에 `chr_q, chr_r` |
| 13 | 앱을 다시 시작(한국어) | 최근 작업 순서와 변수가 그대로. 한국어 로그 줄 "저장된 값으로 쓴 작업 변수: chr_v", 알림, 메뉴·표·단추 문구 |

시험 테이블은 끝에 지웠다. 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: Database Tasks의 실행(손 실행), 예약 실행, SQL 스크립트 작업 대화상자의 저장,
데이터 내보내기·가져오기·테이블 복사 마법사의 작업 저장, 도구 메뉴.

## 실행을 취소했을 때의 결과 (2026-12-27, 작업 852)

전에는 취소를 누른 실행이면 어떻게 끝났든 기록이 `Canceled`(화면에는 "취소됨")였다. 연결이 끊기거나 커밋의 답이 오지 않아도 까닭이 기록에 남지 않았고, 다 끝난 뒤에 온 취소도
"취소됨"이었다. 이제 작업 창([swing-backup-restore.md](swing-backup-restore.md) "작업 창의 끝")과 같은 규칙이다(`TaskRunJob.isEndedByCancel`, `DBExecUtils.isCanceledByUser`).

| 실행의 끝 | 취소를 눌렀을 때의 결과 |
|---|---|
| 오류 없음 | 성공. 취소가 늦었다 |
| 그 취소인 오류: 중단, 드라이버가 취소라고 한 문장 오류 | 취소됨 |
| 끊긴 연결, 답이 오지 않은 커밋, 그 밖의 오류 | 실패와 그 오류 |

- 그래서 처리기는 취소로 할 일을 남겼으면 반드시 오류로 끝난다. SQL 도구 작업은 개체나 문장 사이에서, SQL 스크립트 작업은 문장 사이에서, 결과 행을 읽다가, 또는 열린 트랜잭션 질문의 취소로
  멈추면 `DBInterruptedException`이다. 데이터 전송은 설정을 읽거나 준비하다 멈췄을 때도 그렇다.
- 오류를 무시하는 스크립트도 취소된 문장은 무시한 오류로 세지 않는다. SQL 도구 작업에서 앞 문장이 실패했고 그 뒤 취소했으면 앞 문장의 실패를 알린다.
- 예약 실행은 취소를 누른 뒤에도 취소가 아닌 까닭으로 실패했으면 실패 알림을 띄운다.
- "드라이버가 취소라고 한" 것은 연결의 오류 분류다([swing-frontend.md](swing-frontend.md) "DB별 취소 오류의 분류"). SQLite의 취소가 빠져 있어 이 작업에서 넣었다. 취소 오류가 분류되지 않은
  드라이버에서는 취소한 문장이 드라이버의 글과 함께 실패로 기록된다. SQLite에서 잠금을 기다리는 문장은 취소로 멈추지 않고, 기다리는 시간이 다 되면 "database is locked" 실패다.
- 네이티브 도구가 끝난 뒤의 취소는 여전히 "취소됨"이다. 출력 파일이 덜 쓰였을 수 있다.

## SQL Server 스크립트의 배치 (2026-12-28, 작업 963)

SQL 스크립트 작업은 문장마다 보낸다. "첫 오류에서 멈춤", 읽기 전용 연결과 쓰기 허용 시간의 거절, 작업 로그가 모두 문장마다다. SQL Server와 Sybase에서는 둘이 다르다
(`SQLScriptBatches.extractTaskQueries`).

- **프로시저·함수·트리거의 정의부터 `GO` 배치 끝까지는 통째로 보낸다.** T-SQL에서 그 본문은 배치 끝에서만 끝난다. 정의 앞의 문장은 따로 보내므로 `DROP PROCEDURE p; CREATE PROCEDURE p AS …`도 된다.
  쿼리 창과 같은 파서의 규칙이다([swing-query-commands.md](swing-query-commands.md) "SQL Server 프로시저·함수·트리거의 본문"): 정의를 찾는 법, 본문의 `@set`·`@include` 줄이 명령이 아닌 것도 거기에 있다.
- **정의 앞의 문장에 `;`가 없으면** 그 문장부터 배치 끝까지 한 덩어리로 보낸다. 서버가 오류 111로 통째로 거절해 본문이 실행되지 않는다. `CREATE`에서 나누지 않으므로 사이에 `;`나 `GO`를 넣어야 한다.
- **`GO n`은 배치를 n번 되풀이한다.** 문장으로 나뉜 배치는 문장 순서대로 되풀이하고, 첫 오류에서 멈추는 작업은 거기서 멈춘다. 되풀이할 때마다 매개변수 값을 원래 글에 다시 넣는다
  (`SQLScriptProcessor.fillParameters`).

전에는 모두 `;`마다 보냈다. 그래서 아래 스크립트의 작업은 첫 `;`까지만 든 프로시저를 저장하고 DELETE와 UPDATE를 바로 실행했으며, 오류가 없어 성공으로 끝났다. `GO n`은 한 번만 실행했다.

```sql
CREATE PROCEDURE p AS
  SELECT 1;
  DELETE FROM t WHERE id > 1;
  UPDATE t SET v = 'x';
GO
```

이미 만들어진 프로시저를 확인하려면 정의가 첫 `;` 앞에서 끝나는 것을 찾는다.

- **쿼리 창의 F5처럼 모든 배치를 묶지 않은 까닭.** 서버는 제약 위반 같은 오류 뒤에도 배치의 다음 문장을 실행한다. `INSERT INTO 보관 …; DELETE FROM 원본 …;`에서 INSERT가 실패하면
  "첫 오류에서 멈춤"이 DELETE를 막아야 한다. 작업은 보는 사람 없이 돈다.
- **`@include`한 파일도 같은 규칙이다**(`SQLScriptProcessor`). 전에는 포함한 파일의 배치를 통째로 보내, 위의 INSERT가 실패해도 DELETE가 실행됐다. 쿼리 창의 `@include`는 그대로 배치를 통째로 보낸다.
- **`CREATE PROCEDURE … END;` 뒤에 `GO` 없이 이어지는 문장**(`INSERT`, `GRANT`, `EXEC`)은 전에는 따로 실행됐지만 서버에게는 본문의 일부다. 이제 실행되지 않고 프로시저에 저장된다. 오류는 나지 않으므로
  그런 스크립트에는 `GO`를 넣어야 한다.
- **변수를 선언한 배치만 통째로 보낸다**: 아래 절.

## 변수를 선언한 배치 (2026-12-28, 작업 970)

T-SQL의 변수는 배치 끝까지만 산다. 문장마다 보내면 `DECLARE @n int = 5; INSERT INTO t VALUES (@n);`의 둘째 문장이 "Must declare the scalar variable"로 실패한다. 그래서 SQL 스크립트 작업은
변수를 선언한 배치를 통째로 한 번에 보낸다. 다른 배치는 그대로 문장마다다. 포함한 파일(`@include`)도 같다(`SQLScriptBatches.extractTaskQueries`, `WholeBatch`).

- **변수를 선언한 배치**는 주석, 문자열, 따옴표 친 이름 밖에 `DECLARE @이름`이 있는 배치다. 테이블 변수도 든다. `DECLARE 이름 CURSOR`는 아니다: 커서는 기본 설정에서 다음 배치에서도 열려 있다.
- **프로시저·함수·트리거의 정의가 든 배치는 묶지 않는다.** 정의는 보내는 글의 첫 문장이어야 하고, 본문의 변수는 정의의 것이다.
- `@set` 같은 명령 줄은 배치를 나눈다. 명령 앞에서 선언한 변수는 명령 뒤에서 쓸 수 없다.
- **`CREATE VIEW`처럼 배치의 첫 문장이어야 하는 다른 문장**이 변수 뒤에 있으면 서버가 오류 111로 배치를 통째로 거절한다. 사이에 `GO`를 넣는다. SSMS와 같다.
- **거절과 질문은 배치 안의 모든 문장을 본다.** 읽기 전용 연결이나 쓰기 허용 시간 밖에서는 쓰는 문장이 하나라도 있으면 배치 전체를 보내지 않는다. 배치가 남긴 트랜잭션은 끝날 때 묻는다.

**오류 뒤의 문장이 실행될 수 있다.** 작업의 "첫 오류에서 멈춤"은 배치 안에서는 서버의 규칙을 따른다. 작업은 첫 오류로 실패하고 다음 배치를 보내지 않는다. SQL Server에서 잰 결과:

| 배치 안의 오류 | 앞 문장 | 뒤 문장 |
|---|---|---|
| 제약 위반(2627, 515), 0으로 나눔(8134), `RAISERROR` 심각도 11, 16, 18 | 실행됨 | **실행됨** |
| 제약 위반, 배치 첫머리에 `SET XACT_ABORT ON` | 실행됨 | 실행 안 됨 |
| 값 변환(245), 없는 테이블(208), `THROW` | 실행됨 | 실행 안 됨 |
| 구문(102), 선언하지 않은 변수(137), 첫 문장이 아닌 `CREATE VIEW`(111) | 실행 안 됨 | 실행 안 됨 |

심각도가 같은 16이어도 245와 8134가 다르다. 심각도로는 알 수 없으므로 로그는 "실행되었을 수 있다"고만 쓴다. 첫 오류에서 멈춰야 하면 배치 첫머리에 `SET XACT_ABORT ON`을 쓴다(`RAISERROR`에는 듣지 않는다).
이 설정은 세션에 남아 그 실행의 다음 배치에도 듣는다.

실행 로그(`SQLScriptProcessor`):

- 시작에 "Execute batch as one, because it declares a variable"과 배치의 글.
- 문장마다의 행 수와 오류를 서버가 답한 순서대로: "Updated 1 row(s)", "Failed: …". 드라이버가 뒤 결과를 읽을 때에야 알리는 오류도 든다. 오류가 하나라도 있으면 작업은 실패다.
- 오류가 있으면 끝에 "The batch was sent as one: its statements after an error may have run". 취소한 배치에는 전과 같은 "The statement may have been done: check the data"를 쓴다.
- 오류를 무시하는 작업은 배치 하나를 무시한 오류 하나로 센다. 배치의 오류는 모두 로그에 있다.
- 결과 집합이 여럿인 문장의 가져온 행 수는 이제 모두의 합이다. 전에는 마지막 결과 집합만 셌다.

확인: SQL Server에서 스크립트 작업 34개로 위 표와 로그, `GO 3`, `@set` 변수, 포함한 파일의 오류 줄, 읽기 전용 연결, 쓰기 허용 시간, 열린 트랜잭션의 질문, 취소를 확인했다. Sybase는 서버가 없어 확인하지
못했다. 회귀 테스트는 실행하지 않았다.

## 문장을 찾지 못한 스크립트 (2026-12-28, 작업 978)

스크립트에 글이 있는데 실행할 문장을 하나도 찾지 못하면 작업이 실패한다: "실행한 것이 없습니다: 스크립트에서 문장을 찾지 못했습니다". 포함한 파일(`@include`)도 같다. 전에는 블록이 닫히지
않은 스크립트에서 파서가 글을 모두 버렸고, 작업은 문장 0개로 성공했다. 보는 사람이 없는 작업이라 실행되지 않은 것을 알 수 없었다.

- 파서가 이제 글을 버리지 않으므로([swing-query-commands.md](swing-query-commands.md) "닫히지 않은 블록과 트랜잭션의 BEGIN") 지금 아는 글 가운데 여기에 걸리는 것은 없다. 다른 이유로
  다시 생기더라도 성공으로 보고하지 않게 하는 확인이다(`SQLScriptBatches.checkStatementsFound`).
- 빈 파일, 주석이나 구분자만 있는 파일은 실행할 것이 없으므로 전처럼 성공이다.

확인: 방언 44개에 3,293개 글을 나누어, 낱말이 있는데 문장이 없는 글이 없음을 확인했다. 닫히지 않은 블록의 작업은 서버의 구문 오류로 실패한다. 회귀 테스트는 실행하지 않았다.

## 끝내기 질문의 커밋이 실패했을 때 (2026-12-27, 작업 883)

SQL 스크립트 작업의 끝내기 질문에서 고른 커밋이 실패해도 오류 창만 뜨고 실행은 "성공"으로 기록됐다. 저장되지 않은 변경이 저장된 것처럼 남았다. 이제 질문에서 고른 커밋이나 롤백이 실패하면
실행도 실패다(`SQLScriptExecuteHandler.askEndTransaction`). 기록의 첫 줄은 트랜잭션이 어떻게 되었는지이고, 둘째 줄은 서버의 글이다. 오류 창도 같은 첫 줄을 보인다.

| 커밋 뒤 | 첫 줄 |
|---|---|
| 답이 오지 않음 | "서버가 응답하지 않아 변경 내용이 저장되었는지 알 수 없습니다"([transactions.md](transactions.md) "답이 오지 않은 커밋") |
| 서버가 거절하고 트랜잭션을 끝냄(PostgreSQL의 지연된 제약), 롤백 중에 연결이 끊김 | "트랜잭션을 끝내지 못했습니다. 변경 내용은 저장되지 않았습니다." |
| 서버가 거절하고 트랜잭션이 남음(SQLite의 지연된 제약, 오류로 중단된 PostgreSQL 트랜잭션) | "트랜잭션을 끝내지 못했습니다. 트랜잭션은 아직 열려 있습니다." |

- 스크립트도 실패했거나 취소됐으면 그 글이 뒤에 붙는다. 취소를 눌렀어도 커밋이 실패했으면 "취소됨"이 아니라 실패다.
- 예약 실행은 이 질문을 하지 않으므로 바뀌지 않았다.

## 확인: 스크립트가 도는 세션과 DB (2026-12-26, 작업 742)

시험 DB 둘(`chr_742_a`, `chr_742_b`)에 같은 이름의 테이블(행이 다름)을 두고 앱에서 손으로, 그리고 매일 일정으로 실행했다. 행은 다른 연결에서 읽었다.

| 확인 | 전 | 후 |
|---|---|---|
| SQL Server, DB 없는 작업, 주 세션은 `USE chr_742_b` 뒤 | b에 넣음 | 기본 DB인 a에 넣음, 주 세션은 b 그대로 |
| SQL Server, 스크립트가 `USE chr_742_b`, 다음 스크립트가 INSERT | 끝난 뒤 주 세션이 b에 남음 | b에 넣고 주 세션은 a 그대로 |
| PostgreSQL, 주 세션의 `search_path`를 바꾼 뒤 / "기본값으로 설정"으로 다른 DB로 옮긴 뒤 | 바뀐 스키마에 넣음 | 연결의 기본 스키마 / 기본 DB에 넣음 |
| DB·스키마를 정한 작업(SQL Server, PostgreSQL, MariaDB의 DB, PostgreSQL·Oracle의 스키마) | 정할 수 없음 | 정한 곳에서 돎, 주 세션은 그대로 |
| PostgreSQL 수동 커밋, 스키마를 정한 작업: 첫 스크립트 `INSERT; ROLLBACK`, 둘째 `INSERT; COMMIT` | 둘째가 `public`의 같은 이름 테이블에 넣음(BEGIN과 함께 보낸 SET) | 정한 스키마에 넣음, 끝 질문 없음 |
| 같은 연결, Query Library 머리말의 스키마 / 주 세션의 기본 스키마를 바꾼 뒤 롤백 | 스키마가 `public`으로 돌아감 | 고른 스키마 그대로, 바꾼 뒤 트랜잭션 없음 |
| 연결 둘 중 둘째의 DB가 없음 | - | 어느 연결에도 넣지 않음, 기록에 DB 이름 |
| SQL Server에 바꿀 수 없는 스키마(`guest`)를 정함 | - | 거절("지금은 'dbo'입니다") |
| 단일 연결, 주 세션이 작업의 DB에 있음 / 다른 DB에 있음 | 있던 DB에 넣음 | 넣음 / 거절(지금 있는 곳과 작업의 DB를 말함), 세션은 그대로 |
| 단일 연결, 스크립트의 `USE` | 세션이 b에 남음 | 끝나고 a로 돌아옴 |
| SQLite | 실행됨 | 실행됨 |
| 수동 커밋, 열어 두기 → 다시 실행 | 주 세션의 트랜잭션을 물음 | 지난 실행의 트랜잭션을 물음(취소: 그대로 / 롤백: 닫고 실행), 끝나면 세션 없음 |
| 예약 실행이 `BEGIN TRAN`을 남김 → 다음 예약 실행 | 실패로 기록 → 시작 안 함 | 같음, 손 실행이 그 트랜잭션을 물음 |
| 예약의 동의 | 스크립트와 연결 | DB 없는 작업은 그대로, DB를 바꾸면 쉼 |
| 실행 중 취소, 읽기 전용 연결 | - | 취소됨과 끝 질문, 쓰는 문장 거절(전과 같음) |

## 남긴 것

- ~~(2026-12-06, 앱 변경 267) 무시한 오류 수는 실행 기록의 결과 글(`extraMessage`)에 있지만 Database Tasks의 마지막 결과 칸(`DatabaseTasksPanel.describeRunResult`)은
  성공이면 "성공"만 보인다.~~ 같은 날 고침(사용자 결정 "권장대로", `chromite/task-last-result-text`): 아래 "마지막 결과 칸의 결과 글".
- (2026-12-06, 앱 변경 267에서 발견) PostgreSQL 수동 커밋 세션에서 스크립트 문장이 트랜잭션을 중단시키면(뒤 문장이 25P02), 실행 복구
  (`DBExecUtils.tryExecuteRecover`)가 "Invalidate context … transactions"로 트랜잭션을 묻지 않고 롤백하고 그 문장을 다시 보내던 것은 앱 변경 282가 고쳤다
  (위 "스크립트 작업 중의 중단된 트랜잭션": 이제 뒤 문장은 25P02로 실패하고 알림이 뜬다). "첫 오류에서 멈춤"에서 중단된 트랜잭션에 끝 질문 "커밋"을 고르면
  로그가 "Committed"인데 서버는 롤백하던 것도 고쳤다: 이제 "Not committed: the server rolled back …"([transactions.md](transactions.md)
  "실행 중인 작업의 트랜잭션 상태 > 끝 질문의 커밋 로그").

- 데이터 전송 작업: 여러 파일을 한 번에 가져오는 SWT 작업, 데이터베이스가 아닌 다른 원본 종류는 편집 화면이 없다(실행·삭제만). 결과 표의 필터·정렬이 걸린 쿼리는
  작업으로 저장하지 않는다(모델 `DatabaseTransferProducer` 직렬화기가 필터를 저장하지만 다시 읽지 않음, 모델 수정은 범위 밖). 새로 저장하는 작업에는
  작업 변수를 만들지 않는다(SWT는 쿼리 매개변수를 작업 변수로 저장했다). 이미 있는 작업의 변수는 고쳐 저장해도 남는다(위 "작업 변수").
- SWT 작업은 이 창에서 저장한 것과 같은 형식으로 직접 만든 작업으로 확인했다(시험 PC에 SWT 제품이 없음).
- SQL 스크립트 작업의 실행 전·후 질문은 데이터 가져오기와 같은 규칙으로 트랜잭션을 찾는다(위 "열린 트랜잭션 찾기"). Chromite Agent 격리 세션은 주 세션이
  아니므로 대상이 아니다. Oracle·SQL Server의 수동 커밋 연결은 실행해 보지 않았다(PostgreSQL 수동 커밋, SQL Server·MariaDB 자동 커밋을 확인).
- 작업 폴더, 형식별 묶기, 실행 기록 여러 개 보기(마지막 실행만). 예약 실행은 2026-11-12에, 작업 변수 편집과 최근 작업 메뉴는 2026-12-15에 더함
  ([task-scheduling.md](task-scheduling.md), 위 "작업 변수", "최근 작업"). 실행 때 변수 묻기는 하지 않는다(사용자 결정 D45: 작업 로그에 남김).
- 묻기 설정(`promptTaskVariables`)과 실행 문맥(`taskContext`)은 넣거나 끄는 화면이 없다(작업 파일에서만 옴).
- SQL 스크립트 작업은 SWT가 저장한 실행 문맥(`taskContext`)의 기본 카탈로그·스키마를 쓰지 않는다(전에도 쓰지 않았음). 작업에 DB를 정하지 않았으면 연결의 기본값에서 돈다.
- PostgreSQL 연결이 자기 DB만 보이는 설정이면 다른 DB를 정한 작업은 "찾을 수 없습니다"로 거절된다. Query Library의 같은 거절에 붙는 "모든 데이터베이스 표시" 안내는 없다.
- 일정 동의는 스크립트와 연결로만 정해져, 변수를 고쳐도 일정이 멈추지 않는다(스크립트 파일 내용을 고쳐도 멈추지 않는 것과 같은 설계,
  [task-scheduling.md](task-scheduling.md)).
- 범위 밖에서 발견(2026-11-12, `chromite/task-scheduling`): SQL 스크립트 작업을 자동 커밋 세션에서 손으로 실행할 때 스크립트가 `BEGIN TRAN`으로 연 트랜잭션을
  끝내지 않으면, 처리기(`SQLScriptExecuteHandler.askEndTransaction`·`askOpenTransaction`)가 묻지 않고 열어 둔다. 두 질문이 쿼리 관리자의
  `isTransactionActive`(수동 커밋의 트랜잭션)만 보고 명시적 BEGIN을 보는 `getTransactionState().isOpen()`(데이터 넣기가 쓰는 것)을 보지 않기 때문이다.
  SQL Server에서 확인: 손 실행 뒤 그 세션의 `open_transaction_count`가 늘었고 아무것도 묻지 않았다. 이어서 같은 세션에서 돈 다른 스크립트의 변경도 그 트랜잭션에
  들어간다. 제안: 두 질문이 `getTransactionState().isOpen()`도 보게 한다(손 실행 동작이 바뀌므로 사용자 결정 뒤). 예약 실행은 이번에 따로 막았다(시작 전 실패,
  끝나고 열려 있으면 실패 알림).
- ~~백업 고급(C-46, P18, P19, M13)~~ 2026-11-08 채움([swing-backup-restore.md](swing-backup-restore.md) "고급 백업·복원"): 스키마·테이블, pg_dumpall,
  도구 계정, 추가 인수를 대화상자가 읽고 저장한다. `pgDatabaseBackupAll` 작업도 편집된다. 도구 계정의 암호만은 작업에 저장하지 않으므로
  SWT에서 암호와 함께 저장한 작업을 여기서 편집해 저장하면 암호가 빠진다(실행만 하면 그대로 쓰인다).
- Oracle SQL*Plus 실행은 이 PC에 Instant Client가 없어 명령 만들기(명령줄, 표준 입력 로그온 미리 보기)만 확인했다. 실제 실행은 확인하지 못했다.
- SQL*Plus의 `WHENEVER SQLERROR EXIT FAILURE`가 로그온 실패에 걸리는지는 Oracle 문서와 흔한 사용법을 근거로 했고 실행해 보지 못했다.

## 없앤 시간 제한 (2026-12-29, 작업 1274)

DBeaver의 작업에는 시간 제한(`tasks.json`의 `maxExecutionTime`, 초)이 있다. DBeaver의 공개 코드에는 값을 저장하는 것과 1초마다 도는 작업만 있고, 시간이 지난 실행을 취소하는 부분은 비어 있다
(`cancelJobIfNeeded`). 그래서 Chromite에서는 처음부터 효과가 없었고, 값을 정하는 화면도 없었다. 다음을 없앴다.

- `DBTTask.getMaxExecutionTime`, `TaskImpl.setMaxExecutionTime`, `TaskRunJob.cancelByTimeout`과 그 글 " (timeout)", "by timeout reached"
- `TaskManagerImpl`의 1초마다 도는 작업(`ServiceJob`). 첫 실행부터 앱이 끝날 때까지 돌면서 빈 메서드만 불렀다
- `tasks.json`의 `maxExecutionTime`. 다른 제품이 쓴 파일에 있으면 모르는 키로 넘어가고, 그 작업을 바꿔 저장할 때 없어진다.

만들려면 새 기능이다. 취소는 해롭지 않은 일이 아니므로(이미 실행한 문장은 남고, 열린 트랜잭션은 물어야 한다) 작업 형식마다 무엇을 할지 먼저 정해야 한다.

## 변경 이력

- 2026-12-29 (`chromite/task-1237-script-task-place`) 단일 연결에서 작업에도 연결에도 DB가 없으면 세션이 있던 DB에서 돌던 것을 거절함. 실행 확인의 "(데이터베이스 없음)", 대화상자 설명의 단일 연결 부분
  ("스크립트가 도는 세션과 DB"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 단일 연결 연결과 내장 DB의 SQL 스크립트 작업(예약 실행 포함).
- 2026-12-29 (`chromite/task-1219-script-task-database`) 단일 연결 연결에서 사용자가 `USE`로 옮긴 세션을 드라이버의 답으로 통과시키던 것을 고침("스크립트가 도는 세션과 DB"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 단일 연결 연결의 SQL 스크립트 작업, Query Library 머리말의 DB·스키마.
- 2026-11-08 최초 작성(`chromite/p4-tasks-native`): Database Tasks 도구 창, 작업으로 저장·편집, 네이티브 클라이언트로 스크립트 실행(Object Explorer, Query 메뉴),
  저장된 네이티브 도구 작업의 명령줄 승인, SQL*Plus 암호를 명령줄에서 뺌, 연결 편집기의 로컬 클라이언트 칸.
- 2026-11-08 (`chromite/native-backup-advanced`) 백업 고급 설정을 대화상자가 읽고 저장하게 되어 "남긴 것"의 해당 줄을 고침. `pgDatabaseBackupAll` 작업도 편집 대상.
- 2026-11-08 데이터 전송 작업과 SQL 스크립트 작업(`chromite/transfer-tasks`, swt-parity C-39·C-41·C-43·B-E12): 세 마법사의 작업으로 저장…, 저장된
  데이터 전송 작업(SWT 작업 포함) 편집, 새 SQL 스크립트 작업…과 편집, 실행 확인의 작업 내용(대상 비우기·다시 만들기, 스크립트와 연결), 스크립트 작업이
  세션의 커밋 방식을 바꾸지 않고 실행 전·후 열린 트랜잭션을 물음(묻지 않고 커밋·롤백하지 않음), `openEntityEditor`가 개체 탐색기에서 객체를 보임.
- 2026-11-08 기본 자리를 새 기본 배치(앱 변경 #12)에 맞춤: Query Library 탭 → Properties 탭 → Chromite Agent 위 → 오른쪽 가장자리(`chromite/ui-layout`).
- 2026-11-12 예약 실행(앱 변경 #104, `chromite/task-scheduling`): 일정 명령, 일정·다음 실행 열, 예약 실행 표시, 사용 중인 일정 줄. 범위 밖에서 발견한
  자동 커밋 세션의 명시적 BEGIN("남긴 것"). [task-scheduling.md](task-scheduling.md).
- 2026-11-12 앱 변경 #106(`chromite/task-defects`): SQL 스크립트 작업이 자동 커밋 세션의 명시적 트랜잭션도 실행 전·후에 물음(데이터 가져오기와 같은 규칙),
  끝내기는 공용 경로(`IdleTransactionMonitor.commitOrRollback`). "열린 트랜잭션 찾기", "확인: 자동 커밋 세션의 명시적 트랜잭션" 절. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 스크립트 작업의 실행 전·후 질문(수동 커밋 세션 포함), 그 질문의 커밋·롤백.
- 2026-11-17 편집 화면이 없는 작업 형식에서는 오른쪽 클릭 메뉴의 편집을 숨기고 꺼진 이유 도구 설명(`tasks_edit_unsupported`)을 지움
  (앱 변경 #141, `chromite/small-menus-applicable`, [context-menus.md](context-menus.md)).
- 2026-12-02 저장된 작업 실행: 데이터베이스를 바꾸는 형식(`requiresMutability`)은 연결이 읽기 전용이면 확인·명령줄 승인 전에 실패한 실행으로 거절
  (`TaskRunJob`, `ReadOnlyConnectionGuard`, 앱 변경 226, [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "읽기 전용 연결의 작업 거절")
- 2026-12-02 저장된 SQL 도구 작업(TRUNCATE, VACUUM, 트리거 등)도 읽기 전용 연결에서 같은 거절을 받고, 쿼리 창이 쓰는 주 세션 대신 실행만의 세션에서 돈다
  (앱 변경 233·235, [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "저장된 SQL 도구 작업")
- 2026-12-05 SWT 작업의 "끝나면 테이블 열기"(`openEntityEditor`)가 개체 탐색기에서 고른 뒤 Object Details를 엶(F7·Ctrl+클릭과 같은 길). 앱 변경 248,
  `chromite/open-object-details-paths`. 확인: [swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md) "확인 (2026-12-05, 앱 변경 247·248)"
- 2026-12-05 SQL 스크립트 작업이 읽기 전용 연결에서 바꾸는 문장을 보내기 전에 거절(전에는 SQL Server·Oracle에서 실행·커밋됨). 앱 변경 234,
  `chromite/transfer-script-readonly`, [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "SQL 스크립트 작업의 읽기 전용 연결"
- 2026-12-06 SQL 스크립트 작업의 오류 무시: 건너뛴 오류를 작업 로그에 문장과 함께 쓰고 끝에 실패한 문장 수, 실행 결과 글에 "무시한 오류: N"(끝 상태는 성공 그대로).
  절대 경로 스크립트 파일은 탐색기에서 찾지 않아 "Node … not found" 줄이 없어짐. 앱 변경 267, `chromite/script-task-ignored-errors`.
  "건너뛴 오류", "확인: 오류 무시로 건너뛴 오류", "남긴 것"(마지막 결과 칸, PostgreSQL 중단 트랜잭션 복구). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 스크립트 작업의 작업 로그와 결과 글(예약 실행 포함), 프로젝트 자원 경로로 저장된 SWT 스크립트 작업의 파일 읽기.
- 2026-12-06 "스크립트 작업 중의 중단된 트랜잭션"(앱 변경 282, `chromite/script-task-aborted-transaction`): 실행 중 트랜잭션 상태를 문장으로 세어 복구가
  묻지 않고 롤백·다시 연결하지 않음. [transactions.md](transactions.md) "실행 중인 작업의 트랜잭션 상태"
- 2026-12-06 마지막 결과 칸이 성공한 실행의 결과 글을 "성공: …"으로 보이고 결과 칸 도구 설명이 그 줄 전체(앱 변경 267 둘째, `chromite/task-last-result-text`).
  "마지막 결과 칸의 결과 글". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Database Tasks 표의 마지막 결과 칸과 그 정렬(모든 작업 형식).
- 2026-12-11 SQL 스크립트 작업의 실행 결과 글 맨 앞에 무시한 오류 수(기본 너비의 마지막 결과 칸에서 잘리지 않게), 영어 문구 "{0} error(s) ignored"
  (앱 변경 318, `chromite/script-result-ignored-first`). "건너뛴 오류", "확인: 무시한 오류 수를 맨 앞에". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 스크립트 작업의 결과 글을 보이는 곳(마지막 결과 칸과 도구 설명, 그 칸의 글 정렬, 실행 기록, 예약 실행 포함).
- 2026-12-12 실행 기록의 시작 시각이 다시 읽을 때 분으로 잘리던 것을 고침: `startTimeMillis`를 함께 씀, 예전 기록·이전 버전은 `startTime`(분)을 그대로 읽음
  (앱 변경 321, `chromite/task-run-seconds`). "실행 기록의 시작 시각". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 실행 기록 읽기·쓰기,
  실행 순서와 마지막 실행(마지막 결과·마지막 실행·걸린 시간 칸, 로그 창, 끝난 알림), 간격 일정의 다음 실행.
- 2026-12-15 고친 작업을 저장할 때 작업 변수·묻기 설정·실행 문맥을 보존(`DTSavedTasks.storeTask`), Database Tasks의 작업 복사(앱 변경 355,
  `chromite/port-saved-task-variables-copy`, swt-parity C-43·C-43a). "작업 복사", "작업 변수", "확인: 작업 변수 보존과 작업 복사". 작업 파일 위치를
  `.chromite/tasks.json`으로 바로잡음.
- 2026-12-15 내보내기 작업의 끝난 뒤 명령이 마법사의 칸에 들어오고 그 칸대로 저장됨(앱 변경 #371, `chromite/port-export-command`). "SWT에서 저장한 작업"의
  형식 프로필 문장도 바로잡음(2026-11-08부터 칸이 있음).
- 2026-12-15 작업 변수 편집(스크립트 작업 대화상자의 변수 표, 내보내기 마법사의 변수…), 작업 로그에 저장된 값으로 쓴 변수 이름(손·최근 작업·예약 실행),
  도구 > 최근 작업(앱 변경 385, `chromite/port-saved-task-variables`, swt-parity C-43·C-43a, 사용자 결정 D45·D47). "작업 변수", "최근 작업",
  "확인: 작업 변수 편집, 작업 로그의 변수 줄, 최근 작업".
- 2026-12-25 내려받는 네이티브 클라이언트가 없어져 "로컬 클라이언트를 정하지 않으면" 항목의 이유를 고침(작업 714, [swing-backup-restore.md](swing-backup-restore.md) "로컬 클라이언트").
- 2026-12-26 결함 725: 실행 확인이 비울 테이블의 이름과 대상을 보임. 실행 중인지는 작업 관리자가 알아 예약 실행과 겹치지 않음([task-scheduling.md](task-scheduling.md)).
- 2026-12-26 작업 737(`chromite/task-737-script-task-reason`): 실패한 SQL 스크립트 작업의 기록에 까닭(서버 글, 번호, 상태)과 파일을 남김("실패의 까닭"). 전에는
  "Error executing script '파일'"뿐이고 창에는 파일과 번호가 없었다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 작업 형식의 마지막 결과 칸, 작업 실패 알림,
  예약 실행의 실패 알림.
- 2026-12-26 작업 742(`chromite/task-742-script-task-database`): SQL 스크립트 작업이 연결마다 DB·스키마를 저장하고 작업 자신의 세션에서 그곳부터 돎("스크립트가 도는 세션과
  DB", "확인: 스크립트가 도는 세션과 DB"). 전에는 주 세션이 그때 있던 DB에서 돌았다. PostgreSQL 수동 커밋에서 고른 스키마를 첫 롤백이 되돌리던 것도 고침. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: SQL 스크립트 작업의 손 실행과 예약 실행, Query Library 머리말 DB(확인하는 코드를 함께 씀), PostgreSQL 수동 커밋 연결의 기본 스키마 바꾸기(쿼리 창의 선택, 기본값으로 설정).
- 2026-12-27 작업 852(`chromite/task-852-saved-task-cancel`): 취소를 누른 실행을 그 취소로 끝났을 때만 "취소됨"으로 기록("실행을 취소했을 때의 결과"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 도구·SQL 스크립트·데이터 전송·네이티브 도구 작업의 취소, SQLite와 57014를 쓰는 드라이버의 문장 취소, 예약 실행의 실패 알림, 데이터 전송 마법사의 취소.
- 2026-12-27 작업 883(`chromite/task-883-task-commit-fails`): 끝내기 질문에서 고른 커밋·롤백이 실패하면 실행도 실패("끝내기 질문의 커밋이 실패했을 때"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 스크립트 작업의 끝내기 질문, 작업의 마지막 결과와 알림.
- 2026-12-27 작업 895(`chromite/task-895-export-task-parameters`): 매개변수가 있는 쿼리의 내보내기를 작업으로 저장하면 값도 작업 변수로 저장하고, 값이 없는 매개변수가 있는 작업
  실행은 그 이름으로 실패("작업 변수"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 저장된 내보내기·SQL 스크립트 작업의 손 실행과 예약 실행(전에 값이 없어도 성공으로 끝나던
  작업이 실패한다), 쿼리 창과 Query Library 결과의 내보내기 마법사.
- 2026-12-28 작업 963(`chromite/task-963b-script-task-batches`): SQL Server 스크립트 작업이 프로시저·함수·트리거의 정의부터 배치 끝까지 통째로 보내고 `GO n`을 되풀이함("SQL Server
  스크립트의 배치"). 전에는 `;`마다 보내 `BEGIN` 없는 프로시저가 잘린 채 저장되고 본문의 나머지가 실행됐다. 작업이 포함한 파일은 문장마다 보내 첫 오류에서 멈춘다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server·Sybase의 SQL 스크립트 작업(손 실행과 예약 실행)과 그 작업의 `@include`.
- 2026-12-28 작업 963(`chromite/task-963c-module-batch`): 본문을 통째로 두는 규칙을 스크립트 파서로 옮겨 쿼리 창과 같아짐("SQL Server 스크립트의 배치"). 본문의 `@set`·`@include` 줄이
  본문을 나누지 않는다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server·Sybase의 SQL 스크립트 작업.
- 2026-12-28 글이 있는데 문장을 찾지 못한 스크립트는 실패(작업 978, `chromite/task-978a-open-blocks`, "문장을 찾지 못한 스크립트"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL
  스크립트 작업, 포함한 파일.
- 2026-12-28 앞 스크립트가 남긴 트랜잭션을 작업의 "자동 커밋"이 묻지 않고 커밋하지 않음(작업 988, `chromite/task-988-typed-commit-mode`, [transactions.md](transactions.md) "입력한 SET autocommit").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스크립트가 여럿인 SQL 스크립트 작업.
- 2026-12-28 저장된 CSV 가져오기 작업을 열면 첫 화면의 형식 설정이 작업의 값을 보이고, 거기서 고친 값이 저장됨(작업 1106, `chromite/task-1106-import-task-options`). 전에는 새 가져오기의 기본값이 보이고, "다음"을 한 번 누르기 전에 고친
  값은 알림 없이 버려졌다. 마법사를 만들 때 이미 보인 첫 화면의 표가 작업의 설정으로 바뀌지 않았기 때문이다. 다른 화면을 다녀오면 옳은 값이 보였다. 내보내기와 복사 마법사는 같은 문제가 없다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 저장된 가져오기 작업의 편집.
- 2026-12-28 변수를 선언한 배치를 통째로 보냄(작업 970, `chromite/task-970-declare-batch`, "변수를 선언한 배치"). 가져온 행 수는 결과 집합 여럿의 합이다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  SQL Server·Sybase의 SQL 스크립트 작업, 포함한 파일, 결과 집합이 여럿인 문장의 작업 결과 글.
- 2026-12-29 작업 변수의 중괄호 안 상대 날짜(로드맵 8, 위 "작업 변수"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 작업 변수가 있는 데이터 내보내기와 SQL 스크립트 작업.
- 2026-12-29 효과가 없던 시간 제한을 없앰(작업 1274, `chromite/task-1274-task-time-limit`), 위 "없앤 시간 제한". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 저장된 작업의 읽기·저장·실행·취소, 예약 실행.
- 2026-12-30 SQL*Plus의 로그온 명령에 쓸 수 없는 이름, 암호, 주소를 거절함(작업 1344). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle의 네이티브 스크립트 실행과 그 작업.
