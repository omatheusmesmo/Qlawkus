package dev.omatheusmesmo.qlawkus.messaging;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.ReplyLanguageResolver;
import dev.omatheusmesmo.qlawkus.agent.SideQuestion;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskStatusService;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentChat;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentRejected;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.VoiceResponsePreference;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCommands;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewCommands;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCommandResult;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCommands;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionThreadHints;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionControlCards;
import dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker;
import dev.omatheusmesmo.qlawkus.messaging.permission.PermissionCommands;
import dev.omatheusmesmo.qlawkus.messaging.permission.PermissionControlCards;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressReporter;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressRouter;
import dev.omatheusmesmo.qlawkus.messaging.tts.VoiceAudio;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSettings;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressTurn;
import dev.omatheusmesmo.qlawkus.messaging.progress.TurnWork;
import dev.omatheusmesmo.qlawkus.messaging.transcription.VoiceTranscriptionService;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsConfig;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsRouter;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.text.Normalizer;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

@ApplicationScoped
public class MessagingOrchestrator {

    static final String QUEUED_NOTICE =
            "Queued: I am still answering your earlier message, and I will reply to this one next.";

    private static final String EMOJI_REGEX =
            "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2190}-\\x{21FF}"
            + "\\x{2B00}-\\x{2BFF}\\x{FE00}-\\x{FE0F}\\x{1F1E6}-\\x{1F1FF}"
            + "\\x{200D}\\x{2122}\\x{2139}\\x{20E3}]";

    @Inject
    AgentService agentService;

    @Inject
    Instance<AttachmentChat> attachmentChat;

    @Inject
    Instance<AgentRunner> agentRunnerInstance;

    @Inject
    Instance<AgentDeliveryContext> deliveryContextInstance;

    @Inject
    ProviderRegistry providerRegistry;

    @Inject
    ToolProgressSettings toolProgress;

    @Inject
    ToolProgressRouter progressRouter;

    @Inject
    MessagingAuthService authService;

    @Inject
    PreModelHandlers preModelHandlers;

    @Inject
    ApprovalCommands approvalCommands;

    @Inject
    PermissionCommands permissionCommands;

    @Inject
    CrewCommands crewCommands;

    @Inject
    SessionCommands sessionCommands;

    @Inject
    SessionControlCards sessionControlCards;

    @Inject
    SessionCompactionTracker sessionCompaction;

    @Inject
    PermissionControlCards permissionControlCards;

    @Inject
    NotificationService notificationService;

    @Inject
    VoiceTranscriptionService transcriptionService;

    @Inject
    TaskStatusService taskStatus;

    @Inject
    VoiceResponsePreference voicePreference;

    @Inject
    ReplyLanguageResolver replyLanguages;

    @Inject
    ConversationLifecycle conversationLifecycle;

    @Inject
    ConversationTurnGate gate = new ConversationTurnGate();

    @Inject
    SideQuestion sideQuestion;

    @Inject
    TtsRouter ttsRouter;

    @Inject
    TtsConfig ttsConfig;

    @Inject
    SessionResolver sessions;

    @Inject
    OwnerChatDirectory ownerChats;
    @Inject
    AgentMeters meters;

    public Uni<Void> process(MessagingMessage message) {
        return answer(message).replaceWithVoid();
    }

