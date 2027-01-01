# Inbound webhook triggers

`triggers/` is the optional extension that lets an outside system start an agent turn through `POST /api/triggers/{name}`.

Behavior and configuration are documented for users in `site/content/triggers.adoc`, which is the source of truth. This page keeps the implementation rationale and the traps worth knowing before changing the code.

## The order of the checks

`TriggerIngress.accept` decides everything before a turn starts, in this order:

1. **The credential**, on the raw bytes, before anything else is read from the request. A name that is not configured has no secret, so `TriggerAuth` compares against a fixed one and answers the same 401. The bearer and the HMAC check are both made for every request, and the resource reads the same number of bytes for every name, so neither the time nor the bytes taken tell a caller which names exist.
2. **`AutonomyGate.holds(TRIGGER)`**, before any budget is spent, so a paused agent (or a spent background budget, which closes the gate too) refuses without using the rate limit.
3. **The size**: the resource read up to one byte more than the largest `max-body-bytes` of all triggers (at least the default), so a larger body is known without buffering the rest. With HMAC, a body longer than that is cut, so its signature fails and the answer is 401 instead of 413.
4. **The rate**: a sliding window of one minute per trigger, in memory. It counts every authenticated request, including one refused for being in flight, so the work done after the credential check is bounded.
5. **One run in flight** per trigger: an `AtomicBoolean` per name, released when the turn ends, when there is no destination, or when the executor refuses the run.
6. **The destination**: the owner's most recent chat on the configured provider, or on any provider.

SmallRye `@RateLimit` is not keyed by a path parameter, so the window is a few lines here. The rate and in-flight counts are per instance and lost on restart, and a name only gets an entry after its credential passed, so unknown names cannot grow the maps.

A wrong credential is deliberately not rate limited: counting it would let anyone who guesses a name lock a trigger out. The secret is the only credential, so it has to be long and random, and `TriggerAuth` compares in constant time (`MessageDigest.isEqual` over SHA-256 digests of the token, or over the HMAC of the body).

## What a trigger turn shares with the other unattended turns

- **Its own conversation.** `ConversationId.trigger(name)` is `qlawkus-trigger-<name>`, emptied before and after the run by `AgentTriggerTurn`, and `ConversationId.isUnattended` covers it, so the session lifecycle never touches it and the extractors never mine it.
- **The transcript archive.** `TranscriptArchiveObserver` skips trigger conversations as it skips crew workers. The heartbeat's turns are archived there, so "treated like the heartbeat" alone would embed every webhook body into the fact store for nothing: the search filters unattended conversations out on the way back.
- **The approvals.** `TriggerApprovalRequirement` adds `UnattendedFloor.mustWait` (delete and send) while the delivery context names a trigger conversation; the matrix, `qlawkus.approval.tools` and the exposure and address guards apply unchanged. The body's block makes the turn one that read outside content, so a call that takes data out or outlives the turn waits for the owner.
- **The pause and the spending limit.** Usage counts as `SCHEDULED` because the turn sets `AgentDeliveryContext` unattended.
- **The run itself.** `AgentTriggerTurn` copies `AgentHeartbeatTurn` (request context, batch workload, clear around the run) and `RoutineRunner` (reply or a short notice, never the message of an exception), and holds `ConversationTurnGate` for the whole run so an approval resumed on the same conversation never runs beside it.

## Traps

- `prompt` is a required key with no default. Never give it an empty one (`AGENTS.md`, Configuration Defaults): a trigger without a prompt must fail the boot.
- The secret belongs in the keystore under `qlawkus.triggers."<name>".secret`. `SecretPropertyCatalog` keeps it out of the config editor and the "What to store" table of `site/content/secrets.adoc` is its prose twin.
- The resource has no `@Authenticated` and sits outside the prefixes of `CrossSitePolicy`: the secret is the credential, and a browser cannot attach it to a cross-site form post.
- `TriggerAccepted` is written by Jackson, so `TriggersProcessor.acceptedForReflection` must keep registering it, and `TriggerReflectionTest` pins that.
- For `kind=github`, `TriggerIngress.authorized` always checks `X-Hub-Signature-256` regardless of `auth`. GitHub filtering, repository allowlist matching (`Locale.ROOT` ASCII case folding), and duplicate detection run after auth, pause, and size, so ignored events do not spend `per-minute` or hold `inFlight`.
- `GithubDeliveryLog` stores the last 256 `X-GitHub-Delivery` ids in `triggers/<name>.deliveries.json` (Jackson tree model via `AtomicFiles.write`) before `executor.execute` runs, and fails closed if writing fails so a redelivery never runs twice. A missing or blank `X-GitHub-Delivery` header is ignored (202).
- `GithubEvent.render` passes only selected fields (repository, event, check name, conclusion, url, truncated comment) into `UntrustedFrame.render`, never the raw webhook body.
- `UntrustedFrame.render` needs at least 600 characters; a `max-body-bytes` below that gets the floor, so the block is longer than the limit for such a trigger.
- The extension declares no `@QlawTool`, so it adds nothing to `integration-tests/tool-access` or the prompt size budget.
- A new capability is wired in four places: `app/pom.xml` (runtime and the test-scoped deployment artifact), `app/src/main/resources/qlawkus/agent.yml`, `app/src/main/docker/agent-image.yml` (`ImageManifestTest`) and `docs/pom.xml` (the generated config table).
