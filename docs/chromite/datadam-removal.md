# DataDam 제거

## 목적

DataDam은 DBeaver Corp의 상용 클라우드 서비스(datadam.cloud)다. 팀 단위 데이터베이스 작업 공유·동기화, 팀 AI 서비스,
사설망 너머 데이터 소스 연결을 제공한다. DBeaver Community에는 이 서비스에 붙는 모델 번들과 API 의존 저장소가 들어 있었다.
Chromite는 이 연동을 저장소에서 모두 지운다.

## 결정 (2026-12-19 사용자 결정)

> 맞다. 그런기능이라면 통채로 빼는게 타당하다. 필요하면 나중에 우리가 독자적으로 만든다

- DataDam은 DBeaver Corp 계정과 서버(datadam.cloud)가 있어야 쓰는 기능이다. Chromite는 DBeaver Corp 서버에 의존하지 않는다
  ([telemetry.md](telemetry.md), [cdata-removal.md](cdata-removal.md)와 같은 이유).
- 제품에 들어간 적이 없다. `model.datadam`은 어떤 제품 피처에도 없었고, 테스트 피처만 그 테스트 플러그인을 넣었다.
  SWT의 `ui.datadam`은 2026-11-07 SWT 프런트엔드와 함께 이미 지웠다([swt-removal.md](swt-removal.md)).
- 팀 공유·동기화나 팀 AI 같은 기능이 필요해지면 DataDam을 다시 들이지 않고 Chromite가 따로 만든다.

## 지운 것

| 경로 | 파일 | 내용 |
|---|---|---|
| `plugins/com.seizia.chromite.model.datadam` | 61 | 데스크톱 SSO 로그인·토큰 저장(`DDDesktopTokenManager`, `DDKeyStore`, `DDSecretStorage`), DataDam REST·GraphQL 클라이언트, 프로젝트 동기화(`sync/`), Remote DAM WebSocket 세션(`rpc/`, `transport/`), DataDam MCP 함수, DataDam AI 엔진(`DDAIEngine`, 확장 `com.seizia.chromite.ai.engine`의 `datadam`), 확장 지점 `desktopRpcService`·`desktopMcpFunction`, `pluginService` 기여 |
| `test/com.seizia.chromite.model.datadam.test` | 24 | 위 번들의 단위 테스트 프래그먼트(`@Test` 128개, `@ParameterizedTest` 10개). `mvn package`에서는 실행되지 않던 OSGi 테스트다 |
| `deps/datadam-api` | 163 | upstream `dbeaver/datadam-api` 사본(커밋 `e1b28c3b4572cb29ddf0f04db1435fc51e835c45`): API 번들 `com.dbeaver.datadam.{dam.remote,dm,lm,mcp,share,sso}.api`와 그 안의 `com.dbeaver.messaging` 패키지, 집계 POM, 테스트 |

### 다른 파일에서 지운 참조

- `product/aggregate/pom.xml`: 모듈 `../../deps/datadam-api/apis`와 그 주석
- `plugins/pom.xml`: 모듈 `com.seizia.chromite.model.datadam`
- `test/pom.xml`: 모듈 `com.seizia.chromite.model.datadam.test`
- `features/com.seizia.chromite.test.feature/feature.xml`: 플러그인 `com.seizia.chromite.model.datadam.test`
- `osgi-app.properties`: IDEA 작업 공간 생성기의 번들 경로 `dbeaver/deps/datadam-api/apis`
- `tools/rename/rules.py`: DataDam만을 위한 이름 유지 규칙(`dbeaver-storage`, `dbeaver-desktop`, `dbeaver-com`,
  `dbeaver-project-file|revision`, `dbeaver.rpc.`, `dbeaver.mcp.`, `SCOPE_DBEAVER_STORAGE_FULL_ACCESS`). 이 값들은 지운 파일에만 있었다.
  `python tools/rename/gate.py`는 지운 뒤에도 통과한다.
- `NOTICE`: `datadam-api` 출처 항목과 그 테스트 파일 수정 메모
- `.github/codeql/codeql-config.yml`, `tools/build.sh`의 주석
- `plugins/com.seizia.chromite.model.ai/.../AIUtils.java`의 설계 주석(같은 보안 저장소 노드를 쓰는 예에서 DataDam을 뺌, 코드 변경 없음)

## 확인한 참조

지우기 전에 저장소의 추적 파일 전체(Java, `MANIFEST.MF`의 `Require-Bundle`·`Import-Package`, `plugin.xml` 확장 지점과 확장,
`.product`, 피처, POM, `.github/`, `tools/`(이름 변경 게이트, 릴리스 하네스), 대상 플랫폼, 스크립트, 문서)에서 `datadam`, `DataDam`,
`com.dbeaver.datadam`, `com.dbeaver.messaging`, `desktopRpcService`, `desktopMcpFunction`, `model.datadam`을 찾았다.

