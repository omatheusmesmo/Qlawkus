# Messaging and attachments

The messaging adapters and chat attachments.

Behavior and configuration are documented for users in `site/content/messaging.adoc`, which is the source of truth. This page keeps the implementation rationale and the traps worth knowing before changing the code.

## messaging/

**`messaging/`** - Messaging extension (core + Discord/Telegram/Slack/WhatsApp adapters).
Same `deployment/` + `runtime/` pattern.
The voice clients are REST Client interfaces too: `transcription.WhisperApiClient` (multipart `ClientMultipartForm`, `verbose_json` plus the ISO `language` field only on the voice-session path), `tts.OpenAiSpeechApi` and `tts.ElevenLabsSpeechApi`, configured under `quarkus.rest-client.{whisper-api,tts-openai-api,tts-elevenlabs-api}.*` (15 s connect, 120 s read) with the base URL passed per call from `qlawkus.messaging.transcription.base-url` / `qlawkus.messaging.tts.providers.<lang>.base-url`.
They retry transient failures like every other client; a TTS provider's `fallback` is therefore tried only after those retries.
Turns run through the blocking agent call (`AgentRunner`, falling back to `AgentService.chatSync`), never through `AgentStream`: tools on the streaming path run on another thread without the caller's request and delivery context (#398).
Tool progress is fed by the AI service's CDI events: `messaging/runtime`'s `progress.ToolProgressRouter` observes `AiServiceResponseReceivedEvent` (a tool request is a start) and `ToolExecutedEvent` (a tool end) for the `AgentService` and `QlawkusAgent` selectors, routes them by memory id to the turn registered for that id, and ignores everything else.
The `progress` package drives one throttled status message per turn for the adapters that expose `MessagingProvider.progressSink()` (Discord, Telegram); `/verbose` cycles a chat's mode in memory.
Discord uses Discord4J with the matched `discord-json` and `discord-json-api` versions managed in the root POM.
`DiscordProcessor` registers generated Jackson payloads for native reflection.
The PR build checks the generated metadata in the messaging integration app before native compilation.
`DiscordProviderAdapter` retries failed Gateway logins with capped backoff, and the optional `discord-gateway` readiness check reports a disconnected bot as degraded while staying UP.
Discord's edge resets idle connections, so the adapter hands Discord4J a `ReactorResources` whose pool evicts idle connections in the background (`HTTP_MAX_IDLE_TIME`, `HTTP_EVICT_INTERVAL`); the stock client keeps them forever and a once-a-day task found only dead ones.
`SEND_RETRY` (3 retries, backoff, `IOException` only) covers `send`, `sendApprovalPrompt`, `sendFile` and `sendVoice`; each send builds one enforced nonce and the file spec is rebuilt per attempt because its body stream is consumed by a failed one. Telegram already retries through `@Retry(maxRetries = 3)` on `TelegramBotClient`.
The messaging allowlist (`qlawkus.messaging.auth.allowed-users.<provider>`) is fail-closed like the admin auth: a missing or empty list rejects every sender, and `*` is the explicit allow-all; `MessagingAllowlistStartupWarnings` logs a WARN per active channel that has no list or accepts `*`.

## System messages are cards

