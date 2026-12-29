package dev.omatheusmesmo.qlawkus.guard.canary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolExecutor;

class CanaryToolExecutorTest {

    private static final ToolExecutionRequest CALL = ToolExecutionRequest.builder().name("fetchUrl").arguments("{}").build();

    private final ToolExecutor tool = mock(ToolExecutor.class);
    private final CanaryAlarm alarm = mock(CanaryAlarm.class);
    private final CanaryToolExecutor guarded = new CanaryToolExecutor("fetchUrl", tool, alarm);

    @Test
    void aRefusedCallDoesNotReachTheToolOnEitherEntry() {
        when(alarm.stops("fetchUrl", "{}", "talk")).thenReturn(true);
        when(alarm.stops("fetchUrl", "{}", null)).thenReturn(true);

        assertEquals(CanaryToolExecutor.REFUSAL, guarded.execute(CALL, "talk"));
        assertEquals(CanaryToolExecutor.REFUSAL, guarded.executeWithContext(CALL, null).resultText());

        verify(tool, never()).execute(any(), any());
        verify(tool, never()).executeWithContext(any(), any());
    }

    @Test
    void anyOtherCallDoes() {
        when(tool.execute(CALL, "talk")).thenReturn("page");

        assertEquals("page", guarded.execute(CALL, "talk"));
    }
}
