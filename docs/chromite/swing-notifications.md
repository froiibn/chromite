# Swing 알림과 알림 설정

## 목적

백그라운드 작업(연결 감시, 오래 걸린 작업, 저장된 작업, 모델 알림)이 결과를 알릴 때 메인 창을 막지 않고 보여 준다.
사용자는 Tools > Options > Notifications에서 정보 알림을 끄고, 알림이 떠 있는 시간을 정하고, 작업이 끝날 때 소리를 낼지 정한다
(사용자 결정 D10, 2026-12-15: "정보 알림만 끌 수 있고 경고·오류 알림은 끌 수 없다").

## 구조

| 무엇 | 번들 | 클래스 |
|---|---|---|
| 알림 창(메인 창 오른쪽 아래, 레이어 창에 쌓임) | `com.seizia.chromite.ui.swing` | `NotificationToast` |
| `DBPPlatformUI.showNotification`, `showWarningNotification` | 같은 번들 | `SwingPlatformUI` → `MainFrame.showNotification` |
| 모델 알림(`ChromiteNotifications`: 유휴 연결 닫힘, 다시 연결 성공·실패) | 같은 번들 | `SwingModelNotifications` |
| 오래 걸린 작업 알림(`UIServiceSystemAgent`, 네이티브 도구 작업이 기준보다 오래 걸리면) | 같은 번들 | `SwingSystemAgent` |
| 저장된 작업이 끝났다는 알림 | 같은 번들 | `DatabaseTasksPanel.taskDone` |
| 설정 화면 | 같은 번들 | `NotificationsOptionsPage`(Options의 Notifications) |

알림의 종류는 정보·경고·오류 셋이다. 보통 알림은 시간이 지나면 닫히고, 답 단추가 있는 알림(유휴 트랜잭션: 커밋·롤백·열어 두기)과
모델의 경고·오류는 사용자가 닫을 때까지 남는다([idle-transactions.md](idle-transactions.md) "모델 알림").

## 알림 설정 (Tools > Options > Notifications)

| 행 | 키(SWT와 같은 모델 키) | 기본값 | 읽는 곳 |
|---|---|---|---|
| 정보 알림 표시 (스위치, 아래 "경고와 오류는 늘 표시됩니다") | `notifications.enabled` | 켬 | `NotificationToast.show`: 정보 알림만 거름 |
| 알림 닫힘 시간(초) | `notifications.closeDelay`(밀리초로 저장) | 6초 | `NotificationToast` 생성 때 닫힘 타이머 |
| 작업이 끝나면 소리 내기 (스위치) | `notifications.soundEnabled` | 끔 | `NotificationToast.playCompletionSound` |
| 오래 걸린 작업이 끝나면 알림, 기준(초) | `agent.long.operation.notify`, `.timeout` | 켬, 30초 | `SwingSystemAgent`(전부터 있음) |

- 모두 알림을 띄우거나 닫거나 소리를 낼 때 읽으므로 저장하면 바로 적용된다. 스위치는 누르면 저장되고 닫힘 시간은 [저장]으로 저장한다
  ([swing-options.md](swing-options.md) "옵션 화면 모양과 저장 (#59)").
- **정보 알림 끄기:** `show`로 띄우는 정보 알림만 띄우지 않는다. 경고·오류 알림, 답 단추가 있는 알림, 닫을 때까지 남는 알림은 이 설정과 상관없이 늘 보인다.
  거르는 곳이 `NotificationToast.show` 한 곳이라 정보 알림을 띄우는 모든 길(`showNotification`, 모델 정보 알림, 저장된 작업 성공, 오래 걸린 작업 알림)이
  같이 따른다. 꺼도 알림 글은 전처럼 로그에 남는다(`SwingPlatformUI`, `SwingModelNotifications`).
- **닫힘 시간:** 정보 알림은 이 시간 뒤 닫힌다. 경고는 8초, 오류는 12초보다 일찍 닫히지 않고, 설정이 그보다 길면 설정만큼 남는다
  (더 중요한 알림이 정보 알림보다 먼저 사라지지 않게). 1–600초. 닫을 때까지 남는 알림에는 쓰지 않는다.
