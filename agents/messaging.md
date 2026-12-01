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

`sendCard` returns the platform's message id, which `updateCard` needs later. `NotificationService.sendCardTracked` carries it as `DeliveryReport.messageRef`. The approval card is the first caller: `ApprovalPromptDeliveryListener` hands the id to `ApprovalCardUpdater`, which edits the card on each `ApprovalChangedEvent` (`ApprovalCards.settled`, no buttons). Its map is in memory and bounded (`MAX_CARDS`), and the events are async, so a final state removes the entry and a late `EXECUTING` finds nothing and edits nothing; keep that order rule if a state is added. An edit only happens when the platform returned an id, so WhatsApp (no id) never gets a second message from it. Approval buttons take their payloads from `ApprovalCards` and `ApprovalCallbacks` parses them back, so change both together.

Discord builds every card payload in `DiscordCardMessages`: a Components V2 container (the message flag `1 << 15`, so the message carries no `content` or `embeds`). When Discord answers 400 to that shape, `DiscordProviderAdapter.isRefusal` sends the same text and colour as an embed, then as plain text. Any other failure goes straight to text. Every system payload sets `allowed_mentions` to an empty `parse` list. That is the only guard against `@everyone` in model or tool text, so a new Discord system payload must set it too; `DiscordCardMessagesTest` pins it. `DiscordApprovalButtons.componentRow` builds the buttons from the card's actions. `updateCard` edits the message in place (components, then embed) and sends the card again when that fails, for example when the message is gone; `ApprovalCardUpdater` uses it on each `ApprovalChangedEvent`, and that edit drops the buttons. A button press only `deferEdit`s and runs the typed command: it must not call `editReply` with an empty components list, because Discord refuses to clear the Components V2 flag on the card message (#782).

Discord slash commands: `DiscordSlashCommandRegistrar.commands()` is the catalog (`/qlawkus`, `/approve`, `/deny`, `/note`, `/crew status`), each registered with its own create call, guild or global. `DiscordSlashCommands` turns `/approve id:` and `/deny id:` into the same plain `/approve <id>` and `/deny <id>` message a button press makes, `/note` into plain `/note <crew> [worker] <text>`, and `/crew status` into an ordinary owner turn, so the allowlist and the compare-and-set in `ApprovalService` stay the only decision gate; do not add a second decision path. A malformed id is never sent to the allowlist or the orchestrator. Autocomplete answers an empty list for a user outside the allowlist without reading the queue, lists only `PENDING`, unexpired requests of `discord` in the asking channel (at most 25), and builds each label as one line of plain text (whitespace, control and format characters collapsed, at most 100 characters), never markup. The slash handlers answer through the spec overloads (`reply(spec)`, `deferReply(spec)`, `editReply(spec)`), all ephemeral. Delivering the note still needs `noteToCrew` (#700).

`DiscordPresence` publishes only fixed `Status` labels (`Idle`, `Working`, `Running crew done/total`, `Waiting on you`), at most once per `MIN_INTERVAL`. It counts Discord turns, pending approvals and live crew progress from `DiscordCrewLiveCardListener`. Its publish is best effort and never blocks boot. Guild crews use `DiscordCrewLiveCardListener` and `DiscordCrewSessions`: the channel card stays minimal, a thread started from that message carries worker lines, finish cards route through `DiscordCrewCardDeliveryTarget`, and messages in the thread map back to the parent channel id for the orchestrator. Threads are not opened in DMs.

`DiscordAppEmojis` uploads the five `BrandMarks` as application emoji. Its PNGs live in `messaging/discord/runtime/src/main/resources/discord/emojis/`, registered for native images in `DiscordProcessor`. They were rendered at 128 px from `site/public/images/brand/mark-*.svg` with `rsvg-convert`, on a copy where the CSS custom properties are replaced by their light values: rsvg left the failed and waiting marks empty when they were resolved. The sync starts from `gatewayConnected`, because it needs the Gateway's REST client, and it never blocks or throws. A failed list uploads nothing, a name already listed is reused so a second start makes no upload call, and `decorate` replaces only a glyph that starts the text and is followed by a space, so model text cannot choose an emoji. Tool-category emoji stay Unicode, since no image assets exist for them.

Slack answers 200 with `ok: false` for a refused card, so `SlackProviderAdapter.acknowledged` turns it into a failure that falls back to the text card. The `@Retry` on `SlackApiClient` never sees it, because it only retries status codes. Slack's mrkdwn escape lives in `SlackCardBlocks` as a copy of the Slack dialect of `CardTextRenderer`, which is private to that class; `SlackCardBlocksTest` pins it, so change both together. A Slack card has no actions block until Slack has an interactivity endpoint with signing-secret verification: an actions block without that endpoint is a button that does nothing. WhatsApp reply ids are the approval payloads, and an `interactive` webhook message goes to `WhatsAppProviderAdapter.handleButtonReply`. A press is then as trusted as the webhook that delivered it, and `WhatsAppWebhookResource` does not verify `X-Hub-Signature-256` yet. `updateCard` on WhatsApp announces only the final states (done and failed), since the Cloud API cannot edit a message.

## Telegram identity

Telegram's identity is the profile, the reactions and the native card; the behaviour is in `site/content/messaging.adoc`. The invariants a change must keep:

- Telegram enters through `TelegramProviderAdapter.receiveUpdate(update)`, which the poller and the webhook call. Reactions need the owner's Telegram message id, which `MessagingMessage` does not carry, so a caller that maps the update and calls `receive` directly gets no acknowledgement.
- Reactions use only the two emoji in `ACKNOWLEDGED_REACTION` and `WRITING_REACTION`, both in Telegram's allowed set. Telegram rejects any other emoji with `REACTION_INVALID`. A reaction is best effort: its failure is debug-logged and never fails the turn. The acknowledgement is removed in `onTermination`, so a failed turn clears it too.
- `reactionDelay` (10 s) is package-private so tests can shorten it; do not make it configuration without a reason.
- The profile sync runs on a worker thread from the `StartupEvent` observer, never on the boot path. It reads each value before writing (Telegram rate-limits `setMyName`), and each step is isolated. A run logs one WARN with the cause and the action, however many steps failed. `TelegramProfileSync.COMMANDS` lists only commands the orchestrator already answers; add one only with its handler.
- `TelegramCardRenderer` escapes every value. Outside code the full MarkdownV2 set is escaped; inside a field's code span only the backtick and the backslash are, because Telegram reads nothing else there. Adding a character to either set needs a test that pins it.
- A card is sent with `link_preview_options.is_disabled` on every send and edit. A native send that fails falls back to plain text (no `parse_mode`), deliberately not MarkdownV2: a markup bug must not also silence the fallback that tells the owner about the request.
- `sendCard` returns the Telegram message id, which `updateCard` edits: the text first, then the keyboard (`editMessageReplyMarkup`, empty to remove it). A failed edit sends the card again as a new message rather than dropping the update.
- The tool trace (expandable blockquote) and the live crew card are not built yet.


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
