# 회사 정책 파일

관리자가 이 컴퓨터에 두는 파일 하나로 Chromite의 보호 설정을 정한다([roadmap-post-1.0.md](roadmap-post-1.0.md) 14번). 사용자는 정해진 것을 볼 수 있지만 바꾸지 못한다.
지금 정할 수 있는 것은 **연결 유형의 보호 옵션**과 **연결 규칙**(주소가 맞는 연결의 유형과 읽기 전용), **Chromite Agent와 MCP 서버의 제한**(끄기, 쓸
수 있는 제공자와 주소, 도구 권한의 상한)이다.

이 파일은 앱이 하는 일을 제한할 뿐 보안 경계가 아니다: 다른 도구, 다른 접속 프로그램, 데이터베이스 계정의 권한은 이 파일 밖에 있고, 진짜 보호는 데이터베이스의 권한이다.

## 파일의 자리

| 운영체제 | 파일 |
|---|---|
| Windows | `%ProgramData%\Chromite\policy.json`(보통 `C:\ProgramData\Chromite\policy.json`) |
| macOS | `/Library/Application Support/Chromite/policy.json` |

- 자리는 하나다. 다른 파일을 가리키거나 끄는 설정, 메뉴, 시작 인수, 환경 변수는 없다. Windows의 폴더는 레지스트리(HKLM)에서 읽으므로 환경 변수를 바꾸고 시작해도 같은 파일을 읽는다.
- **파일이 없으면 아무것도 달라지지 않는다.** 화면, 메뉴, 저장되는 파일이 이 기능이 없을 때와 같다.
- 시작할 때 한 번 읽는다. 고친 파일은 다음 시작부터 적용된다. 파일을 여러 컴퓨터에 나눠 주는 일은 회사의 배포 도구가 한다.
- **폴더와 파일을 관리자 계정으로 만든다.** Windows에서는 보통 사용자도 `C:\ProgramData` 아래에 폴더를 만들 수 있고, 만든 사람이 그 폴더를 고칠 수 있다. 파일이 아직 없는 컴퓨터에도 `Chromite`
  폴더를 관리자가 먼저 만들어 두면 사용자가 스스로 만들지 못한다. `icacls C:\ProgramData\Chromite`로 `Users`에 쓰기 권한이 없는지 확인한다. 사용자에게 읽기 권한은 있어야 한다.

## 예

```json
{
  "version": 1,
  "name": "ACME DB 정책",
  "connectionTypes": [
    {
      "id": "prod",
      "autocommit": false,
      "confirmExecute": true,
      "confirmDataChange": true,
      "typeNameBeforeWrites": true,
      "writeHours": "22:00-06:00",
      "newConnectionsReadOnly": true,
      "restrictions": ["import.data"],
      "agentTools": { "@WRITE": "BLOCKED", "@DANGEROUS": "BLOCKED" }
    },
    {
      "id": "acme-batch",
      "name": "야간 배치",
      "color": "255,224,192",
      "colorDark": "110,70,30",
      "autocommit": false
    }
  ],
  "connectionRules": [
    { "match": { "host": "*.db.example.com" }, "type": "test" },
    { "match": { "host": "*.prod.db.example.com" }, "type": "prod" },
    { "match": { "host": "10.20.*" }, "type": "prod" },
    { "match": { "host": "report.prod.db.example.com", "port": 1521, "driver": "oracle_thin" }, "readOnly": true },
    { "match": { "driver": "sqlite_jdbc", "database": "*/archive/*" }, "readOnly": true },
    { "match": { "host": "hr.db.example.com" }, "agentTools": { "@READ": "BLOCKED", "@WRITE": "BLOCKED", "@DANGEROUS": "BLOCKED" } }
  ],
  "agent": {
    "providers": ["vllm", "ollama"],
    "hosts": ["*.ai.example.com"],
    "mcpServer": false,
    "tools": { "@WRITE": "CONFIRM", "exportData": "BLOCKED" }
  }
}
```

- 운영 유형(`prod`)의 연결은 수동 커밋으로 시작하고, 쓰기 전에 묻고, 연결 이름을 입력해야 하고, 밤에만 쓸 수 있고, 데이터를 가져오지 못한다.
- 회사가 더한 유형 "야간 배치"가 유형 목록에 있다.
- `db.example.com` 아래의 서버는 테스트 유형, 그중 `prod.db.example.com` 아래는 운영 유형이다(뒤의 규칙이 이긴다). 운영 서버를 IP 주소로 적은 연결도 운영 유형이다.
- 보고서 서버의 Oracle 연결은 운영 유형이면서 읽기 전용이다. `archive` 폴더의 SQLite 파일도 읽기 전용이다.
- Chromite Agent는 회사 안의 vLLM과 Ollama 서버(`ai.example.com` 아래)로만 요청하고, MCP 서버는 켤 수 없다.
- Agent의 쓰기 도구는 늘 묻고, 데이터 내보내기는 막힌다. 운영 유형의 연결에서는 쓰는 도구가 모두 막히고, 인사 DB에서는 읽는 도구도 막힌다.

## 키

파일은 UTF-8 JSON이다(BOM은 있어도 된다). 주석과 끝의 쉼표는 쓸 수 없다. 키와 값의 대소문자를 가린다.
**모르는 키, 형식이 다른 값, 두 번 있는 키는 파일의 오류다**(아래 "파일을 쓸 수 없을 때").

