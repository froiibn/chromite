# 작업 영역 전환과 잠긴 작업 영역

## 목적

SWT 제품에 있던 두 가지를 Swing 제품에 옮긴다([swt-parity/A-platform.md](swt-parity/A-platform.md) A-S3, 결정 D11, 이식 P35).

- 앱 안에서 작업 영역을 바꾸기(File > Switch Workspace: 최근 작업 영역과 Other).
- 시작할 때 작업 영역이 다른 실행 중인 Chromite에 잠겨 있으면 다른 작업 영역을 고르거나 끝내기. "잠금 무시"는 두지 않는다(D11).

## 전과 후

| | 전 | 후 |
|---|---|---|
| 작업 영역을 바꾸는 방법 | 끝낸 뒤 `-data`로 다시 시작(바로 가기를 고쳐야 함) | File > Switch Workspace: 최근 작업 영역(지금 것 제외)과 Other(폴더 고르기). 끝내기 경로의 질문을 거쳐 고른 작업 영역으로 다시 시작 |
| `-data` 없는 시작 | 늘 `CHROMITE_WORKSPACE` 또는 `<데이터 폴더>\workspace6` | `CHROMITE_WORKSPACE`가 없으면 마지막에 쓴 작업 영역(그 폴더가 없으면 기본 작업 영역) |
| 잠긴 작업 영역 | "작업 영역을 잠글 수 없음" 안내만 하고 끝남 | 같은 안내에 [다른 작업 영역] / [끝내기]. 고른 폴더도 잠겨 있으면 다시 물음 |

SWT 제품(삭제 직전 `263b8ddb45`)이 한 것:

- File 메뉴 끝, Exit 앞의 Switch Workspace(Eclipse `IDEActionFactory.OPEN_WORKSPACE`, `ApplicationActionBarAdvisor`): 최근 작업 영역 목록과 Other…(작업 영역 고르기 대화상자). 고르면 Eclipse 런처의 다시 실행(`EXIT_RELAUNCH`)으로 그 작업 영역에서 다시 시작했다.
- 최근 작업 영역은 Eclipse 설정(구성 영역)과 데이터 폴더의 `.workspaces`(`ChromiteWorkspaces`)에 두고, `-data` 없는 시작은 그 첫 줄의 작업 영역을 열었다(`ChromiteApplication.setIDEWorkspace`).
  첫 줄을 고친 것은 `-data` 없는 시작(`setIDEWorkspace`의 `fetchRecentWorkspaces`)과 Switch Workspace뿐이다. `-data`로 준 작업 영역이면 `setIDEWorkspace`가 바로 돌아가 목록에 적지 않았다.
- 잠긴 작업 영역: "Can't lock workspace … You may ignore it …"와 [무시] [다시 시도] [중단](`setDefaultWorkspacePath`). 무시하면 잠금 없이 같은 작업 영역을 썼다.

## 구조

| 위치 | 내용 |
|---|---|
| `plugins/com.seizia.chromite.ui.swing/.../WorkspaceSwitch.java` | 최근 작업 영역 파일, 시작할 작업 영역, File > Switch Workspace 메뉴, 전환 요청, 다시 실행(종료 데이터), 폴더 고르기, 잠금 확인 |
| `ChromiteSwingApplication.run`, `lockWorkspace`, `showLockedDialog` | 시작할 작업 영역 정하기, 잠근 작업 영역을 최근 목록 맨 앞에, 잠긴 작업 영역의 질문, 메인 창이 전환으로 닫혔을 때 다시 실행 |
| `MainFrame.createMenuBar`, `confirmExit` | File 메뉴의 Switch Workspace(File 메뉴를 열 때 채움), 전환일 때 "끝내시겠습니까?"를 묻지 않음 |
| `CoreMessages` | `workspace_menu_switch`, `workspace_menu_other`, `workspace_choose_title`, `workspace_locked_other`(영어·한국어). 잠금 안내 문구는 기존 `app_cant_lock_*` |

모델 번들, 런처, 설치 프로그램은 바꾸지 않았다.

## 동작

### File > Switch Workspace

