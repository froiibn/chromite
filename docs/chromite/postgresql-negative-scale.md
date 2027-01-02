# PostgreSQL의 음수인 소수 자리 (작업 1422)

## 목적

PostgreSQL 15부터 `numeric(10,-1)`(10의 자리로 반올림, `99999999990`까지)과 `numeric(3,5)`(소수 자리가 전체 자리보다 많음, `0.00999`까지)를 쓸 수 있다.
앱은 `-1`을 `2047`로 읽었다.

| 무엇 | 26.6.0까지 | 지금 |
|---|---|---|
| Agent의 `insertRows`, `updateRows`, `importCsv`, `copyTable`로 `numeric(10,-1)`과 그 배열에 `1.5` | 말없이 `0` | `numeric(10,0)`처럼 거절 |
| 그리드에서 그 열에 `1.5`, 이 열로 가는 데이터 전송 | 말없이 `0` | 거절. 그리드는 변경을 남김 |
| 속성, DDL, Schema Compare의 형식 | `numeric(10, 2047)`. 서버가 거절 | `numeric(10, -1)` |
| `describeTable`의 `scale` | `2047` | `-1` |
| 다른 DB의 새 열 | 아래 표 | 아래 표 |

## 원인과 구조

- 서버는 소수 자리를 형식 수정자의 아래쪽 11비트에 부호와 함께 둔다. JDBC 드라이버(`getScale`, `DECIMAL_DIGITS`)와 앱의 모델은 그 비트를 부호 없이 읽었다.
- 실제 소수 자리는 -1000부터 1000까지다. 그래서 1000보다 큰 수는 2048을 뺀 값이다(`PostgreUtils.getNumericScale`). 서버에 더 묻지 않는다.

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreNumericTypeHandler` | 모델의 열, 도메인, 배열의 자릿수를 읽고 씀. 형식 글 `numeric(10, -1)`과 `numeric(3, 5)`도 받음 |
| `ext.postgresql` | `PostgreResultSetMetaDataImpl.getScale` | 결과 집합의 열. 그리드의 거절이 이 값을 본다 |
| `model.ai.tools` | `AgentValues.getScale` | 도구는 드라이버의 메타데이터를 바로 읽으므로 같은 함수로 바로잡음 |
| `model` | `DBStructUtils.mapTargetDataType`, `SQLDataTypeConverter.takesAnyScale` | 다른 DB의 새 열 |

## 다른 DB의 새 열

데이터 전송과 Schema Compare는 음수인 소수 자리를 그대로 쓰거나(SQL Server가 거절) 자릿수를 뺐다(MySQL과 MariaDB의 `NUMERIC`은 `NUMERIC(10,0)`이라 `99999999990`이 들어가지 않는다).
SQL Server에서는 `numeric(3,5)`가 `numeric(3,3)`이 되어 `0.00999`를 담지 못했다.

| 원본 | H2, SQL Server, MySQL, MariaDB | Oracle |
|---|---|---|
| `numeric(10,-1)` | `numeric(11,0)` | `NUMBER(10,-1)` |
| `numeric(5,-3)` | `numeric(8,0)` | `NUMBER(5,-3)` |
| `numeric(3,5)` | `numeric(5,5)` | `NUMBER(3,5)` |

- 같은 수를 모두 담는 자릿수다. Agent의 `createTarget`은 전부터 이렇게 계산했고(`CopyTypes.getDecimalType`), Oracle에도 `NUMBER(11,0)`을 만든다.
- Oracle의 `NUMBER(10,-1)`을 옮길 때도 같다. PostgreSQL에는 그대로 `numeric(10,-1)`이 된다.
- 그대로 받는지는 dialect가 말한다(`takesAnyScale`, 지금은 Oracle). 드라이버의 형식 목록으로는 알 수 없다: MySQL의 드라이버는 `DECIMAL`의 가장 작은 소수 자리를 -308이라고 한다.
- -84(Oracle의 한계)보다 작은 소수 자리는 바꾸지 않는다. Oracle의 드라이버는 소수 자리가 없는 `FLOAT`에 -127을 준다.

## 바뀌지 않는 것

- 보통의 `numeric(10,2)`와 `numeric`은 모든 PostgreSQL 계열에서 전과 같다.
- 소수가 아닌 수의 반올림은 거절하지 않는다. `numeric(10,-1)`에 넣는 `12345`는 서버가 `12350`으로 저장한다. Oracle `NUMBER(10,-1)`도 같다.
- PostgreSQL 14 이하는 이 형식을 받지 않고 서버가 거절한다. Oracle의 `NUMBER(10,-1)`을 그 서버로 옮길 때도 같다. 전에는 형식을 고칠 때 앱이 먼저 거절했다.

## 확인 (2027-01-02)

PostgreSQL 17, H2 2.2.220, SQL Server, MySQL 8.4, MariaDB, Oracle에서 새 테이블로의 전송과 저장된 값, PostgreSQL끼리와 PostgreSQL에서 MariaDB로의 Schema Compare 스크립트, 그리드, Agent의 도구를 확인했다.
PostgreSQL 14 이하와 계열 제품에서는 확인하지 못했다.

## 변경 이력

- 2027-01-02 작업 1422(`chromite/task-1422-negative-scale`): 처음 작성. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 소수 자리가 음수이거나 전체 자리보다 큰 열의 표시, 편집, DDL, Schema Compare, 데이터 전송. Oracle의 그런 열을 다른 DB로 옮기기.
