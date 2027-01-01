# Scheduled tasks and heartbeat

Agent-created tasks and the owner-configured heartbeat.

The Schedule console validates bundled and distribution-supplied templates in `ScheduleTemplateCatalog` and creates recurring tasks through `DynamicTaskScheduler` using previously accepted owner chats.

Behavior and configuration are documented for users in `site/content/scheduler.adoc`, which is the source of truth. This page keeps the implementation rationale and the traps worth knowing before changing the code.

## The scheduler wakes every second

The app uses `quarkus-scheduler` (`SimpleScheduler`), not Quartz.
Its one trigger thread wakes every 1000 ms (`CHECK_PERIOD`, not configurable) and evaluates every running trigger, whatever its period.
An interval costs a comparison. A cron costs `ExecutionTime.lastExecution`, which walks the calendar back to the previous run, every second, for a job that runs once a night.
Measured on the native 0.11.2 image, that thread was about 0.41 of the 0.56 CPU seconds an idle agent spent in three minutes.
The number of cron jobs therefore decides the idle cost, not how often they run: a job that is switched off but still registered with a cron (the routines) costs as much as one that runs. The fix belongs in `CronTrigger.evaluate` upstream, not in code here.

`quarkus-quartz` was considered and not used: each worker thread of Quartz's `SimpleThreadPool` waits with a 500 ms timeout, so a pool of one thread already wakes more often than this scheduler does.

Do not add a short `every` to poll for work: arm a one-time timer when the work appears, as `PgDebugJournal` does, or a delayed job at the due time, as the heartbeat does.
The journal uses the injected `ScheduledExecutorService`, which the Quarkus scheduler guide allows with care: `Scheduler.newJob` has no one-shot form, so a job would have to unschedule itself from its own run and race with the next row. The pool is shared with Quarkus, so keep such a task short and never shut the pool down.

## Pause of all autonomous work

`autonomy/` in `client` holds the one switch. What starts work by itself injects `AutonomyGate` and asks `holds(source)` right before it starts a turn, which also counts the skip. `closed()` asks without counting. `paused()` is only the pause of the owner, so use it for texts and not to decide whether work may start: the spending limit closes the gate too.
`AutonomyPause` is the only writer. No `@QlawTool` may depend on it, or the model could end a pause: `AutonomySourcesTest` pins that, and also the list of classes that use `AgentRunner`. A new class on that list either asks the gate or answers a request of the owner.
The state is a file on every backend, because the pause has to work when the database is the incident. An unreadable file counts as paused.
The nightly memory and skill jobs do not ask the gate. They call no tools and deliver nothing, and the episodic consolidator reads only yesterday, so a skipped night would lose its journal.
The heartbeat saves only its next due time when it is held. There is no new `Outcome`, because the previous release could not read it after a rollback.

## Scheduled tasks

**Scheduled tasks** (`client/runtime/.../task`) - `TaskSchedulerTool` (`@QlawTool`: `scheduleTask`, `listScheduledTasks`, `cancelScheduledTask`) lets the agent schedule owner-requested reminders.
`DynamicTaskScheduler` keeps each agent-created task as a record in a `store.ScheduledTaskStore` (`store.markdown.MarkdownScheduledTaskStore` by default, one JSON file per task under `scheduled-tasks` in the state root; `store.pg.PgScheduledTaskStore` on the `scheduled_task` table for pgvector; `store.pg.HybridScheduledTaskStore` keeps files plus a table mirror) and each task is a Quarkus scheduler job under a namespaced `qlawkus-task-` id, cancellable only by those ids.
Relative delays store their one-shot date with a `UTC ` prefix in the same schedule field. Strip that marker before giving the cron to Quarkus and use UTC for both registration and missed-run detection. A plain cron, including legacy records, uses the configured zone.
A save happens before the task is reported as scheduled, and a cancel removes the record.
A one-time task keeps its record until its run ends. `claim` counts the start in `TaskRuns` first, so a record with a counted start is never run: `ScheduledTask.running()` while it is `ACTIVE`, and `interrupted()` once `restore()` made it `MISSED`. There is no status of its own for that, because an older release cannot read a new `TaskStatus`. A run that breaks after `ShutdownEvent` keeps its record too: its own notice would be lost with the process, so the next start sends it.
The limits of a recurring task (`qlawkus.tasks.*`) live in `DynamicTaskScheduler`: `claim` counts the run and `failed` pauses the task, both under the lock of the registry. `TaskRuns` is stored with the task in every backend. In PostgreSQL a paused task keeps `ACTIVE` in `status` and sets the `paused` column, because a release that does not know a status fails to load every task.
`runNow(id)` (`POST /api/admin/scheduled-tasks/{id}/run`) runs the same `run(task, true)` path under a `runningIds` overlap set filled for every firing: it refuses unknown (404), `MISSED` or `INVALID` (409) and already running (409), skips `claim`, `AutonomyGate`, `succeeded`, `failed` and `retire`, turns a `SpendLimitReachedException` into `429`, sets `TaskAuditEvent.manual` (`detail.manual` in `DebugHistoryRecorder`) and prefixes `ActivityEntry.outcome` with `manual-` (no `activity_log` migration needed). A firing of a recurring task is skipped while a manual run is in flight, and one of a one-time task is not, because it has no other.

