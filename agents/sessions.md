# Sessions

Read this page before changing how a conversation is identified, kept, suspended or shown to the owner. The epic is #993; the user-facing behavior will live in `site/content/messaging.adoc` and `site/content/memory.adoc` once it ships, and this page holds only the rationale and the traps.

## Decision: Chat Scopes (#994)

Sessions are modeled by our own `Session` entity keyed by the existing `memoryId`, on our own stores. The LangChain4j Chat Scopes feature (`quarkus-langchain4j-chat-scopes`, pinned at `2.0.0.CR1`) is not used to carry them.

### What Chat Scopes is

Checked in the `2.0.0.CR1` jar (`javap`) and in the Quarkiverse "Quarkus Chat Scopes" page (dev line, the page states no version):

- A scope has an id, a route and an optional parent. `ChatScope.begin`, `push`, `pop` and `end` start, nest, unnest and end a conversation; `activate(id)` and `deactivate` attach one to the current thread. Beans annotated `@ChatScoped` and `@PerChatScoped` live as long as the scope; `@InvocationScoped` lives for one top level call.
- The scope id is the default memory id: `ChatScopeDefaultMemoryIdProvider` returns `ChatScope.id()` when a scope is active, and it is consulted only when an AI service method declares no `@MemoryId`. Every AI service of ours takes `@MemoryId String memoryId` (`QlawkusAgent.chat`, `AgentService`), so the default is never reached.
- Passivation exists so scoped beans survive a restart. The SPI is `ChatScopeStore` (`beginPassivate`, `activate(id)`, `activateBean`, `destroy`); it stores **bean state**, serialized to JSON with Jackson (transient fields ignored), in a flat file (default `/tmp/chatscopes`), MongoDB or Redis. It does not store chat messages; the page never says it does.
- Messages stay in whatever `ChatMemoryStore` the application provides. `ChatScopeMemory.clearMemory`, `scheduleWipe` and `abortWipe` wipe the memory of the current scope through `ChatMemoryRemovable.removeAll`.
- The module is built around `@ChatRoute`, remote invocation (websocket, and per the page email and SSH) and a request context per route. `quarkus-langchain4j-chat-scopes` depends on `quarkus-vertx`, `quarkus-qute`, `quarkus-virtual-threads` and `quarkus-smallrye-context-propagation`.

### What we need that it does not give

| Need | Chat Scopes |
| --- | --- |
| A durable transcript owned by our `WorkingMemoryStore` (markdown, pg, hybrid) | Not its job: it uses the app's `ChatMemoryStore` and its passivation stores hold bean state only |
| Kind, status, lifetime, title, summary, bindings per session, listable | No such entity |
| Suspend an idle session with a persisted summary, resume with summary, work state and last N messages | No: its end of life is wipe or destroy |
| A binding from a channel place (Discord thread, Telegram topic, chat) to a session, persisted | No: a scope is opened by a route call, not looked up by channel place |
| `qlawkus-shared` kept as the main session so no file moves on upgrade | A scope id is generated per scope |
| Markdown and Postgres backends chosen at boot by `CognitionStoreSelector`, no reflection (tree model mappers), native image | Passivation is Jackson on bean classes, a reflective mapper, and only file, Mongo and Redis stores exist |
| One session shared by the console, Discord and Telegram | A scope is opened per route call; sharing one across channels is not a feature it describes |

### Verdict

Do not use Chat Scopes for session identity or persistence. Build `Session` and `SessionStore` (#996), `SessionResolver` (#997) and suspend and resume (#998) on our stores. Nothing in Chat Scopes replaces them, and adopting it would add a second owner of the conversation id next to `memoryId`, a Jackson passivation path outside our no-reflection rule, and the websocket route machinery for no gain.

### Not verified

Stated so nobody reads silence as a yes. A later change that wants Chat Scopes for a narrower purpose must check these first:

- Whether the `owner` and `crew` compaction profiles and the `CompactionReport` event behave the same when a scope is active.
- Whether a scope follows a call onto the streaming callback thread. `ChatScopeThreadContextProvider` is a MicroProfile context propagation provider, so it follows executors that propagate context; the streamed path here is bridged by `StreamedToolContext` instead, which does not know about scopes.
- Whether the module works in the native image we publish.
- Whether `@Agent` declarative agents (`QlawkusAgent`) take part in a scope as `@RegisterAiService` beans do.
- The `@SessionScoped` and agentic `AgenticScope` options: the agentic scope lives for one agent invocation, which is the wrong lifetime for a session; `@SessionScoped` is documented for websocket-next only.

The decision rests on the first table, not on these four checks: even if all four were favorable, the needs in that table are still ours to build.

## Invariants for the sessions work

- The session id is the `memoryId`. The main session keeps `qlawkus-shared` and crews keep `qlawkus-crew-...`, so no transcript file moves on upgrade.
- A task session isolates its transcript; facts, the owner profile and the persona stay global.
- The owner creates and closes sessions. The agent may suggest one and never creates, switches or closes one.
- A persistent session is suspended with a stored summary and never archived without one. If the summary cannot be produced the session stays active.
- No entry point builds a memory id by itself; the resolver does.
