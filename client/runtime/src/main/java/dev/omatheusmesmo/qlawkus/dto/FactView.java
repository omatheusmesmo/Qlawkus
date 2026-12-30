package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;

/**
 * A stored fact with where it came from, for the owner's review. {@code origin}, {@code savedAt} and
 * {@code validUntil} are {@code null} for a fact written before they existed, and {@code validUntil} also for one
 * that does not expire. {@code id} follows from the text, so a corrected fact has another one.
 */
public record FactView(String id, String text, String source, String origin, Instant savedAt, Instant validUntil) {
}
