# Sessions

Read this page before changing how a conversation is identified, kept, suspended or shown to the owner. The epic is #993; the user-facing behavior will live in `site/content/messaging.adoc` and `site/content/memory.adoc` once it ships, and this page holds only the rationale and the traps.

## Decision: Chat Scopes (#994)

Sessions are modeled by our own `Session` entity keyed by the existing `memoryId`, on our own stores. The LangChain4j Chat Scopes feature (`quarkus-langchain4j-chat-scopes`, pinned at `2.0.0`) is not used to carry them.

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

## The session record and its store (#996)

`session.Session` is a record: `id`, `kind` (`MAIN`, `TASK`, `CREW`, `SYSTEM`), `status` (`ACTIVE`, `SUSPENDED`, `CLOSED`), `lifetime` (`EPHEMERAL`, `PERSISTENT`), `ttl`, `title`, `summary`, `summaryAt`, `createdAt`, `lastActivityAt`, `updatedAt`, `closedAt`, `closeReason` and `bindings` (`SessionBinding(providerId, chatId, threadId)`). It holds the facts about a conversation; the transcript stays in `WorkingMemoryStore` under the same id. `store.SessionStore` is the SPI, behind `CognitionStoreSelector` like the others.

- **`updatedAt` is not in the issue's first sketch and is required.** Hybrid and pg keep the copy with the newer `updatedAt` per id, as `OwnerChatStore` does with `lastSeen`. No other field works: a close or a suspend does not move `lastActivityAt`, so a stale ACTIVE copy could win and reopen a closed session. Whoever changes a session sets `updatedAt` to now; `SessionStore.save` ignores a copy older than the stored one, and a copy with the same `updatedAt` replaces it. Instants are truncated to microseconds in the record so every backend reads back an equal session. `SessionRepository.save` takes `pg_advisory_xact_lock(hashtext(id))` before it reads the row: a row lock cannot cover an insert, so without it two callers recording the same new session at once (the console and a channel resolving the main session together) collide on the primary key (`PgSessionStoreTest.manyCallersRecordingTheSameNewSessionAtOnce...`).
- **`find` synthesizes, `findRecorded` does not.** `find` falls back to `LegacySessions.synthesize`, the only place that decides kind and lifetime from an id: `qlawkus-shared` and `qlawkus-rest` are persistent `MAIN`, `qlawkus-crew-*`, `qlawkus-system` and `qlawkus-heartbeat` are ephemeral (`CREW`, `SYSTEM`) with no ttl, an archived transcript or an unknown id has none. The result is never saved, and its timestamps are the epoch so any recorded copy is newer.
- **`list` returns only recorded sessions**, so `qlawkus-shared` is absent until something saves it. #997 must resolve the main session through `find`, not through `list`.
- **`findByBinding` ignores `CLOSED` sessions**, and a `null` thread id matches only a binding with no thread, never a thread of that chat. It is a default method over `list`, so it reads every file on the markdown backend. Cache or index it in the issue that puts it on the message path; the `(provider_id, chat_id, thread_id)` index already exists for that.
- **Ids are file names.** `SessionIds.isStorable` (a letter or digit first, then letters, digits, `.`, `_`, `-`, at most 160) guards the markdown path, `save` and the `session.id` check constraint. `find` of an id that fails it is empty; `save` throws.
- **A read never records a session, but pg and hybrid may repair one.** `SessionRecovery` copies a session that is already recorded to the side that lacks it or holds an older copy (the database always, the files only in hybrid). An upgrade has no session files and no rows, so it repairs nothing and writes nothing until a session feature saves one.
- **Pg and hybrid always read the files too**, through `SessionRecovery`, so a switch from markdown keeps the sessions the files hold; only hybrid writes the files back. The same tests that pin owner chats pin it here at unit level (`PgSessionStoreTest`); `RuntimeBackendSwitchTest` cannot show data surviving a reboot, only which bean answers.
- **Readiness does not probe the session store yet.** `WriteProbe.verify` creates the directory, which would make an upgrade write `sessions/` at the first poll. The issue that adds the first writer wires `verifyWritable` into `CognitionReadinessCheck`.
- **Every id the code builds today is storable.** Crew worker names are `[a-z][a-z0-9-]{0,31}` and crew ids 16 hex characters (`CrewService`, `CrewStore`), so `qlawkus-crew-<id>-<worker>` is at most 62 characters. A new id scheme must satisfy `SessionIds`, or `find` will synthesize it while `save` throws.
- **Tables.** `V14__session.sql` adds `session` and `session_binding` (additive; `PgWriteProbe.Table` lists exactly the DML the repository issues: INSERT and UPDATE on `session`, INSERT and DELETE on `session_binding`).

