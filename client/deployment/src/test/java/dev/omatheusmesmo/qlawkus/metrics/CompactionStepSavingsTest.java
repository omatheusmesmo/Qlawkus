package dev.omatheusmesmo.qlawkus.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.metrics.CompactionSteps.Saving;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkiverse.langchain4j.compaction.CompactionContext;
import io.quarkiverse.langchain4j.compaction.CompactionReport;
import io.quarkiverse.langchain4j.compaction.CompactionStrategy;
import io.quarkiverse.langchain4j.compaction.TokenBudget;
import io.quarkiverse.langchain4j.compaction.TokenCounter;
import io.quarkiverse.langchain4j.compaction.runtime.DefaultCompactionContext;
import io.quarkiverse.langchain4j.compaction.strategies.PipelineStrategy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

/**
 * The compaction pipeline reports its steps only as a note, {@code steps applied (tokens after each)}. These tests
 * run the real upstream {@link PipelineStrategy}, so a change of that note upstream fails here instead of turning
 * the per step meter silently empty.
 */
class CompactionStepSavingsTest {

    private static final TokenCounter BY_LENGTH = message -> ((UserMessage) message).singleText().length();

    private static List<ChatMessage> messages(int tokens) {
        return List.of(UserMessage.from("x".repeat(tokens)));
    }

    private static CompactionStrategy shrinkTo(int tokens) {
        return (conversation, context) -> messages(tokens);
    }

    private static CompactionReport reportOf(List<String> notes, int before, int after) {
        return new CompactionReport("owner-session", "owner", "pipeline", Instant.now(), 10, 4, before, after,
                TokenBudget.of(32_000), Duration.ofMillis(3), notes, false, false);
    }

    private static List<String> runPipeline(Map<String, CompactionStrategy> steps, int startTokens, int target) {
        DefaultCompactionContext context = new DefaultCompactionContext("owner-session",
                new TokenBudget(target * 2, 0, 1.0, 0.5), BY_LENGTH, new IdentityHashMap<>(), owner -> new HashMap<>(),
                Clock.systemUTC());
        new PipelineStrategy(steps).compact(messages(startTokens), context);
        return context.notes();
    }

    @Test
    void thePipelineNoteGivesTheTokensEachStepRemoved() {
        Map<String, CompactionStrategy> steps = new LinkedHashMap<>();
        steps.put("tool-output-pruning", shrinkTo(6_000));
        steps.put("duplicate-collapse", shrinkTo(5_000));
        steps.put("token-window", shrinkTo(900));
        List<String> notes = runPipeline(steps, 10_000, 1_000);

        List<Saving> savings = CompactionSteps.of(reportOf(notes, 10_000, 900));

        assertEquals(List.of(new Saving("tool-output-pruning", 4_000), new Saving("duplicate-collapse", 1_000),
                new Saving("token-window", 4_100)), savings);
        assertEquals(9_100, savings.stream().mapToInt(Saving::tokensSaved).sum());
    }

    @Test
    void stepsThePipelineSkippedBecauseTheHistoryAlreadyFitWereNotRun() {
        Map<String, CompactionStrategy> steps = new LinkedHashMap<>();
        steps.put("tool-output-pruning", shrinkTo(800));
        steps.put("duplicate-collapse", shrinkTo(700));
        List<String> notes = runPipeline(steps, 10_000, 1_000);

        List<Saving> savings = CompactionSteps.of(reportOf(notes, 10_000, 800));

        assertEquals(List.of(new Saving("tool-output-pruning", 9_200)), savings);
    }

    @Test
    void aStepThatGrewTheHistoryIsReportedAsZeroSaved() {
        Map<String, CompactionStrategy> steps = new LinkedHashMap<>();
        steps.put("anchored-summary", shrinkTo(10_500));
        steps.put("token-window", shrinkTo(900));
        List<String> notes = runPipeline(steps, 10_000, 1_000);

        List<Saving> savings = CompactionSteps.of(reportOf(notes, 10_000, 900));

        assertEquals(List.of(new Saving("anchored-summary", 0), new Saving("token-window", 9_600)), savings);
    }

    @Test
    void aReportWithoutAPipelineNoteHasNoStepSavings() {
        assertTrue(CompactionSteps.of(reportOf(List.of("token-window: kept 4 messages"), 10, 5)).isEmpty());
        assertTrue(CompactionSteps.of(reportOf(List.of(), 10, 5)).isEmpty());
    }

    @Test
    void aNoteThatDoesNotParseIsIgnoredInsteadOfBreakingTheReport() {
        List<String> notes = List.of("pipeline: steps applied (tokens after each): [oops, =5, a b=3, ok-step=oops]");

        assertTrue(CompactionSteps.of(reportOf(notes, 100, 50)).isEmpty());
    }

    @Test
    void oneUnreadableEntryDropsTheWholeNoteBecauseTheLaterBaselinesWouldShift() {
        List<String> notes = List.of(
                "pipeline: steps applied (tokens after each): [tool-output-pruning=6000, oops, token-window=900]");

        assertTrue(CompactionSteps.of(reportOf(notes, 10_000, 900)).isEmpty());
    }

    @Test
    void theMeterCountsEachStepUnderItsProfileAndTheLogLineNamesThem() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);
        List<String> logged = new ArrayList<>();
        Logger logger = Logger.getLogger(AgentMeters.class.getName());
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                Object[] parameters = record.getParameters();
                logged.add(parameters == null || parameters.length == 0 ? record.getMessage()
                        : String.format(record.getMessage(), parameters));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(handler);
        List<String> notes = List.of(
                "pipeline: steps applied (tokens after each): [tool-output-pruning=6000, token-window=900]",
                "tool-output-pruning: pruned the output of read_file for /home/owner/secret-plan.txt");
        try {
            meters.onCompaction(reportOf(notes, 10_000, 900));
        } finally {
            logger.removeHandler(handler);
        }

        assertEquals(4_000.0, registry.get(AgentMeters.MEMORY_COMPACTION_STEP_TOKENS_SAVED)
                .tag("profile", "owner").tag("step", "tool-output-pruning").counter().count());
        assertEquals(5_100.0, registry.get(AgentMeters.MEMORY_COMPACTION_STEP_TOKENS_SAVED)
                .tag("profile", "owner").tag("step", "token-window").counter().count());
        String line = String.join("\n", logged);
        assertTrue(line.contains("tool-output-pruning=4000"), line);
        assertTrue(line.contains("token-window=5100"), line);
        assertFalse(line.contains("secret-plan"), line);
        registry.getMeters().forEach(meter -> meter.getId().getTags()
                .forEach(tag -> assertFalse(tag.getValue().contains("secret-plan"), tag.getValue())));
    }
}
