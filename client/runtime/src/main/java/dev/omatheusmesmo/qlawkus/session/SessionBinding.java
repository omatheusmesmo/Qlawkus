package dev.omatheusmesmo.qlawkus.session;

/**
 * A place a session is attached to: one chat on one provider, or one thread inside it.
 *
 * @param providerId the messaging provider, such as {@code discord}
 * @param chatId the provider's chat identifier
 * @param threadId the thread inside the chat, or {@code null} when the binding is the whole chat; it matches
 *        only another {@code null}, never any thread
 */
public record SessionBinding(String providerId, String chatId, String threadId) {

    public static final int MAX_LENGTH = 255;

    public SessionBinding {
        if (providerId == null || providerId.isBlank() || chatId == null || chatId.isBlank()) {
            throw new IllegalArgumentException("a binding needs a provider and a chat");
        }
        if (providerId.length() > MAX_LENGTH || chatId.length() > MAX_LENGTH
                || (threadId != null && threadId.length() > MAX_LENGTH)) {
            throw new IllegalArgumentException("a binding field is longer than " + MAX_LENGTH);
        }
    }
}
