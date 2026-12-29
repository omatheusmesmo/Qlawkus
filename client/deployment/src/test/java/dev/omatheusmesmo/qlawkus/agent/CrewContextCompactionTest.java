package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.TokenCountEstimator;
import dev.omatheusmesmo.qlawkus.cognition.SoulEngine;
import dev.omatheusmesmo.qlawkus.cognition.UserProfile;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.langchain4j.compaction.CompactionException;
import io.quarkiverse.langchain4j.compaction.CompactionInspector;
import io.quarkiverse.langchain4j.compaction.CompactionReport;
import io.quarkiverse.langchain4j.compaction.ToolOutputArchive;
import io.quarkiverse.langchain4j.memory.HistoryViewChatMemory;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class CrewContextCompactionTest {

    private static final String TS = "2026-04-25T00:00:00Z";

    /**
     * Characters of the system prompt and one search output together that leave a crew worker over its budget once the
     * older outputs are pruned, and under it once the repeated calls are collapsed. The range is about 700 wide.
     */
    private static final int OVER_UNTIL_COLLAPSED = 36_160;

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    ChatMemoryProvider chatMemoryProvider;

    @Inject
    WorkingMemoryStore workingMemoryStore;

    @Inject
    ToolOutputArchive toolOutputArchive;

    @Inject
    CompactionInspector compactionInspector;

    @Inject
    Instance<TokenCountEstimator> tokenCountEstimators;

    @Inject
    SoulEngine soulEngine;

    @Inject
    UserProfileStore userProfileStore;

    @BeforeEach
    void setup() {
        CompactionProbeTool.reset();
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.okJson(
                "{\"model\":\"x\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
                "{\"data\":[{\"embedding\":" + vector(1024)
                        + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
    }

    @Test
    void crewWorkerPrunesOlderFetchUrlOutputsBetweenRounds() {
        String token = "crew-prune-" + UUID.randomUUID();
        String crewId = ConversationId.CREW_PREFIX + token;
        String scenario = "scenario-" + token;

        for (int round = 1; round <= 4; round++) {
            String url = "https://example.test/" + token + "/page-" + round;
            String content = sizedToolOutput("ROUND_" + round + "_HEAD_", "_ROUND_" + round + "_TAIL", 15_000);
            CompactionProbeTool.FETCH_OUTPUTS.put(url, content);

            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                    .inScenario(scenario)
                    .whenScenarioStateIs(round == 1 ? Scenario.STARTED : "round-" + (round - 1))
                    .withRequestBody(WireMock.containing(token))
                    .willSetStateTo("round-" + round)
                    .willReturn(WireMock.okJson(toolCallReply("fetchUrl", "url", url))));
        }
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs("round-4")
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.okJson(textReply("crew-research-done"))));

        String reply = runner.chat(crewId, "fetch four pages " + token);
        assertEquals("crew-research-done", reply);

        List<LoggedRequest> requests = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token)));
        assertEquals(5, requests.size(), "Expected 4 tool rounds + 1 final round");

        String round5Body = requests.get(4).getBodyAsString();
        for (int round = 1; round <= 3; round++) {
            assertTrue(round5Body.contains("[Output of fetchUrl pruned (15000 chars). Preview: ROUND_" + round + "_HEAD_"),
                    "Expected pruned stub for round " + round + " in round-5 ChatRequest");
            assertFalse(round5Body.contains("_ROUND_" + round + "_TAIL"),
                    "Expected round " + round + " tail to be pruned in round-5 ChatRequest");
        }
        assertTrue(round5Body.contains("ROUND_4_HEAD_"), "Expected round 4 head in round-5 ChatRequest");
        assertTrue(round5Body.contains("_ROUND_4_TAIL"), "Expected round 4 full output in round-5 ChatRequest");
    }

    @Test
    void ownerTurnUsesOwnerCompactionProfileByDefault() {
        String token = "owner-window-" + UUID.randomUUID();
        String ownerId = "discord-user-" + token;
        String scenario = "scenario-" + token;

        int configuredMaxMessages = ConfigProvider.getConfig()
                .getValue("qlawkus.agent.memory.max-messages", Integer.class);
        assertEquals(40, configuredMaxMessages);
        assertTrue(chatMemoryProvider.get(ownerId) instanceof HistoryViewChatMemory);

        for (int round = 1; round <= 4; round++) {
            String url = "https://example.test/" + token + "/page-" + round;
            String content = sizedToolOutput("OWNER_" + round + "_HEAD_", "_OWNER_" + round + "_TAIL", 15_000);
            CompactionProbeTool.FETCH_OUTPUTS.put(url, content);

            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                    .inScenario(scenario)
                    .whenScenarioStateIs(round == 1 ? Scenario.STARTED : "round-" + (round - 1))
                    .withRequestBody(WireMock.containing(token))
                    .willSetStateTo("round-" + round)
                    .willReturn(WireMock.okJson(toolCallReply("fetchUrl", "url", url))));
        }
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs("round-4")
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.okJson(textReply("owner-done"))));

        String reply = runner.chat(ownerId, "fetch four pages " + token);
        assertEquals("owner-done", reply);

        List<LoggedRequest> requests = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token)));
        assertEquals(5, requests.size());

        String round5Body = requests.get(4).getBodyAsString();
        assertFalse(round5Body.contains("pruned ("), "Owner turns must never compact tool outputs");
        for (int round = 1; round <= 4; round++) {
            assertTrue(round5Body.contains("_OWNER_" + round + "_TAIL"),
                    "Owner round " + round + " output must remain intact");
        }
    }

    @Test
    void crewWorkerCollapsesRepeatedIdenticalSearchWebCalls() {
        String token = "crew-dup-" + UUID.randomUUID();
        String crewId = ConversationId.CREW_PREFIX + token;
        String scenario = "scenario-" + token;

        String query = "same-query-" + token;
        int promptChars = soulEngine.getSystemMessage(crewId).orElseThrow().length();
        CompactionProbeTool.SEARCH_OUTPUTS.put(query,
                sizedToolOutput("SEARCH_UNIQUE_MARKER_", "_SEARCH_TAIL", OVER_UNTIL_COLLAPSED - promptChars));

        for (int round = 1; round <= 4; round++) {
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                    .inScenario(scenario)
                    .whenScenarioStateIs(round == 1 ? Scenario.STARTED : "round-" + (round - 1))
                    .withRequestBody(WireMock.containing(token))
                    .willSetStateTo("round-" + round)
                    .willReturn(WireMock.okJson(toolCallReply("searchWeb", "query", query))));
        }
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs("round-4")
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.okJson(textReply("dup-done"))));

        assertEquals("dup-done", runner.chat(crewId, "search four times " + token));

        List<LoggedRequest> requests = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token)));
        assertEquals(5, requests.size());
        String round5Body = requests.get(4).getBodyAsString();
        assertTrue(round5Body.contains("Collapsed 2 earlier identical calls"),
                "Expected duplicate-collapse annotation in round-5 ChatRequest, got: " + round5Body);
        assertEquals(1, countOccurrences(round5Body, "[Output of searchWeb pruned"),
                "Repeated identical pruned searchWeb calls must collapse to one occurrence");
    }

    @Test
    void endingCrewWorkerClearsHistoryViewAndArchive() {
        String token = "crew-clear-" + UUID.randomUUID();
        String crewId = ConversationId.CREW_PREFIX + token;
        String scenario = "scenario-" + token;

        String url = "https://example.test/" + token + "/big";
        CompactionProbeTool.FETCH_OUTPUTS.put(url, sizedToolOutput("CLEAR_HEAD_", "_CLEAR_TAIL", 60_000));

        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs(Scenario.STARTED)
                .withRequestBody(WireMock.containing(token))
                .willSetStateTo("round-1")
                .willReturn(WireMock.okJson(toolCallReply("fetchUrl", "url", url))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs("round-1")
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.okJson(textReply("clear-done"))));

        assertEquals("clear-done", runner.chat(crewId, "run once " + token));
        assertFalse(workingMemoryStore.getMessages(crewId).isEmpty());

        toolOutputArchive.put(crewId, "probe-tool-id", "archived payload");
        assertTrue(toolOutputArchive.get(crewId, "probe-tool-id").isPresent());

        chatMemoryProvider.get(crewId).clear();
        workingMemoryStore.deleteMessages(crewId);

        assertTrue(workingMemoryStore.getMessages(crewId).isEmpty(), "WorkingMemoryStore should be empty after clear");
        assertTrue(toolOutputArchive.get(crewId, "probe-tool-id").isEmpty(), "ToolOutputArchive should be cleared");
        assertTrue(compactionInspector.snapshot(crewId).isEmpty(), "CompactionInspector snapshot should be cleared");
    }

    @Test
    void largestSystemPromptPlusWebFetchMaxCharsFitsAndOverflowFailsCleanly() {
        String token = "crew-window-" + UUID.randomUUID();
        String crewId = ConversationId.CREW_PREFIX + token;
        String scenario = "scenario-" + token;

        UserProfile previousProfile = userProfileStore.load();
        try {
            UserProfile largeProfile = new UserProfile();
            largeProfile.name = "Matheus";
            largeProfile.profile = sizedToolOutput("PROFILE_FACT_", "_PROFILE_END", 2_000);
            userProfileStore.save(largeProfile);

            String systemPrompt = soulEngine.getSystemMessage(crewId).orElseThrow();
            assertTrue(systemPrompt.contains("# Crew worker"));

            String url = "https://example.test/" + token + "/max-fetch";
            CompactionProbeTool.FETCH_OUTPUTS.put(url, sizedToolOutput("MAX_FETCH_HEAD_", "_MAX_FETCH_TAIL", 20_000));

            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                    .inScenario(scenario)
                    .whenScenarioStateIs(Scenario.STARTED)
                    .withRequestBody(WireMock.containing(token))
                    .willSetStateTo("round-1")
                    .willReturn(WireMock.okJson(toolCallReply("fetchUrl", "url", url))));
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                    .inScenario(scenario)
                    .whenScenarioStateIs("round-1")
                    .withRequestBody(WireMock.containing(token))
                    .willReturn(WireMock.okJson(textReply("fits-window"))));

            assertEquals("fits-window", runner.chat(crewId, "fetch max " + token));
        } finally {
            if (previousProfile != null) {
                userProfileStore.save(previousProfile);
            }
        }

        String overflowCrewId = ConversationId.CREW_PREFIX + "overflow-" + UUID.randomUUID();
        String hugeSecret = "SECRET_PROMPT_LEAK_MARKER_" + "z".repeat(150_000);
        RuntimeException failure = assertThrows(RuntimeException.class, () -> runner.chat(overflowCrewId, hugeSecret));
        assertTrue(hasCause(failure, CompactionException.class),
                "Expected CompactionException in cause chain, got: " + failure);
        assertTrue(ModelProblems.isContextOverflow(failure),
                "ModelProblems.isContextOverflow must recognize CompactionException");
        String summary = ModelProblems.summarize(failure);
        assertFalse(summary.contains("SECRET_PROMPT_LEAK_MARKER_"),
                "Summarized compaction failure must never leak prompt text: " + summary);
    }

    @Test
    void tokenCountEstimatorAndCompactionReportArePinned() {
        assertFalse(tokenCountEstimators.isResolvable(),
                "Expected no unique TokenCountEstimator bean so compaction falls back to heuristic (~4 chars/token)");

        Integer crewWindow = ConfigProvider.getConfig()
                .getValue("quarkus.langchain4j.compaction.profiles.\"crew\".budget.context-window", Integer.class);
        assertEquals(32_000, crewWindow);

        String token = "crew-metrics-" + UUID.randomUUID();
        String crewId = ConversationId.CREW_PREFIX + token;
        String scenario = "scenario-" + token;

        String url1 = "https://example.test/" + token + "/1";
        String url2 = "https://example.test/" + token + "/2";
        CompactionProbeTool.FETCH_OUTPUTS.put(url1, sizedToolOutput("METRIC_1_", "_END_1", 32_000));
        CompactionProbeTool.FETCH_OUTPUTS.put(url2, sizedToolOutput("METRIC_2_", "_END_2", 32_000));

        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs(Scenario.STARTED)
                .withRequestBody(WireMock.containing(token))
                .willSetStateTo("round-1")
                .willReturn(WireMock.okJson(toolCallReply("fetchUrl", "url", url1))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs("round-1")
                .withRequestBody(WireMock.containing(token))
                .willSetStateTo("round-2")
                .willReturn(WireMock.okJson(toolCallReply("fetchUrl", "url", url2))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs("round-2")
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.okJson(textReply("metrics-done"))));

        assertEquals("metrics-done", runner.chat(crewId, "compact metrics " + token));

        List<CompactionReport> crewReports = compactionInspector.reports().stream()
                .filter(report -> crewId.equals(report.memoryId()))
                .toList();
        assertFalse(crewReports.isEmpty(), "Expected at least one CompactionReport for crew turn");
        CompactionReport last = crewReports.getFirst();
        assertEquals("crew", last.profile());
        assertTrue(last.tokensSaved() > 0, "Expected positive tokensSaved in CompactionReport");
    }

    @Test
    void multiRoundResearchWorkerUsesAtLeastFiftyPercentFewerTokensThanUncompactedBaseline() {
        long compactedChars = runResearchLoop(ConversationId.CREW_PREFIX + "budget-" + UUID.randomUUID());
        long baselineChars = runResearchLoop("discord-baseline-" + UUID.randomUUID());

        assertTrue(compactedChars <= baselineChars / 2,
                "Expected >= 50% token savings for compacted crew run (" + compactedChars
                        + " chars vs uncompacted baseline " + baselineChars + " chars)");
    }

    private long runResearchLoop(String conversationId) {
        String token = "research-" + UUID.randomUUID();
        String scenario = "scenario-" + token;
        int rounds = 8;
        for (int round = 1; round <= rounds; round++) {
            String url = "https://example.test/" + token + "/doc-" + round;
            CompactionProbeTool.FETCH_OUTPUTS.put(url, sizedToolOutput("DOC_" + round + "_", "_END_" + round, 16_000));
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                    .inScenario(scenario)
                    .whenScenarioStateIs(round == 1 ? Scenario.STARTED : "round-" + (round - 1))
                    .withRequestBody(WireMock.containing(token))
                    .willSetStateTo("round-" + round)
                    .willReturn(WireMock.okJson(toolCallReply("fetchUrl", "url", url))));
        }
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .inScenario(scenario)
                .whenScenarioStateIs("round-" + rounds)
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.okJson(textReply("research-summary-" + token))));

        assertEquals("research-summary-" + token, runner.chat(conversationId, "research 8 sources " + token));

        List<LoggedRequest> requests = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token)));
        assertEquals(rounds + 1, requests.size());
        return requests.stream().mapToLong(CrewContextCompactionTest::messagesSectionLength).sum();
    }

    private static long messagesSectionLength(LoggedRequest request) {
        String body = request.getBodyAsString();
        int start = body.indexOf("\"messages\"");
        int end = body.indexOf("\"options\"");
        if (start >= 0 && end > start) {
            return end - start;
        }
        return body.length();
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int index = 0;
        while ((index = haystack.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private static String sizedToolOutput(String prefix, String suffix, int totalLength) {
        int padLength = totalLength - prefix.length() - suffix.length();
        return prefix + "x".repeat(Math.max(0, padLength)) + suffix;
    }

    private static String toolCallReply(String toolName, String argName, String argValue) {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + toolName + "\","
                + "\"arguments\":{\"" + argName + "\":\"" + argValue + "\"}}}]},"
                + "\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":5,\"eval_count\":3}";
    }

    private static String textReply(String text) {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text
                + "\"},\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":9,\"eval_count\":4}";
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            embedding.append(i > 0 ? "," : "").append("0.01");
        }
        return embedding.append("]").toString();
    }
}
