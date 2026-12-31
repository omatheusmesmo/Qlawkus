package dev.omatheusmesmo.qlawkus.app;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.app.PromptParts.Part;
import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import dev.omatheusmesmo.qlawkus.testing.scenario.RequestLog;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Writes what each kind of turn sends to the model, by part of the prompt, to {@code target/token-report}. The nightly
 * build publishes it. The model is scripted and the state is empty, so two runs differ only by what the code changed.
 */
@QuarkusTest
@QuarkusTestResource(value = ScriptedModel.class, restrictToAnnotatedClass = true)
@TestProfile(FixedPromptSizeTest.Published.class)
class TokenReportTest {

    private static final int CHARS_PER_TOKEN = 3;
    private static final String WORKER = "# Crew worker";
    private static final JsonMapper JSON = JsonMapper.shared();

    /** What one scenario cost: the calls that carry tools, by part, and the calls made after the answer. */
    private record Row(String scenario, int calls, Map<Part, Integer> tokens, int afterCalls, int afterTokens) {

        int total() {
            return tokens.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    @Inject
    AgentService agent;

    @Inject
    AgentRunner runner;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    AdminAuthConfig admin;

    RequestLog requests;

    @Test
    void everyKindOfTurnIsAttributedAndWritten() throws IOException {
        List<Row> rows = new ArrayList<>();
        rows.add(measured("greeting", 1, () -> agent.chatSync("report-greeting", "Good morning")));

        requests.willCall("rememberFact", "{\"fact\":\"The owner's bicycle is green.\"}");
        agent.chatSync("report-setup", "Remember that my bicycle is green");
        rows.add(measured("memory question", 1,
                () -> agent.chatSync("report-memory", "What colour is my bicycle?")));

        rows.add(measured("tool chain", 4, () -> {
            requests.willCall("globFiles", "{\"pattern\":\"*\"}");
            requests.willCall("listScheduledTasks", "{}");
            requests.willCall("runCommand", "{\"command\":\"ls\"}");
            agent.chatSync("report-tools", "Look around and tell me what is there");
        }));

        rows.add(measured("scheduled task", 1,
                () -> runner.chat(ConversationId.SHARED, "Remind the owner to water the plants")));

        List<JsonNode> crew = sent(() -> {
            requests.willCall("startCrew", """
                    {"title":"Example","tasks":[{"name":"reader","brief":"Say what the workspace holds"}]}""");
            delivery.restore(new AgentDeliveryContext.Snapshot("report-crew", null, null, admin.username()));
            try {
                agent.chatSync("report-crew", "Read the workspace in the background");
            } finally {
                delivery.clear();
            }
            await().atMost(Duration.ofSeconds(60)).until(() -> requests.bodies().stream()
                    .anyMatch(body -> isWorker(JSON.readTree(body))));
        });
        rows.add(row("crew worker", crew.stream().filter(TokenReportTest::isWorker).toList()));

        assertTrue(requests.scriptIsDone(), "a scripted tool call was never asked for");
        assertTrue(rows.get(1).tokens().getOrDefault(Part.MEMORY, 0) > 0, "the memory question recalled nothing");
        assertTrue(rows.get(2).tokens().getOrDefault(Part.TOOL_ROUNDS, 0) > 0, "the tool chain sent no result back");
        write(rows);
    }

    @Test
    void aSectionNobodyNamedIsAnError() {
        JsonNode request = JSON.readTree("""
                {"messages":[{"role":"system","content":"# Agent\\n\\n## Acting\\n\\nAct.\\n\\n## Horoscope\\n\\nLeo."},
                             {"role":"user","content":"hi"}]}""");

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> PromptParts.charsOf(request));

        assertTrue(failure.getMessage().contains("Horoscope"), failure.getMessage());
    }

