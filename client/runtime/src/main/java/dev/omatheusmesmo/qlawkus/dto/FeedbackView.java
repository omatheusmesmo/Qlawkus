package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;
import java.util.List;

import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;

/** A mark on the reply of one turn, with the facts that were recalled for it and the skills it loaded. */
public record FeedbackView(String turnId, String sessionId, String rating, String note, List<String> recalledFactIds,
        List<String> skills, Instant createdAt, Instant updatedAt) {

    public static FeedbackView of(ReplyFeedback feedback) {
        return new FeedbackView(feedback.turnId(), feedback.conversationId(), feedback.rating().label(), feedback.note(),
                feedback.recalledFactIds(), feedback.skills(), feedback.createdAt(), feedback.updatedAt());
    }
}
