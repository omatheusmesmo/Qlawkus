package dev.omatheusmesmo.qlawkus.messaging.slack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class SlackSignatureTest {

    private static final String SECRET = "8f742231b10e8888abcd99yyyzzz85a5";
    private static final String BODY = "token=xyzz0WbapA4vBCDEFasx0q6G&team_id=T1DC2JH3J&team_domain=testteamnow"
            + "&channel_id=G8PSS9T3V&channel_name=foobar&user_id=U2CERLKJA&user_name=roadrunner"
            + "&command=%2Fwebhook-collect&text=&response_url=https%3A%2F%2Fhooks.slack.com%2Fcommands"
            + "%2FT1DC2JH3J%2F397700885554%2F96rGlfmibIGlgcZRskXaIFfN"
            + "&trigger_id=398738663015.47445629121.803a0bc887a14d10d2c447fce8b6703c";
    private static final Instant NOW = Instant.ofEpochSecond(1531420618L);
    private static final String TIMESTAMP = "1531420618";

    @Test
    void aSignatureMadeWithTheSecretIsAccepted() {
        String signature = SlackSignature.sign(SECRET, TIMESTAMP, BODY);

        assertTrue(SlackSignature.isValid(SECRET, TIMESTAMP, signature, BODY, NOW));
    }

    @Test
    void theSignatureFollowsSlacksPublishedVersionZeroFormat() {
        assertEquals("v0=a2114d57b48eac39b9ad189dd8316235a7b4a8d21a10bd27519666489c69b503",
                SlackSignature.sign(SECRET, TIMESTAMP, BODY));
    }

    @Test
    void aBodyChangedAfterSigningIsRefused() {
        String signature = SlackSignature.sign(SECRET, TIMESTAMP, BODY);

        assertFalse(SlackSignature.isValid(SECRET, TIMESTAMP, signature, BODY + "&x=1", NOW));
    }

    @Test
    void aSignatureMadeWithAnotherSecretIsRefused() {
        String signature = SlackSignature.sign("another-secret", TIMESTAMP, BODY);

        assertFalse(SlackSignature.isValid(SECRET, TIMESTAMP, signature, BODY, NOW));
    }

    @Test
    void aTimestampOlderThanFiveMinutesIsRefusedEvenWithAValidSignature() {
        String signature = SlackSignature.sign(SECRET, TIMESTAMP, BODY);

        assertTrue(SlackSignature.isValid(SECRET, TIMESTAMP, signature, BODY, NOW.plusSeconds(299)));
        assertFalse(SlackSignature.isValid(SECRET, TIMESTAMP, signature, BODY, NOW.plusSeconds(301)));
    }

    @Test
    void aTimestampFarInTheFutureIsRefused() {
        String signature = SlackSignature.sign(SECRET, TIMESTAMP, BODY);

        assertFalse(SlackSignature.isValid(SECRET, TIMESTAMP, signature, BODY, NOW.minusSeconds(301)));
    }

    @Test
    void missingOrMalformedHeadersAreRefusedWithoutAnError() {
        String signature = SlackSignature.sign(SECRET, TIMESTAMP, BODY);

        assertFalse(SlackSignature.isValid(SECRET, null, signature, BODY, NOW));
        assertFalse(SlackSignature.isValid(SECRET, TIMESTAMP, null, BODY, NOW));
        assertFalse(SlackSignature.isValid(SECRET, "not-a-number", signature, BODY, NOW));
        assertFalse(SlackSignature.isValid(SECRET, TIMESTAMP, "v0=zz", BODY, NOW));
        assertFalse(SlackSignature.isValid(SECRET, TIMESTAMP, signature, null, NOW));
    }
}
