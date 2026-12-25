package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class GoogleCallbackAddressTest {

    private static final String PATH = "/api/google/oauth/callback";

    @Test
    void parsesTheCodeAndStateOfTheAddressTheBrowserEndedOn() {
        GoogleCallbackAddress address = GoogleCallbackAddress.parse(
                "http://localhost:8742/api/google/oauth/callback?state=abc_-1&code=4%2F0AQSTgQE-x&scope=email%20profile")
                .orElseThrow();

        assertEquals(PATH, address.path());
        assertEquals("4/0AQSTgQE-x", address.code());
        assertEquals("abc_-1", address.state());
        assertNull(address.error());
        assertTrue(address.isCallbackOf(PATH));
    }

    @Test
    void anAddressOnAnotherPathIsNotACallback() {
        GoogleCallbackAddress address = GoogleCallbackAddress
                .parse("http://localhost:8742/evil?code=x&state=y").orElseThrow();

        assertFalse(address.isCallbackOf(PATH));
    }

    @Test
    void aPathThatOnlyStartsWithTheCallbackPathIsNotACallback() {
        GoogleCallbackAddress address = GoogleCallbackAddress
                .parse("http://localhost:8742/api/google/oauth/callback/../x?code=x&state=y").orElseThrow();

        assertFalse(address.isCallbackOf(PATH));
    }

    @Test
    void textThatIsNotAnHttpAddressDoesNotParse() {
        assertTrue(GoogleCallbackAddress.parse("4/0AQSTgQE-just-the-code").isEmpty());
        assertTrue(GoogleCallbackAddress.parse("javascript:alert(1)").isEmpty());
        assertTrue(GoogleCallbackAddress.parse("file:///etc/passwd?code=x").isEmpty());
        assertTrue(GoogleCallbackAddress.parse("http://").isEmpty());
        assertTrue(GoogleCallbackAddress.parse("").isEmpty());
        assertTrue(GoogleCallbackAddress.parse(null).isEmpty());
    }

    @Test
    void findsTheCallbackInsideAChatMessageWithSurroundingWords() {
        Optional<GoogleCallbackAddress> found = GoogleCallbackAddress.findIn(
                "here you go <https://agent.example.com/api/google/oauth/callback?code=c1&state=s1&scope=a> thanks",
                PATH);

        assertEquals("c1", found.orElseThrow().code());
        assertEquals("s1", found.orElseThrow().state());
    }

    @Test
    void aBareCallbackAddressWithoutAnyParameterIsJustText() {
        assertTrue(GoogleCallbackAddress.findIn("is http://localhost:8742/api/google/oauth/callback right?", PATH)
                .isEmpty());
    }

    @Test
    void anAddressWithAnErrorParameterIsACallback() {
        GoogleCallbackAddress address = GoogleCallbackAddress.findIn(
                "http://localhost:8742/api/google/oauth/callback?error=access_denied&state=s1", PATH).orElseThrow();

        assertEquals("access_denied", address.error());
    }

    @Test
    void anAddressOnAnotherPathInTheMessageIsNotClaimed() {
        assertTrue(GoogleCallbackAddress.findIn("see https://example.com/x?code=1&state=2 please", PATH).isEmpty());
    }

    @Test
    void regularChatTextIsNotClaimed() {
        assertTrue(GoogleCallbackAddress.findIn("list my emails from today", PATH).isEmpty());
        assertTrue(GoogleCallbackAddress.findIn(null, PATH).isEmpty());
    }

    @Test
    void theRedirectPathComesFromTheConfiguredRedirectUri() {
        assertEquals(PATH, GoogleCallbackAddress.pathOf("http://localhost:8742/api/google/oauth/callback"));
        assertEquals("/oauth/cb", GoogleCallbackAddress.pathOf("https://agent.example.com/oauth/cb"));
    }
}
