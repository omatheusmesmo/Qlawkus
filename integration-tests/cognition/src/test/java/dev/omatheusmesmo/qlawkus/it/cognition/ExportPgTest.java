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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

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

    @Test
    void anImportBringsBackWhatWasExportedAndASecondOneChangesNothing() throws IOException {
        byte[] archive = given().auth().preemptive().basic("qlawkus", "qlawkus-test").get("/api/admin/export").asByteArray();
        clean();

        JsonNode report = load(archive);
        assertEquals(0, ExportScenario.count(report, "failedCount"), report.toString());
        ExportScenario.assertSameState(ExportScenario.read(archive), export("/api/admin/export"));

        assertEquals(0, ExportScenario.count(load(archive), "imported"));
    }

    @Test
    void aReplacementTakesBackWhatHappenedAfterTheExport() throws IOException {
        String everything = "/api/admin/export?include=conversations";
        byte[] archive = given().auth().preemptive().basic("qlawkus", "qlawkus-test").get(everything).asByteArray();
        QuarkusTransaction.requiringNew().run(scenario::goOn);

        String token = load(archive, "?mode=replace&include=conversations&dryRun=true").path("token").asString();
        JsonNode report = load(archive, "?mode=replace&include=conversations&confirm=" + token);

        assertEquals(0, ExportScenario.count(report, "failedCount"), report.toString());
        ExportScenario.assertSameState(ExportScenario.read(archive), export(everything));
    }

    private static JsonNode load(byte[] archive) {
        return load(archive, "");
    }

    private static JsonNode load(byte[] archive, String query) {
        return JsonMapper.shared().readTree(given().auth().preemptive().basic("qlawkus", "qlawkus-test")
                .contentType("application/zip").body(archive).post("/api/admin/import" + query).then().statusCode(200).extract()
                .asString());
    }

    private static Map<String, String> export(String path) throws IOException {
        return ExportScenario.read(given().auth().preemptive().basic("qlawkus", "qlawkus-test").get(path)
                .then().statusCode(200).contentType("application/zip").extract().asByteArray());
    }
}