- File 메뉴의 Settings 항목들 뒤, Exit 앞(SWT와 같은 자리). macOS에서는 두지 않는다(아래 "다시 시작").
- 하위 메뉴: 최근 작업 영역(지금 작업 영역은 빼고, 번호 붙임), 구분선, Other…(한국어 "다른 작업 영역"). File 메뉴를 열 때마다 채운다(Recent Files와 같은 방식).
- Other는 폴더 고르기(제목 "Choose Workspace" / "작업 영역 선택", 지금 작업 영역의 상위 폴더에서 시작). 없는 이름을 입력하면 그 폴더가 새 작업 영역이 된다.
- 고른 작업 영역이 지금 것과 같으면 아무것도 하지 않는다. 다른 실행 중인 Chromite가 잠근 작업 영역이면 "작업 영역을 잠글 수 없음"을 보이고 전환하지 않는다(잠금 파일을 만들지 않고 확인).
- 그 밖에는 메인 창의 끝내기 경로(`MainFrame.requestExit`)를 탄다. 업데이트의 [지금 다시 시작]과 같은 방법이다(전환 요청을 세우고 창 닫기 이벤트):
  저장하지 않은 쿼리 창·결과 변경, 테이블 디자이너, 디버거, 실행 중인 작업(`RunningJobsCheck`), 열린 트랜잭션(`ExitTransactionCheck`: 커밋 / 롤백 / 취소)을 끝낼 때와 똑같이 묻는다.
  어느 질문에서든 취소하면 창과 작업 영역이 그대로이고 전환 요청도 지운다. "Chromite를 끝내시겠습니까?"는 묻지 않는다(사용자가 메뉴에서 고른 것).
- 창이 닫히면 업데이트는 적용하지 않는다(설치 프로그램이 새로 시작한 Chromite를 만나 실패한다). 받아 둔 업데이트는 다음에 그냥 끝낼 때 적용된다.

### 다시 시작

- Eclipse 런처의 다시 실행을 쓴다(SWT 제품의 Switch Workspace와 같다). 앱이 `IApplication.EXIT_RELAUNCH`(24)를 돌려주고 종료 데이터 `eclipse.exitdata`에 `-data\n<폴더>\n`을 두면,
  런처가 처음 받은 인수(`-configuration`, `-nl` 등)를 그대로 두고 그 뒤에 이 인수를 붙여 같은 실행 파일을 다시 시작한다. 뒤의 `-data`가 앞의 것을 이긴다.
  환경 변수(`CHROMITE_DATA` 등)는 새 프로세스가 물려받는다.
- 기대는 런처의 동작: Java 쪽 `org.eclipse.equinox.launcher.Main.setExitData`는 `eclipse.exitdata`를 네이티브 런처에 넘기기만 하고, 다시 실행 명령은 네이티브 런처가 만든다.
  네이티브 소스는 대상 플랫폼에 없어 실행으로 확인했다(2026-12-15, `org.eclipse.equinox.executable` 3.8.3400.v20260804-1928, Windows x86_64).
  새 프로세스의 명령줄은 `<실행 파일> --launcher.oldUserArgsStart <처음 인수> --launcher.oldUserArgsEnd <처음 인수> -data <고른 폴더> -vmargs <처음 VM 인수>`였고,
  새 프로세스는 고른 폴더를 인스턴스 위치로 열었다(File > Switch Workspace와 `-data` 시작의 잠긴 작업 영역 질문 둘 다). Eclipse IDE의 Switch Workspace처럼 VM·VM 인수까지 담은 명령줄 전체를 넣지 않아도 된다.
  Linux는 같은 네이티브 코드지만 실행해 보지 않았다.
- 업데이트의 다시 시작(`UpdateService.applyAtExit`, 모델 번들의 도우미)은 쓰지 않았다: 인수 없이 런처를 다시 실행해 작업 영역을 넘길 수 없고, 개발 빌드에서는 꺼져 있으며,
  받아 둔 업데이트를 설치한다(모든 사용자 설치면 관리자 확인). 바꾸려면 모델 번들을 고쳐야 한다.
- macOS에서는 앱이 `System.exit`로 끝나(`MacOSMainThread`) 런처가 다시 실행하지 못하므로 메뉴를 두지 않는다. 런처 없이 실행한 경우(`eclipse.launcher` 없음)도 같다.
- 다시 실행하기 전에 고른 작업 영역을 최근 목록 맨 앞에 둔다. 그래서 다시 실행이 되지 않아도 다음 `-data` 없는 시작은 그 작업 영역을 연다.
- 처음 인수가 다시 붙으므로 처음 시작의 파일 인수도 다시 온다. File > Switch Workspace의 다시 실행은 종료 데이터에 `--chromite.switchedWorkspace`를 더 붙여
  새 프로세스가 그 파일들을 다시 열지 않게 한다(처음 시작이 이미 열었다). 잠긴 작업 영역 질문의 다시 실행은 아직 열지 않았으므로 붙이지 않는다([single-instance.md](single-instance.md)).

### 최근 작업 영역

