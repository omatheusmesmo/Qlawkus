package dev.omatheusmesmo.qlawkus.messaging;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSink;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import io.smallrye.mutiny.Uni;

public interface MessagingProvider {

    String providerId();

    /**
     * Whether a send can succeed right now. An adapter that connects in the background answers {@code false}
     * until the connection is up, so a notice produced during startup can wait for it instead of being lost.
     * Adapters that call a stateless HTTP API are always ready.
     */
    default boolean isReady() {
        return true;
    }

    MessagingFormat supportedFormat();

    /**
     * What this adapter does today beyond sending text. The default declares nothing, so a provider that does not
     * override it is treated as plain text only.
     */
    default ChannelCapabilities capabilities() {
        return ChannelCapabilities.NONE;
    }

    /** Opens native threads for task sessions when the channel supports them. */
    default Optional<NativeThreadSessionSupport> nativeThreadSessions() {
        return Optional.empty();
    }

    Uni<MessagingResponse> receive(MessagingMessage message);

    Uni<Void> send(String chatId, String text);

    /**
     * Sends text into an optional platform thread. The default ignores {@code threadId} and posts to
     * {@code chatId} alone, which matches channels whose thread is its own chat id.
     */
    default Uni<Void> send(String chatId, Optional<String> threadId, String text) {
        return send(chatId, text);
    }

    /**
     * Sends text like {@link #send(String, Optional, String)} and says which message it became, or empty when the
     * platform does not report one. An adapter that passes on the owner's reactions overrides it, because a reaction
     * names the message only.
     */
    default Uni<Optional<SentMessage>> sendText(String chatId, Optional<String> threadId, String text) {
        return send(chatId, threadId, text).replaceWith(Optional.<SentMessage> empty());
    }

    /**
     * Sends an audio reply. Providers that cannot deliver audio fall back to
     * sending {@code fallbackText} as a normal text message.
     */
    default Uni<Void> sendVoice(String chatId, byte[] audio, String filename, String fallbackText) {
        return send(chatId, fallbackText);
    }

    /** A file bound to a thread must never fall back to the parent chat. */
    default Uni<Void> sendFile(String chatId, Optional<String> threadId, String filename, String mediaType, byte[] bytes) {
        if (threadId.isPresent()) {
            return Uni.createFrom().failure(new UnsupportedOperationException("Thread file delivery is unavailable"));
        }
        return sendFile(chatId, filename, mediaType, bytes);
    }

    /** Completes when the platform acknowledges the file. Unsupported adapters report a failure. */
    default Uni<Void> sendFile(String chatId, String filename, String mediaType, byte[] bytes) {
        return Uni.createFrom().failure(new UnsupportedOperationException("This provider does not support file delivery"));
    }

    /**
     * Sends a system card. A platform that can draw it natively overrides this; the default sends the text
     * rendering in {@link #supportedFormat()}. Completes with the platform's id for the message showing the card,
     * or empty when the platform does not report one.
     */
    default Uni<Optional<String>> sendCard(String chatId, MessageCard card) {
        return send(chatId, CardTextRenderer.render(card, supportedFormat())).replaceWith(Optional.<String> empty());
    }

    /**
     * Sends a system card into an optional platform thread. The default ignores {@code threadId} and uses
     * {@link #sendCard(String, MessageCard)}, which matches channels whose thread is its own chat id.
     */
    default Uni<Optional<String>> sendCard(String chatId, Optional<String> threadId, MessageCard card) {
        return sendCard(chatId, card);
    }

    /**
     * Shows a new state of a card that was sent earlier, editing {@code messageRef} where the platform can. The
     * default cannot edit, so it sends the card again as a new message and completes with that message's id, or
     * empty when the platform does not report one.
     */
    default Uni<Optional<String>> updateCard(String chatId, String messageRef, MessageCard card) {
        return sendCard(chatId, card);
    }

    /**
     * The status-message operations for showing tool activity, or empty when the platform cannot
     * edit its own messages. The returned sink is called from the turn's worker thread.
     */
    default Optional<ToolProgressSink> progressSink() {
        return Optional.empty();
    }

    /**
     * What the platform reported for a failed {@link #send(String, String)}, or empty when the failure
     * carries nothing the platform said. Adapters override this for their own client's exception types.
     */
    default Optional<DeliveryFailure> deliveryFailure(Throwable failure) {
        return Optional.empty();
    }
}
