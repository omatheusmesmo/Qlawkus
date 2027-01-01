package dev.omatheusmesmo.qlawkus.triggers;

import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.ACCEPTED;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.UNAUTHORIZED;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class TriggerAuthTest {

    private static final String SECRET = "example-trigger-secret";
    private static final byte[] BODY = "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void aMissingCredentialIsRefused() {
        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.BEARER, SECRET, null, null));
        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.HMAC, SECRET, null, null));
    }

    @Test
    void aWrongBearerTokenIsRefused() {
        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.BEARER, SECRET, "Bearer other-secret", null));
    }

    @Test
    void aMalformedCredentialIsRefused() {
        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.BEARER, SECRET, SECRET, null));
        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.BEARER, SECRET, "Basic " + SECRET, null));
        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.HMAC, SECRET, null, "not-a-signature"));
        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.HMAC, SECRET, null, "sha256=zz"));
    }

    @Test
    void aSignatureOverADifferentBodyIsRefused() {
        String signature = TriggerAuth.sign(SECRET, "other-body".getBytes(StandardCharsets.UTF_8));

        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.HMAC, SECRET, null, signature));
    }

    @Test
    void theRightBearerTokenAndTheRightSignatureAreAccepted() {
        assertEquals(ACCEPTED, decide(TriggerAuthMode.BEARER, SECRET, "Bearer " + SECRET, null));
        assertEquals(ACCEPTED, decide(TriggerAuthMode.BEARER, SECRET, "bearer " + SECRET, null));
        assertEquals(ACCEPTED, decide(TriggerAuthMode.HMAC, SECRET, null, TriggerAuth.sign(SECRET, BODY)));
    }

    @Test
    void onlyTheCredentialOfTheModeCounts() {
        String signature = TriggerAuth.sign(SECRET, BODY);

        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.BEARER, SECRET, "Bearer other-secret", signature));
        assertEquals(UNAUTHORIZED, decide(TriggerAuthMode.HMAC, SECRET, "Bearer " + SECRET, "sha256=zz"));
    }

    @Test
    void theSignatureIsTheOneGithubSends() {
        assertEquals("sha256=5aca35d40e9b235f429272ef69059723cc828a0b023c2156e97572769e83a035",
                TriggerAuth.sign(SECRET, BODY));
    }

    @Test
    void aTriggerWithoutASecretRefusesEveryCredential() {
        assertEquals(UNAUTHORIZED, TriggerAuth.decide(TriggerAuthMode.BEARER, null, "Bearer " + SECRET, null, BODY));
        assertEquals(UNAUTHORIZED,
                TriggerAuth.decide(TriggerAuthMode.HMAC, "  ", null, TriggerAuth.sign(SECRET, BODY), BODY));
    }

    private static TriggerDecision decide(TriggerAuthMode mode, String secret, String authorization, String signature) {
        return TriggerAuth.decide(mode, secret, authorization, signature, BODY);
    }
}
