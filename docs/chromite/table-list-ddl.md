# 여러 테이블·뷰의 DDL 순서

## 목적

테이블·뷰를 여러 개 골라 만든 DDL(Generate SQL ▸ DDL, Script as ▸ CREATE To, Copy Special ▸ DDL)을 빈 데이터베이스에서 그대로 실행하면 같은
개체가 만들어지게 한다. 전에는 테이블마다 그 테이블의 DDL 전체를 외래 키 순서로 써서, 테이블에 딸린 개체가 뒤에 만드는 테이블·뷰를 쓰면 실행되지
않았다. PostgreSQL 17에서 테이블 `t`, `t_log`, 뷰 `v_log`를 고르면 `t`의 DDL 안에 있는 다음이 `CREATE TABLE t_log`보다 앞에 나와
"relation … does not exist"로 실패했다.

- 규칙 `ON UPDATE TO t DO ALSO INSERT INTO t_log …`
- 제약 트리거 `CREATE CONSTRAINT TRIGGER … ON t FROM t_log …`
- 정책 `USING (id IN (SELECT t_id FROM t_log))`, `USING (id IN (SELECT t_id FROM v_log))`(뷰는 늘 테이블 뒤)
- 파티션을 함께 쓰면(Generate SQL의 파티션 옵션) 파티션의 정책도 같다

