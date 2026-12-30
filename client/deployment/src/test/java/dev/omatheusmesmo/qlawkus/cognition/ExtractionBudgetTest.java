package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

class ExtractionBudgetTest {

    private static final ZoneId OWNER = ZoneId.of("America/Sao_Paulo");

    private Instant now = Instant.parse("2026-08-20T23:00:00Z");
    private final InstantSource source = () -> now;
    private final Clock clock = source.withZone(OWNER);

    @Test
    void theDayOfTheOwnerDecidesWhenThereIsRoomAgain() {
        ExtractionBudget budget = new ExtractionBudget(2, clock);

        budget.spend();
        assertFalse(budget.isSpent());
        budget.spend();
        assertTrue(budget.isSpent());

        now = Instant.parse("2026-08-21T02:59:00Z");
        assertTrue(budget.isSpent(), "the next day in UTC is still the same evening for the owner");

        now = Instant.parse("2026-08-21T03:00:00Z");
        assertFalse(budget.isSpent());
        budget.spend();
        assertFalse(budget.isSpent(), "yesterday no longer counts");
    }

    @Test
    void zeroNeverHasRoom() {
        assertTrue(new ExtractionBudget(0, clock).isSpent());
    }
}
