# PostgreSQL 스키마 DDL의 실행 순서

## 목적

PostgreSQL 계열 스키마의 DDL(안의 개체 포함: Generate SQL ▸ DDL의 전체 DDL, Agent의 DDL 도구)을 빈 데이터베이스에서 그대로 실행하면 같은 스키마가
만들어지게 한다. 전에는 PostgreSQL 17에서 다음 때문에 실행되지 않았다.

- 독립 복합 형식(`CREATE TYPE … AS (…)`)을 쓰지 않아 그 형식을 쓰는 테이블이 만들어지지 않았다.
- 테이블 DDL 안의 트리거가 루틴보다 앞에 있어 `CREATE TRIGGER`가 "function … does not exist"로 실패했다.
- 범위 형식은 콜레이션이 있을 때만, 그것도 `SUBTYPE` 없이 썼다. 다중 범위 형식은 "DDL is not supported" 주석, 서버가 범위와 함께 만드는 생성자
  함수(`LANGUAGE internal`)는 `CREATE OR REPLACE FUNCTION`으로 나왔다.
- serial 열의 시퀀스를 따로 만들어, 테이블의 serial 열이 이름이 겹치지 않는 둘째 시퀀스(`…_seq1`)를 만들었다.
- 시퀀스 다음 첫 테이블의 이름 주석이 앞 문과 한 줄에 붙었다(`…';-- s.p definition`).
- 읽지 못한 집계 함수는 여러 줄 오류 글을 주석으로 쓰고 그 끝 주석 안에 `;`를 붙였다.
- 이름이 같고 인자 형식이 다른 집계 함수(오버로드)는 이름으로 찾아 둘 다 읽지 못했다("more than one function named"). DDL 탭, View DDL,
  Generate SQL ▸ DDL에도 정의 대신 오류 주석이 나왔다.
- 집계 함수의 글 `INITCOND`에 따옴표가 있으면 문자열이 거기서 끝나 DDL이 실행되지 않았다. `INITCOND ''`(빈 글)는 빠져 NULL에서 시작하는 집계
  함수가 만들어졌고, `MINITCOND`는 아예 쓰지 않았다.
- 규칙이 그 테이블 DDL 안에 있어, 뒤에 만드는 테이블이나 함수를 쓰는 규칙(`ON UPDATE TO t DO ALSO INSERT INTO t_log …`)이 실패했다. 뷰의 규칙은
  스키마 DDL에 아예 없었고, 다른 뷰를 읽는 뷰 규칙은 뷰 순서를 거꾸로 만들어 그 뷰가 실패했다.
- 행 수준 보안 정책도 그 테이블 DDL 안에 있어, 뒤에 만드는 테이블·뷰나 함수를 쓰는 정책(`USING (team IN (SELECT … FROM s.z_team))`,
  `WITH CHECK (s.f(id))`)이 실패했다.
- 윈도 함수의 DDL과 스크립트가 개체 형식을 `WINDOW`로 써서(`-- DROP WINDOW`, `COMMENT ON WINDOW`, `ALTER WINDOW … OWNER TO`, Script as ▸ DROP의
  `DROP WINDOW`) 실행되지 않았다.

같은 일로 고친 개체 DDL:

- 함수 정의를 주지 않는 서버와 새 루틴에서 앱이 쓰는 선언의 `SET`은 값을 그대로 따옴표 안에 넣었다. 따옴표·역슬래시가 든 값은 DDL이 깨지고,
  단위가 붙은 값(`1d`)은 숫자로 보아 따옴표 없이 썼으며, 여러 스키마의 `search_path`는 이름 하나가 되었다.
- 기본 형식(`CREATE TYPE … (INPUT = …)`)의 `DEFAULT`를 따옴표 없이, `ALIGNMENT`를 바이트 수로(`char`이면 빼서 기본 `int4`가 됨), `STORAGE`를
  속성 이름(`any`, `secondary`, `compressed`)으로, `CATEGORY`를 따옴표 없는 글자(소문자가 됨)로 써서 실행되지 않거나 다른 형식이 만들어졌다.
- Dependencies 탭의 Type 열이 함수·집계 함수·윈도 함수도 "Procedure"였다.
- 뷰의 DDL 탭, View DDL, Generate SQL ▸ DDL에 뷰의 규칙이 없었다(스키마 DDL에만 있었다).
- PostgreSQL 11부터 윈도 함수의 속성 Window가 false였고, 앱이 쓰는 선언에 `WINDOW`가 빠졌다. KingbaseES 윈도 함수도 개체 형식을 `WINDOW`로 썼다.
- INSTEAD OF 트리거가 있는 뷰의 Modify 스크립트가 뷰 문 뒤에 `create trigger`를 다시 써서 "already exists"로 실패했다.
- 함수 정의를 주지 않는 서버의 선언이 본문(`prosrc`)을 `AS $$` 다음 줄에 탭을 붙여 쓰고 줄을 바꿔 `$$`로 닫았다. `LANGUAGE internal`·`c` 함수는
  본문이 심볼 이름이라 실행되지 않았고("there is no built-in function named"), C 함수는 목적 파일(`probin`)이 빠졌으며, `$$`가 든 본문은 선언이
  깨졌고, 다른 본문은 앞뒤에 빈칸이 붙은 다른 본문이 되었다. KingbaseES 선언도 같은 꼴이었다.
- 11 전 버전에서 프로시저를 지원한다고 하는 서버 형식(GaussDB, Redshift)에서 집계 함수와 윈도 함수의 종류가 Function이 되어, 집계 함수의
  `-- DROP`·`COMMENT ON`·`ALTER … OWNER TO`가 `FUNCTION`으로 나왔다.
- 시퀀스 DDL(DDL 탭, Generate SQL ▸ DDL, 스키마 DDL)에 `AS 형식`이 없어 `AS integer`·`AS smallint` 시퀀스가 bigint로 만들어졌다. 증분과 START는
  0 이상일 때만, MINVALUE·MAXVALUE는 부호만 보고 써서, 내림차순 시퀀스가 오름차순으로, 음수 MINVALUE가 1로 만들어졌고 음수 MINVALUE에 START 0인
  시퀀스는 "START value (0) cannot be less than MINVALUE (1)"로 실패했다. identity 열의 옵션(`GENERATED … AS IDENTITY(…)`)도 같았다.
- 열이 소유하되 만들지 않는 시퀀스(`ALTER SEQUENCE … OWNED BY`로 이름이 다른 열에 묶은 것, 테이블 이름을 바꾼 serial 열의 시퀀스, 기본값으로 쓰지 않는
  열에 묶은 것)의 소유가 테이블 DDL, Generate SQL ▸ DDL, 스키마 DDL 어디에도 없어 다시 만들면 주인 없는 시퀀스가 되었다. 그 테이블을 지워도 시퀀스가
  남는다.
