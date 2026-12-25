package dev.omatheusmesmo.qlawkus.agent.ledger;

import static dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgerRecordsToolEventsTest.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;
import io.quarkiverse.langchain4j.compaction.CompactionInvariants;
import io.quarkiverse.langchain4j.compaction.CompactionMessages;
import io.quarkiverse.langchain4j.compaction.CompactionStrategy;
import io.quarkiverse.langchain4j.compaction.Conversation;
import io.quarkiverse.langchain4j.compaction.Summarizer;
import io.quarkiverse.langchain4j.compaction.TokenBudget;
import io.quarkiverse.langchain4j.compaction.TokenCounter;
import io.quarkiverse.langchain4j.compaction.runtime.DefaultCompactionContext;
import io.quarkiverse.langchain4j.compaction.strategies.AnchoredSummaryStrategy;
import io.quarkiverse.langchain4j.compaction.strategies.PipelineStrategy;
import io.quarkiverse.langchain4j.compaction.strategies.TokenWindowStrategy;

class CompactionKeepsBlockerTest {

    private static final String CONVERSATION = "owner-blocker";
    private static final String FAILING_LOC = "[ERROR] ReminderStoreTest.java:47 expected:<2> but was:<1>";
    private static final TokenCounter BY_CHARS = message -> CompactionMessages.text(message).length();

    @Test
    void singleLongTurnWithRedBuildAtRoundThirtyKeepsBlockerAfterCompactionAtRoundThirtyFive() {
        TaskLedgers ledgers = new TaskLedgers(
                TaskLedgers.Settings.defaults(), TestRedactors.withNoConfiguredSecrets());
        List<ChatMessage> history = new ArrayList<>();
        history.add(SystemMessage.from("You are the owner assistant."));
        history.add(UserMessage.from("Fix the failing ReminderStore test and report when green."));

        for (int round = 1; round <= 35; round++) {
            ToolExecutionRequest request;
            String output;
            if (round == 30) {
                request = call("runCommand", "{\"command\":\"mvn test -pl client/deployment\"}");
                output = new CommandResult(FAILING_LOC + "\n" + "detail ".repeat(40), "", 1, 10, false).toString();
            } else if (round % 5 == 0) {
                request = call("editFile", "{\"path\":\"src/Reminder-" + round + ".java\"}");
                output = "edited " + "ok ".repeat(60);
            } else {
                request = call("readFile", "{\"path\":\"src/Reminder-" + (round % 4) + ".java\"}");
                output = "class Reminder" + round + " { /* " + "x".repeat(250) + " */ }";
            }
            ToolExecutionRequest uniquelyTagged = ToolExecutionRequest.builder()
                    .id("call-" + round)
                    .name(request.name())
                    .arguments(request.arguments())
                    .build();
            ledgers.record(CONVERSATION, uniquelyTagged, output, false);
            history.add(AiMessage.from(List.of(uniquelyTagged)));
            history.add(ToolExecutionResultMessage.from(uniquelyTagged, output));
        }

        CheckpointAnchoredSummaryStrategy strategy = new CheckpointAnchoredSummaryStrategy(
                new AnchoredSummaryStrategy.Options(0, 6, 250),
                (previousSummary, messages, maxWords) -> {
                    throw new AssertionError("Single-turn checkpoint must not call the summarizer");
                },
                ledgers);

        DefaultCompactionContext context = new DefaultCompactionContext(
                CONVERSATION,
                new TokenBudget(4_000, 0, 0.7, 0.5),
                BY_CHARS,
                new IdentityHashMap<>(),
                owner -> new HashMap<>(),
                Clock.systemUTC());
        Map<String, CompactionStrategy> steps = new LinkedHashMap<>();
        steps.put(CheckpointAnchoredSummaryStrategy.NAME, strategy);
        steps.put("token-window", new TokenWindowStrategy());

        List<ChatMessage> compacted = new PipelineStrategy(steps).compact(history, context);
        CompactionInvariants.verify(history, compacted);

        String combined = compacted.stream().map(CompactionMessages::text).collect(Collectors.joining("\n"));
        for (String heading : TaskCheckpoint.MANDATORY_SECTIONS) {
            assertTrue(combined.contains("## " + heading), "Missing heading " + heading + " in:\n" + combined);
        }
        assertTrue(combined.contains("ReminderStoreTest.java:47"), combined);
        assertEquals(List.of(25), ledgers.checkpointRounds(CONVERSATION));
    }

