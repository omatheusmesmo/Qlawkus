package dev.omatheusmesmo.qlawkus.session;

import java.util.Objects;

/**
 * What an entry point knows about a turn that is about to start, so a {@link SessionResolver} can say which
 * conversation it belongs to.
 *
 * @param providerId the messaging provider the turn comes from, or {@code null} when it does not come from one
 * @param chatId the provider's chat, or {@code null}
 * @param threadId the thread inside the chat, or {@code null} when the message was not written in one
 * @param explicitSessionId a session the caller names, or {@code null}
 * @param origin the entry point
 */
public record SessionRequest(String providerId, String chatId, String threadId, String explicitSessionId,
        SessionOrigin origin) {

    public SessionRequest {
        Objects.requireNonNull(origin, "origin");
    }

    /** A message written in a chat, and in {@code threadId} when that is not {@code null}. */
    public static SessionRequest chat(String providerId, String chatId, String threadId) {
        return new SessionRequest(providerId, chatId, threadId, null, SessionOrigin.CHAT);
    }

    /** A turn that does not come from a chat. */
    public static SessionRequest of(SessionOrigin origin) {
        return new SessionRequest(null, null, null, null, origin);
    }

    /** A turn that answers in a chat but is not a message in it, such as a routine. */
    public static SessionRequest of(SessionOrigin origin, String providerId, String chatId) {
        return new SessionRequest(providerId, chatId, null, null, origin);
    }

    /** This request, naming {@code sessionId} as the session to use. */
    public SessionRequest inSession(String sessionId) {
        return new SessionRequest(providerId, chatId, threadId, sessionId, origin);
    }
}