- 열을 serial로 쓸지 기본값 글의 모양(`nextval(`로 시작하고 `<테이블>_<열>_seq`를 품음)만 보고 정했다. 주인 없는 시퀀스, 다른 열이 소유한 시퀀스,
  이름만 비슷한 시퀀스(`…_seq2`)를 쓰는 열도 `serial4`로 써서, 스키마 DDL은 그 시퀀스를 따로 만들고 열은 둘째 시퀀스(`…_seq1`, `…_seq`)를 만들어
  기본값이 그쪽으로 바뀌었다. NOT NULL을 뗀 serial 열은 `serial4 NULL`이 되어 "conflicting NULL/NOT NULL declarations"로 실패했다. serial 열이
  소유한 다른 시퀀스는 그 열이 만드는 것으로 보아 어느 DDL에도 쓰지 않았다. 시퀀스의 옵션(형식, START, INCREMENT, MINVALUE·MAXVALUE, CACHE,
  CYCLE)을 바꾼 serial 열은 `serial4`만 써서 옵션을 잃었다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreSchema.getObjectDefinitionText` | 안의 개체를 포함한 스키마 DDL. 아래 "순서"대로 쓴다 |
| `ext.postgresql` | `PostgreSchema.getDataTypesInCreateOrder` | 쓸 형식과 그 순서. 서버가 다른 개체와 함께 만드는 형식을 빼고, 형식마다 그 형식이 쓰는 이 스키마의 형식 뒤에 둔다 |
| `ext.postgresql` | `PostgreSchema.getViewsAndRoutinesInCreateOrder` | 뷰(구체화된 뷰 포함)와 루틴의 순서. `pg_depend`에서 이 스키마의 뷰·루틴 사이 의존을 읽어 쓰이는 쪽을 먼저 둔다. 서버가 범위·다중 범위 형식과 함께 만드는 생성자(`pg_depend.deptype = 'i'`)를 뺀다 |
| `ext.postgresql` | `PostgreDataType.isMadeWithAnotherObject` | 배열 형식, 관계(테이블·뷰 등)의 행 형식(`pg_class.relkind`가 `c`가 아닌 복합 형식), 다중 범위 형식 |
| `ext.postgresql` | `PostgreDataType.getTypesUsed` | 도메인의 기본 형식, 복합 형식의 멤버 형식, 범위 형식의 하위 형식. 배열은 그 원소 형식으로 본다 |
| `ext.postgresql` | `PostgreDataType.getObjectDefinitionText`(범위) | `pg_range`를 읽어 `SUBTYPE`, 기본이 아닌 `SUBTYPE_OPCLASS`·`COLLATION`, `CANONICAL`, `SUBTYPE_DIFF`, PostgreSQL 14부터 `MULTIRANGE_TYPE_NAME`을 쓴다 |
| `ext.postgresql` | `PostgreTableManagerBase.addTriggerActions`, `OPTION_DDL_SKIP_TRIGGERS` | 테이블 DDL의 트리거 부분. 스키마 DDL은 이 옵션으로 테이블 DDL에서 트리거를 빼고, 루틴 뒤에 같은 메서드로 쓴다 |
| `ext.postgresql` | `PostgreTableManagerBase.addRuleActions`, `OPTION_DDL_SKIP_RULES` | 테이블·뷰 DDL의 규칙 부분(이름 주석 `Table Rules`, 뷰는 `View Rules`). 스키마 DDL은 이 옵션으로 테이블·뷰 DDL에서 규칙을 빼고, 트리거 뒤에 같은 메서드로 쓴다 |
| `ext.postgresql` | `PostgreViewBase.getObjectDefinitionText` | 뷰 DDL: 뷰 문, 설명, 트리거(`OPTION_DDL_SKIP_TRIGGERS`가 없을 때), 규칙(DDL 원본일 때만, `addRuleActions`), 권한 |
| `ext.postgresql` | `PostgreViewManager.createOrReplaceViewQuery` | 뷰를 만들거나 바꾸는 문(새 뷰, Modify). 뷰의 정의를 `OPTION_DDL_SKIP_TRIGGERS`로 읽어 뷰 문만 쓴다 |
| `ext.postgresql` | `PostgreTableManagerBase.addPolicyActions`, `OPTION_DDL_SKIP_POLICIES` | 테이블 DDL의 정책 부분. 스키마 DDL은 이 옵션으로 테이블 DDL에서 정책을 빼고, 규칙 뒤에 같은 메서드로 쓴다. `ENABLE ROW LEVEL SECURITY`는 테이블 DDL에 남는다 |
| `ext.postgresql` | `PostgreProcedureKind.getKeyword`, `PostgreProcedure.getProcedureTypeName` | SQL 문이 루틴을 부르는 개체 형식: 함수·윈도 함수 `FUNCTION`, 프로시저 `PROCEDURE`, 집계 함수 `AGGREGATE`. 종류의 이름(`Window` 등)은 화면에만 쓴다. KingbaseES(`ext.kingbase`의 `KingbaseProcedure.getProcedureTypeName`)도 같다 |
| `ext.postgresql` | `PostgreProcedure.isWindow` | 윈도 함수 표시(속성 Window, 선언의 `WINDOW`). PostgreSQL 11 전에는 `proiswindow`, 11부터는 `prokind = 'w'`. KingbaseES(`ext.kingbase`의 `KingbaseProcedure`)도 `prokind = 'w'`이면 윈도 함수다 |
| `ext.postgresql` | `PostgreProcedure.appendConfigurationInSQL` | 앱이 쓰는 선언(`generateFunctionDeclaration`)의 `SET` 절. KingbaseES 선언(`KingbaseProcedure`)도 이 메서드를 쓴다 |
| `ext.postgresql` | `PostgreProcedure.appendBodyInSQL`, `getBodyQuote` | 앱이 쓰는 선언의 `AS` 절: C 함수의 `probin`을 문자열 리터럴로, 본문(`prosrc`)을 그대로 본문에 없는 달러 인용(`$function$`, 프로시저 `$procedure$`) 안에. KingbaseES 선언(`KingbaseProcedure`)도 이 메서드를 쓴다 |
| `ext.postgresql` | `PostgreDataType`(도메인·기본 형식) | `DEFAULT`는 `getDefaultValueInSQL`, 기본 형식의 `ALIGNMENT`·`STORAGE`·`CATEGORY`는 `CREATE TYPE`이 받는 낱말로 쓴다 |
| `ext.postgresql` | `PostgreSequence.getObjectDefinitionText`, `getSequenceBody` | 시퀀스 DDL: bigint가 아니면 `AS 형식`, 그다음 증분, MINVALUE·MAXVALUE(형식과 방향의 기본값이면 `NO …`), START, CACHE, CYCLE. identity 열의 옵션은 `AS` 없이 `getSequenceBody`만 쓴다. 형식은 `pg_sequences.data_type`(10부터)에서 읽어 속성 Data Type(읽기 전용)으로 보인다 |
| `ext.postgresql` | `PostgreSequence.getIdentityOf` | identity·serial 열이 만드는 시퀀스: identity 열의 시퀀스(`deptype = 'i'`)와, 소유한 열이 이 시퀀스로 serial로 읽히는(`getSerialSequenceId`) 시퀀스. 스키마 DDL은 이 시퀀스를 따로 쓰지 않는다 |
| `ext.postgresql` | `PostgreSchema.TableCache`(열 질의의 `serial_seq`), `PostgreAttribute.getSerialSequenceId` | 열을 serial(`serial4`, `bigserial`, `smallserial`)로 읽는 판단과 그 시퀀스. 아래 "serial로 읽는 열" |
| `ext.postgresql` | `PostgreServerExtension.supportsSerialSequenceCatalog` | 위 판단을 카탈로그로 하는 서버 형식. 기본 거짓(`PostgreServerExtensionBase`), `PostgreServerPostgreSQL`만 참 |
| `ext.postgresql` | `PostgreSequence.getSequencesOwnedBy`, `PostgreTableManagerBase.addObjectExtraActions` | 테이블의 열이 소유하되 만들지 않는 시퀀스(`pg_depend.deptype = 'a'`, `getIdentityOf`가 없음)와 그 열. 테이블 DDL이 열 저장 방식 뒤에 `ALTER SEQUENCE … OWNED BY 테이블.열`로 쓴다(이름 주석 `Owned sequences`, DDL 원본일 때만) |
| `ext.postgresql` | `PostgreProcedure` | 집계 함수의 정의: `pg_aggregate`를 집계 함수의 OID로 읽는다. 행이 없으면 다른 루틴처럼 새로 고치라는 오류(`PostgreUtils.makeDefinitionNotFoundError`). 읽지 못한 집계 함수: 읽기 오류 한 줄 주석(`SQLDatabasePersistActionComment.makeReadErrorComment`), 뒤 구분자는 `SQLUtils.getStatementEnd`. 초기값 `INITCOND`·`MINITCOND`는 `getInitialConditionInSQL` |
| `ext.kingbase` | `KingbaseProcedure` | KingbaseES 집계 함수의 정의: `sys_aggregate`를 OID로 읽고, 행이 없으면 같은 오류. `INITCOND`는 `PostgreProcedure.getInitialConditionInSQL`. 읽지 못한 집계 함수의 주석과 뒤 구분자는 `PostgreProcedure.makeAggregateReadErrorComment`·`getDefinitionEnd` |
| `ext.postgresql` | `PostgreMetaModel.getProcedureDDL` | 일반(Generic) 드라이버 "PostgreSQL (Old)" 연결의 루틴 정의. PostgreSQL JDBC 드라이버가 루틴의 specific name에 쓰는 OID(`이름_OID`)로 읽는다 |
| `ext.postgresql` | `PostgreDependency` | Dependencies 폴더 항목. 루틴(형식 `p`)은 OID로 찾아 Target Object로 두고, 이름은 탐색기처럼 인자 형식을 붙여(`getOverloadedName`), 아이콘은 그 루틴의 것(함수·프로시저), Type 열은 그 루틴의 종류(Function, Procedure, Aggregate, Window)로 보인다. 규칙(`R`)은 일반 의존 아이콘 |
| `ext.postgresql` | `PostgreTableReal.supportsObjectDefinitionOption`, `PostgreTableManagerBase.getTableDDL`, `PostgreViewBase.getObjectDefinitionText` | 여러 테이블·뷰의 DDL(`DBStructUtils.generateTableListDDL`)이 쓰는 딸린 개체 옵션(`DBPScriptObject.OPTION_DDL_SKIP_ATTACHED_OBJECTS`·`_ONLY_`): 테이블은 트리거·규칙·정책, 뷰는 트리거·규칙을 빼거나 그것만 쓴다. 그것만 쓰기도 위 세 옵션이 뺀 것은 쓰지 않는다([table-list-ddl.md](table-list-ddl.md)) |
| `ext.postgresql` | `PostgreSQLMessages.schema_ddl_object_triggers`, `schema_ddl_object_rules`, `schema_ddl_object_policies` | 트리거·규칙·정책 단락의 이름 주석(`-- s.c triggers`, `-- s.c rules`, `-- s.c policies`, 한국어 `트리거`, `규칙`, `정책`) |

## 순서

1. 스키마(`CREATE SCHEMA`, 설명).
2. 형식: 도메인·열거·복합·범위·기본 형식. 형식마다 그 형식이 쓰는 이 스키마의 형식 뒤, 그 밖에는 탐색기 순서다.
3. 시퀀스: identity·serial 열이 만드는 것은 빼고.
4. 테이블: 트리거, 규칙, 정책을 뺀 테이블 DDL. 외래 키 순서와 순환 참조 처리는 전과 같다(`DBStructUtils.generateTableListDDL`). 그 경로의 딸린 개체
   단락은 위 옵션으로 모두 빠져 비므로 쓰지 않는다([table-list-ddl.md](table-list-ddl.md)). 열이 소유하되 만들지 않는 시퀀스의 `ALTER SEQUENCE …
   OWNED BY`는 그 테이블 DDL 안에 있다(시퀀스는 3에서 이미 만들었다).
5. 뷰·구체화된 뷰와 루틴(함수·프로시저·집계): 서버가 기록한 의존 관계 순서. 의존이 없으면 뷰 먼저, 그다음 루틴이며 각각 탐색기 순서다.
6. 테이블마다 트리거(이름 주석 `-- s.c triggers`). Generate SQL ▸ DDL처럼 DDL 원본을 만들 때만 쓴다. 테이블 DDL도 그때만 트리거를 쓰기 때문이다
   (Agent의 DDL 도구 글에는 전처럼 없다).
7. 테이블마다, 그다음 뷰마다 규칙(이름 주석 `-- s.c rules`). 트리거와 같이 DDL 원본을 만들 때만 쓴다.
8. 테이블마다 정책(이름 주석 `-- s.c policies`). 트리거와 같이 DDL 원본을 만들 때만 쓴다.
9. 스키마 권한(옵션).

## 설계 결정과 이유

- **트리거를 루틴 뒤로.** 트리거는 함수를 이름으로 부르므로 함수보다 먼저 만들 수 없다. 루틴을 테이블 앞에 두면 행 형식(`RETURNS SETOF 테이블`)이나
  테이블을 읽는 SQL 함수(`check_function_bodies`가 켜져 있으면 본문을 만들 때 검사한다)가 실패한다. 그래서 테이블은 루틴 앞에 두고 트리거만 뒤로 뺀다.
  각 테이블의 DDL 탭은 그대로 트리거를 보인다(옵션은 스키마 DDL만 넣는다).
- **규칙을 맨 뒤로.** 규칙의 동작은 다른 테이블·뷰·함수를 이름으로 쓰고, 어떤 개체도 규칙(`_RETURN` 말고)에 기대지 않는다. 그래서 모든 테이블·뷰·
  루틴과 트리거 뒤에 쓴다. 뷰의 규칙도 같다: 스키마 DDL은 뷰 DDL에서 규칙을 빼고(같은 옵션) 이 단락에 쓴다.
  뷰의 순서는 뷰의 질의인 `_RETURN` 규칙의 의존만 보고 정한다. 다른 규칙의 의존까지 보면 다른 뷰를 읽는 규칙(`ON INSERT TO v_a DO INSTEAD …
  FROM v_b`)이 `v_b → v_a`와 순환을 만들어 `v_b`가 `v_a`보다 먼저 나왔다. 각 테이블·뷰의 DDL 탭, View DDL, 테이블·뷰 하나를 고른 Generate SQL ▸
  DDL은 규칙을 그 개체의 DDL 안에 쓴다(옵션은 스키마 DDL만 넣는다). 여럿을 고르면 규칙은 모든 테이블·뷰 뒤에 온다([table-list-ddl.md](table-list-ddl.md)).
- **뷰 DDL의 규칙.** 뷰의 DDL은 테이블 DDL처럼 뷰 문, 설명, 트리거 뒤에 규칙을 쓴다(이름 주석 `View Rules`). 전에는 뷰 문과 트리거만 써서, 규칙이
  있는 뷰(`ON INSERT TO v DO INSTEAD …`)를 DDL 탭이나 View DDL로 옮기면 규칙이 빠졌다. 테이블과 같이 DDL 원본(`OPTION_DDL_SOURCE`: DDL 탭,
  View DDL, Generate SQL)일 때만 쓴다. 뷰의 Modify는 이 옵션 없이 뷰 정의를 다시 쓰므로 규칙이 들어가지 않는다(기존 규칙은 `CREATE OR REPLACE
  VIEW`로 바뀌지 않고, `CREATE RULE`을 다시 실행하면 "already exists"로 실패한다).
- **뷰 Modify에는 뷰 문만.** 트리거도 규칙처럼 `CREATE OR REPLACE VIEW`가 그대로 두므로, Modify 스크립트(`PostgreViewManager.createOrReplaceViewQuery`)는
  뷰의 정의를 `OPTION_DDL_SKIP_TRIGGERS`로 읽어 트리거를 쓰지 않는다. 전에는 뷰의 트리거가 옵션과 관계없이 늘 뷰 DDL에 붙어, INSTEAD OF 트리거가
  있는 뷰의 Modify가 뷰를 바꾼 뒤 `create trigger`에서 "already exists"로 실패했다. 트리거를 DDL 원본일 때만 쓰게(테이블처럼) 바꾸지 않은 까닭은
  Agent의 DDL 도구 글이 달라지기 때문이다: 그 글은 전처럼 뷰의 트리거를 보인다. DDL 탭, View DDL, Generate SQL, 스키마 DDL도 전처럼 뷰의 트리거를 쓴다.
- **정책을 맨 뒤로.** 정책의 `USING`·`WITH CHECK` 식은 다른 테이블·뷰·함수를 이름으로 쓰고, 어떤 개체도 정책에 기대지 않는다. 그래서 규칙처럼
  모든 테이블·뷰·루틴과 트리거·규칙 뒤에 쓴다. `ALTER TABLE … ENABLE ROW LEVEL SECURITY`는 아무것도 쓰지 않으므로 테이블 DDL에 둔다. 파티션도
  자기 정책을 가질 수 있고 스키마 DDL의 테이블 목록에 있으므로 같은 단락에 나온다. 각 테이블의 DDL 탭, View DDL, 테이블 하나를 고른 Generate SQL ▸
  DDL은 전처럼 정책을 테이블 DDL 안에 쓴다. 여러 테이블·뷰를 고른 Generate SQL ▸ DDL은 트리거·규칙·정책을 모든 테이블·뷰 뒤에 쓴다
  ([table-list-ddl.md](table-list-ddl.md)).
- **루틴의 개체 형식.** SQL 문은 루틴을 `FUNCTION`, `PROCEDURE`, `AGGREGATE`로 부른다. 서버에 `WINDOW` 개체 형식은 없고, 윈도 함수는 모든 문에서
  `FUNCTION`이다(`CREATE FUNCTION … WINDOW`). 전에는 종류의 이름(`Window`)을 대문자로 써서 윈도 함수의 DDL 탭 `-- DROP` 줄과 `COMMENT ON`, 권한의
  `ALTER … OWNER TO`, 삭제(Script as ▸ DROP), 이름 바꾸기, 함수 정의를 주지 않는 서버의 선언(`CREATE OR REPLACE`)이 실행되지 않았다. 집계 함수는
  `DROP`, `COMMENT ON`, `ALTER … OWNER TO`·`RENAME TO`가 모두 `AGGREGATE`를 받으므로 그대로 쓴다. `GRANT`·`REVOKE`는 전처럼 집계·윈도 함수에
  `FUNCTION`을 쓴다(`PostgreUtils.getObjectTypeName`). 이벤트 트리거의 `EXECUTE FUNCTION`은 이벤트 트리거 함수(일반 함수)만 부른다.
  Dependencies의 Type 열은 전처럼 종류의 이름(`Window`)이다. KingbaseES 루틴은 자기 종류 필드를 따로 가지므로 같은 규칙(`getKeyword`)을 그 필드로 쓴다.
- **윈도 함수 표시.** PostgreSQL 11은 `proisagg`·`proiswindow`를 `prokind`로 바꿨다. 집계 함수는 `prokind = 'a'`에서 표시를 세웠지만 윈도 함수는
  `proiswindow`만 읽어, 11부터는 속성 Window가 늘 false였고 앱이 쓰는 선언(함수 정의를 주지 않는 서버)에 `WINDOW`가 빠져 일반 함수가 만들어졌다.
  이제 `prokind = 'w'`이면 윈도 함수다. KingbaseES도 같다.
- **뷰와 루틴을 한 목록으로.** 뷰가 함수를 부르고(`SELECT s.f(x)`), SQL 표준 본문(`BEGIN ATOMIC`)의 함수가 뷰를 읽고, 집계가 함수를 쓴다. 이 의존은
  서버가 `pg_depend`에 기록한다(뷰는 `_RETURN` 규칙 `pg_rewrite`, 뷰의 INSTEAD OF 트리거는 `pg_trigger`, 루틴은 `pg_proc`, 행 형식은 그 관계).
  깊이 우선으로 쓰이는 쪽을 먼저 쓴다. 순환(서버에서는 나중에 바꿔 만든 경우에만 생김)은 닫히는 곳에서 끊어 개체마다 한 번 쓴다.
  `$$` 본문 안에서 쓰는 개체는 기록되지 않는다. 그런 루틴은 뷰가 그것을 쓰지 않는 한 뷰 뒤에 와서 뷰를 읽을 수 있다.
- **형식끼리의 순서.** 복합 형식을 쓰게 되어 도메인·열거를 멤버로 갖는 복합 형식, 복합 형식 위의 도메인처럼 형식끼리 쓰는 경우가 생긴다. 이름 순서로는
  틀리므로 모델이 아는 관계(`getTypesUsed`)로 순서를 정한다. 질의가 필요한 것은 범위의 하위 형식뿐이다.
- **서버가 함께 만드는 개체는 쓰지 않는다.** 배열 형식, 관계의 행 형식, 다중 범위 형식, 범위 생성자 함수는 `pg_depend`에 `deptype = 'i'`(내부)로 그
  개체에 묶여 있고 그 개체를 만들면 따라 생긴다. 따로 만들면 이름이 겹쳐 실패한다. 형식은 모델의 값(원소 형식, `relkind`, `typtype = 'm'`)으로,
  루틴은 `pg_depend`로 가린다. "모든 데이터 형식 읽기" 연결 설정을 켜면 형식 캐시에 배열과 행 형식이 들어오는데, 전에는 이때 그것들을 모두
  썼다. 이제 설정과 관계없이 같은 결과다. identity·serial 열의 시퀀스는 열을 만들 때 생기므로 같은 이유로 쓰지 않는다(스키마 비교와 같은 판단,
  [schema-compare.md](schema-compare.md)).
- **범위 형식 DDL.** pg_dump처럼 쓴다. 연산자 클래스와 콜레이션은 하위 형식의 기본과 다를 때만, 함수 이름과 콜레이션은 스키마를 붙여 쓴다(`pg_catalog."C"`,
  `pg_catalog.float8mi`). 다중 범위 형식은 범위가 만들 때 기본 이름을 정하지만 사용자가 바꿀 수 있으므로 늘 이름을 쓴다. 다중 범위 형식의 DDL 탭은
  전처럼 "DDL is not supported" 주석이다(범위가 만든다).
- **시퀀스 DDL.** pg_dump처럼 쓴다. PostgreSQL 10부터 시퀀스에는 형식(`pg_sequence.seqtypid`: smallint, integer, bigint)이 있고 `AS`가 없으면
  bigint가 된다. 그래서 bigint가 아니면 `AS 형식`을 쓴다(pg_dump도 bigint는 쓰지 않는다). 10 전 서버와 형식을 주지 않는 서버(CockroachDB)는 형식을
  읽지 않으므로 쓰지 않는다. 서버는 MINVALUE·MAXVALUE·START를 주지 않으면 형식과 증분의 부호로 정한다(오름차순: 1과 형식의 최댓값, 내림차순:
  형식의 최솟값과 -1, START는 오름차순이면 MINVALUE, 내림차순이면 MAXVALUE). 그래서 증분과 START는 늘 쓰고, MINVALUE·MAXVALUE는 그 기본값일 때만
  `NO MINVALUE`·`NO MAXVALUE`로, 아니면 수로 쓴다. 기본값을 수로 쓰지 않는 까닭은 pg_dump와 같은 글이 되고 형식을 바꿔 써도(`AS`를 고쳐) 맞기
  때문이다. identity 열의 옵션(`GENERATED … AS IDENTITY(…)`)은 같은 본문을 `AS` 없이 쓴다: identity 시퀀스의 형식은 열의 형식이다. 형식은 속성 Data
  Type에 읽기 전용으로 보인다. `ALTER SEQUENCE … AS`는 형식의 기본값이던 MINVALUE·MAXVALUE를 함께 바꾸므로 Properties에서 고치게 하지 않았다.
- **소유 시퀀스의 `OWNED BY`는 테이블 DDL에.** 시퀀스는 열에 소유될 수 있다(`pg_depend`에 시퀀스에서 열로 `deptype = 'a'`, 테이블을 지우면 시퀀스도
  지워진다). 열이 만드는 시퀀스(identity, serial로 읽히는 열)는 열 정의가 다시 만들므로 전처럼 따로 쓰지 않는다. 그 밖의 소유 시퀀스(이름이 다른
  열, 이름을 바꾼 테이블의 serial 열, 기본값으로 쓰지 않는 열)는 시퀀스를 따로 만들고 소유를 따로 정해야 한다. 그 문을 시퀀스가 아니라 소유하는
  테이블의 DDL에 둔다:
  - 시퀀스는 그것을 기본값(`DEFAULT nextval(…)`)으로 쓰는 테이블보다 먼저 있어야 하고, 소유는 테이블이 있어야 정할 수 있다. 그래서 둘 다 있는 곳은
    테이블 DDL 뒤다. 스키마 DDL은 시퀀스를 테이블보다 먼저 쓰므로 따로 단계를 두지 않아도 순서가 맞고, 여러 테이블을 고른 Generate SQL ▸ DDL과
    테이블의 DDL 탭에도 같은 문이 나온다. 딸린 개체(트리거·규칙·정책)가 아니라서 여러 테이블의 DDL에서도 그 테이블 DDL 안에 남는다.
  - pg_dump도 이 문(`SEQUENCE OWNED BY`)을 소유하는 테이블을 함께 덤프할 때만, 테이블 뒤에 쓴다. 시퀀스의 DDL 탭에 쓰면 테이블이 아직 없는 곳에서
    시퀀스 DDL이 실패하므로 시퀀스 DDL에는 쓰지 않는다.
  - 서버는 시퀀스와 소유하는 테이블이 같은 스키마에 있을 때만 소유를 받는다("sequence must be in same schema as table it is linked to"). 그래서 이 문은
    늘 그 테이블과 시퀀스의 스키마 DDL 안에서 닫힌다.
  - serial인지는 시퀀스의 판단(`getIdentityOf`)을 그대로 쓴다. 열이 serial로 읽히면 열의 형식이 소유를 만들므로 이 문을 쓰지 않는다.
  - `pg_depend`를 읽지 못하면 다른 부분처럼 그 자리에 읽기 오류 한 줄 주석(`Owned sequences`)을 쓴다. 시퀀스를 지원하지 않는 서버 형식
    (`supportsSequences`가 거짓)에서는 읽지 않는다.
- **serial로 읽는 열.** pg_dump는 `serial`을 쓰지 않는다. 시퀀스(`CREATE SEQUENCE`), 열의 기본값(`DEFAULT nextval(…)`), 소유(`ALTER SEQUENCE …
  OWNED BY`)를 따로 쓴다. 앱은 같은 결과를 짧게 쓰려고 `serial4`·`bigserial`·`smallserial`을 쓰되, 그렇게 다시 만들면 같은 열과 시퀀스가 될 때만
  쓴다. 그 밖의 열은 pg_dump의 결과처럼 정수 형식과 기본값으로 쓰고, 시퀀스는 따로(스키마 DDL의 시퀀스 단계), 소유는 위 `OWNED BY`로 쓴다.
  열이 serial이려면 모두 맞아야 한다(열 질의가 함께 읽는다):
  - 열이 정수 형식(smallint, integer, bigint)이고 NOT NULL이다. serial은 NOT NULL을 붙인다.
  - 열이 시퀀스를 소유한다(`pg_depend`에 시퀀스에서 열로 `deptype = 'a'`). serial은 시퀀스를 열에 소유시킨다. 이름 모양만 보면 주인 없는 시퀀스나
    다른 열이 소유한 시퀀스를 쓰는 열도 serial이 되어, 따로 만든 시퀀스 옆에 열이 둘째 시퀀스를 만들었다.
  - 기본값이 그 시퀀스의 `nextval` 그대로다. 서버가 그런 기본값에 주는 글(`nextval('<시퀀스>'::regclass)`, 시퀀스 이름은 `regclass` 글)과 같은지
    같은 질의 안에서 비교하므로 `search_path`, 따옴표가 필요한 이름이 같은 규칙으로 쓰인다. `nextval(…) + 1000` 같은 식은 serial이 아니다.
  - 시퀀스 이름이 serial이 짓는 `<테이블>_<열>_seq`다. 테이블·열 이름을 바꾼 뒤, 만들 때 이름이 이미 있어 `…_seq1`이 된 시퀀스, 63바이트를 넘어
    잘린 이름은 맞지 않아 serial로 쓰지 않는다(따로 쓰는 쪽은 늘 같은 결과다).
  - 시퀀스의 옵션이 serial이 주는 값이다: 형식이 열의 형식, START·INCREMENT·MINVALUE·CACHE 1, MAXVALUE는 형식의 최댓값, NO CYCLE.
    옵션이 다르면 `serial4` 뒤에 `ALTER SEQUENCE`를 붙이는 방법도 있지만, pg_dump의 결과(시퀀스·기본값·소유)를 따랐다. 시퀀스 DDL이 이미 모든
    옵션을 쓰고, `ALTER SEQUENCE … AS`는 형식의 기본 MINVALUE·MAXVALUE까지 바꾸므로 따로 맞춰야 하기 때문이다. 옵션은 `pg_sequence`(10부터)에서
    읽는다. 10 전 서버는 옵션을 보지 않고 나머지 조건만 본다. 시퀀스를 지원하지 않는 서버 형식에서는 serial로 읽지 않는다.
  같은 판단을 모든 곳이 쓴다: 열의 형식(Columns, Properties, 테이블 DDL의 형식과 기본값), 시퀀스가 열의 것인지(`getIdentityOf`: 스키마 DDL의 시퀀스
  단계, 스키마 비교), 테이블 DDL의 `OWNED BY`(`getSequencesOwnedBy`). serial로 읽히는 열이 소유한 다른 시퀀스는 그 열이 만들지 않으므로 따로 쓰고
  `OWNED BY`로 묶는다. serial이 아닌 열은 Columns에도 psql `\d`처럼 정수 형식과 `nextval` 기본값으로 보인다.
  - **서버 형식으로 가림.** 위 판단은 열 질의 안의 하위 질의(`pg_depend`, `pg_get_expr`, `regclass`의 글, 10부터 `pg_sequence`)로 한다. 이 질의는
    PostgreSQL 계열의 모든 서버 형식이 같이 쓰므로, 어느 서버가 그중 하나라도 없거나 다르게 답하면 열 질의 전체가 실패해 그 서버는 열을 하나도
    읽지 못한다. 그래서 카탈로그가 같다고 알려진 서버 형식에서만 쓴다(`supportsSerialSequenceCatalog`, 기본 거짓). 켠 형식은 PostgreSQL
    (`postgresql`)과 그 하위 형식인 TimescaleDB(`timescale`, PostgreSQL 확장), Google Cloud SQL(`gcloudpg`)이다. PostgreSQL 17에서 확인했다.
    EnterpriseDB, YugabyteDB, CockroachDB, Greenplum·Cloudberry·Greengage, KingbaseES, GaussDB, Yellowbrick, Redshift, CrateDB, Materialize,
    RisingWave는 서버가 없어 확인하지 못했으므로 끄고, 전의 규칙을 그대로 쓴다: 열 질의는 전과 같고, 기본값 글이 `nextval(`로 시작하고
    `<테이블>_<열>_seq`를 품으면 serial, 소유한 열이 serial 형식이면 열의 시퀀스(`getIdentityOf`). 그 형식들에는 위 "목적"의 serial 문제가 남는다.
    확인한 서버 형식은 그 클래스에서 이 기능을 켜면 된다.
- **집계 함수의 읽기 오류.** 다른 DDL 부분처럼 한 줄 주석(`-- Aggregate function 이름: SQL Error [번호] [SQLSTATE]: 글`)이고, 뒤 구분자는
  `SQLUtils.getStatementEnd`로 정해 주석 안에 `;`가 들어가지 않는다([table-ddl-read-errors.md](table-ddl-read-errors.md) "끝의 구분자"). 함수 본문에는
  이 규칙을 쓰지 않는다: 규칙이 `$$` 본문을 코드로 읽어 `$$ SELECT 1; -- 메모 $$`로 끝나는 본문을 끝난 문으로 보기 때문이다. KingbaseES 집계 함수도
  같은 메서드(`PostgreProcedure.makeAggregateReadErrorComment`, `getDefinitionEnd`)로 쓴다(결함 534). 전에는 PostgreSQL의 옛 꼴처럼 두 줄 주석에 오류 글을
  그대로 넣어, 여러 줄 오류 글의 둘째 줄부터가 SQL로 남고 마지막 줄 끝에 `;`가 붙었다.
- **루틴은 OID로 찾는다.** 루틴은 스키마, 이름, 입력 인자 형식이 함께 정체이고 서버는 이름이 같은 루틴(오버로드)을 여럿 둔다. 그래서 정의를 읽을
  때는 이름(`?::regproc`, `proname = ?`)이 아니라 모델이 가진 OID로 찾는다. 집계 함수(`pg_aggregate.aggfnoid`), 일반 드라이버의 루틴 정의, 의존 항목의
  대상 루틴이 이렇게 읽는다. 함수 정의(`pg_get_functiondef`)는 전부터 OID로 읽었다.
  - 집계 함수가 OID로 행을 찾지 못하면(다른 곳에서 지웠거나 지우고 다시 만듦) 함수와 같은 오류다([postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md)
    "다른 곳에서 지우거나 다시 만든 개체"). 전에는 이름으로 찾아 행이 없으면 처음 읽기에서 글 `null`, 새로 읽기에서 지운 집계 함수의 옛 정의가 남았다.
  - 정의 안의 `SFUNC`·`FINALFUNC` 같은 지원 함수는 전처럼 이름만 쓴다(`regproc` 출력, 이름이 겹치면 스키마를 붙임). `CREATE AGGREGATE`는 이 함수를
    이름과 집계 함수의 인자 형식으로 찾으므로 지원 함수가 오버로드여도 된다.
  - 일반 드라이버 연결의 루틴은 모델에 OID가 없다. PostgreSQL JDBC 드라이버는 `getFunctions`·`getProcedures`의 specific name을 `이름_OID`로 쓰므로 거기서
    OID를 꺼낸다. 다른 꼴의 specific name을 주는 드라이버는 스키마와 이름으로 읽되, 그 이름의 루틴이 하나일 때만 그 정의를 쓴다. 여럿이면 어느 것인지
    알 수 없어 오류다(`GenericMetaModel.getCatalogProcedureRow`, 결함 664, [model-fixes.md](model-fixes.md) "다른 서버의 일반 모델 루틴 읽기").
  - Dependencies 폴더의 Target Object는 루틴 항목(형식 `p`)을 그 OID로 찾는다. 전에는 규칙 형식(`R`)에서 규칙 이름을 루틴 사이에서 찾아(캐시의 키는
    인자 형식을 붙인 이름이라 늘 없음) 루틴의 대상이 비어 있었다.
  - 같은 까닭으로 루틴 항목의 이름(Name 열, 탐색기 노드)은 질의가 주는 `proname`이 아니라 탐색기의 루틴 이름(`agg_o(int4)`)이다. 목록을 읽을 때
    루틴을 OID로 찾아 이름을 바꾼다. 찾지 못하면 `proname`대로 둔다. 아이콘은 그 루틴의 것(함수 또는 프로시저)이고, 규칙 항목은 일반 의존 아이콘이다
    (전에는 규칙이 함수 아이콘, 루틴이 일반 아이콘이었다). Object 열(Target Object)은 화면이 개체의 이름(`getName`)으로 그리므로 인자 형식 없이
    나온다.
  - KingbaseES 집계 함수(`sys_aggregate`)도 같은 까닭으로 OID로 읽고, 행이 없으면 같은 오류다. 전에는 행이 없으면 글 `null`이 DDL에 들어갔다.
- **집계 함수의 초기값.** 서버는 `INITCOND`·`MINITCOND`를 글로 둔다. `''`(빈 글)는 NULL과 다른 값이다(그 집계 함수는 빈 글에서 시작한다).
  그래서 NULL만 빼고 쓴다. 정수 모양 글은 전처럼 따옴표 없이(`INITCOND = 0`), 나머지는 방언의 문자열 리터럴(`SQLUtils.quoteString`: 따옴표를
  겹치고, `standard_conforming_strings`가 꺼진 서버에서는 역슬래시도 겹침)로 쓴다. pg_dump는 정수도 따옴표로 쓰지만, 그러면 다른 집계 함수의
  DDL 글까지 달라지므로 전처럼 둔다. `MINITCOND`는 `MSFUNC`가 있을 때만 서버에 있을 수 있어 그 묶음 안에 쓴다. KingbaseES는 `INITCOND`만 같은 규칙을
  쓴다: 서버 없이 `sys_aggregate`에 `aggminitval`이 있는지 확인할 수 없어 `MINITCOND`는 넣지 않았다.
- **선언의 `SET` 값.** 서버는 루틴의 설정을 `proconfig`에 `이름=값` 글로 둔다. 앱이 쓰는 선언은 pg_get_functiondef·pg_dump처럼 값을 방언의
  문자열 리터럴(`SQLUtils.quoteString`)로 쓴다. `search_path`처럼 값이 이름 목록인 설정(pg_dump의 `variable_is_guc_list_quote` 목록)은 서버가
  필요한 이름만 큰따옴표로 묶어 `s, "My Schema", public`으로 두므로, 이름마다 나눠 `'s', 'My Schema', 'public'`로 쓴다. 목록 전체를 리터럴 하나로 쓰면
  이름 하나가 된다. `""`(빈 `search_path`)는 `''`가 된다. 숫자만으로 된 값(`1.5`, `-1`)은 전처럼 따옴표 없이 쓴다: 단위가 붙은 값(`1d`, `64MB`)을
  숫자로 보면 실행되지 않는다. 설정 이름은 전처럼 그대로 쓴다. PostgreSQL 17은 함수 정의를 주므로 이 선언은 새 루틴과 함수 정의를 주지 않는 서버
  (`supportsFunctionDefRead`가 거짓: Redshift, CockroachDB, 12 전 Greenplum 등)에서 보인다. KingbaseES 선언은 같은 코드의 복사본이었으므로 이 메서드를 부른다.
- **선언의 본문.** 서버는 루틴의 본문을 `prosrc`에 글 그대로 두고, `LANGUAGE internal`·`c` 함수는 거기에 심볼 이름을, C 함수는 `probin`에 목적 파일을
  둔다. 그래서 앱이 쓰는 선언은 pg_get_functiondef처럼 `AS` 뒤에 `probin`이 있으면 문자열 리터럴(`SQLUtils.quoteString`)과 쉼표를, 그다음 `prosrc`를
  한 글자도 더하지 않고 달러 인용 안에 쓴다. 인용 꼬리표는 pg_get_functiondef처럼 `$function$`(프로시저는 `$procedure$`)이고, 본문에 꼬리표(닫는 `$`
  없이)가 있으면 `x`를 붙여 늘린다. 닫는 `$` 없이 찾으므로 `… $function`으로 끝나는 본문도 인용을 일찍 닫지 않는다. pg_dump는 C 함수의 본문을
  문자열 리터럴로 쓰지만, 서버가 주는 정의(pg_get_functiondef)와 같게 하려고 그쪽을 따랐다. 8.4 전 서버는 C가 아닌 루틴의 `probin`을 `-`로 두므로
  (pg_dump가 읽는 방식) 그 값은 쓰지 않는다. 새 루틴의 틀도 같은 꼴(`AS $function$` 다음 줄에 안내 주석)이다. KingbaseES 선언은 같은 코드의
  복사본(`$$`, 탭, `probin` 없음)이었으므로 이 메서드를 부르고 `probin`을 읽는다. KingbaseES 방언은 PostgreSQL 방언(`KingbaseDialect`)이라 꼬리표가 있는
  달러 인용을 그대로 읽고, 선언은 전부터 달러 인용을 썼다. 꼬리표의 종류(`$procedure$`)는 `getKind`로 정한다: KingbaseES 루틴은 종류를 자기 필드에 둔다.
- **11 전 버전의 루틴 종류.** 11부터 서버는 `prokind`로 루틴 종류(`f`, `p`, `a`, `w`)를 주고, 그 전에는 `proisagg`·`proiswindow`로 준다. 서버 형식이
  프로시저를 지원한다고 하면(`supportsStoredProcedures`) `prokind`를 읽는데, 11 전 버전 위의 서버 형식(GaussDB는 늘, Redshift는 1.0.6118부터)의
  `prokind`는 함수와 프로시저만 가르거나 없을 수 있다. 그래서 `prokind`가 집계·윈도 함수를 말하지 않으면 앞서 읽은 `proisagg`·`proiswindow`로 정한다.
- **형식의 `DEFAULT`.** `pg_type.typdefault`는 `typdefaultbin`이 있으면(도메인) 식이고, 없으면(기본 형식) 형식의 입력 함수가 읽는 값의 글이다.
  pg_dump처럼 식은 그대로, 값의 글은 문자열 리터럴로 쓴다(`DEFAULT = 'it''s'`). 따옴표 없이 쓰면 따옴표·빈칸이 든 값은 실행되지 않고,
  `Q`는 이름으로 읽혀 `q`가 된다. 도메인의 글은 전과 같다.
- **도메인의 `NOT NULL`.** PostgreSQL 17부터는 `pg_constraint`에 제약조건(`contype = 'n'`)으로 있어 다른 제약조건과 함께 이름을 붙여 쓴다. 17 전에는
  `pg_type.typnotnull`에만 있으므로 `DEFAULT` 뒤에 `NOT NULL`로 쓴다. 서버의 버전이 아니라 읽은 제약조건에 있는지로 정하므로 두 번 쓰지 않는다. 26.5.1까지는
  17 전 서버의 도메인 DDL에 `NOT NULL`이 빠졌다. 17 전의 카탈로그는 PostgreSQL 문서로만 확인했다.
- **기본 형식의 다른 매개 변수.** 기본 형식 DDL이 실행되려면 `DEFAULT`만으로는 모자라, 같은 단락의 `ALIGNMENT`·`STORAGE`·`CATEGORY`도 `CREATE TYPE`이
  받는 낱말로 쓴다: `ALIGNMENT = char|int2|int4|double`(늘 씀: 빠지면 `int4`), `STORAGE = plain|external|main|extended`, `CATEGORY = 'U'`.
  속성 탭에 보이는 이름(`int`, `any`, `secondary`, `compressed`)은 그대로 둔다.
- **의존 항목의 Type.** 의존 질의는 루틴을 `p` 하나로 준다. 목록을 읽을 때 이미 OID로 찾은 루틴의 종류(`PostgreProcedureKind`: Function,
  Procedure, Aggregate, Window)를 Type 열에 쓴다. 루틴을 찾지 못하면(그 사이 지워짐) `Routine`이다.
- **줄 바꿈.** 테이블·뷰 단락은 따로 만들어 다른 개체처럼 앞에 줄을 바꿔 붙인다.
- **의존을 읽지 못하면.** PostgreSQL을 바탕으로 한 다른 서버에 `pg_depend`·`pg_trigger`를 읽을 수 없으면 경고를 남기고 탐색기 순서로 쓴다. DDL은
  빠짐없이 나온다.

## 이 순서로 풀리지 않는 것

다음은 함수가 그것을 쓰는 형식·테이블보다 뒤에 와서 실패한다. pg_dump는 전체 의존 정렬과 `SET check_function_bodies = false`로 푸는데, 스키마 DDL은
사용자의 세션에서 실행되므로 세션 설정을 바꾸는 문을 넣지 않는다.

- 이 스키마의 함수를 쓰는 도메인의 CHECK·DEFAULT, 범위 형식의 `SUBTYPE_DIFF`·`CANONICAL`.
- 이 스키마의 함수를 쓰는 열 기본값·검사 제약·생성 열·식 인덱스.
- 기본 형식: 입력·출력 함수가 그 형식을 쓰므로 껍데기 형식(`CREATE TYPE 이름;`)이 먼저 있어야 한다. 스키마 DDL은 껍데기 형식을 쓰지 않는다.
- 파티션은 부모와의 순서를 따로 다루지 않는다(외래 키 순서만).

## upstream 대비 변경점

upstream은 표 형식·배열을 빼면서 독립 복합 형식까지 뺐고, 범위 형식은 콜레이션이 있을 때 `SUBTYPE` 없이 썼다(`TODO: read data from pg_range`).
트리거는 테이블 DDL 안에, 루틴은 뷰 뒤에 이름 순서로 썼다. 집계 함수는 이름(`?::regproc`)으로, 일반 드라이버의 루틴 정의는 스키마와 이름으로 읽었고,
의존 항목의 루틴 대상은 찾지 못했다. 집계 함수의 글 `INITCOND`는 그대로 따옴표 안에 넣고 빈 글은 뺐으며 `MINITCOND`는 쓰지 않았다. 의존 항목의
규칙과 루틴 아이콘이 서로 바뀌어 있었고, 루틴 항목은 인자 형식 없는 이름이었다. 규칙은 테이블 DDL 안에 있었고 뷰의 규칙은 스키마 DDL에 없었다.
선언의 `SET` 값은 그대로 따옴표 안에(숫자로 읽히면 따옴표 없이) 썼고, 기본 형식의 `DEFAULT`·`ALIGNMENT`·`STORAGE`·`CATEGORY`는 카탈로그 값이나 속성
이름을 그대로 썼다. 의존 항목의 루틴은 모두 "Procedure"였다. 정책은 테이블 DDL 안에 있었고, 뷰 DDL에는 규칙이 없었으며, 윈도 함수의 개체
형식은 `WINDOW`였다. PostgreSQL 11부터 윈도 함수 표시는 읽지 않았고(`proiswindow`만), 뷰의 Modify는 뷰의 트리거를 다시 만들었다. 선언의 본문은
`AS $$` 다음 줄에 탭을 붙여 쓰고 `probin`은 쓰지 않았으며(KingbaseES 선언도), 프로시저를 지원하는 11 전 서버 형식은 `prokind`만 보고 집계·윈도 함수를 함수로 두었다.
읽지 못한 집계 함수는 PostgreSQL·KingbaseES 모두 두 줄 주석에 오류 글을 그대로 넣고 `;`를 붙였다.
시퀀스 DDL은 `AS 형식`을 쓰지 않았고, 증분·START는 0 이상일 때만, MINVALUE·MAXVALUE는 부호만 보고 썼다. 열이 만들지 않는 소유 시퀀스의
`OWNED BY`는 어느 DDL에도 쓰지 않았다. 열은 기본값 글의 모양만 보고 serial로 읽었다.

## 변경 이력

- 2026-12-20 스키마 DDL이 빈 데이터베이스에서 실행되게 함: 독립 복합 형식, 형식끼리의 순서, 범위 형식 DDL, 트리거를 루틴 뒤로, 뷰와 루틴의 의존
  순서, 서버가 함께 만드는 형식·생성자·열의 시퀀스 제외, 첫 테이블 앞 줄 바꿈, 집계 함수 읽기 오류의 주석(결함 521)
- 2026-12-20 루틴을 OID로 찾음: 집계 함수 정의(오버로드된 집계 함수가 읽기 오류였음, 행이 없으면 새로 고치라는 오류), 일반 드라이버 "PostgreSQL (Old)"
  연결의 루틴 정의, Dependencies의 루틴 Target Object(결함 523)
- 2026-12-20 집계 함수 초기값: 글 `INITCOND`를 방언의 문자열 리터럴로, `INITCOND ''`와 `MINITCOND`도 씀. Dependencies의 루틴 항목에 인자 형식을
  붙인 이름과 루틴의 아이콘, 규칙 항목에 일반 아이콘. KingbaseES 집계 함수 정의를 OID로 읽음(결함 524)
- 2026-12-20 테이블·뷰의 규칙을 스키마 DDL 끝(트리거 뒤)에 씀, 뷰 순서는 `_RETURN` 규칙만 봄. 앱이 쓰는 선언의 `SET` 값을 문자열 리터럴로,
  목록 값은 이름마다(PostgreSQL, KingbaseES). 기본 형식의 `DEFAULT`를 문자열 리터럴로, `ALIGNMENT`·`STORAGE`·`CATEGORY`를 `CREATE TYPE`의 낱말로.
  Dependencies의 루틴 Type을 루틴의 종류로(결함 525)
- 2026-12-20 테이블의 정책을 스키마 DDL 끝(규칙 뒤)에 씀. 뷰의 DDL 탭·View DDL·Generate SQL에 뷰의 규칙을 씀. 윈도 함수의 개체 형식을
  `FUNCTION`으로(`DROP`, `COMMENT ON`, `ALTER … OWNER TO`·`RENAME TO`, 선언)(결함 526)
- 2026-12-20 PostgreSQL 11부터 윈도 함수 표시를 `prokind`에서 읽음(속성 Window, 선언의 `WINDOW`). KingbaseES 윈도 함수의 개체 형식을 `FUNCTION`으로.
  뷰의 Modify가 뷰의 트리거를 다시 만들지 않음(결함 527)
- 2026-12-20 앱이 쓰는 선언의 본문을 pg_get_functiondef처럼 씀: `prosrc`를 그대로 본문에 없는 달러 인용 안에, C 함수는 `probin`을 먼저.
  프로시저를 지원하는 11 전 서버 형식(GaussDB, Redshift)에서 집계·윈도 함수의 종류를 `proisagg`·`proiswindow`로 정함(결함 528)
- 2026-12-20 여러 테이블·뷰의 DDL(Generate SQL ▸ DDL)이 테이블·뷰의 트리거·규칙·정책을 모든 테이블·뷰 뒤에 씀(딸린 개체 옵션). 스키마 DDL은 같음
  (결함 529, [table-list-ddl.md](table-list-ddl.md))
- 2026-12-20 KingbaseES 선언의 본문도 PostgreSQL 선언의 `AS` 절(`appendBodyInSQL`)로 씀: `prosrc`를 그대로, C 함수는 `probin`을 먼저(결함 530)
- 2026-12-20 KingbaseES 집계 함수 읽기 오류도 PostgreSQL의 한 줄 주석으로, 뒤 구분자 없이 씀(`makeAggregateReadErrorComment`, `getDefinitionEnd`)(결함 534)
- 2026-12-20 시퀀스 DDL에 `AS 형식`(bigint가 아닐 때)을 쓰고 속성 Data Type으로 보임. 증분·START를 늘 쓰고, MINVALUE·MAXVALUE는 형식과 방향의
  기본값일 때만 `NO …`로 씀(identity 열의 옵션도)(결함 561)
- 2026-12-20 열이 소유하되 만들지 않는 시퀀스의 `ALTER SEQUENCE … OWNED BY`를 그 테이블 DDL에 씀(DDL 탭, Generate SQL ▸ DDL, 스키마 DDL)(결함 563)
- 2026-12-20 열을 serial로 읽는 것은 serial로 다시 만들면 같은 열과 시퀀스가 될 때뿐: NOT NULL, 소유, 기본값 그대로, 이름, serial의 옵션.
  그 밖에는 시퀀스·기본값·`OWNED BY`로 씀. serial 열이 소유한 다른 시퀀스도 따로 씀. 카탈로그로 판단하는 것은 PostgreSQL 서버 형식(TimescaleDB,
  Google Cloud SQL 포함)만(`supportsSerialSequenceCatalog`), 다른 서버 형식은 열 질의와 판단이 전과 같음(결함 567)
- 2026-12-20 뷰가 `OPTION_OBJECT_ALTER`를 받는다고 알리고 그 옵션이면 트리거 없는 `CREATE OR REPLACE VIEW` 글을 줌(서버가 그 글을 주지 않는 뷰는 빈 글).
  방언이 `isViewReplaceKeepingColumns()` 참. Schema Compare가 열이 맞는 바뀐 뷰를 지우지 않고 그 글로 바꿔 권한·주석·규칙·트리거·읽는 뷰가 남는다
  (결함 601, [schema-compare.md](schema-compare.md) "뷰 바꾸기")
- 2026-12-21 일반 드라이버 연결에서 specific name에 OID가 없는 루틴은 그 이름의 루틴이 하나일 때만 이름으로 읽은 정의를 씀. 여럿이면 오류다.
  전에는 겹쳐 쓴 루틴마다 그 이름의 루틴 하나의 정의를 보였다(결함 664)
- 2026-12-30 17 전 서버의 도메인 DDL에 `NOT NULL`을 씀(작업 1343, 위 "도메인의 `NOT NULL`"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 도메인과 스키마의 DDL.
