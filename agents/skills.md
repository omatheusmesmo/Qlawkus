# Skills

Procedural memory and the remote Skill Hub.

Behavior and configuration are documented for users in `site/content/skills.adoc`, which is the source of truth. This page keeps the implementation rationale and the traps worth knowing before changing the code.

Skills are the agent's **procedural** memory (how to do a recurring task), complementing the declarative memory in [cognition-memory.md](cognition-memory.md).
Each skill is a `SKILL.md` file (YAML frontmatter `name` + `description` + Markdown body).
Same discipline as memory: the index is **injected, not searched** - `SoulEngine` adds a `## Skills` block (name + description only, via `SkillIndexRenderer`, capped by `qlawkus.skills.max-injected` and `max-index-chars`: recency decides which entries keep their description, never their order, because the block is part of the prefix a provider caches) every turn; the full body is loaded on demand with the `viewSkill` tool (progressive disclosure).

- **SPI**: `skill.SkillStore` (interface) with `Skill`/`SkillSummary` records.
  SKILL.md **parsing is delegated to the upstream `dev.langchain4j.skills` loaders** (`FileSystemSkillLoader`, agentskills.io spec, BOM-managed `dev.langchain4j:langchain4j-skills`); `SkillFrontmatter` owns only the **write** side (rendering a `Skill` back to frontmatter + body), which upstream does not provide.
  The backend is selected **at boot** from `qlawkus.cognition.backend` (`markdown` | `pgvector` | `hybrid`) by `store.pg.CognitionStoreSelector`: `MarkdownSkillStore` (`@DefaultBean`, no DB, shared file logic in `MarkdownSkillFiles`), `store.pg.PgSkillStore` (the `skill` table, `V6` migration), `store.pg.HybridSkillStore` (files source-of-truth + pg mirror).
  Reads from all `qlawkus.skills.roots` (first wins); writes only to the first, owned root (default `~/.qlawkus/skills`).
- **Tools** (in `AgentService` and `QlawkusAgent`): `ViewSkillTool` (load body, or read one script; a parameter and not a tool of its own, because every definition is paid for in every request), `ManageSkillTool` (`createOrUpdateSkill` / `deleteSkill`).
- **Auto-distill**: `SkillExtractorObserver` decides without a model which turns of a `ChatCompletedEvent` are worth a call (switch, program message, steps, `ExtractionBudget`, turn gate), and `SkillDistiller` asks the model and keeps the answer. The first call sees only names and descriptions, so an improvement always takes a second one that shows the steps: written blind, an update loses the ones the turn did not repeat. `isProtected` runs before that call, because `SkillStore.save` hides a bundled skill, clears the origin of an installed one and ignores a pin. It lets through only what the agent wrote (`SkillCreator.isTheAgent`), so a skill with no known creator is left alone. An improved skill keeps the mark of what was learned from outside, or a clean turn would lift it. `ExtractionBudget` counts the skills created today with the creator `LEARNED`, so a restart does not reset it. `holdsNoProcedure` decides without the model which turns are worth it: what counts is what the steps were (`ToolAccessRegistry`), not how many, because "build, then deploy" is a procedure and "read, then edit" is not.
- **Proposals**: only `SkillStore.learn` makes one, and only of a new name; `save` is always active. `SkillState.isInjected()` decides what the index holds, so ask it instead of comparing with `ARCHIVED`. A proposal is persisted as `ARCHIVED` plus a `proposed` flag (sidecar and table), never as a value of its own: an earlier release fails on a state it does not know, and for the sidecar that loses the usage of every skill. The hybrid store keeps the state in both places, or losing the database would make a proposal active. `CognitionReconciler` carries proposals as proposals.
- **Creator**: `SkillCreator.over` lets only an install replace the creator, so an edit by the agent of a skill you wrote does not make it the agent's.
- **Content guard**: `SkillContentGuard` checks what the agent writes, in `ManageSkillTool` and in `SkillDistiller.save`, and never what the owner edits or installs, so call it from a new path of the agent and not from `SkillStore.save`. It takes placeholders out before it asks `SecretRedactor`, which would read `Bearer <token>` as a secret. Ids, dates and emails are looked for in the text as written, because `<#123...>` is an id and not a placeholder. The reason never repeats the value: it is logged at INFO.
- **Curation**: `SkillCurationJob` removes redundant skills (scheduled + `POST /api/admin/skills/curate`).
- **Lifecycle**: a view writes nothing. `SkillUses` is the only caller of `recordUse`: from `SkillScriptTool` when a script ran, and from `ChatCompletionEmitter` when a finished turn loaded a skill and called something else in a later step (it reads the window the emitter has loaded anyway, so do not give it a second read). It also sees heartbeat, crew and recurring turns, which nothing is learned from, because a skill only a daily task follows would otherwise be archived. `SkillLifecycleJob` ages unused skills `ACTIVE -> STALE -> ARCHIVED` (config `qlawkus.skills.lifecycle.*`, scheduled + `POST /api/admin/skills/lifecycle`).
  Archived skills leave the injected index but stay loadable; pinned skills (`POST /api/admin/skills/{name}/pin`) never transition.
  Telemetry: pg columns (migration `V7`) for pgvector/hybrid, a `.qlawkus-usage.json` sidecar for markdown.
  `SkillUsageJson` maps the sidecar field by field through Jackson's tree model, so it needs no native reflection registration (a reflective read fails every time in the native image); `SkillUsageJsonTest` pins that every record component is covered and that files the reflective mapper wrote still read.