- 파일: 데이터 폴더의 `.workspaces`(Windows `%APPDATA%\ChromiteData\.workspaces`, `CHROMITE_DATA`가 있으면 그 아래 `ChromiteData`). SWT 제품과 같은 이름·형식: UTF-8, 한 줄에 절대 경로 하나, 첫 줄이 마지막에 쓴 작업 영역, 최대 10개.
  여러 작업 영역의 목록이라 작업 영역 안에 두지 않는다. 구성 영역(`-configuration`)에는 쓰지 않는다.
- 첫 줄을 쓰는 것은 둘뿐이다: `-data` 없는 시작이 잠근 작업 영역(마지막에 쓴 것, 기본 작업 영역, 잠긴 작업 영역 대신 고른 것)과 다시 시작(File > Switch Workspace, `-data` 시작에서 잠긴 작업 영역 대신 고른 것).
  `-data`로만 연 작업 영역은 SWT처럼 적지 않는다. 두 번째 실행이나 프로젝트 바로 가기의 `-data` 한 번이 다음의 보통 시작을 바꾸지 않게 하기 위해서다.
- `-data`와 `CHROMITE_WORKSPACE` 없이 시작하면 첫 줄의 작업 영역을 연다. 그 폴더가 없으면 기본 작업 영역(`<데이터 폴더>\workspace6`)을 연다(지워진 작업 영역을 빈 폴더로 되살리지 않는다).
  `CHROMITE_WORKSPACE`는 사용자가 정한 값이라 그대로 우선한다.
- 고치기 전 작업 공간 복사(`WorkspaceLocationMigration`, [workspace-location.md](workspace-location.md))는 기본 작업 영역에만 한다. 사용자가 고른 작업 영역은 그대로 쓴다.

### 작업 영역의 경로

Equinox는 작업 영역의 위치를 URL로 받고, Windows에서는 URL의 경로를 풀지 않고 그대로 폴더 이름으로 쓴다(`BasicLocation.set`. 그 폴더가 없고 푼
이름의 폴더가 있을 때만 푼 이름을 쓴다). 26.5.0까지는 인코딩한 URL(`Path.toUri`)을 주어, 경로에 빈칸이나 `%`, `^`, 대괄호 같은 글자가 있으면 이름이
인코딩된 옆 폴더에 작업 영역을 만들었다. 계정 폴더 이름에 빈칸이 있으면 `C:\Users` 바로 아래에 새 폴더를 만들 권한이 없어 처음 시작이 되지 않았다.
네트워크 경로(`\\서버\공유`)는 서버 이름이 빠져 현재 드라이브의 폴더가 되었다.

- `WorkspaceSwitch.getLocation`은 인코딩한 URL이 다른 폴더를 가리킬 때만 인코딩하지 않은 URL(`File.toURL`)을 준다. 보통 경로, macOS, Linux는
  전과 같은 URL이다(macOS와 Linux에서는 Equinox가 경로를 푼다. 소스로 확인했고 실행하지 않았다). 시작(`lock`)과 잠금 확인(`isLocked`)이 함께 쓴다.
- 그런 경로의 폴더와 `-data`로 준 폴더는 Equinox가 잠그기 전에 만든다(`WorkspaceSwitch.createFolder`). Equinox가 쓰는 `File.mkdirs`는 닿지 않는 네트워크 폴더에서 끝없이 자신을 부른다(JDK 25에서 확인).
- `#`이 있는 경로는 어느 URL로도 Equinox가 `#` 앞까지만 쓴다(`a#b`를 주면 `a`를 연다). 그래서 File > Switch Workspace와 잠긴 작업 영역의
  [다른 작업 영역]은 그런 폴더를 받지 않고 이유를 말한다(`WorkspaceSwitch.checkPath`).
  `-data`와 `CHROMITE_WORKSPACE`로 준 경로, 최근 목록 첫 줄의 경로는 전과 같이 `#` 앞까지의 폴더를 연다. 그 폴더에 사용자의 작업 영역이 이미 있을 수 있어
  막지 않는다. 실제로 연 폴더는 시작 로그의 `Instance path`에 있다.
- 이미 인코딩된 폴더에 있는 작업 영역은 계속 연다. 옮기거나 합치거나 지우지 않는다.
  - 최근 목록 첫 줄의 작업 영역은 적힌 폴더 그대로 연다. 목록에는 실제로 연 폴더가 적혀 있다.
  - 적힌 것이 없거나, 그 폴더가 없거나, `CHROMITE_WORKSPACE`가 있으면 전 버전이 쓰던 폴더에 Chromite 작업 영역이 있을 때 그것을 열고, 없으면 제 폴더를
    연다(`getDefaultWorkspace`). 둘 다 있으면 모든 전 버전처럼 인코딩된 쪽이다. 작업 영역인지는 `WorkspaceLocationMigration.isChromiteWorkspace`로
    본다: 실패한 시작이 남긴 잠금 파일이나 빈 `.metadata`는 작업 영역이 아니다.

