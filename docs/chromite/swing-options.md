# Swing 옵션(Tools > Options)과 SWT 설정 페이지

## 목적

SWT 제품은 설정 페이지 62개(Window > Preferences, 연결별 속성 페이지)로 동작을 바꿨다. Swing 제품에는 그중 일부만 화면이 있었다
([swt-parity-audit.md](swt-parity-audit.md) 3순위 "설정 화면", [A-platform.md](swt-parity/A-platform.md) §6).
이 문서는 SWT가 바꾸게 해 준 설정 중 **Swing 제품에서 아직 효과가 있는 것**을 찾아 Swing에 자리를 주고, 효과가 없는 키는 화면을 만들지 않는다는 원칙과
키마다의 결과를 적는다.

## 판단 방법

1. 기준 SWT 소스(`263b8ddb45`, 삭제 직전)의 모든 설정 페이지 클래스(`PrefPage*`, `*PreferencePage*`, 67개)에서 참조하는 상수를 값으로 풀어 키 목록을 만들었다.
   상수를 쓰지 않는 페이지(Query Manager, Data Transfer 등)와 다른 클래스에 위임한 키는 감사 표의 키를 더했다.
2. 키마다 지금 작업 트리(`plugins/`)에서 그 키나 상수를 읽는 곳을 찾았다(정의와 기본값 설정은 뺌). 읽는 곳이 SWT 번들뿐이었으면 지금은 0개다.
3. 읽는 곳이 있어도 그 경로가 Swing에서 돌지 않으면(예: 절전 감지, 스마트 커밋) "효과 없음"으로 보고 이유를 적었다.
4. 효과 있는 키 중 1–3순위(트랜잭션, 연결 유형, SQL 실행)와 결과 형식·Oracle을 이번에 화면에 넣었다. 나머지는 "다음 작업"이다.
5. 2026-11-08: "다음 작업"의 1–4순위(연결별 값, 데이터 형식 프로필, Errors and Timeouts, Metadata)와 6순위(Client Identification)를 넣었다.
   키마다 지금 코드에서 읽는 곳을 다시 확인했다(아래 각 절의 표). 남은 키는 "다음 작업"에 그대로 적었다.
6. 2026-11-08 오후: "다음 작업"의 5순위와 7–13순위를 넣었다("남은 키 (2026-11-08 오후)"). 키마다 읽는 곳을 다시 찾아, Swing 경로에서
   돌지 않는 키 6개(폴더 자리 표시, PostgreSQL 데이터베이스 통계, 정렬 정책, 참조 값 설명 열, 단어 완성, 셸 명령 인증 허용)는 "효과 없음"으로 옮겼다.

## 결과 요약

| 상태 | 키 수 | 뜻 |
|---|---|---|
| 추가함 | 110 | Swing 화면을 만듦(2026-11-07 23키, 2026-11-08 Errors and Timeouts 5·Metadata 5·Client Identification 4·전역 라이브러리 1(Driver Manager), 오후 47키 중 46키. 2026-12-15 중첩 값 펼치기를 지움, SSL/TLS 디버그와 선호 IP 주소 2키, 알림 3키, 확인 질문 1키(접두어), 서식기 세부 설정 5키(들여쓰기 2키는 Swing 키), `@ai` 확인 규칙 4키, 문장 시간 제한과 커밋·롤백 뒤 알림 2키, 코드 편집 4키(따옴표·괄호 닫기, 접기), 대체 출력 폴더 1키를 더함. 2026-12-19 결과 표 표시 6키. 2026-12-20 모든 동의어 읽기를 지움. 2026-12-25 드라이버 파일 원본을 지움) |
| 이미 있음 | 6 | 전에 만든 Swing 화면이 같은 키를 씀 |
| 연결별 공급자 속성 | 7 | 연결 대화상자 Provider Properties 탭에서 이미 바꿀 수 있음 |
| 규칙상 두지 않음 | 5 | 스크립트 커밋 방식 2키, 오류 때 롤백, 취소가 안 될 때 세션 단위 취소: 트랜잭션 안전 규칙에 어긋남. Altibase 실행 계획 방식: 계획 보기가 문장을 실행함 |
| 다음 작업 | 5 | Swing이 읽지만 화면이 없는 키: 스마트 커밋 2키와 절전 때 닫기(아래 "다음 작업" 15), 참조 값 고르기가 읽는 `dictionary.max.rows`, 메타데이터용 별도 연결. 그 밖에는 정할 일만 남음(아래 "다음 작업": Altibase 실행 계획 방식 확인 절차, `postgresql.dd.*` 전역 기본값) |
| 효과 없음 | 186 | Swing에서 읽는 곳이 없거나 경로가 돌지 않거나 결과가 화면에 나오지 않음. 화면을 만들지 않음 |

키가 아닌 설정(연결 유형, 연결별 격리 수준, 템플릿, AI, 데이터 형식 프로필의 `dataformat.*` 키 등)은 아래 페이지별 표에 적었다.
2026-11-08부터 Query Execution, Query Results, Data Formats, Errors and Timeouts, Metadata, Client Identification, Oracle 페이지는 연결마다 다른 값을
둘 수 있다("연결별 설정"). 같은 날 오후에 Binary and LOB, Code Completion, Data Transfer, Altibase, CUBRID 페이지도 연결별 값을 갖게 했다.

## 이번에 만든 화면

### Options > Query Execution (`SqlExecutionOptionsPage`)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 문 구분 기호 | `script.sql.delimiter` | `SQLSyntaxManager.init` |
| 데이터베이스 자체 구분 기호 무시 | `script.sql.ignoreNativeDelimiter` | `SQLSyntaxManager.init`(GO 같은 배치 구분 기호도 꺼짐) |
| 빈 줄로 문 끝내기(자동 / 항상 / 사용 안 함) | `script.sql.delimiter.blank` | `SQLSyntaxManager.init` → `SQLScriptParser`. 실행(F5)은 스크립트 모드라 "자동"일 때만 빈 줄에서 나눈다. "항상"은 커서 위치의 문(자동완성)에만 적용된다(업스트림 규칙, `SQLScriptParser` 136행) |
| 보내기 전에 문 끝의 구분 기호 제거 | `script.sql.query.remove.trailing.delimiter` | `SQLScriptParser` |
| 이름 있는 매개 변수, 접두사 | `sql.parameter.enabled`, `sql.parameter.prefix` | `SQLSyntaxManager.init` |
| 이름 없는 매개 변수(?), 기호 | `sql.parameter.anonymous.enabled`, `sql.parameter.mark` | `SQLSyntaxManager.init` |
| 코드 블록 안의 매개 변수 | `sql.parameter.ddl.enabled` | `DefaultSQLQueryParameterParser` |
| 변수 | `sql.variables.enabled` | `SQLSyntaxManager.init` |
| 명령 접두사 | `sql.command.prefix` | `SQLSyntaxManager.init` |
| 오류가 나면: 스크립트 중지 / 그 문을 건너뛰고 계속 | `script.error.handling` | `SqlEditorPanel` → `SQLQueryExecuteJob.setErrorHandling` |
| 문장 시간 제한(초, 0 = 없음) | `statement.timeout` | `SqlEditorPanel.QueryHandler.getStatementTimeout` → `SQLQueryExecuteJob`(`setStatementTimeout`)(2026-12-15, 앱 변경 392, [transactions.md](transactions.md) "문장 시간 제한"). 걸린 문장은 다른 오류와 같고 열린 트랜잭션은 그대로다 |
| 쿼리 창 세션: 창마다(내장·단일 연결 DB 제외, 기본) / 항상 창마다 / 함께 씀 | `database.editor.separate.connection` | `QueryWindowContext.isSeparate`(2026-11-07, [transactions.md](transactions.md) "쿼리 창마다 별도 연결"). 연결 대화상자의 같은 키가 이긴다 |

- 쿼리 창은 실행할 때마다 파서 문맥을 새로 만든다(`SQLScriptBatches.createParserContext`). 그래서 다시 연결하지 않아도 다음 실행부터 적용된다.
- 값은 플랫폼 설정 저장소에 쓴다. 연결의 설정 저장소(`DataSourcePreferenceStore`)가 이것을 부모로 가지므로 연결별 값을 두지 않은 모든 연결에 적용된다.
  연결별로 다른 값은 연결 대화상자 Options > Settings > Query Execution에서 준다(2026-11-08, "연결별 설정"). 쿼리 창 세션은 연결 대화상자
  Connection Properties에 따로 있어 연결별 페이지에는 없다.
- 빈 칸은 기본값으로 되돌린다. 빈 접두사·기호는 모든 문을 매개 변수나 명령으로 보이게 만들기 때문이다.

#### 오류 처리와 트랜잭션 (고친 버그)

SWT의 오류 처리는 "멈추고 롤백"(기본) / "멈추고 커밋" / "무시"였다. 실행 엔진 기본값도 `STOP_ROLLBACK`이다.
Swing 쿼리 창은 이 값을 넘기지 않아 엔진 기본값을 썼고, 그래서 **수동 커밋 세션에서 스크립트가 오류로 멈추면 그 세션의 열린 트랜잭션을 묻지 않고 롤백했다**
(`SQLQueryExecuteJob` 스크립트 끝: `lastError != null`이고 `STOP_ROLLBACK`이면 `txnManager.rollback`). 오류 앞의 문장뿐 아니라 그 전에 실행해 둔 변경까지 사라진다.
트랜잭션 안전 규칙(조용히 커밋·롤백하지 않음)에 어긋난다.

- 고침: 쿼리 창이 엔진에 오류 처리를 직접 넘긴다(`SqlExecutionOptionsPage.getEngineErrorHandling`). 멈춤은 `STOP_COMMIT`을 넘긴다. 쿼리 창의 커밋 방식은 늘
  `NO_COMMIT`이라 엔진은 멈춘 스크립트 끝에서 커밋도 롤백도 하지 않는다. 무시는 `IGNORE`다(실패한 문장을 건너뛰고, 끝에서 커밋·롤백하지 않음).
- 그래서 화면에는 "멈춤"과 "건너뛰고 계속" 둘만 둔다. 저장 값은 SWT와 같은 이름(`STOP_ROLLBACK`, `IGNORE`)이고, `STOP_*`은 모두 멈춤으로 읽는다.
- 열린 트랜잭션은 쿼리 상태 줄에 보이고([idle-transactions.md](idle-transactions.md)) 사용자가 커밋하거나 롤백한다.
- 같은 엔진을 쓰는 예약 쿼리(`QueryScheduler`)는 실행마다 격리된 문맥을 열고 닫으므로 바꾸지 않았다.
- 범위 밖에서 확인한 것(고치지 않음): PostgreSQL은 트랜잭션 안에서 오류가 나면 서버가 그 트랜잭션을 중단 상태로 둔다. 그 뒤 문장이
  "current transaction is aborted"로 실패하면 모델의 실행 복구(`DBExecUtils.tryExecuteRecover`, `execute.recover.enabled` 기본 켬)가
  `InvalidateJob.invalidateTransaction`으로 묻지 않고 롤백한 뒤 다시 실행한다. 서버에서 이미 커밋할 수 없는 트랜잭션이라 잃는 데이터는 없지만 알림 없이 끝난다.

### Options > Query Results (`ResultSetOptionsPage`)

2026-11-07에는 General 탭의 Query Results 절에 행을 더했다. 2026-11-08에 연결 대화상자에서 같은 페이지를 쓰려고 절 전체(Maximum rows, 날짜/시간
원본 형식, 저장 전 스크립트 표시 포함)를 Query Results 탭으로 옮겼다. 아래는 2026-11-07에 더한 행이다.

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| JDBC 가져오기 크기 사용 | `resultset.fetch.size` | `DBExecUtils.setStatementFetchSize`(문장마다) |
| 이진 값(텍스트 / 16진수 / Base64) | `resultset.binary.representation` | `DBValueFormatting.getBinaryPresentation` |
| 이진 값 길이(결과 표에 보이는 바이트 수) | `resultset.binary.stringMaxLength` | `DBValueFormatting.formatBinaryString`(UI 형식) |
| 숫자를 데이터베이스 형식으로 표시 | `resultset.format.numeric.native` | `DataSourceDescriptor.isUseNativeNumericFormat` |
| 숫자에 과학적 표기법 사용 | `resultset.format.numeric.scientific` | `DataSourceDescriptor.isUseScientificNumericFormat` |

결과 표는 가져올 때 값을 표시 글자로 바꿔 두므로(`ResultSetGridReceiver`) 다음 실행부터 보인다.
이진 값 표시 형식은 결과 표에서도 바꾼다: 이진·이진 LOB 칸의 오른쪽 클릭 "이진 표시 형식" › 텍스트 / 16진수 / Base64(SWT `BinaryFormatAction`).
메뉴의 표시는 값이 보이는 형식(연결 저장소가 읽는 값, 아래 "이진 값 표시 형식의 기본값")이다. 연결이 이진 표시 형식을 따로 두었거나 그 드라이버가
기본값을 두면(SQL Server) 그 연결 값을, 아니면 전체 값을 바꾸고 결과를 다시 읽는다. 다시 읽을 수 없는 결과(저장하지 않은 변경을 두기로 함,
읽는 중, 다시 실행할 쿼리 없음)는 상태 줄에 "쿼리를 다시 실행하면 보인다"고 알린다. 글자 LOB(CLOB)와 다른 형식의 칸에는 메뉴가 보이지 않는다.
16진수 형식에서 친 글자(열 필터 팝업, 저장한 필터 읽기, 데이터 가져오기. 이진 칸은 칸 편집기·값 패널로 글자를 넣지 않는다)는 앞에 `0x`·`0X`가 있어도 되고,
16진수 숫자가 아닌 글자나 홀수 개의 숫자는 받지 않는다(`BinaryFormatterHex.toBytes`). Base64 형식은 기본 문자만 받고 공백·줄바꿈은 건너뛰며, 끝 묶음은
`=`로 채워야 하고 끝이 아닌 `=`나 맞지 않는 개수는 받지 않는다(`BinaryFormatterBase64.toBytes`). 텍스트 형식은 글자 하나가 바이트 하나(ISO 8859-1)라 0xFF보다 큰
글자는 받지 않고, 제어 바이트를 공백으로 보여 칸 글자로 같은 바이트를 다시 만들 수 없다([swing-grid-column-filters.md](swing-grid-column-filters.md) "이진 값").

#### 이진 값 표시 형식의 기본값

SQL Server 연결은 이진 값(binary·varbinary·`rowversion`)을 16진수로 보이는 것이 기본값이다(사용자 결정 2026-12-19, 결함 500). 다른 데이터베이스는 텍스트다.
16진수는 Options와 결과 표 메뉴의 "16진수"(`BinaryFormatterHex`, 앞에 `0x`를 붙이지 않음)이고, 친 글자는 `0x`가 있어도 된다(위).

- 어디서: `ext.mssql` `plugin.xml`의 드라이버 기본값 `@chromite-default-resultset.binary.representation=hex`. 이 값은 JDBC 속성으로 가지 않고
  연결 설정 저장소의 기본값 층에 들어간다(`DataSourcePreferenceStore` 생성자, `DriverDescriptor`가 `@chromite-` 속성을 드라이버 속성에서 뺌).
  MySQL 등이 날짜 원본 형식 기본값을 두는 것과 같은 방법이다.
- 드라이버: `sqlserver` 공급자의 SQL Server·Azure SQL Server·Babelfish via TDS(모두 `SQLServerDataSource`)와, `mssql` 공급자의 SQL Server (Old driver, jTDS).
  대체된 옛 드라이버(`jtds`, `mssql_jdbc_*`)에는 두지 않는다: 그 연결은 읽을 때 대체 드라이버로 열린다(`DataSourceSerializerModern.getReplacementDriver`).
  같은 `mssql` 공급자의 Sybase·SAP ASE 드라이버에는 두지 않았다(다른 데이터베이스). 사용자가 만든 드라이버에는 기본값이 없다.
- 값을 찾는 순서(`SimplePreferenceStore.getString`):
  1. 연결의 값(연결 Settings 탭에서 Query Results 페이지를 켜고 고른 값, SQL Server 결과 표 메뉴에서 고른 값)
  2. Options > Query Results에 저장된 값(전역 저장소에 값이 있을 때, 곧 16진수·Base64)
  3. 드라이버 기본값(SQL Server 16진수)
  4. 모델 기본값(텍스트, `ModelPreferences`)
- Options에서 고른 텍스트는 저장되지 않는다: 전역 저장소는 기본값과 같은 값을 지운다(`BundlePreferenceStore.putString`). 그래서 전역 텍스트는 손대지 않은
  것과 같아 SQL Server는 16진수로 보인다. SQL Server를 텍스트로 보려면 그 연결의 결과 표 메뉴나 Query Results 페이지에서 텍스트를 고른다. 이 값은
  드라이버 기본값과 달라 연결 설정 파일에 저장된다(`DataSourceSerializerModern`은 기본값과 다른 값만 저장).
- Mimer는 연결할 때 16진수를 연결의 값으로 쓴다(`MimerDataSource`, 아래 "연결별 설정"). SQL Server는 그렇게 하지 않았다: 연결의 값은 전역 16진수·Base64보다
  앞서고, 연결에서 고른 텍스트는 모델 기본값과 같아 저장되지 않으므로 다시 시작한 뒤 다시 16진수가 된다.
- 결과 표의 "이진 표시 형식" 메뉴(`ResultSetViewerPanel.fillBinaryFormatMenu`, `getBinaryFormatStore`): 표시는 연결 저장소가 읽는 값이다. 드라이버
  기본값이 있는 연결(SQL Server)에서 고른 형식은 늘 그 연결에 쓴다. 전역 저장소는 텍스트를 담지 못해(위) 거기 쓰면 "텍스트"가 보이지 않기 때문이다.
  그래서 SQL Server에서 고른 형식은 그 연결에만 적용되고, 연결 Settings 탭의 Query Results 페이지가 켜진 채로 보인다. 드라이버 기본값이 없는 연결은
  전처럼 자기 값이 없으면 전체 값을 바꾼다.
  - SQL Server 메뉴에서 고른 16진수는 드라이버 기본값과 같아 연결 설정 파일에 저장되지 않는다. Options가 16진수·Base64일 때 SQL Server에서 16진수를
    고르면 다시 시작한 뒤 Options의 값을 따른다.
- 연결 Settings 탭에서 페이지를 끄면 페이지는 연결이 자기 값 없이 따르는 값(Options의 값, Options가 모델 기본값으로 둔 키는 드라이버 기본값)을 보인다
  (`ConnectionSettingsOverrides.getFollowedSettings`). SQL Server 연결의 Query Results 페이지는 Options가 텍스트이면 16진수를 보인다.

### Options > Connection Types (`ConnectionTypesPage`)

SWT `PrefPageConnectionTypes`의 Swing판이다. 지금까지 연결 유형은 기본값(개발·테스트·운영)으로만 있었고 고를 수만 있었다.

