package dev.omatheusmesmo.qlawkus.agent;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import dev.omatheusmesmo.qlawkus.testing.LongTurnFixture;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.arc.properties.IfBuildProperty;

/**
 * Test tools that answer a call with the output {@link LongTurnFixture} scripts for the round it is in, whatever
 * the arguments are: the scripted model asks for the rounds in order, so the n-th call is round n. The build
 * starts its output with the exit code line of {@code runCommand}, so the task ledger reads it as a command.
 */
@QlawTool
@ApplicationScoped
@IfBuildProperty(name = LongTurnCompactionFixtureTest.FIXTURE_PROPERTY, stringValue = "true")
public class LongTaskTools {

    private final Map<String, AtomicInteger> callsByConversation = new ConcurrentHashMap<>();
    private final Map<String, Runnable> beforeLastRound = new ConcurrentHashMap<>();
    private final List<LongTurnFixture.Round> script = List.copyOf(LongTurnFixture.script(LongTurnFixture.FEW_FILES));

    void clear(String conversation) {
        callsByConversation.remove(conversation);
        beforeLastRound.remove(conversation);
    }

    void beforeFinalRoundResult(String conversation, Runnable hook) {
        beforeLastRound.put(conversation, hook);
    }

    int calls(String conversation) {
        AtomicInteger counter = callsByConversation.get(conversation);
        return counter == null ? 0 : counter.get();
    }

    @Tool("Test tool: reads a file of the project.")
    public String taskReadFile(String path, @ToolMemoryId Object memoryId) {
        return next(String.valueOf(memoryId));
    }

    @Tool("Test tool: edits a file of the project.")
    public String taskEditFile(String path, @ToolMemoryId Object memoryId) {
        return next(String.valueOf(memoryId));
    }

    @Tool("Test tool: runs the build of the project.")
    public String taskRunBuild(String path, @ToolMemoryId Object memoryId) {
        String output = next(String.valueOf(memoryId));
        return "Exit code: " + (output.contains(LongTurnFixture.RED_REASON) ? 1 : 0) + "\n" + output;
    }

    private String next(String conversation) {
        int index = callsByConversation.computeIfAbsent(conversation, ignored -> new AtomicInteger()).getAndIncrement();
        if (index >= script.size()) {
            throw new IllegalStateException("LongTaskTools called " + (index + 1)
                    + " times, but script has only " + script.size() + " rounds");
        }
        if (index + 1 == script.size()) {
            Runnable hook = beforeLastRound.remove(conversation);
            if (hook != null) {
                hook.run();
            }
        }
        return LongTurnFixture.output(script.get(index));
    }
}
