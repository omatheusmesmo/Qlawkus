# Contributing to Qlawkus

Thanks for your interest in Qlawkus. It is a multi-module Quarkus project: a set of extensions (`client`, `tools/*`, `messaging/*`) plus a deployable distribution (`app`). This guide is for human contributors; `AGENTS.md` has the deeper build/architecture detail used by automated agents, and the documentation site (`site/`, source under `site/content`) is the user-facing reference.

## Finding something to work on

- [Good first issues](https://github.com/omatheusmesmo/Qlawkus/issues?q=is%3Aissue+is%3Aopen+label%3A%22good+first+issue%22) are small and self contained, name the files to change and the test to run, and need no LLM API key.
- [Help wanted](https://github.com/omatheusmesmo/Qlawkus/issues?q=is%3Aissue+is%3Aopen+label%3A%22help+wanted%22) issues are larger pieces that are ready to be picked up.
- The [roadmap](https://github.com/omatheusmesmo/Qlawkus/issues/861) shows how the open issues are ordered by release.

Comment on an issue before you start, so two people do not work on the same one.

## Prerequisites

- JDK 25 and Maven
- Docker (for Dev Services in dev mode and in some tests, and for the container run modes)
- A model provider key (`LLM_API_KEY`) only to run against a hosted model. Dev mode uses Ollama, and tests that need a real model skip themselves without a key.

## Versions

The Java release, the Quarkus platform and the quarkus-langchain4j extension are set in the root `pom.xml` (`maven.compiler.release`, `quarkus.platform.version`, `quarkus-langchain4j.version`). The upstream `dev.langchain4j:*` versions are managed by `quarkus-langchain4j-bom`, so add those dependencies **without** a `<version>`.

## Project layout

| Module | Role |
|--------|------|
| `client/` | Core extension: agent, memory and skills, REST, tools. Not runnable alone, and free of any database. |
| `cognition-pgvector/` | Optional Postgres and pgvector storage. |
| `console*/` | The web console and its optional pages. |
| `messaging/` | Messaging core and the Discord, Telegram, Slack and WhatsApp adapters. |
| `tools/*` | Optional tool extensions (Google Workspace, MCP client, web fetch, skill hub, brag and others). |
| `app/` | The reference distribution: wiring and configuration only. The only module you run. |
| `integration-tests/*` | Per feature integration tests. |
| `docs/` and `site/` | Configuration reference generation and the documentation site. |

`AGENTS.md` lists the remaining modules and what each one is for.

## Build and run

From the repository root:

```bash
mvn install -pl client/deployment -am -DskipTests   # build the core extension
mvn -pl app -am quarkus:dev                         # http://localhost:8080/console, qlawkus / dev
```

Live reload does not apply to extension code. After changing an extension, reinstall its deployment module (`mvn install -pl <module>/deployment -am -DskipTests`) and restart dev mode.

Full build: `mvn clean install`. To run the containerized stack instead, `./run.sh <local|prod|native>` builds in a container (no host JDK or Maven needed) and starts it; see `./run.sh --help`.

## Testing

```bash
# All tests in a module
mvn test -pl client/deployment -am

# A single test class (the failIfNoSpecifiedTests flag avoids errors in sibling modules)
mvn test -pl client/deployment -am -Dtest=UserProfileTest -Dsurefire.failIfNoSpecifiedTests=false
```

- `*Test` runs in the JVM (`@QuarkusTest` or plain JUnit, with Dev Services and WireMock where needed).
- `*IT` is a `@QuarkusIntegrationTest` against the packaged artifact, skipped unless you ask for it.
- Tests that need a real model are annotated `@EnabledIf("dev.omatheusmesmo.qlawkus.testing.QlawkusTestUtils#usesLLM")` and are skipped unless `LLM_API_KEY` holds a real key, so you can run the suite without one.

Write the test first and see it fail. Test behaviour, edge cases and integration points, not trivia.

## Conventions

- **Configuration**: typed `@ConfigMapping` interfaces with a JavaDoc comment on each method. The JavaDoc becomes the description in the generated configuration reference.
- **Adding a tool**: annotate a CDI bean with `@QlawTool` and `@ApplicationScoped`; `@Tool` methods are discovered at build time. A new tool module must also be added to `app/pom.xml`.
- **Declaring a capability**: an optional extension that the `agent.yml` manifest can compose in or out names its capability in `src/main/resources/META-INF/quarkus-extension.yaml`:

  ```yaml
  metadata:
    qlawkus:
      capability: "messaging.discord"
  ```

  Without that key the module is always present and the manifest cannot toggle it. Modules that should move together share a name (the Google modules all declare `google-workspace`).
- **Code style**: constructor injection for required dependencies, DTOs at API boundaries, imports instead of fully qualified names, modern Java features (records, sealed types, pattern matching) over older forms, and self documenting code instead of inline comments.
- **Formatting**: Java sources follow the Quarkus formatter and import order, applied by the build itself (`-Dno-format` skips it). Commit what the build formatted: the pull request build fails otherwise. To keep `git blame` past the commit that reformatted everything, run `git config blame.ignoreRevsFile .git-blame-ignore-revs` once (GitHub does it by itself).

## Working on the extensions

`client/`, `tools/*`, and `messaging/*` are full Quarkus extensions (a `runtime/` + `deployment/` pair each), not plain libraries. A few rules keep that pattern healthy:

- `deployment/` may depend on `runtime/`; **`runtime/` must never depend on `deployment/`** (the build enforces this).
- Build-time work (annotation scanning, bytecode generation) lives in `deployment/` `@BuildStep` processors and reads the Jandex index instead of loading classes. Keep runtime startup thin.
- Anything reflective in native mode (DTOs, models) must be registered for reflection - `client`'s `ClientProcessor` already does this for `dev.omatheusmesmo.qlawkus.dto`; new reflective types follow the same path. Validate native builds with `mvn verify -Pnative`.
- Before adding a custom build item, check whether one already exists: [all build items](https://quarkus.io/guides/all-builditems).

If you only need to share CDI beans, typed `@ConfigMapping` config, or basic reflection and no build-time augmentation, a plain JAR with Jandex indexing may be enough - prefer that over a new full extension when it fits.

`AGENTS.md` ("Extension Development") has the deeper rule set (bootstrap phases, recorders, build items, CDI registration).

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

## Documentation

A change ships its documentation in the same commit. There is **one source of truth and one generated mirror**:

- `site/content/*.adoc` holds the hand written pages. **Edit these.**
- `site/content/includes/*.adoc` is the configuration reference, generated from the `@ConfigMapping` JavaDoc. Do not edit it.
- `docs/modules/ROOT/pages/*` is the Antora mirror of `site/content/`. Do not edit it.

After editing, regenerate and check:

```bash
mvn install -DskipTests                  # build the extensions so config metadata is available
mvn -f docs/pom.xml verify -DskipTests   # generate the includes and navigation, mirror site/ to docs/
scripts/check-docs-drift.sh              # run after committing: nothing generated may differ
cd site && mvn quarkus:dev               # preview at http://localhost:8080
```

`config-reference.adoc` is hand written, so a **new** `qlawkus.*` config root also needs its `include::` line there, or it will not appear on the site.

## Submitting changes

- One focused change per pull request, as a single commit.
- The commit subject follows Conventional Commits (`fix:`, `feat:`, `docs:`, ...).
- The **pull request title is plain**, without that prefix, because the release changelog is built from titles. CI checks it.
- Say what changes and why, and link the issue.
- Pull requests are merged by rebase.
