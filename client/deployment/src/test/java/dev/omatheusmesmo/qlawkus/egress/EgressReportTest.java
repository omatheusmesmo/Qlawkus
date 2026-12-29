package dev.omatheusmesmo.qlawkus.egress;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.QueryParam;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpMethod;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.langchain4j.jaxrsclient.JaxRsHttpClientBuilder;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder;
import io.quarkus.test.junit.QuarkusTest;

/** What the owner sees about the hosts the agent itself reaches. */
@QuarkusTest
@ConnectWireMock
class EgressReportTest {

    /** A port nothing listens on: a request that fails to connect was still about to leave. */
    private static final int CLOSED_PORT = 1;

    WireMock wiremock;

    @Inject
    ChatModel model;

    @Inject
    EgressLedger ledger;

    @ConfigProperty(name = "quarkus.wiremock.devservices.port")
    int provider;

    @Path("/private-path")
    interface AnyClient {

        @GET
        String get(@QueryParam("text") String text);
    }

    @Test
    void aModelCallIsListed() {
        QlawkusWireMockStubs.registerOllamaStubs(wiremock);
        long before = requestsTo(provider);

        model.chat("ping");

        assertTrue(requestsTo(provider) > before, "a call to the model provider must be listed");
    }

    @Test
    void aClientOfLangChain4jIsListedOncePerRequest() {
        HttpClient client = new JaxRsHttpClientBuilder().build();
        long before = requestsTo(CLOSED_PORT);

        assertThrows(RuntimeException.class, () -> client.execute(HttpRequest.builder().method(HttpMethod.GET)
                .url("http://127.0.0.1:" + CLOSED_PORT + "/search").build()));

        assertEquals(before + 1, requestsTo(CLOSED_PORT));
    }

    @Test
    void aClientBuiltInCodeIsListedOncePerRequestByHostAlone() {
        AnyClient client = QuarkusRestClientBuilder.newBuilder()
                .baseUri(URI.create("http://127.0.0.1:" + CLOSED_PORT)).build(AnyClient.class);
        long before = requestsTo(CLOSED_PORT);

        assertThrows(ProcessingException.class, () -> client.get("private-text"));

        assertEquals(before + 1, requestsTo(CLOSED_PORT));
        given().auth().basic("qlawkus", "qlawkus-test").when().get("/api/admin/egress").then().statusCode(200)
                .body("mode", equalTo("REPORT"))
                .body("since", notNullValue())
                .body("unlisted", equalTo(0))
                .body("destinations.findAll { it.port == " + CLOSED_PORT + " }.host", hasItem("127.0.0.1"))
                .body("destinations.findAll { it.port == " + CLOSED_PORT + " }.route", hasItem("rest-client"))
                .body(not(containsString("private")));
    }

    @Test
    void anonymousCallersAreRefused() {
        given().when().get("/api/admin/egress").then().statusCode(401);
    }

    private long requestsTo(int port) {
        return ledger.destinations().stream().filter(seen -> seen.port() == port)
                .mapToLong(EgressLedger.Destination::requests).sum();
    }
}
