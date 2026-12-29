package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.egress.EgressGate;
import dev.omatheusmesmo.qlawkus.egress.EgressRefusedException;
import dev.omatheusmesmo.qlawkus.egress.EgressRoute;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** The network page while the list of hosts applies. */
@QuarkusTest
@TestProfile(NetworkConsoleEnforcedTest.Enforced.class)
class NetworkConsoleEnforcedTest {

    @Inject
    EgressGate gate;

    @Test
    void separatesTheHostsItReachedFromTheOnesItWasKeptFrom() {
        gate.pass(EgressRoute.WEB_FETCH, URI.create("http://listed.example:8080/page"));
        URI unlisted = URI.create("https://unlisted.example/page");
        assertThrows(EgressRefusedException.class, () -> gate.pass(EgressRoute.WEB_FETCH, unlisted));

        String page = ConsoleAuth.session().get("/console/network").then().statusCode(200).extract().asString();

        assertThat(page, containsString("Only the hosts you listed"));
        String refused = page.substring(page.indexOf("id=\"network-refused\""), page.indexOf("id=\"network-reached\""));
        String reached = page.substring(page.indexOf("id=\"network-reached\""));
        assertThat(refused, containsString("data-host=\"unlisted.example\" data-allowed=\"false\""));
        assertThat(reached, containsString("data-host=\"listed.example:8080\" data-allowed=\"true\""));
        assertThat(reached, not(containsString("unlisted.example")));
    }

    public static class Enforced implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.egress.mode", "enforce", "qlawkus.egress.allow", "listed.example:8080");
        }
    }
}
