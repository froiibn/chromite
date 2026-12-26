# AI 제공자와 모델 목록

## 목적

Chromite의 AI 기능(SQL 생성, AI 채팅)이 어느 서버에서 모델 목록과 모델 정보를 받는지 정리한다.
Chromite는 사용자가 연결한 AI 제공자 외의 서버로 요청을 보내지 않는다. upstream DBeaver는 모델 정보를
DBeaver가 운영하는 카탈로그(`https://dbeaver.com/info/ai_models_api.json`)에서 받았는데, Chromite는 이를 제거했다.

## 결정 사항 (2026-11-06 사용자 결정)

- dbeaver.com AI 모델 카탈로그를 제거한다. 모델 목록은 사용자가 연결한 제공자에서 받는다.
- 앞으로 Claude와 ChatGPT를 구독 계정 로그인과 API 키로 연결할 예정이다(아래 "향후 작업"). 이번 작업에는 포함하지 않는다.

## 구조

| 구성 요소 | 위치 | 역할 |
|---|---|---|
| AI 엔진 등록 | `plugins/com.seizia.chromite.model.ai/plugin.xml` | OpenAI(`OpenAIEngine`), GitHub Copilot(`CopilotEngine`, [copilot-provider.md](copilot-provider.md)), Ollama(`OllamaCompletionEngine`), Anthropic(`AnthropicCompletionEngine`, 2026-11-07, [ai-agent.md](ai-agent.md) "엔진"), vLLM과 Google Gemini(`ChatCompletionsEngine`, 설정은 `VllmProperties`·`GeminiProperties`, [ai-agent.md](ai-agent.md) "Chat Completions 엔진") |
| 설정 화면 | `plugins/com.seizia.chromite.ui.swing/.../AiOptionsPage.java` | Options > Chromite Agent의 제공자 탭. 제공자마다 양식 하나(`ProviderForm`): 모델 콤보(직접 입력 가능), Ollama와 vLLM의 컨텍스트 크기([ai-agent.md](ai-agent.md) "설정 (Tools > Options > Chromite Agent)") |
| 엔진 공통 | `model.ai/.../engine/BaseCompletionEngine.java` | 컨텍스트 크기(설정값), 요청 temperature |
| 모델 정보 | `model.ai/.../engine/AIModel.java`, `AIModelFeature.java` | 이름, 컨텍스트 크기, 입출력 한도, 기능(CHAT, STREAMING, TOOL_CALL, REASONING, VISION 등) |
| 요청 조립 | `model.ai/.../impl/AIEngineRequestFactory.java` | 컨텍스트 크기를 모르면 `AIConstants.DEFAULT_CONTEXT_WINDOW_SIZE`(16384)를 쓴다(240~248행) |

DataDam AI 엔진(`DDAIEngine`, 제품 피처에 없던 `model.datadam` 번들)은 2026-12-19 DataDam과 함께 지웠다
([datadam-removal.md](datadam-removal.md)).

## 엔진별 모델 목록과 모델 정보

| 엔진 / 연결 방식 | 모델 목록 요청 | 응답에서 쓰는 값 | 없는 값 |
|---|---|---|---|
| OpenAI, API 키 | 설정한 base URL의 `GET models`(기본 `https://api.openai.com/v1/models`). `OpenAiClientBase.getModels()` 79~81행, `OpenAIEngine.getModels()` 76~86행 | `id`, `context_length`(OpenAI 호환 서버가 줄 때만). 기능은 공식 엔드포인트면 모델 ID로 추정(`OpenAIModels.detectModelFeatures`), 아니면 CHAT·STREAMING | 공식 OpenAI API는 `context_length`를 주지 않는다. 컨텍스트 크기는 사용자 설정, 없으면 16384 |
| OpenAI, ChatGPT 계정 로그인 | `GET https://chatgpt.com/backend-api/codex/models?client_version=...`. `OpenAIAccountAuthenticator.listModelDetails()` 252행 이후 | `slug`, `visibility`(`list`만 표시), `priority`(정렬), `context_window` | 기능은 모델 ID로 추정 |
| GitHub Copilot | GitHub 실행 파일의 `models.list`와 늘 있는 `auto`. `CopilotEngine.getModels()` | `id`, `capabilities.limits`(컨텍스트 크기), `capabilities.supports.toolCalls`, `policy`(꺼진 모델을 뺌) | 요청에 쓰는 컨텍스트 크기는 기본값([copilot-provider.md](copilot-provider.md) "알려진 차이") |
| Ollama | `<base URL>/api/tags`. `OllamaClient` 67행 | `name` | 컨텍스트 크기는 사용자 설정 |

