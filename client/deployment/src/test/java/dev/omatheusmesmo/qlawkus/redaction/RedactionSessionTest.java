package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.Test;

class RedactionSessionTest {

    private static final Duration BUDGET = Duration.ofMillis(500);

    private static final List<Detector> ALL = List.of(Detectors.CARD, Detectors.TOKEN, Detectors.EMAIL, Detectors.PHONE);

    @Test
    void redact_replacesEachMatchWithANumberedPlaceholder() {
        RedactionSession session = session(ALL);

        String out = session.redact("card 4111111111111111 mail jane@example.com phone +91 98765 43210");

        assertEquals("card [CARD_1] mail [EMAIL_1] phone [PHONE_1]", out);
    }

    @Test
    void redact_givesTheSameValueTheSamePlaceholderAcrossCalls() {
        RedactionSession session = session(ALL);

        String first = session.redact("a@example.com then b@example.com then a@example.com");
        String second = session.redact("again b@example.com and c@example.com");

        assertEquals("[EMAIL_1] then [EMAIL_2] then [EMAIL_1]", first);
        assertEquals("again [EMAIL_2] and [EMAIL_3]", second);
    }

    @Test
    void redact_numbersEachDetectorIndependently() {
        RedactionSession session = session(ALL);

        assertEquals("[EMAIL_1] [CARD_1] [EMAIL_2]",
                session.redact("a@example.com 4111111111111111 b@example.com"));
    }

    @Test
    void redact_ofTextWithoutMatchesReturnsTheTextUnchanged() {
        RedactionSession session = session(ALL);

        assertEquals("nothing to hide here", session.redact("nothing to hide here"));
        assertEquals("", session.redact(""));
        assertEquals(null, session.redact(null));
    }

    @Test
    void redact_resolvesOverlapsByEarliestStartThenLongest() {
        Detector wide = Detectors.custom("WIDE", "abcdef");
        Detector early = Detectors.custom("EARLY", "abc");
        Detector late = Detectors.custom("LATE", "defgh");

        assertEquals("[WIDE_1]", session(List.of(late, early, wide)).redact("abcdefgh"));
        assertEquals("[EARLY_1][LATE_1]", session(List.of(early, late)).redact("abcdefgh"));
    }

    @Test
    void redact_keepsBothMatchesWhenTheyDoNotOverlap() {
        Detector one = Detectors.custom("A", "ab");
        Detector two = Detectors.custom("B", "cd");

        assertEquals("[A_1][B_1]", session(List.of(one, two)).redact("abcd"));
    }

    @Test
    void redact_appliesACustomDetector() {
        RedactionSession session = session(List.of(Detectors.custom("TICKET", "ACME-\\d{4}")));

        assertEquals("see [TICKET_1] and [TICKET_2]", session.redact("see ACME-1234 and ACME-5678"));
    }

    @Test
    void redact_cutsOffAPatternThatBacktracksCatastrophically() {
        Detector runaway = Detectors.custom("RUNAWAY", "(.*a){20}$");
        RedactionSession session = session(List.of(runaway), Duration.ofMillis(200));
        String hostile = "a".repeat(40) + "!";

        assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> assertThrows(RedactionTimeoutException.class, () -> session.redact(hostile)));
    }

    @Test
    void timeoutMessageNamesTheDetectorButNotTheText() {
        Detector runaway = Detectors.custom("RUNAWAY", "(.*a){20}$");
        RedactionSession session = session(List.of(runaway), Duration.ofMillis(100));
        String secret = "a".repeat(40) + "4111111111111111!";

        RedactionTimeoutException thrown = assertThrows(RedactionTimeoutException.class, () -> session.redact(secret));

        assertTrue(thrown.getMessage().contains("RUNAWAY"));
        assertFalse(thrown.getMessage().contains("4111"));
        assertFalse(thrown.getMessage().contains("aaaa"));
    }

    @Test
    void theTextsOfOneRequestShareOneBudget() {
        Detector slow = new Detector() {
            @Override
            public String name() {
                return "SLOW";
            }

            @Override
            public List<Span> find(CharSequence text) {
                LockSupport.parkNanos(Duration.ofMillis(60).toNanos());
                for (int i = 0; i < 300; i++) {
                    text.charAt(0);
                }
                return List.of();
            }
        };
        RedactionSession session = session(List.of(slow), Duration.ofMillis(100));

        session.redact("first");

        assertThrows(RedactionTimeoutException.class, () -> session.redact("second"));
    }

    @Test
    void originals_leavesOutAPlaceholderThatStandsForTwoValues() {
        RedactionSession session = new RedactionSession(List.of(Detectors.EMAIL), BUDGET,
                (detector, value) -> value.startsWith("z") ? "[Z]" : "[SAME]");

        session.redact("a@example.com b@example.com z@example.com a@example.com");

        assertEquals(Map.of("[Z]", "z@example.com"), session.originals());
        assertEquals(Map.of("EMAIL", 4), session.replaced());
    }

    /** Numbers the values of each detector, so a test can read which one was replaced. */
    private static RedactionSession session(List<Detector> detectors, Duration budget) {
        Map<String, String> known = new HashMap<>();
        Map<String, Integer> counters = new HashMap<>();
        return new RedactionSession(detectors, budget, (detector, value) -> known.computeIfAbsent(detector + ' ' + value,
                key -> "[" + detector + "_" + counters.merge(detector, 1, Integer::sum) + "]"));
    }

    private static RedactionSession session(List<Detector> detectors) {
        return session(detectors, BUDGET);
    }

    @Test
    void rejectsAnEmptyDetectorListOrNonPositiveBudget() {
        assertThrows(IllegalArgumentException.class, () -> session(List.of()));
        assertThrows(IllegalArgumentException.class, () -> session(ALL, Duration.ZERO));
    }

    @Test
    void redact_turnsAStackOverflowIntoARedactionException() {
        RedactionSession session = session(List.of(Detectors.custom("DEEP", "(?:a|b)*c")));

        assertThrows(RedactionTimeoutException.class, () -> session.redact("a".repeat(200_000)));
    }

    @Test
    void redact_hidesTheTailOfAPartiallyOverlappingMatch() {
        Detector first = Detectors.custom("FIRST", "abcdef");
        Detector second = Detectors.custom("SECOND", "defgh");

        assertEquals("[FIRST_1]!", session(List.of(first, second)).redact("abcdefgh!"));
    }
}
