# Qlawkus - Agent Instructions

## Dev Mode Start

```bash
mvn install -pl client/deployment -am -DskipTests # builds both runtime and deployment first
mvn -pl app -am quarkus:dev              # from the root: app/ is the only runnable module, and
                                         # capability resolution needs the reactor (see agents/composition.md)
```

Changing `client/` requires re-running `mvn install -pl client/deployment -am` then restarting dev mode. Selecting only `-pl client` installs the aggregator POM, not the extension jars. Hot reload does NOT apply to extension code.

## Configuration Defaults

Never give a required config property an empty default (`${ENV_VAR:}`) in `app/src/main/resources/application.properties` or an extension's properties. SmallRye Config rejects an empty String for a required `String` at boot with `SRCFG00040: The config property ... is defined as the empty String ("")` and the process exits before binding its port. Use a concrete default (match a sibling provider, such as `http://localhost:8000`) or declare the mapping `Optional<String>` when absence is valid. Check sibling keys' defaults when adding an env override: the PR test matrix boots the integration-test apps, not the published `app` image, so this failure stays green there and only appears in the `publish-images` smoke boot. Before merging a config change, run that smoke locally: build the `image` composition, then `scripts/smoke-image.sh <image>` (the same script `publish-images` runs: it waits for the `setup token` line and for `/q/health/live`, and on any failure prints the container log with the token masked).

## Worktree and Branch Cleanup

After merging a PR, remove its clean feature worktree and both local and remote feature branches. Verify the merged PR and its head before deleting: rebase merges rewrite commit IDs, so use the merged PR head or patch equivalence when ancestry alone does not establish the merge. A branch already deleted remotely needs no further action.

Preserve active worktrees, open PR branches, uncommitted changes, and ignored files containing configuration or user data. Only clear a worktree lock after confirming its owning process has ended. Generated build outputs may be removed with an otherwise clean worktree.

## No personal data in issues, pull requests or commits

This repository is public. Never put personal data from a real instance into an issue, pull request, comment, review reply, commit message or test fixture: names, email addresses, phone numbers, home directory paths, chat, server, channel or user ids, calendar event, file or spreadsheet titles, message or stored fact text, tokens, or ids taken from a real request, event or fact. Write a placeholder (`<eventId>`, `/home/<user>`) or an obviously invented value ("Example meeting") instead, and read logs and screenshots line by line before attaching them. Do this before posting: GitHub keeps the earlier text of an edited issue or comment in its history.

## Reuse before writing

Before writing plumbing (a protocol, parser, file format, client, store, scheduler or UI widget), look for a maintained Quarkus extension, LangChain4j module or library that already solves it, and use it. In the issue or pull request, name what you considered, with its license (compatible with Apache 2.0), its last release and whether it works in a native image. Hand written code needs a stated reason why none of them fits.

## Modern Java

Write new and changed code with the features of the Java release in the root `pom.xml` (`maven.compiler.release`), never preview ones. Prefer the modern form when it says the same thing: a `record` for a data carrier, a `sealed` type with an exhaustive pattern matching `switch` for a closed set of cases, `instanceof` patterns, switch expressions, text blocks, `getFirst()`/`getLast()`/`reversed()`, `Stream.toList()` and `java.time`. A class stays right where a framework needs one (a CDI bean, a JPA entity) or the state is mutable.

When a rule or a tool complains about a modern construct, fix the cause before falling back to an older one. Example: a `record` with a `float[]` component compares it by reference (`java:S6218`), so hold a type that compares by content, such as LangChain4j's `Embedding`, and keep the record.

Do not rewrite untouched code for style alone in an unrelated change.

**JSON is Jackson 3** (`tools.jackson`; the annotations keep `com.fasterxml.jackson.annotation`). Only Discord4J payloads still need Jackson 2, and so does the naming strategy of the SearXNG client, which is named for native reflection. Three things differ from Jackson 2 without a compile error: a parse failure is an unchecked `JacksonException`, so `catch (IOException)` around a file read does not see a corrupt file; `asString()`, `asInt()` and `asBoolean()` throw on a value of another kind, so give a default when the JSON comes from a model, a provider or a file; and a missing number in a record is refused.

## Detail by area

Read the page before changing the area. Each one holds implementation rationale and traps; the user-facing page in `site/content/` is the source of truth for behavior and configuration, so do not copy it here.

| Area | Page | User-facing doc under `site/content/` |
| --- | --- | --- |
| Composition manifest and the pom generator | [agents/composition.md](agents/composition.md) | composition.adoc |
| Console, voice session, skill install panel | [agents/console.md](agents/console.md) | console.adoc, voice.adoc, skills.adoc |
| Crews of background workers | [agents/crews.md](agents/crews.md) | architecture.adoc |
| Scheduled tasks, heartbeat | [agents/scheduler.md](agents/scheduler.md) | scheduler.adoc |
| Inbound webhook triggers | [agents/triggers.md](agents/triggers.md) | triggers.adoc |
| MCP client | [agents/mcp-client.md](agents/mcp-client.md) | mcp.adoc |
| Web fetch | [agents/web-fetch.md](agents/web-fetch.md) | web-fetch.adoc |
| Owner approvals for gated tool calls | [agents/approvals.md](agents/approvals.md) | approvals.adoc |
| Messaging adapters, quiet hours and the message limit, attachments, voice clients | [agents/messaging.md](agents/messaging.md) | messaging.adoc |
| Persona, owner, facts, working memory, episodic journals | [agents/cognition-memory.md](agents/cognition-memory.md) | memory.adoc, storage.adoc |
| Sessions: identity, lifetime, suspend and resume of a conversation | [agents/sessions.md](agents/sessions.md) | messaging.adoc, memory.adoc |
| Skills and the remote Skill Hub | [agents/skills.md](agents/skills.md) | skills.adoc |
| Secret store, keystore, the agent's shell environment | [agents/secrets.md](agents/secrets.md) | secrets.adoc |
| Model tiers, providers, embedding dimension | [agents/llm-configuration.md](agents/llm-configuration.md) | quickstart.adoc, config-reference.adoc |
| Fault tolerance, workloads, shutdown, instance lock | [agents/resilience.md](agents/resilience.md) | operations.adoc, architecture.adoc |
| Meters, traces, logs, self-observe | [agents/telemetry.md](agents/telemetry.md) | operations.adoc |
| `run.sh`, Docker Compose, image variants | [agents/containerized-run.md](agents/containerized-run.md) | quickstart.adoc, operations.adoc |

