package dev.omatheusmesmo.qlawkus.it.cognition;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.testing.ExportScenario;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;

/** With the state in Postgres the archive is the same one that files give. */
@QuarkusTest
@ConnectWireMock
class ExportPgTest {

    private static final String SECRET = "test-key";

    WireMock wiremock;

    private final ExportScenario scenario = new ExportScenario();

    @BeforeEach
    void seed() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        QuarkusTransaction.requiringNew().run(() -> scenario.seed(SECRET));
    }

    @AfterEach
    void clean() {
        QuarkusTransaction.requiringNew().run(scenario::clean);
    }

    @Test
    void holdsTheStateWithoutSecretsAndVectors() throws IOException {
        Map<String, String> entries = export("/api/admin/export");

        ExportScenario.assertHoldsTheState(entries, SECRET);
        ExportScenario.assertHoldsNoConversation(entries);
        assertEquals("pgvector", ExportScenario.json(entries, ExportScenario.MANIFEST).path("backend").asString());
    }

    @Test
    void holdsTheConversationsWhenAskedFor() throws IOException {
        Map<String, String> entries = export("/api/admin/export?include=conversations");

        ExportScenario.assertHoldsTheState(entries, SECRET);
        ExportScenario.assertHoldsTheConversation(entries);
    }

    private static Map<String, String> export(String path) throws IOException {
        return ExportScenario.read(given().auth().preemptive().basic("qlawkus", "qlawkus-test").get(path)
                .then().statusCode(200).contentType("application/zip").extract().asByteArray());
    }
}
