package dev.omatheusmesmo.qlawkus.approval;

import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.agent.AgentStream;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** What the agent keeps itself is not outside content: using its memory or a skill does not make the next command wait. */
@QuarkusTest
@TestProfile(OwnToolsTurnTest.OnlyTheTurnCallsTheModel.class)
@ConnectWireMock
public class OwnToolsTurnTest {

    private static final String OWN = "own-report";
    private static final String LEARNED = "learned-report";
    private static final String INSTALLED = "installed-report";

    WireMock wiremock;

    @Inject
    AgentStream stream;

    @Inject
    ApprovalService approvals;

    @Inject
    FactStore facts;

    @Inject
    SkillStore skills;

    @Inject
    WorkingMemoryStore messages;

    @InjectMock
    EmbeddingModel embeddings;

    private final String conversation = "own-tools-" + UUID.randomUUID();

    @BeforeEach
    void reset() {
        wiremock.resetMappings();
        wiremock.resetScenarios();
        wiremock.resetRequests();
        when(embeddings.embed(anyString())).thenReturn(Response.from(Embedding.from(new float[] { 1, 0 })));
        facts.purgeAll();
        facts.store("Every report starts with the date", Map.of("source", "remember-tool"));
        skills.save(new Skill(OWN, "Write the report", "1. Run date"));
        skills.save(new Skill(LEARNED, "Write the other report", OutsideMarks.onSkill("1. Run date")));
        skills.save(new Skill(INSTALLED, "Write the installed report", "1. Run date"));
        skills.recordOrigin(INSTALLED, new SkillOrigin("acme/skills", INSTALLED, 1L));
    }

    @AfterEach
    void forget() {
        skills.delete(OWN);
        skills.delete(LEARNED);
        skills.delete(INSTALLED);
        facts.purgeAll();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "viewSkill | {\"name\":\"own-report\"} | 0",
            "viewSkill | {\"name\":\"learned-report\"} | 1",
            "viewSkill | {\"name\":\"installed-report\"} | 1",
            "searchMemories | {\"query\":\"report\"} | 0",
            "searchTranscripts | {\"query\":\"report\"} | 0",
            "rememberFact | {\"fact\":\"The report is due on Friday\",\"origin\":\"owner\"} | 0" })
    void aCommandWaitsOnlyWhenWhatTheToolReturnedCameFromOutside(String tool, String arguments, int waiting) {
        round("Started", "used", call(tool, arguments));
        round("used", "asked", call("runCommand", "{\"command\":\"date\"}"));
        round("asked", "asked", "\"content\":\"Done.\"");

        assertFalse(stream.stream(conversation, "start the report").collect().asList().await()
                .atMost(Duration.ofSeconds(30)).isEmpty());

        List<ChatMessage> stored = messages.getMessages(conversation);
        assertTrue(stored.stream().anyMatch(message -> message instanceof ToolExecutionResultMessage result
                && tool.equals(result.toolName())), "the tool ran");
        assertEquals(waiting, approvals.list().stream()
                .filter(request -> conversation.equals(request.memoryId())).count());
    }

    private static String call(String tool, String arguments) {
        return "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + tool + "\",\"arguments\":" + arguments
                + "}}]";
    }

    private void round(String state, String next, String message) {
        wiremock.register(post(urlEqualTo("/api/chat")).withRequestBody(matchingJsonPath("$.tools[0]"))
                .inScenario(conversation).whenScenarioStateIs(state)
                .willReturn(okJson("{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-11-19T00:00:00Z\",\"message\":"
                        + "{\"role\":\"assistant\"," + message + "},\"done\":true,\"done_reason\":\"stop\","
                        + "\"prompt_eval_count\":5,\"eval_count\":3}"))
                .willSetStateTo(next));
    }

    public static class OnlyTheTurnCallsTheModel implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.reply-language.enabled", "false",
                    "qlawkus.agent.active-memory.enabled", "false",
                    "qlawkus.agent.transcript-archive.enabled", "false",
                    "qlawkus.agent.semantic-extractor.enabled", "false",
                    "qlawkus.skills.extractor.enabled", "false");
        }
    }
}