`DynamicTaskRestorer` (`@Startup`, after `InstanceLock`) registers the stored tasks again at boot: a one-time task that was due while the agent was down is marked `MISSED` and never run, a cron the scheduler cannot run is `INVALID`, and both stay listed until cancelled, never retried. A record with no `destination` is `INVALID` too, with `TaskDestination.NONE` in its place: every reader of `task.destination()` (audit, the destination resolver, the console row, the tool) dereferences it, and one record that threw in `restore()` used to stop the restore of every record after it.
A firing restores the origin conversation and the destination around `AgentRunner` on the interactive workload with `AgentDeliveryContext.unattended() == true`, then fires `WorkflowResultReadyEvent`.
Template-backed schedules (`ScheduledTask.isCrewTemplate()`) never invoke `AgentRunner`: `DynamicTaskScheduler` tracks the last crew id per task id, skips overlapping firings while `ScheduledCrewStarter.isActive` is true, and starts the crew directly via the `ScheduledCrewStarter` SPI (implemented in `specialists` by `SpecialistsScheduledCrewStarter`, keeping `client/` decoupled from `specialists/`). `RoutineRunner` and `AgentHeartbeatTurn` also mark `AgentDeliveryContext.unattended()` true for the duration of the turn.
`repeat` on `scheduleTask` is a parameter and not a tool of its own because the tool definitions had no room left under `FixedPromptSizeTest` and `EveryToolPromptSizeTest`. It copies the request into an ordinary `task` record when it is made, so nothing reads the conversation at firing time and no new record field or migration is needed. `task.FinishedRequests` reads the working memory window: a user message counts once a final `AiMessage` follows it, so the in-flight request that asks to repeat is never picked, a recurring `ProgramMessage` (scheduled task, routine) resets it, and a non-recurring one (approval decision) carries on the owner's request. `RecalledMemory.withoutRecall` cuts any recalled block first. When the newest finished request is not a single text (a picture), it refuses rather than taking an older one. A call that waits for approval goes through `TaskSchedulerTool.settle` first: `last` becomes the words in `task`, and a crew id stays next to them for its destination, so `task` with `repeat` is accepted only when the words match. A crew goes through `ScheduledCrewStarter.finished` (default empty, so `client` stays free of `specialists`), which gives `Crew.request` and the chat of `CrewOrigin`; the tool refuses a crew whose origin conversation is not the caller's.
Tasks carry no chat ids on the tool surface: the destination is the origin chat from a messaging conversation, else a provider name resolved through `task.OwnerChatDirectory` (the owner's most recent accepted messaging chat per provider, fed by `MessagingOrchestrator`, persisted by `store.OwnerChatStore`: a `<provider>.json` under `owner-chats` for markdown, the `owner_chat` table for pgvector, and both in hybrid.
Pgvector imports legacy files.
The file stores map `ScheduledTask` and `OwnerChat` field by field through Jackson's tree model (`ScheduledTaskJson`, `OwnerChatJson`), so those records need no native reflection registration; `PersistedStateJsonTest` pins that every component is carried and that files the reflective mapper wrote still read.
Hybrid reconciles each provider’s latest observation on startup.
Accepted Discord `/qlawkus verbose` commands record the chat too).
REST and console callers with no provider deliver to the most recent chat on any provider, and get `TaskDestination.CONVERSATION` when there is none: the run binds the delivery context of a REST turn (provider `rest`, no chat), so approvals and crews behave as they do there, and no `WorkflowResultReadyEvent` or `ScheduledTaskFailedEvent` is fired, because nothing could deliver them. An unattended conversation (heartbeat, crew) is still refused: nobody reads it.
The user-facing page is `site/content/scheduler.adoc`.

## Routines

