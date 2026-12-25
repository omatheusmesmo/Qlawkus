package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;

/**
 * A stored fact with where it came from, for the owner's review. {@code origin} and {@code validUntil} are
 * {@code null} for a fact written before they existed, and for one that does not expire.
 */
public record FactView(String text, String source, String origin, Instant validUntil) {
}
