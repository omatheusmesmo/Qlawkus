package dev.omatheusmesmo.qlawkus.egress;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.Map;

import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpMethod;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.langchain4j.jaxrsclient.JaxRsHttpClientBuilder;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder;
import io.quarkus.rest.client.reactive.Url;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** The agent keeps working with the list enforced and nothing on it, and reaches no other host. */
@QuarkusTest
@ConnectWireMock
@TestProfile(EgressEnforcedTest.Enforced.class)
class EgressEnforcedTest {

    /** No such port is part of the configuration, and nothing listens on it. */
    private static final int CLOSED_PORT = 1;

    private static final int FIXED_PORT = 2;

    private static final int CONFIGURED_PORT = 3;

    private static final int PLACEHOLDER_PORT = 4;

    WireMock wiremock;

    @ConfigProperty(name = "quarkus.wiremock.devservices.port")
    int provider;

    @Inject
    ChatModel chat;

    @Inject
    EmbeddingModel embeddings;

    @Inject
    EgressLedger ledger;

    @Inject
    @Any
    Instance<EgressEndpoints> own;

    @RestClient
    FixedClient fixed;

    @RestClient
    ConfiguredClient configured;

    @RestClient
    PlaceholderClient placeholder;

    public static class Enforced implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.egress.mode", "enforce",
                    "quarkus.rest-client.egress-configured.url", "http://127.0.0.1:" + CONFIGURED_PORT);
        }
    }

    @RegisterRestClient(baseUri = "http://127.0.0.1:" + FIXED_PORT)
    public interface FixedClient {

        @GET
        String get();
    }

    @RegisterRestClient(baseUri = "http://127.0.0.1:" + CLOSED_PORT, configKey = "egress-configured")
    public interface ConfiguredClient {

        @GET
        String get();
    }

    /** What {@link PlaceholderClient} inherits. */
    public interface AnyAddress {

        @GET
        @Path("/any")
        String get(@Url String address);
    }

    /** The caller chooses the address, so the one of the interface only fills a required value. */
    @RegisterRestClient(baseUri = "http://127.0.0.1:" + PLACEHOLDER_PORT)
    public interface PlaceholderClient extends AnyAddress {

        @GET
        String get();
    }

    @Path("/leave")
    interface AnyRedirect {

        @GET
        Response get();
    }

    @Path("/private-path")
    interface AnyClient {

        @GET
        String get();
    }

    @Test
    void theModelProviderNeedsNoEntry() {
        QlawkusWireMockStubs.registerOllamaStubs(wiremock);
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson("""
                {"object":"list","data":[{"object":"embedding","index":0,"embedding":[0.1,0.2,0.3]}],
                "model":"stub","usage":{"prompt_tokens":1,"total_tokens":1}}""")));

        assertFalse(chat.chat("ping").isBlank());
        assertTrue(embeddings.embed("ping").content().dimension() > 0);
    }

    @Test
    void aClientWithAnAddressOfItsOwnNeedsNoEntry() {
        assertLeft(FIXED_PORT, fixed::get);
        assertLeft(CONFIGURED_PORT, configured::get);
    }

    @Test
    void theIdentityCheckOfTheOwnerNeedsNoEntry() {
        assertTrue(own.stream().flatMap(module -> module.endpoints().stream())
                .anyMatch(URI.create("https://api.github.com")::equals));
    }

    @Test
    void aClientThatIsGivenItsAddressIsCheckedLikeAnyOther() {
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> placeholder.get("http://127.0.0.1:" + PLACEHOLDER_PORT + "/"));

        assertTrue(EgressRefusedException.in(failure).isPresent(), failure.toString());
    }

    @Test
    void aRestClientIsRefusedAndTheOwnerSeesTheHostAlone() {
        AnyClient client = QuarkusRestClientBuilder.newBuilder()
                .baseUri(URI.create("http://127.0.0.1:" + CLOSED_PORT)).build(AnyClient.class);

        RuntimeException failure = assertThrows(RuntimeException.class, client::get);

        assertTrue(EgressRefusedException.in(failure).isPresent(), failure.toString());
        given().auth().basic("qlawkus", "qlawkus-test").when().get("/api/admin/egress").then().statusCode(200)
                .body("mode", equalTo("ENFORCE"))
                .body("refused.findAll { it.port == " + CLOSED_PORT + " }.host", hasItem("127.0.0.1"))
                .body("refused.findAll { it.port == " + CLOSED_PORT + " }.allowed", hasItem(false))
                .body("destinations.findAll { it.port == " + CLOSED_PORT + " }.size()", equalTo(0))
                .body(not(containsString("private")));
    }

    @Test
    void aClientOfLangChain4jIsRefused() {
        HttpClient client = new JaxRsHttpClientBuilder().build();
        long before = refusalsOf(CLOSED_PORT);

        RuntimeException failure = assertThrows(RuntimeException.class, () -> client.execute(HttpRequest.builder()
                .method(HttpMethod.GET).url("http://127.0.0.1:" + CLOSED_PORT + "/search").build()));

        assertTrue(EgressRefusedException.in(failure).isPresent(), failure.toString());
        assertEquals(before + 1, refusalsOf(CLOSED_PORT));
    }

    /** Nothing listens on {@code port}, so the call fails, but only after the request was let through. */
    private void assertLeft(int port, Executable call) {
        RuntimeException failure = assertThrows(RuntimeException.class, call);

        assertFalse(EgressRefusedException.in(failure).isPresent(), failure.toString());
        assertTrue(ledger.destinations().stream().anyMatch(seen -> seen.port() == port), "port " + port);
    }

    @Test
    void noClientFollowsARedirectByItself() {
        wiremock.register(WireMock.get("/leave").willReturn(WireMock.temporaryRedirect("/target")));
        String address = "http://localhost:" + provider;

        AnyRedirect client = QuarkusRestClientBuilder.newBuilder().baseUri(URI.create(address)).build(AnyRedirect.class);
        assertEquals(302, client.get().getStatus());
        HttpClient langChain4j = new JaxRsHttpClientBuilder().build();
        HttpRequest request = HttpRequest.builder().method(HttpMethod.GET).url(address + "/leave").build();
        assertThrows(RuntimeException.class, () -> langChain4j.execute(request));

        wiremock.verifyThat(2, WireMock.getRequestedFor(WireMock.urlEqualTo("/leave")));
        wiremock.verifyThat(0, WireMock.getRequestedFor(WireMock.urlEqualTo("/target")));
    }

    private long refusalsOf(int port) {
        return ledger.refused().stream().filter(seen -> seen.port() == port)
                .mapToLong(EgressLedger.Destination::requests).sum();
    }
}
