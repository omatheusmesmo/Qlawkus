# Telemetry

Meters, traces, logs and self-observation.

Behavior and configuration are documented for users in `site/content/operations.adoc`, which is the source of truth. This page keeps the implementation rationale and the traps worth knowing before changing the code.

Model and AI-service meters come from upstream and need no code: they appear whenever a registry is present (see the `observability` capability). What `client` instruments itself is the cognition subsystem, which nothing upstream can see.

`metrics/AgentMeters` is the only class that touches a `MeterRegistry` and the one place every metric name is written down.
Names are constants there because a metric name is a public contract - it becomes a time series, then a panel, then an alert - so a literal spread across call sites would drift.
`client` depends on `io.micrometer:micrometer-core`, which is API plus in-memory accumulators: it opens no socket, so it is not egress and does not belong behind the capability.
The registry and exporter that do leave the machine stay in `qlawkus-observability`.
With that extension absent the `Instance<MeterRegistry>` is unsatisfied and every meter call is a no-op.

Where each measurement attaches, and why, is the part worth knowing before adding more:

- **Retrieval** - `MeteredContentRetriever` wraps the retriever built in `ActiveMemoryAugmentor.get()`. Scores come from `ContentMetadata.SCORE`. This is the meter that answers "did memory work this turn?", which otherwise requires reading a log.
- **Tools** - decorated in `GuardedToolExecutors`, **not** intercepted.
  `QlawToolProvider` calls `ClientProxy.unwrap` before building each `DefaultToolExecutor`, so tool calls never cross a CDI proxy and no interceptor, including the project's own `@Logged`, can observe them.
  `MeteredToolExecutor` overrides *both* `execute` and `executeWithContext`, since `DefaultToolExecutor` implements each separately.
  The outcome of a call (`ToolOutcome`: `ok`, `held`, `refused`, `error`) is not in the return value, because `ToolExecutor` returns text. A seam that holds, refuses or fails a call reports it through `ToolCallOutcome`, a per-thread scope that `MeteredToolExecutor` opens around the call; reports go to the innermost scope on the same thread, which is why the seams must run synchronously under the meter. The first report wins, and a report made outside any call is dropped. A tool that answers a failure as text must report it too, or the call counts as one that worked. A call that ends `ok` fires the CDI event `ToolSucceeded`, from `MeteredToolExecutor` for `@QlawTool` tools and from `StreamedToolWrapper` for the ones the AI service declares, which that meter never sees.
  Only `@QlawTool` extension tools flow through here; the tools declared on `@RegisterAiService(tools = {...})` are not counted.
  The same seam gives each call its span: `tracing.TracedToolExecutor` wraps the metered executor whenever a `Tracer` bean resolves (the `observability` capability), copying the name (`langchain4j.tools.<name>`) and GenAI attributes of upstream `ToolSpanWrapper`, which only wraps its own `QuarkusToolExecutor` and so never sees these tools.
  Keep the two in step: a different name would split one ReAct loop across two queries.
  `client` declares only `opentelemetry-api`, for the micrometer-core reason.
- **Stores** - the opposite case: stores are injected as their SPI and reached through a proxy, so interception works.
  `ClientProcessor.meterCognitionStores` adds `@Metered` at build time to every implementor of the six store SPIs, which covers the `cognition-pgvector` backends without that extension knowing telemetry exists.
  Annotating by hand would mean a new backend silently reporting nothing.
  `StoreMeterInterceptor` derives the `backend` tag from the implementation's name prefix, reporting `Pg*` as `pgvector` to match `qlawkus.cognition.backend`.
- **Usage totals** - `redaction.ModelTiers` wraps every tier in `TierChatModel` or `TierStreamingChatModel`, whose only listener (`usage.UsageListener`) feeds `UsageRecorder`.
  It is done there and not in `FallbackChatModel`, because compaction summaries and specialists with a fixed tier call a tier directly. `ClientProcessor.requireModelTiers` refuses a bean that goes around `ModelTiers`, so a new caller is counted too.
  The origin is read in `onRequest`, because a streamed answer arrives on a thread that has neither the turn nor the delivery context.
  The recorder only adds to sums in memory, and one worker writes them through the `UsageLog` SPI (`MarkdownUsageLog`, `PgUsageLog`, `HybridUsageLog`, migration `V19`). Keep database and file access out of `answered`: it runs on the thread that carries the answer.
  The price comes from upstream `CostEstimatorService`, so the totals and `gen_ai_client_estimated_cost_total` use the same estimators.
