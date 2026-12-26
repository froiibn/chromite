# 구체화된 뷰의 데이터 변경 (2026-12-26, 작업 761)

## 목적

구체화된 뷰의 행을 서버가 바꾸게 두지 않으면 앱도 바꾸는 명령을 내지 않는다. PostgreSQL과 Altibase의 모델은 서버가 늘 거절하는데도 받는다고 답했다.

## 구조

모델의 답은 `DBSDataContainer.getSupportedFeatures` 하나다. 결과 그리드의 편집과 SQL 생성, 탐색기의 SQL 생성, 가져오기와 테이블 복사의 대상이 이 답을 묻는다([altibase.md](altibase.md) "큐에 맞지 않는 데이터 명령").

| 번들 | 자리 | 답 |
|---|---|---|
| `ext.postgresql` | `PostgreMaterializedView.getSupportedFeatures` | 읽기(개수, 필터, 검색)만. 서버 형식이 `supportsMaterializedViewDataChanges`면 전과 같음 |
| `ext.postgresql` | `PostgreServerExtension.supportsMaterializedViewDataChanges` | 기본 거짓 |
| `ext.kingbase` | `PostgreServerKingbase` | 참 |
| `ext.postgresql` | `plugin.xml`의 INSERT ON CONFLICT·UPDATE FROM·DELETE USING 생성기 | 공용 INSERT·UPDATE·DELETE·MERGE 생성기와 같은 조건(`if`) |
| `ext.altibase` | `AltibaseMaterializedView.getSupportedFeatures` | 넣기·바꾸기·지우기를 뺌. 잘라내기는 남김 |

## 서버가 받는 것

PostgreSQL 17.12에서 `CHR_761` 개체로 시험했다(끝에 지움).

| 문장 | 결과 |
|---|---|
| INSERT, INSERT ON CONFLICT, UPDATE, DELETE | 42809 `cannot change materialized view` |
| MERGE | 0A000 |
| TRUNCATE | 42809 `is not a table` |
| SELECT … FOR UPDATE | 42809 |

PostgreSQL 플러그인을 함께 쓰는 서버 형식은 서버가 없어 공개 소스와 매뉴얼로 확인했다.

| 서버 형식 | INSERT·UPDATE·DELETE | 근거 |
|---|---|---|
| TimescaleDB, Google Cloud SQL | 거절 | PostgreSQL 서버 형식을 물려받음 |
| Greenplum(Greengage), Cloudberry, YugabyteDB | 거절 | 소스 `execMain.c`의 같은 검사. Greengage는 Greenplum의 서버 형식을 물려받음 |
| GaussDB | 거절 | openGauss 소스(`analyze.cpp`, TRUNCATE는 `tablecmds.cpp`). 상용 GaussDB는 확인하지 못함 |
| CockroachDB | 거절 | 소스 `optbuilder/util.go` `cannot mutate materialized view` |
| Materialize | 거절 | 소스 `plan/query.rs`: 테이블만 받음 |
| RisingWave | UPDATE·DELETE 거절 | 매뉴얼 "Deletes and updates" |
| EnterpriseDB | 거절 | 매뉴얼 CREATE MATERIALIZED VIEW |
| **Kingbase** | **`NEVER REFRESH`로 만든 것은 받음** | 매뉴얼 CREATE MATERIALIZED VIEW |
| Redshift, CrateDB, Yellowbrick | 해당 없음 | Redshift와 CrateDB는 서버 형식이 구체화된 뷰를 지원하지 않는다고 답함. Yellowbrick은 매뉴얼에서 찾지 못함 |

Altibase 7.3은 INSERT·DELETE 201589, UPDATE 200753으로 거절한다([altibase.md](altibase.md)의 표). 매뉴얼은 읽기 전용이라고 적고, TRUNCATE TABLE로 데이터를 지울 수 있다고 적는다.

## 설계 결정과 이유

- **PostgreSQL 계열은 서버 형식이 답한다.** Kingbase의 `NEVER REFRESH`처럼 받는 서버가 있어 클래스 하나로 정할 수 없다. 모델은 그 선택을 읽지 않으므로 Kingbase의 구체화된 뷰는 모두 전과 같다.
- **PostgreSQL은 잘라내기도 뺀다.** 탐색기의 Truncate Table…은 전에도 구체화된 뷰에 없었다.
- **ShardSphere는 Altibase 모델을 물려받아 함께 바뀐다.** 그 서버에서 구체화된 뷰의 데이터 변경은 시험하지 못했다.

## 화면 (PostgreSQL 17, 전 → 뒤)

| 자리 | 전 | 뒤 |
|---|---|---|
| 결과 그리드 | `read-only: no unique key`, Define Virtual Key… | `read-only: the table doesn't support data changes` |
| 결과 그리드 ▸ Generate SQL | INSERT, DELETE by Unique Key, INSERT on Duplicate Key가 있음(모델의 답이 같은 뷰로 확인) | SELECT와 CREATE TABLE만 |
| 탐색기 ▸ Generate SQL | INSERT, UPDATE, DELETE, MERGE, INSERT ON CONFLICT, UPDATE FROM, DELETE USING이 있음 | 없음 |
| 탐색기 ▸ Import Data… | 있음 | 없음 |
| 테이블 복사의 대상 이름이 구체화된 뷰 | 행을 받음 | 받지 않음 |

테이블과 뷰의 메뉴와 그리드는 전과 같다.

## 다른 드라이버 (코드로만 봄, 바꾸지 않음)

| 드라이버 | 모델 | 지금의 답 | 남은 확인 |
|---|---|---|---|
| Oracle | `OracleMaterializedView` | `FOR UPDATE`만 받음(작업 760) | |
| YashanDB | `YashanDBMaterializedView`(Oracle을 물려받음) | 받음 | 자기 질의가 갱신 가능 여부를 읽지 않음. 서버 동작을 모름 |
| Db2 | `DB2MaterializedQueryTable` | 받음, 잘라내기 포함 | 사용자가 관리하는 것(`MAINTAINED BY USER`)만 받는다. 모델은 이 값을 읽지 않음 |
| StarRocks | `StarRocksMaterializedView` | 받음 | 거절한다고 적은 문서를 찾지 못함 |
| ClickHouse | `ClickhouseView`(뷰와 같은 클래스, 종류는 `MaterializedView`) | 받음 | INSERT를 받는지 확인하지 못함 |
| Generic으로 연결한 PostgreSQL | `GenericView`(종류 `MATERIALIZED VIEW`) | 받음 | PostgreSQL은 거절하지만 클래스가 모든 Generic 뷰의 것 |
| Snowflake, Vertica, Doris, MySQL 등 | 구체화된 뷰의 클래스가 없음 | 서버가 뷰나 테이블로 알리는 대로 | |

## 남은 것

- 결과 그리드의 Virtual Keys ▸ Define Virtual Key…는 데이터 변경을 받지 않는 객체에도 있다. 정해도 편집할 수 없다.
- 갱신할 수 없는 보통 뷰는 모델이 아직 받는다고 답한다([altibase.md](altibase.md) "큐에 맞지 않는 데이터 명령").

## 변경 이력

- 2026-12-26 작업 761(`chromite/task-761-mview-read-only`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열과 Altibase 계열 구체화된 뷰의 결과 그리드 편집,
  SQL 생성, 가져오기, 테이블 복사의 대상. PostgreSQL 계열 모든 테이블의 INSERT ON CONFLICT·UPDATE FROM·DELETE USING 생성기 표시