| 항목 | `DBPConnectionType` | 읽는 곳 |
|---|---|---|
| 이름, 설명 | `name`, `description` | 연결 대화상자 연결 유형 콤보 |
| 색, 다크 테마 색, 색 없음 | `colorLight`, `colorDark` | `ConnectionColors`(개체 탐색기·등록된 서버 알약, 쿼리 상태 줄) |
| 기본으로 자동 커밋 | `autocommit` | `DataSourceDescriptor.isDefaultAutoCommit`(연결이 자체 값을 정하지 않았을 때) |
| SQL 실행 확인 | `confirmExecute` | `SQLQueryExecuteJob`(읽기뿐임이 증명되지 않은 글, [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "읽기만 하는 글의 증명"), Chromite Agent 도구 정책 |
| 데이터 변경 확인 | `confirmDataChange` | `ResultSetGrid.isSavePreviewRequired` |
| 유휴 트랜잭션 알림, 시간(분) | `autoCloseTransactions`, `closeIdleTransactionPeriod` | `IdleTransactionMonitor`(연결이 자체 값을 정하지 않았을 때) |
| 조회만 한 트랜잭션은 문장이 끝나면 자동으로 끝내기(2026-11-09, 기본 꺼짐) | `autoEndReadOnlyTransactions`(Chromite가 더함) | `IdleTransactionMonitor.endReadOnlyAfterWork`([idle-transactions.md](idle-transactions.md) "조회만 한 트랜잭션 끝내기") |
| 유휴 연결 닫기, 시간(초) | `autoCloseConnections`, `closeIdleConnectionPeriod` | `DataSourceMonitorJob.getDisconnectTimeoutSeconds`, 새 연결의 기본값 |
| 세션이 차단되면 알림(기본 꺼짐), 차단 시간(초) | `alertBlockedSessions`, `blockedSessionsSeconds` | `BlockedSessionsCheck` ([server-alerts.md](server-alerts.md)) |
| 다른 세션의 트랜잭션이 오래 열려 있으면 알림(기본 꺼짐), 열려 있는 시간(분) | `alertLongTransactions`, `longTransactionsMinutes` | `LongTransactionsCheck` ([server-alerts.md](server-alerts.md)) |
| 서버의 세션이 한도에 가까우면 알림(기본 꺼짐), 한도의 비율(%) | `alertSessionLimit`, `sessionLimitPercent` | `SessionLimitCheck` ([server-alerts.md](server-alerts.md)) |
| 서버의 디스크 공간이 부족하면 알림(기본 꺼짐), 찬 비율(%) | `alertDiskSpace`, `diskSpacePercent` | `DiskSpaceCheck` ([server-alerts.md](server-alerts.md)) |
| 제한(데이터 편집, 구조 편집, 스크립트 실행, 데이터 가져오기) | `modifyPermission` | `hasModifyPermission`(DBExecUtils, 데이터 전송, `SqlExecutionSafety`) |
| 편집 제한 해제(2026-11-28, VOC 191) | 저장 값 없음: `confirmDataChange`와 `modifyPermission`의 데이터 편집·구조 편집·데이터 가져오기를 바꾸고 그 값에서 상태를 읽음 | 위 두 줄과 같음. 아래 "운영 연결의 편집 제한" |
| 쓰기 전에 연결 이름 입력(2026-12-26, 기본 꺼짐) | `typeNameBeforeWrites`(Chromite가 더함) | `ConnectionNameRow`, `SQLQueryExecuteJob`, Chromite Agent 도구 정책([production-protection.md](production-protection.md)). 편집 제한 해제는 이 값을 바꾸지 않음 |
| 쓰기 허용 시간(2026-12-26, 기본 꺼짐) | `writeHours`(Chromite가 더함) | `DBPWriteHours`를 부르는 곳: `SQLReadOnlyCheck`, `SwingPlatformUI`, 작업, Chromite Agent([production-protection.md](production-protection.md) "쓰기 허용 시간"). 편집 제한 해제는 이 값을 바꾸지 않음 |
| 새 연결을 읽기 전용으로(2026-12-26, 기본 꺼짐) | `newConnectionsReadOnly`(Chromite가 더함) | 새 연결의 연결 대화상자(`ConnectionSettingsPanel`). 편집 제한 해제는 이 값을 바꾸지 않음 |

- 회사 정책 파일이 정한 옵션은 정책의 값을 보이고 잠긴다. 정책에 있는 유형은 지울 수 없고, 저장은 사용자의 값만 쓴다([company-policy.md](company-policy.md)).
- 새로 만들기·삭제: 미리 정의된 세 유형은 지울 수 없다. 지운 유형을 쓰던 연결은 새 연결의 기본 유형(없으면 개발)으로 바뀌고 저장된다.
  지우기 전에 그 유형을 쓰는 연결 수와 바뀔 유형을 보여 주고 묻는다.
- 저장: OK에서 SWT `performOk`와 같은 순서로 원본에 옮기고 `DataSourceProviderRegistry.saveConnectionTypes`로 저장한다. 바뀐 유형을 쓰는 연결은
  `updateDataSources`로 다시 저장하고(지운 유형의 연결, `data-sources.json`의 유형 사본) 갱신 이벤트를 보내 색이 바로 다시 그려진다.
- **트랜잭션 안전**: 유형의 자동 커밋 기본값을 바꾸거나 유형을 지우면 연결의 실제 커밋 방식이 바뀔 수 있다. 저장 전에 연결된 연결마다 실제 값을 기억하고,
  바뀐 연결마다 `AutoCommitApplier`(연결 대화상자의 Auto-commit과 같은 경로, #80)로 열린 세션에 적용한다. 자동 커밋으로 바뀌는 세션에 커밋하지 않은 변경이
  있으면 커밋하고 적용 / 롤백하고 적용 / 취소를 묻는다. 취소하면 열린 세션은 그대로이고 다음 연결부터 적용된다. 질문은 한 연결씩 차례로 한다.
- 알려진 동작(업스트림과 같음, 고치지 않음): 저장하면 미리 정의된 유형의 이름도 그때의 화면 언어 글자로 저장된다(`saveConnectionTypes`의 `name`).
  그 뒤 다른 언어로 실행하면 저장할 때의 이름(예: 한국어 화면에서 "Development")이 보인다. 실행 확인 중 영어 화면에서 저장한 뒤 한국어로 실행해 확인했다.
- 두지 않은 것:
  - 스마트 커밋(`smartCommit`, `smartCommitRecover`): 2026-11-08부터 쿼리 창이 쓰므로 두 칸을 더했다([connection-lifecycle.md](connection-lifecycle.md) "스마트 커밋").
  - 유휴 트랜잭션 자동 롤백의 유형별 기본값: 자동 롤백은 사용자가 연결마다 켜는 것이 사용자 결정이다([idle-transactions.md](idle-transactions.md)). 유형에 두려면
    모델에 새 필드가 필요해 이번에는 하지 않았다.

#### 연결 유형 양식의 폭 (2026-12-26, 작업 737)

- 양식은 Options 페이지에 바로 있고 페이지의 스크롤(`OptionsDialog.PageView`, 폭은 늘 보이는 폭)이 함께 움직인다. 양식만 스크롤하는 칸을 따로 두지 않는다: 그런 칸은 양식을
  선호 폭(가장 긴 이름 + 칸)으로 두고 가로 스크롤이 없어서, 이름이 길면 카드의 오른쪽 테두리와 확인란이 잘린다. 영어는 여는 크기(1080×760)에서 12px, 가장 작은 크기(760×520)에서
  300px쯤 잘렸고 한국어도 가장 작은 크기에서 잘렸다. 다른 Options 페이지에는 그런 칸이 없다.
- 폭이 모자라면 왼쪽 유형 목록이 먼저 좁아진다(가장 좁게는 새로 만들기·삭제 단추의 폭). 목록에서는 설명 열이 줄고 이름 열은 그대로다. 양식은 다른 페이지처럼 칸을 이름 아래로
  내리고, 그래도 긴 이름은 "…"로 줄인다. 테두리와 확인란은 어느 폭에서도 보인다.

#### 운영 연결의 편집 제한 (2026-11-28, VOC 191, `chromite/production-edit-option`)

사용자 VOC: "운영db로 지정 시 편집이 안되는 문제이다. 주니어들이 사고칠까봐 막아둔게 오히려 시니어들에게는 불편한 점으로 다가가는것 같다.
옵션으로 해제할 수 있게 해야 한다". 사용자 결정: 해제하는 옵션을 두고 기본값은 지금처럼 제한한다.

**운영 유형이 개발 유형과 다르게 하는 것** (코드와 앱에서 확인, PostgreSQL 17·SQL Server 2022):

| 항목 | 종류 | 곳 | 정하는 값 | 사용자가 바꾸는 곳(전) |
|---|---|---|---|---|
| 결과 표 편집 저장 | 확인(저장 전 SQL 미리 보기) | `ResultSetGrid.isSavePreviewRequired`(`ResultSetGrid.java:1330`) | 유형 `confirmDataChange`(운영·테스트 켬) | Connection Types "데이터 변경 확인" |
| 결과 표 편집 | 막음(읽기 전용 "Data edit restricted") | `DBExecUtils.getResultSetReadOnlyStatus`(`DBExecUtils.java:1256`) | 유형·연결의 "데이터 편집 제한"(기본 유형은 모두 없음) | Connection Types 제한, 연결 대화상자 제한 |
| 테이블 디자이너 저장, 탐색기 만들기·지우기·이름 바꾸기, 속성 편집, 일정·보안 명령 | 막음("바꿀 수 없습니다") | `TableDesignSession.java:913`, `DBUtils.isReadOnly`(`DBUtils.java:2617`) → `ExplorerObjectCommands.java:907`, `NewObjectCommands.java:340`, `ObjectPropertyEdits.java:127`, `SchedulerCommands`, `SecurityCommands` | "구조 편집 제한"(기본 없음) | 위와 같음 |
| 데이터 가져오기 | 막음 | `DatabaseTransferConsumer.java:863`(가져오기), `DatabaseTransferUtils.java:819`(대상 테이블 만들기는 구조 편집) | "데이터 가져오기 제한"(기본 없음) | 위와 같음 |
| 쿼리 창에 쓴, 읽기뿐임이 증명되지 않은 글 | 확인(문장마다 예/아니요) | `SQLQueryExecuteJob.java:570` | 유형 `confirmExecute`(운영 켬) | Connection Types "SQL 실행 확인" |
| 예약 쿼리의, 읽기뿐임이 증명되지 않은 글 | 막음(확인할 사람이 없어 실행하지 않음) | `QueryScheduler.java:479` | `confirmExecute` | 위와 같음 |
| 쿼리 창 실행 전체 | 막음 | `SqlExecutionSafety.java:122` | "스크립트 실행 제한"(기본 없음) | Connection Types 제한, 연결 대화상자 제한 |
| 커밋 방식 | 수동 커밋(저장한 편집은 커밋할 때까지 열린 트랜잭션에 있음) | `DataSourceDescriptor.isDefaultAutoCommit`(`DataSourceDescriptor.java:552`) | 유형 `autocommit`(운영 끔), 연결의 자동 커밋 | Connection Types "기본으로 자동 커밋", 연결 대화상자 |
| 유휴 트랜잭션 알림 | 알림(운영 10분, 개발 30분) | `IdleTransactionMonitor.java:151` | 유형 `autoCloseTransactions`·기간 | Connection Types, 연결 대화상자 |
| Chromite Agent 쓰기 도구 | 막음(BLOCKED, "production connection") | `AIToolPolicy.isProduction`(`AIToolPolicy.java:206`, 유형 ID `prod` 또는 `confirmExecute`), `resolve`(`:274`) | 유형 ID와 `confirmExecute`, 연결별 Agent 규칙 | Options > Chromite Agent > 도구 정책(연결별 규칙) |
| Mimer SQL CASCADE 삭제 | 확인 | `MimerCascadeDropUtil.java:118` | `confirmExecute` | Connection Types "SQL 실행 확인" |
| 연결 알약 | 표시(테두리) | `ConnectionPill.java:93` | 유형 ID `prod` | 없음 |

읽기 전용 연결(연결 대화상자의 "읽기 전용")은 유형과 상관없는 연결의 값이라 표에 넣지 않았다. 기본 운영 유형에서 편집을 실제로 **막는** 것은 없고,
편집을 어렵게 하는 것은 저장 전 미리 보기, 문장마다 확인, 수동 커밋이다. 막힘은 관리자가 운영 유형(또는 연결)에 제한을 걸었을 때 생긴다.

**스위치**: Connection Types의 "제한" 절 맨 위 "편집 제한 해제"(Lift editing restrictions). 선택한 유형마다 보인다.

- 켜면 "데이터 변경 확인"과 데이터 편집·구조 편집·데이터 가져오기 제한을 끈다. 끄면 "데이터 변경 확인"을 다시 켠다(기본 테스트·운영 유형의 값).
  제한 상자는 그대로 둔다(기본 유형에는 제한이 없으므로 끄면 기본값으로 돌아간다). 저장은 페이지의 [저장]이다.
- 새 저장 값을 두지 않았다: 상태는 그 값들에서 읽는다(모두 꺼져 있으면 켜짐). 그래서 `connection-types.xml`, 연결의 유형 사본(`data-sources.json`),
  값을 읽는 곳이 바뀌지 않고, 같은 화면의 상자를 하나 바꾸면 스위치도 따라 바뀐다. 명령마다 새 값을 두지 말라는 결정(이미 있는 유형 값을 다시 씀)을 따랐다.
- 바꾸지 않는 것: "SQL 실행 확인"과 "스크립트 실행 제한"(쿼리 창에 사용자가 쓴 문장), 자동 커밋(트랜잭션 안전 규칙), Chromite Agent의 운영 연결 규칙
  (유형 ID `prod`로 판단하므로 스위치와 상관없이 막힘), 연결 대화상자에서 연결에 직접 정한 제한(유형보다 앞섬), 읽기 전용 연결.

확인(앱 안 시험 에이전트, 한국어 150%, PostgreSQL·SQL Server에 운영 유형 연결): 기본값에서 결과 표 저장은 미리 보기 뒤 수동 커밋, 문장 확인, 탐색기 삭제 질문.
관리자 제한(데이터·구조·가져오기)을 건 뒤 결과 표 "읽기 전용: Data edit restricted", 탐색기 삭제 "바꿀 수 없습니다", Agent BLOCKED. 스위치를 켜고 저장하면
`connection-types.xml`의 운영 유형이 `confirmDataChange="false"`, `modifyPermission` 없음이 되고 결과 표가 미리 보기 없이 저장(수동 커밋, 열린 트랜잭션),
탐색기 삭제는 보통 질문, 쿼리 창 UPDATE는 계속 확인, Agent는 계속 BLOCKED. 끄고 저장하면 `confirmDataChange="true"`로 돌아가고 미리 보기가 다시 나온다.
시험 편집은 모두 직접 롤백했다. 회귀 테스트는 실행하지 않았다.

### Options > Oracle (`OracleOptionsPage`)

| 항목 | 키(`OracleConstants`) | 읽는 곳 |
|---|---|---|
| 실행 계획 테이블(비우면 PLAN_TABLE, TOAD_PLAN_TABLE) | `oracle.explain.table` | `OracleDataSource.getPlanTableName`(연결마다 처음 한 번 찾고 기억 → 다시 연결한 뒤 적용) |
| 메시지 탭에 DBMS_OUTPUT 표시 | `oracle.dbms.output` | `OracleOutputReader.isServerOutputEnabled`(쿼리 창은 문장마다 이 값을 보고 읽음. 서버의 `DBMS_OUTPUT.ENABLE`·`DISABLE`은 세션을 열 때와, 값이 바뀐 뒤 쿼리 창 세션의 다음 문장 전에 함(2026-11-08, [swing-server-output.md](swing-server-output.md))) |
| 스크립트의 JDBC 이스케이프 처리 끄기 | `oracle.disable.script.escape` | `OracleSQLDialect.isDisableScriptEscapeProcessing` |
| 테이블의 ROWID 열 표시 | `oracle.support.rowid` | `OracleTable.hasRowIdPseudoAttribute` |

- 기본값(켜고 끄는 셋 모두 켬)은 Oracle 번들의 설정 초기화가 넣고, 초기화는 번들이 시작될 때 돈다. Oracle 연결을 아직 쓰지 않았으면 번들이 시작되지 않아 꺼짐으로 읽히므로,
  탭이 값을 읽기 전에 번들의 클래스를 불러 시작시킨다(지연 활성화).
- SWT Oracle 페이지의 동의어·시퀀스 메타데이터 검색, DATE를 DATE로 보이기는 공급자 속성이라 연결 대화상자 Provider Properties에서 이미 바꿀 수 있다.
- SWT Oracle 페이지의 "Read all synonyms"(`oracle.read.all.synonyms`)는 두지 않는다(사용자 결정 2026-12-20). 끄면 Java 클래스의 동의어에 형식과
  링크가 없을 뿐이었고(동의어는 늘 모두 읽음), 끄는 이유였던 속도는 동의어 목록 질의를 고친 뒤 남지 않았다. 동의어는 늘 켠 것처럼 읽는다
  ([oracle-schema-ddl.md](oracle-schema-ddl.md) "동의어 목록 질의"). 이미 저장된 값(전역 설정, 연결별 설정)은 옮기거나 지우지 않는다. 읽는 곳이 없고,
  연결 대화상자 Settings의 Oracle 페이지가 연결별 값을 가졌는지 볼 때도 세지 않는다.

### 연결 대화상자 > Connection Properties > 격리 수준

SWT `ConnectionPageInitialization`의 트랜잭션 격리 수준(`DBPConnectionBootstrap.defaultTransactionIsolation`, `JDBCExecutionContext.connect`가 세션을 열 때 적용).

- 목록: 연결되어 있으면 그 데이터베이스가 지원하는 수준(`getSupportedTransactionsIsolation`, "None" 제외), 연결되어 있지 않으면 JDBC 네 수준.
  SWT는 연결되어 있지 않으면 콤보를 껐다. Swing은 드라이버가 거부한 수준을 모델이 무시하므로(디버그 로그만) 연결 전에도 고를 수 있게 했다.
- 적용: 세션을 열 때만 적용된다. 연결된 연결에서 바꾸면 기존 "다시 연결할까요" 질문이 나오고, 다시 연결은 열린 트랜잭션을 먼저 묻는다
  (`ExitTransactionCheck.confirmDisconnect`, 트랜잭션 안전 규칙). 열린 세션에 바로 적용하지 않은 이유: JDBC는 트랜잭션 중 격리 수준 변경의 결과를 드라이버에 맡기고,
  SWT도 다시 연결로 적용했다.

## 연결별 설정 (2026-11-08)

SWT는 설정 페이지 중 일부(`TargetPrefPage`를 쓰는 페이지)를 연결의 속성 페이지로도 열어 "이 연결에만 다른 설정"을 줄 수 있었다. 값은 연결의 설정 저장소
(`DataSourcePreferenceStore`, 부모는 플랫폼 설정 저장소)에 들어가고 연결 설정 파일의 `custom-properties`로 저장된다. 모델은 아래 페이지의 키를 모두
**연결의 설정 저장소에서** 읽으므로(키마다 읽는 곳은 각 절의 표) 연결별 값이 실제로 효과가 있다.

### 구조

| 부분 | 클래스 | 하는 일 |
|---|---|---|
| 페이지 틀 | `SettingsPage` | 페이지의 키 목록(`getKeys`), 저장소에서 읽기(`load`), 쓰기(`save(Writer)`), 연결 값 지우기(`clear`), 다시 연결 필요 여부(`isAppliedWithoutReconnect`). Options와 연결 대화상자가 같은 클래스를 쓴다 |
| 쓰기 방식 | `SettingsPage.Writer` | 전역: 바뀐 값만 쓰고 바뀐 것이 있으면 저장. 연결별: 모든 값을 연결의 값으로 씀(전역과 같은 값도: 나중에 전역을 바꿔도 이 연결은 그대로). 빈 칸이 기본값인 글자(구분 기호, 매개 변수 접두사)는 연결이면 기본값 자체를 씀 |
| 연결 대화상자 탭 | `ConnectionSettingsOverrides` | Options > Settings 탭. 왼쪽 목록(Tools > Options와 같은 `JList` + `CardLayout`, 아래 "연결 Settings 탭의 페이지 목록 (#150)")에 페이지, 페이지마다 "이 연결에 다른 설정 사용" 확인란. 끄면 연결이 따르는 값(Options의 값, Options가 기본값인 키는 드라이버 기본값, "이진 값 표시 형식의 기본값")을 보이고 고칠 수 없음. 켠 페이지 목록에 확인 표시 |
| 페이지 | `SqlExecutionOptionsPage`, `ResultSetOptionsPage`, `ContentOptionsPage`, `DataFormatOptionsPage`, `ConnectionErrorsOptionsPage`, `MetadataOptionsPage`, `ClientIdentificationOptionsPage`, `CodeCompletionOptionsPage`, `DataTransferOptionsPage`, `OracleOptionsPage`·`AltibaseOptionsPage`·`CubridOptionsPage`(그 데이터베이스 연결만) | 아래 각 절 |
| 전역 저장소 | `SettingsPage.getGlobalStore` | 페이지의 전역 값이 있는 저장소. 기본은 플랫폼 저장소, Data Transfer는 데이터 전송 번들 저장소. Options의 OK와 연결 페이지를 끌 때 보이는 값이 이것을 쓴다 |
| 전역만 있는 페이지 | `ConnectionsOptionsPage`, `DriversOptionsPage`, `NavigatorOptionsPage`, `NotificationsOptionsPage`, `LogsOptionsPage`, `MimerOptionsPage` | 모델이 플랫폼 저장소에서만 읽는 키. 같은 틀(`SettingsPage`)을 쓰고 Options에만 넣음 |

- 처음 상태: 연결의 설정 저장소가 페이지의 키 중 하나라도 자기 값으로 가지면 켜짐(SWT `hasDataSourceSpecificOptions`와 같은 규칙).
- 저장: 켠 페이지는 모든 키를 연결의 값으로 쓰고, 끈 페이지는 연결의 값을 지운다(`setToDefault`). Test Connection의 임시 연결에도 같은 값이 들어간다.
- 다시 연결: 모델이 그 작업을 할 때마다 읽는 페이지(Query Execution, Query Results, Binary and LOB, Data Formats, Errors and Timeouts, Metadata,
  Code Completion, Data Transfer, Altibase, CUBRID)는 바꿔도 다시 연결을 묻지 않는다(`ConnectionSettingsPanel.getPreferencesAppliedWithoutReconnect`,
  쿼리 창 세션과 같은 처리). 세션을 열 때 읽거나 연결마다 기억하는 페이지(Client Identification, Oracle)는 기존 "다시 연결할까요" 질문을
  거치고, 다시 연결은 열린 트랜잭션을 먼저 묻는다(트랜잭션 안전 규칙).
- Options의 OK(2026-11-08, evening #33): 페이지마다 저장하다 한 페이지가 실패해도 나머지 페이지는 저장하고, 실패한 페이지를 "페이지: 오류" 줄로 한 번에 알린다
  (`OptionsDialog.applyStep`, 문구 `options_save_failed`). 전에는 예외가 OK 처리를 끊어 그 뒤 페이지가 말없이 저장되지 않았다.
- 트랜잭션: 이 페이지들의 키는 세션의 커밋 방식을 바꾸거나 세션을 닫지 않는다. 그런 키(오류 때 롤백, 세션 단위 취소)는 두지 않았다(아래 Errors and Timeouts).
- 알려진 동작(모델 직렬화, 고치지 않음): 연결 설정 파일에는 기본값과 다른 값만 저장된다(`DataSourceSerializerModern`, `getDefaultString`과 비교).
  전역 값을 바꾸지 않은 키에 연결이 기본값과 같은 값을 주면 저장되지 않아, 다시 열면 그 페이지의 확인란이 꺼져 보일 수 있다. 실제로 쓰는 값은 같다.
- Mimer 연결은 모델이 연결할 때 이진 값 표시 형식을 연결의 값으로 넣는다(`MimerDataSource`). 그래서 Mimer 연결은 Query Results 페이지가 켜진 채로 보인다.

### Options > Data Formats (`DataFormatOptionsPage`)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 로캘 | `dataformat.profile.language`, `.country`, `.variant` | `DataFormatterProfile.loadProfile`(값을 표시할 때마다 `createFormatter`가 다시 읽음) |
| 형식 종류별 속성(숫자: 묶음 기호·소수 자릿수·반올림 등, 날짜·시간·타임스탬프: 패턴·시간대) | `dataformat.type.<형식>.<속성>` | `DataFormatterProfile.getFormatterProperties` → 값 처리기(`JDBCNumberValueHandler`, `TemporalAccessorValueHandler`, `DateTimeCustomValueHandler` 등) |

- 형식 종류와 속성은 모델 확장점(`com.seizia.chromite.dataFormatter`)에 등록된 것을 그대로 보인다. 속성 표는 연결 속성 표(`ConnectionPropertiesTable`)를 쓰고,
  값을 바꾸면 견본이 바로 바뀐다. 패턴이 틀리면 견본 칸에 오류가 보인다.
- 속성의 기본값은 로캘마다 다르다(`DBDDataFormatterSample.getDefaultProperties`). 전역에 저장할 때는 기본값과 같은 값을 기본값으로 되돌린다.
- 로캘은 세 키를 직접 쓴다. 모델의 `saveProfile`은 저장소를 저장까지 하므로(연결이면 연결 설정 파일을 씀) 편집 중인 연결 사본에 쓰지 않으려고
  `DataFormatterProfile`의 로캘 키 상수를 공개로 바꿨다(모델 변경은 이것뿐).
- 두지 않은 것: 이름 있는 프로필(SWT Manage profiles, `dataformat-profiles.xml`)은 데이터 내보내기 작업 설정의 `formatterProfile`만 읽는다
  (`StreamConsumerSettings`). Swing 내보내기 화면은 프로필을 고르지 않아 화면을 만들지 않았다. 날짜·숫자 원본 형식과 과학적 표기 세 키는 Query Results에 있다.

### Options > Errors and Timeouts (`ConnectionErrorsOptionsPage`)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 연결 열기(ms, 0 = 드라이버 소켓 시간 제한까지) | `connection.open.timeout` | `JDBCDataSource.openConnection`, `DBUtils`(지연 인스턴스 연결) |
| 연결 닫기(ms) | `connection.close.timeout` | `JDBCDataSource.closeConnection` |
| 연결 확인(ms) | `connection.validation.timeout` | `JDBCExecutionContext.checkContextAlive`, `SSHTunnelImpl` |
| 연결이 끊기면 자동으로 다시 연결, 재시도 횟수 | `execute.recover.enabled`, `execute.recover.retryCount` | `DBExecUtils.tryExecuteRecover`. Chromite의 `TransactionRecoveryGuard`가 복구가 커밋하지 않은 변경을 버리게 되면 복구하지 않고 오류로 멈춘다([transactions.md](transactions.md) "오류 복구와 열린 트랜잭션") |

- 규칙상 두지 않음:
  - `query.rollback-on-error`(SWT "Rollback on error"): 문장이 실패하면 수동 커밋 세션의 트랜잭션을 묻지 않고 롤백했다(upstream `JDBCStatementImpl.handleExecuteError`).
  - `execute.cancel.checkTimeout`(SWT "Close connection after timeout"): 문장 취소가 듣지 않으면 시간 뒤 바깥 블록(세션)을 취소했다(upstream `AbstractJob` 취소 확인,
    `JDBCConnectionImpl.cancelBlock` → `JDBCDataSource.cancelCurrentExecution`: 일반 JDBC는 실행 스레드 인터럽트, PostgreSQL `cancelQuery`, Oracle `cancel`).
    인터럽트로 드라이버의 연결이 끊기면 열린 트랜잭션을 묻지 않고 잃는다.
- 두 키를 끄는 방법(2026-11-08, `chromite/safety-defaults`):
  - **모델이 읽지 않는다.** 두 키를 읽던 코드를 지웠다. 롤백 분기(`JDBCStatementImpl.handleExecuteError`)와 바깥 블록 취소(`AbstractJob.runBlockCanceler`의
    취소 확인 작업)가 없어, 취소는 늘 가장 안쪽 블록만 한다. 문장을 실행하는 중이면 문장이고, 문장 밖(결과 읽기, `DatabaseMetaData` 호출, 연결을 기다리며 문장을
    만드는 중)이면 세션이다. 세션 블록 취소는 지금도 `cancelCurrentExecution`으로 간다. 다만 그 세션(또는 문장)이 다른 세션의 문장 뒤에서 연결을 기다리는
    중이면 드라이버에 취소를 보내지 않는다(2026-11-22, [cancel-busy-connection.md](cancel-busy-connection.md)). 키 상수와 기본값(`ModelPreferences`)도 지웠다.
  - 시작할 때 값을 기본값으로 되돌리는 것만으로는 그 뒤의 설정 가져오기(#178), 연결 파일 가져오기, 손으로 고친 설정 파일이 다시 켤 수 있다. 읽는 코드를
    지우면 어느 경로로 들어온 값도 효과가 없어 이쪽을 골랐다. 두 기능 모두 Swing 화면이 없어 쓸 수 없었으므로 사용자에게 보이는 동작은 바뀌지 않는다
    (SWT에서 켜 둔 설정을 가져온 경우만 꺼진다).
  - **남은 값 정리**(`RemovedPreferences`, registry 번들): 효과는 없지만 설정 내보내기가 옮기거나 켜져 있다고 오해하지 않게 지운다. 지운 키마다 정보 로그를
    한 줄 남긴다(`Reset removed preference '<키>' (was '<값>')…`).
    - 전역: 플랫폼 설정 저장소(연결 설정 저장소의 부모, 두 키를 읽던 곳)에서 `BasePlatformImpl.initialize`가 지우고 저장한다.
    - 연결: `DataSourceSerializerModern`이 `data-sources*.json`의 `custom-properties`를 읽을 때 뺀다. 연결 파일 가져오기와 설정 가져오기의 연결도 같은 파서를
      거친다. 파일에서는 레지스트리가 그 연결 파일을 다음에 저장할 때 빠진다. 시작할 때 연결 파일을 다시 쓰지 않는 것은 Git에 둔 프로젝트 파일이
      사용자가 바꾸지 않았는데 바뀌지 않게 하려는 것이다. 그래서 저장되기 전까지는 파일을 읽을 때마다(시작할 때 두 번 읽음) 로그가 다시 남는다.
  - 확인(2026-11-08, 제품 빌드를 복사해 자기 작업 공간·데이터 폴더로 실행, 프로세스 안의 검사 코드, OS 입력 없음): 전역 설정 파일과 PostgreSQL·SQL Server
    연결 두 개의 `custom-properties`에 두 키를 넣고 시작 → 키마다 로그 한 줄, 전역 설정 파일에서 빠짐, 두 연결의 저장소에 남지 않음(같이 넣은 다른 키
    `resultset.maxrows`는 남음). 이어서 두 키를 실행 중에 연결 저장소에 다시 켜고(저장하지 않음) 수동 커밋 세션에서 INSERT 뒤 없는 표 SELECT로 오류를
    냄 → PostgreSQL 서버 상태 `idle in transaction (aborted)`(롤백하지 않음, 다음 문장은 25P02), SQL Server `@@TRANCOUNT` 1·같은 세션에서 행 1개·
    `sys.dm_exec_sessions.open_transaction_count` 1. 세션 단위 취소는 코드를 지운 것으로 확인했고 실행해 보지는 않았다.

### Options > Metadata (`MetadataOptionsPage`)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| DDL 문에 대소문자를 구분하는 이름 사용 | `database.meta.casesensitive` | `DBObjectNameCaseTransformer` |
| DDL에 추가 정보 넣기 | `database.meta.extra.ddl.info` | `DBStructUtils`, `PostgreUtils`·`PostgreTableManagerBase`·`PostgreViewBase`, `SQLServerBaseTableManager` |
| 서버 쪽 개체 필터 | `database.meta.server.side.filters` | `MySQLCatalog`(지원하는 데이터베이스만). 개체 탐색기를 새로 고치면 적용 |
| 비용이 큰 개체 속성 읽기(행 수, 크기) | `database.props.expensive` | `DataSourcePropertyFilter`(개체 목록 `ObjectListTable`, 속성) |
| 쿼리 창과 결과 표에서 테이블 정보를 읽지 않음 | `database.meta.disableAdditionalRead` | `DataSourceDescriptor.isExtraMetadataReadEnabled`(`DBExecUtils.bindAttributes`, `JDBCTable`, 자동완성), `SqlCompletionAnalysis` |

- SWT 같은 페이지의 "메타데이터용 별도 연결"(`database.meta.separate.connection`)은 두지 않았다. 바꾸는 화면이 없고, 저장된 값은 읽는다.

### Options > Client Identification (`ClientIdentificationOptionsPage`)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 클라이언트 애플리케이션 이름을 보내지 않음 | `database.meta.client.name.disable` | PostgreSQL, MySQL, SQL Server(두 공급자), Oracle, DB2(LUW·i·z/OS), HANA, Athena, 범용 JDBC 데이터 원본(연결할 때) |
| 사용자 지정 이름 사용, 이름(변수 `${context.name}`, `${context.id}`, 연결 변수) | `database.meta.client.name.override`, `database.meta.client.name.value` | `DBUtils.getClientApplicationName` |
| 연결 매개 변수의 변수 풀기 | `database.connect.processEnvVars` | `DataSourceDescriptor`(연결할 때 연결 정보의 `${...}`), `SQLiteExtensionSettings` |

- 세션을 열 때 읽으므로 연결된 연결의 값을 바꾸면 다시 연결을 묻는다.

## 남은 키 (2026-11-08 오후)

"다음 작업"의 5순위와 7–13순위를 만들었다. 키마다 지금 코드에서 읽는 곳을 다시 확인했고, 그 사이에 효과가 없어진 키나 Swing 경로에서 돌지 않는 키는
화면을 만들지 않았다(각 표 아래 "두지 않은 것").

### Options > Query Results: 읽기와 정렬 절 (5순위, `ResultSetOptionsPage`)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 행 수 제한을 SQL 문에 넣기(LIMIT, TOP) | `resultset.maxrows.sql` | `DBUtils`(실행할 때 쿼리 변환기 `RESULT_SET_LIMIT`) |
| 결과 표를 끝까지 내리면 행 더 읽기 | `resultset.autofetch.next.segment` | `ResultSetViewerPanel.isAutoFetchNextSegment` |
| 열 정렬: 모든 행을 읽지 않았으면 서버 / 항상 표 안 / 항상 서버 | `resultset.order.mode` | `ResultSetViewerPanel.isServerSideOrdering`(`OrderingStrategy`) |
| 필터할 때 쿼리를 감싸기 | `sql.query.filter.force.subselect` | `StandardSQLDialectQueryGenerator`, `SQLSemanticProcessor` |
| 레이블 대신 열 이름 표시 | `resultset.column.label.ignore` | `DBDAttributeBindingMeta.getLabel` → 결과 표 머리글(`ResultSetGridReceiver`), 열 도구 설명, 필터 요약 |

- 모두 연결의 설정 저장소에서 읽으므로 연결별 값이 있고, 다음 실행·정렬부터 적용된다(다시 연결 없음).
- **고친 버그**: 결과 표 머리글이 열의 레이블이 아니라 이름(`getColumnName`)을 썼다. MySQL·MariaDB 드라이버는 이름으로 원래 열 이름을 주므로
  `SELECT User AS my_user`의 머리글이 `User`였다(실행 확인, MariaDB 11). SWT 표처럼 레이블(없으면 이름)을 쓰게 고쳤다(`ResultSetGridReceiver`).
  그래서 "레이블 대신 열 이름 표시"가 머리글에도 효과가 있다. PostgreSQL 드라이버는 이름으로도 별칭을 주어 두 값이 같다.
- **고친 버그**: 끝까지 내리면 더 읽기는 연결 자신의 값만 보았다(`store.contains`가 연결 저장소 자신의 값만 봄). 그래서 Options에서 끄더라도 동작했다.
  기본값(켬)을 전역 저장소에 등록하고 연결 저장소로 읽게 바꿨다(`isAutoFetchNextSegment`).
- 열 정렬 위치와 #142(헤더 정렬이 쿼리의 ORDER BY를 바꿈): #142는 서버 정렬을 어떻게 만드는지(쿼리의 ORDER BY를 바꾸거나, 행을 고르는
  ORDER BY면 감싸서 정렬)만 바꾸고, 서버에서 정렬할지 표 안에서 정렬할지는 그대로 이 키로 정한다(`isServerSideOrdering`). 그래서 이 설정은
  #142와 함께 의미가 있다. 표 안 정렬은 읽은 행의 순서만 바꾸고 쿼리를 다시 보내지 않는다. 문구는 #142 전후 모두 맞게 "서버 정렬은 데이터베이스가
  정렬해서 쿼리를 다시 읽는다"로 썼다.
- 두지 않은 것:
  - `resultset.order.policy`(정렬 없을 때 기본 키로 정렬): `JDBCTable.readData`가 "항상 서버"이고 필터가 있으며 정렬이 없을 때만 읽는다.
    Swing 결과 표는 늘 쿼리 창 쿼리의 데이터 컨테이너로 읽고(`ResultSetGridReceiver`), 테이블 자체를 읽는 곳(내보내기·복사 생산자)은 필터를 넘기지 않는다.
    효과가 없다. #142의 "헤더 정렬이 ORDER BY를 바꿈"과도 관계가 없다.
  - `resultset.reference.value.description.column.patterns`: 사전(참조 값 고르기, `JDBCTable`의 사전 읽기)만 읽는다. Swing에 그 화면이 없다.
  - `resultset.transform.complex.type`(중첩 값(배열, 구조체)을 열로 펼쳐 보기, 기본 켬): 모델 변환기(`ComplexTypeAttributeTransformer`,
    `ArrayAttributeTransformer`, `MapAttributeTransformer`)가 읽어 결과를 묶을 때(`DBExecUtils.bindAttributes`) 열에 중첩 바인딩을 만든다.
    Swing 결과 표는 맨 위 바인딩만 열로 그리므로 켜도 꺼도 표가 같다(실행 확인, 아래 "중첩 값 확인란을 지움"). 사용자 결정(D22, 2026-12-15)으로
    확인란을 지웠고, 중첩 값을 열로 펼치는 표는 복합 형식을 쓰는 사용자가 생길 때 만든다.
    키와 기본값(켬)은 모델에 그대로 둔다. 변환기 말고도 BigQuery(`BQDataType.getDataKind`)가 이 키로 STRUCT·ARRAY·GEOGRAPHY 열의 자료형 종류를 정하기 때문이다.

#### 중첩 값 확인란을 지움 (2026-12-15, 앱 변경 370)

- 지운 것: Options > Query Results와 연결 대화상자 Options > Settings > Query Results의 확인란(`ResultSetOptionsPage`, 같은 페이지), 문구 키
  `results_transform_complex`(영어·한국어). 페이지의 `getKeys`에서도 뺐다.
- 실행 확인(지우기 전, PostgreSQL 17): `ARRAY[1,2,3]`, `ARRAY['a','b']`, `ROW(1,'x')`, 카탈로그 행(`pg_namespace`), 레코드 배열, 카탈로그 행 배열을
  리터럴과 카탈로그 SELECT로 읽었다. 켬이면 `ROW`·카탈로그 행·카탈로그 행 배열 열에 중첩 바인딩이 생기고 끔이면 없지만, 표의 열 6개, 머리글, 칸 글자,
  값 처리기는 두 경우가 같았다.
- 저장된 값: 전에 끈 사용자의 값(작업 공간 설정 파일, 연결의 `data-sources.json`)은 그대로 남고 모델이 전처럼 읽는다. 표는 전과 같고 오류도 없다(실행 확인).
  이제 화면에서 바꾸거나 지울 수 없다. 연결의 Query Results 덮어쓰기를 끄면 이 키의 연결 값은 지우지 않는다(`SettingsPage.clear`는 `getKeys`의 키만 지움).
  그래도 표에는 효과가 없고, 남는 차이는 BigQuery 연결의 자료형 종류뿐이다.

### Options > Query Results: 결과 표 표시 (2026-12-19, 앱 변경 452, `ResultSetOptionsPage`)

SWT Data Editor › Grid·Appearance 페이지의 표시 항목 중 Swing 결과 표에 효과가 있는 여섯 개를 "결과 표" 절로 옮겼다(B-R26).
읽는 곳은 `ResultSetDisplayOptions`다. 표를 만들 때 결과 연결의 설정 저장소(연결별 값이 없으면 전체 값)에서 한 번 읽으므로 다음 실행·정렬·다시 읽기부터 보인다.
연결별 값이 있다(같은 페이지의 `getKeys`).

| 항목 | 키 | 기본값 | 효과 |
|---|---|---|---|
| 한 행 걸러 배경색 | `resultset.show.oddRows` | 끔 | 둘째·넷째… 행 바탕을 `Chromite.Table.oddRowBackground`로. 바꾼 칸 색이 앞선다 |
| 고른 칸이 있는 행 강조 | `resultset.highlight.selectedRows` | 끔 | 고른 칸이 있는 행의 다른 칸 바탕을 `Chromite.Table.selectedRowBackground`로(바꾼 칸은 섞은 색) |
| 열 너비를 값에만 맞추기 | `resultset.calc.columnWidthByValues` | 끔 | 처음 너비와 열 너비 맞춤이 머리글 이름 대신 한 글자를 잰다(SWT처럼, 정렬·필터 아이콘 자리는 남음). 긴 이름은 머리글에서 줄임표 |
| 숫자 오른쪽 정렬 | `resultset.show.rightJustifyNumbers` | 켬 | 숫자 열의 칸 정렬. 끄면 왼쪽. 레코드 보기의 값과 텍스트 보기도 같다(`ResultSetGrid.isRightAligned`) |
| 날짜·시각 오른쪽 정렬 | `resultset.show.rightJustifyDateTime` | 끔 | 자료형 종류가 DATETIME인 열(날짜, 시각, 타임스탬프). SQLite의 날짜 열처럼 드라이버가 글자로 주는 열은 해당 없음. 레코드 보기·텍스트 보기도 같다 |
| 공백 문자 표시 | `resultset.show.whitespace.characters` | 끔 | 공백 ·, 탭 », 줄바꿈 ¶, 전각 공백 °, 폭 없는 공백 █(SWT `GridCellRenderer`의 표시 글자). 복사·내보내기·편집은 원래 값 |

- 기본값은 지금까지의 Swing 표 모양이다(숫자만 오른쪽 정렬). SWT의 기본값(줄무늬, 행 강조, 날짜 오른쪽 정렬 켬)을 따르면 설정을 바꾸지 않은 사용자의 표가 달라진다.
  숫자 정렬의 기본값(켬)은 전체 설정에 등록해 연결별 값이 없는 연결이 Tools > Options를 따른다.
- 두 색은 테마 파일(`ChromiteLightLaf.properties`, `ChromiteDarkLaf.properties`)에 있다. 고정 열 경계선(`Chromite.Table.frozenLineColor`, [swing-grid-navigation.md](swing-grid-navigation.md) "열 고정")도 같은 곳이다.
- 두지 않은 것(SWT 같은 페이지):
  - 필터 패널 보이기, 한 탭일 때 필터 패널, 연결 이름 보이기, 필터 자동 완성, 표시 모드 자동 전환: Swing 결과 뷰어에 그 화면이 없다.
  - 속성·필터·정렬·칸 아이콘(`resultset.show.attIcons`, `attFilters`, `attrOrder`, `cellIcons`): Swing 머리글은 정렬·필터 아이콘을 늘 그린다.
  - 자료형 색(`resultset.show.colorizeDataTypes`): 결정 D23(보류).
  - 부드러운 가로 스크롤, 불리언 확인란 모양·클릭으로 바꾸기, 열 위치·머리글 추가 정보, 표 값 형식, 기본 열 너비 상한(%), 두 번 누르기·Enter 동작, 행 묶음 크기:
    표시가 아니라 편집·읽기 동작이거나 Swing 표의 다른 규칙(열 너비 맞춤, 값 편집기)이 이미 정한다(B-R26의 남은 것).

### Options > Binary and LOB (5순위, `ContentOptionsPage`)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 텍스트 LOB(CLOB)·이진 LOB(BLOB)을 행과 함께 읽기, 크기 | `content.cache.clob`, `content.cache.blob`, `content.cache.maxsize` | `JDBCContentValueHandler`(가져올 때, 연결 저장소) |
| 메모리에 두는 크기(전역만) | `content.memory.maxsize` | `JDBCContentCLOB`, `JDBCContentBLOB`, `OracleContentBFILE`(플랫폼 저장소) |
| 이진 값을 글자로 바꿀 때 인코딩 | `content.hex.encoding` | `DBValueFormatting.getDefaultBinaryFileEncoding`(연결 저장소) → `JDBCContentBytes`, `JDBCContentChars` |

- `content.memory.maxsize`는 플랫폼 저장소에서만 읽어 연결 페이지에는 그 행이 없다(`getKeys`에도 전역일 때만).
- `ContentUtils`의 같은 키 읽기는 주석 처리된 코드라 효과가 없다.

### Options > Connections (7순위, `ConnectionsOptionsPage`, 전역만)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 위험한 드라이버 매개 변수 거부 | `connection.sanitizeDriverProperties` | `JDBCDataSource.validateConnectionProperties`(연결할 때). 검사기를 주는 데이터 원본은 지금 MySQL·MariaDB뿐(`MySQLConnectionValidator`) |
| SSL에 Windows 인증서 저장소 사용(Windows만) | `connections.useWinTrustStoreType` | `ChromiteSwingApplication.useWindowsTrustStore`(시작할 때, S6). 다시 시작한 뒤 적용 |
| 클라이언트 시간대 | `java.client.timezone` | `ClickhouseDataSource`(연결할 때) |
| 선호 IP 주소(네트워크 절, 자동 / IPv4 / IPv6) | `connections.preferredIPAddresses` | `StartupIpPreferences.apply`(시작의 맨 앞, Look and Feel 설치 전, S13): 작업 공간의 설정 파일에서 읽어 자동이 아니면 `java.net.preferIPv6Addresses`. 다시 시작한 뒤 적용 |
| SSL/TLS 디버그 정보를 로그에 기록(네트워크 절) | `connections.debugNetworkConnections` | `ChromiteSwingApplication.configureNetwork`(시작할 때, S13): 켜면 `javax.net.debug=all`. JDK가 System.err에 쓰는 출력이 디버그 로그(`.metadata/chromite-debug.log`)로 감. 다시 시작한 뒤 적용 |

- 시간대(A-S12)의 시작 처리는 B9 2부(`chromite/p4-connection-tools`)가 한다: 앱이 시작할 때 `TimezoneRegistry.overrideTimezone`으로
  JVM 기본 시간대를 바꾼다([platform-startup.md](platform-startup.md)). 이 페이지는 키만 쓴다. 실행 중에 JVM 시간대를 바꾸지 않는다(SWT는 OK에서 바꿨다):
  열린 결과와 기록의 시간이 섞이기 때문이다. 바꾼 시간대는 다음 시작부터 적용된다.
- 두지 않은 것: "셸 명령" 인증 방식 허용(`connection.shellAuthModelEnabled`). 모델은 이 키로 인증 방식 목록에 셸 명령을 넣지만
  (`enabledWhen`의 `hasPreference` → `getApplicableAuthModels`), Swing 연결 대화상자는 Login·Password 칸만으로 설정이 끝나는 방식만 보인다
  (`ConnectionAuthModels.getChoices`, 셸 명령은 명령·작업 폴더 칸이 필요해 뺌). 실행 확인에서 켠 뒤 PostgreSQL 연결 대화상자의 인증 목록이
  "Username/password / PostgreSQL PgPass" 그대로였다. 효과가 없어 화면에서 뺐다. 셸 명령 인증 입력 화면(B9 "이벤트 셸 명령 편집" 등)과 함께 둔다.
- 네트워크 절(2026-12-15, 앱 변경 373, SWT Expert Settings `PrefPageNetworkExpert`): SSL/TLS 디버그 한 행. JDK는 `javax.net.debug`를 SSL을 처음 쓸 때
  한 번 읽으므로 실행 중에 바꾸지 않고 "다시 시작한 뒤 적용"을 둔다. SWT의 "지금 다시 시작할까요" 질문과 페이지 위의 "무엇을 하는지 알 때만 바꾸세요"
  경고 줄은 두지 않았다(Windows 인증서 저장소 행과 같은 방식, 안내 글을 줄이는 원칙). 기본값(꺼짐)에서는 설정 파일에 아무것도 쓰지 않는다.
- 선호 IP 주소(2026-12-15, 앱 변경 377, 같은 SWT 페이지): JDK는 `java.net.preferIPv6Addresses`를 `InetAddress`를 초기화할 때 한 번 읽고, 그 초기화는
  Look and Feel 설치 중이다(운영체제 테마를 읽는 JNA가 임시 파일을 만들며 `SecureRandom` 시드가 `NetworkInterface`를 부름). 설정 저장소는 작업 공간을
  잠근 뒤에야 생기므로, 시작의 맨 앞에서 작업 공간의 설정 파일을 읽기만 해서 정한다([platform-startup.md](platform-startup.md) "IP 주소 선호").
  값은 모델이 정한 셋(자동 / IPv4 / IPv6) 그대로다. JDK 기본값이 IPv4 우선이라 IPv4는 자동과 결과가 같다(실행 확인: 둘 다 `localhost` → `127.0.0.1`,
  `::1`, 루프백 `127.0.0.1`). IPv6를 고르면 `::1`이 먼저, 루프백 `::1`. 자동이면 시스템 속성을 바꾸지 않는다.
- 두지 않은 것: 선호 IP 스택(`connections.preferredIPType`). JDK는 `java.net.preferIPv4Stack`을 네트워크 라이브러리를 적재할 때 읽고, 그 적재는 JDK가
  자기 파일 시스템을 준비할 때(런처보다 앞, 애플리케이션 코드보다 앞) 일어난다. 앱에서 정하면 조회만 IPv4가 되고 소켓은 IPv6로 남는 반쪽 상태가 된다
  (실행 확인: `localhost` → `127.0.0.1`만, 그러나 IPv6 소켓이 열리고 루프백은 `::1`). IP 스택은 시작 인수 `-Djava.net.preferIPv4Stack=true`로만 정할 수
  있다(그때는 IPv6 소켓이 "IPv6 not available"로 거절됨). 설치 폴더의 `.ini`는 업데이트가 바꾸므로 앱이 쓰지 않는다.

### Options > Drivers (8순위, `DriversOptionsPage`, 전역만)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 드라이버 폴더(비우면 기본 폴더) | `ui.drivers.home` | `DriverDescriptor.getCustomDriversHome` |
| 제품을 업데이트하면 제품에 든 라이브러리 버전 사용 | `ui.drivers.version.update` | `DriverDescriptorSerializerLegacy`(드라이버 설정을 읽을 때) |
| 프록시 호스트, 포트 | `ui.proxy.host`, `ui.proxy.port` | `WebUtils.openConnection`(드라이버 내려받기), `GlobalProxyAuthenticator` |
| 프록시 사용자 이름, 비밀번호 | `ui.proxy.user`, `ui.proxy.password` | 보안 저장소(`GlobalProxyAuthenticator.readCredentials`·`saveCredentials`). 설정 파일에 두지 않는다 |
| Maven 저장소(사용 여부, 추가·편집·제거) | `maven-repositories.xml` | `MavenRegistry`(드라이버 내려받기). 저장소 인증 정보는 보안 저장소 |

- 전역 라이브러리(`ui.drivers.global.libraries`)와 드라이버의 Maven 아티팩트 편집은 드라이버 관리자에 있다(#148, Driver Manager > Global Libraries…,
  드라이버 편집 창). 겹치지 않게 Drivers 페이지에는 "드라이버 관리자" 단추만 두었다.
- 기본 제공 Maven 저장소(plugin.xml)는 사용 여부만 바꾸고, 추가한 저장소만 편집·제거한다. 저장소 순서 바꾸기는 두지 않았다(추가한 저장소는 맨 뒤).
- **고친 버그(모델)**: 그룹(scope)이 있는 저장소를 저장하면 `MavenRegistry.saveConfiguration`이 scope 자식 요소 뒤에 `snapshot` 속성을 쓰려다
  "Attribute outside of element"로 실패했다(upstream 그대로, SWT에서도 같음). 속성을 자식 요소보다 먼저 쓰게 고쳤다. 실행 확인 중 OK가 이 예외로 멈춰 찾았다.
- **고친 버그(모델, 2026-12-19, 결함 456)**: 저장소의 사용자 이름·비밀번호를 비우고 저장해도 보안 저장소의 값(`maven/<ID>/auth-user`,
  `auth-password`)이 그대로 남아 다시 시작하면 되살아났다. `MavenRegistry.saveConfiguration`이 값이 있을 때만 썼기 때문이다(upstream 그대로).
  제거한 저장소의 값도 남았다. 이제 저장할 때 비운 값은 지우고(비밀번호는 읽을 때처럼 사용자 이름이 있을 때만 둔다), 제거한 저장소(`setCustomRepositories`가
  기억)의 두 값도 지운다. 고치기 전 빌드에서 이미 제거한 저장소의 값은 남아 있지만 읽히지 않고, 같은 ID로 다시 추가해 저장하면 그 값으로 바뀐다.
  확인(앱을 다시 띄워 보안 저장소 키가 있는지만 봄, 저장소 주소는 닿지 않는 로컬 주소):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 사용자 이름·비밀번호를 모두 비우고 Save, 다시 시작 | 두 키 남고 다시 읽힘(편집 창이 채우는 값) | 두 키 없음, 읽힌 값 없음 |
| 비밀번호만 비우고 Save, 다시 시작 | 비밀번호 키 남고 다시 읽힘 | 사용자 이름만 남음 |
| 저장소 Remove, Save | 두 키 남음 | 두 키 없음 |
| 고치기 전 빌드가 저장한 값을 고친 빌드에서 비우고 Save, 다시 시작 | — | 비운 값 없음 |

- 파일 원본(`ui.drivers.sources`)은 지웠다(2026-12-25 사용자 결정, 작업 716). 저장된 값은 남지만 읽지 않는다. DBeaver 서버에서 받던 드라이버 파일은 사용자가 추가하고, 주요 드라이버는 그대로 Maven Central에서 받는다
  ([drivers.md](drivers.md) "사용자가 추가하는 드라이버 파일").

### Options > Logs (9순위, `LogsOptionsPage`, 전역만)

| 항목 | 키 | 읽는 곳 |
|---|---|---|
| 실행한 SQL을 로그 파일에 기록, 보관 일수, 폴더 | `qm.storeLogs`, `qm.historyDays`, `qm.logDirectory` | `QMLogFileWriter`(Swing 플랫폼이 켬, `qm.` 키가 바뀌면 바로 다시 만듦. 보관 일수가 지난 파일은 그때 지움) |
| 기록할 것(연결, 트랜잭션, 쿼리), 쿼리 종류 | `qm.objectTypes`, `qm.queryTypes` | `DefaultEventFilter` → `QMUtils.createDefaultCriteria` |
| 디버그 로그 파일 최대 크기(MB), 보관할 파일 수 | `logs.files.output.maxSize`, `logs.files.output.maxCount` | `LogOutputStream`(바로 적용) |

- 디버그 로그 두 키는 모델 번들 저장소 객체(`ModelPreferences.getPreferences`)에 쓴다. 플랫폼 저장소와 같은 설정 노드지만 변경 알림은 저장소 객체마다
  따로라서, 그 객체로 써야 실행 중인 로그가 바로 새 값을 쓴다.
- 쿼리 창의 쿼리 기록(General > Query History)과는 다른 기능이다. 이 파일은 메타데이터 읽기 같은 내부 쿼리까지 담는 글자 로그다.
- 2026-11-08: 기록할 것·쿼리 종류(`qm.objectTypes`, `qm.queryTypes`)는 View > Query Manager가 보일 항목이기도 하다(SWT와 같은 키, 그 창의 보일 항목 메뉴가
  같은 키를 바꿈). 그래서 로그 파일을 꺼도 이 두 줄은 켜 두고 "보기 > 쿼리 관리자에 보일 항목도 같음" 안내를 붙였다([swing-query-manager.md](swing-query-manager.md)).
- 범위 밖에서 확인한 것(고치지 않음): `QMLogFileWriter.initLogFile`은 켜진 상태에서 다시 만들 때 앞의 `FileWriter`를 닫지 않는다. `qm.` 키가 하나
  바뀔 때마다 불리므로 OK 한 번에 여러 키를 바꾸면 같은 파일의 쓰기 핸들이 여러 개 남는다(upstream 그대로).

### Options > Object Explorer, Notifications (10–11순위, 전역만)

| 페이지 | 항목 | 키 | 읽는 곳 |
|---|---|---|---|
| Object Explorer(`NavigatorOptionsPage`) | 이름순 정렬, 대소문자 무시, 폴더 먼저 | `navigator.sort.case.insensitive`, `navigator.sort.case.insensitive.ignore.case`, `navigator.sort.forlers.first` | `DBNUtils.filterNavigableChildren`(개체 탐색기가 자식을 읽을 때, `ObjectExplorerPanel.readChildren`) |
| Notifications(`NotificationsOptionsPage`) | 오래 걸린 작업이 끝나면 알림, 기준(초) | `agent.long.operation.notify`, `agent.long.operation.timeout` | `SwingSystemAgent`(네이티브 도구 작업이 끝날 때) |
| Notifications(2026-12-15, 앱 변경 379) | 정보 알림 표시, 알림 닫힘 시간(초), 작업이 끝나면 소리 내기 | `notifications.enabled`, `notifications.closeDelay`, `notifications.soundEnabled` | `NotificationToast`(알림을 띄우고 닫고 소리를 낼 때). 기본값은 켬, 6초, 끔(모델 기본값 10초·소리 켬을 Swing이 바꿔 둠), [swing-notifications.md](swing-notifications.md) |
| Notifications(2026-12-15, 앱 변경 392) | 커밋·롤백 뒤 알림 | `transaction.show.notifications` | `SwingIdleTransactionService.showTransactionEnded`(고른 커밋·롤백이 트랜잭션을 끝낼 때). 기본값 켬(모델 기본값), 정보 알림 표시를 끄면 함께 꺼짐, [transactions.md](transactions.md) "커밋·롤백 뒤 알림" |

- 정렬은 이미 펼친 노드를 새로 고치거나 다시 펼쳐야 바뀐다.
- 두지 않은 것: `navigator.show.folder.placeholders`는 프로젝트 리소스 노드(`DBNProjectDesktop`)만 읽는다. Swing 개체 탐색기는 루트에 서버만 보이고
  리소스 노드를 보이지 않아 효과가 없다(4개 중 정렬 3개만).

### Options > Data Transfer, Code Completion (11–12순위, 연결별 값 있음)

| 페이지 | 항목 | 키 | 읽는 곳 |
|---|---|---|---|
| Data Transfer(`DataTransferOptionsPage`) | 새 테이블·열 이름의 대소문자, 공백 처리, 최대 형식 길이(32767은 제한 없음) | `nameCaseMapping`, `replaceMapping`, `maxTypeLengthMapping` | `DatabaseTransferUtils.getTransformedName`(데이터베이스 복사 매핑 `DatabaseCopyMappings`), `MappedSourceColumn`, `StreamDataImporterColumnInfo` |
| Data Transfer(전역만) | 대체 출력 폴더(비우면 임시 폴더, 직접 내보낼 때만) | `fallbackOutputDirectory` | `StreamTransferConsumer.getFallbackOutputFolder`(번들 저장소만 읽어 연결별 값이 없음, [swing-data-transfer.md](swing-data-transfer.md) "대체 출력 폴더") |
| Code Completion(`CodeCompletionOptionsPage`) | 테이블 별칭(넣지 않음 / `my_table mt` / `my_table AS mt`), 스키마 없이 이름, 항상 전체 이름 | `sql.proposals.insert.table.alias`, `SQLEditor.ContentAssistant.proposals.short.name`, `…proposals.long.name` | `SQLQueryCompletionTextProvider`(쿼리 창 자동 완성 엔진), `SqlCompletionAnalysis`의 완성 문맥 |

- 데이터 전송 키는 **대상** 연결의 설정 저장소가 자기 값을 가지면 그 값을, 아니면 데이터 전송 번들의 저장소(`DTActivator`)를 읽는다. 그래서 이
  페이지의 전역 값은 플랫폼 저장소가 아니라 그 번들 저장소에 쓴다(`SettingsPage.getGlobalStore`를 이 페이지가 바꿈). 연결 페이지는 연결이 자기 값을
  갖지 않은 키를 번들 저장소에서 읽어 보인다.
- 짧은 이름과 전체 이름은 엔진이 짧은 이름을 먼저 보므로 하나를 켜면 다른 하나를 끈다.
- 두지 않은 것: `SQLEditor.ContentAssistant.activate.hippie`(단어 완성)는 예전 엔진(`SQLCompletionAnalyzer`)만 읽는다. Swing 쿼리 창은 새 엔진
  (`SQLQueryCompletionAnalyzer`)을 써서 효과가 없다.

### Options > Altibase, CUBRID, Mimer SQL (13순위)

| 페이지 | 항목 | 키 | 읽는 곳 |
|---|---|---|---|
| Altibase(`AltibaseOptionsPage`, Altibase 연결의 연결별 값) | 메시지 탭에 PRINT 출력, 실행 계획 단계 들여쓰기 | `altibase.dbms.output`, `altibase.plan.prefix` | `AltibaseDataSource`의 출력 읽기, `AltibasePlanNode.getPlanString` |
| CUBRID(`CubridOptionsPage`, CUBRID 연결의 연결별 값) | 메시지 탭에 DBMS_OUTPUT, 버퍼 크기 | `pref.dbms.output`, `pref.dbms.output.buffer.size` | `CubridDataSource`(세션을 열 때 서버 켜기와 버퍼, 문장마다 켜짐 여부, 문장 전에 열린 세션을 설정에 맞춤) |
| Mimer SQL(`MimerOptionsPage`, 전역만) | CASCADE 삭제를 다시 묻지 않을 개체 종류, 공간 형식 4개 | `mimer.confirm.drop_cascade.<종류>`, `mimer.gis.location.auto_map`, `mimer.gis.coordinate.auto_map`, `mimer.gis.latlong.auto_decimal`, `mimer.gis.grid_point_text` | `MimerCascadeDropUtil`, `MimerGisUtils`(플랫폼 저장소) |

- 기본값은 각 번들의 설정 초기화가 넣는다. Oracle 페이지처럼 값을 읽기 전에 번들의 클래스를 불러 시작시킨다. Swing 번들이 세 번들을 새로
  `Require-Bundle`로 가진다(제품의 `com.seizia.chromite.db.feature`에 이미 들어 있다).
- Altibase·CUBRID 서버 출력은 세션을 열 때 서버 쪽(Altibase 콜백, CUBRID `ENABLE`)을 맞추고, 그 뒤 바꾸면 쿼리 창이 다음 문장 전에 열린 세션을 맞춘다
  (`syncServerOutput`, 2026-11-08 evening #19, [swing-server-output.md](swing-server-output.md)). 그래서 둘 다 다시 연결을 묻지 않는다
  (전에는 CUBRID가 `isAppliedWithoutReconnect` false로 다시 연결을 물었다).
- Mimer 공간 형식 키는 모델이 읽기·쓰기 전마다 기본값을 등록해야 끔이 저장된다(`MimerConstants` 주석). 등록 메서드가 모델 패키지 안에만 있어 페이지도
  같은 기본값을 등록한다(SWT `PrefPageMimer`와 같은 방식).
- 두지 않은 것:
  - `altibase.explain.plan.type`: "EXPLAIN PLAN = ON"은 계획을 얻으려고 문장을 실제로 실행한다(`AltibaseExecutionPlan`, SELECT가 아니면 `execute`).
    계획 보기가 데이터를 바꿀 수 있어 확인 절차 없이 고를 수 있게 두지 않았다. 기본값(ONLY, 실행 안 함)으로 동작한다.
  - PostgreSQL `show-database-statistics`: 연결의 공급자 속성으로 읽지만 `collectObjectStatistics`를 부르는 곳이 Swing에(모델에도) 없다. 효과가 없다
    (2026-11-08부터 공급자 속성으로 선언되어 Provider Properties 표와 아래 PostgreSQL 페이지에는 보인다).

### Options > PostgreSQL, H2 (2026-12-15, 앱 변경 365)

SWT의 두 DB 페이지(`PrefPagePostgreSQL`, `PrefPageH2`)를 옮겼다(감사 표 P19, [swt-parity/D-db-specific.md](swt-parity/D-db-specific.md) P7, §7 `ext.h2.ui`).
데이터베이스 묶음에서 PostgreSQL은 Oracle 다음, H2는 CUBRID 다음이다. 둘 다 전역만 있다(연결 대화상자 Settings에는 넣지 않음).

| 페이지 | 항목 | 키 | 읽는 곳 |
|---|---|---|---|
| PostgreSQL(`PostgreSQLOptionsPage`) | 새 연결 절: 모든 DB 보기, 템플릿 DB, 연결할 수 없는 DB, DB 통계, 모든 데이터 형식 읽기, 키를 열과 함께 읽기, 옛 시간대 바꾸기 | 공급자 속성 ID 그대로(`@chromite-show-non-default-db@`, `@chromite-show-template-db@`, `@chromite-show-unavailable-db@`, `show-database-statistics`, `@chromite-read-all-data-types-db@`, `read-keys-with-columns`, `replace-legacy-timezone`), 플랫폼 저장소 | 새 연결 대화상자(`ConnectionSettingsPanel.loadSettings` → `PostgreSQLOptionsPage.seedNewConnection`). 모델은 연결의 공급자 속성만 읽는다 |
| H2(`H2OptionsPage`) | 허용 클래스(한 줄에 하나, `package.*`, `*`) | `h2.allowedClasses`(모델 번들 저장소, `H2Utils.get/setUserAllowedClasses`) | `H2Activator`가 번들을 시작할 때 JVM 속성 `h2.allowedClasses`로 넘김 → H2 드라이버, `H2ConnectionImpl.validateQuery` |

- **새 연결의 처음 값(SWT와 같음):** SWT 연결 화면은 연결에 값이 없으면 전역 값을 보이고, 저장할 때 모든 값을 연결에 썼다. Swing도 새 연결 대화상자에서
  공급자가 `postgresql`인 드라이버면 Provider Properties 표의 값이 없는 줄을 이 페이지 값으로 채운다. 저장하면 일곱 값이 연결의 공급자 속성이 되므로,
  나중에 페이지를 바꿔도 이미 있는 연결은 그대로다. 이미 있는 연결을 편집할 때는 채우지 않는다(값이 없는 키는 모델이 꺼짐으로 읽는 그대로).
  GaussDB·Kingbase 같은 다른 공급자는 채우지 않는다(SWT도 `postgresql` 공급자의 연결 화면에서만 채움, 그 공급자들은 모든 DB 보기 기본값이 켬).
- 모든 DB 보기를 끄면 템플릿 DB와 연결할 수 없는 DB도 끄고 잠근다(모델이 모든 DB를 읽을 때만 두 값을 봄, SWT와 같음).
- **두지 않은 것:** `$$`·`$tag$` 처리(`postgresql.dd.plain.string`, `postgresql.dd.tag.string`). 모델이 연결에 값이 없을 때 플랫폼 저장소의 같은 키를 읽어
  (`PostgreDialect.extendRules`) 값이 없는 기존 연결이 바뀌고, 사용자 결정 5(아래 "다음 작업" 13)가 전역 기본값을 두지 않기로 했다. 연결마다 Provider
  Properties 표에서 바꾼다. DB 통계는 위처럼 아직 효과가 없지만 SWT 페이지와 Provider Properties 표에 있는 값이라 같이 둔다.
- **H2:** 목록은 H2 번들이 시작될 때 한 번 JVM 속성으로 넘어가고 H2 드라이버가 그것을 읽으므로 다시 시작해야 적용된다(줄 안내 "다시 시작한 뒤 적용",
  SWT는 다시 시작을 물었다). Swing 번들이 `com.seizia.chromite.ext.h2`를 새로 `Require-Bundle`로 가진다(`com.seizia.chromite.db.feature`에 이미 있음).
  H2의 키 상수가 모델 번들 안(`internal`)에만 있어 페이지 키 없이 모델 메서드로 읽고 쓰며, 바뀐 수는 저장소 밖 값으로 센다(`getOtherChangeCount`).
  모델이 목록을 쉼표로 이어 저장하고 쉼표로 나눠 읽으므로, 페이지도 한 줄을 쉼표에서 나눠 읽는다(`a.*,b.*` 한 줄은 두 항목, 다시 열면 두 줄).
- **오류 글:** 내장 H2에서 Java 소스 별칭·트리거를 막을 때 모델 오류 글(`H2ConnectionImpl`)이 SWT의 "Preferences > Drivers > H2" 대신
  "Tools > Options > H2"의 허용 클래스에 `*`를 넣고 다시 시작하라고 가리킨다.

### General의 Confirmations (2026-12-15, 앱 변경 384)

SWT Confirmations 페이지는 `com.seizia.chromite.core.confirm.<질문 id>` 키로 "다시 묻지 않음" 답을 모아 되돌리게 했다. 결정 D8, D9에 따라 "다시 묻지 않음"을 둔
두 질문의 스위치를 Options > General 맨 아래 **Confirmations**(확인 질문) 묶음에 두었다. 켜면 다시 묻고, 끄면 묻지 않는다. 바꾸면 바로 저장한다(같은 페이지의
다른 스위치와 같음).

| 스위치 | 키 | 읽는 곳 |
|---|---|---|
| Confirm exit / 끝내기 전에 확인 | `com.seizia.chromite.core.confirm.exit` | `MainFrame.confirmExit`(창 닫기, File > Exit, macOS 끝내기. 업데이트 다시 시작은 묻지 않음) |
| Confirm driver file downloads / 드라이버 파일 다운로드 전에 확인 | `com.seizia.chromite.core.confirm.driver_download` | `SwingDriversService.confirmDownload` |

- 값은 SWT와 같다: `always`·`never`이면 묻지 않음, 비었거나 `prompt`이면 물음(`ConfirmationAnswers`). 질문의 "다시 묻지 않음"은 끝내기·다운로드를 고를 때만
  `always`를 쓴다. 스위치를 켜면 `prompt`를 쓴다.
- 같은 접두어의 `dangerous_sql`·`drop_sql`은 Query Editor 묶음의 두 스위치가 이미 쓴다(`SqlExecutionSafety`). 이 두 질문과 트랜잭션 질문에는 질문 창의
  "다시 묻지 않음"을 두지 않는다(D8).
- SWT의 `test_connection_persist`(시험한 연결 저장)는 Swing에 그 질문이 없어 두지 않았다. 질문의 흐름은
  [connection-lifecycle.md](connection-lifecycle.md) "끝내기 질문과 다시 묻지 않음".
### Options > Editor > Formatting: 서식기 세부 설정 (2026-12-15, 앱 변경 389)

SWT의 SQL 서식 페이지(`PrefPageSQLFormat`)와 그 안의 서식기 설정(`SQLTokenizedFormatterConfigurationPage`)에서 Swing의 Format SQL(Ctrl+Shift+F)에
효과가 있는 것만 옮겼다(감사 표 P45, 결정 D33·D35, [swt-parity/B-editors.md](swt-parity/B-editors.md) S30·S45). 자리는 이미 있던 Editor 페이지의
Formatting 절(스타일, 키워드 대/소문자) 아래다. 전역만 있다.

| 항목 | 저장 | 키 | 읽는 곳 |
|---|---|---|---|
| 공백으로 들여쓰기(끄면 탭) | 바로(토글) | `sqlEditor.format.indentTabs`(Swing 번들 키, 켬이 기본이라 끌 때만 저장) | `SqlEditCommands.formatSql` → `SQLFormatterConfiguration.setIndentString` → `IndentFormatter` |
| 들여쓰기 크기(1–16, 탭이면 잠김) | [저장] | `sqlEditor.format.indentSize`(Swing 번들 키, 기본 4) | 위와 같음 |
| 쉼표 앞에서 줄 바꾸기 | 바로(토글) | `sql.format.lf.before.comma`(SWT와 같은 모델 키) | `IndentFormatter`(기본 스타일만) |
| 닫는 괄호 앞에서 줄 바꾸기 | 바로(토글) | `sql.format.break.before.close.bracket`(모델 키) | `IndentFormatter`(기본 스타일만) |
| 빈 줄에 문 구분 기호 넣기 | 바로(토글) | `sql.format.insert.delimiters.in.empty_lines`(모델 키) | `SQLFormatterTokenized.convertEmptyLinesIntoDelimiters`(두 스타일) |

- **들여쓰기 키:** SWT는 들여쓰기를 Eclipse 텍스트 편집기 설정(`tabWidth`, `spacesForTabs`)에서 가져와 서식기에 넘겼다. 모델에는 그 키가 없어 Swing 번들 키를
  새로 두었다. 기본값(공백 4칸)은 이 설정 전의 Format SQL과 같다.
- **간결 스타일:** 쉼표·닫는 괄호 두 줄 바꿈은 간결 서식기가 읽지 않는다(`IndentFormatter`가 `isCompact()`이면 건너뜀). 스타일에서 간결을 고르면 두 토글을 잠그고
  줄 안내 "기본 스타일에만 적용"을 둔다.
- **미리 보기:** Editor 페이지의 미리 보기가 견본 SQL(주석, 열 목록, 하위 쿼리, 구분 기호 없이 빈 줄로 나뉜 두 문)을 저장하지 않은 서식 설정으로 서식해 보인다.
  설정 저장소 위의 기록용 층(`OptionsSaving.StagingStore`)에 화면 값을 넣어 서식하므로 저장소는 바뀌지 않는다. 방언은 연결 없는 쿼리 창과 같은 표준 SQL이다.
  글꼴 크기·글꼴의 미리 보기도 같은 창이다. 서식한 글이 길어 높이를 늘렸다(색 페이지 미리 보기는 그대로).
- **적용:** Format SQL이 서식할 때마다 설정을 읽으므로 저장한 값은 열린 쿼리 창의 다음 서식부터 적용된다.
- **연결별 값:** SWT 페이지는 연결별 값을 둘 수 있었다. Swing의 Formatting 절은 전역만이라 연결별 화면은 두지 않았다. 세 모델 키는 연결 저장소에서 읽으므로
  가져온 연결별 값은 계속 효과가 있다.
- **외부 서식기(결정 D33: 만들지 않음):** Format SQL은 Options가 보이는 두 서식기(default, compact)만 쓴다. 저장된 서식기 값이 다른 것(SWT 설정을 가져와
  `EXTERNAL`)이어도 Options에 보이는 대로 기본 서식기로 서식한다. 그래서 `sql.format.external.*` 명령은 Format SQL에서 실행되지 않는다.

효과가 없어 두지 않은 것:

| SWT 설정 | 키 | 이유 |
|---|---|---|
| 현재 쿼리만 서식 | `SQLEditor.format.activeQuery` | 읽던 곳이 SWT 편집기(`SQLContentFormatter`)뿐이다. Swing Format SQL은 선택이 있으면 선택, 없으면 문서 전체를 서식한다. 읽는 곳을 만들면 Format SQL의 동작이 바뀐다 |
| 키워드 굵게 | `SQLEditor.format.boldKeywords` | 읽던 곳이 SWT 색 규칙(`SQLRuleScanner`, `SQLEditorBase`)뿐이다. Swing은 Editor Colors에서 항목마다 굵게를 정한다 |
| 외부 서식기 명령·파일로 넘기기·시간 제한 | `sql.format.external.cmd`, `sql.format.external.file`, `sql.format.external.timeout` | 결정 D33. 읽는 곳(`SQLFormatterExternal`)을 Format SQL이 부르지 않는다(위) |
| SQL Workbench/J 서식기 경로 | `workbenchPath` | 서식기가 지워진 SWT 번들에만 등록돼 있었다 |
| SQL 방언 페이지(`PrefPageSQLDialects`) | 없음 | 방언 키워드를 보이기만 하는 읽기 전용 페이지였다. 저장하는 값이 없고(`performOk`가 아무것도 쓰지 않음) 모델 방언 목록은 `plugin.xml`에서만 온다. 읽는 키가 없어 결정 D35("아직 읽는 곳이 있는 키만")대로 만들지 않았다 |

확인(2026-12-15, 이 브랜치 빌드, 한국어 150%와 영어 100%, 연결하지 않은 SQLite 쿼리 창): 각 설정을 바꾸고 미리 보기와 Format SQL 결과를 비교한 뒤 되돌렸다.
들여쓰기 2칸(저장 전 "저장하지 않은 변경 1개", 저장 뒤 서식 2칸), 탭(크기 잠김, 서식에 탭), 쉼표 앞 줄 바꿈(`a.AlbumId` / `, count(*) AS cnt`),
닫는 괄호 앞 줄 바꿈(하위 쿼리가 한 단계 더 들여지고 `)`가 제 줄), 빈 줄 구분 기호(첫 문 끝에 `;`와 빈 줄), 간결 스타일에서 두 토글이 잠김.
서식기 값을 `EXTERNAL`로, 외부 명령을 파일을 만드는 명령으로 저장한 뒤 Format SQL을 실행해도 기본 서식으로 서식했고 파일이 생기지 않았다. Options는 "기본"을 보였다.

### Options > Editor > Code Editing (2026-12-15, 앱 변경 412)

SWT의 Code Editor 페이지(`PrefPageSQLCodeEditing`)에서 Swing 편집기가 읽을 수 있는 것을 옮겼다(SWT 대조 B-S45·S31). 자리는 Editor 페이지의 Font 다음,
Formatting 앞이다. 전역만 있다. 저장하면 열린 모든 편집 영역에 바로 적용한다(`SqlEditorSettings`, [swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md) "코드 편집 설정").

| 항목 | 저장 | 키 | 기본값 | 읽는 곳 |
|---|---|---|---|---|
| 작은따옴표 닫기 | 바로(토글) | `SQLEditor.closeSingleQuotes`(SWT 키) | 켬 | `SqlSymbolInserter` |
| 큰따옴표 닫기 | 바로(토글) | `SQLEditor.closeDoubleQuotes`(SWT 키) | 켬 | `SqlSymbolInserter` |
| 괄호 닫기 | 바로(토글) | `SQLEditor.closeBrackets`(SWT 키) | 끔(SWT는 켬) | `SqlSymbolInserter` |
| 탭 너비(1–16) | [저장] | `sqlEditor.tabWidth`(Swing 번들 키) | 4 | `SqlEditorSettings.apply` |
| 탭 대신 공백 넣기 | 바로(토글) | `sqlEditor.spacesForTabs`(Swing 번들 키) | 끔 | `SqlEditorSettings.apply` |
| 접기 | 바로(토글) | `SQLEditor.Folding.enabled`(SWT 키) | 켬 | `SqlEditorSettings.apply`, Edit &gt; Advanced &gt; Folding |

- **기본값:** 지금까지의 편집기 동작이다. 괄호 닫기만 SWT 기본(켬)과 다르다: 지금까지 Swing 편집기는 괄호를 닫지 않았다.
- **탭 키:** SWT는 탭 너비와 공백 탭을 Eclipse 텍스트 편집기 공통 설정(`tabWidth`, `spacesForTabs`)에서 읽었다. 그 저장소가 없어 Swing 번들 키를 새로 두었다.
  Formatting의 들여쓰기(서식기)와는 따로다(SWT도 서식기에는 편집기 값을 넘겼을 뿐 따로 바꿀 수 없었다).
- **두지 않은 것:** 같은 단어 강조 켜기·끄기(`SQLEditor.markOccurrences`)와 그 밖의 Code Editor 키는 이번 범위 밖이다(아래 "부록: 키별 상태").

### Options > Editor > Generate SQL (2026-12-15, 앱 변경 412)

SWT의 SQL 생성 대화상자(`SQLGeneratorDialog`)가 물은 확인란을 옮겼다(SWT 대조 B-S41). Swing의 Generate SQL(Object Explorer)과 결과 행의 SQL 생성은
대화상자 없이 쿼리 창·미리 보기로 바로 열려서, 그 흐름을 두고 옵션을 Editor 페이지의 Code Editing 다음 구역에 두었다. 토글은 누르면 저장되고 다음 생성부터
읽는다(`SqlGeneratorOptions.apply`, 생성기를 돌리기 전에 모두 넣음). 생성기마다 읽는 것만 쓰인다(SWT가 확인란을 보이던 조건과 같음).

| 항목 | 키(SWT 대화상자 설정 이름) | 기본값(모델 생성기) | 읽는 생성기 |
|---|---|---|---|
| 정규화된 이름 사용 | `GenerateSQL.useFQNames` | 켬 | 모두 |
| 간단한 SQL | `GenerateSQL.compactSQL` | 끔 | 모두 |
| 자동 생성 열 빼기 | `GenerateSQL.excludeAutoGeneratedColumn` | 끔 | INSERT |
| 사용자 날짜·시간 형식 사용 | `GenerateSQL.useCustomDataFormat` | 끔 | 값을 쓰는 DML |
| 주석 표시 | `GenerateSQL.showComments` | 켬 | DDL |
| 권한 표시 | `GenerateSQL.showPermissions` | 끔 | DDL |
| 전체 DDL 표시 | `GenerateSQL.showFullDdl` | 끔 | DDL |
| 외래 키 따로 | `GenerateSQL.useSeparateFKStatements` | 켬 | DDL |
| 제약 조건 인덱스 따로 | `GenerateSQL.useSeparateConstraintIndexes` | 끔 | DDL |
| 파티션 DDL 표시 | `GenerateSQL.showPartitionsDDL` | 끔 | DDL |
| 명시적 형 변환 사용 | `GenerateSQL.castParams` | 끔 | 매개변수를 쓰는 생성기(`supportCastParams`) |
| SQL 서식 적용 | `GenerateSQL.formatSql` | 끔 | 서식을 지원하는 생성기 |

- **기본값:** 모델 생성기의 기본값이라 설정을 건드리지 않은 사용자의 결과는 전과 같다.
- **적용하지 않는 곳:** 스크립트 만들기(Script as CREATE), DDL 보기, 상위 N개 행 SELECT는 생성기 기본 옵션 그대로다(SWT에서도 대화상자 밖의 명령).

### Chromite Agent의 @ai 명령 탭 (2026-12-15, 앱 변경 393)

SWT AI > Configuration 페이지(`DefaultFormattingConfigurator`)의 "AI queries execution" 묶음을 옮겼다(감사 표 P48·D50,
[swt-parity/C-navigator-tools.md](swt-parity/C-navigator-tools.md) 58). Options > Chromite Agent에 **@ai 명령** 탭(권한 정책 다음)을 두고
문장 종류마다 콤보 하나를 둔다. 콤보라 [저장]으로 저장한다(같은 페이지의 도구 묶음·정책 콤보와 같음). 자세한 동작은
[swing-sql-exec-safety.md](swing-sql-exec-safety.md) "@ai 명령의 확인 규칙".

| 행 | 키 | 고를 수 있는 값 | 읽는 곳 |
|---|---|---|---|
| 조회 / Queries | `ai.confirmation.sql` | 자동 실행, 실행 전 확인 | `AIUtils.confirmExecutionIfNeeded`(플랫폼 저장소) |
| 데이터 변경 / Data changes | `ai.confirmation.dml` | 자동 실행, 실행 전 확인, 수동 커밋으로 바꾸고 실행 | 같은 곳, `AIUtils.disableAutoCommitIfNeeded` |
| 구조 변경 / Schema changes | `ai.confirmation.ddl` | 자동 실행, 실행 전 확인 | `AIUtils.confirmExecutionIfNeeded` |
| 그 밖의 문장 / Other statements | `ai.confirmation.other` | 자동 실행, 실행 전 확인 | `AIUtils.confirmExecutionIfNeeded` |

- 네 키에는 등록된 기본값이 없고 모델은 값이 없으면 "실행 전 확인"으로 읽는다. 화면도 같은 읽기로 보이므로 손대지 않은 설정은 지금 동작 그대로
  모두 "실행 전 확인"이다. SWT 기본값(조회는 자동 실행)은 옮기지 않았다(결정 D50). 바꾼 행만 저장한다.

## 목록, 찾기, 페이지 열기 (2026-11-08, app round 1 #8·#13)

사용자 요청: "옵션 화면의 크기를 조금 더 키운다. 옵션의 좌측 항목의 영역이 너무 좁다", "옵션의 우측 페이지의 좌측에 여백이 없다",
"옵션의 좌측 패널 상단에 고정된 검색 영역을 추가한다", Chromite Agent 창의 설정 단추는 "에이전트 설정 탭으로 이동하게 하라".

### 구조 (`OptionsDialog`)

- 왼쪽: 찾기 칸(고정) + "일치 없음" 글 + 페이지 목록(`JList`, 스크롤). 오른쪽: 페이지 자리(`CardLayout`)를 `JLayer`로 감싼 것.
- 전에는 `JTabbedPane(LEFT, SCROLL_TAB_LAYOUT)`이었다. 탭은 숨길 수 없어 찾기로 걸러 보일 수 없으므로 목록 + 카드로 바꿨다.
  페이지 클래스와 저장(`apply`)은 그대로다.
- 페이지마다 식별자가 있다: `general`, `editor`, `editor-colors`, `connection-types`, `templates`, `updates`, `agent`(`OptionsDialog.PAGE_AGENT`),
  설정 키 페이지(`SettingsPage`)는 클래스 이름(`SqlExecutionOptionsPage` 등). 카드 이름도 이 식별자다.
- `OptionsDialog.open(owner, pageId)`: 그 페이지를 고른 채 연다. 화면 이름(언어마다 다름)이 아니라 식별자로 고르므로 목록 구조가 바뀌어도 동작한다.
  없는 식별자면 로그에 남기고 첫 페이지를 연다. `open(owner)`(Tools > Options, macOS 설정 메뉴)는 전처럼 첫 페이지.

### 크기와 여백

> 2026-11-12(#59) 바뀜: 목록 최소 폭 236, 창은 고정 크기 1080×760 + 페이지 스크롤, 페이지 여백 위 8·좌우 28·아래 20. 아래는 그 전의 기록이다
> (아래 "옵션 화면 모양과 저장 (#59)").

- 목록 폭: 최소 220(UIScale), 가장 긴 이름 + 스크롤 막대가 더 넓으면 그 폭. 목록 높이는 8줄로 잡아 대화상자 높이는 페이지가 정한다.
  이름은 목록 기본대로 왼쪽 정렬이고 잘리지 않는다(영어 가장 긴 이름 121, 한국어 97, 목록 안쪽 폭 218).
- 창 크기: `pack()` 크기를 최소 크기로 두고, 여는 크기는 그 1.18배(화면 작업 영역의 90%를 넘지 않음, pack 크기보다 작지 않음).
  실측(150%, 4K 화면 = 논리 2560×1440): 영어 pack 1265×762 → 1493×899, 한국어 1159×762 → 1368×899.
- 왼쪽 여백: 페이지 자리(`pageHolder`)에 왼쪽 20(디자인 토큰의 그룹 간격)을 한 번 준다. `wrapPage`는 탭이 위에 있는 다른 대화상자 23곳도 쓰므로
  바꾸지 않았다(위 12만 띄움). 오른쪽 여백은 대화상자 안쪽 여백 12(디자인 토큰 Dialog insets)로 전과 같다. 실측: 페이지 왼쪽 x = 252(목록 220 + 여백 12 + 20),
  오른쪽 간격 12.
- 넓어진 공간: 설정 키 페이지와 General·Editor 페이지는 `addRow` 격자가 마지막 열(설명)에 남는 폭을 주어 입력란이 늘어나지 않는다.
  표가 있는 페이지(Connection Types, Templates, Drivers의 Maven 저장소, Data Formats)는 표가 넓어진다(의도). Chromite Agent > Providers만
  입력란이 오른쪽 끝까지 늘어나서, 양식 묶음을 자기 폭으로 두었다(`AiOptionsPage.createProvidersTab`).

### 찾기

- 찾기 칸: 자리 표시 "설정 찾기"/"Search settings"(`CoreMessages.options_search_placeholder`), 돋보기 아이콘, 지우기 단추.
- 찾는 글: 페이지 이름 + 페이지 안의 라벨, 단추·체크 상자 글, 제목 테두리 글, 하위 탭 이름. 숨긴 하위 탭과 카드의 내용도 찾는다(누르면 보이므로).
  다른 숨긴 구성 요소와 셀 그리기용 구성 요소(`CellRendererPane`, 마지막에 그린 칸의 글을 가짐)는 뺀다. 콤보 상자 항목, 표 내용, 입력란 값은 찾지 않는다.
- 비교: 소문자로 바꾸고 공백을 모두 뺀 글에 찾는 글이 들어 있는지("API키"가 "API 키:"와 일치). HTML 라벨은 태그와 흔한 엔터티를 뺀다.
- 결과: 일치하는 페이지만 목록에 남는다. 고른 페이지가 남으면 그대로, 아니면 첫 일치 페이지. 일치가 없으면 "일치하는 설정이 없습니다"/"No matching settings"
  (`options_search_no_match`)를 찾기 칸 아래에 보이고 마지막 페이지를 그대로 둔다.
- 강조: 보이는 페이지에서 일치한 글을 `JLayer`(`MatchHighlighter`)가 위에 반투명으로 칠한다(`Component.focusedBorderColor`, 채움 알파 56 + 테두리).
  페이지 구성 요소는 바꾸지 않는다. 라벨·체크 상자는 선호 폭(늘어난 체크 상자 전체가 아니라 글), 제목 테두리는 제목 줄, 하위 탭은 탭 자리를 칠한다.
  안에 일치가 있는 하위 탭도 칠해서 숨은 일치가 어느 탭에 있는지 보인다.
- 키: Ctrl+F는 찾기 칸으로(글 전체 선택). 찾기 칸의 Esc는 글이 있으면 지우고(모든 페이지), 비어 있으면 대화상자의 Esc(닫기)로 넘어간다.
  대화상자를 열 때 포커스는 찾기 칸이 아니라 목록에 둔다(첫 페이지 그대로).

### 특정 페이지로 여는 곳

- Chromite Agent 창의 도구 막대 설정 단추와 공급자 미설정 안내의 설정 단추: `AiAssistantPanel.Host.openOptions(OptionsDialog.PAGE_AGENT)`.
  새 대화상자의 Agent 페이지는 첫 탭 Providers를 보인다([ai-agent.md](ai-agent.md) "설정 열기").
- 설정 화면을 글로만 가리키던 곳(2026-11-12, B12): 링크나 메뉴 항목이 그 페이지를 바로 연다. 공통 처리는 `OptionsLinks`
  (`createLink`: 결과 표의 링크 단추와 같은 모양의 "Open Settings" / "설정 열기", `open`: 대화상자의 주인 사슬에서 프레임을 찾고 없으면 메인 창).
  여는 방법은 `OptionsDialog.open(owner, pageId)` 하나이고 페이지 식별자만 쓴다(General은 `OptionsLinks.PAGE_GENERAL` = `"general"`,
  설정 페이지는 클래스 이름).

  | 곳 | 전의 안내 | 지금 | 여는 페이지 |
  |---|---|---|---|
  | Agent 확인 대화상자(`AiConfirmationDialog`) | "항상 허용" 도움말 "Options > Chromite Agent > Policy", 위험 도구 안내 | 확인란·안내 줄 오른쪽 끝에 링크 | Chromite Agent(`PAGE_AGENT`). 하위 탭은 고르지 못해 첫 탭(Providers)이 보인다 — Policy 탭을 고르려면 `OptionsDialog`에 하위 탭 인자가 필요하다(Options 재구성 브랜치 뒤) |
  | 쿼리 기록 대화상자(`QueryHistoryDialog`) | 개수 글 끝 "(Tools > Options)" | 글에서 지우고 개수 글 옆에 링크. Options를 닫으면 보관 일수를 다시 읽는다 | General(Query History 묶음) |
  | Object Explorer "더 읽기" 줄(`ObjectExplorerPanel`) | 도움말 "Options > General > Object Explorer"(도움말은 그대로) | 그 줄의 오른쪽 클릭 메뉴 맨 위에 Page Size Settings... / 한 번에 표시할 개수 설정(다른 줄에서는 숨김) | General(Object Explorer 묶음) |
  | Query Manager 보일 항목(`QueryManagerPanel`) | 도움말 "Tools > Options > Logs"(도움말은 그대로) | 보일 항목 메뉴 끝에 Log Settings... / 로그 설정 | Logs(`LogsOptionsPage`) |
  | 연결 대화상자 Settings(`ConnectionSettingsOverrides`) | "Otherwise the settings of Tools > Options apply." | 안내 옆에 링크 | 그 탭과 같은 설정 페이지(클래스 이름). 연결별 설정을 끈 탭이 보이는 Options 값은 연결 대화상자를 다시 열 때 다시 읽는다 |

  - 확인(2026-11-12, 테스트 에이전트, 150%, 쿼리 기록은 100%도): 쿼리 기록 링크 → General, Query Manager 메뉴 → `LogsOptionsPage`, 연결 설정 탭의 링크 9개 중
    첫·끝 → `SqlExecutionOptionsPage`·`DataTransferOptionsPage`(창 밖 패널이라 주인은 메인 창), Agent 확인 대화상자 WRITE·DANGEROUS → `agent`.
    Object Explorer "더 읽기" 줄의 메뉴 항목은 긴 폴더가 있는 DB가 없어 화면으로 보지 않았다.
  - 상태 줄 커밋 방식 칸의 "Click to open the Auto-commit setting of the connection"(`QueryStatusLine` 287행)은 Options가 아니라 연결 대화상자를 연다.
  - 업데이트 알림은 Options를 열지 않는다.

### 확인 (2026-11-08)

Attach API 테스트 에이전트(EDT에서 Swing 객체를 직접 다룸, OS 입력 없음), 150%, 영어·한국어.

- 첫 페이지 General, 포커스 목록, 목록 25개, 크기·여백 위 실측.
- "timeout"/"시간 제한" → Errors and Timeouts 하나, 절 제목과 설명 글 2곳 강조. "api key"/"API키" → Chromite Agent, Providers 탭·안내·API 키 라벨 2개.
  "token"/"토큰" → Chromite Agent, MCP Server 탭 강조, MCP 탭으로 바꾸면 라벨·안내 강조가 보임. "zzzz-nothing" → 목록 0개, 일치 없음 글.
- Esc(글 있음) → 글 지움, 목록 25개. Esc(빈 칸) → 대화상자 닫힘. Ctrl+F(목록에서) → 포커스 찾기 칸.
- Agent 창 도구 막대 설정 단추, 미설정 안내 단추(`doClick`), `open(owner, "agent")` → 모두 Chromite Agent 페이지, Providers 탭.

## 테마 (2026-11-11, 앱 변경 #38)

사용자 요청(기업 환경 2026-11-09): "테마는 컴퓨터 os 세팅값을 기본값으로 한다".

### 구조

- 선택지: View > Theme와 Options > General > Theme에 **시스템 설정 따르기**(Follow System) / 라이트 / 다크. 저장값은 설정 `ui.theme`
  (`SYSTEM` / `LIGHT` / `DARK`, 이 번들의 작업 공간 설정). 저장값이 없으면 `SYSTEM`. 전에 라이트·다크를 고른 사용자의 `LIGHT`·`DARK`는 그대로 그 테마다.
- `ChromiteTheme`은 설치하는 테마(LIGHT·DARK, 편집기 색도 테마별)이고, `ChromiteTheme.Choice`가 사용자의 선택이다. `Choice.resolve()`가 설치할 테마를 고르고,
  `Choice.apply()`가 저장한 뒤 다르면 설치한다. 메뉴와 Options는 지금 테마가 아니라 저장된 선택을 보인다. Editor Colors의 테마 목록은 그대로 라이트·다크(색은 테마별).
- 운영체제 설정 읽기(`SystemTheme`): Windows는 `HKCU\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize`의 `AppsUseLightTheme`(0 = 어둡게,
  설정 앱의 "앱 모드"), macOS는 `defaults read -g AppleInterfaceStyle`(`Dark`). 그 밖·읽기 실패는 라이트. FlatLaf·JDK에는 이 API가 없다.
  JNA 플랫폼 번들(`com.sun.jna.platform`, 이미 제품에 있음)을 Swing 번들의 Require-Bundle에 더했다.
- 시작: 작업 공간을 잠그기 전(설정을 못 읽을 때)에 운영체제 설정의 테마를 설치한다(전에는 라이트). 기본값 사용자는 메인 창 앞에서 다시 설치하지 않고,
  시작 오류·작업 공간 잠금 대화상자도 운영체제 모습이다. 메인 창을 열 때 저장된 선택의 테마가 다르면 그것으로 바꾼다.
- **실행 중 따라가기:** Windows는 데몬 스레드가 `RegNotifyChangeKeyValue`로 Personalize 키가 바뀌기를 기다리고(폴링 없음), 바뀌면 다시 읽어
  선택이 `SYSTEM`이고 테마가 다르면 바로 바꾼다. macOS는 다른 앱에서 이 앱으로 돌아올 때(창 활성화, 직전 활성 창이 이 앱 것이 아님) 다시 읽는다.
  Linux는 따라가지 않는다(라이트).
- 시작 화면: 런처가 JVM보다 먼저 띄우는 브랜드 그림(어두운 그림)이고 Swing 시작 화면은 같은 그림에 글자만 얹으므로 테마를 쓰지 않는다(바꾸지 않음).
- 업데이트 진행 창: 끝낼 때 지금 설치된 테마(선택을 풀어낸 결과)를 기록(`record.dark`)하고, 도우미 창과 업데이트 뒤 첫 시작 창이 그 테마를 쓴다.
  첫 시작 창은 이제 기록이 라이트일 때도 라이트로 바꾼다(시작 때 운영체제 테마가 먼저 설치되므로). 기록이 없으면 운영체제 테마 그대로.

### 확인 (2026-11-11)

Attach API 테스트 에이전트(EDT에서 Swing 객체를 직접 다룸, OS 입력 없음), 빈 작업 공간, 이 PC는 `AppsUseLightTheme = 0`(어둡게).

- 저장값 없음 → 선택 `SYSTEM`, 테마 DARK. View > Theme: "[시스템 설정 따르기 *] [라이트] [다크]". 감시 스레드 "Chromite system theme watcher"가
  `RegNotifyChangeKeyValue`에서 기다림.
- 라이트 고름 → `ui.theme=LIGHT` 저장, 라이트 설치, 메뉴 "라이트 *". 다시 시작(OS는 어둡게) → 라이트 그대로. 시스템 설정 따르기 → DARK.
- 감시 방식: 같은 JNA 호출을 내 임시 키(`HKCU\Software\ChromiteThemeLookProbe`, 끝나고 지움)에 걸고 값을 쓰면 0 ms 안에 돌아옴(사용자의 Personalize 키는 건드리지 않음).
- **확인하지 못함:** 실제로 Windows 앱 모드를 바꿨을 때 실행 중인 앱이 바뀌는 것(사용자 PC 설정을 바꾸지 않음), macOS 전체.

## 옵션 화면 모양과 저장 (#59)

사용자 요청(2026-11-11, 참고 화면 받음): "옵션화면의 스타일을 첨부한 것과 같이 세련된 스타일로 변경한다". 저장 방식(사용자 결정, Turbrix와 같은 방식):
"토글은 바로 반영되게 하고, 나머지는 설정값을 변경할 경우 저장 버튼을 활성화해서 저장할 대상이 있는지 사용자가 알 수 있게 하는 방법을 쓴다".
참고 화면은 다른 앱의 설정 화면이다. 배치 방식만 따르고 그 앱의 이름·아이콘·문구·색은 쓰지 않았다(Chromite 테마 토큰과 아이콘 팩).

### 모양

- **왼쪽 목록:** 맨 위 찾기 칸(고정), 작은 회색 묶음 제목 아래 아이콘 + 이름 항목, 넉넉한 줄(위아래 7), 선택은 FlatLaf의 둥근 선택(`List.selectionArc`).
  묶음 제목은 고를 수 없다(키보드·마우스로 고르면 움직인 방향의 다음 페이지). 목록 오른쪽에 가는 구분선(`Chromite.dividerColor`). 최소 폭 236.
- **묶음(정한 기본값):** 일반(General, Object Explorer, Notifications, Logs) / 편집기(Editor, Editor Colors, Code Completion, Query Execution, Templates) /
  결과(Query Results, Binary and LOB, Data Formats, Data Transfer) / 연결(Connections, Connection Types, Errors and Timeouts, Metadata,
  Client Identification, Drivers) / 데이터베이스(Oracle, PostgreSQL, Altibase, CUBRID, H2, Mimer SQL) / Chromite(Chromite Agent, Updates). 업데이트 한 항목만의 묶음을
  두지 않고 Agent와 함께 "Chromite" 묶음에 두었다. 페이지 식별자는 그대로라 `OptionsDialog.open(owner, pageId)`는 바뀌지 않는다.
- **항목 아이콘:** 아이콘 팩의 것을 쓴다(General `settings`, Object Explorer `object-explorer`, Editor `file-sql`, Query Results `results`,
  Connections `connection`, Drivers `connect`, 데이터베이스 페이지 `database`, Agent `ai-assistant`, Updates `refresh` 등). 생성기
  (`tools/branding/gen_ui_icons.py`)에 `palette`(Editor Colors)와 테마 단추 셋(`theme-system`, `theme-light`, `theme-dark`)을 더했다(두 팩, 밝게·어둡게).
- **오른쪽 페이지(`OptionsForm`):** 공통 행 도우미 `OptionsDialog.addSection`·`addRow`가 `OptionsForm`으로 그려 모든 페이지(약 40개, 연결 대화상자
  Settings의 같은 페이지 포함)가 한 번에 바뀐다. 페이지 코드는 그대로다.
  - 절: 굵은 제목(`font: +1 $semibold.font`) 아래 둥근 카드(테두리 `Component.borderColor`, 모서리 `radius.control`). 저장 표준의 "칸마다 테두리와 제목"과
    참고 화면의 굵은 절 제목·가는 줄을 함께 따랐다.
  - 행: 왼쪽 이름과 그 아래 회색 설명(`Chromite.secondaryForeground`, 전에는 컨트롤 오른쪽에 있던 도움말), 오른쪽 끝에 컨트롤, 행 사이 가는 선
    (`Chromite.dividerColor`), 위아래 9. 이름과 컨트롤이 한 줄에 들어가지 않으면 컨트롤을 이름 아래로 내린다(폭에 따라 높이가 바뀜).
  - 체크 상자 행: 상자 글을 왼쪽 이름으로 옮기고 상자는 오른쪽 끝에 둔다(이름을 눌러도 바뀜, 사용 가능 여부·도움말을 이름이 따름).
    켜고 끄는 토글은 스위치 모양(`OptionsForm.SwitchIcon`, 켜짐 = 주 단추 바탕색(강조색), 꺼짐 = 체크 상자 테두리 색)이다. 값의 일부인 체크 상자
    (`OptionsForm.VALUE_CHECK_BOX`: 연결 유형의 칸, Maven 저장소 대화상자의 Snapshot)는 체크 상자 모양 그대로다.
  - 이름 없는 행(안내 글, 여러 상자를 담은 패널)은 행 전체 폭에 왼쪽부터. 행이 없는 절(표·미리 보기를 페이지가 직접 넣는 절)은 제목만 보인다.
  - 넓은 여백: 페이지 자리 위 8(페이지의 12와 합쳐 20), 좌우 28, 아래 20. 페이지는 세로로 스크롤되는 칸 안에 있고 칸의 폭을 따른다.
  - 표가 큰 페이지(Templates, Data Formats, Connection Types, Agent 하위 탭, Editor Colors)는 폭을 쓰는 지금 구조를 그대로 두고 여백·절 제목만 바뀐다.
- **테마:** General > 환경 > 테마는 아이콘 단추 셋(시스템·밝게·어둡게)의 둥근 묶음이다(`Chromite.island.canvas` 바탕, 도구 막대 토글 단추).
  도움말과 접근성 이름은 `ChromiteTheme.Choice`의 이름이다. 값이라 [저장]에서 적용한다.
- **창:** 여는 크기 1080×760(UIScale, 화면 작업 영역의 90% 이내), 최소 760×520. 전에는 pack 크기 × 1.18이었는데, 행이 넉넉해져 가장 긴 페이지에
  맞추면 창이 화면보다 커지므로 고정 크기 + 페이지 스크롤로 바꿨다.
- 글꼴과 글자색은 바꾸지 않았다(이웃 작업: 글자 선명도·대비). 새 토큰도 없다.

### 저장 (Turbrix 저장 표준, `OptionsSaving`)

Turbrix의 #722 "저장 표준"(STYLE_GUIDE 5.12, `apps/desktop/src/shell/settingsPage.ts`, `SettingsFooter.tsx`, `Options.tsx`)을 그대로 따랐다(읽기만 함).

| 종류 | 예 | 반영 |
|---|---|---|
| 토글 | 설정 하나를 켜고 끄는 체크 상자(스위치) | 누르면 바로 저장. 바뀐 수에 들지 않음 |
| 값 | 숫자·글 칸, 선택 상자, 테마 단추 묶음, 표 편집(연결 유형, 템플릿, Maven 저장소, 권한 정책, 데이터 형식), API 키·[키 지우기] | [저장]으로만. 바뀐 수에 듦 |
| 동작 | Test, 지금 확인, 토큰 다시 만들기·복사, 찾아보기, 드라이버 관리자 열기 | 값을 저장하지 않음. 화면의 저장하지 않은 값을 씀(Test) |

- **아래 줄(`OptionsSaving.Footer`):** 페이지 아래에 고정(스크롤해도 보임, 위에 가는 구분선). [저장](주 단추 모양, `Button.default.*` 색을 스타일로 줌 —
  루트 창의 기본 단추가 아니라 글 칸의 Enter로 저장되지 않음) [되돌리기], 그 옆에 "저장하지 않은 변경 N개"/"N unsaved changes"(1개는 단수).
  바뀐 값이 없으면 두 단추가 꺼지고 글이 없다. 값이 없는 페이지(Updates: 토글과 동작만)는 줄을 숨긴다.
- **칸(`OptionsSaving.Part`):** 이름, 바뀐 수, 저장, 되돌리기. [저장]은 바뀐 칸을 차례로 저장하고, 실패한 칸은 값이 화면에 남고 이름을
  "저장하지 못함: {이름}. 값은 그대로 있습니다. 그 칸에서 확인하세요."로 단추 줄 위에 한 줄로 보인다(이유는 도움말). 다른 칸은 저장된다. 성공 알림은 없다.
  - General: 환경(테마·아이콘 스타일), Object Explorer, Query Editor(완성 지연), Query History, Query Library. Editor: 글꼴, 서식. Editor Colors: 한 칸
    (테마·항목별 다른 색 설정의 수). Templates, Connection Types: 한 칸(바뀐·더한·지운 항목 수). Chromite Agent: 제공자마다, 권한 정책, MCP 포트.
  - 모델 키 페이지(`SettingsPage` 20개): `OptionsSaving.SettingsPagePart`가 페이지의 `save(Writer)`를 저장소 위의 기록용 층(`StagingStore`)에 돌려
    바뀔 키를 얻는다. 그 수 + 저장소 밖 값(`SettingsPage.getOtherChangeCount`: Drivers의 프록시 인증 정보·저장소 목록, Logs의 디버그 로그 한도)이 바뀐 수다.
    되돌리기는 `load(getGlobalStore())` + `revertOther()`. 페이지 클래스는 거의 고치지 않는다.
  - 토글 저장: 토글을 누르면 직전에 센 바뀐 키와 지금 바뀐 키를 비교해 그 사이에 바뀐 키만(같이 바뀐 상자 포함, 예: Code Completion의 이름 형식 둘)
    바로 쓰고 저장한다. 값 칸의 저장하지 않은 변경은 그대로 남는다. 저장은 키의 타입대로(`setValue(boolean)` 등) 해서 듣는 쪽이 받는 값의 타입이 같다.
  - 다시 세기: 페이지의 값 컨트롤(글 칸, 숫자, 선택 상자, 단추, 표 모델)에 듣는 것을 달고, 이 창의 마우스 놓기·키 놓기 뒤에도 EDT 다음 차례에 한 번
    센다(표 모델이 알리지 않는 편집도 셈). 표 셀을 편집하는 동안은 세지 않는다(데이터 형식 페이지의 저장이 편집을 끝내므로).
- **떠날 때·닫을 때:** 바뀐 값이 있는 페이지에서 다른 페이지를 고르거나 창을 닫으면(×, Esc) "저장하지 않은 변경"/"{페이지}에 저장하지 않은 변경이
  있습니다. 저장할까요?"를 [저장](기본) [버리기] [취소]로 묻는다. Esc = 취소. 저장이 실패하면 그 페이지에 머문다. 묻는 동안 목록 선택은 지금 페이지로
  돌아가 있다(목록 이벤트 안이 아니라 그 뒤에 묻는다). 바뀐 값이 있는 페이지는 찾기가 걸러도 목록에 남고 앞에 보인다.
- **확인/취소 없앰(원칙 4):** OK·Cancel 단추와 전체 저장(`OptionsDialog.apply`, `applyStep`), 페이지마다의 `apply()`(Updates, Agent,
  Templates·Connection Types는 `save`/`revert`로), 저장 실패 대화상자와 그 문구(`options_save_failed*`, `ai_options_save_failed`, `ai_policy_save_failed`,
  `ai_options_title`, `editor_templates_cant_save`, `editor_templates_title`, `drivers_proxy_save_error`, `drivers_maven_save_error`)를 지웠다.
  저장 실패는 아래 줄로 알린다. 보안 저장소 실패의 설명(`ai_options_save_failed_secure_storage`)은 예외 글로 남겨 아래 줄 도움말에 보인다.
- 연결·트랜잭션 안전에 영향을 주는 설정(자동 롤백, 조회 트랜잭션 끝내기, 유휴 연결 끊기)은 Connection Types 표의 칸이라 값이다([저장]으로 저장하고
  열린 세션의 커밋 방식은 전처럼 `AutoCommitApplier`가 묻는다). 즉시 적용 토글이 아니므로 켤 때 안내 줄은 따로 두지 않았다.

### 이웃 작업

- 글자 선명도·대비(#43/#55, 테마 색·글꼴)는 손대지 않았다. 그 작업이 General에 더한 "UI 글꼴" 행(아래 "UI 글꼴")은 이 행 모양에 들어가고
  환경 칸의 값으로 센다([저장]으로 저장, 즉시 적용 토글 아님).

### 고친 버그: Notifications의 끄기

- 원인: 두 키(`agent.long.operation.notify`, `.timeout`)는 등록된 기본값이 없고 페이지는 "설정 없음 = 켬, 30초"로 읽는데
  (`SwingSystemAgent.isLongOperationNotify`), 저장은 `getBoolean`/`getLong`(설정 없음 = false, 0)과 비교했다. 그래서 열기만 해도 기본값을 다시 썼고
  (새 저장 표준에서는 "바뀐 값 2개"로 보였음), 끄기는 `setValue(false)`가 등록되지 않은 기본값(false)과 같아 저장소가 키를 지워 다시 켬으로 읽혔다
  (`BundlePreferenceStore.putBoolean`). 새 작업 공간에서 끄기가 저장되지 않던 오래된 버그다.
- 고침: 읽는 방식과 비교하고, 끔은 글자 "false"로 쓴다(`NotificationsOptionsPage.save`). 같은 방식(등록 기본값 없이 `contains`로 읽는 키)의 다른
  페이지는 없다(모든 페이지를 열어 바뀐 수 0 확인).

### 확인 (2026-11-12)

Attach API 테스트 에이전트(EDT에서 Swing 객체를 직접 다룸, OS 입력 없음), 빈 작업 공간.

- 25개 페이지를 하나씩 열어 바뀐 수 0(Notifications 고친 뒤), Updates는 아래 줄 없음. 창 1080×760, 최소 760×520. 목록에 묶음 제목 6개.
- 한국어 150% 어둡게: General(UI 글꼴 행 포함, 아래 설명 글), Query Execution, Connection Types, Chromite Agent, Data Formats, Editor, Editor Colors,
  Query Results, 찾기("시간 제한") 화면. 영어 100% 밝게: General, Query Execution, Connections, Templates, Connection Types, Agent, 찾기("timeout").
- 값: 완성 지연 300 → "저장하지 않은 변경 1개", [저장] 켜짐. 테마 단추 어둡게 → 2개. 다른 페이지 고름 → 질문(저장·버리기·취소), 취소 → 그대로,
  [되돌리기] → 0개. 문 구분 기호 ";;" → 1개, 저장소는 ";" 그대로, 페이지를 떠나며 [저장] → ";;" 저장되고 Editor로 넘어감. UI 글꼴 → 1개(값).
- 토글: 변수(`sql.variables.enabled`)를 누르면 바로 false/true로 저장되고 바뀐 수 0. 문 구분 기호를 바꾼 채 토글을 누르면 토글만 저장되고
  구분 기호는 저장되지 않은 채 1개로 남음. DROP 확인 토글은 바로 바뀜. Notifications 끄기 → `false` 저장, 켜기 → `true`.
- 닫기: 값 바꾼 채 닫기 → 질문, [버리기] → 닫힘, 다시 열면 0개. 값 없이 닫기 → 바로 닫힘. 찾기 중 바뀐 값이 있는 페이지(Query Execution)는
  일치하지 않아도 목록에 남고 선택된 채 보임.
- **확인하지 못함:** 저장 실패 줄(일부러 실패시킬 방법이 없음: 코드 경로만), macOS, 실제 마우스·키 입력(모두 Swing 객체로 다룸).
## UI 글꼴 (2026-11-12, 앱 변경 #43 → #67)

**지금(앱 변경 #67): Options에 UI 글꼴 행이 없다.** 사용자 결정(2026-11-12) "vscode와 같이 변경한다": UI 글꼴은 운영체제 글꼴 하나다
(Windows Segoe UI + 한글 맑은 고딕, macOS 시스템 글꼴, 크기 13). 구조와 측정은 [design-spec.md](design-spec.md) "적용 현황 — 운영체제 UI 글꼴 13".

- 지운 것: General > Environment의 **UI 글꼴** 행(자동·Pretendard·시스템 글꼴과 안내 글), `UiFont`(선택과 저장, 번들 Pretendard 등록),
  `ChromiteSwingApplication.openMainWindow`의 글꼴 비교, 문구 키 `options_ui_font`·`options_ui_font_hint`·`ui_font_auto`·`ui_font_system`(영어·한국어).
- 저장된 설정 `ui.font`(`AUTO` / `PRETENDARD` / `SYSTEM`)는 읽는 곳이 없어 무시된다. 옮기지 않는다(메인 세션 결정).

이전(#43, 2026-11-12 오전): 회사 PC(클라우드 VDI, 100% 배율)에서 Chromite 글자만 흐리다는 보고로 UI 글꼴 선택을 두었다. 자동(기본값)은 기본 화면 배율이
150% 미만이면 시스템 글꼴(FlatLaf의 `win.messagebox.font`: 한국어 Windows는 맑은 고딕 12), 그 이상이면 번들 Pretendard 12였다. 원인 측정은
design-spec "적용 현황 — 글자 선명도와 대비".

## 잘리던 한 줄 안내 (2026-11-12, 앱 변경 #71 b)

- **결함:** Chromite Agent > MCP 서버의 설명(영어 모든 배율, 한국어 100%에서 2px 모자람)과 템플릿 페이지 아래 안내(모든 구성)가 말줄임표로 잘렸다.
  #228로 대화상자가 작아지고 #236으로 글자가 13이 된 뒤다.
- **원인:** 두 글이 한 줄 `JLabel`이었고 배치(GridBag의 열, BorderLayout 아래)가 준 폭이 글보다 좁았다.
- **고침:** `WrappingNote`(읽기 전용 `JTextArea`, 라벨 글꼴): 자리가 있으면 한 줄, 없으면 줄을 바꾼다. 선호 폭은 한 줄 폭이고 높이는
  배치가 준 지금 폭에서 접은 줄 수다. 폭이 바뀌면 한 번 다시 배치한다. 글은 줄이지 않았다.
- **줄 바꾸는 자리(2026-11-12, 검토 후속):** 공백에서만 바꾼다(모든 언어, 한국어의 keep-all). 줄 하나보다 넓은 낱말 하나만 글자 사이에서 끊는다(잘리거나 밖으로
  그려지지 않게). 처음 판은 `JTextArea`의 줄 바꿈을 썼는데, Swing은 유니코드 줄 나눔 규칙대로 한글 음절 사이 어디서나 끊어 "…127.0.0.1에서만 받습니 / 다."
  (MCP 설명, 한국어 100%), "…를 설정 / 하세요."(Agent 설정 안내, 한국어 150%)가 되었다. 이제 `WrappingNote.wrap`이 줄을 나누고 직접 그린다(숨은 문자를 넣지 않아
  글꼴과 상관없음). 영어는 전과 같다(공백에서만 바뀌던 그대로). 고친 뒤 "…127.0.0.1에서만 / 받습니다.", "…모델)를 / 설정하세요.".
- **검사:** 테스트 에이전트가 옵션의 모든 페이지와 Chromite Agent 탭(제공자, 권한 정책, MCP 서버, 감사 기록)에서 보이는 `JLabel`·단추의 글을
  `SwingUtilities.layoutCompoundLabel`로 다시 배치해 말줄임표가 생기는지, `WrappingNote`의 선호 높이가 실제 높이보다 큰지 셌다.
  고친 뒤 한국어·영어 × 100%·150% × 밝은 새로 시작·어두운 전환 뒤 모두 **0**. 고치기 전 잘린 것은 위 둘뿐이었다(점검 에이전트 기록).
  `OptionsForm` 행의 회색 설명은 한 줄 라벨 그대로다(지금 잘리는 것 없음. 행이 좁으면 컨트롤을 아래로 내림).

### 메시지 대화상자도 같은 줄 바꿈 (2026-11-12, 앱 변경 #82, `chromite/small-fixes-r3`)

- **결함(#242 검토):** SSH 호스트 키 질문에서 "…입니 / 다.", "넣 / 으십시오."처럼 한국어 낱말 가운데서 줄이 바뀌었다. 같은 질문을 재현하면
  "연결할까 / 요?", "바뀌 / 었을", "않았 / 습니다"였다.
- **근본 원인:** 메시지·확인·경고·오류 대화상자의 글은 `SwingPlatformUI.createMessageComponent`가 만드는 `JTextArea`(줄 바꿈 + 낱말 단위)다.
  Swing의 줄 바꿈 보기(`WrappedPlainView`)는 줄 나눔 위치를 `BreakIterator`로 찾아 한글 음절 사이 어디서나 끊는다. `WrappingNote`가 고친 것과 같은 원인이다.
- **고침(구현 하나):** `WrappingNote`의 줄 끝 규칙을 `WrappingNote.breakOffset`으로 떼어 `wrap`과 새 `WrappingNote.MessageArea`가 함께 쓴다.
  `MessageArea`는 평범한 읽기 전용 `JTextArea`(포커스·선택·복사 그대로)이고, 테마의 글 상자 UI(`FlatTextAreaUI`)에 줄 바꿈 보기만 바꿔 넣는다
  (`WrappedPlainView.calculateBreakPosition`이 `breakOffset`을 부름). 양방향·복합 글(문서의 `i18n` 속성)은 Swing 보기 그대로 둔다.
  줄 하나보다 넓은 낱말(파일 경로, SQL, URL)만 글자 사이에서 끊으므로 잘리지 않는다.
  이 보기는 글 상자가 낱말 단위로 줄을 바꿀 때(`lineWrap`과 `wrapStyleWord`)만 쓴다(#82 검토 후속). 줄을 바꾸지 않으면 Swing의 `PlainView`,
  글자 단위로 바꾸면 Swing의 `WrappedPlainView` 그대로다. 두 속성이 바뀌면 기본 UI가 보기를 다시 만들므로(`BasicTextAreaUI.propertyChange` →
  `modelChanged`) 선택도 따라간다. 확인: 새 `MessageArea` → `PlainView`, `lineWrap`만 켬 → `WrappedPlainView`, 둘 다 켬 → `SpaceWrappedView`,
  `lineWrap` 끔 → `PlainView`, `createMessageComponent`의 글 → `SpaceWrappedView`. 복사는 글 상자의 전송 처리기로 별도 클립보드 객체에 해서 확인했다.
- **바꾼 곳:** `SwingPlatformUI.createMessageComponent`(메시지·확인·경고·오류 대화상자, JSch·SSHJ 질문, SQL 확인, 오류 대화상자 `ErrorDialog`,
  실행 제한·변경 제한 안내 등 이 메서드를 쓰는 모든 곳), `MaintenanceDialog`의 실행 확인 글, `SchedulerCommands`의 이벤트 상태 대화상자 글,
  `DriverBundleCreateDialog.createHint`(드라이버 묶음 만들기·설치 대화상자의 안내).
- **보고 그대로 둔 곳(이유):** `AiConfirmationDialog`는 줄을 바꾸지 않는 한 줄 라벨이다(이 결함 없음). HTML 라벨로 접는 안내 8곳은 대화상자마다 배치를
  봐야 해서 이때 남겼고, #90에서 고쳤다(아래 "HTML 라벨 안내": 1차 7곳, 2차에서 굵은 글씨가 있는 `ResultSetExport`).
  대화상자 밖의 글(`NotificationToast`, `AccessNoticeBar`, `DiskUsagePanel`, Chromite Agent 패널의 오류·안내, `AiOptionsPage` 경고), 로그·메시지 창
  (`DatabaseTaskDialog`, `MaintenanceDialog`의 메시지, `ExecutionTracePanel`, `ProcedureDebuggerPanel`, `ServerLogPanel`, `AgentJobHistoryPanel`), 마법사 요약,
  편집 칸(입력, 식, 설명 편집), 라이선스 원문, `DataTransferWizard`의 오류 칸도 그대로다. 도구 설명은 Swing 기본(HTML)이며 바꾸지 않았다.
- **확인(이 브랜치 빌드, 한국어 150%·영어 100%):** 호스트 키 확인 질문 "… 계속 / 연결할까요?", 경고 "… 방금 / 바뀌었을 수 있습니다", "연결하지 /
  않았습니다", 긴 경로는 줄보다 넓어서만 글자 사이에서 끊김, 오류 대화상자의 긴 jar 경로도 잘리지 않음. 글 선택·복사 그대로(선택한 글이 클립보드에 들어감).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 위 "바꾼 곳"의
  모든 대화상자 글의 줄 바꿈과 높이, `WrappingNote`를 쓰는 안내(규칙은 같고 구현만 나눔).

### HTML 라벨 안내 (2026-11-13, 앱 변경 #90, `chromite/html-label-wrapping`)

- **결함:** 줄을 바꾸려고 `<html>` 글을 넣은 `JLabel` 안내가 Swing HTML 보기의 줄 바꿈으로 한국어 낱말 가운데서 끊었다. 측정(이 브랜치의 테스트 에이전트,
  고치기 전 devel a0ef7da598): 연결 내보내기 "저장된 비밀번호 / 는", 연결 가져오기 "넣으세 / 요.", 셸 명령 승인 "다시 묻습 / 니다.", 설정 내보내기
  "함께만 갑 / 니다.", 다른 도구에서 가져오기(한국어 100%) "SSH 비밀번 / 호", 연결 대화상자 Additional Parameters 탭의 URL 안내 "매개 변 / 수",
  "(추가 / …)". URL 안내는 `<html>`만 있고 폭이 없어 높이가 한 번 늦게 따라가 가장 작은 크기(520×480)에서 셋째 줄이 잘렸다(영어도).
- **근본 원인:** #71·#82와 같다. HTML 라벨은 `javax.swing.text.html`의 줄 나눔(유니코드 규칙, 한글 음절 사이 어디서나)을 쓴다.
- **고침(구현 하나):** 그 안내를 `WrappingNote`로 옮겼다. 줄 끝 규칙은 `WrappingNote.breakOffset` 그대로다.
  - `WrappingNote(text, wrapWidth)`: `pack()`하는 대화상자에서 한 줄 폭이 대화상자 폭이 되지 않게 가장 넓은 폭을 준다. 선호 폭은 한 줄 폭과 그 폭 중
    작은 것, 배치 전 높이는 그 폭에서 접은 줄 수다. 폭은 대신한 HTML 라벨이 실제로 쓰던 폭이다: Swing HTML은 CSS `px`를 1.3배로 그려 `width:420px`가
    546px이었다(측정: 라벨 글 폭 546, 676, 390, 598, 988). 그래서 420→546, 520→676, 300→390, 460→598, 760→988로 옮겼다.
  - 배치가 더 넓은 폭을 주면(`fill`이 `HORIZONTAL`인 칸, 넓힌 대화상자) 그 폭에서 접는다. HTML 라벨은 `body` 폭에 묶여 있었다.
  - 글꼴: `WrappingNote`의 UI가 라벨 글꼴을 기본 글꼴로 넣고, 그 뒤에 부르는 쪽의 FlatLaf 스타일이 적용된다. 셸 명령 페이지의 작은 글씨(스타일 클래스
    `small`, 11)가 테마를 바꾼 뒤에도 남는다(확인: 열린 채로 어둡게→밝게 바꾼 뒤 글꼴 11). 색은 전처럼 `setForeground` 값이라 테마를 바꾸면 기본 글자색이
    된다(고치기 전 HTML 라벨과 같음, 범위 밖).
- **바꾼 곳:** `ConnectionExportDialog`(암호 안내, 546), `ConnectionImportDialog`(경고 아이콘 + 안내, 988), `ConnectionTransferCommands.chooseForeignSource`
  (546), `ConnectionShellCommandsPage`(작은 글씨 안내, 390), `SwingShellCommandsService.createNote`(셸 명령 승인과 `ExecutionApprovalDialog`의 문단, 676),
  `SettingsExportDialog`(598), `SettingsImportDialog`(경고 아이콘 + 안내, 988), `ConnectionSettingsPanel`의 URL 안내(370: 대화상자 가장 작은 폭 520에서
  필드 칸 폭이라 대화상자 폭을 정하지 않음). 경고 아이콘은 라벨 아이콘 대신 왼쪽 `JLabel`(같은 간격 `iconTextGap`, 세로 가운데). 문구는 바꾸지 않았다.
  `settings_url_note`의 `<html>…</html>`만 영어·한국어 파일에서 지웠다.
- **배치:** 대화상자 폭은 그대로다(측정한 기본 크기: 연결 내보내기 598, 다른 도구 584, 셸 승인 762, 초기화 SQL 승인 762, 설정 내보내기 636, 연결
  대화상자 640, 한국어 150%). 다른 점 둘: 연결 내보내기는 한국어 150%에서 18px 높아졌다(598×579→598×597). `pack()` 때 546px에서 공백으로만 접으면 세 줄이고,
  배치가 준 552px에서는 두 줄이라 남는 한 줄 높이가 표로 간다. 설정 가져오기 미리 보기는 안내가 짧으면 표 폭만큼 좁아졌다(1061→1028, HTML `body` 폭이
  안내가 짧아도 988px을 차지했다). 연결 가져오기는 1px 넓다(1061→1062).
- **검사(테스트 에이전트, 화면 캡처 없이 각 대화상자의 루트 창을 그림):** 대화상자를 실제 정적 메서드로 열고 기본 크기, 고치기 전 대화상자의 최소 크기
  (두 빌드 같은 크기), 200px 넓힌 크기에서 안내가 그리는 줄을 셌다. HTML 라벨은 `BasicHTML` 보기의 줄(행)을, `WrappingNote`는 `getLines`를 읽고,
  줄 끝이 공백인지(아니면 줄보다 넓은 낱말 하나인지), 필요한 높이가 실제 높이보다 큰지(1px 허용, 150% 창 크기 반올림), 한 줄 라벨의 말줄임표를 셌다.
  | 구성 | 고치기 전: 줄 / 낱말 가운데 / 잘림 | 고친 뒤: 줄 / 낱말 가운데 / 잘림 |
  |---|---|---|
  | 한국어 150% 밝은 테마 | 73 / 15 / 1 | 69 / 0 / 1 |
  | 한국어 100% 밝은 테마 | 76 / 18 / 1 | 71 / 0 / 1 |
  | 영어 100% 밝은 테마 | 85 / 0 / 1 | 79 / 0 / 1 |
  | 한국어 150% 어두운 테마(2개) | 11 / 3 / 0 | 12 / 0 / 0 |
  | 한국어 150% 열린 채 테마 전환(2개) | 9 / 3 / 0 | 9 / 0 / 0 |
  남은 잘림 1은 두 빌드 모두 연결 대화상자 520×480에서 Options 탭 칸이 URL 안내 탭을 다 담지 못해 안내 아래가 가려지는 것이다(배치 문제, 범위 밖.
  고치기 전에는 안내 자신의 높이도 한 줄(18px) 모자랐다). 줄보다 넓은
  낱말은 없었다. 영어 줄은 초기화 SQL 승인 하나만 다르다(안내가 대화상자 폭을 받아 한 낱말씩 앞 줄로). 기본 단추와 포커스 순서는 모든 대화상자에서 같았다
  (안내는 포커스를 받지 않음). 내보내기에서 비밀번호 포함을 끄고 켜면 안내 글이 바뀌고 높이가 따라간다.
- **배치 최소 크기:** 안내의 최소 폭이 가장 긴 낱말이 되어 대화상자 배치의 최소 폭이 작아졌다(예: 설정 내보내기 영어 644→560). 창은 배치 최소 크기를
  강제하지 않으므로(전에도 그보다 좁게 끌 수 있었음) 사용자가 그만큼 좁히면 안내가 더 많은 줄을 원하고 높이가 그대로인 창에서 아래가 모자란다(영어에서
  설정 내보내기 1줄, 연결 가져오기 1곳). 전에는 같은 폭에서 HTML 라벨이 높이를 늘리지 못해 잘렸다.
- **1차에서 남긴 곳:** 같은 원인의 나머지 안내는 2차에서 고쳤다(아래 "HTML 라벨 안내 2차"). `<br>`만 쓰고 폭이 없는 `pack()` 대화상자의 글
  (`gridnav_vkey_intro`, `gridvirt_*_intro`, `library_roots_hint`, `QueryLibraryThresholdsDialog` 도움말, `ScriptPreviewDialog` 머리글)은 문단마다 한 줄로
  놓여 줄이 바뀌지 않으므로 그대로다.
- **도구 설명:** 도구 설명은 한 곳에서 접지 않는다. FlatLaf `FlatToolTipUI`는 `\n`에서만 줄을 나누고, HTML 도구 설명은 폭이 없어 `<br>`에서만 나눈다
  (`setToolTipText` 399곳 132개 파일, 폭을 정한 HTML 도구 설명 0). 그래서 낱말 가운데서 끊기는 도구 설명은 없고, 긴 글은 한 줄로 넓게 보인다. 바꾸지 않았다.
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 위 대화상자들의 배치와 높이, `WrappingNote`를 쓰는 다른 안내(옵션 MCP 설명·템플릿 안내, Agent
  패널 안내: 폭을 주지 않으면 전과 같음, 글꼴을 넣는 순서만 바뀜).

### HTML 라벨 안내 2차 (2026-11-13, 앱 변경 #90 검토 후속, `chromite/html-label-wrapping`)

#### 경고 아이콘과 안내의 세로 맞춤
- **결함(1차 검토):** 연결 가져오기·설정 가져오기 미리 보기에서 한 줄 안내가 아이콘 가운데보다 위에 있었다. 1차의 `BorderLayout`은 안내 칸을 아이콘 높이만큼
  늘렸고 `WrappingNote`는 위에서부터 그린다. 고치기 전 라벨은 아이콘과 글 묶음을 서로 가운데에 맞췄다.
- **고침:** `WrappingNote.withIcon(icon, text, wrapWidth)` 하나를 두 대화상자가 쓴다. `GridBagLayout` 한 줄에 아이콘과 안내를 두고 둘 다 선호 높이로 세로 가운데
  (안내는 가로로 채움). 안내의 폭·높이 규칙(`wrapWidth`, 접은 줄 수의 높이)은 그대로다.
- **측정(글 묶음 가운데 − 아이콘 가운데, 논리 px):** 한 줄 안내가 1차(`BorderLayout`)에서 연결 가져오기 −9, 설정 가져오기 −7(위로)이었고 2차에서 0이다(한국어 150%·100%, 영어 100%,
  기본·최소 크기 모두). 두 줄 이상인 안내는 1차에서도 0이었다. 고치기 전(devel) 라벨은 `layoutCompoundLabel`이 아이콘과 글 묶음을 서로 가운데에 둔다.

#### HTML 라벨로 접던 나머지 안내
- **바꾼 곳(모두 `WrappingNote`, 줄 끝 규칙 `breakOffset`):** `ObjectFilterDialog`의 마스크 안내, `QueryVariablesDialog`의 안내, `UpdateUi` 실패 메뉴의 설명
  (팝업 메뉴는 어떤 `JComponent`든 담으므로 `WrappingNote`를 그대로 넣었다. 가장 넓은 폭 364 = 280 CSS px × 1.3. 쓰이지 않게 된 `escapeHtml`을 지움),
  `DataTransferObjects.createNote`(반환형을 `JTextArea`로: 부르는 곳 `DataExportWizard`·`DataImportWizard`·`DataImportTargetPage`의 칸 형식을 바꿈.
  `DataImportTargetPage`는 `setText`에 HTML 없이 글을 넣음. `DataTransferExtractPage`·`DataTransferOptionDialogs`·`DatabaseCopyPages`의 매핑·불러오기 안내는
  코드 변경 없이 따라옴), `DatabaseCopyPages`의 매핑 문제 줄(`<br>`로 잇던 HTML → 문단마다 `\n`), `AiOptionsPage` 권한 정책 규칙(`withIcon`, 옵션 창 최소
  크기 760×520에서 한국어가 낱말 가운데서 끊겼다: 측정 고치기 전 760×520에서 세 규칙 모두 두 줄, 낱말 가운데 3곳(한국어 150%)·2곳(100%)).
- 폭을 주지 않은 HTML 라벨은 선호 폭이 한 줄 폭이었다. `WrappingNote`도 폭을 주지 않으면 선호 폭이 한 줄 폭이라 배치가 바라는 폭은 같다.
- **그대로 둔 것:** `DatabaseCopyPages`의 대상 안내(`destination_note`)는 대상 이름이 문장 가운데서 굵게(`<b>`) 보여 HTML 라벨로 남겼다(`createNote`를
  쓰지 않고 이 클래스에서 만든 라벨). 측정: 대상을 고른 뒤 한 줄(한국어 150% 373px, 100% 388px, 영어 406px. 쓸 수 있는 폭은 기본 571·563px, 최소 크기 431·423px)이라 시험한
  구성에서는 줄이 바뀌지 않는다. 이름이 길어 줄을 넘기면 한국어 낱말 가운데서 끊길 수 있다(굵은 글씨를 어떻게 할지는 사용자 결정).

#### Swing 단어 줄 바꿈을 쓰던 글 상자
- **원인:** `JTextArea`의 `lineWrap` + `wrapStyleWord`는 Swing의 `WrappedPlainView`가 줄 끝을 `BreakIterator`로 찾아 한글 음절 사이에서 끊는다(#82와 같음).
- **고침:** 글 상자 그대로 `WrappingNote.MessageArea`를 쓴다(크기·선택·입력·글꼴은 Swing 그대로, 줄 끝만 `breakOffset`). `MessageArea`의 `final`을 풀고
  행·열 생성자를 두었다. 곳마다 고른 것과 이유:
  - `DatabaseTaskDialog.FormPanel.note`(36곳): 안내지만 선호 폭 1(폭은 양식 칸이 정함)과 폭이 바뀌면 다시 배치하는 익명 하위 클래스가 있다.
    `WrappingNote`는 선호 폭이 한 줄 폭이라 양식이 페이지보다 넓어져 `GridBagLayout`이 최소 크기 배치로 바뀐다. 그래서 같은 하위 클래스를 `MessageArea`에서 만든다.
  - `TaskScheduleDialog.note`: 안내지만 `fitWidth`가 글 상자의 높이 계산으로 선호·최소 크기를 고정한다(`pack()` 전) → `MessageArea`.
  - `MaintenanceDialog`의 상태 칸, `PropertiesPanel`의 설명 칸, `SchedulerTablePanel`의 세부 칸: 서버 글이나 오류가 들어가고 크기를 글 상자가 정한다 → `MessageArea`.
  - `AdminGridTabs.createText`(빈 표·읽을 수 없음 안내): 페이지 전체를 차지하고 서버가 준 이유가 들어갈 수 있다 → `MessageArea`.
  - `QueryLibraryPanel`의 Git 커밋 메시지(입력 칸): 사용자가 쓰는 한국어가 낱말 가운데서 끊겼다 → `MessageArea`(입력·선택 그대로).
- **그대로 둔 것:** `DriverLibraryDetailsDialog`의 설명 칸: 드라이버 라이브러리 246개 중 설명이 있는 것이 0개라 줄이 생기지 않는다(측정).
  `MaintenanceDialog` 상태 칸과 `AdminGridTabs` 안내는 시험한 글(사실 줄, 빈 표·읽을 수 없음 이유)이 한 줄이었지만 서버 오류 글이 들어가므로
  같은 규칙으로 두었다(글 상자 한 곳의 생성자만 바꿈).

#### 표시(굵은 글씨, 가운데 맞춤)가 있는 안내
- `ResultSetExport`의 가져온 행 안내: 굵은 부분이 문장 앞부분 전체라 굵은 `WrappingNote`(스타일 `font: bold`) 한 문단과 나머지 문단으로 나눴다
  (문구 키를 둘로: `editor_export_note_truncated`, `editor_export_note_truncated_rest`, 낱말은 그대로, 문장 부호만 굵은 문단 끝으로. 영어는 두 문단이 각각 문장이 되도록 세미콜론을 마침표로, 둘째 문단의 첫 글자를 대문자로 바꿨다: 검토 후속). 세 안내는
  `BoxLayout` 세로, 가장 넓은 폭 260 = 200 CSS px × 1.3.
- `ResultSetValuePanel`의 빈 칸 메시지: `WrappingNote.setCentered(true)`(줄마다 가운데 맞춤)를 더하고, 칸 가운데에 세로로 놓으려고 `GridBagLayout` 패널에 넣었다.
  쓰이지 않게 된 `escapeHtml`을 지움.
- **그대로 둔 것(굵은 글씨·코드 글꼴이 문장 가운데, 측정):** `library_import_clash`(굵은 줄이 한 문단 전체)·`library_conflict_message`(문장 가운데 굵게)는 `pack()`하는 메시지 창이라
  문단마다 한 줄로 놓인다(측정: 3줄·2줄, 낱말 가운데 0, 세 구성 모두). `gridvirt_column_expression_help`(문장 가운데 `<code>`)도 `pack()`하는
  메시지 창의 한 줄짜리 문단 둘이다(문단 폭 한국어 393·591px, 영어 529·734px). 줄이 바뀌지 않으므로 그대로 둔다.
- **검사:** 2차의 21개 대화상자·패널을 같은 방법(기본 크기, 고치기 전 빌드의 최소 크기, 마법사·작업 대화상자는 페이지마다)으로 셌다. `JTextArea`는
  보기의 줄(`Utilities.getRowEnd`)을 읽었다.
  | 구성 | 고치기 전: 줄 / 낱말 가운데 / 넓은 낱말 / 잘림 | 고친 뒤 |
  |---|---|---|
  | 한국어 150% 밝은 테마 | 185 / 48 / 1 / 6 | 187 / 0 / 1 / 7 |
  | 한국어 100% 밝은 테마 | 185 / 41 / 1 / 6 | 186 / 0 / 1 / 7 |
  | 영어 100% 밝은 테마 | 186 / 4 / 1 / 6 | 188 / 0 / 1 / 7 |
  | 한국어 150% 어두운 테마(백업 대화상자) | 34 / 11 / 0 / 2 | 35 / 0 / 0 / 2 |
  영어의 낱말 가운데 4는 한국어 서버 글(일정 세부, 값 패널 메시지)이다. 넓은 낱말 1은 일정 표 패널을 배치 최소 폭(170)으로 줄였을 때다.
  잘림은 두 빌드에서 같은 곳이다: 매핑 규칙 대화상자(560×330 고정)가 세 줄 안내에 7px 모자람, 백업 대화상자와 CSV 내보내기를 최소 높이로 줄였을 때
  페이지·부속 칸 아래가 가려짐(내보내기는 안내가 셋으로 나뉘어 1→2), 값 패널 최소 크기(120×60). 기본 단추와 포커스 순서는 기본 크기 상태에서 모두 같았다.
- **packed 크기가 바뀐 대화상자:** 업데이트 실패 메뉴 439×127→386×127(한국어 150%; 100% 440→386, 영어 439×145→386×145): HTML 라벨은 메뉴를 만들 때 437px을 바라고 글은 364px에서
  접었다. 안내는 글 364px + 테두리 20px만 바란다(`wrapWidth`는 글 폭, 테두리는 더함). CSV 내보내기(영어 100%) 828×433→828×451: 굵은 문단이
  따로 있어 "Fetching stopped at the maximum row count;"가 260px에서 두 줄이다. 그 밖의 대화상자는 기본 크기가 같았다.
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  위 대화상자·패널의 줄 바꿈과 높이, 작업 대화상자(백업·복원·작업 일정·에이전트 작업 등 36곳의 안내), 데이터 전송 마법사의 안내.

## 휠 스크롤 (#97)

사용자 보고(사내 환경 2026-11-12, 26.0.5): "옵션에서 에이전트 및 몇몇 설정 화면의 마우스 스크롤이 동작하지 않는다".

### 원인

- 페이지는 세로로 스크롤되는 칸(`OptionsDialog.addPage`의 `JScrollPane`, 보기 `PageView`) 안에 있다. 그 안에 다시 스크롤 창이 있으면
  (Chromite Agent > Providers는 탭 전체가 `JScrollPane`, `AiOptionsPage.createProvidersTab`), 포인터가 그 위에 있을 때 휠이 죽는다.
- AWT는 휠 이벤트를 포인터 아래에서 휠을 듣는 가장 안쪽 구성 요소에 한 번 보낸다(`Container.LightweightDispatcher`, 듣지 않는 구성 요소는
  `Component.dispatchMouseWheelToAncestor`로 휠을 듣는 가장 가까운 조상에게). 스크롤 창은 모두 휠을 듣고, 움직일 수 없어도 넘기지 않는다:
  `BasicScrollPaneUI.Handler.mouseWheelMoved`(JBR 25 1000–1024행)는 세로·가로 막대가 모두 없으면 보이지 않는 세로 막대를 고르고 이벤트를
  소비한 뒤 아무것도 움직이지 않는다. FlatLaf의 고해상도 경로(`FlatScrollPaneUI.mouseWheelMovedSmooth`, 3.8 185–200행)는 막대가 없으면
  소비하지 않고 돌아가지만, 그래도 바깥으로 넘기는 코드는 없다.
- 그래서 Providers 탭은 페이지 여백 말고 어디서도(라벨, 입력 칸, 콤보, 단추, 빈 곳) 스크롤되지 않았다. 다 펼쳐진 안쪽 창은 움직일 거리가 없다.
  같은 원인으로 Connection Types의 편집 칸 묶음과 표, Agent > Audit Log, Editor·Editor Colors·Templates의 SQL 미리 보기, Editor Colors의 항목 목록,
  Templates·Drivers의 표 머리글 위에서도 죽었다. 움직일 수 있는 표(Data Formats, Agent > Tool Policy)는 자기가 스크롤했지만 끝에 닿으면 멈췄다.
- 후보였지만 원인이 아닌 것:
  - 닫힌 콤보와 스피너: 휠을 듣지 않는다(`BasicComboPopup`은 팝업이 열려 있을 때만 콤보에 듣는 것을 단다, FlatLaf 3.8의 휠 듣는 것은 스크롤 창·
    탭 창·팝업 메뉴뿐). 그래서 바깥 스크롤 창에서는 그 위에서도 스크롤된다(측정: General·Query Results 등의 콤보·스피너 위에서 페이지가 움직임).
  - 고해상도 휠(회전 0, 소수 정밀 회전): FlatLaf가 `ScrollPane.smoothScrolling`(기본 켬) 경로로 처리한다. 보통 휠이 되는 곳은 고해상도 휠도 되고
    (5 × 0.2 → 보통 한 칸과 같은 거리, 5 × 0.05 → 15px), 안 되는 곳은 둘 다 안 됐다. 따로 고칠 것이 없다.
  - 페이지가 스크롤 칸 밖에 있거나 휠이 꺼진 페이지: 없다(모든 페이지가 같은 `addPage`, `setWheelScrollingEnabled`를 쓰는 곳 없음).

### 고침: 규칙 하나 (`ChromiteScrollPaneUI`)

- Look and Feel의 `ScrollPaneUI`를 `FlatScrollPaneUI`를 상속한 `ChromiteScrollPaneUI`로 바꿨다(`ChromiteLightLaf`·`ChromiteDarkLaf.getDefaults`,
  탭 창 UI와 같은 방식). 휠 듣는 것 한 곳에서:
  1. 이 창이 휠 방향(세로, Shift면 가로)으로 움직일 수 있으면(그 막대가 보이고 끝이 아님) 지금까지처럼 스스로 스크롤한다. 움직일 수 있는 목록·표·글
     상자는 먼저 자기가 스크롤한다.
  2. 아니면 같은 창 안의 바깥 스크롤 창 중 그 방향으로 움직일 수 있는 가장 가까운 것에 이벤트를 넘긴다(좌표만 바꾼 같은 이벤트, 정밀 회전 값 포함).
  3. 그런 바깥 창이 없으면 지금까지와 같다. 결과 표, 쿼리 편집기, 개체 탐색기처럼 바깥 스크롤 창이 없는 곳은 바뀌지 않는다.
- 페이지마다 안쪽 스크롤 창을 없애거나 듣는 것을 달지 않은 이유: 원인이 페이지가 아니라 "안쪽 스크롤 창은 휠을 넘기지 않는다"는 Swing 규칙이고,
  같은 구조가 옵션 밖(연결 대화상자)에도 있으며, 앞으로 만들 양식에도 다시 생긴다. 코드에 같은 목적의 도우미는 없었다(`MouseWheelListener`를 다는
  곳은 ERD·실행 계획·공간 보기의 확대뿐). FlatLaf도 탭 창에서 같은 방식(탭 줄 밖의 휠을 부모에게 넘김, `FlatTabbedPaneUI.FlatWheelTabScroller`)을 쓴다.
- 바깥 창은 같은 창(window) 안에서만 찾는다. `Window.getParent()`는 주인 창이라, 팝업의 목록이 끝에 닿았을 때 주인 창이 스크롤되지 않게 하기 위해서다.
- 동작이 바뀌는 곳: 바깥 스크롤 창 안에 있는 스크롤 창이 끝에 닿았거나 움직일 거리가 없을 때 휠이 바깥을 움직인다. 세로 막대 없이 가로 막대만 있는
  안쪽 창 위의 세로 휠도 바깥이 세로로 움직일 수 있으면 바깥으로 간다(전에는 안쪽을 가로로 움직임). Shift + 휠은 그대로 가로다.

### 스크롤 속도

- 페이지 휠 한 칸이 양식 약 세 줄을 움직이게 했다. 행 높이는 40–56(배율 1 기준, 측정: 모든 페이지의 `OptionsForm` 행), 스크롤 단위는 16이었다
  (휠 한 칸 = 운영체제 기본 3단위 = 48, 약 한 줄). 단위를 44로 하고(`OptionsDialog.PAGE_SCROLL_UNIT`) `PageView.getScrollableUnitIncrement` 한 곳에서
  준다(전에는 같은 16을 막대에도 따로 줌, 지움). 한 칸 = 132(배율 1). 모든 페이지가 같은 `PageView`를 쓰고, 안쪽 창 위의 휠도 이제 페이지 창이
  처리하므로 어디서나 같다. Page Up/Down은 보이는 높이 그대로다.

### 확인 (2026-11-12, 이 브랜치 빌드, 테스트 에이전트)

방법: 제품 빌드를 복사해 자기 작업 공간·설정·데이터 폴더로 실행(AI 제공자 키 없음, 요청 없음: 키 확인은 Test 단추에서만 함). 옵션 창을 1080×420으로
줄여 대부분의 페이지가 넘치게 하고, 페이지마다(하위 탭이 있으면 탭마다) 보이는 영역에서 종류별(빈 곳·여백, 라벨, 입력 칸, 닫힌 콤보, 스피너, 체크 상자,
단추, 줄 바꾸는 안내, 여러 줄 글 상자, 목록, 표, 안쪽 스크롤 창) 첫 구성 요소의 점에 휠 이벤트를 창의 이벤트 큐에 넣었다(실제 입력처럼 경량 디스패처가
대상을 고름). 아래로·위로 보통 한 칸, 고해상도 5 × 0.2(회전 0). 받은 구성 요소는 AWT 이벤트 듣는 것으로 기록했다. 실제 휠은 `java.awt.Robot`으로 Agent 페이지에서
한 번 더 확인했다(포인터는 이 앱의 창 안).

| 페이지 > 영역 | 전(영어 150%) | 뒤(영어 150%, 한국어 100%) |
|---|---|---|
| Chromite Agent > Providers: 라벨, 입력 칸, 비밀번호 칸, 콤보, 콤보 단추, 빈 곳 | 0(안쪽 `JScrollPane`이 받고 멈춤), 고해상도도 0 | 132 / −132, 고해상도 130 |
| Chromite Agent > Providers: 페이지 여백 | 48 | 132 |
| Chromite Agent > Audit Log: 표·상세 칸(행 없음) | 0 | 132 |
| Chromite Agent > Tool Policy: 표(행이 많음) | 표가 72 스크롤, 끝에서 멈춤 | 표가 먼저 72 스크롤, 끝에서 페이지 132 |
| Chromite Agent > MCP Server: 명령 글 상자 끝 | (측정 안 함) | 페이지 132 |
| Connection Types: 편집 칸 묶음(라벨·입력·체크·스피너), 표 | 0 | 132 |
| Editor, Editor Colors, Templates: SQL 미리 보기 | 0 | 페이지가 움직임(남은 거리만큼) |
| Editor Colors: 항목 목록 | 0 | 110(남은 거리) |
| Templates, Drivers: 표 머리글 | 0 | 6(남은 거리), 132 |
| Data Formats: 속성 표(행이 많음) | 표가 72 스크롤 | 표가 72 스크롤(그대로) |
| 나머지 페이지의 모든 영역(General, Logs, Editor, Query Execution, Query Results, Errors and Timeouts, Drivers, Oracle, Mimer SQL 등) | 48(남은 거리가 적으면 그만큼) | 132(남은 거리가 적으면 그만큼) |
| 넘치지 않는 페이지(Object Explorer, Notifications, Code Completion, Binary and LOB, Data Transfer, Connections, Metadata, Client Identification, Altibase, CUBRID, Updates) | 스크롤할 것 없음 | 같음 |
| Robot 실제 휠, Agent > Providers 라벨·비밀번호 칸·콤보 / 여백 | 0 / 48 | 132 / 132 |

- 고해상도: 페이지 목록(바깥 창이 없는 스크롤 창) 5 × 0.2 → 65, 5 × 0.05 → 15. 바뀌지 않는 경로(규칙 3)로 FlatLaf가 처리한다.
- 키보드: General의 체크 상자에서 Page Down → 보이는 높이만큼, Page Up → 0. Editor Colors 목록에서 ↓↓ → 2, ↑ → 1(둘 다 바뀌지 않음).
- 두 테마: `ChromiteLightLaf`·`ChromiteDarkLaf`의 `ScrollPaneUI`가 모두 `ChromiteScrollPaneUI`, 실행 중(다크)인 옵션 창의 모든 스크롤 창이 이 UI.
  동작은 색과 관계없어 라이트로 바꿔 다시 재지는 않았다.
- 한국어 100%의 "전"은 다시 재지 않았다(원인이 구조라 언어·배율과 관계없음).

### 옵션 밖의 같은 구조

`ChromiteScrollPaneUI`가 모든 스크롤 창에 적용되므로 함께 고쳐진다. 실행 중 탭을 모두 돌며 스크롤 창 안의 스크롤 창을 찾고(테스트 에이전트), 안쪽 창을
끝에 둔 채 휠을 넣었다.

| 곳 | 전 | 뒤 |
|---|---|---|
| 연결 대화상자 > Options >> > Shell Commands: 명령 글 상자 | 0 | 바깥이 3 움직임(아래 "보고") |
| 연결 대화상자 > Settings > Data Formats: 속성 표 끝 | 0 | 48 |
| 메인 창(기본 배치: 개체 탐색기, 등록된 서버, 쿼리 라이브러리, Chromite Agent 패널) | 스크롤 창 안의 스크롤 창 없음 | 같음 |

- 코드로 본 것: 표 디자이너(`TableDesignerPanel`)는 탭·분할 안의 스크롤 창이라 겹치지 않는다. Chromite Agent 패널의 대화 기록(`AiAssistantPanel`)에는
  안쪽 스크롤 창이 없다.
- 보고(이때는 고치지 않음): 연결 대화상자 Shell Commands 페이지의 스크롤 창은 단위가 1이라 휠 한 칸이 3px만 움직인다(`ConnectionShellCommandsPage`).
  연결 대화상자의 다른 양식 칸(`ConnectionSettingsOverrides`, `ConnectionNetworkPage`)은 16이다. → VOC 192에서 고침(아래 "스크롤 단위 기본값 (VOC 192)").

## 스크롤 단위 기본값 (VOC 192)

사용자 보고(2026-11-27 VOC): "연결 설정 화면의 아래 고급창의 스크롤이 비정상적으로 잘 안내려간다".

- **"아래 고급창":** 연결 대화상자에서 "옵션 >>"를 누르면 아래에 열리는 탭 묶음(`ConnectionSettingsPanel.optionsTabs`)이다. 처음 고른 탭 "연결 속성"
  (`ConnectionSettingsPanel.createConnectionPropertiesPage`)은 양식이 탭보다 높아(150%·100% 모두 보기 594, 보이는 높이 305) 스크롤해야 한다.
- **원인:** 그 스크롤 창의 보기는 `Scrollable`이 아닌 `JPanel`이고 막대에 단위를 준 곳이 없다. Swing은 그런 창의 휠을 막대 단위로 움직이고
  (`BasicScrollPaneUI`·`BasicScrollBarUI.scrollByUnits`, FlatLaf 3.8 고해상도 휠은 `FlatScrollPaneUI.mouseWheelMovedSmooth`), 아무도 정하지 않은
  `JScrollBar`의 단위는 1px이다. 그래서 휠 한 칸이 3px(운영체제 기본 3단위), 터치패드의 작은 이벤트는 1px(FlatLaf가 0을 1로 올림)만 움직였다.
  끝까지 휠 97칸. 막대 끌기와 펼쳐지는 칸(유휴 트랜잭션 경고 줄)은 원인이 아니다(끌기는 끝까지 감, 높이는 바로 반영, 아래 표).
- **같은 원인:** 보기가 `Scrollable`이 아니고 막대 단위를 정하지 않은 스크롤 창 전부. 연결 대화상자에서는 연결 속성, Oracle "세션 설정"
  (`ConnectionDriverFields`), "셸 명령"의 양식(`ConnectionShellCommandsPage`). SSH·SSL·Proxy(`ConnectionNetworkPage`)와 "설정" 페이지
  (`ConnectionSettingsOverrides`)는 막대에 16을 따로 주어 괜찮았다. 연결 대화상자 밖에서는 네트워크 프로필 대화상자의 핸들러 칸
  (`NetworkProfilesDialog`), 그 밖의 양식·체크 목록·이미지 보기(`AgentScheduleDialog`, `AiOptionsPage` 안쪽 창, `PrincipalPropertiesDialog`,
  `QueryParameterDialog`, `QueryScheduleDialog`, `ResultSetValueDialogs`, `ResultSetVirtualKeys`, `ResultSetValuePanel` 이미지)가 같다(코드로 봄).
  표·목록·글 상자·트리와 옵션 페이지(`PageView`, 44), ERD·실행 계획·대시보드·Agent 대화 기록·HEX 편집기는 자기 단위가 있어 해당하지 않는다.
- **고침:** 규칙 하나(`ChromiteScrollPaneUI.scrollWithDefaultUnit`). 휠을 받은 창의 보기가 `Scrollable`이 아니고, 움직일 막대(세로, Shift나 세로 막대가
  없으면 가로)의 단위가 Swing 기본값 1이면 단위 16(`DEFAULT_UNIT_INCREMENT`, `UIScale.scale`)으로 직접 움직인다. 계산은 FlatLaf 고해상도 휠과 같다
  (한 칸 = 16 × 운영체제 단위 수, 보이는 크기를 넘지 않음, 소수 회전은 최소 1px). 나머지 창은 지금까지와 같이 FlatLaf/Swing이 처리한다.
  - 16은 연결 대화상자의 SSH·SSL·Proxy·설정 페이지가 쓰던 값이다(휠 한 칸 48 = 양식 약 1.5줄). 그래서 그 두 곳의 `setUnitIncrement(16)`은 지웠다(같은 값이 규칙에서 옴).
  - 막대에 `setUnitIncrement`를 일괄로 부르지 않은 이유: `JScrollPane.ScrollBar`는 한 번 단위를 받으면 나중에 보기가 `Scrollable`(표, 목록)로 바뀌어도
    그 보기의 단위를 무시한다. 휠에서 판단하면 그때의 보기를 본다.
  - 키보드 화살표 스크롤(`BasicScrollPaneUI` 동작은 `Scrollable`이 아닌 보기에 10px)과 막대 끌기·트랙 누르기(보이는 높이)는 막대 단위를 쓰지 않아 바뀌지 않는다.
    이 테마는 막대 화살표 단추를 보이지 않는다(`ScrollBar.showButtons` false).

### 확인 (2026-11-28, 이 브랜치 빌드, 테스트 에이전트)

방법: 빌드한 제품을 복사해 자기 작업 공간·설정·데이터 폴더로 실행(한국어, 150%와 `-Dsun.java2d.uiScale=1`), 연결은 기본값(localhost)으로 만들기만 하고
연결하지 않음. 휠 이벤트는 대화상자의 이벤트 큐에 넣었다(경량 디스패처가 대상을 고름, OS 입력 없음). 보통 휠 = 회전 1·단위 수 3, 터치패드 = 회전 0·정밀 회전 0.1/0.25.
막대 끌기는 막대에 누르기·끌기 10번·놓기.

| 곳 | 전 | 뒤 |
|---|---|---|
| 연결 속성(PostgreSQL, Oracle, MariaDB: 범위 289 / SQL Server, ShardSphere, Altibase: 255), 라벨·입력 칸·콤보·빈 곳, 150%·100% | 휠 한 칸 3, 위로 −3, 끝까지 97 / 85칸 | 48, −48, 끝까지 7 / 6칸 |
| 같은 곳, 터치패드 0.1 / 0.25 | 이벤트마다 1 / 1 | 5 / 12 |
| 같은 곳, 막대 끌기 | 끝까지 감(289 / 255) | 같음 |
| 같은 곳, 유휴 트랜잭션 확인란을 켜고 끔(경고 줄) | 보기 높이 = 선호 높이 = 막대 최대 | 같음 |
| Oracle 세션 설정(대화상자 640×640, 범위 122) | 3, 끝까지 41칸 | 48, 끝까지 3칸 |
| 셸 명령 양식(범위 30) | 3 | 30(한 칸에 끝) |
| SSH(범위 297), 설정 페이지(범위 492) | 단위 16(코드) | 48, 끝까지 7 / 11칸(지운 16과 같음) |
| 드라이버 속성 표, 옵션 페이지(`PageView`) | 72, 132 | 같음 |
| 네트워크 프로필 대화상자 SSH 칸(범위 213) | 단위 1 | 48 |

- 전 기록의 Altibase 한 번(5칸 0, 끝까지 못 감)은 다시 열어 잰 값(3)과 다르다. 대화상자를 연 직후의 시험 쪽 문제로 보이고 다시 나오지 않았다(뒤에서는 48).

## 연결 Settings 탭의 페이지 목록 (#150)

사용자 요청(2026-11-17): 연결 대화상자 Options > Settings의 왼쪽이 "영역 구분이 없이 글자만 보인다". DataGrip UI 스타일을 따르기로 했으니 이 부분도 맞춘다.

- **원인:** 페이지를 왼쪽 배치 `JTabbedPane(SwingConstants.LEFT)`로 골랐다. 연결 대화상자는 낮아서(설정 탭 높이 약 307) 탭 열 개가 한 열에 들어가지 않고
  두 열로 엇갈려 감겼다(150%에서 탭 영역 폭 246, 영어 274). 탭 줄에는 바탕·구분선·선택 모양이 없어 글자만 보였다. 페이지 아홉 개(SQL Server 등)일 때는 한 열이었다.
- **고침:** Tools > Options와 같은 목록. 왼쪽 `JList`(한 열, 단일 선택), 오른쪽 `CardLayout`(페이지마다 기존 스크롤 창 그대로).
  - 행 모양은 Options의 렌더러 `OptionsDialog.PageListRenderer`를 그대로 쓴다(행 위아래 7·좌우 10 여백, 아이콘–글자 10, 둥근 선택은 FlatLaf `List.selectionArc` 8,
    선택색 `selection.bg`/`selection.inactiveBg`, 글자색 유지). 이 렌더러를 패키지 안에 열었다(`private` → 패키지). 둘레 여백(`OptionsDialog.LIST_PADDING` 12)과
    오른쪽 1px 구분선(`OptionsForm.createDividerBorder`, `Chromite.dividerColor`)도 Options와 같다. 찾기 칸은 두지 않는다(페이지가 열 개 남짓).
  - 아이콘 자리에 연결별 값을 켠 페이지의 확인 표시(`check`)를 그린다. 켜지 않은 행은 같은 크기의 빈 자리를 두어 제목 시작 위치가 같다.
  - 목록 폭은 가장 긴 제목 + 세로 스크롤 막대(가로 스크롤 없음). 선호 높이는 6행으로 두어(`LIST_VISIBLE_ROWS`) 폭에 스크롤 막대가 늘 들어가고 대화상자를 높이지 않는다.
  - 탭이 열리면 첫 페이지가 선택되어 있다. 화살표·Home·End가 페이지를 바꾸고, Tab은 보이는 페이지의 "이 연결에 다른 설정 사용" 확인란으로 간다.
- **폭(설정 탭 왼쪽 영역, 논리 px):** 전 150% 한국어 246(두 열, 확인 표시 두 개면 286), 영어 274(314), 100% 한국어 254(294). 후 150% 한국어 180, 영어 194,
  100% 한국어 184. 대화상자 폭은 전후 같다(150% 640, 100% 646). 오른쪽 페이지 자리가 그만큼 넓어졌다.
- **같은 결함을 찾은 결과:** Swing UI에서 왼쪽·오른쪽 배치 `JTabbedPane`은 이 한 곳이었다. 문서 탭의 배치 메뉴(`DocumentTabMenu`, 사용자가 문서 탭을 왼쪽·오른쪽에 둘 수 있음)는
  Islands 알약 탭이라 다른 경우로 그대로 둔다.
- **확인(2026-11-17, 이 브랜치 빌드, 테스트 에이전트, 연결은 하지 않음):** SQL Server·Oracle·ShardSphere 연결(기본값 localhost)과 새 연결 대화상자의 ShardSphere,
  한국어·영어 150% 밝게, 한국어 100% 어둡게. 마우스·화살표로 페이지 선택, 두 페이지에 연결별 값을 켜면 두 행에 확인 표시, 저장 뒤 다시 열면 표시와 연결의 키가 남고
  끄고 저장하면 사라짐. Options 대화상자의 목록·찾기·페이지는 전과 같음.

## 페이지별 정리

| SWT 페이지 | 결과 |
|---|---|
| Transactions | **추가함** 1키(2026-12-15, Options > Notifications의 커밋·롤백 뒤 알림 `transaction.show.notifications`). 자동 커밋 기본값·유휴 트랜잭션 알림은 연결 유형으로, 격리 수준은 연결 대화상자로(열린 세션은 Query > Isolation Level). "끊을 때 트랜잭션 처리"는 설정이 없고 끊기·다시 연결은 늘 묻는다(#97) |
| Connection Types | **추가함**(Options > Connection Types). 스마트 커밋만 뺌 |
| SQL Processing | **추가함**(Options > Query Execution, 연결별 값 2026-11-08): 구분 기호 4, 매개 변수 7, 오류 처리, 문장 시간 제한(2026-12-15). 커밋 방식 2키는 규칙상 두지 않음, 나머지 11키는 효과 없음 |
| Data Editor, Binary Editor | **추가함**(Options > Query Results, 연결별 값 2026-11-08): 가져오기 크기, 이진 값 2, 읽기와 정렬 5(오후), 결과 표 표시 6(2026-12-19, Grid·Appearance 페이지). LOB 5키는 Options > Binary and LOB. 정렬 정책과 중첩 값 펼치기(2026-12-15 지움)는 효과 없음 |
| Data Formats | **추가함**: 숫자 형식 2(Query Results), 형식 프로필(로캘, 형식별 패턴: Options > Data Formats, 2026-11-08). 연결별 값 있음. 이름 있는 프로필은 두지 않음 |
| Oracle | **추가함**(Options > Oracle, Oracle 연결의 연결별 값 2026-11-08) 4키, 공급자 속성 3키. 모든 동의어 읽기(2026-12-20 지움)는 효과 없음 |
| PostgreSQL | **추가함**(2026-12-15, Options > PostgreSQL): 새 연결이 처음 갖는 공급자 속성 7키. `$$` 처리 2키는 사용자 결정 5로 두지 않음. `show-database-statistics`는 효과 없음(통계 수집을 부르는 곳 없음) |
| H2 | **추가함**(2026-12-15, Options > H2): 허용 클래스, 다시 시작한 뒤 적용 |
| Errors and Timeouts | **추가함**(2026-11-08, 연결별 값 있음) 5키. 오류 때 롤백·세션 단위 취소 2키는 규칙상 두지 않음 |
| Metadata | **추가함**(2026-11-08, 연결별 값 있음) 5키. 별도 연결은 화면 없음 |
| Client Identification | **추가함**(2026-11-08, 연결별 값 있음) 4키 |
| General, Connections | **추가함**(2026-11-08 오후, Options > Connections): 시간대, 드라이버 매개 변수 거부, Windows 인증서 저장소. 셸 명령 인증 허용은 효과 없음 |
| Drivers, Maven | **추가함**(2026-11-08 오후, Options > Drivers): 드라이버 폴더·버전 갱신, 프록시(사용자·비밀번호는 보안 저장소), Maven 저장소 목록. 파일 원본은 2026-12-25 지움(작업 716) |
| Classpath | **추가함**(2026-11-08): Driver Manager > Global Libraries…(`ui.drivers.global.libraries`). Options > Drivers에서 드라이버 관리자를 연다 |
| Query Manager, Error Logs | **추가함**(2026-11-08 오후, Options > Logs): SQL 로그 파일 5키, 디버그 로그 크기·개수 |
| Navigator(정렬), Notifications(긴 작업 알림) | **추가함**(2026-11-08 오후, Options > Object Explorer·Notifications): 정렬 3키, 알림 2키. 폴더 자리 표시는 효과 없음. 2026-12-15 Notifications에 정보 알림 표시·닫힘 시간·작업 완료 소리 3키(앱 변경 379). 소리 크기는 효과 없음(시스템 소리에 크기가 없음), 알림 종류별 표는 두지 않음 |
| Data Transfer(매핑 3키), Code Completion(3키) | **추가함**(2026-11-08 오후, 연결별 값 있음). 단어 완성(hippie)은 효과 없음 |
| Dictionaries | `dictionary.max.rows`는 2026-11-08부터 참조 값 고르기가 읽음(화면 없음, 다음 작업). 설명 열 패턴은 효과 없음(2026-11-08 확인: 사전 화면이 Swing에 없음) |
| Altibase, CUBRID, Mimer | **추가함**(2026-11-08 오후, Options > Altibase·CUBRID·Mimer SQL). Altibase 실행 계획 방식은 두지 않음(계획 보기가 문장을 실행) |
| Expert Settings | SSL/TLS 디버그와 선호 IP 주소 **추가함**(2026-12-15, Options > Connections의 네트워크 절, 다시 시작한 뒤 적용). 선호 IP 스택은 효과 없음(JDK가 네트워크 라이브러리를 적재할 때 읽어 시작 인수로만 정함, 위 "Options > Connections") |
| Network Profiles | 다음 작업: 전역·프로젝트 네트워크 프로필 편집(지금은 연결이 쓰는 프로필을 읽기 전용으로 보임) |
| Templates, AI | Swing 자체 저장으로 이미 있음(Options > Templates, Chromite Agent). AI > Configuration의 `@ai` 확인 규칙 4키는 **추가함**(2026-12-15, Options > Chromite Agent > @ai 명령, 아래 "Chromite Agent의 @ai 명령 탭") |
| SQL Editor | `database.editor.separate.connection`만 **추가함**(Options > Query Execution의 쿼리 창 세션, 연결 대화상자 Connection Properties의 연결별 값, 2026-11-07). 나머지 키는 효과 없음 |
| Confirmations | **추가함**(2026-12-15, Options > General > Confirmations): 끝내기, 드라이버 다운로드. 위험한 SQL·DROP은 Query Editor 묶음에 이미 있음. 시험한 연결 저장은 Swing에 질문이 없음 |
| Formatting | **추가함**(2026-12-15, Options > Editor > Formatting): 들여쓰기 공백·크기, 쉼표·닫는 괄호 앞 줄 바꿈, 빈 줄 구분 기호. 미리 보기가 설정을 따름. 현재 쿼리만 서식·키워드 굵게·외부 서식기(결정 D33)·SQL Workbench/J는 효과 없음 |
| SQL Dialects | 효과 없음: 방언 키워드를 보이기만 하는 읽기 전용 페이지로 저장하는 키가 없다(2026-12-15 확인, 결정 D35) |
| Code Editor | **추가함**(2026-12-15, Options > Editor > Code Editing): 따옴표·괄호 닫기 3키, 접기, 탭 너비·탭 대신 공백(Swing 번들 키). 나머지 키는 효과 없음 |
| User Interface, Editors, Toolbar Customization, Accessibility, Miscellaneous, GIS, Appearance, Grid, Plain text, ERD, Scripts, macOS Mouse, Project Resources | 효과 없음: 키를 읽던 SWT 코드가 지워졌다. Swing에 같은 기능이 생기면 그때 그 기능의 키를 정한다 |
| DataDam, Projects | 의도적 제외에 준함(삭제 전에도 어떤 제품에도 없던 기능). DataDam은 2026-12-19 저장소에서 지웠다([datadam-removal.md](datadam-removal.md)) |

## 다음 작업 (키 목록)

Swing 제품이 읽지만 화면이 없는 키다. 우선순위 순서로 적었다. 1–4순위와 6순위는 2026-11-08에, 5순위와 7–13순위는 같은 날 오후에 만들었다
(번호는 그대로 둠, "남은 키 (2026-11-08 오후)").

1. ~~연결별 값~~: 2026-11-08 연결 대화상자 Options > Settings("연결별 설정").
2. ~~데이터 형식 프로필~~: 2026-11-08 Options > Data Formats. 이름 있는 프로필 고르기는 Swing에서 읽는 곳이 내보내기 작업 설정뿐이라 두지 않음.
3. ~~Errors and Timeouts~~: 2026-11-08. `query.rollback-on-error`, `execute.cancel.checkTimeout`은 규칙상 두지 않음.
4. ~~Metadata~~: 2026-11-08.
5. ~~Data Editor·Binary Editor 나머지~~: 2026-11-08 오후 Options > Query Results의 읽기와 정렬 절, Options > Binary and LOB. `resultset.order.policy`와
   `resultset.reference.value.description.column.patterns`는 효과 없음으로 옮김.
6. ~~Client Identification~~: 2026-11-08.
7. ~~Connections, General~~: 2026-11-08 오후 Options > Connections. 시간대의 앱 전체 적용(S12)과 IP 스택(S13)은 B9 2부.
8. ~~Drivers·Classpath·Maven~~: 2026-11-08 오후 Options > Drivers. `ui.drivers.global.libraries`(전역 라이브러리)는 2026-11-08 Driver Manager >
   Global Libraries…([swing-driver-manager.md](swing-driver-manager.md) "전역 라이브러리"). 파일 원본은
   2026-12-25 지웠다([drivers.md](drivers.md) "사용자가 추가하는 드라이버 파일").
9. ~~Query Manager, Error Logs~~: 2026-11-08 오후 Options > Logs.
10. ~~Navigator~~: 2026-11-08 오후 Options > Object Explorer. `navigator.show.folder.placeholders`는 효과 없음.
11. ~~Notifications, Data Transfer~~: 2026-11-08 오후 Options > Notifications·Data Transfer.
12. ~~Code Completion~~: 2026-11-08 오후 Options > Code Completion. `SQLEditor.ContentAssistant.activate.hippie`는 효과 없음.
13. ~~DB별~~: 2026-11-08 오후 Options > Altibase·CUBRID·Mimer SQL. 남은 것: `altibase.explain.plan.type`은 "ON"이 계획 보기에서 문장을 실행하므로
    확인 절차를 만들 때까지 두지 않는다. PostgreSQL `show-database-statistics`는 효과 없음. PostgreSQL 새 연결 값과 H2 허용 클래스는 2026-12-15
    Options > PostgreSQL·H2. `postgresql.dd.*`의 전역 기본값(`PostgreDialect`가 연결의
    공급자 속성이 없을 때 플랫폼 저장소를 읽음)은 **결정함**(2026-11-08 사용자 결정 5): Options에 전역 기본값을 두지 않는다. 연결 대화상자의 연결별
    Provider Properties는 그대로 둔다.
14. ~~`statement.timeout`(문장 시간 제한)~~: 2026-12-15 Options > Query Execution(앱 변경 392).
15. 2026-11-08 효과가 생긴 키([connection-lifecycle.md](connection-lifecycle.md)): `transaction.smart.commit`, `transaction.smart.commit.recover`(연결별 값만 읽음.
    기본값은 Options > Connection Types의 유형 칸), `connection.closeOnSleep`(macOS 절전 알림). 화면은 없다.

## 실행 확인 (2026-11-07)

이 브랜치의 빌드를 작업 공간 사본으로 실행하고, 앱 안에서 Swing API로 조작하는 시험 도구로 확인했다(OS 입력 없음, 창 단위 화면).

| 확인 | 결과 |
|---|---|
| 연결 유형 색: 개발 유형에 색을 정하고 OK | 등록된 서버·개체 탐색기의 개발 유형 연결 알약이 바로 그 색이 됨 |
| 유형의 자동 커밋 끄기(연결된 PostgreSQL) | 열린 세션이 바로 수동 커밋으로 바뀜(상태 줄 "Manual commit") |
| 수동 커밋에서 `INSERT`, 이어서 `INSERT; SELECT 없는 테이블; INSERT` 실행(MariaDB) | 스크립트가 오류에서 멈추고 세 번째 문장은 실행 안 됨. 같은 세션의 `count(*)` = 2, 상태 줄 "Open transaction". 고치기 전 코드(엔진 기본값 `STOP_ROLLBACK`)는 여기서 롤백한다(코드로 확인, 고치기 전 빌드는 실행하지 않음) |
| 유형의 자동 커밋 다시 켜기(열린 트랜잭션 두 연결) | 연결마다 차례로 "커밋하고 적용 / 롤백하고 적용 / 취소" 질문. 롤백을 고르자 `count(*)` = 0, "Auto-commit" |
| 오류가 나면 = 건너뛰고 계속 | `SELECT 1; SELECT 없는 테이블; SELECT 3` → 결과 표 두 개(a, c)와 오류 메시지 |
| 빈 줄로 문 끝내기 = 자동 / 사용 안 함 | `SELECT 10 AS x` 빈 줄 `SELECT 20 AS y`(구분 기호 없음): 자동은 결과 두 개, 사용 안 함은 한 문장으로 보내 구문 오류 |
| 이진 값 = 16진수 | `CAST('abc' AS BINARY(3))`: 텍스트일 때 `abc`, 16진수로 바꾼 뒤 `616263` |
| 격리 수준 = Serializable(연결된 MariaDB) | 저장하자 다시 연결 질문, 다시 연결 뒤 `@@tx_isolation`이 `REPEATABLE-READ`에서 `SERIALIZABLE`로 |
| Oracle DBMS_OUTPUT 끄기 | 켜져 있을 때 메시지 탭에 `PUT_LINE` 글이 나오고, 끈 뒤 같은 블록은 글 없이 "Commands completed successfully." |

## 실행 확인 (2026-11-08)

이 브랜치의 빌드를 작업 공간·데이터 폴더 사본(`CHROMITE_DATA`)으로 실행하고, 앱 안에서 Swing API로 조작하는 시험 도구로 확인했다(OS 입력 없음).
PostgreSQL 17(공유 컨테이너, `postgres` DB에서 SELECT만).

| 확인 | 결과 |
|---|---|
| Options 왼쪽 목록: Query Results, Data Formats, Errors and Timeouts, Metadata, Client Identification 페이지 | 열림 |
| 전역 Data Formats: Timestamp 패턴을 `yyyy/MM/dd HH:mm`로 | 견본이 바로 `2026/11/08 03:18`. OK 뒤 `TIMESTAMP '2026-11-08 12:34:56.789'`가 결과 표에 `2026/11/08 12:34` |
| 연결 Settings > Query Results: 끔 상태 | 확인란 꺼짐, 페이지 칸은 모두 고칠 수 없음 |
| 연결별 Maximum rows 3, 연결별 Number "Use grouping" 끔, Save | 다시 연결 질문 없음. 같은 쿼리 창에서 다시 실행하면 10행 중 3행, 숫자 `1234567.891`(전역은 `1,234,567.891`), 타임스탬프는 전역 패턴 그대로. `data-sources.json`의 `custom-properties`에 `resultset.maxrows`, `dataformat.type.number.useGrouping` 등 |
| 연결별 Query Results 끄기 + Client Identification 켜고 이름 `chromite-w2-check`, Save | "Connection changed … reconnect?" 질문, Yes 뒤 `current_setting('application_name')` = `chromite-w2-check`, 행 수는 다시 10(전역 200). `custom-properties`에서 `resultset.maxrows`가 지워짐 |

## 실행 확인 (2026-11-08 오후)

이 브랜치의 빌드를 작업 공간·데이터 폴더 사본(`CHROMITE_DATA`)으로 실행하고, 앱 안에서 Swing API로 조작하는 시험 도구로 확인했다(OS 입력 없음).
PostgreSQL 17, MariaDB 11(공유 컨테이너,
MariaDB에는 확인용 `chr_settings_rest_2` 데이터베이스를 만들고 끝에 지움).

| 확인 | 결과 |
|---|---|
| Options 왼쪽 목록 | 새 페이지 11개가 보이고 목록이 넘치면 스크롤됨 |
| 페이지마다 값을 바꾸고 OK, 다시 시작 | Query Results(레이블 대신 열 이름), Binary and LOB(BLOB 함께 읽기), Logs(기록 켬, 7일), Object Explorer(이름순), Notifications(60초), Code Completion(`AS` 별칭), Data Transfer(대문자), Altibase(들여쓰기 끔), CUBRID(20000), Mimer(Table 다시 묻지 않음, GIS_COORDINATE 켬), Maven 저장소 추가가 다시 시작한 뒤 그대로. 설정 파일에는 바뀐 키만, 데이터 전송 키는 그 번들의 설정 파일에 |
| Maven 저장소 추가(그룹 `com.example`) 후 OK | 고치기 전: OK가 `IllegalStateException: Attribute outside of element`(`MavenRegistry.saveConfiguration`)로 멈추고 대화상자가 닫히지 않음. 고친 뒤: `maven-repositories.xml`에 저장되고 다시 시작해도 목록에 있음 |
| 프록시 호스트·포트·사용자·비밀번호(시험 값) | 설정 파일에는 `ui.proxy.host`·`ui.proxy.port`만, 사용자·비밀번호는 데이터 폴더의 보안 저장소에(평문 없음). 다시 시작한 뒤 칸에 다시 보임. 지우면 보안 저장소에서도 지워짐 |
| SQL 로그 켬 | 작업 공간 `.metadata/chromite_sql_20261108.log`에 직접 실행한 쿼리만 기록(메타데이터 읽기는 기본 종류에서 빠짐) |
| 개체 탐색기 이름순(MariaDB 확인용 테이블, 열을 `zeta, alpha, mid` 순서로 만듦) | 켜면 `alpha, mid, zeta`, 끄고 Columns를 새로 고치면 `zeta, alpha, mid` |
| 결과 표 머리글(MariaDB `SELECT User AS my_user, Host AS my_host …`) | 고치기 전: 레이블 설정과 상관없이 `User, Host`. 고친 뒤: 기본은 `my_user, my_host`, "레이블 대신 열 이름 표시"를 켜면 `User, Host` |
| 연결 대화상자 Options > Settings(MariaDB) | Binary and LOB, Code Completion, Data Transfer 페이지가 있고, 끈 Data Transfer 페이지는 전역 값(번들 저장소의 대문자)을 보임. 켜고 소문자로 저장하면 `data-sources.json` `custom-properties`에 `nameCaseMapping` 등 세 키 |
| "셸 명령" 인증 허용을 켜고 새 PostgreSQL 연결 대화상자 | 인증 목록이 그대로 "Username/password / PostgreSQL PgPass": 효과가 없어 화면에서 뺌 |

확인하지 못한 것: 클라이언트 시간대(ClickHouse 컨테이너 없음), Altibase·CUBRID·Mimer 동작(값 저장만 확인), Data Transfer 매핑의 실제 이름 변환, 디버그 로그 크기 즉시 적용,
Windows 인증서 저장소(다시 시작 뒤 적용, 키 저장만 확인), 끝까지 내리면 더 읽기·열 정렬 위치·필터할 때 감싸기·중첩 값·LOB 읽기의 동작.

## upstream 대비 변경점

- 쿼리 창 오류 처리에서 `STOP_ROLLBACK`(엔진 기본값)을 쓰지 않는다. 멈춘 스크립트가 열린 트랜잭션을 롤백하지 않는다.
- 스크립트 커밋 방식 설정(끝에서 커밋, N줄마다 커밋, 문장마다 자동 커밋)을 두지 않는다. 쿼리 창은 늘 `NO_COMMIT`이다.
- 연결 유형을 바꿔 연결의 커밋 방식이 바뀌면 열린 세션에 적용하고, 커밋하지 않은 변경이 있으면 묻는다(SWT는 다시 연결할 때 적용).
- 격리 수준을 연결 전에도 고를 수 있다(SWT는 연결되어 있을 때만).
- 연결별 설정은 연결 대화상자의 한 탭(Settings)에 모았다(SWT는 연결의 속성 페이지 트리). 연결별 값을 켜면 페이지의 모든 키를 연결의 값으로 쓴다
  (SWT 데이터 형식 페이지는 로캘 기본값과 다른 값만 써서, 전역에서 바꾼 패턴을 연결에서 기본값으로 되돌릴 수 없었다).
- Errors and Timeouts에 "오류 때 롤백", "취소가 안 되면 시간 뒤 연결 닫기"가 없다(트랜잭션 안전 규칙). 2026-11-08부터 모델도 두 키
  (`query.rollback-on-error`, `execute.cancel.checkTimeout`)를 읽지 않고, 남은 값은 시작할 때 지운다(모델 변경: `JDBCStatementImpl`, `AbstractJob`,
  `ModelPreferences`, `BasePlatformImpl`, `DataSourceSerializerModern`).
- 데이터 형식의 이름 있는 프로필 관리가 없다.
- Options의 페이지 목록이 왼쪽에 있다(SSMS Options처럼). Query Results는 General 탭의 절에서 탭으로 옮겼다. 2026-11-08부터 목록 위의 찾기 칸이
  페이지 이름과 설정 글로 페이지를 거른다.
- 모델 변경: `DataFormatterProfile`의 로캘 키 상수 세 개를 공개로 바꿨다(값 변경 없음).
- 모델 변경(2026-11-08 오후): `MavenRegistry.saveConfiguration`의 속성 순서(그룹이 있는 저장소 저장 실패 고침).
- 모델 변경(2026-12-19, 결함 456): `MavenRegistry`가 저장할 때 비운 인증 값과 제거한 저장소의 인증 값을 보안 저장소에서 지움.
- 2026-11-08 오후: 클라이언트 시간대를 바꿔도 실행 중에 JVM 시간대를 바꾸지 않는다(SWT는 OK에서 바꿈). Altibase 실행 계획 방식을 고를 수 없다.
  Maven 저장소 순서를 바꿀 수 없다. 전역 라이브러리는 Options가 아니라 드라이버 관리자에서 고친다. 끝까지 내리면 더 읽기는 연결의 값이 없으면 전역 값을
  따른다(전에는 전역 값을 무시함).

## 변경 이력

- 2026-11-07 최초 작성: SWT 설정 페이지 키 전수와 Swing 효과 판정, Options > Query Execution·Connection Types·Oracle 탭, Query Results의 가져오기 크기·이진 값·숫자 형식,
  연결 대화상자의 격리 수준. 오류로 멈춘 스크립트가 수동 커밋 세션의 열린 트랜잭션을 묻지 않고 롤백하던 것을 고침.
- 2026-11-07 쿼리 창 세션(`database.editor.separate.connection`): Options > Query Execution과 연결 대화상자. 요약 수(추가함 23, 효과 없음 196)와 부록 갱신
  ([transactions.md](transactions.md) "쿼리 창마다 별도 연결").
- 2026-11-08 "다음 작업" 1–4·6순위: 연결별 설정(연결 대화상자 Options > Settings, `SettingsPage`·`ConnectionSettingsOverrides`), Options > Data Formats·
  Errors and Timeouts·Metadata·Client Identification, Query Results를 탭으로 옮김, Options 페이지 목록을 왼쪽으로. 요약 수(추가함 37, 규칙상 두지 않음 4,
  다음 작업 55)와 부록 갱신.
- 2026-11-08 Oracle DBMS_OUTPUT: 값을 바꾸면 열린 쿼리 창 세션에도 다음 문장부터 적용(도구 설명 갱신), 기본 연결 유형 이름을 언어와 상관없이 저장
  ([model-fixes.md](model-fixes.md) "작은 모델·안전·라이선스 수정").
- 2026-11-08 오후 "다음 작업" 5·7–13순위(`chromite/settings-rest-2`): Query Results 읽기와 정렬 절, Binary and LOB, Connections, Drivers(프록시, Maven 저장소),
  Logs, Object Explorer, Notifications, Data Transfer, Code Completion, Altibase, CUBRID, Mimer SQL. `SettingsPage.getGlobalStore`. 끝까지 내리면 더 읽기의
  전역 값이 무시되던 것과 그룹이 있는 Maven 저장소를 저장하지 못하던 것(`MavenRegistry`), 결과 표 머리글이 별칭 대신 원래 열 이름을 보이던 것
  (`ResultSetGridReceiver`)을 고침. 다시 확인해 효과 없는 키 6개를 옮김. 요약 수(추가함 85, 규칙상 두지 않음 5, 다음 작업 0, 효과 없음 202, devel 병합 뒤 다시 셈)와 부록 갱신.
- 2026-11-08 `ui.drivers.global.libraries`: Driver Manager > Global Libraries…로 만듦(후속 #55, [swing-driver-manager.md](swing-driver-manager.md) "전역 라이브러리"). 요약 수(추가함 38, 다음 작업 54)와 8순위·부록 갱신.
- 2026-11-08 스마트 커밋이 동작하게 되어 Connection Types에 두 칸, `transaction.smart.commit`·`.recover`·`connection.closeOnSleep`이 효과 있음으로 바뀜
  ([connection-lifecycle.md](connection-lifecycle.md)). 요약 수는 고치지 않음(메인 세션이 다시 셈).
- 2026-11-08 Altibase·CUBRID 서버 출력 설정이 열린 세션에도 다음 문장부터 적용되어 CUBRID 페이지가 다시 연결을 묻지 않음(evening #19,
  [swing-server-output.md](swing-server-output.md)).
- 2026-11-08 Options의 OK가 한 페이지의 실패로 멈추지 않고 모든 페이지를 저장한 뒤 실패를 알림, Logs 페이지 키가 바뀔 때 SQL 로그 파일 핸들을 닫음
  (evening #33, [model-fixes.md](model-fixes.md) "후속 수정 3").
- 2026-11-08 부록의 `dictionary.max.rows`: 참조 값 고르기가 읽게 되어 "효과 없음"에서 고침([swing-value-editors.md](swing-value-editors.md)).
- 2026-11-08 파일 원본 기본값(dbeaver.io)을 그대로 두기로 한 사용자 결정을 적음.
- 2026-11-08 `query.rollback-on-error`, `execute.cancel.checkTimeout`을 모델이 읽지 않게 하고 남은 값을 시작할 때 지움(`chromite/safety-defaults`,
  "Errors and Timeouts"의 "두 키를 끄는 방법"). SWT 설정을 가져오면 두 키가 동작하던 남은 위험이 없어짐. `postgresql.dd.*` 전역 기본값을 두지 않기로 한
  사용자 결정 5를 "다음 작업" 13순위에 적음.
- 2026-11-08 왼쪽 목록을 `JTabbedPane`에서 `JList` + `CardLayout`으로 바꾸고 넓힘(최소 220), 고정 찾기 칸(페이지 이름 + 설정 글, 일치 강조),
  창을 pack 크기의 1.18배로(화면 90% 이내), 페이지 왼쪽 여백 20, Agent Providers 양식 폭, 페이지 식별자로 열기와 Agent 창 설정 단추
  (app round 1 #8·#13, 위 "목록, 찾기, 페이지 열기").
- 2026-11-09 Connection Types에 "조회만 한 트랜잭션은 문장이 끝나면 자동으로 끝내기"(앱 변경 #31, 기본 꺼짐, 사용자 결정으로 연결 유형마다)
  ([idle-transactions.md](idle-transactions.md) "조회만 한 트랜잭션 끝내기"). 요약 수는 고치지 않음(메인 세션이 다시 셈).
- 2026-11-11 테마 선택에 시스템 설정 따르기(기본값), 운영체제 설정이 바뀌면 따라감(앱 변경 #38, 위 "테마").
- 2026-11-12 옵션 화면 다시 디자인(묶음·아이콘 목록, 카드 행, 스위치, 테마 단추 셋, 넓은 여백)과 확인/취소 대신 Turbrix 저장 표준
  (토글은 바로, 값은 [저장], 떠날 때 묻기). Notifications 페이지가 새 작업 공간에서 끄기를 저장하지 못하던 것을 고침(앱 변경 #59, 위
  "옵션 화면 모양과 저장 (#59)").
- 2026-11-12 General에 UI 글꼴(자동·Pretendard·시스템 글꼴, 기본값 자동)(앱 변경 #43, 위 "UI 글꼴").
- 2026-11-12 UI 글꼴 행과 그 설정을 지움: UI 글꼴은 운영체제 글꼴 하나, 크기 13(앱 변경 #67, 위 "UI 글꼴").
- 2026-11-12 설정을 글로만 가리키던 다섯 화면(여섯 곳)에 그 페이지를 여는 링크·메뉴 항목(`OptionsLinks`, B12, `chromite/small-fixes-r2`, 위 "특정 페이지로 여는 곳").
  `OptionsDialog`는 고치지 않음(재구성 브랜치와 병합 충돌을 피하려고).
- 2026-11-12 안쪽 스크롤 창이 더 움직일 수 없으면 휠을 바깥 스크롤 창에 넘김(`ChromiteScrollPaneUI`, 모든 스크롤 창), 옵션 페이지 휠 한 칸을 약 세 줄로
  (`PAGE_SCROLL_UNIT` 44)(앱 변경 #97, `chromite/options-wheel-scroll`, 위 "휠 스크롤 (#97)"). 회귀 테스트는 실행하지 않았다.
- 2026-11-12 MCP 서버 설명과 템플릿 안내를 줄 바꾸는 글(`WrappingNote`)로(앱 변경 #71 b, `chromite/visual-recheck-fixes`), 위 "잘리던 한 줄 안내". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 `WrappingNote`는 공백에서만 줄을 바꿈(한국어 낱말 가운데서 끊던 것, #71 검토 후속), 위 "잘리던 한 줄 안내"의 "줄 바꾸는 자리". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 메시지 대화상자의 글도 같은 줄 바꿈(`WrappingNote.breakOffset`, `MessageArea`, 앱 변경 #82, `chromite/small-fixes-r3`), 위 "메시지 대화상자도 같은 줄 바꿈". 회귀 테스트는 실행하지 않았다.
- 2026-11-12 #82 검토 후속: `MessageArea`는 낱말 단위로 줄을 바꿀 때만 줄 바꿈 보기를 씀(`lineWrap`이 꺼져 있으면 Swing 보기 그대로), 위 "메시지 대화상자도 같은 줄 바꿈". 회귀 테스트는 실행하지 않았다.
- 2026-11-13 HTML 라벨로 접던 안내 8곳(연결·설정 내보내기와 가져오기, 다른 도구에서 가져오기, 셸 명령 페이지와 승인, 초기화 SQL 승인, URL 안내)을
  `WrappingNote`로: 한국어 낱말 가운데서 끊지 않음. `WrappingNote`에 가장 넓은 폭과 라벨 글꼴을 기본값으로 넣는 UI(앱 변경 #90,
  `chromite/html-label-wrapping`, 위 "HTML 라벨 안내"). 회귀 테스트는 실행하지 않았다.
- 2026-11-13 #90 2차: 경고 아이콘과 안내의 세로 맞춤(`WrappingNote.withIcon`), 같은 원인의 나머지 HTML 안내와 Swing 단어 줄 바꿈 글 상자
  (`WrappingNote.MessageArea`), 굵은 글씨·가운데 맞춤 안내(위 "HTML 라벨 안내 2차"). 회귀 테스트는 실행하지 않았다.
- 2026-11-17 연결 대화상자 Settings 탭의 왼쪽 배치 탭을 Options와 같은 페이지 목록(`JList` + `CardLayout`, `OptionsDialog.PageListRenderer` 공유)으로
  (앱 변경 #150, `chromite/connection-settings-sidebar`, 위 "연결 Settings 탭의 페이지 목록 (#150)"). 회귀 테스트는 실행하지 않았다.
- 2026-11-22 "Errors and Timeouts"의 "취소는 늘 가장 안쪽 블록(문장)만"을 바로잡음(가장 안쪽 블록은 세션일 수도 있음), 다른 세션 뒤에서 기다리는 취소(앱 변경 #161,
  [cancel-busy-connection.md](cancel-busy-connection.md)).
- 2026-11-28 Connection Types의 "편집 제한 해제" 스위치: 운영 유형이 막거나 확인하는 것의 정리와, 데이터 변경 확인·데이터/구조 편집·가져오기 제한을
  한 번에 끄는 스위치(새 저장 값 없음, 기본 꺼짐)(VOC 191, `chromite/production-edit-option`, 위 "운영 연결의 편집 제한"). 회귀 테스트는 실행하지 않았다.
- 2026-11-28 보기가 `Scrollable`이 아니고 막대 단위를 정하지 않은 스크롤 창은 휠 단위 16(`ChromiteScrollPaneUI`, 모든 스크롤 창): 연결 대화상자 Options의
  연결 속성 탭이 휠 한 칸에 3px만 움직이던 문제. `ConnectionNetworkPage`·`ConnectionSettingsOverrides`가 막대에 주던 16은 지움(VOC 192,
  `chromite/connection-dialog-scroll`, 위 "스크롤 단위 기본값 (VOC 192)"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Options > PostgreSQL(새 PostgreSQL 연결의 공급자 속성 처음 값 7키, 새 연결 대화상자가 채움)과 Options > H2(허용 클래스), H2 오류 글이 가리키는 곳을
  Tools > Options > H2로(앱 변경 365, `chromite/port-options-postgresql-h2`, 위 "Options > PostgreSQL, H2"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Query Results의 "중첩 값(배열, 구조체)을 열로 펼쳐 보기" 확인란과 문구 키를 지움: 결과 표가 중첩 바인딩을 그리지 않아 효과가 없음
  (앱 변경 370, 결정 D22, `chromite/port-remove-nested-values-setting`, 위 "중첩 값 확인란을 지움"). 요약 수(추가함 84, 효과 없음 203)와 부록 갱신.
  회귀 테스트는 실행하지 않았다.
- 2026-12-15 Connections에 네트워크 절: SSL/TLS 디버그(SWT Expert Settings, 결정 D20·P39, 앱 변경 373, `chromite/port-network-expert-options`,
  위 "Options > Connections"). 선호 IP 스택·주소는 시작할 때 바꾸는 속성을 JDK가 이미 읽은 뒤라 효과가 없어 두지 않음(실행 확인).
  요약 수(추가함 85, 효과 없음 202), 페이지별 정리와 부록 갱신. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Notifications에 정보 알림 표시(경고·오류는 늘 보임), 알림 닫힘 시간(초), 작업이 끝나면 소리 내기(결정 D10·P34, 앱 변경 379,
  `chromite/port-notification-settings`, [swing-notifications.md](swing-notifications.md)). 세 키의 읽는 곳을 Swing 알림 창에 만들고 기본값은 전 동작(켬, 6초, 소리 없음).
  소리 크기는 효과 없음으로 둠. 요약 수(추가함 88, 효과 없음 199), "Options > Object Explorer, Notifications" 표, 페이지별 정리와 부록 갱신. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 선호 IP 주소를 시작의 맨 앞에서 적용하고 Connections의 네트워크 절에 둠(앱 변경 377, `chromite/network-ip-preference`, 위 "Options > Connections").
  선호 IP 스택은 JDK가 애플리케이션 코드보다 앞서 읽어 앱에서 정할 수 없음(시작 인수로만). 요약 수(추가함 89, 효과 없음 198), 페이지별 정리와 부록 갱신.
- 2026-12-15 General에 Confirmations 묶음: 끝내기 질문과 드라이버 다운로드 질문의 "다시 묻지 않음"을 되돌리는 스위치(결정 D8·D9·P33, 앱 변경 384,
  `chromite/port-dont-ask-again`, 위 "General의 Confirmations"). 요약 수(추가함 90, 효과 없음 197), 페이지별 정리와 부록 갱신. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Editor > Formatting에 서식기 세부 설정 5개와 설정을 따르는 미리 보기, Format SQL은 default·compact 서식기만 씀(결정 D33·D35, P45, 앱 변경 389,
  `chromite/port-formatter-dialect-settings`, 위 "서식기 세부 설정"). SQL 방언 페이지는 저장하는 키가 없어 두지 않음. 요약 수(추가함 95, 효과 없음 201),
  페이지별 정리와 부록 갱신. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Chromite Agent에 @ai 명령 탭: `@ai`가 만든 SQL의 실행 확인 규칙 4키, 기본값은 지금 그대로(결정 D50·P48, 앱 변경 393,
  `chromite/port-ai-confirm-rule-settings`, 위 "Chromite Agent의 @ai 명령 탭"). 요약 수(추가함 99), 페이지별 정리와 부록 갱신. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Query Execution에 문장 시간 제한(`statement.timeout`), Notifications에 커밋·롤백 뒤 알림(`transaction.show.notifications`)(결정 D3·D4, 앱 변경 392,
  `chromite/port-isolation-timeout-tx-notice`, [transactions.md](transactions.md) "문장 시간 제한"·"커밋·롤백 뒤 알림"). 요약 수(추가함 101, 효과 없음 199),
  두 페이지 표, 페이지별 정리(Transactions, SQL Processing), "다음 작업" 14, 부록 갱신. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Options &gt; Editor에 Code Editing(따옴표·괄호 닫기, 탭 너비, 탭 대신 공백, 접기)과 Generate SQL(생성 옵션 열두 개) 구역(앱 변경 412, P09,
  SWT 대조 B-S45·S31·S41, `chromite/port-editor-small-tools`, 위 "Options > Editor > Code Editing", "Options > Editor > Generate SQL"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Options > Data Transfer의 대체 출력 폴더(`fallbackOutputDirectory`, 전역 페이지만). 키 표의 "효과 없음(읽는 곳 없음)"은 틀렸다:
  `StreamTransferConsumer`가 읽는다(앱 변경 411, [swing-data-transfer.md](swing-data-transfer.md) "대체 출력 폴더").
- 2026-12-19 Query Results에 "결과 표" 절(한 행 걸러 배경색, 고른 칸이 있는 행 강조, 열 너비를 값에만 맞추기, 숫자·날짜 오른쪽 정렬, 공백 문자 표시)과 결과 표의
  "이진 표시 형식" 메뉴(B-R26·B-R15, 앱 변경 452, P03, `chromite/port-grid-display-settings`, 위 "결과 표 표시"). 요약 수(추가함 111, 효과 없음 189),
  페이지별 정리와 부록 갱신. 회귀 테스트는 실행하지 않았다.
- 2026-12-19 Drivers의 Maven 저장소: 비운 사용자 이름·비밀번호와 제거한 저장소의 인증 값이 보안 저장소에 남아 다시 시작하면 되살아나던 것을 고침
  (`MavenRegistry.saveConfiguration`, 결함 456, `chromite/defect-456-ssh-port-decimal`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 결과 요약을 부록의 행으로 다시 셈(추가함 112, 이미 있음 7, 공급자 속성 7, 규칙상 두지 않음 5, 다음 작업 4, 효과 없음 184, 계 319).
  전 요약(추가함 111, 다음 작업 0, 효과 없음 189)에는 대체 출력 폴더(앱 변경 411)와, 2026-11-08부터 읽는 스마트 커밋 2키·절전 때 닫기·`dictionary.max.rows`가
  빠져 있었다. 페이지별 정리의 Dictionaries 줄도 부록에 맞춤. 부록 뒤에 있던 변경 이력 여덟 항목을 날짜 자리로 옮김(글은 그대로)(앱 변경 461, 문서만).
- 2026-12-19 "결과 표 표시": 숫자·날짜 오른쪽 정렬이 레코드 보기의 값과 텍스트 보기에도 적용됨(결함 489, `chromite/defect-489-record-view-align`,
  [swing-result-viewer.md](swing-result-viewer.md) "레코드 보기"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 16진수 이진 표시 형식의 글자가 앞의 `0x`·`0X`를 받음(위 "Options > Query Results", 결함 490, `chromite/defect-490-binary-filter-text`).
  회귀 테스트는 실행하지 않았다.
- 2026-12-19 이진 표시 형식의 글자 읽기: 16진수 형식은 숫자가 아닌 글자와 홀수 개의 숫자를 받지 않고, 텍스트 형식은 0xA1–0xFF 글자를 같은 바이트로 읽음
  (위 "Options > Query Results", 결함 492, `chromite/defect-492-binary-text-parsers`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 SQL Server 연결의 이진 값 표시 형식 기본값이 16진수(드라이버 기본값). 결과 표 "이진 표시 형식" 메뉴의 표시가 값이 보이는 형식을 따르고
  드라이버 기본값이 있는 연결에서 고른 형식은 그 연결에 씀, 연결 Settings 탭의 끈 페이지가 연결이 따르는 값을 보임(위 "이진 값 표시 형식의 기본값",
  결함 500, `chromite/defect-500-mssql-binary-hex`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 이진 표시 형식의 글자 읽기: Base64 형식은 아닌 글자와 빠지거나 잘못된 `=`를 받지 않고, 텍스트 형식은 0xFF보다 큰 글자를 받지 않음
  (위 "Options > Query Results", 결함 510, `chromite/defect-510-base64-parse`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 페이지별 정리의 DataDam 줄에 DataDam 삭제를 적음(작업 505, [datadam-removal.md](datadam-removal.md)).
- 2026-12-20 Options > Oracle의 "모든 동의어 읽기"를 "동의어 대상에 Java 클래스 표시"로, 도구 설명을 실제 효과(끄면 Java 클래스의 동의어에 형식과
  링크 없음)로 고침. 동작은 그대로(결함 587, `chromite/defect-587-oracle-read-all-synonyms-text`, 위 "Options > Oracle"). 회귀 테스트는 실행하지 않았다.
- 2026-12-20 Options > Oracle과 Oracle 연결의 Settings에서 "동의어 대상에 Java 클래스 표시"(`oracle.read.all.synonyms`)를 지움(사용자 결정 "권장대로").
  동의어는 늘 켠 것처럼 읽고, 저장된 값은 남지만 읽지 않음. 요약 수(추가함 111, 효과 없음 185), 페이지별 정리와 부록 갱신(작업 594,
  `chromite/task-594-remove-oracle-synonym-option`, 위 "Options > Oracle"). 회귀 테스트는 실행하지 않았다.
- 2026-12-25 파일 원본의 기본값(DBeaver 서버)을 비움(작업 714, 사용자 결정, [drivers.md](drivers.md) "사용자가 추가하는 드라이버 파일"). 화면과 설정 키는 그대로.
- 2026-12-25 Options > Drivers의 파일 원본(`ui.drivers.sources`)을 지움(사용자 결정). 요약 수(추가함 110, 효과 없음 186), 페이지별 정리와 부록 갱신(작업 716, `chromite/task-716-remove-file-sources`).
  회귀 테스트는 실행하지 않았다.
- 2026-12-26 Connection Types에 쓰기 전에 연결 이름 입력(작업 721, `chromite/task-721-typed-connection-name`, [production-protection.md](production-protection.md)).
  회귀 테스트는 실행하지 않았다.
- 2026-12-26 Connection Types에 쓰기 허용 시간, 새 연결을 읽기 전용으로(작업 722, `chromite/task-722-write-hours`, [production-protection.md](production-protection.md)).
  회귀 테스트는 실행하지 않았다.
- 2026-12-26 Connection Types의 카드 오른쪽이 잘리던 것을 고침(작업 737, `chromite/task-737-script-task-reason`, 위 "연결 유형 양식의 폭"). 회귀 테스트는 실행하지 않았다.
- 2026-12-26 Options > Connection Types: 회사 정책이 정한 옵션을 잠금(작업 738, `chromite/task-738-company-policy`, [company-policy.md](company-policy.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 카드와 테마 단추의 모서리를 토큰에 맞춤(작업 778, `chromite/task-778-corner-tokens`, [design-spec.md](design-spec.md) "모서리 토큰").
- 2026-12-27 메시지 대화상자(`SwingPlatformUI.createMessageComponent`)가 열려 있을 때 테마가 바뀌면(시스템 테마를 따를 때) 글의 마지막 줄이 잘리던 문제: 테두리를 null로 두면 룩앤필이 여백이 있는 기본 테두리를 넣는다. 빈 테두리를 둠(작업 831,
  `chromite/task-831-message-dialog`). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 Data Transfer의 최대 형식 길이: 기본값 32767은 제한 없음(작업 1088, [swing-data-transfer.md](swing-data-transfer.md) "최대 형식 길이"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 문서만: 메타데이터용 별도 연결은 바꾸는 화면이 없음(작업 1309). 전에는 연결 대화상자에 있다고 적혀 있었다.

## 부록: 키별 상태

`263b8ddb45`의 설정 페이지 키(페이지 클래스가 참조하는 상수와 감사 표의 키). 페이지 id, 링크, 변수 이름처럼 설정이 아닌 문자열은 뺐다.

| SWT 페이지 | 키 | Swing 상태 |
|---|---|---|
| General | `java.client.timezone` | **추가함**: Options > Connections(2026-11-08). 시작할 때 적용(S12, [platform-startup.md](platform-startup.md)) |
| General | `ui.auto.update.check` | 효과 없음(읽는 곳 없음) |
| User Interface | `ui.showZoomRestartPrompt` | 효과 없음(읽는 곳 없음) |
| User Interface | `ui.statusBar.show.breadcrumbs` | 효과 없음(읽는 곳 없음) |
| User Interface | `ui.statusBar.show.statusLine` | 효과 없음(읽는 곳 없음) |
| User Interface | `ui.use.redirect.auth` | 효과 없음(읽는 곳 없음) |
| Editors | `navigator.editor.full-name` | 효과 없음(읽는 곳 없음) |
| Editors | `navigator.editor.show.preview` | 효과 없음(읽는 곳 없음) |
| Editors | `navigator.refresh.editor.open` | 효과 없음(읽는 곳 없음) |
| Editors | `navigator.sync.editor.datasource` | 효과 없음(읽는 곳 없음) |
| Editors | `ui.editors.disconnect-on-editors-close` | 효과 없음(읽는 곳 없음) |
| Editors | `ui.editors.keep-editors-on-disconnect` | 효과 없음(읽는 곳 없음) |
| Editors | `ui.editors.reopen-after-restart` | 효과 없음(읽는 곳 없음) |
| Query Manager | `qm.historyDays` | **추가함**: Options > Logs(2026-11-08) |
| Query Manager | `qm.logDirectory` | **추가함**: Options > Logs(2026-11-08) |
| Query Manager | `qm.maxEntries` | 효과 없음(읽는 곳 없음) |
| Query Manager | `qm.objectTypes` | **추가함**: Options > Logs(2026-11-08) |
| Query Manager | `qm.queryTypes` | **추가함**: Options > Logs(2026-11-08) |
| Query Manager | `qm.storeLogs` | **추가함**: Options > Logs(2026-11-08) |
| Accessibility | `screen.reader.accessibility` | 효과 없음(읽는 곳 없음) |
| Accessibility | `screen.reader.force.focus` | 효과 없음(읽는 곳 없음) |
| Errors and Timeouts | `connection.close.timeout` | **추가함**: Options > Errors and Timeouts(2026-11-08) |
| Errors and Timeouts | `connection.open.timeout` | **추가함**: Options > Errors and Timeouts(2026-11-08) |
| Errors and Timeouts | `connection.validation.timeout` | **추가함**: Options > Errors and Timeouts(2026-11-08) |
| Errors and Timeouts | `execute.cancel.checkTimeout` | 두지 않음: 트랜잭션 안전 규칙(세션 단위 취소로 연결이 끊길 수 있음, 2026-11-08). 2026-11-08부터 모델이 읽지 않음 |
| Errors and Timeouts | `execute.recover.enabled` | **추가함**: Options > Errors and Timeouts(2026-11-08) |
| Errors and Timeouts | `execute.recover.retryCount` | **추가함**: Options > Errors and Timeouts(2026-11-08) |
| Errors and Timeouts | `query.rollback-on-error` | 두지 않음: 트랜잭션 안전 규칙(묻지 않고 롤백, 2026-11-08). 2026-11-08부터 모델이 읽지 않음 |
| Error Logs | `logs.debug.enabled` | 효과 없음(읽는 곳 없음) |
| Error Logs | `logs.debug.location` | 효과 없음(읽는 곳 없음) |
| Error Logs | `logs.files.output.maxCount` | **추가함**: Options > Logs(2026-11-08) |
| Error Logs | `logs.files.output.maxSize` | **추가함**: Options > Logs(2026-11-08) |
| Connections | `connection.closeOnSleep` | 다음 작업: 2026-11-08부터 읽음(macOS 절전 알림, [connection-lifecycle.md](connection-lifecycle.md) "절전"), 화면 없음 |
| Connections | `connection.sanitizeDriverProperties` | **추가함**: Options > Connections(2026-11-08) |
| Connections | `connection.shellAuthModelEnabled` | 효과 없음: Swing 연결 대화상자가 셸 명령 인증을 고를 수 없게 거름(`ConnectionAuthModels`, 2026-11-08 확인) |
| Connections | `connections.useWinTrustStoreType` | **추가함**: Options > Connections(2026-11-08, Windows만, 다시 시작 뒤 적용) |
| Connections | `navigator.settings.default.connectionPattern` | 효과 없음(읽는 곳 없음) |
| Client Identification | `database.connect.processEnvVars` | **추가함**: Options > Client Identification(2026-11-08) |
| Client Identification | `database.meta.client.name.disable` | **추가함**: Options > Client Identification(2026-11-08) |
| Client Identification | `database.meta.client.name.override` | **추가함**: Options > Client Identification(2026-11-08) |
| Client Identification | `database.meta.client.name.value` | **추가함**: Options > Client Identification(2026-11-08) |
| Transactions | `transaction.auto.close.enabled` | 효과 없음: #97에서 키를 지움. Options > Connection Types와 연결 대화상자의 유휴 트랜잭션 알림으로 바뀜 |
| Transactions | `transaction.auto.close.ttl` | 효과 없음: 위와 같음 |
| Transactions | `transaction.ddl.behavior` | 효과 없음(읽는 곳 없음) |
| Transactions | `transaction.show.notifications` | **추가함**: Options > Notifications의 커밋·롤백 뒤 알림(2026-12-15, 앱 변경 392) |
| Transactions | `transaction.smart.commit` | 다음 작업: 2026-11-08부터 쿼리 창이 연결별 값을 읽음(`SmartCommit`), 연결별 화면 없음. 유형 기본값은 Connection Types |
| Transactions | `transaction.smart.commit.recover` | 다음 작업: 위와 같음 |
| Metadata | `database.meta.casesensitive` | **추가함**: Options > Metadata(2026-11-08) |
| Metadata | `database.meta.disableAdditionalRead` | **추가함**: Options > Metadata(2026-11-08) |
| Metadata | `database.meta.extra.ddl.info` | **추가함**: Options > Metadata(2026-11-08) |
| Metadata | `database.meta.separate.connection` | 화면 없음: 저장된 값을 읽기만 함(`JDBCRemoteInstance`). 연결 대화상자는 연결 테스트에만 `NEVER`를 씀 |
| Metadata | `database.meta.server.side.filters` | **추가함**: Options > Metadata(2026-11-08) |
| Metadata | `database.props.expensive` | **추가함**: Options > Metadata(2026-11-08) |
| Drivers | `driver.selector.showCommercialDrivers` | 효과 없음(읽는 곳 없음) |
| Drivers | `ui.drivers.home` | **추가함**: Options > Drivers(2026-11-08) |
| Drivers | `ui.drivers.offline` | 이미 있음: 드라이버 관리자 |
| Drivers | `ui.drivers.sources` | 효과 없음: 2026-12-25 지움(읽는 곳 없음) |
| Drivers | `ui.drivers.version.update` | **추가함**: Options > Drivers(2026-11-08) |
| Drivers | `ui.proxy.host` | **추가함**: Options > Drivers(2026-11-08) |
| Drivers | `ui.proxy.port` | **추가함**: Options > Drivers(2026-11-08) |
| Drivers | `ui.proxy.user` | **추가함**: Options > Drivers(2026-11-08, 비밀번호와 함께 보안 저장소) |
| Classpath | `ui.drivers.global.libraries` | **추가함**(2026-11-08 Driver Manager > Global Libraries…). 조사 당시: 읽음, 화면 없음 → 다음 작업 |
| Navigator | `navigator.color.nodes.all` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.connection.doubleClick` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.editor.showGrid` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.expand.on.connect` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.group.by.driver` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.long.list.fetch.size` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.object.defaultEditorPage` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.object.doubleClick` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.restore.filters` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.restore.state.depth` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.show.child.count` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.show.connection.host` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.show.folder.placeholders` | 효과 없음: 프로젝트 리소스 노드만 읽음(`DBNProjectDesktop`), Swing 개체 탐색기는 리소스 노드를 보이지 않음(2026-11-08 확인) |
| Navigator | `navigator.show.node.actions` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.show.objects.description` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.show.objects.tips` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.show.statistics.info` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.show.tooltips` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.show.tooltips.file.contents` | 효과 없음(읽는 곳 없음) |
| Navigator | `navigator.sort.case.insensitive` | **추가함**: Options > Object Explorer(2026-11-08) |
| Navigator | `navigator.sort.case.insensitive.ignore.case` | **추가함**: Options > Object Explorer(2026-11-08) |
| Navigator | `navigator.sort.forlers.first` | **추가함**: Options > Object Explorer(2026-11-08) |
| Confirmations | `com.seizia.chromite.core.confirm.` | **추가함**: Options > General > Confirmations(`exit`, `driver_download`, 2026-12-15)와 Query Editor 묶음(`dangerous_sql`, `drop_sql`) |
| AI > Configuration | `ai.confirmation.sql` | **추가함**: Options > Chromite Agent > @ai 명령(2026-12-15, 앱 변경 393, 기본값 그대로: 물음) |
| AI > Configuration | `ai.confirmation.dml` | **추가함**: Options > Chromite Agent > @ai 명령(2026-12-15, 앱 변경 393, 수동 커밋 전환 포함) |
| AI > Configuration | `ai.confirmation.ddl` | **추가함**: Options > Chromite Agent > @ai 명령(2026-12-15, 앱 변경 393) |
| AI > Configuration | `ai.confirmation.other` | **추가함**: Options > Chromite Agent > @ai 명령(2026-12-15, 앱 변경 393) |
| Notifications | `agent.long.operation.notify` | **추가함**: Options > Notifications(2026-11-08) |
| Notifications | `agent.long.operation.timeout` | **추가함**: Options > Notifications(2026-11-08) |
| Notifications | `notifications.closeDelay` | **추가함**: Options > Notifications(2026-12-15, 앱 변경 379, `NotificationToast`) |
| Notifications | `notifications.enabled` | **추가함**: Options > Notifications(2026-12-15, 앱 변경 379, 정보 알림만 거름) |
| Notifications | `notifications.soundEnabled` | **추가함**: Options > Notifications(2026-12-15, 앱 변경 379, 작업 완료 시스템 소리) |
| Notifications | `notifications.soundVolume` | 효과 없음(읽는 곳 없음: 시스템 소리에는 크기가 없음, SWT도 소리 파일에만 씀) |
| Miscellaneous | `ui.show.holiday.decorations` | 효과 없음(읽는 곳 없음) |
| Expert Settings | `connections.debugNetworkConnections` | **추가함**: Options > Connections(2026-12-15, 시작할 때 `javax.net.debug=all`, 다시 시작 뒤 적용) |
| Expert Settings | `connections.preferredIPAddresses` | **추가함**: Options > Connections(2026-12-15, 시작의 맨 앞에서 `java.net.preferIPv6Addresses`, 다시 시작 뒤 적용. IPv4는 JDK 기본값과 같음) |
| Expert Settings | `connections.preferredIPType` | 효과 없음: JDK가 `java.net.preferIPv4Stack`을 애플리케이션 코드보다 앞서 읽음. 시작 인수 `-Djava.net.preferIPv4Stack=true`로만 정함(2026-12-15 실행 확인, "Options > Connections") |
| Data Transfer | `captureUnsavedTaskLogs` | 효과 없음(읽는 곳 없음) |
| Data Transfer | `fallbackOutputDirectory` | **추가함**: Options > Data Transfer "대체 출력 폴더"(2026-12-15, 앱 변경 411, 전역만. `StreamTransferConsumer`가 출력 폴더에 파일을 만들지 못할 때 읽음. 2026-12-27부터 저장된 작업은 읽지 않고 실패) |
| Data Transfer | `maxTypeLengthMapping` | **추가함**: Options > Data Transfer(2026-11-08, 연결별 값) |
| Data Transfer | `nameCaseMapping` | **추가함**: Options > Data Transfer(2026-11-08, 연결별 값) |
| Data Transfer | `reconnectToLastDatabase` | 효과 없음(읽는 곳 없음) |
| Data Transfer | `replaceMapping` | **추가함**: Options > Data Transfer(2026-11-08, 연결별 값) |
| GIS Viewer | `gis.view.defaultSRID` | 효과 없음(읽는 곳 없음) |
| GIS Viewer | `gis.view.maxObjectsRender` | 효과 없음(읽는 곳 없음) |
| GIS Viewer | `gis.view.minZoomLevel` | 효과 없음(읽는 곳 없음) |
| Altibase | `altibase.dbms.output` | **추가함**: Options > Altibase(2026-11-08, Altibase 연결의 연결별 값) |
| Altibase | `altibase.explain.plan.type` | 두지 않음: "EXPLAIN PLAN = ON"은 계획 보기가 문장을 실행함(2026-11-08) |
| Altibase | `altibase.plan.prefix` | **추가함**: Options > Altibase(2026-11-08, Altibase 연결의 연결별 값) |
| CUBRID | `pref.dbms.output` | **추가함**: Options > CUBRID(2026-11-08, CUBRID 연결의 연결별 값) |
| CUBRID | `pref.dbms.output.buffer.size` | **추가함**: Options > CUBRID(2026-11-08, CUBRID 연결의 연결별 값) |
| Mimer SQL | `mimer.confirm.drop_cascade.` | **추가함**: Options > Mimer SQL(2026-11-08, 종류마다) |
| Mimer SQL | `mimer.gis.coordinate.auto_map` | **추가함**: Options > Mimer SQL(2026-11-08) |
| Mimer SQL | `mimer.gis.grid_point_text` | **추가함**: Options > Mimer SQL(2026-11-08) |
| Mimer SQL | `mimer.gis.latlong.auto_decimal` | **추가함**: Options > Mimer SQL(2026-11-08) |
| Mimer SQL | `mimer.gis.location.auto_map` | **추가함**: Options > Mimer SQL(2026-11-08) |
| Oracle | `oracle.dbms.output` | **추가함**: Options > Oracle |
| Oracle | `oracle.disable.script.escape` | **추가함**: Options > Oracle |
| Oracle | `oracle.explain.table` | **추가함**: Options > Oracle |
| Oracle | `oracle.meta-search-in-sequences` | 연결별 공급자 속성: 연결 대화상자 Provider Properties |
| Oracle | `oracle.meta-search-in-synonyms` | 연결별 공급자 속성: 연결 대화상자 Provider Properties |
| Oracle | `oracle.read.all.synonyms` | 효과 없음: 2026-12-20 지움, 동의어는 늘 켠 것처럼 읽음(읽는 곳 없음) |
| Oracle | `oracle.show-date-as-date` | 연결별 공급자 속성: 연결 대화상자 Provider Properties |
| Oracle | `oracle.support.rowid` | **추가함**: Options > Oracle |
| PostgreSQL | `postgresql.dd.plain.string` | 연결별 공급자 속성: 연결 대화상자 Provider Properties |
| PostgreSQL | `postgresql.dd.tag.string` | 연결별 공급자 속성: 연결 대화상자 Provider Properties |
| PostgreSQL | `read-keys-with-columns` | 연결별 공급자 속성: 연결 대화상자 Provider Properties |
| PostgreSQL | `replace-legacy-timezone` | 연결별 공급자 속성: 연결 대화상자 Provider Properties |
| PostgreSQL | `show-database-statistics` | 효과 없음: `collectObjectStatistics`를 부르는 곳 없음, 공급자 속성으로 선언도 안 됨(2026-11-08 확인) |
| Data Editor | `keep.statement.open` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.autofetch.next.segment` | **추가함**: Options > Query Results(2026-11-08, 전역 값이 무시되던 것 고침) |
| Data Editor | `resultset.automatic.row.count` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.cancel.timeout` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.column.label.ignore` | **추가함**: Options > Query Results(2026-11-08) |
| Data Editor | `resultset.confirm.beforeSave` | 이미 있음: Options > Query Results(2026-11-08 General 탭에서 옮김) |
| Data Editor | `resultset.datetime.editor` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.edit.disableIfKeyMissing` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.edit.key.use_all_columns` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.edit.new.row.after` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.edit.refreshAfterUpdate` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.edit.undoLevel` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.fetch.size` | **추가함**: Options > Query Results(2026-11-08 General 탭에서 옮김) |
| Data Editor | `resultset.filter.use.navigator` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.image.browser` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.mark.cell.value.occurrences` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.maxrows` | 이미 있음: Options > Query Results(2026-11-08 General 탭에서 옮김) |
| Data Editor | `resultset.maxrows.sql` | **추가함**: Options > Query Results(2026-11-08) |
| Data Editor | `resultset.order.mode` | **추가함**: Options > Query Results(2026-11-08) |
| Data Editor | `resultset.order.policy` | 효과 없음: `JDBCTable.readData`(테이블 자체 읽기)만 읽음, Swing 결과 표는 그 경로를 쓰지 않음(2026-11-08 확인) |
| Data Editor | `resultset.reread.on.scroll` | 효과 없음(읽는 곳 없음) |
| Data Editor | `resultset.show.errorDialog` | 효과 없음(읽는 곳 없음) |
| Data Editor | `sql.query.filter.force.subselect` | **추가함**: Options > Query Results(2026-11-08) |
| Binary Editor | `content.cache.blob` | **추가함**: Options > Binary and LOB(2026-11-08) |
| Binary Editor | `content.cache.clob` | **추가함**: Options > Binary and LOB(2026-11-08) |
| Binary Editor | `content.cache.maxsize` | **추가함**: Options > Binary and LOB(2026-11-08) |
| Binary Editor | `content.hex.encoding` | **추가함**: Options > Binary and LOB(2026-11-08) |
| Binary Editor | `content.memory.maxsize` | **추가함**: Options > Binary and LOB(2026-11-08, 전역만) |
| Binary Editor | `resultset.binary.editor` | 효과 없음(읽는 곳 없음) |
| Binary Editor | `resultset.binary.representation` | **추가함**: Options > Query Results(2026-11-08 General 탭에서 옮김) |
| Binary Editor | `resultset.binary.stringMaxLength` | **추가함**: Options > Query Results(2026-11-08 General 탭에서 옮김) |
| Binary Editor | `resultset.commit.oncontentapply` | 효과 없음(읽는 곳 없음) |
| Binary Editor | `resultset.commit.oneditapply` | 효과 없음(읽는 곳 없음) |
| Binary Editor | `resultset.edit.longaslob` | 효과 없음(읽는 곳 없음) |
| Binary Editor | `resultset.edit.maxtextsize` | 효과 없음(읽는 곳 없음) |
| Binary Editor | `resultset.string.use.content.editor` | 효과 없음(읽는 곳 없음) |
| Appearance | `resultset.behavior.autoCompleteProposial` | 효과 없음(읽는 곳 없음) |
| Appearance | `resultset.behavior.autoSwitchMode` | 효과 없음(읽는 곳 없음) |
| Appearance | `resultset.behavior.showFiltersPanelInSingleTabMode` | 효과 없음(읽는 곳 없음) |
| Appearance | `resultset.calc.columnWidthByValues` | **추가함**: Options > Query Results "결과 표"(2026-12-19) |
| Appearance | `resultset.show.columnHeaderExtra` | 효과 없음(읽는 곳 없음) |
| Appearance | `resultset.show.connectionName` | 효과 없음(읽는 곳 없음) |
| Appearance | `resultset.show.filterPanel` | 효과 없음(읽는 곳 없음) |
| Appearance | `resultset.show.rightJustifyDateTime` | **추가함**: Options > Query Results "결과 표"(2026-12-19) |
| Appearance | `resultset.show.rightJustifyNumbers` | **추가함**: Options > Query Results "결과 표"(2026-12-19) |
| Appearance | `resultset.transform.complex.type` | 효과 없음(모델 변환기가 읽지만 결과 표가 중첩 열을 그리지 않음. 2026-11-08에 넣은 확인란을 2026-12-15 지움, BigQuery 자료형 종류는 키의 기본값으로) |
| Grid | `resultset.behavior.doubleClick` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.behavior.inlineEnter` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.grid.value.format` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.hScroll.smooth` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.highlight.selectedRows` | **추가함**: Options > Query Results "결과 표"(2026-12-19) |
| Grid | `resultset.max.column.def.width` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.attFilters` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.attIcons` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.attrOrder` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.boolean.checkbox` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.boolean.toggleOnClick` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.cellIcons` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.colorizeDataTypes` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.column.position` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.oddRows` | **추가함**: Options > Query Results "결과 표"(2026-12-19) |
| Grid | `resultset.show.row.batch.size` | 효과 없음(읽는 곳 없음) |
| Grid | `resultset.show.whitespace.characters` | **추가함**: Options > Query Results "결과 표"(2026-12-19) |
| Plain text | `resultset.text.delimiter.bottom` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.delimiter.leading` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.delimiter.top` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.delimiter.trailing` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.extra.spaces` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.line.number` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.max.column.size` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.show.nulls` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.tab.size` | 효과 없음(읽는 곳 없음) |
| Plain text | `resultset.text.value.format` | 효과 없음(읽는 곳 없음) |
| Data Formats | `resultset.format.datetime.native` | 이미 있음: Options > Query Results(2026-11-08 General 탭에서 옮김) |
| Data Formats | `resultset.format.numeric.native` | **추가함**: Options > Query Results(2026-11-08 General 탭에서 옮김) |
| Data Formats | `resultset.format.numeric.scientific` | **추가함**: Options > Query Results(2026-11-08 General 탭에서 옮김) |
| Dictionaries | `dictionary.max.rows` | 2026-11-08부터 참조 값 고르기가 한 번에 읽는 수로 읽음(설정 화면은 아직 없음, [swing-value-editors.md](swing-value-editors.md)) |
| Dictionaries | `resultset.reference.value.description.column.patterns` | 효과 없음: 사전(참조 값 고르기)만 읽음, Swing에 그 화면 없음(2026-11-08 확인) |
| ERD | `erd.diagram.change.borders.colors` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.diagram.change.header.colors` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.diagram.show.partitions` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.diagram.show.views` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.grid.enabled` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.grid.height` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.grid.snap` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.grid.width` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.load.lazy.descriptions` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.print.margin-bottom` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.print.margin-left` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.print.margin-right` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.print.margin-top` | 효과 없음(읽는 곳 없음) |
| ERD | `erd.print.page-mode` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.autoSaveActiveSchema` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.autoSaveOnChange` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.autoSaveOnClose` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.autoSaveOnExecute` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.outputPanel.autoShow` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.resultSet.closeOnError` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.resultSet.orientation` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.resultSet.queryTabLimit` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `SQLEditor.resultSet.replaceCurrentTab` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `database.editor.connect.on.activate` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `database.editor.connect.on.execute` | 효과 없음(읽는 곳 없음) |
| SQL Editor | `database.editor.separate.connection` | **추가함**: Options > Query Execution, 연결 대화상자(2026-11-07) |
| Code Editor | `SQLEditor.Folding.enabled` | **추가함**: Options > Editor > Code Editing(2026-12-15) |
| Code Editor | `SQLEditor.closeBrackets` | **추가함**: Options > Editor > Code Editing(2026-12-15, 기본 끔) |
| Code Editor | `SQLEditor.closeDoubleQuotes` | **추가함**: Options > Editor > Code Editing(2026-12-15) |
| Code Editor | `SQLEditor.closeSingleQuotes` | **추가함**: Options > Editor > Code Editing(2026-12-15) |
| Code Editor | `SQLEditor.format.extractFromSource` | 효과 없음(읽는 곳 없음) |
| Code Editor | `SQLEditor.format.keywordCaseAuto` | 효과 없음(읽는 곳 없음) |
| Code Editor | `SQLEditor.markOccurrences` | 효과 없음(읽는 곳 없음) |
| Code Editor | `SQLEditor.markOccurrences.forSelection` | 효과 없음(읽는 곳 없음) |
| Code Editor | `SQLEditor.problemMarkers.enabled` | 효과 없음(읽는 곳 없음) |
| Code Editor | `SQLEditor.smartWordIterator` | 효과 없음(읽는 곳 없음) |
| Code Completion | `SQLEditor.ContentAssistant.activate.hippie` | 효과 없음: 예전 자동 완성 엔진(`SQLCompletionAnalyzer`)만 읽음(2026-11-08 확인) |
| Code Completion | `SQLEditor.ContentAssistant.auto.activation.delay` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.auto.activation.enable` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.auto.keystrokes.activation` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.hide.duplicates` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.insert.case` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.insert.single.proposal` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.insert.space.after.proposal` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.matching.fuzzy` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.proposals.long.name` | **추가함**: Options > Code Completion(2026-11-08, 연결별 값) |
| Code Completion | `SQLEditor.ContentAssistant.proposals.short.name` | **추가함**: Options > Code Completion(2026-11-08, 연결별 값) |
| Code Completion | `SQLEditor.ContentAssistant.proposals.sort.alphabetically` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.qualified.column.names` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.replace.word` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.show.column.procedures` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.show.helpTopics` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.show.values` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `SQLEditor.ContentAssistant.use.global.search` | 효과 없음(SWT 키). 자동완성 일부는 Swing 자체 키(Options > General) |
| Code Completion | `sql.proposals.insert.table.alias` | **추가함**: Options > Code Completion(2026-11-08, 연결별 값) |
| SQL Dialects | `SQLEditor.script.bind.embedded.read` | 효과 없음(읽는 곳 없음. 페이지는 방언 키워드를 보이기만 했고 이 키도 주석 처리돼 쓰지 않았음, 2026-12-15 확인) |
| Scripts | `SQLEditor.script.bigFileLengthBoundary` | 효과 없음(읽는 곳 없음) |
| Scripts | `SQLEditor.script.bind.commentType` | 효과 없음(읽는 곳 없음) |
| Scripts | `SQLEditor.script.bind.embedded.read` | 효과 없음(읽는 곳 없음) |
| Scripts | `SQLEditor.script.bind.embedded.readConfirm` | 효과 없음(읽는 곳 없음) |
| Scripts | `SQLEditor.script.bind.embedded.write` | 효과 없음(읽는 곳 없음) |
| Scripts | `new.script.template` | 효과 없음(읽는 곳 없음) |
| Scripts | `new.script.template.enabled` | 효과 없음(읽는 곳 없음) |
| Scripts | `script.auto.connection.attach` | 효과 없음(읽는 곳 없음) |
| Scripts | `script.auto.connection.folders` | 효과 없음(읽는 곳 없음) |
| Scripts | `script.auto.folders` | 효과 없음(읽는 곳 없음) |
| Scripts | `script.delete.empty` | 효과 없음(읽는 곳 없음) |
| Scripts | `script.file.name.pattern` | 효과 없음(읽는 곳 없음) |
| Scripts | `script.title.pattern` | 효과 없음(읽는 곳 없음) |
| Formatting | `SQLEditor.format.activeQuery` | 효과 없음(읽는 곳 없음. 만들면 Format SQL의 선택·문서 전체 동작이 바뀜, 위 "서식기 세부 설정") |
| Formatting | `SQLEditor.format.boldKeywords` | 효과 없음(읽는 곳 없음. 굵게는 Editor Colors의 항목별 설정) |
| Formatting | `sql.format.formatter` | 이미 있음: Options > Editor > Formatting |
| Formatting | `sql.format.keywordCase` | 이미 있음: Options > Editor > Formatting |
| Formatting | `sql.format.lf.before.comma` | **추가함**: Options > Editor > Formatting(2026-12-15, 기본 스타일만) |
| Formatting | `sql.format.break.before.close.bracket` | **추가함**: Options > Editor > Formatting(2026-12-15, 기본 스타일만) |
| Formatting | `sql.format.insert.delimiters.in.empty_lines` | **추가함**: Options > Editor > Formatting(2026-12-15) |
| Formatting | `tabWidth`(Eclipse 텍스트 편집기) | **추가함**: Options > Editor > Formatting의 들여쓰기 크기(2026-12-15, Swing 키 `sqlEditor.format.indentSize`) |
| Formatting | `spacesForTabs`(Eclipse 텍스트 편집기) | **추가함**: Options > Editor > Formatting의 공백으로 들여쓰기(2026-12-15, Swing 키 `sqlEditor.format.indentTabs`) |
| Formatting | `sql.format.external.cmd` | 효과 없음(결정 D33: 외부 서식기는 두지 않음. Format SQL이 외부 서식기를 부르지 않음) |
| Formatting | `sql.format.external.file` | 효과 없음(위와 같음) |
| Formatting | `sql.format.external.timeout` | 효과 없음(위와 같음) |
| Formatting | `workbenchPath` | 효과 없음(SQL Workbench/J 서식기는 지워진 SWT 번들에만 등록) |
| SQL Processing | `SQLEditor.beepOnQueryEnd` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `SQLEditor.clearOutputBeforeExecute` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `SQLEditor.closeIncludedScriptAfterExecution` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `SQLEditor.maxEditorOnScriptExecute` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `SQLEditor.refreshDefaultsAfterExecute` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `SQLEditor.setSelectionToStatisticsTab` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `SQLEditor.showMetadataRefreshNotification` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `SQLEditor.showStatisticsForQueriesWithResults` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `script.bigScript.noFetch.confirm` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `script.commit.lines` | 두지 않음: 트랜잭션 안전 규칙(묻지 않고 커밋) |
| SQL Processing | `script.commit.type` | 두지 않음: 트랜잭션 안전 규칙(묻지 않고 커밋) |
| SQL Processing | `script.error.handling` | **추가함**: Options > Query Execution |
| SQL Processing | `script.fetch.resultset` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `script.sql.delimiter` | **추가함**: Options > Query Execution |
| SQL Processing | `script.sql.delimiter.blank` | **추가함**: Options > Query Execution |
| SQL Processing | `script.sql.ignoreNativeDelimiter` | **추가함**: Options > Query Execution |
| SQL Processing | `script.sql.query.remove.trailing.delimiter` | **추가함**: Options > Query Execution |
| SQL Processing | `sql.command.prefix` | **추가함**: Options > Query Execution |
| SQL Processing | `sql.parameter.anonymous.enabled` | **추가함**: Options > Query Execution |
| SQL Processing | `sql.parameter.ddl.enabled` | **추가함**: Options > Query Execution |
| SQL Processing | `sql.parameter.enabled` | **추가함**: Options > Query Execution |
| SQL Processing | `sql.parameter.mark` | **추가함**: Options > Query Execution |
| SQL Processing | `sql.parameter.prefix` | **추가함**: Options > Query Execution |
| SQL Processing | `sql.variables.enabled` | **추가함**: Options > Query Execution |
| SQL Processing | `statement.invalidate.before.execute` | 효과 없음(읽는 곳 없음) |
| SQL Processing | `statement.timeout` | **추가함**: Options > Query Execution의 문장 시간 제한, 연결별 값 있음(2026-12-15, 앱 변경 392) |
| macOS Mouse | `macos.tooltip.delay` | 효과 없음(읽는 곳 없음) |
| macOS Mouse | `macos.tooltip.delay.enabled` | 효과 없음(읽는 곳 없음) |
