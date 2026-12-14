package dev.omatheusmesmo.qlawkus.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.client.WireMock;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.helpers.test.AssertSubscriber;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pins that a streamed turn which ends over a red verification gets the program's line as a closing text event
 * before {@code done}, and that a green or absent verification adds nothing.
 */
@QuarkusTest
@ConnectWireMock
class FailedVerificationAppendedToStreamTest {

    @Inject
    AgentStream stream;

    @Inject
    TaskLedgers ledgers;

    WireMock wiremock;

    @BeforeEach
    void stubs() {
        wiremock.resetMappings();
        wiremock.register(post(urlEqualTo("/api/embed")).willReturn(WireMock.okJson(embedJson())));
        wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(openAiEmbeddingJson())));
        wiremock.register(post(urlEqualTo("/api/chat")).willReturn(aResponse()
                .withHeader("Content-Type", "application/x-ndjson").withBody(textNdjson("all done"))));
    }

    @Test
    void aRedBuildAddsTheFailureLineBeforeDone() {
        String conversation = "stream-red-" + UUID.randomUUID();
        record(conversation, "mvn test", "[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>", 1);

        List<AgentEvent> events = run(conversation);

        assertInstanceOf(AgentEvent.Done.class, events.getLast());
        AgentEvent.Text closing = assertInstanceOf(AgentEvent.Text.class, events.get(events.size() - 2));
        assertEquals("\n\nLast verification still failing: mvn: "
                + "[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>.", closing.chunk());
    }

    @Test
    void aGreenBuildAddsNothing() {
        String conversation = "stream-green-" + UUID.randomUUID();
        record(conversation, "mvn test", "BUILD SUCCESS", 0);

        assertTrue(texts(run(conversation)).noneMatch(chunk -> chunk.contains("Last verification")));
    }

    @Test
    void aTurnWithoutAVerificationAddsNothing() {
        assertTrue(texts(run("stream-none-" + UUID.randomUUID()))
                .noneMatch(chunk -> chunk.contains("Last verification")));
    }

    private void record(String conversation, String command, String output, int exit) {
        ledgers.record(conversation, ToolExecutionRequest.builder().name("runCommand")
                .arguments("{\"command\":\"" + command + "\"}").build(),
                new CommandResult(output + "\n", "", exit, 10, false).toString(), false);
    }

    private List<AgentEvent> run(String conversation) {
        return stream.stream(conversation, "finish the task").collect().asList().await().atMost(Duration.ofSeconds(60));
    }

    private static Stream<String> texts(List<AgentEvent> events) {
        return events.stream().filter(AgentEvent.Text.class::isInstance).map(e -> ((AgentEvent.Text) e).chunk());
    }

    private static String textNdjson(String text) {
        String ts = "2026-04-25T00:00:01Z";
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text + "\"},\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":9,\"eval_count\":4}\n";
    }

    private static String embedJson() {
        return "{\"model\":\"nomic-embed-text\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}";
    }

    private static String openAiEmbeddingJson() {
        return "{\"data\":[{\"embedding\":" + vector(1024)
                + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}";
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            if (i > 0) {
                embedding.append(",");
            }
            embedding.append("0.01");
        }
        return embedding.append("]").toString();
    }
}
