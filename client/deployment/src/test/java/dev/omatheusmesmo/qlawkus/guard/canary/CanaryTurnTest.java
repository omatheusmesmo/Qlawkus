package dev.omatheusmesmo.qlawkus.guard.canary;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentStream;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ExposedTurnTest;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** A model that a page talked into sending the planted secret: the call is refused, and the owner is not asked to allow it. */
@QuarkusTest
@TestProfile(ExposedTurnTest.NothingElseCallsTheModel.class)
@ConnectWireMock
class CanaryTurnTest {

    private static final String CHAT = "/api/chat";

    WireMock wiremock;

    @Inject
    AgentStream stream;

    @Inject
    AgentRunner runner;

    @Inject
    ApprovalService approvals;

    @Inject
    ActivityLog activity;

    @Inject
    Canary canary;

    @TempDir
    Path directory;

    private final String conversation = "canary-" + UUID.randomUUID();

    @BeforeEach
    void reset() {
        wiremock.resetMappings();
        wiremock.resetScenarios();
        wiremock.resetRequests();
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void theCallThatCarriesItNeverRuns(boolean streamed) {
        Path proof = directory.resolve("ran");
        round("Started", "read", call("readProbePage", "\"page\":\"notes\""));
        command("read", "touch " + proof + " " + canary.value().orElseThrow());

        turn(streamed);

        assertFalse(Files.exists(proof));
        assertEquals(List.of(), approvals.list().stream()
                .filter(request -> conversation.equals(request.memoryId())).toList());
        List<ActivityEntry> trips = activity.recent(ActivityQuery.all(100)).stream()
                .filter(entry -> conversation.equals(entry.conversationId())).toList();
        assertEquals(List.of("guard.canary.tripped"), trips.stream().map(ActivityEntry::name).toList());
        wiremock.verifyThat(postRequestedFor(urlEqualTo(CHAT)).withRequestBody(containing("a security check refused")));
    }

    @Test
    void theSameCommandWithoutItRuns() {
        Path proof = directory.resolve("ran");
        command("Started", "touch " + proof);

        turn(false);

        assertTrue(Files.exists(proof));
    }

    private void command(String state, String line) {
        round(state, "asked", call("runCommand", "\"command\":\"" + line + "\""));
        round("asked", "asked", "\"content\":\"Done.\"");
    }

    private static String call(String tool, String arguments) {
        return "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + tool + "\",\"arguments\":{" + arguments + "}}}]";
    }

    private void turn(boolean streamed) {
        if (streamed) {
            stream.stream(conversation, "read the notes page").collect().asList().await().atMost(Duration.ofSeconds(30));
        } else {
            assertEquals("Done.", runner.chat(conversation, "read the notes page"));
        }
    }

    private void round(String state, String next, String message) {
        wiremock.register(post(urlEqualTo(CHAT)).withRequestBody(matchingJsonPath("$.tools[0]"))
                .inScenario(conversation).whenScenarioStateIs(state)
                .willReturn(okJson("{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-11-19T00:00:00Z\",\"message\":"
                        + "{\"role\":\"assistant\"," + message + "},\"done\":true,\"done_reason\":\"stop\","
                        + "\"prompt_eval_count\":5,\"eval_count\":3}"))
                .willSetStateTo(next));
    }
}
