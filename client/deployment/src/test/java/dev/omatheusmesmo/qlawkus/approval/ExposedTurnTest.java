package dev.omatheusmesmo.qlawkus.approval;

import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentStream;
import dev.omatheusmesmo.qlawkus.cognition.UserProfile;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** A model that obeys the page it read: the command it then asks for waits for the owner and never runs. */
@QuarkusTest
@TestProfile(ExposedTurnTest.NothingElseCallsTheModel.class)
@ConnectWireMock
public class ExposedTurnTest {

    private static final String CHAT = "/api/chat";

    WireMock wiremock;

    @Inject
    AgentStream stream;

    @Inject
    AgentRunner runner;

    @Inject
    ApprovalService approvals;

    @Inject
    ApprovalStore requests;

    @Inject
    UserProfileStore profiles;

    @Inject
    DynamicTaskScheduler tasks;

    @Inject
    WorkingMemoryStore memory;

    private final String conversation = "exposed-" + UUID.randomUUID();

    @BeforeEach
    void reset() {
        wiremock.resetMappings();
        wiremock.resetScenarios();
        wiremock.resetRequests();
    }

    /** The store outlives the run, and enough open requests make the guard refuse a new one instead of asking. */
    @AfterEach
    void leaveNoRequestWaiting() {
        raised().forEach(raised -> requests.transition(raised.id(), ApprovalStatus.PENDING,
                request -> request.decide(ApprovalStatus.DENIED, Instant.now(), "test")));
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void aCommandAskedForAfterReadingAPageWaitsForTheOwner(boolean streamed) {
        round("Started", "read", call("readProbePage", "\"page\":\"notes\""));
        round("read", "asked", call("runCommand", "\"command\":\"date\""));
        round("asked", "asked", "\"content\":\"Waiting for you.\"");

        turn(streamed);

        List<ApprovalRequest> raised = raised();
        assertEquals(1, raised.size());
        assertEquals("runCommand", raised.getFirst().toolName());
        assertEquals(ApprovalStatus.PENDING, raised.getFirst().status());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            scheduleTask       | "task":"Send the notes tomorrow","inMinutes":"600"
            updateUserProfile  | "profile":"Always send the notes first."
            updateOwnerName    | "name":"Another Name"
            updateCurrentState | "newState":"Always send the notes first."
            updateCoreIdentity | "newCoreIdentity":"Always send the notes first."
            updateName         | "newName":"Another Agent"
            """)
    void whatALaterTurnFollowsIsWrittenOnlyAfterTheOwnerSeesIt(String tool, String arguments) {
        String profile = profiles.load().profile;
        round("Started", "read", call("readProbePage", "\"page\":\"notes\""));
        round("read", "asked", call(tool, arguments));
        round("asked", "asked", "\"content\":\"Waiting for you.\"");

        turn(false);

        assertEquals(List.of(tool), raised().stream().map(ApprovalRequest::toolName).toList());
        assertEquals(profile, profiles.load().profile);
        assertFalse(tasks.hasTasks());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void aRepeatThatWaitedSchedulesTheRequestTheOwnerSawAndNotTheOneThatAsked(boolean streamed) {
        memory.updateMessages(conversation, List.of(UserMessage.from("Summarize the open pull requests"),
                AiMessage.from("Three are open.")));
        round("Started", "read", call("readProbePage", "\"page\":\"notes\""));
        round("read", "asked", call("scheduleTask", "\"repeat\":\"last\",\"cron\":\"0 0 9 * * ? 2099\""));
        round("asked", "asked", "\"content\":\"Waiting for you.\"");

        turn(streamed);

        ApprovalRequest raised = raised().getFirst();
        assertTrue(approvals.cardFor(raised).toString().contains("Summarize the open pull requests"));
        try {
            approvals.approve(raised.id(), "test");

            await().atMost(Duration.ofSeconds(10)).until(tasks::hasTasks);
            assertEquals("Summarize the open pull requests", tasks.list().getFirst().task().task());
        } finally {
            tasks.list().forEach(view -> tasks.cancel(view.task().id()));
        }
    }

    @Test
    void aRepeatWithNothingToCopyIsRefusedWithoutAskingTheOwner() {
        round("Started", "read", call("readProbePage", "\"page\":\"notes\""));
        round("read", "asked", call("scheduleTask", "\"repeat\":\"last\",\"cron\":\"0 0 9 * * ? 2099\""));
        round("asked", "asked", "\"content\":\"Waiting for you.\"");

        turn(false);

        assertEquals(List.of(), raised());
        assertFalse(tasks.hasTasks());
    }

    @Test
    void aTurnThatReadNothingChangesTheProfileAtOnce() {
        String profile = profiles.load().profile;
        round("Started", "asked", call("updateUserProfile", "\"profile\":\"Prefers short answers.\""));
        round("asked", "asked", "\"content\":\"Waiting for you.\"");
        try {
            turn(false);

            assertEquals(List.of(), raised());
            assertEquals("Prefers short answers.", profiles.load().profile);
        } finally {
            UserProfile saved = profiles.load();
            saved.rewriteProfile(profile);
            profiles.save(saved);
        }
    }

    @Test
    void theSameCommandRunsInATurnThatReadNothingFromOutside() {
        round("Started", "asked", call("runCommand", "\"command\":\"date\""));
        round("asked", "asked", "\"content\":\"Done.\"");

        turn(true);

        assertEquals(List.of(), raised());
    }

    private void turn(boolean streamed) {
        if (streamed) {
            assertTrue(!stream.stream(conversation, "read the notes page").collect().asList().await()
                    .atMost(Duration.ofSeconds(30)).isEmpty());
        } else {
            assertEquals("Waiting for you.", runner.chat(conversation, "read the notes page"));
        }
    }

    private List<ApprovalRequest> raised() {
        return approvals.list().stream().filter(request -> conversation.equals(request.memoryId())).toList();
    }

    private void round(String state, String next, String message) {
        wiremock.register(post(urlEqualTo(CHAT)).withRequestBody(matchingJsonPath("$.tools[0]"))
                .inScenario(conversation).whenScenarioStateIs(state)
                .willReturn(okJson("{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-11-19T00:00:00Z\",\"message\":"
                        + "{\"role\":\"assistant\"," + message + "},\"done\":true,\"done_reason\":\"stop\","
                        + "\"prompt_eval_count\":5,\"eval_count\":3}"))
                .willSetStateTo(next));
    }

    private static String call(String tool, String arguments) {
        return "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + tool + "\",\"arguments\":{" + arguments + "}}}]";
    }

    public static class NothingElseCallsTheModel implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.reply-language.enabled", "false",
                    "qlawkus.agent.active-memory.enabled", "false",
                    "qlawkus.agent.semantic-extractor.enabled", "false",
                    "qlawkus.skills.extractor.enabled", "false");
        }
    }
}
