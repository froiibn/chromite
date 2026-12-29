# Swing 고급 연결 설정 (conn-advanced)

## 목적

SWT 연결 편집기(`com.seizia.chromite.ui.editors.connection`, `ext.*.ui`의 연결 화면)에만 있던 고급 연결 설정을 Swing Connect 대화상자
([swing-frontend.md](swing-frontend.md) "Connect 대화상자 (SSMS식)")로 옮긴다. 우선순위는 다음과 같다.

1. 드라이버별 인증 방식과 인증 방식별 추가 칸
2. 네트워크 핸들러: SSH 터널, 프록시, SSL
3. DB별 주 양식 칸: Oracle(Basic/TNS, SID/Service), SQL Server(Encrypt, Trust server certificate)
4. 일반 설정: 연결 종류와 연결 색(쿼리 창 상태 줄·Registered Servers·Object Explorer), 연결 직후 SQL(bootstrap queries)
5. Test Connection 결과에 위 설정 반영

모델 계층(`DBPConnectionConfiguration`, `DBWHandlerConfiguration`, 인증 방식·핸들러 레지스트리)은 그대로 쓰고, SWT 화면의 load/save 규칙을 Swing 칸으로 옮겼다.
그래서 SWT 제품과 같은 연결 설정 파일(`.dbeaver/data-sources.json`, 비밀 정보는 `credentials-config.json`/보안 저장소)을 주고받을 수 있다.

## 구조

| 클래스 (`com.seizia.chromite.ui.swing`) | 역할 | 옮긴 SWT 클래스 |
|---|---|---|
| `ConnectionAuthExtras` (새로) | 인증 방식별 추가 칸(SQL Server NTLM integrated security, Oracle Role, PgPass 호스트 이름, BigQuery OAuth, Snowflake Role·Authenticator, Spanner 키 파일) | `SQLServerAuthConfigurator`, `OracleAuthDatabaseNativeConfigurator`, `PostgreAuthPgPassConfigurator`, `BigQueryAuthConfigurator`, `SnowflakeAuthSnowflakeConfigurator`, `SpannerAuthConfigurator` |
| `ConnectionDriverFields` (새로) | 드라이버별 주 양식 칸(SQL Server, Oracle, BigQuery, Snowflake, SAP HANA, Firebird Embedded, Mimer SQL) | `SQLServerConnectionPage`, `OracleConnectionPage`, `BQConnectionPage`, `SnowflakeConnectionPage`, `HANAConnectionPage`, `FireBirdEmbeddedConnectionPage`, `MimerConnectionSettingsPage` |
| `ConnectionNetworkPage` (새로) | Options의 핸들러 탭 하나("Use …" 확인란 + 설정 칸), 탭 목록 규칙 | `ConnectionPageNetworkHandler`, `ConnectionPageSettings.getDialogPages` |
| `NetworkHandlerPanel` (새로) | 핸들러 설정 칸의 공통 틀(load/save/오류)과 핸들러별 칸 고르기 | `IObjectPropertyConfigurator`, `UIPropertyConfiguratorRegistry` |
| `SshTunnelPanel` (새로) | SSH 터널 칸과 Test Tunnel | `SSHTunnelDefaultConfiguratorUI` |
| `SocksProxyPanel` (새로) | SOCKS 프록시 칸 | `SocksProxyConfiguratorUI` |
| `SslHandlerPanel` (새로) | PostgreSQL·MySQL/MariaDB·SQL Server·ClickHouse SSL 칸, Databend·TiDB Lake SSL 안내 | `SSLConfiguratorTrustStoreUI`, `PostgreSSLConfigurator`, `MySQLSSLConfigurator`, `SQLServerSSLConfigurator`, `ClickhouseSSLConfigurator`, `DatabendSSLConfigurator`, `TiDBLakeSSLConfigurator` |
| `ConnectionColors` (새로) | 연결 색(연결에 정한 색, 없으면 연결 종류 색) | `UIUtils.getConnectionColor`, `getConnectionTypeColor`, `getConnectionColorByRGB` |
| `BootstrapQueriesDialog` (새로) | 연결 직후 SQL 목록 편집 | `EditBootstrapQueriesDialog` |
| `ConnectionRestrictionsDialog` (새로, 2026-11-08) | 연결별 제한(연결 유형을 따름 / 이 연결만 정함) | `EditConnectionPermissionsDialog` |
| `ConnectionDatabaseList` (새로, 2026-11-11) | Database 칸을 서버 목록에서 고르는 편집 가능한 콤보(SQL Server·PostgreSQL·MySQL·MariaDB), 칸 아래 진행·오류 줄 |
| `SpinnerIcon.createLabel` (2026-11-12, 처음에는 `DonutSpinner`) | 길이를 모르는 짧은 기다림의 회전 도넛(상태 표시줄과 같은 스피너, 보일 때만 돎) | — | — (SSMS "데이터베이스에 연결: &lt;서버 찾아보기&gt;") |
| `ConnectionSettingsPanel` (변경) | 위 칸·탭을 주 양식과 Options에 넣고 읽기·저장 순서를 정함, 연결 설명, 연결별 제한 | `ConnectionPageGeneral`, `ConnectionPageInitialization` |
| `ConnectionDialog` (변경) | Test Connection 결과에 쓴 네트워크 핸들러 표시, 설명·제한만 바꾸면 다시 연결을 묻지 않음, 잠긴 연결의 잠금 비밀번호 확인, 임시 연결 만들기를 데이터베이스 목록과 함께 씀 | `ConnectionWizard.testConnection`, `EditConnectionWizard.checkLockPassword` |
| `QueryStatusLine` (변경) | 쿼리 창 상태 줄 바탕 = 연결 색 | — |
| `ObjectExplorerPanel` (변경) | 연결 노드 이름의 알약 = 연결 색(`ConnectionPill`, 2026-11-06 노드 바탕에서 바꿈) | `DatabaseNavigatorLabelProvider`의 연결 색 |

`MANIFEST.MF`의 `Require-Bundle`에 UI 없는 모델 번들 `com.seizia.chromite.net.ssh`, `ext.mssql`, `ext.mysql`, `ext.oracle`, `ext.postgresql`을 더했다.
상수(속성 키, 핸들러 ID)와 모델 클래스(`SSHTunnelImpl`, `SSHUtils`, 인증 방식 클래스, `OCIUtils`)를 문자열로 베끼지 않고 그대로 쓰기 위해서다.
다섯 번들 모두 이미 Swing 피처(`com.seizia.chromite.runtime.feature`, `com.seizia.chromite.db.feature`)에 들어 있으므로 결과물의 번들 수는 바뀌지 않고, SWT·JFace 번들은 여전히 없다.
2026-11-08에 같은 이유로 `ext.bigquery`, `ext.clickhouse`, `ext.mimer`, `ext.snowflake`, `ext.spanner`를 더했다(모두 `com.seizia.chromite.db.feature`에 있음).
HANA·Firebird·Databend·TiDB Lake 번들은 공급자 클래스나 상수를 내보내지 않아 의존을 더하지 않고 `plugin.xml`의 ID 문자열을 상수로 둔다.

## 화면

```
Database type     [Oracle ▾]
Connection type   [Basic ▾]                 ← Oracle만 (Basic / TNS)
Server name       [localhost:1521   ▾]      ← TNS면 숨김
Database          [ORCLPDB1        ][Service name ▾]   ← Oracle만 SID/Service
Network alias     [ORCL            ▾]       ← TNS만
TNS names folder  [               ][Browse…]← TNS만
                                            (묶음 사이 20)
Authentication    [Username/password ▾]
Login / Password / Remember password
Role              [Normal ▾]                ← 인증 방식별 추가 칸 (Oracle)
Encrypt           [Optional ▾]              ← SQL Server만
                  [ ] Trust server certificate
Connection name   [...]
── Options >> ──
Connection Properties | SSH ✓ | SSL | Proxy | Driver Properties | Provider Properties | Additional Connection Parameters
```

핸들러 탭 순서는 레지스트리의 순서(`order`: SSH 1, SSL 2, Proxy 3)이고, 쓰는 핸들러의 탭에는 확인 아이콘이 붙는다.

## 1. 인증 방식

인증 방식 목록과 Login/Password 칸은 이미 `ConnectionAuthModels`가 했다("Connect 대화상자 (SSMS식)" → "인증 방식"). 이번에는 SWT 설정 화면이 범용 칸에 더하는 칸을 옮겼다.

| 인증 방식 | 칸 | 저장 위치 | 근거 |
|---|---|---|---|
| SQL Server NTLM (`sqlserver_ntlm`) | Use integrated security (기본 켬) | 드라이버 속성 `integratedSecurity`. 다른 방식이면 지움 | `SQLServerAuthConfigurator.saveSettings`/`resetSettings`, 모델 `SQLServerAuthModelNTLM`은 속성이 없으면 true |
| Oracle Username/password (`oracle_native`) | Role: Normal / SYSDBA / SYSOPER | 인증 속성 `oracle.logon-as`(소문자). 예전 공급자 속성 `internal-logon`과 같은 키의 공급자 속성은 지움 | `OracleAuthDatabaseNativeConfigurator`, 모델 `OracleAuthModelDatabaseNative`(인증 속성 → 공급자 속성 순으로 읽음) |
| PostgreSQL PgPass (`postgres_pgpass`) | Override host name for pgpass + 이름 | 공급자 속성 `overriddenUsername`(`PostgreConstants.PG_PASS_HOSTNAME`), 비밀번호 저장 켬 | `PostgreAuthPgPassConfigurator` |
| BigQuery (`google_bigquery`, 2026-11-08) | OAuth type(Service account / User account), Key file(Service account일 때만) | 드라이버 속성 `OAuthType`(0/1, 0이고 키가 없으면 넣지 않음), `OAuthPvtKeyPath`(User account이거나 비우면 지움) | `BigQueryAuthConfigurator` |
| Snowflake (`snowflake_snowflake`, 2026-11-08) | Role(입력), Authenticator(빈 값 / Snowflake / External browser (SSO), 다른 값 입력 가능) | 인증 속성 `role`, `authenticator`(비우면 지움). 예전 공급자 속성 `@…-role@`·`@…-authenticator@`에서도 읽고 저장할 때 지움 | `SnowflakeAuthSnowflakeConfigurator` |
| Spanner (`google_spanner`, 2026-11-08) | Key file(서비스 계정 키 JSON) | 공급자 속성 `PvtKeyPath`(비우면 지움) | `SpannerAuthConfigurator` |

- 칸은 그 인증 방식을 골랐을 때만 보인다. 인증 방식 클래스는 `instanceof`로 판단한다(SWT 등록도 클래스 계층으로 고른다).
- 주 양식에 칸이 생긴 공급자 속성(Oracle `oracle.logon-as`)은 Provider Properties 표에서 뺀다. 한 값을 두 곳에서 고치지 않게 하기 위해서다.
- 바뀌지 않은 연결을 열어 Save만 눌러도 "바뀜"(다시 연결 질문)이 되지 않도록, SWT가 쓰는 기본값(빈 인증 속성 맵, `null` 공급자 속성)은 없는 키에 새로 넣지 않는다.
- SWT와 다른 점(2026-11-08): Snowflake Authenticator 목록에 없는 저장값(예: `username_password_mfa`)을 SWT는 빈 칸으로 보였지만 여기서는 그 값을 그대로 보인다.
  Role을 비우면 SWT는 예전 값을 남겼지만 여기서는 지운다. Spanner 키 파일을 비우면 SWT는 빈 문자열을 남겨 공식 드라이버에 `credentials=""`가 넘어갔다(`SpannerDataSource`). 여기서는 속성을 지운다.

### 운영체제에서 쓸 수 없는 인증 방식 (2026-12-25, 결함 698)

SQL Server의 "Windows 인증"(`sqlserver_windows`)은 `integratedSecurity=true`만 넣는다. Microsoft 드라이버는 이때 Windows에만 있는
`mssql-jdbc_auth` DLL을 찾으므로 macOS와 Linux에서는 연결되지 않는다.

- **새로 고르는 목록에서만 뺀다.** 인증 모델이 `DBAAuthModel.isSupportedByLocalSystem(driver)`로 알리고 `ConnectionAuthModels.getChoices`가 거른다.
  기본값은 true이고 `SQLServerAuthModelWindows`만 바꾼다.
- **이미 쓰는 연결은 그대로 둔다.** 저장하거나 가져온 연결을 열면 "Windows 인증"이 목록에 있고 골라져 있으며, 저장해도 방식과 드라이버 속성이 바뀌지 않는다.
- **`<enabledWhen>`(`dataSourceAuth` 확장 점)을 쓰지 않은 이유**: 그 조건은 연결할 때도 검사되어(`JDBCDataSource.openConnection`) 방식을 쓰는 연결을 모두 막는다.
  드라이버 속성 `authenticationScheme=JavaKerberos`를 더한 연결은 DLL 없이 Kerberos로 가므로 다른 운영체제에서도 막으면 안 된다.
- **jTDS는 빼지 않는다.** jTDS는 Windows가 아니면 사용자 이름이 없을 때 Java의 GSSAPI(Kerberos)를 쓴다(jTDS 소스 `TdsCore.sendMSLoginPkt`의 `createGssToken`).
  기본 jTDS 드라이버는 `mssql` 제공자의 드라이버로 바뀌어 이 방식이 원래 없고, `sqlserver` 제공자에 직접 만든 jTDS 드라이버에만 해당한다.
- **연결할 때의 오류**: `SQLServerDataSource.validateConnectionParameters`가 Windows가 아닌 곳에서 드라이버를 부르기 전에 멈추고, Windows에서만 쓸 수 있다는 것과
  대신 쓸 방식을 알린다. 마지막 URL과 속성을 보므로 "사용자 지정"에 `integratedSecurity=true`를 적은 연결도 같다. `authenticationScheme`이 `JavaKerberos`나
  `NTLM`이면 드라이버로 넘긴다. 드라이버의 오류("통합 인증에 대해 구성되어 있지 않습니다")만으로는 이유를 알 수 없다.
- **다른 방식은 거르지 않는다.** NTLM, Active Directory 방식은 DLL이 없어도 Java로 처리한다(드라이버 13.4.0. Active Directory - 통합은 Windows에서 DLL이 있을 때만 DLL을 쓰고
  아니면 MSAL을 쓴다). 새 연결에서 Kerberos를 쓰려면 "사용자 지정"을 고르고 드라이버 속성 `integratedSecurity=true`, `authenticationScheme=JavaKerberos`를 넣는다.

확인(2026-12-25): Mac이 없어 Windows에서 앱의 운영체제 판단 값(`RuntimeUtils.isWindows()`)과 `os.name`을 바꿔 확인했다(`-os macosx`로는 앱이 AppKit 호출에서 끝난다).
새 연결의 목록(SQL Server, Azure, Babelfish)에서 "Windows 인증"만 빠지고, PostgreSQL·Oracle·MySQL의 목록은 그대로였다. 저장한 연결과 `integratedSecurity=true`만 있는 옛 연결은
"Windows 인증"이 골라진 채 열리고 저장 뒤에도 같은 방식과 속성이었으며, 연결하면 새 오류가 나왔다. `JavaKerberos`를 더한 연결은 드라이버의 Kerberos 단계까지, NTLM은 서버의
로그인 거절까지 갔고, SQL Server 인증은 연결되었다. 값을 바꾸지 않은 Windows에서는 목록에 "Windows 인증"이 있고 드라이버까지 갔다. 실제 Mac, Kerberos 로그인 성공,
Active Directory 방식의 로그인은 확인하지 못했다.

## 2. 네트워크 핸들러

### 탭 목록과 저장 (`ConnectionNetworkPage`)

- 목록: `NetworkHandlerRegistry.getDescriptors(driver)`(대체된 핸들러 제외, 드라이버의 `objectType`에 맞는 것, SSH는 작업 공간이 터널 기능을 허용할 때만).
  내장 DB 드라이버는 `enableNetworkParameters`가 없으면, `disableNetworkParameters` 드라이버는 탭이 없다. 드라이버 대체가 지원하지 않는 핸들러도 뺀다.
  ([ConnectionPageSettings.java:1046-1056](../../plugins/com.seizia.chromite.ui.editors.connection/src/com/seizia/chromite/ui/dialogs/connection/ConnectionPageSettings.java)와 같은 조건)
- Swing 칸이 있는 핸들러만 탭을 만든다: SSH(`SSHTunnelImpl`), Proxy(`SocksProxyImpl`), SSL(`postgre_ssl`, `mysql_ssl`, `mssql_ssl`, 2026-11-08부터 `clickhouse-ssl`, `databend-ssl`, `tidblake-ssl`).
  SWT도 설정 화면이 없는 핸들러는 탭을 만들지 않는다.
- Databend·TiDB Lake SSL 핸들러는 `plugin.xml`에 `desktop="false"`가 붙어 있다. 그래도 SWT는 탭을 보였다: `ConnectionPageSettings.getDialogPages`는 이 값을 보지 않고,
  `isDesktopHandler`를 부르는 곳이 SWT·Swing 모두 없다(`NetworkHandlerDescriptor.java:185`만 있음). 그래서 Swing도 탭을 보인다.
- SSL 칸은 핸들러 ID로 고른다. Databend와 TiDB Lake는 같은 구현 `SSLHandlerImpl`을 쓰는데, SWT의 `UIPropertyConfiguratorRegistry`는 구현 클래스 이름을 키로 한
  `HashMap`이라(`descriptors.put(descriptor.getObjectType(), …)`) 나중에 읽힌 화면 하나가 두 DB에 모두 나왔다(코드로 판단, SWT 실행 확인 안 함).
- 읽기: 연결의 핸들러 설정(없으면 새 설정)을 칸에 채우고, "Use SSH"/"Use SSL"/"Use Proxy" 확인란은 그 설정의 `enabled`다. 확인란을 끄면 칸이 꺼진다.
  확인란 이름은 핸들러의 짧은 이름(`codeName`)이다. 핸들러의 `label`은 모델 번들이 OS 언어로 바꿔(예: "SSH 터널") 영어 화면에 섞이기 때문이다.
- 저장: 켜져 있으면 연결의 핸들러 설정 사본에 칸 값을 쓰고 `updateHandler`, 꺼져 있으면 `removeHandler`
  ([ConnectionPageNetworkHandler.java](../../plugins/com.seizia.chromite.ui.editors.connection/src/com/seizia/chromite/ui/dialogs/connection/ConnectionPageNetworkHandler.java) `saveSettings`).
  연결 레지스트리도 꺼진 핸들러는 파일에 쓰지 않는다([DataSourceSerializerModern.java](../../plugins/com.seizia.chromite.registry/src/com/seizia/chromite/registry/DataSourceSerializerModern.java) "Save network handlers' configurations").
- 비밀번호: 핸들러 비밀번호(`setPassword`)와 비밀 속성(`setSecureProperty`)에만 넣는다. 레지스트리가 저장할 때 이 값들을 `SecureCredentials`로 묶어
  OS 보안 저장소에 쓴다(2026-11-07부터, [credential-storage.md](credential-storage.md). 그 전에는 고정 키로 암호화한 `credentials-config.json`)
  ([DataSourceParser.java](../../plugins/com.seizia.chromite.registry/src/com/seizia/chromite/registry/DataSourceParser.java) `saveNetworkHandlerConfiguration`). 설정 파일·환경 설정에는 평문으로 남지 않는다.
- 켜진 핸들러의 칸이 비어 있으면(`getErrorMessage`) 대화상자 아래 빠진 값 안내에 `SSH: Enter the SSH host.`처럼 보이고 Test·Connect가 꺼진다(SWT `isPageComplete`).
- 네트워크 프로필: 연결이 프로필을 쓰고 그 프로필에 이 핸들러가 켜져 있으면 칸을 끄고 프로필 이름을 보인다. 이때 연결의 핸들러 설정은 건드리지 않는다.
  프로필 고르기와 편집은 아래 "네트워크 프로필"(2026-11-08).

### SSH (`SshTunnelPanel`)

- 칸: SSH host + Port(22), User name(새 터널은 OS 사용자 이름), Authentication(Password / Public key / Agent, `SSHConstants.AuthType` 순서),
  Private key(파일 + Browse…, 공개 키일 때), Password 또는 Passphrase, Remember password(새 터널은 켬), Agent socket(Agent이고 Windows가 아닐 때).
- 고급: Implementation(SSHJ 기본, `SSHSessionControllerRegistry`), Keep-alive interval(ms), Connect timeout(ms, 기본 10000), Local host/port, Remote host/port,
  Bypass host key verification, Share this tunnel with other connections.
- 읽기·쓰기: 대상 호스트는 `SSHUtils.loadHostConfigurations`/`saveHostConfigurations`. 공개 키는 데스크톱 SWT처럼 키 파일 경로(`KeyFile`)로 저장한다.
  고급 값의 저장 규칙(0 이하는 지움, 기본 시간 초과는 저장하지 않음)은 `SSHTunnelDefaultConfiguratorUI.saveSettings`와 같다.
- 점프 서버: 아래 "SSH 점프 서버"(2026-11-08). 그 전에는 읽은 점프 서버를 그대로 다시 저장하고 개수만 안내했다.
- Test Tunnel: 폼 값으로 만든 핸들러 설정(변수 풀기, DB 없음)으로 모델의 `SSHTunnelImpl`을 진행 대화상자에서 열었다 닫고 SSH 클라이언트·서버 버전을 보인다
  (`testTunnelConnection`과 같음). 저장하지 않는 비밀번호도 시험에는 쓴다.

### SSH 터널의 로컬 주소 (모델 수정)

SSH 시험 직후 Windows 방화벽이 앱(`chromite-swing.exe`)의 네트워크 허용 여부를 묻는 창(`PickerHost.exe FirewallNotificationDialogServer`)을 띄웠다.
방화벽은 앱이 루프백이 아닌 주소에서 들으려 할 때 묻는다. 원인은 모델 코드 두 곳이다(SWT 제품도 같다).

- **빈 포트 찾기**: `SSHTunnelImpl.loadPortForwardConfiguration`이 SSH 서버에 연결하기 **전에** `SSHUtils.findFreePort` → `IOUtils.findFreePort`
  (`deps/dbeaver-common`의 `org.jkiss.utils.IOUtils`, 191-207행)를 부르는데, 이 함수는 `new ServerSocket(port)`로 시험한다. 이 생성자는 모든 인터페이스(0.0.0.0)에서 듣는다.
  그래서 SSH 서버가 없어 연결이 거부되어도 잠깐 0.0.0.0에서 듣고 방화벽 창이 뜬다.
- **빈 로컬 주소**: 로컬 주소(`localHost`) 설정이 비어 있으면 빈 문자열이 포워더로 간다. SSHJ(`SSHJSession.LocalPortListener`)는 `InetAddress.getByName("")` = 루프백으로 듣지만,
  JSch는 빈 주소를 0.0.0.0으로 바꾼다(`com.jcraft.jsch.PortWatcher.normalize`, jsch 2.28.7 바이트코드에서 확인: `""`·`"*"` → `"0.0.0.0"`).
  즉 구현을 JSch로 고른 터널은 다른 컴퓨터에서도 접속할 수 있는 포트를 열었다. 설정 화면의 설명("비우면 127.0.0.1")과도 달랐다.

고친 것(`com.seizia.chromite.net.ssh`, upstream 파일에 Chromite 수정 표시):

- `SSHTunnelImpl.loadPortForwardConfiguration`: 비어 있는 로컬 주소를 `DBConstants.HOST_LOCALHOST_IP`(127.0.0.1)로 바꾼다. 점프 서버 포워드가 이미 쓰는 값과 같다(`AbstractSessionController`).
- `SSHUtils.findFreePort(localHost)`: 포워더가 들을 주소에서만 `ServerSocket(port, 0, address)`로 시험한다. `IOUtils`(`deps/`)는 고치지 않았다(`deps/`는 수정하지 않는 사본).
- 확인: 같은 방식으로 연 소켓(`new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))`)을 `netstat -ano`로 보면 `TCP 127.0.0.1:54187 … LISTENING`이다.
  고친 빌드로 앱을 다시 열었을 때 그 프로세스의 LISTENING 줄은 없었다(터널을 열지 않은 상태). 0.0.0.0 쪽 재현은 같은 방화벽 창을 또 띄우므로 하지 않았다
  (`ServerSocket(int)`이 와일드카드 주소에서 듣는 것은 Java API 동작).
