# 지원 도구 (Help 메뉴)

## 목적

문제를 알릴 때 필요한 정보를 비밀 없이 한 파일로 모으고, 설정이 꼬였을 때 데이터를 잃지 않고 기본값으로 돌아가고,
남은 기록을 한 곳에서 지운다. SWT 판의 Help 메뉴에 있던 세 명령(`CollectDiagnosticInfoHandler`, `ResetSettingsHandler`,
`ClearHistoryHandler`)을 Swing으로 옮긴 것이다(SWT 이식 P38, 결정 D16·D17·D18).

| 메뉴 | 한국어 | 하는 일 |
|---|---|---|
| Help > Collect Diagnostic Information… | 도움말 > 진단 정보 모으기 | 담길 파일 목록을 보이고, 고른 zip 파일 하나에 저장 |
| Help > Clear History… | 도움말 > 기록 지우기 | 쿼리 기록, 최근 파일, 연결 기록, 되돌리기 스크립트를 골라 지움 |
| Help > Reset Settings… | 도움말 > 설정 초기화 | 다음 시작 때 백업한 뒤 옵션과 창 배치를 기본값으로 |

Help 메뉴의 순서는 세 명령, 구분선, About이다. macOS에서는 About이 앱 메뉴에 있어 Help 메뉴에는 세 명령만 있다([mac-ui.md](mac-ui.md)).

## 구조

모두 `com.seizia.chromite.ui.swing` 번들 안이다. 다른 번들, 확장 포인트, 설정 키를 더하지 않았다.

| 클래스 | 역할 |
|---|---|
| `SupportCommands` | 세 명령의 대화상자와 흐름, 다음 시작 때 초기화 결과 알림 |
| `DiagnosticBundle` | 진단 파일에 담을 항목(`plan`)과 zip 쓰기(`write`) |
| `DiagnosticFilter` | 로그와 값에서 비밀·연결 정보를 지우는 거르개 |
| `SettingsReset` | 초기화 예약 표시 파일, 시작할 때 백업과 초기화 |
| `MainFrame.createMenuBar` | Help 메뉴 항목 |
| `ChromiteSwingApplication.run` | 작업 공간을 잠근 뒤, 설정 저장소를 만들기 전에 `SettingsReset.applyAtStart` |
| `RecentFiles.clear`, `ConnectionHistory.clear`·`count` | 기록 지우기가 부르는 곳 |
| `internal/SupportMessages`(.properties, _ko) | 화면 문구(영어, 한국어) |

## 진단 정보 모으기

### 흐름

1. 담길 파일과 설명, 빼는 것을 보인다. 단추는 저장 / 취소, 기본은 취소다.
2. 저장 대화상자. 기본 이름은 `chromite-diagnostics-<날짜-시각>.zip`. 이미 있는 파일이면 바꿀지 묻는다.
3. 진행 대화상자에서 모은다(취소할 수 있음). 같은 폴더의 `<이름>.part`에 다 쓴 뒤 옮기므로 취소나 실패가 반쯤 쓴 파일을 남기지 않는다.
4. 저장한 곳을 보이고 폴더 열기 / 닫기(기본)를 고른다.

파일은 사용자가 고른 곳에만 쓰고 어디로도 보내지 않는다.

### 담는 것

| zip 안의 파일 | 내용 |
|---|---|
| `contents.txt` | 이 목록과 거른 방법 |
| `system.txt` | 제품 이름·버전(빌드 한정자 포함)·빌드 시각, 운영체제와 아키텍처, Java 버전·공급자·VM, 로캘·시간대·파일 인코딩, 프로세서 수, 힙(사용·확정·최대), 물리 메모리(전체·여유), 화면 크기·위치·배율, 프로젝트·연결·지금 연결된 연결의 수, JVM 인수(`-D` 값은 평범한 값일 때만) |
| `bundles.txt` | OSGi 번들의 이름, 버전, 상태 |
| `drivers.txt` | 연결이 쓰는 드라이버와 사용자가 추가한 드라이버: ID, 이름, 드라이버 클래스, 쓰는 연결 수, 라이브러리(Maven 좌표 또는 파일 이름만, 종류, 꺼짐, 파일 있음·없음, 네트워크 경로는 확인하지 않음) |
| `settings.txt` | Chromite 번들(`com.seizia.chromite*`)의 사용자 설정 키와 값 |
| `logs/.log` | Eclipse 플랫폼 로그(있을 때) |
| `logs/chromite-debug*.log` | 회전된 디버그 로그(오래된 것부터)와 지금 디버그 로그 |

