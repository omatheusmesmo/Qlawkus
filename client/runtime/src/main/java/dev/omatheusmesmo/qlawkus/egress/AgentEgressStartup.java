package dev.omatheusmesmo.qlawkus.egress;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import io.quarkus.restclient.config.RestClientsConfig;
import io.quarkus.runtime.StartupEvent;

/**
 * Stops the start when the list cannot be enforced as configured: an entry that is not a host, or a REST client that
 * follows redirects by itself, which no filter sees.
 */
@ApplicationScoped
class AgentEgressStartup {

    private final EgressPolicy policy;

    private final RestClientsConfig clients;

    @Inject
    AgentEgressStartup(EgressPolicy policy, RestClientsConfig clients) {
        this.policy = policy;
        this.clients = clients;
    }

    void check(@Observes StartupEvent event) {
        if (policy.enforced()) {
            follower(clients).ifPresent(key -> {
                throw new IllegalStateException("qlawkus.egress.mode=enforce cannot check where a redirect leads. Remove "
                        + key + "=true.");
            });
        }
    }

    private static Optional<String> follower(RestClientsConfig clients) {
        return Stream.concat(
                clients.followRedirects().filter(Boolean::booleanValue).map(on -> "quarkus.rest-client.follow-redirects")
                        .stream(),
                clients.clients().entrySet().stream()
                        .filter(client -> client.getValue().followRedirects().orElse(false)).map(Map.Entry::getKey)
                        .map("quarkus.rest-client.\"%s\".follow-redirects"::formatted))
                .findFirst();
    }
}
