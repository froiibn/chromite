# 복사한 드라이버

## 목적

Driver Manager에서 복사한 드라이버(**Copy…**)는 새 ID(GUID)를 받고, 무엇을 복사했는지 남기지 않았다. 그래서

- `drivers.xml`에 저장하지 않는 설정은 앱을 다시 시작하면 사라졌다: 연결 하나만 쓰기(ClickHouse, Snowflake), 드라이버 속성 쪽, URL로 연결하기, 공급자의 칸(SQL Server, Spanner), 기본 연결 속성(MySQL의
  `allowLoadLocalInfile=false`, `rewriteBatchedStatements=true`), 표시 기본값, 문서 링크, 아이콘, 분류.
- 드라이버 ID로 정하는 인증 방법(MotherDuck 토큰, ClickHouse Cloud SSO, libSQL 토큰)이 복사본에는 없었다.

이제 복사한 드라이버가 원본의 ID를 기억하고, 시작할 때 원본의 설정을 다시 받는다.

## 구조

| 위치 | 하는 일 |
|---|---|
| `DriverDescriptor.getSourceDriverId` | 원본인 기본 드라이버의 ID. 복사본을 복사해도 처음 원본의 ID다. 복사한 것이 아니면 빈 글 |
| `drivers.xml`의 `<driver copyOf="…">` | 그 ID. 사용자 드라이버에는 언제나 쓴다(복사한 것이 아니면 `copyOf=""`) |
| `DriverDescriptor.restoreFromSource` | `plugin.xml`에만 있는 설정을 원본에서 받는다. 드라이버를 모두 읽고 대체(`<replace>`)와 공급자 속성을 정한 뒤에 부른다(`DataSourceProviderRegistry.readDriversConfig`). 설정 가져오기도 부른다(`SettingsTransfer.loadDriver`) |
| `DBPDriver.matchesId` | 원본의 ID와 원본이 대체한 옛 ID에도 맞다. 인증 방법처럼 확장 포인트의 `<datasource driver="…">`가 이것으로 드라이버를 고른다 |

## 코드가 드라이버를 가리는 곳

드라이버의 ID를 직접 비교하던 곳은 `matchesId`로 묻는다. 복사본은 원본과 같은 URL, 속성, 화면을 쓴다.

| 드라이버 | 복사본에서 달랐던 것 |
|---|---|
| ClickHouse | SSL의 클라이언트 인증서와 키를 보내지 않음, `sslmode`를 소문자로 보냄 |
| Athena(이전 드라이버) | 버전 3의 이름으로 지역과 결과 위치(`Region`, `OutputLocation`)를 보냄 |
| MotherDuck | 드라이버 속성 목록을 읽을 때 토큰 없이 서버에 연결함 |
| Firebird Embedded | 라이브러리 폴더 칸이 없음 |
| SQL Server의 Azure, Babelfish | [sqlserver-server-kind.md](sqlserver-server-kind.md) |

`matchesId`는 드라이버가 대체한 옛 ID에도 맞다. 그래서 Spanner의 이전 드라이버를 가리는 곳은 ID를 직접 비교하는 대로 둔다. 공식 드라이버가 이전 드라이버를 대체해 이전 드라이버는 드라이버 관리자에 없고 복사할 수 없다.

## 결정

- **파일에 있는 것이 이긴다.** `drivers.xml`은 사용자가 바꿀 수 있는 설정을 모두 저장하므로, 원본에서는 파일에 없는 것만 받는다. 이름, 클래스, URL, 포트, 기본 데이터베이스와 사용자, 체크 상자, 라이브러리와 버전, 매개 변수는
  복사본의 것이다.
- **연결 속성은 복사본의 것을 모두 저장한다.** 전에는 원본의 기본값과 같은 속성을 쓰지 않아 다시 시작하면 사라졌다. 이제 파일에 없는 속성은 사용자가 지운 것이다. 이전 버전의 Chromite도 이 속성을 읽는다.
- **복사본은 원본의 새 버전을 따른다.** Chromite가 원본의 `plugin.xml` 설정을 바꾸면 복사본도 다음 시작부터 바뀐다. 파일에 저장된 설정은 그대로다.
- **회사 정책의 드라이버 규칙은 복사본에도 맞는다.** 규칙은 `*`를 쓰므로 `matchesId`가 아니라 복사본의 ID와 `getSourceDriverId`를 견준다([company-policy.md](company-policy.md) "연결 규칙이 맞는 것").
- **원본이 없거나 숨겨져 있을 때.** 사용자가 숨긴(Delete) 기본 드라이버에서도 설정을 받는다. 제품에 없는 ID면 디버그 로그를 남기고 저장된 설정만 쓴다. `copyOf`는 그대로 남아, 그 드라이버가 다시 생기면 받는다.
- **Reset to Defaults**는 전처럼 복사본에서 누를 수 없다. 복사본에는 기본값이 없다.

## 전에 복사한 드라이버

이전 버전이 쓴 파일에는 `copyOf`가 없다. 한 번, 같은 공급자에서 **클래스와 URL이 모두 같은 기본 드라이버가 정확히 하나**일 때만 그 드라이버의 복사본으로 본다. 드라이버마다 로그에 `is taken for a copy of`를 남기고, 다음에 드라이버를
저장할 때 `copyOf`를 쓴다.

