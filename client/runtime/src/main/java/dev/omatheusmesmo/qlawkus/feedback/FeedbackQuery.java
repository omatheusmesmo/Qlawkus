package dev.omatheusmesmo.qlawkus.feedback;

import java.time.Instant;

/**
 * Which marks to list.
 *
 * @param rating only this rating, or {@code null} for both
 * @param since only marks made or changed at this moment or later, or {@code null} for all
 * @param limit at most {@link #MAX_LIMIT}
 */
public record FeedbackQuery(Rating rating, Instant since, int limit) {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    public FeedbackQuery {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1.");
        }
        limit = Math.min(limit, MAX_LIMIT);
    }

    public boolean matches(ReplyFeedback feedback) {
        return (rating == null || rating == feedback.rating())
                && (since == null || !feedback.updatedAt().isBefore(since));
    }
}