ChatGPT 계정 방식은 목록 API가 있으므로 내장 정적 모델 목록을 두지 않았다. 세 방식 모두 목록 API가 있어 정적 목록이 필요 없다.

### 컨텍스트 크기

- 실행 중에는 제공자 설정의 값만 쓴다. 모델을 고르거나 바꿔도 이 값은 바뀌지 않는다.
- 설정 화면에는 Ollama와 vLLM에만 컨텍스트 크기 칸이 있다(`AiOptionsPage.ProviderForm.hasContextSize()`). 사용자가 띄운 서버의 크기는 Chromite가 알 수
  없기 때문이다. 1 이상의 정수만 저장된다.
  - Ollama: 기본 30000이고 요청의 `num_ctx`로도 간다. 칸을 비우고 저장하면 전의 값을 둔다.
  - vLLM: 비워 둘 수 있다. 비어 있으면 Test가 서버의 모델 목록이 준 크기(`max_model_len`)를 채운다.
- Anthropic은 설정에 값이 없으면 200000이다(`AnthropicProperties.DEFAULT_CONTEXT_WINDOW_SIZE`).
- 값이 없을 때: Chromite Agent 채팅은 vLLM 8192, 그 밖의 제공자 128000으로 본다(`AIAgentProviders.getContextTokens()`). `AIAssistantImpl`로 보내는
  요청은 16384로 본다(`AIEngineRequestFactory`).

### temperature

- 저장한 temperature를 보낸다. 비워 두면 보내지 않는다(서버 기본값).
- 일부 모델(예: 추론 모델)은 temperature를 거부한다. 카탈로그가 없으므로 미리 알 수 없다. 대신 제공자가
  "Unsupported parameter ... temperature" 오류를 돌려주면 클라이언트가 temperature를 빼고 한 번 더 보내고, 그 모델을 기억한다
  (`OpenAIClientResponses` 107~110·146~149행, `MODELS_WITHOUT_TEMPERATURE`).

### 이미지 입력

- GitHub Copilot에는 이미지를 보내지 않는다([copilot-provider.md](copilot-provider.md)).
- OpenAI 목록에는 이 정보가 없어 이미지 입력을 허용으로 본다. 모델이 이미지를 지원하지 않으면 제공자가 오류를 돌려준다.

### 모델 이름 직접 입력

- 설정 화면의 모델 콤보는 편집할 수 있어(`AiOptionsPage.ProviderForm`의 `modelCombo`) 목록을 받지 못해도 모델 이름을 입력할 수 있다. 처음 목록은 설정한
  모델과 알려진 이름(`AIAgentProviders.getSuggestedModels()`)이고, Test가 성공하면 제공자가 준 이름이 더해진다.
- 채팅의 모델 목록 끝에도 "모델 이름 직접 입력"이 있다([ai-agent.md](ai-agent.md) "입력 상자").
- 목록에 없는 이름을 입력해도 컨텍스트 크기는 그대로다. Ollama와 vLLM은 필요하면 사용자가 크기를 고친다.

## 설계 결정과 이유

- **제3자 카탈로그를 쓰지 않는다.** 사용자는 OpenAI나 GitHub를 골랐는데 dbeaver.com에도 요청이 가는 것은 사용자가 알 수 없는 부수 요청이다.
  Chromite는 DBeaver Corp 서버에 의존하지 않는다([telemetry.md](telemetry.md)).
- **새 원격 메타데이터 출처를 만들지 않는다.** 모델 정보는 제공자 목록 API가 주는 것만 쓰고, 없는 값은 보수적 기본값과 사용자 설정으로 채운다.
- **내장 정적 모델 목록을 두지 않는다.** 모든 연결 방식에 목록 API가 있고, 정적 목록은 금방 낡는다.
- **컨텍스트 크기를 모르는 채로 두지 않는다.** 카탈로그가 없어 실행 중에 크기를 다시 찾을 수 없다. 사용자의 서버(Ollama, vLLM)는 설정 화면의 칸으로
  받고, 나머지는 위 "컨텍스트 크기"의 정해 둔 값을 쓴다.

## upstream 대비 변경점

