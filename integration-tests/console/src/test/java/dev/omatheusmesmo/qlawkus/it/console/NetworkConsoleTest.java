package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;

import java.net.URI;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.egress.EgressGate;
import dev.omatheusmesmo.qlawkus.egress.EgressRoute;
import io.quarkus.test.junit.QuarkusTest;

/** The network page while the agent only watches. */
@QuarkusTest
class NetworkConsoleTest {

    @Inject
    EgressGate gate;

    @Test
    void requiresAuthentication() {
        given().redirects().follow(false).when().get("/console/network")
                .then().statusCode(302).header("Location", endsWith("/console/login"));
    }

    @Test
    void showsAHostTheListWouldRefuseAndNothingElseOfTheAddress() {
        gate.pass(EgressRoute.WEB_FETCH, URI.create("https://watched.example/private/path?text=secret"));

        String page = ConsoleAuth.session().get("/console/network").then().statusCode(200).extract().asString();

        assertThat(page, containsString("href=\"/console/network\" aria-current=\"page\""));
        assertThat(page, containsString("Every host is let through"));
        assertThat(page, not(containsString("None of the hosts below")));
        assertThat(page, containsString("data-host=\"watched.example\" data-allowed=\"false\""));
        assertThat(page, containsString("web-fetch"));
        assertThat(page, not(containsString("private/path")));
        assertThat(page, not(containsString("secret")));
        assertThat(page, not(containsString("id=\"network-refused\"")));
    }

    @Test
    void checkAgainReturnsTheHostsAlone() {
        String fragment = ConsoleAuth.session().header("HX-Request", "true").get("/console/network")
                .then().statusCode(200).extract().asString();

        assertThat(fragment, containsString("id=\"network-reached\""));
        assertThat(fragment, not(containsString("<nav class=\"nav\"")));
    }
}
