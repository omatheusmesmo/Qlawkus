<div align="center">

<img src="site/public/images/brand/qlawkus-avatar-256.png" alt="" width="112" height="112">

# Qlawkus

**An open-source personal AI agent and Quarkus extension platform.**

[Website and docs](https://qlawkus.omatheusmesmo.dev/) · [Quick start](https://qlawkus.omatheusmesmo.dev/quickstart/) · [Roadmap](https://github.com/omatheusmesmo/Qlawkus/issues/861) · [Contributing](CONTRIBUTING.md)

[![Status: work in progress](https://img.shields.io/badge/status-work%20in%20progress-f5821f?style=flat-square)](https://github.com/omatheusmesmo/Qlawkus/issues)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-43a35f?style=flat-square)](LICENSE)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="site/public/images/console/crews-dark.png">
  <img src="site/public/images/console/crews-light.png" alt="The Qlawkus console listing background crews with their state, duration and workers" width="800">
</picture>

</div>

Qlawkus is built with [Quarkus](https://quarkus.io/) and [Quarkus LangChain4j](https://docs.quarkiverse.io/quarkus-langchain4j/dev/). It gives a self-hosted personal agent long-term memory, reusable skills, and tools it can use across conversations. Run it as a ready-made app or build your own agent from its extensions.

## What it can do

- **Remember**: [recalls facts about you and past conversations](https://qlawkus.omatheusmesmo.dev/memory/) automatically, in markdown files by default or in PostgreSQL/pgvector.
- **Learn procedures**: writes and reuses [`SKILL.md` skills](https://qlawkus.omatheusmesmo.dev/skills/), and installs them from a skill hub.
- **Delegate**: hands work to specialists and [background crews](https://qlawkus.omatheusmesmo.dev/architecture/#_background_crews) that report back when they finish.
- **Work on a schedule**: [reminders, scheduled tasks, a heartbeat checklist](https://qlawkus.omatheusmesmo.dev/scheduler/), a weekly report and a Monday briefing.
- **Use tools**: [Google Workspace](https://qlawkus.omatheusmesmo.dev/google-workspace/) (Gmail, Calendar, Drive, Sheets, Storage), GitHub, a shell, [web search](https://qlawkus.omatheusmesmo.dev/web-search/), [page reading](https://qlawkus.omatheusmesmo.dev/web-fetch/), a brag document and any [MCP server](https://qlawkus.omatheusmesmo.dev/mcp/).
- **Handle files**: reads the [documents and images](https://qlawkus.omatheusmesmo.dev/messaging/#_documents_and_images) you send and produces downloadable artifacts.
- **Stay under your control**: [permissions and approvals](https://qlawkus.omatheusmesmo.dev/approvals/) for tool calls, and an [encrypted secret store](https://qlawkus.omatheusmesmo.dev/secrets/).
- **Be observed**: [metrics, traces and logs](https://qlawkus.omatheusmesmo.dev/operations/), with optional Langfuse.
- **Pick your models**: a hosted provider or a local Ollama stack, with automatic fallback.

Most integrations stay off until you configure them.

## Where you can talk to it

| Channel | Published image and reference app |
| --- | --- |
| [Web console](https://qlawkus.omatheusmesmo.dev/console/), with [live voice](https://qlawkus.omatheusmesmo.dev/voice/) | Included |
| REST API (`POST /api/chat`) | Included |
| [Discord](https://qlawkus.omatheusmesmo.dev/messaging/), with voice messages | Included |
| [Telegram](https://qlawkus.omatheusmesmo.dev/messaging/), with voice messages | Included |
| [Slack](https://qlawkus.omatheusmesmo.dev/messaging/) | Adapter available: add it to [your own build](https://qlawkus.omatheusmesmo.dev/composition/) |
| [WhatsApp](https://qlawkus.omatheusmesmo.dev/messaging/) | Adapter available: add it to [your own build](https://qlawkus.omatheusmesmo.dev/composition/) |

## Get started

The fastest way to try Qlawkus is the published native Docker image. Docker is the only prerequisite; no repository clone, database, or API key is needed to start.

```bash
docker run -d --name qlawkus -p 8742:8080 \
  -v qlawkus-data:/home/default \
  ghcr.io/omatheusmesmo/qlawkus:latest-native
```

Give the agent a moment to boot, then print the one-time setup token (run it again if nothing shows up):

```bash
docker logs qlawkus 2>&1 | sed -n 's/.*setup token \([A-Za-z0-9_-]*\).*/\1/p'
```

Open [http://localhost:8742/console](http://localhost:8742/console), use that token to choose an admin password, then follow the setup wizard to connect a model provider. Restart the container when prompted and start chatting. The named volume keeps your data and credentials across restarts.

For the local Ollama stack, clone the repository and run `./run.sh local`. The first start downloads the models. For all setup options, image tags, and troubleshooting, see the [Quick Start guide](https://qlawkus.omatheusmesmo.dev/quickstart/).

### Develop from source

Install JDK 25, Maven, and Docker, then run these commands from the repository root:

```bash
mvn install -pl client/deployment -am -DskipTests
mvn -pl app -am quarkus:dev
```

Dev Services starts the local PostgreSQL and Ollama dependencies. Open [http://localhost:8080/console](http://localhost:8080/console) and sign in as `qlawkus` / `dev` (dev mode only). Extension changes require rebuilding the extension and restarting dev mode; see [dev mode in the Quick Start guide](https://qlawkus.omatheusmesmo.dev/quickstart/#_clone_and_run).

## Explore the docs

- [Architecture and adding tools](https://qlawkus.omatheusmesmo.dev/architecture/)
- [Memory and storage](https://qlawkus.omatheusmesmo.dev/memory/), [skills](https://qlawkus.omatheusmesmo.dev/skills/), and [permissions](https://qlawkus.omatheusmesmo.dev/approvals/)
- [Console](https://qlawkus.omatheusmesmo.dev/console/), [messaging](https://qlawkus.omatheusmesmo.dev/messaging/), [voice](https://qlawkus.omatheusmesmo.dev/voice/), [Google Workspace](https://qlawkus.omatheusmesmo.dev/google-workspace/), and [secrets and GitHub identity](https://qlawkus.omatheusmesmo.dev/secrets/)
- [Configuration reference](https://qlawkus.omatheusmesmo.dev/config-reference/) and [operations](https://qlawkus.omatheusmesmo.dev/operations/)
- [Benchmark](https://qlawkus.omatheusmesmo.dev/benchmark/): size, start, memory, tokens and everyday tasks next to OpenClaw and Hermes Agent
- [Versioning and compatibility](https://qlawkus.omatheusmesmo.dev/versioning/): what an upgrade can change

## Contributing

Contributions are welcome. Start with a [good first issue](https://github.com/omatheusmesmo/Qlawkus/issues?q=is%3Aissue+is%3Aopen+label%3A%22good+first+issue%22): each one names the files to change and the test to run, and needs no LLM API key. The [roadmap](https://github.com/omatheusmesmo/Qlawkus/issues/861) shows what comes next, and [CONTRIBUTING.md](CONTRIBUTING.md) covers setup and conventions.

To report a security vulnerability, follow [SECURITY.md](SECURITY.md) and do not open a public issue.

## License

Apache License 2.0. See [LICENSE](LICENSE).