`routine/` in `client` holds the weekly report and the Monday briefing (`qlawkus.routines.*`, user page section "Weekly report and Monday briefing" in `scheduler.adoc`).
They are two `@Scheduled` methods in `RoutineJobs`, not `DynamicTaskScheduler` tasks: a routine is configuration, not an agent-created record, so it needs no store, restore or cancel, and the fixed `routine-*` identities keep it apart from the `qlawkus-task-` jobs.
Both methods are always registered and `RoutineRunner.runScheduled` checks `enabled` on each firing, so the switch is a runtime toggle while the cron and zone (property expressions in the annotation) are fixed at startup.
The run mirrors a task firing: request context activated, `AgentDeliveryContext` bound to the owner's most recent chat, then `AgentRunner.chat` on the **batch** workload (nobody waits on it, and a routine must not open the breaker the owner's next message goes through).
The memory id is the one messaging uses (`ConversationId.SHARED` when shared context is on, else `provider:chatId`), so the owner's "yes, record those" lands in the conversation that holds the report.
The reply contract in `RoutinePrompts` is not replaceable by an owner prompt: a routine must say what it could not read, and a run that is blank or throws sends a notice (exception class only, never the message) rather than failing silently.
A failed run is not retried, since the scheduler does not retry and a retry could repeat tool calls that already ran.
`POST /api/admin/routines/{weekly|morning}/run` runs one now regardless of `enabled`.
`viewRoutines` (`RoutineTool`) reads through `RoutineRunner.view`, which builds the prompt with the same method as a run, so what the owner is told cannot drift from what runs. It names the provider of the destination and never the id of the chat.
Pinned by `RoutineRunnerTest`, `RoutineToolTest`, `RoutinePromptsTest` and `RoutinesDisabledByDefaultTest`.

## heartbeat/

**`heartbeat/`** - Optional extension (runtime and deployment, capability `heartbeat`) that runs the owner's checklist as an agent turn on a timer.
`HeartbeatService.save` arms `HeartbeatAlarm` with the next due time after every state change, and at startup; a disabled heartbeat or a state file that cannot be written cancels it.
`SchedulerHeartbeatAlarm` registers a job delayed to that time, not a cron, because a delay costs a comparison per check and follows the wall clock across a suspend.
Quarkus starts the scheduler only when the application has a `@Scheduled` method, and `heartbeat` has none, so `HeartbeatProcessor` produces a `ForceStartSchedulerBuildItem` instead of relying on the methods in `client`. With `quarkus.scheduler.enabled=false` the heartbeat never runs and logs a warning.
From the due time on the job repeats every 10 seconds until the state moves: a beat can be refused while a timed out turn still runs (`running` stays true), and it has to be offered again.
A wake-up left over from an older time finds nothing due in `tick()`.
It persists settings and a notification ledger under the agent state root.
`AgentHeartbeatTurn` runs the prompt through `AgentRunner` in the `ConversationId.HEARTBEAT` conversation, emptied before and after each run, on the `batch` workload, with the bound owner chat as delivery context so an approval prompt reaches the owner. `ChatCompletionEmitter` skips that conversation, because the extractors would otherwise mine an unattended turn every beat.
`HeartbeatApprovalRequirement` reads `qlawkus.heartbeat.unattended` on every call, while the delivery context names the heartbeat conversation. `matrix` (default) adds only `UnattendedFloor.mustWait` (delete and send), so the matrix decides the rest through `ApprovalPolicy`, and `qlawkus.approval.tools` and the other requirements still add. `read-only` is the old rule: every tool that is not a `READ` waits, using `ToolAccessRegistry` only (never a `DynamicToolAccessProvider`, so a remote server's hints cannot widen it), so an unclassified tool waits. It reaches contributed (MCP) tools too: they pass the same `ApprovalToolExecutor`, so a call the policy holds is queued and resumed by name; in `read-only` that is every MCP tool. The floor looks at the build-time class only, so an MCP tool is never caught by it. `ApprovalService.requestApproval` reuses a request that is still pending for the same binding hash in the heartbeat conversation (no second notice), and only there. The prompt sentence about approvals in `HeartbeatService.approvalSentence` must follow the mode.
`HeartbeatService.nothingToAsk` ends a beat before the turn when the checklist is still `HeartbeatConfig.DEFAULT_PROMPT` and no task has a problem: 48 full turns a day on an untouched install otherwise. A change to that default text must keep it answerable from `HeartbeatObservations`, or drop the shortcut.
The answer goes through `HeartbeatReply`: `HEARTBEAT_OK` at either end of a short reply is dropped, anything else is the alert. The alert is deduplicated by hash in the notification ledger until a clean beat clears it, and the write-ahead of that ledger entry before the send is kept, so an uncertain send is never replayed.
An optional notification SPI in `client` is implemented by `messaging`.
The Schedule console configures it through `/api/admin/heartbeat`.
See `site/content/scheduler.adoc`.
