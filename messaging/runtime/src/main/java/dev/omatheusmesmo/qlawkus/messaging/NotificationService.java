package dev.omatheusmesmo.qlawkus.messaging;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.guard.canary.CanaryAlarm;
import dev.omatheusmesmo.qlawkus.messaging.format.FormatterRegistry;
import dev.omatheusmesmo.qlawkus.messaging.format.MessageFormatter;
import dev.omatheusmesmo.qlawkus.messaging.format.RemoteImages;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionReplyPrefix;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;

@ApplicationScoped
public class NotificationService {

    public enum DeliveryStatus {
        SENT,
        PARTIAL,
        FAILED,
        NO_PROVIDER
    }

    /**
     * How a send went. {@code messageRef} is the platform's id for a delivered card, which a later
     * {@link #updateCard} edits, and empty for text, for a failure, or when the platform reports none.
     * {@code messages} are the parts of a text the platform accepted and named.
     */
    public record DeliveryReport(DeliveryStatus status, int acceptedParts, int totalParts,
            String errorType, Integer httpStatus, Optional<String> messageRef, List<SentMessage> messages) {

        public DeliveryReport {
            messages = List.copyOf(messages);
        }

        public DeliveryReport(DeliveryStatus status, int acceptedParts, int totalParts, String errorType,
                Integer httpStatus, Optional<String> messageRef) {
            this(status, acceptedParts, totalParts, errorType, httpStatus, messageRef, List.of());
        }

        public DeliveryReport(DeliveryStatus status, int acceptedParts, int totalParts, String errorType,
                Integer httpStatus) {
            this(status, acceptedParts, totalParts, errorType, httpStatus, Optional.empty());
        }
    }

    private static final String TEXT = "text";
    private static final String VOICE = "voice";
    private static final String CARD = "card";
    private static final String CARD_EDIT = "card-edit";

    /** Sent in place of a reply that carries the planted secret. It says nothing about the secret to whoever reads it. */
    static final String STOPPED = "I did not send my reply, because a security check found data in it that must not leave "
            + "this agent. The owner can see it in Diagnostics.";

    private final ProviderRegistry providerRegistry;
    private final FormatterRegistry formatterRegistry;
    private final ChunkingService chunkingService;
    private final SessionReplyPrefix sessionPrefix;
    private final CanaryAlarm canary;

    @Inject
    public NotificationService(ProviderRegistry providerRegistry, FormatterRegistry formatterRegistry,
            ChunkingService chunkingService, SessionReplyPrefix sessionPrefix, CanaryAlarm canary) {
        this.providerRegistry = providerRegistry;
        this.formatterRegistry = formatterRegistry;
        this.chunkingService = chunkingService;
        this.sessionPrefix = sessionPrefix;
        this.canary = canary;
    }

    /** Waits, within the configured bound, for the provider to be ready. See {@link ProviderRegistry#awaitReady}. */
    public boolean awaitReady(String providerId) {
        return providerRegistry.awaitReady(providerId);
    }

    public Uni<Void> send(String providerId, String chatId, String text) {
        return send(providerId, chatId, text, null);
    }

    /**
     * Sends a text reply in as many parts as the platform needs. A failed part is logged and the remaining
     * parts are still sent, so the returned stage completes normally; the delivery line reports how many parts
     * the platform accepted.
     */
    public Uni<Void> send(String providerId, String chatId, String text, String conversation) {
        return send(providerId, chatId, Optional.empty(), text, conversation);
    }

    public Uni<Void> send(String providerId, String chatId, Optional<String> threadId, String text,
            String conversation) {
        return sendTracked(providerId, chatId, threadId, text, conversation).replaceWithVoid();
    }

    public Uni<DeliveryReport> sendTracked(String providerId, String chatId, String text, String conversation) {
        return sendTracked(providerId, chatId, Optional.empty(), text, conversation);
    }

    public Uni<DeliveryReport> sendTracked(String providerId, String chatId, Optional<String> threadId, String text,
            String conversation) {
        String reply = canary.stops(CanaryAlarm.REPLY, text, conversation) ? STOPPED : text;
        return providerRegistry.getProvider(providerId)
                .map(provider -> {
                    MessageFormatter formatter = formatterRegistry.forFormat(provider.supportedFormat());
                    String formatted = formatter
                            .format(RemoteImages.asLinks(sessionPrefix.apply(providerId, conversation, reply)));
                    List<String> chunks = chunkingService.chunk(formatted, providerId);
                    return sendParts(providerId, provider, chatId, threadId, chunks, conversation);
                })
                .orElseGet(() -> {
                    MessagingLog.warn(providerId, conversation,
                            "NotificationService: no active provider=%s, dropping message to chatId=%s",
                            providerId, chatId);
                    return Uni.createFrom().item(new DeliveryReport(DeliveryStatus.NO_PROVIDER, 0, 0, null, null));
                });
    }