- 이미 떠 있는 방화벽 창은 사용자가 정할 일이라(허용·취소 모두 방화벽 규칙을 바꿈) 건드리지 않았다.

### SSH 점프 서버 (2026-11-08, `SshJumpServersDialog`)

점프 서버는 대상 SSH 호스트 앞에 차례로 거치는 SSH 호스트다. 모델은 [점프 서버…, 대상 호스트] 순서의 `SSHHostConfiguration` 배열로 저장한다
(`SSHUtils.saveHostConfigurations`, SWT `SSHTunnelDefaultConfiguratorUI`와 같은 값).

- SSH 탭의 **Jump servers** 줄: 없음 / "N개, 첫 서버: 사용자@호스트:포트"와 **Edit…** 단추.
- 대화상자: 목록(거치는 순서, 첫 줄이 먼저), Add… / Edit… / Remove / Move Up / Move Down, OK / Cancel(Cancel은 아무것도 바꾸지 않음).
- 서버 하나: 호스트, 포트, 사용자, 인증(Password / Public key / Agent), 키 파일, 비밀번호 또는 키 암호, Remember password. 대상 호스트 칸과 같은 규칙이고
  비밀번호는 핸들러 설정과 함께 레지스트리가 보안 저장소에 둔다. 서버 제품이 저장한 키 내용(`KeyData`)은 키 파일을 고르지 않으면 그대로 둔다.
- Remember password(2026-12-19, 결함 450)는 대상 호스트의 것과 같다: 끄면 그 점프 서버의 비밀번호(키 암호)를 저장하지 않고, 연결할 때 거치는 순서대로
  묻는다("SSH 터널 비밀번호를 물을 때"). 표시는 점프 서버마다 `jumpServerN.save-password`로 저장한다(`SSHUtils.saveHostConfigurations`).
  이 표시가 없는 예전 설정은 저장된 것으로 읽는다: 전에는 점프 서버 비밀번호를 늘 저장했기 때문이다(upstream TODO). 그래서 확인란을 꺼도 비밀번호가
  저장되었고, 다시 열면 확인란이 켜져 있었다.
- Test Tunnel은 폼의 점프 서버까지 넣은 설정으로 시험한다(`saveSettings`를 그대로 쓴다).
- 저장(2026-12-19, 결함 454): `SSHUtils.saveHostConfigurations`는 점프 서버 속성(`jumpServer.count`, `jumpServerN.*`, 보안 속성인 비밀번호·키 내용
  포함)을 모두 지우고 지금 목록만 다시 쓴다. 전에는 개수만 줄이고 남은 서버만 덮어써서, 뺀 점프 서버의 호스트·사용자·"비밀번호 저장" 표시가 설정 파일에,
  저장된 비밀번호가 보안 저장소에 남았다(읽을 때는 개수까지만 읽어 쓰이지는 않음). 점프 서버가 더는 쓰지 않는 인증의 값(예: 키 파일로 바꾼 뒤의 키 내용)도
  남았다. 그렇게 저장된 설정은 다음에 SSH 탭을 저장할 때 정리된다. 연결의 SSH 탭과 네트워크 프로필(전역·프로젝트)의 SSH 탭이 같은 저장을 쓴다.
- 확인(2026-12-19, 결함 454, 시험용 로컬 SSH 서버 셋(점프 서버 둘, 대상), 터널 뒤 PostgreSQL. 저장 뒤 설정 파일과 보안 저장소를 다시 읽어 키 이름과 값이
  있는지만 봄):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 연결, 점프 서버 둘 중 2를 Remove, 저장 | 개수 1, `jumpServer1.*`(설정 파일)와 `jumpServer1.password`(보안 저장소) 남음 | `jumpServer0.*`만, 보안 저장소도 `jumpServer0.password`만. 점프 서버 1을 거쳐 연결됨 |
| 같은 연결, 남은 하나도 Remove, 저장 | 개수 0, 두 서버의 속성과 비밀번호 모두 남음 | `jumpServer.count` = 0만, 보안 저장소에 점프 서버 키 없음. 바로 연결됨 |
| 고치기 전에 저장된 그 연결(남은 값 있음), SSH 탭을 바꾸지 않고 저장 | — | 남은 속성과 비밀번호가 지워짐, 연결됨 |
| 1은 비밀번호 저장 끔, 2는 켬. 1을 Remove(JSch) | — | 2가 `jumpServer0`이 되고 표시(켬)와 비밀번호가 따라감, 1의 값은 없음. 묻지 않고 연결됨 |
| 프로젝트 네트워크 프로필, 2를 Remove | `jumpServer1.*`와 그 비밀번호 남음 | `jumpServer0`만. 고치기 전에 저장된 프로필도 바꾸지 않고 저장하면 정리됨 |
| 전역 네트워크 프로필, 2를 Remove / 모두 Remove | 프로필 비밀에 `jumpServer1.password` 남음 | 프로필 비밀과 `network-profiles.json`에 지금 목록의 키만 |

### SSH 호스트 키 확인 (2026-11-08, 후속 29 a)

"호스트 키 확인 건너뛰기"를 끈 연결이 처음 보는 호스트 키를 묻지 않고 받아들였다(후속 확인 작업에서 `127.0.0.1:52222`의 서버가 질문 없이 연결됨).

- **근본 원인 1(모델 `net.ssh.sshj` `KnownHostsVerifier.verify`):** 호스트 이름이 `localhost`나 `127.0.0.1`이면 known_hosts를 보지 않고 `true`를 돌려주었다.
  upstream이 넣은 예외로, 점프 서버 뒤의 서버가 앞 서버가 연 로컬 포워드(`127.0.0.1:임의 포트`)로 열리기 때문으로 보인다. 그래서
  ① 이 PC나 Docker가 `127.0.0.1`로 내놓은 SSH 서버는 키를 묻지도, 바뀐 키를 거절하지도 않았고 ② **점프 서버 뒤의 모든 서버**가 키 확인 없이 연결됐다.
  `findExistingAlgorithms`는 `localhost`를 실제 호스트로 바꾸려 했으나, 실제 호스트 설정 자리에도 포워드 주소가 들어 있어 바뀌는 것이 없었다.
- **근본 원인 2(모델 `net.ssh` `AbstractSessionController.JumpSession.connect`):** 점프 서버 뒤의 서버를 포워드 주소만 가진 `SSHHostConfiguration`으로 열어
  서버의 이름이 사라졌다. JSch는 호스트 키 별칭을 `destination.hostname()`(=`127.0.0.1`)으로 두어, 점프 서버 뒤의 서버가 모두 `127.0.0.1` 한 이름으로 확인됐다
  (두 번째 서버부터는 "키가 바뀜"으로 거절).
- **고친 것:**
  - `SSHHostConfiguration`에 키 이름(`hostKeyHostname`, `hostKeyPort`)을 더했다. 직접 연결은 소켓 주소와 같고(4개 인자 생성자), 점프 서버 뒤의 서버는
    `forwardedTo(로컬 주소, 포트)`로 소켓만 포워드로 가고 키 이름은 원래 서버의 이름·포트를 가진다(OpenSSH ProxyJump와 같음).
  - `KnownHostsVerifier`: localhost 예외를 지우고 늘 키 이름으로 known_hosts를 찾는다(`verify`, `findExistingAlgorithms`). 처음 보는 키는 질문
    (`confirmAction`, 경고, 기본 단추 "아니요"), 바뀐 키는 경고만 보이고 거절(upstream과 같음).
  - 질문과 경고의 지문을 MD5(`SecurityUtils.getFingerprint`) 대신 OpenSSH 기본(`ssh-keygen -l`)과 같은 `SHA256:…`으로 보인다(`getFingerprint`).
    서버 관리자가 알려 주는 지문과 바로 비교할 수 있게 하려는 것이다. JSch 질문은 JSch가 이미 SHA-256으로 보인다.
  - `JSCHSessionController`: 호스트 키 별칭을 키 이름으로(known_hosts 이름은 아래 결함 450).
  - SSHJ 질문 문구의 한국어(`SSHJUIMessages_ko.properties`)를 더했다(전에는 한국어 화면에서도 영어).
- **같은 원인의 다른 경로:** 터널 열기(연결), Test Tunnel 단추, 점프 서버는 모두 `AbstractSessionController.acquireSession` → 구현의 `createNewSession`을 지나
  이 수정이 모두에 걸린다. 공유 터널은 처음 열 때 확인한다. 건너뛰기를 켠 연결과 headless 앱은 그대로 확인하지 않는다(`PromiscuousVerifier`, 사용자가 고른 것).
- **known_hosts:** 저장은 SWT와 같은 파일(`SSHUtils.getKnownSshHostsFileOrDefault`, 기본 `~/.ssh/known_hosts`, 환경 설정 `org.eclipse.jsch.core/SSH2HOME`).
  SSHJ는 그 뒤에 `~/.ssh/known_hosts`·`known_hosts2`를 읽기만 하는 검사기로 더 본다(키 이름 아닌 소켓 주소로 찾으므로 점프 서버 뒤의 서버에는 맞는 줄이 없다).
- **known_hosts 이름(2026-12-19, 결함 450):** JSch와 SSHJ 모두 OpenSSH와 같은 이름으로 찾고 적는다: 포트가 22가 아니면 `[호스트]:포트`, 22면 호스트만.
  SSHJ는 키 이름과 포트를 받아 스스로 이렇게 만든다(`OpenSSHKnownHosts.verify`, 새 키도 그 이름으로 적음). JSch는 별칭이 없을 때만 포트를 붙이고
  별칭이 있으면 별칭을 그대로 찾고 적으므로, `JSCHSessionController`가 별칭을 이 이름으로 만든다(`getKnownHostsName`).
  전에는 JSch 별칭이 upstream처럼 호스트 이름뿐이라, 22가 아닌 포트의 서버는 OpenSSH·SSHJ가 적은 `[127.0.0.1]:22440` 줄과 맞지 않았다:
  처음 보는 키로 다시 묻고 "아니요"면 "reject HostKey: 127.0.0.1"로 끝났으며, "예"면 포트 없는 `127.0.0.1` 줄을 적었다(같은 호스트의
  다른 포트 서버도 그 한 줄로 확인되어, 키가 다르면 "키가 바뀜"으로 거절). 그때 JSch가 적은 포트 없는 줄은 이제 22가 아닌 포트에 맞지 않아,
  그 서버를 한 번 다시 묻는다(OpenSSH 이름으로 다시 적음).
- 확인(2026-12-19, 결함 450, 시험용 로컬 SSH 서버: `127.0.0.1`의 22가 아닌 포트 셋(점프 서버 둘, 대상), `127.0.0.2:22` 하나, 터널 뒤 PostgreSQL):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| known_hosts에 `[127.0.0.1]:포트` 줄, JSch 직접 연결 | "127.0.0.1" 처음 보는 키 질문. 아니요면 "reject HostKey: 127.0.0.1", 예면 `127.0.0.1` 줄을 더 적음 | 묻지 않고 연결 |
| 같은 known_hosts, JSch 점프 서버 거침 | 점프 서버에서 같은 질문, 아니요면 "reject HostKey: 127.0.0.1" | 묻지 않고 연결 |
| 같은 known_hosts, SSHJ 직접 연결 | 묻지 않고 연결 | 같음 |
| `127.0.0.2` 줄, JSch로 22번 포트 | 묻지 않고 연결 | 같음 |
| 빈 known_hosts, JSch 직접 연결, 예 | — | "[127.0.0.1]:22450" 질문, `[127.0.0.1]:22450` 줄을 적음. 다음 연결과 SSHJ 연결은 묻지 않음 |
| 빈 known_hosts, SSHJ 직접 연결, 예 | — | 같은 이름으로 묻고 적음. 다음 JSch 연결은 묻지 않음 |
| 빈 known_hosts, JSch 점프 서버 거침, 예 | — | 점프 서버 `[127.0.0.1]:22451`, 대상 `[127.0.0.1]:22450` 차례로 묻고 둘 다 적음 |
| 빈 known_hosts, JSch로 22번 포트, 예 | — | "127.0.0.2"로 묻고 `127.0.0.2` 줄을 적음 |

### Proxy (`SocksProxyPanel`)

- Proxy host, Port(1080), User name, Password, Remember password(끄면 비밀번호 칸이 꺼짐). 키는 `SocksConstants.PROP_HOST`/`PROP_PORT`, 사용자·비밀번호는 핸들러의 것.
- 모델의 프록시 구현은 SOCKS4/5만 지원한다(`SocksProxyImpl`). HTTP 프록시는 모델에 구현이 없어 고를 수 없다.

### SSL (`SslHandlerPanel`)

| 핸들러 | 칸 | 속성 |
|---|---|---|
| PostgreSQL `postgre_ssl` | CA certificate, Client certificate, Client private key(파일 + Browse…), SSL mode(Driver default/disable/allow/prefer/require/verify-ca/verify-full), SSL factory | `ssl.ca.cert`, `ssl.client.cert`, `ssl.client.key`, `ssl.method=CERTIFICATES`, `sslMode`, `sslFactory` |
| MySQL/MariaDB `mysql_ssl` | 위 세 파일, Cipher suites, Require SSL, Verify server certificate(기본 켬), Allow public key retrieval | 위 세 키, `ssl.cipher.suites`, `ssl.require`, `ssl.verify.server`, `ssl.public.key.retrieve` |
| SQL Server `mssql_ssl` | Keystore(파일), Keystore password, Certificate host name | `ssl.keystore`, 핸들러 비밀번호(저장 켬), `ssl.method=KEYSTORE`, `sslKeyStoreHostname` |
| ClickHouse `clickhouse-ssl` (2026-11-08) | CA certificate, Client certificate, Client private key(파일 + Browse…), SSL mode(STRICT / NONE) | `ssl.ca.cert`, `ssl.client.cert`, `ssl.client.key`, `ssl.method=CERTIFICATES`, `ssl.mode` |
| Databend `databend-ssl`, TiDB Lake `tidblake-ssl` (2026-11-08) | 칸 없음, 안내 한 줄 | 핸들러가 켜져 있으면 모델이 `sslmode=enable`을 넣는다(`DatabendDataSource`·`TiDBLakeDataSource`의 `initSSL`) |

- 방법 속성(`ssl.method`)이 없는 예전 설정은 SWT처럼 예전 키(`rootCert` 등, `sslKeyStore`)에서 읽는다. 저장은 새 키로 한다.
- MySQL·MariaDB: Verify server certificate가 켜져 있고 CA certificate가 없으면 연결 전에 "서버 인증서 확인이 켜져 있지만 CA 인증서가 없습니다.
  SSL 탭에서 CA 인증서를 지정하거나 "서버 인증서 확인"을 끄십시오."로 멈춘다(`MySQLDataSource.initSSL`, `MySQLMessages.ssl_verify_without_ca`,
  2026-11-12 앱 변경 #81). 전에는 모델이 빈 신뢰 저장소를 드라이버에 넘겨 MariaDB가 "the trustAnchors parameter must be non-empty"로 실패했다
  (MariaDB 11에서 확인. MySQL 8.4는 시험 앱에 드라이버 파일이 없어 확인하지 못했지만 같은 빈 저장소를 `trustCertificateKeyStoreUrl`로 넘긴다).
  확인을 끄면 MariaDB SSL 목록이 읽힌다.
- ClickHouse: 모델은 공식 드라이버(`com_clickhouse`)일 때 경로와 모드를 드라이버의 `Properties`에 그대로 넣는다. `Properties`는 `null`을 받지 않으므로
  SWT처럼 모드는 늘 저장하고 경로는 빈 문자열도 저장한다.
- TiDB Lake: SWT 화면(`TiDBLakeSSLConfigurator`)에는 클라이언트 인증서·키 칸이 있었지만 모델이 읽지 않는다(`TiDBLakeDataSource`는 `sslmode=enable`만 넣음). 효과 없는 칸이라 옮기지 않았다.
- PostgreSQL "Use proxy server (e.g. stunnel)"(`sslProxyServer`): SWT도 칸을 숨겼다(`PostgreSSLConfigurator.ENABLE_PROXY = false`). 켜져 있으면 모델이
  SSL 설정을 하나도 넘기지 않는다(`PostgreDataSource.getInternalConnectionProperties` → 빈 `initProxySSL`). 그래서 새로 켜는 칸은 두지 않고, 저장된 값이 켜져 있을 때만
  확인란을 보여 끌 수 있게 했다(보이지 않는 값이 SSL 탭 전체를 무시하게 두지 않으려고). 끄면 속성을 지운다. 값이 없던 연결은 그대로 없다.
- 데스크톱 경로만 옮겼다. 분산 제품용 `.value` 비밀 속성(인증서 내용 자체)은 쓰지 않는다(SWT도 데스크톱에서는 경로를 일반 속성에 둔다).
- PostgreSQL SSL factory: SWT는 드라이버 jar에서 `SSLSocketFactory` 구현을 찾아 콤보에 넣지만 여기서는 클래스 이름을 직접 입력한다.
- 서버 인증서 검증은 JDBC 드라이버가 한다. 모델(`SSLHandlerTrustStoreImpl`)은 인증서·키스토어 설정을 읽어 데이터 소스가 드라이버 속성으로 넘기게 할 뿐,
  SSL 컨텍스트나 소켓 팩토리를 만들지 않는다. upstream에서 온, 모든 인증서를 받아들이는 신뢰 관리자(`CertificateGenHelper.NON_VALIDATING_TRUST_MANAGERS`)와
  그것을 쓰던 팩토리 메서드는 부르는 곳이 없어 지웠다(2026-12-12). 저장된 `ssl.forceTls12` 값은 읽는 곳이 없어 무시된다.

## 3. DB별 주 양식 칸 (`ConnectionDriverFields`)

범용 양식은 그대로 두고 정해진 자리(Server name 앞, Database 칸 옆, 주소 묶음 끝, 인증 묶음 끝)에 칸을 더한다.

### SQL Server (Microsoft 드라이버, `SQLServerUtils.isDriverSqlServer`)

- **Encrypt**: Optional / Mandatory / Strict (TDS 8.0) → 드라이버 속성 `encrypt` = 지움 / `true` / `strict`. SQL Server 모델은 이 속성이 비어 있으면 `false`로,
  SSL 탭이 켜져 있으면 `true`로 연결한다([SQLServerDataSource.java:235-253](../../plugins/com.seizia.chromite.ext.mssql/src/com/seizia/chromite/ext/mssql/model/SQLServerDataSource.java)).
  SWT 화면에는 없고 Driver Properties 표에서만 고치던 값이다. 표보다 뒤에 저장하므로 둘 다 고치면 주 양식 값이 이긴다.
- **Trust server certificate**: 공급자 속성 `sslTrustServerCertificate`(SWT `SQLServerConnectionPage`와 같음). Provider Properties 표에서는 뺐다.
- **명명된 인스턴스**: Server name에 `호스트\인스턴스`를 쓰면 따로 처리하지 않아도 된다. 공급자가 기본 포트(1433)를 URL에 넣지 않으므로
  ([SQLServerDataSourceProvider.java:70-74](../../plugins/com.seizia.chromite.ext.mssql/src/com/seizia/chromite/ext/mssql/SQLServerDataSourceProvider.java)) 포트를 적지 않으면
  `serverName=호스트\인스턴스`가 되어 드라이버가 인스턴스 이름으로 찾아간다. 실제 명명된 인스턴스 연결은 시험 환경에 없어 확인하지 못했다.

### Oracle (`OracleDataSourceProvider`)

- **Connection type**: Basic / TNS → 공급자 속성 `@dbeaver-connection-type@`(= `BASIC`/`TNS`). Additional Connection Parameters에서 JDBC URL로 연결하면 `CUSTOM`으로 저장한다
  (SWT의 Custom 탭 = URL 직접 입력, 설정 종류 URL). URL은 공급자의 `getConnectionURL`이 이 속성으로 만든다.
- **Basic**: 범용 Server name·Database에 SID / Service name 콤보(공급자 속성 `@dbeaver-sid-service@`, 없으면 Service name. 모델도 SID가 아니면 서비스 이름 URL을 만든다). Provider Properties 표의 "Service type" 줄은 뺐다.
- **TNS**: Server name·Database 줄을 숨기고 Network alias(DB 이름에 저장)와 TNS names folder(공급자 속성 `@dbeaver-tns-path@`, tnsnames.ora가 있는 폴더)를 보인다.
  폴더를 비우면 기본 Oracle 홈, 그다음 `TNS_ADMIN` 환경 변수의 tnsnames.ora를 읽는다(`OCIUtils.readTnsNames`, SWT `getAvailableServiceNames`에서 클라이언트 홈 선택을 뺀 것).
- Oracle 클라이언트(OCI) 홈 선택은 SWT에서도 상용 기능에서만 보이는 칸이라 옮기지 않았다.

### Oracle 세션 설정 (2026-11-08)

SWT `OracleConnectionExtraPage`의 "Session settings" 묶음(D-db-specific O5)을 Options의 **Session Settings / 세션 설정** 탭(Connection Properties 다음)으로 옮겼다.

| 칸 | 공급자 속성(SWT와 같음) | 연결 때 모델이 실행 |
|---|---|---|
| Language / 언어 (콤보, `OracleLanguage` 목록, 입력 가능) | `@chromite-session-language@` | `ALTER SESSION SET NLS_LANGUAGE = '…'` |
| Territory / 지역 (콤보, `OracleTerritory` 목록, 입력 가능) | `@chromite-session-territory@` | `NLS_TERRITORY` |
| Date format / 날짜 형식 | `@chromite-session-nls-date-format@` | `NLS_DATE_FORMAT` |
| Timestamp format / 타임스탬프 형식 | `session-nls-timestamp-format` | `NLS_TIMESTAMP_FORMAT` |
| Length semantics / 길이 의미 (콤보 BYTE/CHAR, 입력 가능) | `session-nls-length-format` | `NLS_LENGTH_SEMANTICS` |
| Currency symbol / 통화 기호 | `session-nls-currency-format` | `NLS_CURRENCY` |

- 적용은 모델 그대로다(`OracleDataSource.initializeContextState`, 모든 실행 문맥). 기본값(콤보 첫 항목 "Default/기본값")이나 빈 칸이면 속성을 지운다(SWT `saveSettings`와 같음).
- 이 속성들은 `plugin.xml`의 `<provider-properties>`에 선언되지 않아 Provider Properties 표에 나오지 않았다. 그래서 전에는 이전된 연결에 저장된 값이 보이지 않은 채 적용됐다.
  표에 선언하지 않고 탭으로 둔 이유: SWT처럼 언어·지역 목록 콤보가 필요하고, 표 선언은 목록(46·76개)을 `plugin.xml`에 다시 적어야 한다.
- 고리: `ConnectionDriverFields#getOptionsPage`(드라이버별 Options 탭, 기본 없음)를 더하고 `ConnectionSettingsPanel`이 Connection Properties 다음에 넣는다.
- 값에 작은따옴표가 있으면 모델이 그대로 `'…'` 안에 넣어 ALTER SESSION이 실패한다(모델 동작, 형식 문자열은 큰따옴표로 글자를 쓴다).
- 확인(2026-11-08, Oracle Free 23ai): 지역 KOREA, 날짜 형식 `YYYY-MM-DD HH24:MI:SS`, 통화 KRW로 저장 → 다시 연결 →
  `SELECT TO_CHAR(SYSDATE), TO_CHAR(SYSTIMESTAMP), TO_CHAR(1234.5, 'L9999.99'), NLS_TERRITORY`가 `07-NOV-26 | 07-NOV-26 03.49.35… PM +00:00 | $1234.50 | AMERICA`에서
  `2026-11-07 15:50:10 | 26/11/07 15:50:10.658957 +00:00 | KRW1234.50 | KOREA`로 바뀜. 다시 열면 저장한 값이 보이고, 기본값으로 되돌려 저장하면
  `data-sources.json`에서 세 속성이 지워짐. 영어·한국어, 라이트·다크.

