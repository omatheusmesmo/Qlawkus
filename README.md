# Qlawkus

> Autonomous Personal Engineering Agent built with Quarkus LangChain4j

[![Status: Work in Progress](https://img.shields.io/badge/Status-Work%20in%20Progress-yellow?style=for-the-badge)](https://github.com/omatheusmesmo/Qlawkus/issues)

A single-user, production-ready autonomous agent with dynamic cognition, triple memory, procedural memory (skills), Google Workspace integration, multi-provider messaging (Discord, Telegram) with voice in/out, and a composable platform: a manifest decides which capabilities are built in, and a server-rendered control-plane UI drives onboarding, memory/skill management, live configuration, and job scheduling.

---

## Quick Start

### Try it with Docker (no clone, no `.env`)

```bash
docker run -d --name qlawkus -p 8742:8080 -v qlawkus-data:/home/default \
  ghcr.io/omatheusmesmo/qlawkus:latest-native
docker logs qlawkus 2>&1 | sed -n 's/.*setup token \([A-Za-z0-9_-]*\).*/\1/p'
```

Open `http://localhost:8742/console`, paste the setup token, choose a password, then follow the setup banner to pick your LLM provider and paste its key. Restart once (`docker restart qlawkus`) and chat. Memory lives in files on the volume; the wizard's Storage step can move it to Postgres later without a new image. The [quick start guide](site/content/quickstart.adoc) has the details.

The rest of this section is for working on Qlawkus itself.

### Prerequisites

- **Java 25** (LTS)
- **Maven 3.9+**
- **Docker** (for containerized runs)
- **Ollama** (optional — Dev Services auto-provisions it)

### 1. Clone & Configure

```bash
git clone https://github.com/omatheusmesmo/Qlawkus.git && cd Qlawkus
cp .env.example .env
```

Edit `.env` and set `LLM_API_KEY` if you plan to run in production mode. The Compose files ship `LLM_KIND=nvidia`; override `LLM_KIND` to use another provider.

### 2. Dev Mode (recommended for development)

Uses Dev Services — auto-provisions Ollama (+ PostgreSQL, if `cognition-pgvector` is on the classpath) via Testcontainers. No `.env` needed.

```bash
mvn install -pl client/runtime,client/deployment -am -DskipTests
cd app && mvn quarkus:dev
```

The agent starts at `http://localhost:8080`. Chat endpoint: `POST /api/chat`. Control-plane UI: `http://localhost:8080/console`.

> **Note:** `client/` is a Quarkus extension — live reload only applies to `app/`. Changes to `client/` require re-running `mvn install -pl client/runtime,client/deployment -am` + a dev-mode restart. The same applies to any other extension module (`console/`, `cognition-pgvector/`, `tools/*`, `messaging/*`).

> The containerized modes below build the whole reactor **inside** Docker (a multi-stage build on the Red Hat UBI OpenJDK image), so they need only Docker — no host JDK or Maven. `run.sh` wraps Docker Compose; run `./run.sh --help` for all modes and actions. The first in-container build downloads the full dependency tree (a few minutes); later builds reuse a cached Maven repo.

### 3. Local Docker (Ollama + PostgreSQL)

Runs entirely locally with Ollama — no cloud API keys required.

```bash
./run.sh local
```

First run pulls Ollama models (~7 GB), subsequent starts are instant.

### 4. Production Docker (bring your own LLM + PostgreSQL)

Set `LLM_API_KEY` and a real admin credential in `.env` (see [Authentication](#authentication) below). Without one the app boots in setup mode and the console asks for the password once, with a token printed in the log.

```bash
echo "LLM_KIND=nvidia"        >> .env   # or openai, deepseek, mistral, groq, xai, openrouter
echo "LLM_API_KEY=nvapi-xxxx" >> .env
echo "GRAFANA_ADMIN_PASSWORD=$(openssl rand -base64 18)" >> .env
./run.sh prod
```

The stack includes observability: Grafana on http://localhost:3000 (user `admin`, the password above) opens on the Qlawkus dashboard, with traces in Tempo and logs in Loki linked to them. See [Operations](site/content/operations.adoc), "The bundled stack".

For the native image (faster startup, lower memory; the native compile is heavy):

```bash
./run.sh native
```

`./run.sh <mode> up` checks the host before it builds anything, so a long build never ends on a port clash:

- Host ports `8742`, `5432` and `3000` must be free. If the other mode of this stack holds `8742` (JVM and native share it), the script prints the `docker stop` command, or `./run.sh native up --replace` stops only that container. A container of another compose project or a non-Docker process is never touched, only reported.
- It refuses to start when the old PostgreSQL 17 volume has data and the PostgreSQL 19 one does not exist yet (see [Upgrading from PostgreSQL 17](#upgrading-from-postgresql-17)).
- After the start it waits for `/q/health/ready` (`QLAWKUS_READY_TIMEOUT`, default 300 s), prints each service with its state and URL, and exits non-zero with the last log lines if the agent never gets ready. A container left with a stale DNS resolver by a failed start is detected too: `./run.sh <mode> up --recreate` recreates only the app container. `./run.sh <mode> status` prints the same table at any time.

`scripts/test-run-sh.sh` exercises these checks against a fake `docker`, without starting anything.

The code-review tools need `git` and `gh`, which the base image leaves out. `QLAWKUS_IMAGE_VARIANT=devtools ./run.sh prod` (or `local`) builds the JVM image with both (175 MB more on disk than the base, 44 MB more content); see the quickstart, "Devtools image".

---

## Configuration

### Profiles

| Profile | LLM | Database | When |
|:--------|:----|:---------|:-----|
| **dev** | Ollama (Dev Services) | PostgreSQL (Dev Services) | `quarkus dev` |
| **prod** | NVIDIA NIM (Nemotron Ultra primary, Nemotron Lightning secondary) + Ollama (last resort) | External PostgreSQL | Docker / VM deployment |

A build without the `cognition-pgvector` capability is **database-free**: memory, skills, and episodic journals fall back to plain markdown files under `~/.qlawkus/`. `app/` ships with `cognition-pgvector` composed in; see [Composable Platform](#composable-platform) to build a markdown-only distribution instead.

### Authentication

Admin endpoints (`/api/admin/*`) and the console (`/console/*`) are `@Authenticated` (Basic auth, Argon2id-hashed credential). There is no insecure default in the bundled distribution: with no credential configured it boots in setup mode, where nothing authenticates and the console takes the password once, with a one-time token printed in the agent log (`docker logs <container>`). To set it by hand instead:

```bash
# Generate a PHC hash and put it in .env (or the encrypted keystore, see below)
printf '%s' 'your-password' | argon2 "$(openssl rand -hex 8)" -id -e -t 2 -m 16 -p 1
```

| Variable | Purpose |
|:---------|:--------|
| `QLAWKUS_ADMIN_PASSWORD_HASH` | Argon2id PHC hash for the `qlawkus` admin user (override the username with `QLAWKUS_ADMIN_USERNAME`) |

`%dev` keeps a known password (`dev`) for local development only. In production, store the hash via the env var above or the encrypted secrets keystore (`PUT /api/admin/secrets`, alias `qlawkus.admin.password-hash`), see [`site/content/secrets.adoc`](site/content/secrets.adoc).

### Environment Variables

All runtime config is via `.env` (gitignored) or shell exports. See [`.env.example`](.env.example) for the full list.

| Variable | Default | Purpose |
|:---------|:--------|:--------|
| `LLM_KIND` | `openai` (app default); the Compose files ship `nvidia` | Provider profile (`openai`, `nvidia`, `deepseek`, `mistral`, `groq`, `xai`, `openrouter`) — sets base URL + default chat/embedding models |
| `LLM_API_KEY` | — | API key for the chosen provider. Required for prod. NVIDIA keys: [build.nvidia.com](https://build.nvidia.com/) |
| `LLM_CHAT_MODEL` | provider default | Override the primary chat model (NVIDIA default `nvidia/nemotron-3-ultra-550b-a55b`) |
| `LLM_SECONDARY_CHAT_MODEL` | provider default | Override the secondary chat model (NVIDIA default `nvidia/nemotron-3.5-lightning-30b-a3b`, on the primary endpoint and key). Setting it enables the secondary tier for any kind |
| `LLM_SECONDARY_BASE_URL` / `LLM_SECONDARY_API_KEY` | primary endpoint / primary key | Point the secondary at another endpoint or key |
| `LLM_EMBEDDING_MODEL` | provider default | Override the embedding model (NVIDIA default `nvidia/nemotron-3.5-embed-1b`, 2048 dimensions) |
| `LLM_TIMEOUT` | `180s` | Primary model request timeout |
| `GRAFANA_ADMIN_PASSWORD` | none | Grafana admin password for the bundled `lgtm` service. Required: Grafana will not start without it |
| `EMBEDDING_DIMENSION` | provider default (NVIDIA `2048`, others `1024`) | Must match embedding model output; a change re-embeds stored vectors at the next boot |
| `OLLAMA_FALLBACK_MODEL` | `qwen3.5:4b` | Ollama fallback chat model |
| `OLLAMA_FALLBACK_NUM_CTX` | `16384` | Context window the Ollama fallback model is loaded with; every call to it is fitted to this size |
| `OLLAMA_FALLBACK_EMBEDDING_MODEL` | `mxbai-embed-large` | Ollama fallback embedding model |
| `QLAWKUS_ADMIN_PASSWORD_HASH` | — (optional: first-run setup in the console when unset) | Argon2id hash for the admin user — see [Authentication](#authentication) |
| `POSTGRES_DB` | `qlawkus` | Database name (Docker Compose) |
| `POSTGRES_USER` | `qlawkus` | Database user (Docker Compose) |
| `POSTGRES_PASSWORD` | `qlawkus` | Database password (Docker Compose) |

> Messaging (`DISCORD_*`, `TELEGRAM_*`), voice (`GROQ_API_KEY`, `WHISPER_*`, `TTS_*`), Google OAuth (`GOOGLE_*`), the credential vault (`QLAWKUS_VAULT_*`), and agent memory (`AGENT_*`) are documented in [`.env.example`](.env.example). The full property surface — every `qlawkus.*` config root plus a curated `quarkus.*` allowlist — is generated from source into [`site/content/config-reference.adoc`](site/content/config-reference.adoc) and editable live from `/console/config`.

### Model Fallback & Circuit Breaker

The production setup uses three chat tiers, tried in order when the one before fails:

1. **Primary**: `nvidia/nemotron-3-ultra-550b-a55b` on NVIDIA NIM.
2. **Secondary**: `nvidia/nemotron-3.5-lightning-30b-a3b` on the same NIM endpoint and key. It has its own circuit breaker, so an outage that opens the primary's breaker sends calls straight to the next tier once the secondary's breaker opens too.
3. **Fallback**: a local Ollama sidecar. It stays last on purpose: a same-provider model does not survive a provider outage, a revoked key or a NIM-wide incident, so the local model is the only tier that does.

Kinds without a same-provider model skip tier 2, so their chain is primary then Ollama. The local Compose stack runs with no external key this way.

- **Retry with backoff**: on transient errors (rate limits, timeouts), the primary retries up to 3 times with configurable delays (default: 30s, 60s, 120s); the secondary retries once
- **Circuit breaker**: after all retries fail, the circuit opens and calls go directly to the next tier for a configurable period (default: 300s), then a half-open probe tests the primary again
- **Applies to**: ChatModel, StreamingChatModel, and EmbeddingModel (the embedding fallback is Ollama only)
- **Named models**: `@ModelName("primary")`, `@ModelName("secondary")` and `@ModelName("fallback")` (Ollama), following the quarkus-langchain4j named model pattern

| Config | Default | Purpose |
|:------|:--------|:--------|
| `qlawkus.model.fallback-enabled` | `true` | Enable fallback system |
| `qlawkus.model.secondary-enabled` | `false` (set by the provider kind) | Enable the same-provider secondary tier |
| `qlawkus.model.retry-delays` | `30,60,120` | Retry delays in seconds |
| `qlawkus.model.circuit-breaker-timeout` | `300` | Seconds before half-open probe |

---

## Design Principles

- **Isolation by Design**: Single-tenant architecture — credentials and sandbox run in 100% isolated environment
- **Dynamic Cognition (SOUL)**: Mutable "Soul" (Core Identity + Current State + Mood) — the agent adapts its behavior in real-time
- **Triple Memory**: Working (session), Episodic (daily background journal), and Semantic (facts and preferences, RAG-injected every turn)
- **Skills (Procedural Memory)**: Reusable `SKILL.md` how-to procedures the agent authors, auto-distills, and curates itself; injected as an index each turn, loaded on demand. Pluggable storage (markdown / pgvector / hybrid), plus an optional remote registry client (search/install/publish) via the `qlawkus-tools-skill-hub` extension. See the [Skills guide](site/content/skills.adoc)
- **Autonomous Engineering**: Deep integration with `git` and `gh cli` for cloning, local testing, and autonomous code reviews
- **Composable Platform**: An `agent.yml` manifest decides which capabilities are built into the pom (`qlawkus-maven-plugin`, `mvn qlawkus:generate`) and which `RUN_TIME` properties are toggled; a database-free encrypted secrets keystore (PKCS12) backs credentials; an optional Qute + HTMX control-plane UI (`qlawkus-console`) drives onboarding, memory/skill management, a full configuration editor, and job scheduling. See [Composable Platform](#composable-platform) below
- **Lightweight**: Native compilation via GraalVM for ultra-fast startup, designed to run cheaply on small instances
- **Extensible**: Add tools by implementing `@QlawTool` beans — discovered automatically via CDI
- **Google Workspace**: 6 optional extensions (Auth, Calendar, Gmail, Drive, Sheets, Storage) with 17 AI tools, Web/Loopback OAuth2, and encrypted credential vault
- **Multi-Provider Messaging**: Provider-agnostic interface (Discord Gateway, Telegram polling/webhook; Slack & WhatsApp adapters) with per-provider formatting, chunking, auth allowlists, and a shared conversation memory across interfaces
- **Voice In/Out**: Agnostic speech-to-text (Whisper) and text-to-speech (local Piper, Groq Orpheus, ElevenLabs) with a per-language provider/fallback router

---

## Composable Platform

A single `agent.yml` manifest (`policy + exceptions`: a default posture — `enabled`/`disabled` — plus a list of capabilities that get the opposite effect) is the source of truth for two things:

- **`build-time`** — which optional extensions get compiled in. `qlawkus-maven-plugin` (`mvn qlawkus:generate`) reads the manifest, resolves each capability against every reactor module's self-announced `metadata.qlawkus.capability`, and reconciles the pom's `<dependencies>` before the build — no hand-edited pom, no dead code shipped for a capability you never listed.
- **`runtime`** — `RUN_TIME` property toggles, applied on the next restart via a `ConfigSource` layered above the baked-in defaults.

Because a native binary is frozen at build time and the runtime image ships no toolchain, the running app can never rebuild or restart itself. It only **stages** intent (`POST /api/admin/composition/manifest`, `PUT/POST/DELETE /api/admin/config-overrides`, `PUT/DELETE /api/admin/runtime-toggles`) behind Basic+Argon2id auth; an external builder with the toolchain does the actual rebuild, and an orchestrator (Compose / k8s / systemd) does the restart. Reference implementations for that loop live in [`examples/redeploy/`](examples/redeploy/).

Secrets (API keys, the admin password hash) live in a database-free, PKCS12 keystore (`~/.qlawkus/secrets.p12` by default), onboarded via `PUT /api/admin/secrets` or `keytool -importpass`, and outrank every other config source except `-D` system properties.

The optional `qlawkus-console` extension (server-rendered Qute + HTMX, no Node) puts all of this behind a UI at `/console`: a first-run onboarding wizard, management pages for memory/skills/cognition, a configuration editor covering every documented property, and a schedule page for the agent's background jobs. See [`site/content/composition.adoc`](site/content/composition.adoc) for the full design.

---

## System Architecture

```
┌────────────────────────────────────────────────────────┐
│ Interface Layer (Single-User)                          │
│ POST /api/chat (SSE) · Discord/Telegram · /console UI   │
│ Basic + Argon2id Auth                                   │
└────────────────────────┬───────────────────────────────┘
                         │
┌────────────────────────▼───────────────────────────────┐
│ Brain (ReAct Orchestrator) + SOUL Engine                │
│ Builds dynamic System Prompt: Soul + Owner + Skills idx │
└────────────┬────────────────────────────┬──────────────┘
             │                            │
┌────────────▼──────────────┐  ┌──────────▼───────────────┐
│ Cognition & Memory        │  │ ToolRegistry (CDI)       │
│ Working: session log      │  │ Life: Google Workspace   │
│ Episodic: daily journal   │  │ Career: Brag Docs        │
│ Semantic: facts (RAG)     │  │ Engineering: Git / CLI   │
│ Skills: procedural memory │  │ Skills: viewSkill, etc.  │
│ markdown (default) /      │  └──────────┬───────────────┘
│ pgvector / hybrid backend │             │
└───────────────────────────┘             │
┌────────────────────────────────┼─────────────────────────┐
│                                 │                         │
┌────────▼────────┐  ┌───────────▼───────────┐  ┌──────────▼──────────┐
│ Integrations     │  │ Execution              │  │ Composable Platform │
│ OAuth2           │  │ Sandbox                │  │ agent.yml manifest  │
│ GitHub SDK       │  │ Interactive Shell       │  │ Secrets keystore    │
│ Google Workspace │  │ ProcessManager          │  │ /console control    │
└──────────────────┘  └─────────────────────────┘  │ plane (Qute+HTMX)   │
                                                     └──────────────────────┘
                                          │
┌────────────────────────▼────────────────────────────────┐
│ LLM Engine (Ollama in Dev / NVIDIA NIM in Prod)          │
│ Retry + circuit breaker → secondary → Ollama fallback    │
└─────────────────────────────────────────────────────────┘
```

---

## Project Structure

```
qlawkus/                              # Parent POM (semantic versioning)
├── composition-model/                # Quarkus-free: agent.yml schema, parser, policy+exceptions logic
├── composition-maven-plugin/         # qlawkus-maven-plugin: manifest -> pom, before the build
├── client/                           # Quarkus extension (core agent, cognition, REST, tools)
│   ├── deployment/                   # Build-time processor (BuildSteps, tool registration)
│   │   └── src/test/                 # Extension build-time tests (mocked LLM via WireMock)
│   └── runtime/                      # Runtime module
│       └── src/main/java/dev/omatheusmesmo/qlawkus/
│           ├── agent/                # AgentService, StartupThoughtObserver, AgentLogInterceptor
│           ├── cognition/            # Soul, SoulEngine, background jobs (review/curation/consolidation)
│           ├── compose/              # Composition + config-overrides admin services
│           ├── config/                # @ConfigMapping roots, runtime-toggle writer
│           ├── secrets/              # PKCS12 keystore reader/writer, SecretPropertyCatalog
│           ├── security/             # Argon2id admin identity provider
│           ├── skill/                # Skill SPI, markdown store, lifecycle
│           ├── rest/                 # ApiResource (SSE chat) + admin REST resources
│           ├── store/                # Store SPIs (Fact/WorkingMemory/Episodic/Soul/UserProfile/Skill)
│           │   └── markdown/         # Default file-based backends (no database)
│           └── tool/                 # @QlawTool qualifier, QlawToolProvider, sandboxed shell
├── cognition-pgvector/               # Optional extension: Postgres/pgvector backend + Flyway migrations
│                                     # (store/pg/*, reconcile/migrate). Absent = database-free build.
├── console/                          # Optional extension: server-rendered control-plane UI (/console)
│                                     # Qute + HTMX, no Node. Onboarding, memory/skills/cognition,
│                                     # config editor, schedule page.
├── tools/                            # Optional tool extensions
│   ├── qlawkus-tools-google-auth/    # Web/Loopback OAuth2 + CredentialVault (Argon2id + AES-256-GCM)
│   ├── qlawkus-tools-google-calendar/# listEvents, createEvent, checkAvailability, suggestFocusTime
│   ├── qlawkus-tools-google-gmail/   # listEmails, sendEmail, searchEmails
│   ├── qlawkus-tools-google-drive/   # listFiles, uploadFile, downloadFile, shareFile
│   ├── qlawkus-tools-google-sheets/  # readSheet, writeSheet, updateCell
│   ├── qlawkus-tools-google-storage/ # listBuckets, uploadObject, downloadObject
│   ├── qlawkus-tools-brag/           # Career brag documents
│   ├── qlawkus-tools-skill-hub/      # Remote skill-registry client (search/install/publish)
│   ├── qlawkus-tools-mcp-client/     # Runtime-managed MCP servers (HTTP/stdio) as namespaced tools
│   └── qlawkus-tools-self-observe/   # Read-only queries over the agent's own telemetry
├── messaging/                        # Provider-agnostic messaging (core + tts/transcription)
│   ├── discord/                      # Discord Gateway adapter (Discord4J) + slash commands
│   ├── telegram/                     # Telegram adapter (long-polling / webhook) + voice
│   ├── slack/                        # Slack adapter (Event Subscriptions)
│   └── whatsapp/                     # WhatsApp adapter (Cloud API webhook)
├── app/                               # Deployable application (packaging = quarkus, reference distribution)
│   └── src/main/
│       ├── docker/                   # Dockerfiles: COPY-target (.jvm/.native) + in-container
│       │                             # build (.jvm-build/.native-build) + entrypoint.sh
│       └── resources/                # application.properties (profile overrides)
├── examples/redeploy/                # Reference build-and-redeploy loop (compose/k8s/systemd)
├── testing-internal/                 # Shared test utilities
├── integration-tests/                # Per-feature Quarkus apps (smoke, cognition, markdown-only,
│                                     # google, terminal, brag, code-review, messaging, console)
├── site/                             # Roq docs site source (site/content/*.adoc)
├── docs/                             # Generated Antora mirror of site/ — never edit directly
├── run.sh                            # Build + run the stack: ./run.sh <local|prod|native> (also: migrate-postgres)
├── docker-compose.yml                # Prod: bring-your-own LLM + PostgreSQL + TTS
├── docker-compose.local.yml          # Local: Ollama + PostgreSQL
└── .env.example                      # Environment template
```

### Adding Custom Tools

Create a CDI bean annotated with `@QlawTool` — it's auto-discovered by the agent:

```java
@QlawTool
@ApplicationScoped
public class MyTool {
    @Tool("Does something useful")
    public String doSomething(String input) {
        return "result: " + input;
    }
}
```

---

## Stack

| Component | Extension / Technology | Primary Use |
|:----------|:----------------------|:------------|
| **LLM Core** | `quarkus-langchain4j-ollama` (Dev) / `openai` (Prod) | ReAct Engine |
| **Embeddings** | `quarkus-langchain4j-pgvector` (optional, in `cognition-pgvector`) / in-process `InMemoryEmbeddingStore` (default) | Semantic memory (RAG) |
| **REST** | `quarkus-rest-jackson` | JSON + SSE chat endpoint |
| **Control-plane UI** | `quarkus-qute` + HTMX (in the optional `console` extension) | `/console`: onboarding, management, config editor, scheduling |
| **Scheduling** | `quarkus-scheduler` | Nightly memory/skill jobs, all listed live at `/console/schedule` |
| **Data** | `hibernate-orm-panache`, `jdbc-postgresql` (in `cognition-pgvector`; omit it for a database-free, markdown-only build) | Persona, profile, history, episodic, embeddings |
| **Migrations** | `quarkus-flyway` (in `cognition-pgvector`) | Schema evolution |
| **Security** | `elytron-security-properties-file` + Argon2id password hashing, `hibernate-validator` | Basic Auth (fail-closed, no insecure default), input validation |
| **Secrets** | Plain JDK `KeyStore` API (PKCS12) | Database-free encrypted credential store, keytool-compatible |
| **Composition** | `qlawkus-maven-plugin` (Maven Model API) | `agent.yml` manifest → pom `<dependencies>`, before the build |
| **Resilience** | `smallrye-fault-tolerance` | LLM call retry / timeout |
| **Messaging** | `qlawkus-messaging` (+ discord/telegram/slack/whatsapp) | Multi-provider chat, voice, formatting, chunking |
| **Voice** | `whisper` (STT) + OpenAI-compatible / ElevenLabs (TTS) | Speech in/out, agnostic router |
| **Google Auth** | `qlawkus-tools-google-auth` | Web/Loopback OAuth2 + CredentialVault |
| **Google Calendar** | `qlawkus-tools-google-calendar` | listEvents, createEvent, checkAvailability, suggestFocusTime |
| **Google Gmail** | `qlawkus-tools-google-gmail` | listEmails, sendEmail, searchEmails |
| **Google Drive** | `qlawkus-tools-google-drive` | listFiles, uploadFile, downloadFile, shareFile |
| **Google Sheets** | `qlawkus-tools-google-sheets` | readSheet, writeSheet, updateCell |
| **Google Storage** | `qlawkus-tools-google-storage` | listBuckets, uploadObject, downloadObject |
| **Skill Hub** | `qlawkus-tools-skill-hub` | Remote skill-registry client (search/install/publish) |
| **MCP Client** | `qlawkus-tools-mcp-client` | Runtime-managed external MCP servers (HTTP/stdio, optional OAuth) exposed as `mcp_<id>_<tool>` (capability `mcp-client`, see the MCP guide) |
| **Self Observe** | `qlawkus-tools-self-observe` | Read-only queryMetrics, findTraces, getTrace, queryLogs over the agent's own Prometheus / Tempo / Loki (capability `self-observe`) |

---

## Docker Compose

### Production (`docker-compose.yml`)

- **Qlawkus** — JVM container (or native with `--profile native`)
- **PostgreSQL 19 + pgvector** — persistent storage
- **Ollama** (+ `ollama-init`) — local LLM fallback
- **tts** (+ `tts-init`) — openedai-speech (Piper) for local text-to-speech, opt-in via `TTS_ENABLED`
- **lgtm** — `grafana/otel-lgtm` (OTel Collector, Prometheus, Tempo, Loki, Grafana on `3000`); scrapes metrics from the agent's private port `9000`

Requires `LLM_API_KEY` (provider chosen with `LLM_KIND`, shipped as `nvidia`) and a real admin credential (see [Authentication](#authentication)). Exposes host port `8742` → container `8080` (the Google OAuth redirect URI must match this host port).

### Local (`docker-compose.local.yml`)

- **Qlawkus** — JVM container
- **PostgreSQL 19 + pgvector** — persistent storage
- **Ollama** — local LLM inference
- **ollama-init** — one-shot container that pulls models on first start
- **lgtm** — same observability stack as prod

No API keys needed. Exposes host port `8742` → container `8080` (app).

### Volume Management

Ollama models are large (~7 GB). To avoid re-downloading:

```bash
# Stop and remove containers — keeps all volumes (models + data)
./run.sh local down

# Reset database only — keeps Ollama models
./run.sh local down && docker volume rm qlawkus_postgres

# Reset everything — WARNING: models must be re-pulled (~25 min)
docker compose -f docker-compose.local.yml down -v
```

### Upgrading from PostgreSQL 17

The stacks run PostgreSQL 19 (`pgvector/pgvector:0.8.7-pg19`). A major version cannot read another's data files, and the 18+ images keep the cluster in `/var/lib/postgresql/<major>/docker`, so the data volume is now `qlawkus_postgres`, mounted at `/var/lib/postgresql`; the PostgreSQL 17 volume was `qlawkus_pgdata`. Starting the new stack over an old install would create an empty database and the agent would lose its memory, so `run.sh up` refuses and points here.

```bash
./run.sh prod down              # the old volume must not be in use (any mode)
./run.sh migrate-postgres       # dump every database, restore into qlawkus_postgres, compare row counts
./run.sh prod up
```

The old volume is only read and is never removed: it is the rollback. If anything goes wrong, check out the previous compose files and start on `qlawkus_pgdata` again. The script keeps a custom-format dump of each database in `~/.local/state/qlawkus/pg-migration-<timestamp>` (`DUMP_DIR` to change it). Once you are satisfied, `docker volume rm qlawkus_pgdata` reclaims the space. For a deliberately empty database, run `docker volume create qlawkus_postgres` first.

> **Dev mode** (`quarkus dev`) does NOT use Docker Compose — Dev Services auto-provisions containers as needed.

---

## API

| Endpoint | Method | Auth | Description |
|:---------|:-------|:-----|:------------|
| `/api/chat`, `/api/chat/sync` | POST | Basic | Send message, receive an SSE stream (or a single sync reply) |
| `/api/admin/memory` | GET / DELETE | Basic | Memory summary / purge (working, semantic, journals) |
| `/api/admin/memory/{review,curate,consolidate}` | POST | Basic | Trigger a background memory job now |
| `/api/admin/skills` | GET / DELETE | Basic | Skill index / purge; `/{name}/pin`, `/curate`, `/lifecycle` |
| `/api/admin/secrets` | PUT / GET / DELETE | Basic | Onboard, list, or remove a keystore secret |
| `/api/admin/composition` | POST / GET / DELETE | Basic | Stage, inspect, or discard the `agent.yml` manifest |
| `/api/admin/config-overrides` | PUT / POST / GET / DELETE | Basic | Stage a `BUILD_TIME` property value, pending rebuild |
| `/api/admin/runtime-toggles` | PUT / GET / DELETE | Basic | Set a `RUN_TIME` property value, applied on next restart |
| `/api/admin/cognition/{reconcile,migrate}` | POST | Basic | Backend reconciliation between markdown and pgvector (hybrid) |
| `/console` | GET | Basic | The control-plane UI: onboarding, memory/skills/cognition, config editor, schedule |

The full admin surface — including per-property config editing and the `agent.yml` schema — is documented in [`site/content/composition.adoc`](site/content/composition.adoc) and generated in full into [`site/content/config-reference.adoc`](site/content/config-reference.adoc).

**Example:**

```bash
curl -X POST http://localhost:8080/api/chat \
  -u qlawkus:dev \
  -H "Content-Type: application/json" \
  -d '{"message": "Hello, who are you?"}'
```

---

## Documentation

The docs site lives in [`site/content/`](site/content/) (Roq/AsciiDoc) — `index`, `quickstart`, `architecture`, `composition`, `config-reference`, `memory`, `skills`, `secrets`, `messaging`, `voice`, `google-workspace`, `storage`. `docs/` is a generated Antora mirror; edit only `site/content/`.

## Reference Links

- [Quarkus LangChain4j Documentation](https://docs.quarkiverse.io/quarkus-langchain4j/dev/index.html)
- [Guide: Function Calling](https://docs.quarkiverse.io/quarkus-langchain4j/dev/quickstart-function-calling.html)
- [Guide: Simple RAG](https://docs.quarkiverse.io/quarkus-langchain4j/dev/quickstart-rag.html)
- [Guide: Guardrails](https://docs.quarkiverse.io/quarkus-langchain4j/dev/guardrails.html)
- [Guide: Fault Tolerance](https://docs.quarkiverse.io/quarkus-langchain4j/dev/guide-fault-tolerance.html)
- [Guide: Ollama Models](https://docs.quarkiverse.io/quarkus-langchain4j/dev/guide-ollama.html)
- [Dev Services — Automatic Testcontainers](https://quarkus.io/guides/dev-services)
- [SmallRye Fault Tolerance](https://quarkus.io/guides/smallrye-fault-tolerance)
- [Writing Your Own Extension](https://quarkus.io/guides/writing-extensions)

---

## Roadmap

> See [Issues](https://github.com/omatheusmesmo/Qlawkus/issues) for detailed task tracking

| Milestone | Description | Status |
|:----------|:------------|:-------|
| **M1** | Foundation, SOUL & Single-User Security | Done |
| **M2** | Cognition (Memory Engine) | Done |
| **M2.5** | Modular Architecture & Docker Distribution | Done |
| **M3** | Google Productivity Integration (Calendar, Mail, Drive, Sheets, Storage) | Done |
| **M4** | Terminal Capabilities (ShellTool, InteractiveShellTool, FileTool) | Done |
| **M5** | Career Engine (Brag Document) | Done |
| **M6** | Sandbox & Code Review | Done |
| **M7** | Messaging Interface (Multi-Provider: Discord, Telegram, Slack, WhatsApp) + Voice | Done |
| **M8** | Composable Agent Platform (manifest→pom, no-DB secrets, build-and-redeploy loop, control-plane UI, Dev UI) | In Progress — manifest/composition, secrets, build-and-redeploy loop, and the control-plane UI (onboarding, management, config editor, scheduling) are shipped; Dev UI cards and E2E QA remain |
| **M9** | Observability & Native Build | Pending |
| **M10** | Autonomy & Job Orchestration | Pending |

---

## License

Apache License 2.0 - See [LICENSE](LICENSE) for details.

---

> Built with Quarkus LangChain4j
