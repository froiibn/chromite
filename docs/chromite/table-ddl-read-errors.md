# 테이블 DDL의 읽지 못한 부분

## 목적

테이블 DDL을 만들 때 서버에서 읽지 못한 부분(제약, 검사 제약, 외래 키, 인덱스)이 말없이 빠지지 않게 한다. 읽지 못한 부분은 그 자리에
`-- 부분 이름: 이유` 한 줄 주석을 쓰고 나머지 DDL을 이어 쓴다. 전에는 오류를 디버그 로그에만 남기고 그 묶음을 통째로(목록을 읽지 못하면), 또는
실패한 개체 뒤의 개체를 빠뜨려, DDL 탭이 오류 없이 끝나 완전해 보였다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model` | `SQLTableManager.getTableDDL` | 모든 드라이버가 함께 쓰는 테이블 DDL 생성. 열 다음에 제약(`getConstraints`), 검사 제약(`getCheckConstraints`), 외래 키(`getAssociations`), 인덱스(`getIndexes`)를 묶음마다 서버에서 읽는다. 묶음마다 따로 잡고, 인덱스는 DDL에 넣을지 정하는 검사(`isIncludeIndexInDDL`, SQL Server는 키 제약을 읽음)를 인덱스마다 따로 잡는다. 외래 키만 쓰는 경우(`OPTION_DDL_ONLY_FOREIGN_KEYS`)는 목록과 외래 키 하나하나를 따로 잡는다 |
| `model` | `SQLDatabasePersistActionComment.makeReadErrorComment` | 위 한 줄 주석. 오류 문구의 줄바꿈은 공백 하나로 합친다(여러 줄 문구의 나머지 줄이 SQL로 남지 않게). PostgreSQL 테이블 DDL의 덧붙임 부분과 함수 DDL의 권한 부분도 같은 주석을 쓴다([postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md) "테이블 DDL의 덧붙임 부분") |
| `model` | `DBStructUtils.addDDLLine` | 여러 테이블의 DDL(DDL 탭, Generate SQL ▸ DDL, 스키마 DDL)을 이어 붙일 때 DDL 끝에 `;`를 붙인다. DDL이 주석 줄로 끝나면 붙이지 않는다 |

## 설계 결정

- **주석의 자리.** 제약·검사 제약·외래 키는 `CREATE TABLE` 문 안에 선언된다. 문 단위의 주석은 문 안에 둘 수 없고, 드라이버마다
  `CREATE TABLE`을 만드는 방식(`addStructObjectCreateActions` 재정의)이 달라 그 안에 넣으면 드라이버마다 고쳐야 한다. 그래서 읽지 못한 묶음의
  주석은 그 테이블의 문들 바로 앞(삭제 주석 다음, `CREATE TABLE` 앞)에 묶음 순서대로 둔다. DDL을 실행하기 전에 읽히는 자리다. 외래 키만 쓰는
  부분(순환 참조 테이블의 "foreign keys" 단락)은 그 단락 안의 제자리에 둔다.
- **이름.** `Constraints`, `Check constraints`, `Foreign keys`, `Indexes`. 개체 하나가 실패하면 `Index 이름`, `Foreign key 이름`.
- **오류를 DDL 탭 전체의 오류로 올리지 않는다.** 읽은 부분(열, 다른 묶음)까지 버리지 않기 위해서다. 열 목록을 읽지 못하는 것은 전처럼 오류가
  올라가 DDL 탭이 오류를 보인다(말없이 빠지는 것이 아니다).
- **실행해도 같다.** 주석은 실행되지 않으므로 이 DDL을 실행하면 읽지 못한 부분만 빠진다. 새 테이블 저장은 `getTableDDL`을 지나지 않고, 명령 실행
  (`AbstractCommandContext`)은 주석 동작을 건너뛴다.
- **끝의 `;`.** PostgreSQL의 덧붙임 부분처럼 DDL이 주석 줄로 끝나면 `addDDLLine`이 붙이던 `;`는 주석 안에 들어갈 뿐이었다(`-- 이유;`). 앞의 문은
  이미 끝나 있으므로(`SQLUtils.generateScript`는 주석이 아닌 동작마다 구분자를 쓴다) 붙이지 않는다. 마지막 줄이 `--`로 시작하는지로 본다(번들된
  방언의 첫 한 줄 주석 기호는 모두 `--`로 시작한다).

## 같은 꼴을 찾아본 곳

- `DBStructUtils.generateTableDDL`, `generateObjectDDL`, `getTableDDL`, `generateTableListDDL`: 오류를 잡지 않고 올린다(빠지는 것 없음).
  `sortTableList`는 외래 키 목록을 읽지 못한 테이블을 순환 참조 테이블로 두고 DDL은 쓴다(순서만 달라짐).
- 뷰·시퀀스·스키마 DDL은 `model`·`registry`에 공통 생성기가 없다(드라이버마다 `ext.*`). `SQLGeneratorDDL`(`model.sql`)은 오류를 올린다.
- `SQLConstraintManager.appendConstraintDefinition`, `SQLForeignKeyManager`의 선언, `SQLIndexManager.addObjectCreateActions`: 키·외래 키·인덱스의 열을
  읽지 못하면 오류를 로그에 남기고 빈 열 목록(`PRIMARY KEY ()`)을 쓴다. 문이 빠지지는 않지만 틀린 문이 된다. 선언 문 안이라 주석을 둘 수 없고,
  DDL 전체를 오류로 할지 정해야 해서 고치지 않았다(아래 "남은 것").

## upstream 대비 변경점

- upstream은 `getTableDDL`의 묶음 하나를 읽지 못하면 디버그 로그에만 남기고 그 묶음(또는 실패한 인덱스 뒤의 인덱스)을 빠뜨렸다. Chromite는 주석을
  쓰고 나머지를 이어 쓴다.
- upstream은 주석 줄로 끝나는 DDL 뒤에도 `;`를 붙였다.

## 남은 것

- SQL Server의 `SQLServerTableManager.addExtraDDLCommands`(`ext.mssql`)는 검사 제약을 한 번 더 읽고 실패를 로그에만 남긴다. SQL Server 테이블은
  `getTableDDL`의 검사 제약 묶음도 지나므로 그 실패는 위 주석으로 보인다.
- 위 "같은 꼴을 찾아본 곳"의 빈 열 목록.
- `SQLGeneratorDDL.generateSQL`(`model.sql`, 테이블이 아닌 개체를 섞어 고를 때)도 주석 줄로 끝나는 정의 뒤에 `;`를 붙인다.
- MySQL·MariaDB의 저장된 테이블 DDL은 서버의 `SHOW CREATE TABLE`이고(`MySQLTableBase.getDDL`) `getTableDDL`은 저장 전 새 테이블에만 쓰인다. 그
  경로에서는 서버를 읽지 않아 이 실패가 생기지 않는다.

## 확인 (2026-12-19, 결함 511)

SQL Server 2022와 MariaDB 11.8, 시험용 데이터베이스 `chr_511`에 기본 키·검사 제약·외래 키·인덱스를 가진 테이블을 두었다(SQL Server `t`와 `n`,
MariaDB `n`, 참조 대상 `p`). SQL Server 연결은 부트스트랩 질의 `SET LOCK_TIMEOUT 3000`을 썼다. 앱을 새로 띄워 `t`의 열만 읽어 둔 뒤, 두 번째
연결(컨테이너의 sqlcmd)이 `BEGIN TRAN; ALTER TABLE dbo.t NOCHECK CONSTRAINT t_p_fk`로 `t`의 스키마 수정 잠금을 쥔 동안 `t`의 DDL 탭을 열었다.
키·검사 제약·외래 키·인덱스 목록 질의가 잠금 시간 초과(1222)로 실패한다.

- 고치기 전: DDL 탭이 오류 없이 열만 있는 `CREATE TABLE`과 빈 "foreign keys" 단락을 보였다. 기본 키, 검사 제약, 인덱스, 외래 키가 말없이 없었다.
- 고친 뒤: `CREATE TABLE` 앞에 `-- Constraints: SQL Error [1222] …`, `-- Check constraints: …`, `-- Indexes: …`, "foreign keys" 단락에
  `-- Foreign keys: …`가 있고 그 뒤에 `;`가 없다.
- 잠금이 풀린 뒤 같은 세션에서, 그리고 연결을 끊고 다시 연결한 뒤 다시 연 `t`의 DDL은 모두 있었고 고치기 전의 같은 경우와 글자 하나까지 같았다.
- 잠금 없는 테이블(SQL Server `n`, MariaDB `n`)의 DDL은 고치기 전과 고친 뒤(다시 연결한 뒤 포함) 글자 하나까지 같았다.
- 인덱스 하나만 실패하는 경우와 외래 키 하나만 실패하는 경우는 코드로만 확인했다(목록 질의가 먼저 실패한다).

## 변경 이력

- 2026-12-19 최초 작성: 테이블 DDL의 묶음·개체를 따로 읽고 읽지 못한 것은 이유를 주석으로 씀, 주석 함수를 `model`로 옮겨 PostgreSQL과 함께 씀,
  주석 줄로 끝나는 DDL 뒤의 `;` (결함 511, `chromite/defect-511-table-ddl-silent-drop`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  모든 드라이버의 테이블 DDL 탭·DDL 보기·Generate SQL ▸ DDL·스키마 DDL·스키마 비교의 테이블 DDL·Agent의 테이블 DDL 도구, 여러 테이블 DDL의 끝 `;`
