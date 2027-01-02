# LLM configuration

Model tiers, providers and embedding configuration.

Behavior and configuration are documented for users in `site/content/quickstart.adoc` and `site/content/config-reference.adoc`, which is the source of truth. This page keeps the implementation rationale and the traps worth knowing before changing the code.

Two named model configs via `@ModelName`, both provider-agnostic:
- **`primary`** - Primary model (any OpenAI-compatible provider; default endpoint: NVIDIA NIM, default chat model `nvidia/nemotron-3.5-super-vl-120b-a12b`; NIM stopped serving the two defaults before it, `z-ai/glm-5.3` on 2026-10-28 and `nvidia/nemotron-3-ultra-550b-a55b` by 2026-12-24, the second with a 404 while still listed, so trust a real call and not the model list; the measurements behind the choice are in the `ProviderKind` Javadoc).
  Pointed via the neutral `LLM_*` env vars (`LLM_BASE_URL`, `LLM_API_KEY`, `LLM_CHAT_MODEL`, `LLM_EMBEDDING_MODEL`, `LLM_TIMEOUT`).
- **`secondary`** - Same-provider chat model (openai provider, chat only).
  For the NVIDIA kind it is `qwen/qwen4-35b-a3b` on the primary's endpoint and key (chosen because it finishes multi-step tasks and does not act on instructions inside a fetched page, which `nvidia/nemotron-3.5-lightning-30b-a3b` did; the price is a lower rate limit, NIM refused 10 of 40 requests in a minute, and a refused turn goes on to Ollama), emitted by `LlmKindConfigSourceFactory` from `ProviderKind.secondaryChatModel()`, which also sets `qlawkus.model.secondary-enabled`.
  Overridable via `LLM_SECONDARY_CHAT_MODEL`, `LLM_SECONDARY_BASE_URL`, `LLM_SECONDARY_API_KEY`.
  A kind with no same-provider model leaves the tier disabled.
  It has its own breaker per workload (`SecondaryChatGuard`, one retry).
- **`fallback`** - Ollama, the local last resort, unchanged from before the secondary existed.
  Reached through `PrimaryChatGuard`/`EmbeddingGuard` once the primary has exhausted its retries and the circuit breaker opens, and through `SecondaryChatGuard` when the secondary fails.
  A same-provider tier does not survive a provider outage, which is why Ollama stays last; see [resilience.md](resilience.md).
- The chain is primary, then secondary (when enabled), then Ollama. `fallback-on-reject=false` (batch) stops the chain at the primary when the bulkhead rejects; a 404 or 410 on the primary moves to the next tier at once, a 401 or 403 stops there (see [resilience.md](resilience.md)).
- A chat request may pin one of those names for a single turn (`qlawkus.model.chat-tiers`). `ApiResource` refuses an unknown, unpermitted or unconfigured tier before the turn opens. The choice travels in the request: `TierPin` puts it in the `ChatRequestParameters` of `AgentService`, which the AI service repeats on every model call of the turn, and `FallbackChatModel` and `FallbackStreamingChatModel` take it off before a provider sees it. Do not move it to a thread local or a map by conversation: a streamed tool round continues on another thread, and two requests of one conversation can wait in line. A pinned tier never falls back. Only the calls of the agent itself are pinned, not the reply language call or a compaction.

**Redaction sits on the messages, not on the wire** (`redaction.Redaction`, `site/content/redaction.adoc`). One provider can be served by clients with no transport in common: in quarkus-langchain4j 2.0.0 the synchronous Ollama model, the Ollama decision model and the OpenAI Responses mode bypass the REST client that streaming and chat completions use, so a filter on that client let them through. Every text that leaves for a provider passes one of these places:
- `ModelTiers` produces the chat tiers under `@ModelTier`, wrapped in `TierChatModel` and `TierStreamingChatModel`, which count every answer and hide values when redaction is on. It picks the `TierSource` of the active native prefix at start. The OpenAI compatible source is the first one: it injects the named `primary`, `secondary` and `fallback` models. Inject a tier with `@ModelTier`, never `@ModelName`: the build refuses any `@ModelName` model injection outside the beans declared by `BareModelBuildItem` (`ClientProcessor.requireModelTiers`), but it sees injection points only, not a programmatic lookup. `ActiveModel` is the one reader of the kind, the native prefix, the model, the key and the timeout.
- `FallbackEmbeddingModel` for embeddings, `NvidiaDecisionModel` and `DecisionProviders` for decisions, `TtsRouter` for speech. They call `Redaction.hide(String)`. A new path to a provider calls it too.
- `HiddenRequest` refuses a message or content type it does not know, so an upgrade that adds one fails a request instead of sending it.
- The values behind the placeholders live as long as the request. Nothing keeps a table of them.

