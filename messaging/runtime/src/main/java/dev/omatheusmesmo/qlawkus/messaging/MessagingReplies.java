package dev.omatheusmesmo.qlawkus.messaging;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ReplyLanguageResolver;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryReport;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryStatus;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyMarks;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCommandResult;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionThreadHints;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsConfig;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsRouter;
import dev.omatheusmesmo.qlawkus.messaging.tts.VoiceAudio;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * Sends what a message is answered with: text, cards or a voice note, on the chat or thread it came from. A text reply is
 * remembered as the messages it became, so a reaction to any of them marks it.
 */
@ApplicationScoped
class MessagingReplies {

    private static final String EMOJI_REGEX = "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2190}-\\x{21FF}"
            + "\\x{2B00}-\\x{2BFF}\\x{FE00}-\\x{FE0F}\\x{1F1E6}-\\x{1F1FF}"
            + "\\x{200D}\\x{2122}\\x{2139}\\x{20E3}]";

    private final NotificationService notificationService;
    private final ProviderRegistry providerRegistry;
    private final TtsRouter ttsRouter;
    private final TtsConfig ttsConfig;
    private final ReplyLanguageResolver replyLanguages;
    private final ReplyMarks marks;

    @Inject
    MessagingReplies(NotificationService notificationService, ProviderRegistry providerRegistry, TtsRouter ttsRouter,
            TtsConfig ttsConfig, ReplyLanguageResolver replyLanguages, ReplyMarks marks) {
        this.notificationService = notificationService;
        this.providerRegistry = providerRegistry;
        this.ttsRouter = ttsRouter;
        this.ttsConfig = ttsConfig;
        this.replyLanguages = replyLanguages;
        this.marks = marks;
    }

    Uni<TurnOutcome> deliver(MessagingMessage message, AgentResult result, String conversation) {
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
                        .replaceWith(TurnOutcome.ANSWERED)
                        .onFailure()
                        .recoverWithUni(() -> sendReply(message, result.text(), conversation, result.turnId()));
            }
        }
        String text = SessionThreadHints.appendIfNeeded(message, conversation, result.text(), providerRegistry);
        return sendReply(message, text, conversation, result.turnId());
    }

    void mark(ReplyReaction reaction) {
        marks.apply(reaction);
    }

    Uni<TurnOutcome> sendReply(MessagingMessage message, String text, String conversation) {
        return sendReply(message, text, conversation, null);
    }

    private Uni<TurnOutcome> sendReply(MessagingMessage message, String text, String conversation, String turnId) {
        Optional<String> threadId = Optional.ofNullable(message.threadId())
                .filter(id -> message.chatId().equals(message.replyChatId()));
        return send(message.providerId(), message.replyChatId(), threadId, text, conversation)
                .flatMap(report -> remembered(report, message.providerId(), conversation, turnId))
                .map(MessagingReplies::outcomeOf);
    }

    Uni<TurnOutcome> sendSessionCommandReply(String channel, SessionCommandResult reply, String conversation) {
        return send(channel, reply.replyChatId(), reply.replyThreadId(), reply.text(), conversation)
                .map(MessagingReplies::outcomeOf);
    }

    Uni<Void> sendOverviewCards(String channel, MessagingMessage message, List<MessageCard> cards,
            String conversation) {
        Optional<String> threadId = Optional.ofNullable(message.threadId());
        if (threadId.isPresent() && message.chatId().equals(message.replyChatId())) {
            return notificationService.sendCards(channel, message.chatId(), threadId, cards, conversation);
        }
        return notificationService.sendCards(channel, message.replyChatId(), cards, conversation);
    }

    void announce(Optional<String> line, MessagingMessage message, String conversationId) {
        line.ifPresent(text -> notificationService
                .send(message.providerId(), message.replyChatId(), text, conversationId)
                .subscribe().with(ignored -> {
                },
                        err -> Log.warnf("MessagingOrchestrator: could not announce a session change on %s: %s",
                                message.providerId(), err.getClass().getName())));
    }

    /** The platform's client may answer on its own thread, which must not wait for the file the messages are kept in. */
    private Uni<DeliveryReport> remembered(DeliveryReport report, String channel, String conversation, String turnId) {
        Uni<DeliveryReport> done = Uni.createFrom().item(report);
        return turnId == null || report.messages().isEmpty()
                ? done
                : done.emitOn(Infrastructure.getDefaultWorkerPool())
                        .invoke(() -> marks.remember(channel, report.messages(), conversation, turnId));
    }

    private static TurnOutcome outcomeOf(DeliveryReport report) {
        return report.status() == DeliveryStatus.SENT ? TurnOutcome.ANSWERED : TurnOutcome.FAILED;
    }

    private Uni<DeliveryReport> send(String channel, String chatId, Optional<String> threadId, String text,
            String conversation) {
        return threadId.isPresent()
                ? notificationService.sendTracked(channel, chatId, threadId, text, conversation)
                : notificationService.sendTracked(channel, chatId, text, conversation);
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
        String result = slug.toString().replaceAll("-+", "-").replaceAll("(?:^-)|(?:-$)", "");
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
}
