package dev.omatheusmesmo.qlawkus.console.management;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import dev.omatheusmesmo.qlawkus.dto.FactView;
import io.quarkus.qute.TemplateData;

/**
 * View model for one fact on {@code /console/memory}: the text, where it was written from, whose word it
 * rests on, and when it stops being valid. A fact with no recorded origin says so instead of showing a blank.
 * {@code state} is {@code permanent} (no expiry), {@code temporary} (valid until a later instant) or
 * {@code expired}, and the card carries it so an expired fact stands out while it still exists.
 */
@TemplateData
public record FactRow(String text, String source, String origin, String expiry, boolean expired, String state) {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneOffset.UTC);

    public static FactRow from(FactView fact, Instant now) {
        String origin = fact.origin() == null || fact.origin().isBlank() ? "unknown" : fact.origin();
        if (fact.validUntil() == null) {
            return new FactRow(fact.text(), fact.source(), origin, "no expiry", false, "permanent");
        }
        boolean expired = !fact.validUntil().isAfter(now);
        String when = WHEN.format(fact.validUntil()) + " UTC";
        return new FactRow(fact.text(), fact.source(), origin, (expired ? "expired " : "expires ") + when, expired,
                expired ? "expired" : "temporary");
    }
}