    /**
     * Sends a system card as its provider draws it. The card is already rendered for the provider, so no
     * formatter or chunking runs on it. A failure is logged and reported, never thrown.
     */
    public Uni<DeliveryReport> sendCardTracked(String providerId, String chatId, MessageCard card, String conversation) {
        return sendCardTracked(providerId, chatId, Optional.empty(), card, conversation);
    }

    public Uni<DeliveryReport> sendCardTracked(String providerId, String chatId, Optional<String> threadId,
            MessageCard card, String conversation) {
        return providerRegistry.getProvider(providerId)
                .map(provider -> Uni.createFrom().item(System::nanoTime)
                        .flatMap(startNanos -> Uni.createFrom().deferred(() -> threadId.isEmpty()
                                ? provider.sendCard(chatId, card)
                                : provider.sendCard(chatId, threadId, card))
                                .map(messageRef -> {
                                    logDelivered(providerId, chatId, conversation, CARD, 1, startNanos);
                                    return new DeliveryReport(DeliveryStatus.SENT, 1, 1, null, null, messageRef);
                                })
                                .onFailure().recoverWithItem(failure -> {
                                    var detail = failureDetail(provider, failure);
                                    logFailed(providerId, chatId, conversation, CARD, 0, 1, failure, startNanos, detail);
                                    return new DeliveryReport(DeliveryStatus.FAILED, 0, 1,
                                            MessagingLog.exceptionName(failure),
                                            detail.map(DeliveryFailure::httpStatus).orElse(null));
                                })))
                .orElseGet(() -> {
                    MessagingLog.warn(providerId, conversation,
                            "NotificationService: no active provider=%s, dropping card to chatId=%s",
                            providerId, chatId);
                    return Uni.createFrom().item(new DeliveryReport(DeliveryStatus.NO_PROVIDER, 0, 0, null, null));
                });
    }

    /** Sends several related cards in order, as used by the per-group permission keyboard. */
    public Uni<Void> sendCards(String providerId, String chatId, List<MessageCard> cards, String conversation) {
        return sendCards(providerId, chatId, Optional.empty(), cards, conversation);
    }

    public Uni<Void> sendCards(String providerId, String chatId, Optional<String> threadId, List<MessageCard> cards,
            String conversation) {
        return Multi.createFrom().iterable(cards)
                .onItem()
                .transformToUniAndConcatenate(card -> sendCardTracked(providerId, chatId, threadId, card, conversation))
                .collect().asList()
                .invoke(reports -> {
                    if (reports.stream().anyMatch(report -> report.status() != DeliveryStatus.SENT)) {
                        throw new IllegalStateException("The provider did not accept all cards");
                    }
                })
                .replaceWithVoid();
    }

    /**
     * Shows a new state of a card sent earlier as {@code messageRef}. A failure is logged and swallowed: the
     * card keeps its last state, and the chat still gets the reply that follows the change.
     */
    public Uni<Void> updateCard(String providerId, String chatId, String messageRef, MessageCard card,
            String conversation) {
        return providerRegistry.getProvider(providerId)
                .map(provider -> Uni.createFrom().item(System::nanoTime)
                        .flatMap(startNanos -> Uni.createFrom().deferred(() -> provider.updateCard(chatId, messageRef, card))
                                .invoke(ignored -> logDelivered(providerId, chatId, conversation, CARD_EDIT, 1,
                                        startNanos))
                                .replaceWithVoid()
                                .onFailure().recoverWithUni(failure -> {
                                    logFailed(providerId, chatId, conversation, CARD_EDIT, 0, 1, failure, startNanos,
                                            failureDetail(provider, failure));
                                    return Uni.createFrom().voidItem();
                                })))
                .orElseGet(() -> Uni.createFrom().voidItem());
    }