| 키 | 값 | 뜻 |
|---|---|---|
| `version` | `1` | 파일의 버전. 꼭 있어야 한다 |
| `name` | 글 | 정책의 이름. About에 보인다. 없으면 파일 이름이 보인다 |
| `connectionTypes` | 목록 | 연결 유형의 옵션 |
| `connectionRules` | 목록 | 연결 규칙 |
| `agent` | 객체 | Chromite Agent와 MCP 서버의 제한 |

### `connectionTypes`의 한 유형

적은 옵션만 잠기고, 적지 않은 옵션은 사용자의 것이다. 정책은 엄격하게만 하므로 반대 값(`"confirmExecute": false`)은 파일의 오류다.
화면의 이름은 Options > Connection Types의 것이다.

| 키 | 값 | 화면의 옵션 |
|---|---|---|
| `id` | 글, 꼭 | 유형의 ID. 기본 유형은 `dev`(개발), `test`(테스트), `prod`(운영). 다른 ID는 회사가 더하는 유형이다 |
| `name`, `color` | 글, `"빨강,초록,파랑"`(0~255) | 회사가 더하는 유형의 이름과 색. 더하는 유형에는 꼭 있어야 하고 기본 유형에는 쓸 수 없다 |
| `colorDark` | `"빨강,초록,파랑"` | 더하는 유형의 어두운 테마 색. 없으면 `color`를 쓴다 |
| `autocommit` | `false` | 자동 커밋: 끔(수동 커밋으로 시작) |
| `confirmExecute` | `true` | SQL 실행 확인 |
| `confirmDataChange` | `true` | 데이터 변경 확인 |
| `typeNameBeforeWrites` | `true` | 쓰기 전에 연결 이름 입력 |
| `writeHours` | `"시작-끝"`(`"22:00-06:00"`) | 쓰기 허용 시간. 자정을 넘을 수 있고, 이 컴퓨터의 시계로 본다 |
| `newConnectionsReadOnly` | `true` | 새 연결을 읽기 전용으로. 연결을 만들 때의 처음 값이고 사용자가 끌 수 있다. 늘 읽기 전용이어야 하면 규칙의 `readOnly`를 쓴다 |
| `restrictions` | 목록 | 제한: `"edit.data"`(데이터 편집), `"edit.meta"`(구조 편집), `"edit.execute"`(스크립트 실행), `"import.data"`(데이터 가져오기) |
| `agentTools` | 객체 | 이 유형의 연결에서 Agent 도구 권한의 상한. 아래 "도구 권한의 상한" |

옵션이 하는 일은 [production-protection.md](production-protection.md)와 [swing-options.md](swing-options.md) "연결 유형"에 있다.

**쓰기 허용 시간이 둘일 때**: 사용자의 시간과 정책의 시간이 모두 허락해야 쓴다. 화면에는 정책의 시간이 보이고, 사용자의 시간이 그 안에 들면 사용자의 시간이 보인다.

### `connectionRules`의 한 규칙

