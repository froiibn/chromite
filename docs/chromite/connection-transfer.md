# 연결 내보내기·가져오기 (비밀번호는 암호로 암호화한 파일)

## 목적

저장된 연결 비밀번호를 OS 보안 저장소(Windows DPAPI, macOS 키체인)로 옮길 계획이다(AI 키는 #103에서 옮겼다,
[ai-agent.md](ai-agent.md) "API 키 저장"). 그렇게 되면 수십 대의 서버를 관리하는 DBA가 작업 공간을 복사해 새 PC로 옮길 때
비밀번호가 따라가지 않는다. OS가 보호하는 키는 그 PC(그 사용자)를 떠나지 않기 때문이다.

사용자 결정(2026-11-07, "A로 한다"):

1. **먼저(이 작업)** 사용자가 정한 암호로 암호화한 파일에 비밀번호까지 담아 연결을 내보내고 가져오는 기능을 만든다.
2. **이 기능이 병합된 뒤에만** 저장 위치를 OS 보안 저장소로 옮기는 작업을 따로 한다.

이 작업은 비밀번호를 지금 어디에 어떻게 저장하는지를 바꾸지 않는다.

## 사용 방법

| 시작하는 곳 | 메뉴 | 처음 고른 것 |
|---|---|---|
| File 메뉴 | Import Connections > From a Chromite File… / From Another Tool…, Export Connections… | 내보내기: 모든 연결 |
| Registered Servers, 서버의 메뉴 | Import Connections… / Export Connections… | 가져오기: 위치가 그 서버의 그룹. 내보내기: 그 서버만 |
| Registered Servers, 그룹의 메뉴 | Import Connections… / Export Connections… | 가져오기: 위치가 그 그룹. 내보내기: 그 그룹과 그 안의 모든 그룹·서버 |
| Registered Servers, 빈 곳의 메뉴 | Import Connections… / Export Connections… | 내보내기: 모든 연결 |

내보내기 대화상자에서 그룹·서버를 체크로 고른다(그룹을 체크하면 그 아래 전부). "Include passwords"는 기본으로 켜져 있고, 켜면
암호를 두 번 넣는다(12자 이상). 그다음 저장할 파일을 고른다.

가져오기는 파일 고르기 → 암호(암호화한 파일일 때) → 미리 보기 → 가져오기 순서다. 미리 보기에서 가져올 서버와 그룹을 체크로 고르고(처음에는
전부), 가져올 위치와 파일의 그룹을 어떻게 쓸지 정한다(아래 "고르기와 자리"). 목록에는 이름, 호스트, 드라이버, 실제로 들어갈 그룹, 사용자 이름, 비밀번호 유무,
이 PC의 파일, 기존 연결과의 충돌과 충돌마다 할 일이 보인다. 서버 묶음의 계정을 한 번에 바꿀 수 있다(아래 "계정"). 끝나면 가져온 수, 바꾼 수, 사본 수, 건너뛴 수와 주의할 것을 알린다.

다른 도구의 연결은 File > Import Connections > From Another Tool…에서 가져온다(아래 "다른 도구에서 가져오기"). 원본 도구와 파일을
고른 뒤의 미리 보기·충돌·가져오기는 위와 같다.

## 구조

| 위치 | 클래스 | 하는 일 |
|---|---|---|
| `plugins/com.seizia.chromite.registry` | `ConnectionTransferFile` | 파일 컨테이너: 평문 머리말 한 줄 + 페이로드, AES-256-GCM, PBKDF2 |
| | `ConnectionTransfer` | 내보내기(레지스트리 직렬화기 → 필요한 것만 남기고 자격 증명 채우기), 읽기(미리 보기·충돌), 고른 것의 자리 정하기(`setPlacement`), 가져오기 |
| | `ConnectionComparison` | 기존 연결과 파일의 연결에서 다른 설정 찾기, 비밀 가리기 |
| | `ConnectionTransferException` | 읽을 수 없는 이유(파일 아님, 지원하지 않는 형식, 암호 틀림·파일 바뀜, 내용 오류) |
| | `ForeignConnection`, `ForeignConnectionReader` | 다른 도구의 연결 하나(드라이버 단서, 주소, 사용자, 평문 비밀번호, 공급자 속성, 네트워크 처리기)와 형식별 읽기 인터페이스 |
| | `CsvConnectionReader` | CSV 읽기 |
| | `SsmsConnectionReader`, `HeidiSqlConnectionReader` | SQL Server Management Studio(등록된 서버 내보내기 `.regsrvr`), HeidiSQL(설정 내보내기) 읽기 |
| | `DataSourcesFileImport`, `UrlSecrets`, `LegacyNames` | 프로젝트의 `data-sources.json` 읽기, URL에서 비밀번호 빼기, 이름 변경 전 이름 바꾸기 |
| | `DataGripConnectionReader`, `DbVisualizerConnectionReader`, `PgAdminConnectionReader` | DataGrip(`dataSources.xml`·`dataSources.local.xml`), DbVisualizer(`dbvis.xml`), pgAdmin 4(서버 내보내기 JSON) 읽기 |
| | `ForeignConnectionImport` | 드라이버 고르기, 연결 설정 만들기, `ConnectionTransfer`의 가져오기 파일로 바꾸기 |
| `plugins/com.seizia.chromite.ext.oracle` | `importer/SqlDeveloperConnectionReader`, `importer/ToadConnectionReader`, `importer/OracleImportUtils` | Oracle SQL Developer(`connections.json`/`connections.xml`)와 Toad(연결 내보내기 XML) 읽기 |
| `plugins/com.seizia.chromite.ui.swing` | `ConnectionTransferCommands` | 메뉴 명령, 파일 고르기, 암호 묻기, 진행 대화상자, 결과 알림 |
| | `ConnectionExportDialog` | 내보낼 그룹·서버, 비밀번호 포함, 암호 두 번 |
| | `ServerCheckList` | 그룹과 서버를 체크로 고르는 목록(내보내기와 연결 테스트가 함께 쓴다) |
| | `ConnectionTestDialog`, `ConnectionTestRun` | 연결 테스트: 고르기와 결과, 서버마다 한 번 연결하기(아래 "연결 테스트") |
| | `ConnectionImportDialog` | 미리 보기: 가져올 연결 고르기와 검색, 가져올 위치, 파일의 그룹, 충돌별 동작(모든 충돌에 한 번에 정하기 포함) |
| | `ConnectionImportChanges` | 바뀌는 설정의 이름, 칸과 도구 설명의 글 |
| | `ConnectionImportAccount` | 고른 서버의 계정 지정 |
| | `ConnectionImportFiles` | 연결이 쓰는 파일이 이 PC에 있는지 백그라운드에서 보기 |
| | `internal/ConnectionTransferMessages*` | 화면 문구(영어, 한국어) |
| | `MainFrame`, `RegisteredServersPanel` | 메뉴 항목 몇 줄(File의 Import Connections는 하위 메뉴) |
| | `RegisteredServerCommands.updateConfig` | 패키지 안으로 열어, 가져온 그룹을 탐색기에 알린다 |

모델 클래스를 registry 번들의 `com.seizia.chromite.registry` 패키지에 둔 이유: 직렬화기 생성자(`protected`), 연결의
`resolveSecretsIfNeeded`(`protected`), `DataSourceParser.saveCredentialsToMap`(패키지 전용)을 같은 패키지에서만 쓸 수 있다.
이미 내보내는 패키지라 `MANIFEST.MF`를 고치지 않았다.

## 파일 형식 (버전 1)

확장자: `.chromite-connections` ("dbeaver"가 들어가지 않는다).

```
{"format":"chromite-connections","version":1,"encryption":"AES-256-GCM","kdf":"PBKDF2WithHmacSHA256","iterations":600000,"salt":"<base64 16바이트>","iv":"<base64 12바이트>","tagBits":128}\n
<암호문 + 128비트 인증 태그>
```

- 첫 줄(첫 `\n`까지, 4096바이트 안)은 평문 JSON 머리말이다. 나중 버전이 옛 파일을 읽을 수 있게 복호화에 필요한 값을 모두 여기에 둔다.
- 머리말 바이트 전체(줄바꿈 제외)를 GCM의 AAD로 넣는다. 머리말을 바꿔도(반복 횟수, salt 등) 인증이 실패한다.
- 비밀번호를 넣지 않은 내보내기는 `{"format":"chromite-connections","version":1,"encryption":"none"}` 다음에 페이로드를 평문으로 쓴다.
- 읽을 때 `format`이 다르면 "Chromite 연결 파일이 아님", `version`이 1보다 크거나 암호 방식·KDF·매개변수가 다르면 "지원하지 않는 형식"이다.
  반복 횟수는 100,000..10,000,000만 받는다(약하게 만든 파일과, 일부러 아주 느리게 만든 파일을 막음).

페이로드(UTF-8 JSON):

```
{"created":"<ISO-8601>","secrets":true|false,"configuration":{ ...data-sources.json과 같은 형식... }}
```

`configuration`은 레지스트리의 연결 설정 파일(`data-sources.json`)과 같은 형식이다. 자격 증명은 각 연결의
`configuration.credentials`, 네트워크 처리기의 `handlers.<id>.credentials`, 네트워크 프로필 처리기의 `credentials`에
`user`, `password`, 보안 속성으로 들어간다(직렬화기가 "secure" 설정 관리자에 쓰는 형식 그대로).

## 보안 결정

| 결정 | 이유 |
|---|---|
| JDK만 쓴다: AES-256-GCM, PBKDF2-HMAC-SHA256 | 외부 라이브러리 없이 모든 플랫폼에서 같다. GCM은 암호화와 무결성(변조 감지)을 함께 준다. |
| 반복 600,000번 | OWASP Password Storage Cheat Sheet(2023)의 PBKDF2-HMAC-SHA256 권장값. 파일을 열 때 한 번만 계산하므로(1초 안팎) 기다릴 만하고, 파일을 가져간 사람의 추측은 그만큼 느려진다. |
| salt 16바이트, IV 12바이트, 태그 128비트, 파일마다 `SecureRandom` | NIST SP 800-38D의 GCM 권장 IV 길이. 같은 암호로 여러 파일을 만들어도 키·IV가 겹치지 않는다. |
| 페이로드 전체를 암호화 | 연결 이름과 호스트도 민감할 수 있다. 암호화한 파일에는 머리말 말고 읽을 수 있는 글자가 없다. |
| 암호 12자 이상, 두 번 입력 | 오프라인 추측에 버틸 길이. 잃어버리면 되찾을 수 없으므로 잘못 친 암호로 만들지 않게 두 번 받는다. |
| 고정 키를 쓰지 않는다 | SWT 프로젝트 내보내기는 `credentials-config.json`을 그대로 넣었고, 그 파일은 모든 설치에 같은 고정 키(`BaseProjectImpl.java:101` `LOCAL_KEY_CACHE`)로 암호화되어 있어 누구나 풀 수 있었다. |
| 암호 틀림과 파일 바뀜을 한 문구로 | GCM은 둘을 구별할 수 없다(둘 다 인증 태그 불일치). 둘 다 "아무것도 가져오지 않았다"고 알리고 암호를 다시 묻는다. |
| 메모리 | 암호는 `JPasswordField.getPassword()`의 `char[]`로만 다루고 쓰고 나면 지운다. 키 바이트, 직렬화 버퍼, 페이로드·평문 바이트 배열도 지운다. 로그에 내용·암호를 쓰지 않는다. JSON을 다루는 동안 생기는 `String`(Gson)과 연결 객체 안의 비밀번호 문자열은 지울 수 없다(JVM 한계, 연결 객체는 원래 비밀번호를 메모리에 둔다). |
| 비밀번호를 넣지 않으면 암호화도 하지 않음 | 브리프가 "켜면 암호를 두 번" 넣으라고 했다. 대화상자가 "파일을 가진 사람은 연결 이름, 호스트, 사용자 이름을 읽을 수 있다"고 알린다. |

## 내보내는 것과 내보내지 않는 것

자격 증명은 `credentials-config.json`을 읽지 않고 연결 객체에서 채운다.

| 내보냄 | 내용 |
|---|---|
| 연결 설정 | 직렬화기가 쓰는 모든 항목(호스트, 포트, DB, URL, 드라이버 ID, 연결 종류, 색, 속성, 부트스트랩, 이벤트, 필터, 태그, 연결별 설정, 가상 모델 등) |
| 그룹(연결 폴더) | 고른 그룹과 고른 연결의 그룹, 그 상위 그룹. 체크한 빈 그룹도 남는다. 가져올 때 새로 만드는 그룹에는 설명도 넣고, 이미 있는 그룹은 그대로 둔다 |
| 연결 종류 | 연결이 쓰는 것 중 내장(dev/test/prod)이 아닌 것 |
| 네트워크 프로필 | 연결이 쓰는 전역 프로필과 프로젝트 프로필(외부 소스 프로필은 참조만). 없거나 읽지 못한 프로필은 내보낸 결과에 이름이 나온다 |
| 자격 증명(비밀번호 포함일 때) | 사용자, 저장된 비밀번호(`save-password`가 켜진 것만), 인증 모델 속성, SSH·프록시·SSL 처리기의 사용자·저장된 비밀번호·보안 속성, 프로필 처리기의 같은 값 |
| 자격 증명(비밀번호 뺄 때) | 사용자 이름만. 비밀번호, 보안 속성, 인증 속성, `save-password` 표시, 잠금 비밀번호 해시(`lockPassword`), 처리기 속성에 있는 비밀(예전 설정)은 넣지 않는다. 프로필도 같다. 가져온 쪽은 연결할 때 묻는다 |

| 내보내지 않음 | 이유 |
|---|---|
| 드라이버 정의와 jar | 드라이버는 ID로만 참조한다. 사용자 드라이버의 jar 경로는 다른 PC에 없을 수 있다. 없는 드라이버는 미리 보기에 "설치 안 됨"으로 보이고, 연결은 저장 파일을 읽을 때와 같이 "없는 드라이버"로 들어온다 |
| 회사 정책이 주는 연결, 그 연결만 든 그룹 | 정책 파일이 있는 컴퓨터의 것이다. 목록에도 없다([company-policy.md](company-policy.md) "회사가 주는 연결") |
| 인증 프로필, 저장된 필터 | 프로젝트 전체의 것이고 고른 연결에 속하지 않는다 |
| 키 파일(SSH 개인 키, SSL 인증서 파일) | 경로만 설정에 남는다. 다른 PC에서는 그 경로에 파일을 두거나 연결을 고쳐야 한다 |
| 스크립트, 설정, 프로젝트 자원 | 이 기능의 범위가 아니다. File > Export Settings가 이 연결 파일을 안에 넣어 함께 옮긴다([settings-transfer.md](settings-transfer.md)) |

## 가져오기와 충돌

가져오기는 파일 내용을 따로 만든 임시 레지스트리(같은 프로젝트, 메모리 설정 관리자)에 레지스트리 직렬화기로 읽고,
가져올 연결만 실제 레지스트리로 복사해 보통 경로(`DataSourceRegistry.addDataSource`)로 더한다. 그래서 자격 증명은 그때 쓰는 저장소
(2026-11-07부터 OS 보안 저장소, [credential-storage.md](credential-storage.md))에 저장된다. 실제 레지스트리에 바로 읽어 들이지 않는 이유: 그 경로
(`loadDataSources`)는 파일에 없는 네트워크 프로필을 지우고, 인증 프로필 목록을 파일의 것으로 바꾸고, 같은 ID의 연결을 그 자리에서 바꾼다.