    /**
     * Runs the owner's message like {@link #process} and says how it ended, so an adapter can leave a final mark on
     * the message. The {@code Uni} fails when the reply itself could not be delivered.
     */
    public Uni<TurnOutcome> answer(MessagingMessage message) {
        String channel = message.providerId();
        if (!authService.isAuthorized(message)) {
            MessagingLog.warn(channel, null, "Message rejected provider=%s userId=%s reason=allowlist",
                    channel, message.userId());
            return Uni.createFrom().item(TurnOutcome.IGNORED);
        }

        return Uni.createFrom().deferred(() -> processAuthorized(message))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private Uni<TurnOutcome> processAuthorized(MessagingMessage message) {
        String channel = message.providerId();
        ownerChats.remember(channel, message.chatId());
        String conversation = memoryId(message);
        MessagingLog.info(channel, conversation, "Message accepted provider=%s chatId=%s userId=%s kind=%s length=%d",
                channel, message.chatId(), message.userId(), kindOf(message), lengthOf(message));

        if (preModelHandlers.claims(message.text())) {
            return Uni.createFrom()
                    .item(() -> preModelHandlers.handle(message.text()))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .flatMap(reply -> notificationService.send(channel, message.replyChatId(), reply, conversation))
                    .replaceWith(TurnOutcome.ANSWERED);
        }

        if (ConversationLifecycle.isResetCommand(message.text())) {
            return Uni.createFrom()
                    .item(() -> conversationLifecycle.clear(conversation).reply())
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .flatMap(reply -> notificationService.send(channel, message.replyChatId(), reply, conversation))
                    .replaceWith(TurnOutcome.ANSWERED);
        }

        if (taskStatus != null) {
            Optional<String> statusReply = taskStatus.tryAnswer(conversation, message.text());
            if (statusReply.isPresent()) {
                String text = statusReply.get();
                return sendReply(channel, message, text, conversation).replaceWith(TurnOutcome.ANSWERED);
            }
        }

        if (sideQuestion != null && SideQuestion.claims(message.text())) {
            return Uni.createFrom()
                    .item(() -> sideQuestion.reply(conversation, message.text()))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .flatMap(reply -> sendReply(channel, message, reply, conversation))
                    .replaceWith(TurnOutcome.ANSWERED);
        }

        String commandText = message.text();
        if (commandText != null && SessionCommands.isCommand(commandText)) {
            if (SessionCommands.isSessionsTextList(commandText)) {
                return Uni.createFrom()
                        .item(() -> sessionCommands.handle(message, authService::isAuthorized))
                        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                        .flatMap(reply -> sendSessionCommandReply(channel, reply, conversation))
                        .replaceWith(TurnOutcome.ANSWERED);
            }
            if (SessionCommands.isSessionsOverview(commandText) && supportsSessionButtons(channel)) {
                return Uni.createFrom()
                        .item(() -> sessionControlCards.overview(message))
                        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                        .flatMap(cards -> sendOverviewCards(channel, message, cards, conversation))
                        .replaceWith(TurnOutcome.ANSWERED);
            }
            return Uni.createFrom()
                    .item(() -> sessionCommands.handle(message, authService::isAuthorized))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .flatMap(reply -> sendSessionCommandReply(channel, reply, conversation))
                    .replaceWith(TurnOutcome.ANSWERED);
        }

        if (!message.attachments().isEmpty()) {
            return analyzeAttachments(message, conversation).replaceWith(TurnOutcome.ANSWERED);
        }
        if (ToolProgressSettings.isVerboseCommand(message.text())) {
            return notificationService.send(channel, message.replyChatId(), cycleAuthorizedToolProgress(message), conversation)
                    .replaceWith(TurnOutcome.ANSWERED);
        }

        if (ApprovalCommands.isCommand(message.text())) {
            return Uni.createFrom()
                    .item(() -> approvalCommands.handle(message, authService::isAuthorized))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .flatMap(reply -> notificationService.send(channel, message.replyChatId(), reply, conversation))
                    .replaceWith(TurnOutcome.ANSWERED);
        }

        if (PermissionCommands.isCommand(message.text())) {
            if (PermissionCommands.isOverviewCommand(message.text()) && supportsPermissionButtons(channel)) {
                return Uni.createFrom().item(() -> permissionControlCards.overview())
                        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                        .flatMap(cards -> sendOverviewCards(channel, message, cards, conversation))
                        .replaceWith(TurnOutcome.ANSWERED);
            }
            return Uni.createFrom()
                    .item(() -> permissionCommands.handle(message, authService::isAuthorized))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .flatMap(reply -> notificationService.send(channel, message.replyChatId(), reply, conversation))
                    .replaceWith(TurnOutcome.ANSWERED);
        }

        if (crewCommands != null && CrewCommands.isCommand(message.text())) {
            return Uni.createFrom()
                    .item(() -> crewCommands.handle(message, authService::isAuthorized))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .flatMap(reply -> notificationService.send(channel, message.replyChatId(), reply, conversation))
                    .replaceWith(TurnOutcome.ANSWERED);
        }

        if (crewCommands != null) {
            var crewAnswer = message.replyToMessageId() != null
                    ? crewCommands.tryHandleReply(message, authService::isAuthorized)
                    : crewCommands.tryHandleThreadAnswer(message, authService::isAuthorized);
            if (crewAnswer.isPresent()) {
                return notificationService.send(channel, message.replyChatId(), crewAnswer.get(), conversation)
                        .replaceWith(TurnOutcome.ANSWERED);
            }
        }

        return gate.acquire(conversation, () -> announce(Optional.of(QUEUED_NOTICE), message, conversation))
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .flatMap(permit -> answerWithAgent(message, conversation, permit));
    }

    private Uni<TurnOutcome> answerWithAgent(MessagingMessage message, String conversation,
            ConversationTurnGate.Permit permit) {
        String channel = message.providerId();
        long startMs = System.currentTimeMillis();
        return Uni.createFrom()
                .item(() -> resolveText(message, conversation))
                .map(text -> {
                    setDeliveryContext(conversation, channel, message.chatId(), message.threadId());
                    return runAgentWithContext(conversation, text, message);
                })
                .invoke(result -> Log.debugf(
                        "MessagingOrchestrator: agent done userId=%s elapsedMs=%d responseLen=%d voice=%s",
                        message.userId(), System.currentTimeMillis() - startMs,
                        result.text() != null ? result.text().length() : 0, result.voiceRequested()))
                .onFailure().invoke(err -> Log.errorf(err,
                        "MessagingOrchestrator: processing failed userId=%s elapsedMs=%d",
                        message.userId(), System.currentTimeMillis() - startMs))
                .map(result -> new AgentReply(result, TurnOutcome.ANSWERED))
                .onFailure().recoverWithItem(err -> new AgentReply(AgentResult.textOnly(
                        "⚠️ Failed to process your message: " + summarizeError(err)), TurnOutcome.FAILED))
                .flatMap(turn -> deliver(message, turn.result(), conversation).replaceWith(turn.outcome()))
                .onTermination().invoke(permit::release);
    }

    private Uni<Void> analyzeAttachments(MessagingMessage message, String conversation) {
        if (!attachmentChat.isResolvable()) {
            return notificationService.send(message.providerId(), message.replyChatId(),
                    "Attachment analysis is unavailable in this distribution.", conversation);
        }
        return Uni.createFrom().item(() -> attachmentChat.get().answer(message.text(), message.attachments()))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onFailure(AttachmentRejected.class).recoverWithItem(Throwable::getMessage)
                .flatMap(reply -> notificationService.send(message.providerId(), message.replyChatId(), reply, conversation));
    }

    private static String kindOf(MessagingMessage message) {
        if (!message.attachments().isEmpty()) return "attachments";
        return message.audio().isPresent() ? "voice" : "text";
    }

    private boolean supportsPermissionButtons(String providerId) {
        return providerRegistry.capabilitiesOf(providerId).supports(ChannelCapabilities.Feature.PERMISSION_BUTTONS);
    }

    private boolean supportsSessionButtons(String providerId) {
        return providerRegistry.capabilitiesOf(providerId).supports(ChannelCapabilities.Feature.BUTTONS);
    }

    private static long lengthOf(MessagingMessage message) {
        return message.audio().map(audio -> (long) audio.length)
                .orElseGet(() -> message.text() != null ? message.text().length() : 0L);
    }

    private Uni<Void> deliver(MessagingMessage message, AgentResult result, String conversation) {
        String channel = message.providerId();
        if (result.voiceRequested()) {
            if (!ttsRouter.enabled()) {
                MessagingLog.warn(channel, conversation,
                        "Voice requested but TTS is disabled (qlawkus.messaging.tts.enabled=false), replying with text");
            } else {
                return Uni.createFrom()
                    .item(() -> MessagingLog.within(channel, conversation,
                            () -> synthesizeReply(result, conversation)))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .flatMap(audio -> notificationService.sendVoice(
                        channel, message.replyChatId(), audio,
                        voiceFilename(result.text(), audio), result.text(), conversation))
                    .onFailure().recoverWithUni(() -> notificationService.send(
                        channel, message.replyChatId(), result.text(), conversation));
            }
        }
        String text = SessionThreadHints.appendIfNeeded(message, conversation, result.text(), providerRegistry);
        return sendReply(channel, message, text, conversation);
    }

    private Uni<Void> sendReply(String channel, MessagingMessage message, String text, String conversation) {
        Optional<String> threadId = Optional.ofNullable(message.threadId());
        if (threadId.isPresent() && message.chatId().equals(message.replyChatId())) {
            return notificationService.send(channel, message.chatId(), threadId, text, conversation);
        }
        return notificationService.send(channel, message.replyChatId(), text, conversation);
    }

    private Uni<Void> sendSessionCommandReply(String channel, SessionCommandResult reply, String conversation) {
        if (reply.replyThreadId().isPresent()) {
            return notificationService.send(channel, reply.replyChatId(), reply.replyThreadId(), reply.text(),
                    conversation);
        }
        return notificationService.send(channel, reply.replyChatId(), reply.text(), conversation);
    }

    private Uni<Void> sendOverviewCards(String channel, MessagingMessage message, List<MessageCard> cards,
            String conversation) {
        Optional<String> threadId = Optional.ofNullable(message.threadId());
        if (threadId.isPresent() && message.chatId().equals(message.replyChatId())) {
            return notificationService.sendCards(channel, message.chatId(), threadId, cards, conversation);
        }
        return notificationService.sendCards(channel, message.replyChatId(), cards, conversation);
    }

    private byte[] synthesizeReply(AgentResult result, String conversation) {
        String speech = stripForSpeech(result.text());
        return ttsRouter.synthesize(speech, speechLanguage(result, speech, conversation));
    }

    private String speechLanguage(AgentResult result, String speech, String conversation) {
        if (result.language() != null) {
            return result.language();
        }
        String detected = replyLanguages.detectReplyLanguage(conversation, speech);
        if (detected != null) {
            return detected;
        }
        String settled = replyLanguages.settledLanguage(conversation);
        return settled != null ? settled : ttsConfig.defaultLanguage();
    }

    private String voiceFilename(String text, byte[] audio) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\s-]", " ");
        StringBuilder slug = new StringBuilder();
        for (String word : normalized.trim().split("\\s+")) {
            if (word.isBlank()) {
                continue;
            }
            if (slug.length() > 0) {
                slug.append('-');
            }
            slug.append(word);
            if (slug.length() >= 40) {
                break;
            }
        }
        String result = slug.toString().replaceAll("-+", "-").replaceAll("^-|-$", "");
        return (result.isBlank() ? "resposta" : result) + "." + VoiceAudio.extension(audio);
    }

    private String stripForSpeech(String text) {
        String cleaned = text
                .replaceAll("(?s)```.*?```", " ")
                .replaceAll("`([^`]*)`", "$1")
                .replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("[*_#>]", "")
                .replaceAll(EMOJI_REGEX, "")
                .replaceAll("\\s{2,}", " ")
                .trim();
        int cap = 2000;
        return cleaned.length() > cap ? cleaned.substring(0, cap) : cleaned;
    }

    private String summarizeError(Throwable err) {
        Throwable root = err;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String type = root.getClass().getSimpleName();
        String msg = root.getMessage();
        if (msg == null) {
            return type;
        }
        String trimmed = msg.length() > 200 ? msg.substring(0, 200) + "..." : msg;
        return type + ": " + trimmed;
    }

    private String memoryId(MessagingMessage message) {
        return sessions.resolve(SessionRequest.chat(message.providerId(), message.chatId(), message.threadId())).id();
    }

    /**
     * Cycles the tool-progress mode of the message's chat. Checks the allowlist itself, because the
     * Discord slash command reaches it without going through {@link #process}. The caller must
     * run on a worker because recording the authorized chat may write to disk or PostgreSQL.
     */
    public String cycleToolProgress(MessagingMessage message) {
        if (!authService.isAuthorized(message)) {
            MessagingLog.warn(message.providerId(), null, "Command rejected provider=%s userId=%s reason=allowlist",
                    message.providerId(), message.userId());
            return "Not authorized.";
        }
        ownerChats.remember(message.providerId(), message.chatId());
        return cycleAuthorizedToolProgress(message);
    }

    private String cycleAuthorizedToolProgress(MessagingMessage message) {
        ToolProgress mode = toolProgress.cycle(ToolProgressSettings.key(message.providerId(), message.chatId()));
        return "Tool progress for this chat: " + mode.wireName();
    }

    private AgentResult runAgentWithContext(String conversationId, String text, MessagingMessage message) {
        ManagedContext requestContext = Arc.container() != null
                ? Arc.container().requestContext() : null;
        boolean activated = false;
        if (requestContext != null && !requestContext.isActive()) {
            requestContext.activate();
            activated = true;
        }
        if (detectVoiceIntent(text) && ttsRouter.enabled()) {
            voicePreference.request(null);
            Log.info("MessagingOrchestrator: auto-detected voice intent from user message, language follows the reply (LLM may override)");
        }
        try {
            announce(conversationLifecycle.beginTurn(conversationId), message, conversationId);
            sessionCompaction.beginTurn(conversationId);
            String response = invokeAgent(conversationId, message.forModel(text), message);
            announceCompaction(conversationId, message);
            return new AgentResult(response, voicePreference.isRequested(), voicePreference.language());
        } finally {
            sessionCompaction.ensureTurnEnded(conversationId);
            if (deliveryContextInstance.isResolvable()) {
                deliveryContextInstance.get().clear();
            }
            if (activated) {
                requestContext.terminate();
            }
        }
    }

    private void announce(Optional<String> line, MessagingMessage message, String conversationId) {
        line.ifPresent(text -> notificationService
                .send(message.providerId(), message.replyChatId(), text, conversationId)
                .subscribe().with(ignored -> { },
                        err -> Log.warnf("MessagingOrchestrator: could not announce a session change on %s: %s",
                                message.providerId(), err.getClass().getName())));
    }

    private void announceCompaction(String conversationId, MessagingMessage message) {
        sessionCompaction.endTurnNotice(conversationId).ifPresent(line -> announce(Optional.of(line), message,
                conversationId));
    }

    private String invokeAgent(String conversationId, String text, MessagingMessage message) {
        ToolProgressTurn turn = progressRouter.begin(conversationId, progressReporter(message));
        try {
            if (!agentRunnerInstance.isUnsatisfied()) {
                try {
                    String response = agentRunnerInstance.get().chat(conversationId, text);
                    Log.debugf("MessagingOrchestrator: agent completed for conversationId=%s", conversationId);
                    return response;
                } catch (Exception e) {
                    TurnWork work = turn.work();
                    Optional<Integer> ceiling = ModelProblems.toolCeilingLimit(e);
                    ceiling.ifPresent(limit -> noteToolCeiling(limit, work));
                    if (work.mayHaveChangedSomething()) {
                        Log.warnf("MessagingOrchestrator: agent failed after %d tool steps, %d able to change something: %s "
                                + "Not answering again.", work.calls(), work.changing(), ModelProblems.explain(e));
                        return stoppedTurnReply(e, ceiling, work);
                    }
                    Log.warnf("MessagingOrchestrator: agent failed: %s Answering through AgentService instead.",
                            ModelProblems.explain(e));
                }
            }
            try {
                return agentService.chatSync(conversationId, text);
            } finally {
                conversationLifecycle.afterTurn(conversationId);
            }
        } finally {
            progressRouter.end(conversationId, turn);
            turn.finish(toolProgress.completion());
        }
    }

    private void noteToolCeiling(int limit, TurnWork work) {
        Log.warnf("MessagingOrchestrator: turn stopped at the tool ceiling limit=%d tools=%d highestAccess=%s", limit,
                work.calls(), work.highest());
        meters.turnCeiling(work.highest().name());
    }

    /**
     * What the owner reads when a turn failed after it asked for something that changes things and is therefore not
     * run again: counts and the last such tool only, never a tool's arguments or output.
     */
    private static String stoppedTurnReply(Exception failure, Optional<Integer> ceiling, TurnWork work) {
        String reason = ceiling.map(limit -> "it reached the limit of " + limit + " tool steps")
                .orElseGet(() -> withoutFinalPeriod(ModelProblems.explain(failure)));
        return "The turn stopped after " + work.calls() + (work.calls() == 1 ? " step" : " steps") + " because " + reason
                + ". It had asked for " + work.changing() + (work.changing() == 1 ? " action that changes things"
                        : " actions that change things")
                + " (last: " + work.lastChanging() + "). I did not run it again. Say \"continue\" to pick it up from here.";
    }

    private static String withoutFinalPeriod(String text) {
        return text.endsWith(".") ? text.substring(0, text.length() - 1) : text;
    }

    private ToolProgressReporter progressReporter(MessagingMessage message) {
        ToolProgress mode = toolProgress.modeFor(ToolProgressSettings.key(message.providerId(), message.chatId()));
        if (!mode.showsTools()) {
            return null;
        }
        return providerRegistry.getProvider(message.providerId())
                .flatMap(MessagingProvider::progressSink)
                .map(sink -> ToolProgressReporter.forChat(mode, sink, message.replyChatId(), toolProgress.maxLines()))
                .orElse(null);
    }

    private void setDeliveryContext(String memoryId, String providerId, String chatId, String threadId) {
        if (!deliveryContextInstance.isUnsatisfied()) {
            deliveryContextInstance.get().set(memoryId, providerId, chatId, threadId, false);
        }
    }

    private static final Pattern VOICE_INTENT_PATTERN = Pattern.compile(
        "(?i)\\b(?:audio|voice|áudio|voz)\\b"
        + "|voice\\s*(?:message|note|reply|response)"
        + "|(?:mensagem|nota|resposta)\\s*(?:de|por)?\\s*(?:voz|áudio)"
        + "|\\b(?:send|give|reply|respond|record|speak).{0,10}(?:audio|voice)\\b"
        + "|\\b(?:manda|envia|grava|fala|responde|responda|enviar|mandar|gravar|falar).{0,10}(?:áudio|audio|voz|voice)\\b"
    );

    private boolean detectVoiceIntent(String text) {
        return text != null && VOICE_INTENT_PATTERN.matcher(text).find();
    }

    private record AgentResult(String text, boolean voiceRequested, String language) {
        static AgentResult textOnly(String text) {
            return new AgentResult(text, false, null);
        }
    }

    private record AgentReply(AgentResult result, TurnOutcome outcome) {
    }

    private String resolveText(MessagingMessage message, String conversation) {
        return message.audio().map(audio -> transcribe(message, conversation, audio))
                .orElse(message.text());
    }

    private String transcribe(MessagingMessage message, String conversation, byte[] audio) {
        String channel = message.providerId();
        long startNanos = System.nanoTime();
        String engine = transcriptionService.engine();
        try {
            String transcript = transcriptionService.transcribe(audio);
            MessagingLog.info(channel, conversation,
                    "Voice transcribed engine=%s audioBytes=%d elapsedMs=%d outcome=ok",
                    engine, audio.length, elapsedMs(startNanos));
            return transcript;
        } catch (Exception e) {
            MessagingLog.warn(channel, conversation,
                    "Voice transcription failed engine=%s audioBytes=%d elapsedMs=%d outcome=error exception=%s, using text fallback",
                    engine, audio.length, elapsedMs(startNanos), MessagingLog.exceptionName(e));
            return message.text();
        }
    }

    private static long elapsedMs(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
    }
}