| 키 | 값 | 뜻 |
|---|---|---|
| `match` | 객체, 꼭 | 맞는 연결. 아래 네 키 가운데 하나는 있어야 하고, 적은 것이 모두 맞아야 한다 |
| `match.host` | 글, `*` | 호스트 이름이나 IP 주소. 대소문자를 가리지 않는다 |
| `match.port` | 수(1~65535) | 포트 |
| `match.database` | 글, `*` | 데이터베이스, Oracle의 서비스 이름이나 SID, SQLite 등의 파일 경로(`/`와 `\`는 같다). 대소문자를 가리지 않는다 |
| `match.driver` | 글, `*` | 드라이버 ID: `postgres-jdbc`, `microsoft`(SQL Server), `jtds`(SQL Server, jTDS), `oracle_thin`, `mysql8`, `mariaDB`, `sqlite_jdbc` 등 |
| `type` | 글 | 강제할 연결 유형의 ID. 기본 유형이거나 `connectionTypes`에 있는 것 |
| `readOnly` | `true` | 강제로 읽기 전용 |
| `agentTools` | 객체 | 이 연결에서 Agent 도구 권한의 상한. 아래 "도구 권한의 상한" |

`type`, `readOnly`, `agentTools` 가운데 하나는 있어야 한다. `*`는 몇 글자든(없어도) 맞는다: `*.prod.db.example.com`은 `prod.db.example.com` 자체에는 맞지 않는다.

**맞는 규칙은 모두 적용된다.** 읽기 전용은 하나라도 정하면 읽기 전용이고, 유형은 **뒤에 있는 규칙**이 이긴다. 넓은 규칙을 앞에, 예외를 뒤에 적는다. 도구 권한의 상한은 가장 엄한 것이 이긴다.

### `agent`

| 키 | 값 | 뜻 |
|---|---|---|
| `enabled` | `false` | Chromite Agent를 끈다: 도구 창, `@ai` 명령, 옵션 페이지, MCP 서버 |
| `providers` | 목록 | 쓸 수 있는 AI 제공자: `"anthropic"`, `"openai"`, `"gemini"`, `"copilot"`, `"ollama"`, `"vllm"`. `[]`면 아무것도 쓸 수 없다 |
| `hosts` | 목록, `*` | AI 요청이 갈 수 있는 호스트. 제공자 설정의 주소(기본 URL, Ollama 호스트)에서 호스트만 본다. 포트와 경로는 보지 않는다 |
| `mcpServer` | `false` | MCP 서버만 끈다 |
| `tools` | 객체 | 모든 연결에서, 그리고 연결 없이 부르는 도구 권한의 상한 |

- `hosts`가 없으면 주소를 가리지 않는다. 회사의 게이트웨이만 쓰게 하려면 그 호스트를 적는다: Anthropic과 OpenAI도 기본 URL을 게이트웨이로 바꾼 사용자만 쓸 수 있다.
- GitHub Copilot은 사용자가 적는 주소가 없고 늘 자기 서비스로 간다. `hosts`를 적으면 `providers`에 `"copilot"`이 있을 때만 쓸 수 있다.
- `enabled`와 `mcpServer`에 `true`는 쓸 수 없다. 사용자가 꺼 둔 MCP 서버를 정책이 켜지 않는다.

### 도구 권한의 상한

`agent.tools`와 유형, 규칙의 `agentTools`는 모양이 같다. 키는 사용자의 권한 정책([ai-agent.md](ai-agent.md) "설정과 판정 순서")과 같은 도구 ID(`runSql`) 또는 분류(`@READ`, `@WRITE`, `@DANGEROUS`)이고, 값은
사용자가 허용할 수 있는 가장 느슨한 것이다.

| 값 | 뜻 |
|---|---|
| `"CONFIRM"` | 자동 실행할 수 없다. 늘 묻거나, 사용자가 막는다 |
| `"BLOCKED"` | 막는다 |

실제 권한은 사용자의 것과 정책의 것 가운데 엄한 쪽이다. 한 호출에 걸리는 상한이 여럿이면(도구와 분류, 전체와 유형과 맞는 규칙들) **가장 엄한 것**이 이긴다. 사용자의 파일에서는 도구 규칙이 분류 규칙을 이기지만
정책에서는 그렇지 않다: `@WRITE`를 막고 `insertRows`만 `CONFIRM`으로 풀 수 없다.

분류는 도구가 아니라 호출의 것이다. `runSql`로 `DROP`을 부르면 `@DANGEROUS`의 상한이 걸린다. 도구 ID는 Options > Chromite Agent > 권한 정책의 표에서 괄호 안의 이름이다.

## 연결 규칙이 맞는 것

규칙은 연결에 적힌 주소를 본다. 주소를 적는 자리는 여럿이고 어느 것이 이기는지는 드라이버마다 다르므로, **적힌 주소를 모두 보고 하나라도 맞으면** 규칙이 걸린다. 쓰이지 않는 칸에 옛 주소가 남아
있으면 필요 없이 걸릴 수 있지만, 다른 칸에 적어 피할 수는 없다.

- 호스트, 포트, 데이터베이스 칸과 기본 데이터베이스.
- 직접 쓴 JDBC URL: `//호스트:포트/DB`, 쉼표로 나눈 호스트 목록과 MySQL의 `[호스트1,호스트2]`, 호스트마다 붙은 `사용자:암호@`, `(host=…,port=…)`·`address=(host=…)`, `host=`·`PGHOST=` 같은 매개 변수, Oracle의
  `@호스트:포트:SID`·`@//호스트:포트/서비스`·`@tcps:호스트`·쉼표나 `;`로 나눈 목록·`(HOST=…)`, SQL Server의 `;serverName=…`·`;databaseName=…`·`failoverPartner`, 파일 URL.
  서버 칸에 이런 글을 적어도 같다. 암호에 `@`, `,`, `/`, `;`가 있어도 뒤의 호스트를 본다.
- 드라이버 속성 가운데 호스트, 포트, 데이터베이스를 정하는 것(Oracle의 `server`와 `database`, ShardSphere의 `alternateservers` 포함).
- 드라이버 설정: URL 틀에 칸의 값을 넣은 URL, "기본 속성"에서 고친 호스트·포트·데이터베이스. 연결을 저장한 뒤에 고친 것도 본다. 드라이버를 "임베디드"로 바꾸어도 서버의 드라이버면 서버 칸을 그대로 본다.
- SSH 터널: 터널 서버가 아니라 데이터베이스의 호스트를 본다. 터널의 원격 호스트를 따로 적었으면 그것도 본다. 네트워크 프로필의 터널도 같다.
- 변수(`${…}`)는 연결할 때처럼 바꾼 값으로 본다.
- 포트를 적지 않았으면 드라이버의 기본 포트다. 사용자가 드라이버 설정에서 기본 포트를 고쳤으면 원래 포트와 고친 포트를 모두 본다: 드라이버는 고친 값을 모르고 원래 포트로 간다. 기본 포트를 알 수 없거나
  사용자가 등록했거나(복사한 것 포함) 드라이버 클래스를 바꾼 드라이버거나 SQL Server의 이름 있는 인스턴스(포트 없는 `서버\인스턴스`, `instanceName`)면 어느 포트에나 맞는다. 호스트와 포트를 따로 적었거나(`port=`)
  목록의 일부에만 포트가 있으면 드라이버마다 다르게 짝지으므로 되는 짝을 모두 본다.
- 따로 적은 포트를 드라이버가 읽지 않을 수도 있으므로 기본 포트도 함께 본다. URL로 연결하면서 포트 칸에 옛 값이 남은 연결, 드라이버가 모르는 이름의 포트 속성이 그렇다. 그 포트가 그 호스트의 것이 분명할 때만
  기본 포트를 뺀다: 직접 입력 방식의 서버 칸과 포트 칸, 같은 URL이나 같은 괄호 안에 하나씩 적은 `host=`·`port=`(SQL Server의 `serverName`·`portNumber`, PostgreSQL의 `PGHOST`·`PGPORT`).
  SSH 터널의 원격 호스트는 원격 포트를 적어도 기본 포트를 함께 본다.
- 직접 입력 방식이어도 저장된 URL을 본다. 칸과 URL이 다르면(파일을 손으로 고쳤을 때) 저장된 URL로 연결하는 드라이버가 있다.
- 호스트를 어디에도 적지 않았으면 드라이버가 가는 `localhost`다.

**맞추지 못하는 것.** 이름을 풀어 보지 않고 적힌 글자만 본다. 같은 서버를 부르는 이름이 여럿이면 모두 적는다.

| 연결에 적은 것 | 규칙에 적을 것 |
|---|---|
| DNS 별칭, 짧은 이름(`dbprod1`), `hosts` 파일의 이름 | 그 이름도 |
| 이름 대신 IP 주소 | IP 주소나 그 대역(`10.20.*`)도 |
| Oracle TNS 별칭(`tnsnames.ora`) | 별칭을 `host`로 |
| 위에 없는 드라이버 고유의 속성에 적은 다른 서버 | 드라이버를 `driver`로 |
| 사용자가 따로 연 포트 전달(`localhost:15432`) | 앱이 알 수 없다. 서버의 권한으로 막는다 |

연결한 뒤 다른 데이터베이스로 옮기는 것(`USE`, Agent의 `database` 인수), 연결된 서버(linked server, DB link)로 쓰는 것도 `database`나 `host` 규칙이 보지 못한다. 드라이버 규칙은 사용자가 같은 드라이버를 복사하거나 다른 ID로 새로 등록하면 맞지
않으므로, 막는 규칙은 `host`로 쓴다.

읽기 전용은 앱의 읽기 전용 연결이 막는 만큼 막는다. 프로시저 호출(SQL Server의 `EXEC sp_rename …` 등), 동적 SQL, SELECT가 부르는 함수는 안에서 무엇을 바꾸는지 앱이 알 수 없어 실행된다
([production-protection.md](production-protection.md)). 이런 것은 데이터베이스 계정의 권한으로 막는다.

## 사용자에게 보이는 것

- **정해진 설정은 그대로 보이고 꺼져 있다.** 도움말은 "회사 정책으로 정해져 있습니다." 한 줄이다. 다른 안내는 없다.
- Options > Connection Types: 정책의 옵션이 정책의 값으로 잠긴다. 정책에 있는 유형은 지우지 못한다. 회사가 더한 유형은 이름과 색도 잠긴다. "편집 제한 해제"는 정책의 옵션을 끄게 되는 유형에서 꺼진다.
- 연결 대화상자: 주소를 입력하는 동안 규칙이 맞으면 유형과 "읽기 전용 연결"이 강제된 값으로 잠기고, 다른 주소로 바꾸면 사용자의 값으로 돌아온다. 저장, 연결 테스트, 연결은 전과 같다.
  정책이 자동 커밋을 끈 유형에서는 "자동 커밋"이 수동으로 잠기고, "제한"의 확인란 가운데 정책의 것이 켜진 채 잠긴다.
- 개체 탐색기와 등록된 서버의 메뉴 "읽기 전용 연결"은 켜진 채 꺼져 있다.
- 강제된 유형의 색이 유형의 색을 쓰는 모든 곳에 보인다. 사용자가 연결에 직접 정한 색은 전처럼 유형의 색보다 앞선다.
- 읽기 전용이 강제된 연결의 거절은 정책을 말한다: "{연결} 연결은 회사 정책으로 읽기 전용이라 데이터나 개체를 바꾸는 문장은 실행하지 않습니다."
- Chromite Agent를 끄면(정책 파일을 쓸 수 없을 때도 같다) 도구 창이 보이지 않고, 보기 메뉴와 도구 막대의 "Chromite Agent"와 편집기 메뉴의 "이 쿼리에 대해 Chromite Agent에게 묻기"가 꺼져 있다. Options에 Chromite
  Agent 페이지가 없다. `@ai`는 메시지 탭에서 "회사 정책으로 Chromite Agent를 쓸 수 없습니다."라고 거절한다. 도구 창이 보이던 배치는 정책이 없어지면 있던 자리로 돌아온다.
- 허용하지 않은 제공자는 대화 창의 제공자 콤보에 없고, Options의 양식은 보이지만 잠긴다. 그 제공자로 하던 대화는 열어 볼 수 있고, 입력 상자 위에 "회사 정책이 허용하지 않은 AI 제공자입니다: …"가 보이고 보낼 수 없다. 다른
  제공자를 고르면 이어서 할 수 있다. 허용하지 않은 주소면 "회사 정책이 허용하지 않은 … 주소입니다: {호스트}"이고, 주소는 Options에서 고칠 수 있다.
- Options > Chromite Agent > 권한 정책: 정책이 막은 도구와 분류는 "막음"으로 잠긴다. `CONFIRM`까지인 것은 "자동 실행"을 고를 수 없고, 사용자가 자동 실행으로 둔 것도 "실행 전 확인"으로 보인다. "실제 권한" 열은 정책이 걸린 값이다.
- Agent의 확인 창: 정책의 상한이 있는 도구에는 "이 연결에서 항상 허용"이 없고, "묻는 이유"가 정책을 말한다.
- MCP 서버를 끄면 "로컬 MCP 서버 사용"이 꺼진 채 잠긴다.
- About에 "회사 정책: {이름}" 한 줄이 있다. 파일의 자리는 그 줄의 도움말이다.

연 쿼리 창의 커밋 방식 전환은 사용자가 그 창에서 하는 일이라 `autocommit`이 막지 않는다. `autocommit`은 세션이 시작하는 방식을 정한다. SQL 스크립트 작업의 세션도 수동 커밋으로 시작하고,
작업의 "문장마다 커밋"을 켜는 것은 사용자의 선택이다.

## 사용자의 파일

정책의 값은 사용자의 파일에 적히지 않는다. 설정을 읽을 때 겹치므로 정책 파일을 없애면 사용자가 정한 값이 돌아온다. 연결, 유형을 저장하거나 연결과 설정을 내보내도 사용자의 값만 나간다.

- 정책이 걸린 연결을 고쳐 저장하면 잠긴 칸은 사용자의 값 그대로 저장된다. 정책이 있을 때 새로 만든 연결의 잠긴 칸에는 그때 골라져 있던 값(보통 기본 유형)이 저장된다.
- 회사가 더한 유형은 사용자가 그 유형의 잠기지 않은 옵션을 바꾼 때에만 유형 파일에 적힌다. 사용자가 연결의 유형으로 고른 회사의 유형을 정책에서 빼면, 그 연결은 지운 유형의 연결처럼 기본 유형이 된다.

- 권한 정책 표에서 다른 도구의 규칙을 저장해도, 정책 때문에 다르게 보이는 규칙은 사용자가 정한 값 그대로 `tool-policy.json`에 남는다. MCP 서버를 켜 둔 설정, 고른 제공자, 제공자의 키와 주소도 그대로다.

## 파일을 쓸 수 없을 때

파일이 있는데 읽을 수 없거나 오류가 있으면 정책을 무시하지 않는다. 관리자의 오타가 보호를 풀면 안 되기 때문이다. 조회는 계속할 수 있다.

- 시작할 때 메시지 하나가 파일과 까닭을 알린다. 까닭에는 줄과 칸이 있다: `알 수 없는 키: "readonly" (27번째 줄, 107번째 칸)`.
- 모든 연결이 쓰기를 거절한다(읽기 전용 연결과 같은 길). 거절은 "회사 정책을 읽을 수 없어 …"라고 말한다.
- Chromite Agent와 MCP 서버가 꺼진다(`enabled: false`와 같은 모습).
- 파일의 나머지는 적용하지 않는다: 연결 유형의 옵션도 잠기지 않는다.

파일을 고치고 다시 시작하면 돌아온다. 까닭이 되는 것: JSON이 아님(빈 파일, 빠진 괄호, 주석, 끝의 쉼표), 모르는 키, 두 번 있는 키나 유형, 쓸 수 없는 값, 빠진 키, 없는 유형을 부르는 규칙, 이 앱에 없는 제공자나 도구, 더 새로운 `version`,
UTF-8이 아닌 파일, 읽을 권한이 없음, 같은 이름의 폴더.

## 피해 가는 길과 막는 것

| 길 | 막는 것 |
|---|---|
| 연결 대화상자에서 다른 유형을 고르거나 읽기 전용을 끔 | 규칙이 맞는 동안 잠겨 있고, 강제된 값이 쓰인다 |
| 연결에 자기 제한이나 자동 커밋을 따로 정함 | 정책의 제한과 수동 커밋이 그 위에 겹친다 |
| 호스트 칸 대신 URL, 드라이버 속성, 변수, SSH 터널, 네트워크 프로필에 주소를 적음 | 적힌 주소를 모두 본다("연결 규칙이 맞는 것") |
| 연결된 채로 주소를 바꿔 저장하고 다시 연결하지 않음 | 연결할 때의 판정을 끊을 때까지 함께 쓴다 |
| 연결 복사, 연결 가져오기(다른 도구, 파일), URL에서 만들기 | 판정을 저장하지 않고 물을 때마다 하므로 새 연결도 같다 |
| 설정 가져오기와 되돌리기, 고친 `connection-types.xml` | 유형의 옵션은 읽을 때 겹친다. 파일에서 회사의 유형을 빼도 다시 더해진다 |
| 고친 `data-sources.json` | 위와 같다. 유형과 읽기 전용을 파일에서 바꿔도 규칙이 이긴다 |
| 다른 프로젝트, 다른 작업 공간, 지난 세션의 쿼리 창 복원 | 정책은 컴퓨터의 것이고 모든 연결이 같은 판정을 지난다 |
| 예약 쿼리, 데이터베이스 작업, 복원, 가져오기, 시작 쿼리, Chromite Agent, MCP | 읽기 전용 연결과 쓰기 허용 시간을 보는 같은 자리([production-protection.md](production-protection.md) "쓰는 길") |
| 환경 변수를 바꾸고 시작함 | 파일의 자리를 환경에서 읽지 않는다. 제공자의 주소를 정하는 환경 변수(`ANTHROPIC_BASE_URL` 등)는 요청할 때 쓰이는 주소로 판정한다 |
| 고친 `ai-configuration.json`, 제공자 주소에 `허용한호스트@다른호스트`를 적음, OpenAI를 ChatGPT 계정으로 씀 | 엔진을 만들 때 요청이 갈 호스트를 본다. ChatGPT 계정의 요청이 가는 주소도 본다 |
| 허용하지 않은 제공자로 하던 대화를 이어 감, `@ai`, Options의 테스트 단추 | 모든 요청이 같은 자리에서 엔진을 만든다 |
| 고친 `tool-policy.json`, 가져온 설정 | 상한은 판정할 때 겹친다 |
| 막힌 연결을 다른 인수로 부름(`copyTable`의 원본, `compareQueryResults`의 상대, 라이브러리 쿼리의 대상) | 그 연결의 상한도 본다. `runMonitoringChecks`는 상한이 있는 연결의 쿼리를 연결하지 않고 건너뛴다 |
| Agent 대신 MCP로 도구를 부름 | 같은 실행기와 같은 판정이다 |

## 구조

| 곳 | 하는 일 |
|---|---|
| `CompanyPolicyFile`(`registry`) | 파일의 자리. `ChromiteSwingApplication`이 플랫폼보다 먼저 부른다: 플랫폼이 연결 유형을 읽고 서비스가 MCP 서버를 시작하기 전이다 |
| `DBPCompanyPolicyReader`(`model`) | JSON을 값 하나씩 읽고 오류에 자리를 붙인다 |
| `DBPCompanyPolicy` | 이번 실행의 정책. 유형의 옵션(`getTypeOptions`), 연결의 판정(`judge`), 거절 문구(`getReadOnlyRefusal`), Agent의 제한(`getAgentRefusal`, `isAgentProviderAllowed`, `isAgentHostAllowed`, `getToolLimit`) |
| `DBPCompanyPolicyRule` | 규칙 하나와 연결의 주소 모으기 |
| `DBPConnectionType` | getter가 정책을 겹친 값을 돌려준다. `withoutPolicy()`는 사용자의 값만 가진 사본 |
| `DBPConnectionConfiguration` | `getConnectionType()`은 강제된 유형, `getOwnConnectionType()`은 사용자의 유형 |
| `DataSourceDescriptor` | `isConnectionReadOnly()`, `hasModifyPermission`, `isDefaultAutoCommit`에 정책을 겹친다. `isOwnConnectionReadOnly()`는 사용자의 값. 연결할 때의 판정을 끊을 때까지 지닌다 |
| `DataSourceSerializerModern`, `ConnectionTransfer`, `DataSourceProviderRegistry` | 사용자의 값만 쓴다. 회사의 유형을 목록에 더한다 |
| `SQLReadOnlyCheck`, `DBExecUtils`, `ReadOnlyConnectionGuard`, `AIToolExecutor` | 읽기 전용의 거절 문구. 판단은 `isConnectionReadOnly()` 그대로다 |
| `AIEngineDescriptor` | 제공자로 가는 모든 요청의 문: `createEngineInstance`가 정책이 거절한 제공자와 주소의 엔진을 만들지 않는다. 주소는 `AIEngineProperties.getRequestAddress()`다 |
| `AIAgentProviders` | 고를 수 있는 제공자(`getAllowedProviders`)와 거절 문구, `@ai`의 거절 |
| `AIToolPolicy` | `resolve`의 마지막에 상한을 겹친다. Options의 표, 실행기, `getAgentToolPolicy`, MCP 서버가 모두 이것을 부른다 |
| `AIToolOtherConnections` | 도구가 연결 인수 밖에서 쓰는 연결을 실행기에 알린다. 새 도구가 둘째 연결을 받으면 구현한다 |
| `AIMcpSettings` | `isEnabled()`가 정책을 겹친 값이라 서버가 시작하지 않는다 |
| `CompanyPolicyUi`(`ui.swing`) | 칸 잠그기, 시작할 때의 메시지 |
| `ToolWindow`, `ToolWindowDocking` | 끈 도구 창(`turnOff`)을 보이지 않고, 배치에 있었는지 기억해 되돌린다 |
| `AiAssistantPanel`, `AiOptionsPage`, `AiConfirmationDialog`, `OptionsDialog`, `MainFrame` | Agent의 제한을 보임 |
| `ConnectionTypesPage`, `ConnectionSettingsPanel`, `ConnectionRestrictionsDialog`, `AboutDialog`, `ObjectExplorerPanel`, `RegisteredServersPanel` | 정해진 값을 보이고 잠금 |

연결의 유형이나 읽기 전용을 읽는 새 코드는 평소의 getter를 부르면 된다. `getOwnConnectionType`, `isOwnConnectionReadOnly`, `withoutPolicy`는 **저장하거나 사용자의 값을 고치는 곳에서만** 쓴다.

파일에 새 절을 더할 때는 `DBPCompanyPolicyReader.readPolicy`에 키를 더한다. 앞 버전의 앱은 모르는 절이 있는 파일을 쓸 수 없는 파일로 보므로, 회사는 앱을 먼저 올리고 파일을 바꾼다.

## 설계 결정

- **설정을 고치지 않고 읽을 때 겹친다.** 사용자의 파일을 고치면 정책을 없애도 돌아오지 않고, 가져오거나 고친 파일이 정책을 이긴다.
- **평소의 getter가 정책이 걸린 값이다.** 사용자의 값이 필요한 곳은 저장하는 몇 곳뿐이다. 반대로 하면 정책을 부르지 않은 새 코드가 구멍이 된다.
- **키의 이름은 연결 유형 파일의 것이다**(`confirmExecute`, `writeHours` …). 제한의 값은 연결 파일의 것(`edit.data` …)이다. 같은 것을 두 이름으로 부르지 않는다.
- **두 규칙의 유형이 다르면 뒤의 것이 이긴다.** 오류로 하면 넓은 규칙 하나와 예외를 적을 수 없고, 겹치는지는 연결이 생겨야 드러난다. 파일을 읽는 순서와도 같다.
- **주소를 하나 고르지 않고 모두 본다.** 이기는 주소를 틀리게 고르면 구멍이 되고, 모두 보면 틀려도 더 막힌다.
- **판정을 저장하지 않는다.** 저장하면 사용자의 파일에 있는 답을 믿게 된다.
- **쓰기 허용 시간은 둘 다 본다.** 하루에 구간이 하나라서 둘의 겹침을 구간 하나로 보일 수 없을 때가 있다. 판단은 둘로 하고 화면에는 정책의 것을 보인다.
- **모르는 키는 오류다.** 잘못 쓴 `readOnly`를 넘어가면 없는 보호가 있는 것처럼 보인다.
- **모르는 제공자와 도구도 오류다.** 이름을 잘못 쓴 도구의 상한이 조용히 없어지면 안 된다. 그래서 새 버전에서 생긴 도구를 적은 파일은 앞 버전의 앱에서 쓸 수 없는 파일이 된다: 앱을 먼저 올린다.
- **도구의 상한은 가장 엄한 것이 이긴다.** 유형처럼 뒤의 규칙이 이기게 하면 넓은 규칙 하나가 앞의 막음을 푼다. 상한은 순서가 있는 값이라 엄한 쪽을 고르는 데 모호함이 없다.
- **상한의 값에 `AUTO`가 없다.** 아무것도 제한하지 않는 값이고, 사용자가 막은 것을 정책이 푸는 것처럼 읽힌다.
- **키의 이름은 사용자의 권한 파일의 것이다**(`runSql`, `@WRITE`, `CONFIRM`). 관리자는 자기 앱의 표를 보고 그대로 적는다.
- **주소는 호스트만 본다.** 회사가 막으려는 것은 어디로 보내느냐이고, 포트와 경로는 게이트웨이의 설정이다. 거절 문구에도 호스트만 적는다: 주소에는 비밀번호가 들어 있을 수 있다.
- **제공자를 거절하는 자리는 하나다.** 화면마다 막으면 `@ai`나 테스트 단추 같은 새 길이 빠진다. 화면은 그 판정을 보일 뿐이다.
- **Agent를 끄면 도구 창은 숨기고 명령은 꺼 둔다.** 없는 메뉴는 고장으로 보이지만, 꺼진 메뉴의 도움말은 까닭을 말한다. Options의 페이지는 켤 것이 없으므로 넣지 않는다.
- **자리를 환경 변수로 묻지 않는다.** 바꾼 환경으로 앱을 시작하면 정책이 없는 컴퓨터가 된다.

## 남은 것

- 회사가 주는 연결 목록.
- 조회한 행을 AI 제공자에게 보내지 않게 하는 옵션. 지금은 행을 돌려주는 도구를 이름으로 막거나 `@READ`를 막을 수 있을 뿐이다.
- `runSql`처럼 호출마다 분류하는 도구의 "실제 권한"은 위험한 호출이 막히는 것을 따로 말하지 않는다("위험한 호출은 확인"으로 보일 수 있다). 사용자가 `@DANGEROUS`를 막았을 때도 같다.
- 읽기 전용이 강제된 연결의 시작 쿼리와 데이터 가져오기가 거절될 때의 문구는 정책을 말하지 않는다(거절은 된다).

## 확인

회귀 테스트는 만들지 않았다. 앱에서 다음을 확인했다(파일의 자리만 시험용으로 바꿈).

| 확인한 것 | 결과 |
|---|---|
| 파일 없음 | 같은 순서(연결 만들기, 연결 대화상자, 제한, 연결 유형, About, 탐색기 메뉴, 내보내기, 거절)를 이 기능이 없는 앱과 있는 앱에서 돌림. 한국어·밝은 테마·150%와 영어·어두운 테마·100%에서 화면이 화소까지 같고, 쓴 연결·유형·설정 파일이 새로 만드는 ID와 시각을 빼면 같다 |
| 강제된 읽기 전용 | PostgreSQL, SQL Server, Oracle, SQLite에서 `INSERT`·`UPDATE`·`DELETE`·`CREATE`, 다시 연결한 뒤의 `DELETE`를 거절. 다른 연결로 다시 읽어 바뀐 것이 없다 |
| 쿼리 창 밖(PostgreSQL) | 결과 격자, `@include`, 탐색기의 삭제·이름 바꾸기·테이블 비우기, 유지 관리, 테이블 디자이너, Agent 도구, 스크립트 작업(작업 자신의 세션)과 데이터 복사 작업(직접·예약), 예약 쿼리, 시작 쿼리, 차트, 데이터 가져오기가 모두 거절 |
| 강제된 유형 | 쿼리 창과 스크립트 작업이 수동 커밋으로 시작, 연결 이름 입력, 쓰기 허용 시간 밖의 거절, 유형의 색 |
| 연결 대화상자 | 서버 칸, 포트, 직접 쓴 URL, 호스트 목록, URL 매개 변수, 드라이버 속성, SSH 터널의 원격 호스트, 기본 데이터베이스에 따라 잠기고 풀리며, 풀리면 사용자의 값이 돌아온다 |
| 주소의 형식 | 아래 표 |
| 피해 가는 길 | 연결 복사, 내보낸 연결 가져오기, 연결된 채 호스트 바꾸기, 다른 유형 고르기, 읽기 전용 끄기, 고친 `data-sources.json`과 `connection-types.xml`, 다른 프로젝트와 다른 작업 공간, 환경 변수 `ProgramData`를 바꾸고 시작하기 |
| 사용자의 파일 | 정책이 있을 때 연결과 유형을 저장한 파일이 정책 없이 저장한 파일과 바이트까지 같다. 설명만 고치면 설명만 달라진다. 정책을 없애면 사용자의 값이 돌아온다 |
| 쓸 수 없는 파일 | 빠진 괄호, 틀린 형식, 모르는 키, 새 버전, 빈 파일, 읽을 권한 없음, 같은 이름의 폴더, UTF-8이 아닌 파일 등에서 시작 메시지, 쓰기 거절, 조회, AI 요청과 MCP 서버의 거절. BOM이 있는 파일은 읽는다. `agent`와 `agentTools`의 틀린 값 스무 가지도 줄과 칸을 말한다 |
| Agent: 파일 없음 | 같은 순서(제공자 설정, 대화, 도구의 확인과 "항상 허용", 권한 표, MCP 서버, 도구 창)를 이 제한이 없는 앱과 있는 앱에서 돌림. 한국어·밝은 테마와 영어·어두운 테마에서 화면이 화소까지 같고(글 커서의 깜박임만 다름), 판정과 쓴 설정 파일이 ID와 시각을 빼면 같다 |
| Agent 끄기 | 도구 창, 메뉴, 도구 막대, 편집기 메뉴, Options, `@ai`, MCP 서버. 정책을 없애고 시작하면 도구 창의 자리와 설정 파일이 바이트까지 돌아온다 |
| 제공자와 주소 | 콤보, 하던 대화, 보내기, `@ai`, 테스트 단추. 이 PC에 띄운 가짜 제공자의 기록에 거절된 요청이 하나도 없다. 비슷한 호스트(`gw.corp.example.evil.test`), `허용한호스트@다른호스트`, 비운 주소(기본 서비스)를 거절 |
| 도구의 상한 | 사용자가 모두 자동 실행으로 둔 상태에서 PostgreSQL과 SQL Server의 연결: 확인 창, 막음, `runSql`의 `DROP`, 다른 연결 인수, 라이브러리 쿼리와 점검, MCP의 HTTP 호출. 막힌 `DROP`과 `INSERT` 뒤에 테이블이 그대로다. `tool-policy.json`은 바이트까지 그대로다 |

**주소의 형식.** MySQL(9.7), MariaDB, PostgreSQL, SQL Server, Oracle, ShardSphere의 드라이버에 URL과 속성의 형식 291가지(드라이버가 거절한 것 포함)를 주고 드라이버가 실제로 접속한 주소를 재서, 규칙이 모은 주소와 견주었다. 드라이버가 간
주소가 모두 들어 있다. HTTP 프록시를 거치는 Oracle URL 둘만 다르다: 프록시가 아니라 데이터베이스의 호스트를 모은다. 서버 칸 등에 적은 글, 칸에 옛 값이 남은 연결, 실행해 보지 않은
드라이버의 형식(jTDS, Sybase, CUBRID) 130가지는 기대하는 주소와 견주었다. 몇 가지:

| 적은 것 | 드라이버가 간 곳 | 모은 주소 |
|---|---|---|
| `jdbc:mysql://user:pw@h1:1111,user:pw@h2:2222/db` | h1:1111, h2:2222 | 같음 |
| `jdbc:mysql://user:pw@[h1:1111,h2:2222]/db` | h1:1111, h2:2222 | 같음 |
| `jdbc:mysql://u:p;q@h1:1111/db`(암호 `p;q`) | h1:1111 | h1:1111과 쓰이지 않는 u |
| `jdbc:mysql://h1/db?host=h2&port=2222` | h1:2222 | h1:2222, h1:3306, h2:2222 |
| `jdbc:mariadb://address=(type=master)(host=h1)(port=1111),h2:2222/db` | h1:1111, h2:2222 | h1:1111, h2:1111, h2:2222 |
| `jdbc:mariadb://h1/db`에 속성 `port=2222` | h1:3306 | h1:2222, h1:3306 |
| `jdbc:postgresql://h1:1111/db?PGHOST=h2` | h2:1111 | h1:1111, h2:1111, h2:5432 |
| `jdbc:sqlserver://h1:1111`에 속성 `serverName=h2` | h2:1111 | h1:1111, h2:1111, h2:1433 |
| `jdbc:sqlserver://h1;instanceName=INST` | h1:2222(서버가 알려 준 포트) | h1의 모든 포트 |
| `jdbc:oracle:thin:@h1,h2:2222;h3:3333/svc` | h1:2222, h2:2222, h3:3333 | 이 셋과 h1:1521, h1:3333 |
| `jdbc:oracle:thin:u/"p,q/r"@h1:1111/svc` | h1:1111 | 같음 |
| `jdbc:oracle:thin:@`에 속성 `server=h2:2222/svc` | h2:2222 | h2:2222, h2:1521 |
| `jdbc:shardsphere://h1:1111/db?alternateservers=(h2:2222)` | h1:1111, h2:2222 | h1:1111, h2에 1111, 2222, 25001 |
| `jdbc:mysql://h1/db`로 연결, 서버 칸 h1, 포트 칸 3307 | h1:3306(MySQL URL로 측정) | h1:3306, h1:3307 |
| 직접 입력, 서버 칸 h1, 포트 칸 3307 | h1:3307(기대) | h1:3307 |

macOS에서는 실행해 보지 않았다.

## 변경 이력

- 2026-12-26 최초 작성: 정책 파일, 연결 유형의 옵션, 연결 규칙 (작업 738).
- 2026-12-26 기본 포트를 고친 드라이버와 사용자가 등록한 드라이버의 포트 없는 주소에도 규칙이 걸리게 함 (작업 753).
- 2026-12-26 드라이버 설정의 URL 틀과 "기본 속성"에 적은 주소, "임베디드"로 바꾼 드라이버의 서버 칸도 봄. 클래스를 바꾼 드라이버의 포트 없는 주소는 어느 포트에나 맞음 (작업 754).
- 2026-12-26 Chromite Agent와 MCP 서버의 제한(`agent`), 도구 권한의 상한(`agentTools`) (작업 739).