- **작업 완료 소리:** 저장된 작업 실행이 끝날 때(성공·실패), 데이터 전송 마법사의 전송이 끝날 때(성공·실패, 취소는 빼고), 오래 걸린 작업 알림이 뜰 때
  JDK의 시스템 소리(`Toolkit.beep`)를 낸다. SWT도 같은 때(작업 완료·실패 알림, 오래 걸린 작업 알림) 시스템 소리(`Display.beep`)를 냈다.
  둘이 한꺼번에 오면(오래 걸린 네이티브 작업의 알림과 그 저장된 작업의 알림) 2초 안의 두 번째 소리는 내지 않는다.
  소리 파일은 싣지 않고 새 의존성도 없다.

### 기본값을 모델과 다르게 둔 이유

모델(`ModelPreferences`)은 SWT의 기본값(10초, 소리 켬)을 등록한다. 이 설정이 생기기 전 Swing 알림은 정보 6초·경고 8초·오류 12초였고 소리를 내지 않았다.
업데이트한 사용자가 아무것도 바꾸지 않았는데 알림이 길어지거나 소리가 나면 안 되므로, `NotificationToast.getPreferences`가 처음 쓸 때 두 키의 기본값을
6초, 끔으로 바꿔 둔다(Options 페이지도 같은 메서드로 읽으므로 알림보다 먼저 열려도 같은 기본값을 본다).

### 두지 않은 것

- 소리 크기(`notifications.soundVolume`): SWT도 사용자가 고른 소리 파일에만 썼고 시스템 소리에는 쓰지 않았다. JDK의 시스템 소리에는 크기가 없다. 읽는 곳이 없어 두지 않는다.
- 알림 종류별 표(종류마다 창 표시·소리 켜기, 소리 파일 고르기): SWT 페이지의 아래 표. 결정 D10의 범위 밖이라 옮기지 않았다.
- 쿼리 실행이 끝날 때의 소리: SWT에서는 알림 설정이 아니라 SQL 처리 페이지의 다른 키(`SQLEditor.beepOnQueryEnd`, 기본 끔)였다. 옮기지 않았다.
- 운영체제 알림(트레이)과 새 알림 종류는 없다(트레이는 의도적 제외 X17).

## upstream 대비 변경점

- 알림 설정이 SWT Window > Preferences > Notifications 대신 Tools > Options > Notifications에 있다.
- "알림 끄기"는 정보 알림만 끈다. SWT는 모든 알림 창과 소리를 함께 껐다.
- 닫힘 시간 기본값 6초(SWT 10초), 소리 기본값 끔(SWT 켬). 경고·오류는 닫힘 시간보다 일찍 닫히지 않는다(SWT는 모두 같은 시간).
- 소리는 시스템 소리 하나다(소리 파일·크기·종류별 설정 없음). 데이터 전송 마법사의 완료에도 소리를 낸다(SWT는 작업 처리기를 거치는 실행에서 냈다).

## 확인 (2026-12-15, 앱 변경 379, 이 브랜치 빌드, 앱 안 시험 에이전트, OS 입력 없음, 빈 작업 공간)

- 기본값(새 작업 공간): 정보 알림 6.0초, 경고 8.0초, 오류 12.0초 뒤 닫힘(전과 같음). 모델 경고는 닫을 때까지 남음. 오래 걸린 작업 알림에 소리 호출 없음.
- 정보 알림 끔, 3초, 소리 켬: 정보 알림·모델 정보 알림이 뜨지 않음. 경고 8.0초·오류 12.0초에 닫힘, 모델 경고·오류는 남음. 오래 걸린 작업 알림에 소리 호출이 됨.
- 정보 알림 켬, 3초: 정보 3.0초, 경고 8.0초. 15초: 정보·경고·오류 모두 15.0초.
- 다시 시작(한국어): 끔·15초·소리 켬이 그대로, 정보 알림 뜨지 않음, 경고 15.0초.
- 소리는 들어서가 아니라 소리를 낸 시각 기록과 디버그 로그 줄로 확인했다.

## 변경 이력

- 2026-12-15 최초 작성: 알림 구조와 Tools > Options > Notifications의 정보 알림 표시, 닫힘 시간, 작업 완료 소리(앱 변경 379, 결정 D10, P34,
  `chromite/port-notification-settings`). 회귀 테스트는 실행하지 않았다.
