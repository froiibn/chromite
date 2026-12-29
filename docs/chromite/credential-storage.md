# 저장된 비밀번호의 OS 보안 저장소 이전

## 목적

연결 비밀번호와 작업 공간 비밀을 이 PC 운영체제의 보안 저장소(Windows DPAPI, macOS 키체인)에 둔다.

이전까지:

- 연결 자격 증명(사용자, 비밀번호, 인증 속성, SSH·프록시·SSL 처리기 비밀, 인증 프로필과 프로젝트 네트워크 프로필의 비밀)은 프로젝트의
  `.chromite/credentials-config*.json`에 있었다. 이 파일은 소스에 들어 있는 고정 키(`BaseProjectImpl.LOCAL_KEY_CACHE`)로 AES 암호화되어
  파일만 있으면 누구나 풀 수 있었다. 같은 날의 백업 `.credentials-config.json.bak`(`ContentUtils.makeFileBackup`)도 같은 상태였다.
- 전역 네트워크 프로필, 프록시 사용자·비밀번호, Maven 저장소 인증은 작업 공간 세션의 비밀 컨트롤러 `LocalSecretController`가
  작업 공간 설정 파일(`.metadata/.plugins/org.eclipse.core.runtime/.settings/com.seizia.chromite.ui.swing.prefs`의 `//secrets/…`)에 평문으로 썼다.