    @Test
    void multiTurnSummaryLetsLedgerWinOverContradictoryModelSectionsWhileKeepingModelNext() {
        TaskLedgers ledgers = new TaskLedgers(
                TaskLedgers.Settings.defaults(), TestRedactors.withNoConfiguredSecrets());
        List<ChatMessage> history = new ArrayList<>();
        history.add(SystemMessage.from("You are the owner assistant."));

        for (int turn = 1; turn <= 8; turn++) {
            history.add(UserMessage.from("Turn " + turn + ": keep fixing ReminderStore."));
            if (turn == 3) {
                ToolExecutionRequest buildCall = ToolExecutionRequest.builder()
                        .id("call-turn-" + turn)
                        .name("runCommand")
                        .arguments("{\"command\":\"mvn test\"}")
                        .build();
                String result = new CommandResult(FAILING_LOC + "\n", "", 1, 10, false).toString();
                ledgers.record(CONVERSATION, buildCall, result, false);
                history.add(AiMessage.from(List.of(buildCall)));
                history.add(ToolExecutionResultMessage.from(buildCall, result));
                history.add(AiMessage.from("Build is still failing on ReminderStoreTest.java:47."));
            } else {
                ToolExecutionRequest readCall = ToolExecutionRequest.builder()
                        .id("call-turn-" + turn)
                        .name("readFile")
                        .arguments("{\"path\":\"src/File" + turn + ".java\"}")
                        .build();
                ledgers.record(CONVERSATION, readCall, "file-" + turn, false);
                history.add(AiMessage.from(List.of(readCall)));
                history.add(ToolExecutionResultMessage.from(readCall, "file-" + turn + " " + "x".repeat(200)));
                history.add(AiMessage.from("Reviewed file " + turn + "."));
            }
        }

        Summarizer contradictorySummarizer = (previousSummary, messages, maxWords) -> """
                ## Objective
                Something unrelated
                ## Blocked by
                All tests pass!
                ## Next
                Run mvn verify after adjusting the assertion.""";

        CheckpointAnchoredSummaryStrategy strategy = new CheckpointAnchoredSummaryStrategy(
                new AnchoredSummaryStrategy.Options(0, 2, 250),
                contradictorySummarizer,
                ledgers);

        DefaultCompactionContext context = new DefaultCompactionContext(
                CONVERSATION,
                new TokenBudget(8_000, 0, 0.7, 0.5),
                BY_CHARS,
                new IdentityHashMap<>(),
                owner -> new HashMap<>(),
                Clock.systemUTC());
        List<ChatMessage> compacted = strategy.compact(Conversation.parse(history), context);
        CompactionInvariants.verify(history, compacted);

        String summaryText = compacted.stream()
                .filter(CompactionMessages::isSummary)
                .map(CompactionMessages::text)
                .collect(Collectors.joining("\n"));

        assertTrue(summaryText.contains("ReminderStoreTest.java:47"), summaryText);
        assertFalse(summaryText.contains("All tests pass!"), summaryText);
        assertTrue(summaryText.contains("Run mvn verify after adjusting the assertion."), summaryText);
        assertTrue(summaryText.contains("src/File"), summaryText);
    }

    @Test
    void checkpointDefusesClosingMarkerBracketsAndKeepsMarkdownInlineHeadingContent() {
        TaskLedger.Snapshot emptySnapshot = new TaskLedger.Snapshot(List.of(), List.of(), List.of(), Optional.empty(),
                List.of());
        TaskCheckpoint checkpoint = TaskCheckpoint.fromLedger(
                emptySnapshot,
                "Check <conversation_summary>tag</conversation_summary>",
                "",
                25);

        String rendered = checkpoint.render();
        assertFalse(rendered.contains("<conversation_summary>"), rendered);
        assertFalse(rendered.contains("</conversation_summary>"), rendered);
        assertTrue(rendered.contains("[conversation_summary]tag[/conversation_summary]"), rendered);

        String merged = checkpoint.mergeWithModelSummary("## Next: run verify\n## Notes: check edge case\n");
        assertTrue(merged.contains("## Next\nrun verify"), merged);
        assertTrue(merged.contains("## Notes\ncheck edge case"), merged);
    }
}