### BigQuery, Snowflake, SAP HANA, Firebird Embedded, Mimer SQL (2026-11-08)

| DB | 칸 | 저장 위치 | 근거 |
|---|---|---|---|
| BigQuery | Project(Server name 앞, 필수) | DB 이름. 모델이 드라이버 속성 `ProjectId`로 넘김(`BQDataSource.getInternalConnectionProperties`) | 예시 URL `jdbc:bigquery://{host}:{port}`에 `{database}`가 없어 범용 양식으로는 넣을 수 없었다. SWT `BQConnectionPage` |
| Snowflake | Warehouse, Schema | 서버 이름, 내부 공급자 속성 `@…-schema@`(SWT와 같음) | 아래 |
| SAP HANA | Edition, Instance number, Tenant database, 포트 안내 | 공급자 속성 `edition`·`instanceNumber`, 드라이버 속성 `databaseName`, 연결 포트 | 아래 |
| Firebird Embedded(`jaybird_embedded`만) | Native library folder(폴더 Browse…) | 공급자 속성 `nativeLibraryPath`(비우면 지움). 공급자가 연결 전에 `jna.library.path`에 더함 | SWT `FireBirdEmbeddedConnectionPage` |
| Mimer SQL | Protocol(TCP/IP / Local (shared memory)), Program, Program password | 공급자 속성 `protocol`(tcp 기본은 없는 키에 넣지 않음), 드라이버 속성 `program`, 인증 속성 `programPwd`(보안 저장소) | SWT `MimerConnectionSettingsPage` |

- **Snowflake**: 모델은 창고를 서버 이름 → 공급자 속성 `warehouse` 순서로, 스키마를 `@…-schema@` → `schema` 순서로 읽는다(`SnowflakeUtils.getWarehouse`,
  `SnowflakeDataSourceProvider.getConnectionURL`). 예전 Swing 표에는 뒤의 두 키(`warehouse`, `schema`)만 선언되어 있어, SWT가 쓴 값(서버 이름, `@…-schema@`)은 보이지 않은 채 이겼다.
  그래서 두 표 줄을 빼고 모델이 실제로 쓰는 값을 칸에 보인다. 저장은 값이 모델이 쓰는 값과 다를 때만 SWT 자리에 쓰고 대체 키를 지운다
  (바뀌지 않은 연결은 그대로, 고친 값은 대체 키에 가려지지 않음). SWT의 "Test Connection 뒤 DB·창고·스키마 목록 채우기"는 옮기지 않았다.
- **SAP HANA**: 모델은 `edition`·`instanceNumber`를 읽지 않는다(검색 0건, 예전 표의 Instance Number 줄은 효과가 없었다). SWT처럼 대화상자가 값을 정한다.
  플랫폼 에디션은 인스턴스 번호로 포트 3NN15(단일 DB)·3NN13(시스템·테넌트 DB), Express는 인스턴스 90·포트 39015(다른 포트를 적었으면 그대로),
  Cloud는 443이다. 이때 Server name에 적은 포트 대신 그 포트를 쓰고, 칸 아래에 "포트 N에 연결합니다"를 보인다. 테넌트 DB는 드라이버 속성 `databaseName`(대소문자 무관하게 하나만 남김).
  인스턴스 번호가 0–99가 아니거나 테넌트 DB가 비면 Test·Connect가 꺼진다(SWT `isComplete`). 공급자 속성이 모두 칸으로 옮겨져 Provider Properties 탭은 없다.
- 공급자 클래스를 내보내지 않는 HANA·Firebird는 `plugin.xml`의 공급자 ID(`hana`, `jaybird`)와 드라이버 ID(`jaybird_embedded`)로 고른다.
- Spanner는 예시 URL에 자리 표시가 없어 Swing에서 JDBC URL로만 연결한다(키 파일은 인증 칸, 위 1절). SWT의 Project·Instance·Database 칸은 옮기지 않았다.

### 데이터베이스 목록에서 고르기 (2026-11-11, 앱 변경 39)

사용자 요청(기업 환경): "서버를 등록할 때 sql server의 database를 입력하는 항목이 있다. 사용자가 입력하지 않고, 연결되면 데이터베이스 목록을 나타내 선택할 수 있게 한다".
SSMS "연결 속성 &gt; 데이터베이스에 연결: &lt;서버 찾아보기&gt;"와 같은 동작이다.

- **대상**: 드라이버가 SQL Server(`SQLServerUtils.isDriverSqlServer`), PostgreSQL 공급자, MySQL 공급자(MariaDB 포함)인 연결의 Database 칸
  (`ServerDatabaseNames.isSupported`, 모델 번들 `com.seizia.chromite.model.admin`). 같은 공급자를 쓰는 변형(Redshift, YugabyteDB, TiDB 등)도 들어간다.
  Oracle은 이 칸이 서비스 이름(SID)이라 대상이 아니다. JDBC URL로 연결하는 방식이면 칸과 함께 꺼진다.
- **칸**: 편집 가능한 콤보. 편집기는 원래의 글 칸이라 저장·검사·연결 이름 짓기는 그대로 그 글을 쓰고, 직접 입력도 된다. 비워 두면 지금처럼
  로그인의 기본 DB다(SQL Server·MySQL. PostgreSQL은 새 연결에 `postgres`를 채운다). 도구 설명이 이것을 알린다.
