# 모델 후속 수정 (2026-11-07)

2026-11-06 통합 중 모은 후속 과제(followups-2026-11-06) 가운데 모델 번들의 결함 다섯 가지를 고친 기록이다(#47, #48, #50, #60, #70).
형식 매핑·Copy Tables의 기본 키(#39, #51, #52, #53)는 [swing-data-transfer.md](swing-data-transfer.md) "남은 매핑과 기본 키 (2026-11-07 밤)",
작은 수의 표시(#53)는 [swing-result-viewer.md](swing-result-viewer.md) "아주 작은 수의 표시"에 있다.
2026-11-08의 작은 모델·안전·라이선스 수정 여섯 가지는 아래 "작은 모델·안전·라이선스 수정 (2026-11-08)", 그 뒤의 후속 과제 열 가지는 "후속 수정 3 (2026-11-08)",
속성 편집에서 드러난 DDL 결함 두 가지(후속 2026-11-07 저녁 #35)는 "모델 DDL 수정 (2026-11-08)"에 있다.
호출 문의 NULL OUT 값이 0으로 보이던 것(앱 변경 #237)은 "호출 문 OUT 매개변수의 NULL (2026-12-03)"에 있다.
MariaDB 시퀀스 값의 지연 읽기와 DDL 글의 DB 이름(앱 변경 #224·#225, `MySQLSequence`)은 [schema-compare.md](schema-compare.md) "MariaDB 시퀀스 (2026-12-05)"에 있다.
이름 찾기가 시퀀스·시노님·인덱스를 찾지 못하던 것(앱 변경 246)은 "이름 찾기의 시퀀스·시노님·인덱스 (2026-12-05)"에 있다.
앱 변경 229에서 코드로만 본 후보 세 가지(앱 변경 265)는 "코드에서 본 작은 결함 세 가지 (2026-12-06)"에 있다.
새 개체 이름 고르기가 취소를 보지 않던 것(앱 변경 278)은 "새 개체 이름 고르기의 취소 (2026-12-11)"에 있다.
빈 스키마의 목록 캐시가 읽은 결과를 기억하지 않던 것(앱 변경 323)은 "성공한 빈 읽기 (2026-12-12)"에 있다.
항목마다 증상, 근본 원인(파일:줄, 고치기 전 기준), 같은 원인의 다른 경우, 고친 방법을 적는다. 모두 DBeaver에서 온 코드라 SWT(DBeaver)에도 같은 결함이 있다.

## SQL Server 매개변수 종류 (#47)

- 증상: SQL Server 프로시저의 일반 매개변수가 `IN/OUT`, 스칼라 함수의 반환 값이 `OUT`으로 보임(Object Explorer 매개변수 노드, 속성의 Kind).
- 원인: `SQLServerProcedureParameter` 생성자(`:61-67`)가 `is_output`이 아니면 `is_readonly`로 IN과 INOUT을 나눴다. `sys.parameters.is_readonly`는
  테이블 반환 매개변수(`READONLY`)에만 1이라 일반 입력 매개변수는 모두 INOUT이 되었다. 반환 값은 `parameter_id` 0이고 `is_output` = 1이라 OUT이 되었다.
  시험 DB의 `sys.parameters`: `p_kinds.@a`(입력) `is_output 0, is_readonly 0`, `p_kinds.@b`(OUTPUT) `is_output 1`, `f_kinds`의 반환 값 `parameter_id 0, is_output 1`.
- 고친 것: `parameter_id` 0은 RETURN, 커서 참조는 RESULTSET(전과 같음), `is_output`은 OUT(전과 같음), 나머지는 IN.
- 같은 원인의 다른 경우: 종류를 쓰는 곳은 자동완성의 입력 매개변수(`isInput`), 호출 문장의 출력 매개변수 등록(`JDBCCallableStatementImpl`, `isOutput`),
  Object Explorer의 이름 없는 반환 값 표시(`ObjectExplorerPanel.isReturnValue`, 이제 종류로도 맞음)다. 입력 매개변수는 전에도 `isInput`이었고 이제 출력으로
  등록되지 않는다. OUTPUT 매개변수는 T-SQL에서 값을 받기도 하지만(입출력) 전처럼 OUT으로 두었다(이 항목 범위 밖).

## MariaDB 패키지 캐시 (#48)

- 증상: MariaDB(`sql_mode=ORACLE`)에서 밖에서 만든 패키지가 데이터베이스나 Packages 폴더를 새로 고쳐도 보이지 않음.
- 원인: `MySQLCatalog.refreshObject`(`:538-553`)가 테이블·인덱스·프로시저·트리거·이벤트·시퀀스 캐시는 비우면서 `packageCache`(`:72`)는 비우지 않았다.
  `getPackages`(`:371-375`)는 캐시가 차 있으면 다시 읽지 않는다. 같은 클래스의 다른 캐시는 모두 비운다.
- 고친 것: `refreshObject`가 `packageCache`도 비운다.

## PostgreSQL Block IO 대시보드 단위 (#50)

- 증상: Activity Monitor 개요의 PostgreSQL "Block IO" 차트가 값을 바이트(`… KB/s`)로 보임.
- 원인: 정의(`ext.postgresql` `plugin.xml` `postgresql.blockIO`)가 `value="bytes"`인데 질의는 `pg_stat_database`의 `blks_read`·`blks_hit`(블록 수)를 더한다.
  `calc="delta"`라 초당 변화량이 되므로 실제 단위는 블록/초다.
- 고친 것: `value="integer"`. 차트가 정수로 보이고 단위 꼬리표가 `/s`(블록/초)가 된다. 바이트로 바꾸려면 `block_size`를 곱해야 하는데, 이름("Block IO")과
  설명("IO operations per second")이 블록 수를 말하므로 단위를 정의에 맞췄다. 다른 `value="bytes"` 차트(MySQL 트래픽·InnoDB, SQL Server 파일 I/O)는
  실제로 바이트를 센다. 사용자 정의 대시보드만 설정 파일에 저장되므로(`DashboardRegistry.saveConfigFile`) 기존 작업 공간에도 바로 적용된다.
  자세한 것은 [swing-dashboard.md](swing-dashboard.md) "차트 정의".

## PostgreSQL 복사한 열의 정렬 규칙과 저장 방식 (#60)

- 증상: 기본이 아닌 정렬 규칙(`COLLATE "C"`)을 가진 `text` 열을 복사해 새 열을 만들고 형식을 `int4`로 바꾸면
  `ALTER TABLE … ADD name int4 STORAGE EXTENDED COLLATE "C"`가 되어 실패함("collations are not supported by type integer",
  "column data type integer can only have storage PLAIN" — PostgreSQL 17에서 두 문장을 따로 실행해 확인).
- 원인: 열은 형식과 따로 정렬 규칙(`PostgreAttribute.collationId`)과 저장 방식(`storage`)을 들고 있고, 복사(`PostgreAttribute` 복사 생성자 `:113`, `:120`)와
  형식 변경(`setFullTypeName`)에서 그대로 남는다. 열 정의를 만드는 `PostgreTableColumnManager.PostgreCollateModifier`(`:117-126`)와
  `PostgreStorageModifier`(`:79-84`)는 새 형식이 그 값을 받을 수 있는지 보지 않았다. PostgreSQL에서 정렬 규칙은 `pg_type.typcollation`이 0이 아닌 형식만,
  PLAIN이 아닌 저장 방식은 `typstorage`가 `p`가 아닌 형식만 받는다(`int4`·`bool`·`uuid`는 `p`, `typcollation` 0).
- 고친 것: `PostgreCollateModifier`는 열 형식에 기본 정렬 규칙이 있을 때만(`PostgreDataType.getCollationId` ≠ null), `PostgreStorageModifier`와
  서버가 열 정의의 `STORAGE`를 모를 때 쓰는 `ALTER COLUMN … SET STORAGE`(`addObjectCreateActions`)는 형식의 저장 방식이 PLAIN이 아닐 때만 붙인다
  (`acceptsStorage`). 값은 열에 남으므로 다시 문자형으로 돌리면 원래 정렬 규칙이 붙는다(SQL Server의 같은 수정과 같은 방식,
  [swing-followup-fixes.md](swing-followup-fixes.md) "SQL Server 열 정렬 규칙").
- 같은 원인의 다른 경우: 기존 열의 형식 변경(`ALTER COLUMN … TYPE`, `addObjectModifyActions`)은 저장 방식을 쓰지 않아 해당하지 않는다
  (PostgreSQL이 새 형식의 기본값으로 바꾼다). 정렬 규칙은 새 형식이 받을 때 함께 쓴다([schema-compare.md](schema-compare.md) "PostgreSQL과 SQLite의 열 정렬 규칙").

## MySQL/MariaDB 계획의 비용 (#70)

- 증상: 그래픽 계획에서 `nested_loop` 같은 중간 노드의 "하위 트리 비용"이 0, 뿌리의 비용 %가 100%라 노드 %의 합이 200%.
- 원인: `MySQLPlanNodeJSON.getNodeCost`(`:142-151`)는 자기 비용이 없는 노드의 비용을 자식 비용의 합으로 정하는데 `long`으로 더했다(`longValue()`).
  MariaDB 11의 `cost`는 1보다 작은 소수(0.0059, 0.0832)라 합이 0이 되었다. 계획 그림(`PlanDiagramBuilder.createGenericOp`)은 노드 자체 비용을
  "노드 비용 − 자식 비용"으로 계산하므로, 자식 비용이 0으로 줄어든 뿌리에 문장 비용 전체가 몰렸다.
- 고친 것: 자식 비용을 `double`로 더한다. 같은 계획(MariaDB 11.8, `t1 JOIN t2`)에서 고치기 전 `select` 100%·`nested_loop#1` 비용 0·`t1` 6.6%·`t2` 93.4%(합 200%),
  고친 뒤 `select` 0%·`nested_loop#1` 비용 0.0059·`t1` 6.6%·`t2` 93.4%(합 100%). 자기 비용이 없는 중간 노드의 %는 0이 맞다(비용은 테이블 노드에 있음).
- 같은 원인의 다른 경우: `OceanbasePlanNodeJSON.getNodeCost`가 같은 코드를 복사해 쓴다. OceanBase의 `COST`가 정수인지 확인하지 못했고 시험 DB도 없어 고치지 않았다(아래 "남긴 것").
  행 수(`getNodeRowCount`)는 정수라 `long` 합이 맞다.

## 작은 모델·안전·라이선스 수정 (2026-11-08)

후속 과제 followups-2026-11-07-evening의 #17, #4, #5, #3, #12와 followups-2026-11-06의 #49다(`chromite/small-fixes-2`). 고치기 전에 모두 코드로 다시 확인했다.
줄 번호는 고치기 전 기준이다.

### 변경을 하는 모델 확인의 기본 단추 (#17)

- 증상: 모델이 묻는 확인 네 가지가 예를 기본 단추로 두어, 습관처럼 친 Enter로 테이블을 만들거나 파일을 옮기거나 작업을 시작했다.
- 원인: 호출자가 경고 표시 없이 `DBPPlatformUI.confirmAction(title, message)`를 불렀다. Swing은 `isWarning = true`일 때만 아니요를 기본으로 한다
  (`SwingPlatformUI.confirmAction`, [swing-frontend.md](swing-frontend.md) "실행 확인의 기본 단추").
- 고친 것: 네 호출에 `isWarning = true`를 넘긴다. 단추 이름(예/아니요)과 문구는 그대로다.

| 확인 | 위치 | 하는 일 |
|---|---|---|
| Oracle PLAN_TABLE missing | `OracleDataSource.getPlanTableName`(`:805`) | 실행 계획 테이블 `CREATE` |
| Generate DDL automatically | `DatabaseTransferUtils.generateTargetTableDDL`(`:227`) | 구조 DDL이 실패한 뒤 자동 생성 SQL로 대상 만들기·바꾸기 |
| Copy resource(s) / Move resource(s) | `DBNPathBase.dropNodes`(`:279`) | 파일 복사·이동 |
| Confirmation required to launch … | `DBTaskUtils.confirmTask`(`:211`) | "데이터베이스가 손상될 수 있다"는 작업(복원 등) 실행 |

- 같은 원인의 다른 경우: Swing 밖에서 `confirmAction`을 경고 없이 부르는 곳은 이제 세 곳이다(`plugins/` 검색). Vertica 비밀번호 바꾸기 권유(`VerticaDataSource`, 바꾸는 대화상자를 열 뿐),
  새 비밀번호를 연결 설정에 저장(`DBAuthUtils`), AI 메타데이터 전송 동의(`SQLCommandAI`)로, 데이터베이스나 파일을 바꾸지 않아 그대로 둔다
  ([swing-frontend.md](swing-frontend.md) "바꾸지 않은 것과 이유"). 나머지 모델 호출(SSH 호스트 키, Mimer 파일 이름 바꾸기, 확인 필요 연결 유형의 쿼리 등)은 이미 `isWarning`을 넘긴다.
  `DBNPathBase.dropNodes`는 `plugins/` 안에서 부르는 곳이 없다(모델 경로만 고침).

### Oracle DBMS_OUTPUT 끄기·켜기를 열린 세션에도 (#4)

- 증상: Options > Oracle에서 DBMS_OUTPUT을 끄면 쿼리 창은 읽기를 멈추지만 서버는 그 세션에서 계속 모았다(100만 바이트가 차면 `PUT_LINE`이 `ORU-10027`).
  켜면 다시 연결할 때까지 아무것도 나오지 않았다. 도구 설명이 "다시 연결한 뒤부터"라고 안내했다.
- 원인: 서버의 `DBMS_OUTPUT.ENABLE`/`DISABLE`은 세션마다 있는데, `OracleDataSource.initializeContextState`(`:339`)가 세션을 열 때만 설정에 맞췄다.
- 고친 것: 실행 문맥(`OracleExecutionContext`)이 마지막으로 보낸 상태를 기억하고, 새 기본 메서드 `DBCServerOutputReader.syncServerOutput`을 Oracle 읽기 도구가 구현한다
  (설정과 다르면 그 세션에 `ENABLE`/`DISABLE`). 쿼리 창은 문장을 실행하기 전에(`SQLQueryListener.onStartQuery`, 엔진 Job 스레드) 이것을 부른다.
  Options의 OK에서 바로 모든 세션에 보내지 않은 이유와 트랜잭션 영향(없음)은 [swing-server-output.md](swing-server-output.md) "설계 결정과 이유"에 있다.
  도구 설명을 "바꾸면 열린 쿼리 창에도 다음 문장부터 적용"으로 고쳤다(영어·한국어).
- 같은 원인의 다른 경우: YashanDB는 `OracleDataSource`를 상속해 함께 고쳐진다. Altibase(콜백 등록)·CUBRID(`dbms_output.enable`)도 세션을 열 때만 설정을 반영하지만,
  Swing에 그 설정을 바꾸는 화면이 없어 실행 중에 바뀌지 않는다. 화면이 생기면 같은 메서드를 구현한다.
  (2026-11-08 화면이 생겼고 같은 날 두 읽기 도구가 `syncServerOutput`을 구현했다, evening #19, [swing-server-output.md](swing-server-output.md).)

### 슬래시를 쓴 Windows 경로 (#5)

- 증상: 내보내기 폴더 `D:/x`(예: `@export`의 `outputFolder`, 마법사에 직접 입력)가 "File system schema 'D' not recognized"로 실패했다. `D:\x`는 됐다.
- 원인: `DBFFileSystemManager.URI_SCHEME_PREFIX`(`:42`, `[a-z\d]+:/.+`)가 한 글자 `D`를 URI 스킴으로 보아 `getPathFromURI`로 보냈고, `D` 파일 시스템 제공자가 없어 실패했다.
  같은 모델의 `IOUtils.isLocalFile`은 `:/`가 둘째 글자에 있으면(드라이브 문자) 로컬 경로로 본다.
- 고친 것: 스킴을 두 글자 이상으로 바꿨다(`[a-z\d]{2,}:/.+`). 실제 스킴(`file`, `s3`, `gs`, `azure` 등)은 모두 두 글자 이상이다.
- 같은 원인의 다른 경우: 진행 모니터를 받는 `DBFUtils.resolvePathFromString`(프로젝트가 있으면 `getPathFromString`)을 부르는 14곳이 함께 고쳐진다
  (데이터 전송 출력 폴더·LOB 폴더·입력 파일·완료 뒤 폴더 열기, SQL 스크립트 작업, MySQL·PostgreSQL·Oracle 백업·복원·스크립트 작업).
  `DBFUtils.resolvePathFromString(DBRRunnableContext, …)`(스트림 가져오기 상태 복원)와 `DBFUtils.getPathFromURI`는 이미 `isLocalFile`로 걸러 영향이 없었다.

### 연결 유형 이름의 언어 (#3)

- 증상: 연결 유형을 저장하면 기본 유형(Development, Test, Production)의 이름과 설명이 그때의 화면 언어로 `connection-types.xml`에 저장됐다.
  영어 화면에서 저장한 뒤 한국어 화면에서 "Development"로 보였다(반대도 같음).
- 원인: `DataSourceProviderRegistry.saveConnectionTypes`(`:784`, `:787`)가 `getName()`·`getDescription()`(번역된 문구)을 그대로 쓰고, `ConnectionTypeParser`(`:958`, `:961`)가 읽은 값을 그대로 썼다.
- 고친 것: `DBPConnectionType.toStoredText`/`fromStoredText`. 기본 유형의 문구가 모델이 가진 어느 언어의 기본 문구와 같으면 영어 기본 문구로 저장하고,
  읽을 때 어느 언어의 기본 문구든 지금 화면 언어 문구로 바꾼다. 사용자가 입력한 이름은 그대로 저장하고 그대로 읽는다.
  번역은 모델 번들(과 언어 조각)의 `ModelResources*.properties`를 한 번 읽어 비교한다(`Bundle.findEntries`, UTF-8). 그래서 `ModelMessages.BUNDLE_NAME`을 public으로 바꿨다.
  - 이름 속성을 빼지 않고 영어로 쓰는 이유: 이 변경 전 빌드로 되돌려도 이름이 비지 않는다(영어로 보임).
  - 한계: 사용자가 기본 문구와 똑같은 이름(예: 한국어 "개발")을 입력하면 기본 이름으로 취급되어 다른 언어 화면에서는 번역된다.
- 같은 원인의 다른 경우: `data-sources.json`의 `connection-types` 사본에도 번역된 이름이 들어가지만, 읽을 때 이미 있는 유형(기본 유형은 늘 있음)은 건너뛰어(`DataSourceSerializerModern`) 화면에 쓰이지 않는다. 바꾸지 않았다.

### 드라이버 라이선스 표기 (#12)

- MySQL 5 (Legacy)는 `lgpl-2.0.txt`, StarRocks는 GNU 사이트의 GPLv2(URL)였다. 새 파일 `gpl-2.0-mysql-foss-exception.txt`와 `gpl-2.0-universal-foss-exception.txt`로 바꿨다.
  근거와 파일 내용은 [driver-licenses.md](driver-licenses.md) "plugin.xml의 라이선스 표기와 실제가 다른 항목".

### LICENSE.md의 JFreeChart (#49)

- `LICENSE.md`의 제3자 목록이 "JFreeChart - Apache 2.0"이었다. JFreeChart는 LGPL 2.1이고, 지금 제품에 없다(빌드 설정·`MANIFEST.MF`·feature에 없음, Swing 대시보드는 Java2D 차트).
  줄을 지웠다. 다시 넣으면 LGPL 2.1로 적는다([swing-dashboard.md](swing-dashboard.md) "차트 라이브러리").

### 확인 (2026-11-08)

`mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS, `tools/rename/gate.py` ALL GATES PASSED.
빌드 결과물을 시험 작업 공간 사본과 별도 데이터 폴더(`CHROMITE_DATA`)로 한 번 실행하고, 같은 프로세스 안에 붙인 시험 드라이버로 화면을 조작했다(OS 입력 없음).
작업 공간·데이터 폴더는 확인 뒤 지웠다.

| 항목 | 확인 | 결과 |
|---|---|---|
| #4 | Oracle 쿼리 창(자동 커밋)에서 `PUT_LINE('probe')` 뒤 `GET_LINE`의 상태를 오류 문구로 보이는 블록을 실행. 켬 → Options에서 끔 → 같은 창에서 실행 → 다시 켬 → 실행(다시 연결하지 않음) | 켬 `server_status=0`, 끈 뒤 `server_status=1`(서버에서 꺼짐), 다시 켠 뒤 `server_status=0`이고 `visible line`이 Messages에 나옴 |
| #17 | Options > Oracle의 실행 계획 테이블을 없는 이름(`CHR_SF2_NO_PLAN`)으로 두고 예상 실행 계획 | "Oracle PLAN_TABLE missing" 단추 예(Y)/아니오(N), 기본·포커스 아니오. Enter로 닫힘, `all_tables`에 테이블 없음 |
| #5 | Oracle 쿼리 창에서 `@export {"type":"csv","consumer":{"outputFolder":"…/export",…}}` + `SELECT … FROM dual`, 마법사 마침 | "성공: 개체 1개 중 1개를 전송했습니다", 파일 `fwd_slash.csv`(2행) 생성 |
| #3 | 옛 형식 파일(영어 기본 이름 + 사용자 이름 "My QA")을 한국어 화면에서 열기 → 유형을 바꿔 저장 | 목록 개발 / My QA / 운영(설명도 한국어). 저장된 파일은 `Development`, `My QA`, `Production`과 영어 설명 |
| #3 | 한국어로 저장된 옛 파일(`개발`, `일반 개발 데이터베이스`)과 사용자 이름 `Производство`(러시아어 번역 아님)를 영어 화면(`-nl en`)에서 열기 | Development / My QA / Производство, 설명 Regular development database 등 |
| #12 | 빌드 결과물의 설치 폴더 `licenses/external/` | `gpl-2.0-mysql-foss-exception.txt`(19,108 bytes)가 있고 `gpl-2.0-universal-foss-exception.txt`(22,864 bytes) 앞 안내에 StarRocks 문단이 있음. 드라이버 설정의 License 탭은 열어 보지 않았다 |
| #49 | `LICENSE.md` 텍스트만 바뀜 | |

- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 모델 확인 네 가지(Enter가 이제 아니요), Oracle·YashanDB 쿼리 창의 문장 실행(문장 전에 상태 확인, 바뀐 경우만 SQL 한 번),
  `getPathFromString`을 쓰는 모든 파일 경로(한 글자 스킴은 이제 로컬 경로), 연결 유형 저장·읽기, MySQL 5 (Legacy)·StarRocks 드라이버의 License 탭.

## 후속 수정 3 (2026-11-08)

후속 과제 followups-2026-11-07-evening의 #18, #19, #20, #23, #24, #27(2·3부), #28, #30, #31, #33이다(`chromite/followups-3`). 고치기 전에 모두 코드로 다시 확인했다.
줄 번호는 고치기 전 기준이다. 다른 문서에 적은 항목: #18·#20 [driver-licenses.md](driver-licenses.md), #19 [swing-server-output.md](swing-server-output.md),
#23 [swing-grid-column-filters.md](swing-grid-column-filters.md), #27 [ai-agent.md](ai-agent.md), #28 [swing-sql-terminal.md](swing-sql-terminal.md).

### Oracle 계획 노드의 부모 번호 (#24)

- 증상: `OraclePlanNode.getParentId`가 늘 0이었다. 계획을 저장 형식(JSON, `OracleQueryPlanner.serialize`)으로 쓰면 모든 노드의 `parent_id`가 0이었다.
- 원인: 필드 `parentId`(`:90`)에 값을 넣는 곳이 없었다. 두 생성자 모두 `PARENT_ID`로 부모 노드만 찾았다(`:233-240`, `:281-287`).
- 같은 원인의 다른 경우: 저장한 계획을 읽을 때(`OracleQueryPlanner.deserialize`) 노드 생성자가 `parent_id`(늘 0)로 부모를 찾아 스스로 그 자식으로 붙었고,
  읽는 쪽(`ExecutionPlanDeserializer.loadNode`)도 저장한 트리대로 자식으로 붙였다. 그래서 뿌리 밑에 모든 노드가 한 번 더 들어갔다. Altibase(`AltibasePlanNode`의
  JSON 생성자 `:87-104`)도 같은 구조라 자식이 두 번 들어갔다(Altibase는 `parent_id`를 올바르게 썼으므로 같은 부모에 두 번). 다른 DB(MySQL, PostgreSQL,
  Exasol, OceanBase, Ocient)의 노드는 읽는 쪽이 넘긴 부모만 쓰고 스스로 붙지 않는다.
- 고친 것: 결과 집합 생성자가 `PARENT_ID`를 `parentId`에 담는다. 저장한 계획의 노드(Oracle·Altibase)는 읽는 쪽이 넘긴 부모를 쓰고 스스로 붙지 않으며 `parent_id`는 값으로만
  담는다. 저장한 트리는 보이는 계획(적응 계획의 쓰지 않는 행을 뺀 것, [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "Oracle 적응 계획")이라 그대로 읽으면 같은 모양이다. 쓰지 않게 된 `IntKeyMap` 노드 목록을 지웠다.
- 지금 Swing에는 계획을 저장하거나 불러오는 화면이 없다(`serialize`·`deserialize`를 부르는 곳이 `ui.swing`에 없음). 그래서 앱 안의 시험 코드로 모델 API를 불렀다:
  Oracle 23ai에서 `t1 JOIN v1 … ORDER BY` 예상 계획(노드 5개) → `serialize` → `deserialize`. 앞뒤 트리가 같다(id 0 뿌리, 1 SORT의 부모 0, 2 HASH JOIN의 부모 1,
  3·4 TABLE ACCESS의 부모 2, 자식 수 1·1·2·0·0, 겹친 자식 없음). `getParentId`는 0·0·1·2·2. Altibase는 코드 경로만 확인했다.

### Oracle 형식 컴파일의 개체 종류, SQL Server 루틴 매개변수의 길이와 정밀도 (#31)

- Oracle: `OracleDataType.getCompileActions`(`:292`)가 `ALTER TYPE … COMPILE` 동작의 개체 종류를 `OracleObjectType.VIEW`로 적었다. `TYPE`으로 고쳤다.
  지금 Swing의 Compile 명령은 오류를 이 값이 아니라 `OracleCompileErrors.getErrorTypes`(형식은 TYPE·TYPE BODY)로 읽어 화면은 달라지지 않는다.
  같은 클래스를 쓰는 다른 `getCompileActions`(뷰, 구체화된 뷰, 패키지, 프로시저, 트리거, Java 클래스)는 모두 자기 종류다.
- SQL Server 길이: `SQLServerProcedureParameter`(`:76`)가 `sys.parameters.max_length`(바이트)를 그대로 길이로 썼다. `nvarchar(50)`이 `nvarchar(100)`,
  `nchar(10)`이 `nchar(20)`으로 보였고, 실행 대화상자가 만드는 OUTPUT 변수 선언(`DECLARE @label nchar(20)`, `ProcedureCallScript.typeOf`)도 그 길이였다.
  테이블 열(`SQLServerTableColumn.loadInfo`)이 쓰는 `SQLServerUtils.getDisplayMaxLength`(nchar·nvarchar는 2로 나눔)를 매개변수에도 쓴다. `-1`(MAX)은 그대로다.
- SQL Server 정밀도: `decimal(5,2)`가 `decimal(38,38)`로 보이던 곳은 매개변수 자신이 아니라 데이터 형식(`getParameterType()`, 형식의 기본 정밀도)의 이름을
  쓰던 곳이다. 실행·디버거 대화상자의 인수 표는 B5에서 이미 고쳤고(`RoutineArgumentTable`), 남은 곳은 편집기의 루틴 설명(마우스 올림, `SqlObjectNavigation`)이었다.
  인수 표와 같이 매개변수 자신(`DBSTypedObject`)의 형식을 쓴다. 디버거의 루틴 식별 키(`DebugCommands`, 화면에 보이지 않는 오버로드 구분)는 그대로 두었다.
- 확인(SQL Server 2022, `chr_followups_3.dbo.fu3_proc(@title nvarchar(50), @amount decimal(5,2), @code varchar(20), @label nchar(10) OUTPUT)`):
  `sys.parameters`는 100·5,2·20·20. 한국어 화면의 Execute Procedure 인수 표가 `nvarchar(50)`, `decimal(5,2)`, `varchar(20)`, `nchar(10)`, "쿼리 창에서 열기"의
  스크립트가 `DECLARE @label nchar(10) = NULL;`. 마우스 올림 설명과 Oracle 형식 컴파일은 코드 경로만 확인했다.

### SQL 로그 파일 핸들, Options의 저장 실패 (#33)

- `QMLogFileWriter`: 설정 저장소의 `qm.` 키가 바뀔 때마다(`preferenceChange`, Options > Logs의 OK 한 번에 키 여러 개) `initLogFile`이 새 `FileWriter`를 열고
  이전 것을 닫지 않았다(`:91-95`, 닫는 것은 기록을 끌 때뿐). 열 때마다 이전 핸들을 먼저 닫고(`closeLogFile`), `dispose`(앱 종료)에서도 닫는다.
  확인: 코드 경로. 앱에서 Options > Logs로 기록을 켜고 키 두세 개를 바꾼 뒤 실행한 문장이 파일에 한 번 쓰였다. 열린 핸들 수는 이 PC에서 셀 도구가 없어 세지 못했다
  (Java의 `FileWriter`는 열려 있어도 Windows에서 파일을 지울 수 있어 지우기로는 확인할 수 없었다).
- `OptionsDialog`: OK가 페이지를 차례로 저장하다 한 페이지가 예외를 던지면 그 뒤 페이지가 말없이 저장되지 않았다. 이제 저장 단계마다 예외를 잡아 기록하고 나머지를
  저장한 뒤, 실패한 페이지를 "페이지: 오류" 줄로 한 번에 알린다(`options_save_failed`, 영어·한국어). 저장 순서는 그대로다(테마가 마지막).
  자세한 것은 [swing-options.md](swing-options.md). 확인: 정상 저장(Altibase, 로그 페이지)은 앱에서, 실패 경로는 코드로만 확인했다(예외를 일으킬 방법이 없음).

### Oracle View DDL의 ORA-38802 (#30, 2026-11-22 고침)

- 보고: B5 작업이 23ai 컨테이너에서 테이블 `T1`의 View DDL·Script as CREATE가 메타데이터 세션에서 ORA-38802("edition does not exist")로 실패해
  일반 DDL로 대신하는 것을 보았다([swing-routines.md](swing-routines.md) "범위 밖").
- 코드: Chromite의 Oracle 코드에 에디션을 정하는 곳이 없다. `DBMS_METADATA`에 넘기는 값은 `SET_TRANSFORM_PARAM` 일곱 개와 `GET_DDL(type, name, schema)`뿐이고
  (`OracleUtils.getDDL` `:98-118`), 세션 설정은 NLS 값과 메타데이터 세션의 옵티마이저 값(`OracleDataSource.initializeContextState` `:365-421`)뿐이며,
  연결 속성은 `v$session.program`(과 OS 인증의 `v$session.osuser`)뿐이다(`EDITION` 검색 결과는 SQL 방언의 `EDITIONABLE` 키워드뿐).
- 재현 시도(모두 성공, 오류 없음): 앱(이 브랜치 빌드)의 View DDL·형식 바꾸기(전체·간단·저장소)를 `system`과 권한이 적은 새 사용자 `CHR_FU3`로, 한국어·영어 화면에서.
  sqlplus와 JDBC(ojdbc11 23.2, 한국어·영어 로캘)에서 메타데이터 세션과 같은 `ALTER SESSION`(옵티마이저 값 4개, `NLS_LANGUAGE=KOREAN`, 언어 정렬)과
  변환 값을 준 `GET_DDL`, `CURRENT_SCHEMA` 바꾸기, 세션이 열린 동안 `USE ON EDITION ORA$BASE`를 빼앗기.
- 관찰: 이 컨테이너의 `ORA$BASE`에 대한 `USE` 권한이 `PUBLIC`이 아니라 `SYSTEM`에게만 있다(`dba_tab_privs`, 기본은 PUBLIC). 공용 컨테이너라 다른 작업의 권한 시험이
  에디션 권한을 바꾼 흔적으로 보인다. ORA-38802는 "에디션이 없거나 권한이 없음"이라 B5 당시 그 권한 상태가 원인이었을 수 있으나 확인하지 못했다.
- 결론: 근본 원인을 찾지 못했고 재현되지 않아 코드를 바꾸지 않았다. 다시 나면 그 세션에서 `SYS_CONTEXT('USERENV','CURRENT_EDITION_NAME')`과
  `dba_tab_privs`(`ORA$BASE`)를 함께 기록한다.
- 2026-11-22 원인 확인(앱 변경 #159, 고치지 않음): 시험 VM의 26ai Free 23.26에서 메타데이터 세션의 10.2 옵티마이저 기능 값(앱은 `'10.2.0.5'`,
  JDBC 확인은 `'10.2.0.1'`)만으로 `GET_DDL`이 ORA-38802가 된다(같은 세션에서 `'23.1.0'`으로 되돌리면 됨, 숨은 옵티마이저 값 셋은 상관없음). 에디션 권한이 아니다.
  자세한 것은 [swing-routines.md](swing-routines.md) "DDL 권한과 취소".
- 2026-11-22 고침(앱 변경 #162). 아래는 시험 VM의 두 Oracle(1521 AL32UTF8, 1522 KO16MSWIN949, 둘 다 26ai Free 23.26.3.0.0,
  서버 기본 `OPTIMIZER_FEATURES_ENABLE`=`23.1.0`)에서 새 세션마다 설정 하나를 주고 `DBMS_METADATA`를 부른 결과다(두 서버 결과가 같다,
  SYSTEM과 소유자 계정).

  | 세션 설정 | `GET_DDL` TABLE(PK·UK·CHECK·FK·인덱스가 있는 테이블)·INDEX·MATERIALIZED_VIEW, `GET_DEPENDENT_DDL` INDEX·CONSTRAINT, 앱의 인덱스 DDL 질의 | 나머지 호출 |
  |---|---|---|
  | 없음, 숨은 값(`_optimizer_push_pred_cost_based`, `_optimizer_squ_bottomup`, `_optimizer_cost_based_transformation`) 하나씩·셋 | 됨 | 됨 |
  | `OPTIMIZER_FEATURES_ENABLE` 10.2.0.1·10.2.0.4·10.2.0.5·11.1.0.6·11.1.0.7·11.2.0.1·11.2.0.2 | ORA-38802 | 됨 |
  | `OPTIMIZER_FEATURES_ENABLE` 11.2.0.3·11.2.0.4·12.1.0.2·12.2.0.1·18.1.0·19.1.0·21.1.0·23.1.0·23.1.0.1 | 됨 | 됨 |
  | 앱의 예전 기본(숨은 값 셋 + 10.2.0.5) | ORA-38802 | 됨 |
  | 예전 기본 뒤 같은 세션에서 23.1.0 / 11.2.0.1로 바꿈 | 됨 / ORA-38802 | 됨 |

  "나머지 호출": 인덱스 없는 파티션 테이블의 TABLE, VIEW, SEQUENCE, TRIGGER, PACKAGE, PACKAGE_BODY, PROCEDURE, FUNCTION, TABLESPACE, USER,
  `GET_DEPENDENT_DDL` REF_CONSTRAINT·TRIGGER·OBJECT_GRANT·COMMENT, `GET_GRANTED_DDL` 세 종류, `SET_TRANSFORM_PARAM`(ROLE_GRANT는 부여가 없어
  어느 설정에서나 ORA-31608). 오류 스택은 `DBMS_METADATA` → `DBMS_EDITIONS_UTILITIES`의 ORA-01403(데이터 없음)이 ORA-38802로 바뀐 것이다.
  실패는 세션의 지금 값만 따른다(같은 세션에서 값을 바꾸면 바로 되고 되돌리면 다시 실패). 권한이 적은 계정(`CHR_GDL_LOW`, 테이블 SELECT만)은 어느 설정에서나
  ORA-31603이라 차이가 없다. 2026-11-08에 재현되지 않은 것은 시험 테이블에 인덱스·제약이 없었기 때문으로 보인다(그때 객체 모양은 기록이 없어 확인 못 함).
- Oracle 문서: `OPTIMIZER_FEATURES_ENABLE` 참조 페이지(19c, 23ai)는 8.0.0부터 모든 값을 허용 값으로 적고 최솟값·에디션·`DBMS_METADATA`에 대한 말이 없다.
  ORA-38802 설명은 "에디션이 없거나 권한이 없음"뿐이다. 이 현상을 다룬 Oracle 지원 문서나 공개 보고는 찾지 못했다. 21c 이하 서버는 이 VM에 없어 확인하지 못했다.
- 설정이 얻는 것(1521, SYSTEM, 트리의 사전 질의를 서버 안 PL/SQL 커서로 끝까지 읽은 시간, 두 번째 회 ms. 첫 회는 구문 분석 포함이라 비슷하거나 더 큼):

  | 스키마(행 수) | 질의 | 설정 없음 | 숨은 값 셋만 | 10.2.0.5만 | 예전 기본(셋+10.2.0.5) | 셋+11.2.0.4 |
  |---|---|---|---|---|---|---|
  | SYS(141,035열) | 열 `ALL_TAB_COLS` | 22,626 | 21,250 | 15,511 | 15,130 | 15,405 |
  | SYS(5,468행) | 인덱스(`IndexCache`) | 646 | 167,441 | 263 | 314 | 386 |
  | SYS(10,293행) | 테이블(`TableCache`) | 1,907 | 947 | 544 | 577 | 635 |
  | MDSYS(234행) | 인덱스 | 573 | 481 | 21 | 23 | 22 |
  | MDSYS(253행) | 테이블 | 1,411 | 416 | 137 | 137 | 163 |

  제약(`ConstraintCache`)과 외래 키 질의는 어느 설정에서나 0.4초 아래였다. 이 DB는 작아(사용자 스키마 몇 개) 큰 운영 DB의 차이는 확인하지 못했다.
  23ai에서도 오래된 옵티마이저 값이 열·테이블 질의를 빠르게 하고, 숨은 값 셋만 두면 인덱스 질의가 SYS에서 2분 47초로 느려진다(값을 빼면 안 되는 이유).
- 고친 것: 연결 설정에 버전이 없을 때 23ai 이상 서버의 기본 옵티마이저 버전을 10.2.0.5 대신 **11.2.0.4**로 한다(`OracleDataSource.initializeContextState`,
  `OracleConstants.OPTIMIZER_VERSION_DEFAULT_23`). 서버 버전은 연결할 때 모델이 이미 읽은 값이라 문장이 늘지 않는다. 11.2.0.4는 서버의 DDL 함수가 되는
  값 가운데 11.2의 마지막 값이고(되는 가장 낮은 값 11.2.0.3보다 한 단계 여유), 위 표처럼 사전 질의 시간이 10.2.0.5와 같다.
  21c 이하는 그대로 10.2.0.5다(업스트림이 오래 써 온 기본값이고 그 버전에서 실패한다는 근거가 없다). 연결 설정에 사용자가 넣은 버전과 "메타데이터 쿼리 최적화 사용"
  끄기는 그대로 따른다(23ai에서 11.2.0.2 이하를 넣으면 서버 DDL은 여전히 실패하고 테이블은 머리 주석이 달린 대체 DDL이 된다. 설정 설명에 적었다).
- 고르지 않은 방법: (1) 23ai 이상에서 값을 아예 넣지 않기 — 위 표처럼 인덱스 질의가 SYS에서 0.3초→2분 47초가 된다. (2) `DBMS_METADATA`를 부르는 동안만 서버
  기본값으로 바꿨다 되돌리기 — 보통 계정은 서버 기본값을 읽을 수 없고(`V$PARAMETER`·`V$SES_OPTIMIZER_ENV` ORA-00942, `DBMS_UTILITY.GET_PARAMETER_VALUE`
  ORA-01031), `ALTER SESSION SET OPTIMIZER_FEATURES_ENABLE=DEFAULT`는 ORA-00096이라 되돌릴 값을 알 수 없다. 요청마다 문장 두 개가 늘고 실패·취소 사이에
  세션이 바뀐 채 남을 수 있다. (3) ORA-38802면 바꿔서 다시 부르기 — 의존 DDL 호출(`GET_DEPENDENT_DDL`, 인덱스 질의)은 오류를 삼키므로 실패를 놓쳐
  인덱스·제약이 말없이 빠진 DDL이 나올 수 있다. 새 설정 칸은 만들지 않았다(기존 "메타데이터 최적화 버전"으로 고를 수 있음).
- `DBMS_METADATA`를 부르는 곳(모두 메타데이터 세션): `OracleUtils.getDDL`(테이블·뷰·구체화된 뷰: `SET_TRANSFORM_PARAM`, `GET_DDL`, `GET_DEPENDENT_DDL`,
  인덱스 질의), `OracleTableIndex.getObjectDefinitionText`, `OracleTablespace.getObjectDefinitionText`, `OracleUser.getObjectDefinitionText`(`GET_DDL USER`,
  `GET_GRANTED_DDL`). 세션 값을 고쳤으므로 모두 한 번에 고쳐진다. 연결 설정이 단일 연결이면 메타데이터 세션이 주 세션이라 쿼리 창도 같은 값을 쓴다(전과 같음).
- 앱 확인(빌드한 앱, 스크래치 작업 공간, 한국어 150 %, 두 서버, 소유자·SYSTEM·권한이 적은 계정 × 테이블·파티션 테이블·인덱스·뷰·구체화된 뷰·시퀀스·트리거·
  패키지·프로시저·함수 × DDL 보기·스크립팅 ▸ CREATE 대상·SQL 생성 ▸ DDL, SYSTEM의 테이블스페이스·사용자):
  - 인덱스·제약이 있는 테이블: 고치기 전 대체 DDL(머리 주석 `-- DBMS_METADATA: ORA-38802…`, "DDL generated by Chromite"), 고친 뒤 서버 DDL(USING INDEX·
    TABLESPACE·트리거·인덱스·권한 부여·주석 포함, 머리 주석 없음). 인덱스: 고치기 전 ORA-38802 오류 창, 고친 뒤 서버 DDL. 구체화된 뷰: 고치기 전 DDL 자리에
    ORA-38802 오류 주석, 고친 뒤 `CREATE MATERIALIZED VIEW`. 나머지(인덱스 없는 파티션 테이블, 뷰, 시퀀스, 트리거, 패키지, 프로시저, 함수, 테이블스페이스, 사용자)는
    고치기 전과 바이트가 같다. 권한이 적은 계정은 고치기 전과 같다(테이블은 ORA-31603 머리 주석의 대체 DDL, 인덱스는 권한 오류 창).
  - DDL 형식: 전체 DDL은 STORAGE 절과 권한 부여, 저장소 정보 제외는 STORAGE 절·권한 부여 없음(테이블스페이스·세그먼트 속성은 있음), 간단히는 세그먼트 속성·
    테이블스페이스·주석 없음(세그먼트가 있는 시험 테이블 `TS`와 `T`). 고치기 전에는 세 형식이 같은 대체 DDL이었다.
  - 세션 값(SYSTEM 연결의 메타데이터 세션, `V$SES_OPTIMIZER_ENV`): 고친 뒤 숨은 값 셋과 `optimizer_features_enable`=11.2.0.4. DDL 요청, 실패한 요청(지운 인덱스,
    ORA-31603), 취소한 요청(2,048 파티션 테이블의 DDL 보기를 1초에 취소, 0.8초 뒤 창이 닫힘) 뒤에도 같다. 연결 설정에 10.2.0.5를 넣은 연결은 10.2.0.5 그대로
    (테이블은 대체 DDL, 인덱스는 오류 창: 고치기 전과 같음), 최적화를 끈 연결은 값 없음(23.1.0)이고 고치기 전에도 서버 DDL이었다.
  - 연결 새로 고침, 연결 끊고 다시 연결한 뒤에도 테이블·인덱스 DDL이 서버 DDL이다.
  - 트리: SYSTEM 연결에서 보이는 스키마 다섯(GSMADMIN_INTERNAL, DVSYS, LBACSYS, AUDSYS, CHR_GDL_OWN)을 세 단계까지 펼친 시간과 Query Manager의 메타데이터
    문장 수가 고치기 전과 같다(각각 9.1/8.4초·48, 7.3/7.2초·69, 7.7/7.8초·40, 5.2/5.1초·19, 5.6/5.6초·21개; 시간은 터널 왕복이 대부분). 시스템 스키마(SYS, MDSYS)는
    트리에 보이지 않아 위 서버 안 시간으로 대신했다.

### 확인 (2026-11-08, 후속 수정 3)

`mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS, `tools/rename/gate.py` ALL GATES PASSED.
빌드 결과물을 작업 공간 사본과 별도 데이터 폴더(`CHROMITE_DATA`)로 한 번 실행(한국어, 다시 `-nl en`)하고, 같은 프로세스 안에 붙인 시험 드라이버로 조작했다(OS 입력 없음).
Docker 시험 DB(SQL Server 2022 `chr_followups_3`, Oracle 23ai 사용자 `CHR_FU3`, Altibase 7.3)에 이 작업이 만든 개체만 썼다. 항목별 결과는 위 절과 각 문서에 있다.

| 항목 | 확인 |
|---|---|
| #18 | 배포 jar `com.jcraft.jsch_2.28.7.jar`의 `Bundle-License`·내장 POM: Revised BSD(JSch, JZlib), ISC(jBCrypt), 함께 든 junixsocket 2.10.1은 부모 POM이 Apache 2.0. `LICENSE.md` 글만 바뀜 |
| #20 | `ext.generic` MySQL (Old)에 License 항목(코드). 이 드라이버는 내장하지 않는다 |
| #19 | Altibase 앱 확인(한국어·영어), CUBRID 코드 경로 |
| #23 | SQL Server 앱 확인(한국어·영어) |
| #24 | Oracle 앱 안 모델 호출(저장·읽기 왕복), Altibase 코드 경로 |
| #27 2·3부 | 코드 경로만(MCP 클라이언트로 부르지 않음). 문구는 영어·한국어 파일에서 확인 |
| #28 | SQL Server Query Library 실행(한국어·영어) |
| #30 | 재현 안 됨(위) |
| #31 | SQL Server 실행 대화상자(한국어). 루틴 마우스 올림 설명, Oracle 형식 컴파일은 코드 경로 |
| #33 | 정상 저장은 앱, 실패 경로와 핸들 수는 코드 |

- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드의 필터·서버 정렬·다음 페이지·Export Data(감싸는 쿼리의 열 목록), Oracle·Altibase
  계획 저장 형식, SQL Server 루틴 매개변수를 쓰는 곳(자동완성, 실행·디버그 대화상자, 호출문), SQL 터미널, Query History 미리 보기, Tools > Options OK, SQL 로그 파일,
  Chromite Agent 확인 대화상자, Altibase·CUBRID 쿼리 창.

## 모델 DDL 수정 (2026-11-08)

후속 목록(2026-11-07 저녁) #35. 속성 편집([swing-object-properties.md](swing-object-properties.md) "알려진 문제")에서 드러난 두 가지다(`chromite/model-ddl-fixes`).

### Oracle ALTER SEQUENCE

- 증상: 한 번도 쓰지 않은 시퀀스의 증분·캐시를 Properties에서 바꾸면 Oracle 23ai에서 ORA-04007("MINVALUE cannot exceed the current value")로 실패했다.
- 근본 원인: `OracleSequence.buildStatement(true)`(고치기 전 `:175-213`)가 ALTER에도 CREATE와 같이 모든 절(INCREMENT BY, MINVALUE, MAXVALUE, CYCLE, CACHE, ORDER)을
  적었다. `OracleSequenceManager.addObjectModifyActions`(`:89-91`)는 어떤 속성이 바뀌었는지 보지 않고 그 문장을 썼다. Oracle은 ALTER SEQUENCE의 절마다 지금 값과
  맞는지 검사하므로, 바꾸지 않은 MINVALUE도 검사를 받는다. 23ai 컨테이너에서 같은 문장으로 재현했다: 새 시퀀스에
  `ALTER SEQUENCE … INCREMENT BY 3 MINVALUE 1 MAXVALUE 9999999999999999999999999999 NOCYCLE CACHE 50 NOORDER` → ORA-04007,
  `ALTER SEQUENCE … INCREMENT BY 3` → 성공.
- 고친 방법: CREATE(`buildStatement()`, 모든 절)와 ALTER(`buildAlterStatement(changed)`, 바뀐 속성의 절만)를 나눴다. 관리자는 명령이 기록한 속성
  (`ObjectChangeCommand.hasProperty`)을 넘긴다. 최소·최대값을 지우면 `NOMINVALUE`·`NOMAXVALUE`다. 적을 절이 없으면(Value(마지막 값)만 바꿈) 문장을 만들지 않아
  편집 화면이 "만들어진 SQL 문이 없음"을 알리고 되돌린다. 전에는 Value를 바꾸면 모든 절을 다시 적고 값은 바뀌지 않았다.
  쓰이지 않게 된 `forUpdate` 인자는 지웠다(호출하는 곳은 관리자와 DDL 보기 둘뿐, grep `buildStatement`).
- 같은 원인의 다른 경우: Altibase(`AltibaseSequence.buildStatement`), Dameng(`DamengSequence.buildStatement`), DB2(`DB2SequenceManager.buildStatement`),
  CUBRID(`CubridSequenceManager.buildStatement`)도 ALTER에 모든 절을 다시 적는다. 그 DB들이 바꾸지 않은 절을 거절하는지는 확인하지 못해(시험 서버는 Altibase뿐이고
  이번 범위 밖) 고치지 않았다(아래 "남긴 것").

### PostgreSQL Partition by

- 증상: 저장된 테이블의 Properties에서 Partition by를 고칠 수 있었고, 고치면 `ALTER TABLE … PARTITION BY …`가 `syntax error at or near "PARTITION"`으로 실패했다.
- 근본 원인: PostgreSQL에는 있는 테이블의 파티션 방식을 정하거나 바꾸는 문장이 없다(파티션 방식은 CREATE TABLE에서만 정한다). 그런데 `PostgreTable.getPartitionKey`가
  `@Property(updatable = true)`(고치기 전 `:184`)였고, `PostgreTableManager.generateAlterActions`(고치기 전 `:180-182`)가 없는 문장을 만들었다.
- 같은 원인의 다른 경우: 파티션의 범위(`PostgreTablePartition.getPartitionExpression`, `FOR VALUES …`)도 `updatable = true`였다. 저장된 파티션의 범위는
  DETACH/ATTACH PARTITION으로만 바꿀 수 있고 관리자는 그 문장을 만들지 않아, 고치면 "만들어진 SQL 문이 없음"으로 끝났다.
- 고친 방법: 두 속성의 `updatable`을 지워 저장된 테이블·파티션에서는 읽기 전용(흐린 글자)이고, 새 테이블·파티션을 만들 때는 그대로 고친다(`editable`).
  쓰이지 않게 된 `ALTER TABLE … PARTITION BY` 분기를 지웠다(`hasProperty("partitionKey")`는 저장된 테이블의 속성 명령에서만 생기고, 새 테이블의 명령은
  CREATE 명령에 합쳐진다(`SQLStructEditor.StructCreateCommand.aggregateCommand`)).
- Redshift(`RedshiftTable.getPartitionKey` `:114-118`)는 이 게터를 `@Property` 없이 재정의한다(주석 "Not supported"). 이번 변경은 그 클래스를 건드리지 않았다.

### 확인 (2026-11-08, 모델 DDL 수정)

`mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS. 빌드 결과물 하나를 작업 공간 사본·별도 데이터 폴더(`CHROMITE_DATA`)로
한국어, 다시 `-nl en`으로 실행하고 같은 프로세스에 붙인 시험 드라이버로 Properties 창을 조작했다(OS 입력 없음). DB는 Docker Oracle 23ai(사용자 `CHR_G11`)와
PostgreSQL 17(DB `chr_model_ddl_fixes`)에 이 작업이 만든 개체만 썼고 끝난 뒤 지웠다. DB 값은 `docker exec`로 카탈로그를 읽었다.

| 확인 | 결과 |
|---|---|
| Oracle 새 시퀀스(한 번도 안 씀) 증분 1 → 3, 실행 | 미리 보기 `ALTER SEQUENCE CHR_G11.G11_SEQ INCREMENT BY 3;`, `dba_sequences.increment_by` 3(전에는 ORA-04007) |
| 캐시 20 → 50 | `ALTER SEQUENCE … CACHE 50;`, `cache_size` 50 |
| 순환 true → 취소 | 미리 보기 `ALTER SEQUENCE … CYCLE;`, 취소 뒤 그리드·DB false |
| 값(마지막 값) 100 | "이 데이터베이스에서는 이 변경에 대한 SQL 문이 만들어지지 않아 아무것도 바꾸지 않았습니다.", 그리드 1 |
| 최소값 1 → 0 | `ALTER SEQUENCE … MINVALUE 0;`, `min_value` 0 |
| 영어: 새 시퀀스 Increment 3, Cache 50, Value 100 | 같은 문장(`… INCREMENT BY 3;`, `… CACHE 50;`), "This change produces no SQL statement for this database, so nothing was changed." |
| View DDL(CREATE 경로) | `CREATE SEQUENCE CHR_G11.G11_SEQ3 INCREMENT BY 3 MINVALUE 1 MAXVALUE 9999999999999999999999999999 NOCYCLE CACHE 50 NOORDER;` |
| PostgreSQL 파티션 테이블 `g11_part`, 일반 테이블 `g11_plain` | 파티션 기준(Partition by) `RANGE (created)`·빈 값 모두 흐린 글자, 편집이 시작되지 않음. 테이블스페이스·행 수준 보안·주석은 그대로 고칠 수 있음 |
| 파티션 `g11_part_2026` | 파티션 식 `FOR VALUES FROM ('2026-01-01') TO ('2027-01-01')` 흐린 글자, 편집 안 됨 |

- 새 테이블의 Partition by(테이블 디자이너·새 테이블 만들기)는 코드로만 확인했다(`editable`은 그대로, CREATE는 `PostgreServerExtensionBase.getTableModifiers`).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: Oracle 시퀀스 만들기·DDL 보기·속성 편집, PostgreSQL 테이블·파티션 속성 편집과 DDL.

## 호출 문 OUT 매개변수의 NULL (2026-12-03, 앱 변경 #237)

앱 변경 #236에서 찾은 것(`chromite/null-out-param`). 고치기 전 기준 `origin/command` 880842994b.

- 증상: 쿼리 창에서 OUT 자리가 `?`인 호출 문(SQL 생성 ▸ CALL의 MySQL·MariaDB 글 `{ CALL db.p(?, …) };`, 직접 쓴 SQL Server `{call db.dbo.p(?, …)}`)을
  F5나 Ctrl+Enter로 실행하면, NULL인 정수 OUT·INOUT 값이 결과 표에 `0`으로 보였다. 같은 프로시저의 DECIMAL·VARCHAR·DATE OUT은 NULL로 보였고 Oracle은 모두 NULL이었다.
- 근본 원인: 호출 문의 OUT 값은 `JDBCCallableStatementImpl`이 만든 한 행짜리 결과 `JDBCResultSetCallable`로 보인다. 이 결과의 getter는 값을 행에 담지 않고
  문장(`CallableStatement`)에서 그때 읽는데, `wasNull()`만 늘 `false`를 돌려줬다(고치기 전 `JDBCResultSetCallable.java:92-95`). 값 처리기
  `JDBCNumberValueHandler.fetchColumnValue`는 `Types.INTEGER`를 `getLong`(SMALLINT는 `getInt`, TINYINT는 `getShort`, 한 비트 BIT은 `getByte`)으로 읽고
  `wasNull()`로 NULL을 가린다(`:108-131`, `:202`). 기본형 getter는 NULL을 0으로 돌려주므로 0이 남았다. DECIMAL·VARCHAR·DATE와 BIGINT는 `getObject` 등
  객체를 돌려주는 getter라 NULL이 그대로 왔다. Oracle 드라이버는 INTEGER 매개변수를 NUMERIC으로 알려 `getObject` 길로 가서 드러나지 않았다.
- 같은 원인의 다른 경우: `wasNull()`로 NULL을 가리는 처리기 모두. `JDBCBooleanValueHandler`(`getBoolean`), MySQL의 DOUBLE(`MySQLNumberValueHandler`가
  `isReadDecimalsAsDouble`라 `getDouble`), `MySQLDateTimeValueHandler`의 YEAR(`getInt`), `ClickhouseBoolValueHandler`, `AltibaseBitSetValueHandler`,
  `JDBCContentValueHandler`(NULL인 내용을 "드라이버가 null을 잘못 줌"으로 보고 다시 읽음). 아래 확인 표의 SMALLINT·TINYINT·BOOLEAN·DOUBLE·bit가 이 경우다.
  OUT 값을 같은 방법으로 읽는 다른 결과는 없다(`extends LocalResultSet`·`implements JDBCResultSet` 검색: JDBC 결과는 이것과 `JDBCResultSetImpl`뿐이고, 후자는
  드라이버 결과의 `wasNull`을 부름. `StatResultSet`은 JDBC 결과가 아니라 처리기가 `getAttributeValue`로 읽음).
- 고친 것: `JDBCResultSetCallable.wasNull()`이 문장의 `wasNull()`을 돌려준다. getter가 모두 문장에서 읽으므로 마지막으로 읽은 매개변수의 NULL 여부가 맞다.
  JDBC는 `CallableStatement.wasNull`을 getter 뒤에만 부르라고 하고, 이 메서드를 부르는 처리기는 모두 getter 뒤에 부른다(`.wasNull()` 검색).
  드라이버·방언 분기는 없다. `model.jdbc` 한 파일만 바꿨다.
- 이 결과를 쓰는 곳: `JDBCCallableStatementImpl.getResultSet`이 드라이버 결과가 없을 때 돌려주고, `JDBCConnectionImpl.prepareStatement`는 실행 문(`EXEC` 종류)에
  `?`가 있을 때만 호출 문을 만든다. 그래서 쿼리 창 실행(`SQLQueryExecuteJob`), SQL 스크립트 작업(`SQLScriptProcessor`), 쿼리 결과 내보내기·다시 읽기
  (`SQLQueryDataContainer`)의 `?` 호출 문이다. 실행 프로시저 대화상자의 글(MySQL `SET @…`/`CALL`/`SELECT @…`, SQL Server `DECLARE`/`EXEC`/`SELECT`, Oracle·Altibase 블록)과
  SQL Server·PostgreSQL의 SQL 생성 ▸ CALL 글은 `?`가 없어 보통 결과로 읽히므로 이 결함과 관계없었다(아래 표).

### 확인 (2026-12-03)

"전" = `origin/command` 880842994b 빌드, "후" = 이 브랜치 빌드. 둘 다 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, 한국어 150 %, 자동 커밋.
시험 VM MariaDB 11.8(3306)·MySQL 8.4(3307)·SQL Server 2022(1433)·Oracle 26ai(1521)·PostgreSQL 17(5432)에 같은 꼴의 프로시저 셋을 만들었다:
`chr_237_pnull`(OUT 정수, 소수(DECIMAL(10,2)/NUMBER/numeric), 문자열, 날짜, INOUT 정수를 모두 NULL로), `chr_237_pval`(42, 12.34, `abc`, 2026-12-03, INOUT은 입력+7),
`chr_237_pzero`(0, 0, 빈 문자열(Oracle은 공백 하나), 2000-01-01, 0). 값은 결과 표의 열 순서(o_int, o_dec, o_vc, o_dt, io_int)다. 한 줄짜리 호출 문은 F5와 Ctrl+Enter의 결과가 전후 모두 같았다. SQL Server 생성 글은
Ctrl+Enter가 커서가 있는 문단(`USE` 배치, `DECLARE` 묶음)만 보내므로 F5로만 비교했다.

| DB, 실행한 글 | 경우 | 전 | 후 |
|---|---|---|---|
| MySQL 8.4·MariaDB 11.8, SQL 생성 ▸ CALL `{ CALL chr_237.p(?, ?, ?, ?, ?) };` | pnull | `0, NULL, NULL, NULL, 0` | `NULL, NULL, NULL, NULL, NULL` |
| 〃 | pval | `42, 12.34, abc, 2026-12-03, 7` | 같음 |
| 〃 | pzero | `0, 0, (빈 문자열), 2000-01-01, 0` | 같음 |
| SQL Server, 직접 쓴 `{call chr_237.dbo.p(?, ?, ?, ?, ?)}` | pnull | `0, NULL, NULL, NULL, 0` | `NULL, NULL, NULL, NULL, NULL` |
| 〃 | pval / pzero | `42, 12.34, abc, 2026-12-03, 7` / `0, 0, (빈 문자열), 2000-01-01, 0` | 같음 |
| SQL Server, SQL 생성 ▸ CALL(`DECLARE`/`EXEC`/`SELECT @…`, `?` 없음) | pnull / pval / pzero | NULL 다섯 / 값 / 0 | 같음 |
| Oracle, SQL 생성 ▸ CALL `CALL CHR_237.P(?, ?, ?, ?, ?);` | pnull / pval / pzero | NULL 다섯 / 값(날짜는 `2026-12-03 00:00:00.000`) / 0 | 같음 |
| PostgreSQL, SQL 생성 ▸ CALL `CALL public.p(NULL, NULL, NULL, NULL, :io_int);`(`:io_int`를 NULL로) | pnull / pval | NULL 다섯 / 값 | 같음 |
| MySQL·MariaDB, `{ CALL chr_237.pnull2(?, …) };`(SMALLINT, TINYINT, BOOLEAN, BIGINT, DOUBLE 모두 NULL) | pnull2 | `0, 0, 0, NULL, 0` | NULL 다섯 |
| SQL Server, `{call chr_237.dbo.pnull2(?, …)}`(smallint, tinyint, bit, bigint, float 모두 NULL) | pnull2 | `0, 0, 0, NULL, NULL` | NULL 다섯 |
| MySQL·MariaDB·SQL Server, 위 형식의 값(5, 0, 참/1, 9000000000, 0.5) | pval2 | `5, 0, 1, 9,000,000,000, 0.5` | 같음 |
| MySQL·MariaDB·SQL Server, 실행 프로시저 대화상자의 글(`ProcedureCallScript`) | pnull | NULL 다섯 | 같음 |

- 후 빌드에서 MySQL 연결을 새로 고친 뒤와 다시 연결한 뒤, SQL Server를 다시 연결한 뒤에도 pnull이 NULL 다섯이었다.
- MariaDB: OUT 자리가 모두 `?`인 이 프로시저들은 전에도 실행되었다. IN 자리를 값으로 바꾼 `p(6, ?)` 꼴은 #429(앱 변경 #236, 아직 합치지 않음) 전까지
  07004로 실패하므로 그 꼴은 이 확인에 넣지 않았다.
- PostgreSQL은 생성된 글에 `?`가 없어 이 결과를 쓰지 않는다. 직접 쓴 `CALL public.p(?, ?, ?, ?, ?)`는 전후 모두 드라이버 오류 22023이다(범위 밖, 바꾸지 않음).
- 확인하지 않은 것: 결과 내보내기·SQL 스크립트 작업에서의 호출 문(같은 결과 객체, 코드로 판단), MariaDB 외 MySQL 계열(TiDB 등)과 그 밖의 드라이버.
- 시험 DB·사용자(`chr_237`)는 끝에 지웠다(다섯 DB 카탈로그 조회 0건).
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창·SQL 스크립트 작업·쿼리 결과 내보내기에서 `?` OUT 자리가 있는 호출 문의 결과 표(모든 JDBC 드라이버).

## 이름 찾기의 시퀀스·시노님·인덱스 (2026-12-05, 앱 변경 246)

앱 변경 242에서 찾은 것(`chromite/name-lookup-kinds`). 고치기 전 기준 `origin/command` c41cf62ddf.

- 증상: 쿼리 편집기의 마우스 올림 설명과 Ctrl+클릭이 SQL Server·Oracle의 시퀀스·시노님·인덱스, PostgreSQL 인덱스, MariaDB 시퀀스, MySQL·MariaDB 인덱스를
  찾지 못했다("…에 해당하는 데이터베이스 개체를 찾지 못했습니다", 설명 없음). Oracle 개인 시노님도 같다(앱 변경 #166에서도 봄).
- 근본 원인: 이름 찾기 `SQLSearchUtils.findObjectsByPath`(고치기 전 `SQLSearchUtils.java:192`, `:206`, `:213`)와 `findNestedObjects`(`:293`)는
  컨테이너의 `DBSObjectContainer.getChild`와 루틴(`findProcedures`)만 본다. `getChild`에 무엇이 들어 있는지는 드라이버마다 다르다:
  `SQLServerSchema.getChild`(`:290-305`)는 테이블 캐시만(시노님은 `getChildren`에는 있는데 `getChild`에는 없음), `OracleSchema.getChild`(`:515-534`)는
  연결 설정(`PROP_SEARCH_METADATA_IN_SYNONYMS`/`…_SEQUENCES`, 기본 꺼짐)일 때만 시노님·시퀀스, `PostgreSchema.getChild`(`:407-409`)는 테이블 캐시
  (시퀀스는 있고 인덱스는 없음), `MySQLCatalog.getChild`(`:416-420`)는 테이블 캐시(시퀀스·인덱스 없음).
- 같은 원인의 다른 경우: `findObjectsByPath`를 부르는 곳은 마우스 올림·Ctrl+클릭(`SqlObjectNavigation.findByName`, `anyObject` true), 의미 분석
  (`SQLQueryConnectionRealContext.findRealObjectsImpl`, `anyObject` = `validateFunctions`, Swing은 늘 false), 자동완성(`findObjectByFQN`, `anyObject` false)이다.
- 고친 것: `anyObject` 조회에서 기존 조회(getChild, 루틴, 부모 컨테이너)가 모두 실패한 뒤에만 이름이 가리키는 컨테이너의 시퀀스·시노님·인덱스 목록을 이 순서로
  본다(`findNamedNonChildObjects`). 컨테이너는 한 부분 이름이면 창의 기본 스키마·기본 카탈로그, 한정한 이름이면 한정자를 기본 카탈로그나 주어진 컨테이너와
  그 부모에서 `getChild`로 따라간 컨테이너다. 목록을 돌려주는 getter는 드라이버의 Object Explorer 트리(plugin.xml의 `items property`) 항목 가운데
  그 컨테이너 클래스에 있고 원소 형식이 `DBSSequence`·`DBSAlias`·`DBSTableIndex`인 것이다(트리와 컨테이너 클래스별로 한 번 찾아 기억). 이름 비교는 모델
  캐시와 같은 규칙(방언이 이름을 쓴 대로 두면 대소문자 무시, `AbstractObjectCache`)이다. 드라이버·방언 분기는 없다.
- 고르지 않은 방법: 드라이버의 `getChild`에 이 종류를 넣기(Object Explorer 트리와 다른 조회가 함께 바뀌고 네 번들을 고침), `DBSStructureAssistant`
  (드라이버마다 지원 종류가 달라 SQL Server 시퀀스·인덱스, PostgreSQL 인덱스가 없고, 이름마다 질의를 보냄), Oracle 공용 시노님까지 보기
  (연결의 공용 시노님 목록 전체, 시험 DB 13,557개를 마우스 올림 한 번에 읽게 됨).
- 바뀌지 않는 것: 같은 이름의 테이블·뷰·루틴이 있으면 전과 같이 그것이다(목록은 그 뒤에만 봄). 자동완성과 Swing 의미 분석은 `anyObject`가 false라 그대로다.
- 후속 수정(2026-12-05, 앱 변경 252): 한정자를 따라갈 때 아직 열지 않은 PostgreSQL 데이터베이스(`DBSInstanceLazy`)에 `getChild`로 스키마를 물어
  (`PostgreDatabase.getSchema` → `checkInstanceConnection`) 마우스 올림만으로 그 데이터베이스의 세션이 열렸다. `findNestedObjects`처럼
  `DBStructUtils.isConnectedContainer`가 거짓인 컨테이너는 따라가지도 목록을 읽지도 않는다. 여는 것은 Ctrl+클릭이 정한다
  ([swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md) "아직 열지 않은 데이터베이스의 이름").
- 바꾼 번들: `model.sql`(`SQLSearchUtils`), `ui.swing`은 `SqlObjectNavigation`의 주석만. 확인은 [swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md)
  "확인 (2026-12-05, 앱 변경 246)".
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 편집기의 마우스 올림 설명과 Ctrl+클릭(모든 드라이버), `validateFunctions`를 켠 의미 분석(지금 Swing에는 없음).

## 코드에서 본 작은 결함 세 가지 (2026-12-06, 앱 변경 265)

앱 변경 229에서 코드만 읽고 적어 둔 후보 세 가지(`chromite/small-code-findings-265`). 고치기 전 기준 `origin/command` 415c4c57ac. 먼저 시험 DB에서
재현하고(SQL Server 2022, Oracle 1521 `FREEPDB1`, 사설 작업 공간·설정·데이터 폴더의 앱 사본, 앱 안 시험 에이전트) 실제로 틀린 것만 고쳤다.

### 일반 드라이버 SQL Server 뷰 소스의 `CREATE OR REPLACE VIEW` (닿지 않는 코드, 지움)

- 후보: `SQLServerMetaModel.extractSource`(고치기 전 `:343-345`)가 개체가 `SQLServerView`이면 `CREATE VIEW`를 `CREATE OR REPLACE VIEW`로 바꿨다.
  SQL Server에는 `CREATE OR REPLACE VIEW`가 없다(`CREATE OR ALTER VIEW`).
- 확인: 이 메타 모델은 일반(Generic) 공급자 `mssql`(MS SQL Server (Generic): 예전 MS·jTDS 드라이버, Sybase jTDS·jConnect, SAP ASE jConnect, `plugin.xml` 333–560행)의
  것이다. `extractSource`는 private이고 부르는 곳은 셋뿐이다: `getViewDDL`(`GenericView`), `getProcedureDDL`(`GenericProcedure`), `getTriggerDDL`(트리거의 표,
  `GenericTableBase`). 이 경로의 뷰는 `createTableOrViewImpl`이 만든 `SQLServerGenericView extends GenericView`다. `SQLServerView`는 전용 SQL Server 드라이버의
  `SQLServerTableBase extends JDBCTable`의 하위 클래스라 `GenericTableBase`·`GenericProcedure`의 하위 클래스일 수 없다. 그래서 분기는 어떤 드라이버에서도
  실행되지 않는다(형식으로 확인, 화면 재현 없음).
- 고친 것: 분기와 쓰지 않게 된 `SQLServerView` 가져오기를 지웠다. 동작은 바뀌지 않는다.

### SQL 생성 ▸ CALL(SQL Server)의 `]`가 든 이름

- 증상: 이름에 `]`가 든 DB·스키마·루틴의 "SQL 생성 ▸ CALL" 글이 실행되지 않았다. 시험: DB `chr_265 db]x`, 스키마 `chr_265]s`, 프로시저 `chr_265 p]1`, 함수 `chr_265 f]1`,
  대조로 `chr_265`의 `dbo.[chr_265 sp]`(공백만).

  | 고른 것 | 고치기 전 글 / F5 | 고친 뒤 글 / F5 |
  |---|---|---|
  | 프로시저 `chr_265 p]1` | `USE [chr_265 db]x]`, `EXEC @return_value = [chr_265]s].[chr_265 p]1]` / 911 `Database 'chr_265 db' does not exist` (`USE` 뒤만 따로 보내면 102 `Incorrect syntax near ']'`) | `USE [chr_265 db]]x]`, `[chr_265]]s].[chr_265 p]]1]` / 성공(1, Return Value 0) |
  | 함수 `chr_265 f]1` | `SELECT [chr_265]s].[chr_265 f]1]() AS 'Return Value'` / 911 | `[chr_265]]s].[chr_265 f]]1]()` / 성공(7) |
  | 프로시저 `chr_265 sp`(공백) | `[dbo].[chr_265 sp]` / 성공 | 같음 / 성공 |
  | 같은 프로시저의 "프로시저 실행 ▸ 쿼리 창에서 열기" | `[chr_265]]s].[chr_265 p]]1]` / 성공 | 같음 / 성공 |

- 근본 원인: `SQLServerDialectBase.generateStoredProcedureCall`(고치기 전 `:326-329`)이 `"USE [" + 이름 + "]"`, `"[" + 스키마 + "].[" + 루틴 + "]"`로
  손으로 둘렀다. SQL Server 구분 식별자는 이름의 `]`를 `]]`로 써야 한다. 같은 방언의 `quoteIdentifier`(`:441-443`)는 그렇게 하고, "프로시저 실행"
  (`ProcedureCallScript.sqlServer`)은 `DBUtils.getQuotedIdentifier`를 써서 처음부터 맞았다.
- 고친 것: 세 이름을 방언의 `quoteIdentifier`로 쓴다. SSMS처럼 늘 대괄호로 두르므로 `]`가 없는 이름의 글은 전과 한 글자도 같다(`DBUtils.getQuotedIdentifier`는
  필요할 때만 둘러 `[dbo]`가 `dbo`로 바뀌므로 쓰지 않았다).
- 같은 꼴을 찾은 곳(ext.mssql, ext.mssql.ui 전체에서 `"[" +`, `"]"`, `[%s]`, `[?]` 검색): 위 두 줄 말고는 `quoteIdentifier` 자신(`:442`)과
  `SQLServerSynonym`·`SQLServerGenericSynonym`의 `"].["` 찾기(서버가 준 대상 이름을 나누는 읽기 코드, 문장을 만들지 않음)뿐이다. 일반 공급자의 예전 jTDS 드라이버
  매개 변수 `query-set-active-db` = `use [?]`(`plugin.xml:446`)는 `GenericExecutionContext`(ext.generic)가 이름을 그대로 넣는 같은 꼴이지만 이 변경의 두 번들 밖이라
  고치지 않았다(아래 "남긴 것").
- 새로 고침 뒤, 다시 연결한 뒤에도 같은 글과 결과였다.

### Oracle 테이블 트리거의 `CREATE OR REPLACE` 판단

- 증상: 이름이 한글로 시작하는 트리거(`CHR_265."트리거_chr_265"`)의 본문에 `CREATE `가 있으면(여기서는 주석 `-- CREATE note`) 수정 창의 글이
  `TRIGGER "트리거_chr_265" BEFORE INSERT …`로 시작했다. F5는 이 글을 PL/SQL 블록으로 보지 않아 `:NEW`를 묻는 매개 변수 바인딩 창을 띄우고, "무시"하면
  ORA-00900(SQL 문이 부적합합니다)이었다. 카탈로그의 `LAST_DDL_TIME`도 그대로였다.
- 근본 원인: `ALL_SOURCE`는 트리거 글을 `TRIGGER <이름>`부터 둔다(시험: `CREATE OR REPLACE`, `NONEDITIONABLE`, 주석, 줄바꿈, 스키마 이름을 붙여 만든 트리거 모두).
  읽은 정의에 `CREATE OR REPLACE`를 붙이는 `OracleUtils.insertCreateReplace`는 이름을 `"?\w+"?`(ASCII)로만 알아봐 한글로 시작하는 이름에서는 붙이지 않았다
  (앱 변경 283에서 고침, 아래 "Oracle 원본 글의 이름").
  그 뒤의 안전장치 `OracleTableTriggerManager.createOrReplaceTriggerQuery`(고치기 전 `:108`)가 글 어디에든 `"CREATE "`가 있으면 붙이지 않았다.
- 고친 것: 글이 공백·주석 뒤에 `CREATE`로 시작하는지로 정한다(`startsWithCreate`). 본문의 `CREATE`(주석, 문자열, `EXECUTE IMMEDIATE`)는 판단에
  들지 않는다. 이미 `CREATE OR REPLACE`로 시작하는 글은 전과 같다.

  | 트리거 | 고치기 전 수정 글 / F5 | 고친 뒤 |
  |---|---|---|
  | `"트리거_chr_265"`(본문에 `-- CREATE note`) | `TRIGGER "트리거_chr_265" …` / 매개 변수 창, 무시하면 ORA-00900 | `CREATE OR REPLACE TRIGGER "트리거_chr_265" …` / 성공 |
  | `"트리거2_chr_265"`(본문에 `CREATE` 없음) | `CREATE OR REPLACE TRIGGER …` / 성공 | 같음 / 성공 |
  | `CHR_265_TRG1`(ASCII 이름, 본문에 `-- CREATE note`) | `CREATE OR REPLACE TRIGGER CHR_265.chr_265_trg1 …` / 성공 | 같음 / 성공 |

- 판단을 정규식에서 앞에서부터 읽는 코드로 바꿈(PR #467의 CodeQL `java/redos` 경고 25·26): 처음 고친 판단은
  `(?:\s|--[^\n]*|/\*.*?\*/)*CREATE\s` 정규식이었다. 이 식은 건너뛴 주석 안으로 되돌아가 다시 맞춰 본다. 단독 시험(JBR 25)에서 세 가지가 나왔다.
  - 틀린 답: `-- CREATE x` 줄 다음에 `TRIGGER …`가 오는 글을 `CREATE`로 시작한다고 보았다(`--[^\n]*`가 `--`에서 멈추고 주석 안의 `CREATE`를 맞춤).
    주석이 글 끝까지 가는 `-- CREATE x`도 같았다.
  - 시간: `-`만 1만 개 뒤 `TRIGGER`가 550 ms, 2만 개 2.2 s, 4만 개 8.8 s. `--`를 2만 번 이은 글은 8.7 s, 4만 번은 20 s 안에 끝나지 않았다.
  - 스택: 앞의 공백·주석 줄·블록 주석이 5천 개쯤이면 StackOverflowError.

  지금은 `startsWithCreate`가 글을 앞에서부터 한 번만 읽는다. 공백은 넘기고, `--`는 줄 끝까지, `/*`는 `*/`까지 넘긴 뒤 그 자리에서 `CREATE`와 공백을 본다.
  넘긴 주석은 다시 보지 않아 주석 안의 `CREATE`는 판단에 들지 않고, 시간은 글 길이에 비례하고, 되부름이 없다. 닫히지 않은 `/*`나 줄바꿈 없이 끝나는 `--` 주석은
  문장이 없는 글이라 `CREATE`로 시작하지 않는다고 본다(전 정규식과 같은 답, `CREATE OR REPLACE`를 붙임). 공백은 `Character.isWhitespace`라 정규식 `\s`보다
  넓다(유니코드 공백 포함). 소유 수량자를 쓴 정규식(`(?:\s|--[^\n]*+|/\*.*?\*/)*+CREATE\s`)도 JBR 25에서 같은 답과 선형 시간이었지만, 맞는지가 정규식 엔진의
  되돌아가지 않는 규칙과 반복 구현(스택)에 기대고 정적 분석이 그것을 알아보는지도 따로 확인해야 해서, 그런 기댐이 없는 읽기 코드를 골랐다.

  | 글 | 전 정규식 | `startsWithCreate` |
  |---|---|---|
  | `-- CREATE x` 줄 + `TRIGGER …` | `CREATE`로 봄(틀림) | 아님 |
  | `-- CREATE x`(글 끝) | `CREATE`로 봄(틀림) | 아님 |
  | `/* a */ CREATE TRIGGER …`, `-`×80 줄 + `CREATE …`, `create\tTRIGGER` | 맞음 | 맞음 |
  | `TRIGGER …`(본문에 `-- CREATE y`), `/* CREATE x */ TRIGGER`, 닫히지 않은 `/*`, `CREATEX`, `CREATE`(글 끝) | 아님 | 아님 |
  | `-`×4만 + `TRIGGER` | 8.8 s | 0 ms |
  | `--`×4만 | 20 s 넘음 | 0 ms |
  | 공백·주석 줄·블록 주석 5천~4만 개 + `TRIGGER`/`CREATE` | StackOverflowError | 2 ms 이하, 맞는 답 |

- 앱에서 이 틀린 답이 났는지: 나지 않는다. 관리자가 받는 글은 수정(`SourceScripts.generateAlter`)이든 스키마 비교든 `OracleTrigger.getObjectDefinitionText`가
  `ALL_SOURCE`에서 읽은 것이고, Swing에는 트리거 글을 고쳐 관리자에 넘기는 편집기가 없다. Oracle은 `CREATE OR REPLACE` 와 `TRIGGER` 사이의
  주석 줄(`-- CREATE note`)을 저장하지 않는다. 그렇게 만든 `"트리거3_chr_265"`의 `ALL_SOURCE` 첫 줄은 `TRIGGER "트리거3_chr_265" …`였고,
  고치기 전 빌드(931a58a240)의 수정 글도 `CREATE OR REPLACE TRIGGER "트리거3_chr_265" …`, F5 성공이었다. 고친 뒤에도 같다.
  그래서 이 바꿈은 앱 증상이 아니라 판단 코드 자체의 틀린 답·시간·스택을 고친 것이다.

- 같은 꼴을 찾은 곳(ext.oracle 전체): `contains("CREATE ")`는 이 한 곳뿐이다. `OracleMaterializedViewManager`(`:131`)의 `contains("CREATE MATERIALIZED VIEW")`는
  비슷하지만 글이 `DBMS_METADATA`의 전체 DDL이라 늘 그 말로 시작하고, 구체화된 뷰는 Swing의 수정 대상이 아니어서(`DBSView`가 아님) 바꾸지 않았다.
  프로시저·패키지는 읽은 정의를 그대로 쓰고, 형식 본문은 늘 붙인다(`CREATE`가 없는 글). `YashanDBTableTriggerManager`는 이 관리자를 물려받아 같이 고쳐진다.

### 남긴 것 (앱 변경 265)

- `OracleUtils.insertCreateReplace`(`:713`)의 이름 패턴 `"?\w+"?`는 ASCII라 한글로 시작하는 Oracle 이름을 알아보지 못했다. 그런 프로시저(`"프로시저_chr_265"`)의
  수정 글은 `PROCEDURE "프로시저_chr_265" IS …`로 시작해 `CREATE`가 없었다(이 변경의 고치기 전·뒤 같음, 프로시저 관리자는 붙이지 않음).
  앱 변경 283에서 고쳤다(아래 "Oracle 원본 글의 이름").
- 일반 공급자 예전 jTDS 드라이버의 `use [?]`(ext.generic `GenericExecutionContext`가 이름을 그대로 넣음): `]`가 든 DB 이름이면 같은 911이 날 것이다(코드로 판단, 확인하지 않음).
  작업 804에서 고쳤다(swing-sql-editor-session-ui.md "고른 이름을 보내는 문장").
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server "SQL 생성 ▸ CALL"(전용·일반 공급자, Sybase 방언 포함), Oracle·YashanDB 테이블 트리거의
  수정·저장(관리자의 `CREATE OR REPLACE`), 일반 공급자 SQL Server·Sybase 개체의 소스 보기(동작 변화 없음).

## Oracle 원본 글의 이름 (앱 변경 283)

앱 변경 265에서 찾은 것(`chromite/oracle-create-replace-names`). 고치기 전 기준 `origin/command` 415c4c57ac.

- 증상: 이름이 한글로 시작하는 Oracle 프로시저·함수·패키지(헤더와 본문)의 수정(Modify) 글에 `CREATE OR REPLACE`가 없어(`PROCEDURE 프로_283_P IS …`)
  F5가 ORA-00900으로 실패했다. 형식의 DDL 보기도 `TYPE 형식_283_T AS OBJECT …`였다. 따옴표 이름이 공백·`$`·`#`로 시작해도 같았다(`"#283 p"`).
  테이블 트리거는 `OracleTableTriggerManager`가 `CREATE`가 없으면 스키마 없이 붙여 실행은 되었다.
- 근본 원인: `OracleUtils.insertCreateReplace`(고치기 전 `OracleUtils.java:713`)가 이름을 `"?\w+"?`로 알아봤다. Java의 `\w`는 ASCII 글자·숫자·`_`뿐이라
  이름의 첫 글자가 그 밖이면 맞지 않았다. 이름 가운데에 한글이 있으면 앞부분만 맞고 나머지가 뒤 글에 그대로 붙어 우연히 맞는 글이 되었다
  (`CHR_283_한_P`, `CHR_283_D$#P`, `"chr 283 $#p"`). 스키마를 붙여 쓴 원본(`CHR_283.프로_283_Q`)은 `"CHR_283".CHR_283.프로_283_Q`가 되었다
  (23ai의 ALL_SOURCE는 만든 글의 스키마를 공백으로 지워 두어 지금 서버에서는 생기지 않는다).
- 같은 원인 `OracleUtils.normalizeSourceName`(고치기 전 `:491-503`): 수정 글을 만들 때 원본에서 `\bPROCEDURE\b … ([\w$.\"]+)[\s(]+`를 글 어디에서나
  찾아 그 이름이 개체 이름과 다르면 메모리의 개체 이름을 바꿨다. 머리의 한글 이름이 맞지 않으면 본문의 주석(`-- calls procedure chr_283_other (1)`)이나
  중첩 프로시저(`PROCEDURE inner_283(x NUMBER) IS …`)를 이름으로 보았다. 앱에서 재현: 수정을 고른 뒤 F5 전까지 개체 탐색기의 `한글_283_CMT_P`·`트리거_283_CMT_G`가
  `CHR_283_OTHER`로 바뀌고, 그 노드의 컴파일 미리 보기가 `ALTER PROCEDURE CHR_283.CHR_283_OTHER COMPILE;`이었다(실행하지 않음. 지우기도 같은 이름을 쓴다).
  따옴표 이름은 따옴표째 견주어 늘 달랐다(형식 본문 `"chr 283 $#t"` → `"chr`, 문자열 확인. 형식은 화면에서 수정할 수 없어 앱으로는 닿지 않음).
- 같은 원인의 다른 곳: YashanDB(`YashanDBUtils.insertCreateReplace`, Oracle 문법)도 `"{0,1}\w+"{0,1}`였다. ext.oracle의 다른 정규식(분할 간격 식,
  계획 설정 값, SQL*Plus 명령어, 오류 위치)은 이름이 아니라 키워드·숫자를 읽어 바꾸지 않았다. 뷰는 `DBMS_METADATA`가 만든 글이라 이 길을 지나지 않는다.
- Oracle 이름 규칙(서버에서 확인, 26ai AL32UTF8): 따옴표 없는 이름은 글자로 시작하고(한글 가능, `1RULE_D`는 PLS-00103, `$RULE_E`·`_RULE_F`는 ORA-00911)
  글자·숫자·`_`·`$`·`#`로 이뤄진다(`RULE_B$#_283`, `RULE_C한283`). 따옴표 이름은 큰따옴표만 빼고 무엇이든 된다(`"# rule g $"`, `"rule ""h"`는 ORA-25716).
- 고친 것: 이름 한 부분을 `OracleUtils.SOURCE_IDENTIFIER`(`"[^"]+"` 또는 `[\p{L}\p{M}\p{N}_$#]+`)로 알아본다. `insertCreateReplace`와 YashanDB가 이것을 쓴다.
  `normalizeSourceName`은 첫 형식 키워드(머리) 바로 뒤의 이름만 읽고, 따옴표 이름은 따옴표를 떼고 그대로(대소문자 구분) 견준다.
  원본은 이미 서버가 받아들인 글이라 넓게 알아봐도 다른 것을 이름으로 삼지 않는다(이름은 공백·`(`·`.`에서 끝난다).
- 바뀌지 않는 것: 고치기 전에 맞던 이름(ASCII, 가운데 한글, `$`·`#`가 든 이름, 따옴표 이름)의 글은 글자 하나 다르지 않다(아래 표). 달라지는 ASCII 이름은
  고치기 전에 실패하던 따옴표 이름(`"#283 p"`처럼 `\w`가 아닌 글자로 시작)뿐이다.
- 바꾼 번들: `ext.oracle`(`OracleUtils`), `ext.yashandb`(`YashanDBUtils`, 서버가 없어 확인하지 못함).

### 확인 (2026-12-06, 앱 변경 283)

전체 빌드(`-Pproduct-chromite-swing`) BUILD SUCCESS. 고치기 전·후 빌드를 각각 시험용 `-data`·`-configuration`·`CHROMITE_DATA`로 띄우고 앱 안 시험 에이전트로
개체 탐색기의 수정 → 쿼리 창 F5를 했다. Oracle 26ai(1521, `system`), 스키마 전용 사용자 `CHR_283`(`NO AUTHENTICATION`, 로그인 불가, 끝에 지움).

| 개체 (수정 → F5) | 고치기 전 글의 첫 문장 | 고치기 전 결과 | 고친 뒤 글의 첫 문장 | 고친 뒤 결과 |
|---|---|---|---|---|
| 프로시저 `프로_283_P` | `PROCEDURE 프로_283_P IS …` | ORA-00900, `LAST_DDL_TIME` 그대로 | `CREATE OR REPLACE PROCEDURE CHR_283.프로_283_P IS …` | 실행됨, 시각 바뀜 |
| 프로시저 `한글_283_CMT_P`(본문 주석 `procedure chr_283_other (1)`) | `PROCEDURE 한글_283_CMT_P IS …` | ORA-00900, F5 전 탐색기 이름 `CHR_283_OTHER` | `CREATE OR REPLACE PROCEDURE CHR_283.한글_283_CMT_P IS …` | 실행됨, 이름 그대로 |
| 프로시저 `"#283 p"` | `PROCEDURE "#283 p" IS …` | ORA-00900 | `CREATE OR REPLACE PROCEDURE CHR_283."#283 p" IS …` | 실행됨 |
| 함수 `함수_283_F` | `FUNCTION 함수_283_F RETURN …` | ORA-00900 | `CREATE OR REPLACE FUNCTION CHR_283.함수_283_F RETURN …` | 실행됨 |
| 패키지 `패키지_283_K`(헤더 + 본문) | `PACKAGE 패키지_283_K IS …` / `PACKAGE BODY …` | ORA-00900 | `CREATE OR REPLACE PACKAGE CHR_283.패키지_283_K …` / `CREATE OR REPLACE PACKAGE BODY …` | 두 단위 실행됨 |
| 테이블 트리거 `트리거_283_G` | `CREATE OR REPLACE TRIGGER 트리거_283_G …`(관리자가 붙임, 스키마 없음) | 실행됨 | `CREATE OR REPLACE TRIGGER CHR_283.트리거_283_G …` | 실행됨 |
| 테이블 트리거 `트리거_283_CMT_G`(본문 주석 `trigger chr_283_other (b)`) | 위와 같은 모양 | 실행됨, F5 전 탐색기 이름 `CHR_283_OTHER` | `CREATE OR REPLACE TRIGGER CHR_283.트리거_283_CMT_G …` | 실행됨, 이름 그대로 |
| 형식 `형식_283_T` DDL 보기 | `TYPE 형식_283_T AS OBJECT …` | (수정 없음) | `CREATE OR REPLACE TYPE CHR_283.형식_283_T AS OBJECT …` | — |
| 가운데 한글·ASCII·`$#`·따옴표 이름: 프로시저 `CHR_283_한_P`·`CHR_283_P`·`CHR_283_D$#P`·`"chr 283 $#p"`·`"chr_283_lp"`, 함수·패키지·트리거·형식 같은 이름들, 뷰 `뷰_283_V` | `CREATE OR REPLACE … CHR_283.<이름> …` | 실행됨 | 고치기 전과 바이트까지 같음(수정 글 15개, 형식 DDL 보기 3개) | 실행됨 |

- 연결 새로 고침 뒤(`프로_283_P`), 연결을 끊고 다시 연 뒤(`함수_283_F`, `트리거_283_CMT_G`)에도 같았다. 모든 쿼리 창 세션에 열린 트랜잭션이 없었다.
- 같은 글을 두 번째 실행하면 Oracle은 바뀐 것이 없어 `LAST_DDL_TIME`을 바꾸지 않는다(ASCII 개체의 고친 뒤 시각이 고치기 전 실행 시각 그대로인 까닭).

- 문자열 확인(같은 정규식을 앱 밖에서, 26건): ASCII 이름 13건(따옴표·`$#`·소문자·스키마 붙은 원본 포함)과 가운데 한글 1건은 고치기 전·후 글이 같고,
  `"#283 p"`와 한글로 시작하는 이름만 달라진다. 한글 이름 프로시저의 중첩 프로시저 `PROCEDURE inner_283(…)`·본문 주석은 고치기 전 이름 바꾸기, 고친 뒤 그대로.
- 확인하지 못한 것: YashanDB(서버 없음), 스키마 트리거·Java 원본(같은 함수, 코드로만 판단), 23ai보다 낮은 서버(원본에 스키마가 남는 경우는 문자열 확인만).
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle·YashanDB 프로시저·함수·패키지·형식·트리거의 수정·ALTER 대상 글, DDL 보기·CREATE 대상의 원본 글,
  Oracle 프로시저·트리거·형식 저장 때의 이름 맞추기(`normalizeSourceName`).

## 새 개체 이름 고르기의 취소 (2026-12-11, 앱 변경 278)

앱 변경 264(pgAgent 작업 이름 조회, [swing-job-schedulers.md](swing-job-schedulers.md))에서 본 것(`chromite/new-object-name-cancel`).
고치기 전 기준 `origin/command` e1abb0abff.

- 쓰는 곳: `DBUtils.makeNewObjectName`은 새 개체의 기본 이름(`Column1`, `Column2`…)을 고른다. 부르는 곳은 다섯이다: 열 관리자
  `SQLTableColumnManager.getNewColumnName`(테이블 디자이너의 새 열, 데이터 전송·스키마 비교가 만드는 열. PostgreSQL·MySQL/MariaDB·SQL Server·Oracle·
  DB2·Exasol·Mimer·일반 공급자의 열 관리자가 씀), PostgreSQL 정책(`PostgreTablePolicyManager`), pgAgent 작업·단계·일정(`PostgreJobManager`·
  `PostgreJobStepManager`·`PostgreJobScheduleManager`). 개체 탐색기의 "새 …"는 이름 대화상자의 이름으로 바꾸므로 이 이름은 테이블 디자이너의 새 열에서 보인다.
- 증상: 이 함수는 `while (true)`로 이름을 하나씩 조회하며(고치기 전 `DBUtils.java:2727-2754`) 진행 표시의 취소를 보지 않았다.
  1. 조회가 모든 이름에 "있음"을 답하면 취소해도 끝나지 않았다. 앱 변경 264 전의 pgAgent 조회가 그랬다(조회 문이 이름을 조건에 넣지 않아 첫 행을 돌려줌).
     그 조회는 264에서 이름으로 거르게 고쳐(`PostgreDatabase.JobCache.prepareLookupStatement`, `PostgreJob.StepCache`·`ScheduleCache`) 지금 앱에서는
     이 모양이 생기지 않는다. 다섯 곳의 다른 조회(`DBSEntity.getAttribute`의 구현들, `PostgreTable.getPolicy`)도 이름으로 찾는다.
  2. 취소한 뒤의 "없음"을 믿었다. 목록 캐시는 취소된 진행 표시로는 목록을 읽지 않고(`JDBCObjectCache.loadObjects:155`, `JDBCStructCache.getChildren:76`)
     캐시에 없는 이름에 null을 답한다. 그래서 열 목록·정책 목록을 아직 읽지 않은 테이블에서 취소하면 이미 있는 `column1`·`policy1`을 새 이름으로 골랐다.
     조회 오류도 경고만 남기고 그 이름을 돌려줘, 취소로 끊긴 조회도 확인하지 않은 이름이 되었다.
- 근본 원인: 취소된 진행 표시로 한 조회는 이름이 쓰였는지 알려 주지 않는데, 함수가 그 답으로 끝내거나 이어 갔다. 캐시가 취소된 진행 표시로 읽지 않는 것은
  취소를 빨리 끝내려는 설계라 그대로 둔다.
- 고친 것: 이름을 조회한 뒤 진행 표시가 취소되었으면, 조회가 무엇을 답했든(있음·없음·오류) `DBInterruptedException`으로 끝낸다. 조회가
  `DBInterruptedException`을 던져도 같다. 취소가 아닌 조회 오류는 전처럼 경고를 남기고 그 이름을 쓴다. 이름 번호에 상한을 두지 않았다: 취소로 끝낼 수 있고,
  이름으로 거르는 조회는 쓰인 이름 수만큼만 돈다. `SQLTableColumnManager.getNewColumnName`이 이 예외를 선언한다(부르는 열 관리자의 `createDatabaseObject`는
  모두 `DBException`을 던지므로 그대로다).
- 취소한 뒤 부르는 쪽: 관리자의 `createNewObject`가 개체·명령을 만들기 전에 예외로 끝나 명령 문맥에 아무것도 남지 않는다. 개체 탐색기의 "새 …"
  (`ExplorerObjectCommands.runChange`)와 테이블 디자이너(`TableDesignerPanel.run`)는 `DBInterruptedException`을 취소로 받아 오류 창 없이 끝낸다
  (`ProgressDialog.runTask`가 작업의 `DBException`을 그대로 넘긴다). 데이터 전송·스키마 비교의 열 만들기는 그 작업의 취소로 끝난다.
- 같은 원인의 다른 곳: CUBRID 열 관리자(`CubridTableColumnManager.getNewColumnName`)는 같은 반복(`"column" + 번호`)을 따로 두어 취소를 보지 않고
  취소된 조회의 "없음"을 믿었다. 따로 둔 까닭은 이름의 대소문자로 보인다: 공용 함수는 이름을 `DBObjectNameCaseTransformer`에 넣는데 CUBRID 드라이버는
  `plugin.xml`에 `stored-unquoted-case=UPPER`로 선언되어 `column1`이 `COLUMN1`이 된다. 공용 함수로 옮기면 지금 사용자가 받는 이름이 바뀌므로, 그 반복에
  같은 취소 규칙(조회 뒤 취소되었으면 `DBInterruptedException`, 취소로 끊긴 조회 오류도 같음)만 넣었다. 이름은 전과 같다(`column1`, `column2`…).
  편집 중인 개체를 따로 보지 않는 것은 그대로 두었다: 만든 새 열은 만들 때 테이블의 열 캐시에 들어가(`AbstractObjectManager.CreateObjectReflector`)
  조회가 이미 본다. 새 개체 탐색기의 Altibase 서버 확장 템플릿 이름(`NewObjectCommands.openExtensionTemplate`)은 이미 읽은 목록에서 고르고 조회하지 않는다.
- 바꾼 번들: `com.seizia.chromite.model`(`DBUtils`, `SQLTableColumnManager`), `com.seizia.chromite.ext.cubrid`(`CubridTableColumnManager`).

### 확인 (2026-12-11, 앱 변경 278)

전체 빌드(`-Pproduct-chromite-swing`) BUILD SUCCESS. 고치기 전·후 빌드를 시험용 `-data`·`-configuration`·`CHROMITE_DATA`로 띄우고 앱 안 시험 에이전트로
모델을 불렀다. PostgreSQL 17 임시 데이터베이스 `chr_278`(pgAgent 표 대역 `pgagent.pga_jobclass`·`pga_job`·`pga_jobstep`·`pga_schedule`, 작업 `chr_278_job`,
표 `public.chr_278_t`), MariaDB 11 임시 데이터베이스 `chr_278`(표 `chr_278_t`). 먼저 각 곳의 첫 이름(`column1`, `policy1`, `job1`, `step1`, `schedule1`,
MariaDB `Column1`)을 확인하고 그 이름의 개체를 만든 뒤 아래를 했다. 캐시는 매번 비웠다(연결을 새로 열거나 새로 고친 뒤와 같음).
"관리자"는 그 개체 관리자의 `createNewObject`(탐색기·테이블 디자이너가 부르는 길)다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 모든 이름에 "있음"을 답하는 조회, 취소된 진행 표시 | 20만 번 조회해도 끝나지 않음(시험 에이전트가 끊음) | 조회 1번 뒤 `DBInterruptedException` |
| 취소: PostgreSQL 열(`column1` 있음) | `column1`(이미 있는 이름), 관리자도 `column1` 개체와 명령 1개 | `DBInterruptedException`, 명령 0개 |
| 취소: PostgreSQL 정책(`policy1` 있음) | `policy1`(이미 있는 이름), 관리자도 같음 | `DBInterruptedException`, 명령 0개 |
| 취소: pgAgent 작업·단계·일정 | `job2`·`step2`·`schedule2`(조회 캐시는 취소돼도 질의함) | `DBInterruptedException`, 명령 0개 |
| 취소: MariaDB 열(`Column1` 있음) | `Column1`(이미 있는 이름), 관리자도 같음 | `DBInterruptedException`, 명령 0개 |
| 취소하지 않음: 위 여섯 곳(이름·관리자) | `column2`, `policy2`, `job2`, `step2`, `schedule2`, MariaDB `Column2` | 고치기 전과 같음 |

- 확인하지 못한 것: 실제 진행 창의 취소 단추(조회가 짧아 누를 틈이 없다. 같은 진행 표시를 취소된 채 넘겨 확인했다), 데이터 전송·스키마 비교의 취소 표시,
  SQL Server·Oracle 등 다른 열 관리자(같은 함수를 지나므로 코드로 판단). CUBRID는 시험 서버가 없어 빌드(컴파일)만 했고, 취소·보통 경우 모두 앱에서
  실행하지 못했다(이름 글과 반복은 고치기 전과 같아 보통 경우의 이름은 코드로 판단).
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 디자이너의 새 열(CUBRID 포함), 개체 탐색기의 새 열·새 정책(PostgreSQL)·pgAgent 새 작업·단계·일정,
  데이터 전송(새 테이블·새 열)과 스키마 비교 스크립트의 열 만들기(취소했을 때).

## 성공한 빈 읽기 (2026-12-12, 앱 변경 323)

앱 변경 274([swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md) S35 "없는 이름의 메타데이터 조회")에서 남긴 원인(`chromite/jdbc-cache-empty-read`).
사용자 결정(2026-12-12): 공용 캐시에서 고친다. 고치기 전 기준 `origin/command` 5c46466d9e.

- 증상: 빈 스키마·데이터베이스(또는 인덱스·제약 조건이 없는 스키마)에서 쿼리 창의 없는 이름에 마우스를 올리거나 Ctrl+클릭할 때마다 같은 목록 조회가
  다시 나갔다. 없는 이름 하나마다 PostgreSQL 빈 스키마 4개(열 2·제약 조건·인덱스), 인덱스·제약 조건이 없는 스키마 2개, MariaDB·MySQL 빈 데이터베이스 8개
  (`COLUMNS`·`STATISTICS` 4번씩), 테이블만 있는 데이터베이스 4개, Oracle 빈 스키마 2개(제약 조건·인덱스), 인덱스 없는 스키마 1개. 객체가 있는 스키마와
  SQL Server는 처음 한 번만 읽었다.
- 근본 원인: 목록 캐시 둘이 읽은 결과가 비면 읽었다는 표시를 남기지 않았다.
  1. `JDBCStructCache.loadChildren`(고치기 전 `JDBCStructCache.java:151-163`): 컨테이너 전체의 자식(테이블의 열)을 읽은 뒤 결과가 비면
     `childrenCached`를 두지 않았다. 빈 스키마에서는 테이블이 없으니 열도 없어 늘 비고, 다음 찾기가 다시 읽었다.
  2. `JDBCCompositeCache.loadObjects`(고치기 전 `JDBCCompositeCache.java:396`): 소유자 전체의 인덱스·제약 조건을 읽은 뒤 `parentObjectMap`이
     비면 전체 목록을 캐시에 두지 않아(`setCache`를 부르지 않아) `isFullyCached`가 거짓으로 남았다. 같은 모양이 `JDBCObjectWithParentCache.loadObjects`
     (고치기 전 `:285`, 일반 드라이버의 테이블 트리거)에 있었다.
  - 두 곳의 주석은 빈 결과가 "드라이버가 한꺼번에 읽기를 지원하지 않음"일 수 있다고 적었다(`[JDBC: SQLite]`). 그런데 지원하지 않음은 이미 따로 온다:
    드라이버가 거절하면 `JDBCUtils.isFeatureNotSupportedError`로 잡히고, 일반 드라이버의 인덱스 캐시처럼 한꺼번에 읽지 못하는 캐시는 `SQLException`을
    던진다. 빈 결과로 지원하지 않음을 알아보는 것은 빈 스키마를 "모름"으로 만드는 값이었다.
  - PostgreSQL 인덱스 캐시는 전체를 읽기 전에 제약 조건 캐시를 읽고(`PostgreSchema.IndexCache.loadObjects`), SQL Server·Oracle 외래 키 캐시도 다른 캐시를
    부른다. 이 재정의들은 공용 캐시를 부를 뿐 같은 조건을 되풀이하지 않아 드라이버 번들은 고치지 않았다.
- 고친 것(`com.seizia.chromite.model.jdbc`만):
  - `JDBCStructCache.loadChildren`: 컨테이너 전체를 읽은 읽기(`forObject == null`)는 결과가 비어도 `childrenCached`를 둔다. 읽은 것이 있을 때만 읽히지
    않은 객체에 빈 자식 목록을 주는 것은 그대로다(드라이버가 전체 읽기에서 자식을 주지 않으면 객체마다 따로 읽는 길이 남는다).
  - `JDBCCompositeCache.loadObjects`·`JDBCObjectWithParentCache.loadObjects`: 오류 없이 끝난 소유자 전체 읽기는 결과가 비어도 전체 목록이다.
    드라이버가 지원하지 않는다고 거절한 읽기(`isFeatureNotSupportedError`)만 기억하지 않는다.
  - 그대로인 것: 취소된 읽기는 표시를 두기 전에 돌아가고, 오류는 예외로 끝나 기억하지 않는다. 새로 고침·`clearCache`·다시 연결은 표시를 지워 다시 읽는다.
    `JDBCObjectCache.loadObjects`는 처음부터 빈 읽기를 기억했다(`mergeCache` → `setCache`).
- "목록 전체를 읽음"과 "이름 하나를 물음"의 차이: 이름 하나씩 묻는 캐시(`JDBCObjectLookupCache`, `JDBCStructLookupCache`)는 찾은 개체를 `cacheObject`로
  넣을 뿐 `isFullyCached`를 두지 않고, 없던 이름은 `missingNames`에만 둔다. 그래서 묻지 않은 이름에 "없음"을 답하지 않는다. 이번 변경은 목록 전체를 읽은
  읽기만 바꾼다. Oracle의 패키지 조회는 이름 하나씩 묻는 캐시라 새 이름마다 1개가 그대로 나간다.
- 같은 조건을 쓰는 캐시: `JDBCCompositeCache`를 쓰는 CUBRID·DB2·Exasol·일반·Hive·SQL Server(인덱스·고유 제약·외래 키)·MySQL/MariaDB(인덱스·고유 키·검사
  제약)·Oracle(제약 조건·외래 키·인덱스·테이블 트리거)·PostgreSQL(제약 조건·인덱스), `JDBCStructCache`를 쓰는 테이블·루틴 캐시(Altibase 복제, DB2, Exasol,
  일반, SQL Server, MySQL/MariaDB, Oracle, PostgreSQL·Redshift 외부 테이블, Vertica 프로젝션), `JDBCObjectWithParentCache`를 쓰는 일반 테이블 트리거.
  번들한 다섯 DB 밖의 드라이버도 같은 캐시를 지나므로 빈 소유자에서 같은 조회가 다시 나가지 않는다.
- 드라이버가 전체 읽기에서 오류 없이 빈 결과를 돌려주면서 실제로는 객체마다 읽어야 하는 경우, 지금은 그 빈 목록을 믿는다. 일반 드라이버는 전체 인덱스
  결과가 비면 캐시를 비우고 테이블마다 읽으므로(`GenericObjectContainer.cacheIndexes`) 이 경우에 들지 않는다.

### 확인 (2026-12-12, 앱 변경 323)

전체 빌드(`-Pproduct-chromite-swing`) BUILD SUCCESS. 고치기 전·후 빌드를 시험용 `-data`·`-configuration`·`CHROMITE_DATA`로 띄우고 앱 안 시험 에이전트로
쿼리 창의 마우스 올림·Ctrl+클릭, Object Explorer 펼치기, 자동완성을 불렀다. 조회 수는 쿼리 관리자 기록이다. 시험 스키마: 빈 것, 테이블 하나만 있는 것,
테이블·기본 키·외래 키·인덱스가 있는 것(PostgreSQL 17 스키마, MariaDB 11·MySQL 데이터베이스, SQL Server 2022 데이터베이스의 스키마, Oracle 사용자).

없는 이름 찾기의 조회 수(처음 / 두 번째 이름 / Ctrl+클릭 / 같은 Ctrl+클릭):

| DB | 빈 스키마 전 → 후 | 테이블만 전 → 후 | 객체 있음 전 → 후 |
|---|---|---|---|
| PostgreSQL | 10/4/4/4 → 9/0/0/0 | 7/2/2/2 → 7/0/0/0 | 8/0/0/0 → 8/0/0/0 |
| MariaDB | 15/8/8/8 → 9/0/0/0 | 10/4/4/4 → 7/0/0/0 | 7/0/0/0 → 7/0/0/0 |
| MySQL | 15/8/8/8 → 9/0/0/0 | 10/4/4/4 → 7/0/0/0 | 7/0/0/0 → 7/0/0/0 |
| SQL Server | 11/0/0/0 → 11/0/0/0 | 7/0/0/0 → 7/0/0/0 | 12/0/0/0 → 12/0/0/0 |
| Oracle | 15/3/3/2 → 15/1/1/0 | 11/2/2/1 → 11/1/1/0 | 11/1/1/0 → 11/1/1/0 |

- Oracle의 남은 1개는 이름 하나씩 묻는 패키지 조회다(위). 고친 뒤 빈 스키마의 테이블 캐시 자식, 제약 조건·인덱스 캐시가 "다 읽음"이다.
- Object Explorer(스키마 새로 고침, 빈·테이블만·객체 있음 스키마를 5단계까지 펼치기 두 번)와 자동완성(`SELECT * FROM 스키마.`, 열): 다섯 DB 모두 보이는 목록과
  제안이 전과 한 줄도 다르지 않고, 조회 수는 같거나 줄었다(예: PostgreSQL 빈 스키마 펼치기 8 → 7, Oracle 테이블만 32 → 29, MySQL 열 자동완성 3 → 1).
  인덱스·키·트리거가 없는 테이블의 그 폴더는 전처럼 비어 보인다.
- 빈 스키마의 첫 테이블(빈 스키마와 테이블만 있는 스키마에서 같은 것을 함, 다섯 DB 모두 같은 결과, 전과 후 같음):

| 만든 방법 | 만든 뒤 탐색기 | 자동완성 | Ctrl+클릭 | 새로 고침 뒤 |
|---|---|---|---|---|
| 쿼리 창에서 친 `CREATE TABLE` | 보임 | 보임 | 찾음 | 모두 찾음 |
| 테이블 디자이너 | 보임 | 보임 | "찾지 못했습니다"(만들기 전에 그 이름을 물어 없다고 기억한 이름) | 모두 찾음 |

  쿼리 창의 `CREATE TABLE`은 실행 뒤 그 스키마를 새로 고쳐 바로 보인다. 디자이너의 Ctrl+클릭은 만들기 전에 물은 이름의 "없음" 기억(`missingNames`) 때문이며
  고치기 전에도, 객체가 있는 스키마에서도 같다.
- 다시 연결: PostgreSQL·MariaDB에서 다시 연결하면 캐시 표시가 지워지고, 다음 찾기가 목록을 한 번 다시 읽은 뒤(9개) 다음 이름은 0개였다.
- 확인하지 못한 것: 드라이버가 지원하지 않는다고 거절하는 전체 읽기(SQLite 등, 번들 다섯 DB에는 없음)와 번들 밖 드라이버는 코드로만 판단했다.
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 JDBC 드라이버의 Object Explorer 테이블·열·인덱스·제약 조건·외래 키·트리거 목록, 자동완성,
  마우스 올림·Ctrl+클릭 이름 찾기, 테이블 디자이너가 읽는 열·키 목록, 스키마 비교·데이터 전송이 읽는 목록.

## 일반 드라이버의 프로시저·패키지 목록 (2026-12-15, 앱 변경 361)

`GenericObjectContainer`의 프로시저·패키지 목록은 메타 모델이 덧붙이는 목록이라, 같은 컨테이너의 폴더 여럿을 저마다의 스레드가 함께 읽으면
여러 번 읽혀 같은 객체가 겹쳤다. 읽었는지를 따로 둔 표시로 알고 잠금 안에서 다시 보도록 고쳤다. 원인, 같은 원인에 드는 드라이버와 기능,
확인은 [altibase.md](altibase.md) "루틴 폴더의 겹친 읽기"에 있다.

## SQL Server 사용자 정의 형식 열과 일반 SQL Server 모델의 소스 (2026-12-20, 결함 539)

결함 536에서 찾은 두 가지(`chromite/defect-539-mssql-alias-type-generic-source`). 시험: SQL Server 2022, 사설 작업 공간·설정·데이터 폴더의 앱 사본,
앱 안 시험 에이전트. 시험 DB에는 스키마 `s539`의 별칭 형식(varchar·decimal·datetime2·varbinary·image 바탕)과 테이블 형식, dbo의 별칭 형식 `code`와
`s539.phone`과 이름이 같은 `dbo.phone`, 그 형식들을 쓰는 두 스키마의 테이블·뷰·루틴·트리거를 두었다.

### SQL Server 사용자 정의 형식 열

- 증상: 별칭 형식 열의 DDL(DDL 탭, Generate SQL ▸ DDL, 스키마 DDL, 테이블 형식 DDL)이 `phone phone COLLATE … NULL`처럼 형식을 스키마 없이 쓰고
  문자형 바탕이면 `COLLATE`를 붙였다. 형식이 있는 빈 DB에서도 452("COLLATE clause cannot be used on user-defined data types")로, `COLLATE`가 없는
  열은 2715로 실패했다. 테이블 디자이너의 열 추가(`ALTER TABLE … ADD`)와 변경(`ALTER COLUMN`)도 같았고, `s539.phone`을 고른 새 열은 오류 없이
  `dbo.phone`(char(8)) 열이 되었다. 형식 자체의 DDL `CREATE TYPE phone`은 dbo에 형식을 만들었고, `s539.phone` 삭제 스크립트 `DROP TYPE phone`은
  `dbo.phone`을 지웠다.
- 원인: 사용자 정의 형식은 DB의 형식 목록(`SQLServerDatabase` `DataTypeCache`)이 DB를 소유자로 만든다. `SQLServerDataType.getFullyQualifiedName`은
  소유자가 스키마일 때만 이름을 한정했으므로 늘 이름만 돌려주었고, 열 형식(`getTypeName`), 형식 DDL, 테이블 형식의 `CREATE TYPE`, `DROP TYPE`이
  모두 이 이름을 쓴다. SQL Server는 한정하지 않은 형식 이름을 기본 스키마(dbo)에서만 찾는다. `COLLATE`는 `SQLServerTableColumnManager.isCollatableType`이
  별칭 형식을 바탕 형식으로 판단해 붙였다.
- 고친 것: 형식 목록이 형식마다 스키마 이름(`sys.schemas`)을 함께 읽고, 사용자 정의 형식(별칭·테이블·CLR)의 SQL 이름은 `스키마.형식`이다.
  형식 이름에는 접두어가 하나만 올 수 있어 DB는 넣지 않는다. 화면에 보이는 이름(UI 문맥)은 전처럼 형식 이름만이다. 스키마 이름을 탐색기의 스키마
  목록에서 찾지 않는 것은, 그 목록이 필터나 "모든 스키마 보이기" 끔(개체가 있는 스키마만)으로 형식의 스키마를 빼놓을 수 있기 때문이다. 사용자 정의
  형식의 열에는 `COLLATE`를 붙이지 않는다(그 열의 정렬 규칙은 서버가 정한다).
- 길이·정밀도: 열의 형식 수식어는 방언(`SQLServerDialectBase.getColumnTypeModifiers`)이 시스템 형식 이름으로만 붙이므로, 스키마가 붙은 이름에는
  붙지 않는다. decimal·datetime2·varbinary·nvarchar 바탕 형식과 형식을 바꾼 열(nvarchar(40) → `s539.phone`, datetime2(3) → `s539.amount`)에서 확인했다.
- 같은 원인: 루틴 매개변수 형식도 같은 이름을 쓰므로 SQL 생성 ▸ CALL의 `DECLARE @a amount`가 `DECLARE @a s539.amount`가 되었다. CLR 사용자 형식은
  같은 경로를 지나지만 시험하지 못했다(어셈블리를 올리려면 서버 설정을 바꿔야 한다).
- 확인(만든 글을 앱의 스크립트 파서로 새로 만든 DB에 실행): 테이블 두 개의 DDL 탭·Generate SQL(테이블+뷰), dbo 스키마 DDL, 테이블 형식 DDL은 형식만
  있는 DB에서 고치기 전 실패 1·1·4·2·1, 고친 뒤 0. 열마다 형식·길이·정밀도·NULL 허용·정렬 규칙이 원본과 같다. 형식 DDL은 스키마만 있는 DB에서
  `s539.phone`·`s539.amount`를 만든다(고치기 전 `dbo.phone`·`dbo.amount`). 삭제 스크립트는 `s539.phone`을 지운다(고치기 전 `dbo.phone`). 디자이너 열 추가
  스크립트 실패 1 → 0이고 `Column1`이 `s539.phone`이다. 변경 스크립트는 실패 4 → 1이며 남은 하나는 datetime2 열을 decimal 형식으로 바꿀 수 없다는
  SQL Server의 거절(206)이다. 이 밖의 DDL 글(뷰, 루틴, 트리거)은 고치기 전과 바이트까지 같다. 연결을 끊었다 다시 잇고 새로 고친 뒤에도 같다.

### 일반 SQL Server 모델의 소스

- 증상: 일반(Generic) 공급자로 연 SQL Server(공급자의 `mssql_jdbc_legacy` 항목, 예전 MS·jTDS 드라이버)에서 뷰·프로시저·함수·트리거의 DDL이 모두
  "The value is not set for the parameter number 1"이었고, 뷰를 여럿 고른 Generate SQL은 오류 창이었다.
- 원인: `SQLServerMetaModel.extractSource`는 개체가 `SQLServerObject`일 때만 SQL Server 질의를 썼다. 이 모델의 개체(`GenericView`·`GenericProcedure`·
  `GenericTableBase`의 하위 클래스)는 `SQLServerObject`가 아니어서 늘 매개 변수 둘의 `syscomments` 질의로 갔고, 매개 변수는 Sybase에서만 넣었다.
  `getProcedureDDL`의 `SQLServerObject` 분기도 같은 까닭으로 닿지 않았다.
- 고친 것: SQL Server 2005 이상은 전용 드라이버처럼 `sys.sql_modules`에서 읽되, 개체 id가 없으므로 `sys.objects`·`sys.schemas`로 스키마·이름을 찾는다.
  `syscomments`의 `user_name(uid)`는 스키마를 사용자로 찾으므로 사용자가 없는 스키마(`s539`)를 찾지 못한다. 세 질의 모두 스키마·이름 매개 변수를 받고
  늘 넣는다. 닿지 않던 두 분기와 쓰지 않게 된 `extractSource`의 개체 매개 변수를 지웠다. Sybase·SAP IQ 질의는 그대로다.
- 확인: 뷰 2·프로시저 2·함수 2(스칼라, 인라인 테이블)·트리거 2의 DDL 탭이 고치기 전 모두 오류, 고친 뒤 전용 드라이버와 같은 글이다. 뷰 두 개의
  Generate SQL도 글이 나온다. 연결을 끊었다 다시 이은 뒤에도 같다. jTDS·Sybase는 시험하지 못했다(드라이버를 내려받지 않음).

## 일반 SQL Server 모델의 사용자 정의 형식 열 (2026-12-20, 결함 547)

결함 539에서 찾은 것(`chromite/defect-547-mssql-type-names`). 시험: SQL Server 2022, 일반 공급자의 SQL Server 연결(예전 MS 드라이버 항목)과 전용
드라이버 연결, 사설 작업 공간·설정·데이터 폴더의 앱 사본, 앱 안 시험 에이전트. 시험 DB에는 `dbo.phone`(char(8))과 `sales.phone`(varchar(20)),
`sales.amount`, `dbo.code`, 그 형식을 쓰는 테이블 두 개와 사용자 정의 형식이 없는 테이블 하나를 두었다.

- 증상: 일반 모델의 테이블 DDL(DDL 탭, Generate SQL ▸ DDL)이 별칭 형식을 `phone`, `amount`처럼 스키마 없이 썼다. 형식만 있는 빈 DB에서
  `amount`(sales)는 2715로 실패했고, `sales` 스키마의 테이블에서도 `phone`은 오류 없이 `dbo.phone`(char(8)) 열이 되었다.
- 원인: 이 모델은 열을 JDBC `getColumns`(SQL Server `sp_columns_100`)로 읽는다. 그 `TYPE_NAME`은 형식 이름뿐이고 `SS_UDT_SCHEMA_NAME`은 CLR
  형식에만 값이 있다. 열 관리자는 이 이름을 그대로 썼다.
- 고친 것: SQL Server 2005 이상에서 테이블 열의 형식이 서버의 시스템 형식(`sys.types`의 `is_user_defined = 0`, 데이터 소스마다 한 번 읽음)이
  아니면 그 열의 형식 스키마를 `sys.columns`·`sys.types`·`sys.schemas`에서 읽어 열에 둔다. SQL Server는 시스템 형식 이름으로 사용자 형식을 만들지
  못하므로(219) 이 판단으로 빠지는 사용자 형식은 없고, 사용자 정의 형식이 없는 테이블은 더 읽지 않는다. DDL의 형식(열 관리자)만 `스키마.형식`을
  쓰고 길이·정밀도는 붙이지 않는다(별칭 형식의 정의에 있다). 형식 이름은 읽은 그대로 쓴다. 이 모델의 방언은 드라이버의 형식 목록(사용자 형식 포함)을
  한 번 읽은 뒤부터 그 이름을 형식 키워드로 보아 따옴표를 붙이기 때문이다(아래 "남긴 것"). 열의 형식 이름 속성과 화면(열 목록, 탐색기)은
  전용 드라이버처럼 이름만 보인다. 디자이너에서 형식 이름을 바꾸면 쓴 그대로 쓴다. 뷰, Sybase, SQL Server 2000은 전과 같다.
- 확인(만든 글을 앱의 스크립트 파서로 형식만 있는 빈 DB에 실행): DDL 탭 `sales.contact`·`dbo.orders`와 Generate SQL(테이블 세 개)이 고치기 전
  실패 1·1·3, 고친 뒤 0·0·1이다. 남은 하나는 형식과 관계없는 `sales.plain`의 `nvarchar(max)`가 `nvarchar(8000)`으로 쓰인 2717이며 고치기 전과 같은
  글이다. 실행 뒤 열마다 원본과 같은 스키마의 형식(`sales.phone`, `dbo.phone`, `sales.amount`, `dbo.code`)이다. 사용자 정의 형식이 없는 테이블의
  DDL, 전용 드라이버의 DDL, Schema Compare 결과와 스크립트는 고치기 전과 바이트까지 같다. 연결을 끊었다 다시 잇고, 테이블과 데이터베이스를
  새로 고친 뒤에도 같다.

## 일반 SQL Server 모델의 열 길이와 정렬 규칙 (2026-12-20, 결함 551)

결함 547에서 찾은 것(`chromite/defect-551-generic-mssql-column-types`). 시험 환경은 결함 547과 같다. 시험 DB에는 `(max)` 열, 길이 8000·4000 열,
기본값이 아닌 정렬 규칙(`Korean_Wansung_CI_AS`, `Latin1_General_BIN2`, `sysname` 포함)의 열, 거의 모든 시스템 형식의 열을 가진 테이블과 기본
정렬 규칙이 `Korean_Wansung_CI_AS`인 DB 하나를 두었다.

- 증상 1: 일반 모델의 테이블 DDL이 `nvarchar(max)`·`varchar(max)`·`varbinary(max)`를 `(8000)`으로 썼다. `nvarchar(8000)`은 2717로 실패하고,
  `varchar(8000)`·`varbinary(8000)`은 오류 없이 길이가 줄어든다. 전용 드라이버는 반대로 `varchar(8000)`·`varbinary(8000)` 열을 `(MAX)`로 썼다.
- 원인 1: `SQLServerDialectBase.getColumnTypeModifiers`(고치기 전 `:259-260`)가 길이 `-1`이거나 최대 길이(8000) 이상이면 `(MAX)`로 보았고,
  `(MAX)`는 전용 데이터 소스(`SQLServerDataSource`)에만 썼다. 일반 모델의 열 길이는 JDBC `getColumns`의 `COLUMN_SIZE`라 `(max)` 열이
  `2147483647`이다. 그래서 일반 모델은 `(8000)`을 쓰고, 두 모델 모두 길이가 정확히 8000인 열도 `(MAX)`로 썼다.
- 고친 것 1: 8000보다 긴 길이(카탈로그의 `-1`, JDBC의 가장 큰 정수)만 `(MAX)`이고, 일반 공급자에서도 드라이버가 SQL Server이고 서버가 2005
  이상이면 `(MAX)`를 쓴다(`SQLServerUtils.isDriverSqlServer`). Sybase와 SQL Server 2000은 전처럼 최대 길이를 쓴다(`(max)`가 없다).
  같은 메서드를 쓰는 별칭 형식 DDL(`CREATE TYPE … FROM varchar(8000)`)과 SQL 생성 ▸ CALL의 형식 주석도 8000을 8000으로 쓴다.
- 증상 2: 일반 모델의 테이블 DDL에 `COLLATE`가 없어, 실행하면 기본값이 아닌 정렬 규칙의 열이 데이터베이스 기본 정렬 규칙이 되었다.
- 원인 2: JDBC 열 메타데이터에 정렬 규칙이 없고, 열 관리자(`SQLServerGenericTableColumnManager`)에 `COLLATE`를 쓰는 부분이 없었다.
- 고친 것 2: 테이블 DDL을 쓸 때 그 테이블의 열 중 정렬 규칙이 데이터베이스 기본값과 다른 열을 `sys.columns`에서 한 번 읽어 두고(새로 고치면 다시 읽음),
  형식 다음에 `COLLATE`를 쓴다. 기본값과 같은 열은 쓰지 않는다. 전용 드라이버는 정렬 규칙이 있는 모든 열에 쓰지만, 일반 모델은 기본값인 열의 DDL을
  고치기 전과 같게 두려고 다른 열만 쓴다. `COLLATE` 없이 실행한 열은 대상 DB의 기본값이 되므로, 원본과 기본값이 같은 DB에서는 결과가 같다.
  사용자 정의 형식의 열은 쓰지 않는다(452, 결함 539). 디자이너에서 형식 이름을 바꾼 열, 새 열은 쓰지 않는다(447). 정렬 규칙을 읽지 못하면 열 선언을
  멈춘다(`ColumnsReadException`, 전용 드라이버의 IDENTITY와 같은 방식). 뷰, Sybase, SQL Server 2000은 읽지 않는다.
- 3번(루틴 매개변수의 사용자 정의 형식): 일반 모델의 루틴 DDL은 `sys.sql_modules`의 원본 글이라(결함 539) `@a sales.phone`처럼 쓴 그대로다.
  SQL 생성 ▸ CALL은 이 모델에서 형식을 쓰지 않는다(`SELECT * FROM [sales].[p_types](:_a, :_c)`). 매개변수에서 만드는 글이 없어 고치지 않았다.
  매개변수 탭의 형식 이름은 `phone`처럼 이름만 보였다(결함 558에서 고침, 아래 "일반 SQL Server 모델의 루틴 종류와 매개변수").
- 확인(만든 글을 앱의 스크립트 파서로 빈 DB에 실행하고 카탈로그를 원본과 비교): 일반 모델의 DDL 탭 네 테이블·Generate SQL(테이블 여섯 개)·기본
  정렬 규칙이 다른 DB의 테이블이 고치기 전 실패 3·3·1(모두 2717), 고친 뒤 0·0·0이다. 고친 뒤 길이(`-1`, 8000)와 정렬 규칙은 원본과 같다.
  남은 차이는 `nchar(n)`이 `nchar`(길이 1)로 쓰이는 것 하나였다(결함 556에서 고침, 아래 "일반 SQL Server 모델의 nchar 길이"). 전용 드라이버의 DDL은 길이 8000인 열만 바뀌었고
  실행 결과가 원본과 같다(고치기 전에는 그 열이 `-1`). 기본 정렬 규칙만 있는 테이블의 DDL, 루틴 DDL, 일반 모델의 CALL 글은 고치기 전과 같다
  (제약 이름만 다시 만든 것이라 다름). 정렬 규칙을 바꾼 뒤 테이블을 새로 고치면 새 값을 쓰고, 연결을 끊었다 다시 이어도 같다.

## Oracle 시퀀스 DDL의 START WITH와 테이블 DDL의 외래 키 (2026-12-20, 결함 555)

결함 553(Oracle 스키마 DDL)에서 찾은 두 가지(`chromite/defect-555-oracle-sequence-start-fk-option`, `ext.oracle`만). 시험 서버는 Oracle 26ai Free
23.26, 시험용 스키마 `CHR_555`(시퀀스 여덟, 외래 키 테이블 넷)와 빈 스키마 `CHR_555B`다.

### Oracle 시퀀스 DDL의 START WITH

- 증상: 시퀀스의 DDL(DDL 탭, Generate SQL ▸ DDL, 스키마 DDL, Agent의 DDL 도구, Schema Compare가 만드는 새 시퀀스)에 `START WITH`가 없었다. 그 DDL로
  다시 만든 시퀀스는 처음 값(MINVALUE, 내림차순은 MAXVALUE)에서 시작해, 데이터를 옮긴 뒤 시퀀스로 넣는 행이 키 중복(ORA-00001)으로 실패했다.
- 원인: `OracleSequence.buildStatement`(고치기 전 `:213-233`)가 `START WITH`를 쓰지 않았다(upstream도 같음). 모델은 `ALL_SEQUENCES.LAST_NUMBER`를
  읽어 두지만(Value 속성) DDL에 쓰지 않았다. 또 `getObjectDefinitionText`(고치기 전 `:288-293`)가 처음 만든 글을 객체에 두고 다시 썼다.
- Oracle의 답: `DBMS_METADATA.GET_DDL('SEQUENCE')`는 모든 시퀀스에 `START WITH <LAST_NUMBER>`를 쓴다(딕셔너리에 처음 `START WITH`는 없다).
  `LAST_NUMBER`는 아직 내지 않은 값이다(캐시를 쓰면 캐시에 받아 둔 값들 다음: `CACHE 30`인 시퀀스에서 세 번 쓴 뒤 1150). 다 쓴 `NOCYCLE` 시퀀스는
  `MAXVALUE 3 START WITH 4`인데 23.26은 이 문장을 받고 그 시퀀스는 원본처럼 ORA-08004를 낸다.
- 고친 것: 데이터베이스에 있는 시퀀스의 CREATE 글에 `START WITH <LAST_NUMBER>`를 `MAXVALUE` 다음에 쓴다(다른 절의 글과 순서는 그대로). 시퀀스는 쓸 때마다
  값이 바뀌므로 정의를 만들 때마다 같은 딕셔너리 뷰(연결 설정 "항상 DBA 뷰 사용"이면 `DBA_SEQUENCES`)에서 `LAST_NUMBER`를 다시 읽고 Value 속성도 그 값이 된다.
  글을 두지 않는다. 시퀀스가 지워졌으면 "Sequence … not found" 오류다. 새 시퀀스(관리자의 만들기)는 마지막 값이 없어 전처럼 `START WITH`를 쓰지 않는다.
  IDENTITY 열의 시스템 시퀀스(`ISEQ$$_n`)의 DDL 탭도 같은 절을 쓴다(그 시퀀스는 열이 만들고, Schema Compare는 비교하지 않는다). 테이블 DDL의
  IDENTITY 절(`DBMS_METADATA`)은 바뀌지 않는다.
- 확인: 시퀀스 여덟(`CACHE`·`CYCLE`·`ORDER`, 내림차순, 다 쓴 것, 쓰지 않은 것, `SCALE EXTEND`, `KEEP`, `SESSION`)의 `START WITH`가 `DBMS_METADATA`의 값과
  모두 같았다. 다른 절의 글은 고치기 전과 같다. Generate SQL ▸ DDL(시퀀스와 테이블)과 Schema Compare 스크립트를 `CHR_555B`에서 실행하면 고치기 전후 모두
  오류 0이고, 고치기 전에는 시퀀스 여덟의 `LAST_NUMBER`가 처음 값(1, 10, 100)이라 원본 행을 넣은 뒤 `SEQ_PLAIN.NEXTVAL`이 ORA-00001, 고친 뒤에는
  여덟 모두 원본과 같고 그 행이 들어갔다(`ID` 6). 다른 세션이 `NEXTVAL`을 세 번 쓴 뒤 새로 고치지 않고 연 DDL 탭은 `START WITH 9`였다. 지운 시퀀스의
  DDL 탭은 "Sequence CHR_555.SEQ_NEW not found"였다. 끊고 다시 연결한 뒤에도 같다.

### Oracle 테이블 DDL의 외래 키 옵션 기본값

- 증상: 옵션 없이 부르는 Oracle 테이블 DDL에 외래 키가 없었다. Schema Compare의 DDL 창(`SchemaComparePanel.readDdl`), 스크립트의 키 이름 판단
  (`SchemaComparer.readDefinition`), 옵션을 넘기는 스키마 DDL(Agent의 DDL 도구가 스키마에 쓰는 옵션: 안의 개체·주석만)이다. 그래서 Schema Compare
  스크립트는 외래 키를 이름 없이 만들어 대상이 `SYS_C…`를 붙였고, Agent의 스키마 DDL에는 외래 키가 하나도 없었다.
- 원인: `OracleUtils.getDDL`이 `OPTION_DDL_SEPARATE_FOREIGN_KEYS_STATEMENTS`를 두 곳에서 다른 기본값으로 읽었다. `CREATE TABLE` 안에 넣을지
  (`DBMS_METADATA`의 `REF_CONSTRAINTS`, `:183`)는 기본 true(따로 씀, 안에 넣지 않음)로, 뒤에 따로 쓸지(고치기 전 `:219`)는 기본 false로. 옵션이 없으면
  두 곳 모두 쓰지 않았다(upstream도 같음). 옵션의 기본값은 따로 쓰는 것이다: SQL 생성기(`SQLGenerator.useSeparateForeignKeys = true`)와
  `DBStructUtils.generateTableListDDL`(`getOption(…, true)`)이 그렇게 읽는다. 다른 드라이버는 이 옵션을 읽지 않는다(grep).
- 고친 것: 따로 쓰는 곳도 기본 true로 읽는다. 옵션이 없으면 테이블 다음에 `ALTER TABLE … ADD CONSTRAINT … FOREIGN KEY`가 온다(옵션을 true로 주는 DDL 탭,
  Generate SQL과 같은 글). 옵션을 false로 주면 전처럼 `CREATE TABLE` 안에 쓴다. 모델 번들(`DBPScriptObject`)은 바꾸지 않았다.
- 호출하는 곳별 결과(고치기 전 → 고친 뒤):

  | 호출 | 옵션 | 결과 |
  |---|---|---|
  | DDL 탭, View DDL, Generate SQL ▸ DDL(`SQLGeneratorDDL`) | 따로 씀 true | 외래 키 있음, 전후 같은 글 |
  | Schema Compare DDL 창 | 없음 | 외래 키 없음 → 있음 |
  | Schema Compare 스크립트(키 이름) | 없음 | 외래 키 `SYS_C…`로 만들어짐 → 원본 이름(`T_CHILD_PARENT_FK` 등) |
  | Agent의 DDL 도구, 테이블 | 테이블 관리자의 DDL(`DBStructUtils.generateTableDDL`) | `OracleUtils.getDDL`을 부르지 않음, 전후 같은 글(외래 키 안에 있음) |
  | Agent의 DDL 도구, 스키마(`OracleSchema`) | 안의 개체·주석만 | 외래 키 없음 → 테이블마다 뒤에 있음 |
  | 데이터 옮기기의 대상 테이블(`DatabaseTransferUtils.generateTargetTableDDL`) | 테이블 관리자 | `OracleUtils.getDDL`을 부르지 않음 |
  | `PostgreTablePartition` | false | Oracle과 무관 |

- 확인: 위 표의 글을 고치기 전후 앱에서 읽어 비교했다. Schema Compare(`CHR_555` → 빈 `CHR_555B`) 스크립트를 실행하면 전후 모두 오류 0이고 외래 키 이름이
  `SYS_C…` → 원본 이름이었다. Agent의 스키마 DDL은 확인한 기준 커밋(결함 553 전)의 스키마 DDL이 테이블을 이름 순서로 써서, 부모 테이블보다 앞에 오는
  테이블의 외래 키 둘이 ORA-00942였다(고치기 전에는 외래 키가 없어 오류도 없었다). 테이블을 외래 키 순서로 쓰는 것은 스키마 DDL의 일이다(결함 553). 같은 테이블 글을
  부모 먼저 실행한 Generate SQL ▸ DDL은 오류 0이고 외래 키 셋이 모두 걸렸다(ORA-02291로 확인).

## 일반 SQL Server 모델의 nchar 길이 (2026-12-20, 결함 556)

결함 551에서 찾은 것(`chromite/defect-556-mssql-types-view-comment`). SQL Server 2022, 일반 공급자(드라이버 `mssql_jdbc_legacy`)와 전용 드라이버.

- 증상: 일반 모델의 테이블 DDL과 Generate SQL이 `nchar(10)`·`nchar(4000)` 열을 `nchar`로 썼다. 실행하면 오류 없이 한 글자(2바이트) 열이 된다.
- 원인: JDBC 형식 번호의 데이터 종류(`JDBCUtils.getDataKindByTypeID`, model.jdbc)에 `NCHAR`(-15)가 없어 UNKNOWN이다. 열 DDL의 길이는
  `SQLServerDialectBase.getColumnTypeModifiers`가 STRING·BINARY 종류에만 쓰고, 그 종류는 열 관리자(`SQLTableColumnManager.DataTypeModifier`)가
  데이터 소스 형식 목록의 형식(`GenericDataType.getDataKind`)에서 정한다. 열 자체의 종류(`resolveDataKind`)도 UNKNOWN이었다.
- 고친 것: 일반 SQL Server 메타 모델이 드라이버 형식 목록을 `SQLServerGenericDataType`으로 만들고(`SQLServerMetaModel.createDataTypeCache`), 이 형식과
  데이터 소스의 `resolveDataKind`가 같은 규칙으로 `NCHAR`를 STRING으로 본다. 형식 목록에 없는 `nchar` 위의 별칭 형식 열도 STRING이다. 전용
  드라이버의 `nchar`도 STRING이다. model.jdbc는 모든 일반 드라이버가 쓰므로 고치지 않았다(아래 "남긴 것").
- `datetimeoffset`(-155)과 `sql_variant`(-150)는 UNKNOWN으로 둔다. DDL 글은 이미 맞고(`datetimeoffset(3)`은 형식 이름으로 정함), `sql_variant`를
  STRING으로 보면 `getColumnTypeModifiers`가 `sql_variant(8016)`을 쓴다. 값을 읽는 방식이 바뀌는 변경이기도 하다.
- 확인(앱 안 시험 코드, 만든 글을 앱의 스크립트 파서로 빈 DB에 실행하고 카탈로그를 원본과 비교): 고친 뒤 일반 모델의 nchar 열 세 개와 `nchar(5)`
  위의 별칭 형식 열이 STRING이고, DDL 탭과 Generate SQL이 `nchar(10)`·`nchar(1)`·`nchar(4000)`이다. 실행 오류 0, 카탈로그 차이 0(고치기 전에는
  nchar 열 두 개의 길이가 달랐다). 다른 줄과 전용 드라이버의 DDL은 고치기 전과 같다(제약 이름만 다시 만든 것이라 다름).
- 일반 모델의 프로시저 매개변수 `nchar(8)`은 고치기 전 `nchar`, 고친 뒤 `nchar(16)`으로 보였다. `nvarchar(12)`가 `nvarchar(24)`로 보이는 것과
  같은 원인이다(결함 558에서 고침, 아래 "일반 SQL Server 모델의 루틴 종류와 매개변수").

## SQL Server 형식 목록에 없는 형식 (2026-12-20, 결함 556)

전용 드라이버(`SQLServerDataSource`, `SQLServerDatabase`, `SQLServerDataType`, `SQLServerProcedureParameter`).

- 증상 1: CLR 형식의 DDL이 `CREATE TYPE s.point FROM 240;`이었다. 실행하면 102 오류다.
- 증상 2: 형식 목록을 읽은 뒤 만든 별칭 형식의 열과 루틴 매개변수가 새로 고쳐도 형식 이름 `259`로 보였고, 테이블 DDL이 `c_late 259 NULL`이었다.
- 원인: `SQLServerDataSource.getSystemDataType`이 시스템 형식이 아닌 번호에 그 번호를 이름으로 한 형식을 만들어 시스템 형식 목록에 넣었다.
  CLR 형식의 바탕 번호 240은 시스템 형식이 아니라 `FROM 240`이 되었고, 데이터베이스의 사용자 형식 목록에 없는 번호(259)도 이 형식을 받았다.
  만든 형식은 데이터 소스를 다시 열 때까지 남아 `getLocalDataTypes`(확장 속성 값 형식 목록 등)에도 보였다.
- 고친 것:
  - `getSystemDataType`은 서버의 시스템 형식만 돌려주고, 없으면 null이다. 형식을 지어내지 않는다.
  - `SQLServerDatabase.getDataTypeByUserTypeId`: 사용자 형식 목록, 시스템 형식 순서로 찾고, 없으면 그 번호의 형식 하나만 목록과 같은 쿼리(`user_type_id`
    조건을 더함)로 읽어 목록에 더한다. 그래도 없으면 null이고, 테이블 열(전과 같음)과 루틴 매개변수(새로)는 `Data type 'n' not found`로 멈춘다.
  - CLR 형식의 DDL은 `sys.assembly_types`·`sys.assemblies`에서 어셈블리와 클래스를 읽어 `CREATE TYPE 스키마.이름 EXTERNAL NAME 어셈블리.[클래스]`로
    쓴다. 읽지 못하면 그렇다는 주석 한 줄이다. CLR 형식의 데이터 종류는 전과 같이 OBJECT다. 별칭 형식의 바탕 형식을 찾지 못하면 DDL이 오류로
    멈춘다(전에는 `FROM 번호`).
- 확인:
  - CLR: 서버 설정(`clr enabled`)은 바꾸지 않았다. 시험 DB 하나에만 `TRUSTWORTHY ON`을 두고 SAFE 어셈블리와 CLR 형식을 만들었다(CLR 코드는 실행되지
    않음). DDL 탭이 `CREATE TYPE s556.point EXTERNAL NAME chr556_asm.[Chr556.Types.Chr556Point];`이고, 어셈블리만 있는 빈 DB에 실행하면 오류 0,
    카탈로그(어셈블리·클래스) 차이 0이다. 고치기 전 같은 실행은 102 오류였다.
  - 나중에 만든 형식: 앱이 형식 목록·테이블·프로시저를 읽은 뒤 앱 밖에서 형식 `s556.late`(`varchar(12)`)와 그 형식의 열·매개변수를 만들고 테이블과
    프로시저를 새로 고쳤다. 열 탭의 형식 `late`(길이 12), 매개변수 탭의 형식 `late`(`s556.late`, 길이 12), 테이블 DDL `c_late s556.late NULL`이고,
    형식 목록에 `late`가 더해졌다. `getLocalDataTypes`에 번호 이름이 없다. 고치기 전에는 모두 `259`였다.

## Oracle 시퀀스 DDL의 KEEP·SCALE·SESSION (2026-12-20, 결함 557)

결함 555에서 찾은 것(`chromite/defect-557-oracle-sequence-18c-clauses`, `ext.oracle`만). 시험 서버는 Oracle 26ai Free 23.26, 시험용 스키마
`CHR_557`(절 조합마다 시퀀스 하나, IDENTITY 열 테이블 하나)과 빈 스키마 `CHR_557B`다.

- 증상: 시퀀스의 DDL(DDL 탭, Generate SQL ▸ DDL, 스키마 DDL, Agent의 DDL 도구, Schema Compare가 만드는 새 시퀀스)에 `KEEP`, `SCALE`(`EXTEND`),
  `SESSION`이 없었다. 그 DDL로 다시 만든 시퀀스는 모두 `NOKEEP`·`NOSCALE`·`GLOBAL`이 되어, `SCALE` 시퀀스는 인스턴스·세션 번호가 붙지 않은 작은 값을,
  `SESSION` 시퀀스는 세션 사이에 이어지는 값을 냈다(고치기 전 스키마 DDL을 `CHR_557B`에서 실행: `SEQ_SCALE_EXT`의 `NEXTVAL`이 원본
  `101228000…0008`(34자리)에 `27`, 두 번째 세션의 `SEQ_SESS`가 원본 30에 31).
- 원인: `OracleSequence`가 `ALL_SEQUENCES`의 `KEEP_VALUE`·`SCALE_FLAG`·`EXTEND_FLAG`·`SESSION_FLAG`를 읽지 않았고 `buildStatement`가 그 절을 쓰지
  않았다(upstream도 같음). 목록 쿼리(`OracleSchema.SequenceCache`)는 `s.*`라 열은 이미 읽혀 있었다.
- Oracle의 답: `DBMS_METADATA.GET_DDL('SEQUENCE')`의 스타일시트(`kuseq`)는 `ORDER`·`CYCLE` 다음에 `KEEP`/`NOKEEP`(12.1 이상),
  `SCALE EXTEND`/`SCALE NOEXTEND`/`NOSCALE`(12.2 이상), `SESSION`/`GLOBAL`(12.1 이상)을 늘 쓴다. `EXTEND`는 `SCALE` 다음에만 온다
  (`NOSCALE EXTEND`는 ORA-64600). `SHARD`는 `INCLUDE_SHARDING_CLAUSES`를 켤 때만 쓰고, 샤딩 DDL이 꺼진 데이터베이스는 `SHARD`·`NOSHARD`를 모두
  ORA-02511로 거절한다. 23.26의 `ALL_SEQUENCES`에 새 열은 없다(`SHARDED_FLAG`까지 14열).
- 고친 것:
  - 목록 행에 열이 있을 때만 네 값을 읽는다(결과 집합의 메타데이터로 확인). 열이 없는 서버에서는 값이 없고 절도 쓰지 않으므로 옛 서버의 DDL은 전과 같다
    (11g의 열만 읽은 행은 전과 같은 글, 12.1의 열만 읽은 행은 `KEEP`·`SESSION`만 더해짐을 앱 안에서 확인).
  - CREATE 글은 `ORDER` 다음에 `KEEP`/`NOKEEP`, `SCALE EXTEND`/`SCALE NOEXTEND`/`NOSCALE`, `SESSION`/`GLOBAL`을 쓴다(DBMS_METADATA처럼 꺼진 값도).
    `SHARD`는 쓰지 않는다(DBMS_METADATA 기본과 같음). 새 시퀀스(만들기)는 값이 없어 만드는 글이 전과 같다.
  - Properties에 Keep(값 유지)·Scale(확장 가능)·Extend(자릿수 확장)·Session(세션별)을 보이고 저장된 시퀀스에서 바꿀 수 있다(목록 열은 아님).
    서버에 열이 없으면 보이지 않고, Extend는 Scale이 켜진 시퀀스에만 보인다. ALTER는 바뀐 절만 쓴다(`KEEP`, `SCALE NOEXTEND`, `SCALE EXTEND`,
    `SESSION`, `NOSCALE`). Extend를 바꿔도 `SCALE`과 함께 쓴다(Oracle이 `EXTEND`를 받는 곳은 거기뿐).
- 확인(23.26): 시퀀스 열 개(기본, `KEEP`, `SESSION`, `KEEP SESSION`, `SCALE EXTEND`, `SCALE NOEXTEND`, 작은 MAXVALUE의 `SCALE NOEXTEND`,
  `SCALE EXTEND SESSION`, 모든 절, 편집용)의 앱 DDL 절이 고친 뒤 DBMS_METADATA와 모두 같다(고치기 전에는 열 개 모두 세 절이 빠짐; 순서만 다름).
  고친 뒤 스키마 DDL과 Generate SQL ▸ DDL을 `CHR_557B`에서 실행하면 오류 0이고, 원본과 사본의 `DBA_SEQUENCES` 열이 모두 같으며(마지막 값 포함),
  `NEXTVAL`의 자릿수와 앞자리가 원본과 같고 `SESSION` 시퀀스는 새 세션에서 다시 처음 값이다. Properties에서 Keep·Scale·Extend·Session·Scale 끄기를
  차례로 저장하면 미리 보기가 위의 ALTER였고 카탈로그가 매번 그대로 바뀌었다. 기존 Cycle 저장(`CYCLE`)도 같다. 새로 고침, 끊고 다시 연결한 뒤에도 DDL 탭과
  속성이 서버 값과 같다. IDENTITY 열의 시스템 시퀀스 DDL 탭도 같은 절을 쓰고(테이블 DDL의 IDENTITY 절은 DBMS_METADATA 그대로), 스키마 DDL은 전처럼
  그 시퀀스를 따로 쓰지 않는다.

## 일반 SQL Server 모델의 루틴 종류와 매개변수 (2026-12-20, 결함 558)

결함 551·556에서 찾은 것(`chromite/defect-558-generic-mssql-param-lengths`). 시험 환경은 결함 547과 같다(SQL Server 2022, 일반 공급자의 예전 MS
드라이버 항목과 전용 드라이버). 시험 DB에는 `nvarchar`·`nchar`·`varchar`·`varbinary`·`(max)`·별칭 형식(`sales.phone` varchar(20), `dbo.phone`
char(8), `sales.ncode` nchar(5), `sales.blob` varbinary(max)) 매개변수를 가진 프로시저 셋(OUTPUT 매개변수, 매개변수 없음 포함), 스칼라 함수 둘,
인라인·다중 문 테이블 반환 함수 하나씩을 두었다.

- 증상 1: 일반 모델이 모든 루틴을 함수(FUNCTION, 결과 TABLE)로 읽었다. 속성 탭의 종류가 FUNCTION이고, SQL 생성 ▸ CALL이 모든 루틴을
  `SELECT * FROM [s].[x](…)`로 써서 프로시저와 스칼라 함수는 실행하면 208 오류였다.
- 원인 1: 이 모델은 루틴을 JDBC `getFunctions` 다음 `getProcedures`로 읽는다(ext.generic `GenericMetaModel.loadProcedures`). SQL Server의
  `sp_stored_procedures`는 두 메서드 모두의 원본이고, 모든 루틴의 `PROCEDURE_TYPE`이 2(SQL_PT_FUNCTION)다. mssql-jdbc는 `getFunctions`에서 이 값을
  `functionReturnsTable`로 옮기므로 모든 루틴이 테이블 반환 함수가 되고, `getProcedures`는 이미 읽은 이름이라 건너뛴다. 이름 뒤 번호(`;1`, `;0`)도
  CLR 프로시저(`PC`)가 `;0`이라 종류를 가를 수 없다.
- 고친 것 1: SQL Server 2005 이상의 스키마는 루틴을 `sys.all_objects`·`sys.schemas`에서 종류와 함께 읽는다(`SQLServerMetaModel.loadRoutines`).
  `P`·`PC`는 프로시저, `FN`은 스칼라 함수(NO_TABLE), `IF`·`TF`는 테이블 반환 함수다. 목록은 JDBC 목록과 같은 종류이고(`sys` 스키마의 시스템 루틴 포함),
  고유 이름도 JDBC와 같게 `이름;1`(`P`)·`이름;0`으로 둔다. Sybase, SQL Server 2000, 스키마가 없는 컨테이너는 전과 같다.
  SQL 생성 ▸ CALL(`SQLServerDialectBase.generateStoredProcedureCall`)은 프로시저를 `EXEC`로, 일반 모델의 스칼라 함수를 `SELECT f(…) AS 'Return Value'`로,
  테이블 반환 함수를 `SELECT * FROM f(…)`로 쓴다. 스칼라 함수 판단에 `isCallStatementTarget`을 쓰지 않는다. 그 값을 일반 모델의 스칼라 함수에 참으로
  하면 Execute Procedure…(model.admin `ProcedureCallScript`)가 지금 실행되는 `SELECT db.s.f(…)` 대신 102로 실패하는 `CALL db.s.f(…)`를 쓰기 때문이다.
- 증상 2: 매개변수 탭·탐색기·CALL 글의 `nvarchar(12)`가 `nvarchar(24)`, `nchar(8)`이 `nchar(16)`, `nvarchar(4000)`이 `nvarchar(8000)`이었다.
  사용자 정의 형식은 스키마 없이(`phone`) 보였고, CALL의 OUTPUT 변수 선언도 `DECLARE @z phone`이었다(`sales` 스키마의 형식이면 다른 형식 `dbo.phone`이 된다).
- 원인 2: 매개변수는 JDBC `getProcedureColumns`(`sp_sproc_columns`)로 읽는다. 그 `LENGTH`는 바이트이고, `TYPE_NAME`은 형식 이름뿐이다.
- 고친 것 2: `SQLServerGenericProcedure.getParameters`가 매개변수를 처음 돌려줄 때 한 번 메타 모델에 맡긴다(`SQLServerMetaModel.completeParameters`).
  JDBC 형식이 `NCHAR`·`NVARCHAR`인 매개변수(그 위의 별칭 형식 포함)의 길이는 2로 나눈다. `(max)`(가장 큰 정수)는 그대로다. 시스템 형식이 아닌
  매개변수가 있는 루틴만 `sys.parameters`에서 형식의 스키마를 읽어 형식 이름을 `스키마.형식`으로 둔다(테이블 열의 DDL과 같이 형식 이름은 읽은 그대로).
  테이블 열(결함 547)은 형식 이름을 그대로 두고 DDL만 `스키마.형식`이지만, 매개변수는 화면(탭·탐색기)과 CALL의 변수 선언이 모두 그 이름을 쓰므로
  이름 자체를 바꾼다. 전용 드라이버의 탐색기·CALL도 `sales.phone`이다.
- 확인(앱 안 시험 코드):
  - 종류: 일반 모델의 `sales`·`dbo` 루틴이 프로시저 셋·스칼라 함수 둘·테이블 반환 함수 둘로 전용 드라이버와 같고, 속성 탭의 종류가 PROCEDURE다.
    `sys` 스키마는 고치기 전과 같은 1593개, 고유 이름까지 같다(프로시저 1457, 스칼라 함수 45, 테이블 반환 함수 91).
  - 매개변수 탭: `nvarchar` 12, `nchar` 8, `nvarchar(4000)` 4000, `(max)` 2147483647, `sales.ncode`(nchar(5)) 5, 형식 `sales.phone`·`dbo.phone`·
    `sales.ncode`·`sales.blob`. 고치기 전 24·16·8000·2147483647·10, `phone`·`phone`·`ncode`·`blob`.
  - SQL 생성 ▸ CALL을 쿼리 창에서 값을 넣어 실행: 일반 모델의 일곱 루틴 모두 성공(고치기 전 다섯이 208). `p_out`의 OUTPUT 값과 반환 값이 전용
    드라이버의 CALL과 같다. 새로 고침 뒤, 연결을 끊었다 다시 이은 뒤에도 길이가 다시 나뉘지 않는다.
  - Execute Procedure…: 스칼라 함수는 고치기 전과 같이 `SELECT db.s.f(…)`로 실행된다. 프로시저는 고치기 전 `SELECT db.s.p(…)`(4121), 고친 뒤
    `CALL db.s.p(…)`(102)로, 고치기 전에도 실패했다(결함 566에서 고침, 아래 "일반 SQL Server 모델의 Execute Procedure").
  - 매개변수 길이를 읽는 다른 곳(데이터 전송, Schema Compare)은 없다. 자동완성·Execute Procedure의 인수 표·탐색기는 `getFullTypeName`을 쓴다.

## 일반 SQL Server 모델의 루틴 삭제 (2026-12-20, 결함 562)

결함 558에서 찾은 것(`chromite/defect-562-generic-mssql-routine-drop-exec`). 시험 환경은 결함 558과 같다(SQL Server 2022, 일반 공급자의 예전 MS
드라이버 항목과 전용 드라이버). 시험 DB에는 프로시저 셋(입력·OUTPUT 매개변수, 매개변수 없음), 스칼라 함수 둘(매개변수 있음·없음), 인라인·다중 문
테이블 반환 함수 하나씩을 두었다.

- 증상: 일반 모델의 Delete와 Script as ▸ DROP To가 모든 루틴을 `DROP PROCEDURE 스키마.이름`으로 써서, 함수를 지우면 3705(Use DROP FUNCTION)로
  실패했다.
- 원인: `SQLServerGenericProcedureManager.addObjectDeleteActions`가 늘 `DROP PROCEDURE`를 썼다. 결함 558 전에는 이 모델이 루틴의 종류를 몰랐다.
- 고친 것: 함수는 `DROP FUNCTION`, 프로시저는 `DROP PROCEDURE`로 쓴다(전용 드라이버의 `SQLServerProcedureManager`와 같다). 이름은 전처럼
  `스키마.이름`이다(SQL Server의 DROP은 데이터베이스 이름을 받지 않는다). 종류는 메타 모델이 카탈로그에서 읽은 경우만 믿는다
  (`SQLServerMetaModel.readsRoutineKinds`: Sybase와 SQL Server 2005 이상의 스키마, 루틴을 읽는 `loadProcedures`와 같은 조건). 그 밖(SQL Server 2000,
  스키마가 없는 컨테이너)은 JDBC 메타데이터가 모든 루틴을 함수로 주므로 전처럼 `DROP PROCEDURE`다. Script as ▸ DROP To는 Delete와 같은 명령의
  글이라 함께 고쳐졌다. 이 모델의 루틴에는 이름 바꾸기가 없고, Modify는 원본 글을 쓰므로(`SourceScripts`) 이 관리자를 거치지 않는다.
- 확인(앱 안 시험 코드, Object Explorer의 Delete 명령에서 확인 대화상자의 Delete와 스크립트 미리 보기의 Execute를 누름):
  - Delete: 고치기 전 스칼라 함수가 3705로 실패, 프로시저는 성공. 고친 뒤 일곱 루틴(함수 넷, 프로시저 셋) 모두 성공하고, 다른 연결(sqlcmd)에서 본
    카탈로그(`sys.objects`)에 루틴이 남지 않는다. 미리 보기 글은 `DROP FUNCTION sales.f_scalar;`·`DROP PROCEDURE dbo.p_out;` 모양이다.
  - Script as ▸ DROP To: 고치기 전 일곱 루틴 모두 `DROP PROCEDURE`, 고친 뒤 함수 넷은 `DROP FUNCTION`, 프로시저 셋은 `DROP PROCEDURE`다. 스키마를
    새로 고친 뒤, 연결을 끊었다 다시 이은 뒤에도 같다. 전용 드라이버의 글은 고치기 전과 같다.
  - Execute Procedure…: 고치기 전과 같다(일반 모델의 프로시저 셋 102, 테이블 반환 함수 둘 4121, 스칼라 함수 둘 성공. 전용 드라이버는 일곱 모두 성공).
    ext.mssql만으로는 고칠 수 없다(아래 "남긴 것").

## 일반 SQL Server 모델의 Execute Procedure (2026-12-20, 결함 566)

결함 558·562에서 찾은 것(`chromite/defect-566-generic-mssql-execute-procedure`). 시험 환경은 결함 558과 같다(SQL Server 2022, 일반 공급자의 예전 MS
드라이버 항목과 전용 드라이버, 프로시저 셋(OUTPUT 매개변수, 매개변수 없음 포함)·스칼라 함수 둘·인라인과 다중 문 테이블 반환 함수 하나씩).

- 증상: 일반 공급자의 SQL Server 연결에서 Execute Procedure…가 프로시저를 `CALL db.s.p(…)`로 써서 102, 테이블 반환 함수를 `SELECT db.s.f(…)`로 써서
  4121로 실패했다. 스칼라 함수만 실행됐다. 대화상자는 OUTPUT 값을 받을 수 없다고 알렸다.
- 원인: model.admin `ProcedureCallScript`가 SQL Server 스크립트(`USE`, `EXEC @return_value = …`, OUTPUT 변수)를 전용 드라이버의
  `SQLServerDataSource`에만 썼다. 일반 공급자의 연결(`SQLServerGenericDataSource`)은 "그 밖의 드라이버" 글(방언의 첫 실행 키워드 `CALL`, 호출문
  대상이 아니면 `SELECT f(…)`)이 되었다. 그 방언은 모든 함수를 호출문 대상에서 빼므로(결함 558) 그 글은 스칼라 함수만 맞다.
- 고친 것: `ProcedureCallScript.isSqlServer`가 전용 드라이버와, 메타 모델이 SQL Server인(`SQLServerMetaModel.isSqlServer`) 일반 공급자의 연결을
  SQL Server 스크립트로 보낸다(`generate`, 대화상자의 OUTPUT 알림 `capturesOutputs`). 그 스크립트의 스칼라 함수 판단(`isScalarFunction`)은 일반 모델의
  함수를 카탈로그에서 읽은 결과 종류(`NO_TABLE`)로 가리고, 전용 드라이버는 전과 같이 방언의 `isCallStatementTarget`이다. 이름은 루틴의
  `getFullyQualifiedName`이라 일반 모델은 `db.s.p`, 전용 드라이버는 `s.p`다. 일반 공급자의 Sybase(같은 데이터 소스 클래스, SQL Server가 아닌 메타 모델)는
  전과 같다: 스크립트의 `DECLARE @x int = 1`은 SQL Server(2008 이상)의 문법이고 Sybase 서버로 확인할 수 없었다. 다른 일반 드라이버(PostgreSQL 등)는
  데이터 소스가 `SQLServerGenericDataSource`가 아니어서 닿지 않는다.
- 확인(앱 안 시험 코드, Execute Procedure의 대화상자 뒤 경로 `ProcedureCallScript.generate` → `openCallScript` 실행):
  - 일반 연결의 일곱 루틴이 고치기 전 다섯 실패(프로시저 셋 102, 테이블 반환 함수 둘 4121), 고친 뒤 모두 성공. `p_out`의 OUTPUT 값(`@y`, `@z`)이 결과
    표로 보이고, 테이블 반환 함수는 행을, 스칼라 함수는 `Return Value`를 보인다. 대화상자의 OUTPUT 알림이 "보인다"로 바뀌었다.
  - 일반 연결의 글은 루틴 이름의 DB 부분(`chr_566.`)만 빼면 전용 드라이버의 글과 같다. 전용 드라이버·전용 PostgreSQL·전용 MySQL·일반 공급자의
    PostgreSQL 드라이버의 글은 고치기 전후 바이트까지 같고 모두 실행된다.
  - 주 세션이 `master`인 일반 연결에서 다른 DB 루틴을 실행해도 주 세션은 `master`에 남는다(창이 자기 세션에서 돎). DB 노드를 새로 고친 뒤, 연결을
    끊었다 다시 이은 뒤에도 같다.
  - 일반 공급자의 예전 MS 드라이버 항목은 한 문장의 여러 결과를 읽지 않아(드라이버 설정 "Driver supports multiple results" 꺼짐) 첫 결과 표만 보인다
    (`p_out`은 OUTPUT 값, `p_args`는 프로시저의 결과, `Return Value`는 보이지 않음). 그 설정을 켜면 전용 드라이버처럼 모든 결과가 보인다(사용자가 닿는 경로가 아님: 아래 "일반 공급자 SQL Server 항목의 여러 결과").

## 일반 공급자 SQL Server 항목의 여러 결과 (2026-12-20, 결함 568)

결함 566에서 찾은 것(`chromite/defect-568-mssql-legacy-multiple-results`). 코드는 바꾸지 않았다. 사용자가 닿는 경로에서는 일어나지 않는다.

- 보고: 일반 공급자의 예전 MS 드라이버 항목(`mssql_jdbc_legacy`)에는 `supports-multiple-results` 드라이버 매개변수가 없어(공급자 속성의 기본값
  `false`) 그 연결의 쿼리 창이 배치의 첫 결과만 보인다.
- 사실: 그 항목은 전용 공급자의 `microsoft` 항목이 대체한다(ext.mssql `plugin.xml`의 `<replace provider="mssql" driver="mssql_jdbc_legacy"/>`).
  대체된 항목은 새 연결의 드라이버 목록에 없고(`getEnabledDrivers`), 저장된 연결은 읽을 때 대체한 드라이버로 열린다(`DataSourceSerializerModern`의
  `getReplacementDriver`. 연결 가져오기도 같은 직렬화기를 쓴다). 그 연결은 전용 드라이버의 `SQLServerDataSource`이고 늘 여러 결과를 읽는다
  (`SQLServerDataSourceInfo`). 대체된 항목의 드라이버 설정은 저장되지 않으므로(`DriverDescriptorSerializerLegacy`가 뺀다) 이 항목에 사용자가 저장한
  값(`drivers.xml`)은 있을 수 없고, 항목에는 라이브러리도 없다. 결함 566의 시험 연결은 시험 코드가 대체를 건너뛰고 이 항목으로 직접 만든 것이었다(그
  실행 안에서만 산다).
- 같은 공급자의 다른 SQL Server 항목: 매개변수가 없는 `mssql_jdbc_ms`·`mssql_jdbc_ms_new`·`mssql_jdbc_azure`·`mssql_jdbc_jtds`도 모두 대체된다
  (각각 결국 `microsoft`·`microsoft`·`azure`·`mssql_jtds_legacy`). 새 연결 목록에 있는 일반 공급자의 항목(`mssql_jtds_legacy`, Sybase 셋)은 `true`이고,
  전용 공급자의 `microsoft`·`azure`·`babelfish`는 데이터 소스가 늘 여러 결과를 읽는다.
- 매개변수를 읽는 법: `GenericDataSourceInfo`가 연결할 때 `DriverDescriptor.getDriverParameter`로 읽는다. 사용자가 저장한 값(`drivers.xml`. plugin.xml
  기본값과 다를 때만 저장)이 먼저이고, 없으면 plugin.xml의 `parameter`, 그것도 없으면 공급자 속성의 기본값이다. 드라이버 설정 대화상자의 확인은
  바꾸지 않은 매개변수도 모두 저장하므로(`PropertySourceCustom.getPropertiesWithDefaults`), 대체되지 않은 항목의 plugin.xml 기본값을 바꿔도 그
  대화상자를 한 번 저장한 사용자에게는 닿지 않는다.
- 확인(SQL Server 2022, `chr_568`, 앱 안 시험 코드):
  - 새 작업 공간에서 시험 코드가 이 항목으로 직접 만든 연결은 `SQLServerGenericDataSource`, 여러 결과 `false`다. `SELECT 1 AS a SELECT 2 AS b`와
    `;`로 나눈 두 SELECT가 결과 하나, Execute Procedure의 결과를 돌려주는 프로시저(OUTPUT 매개변수)가 프로시저의 결과 하나, 결과 없는 프로시저가
    OUTPUT 값만(`Return Value` 없음), INSERT·UPDATE·DELETE 배치의 메시지가 첫 영향 행 수만이고, `SELECT 1 AS a SELECT 1/0 AS x`는 첫 결과와 함께
    성공으로 끝나 오류(8134)가 보이지 않는다. 전용 드라이버는 모두 보인다. 한 결과 질의, 스칼라 함수의 `Return Value`, 한 문장의 오류(8134)는 두
    연결이 같다. 연결을 끊었다 다시 이은 뒤, DB 노드를 새로 고친 뒤에도 같다.
  - 그 작업 공간을 다시 열면 같은 연결이 `sqlserver:microsoft`(원래 `mssql:mssql_jdbc_legacy`), `SQLServerDataSource`, 여러 결과 `true`이고 위 경우가
    모두 보인다. 드라이버 설정 대화상자의 저장을 흉내 낸 뒤에도 `drivers.xml`은 비어 있다.
  - 새 연결 목록(`DriverSelectionPanel.getConnectableDrivers`)의 SQL Server 계열은 일반 공급자의 `mssql_jtds_legacy`·Sybase 셋과 전용 공급자의
    `microsoft`·`azure`·`babelfish`다.

## 일반 SQL Server 모델의 시퀀스 (2026-12-20, 결함 569)

결함 565에서 찾은 것(`chromite/defect-569-generic-mssql-sequence-names`). 시험 환경은 SQL Server 2022, 연결의 기본 DB는 `master`, 시퀀스는 다른 두 DB에
두었다(bigint·decimal(12)·별칭 형식, 순환·NO CACHE·캐시 크기, 설명이 있는 것 하나).

- 닿는 길: 일반 공급자의 SQL Server 항목 가운데 실제로 쓰이는 것은 jTDS 항목(`mssql_jtds_legacy`)뿐이다. 예전 MS 드라이버 항목(`mssql_jdbc_legacy`)과
  다른 `mssql_jdbc_*` 항목은 전용 드라이버로 바뀌어(`replace`) 사용자가 닿지 않는다. jTDS 항목도 메타 모델이 `SQLServerMetaModel`이고 서버가
  SQL Server면 시퀀스를 읽으므로(`supportsSequences`) 이 고침이 닿는다. Sybase 항목은 시퀀스를 읽지 않아 닿지 않는다. jTDS 드라이버 파일이 없어
  jTDS로는 실행하지 못했고, 시험 코드가 바꾸기를 건너뛴 예전 MS 드라이버 항목으로 확인했다. jTDS 항목의 드라이버 매개변수(`query-get-active-db`,
  `query-set-active-db`)를 그 항목에 넣어 jTDS처럼 세션의 DB를 읽는 경우도 확인했다.
- 증상:
  - 시퀀스 폴더가 연결의 기본 DB가 아닌 DB에서 비었다(기본 DB가 `master`면 모든 DB가 빈 폴더). 기본 DB의 스키마 id가 우연히 같은 DB만 보였다.
  - Delete가 `DROP SEQUENCE db.스키마.이름`을 써서 Msg 166("'DROP SEQUENCE' does not allow specifying the database name")으로 실패했다. Schema
    Compare가 바꾸는 시퀀스에 쓰는 표준 `ALTER SEQUENCE`도 같은 이름을 썼다.
  - DDL 탭과 Generate SQL ▸ DDL이 없었고, Schema Compare 스크립트는 한쪽에만 있는 시퀀스를 만들지 못했다("no definition to copy").
- 원인:
  - 시퀀스 목록이 `schema_name(schema_id)=?`로 스키마를 찾았다. `SCHEMA_NAME()`은 시퀀스의 DB가 아니라 세션의 DB에서 이름을 찾는다.
  - 일반 모델의 시퀀스(`GenericSequence`)는 DDL 문맥의 이름에도 DB를 붙이고(`getFullyQualifiedName`), 스크립트 개체가 아니다. 관리자
    (`GenericSequenceManager`)는 그 이름으로 지운다. 둘 다 ext.generic의 공용 클래스라 고치지 않았다.
- 고친 것(ext.mssql):
  - `SQLServerMetaModel.prepareSequencesLoadStatement`가 시퀀스의 DB의 `sys.schemas`에서 이름으로 스키마를 찾고, 형식(`sys.types`, 별칭 형식은
    그 스키마)을 함께 읽는다. `createSequenceImpl`이 시작 값·순환·캐시·형식을 가진 `SQLServerGenericSequence`를 만든다.
  - `SQLServerGenericSequence`: DDL 문맥의 이름은 `스키마.이름`, 다른 문맥은 전처럼 `db.스키마.이름`(다른 DB의 시퀀스를 `NEXT VALUE FOR`로 가리킨다).
    스크립트 개체이고 그 글은 전용 드라이버와 같은 메서드가 쓴다(`SQLServerSequence.getCreateStatement`). 그래서 DDL 탭, Generate SQL ▸ DDL,
    Schema Compare의 DDL 창과 스크립트가 `CREATE SEQUENCE 스키마.이름 AS 형식 START WITH … ;`를 쓴다. 바꿀 수 있는 속성은 없다(전과 같다).
  - `SQLServerGenericSequenceManager`(ext.mssql `plugin.xml`에 관리자 한 줄): 지우기를 `USE <시퀀스 DB>`, `DROP SEQUENCE 스키마.이름`,
    `USE <세션 DB>`로 쓴다(세션 DB가 시퀀스 DB면 `DROP`만). 세션의 DB는 일반 실행 문맥이 읽은 DB(`query-get-active-db`의 결과, 문맥의 기본 개체)다.
    세션의 DB를 모르면 지우지 않고 오류를 낸다: `USE` 없이 `DROP`하면 세션 DB의 같은 스키마·이름 시퀀스를 지울 수 있고, `USE`만 하면 세션이
    다른 DB에 남는다. Schema Compare 글(`OPTION_SKIP_DEFAULTS_RESTORE`)은 돌아오는 `USE`가 없으므로 세션 DB를 몰라도 `USE <시퀀스 DB>`를 쓴다.
- 확인(앱 안 시험 코드, Object Explorer의 Delete 명령, DDL 탭, Generate SQL, Schema Compare 패널의 Generate Script와 쿼리 창의 실행, 다른 연결의
  sqlcmd로 본 카탈로그):
  - 기본 DB가 `master`인 연결에서 두 DB의 시퀀스 폴더가 모두 보인다(고치기 전 빈 폴더). 다시 연결한 뒤, 스키마를 새로 고친 뒤에도 같다.
  - DDL 탭·Generate SQL ▸ DDL이 세 형식(bigint, `decimal(12)`, `s569.big_id`)과 `CYCLE`·`NO CACHE`·`CACHE 20`·`CACHE`를 쓰고, 그 글은 전용 드라이버의
    DDL에서 `USE`·`GO` 줄을 뺀 것과 같다(일반 연결에는 쿼리 창의 `USE`가 없다, 아래 "남긴 것").
  - Delete: 세션 DB를 읽는 연결(jTDS의 매개변수)에서 미리 보기가 `USE chr_569a; DROP SEQUENCE s569.seq_del; USE master;`이고 실행이 성공한다.
    카탈로그에서 그 시퀀스만 없어지고 다른 DB의 같은 이름 시퀀스는 남으며, 주 세션은 `master`에 남는다. 고치기 전 Msg 166. 세션 DB를 모르는
    연결(예전 MS 항목, 기본 DB에 같은 스키마·이름의 시퀀스가 있음)에서는 오류 대화상자만 나오고, 두 DB의 시퀀스가 모두 남으며 목록에도 남는다.
  - Schema Compare(일반 연결, 두 DB): 지우기 하나, 만들기 셋(세 형식), 바꾸기 하나(`ALTER SEQUENCE s569.seq_diff INCREMENT BY 2 MINVALUE 0
    MAXVALUE 5000`)의 스크립트가 오류 없이 실행되고(카탈로그가 원본과 같다), 다시 비교하면 차이가 없다. 전용 드라이버로 다시 비교해도 차이가 없다.
  - 일반 모델에는 New Sequence가 없다(관리자가 만들기를 받지 않고, 쿼리 창 틀은 전용 드라이버에만 있다. 전과 같다). 만들기는 쿼리 창이나 Schema
    Compare 스크립트로 한다(위 스크립트의 `CREATE SEQUENCE`가 일반 연결에서 실행됐다).

## 일반 SQL Server 모델의 다른 DB 개체 (2026-12-20, 결함 576)

결함 569에서 찾은 것(`chromite/defect-576-generic-mssql-synonyms-triggers`). 시험 환경은 결함 569와 같다: SQL Server 2022, 연결의 기본 DB는 `master`
(하나는 `chr_576b`), 개체는 다른 두 DB에 같은 스키마·이름으로 두었다(시노님, 테이블 트리거, 프로시저, 뷰, 인덱스, 시퀀스, 설명이 있는 테이블,
다른 스키마의 같은 이름 테이블과 그 트리거). 닿는 길은 결함 569와 같다: 사용자가 닿는 일반 공급자의 SQL Server 항목은 jTDS 항목
(`mssql_jtds_legacy`)이고, jTDS 드라이버 파일이 없어 예전 MS 드라이버 항목에 jTDS 항목의 드라이버 매개변수(`query-get-active-db`,
`query-set-active-db`)를 넣어 jTDS처럼 세션의 DB를 읽게 하고 확인했다. 매개변수가 없는 그 항목은 "세션의 DB를 모르는 연결"로 확인했다. Sybase
항목(jTDS·jConnect 셋)도 같은 메타 모델과 관리자를 쓰고 세션의 DB를 읽는다(`query-get-active-db`). Sybase 서버가 없어 Sybase로는 실행하지 못했다.

- 증상:
  - 시노님 폴더가 연결의 기본 DB가 아닌 DB에서 비었다.
  - 테이블의 Description(Properties)이 다른 DB 테이블에서 비었다(세션의 DB에 같은 스키마·이름의 테이블이 있으면 그 설명이 보일 수 있었다).
  - 트리거 Delete가 "Unexpected error"(NullPointerException)로 실패했다.
  - 프로시저·함수·뷰·인덱스 Delete가 세션의 DB에서 돌았다: 그 DB에 같은 스키마·이름이 없으면 3701로 실패했고, 있으면 그것을 지웠다(기본 DB가
    `chr_576b`인 연결에서 `chr_576a.s576.p_same`을 지우면 `chr_576b.s576.p_same`이 지워졌다).
  - 스키마의 "Table triggers" 폴더에 다른 스키마의 같은 이름 테이블의 트리거가 섞였다(DB의 모든 트리거를 읽어 이름으로 테이블에 붙였다).
- 원인:
  - `SCHEMA_NAME()`·`USER_NAME()`은 개체의 DB가 아니라 세션의 DB에서 이름을 찾는다. 시노님 목록은 `schema_name(schema_id)=?`를 썼다. 테이블
    설명은 `fn_listextendedproperty`를 세션의 DB에서 불렀다(실행 문맥의 기본 카탈로그가 있을 때만 `USE` 쌍).
  - 일반 실행 문맥의 기본 카탈로그(`getDefaultCatalog`)는 드라이버 매개변수 `active-entity-type`이 `catalog`이거나 DB를 고른 뒤에만 찬다. jTDS·
    Sybase 항목은 세션의 DB를 읽어도(문맥의 기본 개체) 기본 카탈로그가 비어, 트리거 관리자가 돌아오는 `USE null`을 쓰려다 실패했다.
  - DROP TRIGGER·PROCEDURE·FUNCTION·VIEW와 옛 형식의 `DROP INDEX 스키마.테이블.인덱스`는 DB 이름을 받지 않는다. 루틴·뷰·인덱스 관리자는 `USE`
    없이 그 문장만 썼다.
- 고친 것(ext.mssql):
  - `SQLServerMetaModel`: 시노님 목록이 시노님의 DB의 `sys.schemas`에서 이름으로 스키마를 찾는다(`prepareSynonymsLoadStatement`, 시퀀스와 같다).
    트리거 목록이 스키마 id가 없는 스키마(스키마를 읽지 못해 쓰는 대신의 스키마)의 소유자를, Sybase·SQL Server 2000의 소스 읽기(`syscomments`)가
    소유자를 개체의 DB의 `sysusers`에서 이름으로 찾는다(같은 파일의 Sybase 루틴 목록과 같은 꼴). 스키마의 "Table triggers" 폴더는 그 스키마의
    테이블 트리거만 읽는다(`prepareTableTriggersLoadStatement`). SAP IQ의 소스 읽기(`USER_NAME()`)는 두었다(IQ는 서버에 DB가 하나다).
  - `SQLServerGenericTable.getDescription`: 테이블의 DB의 함수(`db.sys.fn_listextendedproperty`)로 읽는다. 세션을 옮기지 않는다.
  - `SQLServerGenericDatabaseSwitch`(새 클래스): 결함 569의 시퀀스 관리자에 있던 `USE` 쌍과 세션의 DB 판단을 옮긴 곳. 개체의 DB가 세션의 DB와
    다르면 `USE <개체 DB>`, 문장, `USE <세션 DB>`를 쓴다. 세션의 DB는 문맥의 기본 개체(읽은 DB), 없으면 기본 카탈로그다. 세션의 DB를 모르면
    문장을 쓰지 않고 오류를 낸다. 명령 옵션 `OPTION_SKIP_DEFAULTS_RESTORE`(Schema Compare 글)이면 돌아오는 `USE`가 없고, 세션의 DB를 몰라도 개체의
    DB로 가는 `USE`를 쓴다.
  - 그것을 쓰는 지우기: 시퀀스(`SQLServerGenericSequenceManager`, 동작은 전과 같다), 트리거(`SQLServerGenericTriggerManager`), 프로시저·함수
    (`SQLServerGenericProcedureManager`), 뷰(`SQLServerGenericViewManager`), 인덱스(`SQLServerGenericIndexManager`, 새 클래스, ext.mssql `plugin.xml`에
    관리자 한 줄). 인덱스는 문장을 `DROP INDEX 스키마.테이블.인덱스`로 둔다: Sybase 항목도 이 관리자를 쓰고, SQL Server만 받는 `DROP INDEX … ON
    db.스키마.테이블`은 Sybase가 받지 않는다. 테이블·열·키의 문장은 테이블 이름에 DB를 붙여(`db.스키마.테이블`) 세션의 DB와 관계없다.
  - 세션의 DB를 모를 때의 오류: 시퀀스 관리자는 상위 메서드가 `DBException`을 선언해 오류 창에 이유만 나온다. 트리거·루틴·뷰·인덱스 관리자의 상위
    메서드(ext.generic·model)는 검사 예외를 선언하지 않아 실행 시간 예외로 내고, 오류 창은 "Unexpected error" 줄 아래 이유를 보인다. 사용자가 닿는
    jTDS·Sybase 항목은 세션의 DB를 읽으므로 이 오류는 그 읽기가 실패할 때만 나온다.
- 확인(앱 안 시험 코드, Object Explorer의 Delete 명령(확인 대화상자의 Delete와 스크립트 미리 보기의 Execute), DDL 탭, Properties, Schema Compare,
  다른 연결의 sqlcmd로 본 카탈로그):
  - 고치기 전: 시노님 폴더가 두 DB 모두 비었다. 두 테이블의 Description이 비었다. 트리거 Delete는 "Unexpected error", 프로시저·뷰·인덱스 Delete는
    3701, 기본 DB가 `chr_576b`인 연결의 `chr_576a.s576.p_same` Delete는 `chr_576b`의 `p_same`을 지웠다. `s576x`의 "Table triggers"에 `s576.t1`의
    트리거 둘이 섞였다.
  - 고친 뒤, 세션의 DB를 읽는 연결(jTDS의 매개변수): 두 DB의 시노님 폴더가 각자의 시노님을 보이고 대상(Base object)이 그 DB의 테이블이다.
    Description이 DB마다 제 설명이다. 트리거 DDL 탭이 그 DB의 글이다. 미리 보기가 `USE chr_576a; DROP TRIGGER s576.tr_del; USE master;` 모양이고
    (프로시저·뷰·인덱스·시퀀스도 같은 꼴), 실행 뒤 카탈로그에서 `chr_576a`의 그 다섯 개체만 없어지고 `chr_576b`의 같은 이름 개체는 남는다. 주 세션은
    `master`에 남는다. 기본 DB가 `chr_576b`인 연결에서 `chr_576a.s576.p_same`을 지우면 `USE chr_576a; DROP PROCEDURE s576.p_same; USE chr_576b;`이고
    `chr_576a`의 것만 지워지며 세션은 `chr_576b`에 남는다. 세션의 DB에 있는 트리거는 `DROP TRIGGER s576.tr_only_b;`만 쓴다. 다시 연결한 뒤, 스키마를
    새로 고친 뒤에도 목록과 설명이 같다. `s576x`의 "Table triggers"는 `tr_x`만 보인다.
  - 고친 뒤, 세션의 DB를 모르는 연결: 시노님·설명·트리거 목록은 위와 같다. 다섯 종류의 Delete가 모두 오류 창("… the connection's current database is
    not known, and DROP TRIGGER takes no database name")만 보이고 카탈로그는 그대로이며 세션은 `master`·`chr_576b`에 남는다.
  - Schema Compare(일반 연결, `chr_576a.s576` → `chr_576b.s576`): 지우는 개체마다 `USE chr_576b;` 다음에 `DROP …`이고 돌아오는 `USE`가 없다(글만 만들고
    실행하지 않음).

## 일반 SQL Server 모델의 Modify와 카탈로그 없는 연결 (2026-12-20, 결함 582)

결함 576에서 남긴 것(`chromite/defect-582-generic-mssql-modify-in-db`). 시험 환경은 결함 576과 같다: SQL Server 2022, 연결의 기본 DB는 `master`
(하나는 `chr_582b`), 개체는 두 DB(`chr_582a`, `chr_582b`)에 같은 스키마·이름으로 두었다(뷰, 소문자로 쓴 뷰, 프로시저, 함수, 테이블 트리거, 시노님).
jTDS 항목은 결함 569·576처럼 예전 MS 드라이버 항목에 jTDS 항목의 매개변수(`query-get-active-db`, `query-set-active-db`)를 넣어 흉내 냈고, 매개변수가
없는 그 항목을 "세션의 DB를 모르는 연결"로, 드라이버 매개변수 `omit-catalog`를 켠 그 항목을 "카탈로그 없는 연결"로 썼다.

- 고치기 전에 본 것:
  - 다른 DB의 뷰를 고치는 Modify 창은 늘 뷰의 DB에서 돈다(`SourceScripts`가 창을 개체의 DB에 연다, 결함 576 뒤). 그래서 Modify 창이 다른 DB의
    뷰를 바꾸는 일은 일어나지 않았다. 대신 실행이 늘 실패했다: 정의가 `CREATE VIEW`이면 글이 그대로 `CREATE VIEW`라 2714(이미 있음)로, 정의가
    소문자 `create view`이면 `create or replace view`가 되어 102(SQL Server에 없는 구문)로 실패했다. "남긴 것"에 적었던 `CREATE OR ALTER VIEW`는
    틀렸다.
  - Script as ▸ ALTER To(쿼리 창이 아닌 글)도 같은 `CREATE VIEW`였고 `USE`가 없어, 다른 DB 창에 붙여 실행하면 그 DB에 같은 이름의 뷰를 만들 수 있었다.
  - 트리거 Modify는 "Not implemented" 오류 창만 났다(`GenericTriggerManager`가 문장을 만들지 않는다).
  - 프로시저·함수에는 Modify가 없고(편집할 수 있는 원본 속성이 없다), 이 모델의 관리자에는 이름 바꾸기가 없다. 인덱스 만들기(테이블 디자이너)는
    `CREATE INDEX … ON db.스키마.테이블`이라 세션의 DB와 관계없이 맞는 DB에 만들어진다. 뷰 만들기는 Swing에서 관리자가 아니라 쿼리 창 틀로 한다.
    그래서 `USE`가 필요한 저장 길은 뷰·트리거의 Modify뿐이었다.
  - 카탈로그 없는 연결에서 시노님 목록, 스키마의 "Table triggers", 테이블의 트리거 목록이 NullPointerException으로 실패했다(카탈로그 이름을 읽었다).
- 원인:
  - `SQLServerGenericViewManager.addObjectModifyActions`가 정의의 소문자 `create`만 `create or replace`로 바꿨다(Sybase용 변환). SQL Server에는
    `CREATE OR REPLACE`가 없고 `ALTER VIEW`·`ALTER TRIGGER`는 DB 이름을 받지 않는다.
  - 드라이버 매개변수 `omit-catalog`이면 데이터 소스가 카탈로그 없이 스키마를 읽어 컨테이너의 카탈로그가 비는데, 트리거·시노님 목록 질의가
    `getCatalog().getName()`을 그대로 불렀다. 같은 꼴로 Sybase의 루틴 목록은 카탈로그 대신 부모(연결)의 이름을 DB 이름으로 썼고, Sybase 소스 읽기
    (`SYS.SYSPROCEDURE`)는 카탈로그 이름을 그대로 불렀다.
- 고친 것(ext.mssql):
  - 뷰 Modify(SQL Server): 정의의 첫 `CREATE`를 `ALTER`로 바꾼 `ALTER VIEW`(`SQLServerUtils.changeCreateToAlterDDL(SQLDialect, …)`, 전용 드라이버의
    같은 이름 메서드와 같은 판단으로, 이미 `CREATE OR ALTER`이면 두고, 데이터 소스가 없어 버전에 관계없는 `ALTER`를 쓴다). Sybase는 전처럼
    `create or replace`.
  - 트리거 Modify(SQL Server): `SQLServerGenericTriggerManager`가 정의의 `CREATE`를 `ALTER`로 바꾼 `ALTER TRIGGER`를 쓴다(전용 드라이버의 트리거
    관리자와 같다). Sybase는 상위 관리자 그대로다.
  - 두 문장 모두 `SQLServerGenericDatabaseSwitch`의 `USE` 쌍 안에 쓴다. 세션의 DB를 모르면 문장을 쓰지 않고 오류를 낸다. Modify의 쿼리 창 글
    (`OPTION_SKIP_DEFAULTS_RESTORE`)은 창이 개체의 DB에서 돌고 그곳에 머물므로 `USE <개체 DB>`만 쓰고, 세션의 DB를 몰라도 쓴다(전용 드라이버의
    쿼리 창 머리 `USE`와 같은 꼴). 오류 글은 지우기만이 아니라 문장 이름을 적는다("Cannot write ALTER VIEW for …").
  - 카탈로그 없는 컨테이너: 트리거·시노님 목록은 시스템 스키마를 DB 없이(`sys`) 읽고, Sybase 루틴 목록·소스는 `dbo.sysobjects`처럼 DB 없이 읽는다
    (세션의 DB, `SQLServerMetaModel.getDatabasePrefix`). 시노님의 대상은 연결의 스키마에서 찾는다(`SQLServerGenericSynonym.getTargetObject`).
    카탈로그가 없으면 개체의 DB도 없으므로 Modify·지우기는 `USE` 없이 세션에서 돈다.
- 확인(앱 안 시험 코드, Object Explorer의 Modify 명령과 그 쿼리 창의 실행, Script as ▸ ALTER To가 부르는 글 생성 메서드(클립보드는 쓰지 않음)를
  연결의 주 세션에서 문장마다 실행, 다른 연결의 sqlcmd로 본 카탈로그):
  - 세션의 DB를 읽는 연결: 기본 DB가 `master`인 연결의 `chr_582a` 뷰(대문자·소문자 정의)와 트리거, 기본 DB가 `chr_582b`인 연결의 `chr_582a` 뷰와
    트리거의 Modify 창 글이 `USE chr_582a` / `ALTER VIEW|TRIGGER …`이고, 글을 고쳐 실행하면 성공하며 `chr_582a`의 정의만 바뀐다(`chr_582b`·`master`는
    그대로). 주 세션은 `master`·`chr_582b`에 남는다. ALTER To 글은 `USE chr_582a` / `ALTER …` / `USE master`(또는 `USE chr_582b`)이고, 주 세션에서
    실행하면 `chr_582a`만 바뀌고 세션은 제 DB에 남는다. 세션의 DB에 있는 개체는 `ALTER …`만 쓴다. 다시 연결하고 새로 고친 뒤에도 같다.
  - 세션의 DB를 모르는 연결: ALTER To는 오류("Cannot write ALTER VIEW for chr_582a.s582.v1: the connection's current database is not known, and ALTER
    VIEW takes no database name")를 내고 아무것도 바뀌지 않는다. Modify 창 글은 `USE chr_582a` / `ALTER …`이고 실행하면 `chr_582a`만 바뀐다.
  - 카탈로그 없는 연결(기본 DB `chr_582a`): 시노님과 그 대상(`s582.t1`), "Table triggers", 테이블의 트리거, 루틴 목록이 보인다. 뷰·트리거의 ALTER와
    뷰 지우기 글은 `USE` 없이 문장만이다.
  - 결함 576의 지우기 글(`USE chr_582a;` / `DROP …;` / `USE master;`)은 그대로다.

## 일반 SQL Server 모델의 설명 (2026-12-20, 결함 588)

결함 580·582에서 남긴 것(`chromite/defect-588-generic-mssql-descriptions`). 시험 환경은 결함 582와 같다: SQL Server 2022, jTDS 항목을 흉내 낸
예전 MS 드라이버 항목, 연결의 기본 DB는 `master`(하나는 `chr_588b`). 개체는 두 DB(`chr_588a`, `chr_588b`)에 같은 스키마·이름으로 두었다(테이블 두
개와 기본 키·외래 키·인덱스, 뷰, OUTPUT 매개변수가 있는 프로시저, 함수, 테이블 트리거, 시노님, 시퀀스, 별칭 형식). 설명은 한글이고 DB마다 다르다
(`chr_588b`에는 몇 개만).

- 고치기 전에 본 것:
  - 트리거·시노님·시퀀스·프로시저·함수·매개변수·인덱스·기본 키·외래 키의 Description이 모두 비었다(Properties, 모델 값). 주석을 쓰는 DDL(DDL
    탭)에도 그 설명이 없었다.
  - 테이블의 설명은 읽었지만 한글이 `?`로 보였다(`varchar(8000)`으로 바꿔 읽었다).
  - 이 모델의 형식 목록은 드라이버의 시스템 형식뿐이다(사용자 정의 형식이 없다). 그래서 형식의 설명은 보일 곳이 없다.
  - 뷰·테이블·열의 Description은 Properties에서 고칠 수 없다(메타 모델의 `tableCommentEditable`·`tableColumnCommentEditable`이 false, 앱 안에서
    Properties 표의 셀을 고치려 하면 고칠 수 없다고 나온다). 그래서 결함 582가 적은 "뷰의 설명만 고치는 저장이 `COMMENT ON VIEW`를 쓴다"
    (`GenericViewManager`, ext.generic)는 화면에서 닿지 않는다. Schema Compare는 설명을 맞추지 않고, 데이터 옮기기는 고칠 수 있는 속성만
    쓴다. 닿지 않는 길이라 ext.mssql에서 덮어쓰지 않았다.
- 원인: 트리거·시노님·시퀀스 목록은 SQL Server 카탈로그에서 읽지만 설명을 붙이지 않았다(`SQLServerMetaModel`이 null로 만들었다). 인덱스·키·
  외래 키·매개변수는 JDBC 메타데이터(`sp_statistics`, `sp_pkeys`, `sp_fkeys`, `sp_sproc_columns`)로 읽는데, 거기에는 SQL Server의 설명(확장
  속성 `MS_Description`)이 없다. 루틴 목록(결함 558)도 설명을 읽지 않았다.
- 고친 것(ext.mssql):
  - 트리거·시노님·시퀀스·루틴 목록 질의가 개체의 DB의 `sys.extended_properties`를 `LEFT OUTER JOIN`으로 붙여 설명을 함께 읽는다(class 1,
    `SQLServerMetaModel.appendDescriptionJoin`). 설명은 `nvarchar(4000)`으로 읽는다. 루틴 매개변수는 형식 스키마를 읽던 질의에 붙여 루틴마다 한
    번 읽고(class 2), 매개변수를 설명이 있는 `SQLServerGenericProcedureParameter`로 바꾼다. 그래서 그 질의는 이제 사용자 정의 형식이 없는
    루틴에도 한 번 돈다.
  - 인덱스·기본 키·고유 키·외래 키는 JDBC 목록을 그대로 두고, 설명을 처음 물을 때 테이블마다 한 번 읽어 둔다(인덱스 class 7, 키·외래 키 class
    1, `readTableChildDescriptions`, `SQLServerGenericTable.getChildDescription`). 목록을 읽을 때마다 질의를 하나 더 하지 않으려는 것이다.
    테이블을 새로 고치면 다시 읽는다. 키와 외래 키는 그 설명을 가진 새 클래스(`SQLServerGenericUniqueKey`, `SQLServerGenericForeignKey`)다.
  - 카탈로그가 없는 연결(`omit-catalog`)은 세션의 DB의 카탈로그를 읽는다(결함 582와 같은 `getSystemSchemaFQN`).
  - 주석을 쓰는 DDL(DDL 탭, Generate SQL ▸ DDL의 Comments): 트리거는 정의 뒤의 배치에 트리거 설명, 프로시저·함수는 루틴과 매개변수의 설명(반환
    값 제외), 시퀀스는 `CREATE SEQUENCE` 뒤 같은 배치에 설명을 쓴다. 저장된 테이블은 테이블 문장들 뒤에 테이블, 이름을 붙인 기본값 제약 조건,
    `CREATE TABLE` 안의 기본 키·고유 키(키마다 바로 뒤에 키가 만든 인덱스의 설명), 외래 키, `CREATE INDEX`로 쓰는 인덱스의 설명을 이 순서로
    쓴다(`SQLServerGenericTableManager.addObjectExtraActions`). 외래 키를 테이블 밖에서 따로 쓰는 글(DDL 탭의 "foreign keys" 부분, 여러 테이블·
    스키마 DDL)은 `ALTER TABLE … ADD CONSTRAINT` 바로 뒤에 그 외래 키의 설명을 쓴다(새 `SQLServerGenericForeignKeyManager`, 테이블 관리자의
    외래 키 자식 형식을 `SQLServerGenericForeignKey`로 바꿔 그 관리자를 찾는다). 전용 드라이버(결함 574·580·589)와 같은 글이다. 문장은
    `<개체 DB>.sys.sp_addextendedproperty`라(카탈로그가 없으면 `sys.sp_addextendedproperty`) 세션의 DB와 관계없이 개체의 DB에 쓴다
    (`SQLServerUtils.getLevelCommentStatement(JDBCDataSource, …)`, 전용 드라이버의 메서드도 그것을 부르고 글은 같다). 설명은 돌려주는 글에만
    붙어 Modify 글(`ALTER TRIGGER`)에는 없다.
  - 테이블의 설명을 `nvarchar(4000)`으로 읽는다.
  - 기본값 제약 조건(결함 589의 전용 드라이버와 맞춤): 테이블마다 처음 물을 때 한 번 `sys.default_constraints`에서 열마다 이름, 서버가 지은
    이름인지(`is_system_named`), 설명(class 1)을 읽어 둔다(`readDefaultConstraints`, `SQLServerGenericTable.getDefaultConstraint`, 새로 고치면
    다시 읽음). 저장된 테이블의 DDL 원본 글(`OPTION_DDL_SOURCE`)만 사용자가 이름을 붙인 기본값을 `CONSTRAINT [이름] DEFAULT …`로 쓰고 그
    설명을 쓴다. 서버가 지은 이름(`DF__…`)은 전처럼 이름 없이 쓰고 설명도 쓰지 않는다(실행하면 이름이 달라진다). 새 열·열 수정 글은 전과 같다.
  - Sybase(그리고 SQL Server 2005 전)는 전과 같다: 목록 질의에 설명을 붙이지 않는다(`readsDescriptions`). 시퀀스·시노님·카탈로그 루틴 목록은
    원래 SQL Server에서만 읽는다.
- 확인(앱 안 시험 코드가 모델 값, Object Details의 Properties·DDL 탭, Generate SQL ▸ DDL을 읽음, 다른 연결의 sqlcmd로 본 카탈로그):
  - 기본 DB가 `master`인 연결과 `chr_588b`인 연결 모두에서 `chr_588a`·`chr_588b` 개체의 트리거·시노님·시퀀스·프로시저·함수·매개변수·인덱스·
    기본 키·외래 키의 설명이 그 DB의 값이다(한글 그대로). 설명이 없는 개체(`t2`의 키, `chr_588b`의 루틴, 출력 매개변수, 기본 키 인덱스)는 비어
    있다. Properties에 Description으로 보인다. 테이블·스키마를 새로 고친 뒤, 다시 연결한 뒤에도 같다.
  - 주석을 켠 DDL 탭과 Generate SQL은 트리거·프로시저(매개변수 포함)·함수·시퀀스의 설명 문장을 `chr_588a.sys.sp_addextendedproperty`로 쓰고,
    Comments를 끄면 쓰지 않는다. 트리거 Modify 글에는 설명이 없다.
  - 쓰는 DB: `chr_588a`에서 트리거·프로시저·매개변수·함수·시퀀스의 설명을 지운 뒤, 그 DDL 글을 `master` 세션과 `chr_588b` 세션에서 실행했다
    (`CREATE …` 배치는 이미 있어 실패). 설명은 `chr_588a`에만 다시 생기고 `chr_588b`·`master`의 확장 속성은 그대로다(카탈로그가 만들 때와 같다).
    시퀀스는 설명이 `CREATE SEQUENCE`와 같은 배치라 그 배치가 함께 실패했고(전용 드라이버도 같다), 설명 문장만 `master` 세션에서 실행해 확인했다.
    주 세션은 끝까지 `master`·`chr_588b`에 있다.
  - 카탈로그 없는 연결(기본 DB `chr_588a`): 같은 설명을 읽고, DDL 글은 `sys.sp_addextendedproperty`(세션의 DB)다.
  - 테이블 DDL(`chr_588a.s588.t1`에 사용자가 이름을 붙인 기본값 `df_t1_qty`와 서버가 지은 이름의 기본값을 더하고 둘 다, 그리고 기본 키 인덱스에
    설명을 붙임): DDL 탭·Generate SQL(두 테이블)·DDL 원본이 `qty int CONSTRAINT df_t1_qty DEFAULT ((1)) NOT NULL`과 `flag int DEFAULT ((0)) NULL`을
    쓰고, 설명 문장은 테이블 → `df_t1_qty` → `pk_t1`(키) → `pk_t1`(인덱스) → `fk_t1_t2` → `ix_t1_v` 순서로 `chr_588a.sys.…`다. DDL 탭에서는
    외래 키 설명이 따로 쓴 `ALTER TABLE … ADD CONSTRAINT fk_t1_t2` 바로 뒤에 한 번만 있고, `CREATE TABLE` 안에 외래 키를 쓰는 글에서는 테이블
    문장들 뒤에 한 번만 있다. 서버가 지은 이름의 기본값 설명은 쓰지 않는다. `chr_588b` 세션과 카탈로그 없는 연결에서도 같다. Comments를 끄면
    설명 문장이 하나도 없다. 그 여섯 문장을 지운 뒤 DDL 탭의 문장을 `master` 세션에서 실행해 `chr_588a`에만 다시 생김(카탈로그가 고치기 전과
    같다). 외래 키의 Delete 글은 전과 같다(`ALTER TABLE chr_588a.s588.t1 DROP CONSTRAINT fk_t1_t2`).

## 일반 SQL Server 모델의 클러스터형 인덱스 (2026-12-20, 결함 612)

결함 610에서 찾은 것(`chromite/defect-612-mssql-generic-index-clustered`). 시험 환경은 결함 582·602·605와 같다: SQL Server 2022, jTDS 항목을
흉내 낸 예전 MS 드라이버 항목(jTDS 항목의 매개변수 `query-get-active-db`, `query-set-active-db`), 연결의 기본 DB는 `master`, 개체는 다른 DB
(`chr_612`)에 두었다: 비클러스터형 기본 키와 이름이 뒤에 오는 클러스터형 인덱스, 클러스터형 고유 키와 비클러스터형 기본 키, 기본 키 없는 클러스터형
고유 키, 힙의 비클러스터형 기본 키, 이름이 뒤에 오는 클러스터형 고유 인덱스, 클러스터형 기본 키만 있는 테이블.

- 고치기 전에 본 것: 이 모델의 테이블 DDL(DDL 탭, Generate SQL ▸ DDL)은 인덱스에 `CLUSTERED`를, 기본 키에 `NONCLUSTERED`를 쓰지 않았고 인덱스는
  이름 순이었다. 그 글을 빈 DB에서 실행하면 오류는 없지만 14개 인덱스 가운데 7개가 다르게 만들어졌다: 비클러스터형 기본 키는 클러스터형으로(힙이던
  테이블도 클러스터형 테이블로), 따로 선 클러스터형 인덱스·클러스터형 고유 키·클러스터형 고유 인덱스는 비클러스터형으로.
- 원인:
  - 이 모델은 인덱스가 클러스터형인지 안다. 인덱스를 JDBC `getIndexInfo`(서버의 `sp_statistics`)로 읽고, 그 `TYPE`이 클러스터형이면 1
    (`tableIndexClustered`), 아니면 3이며, ext.generic `IndexCache`가 그것을 인덱스 종류 `CLUSTERED`·`OTHER`로 둔다. 추가 질의가 필요 없다. 그런데
    인덱스 글(`SQLIndexManager`의 `CREATE [UNIQUE] INDEX`)은 종류를 쓰지 않는다.
  - 기본 키는 `getPrimaryKeys`(`sp_pkeys`)로 읽어 키가 인덱스를 들지 않고, 키 선언(`GenericPrimaryKeyManager`)은 `PRIMARY KEY`만 쓴다.
  - 인덱스 목록은 이름 순이다(`JDBCCompositeCache`가 이름으로 정렬).
- 고친 것(ext.mssql, SQL Server 항목만):
  - 인덱스: `SQLServerGenericIndexManager.appendIndexModifiers`가 클러스터형 인덱스에 `CLUSTERED`를 붙인다(`CREATE [UNIQUE] CLUSTERED INDEX`).
    비클러스터형은 서버의 기본이라 아무것도 붙이지 않아 그 글은 전과 같다.
  - 기본 키: 새 `SQLServerGenericUniqueKeyManager`(ext.mssql `plugin.xml`에 관리자 한 줄)가 저장된 기본 키의 인덱스(테이블 인덱스 목록에서 키
    이름)가 클러스터형이 아니면 `PRIMARY KEY NONCLUSTERED`로 쓴다. 테이블 DDL은 키를 쓰기 전에 인덱스를 읽어 두므로 캐시에서 찾는다. 테이블 관리자가
    그 관리자를 찾도록 키의 자식 형식을 `SQLServerGenericUniqueKey`로 바꿨다. 클러스터형 기본 키(기본)와 새 키(인덱스가 없음)는 전과 같다.
  - 순서: `SQLServerGenericTableManager.getNestedOrderedCommands`가 클러스터형 인덱스를 첫 인덱스 자리로 옮긴다(전용 드라이버의 결함 610과 같다,
    [mssql-schema-ddl.md](mssql-schema-ddl.md) "인덱스의 순서"). 나머지는 이름 순이다.
  - 고유 키는 이 모델이 읽지 않는다(`getPrimaryKeys`뿐). 고유 제약 조건은 같은 이름의 고유 인덱스로 읽혀 `CREATE UNIQUE [CLUSTERED] INDEX`로
    쓰이므로 클러스터형은 인덱스 쪽에서 맞는다(아래 "남긴 것").
  - Sybase 항목(메타 모델의 `isSqlServer`가 거짓)은 세 가지 모두 전과 같다. Sybase ASE도 `CLUSTERED`를 받지만 서버가 없어 확인할 수 없어 바꾸지
    않았다.
- 확인(앱 안 시험 코드가 Object Details의 DDL 탭과 Generate SQL ▸ DDL을 읽음, 다른 연결의 sqlcmd로 본 카탈로그):
  - DDL 탭과 Generate SQL ▸ DDL(여섯 테이블): 비클러스터형 기본 키가 `PRIMARY KEY NONCLUSTERED`, 클러스터형 인덱스·고유 인덱스가
    `CREATE [UNIQUE] CLUSTERED INDEX`로 다른 인덱스보다 먼저 나온다. 클러스터형 기본 키만 있는 테이블의 글은 바이트 단위로 같다(SHA-256).
    다른 글은 그 줄만 다르다.
  - 그 Generate SQL 글을 빈 DB에서 실행해 오류 0, `sys.indexes`의 종류(클러스터형·비클러스터형)·고유·기본 키·열과 방향이 원본과 같다(14개 중 차이
    0, 고치기 전 7개 다름). 남는 차이는 고유 제약 조건이 고유 인덱스가 되는 것과 필터 인덱스의 필터가 없는 것으로, 고치기 전과 같다(아래 "남긴 것").
  - 테이블·DB를 새로 고친 뒤 같은 글. 메타 모델을 Sybase로 둔(시험 코드가 `isSqlServer`를 거짓으로 바꿈) 같은 Generate SQL 글은 고치기 전 글과
    바이트 단위로 같다.
  - 다시 연결한 뒤에도 비클러스터형 기본 키가 `PRIMARY KEY NONCLUSTERED`로 나온다(결함 615에서 확인, 아래 "일반 SQL Server 모델의 동시 메타데이터
    읽기").

## 일반 SQL Server 모델의 동시 메타데이터 읽기 (2026-12-20, 결함 615)

결함 612에서 찾은 것(`chromite/defect-615-mssql-generic-keys-after-reconnect`). 시험 환경은 결함 612와 같다: SQL Server 2022, jTDS 항목을 흉내 낸
예전 MS 드라이버 항목(Microsoft JDBC 드라이버, jTDS 항목의 매개변수 `query-get-active-db`, `query-set-active-db`), 연결의 기본 DB는 `master`, 테이블은
다른 DB(`chr_615`)에 두었다: 비클러스터형 기본 키와 인덱스가 있는 테이블, 그 테이블을 가리키는 외래 키가 있는 테이블, 기본 키만 있는 테이블.

- 고치기 전에 본 것:
  - 테이블의 Object Details(DDL 탭)를 연 채 끊었다 다시 이으면, 그 뒤 테이블을 찾거나 DDL을 읽는 일이 자주 실패했다(다시 연결 다섯 번 중 두 번,
    세 번 중 한 번): 15250 "The database name component of the object qualifier must be the name of the current database", "The result set is
    closed", 그 뒤로 그 연결이 닫힐 때까지 586 "The prepared statement handle … is not valid in this context". 어느 시스템 프로시저가 망가지느냐에
    따라 테이블을 찾지 못하거나, 키 목록만 읽지 못해 DDL이 기본 키 대신 읽기 오류 주석과 같은 이름의 `CREATE UNIQUE INDEX`를 썼다(결함 612).
  - 쿼리 창에서 SQL을 실행하는 것은 조건이 아니다. 실행하지 않고 다시 연결만 해도 났고, 문서를 모두 닫고 다시 연결하면 나지 않았다.
  - 같은 순서에서 전용 드라이버(SQL Server 공급자, 같은 Microsoft 드라이버) 연결은 다시 연결 다섯 번 모두 맞았다(시스템 카탈로그를 DB 이름을 붙여
    읽는다). 쿼리 창 세션의 DB(`SELECT DB_NAME()`)는 고치기 전에도 `master`로 남았다(쿼리 창은 제 세션을 쓴다).
- 원인:
  - Microsoft JDBC 드라이버의 메타데이터 메서드(`getTables`, `getColumns`, `getPrimaryKeys`, `getImportedKeys`, `getIndexInfo` 들)는 카탈로그를
    받으면, 드라이버가 기억한 현재 DB와 다를 때 연결의 DB를 그 카탈로그로 바꾸고(`setCatalog`), 연결마다 카탈로그 이름으로 캐시하는 준비된 문장으로
    시스템 프로시저(`sp_tables`, `sp_pkeys`, `sp_statistics`, `sp_fkeys` 들)를 부르고, DB를 되돌린다. 이 세 걸음은 원자적이지 않다.
  - 일반 모델은 개체의 카탈로그를 넘겨 JDBC 메타데이터를 읽고(ext.generic `GenericMetaModel`), 한 메타데이터 연결에서 여러 작업이 동시에 읽는다.
    다시 연결한 뒤에는 캐시가 비어, 열린 문서들이 노드를 다시 찾으며(`DocumentNodeBinding`) 같은 테이블 목록을 동시에 읽었다.
  - 그러면 한 작업이 DB를 바꾼 사이 다른 작업은 바꿀 필요가 없다고 보고, 앞 작업이 되돌린 뒤 그 프로시저가 `master`에서 돌아 15250이나 빈 결과가
    된다. `master`에서 준비된 문장이 개체 DB의 이름으로 캐시되어, 그 연결에서는 그 뒤 늘 586이다. 다시 연결하면 새 연결이라 사라지지만 또 일어날
    수 있다.
  - 드라이버만으로 재현된다: 한 연결에서 두 스레드가 같은 테이블의 `getTables`·`getPrimaryKeys`·`getIndexInfo`를 부르면 다섯 번 모두 15250·586·빈
    결과가 났고, 각 호출을 한 잠금 안에서 부르면 0이었다.
- 고친 것(ext.mssql): 일반 SQL Server 데이터 소스의 세션을 새 `SQLServerGenericConnectionImpl`로 만든다(`SQLServerGenericDataSource.createConnection`).
  이 세션은 드라이버의 `DatabaseMetaData` 호출과 연결의 `getCatalog`·`setCatalog`를 그 JDBC 연결 하나의 잠금 안에서 부른다. 한 연결은 한 번에 한
  명령만 보내므로 잃는 동시성은 없다. ext.generic의 읽기는 그대로다. 앱이 세션의 DB를 바꾸는 일은 더하지 않았다(드라이버가 메타데이터 연결에서
  바꾸고 되돌리는 것은 전과 같다). jTDS처럼 카탈로그를 받아도 DB를 바꾸지 않는 드라이버는 결과가 같다.
- 확인(앱 안 시험 코드가 Object Details의 DDL 탭을 읽음, 쿼리 창의 실행):
  - DDL 탭을 연 채 쿼리 창에서 `SELECT DB_NAME()`을 실행하고 끊었다 다시 이은 뒤 두 테이블의 DDL이 기본 키(`PRIMARY KEY NONCLUSTERED`)·인덱스·
    외래 키를 모두 쓴다.
  - 세 테이블의 Object Details를 연 채 다시 연결 열 번, 매번 세 테이블의 DDL: 읽기 오류 0, 기본 키·외래 키가 모두 나온다. 앱 기록에 15250·586이
    없다.
  - 메타데이터 세션 네 스레드가 같은 테이블의 테이블·기본 키·인덱스를 열 번씩 동시에 읽고 한 스레드가 `getCatalog`를 읽음(두 차례): 120번 모두
    행을 읽었고 오류 0, `getCatalog`는 늘 `master`.
  - 쿼리 창의 `SELECT DB_NAME()`은 메타데이터를 읽는 동안과 뒤, 다시 연결한 뒤에도 `master`.

## 일반 모델 카탈로그의 스키마 목록 동시 읽기 (2026-12-20, 결함 617)

결함 615에서 찾은 것(`chromite/defect-617-generic-schema-cache-race`).

- 고치기 전에 본 것:
  - 일반 모델(ext.generic)의 카탈로그는 스키마 목록을 처음 읽을 때 막지 않았다(`GenericCatalog.getSchemas`). 다시 연결하면 데이터 소스와
    카탈로그가 새로 만들어지고, 열린 문서들이 노드를 한꺼번에 다시 찾으며(`DocumentNodeBinding`) 같은 카탈로그 노드의 자식을 읽는다. 노드는 먼저
    끝난 읽기의 목록 하나를 두지만([navigator-children-read.md](navigator-children-read.md)), 읽기마다 카탈로그의 목록을 새 스키마 객체로 다시
    채웠으므로 카탈로그에는 마지막에 끝난 목록이 남았다. 그래서 노드는 캐시에 없는 스키마 객체를 들고, 캐시에서 얻은 개체(이름으로 찾은 스키마와
    그 테이블, 외래 키가 가리키는 테이블)로 노드를 찾으면(`DBNModel.getNodeByObject`) 찾지 못했다. 그 스키마의 테이블 목록도 노드 쪽과 캐시 쪽에
    따로 있었다.
  - 일반 공급자 SQL Server 항목(결함 615와 같은 시험 구성, 개체는 연결의 기본 DB가 아닌 scratch DB)에서 세 스키마의 테이블 다섯 개의 Object
    Details를 연 채 다시 연결 15번: 15번 모두 스키마 노드 4개가 모두 캐시 밖의 객체를 들었고, 캐시의 테이블과 외래 키가 가리키는 테이블의 노드를
    찾지 못했다. 문서는 모두 다시 붙었다(문서는 노드의 객체를 쓴다). 문서 하나만 열면 다섯 번 모두 맞았다(동시 읽기가 조건이다). 앱 기록에는 이
    실패가 남지 않는다.
  - 일반 PostgreSQL 항목(PostgreSQL (Old), 카탈로그 `postgres`)에서도 문서 셋을 연 채 다시 연결 다섯 번이 모두 같았다.
  - 시험 코드로 새 카탈로그 객체에서 여덟 스레드가 한순간에 스키마 목록을 읽으면 매번 목록이 8개 생겼다(SQL Server 20번, PostgreSQL 10번).
- 원인: 위의 막지 않은 처음 읽기. ext.generic의 다른 지연 읽기는 막혀 있다: 테이블·인덱스·키·트리거·시퀀스·시노님은 `JDBCObjectCache` 계열
  캐시가 캐시 잠금 안에서 한 번 읽고, 프로시저·패키지 목록은 컨테이너 잠금 안에서 한 번 읽으며(앱 변경 361), 데이터 소스의 카탈로그와 뿌리
  스키마는 연결할 때(`GenericDataSource.initialize`) 읽는다.
- 고친 것(ext.generic `GenericCatalog`): 스키마 목록을 카탈로그 잠금 안에서 한 번만 읽는다. 잠금을 기다린 작업은 다 읽은 목록을 받는다. 새로
  고침(`refreshObject`)도 같은 잠금 안에서 목록을 비워, 그 전에 시작한 읽기가 끝난 뒤 옛 목록을 되살리지 않는다. 새로 고침 뒤에는 탐색기가 옛
  노드에 새 객체를 넣는다(`DBNDatabaseNode.reloadChildren`). 전용 드라이버의 모델은 이 코드를 쓰지 않는다.
- 확인(고친 빌드, 같은 시험 구성):
  - SQL Server 문서 다섯 개를 연 채 다시 연결 15번, 일반 PostgreSQL 문서 셋을 연 채 다시 연결 10번: 모두 노드의 스키마 객체가 캐시의 것이고, 캐시의
    테이블과 외래 키가 가리키는 테이블의 노드를 찾았으며, 문서가 모두 다시 붙었다.
  - 시험 코드의 여덟 스레드: 매번 목록 하나(SQL Server 20번, PostgreSQL 10번). 고치기 전 이 시험에서 남던 쿼리 관리자 경고(동시에 연 문장의
    기록을 찾지 못함) 56건이 0건이 되었다.
  - 개체 탐색기에서 DB 노드를 새로 고친(F5) 뒤 스키마 노드가 캐시의 새 객체를 들고 열린 문서가 다시 붙었다. 일반 PostgreSQL 연결의 DB·Tables 폴더
    펼치기와 새로 고침도 같은 목록을 보였다.

## 일반 SQL Server 모델의 테이블 통계 (2026-12-20, 결함 620)

결함 617에서 찾은 것(`chromite/defect-620-generic-mssql-table-stats`). 시험 환경은 결함 615와 같다: SQL Server 2022, jTDS 항목을 흉내 낸 예전 MS
드라이버 항목(jTDS 항목의 매개변수 `query-get-active-db`, `query-set-active-db`), 연결의 기본 DB는 `master`, 테이블은 다른 DB(`chr_620`)에 두었다:
힙(비클러스터형 기본 키, LOB 열), 클러스터형 테이블(비클러스터형 인덱스와 필터 인덱스), 필터 인덱스 없는 클러스터형 테이블, 크기가 다른 네
파티션으로 나눈 클러스터형 테이블, 빈 테이블, 다른 스키마(`dbo`)의 같은 이름 테이블. 같은 항목에 드라이버 매개변수 `omit-catalog`를 켠 "카탈로그
없는 연결"(기본 DB `chr_620`)과 전용 드라이버(SQL Server 공급자) 연결도 같은 테이블로 확인했다.

- 고치기 전에 본 것:
  - 일반 공급자 연결의 Object Details(Properties)에서 Table size와 Row Count가 비었다. 앱 기록에 속성마다 ClassCastException
    (`SQLServerGenericTable`을 `SQLServerTable`로)이 남고, 연결을 끊으면 통계 문장마다 "is not closed" 경고가 남았다(열 번 읽어 열 개).
  - 카탈로그 없는 연결에서는 같은 두 값이 NullPointerException으로 비었다.
  - 전용 드라이버도 값이 틀렸다: 필터 인덱스가 있는 테이블은 행 수 1250(필터 인덱스의 행)·크기 72 KB, 파티션된 테이블은 행 수 701(한
    파티션)·크기 328 KB였다(실제 5000행 3672 KB, 3700행 1504 KB). 스키마 단위로 읽으면 파티션된 테이블이 1000행이었다. 힙과 필터 인덱스 없는
    클러스터형 테이블은 맞았다.
- 원인:
  - 두 모델이 쓰는 통계 문장(`SQLServerUtils.prepareTableStatisticLoadStatement`)이 한 테이블을 읽을 때 테이블을 전용 모델의 `SQLServerTable`로
    바꿔 개체 id를 넣었다. 일반 모델의 테이블은 그 형식이 아니고 개체 id도 없다. 예외가 문장을 돌려주기 전에 나서, 호출한 쪽의 try-with-resources가
    닫을 문장이 없었다. 카탈로그가 없으면 시스템 테이블 이름을 만들며 카탈로그 이름을 읽었다.
  - 문장이 `GROUP BY t.name, p.rows`로 모든 인덱스의 파티션을 행 수마다 나눠, 파티션된 테이블과 필터 인덱스가 있는 테이블은 한 테이블에 여러 행이
    나왔다. 한 테이블을 읽으면 첫 행, 스키마를 읽으면 마지막 행이 남았다.
- 고친 것(ext.mssql):
  - 문장이 두 테이블 형식이 모두 가진 것으로 찾는다: 테이블의 DB(시스템 테이블 이름, 카탈로그가 없으면 세션의 DB), 스키마 이름, 테이블 이름. 일반
    모델은 JDBC 메타데이터로 읽은 스키마에 스키마 id가 없고(0), 테이블에 개체 id가 없다. Sybase 문장은 소유자 uid와 테이블 이름(`o.name`)으로
    읽는다(메타 모델의 `isSqlServer`로 가른다, 테이블 이름은 아래 결함 623 절에서 고침).
  - SQL Server 문장은 테이블마다 한 행이다: 행 수는 힙·클러스터형 인덱스(인덱스 0·1)의 모든 파티션 행의 합, 크기는 모든 인덱스·파티션·할당 단위
    (행 안, 행 넘침, LOB)의 페이지 합(`sp_spaceused`의 reserved·used와 같다). 할당 단위를 파티션마다 먼저 더한 뒤 붙여 파티션의 행을 한 번만 센다.
    전용 드라이버도 같은 문장을 쓴다(SQL을 두 벌 두지 않는다). 그래서 전용 드라이버의 파티션된 테이블·필터 인덱스가 있는 테이블의 값도 테이블
    전체 값으로 바뀐다. 다른 테이블의 값은 그대로다.
  - 매개변수를 넣다 실패하면 문장을 닫고 예외를 던진다.
  - `SQLServerGeneric*` 클래스가 부르는 다른 `SQLServerUtils` 메서드(설명 문장, `CREATE`를 `ALTER`로, 시스템 스키마 이름, 정의 읽기 들)에는 같은
    형 변환이 없다.
- 확인(앱 안 시험 코드가 Object Details의 Properties 탭을 읽음, 다른 연결의 sqlcmd로 본 `sp_spaceused`와 `sys.dm_db_partition_stats`):
  - 일반 공급자 연결: 힙 3500행 5.1M(5332992 바이트 = 5208 KB), 클러스터형 5000행 3672 KB, 필터 인덱스 없는 클러스터형 2500행 1360 KB, 파티션된
    테이블 3700행 1504 KB, 빈 테이블 0, `dbo.t_heap` 3행 72 KB. 모두 `sp_spaceused`의 rows·reserved와 같다. 스키마 단위로 읽은 값도 같다.
  - 전용 드라이버: 힙·필터 인덱스 없는 클러스터형·빈 테이블·`dbo.t_heap`의 Total row count·Total bytes·Used bytes는 고치기 전과 같다. 필터 인덱스가
    있는 테이블과 파티션된 테이블은 위의 틀린 값에서 5000행 3672 KB(used 3400 KB), 3700행 1504 KB(used 1040 KB)로 바뀌어 `sys.dm_db_partition_stats`와
    같다.
  - 카탈로그 없는 연결: 같은 값(힙 3500행 5.1M, 파티션된 테이블 3700행 1.5M, `dbo.t_heap` 3행 72K).
  - 테이블을 새로 고친 뒤, 다시 연결한 뒤에도 같은 값. 앱 기록에 ClassCastException·NullPointerException이 없고, 연결을 끊어도 "is not closed"
    경고가 없다.
  - Sybase 항목은 Sybase 서버가 없어 실행하지 못했다(문장은 그대로).

## 일반 모델의 루틴 매개변수 동시 읽기 (2026-12-20, 결함 619)

결함 617에서 찾은 것(`chromite/defect-619-generic-procedure-params-race`). 시험 환경: 일반 PostgreSQL 항목(PostgreSQL (Old), 드라이버 PgJDBC
42.7.14, PostgreSQL 17, 카탈로그 `postgres`)의 scratch 스키마에 매개변수 셋인 함수, 같은 이름의 함수 넷(매개변수 0~3개), 테이블 반환 함수,
INOUT 매개변수가 있는 프로시저, 같은 이름의 프로시저 둘(매개변수 1·2개). 일반 SQL Server 항목(결함 615와 같은 구성)의 scratch DB에
`nvarchar` OUTPUT·`nchar` 매개변수가 있는 프로시저, 매개변수 없는 프로시저, 스칼라 함수.

- 고치기 전에 본 것:
  - 시험 코드로 새 스키마 객체에서 여덟 스레드가 한순간에 같은 루틴의 매개변수를 읽으면 10번 모두 겹쳤다: 매개변수 4개(반환 값 포함)인 함수가
    32개, INOUT 프로시저가 2개에서 16개, 같은 이름의 프로시저 둘이 16·24개. 같은 이름의 프로시저 둘을 스레드마다 나누어 읽어도 10번 모두 겹쳤다.
  - 루틴 다섯(같은 이름의 프로시저 둘 포함)의 Object Details를 연 채 다시 연결 10번(매번 다섯 문서의 Procedure parameters 탭을 한꺼번에 보임):
    10번 모두 같은 이름의 프로시저 둘의 탭과 모델 목록이 겹쳤다(2·3행이 4~6·6~9행). 몇 번은 탭이 "Could not read Procedure parameters:
    Unexpected error (internal error)"였다. 채우는 중인 목록을 탐색기 노드가 읽다 난 `ConcurrentModificationException`이다(앱 기록 8건). 겹친
    목록은 루틴 노드를 새로 고쳐도 그대로였고, 스키마 노드를 새로 고쳐야 없어졌다.
  - 일반 SQL Server 모델은 고치기 전에도 맞았다. 같은 이름의 루틴이 없고 `SQLServerGenericProcedure`가 프로시저마다 잠근다.
- 원인: `GenericProcedure.getParameters`가 목록이 null인지를 잠금 없이 보고 읽었다. 읽기(`loadProcedureColumns`)는 컨테이너의 같은 이름 루틴
  모두에 결과 행을 덧붙이므로(위치가 줄면 다음 루틴), 함께 읽은 작업 수만큼 같은 이름의 루틴 모두에 행이 또 붙었고, 다른 작업은 채우는 중인
  목록을 받았다. 루틴마다 잠그면 같은 이름의 루틴들을 서로 다른 작업이 읽을 때 막지 못한다. 또 행이 하나도 없는 루틴은 읽은 뒤에도 목록이 null로
  남아, 그 루틴을 물을 때마다 다시 읽어 같은 이름의 다른 루틴에 행을 또 붙였다(코드로 확인. 이 시험의 PostgreSQL 루틴은 모두 행이 있다).
- 고친 것(ext.generic `GenericProcedure`):
  - 매개변수를 컨테이너 잠금 안에서 한 번만 읽는다. 컨테이너 잠금은 루틴 목록을 읽고 새로 고칠 때의 잠금(`GenericObjectContainer`의
    `loadProcedures`·`refreshObject`, 앱 변경 361)이라 읽는 사이에 목록이 바뀌지 않고, 읽기 안에서 목록을 읽을 때 잡는 잠금과 같아 잠금 순서가
    하나다. 이름마다 잠그려면 컨테이너에 잠금 표가 들고 그 잠금 안에서 컨테이너 잠금을 또 잡는다. 매개변수는 메타데이터 연결 하나로 읽으므로
    잃는 동시성은 적다.
  - 읽었는지는 목록이 아니라 표시(`parametersRead`)로 안다. 한 읽기가 같은 이름의 루틴 모두를 읽은 것으로 표시하므로(행이 없는 루틴은 빈 목록)
    다시 읽지 않는다. 잠금을 기다린 작업은 다 읽은 목록을 받는다. 읽기를 시작할 때 아직 읽지 않은 루틴의 목록을 비워 중간에 실패한 읽기가 남긴
    행이 섞이지 않고, 이미 읽은 루틴의 목록에는 행을 붙이지 않는다.
  - `loadProcedureColumns`를 바로 부르는 하위 클래스(Altibase 계열)도 같은 잠금과 표시를 거친다. `loadProcedureColumns`를 재정의한 드라이버
    (Firebird, HANA, Mimer, Altibase 패키지 루틴)는 `getParameters`의 잠금 안에서 자기 읽기를 한다.
  - 루틴 노드의 새로 고침(정의만 다시 읽음)은 그대로다. 행을 루틴에 나누는 방식과 한 읽기가 표시하는 루틴은 결함 624에서 특정 이름을 보도록
    바꿨다(아래 "일반 모델의 겹쳐 쓴 함수").
  - 일반 SQL Server 모델(ext.mssql `SQLServerGenericProcedure`)은 바꾸지 않았다. 그 프로시저 잠금은 읽은 매개변수를 한 번만 고치는 일
    (`completeParameters`, 결함 558)을 지켜 여전히 필요하다. 잠금 순서는 프로시저 다음 컨테이너 하나이고, 컨테이너 잠금 안에서 프로시저 잠금을
    잡는 곳은 없다.
- 확인(고친 빌드, 같은 시험 구성):
  - 여덟 스레드 시험: 함수, INOUT 프로시저, 같은 이름의 프로시저(한 루틴을 함께, 나누어), 같은 이름의 함수 모두 10번씩 목록 하나로 맞다.
  - 루틴 다섯의 Object Details를 연 채 다시 연결 10번: 10번 모두 탭과 모델 목록이 맞다(같은 이름의 프로시저 2·3행). 앱 기록에
    `ConcurrentModificationException`과 목록 읽기 오류가 없다.
  - 루틴 노드, 스키마 노드, DB 노드를 새로 고친 뒤 루틴의 매개변수와 매개변수 노드가 맞다(겹침·빠짐 없음). 스키마를 새로 고친 뒤 연 탭도 맞다.
  - 스키마 새로 고침과 매개변수 읽기를 한순간에(여섯 스레드와 새로 고침, 10번): 새로 고친 스키마가 가진 루틴은 모두 맞다. 새로 고침 전 객체
    (스키마가 더는 갖지 않음)는 새로 고침보다 먼저 읽었으면 맞는 목록이고, 나중이면 고치기 전과 같은 "Internal error - cannot read columns …
    not found in container"다(고치기 전에는 여기에 겹침도 있었다). 탐색기는 새로 고칠 때 노드의 객체를 새 객체로 바꾼다.
  - 일반 SQL Server: 매개변수(`nvarchar(10)`, `nchar(4)`, 매개변수 없는 프로시저 0개), 여덟 스레드 시험, 루틴·스키마 새로 고침, Object
    Details를 연 채 다시 연결 5번이 고치기 전과 같다.
- ext.generic의 다른 지연 읽기: 테이블·뷰 DDL, 루틴·트리거 정의, 행 수는 값 하나를 읽어 두는 것이라 동시에 읽어도 겹치지 않는다(같은 글을 두 번
  읽을 뿐). 인덱스·키·외래 키의 열은 객체 캐시가 캐시 잠금 안에서 채운다. 바꾸지 않았다.

## 일반 공급자 SQL Server 연결이 다시 열면 전용 드라이버가 되는 것 (2026-12-21, 결함 622)

결함 620에서 본 것(`chromite/defect-622-generic-connection-driver-switch`). 코드는 바꾸지 않았다. 의도된 드라이버 대체이고 사용자가 만드는 연결에는
일어나지 않는다.

- 보고: 일반 공급자 SQL Server 항목으로 만든 연결이 앱을 다시 시작하면 알림 없이 전용 SQL Server 드라이버의 연결이 되었다. 그 연결은 결함 569~620의
  시험 구성(예전 MS 드라이버 항목 `mssql:mssql_jdbc_legacy`에 jTDS 항목의 매개변수 `query-get-active-db`, `query-set-active-db`)으로 만든 것이다.
- 사실: 결함 568 절의 대체다. ext.mssql `plugin.xml`에서 전용 공급자의 `microsoft` 항목이 `<replace provider="mssql" driver="mssql_jdbc_legacy"/>`로
  그 항목을 대체한다(upstream이 2023-02에 예전 드라이버를 없애며 넣은 것, dbeaver/dbeaver#19164). 레지스트리가 시작할 때 대체 관계를 잇고
  (`DataSourceProviderRegistry`의 `setReplacedBy`), 대체된 항목은 새 연결과 연결 편집의 드라이버 목록에 없다(`DataSourceProviderDescriptor.getEnabledDrivers`,
  `DriverSelectionPanel.getConnectableDrivers`). 저장된 연결은 읽을 때 대체한 드라이버로 열린다(`DataSourceSerializerModern`의 연결 읽기와
  `getReplacementDriver`). 그래서 이 연결은 앱 안 시험 코드가 대체를 건너뛰고(`getOriginalDriver`) 만들 때만 생기고, 그 실행 안에서만 일반 모델이다.
- 저장: 처음 저장은 `provider: mssql`, `driver: mssql_jdbc_legacy`다. 다시 읽은 뒤 저장하면 `provider: sqlserver`, `driver: microsoft`,
  `original-provider: mssql`, `original-driver: mssql_jdbc_legacy`가 되고, 그 뒤로 읽어도 같은 드라이버다. 연결의 설정(호스트, 포트, 기본 DB, 연결 속성,
  처음 카탈로그, 저장한 비밀번호)은 그대로 넘어가고 연결은 같은 기본 DB에서 열린다. 넘어가지 않는 것은 대체된 항목의 드라이버 매개변수다. 그 값은
  저장되지 않으므로(`DriverDescriptorSerializerLegacy`가 대체된 항목을 뺀다) 사용자가 둔 값일 수 없고, 전용 드라이버에는 필요 없다. 알림이나 기록
  줄은 없다(upstream과 같다).
- 같은 공급자의 다른 항목: 사용자가 드라이버 관리자에서 만든 드라이버(복사 포함)는 새 ID를 받고 대체 정보를 물려받지 않아, 그 드라이버의 연결은
  다시 시작한 뒤에도 그 드라이버의 일반 모델이다. 예전 jTDS 항목(`mssql_jtds_legacy`)은 대체되지 않고 그 연결도 그대로다. `drivers.xml`에 대체된
  항목의 ID로 적힌 설정은 그 항목에만 들어가고 대체한 전용 드라이버를 바꾸지 않는다.
- 시험 코드에서 다시 시작해도 남는 일반 SQL Server 연결이 필요하면 일반 공급자에 드라이버를 만들어 쓴다(예: "SQL Server (Old driver, jTDS)"의 복사본에
  Microsoft 드라이버 클래스, URL 틀, 라이브러리).
- 확인(SQL Server 2022, `chr_622`, 앱 안 시험 코드, 같은 scratch 작업 공간·설정·데이터 폴더로 다시 시작 두 번):
  - 첫 실행: 매개변수 없는 예전 MS 항목의 연결, 결함 620처럼 매개변수를 넣은 그 항목의 연결, 예전 jTDS 항목의 연결, 일반 공급자의 사용자 드라이버
    (jTDS 항목의 복사본, Microsoft 드라이버)의 연결, 전용 드라이버의 연결. 예전 MS 항목과 사용자 드라이버의 연결은 `SQLServerGenericDataSource`,
    전용 드라이버는 `SQLServerDataSource`이고 셋 다 `SELECT DB_NAME()`이 `chr_622`다.
  - 다시 시작한 뒤: 예전 MS 항목의 두 연결은 `sqlserver:microsoft`(원래 `mssql:mssql_jdbc_legacy`), `SQLServerDataSource`, 매개변수 없음, 기본 DB
    `chr_622`, 연결 속성·처음 카탈로그·저장한 비밀번호가 그대로이고 `SELECT DB_NAME()`이 `chr_622`다. 사용자 드라이버의 연결은 그 드라이버와
    매개변수 그대로 `SQLServerGenericDataSource`, jTDS 항목의 연결은 `mssql:mssql_jtds_legacy` 그대로다(jTDS 라이브러리가 없어 잇지는 않았다).
    Registered Servers의 연결 아이콘은 전과 같다.
  - 두 번째로 다시 시작한 뒤(`drivers.xml`에 예전 MS 항목의 ID로 다른 포트와 설명을 손으로 넣음): 바뀐 연결은 그대로 `sqlserver:microsoft`이고,
    그 설정은 예전 MS 항목에만 들어가 전용 드라이버의 포트와 설명은 그대로다.

## 일반 공급자 Sybase 항목의 한 테이블 통계와 SQL Server의 Pages (2026-12-21, 결함 623)

결함 620에서 코드로 본 것(`chromite/defect-623-sybase-table-stats-name`).

- Sybase 한 테이블 통계: 같은 통계 문장(`SQLServerUtils.prepareTableStatisticLoadStatement`)의 Sybase 분기가 테이블을 `AND 'name'=?`로 찾고
  `ORDER BY 'name'`으로 정렬했다. ASE에서 작은따옴표는 늘 글자를 감싼다. 식별자는 큰따옴표(`set quoted_identifier on`일 때)나 대괄호로만 감싼다
  (SAP ASE 16.0 문서 "Delimited Identifiers", "Bracketed Identifiers"). 그래서 글자 "name"을 테이블 이름과 견주어 한 테이블을 읽으면 행이 없고
  (Table size·Row Count·Pages가 채워지지 않음), 정렬은 상수로 했다. 이제 `AND o.name = ?`, `ORDER BY o.name`이다. 선택 목록의 별칭(`AS 'name'`처럼 따옴표로
  감싼 열 제목)은 T-SQL의 열 제목 문법이라 그대로 둔다. ASE는 `ORDER BY o.name`의 `o.name`을 같은 이름의 별칭(`convert(varchar(100), o.name)`)으로
  읽을 수 있는데, 어느 쪽이든 이름 순서다. 스키마 단위로 읽는 문장(`collectObjectStatistics`)은 이름을 견주지 않고, 정렬만 바뀐다.
- 같은 실수: ext.mssql의 다른 Sybase 문장(루틴 목록, 루틴·뷰·트리거의 정의, 트리거 목록, 스키마 목록, 시스템 뷰 확인)에는 작은따옴표로 감싼 열
  이름이 없다. 작은따옴표는 글자 값(`'P'`, `'SF'`, `'TR'`, `'U'`)에만 쓴다.
- SQL Server의 Pages: 일반 SQL Server 모델의 Pages 속성은 Sybase만 채워 SQL Server에서는 늘 0이었다. SQL Server 문장이 이미 읽는 모든 페이지의 합을
  `pages`로 함께 돌려주고, 두 서버 모두 그 값을 Pages에 넣는다. Sybase의 Table size가 `pages`(데이터 페이지) × 페이지 크기이듯, SQL Server의
  Table size도 `pages` × 8 KB(`sp_spaceused`의 reserved)다. 전용 드라이버는 이 열을 읽지 않는다(Pages 속성이 없다).
- 확인:
  - SQL Server 2022(`chr_623`, 결함 620과 같은 테이블들, `master`에서 DB 이름을 붙여 실행): 바뀐 문장의 스키마 단위 결과는 힙 3500행 651쪽 5208 KB,
    필터 인덱스가 있는 클러스터형 5000행 459쪽 3672 KB, 필터 인덱스 없는 클러스터형 2500행 170쪽 1360 KB, 파티션된 테이블 3700행 188쪽 1504 KB,
    빈 테이블 0, 한 테이블(`dbo.t_heap`) 3행 9쪽 72 KB. 쪽 수는 `sys.dm_db_partition_stats`의 reserved 쪽 수와, 크기는 `sp_spaceused`의 reserved와
    같다(행 수·크기는 결함 620의 값 그대로).
  - Sybase: 서버가 없어 실행하지 못했다. 문장은 코드로만 확인했다.

## Altibase 계열과 CUBRID의 루틴 매개변수 동시 읽기 (2026-12-21, 결함 625)

결함 619에서 코드로 찾은 것(`chromite/defect-625-altibase-cubrid-param-locking`). Altibase·CUBRID 서버가 없어 시험 코드로 확인했다: 빌드한 번들의
진짜 루틴 클래스(`AltibaseProcedureStandAlone`, `AltibaseProcedurePackaged`, `CubridProcedure`)를 Mockito로 흉내 낸 JDBC 객체 위에서 부르고,
결과 집합은 매개변수 3행을 한 행에 5ms씩 돌려준다. 여덟 스레드가 한순간에, 또는 3ms씩 늦게 매개변수를 묻는 것을 10번씩 했다.

- 고치기 전에 본 것(결함 619가 들어간 일반 모델 위):
  - Altibase 독립 루틴: 읽기는 일반 모델의 잠금 안에서 한 번이었지만, 늦게 온 스레드가 채우는 중인 목록(1·2행)을 받거나 목록을 도는 중에
    `ConcurrentModificationException`을 냈다(10번 모두). `getParameters`가 자기 목록이 null인지만 보고, 첫 행이 들어가면 그 목록을 돌려줬다.
  - Altibase 패키지 루틴: 잠금도 표시도 없어 스레드마다 읽어 3행이 17~24행이 되었다(10번 모두. 24보다 적은 것은 `ArrayList`에 동시에 넣다 잃은 행,
    빈 칸도 있었다). 늦게 온 스레드들은 `ConcurrentModificationException`.
  - CUBRID(`getParams`, 탐색기의 매개변수 노드): 패키지 루틴과 같다(3행이 10~21행, 한 번은 `ArrayIndexOutOfBoundsException`). 또 상위 클래스의
    `getParameters`가 불리면 `loadProcedureColumns`가 트리의 목록에 행을 한 번 더 붙였다(차례로 불러도 3행이 6행).
  - 셋 모두 첫 읽기가 2행에서 실패하면(연결 끊김) 다음에 물어도 그 2행이 남았다(다시 읽지 않음).
  - 매개변수 없는 Altibase 루틴은 null을 돌려줬고, 패키지 루틴은 물을 때마다 다시 읽었다.
- 원인: 세 클래스가 매개변수를 자기 목록에 두고 결함 619의 잠금·표시 밖에서 채웠다. `AltibaseProcedureBase`는 상위 클래스의 목록을 같은 이름의
  필드(`columns`)로 가리고 `getParameters`를 재정의해 목록이 null인지만 봤다. 패키지 루틴은 `loadProcedureColumns`를 재정의해 일반 모델의 표시를
  거치지 않았다. `CubridProcedure.getParams`도 목록이 null인지만 보고 읽었고, 상위 클래스가 부르는 `loadProcedureColumns`는 무조건 행을 붙였다.
- 고친 것:
  - ext.altibase `AltibaseProcedureBase`: 자기 목록과 `getParameters` 재정의를 지웠다. 매개변수는 `GenericProcedure`의 목록에 들고, 읽기는 결함
    619의 `getParameters`(컨테이너 잠금, 읽음 표시, 읽기 전에 목록 비움)가 한다. `addColumn`은 전처럼 행을 `AltibaseProcedureParameter`로 감싸
    상위 클래스의 목록에 넣는다. 독립 루틴은 일반 모델의 읽기(`getProcedureColumns`/`getFunctionColumns`, ShardSphere 드라이버의
    `getProcedureColumns` 대체 포함)를 그대로 쓰고, 패키지 루틴은 자기 질의(`SYS_PACKAGE_PARAS_`)를 그대로 쓴다. 패키지 루틴의 컨테이너는 스키마라
    잠금이 독립 루틴과 같다. 매개변수 없는 루틴은 빈 목록이다.
  - ext.cubrid `CubridProcedure`: 자기 목록(탐색기 트리가 쓰는 `params`)을 컨테이너 잠금 안에서 한 번만 읽고, 다 읽은 뒤에 표시(`paramsRead`)한다.
    읽기 전에 목록을 비워 실패한 읽기의 행이 남지 않고, 잠금을 기다린 작업은 다 읽은 목록을 받는다. 표시를 `loadProcedureColumns` 안에서 보므로
    상위 클래스의 `getParameters`가 불러도 행이 또 붙지 않는다. 잠금은 그 `getParameters`가 잡는 것과 같아 잠금 순서가 하나다. 행을 읽는
    질의(`db_stored_procedure_args`)는 그대로다. (결함 627에서 이 표시를 지우고 상위 클래스의 표시를 쓴다. 아래 "CUBRID 루틴의 공통 매개변수
    목록".)
  - ShardSphere 번들은 루틴 클래스를 상속하거나 바뀐 메서드를 재정의하지 않는다(Altibase 데이터 원본의 서버 확장). 그 루틴은 위 Altibase 클래스라
    같은 고침을 받는다. 바꾸지 않았다.
- 확인(고친 빌드, 같은 시험 코드): 세 클래스 모두 한순간에·늦게 와서 10번씩 모든 스레드가 3행 `[a, b, c]`, 읽기 1번. 2행에서 실패한 읽기 뒤에
  다시 물으면 3행. CUBRID는 `getParams`, `getParameters`, `getParams` 차례로도, 여덟 스레드가 둘을 섞어 불러도 트리의 목록이 3행이고 읽기 1번.
  매개변수 없는 루틴은 셋 모두 빈 목록이고 다시 읽지 않는다.
- 서버에서 실행하지 못한 것: Altibase·CUBRID·ShardSphere 서버에서 탐색기·Object Details로 본 확인은 하지 않았다(서버 없음).

## 일반 모델의 겹쳐 쓴 함수 (2026-12-21, 결함 624)

결함 619에서 찾은 것(`chromite/defect-624-generic-overloaded-functions`). 시험 환경: 일반 PostgreSQL 항목(PostgreSQL (Old), PgJDBC 42.7.14,
PostgreSQL 17)의 scratch 스키마에 같은 이름의 함수 넷(매개변수 0~3개, 형식도 다름), 매개변수 수는 같고 형식만 다른 함수 둘, 같은 이름의
프로시저 둘, 이름이 같은 함수 하나와 프로시저 하나, 매개변수 없는 함수·프로시저, 매개변수 셋인 함수, INOUT 프로시저, 테이블 반환 함수.
일반 SQL Server 항목(결함 615와 같은 구성)의 scratch DB에 프로시저 둘(OUTPUT 매개변수, 매개변수 없음), 스칼라 함수, 인라인 테이블 반환 함수.
SQLite 항목(번들 드라이버, 로컬 jar).

- 고치기 전에 본 것:
  - 루틴 목록에 같은 이름의 함수가 하나만 있었다(함수 넷 중 첫째, 형식만 다른 둘 중 첫째). 그 하나의 매개변수(탐색기 노드, Object Details의
    Procedure parameters 탭)는 같은 이름 함수 모두의 것이었다(함수 넷이면 10행, 둘이면 4행). DDL 탭은 그 하나의 정의였고 나머지는 볼 곳이
    없었다. Execute Procedure의 글은 그 10행의 입력 여섯 개로 `SELECT …f_ov(7, 7, 'abc', NULL, NULL, NULL)`이 되어 "function … does not
    exist"였다. 루틴·스키마·DB 노드를 새로 고쳐도 같았다.
  - 같은 이름의 프로시저 둘, 이름이 같은 함수와 프로시저는 목록과 매개변수가 맞았다(`getProcedures`는 같은 이름을 건너뛰지 않고, 루틴 순서가
    드라이버의 행 순서와 같아 위치로 나눈 결과가 우연히 맞았다).
- 원인(ext.generic):
  - `GenericMetaModel.loadProcedures`의 함수 목록 읽기가 같은 이름의 함수가 이미 목록에 있으면 중복으로 보고 건너뛰었다(`hasProcedure(이름)`).
    이 검사는 2015년 upstream("SQL Server: functions read fix")에서 프로시저를 먼저 읽던 때에 넣은 것으로, `getProcedures`가 이미 낸 루틴을
    `getFunctions`가 또 낼 때 건너뛰려던 것이다. 2019년 upstream(#6286)에서 함수를 먼저 읽도록 순서를 바꾸고, 두 목록에 같은 루틴을 내는
    드라이버는 프로시저 쪽에서 특정 이름으로 알아보게 했다(`funcMap`, "Broken driver"). 그 뒤로 이 검사는 함수 목록 안의 같은 이름, 곧 겹쳐 쓴
    함수만 건너뛰었다.
  - `GenericProcedure`가 매개변수 행을 같은 이름의 루틴들에 위치로만 나누었다(위치가 줄면 다음 루틴). 목록에 하나만 있으면 다음 루틴이 없어
    모든 행이 그 하나에 붙었다. 목록에 모두 있어도 루틴 순서가 드라이버의 행 순서와 다르면 행이 다른 루틴에 붙는다. PgJDBC는 행마다
    `SPECIFIC_NAME`(`f_ov_<oid>`)을 주지만 보지 않았다.
- 고친 것(ext.generic):
  - 함수 목록(`GenericMetaModel.isFunctionListed`): 드라이버가 특정 이름을 준 함수는 그 특정 이름의 루틴이 이미 목록에 있을 때만 건너뛴다.
    특정 이름을 주지 않는 드라이버(Microsoft SQL Server 드라이버는 그 열이 없고 `이름;번호`만 준다)는 같은 이름의 함수를 가를 수 없으므로
    전처럼 이름으로 건너뛴다. 그래서 목록의 루틴은 어느 드라이버에서나 고유 이름(`getUniqueName`, 탐색기 노드 id)이 겹치지 않는다. 두 목록에
    같은 루틴을 내는 드라이버의 검사(`funcMap`)는 그대로다.
  - 매개변수 행(`GenericProcedure.readProcedureColumns`): 같은 이름의 루틴들이 저마다 다른 특정 이름을 가지면 행을 그 행의 `SPECIFIC_NAME`이
    가리키는 루틴에 준다. 그 읽기는 자기와 행을 받은 루틴만 읽은 것으로 표시한다. 행을 내지 않은 루틴(한 메서드가 함수 행만 내는 드라이버의
    같은 이름 프로시저 등)은 자기 차례에 자기 메서드로 읽으므로 빈 목록으로 굳지 않는다. 행에 특정 이름이 없거나 어느 루틴과도 맞지 않으면
    그 행부터 전처럼 위치로 나누고 같은 이름의 루틴 모두를 읽은 것으로 표시한다. 특정 이름이 없거나 겹치는 루틴들도 전처럼 위치로 나눈다.
  - 결함 619의 잠금과 표시는 그대로다. 읽기는 컨테이너 잠금 안에서 하고, 이미 읽은 루틴의 목록에는 행을 붙이지 않으며, 표시한 루틴은
    다시 읽지 않는다.
  - 탐색기의 노드 이름은 루틴 이름이라 겹쳐 쓴 함수는 같은 이름으로 여럿 보인다(같은 이름의 프로시저는 전에도 그랬다). 노드 id는 특정
    이름이라 겹치지 않아, 새로 고침과 다시 연결 뒤 열린 문서가 제 루틴을 다시 찾는다. 전용 PostgreSQL 모델은 인수 형식을 붙인 이름
    (`DBPOverloadedObject`, `f_ov(int4, text)`)을 보이지만, 일반 모델은 목록을 읽을 때 인수를 모르고 노드 이름을 그리는 곳(EDT)에서
    매개변수를 읽을 수 없어 그렇게 하지 않았다(아래 "남긴 것").
- 확인(고친 빌드, 같은 시험 구성):
  - 루틴 목록: 함수 넷과 둘이 모두 보이고(노드 15개, 고치기 전 11개), 루틴마다 제 매개변수와 매개변수 노드를 가진다(1·2·3·4행, 2·2행). 같은
    이름의 프로시저, 이름이 같은 함수와 프로시저, 매개변수 없는 루틴은 고치기 전과 같다. 노드 id가 모두 다르다.
  - DDL 탭: 겹쳐 쓴 함수마다 제 정의(`f_ov()`, `f_ov(a integer)`, `f_ov(a integer, b text)`, `f_ov(x date, y date, z date)`).
  - Execute Procedure(같은 글 생성과 창 열기, 실행): `f_ov(7, 'abc')`는 `abc`, `f_ov()`는 0, 날짜 셋은 셋째 날짜, 형식만 다른 함수의 text
    쪽은 `text`, 이름이 같은 함수는 `SELECT`, 프로시저는 `CALL`로 오류 없이 돈다.
  - 루틴·스키마·DB 노드를 새로 고친 뒤 목록과 매개변수가 같다.
  - 한 읽기의 표시: 넷 중 하나를 읽으면 넷 모두 제 목록으로 표시된다(PgJDBC는 두 메서드 모두 같은 이름의 함수·프로시저 행을 다 준다). 이름이
    같은 함수와 프로시저는 어느 쪽을 먼저 읽어도 둘 다 맞다.
  - 여덟 스레드 시험(한 루틴을 함께, 겹쳐 쓴 루틴을 나누어, 10번씩)과 스키마 새로 고침과 함께 읽기(10번): 틀린 목록 0. 겹쳐 쓴 함수 넷과
    프로시저 하나의 Object Details를 연 채 다시 연결 5번: 다섯 문서 모두 제 루틴을 다시 찾고 탭 행이 맞다. 앱 기록에 오류가 없다.
  - 일반 SQL Server: 루틴 목록, 매개변수(`nvarchar(10)`, `nchar(4)`, 반환 값 RESULTSET, 매개변수 없는 프로시저 0개), 스키마 새로 고침, 여덟
    스레드 시험이 고치기 전과 같다(행에 특정 이름 열이 없어 위치로 나뉜다).
  - SQLite: 루틴 폴더가 없다(드라이버 매개변수 `supports-stored-code` false). 고치기 전과 같다.

## CUBRID 루틴의 공통 매개변수 목록 (2026-12-21, 결함 627)

결함 625에서 코드로 찾은 것(`chromite/defect-627-cubrid-get-parameters`). CUBRID 서버가 없어 시험 코드로 확인했다: 빌드한 번들의 진짜
`CubridProcedure`를 Mockito로 흉내 낸 JDBC 객체 위에서 부르고, `db_stored_procedure_args`의 결과 집합은 매개변수 3행(`a` INTEGER IN, `b` STRING
INOUT, `c` INTEGER OUT)을 돌려준다.

- CUBRID 루틴의 매개변수를 읽는 곳은 둘이다.
  - 트리의 목록(`getParams`): ext.cubrid `plugin.xml`의 프로시저·함수 아래 Parameters 폴더(`property="params"`). 탐색기 트리의 매개변수 노드와
    그 속성(이름, 형식, 종류, 설명)이다. 다른 곳은 부르지 않는다.
  - 루틴 공통 목록(`getParameters`): Swing `SqlObjectNavigation`(쿼리 창의 개체 정보), Execute Procedure(`RoutineCommands` →
    `ProcedureCallScript`), SQL 생성 ▸ CALL(`SQLGeneratorProcedureCall` → 방언의 `generateStoredProcedureCall`), SQL 완성
    (`SQLCompletionProposalBase`, `SQLQueryCompletionTextProvider`), 의미 분석의 함수 인수 확인(`SQLQueryValueFunctionExpression`), 호출 문장의
    OUT 매개변수 등록(`JDBCCallableStatementImpl`), Schema Compare의 형식 이름(`SchemaComparer`). 루틴 서명(`getProcedureSignature`)은
    CUBRID에서 쓰지 않는다(삭제 문장은 겹친 이름을 지원하는 메타 모델만 서명을 쓴다). 디버거는 CUBRID에 없다.
- 고치기 전에 본 것(결함 625가 들어간 빌드):
  - `getParameters`는 늘 빈 목록이었다(어느 쪽을 먼저 불러도, 여덟 스레드가 섞어 불러도, 실패한 읽기 뒤에도). 그래서 개체 정보에 매개변수가
    없고, Execute Procedure 대화상자에 입력 칸이 없어 스크립트가 `p3()`, SQL 생성 ▸ CALL도 `p3()`였다. 완성은 인수 없이 넣고, 의미 분석은 인수가
    있는 호출을 인수 수가 다르다고 보며, 호출 문장은 OUT 매개변수를 등록하지 않았다(코드로 봄).
  - 트리의 행에 형식을 물으면(`getParameterType`) `ClassCastException`이었다. 그 클래스가 형식 객체가 아닌데 자기를 형식으로 바꿔 돌려줬다.
    탐색기 트리는 매개변수 행 옆에 형식을 쓸 때 이것을 묻는다(`ObjectExplorerPanel`의 셀 그리기, 코드로 봄).
- 원인: `CubridProcedure`가 `loadProcedureColumns`를 재정의해 행을 트리의 목록(`CubridProcedureParameter`)에만 넣었다. 상위 클래스의
  `getParameters`는 그 메서드를 부른 뒤 자기 목록을 보는데, 그 목록에는 아무도 넣지 않았다.
- 고친 것(ext.cubrid):
  - `CubridProcedureParameter`가 같은 행을 루틴 공통 목록의 형식(`GenericProcedureParameter`)으로도 만들어 든다. 형식 이름은 `data_type`, JDBC
    형식은 데이터 원본의 형식 목록에서 그 이름으로 찾고(없으면 `Types.OTHER`), 위치는 읽은 차례(1부터), 설명은 `comment`, 종류는 트리의 행과 같다.
    트리의 행의 `getParameterType`은 그 객체를 돌려준다.
  - `CubridProcedure`의 한 번의 읽기가 트리의 행을 자기 목록에, 그 행이 든 객체를 상위 클래스의 목록에 넣는다. 읽기는 상위 클래스의
    `getParameters`가 컨테이너 잠금 안에서 한 번만 하고 다 읽은 뒤에 표시한다(결함 619). `getParams`도 `getParameters`를 거친 뒤 트리의 목록을
    돌려주어, 결함 625의 자기 표시(`paramsRead`)를 지웠다. 읽기 전에 트리의 목록을 비우므로(상위 클래스는 자기 목록을 비운다) 실패한 읽기의 행이
    남지 않는다.
  - 트리는 그대로 `params`를 가리킨다. 공통 목록 하나로 트리도 보이려면 트리의 행이 `GenericProcedureParameter`여야 하는데, 그 상위 클래스(JDBC
    특성)의 길이, 정밀도, NOT NULL, 위치 같은 속성이 트리의 매개변수 속성에 더해진다. 트리의 노드와 속성은 바꾸지 않았다.
  - 공통 목록에는 트리와 같은 행만 넣는다. 함수의 반환 형식은 전처럼 루틴의 속성(`getReturnType`)이고 RETURN 행을 만들지 않는다.
- 확인(고친 빌드, 같은 시험 코드):
  - 두 목록 모두 3행이고 형식이 있다(`INTEGER`는 JDBC 4, 형식 목록에 없게 둔 `STRING`은 1111). 트리의 행의 `getParameterType`은 그 형식이다.
  - 어느 쪽을 먼저 불러도 두 목록이 3행이고 읽기 1번. 여덟 스레드가 둘을 섞어 한순간에·늦게 와서 10번씩: 모든 스레드가 3행, 읽기 1번.
  - 2행에서 실패한 읽기(어느 쪽으로 불렀든) 뒤에 다시 물으면 두 목록이 3행. 매개변수 없는 루틴은 두 목록이 빈 목록이고 다시 읽지 않는다.
  - Execute Procedure: 대화상자에 3행, 스크립트에 인수 셋(IN·INOUT은 값, OUT은 NULL). SQL 생성 ▸ CALL: 인수 셋(형식 변환 포함). 함수는
    `SELECT p3(…)`. (시험 코드의 방언은 드라이버 설정을 읽지 않아 프로시저 호출 키워드가 실제와 다를 수 있다.)
- 서버에서 실행하지 못한 것: CUBRID 서버에서 탐색기, 개체 정보, Execute Procedure, SQL 생성으로 본 확인은 하지 않았다(서버 없음).
  `data_type`의 실제 값(예: CUBRID의 `STRING`)이 드라이버의 형식 목록에 있는지도 확인하지 못했다. 없으면 그 매개변수의 JDBC 형식은
  `Types.OTHER`(데이터 종류 OBJECT)다.

## Altibase 패키지의 같은 이름 서브프로그램과 닫지 않은 문장 (2026-12-21, 결함 626)

결함 625에서 코드로 찾은 것(`chromite/defect-626-altibase-packaged-params`). Altibase 계열 서버가 없어 시험 코드로 확인했다: 빌드한 번들의 진짜
메타 모델(`AltibaseMetaModel`)과 패키지 루틴 클래스(`AltibaseProcedurePackaged`)를 가짜 JDBC 세션 위에서 부른다. 가짜는 메모리에 둔
`SYS_PACKAGE_PARAS_` 행에서 문장 글이 가진 조건(사용자, 패키지, 이름, 글에 있으면 `SUB_ID`)으로 행을 골라 `PARA_ORDER` 순으로 돌려주고, 행에 없는
열은 드라이버처럼 거절하며, 내준 문장을 열고 닫은 수를 센다. 패키지 하나에 서브프로그램 일곱: `P_OVL(a, b)`, `P_OVL(x)`, 함수 `F_OVL(n)`,
`F_OVL(s, t)`, 매개변수 없는 `P_NOARG`, `P_NOARG(z)`, `SINGLE(q)`(적힌 차례).

- 카탈로그: `SYS_PACKAGE_PARAS_.SUB_ID`는 패키지 안 서브프로그램의 번호로, 1부터 적힌 차례대로 매긴다(Altibase 7.1·7.3 General Reference,
  Data Dictionary). 같은 이름의 서브프로그램(겹쳐 쓴 것)은 패키지·이름이 같고 이 번호만 다르다.
- 고치기 전에 본 것:
  - 서브프로그램 목록은 일곱이지만 유일한 이름(트리가 노드를 알아보는 이름, `DBNDatabaseNode.getNodeId`)이 넷뿐이었다. 같은 이름 둘은 한
    노드로 알려져, 노드 경로로 다시 찾는 곳(다시 연결한 뒤 열린 문서를 노드에 다시 묶기)에서 둘째가 첫째로 바뀔 수 있다.
  - 매개변수: 일곱 가운데 둘(`P_NOARG`, `SINGLE`)만 맞았다. `P_OVL` 둘 다 `[a, x, b]`, `F_OVL` 둘 다 `[n, s, t]`(질의가 `PARA_ORDER`로만
    정렬해 겹쳐 쓴 것들의 행이 섞인다). `P_NOARG(z)`는 빈 목록: 같은 이름의 매개변수 없는 서브프로그램의 `PARA_ORDER` 0 행이 먼저 오면 읽기가
    거기서 끝난다.
  - 매개변수를 읽은 문장 일곱이 하나도 닫히지 않았다(결과 집합만 닫음). 읽기가 중간에 실패해도 닫히지 않았다.
- 원인: 서브프로그램 목록이 `SUB_ID`를 읽지 않아 같은 이름의 서브프로그램을 가를 값이 없었고, 매개변수 질의
  (`AltibaseMetaModel.prepareProcedurePackagedColumnLoadStatement`)가 패키지와 이름으로만 골랐다. `AltibaseProcedurePackaged.loadProcedureColumns`는
  문장을 받아 쓰고 닫지 않았다.
- 고친 것(ext.altibase):
  - 목록 질의가 `PP.SUB_ID`를 함께 읽어 서브프로그램이 그 번호를 가진다. 이름이 같은 서브프로그램이 둘 이상이면 `SUB_ID` 차례로 1, 2, …를
    매기고, 유일한 이름은 Oracle 패키지 루틴처럼 둘째부터 `이름#번호`다(`getUniqueName`). 첫째와 겹쳐 쓰지 않은 서브프로그램의 이름은 전과 같다.
    트리에 보이는 이름은 전처럼 이름이다(Oracle과 같음). 목록 순서는 바꾸지 않았다.
  - 매개변수 질의가 `PP.SUB_ID = ?`로 그 서브프로그램의 행만 고른다. 서브프로그램마다 따로 읽으므로 일반 모델(결함 619)처럼 한 읽기가 같은 이름
    모두에 행을 나누어 주지 않는다. 읽기는 결함 625의 `getParameters`(컨테이너 잠금, 읽음 표시) 안에서 그대로 한 번이다.
  - 매개변수 질의의 문장을 try-with-resources로 열어 모든 길에서 닫는다.
  - 같은 번들의 다른 문장(모든 `prepareStatement`·`prepareCall`)을 살펴 같은 모양 둘을 고쳤다. 카탈로그 원본 읽기(`geDDLFromCatalog`, 뷰·루틴·
    타입세트·패키지·트리거의 DDL 대체 글)는 `finally`에서 닫았는데 준비나 실행이 실패하면 null 결과 집합에서 NPE를 내고 문장을 두었다(이 NPE는
    메서드의 `catch` 밖이라 DDL을 묻는 곳으로 나간다). `setTransformParam`(테이블 DDL의 주석을 읽을 때 앞뒤로 두 번)은 실패할 때만 닫고 성공하면 닫지 않았다.
    둘 다 try-with-resources로 바꿨다. 나머지는 캐시가 닫는 목록 문장, try-with-resources, `finally`에서 닫는 문장이었다.
- 확인(고친 빌드, 같은 시험 코드): 유일한 이름 일곱이 모두 다르다(`P_OVL`, `P_OVL#2`, `F_OVL`, `F_OVL#2`, `P_NOARG`, `P_NOARG#2`, `SINGLE`).
  가짜가 목록을 적힌 차례의 거꾸로 돌려줘도 번호는 적힌 차례다. 일곱 모두 자기 매개변수(`P_NOARG`는 빈 목록, `P_NOARG#2`는 `[z]`), 여덟
  스레드가 한순간에 일곱을 물어도 같다. 열린 문장 수와 닫힌 수가 같다(목록 3, 매개변수 7, 여러 스레드 10, 중간에 실패한 읽기 1과 그 뒤 다시
  읽기 1). 카탈로그 원본 읽기는 질의가 실패하면 빈 글과 경고 기록을 남기고 문장을 닫는다(전: NPE, 문장 열림). `setTransformParam` 두 번 성공에
  둘 다 닫힘(전: 둘 다 열림).
- 서버에서 실행하지 못한 것: Altibase 계열 서버에서 탐색기·Object Details로 본 확인은 하지 않았다(서버 없음). `SUB_ID` 열과 질의 문장은 문서와
  코드로만 맞춰 봤다.

## Altibase 계열의 표준 오류 스택 추적 (2026-12-21, 결함 630)

결함 626에서 코드로 찾은 것(`chromite/defect-630-altibase-stack-traces`). ext.altibase의 세 곳이 문장을 닫지 못한 오류를 `e.printStackTrace()`로
표준 오류 출력에 썼다. 앱 로그(`com.seizia.chromite.Log`)를 거치지 않아 사용자의 오류 보고에 그 스택 추적이 없었다.

- 세 곳 모두 결과를 읽은 뒤 `finally`에서 문장을 닫다가 난 오류다. 결과(DDL 글, 계획 글)는 그대로 돌려주는 것이 맞으므로 삼키는 것은 두고,
  클래스의 로그에 경고로 남긴다(경고는 앱 로그 파일에 들어가고, 디버그는 설정에 따라 빠진다):
  - `AltibaseMetaModel.getDDLFromDbmsMetadata`: `DBMS_METADATA.GET_DDL` 호출을 닫지 못함.
  - `AltibaseMetaModel.getDepDDLFromDbmsMetadata`: `DBMS_METADATA.GET_DEPENDENT_DDL` 호출을 닫지 못함.
  - `AltibaseExecutionPlan.getExplainPlan`: 실행 계획 문장을 닫지 못함.
- `getDepDDLFromDbmsMetadata`는 닫기와 `SQLTERMINATOR`를 `F`로 되돌리는 호출이 한 `try`에 있어, 닫기가 실패하면 되돌리기를 건너뛰었다. 앞에서
  `T`로 바꾼 값이 연결에 남는다. 닫기와 되돌리기를 따로 감싸 닫기가 실패해도 되돌린다(메서드 안의 변경).
- 확인(시험 코드, 서버 없음): 빌드한 번들의 두 클래스를 가짜 JDBC 연결 위에서 부르고, 앱 로그를 따로 모으고 표준 오류 출력을 따로 잡아 각 문장의
  닫기를 하나씩 실패시켰다. 고치기 전: 세 경우 모두 스택 추적이 표준 오류 출력에만 있고 앱 로그는 비었다. `GET_DEPENDENT_DDL`의 닫기가 실패하면
  `SET_TRANSFORM_PARAM(SQLTERMINATOR, F)`가 불리지 않았다. 고친 뒤: 세 경우 모두 앱 로그에 경고와 스택 추적이 남고 표준 오류 출력은 비었다.
  `F`로 되돌리는 호출이 불린다. 돌려준 글과 다른 호출은 전과 같고, 실패가 없는 경우는 앱 로그와 표준 오류 출력 모두 비었다.
- ext.altibase에 남은 `System.out`은 `AltibaseSQLDialect.main`(개발자가 키워드 목록을 소스 글로 뽑는 도구, `AltibaseConstants.DEBUG`가 `false`라
  아무것도 하지 않음)뿐이다. 로그가 아니라 출력이 목적이라 두었다.

## CUBRID 카탈로그 질의의 소유자와 순서 (2026-12-21, 결함 629)

결함 627에서 코드로 찾은 것(`chromite/defect-629-cubrid-param-query-owner`). CUBRID 서버가 없어 공개 문서, CUBRID 소스, 시험 코드로 확인했다.

- 카탈로그(문서: 9.3, 10.0, 10.1, 10.2, 11.0, 11.2, 11.3, 11.4의 System Catalog 장. 소스: CUBRID 저장소 `release/10.2`, `11.0`, `11.2`, `11.3`,
  `11.4`의 카탈로그 뷰 정의):
  - `db_stored_procedure_args`의 인수 차례 열은 모든 버전에서 `index_of`(0부터)다. 11.3까지 열은 `sp_name`, `index_of`, `arg_name`, `data_type`,
    `mode`, `comment`(9.3에는 `comment`가 없다)이고 소유자 열이 없다. 루틴 이름(`_db_stored_procedure.sp_name`)에 고유 제약 조건이 있어 같은
    이름의 루틴은 데이터베이스에 하나뿐이고, `CREATE PROCEDURE`도 스키마 이름을 받지 않는다.
  - 11.4부터 루틴은 스키마마다 있다(`CREATE PROCEDURE [schema_name.]procedure_name`, 기본 키는 스키마 이름을 붙인 `unique_name`). 뷰에
    `owner_name`과 `pkg_name`이 더해졌다. `owner_name`은 루틴 목록이 고르는 `db_stored_procedure.owner`와 같은 값(소유자 사용자의 이름)이다.
  - 뷰 정의 안의 `ORDER BY sp_name, index_of`는 조건을 건 바깥 질의의 행 차례를 약속하지 않는다. 문서의 예도 `ORDER BY index_of`를 붙인다.
  - 11.2부터(다중 스키마) 클래스와 트리거 이름은 소유자 안에서만 하나다. `db_partition`의 `owner_name`, `db_trig`의 `owner_name`과
    `target_owner_name`은 11.2부터 있다(10.2, 11.0 소스에는 없다).
- 고친 것(ext.cubrid):
  - `CubridProcedure`의 매개변수 질의가 `order by index_of`로 정렬하고, 서버가 11.4 이상이면 `owner_name = ?`(루틴의 스키마 이름)도 건다.
    11.4 전 서버에는 그 열이 없어 이름으로만 고른다(같은 이름의 루틴이 하나뿐이라 섞이지 않는다). 그래서 공통 목록의 위치(읽은 차례, 1부터)가
    인수 차례다.
  - 같은 원인(11.2부터 이름이 소유자 안에서만 하나인데 이름만 비교함)의 다른 질의 둘(`CubridMetaModel`). 11.2 전 서버에서는 그대로다.
    - 테이블 목록: 분할 클래스를 빼는 `db_partition` 연결이 이름만 비교해, 다른 소유자의 분할 클래스(`<테이블>__p__<분할>`)와 이름이 같은
      테이블이 목록에서 빠질 수 있었다. 연결에 `a.owner_name = p.owner_name`을 더한다.
    - 테이블 트리거: 트리거 소유자와 대상 테이블 이름만 비교해, 이 스키마가 가진 트리거 중 다른 소유자의 같은 이름 테이블에 걸린 것이 이
      테이블의 트리거로 보일 수 있었다. `t2.target_owner_name = ?`(테이블의 스키마)를 더한다.
  - 같은 원인이 없는 것(코드로 봄): 열(11.2부터 소유자 비교, `ORDER BY def_order`), 고유 키(소유자 비교, 열 위치는 `key_order`), 시퀀스·시노님·
    스키마 트리거·루틴 목록(소유자로 고름), 분할(소유자 비교), 인덱스·외래 키(드라이버 메타데이터에 소유자를 붙인 이름). 분할 목록에는 순서가
    없지만 범위 분할의 DDL은 서버가 값으로 정렬한다(11.2 문서).
- 확인(시험 코드, 서버 없음): 빌드한 번들의 진짜 `CubridProcedure`와 `CubridMetaModel`을 Mockito로 흉내 낸 JDBC 객체 위에서 불렀다.
  `db_stored_procedure_args`는 버전마다 위 열을 가진 것처럼 답하고, 행을 인수 차례가 아닌 저장 차례로 돌려주며(`order by index_of`가 있을 때만
  정렬), 11.4에는 다른 소유자 `U1`의 같은 이름 루틴 `p3`(인수 둘)를 둔다.
  - 고치기 전(결함 627이 들어간 빌드): 모든 버전에서 `DBA.p3`의 인수가 `c, a, b` 차례였고(위치 1이 `c`), 11.4에서는 `DBA.p3`와 `U1.p3`가 같은
    다섯 행을 가졌다.
  - 고친 뒤: 10.2, 11.0, 11.2, 11.3에서 `a, b, c`(위치 1, 2, 3), 11.4에서 `DBA.p3`는 `a, b, c`, `U1.p3`는 `x, y`. 11.4 전에는 문장에
    `owner_name`이 없다(그 열을 부르면 실패하게 둔 흉내 서버에서 실패 없음).
  - 테이블 목록과 테이블 트리거 문장: 다중 스키마에서만 소유자 비교와 세 번째 값(테이블의 스키마)이 붙고, 그 밖에는 고치기 전과 같다.
- 서버에서 실행하지 못한 것: CUBRID 서버(어느 버전이든)에서 질의를 실행해 보지 않았다. 11.4의 `owner_name` 값이 루틴 목록의 `owner`와 같다는 것,
  두 뷰의 열 이름은 문서와 소스로만 확인했다.

## Altibase 계열 예상 계획의 오류와 계획 모드 (2026-12-21, 결함 631)

결함 630에서 코드로 찾은 것(`chromite/defect-631-altibase-explain-plan-errors`). 예상 계획(쿼리 창의 Ctrl+L, 에이전트의 계획 도구)은
`AltibaseQueryPlanner.planQueryExecution` → `AltibaseExecutionPlan.explain`으로 만든다. 쿼리 창의 예상 계획은 그 창의 세션에서 돈다
(`SqlEditorPanel`의 `openWindowContext`, `SqlPlanExplainer`).

- 오류가 사용자에게 닿지 않았다: `getExplainPlan`이 모든 예외를 받아 앱 로그에 메시지 한 줄만 남기고(리플렉션으로 부른 메서드의 오류는 메시지가
  없어 `null`) 빈 계획 글을 돌려줬다. 빈 글은 `AltibasePlanBuilder.build`에서 NPE가 되어, 계획 보기에는 서버의 메시지와 코드 대신 "예기치 않은
  오류가 발생했습니다(내부 오류)."만 보였다. 이제 각 단계(모드 켜기, 준비, `ON`일 때 실행, 계획 글 읽기)의 실패를 다른 계획기(Oracle, PostgreSQL)처럼
  `DBCException`(서버의 메시지, 오류 코드, SQLSTATE)으로 던지고, 계획 보기가 그 글을 보인다(`SqlPlanExplainer`의 `ErrorText.describe`). 리플렉션으로
  부르는 드라이버 메서드의 오류는 `InvocationTargetException`에서 꺼낸다. 실행은 `PreparedStatement`의 메서드를 바로 부른다.
- 계획 모드가 세션에 남았다: 드라이버의 `setExplainPlan(byte)`는 세션 속성을 서버에 보내고 그 값을 드라이버도 기억한다(드라이버 바이트코드).
  예상 계획은 모드를 `ONLY`(설정이 `ON`이면 `ON`)로 바꾸고, 성공해도 실패해도 되돌리지 않았다. 그 창 세션의 다음 문장에 계획 모드가 남았다.
  이제 실제 계획 토글과 같은 메서드(`AltibaseActualPlanProvider`의 `readExplainPlanMode`, `setExplainPlanMode`)로 켜기 전 값을 읽어 두었다가
  어느 단계가 실패해도 되돌린다. 보통 OFF(0)이고, 다른 값이었으면 그 값이다.
  - 켜기 전 값을 읽지 못하면 켜지 않고 오류로 멈춘다. 되돌릴 값을 모르기 때문이다(실제 계획과 같은 규칙). 제품이 쓰는 드라이버들은
    `explainPlanMode()`를 가진다(`javap`).
  - 계획을 읽은 뒤 되돌리기가 실패하면 계획 대신 그 오류를 보인다. 세션이 계획 모드에 남았다는 것을 사용자가 알아야 하기 때문이다. 계획 단계가
    실패하고 되돌리기도 실패하면 계획 단계의 오류를 보이고, 되돌리기 오류는 그 오류에 덧붙이고(suppressed) 앱 로그에 경고로 남긴다.
- 쓰지 않는 문장: `explain()`이 세션에서 같은 질의를 한 번 더 준비하고 쓰지 않은 채 닫았다. 지웠다.
- 같은 클래스의 같은 꼴: `getMethod`가 null을 돌려줄 때를 보는 죽은 검사와 그 메시지에만 쓰던 import를 지웠다. 계획 문장을 닫지 못한 오류는
  결함 630대로 경고로 남기고 계획은 돌려준다.
- 확인(시험 코드, 서버 없음): 빌드한 번들의 `AltibaseQueryPlanner.planQueryExecution`을 가짜 드라이버 연결(`setExplainPlan(byte)`,
  `explainPlanMode()`, 문장의 `getExplainPlan()`) 위에서 부르고 단계마다 하나씩 실패시켜, 호출한 쪽이 받은 것, 계획 보기에 보일 글
  (`ErrorText.describe`), 드라이버에 남은 모드를 봤다. 고치기 전: 실패한 다섯 경우 모두 "예기치 않은 오류가 발생했습니다(내부 오류)."(빈 글의 NPE)였고,
  모드 켜기 말고는 모드가 `ONLY`(2)나 `ON`(1)으로 남았다. 성공한 경우도 모드가 남았고, 호출마다 쓰지 않는 준비가 한 번 있었다. 고친 뒤: 실패마다
  `SQL 오류 [코드] [SQLSTATE]: 서버 메시지`가 보이고 모드는 켜기 전 값(0, 또는 미리 둔 1)으로 돌아간다. 되돌리기가 실패한 두 경우는 위 규칙대로이고,
  `explainPlanMode()`를 읽지 못하면 모드를 바꾸지 않고 오류로 멈춘다. 문장 닫기 실패는 계획을 돌려주고 경고를 남긴다.
- 서버에서 실행하지 못한 것: Altibase 계열 서버가 없다. 계획 모드가 남은 세션에서 다음 문장이 서버에서 어떻게 도는지는 보지 못했다. 드라이버가
  모드를 서버에 보내고 기억한다는 것은 바이트코드로만 확인했다.

## 취소되거나 실패한 계획의 세션 설정 (2026-12-27, 작업 867)

실행 계획은 세션의 설정을 켜고 문장을 보낸 뒤 끈다. SQL Server에서 고친 것(작업 855, [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "예상 계획(SQL Server)")과 같은 원인을
Exasol, Altibase 계열, Oracle(작업 927)에서 찾아 같은 방법으로 고쳤다.

- 원인: 끄는 문장이 성공한 길에만 있었거나, 켜는 문장이 되돌리는 `try` 밖에 있었다. 취소는 답을 기다리는 동안 가므로, 켜기가 오류로 끝나도 서버는 이미 켰을 수 있다.

| 대상 | 전 | 후 |
|---|---|---|
| Exasol 실행 계획(`ExasolPlanAnalyser`) | 문장이 실패하거나 취소되면 `PROFILE`이 `ON`으로 남음 | 늘 `OFF`. 끄지 못하면 앱 로그에 경고 |
| Altibase 계열 예상 계획(`AltibaseExecutionPlan`) | 모드 켜기가 실패하면 되돌리지 않음(그 뒤 단계의 실패는 결함 631부터 되돌림) | 켜기 전 모드로 되돌림 |
| Altibase 계열 실제 계획(`AltibaseActualPlanProvider.startRun`) | 모드 켜기가 실패하면 되돌리지 않음 | 켜기 전 모드로 되돌림. 되돌리지 못하면 앱 로그에 경고 |
| Oracle 실제 계획(`OracleActualPlanProvider.startRun`) | `statistics_level = ALL`이 실패하면 되돌리지 않음 | 켜기 전 값으로 되돌림. 되돌리지 못하면 앱 로그에 경고 |

- 되돌리기가 실패해도 계획이 실패한 처음 오류를 보인다. Exasol에서 문장은 성공하고 끄기만 실패하면 전에는 계획 대신 오류였고, 이제 경고를 남기고 계획을 보인다(SQL Server와 같음).
- Altibase 드라이버의 `setExplainPlan(byte)`는 속성을 서버에 먼저 보내고 값을 마지막에 기억한다(드라이버 바이트코드). 그래서 켜기가 실패하면 드라이버는 옛 값을 기억해도 서버는 새 값일 수 있어,
  옛 값을 다시 보낸다.
- 바꾸지 않은 것: 사용자가 스스로 `PROFILE`을 켜 둔 Exasol 세션은 계획 뒤 꺼진다(전과 같음).
- 확인: 앱의 코드를 가짜 드라이버 연결로 실행했다. 켜기, 문장, 끄기에서 취소 오류를 냈을 때 전에는 Exasol의 `PROFILE`이 `ON`, Altibase 계열의 모드가 1(실제)·2(예상)로 남았고, 이제 `OFF`와
  0으로 돌아간다. 서버가 없어 Exasol과 Altibase 계열 서버에서는 확인하지 못했다.
- 확인(Oracle): 시험 서버에서 `ALL`의 답을 늦추고 중지하면 드라이버는 오류 없이 답을 받아, 켜기가 실패하는 경우를 만들지 못했다(그때는 실행이 끝날 때 되돌린다). 그래서 진짜 세션에서 `ALL`을
  실행한 뒤 앱에만 취소 오류(ORA-01013)를 주었다: 전에는 세션이 `all`로 남았고, 이제 `typical`이다.
- Oracle에서 실행이 끝날 때의 되돌리기(`Run.finish`)는 취소가 건너뛰지 못한다. 쿼리 창이 작업이 끝난 뒤, 취소되지 않는 모니터로 부른다(`SqlEditorPanel.disableActualPlan`). 되돌리기가 실패하면
  메시지 탭에 알린다. 문장을 도는 동안 중지해도 `typical`로 돌아갔다.

## Altibase 계열의 빈 계획 글과 들여쓰기 (2026-12-21, 결함 632)

결함 631에서 코드로 찾은 것(`chromite/defect-632-altibase-empty-plan`). 예상 계획과 실제 계획은 드라이버가 준 계획 글을
`AltibasePlanBuilder.build`로 노드 나무로 만든다. 글은 깊이 우선 순서이고 들여쓰기가 깊이다. 이 결함 때는 같은 깊이의 연속된 줄을 모아 두었다가
깊이가 바뀔 때 모은 줄로 노드를 만들었다(지금은 연산 줄마다 노드를 만든다, 아래 "Altibase 계열 계획 나무의 형제 노드").

- 근본 원인: 깊이가 바뀔 때와 글이 끝날 때 모은 줄이 있다고 보고 노드를 만들었다. 모은 줄이 없으면 NPE였다. 그래서 다음 글이 모두 계획 보기에
  "예기치 않은 오류가 발생했습니다(내부 오류)."만 보였다.
  - 계획 줄이 없는 글: `null`, 빈 글, 빈 줄만 있는 글, 구분선(`-----`)만 있는 글, `* SIMPLE QUERY PLAN`으로 시작하는 글.
  - 첫 계획 줄이 들여쓰인 글(그 줄 앞에는 모은 줄이 없다).
- 다른 계획기를 따랐다: SQL Server는 서버가 계획을 주지 않으면 "The server returned no execution plan" 오류를 낸다. Oracle 예상 계획은 계획 표의
  행을 읽어 비는 일이 없고, 실제 계획(Oracle, Altibase 계열)은 계획이 없는 문장에 항목을 만들지 않는다. 그래서 예상 계획에서 계획 줄이 없으면 같은
  글의 오류를 낸다. 실제 계획은 빈 글이면 전처럼 항목을 만들지 않는다(`AltibaseActualPlanProvider`). 다른 계획기도 읽지 못한 계획은 일부만 만든
  나무가 아니라 오류로 멈추므로(SQL Server "Can't parse the showplan XML", PostgreSQL "Can't parse plan XML") 같게 했다.
- 고친 것(ext.altibase):
  - `build`는 모은 줄이 있을 때만 노드를 만든다. 끝까지 계획 줄이 없으면 `DBException`("The server returned no execution plan")을 던진다.
  - 첫 계획 줄이 들여쓰였거나, 줄이 위에 같은 깊이의 줄이 없는 깊이로 내어 쓰였으면(예: 깊이 0, 3, 1) 그 줄들을 적은 `DBException`
    ("Can't read the execution plan: these lines are indented to depth …")을 던진다. 전에는 앞은 NPE, 뒤는 `AltibasePlanNode.getParentNodeAtDepth`의
    `IllegalArgumentException`("Argument depth: 1, this.depth: 0")이었다. 이 메서드는 그 깊이의 노드가 없으면 `null`을 돌려준다.
  - 같은 꼴(글 모양을 가정한 색인): 노드의 연산 이름과 옵션을 `(`에서 나누다 줄이 `(`로 끝나거나 `(`뿐이면 `ArrayIndexOutOfBoundsException`이었다.
    끝의 빈 조각도 남겨 나눈다(`split("\\(", -1)`). 앞 두 조각은 전과 같다.
  - 실제 계획의 생성자는 `build`의 오류를 던지고, 실제 계획 실행은 그 문장의 항목에 오류 글을 보인다(`SqlEditorPanel.addActualPlan`).
- 정상 글의 나무는 같다: 첫 계획 줄이 깊이 0이면 깊이가 바뀔 때 모은 줄이 늘 있으므로 노드를 만드는 곳이 바뀌지 않는다.
- 같은 결함에서 고친 로그(결함 630의 같은 꼴, 메시지만 남겨 스택 추적이 없음): `AltibaseDataSource`의 DBMS 출력 콜백 등록 실패(리플렉션 호출의
  오류는 메시지가 없어 로그에 `...: null`만 남았다), `AltibaseSynonym`의 대상 개체를 찾지 못한 경고, `AltibaseSQLDialect`의 `V$RESERVED_WORDS`
  읽기 실패(디버그), `AltibasePlanBuilder.main`(개발자용, `AltibaseConstants.DEBUG`가 `false`라 돌지 않음)의 경고를 예외와 함께 남긴다.
  그대로 둔 것: 복제 카탈로그가 없다는 디버그 줄(`isReplicationCatalogMissing`, 오류 코드로 가려낸 예상된 경우라 메시지로 충분하다), 기하 값의
  SRID와 WKT를 읽지 못한 경고(`AltibaseGeometryValueHandler`, 값의 글 오류라 스택 추적이 정보를 더하지 않고 행마다 남을 수 있다).
- 확인(시험 코드, 서버 없음): 빌드한 번들 위에서 `build`, 가짜 드라이버(`getExplainPlan()`이 주어진 글을 돌려줌) 위의
  `AltibaseQueryPlanner.planQueryExecution`(예상 계획)과 `AltibaseActualPlanProvider`의 `readOpenStatementPlan`(실제 계획), 등록이 실패하는 가짜
  드라이버 연결 위의 DBMS 출력 켜기를 불렀다. 고치기 전(같은 시험 코드에 이 결함 전의 세 클래스를 앞에 둠): 계획 줄이 없는 다섯 글과 첫 줄이
  들여쓰인 글은 NPE, `(`로 끝나는 줄과 `(`뿐인 줄은 `ArrayIndexOutOfBoundsException`이라 계획 보기에 "내부 오류"가 보였고, 깊이 0, 3, 1은
  "Argument depth: 1, this.depth: 0"이 보였다. 콜백 등록 실패의 로그는 `Failed to register DBMS output message callback method: null` 한 줄이었다.
  고친 뒤: 계획 줄이 없는 글은 "The server returned no execution plan", 들여쓰기 오류는 그 줄들을 적은 글이 보이고, `(`로 끝나는 줄은 노드가 된다.
  예상 계획의 계획 모드는 모든 경우 켜기 전 값(0)으로 돌아간다. 정상 글과 추적 로그(`||`)가 앞에 붙은 글의 나무(노드, 깊이, 부모, 연산, 옵션)는 고치기
  전과 같다. 콜백 등록 실패는 스택 추적과 `Caused by: java.sql.SQLException`(드라이버의 메시지)까지 앱 로그에 남는다.
- 서버에서 실행하지 못한 것: Altibase 계열 서버가 없어, 드라이버가 실제로 빈 계획 글이나 들여쓰인 첫 줄을 주는 문장이 있는지는 보지 못했다.

## 일반 PostgreSQL 모델의 루틴 지우기 (2026-12-21, 결함 628)

결함 624에서 찾은 것(`chromite/defect-628-generic-overloaded-drop`). 시험 환경: 일반 PostgreSQL 항목(PostgreSQL (Old), PgJDBC 42.7.14,
PostgreSQL 17)의 scratch 스키마에 같은 이름의 함수 넷, 형식만 다른 함수 여덟(`varchar`, `numeric(10,2)`, `character(5)`,
`timestamp with time zone`, `integer[]`, 스키마의 도메인과 복합 형식, `double precision`·`bit varying` 둘), OUT 매개변수가 있는 함수 둘,
VARIADIC 함수와 같은 이름의 함수, 같은 이름의 프로시저 둘, OUT·INOUT 매개변수가 있는 같은 이름의 프로시저 둘, 이름이 같은 함수와 프로시저,
따옴표가 필요한 이름(`"F Mixed"`)의 함수 둘, 겹치지 않는 함수·프로시저 셋(27개). Schema Compare용으로 원본 스키마(겹친 이름마다 하나)와
대상 스키마(같은 이름의 함수 셋, 프로시저 둘).

- 고치기 전에 본 것(Object Explorer의 Delete, 확인 대화상자의 Delete, 스크립트 미리 보기):
  - 모든 루틴의 글이 `DROP FUNCTION postgres.chr_628.f_ov;`처럼 인수가 없었다. 같은 이름의 함수 넷 가운데 어느 것을 골라도 같은 글이다.
  - 실행하면 겹친 이름은 서버가 거절했다(42725 "function name … is not unique", 프로시저도 같다).
  - 탐색기가 `f_stale(integer)`를 보이는 사이에 다른 연결이 그 함수를 지우고 `f_stale(text)`를 만든 뒤 탐색기에서 `f_stale`을 지우면, 글이
    `DROP FUNCTION postgres.chr_628.f_stale;`이라 고르지 않은 `f_stale(text)`가 지워졌다(다른 연결의 `pg_proc`로 확인).
  - Schema Compare에서 대상에만 있는 겹친 루틴을 고르면 동기화 글이 `DROP FUNCTION postgres.chr_628t.f_ov`를 두 번,
    `DROP PROCEDURE postgres.chr_628t.p_ov`를 한 번 썼다.
- 원인:
  - `GenericProcedureManager.addObjectDeleteActions`(ext.generic)는 메타 모델의 `supportsOverloadedProcedureNames`가 참일 때만 DROP에 입력
    인수 형식을 쓴다. 이 값의 기본은 거짓이고, 일반 공급자의 PostgreSQL 항목이 쓰는 `PostgreMetaModel`(ext.postgresql)은 바꾸지 않았다(참인
    메타 모델은 Snowflake와 Vertica뿐). PostgreSQL은 같은 이름의 루틴을 입력 인수 형식으로 가르고, 인수 없는 이름은 그 이름이 스키마에 하나일
    때만 받는다(PostgreSQL 문서 DROP FUNCTION·DROP PROCEDURE). 같은 메타 모델을 쓰는 Redshift는 늘 인수 형식을 요구한다(Redshift 문서
    DROP FUNCTION). PgJDBC는 루틴마다 `SPECIFIC_NAME`을 `이름_oid`로 따로 준다.
  - 그 값만 참으로 한 빌드에서 두 가지가 더 보였다.
    - Schema Compare 글은 여전히 인수가 없었다. 지우기 명령은 루틴을 모델의 목록에서 먼저 빼고(`SQLObjectEditor.deleteObject`의 반영) 글은
      그 뒤에 만든다. 그때까지 매개변수를 읽지 않은 루틴은 `GenericProcedure`가 "목록에 없는 루틴"이라며 매개변수 읽기를 거절했고, 관리자는
      그 오류를 삼키고 인수 없는 이름을 썼다. 탐색기의 Delete는 대개 노드를 보일 때 매개변수를 읽어 이 길을 타지 않았다.
    - 매개변수는 루틴의 이름으로 읽는다. 위 `f_stale` 순서에서 매개변수를 아직 읽지 않았으면 새 함수의 매개변수가 읽혀 글이
      `DROP FUNCTION postgres.chr_628.f_stale(text);`가 되었고, 고르지 않은 함수가 또 지워졌다.
- 고친 것:
  - `PostgreMetaModel.supportsOverloadedProcedureNames`(ext.postgresql)가 참이다.
  - DROP이 쓰는 서명을 메타 모델이 정한다(`GenericMetaModel.getProcedureSignature`, 기본은 전처럼 읽은 매개변수). `PostgreMetaModel`은 루틴의
    OID(특정 이름, 결함 523)로 서버가 루틴을 가리키는 인수(`pg_get_function_identity_arguments`)를 읽어
    `DROP FUNCTION postgres.chr_628.f_ov(a integer, b text);`처럼 쓴다. 이름·모드가 붙은 인수 목록이고 서버가 그대로 받는다(함수는 OUT 인수를
    빼고, 프로시저는 넣는다). 그 OID의 루틴이 없으면 글을 쓰지 않고 "no longer exists" 오류다. 특정 이름에 OID가 없는 드라이버와 8.4 앞의
    서버(Redshift는 8.0)는 읽은 매개변수로 쓴다.
  - `GenericProcedure.readProcedureColumns`(ext.generic): 컨테이너의 목록에 없는 루틴은 혼자 읽고 자기 특정 이름의 행만 받는다. 목록의 같은
    이름 루틴은 건드리지 않는다. 특정 이름이 없거나 목록의 같은 이름 루틴과 같으면(특정 이름 자리에 루틴 이름을 쓰는 드라이버), 또 행에 특정
    이름이 없으면 행을 가를 수 없어 오류다(기본 서명을 쓰는 Snowflake·Vertica의 지우기).
  - `GenericProcedureManager`(ext.generic): 서명을 쓰는 메타 모델에서 서명을 읽지 못하면 인수 없는 이름으로 대신하지 않고 오류를 낸다.
- 같은 플래그나 같은 관리자로 루틴을 가리키는 다른 곳(코드와 앱에서 확인):
  - 이 플래그를 읽는 곳은 `GenericProcedureManager`의 DROP뿐이다(Snowflake 메타 모델의 DDL은 자기 서명을 직접 쓴다). Script as ▸ DROP To와
    Schema Compare의 지우기는 같은 관리자의 글이라 함께 고쳐졌다(Script as는 코드로 봄).
  - 이름 바꾸기: 일반 모델의 루틴 관리자는 이름 바꾸기를 하지 않는다(`DBEObjectRenamer`가 아니다). 탐색기에 Rename이 없다.
  - DDL·CREATE OR REPLACE: `PostgreMetaModel.getProcedureDDL`이 OID로 `pg_get_functiondef`를 읽는다(결함 523). 겹쳐 쓴 함수와 OUT 매개변수
    프로시저의 DDL 탭이 제 정의다. Schema Compare의 만들기 글(CREATE OR REPLACE)도 그 정의다.
  - Execute Procedure: 호출 글(`ProcedureCallScript`)은 루틴 이름과 값이고 서버가 값의 형식으로 겹친 루틴을 고른다. 플래그를 쓰지 않는다.
  - Schema Compare의 짝짓기: 일반 모델의 루틴은 이름으로 짝짓는다(아래 "남긴 것").
- 확인(고친 빌드, 새 작업 공간의 앱, 같은 시험 구성, 앱 안 시험 코드가 Object Explorer의 Delete 명령과 Schema Compare의 모델을 부름):
  - 미리 보기: 27개 루틴 모두 자기 인수(`f_ov()`, `f_ov(a integer)`, `f_ov(a integer, b text)`, `f_ov(x date, y date, z date)`,
    `f_ty(v character varying)`, `f_ty(v numeric)`, `f_ty(v character)`, `f_ty(v timestamp with time zone)`, `f_ty(v integer[])`,
    `f_ty(v chr_628.d_code)`, `f_ty(v chr_628.t_pair)`, `f_ty(v double precision, w bit varying)`, `f_out(a integer, OUT b integer, OUT c text)`,
    `f_var(VARIADIC v integer[])`, `DROP PROCEDURE …p_ov(IN a integer, IN b integer)`, `p_out(IN a text, INOUT b text)`, `fp_same(a integer)`와
    `DROP PROCEDURE …fp_same(IN a text, IN b text)`, `"F Mixed"(a integer)`, `f_none()` 등). 매개변수를 읽지 않은 루틴도 같다.
  - 실행: 27개를 하나씩 Execute로 지웠다. 오류 대화상자가 없고 다른 연결의 `pg_proc`에 그 27개가 남지 않았다.
  - 위 `f_stale` 순서(매개변수를 읽은 함수와 읽지 않은 함수 둘 다): 미리 보기 전에 "Routine '…f_stale' no longer exists" 오류이고 서버에
    `f_stale(text)`가 남았다.
  - 매개변수를 읽지 않은 채 Schema Compare: 대상에만 있는 셋이 `DROP FUNCTION postgres.chr_628t.f_ov(a integer)`,
    `…f_ov(a integer, b text)`, `DROP PROCEDURE …p_ov(IN a integer, IN b integer)`다.
  - 목록에서 뺀 루틴(시험 코드가 지우기 명령을 만들고 되돌림): 매개변수가 자기 행만(`f_ov(int4)`, `p_ov(int4)`)이다.
  - DDL 탭, Execute Procedure(`f_ov(7, 'abc')`는 `abc`, `CALL p_ov(7, 8)`)가 고치기 전과 같다. 앱 기록에 오류가 없다.

## Altibase 계열 계획 나무의 형제 노드 (2026-12-21, 결함 633)

결함 632에서 코드와 시험 코드로 찾은 것(`chromite/defect-633-altibase-plan-tree`). 예상 계획과 실제 계획의 나무는 `AltibasePlanBuilder.build`가
드라이버의 계획 글로 만든다.

- 계획 글의 형식(Altibase 7.3 Performance Tuning Guide "The Explain Plan", 서버의 계획 출력 코드): 노드 하나가 연산 줄 한 줄이고, 자식은 부모보다
  한 칸 더 들여 쓰며, 같은 깊이의 노드는 먼저 나온 것이 왼쪽 자식이다. 추적 설정이 켜지면 연산 줄 뒤에 자세한 줄이 붙는다.
  `TRCLOG_DETAIL_MTRNODE`·`TRCLOG_RESULT_DESC`는 노드의 깊이에 `[ TARGET INFO ]`·`[ myNode NODE INFO, … ]`·`[ RESULT ]` 같은 머리 줄과 그 아래 줄을,
  `TRCLOG_DETAIL_PREDICATE`는 한 칸 더 깊이 `[ FIXED KEY ]`·`[ VARIABLE KEY ]`·`[ FILTER ]` 머리 줄과 AND/OR/NOT 나무로 들여 쓴 조건 줄을 쓴다.
  부질의는 `::SUB-QUERY BEGIN`과 `::SUB-QUERY END` 사이에 한 칸 더 깊이 쓴다. 자식은 자세한 줄 다음에 온다. 그래서 노드 하나는 여러 줄일 수 있지만
  연산은 늘 한 줄이고, 같은 깊이의 연속된 연산 줄은 형제다.
- 근본 원인: 줄의 종류를 보지 않고 깊이만 보아, 같은 깊이의 연속된 줄을 한 노드로 모으고 깊이가 바뀌면 새 노드를 만들었다
  (`AltibasePlanBuilder.java:104-118`, 고치기 전). 그래서
  - 형제 연산이 한 노드가 됐다. 예: 내장 예시의 JOIN 밑 `SCAN ( TABLE: CUSTOMERS … )`와 `VIEW ( ORDERS_T … )`가 한 노드가 되고, VIEW의 하위 나무가
    SCAN의 자식으로 붙었다. 자세한 줄 바로 뒤의 자식 연산도 자세한 줄과 합쳐졌다(예: `FILTER` 밑의 `[ FILTER ]` 조건과 `GROUP-AGGREGATION`).
  - 한 칸 더 깊은 조건 줄(`[ VARIABLE KEY ]`, `OR`, `AND`, 조건식)이 SCAN의 자식 노드가 되고, `[ FILTER ]` 노드는 이름 때문에 FILTER 종류가 됐다.
  - 노드의 연산 이름과 옵션을 여러 줄 글 전체에서 나눠 옵션에 다음 줄들이 섞였다.
- 고친 것(ext.altibase):
  - 연산 줄마다 노드를 만들고, 자세한 줄은 앞 노드의 글에 붙인다. 노드보다 깊은 자세한 줄은 그 차이만큼 들여 써 조건 나무가 보이게 한다.
    `[`로 시작하는 줄은 자세한 줄이고, 그 뒤로는 노드보다 한 칸 이하로 들여 쓰고 서버의 연산 이름(Performance Tuning Guide의 계획 노드와 서버의
    DML 등 연산, `AltibasePlanBuilder.OPERATOR_NAMES`)으로 시작하는 줄만 새 노드다. 조건 줄도 한 칸 깊이에 오기 때문이다. 이름 뒤에는 줄 끝,
    빈칸, `( `만 온다(조건과 결과 목록의 함수는 `COUNT(`처럼 빈칸 없이 쓴다). 자세한 줄이 없는 노드 뒤의 줄과 `::SUB-QUERY` 줄은 늘 새 노드다.
    추적 로그(`|` 줄)의 그래프는 `[[ … ]]` 줄마다 노드다.
  - 빈 줄에서 깊이를 되돌린다는 주석의 블록은 쓰지 않는 지역 변수만 바꿨다. 빈 줄에서 읽던 노드를 끝내고 다음 줄부터 새 나무를 시작한다(추적
    로그와 계획 사이, 두 계획 사이). 구분선은 추적 로그 그래프 안에도 있어 건너뛰기만 한다.
  - 줄을 `\r?\n`으로 나눠 CRLF 글의 구분선(끝에 `\r`)도 건너뛴다.
  - 계획 뒤의 알림 줄(`* AUTO STATISTICS USED: 2`)은 노드로 만들지 않는다. `* SIMPLE`에서 멈추는 것은 그대로다.
  - `AltibasePlanNode`: INSERT 노드의 종류 분기가 `"INERT"` 오타라 MODIFY가 아니라 DEFAULT였다. 연산 이름과 옵션은 노드 글의 첫 줄(연산 줄)에서만
    읽는다. 저장한 계획 파일에 `plan`이 없으면 NPE였다. 다른 계획기(Oracle, Exasol 등)처럼 없는 속성은 기본값(빈 글)으로 읽는다.
- 시험 플러그인: `AltibaseExplainPlanTest`는 노드가 하나 이상인지만 본다. 옛 모양을 기대하지 않아 고치지 않았다.
- 확인(시험 코드, 서버 없음): 빌드한 번들 위에서 `build`로 표본 글 열두 개의 나무를 고치기 전(이 결함 전의 두 클래스를 앞에 둠)과 뒤에 찍었다.
  표본: 내장 예시(시험 플러그인의 예시와 같은 글)와 그 CRLF 판, 문서의 예시 넷(Example 1, `TRCLOG_DETAIL_PREDICATE`, 부질의, `TRCLOG_DETAIL_MTRNODE`와
  결과 캐시), 서버의 출력 형식대로 만든 INSERT VALUES·INSERT SELECT·SET 부질의가 있는 UPDATE·DELETE, 빈 줄을 사이에 둔 두 계획, HAVING 조건의
  FILTER. 문서에는 DML 계획 예시가 없다(계획 나무는 SELECT 문만 다룬다고 적혀 있다).
  - 고치기 전: 내장 예시 30노드 중 SCAN과 VIEW가 한 노드, 조건 줄이 노드 12개(CRLF 판은 구분선이 노드가 되어 31노드). 문서의 조건 예시는 조건이 노드 3개,
    부질의 예시는 `::SUB-QUERY BEGIN`과 부질의의 PROJECT가 한 노드, 결과 캐시 예시는 알림 줄이 뿌리 노드. INSERT는 DEFAULT 종류. 빈 줄을 사이에 둔
    두 PROJECT가 한 노드. HAVING 예시는 GROUP-AGGREGATION이 조건과 한 노드. `plan`이 없는 저장 노드는 NPE.
  - 고친 뒤: 내장 예시는 추적 로그 그래프 3개와 계획 둘(PROJECT 뿌리), 19노드이고 SCAN과 VIEW가 JOIN의 두 자식이다. CRLF 판도 같은 나무다. 문서 예시는
    문서의 들여쓰기대로 연산마다 한 노드이고 조건·자세한 줄은 그 노드의 글에 있다. INSERT·UPDATE·DELETE는 MODIFY. 빈 줄 뒤의 PROJECT는 새 뿌리.
    `plan`이 없는 저장 노드는 빈 글로 읽힌다.
- 서버에서 실행하지 못한 것: Altibase 계열 서버가 없어, 드라이버가 주는 계획 글에 추적 설정의 자세한 줄과 DML 계획이 실제로 위 형식대로 오는지는
  보지 못했다. 새 판의 서버가 목록에 없는 연산 이름을 자세한 줄 바로 뒤에 쓰면 그 줄은 앞 노드의 자세한 줄이 된다.

## Altibase 계열 계획 노드의 종류 (2026-12-21, 결함 635)

결함 633에서 찾은 것(`chromite/defect-635-altibase-plan-node-kinds`). 계획 노드의 종류(`DBCPlanNodeKind`)는 계획 표의 행 바탕색(테이블 전체 읽기는
오류 색, 인덱스 읽기는 경고 색, `ExecutionPlanView`)과 저장한 계획 파일의 `kind`에 쓰인다. 그래픽 계획의 연산자 아이콘은 종류가 아니라 연산 이름의
낱말로 고른다(`PlanDiagramBuilder.classify`).

- 근본 원인: `AltibasePlanNode.getNodeKind`가 낱말 목록(SCAN, VIEW, PROJECT, …)을 차례로 보며 연산 이름에 그 낱말이 들었는지로 종류를 정했다.
  연산 이름은 낱말을 함께 쓰므로 먼저 본 낱말이 다른 연산의 종류를 주었다. 또 SCAN은 옵션에 `FULL SCAN`이 있는지만 보았다.
  - `VIEW-SCAN`과 `PARALLEL-SCAN-COORDINATOR`가 SCAN이 먼저 맞아 인덱스 읽기(INDEX_SCAN)였다.
  - 인덱스 전체 읽기(`SCAN ( TABLE: T1, INDEX: T1_IDX, FULL SCAN, … )`)가 테이블 전체 읽기(TABLE_SCAN), `RID SCAN`이 인덱스 읽기였다.
  - 목록에 없거나 분기가 없는 연산은 DEFAULT였다(CONCATENATION, COUNT, DISTINCT, MATERIALIZATION, STORE, SET-DIFFERENCE, SET-INTERSECT, MOVE 들).
    MERGE 문은 MERGE 종류, GROUP-CUBE·GROUP-ROLLUP은 GROUP, PROJECT는 집합 연산의 SET이었다. 추적 로그 그래프도 이름의 낱말로 종류를 받았다
    (`[[ PROJECTION GRAPH ]]`는 SET, `[[ SORTING GRAPH ]]`는 SORT).
- 고친 것(ext.altibase `AltibasePlanNode`): 연산 이름 전체로 종류를 정한다(`AltibasePlanBuilder.OPERATOR_NAMES`의 모든 이름). 근거는 Altibase 7.3
  Performance Tuning Guide "Plan Nodes"의 각 노드 설명이고, 다른 계획기의 같은 연산(SQL Server, Mimer, Hive, Oracle)과 맞췄다.
  - SCAN: 옵션 항목에 `INDEX:`가 있으면 INDEX_SCAN(범위 읽기와 인덱스 전체 읽기), `RID SCAN`이면 DEFAULT(행 번호로 바로 읽음, SQL Server의 RID Lookup과
    같다), 나머지(`FULL SCAN`, 파티션 읽기)는 TABLE_SCAN.
  - SELECT: VIEW, VIEW-SCAN(MATERIALIZATION 자식이 저장한 뷰의 행을 읽는다), PROJECT(선택 목록, Hive의 project와 같다).
  - JOIN: JOIN, SEMI-JOIN, ANTI-JOIN, LEFT-OUTER-JOIN, FULL-OUTER-JOIN, ANTI-OUTER-JOIN, MERGE-JOIN, SEMI-MERGE-JOIN, ANTI-MERGE-JOIN.
  - SORT: SORT, LIMIT-SORT, WINDOW SORT. HASH: HASH. FILTER: FILTER. GROUP: GROUPING(정렬 순서로 묶음).
  - AGGREGATE: AGGREGATION, GROUP-AGGREGATION, GROUP-CUBE, GROUP-ROLLUP, COUNT(GROUP BY 없는 COUNT(*)를 노드가 직접 센다. 안내서 예시처럼
    `FULL SCAN`이어도 ACCESS가 1일 수 있어 테이블 전체 읽기로 칠하지 않는다).
  - UNION: BAG-UNION, CONCATENATION, RECURSIVE UNION ALL. SET: DISTINCT(해시로 중복 제거, Mimer의 TempTableDistinct와 같다), SET-DIFFERENCE,
    SET-INTERSECT.
  - MATERIALIZE: MATERIALIZATION, STORE(중간 결과를 임시 테이블에 저장).
  - MODIFY: INSERT, MULTIPLE-INSERT, SHARD-INSERT, UPDATE, DELETE, MERGE, MOVE, SHARD-DML-EXECUTOR.
  - DEFAULT: CONNECT BY, COUNTER, DELAY, PARALLEL-QUEUE, PARALLEL-SCAN-COORDINATOR, PARTITION-COORDINATOR, SHARD-COORDINATOR, 추적 로그 그래프,
    `::SUB-QUERY` 줄.
- 표본 글: 개발자용 `AltibasePlanBuilder.main`의 예시와 시험 플러그인 `AltibaseExplainPlanTest`의 예시에서 `"|  |[[ SORTING GRAPH ]]"` 뒤에
  줄바꿈이 빠져 다음 구분선이 그 줄에 붙었다. 두 곳 모두 줄바꿈을 더했다. 시험은 노드가 하나 이상인지만 보므로 결과는 같다.
- 확인(시험 코드, 서버 없음): 빌드한 번들 위에서 결함 633의 표본 열두 개, 연산 이름마다 한 줄인 표본(안내서 형식, 안내서에 형식이 없는 연산은
  이름만), 두 예시의 고치기 전과 뒤 글로 `build`의 나무를 만들어 노드마다 연산, 옵션, 종류를 고치기 전(이 결함 전의 두 클래스를 앞에 둠)과 뒤에 찍었다.
  나무 모양은 같고 종류만 위 목록대로 바뀌었다. 예시 글은 고치기 전에 `[[ SORTING GRAPH ]]|  |----…`가 한 노드 이름이었고 고친 뒤에는
  `[[ SORTING GRAPH ]]`다.
- 서버에서 실행하지 못한 것: Altibase 계열 서버가 없어, 안내서에 없는 연산(COUNTER, DELAY, GROUP-CUBE, GROUP-ROLLUP, MERGE, MOVE, MULTIPLE-INSERT,
  SHARD-*, WINDOW SORT, RECURSIVE UNION ALL, SEMI-JOIN 들)이 실제로 하는 일과 `RID SCAN` 줄의 모양은 이름과 안내서의 표로만 판단했다.

## 일반 모델 루틴의 Schema Compare 짝짓기 (2026-12-21, 결함 634)

결함 628에서 찾은 것(`chromite/defect-634-compare-generic-overloads`). 시험 환경: 일반 PostgreSQL 항목(PostgreSQL (Old), PgJDBC 42.7.14,
PostgreSQL 17). 원본 스키마(루틴 30개)와 대상 스키마(31개): 겹친 이름 `f_ov`가 원본에 `(integer)`·`(integer, text)`, 대상에 `()`·`(integer)`·
`(integer, text)`(본문이 다름), 프로시저 `p_ov`가 원본에 `(integer, integer)`, 대상에 `(integer)`·`(integer, integer)`, `f_sig`가 원본에
`(integer)`, 대상에 `(text)`, 따옴표가 필요한 이름 `"F Mixed"`가 원본에 `(integer)`·`(text)`, 대상에 `(text)`, 이름이 같은 함수
`fp_same(integer)`와 프로시저 `fp_same(text, text)`(프로시저 본문이 다름), 매개변수 이름만 다른 `f_pn`, 스키마의 도메인·배열·VARIADIC 인수,
겹치지 않는 함수 스물.

- 고치기 전에 본 것(앱의 Schema Compare, 그 Generate Script, 쿼리 창에서 실행):
  - "10 differences, 22 identical objects". 원본에만 `F Mixed` 하나, 대상에만 `f_ov`(`(integer, text)`)와 `p_ov`(`(integer, integer)`), 다름 일곱.
    다름의 짝은 원본 `F Mixed(integer)`↔대상 `F Mixed(text)`, `f_ov(integer)`↔`f_ov()`, `f_ov(integer, text)`↔`f_ov(integer)`,
    `f_sig(integer)`↔`f_sig(text)`, `p_ov(integer, integer)`↔`p_ov(integer)`였다. 같은 이름이 양쪽에 여럿이면 목록 순서로 짝지었기 때문이다.
  - 동기화 글이 원본에도 있는 대상의 `f_ov(a integer, b text)`와 `p_ov(IN a integer, IN b integer)`를 지우고, 원본에 없는 `f_ov()`·
    `p_ov(integer)`·`f_sig(text)`는 남겼다. 실행한 뒤 대상에서 `p_ov(integer, integer)`가 사라졌다(지운 뒤 다시 만들지 않음).
- 원인: `SchemaComparer`(cmp.simple)는 루틴을 `getObjectKey`의 키로 짝짓는다. 키는 `DBPOverloadedObject`면 인수 형식을 붙인 이름, 아니면
  이름이다. 전용 PostgreSQL 모델의 루틴(`PostgreProcedure`)은 `DBPOverloadedObject`라 `f_ov(int4)`처럼 짝지어지지만, 일반 모델의 루틴
  (`GenericProcedure`)은 아니다. 목록을 읽을 때 인수를 모르기 때문이다(탐색기 이름에 형식을 붙이지 않은 결함 624와 같은 이유).
- 고친 것:
  - `GenericMetaModel.getProcedureArgumentTypes`(ext.generic): 컨테이너의 루틴들의 입력 인수 형식(IN·INOUT 매개변수, `int4, text`처럼).
    기본은 읽은 매개변수다(드라이버 호출이 루틴 이름마다 하나).
  - `PostgreMetaModel`(ext.postgresql)은 스키마의 루틴 전부를 질의 하나로 읽는다. 루틴의 OID(특정 이름, 결함 523)로 `pg_proc`의
    `oidvectortypes(proargtypes)`를 받는다. 서버가 루틴을 가리키는 입력 인수 형식이고(함수·프로시저 모두 OUT 인수는 빠진다), 매개변수 이름은
    없다(`f_pn(a integer)`와 `f_pn(x integer)`는 같은 루틴의 다른 판이다). OID가 없는 루틴과 그 스키마에 없는 루틴은 매개변수로 읽는다.
    결함 628의 `getProcedureSignature`(DROP 글)는 쓰지 않았다. 인수 이름·모드가 들어가 위 `f_pn`을 가르고, 루틴마다 질의 하나다.
  - `SchemaComparer`(cmp.simple, ext.generic을 새로 요구): 메타 모델이 `supportsOverloadedProcedureNames`를 말하는 일반 모델의 루틴은
    `이름(입력 인수 형식)`으로 짝짓는다(`readRoutineKeys`, 컨테이너마다 한 번). 원본 키의 스키마는 전용 모델의 키처럼 대상 이름으로 바꾼다
    (`f_dom(chr_634s.d_code)` ↔ `f_dom(chr_634t.d_code)`). 그 값이 거짓인 서버의 루틴은 전처럼 이름으로 짝짓고 매개변수를 읽지 않는다.
    항목 이름에도 인수 형식이 붙는다(`f_ov(integer, text)`).
- 확인(고친 빌드, 새 작업 공간의 앱, 같은 시험 구성):
  - "8 differences, 25 identical objects". 원본에만 `F Mixed(integer)`·`f_sig(integer)`, 대상에만 `f_ov()`·`f_sig(text)`·`p_ov(integer)`,
    다름 `f_ov(integer, text)`·`f_pn(integer)`·`fp_same(text, text)`. 정의 비교 창의 두 쪽이 같은 인수의 루틴이다.
  - 동기화 글(대상에만 있는 것도 고름)이 `DROP FUNCTION …f_ov()`, `…f_sig(a text)`, `DROP PROCEDURE …p_ov(IN a integer)`와 다섯 루틴의
    CREATE OR REPLACE다. `f_pn`을 빼고 실행하니 오류 없이 끝났고, 두 스키마의 루틴(이름·입력 인수·종류·본문)이 같아졌다(다른 연결의 `pg_proc`).
    다시 비교하면 다름은 뺀 `f_pn(integer)` 하나다.
  - 비용(새로 연결한 뒤 첫 비교, 드라이버 문장 수): 고치기 전 126, 고친 뒤 126. 늘어난 것은 스키마마다 질의 하나(둘)이고, 짝이 하나 줄어 정의
    읽기가 둘 줄었다. 같은 30개 루틴의 인수를 매개변수로 읽으면 스키마마다 29문장(약 1.6초), 질의 하나는 1문장(62 ms)이다. 고친 뒤 비교는
    매개변수를 읽지 않는다.
  - 전용 PostgreSQL 연결의 같은 두 스키마: 고친 빌드에서도 키가 `f_ov(int4, text)`처럼 그대로이고 결과가 위와 같다("8 differences, 25 identical
    objects"). 일반 SQL Server 항목(값이 거짓): 루틴이 전처럼 이름(`p_x`)으로 짝지어지고 매개변수를 읽지 않는다.
  - 앱 기록에 오류가 없다.

## Oracle·PostgreSQL 계획 노드의 종류 (2026-12-21, 결함 636)

결함 635에서 찾은 것(`chromite/defect-636-oracle-pg-plan-node-kinds`). 노드 종류(`DBCPlanNodeKind`)가 쓰이는 곳은 "Altibase 계열 계획 노드의
종류"와 같다(계획 표의 행 바탕색, 저장한 계획 파일의 `kind`).

- 근본 원인: `OraclePlanNode.getNodeKind`와 `PostgrePlanNodeBase.getNodeKind`가 같은 낱말 목록("result", "index", "hash", "join", "merge" …)을
  차례로 보며 연산 이름에 그 낱말이 들었는지로 종류를 정했다. 목록에 오타("inset", "foregin")와 두 번 든 "merge"가 있었고, 테이블 전체 읽기
  규칙이 없었다. Oracle은 OPTIONS를 보지 않았다.
  - Oracle: `TABLE ACCESS FULL`·`TABLE ACCESS SAMPLE`이 DEFAULT라 테이블 전체 읽기 색이 칠해지지 않았다. HASH JOIN은 HASH, HASH GROUP BY·
    HASH UNIQUE도 HASH, SORT AGGREGATE·SORT GROUP BY는 SORT, INSERT 문(`INSERT STATEMENT`, `LOAD TABLE CONVENTIONAL`, `LOAD AS SELECT`,
    `MULTI-TABLE INSERT`)은 DEFAULT, MERGE 문은 MERGE였다. UNION-ALL, MINUS, INTERSECTION, VIEW, SELECT STATEMENT, 표 함수, STATISTICS
    COLLECTOR(AGGREGATE)도 맞지 않았다.
  - PostgreSQL: `Seq Scan`, `Sample Scan`, `Foreign Scan`이 DEFAULT라 칠해지지 않았다. Hash Join은 HASH, Gather Merge는 MERGE, ProjectSet은 SET,
    Append·Recursive Union·SetOp·Unique는 DEFAULT였다.
  - 같은 원인의 다른 경로: PostgreSQL 저장 계획을 불러오면 병렬 노드의 형식이 "Parallel Parallel Seq Scan"이 되었다(`PostgrePlanNodeExternal`).
    파일에는 표시용 형식("Parallel Seq Scan")과 `Parallel-Aware`가 함께 있고, 읽은 뒤 표시용 앞말을 다시 붙였다.
- 고친 것(ext.oracle `OraclePlanNode`): OPERATION 값 전체로 종류를 정하고, 같은 연산이 다른 일을 하는 곳만 OPTIONS 값 전체로 나눈다. 목록에
  없는 옵션은 그 연산의 종류다. 근거는 Oracle SQL Tuning Guide의 PLAN_TABLE 연산·옵션 표와 시험 서버(23ai)의 `V$SQL_PLAN`에 있는 연산·옵션.
  - TABLE_SCAN: `TABLE ACCESS`, `MAT_VIEW ACCESS`, `MAT_VIEW REWRITE ACCESS`의 FULL, SAMPLE, INMEMORY FULL, STORAGE FULL. 다른 옵션(BY INDEX
    ROWID, BY USER ROWID, BY ROWID RANGE, CLUSTER, HASH)은 행 번호나 키로 읽으므로 DEFAULT.
  - INDEX_SCAN: INDEX(모든 옵션), BITMAP INDEX, DOMAIN INDEX.
  - JOIN: NESTED LOOPS, HASH JOIN, MERGE JOIN, CUBE JOIN(모든 옵션).
  - HASH: GROUP BY·GROUP BY PIVOT·GROUP BY ROLLUP은 AGGREGATE, UNIQUE는 SET, 나머지는 HASH.
  - SORT: AGGREGATE·GROUP BY·GROUP BY NOSORT·GROUP BY PIVOT·GROUP BY ROLLUP은 AGGREGATE(SORT AGGREGATE는 아무것도 정렬하지 않는다),
    UNIQUE·UNIQUE NOSORT는 SET, 나머지(ORDER BY, JOIN …)는 SORT. WINDOW SORT·WINDOW SORT PUSHED RANK는 SORT, 다른 WINDOW는 DEFAULT.
  - MATERIALIZE: BUFFER(BUFFER SORT는 자식 행을 다시 읽으려 담아 둘 뿐 정렬하지 않는다), RESULT CACHE, `LOAD AS SELECT (CURSOR DURATION MEMORY)`
    (WITH 질의를 임시 테이블에 담음).
  - FILTER: FILTER, JOIN FILTER, PART JOIN FILTER. UNION: UNION-ALL, UNION ALL PUSHED PREDICATE, UNION ALL (RECURSIVE WITH), CONCATENATION, UNION.
    SET: MINUS, INTERSECTION. SELECT: SELECT STATEMENT, VIEW, VIEW PUSHED PREDICATE.
  - FUNCTION: COLLECTION ITERATOR, POLYMORPHIC TABLE FUNCTION, XMLTABLE EVALUATION, JSONTABLE EVALUATION.
  - MODIFY: INSERT·UPDATE·DELETE·MERGE STATEMENT, LOAD TABLE CONVENTIONAL, 다른 LOAD AS SELECT, MULTI-TABLE INSERT와 그 INTO, UPDATE, DELETE, MERGE.
  - DEFAULT: 나머지(COUNT, COUNT STOPKEY, FIRST ROW, FOR UPDATE, INLIST ITERATOR, BITMAP CONVERSION·AND·OR·MERGE·MINUS, PARTITION *, PX *,
    REMOTE, SEQUENCE, CONNECT BY, FAST DUAL, FIXED TABLE, STATISTICS COLLECTOR, TEMP TABLE TRANSFORMATION 들).
- 고친 것(ext.postgresql `PostgrePlanNodeBase`, `PostgrePlanNodeExternal`): 서버가 쓴 노드 형식 이름 전체로 정한다(XML 계획의 "Node Type",
  PostgreSQL 17 `explain.c`의 `ExplainNode`). 화면의 형식은 병렬 노드에 "Parallel "을 붙인 것이라 종류는 붙이기 전 이름으로 정한다.
  - TABLE_SCAN: Seq Scan, Sample Scan, Foreign Scan(Operation이 Select이거나 없음; Insert·Update·Delete면 외부 서버가 바꾸는 것이라 MODIFY).
  - INDEX_SCAN: Index Scan, Index Only Scan, Bitmap Index Scan. Bitmap Heap Scan은 Bitmap Index Scan이 찾은 페이지를 읽으므로 DEFAULT.
  - JOIN: Nested Loop, Hash Join, Merge Join. HASH: Hash. SORT: Sort, Incremental Sort. AGGREGATE: Aggregate(모든 Strategy). GROUP: Group.
  - UNION: Append, Merge Append, Recursive Union. SET: SetOp, Unique. MATERIALIZE: Materialize, Memoize. RESULT: Result.
  - FUNCTION: ProjectSet(선택 목록의 집합 반환 함수), Function Scan, Table Function Scan. MODIFY: ModifyTable.
  - DEFAULT: 나머지(Bitmap Heap Scan, Tid Scan, Tid Range Scan, Subquery Scan, Values Scan, CTE Scan, WorkTable Scan, Named Tuplestore Scan,
    Custom Scan, Gather, Gather Merge, BitmapAnd, BitmapOr, LockRows, Limit, WindowAgg).
  - 저장 계획을 읽을 때 `Parallel-Aware`가 참이고 형식이 "Parallel "로 시작하면 그 앞말을 뗀다(이미 저장된 파일도 그 형식이다).
- TEXT 형식 계획(XML 계획이 없는 서버, `supportsExplainPlanXML`이 거짓)도 노드를 위 이름으로 읽어 같은 종류가 나온다("PostgreSQL TEXT 계획의
  노드 이름").
- 확인(빌드한 앱, 예상 계획 Ctrl+L, 같은 프로세스 안의 시험 코드로 계획 표와 노드를 읽음): Oracle 23ai(1521)와 PostgreSQL 17의 시험 테이블에서
  테이블 전체·표본 읽기, 인덱스 고유·범위·내림차순·전체·빠른 전체·비트맵 읽기, NESTED LOOPS·HASH JOIN·MERGE JOIN(외부 조인, 카티션 곱 포함),
  SORT·HASH 집계와 중복 제거, FILTER, UNION·UNION ALL·MINUS·INTERSECT, WINDOW, ROWNUM, 재귀 WITH, 표 함수, JSON_TABLE, WITH 구체화,
  INSERT(일반, APPEND, INSERT ALL)·UPDATE·DELETE·MERGE와, PostgreSQL의 Seq·Index·Index Only·Bitmap·Tid·Sample·Foreign Scan, Nested Loop·Hash
  Join·Merge Join, Sort, Aggregate(Plain·Sorted·Hashed), Unique, Append, SetOp, Materialize, Limit, WindowAgg, ProjectSet, Function Scan, 재귀
  CTE, LockRows, ModifyTable(Insert·Update·Delete·Merge), 병렬 계획(Gather, Gather Merge, Parallel Seq Scan·Hash Join·Hash·Index Only Scan)의
  고치기 전과 뒤 종류를 찍었다. 고친 뒤 테이블 전체 읽기가 오류 색으로 칠해지고, 저장한 계획 파일의 `kind`와 그 파일을 다시 읽은 계획의
  종류가 같다. 병렬 계획을 다시 읽으면 형식이 "Parallel Seq Scan"이다. TEXT 형식 계획의 확인은 "PostgreSQL TEXT 계획의 노드 이름"에 있다.
- 서버에서 보지 못한 것: Oracle의 INMEMORY·STORAGE 읽기(In-Memory, Exadata), MAT_VIEW ACCESS, CUBE JOIN, POLYMORPHIC TABLE FUNCTION,
  XMLTABLE EVALUATION, DOMAIN INDEX, RESULT CACHE(시험 서버에서 결과 캐시가 계획에 나오지 않음)와 PostgreSQL의 Incremental Sort, Merge
  Append, Memoize, Group, Table Function Scan, 외부 서버가 바꾸는 Foreign Scan(Insert·Update·Delete)은 문서와 소스의 이름으로만 정했다.

## 일반 PostgreSQL 모델의 search_path (2026-12-21, 결함 638)

`chromite/defect-638-generic-pg-search-path`. 일반 공급자의 PostgreSQL 연결(드라이버 `postgresql_generic`, "PostgreSQL (Old)")에서 스키마 비교의
동기화 스크립트 창이 자기 세션에 `SET search_path = "postgres"`(데이터베이스 이름)를 실행했다. 그 뒤 세션의 `current_schema()`가 NULL이 되어
이름만 쓴 개체를 찾지 못했다.

- 드라이버 설정: 기본 개체 바꾸기 문장 `query-set-active-db`가 `SET search_path = "?"`이고 `active-entity-type`이 schema다. PgJDBC는 서버의
  데이터베이스를 모두 카탈로그로 돌려주므로 연결은 카탈로그(데이터베이스) 아래에 스키마가 있는 모양이 된다.
- 같은 원인으로 데이터베이스 이름을 search_path에 넣던 경로(고치기 전 빌드에서 서버 문장 로그와 쿼리 관리자로 확인):
  - 스키마 비교 스크립트 창, 스키마 노드에서 연 쿼리 창: 창의 세션에 `SET search_path = "postgres"`. 연 스키마는 버려졌다.
  - 쿼리 창의 데이터베이스 고르기 목록: 데이터베이스(카탈로그)만 나오고, 다른 데이터베이스 `other_db`를 고르면 `SET search_path = "other_db"`. 목록은 그 이름을
    보여 주지만 세션은 원래 데이터베이스에 있고 스키마는 없다.
  - "기본값으로 설정": 스키마에 쓰면 `SET search_path = "postgres"`, 데이터베이스에 쓰면 그 이름으로 search_path를 바꿨다.
- 근본 원인(ext.generic `GenericExecutionContext`): 드라이버의 문장 하나를 카탈로그와 스키마 양쪽에 썼고 드라이버가 정한 종류를 보지 않았다.
  카탈로그 아래에 스키마가 있으면 카탈로그 바꾸기만 지원한다고 했고(`supportsCatalogChange`가 스키마가 없다는 이유로 참, `supportsSchemaChange`는 거짓),
  기본 카탈로그가 없었다. 그래서 창을 여는 코드와 고르기 목록이 데이터베이스 이름을 `setDefaultCatalog`에 넘겼고, 그 이름이 `?` 자리에 들어갔다.
  스키마 인자는 버려졌고 연결 전체의 선택 종류가 카탈로그로 바뀌었다. 캐시된 기본값은 스키마 이름을 카탈로그 이름으로 돌려주었다.
- 전용 PostgreSQL 모델(ext.postgresql `PostgreExecutionContext`)은 데이터베이스를 인스턴스로 다룬다. 데이터베이스를 바꾸면 다시 연결하고,
  스키마를 바꿀 때만 search_path를 바꾼다.
- 고친 것(ext.generic `GenericExecutionContext`만): 문장이 스키마를 받는다고 드라이버가 정했으면(`isSchemaStatement`: API 선택이 아니고
  `query-set-active-db`가 있고 `active-entity-type`이 schema) 카탈로그 이름을 그 문장에 넣지 않는다.
  - 기본 카탈로그는 세션이 연결된 카탈로그다(`getSessionCatalog`: 세션을 열 때 `Connection.getCatalog()`로 읽음, 카탈로그가 하나면 그것).
  - 카탈로그 바꾸기는 지원하지 않는다고 답한다. 스키마 바꾸기는 세션의 카탈로그가 있으면 지원한다. 고르기 목록은 그 카탈로그의 스키마를 보여 준다.
  - 다른 카탈로그를 기본값으로 하라는 요청(`setDefaultCatalog`)과 다른 카탈로그의 스키마(`setDefaultSchema`)는 문장을 보내지 않고 오류로 거절한다.
    같은 카탈로그면 스키마만 바꾼다. PostgreSQL에서 다른 데이터베이스로 가려면 다른 연결이어야 한다.
  - 이미 세션의 스키마인 것을 기본값으로 하라는 요청은 문장을 보내지 않는다. `SET search_path = "?"`는 스키마 하나로 경로 전체(`"$user", public`)를
    바꾸기 때문이다.
  - 새 세션(쿼리 창, 다시 연결)은 자기 스키마를 먼저 읽고, 원본 세션의 스키마가 그와 다를 때만(사용자가 고른 스키마) 그 스키마로 옮긴다.
  - 세션 스키마는 사용자가 고를 때(고르기 목록, "기본값으로 설정")와, 앱이 원래 하는 대로 창을 개체 자리에 둘 때(스키마 노드에서 연 창,
    스키마 비교 스크립트 창, 다시 연결 뒤 창의 자리)만 바뀐다. 이 자리 두기는 전용 모델과 같다.
- 다른 일반 공급자 드라이버(plugin.xml 기준, 코드 읽기):
  - `active-entity-type`이 schema이고 문장이 있는 것: HSQLDB(`SET SCHEMA ?`, 카탈로그 PUBLIC 하나: 고치기 전에는 목록에 카탈로그 PUBLIC이 나오고
    고르면 `SET SCHEMA PUBLIC`), Vertica(`SET search_path = ?,...`). 이번 변경이 함께 적용된다. 서버가 없어 실행하지 못했다. H2는 카탈로그를
    생략하므로 기본 카탈로그와 바꾸기 지원 여부는 전과 같고, 새 세션이 자기 스키마를 먼저 읽는 것만 같이 적용된다.
  - 종류를 정하지 않고 스키마 문장을 쓰는 것(MaxDB `SET CURRENT_SCHEMA`, Derby `SET CURRENT SCHEMA`, Db2 LUW (Old)·Db2 for i·z/OS `SET SCHEMA`,
    HANA `SET SCHEMA`, Mimer는 자체 실행 문맥): 이 변경 대상이 아니다. 드라이버가 카탈로그를 돌려줄 때만 같은 문제가 생길 수 있다.
  - 카탈로그 문장(Informix·GBase 8s `DATABASE`, Teradata `DATABASE`, jTDS·Sybase `use`, Hive·Impala·Databend `USE`, DolphinDB `set catalog`):
    문장이 받는 종류와 목록의 종류가 같다. 일반 SQL Server(Old) 연결에서 데이터베이스 고르기가 `use [tempdb]`로 바뀌는 것을 확인했다.
- 확인(PostgreSQL 17, 고친 빌드, 새 작업 공간): 새 창의 목록은 연결한 데이터베이스의 스키마이고 문장 없이 `public`에 있다. 스키마 비교 스크립트
  창은 `SET search_path = "chr_638t"`(대상 스키마)이고 스크립트가 실행되었다. 목록에서 고른 스키마로 이름만 쓴 테이블을 읽었다. 스키마 노드에서
  연 창은 그 스키마, 다른 데이터베이스 노드에서 연 창은 문장 없이 `public`(로그에 거절 한 줄). 데이터베이스에 "기본값으로 설정"은 메뉴에 없고,
  직접 부르면 오류 대화상자이며 문장을 보내지 않는다. 연결 새로 고침, 무효화 후 다시 연결, 연결 끊고 다시 연결 뒤에도 창마다 고른 스키마가 남았다.
  서버 문장 로그의 `SET search_path`에는 스키마 이름만 있었다.
- 남은 것: 다른 데이터베이스 노드에서 연 쿼리 창은 연결한 데이터베이스에서 열린다(일반 모델은 데이터베이스마다 연결을 열지 않음, 전용 모델을 쓰면 된다).

## SQL Server 계획 노드의 종류 (2026-12-21, 결함 640)

결함 636에서 찾은 것(`chromite/defect-640-mssql-plan-node-kinds`). 노드 종류(`DBCPlanNodeKind`)가 쓰이는 곳은 "Altibase 계열 계획 노드의
종류"와 같다. SQL Server 계획기는 계획 파일 저장(`DBCQueryPlannerSerializable`)을 주지 않아(원문 저장은 showplan XML) 저장한 파일에 `kind`가
남지 않으므로, 보이는 곳은 계획 표의 행 바탕색(테이블 전체 읽기는 오류 색, 인덱스 읽기는 경고 색)이다.

- 근본 원인: `SQLServerPlanNode.getNodeKind`가 PhysicalOp를 소문자로 바꿔 낱말이 들었는지(`contains("join")`, `"sort"`, `"aggregate"`,
  `"insert"`, `"update"`, `"delete"`)와 끝말(`endsWith("index scan")`)로 종류를 정했고, 문장 노드는 모두 SELECT였다.
  - Index Seek·Clustered Index Seek가 DEFAULT라 인덱스 읽기 색이 칠해지지 않았다(인덱스 읽기는 Scan만 INDEX_SCAN).
  - Hash Match의 Union과 Flow Distinct가 AGGREGATE(Hash Match에서 조인이 아니면 모두 집계), Merge Join의 Union이 JOIN, Sort의 Distinct Sort가
    SORT였다.
  - 트리거 계획의 Inserted Scan·Deleted Scan이 MODIFY("insert"·"delete"가 들어서), Table Merge·Clustered Index Merge가 DEFAULT("merge" 규칙이
    없음)였다. Concatenation, Table Spool·Index Spool, Table-valued function, Bitmap도 DEFAULT였다.
  - INSERT·UPDATE·DELETE·MERGE·SELECT INTO 문장 노드가 SELECT였다.
- 고친 것(ext.mssql `SQLServerPlanNode`): 서버가 쓴 PhysicalOp 값 전체로 종류를 정하고, 한 물리 연산이 다른 일을 하는 곳만 LogicalOp 값
  전체로 나눈다. 문장 노드는 StatementType 값 전체로 정한다. 근거는 Microsoft의 "Showplan Logical and Physical Operators Reference"와 SQL Server
  2022 showplan 스키마(`showplanxml.xsd`의 `PhysicalOpType`·`LogicalOpType`)이고, Oracle·PostgreSQL·Altibase의 같은 연산과 맞췄다.
  - 문장: SELECT는 SELECT, INSERT·UPDATE·DELETE·MERGE·SELECT INTO(테이블을 만들고 행을 쓴다)는 MODIFY, 나머지(COND, ASSIGN, DECLARE 들)는
    DEFAULT.
  - TABLE_SCAN: Table Scan, Clustered Index Scan(클러스터형 인덱스가 테이블이다. 클러스터형 columnstore 읽기도 SQL Server 2022는 이 이름으로
    쓴다), Remote Scan. Columnstore Index Scan은 LogicalOp가 Clustered Index Scan이면 TABLE_SCAN, 아니면 INDEX_SCAN.
  - INDEX_SCAN: Index Scan, Index Seek, Clustered Index Seek, Remote Index Scan, Remote Index Seek, Vector Index Seek.
  - JOIN: Nested Loops, Adaptive Join, Merge Join(LogicalOp가 Union·Concatenation이면 UNION), Hash Match의 조인(Inner·Left Outer·Right Outer·
    Full Outer·Left Semi·Right Semi·Left Anti Semi·Right Anti Semi·Cross Join).
  - Hash Match의 나머지: Aggregate·Partial Aggregate는 AGGREGATE, Distinct·Flow Distinct는 SET, Union은 UNION, 그 밖은 HASH.
  - SORT: Sort(Distinct Sort는 SET, Oracle의 SORT UNIQUE와 같다). AGGREGATE: Stream Aggregate, Window Aggregate(문서가 Aggregate 논리 연산의
    구현으로 적는다).
  - FILTER: Filter, Bitmap(조인 상대 입력의 행을 미리 거른다, Oracle의 JOIN FILTER와 같다). UNION: Concatenation, Union, Union All.
  - MATERIALIZE: Table Spool, Index Spool, Row Count Spool(입력 행이나 그 수를 작업 테이블에 담아 다시 읽는다). FUNCTION: Table-valued function.
  - MODIFY: Insert, Update, Delete, Table Insert·Update·Delete·Merge, Clustered Index Insert·Update·Delete·Merge, Clustered Update, Index
    Insert·Update·Delete, Online Index Insert, Columnstore Index Insert·Update·Delete·Merge, Remote Insert·Update·Delete, Put(외부 테이블에 씀).
  - DEFAULT: 나머지(Key Lookup·RID Lookup은 인덱스가 찾은 행 하나씩을 읽으므로 Oracle의 TABLE ACCESS BY INDEX ROWID·Altibase의 RID SCAN과
    같다. Inserted Scan·Deleted Scan, Window Spool(Oracle의 WINDOW BUFFER와 같다), Compute Scalar, Constant Scan, Top, Assert, Segment,
    Sequence Project, Sequence, Parallelism, Split, Collapse, Merge Interval 들).
- Sybase(SAP ASE): 계획기가 없다. 전용 SQL Server 계획기는 견본 URL이 `:sqlserver`인 드라이버에만 붙고(`SQLServerQueryPlanner.isSupported`),
  Sybase jTDS·jConnect 드라이버와 일반 공급자의 Sybase 항목은 일반 메타 모델이라 계획기를 주지 않는다(`GenericMetaModel.getQueryPlanner`가 null).
- 확인(빌드한 앱, 같은 프로세스 안의 시험 코드로 계획 표와 노드를 읽음): SQL Server 2022(호환성 수준 160)의 시험 데이터베이스에서 힙, 클러스터형
  테이블, 클러스터형·비클러스터형 columnstore, 트리거, 다중 문 표 함수로 예상 계획(Ctrl+L)과 실제 계획 토글의 계획을 만들어 노드마다
  PhysicalOp, LogicalOp, 종류를 고치기 전과 뒤에 찍었다. 나온 연산: Table Scan, Clustered Index Scan·Seek, Index Scan·Seek, Key Lookup, RID
  Lookup, Nested Loops, Hash Match(조인 네 가지, Aggregate, Partial Aggregate, Union, Flow Distinct), Merge Join(Inner Join, Right Outer Join, Union),
  Adaptive Join, Sort(Sort, Distinct Sort, TopN Sort), Stream Aggregate, Window Aggregate, Filter, Bitmap, Concatenation, Compute Scalar, Top,
  Constant Scan, Index Spool·Table Spool(Lazy Spool), Window Spool, Assert, Segment, Sequence Project, Sequence, Parallelism, Table-valued
  function, Split, Collapse, Inserted Scan·Deleted Scan, Table·Clustered Index의 Insert·Update·Delete·Merge와 INSERT·UPDATE·DELETE·MERGE·
  SELECT INTO 문장. 나무 모양과 다른 열은 같고 종류만 위 목록대로 바뀌었으며, 고친 뒤 Index Seek·Clustered Index Seek 행이 경고 색으로
  칠해진다. 실제 계획도 예상 계획과 종류가 같다.
- 서버에서 보지 못한 것: Columnstore Index Scan·Columnstore Index Insert 같은 Columnstore 이름(SQL Server 2022는 columnstore 읽기와 쓰기를
  Clustered Index·Index 이름과 Storage 속성으로 쓴다), Remote 연산(연결된 서버), Row Count Spool, Online Index Insert, Clustered Update, Put,
  Vector Index Seek(SQL Server 2025), Hash Match의 Distinct·Full Outer Join·Cross Join, Merge Join의 Concatenation은 문서와 스키마의 이름으로만
  정했다.

## PostgreSQL TEXT 계획의 노드 이름 (2026-12-21, 결함 639)

결함 636에서 찾은 것(`chromite/defect-639-pg-text-plan-node-names`). TEXT 형식 계획은 XML 계획이 없는 서버(`supportsExplainPlanXML`이 거짓:
CockroachDB, Materialize, CrateDB, RisingWave, Yellowbrick, Greenplum 12 전, PostgreSQL 9.0 전)에서 `PostgreExecutionPlan`이 `EXPLAIN [VERBOSE]`의
줄을 읽어 만든다. 노드 한 줄은 `PostgrePlanNodeText`가 읽는다.

- 근본 원인: `PostgrePlanNodeText`가 노드 줄을 빈칸으로 나눠 첫 낱말을 떼고, 나머지에서 `on`과 그 뒤 한 낱말을 뺀 것을 노드 형식으로 두었다.
  "Seq Scan on t"는 "Scan", "Nested Loop"은 "Loop", "Hash Join"은 "Join", "Merge Left Join"은 "Left Join", "Index Scan using i on t a"는
  "Scan using i a", "Bitmap Index Scan on i"는 "Index Scan"이 되었다. `on` 뒤 이름은 첫 낱말이 Seq·Insert·Update·Delete·Foreign일 때만
  테이블, Index일 때 인덱스 이름이 되어 Index Scan의 테이블이 인덱스 이름 칸에 들어갔다. 비용 괄호의 `rows`는 계획 행 수와 실제 행 수에 함께
  들어갔고(`width`·`time`·`loops`는 그 낱말을 이름으로), 따옴표 안 빈칸(`"*SELECT* 2"`, `"chr Q"`)에서 이름이 끊겼다. 결함 636 뒤로 종류는 형식
  이름 전체로 정하므로 Sort·Hash·Limit 같은 한 낱말 노드 말고는 종류가 나오지 않아 행 바탕색이 없었다.
  - 같은 원인의 다른 경로: 저장한 TEXT 계획 파일의 `type`과 `kind`가 이 이름이라("Scan", "Node") 다시 읽은 계획도 같았다. 이미 저장된
    파일에는 노드 줄이 없어 고치지 못한다(파일의 `type`이 그대로 보인다).
- 고친 것(ext.postgresql `PostgrePlanNodeText`, `PostgrePlanNodeBase`의 속성 이름 넷을 패키지에 엶): 노드 줄 전체를 PostgreSQL 17 `explain.c`
  (`ExplainNode`, `ExplainIndexScanDetails`, `ExplainTargetRel`)의 형식대로 읽어 XML 계획과 같은 형식과 속성으로 둔다. 그래서 결함 636의 종류
  표(`PostgrePlanNodeBase.getNodeKind`, 바꾸지 않음)가 같은 질의의 TEXT와 XML 계획에 같은 종류를 준다.
  - 형식: TEXT 이름이 XML의 "Node Type"과 다른 것은 이름 전체로 표에서 찾는다. 조인은 Nested Loop·Hash Join·Merge Join과 Join-Type(말이 없으면
    Inner, Left, Full, Right, Semi, Anti, Right Anti; "Hash Left Join"은 Hash Join·Left), 집계는 Aggregate와 Strategy(Aggregate=Plain,
    GroupAggregate=Sorted, HashAggregate=Hashed, MixedAggregate=Mixed)·Partial-Mode(앞말 Partial·Finalize, 없으면 Simple), 집합 연산은 SetOp과
    Strategy(SetOp=Sorted, HashSetOp=Hashed)·Command(Intersect, Intersect All, Except, Except All), Insert·Update·Delete·Merge는 ModifyTable과
    Operation, Foreign Scan·Foreign Insert·Foreign Update·Foreign Delete는 Foreign Scan과 Operation(Select, Insert …). 표에 없는 이름은 그대로
    형식이다(Seq Scan, Index Only Scan, Bitmap Heap Scan, Gather Merge …).
  - 앞말 "Parallel "·"Async "는 Parallel-Aware·Async-Capable(true), "Custom Scan (이름)"은 Custom Scan과 Custom-Plan-Provider, 인덱스 읽기의
    "Backward"는 Scan-Direction(말이 없으면 Forward).
  - `using 인덱스`는 Index-Name. `on [스키마.]대상 [별칭]`은 노드에 따라 Relation-Name(테이블 읽기, Foreign·Custom Scan, ModifyTable),
    Function-Name, Table-Function-Name, CTE-Name(CTE Scan, WorkTable Scan), Tuplestore-Name과 Schema(EXPLAIN VERBOSE), Alias(PostgreSQL은 대상
    이름과 같으면 별칭을 쓰지 않으므로 그 이름)다. Subquery Scan·Values Scan은 Alias만, Bitmap Index Scan은 Index-Name만. 따옴표 이름은 푼다.
    모르는 노드의 대상은 전처럼 "Object name".
  - 괄호: `cost=a..b rows width`는 Startup-Cost·Total-Cost·Plan-Rows·Plan-Width, `actual time=a..b rows loops`(TIMING OFF면 time 없음)는
    Actual-Startup-Time·Actual-Total-Time·Actual-Rows·Actual-Loops, `never executed`는 XML처럼 Actual-Rows·Actual-Loops 0. 읽지 못한 괄호(예:
    Greenplum의 `(slice1; segments: 3)`)는 Info.
  - TEXT 형식에 없어 넣지 못하는 것: Parent-Relationship, Subplan-Name(그 줄은 전처럼 앞 노드의 속성), XML이 늘 쓰는 Parallel-Aware·
    Async-Capable false.
- 확인(빌드한 앱, 같은 프로세스 안의 시험 코드): PostgreSQL 17의 시험 데이터베이스에서 질의마다 XML 계획(연결의 계획기, Ctrl+L이 부르는 것)과
  TEXT 계획(`PostgreExecutionPlan`을 XML 없는 서버처럼 만들어 같은 세션에서 `EXPLAIN`, VERBOSE 한 묶음 포함)을 한 계획 창에 나란히 넣고 두 나무를
  노드마다 형식, 종류, 대상, 위 속성, 비용·행 수·폭으로 견주었다. 고치기 전에는 비교한 노드 169개가 모두 달랐고, 고친 뒤 모두 같다. 견준 노드:
  Seq·Index·Index Only(Backward, Parallel 포함)·Bitmap Heap·Bitmap Index·Tid·Tid Range·Sample·Foreign·Function·Table Function(JSON_TABLE)·
  Values·Subquery·CTE·WorkTable Scan, Nested Loop(Inner·Left·Anti Join), Hash Join(Inner·Left·Right·Semi·Anti·Full), Merge Join(Left·Full·
  Anti), Aggregate(Plain·Sorted·Hashed·Mixed, Partial·Finalize), SetOp(Sorted·Hashed, Intersect·Except·Except All), Insert·Update·Delete·Merge
  on, Gather, Gather Merge, Parallel Seq Scan·Hash Join·Hash, Recursive Union, ProjectSet, WindowAgg, LockRows, Unique, Append, Materialize, Limit,
  Sort, Result, 스키마 붙은 이름과 따옴표 이름(빈칸 든 테이블, `"*SELECT* 2"`). 계획 창에서 TEXT 행이 XML 행과 같은 이름과 바탕색이다. 저장한
  TEXT 계획 파일의 `type`·`kind`가 XML의 것과 같고 다시 읽은 계획도 같다(병렬 노드는 "Parallel Seq Scan"). `EXPLAIN (ANALYZE)`의 TEXT 줄(시간
  있음·TIMING OFF·COSTS OFF·never executed)을 같은 읽기에 넣어 실제 값이 행 수·시간 열에 나옴을 보았다.
- 서버에서 보지 못한 것: Custom Scan, Async, Foreign Insert·Update·Delete, Hash Right Anti Join, Nested Loop Semi Join, Named Tuplestore Scan, XML이 없는 서버
  자체(CockroachDB 같은 서버의 EXPLAIN이 이 줄 형식인지는 보지 못했다; 모르는 줄은 줄 전체가 형식이 된다). 이 이름들은 `explain.c`로만 정했다.

## 일반 PostgreSQL 모델의 뷰 DDL (2026-12-21, 결함 641)

결함 638에서 찾은 것(`chromite/defect-641-generic-pg-view-ddl`). 시험 환경: 일반 PostgreSQL 항목(PostgreSQL (Old), PgJDBC 42.7.14,
PostgreSQL 17), 원본 스키마와 대상 스키마의 뷰(원본에만 있음, 정의가 다름, 같음, 열 이름을 준 뷰)와 구체화된 뷰(원본에만 있음, `WITH NO DATA`,
정의가 다름, 설명만 다름).

- 고치기 전에 본 것(앱): 뷰의 DDL 탭, Generate SQL ▸ DDL, Modify가 모두 `SELECT …`(질의만)였다. Modify 창을 실행하면 SELECT만 돌고 뷰는 그대로다.
  구체화된 뷰는 정의가 없어 DDL 탭이 "Can't generate DDL: table editor not found"였다. 스키마 비교의 동기화 글은 정의가 다른 대상 뷰를
  `DROP VIEW`로 지운 뒤 만들지 않고 SELECT를 실행했다. 실행한 뒤 대상에는 원본에만 있던 뷰가 생기지 않았고 정의가 다른 뷰는 사라졌다.
  원본에만 있는 구체화된 뷰는 "the source has no definition to copy"였다.
- 근본 원인(ext.postgresql `PostgreMetaModel.getViewDDL`): 서버가 둔 질의(`pg_views.definition`)만 돌려주었다. 그 글은 `GenericView`의 정의
  글이 되고, 부르는 곳은 모두 그 글을 실행할 수 있는 문장으로 쓴다. DDL 탭과 Generate SQL·Script as CREATE(`SQLGeneratorDDL`, 테이블 목록
  DDL `DBStructUtils.getTableDDL`), 스키마 비교의 비교와 동기화 글(`SchemaComparer.readDefinition`), Modify(`SourceScripts.generateAlter` →
  `GenericViewManager`가 정의 글을 그대로 실행 동작으로 씀), Agent가 읽는 DDL(`AIUtils`)이다. 다른 일반 메타 모델(H2, SQLite, HSQLDB, DuckDB,
  SQL Server 등)과 전용 PostgreSQL 모델(`PostgreUtils.getViewDDL`)은 CREATE 문을 돌려준다. 구체화된 뷰는 `pg_views`에 없어 정의가 null이었다.
- 고친 것:
  - `PostgreMetaModel.getViewDDL`: 전용 모델과 같은 모양의 CREATE 문을 만든다. 뷰는 `CREATE OR REPLACE VIEW <이름>\nAS <질의>;`, 구체화된 뷰
    (드라이버의 테이블 형식 `MATERIALIZED VIEW`)는 `pg_matviews`에서 읽어 `CREATE MATERIALIZED VIEW <이름>\nAS <질의>\nWITH [NO] DATA;`다
    (서버에 구체화된 뷰의 OR REPLACE가 없고, 마지막 절이 행을 가졌는지를 지킨다). 이름은 전용 모델처럼 `DBUtils.getEntityScriptName`
    (Generate SQL의 "완전한 이름" 선택을 따름)이다. 정의가 이미 CREATE 문이면(Redshift의 스키마 바인딩 없는 뷰) 그대로 둔다. 열 이름은 서버의
    질의가 별칭으로 지닌다(`CREATE VIEW v(k, label) AS SELECT id, name` → `SELECT id AS k, name AS label`). 일반 모델의 DDL은 설명(COMMENT ON)을
    쓰지 않으므로 열 설명도 넣지 않았다. 구체화된 뷰의 인덱스 문장은 그 뒤에 붙는다(아래 "일반 모델 구체화된 뷰의 Modify").
  - `GenericViewManager.getViewType`(ext.generic): 테이블 형식이 `MATERIALIZED VIEW`인 뷰의 DROP과 COMMENT ON이 `MATERIALIZED VIEW`를 쓴다.
    정의가 생기자 스키마 비교가 다른 구체화된 뷰를 지우고 다시 만드는 글을 쓰는데, `DROP VIEW`는 PostgreSQL이 받지 않기 때문이다. 이 형식을
    알리는 다른 일반 드라이버에도 같이 적용된다(Altibase는 자기 관리자가 이미 `DROP MATERIALIZED VIEW`를 쓴다).
- 확인(고친 빌드, 새 작업 공간의 앱): DDL 탭과 Generate SQL ▸ DDL이 위 CREATE 문이다(뷰, 열 이름을 준 뷰, 구체화된 뷰 `WITH DATA`·`WITH NO DATA`).
  Modify 창은 `CREATE OR REPLACE VIEW`이고 실행되었다. 스키마 비교는 "7 differences, 2 identical objects"(같은 뷰는 같다고 나옴)이고 동기화 글이
  `DROP MATERIALIZED VIEW …mv_diff`, `DROP VIEW …v_diff`, 대상 스키마 이름의 CREATE 문 여섯이다. 실행하니 오류 없이 끝났고 대상의 뷰·구체화된
  뷰의 정의와 `ispopulated`가 원본과 같아졌다(psql로 카탈로그 확인). 연결을 새로 고친 뒤 다시 비교하면 남은 다름은 구체화된 뷰의 설명 하나다
  (일반 모델은 뷰 설명을 바꾸지 못한다는 주석, 전과 같음). 앱 기록에 오류가 없다. 전용 PostgreSQL 연결의 같은 뷰 DDL과 모양이 같다
  (전용 모델은 구체화된 뷰에 `TABLESPACE`를 더 쓴다).
- 구체화된 뷰의 Modify는 지우고 다시 만든다: 아래 "일반 모델 구체화된 뷰의 Modify"(결함 643).

## 일반 모델 구체화된 뷰의 Modify (2026-12-21, 결함 643)

결함 641에서 찾은 것(`chromite/defect-643-generic-matview-modify`). 시험 환경: PostgreSQL 17, 일반 PostgreSQL 항목(PostgreSQL (Old), PgJDBC)과
전용 PostgreSQL 연결. 스크래치 스키마에 인덱스 둘(고유 인덱스, 식과 조건이 있는 인덱스)과 설명이 있는 구체화된 뷰(`WITH DATA`), 내림차순 인덱스와
설명이 있는 `WITH NO DATA` 구체화된 뷰, 인덱스와 설명이 없는 구체화된 뷰, 뷰를 두었다.

- 고치기 전에 본 것(앱): Modify 글이 `CREATE MATERIALIZED VIEW …`뿐이라 질의를 바꿔 실행하면 `42P07 relation "mv_data" already exists`로
  실패했다(`WITH DATA`·`WITH NO DATA` 모두). 뷰의 Modify는 `CREATE OR REPLACE VIEW`로 맞았다.
- 근본 원인(ext.generic `GenericViewManager.addObjectModifyActions`): 정의를 바꾸면 늘 정의 글 하나만 실행 동작으로 썼다. 뷰는 `CREATE OR REPLACE`가
  되지만 구체화된 뷰는 서버에 OR REPLACE가 없어 지우고 다시 만들어야 한다. 전용 모델(`PostgreMViewManager`)은 `DROP MATERIALIZED VIEW` 뒤에
  정의 글을 쓰고, 그 글(`PostgreMaterializedView.readExtraDefinition`)이 `-- View indexes:` 아래 인덱스 문장(`pg_get_indexdef`)을 지녀 인덱스를
  다시 만든다. 일반 모델의 정의 글에는 인덱스가 없어, 지우기만 더하면 인덱스를 말없이 잃는다.
- 같은 원인, 다른 곳: 전용 모델의 Modify도 지운 뒤 설명을 다시 쓰지 않아 구체화된 뷰의 설명을 말없이 잃었다(설명을 바꿀 때만 `COMMENT ON`을 썼다).
- 고른 방법: 전용 모델처럼 다시 만든다(경고 주석이 아님). 인덱스는 정의 글이, 설명은 관리자가 다시 쓴다. 글은 Modify 창에 그대로 보이고,
  `DROP`은 실행할 때 기존 "Confirm Dangerous Statements" 창이 묻는다. 트랜잭션은 건드리지 않는다(글은 쿼리 창이 다른 글처럼 실행한다).
- 고친 것:
  - `GenericMetaModel.isViewRecreatedOnChange`(ext.generic, 기본 false): 정의를 바꿀 때 뷰를 지우고 DDL을 다시 실행하는지 메타 모델이 알린다.
    그 DDL이 지우면 함께 사라지는 인덱스도 다시 만드는 모델만 true다.
  - `GenericViewManager.addObjectModifyActions`: 훅이 true면 지우기(관리자의 `addObjectDeleteActions`, `DROP MATERIALIZED VIEW`), 정의 글, 설명이
    있으면 `COMMENT ON MATERIALIZED VIEW`(설명을 바꾸는 중이면 `addObjectExtraActions`가 새 설명을 쓴다). 아니면 전처럼 정의 글만이다
    (뷰는 `CREATE OR REPLACE VIEW` 그대로).
  - `PostgreMetaModel`(ext.postgresql): 구체화된 뷰의 DDL 끝에 전용 모델과 같은 모양으로 `-- View indexes:`와 `pg_indexes.indexdef` 문장(인덱스
    이름 순)을 붙이고, 구체화된 뷰에 훅이 true다. 그 글을 쓰는 DDL 탭, Generate SQL ▸ DDL, Agent가 읽는 DDL, 스키마 비교도 인덱스를 지닌다
    (전용 모델과 같다). 스키마 비교는 일반 연결에서도 구체화된 뷰의 인덱스 차이를 정의 차이로 보고, 동기화 글이 원본의 인덱스를 대상 이름으로 만든다.
  - `PostgreMViewManager`(전용 모델): 지우고 다시 만든 뒤 설명이 있으면 `COMMENT ON MATERIALIZED VIEW`를 쓴다. 설명 문장은
    `PostgreViewManager.addCommentAction` 한곳에서 만든다.
- 다른 일반 드라이버: 코드에서 테이블 형식 `MATERIALIZED VIEW`를 내는 일반 메타 모델은 `PostgreMetaModel`(일반 PostgreSQL, EDB, Redshift 드라이버)과
  `AltibaseMetaModel`이다. Altibase 계열의 관리자 `AltibaseMaterializedViewManager`는 `GenericViewManager`의 Modify를 물려받지만, 그 정의 글
  (`DBMS_METADATA`)이 인덱스를 지니는지 확인할 서버가 없어(시험 VM에 Altibase 컨테이너가 없음) 훅을 켜지 않았다. Altibase 구체화된 뷰의 Modify는
  전과 같다. ClickHouse는 엔진 이름(`MaterializedView`)과 자기 관리자를 쓰고, StarRocks는 구체화된 뷰도 `VIEW` 형식이라 바뀌지 않는다. Redshift는
  `pg_matviews`가 없어 구체화된 뷰의 정의를 읽지 못하므로(결함 641과 같음) Modify 글이 만들어지지 않는다.
- 확인(고친 빌드, 새 작업 공간의 앱, 카탈로그는 psql로 읽음):
  - DDL 탭과 Generate SQL ▸ DDL: `CREATE MATERIALIZED VIEW … WITH [NO] DATA;` 뒤에 `-- View indexes:`와 서버의 인덱스 문장(식, 조건, 고유, 내림차순).
  - Modify 글: 뷰는 전과 같은 `CREATE OR REPLACE VIEW`. 구체화된 뷰는 `DROP MATERIALIZED VIEW`, CREATE, 인덱스 문장, 설명이 있으면 `COMMENT ON`.
    질의에 조건을 더해 실행하니(위험한 문장 확인 창에서 Execute) 오류 없이 끝났다. 카탈로그에서 새 질의, `ispopulated`(`WITH DATA` t,
    `WITH NO DATA` f 그대로), 인덱스 정의, 설명이 그대로였다. 연결을 새로 고친 뒤 다시 Modify해 조건을 빼도 같았다. 앱 기록에 오류가 없다.
  - 전용 연결: Modify 글 끝에 `COMMENT ON MATERIALIZED VIEW`가 더해지고(고치기 전에는 없음), 실행 뒤 설명과 인덱스가 남았다.
  - 스키마 비교(일반 연결): 인덱스까지 같은 구체화된 뷰는 같다고 나오고, 원본에만 고유 인덱스가 있는 구체화된 뷰는 "Definition differs"다. 동기화 글
    (`DROP MATERIALIZED VIEW`, 대상 이름의 CREATE와 인덱스)을 실행한 뒤 다시 비교하면 "No differences"다.
- 남은 것: 열 설명, 권한(GRANT), 인덱스 설명은 두 모델 모두 다시 쓰지 않는다. 일반 모델의 DDL에는 `TABLESPACE`와 저장 옵션(`WITH (…)`)이 없어,
  기본이 아닌 테이블스페이스에 둔 구체화된 뷰는 다시 만들면 기본 테이블스페이스에 생긴다. 다시 쓰는 설명은 모델이 읽어 둔 값이다.

## PostgreSQL TEXT 계획의 나무 다음 줄과 속성 이름 (2026-12-21, 결함 642)

결함 639에서 찾은 것(`chromite/defect-642-pg-text-plan-lines`). TEXT 형식 계획을 읽는 곳은 "PostgreSQL TEXT 계획의 노드 이름"과 같다
(`PostgreExecutionPlan.parsePlanText`가 줄로 나무를 만들고 `PostgrePlanNodeText`가 노드 줄과 속성 줄을 읽는다).

- 근본 원인 1(나무 다음 줄): `parsePlanText`가 왼쪽 끝에서 시작하는 줄을 이전 줄의 들여쓰기에 따라 새 뿌리로 읽거나 버렸다. explain.c는
  뿌리 노드만 왼쪽 끝에 쓰고 나무의 다른 줄은 모두 들여 쓴 뒤, 나무 다음에 계획 전체의 줄(Settings, Query Identifier, "Planning:"과 그 아래
  Buffers·Memory, Planning Time, Trigger, "JIT:"과 그 아래 Functions·Options·Timing, Serialization, Execution Time)을 왼쪽 끝에서 쓴다. 그래서
  나무 다음 첫 줄은 버려지고 그다음 왼쪽 끝 줄이 새 뿌리가 되어 계획 전체를 바꿨다. EXPLAIN ANALYZE에서는 계획이 "Execution Time: … ms"
  한 줄이 되었다. 앱의 TEXT 경로(`EXPLAIN [VERBOSE]`, ANALYZE 없음)에서는 비용이 `jit_above_cost`를 넘으면 "JIT:" 묶음의 Functions·Options가
  마지막 노드의 속성이 되었고, VERBOSE에 질의 식별자(`compute_query_id`)가 함께 나오면 계획이 "JIT:" 한 줄이 되었다. 규칙이 한 문장을 여러
  계획으로 바꾸면(빈 줄로 나뉜다) 다음 계획의 노드가 첫 계획 뿌리의 자식으로 붙었다.
- 근본 원인 2(속성 이름): `PostgrePlanNodeText.addProp`가 속성 줄의 이름을 TEXT 형식 그대로("Index Cond", "Hash Cond", "Merge Cond",
  "Join Filter", "Recheck Cond", "TID Cond", "One-Time Filter") 두었는데, 계획 표의 Condition 열(`PostgrePlanNodeBase.getNodeCondition`)과
  계획 그림(`PlanDiagramBuilder`의 인덱스 찾기 표시)은 XML 이름("Index-Cond", "Hash-Cond")으로 찾는다. 그래서 TEXT 계획의 Condition 열에는
  Filter만 나왔다(Index Scan의 인덱스 조건 대신 Filter, Hash Join의 조건은 빈칸).
- 고친 것(ext.postgresql `PostgreExecutionPlan`, `PostgrePlanNodeText`):
  - 뿌리 다음 왼쪽 끝 줄에서 나무 읽기를 끝낸다. 그 뒤 줄(계획 전체의 줄과 규칙이 만든 다음 계획)은 노드로 읽지 않는다. XML 계획을 읽을
    때도 첫 `Query`의 `Plan` 요소만 노드가 되고 Planning-Time, Triggers, JIT, Execution-Time, Settings 같은 Query 단계 요소는 버린다. 두 형식
    모두 그 줄들은 계획 원문(Raw 보기, `getPlanSourceData`)에 그대로 남는다. 나무 안의 줄을 읽는 방법은 바꾸지 않았다.
  - 속성 줄의 이름을 explain.c `ExplainXMLTag`가 XML 요소 이름을 만드는 규칙대로 바꾼다: 영문자, 숫자, `-`, `_`, `.` 말고는 모두 `-`
    ("Index Cond"는 Index-Cond, "Rows Removed by Filter"는 Rows-Removed-by-Filter, "I/O Timings"는 I-O-Timings). explain.c는 한 속성을 두
    형식에서 같은 이름으로 쓰므로 `PostgrePlanNodeBase`가 이름으로 읽는 속성(Index-Cond, Hash-Cond, Filter; 나머지는 노드 줄에서 나온다)이
    XML 계획과 같은 값이 된다. 이름 없는 줄은 전처럼 "Info n"이다.
- 바꾸지 않은 것: TEXT 형식이 여러 값을 한 줄에 쓰는 줄은 그 줄의 첫 이름 아래 나머지가 값으로 남는다("Sort Method: quicksort  Memory:
  25kB", "Buckets: 1024  Batches: 1  Memory Usage: 26kB", "Heap Blocks: exact=167", "Buffers: shared hit=440"; XML은 Sort-Method·
  Sort-Space-Used, Hash-Buckets·Hash-Batches, Exact-Heap-Blocks, Shared-Hit-Blocks처럼 나눠 쓴다). 모두 EXPLAIN ANALYZE나 BUFFERS에서만 나와
  앱의 TEXT 경로에는 없고, 계획 표의 열은 읽지 않는다. 이 결함 전에 저장한 TEXT 계획 파일은 속성 이름이 빈칸 든 그대로라 불러와도 Condition
  열에 Filter만 나온다.
- 확인(빌드한 앱, 같은 프로세스 안의 시험 코드, 결함 639와 같은 방법): PostgreSQL 17의 시험 데이터베이스에서 질의마다 XML 계획(연결의 계획기)과
  TEXT 계획(`PostgreExecutionPlan`을 XML 없는 서버처럼 만들어 같은 세션에서; 옵션이 없으면 앱이 보내는 `EXPLAIN [VERBOSE]` 그대로)을 한 계획
  창에 나란히 넣고 노드마다 형식, 종류, 대상, 비용·행 수, 조건 속성(Filter, Index-Cond, Hash-Cond, Merge-Cond, Join-Filter, Recheck-Cond,
  One-Time-Filter, TID-Cond), Condition 열, 뿌리 수를 견주었다. 견준 것: Index·Index Only·Bitmap·Tid·Seq Scan, Hash Join, Nested Loop(Join
  Filter), Merge Join(Merge Cond, Join Filter), Result(One-Time Filter), `jit_above_cost = 0`의 JIT 묶음(VERBOSE와 질의 식별자 포함),
  EXPLAIN ANALYZE(Planning·Execution Time), ANALYZE·BUFFERS·SETTINGS·VERBOSE·MEMORY·SERIALIZE의 모든 계획 줄, 트리거가 있는 시험 테이블
  INSERT의 EXPLAIN ANALYZE(Trigger 줄; 시험 코드가 롤백, 다른 연결에서 행 수가 그대로임을 확인), 규칙이 두 계획으로 바꾸는 INSERT. 고치기 전에는
  EXPLAIN ANALYZE의 TEXT 계획이 모두 "Execution Time" 한 줄이었고, JIT VERBOSE 계획은 "JIT:" 한 줄, 다른 계획은 Condition 열이 비거나 Filter였다.
  고친 뒤 뿌리 수와 노드 나무가 XML과 같고 Condition 열이 모두 같다. 남은 차이는 TEXT 형식이 0일 때 쓰지 않는 Rows-Removed-by-Index-Recheck와
  위의 여러 값 한 줄뿐이다. 저장한 TEXT 계획 파일의 속성 이름도 XML 이름이다.
- 서버에서 보지 못한 것: XML 계획이 없는 서버 자체. CockroachDB, Materialize, CrateDB, RisingWave, Yellowbrick의 EXPLAIN은 PostgreSQL의 줄
  형식이 아니어서 이 읽기가 고치기 전에도 뒤에도 그 계획을 노드로 읽지 못한다(코드로 본 것: 고치기 전에는 왼쪽 끝 마지막 줄 근처, 고친 뒤에는
  첫 줄이 뿌리). Greenplum 12 전과 PostgreSQL 9.0 전의 끝 줄("Total runtime", "Optimizer: …", "Slice statistics:")도 왼쪽 끝에서 시작하므로 같은
  규칙으로 노드가 되지 않는다(서버에서 보지 못함).

## PostgreSQL 계획이 없는 EXPLAIN 결과 (2026-12-21, 결함 644)

결함 642에서 코드로 찾은 것(`chromite/defect-644-pg-empty-text-plan`). `PostgreExecutionPlan.explain`이 EXPLAIN 결과를 읽는다(XML 계획, XML 계획이
없는 서버는 TEXT 계획; "PostgreSQL TEXT 계획의 노드 이름").

- 서버가 계획 대신 주는 것(PostgreSQL 17에서 본 것): 규칙이 문장을 없애면(`DO INSTEAD NOTHING`) TEXT는 "Query rewrites to nothing" 한 줄, XML은
  Query 요소가 없는 `<explain>`이다. 규칙이 NOTIFY로 바꾸면 TEXT는 "NOTIFY", XML은 `<Notify />`뿐이다. 그런 문장을 `PREPARE`한 뒤
  `EXECUTE`를 설명하면 TEXT는 행이 하나도 없고 XML은 빈 `<explain>`이다. 이미 있는 테이블의 `CREATE TABLE IF NOT EXISTS … AS`는 알림
  `relation "…" already exists, skipping`과 함께 TEXT는 행이 없고 XML은 `<CREATE-TABLE-AS />`뿐이다. `ON DELETE DO ALSO NOTIFY` 규칙이 있는
  테이블의 DELETE는 TEXT에서 "NOTIFY", 빈 줄, DELETE 계획 순서이고 XML에서 `<Notify />` 다음 Query다.
- 근본 원인: 두 읽기 모두 결과에 계획 나무가 있다고 보았다.
  - TEXT: `parsePlanText`가 왼쪽 끝 줄을 만나지 못하면 뿌리 `null` 하나를 담은 목록을 만들었다. 계획 보기는 그 계획을 넣다가 NPE(EDT,
    `ExecutionPlanView.collectClasses`)로 멈춰 아무것도 보이지 않았고 오류는 디버그 로그에만 남았다. 계획 파일 저장도 NPE
    (`AbstractExecutionPlanSerializer.serializeNode`)였고, AI 도구의 실행 계획(`PlanTools`)도 같은 null 노드를 읽는다(코드로 본 것). 첫 줄이
    들여 쓴 노드 줄이면 `parsePlanText` 안에서 NPE라 계획 보기에 그 NPE 글이 보였다. 계획이 아닌 왼쪽 끝 줄("Query rewrites to nothing",
    "NOTIFY")은 뿌리 노드가 되었고, NOTIFY 다음 DELETE 계획은 나무 다음 줄이라 읽지 않아 XML 계획과 달랐다.
  - XML: Query 요소가 없으면 노드 없는 계획이 되어 계획 보기에 문장 줄만 말 없이 보였다. 결과 행이 없으면 노드 목록이 `null`이라 계획 보기가
    NPE였다(서버에서 보지 못함, 가짜 세션으로 봄).
- 고친 것(ext.postgresql `PostgreExecutionPlan`):
  - 노드가 하나도 없는 결과는 결함 632(Altibase 계열)와 SQL Server처럼 `DBCException`("The server returned no execution plan")으로 멈춘다.
    서버가 대신 한 말이 있으면 뒤에 붙인다: 계획이 아닌 TEXT 줄과 그 문장의 알림(`getStatementWarnings`). 예: "The server returned no
    execution plan: Query rewrites to nothing", "…: relation "chr_644_t" already exists, skipping". XML은 규칙이 없앤 문장에서 서버가 아무 말도
    하지 않으므로 앞 글만 보인다. 계획 보기는 그 문장 줄에 오류를 보이고(다른 실패한 계획과 같은 꼴), 계획이 없으니 계획 파일 저장은 나오지 않는다.
  - TEXT 나무는 왼쪽 끝 줄 가운데 explain.c가 계획 대신 쓰는 줄("Query rewrites to nothing", "NOTIFY", "Utility statements have no plan
    structure")이 아닌 첫 줄에서 시작한다. 그 줄은 XML에서 Query 요소가 아니므로 XML 읽기도 건너뛴다. 그래서 NOTIFY 다음 DELETE 계획도 XML과 같이
    읽는다. 나무 앞의 빈 줄과 들여 쓴 줄은 읽지 않는다(나무가 없으면 위 오류에 그 줄이 보인다). "Utility statements have no plan structure"는
    PostgreSQL 17에서 닿는 문장을 찾지 못해 explain.c로만 정했다.
- 확인(빌드한 앱, 같은 프로세스 안의 시험 코드, PostgreSQL 17의 시험 데이터베이스): 앱의 Ctrl+L(XML 계획)과, 같은 계획 흐름
  (`SqlPlanExplainer.explain`, 창의 세션, 계획 보기의 `addEntry`)에 XML 없는 서버처럼 TEXT 계획을 만드는 계획기를 넣어 위 문장을 설명했다.
  서버가 줄 수 없는 결과(행 없는 XML, 빈 줄만, 들여 쓴 첫 줄)는 EXPLAIN 행을 정해 주는 가짜 세션으로 같은 흐름에 넣었다. 고치기 전: TEXT의 빈
  결과는 모두 계획 보기 NPE와 계획 파일 저장 NPE, 행 없는 XML은 계획 보기 NPE, 들여 쓴 첫 줄은 "Cannot invoke … because "curNode" is null",
  Query 없는 XML은 노드 없는 계획(저장하면 빈 `root`), TEXT의 "Query rewrites to nothing"과 "NOTIFY"는 그 이름의 노드, NOTIFY 다음 DELETE는
  NOTIFY 노드 하나였다. 고친 뒤: 모두 위 오류이고, NOTIFY 다음 DELETE는 두 형식 모두 ModifyTable과 Seq Scan이다. 계획이 있는 문장(SELECT,
  DELETE, `Result` 한 노드의 XML)의 나무와 저장 파일은 고치기 전과 같다.

## 계획 파일 쓰기와 Agent 실행 계획의 null 노드 (2026-12-21, 결함 646)

결함 644·645에서 찾은 것(`chromite/defect-646-plan-model-null-nodes`). 모델에서 계획의 모든 노드를 읽는 곳은 둘이다. 계획 파일 쓰기
(`AbstractExecutionPlanSerializer`: PostgreSQL, Oracle, MySQL·MariaDB, Altibase, Exasol, OceanBase, Ocient 계획기가 물려받음)와 Agent 실행 계획 도구의
드라이버 계획기 경로(`PlanTools.genericPlan`: SQL Server, PostgreSQL, MySQL, MariaDB, Oracle 밖의 DB, [ai-agent.md](ai-agent.md) "드라이버 계획기의 예상 계획")다.

- 근본 원인: 모델은 `getNested()`가 null일 수 있다고만 하고 노드 목록(`getPlanNodes`, `getNested`) 안의 null은 막지 않는다. 두 곳 모두 목록의
  원소를 모두 노드로 읽어 null에서 NPE로 멈췄다. 노드 게터가 던지는 런타임 예외(속성 맵이 null인 PostgreSQL 노드의 `getNodeCondition` NPE 등)도
  그대로 나갔다.
  - 계획 파일 저장: 쿼리 창 계획 보기는 결함 645부터 null을 건너뛰고 그 계획을 보인다. 그런데 원본 보기의 다른 이름으로 저장 ▸ Chromite 계획(*.dbplan)은
    "The file could not be saved." 다음에 "Unexpected error (internal error)"만 보였다. 파일은 쓰지 않았다.
  - Agent `explainQuery`(드라이버 계획기): 도구 결과의 `error`에 NPE의 JVM 글만 있었다. 예: ``Cannot invoke "…DBCPlanNode.getNodeType()" because "node"
    is null``, ``Cannot invoke "java.util.Map.get(Object)" because "this.attributes" is null``. 게터의 예외는 그 글만 남았다.
- 고친 것(model, model.ai.tools):
  - 모델의 `DBCPlanUtils`(`getRootNodes`, `getChildNodes`): 노드 목록의 null을 노드가 없는 것으로 보고 건너뛴다. 두 곳이 같이 쓴다. 뿌리가 모두
    null이면 노드 없는 계획이다(파일의 `root`와 도구의 `nodes`가 빈 배열).
  - 노드를 읽다 난 런타임 예외는 그 계획의 오류다. 글은 "The execution plan has a node that can't be read"(`DBCPlanUtils.UNREADABLE_NODE`)이고,
    원인은 노드의 예외다. 계획 파일 쓰기는 `IOException`, 도구는 `DBException`으로 알린다.
    - 저장 오류 창은 "The file could not be saved." 다음에 이 글과 원인의 글을 보인다. NPE의 JVM 글은 오류 창이 감춘다(`ErrorText`).
    - 도구 결과는 이 글과 원인의 글을 ` | `로 잇는다. NPE의 JVM 글은 도구의 오류 글도 뺀다(결함 648, [ai-agent.md](ai-agent.md) "도구 결과의 JSON과 오류 글").
    - 계획 보기는 다 쓴 뒤에 파일을 쓰므로(결함 645) 반쯤 쓴 파일은 없다.
  - null 노드 종류(`getNodeKind()`)와 NaN 비용은 전과 같다. 파일에는 빈 종류와 NaN을 쓰고, 도구 결과에는 문자열 `"NaN"`을
    쓴다(결함 648, 같은 절).
- 쿼리 창 계획 보기(ui.swing `ExecutionPlanView`·`PlanDiagramBuilder`·`PlanRawView`, 결함 645)도 같은 `DBCPlanUtils`로 노드 목록을 읽는다(결함 647).
  노드 목록의 null 규칙은 이 한 곳에 있다.
- 확인(빌드한 앱, 같은 프로세스 안의 시험 코드, 사설 작업 공간·설정·데이터 폴더, AI 제공자 없음):
  - 계획 파일 저장: 결함 645의 가짜 계획을 쿼리 창 예상 계획 흐름(`SqlPlanExplainer.explain`, `planView::addEntry`)에 넣고 원본 보기의 다른 이름으로
    저장을 계획 파일로 했다.
    - 고치기 전: null 자식과 null 뿌리 모두 "Unexpected error (internal error)"였고, 설명 게터의 예외는 그 글만 나왔다.
    - 고친 뒤: null 자식은 두 자식을, null 뿌리는 빈 `root`를 저장했고, 둘 다 다시 불러와졌다. 설명 게터의 예외는 위 오류 창이다.
    - 계획 보기가 실패로 보이는 계획(형식 게터 예외, 속성 맵이 null인 PostgreSQL 노드)은 저장에 닿지 않는다. 그래서 PostgreSQL 계획기의 직렬화를
      바로 불렀다. 고치기 전에는 노드의 예외만, 고친 뒤에는 위 `IOException`이었다.
  - Agent `explainQuery`: 도구 실행기(`AIToolExecutor.execute`)로 SQLite 파일 연결에 보냈다. 그 데이터 소스의 계획기를 주어진 계획을 돌려주는
    계획기로 바꾸었다(SQLite에는 계획기가 없다).
    - 고치기 전: null 자식·뿌리는 NPE 글의 ERROR였다.
    - 고친 뒤: null 자식은 두 자식, null 뿌리는 빈 `nodes`의 SUCCESS다. 게터 예외와 속성 맵이 null인 PostgreSQL 노드는
      "The execution plan has a node that can't be read | …"의 ERROR다.
  - 정상 계획: PostgreSQL 17(`pg_am`·`pg_opclass` 조인)과 SQL Server 2022(`sys.types`·`sys.schemas` 조인)의 카탈로그 질의 예상 계획을 각 연결의
    계획기로 만들었다. 그 계획을 직렬화(SQL Server 노드는 PostgreSQL 계획기의 직렬화로)하고 위 도구 경로에 넣었다.
    - PostgreSQL 계획은 쿼리 창의 Ctrl+L 계획도 계획 보기에서 저장했다.
    - 도구 결과는 고치기 전과 뒤가 바이트까지 같았다. 계획 파일은 쓴 시각(`date`) 줄 말고 바이트까지 같았다.

## 다른 번들의 글 자르기와 두 반쪽 문자 (2026-12-21, 결함 658)

화면(ui.swing)과 AI 번들 밖에서 사용자·DB 글을 글자 수로 자르는 곳도 model `GeneralUtils.characterEnd`·`GeneralUtils.truncateText`로 자른다
([swing-frontend.md](swing-frontend.md) "화면 글을 자르는 곳의 두 반쪽 문자"와 같은 한 규칙). 자르는 곳의 앞 글자와 뒤 글자가 두 반쪽 문자(UTF-16
서로게이트 쌍, 예: 이모지, 확장 한자)면 한 자 앞에서 잘라 한 자 덜 남는다(`...`·`…`를 붙이는 곳은 그대로 붙인다).

- 근본 원인: 이 자리들은 `substring(0, n)`, `CommonUtils.truncateString`(deps, 고치지 않음), `Math.min(길이, n)`으로 n자째에서 잘랐다. n자째가 쌍의
  앞 반쪽이면 뒤 반쪽 없이 남았다. 반쪽은 유니코드가 아니라 화면에서 깨진 글자로 보이고, UTF-8로 쓰면(서버에 보내는 앱 이름, 내보낸 파일) `?`로
  바뀌거나 쓰기가 실패한다.
- 서버에 알리는 앱 이름: 사용자가 Options에서 앱 이름을 바꾸면(변수 포함) 그 글이 그대로 들어간다.
  - SQL Server 전용 드라이버(`SQLServerDataSource.getAllConnectionProperties`, 64자), 일반 공급자 SQL Server(`SQLServerGenericDataSource`, 64자).
  - 일반 드라이버(`GenericDataSource.populateClientAppName`, 드라이버가 알린 `MAX_LEN`, 없으면 48자), DB2(`DB2DataSource.openConnection`, 255자).
- 임시 파일 연결의 이름(`DBFUtils.createTemporaryDataSourceContainer`, 64자): 임시 연결은 연결 파일에 쓰지 않는다(`isDetached`). 부르는 곳이
  없어 작업 667에서 지웠다(아래 "작업 중 찾은 죽은 코드와 틀린 주석").
- 내보내기: TXT의 칸(머리글과 값, 최대 열 길이), TXT의 LOB 글(넘침 표시 앞), XLSX의 시트 이름(`WorksheetUtils`, 31자, 같은 이름이 있어 번호를
  붙일 때도). TXT의 LOB 글은 최대 열 길이보다 한 자 이상 더 읽은 뒤 자르므로 자르는 곳의 뒤 글자가 늘 있다(결함 668, 아래 "TXT 내보내기의 LOB 글과
  최대 열 길이").
- 진행·작업 글: `DataSourceJob`의 이름(1000자), `DataTransferJob`의 원본·대상 이름(200자), `SQLQueryExecuteJob`이 보이는 쿼리(512자),
  SQL Server 백업·복원의 배치(`SQLServerBackupRestore`, 200자).
- 보이는 값: PostgreSQL 세션의 Brief Query(`PostgreSession`, 500자), Altibase 세션의 SQL(`AltibaseServerSession`, 7자), DB2 패키지 문장의 미리 보기
  (`DB2PackageStatement`, 132자), SQL Server 실행 추적의 첫 행 값(`SQLServerExecutionTrace`, 4000자), 데이터 찾기의 표본(`DataSearch`, 200자)과 읽는
  CLOB(65536자, 한 자 더 읽어 정함), SQL Server 구조 찾기의 임시 테이블 이름 앞 116자(`SQLServerStructureAssistant`),
  `SQLUtils.getScriptDescription`(500자)과 `JDBCUtils.limitQueryLength`. 마지막 둘은 부르는 곳이 없어(`limitQueryLength`는 주석 속 호출뿐) 작업
  667에서 지웠다.
- 그대로 둔 곳(쌍을 가를 수 없음):
  - Oracle의 `v$session.program`(48자): 자르기 전에 인쇄 가능한 ASCII 밖의 글자를 코드 포인트마다 `?` 하나로 바꾼다(`PROGRAM_NAME_UNSAFE_CHARS`).
  - `DBFUtils`의 연결 ID(48자): `CommonUtils.escapeIdentifier`가 반쪽을 `_`로 바꾼 뒤 자른다. `DBTTaskRunRecord.normalizeResultSummary`는 이미 같은
    규칙을 쓴다.
  - 구분 문자를 찾아 자르는 곳, 접미사를 떼는 곳(`length() - n`), 문장·토큰·커서 위치로 자르는 곳, ASCII 값(UUID 끝 12자, 16진 글, PEM 머리,
    매개변수 접두사 비교), 바이트 수 한도(업데이트 피드, 연결 파일 머리).
  - LOB를 조각으로 읽어 그대로 잇는 내보내기(JSON, SQL, 소스 코드): 반쪽이 다음 조각과 이어져 쓰인다.
  - XLSX 칸의 글 자르기(`DataExporterXLSX`)는 사용자에게 알리는 것과 함께 따로 고친다(작업 659).
- 확인(빌드한 앱, 같은 프로세스 안의 시험 코드, 사설 작업 공간·설정·데이터 폴더, 서버·AI 제공자 없음): 자르는 곳에 이모지(U+1F600)를 걸친 입력으로
  고친 코드를 부르고, 같은 입력의 옛 자르기와 비교했다. 고친 코드의 결과에는 모두 반쪽이 없었고 엄격한 UTF-8로 쓸 수 있었다. 옛 자르기는 모두 끝에
  앞 반쪽이 남았다.
  - 앱 이름: SQL Server 두 모델과 일반 드라이버(`MAX_LEN` 48, 0, 30)는 그 메서드를 연결하지 않은 데이터 소스에서 불렀다(일반 드라이버는 가짜 JDBC
    연결에 쓰인 값). DB2는 연결 뒤에만 도는 메서드라 같은 식을 같은 입력으로 계산했다. 결과는 63·47·29·254자(옛 자르기 64·48·30·255자, 끝이 반쪽).
    앱 이름을 바꾸지 않은 기본값(`Chromite <버전> - Main`)은 자르지 않는다. Oracle은 같은 입력에서 이모지가 `?` 하나가 되어 48자 ASCII였다.
  - 임시 파일 연결: 이름의 63~64자째에 쌍이 있으면 `File - ` 뒤 63자(옛 자르기는 64자, 끝이 반쪽), 쌍이 앞에 있으면 그대로다. 연결 파일에는 세 연결
    모두 쓰이지 않았다(`"connections": {}`).
  - 보이는 값·진행 글: `getScriptDescription`, `limitQueryLength`, 데이터 찾기 표본과 CLOB(쌍이 65535~65536자째면 65535자, 그 앞이면 65536자 그대로),
    임시 테이블 이름, DB2 미리 보기, PostgreSQL Brief Query, Altibase SQL, 시트 이름(첫 이름과 번호를 붙인 이름), 작업 이름, TXT의 LOB 글(넘침 표시
    앞의 반쪽 없음, 쌍이 조각 안이면 그대로).
  - 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server·DB2·일반 드라이버의 연결(앱 이름), TXT·XLSX 내보내기, 데이터 옮기기와 쿼리
    실행의 진행 글, 세션 관리자(PostgreSQL, Altibase), 데이터 찾기, SQL Server 백업·복원과 실행 추적, SQL Server 개체 찾기의 임시 테이블.
## 다른 서버의 일반 모델 루틴 지우기 (2026-12-21, 결함 657)

결함 628에서 찾은 것(`chromite/defect-657-overloaded-drop-other-servers`). 일반 모델을 쓰는 다른 서버도 같은 이름의 루틴(겹쳐 쓴 루틴)을 두지만,
메타 모델이 `supportsOverloadedProcedureNames`를 말하지 않아 루틴 하나를 지우는 글이 이름뿐이었다(`DROP FUNCTION S1.F_OV`). 이름이 겹쳐 있으면
서버가 거절하고, 하나만 남았으면 고르지 않은 루틴이라도 그 이름의 루틴을 지운다. 서버마다 루틴 하나를 가리키는 방법이 달라 결함 628의 구조(메타
모델의 값과 서명)를 넓혔다.

- 구조(ext.generic):
  - `GenericMetaModel.getProcedureDropTarget`: DROP 뒤의 글 전체(종류, 이름이나 서명)를 메타 모델이 쓴다. `GenericProcedureManager`는 그 글을
    `DROP ` 뒤에 붙일 뿐이다. 기본은 전과 같다. 값이 거짓이면 `FUNCTION s.f`(`getNamedProcedureDropTarget`), 참이면 종류와
    `getProcedureSignature`(결함 628. 일반 PostgreSQL·EDB·Redshift·Snowflake·Vertica의 글은 바뀌지 않았다).
  - `getSpecificProcedureDropTarget`: 루틴의 특정 이름으로 `SPECIFIC FUNCTION s.specific`을 쓴다. 특정 이름은 서버가 루틴 하나에 둔 이름이라
    인수 형식을 읽거나 쓰지 않는다. 드라이버가 특정 이름을 주지 않으면 일반 목록은 그 자리에 루틴 이름을 둔다. 그래서 목록의 같은 이름 루틴이
    같은 특정 이름을 가지면 루틴을 가를 수 없어 오류다("Cannot tell routine … from another routine of its name").
    - 특정 이름이 루틴 이름과 같고 그 이름의 다른 루틴이 목록에 없으면 `FUNCTION s.f`(이름)를 쓴다. 드라이버가 특정 이름을 주지 않았을 수
      있고, 서버가 정한 특정 이름은 루틴 이름과 다를 수 있다(Db2는 SPECIFIC을 주지 않으면 `SQL…` 이름을 만들고, Db2 for i는 루틴 이름이 시스템
      이름이 될 수 없으면 만든다). 그 이름의 루틴이 서버에 하나면 이름이 정확하고, 목록에 보이지 않는 같은 이름의 루틴이 있으면 서버가 거절한다.
      겹쳐 쓴 이름에서 다른 루틴들의 특정 이름이 다르면 루틴 이름과 같은 특정 이름도 서버의 것이라 `SPECIFIC`을 쓴다.
  - `getCatalogProcedureSignature`·`readCatalogProcedureRows`: 서버 카탈로그가 루틴에 둔 인수 목록으로 `s.f(integer,char(10))`을 쓴다. 같은
    스키마·이름의 카탈로그 행 가운데 루틴의 특정 이름인 행을 쓰고, 특정 이름이 없으면 행이 하나일 때만 쓴다. 행이 여럿이면 "Cannot tell routine …"
    오류다. 행이 없거나 모두 다른 특정 이름이면 "no longer exists" 오류다. 루틴 이름과 같은 특정 이름은 위 목록의 대신 값일 수 있어 루틴의 것으로
    보지 않는다. 인수 목록을 읽다 난 오류는 그대로 오류다(인수 없는 루틴을 가리키지 않게 안전한 읽기 함수를 쓰지 않음). 행이 하나일 때도
    특정 이름을 글에 쓰지 않고 그 행의 인수 목록을 쓰므로, 목록의 특정 이름이 서버의 것과 다를 수 있다는 위 문제는 이 길에 없다.
  - 어느 길이든 서명이나 특정 이름을 정하지 못하면 인수 없는 이름으로 대신하지 않고 지우기가 오류로 멈춘다(글이 미리 보기에 나오지 않는다).
- 번들마다 본 것과 바꾼 것(서버의 규칙은 각 서버의 SQL 참조 문서에 따름, 이 환경에서 서버로 확인하지 못함):

| 번들 | 겹쳐 쓰기 | 루틴 하나를 가리키는 DROP | 바꾼 것 |
|---|---|---|---|
| ext.db2.i (`DB2IMetaModel`) | 함수는 인수 형식, 프로시저는 인수 수로 | `DROP SPECIFIC FUNCTION·PROCEDURE`. 특정 이름은 늘 있다(주지 않으면 서버가 정함) | 값 참, 두 종류 모두 특정 이름 |
| ext.db2.zos (`DB2ZOSMetaModel`) | 함수만. 프로시저 이름은 스키마에 하나 | 함수는 `DROP SPECIFIC FUNCTION`, 프로시저는 `DROP PROCEDURE 이름`(특정 이름 형식 없음) | 값 참, 함수는 특정 이름, 프로시저는 이름 |
| ext.hsqldb (`HSQLMetaModel`) | 함수는 인수 형식, 프로시저는 인수 수로 | `DROP SPECIFIC FUNCTION·PROCEDURE`. 목록이 `INFORMATION_SCHEMA.ROUTINES.SPECIFIC_NAME`을 읽는다 | 값 참, 두 종류 모두 특정 이름 |
| ext.teradata (`TeradataMetaModel`) | 함수(UDF)만. 특정 이름은 데이터베이스에 하나 | 함수는 `DROP SPECIFIC FUNCTION`, 저장 프로시저는 `DROP PROCEDURE 이름` | 값 참, 함수는 특정 이름, 프로시저는 이름 |
| ext.informix (`InformixMetaModel`) | 함수·프로시저 모두 인수 형식으로. 특정 이름은 만들 때 준 것만 | `DROP FUNCTION·PROCEDURE 이름(형식, …)` | 값 참, `sysprocedures`의 `paramtypes` |
| ext.gbase8s (`GBase8sMetaModel`) | Informix와 같다(같은 `sysprocedures`, 목록이 이미 그 열을 읽음) | Informix와 같다 | 값 참, `sysprocedures`의 `paramtypes` |
| ext.netezza (`NetezzaMetaModel`) | 함수·프로시저 모두 인수 형식으로 | `DROP FUNCTION·PROCEDURE 이름(형식, …)`. 인수 목록이 늘 있어야 한다 | 값 참, `_V_PROCEDURE.PROCEDURESIGNATURE`·`_V_FUNCTION.FUNCTIONSIGNATURE`의 인수 |
| ext.mimer | 있음 | 자기 관리자(`MimerProcedureManager`)가 이미 `DROP SPECIFIC PROCEDURE·FUNCTION "s"."특정 이름"`을 쓴다 | 없음 |

- 바꾸지 않은 다른 일반 모델 번들:
  - 겹쳐 쓰기가 없거나 루틴 하나를 가리킬 글이 없는 서버: Derby(같은 이름의 루틴을 거절, `DROP FUNCTION`은 이름만), Firebird·CUBRID·Altibase의
    독립 루틴(자기 관리자, 이름이 하나), 일반 SQL Server·Sybase(겹쳐 쓰기 없음, 번호 프로시저는 묶음으로 지움), SAP HANA, BigQuery, Databricks·Hive.
  - 루틴 목록을 읽지 않는 메타 모델(`hasProcedureSupport`·`hasFunctionSupport`가 거짓): Doris, StarRocks, Databend, Greptime, Manticore, TiDB Lake,
    SQLite(프로시저).
  - 하나만 지울 글이 없는 서버: H2(별칭 하나에 인수 수가 다른 자바 메서드 여럿, `DROP ALIAS`는 별칭째 지움), DuckDB(매크로 겹쳐 쓰기는 한 개체,
    `DROP MACRO`는 모두 지움). 아래 "남긴 것".
  - 기본 메타 모델(`GenericMetaModel`)을 쓰는 ext.generic의 드라이버 항목은 값이 거짓이다. 그중 "Db2 for LUW (Old 8.x)"는 함수를 겹쳐 쓰는
    서버라 결함 661에서 자기 메타 모델을 붙였다(아래 "다른 서버의 일반 모델 루틴 읽기").
- 고치기 전과 뒤의 글(시험 코드가 빌드한 제품의 `GenericProcedureManager` 지우기 명령을 부름. 컨테이너·데이터 소스·카탈로그 행은 가짜, 스키마
  `S1`. 고치기 전은 고치기 전 빌드의 같은 시험 코드):
  - 고치기 전: 일곱 메타 모델 모두 어느 루틴을 골라도 `DROP FUNCTION S1.F_OV`·`DROP PROCEDURE S1.P_OV`(Netezza는 `DB1.S1.P_OV`)였다.
  - Db2 for i·HSQLDB: 둘째 함수(특정 이름 `F_OV_00001`)는 `DROP SPECIFIC FUNCTION S1.F_OV_00001`, 첫째는 `DROP SPECIFIC FUNCTION S1.F_OV`, 프로시저도
    `DROP SPECIFIC PROCEDURE S1.P_OV_00001`. 지우기 명령이 루틴을 목록에서 뺀 뒤와 Script as처럼 목록에 있을 때가 같다. 특정 이름이 없는(목록이
    루틴 이름을 둔) 두 루틴은 오류다. 그 이름의 루틴이 하나뿐이고 특정 이름이 루틴 이름이면 고치기 전과 같은 `DROP FUNCTION S1.F_OV`, 서버가
    만든 자기 특정 이름이 있으면 `DROP SPECIFIC FUNCTION S1.SQL261221140000123`.
  - Db2 for z/OS·Teradata: 함수는 위와 같고, 프로시저는 전과 같이 `DROP PROCEDURE S1.P_OV`.
  - Informix·GBase 8s(카탈로그 행 `sp_f_int`·`integer`와 `sp_f_chr`·`char(10)`): 질의는 `SELECT specificname, paramtypes::LVARCHAR FROM
    sysprocedures WHERE procname=? AND owner=?`(GBase 8s는 결함 666부터 `owner=?` 없음, 아래 "다른 서버의 일반 모델 루틴 읽기"). 특정 이름 `sp_f_chr`인 루틴은 `DROP FUNCTION S1.f(char(10))`(프로시저는 `DROP PROCEDURE`).
    그 행이 없어지면 "no longer exists". 특정 이름이 없는 행 둘이면 "Cannot tell routine 'S1.f' from the other 1 routine(s) of its name", 하나면
    `DROP FUNCTION S1.f(integer,char(10))`, 없으면 "no longer exists".
  - Netezza(`_V_PROCEDURE` 행 `P_OV(INTEGER, CHARACTER VARYING(ANY))`): `DROP PROCEDURE DB1.S1.P_OV(INTEGER, CHARACTER VARYING(ANY))`. 같은 이름의
    행이 둘이면 오류, 없으면 "no longer exists". 함수는 `_V_FUNCTION`으로 같다.
  - 기본 메타 모델(값이 거짓): 고치기 전과 같은 `DROP FUNCTION S1.F_OV`.
- 같은 길을 쓰는 다른 곳:
  - Script as ▸ DROP To와 Schema Compare의 지우기 글은 같은 관리자의 글이라 함께 바뀐다. 특정 이름 길은 매개변수를 읽지 않아, 지우기 명령이 루틴을
    목록에서 뺀 뒤(결함 628)에도 같다. 카탈로그 길은 이름으로 카탈로그를 읽어 목록과 상관이 없다.
  - Schema Compare의 짝짓기(결함 634): 이제 이 일곱 서버의 루틴도 `이름(입력 인수 형식)`으로 짝짓는다. 형식은 기본 읽기(매개변수, 루틴 이름마다
    드라이버 호출 하나)다. 매개변수를 읽다 난 오류는 비교를 멈춘다(전에는 이 서버들의 매개변수를 읽지 않았다).
  - 이 값을 읽는 곳은 루틴 DROP(`getProcedureDropTarget`)과 Schema Compare의 짝짓기뿐이다. DDL 탭, Execute Procedure, 매개변수 목록은 바뀌지 않았다.
- 확인하지 못한 것: 일곱 서버 모두 시험 서버와 드라이버가 없다(로컬 Maven·Tycho 저장소에도 없다). 글이 서버에서 실행되는지, 드라이버가 루틴마다
  다른 특정 이름을 주는지(jt400, IBM JCC, Teradata, Informix·GBase 8s 드라이버), `paramtypes::LVARCHAR`의 글 모양, Netezza `_V_FUNCTION`의
  `FUNCTIONSIGNATURE` 열은 보지 못했다. 시험 코드의 이름 따옴표와 한정은 일반 방언(`GenericSQLDialect`)의 것이다.

## 이진 LOB 내보내기의 글자 경계 (2026-12-21, 결함 660)

결함 658에서 코드로 본 것(`chromite/defect-660-binary-lob-decode`). 글 형식 내보내기(CSV, HTML, JSON, Markdown, Source code, TXT, XML, 그리고 열의 값
처리기가 내용 값 처리기가 아닐 때의 SQL)는 글이 아닌 LOB 값(BLOB 등)을 내보내기 사이트의 `writeBinaryData`로 쓴다. LOB 인코딩이 Binary이면
LOB의 바이트를 그 내용의 문자 집합(`DBDContentStorage.getCharset`)으로 글로 바꿔 JSON 이스케이프 뒤 쓴다.

- 근본 원인: `StreamTransferConsumer.StreamExportSite.writeBinaryData`의 BINARY 분기가 1000바이트씩 읽은 조각을 조각마다 따로 글로
  바꿨다(`new String(readBuffer, 0, count, charset)`). 여러 바이트 글자(UTF-8 한글 3바이트, 이모지 4바이트, MS949 한글 2바이트)가 조각 경계에
  걸리면 두 부분이 따로 바뀌어 U+FFFD가 되었다. 2바이트 문자 집합에서는 남은 바이트가 다음 바이트와 엉뚱한 글자를 만들기도 했다.
- 고친 것: 스트림 전체에 디코더 하나(`InputStreamReader`, 같은 문자 집합)를 두고 1000자씩 읽는다. 조각에 걸친 바이트는 디코더가 다음 읽기로 넘기므로
  결과는 내용 전체를 한 번에 바꾼 글과 같다. 이스케이프는 그대로다(글자마다 하므로 자 단위 조각에 걸친 서로게이트 쌍도 그대로 이어 쓰인다).
- 같은 분기의 다른 경우와 다른 곳: BASE64·HEX는 바이트를 그대로 부호화하고, NATIVE는 전체를 한 번에 읽어 바꾸므로 해당하지 않는다. 바이너리 형식
  (`isBinary`)은 바이트를 그대로 복사한다. 글 LOB은 각 내보내기가 `getContentReader`로 읽는다(JSON·Source code의 2000자 조각도 자 단위라 해당하지
  않음). data.transfer·data.office·data.gis에서 바이트 조각을 글로 바꾸는 곳은 이 한 곳이었다. Swing 결과 내보내기(`ResultSetExport`)의 사이트는 이
  메서드를 쓰지 않는다.
- 확인(빌드한 번들, 같은 클래스의 내보내기 사이트를 부르는 시험 코드, 출력 인코딩 UTF-8): 1000바이트 경계에 걸친 한글·이모지와 무작위 한글·이모지·
  이스케이프 글자 20개(2000~10000자), MS949 한글, ASCII, 빈 값의 24경우. 고치기 전(`5148445b42`의 클래스)은 경계에 여러 바이트 글자가 걸린
  22경우 모두 U+FFFD가 있어 원문과 달랐다(ASCII와 빈 값만 같음). 고친 뒤는 24경우 모두 원문을 한 번에 바꿔 이스케이프한 글과 같았다(U+FFFD
  없음). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 위 글 형식 내보내기의 이진 LOB 값(LOB 인코딩 Binary).

## 다른 서버의 일반 모델 루틴 읽기 (2026-12-21, 결함 661·664·666)

결함 657에서 코드로 본 것(`chromite/defect-661-generic-routine-overload-reads`). 결함 657은 루틴 하나를 지우는 글을 루틴의 정체(특정 이름, 카탈로그의
인수 목록)로 썼지만, 같은 서버들의 루틴 원본(DDL 탭) 읽기, GBase 8s 루틴 목록, Db2 for z/OS 프로시저 목록의 열, 그리고 Db2 LUW (Old 8.x)·Mimer의
메타 모델 값은 여전히 루틴을 이름으로 다뤘다.

- 근본 원인: 루틴 하나를 찾는 곳이 루틴의 정체가 아니라 스키마와 이름을 썼다. 같은 이름의 루틴(겹쳐 쓴 루틴)은 어느 것을 골라도 첫 루틴의
  원본이나 그 이름의 모든 루틴 원본을 이어 붙인 글을 보였고, GBase 8s 목록은 같은 이름의 둘째 루틴부터 버렸다.
- 구조(ext.generic `GenericMetaModel`, 결함 657의 규칙을 읽기에도 쓰게 나눔. 지우기 글은 전과 같다):
  - `getOwnSpecificName`: 결함 657의 특정 이름 규칙. 특정 이름이 루틴 이름과 같고 목록에 같은 이름의 다른 루틴이 없으면 null(이름으로 찾음),
    목록의 같은 이름 루틴이 같은 특정 이름을 가지면 "Cannot tell routine …" 오류, 그 밖에는 특정 이름. `getSpecificProcedureDropTarget`도 이것을 쓴다.
  - `getCatalogProcedureRow`: 결함 657의 카탈로그 행 고르기(루틴의 특정 이름인 행, 특정 이름이 없으면 하나뿐인 행, 여럿이면 오류, 없으면
    "no longer exists")가 고른 행을 돌려준다. `getCatalogProcedureSignature`는 그 행의 인수 목록을 쓰고, Informix·GBase 8s 원본은 그 행의 `procid`를 쓴다.
- 번들마다 바꾼 것:
  - Db2 for i·HSQLDB(`getProcedureDDL`): `ROUTINE_DEFINITION`을 `ROUTINE_SCHEMA`와 특정 이름(`SPECIFIC_NAME=?`)으로 읽는다. 특정 이름을 쓰지 않는
    경우(위 null)는 이름으로 읽되, 그 이름의 행이 둘 이상이면 목록에 보이지 않는 같은 이름의 루틴이 있으므로 오류("… that the routine list does not show")다.
  - Teradata: `SHOW` 뒤에 지우기 대상(`getProcedureDropTarget`)을 쓴다. 함수는 `SHOW SPECIFIC FUNCTION s.특정이름`(하나뿐이고 특정 이름이 루틴 이름이면
    `SHOW FUNCTION s.f`), 저장 프로시저는 전과 같이 `SHOW PROCEDURE s.p`(이름이 데이터베이스에 하나).
  - Informix: 원본을 `sysprocbody`에서 루틴의 `procid` 하나로 읽는다. `procid`는 `sysprocedures`의 이름·소유자 행에서 위 행 고르기로 정한다. 전에는
    이름만으로 모든 소유자의 같은 이름 루틴 원본을 이어 붙였다. 특정 이름이 없는 겹쳐 쓴 루틴은 오류다(결함 657의 지우기와 같다).
  - GBase 8s: 목록이 `sysprocedures` 행마다 루틴 하나를 만들고(같은 이름 건너뛰기를 없앰) 행의 `procid`를 루틴에 둔다(`GBase8sProcedure.getProcId`).
    원본은 그 `procid`로 읽고, 지우기 글의 인수 목록 읽기도 `procid`로 행을 좁힌다. 그래서 특정 이름이 없는 겹쳐 쓴 루틴도 루틴마다 원본과 지우기
    글이 맞다. `procid`가 없는 루틴(목록이 아닌 곳에서 만든 것)은 같은 이름의 행에서 Informix와 같은 행 고르기를 쓴다. 원본과 지우기가 읽는 행은
    Oracle 모드에서 소유자로 거르지 않는다(아래 결함 666). 목록이 읽는 데이터베이스와 소유자는 아래 "남긴 것".
  - Db2 for z/OS(`plugin.xml`)와 ext.generic의 `indexed` 메타 모델: 루틴 메타 개체가 `REMARKS`·`PROCEDURE_TYPE`·`SPECIFIC_NAME`을 4·5·6번 열로
    읽었다. 이 메타 개체는 getProcedures와 getFunctions 목록이 함께 쓰는데, 그 번호는 getFunctions의 배치다. getProcedures의 4~6번은 입력·출력
    매개변수 수와 결과 집합 수이고 세 열은 7·8·9번이라, 프로시저의 특정 이름(루틴 노드의 고유 이름)이 매개변수 수가 되고 종류와 설명이 어긋났다.
    세 열의 번호를 빼 열 이름으로 읽는다(함수 목록의 `FUNCTION_NAME`·`FUNCTION_TYPE`은 전부터 이름으로 읽었다). `indexed`는 이 저장소의 드라이버
    항목이 쓰지 않지만 같은 원인이라 함께 고쳤다.
  - ext.generic "Db2 for LUW (Old 8.x)"(`db2_luw_old`): 새 메타 모델 `Db2LuwLegacyMetaModel`(`plugin.xml` 메타 `db2_luw_old`, 드라이버 매개변수
    `meta-model`). `supportsOverloadedProcedureNames`가 참이고 지우기는 특정 이름(`DROP SPECIFIC FUNCTION·PROCEDURE`, Db2 for i와 같은 규칙)이다. Db2 LUW
    번들(ext.db2)은 ext.generic에 기대지 않아 ext.generic에 둔다. 메타 개체는 전과 같이 없다(표준 메타 모델과 같은 읽기).
  - Mimer: `supportsOverloadedProcedureNames`가 참이다. 지우기는 전부터 자기 관리자가 특정 이름으로 쓰고, 이제 Schema Compare가 겹쳐 쓴 루틴을 이름과
    입력 인수 형식으로 짝짓는다. `loadProcedures`의 옛 주석을 지금의 기본 읽기(특정 이름이 있는 행은 아직 없는 특정 이름이면 남기고, 없는 행은
    이름으로 맞춤, `isFunctionListed`)에 맞게 고쳤다.
- 확인(시험 코드가 빌드한 제품 번들의 메타 모델을 부름. 세션은 가짜이고, 가짜 카탈로그가 SQL의 조건대로 행을 돌려준다. 고치기 전은 `a44ffc72a0`의
  바뀐 클래스와 `plugin.xml`을 같은 시험 코드에 씀):
  - Db2 for i·HSQLDB(특정 이름 `F_OV`·`F_OV_00001`): 고치기 전 두 함수 모두 첫 함수의 정의. 고친 뒤 각자의 정의. 특정 이름이 없는(목록이 루틴
    이름을 둔) 두 루틴은 오류, 하나뿐이면 이름으로 읽은 정의, 서버가 만든 특정 이름이면 그 이름으로 읽은 정의, 목록에 하나이고 카탈로그에 둘이면
    오류. 프로시저도 같다.
  - Teradata: 고치기 전 `SHOW FUNCTION S1.F_OV`. 고친 뒤 `SHOW SPECIFIC FUNCTION S1.F_OV_00001`. 프로시저는 같다.
  - Informix·GBase 8s(소유자 `s1`의 `f` 둘, `s2`의 `f` 하나): 고치기 전 어느 루틴이든 세 루틴의 원본을 이어 붙인 글. 고친 뒤 각자의 원본(`procid`
    101·102). 특정 이름이 없는 둘은 Informix와 목록 밖의 GBase 8s 루틴은 오류, GBase 8s 목록의 루틴은 각자의 원본과 `DROP FUNCTION s1.f(char(10))`.
  - GBase 8s 목록(`s1`의 `f` 둘·`p`, `s2`의 `f`): 고치기 전 `f`·`p` 두 개, 고친 뒤 `procid`가 다른 네 개.
  - Db2 for z/OS·`indexed`(getProcedures 행 `P1_SPEC`, 설명 `procedure remark`): 고치기 전 특정 이름 `0`, 종류 2(출력 매개변수 수), 설명 `2`. 고친 뒤
    `P1_SPEC`, 1, `procedure remark`. getFunctions 행은 전후 같다.
  - Db2 LUW (Old 8.x): 고치기 전 `DROP FUNCTION S1.F_OV`. 고친 뒤 `DROP SPECIFIC FUNCTION S1.SQL261221140000124`, 특정 이름이 없는 둘은 오류, 하나뿐이면
    `DROP FUNCTION S1.F_OV`. 프로시저도 같다.
  - Mimer: `supportsOverloadedProcedureNames` 고치기 전 false, 고친 뒤 true.
- 확인하지 못한 것: 일곱 서버 모두 시험 서버와 드라이버가 없다(HSQLDB 드라이버도 로컬 저장소에 없다). 드라이버가 루틴마다 다른 특정 이름을 주는지,
  Teradata `SHOW SPECIFIC FUNCTION`의 글, z/OS 드라이버의 getProcedures 열 배치, GBase 8s 목록 질의의 `procid` 값은 서버로 보지 못했다. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 이 서버들의 루틴 DDL 탭, GBase 8s 루틴 목록(같은 이름의 루틴이 모두 보임), Db2 for z/OS 프로시저의 특정
  이름·종류·설명, Db2 LUW (Old 8.x) 항목의 루틴 지우기와 Schema Compare 짝짓기, Mimer의 Schema Compare 루틴 짝짓기.

결함 664(`chromite/defect-664-netezza-vertica-routine-ddl`, 결함 661에서 코드로 본 것): Netezza·Vertica와 일반 PostgreSQL 모델의 루틴 원본도 같은
원인이었다. Netezza는 `_V_PROCEDURE`를 이름으로 읽어 첫 행을 썼고, Vertica는 `v_catalog.user_functions`의 그 이름 행을 모두 이어 붙였고, 일반
PostgreSQL은 특정 이름에 OID가 없는 드라이버의 루틴을 이름으로 읽어 한 행을 썼다. 루틴 원본은 그 서버의 지우기 글이 루틴을 가리키는 정체로 고른다.

- Netezza(`NetezzaMetaModel.getProcedureDDL`): `_V_PROCEDURE`의 그 이름·스키마 행에서 결함 657의 지우기와 같은 행 고르기(`readCatalogProcedureRows`,
  `getCatalogProcedureRow`)로 행 하나의 `PROCEDURESIGNATURE`를 정하고, 원본을 그 서명으로 읽는다(`AND p.proceduresignature=?`). 이 카탈로그에는 특정
  이름이 없어 그 이름의 행이 하나일 때만 정해진다. 여럿이면 지우기처럼 "Cannot tell routine …" 오류다. 행이 없으면 전과 같은 "-- Netezza procedure
  source not found" 주석이다.
- Vertica(`VerticaMetaModel.getProcedureDDL`): 지우기는 모델이 읽은 매개변수로 루틴을 가리킨다(결함 628). 원본도 같은 매개변수로 고른다. 그 이름의
  행이 하나면 그 행의 정의, 여럿이면 `function_argument_type`이 루틴의 입력 인수 형식(`getProcedureArgumentTypes`, Schema Compare가 쓰는 읽기)과 같은
  행 하나의 정의다. 대소문자와 공백은 보지 않는다. 같은 행이 없거나 여럿이면(드라이버가 쓰는 형식 이름이 카탈로그와 다르거나, 특정 이름이 없어
  목록에 하나만 보이는 루틴이 모든 겹쳐 쓴 루틴의 매개변수를 가질 때) "Cannot tell routine … by its argument types (…)" 오류다.
- 일반 PostgreSQL(`ext.postgresql` `PostgreMetaModel.getProcedureDDL`, EDB·Redshift 항목도 이 모델): 특정 이름에 OID가 있으면 전과 같이 OID로 읽는다.
  없으면 이름으로 읽은 행에 같은 행 고르기를 써서, 그 이름의 루틴이 하나일 때만 그 정의이고 여럿이면 오류다. 행이 없으면 전과 같이 정의가 없다.
- 다른 일반 메타 모델의 루틴 원본(겹쳐 쓰기가 있는 서버):

| 메타 모델 | 루틴 원본을 찾는 것 | 상태 |
|---|---|---|
| Db2 for i, HSQLDB, Teradata, Informix, GBase 8s | 특정 이름, `SHOW` 지우기 대상, `procid` | 결함 661에서 고침 |
| Netezza, Vertica, 일반 PostgreSQL(OID 없는 특정 이름) | 위 | 결함 664에서 고침 |
| 일반 PostgreSQL(OID 있는 특정 이름) | OID | 전부터 루틴 하나 |
| Snowflake | `GET_DDL`에 매개변수로 쓴 서명(`getProcedureSignature`) | 지우기와 같은 정체, 바꾸지 않음 |
| Mimer | 특정 이름(`SPECIFIC_NAME`) | 바꾸지 않음 |
| Db2 for z/OS, Db2 for LUW (Old 8.x) | 원본을 읽지 않는다(기본 "Source code not available") | 바꾸지 않음 |

  겹쳐 쓰기가 없는 서버(HANA, Denodo, Dameng, Derby, Firebird, Altibase 계열, CUBRID, 일반 SQL Server)의 이름으로 읽는 원본은 그대로다.
- 확인(시험 코드가 빌드한 제품 번들의 메타 모델을 부름. 세션은 가짜이고, 가짜 카탈로그가 SQL의 조건대로 행을 돌려준다. 고치기 전은 `97e3005445`의
  세 클래스를 같은 시험 코드에 씀):
  - Netezza(`P_OV(INTEGER)`·`P_OV(CHARACTER VARYING(ANY))`): 고치기 전 두 루틴 모두 첫 루틴의 원본. 고친 뒤 둘 다 오류이고 같은 루틴의 지우기 글도
    같은 오류다. 목록에 하나이고 카탈로그에 둘이면 고치기 전 첫 원본, 고친 뒤 오류. 하나뿐인 루틴과 행이 없는 루틴은 전후 같은 글이다.
  - Vertica(`f_ov`의 `Integer`·`Varchar`): 고치기 전 두 루틴 모두 `RETURN (x + 1);RETURN LENGTH(x);`. 고친 뒤 각자의 정의, 매개변수 형식 ` VARCHAR `도
    `Varchar` 행. 형식이 `varchar(80)`이거나 한 루틴이 두 루틴의 매개변수를 가지면 오류. 하나뿐인 루틴(형식 이름이 카탈로그와 달라도)과 행이 없는
    루틴은 전후 같다.
  - 일반 PostgreSQL: OID가 있는 특정 이름은 전후 같다. OID가 없는 겹쳐 쓴 두 루틴은 고치기 전 둘 다 첫 행의 정의, 고친 뒤 오류. 하나뿐인 루틴과
    행이 없는 루틴은 전후 같다.
- 확인하지 못한 것: Netezza·Vertica 시험 서버와 드라이버가 없다(로컬 저장소에도 없다). Netezza 드라이버가 주는 루틴 종류, Vertica
  `function_argument_type`의 글 모양과 Vertica 드라이버의 매개변수 형식 이름(`TYPE_NAME`)이 같은지, Vertica 드라이버가 겹쳐 쓴 함수마다 다른 특정
  이름을 주는지는 서버로 보지 못했다. 일반 PostgreSQL의 OID 없는 길은 EDB·Redshift 드라이버가 그 꼴의 특정 이름을 줄 때만 타며, 그 드라이버로 보지
  못했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Netezza·Vertica 루틴의 DDL 탭과 그 글을 쓰는 곳(Generate SQL, Schema Compare의 루틴
  비교), 일반 PostgreSQL·EDB·Redshift 항목에서 특정 이름에 OID가 없는 루틴의 DDL.

결함 666(`chromite/defect-666-gbase-routine-owner`, 결함 661 검토에서 본 것): GBase 8s 루틴의 지우기 글과 목록 밖 루틴의 원본이 `sysprocedures`를
`owner=스키마 이름`으로 거른 것.

- 근본 원인: 이 모델의 스키마는 모드에 따라 다르다. 드라이버 기본값인 Oracle 모드(`plugin.xml`의 `SQLMODE=oracle`)에서 스키마는 데이터베이스다.
  테이블·열·제약 조건 읽기가 Oracle 모드에서는 `스키마.systables`, 다른 모드에서는 `카탈로그:systables`로 데이터베이스를 가리키고, 시스템 스키마가
  데이터베이스 이름(`sysmaster`, `sysadmin`, `sysuser`, `sysutils`, `GBase8sSchema.isSystem`)이며, 현재 데이터베이스 읽기도 `sysmaster.sysopendb`를
  쓴다. 그런데 결함 657·661의 행 읽기(`readSysProcedureRows`)는 모드와 상관없이 스키마 이름을 소유자(`sysprocedures.owner`, 사용자 이름)와 비교했다.
  그래서 Oracle 모드에서는 목록의 어느 루틴을 지워도 "Routine '…' no longer exists"로 멈췄고, 목록 밖 루틴(`procid` 없음)의 원본도 같았다. 목록의
  루틴 원본은 `procid`만으로 읽어 영향이 없었다.
- 검토가 짐작한 원인(공백 채움, 대소문자)은 아니었다. `sysprocedures.owner`는 VARCHAR(32)이고(Informix 12.10·15 카탈로그 문서, 스키마 이름의 원천인
  `systables.owner`는 CHAR(32)), 이 계열 서버의 `=`는 끝 공백을 보지 않는다. 대소문자는 두 값 모두 카탈로그에서 온 값이라 같다.
- 고친 것(ext.gbase8s `GBase8sMetaModel.readSysProcedureRows`): Oracle 모드에서는 소유자 조건을 두지 않는다(목록과 같은 행). 다른 모드에서는 전처럼
  `owner=스키마`로 거른다. ANSI 데이터베이스는 소유자가 서명의 일부라 같은 서명의 루틴이 소유자마다 있을 수 있고, 지우기 글은 스키마 이름으로
  루틴을 가리키므로 다른 소유자의 루틴을 이 스키마 이름으로 쓰면 다른 루틴을 가리킬 수 있다. 그 경우는 전처럼 "no longer exists"로 멈춘다.
  목록에서 채워지지 않아 늘 비어 있던 `funcMap`과 그것을 보는 "Broken driver" 분기도 지웠다.
- 확인(시험 코드가 빌드한 제품 번들의 메타 모델을 부름, 고치기 전은 `a0e3b67fad`의 클래스. 가짜 카탈로그는 서버처럼 끝 공백을 보지 않고
  대소문자를 본다):
  - Oracle 모드, 스키마 `mydb`, 소유자 `gbasedbt`의 `f` 둘·`p`: 고치기 전 세 루틴의 지우기 모두 "Routine 'mydb.f' no longer exists". 고친 뒤
    `DROP FUNCTION mydb.f(integer)`, `DROP FUNCTION mydb.f(char(10))`, `DROP PROCEDURE mydb.p()`. 원본은 전후 같다(`procid`).
  - Oracle 모드, 목록 밖 루틴 `q`: 고치기 전 원본·지우기 모두 "no longer exists". 고친 뒤 행이 하나면 원본과 `DROP FUNCTION mydb.q(integer)`, 다른
    소유자의 `q`가 있으면 "Cannot tell routine 'mydb.q' …" 오류, 없으면 "no longer exists".
  - 다른 모드(`SQLMODE=gbase`), 스키마 `s1`: `s1`의 루틴은 전후 같은 `DROP FUNCTION s1.g(integer)`, 목록에 함께 보이는 `s2`의 루틴은 전후 같은
    "no longer exists". 끝 공백이 채워진 소유자도 전후 같은 글. 목록은 전후 같다.
- 확인하지 못한 것: GBase 8s 서버와 드라이버가 없다(로컬 저장소에도 없다). Oracle 모드에서 드라이버의 getSchemas가 데이터베이스를 주는지, 다른
  모드에서 소유자를 주는지, Oracle 모드의 `DROP FUNCTION 데이터베이스.이름(형식)` 글을 서버가 받는지, GBase 8s `sysprocedures.owner`의 형식은 서버로
  보지 못했다(위는 코드와 Informix 문서로 판단). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: GBase 8s 연결의 루틴 지우기(탐색기 Delete,
  Script as ▸ DROP To, Schema Compare의 지우기 글)와 목록 밖 루틴의 DDL 탭.

## TXT 내보내기의 LOB 글과 최대 열 길이 (2026-12-21, 결함 668)

결함 658의 검토에서 찾은 것(`chromite/defect-668-txt-lob-max-length`). TXT 내보내기의 "Max column length"(`maxColumnLength`, 0은 제한 없음)는
설명이 "칸 값이 이보다 길면 잘린다"이고 LOB을 빼지 않는다. 그런데 글 LOB(CLOB, TEXT 등 내용 형식이 `text`인 값)은 이 길이를 넘어 쓰였다.

- 근본 원인(`DataExporterTXT.stringifyContent`): LOB 글을 2000자 조각으로 읽어 늘 참인 분기에서 조각을 모두 붙인 뒤, 남은 길이가 조각보다 짧으면
  넘침 표시(` [BLOB is too large]`)를 붙이고 멈췄다. 그래서 최대 길이와 관계없이 첫 조각 전체(최대 2000자)와 표시가 남았고(최대 100에서 2022자),
  최대 길이보다 짧은 값에도 표시가 붙었다(최대 100에서 98자 값이 120자). 최대 길이가 표시보다 짧으면 따로 20자를 남기는 값(`BLOB_CONTENT_MIN_LENGTH`)이
  최대 길이를 덮었다. 다른 칸(머리글, 값)은 이미 최대 길이로 잘렸다.
- 고친 것:
  - 머리글, 값, LOB 글, null 칸(값이 없는 LOB 포함, 아래 "TXT 내보내기의 LOB 칸")을 모두 한 메서드(`cutToMaxColumnSize`,
    `GeneralUtils.truncateText`)로 자른다.
  - LOB 글은 따옴표로 감싸고 안의 따옴표를 `\"`로 쓴다(전과 같다. 역슬래시는 결함 673부터 `\\`로 쓴다). 따옴표를 포함한 글이 최대 길이보다 길면 끝을 넘침 표시와 닫는 따옴표로 바꿔
    칸이 최대 길이와 같다(최대 100: 여는 따옴표, 글 78자, 표시 20자, 닫는 따옴표). 자르는 곳이 두 반쪽 문자 사이면 한 자 앞에서(`characterEnd`),
    이스케이프(`\"`, `\\`) 사이면 그 `\` 앞에서 자른다. 그래서 한 자 짧을 수 있다.
  - 표시와 두 따옴표가 들어가지 않는 최대 길이(21 이하)는 표시 없이 다른 칸처럼 자른다. 이때도 두 반쪽 문자와 이스케이프를 가르지 않는다(결함 669).
  - 최대 길이가 있으면 그보다 한 조각까지만 더 읽는다(전에는 첫 조각에서 멈췄다). 제한이 없으면 전처럼 전체를 읽는다.
- 지운 것(늘 같은 값이라 돌 수 없던 분기): `QUOTE_BLOBS`(늘 참)와 그 거짓 분기, `QUOTE_BLOB_REPLACEMENT`의 길이가 1 이하일 때의 분기, 이
  고침으로 쓰지 않게 된 `BLOB_CONTENT_MIN_LENGTH`와 `blobContentMaxLength`.
- 같은 원인의 다른 곳: 이진 LOB(내용 형식이 `text`가 아닌 값)은 LOB 인코딩(Binary, Base64, Hex, Native)으로 `[BLOB[...]]` 안에 그대로 쓰며
  최대 길이로 자르지 않는다. 부호화한 글을 자르면 값을 되살릴 수 없어 그대로 두었다(이진 값의 원래 동작). 다른 글 형식 내보내기에는 최대 열 길이
  설정이 없다.
- 확인(빌드한 번들의 `DataExporterTXT`와 `a0e3b67fad`의 클래스, 같은 시험 코드, 서버·앱 실행 없음): SQLite(내장 드라이버 `sqlite-jdbc`) 파일의
  TEXT 열 9행을 JDBC 문자 스트림으로 읽어 글 LOB(`text/plain`)으로 내보냈다. 최대 100에서 고치기 전은 5000자 값이 2022자, 98자 값이 120자 등
  6행이 100자를 넘었다. 고친 뒤는 모든 칸이 100자 이하다(5000자 값 100자, 78자째에 이모지 U+1F600이 걸린 값 99자로 쌍을 남기지 않음, 78자째에
  따옴표가 걸린 값 99자로 `\`를 남기지 않음, 98자 값 100자 표시 없음, 99자 값 100자 표시 있음). 최대 10에서 고치기 전은 8행이 넘었고 고친 뒤는
  모두 10자 이하(9자째에 이모지가 걸린 값 9자). 최대 0(제한 없음)은 전후 같다. 모든 칸에 반쪽이 없고 엄격한 UTF-8로 쓸 수 있었다.
- 확인하지 못한 것: 앱의 데이터 옮기기 마법사로 내보내지 않았다(같은 클래스를 시험 코드가 불렀다). 실제 DB 드라이버의 CLOB 값 객체 대신 그 글을
  돌려주는 가짜 내용 객체를 썼다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: TXT 내보내기(최대 열 길이를 둔 글 LOB 열, 머리글과 값의
  자르기).
## 작업 중 찾은 죽은 코드와 틀린 주석 (2026-12-21, 작업 667)

결함 653·654·658·661·664에서 보고만 한 것(`chromite/cleanup-667-dead-code-found-in-passing`). 지우기 전에 저장소 전체(Java, `plugin.xml`,
`MANIFEST.MF`, 속성 파일, 시험 번들, 이 문서들)에서 이름을 찾아 부르는 곳이 없음을 확인했다. 이름으로 부르는 리플렉션·확장 등록도 없었다.

- ext.vertica: `VerticaUDF`와 `VerticaSchema.UDFCache`·`getUserDefinedFunctions`를 지웠다. `plugin.xml`의 탐색기 나무는 이 연관을 쓰지 않았고, 그
  질의는 `v_catalog.user_functions`에 없는 열 `schema_schema`로 걸렀다. Vertica 루틴은 일반 모델의 프로시저 목록으로 읽는다.
- model.ai: `TokenCounter.truncateToTokenLimit`(구현은 `DummyTokenCounter`와 시험의 단어 세기)를 지웠다. 부르는 곳이 없었고, 대화를 모델의 토큰 한도에
  맞추는 것은 `ChatTruncator`가 한다(오래된 메시지를 빼고, 다 들어가지 않는 메시지의 내용을 자른다).
- model: `DBFUtils.createTemporaryDataSourceContainer`와 그것만 쓰던 `DBConstants.PROP_ORIGINAL_FILE_PATH`를 지웠다. 데이터베이스 파일 열기는
  저장되는 연결을 만든다(ui.swing `DatabaseFileHandler`).
- model: `SQLUtils.getScriptDescription`과 그것만 쓰던 `CREATE_PREFIX_PATTERN`·`MAX_SQL_DESCRIPTION_LENGTH`를 지웠다.
- model.jdbc: `JDBCUtils.limitQueryLength`와 `JDBCStatementImpl.startBlock`의 주석 속 호출을 지웠다.
- ext.mimer: `MimerModuleRoutine`의 클래스 주석을 지금 코드에 맞췄다. 지운 SWT 소스 탭(`GenericSourceViewEditor`)과 열기 처리기
  (`NavigatorHandlerObjectOpen`) 대신 Swing의 Modify 조건(편집 가능한 `objectDefinitionText` 속성, `SourceScripts.appliesModify`)과 속성 그리드의
  링크(`PropertiesPanel.openLink`)를 적었다. 주석은 관리자가 없어 지우기가 보이지 않는다고 적었지만, 상위 클래스에 등록된
  `GenericProcedureManager`(ext.generic)가 이 클래스에도 적용되어(`ObjectManagerRegistry`의 상위 형식 찾기) Delete가 보이고, 결함 661 뒤로는
  `MimerMetaModel.supportsOverloadedProcedureNames`가 참이라 지우기 글이 `DROP FUNCTION 스키마.이름(인수 형식)`이다. 주석만 고쳤고 동작은
  그대로였다(결함 670에서 고침, "Mimer 모듈 안의 루틴 지우기").
- 확인: 전체 빌드와 그 단위 시험만 돌렸다. 지운 코드는 부르는 곳이 없어 앱에서 달라지는 동작이 없다. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: 없음(지운 코드는 불리지 않았다). 같은 번들을 Require-Bundle로 쓰는 번들은 빌드가 함께 컴파일했다.
## Netezza 루틴의 종류 (2026-12-21, 결함 665)

결함 664 검토에서 코드로 본 것(`chromite/defect-665-netezza-routine-kind`). Netezza 루틴 행은 `_V_PROCEDURE`(NZPLSQL 저장 프로시저)나
`_V_FUNCTION`(UDF)에 있고, 지우기 글은 `DROP PROCEDURE`·`DROP FUNCTION`으로 갈린다. 결함 657의 지우기는 읽을 뷰와 DROP 낱말을 목록이 준 루틴
종류(`GenericProcedure.getProcedureType`)로 골랐고, 결함 664의 루틴 원본은 종류와 상관없이 `_V_PROCEDURE`만 읽었다.

- 근본 원인: 목록의 종류는 카탈로그 뷰가 아니라 드라이버의 값에서 온다. Netezza 메타 모델은 목록을 따로 읽지 않아 일반 목록
  (`GenericMetaModel.loadProcedures`)을 쓰고, 그 목록은 getProcedures 행의 `PROCEDURE_TYPE`이 `procedureReturnsResult`이면 getFunctions가 없는
  드라이버에서 함수로 둔다(getFunctions 호출이 실패하면 `supportsFunctions`가 거짓). Netezza 저장 프로시저는 늘 `RETURNS`로 결과를 낸다(CREATE
  PROCEDURE 문법에서 RETURNS는 고를 수 없는 절). `PROCEDURE_TYPE`이 0~2 밖이면 종류가 `UNKNOWN`이라 지우기 글이 `DROP UNKNOWN …`이 된다.
  종류가 뷰와 어긋나면 지우기는 다른 뷰에서 행을 찾지 못해 "no longer exists"로 멈추거나, 같은 이름의 다른 종류 루틴이 있으면 그 루틴을 지우는
  글이 된다.
- 고친 것(ext.netezza `NetezzaMetaModel`):
  - `readCatalogRoutineRows`: 루틴의 스키마·이름 행을 `_V_PROCEDURE`(`PROCEDURESIGNATURE`)와 `_V_FUNCTION`(`FUNCTIONSIGNATURE`) 두 뷰에서 읽고
    행마다 그 뷰의 종류를 붙인다. 목록의 종류는 쓰지 않는다.
  - `getProcedureDropTarget`: 두 뷰의 행에서 결함 657의 행 고르기(`getCatalogProcedureRow`)로 행 하나를 정하고, 그 행의 종류와 서명의 인수로
    `DROP PROCEDURE·FUNCTION 카탈로그.스키마.이름(형식, …)`을 쓴다. 전의 `getProcedureSignature` 재정의(목록의 종류로 뷰를 고름)는 지웠다.
  - `getProcedureDDL`: 같은 행 고르기로 정한 행이 `_V_PROCEDURE` 행이면 전과 같이 그 서명으로 원본을 읽고, `_V_FUNCTION` 행(UDF)이면 기본 글
    "-- Source code not available"이다(카탈로그에 UDF 원본이 없다). 두 뷰 모두 행이 없으면 전과 같은 "-- Netezza procedure source not found"다.
  - 이 카탈로그에는 특정 이름이 없어, 한 스키마에 같은 이름의 행이 두 뷰를 합쳐 둘 이상이면(겹쳐 쓴 루틴, 같은 이름의 프로시저와 UDF) 지우기와
    원본 모두 "Cannot tell routine …" 오류다. 고르지 못한 루틴을 다른 루틴의 글로 대신하지 않는다.
- 확인(시험 코드가 빌드한 제품 번들의 `GenericMetaModel`·`NetezzaMetaModel`·`GenericProcedureManager`를 부름. 세션은 가짜이고, 가짜 카탈로그가
  SQL의 조건대로 두 뷰의 행을 돌려준다. 고치기 전은 `a0e3b67fad`의 `NetezzaMetaModel`을 같은 시험 코드에 씀):
  - 목록: getFunctions가 `AbstractMethodError`인 드라이버에서 `PROCEDURE_TYPE` 2(`procedureReturnsResult`)인 행은 `FUNCTION`, 1·0은 `PROCEDURE`,
    7은 `UNKNOWN`. getFunctions가 있는 드라이버에서는 2도 `PROCEDURE`.
  - `_V_PROCEDURE` 행 `P_RET(INTEGER)`를 `FUNCTION`으로 둔 루틴: 고치기 전 지우기 "Routine 'DB1.S1.P_RET' no longer exists", 고친 뒤
    `DROP PROCEDURE DB1.S1.P_RET(INTEGER)`. `UNKNOWN`으로 둔 루틴: 고치기 전 `DROP UNKNOWN DB1.S1.P_RET(INTEGER)`, 고친 뒤 `DROP PROCEDURE …`.
    `PROCEDURE`로 둔 루틴과 세 경우의 원본은 전후 같다.
  - `_V_FUNCTION` 행 `F_UDF(INTEGER, CHARACTER VARYING(ANY))`를 `PROCEDURE`로 둔 루틴: 고치기 전 지우기 "no longer exists", 고친 뒤
    `DROP FUNCTION DB1.S1.F_UDF(INTEGER, CHARACTER VARYING(ANY))`. `FUNCTION`으로 둔 루틴의 지우기는 전후 같다. 원본은 고치기 전
    "-- Netezza procedure source not found", 고친 뒤 "-- Source code not available".
  - 같은 이름의 `_V_PROCEDURE` 행 `X_BOTH(INTEGER)`와 `_V_FUNCTION` 행 `X_BOTH(DATE)`, 목록에 하나: 고치기 전 `FUNCTION`이면
    `DROP FUNCTION DB1.S1.X_BOTH(DATE)`이고 원본은 프로시저의 것, `PROCEDURE`이면 `DROP PROCEDURE DB1.S1.X_BOTH(INTEGER)`. 고친 뒤 둘 다 지우기와
    원본이 "Cannot tell routine …" 오류.
  - 겹쳐 쓴 `P_OV` 두 행, 행이 없는 루틴, 인수 목록이 없는 서명은 전후 같다(오류, "no longer exists"와 "not found" 주석, 인수 읽기 오류).
- 확인하지 못한 것: Netezza 시험 서버와 드라이버가 없다. 드라이버(`org.netezza.Driver`)의 getProcedures가 어느 뷰의 루틴을 내는지(UDF도 내는지),
  `PROCEDURE_TYPE`이 무엇인지, getFunctions가 있는지는 서버로 보지 못했다(IBM의 드라이버 기능 목록 예시는 JDBC 3.0을 말한다). 그래서 실제
  연결에서 종류가 어긋나는지는 확인하지 못했고, 고친 길은 목록의 종류와 상관없이 같은 글을 낸다. `_V_FUNCTION`의 `FUNCTION`·`SCHEMA`·
  `FUNCTIONSIGNATURE` 열 이름(결함 657에서 정함)도 서버로 보지 못했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Netezza 루틴의 지우기
  (Delete와 그 미리 보기 글), 루틴 DDL 탭과 그 글을 쓰는 곳(Generate SQL, Schema Compare의 루틴 비교).

## TXT 내보내기의 LOB 칸 (2026-12-21, 결함 669)

결함 668의 검토에서 찾은 것(`chromite/defect-669-txt-lob-cells`). TXT 내보내기(`DataExporterTXT`)에서 LOB 칸만 다른 칸과 다른 규칙으로 쓰였다.

- 최대 열 길이 0(제한 없음)에서 열 너비가 0이 됨: 열 너비는 한 묶음(기본 200행)을 쓰기 전에 각 칸의 길이로 정하고, 쓰는 중에 칸이 그보다
  길면 `writeRow`가 `Math.min(실제 길이, 최대 열 길이)`로 늘렸다. 최대 길이가 0이면 이 값이 0이어서 그 열의 너비가 0이 되고, 뒤 행들은 그 열을
  채우지 않아 열이 어긋났다. 쓰기 전 길이보다 실제로 긴 칸은 이진 LOB이다(쓰기 전 길이는 `DBDContent.getContentLength`, 실제는 읽은 내용의
  길이이며, 길이를 미리 알 수 없으면 0으로 센다). 고친 것: 최대 길이가 있을 때만 그 길이로 막고, 없으면 실제 길이로 늘린다(`writeQueue`와 같은 규칙).
- LOB 글의 줄바꿈: 다른 글 칸은 `CommonUtils.getSingleLineString`으로 한 줄로 바꾸는데(LF는 `¶`, CR은 지움, 탭과 NUL은 공백), LOB 글은 그대로
  써서 줄바꿈이 든 CLOB이 표의 행을 여러 줄로 나눴다. 고친 것: `stringifyContent`가 읽은 조각마다 같은 바꾸기를 한 뒤 따옴표를 `\"`로 쓴다.
  바꾸기는 한 글자를 한 글자로 바꾸거나 지우므로 조각 경계와 관계없이 전체를 바꾼 것과 같고, 최대 길이는 바꾼 글로 잰다. 그래서 바꾼 글은
  자르는 곳에 걸려도 갈라지지 않는다. 결함 668의 규칙(넘침 표시와 닫는 따옴표까지 최대 길이 안, 두 반쪽 문자를 가르지 않음, 이스케이프를
  가르지 않음)은 그대로이고, 표시가 들어가지 않는 짧은 최대 길이(21 이하)도 같은 자르기(`cutEnd`)를 써서 `\"`의 `\`만 남기지 않는다(전에는
  `"gggggggg\`처럼 남았다).
- 값이 없는 LOB: 다른 null 칸은 "Show NULLs" 설정(`showNulls`)이 켜져 있을 때만 `[NULL]`이고 아니면 빈 칸인데, LOB은 내용이 없으면 설정과
  관계없이 `[NULL]`을 썼다. 또 SQL NULL을 빈 내용으로 돌려주는 LOB(`JDBCContentChars`, `JDBCContentBytes`)은 `""`나 `[BLOB[]]`로 쓰였다.
  고친 것: LOB도 내용을 읽기 전에 null인지(`DBUtils.isNullValue`) 보고, null이거나 내용이 없으면 다른 null 칸과 같은 값(`getNullString`)을
  최대 길이로 잘라 쓴다(이진 LOB 열의 `[NULL]`도 이제 잘린다).
- 같은 원인의 다른 곳: 다른 글 형식 내보내기에는 최대 열 길이와 이 표 너비 계산이 없다. 이진 LOB은 LOB 인코딩이 Hex나 Base64면 쓴 글이
  바이트 수와 길이가 다른데 열 너비를 바이트 수로 셌다(결함 673에서 고침, 아래 "TXT 내보내기의 이진 LOB 열 너비와 LOB 글의 역슬래시").
- 확인(빌드한 번들의 `DataExporterTXT`와 `564952cc41`의 클래스, 같은 시험 코드, 서버·앱 실행 없음): SQLite(내장 드라이버 `sqlite-jdbc`) 파일의
  TEXT·BLOB 열을 읽어 실제 `JDBCContentChars`·`JDBCContentBytes`·`JDBCContentCLOB`으로 내보냈고, 길이를 미리 알 수 없는 이진 LOB과 내용이 없는
  LOB은 가짜 내용 객체로 만들었다.
  - 최대 0, 첫 행이 길이를 미리 알 수 없는 10바이트 BLOB: 고치기 전은 둘째·셋째 행의 열이 채워지지 않아 행 길이가 25, 17, 19자였고, 고친 뒤는
    세 행 모두 25자로 맞았다. 최대 100은 전후 같다.
  - 줄바꿈이 든 글 10행: 고치기 전은 최대 100에서 19줄, 10에서 15줄, 0에서 19줄로 행이 나뉘었고(최대 100에서 CR이 넘침 표시 앞에 남은 행도
    있음), 고친 뒤는 모두 10줄이다. 최대 100에서 78자째의 LF·CRLF는 `¶`로 남고, CRLF 뒤 이모지가 자르는 곳에 걸린 값과 LF 뒤 따옴표가 걸린 값은
    99자로 쌍과 `\`를 남기지 않는다. 최대 10에서 `"gggggggg\`는 `"gggggggg`(9자), CRLF 뒤 이모지가 걸린 값은 `"mmmmmmm¶`(9자)다. 모든 칸에
    반쪽이 없다.
  - 값이 없는 LOB(SQL NULL인 글·이진 값, null CLOB, 내용이 없는 LOB): 고치기 전은 설정과 관계없이 `""`, `[BLOB[]]`, `[NULL]`이었고, 고친 뒤는
    설정이 꺼져 있으면 빈 칸, 켜져 있으면 `[NULL]`(최대 4에서 `[NUL`)이다.
- 확인하지 못한 것: 앱의 데이터 옮기기 마법사로 내보내지 않았다(같은 클래스를 시험 코드가 불렀다). 길이를 미리 알 수 없는 이진 LOB을 주는 실제
  드라이버로 확인하지 않았다. 일반 값의 null 칸은 열 정보 객체가 필요해 시험 코드로 내보내지 않았고 코드(`getCellString`)로만 확인했다. 회귀
  테스트는 실행하지 않았다. 영향받을 수 있는 기능: TXT 내보내기(LOB 열, null 칸, 최대 열 길이 0의 열 너비).

## Mimer 모듈 안의 루틴 지우기 (2026-12-21, 결함 670)

작업 667의 검토에서 찾은 것(`chromite/defect-670-mimer-module-routine-delete`). 개체 탐색기에서 Mimer 모듈 안의 루틴(Schema ▸ Modules ▸ 모듈 ▸
Procedures/Functions ▸ 루틴, `MimerModuleRoutine`)에 Delete가 나오고 쓸 수 있었다.

- 근본 원인: `MimerModuleRoutine`은 `GenericProcedure`를 이어받는데, 이 클래스에 등록된 객체 관리자가 없었다. 관리자 등록
  (`ObjectManagerRegistry.getEntityManager`)은 클래스에 정확히 맞는 관리자를 먼저 찾고, 없으면 상위 클래스·인터페이스에 등록된 관리자를 쓴다.
  그래서 ext.generic의 `GenericProcedureManager`(`GenericProcedure`에 등록)가 적용되어 `canDeleteObject`가 참이었고, 개체 탐색기의 Delete
  (`ExplorerObjectCommands.appliesDelete`·`canDelete`)가 보이고 켜졌다. 지우기 글은 `"DROP " + getProcedureDropTarget`이고, Mimer 메타 모델은
  `supportsOverloadedProcedureNames`가 참이라 `DROP FUNCTION|PROCEDURE "스키마"."이름"(인수 형식)`으로 모듈의 루틴 하나를 가리킨다. 지운 뒤
  캐시 정리(`GenericProcedureManager.getObjectsCache`)도 모듈의 루틴 캐시가 아니라 스키마의 루틴 캐시를 고친다(루틴의 컨테이너가 스키마).
- Mimer SQL 문서: 저장 프로시저 장 "Modules"에 모듈의 루틴은 모듈을 만들 때 선언하고, 모듈을 만든 뒤에는 루틴을 모듈에 더하거나 뺄 수 없으며,
  모듈을 지우면 그 루틴이 모두 지워진다고 적혀 있다. `DROP` 문 설명도 모듈을 지우면 모듈의 루틴이 함께 지워진다고 한다. 루틴 하나의 DROP에
  서버가 내는 오류는 서버가 없어 보지 못했다.
- 고친 것(ext.mimer): `MimerModuleRoutine`에 정확히 맞는 관리자 `MimerModuleRoutineManager`를 등록했다(`plugin.xml`). 만들기·편집·이름 바꾸기를
  하지 않는 관리자(`AbstractObjectManager`)라 Delete가 해당하지 않아 메뉴에 나오지 않는다. 같은 방식이 Altibase 큐의 내부 시퀀스
  (`AltibaseQueueSequenceManager`)에 있다. 모듈 지우기(`MimerModuleManager`, `DROP MODULE`)와 따로 만든 루틴(`MimerProcedure`,
  `MimerProcedureManager`의 `DROP SPECIFIC …`)은 그대로다. ext.generic은 고치지 않았다.
- 같은 원인의 다른 곳: 빌드한 번들의 관리자 등록 257개로 Mimer 모델 클래스를 모두 찾아보니, 다른 번들의 관리자를 상위 클래스로 받는 것은 이
  루틴 말고 `MimerTableConstraint`(ext.generic `GenericPrimaryKeyManager`)뿐이다. 이것은 테이블 제약 조건의 `ALTER TABLE … ADD/DROP CONSTRAINT`라
  이 결함과 다르다(고치지 않음).
- 주석: `MimerModuleRoutine`의 클래스 주석을 새 관리자에 맞췄다. `MimerModule`과 `MimerProcedure`의 클래스 주석이 지운 SWT 소스 탭
  (`GenericSourceViewEditor`, `MimerModuleSourceViewEditor`)이 `DBSObjectWithScript`를 보고 편집 가능하게 연다고 적은 것을 지금의 Swing 동작으로
  고쳤다. Swing에서 `DBSObjectWithScript`를 읽는 곳은 없다. Modify와 Script as ▸ ALTER To는 프로시저·함수·뷰·트리거·패키지에만 해당하고
  편집 가능한 `objectDefinitionText` 속성과 객체 편집기가 있어야 한다(`SourceScripts.appliesModify`). 그래서 따로 만든 루틴에는 해당하고
  모듈에는 해당하지 않는다.
- 확인(빌드한 번들, 서버·앱 실행 없음): 빌드한 제품의 모든 번들 `plugin.xml`에서 관리자 등록을 읽어 실제 `ObjectManagerRegistry`를 만들고
  (OSGi 대신 같은 클래스 경로에서 클래스를 읽음), 실제 `ExplorerObjectCommands.appliesDelete`·`canDelete`를 불렀다. 고치기 전(`60511f8a98`의 Mimer
  `plugin.xml`)은 모듈 루틴의 관리자가 `GenericProcedureManager`이고 Delete가 보이고 켜졌다. 고친 뒤는 관리자가 `MimerModuleRoutineManager`, 만들기
  관리자가 없고 Delete가 보이지 않는다. 따로 만든 루틴(`MimerProcedureManager`)과 모듈(`MimerModuleManager`)은 전후 모두 Delete가 보이고 켜진다.
  고치기 전 지우기 글의 형태(`DROP FUNCTION "S1"."F"(INTEGER)`)는 Mimer 메타 모델의 `getProcedureDropTarget`에 서명을 넣어 보았다.
- 확인하지 못한 것: Mimer 서버와 드라이버가 없어 앱에서 모듈 루틴의 메뉴를 열어 보지 못했고, 루틴 하나의 DROP에 서버가 내는 오류와 모듈 지우기를
  실행해 보지 못했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Mimer 모듈 루틴의 개체 탐색기 메뉴(Delete가 없어짐, 이름 바꾸기·속성
  편집은 전에도 없었다), Schema Compare가 모듈 루틴을 지우는 경우(관리자가 없으면 "지울 수 없음" 주석을 쓴다).

## 일반 모델 루틴 지우기의 종류 (2026-12-21, 결함 671)

결함 665에서 코드로 본 것(`chromite/defect-671-generic-drop-routine-kind`). 일반 메타 모델의 지우기 글은 목록이 준 루틴 종류의 이름을 그대로
DROP 낱말로 썼다(`GenericMetaModel.getProcedureDropTarget`·`getNamedProcedureDropTarget`·`getSpecificProcedureDropTarget`의
`getProcedureType().name()`).

- 목록의 종류(`GenericMetaModel.loadProcedures`): getProcedures 행의 `PROCEDURE_TYPE`이 1(`procedureNoResult`)·0(`procedureResultUnknown`)이면
  PROCEDURE, 2(`procedureReturnsResult`)이면 getFunctions를 읽은 드라이버에서 PROCEDURE, 읽지 못한 드라이버(메타 모델의 `hasFunctionSupport`가
  거짓이거나 호출이 실패함, 예외는 모두 잡힘)에서 FUNCTION, JDBC 값(0~2) 밖이면 UNKNOWN이다.
  - UNKNOWN: 지우기 글이 `DROP UNKNOWN …`이었다. 이 종류는 일반 목록의 그 값 말고도 자기 목록이 카탈로그 값을 모를 때 둔다(GBase 8s
    `sysprocedures.isproc`이 `t`·`f`·`u` 밖, CUBRID `sp_type`이 PROCEDURE·FUNCTION 밖). 두 모델 모두 지우기는 일반 관리자의 길이다.
  - 결과를 내는 프로시저: getFunctions가 없는 드라이버에서는 함수 목록이 없어 getProcedures가 함수도 내고, 결과 값을 내는 루틴은 SQL에서
    함수다(ODBC `SQL_PT_FUNCTION`). 프로시저가 결과를 내는 서버(SQL Server·Sybase의 상태 값, Netezza의 RETURNS)에서는 프로시저가 함수 종류가
    되어 `DROP FUNCTION …`이 된다. Informix의 `CREATE PROCEDURE … RETURNING`은 서버가 함수로 등록한다(아래 "Informix 루틴의 종류").
- 이 길을 쓰는 데이터베이스(종류가 일반 목록에서 오고 지우기가 위 세 메서드를 거치는 것):
  - 일반 목록 + 기본 지우기: 기본 메타 모델(`GenericMetaModel`)을 쓰는 ext.generic 드라이버 항목, `indexed`, Db2 LUW (Old 8.x)
    (`Db2LuwLegacyMetaModel`), Db2 for i, Db2 for z/OS, Teradata. getFunctions가 없는 쪽은 getFunctions가 실패하는 드라이버(JDBC 3 드라이버는
    `AbstractMethodError`)다. 저장소의 드라이버 항목 가운데 어느 것이 그런 드라이버인지는 드라이버가 없어 보지 못했다(추정: 예전 JDBC 3 드라이버를
    쓰는 ext.generic 항목).
  - 자기 목록 + 기본 지우기: GBase 8s(목록이 `sysprocedures.isproc`을 읽음), CUBRID(UNKNOWN만 해당).
  - 일반 목록 + 자기 지우기: Informix(목록은 `hasFunctionSupport`가 거짓이라 getProcedures만 읽고, 지우기는 결함 675에서 `sysprocedures.isproc`으로
    종류를 정함).
  - 해당 없음: Netezza(결함 665에서 카탈로그 뷰로 종류를 정함), HSQLDB(`INFORMATION_SCHEMA.ROUTINES.ROUTINE_TYPE`, 모르는 값은 PROCEDURE),
    Mimer(자기 관리자, 목록은 PROCEDURE·FUNCTION만), 일반 SQL Server·Sybase(자기 관리자와 카탈로그 종류, 결함 558·562), Altibase 계열(자기 관리자,
    UNKNOWN은 TYPESET), 루틴 목록을 읽지 않는 모델(Doris, StarRocks, Databend, Greptime, Manticore, TiDB Lake, SQLite).
- 고친 것(ext.generic `GenericMetaModel`): DROP의 종류 낱말을 한 곳(`getProcedureDropKind`)에서 정하고 세 메서드가 모두 쓴다. UNKNOWN이면
  "Cannot tell whether routine 's.x' is a procedure or a function: the routine list gives it no kind" 오류로 지우기가 멈춘다(글이 미리 보기에
  나오지 않는다). Teradata 루틴 원본은 `SHOW` 뒤에 지우기 대상을 쓰므로 같은 오류다(전에는 `SHOW UNKNOWN …`).
  - `DROP PROCEDURE`로 쓰지 않은 까닭: 종류를 모르는 루틴에 어느 낱말을 쓰든 짐작이고, 프로시저와 함수가 같은 이름을 가질 수 있는 서버에서는
    고르지 않은 다른 루틴을 지울 수 있다(결함 665의 Netezza `X_BOTH`). 전의 `DROP UNKNOWN`은 서버가 늘 거절하는 글이라, 멈추게 해도 전에 되던
    지우기는 없다.
- 결과를 내는 프로시저의 종류는 일반 층에서 바꾸지 않았다.
  - 목록 규칙(결과 값이 있으면 함수)은 getFunctions가 없는 드라이버가 함수를 알려 주는 유일한 값이다. 이 규칙을 PROCEDURE로 바꾸면 그 드라이버의
    진짜 함수가 프로시저가 된다. 나뉜 폴더(`split-procedures-and-functions`)에서 함수 폴더를 떠나고, Execute Procedure(model.admin
    `ProcedureCallScript`)가 `SELECT f(…)` 대신 `CALL`을 쓰며, 지우기는 `DROP PROCEDURE`로 그 함수에서 실패한다. 틀리는 쪽이 옮겨갈 뿐이다.
  - 짐작한 종류의 지우기를 막으면 그 드라이버의 진짜 함수 지우기(지금 되는 것)가 모두 멈춘다.
  - 종류를 정할 수 있는 것은 서버 카탈로그다. 그래서 서버마다 자기 메타 모델이 카탈로그에서 읽는다. 자기 목록에서 읽거나(SQL Server 결함 558·562,
    GBase 8s `sysprocedures.isproc`), 목록은 일반 목록으로 두고 지우기(`getProcedureDropTarget` 재정의)에서만 읽는다(Netezza 결함 665, Informix
    결함 675, 아래 "Informix 루틴의 종류"). `getProcedureDropKind`는 목록의 종류를 쓰는 지우기에만 쓰인다.
- 확인(시험 코드가 빌드한 제품 번들의 `GenericMetaModel.loadProcedures`와 `GenericProcedureManager` 지우기 명령, Teradata `getProcedureDDL`을 부름.
  세션은 가짜이고, 가짜 카탈로그가 `sysprocedures`·`_V_PROCEDURE` 행을 돌려준다. 고치기 전은 `f9fd2718d9`의 `GenericMetaModel`을 같은 시험 코드에 씀):
  - 목록(전후 같음): getFunctions가 `AbstractMethodError`인 드라이버에서 `PROCEDURE_TYPE` 2는 FUNCTION, 1·0은 PROCEDURE, 7은 UNKNOWN.
    getFunctions가 있는 드라이버에서는 2도 PROCEDURE.
  - UNKNOWN 루틴 `S1.X`: 고치기 전 기본 모델·Db2 for z/OS·Teradata `DROP UNKNOWN S1.X`, Db2 LUW (Old 8.x)·Db2 for i·HSQLDB는 겹쳐 쓴 루틴이면
    `DROP SPECIFIC UNKNOWN S1.X_00002`, Informix·GBase 8s `DROP UNKNOWN S1.X(integer)`, Teradata 원본 `SHOW UNKNOWN S1.X`. 고친 뒤 모두 위 오류이고,
    Informix·GBase 8s는 카탈로그를 읽기 전에 멈춘다.
  - PROCEDURE·FUNCTION 루틴의 글(이름, `SPECIFIC`, 인수 목록, Teradata `SHOW`)과 Netezza의 글(어느 종류로 두어도 `_V_PROCEDURE` 행의
    `DROP PROCEDURE DB1.S1.X(INTEGER)`)은 전후 같다.
- 확인하지 못한 것: 서버와 드라이버가 없다. 어느 드라이버가 `PROCEDURE_TYPE`에 0~2 밖의 값을 주는지, Informix 드라이버가 어떤 값을 주는지는
  보지 못했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 위 데이터베이스의 루틴 지우기(Delete와 그 미리 보기 글, Script as ▸ DROP
  To, Schema Compare의 지우기 글)와 Teradata 루틴 DDL 탭. 종류를 아는 루틴의 글은 바뀌지 않는다.

## GBase 8s 루틴 목록의 닫지 않은 문장 (2026-12-21, 결함 672)

결함 666의 검토에서 찾은 것(`chromite/defect-672-gbase-load-procedures-close`).

- 원인(`GBase8sMetaModel.loadProcedures`, `492ecfb277` 기준 `:369-382`): `sysprocedures`를 읽는 문장과 결과 집합을 지역 변수로 열고 어디서도
  닫지 않았다. 메타 세션을 닫아도 그 문장은 닫히지 않는다(`JDBCConnectionImpl.close`는 경고 확인과 종료 표시만 한다). 그래서 목록을 읽을 때마다
  문장 하나가 메타 연결에 열린 채 남았고, 실행이나 읽기가 실패해도 같았다.
- 고친 것(ext.gbase8s): 같은 문장과 결과 집합을 try-with-resources로 연다(같은 파일의 `loadTriggers`, `hasReadDefaultStr`, Dameng 메타 모델의
  `loadProcedures`와 같은 모양). 질의와 목록에 두는 루틴은 그대로다.
- 같은 번들의 다른 곳: 문장을 여는 곳을 모두 보았다. `loadTriggers`, `hasReadDefaultStr`, `sysprocedures` 행 읽기(`readSysProcedureRows`, 원본과 DROP),
  `GBase8sUtils.getSource`(루틴·트리거·뷰 원본)는 try-with-resources로 닫는다. `prepare…LoadStatement` 다섯(테이블, 열, 제약 조건, 트리거,
  시노님)은 문장을 돌려주고, 부르는 캐시(`JDBCObjectCache`, `JDBCCompositeCache`, `JDBCStructCache`, `JDBCObjectLookupCache`,
  `JDBCObjectWithParentCache`)가 try-with-resources나 `finally`에서 닫는다. 고친 곳은 이 하나다.
- 확인(빌드한 번들의 `GBase8sMetaModel`과 `492ecfb277`의 클래스, 같은 시험 코드, 서버·앱 실행 없음): 가짜 메타 세션이 `sysprocedures` 세 행을
  돌려주고 세션·문장·결과 집합을 열고 닫은 수를 센다. 고치기 전은 네 경우(끝까지 읽기, 첫 행 뒤 취소, 실행 실패, 둘째 행 읽기 실패) 모두 세션만
  닫히고 문장과 결과 집합은 열려 있었다. 고친 뒤는 네 경우 모두 결과 집합, 문장, 세션 차례로 닫힌다. 목록에 둔 루틴 수(3, 1, 0, 1)와 오류는
  전후 같다.
- 확인하지 못한 것: GBase 8s 시험 서버와 드라이버가 없어 실제 연결에서 열린 문장 수를 보지 못했다. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: GBase 8s 연결의 루틴 목록(탐색기, 루틴을 찾는 곳).

## TXT 내보내기의 이진 LOB 열 너비와 LOB 글의 역슬래시 (2026-12-21, 결함 673)

결함 669의 검토에서 찾은 것(`chromite/defect-673-txt-binary-lob-width`). TXT 내보내기(`DataExporterTXT`)는 한 묶음(`batchSize`, 기본이자 최소
200행)의 모든 칸 길이로 열 너비를 정한 뒤 그 묶음의 행을 쓴다.

- 이진 LOB 열의 너비: 이진 LOB 칸(내용 형식이 `text`가 아닌 값)의 길이를 `[BLOB[`, 바이트 수, `]]`로 셌다(`CellContentValue.getTextLength`의
  `getContentLength`, 쓴 뒤 돌려주는 길이도 바이트 수). 실제로 쓰는 글은 내보내기 설정의 LOB 인코딩이 정한다(`StreamTransferConsumer`의 사이트):
  Hex는 `0x`와 바이트마다 2자, Base64는 3바이트마다 4자, Native는 방언의 이진 형식(기본 방언은 `0x`와 바이트마다 2자), Binary(기본값)는 내용의
  문자 집합으로 바꾼 글을 JSON 이스케이프한 것이라 여러 바이트 글자는 바이트 수보다 짧고 이스케이프는 길다. 그래서 네 인코딩 모두 열이 어긋났다.
- 묶음 중간에 늘어난 너비: 쓰는 중에 미리 잰 너비보다 긴 칸을 만나면 `writeRow`가 그 열의 너비를 늘렸지만, 같은 묶음에서 앞서 쓴 행은 좁은
  너비로 남았다. 미리 잰 길이와 쓴 글의 길이가 다른 칸은 이진 LOB뿐이었다(다른 칸은 미리 만든 글이다). 근본 원인은 위와 같다.
- 고친 것:
  - 사이트에 `writeBinaryText(cs, Writer)`를 두고(`IStreamDataExporterSite`), 이진 데이터를 LOB 인코딩의 글로 바꾸는 부분을 `writeBinaryData`에서
    이 메서드로 나눴다. `writeBinaryData`는 글 형식에서 전처럼 사이트를 비운 뒤 이 메서드로 내보내기 Writer에 쓰므로 다른 내보내기의 출력은 같다.
  - TXT는 열 너비를 정할 때 이진 LOB 칸마다 같은 글을 길이만 세는 Writer(`TextLengthWriter`)에 한 번 써서 길이를 재고, 실제로 쓸 때는 같은
    Writer가 글을 내보내기 Writer로 넘기며 센다. 그래서 한 묶음의 모든 행이 쓰기 전에 정한 최종 너비로 쓰인다. 길이를 미리 알 수 없는
    LOB(`getContentLength` 실패, 전에는 0으로 셈)도 같다. 쓰는 중에 너비를 늘리던 `writeRow`의 분기는 닿을 일이 없어 지웠다.
  - 비용: 이진 LOB의 내용을 두 번 읽는다. 내용 값은 처음 읽을 때 내용을 메모리(`content.memory.maxsize`, 기본 10000바이트 미만)나 임시 파일에
    두고 다음부터 그것을 돌려주므로(`JDBCContentBLOB`, `OracleContentBFILE` 등의 `getContents`) 서버에서 다시 읽지 않는다. 한 묶음의 이진 LOB
    내용은 그 묶음을 다 쓸 때까지 함께 남는다(전에는 한 칸씩 읽고 놓았다). 큰 내용은 임시 파일이다.
  - 묶음 사이: 앞 묶음은 이미 쓰였으므로 뒤 묶음의 더 긴 값은 뒤 묶음의 너비만 늘린다(전과 같다). 모든 묶음을 같게 하려면 내보내기 전체를
    메모리나 임시 파일에 두어야 하므로 묶음 설계("Batch size" 설정)를 그대로 두었다.
  - 최대 열 길이가 있으면 너비는 그 길이에서 멈추고, 그보다 긴 이진 LOB의 글은 전처럼 자르지 않고 모두 쓴다(결함 668: 부호화한 글을 자르면
    값을 되살릴 수 없다). 그런 칸이 있는 행만 뒤 열이 밀린다.
- LOB 글의 역슬래시: `stringifyContent`가 따옴표만 `\"`로 쓰고 역슬래시는 그대로 썼다. 그래서 `\`로 끝나는 글은 닫는 따옴표와 붙어
  `"abc\"`(닫는 따옴표가 이스케이프한 따옴표로 읽힘), `a\"b`는 `"a\\"b"`(`\\` 뒤의 따옴표에서 글이 끝난 것으로 읽힘)로 쓰였고, 자르기(`cutEnd`)는
  `\"`만 보아서 원래 글의 역슬래시가 넘침 표시 앞에 홀로 남기도 했다. 고친 것: 역슬래시도 따옴표처럼 `\\`로 쓴다. `cutEnd`는 자르는 곳 바로
  앞의 이어진 역슬래시를 세어 홀수면 한 자 앞에서 자른다. 여는 따옴표 뒤의 역슬래시는 모두 이스케이프(`\\`, `\"`)의 앞이나 뒤이므로 이어진
  역슬래시는 처음부터 둘씩 짝을 이루고, 홀수면 마지막 하나가 자르는 곳에서 갈라질 이스케이프의 앞이다. 두 반쪽 문자를 가르지 않는 규칙
  (`characterEnd`), 최대 길이, 넘침 표시와 닫는 따옴표는 결함 668·669 그대로다.
- 같은 원인의 다른 곳: 칸을 채워 열을 맞추는 글 형식은 TXT뿐이다(Markdown 표는 채우지 않는다). LOB 글을 따옴표로 감싸 이스케이프하는 곳도
  TXT뿐이다. 이진 LOB의 Binary 인코딩은 JSON 이스케이프라 이미 역슬래시를 `\\`로 쓴다. `writeBinaryText`를 구현한 사이트는 데이터 옮기기의
  사이트이고, 결과 표의 XLSX 내보내기 사이트(`ResultSetExport`, ui.swing)는 이진 데이터를 쓰지 않아 인터페이스의 기본 구현(지원하지 않음)을 쓴다.
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 `DataExporterTXT`와 `StreamTransferConsumer`의 실제 사이트(리플렉션)를 LOB 인코딩마다
  불렀다. SQLite(내장 드라이버 `sqlite-jdbc`) 파일의 BLOB·TEXT 값을 `JDBCContentBytes`·`JDBCContentChars`로 내보냈고, 길이를 미리 알 수 없는
  이진 LOB은 가짜 내용 객체로 만들었다. 고치기 전은 `492ecfb277`의 `DataExporterTXT`다.
  - 이진 LOB 7행(2·10·4바이트, UTF-8 한글 12바이트, 이스케이프되는 6바이트, 16바이트, 길이를 모르는 10바이트)과 글 열: 최대 0과 100에서
    고치기 전은 네 인코딩 모두 행마다 구분선 위치가 달랐다(행 길이 Hex·Native 35~49자, Base64 33~39자, Binary 23~55자). 고친 뒤는 모든 행이
    같다(Hex·Native 49자, Base64 39자, Binary 55자). 최대 20에서 고친 뒤는 20자 이하의 칸이 모두 20자 너비로 맞고 20자보다 긴 이진 글이 있는
    행만 길다(위 결함 668 규칙). 고치기 전은 20자 이하의 칸도 어긋났다.
  - 201행(묶음 200행)의 글 열에서 201째 값만 길면 첫 묶음은 좁고 둘째 묶음만 넓다(전후 같다, 묶음 설계).
  - 역슬래시가 든 글 11개를 최대 100, 10, 0으로: 고치기 전은 `"abc\"`, `"a\\"b"`, `"\"`, 넘침 표시 앞에 홀로 남은 `\`가 있었다. 고친 뒤는 모든
    칸을 이 이스케이프 규칙으로 읽으면 원래 글이나 그 앞부분이다. `\\`가 자르는 곳에 걸린 값은 그 앞에서(최대 100에서 99자, 최대 10에서
    `"gggggggg` 9자), 걸리지 않은 값은 그대로(100자, `"ggggggg\\` 10자) 잘린다. `\\` 뒤에 이모지가 걸린 값도 쌍을 남기지 않는다.
- 확인하지 못한 것: 앱의 데이터 옮기기 마법사로 내보내지 않았다(같은 클래스를 시험 코드가 불렀다). 서버 드라이버의 LOB 값(`JDBCContentBLOB`,
  임시 파일 내용)은 쓰지 않았고 두 번 읽기는 코드로만 확인했다. Native 인코딩은 기본 방언의 형식만 확인했다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: TXT 내보내기(이진 LOB 열의 너비, 역슬래시가 든 글 LOB), 다른 글 형식 내보내기의 이진 LOB 값(같은 인코딩 코드를 나눔).

## TXT 내보내기의 이진 LOB을 읽는 때 (2026-12-28, 작업 1005)

- 증상: Oracle의 `BLOB` 열이 있는 테이블을 TXT로 내보내면 `ORA-17008`(접속을 해제했습니다)로 실패하고 파일이 남지 않았다. 행 수와 관계없다. 원본의 "새 연결 열기"(기본)를 끄면 되었다.
- 원인: `DataExporterTXT`는 열 너비를 정하려고 200행까지 모았다가 쓴다. 글 LOB은 행을 받을 때 읽었지만 이진 LOB은 모은 행을 쓸 때 읽었다. 마지막 묶음은 `exportFooter`에서 쓰는데, 그때는
  원본이 자기 연결을 닫은 뒤다(`DataTransferJob`).
- 고침: 이진 LOB도 행을 받을 때 읽는다(`exportRow`의 `getContents`). 내용은 전처럼 값의 메모리(`content.memory.maxsize` 미만)나 임시 파일에 남아 묶음을 쓸 때 거기서 다시 읽으므로,
  한 묶음이 쓰는 메모리는 같다. 실패하거나 취소한 내보내기는 쓰지 못한 행의 임시 파일을 `dispose`에서 지운다.
- 연결을 늦게 닫는 것으로는 고치지 않았다: 다른 형식은 모두 행을 받을 때 쓴다.
- 다른 형식과 DB: CSV, JSON, HTML, XML, SQL, Markdown, DbUnit, Source code, XLSX는 Oracle에서도 되었다. PostgreSQL(`bytea`, `oid`), SQL Server(`varbinary(max)`, `image`), MySQL·MariaDB(`LONGBLOB`), SQLite는
  TXT도 되었다: 그 드라이버의 값은 행을 읽을 때 메모리에 있다.
- 확인: 마법사와 저장된 작업이 함께 쓰는 `DTTaskHandlerTransfer`로 4행과 250행(120,000바이트 값, NULL 포함)을 새 연결과 있던 연결로 내보냈다.

## 내보내기가 LOB 값을 놓는 때 (2026-12-28, 작업 1016)

- 증상: `content.memory.maxsize`(10,000바이트) 이상인 LOB 값마다 임시 파일이 하나씩 남았다. 앱을 끝낼 때까지 디스크를 차지한다.
  - LOB을 "파일로 저장"할 때의 이진 값.
  - 내보내지 않기로 한 `CLOB` 열. 글 LOB은 행을 읽을 때 미리 읽는다(`content.cache.clob`, 기본 켜짐).
  - 행을 쓰다 실패하거나 파일로 저장하다 취소한 내보내기.
- 증상: 다른 열의 LOB 값을 그대로 쓰는 가상 열은 알림 없이 NULL이나 빈 칸으로 나갔다. 형식은 칸을 쓰고 그 값을 놓는데, 두 열의 값이 같은 객체다. 메모리에 있는 값(PostgreSQL `bytea`, SQLite)은 놓아도 남아서 맞게 나갔다.
- 원인: 값을 놓는 것은 형식(`DataExporter…`)뿐이었고, `StreamTransferConsumer`가 형식에 넘기지 않은 값은 아무도 놓지 않았다.
- 고침:
  - `StreamTransferConsumer.fetchRow`는 행에서 읽은 LOB 값을 모아 두고, 형식에 넘기지 않은 값을 행을 쓴 뒤에 놓는다. 행이 실패하면 모두 놓는다. 넘긴 값은 전처럼 형식이 놓는다: TXT는 여러 행을 모아 나중에 쓴다.
  - 한 행의 두 열이 같은 값이면 둘째 열에는 사본(`cloneValue`)을 넘긴다.
  - SQL 형식은 쓰지 않는 열(생성된 열, 가상 열)의 값도 놓는다.
- 결과 표의 값: 로컬 결과 집합(`DBCResultSet.FEATURE_NAME_LOCAL`)의 값은 그것을 채운 쪽의 것이라 놓지 않는다(`DTUtils.closeContents`). TXT와 XLSX 형식만 놓고 있어서 함께 고쳤다(XLSX는 작업 1024). "가져온 행 내보내기"는 DB에서
  읽어야 하는 LOB 값 객체를 넘기지 않으므로(`ResultSetFetchedRows`) 앱에서 드러난 적은 없다.
- 확인: Oracle(`BLOB`, `CLOB`)과, 값이 메모리에 있는 PostgreSQL, SQLite.

## Informix 루틴의 종류 (2026-12-21, 결함 675)

결함 671 검토에서 코드로 본 것(`chromite/defect-675-informix-routine-kind`). Informix 루틴 지우기는 결함 657부터 `sysprocedures` 행의 인수 형식
(`paramtypes`)으로 루틴 하나를 가리키지만, DROP 낱말(PROCEDURE·FUNCTION)은 목록이 준 종류였다.

- 근본 원인: Informix 메타 모델은 함수 목록을 읽지 않는다(`InformixMetaModel.hasFunctionSupport`가 거짓). 그래서 일반 목록
  (`GenericMetaModel.loadProcedures`)은 getProcedures 행의 `PROCEDURE_TYPE`으로 종류를 정하고, 2(`procedureReturnsResult`)이면 FUNCTION, 1·0이면
  PROCEDURE, 그 밖이면 UNKNOWN이다. 서버가 둔 종류는 드라이버의 값이 아니라 `sysprocedures.isproc`(`t` 프로시저, `f` 함수)이다. 드라이버의 값이
  `isproc`과 어긋나면 프로시저(`t`)에 `DROP FUNCTION`을 쓰고(문서는 DROP FUNCTION을 함수에만 말한다), 함수(`f`)에 `DROP PROCEDURE`를 쓴다
  (문서는 이것을 SPL 함수의 옛 호환으로만 허락한다). 종류를 모르는 목록 값(UNKNOWN)은 결함 671부터 지우기가 멈췄다.
- 서버의 규칙(Informix SQL 문서, 서버로 확인하지 못함): `sysprocedures.isproc`은 CHAR(1)로 `t` 프로시저, `f` 함수다. 값을 돌려주는 SPL
  루틴은 `CREATE PROCEDURE … RETURNING`으로 만들어도 함수로 등록된다(`isproc` `f`, 커뮤니티의 카탈로그 조회 예). DROP PROCEDURE는 프로시저를
  지우고, 옛 버전과의 호환으로 `CREATE PROCEDURE`가 만든 SPL 함수도 지운다. DROP FUNCTION은 함수를 지운다. 종류를 모르면 DROP ROUTINE을 쓰라고
  한다. 그래서 `isproc`이 맞는 낱말을 준다. `DROP ROUTINE`은 쓰지 않았다. 다른 서버와 같은 꼴(종류 낱말과 인수 목록)을 지키고, 카탈로그가 종류를
  알려 주기 때문이다.
- 고친 것(ext.informix `InformixMetaModel`, Netezza 결함 665와 같은 꼴):
  - `getProcedureDropTarget`: 루틴의 `sysprocedures` 행을 한 번에 `specificname, paramtypes::LVARCHAR, isproc`으로 읽고, 결함 657의 행 고르기
    (`getCatalogProcedureRow`: 특정 이름의 행, 특정 이름이 없으면 하나뿐인 행)로 정한 행의 `isproc`과 `paramtypes`로
    `DROP PROCEDURE·FUNCTION 스키마.이름(형식, …)`을 쓴다. 목록의 종류는 쓰지 않는다. 그래서 목록이 UNKNOWN으로 둔 루틴도 행의 종류로 지운다.
    전의 `getProcedureSignature` 재정의(인수 목록만 읽음)는 지웠다.
  - `isproc`이 `t`·`f` 밖이면 "Cannot tell whether routine 's1.r' is a procedure or a function: its sysprocedures row has isproc 'x'" 오류로
    멈춘다(결함 671처럼 짐작하지 않는다).
  - `readSysProcedureRows`: 행의 여러 열을 한 질의로 읽는다(종류와 인수 목록이 같은 행의 값). 루틴 원본(DDL 탭)은 전과 같이 같은 행 고르기로 정한
    행의 `procid`로 `sysprocbody`를 읽는다. 원본은 종류와 상관없어 바꾸지 않았다(질의 글도 같다).
- GBase 8s(ext.gbase8s): 바꿀 것이 없다. 자기 목록(`GBase8sMetaModel.loadProcedures`)이 `sysprocedures.isproc`으로 종류를 정하고(`t` PROCEDURE,
  `f` FUNCTION, 이 모델은 `hasFunctionSupport`가 참), 지우기와 원본은 목록이 둔 `procid`의 행을 읽으므로 DROP 낱말과 인수 목록이 같은 행에서 온다.
  `isproc` `u`는 PROCEDURE로 둔다. Informix 문서에 없는 값이라 맞는지 확인하지 못했다("남긴 것").
- 확인(시험 코드가 빌드한 제품 번들의 `GenericMetaModel.loadProcedures`와 `GenericProcedureManager` 지우기 명령, `InformixMetaModel.getProcedureDDL`을
  부름. 세션은 가짜이고, 가짜 `sysprocedures`가 질의가 고른 열을 돌려준다. 고치기 전은 `b706f38745`의 `InformixMetaModel`을 같은 시험 코드에 씀):
  - 목록(전후 같음): Informix 모델은 getFunctions를 부르지 않고, `PROCEDURE_TYPE` 1·0은 PROCEDURE, 2는 FUNCTION, 7은 UNKNOWN.
  - 하나뿐인 루틴 `r`(`integer`): `isproc` `t` 행을 FUNCTION으로 둔 루틴은 고치기 전 `DROP FUNCTION s1.r(integer)`, 고친 뒤
    `DROP PROCEDURE s1.r(integer)`. `f` 행을 PROCEDURE로 둔 루틴은 고치기 전 `DROP PROCEDURE …`, 고친 뒤 `DROP FUNCTION s1.r(integer)`. UNKNOWN으로 둔
    루틴은 고치기 전 "the routine list gives it no kind" 오류, 고친 뒤 행의 종류(`DROP PROCEDURE`·`DROP FUNCTION`). 종류가 맞는 루틴은 전후 같다.
  - `isproc` `x` 행: 고치기 전 목록의 종류대로 `DROP PROCEDURE·FUNCTION …`, 고친 뒤 위 오류.
  - 겹쳐 쓴 `o`(특정 이름 `sp_o_p` `t` `integer`, `sp_o_f` `f` `char(10)`): 고친 뒤 목록의 종류와 상관없이 `DROP PROCEDURE s1.o(integer)`,
    `DROP FUNCTION s1.o(char(10))`. 고치기 전은 목록의 종류대로였다.
  - 특정 이름이 없는 두 행("Cannot tell routine …"), 행이 없는 루틴("no longer exists"), 원본(`procid` 201·202의 글)은 전후 같다. 인수 없는
    프로시저를 FUNCTION으로 둔 루틴은 고치기 전 `DROP FUNCTION s1.z()`, 고친 뒤 `DROP PROCEDURE s1.z()`.
- 확인하지 못한 것: Informix 서버와 드라이버가 없다(로컬 저장소에도 없다). 드라이버가 getProcedures의 `PROCEDURE_TYPE`에 어떤 값을 주는지, 그래서
  실제 연결에서 목록의 종류가 `isproc`과 어긋나는지는 보지 못했다. 고친 길은 목록의 종류와 상관없이 같은 글을 낸다. 서버가 프로시저에 대한
  `DROP FUNCTION`을 거절하는지, `isproc` 값의 모양(끝 공백), `CREATE PROCEDURE … RETURNING`이 `f`가 되는 것은 문서와 커뮤니티 글로만 보았다. 회귀
  테스트는 실행하지 않았다. 영향받을 수 있는 기능: Informix 루틴의 지우기(Delete와 그 미리 보기 글, Script as ▸ DROP To, Schema Compare의 지우기 글).
  DDL 탭은 같은 질의를 같은 열로 보낸다.

## Mimer 모듈 만들기 (2026-12-21, 결함 674)

결함 670의 검토에서 찾은 것(`chromite/defect-674-mimer-module-create`). 검토는 코드를 읽고 Swing의 New Module…이 이름만 받고 빈 문장을
실행할 수 있다고 보았다.

- 실제 동작(빌드한 번들로 확인, 아래 "확인"): Mimer 스키마의 Modules 폴더에 개체 탐색기의 New Module…이 나온다(`NewObjectCommands.getTarget`이
  이름만 받는 대화상자 길). 이름을 넣으면 `NewObjectDialogs.setName`이 `The name of a new MimerModule cannot be set`으로 멈춘다(`MimerModule`이
  `DBPNamedObject2`가 아니다). 이름이 들어갔더라도 관리자의 CREATE 동작은 빈 글이었다(`MimerModule.getObjectDefinitionText`가 저장 안 된 모듈에
  `""`). 빈 글은 스크립트에서 빠지므로(`SQLUtils.generateScript`) 미리 보기 대신 "실행할 문장 없음" 알림이 된다. 빈 문장이 서버로 가지는 않았고,
  만들기가 늘 실패했다.
- 근본 원인: SWT에서는 Mimer UI 번들의 구성기(`263b8ddb45`의 `MimerModuleConfigurator`·`MimerCreateModulePage`)가 이름을 받고 루틴 하나짜리
  틀을 글로 넣은 뒤 소스 편집기를 열었다. 그 UI를 지운 뒤 Swing의 New …는 본문이 필요한 종류를 인터페이스(뷰·루틴·패키지 등,
  `NewObjectCommands.needsMoreThanName`)나 모델의 필수 속성 선언(`NewObjectDialogs.hasUnaskedRequiredValue`)으로 이름만 길에서 빼는데, 모듈은
  어느 쪽에도 들지 않았다(`DBSObject`만 구현하고 글 속성이 필수가 아님).
- 같은 원인의 다른 곳: Mimer `STATEMENT`(`MimerStatement`·`MimerStatementManager`)가 같은 모양이다(글 전체가 개체이고, 구성기가 머리말과 자리
  표시 본문을 넣었다). 빌드한 번들에서 Statements 폴더도 New Statement…가 나오고 같은 오류로 멈췄다. 함께 고쳤다. 다른 Mimer 종류는 "남긴 것".
- Swing에서 글로 정의되는 다른 개체: 루틴·뷰·트리거·패키지는 틀이 있는 방언(SQL Server, PostgreSQL, MySQL/MariaDB, Oracle, Altibase 계열)에서
  쿼리 창에 CREATE 틀을 열고(`SourceScripts.getNewKinds`·`getTemplateKind`), 그 밖의 방언(Mimer 포함)에는 New 항목이 없다. 모듈과 문장도 이와
  같게 했다. 관리자가 자리 표시 루틴이 든 틀을 바로 실행하는 길은 고르지 않았다: 사용자가 쓰지 않은 루틴이 서버에 생긴다. Mimer 틀을 쿼리 창에
  여는 길은 ui.swing을 고쳐야 한다(이 작업 범위 밖).
- 고친 것(ext.mimer):
  - `MimerModule.getObjectDefinitionText`·`MimerStatement.getObjectDefinitionText`를 `@Property(required = true)`로 선언했다. 이름만 길이 이
    선언을 보고 두 종류를 빼므로 Modules·Statements 폴더에 New 항목이 없다(Exasol CONNECTION의 연결 문자열과 같은 방법,
    [swing-create-objects.md](swing-create-objects.md)). 모듈과 문장은 쿼리 창에서 `CREATE MODULE`·`CREATE STATEMENT`로 만든다.
  - `MimerModuleManager`·`MimerStatementManager`는 글이 비면 CREATE와 다시 만들기(DROP + CREATE)를 `DBException`으로 거절한다. 빈 문장을 보내지
    않고, 다시 만들기에서 DROP만 실행되어 개체를 잃지 않게 한다. 지금 Swing에는 두 관리자로 만들거나 다시 만드는 명령이 없다(Modify는 모듈·문장에
    해당하지 않음, `SourceScripts.appliesModify`).
- 테이블 제약 조건: `MimerTableConstraint`는 ext.generic의 `GenericPrimaryKeyManager`를 상위 클래스로 받는다. 그 글은
  `ALTER TABLE 테이블 ADD CONSTRAINT "이름" PRIMARY KEY|UNIQUE (열, …)`, CHECK는 `ALTER TABLE 테이블 ADD CONSTRAINT "이름" CHECK (식)`, 지우기는
  `ALTER TABLE 테이블 DROP CONSTRAINT "이름"`이다(Mimer 방언에 옛 문법 매개변수가 없어 `CONSTRAINT 이름`이 앞에 온다). Mimer SQL 설명서의
  ALTER TABLE은 새 표 제약 조건을 CREATE TABLE의 표 제약 조건과 같이 쓰고, DROP CONSTRAINT의 CASCADE·RESTRICT는 생략하면 RESTRICT라고 적는다.
  CREATE TABLE은 표 제약 조건에 `CONSTRAINT 이름`을 붙일 수 있다고 적는다. 그래서 맞는 Mimer SQL로 보고 고치지 않았다. 설명서의 문법 그림과
  서버 실행으로는 확인하지 못했다(문법은 그림이고, 서버가 없다).
- 주석: 지운 SWT UI(구성기 대화상자, 소스 탭의 Save, `EditObjectDialog`의 창 제목, Type 콤보)를 적은 주석을 지금 동작으로 고치거나 지웠다.
  `MimerModule`(글 속성, 모듈 루틴 캐시), `MimerModuleManager`·`MimerStatementManager`(클래스), `MimerStatement`(생성자, 글 속성),
  `MimerProcedure`(만들기 대화상자, `DBSObjectWithType`, 글 속성), `MimerProcedureManager`(Type 콤보, 구성기), `MimerUdtMethod`(소스 탭, 그리고
  "등록된 관리자 없음": 지금은 `MimerUdtMethodManager`가 지우기를 맡는다).
- 확인(빌드한 번들, 서버·앱 실행 없음): 결함 670처럼 빌드한 제품의 모든 번들 `plugin.xml`에서 관리자 등록 257개를 읽어 실제
  `ObjectManagerRegistry`를 만들고, Mimer 스키마의 Modules·Statements 폴더(모의 객체)에 실제 `NewObjectCommands.getTarget`을 부른 뒤, 이름만 길의
  단계(관리자의 `createDatabaseObject`, `NewObjectDialogs.setName`, 관리자의 `addObjectCreateActions`)를 실제 클래스로 실행했다.
  - 고치기 전(`08cf791498` 빌드): 두 폴더 모두 이름만 길(DIALOG). `setName`이 `The name of a new MimerModule|MimerStatement cannot be set`.
    CREATE 동작은 길이 0의 빈 글.
  - 고친 뒤: 두 폴더 모두 New 항목이 없다(`hasUnaskedRequiredValue`가 참). 빈 글의 CREATE는 `The CREATE MODULE text of the module NEW_MODULE is
    empty`(문장은 `CREATE STATEMENT … statement NEW_STATEMENT …`)로 거절. 글을 넣으면 전후 모두 그 글 그대로 한 동작이다.
  - 다시 만들기의 거절은 코드로만 보았다(같은 도우미를 DROP보다 먼저 부름).
- 확인하지 못한 것: Mimer 서버와 드라이버가 없어 앱에서 폴더 메뉴를 열어 보지 못했고, `CREATE MODULE`·`CREATE STATEMENT`와 제약 조건 문장을
  서버에서 실행해 보지 못했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Mimer Modules·Statements 폴더의 개체 탐색기 메뉴(New 항목이
  없어짐), 모듈·문장의 속성 표(글 속성은 숨김이라 보이지 않음). 모듈·문장의 지우기와 주석 편집은 바꾸지 않았다.

## JDBC 캐시의 닫지 않은 문장 (2026-12-21, 결함 676)

작업 672의 검토에서 찾은 것(`chromite/defect-676-jdbc-cache-statement-close`). 고치기 전 기준 `origin/command` 08cf791498.

- 증상: 목록 문장을 연 뒤 문장을 닫는 블록에 들어가기 전에 예외가 나면 그 문장이 닫히지 않았다. 드라이버 쪽 커서와 쿼리 관리자의 열린 문장
  기록이 남는다. 예외는 전처럼 묻는 곳으로 나간다.
- 근본 원인과 고친 것(`com.seizia.chromite.model.jdbc`의 `impl.jdbc.cache`만):
  1. `JDBCObjectWithParentCache.loadObjects`(고치기 전 `JDBCObjectWithParentCache.java:212-213`): `prepareObjectsStatement`로 문장을 받은 뒤
     `setFetchSize`를 `try`/`finally`(`:214`, 닫기는 `:270`) 밖에서 불렀다. 드라이버가 가져오기 크기를 거절하면(`SQLException`,
     `SQLFeatureNotSupportedException`, 확인하지 않은 예외) 문장이 남았다. 다른 캐시처럼 try-with-resources로 문장을 열고 `setFetchSize`를 그 안에서
     부른다. 이 캐시를 쓰는 곳은 일반 드라이버의 테이블 트리거(ext.generic `TableTriggerCache`)다.
  2. `JDBCObjectSimpleCache.prepareObjectsStatement`(고치기 전 `JDBCObjectSimpleCache.java:55-61`): 문장을 준비한 뒤 생성자로 받은 매개변수를
     `setObject`로 넣는다. 여기서 예외가 나면 문장을 돌려주지 못해 부른 쪽(`JDBCObjectCache.loadObjects`의 try-with-resources)이 닫을 수 없었다.
     매개변수 넣기가 실패하면(`SQLException`, 확인하지 않은 예외) 문장을 닫고 같은 예외를 다시 던진다. 이 캐시를 쓰는 곳은 Db2 모델(ext.db2)의
     카탈로그 목록이다(스키마별 시퀀스·패키지·XML 스키마·모듈·사용자 정의 형식, 테이블 파티션·기간, 패키지·XML 스키마 의존 등).
- 그대로인 것: 질의, 가져오기 크기, 예외 처리. 가져오기 크기 거절은 전처럼 다른 `SQLException`과 같이 처리된다(지원하지 않음이면 디버그 기록을
  남기고 읽지 않은 것으로 둠, 그 밖에는 `DBDatabaseException`, 확인하지 않은 예외는 그대로). 다른 캐시는 가져오기 크기 거절을 따로 기록하고 넘어가지
  않으므로 같게 두었다.
- 같은 꾸러미의 나머지(고치지 않음, 이미 닫음): `JDBCObjectCache`·`JDBCCompositeCache`·`JDBCStructCache`·`JDBCObjectLookupCache`·
  `JDBCStructLookupCache`는 문장을 try-with-resources로 열고 그 안에서 `setFetchSize`를 부른다. 결과 집합은 `getResultSet` 바로 다음의 `try`/`finally`나
  try-with-resources가 닫는다. `JDBCBasicDataTypeCache`는 `getTypeInfo` 결과 집합의 가짜 문장을 돌려줄 뿐 사이에 부르는 것이 없다.
  `JDBCLazyDataTypeCache`는 문장을 열지 않는다.
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 진짜 캐시 클래스를 가짜 JDBC 세션 위에서 부르고, 세션이 내준 문장을 연 수와 닫은 수를 센다.
  가짜 문장은 `setFetchSize`나 `setObject`에서 지정한 예외를 던지고 결과 집합은 비어 있다. 고치기 전 두 클래스는 기준 커밋의 소스를 따로 컴파일해
  클래스 경로 앞에 두었다.

| 경우 | 결과(전후 같음) | 열림 / 닫힘 전 → 후 |
|---|---|---|
| WithParentCache, 가져오기 크기 받아들임 | 빈 목록 | 1/1 → 1/1 |
| WithParentCache 전체, `setFetchSize`가 `SQLException` | `DBDatabaseException` | 1/0 → 1/1 |
| WithParentCache 전체, `SQLFeatureNotSupportedException` | 빈 목록(지원하지 않음 기록) | 1/0 → 1/1 |
| WithParentCache 전체, `UnsupportedOperationException` | 그 예외 | 1/0 → 1/1 |
| WithParentCache 부모 하나, `SQLException` | `DBDatabaseException` | 1/0 → 1/1 |
| SimpleCache 매개변수 둘, 받아들임 | 빈 목록 | 1/1 → 1/1 |
| SimpleCache, `setObject`가 `SQLException` | `DBDatabaseException` | 1/0 → 1/1 |
| SimpleCache, `setObject`가 `ClassCastException` | `DBException` "Internal driver error" | 1/0 → 1/1 |
| SimpleCache, `setFetchSize`가 `SQLException` | `DBDatabaseException` | 1/1 → 1/1 |
| ObjectCache, `SQLException` / `UnsupportedOperationException` | `DBDatabaseException` / `DBException` | 1/1 → 1/1 |
| CompositeCache, `SQLException` / `SQLFeatureNotSupportedException` | `DBDatabaseException` / 빈 목록 | 1/1 → 1/1 |
| StructCache 자식, `SQLException` | `DBDatabaseException` | 2/2 → 2/2 |
| ObjectLookupCache·StructLookupCache 이름 찾기, `SQLException` | `DBDatabaseException` | 1/1 → 1/1 |

- 확인하지 못한 것: 가져오기 크기나 매개변수를 실제로 거절하는 드라이버로는 해 보지 않았다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 드라이버의 테이블 트리거 목록, Db2 연결의 카탈로그 목록.

## Mimer의 이름만 받는 New … (2026-12-21, 결함 678)

결함 674의 검토에서 찾은 것(`chromite/defect-678-mimer-new-objects`). 지운 SWT 구성기에 기대던 다른 Mimer 종류도 Swing의 이름만 받는 New …
길(`NewObjectCommands.getTarget`, `NewObjectDialogs`)에 들어 있었다.

- 실제 동작(빌드한 번들로 확인, 아래 "확인"): 개체 탐색기가 보이는 Mimer 폴더 가운데 41곳에 이름만 받는 New …가 나왔다(그 밖에 표의 열·제약
  조건·외래 키·인덱스 4곳은 표 설계기 길). 26곳은 만들기가 늘 실패했다.
  - 이름을 넣지 못함(`NewObjectDialogs.setName`이 `The name of a new … cannot be set`, 모델 클래스가 `DBPNamedObject2`가 아님): Schemas, 도메인,
    정렬, 라이브러리, 데이터뱅크 Shadows, Distinct·Structured Types, 형식의 Constructor·Instance·Static Methods(5곳), 사용자·그룹·프로그램의
    Group Memberships(3곳), 표·뷰 Privileges(2곳), 표·뷰 열 Privileges(2곳), 프로시저·함수 Privileges(2곳), 시퀀스·도메인·데이터뱅크 Privileges.
  - 사용자·프로그램의 Owned Schemas(2곳): 이름을 묻기도 전에 `MimerSchemaManager.createDatabaseObject`가 사용자·프로그램을 `MimerDataSource`로
    바꾸다 `ClassCastException`.
  - 나머지 15곳은 이름만으로 관리자 기본값의 문장을 만든다(아래 표).
- 근본 원인: 결함 674와 같다. SWT에서는 Mimer UI 번들의 만들기 페이지(약 80개, [swt-parity/D-db-specific.md](swt-parity/D-db-specific.md)의
  `ext.mimer.ui`, 2026-12-15 의도적 제외 X12)가 이름 말고 필요한 값(형식, 파일, 권한 종류 등)을 받았다. 그 UI를 지운 뒤 관리자의
  `canCreateObject`는 권한 검사만 하므로 이름만 길이 이 종류들을 그대로 받았다. 이름만 길은 본문이 필요한 종류를 인터페이스
  (`needsMoreThanName`)나 필수 속성 선언(`hasUnaskedRequiredValue`)으로 빼는데, 이 종류들은 어느 쪽에도 들지 않았다.
- 종류마다 Mimer SQL 설명서(CREATE·GRANT 문장의 문법 그림과 설명)로 이름과 기본값만의 문장이 맞고 쓸 만한지 보았다.

| 종류(폴더) | 이름만 길의 문장 | 설명서 | 처리 |
|---|---|---|---|
| 데이터뱅크(Databanks) | `CREATE DATABANK "이름" SET OPTION TRANSACTION` | FILE을 빼면 데이터뱅크 이름의 파일, 크기 2000 kB, TRANSACTION이 기본 | 둠 |
| 데이터뱅크 파일(Files, 11.0 이상) | `ALTER DATABANK "데이터뱅크" ADD FILE '이름'` | ADD FILE은 파일 이름만 필수 | 둠 |
| 그룹(Groups) | `CREATE IDENT "이름" AS GROUP` | 그룹은 다른 값이 없음 | 둠 |
| 그룹 구성원(Members, PUBLIC 빼고) | `GRANT MEMBER ON GROUP "그룹" TO "이름"` | GRANT MEMBER | 둠 |
| 사용자(Users) | `CREATE IDENT "이름" AS USER` | 사용자의 암호는 선택(OS_USER 로그인은 ALTER IDENT), 같은 이름의 스키마를 기본으로 만듦 | 둠 |
| 사용자 인가(Authorizations) | `ALTER IDENT "사용자" ADD OS_USER '이름'` | ADD OS_USER, 이름은 대문자로 다룸 | 둠 |
| 프로그램(Programs) | `CREATE IDENT "이름" AS PROGRAM USING '…'`(암호를 물음) | 프로그램은 암호가 필수 | 둠 |
| 시퀀스(Sequences) | `CREATE SEQUENCE 스키마.이름 AS INTEGER START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE NO CYCLE` | 모든 절이 선택, INTEGER·증가 1·NO CYCLE이 기본 | 둠 |
| 시스템 권한(System Privileges) | `GRANT 이름 TO "사용자·그룹·프로그램"` | 이름 자리에 BACKUP·DATABANK·IDENT·SCHEMA·SHADOW·STATISTICS 가운데 하나 | 둠(남긴 것) |
| 프로그램·문장·형식 권한(Privileges) | `GRANT EXECUTE ON PROGRAM "프로그램"`·`GRANT EXECUTE ON STATEMENT "s"."문장"`·`GRANT USAGE ON TYPE "s"."형식"` + ` TO "이름"` | 받을 대상만 있으면 됨 | 둠 |
| 스키마(Schemas, Owned Schemas) | 이름을 넣지 못함 / `ClassCastException` | `CREATE SCHEMA 이름`(이름만으로 맞음) | 끔 |
| 도메인 | 이름을 넣지 못함, 형식이 빈 `CREATE DOMAIN … AS` | 데이터 형식이 필수 | 끔 |
| 정렬 | 이름을 넣지 못함, 바탕 정렬이 없음 | `FROM` 바탕 정렬이 필수 | 끔 |
| 라이브러리 | 이름을 넣지 못함, `FILE ''` | 파일이 필수 | 끔 |
| 데이터뱅크 섀도(Shadows) | 이름을 넣지 못함, 파일이 없음 | `IN '파일'`이 필수 | 끔 |
| 사용자 정의 형식(Distinct·Structured Types) | 이름을 넣지 못함 | 바탕 형식이나 속성 목록이 필수 | 끔 |
| 형식 메서드 명세(Methods) | 이름을 넣지 못함, 본문은 `-- TODO` 자리 표시 | 매개변수·반환 형식·본문 | 끔 |
| 그룹 소속(Group Memberships) | 이름(그룹)을 넣지 못함 | `GRANT MEMBER`(그룹만 있으면 됨) | 끔 |
| 표·뷰·열·데이터뱅크 권한 | 이름(받을 대상)을 넣지 못함, 권한 종류는 늘 첫 종류(SELECT·INSERT·TABLE) | 권한 종류를 골라야 함 | 끔 |
| 시퀀스·도메인·루틴 권한 | 이름(받을 대상)을 넣지 못함 | `GRANT USAGE`·`EXECUTE`(받을 대상만 있으면 됨) | 끔 |

- 고친 것(ext.mimer, 관리자 14개): 끈 종류의 관리자 `canCreateObject`가 늘 거짓을 돌려준다. 이름만 길은 이 값을 보고 New 항목을 내지 않는다.
  사용자는 이 종류를 쿼리 창에서 SQL로 만든다(그룹 구성원은 그룹의 Members 폴더 New …로도 넣는다).
  - 결함 674의 방법(필수 속성 선언)을 쓰지 않은 까닭: 그 방법은 이름만 길이 묻지 않는 값이 속성으로 있을 때만 맞는다. 정렬의 바탕 정렬은 속성이
    없고, 사용자 정의 형식은 범주마다 필요한 값이 다르며, 권한의 받을 대상은 이름 자체이고, 스키마와 단일 종류 권한은 묻지 않는 값이 없다. 관리자의
    `canCreateObject`는 이 플러그인이 이미 New를 막는 데 쓰는 곳이다(PUBLIC 그룹 구성원, 10.1의 데이터뱅크 파일 등).
  - 이름만으로 맞는 문장이 되는 스키마·그룹 소속·시퀀스·도메인·루틴 권한도 껐다: 지금은 이름을 넣지 못해 늘 실패하므로 남겨 둘 수 없고, 모델을
    `DBPNamedObject2`로 바꿔 살리는 것은 새 만들기 길을 여는 일이라 이 수정의 범위가 아니다("남긴 것").
  - 끔으로 할 일이 없어진 검사를 지웠다: `MimerDatabankShadowManager`의 SQLDB 거절, `MimerDatabankPrivilegeManager`의 시스템 데이터뱅크 거절
    (폴더는 plugin.xml `visibleIf`로 계속 숨김). 관리자의 `createDatabaseObject`·`addObjectCreateActions`는 상위 클래스의 추상 메서드라 남는다.
  - 둔 종류는 바꾸지 않았다. 지우기, 이름 바꾸기, 주석 편집도 바꾸지 않았다(`canDeleteObject`·`DBEObjectRenamer`·`canEditObject`는 그대로).
- 주석: 고친 관리자의 클래스 주석에서 New 항목이 있다는 설명과 지운 SWT 만들기 대화상자·소스 탭 설명(`MimerSchemaManager`,
  `MimerUdtMethodSpecManager`, `MimerIdentGroupMembershipManager`)을 지금 동작으로 고쳤다. 다른 파일의 오래된 SWT 주석은 "남긴 것".
- 확인(빌드한 번들, 서버·앱 실행 없음): 빌드한 제품의 모든 번들 `plugin.xml`에서 관리자 등록 257개를 읽어 실제 `ObjectManagerRegistry`를 만들고,
  ext.mimer `plugin.xml`의 탐색 트리에서 형식이 있는 폴더 119곳을 읽었다. 폴더마다 탐색기가 주는 값 객체(스키마, 표, 사용자, 데이터뱅크 등의 모의
  객체)로 실제 `NewObjectCommands.getTarget`을 부르고, 이름만 길이면 관리자의 `createDatabaseObject`, `NewObjectDialogs.setName`(필수 암호는
  구성기처럼 가린 값), 관리자의 `addObjectCreateActions`를 실제 클래스로 실행했다. 고치기 전은 같은 빌드에 `dd9cf33349`의 관리자 14개를 앞에 두었다.
  - 고치기 전: New 항목 45곳(표 설계기 4, 이름만 41). 이름만 41곳 가운데 24곳은 `setName`이 실패, 2곳(Owned Schemas)은 `ClassCastException`.
  - 고친 뒤: New 항목 19곳(표 설계기 4, 이름만 15). 이름만 15곳은 모두 이름이 들어가고 위 표의 문장 하나를 만든다. 끈 26곳은 New 항목이 없다.
  - 시험의 방언은 연결로 초기화하지 않아 이름을 대문자로 바꾸지 않았다(`DBObjectNameCaseTransformer`). 앱에서는 따옴표 없이 쓸 수 있는 이름이
    대문자가 된다.
- 확인하지 못한 것: Mimer 서버와 드라이버가 없어 앱에서 폴더 메뉴를 열어 보지 못했고, 둔 15곳의 문장을 서버에서 실행해 보지 못했다. 회귀
  테스트는 실행하지 않았다. 영향받을 수 있는 기능: 위 표에서 끈 종류의 개체 탐색기 메뉴(New 항목이 없어짐). 지우기·이름 바꾸기·주석 편집과 둔
  종류의 New는 그대로다.

## CUBRID 사용자 그룹 읽기 실패 (2026-12-21, 결함 684)

결함 682의 검토에서 찾은 것(`chromite/defect-684-cubrid-user-groups-error`). 고치기 전 기준 `origin/command` f610e3429e.

- 증상: 사용자 목록(`db_user`)을 읽을 때 사용자마다 그룹을 따로 읽는다. 그 질의가 실패하면 오류 없이 지나가 사용자가 그룹이 없는 것으로 보였다
  (Object Explorer와 Object Details의 Groups 칸이 비고, Properties도 같다).
- 근본 원인: `CubridPrivilage` 생성자(고치기 전 `CubridPrivilage.java:79`)가 `SQLException`을 잡아 `new DBException("Load group name failed", e)`를
  만들기만 하고 던지지 않았다.
- 고친 것(ext.cubrid만): 생성자가 `DBException`을 선언하고 `DBDatabaseException(e, 데이터 소스)`를 던진다. 사용자 목록 질의 자체가 실패할 때
  `JDBCObjectCache.loadObjects`가 만드는 예외와 같은 모양이다. 캐시의 `fetchObject`는 이미 `DBException`을 선언하고, `loadObjects`는 그대로 다시
  던지므로(`JDBCObjectCache.java:205-206`) 목록 읽기 전체가 오류로 멈추고 그룹이 빈 목록은 남지 않는다. 행 없이 새 사용자를 만드는
  `CubridUserManager.createDatabaseObject`는 그룹을 읽지 않지만 생성자의 선언 때문에 `throws DBException`을 단다(상위 `SQLObjectEditor`가 이미
  선언한다).
- 화면: Object Explorer가 Users 폴더를 읽다 실패하면 폴더를 접고 "Can't read" 오류 대화상자를 띄운다(`ObjectExplorerPanel.showLoadError`). 다시
  펼치면 다시 읽는다. 다른 목록 읽기 오류와 같은 길이다.
- 같은 모양 찾기(만들기만 하고 던지지도 돌려주지도 않는 예외): `plugins/`·`test/`·`deps/`의 모든 Java 파일에서 이곳 하나뿐이다. 문장 처음의
  `new …Exception(`, 같은 줄 `{`·`;` 뒤의 `new …Exception(`, 예외 지역 변수를 찾았고, 나머지는 모두 인수로 넘기거나 던지거나 돌려준다.
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 연결 없는 `CubridDataSource`와 가짜 JDBC 세션으로 생성자와 캐시의 `fetchObject`를 부른다. 가짜
  세션의 그룹 질의는 두 행을 돌려주거나 `SQLException`(SQLState `42000`, 코드 -493)을 던진다. 고치기 전 클래스는 기준 커밋의 소스를 따로 컴파일해
  클래스 경로 앞에 두었다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 그룹 질의 성공(생성자, `fetchObject`) | 사용자, 그룹 `DBA, PUBLIC` | 같음 |
| 그룹 질의 실패(생성자, `fetchObject`) | 사용자, 그룹 빈 값, 오류 없음 | `DBDatabaseException` "SQL 오류 [42000]: …", 데이터 소스와 원인 `SQLException`(-493)을 가짐 |
| 행 없는 새 사용자 | 저장 안 됨, 그룹 빈 값 | 같음 |

- 확인하지 못한 것: CUBRID 시험 서버가 없어 실제 서버에서 그룹 질의가 실패하는 경우를 만들어 보지 못했고, 앱에서 Users 폴더의 오류 대화상자를
  보지 못했다. 사용자 목록 질의와 같은 `db_user`를 읽으므로 목록은 읽고 그룹만 못 읽는 권한은 없을 것으로 보지만 서버로 확인하지 않았다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: CUBRID 연결의 Users 폴더(Object Explorer, Object Details), New User…, 사용자 지우기 뒤의
  새로 고침.

## SQL Server 뷰의 확장 속성 (2026-12-22, 결함 685)

결함 683(#874)의 검토에서 찾은 것(`chromite/defect-685-mssql-view-extended-property`). 고치기 전 기준 `origin/command` a92d29d7b9.

- 증상: 뷰의 Extended Properties 폴더에서 확장 속성을 추가·변경·삭제하면 서버가 거절했다(Msg 15135 "Object is invalid. Extended properties
  are not permitted on 'dbo.뷰', or the object does not exist."). 뷰 열의 확장 속성도 같다(`'dbo.뷰.열'`). 테이블 관리자가 DDL에 중첩 개체로
  쓰는 "Extended properties" 문장도 뷰와 뷰 열의 것은 실행하면 같은 오류였다.
- 근본 원인: 확장 속성 문장(`SQLServerExtendedProperty.getObjectDefinitionText`, 관리자의 만들기·고치기·지우기와 테이블 DDL의 중첩 개체가 쓴다)의
  수준 종류는 소유자가 `getExtendedPropertyObject`로 준다. `SQLServerTableBase`(고치기 전 `SQLServerTableBase.java:372`)는 하위 클래스와 관계없이
  수준 1을 `'Table'`로, `SQLServerTableColumn`(고치기 전 `:486`)은 열의 테이블·뷰와 관계없이 `'Table'`로 주었다. 서버는 수준 1 종류와 개체의
  종류가 다르면 거절한다: 시험 서버(SQL Server 2022)에서 뷰를 `TABLE`로 부르면 추가·변경·삭제가 모두 15135, `VIEW`로 부르면 된다. 뷰 열은
  `VIEW` 아래 수준 2 `COLUMN`이다. 거꾸로 테이블을 `VIEW`로 불러도 15135다.
- 고친 것(ext.mssql): `SQLServerTableBase.getExtendedPropertyLevelType`이 개체의 수준 1 종류를 알린다(기본 `Table`, `SQLServerView`는 `View`).
  `SQLServerTableBase`와 `SQLServerTableColumn`의 `getExtendedPropertyObject`가 그것을 쓴다. 확장 속성을 읽는 쪽(`class` 1, 뷰의 `object_id`)은
  전에도 맞았다.
- 같은 원인을 본 다른 곳:
  - 설명(MS_Description): 테이블·뷰와 열의 설명 바꾸기(`SQLServerBaseTableManager`, `SQLServerTableColumnManager.addColumnCommentAction`),
    DDL의 설명(`SQLServerUtils.getTableCommentStatements`), 뷰의 인덱스·트리거 설명은 이미 `isView()`로 `view`·`table`을 골랐다. 고치지 않음.
  - 확장 속성 소유자(`SQLServerExtendedPropertyOwner`)는 `SQLServerTableBase`의 하위 클래스(테이블, 임시 테이블, 뷰, 외부 테이블, 테이블
    형식)와 `SQLServerTableColumn`뿐이다. 프로시저·함수·시퀀스·시노님 등은 이 길이 없고 설명만 자기 종류(`procedure`·`function`·`sequence`·
    `synonym`·`type`)로 쓴다.
  - 테이블 형식: 서버의 확장 속성은 `TYPE`(`class` 6, `user_type_id`)과 `TYPE_COLUMN`(8)에 있고 `TABLE`로 부르면 15135다. 이 모델은 테이블
    형식의 확장 속성을 `class` 1로 읽어 늘 비어 있고 탐색 트리에 그 폴더가 없으며 열 편집도 막혀 있어 문장이 만들어지지 않는다. 그대로 둠
    ("남긴 것").
  - 외부 테이블은 `Table`로 둠. 시험 서버에서 외부 테이블을 만들려면 서버 설정(PolyBase)을 바꿔야 해 확인하지 못했다.
- 확인(빌드한 번들, 앱 실행 없음): 시험 코드가 테이블·뷰·테이블 형식과 그 열을 모의 객체로 두고 실제 `getExtendedPropertyObject`,
  `SQLServerExtendedProperty.getObjectDefinitionText`(추가·변경·삭제), `addColumnCommentAction`, `getTableCommentStatements`를 불러 문장을 찍었다.
  고치기 전은 같은 빌드에 기준 커밋의 `SQLServerTableBase`·`SQLServerView`·`SQLServerTableColumn`을 앞에 두었다. 찍은 문장을 시험 서버의
  `CHR_685_` 개체(테이블, 뷰, 테이블 형식)에 `master`에서 실행했다(문장은 개체의 DB 이름을 붙인 `DB.sys.sp_…`).

| 문장 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 테이블·테이블 열 확장 속성 추가·변경·삭제 | `'Table'`, 성공 | 같음 |
| 뷰 확장 속성 추가·변경·삭제 | `'Table'`, 셋 다 15135 | `'View'`, 성공(카탈로그에 값이 바뀌고 지워짐) |
| 뷰 열 확장 속성 추가·변경·삭제 | `'Table'`, `'Column'`, 셋 다 15135 | `'View'`, `'Column'`, 성공 |
| 테이블·뷰와 열의 설명, DDL의 설명 | `'table'`·`'view'`, 성공 | 같음 |

- 확인하지 못한 것: 앱에서 폴더 메뉴로 해 보지 않았다(문장은 관리자가 쓰는 메서드 그대로). 외부 테이블. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 테이블·뷰와 그 열의 Extended Properties 폴더(New, 값 바꾸기, Delete), 테이블·뷰 DDL의 "Extended properties" 문장.

## 오류 메시지의 음수 오류 코드 (2026-12-21, 결함 687)

결함 684의 검토에서 찾은 것(`chromite/defect-687-negative-error-code`). 고치기 전 기준 `origin/command` 0cc35e9276.

- 증상: `SQLException`을 감싼 `DBDatabaseException`의 메시지(`SQL 오류 [코드] [SQLSTATE]: 글`)에 음수 오류 코드가 빠졌다. CUBRID(-493 등),
  Db2(SQLCODE), Informix처럼 서버 오류 코드가 음수인 DB는 메시지에 코드가 없고 원인 예외에만 남았다. SQLSTATE도 없으면(null) 코드가 없는
  `SQL 오류: 글`, 서버 글도 없으면 `SQL 오류`만 남았다.
- 근본 원인: `DBDatabaseException.makeMessage`(고치기 전 `DBDatabaseException.java:81`, `:90`)가 `getErrorCode() > 0`일 때만 코드를 넣었다.
  이 조건은 2012년 DBeaver의 첫 가져오기(`371fb3adf8`, `DBException.makeMessage`)부터 있었고 이유를 적은 커밋은 없다. 같은 클래스의
  `getErrorCode()`가 원인이 `SQLException`이 아니면 -1을 돌려주었으므로 -1 이하를 "코드 없음"으로 본 것으로 보인다. 2024년에
  `DBDatabaseException`으로 옮겨졌고(`44ac608c3e`), 서버 글이 없을 때의 `Error 코드`(`cfce7cbe7f`)도 같은 조건을 썼다.
- "코드 없음"의 값: 0은 JDBC에서 코드 없이 만든 예외의 기본값이다(PostgreSQL은 늘 0, 드라이버 자체 오류 대부분). -1은 MariaDB
  Connector/J(3.5.10)가 서버 코드가 없는 자기 오류(연결 실패, 닫힌 연결 등)에 넣는 값이다(`ExceptionFactory.create(String)`,
  `create(String, String)`, `create(String, String, Exception)`이 -1을 넘김, 바이트코드로 확인). 모델의 `SQLState.ERROR_CODE_NONE`도 -1이다.
- 고친 것(`com.seizia.chromite.model`의 `DBDatabaseException`): 코드가 0도 -1(`SQLState.ERROR_CODE_NONE`)도 아니면 메시지에 넣는다.
  서버 글이 없을 때의 `Error 코드`도 같은 조건이다. 메시지 꼴은 그대로다. 이 규칙은 `SQLState.isVendorCode` 하나에 있고, ui.swing의 오류
  문구와 쿼리 관리자 결과 칸도 같은 것을 쓴다(결함 688, 아래 "감싸지 않은 SQLException의 오류 코드").
- 고르지 않은 것: 0이 아닌 모든 값을 넣기. MariaDB 연결의 드라이버 오류마다 `[-1]`이 붙는다. -1이 서버의 실제 코드인 DB(CUBRID의 일반 실패
  코드 -1 등)는 메시지에 코드가 빠지지만 SQLSTATE와 서버 글은 그대로이고 코드는 원인 예외에 있다.
- 같은 가정을 쓰는 다른 곳(오류 코드로 글을 만드는 곳):
  - 모델(고칠 것 없음): 쿼리 관리자 모델(`QMMStatementExecuteInfo.java:129`, `:172`)과 쿼리 로그 파일(`QMLogFileWriter.java:203`)은 코드를
    그대로 담는다. 경고 처리(`JDBCUtils.java:544`, `JDBCStatementImpl.java:793`)는 0만 본다. `SQLState.getCodeFromException`은 분류에 쓴다.
  - ui.swing: 오류 문구의 `메시지 코드`(`ErrorText.describeSqlCode`)와 쿼리 관리자의 결과 칸(`QueryManagerPanel.Row.getResult`)은 결함 688에서
    같은 규칙으로 맞췄다. 쿼리 메시지 머리말(`SqlEditorPanel.describeError`)은 코드를 늘 쓴다(0, -1 포함, 아래 "남긴 것").
  - Agent(고치지 않음, 범위 밖): 배치 오류의 `code`(`AgentSql.java:1402`)는 0이 아니면 넣는다(음수는 들어가고, MariaDB 드라이버 오류는 -1).
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 `SQLException`을 만들어 `new DBDatabaseException(e, null).getMessage()`를 찍는다. 고치기 전
  클래스는 기준 커밋의 소스를 따로 컴파일해 클래스 경로 앞에 두었다. 한국어 메시지(영어는 `SQL Error`로 같은 꼴).

| 코드, SQLSTATE, 글 | 고치기 전 | 고친 뒤 |
|---|---|---|
| -493, null, 있음 (CUBRID) | `SQL 오류: Syntax: …` | `SQL 오류 [-493]: Syntax: …` |
| -493, 42000, 있음 | `SQL 오류 [42000]: Syntax: …` | `SQL 오류 [-493] [42000]: Syntax: …` |
| -204, 42704, 있음 (Db2) | `SQL 오류 [42704]: …` | `SQL 오류 [-204] [42704]: …` |
| 0, 42P01, 있음 (PostgreSQL) | `SQL 오류 [42P01]: ERROR: …` | 같음 |
| 0, null, 있음 | `SQL 오류: …` | 같음 |
| 1146, 42S02, 있음 (MySQL) | `SQL 오류 [1146] [42S02]: …` | 같음 |
| 1146, null, 있음 | `SQL 오류 [1146]: …` | 같음 |
| -1, 08000, 있음 (MariaDB 드라이버 오류) | `SQL 오류 [08000]: Socket error` | 같음 |
| -493, null, 없음 | `SQL 오류` | `SQL 오류 [-493]: Error -493` |
| 1146, null, 없음 | `SQL 오류 [1146]: Error 1146` | 같음 |
| 0 또는 -1, null, 없음 | `SQL 오류` | 같음 |

- 확인하지 못한 것: CUBRID·Db2·Informix 서버와 드라이버가 없어 실제 드라이버의 예외로는 해 보지 못했고, 앱의 오류 대화상자와 쿼리 메시지를
  보지 못했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `DBDatabaseException` 메시지를 보이는 모든 곳(오류 대화상자, 쿼리 메시지의
  예외 글, 상태 줄, 목록 읽기 오류, DDL 글의 읽기 오류 주석). 바뀌는 것은 음수 코드(-1 제외)의 오류뿐이다.

## CUBRID 스키마 목록 읽기 실패 (2026-12-22, 결함 686)

결함 684의 "남긴 것"에서 고친 것(`chromite/defect-686-cubrid-schemas-error`). 고치기 전 기준 `origin/command` 0cc35e9276.

- 증상: CUBRID의 스키마는 사용자이고(`select * from db_user`), 연결할 때 `GenericDataSource.initialize`가 `CubridMetaModel.loadSchemas`로 한 번
  읽는다. 이 읽기가 실패해도 연결은 오류 없이 열리고 스키마 목록이 비거나(아무 사용자도, 개체도 없는 데이터베이스로 보임) 실패 앞까지 읽은 사용자만
  남았다(코드로 봄).
- 근본 원인 두 가지:
  - `loadSchemas`(고치기 전 `CubridMetaModel.java:108-110`)가 `SQLException`을 잡아 기록만 남기고 그때까지 읽은 목록을 돌려주었다. 문장 준비
    (`session.prepareStatement`), 결과 받기, 행 가져오기(`next`)의 실패가 이 길이다. 실행(`executeStatement`)의 실패는 JDBC 문장 구현이 이미
    `DBSQLException`(`DBException`)으로 바꾸어(`JDBCPreparedStatementImpl.java:198-207`) 이 `catch`를 지나 올라갔다.
  - `CubridMetaModel`이 `isSchemasOptional`을 Generic의 기본값 `true`로 두었다. 그래서 `GenericDataSource.initialize`(`GenericDataSource.java:539-548`)가
    `loadSchemas`에서 올라온 오류를 경고로 기록만 하고 스키마 없이 계속했다. 실행 실패도 결국 오류 없이 빈 목록이 되었다.
- 고친 것(ext.cubrid만): `loadSchemas`는 `SQLException`을 `DBDatabaseException(e, 데이터 소스)`로 던진다(결함 684와 같은 모양). `CubridMetaModel`은
  `isSchemasOptional`을 `false`로 돌려준다(HANA·Athena·Databend·TiDB Lake 모델과 같음). 이제 `GenericDataSource.initialize`는 그 오류를 그대로 던지고
  `DataSourceDescriptor`(`DataSourceDescriptor.java:1516-1522`)가 연결을 실패로 끝내 서버의 글과 SQLState가 연결 오류로 보인다. 연결의 새로 고침
  (`GenericDataSource.refreshObject`가 `initialize`를 다시 부름)도 같다. 스키마 목록은 CUBRID의 모든 개체를 담으므로 목록 없이 연결을 여는 길은 두지
  않았다.
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 연결 없는 `CubridDataSource`(메타 모델만 넣음)와 가짜 JDBC 세션으로 `loadSchemas`를 부른다.
  가짜 세션은 세 행을 돌려주거나, 준비에서 `SQLException`(SQLState `42000`, 코드 -493)을, 실행에서 그 예외를 담은 `DBSQLException`을, 첫 행 뒤
  `next`에서 `SQLException`(SQLState `08S01`, 코드 -21003)을 던진다. 고치기 전 클래스는 기준 커밋의 소스를 따로 컴파일해 클래스 경로 앞에 두었다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `isSchemasOptional()` | `true`(초기화가 오류를 기록만 함) | `false`(초기화가 오류를 던짐) |
| 질의 성공 | 사용자 3명(DBA, PUBLIC, ALICE)과 설명 | 같음 |
| 준비 실패 | 빈 목록, 기록만 | `DBDatabaseException` "SQL 오류 [42000]: …", 데이터 소스와 원인 `SQLException`(-493)을 가짐 |
| 실행 실패 | `DBSQLException`이 올라가지만 초기화가 기록만 함 | `DBSQLException` 그대로, 초기화가 던짐 |
| 첫 행 뒤 가져오기 실패 | 사용자 1명(DBA)만, 기록만 | `DBDatabaseException` "SQL 오류 [08S01]: …", 원인 `SQLException`(-21003) |

- 같은 모양 찾기(ext.cubrid의 모든 `catch`): 읽기 실패를 기록만 하고 틀린 값으로 계속하는 곳이 더 있으나 이 작업에서 고치지 않았다(아래 "남긴 것").
- 확인하지 못한 것: CUBRID 시험 서버가 없어 실제 서버에서 `db_user` 읽기가 실패하는 경우와 앱의 연결 오류 대화상자를 보지 못했다. 초기화가 오류를
  던지고 연결이 실패하는 것은 코드로 보았다(`GenericDataSource.initialize`를 연결 없이 부를 수 없음). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: CUBRID 연결 열기와 연결 새로 고침(사용자 목록을 읽지 못하면 이제 연결이 실패함), 스키마(사용자) 폴더.

## 감싸지 않은 SQLException의 오류 코드 (2026-12-22, 결함 688)

결함 687의 검토에서 찾은 것(`chromite/defect-688-error-text-negative-code`). 고치기 전 기준 `origin/command` eee5d5b6fc(#877 병합 뒤).

- 증상: 오류 대화상자와 상태 줄의 오류 문구(`ErrorText.describe`)는 `DBDatabaseException`으로 감싸지 않은 `SQLException`(오류 자신이거나
  다른 예외의 원인)이면 마지막 줄에 `메시지 코드, 상태 SQLSTATE`를 붙인다. 음수 코드(CUBRID -493, Db2 -204)는 이 줄에서 빠져 `상태 42000`만
  나오거나, SQLSTATE도 없으면 줄이 없었다. 쿼리 관리자의 결과 칸은 거꾸로 0이 아니면 코드를 붙여 MariaDB 드라이버 오류에 `[-1]`이 붙었다.
- 근본 원인: "서버의 오류 코드인가"를 곳마다 따로 정했다. `ErrorText.describeSqlCode`는 `code > 0`, `QueryManagerPanel`의 결과 칸은 `code != 0`,
  모델 메시지(결함 687)는 0과 -1이 아닐 것.
- 고친 것: 규칙을 `SQLState.isVendorCode`(model, `ERROR_CODE_NONE` 옆) 하나에 두었다. 0과 -1(`ERROR_CODE_NONE`)은 코드 없음, 그 밖의 값은 음수도
  서버 코드다. `DBDatabaseException.makeMessage`(결함 687의 private 메서드를 지우고), `ErrorText.describeSqlCode`, `QueryManagerPanel.Row.getResult`가
  이것을 부른다. 문구 꼴은 그대로다.
- 고치지 않은 것: 쿼리 메시지의 오류 머리말(`SqlEditorPanel.describeError`)은 코드를 늘 쓴다("남긴 것"). 음수 서버 코드는 거기서 이미 보인다.
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 `ErrorText.describe`와 쿼리 관리자 결과 칸(`QueryManagerPanel.Row.getResult`, 리플렉션)을
  부른다. 고치기 전 클래스는 기준 커밋의 두 소스를 따로 컴파일해 클래스 경로 앞에 두었다. 한국어(영어는 `Msg`·`State`로 같은 꼴), `|`는 줄바꿈.

| 오류 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `SQLException` -493, null (CUBRID) | `Syntax: …` | `Syntax: … \| 메시지 -493` |
| `SQLException` -493, 42000 | `Syntax: … \| 상태 42000` | `Syntax: … \| 메시지 -493, 상태 42000` |
| `SQLException` -204, 42704 (Db2) | `… \| 상태 42704` | `… \| 메시지 -204, 상태 42704` |
| `DBException`의 원인인 `SQLException` -493, null | `Can't read users \| Syntax error` | `Can't read users \| Syntax error \| 메시지 -493` |
| `SQLException` -1, 08000 (MariaDB 드라이버 오류) | `Socket error \| 상태 08000` | 같음 |
| `SQLException` -1, null | `Connection closed` | 같음 |
| `SQLException` 0, 42P01 (PostgreSQL) | `ERROR: … \| 상태 42P01` | 같음 |
| `SQLException` 1146, 42S02 (MySQL) | `… \| 메시지 1146, 상태 42S02` | 같음 |
| `DBDatabaseException`(-493) | `SQL 오류 [-493]: Syntax error` | 같음(메시지에 코드가 있어 줄을 붙이지 않음) |
| 쿼리 관리자 결과 칸, -493 | `[-493] Syntax error` | 같음 |
| 쿼리 관리자 결과 칸, -1 | `[-1] Socket error` | `Socket error` |
| 쿼리 관리자 결과 칸, 0 / 1146 | `ERROR: …` / `[1146] …` | 같음 |

- 확인하지 못한 것: 실제 CUBRID·Db2 드라이버의 예외와 앱의 오류 대화상자·쿼리 관리자 화면은 보지 않았다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 오류 대화상자·상태 줄·표 칸의 오류 문구(감싸지 않은 `SQLException`이 있는 오류), 쿼리 관리자의 결과 칸과 그 찾기·복사 글.
  -1 코드에 서버 글이 없는 실행은 쿼리 관리자 결과 칸이 비고(전에는 `[-1] `) 오류 색은 그대로다.

## CUBRID 연결 정보 읽기 실패 (2026-12-22, 결함 690)

결함 686의 "남긴 것"에서 고친 것(`chromite/defect-690-cubrid-connect-info`). 사용자 결정(2026-12-22): "연결 실패시키기". 고치기 전 기준
`origin/command` f754e17784.

- 증상: CUBRID 연결이 서버 정보를 읽지 못해도 짐작한 값으로 열렸다.
  - `CubridDataSource.initialize`(고치기 전 `CubridDataSource.java:291-317`): 문자 집합(`db_charset`), 콜레이션(`show collation`), 현재 사용자의
    그룹을 읽지 못하면 경고만 남겼다. 그룹이 비면 DBA 그룹 사용자가 DBA가 아닌 것으로 보이고(`isDBAGroup`), 콜레이션 목록이 비고, 문자 집합은
    콜레이션 읽기가 만든 대체 값만 남았다.
  - `CubridSQLDialect`(고치기 전 `CubridSQLDialect.java:108-110`, `:121-123`, `:158-162`): 서버 버전을 읽지 못하면 11.2 전(다중 스키마 아님)이자
    EOL이 아닌 서버로, 샤드 여부를 읽지 못하면 샤드가 아닌 서버로 보았다. 새로 고침에서도 같아, 이미 읽은 11.2 이상을 11.2 전으로 덮었다.
- 방언의 읽기가 도는 때: 늦게 읽지 않는다. `JDBCDataSource.initialize`가 연결 초기화 중에 `initDriverSettings`를 부른다
  (`JDBCDataSource.java:669-674`). 그러나 그 호출이 던진 것은 모두(`Throwable`) 기록만 하고 계속하므로 방언에서 던져도 연결은 실패하지 않는다.
  model.jdbc는 이 작업의 범위 밖이라 그 `catch`는 두고 읽기를 옮겼다.
- 고친 것(ext.cubrid만):
  - 샤드 여부와 버전 읽기를 `initDriverSettings`에서 새 `CubridSQLDialect.readServerSettings`로 옮겼다. `CubridDataSource.initialize`가 상위 초기화
    (`super.initialize`) 앞에서 메타 세션으로 부른다. 상위 초기화가 읽는 스키마 목록(`CubridMetaModel.loadSchemas`)이 샤드 힌트(`wrapShardQuery`)를
    쓰므로 그보다 먼저 읽는다(전에도 `initDriverSettings`가 스키마 목록보다 먼저 읽었다). 버전 읽기의 `SQLException`과 `isShard()` 호출의 실패는
    `DBDatabaseException(오류, 데이터 소스)`가 된다. `initDriverSettings`에는 키워드 고치기만 남았다.
  - 드라이버의 연결에 `isShard()` 메서드가 없으면(`NoSuchMethodException`) 전처럼 샤드가 아닌 연결로 둔다. 서버에서 읽다 실패한 것이 아니라 그
    드라이버가 샤드 연결을 모르는 것이고, 그 드라이버로 여는 연결을 모두 막지 않기 위해서다.
  - `initialize`가 문자 집합·콜레이션·그룹 읽기를 감싸던 `try`/`catch`를 지웠다. 세 읽기(`loadCharsets`, `loadCollations`, `loadPrivilege`)는
    `SQLException`을 `DBDatabaseException(e, 데이터 소스)`로 던진다(전에는 "Load … failed" 글의 `DBException`). 결함 684·686과 같은 모양이다.
  - 오류는 `GenericDataSource.initialize`를 지나 `DataSourceDescriptor`(`DataSourceDescriptor.java:1516-1522`)까지 올라가 연결이 서버의 글과
    SQLState로 실패한다. 연결의 새로 고침(`GenericDataSource.refreshObject`가 `initialize`를 다시 부름)도 같은 읽기를 다시 하고, 실패하면 오류로 끝난다.
- 바꾸지 않은 것: 추적 켜기(`setTracking`, 설정이 켜졌을 때 `SET TRACE ON`)는 읽기가 아니라 세션 설정이라 그대로 경고만 남긴다.
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 연결 없는 `CubridDataSource`(생성자가 두는 필드, 진짜 `CubridSQLDialect`·`CubridMetaModel`)에
  가짜 컨텍스트·세션·JDBC 연결을 달고 진짜 `initialize`(Generic·JDBC 상위 초기화 포함)와 `refreshObject`를 부른다. 가짜 서버는 11.2 비샤드,
  11.4 샤드, `isShard()`가 없는 드라이버, 9.3(EOL)이고, 읽기를 하나씩 실패시킨다(버전·`isShard()`는 SQLState `08S01` 코드 -21003, 질의는
  `42000` 코드 -493). 고치기 전 클래스는 기준 커밋의 두 소스를 따로 컴파일해 클래스 경로 앞에 두었다. 시험 코드에는 플랫폼이 없어 EOL의 안내
  상자(`DBWorkbench.getPlatformUI`)에서 예외가 나므로 그 경우는 예외 뒤의 상태를 비교했다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 성공(11.2, 11.4 샤드, `isShard()` 없는 드라이버, 9.3 EOL)과 성공한 새로 고침 | 읽은 값과 보낸 문장 | 같음(출력이 글자까지 같음) |
| 버전 읽기 실패 | 열림, 다중 스키마 아님, EOL 아님 | `DBDatabaseException` "SQL 오류 [-21003] [08S01]: …", 질의를 보내기 전 |
| `isShard()` 실패 | 열림, 샤드 아님 | `DBDatabaseException` "SQL 오류 [-21003] [08S01]: …" |
| 문자 집합 읽기 실패 | 열림, 문자 집합은 대체 값만 | `DBDatabaseException` "SQL 오류 [-493] [42000]: …" |
| 콜레이션 읽기 실패 | 열림, 콜레이션 없음 | 같은 모양의 `DBDatabaseException` |
| 그룹 읽기 실패 | 열림, 그룹 없음, `isDBAGroup` 거짓 | 같은 모양의 `DBDatabaseException` |
| 새로 고침에서 각 읽기 실패 | 성공, 위와 같은 짐작 값 | 같은 예외로 실패 |

- 확인하지 못한 것: CUBRID 시험 서버와 드라이버가 없어 실제 서버의 실패와 앱의 연결 오류 대화상자를 보지 못했고, 어느 CUBRID JDBC 드라이버부터
  `isShard()`가 있는지도 확인하지 못했다. 처음 연결할 때 버전과 샤드 여부는 메타 컨텍스트가 열리기 전이라 기본 컨텍스트로 읽는다(전에는 별도 메타
  연결을 쓰는 설정에서 그 연결로 읽었다). 같은 서버, 같은 URL이라 값은 같다고 보지만 서버로 확인하지 않았다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: CUBRID 연결 열기와 새로 고침(서버 정보를 읽지 못하면 이제 실패함), 샤드 연결의 힌트와 막히는 명령, DBA 그룹에 따른 명령과
  폴더, 테이블의 콜레이션 고르기, 11.2 이상의 다중 스키마 질의.

## CUBRID 읽기 실패의 나머지 넷 (2026-12-22, 결함 689)

결함 686의 "남긴 것"에서 고친 것(`chromite/defect-689-cubrid-read-failures`). 고치기 전 기준 `origin/command` f754e17784. 프로젝트 규칙(2026-12-19)대로
틀린 값을 보이지 않고 서버의 글과 오류 번호를 가진 오류로 멈춘다. 연결 초기화(`CubridDataSource.initialize`)와 방언 초기화(`CubridSQLDialect`)는
사용자 결정을 기다려 바꾸지 않았다(아래 "남긴 것").

- 뷰 DDL `CubridMetaModel.getViewDDL`: 읽기 오류(`SQLException`)는 기록만 남기고, 행이 없으면 아무것도 남기지 않고
  `-- View definition not available`을 정의로 돌려주었다. Generic 뷰는 그 글을 정의 필드에 두어(`GenericView.getObjectDefinitionText`) DDL 탭·
  DDL 보기·Generate SQL ▸ DDL이 오류 없이 보였다. 이제 읽기 오류는 `DBDatabaseException(e, 데이터 소스)`, 행이 없으면 `View <이름> definition not
  found`(`DBException`)다. 다른 드라이버의 같은 고침과 같은 모양이다([table-ddl-read-errors.md](table-ddl-read-errors.md) "CUBRID 뷰"). 쓰지 않게 된
  기록기(`log`)와 그 가져오기를 지웠다.
- OID 값 `CubridValueHandlerProvider.CubridOIDValueHandler.fetchValueObject`: OID 탐색 설정(`oid_navigator`)이 켜져 있으면 행의 개체를 담은 열(형식
  `CLASS`, 열 이름이 테이블 이름)을 드라이버 OID 개체의 `getOidString()` 글로 보인다. 실패하면 `printStackTrace` 뒤 NULL을 값으로 돌려주었다. 값이
  정말 NULL일 때도 이 길이었다: `BeanUtils.invokeObjectMethod(null, …)`가 `NullPointerException`을 던져 같은 `catch`로 갔다(고치기 전 실행에서 그
  스택이 찍힘). 이제 값이 NULL이면 읽지 않고 NULL, 읽기가 실패하면 `DBCException("Cannot read the OID value", 원인, 실행 문맥)`을 던진다. 결과 표는
  값 처리기의 오류를 칸마다 잡아 그 칸에 오류 글을 보이고(`ResultSetGridReceiver.fetchRow`, 열마다 한 번 경고 기록) 나머지 칸과 행은 읽는다.
  내보내기 같은 다른 호출자는 오류로 멈춘다.
- 실행 계획 `CubridStatementProxy.getQueryplan`: 드라이버 호출(`getQueryplan(String)`, JDBC 밖의 CUBRID 메서드)이 실패하면 디버그 기록 뒤 빈 글을
  돌려주어, 계획 화면이 노드 하나(비용 0)뿐인 빈 계획을 보였다. 이제 드라이버의 `SQLException`은 그대로, 다른 실패(드라이버에 메서드가 없음 등)는
  원인을 담은 `SQLException("Cannot read the query plan")`으로 던진다. `CubridPlanAnalyser`가 이미 `SQLException`을 `DBCException(e, 실행 문맥)`으로
  바꾸고, 계획 화면(`SqlPlanExplainer.explain`)은 그 오류를 계획 자리에 보인다. 쓰지 않게 된 기록기를 지웠다.
- 분할 값 `CubridPartition.isNumericColumn`: 분할 열을 읽지 못하면(`DBException`) 숫자가 아닌 열로 보아, 테이블 DDL의 `VALUES LESS THAN (100)`이
  `('100')`이 되었다. 이제 그 오류를 던진다. 생성자가 `DBException`을 선언하고, 파티션 캐시의 `fetchObject`가 이미 선언하며
  `JDBCObjectCache.loadObjects`가 다시 던지므로 파티션 목록 읽기(Partitions 폴더, 테이블 DDL의 `PARTITION BY`)가 오류로 멈춘다. 분할 식이 열 이름이
  아니어서 열이 없는 경우(`getAttribute`가 null)는 전처럼 숫자가 아닌 열로 본다.
- 같은 모양 찾기(ext.cubrid의 모든 `catch`): 기록만 하고 계속하는 곳은 이제 `CubridDataSource.initialize`와 `CubridSQLDialect`뿐이다(사용자 결정 대기).
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 연결 없는 `CubridDataSource`와 가짜 JDBC 개체로 네 곳을 부른다. 앱 밖이라 플랫폼은 설정 저장소만
  주는 가짜이고, SQL 서식기는 없어 글을 그대로 돌려준다. 고치기 전 클래스는 기준 커밋의 소스를 따로 컴파일해 클래스 경로 앞에 두었다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 뷰 DDL, 행 하나 | `create or replace view … as select …` | 같음 |
| 뷰 DDL, 행 없음 | `-- View definition not available` | `DBException` "View … definition not found" |
| 뷰 DDL, 준비 실패(`08S01`, -21003) | `-- View definition not available`, 기록만 | `DBDatabaseException` "SQL 오류 [-21003] [08S01]: …", 데이터 소스를 가짐 |
| 뷰 DDL, 실행 실패(`42000`, -494) | `-- View definition not available`, 기록만 | `DBDatabaseException` "SQL 오류 [-494] [42000]: …" |
| OID 값, OID 개체 | `@1024\|1\|0` | 같음 |
| OID 값, NULL | NULL(`NullPointerException` 스택이 찍힘) | NULL, 읽지 않음 |
| OID 값, `getOidString` 실패(`HY000`, -1) | NULL, 스택만 | `DBCException` "Cannot read the OID value", 실행 문맥과 원인 |
| OID 값, OID 개체가 아님 | NULL, 스택만 | `DBCException`, 원인 `NoSuchMethodException` |
| 실행 계획, 성공 | 계획 글, 노드 1 | 같음 |
| 실행 계획, 드라이버 실패(`42000`, -493) | 빈 글, 노드 1 | `DBCException` "SQL 오류 [-493] [42000]: …" |
| 실행 계획, 드라이버에 메서드 없음 | 빈 글, 노드 1 | `DBCException` "SQL 오류: Cannot read the query plan", 원인 `NoSuchMethodException` |
| 분할 열 숫자 / 글자 / 없음(식) | `(100)` / `('100')` / `('100')` | 같음 |
| 분할 열 읽기 실패(`08S01`, -21003) | `('100')`, 오류 없음 | `fetchObject`가 `DBDatabaseException` "SQL 오류 [-21003] [08S01]: …" |

- 확인하지 못한 것: CUBRID 시험 서버와 드라이버가 없어 실제 서버의 실패, 앱의 DDL 탭·결과 칸·계획 화면·Partitions 폴더의 오류 표시를 보지 못했다.
  그 화면들이 오류를 보이는 길은 코드로 보았다(위). Swing 제품에는 `oid_navigator`를 켜는 화면이 없어(옛 SWT CUBRID UI의 설정) 설정 저장소에 그 값이
  있을 때만 OID 값 처리기가 쓰인다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: CUBRID 뷰의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·Modify의
  정의 글, OID 열의 결과 표와 내보내기, CUBRID 실행 계획, 분할 테이블의 Partitions 폴더와 테이블 DDL.

## CUBRID 실행 계획의 닫지 않은 문장 (2026-12-22, 결함 691)

결함 689의 "남긴 것"에서 고친 것(`chromite/defect-691-cubrid-plan-statement`). 고치기 전 기준 `origin/command` 80420e3735.

- 증상: CUBRID의 Explain(쿼리 창의 실행 계획 `SqlPlanExplainer`, Agent의 계획 도구 `PlanTools`)이 계획마다 드라이버 문장을 하나 만들고 닫지 않았다.
  계획은 쿼리 창의 실행 문맥에서 연 세션으로 읽으므로 그 문장들이 사용자의 연결에 쌓인다.
- 근본 원인: `CubridPlanAnalyser` 생성자(고치기 전 `CubridPlanAnalyser.java:44`)가 `session.getOriginal().createStatement()`를
  `CubridStatementProxy.getQueryplan`에 바로 넘겼다. `getQueryplan`은 JDBC 밖의 드라이버 메서드라 세션이 감싼 문장(`JDBCStatement`)이 아닌 드라이버의
  문장을 쓴다. 세션을 닫아도 그 문장은 닫히지 않고, 받은 쪽(`getQueryplan`)도 닫지 않는다.
- 고친 것(ext.cubrid의 plan 꾸러미만): 문장을 만든 뒤 계획 읽기를 `try`/`finally`로 감싸 `DBUtils.closeSafely`로 닫는다. 성공해도, 드라이버가
  `SQLException`을 던져도, 그 밖의 실패에도 닫는다. 닫기가 실패하면 앱 로그에 기록만 하고 읽은 계획이나 읽기 오류를 그대로 둔다(Altibase 계획
  문장과 같은 규칙, 위 "Altibase 계열의 표준 오류 스택 추적"). 문장 만들기가 실패하면 닫을 것이 없고 전처럼 `DBCException`이다. 계획 글, 노드,
  비용, 오류는 바뀌지 않는다.
- ext.cubrid의 나머지 문장·결과 집합(코드로 봄): 모두 try-with-resources로 닫거나(`CubridDataSource`의 문자 집합·콜레이션·그룹 읽기, 추적 켜기,
  DBMS_OUTPUT 호출, `CubridMetaModel`의 스키마 목록·루틴 목록·뷰 DDL, `CubridPrivilage`의 그룹, `CubridProcedure`의 인자, `CubridUser`의 열 정보,
  `CubridStructureAssistant`) 캐시의 `prepare…Statement`가 돌려주어 공용 캐시가 닫는다. 그 가운데 준비한 뒤 매개변수를 넣는 곳(`CubridMetaModel`의
  테이블·열·고유 제약·시퀀스·동의어·테이블 트리거·스키마 트리거 목록, `CubridTable.PartitionCache`)은 매개변수 넣기가 실패하면 문장이 닫히지
  않는다. 드라이버 번들 전체의 같은 꼴로 "남긴 것"에 이미 있고 plan 꾸러미 밖이라 고치지 않았다.
- 확인(빌드한 번들, 서버·앱 실행 없음): 시험 코드가 연결 없는 `CubridDataSource`와 가짜 드라이버 연결 위에서 진짜 `CubridPlanAnalyser`를 만들고,
  연결이 내준 문장 수와 `close()`가 불린 수를 센다. 고치기 전 클래스는 기준 커밋의 소스를 따로 컴파일해 클래스 경로 앞에 두었다.

| 경우 | 결과(전후 같음) | 만든 문장 / 닫은 문장 전 → 후 |
|---|---|---|
| 성공 | 드라이버의 계획 글 그대로, 노드 1, 비용 1 | 1/0 → 1/1 |
| 드라이버 실패(`42000`, -493) | `DBCException` "SQL 오류 [-493] [42000]: …" | 1/0 → 1/1 |
| 드라이버의 확인하지 않은 예외 | `DBCException` "SQL 오류: Cannot read the query plan" | 1/0 → 1/1 |
| 드라이버에 `getQueryplan` 없음 | 같은 `DBCException` | 1/0 → 1/1 |
| 문장 만들기 실패(`08S01`, -21003) | `DBCException` "SQL 오류 [-21003] [08S01]: …" | 0/0 → 0/0 |
| 성공 뒤 닫기 실패 | 계획 글 그대로(고친 뒤 앱 로그에 닫기 오류) | 1/0 → 1/1 |
| 드라이버 실패 뒤 닫기 실패 | 드라이버의 `DBCException`(고친 뒤 앱 로그에 닫기 오류) | 1/0 → 1/1 |

- 확인하지 못한 것: CUBRID 시험 서버와 드라이버가 없어 실제 드라이버의 문장 수(서버 쪽 핸들)와 앱의 계획 화면을 보지 못했다. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: CUBRID 실행 계획(쿼리 창의 Explain, Agent의 계획 도구).

## 따옴표가 든 이름 벗기기 (2026-12-26, 결함 732)

테이블 복사에서 찾은 것(`chromite/task-732-quoted-names-in-copy`). 고치기 전 기준 `origin/command` cdb2509a59.

- 증상: 이름에 대상의 따옴표가 든 새 테이블(`a"b`)로 복사하면 `CREATE TABLE "a""b"`는 되고 바로 뒤에 "New table … not found in container"로 멈춰, 빈
  테이블만 남고 행이 복사되지 않는다.
- 근본 원인: 방언의 `getQuotedIdentifier`는 이름 안의 닫는 따옴표를 두 번 쓰는데 `getUnquotedIdentifier(이름)`은 바깥 따옴표만 벗기고 안쪽은 되돌리지 않았다.
  되돌리는 형태는 두 번째 매개변수로 골라야 했고 네 곳만 골랐다. 그래서 `DBUtils.getUnQuotedIdentifier`를 쓰는 `DatabaseTransferUtils.refreshDatabaseMappings`가
  `a""b`를 찾았다. 열 이름을 벗기는 `DatabaseMappingAttribute`도 같다. SQL Server 방언만 `]]`를 `]`로 줄이는 메서드를 따로 두어 맞았지만, 이 메서드는 따옴표가
  없는 이름의 `]]`까지 줄였고 SQL Server가 함께 받는 `"a""b"`는 되돌리지 못했다.
- 고친 것: `AbstractSQLDialect.getUnquotedIdentifier`가 벗긴 따옴표의 두 번 쓴 닫는 따옴표를 언제나 하나로 되돌린다. 고르는 매개변수가 있던 형태와 SQL Server의
  메서드는 쓸모가 없어져 지웠다. 따옴표로 싸이지 않은 이름과 안에 따옴표가 없는 이름은 결과가 전과 같다.
- 부르는 곳(모두 검색해 읽음): 받은 값은 SQL 글이나 매핑의 따옴표가 있을 수 있는 이름이고, 쓰는 곳은 메타데이터의 이름과 비교하거나 다시 따옴표를 붙인다. 둘 다 되돌린
  이름이 맞는 값이라 공통 자리를 고쳤다.

| 부르는 곳 | 벗긴 이름을 쓰는 곳 | 전 → 후(`"a""b"`) |
|---|---|---|
| 데이터 전송: `DatabaseTransferUtils`, `DatabaseMappingAttribute`, `DatabaseCopyMappings`, `DataImportWizard`, `DataImporterCSV` | 대상 테이블·열 찾기 | 못 찾음 → 찾음 |
| 쿼리 분석·자동 완성: `SQLSemanticProcessor`, `SQLCompletionAnalyzer`, `SQLSearchUtils`, `SQLScriptContext`, `SQLQueryExprType`, `SQLQueryRowsDataContext`, `SQLQueryConnectionDummyContext`, `SqlObjectNavigation` | 객체·열·별명 찾기 | 못 찾음 → 찾음 |
| 객체 읽기: `JDBCStructLookupCache`, `DBExecUtils`, `DBVEntity`, `PostgreExecutionContext`, `PostgreUtils`, `SQLServerSynonym`, `SQLServerGenericSynonym`, `SQLServerDataType`, `OceanbaseMySQLCatalog`, `OracleDataSource`, `CubridPrivilage`, `H2MetaModel` | 카탈로그의 이름과 비교 | 못 찾음 → 찾음(카탈로그 이름을 그대로 받는 곳은 같음) |
| Agent: `GetTableDetailsFunction`, `AIUtils` | 테이블·스키마 찾기 | 못 찾음 → 찾음 |
| 이름을 다시 쓰는 곳: `DBObjectNameCaseTransformer`, `SqlTemplateValues`, `YashanDBChangeUserPasswordManager`, `SQLCommandInclude` | 다시 따옴표를 붙이거나 글로 씀 | 두 번 겹친 이름 → 맞는 이름 |
| 전부터 되돌리던 곳: `SQLQuery`, `SQLUtils`, `SQLCommandSet`, `DatabaseTransferUtils`(키 이름) | 위와 같음 | 같음 |

- 확인(이 브랜치 빌드, 앱의 테이블 복사 마법사): 이름에 `"`, `]`, `` ` ``, 빈칸이 든 테이블·`chr_732_"in"`·보통 이름 여섯을 PostgreSQL → SQLite, SQL Server → PostgreSQL,
  MariaDB → SQL Server, PostgreSQL → MariaDB로(열 이름에도 `"`, `]`, `` ` ``). 24건이 모두 2행씩 들어갔고 대상에서 따로 읽어 맞춰 보았다. 고치기 전에는 14건이 실패했다: 테이블을
  못 찾은 5건, 열을 못 찾아 원본의 따옴표로 쓴 `INSERT`가 구문 오류로 멈춘 9건. 마법사가 만드는 DDL 24개는 고치기 전과 글자까지 같다.
- 확인하지 못한 것: 표의 다른 부르는 곳은 코드를 읽어 판단했고 화면에서 돌려 보지 않았다. Oracle과 다른 서버로의 복사도 돌려 보지 않았다.
- 남긴 것: 따옴표 문자열을 받는 정적 `DBUtils.getUnQuotedIdentifier(이름, 따옴표)`와 `SQLUtils.splitFullIdentifier`는 여기서 고치지 않았다(아래 "따옴표가 든 이름 싸기와
  나누기"에서 고침). 이름 자체가 따옴표로 시작하고 끝나는 객체(`"a"`가 이름)는 글만 보고는 따옴표를 붙인 `a`와
  구별할 수 없다(아래 "따옴표로 싸인 것처럼 보이는 이름").

## 따옴표가 든 이름 싸기와 나누기 (2026-12-26, 작업 744)

- 증상: SQLite에서 이름이 `a'b`인 테이블의 SQL이 `"a''b"`로 나와 없는 테이블을 가리켰다. 백틱만 쓰는 방언(Hive, Databricks)은 이름 안의 백틱을 두 번 쓰지 않아 문장이
  깨졌다. `"a""b".t`를 나누면 두 부분이 아니라 세 부분이 되었다.
- 원인: `AbstractSQLDialect.quoteIdentifier`가 싸는 따옴표와 상관없이 방언이 아는 따옴표 중 `"`와 `'`만 두 번 썼다(SQLite 방언은 `'`도 안다). 이름 안에서 두 번 써야 하는 글자는 그 이름을 싸는 닫는 따옴표뿐이다.
  `splitFullIdentifier`는 첫 닫는 따옴표에서 이름을 끝냈고, 정적 `getUnQuotedIdentifier`는 따옴표를 떼기만 했다.
- 고친 것:
  - `AbstractSQLDialect.quoteIdentifier`: 싸는 따옴표만 두 번 쓴다. 방언이 따로 만든 것(`SQLServerDialectBase`의 `]]`, `MySQLDialect`)은 전과 같다. 여는 것과 닫는 것이 다른
    따옴표는 전처럼 그대로 싼다.
  - `DBUtils.getUnQuotedIdentifier(이름, 따옴표)`: 싸고 있는 한 쌍만 떼고 두 번 쓴 닫는 따옴표를 하나로 되돌린다. 방언의 `getUnquotedIdentifier`도 이것을 쓴다.
  - `SQLUtils.splitFullIdentifier`: 두 번 쓴 닫는 따옴표는 이름의 글자로 본다. `keepQuotes`면 적힌 그대로 준다.
- 정적 메서드와 `splitFullIdentifier`를 부르는 곳(모두 검색해 읽음). 나눈 이름은 카탈로그의 이름과 비교하거나 다시 싸므로 공통 자리를 고쳤다.

| 부르는 곳 | 나눈 이름을 쓰는 곳 |
|---|---|
| `SchemaComparer`(형식 이름) | 두 쪽을 같은 방법으로 나눠 비교 |
| `SQLServerTableColumn`, `PostgreStructValueHandler`, `PostgreUtils` | 형식 이름을 카탈로그의 형식과 맞춤 |
| `SQLCompletionAnalyzer`, `SQLScriptContext` | 테이블을 이름으로 찾음 |
| `ERDAssociation` | JOIN 열 이름으로 열을 찾음 |
| `SQLQuery`, `SQLIdentifierDetector` | 따옴표를 남겨(`keepQuotes`) 부분으로 나눔. 부분의 수가 맞게 됨 |
| `SQLSemanticProcessor` | 별명의 따옴표를 떼고 다시 붙임(한 글자 따옴표 문자열을 받는 다른 형태, 바꾸지 않음) |

- 확인: `'` `"` `` ` `` `]` `.`과 빈칸을 섞은 이름 14개를 SQLite·PostgreSQL·SQL Server·MariaDB·Oracle의 방언으로 싸고, 벗기고, `스키마.테이블`로 나눠 원래 이름과 맞춤. 틀린
  이름이 SQLite 7개, PostgreSQL·Oracle 6개, MariaDB 3개, SQL Server 2개에서 모두 0개가 되었다. SQLite 파일에 그런 이름의 테이블·열·인덱스를 만들어 빈 파일과 비교하고, 만든 스크립트를
  쿼리 창에서 실행하면 대상에 같은 이름으로 만들어지고, 다시 비교하면 테이블·열·키·인덱스가 같다.
- 확인하지 못한 것: Hive, Databricks(서버 없음). Spanner는 이름에 백틱을 쓸 수 없어 해당이 없다.

## Exasol의 글 없는 오류 (2026-12-27, 작업 781)

- 증상: Exasol 연결에서 글이 없는 오류(`getMessage()`가 null)가 나면 원래 오류 대신 `NullPointerException`이 보인다.
- 원인: Exasol은 SQLState가 없어 `ExasolDataSource.discoverErrorType`이 오류의 글로 종류를 정하는데, null인지 보지 않고 `contains`를 불렀다.
- 고친 것: 글이 없으면 빈 글로 본다. 어느 종류에도 맞지 않으므로 다른 DB처럼 공통 판정(`JDBCDataSource`)이 정한다.
- 같은 원인의 다른 경우: `discoverErrorType`을 재정의한 나머지(Altibase, DB2, GBase 8s, HANA, Hive, SQL Server, MySQL, Oracle, PostgreSQL과 Redshift,
  SQLite, Timeplus, Trino)를 모두 읽었다. 오류 번호나 SQLState를 쓰거나, 글을 쓰기 전에 비었는지 보거나, 상수의 `equals`로 견주므로 같은 결함이 없다.
## ClickHouse의 취소 오류 (2026-12-27, 작업 786)

- 증상: ClickHouse에서 문장 취소가 실패해도 알 수 없다. 문장은 서버에서 계속 돈다.
- 원인: `ClickhouseDataSource.cancelStatementExecute`가 드라이버의 취소 오류를 모두 잡아, 세션이 바쁘다는 오류(`Code: 373`)만 새 세션의
  `KILL QUERY`(`fallbackForServerID`)로 다시 하고 나머지는 버렸다. 글이 없는 오류(`SQLException`이 아닌 드라이버 오류)에서는
  `getMessage().contains`가 NPE를 내어 원래 오류를 덮었다.
- 고친 것
  - 바쁜 세션이 아닌 오류는 호출자에게 던진다. `SQLException`은 `JDBCDataSource`가 만든 `DBDatabaseException` 그대로, 드라이버의 런타임 오류는
    Oracle처럼 `DBDatabaseException`에 담는다. 문장 여러 개를 취소하는 호출자는 `DBException`만 잡고 다음 문장으로 넘어가기 때문이다. 드라이버가 취소를 지원하지 않는 오류는 전처럼 `JDBCDataSource`가 무시한다. 던진 오류는 다른 DB처럼
    `AbstractJob`의 취소 작업이 로그에 쓰고 작업의 오류로 돌려준다. 세션 취소(`JDBCConnectionImpl.cancelOpenStatements`)는 문장마다 로그에 쓴다.
  - 새 세션의 취소가 실패하면 전에도 `DBCException`으로 던졌다. 다만 드라이버가 쿼리 ID를 주지 않으면 `query_id='null'`로 보내 아무것도 멈추지 않고
    성공했다. 이제 오류다.
- 같은 원인의 다른 경우: `cancelStatementExecute`를 재정의한 것은 Oracle뿐이고 모든 오류를 던진다. `cancelCurrentExecution`을 재정의한
  PostgreSQL과 Oracle도 그렇다. ClickHouse 데이터 소스의 나머지 `catch`는 원인을 담아 던지거나 로그에 쓴다.
- 확인하지 못한 것: ClickHouse 서버와 드라이버가 없어 가짜 문장으로 메서드만 불렀다. `KILL QUERY`가 맞는 쿼리를 찾지 못한 경우(이미 끝남, 권한 없음)는
  결과를 읽지 않아 여전히 알 수 없다.

## ClickHouse의 읽기 전용 연결 (2026-12-27, 작업 788)

- 증상: 읽기 전용 연결에서 `SET readonly=1`이 실패해도 연결이 열린다. 서버의 세션은 쓸 수 있는데 사용자는 알 수 없다.
- 원인: 드라이버 0.8 이상은 `setReadOnly`가 듣지 않아 `ClickhouseDataSource.openConnection`이 직접 설정하는데, 오류를 로그에만 남겼다.
- 다른 DB의 규칙: 드라이버가 `setReadOnly(true)`를 거절하면 `JDBCDataSource.openConnection`이 서버의 글로 연결을 실패시킨다. 앱의 판단
  (`SQLReadOnlyCheck`)은 쓰는 문장과 편집만 막고, 프로시저 호출처럼 분류하지 못하는 문장은 서버로 보내므로 서버의 읽기 전용을 대신하지 못한다.
- 고친 것: 설정이 실패하면 세션의 `readonly`를 읽는다. 1이나 2면 사용자 프로필이 이미 읽기 전용으로 만든 세션이라(그래서 바꿀 수 없다) 그대로 연다.
  0이거나 읽지 못하면 연 연결을 닫고 다른 DB처럼 `DBCConnectException`으로 실패시킨다. 2는 `SET`과 임시 테이블 만들기, `RESTORE`를 허용하는 서버의
  읽기 전용이며, 더 엄격한 1로 바꿀 방법이 없다.
- 확인하지 못한 것: ClickHouse 서버와 드라이버가 없어 가짜 연결로 메서드만 불렀다.

## MySQL 읽기 전용 세션의 DB 바꾸기 (2026-12-27, 작업 789)

- 증상: 읽기 전용 연결의 세션이 현재 DB를 바꾼 뒤 알림 없이 쓸 수 있게 남을 수 있었다.
- 원인: `MySQLExecutionContext.setDefaultCatalog`가 `USE`를 보내는 동안 읽기 전용을 끄고 다시 켰는데, 다시 켜기가 실패하면 디버그 로그만 남겼다. 끄는 것은
  읽기 전용 세션에서 `USE`를 거절하는 옛 MySQL 드라이버(#9167, Connector/J 5.1) 때문인데 모든 드라이버에서 껐다.
- 측정: MariaDB Connector/J 3.5.10(MariaDB 11.8)과 MySQL Connector/J 9.7.0·8.2.0(MySQL 8.4)은 읽기 전용 세션에서 `USE`를 보낸다. 자동 커밋이든 열린 트랜잭션
  안이든 같고, 서버의 `transaction_read_only`는 1로 남는다.
- 고친 것: 먼저 그대로 `USE`를 보낸다. 드라이버(서버 오류 번호 없음)나 서버(1792)가 읽기 전용이라서 거절할 때만 읽기 전용을 끄고 다시 보낸 뒤 켠다. DB가 없거나 권한이
  없다는 오류에는 끄지 않는다. 다시 켜지 못하면 읽기 전용 연결을 열 때의 규칙처럼 세션을 닫고 서버의 글로 실패한다(`DBCConnectException`). 닫힌 세션은 다음에 쓸 때
  새 읽기 전용 세션으로 열린다.
- 열린 트랜잭션: 읽기 전용을 끄고 켜도 이미 시작한 트랜잭션의 읽기 전용은 바뀌지 않고, `USE`는 트랜잭션을 시작하지도 끝내지도 않는다. 세션을 닫게 되면 그 트랜잭션도
  끝나는데, 읽기 전용이라 잃을 변경은 없다.

| 경우(MariaDB와 MySQL 같음) | 전 | 후 |
|---|---|---|
| `USE`, 자동 커밋과 열린 트랜잭션 | 끄기, `USE`, 켜기 | `USE`만 |
| `USE`를 거절하는 드라이버 | 끄기, `USE`, 켜기 | `USE`(거절), 끄기, `USE`, 켜기 |
| 그 드라이버가 다시 켜기를 거절 | DB가 바뀌고 `INSERT`가 됨(MariaDB) | 오류, 세션 닫힘, 새 세션은 읽기 전용 |

- 같은 규칙을 다시 열거나 새로 여는 세션이 받는 DB와 연결 설정의 DB에도 쓴다(작업 792, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)
  "읽기 전용 연결의 다시 연결 뒤의 DB").
- 확인하지 못한 것: Connector/J 5.1.49("MySQL 5 (Legacy)")가 없어, 거절하는 두 경우는 실제 연결을 감싸 만들었다.

## SQL Server 문자열의 줄 이음 (2026-12-27, 작업 857)

- 증상: 역슬래시 바로 뒤에서 줄이 바뀌는 값(`cd C:\dir\` 다음 줄 `xcopy …`)으로 만든 SQL을 실행하면 역슬래시와 줄바꿈이 없는 값이 들어갔다. 오류나 경고는 없다.
  키가 그런 값이면 만든 SELECT·UPDATE·DELETE와 필터가 행을 찾지 못했다.
- 원인: T-SQL은 문자열 리터럴에서 줄 끝의 `\`를 줄 이음으로 읽어 `\`와 줄바꿈(LF, CRLF)을 함께 지운다(Microsoft 문서 "Backslash (Line Continuation)").
  홀로 있는 CR 앞에서는 문서에 없지만 `\`만 지운다(SQL Server 2022에서 잼). 앱은 작은따옴표만 겹쳤다.
- 고친 것: `SQLServerUtils.escapeLiteral`이 리터럴 안의 글을 만든다. `\`+줄바꿈은 `\\`+줄바꿈+줄바꿈, `\`+홀로 있는 CR은 `\\`+CR로 쓴다. 서버가 더한 쪽을 지우고 값이 남는다.
  나머지 역슬래시(값 끝, 따옴표 앞, 다른 글자 앞)는 그대로다.
- 리터럴을 `N'…\' + N'…'`로 나누지 않는다. `+`로 이은 글은 8,000바이트에서 잘린다.
- 방언(`SQLServerDialectBase.escapeString`)이 쓰므로 SQL 생성, SQL INSERT·IN 복사, SQL 내보내기, 저장 미리 보기, 필터, 설명(MS_Description), 이름 바꾸기, 인덱스 정의
  읽기가 전용 모델과 일반 모델에서 모두 고쳐진다. 방언 없이 T-SQL을 쓰는 에이전트(`SQLServerAgentSql`), 백업·복원(`SQLServerBackupRestore`), 서버 로그
  검색(`SQLServerLogDialect`), 유지 관리(`SQLServerMaintenanceDialect`)는 같은 메서드를 직접 부른다.
- 값과 서버가 받은 값(`¶`는 줄바꿈):

| 값 | 전의 리터럴 → 서버의 값 | 지금의 리터럴 → 서버의 값 |
|---|---|---|
| `a\¶b` (LF, CRLF) | `N'a\¶b'` → `ab` | `N'a\\¶¶b'` → `a\¶b` |
| `a\` CR `b` | `N'a\` CR `b'` → `a` CR `b` | `N'a\\` CR `b'` → `a\` CR `b` |
| `a\\¶b` | `N'a\\¶b'` → `a\b` | `N'a\\\¶¶b'` → `a\\¶b` |
| `end\` | `N'end\'` → `end\` | 같음 |

- 되돌리기 스크립트와 테이블 비교 스크립트는 전에도 맞았다. 줄바꿈과 그 앞의 `\`를 `NCHAR`로 써서 리터럴에 두 글자가 이어지지 않는다(`SQLUndoText.concatenate`).
- 바꾸지 않은 것:
  - 모듈 본문(프로시저·뷰·함수·트리거)과 서버가 돌려준 기본값·CHECK·계산 열·필터 인덱스의 식은 이미 T-SQL 글이라 그대로 쓴다. 본문에 `\`+줄바꿈이 든 리터럴이 있으면
    서버의 원본도 이어진 값으로 동작하고, 그 글로 다시 만든 개체도 같다. 기본값과 CHECK는 값을 맞게 쓴 리터럴로 만들어도 서버가 풀어 쓴 글(`(N'a\¶b')`)로 저장하고
    그 글을 다시 읽어 `ab`로 쓴다. 서버의 동작이라 앱이 고칠 수 없다.
  - Babelfish는 `\`와 줄바꿈을 글자로 둔다(AWS 문서 "T-SQL differences in Babelfish"). 방언이 전과 같은 글을 쓴다.
  - Sybase ASE의 방언도 전과 같은 글을 쓴다. ASE 문서에 줄 이음이 있지만 지워지는 글자를 확인하지 못했고 시험할 서버가 없다.
- 한계(26.6.0까지): 쿼리 창에 연 파일과 `@include` 파일은 홀로 있는 CR을 LF로 읽어, `\`+CR 값은 `\`만 남았다. 작업 1325부터 줄바꿈을 그대로 둔다(아래 "문자열 안의 홀로 있는 CR").
- 확인하지 못한 것: Azure Synapse와 Fabric 웨어하우스. 줄 이음 문서의 대상에 없고, SQL Server로 보고 쓴다.

## 문자열 안의 홀로 있는 CR (2026-12-27, 작업 858)

- 증상: 스크립트의 문자열에 홀로 있는 CR(뒤에 LF가 없는 CR)이 있으면 서버에 CRLF가 저장됐다. 오류나 경고는 없다. 따옴표 이름에 있으면 다른 이름이 되어 열을 찾지 못했고,
  SQLite는 없는 `"이름"`을 문자열로 읽어 말없이 그 글을 넣었다.
- 원인: `SQLScriptParser`가 실행할 문장의 모든 홀로 있는 CR에 LF를 붙였다(`SQLUtils.fixLineFeeds`). 이 일은 줄 주석에 필요하다. 파서는 CR에서 `--` 주석이 끝난다고 보지만 서버는
  다르다:

| `select 1 -- x` CR `+ 1` | 결과 |
|---|---|
| PostgreSQL 17, SQL Server 2022 | 2 (CR이 주석을 끝냄) |
| MySQL 8.4, MariaDB 11.8 (`#` 주석도), Oracle 26ai, SQLite 3.54 | 1 (CR 뒤의 글이 말없이 주석이 됨) |

- 공백 자리의 CR은 여섯 서버 모두 공백으로 읽는다.
- 고친 것: `SQLScriptParser.fixLineFeeds`가 문장을 같은 규칙으로 다시 읽어 다음 토큰의 CR을 둔다. 나머지(줄 주석, 공백)는 LF로 바꾼다
  (아래 "CR로 끝낸 주석 뒤의 매개변수 자리").
  - 문자열(`'…'`, `E'…'`, MySQL `"…"`, Oracle `q'[…]'`, 문자열로 읽는 `$$…$$`)과 따옴표 이름(`"…"`, SQL Server `[…]`, MySQL 백틱).
  - 코드로 읽는 달러 따옴표 본문. 본문은 서버에게 문자열이고, PL/pgSQL은 그 안의 `--` 주석을 CR에서 끝낸다.
  - 여러 줄 주석. 줄 끝으로 닫히지 않아 바꿀 까닭이 없고, MySQL의 `/*!40000 … */` 안에는 실행되는 문자열이 있다.
- 토큰은 방언의 규칙이 정한다(스캐너를 따로 두지 않는다). 고칠 CR이 없는 문장은 다시 읽지 않는다.
- 실행하는 길과 저장된 값(`'a` CR `b'`):

| 길 | 전 | 지금 |
|---|---|---|
| SQL 스크립트 작업, 에이전트 `runScript` | CRLF | CR |
| 쿼리 창(스크립트, 커서 문장, 선택), 편집기 문서에 CR이 있을 때 | CRLF | CR |
| SQL Server의 문장이 둘 이상인 배치(쿼리 창, `runScript`), 에이전트 `runSql`의 한 문장 | CR | 같음 |
| 쿼리 창에 연 파일, `@include` 파일 | LF (읽을 때 줄바꿈을 `\n`으로 맞춤) | 같음. 작업 1325부터 CR ([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "줄바꿈") |
| 편집기에 끌어 놓은 글 | LF (읽을 때 줄바꿈을 `\n`으로 맞춤) | 같음 |

- 되돌리기 스크립트는 문장에 줄바꿈 글자를 쓰지 않아(`SQLUndoScript`가 거절) 이 일과 상관없다. 네이티브 클라이언트의 스크립트 파일 실행은 파서를 쓰지 않는다.
- 모듈 본문(`CREATE PROCEDURE` 등): PostgreSQL의 달러 따옴표 본문은 쓴 글 그대로 저장된다. SQL Server, MariaDB, Oracle은 본문도 코드라 줄 끝의 CR은 LF로 저장되고
  본문 안 문자열의 CR은 남는다. Oracle과 MariaDB는 줄 끝을 바꾸지 않으면 `--` 주석이 있는 본문이 깨진다(PLS-00905, 구문 오류).
- 파서의 문장이 아니라 받은 글을 그대로 보내는 길은 아래 "원문을 보내는 길의 홀로 있는 CR".

## 원문을 보내는 길의 홀로 있는 CR (2026-12-27, 작업 860)

- 증상: 에이전트가 `DELETE FROM t -- 글` CR `WHERE id = 1`을 `runSql`로 실행하면 MariaDB, Oracle, SQLite에서 모든 행이 지워졌다. 확인 질문과 도구의 검사는 WHERE가 있는
  문장으로 읽었고 오류나 경고는 없었다. 읽기에서는 조건이 빠진 결과가 나왔다.
- 원인: 앱은 글을 스크립트 파서로 판단하고(CR이 줄 주석을 끝낸다), 서버에는 받은 글을 그대로 보냈다. 그 서버들은 LF에서만 주석을 끝낸다(위 표). 파서가 만든 문장은 줄 끝을
  LF로 맞춰 보내므로 쿼리 창, `runScript`, SQL 스크립트 작업, 예약 쿼리, `@ai`에는 이 결함이 없다.
- 고친 것: 위 절의 변환을 한 문장에도 쓸 수 있게 `SQLScriptParser.fixLineFeeds(DBPDataSource, String)`로 열고, 받은 글을 보내는 길이 판단하기 전에 부른다. 판단한 글, 행을
  세는 글, 보내는 글이 같다. 거절 대신 변환을 쓰는 까닭은 뜻이 분명한 문장이고 파서를 거치는 길이 이미 그렇게 하기 때문이다. 문자열과 따옴표 이름의 CR은 그대로 간다.

| 길 | 부르는 곳 |
|---|---|
| 에이전트 `runSql`(행 수 세기와 되돌리기 스크립트 포함), `runReadOnlySql`, `runLibraryQuery`, `validateSql`, `explainQuery`, `getActualPlan`, `comparePlans`, `whatIfIndex`, `compareQueryResults`, `exportData`, `changeSchema`의 `createView` | `AgentSqlClassifier.stripTrailingDelimiter`: 모든 도구가 문장을 다듬는 자리이고 분류(`classify`, `access`)도 같은 글을 본다 |
| 에이전트 `sampleRows`·`countRows`의 `where`, `orderBy` | `DataTools` |
| 결과를 다시 읽는 쿼리와 저장한 내보내기 작업의 쿼리, 그 필터 | `SQLQueryDataContainer.readData` |
| 테이블 데이터의 필터 조건(읽기, 행 수) | `JDBCTable` |
| 연결의 시작 쿼리 | `JDBCExecutionContext.filterBootstrapQueries` |
| 대시보드 차트 질의 | `DashboardSampler` |
| 라이브러리 매개변수의 조회 쿼리 | `QueryParameterLookup` |

- 아래 다섯 길의 글은 앱의 입력 칸에서는 CR이 들어가지 않는다(편집 칸이 줄바꿈을 `\n`으로 맞춘다). 설정 파일, 가져온 파일, 회사 정책 파일이 CR을 넣을 수 있다.
- 연결하지 않은 연결의 문장은 방언이 없어 바꾸지 않고 판단만 한다. 실행기는 연결한 뒤 다시 판단한다.
- 원문을 그대로 두는 곳:
  - 문장이 둘 이상인 SQL Server 배치(`SQLScriptBatches`): SQL Server는 CR에서 주석을 끝내므로 판단한 뜻과 같고, `ERROR_LINE`이 홀로 있는 CR을 줄로 세지 않아 오류 줄이 문서의
    줄과 맞는다. 같은 길을 쓰는 Sybase ASE는 시험할 서버가 없어 확인하지 못했다.
  - 서버에서 읽은 정의를 다시 보내는 DDL(뷰, 트리거 등): 서버가 이미 자기 규칙으로 읽은 글이라 바꾸면 뜻이 달라진다.

## 이름을 바꾼 현재 데이터베이스 (2026-12-27, 작업 855)

SQL Server 세션의 문맥(`SQLServerExecutionContext`)은 현재 데이터베이스를 이름으로 기억한다. 그 데이터베이스의 이름을 탐색기에서 바꾸면 세션은 새 이름의
데이터베이스에 그대로 있는데 문맥은 옛 이름을 갖고 있었다. 그 이름은 목록에 없으므로 현재 데이터베이스가 "없음"이 되고, 새 쿼리 창은 옛 이름으로 `USE`를 보내다 실패해
연결의 기본 데이터베이스에서 열렸다.

`SQLServerDatabaseManager`의 이름 바꾸기 문장이 성공하면 그 세션의 현재 데이터베이스를 다시 읽는다(`afterExecute`). 다른 세션은 볼 필요가 없다. 서버는 다른 세션이
쓰는 데이터베이스의 이름을 바꾸지 않는다(5030).

다른 DB는 해당하지 않는다. PostgreSQL 스키마는 이름을 바꾸면 서버의 `search_path`가 옛 이름을 그대로 가져 세션이 `public`으로 가고, 모델도 `public`이라고 말한다(실제 서버에서 확인).

## MySQL·MariaDB의 역슬래시가 든 이름 (2026-12-27, 작업 854)

- 증상: 역슬래시가 든 이름이 앱이 쓰는 모든 문장에서 두 개로 나갔다(열 `b\s`가 `` `b\\s` ``). Schema Compare는 `b\\s`라는 다른 이름의 테이블·열을 만들었고, 있는 테이블의
  변경, DDL 보기, 격자의 INSERT·UPDATE·DELETE는 1146(없는 테이블)이나 1054(없는 열)로 실패했다.
- 원인: `MySQLDialect.quoteIdentifier`가 이름을 문자열 리터럴처럼 이스케이프했다. MySQL과 MariaDB는 역따옴표 안에서 역따옴표만 두 번 쓰고, 역슬래시는 보통 글자로 읽는다.
  이름을 읽는 쪽(`getUnquotedIdentifier`)은 역슬래시를 그대로 두므로 쓰고 읽은 이름도 서로 달랐다.
- 고친 것: `MySQLDialect`의 `quoteIdentifier`를 지워 모든 방언의 것(`AbstractSQLDialect`: 싸는 따옴표만 두 번)을 쓴다. 테이블, 열, 인덱스, 키, 외래 키의 이름이
  함께 고쳐진다. 역따옴표를 직접 쓰는 곳(`MySQLDatabaseManager`, `MySQLViewManager`, `MySQLView`)은 전부터 역슬래시를 그대로 쓴다.
  문자열 값의 이스케이프(`escapeString`)는 전과 같다.
- 확인(MySQL 8.4, MariaDB 11.8, 둘 다 MariaDB 드라이버): 이름 `b\s`, `p\_q`, `d\\d`, `` q`\' ``가 든 테이블 두 개(기본 키, 고유 키, 인덱스, 외래 키)와 없는 열을 Schema Compare
  스크립트로 만든 뒤 다시 비교하면 차이가 없다. 격자가 쓰는 INSERT·UPDATE·DELETE가 한 행씩 바꾸고, 역슬래시로 끝나는 테이블·열 이름(`v\`)도 그렇다. DDL을 읽는다.
- 확인하지 않은 것: MySQL Connector/J, TiDB와 이 방언을 쓰는 다른 데이터베이스(같은 코드로 쓴다).

## MySQL·MariaDB 문자열의 물음표 앞 역슬래시 (2026-12-27, 작업 864)

- 증상: 앱이 쓴 SQL에서 물음표 바로 앞의 역슬래시가 사라졌다. 값 `a\?b`가 `a?b`로, `a\\?b`가 `a\?b`로 저장되고, 그런 키로는 행을 찾지 못했다. 오류나 경고는 없다.
- 원인: `MySQLDialect.escapeString`이 `\_`, `\%`와 함께 `\?`의 역슬래시도 하나로 두었다. 서버는 리터럴에서 `\_`와 `\%`만 그대로 두고 `\?`는 `?`로 읽는다.
  `?`는 upstream이 탐색기 필터의 와일드카드(`x\?z`)를 위해 넣은 것이다(dbeaver #9719). 지금 포함 필터는 `?`를 먼저 `_`로 바꾸고
  (`SQLUtils.makeSQLLike`), 제외 필터는 글을 그대로 보내지만 `LIKE`가 `\?`와 `?`를 같게 읽어 어느 쪽도 이 예외가 필요 없다. JDBC 드라이버와는 관계가 없다.
- 고친 것: `?` 앞의 역슬래시도 두 번 쓴다. `\_`와 `\%`는 전과 같다(하나로 쓰든 둘로 쓰든 같은 값이다).
- 영향이 있던 곳: 이 메서드로 값을 쓰는 모든 문장. 행의 INSERT·UPDATE·DELETE, SQL 생성·복사·내보내기, 설명(COMMENT), 이벤트, 보안 화면의 암호. 보안 화면에서 `\?`가 든 암호를 넣으면
  `CREATE USER`와 `ALTER USER`가 역슬래시가 없는 다른 암호를 정했다. 그렇게 만든 계정은 입력한 암호로 로그인할 수 없으므로 암호를 다시 정해야 한다.
- 확인(MySQL 8.4, MariaDB 11.8): 값 18개(`\?`, `\\?`, `\_`, `\%`, `\\_`, 끝의 `\`와 `\\`, `\'`, `\\'`, `'`, `\n`, 줄바꿈 앞의 `\`, 한글)의 리터럴을 서버가 같은 값으로 읽고 키로 찾는다.
  고치기 전에는 `\?`가 든 네 개가 달랐다. 만든 INSERT·UPDATE·DELETE를 그대로 실행해 확인했다(MariaDB의 JSON 열 포함). 암호는 만든 문장만 보았고 계정은 만들지 않았다.
- 남은 것: `unEscapeString`은 `escapeString`의 반대가 아니다(` `` `를 `` ` ``로 바꾸고 `\'`, `\n`을 풀지 않는다). 이것을 쓰는 `SQLUtils.unQuoteString`을 부르는 곳이 없어 고치지 않았다.
  `NO_BACKSLASH_ESCAPES` 세션에서는 전처럼 역슬래시가 두 개로 들어간다.

## MySQL·MariaDB의 역따옴표가 든 데이터베이스 이름 (2026-12-27, 작업 865)

- 증상: 역따옴표가 든 데이터베이스를 만들거나 바꾸거나 지우면 이름의 나머지가 SQL로 나갔다. 대개 문법 오류(1064)였지만, 이름이 ``chr_865` #``인 데이터베이스를 지우면
  `chr_865`가 지워졌고(두 서버에서 확인), ``chr_865` CHARACTER SET latin1 #``를 만들면 `chr_865`가 latin1로 만들어졌다. 그런 데이터베이스의 프로시저·함수 DDL 글도 실행할 수 없었다.
- 원인: `MySQLDatabaseManager`의 CREATE·ALTER·DROP과 `MySQLProcedure.normalizeCreateStatement`가 이름의 역따옴표를 두 번 쓰지 않고 역따옴표로 싸기만 했다.
- 고친 것: `MySQLUtils.quoteName`이 이름의 역따옴표를 늘 두 번 쓴다. 네 곳이 이것을 쓴다. 역따옴표가 없는 이름의 문장은 전과 같다.
- 방언의 따옴표(`getQuotedIdentifier`)를 쓰지 않은 이유: 역따옴표로 시작해 역따옴표로 끝나는 이름은 이미 싼 것으로 보고 그대로 돌려준다. 데이터베이스 `` `chr_865q` ``를 지우는 문장이
  `chr_865q`를 가리키게 된다.
- 역따옴표를 직접 쓰는 다른 곳은 맞게 쓴다: `MySQLView`, `MySQLViewManager`, `MySQLPackage`, `SQLUndoTableMySQL`. `MySQLLockManager`의 테이블 이름은 보여 주기만 한다.
- 확인(MySQL 8.4, MariaDB 11.8): 위 이름과 ``chr_865`x``, `chr_865\s`를 만들고 지우면 그 데이터베이스만 생기고 없어진다. ALTER는 두 이름으로 확인했다(MySQL은 문장이 맞은 데이터베이스에
  닿은 뒤 아래 이유로 거절했다). 루틴의 DDL 글이 서버가 읽는 이름이다.
- 남은 것(고치지 않음):
  - 방언의 "이미 싼 이름" 판단은 테이블 같은 다른 개체의 이름에도 쓰인다. 모든 데이터베이스가 함께 쓰는 코드다(`AbstractSQLDialect.getQuotedIdentifier`).
    작업 869에서 고침(아래 "따옴표로 싸인 것처럼 보이는 이름").
  - MySQL에서 데이터베이스의 문자 집합만 바꾸면 전의 정렬 규칙을 함께 써서 서버가 1253으로 거절한다.
  - `MySQLUser.getFullName`은 사용자 이름의 작은따옴표를 두 번 쓰지 않는다(`SHOW GRANTS FOR`). 코드로만 보았다.

## CR로 끝낸 주석 뒤의 매개변수 자리 (2026-12-27, 작업 861)

- 증상: 홀로 있는 CR이 줄 주석을 끝낸 문장에서 그 뒤의 매개변수 값이 앞쪽으로 밀려 들어갔다. `select 1 -- n` CR `+ :a, :b`에 11을 넣으면 `+11a`, `11b`가 됐다. CR 하나마다
  한 글자씩 밀렸다. `${변수}`와 서버가 문자 자리로 알리는 오류 위치(PostgreSQL, Oracle)도 같았다.
- 원인: 매개변수의 자리는 스크립트 글에서 재는데(`SQLScriptParser.extractScriptQueries`), 문장의 글은 CR을 CRLF로 늘려 자리가 달라졌다.
- 고친 것: `SQLUtils.fixLineFeeds`가 CR을 LF로 바꾼다. 문장의 길이가 스크립트와 같아 글에서 잰 자리가 모두 맞는다. 자리를 하나씩 고쳐 재는 대신 원인을 없앴다. 줄 주석은 여섯
  서버 모두 LF에서 끝난다.
- 확인(PostgreSQL 17, SQL Server 2022, MariaDB 11.8, Oracle 26ai, SQLite): `:이름`과 `${변수}`를 글로 채우는 길과 값으로 묶는 길, 문자열의 CR, CR 주석이 둘 이상인 스크립트.
- 모듈 본문의 줄 끝 CR은 SQL Server, MariaDB, Oracle에 LF로 저장된다(전에는 CRLF). 컴파일되고 실행된다. Schema Compare는 CRLF와 LF를 같게 보고(`DefinitionText`),
  DDL 탭은 줄바꿈을 LF로 맞춰 보이므로 둘 다 CRLF로 저장한 본문과 같게 본다.
- 오류 줄: 편집기는 LF만 줄로 센다. 문서에 홀로 있는 CR이 있을 때(앱의 여는 길과 붙여넣기는 넣지 않는다):

| 문장 뒤쪽의 오류 | 전 | 지금 |
|---|---|---|
| PostgreSQL, Oracle (문자 자리) | CR 수만큼 뒤 | 맞음 |
| SQL Server, 문장이 하나인 배치 (서버의 줄 번호) | CR 수만큼 아래 줄 | 같음 |
| SQL Server, 문장이 둘 이상인 배치 (CR을 그대로 보냄) | 맞음 | 같음 |
| MariaDB, SQLite (이름 오류에 위치 없음) | 문장의 첫 줄 | 같음 |

## MySQL·MariaDB의 역슬래시로 끝나는 이름 읽기 (2026-12-27, 작업 866)

- 증상: 역슬래시로 끝나는 이름(`` `e\` ``)이 든 글에서 앱이 닫는 역따옴표를 보지 못했다.
  - 뒤의 `;`를 보지 못해 두 문장이 하나로 나갔다. 읽기 전용 판단도 한 문장으로 보아 뒤에 있는 `DROP TABLE`을 쓰기로 보지 않았다.
  - 뒤의 `#` 주석을 지우지 못해 ``DELETE FROM `e\` # WHERE id = 1``에서 WHERE가 없다고 묻지 않았다.
- 원인: 문자열의 이스케이프 문자를 역따옴표로 싼 이름에도 썼다. MySQL과 MariaDB는 역따옴표 안의 역슬래시를 보통 글자로 읽는다. 읽는 곳이 둘이다: 스크립트 파서의 공통 규칙(`SQLRuleManager`)과
  `SQLUtils.maskDialectLineComments`.
- 방언마다 다르다(각 공식 문서): BigQuery와 ClickHouse의 이름은 문자열과 같은 이스케이프를 쓴다. Databricks 문서는 역따옴표를 두 번 쓰는 것만 적고 역슬래시는 말하지 않는다. 그래서 공통 규칙은 두었다.
- 고친 것:
  - `MySQLDialectRules`가 이스케이프 없는 역따옴표 규칙을 공통 규칙보다 앞에 둔다. TiDB처럼 `MySQLDialect`를 잇는 방언도 쓴다.
    큰따옴표는 기본 모드에서 문자열이라 전과 같이 역슬래시를 이스케이프로 읽는다.
  - `maskDialectLineComments`는 역따옴표 이름에서 이스케이프를 쓰지 않는다(작업 872부터 방언에 물어서). 이 메서드는 `--`가 아닌 한 줄 주석이 있는 방언에서만 일하고, BigQuery와 ClickHouse의 방언은 그렇지 않아 영향이 없다.
- 확인(MySQL 8.4, MariaDB 11.8 연결의 방언): 역슬래시로 끝나는 이름, `` `a``\` ``, `;`가 든 이름, 뒤에 주석이 있는 이름이 든 두 문장이 둘로 나뉜다. `'a\'; b'`와 `"a\"; b"`는 전과 같이 한 문자열이다.
  WHERE 확인과 읽기 전용 판단이 이름 `e`와 `e\`에서 같다.
- 남은 것(고치지 않음):
  - SQL 서식(`SQLTokensParser`)도 이름에 이스케이프를 썼다. 작업 872에서 고쳤다(아래 "SQL 포맷터와 역슬래시").
  - Hive, Databricks, Cloudera Impala의 방언은 이스케이프 문자가 있어 스크립트 파서의 공통 규칙이 같은 문제를 가질 수 있다(시험할 서버가 없다).

## MySQL·MariaDB 데이터베이스의 문자 집합만 바꾸기 (2026-12-27, 작업 870)

- 증상: 속성에서 데이터베이스의 문자 집합만 바꾸면 서버가 거절했다(1253). 정렬 규칙을 먼저 바꿀 수도 없다(목록에 지금 문자 집합의 것만 있다). 그래서 속성에서는 문자 집합을 바꿀 수 없었다.
  정렬 규칙이 앱의 목록에 없는 데이터베이스(아래 MariaDB)는 정렬 규칙을 보내지 않아 바뀌었다.
- 원인: ALTER DATABASE가 새 문자 집합과 전의 정렬 규칙을 함께 보냈다.
- 고친 것: `MySQLCatalog.AdditionalInfo.getDefaultCollation`은 정렬 규칙이 지금 문자 집합의 것이 아니면 그 문자 집합의 기본 정렬 규칙을 준다. 속성 창과 문장이 같은 값을 쓴다.
- 문자 집합을 넣을 때 정렬 규칙을 바꾸지 않는 이유(테이블의 `setCharset`은 바꾼다): 스크립트 미리 보기에서 취소하면 문자 집합만 되돌아가고 전의 정렬 규칙을 잃는다.
  같은 이유로, 새로 고치기 전에 문자 집합을 처음 것으로 다시 바꾸면 처음의 정렬 규칙이 함께 나간다. 미리 보기와 속성에 보인다.
- 이때 MariaDB의 `uca1400` 정렬 규칙은 앱의 목록에 없었다. 작업 876에서 고쳤다(아래 "MariaDB의 uca1400 정렬 규칙").
- 확인(MySQL 8.4, MariaDB 11.8, 속성 창이 쓰는 모델 명령으로): utf8mb4(utf8mb4_bin) → latin1 → utf8mb4, latin1 → utf8mb4, 문자 집합과 정렬 규칙을 함께, 정렬 규칙만, 같은 문자 집합 다시 고르기(문장 없음),
  취소하면 utf8mb4_bin이 그대로. 서버의 값이 보이는 값과 같다(목록에 없는 위 MariaDB 정렬 규칙은 빈칸). 속성 창을 눌러 보지는 않았다.
- 남은 것(코드로만 봄): 테이블과 열의 문자 집합을 속성에서 바꾸고 취소하면 정렬 규칙이 기본값으로 남는다(`MySQLTable`, `MySQLTableColumn`의 `setCharset`).

## MySQL·MariaDB의 작은따옴표가 든 사용자 이름 (2026-12-27, 작업 871)

- 증상: 탐색기에서 이름에 작은따옴표가 든 계정의 권한을 열면 문법 오류(1064)였다. 역슬래시로 끝나는 이름도 같았다. 이름의 나머지가 SQL로 나가므로 다른 계정의 권한이 보일 수도 있었다
  (이름이 `mysql.sys'@'localhost' -- `이면 `mysql.sys`의 권한을 읽었다).
- 원인: `MySQLUser.getFullName`이 이름과 호스트를 작은따옴표로 싸기만 했다.
- 고친 것: `SQLUtils.quoteString`으로 쓴다(작은따옴표와 역슬래시를 두 번). 이 메서드를 쓰는 곳은 `SHOW GRANTS FOR` 하나다. 화면에 보이는 이름은 `getName`이라 바뀌지 않는다.
- 확인(MySQL 8.4, MariaDB 11.8): 서버에 계정을 만들지 않고, 글자로 만든 행에서 `MySQLUser` 개체를 만들어 권한을 읽었다. `'`, `\`, `\'`, `"`, `` ` ``, `?`, `_%`가 든 이름마다 서버가 "그런 계정이 없다"(1141)고
  답하면서 그 이름을 그대로 적는다. 있는 계정(`mysql.sys`, `mariadb.sys`)의 권한은 전과 같이 읽힌다.
- 확인하지 못한 것: 그런 이름의 계정이 실제로 있을 때의 권한 목록. 보안 창은 `information_schema`의 `GRANTEE`를 이름을 그대로 싼 글과 비교하는데(`MySQLSecurityDialect.loadPrincipal`), 서버가 이 열에
  작은따옴표를 어떻게 쓰는지도 확인하지 못했다.

## 행 보안 정책의 이름 바꾸기 (2027-01-02, 작업 1390)

- 증상(26.6.0까지): PostgreSQL에서 스키마 `a`의 테이블 `t`에 있는 정책의 이름을 바꾸면 검색 경로에 있는 `public.t`의 같은 이름의 정책이 바뀌었다. 그런 정책이 없으면 서버가 거절했다.
- 원인: `PostgreTablePolicyManager`의 이름 바꾸기만 테이블을 스키마 없이 썼다(`ALTER POLICY p1 ON t RENAME TO p2`). 만들기, 고치기, 지우기는 전부터 스키마를 쓴다.
- 고친 것: 이름 바꾸기도 테이블의 전체 이름을 쓴다.

## 행 보안 정책의 역할 (2027-01-02, 작업 1396)

- 정책의 역할은 서버가 `pg_policies`에 준 이름이 기준이다. Chromite의 역할 목록에 없는 역할도 그 이름으로 보이고 DDL에 쓴다(`PostgreTablePolicy`).
- `CREATE POLICY`에서 `TO`가 없으면 모두(PUBLIC)에게 적용된다. 그래서 역할을 읽지 못한 정책은 정의를 만들지 않고 오류로 알린다. 테이블과 스키마의 DDL에는 그 정책 자리에 읽지 못했다는 주석이 남고
  나머지 정책은 그대로 쓴다(`PostgreTableManagerBase.addPolicyActions`). 새로 만드는 정책은 사용자가 고른 역할을 쓴다.
- 저장된 정책의 역할은 Chromite에서 고칠 수 없다. 조건을 고치는 `ALTER POLICY`는 `TO`를 쓰지 않아 서버의 역할을 그대로 둔다(`PostgreTablePolicyManager`).
- 역할을 쓰는 곳은 이 셋뿐이다(검색으로 확인). Agent의 도구는 테이블 DDL을 쓴다.

## 테이블 DDL의 FORCE ROW LEVEL SECURITY (2027-01-02, 작업 1399)

- PostgreSQL에서 행 보안은 테이블의 소유자에게 적용되지 않는다. `FORCE ROW LEVEL SECURITY`는 소유자에게도 적용하게 하는 설정이다(`pg_class.relforcerowsecurity`). 행 보안 사용(`relrowsecurity`)과 따로 저장된다.
- 테이블과 스키마의 DDL은 이 설정이 있으면 `ALTER TABLE … FORCE ROW LEVEL SECURITY`를 쓴다. 자리는 `ENABLE ROW LEVEL SECURITY` 바로 뒤, 정책 앞이다(`PostgreTableManagerBase.addObjectExtraActions`).
- 행 보안을 끈 테이블에 이 설정만 남아 있어도 쓴다. 나중에 켰을 때 원본과 같아야 하기 때문이다.
- 값은 테이블 목록을 읽는 질의에 이미 있어 문장을 더 보내지 않는다(`PostgreTable.isForceRowLevelSecurity`). 행 보안을 지원하는 서버(`supportsRowLevelSecurity`)에서만 읽는다.
- 속성 화면에는 보이지 않는다.

## 읽지 못한 권한 행의 로그 (2026-12-30, 작업 1377)

- `MySQLUser.getGrants`가 읽지 못한 `SHOW GRANTS`의 행과 모르는 권한의 이름을 26.6.0까지 로그에 그대로 썼다. 행에는 권한 말고 다른 것도 들 수 있으므로 이제 읽지 못했다는 것만 쓴다.
- `ext.mysql`에서 계정의 문장이나 권한 행을 로그에 쓰는 다른 곳은 없다(검색으로 확인). 화면에도 행을 그대로 보이지 않는다.

## MySQL·MariaDB 열의 문자 집합 바꾸기를 취소하기 (2026-12-27, 작업 873)

- 증상: 열의 문자 집합을 바꾸다 미리 보기에서 취소하거나 테이블 디자이너에서 되돌리면, 앱이 가진 열의 정렬 규칙이 문자 집합의 기본값으로 남았다. 그 뒤 새로 고치지 않고 주석 같은 다른 것을 고치면
  그 값이 함께 나가 서버의 정렬 규칙이 바뀌었다(MySQL 8.4: utf8mb4_bin → utf8mb4_0900_ai_ci). MariaDB 11.8에서는 문자 집합과 정렬 규칙이 비어 그 절이 빠졌다.
- 원인: 되돌리기는 문자 집합만 전 값으로 다시 넣고, `MySQLTableColumn.setCharset`은 그때도 기본 정렬 규칙을 넣는다. 열을 고치는 문장(`MODIFY COLUMN`)은 늘 정의 전체를 보낸다.
- 고친 것: 서버에서 읽은 정렬 규칙을 따로 두고, 읽은 문자 집합으로 돌아오면 그것을 넣는다. 여러 값을 바꾸고 모두 되돌려도 처음 값이 된다.
  문자 집합을 다른 것으로 바꿨다가 저장하기 전에 처음 것을 다시 고르면, 전에는 기본 정렬 규칙이었고 이제는 열의 정렬 규칙이다.
- 테이블은 고치지 않았다: `MySQLTable.setCharset`도 같아서 취소한 뒤 새로 고칠 때까지 정렬 규칙이 틀리게 보이지만, 테이블을 고치는 문장은 바뀐 속성만 보내므로 서버로 나가지 않는다.
- 확인(MySQL 8.4, MariaDB 11.8, 속성 창과 디자이너가 쓰는 모델 명령으로): 취소한 뒤 주석을 바꾸면 서버의 정렬 규칙이 그대로다(테이블의 기본값이 같을 때와 latin1일 때). 바꾸어 저장하면 새 문자 집합의 기본값이다.
  문자 집합과 정렬 규칙을 여러 순서로 바꾸고 모두 되돌리면 처음 값이다. 화면을 눌러 보지는 않았다.
- 이때 MariaDB의 `uca1400` 정렬 규칙을 쓰는 열은 앱에서 문자 집합도 비어 있었다. 작업 876에서 고쳤다(아래 "MariaDB의 uca1400 정렬 규칙").

## MariaDB의 uca1400 정렬 규칙 (2026-12-27, 작업 876)

- 증상(MariaDB 11.8): 기본 정렬 규칙(`utf8mb4_uca1400_ai_ci`)인 열은 앱에서 문자 집합과 정렬 규칙이 비어 있었다. latin1 테이블의 utf8mb4 열에서 주석, 형식, 기본값, 이름 가운데 하나만
  고쳐도 문장에 문자 집합이 없어 서버가 열을 latin1로 바꿨다. 한글이 든 VARCHAR·CHAR·TEXT·LONGTEXT는 서버가 거절했지만(1366), ENUM과 SET은 거절 없이 바뀌어 한글 레이블과 그 값이 `?`가 됐다.
- 원인: `SHOW COLLATION`은 여러 문자 집합이 함께 쓰는 정렬 규칙을 짧은 이름(`uca1400_ai_ci`)과 빈 문자 집합으로 주고, 앱은 그 행을 건너뛰었다. 열, 테이블, 데이터베이스는 문자 집합마다 다른 온전한 이름을 쓴다.
- 고친 것:
  - 문자 집합이 빈 행이 있을 때만 `information_schema.COLLATION_CHARACTER_SET_APPLICABILITY`에서 온전한 이름을 읽는다(`MySQLDataSource.loadSharedCollations`). 버전 번호는 보지 않는다. 그런 행이 없는 서버(MySQL)에는 묻지 않는다.
  - 문자 집합의 기본 정렬 규칙도 거기서 읽는다. 서버의 `character_set_collations`를 따른 값이다.
  - 앱의 목록에 없는 정렬 규칙도 열이 서버가 준 이름 그대로 갖는다(`MySQLTableColumn.readCollation`). 그래서 열을 고치는 문장에서 빠지지 않는다. Doris와 StarRocks(`supports-collations`가 false)는 전과 같다.
- 테이블과 데이터베이스는 바뀐 속성만 보내므로 문자 집합을 잃지 않는다. 다만 빈 채로 보였고, 테이블을 복사하는 문장에는 빠졌다. 이제 둘 다 맞다.
- 새 열은 전처럼 문자 집합을 쓰지 않아 테이블의 것을 받는다. utf8mb4를 고르면 전에는 아무것도 쓰지 않았고 이제 문자 집합과 정렬 규칙을 쓴다.
- 확인(MariaDB 11.8, 모델 명령으로): 여섯 형식의 열에서 주석, 형식, 기본값, 이름을 바꿈 × 한글과 ASCII, 48가지 모두 문자 집합과 값이 그대로다. 앱의 목록에서 `uca1400`을 지우고 한글로 다시 해도 같다.
  목록 1,288개는 서버가 주는 수와 같고 겹치는 이름이 없다. MySQL 8.4의 목록(286개)과 문장은 그대로다. 화면을 눌러 보지는 않았다.
- 확인하지 못한 것: 11.8이 아닌 MariaDB. 위 표에 온전한 이름의 열이 없는 서버라면 목록에는 나오지 않고, 있는 열의 정렬 규칙만 지킨다.
- 남은 것: 스키마 비교가 만드는 테이블과 열은 MySQL과 MariaDB 모두 열의 문자 집합과 정렬 규칙을 말없이 뺀다(이 수정과 관계없이 전부터).

## SQL 포맷터와 역슬래시 (2026-12-27, 작업 872)

- 증상(MySQL, MariaDB): 역슬래시로 끝나는 문자열이나 이름 뒤에서 SQL 서식이 이름과 문자열 안을 고쳤다. `insert into t values ('C:\\dir\\','x  from,y')`를 서식하면 뒤의 값에 줄바꿈과 공백이 들어가,
  실행하면 다른 값이 저장된다. 이름은 ``select `e\` , `from x` from t``에서 뒤의 이름이 `` ` from x` ``가 됐다.
- 원인: 서식의 `SQLTokensParser`가 이스케이프를 둘씩 읽지 않아 `'a\\'`의 둘째 역슬래시가 닫는 따옴표를 이스케이프한다고 보았다. 역따옴표 이름에도 문자열의 이스케이프를 썼다.
- 고친 것:
  - 이스케이프 문자와 그다음 글자를 함께 읽는다. 문자열에 이스케이프 문자가 있는 모든 방언에 해당한다.
  - 역따옴표 이름의 역슬래시가 보통 글자인지는 방언이 답한다(`SQLDialect.isBackslashPlainInBackticks`, 기본은 아니라고 답해 전과 같다). `MySQLDialect`와 그것을 잇는 TiDB가 그렇다고 답한다.
    ClickHouse와 BigQuery의 문서는 이름이 문자열과 같은 이스케이프를 쓴다고 적어, 모두에게 한 규칙을 쓰면 이스케이프한 역따옴표가 든 이름이 잘린다.
  - `SQLUtils.maskDialectLineComments`도 역따옴표를 직접 보지 않고 방언에 묻는다. 답은 어느 방언에서도 달라지지 않는다: 이 메서드가 일하는 방언은 MySQL과 TiDB, 그리고 이스케이프 문자가 없는 Snowflake와 Sybase다.
- 확인: MySQL 8.4와 MariaDB 11.8에서 이름과 문자열 20가지를 다른 이름, 문자열 사이에 두고 서식한 글에 모두 그대로 있다. 하나(`'\'`)는 닫히지 않은 문자열이라 문장이 틀렸다. PostgreSQL, SQL Server, Oracle, SQLite의
  보통 문자열과 이름은 전과 같다. 서버 없이 방언만으로 ClickHouse, BigQuery, Hive, Snowflake, TiDB의 서식과 주석 지우기를 보았다. 작업 866의 확인도 다시 해서 같다.
- 확인하지 못한 것: Databricks, Hive, Impala, Spark의 역따옴표 이름. 전과 같이 둔다. Hive의 문서는 역따옴표를 두 번 쓰는 것 말고는 글자 그대로라고 적고, Impala와 Databricks의 문서는 역슬래시를 말하지 않는다.

## SQL 포맷터와 방언의 문자열 (2026-12-27, 작업 877)

- 증상: SQL 서식이 PostgreSQL의 `E'a\'b'`와 달러 따옴표(`$$it's from$$`, `$t$..$t$`), Oracle의 `q'[it's from]'`를 문자열로 읽지 못해 그 안과 뒤의
  문자열에 줄바꿈과 공백을 넣었다. 실행하면 다른 값이 된다.
- 원인: 서식의 `SQLTokensParser`는 따옴표 하나의 문법만 안다. 이 문자열들은 방언의 규칙(`TPRuleProvider`)에 있고 스크립트 파서만 썼다.
- 고친 것:
  - 서식도 방언의 규칙으로 읽어, 규칙이 문자열이라고 답한 글을 한 토큰으로 둔다. 닫히지 않은 것은 전과 같다.
  - Oracle의 규칙이 `nq'[..]'`도 읽는다. 스크립트 파서도 이것을 몰라 `SELECT nq'[a';b]' FROM dual`을 `;`에서 두 문장으로 나눴다.
- 달러 따옴표로 싼 함수 본문: 서버에게는 문자열이지만 사용자에게는 코드다. `AS`나 `DO` 뒤의 본문은 전처럼 서식한다. 달라지는 것은 둘이다.
  - `LANGUAGE`의 이름에 `sql`이 없으면(PL/Python, PL/Perl, JavaScript) 본문을 고치지 않는다. 전에는 쉼표 뒤에 줄바꿈을 넣어 Python 코드가 달라졌다.
  - 본문 안의 `E'..'`와 달러 따옴표는 문자열로 두고 고치지 않는다.
- 다른 방언: 같은 방식의 규칙이 있는 DuckDB, Snowflake, Vertica, Denodo의 달러 따옴표, Altibase의 `q'[..]'`, Exasol의 `[[..]]`에도 해당한다.
  스크립트 파서가 이미 쓰는 규칙이지만 이 방언들의 서식은 시험하지 못했다.
- 확인(PostgreSQL과 Oracle 연결의 방언): 문장 23개를 서식해 닫힌 문자열이 모두 그대로이고, SQL과 PL/pgSQL 본문의 모양은 위의 둘을 빼면 전과 같다.
  `nq'[a';b]'`는 한 문장으로 남고 서버가 `a';b`로 읽는다. 작업 872의 확인을 다시 해 MySQL, MariaDB, SQL Server, SQLite의 결과가 그때와 같다.
  한 줄로 된 100만 글자의 글을 토큰으로 나누는 데 네 방언 모두 0.2초를 넘지 않는다. 화면에서 서식 명령을 눌러 보지는 않았다.

## Oracle TIMESTAMP WITH LOCAL TIME ZONE (2026-12-27, 작업 911)

- 증상: 데이터베이스가 UTC이고 PC가 서울이면 이 형식의 10:00이 표, CSV, Excel에 01:00으로 나왔다. 그 값을 데이터 전송으로 Oracle이나 PostgreSQL에 넣으면 9시간 이른 때가 저장됐고,
  표에서 만든 리터럴도 9시간 일렀다. 이 열이 가상 키에 들면 저장이 행을 찾지 못했다(바꾼 행 0). 10:00을 입력하면 바르게 저장됐지만 다시 읽은 칸에는 01:00이 보였다.
- 원인: 드라이버의 `TIMESTAMPLTZ.timestampValue(Connection, Calendar)`에서 `Calendar`는 **데이터베이스의** 시간대인데 PC의 시간대를 넘겼다. 둘이 같을 때만 맞다. DBeaver에서 온 코드다.
- 고친 것(`OracleTimestampConverter`, `OracleTimestampValueHandler`):
  - 순간은 드라이버의 `offsetDateTimeValue`로 얻는다. `timestampValue(Connection)`은 처음 만난 데이터베이스의 시간대를 정적 필드에 두고 다른 연결에도 써서 쓰지 않는다.
  - 보이는 시각은 서버와 같은 세션 시간대의 시각이다. 드라이버가 로그인할 때 세션을 PC의 시간대로 맞추므로 보통 `Timestamp`이고, Excel의 날짜 칸도 그대로다.
  - 값마다, 세션 시간대의 시각이 세션과 PC에서 같은 순간 하나를 뜻하면 `Timestamp`이다. 세션이 `+09:00`이고 PC가 서울이면(`oracle.jdbc.timezoneAsRegion=false`) 다른 사용자와 똑같이 보인다.
    아니면(`ALTER SESSION SET TIME_ZONE`, 서머타임이 끝날 때 두 번 오는 한 시간) 시간대가 있는 값이고, 넣을 때와 리터럴에 시간대가 함께 간다. 두 가지가 섞인 열은 순간으로 정렬한다.
  - 세션 시간대는 드라이버의 `getSessionTimeZone`을 직접 읽는다. 드라이버는 `+09:00`을 `GMT+9:00`으로, `-03:30`을 `GMT-3:0-30`으로 준다. `TimeZone.getTimeZone`은 못 읽은 것을 말없이 GMT로 바꾸므로 쓰지 않는다.
  - Oracle에는 있고 Java에는 없는 지역(Oracle 23ai의 600개 중 `ROC`, `US/Pacific-New`, `Canada/East-Saskatchewan`)이면 PC 시간대의 시각을 오프셋과 함께 보인다(`10:00:00.000 +09:00`).
    세션의 시각은 아니지만 순간은 맞고, 넣을 때와 리터럴도 맞다. 값마다 서버에 묻지 않으려고 이렇게 했다.
- 이 9시간을 따로 고치던 곳은 없다. 되돌리기 스크립트와 데이터 비교는 서버의 `SYS_EXTRACT_UTC` 글을, 데이터 전송의 SQL 파일은 드라이버의 글을 써서 전에도 맞았고 그대로다.
- 확인(Oracle 23ai, 데이터베이스 시간대 +00:00): PC의 시간대가 서울일 때와 뉴욕일 때, 세션이 PC와 같을 때와 다를 때 각각 겨울, 여름, 서머타임이 바뀌는 때, NULL, 소수 9자리를 표, CSV, Excel, 리터럴,
  Oracle과 PostgreSQL로의 전송, 다른 열의 편집, 값의 편집, 되돌리기, 데이터 비교에서 보았다. 세션 시간대가 `+09:00`, `-05:00`, `+05:30`, `-03:30`, `-00:30`, `DBTIMEZONE`, `LOCAL`, `ROC`, `US/Pacific-New`, `CST`, `EST`일 때와
  `timezoneAsRegion=false`일 때는 표, 리터럴, 넣기를 보았고, 전송은 이 가운데 `-00:30`, `CST`, `EST`를 뺀 모두에서 보았다. 정렬과 값으로 필터는 서울과 뉴욕에서 보았다. `TIMESTAMP`와 `TIMESTAMP WITH TIME ZONE`은 전과 같다.
- 남은 것:
  - 데이터베이스 시간대가 UTC가 아닌 서버는 시험하지 못했다. 드라이버가 연결마다 두는 값을 -05:00으로 바꾸어, 읽은 순간이 그 값을 따르는 것만 보았다.
  - 드라이버의 시간대 표와 서버의 표가 다른 옛 날짜는 몇 초 다르게 보인다(서울의 1908년 이전 52초).
  - 서버의 시간대 표가 Java보다 오래되면 그 지역의 시각이 서버와 다르게 보인다(시험한 서버에서 `America/Asuncion`의 2026년 여름은 한 시간). 1990년의 `America/Cancun`, `Asia/Choibalsan`, `Asia/Manila`도 다르다.
  - 다른 데이터베이스에서 온, 시간대가 없는 값은 받는 세션의 시각으로 들어간다. PostgreSQL `timestamptz`도 PC 시간대의 시각으로 오므로, 받는 Oracle 세션의 시간대가 PC와 다르면 그 차이만큼 틀리게 저장된다
    (PC가 뉴욕이고 `timezoneAsRegion=false`이면 여름의 값이 한 시간 늦다). 서머타임이 끝날 때 두 번 오는 한 시간은 앞의 것이 된다. 작업 911 전에도 같았다.
  - 시간대가 있는 값과 오프셋이 붙은 값은 Excel에 날짜가 아니라 글로 들어간다.

## 따옴표로 싸인 것처럼 보이는 이름 (2026-12-28, 작업 869)

- 증상: 이름이 따옴표로 시작하고 끝나는 객체를 다루면 따옴표가 없는 이름의 다른 객체가 바뀌었다. 테이블 `"x"`를 지우면 테이블 `x`가 지워졌고, 열 `"v"`를 고치거나 지우면 열 `v`가 바뀌었다.
  외래 키의 DDL, 행 지우기, 필터, 내보내기도 다른 객체를 가리켰다.
- 원인: `AbstractSQLDialect.getQuotedIdentifier`는 따옴표로 시작하고 끝나는 글을 이미 싼 이름으로 보고 그대로 쓴다. 사용자가 친 `"내 표"`에는 맞지만 서버가 준 이름에는 틀리다.
- 고친 것
  - `SQLDialect.isObjectNamePlain`: 이 서버가 준 이름의 따옴표는 이름의 글자인가. 기본은 아니오이고, 그러면 모든 것이 전과 같다.
  - `SQLDialect.getQuotedObjectName`: 서버에 있는 객체의 이름을 싼다. 위 답이 예이면 따옴표로 싸인 것처럼 보이는 이름도 다시 싼다(`"""x"""`).
  - 객체를 받는 `DBUtils.getQuotedIdentifier`, `getFullQualifiedName`, `getObjectFullName`: 서버에 있는 객체(`isPersisted`)와 결과의 열은 `getQuotedObjectName`으로, 아직 없는 객체는 사용자가 친 글이라 전처럼 싼다.
  - 이름을 글로 넘기던 공통 코드도 객체를 넘긴다: 열·키·인덱스 선언, 결과 필터, 키로 정렬하기, 키 값 목록, 저장된 키 읽기.
  - `SQLObjectEditor`: 따옴표로 싸서 친 이름은 객체를 만들거나 이름을 바꾸면 따옴표를 벗긴다. 저장 뒤에는 서버의 이름이므로 화면에도 따옴표 없이 보인다.
    이름을 문자열 값으로 쓰는 관리자(SQL Server의 데이터베이스 파일과 확장 속성, PostgreSQL의 pgAgent 작업·단계·일정)는 친 따옴표도 이름의 글자라서 `getServerName`에서 그대로 둔다.
  - `SQLIndexManager`: 인덱스의 DDL을 만들 때 객체의 이름을 싼 이름으로 바꾸지 않는다. 저장된 인덱스 `My Idx`의 DDL을 한 번 열면 MySQL, MariaDB, SQLite에서 탐색기의 이름이 `"My Idx"`가 되었다.
  - 새 PostgreSQL 데이터베이스와 테이블스페이스의 `CREATE`는 이름을 사용자가 친 글로 싼다. 이 두 형식은 새 객체도 `isPersisted`가 참이다.
  - `JDBCStructLookupCache`: 새로 고칠 때 이름의 따옴표를 벗기지 않는다. 테이블 `"x"`를 새로 고치면 테이블 `x`가 되었다.
  - SQL Server의 `sp_rename`: 새 이름을 대괄호로 싸서 치면 벗겨서 넘긴다. 서버는 받은 글을 그대로 이름으로 써서 이름에 대괄호가 남았다.
- 드라이버가 이름을 글로 넘기던 문장(2026-12-29, 작업 869 PR 2): 서버의 이름을 `getQuotedObjectName`으로 싼다. 26.5.1까지는 열 `"v"`의 이름을 바꾸면 열 `v`의 이름이 바뀌었다.
  이름을 바꿀 때의 새 이름은 사용자가 친 글이라 전처럼 싼다.
  - PostgreSQL: 테이블·뷰·열·인덱스·제약·외래 키·트리거·이벤트 트리거·시퀀스·스키마·데이터베이스·테이블스페이스·역할·정책의 이름 바꾸기, 함수의 서명, 권한 문장의 역할과 객체, 역할의 설명과 암호,
    `CREATE DATABASE`의 템플릿과 테이블스페이스, 외부 데이터 래퍼의 함수, 기본 스키마를 정하는 `search_path`, 이름 없는 레코드의 필드를 읽는 쿼리.
    ACL 글이 싸서 주는 역할 이름(`"my-role"=…`)과 연결 설정에 친 기본 스키마는 따옴표를 벗긴 뒤에 싼다. 기본 스키마에
    따옴표로 싼 이름을 여럿 쳤으면(`"a","b"`) 전처럼 검색 경로에 차례대로 넣는다.
  - SQL Server: 테이블·열·프로시저·데이터베이스·로그인·파일 그룹의 이름 바꾸기, 기본값 제약, 이력 테이블, 보조 XML 인덱스의 기본 인덱스, 사용자 형식의 스키마, 시퀀스의 형식, 스키마의 소유자, 암호화 키, 외부 테이블의 데이터 원본,
    로그인의 암호와 사용 여부, `USE`와 기본 스키마. 연결 설정에 친 기본 데이터베이스는 따옴표를 벗긴 뒤에 싼다.
  - MySQL·MariaDB: 테이블·열·인덱스의 이름 바꾸기, 이벤트를 고치고 켜고 끄고 지우는 문장, 계정 이름, `USE`, 객체 찾기의 열 이름. 연결 설정에 친 기본 데이터베이스는 따옴표를 벗긴 뒤에 싼다.
  - SQLite: 테이블·열의 이름 바꾸기, 외래 키를 바꿀 때 테이블을 다시 만드는 문장의 열. 26.5.1까지는 다시 만든 테이블에서 열 `"v"`의 값이 NULL이 되었다.
- 공통 코드가 이름을 글로 넘기던 문장(2026-12-29, 작업 869 PR 2)도 같다.
  - SQL 만들기의 MERGE, 자동 완성이 넣는 이름, 바뀔 행 미리 보기의 열 목록, 결과를 묶을 때의 열, 내보내기의 테이블 이름, SQL INSERT로 복사의 열 이름.
  - Schema Compare의 스크립트: 열 목록, 키, 인덱스, 이력 테이블. 새 테이블과 열은 사용자가 만드는 객체와 같은 길로 만들므로, 따옴표로 시작하고 끝나는 이름은 싸서 넘긴다(`getTypedName`).
    26.5.1까지는 테이블 `"a"`를 만드는 문장이 테이블 `a`를 만들었다.
  - Schema Compare가 정의 안에서 스키마 이름을 바꿀 때 이름의 닫는 따옴표를 두 번 쓴 글을 찾는다. 이름이 따옴표로 시작하고 끝나면 싸지 않은 글에서는 찾지 않는다: `"s".t`는 스키마 `s`의 테이블이다.
  - 서버 관리: 권한 문장의 역할·계정·객체, 유지 관리(VACUUM, ANALYZE, REINDEX, CLUSTER, OPTIMIZE 등)의 테이블과 인덱스, 루틴을 부르는 스크립트의 매개 변수.
    PostgreSQL 역할을 만들거나 이름을 바꿀 때의 새 이름은 사용자가 친 글이라 전처럼 싼다.
- 예라고 답하는 방언: MySQL과 MariaDB, PostgreSQL, SQL Server, SQLite. 실제 서버로 확인한 것만이다.
- 그대로인 것: Oracle과 다른 모든 방언. 위 방언을 함께 쓰지만 확인할 서버가 없는 것도 그대로다: TiDB, OceanBase, PostgreSQL 드라이버의 다른 서버(Timescale, Google Cloud SQL, EDB, Greenplum, Redshift,
  CockroachDB, YugabyteDB, CrateDB, Materialize, RisingWave, Yellowbrick, GaussDB, Kingbase), Babelfish, Sybase, Cloudflare D1.
- 남은 것(고치지 않음)
  - 데이터 옮기기의 새 대상 이름(`DatabaseTransferUtils`): 사용자가 고칠 수 있는 칸의 글이라 친 이름으로 본다. 원본 테이블 `"a"`의 새 대상은 `a`가 된다.
  - 쿼리에 열 이름을 쓰면(``SELECT ```v``` ``, `SELECT [[v]]]`) MySQL·MariaDB·SQL Server의 결과는 읽기 전용이다. `SELECT *`는 고칠 수 있다.
    앱의 분석기가 두 번 쓴 따옴표로 시작하는 이름을 읽지 못하기 때문이다. 같은 까닭으로 PostgreSQL의 테이블 `"""a"""`에 대한 `DELETE`는 바뀔 행 미리 보기가 행을 세지 못한다.
- 확인: MySQL 8.4, MariaDB 11.8, PostgreSQL, SQL Server, SQLite에서 `x`와 `"x"`(서버마다 역따옴표, 대괄호도), 열 `v`와 `"v"`를 함께 두고 삭제, DDL, 외래 키, 그리드 편집, 필터, 정렬, 새로 고침, 내보내기를
  고치기 전과 뒤에 돌렸다. 고친 뒤에는 가리킨 객체만 바뀌었다. 따옴표로 싸서 친 이름으로 테이블과 열을 만들고, 이름을 바꾸고, 지웠다. Oracle의 문장은 전과 같다.

## PostgreSQL 형식의 이름 바꾸기 (2026-12-29, 작업 1268)

- 증상: 데이터 형식의 이름을 바꾸면 26.5.1까지 늘 42704(형식이 없음) 오류였다.
- 원인: 이름 바꾸기 명령은 문장을 만들기 전에 객체의 이름을 먼저 바꾼다. 이 관리자만 객체의 이름을 다시 읽어 `ALTER TYPE s.새이름 RENAME TO 새이름`이 되었다. 이름을 바꾸는 다른 관리자는 모두 명령의
  옛 이름(`getOldName`)을 쓴다.
- 고침: `PostgreDataTypeManager`도 명령의 옛 이름을 쓴다.
- 확인: 열거형, 복합 형식, 도메인, 범위 형식의 이름을 PostgreSQL 서버에서 바꾸었다. 대문자, 빈칸, 예약어, 따옴표로 시작하고 끝나는 이름도 보았다.

## SQLite의 행 수 (2026-12-28, 작업 1090)

- 증상: SQLite에서 행 두 개를 넣은 뒤 `CREATE TABLE`이나 `DROP TABLE`을 실행하면 메시지가 "(2 rows affected)"였다. 스크립트 작업의 로그와 쿼리 기록, Agent의 `runSql`도 같은 수를 말했다.
- 원인: SQLite의 `sqlite3_changes`는 연결에서 마지막으로 실행한 `INSERT`, `UPDATE`, `DELETE`의 행 수를 다른 문장 뒤에도 그대로 준다. 함께 넣은 드라이버는 그 수를 문장의 행 수로 답한다.
- 재 보니 행을 바꾸지 않는 문장은 모두 앞 문장의 수를 말했다: 테이블·인덱스·뷰를 만들고 지우기, `CREATE TABLE … AS SELECT`, `ALTER`, `PRAGMA`, `BEGIN`, `COMMIT`, `SAVEPOINT`, `RELEASE`, `ANALYZE`, `REINDEX`, `VACUUM`.
- 고침: `SQLiteUtils.getChangedRows`. 주석을 건너뛴 첫 단어가 `INSERT`, `REPLACE`, `UPDATE`, `DELETE`, `WITH`인 문장만 드라이버의 수를 쓰고 나머지는 0이다. 새 연결에서 드라이버가 답하는 수와 같다.
  - 앱의 문장은 `SQLiteJdbcFactory`가 만드는 문장 객체에서 고친다. 행 수를 읽는 곳이 여럿이기 때문이다.
  - Agent는 드라이버의 문장을 바로 쓰므로 `AgentSql`에서 같은 메서드를 부른다.
  - LibSQL과 Cloudflare D1은 드라이버가 달라 앱의 문장은 그대로다.
- 확인: 위 문장들을 행을 바꾼 뒤에 실행해 모두 0행이고, `INSERT`, `REPLACE`, `UPDATE`, `DELETE`, `WITH … INSERT`, 주석 뒤의 `DELETE`는 맞는 수였다. 쿼리 창(문장 하나와 스크립트), 스크립트 작업, `runSql`에서 보았다.

## MySQL·MariaDB의 패턴으로 읽히는 테이블 이름 (2026-12-28, 작업 1117)

- 증상: 테이블 `a_b`의 속성이 같은 데이터베이스에 있는 `a1b`의 엔진, 문자 집합, 콜레이션, 설명, 행 수를 보였다. 이름에 작은따옴표가 있으면 속성을 읽다가 1064 오류가 났고, 역슬래시가 있으면 속성이
  비었다. 역슬래시가 든 테이블은 새로 고치면 없어진 것으로 보일 때도 있었다.
- 원인: `SHOW TABLE STATUS`와 `SHOW TABLES`에 이름을 `LIKE`의 패턴으로 보냈다. `_`와 `%`는 다른 이름에도 맞고 첫 행을 썼다.
- 데이터베이스의 모든 테이블 상태를 한꺼번에 읽은 뒤에는 이름으로 찾으므로 맞았다. 테이블 하나의 상태를 먼저 읽은 곳이 틀렸다: 속성, 테이블 디자이너, Schema Compare, 새 외래 키의 엔진 확인,
  "되돌릴 수 있는 행인가"(`canRollBackRows`). 뒤의 것이 틀리면 MyISAM 테이블의 행을 InnoDB처럼 롤백된다고 보거나 그 반대였다.
- 고침
  - `MySQLTable.loadAdditionalInfo`: `WHERE Name = ?`로 묻고 이름이 같은 행만 쓴다. 서버는 대소문자와 악센트를 가리지 않고 견주므로 `Cd`와 `cd`, `é`와 `e`가 함께 온다. 대소문자만 다른 이름은
    서버가 이름의 대소문자를 가리지 않을 때(`lower_case_table_names` 1, 2)만 같은 이름이다.
  - `MySQLCatalog.TableCache`: 테이블 하나를 찾을 때 `= ?`로 묻는다. "서버 쪽 개체 필터"를 끈 연결은 전처럼 `LIKE`를 쓰되 역슬래시 자리에 `_`를 보내고 이름이 같은 행을 고른다.
  - 이름은 매개변수로 넘긴다. 드라이버가 세션의 `sql_mode`(`NO_BACKSLASH_ESCAPES`)에 맞게 역슬래시를 쓴다.
  - `MySQLDialect.getSchemaExistQuery`: `SHOW DATABASES WHERE`로 이름을 그대로 견준다. 앱에서 부르는 곳은 없다.
- 비용은 같다. 테이블 2,000개인 데이터베이스에서 테이블 하나의 상태를 읽는 시간은 두 방법 모두 MySQL 약 60ms, MariaDB 약 40ms다.
- 그대로인 것: 검색(`MySQLStructureAssistant`)의 `LIKE`는 사용자가 친 패턴이다. 개체 필터의 `_`는 서버와 앱이 모두 한 글자로 읽는다.

## 패턴으로 읽히는 이름 (2026-12-30, 작업 1119, 1382)

위의 작업 1117과 같은 까닭이 다른 곳에도 있었다. JDBC의 `getTables`, `getColumns`, `getProcedureColumns`는 이름을 패턴으로 읽는다. `_`는 아무 글자 하나, `%`는 아무 글이다.

| 곳 | 26.6.0까지 | 지금 |
|---|---|---|
| SQLite의 열 | `x_z`의 열에 `xaz`의 열도 있었다. 역슬래시가 든 이름은 다른 테이블의 열을 보였다 | 그 테이블의 열만 |
| H2의 열 | 이름이 비슷한 테이블과 스키마의 열도 있었다. 역슬래시가 든 이름의 테이블은 하나만 찾을 때 없다고 나왔다 | 그 테이블의 열만 |
| 이름에 든 이스케이프 문자(`JDBCUtils.escapeWildCards`) | 가리지 않았다. 다른 이름에 맞거나, Oracle에서는 ORA-01424로 실패했다 | 두 번 써서 가린다 |
| Redshift 외부 테이블의 열 | 이름이 비슷한 테이블과 스키마의 열도 들어올 수 있었다 | 이름이 같은 행만 쓴다 |
| IoTDB 테이블의 DDL | 이름을 따옴표 처리 없이 `LIKE`의 패턴에 넣었다. TTL은 데이터베이스의 첫 테이블의 것이었다 | `=`와 따옴표로 싼 값. TTL도 그 테이블의 것 |
| Exasol의 열 검색 | 고른 스키마의 이름을 패턴으로 보냈다 | `=` |

- **SQLite:** 드라이버 `sqlite_jdbc`의 매개변수 `use-search-string-escape`를 켰다. 드라이버가 답하는 이스케이프(역슬래시)를 방언이 쓰게 된다. SQLite의 `LIKE`에는 정해진 이스케이프가 없지만, 이 값을 쓰는 곳은
  `escapeWildCards`뿐이고 그 글은 드라이버의 메타데이터 메서드로만 간다. 드라이버는 `ESCAPE`를 붙인다. LibSQL과 Cloudflare D1은 다른 드라이버라 그대로다.
- **H2:** 드라이버 `h2_server`, `h2_embedded_v3`, `h2_embedded_v2`, `h2_embedded`에 같은 매개변수를 켰다. H2의 카탈로그를 직접 읽는 `H2MetaModel`의 문장은 `=`만 쓰므로 이 값과 관계없다. H2GIS는 확인하지 못해 그대로다.
- 일반 방언(`GenericSQLDialect`)을 쓰는 다른 드라이버는 이 매개변수가 없으면 이름의 `_`와 `%`를 가리지 않는다. 드라이버가 이스케이프를 어떻게 읽는지 확인한 뒤에 켠다.
- **이스케이프 문자를 두 번 쓰는 것은 확인한 드라이버에서만 한다**(`DOUBLED_ESCAPE_DRIVERS`). JDBC는 와일드카드 앞에 쓴다고만 정한다. 패턴을 읽는 것은 드라이버라 방언이 아니라 드라이버의 이름으로 정한다.
  다른 드라이버에는 전과 같은 글이 간다.
- **Chromite Agent**의 메타데이터 도구도 같은 규칙을 쓴다(`AgentNames.pattern`). 그 글도 드라이버의 메서드(`getTables`, `getColumns`, `getProcedures`, `getFunctions`)로만 간다. 이스케이프는 방언이 아니라 드라이버에 묻는다.
- **Redshift**는 드라이버가 이스케이프를 어떻게 읽는지 확인하지 못해 패턴은 그대로 두고 받은 행을 가려낸다.
- IoTDB의 `information_schema`를 읽을 수 없을 때 쓰는 `desc … details`는 열 이름 넷을 하나의 글로 찾아 늘 실패했다. 따로 찾는다. 이 길의 TTL은 `show tables details`에서 이름이 같은 행의 것이다.
- IoTDB의 DDL에서 `DROP TABLE`은 `CREATE TABLE`과 같은 이름을 쓴다. 따옴표가 필요한 이름은 둘 다 싼다. 열 이름도 IoTDB의 예약어이거나 영문자, 숫자, `_` 밖의 글자가 있으면 싼다. 일반 방언은 `time`을 형식 이름으로 보고 싸므로 열에는 묻지 않는다.

확인(2026-12-30): 드라이버의 `getTables`와 `getColumns`에 이름 8개를 두 방법으로 물었다. PostgreSQL 42.7.14, SQL Server 13.4, MariaDB 3.5.10(MySQL과 MariaDB 서버, `getProcedureColumns`도), Oracle 23.2, SQLite 3.54.1, H2 2.2.220에서
두 번 쓴 글이 모두 맞는 이름 하나만 찾았다. SQLite의 모델은 이름이 비슷한 테이블 7개에서 각자의 열만 읽었다. Redshift, IoTDB, Exasol은 서버가 없어 확인하지 못했다.

확인(2027-01-02): MySQL Connector/J 8.2.0과 9.7.0도 두 번 쓴 글이 맞는 이름 하나만 찾았다(`getTables`, `getColumns`, `getProcedureColumns`). H2는 드라이버 2.2.220으로 두 정의 모두 이름이 비슷한 스키마 2개의 테이블과 뷰 18개에서 각자의 열만
읽었다. H2 2.4.240, 2.1.210, 1.4.199는 공개된 소스만 읽었다.
2.x는 패턴을 읽는 코드가 같고, 1.4.199는 `getSearchStringEscape`가 답하는 역슬래시를 `LIKE ? ESCAPE ?`에도 넘긴다. 일반 공급자의 PostgreSQL 정의는 PostgreSQL 방언을 써서 이 빈틈이 없다.

## 깊은 XML 계획 (2026-12-28, 작업 1135)

- 증상: 겹침이 깊은 문장의 실행 계획이 오류였다(26.4.4까지). PostgreSQL의 예상 계획(Ctrl+L)은 50노드 깊이부터, SQL Server의 예상 계획과 실제 계획은 열 40여 개를 `+`로 이은 식부터,
  Chromite Agent의 SQL Server 계획 도구도 같은 곳부터였다. 오류는 JDK 속성 이름이 든 파서의 글이었다.
- 원인: JDK의 XML 파서는 요소가 100단계보다 깊은 문서를 거절한다(`jdk.xml.maxElementDepth`). 계획은 노드와 식이 하나 겹칠 때마다 요소가 둘씩 깊어진다.
- 고침: 계획을 읽는 곳은 모두 `DBCPlanUtils.parsePlanXml(문서, 깊이)`를 쓴다. 한도는 부르는 쪽이 넘기고 그 파서에만 적용된다. 시스템 속성과 `deps/`의 `XMLUtils`는 그대로여서 다른 XML의 한도는 100이다.
  DOCTYPE을 거절하고 외부 엔티티를 불러오지 않는 것도 전과 같다.

| 읽는 곳 | 한도(요소) | 까닭 |
|---|---|---|
| PostgreSQL 예상 계획(`PostgreExecutionPlan`), 직접 친 `EXPLAIN (FORMAT XML)`(`PostgreExplainResultReader`) | 255(126노드) | 계획 파일은 JSON이고, 이를 다시 읽는 Gson이 255단계까지 읽는다. 더 깊은 계획은 저장해도 열 수 없다. 직접 친 EXPLAIN은 100노드에서 거절한다 |
| SQL Server 예상·실제 계획(`SQLServerExecutionPlan`) | 255(`+`로 이은 열 121개) | 노드와 식을 재귀로 훑는다. 한도를 더 올리면 깊은 문서가 스택을 넘칠 수 있다 |
| Chromite Agent의 SQL Server 계획 도구(`PlanParser`) | 255 | 계획 탭이 보이는 계획과 같게 |

- 더 깊은 계획은 "The execution plan is nested too deeply to show"로 알린다. 실제 계획을 켠 실행의 결과 표는 그대로 나온다.
- 확인: 시험 서버에서 PostgreSQL 49·50·126노드의 계획이 보이고 127노드는 위 오류였다. SQL Server는 열 45·120개의 예상 계획, 60개의 실제 계획이 보이고 125개는 위 오류와 결과 표였다. 고치기 전에 읽던 계획의
  노드와 Agent의 결과는 같다(SQL Server 문장 3개, PostgreSQL 문장 3개). DOCTYPE, 외부 DTD, 외부·매개변수·내부 엔티티가 든 문서는 전과 후 모두 거절하고 요청을 보내지 않았다.

## MySQL·MariaDB 열의 기본값 (2026-12-28, 작업 1102)

### MariaDB의 `DEFAULT NULL NOT NULL`

- 증상: MariaDB에서 기본값이 없는 열을 `NOT NULL`로 바꾸면 늘 `Invalid default value`로 실패했다. 스키마 비교의 스크립트도 같았다.
- 원인: MariaDB는 기본값이 없는 NULL 허용 열의 기본값을 `NULL`이라는 글로 알려 준다. 앱이 그 글을 새 정의에 그대로 써서 `DEFAULT NULL NOT NULL`이 되었다. MySQL은 아무것도 알려 주지 않는다.
- 고침: `MySQLTableColumnManager`가 MariaDB에서 `NOT NULL`인 열에는 기본값 `NULL`을 쓰지 않는다. NULL을 허용하는 열의 문장은 그대로다.

### 글자로 바뀌거나 사라지던 기본값

열의 정의는 `MODIFY COLUMN`으로 통째로 다시 쓴다. 그래서 기본값을 잘못 읽으면 주석만 고쳐도 기본값이 바뀐다. 26.4.4까지 다음과 같았다.

| 서버 | 기본값 | 주석만 고친 뒤 | 지금 |
|---|---|---|---|
| MySQL | 글자 `'NULL'`(`VARCHAR`, `ENUM`) | 말없이 사라짐. `NOT NULL`로 바꾸면 거절(1067) | 그대로 |
| MySQL | 따옴표까지가 값인 `'''x'''` | 말없이 `x` | 그대로 |
| MySQL | 글자 열의 `(uuid())`, `(concat('a','b'))` | 말없이 글자 `'uuid()'` 등 | 그대로 |
| MySQL | `(curdate())`, `(json_array())`, `TEXT`의 식, 한글이나 역슬래시가 든 식 | 거절(1064, 1067, 1101) | 그대로 |
| MariaDB | 글자 열의 `uuid()`, `concat('a','b')`, `json_array()` | 말없이 글자 `'uuid()'` 등 | 그대로 |

- 원인: 서버마다 `information_schema.COLUMNS.COLUMN_DEFAULT`의 글이 다른데 앱은 글의 모양으로 짐작했다.
  - MariaDB 10.2.7 이상은 정의에 쓰는 글을 준다(`'a'`, `uuid()`, `NULL`).
  - MySQL과 그 전 MariaDB는 리터럴의 값을 따옴표 없이 준다. 그래서 `NULL`이나 `uuid()`라는 글자도 값이다. MySQL의 식은 `EXTRA`에 `DEFAULT_GENERATED`가 있고, 글에 역슬래시가 붙어 있다.
- 고침: `MySQLTableColumn.getDefaultText`가 서버(`MySQLDataSource.isDefaultWrittenAsSql`)와 `EXTRA`로 가른다. MySQL의 식은 생성 열과 같은 `MySQLGenerationExpression.restore`로 되돌리고 괄호로 감싼다. `CURRENT_TIMESTAMP`만 괄호 없이 쓴다.
- 속성 창의 기본값도 서버에 쓰는 글로 보인다: MySQL의 식은 `(uuid())`, MariaDB는 `uuid()`.
- MariaDB 11 전의 서버는 버전 앞에 `5.5.5-`를 붙인다. MySQL 드라이버로 연결해도 진짜 버전을 읽도록 `MySQLDataSource`가 떼어 낸다.
- 확인(MariaDB 11.8, MySQL 8.4): 기본값 25가지와 식·함수처럼 생긴 글자 14가지에 주석과 `NOT NULL`을 바꾸고 `information_schema`와 새 행의 값을 견주었다. 스키마 비교는 네 방향으로 실행했다.
- 남은 것
  - `sql_mode`에 `NO_BACKSLASH_ESCAPES`가 있으면 역슬래시가 든 기본값이 달라질 수 있다. 생성 열은 저장하기 전에 거절하지만 기본값은 확인하지 않는다.

## MySQL·MariaDB 데이터베이스의 문자 집합이 비는 문제 (2026-12-29, 작업 1179)

- 증상: 데이터베이스의 테이블을 한꺼번에 읽은 뒤(테이블 복사의 원본, 스키마 비교 등) 그 데이터베이스의 문자 집합과 정렬 규칙이 빈 칸으로 보였다. 앱이 만드는 새 테이블의 문장에서도
  `DEFAULT CHARSET=… COLLATE=…`이 빠졌다. 다시 연결하면 돌아왔다. 26.5.1까지의 앱에 있다.
- 새 테이블이 잘못 만들어지지는 않았다. 절이 없으면 서버가 데이터베이스의 기본값을 쓰고, 빠진 절도 그 값이다.
- 원인: `MySQLCatalog.cacheTablesAdditionalInfo`는 `SHOW TABLE STATUS`로 테이블들의 정보를 읽는데, 끝나면 데이터베이스의 정보(`additionalInfo`)를 읽은 것으로 표시했다.
  데이터베이스의 정보는 그 문장에 없어서 비어 있었고, 표시 때문에 다시 읽지 않았다.
- 고침: 그 표시를 지웠다. 테이블마다의 표시는 `MySQLTable.fetchAdditionalInfo`가 따로 한다.
- 확인: MySQL 8.4와 MariaDB 11.8에서, 데이터베이스를 원본으로 복사한 뒤의 문자 집합과 새 테이블의 문장을 고치기 전과 뒤에 봤다(뒤는 MySQL).

## MySQL 8의 GEOMETRYCOLLECTION (2026-12-29, 작업 1179)

- 증상: MySQL 8은 `GEOMETRYCOLLECTION` 열의 형식을 `geomcollection`이라고 알려 준다. 앱은 이 이름을 공간 형식으로 알지 못했다. 다른 DB의 새 테이블로 옮기면 좌표계 번호(SRID) 없는 글이 되고,
  MariaDB로 옮기는 `CREATE TABLE`은 거절되었다(MariaDB에는 그 이름이 없다). 스키마 비교는 MySQL과 MariaDB의 같은 열을 다르다고 했다. 26.5.1까지의 앱에 있다.
- 고침: 열을 읽을 때 `geometrycollection`으로 바꾼다(`MySQLUtils.getCommonTypeName`). MySQL의 모든 버전과 MariaDB가 이 이름을 받는다. 형식을 아는 곳마다 새 이름을 더하는 대신 읽는 곳
  하나를 고쳤다. 열의 속성에는 이 이름이 보이고, 테이블의 DDL은 서버가 준 글 그대로다.
- 확인: MySQL 8.4의 열을 MariaDB 11.8과 새 MySQL 테이블로 옮기고, 그리드에서 읽었다.

## MySQL·MariaDB 데이터베이스를 새로 고칠 때의 문자 집합 (2026-12-29, 작업 1201)

- 증상: 데이터베이스의 문자 집합을 앱 밖이나 쿼리 창에서 바꾸고(`ALTER DATABASE … CHARACTER SET`) 새로 고쳐도 앱은 전의 것을 알고 있었다. 앱이 만드는 새 테이블의 문장에 전의 문자 집합이
  적혀서, 테이블이 데이터베이스의 새 기본값이 아닌 문자 집합을 가졌다. 다시 연결하면 맞았다. 26.5.1까지의 앱에 있다.
- 고침: `MySQLCatalog.refreshObject`가 문자 집합과 정렬 규칙을 다시 읽는다. 전에 읽은 적이 있을 때만 읽으므로 문장은 많아야 하나 는다. 테이블 하나를 새로 고칠 때는 읽지 않는다.
- 읽지 못하면 전에 읽은 값을 그대로 쓰고 로그에 남긴다. "읽지 않음"으로만 표시했다면 다음에 읽을 때 실패해 값을 잃는다.
- 확인: MySQL 8.4와 MariaDB 11.8에서 바꾼 뒤의 새 테이블 문장. MySQL에서는 메타데이터 연결을 닫고 새로 고쳐 전의 값이 남는 것도 봤다.
## StarRocks 열의 NOT NULL (2026-12-29, 작업 1195)

- 증상: 26.5.1까지 StarRocks의 모든 열이 거꾸로 보였다. NULL을 허용하는 열은 `NOT NULL`로, `NOT NULL`인 열은 NULL 허용으로 읽었다.
- 원인: `StarRocksTableColumn`이 `information_schema.columns`의 `IS_NULLABLE`이 `YES`인지를 생성자의 `notNull` 자리에 넘겼다. StarRocks 문서에서 `YES`는 NULL을 허용한다는 뜻이다
  ([columns](https://docs.starrocks.io/docs/sql-reference/information_schema/columns/)).
- 고침: `NO`일 때만 `NOT NULL`이다. 같은 꼴의 Doris와 GreptimeDB는 처음부터 그랬다. 뒤에서 이 값을 다시 뒤집는 곳은 없다. 읽는 곳은 모두 `isRequired()`를 그대로 쓴다.
- 이 값을 쓰는 곳: 열의 속성, ER 다이어그램, 열을 고치는 문장의 `NULL`·`NOT NULL`, 스키마 비교, StarRocks 테이블로 새 테이블을 만드는 데이터 옮기기. 테이블의 DDL은 서버의 `SHOW CREATE TABLE`이라 전에도 맞았다.
- 다른 드라이버: `NULLABLE`이나 `IS_NULLABLE`, `attnotnull` 같은 값을 읽는 곳을 모두 찾아보았고, 거꾸로 읽는 곳은 없었다.
- StarRocks 서버가 없어 실행해 보지 못했다. 코드와 문서로만 확인했다.

## Oracle이 받지 않던 NULL (2026-12-29, 작업 1202)

- 증상(26.5.1까지): 결과 표에서 네 형식의 칸을 NULL로 바꾸거나 NULL인 칸이 든 행을 복제하면 저장이 실패했다. 저장은 모두 되돌려졌고 바꾼 것은 표에 남았다. 다른 형식은 저장됐다.

  | 열의 형식 | 앱이 보낸 번호 | 오류 |
  |---|---|---|
  | `TIMESTAMP WITH TIME ZONE` | 101 | `ORA-00932`: `BINARY_DOUBLE`은 이 형식에 맞지 않음 |
  | `TIMESTAMP WITH LOCAL TIME ZONE` | 102 | `ORA-17004: Invalid column type: 102` |
  | `JSON`, `BFILE` | 1111(`Types.OTHER`) | `ORA-17004: Invalid column type: 1111` |

- 원인: 값 처리기는 NULL을 열의 형식 번호로 보낸다(`setNull`). 101과 102는 앱이 정한 번호다(`OracleConstants`). 드라이버에게 101은 `BINARY_DOUBLE`이고 102는 없는 번호다. 1111은 드라이버가
  받지 않는다. 값은 번호 없이 보내서 맞았다. DBeaver에서 온 코드다.
- 고친 것:
  - 시간대가 있는 두 형식은 그 처리기 둘(`OracleTemporalAccessorValueHandler`, `OracleTimestampValueHandler`)이 NULL을 `TIMESTAMP`로 보낸다(`OracleTimestampConverter.bindNull`).
    모든 NULL이 지나는 문장에서 바꾸지 않은 이유: 101은 드라이버의 `BINARY_DOUBLE`이기도 해서, 번호만으로는 앱이 준 101과 드라이버가 알려 준 101을 가를 수 없다.
  - 1111은 Oracle의 문장(`OraclePreparedStatement`)이 바꾼다. `BFILE`은 드라이버의 `BFILE`(-13), 나머지는 `VARCHAR`다. JSON의 처리기는 모든 DB가 함께 써서 처리기에서 바꾸지 않았다.
  - 앱의 번호를 바꾸지 않은 이유: 처리기 고르기, 리터럴, 날짜 검사가 101과 102로 두 형식을 가른다.
- NULL이 가는 길: 결과 표, 데이터 전송, 파일 가져오기, 매개변수가 있는 쿼리는 처리기나 표준 번호로 Oracle의 문장을 지난다. Agent의 도구는 드라이버의 문장을 직접 쓰고 드라이버가 알려 준 번호를
  보낸다. 쿼리 결과의 열도 형식 이름으로 앱의 형식을 찾으므로, 드라이버의 101이 앱의 처리기에 닿지 않는다.
- 서버가 받는 것(Oracle 26ai, 드라이버로 직접): `TIMESTAMP`의 NULL은 두 형식 모두에서 `INSERT`, `UPDATE … SET`, `MERGE`, `WHERE c = ?`에 쓰이고, 다음 행에 값이 있는 일괄 처리에서도 NULL과 값이
  제자리에 들어간다. `VARCHAR`의 NULL은 `JSON`에는 들어가고 `BFILE`에는 들어가지 않는다.
- 전부터 맞던 길: 새 행의 빈 칸(INSERT에 없음), Data Compare 스크립트(글로 쓴 `NULL`), 매개변수가 있는 쿼리(표준 번호), Agent의 행 고치기와 넣기, 테이블 복사.
- 다른 형식은 전에도 맞았다. 숫자, 글자, `LONG`, LOB, `RAW`, `DATE`, `TIMESTAMP`, `INTERVAL`, `BOOLEAN`, `XMLTYPE`, `SDO_GEOMETRY`, 사용자 형식을 표에서 NULL로 바꿔 확인했다. `ROWID`, `UROWID`, `VECTOR`,
  `ANYDATA`는 표에서 고칠 수 없다.
- YashanDB는 Oracle의 처리기를 쓰므로 시간대가 있는 두 형식의 NULL도 `TIMESTAMP`로 보낸다. 1111은 그 드라이버가 무엇을 받는지 몰라 그대로 둔다. 서버가 없어 실행하지 못했다.

## Hive 열 지우기 (2026-12-30, 작업 1358)

Hive에는 열 하나를 지우는 문장이 없어 `HiveTableColumnManager`가 남는 열을 모두 적은 `ALTER TABLE … REPLACE COLUMNS (…)`를 쓴다. 적은 것이 그대로 새 정의가 되므로
다르게 적은 형식과 설명은 바뀐다. 26.6.0까지:

- **`DECIMAL(38,0)` 열이 `DECIMAL`로 적혔다.** Hive의 `DECIMAL`은 `DECIMAL(10,0)`이라, 다른 열을 지우면 이 열의 자릿수가 줄었다. 공통 코드(`AbstractSQLDialect.getColumnTypeModifiers`)는
  열의 자릿수가 형식 목록의 것과 같으면 적지 않는데, 드라이버는 `DECIMAL`의 자릿수로 가장 큰 값(38)을 준다. `HiveSQLDialect`가 `DECIMAL`에는 자릿수를 언제나 쓴다. 열을 더하는 문장도 같다.
- **설명의 작은따옴표를 이스케이프하지 않았다.** 문장이 실패했고, 역슬래시는 사라지거나 다른 글자가 되었다.
- **지우는 열을 개체로 찾았다.** 지우기로 한 뒤 저장하기 전에 열 목록을 다시 읽었으면 지울 열이 문장에 남아 아무것도 지워지지 않았다. 이름으로 찾는다. 열이 목록의 끝에 그대로 있으면
  닫는 괄호 앞에 쉼표가 남을 수 있던 것도 없앴다. 앱에서는 지운 열이 목록에서 먼저 빠져서 이 쉼표는 재현되지 않았다.

문자열: Hive는 `''`를 작은따옴표로 읽지 않는다. 문법(`HiveLexer.g`의 `StringLiteral`)이 붙어 있는 두 문자열로 읽어 `'it''s'`가 `its`가 된다. 이스케이프는 역슬래시다
(`BaseSemanticAnalyzer.unescapeSQLString`). 방언은 이스케이프 문자가 역슬래시라고 알리면서 글자는 `''`로 썼다. `HiveSQLDialect.escapeString`이 `\'`와 `\\`를 쓴다. 방언에서 고쳤으므로 설명만이
아니라 앱이 Hive에 쓰는 모든 문자열(결과 표의 필터, 만든 INSERT)이 같이 바뀐다. 전에는 작은따옴표가 든 값의 필터가 오류 없이 다른 값을 찾았다.

새 인덱스: `HiveIndex`가 새 인덱스도 저장된 것이라고 알렸다. 테이블 디자이너는 저장되지 않은 것만 목록에 더하므로(`TableDesignSession.readObjects`) 만든 인덱스가 목록에 나오지 않았고, 같은 이름의
인덱스가 있는지 보는 검사도 건너뛰었다. 만드는 문장은 전과 같다.

남긴 것:

- 파티션이 있는 테이블에서는 열을 지울 수 없다. 서버가 주는 열 목록에는 파티션 열도 있고(`HiveMetaStore.get_schema_with_environment_context`), 이를 적은 문장은 서버가 거절한다
  (`Table.validateColumns`). 드라이버의 목록으로는 어느 열이 파티션 열인지 알 수 없다.
- 한 번에 열을 지우고 나서 새 열을 더하면 `REPLACE COLUMNS`에 새 열도 적혀 뒤의 `ADD COLUMNS`가 실패한다. 더하고 나서 지우면 맞다.
- 서버가 없어 실행해 보지 못했다. 앱에서 H2 연결에 Hive의 테이블 개체와 방언을 넣어 만든 문장과 Hive 2.3.9의 원본 코드로 확인했다.

## TOP과 이어 읽기 (2027-01-02, 작업 1450)

행 수 제한을 `TOP`으로 문장에 넣으면 이어 읽기가 첫 행부터 다시 읽었다. 그리드의 다음 행 읽기는 같은 행을 되풀이해 붙였고, 나눠 내보내기(구간마다 한 번씩 읽기)는
구간이 늘 꽉 차서 끝나지 않고 같은 행을 계속 썼다.

원인은 `QueryTransformerTop`이다. `TOP (offset + length)`은 어디서 끝낼지만 정하고 앞의 offset 행을 건너뛰지 못한다. 그런데 변환기가 `TOP`을 넣은 뒤에는 문장에 아무것도
넘기지 않아 건너뛰는 곳이 없었다. 이제 offset이 있으면 문장이 결과에서 그만큼 한 번 건너뛴다(`DBCStatement.setLimit(offset, 0)`). 행 수 제한은 넘기지 않는다. 끝은 `TOP`이
정했고, SQL Server에서 드라이버의 행 수 제한은 `SET ROWCOUNT`가 되어 여러 문장 테이블 반환 함수 안의 DML까지 줄인다.

`TOP`을 넣는 때는 다음과 같다.

- SQL Server의 단순 SELECT 모두. 옵션과 상관없이 넣는다(아래 "함수 안을 자르던 행 수 제한").
- Options > Query Results > 행 수 제한을 SQL 문에 넣기(기본 꺼짐)를 켠 일반 공급자의 SQL Server와 Sybase, Teradata, 그리고 드라이버의 제한을 그대로 쓰는 SQL Server 계열(같은 절)의 모든 단순 SELECT.

다른 변환기는 이미 한 번만 건너뛴다. `QueryTransformerLimit`은 `LIMIT`에 offset을 쓰거나, 쓰지 못하는 DB에서는 문장에 넘긴다. Oracle의 `QueryTransformerRowNum`도 문장에 넘긴다.

`ORDER BY`가 없는 문장은 서버가 읽을 때마다 같은 순서로 준다는 보장이 없다. 그래서 이어 읽은 행이 겹치거나 빠질 수 있다. 이것은 `TOP`을 쓰지 않아도 같다.

확인(SQL Server, 10행씩): columnstore 테이블, 여러 문장 함수와 인라인 함수, 옵션을 켠 보통 테이블, `DISTINCT`, `WITH`, `ORDER BY`가 있는 것과 없는 것, 자기 `TOP`이 있는 문장의 행 수를
세고 그리드와 나눠 내보내기를 앱에서 돌렸다. Teradata와 Sybase는 서버가 없어 코드만 읽었다.

`TOP`을 넣을 수 없는 이어 읽기(남은 행 모두 읽기, 자기 `TOP`이나 `OFFSET`, `UNION`이 있는 문장)는 다음 절에 있다.

## 함수 안을 자르던 행 수 제한 (2027-01-02, 작업 1475)

SQL Server에서 드라이버의 행 수 제한(`Statement.setMaxRows`)은 `SET ROWCOUNT`가 된다. 이 설정은 문장의 결과만이 아니라 문장이 부르는 함수 안의 문장도 자른다. 그래서 26.6.0까지 한 번에 읽는 행 수(기본 200)보다
많은 행을 안에서 다루는 함수를 쓰면 오류 없이 답이 달랐다. 행을 세는 함수는 그 수까지만 세었고, 여러 문장 함수를 읽는 뷰는 첫 화면이 비었다. 함수는 뷰와 계산된 열 안에도 있어 글만 보고는 알 수 없다.
함수를 찾아 가려내지 않고, 이제 `DBUtils.makeStatement`가 보내는 문장(쿼리 창, 테이블과 뷰의 데이터, 내보내기)에는 SQL Server에서 드라이버의 제한을 쓰지 않는다.

| 문장 | 어떻게 제한하나 |
|---|---|
| 단순 SELECT(`WITH`, `DISTINCT`, `ALL`, `OPTION`, 조인, 뷰 포함) | 글에 `TOP (앞의 행 수 + 읽을 행 수)`를 넣고 앞의 행을 지나친다 |
| 나머지 | 글을 그대로 보내고, 읽는 쪽이 필요한 행까지만 읽는다 |

- **나머지에 드는 것**: 자기 `TOP`이나 `OFFSET`이 있는 문장, 맨 바깥의 `UNION`·`EXCEPT`·`INTERSECT`, 괄호로 싼 SELECT, 문장이 여럿인 배치, `EXEC`, `SELECT … INTO`, 변수에 넣는 SELECT, `FOR XML`·`FOR JSON`·`FOR BROWSE`, `NEXT VALUE FOR`,
  힌트 `USE PLAN`, `FROM`이 없는 SELECT. `TOP`은 이런 문장에서 거절되거나 행이 아닌 것을 자른다(`FOR JSON`은 문서를, 변수에 넣는 SELECT는 계산을).
- **자리는 토큰으로 찾는다**(`SQLServerQueryTransformerLimit`): 주석, 문자열, `[..]`와 `".."`, 괄호와 `CASE` 안을 건너뛰고 첫 SELECT 뒤에 넣는다. 파서가 모르는 문장에도 맞고, 힌트와 주석이 남는다. 공백은 서버가 공백으로 보는 문자다(웹에서 붙여 넣은 글의 U+00A0도). 모르는 문자가 따옴표와 주석 밖에 있거나 확실하지 않으면 넣지 않는다.
  줄을 바꾸지 않으므로 서버가 알리는 오류의 줄은 사용자의 글과 같다(SQL Server는 열을 알리지 않는다). `?`의 순서도 그대로다.
- **기록은 사용자의 글로 남는다**: 쿼리 기록에는 `TOP`을 넣기 전의 글이 남는다(`DBCStatement.getRecordedQueryString`). 실제 실행 계획에는 서버가 받은 글과 `Top` 연산자가 보인다.
  글이 똑같아야 맞는 계획 지침(plan guide)은 `TOP`을 넣은 글에는 맞지 않는다.
- **커서를 쓰지 않는다**: 제한이 없는 스크롤되는 결과는 정적 커서가 되어 결과를 모두 `tempdb`에 적은 뒤에야 첫 행을 준다. 그래서 이어 읽기는 앞의 행을 다시 읽어 지나친다(40만 행 `UNION ALL`의 둘째 200행: 커서 1.2~1.4초, 지나치기 0.3초).
  커서가 없으므로 클러스터형 columnstore 인덱스가 있는 테이블의 이어 읽기도 거절되지 않는다(오류 35370). 작업 1466은 그런 테이블인지를 보내기 전에 카탈로그에 물었는데, 그 확인은 필요 없어져 뺐다. 사용자의 트랜잭션 안에서
  묻는 것도 없어졌다. 예외는 사용자가 연결 속성에 `selectMethod=cursor`를 적은 때다. 그러면 드라이버가 모든 문장에 커서를 열고, 서버는 이런 테이블을 첫 화면부터 거절한다.
- **순서**: `ORDER BY`에 같은 값이 여럿이면 쪽 사이에 행이 겹치거나 빠질 수 있다. 쿼리가 쪽마다 다시 돌기 때문이며 `SET ROWCOUNT`에서도 같았다. 20만 행을 인덱스 없는 열로 정렬해 세 쪽씩 여섯 번 읽었을 때 겹친 행은
  쪽이 200행이면 전 44·지금 45, 50행이면 전 5·지금 7~8이었다.

**드는 것**(SQL Server 2022, 20만~40만 행):

- 단순 SELECT의 첫 200행은 전과 같은 정도다. 이어 읽기는 전보다 빠르다(여섯 쪽에 0.3~0.9초, 전에는 1.1~2.9초).
- 제한이 없는 문장은 필요한 행을 읽은 뒤 결과를 닫을 때 드라이버가 나머지를 받아 버린다. 40만 행에 0.2~0.4초였고, 그동안 그 세션은 바쁘다. 다음 문장은 그 뒤에 나간다. 자기 `TOP`, `UNION`, `EXEC`의 첫 화면은 전에도 이랬고,
  이제 이어 읽기도 그렇다(전에는 0~0.06초). 남은 것을 취소로 끊지는 않는다. `XACT_ABORT ON`에서는 취소가 사용자의 열린 트랜잭션을 되돌린다(넣어 둔 행이 없어지는 것을 확인했다. `OFF`에서는 남는다).
- 메모리는 늘지 않는다. 드라이버의 기본(`responseBuffering=adaptive`)에서는 결과를 들고 있지 않는다. 연결 속성이 `full`이면 결과 전체를 든다(같은 결과에서 6MB). 이때도 첫 화면은 전과 같다.
- 읽은 행의 잠금을 지키는 때(`REPEATABLE READ`, `SERIALIZABLE`, 힌트 `HOLDLOCK`) 단순 SELECT는 전과 같은 수를 잠근다. 제한이 없는 문장은 이어 읽을 때 첫 화면과 같은 수, 곧 문장이 주는 모든 행을 잠근다. 40만 행 `UNION ALL`이면
  행 400개 대신 테이블 둘의 공유 잠금이다. `OFFSET`이 있는 문장은 첫 화면도 그렇다(200행 대신 모두). 기본인 `READ COMMITTED`에서는 남는 잠금이 없다.

**바뀌지 않는 것**: Azure Synapse·Fabric, Babelfish, jTDS 드라이버, 일반 공급자(레거시 SQL Server, Sybase)는 드라이버의 제한을 그대로 쓴다(`SQLServerDataSource.isLimitedByTextOnly`). 확인할 서버가 없어 `TOP`이 맞는지 알 수 없다.
만들어 주는 `SELECT TOP 1000` 스크립트도 전과 같다(`DBCQueryTransformType.SCRIPT_ROW_LIMIT`). 사용자가 직접 적은 `SET ROWCOUNT`는 그 세션에서 그대로 듣는다.
드라이버의 제한을 직접 부르는 곳(데이터 찾기, 열과 외래 키와 쿼리 매개변수의 값 목록, Agent의 조회 일부)도 아직 전과 같다. 바뀔 행 미리 보기는 전부터 글에 `TOP`을 적고, 수를 셀 때는 제한이 없다.

확인(SQL Server 2022, 앱, 15행씩 끝까지 읽은 것과 한 번에 읽은 것을 비교): 여러 문장 함수, 스칼라 함수, 그것을 쓰는 뷰·조인·`APPLY`·하위 쿼리·`WITH`, 자기 `TOP`, `OFFSET`, `UNION`, `EXEC`, 클러스터형 columnstore 인덱스가 있는 테이블과 그
동의어, 다른 데이터베이스. 탐색기에서 연 뷰의 데이터와 행 수, 그리드의 다음 행 읽기와 모두 읽기, 셀을 고쳐 저장하기, 값으로 거르기, CSV 내보내기, `?` 매개변수, 쿼리 기록, 여러 줄 문장의 오류 줄. 행을 넣은 열린 트랜잭션은
`XACT_ABORT ON`에서도 이어 읽은 뒤 그대로 열려 있다.

## 확인 (2026-11-07)

빌드한 Swing 제품(`-vm …\bin\server\jvm.dll`, 시험 작업 공간 사본)에 같은 프로세스 안에서 도는 시험 코드를 붙여 모델을 불렀다(OS 입력 없음).
데이터베이스: PostgreSQL 17(`chr_mfb` 스키마), SQL Server 2022(`chr_mfb`), MariaDB 11.8(`chr_mfb`).

- #47: `p_kinds` `@a` IN, `@b` OUT, `f_kinds` 반환 값 RETURN, `@x` IN.
- #48: 앱이 패키지 목록(0개)을 읽은 뒤 밖에서 `mfb_pkg`를 만들고, 다시 읽기만 하면 0개(캐시), `refreshObject` 뒤 1개.
- #50: 등록된 정의 `postgresql.blockIO valueType=integer calc=delta`.
- #60: `coll_src.name`(`text COLLATE "C"`)의 복사본 DDL — 형식 그대로 `ADD name text COLLATE "C" NULL`, `int4`로 바꾸면 `ADD name int4 NULL`,
  `varchar(20)`으로 바꾸면 `ADD name varchar(20) COLLATE "C" NULL`(정렬 규칙 유지). 고치기 전 빌드에서 `int4`는 `ADD name int4 STORAGE EXTENDED NULL`이었다
  (정렬 규칙만 고친 중간 빌드에서 확인. 그 전 코드는 `COLLATE "C"`도 붙인다).
- #70: 위 "MySQL/MariaDB 계획의 비용"의 숫자(고치기 전 값은 같은 JSON에 고치기 전 계산을 적용).
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: SQL Server 매개변수 종류를 쓰는 자동완성·프로시저 호출, MariaDB 데이터베이스 새로 고침,
  PostgreSQL 대시보드, PostgreSQL 새 열·복사한 열의 DDL(테이블 디자이너), MySQL/MariaDB 계획 그림의 비용.

## 남긴 것

- OceanBase 계획(`OceanbasePlanNodeJSON.getNodeCost`)도 자식 비용을 `long`으로 더한다. `COST`가 정수면 문제가 없고, 확인할 시험 DB가 없다.
- SQL Server OUTPUT 매개변수는 입력도 받지만 OUT으로 둔다. 자동완성은 OUTPUT 매개변수를 입력으로 제안하지 않는다.
- Altibase·Dameng·DB2·CUBRID 시퀀스의 ALTER도 모든 절을 다시 적는다(위 "Oracle ALTER SEQUENCE"). 그 DB가 바꾸지 않은 절을 거절하는지 확인한 뒤 고친다.
- Oracle 시퀀스의 Value(마지막 값)는 고칠 수 있게 보이지만 문장이 없다. Oracle 18c 이상 `ALTER SEQUENCE … RESTART START WITH n`으로 넣을 수 있다(새 기능이라 두지 않음).
- Schema Compare는 열 형식을 화면용 이름(`getFullTypeName`, SQL Server 사용자 정의 형식은 이름만)으로 비교해 `sales.phone`과 `dbo.phone`을 같다고
  본다. 동기화 스크립트의 새 열은 전용 드라이버에서 형식을 찾지 못해 기본 형식(`varchar(길이)`)이, 일반 모델에서 이름만 쓰인다. 스키마를 바꾸는
  비교(`sales` → `sales2`)에서는 형식의 스키마도 바꿔야 하므로 비교 모듈(`cmp.simple`)을 함께 고쳐야 한다(결함 547에서 확인).
- 일반 공급자 SQL Server의 방언은 처음 SQL 글을 칠할 때(`JDBCSQLDialect.getDataTypes`) 드라이버의 형식 목록(현재 DB의 사용자 형식 포함)을 형식
  키워드로 넣는다. 그 뒤로 형식 이름과 같은 열 이름에 따옴표가 붙어(`[phone]`) 같은 테이블의 DDL이 앞서 연 글에 따라 달라진다(결함 547에서 확인).
- `JDBCUtils.getDataKindByTypeID`(model.jdbc)는 `NCHAR`(-15)를 STRING으로 보지 않는다(UNKNOWN). 일반 SQL Server 모델은 ext.mssql에서 고쳤고(결함 556),
  다른 일반 드라이버의 `NCHAR` 열은 그대로다. 일반 SQL Server 모델의 `datetimeoffset`(-155)과 `sql_variant`(-150)도 UNKNOWN이다(DDL 글은 맞음).
- `SQLServerDialectBase.getColumnTypeModifiers`는 `sql_variant`를 길이를 쓰는 문자열 형식에 넣고 있다. 지금은 두 모델 모두 그 열이 STRING이 아니라
  닿지 않지만, 닿으면 `sql_variant(8016)`처럼 실행되지 않는 글을 쓴다(결함 556에서 확인).
- 일반 SQL Server 모델의 함수 반환 값(`@RETURN_VALUE`)은 매개변수 종류가 RESULTSET이다. `sp_sproc_columns`의 `COLUMN_TYPE`(5)이 ODBC 값이라
  JDBC 함수 열 번호로 읽으면 결과 열이 되기 때문이다(ext.generic). 다중 문 테이블 반환 함수의 결과 표(`@TABLE_RETURN_VALUE`)와 CLR 함수(`FS`·`FT`)는
  목록에 없다(고치기 전에도 없음, 결함 558에서 확인).
- 전용 드라이버의 SQL 생성 ▸ CALL은 입력 매개변수 주석에 데이터 형식의 기본 길이를 쓴다(`nvarchar(12)` 매개변수가 `nvarchar(4000)`, `char(5)`가
  `char(8000)`). 주석만 다르고 실행에는 영향이 없다. 전용 드라이버의 매개변수 길이는 형식 이름이 `nchar`·`nvarchar`일 때만 나누므로 `nchar` 위의
  별칭 형식 매개변수는 바이트일 수 있다(코드만 확인, 결함 558).
- 전용 드라이버의 테이블 DDL은 정렬 규칙이 데이터베이스 기본값인 열에도 `COLLATE`를 쓴다. 일반 모델은 기본값과 다른 열만 쓴다(결함 551).
- Oracle 시퀀스 DDL은 `SHARD`를 쓰지 않는다(DBMS_METADATA 기본과 같음). 샤딩된 데이터베이스가 없어 확인하지 못했다(결함 557).
- Schema Compare는 시퀀스의 `KEEP`·`SCALE`·`EXTEND`·`SESSION` 차이를 비교하지 않고 동기화 스크립트도 바꾸지 않는다(`cmp.simple`, 결함 557에서 확인).
- 일반 SQL Server 모델의 시노님에는 DDL 탭과 지우기가 없다(`GenericSynonym`이 스크립트 개체가 아니고 관리자가 없다, 고치기 전과 같다. 결함 576에서 확인).
- Schema Compare 글의 일반 SQL Server 지우기는 개체마다 같은 `USE <대상 DB>`를 다시 쓴다(겹칠 뿐 결과는 같다, 결함 576).
- 일반 SQL Server 모델의 뷰·테이블·열의 설명(Description)은 Properties에서 고칠 수 없다(메타 모델의 `tableCommentEditable`·
  `tableColumnCommentEditable`이 false, ext.generic). 그래서 뷰의 설명만 고치는 저장이 쓰는 `COMMENT ON VIEW`(`GenericViewManager`, ext.generic,
  결함 582에서 코드로 확인)는 화면에서 닿지 않는다(결함 588에서 확인). 고칠 수 있게 하려면 ext.mssql에서 그 값을 true로 하고 뷰·테이블·열
  관리자의 설명 문장을 개체의 DB에서 도는 `sp_addextendedproperty`·`sp_updateextendedproperty`로 바꿔야 한다(새 기능). Sybase 트리거의 Modify는 여전히 "Not implemented"다(Sybase 서버가 없어 문장을 확인하지 못했다, 결함 582).
- 일반 실행 문맥의 기본 카탈로그(문맥의 "model default")는 처음에 비어 있다가, 같은 연결의 다른 창이 카탈로그를 고른 뒤 연결의 기본 DB로 채워진다
  (고른 개체 종류를 데이터 소스가 함께 쓴다, ext.generic). 세션의 DB 판단은 기본 개체를 먼저 보므로 결과는 같다(결함 582에서 확인).
- 일반 공급자의 SQL Server 연결로 여는 쿼리 창 글(DDL 탭의 Open in Query Window, Generate SQL)에는 `USE <개체 DB>`가 붙지 않고, New Sequence 틀이
  없다(`SourceScripts`가 전용 드라이버만 안다, ui.swing).
- 일반 SQL Server 모델은 뷰와 열의 설명을 읽지 않는다(뷰는 비고, 열은 JDBC `REMARKS`가 비어 있다). 그래서 테이블 DDL에 열의 설명이 없고, 뷰의
  DDL에도 설명이 없다. 서버가 지은 이름의 기본값 설명은 DDL에 없다(전용 드라이버도 같다, 결함 589). 이 모델의 인덱스·시노님에는 DDL 탭이 없고,
  형식 목록에는 사용자 정의 형식이 없다(결함 588에서 확인).
- 일반 SQL Server 모델은 고유 제약 조건을 키로 읽지 않는다(`getPrimaryKeys`뿐, ext.generic). 그 테이블 DDL은 고유 제약 조건을 같은 이름의
  `CREATE UNIQUE INDEX`로 쓰므로 실행하면 제약 조건이 아닌 고유 인덱스가 된다. 필터 인덱스의 필터(`sp_statistics`의 `FILTER_CONDITION`)와
  포함 열도 읽지 않아 글에 없다(결함 612에서 확인).
- CUBRID 개체 찾기(`CubridStructureAssistant.findTablesByMask`)는 상위 스키마가 주어져도 `class_name LIKE ?`로만 골라 모든 소유자의 테이블을
  돌려준다. 스키마 하나 안에서 찾으면 다른 스키마의 테이블도 나온다. 코드로 봄, 서버 없음(결함 629).
- CUBRID 스키마의 모든 열을 한 번에 읽을 때(`prepareTableColumnLoadStatement`에 테이블 없음) 질의가 조건 없이 데이터베이스의 모든 열을 읽는다.
  결과에 `TABLE_NAME` 열이 없어 행은 모두 버려지고 테이블마다 다시 읽는다(섞이지는 않는다). 코드로 봄, 서버 없음(결함 629).
- 일반 모델의 겹쳐 쓴 루틴은 탐색기와 Object Details 제목에 같은 이름으로 여럿 보인다(노드 id는 특정 이름이라 다르다). 전용 PostgreSQL
  모델처럼 인수 형식을 붙이려면(`DBPOverloadedObject`) 목록을 읽을 때 겹친 이름마다 매개변수를 미리 읽어야 한다(목록 읽기에 메타데이터 호출이
  늘고, 매개변수 읽기를 재정의한 드라이버마다 그 읽기가 목록 읽기 안에서 돈다). 새 표시라 두지 않았다(결함 624).
- H2 별칭의 자바 메서드 겹쳐 쓰기와 DuckDB 매크로 겹쳐 쓰기는 하나만 지우는 문장이 없어 지우기가 모두를 지운다(결함 657, 문서로 봄).
- GBase 8s 루틴 목록은 컨테이너마다 현재 데이터베이스의 `sysprocedures`를 소유자 조건 없이 읽는다(고치기 전부터). 드라이버 기본값인 Oracle 모드
  (`SQLMODE=oracle`)에서 이 모델의 스키마는 데이터베이스라(테이블 읽기의 `schema.` 접두어, 데이터베이스 이름의 시스템 스키마 목록), 소유자 조건
  `owner=스키마`를 넣으면 목록이 빌 수 있다. 다른 모드에서 스키마가 소유자이면 각 스키마에 모든 소유자의 루틴이 보이고, 다른 소유자의 루틴은 지우기가
  "no longer exists"로 멈춘다(결함 666이 남긴 거름). 소유자 조건이나 다른 데이터베이스의 `db:sysprocedures` 접두어 중 무엇이 맞는지는 서버로 정해야
  한다(결함 661, 코드로 봄). 같은 모델의 테이블 읽기도 소유자로 거르지 않는다.
- GBase 8s Oracle 모드의 루틴 지우기 글은 데이터베이스 이름으로 한정한다(`mydb.f(integer)`). ANSI 데이터베이스에서 같은 서명의 루틴이 소유자마다
  있으면 이 글은 소유자를 가리지 못한다(결함 666, Informix 문서로 봄, 서버 없음).
- Informix 루틴 목록의 종류는 아직 드라이버의 `PROCEDURE_TYPE`에서 온다(일반 목록, `hasFunctionSupport`가 거짓). 지우기는 결함 675부터
  `sysprocedures.isproc`을 쓰지만, 목록의 종류를 쓰는 곳(나뉜 프로시저·함수 폴더, Execute Procedure의 호출 글)은 드라이버의 값이 `isproc`과
  어긋나면 그대로 틀린다. 목록을 `sysprocedures`로 읽는 것(GBase 8s처럼)은 목록 읽기를 바꾸는 일이라 하지 않았다. 드라이버의 값은 보지 못했다
  (결함 675에서 코드로 봄).
- GBase 8s 목록은 `sysprocedures.isproc` `u`를 PROCEDURE로 둔다. Informix 문서의 `isproc`은 `t`·`f`뿐이라 `u`가 무엇인지, 그 루틴에
  `DROP PROCEDURE`가 맞는지는 GBase 8s 서버로 정해야 한다(결함 675에서 코드로 봄).
- Netezza 사용자 정의 집계(`_V_AGGREGATE`, `DROP AGGREGATE`)는 `_V_PROCEDURE`·`_V_FUNCTION` 어디에도 없어 지우기가 "no longer exists"다. 드라이버가
  집계를 목록에 내는지는 보지 못했다(결함 665에서 코드로 봄).
- Schema Compare의 루틴 키는 모델마다 형식 이름이 다르다(전용 PostgreSQL `f_ov(int4)`, 일반 PostgreSQL `f_ov(integer)`). 한쪽은 전용, 다른 쪽은
  일반 연결인 비교에서는 루틴이 짝지어지지 않는다(고치기 전에는 일반 쪽이 이름뿐이라 역시 짝이 없었다, 결함 634).
- Snowflake·Vertica(값이 참인 다른 일반 메타 모델)의 Schema Compare 루틴 키는 기본 읽기(매개변수)다. 서버가 없어 확인하지 못했다(결함 634).
- Schema Compare의 "다름" 루틴은 CREATE OR REPLACE로 쓴다. PostgreSQL은 입력 매개변수 이름이 바뀌는 CREATE OR REPLACE를 거절한다(42P13
  "cannot change name of input parameter"). 매개변수 이름만 다른 루틴의 동기화 글은 실행에서 멈춘다(두 모델 같다, cmp.simple, 결함 634에서 확인).
- 여러 스키마의 테이블 목록을 한 연결에서 동시에 읽으면(다시 연결한 뒤 열린 문서들이 노드를 함께 다시 찾을 때) 앱 기록에 쿼리 관리자 경고
  ("… meta info not found", "Can't properly handle statement close")가 남는다. 쿼리 관리자가 한 연결의 문장 기록을 잠그지 않아서이고(model
  `QMMConnectionInfo`), 읽기 결과와는 상관없다(결함 617에서 확인).
- 일반 SQL Server 모델의 메타데이터 연결에서 문장으로 도는 읽기 가운데 세션의 DB에 기대는 것(jTDS 항목의 매개변수를 Microsoft 드라이버에 둔 연결의
  `select db_name()`)은 드라이버가 메타데이터 호출 안에서 DB를 바꾼 사이에 끼면 개체의 DB를 읽을 수 있다. 드라이버의 메타데이터 호출과
  `getCatalog`만 잠근다(결함 615).
- 두 SQL Server 모델의 테이블 크기에는 XML·전체 텍스트 인덱스가 쓰는 내부 테이블이 들지 않는다(`sp_spaceused`는 넣는다). 일반 모델의 스키마 단위 통계는 카탈로그 없는
  연결에서 읽지 않는다(Swing에서 부르는 곳이 없고 테이블마다 읽는 값은 맞다, 결함 620).
- 일반 SQL Server 모델의 Pages 속성(`SQLServerGenericTable.getPages`)은 통계를 스스로 읽지 않는다(진행 모니터를 받지 않는 getter). Table size나
  Row Count(속성 순서 3, 4, Pages는 5)가 먼저 읽힌 뒤에야 값이 있다(Sybase도 전부터 같다, 코드로 봄, 결함 623).
- Mimer 이름만 받는 New …(결함 678에서 정리, 위 "Mimer의 이름만 받는 New …")에서 남긴 것:
  - 스키마, 그룹 소속, 시퀀스·도메인·루틴 권한은 이름만으로 맞는 문장이 되지만 모델이 `DBPNamedObject2`가 아니어서 껐다. 같은 모양의 프로그램·
    문장·형식 권한처럼 `setName`을 받게 하면 New로 다시 만들 수 있다(`MimerSchema`는 탐색기의 바로 이름 바꾸기가 나오지 않게 일부러 받지 않는다고
    클래스 주석에 적혀 있다. Swing의 Rename은 `DBEObjectRenamer`를 본다). Owned Schemas 폴더에서는 관리자의 `CREATE SCHEMA "이름"`이 그 사용자의
    스키마를 만들지 않으므로(설명서의 ident 이름 절이 필요) 그 폴더는 따로 봐야 한다.
  - 시스템 권한의 New는 이름 칸에 권한 종류(BACKUP 등 6개)를 받아 따옴표 없이 `GRANT` 문장에 넣는다. 다른 글은 서버가 거절할 때까지 막지 않는다.
  - 모델이 `DBPNamedObject2`가 아닌 다른 드라이버의 종류는 이름만 길이 New를 내지 않는다(ui.swing, [swing-create-objects.md](swing-create-objects.md)
    "이름을 받지 못하는 종류", 결함 679). DB2 스키마·시퀀스, Dameng·HANA 스키마, CUBRID 사용자는 모델이 이름을 받게 해 New를 되살렸고
    (작업 681, 같은 문서 "되살린 이름만 New"), GaussDB 패키지는 자리표시 본문을 만들지 않으려고 숨긴 채 둔다. 그 목록의
    SQL Server·MySQL·Oracle 종류는 보안·틀 길로 가고, ShardSphere 스트림 폴더는 형식이 없어 이 길에 들지 않는다.
  - 끈 관리자에 남은 만들기 전용 코드(모델의 CREATE 문장, 쓰는 곳이 없는 setter)와 다른 Mimer 파일의 지운 SWT를 적은 주석.
- 드라이버 번들의 목록 문장 메서드(`prepareObjectsStatement`·`prepareLookupStatement`·`prepareChildrenStatement`)는 대부분 문장을 준비한 뒤
  매개변수를 넣고 돌려준다. 매개변수 넣기가 실패하면 그 문장은 닫히지 않는다(공용 캐시는 받지 못한 문장을 닫을 수 없다). 결함 676에서
  `JDBCObjectSimpleCache`만 고쳤다(코드로 봄).
- 모든 JDBC 드라이버의 연결 초기화(model.jdbc, 결함 690에서 코드로 봄): `JDBCDataSource.initialize`는 방언의 `initDriverSettings`가 던진 것을 기록만
  하고(`JDBCDataSource.java:669-674`), `readDatabaseServerVersion`은 버전을 읽지 못하면 0.0으로 둔다(`:696-708`). CUBRID는 연결의 첫 세션에서 그 값으로
  DBMS_OUTPUT 지원(11.4 이상, `CubridDataSource.checkSupportDbmsOutput`)을 정한다. 버전 읽기가 그때만 실패하고 초기화에서 성공하면 서버 출력이 꺼진
  채로 남는다.
- 쿼리 메시지의 오류 머리말(`SqlEditorPanel.describeError`, ui.swing)은 오류 코드를 늘 쓴다: PostgreSQL은 `Msg 0, State 42P01, …`, MariaDB
  드라이버 오류는 `Msg -1, …`. `SQLState.isVendorCode`를 따르게 하려면 코드가 없을 때의 머리말 꼴(`Msg` 없이 `State …`부터, 또는 `Error, State …`)을
  정해야 하고 새 문구가 필요하며 PostgreSQL 오류 머리말이 모두 바뀐다. 문서에 적힌 꼴(swing-query-commands.md, swing-sql-terminal.md)이라 결정으로
  남겼다(결함 688, 아래 "감싸지 않은 SQLException의 오류 코드"). 음수 서버 코드는 지금도 보인다.
- SQL Server 테이블 형식의 확장 속성: 모델이 `class` 1과 테이블의 `object_id`로 읽어 늘 비고, 문장의 수준 1이 `Table`이다(서버는 `TYPE`,
  `class` 6·8). 탐색 트리에 폴더가 없어 닿지 않는다(결함 685, "SQL Server 뷰의 확장 속성").

## 변경 이력

- 2026-11-07 최초 작성: SQL Server 매개변수 종류(#47), MariaDB 패키지 캐시(#48), PostgreSQL Block IO 단위(#50), PostgreSQL 복사한 열의 COLLATE·STORAGE(#60),
  MySQL/MariaDB 계획 비용(#70).
- 2026-11-08 "작은 모델·안전·라이선스 수정": 변경을 하는 모델 확인 네 곳의 기본 단추(#17), Oracle DBMS_OUTPUT을 열린 세션에도 적용(#4), 슬래시 Windows 경로(#5),
  연결 유형 이름의 언어(#3), MySQL 5 (Legacy)·StarRocks 라이선스 표기(#12), `LICENSE.md`의 JFreeChart 줄(#49).
- 2026-11-08 "후속 수정 3": Oracle 계획 노드의 부모 번호와 저장한 계획 읽기(#24, Altibase 같은 원인).
- 2026-11-08 "후속 수정 3": Oracle 형식 컴파일의 개체 종류, SQL Server 루틴 매개변수의 길이와 루틴 설명의 정밀도(#31).
- 2026-11-08 "후속 수정 3": SQL 로그 파일 핸들, Options OK의 저장 실패 알림(#33).
- 2026-11-08 "후속 수정 3": 머리말, Oracle View DDL의 ORA-38802 조사(#30, 재현 안 됨), 확인 표.
- 2026-11-08 "모델 DDL 수정"(`chromite/model-ddl-fixes`, 후속 저녁 #35): Oracle ALTER SEQUENCE는 바꾼 절만, PostgreSQL Partition by·파티션 식은 저장된 객체에서 읽기 전용.
- 2026-11-22 Oracle View DDL의 ORA-38802(#30) 고침(앱 변경 #162, `chromite/oracle-getddl-23ai`): 23ai 이상에서 메타데이터 세션의 기본 옵티마이저 버전 11.2.0.4,
  사실 표, 설정이 얻는 시간, 고르지 않은 방법, 앱 확인. 회귀 테스트는 실행하지 않았다.
- 2026-12-03 "호출 문 OUT 매개변수의 NULL"(앱 변경 #237, `chromite/null-out-param`): `JDBCResultSetCallable.wasNull`이 문장의 `wasNull`을 돌려줌.
  NULL인 정수·BOOLEAN 등 OUT 값이 0으로 보이던 것. 회귀 테스트는 실행하지 않았다.
- 2026-12-05 머리말에 MariaDB 시퀀스(앱 변경 #224·#225) 기록의 자리를 더함([schema-compare.md](schema-compare.md)).
- 2026-12-05 "이름 찾기의 시퀀스·시노님·인덱스"(앱 변경 246, `chromite/name-lookup-kinds`): 아무 개체 조회가 기존 조회 실패 뒤 이름이 가리키는 컨테이너의
  시퀀스·시노님·인덱스 목록(Object Explorer 트리 항목의 getter)을 봄. 회귀 테스트는 실행하지 않았다.
- 2026-12-05 같은 절의 후속 수정(앱 변경 252, `chromite/ctrl-click-unopened-db`): 그 조회가 아직 열지 않은 PostgreSQL 데이터베이스를 열지 않음.
  회귀 테스트는 실행하지 않았다.
- 2026-12-06 "코드에서 본 작은 결함 세 가지"(앱 변경 265, `chromite/small-code-findings-265`): 일반 SQL Server 메타 모델의 닿지 않는 `CREATE OR REPLACE VIEW`
  분기를 지움, SQL 생성 ▸ CALL(SQL Server)의 이름을 방언의 `quoteIdentifier`로 씀, Oracle 테이블 트리거 관리자가 글의 첫 낱말로 `CREATE OR REPLACE`를 정함.
  머리말에 자리를 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-06 같은 절의 후속 수정(앱 변경 265, PR #467 CodeQL `java/redos`): Oracle 테이블 트리거의 `CREATE` 판단을 정규식에서 앞에서부터 읽는
  `startsWithCreate`로 바꿈. 주석 안으로 되돌아가 생기던 틀린 답, 제곱 시간, StackOverflowError. 앱 증상은 없음을 확인. 회귀 테스트는 실행하지 않았다.
- 2026-12-06 "Oracle 원본 글의 이름"(앱 변경 283, `chromite/oracle-create-replace-names`): `insertCreateReplace`·`normalizeSourceName`·YashanDB가
  이름을 Oracle 규칙대로 알아봄(한글로 시작하는 이름의 수정 글에 `CREATE OR REPLACE`, 본문 주석·중첩 루틴으로 개체 이름이 바뀌던 것). 회귀 테스트는 실행하지 않았다.
- 2026-12-11 "새 개체 이름 고르기의 취소"(앱 변경 278, `chromite/new-object-name-cancel`): `DBUtils.makeNewObjectName`이 취소되면 조회의 답과 상관없이
  `DBInterruptedException`으로 끝남(모든 이름에 "있음"을 답하는 조회에서 끝나지 않던 것, 취소 뒤 읽지 않은 캐시의 "없음"을 믿고 이미 있는 이름을 고르던 것).
  CUBRID 열 관리자의 따로 둔 이름 반복(`CubridTableColumnManager.getNewColumnName`)에도 같은 취소 규칙(이름은 그대로 소문자 `column1`…).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 디자이너의 새 열(CUBRID 포함), PostgreSQL 새 정책, pgAgent 새 작업·단계·일정,
  데이터 전송·스키마 비교의 열 만들기(CUBRID 포함).
- 2026-12-12 "성공한 빈 읽기"(앱 변경 323, `chromite/jdbc-cache-empty-read`): `JDBCStructCache`·`JDBCCompositeCache`·`JDBCObjectWithParentCache`가
  오류 없이 끝난 빈 전체 읽기도 기억함(빈 스키마에서 없는 이름마다 목록을 다시 읽던 것). 지원하지 않는다고 거절한 읽기·취소·오류는 기억하지 않음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 JDBC 드라이버의 탐색기 목록, 자동완성, 이름 찾기.
- 2026-12-15 "일반 드라이버의 프로시저·패키지 목록"(앱 변경 361, `chromite/altibase-duplicate-routine-nodes`): `GenericObjectContainer`가 두 목록을 한 번만 읽음.
  회귀 테스트는 실행하지 않았다.
- 2026-12-20 "SQL Server 사용자 정의 형식 열과 일반 SQL Server 모델의 소스"(결함 539, `chromite/defect-539-mssql-alias-type-generic-source`): 사용자 정의
  형식의 SQL 이름이 `스키마.형식`, 그 열에 `COLLATE`를 붙이지 않음. 일반 SQL Server 모델이 뷰·루틴·트리거 소스를 `sys.sql_modules`에서 읽음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 테이블·테이블 형식·형식·스키마 DDL, 테이블 디자이너 열 추가·변경, 형식 삭제,
  SQL 생성 ▸ CALL, 일반 공급자 SQL Server의 뷰·루틴·트리거 DDL.
- 2026-12-20 "일반 SQL Server 모델의 사용자 정의 형식 열"(결함 547, `chromite/defect-547-mssql-type-names`): 일반 모델의 테이블 DDL이 사용자 정의 형식을
  `스키마.형식`으로 씀. "남긴 것"에 Schema Compare의 형식 이름과 일반 SQL Server 방언의 따옴표. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  일반 공급자 SQL Server의 테이블 열 읽기, 테이블 DDL·Generate SQL·새 열 스크립트.
- 2026-12-20 "일반 SQL Server 모델의 열 길이와 정렬 규칙"(결함 551, `chromite/defect-551-generic-mssql-column-types`): 8000보다 긴 길이만 `(MAX)`,
  일반 공급자의 SQL Server(2005 이상)도 `(MAX)`. 일반 모델의 테이블 DDL이 기본값과 다른 정렬 규칙을 `COLLATE`로 씀. "남긴 것"에 일반 모델의
  `nchar` 길이, 루틴 종류와 매개변수 형식 이름, 전용 드라이버의 `COLLATE`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server
  (두 모델) 테이블 DDL·Generate SQL·새 열 스크립트, 별칭 형식 DDL, SQL 생성 ▸ CALL의 형식 주석, Schema Compare 스크립트의 길이 8000 열,
  일반 공급자 Sybase 테이블 DDL.
- 2026-12-20 "Oracle 시퀀스 DDL의 START WITH와 테이블 DDL의 외래 키"(결함 555, `chromite/defect-555-oracle-sequence-start-fk-option`): 데이터베이스에 있는
  시퀀스의 DDL에 `START WITH <LAST_NUMBER>`(정의를 만들 때 서버에서 다시 읽음), Oracle 테이블 DDL은 외래 키 옵션이 없으면 외래 키를 따로 씀. "남긴 것"에
  시퀀스의 `KEEP`·`SCALE`·`SESSION`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle 시퀀스의 DDL 탭·Generate SQL·스키마 DDL·Value 속성,
  Schema Compare의 새 Oracle 시퀀스·외래 키 이름·DDL 창, Agent의 Oracle 스키마 DDL.
- 2026-12-20 "일반 SQL Server 모델의 nchar 길이", "SQL Server 형식 목록에 없는 형식"(결함 556, `chromite/defect-556-mssql-types-view-comment`): 일반 모델이
  `NCHAR`를 문자열로 봄, CLR 형식 DDL이 `EXTERNAL NAME`, 목록에 없는 사용자 형식을 그 형식만 읽고 번호 이름의 형식을 만들지 않음. "남긴 것"에 뷰
  이름 주석이 저장되는 정의, model.jdbc의 `NCHAR`, `sql_variant` 길이, 일반 모델 매개변수 길이. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  일반 공급자 SQL Server·Sybase의 nchar 열 값 편집과 테이블 DDL·Generate SQL, 전용 드라이버의 열·매개변수 읽기, 형식 DDL, 확장 속성 값 형식 목록.
- 2026-12-20 "Oracle 시퀀스 DDL의 KEEP·SCALE·SESSION"(결함 557, `chromite/defect-557-oracle-sequence-18c-clauses`): 시퀀스 DDL에 `KEEP`·`SCALE`(`EXTEND`)·
  `SESSION`(서버에 열이 있을 때만), Properties에서 보고 바꿈(ALTER는 바뀐 절만). "남긴 것"에 `SHARD`와 Schema Compare. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle 시퀀스의 DDL 탭·Generate SQL·스키마 DDL·Properties·Agent의 DDL 도구, Schema Compare의 새 Oracle 시퀀스, 옛 Oracle 서버의
  시퀀스 목록.
- 2026-12-20 "일반 SQL Server 모델의 루틴 종류와 매개변수"(결함 558, `chromite/defect-558-generic-mssql-param-lengths`): 일반 모델이 루틴을 카탈로그의
  종류로 읽고, 매개변수 길이를 글자 수로, 사용자 정의 형식을 `스키마.형식`으로 둠. SQL 생성 ▸ CALL이 일반 모델의 스칼라 함수를 `SELECT f(…)`로 씀.
  "남긴 것"에서 매개변수 길이와 루틴 종류를 지우고, Execute Procedure의 세 부분 이름, 함수 삭제, 반환 값 종류, 전용 드라이버 CALL 주석을 더함.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 SQL Server의 루틴 목록·속성·매개변수 탭·탐색기·SQL 생성 ▸ CALL·Execute
  Procedure…·자동완성의 매개변수 형식·루틴 DDL과 스키마 DDL의 루틴, 두 SQL Server 모델의 SQL 생성 ▸ CALL.
- 2026-12-20 "일반 SQL Server 모델의 루틴 삭제"(결함 562, `chromite/defect-562-generic-mssql-routine-drop-exec`): 일반 모델의 Delete와 Script as ▸
  DROP To가 함수를 `DROP FUNCTION`으로 씀(종류를 카탈로그에서 읽은 경우). "남긴 것"에서 함수 삭제를 지우고, Execute Procedure 항목에 ext.mssql로
  고칠 수 없는 까닭과 model.admin에 필요한 수정을 적음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 SQL Server·Sybase의 루틴
  Delete·Script as ▸ DROP To, 같은 관리자로 루틴을 지우는 Schema Compare 동기화 글, 일반 SQL Server 모델의 루틴 목록 읽기.
- 2026-12-20 "일반 SQL Server 모델의 Execute Procedure"(결함 566, `chromite/defect-566-generic-mssql-execute-procedure`): 일반 공급자의 SQL Server도
  SQL Server 스크립트(`EXEC`, OUTPUT 변수)로 부르고, 일반 모델의 스칼라 함수를 카탈로그의 결과 종류로 가림. "남긴 것"에서 Execute Procedure의 세 부분
  이름을 지우고, 예전 MS 드라이버 항목의 여러 결과를 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 SQL Server의 Execute
  Procedure…와 그 대화상자의 OUTPUT 알림, 전용 SQL Server 드라이버의 Execute Procedure…(글은 그대로임을 확인).
- 2026-12-20 "일반 공급자 SQL Server 항목의 여러 결과"(결함 568, `chromite/defect-568-mssql-legacy-multiple-results`): 예전 MS 드라이버 항목은 전용
  드라이버가 대체해 사용자가 닿지 않으므로 코드는 그대로 두고, "남긴 것"의 그 항목을 확인한 사실과 함께 이 절로 옮김. 회귀 테스트는 실행하지 않았다
  (코드 변경 없음).
- 2026-12-20 "일반 SQL Server 모델의 시퀀스"(결함 569, `chromite/defect-569-generic-mssql-sequence-names`): 일반 모델의 시퀀스를 시퀀스의 DB의 스키마
  이름으로 읽고, DDL 이름을 `스키마.이름`으로, 스크립트 개체로(전용 드라이버와 같은 `CREATE SEQUENCE` 글) 함. 지우기에 `USE` 쌍을 두고 세션의 DB를
  모르면 지우지 않음. 실제로 닿는 항목은 jTDS 항목이다. "남긴 것"에 시노님 목록의 같은 원인, 실행 문맥의 빈 기본 카탈로그와 트리거 지우기, 일반
  연결 쿼리 창의 `USE`·New Sequence·시퀀스 설명을 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 SQL Server(jTDS)의 시퀀스
  목록·Properties·DDL 탭·Generate SQL·Delete, Schema Compare의 시퀀스 비교와 동기화 글, 전용 드라이버 시퀀스의 Properties(설명)·DDL·스키마 DDL.
- 2026-12-20 "일반 SQL Server 모델의 다른 DB 개체"(결함 576, `chromite/defect-576-generic-mssql-synonyms-triggers`): 시노님 목록·테이블 설명·트리거
  목록·Sybase 소스 읽기가 개체의 DB의 카탈로그에서 이름을 찾음. 트리거·루틴·뷰·인덱스 지우기가 시퀀스처럼 개체의 DB에서 돌고(`USE` 쌍, 한 곳
  `SQLServerGenericDatabaseSwitch`), 세션의 DB를 모르면 지우지 않음. 스키마의 "Table triggers"가 그 스키마의 트리거만 읽음. "남긴 것"의 시노님
  목록과 트리거 지우기 항목을 이 절로 옮기고 시노님의 DDL·지우기, Schema Compare의 겹치는 `USE`, 뷰 Modify를 더함. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 일반 공급자 SQL Server(jTDS)·Sybase 연결의 시노님 목록, 테이블 Properties의 Description, 테이블·스키마의 트리거 목록, Sybase·
  SQL Server 2000의 뷰·루틴·트리거 소스, 트리거·프로시저·함수·뷰·인덱스·시퀀스의 Delete와 Script as ▸ DROP To, Schema Compare의 지우기 글.
- 2026-12-20 "일반 SQL Server 모델의 Modify와 카탈로그 없는 연결"(결함 582, `chromite/defect-582-generic-mssql-modify-in-db`): SQL Server 뷰·트리거의
  Modify가 개체의 DB에서 도는 `ALTER VIEW`·`ALTER TRIGGER`(`USE` 쌍, 세션의 DB를 모르면 오류). 카탈로그 없는 연결의 트리거·시노님 목록, 시노님 대상,
  Sybase 루틴 목록·소스가 세션의 DB를 읽음. "남긴 것"의 뷰 Modify 항목을 이 절로 옮기고 뷰 설명 저장·Sybase 트리거 Modify·기본 카탈로그 항목을
  더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 SQL Server(jTDS)·Sybase 연결의 뷰·트리거 Modify와 Script as ▸ ALTER To,
  트리거·시노님 목록과 시노님 대상, Sybase 루틴 목록과 소스, 전용 드라이버의 `changeCreateToAlterDDL`(같은 판단을 나눈 메서드).
- 2026-12-20 "남긴 것"에서 SQL Server 뷰의 이름 주석 항목을 뺌: 앞 주석을 정의에 두는 서버의 방언이 알리면 뷰 앞에 이름 줄을
  쓰지 않게 고침(작업 586, [swing-explorer-object-actions.md](swing-explorer-object-actions.md) "이름 줄을 쓰지 않는 서버")
- 2026-12-20 "일반 SQL Server 모델의 설명"(결함 588, `chromite/defect-588-generic-mssql-descriptions`): 일반 SQL Server 모델이 트리거·시노님·시퀀스·
  루틴·매개변수·인덱스·기본 키·고유 키·외래 키·기본값 제약 조건의 설명(`MS_Description`)을 개체의 DB에서 읽어 Properties에 보이고, 주석을 쓰는
  DDL에 트리거·루틴·매개변수·시퀀스·테이블·기본값 제약 조건·키·외래 키·인덱스의 설명을 개체의 DB의 `sp_addextendedproperty`로 씀. 테이블 DDL
  원본이 사용자가 이름을 붙인 기본값을 `CONSTRAINT [이름] DEFAULT …`로 씀(결함 589와 맞춤). 테이블 설명을 nvarchar로 읽음.
  `SQLServerGenericTriggerManager`의 클래스 Javadoc 이름을 고침. "남긴 것"의 뷰 설명 저장 항목을 닿지 않는 길로 고치고, 시퀀스 설명 항목을
  빼고, 뷰·열 설명 항목을 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 SQL Server(jTDS) 연결의 트리거·시노님·
  시퀀스·루틴 목록과 루틴 매개변수(탐색기, Execute Procedure, SQL 생성 ▸ CALL), 인덱스·키·외래 키의 Properties, 테이블 Properties의
  Description, 트리거·루틴·시퀀스·테이블의 DDL 탭과 Generate SQL ▸ DDL, 스키마 DDL, 외래 키의 만들기·지우기 글(관리자가 바뀜), Schema
  Compare의 정의 비교와 스크립트, 전용 드라이버의 설명 문장(`getLevelCommentStatement`, 같은 글을 쓰는 메서드).
- 2026-12-20 "일반 SQL Server 모델의 클러스터형 인덱스"(결함 612, `chromite/defect-612-mssql-generic-index-clustered`): 일반 SQL Server 모델의
  테이블 DDL이 클러스터형 인덱스를 `CREATE [UNIQUE] CLUSTERED INDEX`로, 비클러스터형 기본 키를 `PRIMARY KEY NONCLUSTERED`로 쓰고 클러스터형
  인덱스를 다른 인덱스보다 먼저 씀. Sybase 항목은 그대로. "남긴 것"에 고유 제약 조건·필터, 다시 연결한 뒤 키 목록 읽기 실패를 더함. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 SQL Server(jTDS) 연결의 테이블 DDL 탭, Generate SQL ▸ DDL, 인덱스·기본 키를 쓰는 글(테이블
  디자이너의 저장, Schema Compare가 읽는 테이블 정의와 그 스크립트), 기본 키의 만들기·지우기(관리자가 바뀜)
- 2026-12-20 "일반 SQL Server 모델의 동시 메타데이터 읽기"(결함 615, `chromite/defect-615-mssql-generic-keys-after-reconnect`): 일반 SQL Server 모델의
  세션이 드라이버의 메타데이터 호출과 `getCatalog`·`setCatalog`를 연결마다 하나씩 부름. Microsoft 드라이버가 DB를 바꾸고 되돌리는 사이에 다른 작업의
  호출이 끼어, 다시 연결한 뒤 테이블·키를 읽지 못했다(15250, 586). 결함 612 절의 다시 연결 확인을 채우고 "남긴 것"의 그 항목을 스키마 목록 경합과
  문장 읽기의 한계로 바꿈. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 SQL Server·Sybase 연결의 모든 메타데이터 읽기(탐색기,
  Object Details, DDL, 검색, Generate SQL, Schema Compare가 읽는 정의), 쿼리 창의 기본 DB 읽기와 고르기
- 2026-12-20 "일반 모델 카탈로그의 스키마 목록 동시 읽기"(결함 617, `chromite/defect-617-generic-schema-cache-race`): 일반 모델의 카탈로그가 스키마
  목록을 카탈로그 잠금 안에서 한 번만 읽고, 새로 고침도 같은 잠금 안에서 목록을 비움. 다시 연결한 뒤 열린 문서들이 함께 읽으면 마지막 목록이 캐시에
  남아 탐색기 노드가 캐시에 없는 스키마 객체를 가리켰다. "남긴 것"의 그 항목을 지우고 프로시저 매개변수 목록과 쿼리 관리자 경고를 더함. 회귀
  테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 연결(SQL Server·Sybase·PostgreSQL (Old)·ClickHouse·DuckDB 들 카탈로그를 쓰는 모든
  일반 모델)의 탐색기 펼치기와 새로 고침, Object Details·테이블 디자이너·ER 다이어그램의 다시 연결 뒤 다시 찾기, 이름으로 개체 찾기
- 2026-12-20 "일반 SQL Server 모델의 테이블 통계"(결함 620, `chromite/defect-620-generic-mssql-table-stats`): 두 SQL Server 모델이 같은 통계 문장을
  테이블의 DB·스키마 이름·테이블 이름으로 쓰고(카탈로그가 없으면 세션의 DB), 그 문장이 테이블마다 한 행(힙·클러스터형 인덱스의 모든 파티션 행,
  모든 페이지)을 돌려주며, 매개변수를 넣다 실패하면 문장을 닫음. 일반 공급자 연결의 Table size·Row Count가 ClassCastException(카탈로그 없는 연결은
  NullPointerException)으로 비고 문장이 열린 채 남던 것, 두 모델에서 파티션된 테이블·필터 인덱스가 있는 테이블의 값이 한 파티션·인덱스의 값이던
  것. "남긴 것"에 Sybase 한 테이블 문장, Pages, 내부 테이블, 카탈로그 없는 스키마 통계를 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  두 SQL Server 모델의 테이블 Properties의 통계(Row Count, Table size, Total bytes, Used bytes), 전용 드라이버 Object Details의 테이블 목록에 보이는
  통계 열, 스키마 단위 통계(`collectObjectStatistics`, Swing에서 부르는 곳은 없음), 일반 공급자 Sybase 항목의 통계
- 2026-12-20 "일반 모델의 루틴 매개변수 동시 읽기"(결함 619, `chromite/defect-619-generic-procedure-params-race`): 일반 모델의 루틴이 매개변수를
  컨테이너 잠금 안에서 한 번만 읽고, 한 읽기가 같은 이름의 루틴 모두를 읽은 것으로 표시함. 여러 작업이 처음 함께 읽으면 매개변수가 겹쳤고
  (함수 매개변수 4개가 32개), 채우는 중인 목록을 읽은 탭은 읽기 오류였다. "남긴 것"의 그 항목을 지우고 같은 이름 함수의 목록과 다른 드라이버의
  매개변수 읽기를 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 모델을 쓰는 모든 연결(일반 공급자 항목, H2, HSQLDB, Firebird,
  HANA, Mimer, Altibase 계열, CUBRID 들)의 루틴 매개변수(탐색기의 매개변수 노드, Object Details의 매개변수 탭, Execute Procedure, SQL 생성 ▸ CALL,
  루틴 서명, SQL 완성의 루틴 인수), 같은 스키마의 루틴 목록 읽기와 새로 고침(같은 잠금)
- 2026-12-21 "일반 공급자 SQL Server 연결이 다시 열면 전용 드라이버가 되는 것"(결함 622, `chromite/defect-622-generic-connection-driver-switch`): 결함 620의
  관찰을 확인한 절. 예전 MS 드라이버 항목을 전용 드라이버가 대체하는 의도된 동작이고 연결 설정은 넘어감. 코드는 바꾸지 않았다. 회귀 테스트는
  실행하지 않았다
- 2026-12-21 "일반 공급자 Sybase 항목의 한 테이블 통계와 SQL Server의 Pages"(결함 623, `chromite/defect-623-sybase-table-stats-name`): Sybase 통계
  문장이 테이블을 `o.name`으로 찾고 그것으로 정렬함(작은따옴표의 `'name'`은 ASE에서 글자라 한 테이블을 읽으면 행이 없었다). SQL Server 통계 문장이 모든 페이지
  수를 `pages`로 돌려주고 일반 SQL Server 모델의 Pages가 SQL Server에서도 그 값을 씀. "남긴 것"에서 그 두 항목을 지우고 Pages getter의 한계를 더함.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 공급자 Sybase 항목의 테이블 통계(Properties의 Table size·Row Count·Pages), 두 SQL
  Server 모델의 테이블 통계(같은 문장에 열 하나가 더해짐), 일반 SQL Server 모델의 Pages
- 2026-12-21 "Altibase 계열과 CUBRID의 루틴 매개변수 동시 읽기"(결함 625, `chromite/defect-625-altibase-cubrid-param-locking`): Altibase 계열 루틴이
  자기 매개변수 목록 대신 일반 모델의 목록과 잠금(결함 619)을 쓰고, CUBRID 루틴이 트리용 목록을 컨테이너 잠금 안에서 한 번만 읽음. 여러 작업이 처음
  함께 읽으면 패키지 루틴·CUBRID는 3행이 최대 24행으로 겹쳤고, 독립 루틴은 채우는 중인 목록이 보였다(시험 코드, 서버 없음). "남긴 것"의 그 항목을
  지우고 CUBRID `getParameters`의 빈 목록과 Altibase 패키지의 같은 이름 서브프로그램을 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  Altibase·ShardSphere·CUBRID 연결의 루틴 매개변수(탐색기의 매개변수 노드, 매개변수 탭, Execute Procedure, SQL 생성 ▸ CALL, 루틴 서명, SQL 완성의
  루틴 인수), 같은 스키마의 루틴 목록 읽기와 새로 고침(같은 잠금)
- 2026-12-21 "일반 모델의 겹쳐 쓴 함수"(결함 624, `chromite/defect-624-generic-overloaded-functions`): 일반 모델의 함수 목록이 드라이버가 준
  특정 이름이 이미 있을 때만 건너뛰고, 매개변수 행을 특정 이름으로 루틴에 나누며, 한 읽기가 자기와 행을 받은 루틴만 표시함. 일반 PostgreSQL
  항목에서 겹쳐 쓴 함수가 하나만 보이고 그 하나가 모든 함수의 매개변수를 가졌다. 결함 619 절의 나누는 방식 문장을 고치고, "남긴 것"의 그
  항목을 지우고 겹쳐 쓴 루틴의 노드 이름, 겹쳐 쓴 함수 지우기, Mimer 주석을 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반
  모델을 쓰는 연결(일반 공급자 항목, H2, HSQLDB, Firebird, HANA, Mimer, Snowflake, Vertica, Altibase 계열 들)의 루틴 목록(탐색기, 이름으로 찾기,
  Schema Compare의 루틴), 루틴 매개변수(매개변수 노드·탭, Execute Procedure, SQL 생성 ▸ CALL, 루틴 서명, SQL 완성), 루틴 DDL 탭
- 2026-12-21 "CUBRID 루틴의 공통 매개변수 목록"(결함 627, `chromite/defect-627-cubrid-get-parameters`): CUBRID 루틴의 한 번의 읽기가 트리의
  목록과 루틴 공통 목록(`getParameters`)을 함께 채우고, 트리의 행이 형식을 돌려줌. 공통 목록이 늘 비어 개체 정보, Execute Procedure, SQL 생성
  ▸ CALL, 완성에 매개변수가 없었고, 트리의 행에 형식을 물으면 `ClassCastException`이었다(시험 코드, 서버 없음). "남긴 것"의 그 항목을 매개변수
  질의의 소유자·순서 항목으로 바꿈. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: CUBRID 연결의 루틴 매개변수(탐색기의 매개변수 노드와
  그 옆 형식, 개체 정보, Execute Procedure, SQL 생성 ▸ CALL, SQL 완성, 호출 문장의 OUT 매개변수, Schema Compare)
- 2026-12-21 "Altibase 패키지의 같은 이름 서브프로그램과 닫지 않은 문장"(결함 626, `chromite/defect-626-altibase-packaged-params`): Altibase 계열
  패키지의 서브프로그램이 `SUB_ID`를 가져 겹쳐 쓴 것마다 자기 매개변수만 읽고, 둘째부터 유일한 이름에 번호가 붙음. 매개변수 질의, 카탈로그 원본
  읽기, `SET_TRANSFORM_PARAM` 호출의 문장을 모든 길에서 닫음. "남긴 것"의 그 항목을 지움. 시험 코드로 확인(서버 없음). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: Altibase 계열 연결의 패키지 서브프로그램 목록과 매개변수(탐색기의 매개변수 노드, 매개변수 탭, Execute Procedure,
  SQL 생성 ▸ CALL, 루틴 서명, SQL 완성의 루틴 인수), 서브프로그램 노드를 경로로 다시 찾는 곳(다시 연결한 뒤의 문서), 뷰·루틴·타입세트·패키지·
  트리거의 DDL 보기(카탈로그 대체 글), 테이블 DDL의 주석
- 2026-12-21 "Altibase 계열의 표준 오류 스택 추적"(결함 630, `chromite/defect-630-altibase-stack-traces`): ext.altibase가 문장을 닫지 못한 오류를
  `printStackTrace` 대신 앱 로그에 경고로 남기고, `GET_DEPENDENT_DDL` 호출을 닫지 못해도 `SQLTERMINATOR`를 되돌림. 시험 코드로 확인(서버 없음).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Altibase 계열 연결의 DBMS_METADATA DDL 보기(테이블·인덱스·뷰·시노님·트리거 등),
  테이블 DDL의 주석, 실행 계획
- 2026-12-21 "CUBRID 카탈로그 질의의 소유자와 순서"(결함 629, `chromite/defect-629-cubrid-param-query-owner`): CUBRID 루틴의 매개변수 질의가
  인수 차례로 정렬하고 11.4부터 소유자로도 고름. 테이블 목록의 분할 클래스 제외와 테이블 트리거 질의가 11.2부터 소유자도 비교함. 행이 인수 차례와
  다르게 오면 위치가 틀렸고, 11.4에서 다른 스키마의 같은 이름 루틴의 매개변수가 섞였다(시험 코드, 서버 없음). "남긴 것"의 그 항목을 지우고
  CUBRID 개체 찾기의 스키마와 스키마 전체 열 읽기를 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: CUBRID 연결의 루틴 매개변수(위
  결함 627의 기능들), 테이블 목록(탐색기의 테이블·뷰, 이름으로 찾기), 테이블의 트리거 목록
- 2026-12-21 "Altibase 계열 예상 계획의 오류와 계획 모드"(결함 631, `chromite/defect-631-altibase-explain-plan-errors`): 예상 계획이 실패를
  서버의 메시지와 코드를 단 오류로 보이고(전: 내부 오류), 계획 모드를 켜기 전 값으로 되돌리며(전: 세션에 남음), 쓰지 않는 문장 준비를 지움.
  시험 코드로 확인(서버 없음). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Altibase 계열 연결의 예상 계획(쿼리 창의 Ctrl+L, 에이전트의
  계획 도구)과 그 뒤 같은 세션의 문장, 실제 계획 토글(같은 모드 메서드)
- 2026-12-21 "Altibase 계열의 빈 계획 글과 들여쓰기"(결함 632, `chromite/defect-632-altibase-empty-plan`): 계획 줄이 없는 계획 글(빈 글,
  `null`, 구분선만 있는 글)과 들여쓰기로 나무를 만들 수 없는 글이 NPE나 `IllegalArgumentException` 대신 이유를 적은 오류가 되고, `(`로 끝나는 계획
  줄이 노드가 됨. ext.altibase의 메시지만 남기던 로그 네 곳이 예외와 함께 남김. 시험 코드로 확인(서버 없음). 회귀 테스트는 실행하지 않았다. 영향받을
  수 있는 기능: Altibase 계열 연결의 예상 계획(Ctrl+L, 에이전트의 계획 도구)과 실제 계획 토글, DBMS 출력(Server Output) 켜기, 시노님의 대상 개체,
  SQL 키워드 목록
- 2026-12-21 "일반 PostgreSQL 모델의 루틴 지우기"(결함 628, `chromite/defect-628-generic-overloaded-drop`): 일반 PostgreSQL 메타 모델이 겹쳐 쓴
  루틴 이름을 말하고 DROP의 인수를 OID로 서버에서 읽으며, 모델 목록에서 빠진 루틴은 자기 특정 이름의 매개변수만 읽고, 일반 루틴 관리자는 서명을
  읽지 못하면 인수 없는 이름 대신 오류를 냄. 루틴 하나를 지우는 글에 인수가 없어 겹친 이름은 서버가 거절했고, 다른 연결이 루틴을 바꾼 뒤에는
  고르지 않은 루틴이 지워졌다. "남긴 것"의 그 항목을 지우고 다른 메타 모델의 겹쳐 쓴 이름과 Schema Compare의 짝짓기를 더함. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 일반 PostgreSQL·EDB·Redshift 항목의 루틴 지우기(탐색기 Delete, Script as ▸ DROP To, Schema Compare의
  지우기 글), Snowflake·Vertica의 루틴 지우기(서명을 읽지 못하면 오류), 일반 모델 루틴의 매개변수 읽기(목록에서 빠진 루틴)
- 2026-12-21 "Altibase 계열 계획 나무의 형제 노드"(결함 633, `chromite/defect-633-altibase-plan-tree`): 계획 나무가 연산 줄마다 노드를 만들고
  추적 설정의 자세한 줄(조건, 열 목록)을 그 노드에 붙임(전: 같은 깊이의 형제 연산이 한 노드, 조건 줄이 자식 노드). 빈 줄에서 새 나무를 시작하고,
  CRLF 글을 나누고, 계획 뒤의 알림 줄을 노드로 만들지 않음. INSERT 노드가 MODIFY 종류가 되고, `plan`이 없는 저장 계획 노드가 NPE 대신 빈 글이 됨.
  시험 코드로 확인(서버 없음). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Altibase 계열 연결의 예상 계획(Ctrl+L, 에이전트의 계획 도구),
  실제 계획 토글, 그래픽 계획의 연산자 아이콘(노드 종류), 계획 저장·불러오기
- 2026-12-21 "Altibase 계열 계획 노드의 종류"(결함 635, `chromite/defect-635-altibase-plan-node-kinds`): 계획 노드의 종류를 연산 이름 전체로
  정함(전: 이름에 든 낱말을 차례로 보아 VIEW-SCAN·PARALLEL-SCAN-COORDINATOR가 인덱스 읽기, 인덱스 전체 읽기가 테이블 전체 읽기). SCAN은 옵션의
  `INDEX:` 항목으로 나눔. 개발자용 예시와 시험 플러그인 예시의 빠진 줄바꿈을 더함. 시험 코드로 확인(서버 없음). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Altibase 계열 연결의 계획 표 행 바탕색(예상 계획 Ctrl+L, 실제 계획 토글), 저장한 계획 파일의 `kind`
- 2026-12-21 "일반 모델 루틴의 Schema Compare 짝짓기"(결함 634, `chromite/defect-634-compare-generic-overloads`): Schema Compare가 겹쳐 쓴 이름을
  말하는 일반 메타 모델의 루틴을 이름과 입력 인수 형식으로 짝짓고(cmp.simple이 ext.generic을 요구), 일반 PostgreSQL 메타 모델이 스키마의 입력
  인수 형식을 질의 하나로 읽음. 같은 이름이 양쪽에 여럿이면 목록 순서로 짝지어 다른 오버로드와 비교했고, 동기화 글이 원본에도 있는 대상의
  오버로드를 지웠다. "남긴 것"의 그 항목을 지우고 모델 사이의 키, Snowflake·Vertica, 매개변수 이름의 CREATE OR REPLACE를 더함. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: Schema Compare의 루틴 짝짓기·항목 이름·동기화 글(일반 PostgreSQL·EDB·Redshift·Snowflake·Vertica 항목),
  일반 PostgreSQL 모델의 메타데이터 질의 수
- 2026-12-21 "Oracle·PostgreSQL 계획 노드의 종류"(결함 636, `chromite/defect-636-oracle-pg-plan-node-kinds`): Oracle은 OPERATION과 OPTIONS
  값 전체로, PostgreSQL은 노드 형식 이름 전체로 계획 노드의 종류를 정함(전: 이름에 든 낱말을 차례로 보아 TABLE ACCESS FULL·Seq Scan·Foreign Scan이
  테이블 전체 읽기가 아니었고 HASH JOIN·Hash Join이 HASH, Gather Merge가 MERGE). PostgreSQL 저장 계획의 병렬 노드가 "Parallel Parallel …"로
  읽히던 것을 고침. Oracle 23ai와 PostgreSQL 17에서 앱으로 확인. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle·PostgreSQL 계열
  연결의 계획 표 행 바탕색(예상 계획 Ctrl+L, 실제 계획 토글), 저장한 계획 파일의 `kind`, PostgreSQL 저장 계획 불러오기
- 2026-12-21 "일반 PostgreSQL 모델의 search_path"(결함 638, `chromite/defect-638-generic-pg-search-path`): 드라이버가 스키마를 받는 문장이라고
  정한 일반 연결(PostgreSQL (Old), HSQLDB, Vertica)에서 데이터베이스(카탈로그) 이름을 그 문장에 넣지 않음. 기본 카탈로그는 세션이 연결된 카탈로그,
  바꿀 수 있는 것은 그 카탈로그의 스키마, 다른 카탈로그는 오류로 거절, 이미 세션의 스키마면 문장 없음, 새 세션은 원본 스키마가 다를 때만 따라감
  (전: 스키마 비교 스크립트 창과 스키마에서 연 창이 `SET search_path = "postgres"`, 목록이 데이터베이스만 보여 줌). PostgreSQL 17에서 확인.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 PostgreSQL·HSQLDB·Vertica·H2 연결의 쿼리 창 데이터베이스 고르기 목록, "기본값으로 설정",
  개체에서 연 쿼리 창, 스키마 비교 스크립트 창, 새 쿼리 창과 다시 연결 뒤의 세션 스키마
- 2026-12-21 "SQL Server 계획 노드의 종류"(결함 640, `chromite/defect-640-mssql-plan-node-kinds`): PhysicalOp(문장은 StatementType) 값
  전체로, Hash Match·Merge Join·Sort·Columnstore Index Scan은 LogicalOp 값 전체로 계획 노드의 종류를 정함(전: 이름에 든 낱말로 정해 Index Seek·
  Clustered Index Seek가 인덱스 읽기가 아니었고 Hash Match의 Union·Flow Distinct가 AGGREGATE, Inserted Scan·Deleted Scan이 MODIFY, Table Merge·
  Clustered Index Merge가 DEFAULT, 문장이 모두 SELECT). Sybase는 계획기가 없음을 적음. SQL Server 2022에서 앱으로 확인. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: SQL Server 연결의 계획 표 행 바탕색(예상 계획 Ctrl+L, 실제 계획 토글)
- 2026-12-21 "PostgreSQL TEXT 계획의 노드 이름"(결함 639, `chromite/defect-639-pg-text-plan-node-names`): TEXT 형식 계획의 노드 줄 전체를
  PostgreSQL 17 explain.c의 형식대로 읽어 XML 계획과 같은 노드 형식과 속성으로 둠(전: 첫 낱말을 떼어 "Seq Scan"이 "Scan", "Nested Loop"이
  "Loop", "Hash Join"이 "Join"이 되어 종류와 행 바탕색이 거의 나오지 않았다). PostgreSQL 17에서 같은 질의의 XML·TEXT 계획을 앱에서 견주어 확인.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: XML 계획이 없는 PostgreSQL 계열 연결의 예상 계획 표(형식, 대상, 비용, 행 바탕색),
  그 계획의 저장 파일과 불러오기
- 2026-12-21 "일반 PostgreSQL 모델의 뷰 DDL"(결함 641, `chromite/defect-641-generic-pg-view-ddl`): 일반 PostgreSQL 연결의 뷰 DDL이
  `CREATE OR REPLACE VIEW`, 구체화된 뷰는 `CREATE MATERIALIZED VIEW … WITH [NO] DATA`. 일반 뷰 관리자가 구체화된 뷰를 `DROP/COMMENT ON
  MATERIALIZED VIEW`로 씀(전: 질의만, 스키마 비교 글이 다른 뷰를 지우고 SELECT를 실행). PostgreSQL 17에서 확인. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 일반 PostgreSQL(Redshift·EDB 포함) 연결의 뷰 DDL 탭, Generate SQL ▸ DDL, Script as CREATE, Modify, 스키마 비교,
  Agent가 읽는 뷰 DDL, 일반 공급자 연결의 구체화된 뷰 지우기와 설명
- 2026-12-21 "PostgreSQL TEXT 계획의 나무 다음 줄과 속성 이름"(결함 642, `chromite/defect-642-pg-text-plan-lines`): TEXT 형식 계획에서 뿌리
  다음 왼쪽 끝 줄(계획 전체의 줄, 규칙이 만든 다음 계획)을 노드로 읽지 않고, 속성 줄의 이름을 XML 이름("Index Cond"는 Index-Cond)으로 둠
  (전: EXPLAIN ANALYZE의 TEXT 계획이 "Execution Time" 한 줄이 되었고, JIT 줄이 마지막 노드의 속성이 되었으며, Condition 열에 Filter만 나왔다).
  PostgreSQL 17에서 같은 질의의 XML·TEXT 계획을 앱에서 견주어 확인. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: XML 계획이 없는
  PostgreSQL 계열 연결의 예상 계획 표(노드 나무, Condition 열)와 계획 그림, 그 계획의 저장 파일과 불러오기
- 2026-12-21 "PostgreSQL 계획이 없는 EXPLAIN 결과"(결함 644, `chromite/defect-644-pg-empty-text-plan`): 노드가 없는 EXPLAIN 결과(규칙이 없앤
  문장, NOTIFY로 바뀐 문장, 이미 있는 테이블의 CREATE TABLE AS IF NOT EXISTS, 빈 TEXT 결과)를 "The server returned no execution plan" 오류로 알리고
  서버가 대신 한 말(TEXT 줄, 알림)을 붙임. TEXT 나무는 explain.c가 계획 대신 쓰는 줄 다음에서 시작(전: 빈 TEXT 결과는 계획 보기와 계획 파일
  저장의 NPE, Query 없는 XML은 말 없는 빈 계획, "NOTIFY" 줄은 노드가 되어 뒤 계획을 가림). PostgreSQL 17에서 앱의 계획 흐름으로 확인. 회귀
  테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 연결의 예상 계획(계획 보기, 계획 그림, 계획 파일 저장), AI 도구의 실행 계획
- 2026-12-21 "일반 모델 구체화된 뷰의 Modify"(결함 643, `chromite/defect-643-generic-matview-modify`): 일반 PostgreSQL 연결에서 구체화된 뷰의
  Modify가 `DROP MATERIALIZED VIEW` 뒤에 DDL을 실행하고 설명을 다시 씀(메타 모델 훅 `isViewRecreatedOnChange`). 일반 PostgreSQL 모델의 구체화된 뷰
  DDL이 인덱스 문장을 지님. 전용 모델의 Modify도 설명을 다시 씀(전: 일반 모델은 "already exists"로 실패, 전용 모델은 설명을 말없이 잃음).
  PostgreSQL 17에서 확인. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반·전용 PostgreSQL 연결의 구체화된 뷰 Modify, 일반 PostgreSQL
  연결의 구체화된 뷰 DDL 탭, Generate SQL ▸ DDL, Agent가 읽는 DDL, 스키마 비교(구체화된 뷰의 인덱스 차이)
- 2026-12-21 "계획 파일 쓰기와 Agent 실행 계획의 null 노드"(결함 646, `chromite/defect-646-plan-model-null-nodes`): 계획 파일 쓰기와 Agent의 드라이버
  계획기 실행 계획이 노드 목록의 null을 건너뛰고(모델 `DBCPlanUtils`), 읽지 못하는 노드는 "The execution plan has a node that can't be read" 오류로 알림
  (전: null 자식·뿌리가 있는 계획의 저장은 "Unexpected error", 도구 결과는 NPE의 JVM 글). PostgreSQL 17과 SQL Server 2022 계획으로 확인. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 계획 파일 저장(PostgreSQL, Oracle, MySQL·MariaDB, Altibase, Exasol, OceanBase, Ocient 계획기), Agent·MCP의
  `explainQuery`·`comparePlans`(드라이버 계획기를 쓰는 DB)
- 2026-12-21 "계획 파일 쓰기와 Agent 실행 계획의 null 노드": 쿼리 창 계획 보기도 `DBCPlanUtils`를 써 "남긴 것"의 항목을 지움(결함 647, 문서만,
  코드는 ui.swing, [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "보이지 못하는 계획")
- 2026-12-21 "다른 번들의 글 자르기와 두 반쪽 문자": 화면과 AI 번들 밖에서 사용자·DB 글을 글자 수로 자르는 곳(서버에 알리는 앱 이름, 임시 파일 연결의
  이름, TXT 칸과 LOB 글, XLSX 시트 이름, 작업·진행 글, 세션·찾기·추적의 표시 값)이 두 반쪽 문자를 가르지 않음(결함 658,
  `chromite/defect-658-text-cuts-other-bundles`). 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "이진 LOB 내보내기의 글자 경계": 글 형식 내보내기가 LOB 인코딩 Binary로 쓰는 이진 LOB을 한 디코더로 읽어 1000바이트 조각에 걸친
  여러 바이트 글자가 U+FFFD가 되지 않음(결함 660, `chromite/defect-660-binary-lob-decode`). 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "다른 서버의 일반 모델 루틴 지우기"(결함 657, `chromite/defect-657-overloaded-drop-other-servers`): DROP 뒤의 글 전체를 일반 메타
  모델이 쓰고(`getProcedureDropTarget`), Db2 for i·Db2 for z/OS·HSQLDB·Teradata의 메타 모델이 겹쳐 쓴 이름을 말하며 루틴을 특정 이름(`DROP SPECIFIC
  FUNCTION`, z/OS·Teradata 프로시저는 이름)으로, Informix·GBase 8s는 `sysprocedures`의 인수 형식으로, Netezza는 카탈로그 서명의 인수로 지움. 루틴을
  가를 수 없으면 이름만 쓰지 않고 오류. 특정 이름이 루틴 이름인 겹쳐 쓰지 않은 루틴은 전처럼 이름으로 지움(서버가 만든 특정 이름이 다를 수
  있다). 전에는 어느 루틴을 골라도 이름뿐이라 겹친 이름은 서버가 거절하거나 고르지 않은 루틴을 지울 수 있었다. 서버와
  드라이버가 없어 시험 코드로 글만 확인. "남긴 것"의 결함 628 항목을 지우고 Db2 LUW (Old 8.x), Mimer 짝짓기, H2·DuckDB, 루틴 DDL·목록, z/OS 열
  번호를 더함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반 모델 연결의 루틴 지우기(탐색기 Delete, Script as ▸ DROP To, Schema
  Compare의 지우기 글. 값이 거짓인 메타 모델과 일반 PostgreSQL·Snowflake·Vertica는 글이 같다), 일곱 서버의 Schema Compare 루틴 짝짓기
- 2026-12-21 "다른 서버의 일반 모델 루틴 읽기"(결함 661, `chromite/defect-661-generic-routine-overload-reads`): Db2 for i·HSQLDB 루틴 DDL을 특정
  이름으로, Teradata는 `SHOW SPECIFIC FUNCTION`으로, Informix·GBase 8s는 `procid`로 읽음. GBase 8s 목록이 같은 이름의 루틴을 모두 두고 `procid`를
  지님. Db2 for z/OS와 `indexed`의 프로시저 열을 이름으로 읽음. "Db2 for LUW (Old 8.x)"에 메타 모델을 붙이고 Mimer가 겹쳐 쓴 이름을 말함. 전에는
  겹쳐 쓴 루틴이 같은 정의나 이어 붙인 정의를 보였다. 서버와 드라이버가 없어 시험 코드로 확인. "남긴 것"의 Db2 LUW (Old 8.x), Mimer 짝짓기, 루틴
  DDL·목록, z/OS 열 번호, Mimer 주석 항목을 지우고 GBase 8s 목록의 소유자, Netezza·Vertica DDL을 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "다른 서버의 일반 모델 루틴 읽기"(결함 664, `chromite/defect-664-netezza-vertica-routine-ddl`): Netezza 루틴 원본을 지우기와 같이
  고른 행의 서명으로, Vertica는 인수 형식이 같은 행에서, 일반 PostgreSQL의 OID 없는 루틴은 그 이름의 루틴이 하나일 때만 이름으로 읽음. 고르지
  못하면 오류. 전에는 겹쳐 쓴 루틴이 첫 루틴이나 이어 붙인 원본을 보였다. 서버와 드라이버가 없어 시험 코드로 확인. "남긴 것"의 Netezza·Vertica
  DDL 항목을 지우고 Netezza 루틴 종류와 Vertica `UDFCache` 항목을 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "TXT 내보내기의 LOB 글과 최대 열 길이"(결함 668, `chromite/defect-668-txt-lob-max-length`): 글 LOB이 최대 열 길이를 넘지 않음(넘침
  표시와 닫는 따옴표까지 최대 길이 안, 짧은 최대 길이는 다른 칸처럼 자름). 전에는 첫 2000자 조각 전체와 표시가 남았다. 늘 참인 `QUOTE_BLOBS`의
  분기와 쓰지 않게 된 값을 지움. "다른 번들의 글 자르기와 두 반쪽 문자"의 TXT LOB 글 설명을 고침. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "작업 중 찾은 죽은 코드와 틀린 주석"(작업 667, `chromite/cleanup-667-dead-code-found-in-passing`): 부르는 곳이 없던 Vertica
  `VerticaUDF`·`UDFCache`, `TokenCounter.truncateToTokenLimit`, `DBFUtils.createTemporaryDataSourceContainer`, `SQLUtils.getScriptDescription`,
  `JDBCUtils.limitQueryLength`와 그것들만 쓰던 상수·주석 속 호출을 지움. `MimerModuleRoutine` 주석을 지금 코드에 맞춤. 결함 658 항목의 "부르는
  곳이 없다"를 지웠다로 고치고 "남긴 것"의 Vertica `UDFCache` 항목을 지우고 Mimer 모듈 루틴의 Delete를 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "Netezza 루틴의 종류"(결함 665, `chromite/defect-665-netezza-routine-kind`): Netezza 지우기 글의 종류(PROCEDURE·FUNCTION)와 서명,
  루틴 원본을 `_V_PROCEDURE`·`_V_FUNCTION` 두 뷰에서 고른 행이 있는 뷰로 정함. 전에는 목록의 종류로 뷰와 DROP 낱말을 골라, 함수로 둔 프로시저의
  지우기가 "no longer exists"였고 같은 이름의 UDF가 있으면 그 UDF를 지우는 글이었다. 서버와 드라이버가 없어 시험 코드로 확인. "남긴 것"의
  Netezza 루틴 종류 항목을 지우고 다른 일반 메타 모델의 지우기 종류와 Netezza 집계 항목을 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "다른 서버의 일반 모델 루틴 읽기"(결함 666, `chromite/defect-666-gbase-routine-owner`): GBase 8s Oracle 모드(드라이버 기본값)에서 루틴
  지우기 글과 목록 밖 루틴 원본이 읽는 `sysprocedures` 행에 소유자 조건을 두지 않음. 그 모드에서 스키마는 데이터베이스라 목록의 어느 루틴을
  지워도 "no longer exists"였다. 다른 모드는 전처럼 소유자로 거름. 쓰이지 않던 `funcMap`을 지움. 서버와 드라이버가 없어 시험 코드로 확인. "남긴
  것"의 GBase 8s 목록 항목을 고치고 Oracle 모드 지우기 글의 소유자 항목을 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "TXT 내보내기의 LOB 칸"(결함 669, `chromite/defect-669-txt-lob-cells`): 최대 열 길이 0에서 실제로 더 긴 칸이 열 너비를 0으로
  만들지 않음, LOB 글을 다른 글 칸처럼 한 줄로 바꿈(짧은 최대 길이에서도 `\"`를 가르지 않음), 값이 없는 LOB이 "Show NULLs" 설정과 최대 열
  길이를 다른 null 칸처럼 따름. "TXT 내보내기의 LOB 글과 최대 열 길이"의 자르기 설명을 고침. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "Mimer 모듈 안의 루틴 지우기"(결함 670, `chromite/defect-670-mimer-module-routine-delete`): 모듈 안의 루틴에 만들기·편집을 하지
  않는 관리자 `MimerModuleRoutineManager`를 등록해 상위 클래스의 `GenericProcedureManager`가 주던 Delete를 없앰. 모듈 지우기와 따로 만든 루틴은
  그대로. `MimerModule`·`MimerProcedure` 클래스 주석의 지운 SWT 소스 탭 설명을 Swing 동작으로 고침. "남긴 것"의 Mimer 모듈 루틴 항목을 지움.
  회귀 테스트는 실행하지 않았다.
- 2026-12-21 "일반 모델 루틴 지우기의 종류"(결함 671, `chromite/defect-671-generic-drop-routine-kind`): 일반 지우기 글의 종류 낱말을 한 곳
  (`GenericMetaModel.getProcedureDropKind`)에서 정하고, 목록이 종류를 모르는 루틴(UNKNOWN)은 오류로 멈춤. 전에는 `DROP UNKNOWN …`(Teradata 원본은
  `SHOW UNKNOWN …`)이었다. 결과를 내는 프로시저의 종류는 일반 층에서 바꾸지 않음(까닭은 본문). 서버와 드라이버가 없어 시험 코드로 확인. "남긴 것"의
  다른 일반 메타 모델 지우기 종류 항목을 Informix 항목으로 바꾸고 Netezza 집계 항목을 따로 둠. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "GBase 8s 루틴 목록의 닫지 않은 문장"(결함 672, `chromite/defect-672-gbase-load-procedures-close`): GBase 8s 루틴 목록이
  `sysprocedures`를 읽은 문장과 결과 집합을 try-with-resources로 닫음. 전에는 끝까지 읽어도, 취소하거나 실패해도 닫지 않았다. 서버와 드라이버가
  없어 시험 코드로 확인. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "TXT 내보내기의 이진 LOB 열 너비와 LOB 글의 역슬래시"(결함 673, `chromite/defect-673-txt-binary-lob-width`): 이진 LOB 칸의
  길이를 바이트 수가 아니라 LOB 인코딩으로 쓴 글의 길이로 잼(사이트의 `writeBinaryText`), 그래서 한 묶음의 행이 모두 최종 너비로 쓰임. 쓰는
  중에 너비를 늘리던 분기를 지움. LOB 글의 역슬래시를 `\\`로 쓰고 자르기가 이스케이프를 가르지 않음. 결함 668·669 절의 이스케이프 설명을
  고침. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "Informix 루틴의 종류"(결함 675, `chromite/defect-675-informix-routine-kind`): Informix 루틴 지우기의 DROP 낱말을 목록의 종류 대신
  루틴의 `sysprocedures` 행의 `isproc`(`t` PROCEDURE, `f` FUNCTION)으로 정함. 인수 목록과 같은 질의·같은 행에서 읽고, 다른 값은 오류로 멈춤.
  GBase 8s는 이미 맞음. "일반 모델 루틴 지우기의 종류"의 Informix `CREATE PROCEDURE … RETURNING` 설명을 고침(서버가 함수로 등록). "남긴 것"의
  Informix 지우기 종류 항목을 목록 종류 항목으로 바꾸고 GBase 8s `isproc` `u` 항목을 더함. 서버와 드라이버가 없어 시험 코드로 확인. 회귀 테스트는
  실행하지 않았다.
- 2026-12-21 "Mimer 모듈 만들기"(결함 674, `chromite/defect-674-mimer-module-create`): 모듈과 문장의 글을 필수 속성으로 선언해 이름을
  넣지 못해 늘 실패하던 New Module…·New Statement…를 없앰. 두 관리자가 빈 글의 CREATE·다시 만들기를 거절. 테이블 제약 조건의 문장은 맞는 Mimer
  SQL로 보고 그대로 둠. 지운 SWT UI를 적은 Mimer 주석을 고침. "남긴 것"에 이름만 길에 드는 다른 Mimer 종류를 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "JDBC 캐시의 닫지 않은 문장"(결함 676, `chromite/defect-676-jdbc-cache-statement-close`): `JDBCObjectWithParentCache`가 목록 문장을
  try-with-resources로 열어 가져오기 크기 설정이 실패해도 닫음, `JDBCObjectSimpleCache`가 매개변수 넣기가 실패하면 준비한 문장을 닫고 같은
  예외를 던짐. 질의와 예외 처리는 그대로. "남긴 것"에 드라이버 번들의 같은 모양을 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "일반 모델 루틴 지우기의 종류"(결함 677, `chromite/defect-677-generic-routine-kind-comment`): 카탈로그로 루틴 종류를 정하는
  모델을 고쳐 씀. Informix를 "일반 목록 + 기본 지우기"에서 빼 "일반 목록 + 자기 지우기"로 두고, 카탈로그에서 읽는 두 길(자기 목록, 지우기)과
  GBase 8s를 적음. `GenericMetaModel.loadProcedures`의 주석과 `getProcedureDropKind` 설명도 같은 뜻으로 고침(동작은 같다). 회귀 테스트는
  실행하지 않았다.
- 2026-12-21 "Mimer의 이름만 받는 New …"(결함 678, `chromite/defect-678-mimer-new-objects`): 이름을 넣지 못하거나 이름만으로 맞는 문장이
  되지 않는 Mimer 종류 14개(스키마, 도메인, 정렬, 라이브러리, 섀도, 사용자 정의 형식, 메서드 명세, 그룹 소속, 권한 6종)의 관리자가 만들기를
  거절해 New 항목 26곳을 없앰. 이름만으로 맞는 문장을 만드는 15곳은 설명서와 맞춰 보고 둠. "남긴 것"의 Mimer 항목을 남은 일로 바꿈. 회귀
  테스트는 실행하지 않았다.
- 2026-12-21 "남긴 것"의 다른 드라이버 종류 항목을 결함 679(`chromite/defect-679-name-only-new-unnamed-kinds`, ui.swing)의 결과로 고침:
  이름을 받지 못하는 종류는 이름만 길이 New를 내지 않는다([swing-create-objects.md](swing-create-objects.md) "이름을 받지 못하는 종류").
- 2026-12-21 "남긴 것"의 Mimer 이름 대소문자 항목을 지움: 데이터뱅크 파일과 OS 사용자 인가의 이름은 입력한 그대로 둔다(결함 680,
  `chromite/defect-680-new-name-case`, [swing-create-objects.md](swing-create-objects.md) "식별자가 아닌 이름"). 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "남긴 것"의 다른 드라이버 종류 항목: DB2 스키마·시퀀스, Dameng·HANA 스키마, CUBRID 사용자의 이름만 New를 되살림(작업 681,
  `chromite/task-681-restore-name-only-new`, [swing-create-objects.md](swing-create-objects.md) "되살린 이름만 New"). 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "CUBRID 사용자 그룹 읽기 실패"(결함 684, `chromite/defect-684-cubrid-user-groups-error`): `CubridPrivilage` 생성자가 그룹 질의의
  `SQLException`을 `DBDatabaseException`으로 던짐(만들기만 하고 던지지 않아 그룹이 없는 사용자로 보였음). `CubridUserManager.createDatabaseObject`가
  `DBException`을 선언. 같은 모양은 저장소에 이곳뿐. "남긴 것"에 `CubridMetaModel.loadSchemas`의 삼킨 오류와 음수 오류 코드를 더함. 회귀 테스트는
  실행하지 않았다.
- 2026-12-22 "SQL Server 뷰의 확장 속성"(결함 685, `chromite/defect-685-mssql-view-extended-property`): 확장 속성 문장의 수준 1 종류를 개체가
  알림(뷰와 뷰 열은 `View`). 전에는 늘 `Table`이라 뷰와 뷰 열의 확장 속성 추가·변경·삭제가 15135 오류였다. 시험 서버에서 전후 문장을 실행해
  확인. "남긴 것"에 테이블 형식의 확장 속성을 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "오류 메시지의 음수 오류 코드"(결함 687, `chromite/defect-687-negative-error-code`): `DBDatabaseException`이 음수 오류
  코드도 메시지에 넣음(0과 -1만 코드 없음). "남긴 것"의 같은 항목을 ui.swing 오류 문구에 남은 같은 조건으로 바꿈. 회귀 테스트는 실행하지
  않았다.
- 2026-12-22 "CUBRID 스키마 목록 읽기 실패"(결함 686, `chromite/defect-686-cubrid-schemas-error`): `CubridMetaModel.loadSchemas`가 사용자 목록 읽기의
  `SQLException`을 `DBDatabaseException`으로 던지고 `isSchemasOptional`이 `false`라 연결이 서버의 오류로 실패함(기록만 남기고 빈 목록이나 일부 목록을
  돌려주었고, 실행 실패도 초기화가 기록만 했음). "남긴 것"의 그 항목을 ext.cubrid에 남은 같은 모양 여섯 곳으로 바꿈. 회귀 테스트는 실행하지 않았다.
- 2026-12-22 "감싸지 않은 SQLException의 오류 코드"(결함 688, `chromite/defect-688-error-text-negative-code`): 오류 코드 규칙을
  `SQLState.isVendorCode`로 옮기고 오류 문구의 `메시지 코드`와 쿼리 관리자 결과 칸이 같이 씀. "남긴 것"의 오류 문구 항목을 쿼리 메시지 머리말
  항목으로 바꿈. 회귀 테스트는 실행하지 않았다.
- 2026-12-22 "CUBRID 연결 정보 읽기 실패"(결함 690, `chromite/defect-690-cubrid-connect-info`): CUBRID 연결이 서버 버전, 샤드 여부, 문자 집합,
  콜레이션, 현재 사용자의 그룹을 읽지 못하면 서버의 오류로 실패함(경고나 디버그 기록만 남기고 짐작한 값과 빈 목록으로 열었음). 버전과 샤드 여부는
  `CubridSQLDialect.readServerSettings`가 상위 초기화 앞에서 읽음(`initDriverSettings`의 오류는 `JDBCDataSource.initialize`가 기록만 함). "남긴 것"의
  그 두 항목을 지우고 model.jdbc의 버전·방언 초기화 항목을 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-22 "CUBRID 읽기 실패의 나머지 넷"(결함 689, `chromite/defect-689-cubrid-read-failures`): 뷰 DDL(`CubridMetaModel.getViewDDL`), OID 값
  (`CubridValueHandlerProvider`), 실행 계획(`CubridStatementProxy.getQueryplan`), 분할 열(`CubridPartition.isNumericColumn`)의 읽기 실패를 자리 글·NULL·
  빈 계획·글 값 대신 오류로 올림. 정말 NULL인 OID 값은 읽지 않고 NULL. "남긴 것"의 그 네 항목을 빼고 계획 문장을 닫지 않는 것을 더함. 회귀 테스트는
  실행하지 않았다.
- 2026-12-22 "CUBRID 실행 계획의 닫지 않은 문장"(결함 691, `chromite/defect-691-cubrid-plan-statement`): `CubridPlanAnalyser`가 계획마다 만든
  드라이버 문장을 읽은 뒤 성공해도 실패해도 닫음(닫지 않아 사용자의 연결에 쌓였음). 계획 글과 오류는 같음. "남긴 것"의 그 항목을 지움. 회귀 테스트는
  실행하지 않았다.
- 2026-12-26 "따옴표가 든 이름 벗기기"(결함 732, `chromite/task-732-quoted-names-in-copy`): 방언의 `getUnquotedIdentifier`가 두 번 쓴 닫는 따옴표를 언제나
  하나로 되돌림(전에는 SQL Server와 매개변수로 고른 네 곳만). 따옴표가 든 이름의 새 테이블로 복사가 테이블을 만든 뒤 멈추던 것. 회귀 테스트는 실행하지 않았다.
- 2026-12-26 "따옴표가 든 이름 싸기와 나누기"(작업 744, `chromite/task-744-quoted-names`): 이름을 쌀 때 싸는 따옴표만 두 번 쓰고, 정적 `getUnQuotedIdentifier`와
  `splitFullIdentifier`가 두 번 쓴 닫는 따옴표를 되돌림. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이름에 따옴표가 든 객체의 모든 SQL 만들기, 자동 완성, 형식 이름 찾기.
- 2026-12-27 "Exasol의 글 없는 오류"(작업 781, `chromite/task-781-exasol-error-type`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Exasol
  연결의 오류 표시와 연결 끊김 판정.
- 2026-12-27 "ClickHouse의 취소 오류"(작업 786, `chromite/task-786-clickhouse-cancel-error`): 실패한 취소를 삼키지 않음. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: ClickHouse 연결의 문장 취소.
- 2026-12-27 "ClickHouse의 읽기 전용 연결"(작업 788, `chromite/task-788-clickhouse-readonly-failure`): 서버에서 읽기 전용이 되지 않은 세션으로 연결하지 않음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: ClickHouse 읽기 전용 연결 열기, ClickHouse 연결의 JSON 열 표시(같은 `readonly` 읽기를 쓴다).
- 2026-12-27 "MySQL 읽기 전용 세션의 DB 바꾸기"(작업 789, `chromite/task-789-mysql-readonly-restore`): 읽기 전용을 끄지 않고 `USE`를 보내고, 꺼야 했는데 되돌리지
  못하면 세션을 닫음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB·OceanBase·TiDB 읽기 전용 연결에서 현재 DB 바꾸기(쿼리 창의 DB 선택, 기본값으로
  설정, 에이전트).
- 2026-12-27 "SQL Server 문자열의 줄 이음"(작업 857, `chromite/task-857-tsql-line-continuation`): SQL Server 리터럴이 줄바꿈 앞 역슬래시를 지킴.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 SQL 생성·복사·내보내기, 저장 미리 보기, 필터, 설명·이름 바꾸기 문장, 에이전트 작업, 백업·복원, 서버 로그 검색, 유지 관리.
- 2026-12-27 "문자열 안의 홀로 있는 CR"(작업 858, `chromite/task-858-lone-cr-literal`): 스크립트 파서가 문자열·따옴표 이름·달러 따옴표 본문·여러 줄 주석의 홀로 있는 CR을 바꾸지
  않음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 쿼리 창 실행, SQL 스크립트 작업, 에이전트 `runScript`에서 홀로 있는 CR이 든 문장.
- 2026-12-27 "원문을 보내는 길의 홀로 있는 CR"(작업 860, `chromite/task-860-raw-statement-cr`): 에이전트의 한 문장 도구, 내보내기 작업, 필터, 시작 쿼리, 대시보드, 조회 쿼리가
  CR로 끝낸 줄 주석을 판단한 대로 보냄. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 그 길에서 홀로 있는 CR이 든 글.
- 2026-12-27 "이름을 바꾼 현재 데이터베이스"(작업 855, `chromite/task-855-session-move-search`): SQL Server 데이터베이스의 이름을 바꾼 뒤 세션의 현재 데이터베이스를 다시 읽음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 데이터베이스 이름 바꾸기, 그 뒤 새 쿼리 창이 시작하는 데이터베이스.
- 2026-12-27 "MySQL·MariaDB의 역슬래시가 든 이름"(작업 854, `chromite/task-854-mysql-backslash-name`): 이름의 역슬래시를 두 번 쓰지 않음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB와 이 방언을 쓰는 데이터베이스에서 이름을 쓰는 모든 문장. 역슬래시가 없는 이름은 전과 같다.
- 2026-12-27 "MySQL·MariaDB 문자열의 물음표 앞 역슬래시"(작업 864, `chromite/task-864-mysql-question-mark-value`): 값 `a\?b`의 역슬래시를 지킴.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB와 이 방언을 쓰는 데이터베이스에서 문자열 값을 쓰는 모든 문장. `\?`가 없는 값은 전과 같다.
- 2026-12-27 "MySQL·MariaDB의 역따옴표가 든 데이터베이스 이름"(작업 865, `chromite/task-865-mysql-database-name`): 이름의 역따옴표를 두 번 씀.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB 데이터베이스의 만들기·바꾸기·지우기, 프로시저와 함수의 DDL 글.
- 2026-12-27 "CR로 끝낸 주석 뒤의 매개변수 자리"(작업 861, `chromite/task-861-parameter-offset`): 홀로 있는 CR을 CRLF가 아니라 LF로 바꿔 문장의 길이를 지킴. 단위 시험
  `SQLUtilsTest.fixLineFeedsTest`의 기대 값 하나를 바꿈. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 홀로 있는 CR이 든 문장의 매개변수·변수 채우기, 오류 자리, 저장된 모듈 본문의 줄바꿈.
- 2026-12-27 "MySQL·MariaDB의 역슬래시로 끝나는 이름 읽기"(작업 866, `chromite/task-866-backtick-backslash-split`): 역따옴표 안의 역슬래시를 이스케이프로 읽지 않음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB 쿼리 창의 문장 나누기, 실행 확인(WHERE 없음), 읽기 전용 판단.
- 2026-12-27 "MySQL·MariaDB 데이터베이스의 문자 집합만 바꾸기"(작업 870, `chromite/task-870-mysql-database-charset`): 새 문자 집합의 기본 정렬 규칙을 함께 보냄.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB 데이터베이스의 속성, 새 데이터베이스, 새 테이블의 기본 문자 집합과 정렬 규칙.
- 2026-12-27 "MySQL·MariaDB의 작은따옴표가 든 사용자 이름"(작업 871, `chromite/task-871-mysql-user-name-quote`): SHOW GRANTS의 계정 이름을 문자열로 씀.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 탐색기에서 MySQL·MariaDB 사용자의 권한 목록.
- 2026-12-27 "MySQL·MariaDB 열의 문자 집합 바꾸기를 취소하기"(작업 873, `chromite/task-873-mysql-charset-cancel`): 되돌리면 열의 정렬 규칙도 돌아옴.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB 열의 속성과 테이블 디자이너.
- 2026-12-27 "MariaDB의 uca1400 정렬 규칙"(작업 876, `chromite/task-876-mariadb-uca-collation`): 그런 열의 다른 것을 고쳐도 문자 집합이 그대로임.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB의 문자 집합과 정렬 규칙 목록, 열을 고치는 문장, 테이블 복사.
- 2026-12-27 "SQL 포맷터와 역슬래시"(작업 872, `chromite/task-872-formatter-backtick`): 역슬래시로 끝나는 문자열과 이름 뒤에서 서식이 글자를 고치지 않음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이스케이프 문자가 있는 방언의 SQL 서식, MySQL의 `#` 주석을 지우고 보는 판단.
- 2026-12-27 "SQL 포맷터와 방언의 문자열"(작업 877, `chromite/task-877-formatter-pg-oracle-literals`): PostgreSQL과 Oracle의 문자열 안을 서식이 고치지 않음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL 서식(달러 따옴표가 있는 방언 모두), Oracle 스크립트를 문장으로 나누기.
- 2026-12-27 "Oracle TIMESTAMP WITH LOCAL TIME ZONE"(작업 911, `chromite/task-911-oracle-local-time-zone`): 데이터베이스 시간대와 PC 시간대의 차이만큼 틀리게 보이고 저장되던 값을 고침.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이 형식의 열이 있는 표, 편집, 내보내기, 데이터 전송, 복사.
- 2026-12-27 "취소되거나 실패한 계획의 세션 설정"(작업 867, `chromite/task-867-plan-settings-off`): Exasol의 `PROFILE`과 Altibase 계열의 계획 모드를 실패·취소에도 되돌림. 서버가 없어 확인하지
  못함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Exasol 실행 계획, Altibase 계열의 예상 계획과 실제 계획.
- 2026-12-27 "취소되거나 실패한 계획의 세션 설정"에 Oracle을 더함(작업 927, `chromite/task-927-oracle-statistics-level`): `statistics_level`을 켜기가 실패해도 되돌림. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: Oracle 실제 계획.
- 2026-12-28 "내보내기가 LOB 값을 놓는 때"(작업 1024, `chromite/task-1023-virtual-columns-twice`): XLSX 내보내기가 결과 표의 LOB 값을 놓지 않음. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: XLSX 내보내기
- 2026-12-28 "내보내기가 LOB 값을 놓는 때"(작업 1016, `chromite/task-1016-lob-temp-files`): 파일 내보내기가 큰 LOB 값의 임시 파일을 남기지 않고, 다른 열의 LOB 값을 쓰는 가상 열이 비지 않음.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: LOB 열이 있는 파일 내보내기(모든 형식)
- 2026-12-28 "TXT 내보내기의 이진 LOB을 읽는 때"(작업 1005, `chromite/task-1005-txt-lob`): Oracle `BLOB`이 있는 테이블의 TXT 내보내기가 실패하지 않음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: TXT 내보내기
- 2026-12-28 PostgreSQL 기존 열의 정렬 규칙을 바꾸는 문장을 만들고, 형식을 바꿀 때 정렬 규칙을 지킴(작업 884, `chromite/task-884-compare-column-collation`). "남긴 것"에서
  지움. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 "따옴표로 싸인 것처럼 보이는 이름"(작업 869 PR 2, `chromite/task-869-object-names-2`): PostgreSQL이 이름을 글로 넘기던 문장. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: PostgreSQL의 이름 바꾸기, 함수의 DDL, 권한, 기본 스키마.
- 2026-12-29 "따옴표로 싸인 것처럼 보이는 이름"(작업 869 PR 2, `chromite/task-869-object-names-2`): SQL Server가 이름을 글로 넘기던 문장. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: SQL Server의 이름 바꾸기, 기본값 바꾸기, 테이블·시퀀스·형식의 DDL, 로그인, 데이터베이스 고르기.
- 2026-12-29 "따옴표로 싸인 것처럼 보이는 이름"(작업 869 PR 2, `chromite/task-869-object-names-2`): MySQL과 MariaDB가 이름을 글로 넘기던 문장. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: MySQL 계열의 이름 바꾸기, 이벤트, 계정의 문장, 데이터베이스 고르기, 객체 찾기.
- 2026-12-29 "따옴표로 싸인 것처럼 보이는 이름"(작업 869 PR 2, `chromite/task-869-object-names-2`): SQLite가 이름을 글로 넘기던 문장. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: SQLite의 이름 바꾸기와 외래 키 바꾸기.
- 2026-12-29 "따옴표로 싸인 것처럼 보이는 이름"(작업 869 PR 2, `chromite/task-869-object-names-3`): 공통 코드, Schema Compare, 서버 관리가 이름을 글로 넘기던 문장. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: SQL 만들기, 자동 완성, 바뀔 행 미리 보기, 내보내기, SQL로 복사, Schema Compare, 보안과 유지 관리 대화상자.
- 2026-12-28 "따옴표로 싸인 것처럼 보이는 이름"(작업 869, `chromite/task-869-quoted-looking-name`): 서버에 있는 객체의 이름이 따옴표로 시작하고 끝나도 그 객체를 가리킴. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: MySQL, MariaDB, PostgreSQL, SQL Server, SQLite에서 객체 이름이 든 모든 문장, 따옴표로 싸서 친 이름으로 만들기와 이름 바꾸기
- 2026-12-29 "PostgreSQL 형식의 이름 바꾸기"(작업 1268, `chromite/task-1268-type-rename`): 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 데이터 형식의 이름 바꾸기.
- 2026-12-28 "SQLite의 행 수"(작업 1090, `chromite/task-1090-sqlite-counts`): 행을 바꾸지 않는 문장이 앞 문장의 행 수를 말하지 않게 함. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQLite에서 쿼리 창의 메시지, 스크립트 작업의 로그, 쿼리 기록과 트랜잭션 기록의 행 수, Agent의 `updateCounts`
- 2026-12-28 "MySQL·MariaDB의 패턴으로 읽히는 테이블 이름"(작업 1117, `chromite/task-1117-mysql-table-status`): 테이블 하나의 상태와 목록을 이름이 같은 행에서만 읽음. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB·TiDB·OceanBase의 테이블 속성, 테이블 새로 고침, 테이블 디자이너, Schema Compare, 그리드 저장의 롤백 안내
- 2026-12-28 "깊은 XML 계획"(작업 1135, `chromite/task-1135-plan-depth`): PostgreSQL과 SQL Server의 깊은 계획을 읽고, 더 깊으면 알아볼 수 있는 글로 알림. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 예상 계획과 직접 친 `EXPLAIN (FORMAT XML)`, SQL Server 예상·실제 계획, Agent의 SQL Server 계획 도구
- 2026-12-28 "MySQL·MariaDB 열의 기본값"(작업 1102, `chromite/task-1102-not-null-default`): MariaDB에서 기본값이 없는 열을 NOT NULL로 바꿀 수 있음. 열의 다른 속성을
  고쳐도 글자 `'NULL'`과 식 기본값이 그대로임. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB 열의 속성, 테이블 디자이너, 열 만들기와 이름 바꾸기, 스키마 비교의 결과와 스크립트
- 2026-12-29 데이터베이스의 테이블을 한꺼번에 읽은 뒤에도 MySQL·MariaDB 데이터베이스의 문자 집합과 정렬 규칙을 읽음(작업 1179, `chromite/task-1179-mysql-family-types`, 위 "MySQL·MariaDB
  데이터베이스의 문자 집합이 비는 문제"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL 계열 데이터베이스의 속성, 새 테이블의 문장
- 2026-12-29 MySQL 8의 `geomcollection`을 `geometrycollection`으로 읽음(작업 1179, `chromite/task-1179-mysql-family-types`, 위 "MySQL 8의 GEOMETRYCOLLECTION"). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: MySQL 8의 기하 모음 열을 읽는 그리드, 데이터 전송, 스키마 비교
- 2026-12-29 MySQL·MariaDB 데이터베이스를 새로 고치면 문자 집합과 정렬 규칙도 다시 읽음(작업 1201, `chromite/task-1179-mysql-family-types`, 위 "MySQL·MariaDB 데이터베이스를 새로 고칠 때의 문자
  집합"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL 계열 데이터베이스의 새로 고침과 속성, 새 테이블의 문장
- 2026-12-29 "StarRocks 열의 NOT NULL"(작업 1195, `chromite/task-1195-starrocks-nullable`): NULL 허용과 `NOT NULL`을 거꾸로 읽던 것을 고침. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: StarRocks 열의 속성과 고치기, ER 다이어그램, 스키마 비교, StarRocks를 원본이나 대상으로 하는 데이터 옮기기
- 2026-12-29 "Oracle이 받지 않던 NULL"(작업 1202, `chromite/task-1202-oracle-zoned-null`): 시간대가 있는 두 형식과 `JSON`, `BFILE`의 NULL을 드라이버가 아는 번호로 보냄. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: Oracle 결과 표의 저장, 데이터 전송, 매개변수에 NULL을 보내는 다른 Oracle 기능, YashanDB의 시간대가 있는 열
- 2026-12-30 "Hive 열 지우기"(작업 1358, `chromite/task-1358-hive-columns`): 남는 열의 `DECIMAL` 자릿수와 설명을 그대로 두고, 문자열을 역슬래시로 이스케이프하고, 새 인덱스를 저장되지 않은 것으로 봄.
  서버 없이 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Hive 열 더하기와 지우기, 테이블 디자이너의 인덱스, Hive에 문자열을 쓰는 필터와 만든 SQL
- 2026-12-30 "읽지 못한 권한 행의 로그"(작업 1377, `chromite/task-1377-grant-log`): MySQL·MariaDB의 권한 행의 글을 로그에 쓰지 않음. 회귀 테스트는 실행하지 않았다.
- 2026-12-30 "패턴으로 읽히는 이름"(작업 1119, `chromite/task-1119-name-patterns`): 이름의 `_`, `%`와 이스케이프 문자가 다른 이름에 맞지 않게 함. `model.jdbc`, `ext.sqlite`, `ext.postgresql`(Redshift), `ext.iotdb`, `ext.exasol`. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: SQLite 테이블과 뷰의 열, 일반 공급자로 읽는 테이블·열·프로시저 매개변수, MySQL과 MariaDB의 프로시저 매개변수, Redshift 외부 테이블, IoTDB의 DDL, Exasol의 열 검색.
- 2027-01-02 "패턴으로 읽히는 이름"(작업 1382, `chromite/task-1382-h2-name-patterns`): H2의 이름과 MySQL Connector/J의 이스케이프 문자. `ext.h2`, `model.jdbc`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2의 테이블, 뷰, 열, 인덱스, 키 읽기, Connector/J로 읽는 프로시저 매개변수
- 2027-01-02 "패턴으로 읽히는 이름"(작업 1382, `chromite/task-1382-h2-name-patterns`): Agent의 이름 패턴이 `JDBCUtils.escapeWildCards`와 같은 규칙을 씀. `model.ai.tools`, `model.jdbc`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Agent의 테이블·열·프로시저 목록과 테이블 설명
- 2027-01-02 "패턴으로 읽히는 이름"(작업 1382, `chromite/task-1382-h2-name-patterns`): IoTDB의 `show tables details`에서 그 테이블의 TTL을 읽고, `DROP TABLE`의 이름을 따옴표로 쌈. `ext.iotdb`. 서버 없이 코드만 읽었다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: IoTDB 테이블의 DDL
- 2027-01-02 "패턴으로 읽히는 이름"(작업 1382, `chromite/task-1382-h2-name-patterns`): H2 2.1과 1.4의 드라이버 정의도 이름의 `_`와 `%`를 가림. `ext.h2`. 실행하지 않고 드라이버의 소스로 확인했다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 두 정의로 연 H2의 테이블, 뷰, 열 읽기
- 2027-01-02 "패턴으로 읽히는 이름"(작업 1382, `chromite/task-1382-h2-name-patterns`): IoTDB 테이블의 DDL이 열 이름을 필요할 때 따옴표로 쌈. `ext.iotdb`. 서버 없이 확인했다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: IoTDB 테이블의 DDL
- 2027-01-02 "행 보안 정책의 이름 바꾸기"(작업 1390, `chromite/task-1390-policy-rename-schema`): 테이블의 스키마를 씀. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 계열 정책의 이름 바꾸기.
- 2027-01-02 "행 보안 정책의 역할"(작업 1396, `chromite/task-1396-policy-roles`): 서버가 준 역할 이름을 쓰고, 고칠 때는 역할을 쓰지 않음. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 계열 정책의 속성과 DDL, 테이블과 스키마의 DDL, 정책의 조건 고치기.
- 2027-01-02 "테이블 DDL의 FORCE ROW LEVEL SECURITY"(작업 1399, `chromite/task-1399a-force-rls`): 테이블과 스키마의 DDL에 씀. `ext.postgresql`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 계열의 테이블과 스키마의 DDL, 그 DDL을 쓰는 Agent 도구와 스크립트 내보내기.
- 2027-01-02 "TOP과 이어 읽기"(작업 1450, `chromite/task-1450-top-skip`): `TOP`을 넣은 문장도 앞의 행을 건너뜀. `model`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server, Sybase, Teradata의 그리드 이어 읽기와 데이터 내보내기·옮기기
- 2027-01-02 "columnstore 테이블의 이어 읽기"(작업 1466, `chromite/task-1466-columnstore-paging`): 커서를 쓸 수 없는 테이블은 커서 없이 이어 읽음. `model`, `ext.mssql`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 그리드 이어 읽기와 모두 읽기, 나눠 내보내기. 그 확인은 작업 1475가 대신한다(아래, 지금은 없다).
- 2027-01-02 "함수 안을 자르던 행 수 제한"(작업 1475, `chromite/task-1475-row-limit-in-text`): SQL Server의 행 수 제한을 글에만 쓰고, 커서 없이 이어 읽음. 작업 1466의 카탈로그 확인을 뺌. `model`, `model.jdbc`, `ext.mssql`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 쿼리 결과, 테이블과 뷰의 데이터, 이어 읽기와 모두 읽기, 내보내기, 쿼리 기록.
