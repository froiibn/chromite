# Oracle 스키마 DDL의 개체와 실행 순서

## 목적

Oracle 스키마의 DDL(스키마의 DDL 탭, Generate SQL ▸ DDL, Agent의 DDL 도구)에 스키마의 모든 개체를 넣고, 사용자 이름만 바꿔 빈 스키마에서 그대로
실행하면 같은 개체가 만들어지게 한다. PostgreSQL 스키마 DDL([postgresql-schema-ddl.md](postgresql-schema-ddl.md))과 같은 목표다.
전에는 Oracle 23에서 다음 때문에 같은 스키마가 만들어지지 않았다.

- 형식 본문, 패키지(명세·본문), 동의어를 쓰지 않았다.
- 형식·테이블·뷰를 이름 순서로 써서, 다른 형식을 쓰는 형식이 그 형식보다, 외래 키가 가리키는 테이블이 외래 키보다 뒤에 올 수 있었다.
- 시퀀스를 맨 뒤에 써서, 기본값에 시퀀스를 쓰는 테이블(`DEFAULT seq.NEXTVAL`)이 ORA-02289로 만들어지지 않았다.
- IDENTITY 열의 시스템 시퀀스(`ISEQ$$_n`)를 따로 써서, 열이 만드는 것과 함께 시퀀스가 둘이 되었다.
- 구체화된 뷰의 테이블(이름이 같은 컨테이너 테이블과 그 `I_SNAP$_` 인덱스)을 테이블로 먼저 써서, 구체화된 뷰가 ORA-00955나 (그 테이블이 읽는 테이블이
  아직 없어) ORA-00942로 만들어지지 않았다.
