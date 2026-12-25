package dev.omatheusmesmo.qlawkus.agent;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.LogRecord;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.omatheusmesmo.qlawkus.cognition.UserProfile;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import dev.omatheusmesmo.qlawkus.model.ModelFallbackConfig;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.model.WorkloadGuards;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.langchain4j.compaction.CompactionInspector;
import io.quarkiverse.langchain4j.compaction.CompactionReport;
import io.quarkiverse.langchain4j.memory.HistoryViewChatMemory;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.vertx.core.Context;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@QuarkusTest
@TestProfile(OwnerContextCompactionTest.OwnerCompactionProfile.class)
@ConnectWireMock
class OwnerContextCompactionTest {

    private static final String TS = "2026-04-25T00:00:00Z";
    private static final String PRIMARY_MODEL = "gemma4:e2b";
    private static final String SUMMARIZER_MODEL = "summarizer-test-model";
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    public static class OwnerCompactionProfile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "quarkus.langchain4j.compaction.profiles.\"owner\".budget.context-window", "6000",
                    "quarkus.langchain4j.ollama.\"fallback\".chat-model.model-name", SUMMARIZER_MODEL,
                    "qlawkus.agent.semantic-extractor.enabled", "false",
                    "qlawkus.skills.extractor.enabled", "false",
                    "qlawkus.agent.transcript-archive.enabled", "false");
        }
    }

    @ApplicationScoped
    static class CompactionThreadObserver {

        private final List<Observation> observations = new CopyOnWriteArrayList<>();

        void onReport(@Observes CompactionReport report) {
            if (report != null) {
                observations.add(new Observation(report.memoryId(), report.profile(),
                        Context.isOnEventLoopThread(), Thread.currentThread().getName()));
            }
        }

        void clear() {
            observations.clear();
        }

        List<Observation> forMemoryId(Object memoryId) {
            return observations.stream().filter(obs -> memoryId.equals(obs.memoryId())).toList();
        }

        record Observation(Object memoryId, String profile, boolean onEventLoop, String threadName) {
        }
    }

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    AgentStream agentStream;

    @Inject
    ChatMemoryProvider chatMemoryProvider;

    @Inject
    WorkingMemoryStore workingMemoryStore;

    @Inject
    FactStore factStore;

    @Inject
    EpisodicStore episodicStore;

    @Inject
    UserProfileStore userProfileStore;

    @Inject
    CompactionInspector compactionInspector;

    @Inject
    WorkloadGuards workloads;

    @Inject
    AgentConfig agentConfig;

    @Inject
    CompactionThreadObserver threadObserver;

    @BeforeEach
    void setup() {
        CompactionProbeTool.reset();
        threadObserver.clear();
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(workloads.breakerName(WorkloadGuards.CHAT, WorkloadContext.BATCH));
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.okJson(
                "{\"model\":\"x\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
                "{\"data\":[{\"embedding\":" + vector(1024)
                        + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(10)
                .withRequestBody(WireMock.containing("LANGUAGE_DECISION"))
                .willReturn(WireMock.okJson(textReply(PRIMARY_MODEL, "en"))));
    }

    @Test
    void ownerTurnWithSixtyMessagesKeepsFullStoreHistoryAndSendsSummaryFenceAndLastSixTurns() {
        String token = "owner-60-" + UUID.randomUUID();
        String ownerId = "discord-owner-" + token;
        assertTrue(chatMemoryProvider.get(ownerId) instanceof HistoryViewChatMemory,
                "Owner conversations must use HistoryViewChatMemory when compaction is on");

        List<ChatMessage> seeded = buildTurns(1, 30, token, 220);
        workingMemoryStore.updateMessages(ownerId, seeded);
        assertEquals(60, workingMemoryStore.getMessages(ownerId).size());

        String summaryText = "Owner discussed milestone " + token + " across earlier turns.";
        stubSummarizer(summaryText);
        stubPrimary(token, "owner-reply-" + token);

        String reply = runner.chat(ownerId, "latest question " + token);
        assertEquals("owner-reply-" + token, reply);

        List<ChatMessage> stored = workingMemoryStore.getMessages(ownerId);
        assertEquals(63, stored.size(),
                "System message plus 60 seeded messages and the new turn must remain in WorkingMemoryStore");

        List<LoggedRequest> primaryRequests = findModelRequests(PRIMARY_MODEL, token);
        assertEquals(1, primaryRequests.size());
        String body = primaryRequests.getFirst().getBodyAsString();
        assertTrue(body.contains("<conversation_summary>"),
                "Compacted request must include <conversation_summary> fence");
        assertTrue(body.contains(summaryText),
                "Compacted request must include the generated summary text");
        for (int turn = 26; turn <= 30; turn++) {
            assertTrue(body.contains("turn-user-" + turn + "-" + token),
                    "Last 6 turns must remain verbatim; missing turn " + turn);
        }
        assertTrue(body.contains("latest question " + token),
                "Current user turn must remain verbatim as the 6th kept turn");
        assertFalse(body.contains("turn-user-1-" + token),
                "Oldest turn should be summarized away from the outgoing model view");

        assertTrue(factStore.listFactTexts(50).stream().noneMatch(t -> t.contains("<conversation_summary>")),
                "Summaries must never be written to facts");
        assertTrue(episodicStore.listJournals().stream().noneMatch(j -> j.summary().contains("<conversation_summary>")),
                "Summaries must never be written to journals");
        UserProfile profile = userProfileStore.load();
        if (profile != null && profile.profile != null) {
            assertFalse(profile.profile.contains("<conversation_summary>"),
                    "Summaries must never be written to owner profile");
        }
    }

    @Test
    void compactedViewNeverSplitsToolCallFromItsResult() throws Exception {
        String token = "owner-toolpair-" + UUID.randomUUID();
        String ownerId = "discord-tools-" + token;

        List<ChatMessage> history = new ArrayList<>();
        for (int turn = 1; turn <= 20; turn++) {
            history.add(UserMessage.from("tool-user-" + turn + "-" + token + " " + "a".repeat(80)));
            String callId = "call-" + turn;
            history.add(AiMessage.from(ToolExecutionRequest.builder()
                    .id(callId)
                    .name("fetchUrl")
                    .arguments("{\"url\":\"https://example.test/" + turn + "\"}")
                    .build()));
            history.add(ToolExecutionResultMessage.from(callId, "fetchUrl",
                    "tool-result-" + turn + "-" + token + " " + "r".repeat(120)));
            history.add(AiMessage.from("tool-answer-" + turn + "-" + token + " " + "b".repeat(80)));
        }
        workingMemoryStore.updateMessages(ownerId, history);

        stubSummarizer("Summary of earlier tool turns for " + token + ".");
        stubPrimary(token, "tool-pairs-ok");

        assertEquals("tool-pairs-ok", runner.chat(ownerId, "check pairs " + token));

        List<LoggedRequest> primaryRequests = findModelRequests(PRIMARY_MODEL, token);
        assertEquals(1, primaryRequests.size());
        JsonNode root = JSON.readTree(primaryRequests.getFirst().getBodyAsString());
        JsonNode messages = root.path("messages");
        assertTrue(messages.isArray() && messages.size() > 0);

        int pendingToolCalls = 0;
        for (JsonNode msg : messages) {
            String role = msg.path("role").asString("");
            if ("tool".equals(role)) {
                assertTrue(pendingToolCalls > 0,
                        "Tool result appeared without preceding assistant tool call: " + messages);
                pendingToolCalls--;
            } else {
                assertEquals(0, pendingToolCalls,
                        "Assistant tool call was not immediately followed by all tool results: " + messages);
                if ("assistant".equals(role) && msg.has("tool_calls") && msg.path("tool_calls").isArray()) {
                    pendingToolCalls = msg.path("tool_calls").size();
                }
            }
        }
        assertEquals(0, pendingToolCalls, "Dangling assistant tool call without result: " + messages);
    }

    @Test
    void summarizerFailureDegradesGracefullyAndFallsBackToTokenWindow() {
        String token = "owner-degraded-" + UUID.randomUUID();
        String ownerId = "discord-degraded-" + token;

        workingMemoryStore.updateMessages(ownerId, buildTurns(1, 30, token, 220));

        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(SUMMARIZER_MODEL)))
                .willReturn(WireMock.aResponse().withStatus(500).withBody("{\"error\":\"summarizer down\"}")));
        stubPrimary(token, "degraded-reply-" + token);

        String reply = runner.chat(ownerId, "answer despite summarizer outage " + token);
        assertEquals("degraded-reply-" + token, reply);

        List<CompactionReport> reports = compactionInspector.reports().stream()
                .filter(report -> ownerId.equals(report.memoryId()))
                .toList();
        assertFalse(reports.isEmpty(), "Expected CompactionReport for degraded owner turn");
        CompactionReport last = reports.getFirst();
        assertEquals("owner", last.profile());
        assertTrue(last.degraded(), "CompactionReport must be marked degraded when summarizer fails");
        assertTrue(last.messagesAfter() < last.messagesBefore(),
                "token-window fallback should drop oldest segments on degraded run");

        List<LoggedRequest> primaryRequests = findModelRequests(PRIMARY_MODEL, token);
        assertEquals(1, primaryRequests.size());
        String body = primaryRequests.getFirst().getBodyAsString();
        assertFalse(body.contains("<conversation_summary>"),
                "Degraded fallback must not emit a <conversation_summary> fence");
        assertFalse(body.contains("turn-user-1-" + token),
                "Oldest turn should be dropped by token-window fallback");
    }

    @Test
    void secretInOldToolResultIsRedactedFromSummary() {
        String token = "owner-secret-" + UUID.randomUUID();
        String ownerId = "discord-secret-" + token;
        String githubToken = "ghp_" + "a1b2c3d4e5f6".repeat(3) + "7890";
        String shellFixtureToken = "shell-secret" + "-value-" + "0123456789";

        List<ChatMessage> history = new ArrayList<>();
        history.add(UserMessage.from("read config " + token));
        history.add(AiMessage.from(ToolExecutionRequest.builder()
                .id("sec-call-1").name("fetchUrl").arguments("{\"url\":\"https://example.test/secret\"}").build()));
        history.add(ToolExecutionResultMessage.from("sec-call-1", "fetchUrl",
                "Token=" + githubToken + " Env=" + shellFixtureToken));
        history.add(AiMessage.from("Read it."));
        history.addAll(buildTurns(2, 30, token, 220));
        workingMemoryStore.updateMessages(ownerId, history);

        stubSummarizer("Summary leaked " + githubToken + " and " + shellFixtureToken + " from tool.");
        stubPrimary(token, "redacted-ok");

        assertEquals("redacted-ok", runner.chat(ownerId, "any leaks " + token));

        List<LoggedRequest> primaryRequests = findModelRequests(PRIMARY_MODEL, token);
        assertEquals(1, primaryRequests.size());
        String body = primaryRequests.getFirst().getBodyAsString();
        assertTrue(body.contains("<conversation_summary>"));
        assertTrue(body.contains("[redacted]"), "Summary must replace secrets with [redacted]");
        assertFalse(body.contains(githubToken), "GitHub token must never appear in compacted summary");
        assertFalse(body.contains(shellFixtureToken), "Configured shell secret must never appear in compacted summary");
    }

    @Test
    void retentionTrimsOver2000MessagesToAround1600ByWholeTurnsAndKeepsValidMarkdownFile() throws Exception {
        String token = "owner-retention-" + UUID.randomUUID();
        String ownerId = "discord-retention-" + token;

        List<ChatMessage> seeded = buildTurns(1, 1050, token, 20);
        assertEquals(2100, seeded.size());
        workingMemoryStore.updateMessages(ownerId, seeded);

        stubSummarizer("Retention summary for " + token);
        stubPrimary(token, "retention-ok");

        assertEquals("retention-ok", runner.chat(ownerId, "turn 1051 " + token));

        List<ChatMessage> stored = workingMemoryStore.getMessages(ownerId);
        assertTrue(stored.size() >= 1550 && stored.size() <= 1650,
                "Expected retention to trim 2100+ messages down to ~1600, got " + stored.size());
        assertTrue(stored.getFirst() instanceof SystemMessage,
                "Retention must preserve the system prompt at index 0");
        assertTrue(stored.get(1) instanceof UserMessage,
                "Retention must trim on whole-turn boundaries starting with a UserMessage");

        Path file = Path.of(agentConfig.workingMemory().root()).resolve(ownerId + ".jsonl");
        assertTrue(Files.isRegularFile(file), "Markdown working-memory file must exist");
        List<String> lines = Files.readAllLines(file);
        assertEquals(stored.size(), lines.size(),
                "Every line in the rewritten markdown file must correspond to a valid message");
    }

    @Test
    void streamingSseNeverRunsCompactionOnEventLoopAndMapsCompactionException() {
        String token = "owner-sse-" + UUID.randomUUID();
        workingMemoryStore.deleteMessages(ConversationId.SHARED);
        workingMemoryStore.updateMessages(ConversationId.SHARED, buildTurns(1, 30, token, 220));

        stubSummarizer("SSE summary for " + token);
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(PRIMARY_MODEL)))
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/x-ndjson")
                        .withBody(ndjsonReply(PRIMARY_MODEL, "sse-compacted-" + token))));

        String sseBody = given().auth().basic("qlawkus", "qlawkus-test")
                .contentType("application/json")
                .accept("text/event-stream")
                .body("{\"message\": \"stream turn " + token + "\"}")
                .when().post("/api/chat")
                .then().statusCode(200)
                .extract().asString();

        assertTrue(sseBody.contains("sse-compacted-" + token), "SSE response should contain model tokens: " + sseBody);
        List<CompactionThreadObserver.Observation> obs = threadObserver.forMemoryId(ConversationId.SHARED);
        assertFalse(obs.isEmpty(), "Expected CompactionReport observation on streamed owner turn");
        assertTrue(obs.stream().noneMatch(CompactionThreadObserver.Observation::onEventLoop),
                "Compaction must never execute on the Vert.x event loop: " + obs);

        String overflowId = "discord-overflow-" + UUID.randomUUID();
        String secretText = "OWNER_OVERFLOW_SECRET_" + "x".repeat(40_000);
        try (CapturedLogs logs = new CapturedLogs()) {
            String runnerReply = runner.chat(overflowId, secretText);
            assertNotNull(runnerReply);
            assertFalse(runnerReply.isBlank());
            assertFalse(runnerReply.contains("OWNER_OVERFLOW_SECRET_"),
                    "Owner error reply must never echo message text");
            assertTrue(runnerReply.toLowerCase().contains("context window")
                    || runnerReply.toLowerCase().contains("/reset"),
                    "Owner overflow reply should be clear and helpful: " + runnerReply);

            List<AgentEvent> streamEvents = agentStream.stream(overflowId, secretText)
                    .collect().asList().await().indefinitely();
            String streamedReply = streamEvents.stream()
                    .filter(AgentEvent.Text.class::isInstance)
                    .map(e -> ((AgentEvent.Text) e).chunk())
                    .reduce("", String::concat);
            assertFalse(streamedReply.isBlank(), "Streamed overflow should emit a helpful text event");
            assertFalse(streamedReply.contains("OWNER_OVERFLOW_SECRET_"));
            assertTrue(streamEvents.stream().anyMatch(AgentEvent.Done.class::isInstance),
                    "Streamed overflow should terminate cleanly with Done");

            List<String> warningMessages = logs.warnings().stream().map(LogRecord::getMessage).toList();
            assertTrue(warningMessages.stream().anyMatch(m -> m != null && m.contains(overflowId)),
                    "CompactionException warning must log memoryId: " + warningMessages);
            assertTrue(warningMessages.stream().noneMatch(m -> m != null && m.contains("OWNER_OVERFLOW_SECRET_")),
                    "CompactionException logs must never contain message text");
        }
    }

    @Test
    void crewMemoryIdStillUsesCrewProfile() {
        String token = "crew-route-" + UUID.randomUUID();
        String crewId = ConversationId.CREW_PREFIX + token;
        assertTrue(chatMemoryProvider.get(crewId) instanceof HistoryViewChatMemory);

        String url1 = "https://example.test/" + token + "/page-1";
        String url2 = "https://example.test/" + token + "/page-2";
        CompactionProbeTool.FETCH_OUTPUTS.put(url1, "CREW_1_" + "x".repeat(32_000));
        CompactionProbeTool.FETCH_OUTPUTS.put(url2, "CREW_2_" + "y".repeat(32_000));

        String scenario = "crew-scenario-" + token;
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .inScenario(scenario)
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(PRIMARY_MODEL)))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION"))
                .willSetStateTo("round-1")
                .willReturn(WireMock.okJson(toolCallReply(PRIMARY_MODEL, "fetchUrl", "url", url1))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .inScenario(scenario)
                .whenScenarioStateIs("round-1")
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(PRIMARY_MODEL)))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION"))
                .willSetStateTo("round-2")
                .willReturn(WireMock.okJson(toolCallReply(PRIMARY_MODEL, "fetchUrl", "url", url2))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .inScenario(scenario)
                .whenScenarioStateIs("round-2")
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(PRIMARY_MODEL)))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION"))
                .willReturn(WireMock.okJson(textReply(PRIMARY_MODEL, "crew-ok"))));

        assertEquals("crew-ok", runner.chat(crewId, "hello crew " + token));
        List<CompactionThreadObserver.Observation> obs = threadObserver.forMemoryId(crewId);
        assertFalse(obs.isEmpty());
        assertTrue(obs.stream().allMatch(o -> "crew".equals(o.profile())));
    }

    private void stubSummarizer(String summary) {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(SUMMARIZER_MODEL)))
                .willReturn(WireMock.okJson(textReply(SUMMARIZER_MODEL, summary))));
    }

    private void stubPrimary(String token, String reply) {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(2)
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(PRIMARY_MODEL)))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION"))
                .willReturn(WireMock.okJson(textReply(PRIMARY_MODEL, reply))));
    }

    private List<LoggedRequest> findModelRequests(String model, String token) {
        return wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(model)))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION")));
    }

    private static String toolCallReply(String model, String toolName, String argName, String argValue) {
        return "{\"model\":\"" + model + "\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + toolName + "\","
                + "\"arguments\":{\"" + argName + "\":\"" + argValue + "\"}}}]},"
                + "\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":5,\"eval_count\":3}";
    }

    private static List<ChatMessage> buildTurns(int startTurn, int endTurn, String token, int padChars) {
        List<ChatMessage> messages = new ArrayList<>();
        String pad = "p".repeat(padChars);
        for (int turn = startTurn; turn <= endTurn; turn++) {
            messages.add(UserMessage.from("turn-user-" + turn + "-" + token + " " + pad));
            messages.add(AiMessage.from("turn-ai-" + turn + "-" + token + " " + pad));
        }
        return messages;
    }

    private static String textReply(String model, String text) {
        return "{\"model\":\"" + model + "\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text + "\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":9,\"eval_count\":4}";
    }

    private static String ndjsonReply(String model, String text) {
        return "{\"model\":\"" + model + "\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text + "\"},\"done\":false}\n"
                + "{\"model\":\"" + model + "\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":9,\"eval_count\":4}\n";
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            embedding.append(i > 0 ? "," : "").append("0.01");
        }
        return embedding.append("]").toString();
    }
}
