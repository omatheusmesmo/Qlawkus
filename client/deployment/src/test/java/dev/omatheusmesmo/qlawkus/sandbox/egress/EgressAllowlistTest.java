package dev.omatheusmesmo.qlawkus.sandbox.egress;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EgressAllowlistTest {

    private final EgressAllowlist list = EgressAllowlist.of("a.key",
            List.of("github.com", "*.example.com", "Git.Example.org:8443"));

    @ParameterizedTest
    @ValueSource(strings = { "github.com", "GitHub.com", "github.com.", "a.example.com", "a.b.example.com" })
    void aListedHostIsReachedOnTheWebPorts(String host) {
        assertTrue(list.allows(host, 443));
        assertTrue(list.allows(host, 80));
        assertFalse(list.allows(host, 22));
    }

    @ParameterizedTest
    @ValueSource(strings = { "evilgithub.com", "github.com.evil.test", "api.github.com", "example.com", "badexample.com",
            "example.org", "10.0.0.1", "::1", "", ".", "github.com:443", "github.com/", "github.com\u0000.evil.test" })
    void anythingElseIsNot(String host) {
        assertFalse(list.allows(host, 443));
    }

    @Test
    void anEntryWithAPortStandsForThatPortAlone() {
        assertTrue(list.allows("git.example.org", 8443));
        assertFalse(list.allows("git.example.org", 443));
    }

    @ParameterizedTest
    @ValueSource(strings = { "*", "*.com", "com", "10.0.0.1", "*.0.0.1", "[::1]", "::1", "https://github.com", "a b.com",
            "github.com:0", "github.com:70000", "github.com/path", "*.*.com", "", "a..com", "example.0x7f", "-a.com", "a-.com",
            ".com", "*.127.1" })
    void anEntryThatIsNotAHostIsRefused(String entry) {
        assertThrows(IllegalArgumentException.class, () -> EgressAllowlist.of("a.key", List.of(entry)), entry);
    }
}
