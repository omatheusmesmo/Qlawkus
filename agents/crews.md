# Crews

Background workers in the `specialists` extension (`Crew*` classes).

Behavior and configuration are documented for users in `site/content/architecture.adoc` ("Background crews"), which is the source of truth. This page keeps the invariants and the traps worth knowing before changing the code.

## Invariants

- A worker never has more permission than the owner turn, depth is one, and everything is bounded. Inside a worker the permission matrix decides (deny hidden, ask waits, allow runs), a delete or a send always waits, and the orchestrator can only narrow a worker further with an `access` ceiling and a `tools` list (`CrewGrant`, `CrewAccess`).
- `CrewService` holds every state change under its monitor and writes the board before the change can be observed. Notices are fired outside the monitor.
- Worker deadlines run on a `ScheduledExecutorService` the service owns. Each `Job` keeps its `ScheduledFuture`, cancelled when the worker settles, is abandoned or the service stops, and `stop()` shuts the timer down, so a long `worker-timeout` never leaves queued deadlines behind.
- Concurrency counts live threads, not unfinished workers. A timed out or cancelled worker keeps its slot until its thread returns, and `Job.settled` makes its late result a no-op.
- `stop()` (shutdown) records nothing, so the next start sees the unfinished workers and cancels them.
- The grant is enforced by hiding, not by refusing: `CrewToolAvailability` (a `ToolAvailability`) asks `CrewService.grantOf(conversation)` for the running worker and offers a tool only if `CrewGrant.allows(accessClass, name)`, with the class taken from `PermissionPolicy.resolve`, so MCP tools count as `EXECUTE`. A worker whose grant cannot be found is read-only. `SEND` and `DELETE` are in no ceiling, so they are hidden; the floor below still covers anything that reaches a worker.
- Approvals decided for a worker go through the `CrewOutcomeSink` SPI in `client` (`ApprovalResumeListener` calls it for crew conversations, also when the crew has no chat). `CrewService.decided` writes the outcome and a redacted summary, cut at 500 characters, on the worker's entry, in memory if the crew is running and in the file otherwise.
- The effective concurrency is the configured one held to `qlawkus.model.workload.crew.max-concurrent` when that is lower, so workers queue instead of hitting a synchronous bulkhead that fails fast. Workers use their own `crew` workload (declared in the specialists `microprofile-config.properties`) rather than `batch`: the batch bulkhead is 1 in `app/` and is also held by the post-turn extraction jobs, so a worker sharing it was rejected and failed (seen in CI). Never put crew work on a workload whose bulkhead other jobs hold.
- Every crew records its principal (`Principals.OWNER`), and a board file without grant or principal reads as `read` and `owner`.
- The board is read and written through the Jackson tree model. Add a field in both `CrewStore.toJson` and `read`.

## Traps

- A crew worker conversation is recognised by `ConversationId.isCrew`. Anything new that learns from messages, journals them or acts per conversation has to exclude it. Today: `ChatCompletionEmitter.tracks`, `TranscriptArchiveObserver`, `findByDateRange` in both working-memory stores, `ApprovalResumeListener` and `OAuthRetryListener` (neither revives a finished worker).
- The approval gate only covers `@QlawTool` tools. The cognition tools (`RememberFactTool`, `UpdateUserProfileTool`, `UpdateSelfStateTool`, `ManageSkillTool`) refuse through `CrewWorkerRefusal`, and A new write tool outside `@QlawTool` needs the same refusal.
- "A delete or a send waits in an unattended conversation" lives in `client`'s `UnattendedFloor` (`approval` package), so the heartbeat can reuse it. A caller combines its own "is this conversation unattended" test with `mustWait(tool)` in an `ApprovalRequirement`, as `CrewApprovalRequirement` does. The class comes from `ToolAccessRegistry` and then the `DynamicToolAccessProvider` beans (remote MCP tools), the same two sources the matrix reads, and anything unknown is `EXECUTE`, which the floor leaves to the matrix and the ceiling hides from `read` and `write` workers.
- `CrewApprovalRequirement` leaves out `cancelCrew`, which is a delete that refuses on its own: otherwise the owner would be asked to approve a call that can only refuse. `startCrew`, `cancelCrew`, `createSpecialist` and `runSpecialists` refuse in the tool whatever the matrix says; a matrix `ask` on one of them still queues a card first and the approved call refuses.
- Contributed (MCP) tools have no approval gate. `QlawToolProvider` wraps them in `WaitingContributedExecutor` inside a worker and in the heartbeat (`ConversationId.isUnattended`), which refuses a call `ApprovalPolicy.requires` would queue. Their access class is `EXECUTE`, so only the matrix, the approval list and requirements make them wait, never the delete floor.
- `ToolAvailability` is how a switched-off feature hides its `@QlawTool` tools. The beans are registered at build time either way.
- Workers run on the service's own virtual threads, not the Quarkus virtual-thread executor, so nothing from the caller's request context travels into a worker.
- The `startCrew` and `runSpecialists` tool descriptions carry the when, when-not and cross-reference rules, and `ToolDescriptionTest` pins their key phrases. Every sentence is sent with each turn that offers the tool, so keep them short.
- A scheduled task would store the worker conversation id, so it would run later under the same restrictions. `scheduleTask` therefore refuses inside a worker; `cancelScheduledTask` is a delete, so it waits for the owner.
- Not covered by this design: the heartbeat conversation (which shares the matrix, the floor and the MCP refusal, see `agents/scheduler.md`) has no equivalent of the cognition refusals, the transcript archive exclusion or the MCP exclusion. `proposePermissionChange` is `READ`, so a worker can still raise a confirmation card, which changes nothing until the owner accepts it.
