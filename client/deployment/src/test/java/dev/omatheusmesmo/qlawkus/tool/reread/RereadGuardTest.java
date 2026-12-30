package dev.omatheusmesmo.qlawkus.tool.reread;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentStream;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.TurnContextChatMemory;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * A repeated read answers with a pointer only while the model can still see the earlier text: the real tool chain, the
 * real chat memory and the owner compaction profile, with a context window small enough for a few reads to compact it.
 */
@QuarkusTest
@TestProfile(RereadGuardTest.SmallWindow.class)
@ConnectWireMock
class RereadGuardTest {

    private static final String TS = "2026-04-25T00:00:00Z";
    private static final String MODEL = "gemma4:e2b";
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    public static class SmallWindow implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "quarkus.langchain4j.compaction.profiles.\"owner\".budget.context-window", "20000",
                    "qlawkus.agent.semantic-extractor.enabled", "false",
                    "qlawkus.skills.extractor.enabled", "false",
                    "qlawkus.agent.transcript-archive.enabled", "false");
        }
    }

    enum TurnPath {
        SYNC,
        STREAMED
    }

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    AgentStream stream;

    @Inject
    QlawToolProvider tools;

    @Inject
    ChatMemoryProvider memories;

    @Inject
    WorkspaceConfinement workspace;

    @Inject
    TaskLedgers ledgers;

    private final List<Path> files = new ArrayList<>();

    @BeforeEach
    void resetWireMock() {
        wiremock.resetMappings();
        wiremock.resetRequests();
    }

    @AfterEach
    void deleteFiles() throws Exception {
        for (Path file : files) {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void anUnchangedFileStillInTheContextIsAnsweredWithAPointer() throws Exception {
        String path = file(body("alpha", 200));
        ScriptedReads reads = conversation();

        assertTrue(reads.read(path).contains("alpha row 199"));
        String second = reads.read(path);
        String third = reads.read(path);

        assertPointer(second);
        assertPointer(third);
        assertEquals(1, occurrences(reads.context(), "alpha row 199"), reads.context());
    }

    @Test
    void aChangeThatKeepsTheSizeAndTheModificationTimeReturnsTheNewText() throws Exception {
        String path = file(body("alpha", 200));
        Path file = files.getLast();
        FileTime modified = Files.getLastModifiedTime(file);
        ScriptedReads reads = conversation();
        reads.read(path);

        Files.writeString(file, body("omega", 200));
        Files.setLastModifiedTime(file, modified);

        assertTrue(reads.read(path).contains("omega row 199"));
        assertPointer(reads.read(path));

        Files.writeString(file, body("alpha", 200));
        assertPointer(reads.read(path));
    }

    @Test
    void aPartialReadNeverHidesAnotherRangeOrTheWholeFile() throws Exception {
        String path = file(body("alpha", 200));
        ScriptedReads reads = conversation();

        assertTrue(reads.read(path, 1, 50).contains("alpha row 049"));
        assertTrue(reads.read(path, 51, 50).contains("alpha row 099"));
        assertTrue(reads.read(path).contains("alpha row 199"));
        assertTrue(reads.read(path, 1, 60).contains("alpha row 059"));
        assertPointer(reads.read(path, 1, 50));
    }

    @Test
    void theSameTextUnderAnotherPathIsReturnedWhole() throws Exception {
        String first = file(body("alpha", 200));
        String copy = file(body("alpha", 200));
        ScriptedReads reads = conversation();
        reads.read(first);

        assertTrue(reads.read(copy).contains("alpha row 199"));
    }

    @Test
    void forceAndAFailedReadAreNeverPointers() throws Exception {
        String path = file(body("alpha", 200));
        ScriptedReads reads = conversation();
        reads.read(path);

        assertTrue(reads.call("{\"path\":\"" + path + "\",\"force\":true}").contains("alpha row 199"));

        String missing = "target/" + "missing-".repeat(60) + UUID.randomUUID() + ".txt";
        assertFalse(reads.read(missing).contains(ScriptedReads.POINTER));
        assertFalse(reads.read(missing).contains(ScriptedReads.POINTER));
    }

    @Test
    void aReadThatCompactionDroppedIsReturnedWhole() throws Exception {
        String path = file(body("alpha", 200));
        ScriptedReads reads = conversation();
        reads.read(path);
        fillUntilGone(reads, "alpha row 199");

        assertTrue(reads.read(path).contains("alpha row 199"));
        assertPointer(reads.read(path));
    }

    @Test
    void aPointerNeverOutlivesTheTextItPointsTo() throws Exception {
        String path = file(body("alpha", 200));
        ScriptedReads reads = conversation();
        reads.read(path);
        String context = reads.context();
        for (int i = 0; i < 40 && context.contains("alpha row 199"); i++) {
            assertPointer(reads.read(path));
            reads.otherTool("filler " + i + " " + body("noise" + i, 100));
            context = reads.context();
        }

        assertFalse(context.contains("alpha row 199"), "the script never compacted the read away");
        assertFalse(context.contains(ScriptedReads.POINTER), context);
        assertTrue(context.contains(ScriptedReads.GONE), context);
        assertTrue(reads.read(path).contains("alpha row 199"));
    }

    @Test
    void anotherConversationAndAClearedOneGetTheText() throws Exception {
        String path = file(body("alpha", 200));
        ScriptedReads reads = conversation();
        reads.read(path);
        assertPointer(reads.read(path));

        assertTrue(conversation().read(path).contains("alpha row 199"));

        ((TurnContextChatMemory) reads.memory()).delegate().clear();
        assertTrue(reads.read(path).contains("alpha row 199"));
    }

    @ParameterizedTest
    @EnumSource(TurnPath.class)
    void theAgentLoopSendsTheTextOnceAndThePointerAfterIt(TurnPath turn) throws Exception {
        String path = file(body("alpha", 200));
        String token = UUID.randomUUID().toString();

        List<LoggedRequest> requests = play(turn, token, List.of(path, path));

        String last = requests.getLast().getBodyAsString();
        assertEquals(1, occurrences(last, "alpha row 199"), last);
        assertEquals(1, occurrences(last, ScriptedReads.POINTER), last);
        assertTrue(toolText(requests.get(1), 0).contains(TurnContextChatMemory.OPEN), "the read was the last message");
        assertEquals(toolText(requests.get(1), 0).split("\n\n" + TurnContextChatMemory.OPEN)[0],
                toolText(requests.get(2), 0),
                "the text the provider cached is sent again unchanged");
    }

    @ParameterizedTest
    @EnumSource(TurnPath.class)
    void theLedgerShowsTheSameHashAfterAPointerAsAfterTheText(TurnPath turn) throws Exception {
        String path = file(body("alpha", 200));
        String once = UUID.randomUUID().toString();
        String twice = UUID.randomUUID().toString();

        play(turn, once, List.of(path));
        play(turn, twice, List.of(path, path));

        assertEquals(ledgerHash(once), ledgerHash(twice));
    }

    @ParameterizedTest
    @EnumSource(TurnPath.class)
    void theAgentLoopSendsTheTextAgainOnceCompactionDroppedIt(TurnPath turn) throws Exception {
        String path = file(body("alpha", 200));
        List<String> script = new ArrayList<>(List.of(path));
        for (int i = 0; i < 8; i++) {
            script.add(file(body("other" + i, 200)));
        }
        script.add(path);
        script.add(path);

        List<LoggedRequest> requests = play(turn, UUID.randomUUID().toString(), script);

        String beforeTheReread = requests.get(script.size() - 2).getBodyAsString();
        assertFalse(beforeTheReread.contains("alpha row 199"), "the script never compacted the first read away");
        assertTrue(requests.get(script.size() - 1).getBodyAsString().contains("alpha row 199"));
        String last = requests.getLast().getBodyAsString();
        assertEquals(1, occurrences(last, "alpha row 199"), last);
        assertEquals(1, occurrences(last, ScriptedReads.POINTER), last);
    }

    private static String toolText(LoggedRequest request, int index) {
        List<String> texts = new ArrayList<>();
        for (JsonNode message : JSON.readTree(request.getBodyAsString()).path("messages")) {
            if ("tool".equals(message.path("role").asString())) {
                texts.add(message.path("content").asString());
            }
        }
        return texts.get(index);
    }

    private String ledgerHash(String token) {
        return ledgers.snapshot("reread-" + token).orElseThrow().filesRead().getFirst().hash();
    }

    private ScriptedReads conversation() {
        return new ScriptedReads(tools, memories, ScriptedReads.newConversation());
    }

    private static void fillUntilGone(ScriptedReads reads, String text) {
        for (int i = 0; i < 40 && reads.context().contains(text); i++) {
            reads.otherTool("filler " + i + " " + body("noise" + i, 200));
        }
        assertFalse(reads.context().contains(text), "the script never compacted the read away");
    }

    private List<LoggedRequest> play(TurnPath turn, String token, List<String> paths) {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.okJson(
                "{\"model\":\"x\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
                "{\"data\":[{\"embedding\":" + vector(1024)
                        + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(10)
                .willReturn(reply(TurnPath.SYNC, "\"content\":\"en\"")));
        for (int i = 0; i <= paths.size(); i++) {
            String message = i == paths.size() ? "\"content\":\"finished\""
                    : "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"readFile\",\"arguments\":{\"path\":\""
                            + paths.get(i) + "\"}}}]";
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                    .inScenario(token).whenScenarioStateIs(i == 0 ? Scenario.STARTED : "step-" + i)
                    .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(MODEL)))
                    .withRequestBody(WireMock.containing(token))
                    .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION"))
                    .willSetStateTo("step-" + (i + 1))
                    .willReturn(reply(turn, message)));
        }
        String conversation = "reread-" + token;
        String request = "Compare the files " + token;
        if (turn == TurnPath.SYNC) {
            runner.chat(conversation, request);
        } else {
            stream.stream(conversation, request).collect().asList().await().indefinitely();
        }
        List<LoggedRequest> requests = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION"))).stream()
                .filter(sent -> hasTools(sent.getBodyAsString())).toList();
        assertEquals(paths.size() + 1, requests.size(), "requests of the turn");
        return requests;
    }

    private static String vector(int size) {
        return "[" + "0.01,".repeat(size - 1) + "0.01]";
    }

    private static boolean hasTools(String body) {
        JsonNode offered = JSON.readTree(body).path("tools");
        return offered.isArray() && !offered.isEmpty();
    }

    private static ResponseDefinitionBuilder reply(TurnPath turn,
            String message) {
        String body = "{\"model\":\"" + MODEL + "\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + message + "},\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":5,\"eval_count\":3}";
        return WireMock.ok(turn == TurnPath.SYNC ? body : body + "\n").withHeader("Content-Type",
                turn == TurnPath.SYNC ? "application/json" : "application/x-ndjson");
    }

    private String file(String content) throws Exception {
        Path target = workspace.getWorkspacePath().resolve("target");
        Files.createDirectories(target);
        Path file = Files.createTempFile(target, "reread-", ".txt");
        files.add(file);
        Files.writeString(file, content);
        return workspace.getWorkspacePath().relativize(file).toString();
    }

    static String body(String name, int rows) {
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < rows; row++) {
            text.append("%s row %03d: a line of the file under test\n".formatted(name, row));
        }
        return text.toString();
    }

    private static void assertPointer(String answer) {
        assertTrue(answer.contains(ScriptedReads.POINTER), answer);
        assertFalse(answer.contains(" row "), answer);
    }

    private static int occurrences(String text, String part) {
        return text.split(part, -1).length - 1;
    }
}