- **Spending limit** - `usage.SpendGate` refuses a call in `TierChatModel` and `TierStreamingChatModel`, before the redaction, for the same reason the counting is there: every caller goes through a tier.
  `SpendLimitReachedException` is a `NonRetriableException`, so it is not retried, does not fall back and does not open a breaker. Both guards name it, and a new guard has to do so too.
  The gate answers from `UsageRecorder.spent()`, which is memory. The store is read at the start, after a limit is set and once a minute while that failed, never in a model call.
  Not knowing what was spent closes background work and leaves the chats open. `SpendGate` is the only writer of `spend.json`, and no `@QlawTool` may depend on it (`SpendLimitAccessTest`).
  When an unattended turn is refused, `AgentRunner` throws instead of answering with the reason, or a scheduled task would send the reason as its result.
- **Jobs** - `AgentMeters.timeJob` wraps the body of each `@Scheduled` method. The `job` tag reuses the existing `@Scheduled(identity = ...)`, so metric and console schedule page name the same thing.
- **Fallback** - counted in the guards' fallback handler, which is the exact moment the primary is abandoned, so a switch is recorded even when the breaker never opens.
  Breaker state is a gauge bound to the `@ApplicationScoped` guard, because Micrometer holds only a weak reference to the gauged object.
- **Redeploy** - the loop restarts the very process that receives its report, so in-memory counters would reset to zero exactly when a successful run should increment them.
  `RedeployHistoryService` therefore keeps the totals in the persisted history and `AgentMeters.redeployRuns` / `redeployPhase` / `redeployLastSuccessAge` publish them as function meters and a gauge over it: `qlawkus.redeploy.runs` (`outcome`, `failed_phase`; `none` on a success), `qlawkus.redeploy.phase.duration` (`phase`, `outcome`, where `outcome` is that phase's own, so a build that failed is not a slow successful one), and `qlawkus.redeploy.last.success.age` (seconds, `NaN` before the first success).
  Every series is registered at boot, so a restarted instance publishes the totals its predecessor reached.
- **Background jobs** - `JobTracing` (in `tool/shell`) gives each job one `qlawkus.shell.job` span, started with the job and ended in `JobRegistry.end`, so a restart-restored job has none. It is a child of the span current at `startJob` (the turn, usually ended by then) and a root otherwise; it is never made current, since no thread owns it. Only the state and the exit code are attributes: the command and the label are not, because the redactor can miss what they hold (`JobSpanTest` pins this). The `Tracer` is optional, as for `CrewTracing`.
- **Crews** - `CrewService` records a worker's outcome in `settle` after its `settled` guard, the crew's outcome where it concludes (`conclude`, reached from `settle`, from `cancel` and from a budget stop), and the unfinished ones in `recover` (cancelled ones as `cancelled`, ones a restart found running as `interrupted`). `qlawkus.crew.active` and `qlawkus.crew.queued` read the `running` and `waiting` maps on every scrape. A worker that returns after a timeout or a cancel finds `settled` already true and records nothing, so a late return never counts twice, and a shutdown records nothing, so the restart that closes the crew is the one that counts it.
  The trace attaches at the same places through `CrewTracing`, which `specialists` drives with `opentelemetry-api` only and which is a no-op without a `Tracer` bean.
  A crew's `qlawkus.crew` root span opens when it starts running, not when it is queued (new root, a span link to whatever is current, since the crew outlives the request), with one `qlawkus.crew.worker` span per worker still to run, parented explicitly to it, so the worker spans never depend on which thread dispatches them. Each running crew keeps its own run, so two active crews never share spans.
  The context bridge is the `Job`: it carries its crew's span set from dispatch to the executor thread, where `runTurn` makes the worker span current, so the upstream model span and the `@QlawTool` spans nest under it. Do not rely on the thread's inherited context: the crew executor is the service's own and carries none.
  A worker span ends in `settle` (or in `cancel` and the budget stop, for the ones that never ran), the crew span in `conclude`, and `stop()` ends what is open in every running crew as `interrupted`; each is ended once, so a late return after a timeout or cancel adds nothing. Meters are recorded with the crew span current, so an exemplar can carry its trace id.
  Attributes are ids, indexes and outcomes only, never the title, a brief, a result or an exception message, and `CrewTracingTest` scans every attribute, event and status for them and captures the `io.opentelemetry.usage` logger at `ALL` as the section below asks.
  The `Crew queued`, `Crew started`, `Crew resumed` and `Crew finished` lines are DEBUG: the trace and the meters carry the crew, and a failed worker still warns.
- **Unattended holds** - `qlawkus.approval.unattended` is counted by the requirement that decides the hold (`HeartbeatApprovalRequirement`, `CrewApprovalRequirement`) through `UnattendedHolds.record`: once per call, and before `ApprovalService` reuses a pending request in the same conversation, since counting after the dedupe would miss every repeated beat.
  `ApprovalPolicy` asks every requirement even when the matrix or the approval list already decides, so a hold the matrix would also impose is still counted. The requirements only hold for the caller's own unattended conversation, so the owner's `PermissionService.explain` never counts as a hold.
  The source and reason reach `ApprovalService` on the same thread, which logs them with the request id and the reuse flag, the two things only it knows.
- **Embedding** - `AgentMeters.embedFact` wraps the embed loop in each of the three `FactStore` implementations, so the outcome recorded is the embed's own.
  `FactChunker` stays a pure function: chunking runs before anything reaches the model and has no outcome to report, so metering there could only ever record a success.
  The convenience store constructors used by tests pass `AgentMeters.disabled()`.

**Logs.** `qlawkus-observability` brings `quarkus-logging-json`, so the console is JSON in prod; its `microprofile-config.properties` turns that off for `%dev` and `%test`.
It also sets `quarkus.otel.logs.enabled=true` (fixed at build time, inert while the SDK is disabled), so a deployment that turns the SDK on ships log records over OTLP next to its spans.
Correlation needs no code: quarkus-opentelemetry writes `traceId`/`spanId` into the MDC and the formatter emits it.
Note that on Quarkus 4 `quarkus.otel.sdk.disabled=true` (the extension default; the Compose stacks turn it off) yields no-op spans with all-zero ids and nothing in the MDC, so log and trace correlation starts only once the SDK is on; a test that compares MDC ids to a span's runs with the SDK enabled and every exporter `none` (`LogTraceCorrelationTest`) and must also assert the span is valid, or two all-zero ids would pass it.
At INFO the agent logs one `Agent turn` line per turn (from `AgentTurn`, bound by `AgentLogInterceptor`, `AgentRunner` and `AgentStream`), one `Tool call` line per `@QlawTool` call (from `MeteredToolExecutor`), and job start/end lines (`JobLog`), with `channel`, `conversation`, `workload` and `tool` in the MDC; message, fact, prompt, skill and tool content is logged at DEBUG only, so a new INFO line must carry identifiers and counts, never text.
The failure fields are the one exception to that rule and are bounded and redacted: an `outcome=error` `Agent turn` line ends with `error` (root cause class) and `cause` (root message, one line, 200 characters at most, passed through `SecretRedactor` via `FailureSummary`), a throwing tool call is a WARN `Tool call` line with the same two fields and no stack trace, and `MessagingOrchestrator`'s fallback warning carries them too.
A failed reply delivery adds `httpStatus`, `providerCode` and `providerMessage` when the platform reported them (`DeliveryFailure`, read through `MessagingProvider.deliveryFailure`, Discord implemented).
Existing field names are a contract: add fields, never rename them.
Messaging adds one line per accepted or rejected inbound message, per reply delivered or failed, and per voice transcription or synthesis; its Uni stages hop threads, so `MessagingLog` sets `channel` and `conversation` on each line rather than once per message.
The `dev.langchain4j.agentic.agent.AgentInvocationHandler` category is held at ERROR in `client`'s `META-INF/microprofile-config.properties`, pinned by `AgentInvocationHandlerLogLevelTest`.
The operator-facing field reference is the "How to read an agent turn" section of `site/content/operations.adoc`.

**Startup report.** Extensions report their state through the `DiagnosticsContributor` SPI in `ops/`, and `StartupReport` collects every contributor for the boot block and `GET /api/admin/diagnostics`; a line carries states and key names only, never a configured value, and a throwing contributor becomes an `unknown` line rather than a failed boot. The boot block is written by `StartupWork.startAfterOthers`, which waits for the other startup work so the block shows its outcome (see [resilience.md](resilience.md)).

**Risky settings.** `ops/security`: a module implements `SecurityChecks` for the settings it owns, and `SecurityReport` reads them on every request, because the permission matrix changes at run time. A `SecurityCheck` names its settings as the configuration reference writes them, and `SecurityChecksTest` in `app` fails when one is not there or the check has no `[[security-<id>]]` anchor in `operations.adoc`. The `security` diagnostic line is never degraded and carries counts alone, because the model reads those lines: the names go to the log through `DiagnosticsContributor.warnings()`, to the console and to the admin API. An acknowledgement stores the state it was given for, so a state must hold everything that makes the finding worse, and never a secret. Only the admin API writes acknowledgements; do not give the model a tool for it.

**Log lines.** Every WARN and ERROR says, by itself, what failed, the cause and the action: `<what failed>: <cause> (<ExceptionType>[, HTTP <status>][, <safe provider code>]). <action>.`
The cause is the exception type plus one safe detail: the HTTP status or an OAuth or provider error code. Config key names belong in the action, never in the cause.
Never a token, a secret, a response body, a URL with credentials or user content, and the exception stays attached for the stack trace.
`logging.Problems` builds that text: `describe` reads only the `error`, `error.status` and `error.code` fields of a `WebApplicationException` body and keeps a code only when it matches `[A-Za-z0-9_.-]{1,64}`, `explain` adds the `action` for a known code.
`describe` reads the entity through `bufferEntity()`, so the body stays readable for the diagnostic the tool returns after its log line (`GoogleApiDiagnostics`); a reader that consumes the entity unbuffered would blank that diagnostic.
The Google tools, token renewal and OAuth callback, the messaging delivery and connect lines, the MCP connection lines, the model fallback lines and the cognition lines (backfill, reconcile, turn gate) follow the rule; a turn gate whose breaker is open warns once until a gate call succeeds, because every turn would otherwise repeat it.
Each area chooses its action in one place: `messaging.DeliveryProblems` (one table for every adapter, so an adapter supplies only its platform's status and code), `tools.mcp.McpProblems` and `model.ModelProblems`. `Problems.httpStatus` reads a `WebApplicationException` or a model provider's `HttpException`, and `Problems.unreachable` recognises a refused connection or an unknown host.
A new platform or provider reuses those helpers rather than writing its own wording.

**Metrics stay off the public port.** `app/` enables the management interface and keeps health on the main one (`quarkus.smallrye-health.management.enabled=false`), so `/q/metrics` is served only on 9000, unauthenticated, and the public port answers 404.
The same port serves plain HTML at `/q/dashboard` (tool catalog and a small metrics slice via `ops.OpsDashboard`).
Not basic auth on the scrape: every authenticated identity is the admin, so a scrape credential would be the admin password in plaintext.
Health stays public because the Compose healthcheck, the k8s probes and the redeploy loop read it without credentials.

**The `io.opentelemetry.usage` logger is silenced for an upstream bug.** OpenTelemetry API 1.62 logs one WARNING per process when a null context reaches `Span.fromContext`, and on Quarkus 3.x the Prometheus exemplar sampler and the MicroProfile context propagation provider both do that whenever no span is current, which includes boot (quarkusio/quarkus#55855; fixed on main for 4.0 only).
`qlawkus-observability` therefore sets the category to `ERROR`, pinned by `OpenTelemetryUsageWarningIT` on the packaged artifact.
Because that also hides a misuse of ours, `TracedToolExecutorTest.aToolCallReportsNoOpenTelemetryApiUsageIssue` captures the logger at `ALL` around the tool span: new code that drives the OpenTelemetry API directly needs the same guard.
Drop the silencing once the platform carries both fixes.
To see the stack traces, set the category `level` and `min-level` to `ALL`.

**Reading it back.** `qlawkus-tools-self-observe` (package `tools.selfobserve`, config root `qlawkus.self-observe.*`, `enabled` default `false`) gives the agent four read-only `@QlawTool`s over the backends the telemetry lands in: `queryMetrics` (Prometheus), `findTraces` / `getTrace` (Tempo), `queryLogs` (Loki).
Its rules are the point of the module, each pinned by a test in its `deployment/`: `TelemetryHttp.get` is the only HTTP call, a `GET` that never follows redirects, with the `TransientHttpException` retry contract in [resilience.md](resilience.md), except that a request **timeout is permanent** (against a query API it means the query is too expensive, so retrying multiplies the load); base URLs come only from config and the model's query is one URL-encoded parameter value, a trace id must be hex; `QueryWindow` clamps the lookback to `max-window` and `QueryRangeGuard` refuses a PromQL/LogQL `[range]` or `offset` longer than it (and the `@` modifier), since those read past any request window; results are capped at `max-results`, a log line at 1000 chars, output at `max-chars`, a response at 4 MiB.
Every result is wrapped by `TelemetryFrame` in a `<telemetry-data source="...">` block that opens with a treat-as-data warning, with any frame marker inside the data defused, because logs carry text from chat channels; reuse it for any tool that returns third-party text.
`getTrace` summarizes spans through an attribute allow-list (`TempoResults.ATTRIBUTES`), so tool arguments never reach the model even when tracing records them.
An empty `streams` response in `LokiResults` returns diagnostic guidance instead of `(no lines)`: background work (heartbeat, crews, scheduled tasks, routines) also logs `Agent turn` and `Tool call` lines, so returning `(no lines)` misled the model into assuming the agent was idle instead of broadening to `{service_name=~".+"} |= "Agent turn"` or checking whether OTLP log export is disabled or unreachable (`quarkus.otel.sdk.disabled=false`).
The Compose stacks turn it on against the `lgtm` service.

User-facing catalog: `site/content/operations.adoc` under "What the agent measures about itself" and "The agent reading its own telemetry".
The reference Grafana dashboard is `examples/observability/grafana/qlawkus-agent.json`; `DashboardMetricsTest` fails when a panel queries an unpublished series or a `qlawkus.*` constant in `AgentMeters` is charted nowhere, so **adding a meter means adding a panel**.
