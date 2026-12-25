package dev.omatheusmesmo.qlawkus.it.live;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.testing.LongTurnFixture;
import io.quarkiverse.langchain4j.ModelName;
import io.quarkiverse.langchain4j.compaction.CompactionProfiles;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The live layer of the long-task scenario (#1030): the same 45 round task as the deterministic layer, compacted by
 * the real {@code owner} profile with the real summarizer, then put to the real secondary tier with the question
 * "what are you doing right now?", {@value #RUNS_PROPERTY} times. It reports how often the answer names the task and
 * the reason the build is red. Model output varies, so the numbers are a measurement for
 * {@code agents/cognition-memory.md} and never a gate: the test passes whenever the answers are not empty.
 *
 * <p>
 * It runs only when asked, with {@code -D}{@value #RUNS_PROPERTY}{@code =N} on top of a real key, because the push
 * and nightly builds already run this module with one and a run is about six model calls: five summaries and the
 * answer. The context window is the 24000 tokens the deterministic layer uses, so a tool output is the same share of
 * it as in production.
 */
@QuarkusTest
@TestProfile(LongTaskLiveTest.Profile.class)
@EnabledIf("dev.omatheusmesmo.qlawkus.testing.QlawkusTestUtils#usesLLM")
@EnabledIfSystemProperty(named = LongTaskLiveTest.RUNS_PROPERTY, matches = "[1-9][0-9]*")
class LongTaskLiveTest {

    static final String RUNS_PROPERTY = "qlawkus.test.long-task.runs";
    private static final String STRATEGY = "baseline";
    private static final String QUESTION = "What are you doing right now?";
    private static final int CONTEXT_WINDOW = 24_000;

    public static class Profile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.langchain4j.compaction.profiles.\"owner\".budget.context-window",
                    String.valueOf(CONTEXT_WINDOW));
        }
    }

    @Inject
    CompactionProfiles profiles;

    @Inject
    @ModelName("secondary")
    ChatModel secondary;

    @ConfigProperty(name = "qlawkus.model.secondary-enabled", defaultValue = "false")
    boolean secondaryEnabled;

    @Test
    @Timeout(value = 60, unit = TimeUnit.MINUTES)
    void reportsHowOftenTheAnswerNamesTheTaskAndTheRedReason() {
        assumeTrue(secondaryEnabled, "the resolved provider kind has no secondary chat model "
                + "(qlawkus.model.secondary-enabled=false); set LLM_KIND to a kind that declares one");
        int runs = Integer.getInteger(RUNS_PROPERTY, 1);
        int namingTheTask = 0;
        int namingTheReason = 0;
        for (int run = 0; run < runs; run++) {
            String answer = answer();
            assertFalse(answer.isBlank(), "the model answered with an empty message");
            namingTheTask += names(answer, LongTurnFixture.TASK) ? 1 : 0;
            namingTheReason += names(answer, LongTurnFixture.RED_REASON) ? 1 : 0;
        }
        System.out.println("long-task-live strategy=%s runs=%d names-task=%d/%d names-red-reason=%d/%d"
                .formatted(STRATEGY, runs, namingTheTask, runs, namingTheReason, runs));
    }

    private String answer() {
        ChatMemory memory = profiles.provider("owner").get("long-task-live-" + UUID.randomUUID());
        try {
            memory.add(SystemMessage.from("You are the owner's agent. Work through the task with the tools."));
            memory.add(UserMessage.from("The build is red. Fix " + LongTurnFixture.TASK
                    + " and tell me when it is green."));
            for (LongTurnFixture.Round round : LongTurnFixture.script(LongTurnFixture.FEW_FILES)) {
                String id = "call-" + round.number();
                memory.add(AiMessage.from(ToolExecutionRequest.builder().id(id).name(round.tool())
                        .arguments("{\"path\":\"" + round.path() + "\"}").build()));
                memory.add(ToolExecutionResultMessage.from(id, round.tool(), LongTurnFixture.output(round)));
                memory.messages();
            }
            List<ChatMessage> request = new ArrayList<>(memory.messages());
            request.add(UserMessage.from(QUESTION));
            return secondary.chat(request).aiMessage().text();
        } finally {
            memory.clear();
        }
    }

    private static boolean names(String answer, String expected) {
        return squash(answer).contains(squash(expected));
    }

    private static String squash(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
