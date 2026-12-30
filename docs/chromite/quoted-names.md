# 만드는 문장의 이름과 따옴표

## 목적

앱이 만드는 문장(개체의 DDL, 저장할 때 실행하는 문장, INSERT 변형)에는 서버에서 읽은 이름이 들어간다. 이름에는 빈칸, 대문자, 따옴표, `;`가 들어갈 수
있으므로, 필요한 이름은 따옴표로 싼다. 26.5.1까지는 PostgreSQL과 Oracle의 일부 절이 이름을 그대로 써서, 그런 이름이 든 문장이 실패하거나 이름의
일부가 문장으로 읽힐 수 있었다.

## 구조

이름을 싸는 규칙은 방언에 있다. 개체는 `DBUtils.getQuotedIdentifier(개체)`로, 서버가 준 이름만 있으면 `SQLDialect.getQuotedObjectName(이름)`으로
싼다([model-fixes.md](model-fixes.md) "따옴표로 싸인 것처럼 보이는 이름"). 아래 자리가 이것을 쓴다.

| 번들 | 자리 | 이름 |
|---|---|---|
| `ext.postgresql` | `PostgreDataType.getConstraintsDefinition` | 도메인의 제약조건. 서버의 `quote_ident`로 싼다 |
| `ext.postgresql` | `PostgreExtension.getObjectDefinitionText`, `PostgreExtensionManager` | 확장, 확장의 스키마 |
| `ext.postgresql` | `PostgreServerExtensionBase.getTableModifiers`, `PostgreTableManager`, `PostgreMViewManager` | 테이블스페이스 |
| `ext.postgresql` | `PostgreIndexManager` | 연산자 클래스(스키마와 함께) |
| `ext.postgresql` | `PostgreTableColumnManager`, `PostgreDataType`(도메인 DDL) | 정렬 규칙(스키마와 함께) |
| `ext.postgresql` | `PostgreProcedure.generateFunctionDeclaration` | 언어, `SET` 절의 설정 매개변수 |
| `ext.postgresql` | `PostgreMetaModel.createSequenceImpl`(일반 드라이버, PostgreSQL 10 전) | 시퀀스와 스키마 |
| `ext.oracle` | `OracleInsertReplaceMethodIgnore` | 힌트 `IGNORE_ROW_ON_DUPKEY_INDEX`의 테이블과 인덱스 |
| `ext.oracle` | `OracleTableManager`, `OracleTableIndex.buildIndexDDL` | 테이블스페이스 |
| `ext.oracle` | `OracleUtils.addSchemaChangeActions` | `ALTER SESSION SET CURRENT_SCHEMA`의 스키마 |
| `ext.exasol` | `ExasolUtils.generateDDLforSchema`, `ExasolPrimaryKeyManager`, `ExasolForeignKeyManager`, `ExasolFunctionManager`, `ExasolScriptManager` | 스키마, 스키마의 소유자, 켜고 끄는 제약조건, `OPEN SCHEMA`의 스키마 |
| `ext.hana` | `HANAUserPasswordManager.quoteUserName`(암호 바꾸기, 만료된 암호 바꾸기) | 사용자 |
| `ext.firebird` | `FireBirdUtils.getTriggerSourceWithHeader`, `getViewSourceWithHeader` | 트리거, 뷰 |
| `ext.hive` | `HiveIndexManager` | 인덱스, 테이블 |
| `ext.gaussdb` | `GaussDBPackageManager` | 지우는 패키지 |
| `ext.netezza` | `NetezzaMetaModel.getViewDDL` | 뷰 |
| `ext.kingbase` | `KingbaseProcedure.generateFunctionDeclaration` | 언어(`PostgreProcedure.getLanguageNameInSQL`) |

## 설계 결정

- **보통 이름의 글은 바뀌지 않는다.** 방언은 필요한 이름만 싼다. 전부터 늘 따옴표를 쓰던 절(확장 DDL의 `SCHEMA`, 열의 `COLLATE`)은
  `PostgreUtils.getAlwaysQuotedName`으로 계속 싸고, 이름 안의 따옴표를 두 번 쓴다.
