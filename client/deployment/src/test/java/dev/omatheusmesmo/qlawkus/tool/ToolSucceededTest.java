package dev.omatheusmesmo.qlawkus.tool;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import jakarta.enterprise.event.Event;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolContext;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolWrapper;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.MeteredToolExecutor;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * Only a call that did what it was asked is announced, for the tools of an extension and for the ones the AI service
 * declares, which take different ways.
 */
class ToolSucceededTest {

    private static final ToolExecutionRequest REQUEST = ToolExecutionRequest.builder().id("1").name("probe").arguments("{}")
            .build();
    private static final InvocationContext CONTEXT = InvocationContext.builder().chatMemoryId("rest:1").build();

    private final List<String> announced = new ArrayList<>();

    private void extensionTool(Supplier<ToolExecutionResult> call) {
        ToolExecutor tool = new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                return call.get().resultText();
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                return call.get();
            }
        };
        SecretRedactor redactor = mock(SecretRedactor.class);
        when(redactor.redact(any())).thenAnswer(text -> text.getArgument(0));
        new MeteredToolExecutor("probe", tool, AgentMeters.disabled(), redactor, announced::add)
                .executeWithContext(REQUEST, CONTEXT);
    }

    private void serviceTool(Supplier<ToolExecutionResult> call) {
        StreamedToolContext streamed = mock(StreamedToolContext.class);
        when(streamed.enter(any())).thenReturn(StreamedToolContext.Entered.NONE);
        ToolSuccesses successes = new ToolSuccesses(null) {
            @Override
            public void announce(String tool) {
                announced.add(tool);
            }
        };
        new StreamedToolWrapper(streamed, successes).wrap(REQUEST, CONTEXT, (request, context) -> call.get(), null);
    }

    private static ToolExecutionResult answer(boolean error) {
        return ToolExecutionResult.builder().isError(error).resultText("text").build();
    }

    private static ToolExecutionResult reporting(ToolOutcome outcome) {
        ToolCallOutcome.report(outcome);
        return answer(false);
    }

    @Test
    void aCallThatWorkedIsAnnouncedOnce() {
        extensionTool(() -> answer(false));
        serviceTool(() -> answer(false));

        assertEquals(List.of("probe", "probe"), announced);
    }

    @Test
    void aCallThatFailedWasRefusedOrWaitsForTheOwnerIsNot() {
        List<Supplier<ToolExecutionResult>> calls = List.of(() -> answer(true), () -> reporting(ToolOutcome.ERROR),
                () -> reporting(ToolOutcome.HELD), () -> reporting(ToolOutcome.REFUSED));
        calls.forEach(this::extensionTool);
        calls.forEach(this::serviceTool);
        Supplier<ToolExecutionResult> broken = () -> {
            throw new IllegalStateException("down");
        };
        assertThrows(IllegalStateException.class, () -> extensionTool(broken));
        assertThrows(IllegalStateException.class, () -> serviceTool(broken));

        assertEquals(List.of(), announced);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anObserverThatFailsDoesNotFailTheCall() {
        Event<ToolSucceeded> events = mock(Event.class);
        doThrow(new IllegalStateException("disk full")).when(events).fire(any());

        ToolSuccesses successes = new ToolSuccesses(events);

        assertDoesNotThrow(() -> successes.announce("probe"));
        verify(events).fire(any());
    }
}
