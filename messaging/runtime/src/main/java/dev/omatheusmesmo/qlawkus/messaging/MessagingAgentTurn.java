package dev.omatheusmesmo.qlawkus.messaging;

import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.agent.TurnReply;
import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import dev.omatheusmesmo.qlawkus.approval.UnseenAddressGuard;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.VoiceResponsePreference;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressReporter;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressRouter;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSettings;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressTurn;
import dev.omatheusmesmo.qlawkus.messaging.progress.TurnWork;
import dev.omatheusmesmo.qlawkus.messaging.transcription.VoiceTranscriptionService;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsRouter;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;

/** One turn of the agent for a message: transcribes a voice note, runs the agent and shows its progress. */
@ApplicationScoped
class MessagingAgentTurn {

    /** Unicode word boundaries: an ASCII one never sits between a space and the first letter of "áudio". */
    private static final Pattern VOICE_INTENT_PATTERN = Pattern.compile(
            "\\b(?:audio|áudio|voz|voice(?:message|note|reply|response)?)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    private final MessagingAuthService authService;
    private final AgentService agentService;
    private final Instance<AgentRunner> agentRunnerInstance;
    private final Instance<AgentDeliveryContext> deliveryContextInstance;
    private final ConversationLifecycle conversationLifecycle;
    private final SessionCompactionTracker sessionCompaction;
    private final VoiceTranscriptionService transcriptionService;
    private final VoiceResponsePreference voicePreference;
    private final TtsRouter ttsRouter;
    private final ToolProgressSettings toolProgress;
    private final ToolProgressRouter progressRouter;
    private final ProviderRegistry providerRegistry;
    private final AgentMeters meters;
    private final MessagingReplies replies;
    private final VerificationNotice verificationNotice;

    @Inject
    MessagingAgentTurn(MessagingAuthService authService, AgentService agentService,
            Instance<AgentRunner> agentRunnerInstance,
            Instance<AgentDeliveryContext> deliveryContextInstance, ConversationLifecycle conversationLifecycle,
            SessionCompactionTracker sessionCompaction, VoiceTranscriptionService transcriptionService,
            VoiceResponsePreference voicePreference, TtsRouter ttsRouter, ToolProgressSettings toolProgress,
            ToolProgressRouter progressRouter, ProviderRegistry providerRegistry, AgentMeters meters,
            MessagingReplies replies, VerificationNotice verificationNotice) {
        this.authService = authService;
        this.agentService = agentService;
        this.agentRunnerInstance = agentRunnerInstance;
        this.deliveryContextInstance = deliveryContextInstance;
        this.conversationLifecycle = conversationLifecycle;
        this.sessionCompaction = sessionCompaction;
        this.transcriptionService = transcriptionService;
        this.voicePreference = voicePreference;
        this.ttsRouter = ttsRouter;
        this.toolProgress = toolProgress;
        this.progressRouter = progressRouter;
        this.providerRegistry = providerRegistry;
        this.meters = meters;
        this.replies = replies;
        this.verificationNotice = verificationNotice;
    }

    /** Runs the turn on the calling thread, which must be a worker, and leaves no delivery or request context behind. */
    AgentResult run(MessagingMessage message, String conversation) {
        String text = resolveText(message, conversation);
        setDeliveryContext(conversation, message.providerId(), message.chatId(), message.threadId());
        return runAgentWithContext(conversation, text, message);
    }

    private AgentResult runAgentWithContext(String conversationId, String text, MessagingMessage message) {
        ManagedContext requestContext = Arc.container() != null
                ? Arc.container().requestContext()
                : null;
        boolean activated = false;
        if (requestContext != null && !requestContext.isActive()) {
            requestContext.activate();
            activated = true;
        }
        if (detectVoiceIntent(text) && ttsRouter.enabled()) {
            voicePreference.request(null);
            Log.info(
                    "MessagingOrchestrator: auto-detected voice intent from user message, language follows the reply (LLM may override)");
        }
        try {
            replies.announce(conversationLifecycle.beginTurn(conversationId), message, conversationId);
            sessionCompaction.beginTurn(conversationId);
            TurnReply reply = invokeAgent(conversationId, message.forModel(attributed(text, message)), message);
            announceCompaction(conversationId, message);
            return new AgentResult(reply.text(), reply.turnId(), voicePreference.isRequested(), voicePreference.language());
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

    /** The owner's words as written; anyone else's as framed data, since only the owner may ask for something. */
    private String attributed(String text, MessagingMessage message) {
        return authService.isGuest(message)
                ? UntrustedFrame.render(UnseenAddressGuard.CHAT_MESSAGE, message.providerId() + " user " + message.userId(),
                        "Someone other than the owner wrote this message in the chat.", text, UntrustedFrame.MAX_CHARS)
                : text;
    }

    private void announceCompaction(String conversationId, MessagingMessage message) {
        sessionCompaction.endTurnNotice(conversationId).ifPresent(line -> replies.announce(Optional.of(line), message,
                conversationId));
    }

    private TurnReply invokeAgent(String conversationId, String text, MessagingMessage message) {
        ToolProgressTurn turn = progressRouter.begin(conversationId, progressReporter(message));
        try {
            if (!agentRunnerInstance.isUnsatisfied()) {
                try {
                    TurnReply reply = agentRunnerInstance.get().reply(conversationId, text);
                    Log.debugf("MessagingOrchestrator: agent completed for conversationId=%s", conversationId);
                    return reply;
                } catch (Exception e) {
                    TurnWork work = turn.work();
                    Optional<Integer> ceiling = ModelProblems.toolCeilingLimit(e);
                    ceiling.ifPresent(limit -> noteToolCeiling(limit, work));
                    if (work.mayHaveChangedSomething()) {
                        Log.warnf("MessagingOrchestrator: agent failed after %d tool steps, %d able to change something: %s "
                                + "Not answering again.", work.calls(), work.changing(), ModelProblems.explain(e));
                        return TurnReply.notice(
                                verificationNotice.append(conversationId, stoppedTurnReply(e, ceiling, work)));
                    }
                    Log.warnf("MessagingOrchestrator: agent failed: %s Answering through AgentService instead.",
                            ModelProblems.explain(e));
                }
            }
            try {
                verificationNotice.begin(conversationId);
                return TurnReply.notice(
                        verificationNotice.append(conversationId, agentService.chatSync(conversationId, text)));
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

    /** The arguments of a call can carry what the owner did not mean for others, so a guest is shown no calls. */
    private ToolProgressReporter progressReporter(MessagingMessage message) {
        if (authService.isGuest(message)) {
            return null;
        }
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

    private boolean detectVoiceIntent(String text) {
        return text != null && VOICE_INTENT_PATTERN.matcher(text).find();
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
