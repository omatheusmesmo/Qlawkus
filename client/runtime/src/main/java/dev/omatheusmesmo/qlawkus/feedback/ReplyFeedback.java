package dev.omatheusmesmo.qlawkus.feedback;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import dev.omatheusmesmo.qlawkus.agent.TurnId;

/**
 * The owner's mark on the reply of one turn. It outlives the messages of the turn, so it says by itself which facts were
 * recalled for the reply and which skills were loaded: by id and by name only, never a copy of what was said.
 *
 * @param note what the owner wrote about it, {@code null} when nothing
 */
public record ReplyFeedback(String turnId, String conversationId, Rating rating, String note,
        List<String> recalledFactIds, List<String> skills, Instant createdAt, Instant updatedAt) {

    public ReplyFeedback {
        if (!TurnId.isValid(turnId)) {
            throw new IllegalArgumentException("not the id of a turn");
        }
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(rating, "rating");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        recalledFactIds = List.copyOf(recalledFactIds);
        skills = List.copyOf(skills);
    }

    ReplyFeedback changedTo(Rating newRating, String newNote, Instant now) {
        return new ReplyFeedback(turnId, conversationId, newRating, newNote, recalledFactIds, skills, createdAt, now);
    }
}