### 잠긴 작업 영역

- 잠그지 못하면 먼저 그 작업 영역을 쓰는 Chromite에 넘겨 본다: 받으면 그 Chromite가 앞으로 오고(파일 인수가 있으면 열고) 이 시작은 안내 없이 끝난다.
  답이 없거나 넘길 상대가 아니면(죽은 실행이 남긴 파일, 다른 프로그램의 잠금, 다른 사용자) 아래 안내로 간다([single-instance.md](single-instance.md)). 넘기는 것은 처음 정한 작업 영역뿐이다.
- 안내 창은 주 창 없이 끝나는 다른 시작 안내처럼 소유자 없는 자기 창이다(작업 표시줄 단추, [exit-process.md](exit-process.md) "원인 2").
  문구는 그대로("작업 영역을 잠글 수 없음", "{0}의 작업 영역을 잠글 수 없습니다. 다른 Chromite 인스턴스가 실행 중인 것 같습니다."), 단추는 [다른 작업 영역](기본) / [끝내기]. Esc·제목 표시줄 X는 끝내기.
- 폴더를 만들거나 쓸 수 없으면(권한, 연결되지 않은 드라이브) 같은 창이 잠김 대신 그 이유를 말한다("작업 영역을 열 수 없음", `app_cant_open_*`).
  닿지 않는 네트워크 폴더도 그렇다. `-data`로 주거나 File > Switch Workspace로 고르면 26.5.1까지는 창 없이 멈춰 있었다.
- [다른 작업 영역]은 이 창 위에 폴더 고르기를 연다. 취소하면 안내 창이 남는다.
- `-data` 없는 시작(최근·기본 작업 영역): 이 프로세스에서 고른 폴더를 잠근다. 그것도 잠겨 있으면 다시 묻는다.
- `-data`로 준 작업 영역: 인스턴스 위치는 한 번 정해지면 바꿀 수 없어(Equinox `Location.set`) 이 시작은 끝나고 런처가 고른 폴더로 다시 시작한다. macOS에서는 전처럼 안내만 한다.
- 업데이트 뒤 첫 시작이면 전처럼 업데이트 창이 실패를 보인다(`UpdateProgress.showStartFailure`).
- 잠금 무시는 없다(D11). 두 프로세스가 한 작업 영역을 쓰면 설정·연결 파일이 서로 덮인다.

### 새 작업 영역에 생기는 것

작업 영역이 아닌 폴더(빈 폴더, 새 이름)를 고르면 첫 시작처럼 시작이 만든다. 폴더를 옮기거나 복사하거나 지우지 않는다.
없는 폴더면 만들고, 그 안에 `.metadata`(잠금 파일 `.lock`, 로그, Eclipse 리소스·설정, `chromite-recovery`, `chromite-workspace.properties`),
기본 프로젝트 `General`(`.project`, `.settings`), `QueryLibrary`가 생긴다. 연결은 없다(연결은 작업 영역마다 따로다).

## upstream 대비 변경점

- DBeaver(SWT)는 Eclipse IDE의 작업 영역 고르기 대화상자와 잠금 무시를 썼다. Swing 제품의 이 기능은 Chromite에서 새로 만들었고, 잠금 무시는 두지 않는다.

## 변경 이력

- 2026-12-15 최초 작성(앱 변경 394, SWT 이식 P35, `chromite/port-switch-workspace`).
- 2026-12-15 `-data`로만 연 작업 영역은 최근 목록에 적지 않음(SWT와 같게), 다시 실행이 기대는 런처 동작과 실행 확인을 적음(앱 변경 394 검토).
- 2026-12-15 잠긴 작업 영역은 먼저 떠 있는 Chromite에 넘겨 봄, Switch Workspace의 다시 실행에 `--chromite.switchedWorkspace`(앱 변경 402, [single-instance.md](single-instance.md)).
- 2026-12-29 Windows에서 경로에 빈칸 같은 글자가 있거나 네트워크 경로인 작업 영역을 제 폴더에 엶, 전 버전이 만든 폴더의 작업 영역은 계속 엶(작업 1222). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 폴더를 만들거나 쓸 수 없을 때의 안내를 잠김과 나눔(작업 1226). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 `-data`로 준 네트워크 폴더에 닿지 않으면 그 이유를 말함(작업 1233). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 경로에 `#`이 있는 폴더를 작업 영역으로 고르지 못하게 함(작업 1227). 회귀 테스트는 실행하지 않았다.