    /**
     * Sends an audio reply. A failure is logged and then propagated, so the caller can fall back to text. A reply that
     * carries the planted secret fails too, and the text that replaces it says that it was stopped.
     */
    public Uni<Void> sendVoice(String providerId, String chatId, byte[] audio, String filename, String fallbackText,
            String conversation) {
        if (canary.carries(fallbackText)) {
            return Uni.createFrom().failure(new IllegalStateException("The reply carried the planted secret"));
        }
        return providerRegistry.getProvider(providerId)
                .map(provider -> Uni.createFrom().item(System::nanoTime)
                        .flatMap(startNanos -> provider.sendVoice(chatId, audio, filename, fallbackText)
                                .onItem().invoke(() -> logDelivered(providerId, chatId, conversation, VOICE, 1, startNanos))
                                .onFailure().invoke(err -> logFailed(providerId, chatId, conversation,
                                        VOICE, 0, 1, err, startNanos, failureDetail(provider, err)))))
                .orElseGet(() -> {
                    MessagingLog.warn(providerId, conversation,
                            "NotificationService: no active provider=%s, dropping voice message to chatId=%s",
                            providerId, chatId);
                    return Uni.createFrom().failure(new IllegalStateException("Messaging provider is unavailable"));
                });
    }

    public Uni<Void> broadcast(String text) {
        return Multi.createFrom().iterable(providerRegistry.activeProviders())
                .onItem()
                .transformToUniAndConcatenate(provider -> send(provider.providerId(), null, Optional.empty(), text, null))
                .toUni().replaceWithVoid();
    }

    private Uni<DeliveryReport> sendParts(String providerId, MessagingProvider provider, String chatId,
            Optional<String> threadId, List<String> parts, String conversation) {
        return Uni.createFrom().item(System::nanoTime).flatMap(startNanos -> {
            AtomicReference<Throwable> firstFailure = new AtomicReference<>();
            return Multi.createFrom().iterable(parts)
                    .onItem().transformToUniAndConcatenate(part -> Uni.createFrom()
                            .deferred(() -> provider.sendText(chatId, threadId, part))
                            .map(message -> new SentPart(true, message))
                            .onFailure().invoke(err -> firstFailure.compareAndSet(null, err))
                            .onFailure().recoverWithItem(new SentPart(false, Optional.empty())))
                    .collect().asList()
                    .map(outcomes -> {
                        int sent = (int) outcomes.stream().filter(SentPart::accepted).count();
                        List<SentMessage> messages = outcomes.stream().flatMap(part -> part.message().stream()).toList();
                        Throwable failure = firstFailure.get();
                        if (failure == null) {
                            logDelivered(providerId, chatId, conversation, TEXT, sent, startNanos);
                            return new DeliveryReport(DeliveryStatus.SENT, sent, outcomes.size(), null, null,
                                    Optional.empty(), messages);
                        }
                        var detail = failureDetail(provider, failure);
                        logFailed(providerId, chatId, conversation, TEXT, sent, outcomes.size(), failure, startNanos, detail);
                        Integer status = detail.map(DeliveryFailure::httpStatus).orElse(null);
                        return new DeliveryReport(sent == 0 ? DeliveryStatus.FAILED : DeliveryStatus.PARTIAL,
                                sent, outcomes.size(), MessagingLog.exceptionName(failure), status, Optional.empty(),
                                messages);
                    });
        });
    }

    private record SentPart(boolean accepted, Optional<SentMessage> message) {
    }

    private static void logDelivered(String providerId, String chatId, String conversation, String kind,
            long parts, long startNanos) {
        MessagingLog.info(providerId, conversation,
                "Reply delivered provider=%s chatId=%s parts=%d kind=%s elapsedMs=%d",
                providerId, chatId, parts, kind, elapsedMs(startNanos));
    }

    private void logFailed(String providerId, String chatId, String conversation, String kind, long sent,
            long total, Throwable failure, long startNanos, Optional<DeliveryFailure> detail) {
        MessagingLog.warn(providerId, conversation,
                "Reply delivery failed provider=%s chatId=%s kind=%s sentParts=%d of %d elapsedMs=%d: %s",
                providerId, chatId, kind, sent, total, elapsedMs(startNanos),
                DeliveryProblems.explain(providerId, failure, detail));
    }

    private static Optional<DeliveryFailure> failureDetail(MessagingProvider provider, Throwable failure) {
        return provider.deliveryFailure(failure).or(() -> DeliveryFailure.fromHttpStatus(failure));
    }

    private static long elapsedMs(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
    }
}
