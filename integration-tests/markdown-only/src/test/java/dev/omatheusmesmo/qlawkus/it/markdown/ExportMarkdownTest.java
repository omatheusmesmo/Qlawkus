package dev.omatheusmesmo.qlawkus.it.markdown;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.export.ExportPart;
import dev.omatheusmesmo.qlawkus.export.ExportSink;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.testing.ExportScenario;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import tools.jackson.databind.JsonNode;

@QuarkusTest
@ConnectWireMock
class ExportMarkdownTest {

    private static final String SECRET = "s3cr3t-from-keystore";
    private static final String PATH = "/api/admin/export";
    private static final String CREW_CHAT = "crew:export-example";

    WireMock wiremock;

    @Inject
    SkillStore skills;

    @Inject
    WorkingMemoryStore messages;

    private final ExportScenario scenario = new ExportScenario();

    @BeforeEach
    void seed() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        scenario.seed(SECRET);
        skills.saveScripts(ExportScenario.SKILL, Map.of("run.sh", bytes("echo " + SECRET), "logo.bin", binary("clean"),
                "store.bin", binary(SECRET)), "the owner");
        messages.updateMessages(CREW_CHAT, List.of(UserMessage.from("A question to a worker")));
    }

    @AfterEach
    void clean() {
        scenario.clean();
        messages.deleteMessages(CREW_CHAT);
    }

    @Test
    void holdsTheStateWithoutSecretsAndVectors() throws IOException {
        Map<String, String> entries = export(PATH);

        ExportScenario.assertHoldsTheState(entries, SECRET);
        ExportScenario.assertHoldsNoConversation(entries);
        assertEquals("override", ExportScenario.json(entries, "settings/runtime.json").path("qlawkus.rt.contested")
                .asString());
        assertTrue(ExportScenario.texts(manifest(entries).path("secretSettings")).contains("qlawkus.test.secret"));
    }

    @Test
    void aScriptWithASecretIsMaskedAndABinaryOneIsLeftOut() throws IOException {
        Map<String, String> entries = export(PATH);
        String scripts = "skills/" + ExportScenario.SKILL + "/scripts/";

        assertEquals("echo [redacted]", entries.get(scripts + "run.sh"));
        assertTrue(entries.containsKey(scripts + "logo.bin"));
        assertFalse(entries.containsKey(scripts + "store.bin"));
        assertEquals(List.of(scripts + "store.bin"), ExportScenario.texts(manifest(entries).path("leftOut")));
    }

    @Test
    void holdsTheConversationsOfTheOwnerWhenAskedFor() throws IOException {
        Map<String, String> entries = export(PATH + "?include=conversations");

        ExportScenario.assertHoldsTheConversation(entries);
        assertFalse(String.join("", entries.values()).contains("A question to a worker"));
    }

    @Test
    void isNotCached() {
        Response response = asOwner().get(PATH);

        assertEquals("no-store", response.header("Cache-Control"));
        assertTrue(response.header("Content-Disposition").matches("attachment; filename=\"qlawkus-[0-9-]{10}\\.zip\""));
    }

    @Test
    void anUnknownPartIsRefused() {
        asOwner().get(PATH + "?include=vectors").then().statusCode(400).body("error", containsString("conversations"));
    }

    @Test
    void onlyTheOwnerGetsIt() {
        given().get(PATH).then().statusCode(401);
    }

    @Test
    void aPartThatFailsNeverLooksLikeAWholeArchive() {
        asOwner().get(PATH + "?include=" + Broken.NAME).then().statusCode(500);
    }

    @ApplicationScoped
    static class Broken implements ExportPart {

        static final String NAME = "broken";

        @Override
        public String name() {
            return NAME;
        }

        @Override
        public boolean onlyWhenAsked() {
            return true;
        }

        @Override
        public void write(ExportSink sink) throws IOException {
            throw new IOException("an example failure");
        }
    }

    private static JsonNode manifest(Map<String, String> entries) {
        return ExportScenario.json(entries, ExportScenario.MANIFEST);
    }

    private static Map<String, String> export(String path) throws IOException {
        return ExportScenario.read(asOwner().get(path).then().statusCode(200).extract().asByteArray());
    }

    private static RequestSpecification asOwner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] binary(String text) {
        return ("\u00ff\u00fe" + text).getBytes(StandardCharsets.ISO_8859_1);
    }
}