충돌은 같은 ID, 또는 같은 그룹에 같은 이름인 기존 연결이다. 충돌마다 고른다(기본: 건너뛰기, "모든 충돌에"로 한 번에):

| 동작 | 결과 |
|---|---|
| 건너뛰기 | 기존 연결을 그대로 둔다 |
| 바꾸기 | 기존 연결을 지우고 파일의 연결을 **기존 ID로** 더한다(그 연결에 묶인 스크립트가 계속 찾게). 기존 연결이 연결 중이면 고를 수 없고, 가져오는 순간 다시 확인해 연결 중이면 건너뛰고 결과에 적는다. 회사 정책이 주는 연결도 고를 수 없다 |
| 사본으로 가져오기 | 새 ID, 이름은 "이름 (2)"처럼 그 그룹에 없는 이름 |

- 고른 연결을 **모두 가져오거나 하나도 가져오지 않는다.** 등록하기 전에 모두 살피고, 손상된 연결이 있으면 이름을 알리고 연결, 그룹, 네트워크 프로필, 연결 종류,
  드라이버를 하나도 남기지 않는다. 그 연결을 빼고 다시 가져올 수 있다. 이 프로젝트의 연결을 저장할 수 없을 때도 시작하기 전에 거부한다([connection-files.md](connection-files.md)).
- 충돌이 없는 연결은 파일의 ID 그대로 가져온다. 이 프로젝트의 읽을 수 없는 연결이 그 ID를 쓰면 새 ID를 준다.
- 네트워크 프로필은 가져오는 연결이 쓰는 것만 들어온다(아래 "네트워크 프로필").
- 새 연결 종류는 전역 연결 종류에 더하고 저장한다.
- 연결은 모두 더한 뒤 설정 파일과 비밀번호를 **한 번** 저장한다(`DataSourceRegistry.saveTogether`). 저장은 늘 모든 연결과 비밀번호를 다시 쓰므로 연결마다
  저장하면 서버 500개에 10초가 넘게 창이 멈춘다. 중간에 오류가 나도 그때까지 더한 것은 저장한다. 설정 가져오기의 되돌리기가 가져온 연결을 지울 때도 같다.
- 끝나면 Registered Servers에서 가져온 연결의 그룹을 펼치고 첫 연결을 고른다(새 서버 등록과 같다).

### 네트워크 프로필

프로필이 없으면 연결이 열리지 않으므로([swing-conn-advanced.md](swing-conn-advanced.md) "네트워크 프로필") 파일이 프로필을 함께 나른다. 가져올 때 정하는 것은 `NetworkProfileImport`다.

| 이 PC에 | 결과 |
|---|---|
| 그 이름이 없다 | 프로젝트 프로필로 더한다. 전역 프로필이던 것도 그렇다: 파일에는 전역과 프로젝트의 구별이 없고, 26.5.1까지의 버전도 그렇게 읽는다 |
| 같은 이름, 같은 설정 | 있는 것을 쓴다(전역이든 프로젝트든) |
| 같은 이름, 다른 설정 | 파일의 것을 "이름 (2)"로 더하고 가져온 연결이 그것을 쓴다. 결과에 새 이름이 나온다. 같은 파일을 다시 가져오면 "이름 (2)"를 찾아 쓴다 |
| 파일에도 이 PC에도 없다 | 연결만 들어오고 결과에 "네트워크 프로필 없음"으로 이름이 나온다. 다른 도구의 파일과 26.5.1까지 내보낸 파일이 그럴 수 있다 |
| 전역 프로필 파일을 읽지 못했다 | 결과에 "네트워크 프로필을 읽을 수 없음"으로 나온다. 파일에 프로필이 있으면 "이름 (2)"로 더한다. 원래 이름으로 더하면 전역 프로필을 다시 읽었을 때 그것을 가린다 |

- 비교하지 않는 것은 로그인이다: 사용자 이름, 비밀번호와 "비밀번호 저장", 개인 키의 내용과 파일 경로, SSH 로그인 방식(비밀번호, 키, 에이전트)과 에이전트 소켓, 점프 서버의 같은 값.
  인수인계를 받은 사람은 같은 터널을 자기 계정과 자기 키 파일로 쓴다. 비교하면 같은 사람이 보낸 다음 파일이 그 사람의 키 경로로 "이름 (2)"를 더하고 모든 연결이 바뀐 것으로 나온다.
  처리기를 켰는지, 호스트와 포트, 호스트 확인, SSL과 프록시 설정을 비롯한 나머지는 모두 비교한다. 비밀번호 없이 내보낸 파일에는 인증서의 내용이 없어 그것은 비교하지 못한다.
- 있는 프로필에 로그인이 하나도 없고 파일에 있으면 채운다. 사용자 이름이 없어도 키 파일 경로나 에이전트 로그인이 있으면 로그인이 있는 것이다. 있는 로그인은 바꾸지 않는다. 저장된 로그인을 읽지 못한 프로필도 그대로 둔다.
- 건너뛴 연결의 프로필은 들어오지 않는다. "계정 지정"은 데이터베이스 로그인만 바꾸고 프로필에는 쓰지 않는다.
- 미리 보기의 바뀐 것은 가져온 뒤의 프로필 이름으로 비교한다.
- 설정 가져오기를 되돌려도 더한 프로필과 채운 로그인은 남는다.

### 고르기와 자리

미리 보기(`ConnectionImportDialog`)가 고른 것(`ConnectionTransfer.Placement`)을 바꿀 때마다 `ConnectionTransfer.setPlacement`가 모든 연결의
자리(그룹), 이름, 충돌을 다시 정한다. 미리 보기와 가져오기가 같은 계산을 쓰므로 그룹 칸이 늘 실제로 들어갈 자리다. 파일 형식은 그대로다.

**고르기**

- 목록은 내보내기와 같은 모양이다: 파일의 그룹과 서버가 트리 순서로 들여 쓰여 있다. 그룹을 누르면 그 아래가 모두 체크되고, 이미 모두 체크되어 있으면 모두 풀린다. 스페이스 키는 고른 줄을 체크하거나 푼다.
- 그룹의 체크는 그 아래 서버(검색에 가려진 것도)의 체크에서만 나온다: 모두면 체크, 일부면 반쯤 체크, 없으면 빈칸이다. 빈 그룹만 자기 체크가 있다.
- 체크하지 않은 서버는 건드리지 않는다. 건너뛴 수에 들어가지 않고, 그 서버만 있던 그룹도 만들지 않는다. 그 서버만 쓰는 네트워크 프로필, 연결 종류,
  드라이버도 들어오지 않는다. 같은 ID의 연결이 이미 있다는 표시는 체크하지 않아도 보인다.
- 파일에서부터 비어 있던 그룹은 체크했을 때만 만든다("쓰지 않음"에서는 만들지 않는다). 연결을 모두 건너뛴 그룹은 만들지 않는다. 가져올 연결이 하나도 없으면 그룹도 만들지 않는다.
- 검색은 이름, 호스트, 파일의 그룹에 글자가 들어 있는 줄과 그 상위 그룹만 보인다. 숨은 줄의 체크는 그대로다. 그룹 체크, 모두 선택, 모두 해제, 모든 충돌에
  적용은 보이는 줄에만 한다.
- 목록 아래에 전체 가운데 고른 서버 수가 보인다. 검색에 가려진 것도 함께 가져오므로 그 수를 따로 적는다. 0이면 Import를 누를 수 없다.

**가져올 위치:** 최상위나 있는 그룹. 처음 값은 시작한 곳이다(그룹의 메뉴는 그 그룹, 서버의 메뉴는 그 서버의 그룹, 빈 곳과 File 메뉴는 최상위).
새 그룹은 기존 새 서버 그룹 대화상자로 이름과 자리를 정하고, **가져올 때 만든다.** 취소하면 남는 것이 없다.

**파일의 그룹**

| 선택 | 서버의 자리(가져올 위치 아래) |
|---|---|
| 그대로 (기본) | 파일의 그룹 경로 전체 |
| 고른 그룹부터 | 고른 것을 모두 담는 **가장 깊은 그룹**부터의 경로. 그 위의 그룹은 뺀다 |
| 쓰지 않음 | 가져올 위치에 바로 |

"고른 그룹부터"의 규칙:

- 고른 서버가 들어 있는 파일의 그룹만 본다. 누른 순서와 방법(모두 해제한 뒤 체크, 전체에서 풀기, 서버 하나씩)은 결과와 관계없다.
- 체크한 빈 그룹은 서버가 든 그룹과 같이 센다. 파일에서 그룹이 없는 서버는 세지 않고, 가져올 위치에 바로 들어간다.
- 모두 담는 그룹이 없으면 경로 전체가 남는다("그대로"와 같다).
- 모든 경로에서 같은 앞부분만 빼므로 파일의 서로 다른 두 그룹이 한 그룹이 되지 않는다.
- 가져올 위치에 이미 있는 같은 경로의 그룹에는 다른 방법과 같이 그 그룹에 들어간다.

가져올 위치가 `고객 A`일 때:

| 고른 서버의 그룹 | 들어갈 자리 |
|---|---|
| 회사/DB팀/운영 (전부 또는 서버 하나) | 고객 A/운영 |
| 회사/DB팀/개발, 회사/DB팀/운영 | 고객 A/DB팀/개발, 고객 A/DB팀/운영 |
| 회사/DB팀/운영, 회사/웹팀/운영 | 고객 A/회사/DB팀/운영, 고객 A/회사/웹팀/운영 |
| 회사/DB팀/운영, 협력사/운영 | 고객 A/회사/DB팀/운영, 고객 A/협력사/운영 |

**같은 자리의 같은 이름:** 파일의 두 서버가 같은 그룹에 같은 이름으로 들어가게 되면 목록 순서로 앞의 것이 이름을 지키고, 뒤의 것은 사본처럼 "이름 (2)",
"이름 (3)"이 된다. 고른 서버 가운데 그 자리에서 그 이름을 쓰는 것이 있으면 다음 번호다. 이름 칸에 `주문 DB → 주문 DB (2)`로 보인다(좁으면 앞의 이름을 줄인다). 이 이름은 파일만 보고 정하고, 기존 연결과의
충돌은 바뀐 이름으로 본다. 그래서 같은 파일을 같은 방법으로 다시 가져오면 짝이 맞는다. 사본은 기존 연결과 이번에 가져오는 연결이 쓰지 않는 이름을 받는다.

**충돌:** 체크, 위치, 파일의 그룹을 바꿀 때마다 다시 본다. 사용자가 정한 동작은 그 서버의 충돌이 같은 종류(같은 연결, 같은 이름)인 동안 그대로다. 바꾸기를 정했는데
새 자리의 기존 연결을 바꿀 수 없으면(연결 중, 회사 정책) 건너뛰기로 보인다.

- 같은 ID의 연결이 다른 그룹에 있으면 "같은 연결"이다. "바꾸기"는 ID를 지키고 미리 보기에 보이는 그룹으로 옮긴다. "건너뛰기"는 있던 자리에 둔다.
- 파일의 두 서버가 같은 기존 연결을 바꾸게 되면(하나는 ID가, 하나는 이름이 같음) ID가 같은 것이 바꾸고 다른 것은 새 연결로 더한다.
- 그룹을 내보낸 파일을 그 그룹에 "그대로" 다시 가져오면 같은 이름의 하위 그룹(`A/A`)이 자리가 된다. 이름이 같다고 합치지 않는다: 하위 그룹이 상위 그룹과 이름이 같은 경우와 가릴 수 없다.
- 새로 만드는 그룹에는 파일에서 온 그룹의 설명이 들어간다. 이미 있는 그룹의 설명은 바뀌지 않는다.
- 회사 정책이 주는 연결이 있는 그룹에도 가져올 수 있다. 그 그룹에는 사용자가 자기 연결과 그룹을 만들 수 있기 때문이다([company-policy.md](company-policy.md) "사용자에게 보이는 것").
- **트랜잭션:** 가져오기는 세션을 건드리지 않는다. 연결 중인 연결은 바꾸지 않으므로 커밋·롤백 질문(공통 규칙의 트랜잭션 안전 규칙)이 생길 일이 없다.
- 잘못된 암호, 바뀐 파일, 형식이 다른 파일은 미리 보기 전에 멈춘다. 레지스트리는 바뀌지 않는다.

결정과 이유:

| 결정 | 이유 |
|---|---|
| 새 그룹은 가져올 때 만든다 | 미리 보기에서 취소하면 아무것도 바뀌지 않아야 한다 |
| 그룹에 자기 체크를 두지 않는다 | 처음에 모두 체크되어 있으므로 개발을 풀어 운영만 남기는 것이 보통이다. 상위 그룹에 체크가 따로 남으면 모두 해제한 뒤 운영을 체크한 것과 결과가 다르고, 화면에서 까닭을 알 수 없다 |
| 겹친 서버 이름은 충돌이 아니라 새 이름으로 보인다 | 충돌은 이미 있는 연결과의 관계다. 두 서버 모두 새로 들어오므로 할 일을 고를 것이 없다 |
| 설정 가져오기는 고르기 없이 | 설정 가져오기([settings-transfer.md](settings-transfer.md))는 다른 PC의 상태를 옮긴다. 같은 미리 보기를 쓰지만 자리를 정하지 않아(`setPlacement`를 부르지 않음) 모든 연결이 파일의 그룹으로 간다 |

### 기존 연결과 비교

기존 연결이 있는 서버는 "기존 연결" 칸에 "바꾸기"가 무엇을 바꾸는지 보인다. 같은 사람에게서 두 번째 파일을 받았을 때 달라진 서버만 찾기 위한 것이다.

| 표시 | 뜻 |
|---|---|
| - | 기존 연결이 없다. 새 서버다 |
| 변경 없음 | 바꿔도 달라지는 설정이 없다(아래 예외) |
| 바뀜: 호스트, 포트 | 달라지는 설정의 이름. 도구 설명에 설정마다 `지금 값 → 파일의 값`이 나온다 |

- 앞에 "같은 이름"이 붙으면 ID가 아니라 그룹과 이름으로 찾은 연결이고, "연결 중"이 붙으면 바꿀 수 없다.
- 검색 옆의 목록에서 새 서버나 바뀐 서버만 볼 수 있다. 바뀐 것만 바꾸려면 "바뀐 서버"를 고르고 "모든 충돌에: 바꾸기 > 적용"을 누른다. 보이는 것에만 적용된다.
- 체크하지 않은 서버도 비교한다. 서버를 풀어도 걸러 놓은 목록에서 사라지지 않는다.
- "계정 지정"으로 정한 계정은 비교에 들어간다. 자기 계정으로 가져왔던 서버는 같은 계정을 다시 지정하면 계정 때문에 바뀐 것으로 보이지 않는다.
- 비교하는 것은 내보내기 파일에 담기는 연결의 모든 설정이다. 기존 연결을 내보낼 때와 같은 JSON으로 메모리에서 만들어 항목마다 비교한다(`ConnectionComparison`).
  화면에 이름을 정해 두지 않은 설정은 "기타 설정"이고, 도구 설명에 파일의 이름으로 나온다.