- 출하하는 번들 중 지운 번들이나 `com.dbeaver.datadam.*` 번들을 `Require-Bundle`·`Import-Package`로 쓰는 것은 없었다.
  `com.dbeaver.datadam.*`을 요구한 것은 `model.datadam`과 그 테스트뿐이다. `lm.api`, `dm.api`는 이미 아무도 쓰지 않았다(`lm.api`는
  지운 CData UI만 썼다).
- `model.datadam`이 선언한 확장 지점 두 개에 기여하는 곳은 그 번들 자신뿐이었다. 클래스 이름 문자열이나 리플렉션으로 DataDam 클래스를
  부르는 곳도 없었다. 제품 기능 `datadam`을 선언하는 `plugin.xml`도 없다(`DDProductConfig`만 그 이름을 물었다).
- `deps/dbeaver-common`은 `datadam-api`를 쓰지 않는다. `datadam-api`의 부모 POM이 `deps/dbeaver-common`이었을 뿐이다.
  `deps/dbeaver-common/root/pom.xml`의 속성 `datadam.api.version`은 upstream 그대로 둔다(읽는 곳이 없다).
- 릴리스 하네스, CI 워크플로, `.product`, 대상 플랫폼에는 DataDam 참조가 없었다.

## 사용자 데이터

`model.datadam`이 쓰던 저장 위치는 다음과 같다. 이 번들은 제품에 들어간 적이 없으므로 사용자 PC에 이 값이 만들어진 적이 없고,
옮기거나 지우는 코드는 두지 않는다.

- 환경설정 키: `datadam.desktop.sso.logged-in`, `datadam.mcp.desktop.enabled`, `datadam.mcp.enabled`
- 보안 저장소 노드 `datadam`(`DDSecretStorage`): `datadam.key-bundle`, `datadam.desktop.access-token`. AI 엔진 비밀 `datadam.token`
- 프로젝트 폴더의 동기화 연결 파일 `datadam-sync.json`

## 출하 번들에서 지운 DataDam 전용 공통 코드

출하하는 model, registry, model.ai 번들에 DataDam만 부르던 공통 코드가 남아 있었다. DataDam 번들을 지운 뒤에는 부르는 곳이 없었다.
2026-12-19 사용자 결정("권장대로 한다")으로 이것도 지웠다(작업 507). 팀 동기화 같은 독자 기능이 필요해지면 그때 새로 설계한다.

| 번들 | 지운 것 | 쓰던 곳 |
|---|---|---|
| model | 확장 지점 `com.seizia.chromite.syncUnit`(`plugin.xml`)과 `schema/com.seizia.chromite.syncUnit.exsd` | 기여는 registry의 `DataSourceSyncUnit` 하나 |
| model | 패키지 `com.seizia.chromite.model.sync` 7개 클래스(`DBPSyncRegistry`, `DBPSyncUnit`, `DBPFileSyncUnit`, `DBPSyncFiles`, `DBPSyncScope`, `DBPSyncSettings`, `DBPSyncTarget`)와 `MANIFEST.MF`의 `Export-Package` 항목 | DataDam 프로젝트 동기화(`DDProjectSyncContentAdapter`)만 단위 목록을 읽었다 |
| registry | `DataSourceSyncUnit`(프로젝트 연결 파일 `data-sources*.json`, `credentials-config*.json`, 프로젝트 설정을 올리고 내리던 단위), `plugin.xml`의 `syncUnit` 등록, 문구 `data_source_sync_unit_name`(영어, 한국어, 폴란드어) | 동기화 틀 |
| model.ai | `AISyncUnit`(등록하지 않은 채 남아 있던 AI 설정 단위), `plugin.xml`의 설명 주석, 문구 `ai_sync_unit_name`(영어, 폴란드어) | 없음 |
| model, registry | `DBPPlatform.getDeploymentId()`, `BasePlatformImpl.getDeploymentId()`, 클래스 `DeploymentId`(Java 환경 설정 노드 `com/seizia/chromite`의 `deploymentId`에 설치 ID를 만들어 두던 곳) | Remote DAM 세션 |
| model | `RuntimeUtils.getLocalMacAddress()`와 상수 `NULL_MAC_ADDRESS` | `DeploymentId`만 |
| model | `BaseWorkspaceImpl.getLocalHostId()`, `GeneralUtils.getProductUserAgent()`, `JSONUtils.parseJwtClaims()`, `DBPProject.isPasswordProtected()` | DataDam만 |