- **Admin REST**: `GET/DELETE /api/admin/skills`, `GET /api/admin/skills/{name}`, `POST /api/admin/skills/{curate,lifecycle}`, `POST /api/admin/skills/{name}/{pin,accept}`.
- **Bundled skills (build-time)**: extensions/apps ship read-only skills as classpath resources under `META-INF/qlawkus-skills/<name>/SKILL.md`.
  `ClientProcessor.bundledSkills` (a `@BuildStep` + `SkillsRecorder`) scans and parses them (via the same `FileSystemSkillLoader`) at **augmentation** and bakes them into the synthetic `BundledSkills` bean - no runtime classpath scanning.
  It reads `ApplicationArchive.getRootDirectories()`: `getResolvedPaths()` is the path of the jar file itself, so nothing inside a jar would be found.
  Stores merge bundled (read-only) with owned skills; owned wins on a name clash.
  The bundling **machinery** lives in `client`; curated default skill **content** is a distribution concern and should ship from `app`, not `client`.
- **Remote registry (Skill Hub)**: everything above is **local** (read/write SKILL.md files, offline).
  The **outward-facing** registry client lives in the optional `qlawkus-tools-skill-hub` extension (package `tools.skillhub`), kept out of `client` so a locked-down distribution can omit the network capability at the module level (not just a config flag).
  SPI `SkillHub { search(query, limit); install(source); discover(source); preview(source, skill, script); installCandidate(candidate); publish(skill) }`, default impl `HttpSkillHub` (`@DefaultBean`; plain `java.net.http` + Jackson, **no external CLI** - jskills/skills.sh both need extra tooling installed, so the behavior is replicated natively instead).
  Tools `searchSkillHub`/`installSkill`/`listSkillsInSource`/`previewSkill`/`installSkillsFromSource`/`installSkillFromText`/`updateSkill`/`listSkillSources`/`publishSkill` are `@QlawTool` (discovered cross-module by `ClientProcessor`'s `@QlawTool` scan).
  Config root `qlawkus.skill-hub.*`.
  - **Search**: hits `<base-url>/api/search` plus, for each `well-known-hosts` entry, the `/.well-known/agent-skills/index.json` index (agentskills.io standard, fallback to legacy `/.well-known/skills/`). Best-effort across sources, deduped by source, capped by `max-results`.
  - **Install**: resolves an `owner/repo` slug to the raw GitHub SKILL.md (tries `main`/`master`), an `owner/repo/skill` reference (skills.sh hits carry the skill folder name as `skillId`; tries `skills/<skill>/SKILL.md`, `<skill>/SKILL.md`, then one GitHub tree lookup per branch for a nested `<skill>/SKILL.md`, and the root SKILL.md last, only when it declares the named skill) or takes a direct URL (well-known hits are direct URLs), validates the name against path traversal, saves via `SkillStore` into the owned root - so it enters the injected index next turn.
Search drops hits with no installable source (a bare host).
A failed install throws, so the tool returns an error result and `MeteredToolExecutor` counts `outcome=error`; `HttpSkillHub` logs the source and the paths tried at WARN.
The SKILL.md and, when `qlawkus.skill-hub.scripts.enabled`, the files of the skill's `scripts/` folder are fetched (see **Scripts** below); every other asset is never pulled.
  - **Sources**: `SkillSourceParser` normalizes whatever was pasted into a `SkillSource` (a name, a slug, a GitHub blob/tree/raw/repo link, a GitLab or Bitbucket file or folder link, a skills.sh page, a gist, a `.zip`/`.tar.gz` archive, or any https SKILL.md).
`discover` lists the skills a folder, repository, archive or gist holds; `installCandidate` saves one; `install` is the single-skill path and refuses a source that holds several.
`preview` shares `contentOf` and `read` with the install, so both pass the same caps and address checks; keep it that way.
`ArchiveSkillReader` reads zip (central directory, symlinks refused) and tar.gz entirely in memory and returns the SKILL.md text plus, when `Limits.maxScriptBytes` is above zero, the files under each skill's `scripts/` folder (a tar can list a script before its SKILL.md, so scripts are collected first and assigned to skills by folder prefix afterwards); caps come from `qlawkus.skill-hub.archive.*`, `max-skill-bytes`, `scripts.max-bytes` and `max-installs-per-call`.
Pasted text goes through `SkillMarkdown.parsePasted`.
Every network path passes `OutboundPolicy` (https only, no credentials, every resolved address public, checked again on each of up to three redirect hops); a `@DefaultBean` with a protected lenient constructor that test profiles swap in with a `@Alternative` (WireMock is plain http on loopback).
The response is read under a size cap through one `@Retry`-annotated `exchange` call.
  - **Provenance**: `SkillStore.recordOrigin`/`originOf` (defaults are no-ops) store `SkillOrigin(source, candidate, installedEpochMs)` in the `.qlawkus-usage.json` sidecar for markdown and hybrid (`MarkdownSkillFiles`).
`pgvector` stores none yet: it needs a `skill` column (a migration, not written).
`save` clears the origin, so an agent-authored rewrite drops the recorded source.
  - **REST**: `SkillInstallResource` (`@Authenticated`, `/api/admin/skills/install[/list|/selection|/text|/upload/list|/upload/selection|/update/{name}]`) is the admin install path; the request is the approval (no HITL round-trip), with the same caps.
Uploads are multipart and read in memory; the hub's `discoverUpload` applies `archive.max-bytes` and `max-skill-bytes`.
Failures carry a `kind` (`refused`, `limit`, `unreachable`, `disabled`); a cap refusal is `SkillLimitException`.
`SkillUpdates` is the one update path, shared by the `updateSkill` tool and the REST endpoint; an uploaded skill (`upload:` source) is refused.
The console never calls these in-process: its install panel is part of the `console` module (see [console.md](console.md)), which depends on the hub as an optional dependency, never the reverse.
  - **Publish**: `publishSkill` renders an owned skill to `<publish.dir>/<name>/SKILL.md` (reusing `SkillFrontmatter.render`, now `public`).
It **never runs git** - in a container, mount `publish.dir` to a host git working copy and the owner pushes from the host (keeps credentials out of the container and honors the manual-push rule).
Opt-in via `publish.enabled` (default false).
  - **Approval**: install (every path, including a plain name and pasted text), update and publish honor `qlawkus.skill-hub.approval-mode` (`yolo` acts immediately; `hitl` holds the call as a durable owner approval, see Owner approvals; the `confirm` argument is ignored).
The approval notice names the tool and arguments before anything is written.

Config knobs: `qlawkus.cognition.backend`, `qlawkus.skills.*`, `qlawkus.skill-hub.*`.
Facts, episodic journals, skills, working memory, the persona (`Soul`) and the owner profile (`UserProfile`) are all pluggable on this same switch, and the entire Postgres backend now lives in the optional `cognition-pgvector` extension - so a build without it is database-free (validated by `integration-tests/markdown-only`).
The remote-registry side of skills is the optional `qlawkus-tools-skill-hub` extension (above).

Backend migration (in `cognition-pgvector`, so only in pgvector/hybrid builds): `store.pg.reconcile.CognitionReconciler` does a bidirectional, idempotent **union** of files <-> pgvector across all six stores (collections keyed by content hash/date/name/conversation id; singletons filled only when one side is empty, never clobbered).
It runs once at hybrid boot via `HybridReconcileStartup` (gate `qlawkus.cognition.reconcile-at-start`, default `true`) and on `POST /api/admin/cognition/reconcile`.
`CognitionMigrator` (`POST /api/admin/cognition/migrate?direction=files-to-pg|pg-to-files`) is the explicit one-directional copy that **does** overwrite the destination singletons.
This is a Qlawkus capability, not an upstream langchain4j one - it's only possible because every store keeps a parallel markdown representation as the bridge.
Covered by `CognitionReconcileTest`.

## Scripts

A skill folder may hold `scripts/`; `SkillStore.scriptsOf` / `saveScripts` are the SPI (`MarkdownSkillFiles` and the hybrid store implement it, `PgSkillStore` keeps no files and installs text only).
`SkillScriptTool` (`tool/shell`) runs a script by building one quoted command line and handing it to `ShellTool.runCommand`, so the filter, child environment, redaction, caps and process limit are inherited, not copied.
It resolves the script through `toRealPath` and compares the real path with the real `scripts/` path, so a symlink in an owner-placed folder cannot point a run outside it.

**The approval line is the `.qlawkus-installed` marker, not `SkillOrigin`.** `MarkdownSkillFiles.save` clears the origin (so an agent rewrite drops the source), which would let the agent turn hub scripts into "own" scripts by editing the SKILL.md; the marker lives inside `scripts/` and survives it.
Two tools exist because `ApprovalPolicy` decides per tool name: `runInstalledSkillScript` is gated by `SkillScriptApprovalRequirement` (config `qlawkus.skill-scripts.installed-require-approval`, independent of the hub's `approval-mode`), and each tool refuses the other kind of skill.
Gating `runCommand` in `qlawkus.approval.tools` gates both, because they run through it.
The hub fetches every script before saving the skill, so a script that cannot be fetched leaves no half-installed skill, and `HttpSkillHub.saveWithScripts` deletes a skill that was not there before when its scripts cannot be written (an existing one keeps the replaced version, which cannot be undone); `saveScripts` replaces the folder (never merges) and writes the marker first, so a write that fails halfway still leaves a folder that needs approval, never one that looks owner-placed.
Tree-based installs (repository folder) take `scriptsInTree` from the same recursive tree call a listing makes; the single `install` of a folder does that call best effort and installs the text alone, with a WARN, when the tree is unavailable.
Pinned by `MarkdownSkillFilesScriptsTest`, `SkillScriptToolTest`, `SkillScriptApprovalRequirementTest`, `ArchiveSkillReaderTest` and `HttpSkillHubTest`.
