package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/**
 * One thing said in a session: {@code role} is {@code user}, {@code assistant} or, for what another session of the owner
 * wrote, {@code session}. The rest is on the last words of a
 * reply only. {@code recalledFactIds} are the facts active memory gave the model for it, {@code turnId} is what the owner
 * marks the reply with ({@code null} when it was stored before turns had an id) and {@code feedback} is that mark.
 */
public record SessionMessage(String role, String text, List<String> recalledFactIds, String turnId,
        FeedbackView feedback) {

    public SessionMessage(String role, String text) {
        this(role, text, List.of(), null, null);
    }

    public SessionMessage closing(List<String> recalledFactIds, String turnId) {
        return new SessionMessage(role, text, recalledFactIds, turnId, null);
    }

    public SessionMessage with(FeedbackView mark) {
        return new SessionMessage(role, text, recalledFactIds, turnId, mark);
    }
}
