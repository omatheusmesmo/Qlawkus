package dev.omatheusmesmo.qlawkus.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class FactExpiryTest {

    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    @Test
    void aStampedInstantReadsBackAsTheSameInstant() {
        Map<String, String> metadata = Map.of(FactExpiry.KEY, FactExpiry.stamp(NOW));

        assertEquals(Optional.of(NOW), FactExpiry.validUntil(metadata));
    }

    @Test
    void aFactIsExpiredOnlyOnceItsInstantHasPassed() {
        Map<String, String> metadata = Map.of(FactExpiry.KEY, FactExpiry.stamp(NOW));

        assertFalse(FactExpiry.expired(metadata, NOW.minusSeconds(1)));
        assertTrue(FactExpiry.expired(metadata, NOW));
        assertTrue(FactExpiry.expired(metadata, NOW.plusSeconds(1)));
    }

    @Test
    void aFactWithNoValueOrAnUnreadableOneNeverExpires() {
        assertFalse(FactExpiry.expired(Map.of(), NOW));
        assertFalse(FactExpiry.expired(Map.of(FactExpiry.KEY, ""), NOW));
        assertFalse(FactExpiry.expired(Map.of(FactExpiry.KEY, "next tuesday"), NOW));
        assertFalse(FactExpiry.expired(Map.of(FactExpiry.KEY, "2026-12-14T12:00:00Z"), NOW));
    }

    @Test
    void anOriginOutsideTheKnownThreeFallsBackToTheGivenOne() {
        assertEquals(FactOrigin.OBSERVED, FactOrigin.parse("Observed", FactOrigin.OWNER));
        assertEquals(FactOrigin.OWNER, FactOrigin.parse("guess", FactOrigin.OWNER));
        assertEquals(FactOrigin.OWNER, FactOrigin.parse(null, FactOrigin.OWNER));
    }
}
