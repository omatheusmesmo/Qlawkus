package dev.omatheusmesmo.qlawkus.messaging.outbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class QuietHoursTest {

    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");

    @ParameterizedTest
    @CsvSource({ "22:00, 07:00, 21:59, false", "22:00, 07:00, 22:00, true", "22:00, 07:00, 00:00, true",
            "22:00, 07:00, 06:59, true", "22:00, 07:00, 07:00, false", "13:00, 14:00, 12:59, false",
            "13:00, 14:00, 13:00, true", "13:00, 14:00, 14:00, false" })
    void theStartIsQuietAndTheEndIsNot(String start, String end, String time, boolean quiet) {
        assertEquals(quiet, hours(start, end).covers(Instant.parse("2027-01-10T" + time + ":00-03:00")));
    }

    @ParameterizedTest
    @CsvSource({ "2027-01-10T23:00:00-03:00, 2027-01-11T07:00:00-03:00", "2027-01-11T02:00:00-03:00, 2027-01-11T07:00:00-03:00",
            "2027-01-11T07:00:00-03:00, 2027-01-12T07:00:00-03:00" })
    void theEndIsTheNextOne(String now, String end) {
        assertEquals(Instant.parse(end), hours("22:00", "07:00").endAfter(Instant.parse(now)));
    }

    @Test
    void theyAreOffUntilTheyAreGiven() {
        assertEquals(Optional.empty(), QuietHours.of(Optional.empty(), Optional.empty(), SAO_PAULO));
    }

    @Test
    void aWindowThatMakesNoSenseIsRefused() {
        assertRefused(Optional.of("22:00"), Optional.empty());
        assertRefused(Optional.empty(), Optional.of("07:00"));
        assertRefused(Optional.of("22:00"), Optional.of("22:00"));
        assertRefused(Optional.of("10pm"), Optional.of("07:00"));
    }

    private static void assertRefused(Optional<String> start, Optional<String> end) {
        assertThrows(IllegalArgumentException.class, () -> QuietHours.of(start, end, SAO_PAULO));
    }

    private static QuietHours hours(String start, String end) {
        return QuietHours.of(Optional.of(start), Optional.of(end), SAO_PAULO).orElseThrow();
    }
}