## The resolver (#997)

`session.SessionResolver` is the only place that turns "who is asking" into a conversation id; `DefaultSessionResolver` (`@DefaultBean`) is the implementation. A `SessionRequest` carries `providerId`, `chatId`, `threadId`, an optional `explicitSessionId` and a `SessionOrigin`. First match wins: the named session (it must exist and not be `CLOSED`, else `UnknownSessionException`), the open session bound to exactly this provider, chat and thread, the origin's own conversation (the heartbeat and the startup thought), then the main session.

- **Reading never records.** The resolver calls `find` and `findByBinding` and never `save`; `SessionResolverTest.resolvingNeverRecordsAnything` pins it. The main session comes from `find`, which synthesizes `qlawkus-shared`, because `list` omits an unsaved session.
- **A thread nobody bound resolves to the main session**, never to the session bound to its chat: a `null` thread matches only a binding with no thread, so a message in a thread must not land in another session by accident. The owner creates sessions; the hint that says how to start one in a thread waits for the session commands (#999).
- **A crew's binding records, it never routes.** `DiscordCrewSessions` saves the crew's thread as a `CREW` session bound to (`discord`, parent channel, thread). `SessionStore.findByBinding` skips `CREW` sessions, so the owner's question in that thread is still answered in the owner's conversation (shared by design) with the crew hint, not in `qlawkus-crew-<crewId>`, whose id the unattended machinery reads as a worker conversation and which has no transcript. `DiscordCrewSessionsTest` and `SessionResolverTest` pin both.
- **`qlawkus.agent.shared-context.enabled=false` keeps the old ids exactly**: a chat resolves to `provider:chat` (the thread is ignored, as it was), and the REST, console, voice and scheduled-task origins to `qlawkus-rest`. A `provider:chat` id is not a storable session id (`SessionIds`), so `LegacySessions.perChat` builds that session in memory and it is never saved.
- **A routine and a scheduled task resolve to the main session**, as they did. The issue sketched an ephemeral session of their own, but nothing drops an ephemeral session after its ttl yet, so moving them would pile up transcripts. Do it with the change that adds the reaper.
- **The crew origin always names its session** (`inSession`); it has no fallback.
- **`ConversationId.SHARED` and `REST` are now named only by the resolver, `LegacySessions` (which decides a session's kind from an id) and `CrewViews` (which only compares ids to label a conversation).** `grep -rnE "ConversationId\.(SHARED|REST)" --include=*.java` on `src/main` shows exactly those. The constants that identify the heartbeat, the system conversation and crews in checks (`HeartbeatApprovalRequirement`, `UnattendedHolds`, `AgentTurn`) stay: they recognise an id, they do not build one.
- **`AgentDeliveryContext` carries `threadId`**, set by the messaging orchestrator from `MessagingMessage.threadId()` (the thread is `replyChatId` when that differs from the chat). `Snapshot`, `restore`, `scoped` and the streamed bridge (`StreamedToolContext`) carry it. Approvals and scheduled tasks store it next to the chat (`ApprovalRequest.threadId`, `TaskDestination.threadId`, `thread_id` columns from `V15`, a missing key in the markdown layouts reads as none), and the events that deliver a reply (`WorkflowResultReadyEvent`, `ApprovalPromptEvent`) carry it. `chatId` stays the parent chat, which `OwnerChatDirectory`, the ambiguity checks and the failure notices key on; the thread is only where the send goes. The thread is taken from the origin only when the task is for the origin's own provider: a task for another provider resolves to that provider's last chat with no thread, so a Discord thread id never leaks to Telegram. Delivery sends to the thread through the same `NotificationService.send` an in-turn reply uses (`replyChatId`), so it works for every adapter that sets a distinct `replyChatId`, which today is the Discord crew thread; Telegram topics and Slack threads gain it with #1000 and #1001. When nothing of the reply was accepted in the thread (deleted, locked, access lost) the same reply goes to the chat and the reason is logged, because a reminder fires weeks after the thread was made; a thread that took part of a reply is not repeated in the chat. The approval card is then edited where it was actually sent (`ApprovalCardUpdater` keys on that chat).

## Invariants for the sessions work

- The session id is the `memoryId`. The main session keeps `qlawkus-shared` and crews keep `qlawkus-crew-...`, so no transcript file moves on upgrade.
- A task session isolates its transcript; facts, the owner profile and the persona stay global.
- The owner creates and closes sessions. The agent may suggest one and never creates, switches or closes one.
- A persistent session is suspended with a stored summary and never archived without one. If the summary cannot be produced the session stays active.
- No entry point builds a memory id by itself; the resolver does.