사용자 결정(2026-11-07, A안 2단계): 먼저 연결 내보내기·가져오기(#108, [connection-transfer.md](connection-transfer.md))로 PC 사이에서 비밀번호를
옮길 길을 만들고, 그 다음 이 작업을 한다. AI 키는 #103에서 따로 옮겼다([ai-agent.md](ai-agent.md) "API 키 저장").

## 저장소 구조

| 항목 | 내용 |
|---|---|
| 저장소 | Eclipse secure storage + OS 제공자(`DBSecurityUtils.findNativeOSProvider`). 제공자를 필수 모듈(`IProviderHints.REQUIRED_MODULE_ID`)로 지정해, 값은 제공자가 지키는 마스터 비밀번호로 암호화된다 |
| Windows | `org.eclipse.equinox.security.win32`(`WindowsPasswordProvider64bit`): 마스터 비밀번호를 DPAPI(`CryptProtectData`, 현재 Windows 사용자)로 암호화해 같은 파일에 둔다 |
| macOS | `model.security`의 키체인 제공자(`MacOSSecureStorageKeychain`): 마스터 비밀번호를 키체인에 둔다. 서명 없는(임시 서명) 빌드에서 확인했다(아래 "위험과 남은 일"의 macOS 항목). 첫 접근 때 키체인 허용 질문이 뜰 수 있다 |
| 파일 | `<데이터 폴더>/secure/secure_storage`(Windows 기본 `%APPDATA%\ChromiteData\secure\secure_storage`, macOS `~/Library/ChromiteData/secure/secure_storage`). `-eclipse.keyring <파일>`이나 환경 변수 `ECLIPSE_KEYRING`이 있으면 그 파일. 옆의 `secure_storage.lock`은 다른 Chromite 창과의 잠금용(내용 없음) |
| 노드 | `/chromite/projects/<범위>/credentials-config<부 ID>.json` = 예전 파일과 같은 JSON(데이터 소스 ID → `#connection`/`network/<처리기>`/`profile:<ID>` → 속성) |
| | `/chromite/workspaces/<범위>/<비밀 ID>` = 작업 공간 비밀(예: `global/network-profile/<이름>`, `maven/<저장소>/auth-password`, `ui.proxy.user`) |
| 범위 | 폴더 실제 경로(Windows는 소문자)의 SHA-256 앞 32자. 프로젝트는 `<프로젝트>/.chromite`, 작업 공간은 `<작업 공간>/.metadata`. 그 폴더의 `credentials-storage.properties`에 범위 키와 이전 기록을 적는다(비밀 없음) |
| AI 키 | 그대로(#103): Eclipse 기본 파일(`~/.eclipse/org.eclipse.equinox.security/secure_storage`) 노드 `chromite` 바로 아래. 다른 Eclipse 앱과 함께 쓰는 파일이라 Equinox가 원래 자리에 바로 쓴다 |

코드:

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model.security` | `ChromiteSecureStorage` (새) | 파일 위치, 제공자, 읽기·쓰기(사본에 쓰고 되읽어 확인한 뒤 바꿈), 노드 지우기, 범위와 상태 파일, 다른 프로세스 잠금 |
| `model.security` | `WorkspaceSecretController` (새) | 데스크톱 작업 공간 세션의 비밀 컨트롤러("전역" 컨트롤러). 예전 평문 값 이전. 셸 명령, 초기화 SQL, SQLite 확장 승인의 지문 키도 여기에 둔다([shell-command-approval.md](shell-command-approval.md) "변수") |
| `registry` | `ProjectCredentialsStorage` (새) | 프로젝트 자격 증명 읽기·저장, 예전 파일 이전, "읽지 못함" 표시 |
| `registry` | `DataSourceConfigurationManagerNIO` | 데스크톱 프로젝트의 자격 증명을 `ProjectCredentialsStorage`로 읽고 씀. 회사 정책이 주는 연결의 로그인은 부 ID `-company-policy`의 노드에 있다([company-policy.md](company-policy.md)) |
| `registry` | `DataSourceSerializerModern` | 데스크톱 프로젝트 파일 관리자(`DataSourceConfigurationManagerNIO`)일 때 자격 증명을 파일 대신 그 관리자로 읽고 씀. 저장 실패를 예외로 올림 |
| `model.rcp` | `DesktopWorkspaceImpl` | 작업 공간 세션이 `WorkspaceSecretController`를 돌려줌. 내용과 함께 지운 프로젝트의 범위를 저장소에서 지움 |
| `model.rcp` | `CredentialStorageMigration` (새), `DesktopApplicationImpl` | 시작할 때(`beforeWorkspaceInitialization`, `LegacyNameMigration` 다음) 모든 프로젝트와 작업 공간 비밀 이전 |
| `model` | `LocalSecretController` | 평문 비밀 ID 목록(`getSecretIds`). 이제 예전 값을 읽고 지우는 데만 쓴다 |
| `model` | `BaseProjectImpl` | 예전 파일을 읽는 고정 키 암호기(`getLegacyCredentialsEncryptor`). `getValueEncryptor`는 그대로 |
| `ui.swing` | `ConnectionDialog`, `ConnectionTransferCommands` | 새 연결·가져온 연결의 저장 실패를 알림 |

`registry`와 `model.rcp`가 `com.seizia.chromite.model.security`를 `Require-Bundle`에 더했다(순환 없음: `model.security`는 `model`만 쓴다).

## 설계 결정

### 기존 "비밀 저장소" 경로(`isUseSecretStorage`)를 켜지 않은 이유

브리프는 `DesktopProjectImpl.isUseSecretStorage()`를 켜고 OS 컨트롤러를 붙이는 쪽을 먼저 보라고 했다. 확인한 결과:

- 데스크톱에서 `DBSSecretController.getProjectSecretController(project)`는 작업 공간 세션 컨트롤러이고, 그것은 `LocalSecretController`(평문
  설정 파일, "Doesn't encrypt values")였다. 켜기만 하면 고정 키 파일에서 평문 파일로 옮겨 가는 셈이었다.
- 그 경로는 CloudBeaver용이다. 켜면 자격 증명이 연결 객체에 지연 로드되고(`resolveSecretsIfNeeded`), `isCredentialsSaved`와 비밀번호 저장
  표시의 뜻이 바뀌고(`DataSourceSerializerModern` "savePasswordApplicable"), 데이터 소스마다 따로 저장되며 지우기는 컨트롤러의
  `deleteObjectSecrets`(기본 구현은 아무것도 안 함)에 맡긴다. Swing 연결 대화상자, 인증 질문(#106), 내보내기(#108)는 연결 객체의
  비밀번호를 바로 읽으므로 동작이 달라질 곳이 많다.

그래서 직렬화기·연결 객체의 동작은 그대로 두고 **예전 파일이 하던 저장소 자리만** OS 보안 저장소로 바꿨다. 같은 JSON을 값 하나로 둔다.
작업 공간 비밀은 같은 `DBSSecretController` 인터페이스 뒤에 OS 저장소 컨트롤러를 붙였다(기존 경로를 켠 것과 같은 방식).

### Chromite 전용 저장 파일

Equinox는 저장 파일을 처음 열 때 메모리로 읽고, flush 때 메모리 내용으로 파일 전체를 다시 쓴다. 다른 프로세스가 그 사이 파일을 바꿨으면
UI 콜백(`equinox.security.ui`)에 묻는데 Chromite에는 없어 로그만 남기고 덮어쓴다(`SecurePreferencesRoot.flush`). Eclipse 기본 파일을 쓰면
같은 사용자의 Eclipse IDE나 다른 Eclipse 기반 앱이 자기 사본으로 덮어써 연결 비밀번호가 조용히 사라질 수 있다. 그래서 데이터 폴더의
파일을 쓴다(`BaseApplicationImpl.SECURE_DATA_FOLDER = "secure"`, 지금까지 쓰이지 않던 상수). 시험·개발에서는 `-eclipse.keyring`이 그대로 통한다.

Chromite 창 여러 개(다른 작업 공간)는 같은 파일을 쓴다. 읽기·쓰기마다 `secure_storage.lock`을 잠그고, 파일이 이 JVM이 마지막으로 읽은
뒤 바뀌었으면 캐시를 버리고 다시 읽는다(내부 API `SecurePreferencesMapper.close`. 공개 API에는 다시 읽는 방법이 없다. 이 파일은
`ChromiteSecureStorage`만 열므로 버려진 캐시를 쥔 코드가 없다).

### 저장 파일의 주소

Equinox는 저장 파일을 URL로만 받는다. 읽을 때는 URL의 경로를 풀어서(`%20` → 빈칸) 읽고, 쓸 때는 URL의 경로를 그대로 파일 이름으로
쓴다(`StorageUtils`). 그래서 인코딩한 URL(`Path.toUri`)을 주면 경로에 빈칸, `%`, `#`, `^`, 대괄호가 있을 때 읽는 파일과 쓰는 파일이
달라진다. macOS와 Linux에서는 ASCII 밖의 글자도 그렇다. 네트워크 경로(`\\서버\공유`)는 쓸 때 서버 이름이 빠진다. 인코딩하지 않은
URL(`File.toURL`)도 `%`와 `#`에서 달라진다. `ChromiteSecureStorage.getLocation`은 경로를 그대로 가진 URL을 만들고 그 URL의 읽기도 직접
맡아, 어떤 경로에서도 같은 파일을 읽고 쓴다.

전에는 이런 경로에서 비밀번호가 저장되지 않고 이름이 인코딩된 옆 폴더(예: `My%20Data`) 같은 다른 곳에 저장 파일이 생겼다. Chromite는
그 파일을 읽거나 옮기거나 지우지 않는다. 그 폴더에는 다른 사용자 파일이 있을 수 있어 지우라고 안내하지도 않는다.

### 항목의 이름

값은 이름의 슬래시마다 노드로 나누어 둔다. Equinox는 노드의 이름에 ASCII(코드 32~126)만 받고, 마지막 이름(키)에는 어떤 글자든 받는다. 전역 네트워크 프로필과
드라이버의 Maven 저장소처럼 이름이 사용자의 것이면 슬래시 앞에 한글이 올 수 있다. 그런 이름부터 끝까지는 나누지 않고 슬래시째 키 하나로 둔다
(`ChromiteSecureStorage.splitPath`). 다른 이름의 자리는 전과 같고, 슬래시가 든 키는 이 경우에만 생기므로 겹치지 않는다. 26.5.1까지는 이런 이름의 로그인이
저장되지 않았다.

### 저장 파일 쓰기

Equinox는 저장 파일을 원래 자리에 바로 쓴다. 쓰는 도중 전원이 꺼지면 모든 연결의 비밀번호를 잃을 수 있다. 그래서 원래 파일은 읽기만 하고
Equinox는 사본에 쓰게 한다(`ChromiteSecureStorage.change`. 바꾸기는 [settings-files.md](settings-files.md)의 `WholeFileWriter`).

1. `secure_storage.lock`을 잡은 채 같은 폴더에 원래 파일과 같은 권한의 임시 파일을 만들고 내용을 복사한다.
2. 임시 파일을 Equinox로 열어 바꾸고 쓴 뒤 닫는다.
3. 임시 파일을 새로 열어 확인한다: 바꾼 값이 같게 읽히고(지웠으면 없고), 원래 파일의 다른 항목은 암호화된 글자까지 모두 같아야 한다.
4. 원래 파일과 바꾸고, Equinox가 쥔 옛 내용을 버린 뒤 다시 연다.

어느 단계에서든 실패하면 원래 파일은 그대로이고 저장 실패로 낸다. 오류에 다른 항목의 이름이나 값을 넣지 않는다. Equinox가 읽지 못하는 파일(다른
버전)에 쓰면 다른 항목이 없어지므로 3에서 멈춘다. 권한 때문에 바꿀 수 없으면 Equinox가 원래 파일에 바로 쓴다.
두 창이 함께 쓸 때는 1~4를 잠근 채 하므로 서로의 값을 잃지 않는다.

Equinox는 읽기만 해도 파일을 쓸 때가 있다. 마스터 비밀번호의 확인 값(`/org.eclipse.equinox.secure.storage/verification`)이 없으면 새 마스터
비밀번호를 만들어 옛것 위에 바로 쓰고, 그 뒤로는 어떤 비밀번호도 읽지 못한다. 그래서 저장소를 열 때 저장된 값이 있는데 확인 값이 없으면 읽기와
쓰기를 모두 실패로 낸다(`ChromiteSecureStorage.openRoot`). 파일은 그대로 남는다.

### 범위(scope)

OS 저장소는 OS 사용자 단위, 프로젝트 ID와 작업 공간 ID는 작업 공간을 복사하면 같다. ID로 나누면 복사한 두 작업 공간이 서로의 비밀번호를
덮어쓰거나 지운다. 그래서 폴더 경로로 나눈다. 폴더를 옮기거나 복사하면 경로가 달라지므로, 폴더의 `credentials-storage.properties`에 마지막
범위를 적어 두고 다르면 이전 범위의 값을 새 범위로 **복사**한다(옮긴 것인지 복사한 것인지 알 수 없어 원래 것은 남긴다). 다른 PC로 복사하면
그 PC의 저장소에는 이전 범위가 없어 비밀번호가 없다(아래 "작업 공간 복사").

### 저장 실패

- OS 제공자가 없거나 헤드리스 앱이면 `DBSecurityException`. 평문이나 고정 키로 대신 저장하지 않는다.
- 값을 쓴 뒤 `isEncrypted`로 암호화를 확인하고(아니면 예외), 바꾸기 전에 되읽어 같은지 비교한다(위 "저장 파일 쓰기").
- 연결 저장: 직렬화기가 예외를 레지스트리의 마지막 오류로 올린다(예전에는 `saveSecureCredentialsFile`이 로그만 남겼다). 연결 편집은
  `persistConfiguration`이 "Save error" 대화상자를 보이고, 새 연결(`ConnectionDialog`)과 가져오기(`ConnectionTransferCommands`)는 저장 뒤 마지막
  오류를 확인해 알린다. 연결 설정 파일(`data-sources.json`)은 저장되고 비밀번호만 저장되지 않는다.
- 저장소를 읽지 못하면(어떤 까닭이든) 시작할 때 창을 연 뒤 한 번 알린다(`ProjectCredentialsStorage.showUnreadStorage`): 읽지 못한 파일, 할 일. 프로젝트가
  여럿이어도 한 번이고, 저장 파일이 없으면(로그인을 저장한 적이 없음) 알리지 않는다. 사용자 이름과 비밀번호 없이 시작하지만, 연결 창이나 묻는 창에
  입력하면 연결된다. 이때는 연결 파일이 없어도 비밀번호를 어떻게 할지 묻지 않는다([connection-files.md](connection-files.md)): 저장되어 있는지 알 수 없다.
- 읽기 실패(저장소는 있지만 복호화 실패: 다른 PC·계정에서 가져온 파일, 손상): 그 프로젝트 파일을 "읽지 못함"으로 표시하고 이번 세션의
  저장을 거부한다. 비밀번호가 없는 메모리 상태로 저장하면 저장소의 비밀번호를 지우기 때문이다. 메시지가 저장 파일 경로와 해결 방법(다시
  시작, 그래도 안 되면 Chromite를 닫고 파일을 다른 곳으로 옮김)을 알린다. 예전 파일이 남아 있으면 그것으로 읽기만 한다. 앱은 정상 시작한다(#103에서
  `Win32Exception`을 `DBSecurityException`으로 바꾼 것을 이어 씀).
- 작업 공간 비밀: 전역 네트워크 프로필 저장(`GlobalNetworkProfileManager.saveSettings`), 프록시(`GlobalProxyAuthenticator`), Maven(`MavenRegistry`)은
  예외를 로그로만 남긴다(upstream 그대로). 전역 네트워크 프로필은 읽을 때 비밀도 읽고, 비밀을 읽지 못한 프로필은 이번 세션에 그 비밀을 저장하지
  않는다(위 프로젝트 파일과 같은 이유, 2026-12-19 결함 455, [swing-conn-advanced.md](swing-conn-advanced.md) "네트워크 프로필").

## 이전

순서(프로젝트 파일 하나마다, `ProjectCredentialsStorage.load`):

1. 범위를 정한다(폴더가 옮겨졌으면 이전 범위의 값을 복사).
2. 저장소 값을 읽는다. 실패하면 "읽지 못함"(위)으로 끝.
3. 예전 파일이 없으면 끝. 있으면 고정 키로 풀어 저장소 값과 합친다. 같은 데이터 소스·노드는 **저장소 값이 이긴다**(이미 옮긴 뒤 예전 파일이
   다시 나타난 경우 그 뒤의 변경을 되돌리지 않게). 풀 수 없는 파일은 지우지 않고 그대로 둔다. 저장(`save`)도 읽지 않은 파일은 지우지 않는다. 실행 중에
   나타난 파일은 [connection-files.md](connection-files.md) "밖에서 바뀐 파일"의 규칙으로 읽는다.
4. 합친 값을 쓰고 되읽어 확인한 **뒤에만** `credentials-config*.json`과 `.credentials-config*.json.bak`을 지우고, 상태 파일에
   `legacy.migrated.<파일>=<시각>`을 적는다. 쓰기가 실패하면 파일을 남기고 로그에 적는다.

작업 공간 비밀(`WorkspaceSecretController`): 평문 키(`secrets/…`)마다 저장소에 없으면 쓰고 되읽어 확인한 뒤 평문 키를 지우고 설정 파일을
저장한다. 저장소에 이미 있으면 그 값을 쓰고 평문만 지운다. 상태 파일에 `legacy.secrets.migrated`. 읽을 때도 같은 일을 한다.

언제: 시작할 때 `DesktopApplicationImpl.beforeWorkspaceInitialization`이 `LegacyNameMigration` 다음에 Eclipse 작업 공간의 모든 프로젝트와 작업 공간
비밀에 한 번 한다(열지 않은 프로젝트도). 연결 레지스트리가 읽을 때와 작업 공간 비밀을 읽을 때도 같은 일을 한다.

중간에 죽어도: 예전 파일과 평문 키는 새 저장소에 쓰고 되읽어 확인한 뒤에만 지우므로, 그 전에 죽으면 다음 시작이 같은 일을 다시 한다(합치기는
같은 결과). 상태 파일은 기록용이고 판단은 파일·키가 있는지로 한다. 그래서 상태 파일이 없어도 다시 하지 않고, 있어도 남은 파일은 옮긴다.

예전 파일은 백업 이름으로 남기지 않는다. 고정 키 사본은 파일을 가진 누구에게나 비밀번호를 준다. 지우는 것은 새 저장소의 사본을 되읽은 뒤이고,
PC를 옮길 때는 #108 내보내기가 있으므로 남길 이유가 없다.

`LegacyNameMigration`(이름 변경 전 `.dbeaver` → `.chromite`)과의 관계: 그쪽이 먼저 `credentials-config*.json`을 바이트 그대로 복사하고 표시 파일을
남긴다. 같은 시작에서 이 이전이 그 사본을 옮기고 지운다. 그쪽은 표시 파일이 있으면 다시 복사하지 않는다. 표시 파일이 없어(그쪽 복사에 실패가
있어) 다음 시작에 다시 복사해도 3번의 합치기가 저장소 값을 지킨다. `.dbeaver`의 원본은 지우지 않는다: 그 폴더는 이름 변경 전 빌드나 DBeaver가
쓰는 폴더이고 `LegacyNameMigration`의 계약도 "옛 데이터는 고치거나 지우지 않음"이다.

## 옮긴 것과 옮기지 않은 것

| 대상 | 결과 |
|---|---|
| 연결 사용자·비밀번호·인증 속성, SSH·프록시·SSL 처리기 비밀 | 옮김(프로젝트 범위) |
| 프로젝트 네트워크 프로필·인증 프로필의 비밀(같은 JSON) | 옮김 |
| 전역 네트워크 프로필, 프록시 사용자·비밀번호, Maven 저장소 인증 | 옮김(작업 공간 범위, `WorkspaceSecretController`) |
| AI 키 | #103에서 이미 OS 저장소(기본 파일). 남은 평문이 있으면 작업 공간 컨트롤러를 거쳐 AI 위치로 간다(`AIUtils` 주석) |
| 공유 자격 증명(`isSharedCredentials`), 팀 비밀 | 데스크톱에서는 쓰지 않는다(`isUseSecretStorage` false). 연결 객체의 값이 그대로 같은 JSON으로 저장된다 |
| `isUseSecretStorage` 경로(`DataSourceDescriptor`, `DataSourceRegistry`, `DataSourceParser`, `DesktopWorkspaceImpl.deleteProject`) | 바꾸지 않음(데스크톱에서 false) |
| `DataSourceConfigurationManagerBuffer`(내보내기·가져오기, RM), `DataSourceConfigurationManagerRM` | 바꾸지 않음. 버퍼는 "secure" 관리자라 자격 증명을 JSON 안에 둔다 |
| `getValueEncryptor()`/`getLocalSecretKey()`의 다른 사용처: 암호화 프로젝트 설정(`isEncryptedProject`), 네이티브 도구 작업의 `tool.user`/`tool.password`(`AbstractNativeToolSettings`, `tasks.json`) | **옮기지 않음**(아래 "남은 일"). 같은 고정 키다 |
| `DataSourceSyncUnit`(DataDam 프로젝트 동기화가 `credentials-config*.json`을 올리고 내리던 단위) | 2026-12-19 동기화 틀과 함께 지웠다([datadam-removal.md](datadam-removal.md)) |
| `DDKeyStore`·`DDSecretStorage`(DataDam) | 2026-12-19 DataDam과 함께 지웠다. 제품에 들어간 적이 없어 보안 저장소의 `datadam` 노드도 만들어진 적이 없다([datadam-removal.md](datadam-removal.md)) |
| 프록시의 예전 설정 키(`ui.proxy.user/password`, `SecuredPasswordEncrypter`) | 그대로(upstream 하위 호환 읽기, 저장하면 지운다) |
| 이전 전 작업 공간 위치의 사본(작업 공간 위치 이전이 복사하고 남긴 옛 작업 공간, `.dbeaver`) | 지우지 않음 |

## 작업 공간 복사

- 같은 PC·같은 OS 사용자: 복사한 작업 공간이 처음 열릴 때 범위가 다르므로 원래 범위의 값을 복사한다. 이후 두 사본은 따로 바뀐다.
- 다른 PC나 다른 사용자: 비밀번호가 따라가지 않는다(연결할 때 묻는다). 옮길 때는 File > Export Connections…의 비밀번호 포함 내보내기를 쓴다.
  내보내기 대화상자의 암호 안내에 이 사실을 한 문장 더했다. 따로 묻는 대화상자는 두지 않았다.
- 데이터 폴더(`ChromiteData`)째 복사하면 `secure/secure_storage`도 따라가지만 DPAPI가 다른 사용자·PC에서 풀지 못해 "읽지 못함"이 되고, 저장할 때
  해결 방법(그 파일 지우기)을 알린다.

## upstream 대비 변경점

- 데스크톱 연결 자격 증명이 `credentials-config*.json`(고정 키) 대신 OS 보안 저장소에 있다. 파일은 시작할 때 옮기고 지운다.
- 데스크톱 작업 공간 세션의 비밀 컨트롤러가 `LocalSecretController`(평문) 대신 `WorkspaceSecretController`(OS 보안 저장소)다.
- 자격 증명 저장 실패가 로그만이 아니라 사용자에게 보인다.
- 내용과 함께 지운 프로젝트의 비밀번호를 저장소에서도 지운다.

## 확인 (2026-11-07, Windows 11)

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS, `python tools/rename/gate.py` ALL GATES PASSED.
회귀 테스트는 요청되지 않아 만들거나 실행하지 않았다.

빌드한 제품을 JBR 25로(`-vm …\jvm.dll`) 띄우고, 작업 공간(연결 5개: PostgreSQL, SQL Server, MariaDB, Oracle, Altibase, 모두 비밀번호
저장)의 사본을 `…\ws-*`, 데이터 폴더를 `data-*`, 저장소를 `-eclipse.keyring …\keyring-*\secure_storage`로 썼다(사용자
홈의 Eclipse 저장소와 `%APPDATA%\ChromiteData\secure`는 생기지 않음을 확인). 조작은 자기 프로세스에 attach한 시험 에이전트가 모델 API로 했다(화면
입력 없음). 로그에는 비밀번호 대신 "있음/없음"과 SHA-256 앞 8자리만 남겼다.

| 시험 | 결과 |
|---|---|
| 1. 처음 시작 | 로그 "1 saved secret(s) of the workspace settings were moved", "Saved passwords of …\General\.chromite (credentials-config.json) were moved", 예전 파일과 `.bak` 지움. 5개 연결의 사용자·비밀번호 해시가 이전 전 파일(고정 키로 풀어 본 값)과 같고, 5개 모두 비밀번호를 묻지 않고 연결 |
| 2. 파일에 비밀 없음 | `credentials-config.json` 없음(고정 키로 풀 파일이 없음). 작업 공간 설정의 `secrets/` 줄 0. 작업 공간·데이터·keyring 폴더 전체에서 5개 비밀번호(UTF-8·UTF-16) 0건 |
| 3. 저장소에 암호문 | keyring 키 `/chromite/projects/<범위>/credentials-config.json`, `/chromite/workspaces/<범위>/maven/test-repo/auth-password`, 값은 `org.eclipse.equinox.security.WindowsPasswordProvider64bit` 모듈 표시 + 암호문 |
| 4. 바꾸고 다시 시작 | PostgreSQL 비밀번호를 바꿈(`persistConfiguration` true) → 프로세스 종료·재시작 → 새 값의 해시. 원래 값으로 되돌린 뒤 5개 연결 |
| 5. 이전 중 종료 | keyring 파일이 생기는 순간 종료(마스터 비밀번호만 쓰이고 연결 값 없음, 예전 파일 그대로) → 다시 시작하면 이전이 끝나고 5개 연결. "쓴 뒤 지우기 전"은 예전 파일을 다시 넣어 재현: 저장소 값(바꾼 PostgreSQL 비밀번호)이 이기고 파일은 지워짐 |
| 6. #108 | A에서 비밀번호 포함 내보내기(5개) → 자기 keyring의 빈 작업 공간 B에서 가져오기 → 해시 같음, 다시 시작 뒤에도 같음, 5개 연결(Altibase는 B에 드라이버 jar 경로를 넣은 뒤. 드라이버는 #108 설계대로 파일에 없다). B의 파일·keyring에 비밀번호 0건 |
| 7. 네트워크 프로필 | 프로젝트 프로필(SSH 처리기, 사용자·비밀번호)과 전역 프로필 → 다시 시작 뒤 같은 해시. `data-sources.json`·`network-profiles.json`에는 자격 증명 없음, 비밀은 각각 프로젝트·작업 공간 범위 |
| 작업 공간 복사 | A를 C로 복사하고 같은 keyring으로 실행 → "copied from its previous location"(프로젝트, 작업 공간) → 5개 연결, 프로필·Maven 비밀 같음 |
| 두 창 동시 | A와 C를 같이 띄우고 C가 PostgreSQL 비밀번호를, 그 뒤 A가 작업 공간 비밀을 저장 → 두 값 모두 파일에 남음(A의 flush가 C의 값을 지우지 않음), C를 다시 시작하면 바꾼 값 |
| 저장소 손상 | keyring의 DPAPI 마스터 비밀번호를 망가뜨림 → 앱 정상 시작, 연결 값 없음, 로그에 `Win32Exception` 원인. 비밀번호 저장 → "Save error" 대화상자(저장 파일 경로와 해결 방법), 파일·keyring에 새 비밀번호 0건 |


## 위험과 남은 일

- **macOS(2026-11-08)**: `macos-smoke.yml`([ci.md](ci.md) "macOS 설치·실행 시험")로 macOS 시작 수정 브랜치의 서명 없는 빌드(러너에서 임시 서명)를 확인했다(실행 42407606192).
  #111 이전 형식의 `credentials-config.json`(가짜 비밀번호)을 둔 작업 공간으로 시작하면: 예전 파일이 옮겨지고 지워짐(`legacy.migrated.credentials-config.json`),
  `<CHROMITE_DATA>/ChromiteData/secure/secure_storage`에 값이 있고 평문 없음, 값의 모듈은 `com.seizia.chromite.model.security.macossecurestoragekeychain`(Equinox가 소문자로 씀),
  로그인 키체인에 `com.seizia.chromite.SecureStorage`/`master-password` 항목(데이터 보호 키체인은 권한이 없어 `-34018` → 로그인 키체인, `MacOSKeychain.addPassword`),
  보안 저장소 오류 없음. 두 번째 시작도 질문 없이 저장소를 읽었다(같은 앱이 만든 항목). 러너의 로그인 키체인은 잠겨 있지 않아 잠긴 키체인의 질문은 보지 못했다.
  `~/Library/ChromiteData`는 생기지 않았다(`CHROMITE_DATA`). 남은 것: Developer ID로 서명한 앱(다음 릴리스)에서 같은 확인. 그 앱도 키체인 접근 그룹 권한이 없어
  로그인 키체인을 쓸 것으로 보이나 실행으로 확인하지 않았다. 참고로 v0.1.1 `Info.plist`의 `-keyring ~/.eclipse_keyring`은 옛 Platform 인증 저장소만 읽고 이 저장소와
  관계없다. 다음 릴리스부터 지운다([platform-startup.md](platform-startup.md) "macOS Info.plist").
- **저장 파일은 유일한 사본이다**: 쓰다가 끊겨도 온전하지만(위 "저장 파일 쓰기"), 권한 때문에 바로 쓸 때와 디스크 고장은 막지 못한다. 백업은 내보내기(#108)로 한다.
- **다른 PC·계정의 저장 파일**: 데이터 폴더째 옮기면 그 파일을 다른 곳으로 옮기고 다시 시작해야 저장할 수 있다. 사용자 이름과 비밀번호를 다시 입력한다(메시지가 안내).
- **네이티브 도구 작업 자격 증명**(`AbstractNativeToolSettings`의 `tool.password`)과 암호화 프로젝트 설정은 여전히 고정 키다. 작업 설정 파일 형식과 실행기를 함께 바꿔야 해서 이번 범위에서 뺐다.
- **헤드리스·CLI**: Chromite 제품에는 헤드리스 앱이 없다(`com.seizia.chromite.headless`는 시험 기능에만 있다). 헤드리스에서는 저장소를 쓰지 않고 비밀번호가 있는 저장은 실패한다. 그 시험 앱으로 도는 기존 테스트 중 비밀번호를 저장하는 것은 이제 실패할 수 있다(실행하지 않음).
- **예전 파일이 세션 중 다시 생기면**(외부 도구가 쓴 경우): 다음 저장이 합치지 않고 지운다. 시작·다시 읽기 때 나타난 파일은 합친다.
- **지운 연결의 비밀번호가 예전 파일과 함께 다시 나타나면** 합치기가 되살린다(비밀번호를 뺀 연결에 다시 들어감). 예전 빌드로 돌아갔다 오는 경우에만 생긴다.
- **AI 키는 Eclipse 기본 파일**에 남아 다른 Eclipse 기반 앱이 덮어쓸 수 있다(#103 결정, 바꾸지 않음).

## 변경 이력

- 2026-11-07 최초 작성: 연결 자격 증명과 작업 공간 비밀을 OS 보안 저장소로 옮김, 시작할 때 이전, 저장 실패 표시, 확인 결과
- 2026-11-08 macOS 항목 갱신: `macos-smoke.yml`로 키체인 확인 경로를 만들었으나 앱이 macOS에서 시작하지 않아 실행하지 못함. `Info.plist`의 `-keyring` 인수 기록.
- 2026-11-08 macOS 확인: 서명 없는 빌드에서 이전·키체인 항목·읽기 확인, `-keyring` 인수는 이 저장소와 관계없음을 확인(다음 릴리스에서 지움).
- 2026-12-19 "읽기 실패" 다음 항목: 전역 네트워크 프로필이 읽을 때 비밀도 읽고, 읽지 못한 비밀은 저장하지 않음. Swing에 이 비밀들을 편집하는 화면이
  없다는 문장을 지움(Network Profiles, Options의 프록시·Maven 화면이 있음)(결함 455).
- 2026-12-19 "옮기지 않은 것" 표의 DataDam 두 줄을 삭제 사실로 고침(작업 505, [datadam-removal.md](datadam-removal.md)).
- 2026-12-19 "옮기지 않은 것" 표의 `DataSourceSyncUnit` 줄을 삭제 사실로 고침(작업 507, [datadam-removal.md](datadam-removal.md)).
- 2026-12-26 자격 증명의 읽기와 쓰기를 직렬화기에서 파일 관리자로 옮김, 회사 정책이 주는 연결의 노드(작업 740, [company-policy.md](company-policy.md)).
- 2026-12-29 저장 파일의 주소: 데이터 폴더의 경로에 빈칸 같은 글자가 있거나 네트워크 경로이면 비밀번호가 저장되지 않던 것을 고침. 기존 테스트를 `mvn verify`로
  실행했고 새 테스트는 없다(작업 1220).
- 2026-12-29 승인의 지문 키를 전역 컨트롤러에 둠(작업 1176·1185, [shell-command-approval.md](shell-command-approval.md)).
- 2026-12-29 저장 파일을 쓰다가 끊겨도 온전하게 함("저장 파일 쓰기", 작업 1207, [settings-files.md](settings-files.md)).
- 2026-12-29 저장된 로그인을 읽지 못했다고 시작할 때 한 번 알림(작업 1235). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 이름의 슬래시 앞에 ASCII 밖의 글자가 있는 로그인을 저장함("항목의 이름", 작업 1236). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 실행 중에 다시 놓인 예전 파일을 저장이 읽지 않고 지우던 것을 고침(작업 1218). 회귀 테스트는 실행하지 않았다.