- **짐작하지 않는 것:** 기본 드라이버 145개 가운데 29개는 클래스와 URL이 다른 드라이버와 같다. PostgreSQL 계열 아홉 개, SQL Server의 Azure와 Babelfish, ClickHouse 두 개 등이다. 이들의 복사본과, 클래스나 URL을 고친 복사본은 전과 같다.
  원본의 설정이 필요하면 원본을 다시 복사한다.
- **연결 속성은 돌려주지 않는다.** 이전 파일로는 사라진 속성과 사용자가 지운 속성을 구별할 수 없고, 속성은 서버로 가는 연결을 바꾼다. 일부러 지운 속성은 지워진 채로 남는다. 원본의 속성을 다시 쓰려면 드라이버 편집 창의
  Connection properties에 더하거나 원본을 다시 복사한다.
- **직접 만든 드라이버**도 이전 버전에서 만들었고 클래스와 URL이 기본 드라이버와 같으면 복사본으로 본다. 이 버전에서 만든 드라이버는 `copyOf=""`라서 그렇지 않다.

저장된 연결이 달라지는 것(복사한 드라이버를 쓰는 연결):

| 드라이버 | 달라지는 것 | 그대로인 것 |
|---|---|---|
| MySQL | 드라이버 속성 쪽이 보인다. 날짜와 시각을 `yyyy-MM-dd HH:mm:ss`로, `DATETIME`을 드라이버의 글로 보인다(사용자가 정한 설정이 있으면 그것). 최대 행 수를 SQL로 제한한다 | 연결 속성, 인증 |
| Snowflake | 메타데이터와 쿼리가 연결 하나를 쓴다. 드라이버 속성 쪽이 보인다. 최대 행 수를 SQL로 제한한다 | 연결 속성, 매개 변수, 인증 |
| ClickHouse | 없음(클래스와 URL이 같은 드라이버가 둘이라 알아보지 못한다) | 모두 |
| MotherDuck, libSQL | 연결을 편집하면 토큰 인증이 보인다. 편집하지 않은 연결은 저장된 인증을 쓴다 | 저장된 연결 |

## 다른 버전, 다른 PC

- 이전 버전의 Chromite는 `copyOf`를 무시하고, 드라이버를 저장하면 지운다. 그 뒤 새 버전은 위 규칙으로 다시 알아본다.
- 설정 내보내기([settings-transfer.md](settings-transfer.md))의 파일은 `drivers.xml`과 같은 형식이라 `copyOf`가 함께 간다. 이전 버전이 내보낸 파일의 복사본도 위 규칙으로 알아본다.

## 확인

이전 빌드에서 기본 드라이버 17개를 복사하고(PostgreSQL, Greenplum, CockroachDB, SQL Server 셋, MySQL, MariaDB, Oracle, ClickHouse, Snowflake, Spanner, Athena, MotherDuck 등) 새 빌드로 열어, 원본과 항목마다 비교했다.
새 빌드에서 복사한 드라이버(복사본의 복사본, 속성을 지우거나 고친 것, URL과 라이브러리 버전을 고친 것 포함)는 다시 시작한 뒤에도 같았고, 빈 작업 공간으로 옮긴 뒤에도 같았다. 두 번째 가져오기는 바꿀 것이 없다고 했다.
전에 복사한 MariaDB, PostgreSQL, SQL Server 드라이버로 연결해 쿼리를 실행했다.

## 한계

- ClickHouse, Snowflake, Spanner, Athena, MotherDuck, libSQL은 서버가 없어 설정과 드라이버에 넘기는 URL·속성만 비교했다.
- 이전 버전에서 저장한 연결에는 복사본의 잘못된 URL이 들어 있을 수 있다(Athena). 연결을 편집하면 새로 만든다.
- ID를 직접 보는 곳 둘은 효과가 없어 그대로 두었다: PostgreSQL의 외부 데이터 래퍼 고르기(`FDWConfigDescriptor.matches`)는 부르는 곳이 없고, Agent의 `DbFamily`가 MariaDB를 ID로 가리는 것은 연결하기 전뿐이다(연결하면 서버에 묻는다).
- 이름이나 화면 설정을 드라이버마다 기억하는 곳(서버 기록, 대시보드 배치, 세션 관리자의 필터)은 복사본의 것을 따로 둔다.

## 변경 이력

- 2026-12-28: 회사 정책의 드라이버 규칙이 복사본에도 맞음(작업 1131). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 회사 정책이 있는 컴퓨터에서 복사한 드라이버를 쓰는 연결.
- 2026-12-28: 복사한 ClickHouse, Athena, MotherDuck, Firebird Embedded 드라이버가 원본처럼 움직임(작업 954, "코드가 드라이버를 가리는 곳"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이 네 DB의 연결과 연결 창.
- 2026-12-28: 처음 작성. 복사한 드라이버가 원본을 기억하고 원본의 설정을 다시 받음(작업 954). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 사용자 드라이버의 저장과 읽기, 복사한 드라이버를 쓰는 연결, 드라이버 설정 가져오기.