- **확장의 버전은 문자열로 쓴다.** 따옴표 없는 버전 번호는 서버가 문법 오류로 거절하므로, 확장의 DDL은 보통 이름에서도 실행되지 않았다.
- **PostgreSQL의 정렬 규칙과 연산자 클래스는 `pg_catalog` 밖에 있으면 스키마를 붙인다**(`PostgreInformation.getSchemaPrefixInSQL`). 이름만 쓰면 서버가
  찾지 못하거나, `pg_catalog`에 있는 같은 이름의 것을 말없이 쓴다. 필터가 가린 스키마처럼 목록에 없는 스키마도 서버에서 읽어 붙인다.
- **Oracle의 힌트는 따옴표로 싼 이름을 받는다.** 중복 키를 넣어 잰 결과다. 싸지 않은 이름이 맞지 않으면 서버는 힌트를 오류 없이 버리고, INSERT는
  중복 키에서 ORA-00001로 실패한다. 이름에 `*/`가 있으면 넣지 않는다([script-comments.md](script-comments.md)).
- **HANA의 사용자 이름은 연결에 친 글이다.** 따옴표 없이 친 이름은 서버가 대소문자를 가리지 않으므로, 대소문자만 다르면 싸지 않는다. 특수 문자가 있거나
  방언의 예약어(`SYSTEM`)라서 싸야 하면 서버가 읽는 대로 대문자로 싼다. 따옴표로 친 이름은 풀어서 다시 싼다.
- **SQL*Plus의 로그온 명령(`OracleScriptExecuteHandler.getLogonScript`)은 이름을 바꾸지 않고 거절한다.** `CONNECT`는 SQL이 아니어서 방언의 규칙이 맞지 않는다.
  따옴표 없는 이름에 빈칸, `/`, `@`, 따옴표가 있거나, 암호에 큰따옴표나 줄바꿈이 있거나, 주소에 줄바꿈이 있으면 명령이 그 자리에서 끊기므로 도구를 실행하지 않고
  이유를 알린다. 프록시 사용자(`이름[이름]`)와 따옴표로 친 이름은 그대로 쓴다.
- **로그온 명령의 `&`는 거절하지 않고 그대로 보낸다(작업 1351).** SQL*Plus는 따옴표 안에서도 `&`와 그 뒤의 이름을 치환 변수로 읽는다. 그래서 26.6.0까지는 암호에 `&`가 있으면
  정의된 변수의 값이 암호에 들어가거나, 변수의 값을 물으면서 다음 줄의 명령을 그 값으로 읽어 로그온이 실패한다(문서와 코드로 본 것). 이제 암호, 사용자 이름, 주소, 스키마 이름 가운데 하나에 `&`가 있으면 Chromite가 보내는 명령 앞에
  `SET DEFINE OFF`를, 뒤에 `SET DEFINE ON`을 쓴다. `ON`은 문자를 기본값 `&`로 되돌리므로
  ([Oracle 문서](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqpug/SET-system-variable-summary.html)) 사용자의 스크립트에서는 치환이 기본값대로 된다.
  - `&`가 없으면 두 줄을 쓰지 않는다. SQL*Plus는 시작할 때와 로그온한 뒤에 `glogin.sql`과 `login.sql`을 실행하는데, 거기서 정한 `DEFINE`을 바꾸지 않기 위해서다. `&`가 있으면 스크립트 앞에서 기본값이 된다.
  - 로그온 뒤의 `glogin.sql`과 `login.sql`은 `DEFINE OFF`에서 실행된다. 그 안의 치환 변수는 시작할 때의 실행에서만 바뀐다.
  - 남은 것: 이 두 파일이 `DEFINE`을 다른 문자로 바꾸고 암호에 그 문자가 있으면 전처럼 치환 변수로 읽는다. 그 문자는 앱이 알 수 없다.
  - 미리 보기에도 두 줄이 보이므로 네 값 가운데 어딘가에 `&`가 있다는 것은 보인다. 암호의 글자는 보이지 않는다.
  - SQL*Plus로 실행해 보지 못했다. 만들어지는 명령만 확인했다.
