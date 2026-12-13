package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.omatheusmesmo.qlawkus.testing.LongTurnFixture;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.quarkiverse.langchain4j.ModelName;
import io.quarkiverse.langchain4j.compaction.CompactionMessages;
import io.quarkiverse.langchain4j.compaction.CompactionProfiles;
import io.quarkiverse.langchain4j.compaction.CompactionReport;
import io.quarkiverse.langchain4j.compaction.CompactionStrategy;
import io.quarkiverse.langchain4j.compaction.Summarizer;
import io.quarkiverse.langchain4j.compaction.TokenCounter;
import io.quarkiverse.langchain4j.compaction.ToolOutputArchive;
import io.quarkiverse.langchain4j.testing.evaluation.compaction.AnswerModel;
import io.quarkiverse.langchain4j.testing.evaluation.compaction.CompactionEvaluation;
import io.quarkiverse.langchain4j.testing.evaluation.compaction.CompactionEvaluationReport;
import io.quarkiverse.langchain4j.testing.evaluation.compaction.JudgeModel;
import io.quarkiverse.langchain4j.testing.evaluation.compaction.Scenario;
import io.quarkus.arc.properties.IfBuildProperty;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Replays a scripted long agent task through the compaction profiles with no network and no model. The answering
 * model echoes the context it is given, so a recall question is answered correctly exactly when its expected text
 * is verbatim in the compacted context, and the summarizer returns one fixed sentence that names nothing, so a
 * summary can never rescue a fact. The context is read after every tool round, the way the AI service loop reads it
 * before each model call.
 *
 * <p>The stub beans exist only when {@value #FIXTURE_PROPERTY} is set at build time, which only this test's profile
 * does: the beans of a test class are in every test application of the module, and the fixed summarizer would
 * replace the real one in the others.
 *
 * <p>The context window is {@value #CONTEXT_WINDOW} tokens and a tool output is about 5% of it, the ratio of a
 * 6400 token read to the 128000 token window of the production primary model.
 */
@QuarkusTest
@TestProfile(LongTurnCompactionFixtureTest.Profiles.class)
class LongTurnCompactionFixtureTest {

    static final int CONTEXT_WINDOW = 24_000;
    static final String FIXTURE_PROPERTY = "qlawkus.test.long-turn-fixture";
    static final String OWNER = "owner";
    static final String KEEP_TWO = "owner-round-pruning-keep-2";
    static final String KEEP_FIVE = "owner-round-pruning-keep-5";
    private static final Path RESOURCES = Path.of("target", "test-classes", "compaction-evaluation");
    private static final String SUMMARY = "Earlier in this turn the agent used tools and read files.";

    public static class Profiles implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            Map<String, String> config = new LinkedHashMap<>();
            config.put(FIXTURE_PROPERTY, "true");
            config.put(profile(OWNER) + "budget.context-window", String.valueOf(CONTEXT_WINDOW));
            variant(config, KEEP_TWO);
            variant(config, KEEP_FIVE);
            config.put("qlawkus.agent.semantic-extractor.enabled", "false");
            config.put("qlawkus.skills.extractor.enabled", "false");
            config.put("qlawkus.agent.transcript-archive.enabled", "false");
            config.put("qlawkus.agent.ledger.enabled", "false");
            config.put("qlawkus.agent.checkpoint.every-rounds", "0");
            return config;
        }

        private static String profile(String name) {
            return "quarkus.langchain4j.compaction.profiles.\"" + name + "\".";
        }

        private static void variant(Map<String, String> config, String name) {
            config.put(profile(name) + "budget.context-window", String.valueOf(CONTEXT_WINDOW));
            config.put(profile(name) + "strategy", "pipeline");
            config.put(profile(name) + "pipeline.steps",
                    stepOf(name) + ",duplicate-collapse,anchored-summary,token-window");
            for (String key : List.of("tool-output-pruning.keep-last-turns", "tool-output-pruning.min-chars",
                    "tool-output-pruning.preview-chars", "tool-output-pruning.retrieval", "summary.keep-last-turns",
                    "summary.anchor-turns", "summary.max-words", "retention.max-messages", "budget.trigger-ratio",
                    "budget.target-ratio", "budget.reserved-completion-tokens", "verify-invariants")) {
                config.put(profile(name) + key, "${" + profile(OWNER) + key + "}");
            }
        }
    }

    static String stepOf(String profile) {
        return "round-pruning-" + profile;
    }

    @Singleton
    @IfBuildProperty(name = FIXTURE_PROPERTY, stringValue = "true")
    static class Stubs {

        @Produces
        @Singleton
        @Identifier("round-pruning-" + KEEP_TWO)
        CompactionStrategy keepTwo(ToolOutputArchive archive) {
            return new ToolOutputRoundPruningStrategy(new ToolOutputRoundPruningStrategy.Options(2, 1500, 200, false),
                    archive);
        }

        @Produces
        @Singleton
        @Identifier("round-pruning-" + KEEP_FIVE)
        CompactionStrategy keepFive(ToolOutputArchive archive) {
            return new ToolOutputRoundPruningStrategy(new ToolOutputRoundPruningStrategy.Options(5, 1500, 200, false),
                    archive);
        }

        @Produces
        @Singleton
        @ModelName("context-echo")
        ChatModel echo() {
            return new ChatModel() {
                @Override
                public ChatResponse doChat(ChatRequest request) {
                    String context = request.messages().stream().map(CompactionMessages::text)
                            .collect(Collectors.joining("\n"));
                    return ChatResponse.builder().aiMessage(AiMessage.from(context)).build();
                }
            };
        }

        @Produces
        @Singleton
        @ModelName("context-judge")
        ChatModel judge() {
            return new ChatModel() {
                @Override
                public ChatResponse doChat(ChatRequest request) {
                    return ChatResponse.builder()
                            .aiMessage(AiMessage.from("VERDICT: WRONG\nREASON: not in the context")).build();
                }
            };
        }

        @Produces
        @Singleton
        Summarizer summarizer() {
            return (previousSummary, messages, maxWords) -> SUMMARY;
        }
    }

    @ApplicationScoped
    @IfBuildProperty(name = FIXTURE_PROPERTY, stringValue = "true")
    static class Compactions {

        private final Map<String, Integer> byMemory = new ConcurrentHashMap<>();

        void on(@Observes CompactionReport report) {
            byMemory.merge(String.valueOf(report.memoryId()), 1, Integer::sum);
        }

        int of(String memoryId) {
            return byMemory.getOrDefault(memoryId, 0);
        }
    }

    @AnswerModel
    @ModelName("context-echo")
    ChatModel answerer;

    @JudgeModel
    @ModelName("context-judge")
    ChatModel judge;

    @Inject
    CompactionProfiles profiles;

    @Inject
    TokenCounter counter;

    @Inject
    Compactions compactions;

    record Run(int compactions, long promptTokens, int roundsMissingAnOutput, int forcedRereads, int finalTokens) {
    }

    @BeforeAll
    static void writeFixtures() {
        LongTurnFixture.write(RESOURCES, LongTurnFixture.LONG_TURN, 1, LongTurnFixture.FEW_FILES);
        LongTurnFixture.write(RESOURCES, LongTurnFixture.LONG_TURN_MANY_FILES, 1, LongTurnFixture.MANY_FILES);
        LongTurnFixture.write(RESOURCES, LongTurnFixture.MULTI_TURN, LongTurnFixture.ROUNDS, LongTurnFixture.FEW_FILES);
    }

    /**
     * Reads the context after every tool round and counts the rounds in which an output among the last
     * {@value LongTurnFixture#LAST_ROUNDS_KEPT} rounds is no longer verbatim in it, and the reads of a file that no
     * edit changed since it was last read while that earlier output had already left the context.
     */
    Run replay(String profile, String fixture, int files) {
        Scenario scenario = Scenario.load("compaction-evaluation/" + fixture + ".jsonl",
                "compaction-evaluation/" + fixture + "-questions.json");
        List<LongTurnFixture.Round> script = LongTurnFixture.script(files);
        String memoryId = fixture + "/" + profile + "/" + UUID.randomUUID();
        ChatMemory memory = profiles.provider(profile).get(memoryId);
        long prompt = 0;
        int index = 0;
        int roundsMissing = 0;
        int forced = 0;
        int finalTokens = 0;
        String previousContext = "";
        Set<String> readBefore = new HashSet<>();
        for (ChatMessage message : scenario.messages()) {
            memory.add(message);
            if (!(message instanceof ToolExecutionResultMessage)) {
                continue;
            }
            LongTurnFixture.Round round = script.get(index++);
            List<ChatMessage> view = memory.messages();
            int tokens = counter.count(view);
            prompt += tokens;
            finalTokens = tokens;
            String context = view.stream().map(CompactionMessages::text).collect(Collectors.joining("\n"));
            if (round.isRead()) {
                if (readBefore.contains(round.contentTag()) && !previousContext.contains(round.contentTag())) {
                    forced++;
                }
                readBefore.add(round.contentTag());
            }
            boolean missing = false;
            for (int k = Math.max(1, round.number() - LongTurnFixture.LAST_ROUNDS_KEPT + 1); k <= round.number();
                    k++) {
                if (script.get(k - 1).isLarge() && !context.contains(LongTurnFixture.fact(k))) {
                    missing = true;
                }
            }
            roundsMissing += missing ? 1 : 0;
            previousContext = context;
        }
        memory.clear();
        return new Run(compactions.of(memoryId), prompt, roundsMissing, forced, finalTokens);
    }

    private static List<Integer> shape(Run run) {
        return List.of(run.compactions(), run.roundsMissingAnOutput(), run.forcedRereads());
    }

    @Test
    void withOneUserTurnPerRoundTheOwnerPipelineAndRoundPruningWithTheSameWindowAgreeExactly() {
        Run owner = replay(OWNER, LongTurnFixture.MULTI_TURN, LongTurnFixture.FEW_FILES);
        Run roundPruning = replay(KEEP_TWO, LongTurnFixture.MULTI_TURN, LongTurnFixture.FEW_FILES);

        assertEquals(owner, roundPruning);
    }

    @Test
    void roundPruningOfASingleLongTurnCutsCompactionsByLessThanHalfAndForcesRereads() {
        Run owner = replay(OWNER, LongTurnFixture.LONG_TURN, LongTurnFixture.FEW_FILES);
        Run keepTwo = replay(KEEP_TWO, LongTurnFixture.LONG_TURN, LongTurnFixture.FEW_FILES);
        Run keepFive = replay(KEEP_FIVE, LongTurnFixture.LONG_TURN, LongTurnFixture.FEW_FILES);

        assertEquals(List.of(5, 0, 1), shape(owner));
        assertEquals(List.of(3, 9, 8), shape(keepTwo));
        assertEquals(List.of(4, 0, 6), shape(keepFive));
        assertTrue(keepTwo.promptTokens() < keepFive.promptTokens() && keepFive.promptTokens() < owner.promptTokens());
        assertTrue(keepTwo.compactions() * 2 > owner.compactions() && keepFive.compactions() * 2 > owner.compactions());
    }

    @Test
    void withFifteenFilesEveryProfileRereadsAndTheRoundPruningVariantsStillRereadMoreThanTheOwnerPipeline() {
        Run owner = replay(OWNER, LongTurnFixture.LONG_TURN_MANY_FILES, LongTurnFixture.MANY_FILES);
        Run keepTwo = replay(KEEP_TWO, LongTurnFixture.LONG_TURN_MANY_FILES, LongTurnFixture.MANY_FILES);
        Run keepFive = replay(KEEP_FIVE, LongTurnFixture.LONG_TURN_MANY_FILES, LongTurnFixture.MANY_FILES);

        assertEquals(List.of(5, 0, 14), shape(owner));
        assertEquals(List.of(3, 9, 17), shape(keepTwo));
        assertEquals(List.of(4, 0, 17), shape(keepFive));
    }

    private static List<String> notRecalled(CompactionEvaluationReport report, String view) {
        return report.answers().stream()
                .filter(answer -> answer.view().equals(view)
                        && answer.grade() != CompactionEvaluationReport.Grade.CORRECT)
                .map(CompactionEvaluationReport.Answer::question).distinct().toList();
    }

    private static void assertEveryProfileKeepsTheTaskAndLosesTheRedReasonAndRoundThree(
            CompactionEvaluationReport report) {
        assertTrue(report.results().stream().allMatch(result -> result.fallbacks() == 0));
        for (String profile : List.of(OWNER, KEEP_TWO, KEEP_FIVE)) {
            assertEquals(List.of(LongTurnFixture.ASK_RED_REASON, LongTurnFixture.ASK_ROUND_THREE),
                    notRecalled(report, profile), profile);
        }
    }

    @CompactionEvaluation(conversation = "compaction-evaluation/multi-turn.jsonl",
            questions = "compaction-evaluation/multi-turn-questions.json", profiles = {OWNER, KEEP_TWO, KEEP_FIVE},
            minSavings = 0.4)
    void withOneUserTurnPerRoundEveryProfileKeepsTheTaskAndLosesTheRedReason(CompactionEvaluationReport report) {
        assertEveryProfileKeepsTheTaskAndLosesTheRedReasonAndRoundThree(report);
    }

    @CompactionEvaluation(conversation = "compaction-evaluation/long-turn.jsonl",
            questions = "compaction-evaluation/long-turn-questions.json", profiles = {OWNER, KEEP_TWO, KEEP_FIVE},
            minSavings = 0.4)
    void withASingleLongTurnEveryProfileKeepsTheTaskAndLosesTheRedReason(CompactionEvaluationReport report) {
        assertEveryProfileKeepsTheTaskAndLosesTheRedReasonAndRoundThree(report);
    }
}