System messages are cards, never hand-built strings. An approval request, a crew completion, a heartbeat alert and a scheduled task failure each build a `MessageCard` in the `client` `card` package. Code-owned text is `OwnedText`; text from the model or a tool (a preview, a worker's question, a crew title) is `UntrustedText`, which every renderer escapes. Delivery goes through `NotificationService.sendCardTracked`, `OwnerNoticeDelivery.send` or a `MessageCardReadyEvent`, and the platform draws the card natively or as `CardTextRenderer` text. Do not join a notice into a `String` for `send`: the escaping, the marks and the command line live in the renderer.

`sendCard` returns the platform's message id, which `updateCard` needs later. Approval buttons take their payloads from `ApprovalCards` and `ApprovalCallbacks` parses them back, so change both together.

Discord builds every card payload in `DiscordCardMessages`: a Components V2 container (the message flag `1 << 15`, so the message carries no `content` or `embeds`). When Discord answers 400 to that shape, `DiscordProviderAdapter.isRefusal` sends the same text and colour as an embed, then as plain text. Any other failure goes straight to text. Every system payload sets `allowed_mentions` to an empty `parse` list. That is the only guard against `@everyone` in model or tool text, so a new Discord system payload must set it too; `DiscordCardMessagesTest` pins it. `DiscordApprovalButtons.componentRow` builds the buttons from the card's actions. `updateCard` edits the message in place (components, then embed) and sends the card again when that fails, for example when the message is gone; nothing calls it yet, so an approval outcome does not edit its card.

Discord slash commands: `DiscordSlashCommandRegistrar.commands()` is the catalog (`/qlawkus`, `/approve`, `/deny`, `/crew status`), each registered with its own create call, guild or global. `DiscordSlashCommands` turns `/approve id:` and `/deny id:` into the same plain `/approve <id>` and `/deny <id>` message a button press makes, and `/crew status` into an ordinary owner turn, so the allowlist and the compare-and-set in `ApprovalService` stay the only decision gate; do not add a second decision path. A malformed id is never sent to the allowlist or the orchestrator. Autocomplete answers an empty list for a user outside the allowlist without reading the queue, lists only `PENDING`, unexpired requests of `discord` in the asking channel (at most 25), and builds each label as one line of plain text (whitespace, control and format characters collapsed, at most 100 characters), never markup. The slash handlers answer through the spec overloads (`reply(spec)`, `deferReply(spec)`, `editReply(spec)`), all ephemeral. `/note` waits for talking to a running crew (#700).

`DiscordPresence` publishes only the three `Status` labels, at most once per `MIN_INTERVAL`. It counts Discord turns and the pending approvals from `ApprovalPromptEvent` and `ApprovalOutcomeEvent`, so crew state is not reflected yet. Its publish is best effort and never blocks boot.

## attachments/

**`attachments/`** - Optional Quarkus extension (`deployment/` + `runtime/`, capability `attachments`).
The core `AttachmentChat` SPI accepts request-scoped `ChatAttachment` handles.
The console uploads through multipart `/api/chat` and consumes the existing SSE format.
Discord and Telegram resolve their own provider media only after the messaging allowlist accepts the turn.
Telegram document and photo webhook updates also require its Bot API shared-secret header before dispatch.
The attachment extension bounds file size, PDF extraction and image type checks before sending labelled text and LangChain4j `ImageContent` to the model.
Attachment analysis calls the model outside the persistent conversation and tool loop.
Operators select a tier for LangChain4j `ImageContent` via `qlawkus.attachments.image-model` and a tier for `PdfFileContent` via `qlawkus.attachments.pdf-model`.
The PDF tier defaults to local text extraction.
The local parser uses the Quarkiverse PDFBox extension for resources and native AWT support, with per-file limits on the extraction itself.
See `site/content/messaging.adoc`.
The brand kit (`qlawkus.brand.*`, `config/BrandConfig`) resolves once into `brand.BrandTokens`, produced by `BrandProducer` as a `@Singleton`; `BrandBootLog`'s `StartupEvent` observer injects it, so an invalid colour stops the boot rather than the first message.
`brand.BrandMarks` is the only class that writes the status mark characters: `BrandMarkLiteralTest` fails on a raw character or a `\uXXXX` escape of one in any `messaging/` or `console/` main source.
The bundled avatar is `META-INF/qlawkus/qlawkus-avatar.png`, registered for native images in `ClientProcessor` the same way as the default soul. `scripts/brand-avatars.sh` renders it, and its 256 and 128 px siblings, from the favicon and refreshes that classpath copy; the 512 px file is the only one the agent bundles.
Behaviour and the card format are in `site/content/brand.adoc`.

## Handled before the model

`PreModelHandler` (client, `agent` package) is the seam for a message that must never reach the model: an extension publishes a bean with `claims(text)` and `handle(text)`, and `PreModelHandlers` asks every one first. `MessagingOrchestrator.processAuthorized` asks right after the "Message accepted" log and before the attachments branch (so a caption is covered), and `ApiResource` asks in `chatSync`, `chat` and the multipart `chatWithAttachments`. A claimed message is answered with `handle`'s reply and skips the agent, `AgentRunner`, working memory, the journals and the delivery context. The `/api/chat` stream answers with one text event and a `done` event. `handle` runs on the worker pool and a `RuntimeException` becomes a fixed reply that names no text. Invariants: the unauthorized-sender check runs before the handlers, a handler never logs the text it was given, and typed messages of the voice session in `console-voice` are not intercepted. The only handler today is the Google paste-back one, see `agents/secrets.md`.