- 뷰를 독립 함수·패키지보다 앞에 써서, 함수를 쓰는 뷰가 무효로 만들어졌다(`FORCE`). 동의어로 읽는 뷰도 그랬다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.oracle` | `OracleSchema.getObjectDefinitionText` | 스키마 DDL. 아래 "순서"대로 쓴다 |
| `ext.oracle` | `OracleSchema.readObjectDependencies` | `ALL_DEPENDENCIES`(연결 설정 "항상 DBA 뷰 사용"이면 `DBA_DEPENDENCIES`)에서 이 스키마 개체 사이의 의존을 이름으로 읽는다. 본문(`PACKAGE BODY`, `TYPE BODY`)의 의존은 뺀다. 읽지 못하면 사용자 머리 뒤에 읽기 오류 주석 한 줄(`-- Object dependencies (default order): …`)을 쓰고 기본 순서로 쓴다 |
| `ext.oracle` | `OracleSchema.getDataTypesInCreateOrder` | 쓸 형식(미리 정의된 형식 제외)과 순서. 형식마다 그 형식이 쓰는 이 스키마의 형식 뒤 |
| `ext.oracle` | `OracleSchema.addTablesDDL` | 테이블: 외래 키 순서(`DBStructUtils.sortTableList`), 서로 가리키는 테이블은 외래 키 없이 쓴 뒤 외래 키만(`OPTION_DDL_SKIP_FOREIGN_KEYS`, `OPTION_DDL_ONLY_FOREIGN_KEYS`). 정렬하지 못하면 테이블 앞에 읽기 오류 주석 한 줄(`-- Table order (navigator order): …`)을 쓰고 탐색기 순서로 쓴다 |
| `ext.oracle` | `OracleSchema.addInCreateOrder` | 의존하는 개체 뒤에 두는 깊이 우선 정렬. 순환은 닫히는 곳에서 끊는다(PostgreSQL 스키마 DDL과 같은 방법) |
| `ext.oracle` | `OracleSchema.readSchemaDDLPart`, `addObjectDDL` | 개체 하나(또는 목록 하나)를 읽지 못하면 그 자리에 주석 한 줄(`-- View S.V: SQL Error …`, `OracleUtils.makeReadErrorComment`)을 쓰고 나머지를 쓴다. 취소(`DBInterruptedException`)는 올린다 |
| `ext.oracle` | `OracleSynonym.getObjectDefinitionText` | 동의어의 DDL `CREATE OR REPLACE SYNONYM 스키마.이름 FOR 소유자.대상[@DB링크]`. 동의어 목록이 `ALL_SYNONYMS`에서 읽은 값으로 만든다(아래 "동의어의 DDL") |
| `ext.oracle` | `OracleSchema.SynonymCache` | 스키마(PUBLIC 포함)의 동의어 목록과 이름 하나의 동의어를 읽는다. 대상의 개체 형식은 동의어마다 스칼라 부질의로 읽는다(아래 "동의어 목록 질의") |

각 개체의 글은 그 개체의 DDL 탭과 같은 글이다: 동의어는 그 동의어의 DDL, 형식·패키지는 원본 보기의 명세와 본문(`CREATE OR REPLACE TYPE BODY`, `CREATE OR REPLACE PACKAGE
BODY`), 테이블은 `DBMS_METADATA`(테이블의 인덱스·트리거·주석 포함), 뷰·구체화된 뷰는 그 개체의 정의 읽기(`OracleView`, `OracleMaterializedView`),
독립 루틴·스키마 트리거·시퀀스는 그 개체의 DDL.

## 동의어의 DDL

동의어(`OracleSynonym`)는 스크립트 개체(`DBPScriptObject`)다. 그래서 다른 개체처럼 아래가 그 DDL을 쓴다. 따로 고친 화면은 없다.

- Object Details의 DDL 탭, 탐색기의 View DDL·Script as ▸ CREATE, Generate SQL ▸ DDL(`ObjectScripts.canScriptCreate`, 생성기 `tableDDL`의 대상
  `DBPScriptObject`). 전에는 DDL 탭이 없었고 이 메뉴들이 나오지 않았다.
- Agent의 DDL 도구(`MetadataTools`)는 찾은 동의어에 이 글을 쓴다. 전에는 "Can't generate DDL: object editor not found"였다.
- Schema Compare는 동의어를 비교하지 않는다(테이블·뷰·루틴·시퀀스만, [schema-compare.md](schema-compare.md)). 그래서 DDL 창에도 나오지 않는다.

글은 이렇다.

- 비공개 동의어(Schemas ▸ 스키마 ▸ Synonyms): `CREATE OR REPLACE SYNONYM 스키마.이름 FOR 소유자.대상[@DB링크]`.
- PUBLIC 동의어(Global metadata ▸ Public Synonyms, PUBLIC 스키마의 동의어): `CREATE OR REPLACE PUBLIC SYNONYM 이름 FOR 소유자.대상[@DB링크]`. 실행에는
  `CREATE PUBLIC SYNONYM` 권한이 있어야 한다.
- 대상은 서버가 둔 소유자·이름·DB 링크(`TABLE_OWNER`, `TABLE_NAME`, `DB_LINK`)다. 이름은 필요하면 따옴표로 묶고, DB 링크 이름은 서버가 둔 대로 쓴다.
  소유자 없이 만든 원격 동의어(`FOR 이름@링크`)는 서버에도 소유자가 없어 소유자를 쓰지 않는다. 대상이 없는 동의어도 같은 꼴이다(Oracle은 대상을
  확인하지 않는다).

- **글은 스키마 DDL과 같다.** 스키마 DDL이 동의어마다 그 DDL을 부르므로 두 글이 늘 같다. 끝의 `;`는 글을 잇는 쪽(DDL 생성기, 스키마 DDL)이 붙인다
  (시퀀스 DDL과 같다).
- **값은 읽어 둔 값이다.** `DBMS_METADATA`를 부르지 않는다: 다른 스키마의 동의어에는 `SELECT_CATALOG_ROLE`이 필요하고, 동의어 문장에는 위 값 밖의
  것이 없다. DDL 생성기가 새로 읽기를 청해도 서버에서 다시 읽지 않고, 탐색기에서 그 동의어를 새로 고치면(Refresh) 다시 읽는다.

## 동의어 목록 질의

동의어 캐시(`OracleSchema.SynonymCache`)는 동의어 뷰(`ALL_SYNONYMS`, 연결 설정 "항상 DBA 뷰 사용"이면 `DBA_SYNONYMS`)에서 스키마의 동의어를 읽고,
대상의 개체 형식(`OBJECT_TYPE`)은 동의어마다 개체 뷰(`ALL_OBJECTS`/`DBA_OBJECTS`)의 스칼라 부질의 `(SELECT MAX(O.OBJECT_TYPE) KEEP (DENSE_RANK LAST
ORDER BY CASE WHEN O.OBJECT_TYPE IN (동의어가 가리킬 수 있는 형식) THEN 1 ELSE 0 END) … WHERE O.OWNER=S.TABLE_OWNER AND O.OBJECT_NAME=S.TABLE_NAME
AND O.SUBOBJECT_NAME IS NULL)`로 읽는다. 대상이 없거나 보이지 않으면 형식은 비어 있다. 대상이 Java 클래스인 동의어도 형식(`JAVA CLASS`)과 Object 링크를
가진다. 형식을 빼는 설정은 없다(아래 "Java 클래스를 빼는 설정을 없앰"). 목록은 이름 순서다. 이름 하나를 찾을 때(`SYNONYM_NAME = ?`)도 같은 질의다. 동의어의 Object Type 열과 Object
링크(`OracleSynonym.getObject`, 형식으로 개체를 찾는다), 동의어로 형식 찾기(`OracleSchema.getTypeBySynonym`, `TYPE`만)가 이 형식을 쓴다.

- **조인이 아니라 부질의.** 이 질의는 메타데이터 세션에서 돈다. 그 세션은 사전 질의를 빠르게 하려고 옵티마이저 값을 바꾼다(`OPTIMIZER_FEATURES_ENABLE`
  23ai 이상 `11.2.0.4`, 그 아래 `10.2.0.5`, 비용 기반 변환 끄기 등, `OracleDataSource.initializeContextState`, [model-fixes.md](model-fixes.md) #30).
  그 값에서 동의어 뷰와 개체 뷰의 조인은 이름 조건을 개체 뷰 안으로 넣지 못해, 동의어마다 대상 소유자의 개체를 모두 읽었다(`OBJ$` 전체 읽기를 동의어 수만큼).
  스칼라 부질의의 조건은 어느 옵티마이저 값에서나 개체 뷰 안의 색인 조건이 된다. 세션의 옵티마이저 값은 다른 사전 질의(열·테이블·인덱스)에 필요해 그대로 둔다.
- **동의어가 가리킬 수 있는 개체의 형식을 먼저.** 대상과 이름이 같은 개체가 다른 이름 공간에 더 있을 수 있다: 패키지·형식의 본문(`PACKAGE BODY`,
  `TYPE BODY`), 테이블과 이름이 같은 트리거·인덱스. 가장 큰 형식을 그대로 쓰면 본문이 있는 패키지·형식의 동의어는 형식 열에 본문을 보이고(시험 서버
  PUBLIC 동의어 가운데 `DBA_` 뷰로 패키지 574개·형식 131개, `ALL_` 뷰로 65개·48개), 테이블과 이름이 같은 트리거가 있으면 Object 링크가 테이블이 아니라
  트리거로 간다. 그래서 `CREATE SYNONYM`이 가리킬 수 있는 형식(`TABLE`, `VIEW`, `MATERIALIZED VIEW`, `SEQUENCE`, `PROCEDURE`, `FUNCTION`, `PACKAGE`,
  `TYPE`, `OPERATOR`, `JAVA CLASS`, `SYNONYM`, `SynonymCache.SYNONYM_TARGET_TYPES`)의 개체가 있으면 그 가운데 가장 큰 형식, 없으면 나머지 가운데
  가장 큰 형식이다. 구체화된 뷰는 이름이 같은 컨테이너 테이블이 있어 `TABLE`이다. 고르는 기준은 형식 이름이다(`NAMESPACE` 열의 번호는 문서에 뜻이 없다).
- **Java 클래스를 빼는 설정을 없앰.** upstream의 설정 "Read all synonyms"(키 `oracle.read.all.synonyms`, 기본 켬)를 끄면 부질의가 `JAVA CLASS`·
  `PACKAGE BODY`를 뺐다. 동의어는 그대로 모두 읽었고 패키지는 명세의 형식이 먼저라 같아서, 바뀌는 것은 Java 클래스의 동의어에 형식과 링크가 없는 것뿐이었다.
  끄는 이유였던 속도는 부질의로 바꾼 뒤(결함 577) 남지 않았다. 그래서 설정을 지우고 늘 켠 것처럼 읽는다. 이미 저장된 값(전역 설정과 연결별 설정)은
  옮기거나 지우지 않는다: 키는 저장소에 남지만 읽는 곳이 없다.
- 확인(설정을 없앤 뒤, 시험 서버 26ai Free, SYSTEM): PUBLIC 동의어 가운데 대상이 Java 클래스인 것은 4,860개다. 전역 설정과 연결별 설정에 예전 키를 끔으로
  둔 채 `HTTPClient/AuthenticationScheme`의 Object Type이 `JAVA CLASS`이고 Object 링크가 Java 클래스였다(없애기 전에는 둘 다 비었다).
  이름 하나 찾기와 Public Synonyms 목록 질의 모두 부질의에 형식을 빼는 조건이 없고, 목록은 13,607개를 1초 안에 읽었다.
- **읽는 행은 같다.** 동의어 뷰의 행마다 한 행이고(`GROUP BY OWNER, SYNONYM_NAME`), 대상 소유자·이름·DB 링크와 순서는 upstream의 조인 질의와 같다.
  형식만 위처럼 고른다.
- 확인(시험 서버 26ai Free 23.26.4, SYSTEM, PUBLIC 동의어 13,607개, 메타데이터 세션과 같은 옵티마이저 값): 예전 질의는 동의어 279개에 `DBA_` 11초,
  `ALL_` 43초였고(전체는 몇 분), Object Explorer에서 Public Synonyms를 열면 60초 안에 끝나지 않았다. 바꾼 질의는 전체가 `DBA_` 0.7초, `ALL_` 1.0초이고,
  결과(6열, 순서 포함)는 서버 기본 옵티마이저 값에서 돈 예전 질의와 같았다(PUBLIC, SYS, SYSTEM, 이름 하나 찾기).
- 확인(형식 고르기, 같은 서버): Object Explorer에서 Public Synonyms가 `ALL_`·`DBA_` 뷰 모두 1.0초에 13,607개를 읽었다(질의 0.9초, 0.7초, 형식 고르기
  전과 같다). 형식을 뺀 행(이름·대상 소유자·이름·DB 링크)은 SQL*Plus의 `DBA_SYNONYMS`와 개수·MD5가 같았고, `DBA_` 뷰의 형식은 다른 꼴(`COUNT`/`CASE`)로
  쓴 SQL*Plus 질의와 같았다. 본문이 있는 패키지·형식, 이름이 같은 트리거가 있는 테이블의 동의어는 형식 열이 `PACKAGE`·`TYPE`·`TABLE`이고, Object
  링크가 패키지·형식(DDL 탭에 명세와 본문)과 테이블(트리거가 아니라)을 열었다.
- 같은 모양의 다른 질의(개체 뷰와 이름으로 잇는 것)는 이 값에서 느려지지 않았다: 개체 찾기의 동의어 검색(`OracleStructureAssistant`), 권한 대상의
  개체 권한(`OracleGrantee`, PUBLIC 39,306행), 패키지 목록(`PackageCache`, SYS). 그래서 고치지 않았다.

## 순서

1. 사용자(`CREATE USER`, 비밀번호 자리 주석). 전과 같다.
2. 동의어(이 스키마가 가진 비공개 동의어). PUBLIC 스키마는 쓰지 않는다.
3. 형식 명세: 형식마다 그 형식이 쓰는 이 스키마의 형식 뒤, 그 밖에는 탐색기 순서.
4. 시퀀스: IDENTITY 열의 시스템 시퀀스는 빼고.
5. 테이블: 외래 키 순서, 서로 가리키는 테이블은 외래 키를 나중에. 중첩 테이블과 구체화된 뷰의 컨테이너 테이블은 빼고.
6. 패키지 명세, 독립 프로시저·함수, 뷰, 구체화된 뷰: 서버가 기록한 의존 순서. 의존이 없으면 패키지, 루틴, 뷰·구체화된 뷰 순서이고 각각 탐색기 순서다.
7. 형식 본문, 그다음 패키지 본문.
8. 스키마·데이터베이스 트리거.

## 설계 결정과 이유

- **동의어를 맨 앞에.** Oracle은 동의어를 만들 때 대상을 확인하지 않는다(대상이 없는 `CREATE SYNONYM`도 성공하고 `VALID`다). 뷰·구체화된 뷰·PL/SQL은
  동의어로 개체를 읽을 수 있고, 동의어가 없으면 뷰는 무효로(`FORCE`), 구체화된 뷰는 오류로 끝난다. 그래서 무엇에도 기대지 않는 동의어를 먼저 쓴다.
- **시퀀스를 테이블 앞에.** 열 기본값의 시퀀스(`DEFAULT seq.NEXTVAL`)는 테이블을 만들 때 있어야 한다(ORA-02289). 시퀀스는 다른 개체에 기대지 않는다.
  IDENTITY 열의 시스템 시퀀스는 열이 만들므로 쓰지 않는다(쓰면 같은 이름의 시퀀스가 하나 더 생긴다).
- **PL/SQL과 뷰를 한 목록으로.** 뷰는 함수와 패키지 명세를 부르고, 함수는 뷰를 읽는다. 따로 두면 어느 쪽을 앞에 두어도 한쪽이 무효가 된다. 그래서
  `ALL_DEPENDENCIES`의 의존 순서로 함께 쓴다. 의존을 읽지 못하면(권한 등) 그 오류를 주석 한 줄로 남기고 PL/SQL을 먼저 쓴다: Oracle은 없는 개체를 쓰는 PL/SQL을
  컴파일 오류와 함께 만들고(오류 없이 `CREATE`가 끝나고 개체는 `INVALID`) 쓰일 때 다시 컴파일하지만, 없는 개체 위의 구체화된 뷰는 거절한다.
  이름 하나로 찾을 수 있는 것은 Oracle에서 테이블·뷰·시퀀스·동의어·프로시저·함수·패키지·형식이 한 이름 공간이기 때문이다. 구체화된 뷰를 읽는 뷰는
  그 컨테이너 테이블(`REFERENCED_TYPE = 'TABLE'`, 구체화된 뷰와 같은 이름)을 가리키므로 구체화된 뷰 뒤에 온다.
- **본문은 뒤에.** 형식 본문과 패키지 본문은 다른 개체가 기대지 않고, 본문은 테이블·뷰·다른 패키지를 모두 쓸 수 있다. 그래서 명세와 뷰를 모두 쓴 뒤에
  쓴다. 명세와 본문을 나눠도 각 글은 그 개체의 DDL 탭 글과 같다.
- **테이블 트리거는 테이블 DDL 안에.** 테이블 DDL(`DBMS_METADATA`)은 그 테이블의 트리거를 함께 쓴다([table-list-ddl.md](table-list-ddl.md)). 패키지를
  부르는 트리거는 패키지보다 먼저 만들어져 컴파일 오류와 함께 생기고, 패키지가 생긴 뒤 쓰일 때나 다시 컴파일할 때 유효해진다. 그래서 트리거를 테이블
  DDL에서 떼어 내는 옵션을 넣지 않았다(테이블의 DDL 탭과 같은 글을 쓴다).
- **스키마 트리거는 맨 뒤에.** 스키마의 DDL에 걸리는 트리거(`AFTER CREATE ON 스키마.SCHEMA`)를 먼저 만들면 뒤의 `CREATE`마다 트리거가 실행된다.
- **옵션.** 테이블 DDL 옵션(DDL 형식, 정규화된 이름, 외래 키를 따로 쓸지)은 그대로 각 개체에 넘긴다. 서로 가리키는 테이블은
  `DBStructUtils.generateTableListDDL`처럼 외래 키를 따로 쓰는 옵션이 꺼져 있으면 나누지 않는다. 옵션이 없으면 따로 쓰는 것으로 보고, 테이블 DDL도
  같은 기본값이라 테이블마다 외래 키를 테이블 뒤에 쓴다(결함 555). Oracle 스키마 DDL은 전부터
  `OPTION_INCLUDE_NESTED_OBJECTS`와 관계없이 안의 개체를 썼으므로 그대로 둔다(DDL 탭과 Agent의 DDL 도구 글이 바뀌지 않게).
- **읽기 오류.** 한 개체를 읽지 못해도 나머지는 쓴다. 오류는 그 개체 자리에 한 줄 주석으로 둔다([table-ddl-read-errors.md](table-ddl-read-errors.md)의
  주석 꼴). 테이블 DDL은 전처럼 `DBMS_METADATA`가 거절하면 딕셔너리 뷰로 만든 DDL을 쓴다.

## 이 순서로 풀리지 않는 것

- 이 스키마의 함수를 쓰는 식 인덱스·가상 열·검사 제약: 함수가 테이블 뒤에 오므로 실패한다.
- `REF`로 서로 가리키는 형식: 불완전 형식(`CREATE TYPE 이름;`)이 먼저 있어야 한다. 스키마 DDL은 쓰지 않는다(순환은 끊는다).
- `ON PREBUILT TABLE` 구체화된 뷰: 그 테이블은 구체화된 뷰와 이름이 같아 테이블로 쓰지 않는다.
- 구체화된 뷰 로그(`MLOG$_…` 테이블)는 테이블로 쓰이고, 로그 자체(`CREATE MATERIALIZED VIEW LOG`)는 쓰지 않는다.
- DB 링크, Java 원본·클래스, 큐, 작업·스케줄러, 다른 스키마의 테이블에 건 이 스키마의 트리거(그 테이블의 DDL에 나온다)는 쓰지 않는다.
- 시퀀스 DDL은 원본의 `LAST_NUMBER`를 `START WITH`로 쓰므로(시퀀스의 DDL 탭과 같음, `DBMS_METADATA`와 같은 값) 새 시퀀스는 원본이 DDL을 만든 때의 값에서
  이어 간다. `KEEP`·`SCALE`(`EXTEND`)·`SESSION`도 원본대로 쓰고 `SHARD`는 쓰지 않는다([model-fixes.md](model-fixes.md) "Oracle 시퀀스 DDL의 START WITH",
  "Oracle 시퀀스 DDL의 KEEP·SCALE·SESSION").
- 사용자 머리(`CREATE USER` 뒤의 비밀번호 자리 주석)는 그대로는 실행되지 않는다(비밀번호를 쓰지 않는다). 개체 부분은 이미 있는 사용자에 실행한다.
- 개체 부분은 그 스키마의 사용자로, 또는 현재 스키마를 그 스키마로 둔 세션(`ALTER SESSION SET CURRENT_SCHEMA`)에서 실행한다. 테이블 DDL의
  트리거(`DBMS_METADATA`)는 `ON` 뒤의 테이블 이름을 만든 사람이 쓴 대로(스키마 없이) 두어, 다른 현재 스키마에서는 ORA-00942로 실패한다. 뷰 질의와
  PL/SQL 안의 이름도 스키마 없이 쓴 대로다. 스키마 DDL은 세션 설정을 바꾸는 문을 넣지 않는다.
- 데이터베이스 트리거(`ON DATABASE`)는 `ADMINISTER DATABASE TRIGGER` 권한이 있어야 만든다.
- 다른 사용자로 연결하면 동의어 목록(`ALL_SYNONYMS`)에 그 스키마의 동의어 가운데 대상이 이 DB에 있고 연결 사용자가 쓸 수 있는 것만 나온다. DB 링크
  너머의 동의어와 대상이 없는 동의어는 SYSTEM으로 연결해도 빠진다(서버의 `ALL_SYNONYMS` 정의). 그런 동의어는 Object Explorer에도 스키마 DDL에도
  나오지 않는다. 스키마 주인으로 연결하거나 연결의 공급자 속성 "DBA_* 뷰 항상 사용"을 켜면(`DBA_SYNONYMS`) 나온다(결함 572에서 확인, 고치지 않음).

## upstream 대비 변경점

upstream은 형식 명세, 테이블·뷰(이름 순서, 구체화된 뷰의 컨테이너 테이블 포함), 독립 루틴, 스키마 트리거, 시퀀스(IDENTITY 열의 시스템 시퀀스 포함)
순서로 썼고, 형식 본문·패키지·동의어는 쓰지 않았다. 뷰·구체화된 뷰는 개체의 정의 읽기가 아니라 `DBMS_METADATA`를 바로 불렀다. 한 개체를 읽지 못하면
스키마 DDL 전체가 오류였다. 동의어는 스크립트 개체가 아니어서 DDL 탭이 없었다.
동의어 목록은 동의어 뷰와 개체 뷰를 조인해 대상의 형식을 읽었다(메타데이터 세션에서 PUBLIC 동의어가 몇 분).
설정 "Read all synonyms"를 끄면 Java 클래스의 동의어에 형식과 링크가 없었다. Chromite에는 이 설정이 없다.

## 변경 이력

- 2026-12-20 스키마 DDL에 동의어, 형식 본문, 패키지 명세·본문, 구체화된 뷰를 넣고 빈 스키마에서 실행되는 순서로 씀(`ALL_DEPENDENCIES` 의존 순서,
  시퀀스를 테이블 앞에, 외래 키 순서). 구체화된 뷰의 컨테이너 테이블과 IDENTITY 열의 시스템 시퀀스를 쓰지 않음, 읽지 못한 개체와
  읽지 못한 의존·테이블 순서는 주석 한 줄(결함 553)
- 2026-12-20 시퀀스 DDL이 `START WITH <LAST_NUMBER>`를 씀, 옵션 없는 테이블 DDL도 외래 키를 따로 씀(결함 555): "이 순서로 풀리지 않는 것"의 시퀀스 줄과
  "옵션"을 고침
- 2026-12-20 시퀀스 DDL이 `KEEP`·`SCALE`(`EXTEND`)·`SESSION`을 씀(결함 557): "이 순서로 풀리지 않는 것"의 시퀀스 줄을 고침
- 2026-12-20 동의어를 스크립트 개체로 함: DDL 탭, View DDL, Script as ▸ CREATE, Generate SQL ▸ DDL, Agent의 DDL 도구가 그 DDL을 씀. 스키마 DDL은
  그 DDL을 불러 같은 글을 씀(결함 572)
- 2026-12-20 동의어 목록 질의가 대상의 형식을 개체 뷰 조인 대신 스칼라 부질의로 읽음: Public Synonyms가 메타데이터 세션의 옵티마이저 값에서 몇 분 걸리던 것을
  1초 남짓으로(결함 577, "동의어 목록 질의")
- 2026-12-20 동의어 대상의 형식으로 동의어가 가리킬 수 있는 개체의 형식을 먼저 고름: 본문이 있는 패키지·형식의 동의어가 형식 열에 본문을 보이고,
  이름이 같은 트리거가 있는 테이블의 동의어가 트리거로 링크되던 것을 고침(결함 583, "동의어 목록 질의")
- 2026-12-20 "모든 동의어 읽기" 설정의 새 이름("동의어 대상에 Java 클래스 표시")과 실제 효과를 적음(결함 587, "동의어 목록 질의")
- 2026-12-20 설정 "동의어 대상에 Java 클래스 표시"(`oracle.read.all.synonyms`)를 지움: 대상 형식 부질의가 Java 클래스와 패키지 본문을 빼지 않아,
  Java 클래스의 동의어도 늘 형식과 링크를 가짐. 저장된 값은 남지만 읽지 않음(작업 594, "동의어 목록 질의")
- 2026-12-20 테이블 트리거 캐시가 스키마 전체를 읽을 때 뷰의 트리거도 읽음. 전에는 그 뒤 뷰의 트리거 목록이 비어 뷰의 DDL에 `INSTEAD OF` 트리거가
  없었다. 뷰가 `OPTION_OBJECT_ALTER`를 받아 DDL 글 그대로(`CREATE OR REPLACE VIEW`와 트리거·권한·주석)를 줌. Schema Compare가 바뀐 뷰를 지우지 않고
  그 글로 바꿔 대상의 권한이 남는다(결함 603, [schema-compare.md](schema-compare.md) "뷰 바꾸기")
