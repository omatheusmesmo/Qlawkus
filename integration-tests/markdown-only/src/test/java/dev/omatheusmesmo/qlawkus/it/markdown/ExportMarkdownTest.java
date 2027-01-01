package dev.omatheusmesmo.qlawkus.it.markdown;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.export.ExportPart;
import dev.omatheusmesmo.qlawkus.export.ExportSink;
import dev.omatheusmesmo.qlawkus.export.ImportService;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.testing.ExportScenario;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@QuarkusTest
@ConnectWireMock
class ExportMarkdownTest {

    private static final String SECRET = "s3cr3t-from-keystore";
    private static final String PATH = "/api/admin/export";
    private static final String IMPORT = "/api/admin/import";
    private static final String PASSPHRASE = "example passphrase";
    private static final String CREW_CHAT = ConversationId.crew("0123456789abcdef", "example");

    WireMock wiremock;

    @Inject
    SkillStore skills;

    @Inject
    AgentConfig config;

    @Inject
    WorkingMemoryStore messages;

    @Inject
    SessionStore sessions;

    private final ExportScenario scenario = new ExportScenario();

    @BeforeEach
    void seed() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        scenario.seed(SECRET);
        skills.saveScripts(ExportScenario.SKILL, Map.of("run.sh", bytes("echo " + SECRET), "logo.bin", binary("clean"),
                "store.bin", binary(SECRET)), "the owner");
        skills.recordOrigin(ExportScenario.SKILL, new SkillOrigin("the owner", null, 1_000));
        messages.updateMessages(CREW_CHAT, List.of(UserMessage.from("A question to a worker")));
        sessions.save(sessions.find(CREW_CHAT).orElseThrow());
    }

    @AfterEach
    void clean() {
        scenario.clean();
        messages.deleteMessages(CREW_CHAT);
        sessions.forgetRecorded(CREW_CHAT);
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
    void anImportBringsBackWhatWasExportedAndASecondOneChangesNothing() throws IOException {
        byte[] archive = asOwner().get(PATH).asByteArray();
        Map<String, String> exported = ExportScenario.read(archive);
        scenario.clean();

        JsonNode trial = load(archive, "?dryRun=true", 200);
        assertTrue(trial.path("dryRun").asBoolean());
        assertTrue(skills.get(ExportScenario.SKILL).isEmpty());

        JsonNode report = load(archive, "", 200);
        assertEquals(ExportScenario.count(trial, "imported"), ExportScenario.count(report, "imported"));
        assertEquals(0, ExportScenario.count(report, "failedCount"), report.toString());
        assertEquals(List.of("settings"), ExportScenario.texts(report.path("notAsked")));
        assertEquals(List.of(), ExportScenario.texts(report.path("ignored")));
        assertTrue(ExportScenario.texts(report.path("masked")).contains("facts/facts.jsonl"));
        ExportScenario.assertSameState(exported, export(PATH));
        assertEquals(Set.of("scripts/run.sh", "scripts/logo.bin"),
                skills.installedFiles(ExportScenario.SKILL).keySet());

        assertEquals(0, ExportScenario.count(load(archive, "", 200), "imported"));
    }

    @Test
    void aReplacementTakesBackWhatHappenedAfterTheExportAndKeepsItInAFile() throws IOException {
        byte[] archive = asOwner().get(PATH + "?include=conversations").asByteArray();
        scenario.goOn();

        load(archive, "?mode=replace&include=conversations", 400);
        String token = load(archive, "?mode=replace&include=conversations&dryRun=true", 200).path("token").asString();
        assertFalse(token.isEmpty());
        JsonNode report = load(archive, "?mode=replace&include=conversations&confirm=" + token, 200);

        assertEquals(0, ExportScenario.count(report, "failedCount"), report.toString());
        ExportScenario.assertSameState(ExportScenario.read(archive), export(PATH + "?include=conversations"));
        String before = String.join("", ExportScenario.read(Files.readAllBytes(Path.of(report.path("backup").asString())))
                .values());
        for (String later : List.of("Another Name", "Something learned later", "export-later", "Another day.",
                "A later question")) {
            assertTrue(before.contains(later), later);
        }
    }

    @Test
    void theSettingsComeOnlyWhenAskedForAndNeverTheOnesThatGuardTheAgent() throws IOException {
        byte[] archive = ExportScenario.write(Map.of("settings/runtime.json",
                "{\"qlawkus.approval.tools\":\"\",\"qlawkus.memory-curation.enabled\":\"true\"}"));

        JsonNode report = load(archive, "?include=settings&dryRun=true", 200);

        assertEquals(1, ExportScenario.count(report, "imported"), report.toString());
        assertTrue(report.toString().contains("qlawkus.approval.tools"));
        assertEquals(0, ExportScenario.count(load(archive, "?dryRun=true", 200), "imported"));
        load(archive, "?include=vectors", 400);
        load(archive, "?mode=merge", 400);
    }

    @Test
    void whatIsNotAnArchiveIsRefusedAndOnlyTheOwnerImports() {
        assertTrue(load(bytes("hello"), "", 400).path("error").asString().contains("not a zip archive"));
        given().contentType("application/zip").body(bytes("hello")).post(IMPORT).then().statusCode(401);
    }

    private static JsonNode load(byte[] archive, String query, int status) {
        return JsonMapper.shared().readTree(asOwner().contentType("application/zip").body(archive).post(IMPORT + query)
                .then().statusCode(status).extract().asString());
    }

    @Test
    void anArchiveWithAPassphraseShowsNothingAndComesBackOnlyWithIt() throws IOException {
        Response response = asOwner().formParam("passphrase", PASSPHRASE).formParam("include", "conversations").post(PATH);
        response.then().statusCode(200).header("Cache-Control", "no-store");
        assertTrue(response.header("Content-Disposition").matches("attachment; filename=\"qlawkus-[0-9-]{10}\\.zip\\.age\""));
        byte[] archive = response.asByteArray();
        String bytes = new String(archive, StandardCharsets.ISO_8859_1);
        assertTrue(bytes.startsWith("age-encryption.org/v1\n"));
        assertFalse(bytes.contains("manifest.json"));
        assertFalse(bytes.contains("facts/"));
        scenario.clean();
        List<Path> before = importFiles();

        String refused = loadEncrypted(archive, "not the passphrase", "", 400).path("error").asString();
        assertTrue(refused.startsWith("The passphrase is wrong"), refused);
        assertFalse(refused.contains("not the passphrase"));
        byte[] changed = archive.clone();
        changed[changed.length - 1] ^= 1;
        assertEquals(refused, loadEncrypted(changed, PASSPHRASE, "", 400).path("error").asString());
        assertTrue(skills.get(ExportScenario.SKILL).isEmpty(), "nothing was written");
        assertTrue(load(archive, "", 400).path("error").asString().contains("encrypted"));

        JsonNode trial = loadEncrypted(archive, PASSPHRASE, "?include=conversations&dryRun=true", 200);
        JsonNode report = loadEncrypted(archive, PASSPHRASE, "?include=conversations", 200);

        assertEquals(ExportScenario.count(trial, "imported"), ExportScenario.count(report, "imported"));
        assertFalse(skills.get(ExportScenario.SKILL).isEmpty());
        assertEquals(before, importFiles(), "no decrypted file stays");
    }

    private List<Path> importFiles() throws IOException {
        Path directory = Path.of(config.state().root(), ImportService.DIRECTORY);
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.sorted().toList();
        }
    }

    @Test
    void aReplacementFromAnEncryptedArchiveIsConfirmedAsAPlainOne() {
        byte[] archive = asOwner().formParam("passphrase", PASSPHRASE).post(PATH).asByteArray();

        String token = loadEncrypted(archive, PASSPHRASE, "?mode=replace&dryRun=true", 200).path("token").asString();

        JsonNode report = loadEncrypted(archive, PASSPHRASE, "?mode=replace&confirm=" + token, 200);
        assertTrue(report.path("backup").asString().endsWith(".zip"), report.toString());
    }

    @Test
    void anEmptyPassphraseGivesAPlainArchiveAndAPlainOneTakesNone() throws IOException {
        Response response = asOwner().formParam("passphrase", "").post(PATH);

        assertTrue(response.header("Content-Disposition").endsWith(".zip\""));
        byte[] archive = response.asByteArray();
        assertTrue(ExportScenario.read(archive).containsKey(ExportScenario.MANIFEST));
        loadEncrypted(archive, "", "?dryRun=true", 200);
        assertTrue(loadEncrypted(archive, PASSPHRASE, "", 400).path("error").asString().startsWith("The passphrase is wrong"));
        given().formParam("passphrase", PASSPHRASE).post(PATH).then().statusCode(401);
    }

    private static JsonNode loadEncrypted(byte[] archive, String passphrase, String query, int status) {
        return JsonMapper.shared().readTree(asOwner().multiPart("archive", "archive.zip.age", archive)
                .multiPart("passphrase", passphrase).post(IMPORT + query).then().statusCode(status).extract().asString());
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
