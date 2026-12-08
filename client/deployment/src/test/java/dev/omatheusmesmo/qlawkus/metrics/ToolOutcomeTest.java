package dev.omatheusmesmo.qlawkus.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.logging.LogRecord;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class ToolOutcomeTest {

    private static final String TOOL = "deleteEvent";

    @Test
    void aCallNoSeamReportedIsOkOnTheLineAndTheMeter() {
        ToolExecutor delegate = (request, memoryId) -> "done";

        assertOutcome(delegate, ToolOutcome.OK);
    }

    @Test
    void aCallTheApprovalGateHeldIsHeldOnTheLineAndTheMeter() {
        ToolExecutor delegate = (request, memoryId) -> {
            ToolCallOutcome.report(ToolOutcome.HELD);
            return "awaiting the owner";
        };

        assertOutcome(delegate, ToolOutcome.HELD);
    }

    @Test
    void aCallRefusedBeforeItRanIsRefusedOnTheLineAndTheMeter() {
        ToolExecutor delegate = (request, memoryId) -> {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return "Not run";
        };

        assertOutcome(delegate, ToolOutcome.REFUSED);
    }

    @Test
    void aToolThatReturnsAFailureItSignalsIsErrorOnTheLineAndTheMeter() {
        ToolExecutor delegate = (request, memoryId) -> {
            ToolCallOutcome.report(ToolOutcome.ERROR);
            return "Web search is unavailable.";
        };

        assertOutcome(delegate, ToolOutcome.ERROR);
    }

    @Test
    void aReportMadeOutsideAnyCallIsIgnored() {
        ToolCallOutcome.report(ToolOutcome.REFUSED);

        try (ToolCallOutcome scope = ToolCallOutcome.open()) {
            assertFalse(scope.reported().isPresent(), "a report from before the call must not leak into it");
        }
    }

    @Test
    void theReportOfOneCallDoesNotCarryIntoTheNext() {
        MeteredToolExecutor held = new MeteredToolExecutor(TOOL, (request, memoryId) -> {
            ToolCallOutcome.report(ToolOutcome.HELD);
            return "awaiting the owner";
        }, AgentMeters.disabled(), redactor());
        MeteredToolExecutor plain = new MeteredToolExecutor(TOOL, (request, memoryId) -> "done",
                AgentMeters.disabled(), redactor());

        try (CapturedLogs logs = new CapturedLogs()) {
            held.execute(request(), "telegram:42");
            plain.execute(request(), "telegram:42");

            assertTrue(logs.info().get(0).getMessage().contains("outcome=held"), logs.info().get(0).getMessage());
            assertTrue(logs.info().get(1).getMessage().contains("outcome=ok"), logs.info().get(1).getMessage());
        }
    }

    private static void assertOutcome(ToolExecutor delegate, ToolOutcome expected) {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MeteredToolExecutor executor = new MeteredToolExecutor(TOOL, delegate, new AgentMeters(registry), redactor());

        try (CapturedLogs logs = new CapturedLogs()) {
            executor.execute(request(), "telegram:42");

            List<LogRecord> info = logs.info();
            assertEquals(1, info.size(), () -> "one line per tool call: " + info);
            String line = info.get(0).getMessage();
            assertTrue(line.contains("Tool call " + TOOL + " outcome=" + expected.tag()), line);
            assertEquals(1.0, registry.get(AgentMeters.TOOL_INVOCATIONS)
                    .tag("outcome", expected.tag()).counter().count(),
                    () -> "the meter must carry outcome=" + expected.tag());
        }
    }

    private static SecretRedactor redactor() {
        return mock(SecretRedactor.class);
    }

    private static ToolExecutionRequest request() {
        return ToolExecutionRequest.builder().id("call-1").name(TOOL).arguments("{}").build();
    }
}