Dev mode: Dev Services auto-provisions Ollama (no `.env` needed).
Prod: Requires `LLM_API_KEY` in `.env`.

**Config source factories cannot see each other.** SmallRye hands a `ConfigSourceFactory` only the sources that exist before any factory runs, whatever the priorities (measured with two probe factories: the lower-priority one never saw the other's output). `LlmKindConfigSourceFactory` derives the embedding model's key, endpoint and the secondary tier from the kind and the primary key, so a value that lives only in the keystore (what the console wizard writes) was invisible to it: the chat model got its key from the keystore source at lookup time, the embedding model got the `no-key` placeholder against the OpenAI endpoint, and every turn failed on retrieval. `KeystoreSecretConfigSourceFactory.withStoredSecrets` wraps the context the kind factory reads, at the keystore's ordinal; any new factory that derives config from other values and should honor stored secrets must read through it. `KeystoreProviderKindTest` pins the case.

**A kind never fails the start for what it lacks.** `LlmKindConfigSourceFactory` runs while the configuration is read, so an exception there takes down the console too, where the owner would undo the choice. A kind with no embedding model gets the OpenAI-compatible endpoint of the fallback tier's Ollama, with the placeholder key and never the key of the chat provider.

Embedding dimension comes from the provider kind (`ProviderKind`; NVIDIA `nemotron-3.5-embed-1b` is 2048, the others 1024) and can be overridden with `EMBEDDING_DIMENSION`.
The pgvector column follows it: the repeatable `R__embedding_dimension` migration is keyed on the dimension and the model name through Flyway placeholders (a repeatable migration is checksummed after placeholder replacement, so either change re-applies it), records the model that produced the vectors in `embedding_model_marker`, keeps vectors that still match both and clears the rest (a new model at the same dimension included, #527), and `store.pg.EmbeddingBackfill` re-embeds the cleared rows from their text after boot, on the `batch` workload. An `InvalidRequestException` for a batch is first checked against a fixed probe text: a rejected probe means the model (retired, misconfigured) and stops the run, otherwise the batch goes row by row and the refused ids are excluded from the rest of the run, which is what lets the loop end (#813). Any other exception still stops the run, so an outage never becomes one request per row.
The markdown backend checks the model name (`.embeddings.model` sidecar), chunk text and vector length. `LlmKindConfigSourceFactory` emits `qlawkus.embedding.vector-size` for this offline check even for providers that reject a `dimensions` request parameter. Keep `qlawkus.embedding.dimensions` absent for those providers.
NVIDIA retired the previous default, `nv-embedqa-e5-v5`, on 2026-08-25 (#357): every turn failed with 410, since active memory embeds the query first (today the turn goes on without recall).
Its successor `nemotron-3-embed-1b` was retired on 2026-11-23 and failed the same way (#527).

Cost estimation is opt-in via `qlawkus.cost.enabled`.
`model/TokenPriceCostEstimator` prices the token counts quarkus-langchain4j already reports, which is what turns on its `gen_ai.client.estimated_cost` metric.
Off by default on purpose: an estimate is indistinguishable from a measurement once it reaches a dashboard, so a default price would be a confident wrong number.
A distribution with tiered or committed pricing supplies its own `CostEstimator` at the default priority and is consulted first.

Cached input, cache writes and thinking tokens, as of quarkus-langchain4j 2.0.0 and langchain4j 1.24.0:

- `model/TokenUsageNormalizer` is the single place that normalizes provider `TokenUsage` values before `UsageRecorder`, `TokenPriceCostEstimator`, `FallbackChatModel` and `AgentStream` read them. It delegates cache extraction to upstream's `CacheTokenUsageResolver` (which discovers `OpenAiCacheTokenUsageExtractor` in `quarkus-langchain4j-openai-common`, `AnthropicCacheTokenUsageExtractor`, and `AiGeminiCacheTokenUsageExtractor`) and reads provider conventions from `TokenUsageSemantics` beans (`OpenAiTokenUsageSemantics` in `client`).
- `CacheTokenUsageResolver` returns `CacheTokenUsage(read, write)` but does not say whether cache counts are inside `inputTokenCount()` or beside it, and does not carry thinking tokens. `TokenUsageSemantics` carries that per-provider rule: OpenAI-compatible has cached reads, cache writes and reasoning inside input/output (`OpenAiCacheTokenUsageExtractor` leaves `cacheCreationInputTokens` null, so `OpenAiTokenUsageSemantics.cacheWriteTokens` supplies it when present); Anthropic has cache reads and writes beside input; Gemini has thinking tokens beside output.
- Normalized counts always place `cachedInputTokens` and `cacheWriteInputTokens` inside `inputTokens`, and `thinkingTokens` inside `outputTokens`, so existing providers keep the exact same totals and pricing. Plain `TokenUsage` (Ollama) with no matching semantics leaves cache and thinking counts `null` (`unknown` in `AgentTurn` logs).
- `model/IncompleteResponseException` is a `NonRetriableException` thrown by `FallbackChatModel` and `FallbackStreamingChatModel` when an answer has no non-blank text and no tool calls with finish reason `LENGTH`, `CONTENT_FILTER` or `OTHER`. It is not retried, does not open a breaker, does not fall back, and `ModelProblems.ownerReply` turns it into a clear reply. Text cut by `LENGTH` (including streamed replies that sent non-blank partial text before a blank final event) and tool calls are still delivered.
- Upstream `MetricsChatModelListener` runs inside the underlying `@ModelName` model before `TierChatModel` returns, so it still reads raw `inputTokenCount()`/`outputTokenCount()` for `gen_ai.client.token.usage`; it calls `CostEstimatorService`, so `gen_ai.client.estimated_cost` gets the normalized cost including cache writes.
- No marker is sent. OpenAI-compatible chat completions have none in the extension; `prompt-cache-key` exists only for the OpenAI Responses mode, which Qlawkus does not use, and `cache-system-messages` only for Anthropic.

## Dependency versions (do NOT conflate the two langchain4j namespaces)

| What | Version | Where set |
|------|---------|-----------|
| Quarkus platform | `4.0.1` | `quarkus.platform.version` in root `pom.xml` |
| quarkus-langchain4j (Quarkiverse extension) | `2.0.0` | root `pom.xml` property `quarkus-langchain4j.version`, ahead of the platform (see below) |
| Upstream `dev.langchain4j` core (transitive) | `1.24.0` | same BOM - do not set |
| Upstream beta modules (`langchain4j-skills`, `langchain4j-pgvector`, `langchain4j-agentic`) | `1.24.0-beta34` | same BOM - do not set |

The Quarkiverse **extension** version (`2.0.0`) and the upstream **library** version (`1.24.0`) are different namespaces: `2.0.0` is NOT a langchain4j-core version.
The `quarkus-bom` manages neither.
The root pom imports `io.quarkiverse.langchain4j:quarkus-langchain4j-bom` at `quarkus-langchain4j.version` first, so it wins over the platform's copy (the platform ships an older one with `4.0.1`); the platform's `quarkus-langchain4j-bom` import stays after it for everything else the platform aligns.
That Quarkiverse BOM transitively imports the `langchain4j-bom`, which pins every `dev.langchain4j:*` artifact.
So when adding an upstream module (e.g. `langchain4j-skills`, or `dev.langchain4j:langchain4j` for `InMemoryEmbeddingStore`), add it with **no `<version>`** - the BOM resolves it.

The override is temporary: drop the Quarkiverse import (and the property) once the Quarkus platform ships quarkus-langchain4j >= 2.0.0. To move ahead again, bump `quarkus-langchain4j.version`; declaration order decides which BOM wins. Re-verify any time with:

```bash
mvn dependency:tree -pl client/runtime -Dincludes='dev.langchain4j'
```

**Context windows.** `FallbackChatModel` fits each call to the tier's window (`ContextBudget.fit`) inside `callPrimary`, `callSecondary` and `ollama`, so a retry or a fallback is measured against the tier that actually gets it. The fallback window defaults to the Ollama `num-ctx` because Ollama truncates an over-long prompt from the front instead of refusing it: the system prompt and the tool definitions vanish and the model answers nonsense or invalid tool calls, with no error to classify. `ContextOverflowException` extends langchain4j's `NonRetriableException`, which `PrimaryChatGuard.NON_RETRYABLE` already skips, so an oversized call is neither retried nor sent down the chain. The estimate is deliberately coarse (three characters a token, plus the tool specifications' JSON); a provider tokenizer would tie `client` to one provider. Only tool results are cut, always from their original text, so repeated passes never stack markers; a repeated read that points to a cut result is replaced (`RereadGuard`, see [cognition-memory.md](cognition-memory.md)). `ModelProblems.isContextOverflow` matches provider phrases on a 400 or 413 without ever repeating the text.

**Token tables.** `langchain4j-open-ai` brings `jtokkit` for `OpenAiTokenCountEstimator`, and `quarkus-langchain4j-openai` bundles its four tables (6.6 MB) in every native image. `TokenizerTablesProcessor` takes them out when the package is built, unless a class in the application index uses the estimator or the library. Tests and dev mode still see the tables, so an estimator that reaches the library in some other way fails only in the packaged application.

## Anthropic (`model-anthropic`, capability `model.anthropic`)

The optional `model-anthropic` module wraps `quarkus-langchain4j-anthropic` 2.0.0 with two named models (`anthropic-primary` and `anthropic-secondary`, both provider `anthropic`), keeping the OpenAI-compatible `primary`/`secondary` models and the shared Ollama `fallback` in the same image.

- `LlmKindConfigSourceFactory` checks whether `AnthropicTierSource` is on the classpath. When present, it enables only the selected client and sets `enable-integration=false` on the other kind's named models, because quarkus-langchain4j 2.0.0 throws at `RUNTIME_INIT` on a dummy or missing key unless disabled. When absent, no `quarkus.langchain4j.anthropic.*` keys are emitted, the OpenAI clients stay off and `ModelTiers.pick` fails at start with a message naming `model.anthropic`; the setup wizard offers Claude only when a `TierSource` answers `anthropic`, so the owner cannot lock the console out.
- `OpenAiTierSource` and `AnthropicTierSource` inject `Instance<ChatModel>` / `Instance<StreamingChatModel>` so `TierSource.kind()` answers without building any model. `AnthropicTierSource` delegates `fallback` to `OpenAiTierSource` without duplicating its `@ModelName("fallback")` injection points.
- `AnthropicModelCustomizers` sets `maxRetries(0)` (the extension config rejects values below 1, and `PrimaryChatGuard`/`SecondaryChatGuard` own retries) and clears `temperature`, `topP` and `topK` on both blocking and streaming builders. In 2.0.0, `AnthropicRecorder.modelRejectsSamplingParameters` skips `claude-haiku-5-5`, so the customizer is required to avoid sending `0.7`/`1.0` defaults. `AnthropicTierSource.sanitize` also drops per-request sampling parameters and `ToolChoice.REQUIRED`.
- Defaults in `model-anthropic/runtime/src/main/resources/META-INF/microprofile-config.properties`: `max-tokens=16000`, `cache-tools=true`, `cache-system-messages=true`, `cache-automatically=true`, `disable-beta-header=true`, `thinking.send-thinking=false`, and no `thinking.type`. `midConversationSystemMessages` stays `false` so `AnthropicMapper` hoists all system messages into `system` without dropping text.
- `AnthropicTokenUsageSemantics` sets `cacheBesideInput()=true` (thinking stays inside output). `AnthropicStreamErrors` maps mid-stream `AnthropicStreamingException` error types (`authentication_error`, `permission_error`, `not_found_error`, `invalid_request_error`, `rate_limit_error`, `overloaded_error`, `api_error`) onto HTTP-backed LangChain4j exceptions (including 529 as transient `InternalServerException`).
- `ClientDeadline` is inactive for `anthropic` because `AnthropicModelCustomizers` already turns client retries off.
- Anthropic has no embeddings; `ProviderKind.ANTHROPIC` sets `embeddingModel=null` so embeddings use the local Ollama unless `LLM_EMBEDDING_KIND` is set, and `LlmKindConfigSourceFactory` never reuses a chat key when `embKind != kind`.
- Keystore isolation: Anthropic uses `quarkus.langchain4j.anthropic."anthropic-primary".api-key` (never the OpenAI alias), so switching between providers does not leak the previous key.