## Architecture

Multi-module Maven monorepo with a Quarkus extension pattern (`client/deployment` + `client/runtime`). Each entry below is the headline of a module; the page named in **Detail by area** holds the rest, and `site/content/` is the source of truth for what a feature does.

- **`composition-model/`** - Thin, **Quarkus-free** module (plain records + Jackson YAML) holding the `agent.yml` composition manifest model: `CompositionManifest`/`BuildTime`/`Posture`, the single `CompositionManifestParser`, the policy+exceptions `isEnabled` logic, and the path conventions (`CompositionPaths`). Details: [agents/composition.md](agents/composition.md).
- **`composition-maven-plugin/`** - Maven plugin (`qlawkus-maven-plugin`, goal prefix `qlawkus`) that turns the manifest into the pom **before** the build (`mvn qlawkus:generate`). Details: [agents/composition.md](agents/composition.md).
- **`client/`** - Quarkus extension (core agent, cognition, REST, tools). Not a runnable app. **Database-free**: depends on no datasource/JDBC/Flyway/pgvector - the markdown stores are its `@DefaultBean` backend.
- **`model-anthropic/`** - Optional Quarkus extension (capability `model.anthropic`) wrapping `quarkus-langchain4j-anthropic` for `LLM_KIND=anthropic`, with named models `anthropic-primary` and `anthropic-secondary`, `AnthropicTierSource`, `AnthropicModelCustomizers`, `AnthropicTokenUsageSemantics` and streaming error mapping. Details: [agents/llm-configuration.md](agents/llm-configuration.md).
- **`specialists/`** - Optional Quarkus extension (capability `specialists`): the owner's read-only specialist catalog and background crews. Details: [agents/crews.md](agents/crews.md).
- **`attachments/`** - Optional Quarkus extension (`deployment/` + `runtime/`, capability `attachments`). Details: [agents/messaging.md](agents/messaging.md).
- **`cognition-decision/`** - Optional capability `decision.nvidia`. When enabled at runtime it supplies a `TurnGate` over LangChain4j's yes/no `DecisionModel`: an NVIDIA NIM adapter, or a decision model on the owner's Ollama (`qlawkus.decision.ollama.enabled`). The gate sends user and assistant text, applies per-question thresholds, and reuses the core fail-open policy. It also supplies the `DuplicateJudge` that confirms a nominated pair in the memory review, which fails safe (keeps both facts). It has its own timeout, bulkhead and circuit breaker. See `site/content/operations.adoc`.
- **`cognition-pgvector/`** - Optional Quarkus extension (`deployment/` + `runtime/`) holding the entire Postgres/pgvector backend for the cognition stores (the `store.pg` package, the Flyway migrations, and the datasource/pgvector config as `META-INF/microprofile-config.properties`). Present in `app/` and the published image, where it stays inactive (markdown) until a datasource is configured; absent in a markdown-only distribution. `requires` the `dev.omatheusmesmo.qlawkus.agent` capability.
- **`console/`** - Optional Quarkus extension (`deployment/` + `runtime/`, capability `console`) serving a server-rendered admin UI at `/console` (Qute + HTMX, no Node, `@Authenticated` reusing the app's Basic+Argon2id mechanism). It also serves the skill install panel and the Crews page, which follow the `skill-hub` and `specialists` capabilities and not a module of their own. Details: [agents/console.md](agents/console.md).
- **Owner approvals (`client/runtime/.../approval`)** - Opt-in gate for the `@QlawTool` tools named in `qlawkus.approval.tools` or marked `ask` in the permission matrix (`qlawkus.permissions.*`, `PermissionService` is the single writer; nothing is gated until one is named), plus `UnseenAddressGuard`, on by default, which holds single calls that would reach a web address the model put together after reading outside content, and `guard.ExposureGuard`, also on by default, which holds a call that can take data out once the turn has read outside content. `guard/canary` plants a fake secret and refuses any call or messaging reply that carries it. Details: [agents/approvals.md](agents/approvals.md).
- **Run-as user (`client/runtime/.../tool/shell/RunAsLauncher`)** - With `qlawkus.shell.run-as` set (the published images set it), every process started for the model (shell, PTY, skill scripts, stdio MCP) goes through one `sudo -n -u <user> /usr/bin/env -i` launcher with a from-scratch environment, and fails closed. Details: [agents/secrets.md](agents/secrets.md).
- **Egress (`client/runtime/.../sandbox/egress`)** - Keeps commands to a list of hosts: a kernel rule that leaves the run-as user the loopback interface, loaded by a root script of the image, and a proxy there that knows the list (`qlawkus.sandbox.egress.mode`). Details: [agents/secrets.md](agents/secrets.md).
- **Background jobs (`client/runtime/.../tool/shell/BackgroundJobTool`, `JobRegistry`)** - `startJob`, `jobStatus`, `jobOutput`, `stopJob`, `listJobs`: a shell command that outlives the turn, run through the same filter, confinement and run-as launcher as `ShellTool`, scoped to the conversation, with redacted output kept in a file under the state root. Details: [agents/secrets.md](agents/secrets.md), [agents/resilience.md](agents/resilience.md).
- **Git worktrees (`client/runtime/.../tool/worktree`)** - `GitWorktrees` makes, lists and removes a worktree per task under the workspace and keeps its repository, base and branch in `<state.root>/worktrees.json`; `specialists` holds and releases one for a crew task. It removes only what it made and only when nothing would be lost, and it runs no hook, filter or monitor from a repository's configuration. Details: `site/content/architecture.adoc` ("Git worktrees"), [agents/crews.md](agents/crews.md).
- **Scheduled tasks** (`client/runtime/.../task`) - `TaskSchedulerTool` (`@QlawTool`: `scheduleTask`, `listScheduledTasks`, `cancelScheduledTask`) lets the agent schedule owner-requested reminders. Details: [agents/scheduler.md](agents/scheduler.md).
- **Pause of autonomous work** (`client/runtime/.../autonomy`) - one owner-only switch (`/pause`, `/api/admin/autonomy`) that whatever starts a turn by itself must ask through `AutonomyGate`. Details: [agents/scheduler.md](agents/scheduler.md).
- **Spending limit** (`client/runtime/.../usage/SpendGate`) - opt-in limits per day and month over the estimated cost, checked before every model call and by the gate of autonomous work. Details: [agents/telemetry.md](agents/telemetry.md).
- **`console-voice/`** - Optional Quarkus extension (`deployment/` + `runtime/`, capability `console.voice`) adding a live voice session to the console at `/console/voice`. Details: [agents/console.md](agents/console.md).
- **`app/`** - Deployable Quarkus app (`packaging=quarkus`) and the **reference/example distribution**: one worked example of how to assemble Qlawkus, so it holds **only wiring and configuration** (pom + `application.properties` + `src/main/docker`) and **never implementation code** (no `src/main/java`). Anything an integrator would want to reuse belongs in an extension (`client` or a `*/` module), so other distributions can pick it up; `app/` just composes and configures it. Wires all extensions together; the only module you run.
- **`tools/`** - Optional tool extensions (Google Workspace 6 modules + Brag + Skill Hub + Self Observe). Each is a standalone Quarkus extension with `deployment/` + `runtime/`. Brag and `google-auth` own a named database that `NamedDatasourceConfigSource` switches on only when its JDBC URL is given (details in [agents/cognition-memory.md](agents/cognition-memory.md)), so both ride in the published image. `qlawkus-tools-skill-hub` is the remote skill-registry client (search/install from skills.sh); it `requires` the `dev.omatheusmesmo.qlawkus.agent` capability and is the outward-facing counterpart to the in-`client` local skill subsystem. `qlawkus-tools-self-observe` (capability `self-observe`) lets the agent query its own telemetry; see [agents/telemetry.md](agents/telemetry.md).
- **`tools/qlawkus-tools-mcp-client`** - Optional MCP client extension (`deployment/` + `runtime/`, capability `mcp-client`; in `app/` through both the pom and the `agent.yml` `except` list, since the generator drops a pom dependency whose capability is not listed). Details: [agents/mcp-client.md](agents/mcp-client.md).
- **`tools/qlawkus-tools-web-fetch`** - Optional page-reading extension (`deployment/` + `runtime/`, capability `web-fetch`, config root `qlawkus.web-fetch.*`, `enabled` default `false`; `app/` turns it on). Details: [agents/web-fetch.md](agents/web-fetch.md).
- **`messaging/`** - Messaging extension (core + Discord/Telegram/Slack/WhatsApp adapters). Details: [agents/messaging.md](agents/messaging.md).
- **`integration-tests/`** - Per-feature integration test modules (smoke, cognition, markdown-only, google, terminal, brag, code-review, messaging, tool-access, guard, scenarios). Each is a standalone Quarkus app (`packaging=quarkus`), except `tool-access`. `markdown-only` is the proof of the database-free distribution (boots with no datasource); `cognition` depends on `cognition-pgvector` to exercise the Postgres path. `tool-access` is plain JUnit with no Quarkus app and pins the access class of every tool, see [agents/approvals.md](agents/approvals.md). `guard` runs whole prompt injection attacks against a model that obeys them, with the guards on and off: a new guard or a new way for data to leave needs a scenario there. `scenarios` plays the YAML conversations of `testing-internal`'s `ScenarioRunner` (`site/content/scenarios.adoc`). `image-no-database` is the published image as a test: pgvector, Brag and the Google tools on the classpath with no JDBC URL, which must boot on files with every database off.
- **`testing-internal/`** - Shared test utilities (depends on `qlawkus-client`).
- **`heartbeat/`** - Optional extension (runtime and deployment, capability `heartbeat`) that runs the owner's checklist as a periodic agent turn. Details: [agents/scheduler.md](agents/scheduler.md).
- **`triggers/`** - Optional extension (runtime and deployment, capability `triggers`) that lets an outside system start an agent turn through `POST /api/triggers/{name}`: a shared secret from the keystore, the body as untrusted data, and the reply in the owner's chat. Details: [agents/triggers.md](agents/triggers.md).

`app/` depends on `client`, `cognition-pgvector`, all `tools/*`, and `messaging` (core + discord + telegram). Slack and WhatsApp adapters are built but not in `app/` pom.

## Testing

```bash
# Single test class (-am builds upstream modules; the failIfNoSpecifiedTests flag
# stops sibling modules in the reactor from erroring when the class isn't theirs)
mvn test -pl client/deployment -am -Dtest=UserProfileTest -Dsurefire.failIfNoSpecifiedTests=false

# Unit tests for a single module (uses WireMock, no LLM needed)
mvn test -pl client/deployment

# Integration tests (LLM-dependent tests auto-skip if no API key)
mvn test -pl integration-tests/smoke

# The live provider contract test (requires a real LLM_API_KEY)
LLM_API_KEY=your-key mvn test -pl client/deployment,integration-tests/live-provider -am -Dtest=LiveProviderContractTest -Dsurefire.failIfNoSpecifiedTests=false

# Full build (skip ITs by default - skipITs=true in parent pom)
mvn verify

# Native ITs (enable with -Pnative)
mvn verify -Pnative
mvn verify -Pnative -Dnative.surefire.skip   # without repeating the JVM tests

# Composition maven-invoker IT (real reactor + qlawkus:generate). Needs qlawkus-composition-model
# in the local repo, so install first; off by default (skipITs) and under -Pnative.
mvn -pl composition-model install -DskipTests
mvn -pl composition-maven-plugin install -DskipTests -DskipITs=false
```

- `client/deployment/src/test/` - Extension build-time tests with WireMock-mocked LLM
- `integration-tests/*/src/test/` - QuarkusTest integration tests; some call real LLMs, some use `@InjectMock`
- LLM-dependent tests use `@EnabledIf("dev.omatheusmesmo.qlawkus.testing.QlawkusTestUtils#usesLLM")` - auto-skip when `LLM_API_KEY` is absent or "dummy", or when the module forces `qlawkus.test.mock-mode`
- Smoke tests (`integration-tests/smoke/`) hit real LLM: can take 5+ minutes per test
- Every `integration-tests/*` module that declares a `@QuarkusIntegrationTest` class must bind `maven-failsafe-plugin` (`integration-test` + `verify`, as `brag` does), or its `*IT` classes compile and never run, JVM or native. Their runtime config (file roots, `qlawkus.startup-thought.enabled`) is unprefixed rather than `%test`, because the packaged artifact boots in the prod profile.
- A property of whole turns that needs no attacker (what waits, what never runs, what the reply says) is a scenario file in `integration-tests/scenarios/src/test/resources/scenarios/`; an attack belongs to `guard`. `ScenarioRunner` counts a tool as called when `ToolSucceeded` fires, so a held, refused or failed call is not, and it resets permissions, facts and conversations, so the module must not share state with another. `testing-internal` has a Jandex index for its two beans: any class with a scope there becomes a bean of every integration test.
- `app/src/test/.../TokenReportTest` attributes every character of each request to a part of the prompt and writes `target/token-report` (published by the nightly). A new `##` section of the system prompt, or a new kind of message, fails it until `PromptParts` names the part it belongs to.
- A role that ships with `specialists` has cases and a measured score as test resources, and `ShippedRolesTest` fails without them. See [agents/crews.md](agents/crews.md).
- `integration-tests/live-provider/` is the only module whose tests call the real provider in a scheduled build of the whole project: one embedding call (asserting the configured dimension), one minimal call to the primary chat model and one to the `secondary` tier (called directly, not through the fallback chain; skipped unless `qlawkus.model.secondary-enabled` is true for the resolved kind), with no WireMock and no `mock-mode`, so a model the provider retires fails it where every WireMock-backed test stays green (#359). `LongTaskLiveTest` joins it only when `-Dqlawkus.test.long-task.runs=N` is given (see [agents/cognition-memory.md](agents/cognition-memory.md)) and `ScenarioLiveTest` only with `-Dqlawkus.test.scenarios.runs=N`, so the push and nightly runs skip both. The module reads the provider from the `LLM_*` environment and skips unless `LLM_API_KEY` is a real key (`LLM_KIND` and the model overrides when not on the default provider). The push and nightly builds run it in a step of its own that exports the `NVIDIA_API_KEY` repository secret as `LLM_API_KEY` (with `LLM_KIND: nvidia`), after the main build, which keeps `LLM_API_KEY: dummy`: the `LLM_*` variables are read by every module's provider resolution (`LlmKindConfigSourceFactory`), so exporting them for the whole job re-points the WireMock-backed modules at the real provider and breaks them. While that secret holds `dummy` the test skips. JVM-only: it keeps jar packaging under `-Pnative`.

## Formatting

The build formats Java sources in `process-sources` with `formatter-maven-plugin` and `impsort-maven-plugin`, using the Quarkus profile from `io.quarkus:quarkus-ide-config` (the Quarkiverse setup). `-Dno-format` skips it, and the pull request build checks it. The import sorter parses at the release of the build (`maven.compiler.release`), with a `javaparser-core` newer than the one it ships (3.28.0 rejects `yield` followed by a call or `new`), so a JDK upgrade needs a parser that knows the new syntax. The Eclipse formatter reads `<name>` inside `{@code ...}` as HTML and splits the Javadoc line, so write such placeholders in the middle of a line or rephrase them, and check the generated config reference.

## Dependency Injection

Inject through the constructor, into `private final` fields (Sonar `java:S6813`), in main code and in the integration-test apps. Tests then build the class with `new` and need no field access.

- A bean that extends another bean needs a no-args constructor in the parent, written by hand (`protected PgSoulStore()`): ArC adds the one a client proxy calls only when the superclass has one too.
- Two beans that need each other work as they are when one is `@ApplicationScoped`, because it is injected as a proxy. A `@Singleton` pair fails at build time.
- When a constructor grows past what one job needs, split the class by responsibility instead of going back to fields (`MessagingOrchestrator`, `QlawToolProvider` and `GuardedToolExecutors` came from that).

## Adding Tools

Create a CDI bean annotated with `@QlawTool` + `@ApplicationScoped` (with no scope it is a `@Singleton`; never `@Dependent`, because `QlawToolProvider` looks every tool up on each turn and would create it again). Methods annotated with `@Tool` are auto-discovered at build time by `ClientProcessor` (which also registers DTO records in `dev.omatheusmesmo.qlawkus.dto` for reflection). No manual registration needed.

New tool modules must also be added as dependencies in `app/pom.xml`.

A tool that needs an account, a backend or a switch implements `tool.ConditionalTool`, so its definition is not sent (and paid for) while it could only refuse. `isUsable()` runs on every turn, possibly on an event loop: answer from memory, never with a query. On a bean with a class level interceptor such as `@Logged`, mark it `@NoClassInterceptors`.

A tool that only acts on something another tool made (a job, a terminal, a crew) is named in `followUps()` of its bean, which implements `tool.FollowUpTools`, and is sent once `hasSubject` says there is something. It is asked on every round, so look at a map or at a file name, never parse a file. Never list the tool that creates the thing or the one that lists what exists: the model needs them to start and to answer that there is nothing. A bean whose tool results are in the conversation keeps all its tools, because the declarative `QlawkusAgent` ends the turn on a name it was not given.

Every tool definition is paid for in every model request, so `FixedPromptSizeTest` in `app` bounds each one (1,200 characters as JSON, with a list of longer ones that may only shrink), all of them together and the system prompt. Say in a description what the name and the parameters do not. A bean whose tools are used once in a while also gets `@Toolkit`: with `qlawkus.agent.toolkits.enabled` (the default) its tools are sent only after the model opens the kit. `Toolkits` stores nothing (a kit is open while the answer of `openToolkit` is among the messages), and `QlawToolProvider` is then dynamic, except for a crew worker, whose grant is read from the thread that starts the turn.

A tool that returns text a third party wrote (an email, a file, a title in a confirmation) frames it with `guard.UntrustedFrame`, see [agents/approvals.md](agents/approvals.md).

A tool that makes outbound HTTP calls follows the retry contract in [agents/resilience.md](agents/resilience.md): throw `TransientHttpException` for transient failures, and annotate the single HTTP call rather than the tool method.

A tool sees the caller's context on both paths. On `chatSync` it runs on the caller's thread, so the `AgentDeliveryContext` ThreadLocal and the request context are already there. On the streaming path (`AgentStream`) it runs on the model client's callback thread, so `StreamedToolContext` captures the caller's delivery values and request context when the turn starts (keyed by conversation) and restores them around each call: `ContextBridgingToolExecutor` for `@QlawTool` tools (inside the metering of `GuardedToolExecutors`) and `StreamedToolWrapper` for the tools declared on `@RegisterAiService(tools = ...)`, the seam quarkus-langchain4j exposes for them. With no caller request context a fresh one lives for that call only. A new tool that reads request-scoped state or the delivery context needs nothing more; a new tool seam must go through this bridge, not read the ThreadLocal directly.

## Extension Development

Every module here (`client`, `tools/*`, `messaging/*`) is a full Quarkus extension: a `runtime/` + `deployment/` pair. Rules that keep that pattern correct:

- **Dependency direction is one-way.** `deployment/` depends on `runtime/` (plus other extensions' `*-deployment` artifacts); `runtime/` must NEVER depend on any `deployment` artifact. The Maven plugin validates this and fails the build if a required deployment dependency is missing.
- **Three bootstrap phases.** Build-time *augmentation* runs `@BuildStep` processors (e.g. `ClientProcessor`) - it reads the Jandex index, never loads app classes, and records bytecode. `@Record(STATIC_INIT)` bytecode runs in a static initializer (framework boot, bean wiring; do NOT open ports, start threads, or read runtime config here). `@Record(RUNTIME_INIT)` bytecode runs in `main` (ports, runtime config, service start). Push work to STATIC_INIT when possible.
- **Build steps talk via build items, not fields.** A build-step class is instantiated per invocation and discarded; share state only through immutable `*BuildItem`s. Always produce a `FeatureBuildItem`. A step runs only if something consumes what it produces.
- **Recorders bridge build to runtime.** `@Recorder` methods in `runtime/` are *recorded* (not executed) at build time; their calls replay at runtime. Parameters must be bytecode-serializable (primitives, strings, config objects, `RuntimeValue<T>`). Wrap complex objects in `RuntimeValue<T>`.
- **Config is `@ConfigMapping` interfaces.** `@ConfigRoot(phase = RUN_TIME)` + `@ConfigMapping(prefix = "qlawkus...")`, JavaDoc on each accessor (it becomes the generated config-reference description), `@WithDefault` for defaults, `Optional<T>` for optional, `Map<String, X>` for keyed/dynamic config (see `MessagingConfig`). Choose phase by need: `BUILD_TIME` (build only), `BUILD_AND_RUN_TIME_FIXED` (read at build, immutable at runtime), `RUN_TIME` (re-read each run, overridable).
- **CDI registration.** Register extension beans with `AdditionalBeanBuildItem`; use `@DefaultBean` for anything app code should be able to override; `SyntheticBeanBuildItem` for beans built through a recorder.
- **Native image.** Reflection needs registration - `ClientProcessor` already registers `dev.omatheusmesmo.qlawkus.dto` records and, in any package, the return type of every `@Tool` method on a `@QlawTool` bean with its type arguments and the records it holds (an unregistered result fails the whole turn in native only); other reflective types (models, DTOs read elsewhere) must be added via `ReflectiveClassBuildItem` (or `@RegisterForReflection`). Use `NativeImageResourceBuildItem` to bundle resources. Verify with `mvn verify -Pnative`.
- **A Quarkus application declares the deployment artifacts too.** A module with `packaging=quarkus` (`app`, `integration-tests/*`) lists, for every extension of this repository it pulls in, the `-deployment` artifact as a `test` scoped `pom` dependency with `*:*` excluded. The Quarkus plugin resolves them outside the reactor, so without it `mvn -T` can reach the module first. `scripts/check-reactor-order.py` fails the pull request build when one is missing.
- **A new optional extension must declare its composition capability.** Add `metadata.qlawkus.capability` to the module's `src/main/resources/META-INF/quarkus-extension.yaml` (create the source template if the module only relied on the generated one). That single key is what the `qlawkus-maven-plugin` `ReactorCatalog` maps to the module's coordinates, so the `agent.yml` manifest can compose the extension in or out. A module with no key is treated as always-present skeleton and is never toggled - so forgetting it means the capability silently cannot be selected. Name capabilities namespaced where natural (`messaging.discord`, `cognition.pgvector`); several modules may share one name to move as a unit (`google-workspace`). Keeping it in `quarkus-extension.yaml` (not the pom) is deliberate: that metadata rides into a published Quarkus platform catalog, so the same key serves both the in-repo `ReactorCatalog` and a future published-artifact catalog for consumers building from `agent.yml` without cloning.
- **Before inventing a build item, check the catalog**: [all build items](https://quarkus.io/guides/all-builditems).

### Reference links

Official Quarkus documentation:

- [Writing Your Own Extension](https://quarkus.io/guides/writing-extensions) - canonical guide
- [All build items reference](https://quarkus.io/guides/all-builditems) - the extension SPI
- [Adding extensions to the Quarkus ecosystem / Quarkiverse](https://github.com/quarkusio/quarkus/wiki/Adding-extensions-to-the-Quarkus-ecosystem)

Community tutorials and walkthroughs:

- [Quarkus: Greener, Better, Faster, Stronger](https://jtama.github.io/posts/quarkus-greener-better-faster-stronger/) (Jérôme Tama) - Dev Services, annotation transform, recorders ([source](https://github.com/jtama/quarkus-extension-demo))
- [How NOT to Create a Quarkus Extension](https://www.loicmathieu.fr/wordpress/informatique/quarkus-tip-comment-ne-pas-creer-une-extension-quarkus/) (Loïc Mathieu) - when a simple JAR + Jandex is enough instead
- [Developing a Quarkus Extension](https://matheuscruz.dev/2024/01/12/developing-a-quarkus-extension/) (Matheus Cruz) - recorders, Gizmo, Jandex scanning ([source](https://github.com/mcruzdev/quarkus-useful))
- [Creating a Quarkus Extension](https://blog.sebastian-daschner.com/entries/creating-a-quarkus-extension) (Sebastian Daschner) - video walkthrough ([source](https://github.com/sdaschner/blink-extension))
- [How to Implement a Quarkus Extension](https://www.baeldung.com/quarkus-extension-java) (Baeldung) - Liquibase extension tutorial

Resource collections:

- [Quarkus Extensions Resources](https://hollycummins.com/quarkus-extensions-resources/) (Holly Cummins) - curated guides, talks, and posts

## Databases

Up to 3 PostgreSQL databases, all managed by Flyway:
- **`qlawkus`** (default) - Main: persona, owner profile, chat history, episodic journal, pgvector embeddings, agent-created scheduled tasks. **Only present when the `cognition-pgvector` extension is on the classpath** (it owns the default datasource, the 8 `V1..V8` migrations, and the pgvector config, contributed via its `META-INF/microprofile-config.properties`). A markdown-only build has no default datasource and never connects to Postgres.
- **`qlawkus_google_auth`** - OAuth credentials + state (Google tools extension)
- **`qlawkus_brag`** - Career brag documents (Brag tool extension; its own named `brag` datasource, independent of cognition)

**A migration only adds** (tables, columns with a default, relaxed constraints); a rename or drop waits for the next release, so the previous release still starts on the new schema with `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS` (and its `__GOOGLE_AUTH__` and `__BRAG__` forms). `scripts/smoke-rollback.sh` proves it before every image is published; a change that cannot be additive says so in its release note and in that script.

In Docker, `docker/postgres-init/01-create-databases.sql` creates the extra DBs. In dev mode, Flyway `clean-at-start` resets schema on every restart.

## Documentation

One source, one generated mirror. **Edit only `site/content/`** - everything else is built from it.

**Every PR documents its own change, in the same commit.** A feature PR ships the user-facing page or section under `site/content/` (mirrored to `docs/modules/ROOT/pages/`, see below), a `config-reference.adoc` include for each new `qlawkus.*` config root, and, when it adds a subsystem or changes how one is wired, the matching entry in this file's Architecture list or in the page under `agents/` that it points to. A fix updates the page that already describes the behavior it changes. `site/content/` is the source of truth for what a feature does and how it is configured, so `AGENTS.md` and `agents/` never repeat it: they carry only what a person changing the code needs (invariants, the reason behind a choice, traps) and link to the page for the rest. Keep `AGENTS.md` itself short; a new subsystem gets a page under `agents/` and one line in the Architecture list. Documentation is part of the definition of done, never a follow-up PR; a reviewer can ask for it before merge.

- **`site/content/*.adoc`** - hand-written pages (the Roq site). This is the source of truth. Every page declares its place in the navigation in its header: `:page-nav-group:` (the sidebar group), `:page-nav-order:` (an integer, global: groups appear in the order of their lowest page) and, when it differs from `:page-title:`, `:page-nav-title:`. A page without the first two fails the docs build. Adding a page therefore needs no template or nav edit.
- **`site/data/nav.yml`** and **`docs/modules/ROOT/nav.adoc`** - **generated** navigation. `docs/nav/DocsNav.java` (run by the `generate-docs-nav` execution of `docs/pom.xml`, `exec-maven-plugin`) reads those attributes and writes both, so the Roq sidebar (`site/templates/layouts/default.html` loops over `cdi:nav.groups`) and Antora can never list different pages. The current page is highlighted by comparing its source path (`page.source.path`) with the entry's `file`, never by title, so renaming a title keeps the highlight. Never edit either file by hand.
- **Site extras.** Search is the Roq Lunr plugin (`quarkus-roq-plugin-lunr`): `site/content/search-index.json` is the build-time index, the script and its stylesheet are bundled, so it works offline; `site.ignored-files=includes/**` keeps the generated config tables out of the results (the `include::` directives still resolve), and `docs-preview-build` mirrors `site/content` without `search-index.json`. Copy buttons on code blocks are `site/web/app.js`. Dark mode follows the shared tokens block in `site/web/app.css` (`prefers-color-scheme`), and the search theme variables and Mermaid theme follow it.
- **Drift check.** `scripts/check-docs-drift.sh` fails when `docs/`, `site/content/includes/` or `site/data/` differ from what is committed. The `docs-preview-build` workflow runs it right after `mvn -f docs/pom.xml verify`, so a commit that changes `site/` without the regenerated mirror, or a hand edit of a generated file, fails the PR. `scripts/test-docs-nav.sh` tests the generator and the check against throwaway fixtures.
- **`site/content/includes/*.adoc`** - **generated** config reference. `docs/pom.xml` runs `quarkus-config-doc-maven-plugin` (build-time augmentation, no datasource, depends on every `*-deployment` artifact) which writes one file per config root from the `@ConfigMapping` JavaDoc into `site/content/includes/`. Never edit these by hand - they are overwritten every build.
- **`site/public/images/`** - committed images served at the site root: `diagrams/*.svg` (hand-written SVG with `<title>`, `<desc>` and a dark palette via `prefers-color-scheme`, no build-time diagram toolchain) and `console/<page>-{light,dark}.png`, one pair per sidebar page. Pages reference them as `../images/...` because Roq serves each page at `<name>/index.html`. Regenerate the screenshots with `scripts/docs-screenshots.mjs` against a throwaway instance (not run in CI, so the build stays deterministic); `scripts/check-docs-content.sh` fails when a console page lacks its section or image, a diagram lacks its accessible text, an image or `xref:` target does not exist, or a task guide is missing. A new console page needs its section in `console.adoc` and both images in the same PR.
- **`docs/modules/ROOT/pages/*`** - the Antora copy. The `sync-site-to-antora` execution in `docs/pom.xml` (`maven-resources-plugin`, `verify` phase) copies all of `site/content/` here. It is a generated mirror; **never edit `docs/` directly** (the next build overwrites it). If you must commit the mirror without a full build, copy the changed file from `site/content/` to the matching `docs/modules/ROOT/pages/` path.

Regenerate after a config change:

```bash
mvn install -DskipTests                  # build extensions so config metadata is available
mvn -f docs/pom.xml verify -DskipTests   # generate includes/ and the navigation, then mirror site/ -> docs/
scripts/check-docs-drift.sh              # nothing generated may differ from what is committed
```

**`config-reference.adoc` is hand-written**, not generated. It surfaces each generated table with an `include::` directive. A `@ConfigMapping(prefix = "qlawkus.foo")` interface produces `qlawkus-client_qlawkus.foo.adoc`; the aggregate `qlawkus-client.adoc` holds **only** the `quarkus.*`-rooted properties. So **adding a new `qlawkus.*` config root requires adding a matching `include::includes/qlawkus-client_qlawkus.foo.adoc[]` line** under "Core agent" in `config-reference.adoc`, in **both** trees, or the new properties never render. (This is exactly how the entire `qlawkus.*` surface was silently dropped after the `@ConfigMapping` migration.)

## Key Entry Points

- `client/runtime/.../agent/AgentService.java` - `@RegisterAiService` interface (ReAct agent, `maxSequentialToolInvocations = AgentToolLimits.MAX_SEQUENTIAL_TOOL_INVOCATIONS`); wires `systemMessageProviderSupplier`, `retrievalAugmentor` (Active Memory), tools, and `toolProviderSupplier`. The declarative `QlawkusAgent` (messaging) cannot take that attribute, so `AgentToolLimitConfigSourceFactory` publishes the same constant as `quarkus.langchain4j.ai-service.max-tool-executions` (ordinal 100). That key is deprecated upstream, but in quarkus-langchain4j 2.0.0 the `QlawkusAgent` path reads only it: `max-tool-calling-round-trips` leaves the messaging ceiling at 10 (`MessagingTurnToolLimitTest` fails), so keep this key until upstream routes the agent through the replacement; without it the upstream default of 10 applies and a turn with more tool rounds fails and replays on the fallback path (#446)
- `client/runtime/.../rest/ApiResource.java` - `POST /api/chat` (SSE) and `POST /api/chat/sync`
- `client/runtime/.../cognition/SoulEngine.java` - Builds the dynamic system prompt: `Soul` persona + `UserProfile` owner block + execution-bias section, injected every turn
- `client/runtime/.../deployment/ClientProcessor.java` - Build step: discovers `@QlawTool` beans + DTOs for reflection
- `client/runtime/.../model/PrimaryChatGuard.java` - `TypedGuard` around the primary chat model: retry, circuit breaker, and the switch to the fallback provider
- `client/runtime/.../health/` - `ModelReadinessCheck` and `CognitionReadinessCheck`, the two checks behind `/q/health/ready`

## CI / Release

The GitHub Actions workflows:

- **`build-pull-request.yml`** - On PR: quick build → impacted-module set (Scalpel) → JVM test matrix (per module) → native IT matrix (per IT module) → build report. No API key passed → LLM tests auto-skip. See "Incremental pull request builds" below
- **`build-push.yml`** - On push to main: full `mvn clean install` with `LLM_API_KEY: dummy`, then a separate step running only `integration-tests/live-provider` with the `NVIDIA_API_KEY` secret
- **`build-nightly.yml`** - Cron seg-sex 02:00 UTC + dispatch: JVM + native build, same `NVIDIA_API_KEY` secret. Its `measure-native` job fails when size, start time or memory pass the margins in `scripts/footprint-baseline.json` (`scripts/check-footprint.sh`, tested by `scripts/test-check-footprint.sh` in `footprint-gate.yml`; see "Native footprint" in `site/content/operations.adoc`)
- **`profile.yml`** - Weekdays, dispatch and PRs that touch `scripts/perf/**`: builds `markdown-only` and runs `scripts/perf/profile.sh` against a scripted model, fails on a missing or empty artifact and uploads them. The per-step start breakdown comes from profiler stacks because Quarkus 4.0.1 never calls `StepTiming.printStepTime`, so `quarkus.debug.print-startup-times` prints nothing
- **`benchmark.yml`** - Compares Qlawkus with other self-hosted agents (`scripts/benchmark/compare.py`; each product's setup and what differs from its defaults is in `products.py`). PRs that touch it and a weekly run measure Qlawkus alone with a scripted model, so the harness does not rot; the comparison itself is dispatch only, every product on the same machine, and writes the raw results as an artifact. The harness signs in through the setup token line of the log, `/console/first-run` and `/api/sessions`: a change to any of them changes `products.py` too
- **`role-evaluation.yml`** - Sundays and dispatch: measures the shipped specialists with a real model and the `NVIDIA_API_KEY` secret, and fails when one falls below its bar. A dispatch for one role writes the score its pull request commits
- **`pre-release.yml`** - On PR that changes `.github/project.yml`: validates version is not SNAPSHOT, blocks forks
- **`release-prepare.yml`** - On PR merge that changes `.github/project.yml`: sets POM version, tags (no `v` prefix), pushes tag, bumps to next SNAPSHOT
- **`release-perform.yml`** - On tag push: builds artifacts, creates draft GitHub Release with PR-based changelog, then calls `publish-images.yml`
- **`publish-images.yml`** - Reusable (`workflow_call` from release, `workflow_dispatch` for a dry run, `push` defaults to false): builds the JVM and `-native` images in-container, smoke boots each and then upgrades it from the previous release on the same volume (`scripts/smoke-upgrade.sh`) and boots the previous release on its migrated databases (`scripts/smoke-rollback.sh`), then scans it with Trivy and keeps its SBOM (`scripts/scan-image.sh`: it fails on a fixable CRITICAL finding, exceptions in `.trivyignore.yaml` carry a reason and an expiry date); `release-perform.yml` checks the licenses of the distribution SBOM that `quarkus-cyclonedx` writes in `app` (`scripts/check-licenses.sh`, allowlist in `.license-allowlist.txt`) and attaches it, and the `manifest` job signs the joined manifest with cosign, attests its provenance and verifies both (the `image` composition, `QLAWKUS_COMPOSITION=image`; the devtools variant is build-from-source only) and pushes them to `ghcr.io/<owner>/qlawkus` with the version tag, plus `latest` variants on a release

### Incremental pull request builds

The pull request build runs only what the diff can affect. In `quick-build`, after the full install, Maveniverse Scalpel (`.mvn/extensions.xml`, off by default in `.mvn/maven.config`, switched on only for that step) compares the branch with `origin/<base>` in report mode and lists the impacted modules (direct and downstream, not upstream) in `impacted.txt`. `.github/filter-modules.sh` intersects that list with the top-level modules and the `integration-tests/*` modules to build both matrices, and each JVM job narrows its aggregator with `-pl` through `.github/impacted-pl.sh` (a change in `messaging/slack/runtime` runs the `messaging`, `integration-tests` and `docs` jobs, `-pl slack/deployment,slack/runtime` under `messaging`, and the `messaging` native IT only). `.github/native-modules.sh` then leaves out of the native matrix the modules that build no native image (`tool-access`, `live-provider`, `guard`, `scenarios`), whose tests run in the JVM matrix. `scripts/test-impacted-modules.sh` tests the three scripts, and the quick build runs it.

The native jobs pass `-Dnative.surefire.skip`, which turns on the `native-surefire-skip` profile of the root `pom.xml`: the JVM tests of the module ran in the JVM matrix already, so the native job only compiles and runs its `*IT` classes. Do not replace it with `-DskipTests` (failsafe reads that too, so the native tests would be skipped) nor with a `skipTests` property defaulted in the pom (it would win over the `-DskipTests` of the image builds).

Scalpel ignores only documentation (`excludePaths` in `.mvn/maven.config`: `agents/**` and the root `*.md` pages, never a glob like `*.md`, which also matches resources under `src/` such as `default-soul.md`), and `.github/unowned-changes.sh` sends any changed file outside a module directory (`run.sh`, `docker/`, a compose file) to the full matrix, because a file like that lands on the root module and Scalpel reports a partial set for it.

It fails safe to the full matrix, never to fewer tests: no report, `fullBuildTriggered`, an empty impacted set (a change to `*.md` or `*.txt` only), a change under `.github/**`, `.mvn/**`, `mvnw*` or `scripts/**` (the `disableTriggers` in `.mvn/maven.config`), a base branch named like a release (`1.2`), or the label `ci/disable-scalpel` on the pull request (read through the API, so adding it and re-running the workflow is enough). An empty filtered matrix is a GitHub configuration error rather than a skip, so `jvm-tests` and `native-tests` carry `if: ... != '[]'`.

To see what a change would run, from the repository root after a full `./mvnw install -DskipTests`: `./mvnw -q -Dscalpel.enabled=true -Dincremental -Dscalpel.mode=report -Dscalpel.baseBranch=origin/main -Dscalpel.reportFile=target/scalpel-report.json validate`, then `jq -r '.affectedModules[] | select(.category != "UPSTREAM") | .path' target/scalpel-report.json`. The quick build, which every job waits for, deletes the preinstalled toolchains in parallel and installs with `-T 1C`; the native reflection check of the quick build runs only when `client`, `messaging` or `integration-tests/messaging` is impacted, and `agents/**` does not trigger the workflow. `build-push` and `build-nightly` keep the full matrices and the full native optimization, and the merge ruleset requires no status check, so a skipped job blocks nothing. Ported from quarkiverse/quarkus-langchain4j#2998.

Maven cache: only `build-push` (key `build`) and `build-nightly` (key `nightly`) save `~/.m2`, and only on the default branch. Every other job (pull requests, releases, docs) restores with `actions/cache/restore` and falls back to the newest entry, because a copy saved under a PR or tag ref is unreadable by any other ref and the repository quota is 10 GB. `publish-images` writes no GHA layer cache: the Dockerfiles `COPY` the repository first, so almost nothing is reused. Check usage with `gh api repos/omatheusmesmo/Qlawkus/actions/cache/usage`. The key hashes every `pom.xml`, `maven-wrapper.properties` and `.mvn/extensions.xml`: an exact hit saves nothing, so a key that ignored the extensions file kept a cache older than the Scalpel extension, and each pull request then downloaded it from Maven Central and could fail on a 429 (#1130). Every workflow runs `./mvnw`, never the runner's own `mvn`, so the Maven that reads the cache is the one that wrote it. A plugin that only a pull request runs never reaches the cache, which is why `build-push` checks the format too: without it each pull request downloaded the formatter from Maven Central and could fail on a 429. `build-push` saves it before the live provider contract, so an outage of the provider does not leave every job without a current cache.

Release flow: edit `current-version` in `.github/project.yml` → open PR (triggers `pre-release` validation) → merge triggers `release-prepare` → tag push triggers `release-perform` → edit/publish draft release.

The review bot reads `.github/thrillhousebot.yml` (files it never reviews, per-path rules) and `.github/thrillhousebot.md` (prose gotchas). Keep both in step with what is generated and how the stores are wired.

Tags have no `v` prefix (e.g. `0.7.2`, not `v0.7.2`). Dependabot enabled for GitHub Actions + Maven dependencies (daily, ignores `io.quarkus:*`).

## Gotchas

- `client/` Dev Services for LLM are **disabled** in `client/runtime/application.properties` (`quarkus.langchain4j.devservices.enabled=false`) - they're enabled only in `app/` via profile overrides
- `app/` dev profile sets `flyway.clean-at-start=true` on all datasources: all data is wiped on every `quarkus:dev` restart
- Prod Docker exposes port **8742** (not 8080) for Google OAuth redirect URI compatibility
- `@Logged` on `AgentService` is an interceptor that logs agent interactions
- `SoulEngine` default timezone is `America/Sao_Paulo`
- `pty4j` + JNA are direct dependencies in `client/runtime` for interactive shell tool support
