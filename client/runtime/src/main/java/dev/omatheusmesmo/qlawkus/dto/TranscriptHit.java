package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;

/**
 * A message of a past conversation. {@code role} is {@code user} or {@code assistant}. {@code at} is {@code null} for a
 * message saved before its date was, and {@code origin} is {@code external} when the message came from outside content.
 */
public record TranscriptHit(String id, String sessionId, String role, Instant at, String origin, String text) {
}
