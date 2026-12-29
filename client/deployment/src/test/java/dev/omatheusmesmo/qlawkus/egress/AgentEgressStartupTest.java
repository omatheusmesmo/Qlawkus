package dev.omatheusmesmo.qlawkus.egress;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.egress.AgentEgressConfig.Mode;
import io.quarkus.restclient.config.RestClientsConfig;
import io.quarkus.restclient.config.RestClientsConfig.RestClientConfig;
import io.quarkus.runtime.StartupEvent;

/** No filter sees a redirect that a client follows by itself, so the list cannot hold with one. */
class AgentEgressStartupTest {

    @Test
    void aClientThatFollowsRedirectsStopsTheStartAndIsNamed() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> start(Mode.ENFORCE, Optional.empty(), Optional.of(true)));

        assertTrue(refused.getMessage().contains("quarkus.rest-client.\"some-client\".follow-redirects"),
                refused.getMessage());
    }

    @Test
    void soDoesTheSettingForAllClients() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> start(Mode.ENFORCE, Optional.of(true), Optional.empty()));

        assertTrue(refused.getMessage().contains("quarkus.rest-client.follow-redirects"), refused.getMessage());
    }

    @Test
    void anythingElseStarts() {
        assertDoesNotThrow(() -> start(Mode.ENFORCE, Optional.of(false), Optional.of(false)));
        assertDoesNotThrow(() -> start(Mode.ENFORCE, Optional.empty(), Optional.empty()));
        assertDoesNotThrow(() -> start(Mode.REPORT, Optional.of(true), Optional.of(true)));
    }

    private static void start(Mode mode, Optional<Boolean> all, Optional<Boolean> one) {
        RestClientConfig client = mock(RestClientConfig.class);
        when(client.followRedirects()).thenReturn(one);
        RestClientsConfig clients = mock(RestClientsConfig.class);
        when(clients.followRedirects()).thenReturn(all);
        when(clients.clients()).thenReturn(Map.of("some-client", client));
        EgressPolicy policy = new EgressPolicy(EgressGateTest.config(mode), List.<EgressEndpoints> of());

        new AgentEgressStartup(policy, clients).check(new StartupEvent());
    }
}
