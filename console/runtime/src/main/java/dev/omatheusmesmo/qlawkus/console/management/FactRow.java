package dev.omatheusmesmo.qlawkus.console.management;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.quarkus.qute.TemplateData;

/**
 * View model for one fact on {@code /console/memory}: the text, where it was written from, whose word it
 * rests on, when it was saved and when it stops being valid. A fact with no recorded origin says so instead of
 * showing a blank, and {@code saved} is null when the time was not recorded.
 * {@code state} is {@code permanent} (no expiry), {@code temporary} (valid until a later instant) or
 * {@code expired}, and the card carries it so an expired fact stands out while it still exists.
 * {@code excerpt} names the fact in the confirmation, and {@code journal} says that a journal goes with it.
 * {@code editable} is false for a record of what happened, which is not corrected.
 */
@TemplateData
public record FactRow(String id, String text, String excerpt, String source, boolean journal, boolean editable,
        String origin, TimeLabel saved, String expiry, boolean expired, String state) {

    private static final int MAX_EXCERPT = 160;
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(UTC);

    public static FactRow from(FactView fact, Instant now) {
        String origin = fact.origin() == null || fact.origin().isBlank() ? "unknown" : fact.origin();
        boolean expired = fact.validUntil() != null && !fact.validUntil().isAfter(now);
        return new FactRow(fact.id(), fact.text(), excerpt(fact.text()), fact.source(),
                MemorySource.EPISODIC_CONSOLIDATOR.value().equals(fact.source()), !MemoryAdminService.isRecord(fact), origin,
                TimeLabel.of(fact.savedAt(), UTC), expiry(fact.validUntil(), expired), expired,
                state(fact.validUntil(), expired));
    }

    private static String expiry(Instant validUntil, boolean expired) {
        return validUntil == null ? "no expiry" : (expired ? "expired " : "expires ") + WHEN.format(validUntil) + " UTC";
    }

    private static String state(Instant validUntil, boolean expired) {
        if (validUntil == null) {
            return "permanent";
        }
        return expired ? "expired" : "temporary";
    }

    private static String excerpt(String text) {
        return text.codePointCount(0, text.length()) <= MAX_EXCERPT ? text
                : text.substring(0, text.offsetByCodePoints(0, MAX_EXCERPT)) + "...";
    }
}
