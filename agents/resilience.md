# Resilience, workloads, shutdown and single instance

Fault tolerance, model workloads, the shutdown drain and the instance lock.

Behavior and configuration are documented for users in `site/content/operations.adoc` and `site/content/architecture.adoc`, which is the source of truth. This page keeps the implementation rationale and the traps worth knowing before changing the code.

## Resilience & Health

Fault tolerance is `smallrye-fault-tolerance` throughout; no hand-written retry or breaker remains in the reactor. Where a guard is applied matters far more than which annotation it uses, and there is one hard rule.

**Never put `@Retry`, `@CircuitBreaker` or `@Fallback` on `AgentService`.** The upstream quarkus-langchain4j fault-tolerance guide shows exactly that pattern, and it is wrong for a method that declares `tools`: the annotation wraps the whole ReAct loop, so a transient failure on a later turn replays tool calls that already succeeded on an earlier one, silently duplicating their side effects (quarkiverse/quarkus-langchain4j#2744).
Guards belong on the underlying `ChatModel`/`StreamingChatModel`, where a retry replays only the one failed model call.
The rule is repeated in the `AgentService` javadoc, but that copy only reaches someone already editing the file the annotation must stay out of.

**Model resilience is programmatic, not annotated.** `model/PrimaryChatGuard` and `model/EmbeddingGuard` build a `TypedGuard` instead of using `@CircuitBreaker`, because a CDI interceptor cannot serve the streaming path: it is callback-based, so the failure never crosses the interceptor boundary.
Both are `@Startup`, so the breaker is registered before first use, and both name their breaker through `ModelFallbackConfig.CIRCUIT_BREAKER_CHAT` / `_EMBEDDING`.
That name is the lookup key `ModelReadinessCheck` reads.

**One owner for retries, and why a timeout needs a deadline of its own.** `PrimaryChatGuard`, `SecondaryChatGuard` and `EmbeddingGuard` own the retries, with `qlawkus.model.retry-max-duration` as the budget of one call (`RetryBudget` refuses a value not longer than the initial delay, because the guards are built at startup and FT would otherwise stop the boot in its own words). The provider client has a retry underneath that nobody asked for: langchain4j's `RetryUtils` repeats any failure once, a 5xx and a timeout alike, and `quarkus.langchain4j.openai.*.max-retries` cannot switch it off (deprecated, validated above zero in 2.0.0, and 1 means one repeat). So one guard attempt is two requests on the wire, and a primary that never answers cost two client timeouts before the next tier spoke.
A timeout is turned into `ModelTimeoutException` at the call (`ModelTimeoutException.guarding`, which reads the cause chain: a refused connection is the same `ProcessingException` class, so the type alone cannot tell them apart; the native image reports the timeout as an interrupted wait). The retry aborts on it and the breaker still counts it, since it is not in `skipOn`. The provider's own repeat is cut by `ClientDeadline`: `RetryUtils` checks only the thread's interrupt flag, and sleeps 500 ms or more before the second request, so an FT timeout set 400 ms after the client timeout lands inside that sleep and abandons the repeat. It wraps only the blocking call, since the streaming model has no such retry and a deadline around a stream would cut a long healthy generation. If the client timeout fires late the interrupt misses the sleep and the provider repeats as before: slower, never wrong, and `PrimaryTimeoutFallbackTest` counts the requests so a langchain4j upgrade that changes the sequence turns it red. A caller with a shorter limit of its own needs the same pair of interrupts: one `@Timeout` of 4 seconds around the language decision made the owner wait 49, because the provider repeated the call and then the next tier answered it. `ReplyLanguageModel` ends the repeat 400 ms later, and an interrupt that comes before the client timeout becomes `AbandonedCallException`, which no guard retries or sends to another tier (`ReplyLanguageDeadlineTest`). Do not "fix" this by adding `ProcessingException` to the abort list: that stops retrying a refused connection, which must keep retrying. The one exception is an embedding of the interactive workload (`UnreachableEmbeddingException`): a kind without embeddings points at a local Ollama that may not exist, and every turn until the breaker opened waited minutes for it, again after each reset. Batch embeddings still retry.

When a 429 or 503 includes provider pacing headers, `PrimaryChatGuard`, `SecondaryChatGuard` and `EmbeddingGuard` honor them via `RateLimitAwareBackoff` (`CustomBackoffStrategy`) and `RateLimitHeaders`, which read `QuarkusHttpException` (preserved under `RateLimitException` and `InternalServerException` in `quarkus-langchain4j` 2.0.0) or `WebApplicationException`: `Retry-After` on 429 or 503, and `x-ratelimit-reset-requests`, `x-ratelimit-reset-tokens` (choosing the exhausted bucket when `x-ratelimit-remaining-*` identifies one, or the longer reset), `ratelimit-reset`, or `x-ratelimit-reset` on 429. Every wait is capped by `qlawkus.model.retry-max-delay` and remaining `qlawkus.model.retry-max-duration`, falling back to exponential backoff when no valid header applies.
`ModelDiagnostics` reads the primary breaker through `PrimaryCircuit`, a lookup by name like the gauge and the readiness check.

The programmatic API is also the only caller of `SpiAccess.get()`, and that has a native-image consequence worth knowing before touching either guard.
`SpiAccess$Holder` resolves the fault-tolerance SPI through `ServiceLoader` and keeps only an implementation whose `applies()` returns true, which the CDI one answers by calling `CDI.current()`.
Quarkus runs `STATIC_INIT` (Arc startup included) at image build time in native, so the holder usually initializes there and the instance is baked in - but whether the analysis reaches it before Arc is up varies between builds, which showed up as an intermittently red native build.
`ClientProcessor` therefore pins the holder to runtime initialization **and** registers the `Spi` service provider; both are required, since deferring it without the registration moves the lookup into an image that resolves services only from explicit registrations, and the app then fails at boot.
The annotation-driven path never hits any of this: it compiles to generated interceptors that do not call `SpiAccess`.

**Outbound HTTP goes through Quarkus REST Client by default.** A REST Client interface (`@RegisterRestClient`, typed request and response records, Jackson) gives timeouts, TLS, proxy, redirects, metrics and tracing through `quarkus.rest-client.<key>.*`, and maps statuses with a `@ClientExceptionMapper` that returns `HttpRetryClassifier.classify(response)`.
Hand-written HTTP (`java.net.http`, a raw Vert.x client) needs a stated reason in the code or here, such as a per-call URL policy that REST Client cannot express.
Still on hand-written HTTP only where a thin policy layer must run before connect and on each redirect hop: `OutboundPolicy` for skill-hub fetches (the GET itself is `SkillHubFetchClient` via `@Url`) and `TelemetryHttp` until the REST Client migration lands.
Inbound messaging media uses `MediaDownloadClient`.
Telegram Bot API calls (including `sendAudio`) go through `TelegramBotClient`.
A base URL that is configuration per call (each TTS provider has its own) is passed with `@Url`; the interface's configured URL is then only the mandatory default.

**The search backend pauses instead of retrying.** `WebSearchProvider` puts a `@CircuitBreaker` on the engine call, not on the tool, because the tool is never intercepted (see telemetry).
Its `skipOn` excludes `WebSearchUnconfiguredException`, so a missing endpoint never pauses a backend that was not reached.
The breaker is shared by the whole application, so a test class that fails the backend three times in a row must start each test with a successful search or use its own test profile.

**HTTP clients retry on one exception type.** Every outbound client (the 6 Google modules, Skill Hub, the messaging clients and media downloader, code review) throws `http.TransientHttpException` for a 429, a 5xx, or a network-level failure, and retries only that:

```java
@Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS,
       jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS,
       retryOn = TransientHttpException.class)
@ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
```

Three rules keep that correct rather than decorative.
It goes on **one HTTP call, not one logical operation**, so a multi-request `install` cannot re-run its first request because the third failed.
And a permanent status (401, 403, 404) propagates immediately, since retrying something that will never resolve only delays surfacing it.
And so does a request the agent itself refused (`qlawkus.egress.mode=enforce`): it arrives as a `ProcessingException` like a network failure, so build the exception with `HttpRetryClassifier.unanswered`, which tells the two apart ([secrets.md](secrets.md)).

**Health checks go through the store SPIs, not through storage.** `health/CognitionReadinessCheck` reads through the SPIs and calls each store's `verifyWritable()`, so one check is correct on `markdown`, `pgvector` and `hybrid` with no conditional: each backend resolves its own store.
Only the turn path blocks (persona, owner and skill index reads, working-memory write); the other writes report `degraded` and stay UP, because the agent is single-instance and DOWN means nobody answers.
Skill probes run only while `qlawkus.skills.enabled` is on, and an instance already DOWN skips the write probes (they cannot change the verdict, and against a hanging database each would wait out a connection timeout).
`verifyWritable()` must prove a write without making one, since readiness polls it every few seconds: markdown writes one byte to a fixed-name dotfile and deletes it (`store.markdown.WriteProbe`; fixed so a root where deletes fail keeps one file, not one per poll), pg asks the catalog (`store.pg.PgWriteProbe`: `transaction_read_only` plus `has_table_privilege`) rather than running a zero-row `INSERT`, which still takes a `RowExclusiveLock` and fires statement triggers.
Each `PgWriteProbe.Table` lists exactly the DML its store issues (working memory and journals are INSERT/DELETE only): demanding more takes a correctly least-privileged instance DOWN, and on a single instance that means nobody answers.
Never give a real store an empty `verifyWritable()`: that is the vacuous pass this check exists to remove (only the in-memory test doubles may).
`health/ModelReadinessCheck` reads both breaker states through `CircuitBreakerMaintenance.currentState`, a read-only lookup, so polling readiness can never promote a breaker state as a side effect; it reports DOWN only when the chat breaker is OPEN **and** no fallback is configured. The embedding surface is data only, because `BestEffortRetriever` lets a turn go on when its memory lookup fails.
A check that is meaningful on only one backend belongs in that backend's own module, never as an `if` inside a shared check.

**A rejected key is invisible to the breaker, so readiness reads permanent errors from `model/PermanentFailures`.** A 401 or 403 from the primary is on the `abortOn`/`skipOn` list of both guards on purpose: retrying cannot heal it, the secondary uses the same key and a local answer would hide it.
The same choice keeps the breaker CLOSED while every turn fails, so `ModelReadinessCheck` used to stay UP on a provider that answered 410 forever (#358).
`PermanentFailures.observe` wraps each attempt against the primary, inside the guard and also on the fallback-disabled path (`callPrimaryOnly`), and counts consecutive failures per surface and workload, classified by the `HttpException` status langchain4j keeps as a cause.
A success resets the streak, a transient failure neither counts nor resets, and the statuses are `qlawkus.model.permanent-failure.statuses` (default `401,403,404,410`; a plain 400 describes one request, not the provider).
After `qlawkus.model.permanent-failure.threshold` (default 3) consecutive failures on the **interactive** workload the check adds a `chatError`/`embeddingError` naming the status, and the chat one reports DOWN unless `Streak.covered` says the next tier answered the last time it was asked. A repeat of the same status keeps `covered`, so the check does not flicker while the next tier is still replying; another status clears it, so a key revoked after a covered 404 still reports DOWN.
The verdict lapses after `qlawkus.model.permanent-failure.window` (default 300s) without a new failure, so an instance held out of rotation can receive the traffic whose success clears it; one more permanent failure takes it straight back DOWN.
Other workloads are reported as data and never flip the status, and reading the streak has no side effect.
A permanent **embedding** failure also never reaches the fallback: its vector would come from another model and land in another vector space, so the call fails and the turn goes on with no recalled facts and a WARN (`BestEffortRetriever`), instead of recalling silently worse. Callers other than the lookup before a reply still see the exception.

**A chat model the provider does not serve goes to the next tier (`model/MissingModelException`).** A 404 or 410 aborts the retry, counts for the breaker and reaches the fallback. Like the outage below it needs a plain exception, because the policies read the cause chain, so the client's exception is kept apart in `refusal()`. When no later tier answers, `onFallback` throws that refusal with the tier's failure suppressed: otherwise an install without Ollama would answer a wrong model name with "connection refused". Only `PrimaryChatGuard.call` converts it: `callWithoutFallback` also carries the compaction model's calls to other tiers, whose 404 must not open the primary's breaker, and embeddings never change model.

**A provider outage answered as a 400 is made transient at the call (`model/ProviderUnavailableException`).** NVCF reports a `DEGRADED` function as HTTP 400, which langchain4j maps to a `NonRetriableException`, and SmallRye Fault Tolerance reads the whole cause chain for `abortOn` and `skipOn`, so wrapping that exception would still skip retry and fallback. `guarding` therefore rethrows a plain exception whose cause is the provider's `HttpException`, not the wrapper. Only a 4xx whose text carries a phrase in `MARKERS` counts; add a phrase there when another provider words its outage differently. It sits inside `ModelTimeoutException.guarding` on the primary and secondary chat guards, not on `EmbeddingGuard` (unconfirmed there, and a fallback vector lands in another space).
Pinned by `ModelReadinessPermanentFailureTest`, `PermanentFailureWindowTest`, `FallbackEmbeddingModelTest` and `EmbeddingGuardTest`.

**Readiness and liveness answer different questions.** Liveness deliberately does not consult the model: killing the pod because the provider is down would turn their incident into an outage here, and the restarted pod would meet the same provider.
`examples/redeploy/k8s/deployment.yaml` carries the probe trio (the startup probe absorbs the order-of-magnitude gap between JVM and native boot), and the Compose stacks poll the same `/q/health/ready`, so both deploy paths agree on what "serving" means.

## A tool name the model makes up goes back to the model

The upstream default for a request to a tool that does not exist (`HallucinatedToolNameStrategy.THROW_EXCEPTION`) raises, and a turn of minutes ended on one wrong name.
`agent.UnknownToolResult` replaces it on `AgentService` through `@RegisterAiService(toolHallucinationStrategy = ...)`: the framework still does the lookup, and only the miss returns an error result for that call, which the model reads and works around.
The strategy is a CDI bean because the extension resolves the class with `getInjectedReference`.
The name is model output, so it is cut to 64 characters and anything outside `[A-Za-z0-9_.:-]` becomes `?` in the result and in the WARN line; the arguments are never repeated.
It costs a tool round like any other, so a model that only invents names stops at the tool ceiling (`UnknownToolOnlyHitsCeilingTest`).
The meter is `qlawkus.agent.tool.unknown`.

**The `QlawkusAgent` path has no seam yet, so a turn through it (every messaging channel and every crew worker, `AgentCrewWorkerTurn` goes through `AgentRunner`) still ends on an invented name.**
`langchain4j-agentic` 1.24.0-beta34 has `AgentBuilder.hallucinatedToolNameStrategy(Function)`, and `AgenticServices.AgentConfigurator` hands a `DeclarativeAgentCreationContext` (with `agentBuilder()`) to a `Consumer`, but quarkus-langchain4j-agentic (2.0.0.CR1 and 2.0.0) builds that configurator with its own `QuarkusAgenticContextConsumer` and neither reads a bean nor a setting for the strategy (no reference to it in the extension jar), and the declarative annotations have no supplier for it.
Checked on the jars, and reproduced on a running declarative agent against the extension's `main` and 2.0.0: the turn ends with `AgentInvocationException`. Tracked upstream as [quarkiverse/quarkus-langchain4j#3358](https://github.com/quarkiverse/quarkus-langchain4j/issues/3358), which carries the test.
Replacing the AI services factory or wrapping the tool executors was rejected: the first re-implements the upstream agent wiring and the second cannot see a miss, since the framework looks the name up before any executor runs.
When upstream exposes it (a CDI bean of `Function<ToolExecutionRequest, ToolExecutionResultMessage>`, like `toolHallucinationStrategy` on `@RegisterAiService`), `UnknownToolResult` is already the bean to supply.

## A failed turn is replayed only when it could not have changed anything

`MessagingAgentTurn.invokeAgent` answers a turn again through `AgentService.chatSync` when the declarative `QlawkusAgent` fails, over a transcript that already holds the first attempt's tool calls.
That is safe only if the attempt changed nothing, so it asks `ToolProgressTurn.work()` first: any tool the model requested whose access class is not `READ` (and any tool no one classified, which is `EXECUTE`) refuses the replay, and the owner gets a fixed text with counts only (`stoppedTurnReply`).
The count lives on `ToolProgressTurn`, not on `AgentTurn`: `AgentRunner` closes the `AgentTurn` in its `finally`, before `invokeAgent` catches, so `AgentTurn.forConversation` is already empty there and a rule built on it would always see no tools and always replay.
It is counted when the model requests a tool (`ToolProgressRouter` observes the response of both services), not when the tool finishes, because a write that was running when the failure struck never fires `ToolExecutedEvent`.
The class comes from `PermissionPolicy.matrix().resolve(tool)`, the lookup the approval gate uses, so a build-time tool and a dynamic MCP tool are classified here as everywhere else; `TurnWork.highest` orders the classes explicitly.
`ModelProblems.isToolCeiling` recognizes the ceiling by message, since neither library raises a type of its own (a plain `RuntimeException` from quarkus-langchain4j's "exceeded N sequential tool executions" and langchain4j's "exceeded N tool calling round trips").
`ToolCeilingRecognitionTest` drives the real ceiling, so a library that rewords it fails there.
Nothing else retries a turn: `ApiResource.chatSync` and `AgentStream` make one call. A streamed turn can be stopped by id: `AgentStream` registers each turn in `TurnRegistry` and merges a cancel signal into the model stream, so `TurnRegistry.cancel` (the `POST /api/chat/turns/{turnId}/cancel` endpoint) ends it with `AgentEvent.Cancelled` and the outcome `cancelled`; the cancel reaches the model and tool loop through the same upstream cancel that closing the stream sends, which `AgentStreamCancellationTest` pins. A tool already running finishes and its result is stored, which is why the conversation stays valid (`TurnCancellationTest`, #867).
Pinned by `MessagingOrchestratorTest`, `MessagingOrchestratorLogTest`, `ToolProgressRouterWorkTest` and `ToolCeilingRecognitionTest`; the owner-facing text is under "When a turn stops at the limit" in `site/content/messaging.adoc`.

## Tool quarantine

`tool.quarantine.ToolQuarantine` counts consecutive failures per tool and `QlawToolProvider` leaves a quarantined tool out of the catalog on every turn.
It is not a SmallRye breaker on purpose: a breaker rejects the call, but the model would still be offered the tool and keep choosing it, and hiding it from the catalog is the point.
`QuarantineToolExecutor` sits under the approval gate so a refused or pending call never counts, and it ignores a call the model got wrong (`IllegalArgumentException`, `ToolArgumentsException`, `ConstraintViolationException`, anywhere in the cause chain), or a model that misuses `readFile` five times would lose the tool for the cooldown.
After the cooldown the streak resumes one failure short of the threshold, which is the probation.
State is in memory: a restart is a fresh start for the dependencies as well.
Pinned by `ToolQuarantineTest`, `QuarantineToolExecutorTest`, `QlawToolProviderTest` and `ToolQuarantineAdminResourceTest`; the owner-facing page is `site/content/operations.adoc`.

## Model workloads

`ReplyLanguageResolver` is the single language policy for text and voice. `AgentStream`,
`AgentRunner`, direct `AgentService` calls and the voice session share it. `PromptReplyLanguageDecision`
uses the same registered `ChatModel` as fact extraction when `qlawkus.reply-language.enabled` is true
(the reference app enables it; other distributions default to prompt-only inference). The existing
NVIDIA/secondary/Ollama chain remains authoritative; no parallel provider or credential is registered.
Classification has no tools, chat memory or RAG, uses the isolated `decision` workload, and has its own
timeout, bulkhead and breaker. The resolver's bounded 256-conversation cache stores the code and a written message the detector could not place, bounded to 2000 characters, in memory only.
Explicit language choices bypass classification; an already prepared voice turn never classifies twice.
A written turn never classifies with the model: it was a third of the model calls of an everyday task, and under load the call took 8 to 19 s
against its limit of 4 s, so the card came out in English. `LocalWrittenLanguage` (OpenNLP, `WrittenLanguage` SPI) reads the message instead. Its
thresholds were chosen for no wrong change of language in some 390 short messages, and a wrong one is worse than no answer, so keep
that bias when you touch them, and test messages that mix languages, which fooled the plain detector in 13 of 18 cases. `changeNote`
names the new language in the `<turn-context>` block: asked generically to follow the owner's last message, the default model stayed in the old language
in about 1 of 10 such turns whatever the wording, and never when the language was named. It is named from the change to the end of the conversation, since without it the next message brought the old
language back, and only on a message the detector is sure of: after a change, a loose "bom dia" or "obrigado" got its answer in the wrong language.
The note states the fact and gives no order: with "Reply in ..." added, even with "unless the owner has asked for another language", the model
dropped an earlier "always answer me in English" in 13 of 25 replies, and with the fact alone in none, with no loss in the other cases. `settledLanguage` asks the model about a message the detector could not place, when a card needs it, so do not call it on the path of every turn, nor
from a page that shows many cards (`lastDecided` never calls the model). When that call names no language (the default model sometimes carries out the message instead) and nothing was
settled before, the card takes `WrittenLanguage.likely`, right in 160 of the 228 first messages the detector is not sure of. It is kept as a guess: enough to
notice the next change, and never passed on as the language of before, because the detector accepts that one at any margin and a wrong guess would confirm itself. A message in `ProgramMessage` is
English and must not replace the owner's. Its turn makes no decision: with the owner's words in the conversation, the
real model answered 30 of 30 such turns in the right one of four languages, and a sentence about it changed nothing. A new kind of message written by the program needs its constant there, which is also what keeps the
fact reader away from it. Do not treat such a language as the language of the reply (a TTS path detects it from the reply text),
and keep `SPEECH` synchronous. A decision that ends after a newer message leaves that message undecided.
TTS provider availability must not constrain the language of the answer. See `site/content/voice.adoc`.

`AgentReplyStyle` is presentation metadata on `AgentTurn`, never text appended to the owner's message.
`SoulEngine` applies it to the system prompt for a streamed voice turn and applies the current-request
language policy on every channel. `console-voice` alone owns CommonMark speech rendering: the screen
keeps the original response, while the TTS path removes formatting and omits code blocks, tables and
images. It buffers complete blocks up to 64 KiB, so a long single paragraph can delay its first audio.
The transcript has a bounded scroll area that follows new text only while the reader is at the bottom.

The agent talks to one provider for two different reasons: answering the owner, and doing background work about the owner.
Sharing fault-tolerance state between them is the defect - a nightly job that trips the provider's rate limit opens the breaker the owner's next message goes through, so the agent answers from the fallback because it was busy talking to itself.

Workloads are named in configuration (`qlawkus.model.workload.<name>.*`, `RUN_TIME`, so reachable from `/api/admin/runtime-toggles`), keyed like `MessagingConfig`.
`interactive` and `batch` always exist; more can be declared without code.
`PrimaryChatGuard` and `EmbeddingGuard` build **one `TypedGuard` per workload** at startup, and that is what makes the isolation structural rather than conventional: SmallRye gives each guard object its own instance of every strategy, so two guards cannot share breaker state.

**A `TypedGuard`, not `@ApplyGuard`.** The reusable-guard mechanism is the more elegant fit for named policies, but `Guard` has no `withFallback()` - only `TypedGuard` does - and the fallback to the secondary provider is why these guards exist.

**A thread-scoped marker, not a CDI qualifier.** `WorkloadContext.runAs("batch", ...)` selects the workload.
A qualifier member has to be known when beans are wired, which would fix the set of workloads at build time and defeat declaring them in config.
The marker is safe for the same reason the per-call fallback bridge is: SmallRye runs a synchronous action and its fallback handler on the calling thread.
Work that hops threads must set the marker on the thread that actually calls the model.

**A synchronous bulkhead rejects; it does not queue.** SmallRye queues excess callers only for asynchronous actions, and a chat completion is synchronous here, so exceeding `max-concurrent` raises `BulkheadException` immediately.
That is why `fallback-on-reject` exists and is `false` for batch: without it, every throttled job would quietly re-target the fallback provider and do the work anyway, which is the opposite of throttling.
Abandoning the run is safe because the jobs are re-runnable, audited when shutdown began abandoning them.
`@Scheduled(concurrentExecution = SKIP)` covers the other half - a job overlapping *itself* - which the bulkhead does not address.

**Readiness stays tied to `interactive`.** Other workloads' breakers are reported as data but never flip the status. Letting a background breaker take the instance out of rotation would rebuild, in the health layer, exactly the coupling this removes.

Two findings behind this are recorded as executable tests in `BulkheadSemanticsProbeTest`, because the documentation does not state them: a bulkhead does not offload the fallback off the calling thread, and **duplicate circuit breaker names are accepted silently** on smallrye-fault-tolerance 6.11.2.
The second corrects an earlier assumption in this project that the library rejects them; uniqueness is our invariant, which is why `WorkloadGuards.breakerName` derives it instead of accepting one.

## Startup

Quarkus opens the HTTP port only after every synchronous `StartupEvent` observer has returned, so an observer keeps only what may refuse the boot or what a first request needs.
Work nobody waits for goes to `ops.StartupWork`: `start` runs it on a named virtual thread with a request context (an observer has one, a new thread does not), and `startAfterOthers` runs it once the work started before it has ended.
`StartupWorkShutdownListener` interrupts what still runs at shutdown and waits at most two seconds; work that logs its own failures checks `stopping()` first, so a stop is not reported as an error.
Do not use `@ObservesAsync StartupEvent`: Quarkus fires the event with `fire`, which never notifies asynchronous observers. `HttpServerStart` covers the plain HTTP listener only (HTTPS and domain sockets fire their own events), so it is not an "application is up" signal either.

## Shutdown

A SIGTERM has to drain what the process is holding, and the drain has to be *waited on*.
Both messaging adapters already had `@Observes ShutdownEvent` before this was addressed, and neither waited: Discord called `logout().subscribe(...)` and returned, Telegram interrupted its poll thread without joining it.
Code that looks like a drain but returns immediately is worse than none, because it reads as solved.

Drains are registered as `ShutdownListenerBuildItem` from each module's `*-deployment`, never as CDI observers.
The platform then supplies what would otherwise be hand-written per subsystem: two ordered phases, an acknowledgement callback, and a single budget (`quarkus.shutdown.timeout`) covering all of them.
A `@Observes ShutdownEvent` would need its own timeout in every bean, and they would drift.

The phases carry meaning.
`preShutdown` refuses new work (Telegram stops polling); `shutdown` releases resources (PTY sessions closed, running background jobs stopped by `JobShutdownListener`, Discord logout awaited, poll thread joined).
Two rules keep this correct: **`done()` belongs in a `finally`** - a listener that throws before acknowledging costs the full timeout on every rollout, silently - and each listener swallows its own exception, so one broken drain cannot stop the others.

The listener instance is built during augmentation, before any container exists, so it holds no bean reference and resolves what it needs from `Arc.container()` at shutdown, guarded by `isRunning()`. Keep it field-free like `PtyShutdownListener`, since the instance is created at build time and handed to the platform: a test seam goes in as a method argument (`JobShutdownListener.shutdown(notification, registry)`), not as a field.

**Running jobs are abandoned, not awaited.** A nightly consolidation makes model calls and cannot fit any sane grace period, so the scheduler simply stops.
That is only safe because the jobs are re-runnable, which was audited rather than assumed: purge, curation, skill lifecycle and cleanup all converge on a second run.
`EpisodicConsolidatorJob` was the exception and was fixed here - it wrote the journal *before* embedding it while `existsForDate` guarded on the journal alone, so anything landing between the two steps (a SIGTERM, or an embed failure that only warned) left an entry unreachable by retrieval and skipped that day for good.
The guard now re-asserts the embedding, which the fact store dedups by content hash.

The budget is chosen end to end, not per layer: `quarkus.shutdown.delay=3s` plus `quarkus.shutdown.timeout=20s` in `app/`, against `terminationGracePeriodSeconds: 30` in `examples/redeploy/k8s/deployment.yaml`.
Raising one without the other converts a clean drain into a kill.
The timeout also caps in-flight HTTP, and `/api/chat` is an SSE ReAct turn that can run for minutes, so it deliberately cuts a long turn rather than holding the rollout; working memory is append-only, so a cut turn loses a reply, not state.

## Single instance

Qlawkus is single-instance by product decision (#297): one agent, one owner, and the scheduled jobs assume they are the only writer.
`instance.InstanceLock` (`@Startup`) enforces it with an exclusive `FileChannel` lock on `<qlawkus.agent.state.root>/.instance.lock`, so a second process on the same state fails at boot naming the holder; the reference k8s Deployment uses `strategy: Recreate` because a surge rollout is exactly that second process.
Two traps behind its shape: POSIX locks are per process and **closing any descriptor of the file drops them all**, so a refused instance in the same JVM is turned away by a claim in `System.getProperties()` before it ever opens the file (otherwise its close would release the lock it was refused) - not a static field, which exists once per Quarkus app classloader; it is also `@Startup(PLATFORM_BEFORE)` so no other startup observer runs in a refused instance; and every test app needs its own `%test.qlawkus.agent.state.root`, or it collides with a running agent.
The lock is per host, so it does not cover instances on different hosts sharing only a database.

## No model call inside a transaction

A transaction that spans a model call holds a connection and its row locks for as long as the provider takes, and the model client's timeout is far longer than the reaper's. The jobs that call a model and then write (`EpisodicConsolidatorJob`, `MemoryReviewJob` through `NearDuplicatePurge`, `AchievementProcessor`) read in one transaction, call outside any, and write in another. Details and the tests that pin it: [cognition-memory.md](cognition-memory.md).

**Work cut by a restart has one rule**, in `site/content/architecture.adoc` ("Work interrupted by a restart"): what may have had an effect outside is never run again by the program. A new kind of work picks one of the four cases there and adds its row to the table.
