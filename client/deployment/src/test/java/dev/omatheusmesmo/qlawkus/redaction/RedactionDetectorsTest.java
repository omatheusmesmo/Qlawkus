package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class RedactionDetectorsTest {

    private static List<String> found(Detector detector, String text) {
        return detector.find(text).stream().map(span -> text.substring(span.start(), span.end())).toList();
    }

    @Test
    void card_matchesNumberThatPassesLuhn() {
        assertEquals(List.of("4111111111111111"), found(Detectors.CARD, "pay 4111111111111111 now"));
    }

    @Test
    void card_matchesGroupsSeparatedBySpacesOrDashes() {
        assertEquals(List.of("4111 1111 1111 1111"), found(Detectors.CARD, "card 4111 1111 1111 1111."));
        assertEquals(List.of("4111-1111-1111-1111"), found(Detectors.CARD, "card 4111-1111-1111-1111"));
    }

    @Test
    void card_matchesFifteenAndNineteenDigitNumbers() {
        assertEquals(List.of("378282246310005"), found(Detectors.CARD, "amex 378282246310005"));
        assertEquals(List.of("6200000000000000000"), found(Detectors.CARD, "pan 6200000000000000000"));
    }

    @Test
    void card_rejectsNumberThatFailsLuhn() {
        assertTrue(found(Detectors.CARD, "pay 4111111111111112 now").isEmpty());
    }

    @Test
    void card_rejectsNumbersShorterThanThirteenOrLongerThanNineteenDigits() {
        assertTrue(found(Detectors.CARD, "short 411111111111").isEmpty());
        assertTrue(found(Detectors.CARD, "long 41111111111111111111").isEmpty());
    }

    @Test
    void card_ignoresIdsAndTimestampsThatPassLuhnByChance() {
        assertTrue(found(Detectors.CARD, "at 1767024000005 in chat 1318237427381297154").isEmpty());
    }

    @Test
    void card_matchesTheTwoSeriesOfMastercard() {
        assertEquals(List.of("2223003122003222"), found(Detectors.CARD, "card 2223003122003222"));
    }

    @Test
    void card_ignoresDigitsInsideALongerIdentifier() {
        assertTrue(found(Detectors.CARD, "order4111111111111111").isEmpty());
        assertTrue(found(Detectors.CARD, "4111111111111111abc").isEmpty());
        assertTrue(found(Detectors.CARD, "id_4111111111111111").isEmpty());
    }

    @Test
    void card_stopsAtTheLastGroupThatPassesLuhn() {
        assertEquals(List.of("4111 1111 1111 1111"), found(Detectors.CARD, "4111 1111 1111 1111 12 25"));
    }

    @Test
    void card_matchesSeveralNumbersInOneText() {
        assertEquals(List.of("4111111111111111", "5500005555555559"),
                found(Detectors.CARD, "a 4111111111111111 b 5500005555555559"));
    }

    @Test
    void token_matchesTheShapesSecretRedactorKnows() {
        String github = "ghp_" + "a".repeat(36);
        String provider = "sk-" + "b".repeat(20);
        assertEquals(List.of(github), found(Detectors.TOKEN, "token " + github + " end"));
        assertEquals(List.of(provider), found(Detectors.TOKEN, "key=" + provider));
        assertEquals(List.of("Bearer abcdefgh12345678"), found(Detectors.TOKEN, "Bearer abcdefgh12345678"));
    }

    @Test
    void token_ignoresOrdinaryText() {
        assertTrue(found(Detectors.TOKEN, "the sky is blue and sk-short is not a key").isEmpty());
    }

    @Test
    void email_matchesAddresses() {
        assertEquals(List.of("jane.doe+tag@example.co.uk"), found(Detectors.EMAIL, "mail jane.doe+tag@example.co.uk."));
    }

    @Test
    void email_ignoresTextWithoutADomain() {
        assertTrue(found(Detectors.EMAIL, "meet @ noon, user@host, a@b").isEmpty());
    }

    @Test
    void phone_matchesInternationalNumbersWithPlusAndCountryCode() {
        assertEquals(List.of("+91 98765 43210"), found(Detectors.PHONE, "call +91 98765 43210 today"));
        assertEquals(List.of("+1-415-555-0132"), found(Detectors.PHONE, "us +1-415-555-0132"));
    }

    @Test
    void phone_matchesAreaCodeInBrackets() {
        assertEquals(List.of("+1 (415) 555-0132"), found(Detectors.PHONE, "us +1 (415) 555-0132"));
    }

    @Test
    void card_matchesGroupsSeparatedByDoubleSpaces() {
        assertEquals(List.of("4111  1111  1111  1111"), found(Detectors.CARD, "card 4111  1111  1111  1111"));
    }

    @Test
    void phone_ignoresNumbersWithoutLeadingPlus() {
        assertTrue(found(Detectors.PHONE, "call 98765 43210 or 415-555-0132").isEmpty());
    }

    @Test
    void phone_ignoresShortOrOverlongDigitRuns() {
        assertTrue(found(Detectors.PHONE, "+12345").isEmpty());
        assertTrue(found(Detectors.PHONE, "+1234567890123456789").isEmpty());
    }

    @Test
    void custom_matchesTheSuppliedPattern() {
        Detector ticket = Detectors.custom("TICKET", "ACME-\\d{4}");
        assertEquals("TICKET", ticket.name());
        assertEquals(List.of("ACME-1234", "ACME-9999"), found(ticket, "ACME-1234 and ACME-9999 but ACME-12"));
    }

    @Test
    void custom_rejectsBlankNameOrPattern() {
        assertThrows(IllegalArgumentException.class, () -> Detectors.custom(" ", "x"));
        assertThrows(IllegalArgumentException.class, () -> Detectors.custom("X", ""));
        assertThrows(IllegalArgumentException.class, () -> Detectors.custom("bad name", "x"));
    }

    @Test
    void detectorsSurviveVeryLongRuns() {
        assertTrue(found(Detectors.CARD, "1".repeat(200_000)).isEmpty());
        found(Detectors.CARD, "1 ".repeat(100_000));
        found(Detectors.EMAIL, "a@b" + ".c".repeat(100_000));
    }
}