뷰는 고른 순서대로 써서, 다른 뷰를 읽는 뷰를 그 뷰보다 먼저 고르면(`v_a`가 `v_b`를 읽고 `v_a`, `v_b` 순서로 고름) `CREATE VIEW v_a`가
"relation … does not exist"로 실패했다. 구체화된 뷰도 같다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model` | `DBPScriptObject.OPTION_DDL_SKIP_ATTACHED_OBJECTS`, `OPTION_DDL_ONLY_ATTACHED_OBJECTS` | 테이블·뷰의 DDL 옵션: 딸린 개체(다른 개체를 이름으로 쓸 수 있고 그 개체의 다른 DDL이 기대지 않는 것)를 빼거나 그것만 쓴다. 두 옵션을 받는 개체는 `DBPScriptObjectExt2.supportsObjectDefinitionOption`으로 알린다 |
| `model` | `DBStructUtils.generateTableListDDL` | 여러 테이블·뷰의 DDL. 아래 "순서"대로 쓴다 |
| `model` | `DBStructUtils.addBatchDelimiter` | 여러 개체 글의 개체 사이의 배치 구분자 줄. 방언에 배치 구분자가 있을 때만 쓴다(아래 "배치 구분자") |
| `model.sql` | `SQLGeneratorDDL.generateSQL` | 테이블·뷰가 아닌 개체가 섞인 Generate SQL ▸ DDL. 배치 구분자가 있는 방언에서 개체 사이에 구분자 줄, 정의 뒤에 `;` 없음(아래 "배치 구분자") |
| `model` | `DBStructUtils.getViewsInCreateOrder` | 뷰의 순서. 뷰마다 그 뷰의 관리자가 `DBEObjectWithDependencies`이면 그 뷰에 기대는 개체를 묻고, 목록의 뷰가 읽는 목록의 뷰를 먼저 둔다(깊이 우선). 알려진 의존이 없으면 고른 순서 |
| `model` | `ModelMessages.struct_utils_object_ddl_attached_objects` | 딸린 개체 단락의 이름 줄(`-- s.t attached objects`, 한국어 `딸린 개체`). "추가 DDL 정보" 연결 옵션이 켜져 있을 때만 쓴다(다른 이름 줄과 같음) |
| `ext.postgresql` | `PostgreTableReal.supportsObjectDefinitionOption` | 테이블(파티션·외부 테이블 포함)·뷰·구체화된 뷰가 두 옵션을 받는다 |
| `ext.postgresql` | `PostgreTableManagerBase.addObjectExtraActions`, `getTableDDL` | 테이블의 딸린 개체는 트리거·규칙·정책이다. 빼기 옵션이면 셋을 빼고(`ENABLE ROW LEVEL SECURITY`는 남음), 그것만 쓰기 옵션이면 테이블 DDL이 쓰는 그대로(DDL 원본일 때만, PostgreSQL 옵션 `OPTION_DDL_SKIP_TRIGGERS`·`_RULES`·`_POLICIES`가 뺀 것 빼고) 셋과 DDL에 넣는 파티션의 것만 쓴다 |
| `ext.postgresql` | `PostgreViewBase.getObjectDefinitionText` | 뷰의 딸린 개체는 트리거와 규칙이다. 빼기 옵션이면 둘을 빼고, 그것만 쓰기 옵션이면 뷰 DDL이 쓰는 그대로 둘만 쓴다 |
| `ext.postgresql` | `PostgreViewManager.getDependentObjectsList` | 뷰·구체화된 뷰(`PostgreMViewManager`가 물려받음)에 기대는 개체: 질의(`_RETURN` 규칙)가 그 뷰를 읽는 뷰·구체화된 뷰. `pg_depend`에서 읽고(스키마 DDL과 같은 기준), 다른 스키마의 뷰도 찾는다 |
| `ext.mysql` | `MySQLViewManager.getDependentObjectsList`, `MySQLDataSource.supportsViewTableUsage` | MySQL·MariaDB 뷰에 기대는 개체: 질의가 그 뷰를 읽는 뷰(다른 DB의 뷰 포함). MySQL 8.0.13 이상은 `information_schema.VIEW_TABLE_USAGE`, MariaDB와 그보다 낮은 MySQL은 서버가 저장한 질의 글(`information_schema.VIEWS.VIEW_DEFINITION`)에서 읽는다 |
| `ext.mssql` | `SQLServerViewManager.getDependentObjectsList` | SQL Server 뷰에 기대는 개체: 같은 DB에서 질의가 그 뷰를 읽는 뷰. `sys.sql_expression_dependencies`에서 읽는다(Dependencies 폴더와 같은 카탈로그). 스키마 DDL(`SQLServerSchema.getObjectDefinitionText`)도 이 순서를 따른다 |
| `ext.mssql` | `SQLServerGenericViewManager.getDependentObjectsList` | 일반(generic) SQL Server 모델(SQL Server jTDS 드라이버)의 뷰에 기대는 개체. 위와 같은 카탈로그와 조건이고, 이 모델의 뷰에는 개체 id가 없어 `OBJECT_ID('DB.스키마.뷰')`로 묻는다. 같은 모델의 Sybase 연결은 알리지 않는다(고른 순서) |
| `ext.mssql` | `SQLServerSchema.getObjectDefinitionText` | SQL Server 스키마 DDL. 아래 "SQL Server 스키마 DDL" |

## 순서

1. 외래 키가 없는 테이블, 그다음 외래 키 순서의 테이블(전과 같음).
2. 서로 참조하는 테이블: 외래 키를 뺀 DDL, 그다음 외래 키(전과 같음).
3. 뷰: 뷰마다 그 뷰가 읽는 목록의 뷰 뒤. 그런 의존이 없으면 고른 순서(전과 같음).
4. 딸린 개체: 위에서 쓴 순서대로 테이블·뷰마다 그것만 쓰기 옵션의 DDL. 없으면 그 테이블·뷰는 이 단락에 나오지 않는다.

딸린 개체 단락은 개체를 둘 이상 골랐을 때만 따로 쓴다. 하나만 고르면 그 개체의 DDL 전체가 전과 같이 나온다.

## SQL Server 스키마 DDL

스키마의 DDL 탭과 Generate SQL ▸ DDL은 스키마의 테이블을 위 순서로 쓰고(`DBStructUtils.generateTableListDDL`), 뷰는 하나씩 같은 경로로 쓴다.
스키마의 다른 개체, 개체 순서와 배치 구분은 [mssql-schema-ddl.md](mssql-schema-ddl.md)에 있다.

## 배치 구분자

배치 구분자가 있는 방언(`SQLDialect.getBatchDelimiters`가 비지 않음: SQL Server, Sybase, 같은 방언을 쓰는 일반 SQL Server 모델·Babelfish·Fabric)에서는
여러 개체의 DDL 글에서 개체마다 배치 하나다. 두 번째 개체부터 그 앞에, 앞 개체의 마지막 문장 바로 다음 줄에 구분자 줄(`GO`)을 쓴다
(`DBStructUtils.addBatchDelimiter`). 첫 개체 앞과 마지막 개체 뒤에는 쓰지 않는다. 개체의 글 뒤에는 문장 구분자(`;`)를 붙이지 않는다. 배치 구분자가
없는 방언의 글은 바이트까지 전과 같다.

| 선택 | 글을 잇는 곳 |
|---|---|
| 테이블·뷰만 | `DBStructUtils.generateTableListDDL`: 테이블, 순환 참조 테이블과 그 외래 키 단락, 뷰, 딸린 개체 단락마다 앞에 구분자 줄. `addDDLLine`은 이 방언에서 `;`를 붙이지 않는다 |
| 그 밖(스키마 여럿, 루틴·트리거, 테이블과 루틴을 함께) | `SQLGeneratorDDL.generateSQL`: 개체마다 앞에 구분자 줄, 정의(와 확장 정의) 뒤에 `;`를 붙이지 않는다 |

- **까닭.** SQL Server에서 `CREATE SCHEMA`·`VIEW`·`PROCEDURE`·`FUNCTION`·`TRIGGER`는 배치의 첫 문이어야 하고 모듈 본문은 배치 끝까지다. 전에는 여러
  개체의 글 전체가 한 배치여서 쿼리 창에서 F5로 실행하면 실패했다: 테이블과 뷰는 첫 뷰에서 111("'CREATE VIEW' must be the first statement in a query
  batch"), 테이블·함수·뷰·프로시저·트리거를 함께 고르면 첫 함수에서 111, 스키마 둘은 앞 스키마의 마지막 트리거 배치가 다음 `CREATE SCHEMA`를 삼켜 156.
- **모듈 뒤의 `;`.** 생성기는 `;`로 끝나지 않는 정의 뒤에 `;`를 붙였다. 모듈 본문은 배치 끝까지라 서버가 그 `;`를 본문으로 저장했다(스키마 DDL의 마지막
  트리거 `… END` → 실행 뒤 `… END;`). 쿼리 창은 배치 끝의 `;`를 보내지 않을 때도 있지만(본문이 블록이 아닌 모듈), 글을 다른 도구에서 실행하면 늘
  저장된다. 배치마다 개체 하나이고 구분자 줄이 배치를 끝내므로 `;`는 필요 없다. 정의가 원래 `;`로 끝나면(서버가 저장한 본문의 `;`) 그대로 둔다.
- **모든 개체 사이에.** 공용 경로는 개체의 종류가 배치 첫 문이어야 하는지 모르고, 방언은 배치 구분자만 알린다. SSMS의 스크립트 생성처럼 개체마다 배치를
  나누면 테이블에도 해가 없다(외래 키는 앞 배치에서 만든 테이블을 가리킨다).
- **방언의 능력으로.** 방언 id를 보지 않는다. 배치 구분자는 쿼리 창이 스크립트를 배치로 나누는 그 값이다([swing-query-commands.md](swing-query-commands.md)).
  개체 하나의 글(DDL 탭, View DDL, Script as ▸ CREATE, Agent DDL 도구)에는 구분자 줄이 없고, 모듈 뒤의 `;`만 빠진다. 쿼리 창으로 여는 글은 앞에
  `USE`와 `GO`, 뒤에 `GO`가 붙는다.
- **SQL Server 스키마 DDL도 같은 경로.** 스키마 DDL은 테이블 목록을 이 경로로 쓰므로 테이블마다 배치가 나뉜다([mssql-schema-ddl.md](mssql-schema-ddl.md) "순서").
  뷰는 하나씩 이 경로를 지나므로 그 글에는 구분자가 없고, 스키마 DDL이 개체 사이에 자기 구분자를 쓴다. 스키마 여럿을 고르면 생성기가 스키마 사이에 쓴다.
- **Altibase 계열은 해당 없음.** 방언에 배치 구분자가 없고 뷰·루틴이 배치 첫 문일 필요가 없다. 스크립트는 문장 구분자와 블록 규칙으로 나뉜다
  ([altibase.md](altibase.md) "저장 루틴의 문장 나누기").

**확인 (2026-12-20, 작업 590, 앞뒤 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트, SQL Server 2022):** 글의 DB 이름만 바꿔 빈 DB에서 F5로 실행.
원본의 모듈은 본문 끝에 `;`가 없게 만들었다(블록 본문의 트리거 하나, 본문이 `;`로 끝나는 프로시저 하나 포함).

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 테이블 둘(외래 키)과 뷰 셋(설명이 있는 뷰, 뷰를 읽는 뷰, 함수를 부르는 뷰) | 111, 아무것도 만들어지지 않음 | 오류 0 |
| 스키마 둘(테이블·뷰·함수·프로시저·트리거, 다른 스키마를 읽는 뷰) | 156, 둘째 스키마와 첫 스키마의 트리거가 없음 | 오류 0, 개체 13개 |
| 테이블 둘, 함수, 뷰 둘, 프로시저 둘, 트리거 | 111, 아무것도 만들어지지 않음 | 오류 0 |
| 스키마 하나씩 둘 | 오류 0, 마지막 트리거 본문에 `;`가 붙어 저장됨 | 오류 0, 개체 13개 |

- 고친 뒤 모든 경우에서 `sys.sql_modules`의 본문과 열, 뷰 설명이 원본과 같다(본문 끝에 `;`가 더 붙은 모듈 없음).
- 개체 하나의 DDL 탭: 프로시저·트리거 글 끝의 `;`가 빠짐(본문이 `;`로 끝나는 프로시저는 그대로), 테이블·뷰 글은 같음.
- PostgreSQL 17(여러 개체, Full DDL, 스키마 하나·둘, 섞인 선택, DDL 탭, Agent 글 10개)과 MariaDB 11(6개)의 글은 전과 SHA-256이 같다.

## 설계 결정과 이유

- **외래 키처럼 옵션 두 개로.** 이 경로는 이미 서로 참조하는 테이블의 외래 키를 `OPTION_DDL_SKIP_FOREIGN_KEYS`·`OPTION_DDL_ONLY_FOREIGN_KEYS`로 떼어
  뒤에 쓴다. 딸린 개체도 같은 모양(빼기·그것만 쓰기, 개체가 받는지 묻기)으로 떼어, 공용 경로에 드라이버별 분기를 두지 않는다. 받지 않는 개체의 DDL은
  전과 같다.
- **모든 테이블과 뷰 뒤에.** 딸린 개체는 고른 어느 테이블·뷰든 쓸 수 있고, 그 개체의 다른 DDL이나 다른 테이블·뷰는 딸린 개체에 기대지 않는다. 정책이
  뷰를 읽을 수 있고 뷰는 테이블 뒤에 쓰므로 뷰 뒤에 둔다. 뷰의 규칙도 같은 까닭으로 함께 뒤로 간다(다른 뷰를 쓰는 뷰 규칙).
- **뷰 순서는 관리자가 아는 의존으로.** 모델에는 개체에 기대는 개체를 묻는 관리자 인터페이스 `DBEObjectWithDependencies`(열 삭제 확인이
  쓰는 것)가 이미 있다. 새 인터페이스를 만들지 않고 뷰의 관리자가 이것을 구현해 "이 뷰를 읽는 뷰"를 알린다. 공용 경로는 드라이버를 모르고, 목록
  안의 의존만 본다. 뷰가 둘 이상일 때만 묻는다(뷰 하나면 질의도 없음). 깊이 우선으로 읽히는 뷰를 먼저 쓰므로, 고른 순서에서 늦게 나온 뷰가
  그것을 읽는 첫 뷰 바로 앞으로 오고 나머지는 고른 순서다. 의존을 읽지 못하면 경고를 남기고 고른 순서로 쓴다. 딸린 개체 단락도 바뀐 뷰
  순서를 따른다.
- **`_RETURN` 규칙만.** PostgreSQL에서 뷰의 질의는 `_RETURN` 규칙이고, 서버는 그 규칙이 읽는 관계를 `pg_depend`에 기록한다. 뷰의 다른 규칙과
  트리거는 딸린 개체로 모든 테이블·뷰 뒤에 오므로 순서에 넣지 않는다. 스키마 DDL(`PostgreSchema.getViewsAndRoutinesInCreateOrder`)과 같은 기준이다.
  목록 밖의 뷰를 거쳐 읽는 경우(목록의 `v_a`가 목록 밖 `v_x`를, `v_x`가 목록의 `v_b`를 읽음)는 보지 않는다. 그 스크립트는 `v_x`가 없으면 어차피
  실패하고, 있으면 `v_b`도 이미 있다.
- **MySQL은 `VIEW_TABLE_USAGE`, MariaDB는 저장된 질의 글.** MySQL 8.0.13부터 서버가 뷰가 읽는 테이블·뷰를 `VIEW_TABLE_USAGE`에 기록한다. MariaDB(11.8 포함)와
  그보다 낮은 MySQL에는 뷰 의존을 기록한 곳이 없다. 그 서버들은 뷰를 만들 때 질의를 정규화해 저장하고(`VIEWS.VIEW_DEFINITION`), 질의가 읽는 테이블·뷰를
  모두 `` `DB`.`이름` ``(정확히 두 부분)으로 쓴다(`v_c`처럼 DB 없이 써도). 그래서 그 글에 이 두 부분이 있는 뷰를 그 뷰를 읽는 뷰로 본다. 문자열 상수
  안은 보지 않고, 점으로 이어진 세 부분(MySQL의 `` `DB`.`별칭`.`열` ``)은 테이블이 아니다. 별칭이 DB 이름과 같고 열이 뷰 이름과 같은 두 부분
  `` `별칭`.`열` ``만 잘못 맞을 수 있다(그러면 그 뷰가 앞으로 옮겨질 뿐이다). 서버의 `LOCATE`로 후보를 거르고, 이름은 대소문자 없이 비교한다.
  저장된 글을 읽을 권한이 없으면 글이 비어 의존이 없고 고른 순서다.
- **SQL Server는 `sys.sql_expression_dependencies`.** 서버는 뷰가 읽는 개체를 이름으로 기록하고, 읽히는 개체의 `referenced_id`를 물을 때 채운다.
  스키마 없이 쓴 이름(`FROM v_c`)도, 읽히는 뷰를 지우고 다시 만든 뒤에도 채워진다(SQL Server 2022에서 확인). 이 카탈로그는 DB마다 있어서 다른 DB의
  뷰가 이 뷰를 읽는 것은 보지 않는다(다른 DB의 뷰는 그 DB의 스크립트에 따로 나온다). 다른 스키마의 뷰는 찾는다.
- **하나만 고르면 그대로.** 개체 하나의 DDL에는 그 개체 말고 만들 것이 없어 떼어도 실행 결과가 같다. DDL 탭, View DDL, Agent의 DDL 도구,
  테이블 하나를 고른 Generate SQL은 전과 같은 글을 보인다.
- **PostgreSQL 옵션을 그대로 따른다.** 스키마 DDL([postgresql-schema-ddl.md](postgresql-schema-ddl.md))은 테이블 목록을 이 경로로 쓰면서 트리거·규칙·
  정책을 PostgreSQL 옵션으로 빼고 루틴 뒤에 따로 쓴다. 그것만 쓰기 옵션도 그 옵션이 뺀 것을 쓰지 않으므로 딸린 개체 단락이 비고, 스키마 DDL은 전과 같다.
  스키마 DDL의 뷰는 하나씩 이 경로를 지나므로 떼지 않는다.
- **단락이 빈 개체는 이름 줄도 없다.** 딸린 개체 글은 개체의 `getObjectDefinitionText`로 직접 읽는다. `DBStructUtils.getTableDDL`은 빈 글이면 테이블
  관리자로 DDL 전체를 다시 만들기 때문이다.

## 다른 드라이버

- 다른 드라이버는 두 옵션을 받지 않아 글이 바이트까지 전과 같다.
- 뷰 순서는 뷰 관리자가 `DBEObjectWithDependencies`인 드라이버만 바뀐다: PostgreSQL 계열(`PostgreViewManager`), MySQL·MariaDB와 그 관리자를 쓰는
  드라이버(`MySQLViewManager`), SQL Server(`SQLServerViewManager`, 스키마 DDL `SQLServerSchema`도 이 경로로 뷰를 쓴다)와 일반 SQL Server 모델
  (`SQLServerGenericViewManager`, SQL Server에서만). 다른 드라이버의 뷰는 전처럼
  고른 순서다. 그 드라이버도 뷰 관리자가 이 인터페이스로 그 뷰를 읽는 뷰를 알리면 공용 경로를 고치지 않고 같은 순서가 된다.
- MySQL·MariaDB(`SHOW CREATE TABLE`)와 SQL Server(테이블 관리자)의 테이블 DDL에는 트리거가 없다. 트리거는 Triggers 폴더의 개체로 따로 고른다.
  그 트리거를 함께 고른 Generate SQL은 테이블·뷰만 고른 경우가 아니어서 개체마다 정의를 쓴다(`SQLGeneratorDDL`).
- Oracle 테이블 DDL(`DBMS_METADATA`)은 트리거를 함께 쓴다. Oracle은 본문의 이름을 만들 때 확인하지 않고 트리거를 "컴파일 오류와 함께" 만든 뒤 처음 쓸 때
  다시 컴파일하므로, 뒤에 만드는 테이블을 쓰는 트리거도 스크립트를 멈추지 않는다. 그래서 옵션을 받게 하지 않았다. Oracle 스키마 DDL도 테이블 트리거를
  테이블 DDL 안에 두고, 뒤에 만드는 패키지를 부르는 트리거가 컴파일 오류와 함께 만들어진 뒤 다시 컴파일하면 유효해지는 것을 Oracle 23에서 확인했다
  ([oracle-schema-ddl.md](oracle-schema-ddl.md)).

## upstream 대비 변경점

upstream은 테이블마다 그 DDL 전체(트리거·규칙·정책 포함)를 외래 키 순서로 썼다. 딸린 개체 옵션과 끝의 단락은 Chromite에서 넣었다.
뷰는 고른 순서로 썼다(`TODO: find view dependencies`). 뷰 의존 순서와 PostgreSQL·MySQL·SQL Server 뷰 관리자의 `DBEObjectWithDependencies`는
Chromite에서 넣었다. upstream의 SQL Server 스키마 DDL은 dbo 같은 모든 DB에 있는 스키마에도 `CREATE SCHEMA`를 썼다.

## 변경 이력

- 2026-12-20 딸린 개체(PostgreSQL 트리거·규칙·정책)를 모든 테이블·뷰 뒤에 씀: 옵션 `OPTION_DDL_SKIP_ATTACHED_OBJECTS`·`OPTION_DDL_ONLY_ATTACHED_OBJECTS`,
  PostgreSQL 테이블·뷰가 받음(결함 529)
- 2026-12-20 뷰를 그 뷰가 읽는 목록의 뷰 뒤에 씀: `DBStructUtils.getViewsInCreateOrder`, PostgreSQL 뷰·구체화된 뷰 관리자가
  `DBEObjectWithDependencies`로 그 뷰를 읽는 뷰를 알림(결함 531)
- 2026-12-20 MySQL·MariaDB와 SQL Server 뷰 관리자도 그 뷰를 읽는 뷰를 알림: MySQL 8.0.13 이상 `VIEW_TABLE_USAGE`, MariaDB와 낮은 MySQL은 저장된 질의 글,
  SQL Server `sys.sql_expression_dependencies`. SQL Server 스키마 DDL도 뷰를 읽는 뷰 뒤에 씀(결함 533)
- 2026-12-20 SQL Server 스키마 DDL이 모든 DB에 있는 스키마(dbo, guest, 고정 역할의 스키마)에는 `CREATE SCHEMA`를 쓰지 않음. 일반 SQL Server
  모델의 뷰 관리자도 그 뷰를 읽는 뷰를 알림(결함 536)
- 2026-12-20 SQL Server 스키마 DDL의 별칭 형식 열이 `스키마.형식`, `COLLATE` 없음(결함 539)
- 2026-12-20 SQL Server 스키마 DDL 단락을 [mssql-schema-ddl.md](mssql-schema-ddl.md)로 옮김: 스키마의 모든 개체를 씀(결함 552)
- 2026-12-20 Oracle 테이블 트리거가 뒤에 만드는 패키지를 불러도 스키마 DDL이 실행되는 것을 확인(결함 553, [oracle-schema-ddl.md](oracle-schema-ddl.md))
- 2026-12-20 배치 구분자가 있는 방언(SQL Server)에서 여러 개체 글의 개체 사이에 `GO`, 개체 글 뒤에 `;` 없음: `DBStructUtils.addBatchDelimiter`,
  `generateTableListDDL`, `addDDLLine`, `SQLGeneratorDDL.generateSQL`(작업 590, 위 "배치 구분자"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  SQL Server·Sybase의 Generate SQL ▸ DDL(여러 개체, 스키마 여럿), SQL Server 스키마 DDL과 모듈·뷰의 DDL 탭·View DDL·Script as ▸ CREATE·Agent DDL 도구 글
- 2026-12-27 버전 뒤에 글이 없는 MySQL 8.0(`8.0.36`)을 `8.0.3`으로 읽어 `VIEW_TABLE_USAGE`를 쓰지 않던 것을 고침(작업 938, `chromite/task-938-mariadb-lock-wait`). 회귀 테스트는 실행하지 않았다.
