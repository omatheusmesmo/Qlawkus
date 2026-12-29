package dev.omatheusmesmo.qlawkus.tools.skillhub;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.egress.AgentEgressConfig;
import dev.omatheusmesmo.qlawkus.egress.EgressGate;
import dev.omatheusmesmo.qlawkus.egress.EgressLedger;
import dev.omatheusmesmo.qlawkus.egress.EgressPolicy;
import dev.omatheusmesmo.qlawkus.egress.EgressRefusedException;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * The outbound guard every skill-hub request passes through: https only, no credentials, and no
 * loopback, link-local, private, carrier-grade NAT or multicast target. Literal IP addresses are used
 * throughout, so nothing here depends on DNS.
 */
class OutboundPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "127.0.0.1", "[::1]", "10.1.2.3", "169.254.169.254", "100.64.1.1", "198.18.0.1", "240.0.0.1",
            "[64:ff9b::a00:5]", "[2002:a00:5::]", "[64:ff9b::e000:1]" })
    void loopbackPrivateAndReservedAddressesAreRefused(String host) {
        assertThrows(IllegalArgumentException.class,
                () -> new OutboundPolicy().check(URI.create("https://" + host + "/SKILL.md")), host);
    }

    @ParameterizedTest
    @ValueSource(strings = { "8.8.8.8", "1.1.1.1", "[2606:4700:4700::1111]" })
    void publicAddressesAreAllowed(String host) {
        assertDoesNotThrow(() -> new OutboundPolicy().check(URI.create("https://" + host + "/SKILL.md")), host);
    }

    @Test
    void aHostOffTheListIsRefusedBeforeItsNameIsLookedUp() {
        AgentEgressConfig config = new SmallRyeConfigBuilder().withMapping(AgentEgressConfig.class)
                .withDefaultValue("qlawkus.egress.mode", "enforce").build().getConfigMapping(AgentEgressConfig.class);
        OutboundPolicy policy = new OutboundPolicy(new EgressGate(new EgressPolicy(config, List.of()),
                new EgressLedger(config, AgentMeters.disabled())));

        assertThrows(EgressRefusedException.class, () -> policy.check(URI.create("https://no-such-name.invalid/SKILL.md")));
    }

    @Test
    void anHttpsPublicUrlPasses() {
        assertDoesNotThrow(() -> new OutboundPolicy().check(URI.create("https://8.8.8.8/SKILL.md")));
    }

    @Test
    void aLoopbackHttpsLiteralIsRefusedWithTheReason() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new OutboundPolicy().check(URI.create("https://127.0.0.1/SKILL.md")));

        assertTrue(refused.getMessage().contains("private or loopback"), refused.getMessage());
    }

    @Test
    void localhostResolvingToLoopbackIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new OutboundPolicy().check(URI.create("https://localhost/SKILL.md")));
    }

    @Test
    void plainHttpIsRefusedUnderTheDefaultPolicy() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new OutboundPolicy().check(URI.create("http://8.8.8.8/SKILL.md")));

        assertTrue(refused.getMessage().contains("https"), refused.getMessage());
    }

    @Test
    void aUrlWithCredentialsIsRefusedWithoutEchoingThem() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new OutboundPolicy().check(URI.create("https://owner:hunter2@8.8.8.8/SKILL.md")));

        assertFalse(refused.getMessage().contains("hunter2"), refused.getMessage());
    }

    @Test
    void theTestingPolicyAllowsLoopbackAndHttpButStillRefusesPrivateTargets() {
        OutboundPolicy testing = new OutboundPolicy(false, true);

        assertDoesNotThrow(() -> testing.check(URI.create("http://127.0.0.1:8080/SKILL.md")));
        assertThrows(IllegalArgumentException.class,
                () -> testing.check(URI.create("http://10.0.0.5/SKILL.md")));
    }
}
