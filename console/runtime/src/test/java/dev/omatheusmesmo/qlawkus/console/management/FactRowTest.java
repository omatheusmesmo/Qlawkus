package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.dto.FactView;

class FactRowTest {

    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    @Test
    void anOwnerFactReadsAsDurable() {
        FactRow row = FactRow.from(new FactView("id", "User prefers dark mode", "remember-tool", "owner", null, null), NOW);

        assertEquals("owner", row.origin());
        assertEquals("no expiry", row.expiry());
        assertFalse(row.expired());
    }

    @Test
    void anObservedFactShowsWhenItStopsBeingValid() {
        FactRow row = FactRow.from(new FactView("id", "Port 5433", "remember-tool", "observed", null,
                Instant.parse("2026-12-17T09:30:00Z")), NOW);

        assertEquals("expires 2026-12-17 09:30 UTC", row.expiry());
        assertFalse(row.expired());
    }

    @Test
    void aFactPastItsInstantIsLabelledExpiredWhileItStillExists() {
        FactRow row = FactRow.from(new FactView("id", "Port 5433", "remember-tool", "observed", null,
                Instant.parse("2026-12-14T08:00:00Z")), NOW);

        assertEquals("expired 2026-12-14 08:00 UTC", row.expiry());
        assertTrue(row.expired());
    }

    @Test
    void theStateSeparatesDurableTemporaryAndExpiredFacts() {
        assertEquals("permanent",
                FactRow.from(new FactView("id", "User prefers dark mode", "remember-tool", "owner", null, null), NOW).state());
        assertEquals("temporary", FactRow.from(new FactView("id", "Port 5433", "remember-tool", "observed", null,
                Instant.parse("2026-12-17T09:30:00Z")), NOW).state());
        assertEquals("expired", FactRow.from(new FactView("id", "Port 5433", "remember-tool", "observed", null,
                Instant.parse("2026-12-14T08:00:00Z")), NOW).state());
    }

    @Test
    void aFactWrittenBeforeOriginAndExpiryExistedIsSaidToHaveUnknownOrigin() {
        FactRow row = FactRow.from(new FactView("id", "User keeps bees", "remember-tool", null, null, null), NOW);

        assertEquals("unknown", row.origin());
        assertEquals("no expiry", row.expiry());
        assertEquals("remember-tool", row.source());
    }
}