- 삭제한 클래스: `AIModelCatalog`(다운로드, 7일 캐시, 재시도), `AIModelCatalogEntry`(카탈로그 항목과 보강 로직), `CopilotModels`(카탈로그 조회).
- 삭제한 메서드: `BaseCompletionEngine`의 `getCatalogProviderId`, `getModelCatalog`, `getCachedModelCatalog`, `getCachedCatalogEntry`,
  `findCatalogEntry`, `mapModels`. `OpenAIEngine`의 `getCatalogProviderId`, `findCatalogEntry` 재정의.
  `OpenAIModels`의 `CATALOG_PROVIDER_ID`, `getModelByName`, `findCatalogEntry`, `isTemperatureEditable`, 카탈로그 항목을 받던 `fromApiModel`.
  `CopilotModel.toAIModel(AIModelCatalogEntry)`. `OpenAIAccountAuthenticator.listModelDetails(DBRProgressMonitor, OpenAIProperties)`.
  `OpenAIProperties`·`CopilotProperties`의 `getConfiguredContextWindowSize`, `getEffectiveContextWindowSize` 재정의,
  `CopilotProperties.getEffectiveTemperature`, `CopilotCompletionEngine.temperature()` 재정의.
- 삭제한 기능 값: `AIModelFeature.PDF_INPUT`, `STRUCTURED_OUTPUT`, `TEMPERATURE_UNSUPPORTED`(카탈로그만 채웠다).
- 바뀐 동작: 컨텍스트 크기를 카탈로그에서 채우지 않는다(위 "컨텍스트 크기").
- 테스트: 카탈로그 전용 테스트 `OpenAIModelCatalogTest`를 삭제하고, 다른 AI 테스트에서 카탈로그 픽스처와 카탈로그 검증을 뺐다.

## 사용자가 알아챌 수 있는 변화

- 공식 OpenAI API(API 키)의 컨텍스트 크기는 모델별 실제 값이 아니라 정해 둔 값이다(위 "컨텍스트 크기").
- temperature를 지원하지 않는 모델에서도 설정 화면의 temperature 칸이 비활성화되지 않는다. 요청은 위 재시도로 처리된다.
- 공식 OpenAI의 텍스트 전용 모델에 이미지를 붙이면, 요청 전에 막히지 않고 제공자 오류로 실패한다.

## 향후 작업

- Claude와 ChatGPT를 구독 계정 로그인과 API 키로 연결한다. 모델 목록은 연결한 제공자의 목록 API에서 받는다는 이 문서의 원칙을 따른다.
- 현재 ChatGPT 계정 방식은 OpenAI 엔진의 인증 방식 중 하나다(`OpenAIProperties.AUTHENTICATION_CHATGPT_ACCOUNT`).
  계정 모델 목록 요청에는 `originator: dbeaver` 헤더가 붙는다(`OpenAIAccountAuthenticator`). 새 연결 작업에서 함께 검토한다.

## 변경 이력

- 2026-12-27 컨텍스트 크기와 모델 이름 직접 입력을 지금의 Swing 화면과 코드대로 고치고 엔진에 vLLM과 Gemini를 넣음(작업 777).
- 2026-12-27 구조의 설정 화면을 지금의 Swing 화면(`AiOptionsPage`)으로 고침: 지운 번들과 클래스를 가리켰다(작업 773).
- 2026-12-27 GitHub Copilot의 모델 목록에 `auto`(작업 772, [copilot-provider.md](copilot-provider.md) "설정").
- 2026-12-25 옛 Copilot 엔진을 지우고 Copilot SDK 제공자로 바꿈(작업 36, [copilot-provider.md](copilot-provider.md)).
- 2026-12-21 엔진의 오류 글(ChatGPT 계정 로그인의 오류 본문, Chat Completions의 JSON이 아닌 도구 호출 인수, JSON이 아닌 HTTP 오류 본문)을 자를 때
  두 반쪽 문자를 가르지 않음(결함 654, [ai-agent.md](ai-agent.md) "모델에 가지 않는 글의 자르기").
- 2026-12-21 대화 기록을 토큰 예산에 맞춰 줄일 때(`ChatTruncator`) 메시지를 두 반쪽 문자 사이에서 자르지 않음(결함 653,
  [ai-agent.md](ai-agent.md) "두 반쪽 문자를 가르지 않는 자르기").
- 2026-12-19 DataDam AI 엔진 문단을 삭제 사실로 고침(작업 505, [datadam-removal.md](datadam-removal.md)).
- 2026-11-07 Anthropic 엔진 추가(모델 목록은 `GET /v1/models`, 이 문서의 원칙대로 정적 목록 없음). 도구 사용·에이전트는 [ai-agent.md](ai-agent.md).
- 2026-11-06 문서 작성. dbeaver.com AI 모델 카탈로그를 제거하고 모델 목록과 메타데이터를 제공자에서만 받도록 바꿨다.