"변경 없음"이라도 바꾸기가 다르게 하는 것:

- **그룹**: 비교하지 않는다. 받은 사람이 자기 트리에 맞게 옮긴 서버가 모두 바뀐 것으로 보이기 때문이다. 바꾸면 그룹 칸의 자리로 옮긴다.
- **비밀번호가 없는 파일**: 비밀번호를 비교할 수 없다. 바꾸면 저장된 비밀번호를 지우고 다음에 연결할 때 묻는다. 도구 설명에 그렇게 나온다. 사용자 이름과 호스트가 같아도 지운다:
  남겨 두면 저장된 비밀번호가 다른 사람의 파일에 적힌 계정이나 호스트로 간다. 잠금 암호와 보안 속성도 같다.
- 연결 유형의 내용: 같은 것이 이미 있으면 바꾸기도 바꾸지 않는다. 다른 것을 가리키면 바뀐 것이다. 네트워크 프로필의 내용이 다르면 새 이름의 프로필을 쓰므로 프로필이 바뀐 것으로 보인다.
- 호스트와 포트로 만든 URL은 주소가 바뀔 때 함께 바뀌므로 따로 적지 않는다.

비밀은 다르다는 것만 보인다: 비밀번호, 보안 속성, 이름이 비밀인 드라이버 속성, 셸 명령, 초기화 SQL. 명령과 SQL에는 비밀번호가 어디에나 있을 수 있다. 파일의 명령과 SQL은
이름 칸의 도구 설명에 있다. 그 밖의 값과 URL은 비밀번호를 가려(`ConnectionUrlMask`) 보이고, 가린 뒤에 같으면 "다름"이다. 호스트 칸에 URL이 보일 때도 가린다.
밖에서 온 글은 글자 그대로 보인다([outside-text.md](outside-text.md)).

### 계정

미리 보기의 "계정 지정"은 고른 서버의 사용자 이름과 비밀번호를 가져오기 전에 바꾼다. 체크가 아니라 **선택한 줄**에 쓴다(그룹을 선택하면 그 아래
보이는 서버). 그래서 가져올 서버를 바꾸지 않고 묶음마다 다른 계정을 줄 수 있다. 같은 서버에 다시 지정하면 나중 것이 남는다.

- 사용자 칸에 파일의 이름과 새 이름이 `owner → me`로 보인다. 이름을 비우면 `owner → (물음)`이다. 비밀번호 칸은 가져온 뒤의 상태다.
- 이름과 비밀번호를 **함께** 바꾼다. 비밀번호를 비우면 저장하지 않고 연결할 때 묻는다. 파일의 비밀번호가 새 이름과 함께 남는 경우는 없다. 이름 없이 비밀번호만 넣을 수는 없다.
- 이름과 비밀번호로 로그인하지 않는 서버(Windows 인증, pgpass 등)와 URL에 로그인이 적힌 서버는 바꾸지 않는다. 고른 서버 가운데 몇 개인지 창에 보인다.
- SSH 터널과 프록시의 계정, Oracle의 역할 같은 다른 인증 설정은 파일 그대로다. 고른 서버에 터널이 있으면 창에 알린다.
- 지정한 계정은 미리 보기에만 있다. 취소하거나 가져오기가 끝나면 비밀번호를 메모리에서 지운다. 비밀번호는 화면, 메시지, 로그에 나오지 않는다.
- 지정을 파일의 계정으로 되돌리려면 취소하고 다시 연다.
- 설정 가져오기의 미리 보기에는 사용자 칸만 있고 계정 지정이 없다. 자기 설정을 다른 PC로 옮기는 일이기 때문이다.

### 이 PC의 파일

키, 인증서, 지갑, 데이터베이스 파일을 쓰는 서버가 있으면 "로컬 파일" 칸이 생긴다. 파일이 여럿이면 가장 나쁜 상태가 보이고, 도구 설명에 파일마다 나온다.

| 표시 | 뜻 |
|---|---|
| 있음 | 이 PC에 있다. 내용은 읽지 않는다 |
| 없음 (경고 아이콘) | 이 PC에 없다. 가져올 수는 있고, 연결 속성에서 경로를 고친다 |
| 확인 안 함 | 네트워크 경로, 네트워크 드라이브, 변수(`${…}`)나 `~`가 든 경로 |

- 보는 것: SSH 키, PostgreSQL의 인증서와 키, SSL 설정의 인증서와 저장소, Oracle의 TNS 폴더와 지갑, SQLite·H2 같은 파일 데이터베이스.
- 네트워크 경로는 열지 않는다. 있는지만 물어도 Windows가 이 PC의 계정으로 그 컴퓨터에 로그인하는데, 경로는 다른 사람이 준 파일에서 온다.
  UNC 경로는 글자로 알아보고, 연결된 드라이브는 드라이브 문자의 종류를 Windows에 물어 알아본다. 둘 다 그 컴퓨터에 닿지 않는다.
- 파일은 백그라운드에서 본다. 느린 드라이브에서도 창이 멈추지 않는다.
- 이 PC의 폴더 안에 있는 다른 컴퓨터로 가는 링크는 알아보지 못한다. DB 클라이언트의 설치 폴더는 표시하지 않는다.

### 인수인계

많은 서버를 맡던 사람이 다른 사람에게 넘기는 순서:

1. 넘기는 사람: Registered Servers에서 넘길 그룹의 메뉴 > 연결 내보내기. 비밀번호를 함께 넘기려면 "Include passwords"를 켜고 암호를 정한다. 암호는 파일과 다른 길로 전한다.
2. 받는 사람: 자기 트리에서 넣을 그룹의 메뉴 > 연결 가져오기. 맡을 서버만 체크한다. 이름이나 호스트로 검색해 묶음마다 고를 수 있다.
3. 파일의 상위 그룹이 자기 트리와 맞지 않으면 "파일의 그룹"을 "고른 그룹부터"로 바꾼다. 고른 서버를 모두 담는 그룹의 위쪽이 빠진다. 묶음마다 다른 그룹에 넣으려면 가져오기를 여러 번 한다.
4. 자기 계정으로 연결할 서버를 선택하고 "계정 지정"을 누른다. 계정이 다른 묶음마다 되풀이한다.
5. 같은 파일을 다시 가져와도 이미 있는 서버는 "변경 없음"으로 보이고 기본이 건너뛰기라서 겹치지 않는다.
6. 가져온 그룹의 메뉴 > 연결 테스트로 연결되지 않는 서버를 찾는다(아래 "연결 테스트").

두 번째 파일을 받으면 **계정을 먼저** 지정한다. 파일에는 넘긴 사람의 계정이 들어 있어, 그대로 비교하면 자기 계정으로 바꾼 서버가 모두 바뀐 것으로 보인다.

1. 가져오기를 열고 "계정 지정"으로 처음과 같은 계정을 같은 서버에 지정한다.
2. 목록을 "바뀐 서버"로 바꾸고 도구 설명에서 무엇이 바뀌는지 본다.
3. "모든 충돌에: 바꾸기 > 적용"을 누르고 가져온다. 새 서버도 함께 들어온다. 원하지 않으면 "새 서버"에서 푼다.

파일에는 넘긴 사람의 것도 들어 있다. 미리 보기에서 확인할 것: 사용자 이름과 비밀번호, SSH 키·인증서·Oracle 네트워크 폴더의 경로(넘긴 사람 PC의 경로),
연결할 때 실행하는 명령과 SQL. 계정은 미리 보기에서 바꾸고, SSH 터널의 계정과 경로, 명령은 가져온 뒤 서버마다 연결 속성에서 고친다.
셸 명령은 저절로 실행되지 않는다. 처음 실행하기 전에 승인을 묻고, 승인은 파일로 따라오지 않는다([shell-command-approval.md](shell-command-approval.md)).

### 연결 테스트

Registered Servers의 그룹이나 빈 곳의 메뉴 > 연결 테스트. 목록에서 서버를 고르고 "테스트"를 누르면 같은 목록에 결과가 나온다. 사용자가 누를 때만 시작한다.

- 서버마다 많아야 한 번 연결하고 바로 끊는다. 다시 시도하지 않는다. 한꺼번에 4대까지 한다.
- 저장된 연결의 임시 사본으로 연결한다. 저장된 설정과 열린 세션은 그대로다. 연결 대화상자의 연결 테스트와 같은 작업(`ConnectionTestJob`)을 쓴다.
- **연결 이벤트의 명령, 초기화 SQL, 기본 데이터베이스·스키마와 커밋 방식은 적용하지 않는다.** 많은 서버에서 한꺼번에 실행할 것이 아니다. 그래서 이것 때문에 실패하는 연결은 여기서 드러나지 않는다. 드라이버가 연결하면서 읽는 정보 말고는 SQL을 실행하지 않는다.
- 묻지 않는다. 물어야 연결되는 서버는 "테스트하지 않음"과 이유로 보인다: 저장된 비밀번호 없음, 터널의 비밀번호, 내려받을 드라이버 파일, 웹 브라우저로 로그인, 승인하지 않은 명령. 파일 데이터베이스는 비밀번호 없이 연결한다.
- 비밀번호가 빈 채로 저장된 계정("비밀번호 저장"이 켜져 있음)은 빈 비밀번호로 연결한다. 비밀번호 없이 가져온 연결은 이 설정이 꺼져 있어 테스트하지 않는다.
- 칸보다 긴 결과는 도구 설명에 모두 보인다. 드라이버의 오류에 연결 URL이 있으면 그 안의 비밀번호를 가린다.
- 테스트가 끝나면 Enter는 "닫기"다. 같은 서버에 비밀번호를 다시 보내는 것은 "테스트"를 다시 누를 때뿐이다.
- "중지"와 창 닫기는 남은 서버를 시작하지 않고, 연결하는 중인 것을 취소한다.

서버가 계정을 잠그지 않게 하는 규칙:

- 같은 호스트의 같은 계정은 하나씩 연결한다. 비밀번호가 거절되면 그 계정의 나머지 서버는 연결하지 않고, 어느 서버에서 거절됐는지 적는다. 다시 "테스트"를 누르면 처음부터 다시 한다.
- 호스트와 계정은 대소문자를 가리지 않고, 포트는 보지 않는다. 이 PC의 주소(`localhost`, `127.x`)만 포트까지 본다. 직접 연 터널의 입구일 수 있기 때문이다.
- 도메인 계정(이름에 `\`나 `@`가 있는 것, NTLM, Active Directory 비밀번호)은 호스트가 달라도 한 계정이다.
- SSH 터널은 지나가는 호스트와 사용자가 모두 같으면 한 터널로 본다. 처음 열릴 때까지 하나씩 하고, 열리지 않으면 같은 터널의 나머지는 연결하지 않는다.

알 수 없어 막지 못하는 것:

- 한 호스트를 다른 이름(IP 주소와 이름, 별칭)으로 적은 연결은 다른 호스트로 본다. 변수로 적은 주소와 계정은 적힌 글로 비교한다.
- 중간 서버의 계정은 같고 마지막 서버가 다른 터널은 다른 터널로 본다.
- PostgreSQL 드라이버는 서버가 SQLSTATE `28000`으로 거절하면 SSL을 바꾸어 스스로 한 번 더 로그인한다(`sslmode`가 없거나 `prefer`, `allow`일 때). 틀린 비밀번호는 보통 `28P01`이라 한 번이지만, PostgreSQL이 LDAP, PAM, RADIUS로 확인하는 서버는 `28000`을 쓴다. 그런 서버에서는 테스트 한 번이 로그인 두 번이 된다. 보통의 연결도 같다.

잰 것(2026-12-29, 틀린 비밀번호로 한 번 연결할 때 서버에 닿은 연결 수): SQL Server, Oracle, MariaDB, MySQL(MariaDB 드라이버) 1. PostgreSQL은 가짜 서버로 재어 `28P01` 1, `28000` 2(`sslmode`가 `disable`이나 `require`면 1).

### 연결할 때 실행하는 것

연결을 열거나 끊을 때 무엇을 실행하는 서버는 이름 앞에 경고 아이콘이 있다. 도구 설명에 실행하는 때와 글이 나온다.

- 표시하는 것: 켜져 있는 셸 명령(연결 전후, 끊기 전후, 비밀번호를 얻는 명령)과 초기화 SQL. 꺼 둔 명령은 실행되지 않으므로 표시하지 않는다.
- 글은 파일에 있는 그대로다. 변수도 풀지 않는다. 풀린 명령은 실행하기 전의 승인 창이 보인다.
- 알리기만 한다. 명령과 SQL은 파일 그대로 들어온다. "바꾸기"와 설정 가져오기의 연결 미리 보기도 같다.
- 초기화 SQL은 연결할 때마다 DB에서 실행된다. H2와 확장을 불러오는 SQLite 말고는 승인을 묻지 않는다. 원하지 않으면 연결 속성에서 지운다.
- 명령은 저장 파일을 읽는 코드와 같은 규칙으로 읽는다(`ConnectionTransfer.getCommands`). 다르게 읽으면 표시 없이 실행되는 명령이 생긴다.
- H2 URL에 적은 SQL(`INIT=`)은 표시하지 않는다. 연결할 때 승인을 묻는다.
- 도구 설명은 30줄까지 보인다. 화면에 보이지 않는 글자는 보이게 바꾼다(`HiddenCharacters`).

## OS 보안 저장소 이전과의 관계

- 내보내기는 연결 객체에서 자격 증명을 읽는다(`SecureCredentials`, 처리기의 `getSecureProperties`). 프로젝트가 비밀 저장소를 쓰면
  (`isUseSecretStorage`) 먼저 `resolveSecretsIfNeeded`/`DBWNetworkProfile.resolveSecrets`로 비밀 컨트롤러에서 읽는다.
  직렬화기가 비밀 저장소 프로젝트에서 자격 증명을 쓰지 않아도 이 단계가 채운다.
- 가져오기는 `addDataSource`(→ `persistSecretIfNeeded`)로 더하고 끝에 설정을 한 번 저장한다.
- 그래서 다음 작업에서 저장 위치를 바꿀 때 이 기능의 코드를 바꿀 필요가 없도록 했다. 다음 작업은 이 기능으로
  "내보내기 → 새 PC에서 가져오기 → 비밀번호 없이 연결"이 계속 되는지 확인해야 한다(아래 확인 절차).
- **2026-11-07 이전 완료**([credential-storage.md](credential-storage.md)): 이 기능의 코드는 바꾸지 않았다(데스크톱 프로젝트는
  `isUseSecretStorage`가 여전히 false이고, 직렬화기가 쓰는 저장소만 바뀌었다). 확인: 이전한 작업 공간에서 비밀번호 포함 내보내기 →
  자기 keyring을 쓰는 빈 작업 공간에서 가져오기 → 5개 모두 비밀번호를 묻지 않고 연결, 다시 시작한 뒤에도 같음(credential-storage.md "확인" 6).
- 작업 공간을 복사해도 비밀번호가 다른 PC로 따라가지 않으므로, 내보내기 대화상자의 암호 안내(`transfer_export_passphrase_hint`)에
  "저장된 비밀번호는 이 PC의 보안 저장소에 있어 작업 공간을 복사해도 따라가지 않고 이 파일에는 담긴다"는 문장을 더했다. 따로 묻는 대화상자는 두지 않았다.
- 가져온 연결을 저장하다 보안 저장소가 실패하면 결과 알림 뒤에 그 오류를 보인다(`transfer_import_save_failed`, `ConnectionTransferCommands`).

## 다른 도구에서 가져오기

목적: 다른 도구를 쓰던 사용자가 연결을 손으로 다시 만들지 않게 한다(감사 A-X4, O23). SWT에는 도구마다 `ConfigImportWizard*`가 있었지만
읽는 코드가 모두 UI 번들(`ui.config.migration`, `ext.oracle.ui`)에 있어 SWT를 지울 때 함께 없어졌다(`263b8ddb45`). 남은 모델 코드에는
다른 도구의 파일을 읽는 코드가 없었다(검색: `ImportConnectionInfo`, `connections.xml`, `ConfigImport`, 도구 이름). 그래서 읽는 규칙을 모델 번들로 옮겼다.

### 지원하는 원본

| 원본 | 파일 | 읽는 것 | 비밀번호 |
|---|---|---|---|
| Oracle SQL Developer | `connections.json`(연결 내보내기도 같은 형식), `connections.xml`(SQL Developer 설정의 `system*/o.jdeveloper.db.connection*`) | 이름, 호스트, 포트, SID 또는 서비스 이름, 사용자, 역할(SYSDBA·SYSOPER), OS 인증, 연결 방식(기본, TNS 별칭, 사용자 URL). Oracle URL이 아닌 사용자 URL은 URL로 드라이버를 고른다 | 읽지 않음 |
| Toad | 연결 내보내기 XML(`ConnectionHierarchy/DbPlatform[name=Oracle]/Connections/Connection`) | Oracle 연결: 별칭, 호스트, 포트, SID, 서비스 이름 여부, 사용자, 역할, SSH 터널(호스트, 포트, 사용자, 키 파일 경로) | SSH 비밀번호만, 파일에 평문 `SSHPassword`로 있을 때 |
| DataGrip | 프로젝트 `.idea` 또는 IDE 설정 `options` 폴더의 `dataSources.xml`(같은 폴더의 `dataSources.local.xml`을 함께 읽음), 복사한 `<data-source>` 조각을 저장한 파일 | 이름, JDBC URL(호스트·포트·DB를 뽑음), 사용자, DB 종류·드라이버 단서, 드라이버 속성, 같은 폴더 `sshConfigs.xml`의 SSH 터널 | 읽지 않음(파일에 없다) |
| DbVisualizer | `dbvis.xml`(`~/.dbvis/config233`, 7.x는 `config70`) | 별칭, 서버·포트·DB 또는 URL, 사용자, DB 종류·드라이버 이름·드라이버 클래스, 같은 폴더 `sshservers.xml`의 SSH 터널 | 읽지 않음(`Password`는 암호화한 값) |
| pgAdmin 4 | 서버 내보내기 JSON(`servers.json`, Tools > Import/Export Servers) | 이름, 호스트, 포트, 관리 DB, 사용자, 연결 매개변수(SSL 등). 드라이버는 늘 PostgreSQL | 읽지 않음(파일에 없다) |
| Navicat | 연결 내보내기 파일(`.ncx`, File > Export Connections) | 연결 이름, DB 종류(`ConnType`), 호스트, 포트, DB, 사용자 | 읽지 않음(Navicat이 암호화한 값) |
| MySQL Workbench | `connections.xml`(Windows `%APPDATA%\MySQL\Workbench`, macOS `~/Library/Application Support/MySQL/Workbench`, Linux `~/.mysql/workbench`) | 연결 이름, 호스트, 포트, 기본 스키마, 사용자, SSH 터널, SSL. 드라이버는 늘 MySQL | 읽지 않음(`password`·`sshPassword` 키를 건너뜀. 도구는 비밀번호를 자기 보관소에 둔다) |
| SQuirreL SQL | 별칭 파일 `SQLAliases23.xml`(`~/.squirrel-sql`, 같은 폴더 `SQLDrivers.xml`을 함께 읽음) | 별칭 이름, JDBC URL(호스트·포트·DB를 뽑음), 사용자, 드라이버 이름·클래스 | 별칭의 평문 `password` |
| SQL Server Management Studio | 등록된 서버 내보내기 파일(`.regsrvr`, Registered Servers > Tasks > Export) | 이름, 그룹, 서버 주소(인스턴스, 포트), DB, 사용자, 인증 방식(Windows, Microsoft Entra), 암호화 설정. 드라이버는 늘 SQL Server | 읽지 않음(Windows 사용자의 키로 암호화한 값) |
| HeidiSQL | 설정 내보내기 파일(`.txt`, Export settings file). 휴대용 판의 설정 파일도 같은 형식 | 세션 이름, 폴더, 서버 종류, 호스트, 포트, DB, 사용자, Windows 인증, SSH 터널, SSL | 읽지 않음(HeidiSQL이 바꿔 적은 값) |
| `data-sources.json` | 프로젝트 메타데이터 폴더의 연결 파일(이 저장소의 upstream과 Chromite가 쓰는 형식) | 연결의 거의 모든 설정(아래 "data-sources.json") | 읽지 않음 |
| CSV | 첫 줄이 열 이름: `name`(필수), `driver`(또는 `type`), `host`, `port`, `database`, `user`, 그리고 있으면 `password`, `url`, `folder`(또는 `group`), `driver_class` | 쉼표, 없으면 세미콜론·탭 구분. UTF-8(BOM 무시), UTF-8이 아니면 이 PC의 기본 인코딩. 따옴표 안의 따옴표는 두 번(RFC 4180), 역슬래시는 글자 그대로 | `password` 열(사용자가 만든 평문 파일) |

감사 표(A-X4)에 SQL Workbench/J로 적혀 있던 것은 SWT `ui.config.migration`의 `sqlworkbench` 패키지이고, 이 패키지는 MySQL Workbench(`connections.xml`,
마법사 이름 "MySQL Workbench")를 읽었다. 그래서 MySQL Workbench를 옮겼다. SQL Workbench/J 가져오기는 SWT에도 없었다.

### 비밀번호 (원본 도구의 암호화를 풀지 않는다)

| 원본 | SWT가 한 일 | Chromite |
|---|---|---|
| SQL Developer | 비밀번호를 읽지 않았다(`info.password`·`password` 주소는 SQL Developer가 자기 키로 암호화한 값) | 같음. 읽지 않는다. 연결할 때 묻는다 |
| Toad | DB 비밀번호를 읽지 않았다. SSH 비밀번호는 `SSHPassword` 요소의 값을 그대로 넣었다 | 같음. SSH 비밀번호가 있을 때만 SSH "비밀번호 저장"을 켠다(SWT는 늘 켰다) |
| DataGrip | 읽지 않았다(파일에 없다. DataGrip은 OS 키체인이나 KeePass에 둔다). SSH는 비밀번호 없이 "비밀번호 저장"을 켰다 | 같음. SSH "비밀번호 저장"은 켜지 않는다 |
| DbVisualizer | 읽지 않았다(`Password`를 푸는 코드가 주석으로 남아 있었다) | 같음. 암호화한 `Password`와 SSH 비밀번호를 읽지 않는다 |
| pgAdmin | 읽지 않았다(내보내기에 비밀번호가 없다) | 같음. 연결 매개변수 중 이름이 `password`인 것도 넣지 않는다(아래) |
| CSV(SWT "사용자 정의") | `password` 열을 그대로 넣었다 | 같음 |
| Navicat | `NavicatEncrypt`로 Navicat의 고정 키 암호화를 풀었다 | 풀지 않는다(원본 도구의 암호화를 풀지 않음). `Password`, SSH·HTTP 터널, SQLite 암호화 비밀번호를 읽지 않는다. 연결할 때 묻는다 |
| SQuirreL SQL | 별칭의 `password`를 그대로 넣었다(평문) | 같음. 있는 별칭만 "비밀번호 저장"을 켠다. 별칭의 드라이버 속성은 읽지 않는다 |
| MySQL Workbench | 읽지 않았다(`password`·`sshPassword` 키를 건너뜀). SSH는 "비밀번호 저장"을 켰다 | 같음. MySQL Workbench는 비밀번호를 이 파일이 아니라 자기 보관소("Store in Vault": Windows는 사용자 설정 폴더의 암호화한 `workbench_user_data.dat`, macOS 키체인, Linux 키링)에 둔다. SSH "비밀번호 저장"은 켜지 않는다 |
| SQL Server Management Studio, HeidiSQL | (SWT에 없었다) | 읽지 않는다. 비밀번호 값은 담지 않고 건너뛰어 오류와 로그에도 나오지 않는다. HeidiSQL의 비밀번호는 키 없이 풀 수 있지만 원본 도구의 암호화는 풀지 않는다 |
| `data-sources.json` | (SWT에 없었다) | 옆에 있는 암호화한 자격 증명 파일은 읽지 않는다. `data-sources.json`에 평문으로 남은 비밀 값은 빼고 사용자 이름만 남긴다 |

가져온 비밀번호는 Chromite 파일과 같은 길(`DataSourceRegistry.addDataSource` → 지금 쓰는 저장소, 2026-11-07부터 OS 보안 저장소)로 저장된다.

### 드라이버 고르기

`ForeignConnectionImport.findDriver`가 단서를 이 순서로 본다. 처음 찾은 것을 쓴다.

1. 원본이 정한 드라이버: SQL Developer·Toad의 Oracle 연결은 `oracle:oracle_thin`.
2. 종류 이름(CSV `driver`, Navicat `ConnType`, SQuirreL 드라이버 이름 등): 별칭 표 → 드라이버 ID·`공급자:ID`·드라이버 이름(`DataSourceProviderRegistry.findDriver`) → 같은 ID의 공급자의 첫 사용 가능 드라이버.
   별칭 표는 흔한 다른 이름(postgres, pg, pgsql, mssql, sql server, mariadb 등)과 공급자의 첫 드라이버가 기본이 아닌 것(MySQL은 첫 드라이버가 5.x용이라 `mysql8`)만 담는다.
   이름은 소문자로 바꾸고 공백·`-`·`_`·`.`을 빼고 비교한다.
3. 드라이버 클래스(CSV `driver_class`, SQuirreL `driverClassName` 등): 그 클래스의 사용 가능 드라이버. 여럿이면 URL 하위 프로토콜과 같은 ID의 공급자 것.
4. JDBC URL의 하위 프로토콜(`jdbc:postgresql:` → `postgresql`): 2와 같은 규칙.

꺼진 드라이버와 "없는 드라이버"(임시)는 고르지 않는다. 어느 단서로도 못 찾으면(**알 수 없는 종류**) Generic 공급자에 사용자 드라이버
`imported_<종류>`(이름은 원본 종류, 클래스는 `driver_class`가 있으면 그것)를 만든다:

- 미리 보기에서는 만들지 않고 대기시켜 두며(`ImportFile`의 대기 드라이버), 그 드라이버를 쓰는 연결을 실제로 가져올 때만 등록하고 `drivers.xml`에 저장한다.
  건너뛴 연결 때문에 드라이버가 생기지 않는다. 같은 종류를 다시 가져오면 만든 드라이버를 다시 쓴다.
- 미리 보기의 드라이버 열은 "<종류>(알 수 없는 종류)", 표 아래에 Generic JDBC 드라이버로 가져오며 드라이버 관리자에서 클래스와 라이브러리를 넣어야 한다는 안내,
  결과 알림에도 그 연결 목록이 나온다. 같은 종류를 다시 가져와 만든 드라이버를 다시 쓸 때도 같게 표시한다(라이브러리가 아직 없을 수 있다).
- 지원 범위: Chromite는 JDBC로 100개가 넘는 DB를 지원한다. 위 규칙은 이 PC에 설치된 모든 드라이버 정의(번들 드라이버만이 아니다)에서 찾는다.

### 연결 설정 만들기

- 호스트가 있으면 호스트 방식(MANUAL). 호스트 없이 URL만 있으면 드라이버의 URL 견본으로 호스트·포트·DB를 뽑아 보고(SWT `populateBySampleParams`와 같음),
  뽑히면 호스트 방식, 아니면 URL 방식 연결이다.
- Oracle: SID/서비스(`PROP_SID_SERVICE`), 연결 방식(`PROP_CONNECTION_TYPE`: BASIC, TNS, CUSTOM), TNS 별칭은 DB 이름, TNS 경로는 `TNS_ADMIN`이 없을 때만 기본 Oracle 홈.
  역할은 SYSDBA·SYSOPER만 `oracle.logon-as` 공급자 속성(인증 모델과 연결 대화상자가 읽는 값). OS 인증은 `OracleConstants.OS_AUTH_PROP`(`@chromite-os-authentication@`) 공급자 속성.
- 드라이버 속성: 원본의 드라이버 속성(DataGrip `property`, pgAdmin `ConnectionParameters`)을 연결의 드라이버 속성으로 넣는다. 이름이 `password`(대소문자 무시)인 것은
  어느 원본이든 넣지 않는다: 드라이버 속성은 연결 설정 파일(`data-sources.json`)에 평문으로 저장된다.
- SSH 터널(DataGrip, DbVisualizer, MySQL Workbench): `ForeignConnectionImport.createSshTunnel`이 켜진 SSH 터널을 만든다. 키 파일이 있으면 키 인증과 그 경로, DataGrip의 OpenSSH 방식은
  에이전트 인증, 나머지는 비밀번호 인증이다. "비밀번호 저장"은 꺼 둔다: 켜져 있으면 연결할 때 묻지 않아 비밀번호 없는 터널이 인증에 실패한다(SWT는 켰다).
  경로 앞의 홈 폴더 자리표시(DataGrip 키 파일의 `$USER_HOME$`, pgAdmin 연결 매개변수의 `<STORAGE_DIR>`)는 `resolveHomePath`가 이 PC의 홈 폴더로 바꾼다. SSH 구현은 정하지 않는다(SSH 번들의 기본). SSH 번들이 registry 번들에 의존해 `SSHConstants`를
  쓸 수 없어 속성 이름(`authType`, `keyPath`)을 그 클래스와 같은 값의 상수로 둔다.
- 구현: 연결을 같은 프로젝트의 메모리 레지스트리에 `DataSourceDescriptor`로 만들고 레지스트리 직렬화기로 `data-sources.json` 형식을 만든다(`connections`와
  `folders`만 남김). 그다음은 Chromite 파일과 같은 `ConnectionTransfer.readConfiguration` → 미리 보기 → `importConnections`다. 새 형식 코드가 없어 SSH 처리기·자격 증명·그룹이
  저장 파일과 같은 규칙으로 들어간다.
- 충돌: 다른 도구의 연결은 늘 새 ID라 "같은 그룹의 같은 이름"만 충돌이다. 건너뛰기·바꾸기(기존 ID 유지)·사본은 위 "가져오기와 충돌"과 같다.

### SWT 대비 (근본 원인을 고친 것)

| SWT | Chromite | 이유 |
|---|---|---|
| SQL Developer OS 인증이면 사용자 이름에 속성 키(`@chromite-os-authentication@`)를 넣음 | 공급자 속성으로 넣음 | Oracle 데이터 소스는 공급자 속성을 읽는다(`OracleDataSource.java` OS 인증 분기). 사용자 이름이 깨졌다 |
| Toad 역할 "Default"를 옛 키(`PROP_INTERNAL_LOGON`)에 "Normal"로 넣음 | 넣지 않음 | 옛 키가 있으면 `OracleDataSourceProvider.getConnectionUserName`이 "user AS Normal"을 만든다 |
| SQL Developer 연결 방식 값을 그대로 넣음(예: ADVANCED) | BASIC·TNS·CUSTOM으로 바꿈 | Chromite가 아는 값만 연결 대화상자와 공급자가 읽는다 |
| SQL Developer의 Oracle이 아닌 URL도 Oracle 드라이버로 | URL로 드라이버를 고름 | SQL Developer는 다른 DB 연결도 담는다 |
| 알 수 없는 드라이버 클래스면 그 클래스로 Generic 드라이버, 클래스가 없으면 가져오기 실패 | 클래스가 없어도 `imported_<종류>` 드라이버로 가져오고 미리 보기에서 알림 | 브리프: 알 수 없는 종류는 Generic JDBC 연결로 만들고 표시 |
| 설치 폴더에서 파일을 찾음(SQL Developer) | 사용자가 파일을 고름. 이 PC의 설정 폴더가 있으면 그 연결 폴더에서 시작 | 다른 PC에서 가져온 파일도 받는다 |
| 미리 보기는 체크 표, 충돌 처리 없음(이름 뒤 번호) | Chromite 파일과 같은 미리 보기·충돌 화면 | 브리프 |

### DataGrip

SWT `DataGripDataSourceConfigXmlServiceImpl`의 규칙을 옮겼다. 고른 파일이 `dataSources.xml`이나 `dataSources.local.xml`이면 같은 폴더의 두 파일을 `data-source`의
`uuid`로 합친다(공용 먼저, 로컬이 덮음). 다른 이름의 파일은 그 파일만 읽고, XML 문서가 아니면 그 안의 `<data-source>…</data-source>` 조각을 읽는다(SWT의 "붙여 넣은 설정").
파일 고르기는 `~/DataGripProjects`가 있으면 거기서 시작한다.

| DataGrip | Chromite |
|---|---|
| `data-source@name` (없으면 URL, 그다음 uuid) | 연결 이름 |
| `jdbc-url` | 드라이버 URL 견본으로 호스트·포트·DB를 뽑으면 호스트 방식, 아니면 URL 방식 |
| `user-name`(로컬 파일) | 사용자 |
| `database-info@dbms`(로컬 파일, 예: POSTGRES), 없으면 `driver-ref` | 종류 이름 단서 |
| `jdbc-driver` | 드라이버 클래스 단서 |
| `property`(이름이 `com.intellij`로 시작하는 것과 `password`는 빼고) | 드라이버 속성 |
| `ssh-properties`(`enabled`가 false가 아님)의 `ssh-config-id` → 같은 폴더 `sshConfigs.xml`의 `sshConfig`: `host`, `port`, `username`, `keyPath`(`$USER_HOME$`을 홈 폴더로), `authType` | SSH 터널 |

빠지는 것: 같은 폴더에 `sshConfigs.xml`이 없는 SSH 터널(프로젝트 데이터 소스는 IDE 설정 폴더의 파일을 가리킨다. SWT는 이 PC의 JetBrains 설정 폴더를 모두 뒤져 찾았지만
사용자가 고르지 않은 설정을 읽지 않으려고 하지 않는다. 터널 없이 가져오고 호스트 없는 터널도 만들지 않는다), 비밀번호, 데이터 소스의 폴더·색·스키마 고르기·SSL 설정,
`jdbc-additional-properties`의 IDE 설정. SWT가 IDE의 최근 프로젝트 목록(`recentProjects.xml`)으로 채우던 프로젝트 고르기는 하지 않는다(같은 이유).

### DbVisualizer

SWT `DbvisConfigurationCreatorv7`·`DbvisConfigurationCreatorv233`의 규칙을 한 읽기 클래스로 옮겼다(두 형식이 같은 요소 이름을 쓴다). SWT는 `~/.dbvis`에서 파일을 찾았고,
Chromite는 사용자가 `dbvis.xml`을 고르며 파일 고르기를 `~/.dbvis/config233`, `config70`, `~/.dbvis` 중 있는 첫 폴더에서 시작한다.

| DbVisualizer | Chromite |
|---|---|
| `Databases/Database/Alias` (없으면 건너뜀) | 연결 이름 |
| `UrlVariables/Driver/UrlVariable` Server, Port, Database | 호스트, 포트, DB(호스트 방식) |
| `Url` | 서버가 없을 때 URL(호스트·포트·DB를 뽑거나 URL 방식). URL도 서버도 없으면 호스트 `localhost`(SWT 23.3 형식) |
| `Userid` | 사용자 |
| `Type`(예: postgresql, "generic"은 쓰지 않음), 없으면 `Driver`(SWT 이름 바꾸기 표: Oracle 9i→Oracle, Db2 LUW→Db2 for LUW, H2 2.x Embedded→H2 Embedded V.2) | 종류 이름 단서 |
| 7.x `Drivers/Driver`의 `Name`→`DefaultClass` | 드라이버 클래스 단서 |
| `SshServers/SshServer`(Enabled true)의 `id` → 같은 폴더 `sshservers.xml`의 `SshHost`, `SshPort`, `SshUserid`, `AuthenticationType`(PUBLIC_KEY면 `SshPrivateKeyFile`) | SSH 터널 |

빠지는 것: 비밀번호(`Password`, SSH 비밀번호), 폴더, 드라이버 라이브러리 경로, `databaseinfo/user/driverTypes`의 드라이버 정의 파일(SWT는 그 이름으로 드라이버를 찾았다.
종류와 URL이 같은 일을 한다), SSH 구현·known_hosts·시간 제한, 연결별 속성. SWT와 다른 점: 드라이버 이름이 없어도 건너뛰지 않는다(못 고르면 "알 수 없는 종류"로 보인다),
SSH 설정을 연결마다 찾는다(SWT는 앞 연결의 SSH 설정이 뒤 연결에 남았다).

### pgAdmin

SWT `PgAdminImportConfigurationService`처럼 pgAdmin 4의 서버 내보내기 JSON만 읽는다(`pgadmin4.db`, pgAdmin 3 설정은 SWT도 읽지 않았다). 내보내기 파일은 정해진 위치가 없어
파일 고르기의 시작 폴더를 정하지 않는다.

| pgAdmin | Chromite |
|---|---|
| `Servers.<번호>.Name` (없으면 호스트) | 연결 이름 |
| `Host`(없으면 `host`. 둘 다 없으면 건너뜀) | 호스트 |
| `Port`, `MaintenanceDB`, `Username` | 포트, DB, 사용자 |
| (늘) | 드라이버 `postgresql:postgres-jdbc` |
| `ConnectionParameters`의 각 값(이름은 camelCase: `connect_timeout`→`connectTimeout`, 값의 `<STORAGE_DIR>`은 홈 폴더. `password` 제외) | 드라이버 속성 |

빠지는 것: 서버 그룹(`Group`), SSH 터널(`UseSSHTunnel`, `Tunnel*`. SWT도 옮기지 않았다), `Service`만 있는 서버, 역할·색·DB 제한·`PassFile`과 그 밖의 pgAdmin 화면 설정.
pgAdmin 서버는 늘 PostgreSQL이라 "알 수 없는 종류"가 생기지 않는다.

### Navicat

SWT `ConfigImportWizardPageNavicatConnections`처럼 사용자가 고른 연결 내보내기 파일(`.ncx`)만 읽는다. Windows의 Navicat은 연결을 레지스트리에 두지만
레지스트리는 읽지 않는다(SWT도 내보내기 파일만 읽었다). 내보내기 파일은 정해진 위치가 없어 파일 고르기의 시작 폴더를 정하지 않는다.
루트가 `Connections`가 아니면 읽을 수 없는 파일로 알린다. 파일 인코딩은 XML 선언을 따른다(SWT는 마법사에서 인코딩을 골랐다).

| Navicat | Chromite |
|---|---|
| 각 연결 요소의 `ConnectionName` (없으면 건너뜀) | 연결 이름 |
| `Host`, `Port`, `Database`, `UserName` | 호스트, 포트, DB, 사용자(호스트 방식) |
| `ConnType`(예: MYSQL, MARIADB, POSTGRESQL, SQLSERVER, SQLITE, ORACLE) | 종류 이름 단서. 못 찾으면 알 수 없는 종류 |

SWT와 다른 점: SWT는 마법사에서 드라이버 하나를 골라 파일의 모든 연결에 썼다. Chromite는 새 화면 없이 연결마다 `ConnType`으로 고른다.
빠지는 것(SWT도 읽지 않았다): 비밀번호(위), SSH·HTTP 터널(`SSH*`, `HTTP*`), SSL, SQLite 파일 경로(`DatabaseFileName`), Oracle 연결 방식·서비스 이름·역할,
SQL Server 인증 방식, 문자 집합·시간 제한 같은 Navicat 화면 설정. Navicat 프로젝트·그룹(`ProjectUUID`)도 옮기지 않는다.

### SQuirreL SQL

SWT `ConfigImportWizardPageSquirrel`의 규칙을 옮겼다. SWT는 `~/.squirrel-sql`에서 두 파일을 찾았고, Chromite는 사용자가 별칭 파일(`SQLAliases23.xml`)을 고르며
같은 폴더에 `SQLDrivers.xml`이 있으면 함께 읽는다. 파일 고르기는 `~/.squirrel-sql`이 있으면 거기서 시작한다. 루트가 `Beans`가 아니면 읽을 수 없는 파일로 알린다.

| SQuirreL | Chromite |
|---|---|
| `Bean`(`Class`가 `…client.gui.db.SQLAlias`)의 `name` (없으면 건너뜀) | 연결 이름 |
| `url` | 드라이버 URL 견본으로 호스트·포트·DB를 뽑으면 호스트 방식, 아니면 URL 방식 |
| `userName`, `password`(평문) | 사용자, 비밀번호(있으면 "비밀번호 저장" 켬, OS 보안 저장소로) |
| `driverIdentifier/string` → `SQLDrivers.xml`의 `Bean`(`…fw.sql.SQLDriver`)의 `identifier/string`: `name`, `driverClassName` | 종류 이름 단서, 드라이버 클래스 단서 |

SWT와 다른 점: 드라이버 파일이 없거나 별칭의 드라이버가 그 파일에 없어도 건너뛰지 않는다(SWT는 가져오지 않았다). URL로 드라이버를 고르고, 못 고르면
"알 수 없는 종류"로 보인다. SWT가 새 드라이버를 만들려고 바꾸던 SQuirreL 드라이버 URL 견본과 라이브러리 경로(`jarFileNames`)는 쓰지 않는다
(알 수 없는 종류는 다른 도구와 같은 Generic 드라이버가 되고, 드라이버 관리자에서 라이브러리를 넣는다).
빠지는 것(SWT도 읽지 않았다): 별칭의 드라이버 속성(`driverPropertiesClone`), 스키마 설정, 자동 로그인·시작할 때 연결, 색.

### MySQL Workbench

SWT `SqlWorkbenchImportConfigurationService`(패키지 이름은 `sqlworkbench`지만 MySQL Workbench를 읽었다)의 규칙을 옮겼다. SWT는 Windows에서만 `%APPDATA%\MySQL\Workbench\connections.xml`을
기본 경로로 채웠다. Chromite는 사용자가 `connections.xml`을 고르며, 파일 고르기는 홈 폴더 아래 `AppData/Roaming/MySQL/Workbench`(Windows),
`Library/Application Support/MySQL/Workbench`(macOS), `.mysql/workbench`(Linux) 중 있는 첫 폴더에서 시작한다(폴더가 있는지만 본다).
값은 요소 이름이 아니라 `key` 속성으로 찾는다(MySQL Workbench의 GRT XML). 보안 XML 파서로 읽는다.

| MySQL Workbench | Chromite |
|---|---|
| 루트의 첫 자식 목록의 각 연결: `key="name"` (없으면 건너뜀) | 연결 이름 |
| `parameterValues`의 `hostName`, `port`, `userName` | 호스트, 포트, 사용자(호스트 방식) |
| `schema` | DB(SWT는 읽지 않았다) |
| (늘) | 드라이버 `mysql:mysql8` |
| `sshHost`("호스트:포트"면 나눔), `sshUserName`, `sshKeyFile` | SSH 터널(키 파일이 있으면 키 인증, 없으면 비밀번호 인증. "비밀번호 저장" 꺼짐) |
| `useSSL`(아래 단계) | MySQL SSL 처리기(`mysql_ssl`)를 켜고 `ssl.require`, `ssl.verify.server`를 적음 |
| `sslCA`, `sslCert`, `sslKey`, `sslCipher` | 그 처리기의 `ssl.ca.cert`, `ssl.client.cert`, `ssl.client.key`, `ssl.cipher.suites` |

SSL은 SWT처럼 드라이버 속성이 아니라 MySQL 공급자의 SSL 처리기로 넣고, 속성 이름은 공급자 `plugin.xml`에 있는 것만 쓴다.
`useSSL`은 켜고 끄는 값이 아니라 단계다(MySQL Workbench 소스 `modules/db.mysql/res/mysql_rdbms_info.xml`의 `useSSL` 매개변수: 정수 목록, 기본값 1).

| `useSSL` | MySQL Workbench | Chromite |
|---|---|---|
| 0 | No | SSL 처리기 없음 |
| 없음, 1 | If available(기본값) | 처리기 켬, "SSL 필요" 끔, "서버 인증서 확인" 끔 |
| 2 | Require | "SSL 필요" 켬, "서버 인증서 확인" 끔 |
| 3 | Require and Verify CA | "SSL 필요" 켬, "서버 인증서 확인" 켬 |
| 4 | Require and Verify Identity | 3과 같음(아래 "빠지는 것") |
| 그 밖의 값 | (도구에 없음) | 가장 엄격한 단계(4, 곧 3과 같음) |

가져오기가 원본보다 느슨한 연결을 만들지 않도록 단계를 옮긴다(SWT는 처리기를 켜기만 해 인증서를 확인하지 않는 연결이 되었다). 도구에 없는 값은 원본이 무엇을 뜻했는지 알 수 없어
가장 엄격하게 읽는다. 두 값은 꺼져 있어도 적는다: SSL 패널은 없는 "서버 인증서 확인"을 켠 것으로, 데이터 소스(`MySQLDataSource.initSSL`)는 끈 것으로 읽기 때문이다.
"서버 인증서 확인"이 켜진 연결에 CA 인증서가 없으면 연결할 때 CA 인증서를 넣으라는 오류가 난다(`MySQLDataSource.initSSL`).
SWT와 다른 점: `parameterValues`가 없는 연결은 SWT처럼 파일 오류지만 이름이 없는 연결은 건너뛴다. SSH 터널은 "비밀번호 저장"을 끈다(SWT는 켰다).
빠지는 것: 비밀번호(위), 서버 인증서의 호스트 이름 확인(MySQL SSL 처리기에는 인증서 확인 하나뿐이라 `useSSL` 4는 3으로 들어온다), SWT가 드라이버 속성으로 넘기던 나머지 `parameterValues`(`SQL_MODE`, `OPT_ENABLE_CLEARTEXT_PLUGIN` 같은 MySQL Workbench 설정 이름이라
MySQL JDBC 드라이버의 속성이 아니다), Kerberos 인증(SWT는 드라이버가 `…ldap_kerberos`면 인증 방식 `mysql_krb5`와 `krb5` 경로를 넣었다.
보통 연결로 가져온다), 소켓·명명된 파이프 연결 방식, 서버 관리 설정(`server_instances.xml`).
연결 목록 아래에 연결이 없는 파일(예: Navicat 내보내기)은 오류가 아니라 "연결을 찾지 못했습니다"로 끝난다(SWT처럼 루트 이름을 보지 않는다).

### SQL Server Management Studio

등록된 서버를 내보낸 파일(`.regsrvr`)을 읽는다. 형식은 Microsoft가 공개한 SMO 소스(`microsoft/sqlmanagementobjects`의 `RegisteredServers`와 그 시험 파일)에서 가져왔다.
그룹과 서버가 저마다 문서 하나이고, `Parent`의 주소가 부모 문서의 별칭(`alias`)을 가리킨다. 내보내기 파일은 정해진 위치가 없어 파일 고르기의 시작 폴더를 정하지 않는다.

| SSMS | Chromite |
|---|---|
| `Name` (없으면 서버 주소) | 연결 이름 |
| `Parent`를 따라 올라간 `ServerGroup`의 `Name` | 그룹. SSMS가 정한 맨 위 그룹(`DatabaseEngineServerGroup` 등)은 뺀다. 이름 안의 `/`는 `-`로(Chromite에서는 그룹을 나누는 글자) |
| 연결 문자열의 `data source`, 없으면 `ServerName` | 호스트와 포트. `tcp:` 같은 앞부분은 떼고 `.`과 `(local)`은 `localhost`. 포트가 있으면 인스턴스 이름은 뺀다(SqlClient도 쓰지 않는다) |
| `initial catalog`, `user id` | DB, 사용자 |
| `integrated security`, 연결 문자열이 없는 서버(중앙 관리 서버의 구성원) | 인증 방식 Windows(`sqlserver_windows`) |
| `authentication` | Microsoft Entra 암호, 통합, MFA, 관리 ID에 맞는 인증 방식 |
| `encrypt`, `host name in certificate`, `application intent`, `multi subnet failover` | 같은 뜻의 드라이버 속성. `encrypt`가 없거나 모르는 값이면 넣지 않는다(드라이버 기본값: 암호화하고 인증서를 확인) |
| `trust server certificate=True` | "서버 인증서 신뢰" |
| (늘) | 드라이버 `sqlserver:microsoft` |

연결 문자열은 ADO.NET 규칙으로 읽는다(따옴표, 키의 공백과 대소문자 무시). 데이터베이스 엔진이 아닌 서버(Analysis Services 등)와 최근 연결 목록(`MruSqlConnectionsGroup`)은 건너뛴다.
XML이 깨진 파일은 줄 번호만 알린다: XML 해석기의 문구에는 파일 내용의 일부가 들어가, 손으로 만든 파일의 평문 비밀번호가 나올 수 있다.

빠지는 것: 비밀번호, 설명, 색, 나머지 연결 문자열 값(시간 제한, 패킷 크기, Always Encrypted 등), `OtherParams`, Entra의 서비스 주체·기본·장치 코드 인증(보통 로그인으로 들어온다).
JDBC 드라이버는 명명된 파이프와 LocalDB로 연결하지 못한다. 파이프는 그 서버의 이름으로 들어오고, `(localdb)\이름`은 그대로 들어와 연결되지 않는다.

### HeidiSQL

HeidiSQL의 "설정 내보내기"가 만든 파일을 읽는다. 형식과 값의 뜻은 HeidiSQL의 공개 소스(`apphelpers.pas`, `dbconnection.pas`, `dbstructures.pas`, `const.inc`)에서 가져왔다.
한 줄이 `Servers\폴더\이름\값이름`, 값의 형식, 값이고 `<|||>`로 나눈다. `Folder` 값이 있는 경로는 폴더다. 이 파일에는 프로그램 설정, 쿼리 기록, 비밀번호가 함께 있어 아래 값만 읽는다.
파일 고르기의 시작 폴더를 정하지 않는다.

| HeidiSQL | Chromite |
|---|---|
| 경로의 이름과 폴더 | 연결 이름, 그룹(이름 안의 `/`는 `-`로) |
| `NetType`: MySQL·MariaDB 계열 | 드라이버 `mysql:mysql8`. 마지막에 연결한 서버의 버전(`ServerVersionFull`)에 MariaDB가 있으면 `mysql:mariaDB` |
| `NetType`: SQL Server, PostgreSQL, SQLite, Firebird, InterBase, ClickHouse | 그 드라이버. InterBase는 드라이버가 없어 알 수 없는 종류 |
| `Host`, `Port`, `User` | 호스트, 포트, 사용자. SQL Server의 주소는 SSMS와 같게 읽는다. MySQL의 명명된 파이프는 `localhost` |
| `Databases` | 하나일 때 DB. 여럿(`;`)은 보일 DB의 목록이라 넣지 않는다 |
| `Host`(SQLite) | DB 파일. 여럿(`|`)이면 첫 파일 |
| `WindowsAuth`(SQL Server) | 인증 방식 Windows |
| `SSHtunnelActive`(없으면 SSH 종류의 연결), `SSHtunnelHost`(없으면 `Host`), `SSHtunnelHostPort`, `SSHtunnelUser`, `SSHtunnelPrivateKey` | SSH 터널("비밀번호 저장" 꺼짐) |
| `SSL_Active`, `SSL_CA`, `SSL_Cert`, `SSL_Key`, `SSL_Cipher`, `SSL_Verification` | 아래 표 |

| `SSL_Verification` | MySQL·MariaDB | PostgreSQL | SQL Server |
|---|---|---|---|
| 0 확인 안 함 | 처리기 켬, "SSL 필요"와 "서버 인증서 확인" 끔 | `sslmode=require` | "서버 인증서 신뢰" |
| 1 인증 기관 | 둘 다 켬 | `verify-ca` | 드라이버 기본값(암호화하고 인증서를 확인) |
| 2 인증 기관과 호스트 이름, 없거나 모르는 값 | 둘 다 켬(호스트 이름 확인은 따로 없다) | `verify-full` | 드라이버 기본값 |

SSL을 켜지 않은 연결에는 아무것도 넣지 않아 Chromite 드라이버의 기본값으로 연결한다. SQL Server는 암호화하고 인증서를 확인하므로, 스스로 서명한 인증서의 서버는 연결 설정에서 "서버 인증서 신뢰"를 켜야 한다.

빠지는 것: 비밀번호와 SSH 비밀번호, SQLite 암호화 설정(`Databases`에 들어 있다), `AdditionalParams`, 설명, 색, 시작 스크립트, 시간 제한, 압축, MySQL의 Windows 인증, ClickHouse의 포트(MySQL 프로토콜의 포트라 JDBC 드라이버가 쓰지 못한다).

### data-sources.json

프로젝트 메타데이터 폴더의 `data-sources.json`을 읽는다. 화면에는 파일 이름만 쓰고, 파일 고르기의 시작 폴더를 정하지 않는다.
레지스트리가 쓰는 형식 그대로라 `ForeignConnection`을 거치지 않고 Chromite 연결 파일과 같은 길(`ConnectionTransfer.readConfiguration`)로 넘긴다. 그래서 다른 도구의 파일보다 옮겨지는 것이 많다.

| 항목 | 가져오기 |
|---|---|
| 이름, 설명, 호스트·포트·DB·URL, 사용자(파일에 있을 때), 인증 방식, 읽기 전용, 색, 필터, 연결별 설정, 드라이버 속성, 초기화 SQL, 가상 모델(가상 열·키, 색 규칙) | 그대로 |
| 그룹 | 그대로. 파일이 하위 그룹을 이름과 `parent`로 적어도 전체 경로로 바꾼다. 빈 그룹도 만들고, 새로 만드는 그룹에는 설명도 넣는다 |
| SSH, SSL, 프록시 처리기 | 그대로. 비밀번호가 없으므로 "비밀번호 저장"은 꺼진다 |
| 네트워크 프로필 | 가져올 파일의 연결이 쓰는 것만. 같은 이름이 있을 때는 위 "네트워크 프로필"과 같다 |
| 연결 유형 | 연결이 쓰는 것만. 같은 ID가 있으면 있는 것을 쓴다 |
| 드라이버 | 공급자와 드라이버 ID로 찾는다. 없으면 "설치 안 됨"으로 들어온다 |
| 연결 전후의 셸 명령 | 그대로. 처음 실행하기 전에 승인을 묻는다([shell-command-approval.md](shell-command-approval.md)) |
| 이름 변경 전 이름(필터의 클래스 이름, 공급자 속성의 접두어, 경로 변수) | `LegacyNames`가 지금 이름으로 바꾼다. 작업 공간 이전과 같은 규칙이다([internal-rename.md](internal-rename.md) "사용자 데이터 이전") |

자격 증명은 가져오지 않는다. 비밀번호는 보통 옆의 암호화한 파일에 있어 이 파일에는 없지만, 예전 형식이나 손으로 고친 파일에는 평문이 남아 있을 수 있다.

- 이름이 비밀 값으로 보이는 항목(`password`, `pwd`, `passphrase`, `secret`, `token`, `credential`, `apikey`, 개인 키의 내용 등)을 연결, 처리기, 드라이버 속성, 프로필에서 뺀다. 드라이버마다 속성 이름이 달라 다 알 수 없으므로 넓게 뺀다.
  값이 예·아니요면 설정이라 남긴다. MySQL의 `passwordCharacterEncoding`처럼 비밀이 아닌데 빠지는 것이 있다.
- 인증 속성과 연결 잠금 암호는 모두 뺀다.
- 호스트·포트·데이터베이스로 만든 연결의 URL은 파일에서 가져오지 않고 그 값으로 다시 만든다. 호스트나 데이터베이스 칸에 비밀번호를 붙여 적은 연결은 그 값들을 버리고 아래 URL 규칙을 쓴다.
- URL로 만든 연결의 URL은 읽는 방법이 하나뿐일 때만 남긴다(`UrlSecrets`). 비밀번호가 없거나, 호스트 앞의 비밀번호(`//사용자:비밀번호@`, Oracle의 `사용자/비밀번호@`)나 비밀 값 매개 변수의 끝이 분명하면
  그것만 뺀다. 구분 글자와 `@`가 섞여 있으면 드라이버 접두어(`jdbc:postgresql://`, `jdbc:oracle:thin:@`)만 남긴다: 비밀번호가 남거나, 원래 호스트가 아닌 이름이 호스트가 되지 않게 하기 위해서다.
  이런 연결은 주소 없이 들어오므로 연결하기 전에 URL을 다시 넣어야 한다. 비밀번호가 없어도 `//host:5432/db?ApplicationName=me@company.com`처럼 포트 뒤에 `@`가 있으면 여기에 든다.
  SQL Server와 파일 DB의 URL에는 호스트 앞의 사용자가 없어 `@`를 가리지 않는다(`;user=me@server`가 남는다).
- 초기화 SQL과 셸 명령은 글 그대로 온다. 그 안에 적은 비밀번호도 함께 온다.

빠지는 것: 비밀번호, 인증 프로필, 저장한 필터, 연결의 출처(클라우드 등), 공유 자격 증명 표시, 사용자가 만든 드라이버의 정의(다른 파일에 있다).
작업 공간 전체의 네트워크 프로필도 다른 파일에 있다. 그것을 쓰는 연결은 프로필 이름만 들어오고 결과에 그 이름이 나온다. 같은 이름의 프로필을 만들거나 연결 설정에서 프로필을 바꾸기 전에는 연결되지 않는다. Chromite에 없는 종류의 처리기는 들어오지 않는다.
Chromite에 없는 드라이버는 `generic`의 `couchbase-ce`, `cql-ce`, `mongo-ce`, `neo4j_jdbc`, `odbc`, `redis-ce`, `salesforce-ce`, `timestream-ce`와 `wmi:wmi`다(upstream 커밋 540580c1ad의 `plugin.xml`과 비교). 처리기와 인증 방식은 모두 있다.
암호화한 프로젝트의 파일은 읽을 수 없다고 알린다. JSON 오류의 문구는 파일 내용을 담을 수 있어 보이지 않는다.

## upstream·SWT 대비

SWT `ProjectExportWizard`/`ProjectImportWizard`(`263b8ddb45`의 `plugins/com.seizia.chromite.core/src/com/seizia/chromite/tools/project/`)는
프로젝트 폴더 전체를 ZIP(`.dbp`)으로 묶었다(스크립트, `.dbeaver/data-sources*.json`, `credentials-config.json`, 선택하면 드라이버 jar).
자격 증명은 위 고정 키로만 보호되었다. 가져오기는 프로젝트를 새로 만드는 방식이라 기존 프로젝트에 연결을 합치지 못했다.

옮긴 것: 드라이버 참조와 없는 드라이버 처리, 연결·폴더 설정(같은 직렬화기). 옮기지 않은 것: 고정 키 보호, 드라이버 jar 묶기,
프로젝트 자원(스크립트 등) 묶기. 설정·드라이버·쿼리 라이브러리·스크립트는 2026-11-08 설정 내보내기·가져오기([settings-transfer.md](settings-transfer.md))가 옮기고, 연결은 이 파일을 그 안에 넣는다(A-C14 있음).

## 설계 결정 (판단)

| 결정 | 이유 |
|---|---|
| File 메뉴와 Registered Servers 메뉴 둘 다 | File 메뉴는 "새 PC로 옮기기"를 찾는 자리, Registered Servers는 그룹·서버를 골라 시작하는 자리다 |
| 연결 설정은 레지스트리 직렬화기를 그대로 씀 | 새 형식을 만들지 않아 설정 항목이 빠지지 않고, 저장 파일과 같은 규칙으로 읽힌다 |
| 바꾸기는 기존 ID 유지 | 기존 연결에 묶인 스크립트·편집기가 계속 찾는다 |
| 연결 중인 연결은 바꾸지 않음(묻지 않고 건너뛰고 알림) | 세션을 건드리지 않는 가장 단순하고 안전한 방법. 미리 보기에서 "바꾸기"를 고를 수 없게 하고, 가져오는 순간 다시 확인한다 |
| 비밀번호를 뺀 파일은 사용자 이름은 남김 | 비밀이 아니고, 가져온 쪽이 비밀번호만 넣으면 되게 한다 |

## 확인 결과 (2026-11-07)

이 브랜치의 Swing 제품(번들 JRE는 테스트 빌드의 `jre\`)으로, 테스트 작업 공간
("테스트 DB" 그룹에 연결 5개)의 사본(A), 빈 작업 공간 둘(B, C. 드라이버 설정 `.metadata\.config\drivers.xml`만
복사해 "드라이버가 준비된 새 PC"로 둠)을 각각 `-data`로 띄웠다. 다른 에이전트의 앱이 같은 PC에서 돌고 있어 OS 입력은 쓰지 않았다.
우리 프로세스에 붙인 테스트 에이전트(attach API)가 EDT에서 Swing API(`doClick`, `setText`, `JFileChooser.approveSelection`)로 조작했고,
화면 사진은 창 자체를 그린 것이다. 테스트 암호는 파일에서 읽어 넣었고 로그·문서에 남기지 않았다(확인 뒤 파일을 지움).

| # | 확인 | 결과 |
|---|---|---|
| 1 | A에서 File > Export Connections…, 5개 모두, 비밀번호 포함 | 12자 미만 암호와 서로 다른 암호를 막음. `all-with-passwords.chromite-connections`(2,319바이트) |
| 1b | 파일 바이트 검색 | 테스트 비밀번호 6개·암호(UTF-8/UTF-16) 0건, `127.0.0.1`·포트 5개·연결 이름 5개·그룹 이름·`postgres`·`FREEPDB1`·`mydb`·`"password"`·`"user"` 0건. 보이는 것은 머리말뿐 |
| 2 | 빈 작업 공간 B에서 가져오기 | 미리 보기 5개(비밀번호 있음, 충돌 없음) → 새로 5개. `credentials-config.json`이 보통 경로로 저장됨 |
| 3 | B에서 5개 연결(PostgreSQL, SQL Server, MariaDB, Oracle, Altibase) | 비밀번호를 묻지 않고 모두 연결됨 |
| 4 | 틀린 암호 | "암호가 틀렸거나 … 아무것도 가져오지 않았습니다", 다시 물음. 연결 0개 그대로 |
| 5 | 본문 1바이트 바꾼 파일, 머리말의 반복 횟수를 바꾼 파일 | 둘 다 같은 문구로 거부, 연결 0개 그대로 |
| 6 | Registered Servers 그룹 메뉴에서 비밀번호 없이 내보내기 → 빈 작업 공간 C에서 가져오기 | 파일에 비밀번호 0건(사용자 이름만). 가져온 5개 모두 `save-password` 꺼짐, 연결하면 5개 모두 인증 대화상자(사용자 이름 채워짐, 비밀번호 빈칸) |
| 7 | A(원래 연결 5개)에 다시 가져오기, PostgreSQL은 연결해 두고 SQL Server는 이름을 바꿔 둠 | 충돌 5개 모두 "같은 연결", 기본 건너뛰기. "모든 충돌에: 바꾸기"는 연결 중인 PostgreSQL만 건너뛰기로 둠. MariaDB 건너뛰기, Oracle 사본, 나머지 바꾸기(PostgreSQL은 모델로 억지로 바꾸기) → "0개 새로, 2개 바꿈, 1개 사본, 1개 건너뜀 / 연결 중이라 바꾸지 않음: PostgreSQL 테스트". SQL Server는 같은 ID로 원래 이름이 됨, `Oracle 테스트 (2)`는 새 ID, PostgreSQL은 연결된 채로 남음. 사본·바뀐 연결도 비밀번호 없이 연결됨 |
| 8 | 같은 그룹에 같은 이름(다른 ID)과 없는 드라이버(손으로 만든 평문 파일) | "그룹에 같은 이름", 드라이버 "no-such-driver(설치 안 됨)"와 안내. 사본 → `MariaDB 테스트 (2)`, 바꾸기 → 기존 ID 유지. 결과에 "드라이버 설치 안 됨" |
| 9 | 연결 파일이 아닌 파일, 버전 2 파일 | 각각 "Chromite 연결 파일이 아니거나 …", "더 새로운 Chromite가 만들었거나 …" |
| 10 | 앱 로그와 테스트 로그에서 비밀번호·암호 검색 | 0건. 앱 로그에 오류 없음 |

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS, `python tools/rename/gate.py` ALL GATES PASSED.
회귀 테스트는 요청이 없어 만들지 않았다.

## 확인 결과 (2026-11-08, 다른 도구에서 가져오기)

이 브랜치의 빌드 결과물(`product/swing/target/products/.../chromite-swing`, JBR 25로 실행)을 `CHROMITE_DATA`와 빈 작업 공간으로
하나만 띄웠다. OS 입력은 쓰지 않았다: 우리 프로세스에 붙인 테스트 에이전트(attach API)가 EDT에서
Swing API(`doClick`, `setSelected`, `JFileChooser.approveSelection`, 표 모델)로 조작했고, 화면 사진은 창 자체를 그린 것이다.
견본 파일은 공개된 형식으로 손으로 만들었고 실제 자격 증명이 없다(가짜 비밀번호 `csv-fake-pw`, `fake-ssh-test-pw`, 가짜 암호화 값).

| # | 확인 | 결과 |
|---|---|---|
| 1 | File > 연결 가져오기 하위 메뉴 | "Chromite 파일에서…", "다른 도구에서…". 원본 고르기: Oracle SQL Developer, Toad, CSV 파일과 비밀번호·CSV 열 안내 |
| 2 | CSV 9줄(BOM, CRLF, 따옴표 안 쉼표·따옴표, 역슬래시 경로) | 미리 보기 9개. `postgres`→PostgreSQL(`postgres-jdbc`), `mssql`→SQL Server(`microsoft`), `MySQL`→`mysql8`, `mariadb`→`mariaDB`, URL만→PostgreSQL에 호스트 `db.example.test`·5433·`sales`(URL 견본으로 뽑음), 드라이버 ID `sqlite_jdbc`→SQLite(DB `D:\data\x.db`), 클래스만→SQL Server, `"user""q"`→`user"q`. 그룹 `Imported/Team A`. 비밀번호 열이 있는 줄만 "있음" |
| 3 | 알 수 없는 종류 `FooDB` | 미리 보기 드라이버 열 "FooDB(알 수 없는 종류…)"와 표 아래 안내, 결과 알림 "알 수 없는 종류라 Generic JDBC 드라이버로 가져옴: CSV unknown". `generic:imported_foodb`(이름 FooDB, 클래스 `com.example.foodb.Driver`)가 가져올 때 만들어져 `drivers.xml`에 저장, 연결은 URL 방식 |
| 4 | 가져온 CSV 연결 | 9개 새로. 비밀번호 있는 줄만 `save-password` 켜짐, 비밀번호는 `credentials-storage.properties`(OS 보안 저장소)로 저장되고 작업 공간·데이터 폴더 파일에서 평문 검색 0건 |
| 5 | 같은 CSV 다시 | 9개 모두 "그룹에 같은 이름", 기본 건너뛰기. PostgreSQL 바꾸기(기존 ID 유지), MySQL·unknown 사본 → "0개 새로, 1개 바꿈, 2개 사본, 6개 건너뜀", `CSV MySQL (2)`·`CSV unknown (2)`. 드라이버는 다시 만들지 않고 `imported_foodb`를 다시 씀 |
| 6 | SQL Developer `connections.json` 5개 | 서비스 이름(`SERVICE`, `oracle.logon-as=SYSDBA`), SID(`SID`, OS 인증 공급자 속성, 역할 "default"는 넣지 않음), TNS 별칭(DB `SALES_PROD`, 연결 방식 TNS), ADVANCED 사용자 URL(URL 방식, 연결 방식 CUSTOM), PostgreSQL URL(→PostgreSQL 드라이버, 호스트 방식). 파일의 암호화된 `password`는 읽지 않음(비밀번호 "없음") |
| 7 | SQL Developer `connections.xml` | 주소 있는 1개만(주소 없는 `Reference`는 건너뜀). SYSOPER, 서비스 이름 |
| 8 | Toad 내보내기 | Oracle 2개만(SQL Server 플랫폼은 건너뜀). 별칭 없는 연결은 SID 이름 `ORCL`, 호스트가 없어 SSH 호스트로, SYSDBA, SSH 터널(사용자, 22, PASSWORD, 비밀번호 저장 켜짐, 비밀번호 있음). "Default" 역할은 넣지 않음 |
| 9 | CSV 파일을 Toad로 고름 | "이 파일에서 연결을 읽을 수 없습니다 / The Toad connection file cannot be parsed", 아무것도 가져오지 않음 |
| 10 | 앱 로그 | 9의 예상한 파싱 오류 말고 오류 없음. 보안 저장소는 `CHROMITE_DATA` 아래에만 생김(`%APPDATA%\ChromiteData` 변경 없음) |
| 11 | 고친 빌드로 앱을 다시 띄움 | 19개 연결, 그룹, `CSV PostgreSQL`의 저장된 비밀번호, `ORCL`의 SSH 처리기(비밀번호 있음), `imported_foodb` 드라이버가 그대로 읽힘 |
| 12 | 같은 CSV 다시(드라이버가 이미 있음) | "CSV unknown"이 다시 "FooDB(알 수 없는 종류)"로 표시, 사본 → 결과에 "알 수 없는 종류…: CSV unknown (3)". 드라이버는 하나 그대로. 앱 로그 오류 0건 |

첫 실행에서 12의 표시가 빠진 것을 보고 고쳤다(이전 가져오기가 만든 드라이버가 이름으로 찾혀 알 수 없는 종류 표시가 빠졌다 → `imported_` 드라이버로 찾힌 연결도 표시).
빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS, `python tools/rename/gate.py` ALL GATES PASSED.
회귀 테스트는 요청이 없어 만들지 않았다. 영향받을 수 있는 기능: Chromite 파일 가져오기(읽은 뒤 단계를 `readConfiguration`으로 나눔), File 메뉴의 가져오기 항목.

## 확인 결과 (2026-12-15, DataGrip·DbVisualizer·pgAdmin)

이 브랜치의 빌드 결과물을 빈 작업 공간, 따로 둔 `-configuration`·`-eclipse.keyring`·`CHROMITE_DATA`로 영어(`-nl en`)와 한국어(`-nl ko`)에서 한 번씩 띄웠다.
OS 입력 없이 우리 프로세스에 붙인 테스트 에이전트가 EDT에서 Swing API로 조작했고 화면 사진은 창 자체를 그린 것이다. 견본 파일은 SWT가 읽던 형식으로 손으로 만들었다
(가짜 호스트 `*.example.invalid`, 이름 `chr405_*`, 각 도구가 비밀번호를 둘 수 있는 자리에 가짜 표지 문자열). 이 PC에 있는 다른 도구의 설정은 읽지 않았다. 두 언어의 결과는 같았다.

| # | 확인 | 결과 |
|---|---|---|
| 1 | 원본 고르기 | Oracle SQL Developer, Toad, DataGrip, DbVisualizer, pgAdmin 4, CSV. 파일 고르기의 거르기 문구가 도구마다 바뀜 |
| 2 | DataGrip 프로젝트 `.idea/dataSources.xml`(로컬 파일과 함께) 5개 | PostgreSQL·MySQL(`mysql8`)·SQL Server·알 수 없는 종류 `FOODB`(Generic `imported_foodb`, 클래스 `com.example.foodb.Driver`, URL 방식)·이름 충돌. 호스트·포트·DB는 URL에서 뽑고 사용자는 로컬 파일에서. 드라이버 속성 `sslmode`, `ApplicationName`만 들어오고 `password`와 `com.intellij…`는 빠짐 |
| 3 | DataGrip IDE `options` 폴더(같은 폴더 `sshConfigs.xml`) 3개 | 키 인증 터널(`$USER_HOME$`을 홈 폴더로), OpenSSH 방식은 에이전트 인증, 없는 SSH 설정을 가리키는 연결은 터널 없이. 모든 터널 "비밀번호 저장" 꺼짐 |
| 4 | DataGrip에서 복사한 `<data-source>` 조각 두 개를 저장한 파일 | 2개(SQLite URL 방식, PostgreSQL 호스트 방식) |
| 5 | DbVisualizer `config233/dbvis.xml` 6개(별칭 없는 것 1개) | 5개 미리 보기: 서버 변수로 호스트 방식, Oracle URL 방식, 종류 generic인 `FooBar JDBC`는 알 수 없는 종류(7.x 드라이버 정의의 클래스), 서버·URL 없는 MariaDB는 localhost, 이름 충돌. `sshservers.xml`의 키 인증·비밀번호 인증 터널이 그 연결에만 붙음(SSH 없는 뒤 연결에 남지 않음) |
| 6 | pgAdmin `servers.json` 4개 | 3개(호스트 없는 서비스 서버는 건너뜀, 이름 없는 서버는 호스트 이름). `sslmode`, `connectTimeout`, `sslrootcert`(`<STORAGE_DIR>`을 홈 폴더로) 드라이버 속성, 연결 매개변수의 `password`는 빠짐 |
| 7 | 이름 충돌(CSV로 먼저 만든 같은 이름 연결) | DataGrip 사본 → `(2)`, DbVisualizer 건너뛰기, pgAdmin 바꾸기(기존 ID 유지, pgAdmin 값으로) |
| 8 | 빈 파일·깨진 XML·깨진 JSON·다른 JSON | "이 파일에서 연결을 읽을 수 없습니다"와 이유 한 줄(자세히는 접혀 있음), 아무것도 가져오지 않음 |
| 9 | 저장된 설정(`data-sources.json`)과 견본을 항목별 비교 | 위 값 그대로. 모든 연결 `save-password` 꺼짐 |
| 10 | 표지 문자열을 작업 공간·설정·데이터·keyring·로그·테스트 로그에서 바이트 검색(UTF-8, UTF-16) | 0건(견본 폴더에서는 찾힘, UTF-16 대조 파일도 찾힘) |
| 11 | 앱 로그 | 8의 예상한 오류만 |

빌드: 전체 제품 빌드(`-Pproduct-chromite-swing`) BUILD SUCCESS. 회귀 테스트는 요청이 없어 만들지 않았다.
확인하지 못한 것: 실제 DataGrip·DbVisualizer·pgAdmin이 만든 파일(견본은 SWT 코드가 읽던 요소 이름으로 만들었다), 가져온 연결로 실제 서버에 연결.

## 확인 결과 (2026-12-15, Navicat·SQuirreL SQL·MySQL Workbench)

이 브랜치의 빌드 결과물을 빈 작업 공간, 따로 둔 `-configuration`·`-eclipse.keyring`·`CHROMITE_DATA`로 영어(`-nl en`)와 한국어(`-nl ko`)에서 한 번씩 띄웠다.
OS 입력 없이 우리 프로세스에 붙인 테스트 에이전트가 EDT에서 Swing API로 조작했고 화면 사진은 창 자체를 그린 것이다. 견본 파일은 SWT가 읽던 요소·속성 이름(Navicat은
내보내기 파일의 `ConnType`도)으로 손으로 만들었다(가짜 호스트 `*.example.invalid`, 이름 `chr409_*`, 비밀번호를 둘 수 있는 모든 자리에 가짜 표지 문자열).
이 PC에 있는 다른 도구의 설정은 읽지 않았다. 두 언어의 결과는 같았다(저장된 `data-sources.json`을 ID를 빼고 비교해 차이 0).

| # | 확인 | 결과 |
|---|---|---|
| 1 | 원본 고르기 | Oracle SQL Developer, Toad, DataGrip, DbVisualizer, pgAdmin 4, Navicat, SQuirreL SQL, MySQL Workbench, CSV. 비밀번호 안내에 SQuirreL. 거르기 문구 `Navicat connection export (*.ncx)`, `SQuirreL SQL aliases (*.xml)`, `MySQL Workbench connections (*.xml)` |
| 2 | Navicat `.ncx` 8개(이름 없는 것 1개) | 7개 미리 보기: MYSQL→`mysql8`, POSTGRESQL, SQLSERVER→`microsoft`, MARIADB→`mariaDB`, SQLITE→`sqlite_jdbc`(호스트 없음), FOOBASE→알 수 없는 종류(Generic `imported_foobase`, 호스트 방식), 이름 충돌. 비밀번호 열 모두 "없음", SSH 처리기 없음 |
| 3 | SQuirreL `SQLAliases23.xml`과 `SQLDrivers.xml` 8개 Bean(이름 없는 별칭, 별칭이 아닌 Bean 각 1개) | 6개 미리 보기: URL에서 호스트·포트·DB를 뽑아 PostgreSQL·MySQL(`mysql8`)·SQL Server(`;databaseName=`), 드라이버 파일에 없는 드라이버의 별칭은 URL로 PostgreSQL, `FooBase Driver`는 알 수 없는 종류(URL 방식, 앞서 Navicat 가져오기가 만든 `imported_foobase`를 URL 하위 프로토콜로 다시 씀), 이름 충돌. 평문 비밀번호가 있는 2개만 "있음"과 `save-password` 켜짐 |
| 4 | 같은 폴더에 `SQLDrivers.xml`이 없는 별칭 파일 | URL로 MySQL(`mysql8`) |
| 5 | 이름 충돌(CSV로 먼저 만든 같은 이름 연결) | Navicat 사본 → `(2)`, SQuirreL 바꾸기(기존 ID 유지, SQuirreL 값으로) |
| 6 | 빈 파일·깨진 XML·다른 도구의 파일(Navicat에 SQuirreL 파일, SQuirreL에 Navicat 파일) | "이 파일에서 연결을 읽을 수 없습니다"와 이유 한 줄, 아무것도 가져오지 않음 |
| 7 | 저장된 설정(`data-sources.json`)과 견본을 항목별 비교, 앱을 다시 띄워 읽음 | 위 값 그대로. SQuirreL 평문 비밀번호 2개는 다시 띄운 뒤에도 저장돼 있음(보안 저장소) |
| 8 | 표지 문자열을 작업 공간·설정·데이터·keyring·테스트 로그에서 바이트 검색(UTF-8, UTF-16) | 0건. 가져온 SQuirreL 평문 비밀번호도 0건(보안 저장소가 암호화해 둔다). 견본 폴더와 UTF-16 대조 파일에서는 찾힘 |
| 9 | 앱 로그 | 6과 12의 예상한 오류만 |
| 10 | MySQL Workbench `connections.xml` 6개(이름 없는 것 1개, 이름 충돌 1개) | 5개 미리 보기, 모두 MySQL(`mysql8`)·비밀번호 없음. `schema`→DB. 파일의 비밀번호·SSH 비밀번호와 `SQL_MODE` 같은 다른 `parameterValues`는 가져오지 않음(드라이버 속성 0개). 이름 충돌 사본 → `(2)` |
| 11 | MySQL Workbench SSH·SSL | `sshHost`가 "호스트:포트"면 SSH 호스트·포트(비밀번호 인증), 포트 없고 `sshKeyFile`이 있으면 키 인증과 키 경로. 둘 다 "비밀번호 저장" 꺼짐. `useSSL` 없음·0·1·2·3·4·9인 연결의 저장된 처리기: 0은 처리기 없음, 없음·1은 `ssl.require`·`ssl.verify.server` 모두 `false`, 2는 `true`·`false`, 3·4·9는 `true`·`true`. 켠 `mysql_ssl`에 `sslCA`·`sslCipher` 또는 `sslCert`·`sslKey`. 연결 편집기의 SSL 탭 두 확인란이 2와 3에서 저장된 값과 같음. Kerberos 연결은 보통 MySQL 연결 |
| 12 | MySQL Workbench로 빈 파일·깨진 XML·목록 없는 파일·SQuirreL 파일·Navicat 파일 | 앞의 넷은 "이 파일에서 연결을 읽을 수 없습니다"와 이유 한 줄, Navicat 파일은 "연결을 찾지 못했습니다". 아무것도 가져오지 않음 |
| 13 | MySQL Workbench를 넣은 빌드에서 Navicat·SQuirreL 다시 가져오기 | 2·3과 같은 미리 보기와 결과 |

빌드: 전체 제품 빌드(`-Pproduct-chromite-swing`) BUILD SUCCESS. 회귀 테스트는 요청이 없어 만들지 않았다.
확인하지 못한 것: 실제 Navicat·SQuirreL·MySQL Workbench가 만든 파일, 가져온 연결로 실제 서버에 연결.

## 확인 결과 (2026-12-28, SQL Server Management Studio·HeidiSQL)

빌드 결과물을 빈 작업 공간으로 한국어로 띄우고, 우리 프로세스에 붙인 테스트 에이전트가 메뉴 흐름(원본 고르기, 파일 고르기, 미리 보기, 결과)을 Swing API로 조작했다. 견본은 공개 소스의 형식으로 지어낸 이름과
가짜 비밀번호 표지로 만들었다.

| # | 확인 | 결과 |
|---|---|---|
| 1 | `.regsrvr` 9개 서버(그룹 두 겹, 이름에 `/`, 중앙 관리 서버 구성원, Analysis Services, 최근 연결) | 7개 미리 보기. 주소의 `tcp:`·`np:`·인스턴스·포트, 따옴표가 있는 연결 문자열, 인증 방식, 암호화 설정이 표대로 저장됨 |
| 2 | HeidiSQL 설정 13개 세션(폴더 두 겹, 서버 종류 12가지, 쿼리 기록과 깨진 줄) | 13개 미리 보기, InterBase만 알 수 없는 종류. SSH 터널과 SSL이 표대로 저장됨 |
| 3 | 같은 파일 다시 | 13개 모두 "그룹에 같은 이름", 건너뜀 |
| 4 | 깨진 XML, 다른 XML, 설정이 아닌 글 | "이 파일에서 연결을 읽을 수 없습니다"와 이유. 깨진 XML은 줄 번호만 |
| 5 | 비밀번호 표지를 작업 공간·설정·데이터·로그에서 검색(UTF-8, UTF-16) | 0건 |
| 6 | 가져온 연결로 시험 서버에 연결(SQL Server 암호화 켬·끔, MariaDB SSL, PostgreSQL) | 연결됨 |

확인하지 못한 것: 실제 SSMS와 HeidiSQL이 만든 파일, Windows 인증과 Entra 인증, SSH 터널, MySQL 8 드라이버로 연결.

## 확인 결과 (2026-12-28, data-sources.json)

위와 같은 방법으로 확인했다. 견본은 upstream의 저장 코드(`DataSourceSerializerModern`)가 쓰는 모양으로 지어낸 이름과 가짜 비밀번호 표지를 넣어 만들었다.

| # | 확인 | 결과 |
|---|---|---|
| 1 | 연결 10개(하위 그룹, 사용자 연결 유형, SSH 터널, 네트워크 프로필, 셸 명령, URL 방식, 없는 드라이버 3개) | 10개 미리 보기, 드라이버 3개 "설치 안 됨". 저장된 설정이 표대로. 쓰지 않는 유형과 프로필은 들어오지 않음 |
| 2 | 이름 변경 전 이름 | 필터 클래스, `@chromite-…` 속성, `${chromite_home}`으로 바뀜 |
| 3 | 비밀번호 표지(연결, 처리기, 드라이버 속성, 인증 속성, 프로필, URL 네 모양)를 작업 공간·설정·데이터·로그에서 검색 | 0건 |
| 4 | 같은 파일 다시 | 10개 모두 "같은 연결", 건너뜀 |
| 5 | 깨진 JSON, 다른 JSON, JSON이 아닌 파일, 연결이 없는 파일 | 읽을 수 없다는 안내, 연결이 없다는 안내 |
| 6 | 시험 서버에 연결(PostgreSQL, SQL Server, MariaDB SSL) | 연결됨. 초기화 SQL이 실행되고 가상 열과 색 규칙이 저장됨 |
| 7 | 이름 변경 전 작업 공간의 이전(`LegacyNameMigration`, 옮긴 이름 규칙) | 시작할 때 복사되고 이름이 바뀜 |
| 8 | URL 146개(Oracle thin·TNS, SQL Server, PostgreSQL, MySQL·MariaDB의 여러 호스트와 `address=(…)`, 파일 DB 등; 비밀번호에 `? ; / @ & =`)를 가져와 비밀번호 표지를 미리 보기와 작업 공간에서 검색하고, 남은 호스트를 원본의 호스트와 비교 | 표지 0건, 원본에 없는 호스트 0개. 그대로 25개, 비밀번호만 뺀 것 52개, 접두어만 69개 |
| 9 | 호스트로 만든 연결 11개(호스트나 데이터베이스 칸에 비밀번호를 붙인 것, 저장된 URL에만 비밀번호가 있는 것 포함) | URL이 호스트·포트·데이터베이스로 다시 만들어짐. 표지 0건 |

확인하지 못한 것: 실제로 쓰던 프로젝트의 파일, SSH 터널과 네트워크 프로필로 연결, 가져온 셸 명령의 승인 질문.

## 변경 이력

- 2026-12-29 연결이 쓰는 전역 네트워크 프로필도 파일에 담음, 같은 이름의 프로필은 설정을 비교해 쓰거나 새 이름으로 더함, 없는 프로필을 결과에 적음(작업 1266, "네트워크 프로필").
  26.5.1까지는 전역 프로필을 파일에 담지 않았고, 같은 이름의 프로필이 있으면 설정이 달라도 그것을 썼다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 연결 내보내기와 가져오기,
  설정 내보내기·가져오기와 되돌리기, 연결 설정의 프로필 줄).
- 2026-12-29 전역 네트워크 프로필을 쓰던 연결은 프로필이 없으면 열리지 않음(작업 1245). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 여러 연결의 테스트(작업 1164, "연결 테스트"). 26.5.1까지 내보내기 창의 호스트 칸은 URL만 있는 연결의 URL을 그 안의 비밀번호까지 보였다. 이제 가린다.
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 연결 내보내기 창, 예약 실행의 질문 거절)
- 2026-12-29 기존 연결에서 무엇이 바뀌는지와 새 서버·바뀐 서버만 보기(작업 1164, "기존 연결과 비교"). 26.5.1까지 호스트 칸은 호스트 없이 URL만 있는 연결의 URL을 그 안의
  비밀번호까지 보였다. 이제 가린다. 회귀 테스트는 실행하지 않았다