지우기 전에 Java, `plugin.xml`, `MANIFEST.MF`, `.exsd`, 테스트, 클래스 이름 문자열, 환경설정 키, 빌드·도구 파일에서 위 이름을 찾았다.
DataDam 삭제 커밋(#697)이 지운 코드가 위 메서드를 부른 유일한 곳이었고, `DataSourceSyncUnit`·`AISyncUnit` 말고는 동기화 패키지를 쓰는 곳이
없었다. 인터페이스 메서드(`getDeploymentId`, `isPasswordProtected`)를 구현하거나 재정의한 곳은 `BasePlatformImpl` 하나였다. 테스트에는 이
코드를 부르는 곳이 없었다. 위 코드는 모두 `plugins/` 아래에 있었고 `deps/`에는 없다.

남긴 것: `DBPProject.setProjectProperties()`와 `DBPDataSourceRegistry.refreshConfig()`는 `DataSourceSyncUnit`도 불렀지만 다른 곳에서도 쓴다
(`BaseProjectImpl.updateProject`, 탐색기 새로 고침 등).

### 사용자 데이터

- 환경설정 키 `datadam.sync.<단위 ID>`와 프로젝트 속성 `datadam.sync`: 값을 쓰는 `DBPSyncSettings.setEnabled`를 부르는 코드가 저장소에 없었다
  (SWT 프런트엔드를 지우기 전 트리에서도 DataDam이 `isEnabled`로 읽기만 했다). 사용자 PC에 만들어진 적이 없다.
- Java 환경 설정 `com/seizia/chromite`의 `deploymentId`: `getDeploymentId()`를 부르던 DataDam이 제품에 들어간 적이 없어 만들어진 적이 없다.
- 동기화 단위는 파일을 읽고 쓰기만 했고 따로 저장한 것이 없다. 옮기거나 지우는 코드는 두지 않는다.

## 확인 결과

- 전체 빌드 `mvn package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing`: BUILD SUCCESS, 모듈 146개 → 137개.
  빌드 중 실행되는 단위 테스트는 `org.jkiss.utils` 189개와 `com.dbeaver.rest.client` 2개만 남는다. 지운 테스트는 `datadam-api`의
  Maven 테스트(`dam.remote.api` 263, `sso.api` 131, `share.api` 8, `mcp.api` 3, 합계 405)다.
- 제품 `plugins/` 폴더: 지우기 전과 뒤의 번들 이름과 버전이 같다(Windows 145개, macOS 146개, 빌드 시각 한정자만 다름). DataDam 번들은
  지우기 전에도 들어 있지 않았다.
- 빌드한 앱을 빈 작업 공간으로 시작: 시작 로그에 번들 누락·해석 실패 오류가 없고 주 창이 열린다.
- `python tools/rename/gate.py`: ALL GATES PASSED.

공통 코드 삭제(작업 507) 뒤:

- 전체 빌드: BUILD SUCCESS, 모듈 137개 그대로, 단위 테스트 191개(`org.jkiss.utils` 189, `com.dbeaver.rest.client` 2) 통과.
- 빌드한 앱을 연결 없는 빈 작업 공간으로 시작: 시작 로그와 `.metadata/.log`에 확장 지점·클래스 누락 오류가 없다. 실행 중인 앱에서
  확장 지점 `com.seizia.chromite.syncUnit`과 `DBPSyncRegistry`·`DeploymentId` 클래스가 없음을 확인했다. Tools > Options를 열어 모든
  페이지를 한 번씩 고르고 닫았고, Object Explorer와 Registered Servers가 열린다.
- `python tools/rename/gate.py`: ALL GATES PASSED.

## upstream 대비 변경점

DBeaver Community의 `com.dbeaver.model.datadam`에 해당하는 번들, 그 테스트, 빌드 의존 저장소 `datadam-api`가 없다.
SWT의 `ui.datadam`은 SWT 프런트엔드 삭제 때 이미 없앴다.

## 변경 이력

- 2026-12-19 DataDam 제거(사용자 결정, 작업 505, `chromite/remove-505-datadam`): `model.datadam`, 그 테스트, `deps/datadam-api`와 빌드·피처·IDE·
  이름 변경 규칙의 참조를 지움. `NOTICE`, [build.md](build.md)와 DataDam을 있는 것으로 적은 문서를 고침. 회귀 테스트는 실행하지 않았다.
- 2026-12-19 `CLAUDE.md` 갱신(사용자 승인, 작업 506, `chromite/docs-506-claude-md-datadam`): 바꾸지 않는 외부 값 목록에서 "DataDam 범위"를 빼고,
  `deps/` 설명을 `dbeaver-common`만 있고 `datadam-api`는 뺐다로 고침.
- 2026-12-19 출하 번들의 DataDam 전용 공통 코드 삭제(사용자 결정, 작업 507, `chromite/remove-507-sync-framework`): 동기화 틀(확장 지점
  `syncUnit`, 패키지 `model.sync`, `DataSourceSyncUnit`, `AISyncUnit`), 설치 ID(`getDeploymentId`, `DeploymentId`, `getLocalMacAddress`),
  `getLocalHostId`, `getProductUserAgent`, `parseJwtClaims`, `isPasswordProtected`와 그 문구를 지움. "남긴 것과 이유"를 "출하 번들에서 지운
  DataDam 전용 공통 코드"로 바꿈. 회귀 테스트는 실행하지 않았다.