### 넣지 않는 것

OS 보안 저장소와 자격 증명 파일, 연결 설정 파일(`.chromite/data-sources*.json`), 쿼리 기록(`chromite-query-history.jsonl`),
쿼리 창 복원 파일, 스크립트와 쿼리 라이브러리, 작업 실행 로그, 쿼리 관리자 로그 파일. SWT 판은 작업 실행 로그를 넣었으나 실행한 SQL과
결과가 그대로 들어 있어 뺐다.

### 거르기 (`DiagnosticFilter`)

늘 켜져 있다(SWT 판은 거르기를 끌 수 있었다). 지운 자리는 `[removed]`다.

- 로그는 구조 줄만 남긴다: 시각으로 시작하는 로그 줄(앞의 `[문맥]` 포함), 예외 첫 줄, 스택 프레임(`at ...`), `Caused by:`·`Suppressed:`·
  `... n more`, 플랫폼 로그의 `!ENTRY`·`!MESSAGE`·`!STACK` 같은 머리 줄. 나머지 줄(SQL 본문, 결과, 여러 줄 메시지의 이어지는 줄)은
  `[n line(s) removed]`로 개수만 남긴다.
- 남긴 줄(스택 프레임 제외)에서 차례로 지운다.
  1. 알려진 값: 이 작업 공간의 열린 프로젝트에 있는 연결과 네트워크 프로필에서 모은 값(연결 이름·설명, 호스트, 서버, 데이터베이스, 사용자,
     비밀번호, URL, 드라이버·공급자·인증 속성 값, 기본 카탈로그·스키마, 초기 쿼리, 터널·프록시의 사용자·비밀번호·속성), 프로젝트 이름,
     OS 사용자 이름·홈, 컴퓨터·도메인 이름, 작업 공간·설치 폴더, `CHROMITE_DATA`. 대소문자를 가리지 않는다. 2~3자 값은 낱말 전체만,
     1자 값과 숫자뿐인 값, `true`·`false`는 쓰지 않는다. 값은 메모리에서만 쓰고 파일에 남기지 않는다.
  2. URL(`jdbc:`, `file:`, `scheme://`), 메일 주소.
  3. `password=`, `user=`, `host=`, `server=`, `database=`, `url=` 같은 키의 값(키는 남김).
  4. SQL로 보이는 부분(SQL 낱말로 시작하는 곳이나 Oracle 드라이버의 오류가 문장 앞에 쓰는 `SQL =`부터 줄 끝까지).
  5. 따옴표 안의 글('..', "..", \`..\`).
  6. 경로(Windows, UNC, 둘 이상 단계의 Unix 경로).
  7. IPv4·IPv6 주소, 도메인 이름(첫 마디가 `java`, `javax`, `com`, `org`, `net`, `io` 같은 Java 패키지 이름이면 남김).
- 설정 값은 키에 비밀·경로·이름·주소·기록을 뜻하는 말(pass, token, key, host, server, user, url, path, folder, file, name, recent,
  history 등)이 없고, 값이 참·거짓·숫자·40자 이하의 짧은 낱말이고, 알려진 값이 아닐 때만 보인다. JVM `-D` 인수도 같다.

### 오류에 실린 문장 (2026-12-29, 작업 1317)

Oracle 드라이버는 서버가 거절한 문장을 오류의 원인(`oracle.jdbc.OracleDatabaseException`)에 넣고, 그 예외를 글로 바꾸면 문장이 나온다.
26.5.1까지는 플랫폼 로그(`.metadata/.log`)나 디버그 로그에 이렇게 쿼리 창에서 실행한 문장이 남았다. 문장은 쿼리 기록과 창 복원 파일에만 둔다.

- `LoggedError.of`가 로그에 쓸 오류를 만든다. 문장이 든 원인은 종류 이름과 메시지(서버의 오류 글)만 쓰고, 다른 메시지와 스택은 그대로다. 문장이 든
  원인은 메시지의 모양이 아니라 예외의 종류로 안다. 그런 원인이 없으면 오류를 그대로 쓴다.
- 쓰는 곳:
  - `Log`: 플랫폼 로그, 디버그 로그, 작업의 실행 로그.
  - `AbstractJob`: 실패한 결과(오류와 경고). Eclipse의 작업 관리자가 그 결과를 스스로 플랫폼 로그에 쓴다.
  - `AIToolExecutor`: Agent 도구의 오류를 디버그 로그에 쓸 글.
  - `ChromiteSwingApplication.initDriverLog`: 드라이버가 `java.util.logging`에 스스로 쓰는 기록. 표준 오류를 거쳐 디버그 로그에 들어간다. Oracle
    드라이버는 취소된 문장의 오류를 이렇게 쓴다.
  - `TaskRunJob`(작업 1319): 저장된 작업의 실행 기록에 남기는 스택. Database Tasks의 마지막 결과가 이 스택의 가장 안쪽 원인을 보일 수 있다. 기록의 오류 글은
    예외의 메시지라 문장이 없었다. 실행한 문장을 차례로 적는 작업의 실행 로그는 그대로다.
- 상태의 글(`GeneralUtils.getExceptionMessage`)에도 문장이 없다. 그래서 상태로 여는 오류 창은 문장 없이 서버의 오류 글만 보인다.
- 부르는 쪽이 받는 오류와 상태에 든 오류는 그대로다. 쿼리 창이 오류 위치를 그 원인에서 읽고, 화면이 상태에 든 예외의 종류로 창을 고른다(끊긴 연결,
  드라이버 클래스, 취소). 사본은 종류를 잃으므로 로그에 쓸 때만 만든다. 실패한 작업의 결과만 사본을 담고, 그것을 읽는 화면은 글만 쓴다.
- 26.5.1까지의 로그에 남은 줄은 고치지 않는다. 진단 정보에는 담기 전에 거르개가 지운다. 전에는 거르개가 아는 SQL 낱말로 시작하지 않는 문장(PL/SQL 블록,
  `COMMENT`, `LOCK TABLE`)이 따옴표 안의 글만 빠지고 남았다.
- 드라이버가 오류 메시지 자체에 문장을 넣으면(H2) 로그에도 남는다. 메시지를 빼면 오류를 알 수 없다.

## 기록 지우기

한 대화상자에서 고른다. 단추는 지우기 / 취소, 기본은 취소다. 각 항목에 지금 수를 보이고, 비어 있는 기록은 고를 수 없다.
지운 뒤 지운 항목을 알림으로 보인다. 다시 시작하지 않는다.

| 항목 | 지우는 것 |
|---|---|
| 쿼리 기록 | `.metadata/chromite-query-history.jsonl`의 모든 항목(`QueryHistory.clear`, 열린 Query History 창도 비워짐) |
| 최근 파일 | 설정 `sqlEditor.recentFiles`(File > Recent Files) |
| 연결 기록 | 설정 `connectDialog.serverHistory.<드라이버>`(드라이버별 서버 이름)와 `connectDialog.recentDrivers`(최근 데이터베이스 종류) |
| 되돌리기 스크립트 | `.metadata/chromite-undo`의 되돌리기 스크립트(`UndoScripts.deleteAll`, [undo-script.md](undo-script.md)) |

지우는 것은 저장된 기록뿐이다. 실행 중인 문장, 열린 트랜잭션, 세션, 쿼리 관리자의 목록과 트랜잭션 로그는 건드리지 않는다. 쿼리 관리자의
지우기처럼 실행 중이거나 열린 트랜잭션의 행을 감추는 일이 없고, 지운 뒤 끝나는 문장은 평소처럼 쿼리 기록에 새로 남는다.
SWT 판의 내장 브라우저 쿠키 지우기는 Swing에 내장 브라우저가 없어 해당이 없다.

## 설정 초기화

### 흐름

1. 확인: 다음 시작 때 옵션과 창 배치가 기본값으로 돌아가고, 지금 파일을 먼저 백업하는 곳, 그대로 두는 것(연결, 스크립트,
   쿼리 라이브러리, 예약 실행, 드라이버 파일, 기록, 저장된 비밀번호)을 말한다. 단추는 다음 시작 때 초기화 / 취소, 기본은 취소다.
2. 고르면 작업 공간의 `.metadata/chromite-reset-settings` 표시 파일만 쓴다. 이미 정해져 있으면 초기화하지 않기 / 닫기(기본)를 보인다.
3. 다음 시작: 작업 공간을 잠그고 작업 공간 위치 옮기기를 한 뒤, 설정 저장소를 만들기 전에 초기화한다. 결과는 디버그 로그에 한 줄,
   메인 창이 뜬 뒤 알림으로 보인다(되돌림 / 바꾸지 않음 / 일부만 됨).

앱이 설정과 창 배치를 메모리에 들고 있다가 끝날 때 다시 저장하므로 실행 중에는 바꾸지 않는다. Swing에는 앱을 다시 띄우는 일반 경로가
없어(업데이트 도우미만 다시 시작함) 사용자가 다음에 켤 때 한다.

### 초기화하는 파일

모두 작업 공간의 `.metadata` 아래다.

| 파일 | 처리 |
|---|---|
| `.plugins/org.eclipse.core.runtime/.settings/com.seizia.chromite.*.prefs` | 아래의 남기는 키만 두고 다시 씀. 남는 키가 없으면 지움 |
| `chromite-window-layout-*.xml` | 지움(도구 창 배치가 기본으로) |

모델 설정도 제품 번들 노드에 저장되므로 옵션(Tools > Options)의 값은 모두 첫 줄의 파일에 있다. 창 위치·크기, 도구 창 자리,
Registered Servers의 펼침 상태, Object Explorer에 연 서버 목록도 이 파일에 있어 기본값으로 돌아간다(Object Explorer는 다시 모든 연결을 보인다).

남기는 키(연결과 데이터가 기대는 값):

| 키 | 이유 |
|---|---|
| `eclipse.preferences.version` | 파일 형식 |
| `queryLibrary.roots` | 쿼리 라이브러리 루트(공유 폴더 포함) |
| `queryLibrary.lastValues.*`, `queryLibrary.schedule.active.*`, `queryLibrary.alert.*` | 쿼리 라이브러리의 마지막 값, 이 PC의 예약 실행, 알림 상태 |
| `databaseTasks.schedule.active.*` | 이 PC의 데이터베이스 작업 예약 |
| `ui.drivers.*` | 드라이버 파일 폴더, 전역 라이브러리, 오프라인 모드(내려받지 않음), 드라이버 소스 |
| `ui.maven.*` | Maven 저장소 |
| `sqlEditor.recentFiles`, `connectDialog.serverHistory.*`, `connectDialog.recentDrivers` | 기록. 기록 지우기가 따로 맡음 |

건드리지 않는 것: 연결(`.chromite/data-sources*.json`)과 자격 증명, 스크립트, 쿼리 라이브러리 파일, 쿼리 기록, 쿼리 창 복원 파일,
`.plugins` 아래의 다른 파일(드라이버 설정, 연결 유형, SQL 템플릿 등), Eclipse·OSGi 설정, OS 보안 저장소.

### 백업

바꿀 파일을 모두 `.metadata/chromite-reset-backups/<yyyyMMdd-HHmmss>/`에 같은 상대 경로로 먼저 복사하고, 그 뒤에만 바꾼다.
복사가 하나라도 실패하면 아무것도 바꾸지 않는다. 바꾸는 중 실패하면 거기서 멈추고 백업 위치와 함께 알린다. 표시 파일은 성공·실패
모두 지운다(실패가 매 시작마다 되풀이되지 않게). 백업은 최근 10개만 둔다. 되돌리려면 앱을 끈 채 백업 폴더의 파일을 같은 자리로 복사한다.

IP 주소 선호([platform-startup.md](platform-startup.md))는 작업 공간을 잠그기 전에 설정 파일을 직접 읽으므로, 초기화한 그 시작에는
이전 값이 쓰이고 다음 시작부터 기본값이다.

## 설계 결정

- **초기화 범위를 SWT보다 좁힘.** SWT 판은 `.metadata/.plugins/*`(core.resources 빼고)를 모두 지워 드라이버 설정, 연결 유형, 템플릿까지
  사라졌다. Swing 판은 Chromite 설정 파일과 창 배치만, 데이터에 묶인 키를 남기고 되돌린다.
- **진단 파일의 거르기는 늘 켜짐.** 끄는 선택을 두면 실수로 비밀이 담긴 파일을 보낼 수 있다. 로그는 줄을 지우는 쪽(남길 줄만 고름)으로
  거른다. 모르는 모양의 줄은 남기지 않는다.
- **기록 지우기는 저장된 기록만.** 실행 중인 일과 트랜잭션은 보지도 바꾸지도 않으므로 열린 트랜잭션을 묻는 단계가 필요 없다.

## upstream(SWT) 대비

| 항목 | SWT 판 | Swing 판 |
|---|---|---|
| 진단 정보 | 설정 요약, 플랫폼 로그, 작업 로그, 디버그 로그. 거르기는 고를 수 있음 | 위 표. 작업 로그 뺌, 거르기 늘 켜짐, 담길 파일을 저장 전에 보임 |
| 설정 초기화 | 확인 뒤 다시 시작, `.plugins` 전체 지움, 백업 없음 | 다음 시작 때, 백업 먼저, Chromite 설정 파일과 창 배치만 |
| 기록 지우기 | 확장 포인트 `clearHistoryHandler`로 모은 항목, 다시 시작 | 네 항목 고정, 다시 시작 없음 |

## 확인

`chromite/port-support-tools`에서 빌드한 앱을 빈 작업 공간으로 실행해 확인했다(앱 안 테스트 에이전트로 조작, 앱 창만 캡처).

- 진단 정보: 테스트 PostgreSQL 연결 하나를 만들어 연결하고, 표시 문자열을 넣은 SELECT 하나와 없는 테이블을 읽어 오류가 나는 SELECT 하나를
  실행한 뒤 영어·한국어로 세 번 모았다. 원래 로그에는 표시 문자열과 서버 주소가 있었고, zip 안에서는 서버 주소, 연결 이름, 표시 문자열,
  비밀번호(메모리에서 비교), OS 사용자 이름·홈, 컴퓨터 이름, 작업 공간 폴더, `jdbc:` URL, `SELECT` 문이 모두 0건이었다. 사용자·데이터베이스
  이름(`postgres`)은 번들 이름(`...ext.postgresql`)과 스택 프레임의 클래스 이름(`org.postgresql...`)에만 나왔다. 저장 전 목록, 저장 / 취소(취소가
  기본), 고른 파일만 생기고 `.part`가 남지 않음을 확인했다.
- 기록 지우기: 쿼리 기록 2, 최근 파일 1, 연결 기록 2를 지운 뒤 모두 0. 빈 기록은 고를 수 없음, 지운 항목 알림.
- 설정 초기화: 옵션 하나를 바꾸고 예약한 뒤 끝내고 다시 시작했다. 표시 파일이 지워지고, 백업 폴더에 설정 파일과 창 배치 파일이 원래와 같은
  해시로 있었고, 바꾼 옵션은 기본값, 남기는 키(최근 파일, 연결 기록)와 연결은 그대로, 알림에 백업 위치가 보였다. 예약 뒤 다시 열면
  초기화하지 않기 / 닫기(닫기가 기본).
- macOS의 Help 메뉴는 확인하지 못했다(macOS 장비 없음).

## 변경 이력

- 2026-12-15 최초 작성: Help 메뉴의 진단 정보 모으기, 기록 지우기, 설정 초기화(앱 변경 388, `chromite/port-support-tools`, SWT 이식 P38,
  결정 D16·D17·D18).
- 2026-12-26 작업 718(`chromite/task-718-undo-script`): 기록 지우기에 되돌리기 스크립트([undo-script.md](undo-script.md)).
- 2026-12-29 작업 1177(`chromite/task-1177-settings-file-protection`): 진단 정보가 네트워크 경로의 드라이버 파일을 열어 보지 않음. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1317(`chromite/task-1317-statement-in-logs`): Oracle이 거절한 문장이 로그에 남지 않음, 진단 정보의 거르개가 옛 줄의 문장을 첫 낱말을 가리지
  않고 지움. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1319(`chromite/task-1319-task-run-record`): 작업의 실행 기록에도 Oracle이 거절한 문장이 남지 않음. 회귀 테스트는 실행하지 않았다.