- 2026-12-29 연결 미리 보기에 사용자 칸과 계정 지정, 이 PC의 파일 칸(작업 1163, "계정", "이 PC의 파일"). 회귀 테스트는 실행하지 않았다
- 2026-12-29 고른 연결을 모두 가져오거나 하나도 가져오지 않음, 내보내기 결과에 읽을 수 없어 뺀 연결(작업 1203, [connection-files.md](connection-files.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 연결 미리 보기가 명령이나 초기화 SQL을 실행하는 서버를 표시(작업 1174, "연결할 때 실행하는 것"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 가져올 서버 고르기, 가져올 위치, 파일의 그룹 쓰는 방법(작업 1162, `chromite/task-1162-import-selection`): 미리 보기가 내보내기와 같은 체크 목록이 되고 검색이 생김. File 메뉴에서
  가져온 연결도 Registered Servers에 펼쳐 보임. 파일의 두 연결이 한 기존 연결을 바꾸면 앞의 것이 사라지던 것을 고침. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 가져온 연결을 하나씩 저장하지 않고 끝에 한 번 저장(작업 1173, `chromite/task-1173-import-save`). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 Registered Servers의 서버와 그룹의 메뉴에 연결 가져오기(작업 1159, `chromite/task-1159-registered-servers-import`): 그 그룹 안으로 가져오고, 가져온 연결의 그룹을 펼친다.
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 연결 가져오기, 설정 가져오기와 되돌리기).
- 2026-12-28 가져올 때 새로 만드는 그룹에 파일의 설명을 넣음(작업 950, `chromite/task-950-group-descriptions`). Chromite 연결 파일과 설정 가져오기에서도 빠지고 있었다. 이미 있는 그룹의 설명은 바꾸지 않는다.
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 연결 가져오기, 설정 가져오기와 되돌리기).
- 2026-12-28 다른 도구에서 가져오기에 `data-sources.json`(작업 945, `chromite/task-945-import-data-sources`): `DataSourcesFileImport`, 이름 규칙을 `LegacyNameMigration`에서 `LegacyNames`로 옮겨 함께 씀. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 다른 도구에서 가져오기에 SQL Server Management Studio와 HeidiSQL(작업 944, `chromite/task-944-import-ssms-heidisql`): 읽기 클래스 두 개, 다른 도구의 연결에 인증 방식, MySQL SSL 처리기를 만드는 공용 코드.
  비밀번호를 가져오지 않는 파일의 안내를 "가져올 비밀번호가 없습니다"로(파일에는 있을 수 있다). 회귀 테스트는 실행하지 않았다.
- 2026-12-26 회사 정책이 주는 연결은 내보내지 않고, 가져온 연결로 바꾸지 않음(작업 740, `chromite/task-740-company-policy-connections`, [company-policy.md](company-policy.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 다른 도구에서 가져오기에 Navicat, SQuirreL SQL, MySQL Workbench(앱 변경 409, 감사 P26·A-X4): 모델 읽기 클래스 두 개, 원본 고르기 목록과 SQuirreL 파일 고르기 시작 폴더,
  비밀번호 안내에 SQuirreL. MySQL Workbench(감사 표의 "SQL Workbench/J"는 MySQL Workbench를 읽던 SWT `sqlworkbench` 패키지): 모델 읽기 클래스, SSH 터널과 SSL 처리기(`useSSL` 단계를 "SSL 필요"·"서버 인증서 확인"으로),
  원본 고르기 목록과 설정 폴더에서 시작하는 파일 고르기
- 2026-12-15 다른 도구에서 가져오기에 DataGrip, DbVisualizer, pgAdmin(앱 변경 405, 감사 P17·A-X4 일부): 모델 읽기 클래스 세 개, 원본의 드라이버 속성(`password` 제외)과
  SSH 터널을 만드는 공용 코드, 원본 고르기 목록과 DataGrip·DbVisualizer 파일 고르기 시작 폴더

- 2026-11-08 설정 내보내기·가져오기([settings-transfer.md](settings-transfer.md))가 쓰도록 파일 내용으로 내보내기·읽기(`exportConnectionsData`, `readData`), 가져오기 결과의 가져온·바꾼 연결 ID, 암호 묻기·결과 알림을 나눔(`ConnectionTransferCommands.readData`, `showImportResult`). 이 기능의 동작은 같다
- 2026-11-08 다른 도구에서 가져오기(Oracle SQL Developer, Toad, CSV): 모델 읽기 클래스, 드라이버 고르기와 알 수 없는 종류의 Generic 드라이버,
  같은 미리 보기·충돌 화면, File > Import Connections 하위 메뉴(감사 A-X4 일부, O23 있음)

- 2026-11-07 OS 보안 저장소 이전과의 관계 갱신: 내보내기 암호 안내 문장, 가져오기 저장 실패 알림, 이전 뒤 확인 결과([credential-storage.md](credential-storage.md))
- 2026-11-07 최초 작성: 연결 내보내기·가져오기(파일 형식 버전 1)
