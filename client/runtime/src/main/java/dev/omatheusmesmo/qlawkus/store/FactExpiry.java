package dev.omatheusmesmo.qlawkus.store;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * The {@code valid_until} metadata of a fact that can go stale. It is kept as epoch milliseconds, never as
 * ISO text, so a database can compare it as a number and a fact written before this key existed simply has none.
 * A missing or unreadable value means the fact does not expire.
 */
public final class FactExpiry {

  public static final String KEY = "valid_until";

  private FactExpiry() {
  }

  public static String stamp(Instant instant) {
    return Long.toString(instant.toEpochMilli());
  }

  public static Optional<Instant> validUntil(Map<String, String> metadata) {
    String value = metadata.get(KEY);
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(Instant.ofEpochMilli(Long.parseLong(value.strip())));
    } catch (NumberFormatException | DateTimeException e) {
      return Optional.empty();
    }
  }

  public static boolean expired(Map<String, String> metadata, Instant now) {
    return validUntil(metadata).map(until -> !until.isAfter(now)).orElse(false);
  }
}
