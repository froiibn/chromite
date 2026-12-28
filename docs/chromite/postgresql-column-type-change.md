# PostgreSQL 열의 형식 바꾸기 (2026-12-28, 작업 1070)

## 목적

열의 형식을 바꾸는 문장이 값의 일부를 말없이 버리지 않게 한다. 새 형식에 들어가지 않는 값이 있으면 서버가 거절하고 테이블은 그대로 남아야 한다.

## 전에는

문장은 `ALTER COLUMN a TYPE varchar(5) USING a::varchar(5)`였다. 길이가 있는 형식으로 직접 바꾸는 변환(`::varchar(5)`)은 SQL 표준대로 긴 값을 자른다. `'abcdefgh'`가 오류 없이 `'abcde'`가 되었다.
속성에서 바꿀 때도 스키마 비교 스크립트에서도 같은 문장을 쓴다(`PostgreTableColumnManager`).

## 지금

USING은 길이가 없는 형식으로 바꾸고, 길이는 그 뒤에 서버가 열에 넣을 때 확인한다(`getTypeCast`).

| 새 형식 | USING |
|---|---|
| `varchar(5)` | `a::varchar` |
| `char(5)` | `a::bpchar`. `::char`는 `char(1)`이라 첫 글자만 남긴다 |
| `varbit(5)` | `a::varbit` |
| `bit(5)` | `CASE WHEN length(a::varbit) <= 5 THEN a::bit(5) ELSE a::varbit END`. `::bit`는 `bit(1)`이다 |
| 위 형식의 배열 | `a::varchar[]`, `a::bpchar[]`, `a::varbit[]` |
| 위 형식 위의 도메인(도메인 위의 도메인, 배열 도메인도) | 바탕 형식의 것 |
| 그 밖, 길이가 없는 형식 | 전과 같음(`a::integer`) |

- USING을 아예 빼지 않은 까닭: `varchar`에서 `integer`처럼 서버가 스스로 하지 않는 변환에는 필요하다.
- `bit(n)`만 다른 까닭: 서버는 길이가 다르면 짧은 값도 거절한다. `bit(5)`를 `bit(8)`로 늘릴 때 뒤를 0으로 채우는 것은 직접 변환만 한다.

속성의 Data type에 친 `char`, `char(5)`는 `character`로 읽는다(`PostgreAttribute.getCatalogTypeName`). 전에는 카탈로그의 1바이트 형식 `"char"`를 찾아, `char(5)`는 문법 오류가 되고 `char`는 값의 첫 글자만
남겼다. 1바이트 형식은 따옴표와 함께 `"char"`로 친다. 길이 없는 `char`는 `char(1)`이 아니라 길이 제한이 없는 `bpchar`가 된다.

## 서버가 거절하지 않는 것

어떤 문장으로도 서버가 그대로 받는다. 스키마 비교 스크립트에도 주석은 없다.

| 변경 | 결과 |
|---|---|
| `varchar(5)`, `char(5)`로 줄일 때 끝의 공백 | 잘린다(SQL 표준) |
| `numeric(12,4)` → `numeric(12,2)`, `numeric` → `integer`, `float8` → `real` | 반올림 |
| `timestamp(6)` → `timestamp(0)` | 반올림 |
| `timestamp` → `date`, `interval` → `interval year` | 나머지를 버림 |
| `text` → `"char"`, `text` → `name` | 첫 바이트, 앞의 63바이트 |
| `inet` → `cidr` | 호스트 비트를 버림 |

## 이제 거절되는 변환

- `integer` → `bit(8)`: 전에는 `300`이 `00101100`이 되었다(윗자리를 버림). 이제 서버가 거절한다. 들어가는 값도 거절된다.
- `bit(5)[]` → `bit(8)[]`: 배열의 요소는 0으로 채우지 못해 거절된다.

## 다른 서버

- Redshift는 USING을 쓰지 않는다(`supportsAlterTableColumnWithUSING`). 전과 같다.
- Greenplum과 PostgreSQL 모델을 쓰는 다른 서버는 PostgreSQL과 같은 문장을 쓴다. 코드로만 확인했다.
- 외래 테이블의 열에는 USING이 없다. 전과 같다.

## 확인

PostgreSQL 17에서 형식 쌍마다 문장을 실행하고 값을 다시 읽었다. 앱에서는 속성의 Data type을 바꾸는 명령과 스키마 비교 스크립트(PostgreSQL 사이)로 실행했다: 줄이기, 늘리기, 같은 길이로 정렬 규칙만 바꾸기, 수와 JSON을 짧은
`varchar`로, `varchar`를 `integer`로, 배열, 도메인. 거절된 뒤 값은 그대로다.

## 변경 이력

- 2026-12-28 처음 만듦(작업 1070, `chromite/task-1070-refuse-cut`). `ext.postgresql`의 `PostgreTableColumnManager`, `PostgreAttribute`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열에서 열의
  형식을 바꾸는 속성, 테이블 디자이너, 스키마 비교 스크립트
