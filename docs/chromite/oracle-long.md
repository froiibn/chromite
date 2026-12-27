# Oracle의 LONG과 LONG RAW

`LONG`은 글이고 `LONG RAW`는 이진 값이다. 둘 다 오래된 형식이지만 데이터 사전에 남아 있다(`ALL_VIEWS.TEXT`, `ALL_TAB_COLUMNS.DATA_DEFAULT`).

## 규칙

- `LONG`은 글 형식(`STRING`, `LONGVARCHAR`)이다(`OracleDataType`). 드라이버도 그렇게 알린다. 전에는 `LONG RAW`와 같은 이진 형식이었다.
- 서버는 `LONG`과 `LONG RAW`의 비교, 정렬, 묶기를 모두 거절한다(ORA-00997, ORA-00932). 그래서 조건은 `IS NULL`과 `IS NOT NULL`뿐이다(`OracleLongValueHandler.OPERATORS`).
  데이터 검색은 이 열을 건너뛰고, 열 필터의 값 목록은 쓸 수 없다고 알린다(`ResultSetColumnFilterPopup`).
- 길이가 없는 이진 형식은 SQL Server에서 `varbinary(max)`가 된다(`SQLServerDialectMssql.convertExternalDataType`). 길이 없는 `varbinary`는 1바이트다.

## 전과 지금

| 하는 일 | 전 | 지금 |
|---|---|---|
| 결과 표나 전송으로 `LONG`에 넣은 `007` | `303037`이 저장됨(글의 바이트를 16진수로 쓴 글) | `007` |
| `가`가 든 글을 `LONG`에 넣기 | 오류(1바이트 문자가 아님) | 그대로 |
| 40,000자를 `LONG`에 넣기 | ORA-01461 | 저장됨 |
| `LONG`을 새 테이블로 전송 | PostgreSQL `bytea`, MySQL `LONGBLOB`, SQLite `BLOB`에 UTF-8 바이트 | `text`, `LONGTEXT`, `TEXT` |
| `LONG`과 `LONG RAW`를 SQL Server로 전송 | `varbinary`(1바이트): 한 바이트보다 긴 값은 오류 | `nvarchar(max)`, `varbinary(max)` |
| 이미 있는 테이블의 `LONG` 열로 전송 | 한글이 있으면 오류, 없으면 16진수 | 그대로 |
| CSV의 `007` | `007` | `"007"`. 다른 글 열과 같다 |

SQL과 JSON으로 내보낸 파일은 전과 같다.

## 확인

- Oracle에서 줄바꿈, 따옴표, 한글, 32,000자, NULL이 든 `LONG`과 `LONG RAW`를 읽고, 여섯 DB의 새 테이블로 옮겨 서버에서 읽었다. `LONG`이 첫 열인 테이블, `LONG`을 가운데 둔 쿼리, `ALL_VIEWS.TEXT`도 읽었다.
- 앱의 결과 표에서 `LONG`을 고쳐 저장하고, 열 필터 창과 데이터 검색을 열었다.

## 남은 것

- 드라이버는 `LONG` 값 하나를 통째로 메모리에 읽는다. 전과 같다.

## 변경 이력

- 2026-12-28 작업 976(`chromite/task-976-oracle-long`): `LONG`을 글로 다룸. `ext.oracle`, `ext.mssql`, `ui.swing`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle `LONG`·`LONG RAW` 열의 결과 표, 필터, 편집, 내보내기와 데이터 전송, 데이터 검색, 다른 DB와의 스키마 비교, 길이 없는 이진 형식을 SQL Server로 옮기는 전송