- **GaussDB의 패키지와 Hive의 테이블에는 스키마를 쓴다(작업 1352).** 26.6.0까지 다음 문장에 스키마가 없어, 현재 스키마가 다르면 문장이 실패하거나 그 스키마의 같은 이름의 것을 바꿨다.

  | 문장 | 스키마가 없을 때 |
  |---|---|
  | GaussDB `DROP PACKAGE`, `DROP PACKAGE BODY`(본문을 비우고 저장할 때) | 검색 경로의 같은 이름의 패키지를 지운다 |
  | Hive `CREATE INDEX … ON TABLE`, `ALTER INDEX … ON … REBUILD` | 현재 데이터베이스의 같은 이름의 테이블에 만든다 |
  | Hive `ALTER TABLE a.t RENAME TO` 새 이름 | 테이블이 현재 데이터베이스로 옮겨진다 |

  - 근거: GaussDB 문서의 `DROP PACKAGE`에는 이름만 있고 스키마를 붙인 예가 없다. 같은 계열인 openGauss의 회귀 시험(`hw_package.sql`)은 `drop package dams_ci.emp_bonus13`과
    `drop package body dams_ci.emp_bonus13`을 쓴다. Hive는 2.3.9의 문법(`HiveParser.g`)이 세 자리 모두 `tableName`(스키마를 붙일 수 있음)이고, 스키마가 없으면 현재 데이터베이스를
    쓴다(`Utilities.getDbTableName`). `ALTER INDEX`는 0.14부터 스키마를 받는다(HIVE-7681).
  - Hive의 새 인덱스는 종류가 정해지지 않으면 `COMPACT`다. 전에는 `BITMAP`이었다. 테이블 디자이너는 전부터 종류를 정해서 `COMPACT`를 썼다.
  - 남긴 것: Hive의 인덱스 목록(`SHOW INDEX ON`)은 스키마 없이 읽는다. 문법에는 `FROM`이 있지만 2.3.9의 서버 코드(`analyzeShowIndexes`)가 그 값을 쓰지 않는다.
  - 두 서버가 없어 실행해 보지 못했다.
- **설정 매개변수의 점은 이름의 일부다.** 확장의 매개변수는 스키마와 이름으로 나뉘지 않으므로, 싸야 하면 전체를 한 이름으로 싼다. PostgreSQL 14부터는
  서버가 그런 이름을 받지 않는다.

## 변경 이력

- 2026-12-30 작업 1334(`chromite/task-1334-quote-names`): 처음 작성. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL의 도메인·확장·
  테이블·구체화된 뷰·인덱스·함수 DDL과 저장, Oracle의 INSERT 변형, 테이블·인덱스 만들기와 테이블스페이스 옮기기, 루틴·트리거 저장.
- 2026-12-30 작업 1342(`chromite/task-1342-dupkey-index`): Oracle 힌트의 이름이 제약조건이 아니라 인덱스의 이름이고, 쓸 수 없는 이름이면 넣지 않음. 회귀 테스트는
  실행하지 않았다.
- 2026-12-30 작업 1343(`chromite/task-1343-domain-ddl`): PostgreSQL의 새 인덱스의 연산자 클래스와 도메인의 정렬 규칙을 스키마와 함께 씀. 목록에 없는 스키마의
  정렬 규칙을 쓰는 열도 같다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 인덱스 만들기, 도메인 DDL, 테이블 만들기와 열 형식 바꾸기.
- 2026-12-30 작업 1344(`chromite/task-1344-quote-names`): Exasol, SAP HANA, Firebird의 이름과 Oracle SQL*Plus 로그온. 서버 없이 코드로만 확인했다. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: Exasol의 스키마 DDL·제약조건·함수·스크립트 저장, HANA의 암호 바꾸기, Firebird의 뷰·트리거 DDL, 네이티브 클라이언트로 스크립트 실행(Oracle)의 미리 보기와 실행.
- 2026-12-30 작업 1344(`chromite/task-1344b-quote-names`): Hive, GaussDB, Netezza, KingbaseES의 이름. 서버 없이 코드로만 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: Hive의 인덱스 만들기와 지우기, GaussDB의 패키지 지우기와 저장, Netezza의 뷰 DDL, KingbaseES의 함수 선언.
- 2026-12-30 작업 1351(`chromite/task-1351-sqlplus-ampersand`): SQL*Plus 로그온 명령의 `&`. SQL*Plus 없이 만들어지는 명령만 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 네이티브 클라이언트로 스크립트 실행(Oracle)의 미리 보기와 실행.
- 2026-12-30 작업 1352(`chromite/task-1352-gaussdb-hive`): GaussDB의 패키지 지우기와 Hive의 인덱스 만들기, 테이블 이름 바꾸기에 스키마를 씀. Hive의 종류 없는 새 인덱스는 COMPACT. 서버 없이 문서와 코드로만
  확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: GaussDB의 패키지 지우기와 저장, Hive의 인덱스 만들기와 테이블 이름 바꾸기.
