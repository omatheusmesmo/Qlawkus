package dev.omatheusmesmo.qlawkus.agent.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;
import io.quarkiverse.langchain4j.compaction.CompactionInvariants;
import io.quarkiverse.langchain4j.compaction.CompactionMessages;
import io.quarkiverse.langchain4j.compaction.Conversation;
import io.quarkiverse.langchain4j.compaction.TokenBudget;
import io.quarkiverse.langchain4j.compaction.TokenCounter;
import io.quarkiverse.langchain4j.compaction.runtime.DefaultCompactionContext;
import io.quarkiverse.langchain4j.compaction.strategies.AnchoredSummaryStrategy;

class CheckpointNeedsNoModelTest {

    private static final String CONVERSATION = "owner-no-model";
    private static final TokenCounter BY_CHARS = message -> CompactionMessages.text(message).length();

    @Test
    void producingCheckpointsAndAnchoringSingleTurnCompactionMakesNoModelCall() {
        AtomicInteger summarizerCalls = new AtomicInteger();
        TaskLedgers ledgers = new TaskLedgers(
                TaskLedgers.Settings.defaults(), TestRedactors.withNoConfiguredSecrets());
        List<ChatMessage> history = new ArrayList<>();
        history.add(SystemMessage.from("You are the owner assistant."));
        history.add(UserMessage.from("Refactor ReminderService."));

        for (int round = 1; round <= 50; round++) {
            ToolExecutionRequest call = ToolExecutionRequest.builder()
                    .id("call-" + round)
                    .name(round % 5 == 0 ? "editFile" : "readFile")
                    .arguments("{\"path\":\"src/File" + (round % 6) + ".java\"}")
                    .build();
            String output = "payload-" + round + " " + "z".repeat(200);
            ledgers.record(CONVERSATION, call, output, false);
            history.add(AiMessage.from(List.of(call)));
            history.add(ToolExecutionResultMessage.from(call, output));
        }

        CheckpointAnchoredSummaryStrategy strategy = new CheckpointAnchoredSummaryStrategy(
                new AnchoredSummaryStrategy.Options(0, 6, 250),
                (previousSummary, messages, maxWords) -> {
                    summarizerCalls.incrementAndGet();
                    return "unused";
                },
                ledgers);

        DefaultCompactionContext context = new DefaultCompactionContext(
                CONVERSATION,
                new TokenBudget(3_000, 0, 0.7, 0.5),
                BY_CHARS,
                new IdentityHashMap<>(),
                owner -> new HashMap<>(),
                Clock.systemUTC());

        List<ChatMessage> compacted = strategy.compact(Conversation.parse(history), context);
        CompactionInvariants.verify(history, compacted);

        assertEquals(0, summarizerCalls.get());
        assertEquals(List.of(25, 50), ledgers.checkpointRounds(CONVERSATION));
        String rendered = compacted.stream()
                .filter(CompactionMessages::isSummary)
                .map(CompactionMessages::text)
                .collect(Collectors.joining("\n"));
        assertTrue(rendered.contains("## Objective"), rendered);
        assertTrue(rendered.contains("Refactor ReminderService."), rendered);
    }
}
