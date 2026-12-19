# PostgreSQL 테이블 DDL의 제약: 제약 트리거와 키의 인덱스

## 목적

PostgreSQL 계열 테이블의 DDL(개체 세부 정보의 DDL 탭, DDL 보기, Generate SQL ▸ DDL, 스크립팅 ▸ CREATE 대상)을 그대로 실행하면 같은 테이블이
만들어지게 한다. 제약 트리거(`CREATE CONSTRAINT TRIGGER`)와 배제 제약(`EXCLUDE`)이 있는 테이블의 DDL은 실행되지 않았다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreSchema.ConstraintCache` | 스키마의 제약 조건 캐시. `pg_constraint`의 행을 `contype`으로 나눠 제약을 만든다(`c` 검사, `f` 외래 키, `n` NOT NULL, `p` 기본 키, `u` 고유, `x` 배제). `t`(제약 트리거)는 담지 않는다. 모르는 형식은 경고를 남기고 담지 않는다 |
| `ext.postgresql` | `PostgreTableReal.TriggerCache` | 테이블의 트리거 캐시. 제약 트리거도 여기 있다(`pg_trigger`, 내부 트리거 제외) |
| `ext.postgresql` | `PostgreTableManagerBase` | 테이블 DDL: `CREATE TABLE (…)` 안에 열과 제약 캐시의 제약, 뒤에 키가 아닌 인덱스(`isIncludeIndexInDDL`), 설명, 트리거(`pg_get_triggerdef`, 제약 트리거는 `CREATE CONSTRAINT TRIGGER`)… |
| `ext.postgresql` | `PostgreIndex` | `isPrimaryKeyIndex`: 기본 키·고유·배제 제약이 만든 인덱스(제약과 이름이 같음). 테이블 DDL, 테이블 복사, 인덱스 삭제가 이 표시를 본다 |
| `ext.postgresql` | `PostgreIndexManager` | 키의 인덱스 삭제를 미리 거절한다("constraint-based index", 제약을 지우라고 알림) |
| `ext.postgresql` | `PostgreStructureAssistant` | 개체 찾기의 제약 조건 찾기. 제약 조건 캐시가 담는 행만 찾는다(`contype <> 't'`, 도메인 제약 제외, [postgresql-object-search.md](postgresql-object-search.md)) |

## 설계 결정과 이유

- **제약 트리거의 행.** `CREATE CONSTRAINT TRIGGER`는 `pg_trigger` 행과 같은 이름의 `pg_constraint` 행(`contype = 't'`)을 만든다. 그 행은
  트리거의 것이다(제약이 트리거에 내부 의존). 제약 조건 캐시가 이 행을 `TRIGGER` 형식의 제약으로 담아 다음이 틀렸다.
  - 테이블 DDL: 제약마다 `CONSTRAINT 이름 ` + `pg_get_constraintdef`를 `CREATE TABLE (…)` 안에 썼다. 제약 트리거의 정의는
    `TRIGGER DEFERRABLE INITIALLY DEFERRED`라 `CONSTRAINT 이름 TRIGGER …,`가 들어가 42601(syntax error at or near "TRIGGER")로 실패했다.
    트리거 부분에는 같은 트리거가 `CREATE CONSTRAINT TRIGGER`로 한 번 더 있었다.
  - Constraints 폴더에 같은 이름의 항목이 보였다. 그 DDL 탭은 `ALTER TABLE … ADD CONSTRAINT 이름 TRIGGER …`(실행 안 됨), 삭제(`ALTER TABLE …
    DROP CONSTRAINT`)는 서버가 2BP01("trigger … requires it")로 거절하고, 이름 바꾸기(`RENAME CONSTRAINT`)는 실행되지만 `pg_constraint`의 이름만
    바뀌어 트리거와 이름이 갈라진다.
- **캐시에서 뺀다.** 형식을 담아 두고 DDL·삭제·이름 바꾸기에서 하나씩 거르는 대신, 캐시가 이 행을 담지 않는다. 제약 목록을 쓰는 모든 곳(테이블 DDL,
  Constraints 폴더, 테이블 복사, 제약 설명, 개체 찾기)이 한 번에 맞는다. pgAdmin도 제약 트리거를 트리거로만 보인다. 쓰이지 않게 된 제약 형식
  상수(`PostgreConstants.CONSTRAINT_TRIGGER`)는 지웠다. 개체 찾기는 캐시에 없는 행을 찾으면 열 수 없으므로 질의에서 뺀다.
- **배제 제약의 인덱스.** 서버는 배제 제약을 만들 때 같은 이름의 인덱스를 만든다. 테이블 DDL은 키의 인덱스를 `isPrimaryKeyIndex`로 빼는데, 그 표시가
  고유 인덱스(`indisunique`)만 보아 배제 제약의 인덱스가 제약 뒤에 `CREATE INDEX 이름 … USING gist (…)`로 다시 나왔다. 실행하면 42P07("relation …
  already exists")로 실패했다. 표시가 배제 제약의 인덱스(`indisexclusion`)도 본다. 같은 표시를 보는 테이블 복사는 그 인덱스를 따로 복사하지 않고(제약이
  복사됨), 인덱스 삭제는 서버의 2BP01 대신 모델이 미리 거절한다(기본 키·고유 키의 인덱스와 같은 말).

## 다른 contype

- PostgreSQL 17까지 `pg_constraint.contype`은 `c`, `f`, `n`, `p`, `t`, `u`, `x`다. 캐시는 모두 안다. 질의는 `conrelid`로 테이블에 붙은 행만 읽어
  도메인 제약(`conrelid = 0`)은 들어오지 않는다.
- 모르는 형식(앞으로 생길 형식)은 경고를 남기고 담지 않는다. 담지 않은 행은 DDL에 나오지 않으므로 실행되지 않는 글을 만들지 않는다.

## upstream 대비 변경점

- upstream은 제약 트리거의 행을 `TRIGGER` 형식의 제약으로 담아 테이블 DDL과 Constraints 폴더에 보였다.
- upstream의 키 인덱스 표시는 고유 인덱스만 보았다.

## 남은 것

- 제약 트리거의 `pg_constraint` 행에 따로 단 설명(`COMMENT ON CONSTRAINT 제약트리거 ON 테이블`, 트리거의 설명과 다른 것)은 테이블 DDL에 나오지 않는다.
  흔한 쓰임이 아니고 pgAdmin도 보이지 않는다.
- PostgreSQL 18은 열의 NOT NULL을 `pg_constraint`(`contype = 'n'`)에 둔다. 그 서버에서 테이블 DDL이 열의 `NOT NULL`과 함께 `CONSTRAINT 이름 NOT NULL 열`을
  쓰는지, 그 글이 실행되는지는 시험 VM에 18이 없어 확인하지 않았다.

## 확인 (2026-12-19, 결함 479)

PostgreSQL 17, 시험용 데이터베이스의 테이블에 기본 키, 외래 키, 고유, 검사(설명 있음), 배제(`EXCLUDE USING gist`) 제약, 보통 트리거, 제약 트리거
둘(`DEFERRABLE INITIALLY DEFERRED`에 설명, `FROM 다른테이블 NOT DEFERRABLE … WHEN (…)`)을 두었다. 앱(사설 작업 공간, 앱 안 테스트 에이전트)에서
DDL 탭과 Generate SQL ▸ DDL의 글을 읽고, 두 번째 연결에서 한 트랜잭션 안에 테이블을 지우고 그 글 전체를 실행한 뒤 `pg_constraint`·`pg_trigger`를
읽고 롤백했다.

- 고치기 전: `CREATE TABLE (…)` 안에 `CONSTRAINT 제약트리거 TRIGGER DEFERRABLE INITIALLY DEFERRED,`와 `CONSTRAINT 제약트리거 TRIGGER,`가 있어 42601로
  실패했다. 그 두 줄을 지워도 `CREATE INDEX 배제제약 … USING gist`가 42P07로 실패했다. Constraints 폴더와 개체 찾기에 제약 트리거 둘이 제약으로 보였고,
  그 DDL 탭은 `ALTER TABLE … ADD CONSTRAINT … TRIGGER …`였다. 서버에서 그 항목의 삭제는 2BP01, 이름 바꾸기는 `pg_constraint`의 이름만 바꾸었다.
- 고친 뒤: DDL 탭과 Generate SQL ▸ DDL이 같은 글이고, 제약 트리거는 트리거 부분의 `CREATE CONSTRAINT TRIGGER`에만 한 번씩 나왔다. 글 전체가 오류 없이
  실행되었고 만들어진 `pg_constraint`(형식·지연·정의·설명)와 `pg_trigger`(발동 상태·지연·FROM·설명·정의)가 원래 테이블과 같았다. Constraints 폴더와
  개체 찾기에는 테이블 제약만, Triggers 폴더에는 트리거 셋이 보였다. 배제 제약의 인덱스 삭제는 모델이 거절했고 제약과 트리거의 삭제 스크립트는
  전과 같았다. 연결을 끊고 다시 연결한 뒤에도 같았다.

## 변경 이력

- 2026-12-19 최초 작성: 제약 트리거의 행을 제약 조건 캐시에서 뺌, 배제 제약의 인덱스를 키의 인덱스로 봄 (결함 479,
  `chromite/defect-479-pg-table-ddl-constraint-trigger`)
- 2026-12-19 개체 찾기가 도메인 제약을 찾지 않게 되어 "남은 것"에서 뺌 (결함 491, [postgresql-object-search.md](postgresql-object-search.md))
