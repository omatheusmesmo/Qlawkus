package dev.omatheusmesmo.qlawkus.dto;

/** The owner's mark on a reply: {@code helpful} or {@code not_helpful}, with an optional note. */
public record FeedbackRequest(String rating, String note) {
}