- **목록 읽기**: 목록을 펼치면 대화상자의 값으로 Test Connection과 같은 임시 연결(`ConnectionDialog.createTestDataSource`: 새 ID, 임시, 메타데이터 연결 없음,
  폼 전체를 씀)을 만들어 `ConnectionTestJob`으로 연결하고, 그 세션에서 목록을 읽은 뒤 연결을 끊는다. 작업 스레드에서 돌아 대화상자를 막지 않고,
  그동안 칸 안 오른쪽 끝(펼침 화살표 앞, 4 띄움)에 회전하는 도넛 스피너(`SpinnerIcon.createLabel`, 상태 표시줄과 같은 구현, FlatLaf `JTextField.trailingComponent`)를
  보이고 그 도움말이 "데이터베이스 목록을 불러오는 중"이다. 길이를 모르는 짧은 기다림이라 막대가 아니라 도넛이다(사용자 결정, 앱 변경 #60. 상태 표시줄 스피너
  #44와 같은 원칙, 2026-11-12 구현을 `SpinnerIcon` 하나로 합침). 다 읽으면 스피너를 치우고 목록을 펼친다.
  **2026-11-12 바뀜(앱 변경 #71 c):** 전에는 스피너와 문구가 칸 아래 줄에 있었고, 그 줄이 읽는 동안만 생겨 대화상자가 한 줄 커졌다가 줄어 단추가 두 번 움직였다.
  칸 아래 줄은 이제 결과 글(오류, "데이터베이스 없음")만 쓴다. 그 줄이 이미 보일 때(앞의 오류) 다시 읽으면 줄은 그대로 "불러오는 중"으로 바뀌어 크기가 같다.
  확인(SQL Server, 한국어·영어 × 100%·150%, 밝은·어두운): 읽기 전·읽는 중·읽은 뒤 대화상자 크기가 같음(100% 640×487, 150% 640×481).
  - 임시 연결의 DB는 입력한 값이 아니라 드라이버 기본값이다(PostgreSQL `postgres`, SQL Server·MySQL은 비움 = 로그인의 기본 DB). 아직 없거나 잘못 적은 이름이 목록 읽기를 막지 않게 하려는 것이다.
    PostgreSQL에서 DB가 필수여도 목록은 DB 없이 펼칠 수 있다(`ConnectionSettingsPanel.validateSettings(false)`).
  - 네트워크 설정(SSH 터널, 프록시, SSL)도 폼에서 그대로 쓴다(Test Connection과 같은 저장 경로).
  - 저장하지 않은 비밀번호: "암호 저장"을 끄고 암호 칸이 비어 있으면 임시 연결을 "비밀번호 저장 안 함"으로 두어, 연결할 때 모델이 그 자리에서 묻는다
    (`DataSourceDescriptor.askForPassword`, 저장 확인란 없음). 취소하면 아무것도 알리지 않는다. 암호를 입력해 두었으면 묻지 않고 그 값을 쓴다.
  - 실패(로그인 실패, 서버에 닿지 않음, SSH 실패 등)하면 오류를 칸 아래에 빨간 글로 보이고(도구 설명에 전체 문구) 대화상자는 그대로 둔다. 다시 펼치면 다시 시도한다.
    오류 줄의 너비는 대화상자를 넓히지 않는다(긴 문구는 줄임표로 자르고 도구 설명에 둔다).
  - 읽은 목록은 그때의 연결 설정(`DBPConnectionConfiguration.equals`, DB 이름은 고정값이라 빠짐)과 함께 기억한다. 설정이 같으면 다시 펼쳐도
    연결하지 않고, 서버·로그인·암호·네트워크 설정 등이 바뀌었으면 다시 읽는다. 비교하는 설정은 사본이고, 그 사본의 네트워크 핸들러 설정에서
    주인(임시 연결)을 지운다(`ConnectionDatabaseList.listSettings`). 아래 "끝없이 다시 읽던 것".
  - 목록 읽기는 사용자가 목록을 펼칠 때만 시작한다. 다 읽은 뒤 목록을 펼치는 것도 팝업 리스너를 거치지만 읽기를 요청하지 않는다
    (`showingReadList`, `showPopup`은 같은 스레드에서 리스너를 부른다). 그래서 펼침 한 번에 읽기는 많아야 한 번이고(읽는 중에 펼치면 무시),
    끝난 읽기가 다음 읽기를 부를 길이 없다. 비교가 앞으로 다른 이유로 틀려도 고리가 아니라 "펼칠 때마다 한 번 읽음"이 된다.
  - **끝없이 다시 읽던 것(2026-11-12, 앱 변경 #77).** 저장하지 않은 SSH·프록시·SSL 설정(새 연결은 모든 핸들러가 저장 전이다)으로 목록을 펼치면
    목록이 펼쳐지지 않고 서버에 계속 로그인했다(프록시로 20초에 53번, SSH로 15초에 33번, SSL로 15초에 40번, SQL Server 로그인 기록). 계정 잠금이나
    침입 탐지에 걸릴 수 있는 결함이었다. 원인: 임시 연결은 펼칠 때마다 새로 만들고(`ConnectionDialog.createTestDataSource`), 저장 전 핸들러 설정은
    그 임시 연결을 주인으로 새로 만든다(`ConnectionNetworkPage.saveSettings`의 `new DBWHandlerConfiguration(descriptor, target)`).
    `DBWHandlerConfiguration.equals`는 주인을 비교하고 `DataSourceDescriptor`는 `equals`가 없어(같은 객체만 같음) 두 임시 연결의 설정은 늘 달랐다.
    그래서 목록은 늘 "바뀜"이었고, 다 읽은 뒤 목록을 펼치는 `showPopup`이 리스너를 거쳐 다시 읽기를 시작했다. 저장한 핸들러는 주인이 저장된 연결
    하나라 같았다(저장한 연결은 한 번 읽음). 고친 곳: 목록의 비교(위 두 항목). 모델의 `DBWHandlerConfiguration.equals`는 저장할 때의 변경 감지
    (`DataSourceDescriptor.equalSettings`)와 upstream 코드가 쓰므로 바꾸지 않았다. 같은 원인의 다른 경로: Test Connection·Test Tunnel은 한 번
    연결하고 비교가 없다. 비밀번호 질문은 읽기마다 한 번이라 고리일 때 질문이 되풀이됐을 것이다(고친 뒤 한 번).
- **목록 내용**(`ServerDatabaseNames.read`): 로그인이 연결할 수 있는 DB만 둔다. 들어갈 수 없는 DB를 고르면 저장한 연결이 실패하기 때문이다.

| DB | 읽는 방법 |
|---|---|
| SQL Server | `sys.databases`에서 `state = 0`(ONLINE)이고 `HAS_DBACCESS(name) = 1`(보안 화면의 DB 목록과 같은 조건) |
| PostgreSQL | `pg_database`에서 `datallowconn`이고 `has_database_privilege(datname, 'CONNECT')`. pgjdbc의 `getCatalogs`는 권한을 보지 않는다. 변형이 이 질의를 받지 못하면 자동 커밋 연결에서는 `getCatalogs`로 읽는다 |
| MySQL·MariaDB | JDBC `DatabaseMetaData.getCatalogs`(서버가 로그인이 볼 수 있는 DB만 돌려줌, `SHOW DATABASES`와 같음) |

- 트랜잭션: 임시 연결은 목록을 읽는 데만 쓰고 바로 끊는다. 사용자의 세션을 닫거나 바꾸지 않는다.

## 셸 명령 (2026-11-08, `ConnectionShellCommandsPage`)

Options의 **Shell Commands** 탭. SWT `ConnectionPageShellCommands`와 같은 값(`DBPConnectionConfiguration.setEvent`, `DBRShellCommand`)이다.

| 칸 | 값 |
|---|---|
| 이벤트 목록과 확인란 | 연결 전·후, 끊기 전·후(`DBPConnectionEventType`). 확인란이 그 이벤트의 명령을 켠다. 쓰는 이벤트가 있으면 탭에 확인 표시 |
| Command | 명령(여러 줄). 도구 설명에 쓸 수 있는 변수(`${host}` 등, `DBPConnectionConfiguration.INTERNAL_CONNECT_VARIABLES`) |
| Working folder | 작업 폴더(폴더 고르기) |
| Wait until the process ends / Time limit (ms) | 끝날 때까지 기다리기, 시간 제한(-1 = 제한 없음) |
| Stop the process on disconnect | 연결을 끊을 때 아직 실행 중인 프로세스를 끝냄 |
| Pause after it starts (ms) | 시작 뒤 멈춤 |
| Clear | 그 이벤트의 명령을 지움 |

- **승인(#99)은 그대로다**: 여기서 입력하거나 고친 명령도 실행할 때 승인 대화상자([shell-command-approval.md](shell-command-approval.md))를 거친다.
  SWT는 이 화면에서 새로 입력한 명령을 승인 기록에 바로 넣었지만 Chromite는 넣지 않는다. 승인은 실행 시점 한 곳에서만 받는다(Run Once / Always Allow / Cancel).
  변수의 값은 명령을 인수로 나눈 뒤에 들어가고, 승인은 그 값에도 묶인다(같은 문서 "변수").
- SWT의 "프로세스 패널 보이기"는 Swing에 프로세스 보기가 없어 칸이 없다(저장된 값은 그대로 둔다).
- 바뀌지 않은 이벤트는 다시 쓰지 않아, 고치지 않은 연결을 Save해도 "바뀜"이 되지 않는다.

## 네트워크 프로필 (2026-11-08, `NetworkProfilesDialog`)

네트워크 프로필은 여러 연결이 함께 쓰는 SSH 터널·프록시 설정 묶음이다. SWT `PrefPageNetworkProfiles`(전역·프로젝트 페이지)와 같은 모델 동작이다.

- **편집**: Tools > Network Profiles…, 또는 연결 대화상자 Connection Properties의 Network profile 옆 **Manage…**.
  - 범위: Global(작업 공간 전체, `network-profiles.json`, `GlobalNetworkProfileManager`) / Project(현재 프로젝트의 연결 설정 파일). 프로젝트 연결은 두 범위의 프로필을 모두 쓸 수 있다.
  - 목록과 Add… / Copy… / Remove, 오른쪽에 드라이버와 관계없는 핸들러 탭(SSH, Proxy, "Use …" 확인란 + SSH·프록시 탭과 같은 칸). SWT도 `hasObjectTypes`가 없는 핸들러만 보였다.
  - 이름은 범위 안에서 겹치면 안 된다. 연결이 쓰는 프로필은 지우지 않고 쓰는 연결을 알린다(SWT `canDeleteProfile`). 지우기 확인은 Remove / Cancel(Cancel이 기본).
  - OK에서 저장한다: 지운 프로필을 빼고, 바꾼 프로필을 넣고(`addOrUpdateProfile`) 관리자가 저장한다(`saveSettings`). 프로젝트가 보안 저장소를 쓰면 SWT처럼 프로필 비밀번호를
    프로젝트 비밀 저장소에 쓴다(`persistSecrets`). 프로젝트 관리자는 연결 설정 파일을 비동기로(100 ms 뒤) 저장한다.
  - 전역 프로필의 사용자 이름, 비밀번호, 보안 속성(점프 서버 비밀번호 등)은 작업 공간 보안 저장소의 프로필 비밀에 있고, `GlobalNetworkProfileManager`가
    프로필을 읽을 때 함께 읽는다(2026-12-19, 결함 455). 프로젝트 프로필과 연결이 읽을 때 저장된 자격 증명을 함께 읽는 것과 같다. 그래서 다시 시작한
    뒤에도 대화상자가 저장된 값을 보이고, OK는 보이는 상태를 그대로 쓴다: 바꾸지 않은 값은 남고, 비운 비밀번호는 지워지고, Remember password를 끈 처리기의
    비밀번호는 쓰지 않는다(아래 "전역 프로필의 비밀번호"). 전에는 연결할 때만 읽어
    (`DataSourceDescriptor.resolvePropertiesFromProfile`), 다시 시작한 뒤 OK를 누르면 메모리의 빈 상태가 저장되어 모든 전역 프로필의 사용자 이름과
    SSH·프록시·점프 서버 비밀번호가 지워졌다(프로필 비밀에 처리기 항목이 남지 않음). 비밀을 읽지 못한 프로필(보안 저장소 오류, 로그에 남음)은 저장할 때
    그 비밀을 쓰지 않는다. 프로젝트 자격 증명의 "읽지 못함"([credential-storage.md](credential-storage.md))과 같은 이유다.
  - 확인(2026-12-19, 결함 455, 시험용 작업 공간과 보안 저장소, 저장된 키는 있는지만 봄): 전역 SOCKS·SSH 프로필(Remember password 켬·끔, SSH 하나는 점프
    서버 하나)을 만들고 다시 시작해 OK. 고치기 전: 칸의 사용자 이름·비밀번호가 비고, OK 뒤 네 프로필 비밀 모두 처리기 항목 0개, 그 뒤 연결이 점프 서버
    비밀번호를 물음. 고친 뒤: 칸이 저장된 대로 보이고 OK 뒤 키가 그대로, 다시 시작해 시험용 로컬 SSH 서버 둘(점프 서버, 대상)을 거쳐 묻지 않고 연결됨.
    비운 프록시 비밀번호와 Remember password를 끈 SSH 비밀번호는 저장에서 빠지고(점프 서버 비밀번호와 사용자 이름은 남음), 다시 시작해 OK해도 그대로.
- **고르기**: Connection Properties의 **Network profile**(None / 프로필, 전역 프로필은 "(global)"). 고르면 핸들러 탭을 그 프로필로 다시 읽어, 프로필이 켜는 핸들러는
  칸을 끄고 "Configured by the network profile '…'"을 보인다. 저장은 `setConfigProfile`이고, 고른 프로필이 그대로면 다시 쓰지 않는다.
  네트워크 핸들러 탭이 없는 드라이버(내장 DB 등)에는 이 줄이 없다.
- **프로필이 없을 때**: 연결이 쓰는 프로필이 없거나 그 파일을 읽지 못했으면 연결은 열리지 않고, 오류가 프로필 이름과 어느 쪽인지를 알린다. 연결 전 셸
  명령을 포함해 아무것도 실행하거나 보내기 전에 끝난다. 프로필의 터널, 프록시, SSL 없이 로그인을 보내지 않기 위해서다. 연결을 여는 모든 길(열기, 연결 테스트,
  예약 작업과 예약 쿼리, Agent)이 `DataSourceDescriptor.connect`를 지난다.
  - 연결 자신의 처리기에 프로필의 사본이 있어도 열지 않는다. 사본은 프로필을 고른 때의 것이고 그 뒤에 바뀐 것이 없다.
  - 연결 설정은 프로필 자리에 그 이름과 "(없음)" 또는 "(읽을 수 없음)"을 보이고, 다른 것을 고르지 않는 한 이름을 그대로 저장한다. 프로필 없이 쓰려면 None을 고른다.
  - 다른 PC로 옮기는 연결 파일은 연결이 쓰는 프로필을 함께 담는다([connection-transfer.md](connection-transfer.md) "네트워크 프로필"). 파일에 없으면 같은 이름의 프로필을 만들거나 연결 설정에서 바꿔야 열린다.
  - 네트워크 탭이 없는 드라이버(SQLite 등)의 연결 설정은 연결에 프로필 이름이 있을 때만 프로필 줄을 보인다. 가져온 연결에 없는 프로필의 이름이 있으면 거기서 None을 고른다.
  - 26.5.1까지는 프로필을 빼고 연결했고, 연결 설정을 저장하면 프로필 이름도 지워졌다.
- **전역 프로필의 비밀번호**: 작업 공간 보안 저장소의 프로필 비밀(`global/network-profile/<이름>`)에 처리기마다 사용자 이름, 비밀번호, 보안 속성을 둔다
  (`DBWNetworkProfile.persistSecrets` → `DBWHandlerConfiguration.saveToMap`). 처리기 자신의 비밀번호는 설정 파일의 자격 증명(`SecureCredentials`)처럼
  Remember password가 켜졌을 때만 넣는다(2026-12-19, 결함 454). 전에는 꺼도 넣어서, 프록시 탭에서 Remember password를 끄면 비밀번호 칸은 꺼지지만 그 값이
  전역 프로필 비밀에 그대로 저장되었다(프로젝트 프로필과 연결은 저장하지 않음). SSH 점프 서버 비밀번호는 보안 속성이고 서버마다의 표시를 따른다("SSH 점프 서버").

## SSH 터널 목록 (2026-12-16, 앱 변경 428, `SshTunnelsDialog`)

SWT의 "SSH tunnel explorer" 보기(`SSHTunnelView`, 탐색기와 도구 감사 C-53)를 Tools > **SSH Tunnels…** 대화상자로 옮겼다. 사용자 결정 D7에 따라 도구 창이 아니라
모달 대화상자다(가끔 여는 점검 화면이고, 도킹 배치에 창을 늘리지 않는다). 메뉴 항목은 늘 켜져 있다.

- **목록**: SSH 구현(SSHJ, JSch)마다 세션 관리자가 가진 공유 세션 한 줄씩. 열은 서버(점프 서버 뒤의 서버도 서버의 이름), 사용자, 점프 서버(점프 서버의 포워드로 닿는
  세션이면 그 포워드를 연 세션의 서버), 로컬 포워딩(`로컬 주소:포트 → 원격 주소:포트`, 점프용 포워드 포함), 연결(연결되지 않은 것은 "(not connected)").
  SWT의 세 열(Destination, Used By, Port Forwards)과 같은 내용이다. 인증 방식, 비밀번호, 키 파일은 SWT처럼 보이지 않는다. 잘린 칸은 툴팁으로 전부 보인다.
- **새로 고침**: SWT처럼 1초마다 다시 읽고 Refresh 단추도 있다. 모델 상태만 읽으므로 SSH 왕복이 없고, 세션 잠금도 잡지 않는다(터널을 여는 동안 세션이
  잠금을 오래 잡을 수 있다. 아래 "남긴 것"). 보이는 내용(행마다 세션과 다섯 칸의 글)이 같으면 표를 건드리지 않는다. 매초 표를 다시 채우면 선택과
  키보드 위치가 흔들리고 화면 낭독기가 표를 다시 읽을 수 있기 때문이다. 바뀌면 바뀐 행만 알리고(고침·더함·뺌), 세션 순서가 바뀌는 등 그 밖에는 표 전체를
  알린 뒤 같은 세션을 다시 고른다. 목록이 비면 목록 자리에 "No open SSH tunnels"를 적고 접근성 설명에도 넣는다.
- **터널 닫기**(SWT에는 없음): 고른 터널을 쓰는 연결을 다시 읽어 판단한다.
  - 연결하거나 끊는 중인 연결이 있으면 닫지 않고 알린다.
  - 연결된 연결이 있으면 터널을 바로 닫지 않는다. 그 연결의 DB 세션이 터널로 흐르므로 터널을 닫으면 세션이 끊기고 열린 트랜잭션은 서버가 롤백한다. 그래서 서버와
    끊을 연결 목록을 한 번 묻고(경고, Cancel이 기본) 그 연결들을 앱의 연결 끊기 흐름으로 끊는다(`ConnectionCommands.disconnect`). 열린 트랜잭션은 그 흐름이
    한 질문으로 커밋 / 롤백 / 취소를 묻고, 취소하면 아무 연결도 끊지 않는다. 마지막 연결이 세션을 놓으면 관리자가 세션을 닫는다.
  - 연결된 연결 없이 남은 세션(아래)은 확인 뒤 관리자가 바로 닫는다(`SSHSessionController.closeSession`). 확인 창이 열린 사이 그 세션을 쓰는 연결이
    연결되었거나 다시 연결하기(또는 끊기) 시작했으면 모델이 거절하고, 대화상자는 "닫지 못했다"는 오류 창에 그 이유를 보인다.
  - 결과 표의 저장하지 않은 편집은 창에 남는다(연결 끊기와 같음).
- **남는 세션**: 연결이 점프 서버 뒤의 서버에 닿지 못하는 등 터널을 여는 도중 실패하면, 앞서 연 공유 세션이 놓이지 않고 남는다(upstream `SSHTunnelImpl.initTunnel`의
  주석이 알고 있는 동작). 목록에는 "(not connected)" 연결로 보이고, 터널 닫기로 닫는다.
- **모델 추가**(`net.ssh`): 공유 세션 클래스가 모델 안에 숨어 있어 UI가 세션의 서버와 포워드를 읽을 길이 없고, 연결된 연결 없이 남은 세션을 닫을 길도 없었다
  (연결마다 세는 놓기뿐). 그래서 `SSHSessionController`에 `getSessionDestination`, `getSessionPortForwards`, `closeSession`을 더했다. 포워드 목록은 잠금 없이
  읽도록 세션이 사본을 둔다.
### 확인 (2026-12-16, `chromite/port-ssh-tunnel-list`)

빌드 `-Pproduct-chromite-swing` BUILD SUCCESS(Tests run: 263, Failures 0). 결과물을 일회용 작업 공간으로 띄우고, 같은 PC의 사용자 권한 일회용 SSH 서버
(공개 키 인증만, 루프백으로만 포워딩 허용, 시험 뒤 멈추고 키를 지움)를 거쳐 시험 PostgreSQL에 연결했다. 터널을 거치지 않는 관찰용 연결로 서버 쪽 상태를 봤다.
영어·한국어 화면 모두.

| 확인 | 결과 |
|---|---|
| Tools 메뉴(Network Profiles 아래), 늘 켜짐, 모달, Esc로 닫힘 | 통과 |
| 터널 0개: 목록 자리에 "No open SSH tunnels"/"열린 SSH 터널이 없습니다", 접근성 설명도 같음, 터널 닫기 꺼짐 | 통과 |
| 터널 1개, 두 연결이 한 터널을 나눠 씀(한 줄, 포워드 둘, 연결 둘), 점프 서버(점프 세션 줄과, 점프 서버 열이 찬 대상 세션 줄) | 통과 |
| 대화상자를 연 채 다른 곳에서 연결을 끊음 → 1초 안에 연결·포워드가 빠짐, 새로 고침도 같음 | 통과 |
| 점프 서버 뒤 서버에 닿지 못한 연결이 남긴 세션 → "(not connected)"로 보이고, 확인 뒤 닫힘(관리자 목록에서도 빠짐) | 통과 |
| 연결된 유휴 연결(점프)의 터널 닫기 → 끊을 연결을 묻고(Cancel 기본) 연결 끊기 흐름으로 끊음, 점프 세션까지 닫힘 | 통과 |
| 쿼리 창에 열린 트랜잭션(수동 커밋)이 있는 터널 닫기 → 확인 뒤 트랜잭션 질문. 취소: 두 연결 모두 연결된 채, 서버에서 그 세션이 `idle in transaction`, 관찰 연결에 행이 보이지 않음. 커밋: 관찰 연결에 행이 보이고 터널이 닫힘. 롤백(한국어): 행이 늘지 않고 열린 트랜잭션이 서버에서 사라짐 | 통과 |
| 닫은 뒤 다시 연결 → 새 포워드로 터널이 다시 열리고 쿼리가 됨 | 통과 |

검토 반영 뒤 같은 방식으로 다시 확인했다(영어, 화면이 바뀐 곳이 없어 한국어 화면은 다시 찍지 않음).

| 확인 | 결과 |
|---|---|
| 바뀐 것이 없는 목록(빈 목록 4초, 터널 하나 5초, 방향키로 옮긴 뒤 5초, 새로 고침 단추): 표 모델·선택 이벤트 0, 표 접근성 이벤트 0, 선택·키보드 위치(lead·anchor) 그대로 | 통과 |
| 다른 곳에서 터널이 더해짐(점프 연결): 행 더함 이벤트 하나, 고른 세션이 그대로 골라짐. 다른 곳에서 연결이 더해지거나 끊김: 그 행의 고침 이벤트만 | 통과 |
| 확인 창이 열린 사이 그 세션을 쓰는 연결이 연결 중이 됨(시험 도구가 연결의 연결 중 상태를 켬): 모델이 거절하고 "닫지 못했다" 오류 창에 이유, 세션은 남음. 모델을 바로 불러도 같은 거절 | 통과 |
| 남은 세션 닫기, 열린 트랜잭션이 있는 터널 닫기(취소·커밋, 서버 쪽 `idle in transaction`과 관찰 연결의 행 수), 다시 연결 | 통과 |
- 확인하지 못한 것: JSch 구현(시험은 기본 SSHJ), 비밀번호·에이전트 인증, 실제 원격 SSH 서버, 결과 표에 저장하지 않은 편집이 있을 때, macOS.
- 시험 중 찾은 것: SSHJ 터널의 로컬 포트를 이미 쓰는 포트로 정하면 연결이 끝나지 않았다. 아래 "SSH 터널을 열다 실패할 때"에서 고쳤다.

## SSH 터널을 열다 실패할 때 (2026-12-16, 결함 435)

터널을 여는 일은 [점프 서버…, 대상 서버] 차례로 세션을 잡고(`SSHTunnelImpl.initTunnel` → `AbstractSessionController.acquireSession`) 마지막
세션에 로컬 포워드를 연다. 중간에 실패해도 연결은 바로 실패로 끝나고, 그때까지 연 것은 모두 돌려준다.

- **로컬 포워드를 열지 못함(SSHJ, `SSHJSession.LocalPortListener`).** 로컬 주소는 부르는 스레드에서 바인드한다. 포트를 이미 쓰거나 주소가 이 PC에
  없으면 그 오류(`BindException` 등)가 "Error setting up port forwarding on 주소:포트"의 원인으로 연결 오류 창에 바로 나온다.
  전에는(upstream) 듣는 스레드가 바인드하고, 부르는 쪽은 성공에서만 풀리는 래치를 기다렸다. 바인드가 실패하면 연결이 끝나지 않았고, 기다리는 스레드가
  공유 세션의 잠금(`ShareableSession.setupPortForward`, `DirectSession.connect`)을 쥔 채라 같은 SSH 세션을 쓰는 다른 연결과 연결 끊기도 멈췄다.
  바인드 뒤에는 듣는 스레드가 `listen()`을 시작할 때까지만 기다린다(sshj `LocalPortForwarder.close`가 그 스레드를 쓰므로). 스레드가 먼저 끝나면 기다리지
  않고 실패한다. JSch는 `setPortForwardingL`이 바로 실패하므로 기다림이 없었다.
- **연 것을 돌려줌(`AbstractSessionController`).** 직접 세션은 포워드를 열지 못하면 잡은 세션(공유 세션의 사용 수)을 놓는다. 점프 세션은 실패하면 앞 서버에
  연 포워드와 뒤 서버 세션을 닫는다. 앞 서버 세션은 부른 쪽이 놓는다: `SSHTunnelImpl.initTunnel`이 실패한 서버 앞의 세션을 놓고(점프 세션을 놓으면
  그 앞 서버도 놓이므로 사슬 전체), 다시 확인(invalidate) 중의 실패는 전처럼 `closeTunnel`이 놓는다. 그래서 다른 연결이 함께 쓰는 점프 서버 세션은
  사용 수만 줄고 닫히지 않는다. 연결 실패 뒤 `DataSourceDescriptor`의 `closeTunnelHandler`는 터널 세션이 없어 아무것도 놓지 못하므로, 놓는 일은
  `net.ssh`에 둔다(레지스트리는 고치지 않음). 취소(연결 스레드 인터럽트) 뒤에도 놓는 동안은 인터럽트를 잠시 거둔다.
- **SSHJ 클라이언트.** 연결(호스트 키 거절 포함)이나 로그인이 실패하면 클라이언트를 닫는다(`SSHJSessionController.createNewSession`). 전에는 소켓과
  읽기 스레드가 남았다. 세션을 닫을 때(`SSHJSession.disconnect`) 남은 포워드의 로컬 포트도 닫는다. sshj 클라이언트는 포워더를 모르므로
  "클라이언트가 닫는다"는 upstream 주석과 달리 듣는 포트가 남았다(터널 목록의 "닫기"도 이 길을 쓴다).
- **응답하지 않는 서버(SSHJ, 2026-12-17, 결함 439).** 서버 인사말(SSH 버전 줄)은 SSH 연결 시간 제한(`sshConnectTimeout`, 기본 10초)을 소켓 읽기
  시간 제한으로 걸고 읽는다. 그 안에 오지 않으면 "SSH server 주소:포트 did not answer within N ms"로 실패한다. 전에는 읽기 시간 제한이 0이라
  TCP 연결만 받고 아무것도 보내지 않는 서버에서 연결이 끝나지 않았다. 시간 제한은 연결 뒤에도 소켓에 남지만, sshj의 읽기 스레드는 읽기 시간 제한이
  나면 다시 읽으므로(sshj 0.40 `Reader.run`) 쉬고 있는 터널은 끊기지 않는다. 키 교환과 로그인은 전처럼 sshj 자신의 응답 시간 제한을 쓴다.
- **취소(SSHJ).** 연결 취소는 연결 스레드를 인터럽트하지만(`ConnectJob.canceling`) 막힌 소켓 읽기는 인터럽트로 풀리지 않는다. 그래서 연결과 로그인
  동안 모니터의 취소를 지켜보는 스레드가 소켓을 닫는다(`SSHJSessionController.startCancelWatcher`, 소켓은 `CancelableSocketFactory`가 쥔다).
  취소 뒤 소켓이 만들어져도 바로 닫힌다.
- **빈 비밀번호(SSHJ, 2026-12-17, 결함 440).** 비밀번호 인증은 비밀번호가 비어 있어도 서버에 보낸다. 서버가 거절하면 "SSH password authentication
  failed"로 바로 실패한다(빈 비밀번호를 받는 서버면 연결된다). 전에는 비어 있으면 로그인을 건너뛰어, 인증되지 않은 세션으로 포워드를 열다가
  드라이버 시간 초과까지 멈췄다.
- **JSch.** 서버 인사말과 키 교환은 같은 연결 시간 제한을 소켓 읽기 시간 제한으로 쓰고(JSch `Session.connect`), 비밀번호가 없으면 로그인을 취소하여
  바로 실패한다("Auth cancel").
- **취소(JSch, 2026-12-19, 결함 446).** SSHJ와 같은 방법이다: 연결 동안 모니터의 취소를 지켜보는 스레드가 소켓을 닫는다
  (`JSCHSessionController.startCancelWatcher`). 소켓은 JSch 소켓 팩터리(`CancelableSocketFactory`)가 만들어 쥐고, JSch가 팩터리 없이 하던 것처럼
  연결 시간 제한으로 TCP 연결을 연다. 전에는 막힌 읽기가 인터럽트를 보지 않아 응답하지 않는 서버에서 취소가 연결 시간 제한까지 기다렸다.
  점프 서버 뒤 서버의 세션도 같은 길로 연다.
- 확인(2026-12-17, SSHJ, 시험용 로컬 SSH 서버와 TCP 연결만 받고 아무것도 보내지 않는 로컬 리스너, 터널 뒤 PostgreSQL):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 응답 없는 서버, 연결 시간 제한 5초 | 끝나지 않음(인사말 읽기에서 멈춤) | 5.0초 뒤 "SSH server 주소:포트 did not answer within 5000 ms"로 실패, 리스너 쪽 연결 닫힘 |
| 응답 없는 서버(기본 10초)에서 약 4초 뒤 Cancel | 끝나지 않음 | 0.5초 안에 끝남, 오류 창 없음, 리스너 쪽 연결 닫힘 |
| 비밀번호 질문에 빈 값 | 로그인 시도 없이 드라이버 시간 초과까지 멈춤 | 서버가 빈 비밀번호를 거절, 1.4초에 "SSH password authentication failed" |
| 정상 터널, 연결 시간 제한 3초, 12초 쉰 뒤 질의 | — | 연결, 쉰 뒤에도 질의 됨 |

  실패와 취소 뒤 남은 SSH 세션과 sshj 스레드는 없었다.
- 확인(2026-12-19, JSch, 같은 리스너): 응답 없는 서버(기본 10초)에서 약 3초 뒤 Cancel하면 고치기 전에는 시간 제한까지
  약 7초 더 기다렸고(리스너 쪽 연결이 10초에 닫힘), 고친 뒤에는 0.5초 안에 끝났다(리스너 쪽 연결도 그때 닫힘). 취소하지 않으면 전처럼 시간 제한(5초로
  둔 연결은 5.0초)에 "Read timed out"으로 실패한다. JSch로 점프 서버 둘을 거친 터널과, 한 SSH 세션을 함께 쓰는 두 연결의 연결·질의·동시 연결 끊기도
  확인했다(남은 SSH 세션과 스레드 없음).
- **포워드 닫기 잠금(2026-12-19, 결함 440).** 공유 세션의 포워드 닫기(`ShareableSession.removePortForward`)도 열기(`setupPortForward`)처럼
  세션 잠금 안에서 한다. 전에는 잠금 없이 포워드 목록(`HashMap`)과 사용 수를 바꿔, 같은 세션을 쓰는 연결이 함께 열고 닫으면 어긋날 수 있었다.
  잠금 순서는 열기와 같다(연결의 세션 → 공유 세션 → 구현 세션).
- 실패한 연결에는 DB 세션이 없으므로 커밋·롤백할 것이 없다. 다른 연결의 세션은 닫지 않는다.

## SSH 터널 비밀번호를 물을 때 (2026-12-16, 결함 436)

연결할 때 SSH 터널의 비밀번호(키 파일이면 암호 문구)가 없으면 묻는다(`DataSourceDescriptor.initTunnelHandler` → `askForPassword`).

- **물을지는 터널 처리기가 정한다(`SSHTunnelImpl.getRequiredCredentials`).** "Save password"가 켜져 있고 값이 저장되어 있으면 묻지 않는다.
  켜져 있어도 저장된 값이 비면 저장하지 않은 것처럼 묻는다. 전에는 연결이 "Save password"만 보고 처리기에 묻지 않았고, SSHJ는 비밀번호가 없으면
  비밀번호 로그인을 시도하지도 않아(`SSHJSessionController.authenticate`) 연결이 드라이버 시간 초과(PostgreSQL 20초 "Connection attempt timed out")로
  끝났다. 암호화하지 않은 키 파일과 에이전트는 전처럼 묻지 않는다.
- **네트워크 프로필의 SSH 터널.** 연결이 프로필을 쓰고 프로필에 SSH가 켜져 있으면, 연결할 때 프로필 처리기의 사본이 연결 자신의 처리기 자리를
  차지한다(`resolvePropertiesFromProfile`). 이 처리기를 물을 때는 "Save password"를 내놓지 않고, 입력한 값은 그 연결 한 번에만 쓴다. 프로필의
  비밀번호를 저장하려면 Network Profiles에서 프로필에 저장한다(그 프로필을 쓰는 모든 연결이 쓴다). 연결마다 따로 저장하지는 않는다.
  전에는 저장을 고르면 프로필 처리기 사본(호스트, 포트, 사용자, 저장 표시)이 연결 자신의 SSH 설정을 덮어써 파일에 저장되었고, 다음 연결은 다시
  프로필 처리기를 써서 또 물었다. 연결 자신의 SSH 설정은 이제 질문에 답해도 바뀌지 않는다.
- **점프 서버도 묻는다(2026-12-19, 결함 440).** 점프 서버마다, 거치는 순서대로 묻고 마지막에 대상 서버를 묻는다
  (`DataSourceDescriptor.askForJumpServerPasswords`). 물을지는 대상 서버처럼 터널 처리기가 정한다: 점프 서버의 설정(`jumpServerN.` 접두어로 저장된 값,
  `SSHUtils.saveHostConfigurations`)을 처리기 자신의 서버 자리에 넣어 `getRequiredCredentials`에 묻는다. 점프 서버마다 Remember password 표시
  (`jumpServerN.save-password`, 없으면 저장됨)를 그 자리의 "Save password"로 쓰므로(2026-12-19, 결함 450), 대상 서버와 같이 저장하지 않은
  비밀번호·암호 문구와 저장했지만 빈 값을 묻고, 에이전트와 암호화하지 않은 키 파일은 묻지 않는다. 질문에서 저장을 고르지 않으면 그 연결 한 번에만 쓴다.
  전에는 대상 서버만 보아(`getRequiredCredentials`의 TODO) 빈 점프 서버 비밀번호로 연결하다 SSHJ는 "SSH password authentication failed"로 실패했고,
  JSch는 로그인 중에 저장하지 않는 따로 된 질문을 띄웠다. 저장을 고르면 그 점프 서버의 비밀번호와 Remember password 표시를 연결 자신의 SSH 설정에
  저장한다(네트워크 프로필이면 저장을 내놓지 않음). 하나를 Cancel하면 연결이 끝난다.
- **질문이 묻는 서버를 보인다.** SSH 질문 창에 "사용자@호스트:포트"가 나온다(변수를 푼 값). 점프 서버가 있으면 어느 서버의 비밀번호인지 알 수 있다.
- **포트는 정수로 읽는다(2026-12-19, 결함 456).** 설정 파일을 읽는 JSON 읽기(Gson 기본)는 숫자를 모두 Double로 돌려준다. 그래서 앱을 다시 띄운 뒤
  핸들러 속성의 포트·점프 서버 수·시간이 `22650.0`처럼 읽혀, 문자열로 읽는 곳(`getStringProperty`)인 이 질문에 `사용자@127.0.0.1:22650.0`이 나왔고
  (연결 자신의 SSH, 점프 서버, 전역·프로젝트 네트워크 프로필 모두), 다음에 연결 목록을 저장하면 `data-sources.json`에 `"port": 22650.0`으로 적혔다.
  핸들러 설정은 연결·프로젝트 프로필·전역 프로필 모두 `DataSourceParser.parseNetworkHandlerConfig`로 읽으므로, 여기서 소수 없는 숫자를
  Integer(범위를 넘으면 Long)로 바꾼다. 대화상자가 저장하는 형과 같다. 정수로 읽는 곳(`getIntProperty`: 터널 연결, 호스트 키 이름 `[호스트]:포트`,
  SSH 탭과 점프 서버 줄, 네트워크 프로필의 SSH 탭)은 전에도 맞게 보였다. 고치기 전에 `22650.0`으로 저장된 파일도 정수로 읽고, 다음 저장에서 `22650`으로 적는다.
- **저장은 입력한 것만(2026-12-19, 결함 440).** "Save password"를 고르면 입력한 비밀번호와, 사용자가 바꾼 사용자 이름만 저장된 설정에 쓴다.
  전에는 변수를 푼 실행용 사본(`resolvePropertiesFromProfile`이 `${...}`를 푼 것)을 저장해, SSH 설정의 처리기 전체가 사본으로 바뀌었다:
  호스트 `${host}`나 사용자 `${CHR440_SSH_USER}` 같은 변수가 값으로 저장되었다. 데이터베이스 로그인 질문도 같아서, 보이는 그대로 둔 사용자 이름
  (변수를 푼 값)이 `${...}` 대신 저장되었다. 이제 보이는 그대로 둔 사용자 이름은 저장된 값(변수)을 그대로 둔다.
- 확인(시험용 로컬 SSH 서버, 비밀번호 로그인, 터널 뒤 PostgreSQL. 같은 프로필을 쓰는 연결 둘):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 프로필 SSH(비밀번호 저장 안 함)로 연결, 저장을 고름 | 질문에 저장 확인란, 연결됨. 연결 자신의 SSH 설정(다른 포트·사용자)이 프로필 값과 "save-password: true"로 덮어써짐. 다음 연결도 물음 | 질문에 저장 확인란 없음, 연결됨. 연결 자신의 SSH 설정 그대로. 다음 연결도 물음 |
| 같은 프로필의 다른 연결 | 물음, 연결됨, 설정 그대로 | 같음 |
| 자기 SSH, "Save password" 켜짐, 비밀번호 비어 있음 | 묻지 않음. SSH 서버에 비밀번호 시도 없음, 20초 뒤 "Connection attempt timed out" | 물음(저장 확인란 있음). 저장하면 연결되고 다음 연결은 묻지 않고 저장한 값으로 연결 |
| 자기 SSH, 비밀번호 저장 안 함 | 물음(저장 확인란 있음) | 같음 |
| 질문에서 Cancel | 연결 끝남, 남은 SSH 세션 없음 | 같음 |

- 확인(2026-12-19, 결함 440, 시험용 로컬 SSH 서버 셋(점프 서버 둘, 대상), 터널 뒤 PostgreSQL):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 자기 SSH(호스트 `${host}`, 사용자 `${CHR440_SSH_USER}`, 비밀번호 저장 안 함), 질문에서 저장 | 연결됨. 저장된 SSH 설정의 호스트가 `127.0.0.1`, 사용자가 변수의 값으로 바뀜(호스트는 파일에도) | 연결됨. 호스트·사용자는 변수 그대로, 비밀번호와 저장 표시만 저장. 다음 연결은 묻지 않고 연결 |
| 같은 경우, 질문에서 사용자 이름을 바꿈 | — | 바꾼 이름이 저장됨 |
| DB 사용자 `${CHR440_DB_USER}`, 비밀번호 저장 안 함, 질문에서 저장 | 연결됨. 사용자가 변수의 값으로 저장됨 | 연결됨. 사용자는 변수 그대로, 비밀번호만 저장. 다음 연결은 묻지 않음 |
| 점프 서버 1의 저장된 비밀번호가 빔(점프 서버 2, 대상은 저장됨), SSHJ | 묻지 않음. 점프 서버 1에 빈 비밀번호, 0.8초에 "SSH password authentication failed" | 점프 서버 1만 물음(질문에 그 서버의 사용자@호스트:포트). 저장하면 연결되고 다음 연결은 묻지 않음 |
| 같은 경우, JSch | 로그인 중에 따로 된 질문(저장 없음) | 연결 전에 같은 질문(저장 확인란 있음), 연결됨 |
| 점프 서버 둘과 대상 모두 비밀번호 없음, 저장 안 함 | — | 점프 서버 1, 점프 서버 2, 대상 차례로 물음, 연결됨, 아무것도 저장 안 됨 |
| 첫 질문에서 Cancel | — | 연결 끝남, 남은 SSH 세션 없음 |
| 네트워크 프로필의 SSH(점프 서버 비밀번호 없음) | — | 점프 서버, 대상 차례로 물음(둘 다 저장 확인란 없음), 연결됨. 연결 자신의 SSH 설정 그대로 |

  한국어 화면에서도 같은 질문("SSH 터널 암호 지정", 서버 줄, "암호 저장")을 확인했다.

- 확인(2026-12-19, 결함 450, 점프 서버의 Remember password. 같은 시험 서버, 앱을 다시 띄워 저장된 설정을 읽음):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 점프 서버 대화상자에서 Remember password를 끄고 OK, 저장 | 비밀번호가 저장됨. 다시 열면 확인란이 켜져 있고 비밀번호가 채워짐. 연결은 묻지 않음 | 비밀번호 저장 안 됨(`jumpServer0.save-password: false`). 다시 열면 확인란이 꺼져 있고 칸이 빔 |
| 그 연결에 연결, 질문에서 저장 안 함 | — | 점프 서버 1만 물음(그 서버의 사용자@호스트:포트), 연결됨, 저장 안 됨. 다음 연결도 물음, Cancel이면 연결 끝남 |
| 같은 연결, 질문에서 저장 | — | 연결됨. 비밀번호와 표시(true)가 저장되고 다음 연결은 묻지 않음 |
| 점프 서버 1은 저장 안 함, 점프 서버 2와 대상은 저장(JSch) | — | 점프 서버 1만 물음, 연결됨. 앱을 다시 띄워도 점프 서버 1은 비밀번호 없음·표시 false, 다시 물음 |
| 고치기 전 빌드가 저장한 설정(표시 없음, 점프 서버 비밀번호 저장됨), JSch·SSHJ | — | 저장된 것으로 읽음: 대화상자 확인란 켜짐, 묻지 않고 연결 |

- 확인(2026-12-19, 결함 456, 시험용 로컬 SSH 서버 둘(점프 서버, 대상), 터널 뒤 PostgreSQL, 비밀번호는 저장하지 않음. 앱을 다시 띄워 저장된 설정을 읽음):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 저장한 세션 안에서 연결(점프 서버 + 대상, JSch) | `…@127.0.0.1:22651`, `…@127.0.0.1:22650` | 같음 |
| 다시 띄운 뒤 같은 연결, SSHJ 직접 연결, 전역 프로필(점프 서버 있음), 프로젝트 프로필 | 질문에 `…:22651.0`, `…:22650.0`. 연결과 터널 뒤 질의는 됨 | `…:22651`, `…:22650`. 연결됨 |
| 다시 띄운 뒤 연결을 바꾸지 않고 저장 | `data-sources.json`의 `port`, `jumpServer0.port`, `jumpServer.count`, `sshConnectTimeout`이 `22650.0` 등으로 바뀜 | 정수 그대로 |
| 고치기 전 빌드가 `22650.0`으로 저장한 작업 공간을 고친 빌드로 엶 | — | 질문에 `…:22650`, 다음 저장에서 파일이 `22650`으로 돌아옴 |
| known_hosts 이름(JSch, 빈 known_hosts), SSH 탭의 포트와 점프 서버 줄, 네트워크 프로필의 SSH 탭 | `[127.0.0.1]:22651`·`[127.0.0.1]:22650`, 포트 22650, 점프 서버 줄 `…@127.0.0.1:22651` | 같음 |

## 비밀번호 바꾸기 (2026-11-08)

연결한 사용자의 데이터베이스 비밀번호를 바꾼다(SWT `connection.changeCurrentPassword`, `ChangePasswordDialogHandler`).

- Object Explorer 연결 노드와 Registered Servers 서버의 메뉴 **Change Password…**. 연결되어 있고 연결에 사용자 이름이 있으며 데이터베이스가 `DBAUserPasswordManager`를
  줄 때만 켜진다(SWT `ChangeUserPasswordPropertyTester`). 2026-11-08 현재 SQL Server, PostgreSQL, Oracle, SAP HANA, Exasol, Vertica, YashanDB 모델이 준다.
- 모델의 `DBAuthUtils.promptAndChangePasswordForCurrentUser`를 진행 대화상자에서 실행한다: 새 비밀번호(두 번) 묻기 → 데이터베이스 문장 실행
  (SQL Server `ALTER LOGIN … WITH PASSWORD`) → 연결 설정에 저장할지 묻기.

### 사용자의 세션에서 바꾸는 비밀번호 (2026-12-29, 작업 1309)

데이터베이스별 관리자는 메타데이터 세션에서 문장만 보내고 커밋하지 않는다. 메타데이터 세션은 보통 자동 커밋인 앱의 세션이라 바로 확정된다. 세션을 하나만 쓰는
연결(드라이버의 `singleConnection`, `database.meta.separate.connection`이 `NEVER`인 연결, Microsoft Entra MFA로 연결한 SQL Server)에서는 사용자의 세션이다.
26.5.1까지는 이런 연결이 수동 커밋이면 PostgreSQL과 SQL Server에서 바꾼 비밀번호가 커밋되지 않은 채 남았다. 기록하지 않는 문장이라 트랜잭션이 없다고 보였고, 연결을
끊으면 질문 없이 되돌아갔다. Oracle에서는 열려 있던 사용자의 트랜잭션이 질문 없이 커밋되었다.

`SessionPasswordChange`(model)가 메뉴에서 바꾸는 모든 데이터베이스의 관리자를 감싼다. 관리자는 고치지 않았다.

| 때 | 동작 |
|---|---|
| 새 비밀번호를 묻기 전, 사용자의 트랜잭션이 열려 있음 | 개체를 바꾸기 전과 같은 질문(커밋 / 롤백 / 취소, `ExitTransactionCheck.confirmPasswordChange`). 취소하면 비밀번호를 묻지 않음 |
| 새 비밀번호를 묻는 동안 다른 창이 트랜잭션을 엶 | 보내기 직전에 DB에 다시 물어 거절. 트랜잭션은 그대로 |
| 바꿈 | 수동 커밋이면 바로 커밋. 그 뒤에 저장할지 물음 |
| 바꾸지 못함 | 앱의 트랜잭션을 롤백. 사용자의 것은 들어 있지 않음. 저장을 묻지 않음 |
| 커밋이 실패했거나 문장·커밋의 답이 오지 않음 | 바뀌었는지 알 수 없다고 말함. 저장을 묻지 않음 |

- 마지막 확인부터 커밋까지 연결을 쥔다(`DBCTransactionManager.holdConnection`): 다른 창의 문장은 기다렸다가 새 트랜잭션에서 돈다.
- 앱이 읽기만 한 트랜잭션은 묻지 않는다(`QMTransactionState.isNothingToLose`). 자동 커밋에서 BEGIN으로 연 트랜잭션은 묻는다.
- 앱의 세션이 따로 있는 연결은 전과 같다. 연결하는 중에 서버가 요구하는 변경(MySQL, DB2의 만료된 비밀번호)은 자기 연결에서 하므로 이 길을 지나지 않는다.
- 바꾸지 못한 오류에서 드라이버가 붙인 원인은 뺀다(메시지, SQLState, 오류 번호는 그대로). Oracle 드라이버가 원인에 보낸 문장을 넣어, 26.5.1까지는 실패한 비밀번호
  변경의 새 비밀번호가 디버그 로그에 남았다.
- 답이 오지 않은 것은 드라이버의 오류로 판단한다(`DBExecUtils.isStatementAnswerLost`). 보내기 전에 이미 끊긴 연결도 "알 수 없음"으로 보인다.
- 로그인·역할·권한 화면(`SecurityDialect.execute`)은 자기만의 연결에서 실행하고 스스로 커밋하거나 롤백하므로 이 문제가 없다.

## 4. 일반 설정 (Connection Properties 탭)

- 기존: 연결 종류, 자동 커밋, 기본 DB·스키마, 읽기 전용, keep-alive, 유휴 연결 닫기("Connect 대화상자 (SSMS식)").
- **Description**(2026-11-08, 맨 위): SWT `ConnectionPageGeneral`의 설명과 같은 값(`DataSourceDescriptor.description`, 비우면 없음). Object Explorer 연결 노드의 도구 설명
  (`DBNDataSource.getNodeDescription`)에 보인다. 세션과 관계없는 값이라 연결된 연결에서 설명만 바꾸면 다시 연결을 묻지 않는다(`ConnectionDialog.save`가 비교에서 뺌).
- **연결 종류 콤보**: 항목마다 종류 색 견본을 보인다.
- **Color**: Custom color 확인란 + 색 단추(`JColorChooser`). 켜면 연결 설정 `connectionColor`("r,g,b"), 끄면 지워서 연결 종류의 색을 쓴다(SWT `ConnectionPageGeneral`과 같은 값).
  편집에서 색만 바꾸거나 꺼도 저장한다: 모델의 설정 비교(`DBPConnectionConfiguration.equals`)는 색을 보지 않으므로 `ConnectionDialog.save`가
  색을 따로 비교한다(`ConnectionDialog.equalSettings`, 앱 변경 201). 세션과 관계없는 값이라 연결된 연결에서 색만 바꾸면 다시 연결을 묻지 않는다.
- **연결 색이 보이는 곳**(`ConnectionColors`, SWT `UIUtils.getConnectionColor` 규칙): 쿼리 창 상태 줄(`QueryStatusLine`) 바탕, Registered Servers와 Object Explorer 서버 이름의 알약
  (`ConnectionPill`, 선택·마우스 올림 줄에서도 보임, Production은 1px 테두리. 크기와 규칙은 [swing-registered-servers.md](swing-registered-servers.md) "연결 색 알약").
  연결에 정한 색이 없으면 연결 종류의 라이트/다크 색(Test 214,250,207 / 64,89,66, Production 250,207,207 / 97,61,63)이고, 흰색(Development)은 색 없음이다.
  테마 글자 색이 이 색과 4.5:1이 안 되면(다크 테마의 밝은 연결 지정 색) 그 글자만 대비 색이다(SWT `UIStyles.getContrastColor` 규칙, `ConnectionColors.getTextColor`).
  연결을 편집하면 열린 편집기가 레지스트리 이벤트로 상태 줄을 다시 그린다(`SqlEditorPanel.connectionChanged`).
- **Bootstrap queries**: Edit… (N) 단추 → `BootstrapQueriesDialog`(목록, Add/Edit/Remove, Ignore SQL errors) → `bootstrap.initQueries`, `bootstrap.ignoreErrors`.
  모델이 연결 직후 이 SQL을 실행한다(`AbstractExecutionContext`의 bootstrap 처리). 서버가 거절한 시작 쿼리는 로그와 쿼리 관리자에만 남고 연결은 된다.
  읽기 전용 연결에서는 데이터나 개체를 바꾸는 시작 쿼리를 보내지 않는다: Ignore SQL errors가 꺼져 있으면 연결이 읽기 전용 거절 글과 그 쿼리로 실패하고, 켜져 있으면
  그 쿼리만 빼고 연결마다 한 번 알린다(2026-12-06, 앱 변경 284, [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "시작 쿼리의 읽기 전용 거절").

### 개체 탐색기 보기 (2026-12-15, 앱 변경 399, SWT 감사 B-C2)

연결마다 Object Explorer에 무엇을 보일지 정한다. SWT `ConnectionPageGeneral`의 "Connection view" 콤보와 Customize(`EditConnectionNavigatorSettingsDialog`)를 옮겼다.

- 위치: Connection Properties 탭, 제한 줄 아래 "Object Explorer" / "개체 탐색기" 줄(`ConnectionSettingsPanel.createExplorerViewRow`).
  콤보는 모델의 미리 정한 보기(`DataSourceNavigatorSettings.PRESETS`: Simple / Advanced / Custom, 한국어 간단히 / 고급 / 사용자 지정)이고 옆에 Customize… / 사용자 지정 단추.
  콤보에서 Custom을 고르거나 단추를 누르면 확인란 창이 열리고, 값이 미리 정한 보기와 같으면 콤보가 그 이름을 보인다.
- 값: 연결의 `DataSourceDescriptor.navigatorSettings`(설정 파일의 연결 항목, SWT와 같은 키). 새 연결은 모델 기본값(전역 기본 보기)으로 시작한다.
- 확인란은 Swing 트리가 실제로 따르는 것만 둔다. Swing Object Explorer는 모델 노드의 자식(`DBNNode.getChildren`)을 그대로 그리므로 모델이 읽는 설정은 모두 효과가 있다.

  | 설정 | 읽는 곳(근거) | 화면 |
  |---|---|---|
  | 시스템 개체 보이기 (`showSystemObjects`) | `DBNDatabaseNode`(455행), `DBNModel`(466행), `GenericMetaModel`(653행), CUBRID 사용자 | 둠 |
  | 유틸리티 개체 보이기 (`showUtilityObjects`) | `PostgreDatabase`(1451행), `GenericMetaModel`(657행), Greenplum·GaussDB·Kingbase·Materialize·Redshift 스키마 목록 | 둠 |
  | 테이블과 뷰만 (`showOnlyEntities`) | `DBNDatabaseNode`(456행), `PostgreDataSource`(930행) | 둠 |
  | 폴더 숨기기 (`hideFolders`) | `DBNDatabaseNode`(457행), `PostgreDataSource`(930행) | 둠 |
  | 테이블·뷰 합치기 (`mergeEntities`) | `DBNDatabaseNode`(135·458행), `DBNUtils`(206행), `GenericDataSource`(794행) | 트리 선언에 `supportsEntityMerge`가 있는 공급자(generic과 그것을 물려받는 SQLite 등, CUBRID, Altibase, Mimer)에서만 둠. 스키마가 있는 데이터베이스에서 스키마 단계를 없애고 테이블을 `스키마.이름`으로 한 목록에 보인다(범용 데이터 원본은 새로 읽을 때 구조를 다시 만듦, `GenericDataSource.refreshObject`). SQLite는 스키마가 없어 켜도 트리가 같다 |
  | 스키마 숨기기 (`hideSchemas`) | 읽는 코드 없음(grep 0건) | 두지 않음(SWT도 두지 않음) |
  | 가상 모델 숨기기 (`hideVirtualModel`) | 읽는 코드 없음(grep 0건) | 두지 않음(SWT의 "가상 모델 편집기 보이기"는 Swing에 대응 화면 없음) |

  합치기와 폴더 숨기기는 함께 켤 수 없다(SWT와 같음, 하나를 켜면 다른 하나가 꺼짐). 합치기를 지원하지 않는 공급자에서는 저장된 합치기 값을 바꾸지 않는다.
- 연결되어 있을 때 보기만 바꾸면(`ConnectionDialog.save`의 `navigatorChanged`): 다시 연결을 묻지 않고 그 연결의 트리를 F5처럼 새로 읽는다(`refreshExplorer` →
  `DBNDataSource.refreshNode`). JDBC 데이터 원본은 `DBPRefreshableObject`라 모델이 세션을 닫지 않고 메타데이터만 다시 읽는다. 새로 읽기를 지원하지 않는
  데이터 원본이면 모델의 새로 읽기가 다시 연결이 되므로, 그때는 기존 "다시 연결할까요?" 질문을 거친다(열린 세션을 묻지 않고 닫지 않기 위해, SWT는 바꿀 때마다 다시 연결을 물었다).
  다른 설정도 함께 바꾸면 기존처럼 다시 연결을 묻는다.

### 연결별 제한과 연결 잠금 (2026-11-08)

SWT 감사 B-C13. SWT `ConnectionPageGeneral`의 Security 묶음(읽기 전용, Edit permissions)과 `EditConnectionWizard`의 잠금 비밀번호 확인을 옮겼다.
모델은 이미 모두 있었다: 연결의 제한 목록(`DataSourceDescriptor.setModifyPermissions`, `data-sources.json`의 `security.permission-restrictions`),
판단(`hasModifyPermission`: 읽기 전용이면 데이터·구조 편집을 막고, 연결의 목록이 비어 있으면 연결 유형의 제한), 잠금 비밀번호 해시(`lockPassword`).

- **읽기 전용 연결**: 전부터 있던 확인란(Connection Properties). 바꾸면 다시 연결을 묻는다(JDBC 연결에 읽기 전용을 정하므로).
- **제한**(읽기 전용 아래): 단추 글이 지금 적용되는 쪽과 수를 보인다. "Same as the connection type (N)" / "연결 유형과 같음(N)",
  "This connection only (N)" / "이 연결만(N)". 도구 설명에 적용되는 제한 목록. 누르면 `ConnectionRestrictionsDialog`:
  - "Use the restrictions of the connection type '…'"(연결 유형의 제한을 흐린 확인란으로 보임) 또는 "Set the restrictions of this connection"
    (데이터 편집, 구조 편집, 스크립트 실행, 데이터 가져오기 제한 확인란. 처음 고르면 연결 유형의 제한에서 시작).
    회사 정책이 유형에 건 제한은 두 쪽 모두에서 켜진 채 잠긴다([company-policy.md](company-policy.md)).
  - 모델에서 빈 목록은 "연결 유형을 따름"이라 "이 연결만"에서 아무것도 고르지 않으면 같은 뜻이다. 그때 "With no restriction checked, the connection type's
    restrictions apply." 줄을 보인다. SWT 대화상자는 확인란만 있어 이 차이가 보이지 않았다.
  - 값은 Save에서 저장한다(`ConnectionSettingsPanel.saveConnectionProperties` → `setModifyPermissions`). 명령마다 그때 제한을 읽으므로(쿼리 창 실행
    `SqlExecutionSafety.checkExecutePermission`, 결과 편집, 개체 명령, 가져오기) 제한만 바꾸면 다시 연결을 묻지 않는다(`ConnectionDialog.save`가 비교에서 뺌).
- **데이터 변경 확인**: 연결 유형의 "데이터 변경 확인"(Options &gt; Connection Types, 결과 저장 전 미리 보기 `ResultSetGrid`)은 2026-11-07부터 있다. 모델에 연결 단위 값이 없어
  연결 대화상자에는 두지 않았다.
- **잠긴 연결**: 연결에 `lockPassword`(다른 DBeaver 기반 제품이 쓰는 값, 비밀번호 UTF-8의 MD5 소문자 16진수)가 있으면 Save에서 로그인(사용자 이름·비밀번호) 말고 다른 값이
  바뀌었을 때 "Locked Connection" / "잠긴 연결"이 잠금 비밀번호를 묻는다(SWT `EditConnectionWizard.checkLockPassword`·`isOnlyUserCredentialChanged`와 같은 규칙).
  - 맞으면 저장한다. 틀리면 "Wrong lock password. The changes were not saved." 뒤 대화상자가 바뀐 값을 가진 채 열려 있다. 취소도 저장하지 않는다.
  - 잠금 비밀번호를 정하거나 지우는 화면은 없다. SWT(CE)에도 없었다(값을 읽고 확인만 함). 해시 형식(소금 없는 MD5)이 약해 Chromite에서 새로 만드는 기능으로 넓히지 않았다.
  - 잠금은 연결 대화상자의 저장만 막는다(SWT와 같음). 이름 바꾸기·지우기·폴더 옮기기는 막지 않는다.
- 트랜잭션: 이 기능은 세션을 닫거나 커밋 방식을 바꾸지 않는다. 읽기 전용 등으로 다시 연결할 때는 기존 다시 연결 경로가 열린 트랜잭션을 먼저 묻는다.

## 5. Test Connection

- 임시 연결에 폼 전체(인증 추가 칸, 드라이버별 칸, 핸들러)를 쓰므로 SSH 터널·SSL·프록시를 거쳐 연결해 본다.
- 성공: `Connected (N ms)`, Server, Driver에 더해 쓴 핸들러를 `Network: SSH, SSL`처럼 보인다.
  Server·Driver는 "이름 버전"인데, 버전이 이미 이름으로 시작하면 버전만 쓴다(`ConnectionTestJob.nameWithVersion`, 2026-11-12 앱 변경 #81:
  Oracle은 이름 "Oracle", 버전 "Oracle AI Database 26ai Free Release …"라 "Oracle Oracle AI Database …"로 보였다. Oracle Free 23.26에서 확인).
- 실패: 모델 오류 대화상자(D단계와 같음). 핸들러 칸이 비어 있으면 단추가 꺼지고 대화상자 아래에 이유가 보인다.
- SSH 탭의 Test Tunnel은 DB 없이 터널만 시험한다.

## 6. 공급자 속성 선언 (2026-11-08)

Provider Properties 표는 모델 `plugin.xml`의 `<provider-properties>`에 선언된 키만 보인다. 모델은 읽지만 선언되지 않은 키는 저장된 값이 보이지 않은 채 적용되고
새로 넣을 수 없었다([swt-parity/D-db-specific.md](swt-parity/D-db-specific.md) §6). SWT 전용 화면이 쓰던 키를 선언했다. 이름과 설명은 각 번들의 `OSGI-INF/l10n/bundle*.properties`(영어·한국어).

| 번들 | 드라이버 | 키 | 표 묶음 | 모델이 읽는 곳 |
|---|---|---|---|---|
| `ext.postgresql` | 모두 | `show-database-statistics` | Database list | `PostgreDataSource` 생성자 |
| `ext.postgresql` | 모두 | `@…-use-prepared-statements-db@` | Performance(새 묶음) | `PostgreDataSource.getInternalConnectionProperties`(서버 종류가 prepared statement를 끄는 경우) |
| `ext.mssql` | Azure SQL Server, Babelfish | `show-all-databases-azure` + SQL Server 드라이버의 줄 복사(`copyFrom="microsoft"`: 모든 스키마 표시, 서버 인증서 신뢰) | Advanced | `SQLServerDataSource`의 DB 목록 쿼리(값이 없으면 이 두 드라이버는 현재 DB만) |
| `ext.mssql` | Generic 공급자(Sybase·예전 jTDS) 모두 | `@…-encrypt-password@` | Advanced | `SQLServerGenericDataSource.getInternalConnectionProperties` |
| `ext.oracle` | 모두 | `oracle-meta-optimizer-version`(SWT 목록 콤보), `@…-meta-read-column-comments@`, `oracle.meta-search-in-sequences` | Performance | `OracleDataSource`(메타데이터 최적화를 켰을 때. 비우면 10.2~21c는 10.2.0.5, 23ai 이상은 11.2.0.4: 2026-11-22 앱 변경 #162, [model-fixes.md](model-fixes.md) #30), `OracleSchema` |

- 서버 인증서 신뢰는 주 양식 칸이 맡으므로 Azure·Babelfish 표에서도 빠진다(`ConnectionDriverFields#getHandledProviderProperties`).
- 공급자 속성이 모두 주 양식 칸에 있으면 Provider Properties 탭을 만들지 않는다(HANA).
- CUBRID shard(`shardType`·`shardValue`)는 공급자 속성이 아니라 드라이버 속성이라 지금도 Driver Properties 표에서 고칠 수 있다(SWT의 값 검사는 없음). 선언하지 않았다.

## URL 방식 연결의 주소 (2026-11-11, 앱 변경 #41)

사용자(기업 환경): "등록된 서버에서 가져오기 기능을 사용하여 서버를 등록할 경우 또는 서버를 등록해놓고 일정 시간이 지나면 localhost로 나타나는 현상이 있다"
(SSH·프록시·점프 서버는 쓰지 않음, Chromite에서 내보낸 파일을 다른 PC에서 가져옴).

재현(빈 작업 공간 A·B, B는 다른 `CHROMITE_DATA`와 빈 보안 저장소):

| 단계 | 결과 |
|---|---|
| A에서 내보내기(비밀번호 포함) → B에서 가져오기 직후 | 메모리·`data-sources.json`·Registered Servers 보조 글자 모두 원래 호스트(`127.0.0.1:55491`, `db-remote.corp.example:5432`) |
| B를 다시 시작 | 같음 |
| 연결 | 같음 |
| 유휴 연결 닫기로 끊긴 뒤(30초로 줄여 확인) | 같음 |
| **URL 방식 연결의 Properties를 열고 저장** | 저장된 호스트가 `localhost`로 바뀜, Registered Servers에 `localhost:5432` |

내보내기·가져오기, 다시 시작, 연결, 유휴 끊김은 호스트를 바꾸지 않는다. 호스트를 바꾼 것은 연결 대화상자의 저장이다.

- 원인: URL 방식(Connect with: URL)에서는 주소 칸(서버 이름, 포트, DB)이 꺼져 있고, 연결에 호스트가 없으면 `loadSettings`가 서버 이름 칸에 드라이버의 기본 호스트
  (`localhost`)를, 새 연결이면 이 드라이버로 마지막에 쓴 서버를 채운다. 그런데 `saveSettings`가 URL 방식에서도 `writeAddress`로 이 칸들을 저장해,
  URL이 가리키는 실제 서버 대신 자리 값이 연결의 호스트·포트가 되었다(데이터 문제: 설정 파일의 `host`가 바뀐다). 연결은 URL로 하므로 접속은 되지만
  호스트를 읽는 모든 곳(Registered Servers·Object Explorer 보조 글자, 쿼리 창 상태 줄의 서버, 내보내기 미리 보기, 연결 이름 자동 생성)이 `localhost`를 보였다.
  "일정 시간이 지나면"은 가져온(또는 만든) 뒤 언젠가 Properties에서 저장한 때로 본다. URL 방식 연결은 URL로 만든 연결, 다른 도구에서 가져온 사용자 URL 연결
  (SQL Developer 사용자 URL 등)에서 생긴다.
- 고친 것: URL 방식으로 저장하면 주소를 URL에서 읽는다(`ConnectionSettingsPanel.writeAddressFromUrl`: 드라이버 URL 틀의 `DatabaseURL.Pattern.tryRecognize`로
  호스트·포트·서버·DB·경로). 틀로 읽을 수 없는 URL이면 호스트와 포트를 비워 낡은 주소가 보이지 않게 한다. 호스트 방식은 그대로다.
- 이미 `localhost`로 저장된 URL 방식 연결은 Properties를 열고 한 번 저장하면 URL의 주소로 고쳐진다. 저장 파일을 자동으로 고치지는 않았다(사용자 데이터를 몰래 바꾸지 않음).
- 같은 원인으로 영향을 받던 다른 경우: 새 연결을 URL 방식으로 만들 때(마지막 서버나 `localhost`가 저장됨), 호스트 방식에서 URL 방식으로 바꿔 URL을 고친 뒤
  저장할 때(옛 호스트가 남음). 모두 같은 수정으로 URL의 주소가 저장된다.

### Oracle TNS 연결 (2026-11-16, 앱 변경 #135)

사용자: "이전에 수정했던 연결된 서버가 localhost로 나오는 문제는 오라클 tns사용 시 발생하는 것 같다"

재현(26.1.2 = devel `3da975a6cd` 빌드, 빈 작업 공간, 시험 서버 `127.0.0.1:1521`의 `FREEPDB1`, 임시 `tnsnames.ora`의 별칭 `CHR_TNS`):

| 연결 | 저장된 host / port / database | 등록된 서버·탐색기·상태 줄·내보내기 목록 | 실제 접속(URL) |
|---|---|---|---|
| 새 TNS 연결(이 드라이버를 처음 씀) | `localhost` / `1521` / `CHR_TNS` | `localhost:1521` | tnsnames의 `(DESCRIPTION …(HOST = 127.0.0.1)(PORT = 1521)…)` |
| Basic으로 `127.0.0.1:1522`(다른 서버)에 연결한 뒤 새 TNS 연결 | `127.0.0.1` / `1522` / `CHR_TNS` | `127.0.0.1:1522`(엉뚱한 실제 서버) | 같음(1521) |
| Basic → TNS로 바꿔 저장 | Basic의 호스트·포트가 남음 | Basic의 서버 | 같음 |

문서 탭 도구 설명은 URL(TNS 설명)을 보여 맞았다. 에이전트의 `getConnectionInfo`는 `"host":"localhost","port":"1521"`을 냈다. 저장한 TNS 연결의 숨은 칸 값이
Oracle 서버 기록(Server name 콤보 목록)에도 들어갔다(`localhost`, `127.0.0.1`).

- 원인: #41과 같다. URL 방식이 아닌 저장은 `ConnectionSettingsPanel.writeAddress`가 서버 이름 칸의 값을 늘 호스트·포트로, Database 칸을 DB로 썼다.
  Oracle TNS에서는 `OracleFields.isGenericAddressUsed()`가 `false`라 이 두 줄이 숨겨지고(`updateAddressRows`) 검사도 하지 않지만(`validateAddress`),
  `loadSettings`가 채운 자리 값(드라이버 기본 호스트 `localhost`, 새 연결이면 이 드라이버로 마지막에 쓴 서버, 고칠 때는 예전 Basic 주소)은 그대로 남아
  저장되었다. URL은 공급자가 별칭과 tnsnames.ora로만 만들므로(`OracleDataSourceProvider.getConnectionURL`) 접속은 됐다. 서버 기록은
  `getServerHistoryEntry`가 같은 칸을 읽었다.
- 고친 것:
  - 저장: 드라이버 칸이 주소 줄을 대신하면(`isGenericAddressUsed()==false`) 호스트·포트를 비우고 DB는 드라이버 칸(별칭)에 맡긴다. 서버 기록에도 넣지 않는다.
  - TNS 연결에 호스트·포트를 비운 근거: 이 값을 읽는 곳이 없다. URL 만들기(위), SQL*Plus 스크립트(`OracleScriptExecuteHandler`, TNS는 별칭과 tnsnames.ora),
    모델의 대상 주소(`OracleDataSourceProvider.getObjectInformation`, TNS는 별칭)가 모두 TNS에서는 호스트를 읽지 않는다. 원래 프로그램의 SWT
    `OracleConnectionPage.saveSettings`도 TNS에서는 호스트·포트를 쓰지 않아 새 TNS 연결은 호스트가 비어 있었다. SSH 터널은 원격 호스트가 비면 연결의
    호스트를 쓰지만(`SSHTunnelImpl`) TNS URL은 터널의 로컬 포트를 쓰지 않으므로 전에도 TNS 연결을 터널로 보내지 않았다.
  - 표시: 연결이 가리키는 서버 글의 출처는 모델 하나다. `DBPDataSourceProvider.getConnectionAddress(configuration)`(기본 메서드: 저장된 `host[:port]`,
    호스트가 없으면 `null`)를 `OracleDataSourceProvider`가 TNS 연결에서 네트워크 별칭으로 바꾼다. 이것을 레지스트리(Properties 창의 Address,
    `DataSourceDescriptor.getPropertyAddress`), Swing(`QueryStatusLine.describeAddress`: 등록된 서버·탐색기 보조 글자, 상태 줄 서버 칸, 문서 탭 도구 설명
    (URL이 없을 때), 연결 내보내기 목록의 서버 열, 백업·복원 작업 대화상자의 서버 줄), 에이전트(`getConnectionInfo`의 `address`)가 모두 읽는다.
- 이미 잘못 저장된 연결: 표시가 TNS 연결의 저장된 호스트를 쓰지 않는 방법을 골랐다. 연결을 다시 저장하지 않아도 바로 별칭이 보이고, 설정 파일을 몰래
  바꾸지 않으며(#41과 같은 원칙), 26.1.2로 되돌려도 파일이 그대로다. 읽을 때 값을 지우는 방법은 레지스트리(Oracle을 모름)에 공급자 고리를 새로 만들어야 했다.
  사용자가 그 연결을 열어 저장하면 그때 파일에서 `host`·`port` 두 키가 빠진다(다른 키·URL은 같음, 아래 확인). 26.1.2는 호스트 없는 연결을 읽고 상태 줄에 별칭을 보인다.
- 같은 원인을 찾아본 다른 경우: 주소 줄을 숨기거나 끄는 곳은 `updateAddressRows`(드라이버 칸, 지금은 Oracle TNS뿐)와 `modeChanged`(URL 방식, #41)뿐이다.
  HANA(에디션이 포트를 정하지만 서버 이름 줄은 보임), SQL Server(`호스트\인스턴스`를 보이는 칸에 적음), BigQuery·Snowflake·Mimer(프로토콜 local도 서버 이름 줄은 보임)·
  Firebird Embedded, 파일 DB(경로 줄은 보임), URL 틀에 `{host}`가 없는 드라이버(호스트를 쓰지 않음), Oracle 인증 방식(인증 칸만 바꾸고 주소 줄은 그대로)은 영향이 없다.
  모두 숨은 칸을 저장하지 않는다. 생성된 URL 미리 보기(`updateGeneratedUrl`)도 같은 `writeAddress`를 쓴다.
- 고치지 않은 것: 대화상자의 Connection type만 바꾸면 Additional Parameters 탭의 URL 미리 보기가 다른 칸을 고칠 때까지 바뀌지 않는다(저장되는 URL은 맞음).
  YashanDB는 Oracle 공급자를 물려받아 대화상자에 TNS가 보이지만 URL은 틀(호스트)로 만든다(`YashanDBDataSourceProvider.getConnectionURL`). YashanDB에서 TNS를
  고르면 전에도 별칭으로 접속하지 않았다(DB 이름에 별칭이 들어간 틀 URL). 이 연결 종류를 YashanDB에서 숨기는 것은 따로 할 일이다.

확인(이 브랜치 빌드, 같은 작업 공간·서버):

| 경우 | 저장된 host / port / database | 등록된 서버 · 탐색기 · 상태 줄 · 내보내기 | 접속 URL |
|---|---|---|---|
| devel이 저장한 TNS 연결, 고치지 않고 열기만 | `localhost` / `1521` / `CHR_TNS` (그대로) | `CHR_TNS` | 같음 |
| devel이 저장한 TNS 연결(마지막 서버 1522)을 열어 저장 | 없음 / 없음 / `CHR_TNS` | `CHR_TNS` | 같음, Test Connection 성공 |
| 새 TNS 연결(서버 기록 맨 위 `127.0.0.1:1521`) | 없음 / 없음 / `CHR_TNS` | `CHR_TNS` | tnsnames의 설명 |
| Basic → TNS → Basic, 매번 저장 | `127.0.0.1:1521` → 없음 → `127.0.0.1` / `1521` | `127.0.0.1:1521` → `CHR_TNS` → `127.0.0.1:1521` | 매번 Test Connection 성공 |
| URL 방식 `@127.0.0.1:1521/FREEPDB1`, `@//127.0.0.1:1521/FREEPDB1`(#41) | `127.0.0.1` / `1521`, 없음(틀로 못 읽음) | `127.0.0.1:1521`, 없음(상태 줄은 URL) | 그대로 |
| Basic `127.0.0.1:1522`를 열어 그대로 저장 | 바뀌지 않음 | `127.0.0.1:1522` | 그대로 |
| devel에서 내보낸 파일을 빈 작업 공간에 가져오기 | `localhost` / `1521` (파일 그대로) | `CHR_TNS` | 같음, 연결 성공 |

TNS 연결을 저장해도 서버 기록이 바뀌지 않는다. 회귀 테스트는 실행하지 않았다.

#### Properties 창과 출처 하나로 (2026-11-16 2차)

사용자(Properties 창의 Address가 다시 저장하기 전의 TNS 연결을 `localhost:1521`로 보인다는 설명을 듣고): "개체탐색기도 당연히 수정해야 한다"

1차는 "TNS 연결의 호스트는 쓰지 않는다"는 판단을 Swing(`ConnectionDriverFields.isGenericAddressUsed(DBPDataSourceContainer)`)과 에이전트(`ConnectionTools`,
`model.ai.tools`가 `ext.oracle`을 요구)에 두 벌 두었고, Properties 창의 Address(레지스트리)는 저장값을 그대로 보였다. 레지스트리는 Oracle을 몰라야 하므로
판단을 모델 공급자로 옮겼다(위 "표시").

- 고른 방법: `DBPDataSourceProvider`의 기본 메서드. 공급자는 이미 URL을 만드는 곳이라(`DBPDataSourceURLProvider.getConnectionURL`) "연결이 가리키는 서버"도
  같은 곳이 정한다. 기본 메서드라 구현 54개(직접·간접, `GenericDataSourceProvider`·`JDBCDataSourceProvider`·`MissingDataSourceProvider` 포함)는 바뀌지 않고,
  같은 이름의 메서드를 가진 구현은 없다. Oracle만 바꾼다. 하위 클래스 `YashanDBDataSourceProvider`도 물려받는다(위 "고치지 않은 것").
- 버린 방법: `DBPInformationProvider.INFO_TARGET_ADDRESS`(`DataSourceUtils.getDataSourceAddressText`)는 Oracle·Athena·Databend·TiDB Lake만 구현하고
  뜻이 다르다(SSH 터널이면 터널 호스트, Oracle URL 방식이면 URL 전체). Basic·URL 방식 연결의 표시가 바뀌므로 쓰지 않았다. 읽을 때 저장값을 지우는 방법은
  설정 파일을 바꾸므로(1차 결정) 쓰지 않았다.
- Address 줄: TNS 연결은 네트워크 별칭. 다른 모든 곳(등록된 서버, 탐색기 보조 글자, 상태 줄, 문서 탭, 내보내기 목록, 작업 대화상자, 에이전트)과 같다.
  바로 아래 Database 줄도 별칭(저장된 DB 이름). Basic 연결은 그대로 `host:port`와 서비스 이름/SID, URL 방식은 URL에서 읽은 `host:port`(없으면 빈칸).
  호스트 없이 포트만 저장된 연결은 전에 `:포트`를 보였고 이제 빈칸이다.
- 에이전트 `getConnectionInfo`: `host`·`port` 두 칸 대신 `address` 한 칸(공급자의 글). 따로 빼는 판단이 없어지고 에이전트 번들의 `ext.oracle` 의존을 지웠다.
- 개체 탐색기와 연결 노드에서 닿는 곳(1차 이 브랜치 빌드의 "전", 2차 빌드의 "후", devel이 저장한 TNS 연결 `localhost:1521`):

| 곳 | 코드 | 읽는 값 | 전 | 후 |
|---|---|---|---|---|
| 노드 이름 | `DBNDataSource.getNodeDisplayName` | 연결 이름 | `TNS New` | 같음 |
| 노드 보조 글자 | `ObjectExplorerPanel.getSecondaryText` → `describeAddress` | 공급자 주소 | `CHR_TNS`(1차) | `CHR_TNS` |
| 노드 도구 설명 | `DBNDataSource.getNodeDescription` | 연결 설명 | 설명 | 같음 |
| Properties 창 Server 묶음 Address | `DataSourceDescriptor.getPropertyAddress` | 1차: 저장 host:port / 2차: 공급자 주소 | `localhost:1521` | `CHR_TNS` |
| 〃 Database · URL · Server · Details | `getPropertyDatabase`·`getPropertyURL`·`getPropertyServerName`·`getPropertyServerDetails` | DB 이름, 저장 URL, 연결 뒤 제품 정보 | 별칭, TNS 설명 URL, 제품 | 같음 |
| Properties 창 다른 묶음(ID·이름·설명·원본·연결 시간·연결 유형, 드라이버) | `DataSourceDescriptor` `@Property` | 호스트를 읽지 않음 | — | — |
| 연결 편집 대화상자 제목 | `ConnectionDialog` | 연결 이름 | `Edit connection 'TNS New'` | 같음 |
| 연결 편집 대화상자 숨은 서버 이름 칸 | `ConnectionSettingsPanel.loadSettings` | 저장 호스트(숨은 칸) | 저장하면 지워짐(1차) | 같음 |
| 등록된 서버 보조 글자 | `RegisteredServersPanel` → `describeAddress` | 공급자 주소 | `CHR_TNS`(1차) | `CHR_TNS` |
| 상태 줄 서버 칸 · 문서 탭 도구 설명 | `QueryStatusLine.describeServer`/`describeServerDetails`, `SqlEditorPanel.getToolTip` | 공급자 주소 / URL | `CHR_TNS` / TNS 설명 URL | 같음 |
| 문서 탭 제목 · 연결 고르기 목록 | `SqlEditorPanel`, `ObjectChooserDialog`(`getName`) | 연결 이름 | 이름 | 같음 |
| 연결 내보내기 목록 서버 열 | `ConnectionExportDialog.getHost` → `describeAddress` | 공급자 주소 | `CHR_TNS`(1차) | `CHR_TNS` |
| 백업·복원 작업 대화상자 서버 줄 | `DatabaseTaskDialog` → `describeAddress` | 공급자 주소 | `CHR_TNS`(1차) | `CHR_TNS` |
| 연결 오류 대화상자 | `DataSourceDescriptor.connect` | "Can't connect to '이름'" | 이름 | 같음 |
| 에이전트 연결 설명 | `ConnectionTools.describe` | 1차: host·port(TNS면 null) / 2차: 공급자 주소 | `"host":null,"port":null` | `"address":"CHR_TNS"` |

  복사·붙여넣기(연결 복제), 연결 이름 자동 만들기(`ConnectionDialog.generateName`, DB 이름이 먼저라 별칭), 세션 관리자·잠금 관리자(서버가 돌려준 세션의
  클라이언트 호스트를 보임, 연결 설정이 아님)는 저장된 호스트를 보이지 않는다.
- 2차 뒤 `plugins/`의 `getHostName()`·`getHostPort()` 줄 109개(39개 파일): 연결 만들기 78(공급자 URL, `DatabaseURL`, `JDBCDataSource`, `OracleScriptExecuteHandler`,
  네이티브 도구, Spanner·Exasol·PostgreSQL 데이터 소스, 외부 연결 가져오기, 대화상자 불러오기, HANA 포트), 터널·SSL 5(`DBWUtils`, `SSHTunnelImpl`,
  `SSLHandlerTrustStoreImpl`), 저장 2(`DataSourceSerializerModern`), 표시 7(출처인 기본 `getConnectionAddress` 2, Oracle `getObjectInformation`의 Basic 대상 주소,
  호출하는 곳이 없는 `DataSourceUtils.getDataSourceAddressText`, MySQL·PostgreSQL 복원 확인 문구 `DBTaskUtils.buildConnectionDescription` 2(Oracle 작업 아님),
  PostgreSQL 디버그 로그), 그 밖 17(같은 연결 찾기 `DataSourceUtils`·`DBExecUtils`·`DBWUtils` 연결 변수 비교, 변수 `${host}`·`${port}`(`DataSourceVariableResolver`,
  내보내기 파일 이름 `AbstractImportExportSettings`: 셸 명령·스크립트·파일 이름에 들어가는 값이라 바꾸지 않음), 연결 이름 자동 만들기(DB 이름이 먼저),
  ClickHouse Cloud SSO 키, 이름만 같은 다른 클래스(`SQLServerSession`, `OllamaProperties`, `AiOptionsPage`), 정의 2). 1차 때 표시였던 Swing 5곳·레지스트리·
  에이전트는 이제 저장 호스트를 직접 읽지 않는다. TNS 연결의 저장 호스트를 보이는 표시는 남지 않았다.
- 같은 판단이 필요한 다른 공급자: 대화상자가 주소 줄을 숨기는 것은 `OracleFields`(Oracle 공급자와 그 하위 클래스 YashanDB)뿐이다. HANA·SQL Server·BigQuery·
  Snowflake·Mimer·Firebird Embedded·파일 DB는 주소 줄이 보이고 URL이 그 값으로 만들어지므로 기본 메서드가 맞다.
- 확인(devel이 저장한 `data-sources.json`을 빈 작업 공간에 넣고 1차 빌드 → 2차 빌드):

| 연결 | Properties Address 전 → 후 | Database | 등록된 서버·탐색기·상태 줄·내보내기·에이전트 `address` (후) | 접속 URL |
|---|---|---|---|---|
| devel이 저장한 TNS(`localhost:1521`) | `localhost:1521` → `CHR_TNS` | `CHR_TNS` | `CHR_TNS` | TNS 설명(1521), 그대로 |
| devel이 저장한 TNS(`127.0.0.1:1522`) | `127.0.0.1:1522` → `CHR_TNS` | `CHR_TNS` | `CHR_TNS` | TNS 설명(1521), 그대로 |
| 새 TNS 연결 | — → `CHR_TNS` | `CHR_TNS` | `CHR_TNS` | TNS 설명 |
| Basic `127.0.0.1:1522`, 새 Basic `127.0.0.1:1521` | 그대로 `127.0.0.1:1522` / `127.0.0.1:1521` | `FREEPDB1` | `host:port` | 그대로 |
| URL 방식 `@//…`(틀로 못 읽음), 새 URL 방식 `@127.0.0.1:1521/FREEPDB1` | 빈칸 / `127.0.0.1:1521` | 빈칸 / `FREEPDB1` | 없음(상태 줄은 URL) / `127.0.0.1:1521` | 그대로 |

  작업 공간을 열고, 연결을 고르고, 연결하고, Properties 창과 쿼리 창을 연 뒤에도 `data-sources.json`의 SHA-256은 같았다(`A3F7F1F1…D17AE926`).

## 설계 결정과 이유

- **SWT 화면을 그대로 옮기지 않고 범용 양식에 고리를 둠**: SWT는 DB마다 연결 화면 전체를 따로 만든다. Swing은 SSMS식 한 화면을 유지하고, DB별 칸은
  `ConnectionDriverFields`의 정해진 자리에만 넣는다. 다른 드라이버의 화면이 바뀌지 않고, 새 드라이버의 칸도 같은 고리로 더할 수 있다.
- **핸들러 칸을 구현 클래스·핸들러 ID로 고름**: SWT의 `propertyConfigurator` 확장은 SWT 번들에 있어 Swing 제품에 없다. 확장 지점을 새로 만드는 대신
  `NetworkHandlerPanel.create`의 분기로 두었다(Swing 칸이 세 종류뿐이고 모두 이 번들에 있으므로).
- **저장 순서**: 주소 → 인증 → 속성 표 → 드라이버별·인증 방식별 칸 → URL → 연결 속성 → 핸들러. 같은 속성을 표와 주 양식이 함께 가질 때 주 양식이 이기고,
  URL은 공급자 속성까지 쓴 뒤 만든다(Oracle TNS URL은 공급자 속성으로 만든다). 예전 순서는 URL을 속성 표보다 먼저 만들었다.
- **기본값을 없는 키에 넣지 않음**: SWT는 Trust server certificate `false`, SID/Service `SERVICE` 등을 항상 쓴다. 편집 대화상자는 Save할 때 `equalSettings`로 바뀜을 판단하므로,
  그대로 따르면 아무것도 고치지 않은 예전 연결도 "바뀜"이 되어 다시 연결을 묻는다. 그래서 값이 모델 기본값이고 키가 없으면 넣지 않는다.
- **SSH 점프 서버**: 처음에는 읽은 값을 보존하고 안내만 했다. 2026-11-08 목록 편집 대화상자를 더했다.
- **셸 명령 승인은 실행 시점 한 곳(2026-11-08)**: 편집 화면이 입력한 명령을 승인 기록에 넣으면, 다른 사람이 넘긴 연결 설정을 열어 Save만 눌러도 그 명령이 승인될 수 있다.
  그래서 편집은 값만 바꾸고 승인은 실행할 때 정확한 명령을 보고 받는다.
- **선언할지 칸을 만들지(2026-11-08)**: 값이 참/거짓이나 짧은 글이고 SWT도 확인란·글 칸 하나였던 키는 모델 `plugin.xml`에 선언해 Provider Properties 표로 고친다(6절).
  파일·폴더 고르기, 목록, 다른 값과 함께 정해지는 값(HANA 포트, Snowflake 대체 키), 인증 속성·드라이버 속성은 주 양식 칸으로 만든다. 표는 공급자 속성만 다루고
  고르기 단추가 없기 때문이다.
- **효과 없는 SWT 칸은 옮기지 않음(2026-11-08)**: TiDB Lake SSL 인증서 칸(모델이 읽지 않음), PostgreSQL 프록시 서비스를 새로 켜는 칸(SWT도 숨김, 켜면 SSL이 꺼짐).
  저장된 프록시 값은 끌 수 있게 보인다.

## upstream 대비 변경점

- upstream 코드는 SSH 터널의 로컬 주소 두 곳(`SSHTunnelImpl`, `SSHUtils`, 위 절)과, 2026-11-08 공급자 속성 선언(`ext.postgresql`·`ext.mssql`·`ext.oracle`의
  `plugin.xml`과 `OSGI-INF/l10n/bundle.properties`·`bundle_ko.properties`, 위 6절)만 고쳤고 나머지는 Swing 번들만 바뀌었다. 모델 Java 코드는 이번에 바꾸지 않았다.
- SWT와 다른 동작: SQL Server Encrypt를 주 양식에 둠(SWT는 드라이버 속성 표), 연결 색을 쿼리 창 상태 줄에 칠함(SWT는 편집기 탭·탐색기),
  Oracle Custom은 JDBC URL 연결 방식으로 통합, PostgreSQL SSL factory는 직접 입력.
  2026-11-08: 셸 명령 편집이 명령을 승인 기록에 넣지 않음, 네트워크 프로필 고르기는 Connection Properties의 콤보(SWT는 설정 페이지 도구 막대 메뉴),
  Server name이 `https://…` 같은 URL이면 첫 `:`를 포트 구분으로 보지 않음(BigQuery 기본 호스트, 끝의 `:숫자`만 포트).
  2026-11-08: 연결 설명은 Connection Properties 탭(SWT는 General 페이지), SSL 칸을 핸들러 ID로 고름(SWT는 구현 클래스, Databend·TiDB Lake가 겹침),
  PostgreSQL 프록시 서비스는 저장값이 켜져 있을 때만 보임, Snowflake·Spanner 빈 값은 속성을 지움(1절).
  2026-11-08: 연결별 제한은 "연결 유형을 따름"과 "이 연결만"을 고르게 함(SWT는 확인란만), 제한만 바꾸면 다시 연결을 묻지 않음(SWT는 물음),
  잠금 비밀번호가 틀리면 그 이유를 알림(SWT와 같음).
- 2026-11-08 SSH 호스트 키(모델, SWT에도 같은 결함이 있었음): upstream `KnownHostsVerifier`의 localhost 예외를 지움, 점프 서버 뒤의 서버를 자기 이름으로 확인
  (`SSHHostConfiguration.hostKeyHostname`/`forwardedTo`, JSch 별칭), 지문을 SHA-256으로 보임. 위 "SSH 호스트 키 확인".
- 2026-12-16 SSH 터널 목록(모델 `net.ssh`): `SSHSessionController`에 세션의 서버·포워드 읽기와 남은 세션 닫기(`closeSession`)를 더함, 공유 세션이 포워드 사본을
  잠금 없이 읽게 둠. SWT 보기에 없던 터널 닫기는 Swing에만 있다. 위 "SSH 터널 목록".
- 2026-12-19 핸들러 설정 읽기(모델 `registry`, 전에는 upstream과 같았음): `DataSourceParser.parseNetworkHandlerConfig`가 소수 없는 숫자를 Integer로 읽음.
  위 "SSH 터널 비밀번호를 물을 때"의 "포트는 정수로 읽는다".

## 확인

빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 `bundles.info` 139개, `swt`·`jface`·`org.eclipse.ui`·`org.eclipse.e4.ui` 번들 0개.
더한 `Require-Bundle`(`net.ssh`, `ext.mssql`, `ext.mysql`, `ext.oracle`, `ext.postgresql`)은 원래 결과물에 있던 번들이다.

Windows에서 in-process JVM으로 개인 작업 공간을 열어 로컬 Docker DB(`chr_conn_advanced`)에 대해 키보드·마우스로 확인했다.

- **SQL Server 2022**: 주 양식에 Encrypt·Trust server certificate. Optional → Test 성공. Mandatory(Trust 끔) → 드라이버의 인증서 검증 실패 오류(`encrypt=true`가 들어감).
  Mandatory + Trust → Test 성공. Options: 연결 종류 Test, Bootstrap queries에 `SET LANGUAGE British` → Connect →
  `data-sources.json`에 `properties.encrypt=true`, `provider-properties.sslTrustServerCertificate=true`, `type=test`, `bootstrap.query`. 비밀번호는 JSON에 없음.
  New Query에서 `select @@language` → `British`(연결 직후 SQL 실행 확인). 쿼리 상태 줄과 Object Explorer 연결 노드 바탕이 Test 색(라이트 214,250,207, 다크 64,89,66).
- **PostgreSQL 17**: SSL 탭 Use SSL + SSL mode require → 서버가 SSL을 지원하지 않는다는 pgjdbc 오류(핸들러가 `sslmode`를 넣음). 편집에서 prefer → Test 성공, 결과에 `Network: SSL`.
  편집 대화상자가 저장된 SSL 설정(켜짐, 모드)을 그대로 읽음. SSH 탭: 호스트 127.0.0.1:2222(듣는 서버 없음)로 Test → `Error establishing SSHJ tunnel: Connection refused`(터널을 거쳐 연결을 시도함).
- 확인하지 못한 것: 위 SSH 시험 직후 Windows 방화벽 알림 창("SSH 터널의 로컬 주소")이 데스크톱 전면을 차지해, 그 뒤의 화면 조작(SSH 설정 저장·다시 열기,
  Proxy 탭, MariaDB SSL, Oracle Basic/TNS 화면, PgPass·NTLM 추가 칸, 바뀌지 않은 편집 저장, 대화상자 다크 화면)은 하지 못했다. 실제 SSH 서버 연결(이미지 없음),
  명명된 인스턴스 연결, Oracle 서버 연결, macOS 실행도 확인하지 못했다.

### 확인 (2026-11-08, 연결 칸 4순위)

빌드: `-Pproduct-chromite-swing` BUILD SUCCESS. 앱 하나를 개인 데이터 폴더(`CHROMITE_DATA`)·작업 공간으로 열고, 같은 프로세스에 붙인 시험 코드가
`ConnectionSettingsPanel`을 화면 밖에서 만들어 칸 값을 넣고 연결 사본에 저장한 결과를 읽었다(화면 입력 없음). 화면은 화면 밖에서 그린 PNG.
클라우드 DB(BigQuery·Snowflake·Spanner·HANA Cloud)와 ClickHouse·Databend·TiDB Lake·Mimer·Firebird 서버에는
연결하지 못해 칸과 저장 값만 확인했다.

- 공급자 속성: PostgreSQL 표에 `show-database-statistics`(데이터베이스 목록)와 `@…-use-prepared-statements-db@`(성능), Azure·Babelfish에 모든 스키마 표시·서버 인증서 신뢰·
  `show-all-databases-azure`, Sybase jTDS·jConnect에 `@…-encrypt-password@`, Oracle 성능 묶음에 세 키가 한국어 이름으로 나옴. SQL Server 드라이버 목록은 바뀌지 않음.
- 설명: 읽기 → 앞뒤 공백 없이 저장, 비우면 `null`.
- BigQuery: Project가 비면 "프로젝트를 입력하십시오."로 막힘. Service account 저장은 `OAuthPvtKeyPath`만(OAuthType 0은 넣지 않음), User account는 `OAuthType=1`이고 키 경로를 지우며 키 줄을 숨김.
- Snowflake: 대체·예전 자리(`warehouse`, `schema`, `@…-role@`, `@…-authenticator@`)의 값을 칸에 보임, 표에는 `ddString`만 남음. 바꾸지 않고 저장하면 대체 키를 그대로 두고
  예전 Role·Authenticator는 인증 속성으로 옮김. 고치면 서버 이름 `WH_NEW`, 빈 Schema는 두 키 모두 지움, 목록에 없는 `username_password_mfa`를 그대로 저장.
- Spanner: 키 파일 → `PvtKeyPath`, 비우면 지움. HANA: 에디션별 포트 30715(단일, 인스턴스 07)·30713(시스템·테넌트)·39015(Express, 인스턴스 90)·443(Cloud),
  테넌트 DB → 드라이버 속성 `databaseName=TENANT1`, 인스턴스 123은 막힘. Firebird Embedded → `nativeLibraryPath`(Firebird 네트워크 드라이버에는 칸 없음).
  Mimer: 기본 저장은 아무 키도 넣지 않음, Local·Program → `protocol=local`, 드라이버 속성 `program`, 인증 속성 `programPwd`.
- ClickHouse SSL: 탭 목록 Connection Properties, SSH, SSL, Proxy, …; 저장 `ssl.ca.cert`, 빈 클라이언트 경로, `ssl.method=CERTIFICATES`, `ssl.mode=NONE`, 다시 열면 같은 값.
  Databend·TiDB Lake: SSL 탭과 안내, 켜고 저장하면 속성 없는 켜진 핸들러.
- 바꾸지 않고 저장: BigQuery·Snowflake·Spanner·HANA·Firebird Embedded·Mimer·ClickHouse·PostgreSQL·Azure SQL·Databend 모두 `equalSettings` 참(다시 연결을 묻지 않음).
- PostgreSQL SSL(공유 Docker PostgreSQL 17, 서버 SSL 꺼짐): SSL 켜짐·`sslMode=require`·저장된 `sslProxyServer=true` 연결을 열면 확인란이 보이고 켜져 있음,
  그대로 Test 연결 → 연결됨(모델이 SSL 설정을 넘기지 않음). 확인란을 끄고 저장 → 핸들러에서 `sslProxyServer`가 빠지고 연결 → "서버가 SSL을 지원하지 않습니다."
  (`sslmode=require`가 넘어감). 새 연결에는 확인란이 없음. 대화상자로 한 번 저장한 이 연결을 다시 열어 그대로 저장하면 `equalSettings` 참이고 `sslProxyServer`가 남음.
  (손으로 만든 핸들러는 SSL 탭이 빈 경로 키를 SWT처럼 써서 처음 한 번은 "바뀜"이 된다. 이번 변경과 관계없는 기존 동작.)
- HANA는 공급자 속성이 모두 칸으로 옮겨져 Provider Properties 탭이 없음(탭: Connection Properties, SSH, Proxy, Driver Properties, Additional Connection Parameters).
- 같은 확인을 한국어(OS 언어)와 영어(`-nl en_US`)로 두 번 실행: 표 이름·안내·막힘 문구가 각 언어로 나옴(예: "Connects to port 30713 (set by the edition)",
  "포트 30713에 연결합니다(에디션이 정함)").

### 확인 (2026-11-08, 연결 도구)

빌드 `-Pproduct-chromite-swing` BUILD SUCCESS. 개인 데이터 폴더·작업 공간으로 연 앱 하나(영어 `-nl en_US`)에 시험 코드를 붙여, 패널과 대화상자를 화면 밖에서 만들고
그 대화상자의 단추를 같은 프로세스 안에서 눌렀다(화면 입력 없음).

- 셸 명령: 탭 순서 Connection Properties, SSH, SSL, Proxy, **Shell Commands**, Settings, …. Before Connect를 켜고 `cmd /c echo p4ct`, 기다리기 → 저장된 이벤트
  (켜짐, 기다림, 시간 제한 -1), 탭 확인 표시. 그 연결로 Docker PostgreSQL에 연결: 승인 대화상자에 명령이 보이고, Cancel → "Shell command was not approved …"로 연결 안 됨,
  Run Once → 연결됨. 한 번 저장한 연결을 그대로 저장하면 `equalSettings` 참.
- 점프 서버: 저장된 점프 서버 1개 → "1 jump server(s), first: jump1@jump1.example:22". 대화상자에서 서버를 더하고 Move Up → 순서가 바뀜.
  저장 결과 `[jump2(KeyFile), jump1(Password), 대상 호스트]`.
- 네트워크 프로필: 대화상자 범위 2개(Global, Project General), 탭 SSH·Proxy. 프로젝트 프로필 `p4ct-profile`(SSH bastion.example)을 저장 → 관리자와 `.chromite/data-sources.json`에 있음.
  연결 대화상자의 Network profile 콤보 `[None, p4ct-profile]`, 고르면 SSH 탭에 "Configured by the network profile 'p4ct-profile'", 저장된 프로필 이름, 그대로 저장하면 `equalSettings` 참.
  그 프로필을 쓰는 연결을 등록하면 지우기 검사가 그 연결 이름을 돌려줌. 시험 프로필·연결은 지움.
- 비밀번호 바꾸기(공유 Docker SQL Server, 직접 만든 로그인 `p4ct_user`): 끊긴 연결은 메뉴가 꺼짐(관리자 없음), 연결한 SQL Server·PostgreSQL은 켜짐.
  메뉴 동작 → "Change user password" 묻기에 새 비밀번호 → "Change current user password"(저장할지)에 No → 새 비밀번호로 연결됨, 옛 비밀번호로 연결 안 됨. 로그인은 지움.
- Server name: `https://www.googleapis.com/bigquery/v2` → 호스트 그대로·포트 없음, `…/v2:8443` → 포트 8443, `db.example:5433`, `db.example,1433`, `[::1]:5432`, `fe80::1`은 전과 같음.
  새 BigQuery 연결의 저장값: 호스트 `https://www.googleapis.com/bigquery/v2`, 포트 443, URL `jdbc:bigquery://https://www.googleapis.com/bigquery/v2:443;…`.
- 확인하지 못한 것: 실제 SSH 점프 서버·프로필을 거친 연결(시험 SSH 서버 없음), 승인 기록 Always Allow 뒤 묻지 않는지(#99에서 확인함), 한국어 화면.

### 확인 (2026-11-08, 연결 제한)

빌드 `-Pproduct-chromite-swing` BUILD SUCCESS. 앱 하나를 작업 공간 사본·별도 데이터 폴더(`CHROMITE_DATA`)로 한국어, 다시 `-nl en`으로 열고, 같은 프로세스에 붙인 시험
드라이버가 Registered Servers의 속성… → 연결 편집 대화상자를 조작했다(OS 입력 없음). 잠금 시험을 위해 사본의 SQL Server 연결에만 `lockPassword`(시험 비밀번호의 MD5)를 넣었다.

| 확인 | 결과 |
|---|---|
| PostgreSQL 연결 편집 → 옵션 >> → 연결 속성 | 읽기 전용 연결 아래 "제한" 줄, 단추 "연결 유형과 같음(0)", 도구 설명에 제한 설명 |
| 단추 → "연결 제한" | "연결 유형 '개발'의 제한 사용" 선택, 확인란 4개 흐림(유형 제한 없음), 확인이 기본 |
| "이 연결의 제한을 직접 정함" | 확인란이 켜지고 "아무것도 선택하지 않으면 연결 유형의 제한이 적용됩니다." 줄. 스크립트 실행 제한 선택 → 줄이 사라짐 |
| 확인 → 저장 | 단추 "이 연결만(1)", 도구 설명에 "• 스크립트 실행 제한". `data-sources.json` `security.permission-restrictions` = `["edit.execute"]` |
| 그 연결의 새 쿼리 창에서 `select 1` 실행 | "쿼리를 실행할 수 없음": 연결 "PostgreSQL 테스트" 또는 그 연결 유형의 설정(스크립트 실행 제한)으로 쿼리 실행이 제한되어 있습니다. |
| 제한에 데이터 편집 제한을 더해 저장 | `["edit.data","edit.execute"]`, 다시 연결 질문 없음 |
| "연결 유형의 제한 사용"으로 저장 | 그 연결의 `security` 항목이 없어짐 |
| 잠긴 SQL Server 연결, 바꾸지 않고 저장(처음 한 번) | "잠긴 연결" 질문(사본을 손으로 만들어 처음 저장에 `auth-model` 등이 더해져 "바뀜"이 됨). 잠금 비밀번호 칸에 포커스, 확인이 기본 |
| 틀린 비밀번호 | "잠금 비밀번호가 틀립니다. 변경 내용을 저장하지 않았습니다.", 연결 편집 대화상자는 열린 채 |
| 맞는 비밀번호 | 저장, `lockPassword` 그대로. 다시 열어 그대로 저장 → 질문 없음 |
| 로그인만 `sa` → `sa2`, 다시 `sa` | 두 번 모두 잠금 질문 없이 저장(SWT `isOnlyUserCredentialChanged`와 같음) |
| 읽기 전용 연결을 켜고 저장 → 취소 | 저장하지 않음(`read-only` 없음), 대화상자 열린 채 |
| 영어(`-nl en`) | "Restrictions", "Same as the connection type (0)", "Connection Restrictions", "Use the restrictions of the connection type 'Development'", "This connection only (1)", "With no restriction checked, the connection type's restrictions apply.", "Locked Connection", "Wrong lock password. The changes were not saved.". 읽기 전용 + 맞는 비밀번호 → `"read-only": true` |

- 확인하지 못한 것: 연결 중인 연결에서 제한만 바꿀 때 다시 연결을 묻지 않는 경로는 끊긴 연결로만 확인했다(비교 코드는 같음). 데이터 편집·구조 편집·가져오기 제한이 각 화면을 막는 것은
  기존 기능이라 다시 확인하지 않았다.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 연결 편집 대화상자의 저장과 다시 연결 질문, 연결 설정 파일의 `security` 항목.

### 확인 (2026-11-08, 실제 SSH 서버, 후속 "확인 작업")

`chromite/followups-4` 빌드의 앱 한 벌(개인 `CHROMITE_DATA`·작업 공간, 한국어)에 붙인 시험 코드가 연결 편집 대화상자의 부품을 직접 눌렀다(화면 입력 없음).
SSH 서버는 이 확인만을 위해 만든 일회용 Docker 컨테이너(`debian:bookworm-slim` + OpenSSH 9.2p1, `127.0.0.1:52222`, 암호 인증 사용자 하나)이고 끝나고 지웠다.
DB는 공용 Docker PostgreSQL 17, 연결의 호스트는 SSH 서버에서 본 이름 `host.docker.internal:55432`.

| 동작 | 결과 |
|---|---|
| 연결 편집 → 옵션 → SSH 탭: SSH 사용, 호스트 `127.0.0.1`, 포트 52222, 사용자, 인증 "암호", 암호, 암호 저장 | 탭 목록 연결 속성, SSH, SSL, Proxy, 셸 명령, 설정, 드라이버 속성, 공급자 속성, 추가 연결 매개 변수 |
| 터널 테스트 | "SSH 터널을 열었습니다(522ms). 클라이언트: SSHJ_0.40.0 서버: OpenSSH_9.2p1 Debian-2+deb12u10" |
| 연결 테스트 | "연결되었습니다(356ms). 서버: PostgreSQL 17.11 … 네트워크: SSH" |
| 저장 → 다시 열기 | SSH 사용·호스트·포트·사용자·인증·암호(19자)·암호 저장이 그대로. 연결 설정의 핸들러 `ssh_tunnel` 켜짐, 암호 저장됨 |
| 연결 | 연결됨. SSH 컨테이너의 `/proc/net/tcp`에 sshd(uid 1000)에서 `<호스트의 Docker 내부 주소>:55432`(호스트)로 가는 ESTABLISHED 연결 2개(주·메타데이터 세션): DB 연결이 터널을 지남 |

- 이번에는 Windows 방화벽 확인 창이 뜨지 않았다(포워더가 `127.0.0.1`에서만 들음, 위 "SSH 터널의 로컬 주소").
- 같은 대화상자의 연결 속성 탭에 "로컬 클라이언트" 줄이 있다(PostgreSQL, 후속 27: `ConnectionSettingsPanel.createLocalClientField`, #156).
- 확인하지 못한 것: 공개 키·에이전트 인증, 점프 서버를 거치는 실제 연결, 처음 보는 호스트 키의 확인 질문(이번에는 질문 없이 연결됨, 기본 구현 SSHJ).
  (2026-11-08 아래 "확인 (2026-11-08, SSH 호스트 키)"에서 점프 서버 연결과 호스트 키 질문을 확인함. 질문이 없던 원인은 위 "SSH 호스트 키 확인")
- 회귀 테스트는 실행하지 않았다(코드 변경 없음).

### 확인 (2026-11-08, SSH 호스트 키, `chromite/followups-5`)

이 브랜치 빌드의 앱 한 벌(개인 `CHROMITE_DATA`·작업 공간, 한국어, known_hosts는 작업 공간 설정 `SSH2HOME`으로 scratch 폴더)에 붙인 시험 코드가
연결 편집 대화상자의 SSH 탭과 단추를 직접 눌렀다(화면 입력 없음). SSH 서버는 일회용 Docker 컨테이너 2개(`debian:bookworm-slim` + OpenSSH 9.2p1, 같은 Docker 네트워크):
A(점프 서버) `127.0.0.1:52322`, B(대상) `127.0.0.1:52323`이자 A에서 본 `chr-fu5-ssh-b:22`. DB는 공용 PostgreSQL 17(B에서 본 `host.docker.internal:55432`).
known_hosts는 시험마다 비우거나 서버 키를 다시 만들어(`ssh-keygen -A`) "바뀐 키"를 만들었다.

| 경우 | 결과 |
|---|---|
| 직접 B(`127.0.0.1:52323`), 처음 보는 키, 터널 테스트 | "호스트 키 확인: 호스트 [127.0.0.1]:52323의 진위를 확인할 수 없습니다. ssh-ed25519 키 지문은 SHA256:<B의 지문>입니다. 계속 연결할까요?", 기본 단추 "아니오". 서버의 `ssh-keygen -l` 지문과 같음 |
| → 아니오 | "SSH 터널을 열지 못했습니다 … HOST_KEY_NOT_VERIFIABLE", known_hosts 파일 없음(아무것도 쓰지 않음) |
| 다시 테스트 → 예 | 경고 "[127.0.0.1]:52323(ssh-ed25519)을(를) 알려진 호스트 목록에 영구히 추가했습니다." → 터널 열림. known_hosts에 `[127.0.0.1]:52323 ssh-ed25519` |
| 다시 테스트, 저장 → 연결 | 질문 없이 열림, 연결됨 |
| B의 키를 다시 만듦 → 터널 테스트 | 경고 "원격 호스트의 식별 정보가 바뀌었습니다 … 키의 지문은 SHA256:<B의 새 지문>입니다. 연결하지 않았습니다 …" → 실패. 저장된 연결의 연결도 같은 경고 뒤 "Error initializing tunnel" |
| 점프 A → B(`chr-fu5-ssh-b:22`), known_hosts 비움 | A 질문([127.0.0.1]:52322, A의 지문) → 예 → B 질문 "호스트 chr-fu5-ssh-b의 진위를 … SHA256:<B의 새 지문>" → 아니오: 실패, known_hosts에 A만 |
| 다시 테스트 → B 예 | 터널 열림, known_hosts에 `chr-fu5-ssh-b` 추가. 다음 테스트는 질문 없음, 저장 → 연결됨 |
| B의 키를 다시 만듦 → 연결 | 바뀐 키 경고 → "Error initializing tunnel"(HOST_KEY_NOT_VERIFIABLE) |
| 구현 JSch, 같은 점프(B 키는 바뀐 상태) | A 질문("127.0.0.1", 포트 없는 별칭) → 예 → "WARNING: REMOTE HOST IDENTIFICATION HAS CHANGED! … sent by the remote host chr-fu5-ssh-b" → 아니오: "HostKey has been changed: chr-fu5-ssh-b" |
| "호스트 키 확인 건너뛰기" 켬, B 키 바뀐 상태 | 질문 없이 열림(사용자가 고른 대로) |

- 고치기 전의 동작은 `chromite/followups-4` 확인(위 표, 127.0.0.1의 서버가 질문 없이 연결됨)으로 갈음했다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: 모든 SSH 터널(직접·점프 서버·공유 터널·터널 테스트)의 호스트 키 확인,
  `127.0.0.1`·`localhost`의 SSH 서버를 쓰던 연결(이제 처음 한 번 묻는다).

### 확인 (2026-11-11, 데이터베이스 목록, `chromite/conn-db-list`)

Docker가 멈춰 있어 공용 시험 DB 대신 이 브랜치의 일회용 서버(로컬 PostgreSQL 17 `127.0.0.1:55493`, MariaDB 11.8 `127.0.0.1:53393`)로 확인했다.
앱 안 시험 에이전트(Swing 객체, OS 입력 없음), 150%, 한국어.

| 경우 | 결과 |
|---|---|
| PostgreSQL, postgres, 칸 비움 → 펼침 | 칸 아래 도넛 + "데이터베이스 목록을 불러오는 중", 약 0.8초 뒤 목록 `chr_conn_db_list_a, chr_conn_db_list_b, postgres, template1`이 펼쳐짐. 다시 펼치면 연결하지 않고 바로 보임 |
| 목록에서 고름 / 직접 입력 | 고른 이름이 칸의 글이 됨, 직접 입력한 글도 그대로 |
| CONNECT 권한 없는 DB(`chr_limited`) | `chr_conn_db_list_b`(CONNECT 회수)가 빠짐 |
| 잘못된 비밀번호(칸에 `mydb` 입력) | 칸 아래 빨간 글 "데이터베이스 목록을 불러오지 못했습니다: FATAL: password authentication failed for user "postgres"", 대화상자 그대로 |
| 닿지 않는 호스트(`10.255.255.1`) | 약 20초 동안 도넛, 그 뒤 "… 연결 시도가 시간 초과되었습니다." |
| 암호 저장 끔 + 암호 비움 | 인증 대화상자가 그 자리에서 뜸(저장 확인란 없음) → 입력하면 목록, 취소하면 아무 문구 없음. 칸의 `nosuchdb`는 목록 읽기를 막지 않음 |
| MariaDB root / 권한 하나뿐인 로그인 | 7개 전부 / `chr_conn_db_list_a, information_schema, test`. 도구 설명은 "비워 두면 로그인의 기본 데이터베이스" 문구 포함 |
| 프록시 탭(일회용 SOCKS5) | 프록시 기록에 `CONNECT 127.0.0.1:55493`, 목록 읽힘. 다만 약 100초, 프록시 연결 1044번. 2026-11-12에 원인을 찾음: 저장하지 않은 프록시 설정에서 목록을 끝없이 다시 읽은 것(앱 변경 #77, 위 "끝없이 다시 읽던 것", 아래 "확인 (2026-11-12, 목록 다시 읽기 고리)") |
| SSH 탭(닿지 않는 `127.0.0.1:2`) | "… Connection refused", 도구 설명 "Error initializing tunnel / Error establishing SSHJ tunnel" = 목록이 SSH 설정을 따름 |
| 목록을 읽은 뒤 서버 세션 | PostgreSQL `pg_stat_activity`, MariaDB processlist 모두 앱 세션 0 |

SQL Server(`sys.databases` 질의)는 Docker가 멈춰 확인하지 못했다(다시 확인 예정).

### 확인 (2026-11-12, 목록 다시 읽기 고리, `chromite/conn-dblist-loop`)

GCP 시험 VM의 SQL Server 2022에 이 확인만 쓰는 로그인 `chr_conn_dblist_loop`(DB `chr_conn_dblist_loop`, 확인 뒤 삭제)을 만들고, 그 로그인의
로그인 성공·실패를 서버의 확장 이벤트 세션(같은 이름, 그 로그인만 거름, 확인 뒤 삭제)으로 셌다. 프록시는 `ssh -D`(SOCKS5), SSH는 일회용
`chromite-test-sshd`(VM 루프백만, 확인 뒤 삭제). 앱 안 시험 에이전트, 한국어 150%. "전"은 devel 8b8eca369b 빌드, "후"는 이 브랜치 빌드.
수는 목록을 한 번 펼친 뒤 15~20초(고리일 때는 대화상자를 닫을 때까지) 동안 서버가 본 로그인이다.

| 경우 | 전 | 후 |
|---|---|---|
| 저장한 연결(핸들러 없음), 펼침 → 다시 펼침 | 1 → 0 | 1 → 0 |
| 프록시 켬(저장 안 함) | 20초에 53, 목록 안 펼쳐짐 | 1, 다시 펼침 0 |
| SSH 켬(저장 안 함, SSHJ) | 15초에 33(SSH 로그인 1, 세션을 같이 씀), 목록 안 펼쳐짐 | 1(SSH 1), 다시 펼침 0 |
| SSL 켬(저장 안 함, `mssql_ssl`) | 15초에 40 | 1, 다시 펼침 0 |
| 새 연결: 핸들러 없음 → 프록시 켬 | 1 → 15초에 40 | 1 → 1, 다시 펼침 0 |
| 잘못된 암호(이 로그인) | 실패 1, 빨간 줄, 다시 시도 없음 | 같음 |
| 암호 저장 끔 + 비움 → 질문 취소 | 0, 아무 문구 없음 | 같음 |
| 암호 질문 + 프록시 → 입력 / 다시 펼침 / 프록시 호스트 바꿈 → 입력 | (고리라 질문이 되풀이될 경로) | 1 / 0 / 1 |
| 서버 이름 바꿈(`localhost`) → 펼침 → 다시 펼침 | 1 → 0 | 1 → 0 |
| 저장한 프록시 연결 | (확인 안 함) | 1, 다시 펼침 0 |
| Test Connection(프록시) / Test Tunnel(SSHJ) | (확인 안 함) | 로그인 1 / SSH 로그인 1 |
| SSH JSch, 처음 보는 호스트 키 → 예 → known_hosts 만들기 예 | (확인 안 함) | 1, 다시 펼침 0 |

- MariaDB SSL(서버 인증서 확인 끔)도 펼침 1번에 읽기 1번, 다시 펼침 0(앱 쪽 작업 수로만 셈, `root`라 서버 수는 다른 작업과 섞임).
- 확인하지 못한 것: URL 방식(칸이 꺼지면 콤보도 꺼져 펼칠 수 없음, 코드로만), Kubernetes 등 다른 핸들러(Swing 탭이 없음), 실제 회사 프록시.

## 남긴 것

- 잠금 비밀번호를 정하거나 지우는 화면(SWT CE에도 없음, 소금 없는 MD5 형식).
- HTTP 프록시(모델에 구현 없음). 2026-11-08 점프 서버 목록 편집, 네트워크 프로필 편집·고르기, 셸 명령 편집, 비밀번호 바꾸기를 더함.
- 셸 명령 출력을 보는 프로세스 보기(SWT `ShellProcessView`, A-C11)와 승인 기록 관리 화면은 없다.
- 인증서 내용 붙여 넣기(분산 제품용 `.value` 속성).
- 인증 방식별 칸이 더 필요한 방식: 셸 명령 비밀번호, ClickHouse Cloud SSO/OIDC(인증 서비스 `UIServiceAuth` 구현도 없음).
- Oracle 클라이언트(OCI) 홈 선택, PostgreSQL SSL factory 목록 찾기, Snowflake의 Test 뒤 목록 채우기, Spanner Project·Instance·Database 칸(지금은 JDBC URL),
  CUBRID shard 칸(드라이버 속성 표로는 고칠 수 있음).
- 연결 색을 문서 탭에도 칠하기(지금은 상태 줄, Registered Servers, Object Explorer).
- 프로젝트 비밀 저장소 경로(`DBPProject.isUseSecretStorage`, 서버 제품용)는 데스크톱 프로젝트가 쓰지 않는다(늘 `false`). 이 경로의
  `DBWHandlerConfiguration.saveToSecret`는 처리기 서버의 "비밀번호 저장"이 꺼지면 사용자 이름, 점프 서버 비밀번호, 키 내용까지 모두 빼고,
  `DataSourceDescriptor.loadFromSecret`은 그 표시를 저장된 내용이 있는지로 정한다. 이 경로를 켜려면 두 곳을 함께 고쳐야 한다(결함 454에서 확인, 고치지 않음).
- 대상 SSH 호스트(접두어 없는 속성)는 인증 방식을 바꿔도 전 방식의 값(키 내용 `keyValue` 등)을 지우지 않는다. SSH 탭이 키 파일을 고르지 않으면 서버 제품이
  저장한 키 내용을 그대로 두는 데 이 값을 쓴다(키 파일 경로가 비면 키 내용을 읽음).

## 변경 이력

- 2026-11-08 연결별 제한과 연결 잠금(`chromite/model-ddl-fixes`, SWT 감사 B-C13): Connection Properties의 "제한"(`ConnectionRestrictionsDialog`),
  잠긴 연결의 잠금 비밀번호 확인, 제한만 바꾸면 다시 연결을 묻지 않음. "연결별 제한과 연결 잠금", "확인 (2026-11-08, 연결 제한)" 절.
- 2026-11-08 연결 도구(`chromite/p4-connection-tools`): 셸 명령 탭, SSH 점프 서버 편집, 네트워크 프로필 편집·고르기, 비밀번호 바꾸기 메뉴,
  Server name의 URL 호스트(BigQuery) 나누기 고침. "확인 (2026-11-08, 연결 도구)" 절.
- 2026-11-08 Oracle 세션 설정(NLS) 탭, 드라이버별 Options 탭 고리(`ConnectionDriverFields#getOptionsPage`).
- 2026-11-08 연결 칸 4순위(`chromite/p4-connection-fields`): 공급자 속성 선언(PostgreSQL·SQL Server·Oracle, 6절), ClickHouse SSL 탭, Databend·TiDB Lake SSL 탭,
  저장된 PostgreSQL 프록시 서비스 끄기, BigQuery·Snowflake·Spanner 인증 칸, BigQuery·Snowflake·HANA·Firebird Embedded·Mimer 주 양식 칸, 연결 설명,
  모두 칸으로 옮겨진 공급자 속성이면 Provider Properties 탭을 만들지 않음. "확인 (2026-11-08)" 절.
- 2026-11-07 비밀번호 저장 위치를 OS 보안 저장소로 고쳐 적음([credential-storage.md](credential-storage.md)).
- 2026-11-06 최초 작성: 인증 방식별 칸, 네트워크 핸들러 탭(SSH, Proxy, SSL), SQL Server·Oracle 주 양식 칸, 연결 색, 연결 직후 SQL, Test Connection 결과.
- 2026-11-06 SSH 터널 로컬 포트를 루프백에서만 열도록 모델 수정(빈 포트 시험과 JSch의 빈 주소가 0.0.0.0에서 들음). "SSH 터널의 로컬 주소" 절 추가.
- 2026-11-06 Object Explorer 연결 노드 바탕을 이름 알약(`ConnectionPill`, Registered Servers와 같음)으로 바꿈. [swing-registered-servers.md](swing-registered-servers.md) "연결 색 알약".
- 2026-11-06 연결 색 위 글자가 읽히지 않으면 대비 색(상태 줄, 알약). 남긴 것에서 해당 항목 삭제.
- 2026-11-08 실제 SSH 서버(일회용 Docker OpenSSH)로 터널 테스트·연결 테스트·저장·다시 열기·연결 확인(`chromite/followups-4`, 위 "확인 (2026-11-08, 실제 SSH 서버, 후속 "확인 작업")").
- 2026-11-08 후속 29 a(`chromite/followups-5`): 호스트 키 확인을 끄지 않은 연결이 `127.0.0.1`의 서버와 점프 서버 뒤의 서버를 키 확인 없이 받아들이던 것
  (`KnownHostsVerifier`의 localhost 예외, 점프 세션이 서버 이름을 잃음). 키 이름(`SSHHostConfiguration.hostKeyHostname`), SHA-256 지문, JSch 별칭,
  SSHJ 질문의 한국어. 위 "SSH 호스트 키 확인", "확인 (2026-11-08, SSH 호스트 키)".
- 2026-11-11 URL 방식으로 저장하면 주소를 URL에서 읽음(앱 변경 #41, `chromite/servers-tree`): 꺼진 주소 칸의 자리 값(`localhost`, 마지막 서버)이 호스트로 저장돼 등록된 서버에 localhost로 보이던 것. 위 "URL 방식 연결의 주소"
- 2026-11-11 앱 변경 39(`chromite/conn-db-list`): SQL Server·PostgreSQL·MySQL·MariaDB의 Database 칸을 서버 목록에서 고르는 편집 가능한 콤보로
  (`ConnectionDatabaseList`, 모델 `ServerDatabaseNames`). 진행 표시는 도넛 스피너(`DonutSpinner`, 앱 변경 60). 위 "데이터베이스 목록에서 고르기", "확인 (2026-11-11, 데이터베이스 목록)".
- 2026-11-12 데이터베이스 목록의 스피너를 `DonutSpinner`에서 상태 표시줄과 같은 `SpinnerIcon.createLabel`로, `DonutSpinner` 삭제(앱 변경 #60, `chromite/small-fixes-r2`).
- 2026-11-12 데이터베이스 목록의 스피너를 칸 아래 줄에서 칸 안으로: 읽는 동안 대화상자가 커졌다 줄던 것(앱 변경 #71 c, `chromite/visual-recheck-fixes`).
  위 "데이터베이스 목록에서 고르기". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 저장하지 않은 SSH·프록시·SSL 설정(새 연결 포함)에서 데이터베이스 목록이 끝없이 다시 읽으며 서버에 로그인하던 것(앱 변경 #77,
  `chromite/conn-dblist-loop`): 비교에서 핸들러 설정의 주인을 빼고, 읽은 뒤 목록을 펼칠 때는 읽기를 요청하지 않음. 2026-11-11 "남긴 것"의
  프록시 느림(1044번)이 이 고리였다. 위 "끝없이 다시 읽던 것", "확인 (2026-11-12, 목록 다시 읽기 고리)". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 Test Connection 결과에서 Oracle 제품 이름이 두 번 나오던 것(앱 변경 #81, `ConnectionTestJob`). 위 "5. Test Connection".
- 2026-11-12 MySQL·MariaDB SSL에서 서버 인증서 확인이 켜져 있고 CA 인증서가 없을 때 무엇을 바꿀지 알리는 오류(앱 변경 #81). 위 "SSL".
- 2026-11-16 Oracle TNS 연결이 localhost(또는 이 드라이버로 마지막에 쓴 서버)로 저장·표시되던 것(앱 변경 #135, `chromite/oracle-tns-localhost`): 숨은 주소 줄의
  자리 값을 저장하지 않고 서버 기록에도 넣지 않음, 서버를 보이는 곳이 `QueryStatusLine.describeAddress`로 TNS 연결의 네트워크 별칭을 보임(이미 저장된 연결도),
  에이전트 `getConnectionInfo`는 TNS 연결의 호스트·포트를 내지 않음. 위 "Oracle TNS 연결". 회귀 테스트는 실행하지 않았다.
- 2026-11-16 2차(같은 브랜치, 사용자 "개체탐색기도 당연히 수정해야 한다"): 연결이 가리키는 서버의 출처를 모델 공급자의 `getConnectionAddress` 하나로,
  Properties 창 Address도 TNS 연결은 별칭. Swing의 `ConnectionDriverFields.isGenericAddressUsed(DBPDataSourceContainer)`와 에이전트 번들의 `ext.oracle`
  의존을 지움, 에이전트는 `address` 한 칸. 위 "Properties 창과 출처 하나로". 회귀 테스트는 실행하지 않았다.
- 2026-11-22 Oracle "메타데이터 최적화 버전"이 비었을 때 23ai 이상은 11.2.0.4(앱 변경 #162, `chromite/oracle-getddl-23ai`): 설명 글(영어·한국어)과 위 "6. 공급자 속성 선언" 표.
  이유와 사실 표는 [model-fixes.md](model-fixes.md) #30.
- 2026-11-28 Options 탭의 양식(연결 속성, Oracle 세션 설정, 셸 명령)이 휠 한 칸에 3px만 움직이던 문제: 휠 단위 기본값을 스크롤 창 UI 한 곳에서 줌,
  네트워크 핸들러 탭이 막대에 주던 16은 지움(VOC 192, `chromite/connection-dialog-scroll`,
  [swing-options.md](swing-options.md) "스크롤 단위 기본값 (VOC 192)"). 회귀 테스트는 실행하지 않았다.
- 2026-12-01 연결 편집에서 사용자 지정 색만 바꾸거나 끄면 저장되지 않던 것(앱 변경 201, `chromite/connection-color-apply`): 모델의 설정 비교가 색을 보지 않아
  `ConnectionDialog.save`가 "바뀐 것 없음"으로 대화상자를 닫았다. 색을 더한 비교(`ConnectionDialog.equalSettings`)로 저장하고, 다시 연결은 묻지 않음.
  새 연결과, 다른 설정과 함께 바꾼 색은 전부터 저장되었다. 위 "4. 일반 설정". 회귀 테스트는 실행하지 않았다.
- 2026-12-06 Bootstrap queries 설명에 읽기 전용 연결의 거절을 더함(앱 변경 284, `chromite/readonly-bootstrap-queries`). 위 "4. 일반 설정",
  [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "시작 쿼리의 읽기 전용 거절". 회귀 테스트는 실행하지 않았다.
- 2026-12-12 부르는 곳이 없는 인증서 검증 끄기 코드를 지움(앱 변경 319, code scanning `java/insecure-trustmanager`, `chromite/remove-dead-trust-code`):
  `SSLHandlerTrustStoreImpl`의 `createTrustStoreSslContext`·`createTrustStoreSslSocketFactory`·`createNonValidatingSslSocketFactory`, `ssl.forceTls12` 상수,
  `CertificateGenHelper.NON_VALIDATING_TRUST_MANAGERS`, `SSLConstants.TLS_1_2_VERSION`. 연결 동작은 바뀌지 않는다. 위 "SSL". 회귀 테스트는 실행하지 않았다.
- 2026-12-14 확인 기록 두 개(2026-11-08)의 일회용 시험 컨테이너 값을 가림(앱 변경 342, 공개 저장소): 호스트 키 지문의 앞뒤 글자를 `<B의 지문>`, `<B의 새 지문>`으로,
  SSH 컨테이너에서 본 호스트의 Docker 내부 주소를 `<호스트의 Docker 내부 주소>`로. 같은 지문은 같은 자리 표시로 써서 결과(같은 지문이 다시 나옴)는 그대로.
- 2026-12-15 "개체 탐색기 보기" 절: Connection Properties의 보기 콤보와 Customize…(시스템·유틸리티 개체, 테이블과 뷰만, 폴더 숨기기, 합치기), 연결된 연결에서
  보기만 바꾸면 다시 연결하지 않고 트리를 새로 읽음(앱 변경 399, SWT 감사 B-C2, `chromite/port-connection-dialog-extras`). 회귀 테스트는 실행하지 않았다.
- 2026-12-16 "SSH 터널 목록" 절: Tools > SSH Tunnels… 대화상자(`SshTunnelsDialog`, SWT `SSHTunnelView`, 감사 C-53, P32·D7), 쓰는 연결을 연결 끊기 흐름으로
  끊는 터널 닫기, 남은 세션 닫기, 모델 `SSHSessionController`의 세션 읽기·닫기(앱 변경 428, `chromite/port-ssh-tunnel-list`). 회귀 테스트는 실행하지 않았다.
- 2026-12-16 같은 브랜치 검토 반영: 바뀐 것이 없으면 목록이 표·선택·접근성 이벤트를 내지 않음(바뀐 행만 알림), 연결 중인 연결이 쓰는 세션도 모델이
  닫기를 거절, 닫기 전 연결 목록 읽기도 읽는 사이 바뀜을 견딤. 위 "SSH 터널 목록"과 그 "확인". 회귀 테스트는 실행하지 않았다.
- 2026-12-16 "SSH 터널을 열다 실패할 때" 절: 쓰이는 로컬 포트로 연결이 끝나지 않던 것, 중간에 실패한 터널이 연 세션·포워드·로컬 포트를 남기던 것,
  실패한 SSHJ 로그인이 소켓을 남기던 것을 고침(결함 435, `chromite/ssh-tunnel-open-failures`). "남긴 것"의 해당 항목 삭제. 회귀 테스트는 실행하지 않았다.
- 2026-12-16 "SSH 터널 비밀번호를 물을 때" 절: "Save password"가 켜졌지만 비어 있는 SSH 비밀번호를 묻지 않고 실패하던 것, 네트워크 프로필의 SSH 질문에서
  저장을 고르면 연결 자신의 SSH 설정을 덮어쓰고 다음 연결도 묻던 것을 고침(결함 436, `chromite/ssh-profile-credential-prompt`). 회귀 테스트는 실행하지 않았다.
- 2026-12-17 "SSH 터널을 열다 실패할 때" 절: SSHJ 연결이 인사말을 보내지 않는 서버에서 끝나지 않고 취소도 안 되던 것, 빈 SSH 비밀번호로 로그인을 건너뛰어
  드라이버 시간 초과까지 멈추던 것을 고침(결함 439, 440, `chromite/ssh-connect-never-ends`). JSch 취소는 "남긴 것"에 적음. 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "SSH 터널 비밀번호를 물을 때" 절: 저장을 고르면 변수를 푼 실행용 사본을 저장해 SSH 설정과 DB 사용자 이름의 `${...}`가 값으로 바뀌던 것,
  점프 서버의 빈 비밀번호를 묻지 않던 것을 고침(질문에 서버를 보임). "SSH 터널을 열다 실패할 때" 절: JSch 연결 취소가 연결 시간 제한까지 기다리던 것,
  공유 세션의 포워드 닫기가 잠금 밖이던 것을 고침(결함 440, 446, `chromite/defect-440-ssh-credentials`). "남긴 것"의 JSch 취소 항목 삭제. 회귀 테스트는
  실행하지 않았다.
- 2026-12-19 "SSH 호스트 키 확인" 절: JSch가 22가 아닌 포트의 서버를 known_hosts에서 포트 없는 이름으로 찾고 적던 것을 OpenSSH·SSHJ와 같은
  `[호스트]:포트`로 고침(전의 "결정" 항목을 바꿈). "SSH 점프 서버"·"SSH 터널 비밀번호를 물을 때" 절: 점프 서버의 Remember password가 아무 일도
  하지 않던 것(늘 저장)을 고침, 표시 없는 예전 설정은 저장된 것으로 읽음(결함 450, `chromite/defect-450-ssh-followups`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "SSH 점프 서버" 절: 뺀 점프 서버의 속성과 저장된 비밀번호가 설정과 보안 저장소에 남던 것을 고침, 저장할 때 점프 서버 속성을 지우고 다시 씀
  (예전에 남은 값도 다음 저장에서 정리). "네트워크 프로필" 절: 전역 프로필 비밀이 처리기의 Remember password를 따르게 함. "남긴 것": 쓰지 않는 프로젝트 비밀
  저장소 경로, 대상 호스트의 전 인증 값(결함 454, `chromite/defect-454-ssh-stored-secrets`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "네트워크 프로필" 절: 다시 시작한 뒤 Network Profiles의 OK가 전역 프로필의 저장된 사용자 이름과 비밀번호를 지우던 것을 고침, 전역 프로필을
  읽을 때 비밀도 읽음(결함 455, `chromite/defect-455-global-profile-secrets`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "SSH 터널 비밀번호를 물을 때" 절: 다시 띄운 뒤 SSH 비밀번호 질문에 포트가 `22.0`처럼 보이고 다음 저장에서 설정 파일의 포트·수·시간이
  소수로 적히던 것을 고침. 핸들러 설정을 읽을 때 소수 없는 숫자를 정수로 읽음(`DataSourceParser`, 결함 456, `chromite/defect-456-ssh-port-decimal`).
  회귀 테스트는 실행하지 않았다.
- 2026-12-25 macOS·Linux의 새 연결에서 SQL Server "Windows 인증"을 빼고, 이미 쓰는 연결은 이유를 알리는 오류로 멈춤(결함 698,
  `chromite/defect-698-windows-auth-on-mac`). "운영체제에서 쓸 수 없는 인증 방식" 절. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Connect 대화상자의
  Authentication 목록, Windows가 아닌 곳의 SQL Server 연결).
- 2026-12-29 프로필이 없거나 읽지 못한 연결은 열리지 않고, 연결 설정이 그 이름을 지우지 않음(작업 1245, "네트워크 프로필"). 회귀 테스트는 실행하지 않았다
  (영향받을 수 있는 기능: 네트워크 프로필을 쓰는 연결, 연결 설정의 프로필 고르기).
- 2026-12-29 네트워크 탭이 없는 드라이버도 연결에 프로필 이름이 있으면 프로필 줄을 보임(작업 1266). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 사용자의 세션에서 바꾸는 비밀번호: 열린 트랜잭션을 먼저 묻고, 바꾼 뒤 바로 커밋. 실패한 변경의 비밀번호를 로그에 남기지 않음(작업 1309, `chromite/task-1309-change-password`). 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: 비밀번호 바꾸기 메뉴).