    @Test
    void theContextOfTheTurnIsNotPartOfTheMessageThatCarriesIt() {
        String clock = "<turn-context>\nIt is noon.\n";
        String ledger = "<task-ledger>\nRead A.java\n</task-ledger>\n";
        String end = "</turn-context>";
        ObjectNode request = JSON.createObjectNode();
        ArrayNode messages = request.putArray("messages");
        messages.addObject().put("role", "user").put("content", clock + end + "\n\nhi");

        assertEquals(Map.of(Part.STATE, clock.length() + end.length(), Part.MESSAGE, "\n\nhi".length()),
                PromptParts.charsOf(request));

        messages.removeAll();
        messages.addObject().put("role", "user").put("content", "hi");
        messages.addObject().put("role", "tool").put("content", "a file\n\n" + clock + ledger + end);

        assertEquals(Map.of(Part.STATE, clock.length() + end.length(), Part.MESSAGE, "hi".length(),
                Part.TOOL_ROUNDS, "a file\n\n".length() + ledger.length()), PromptParts.charsOf(request));
    }

    private Row measured(String scenario, int calls, Runnable turn) {
        Row row = row(scenario, sent(turn));
        assertEquals(calls, row.calls(), "model calls of the scenario " + scenario);
        return row;
    }

    /** Everything the agent sent for {@code turn}, what it does after the answer included. */
    private List<JsonNode> sent(Runnable turn) {
        settle();
        requests.clear();
        turn.run();
        settle();
        return requests.bodies().stream().map(JSON::readTree).toList();
    }

    private void settle() {
        int[] seen = { -1 };
        await().pollInterval(Duration.ofMillis(1500)).pollDelay(Duration.ZERO).atMost(Duration.ofSeconds(60))
                .until(() -> {
                    int now = requests.bodies().size();
                    boolean quiet = now == seen[0];
                    seen[0] = now;
                    return quiet;
                });
    }

    private static Row row(String scenario, List<JsonNode> sent) {
        Map<Part, Integer> chars = new EnumMap<>(Part.class);
        int calls = 0;
        int afterCalls = 0;
        int afterChars = 0;
        for (JsonNode request : sent) {
            if (request.path("tools").isEmpty()) {
                afterCalls++;
                afterChars += request.path("messages").valueStream()
                        .mapToInt(message -> message.path("content").asString("").length()).sum();
            } else {
                calls++;
                PromptParts.charsOf(request).forEach((part, count) -> chars.merge(part, count, Integer::sum));
            }
        }
        chars.replaceAll((part, count) -> tokens(count));
        return new Row(scenario, calls, chars, afterCalls, tokens(afterChars));
    }

    private static boolean isWorker(JsonNode request) {
        return request.path("messages").path(0).path("content").asString("").startsWith(WORKER);
    }

    private static int tokens(int chars) {
        return Math.ceilDiv(chars, CHARS_PER_TOKEN);
    }

    private static void write(List<Row> rows) throws IOException {
        ArrayNode json = JSON.createArrayNode();
        StringBuilder table = new StringBuilder("| Part of the prompt |");
        rows.forEach(row -> table.append(' ').append(row.scenario()).append(" |"));
        table.append("\n|---|").append("--:|".repeat(rows.size())).append('\n');
        for (Part part : Part.values()) {
            table.append("| ").append(part.label).append(" |");
            rows.forEach(row -> table.append(' ').append(row.tokens().getOrDefault(part, 0)).append(" |"));
            table.append('\n');
        }
        table.append("| **total** |");
        rows.forEach(row -> table.append(" **").append(row.total()).append("** |"));
        table.append("\n| model calls |");
        rows.forEach(row -> table.append(' ').append(row.calls()).append(" |"));
        table.append("\n| after the answer: tokens (calls) |");
        rows.forEach(row -> table.append(' ').append(row.afterTokens()).append(" (").append(row.afterCalls())
                .append(") |"));
        table.append('\n');
        for (Row row : rows) {
            ObjectNode entry = json.addObject().put("scenario", row.scenario()).put("calls", row.calls())
                    .put("total", row.total()).put("after_calls", row.afterCalls())
                    .put("after_tokens", row.afterTokens());
            ObjectNode parts = entry.putObject("tokens");
            for (Part part : Part.values()) {
                parts.put(part.label, row.tokens().getOrDefault(part, 0));
            }
        }
        Path out = Files.createDirectories(Path.of("target", "token-report"));
        Files.writeString(out.resolve("tokens.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(json));
        Files.writeString(out.resolve("tokens.md"), table);
    }
}
