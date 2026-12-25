package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

import jakarta.ws.rs.ProcessingException;

import org.junit.jupiter.api.Test;

class ModelTimeoutExceptionTest {

    @Test
    void aTimeoutAnywhereInTheCauseChainIsRecognised() {
        assertTrue(ModelTimeoutException.isTimeout(new ProcessingException(new TimeoutException("slow"))));
    }

    @Test
    void anInterruptedWaitIsATimeoutBecauseTheNativeClientReportsItThatWay() {
        assertTrue(ModelTimeoutException.isTimeout(new ProcessingException(new InterruptedException())));
    }

    @Test
    void anInterruptOfTheThreadItselfIsNotATimeout() {
        assertFalse(ModelTimeoutException.isTimeout(new RuntimeException(new InterruptedException())));
    }

    @Test
    void aRefusedConnectionIsNotATimeoutSoItKeepsRetrying() {
        assertFalse(ModelTimeoutException.isTimeout(new ProcessingException(new ConnectException("refused"))));
    }

    @Test
    void guardingRethrowsAFailureWithoutATimeoutUnchanged() {
        RuntimeException failure = new IllegalStateException("bad request");

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> ModelTimeoutException.guarding(() -> {
            throw failure;
        }));

        assertSame(failure, thrown);
    }

    @Test
    void guardingRethrowsATimeoutAsTheTypeTheRetryAbortsOn() {
        assertThrows(ModelTimeoutException.class, () -> ModelTimeoutException.guarding(() -> {
            throw new ProcessingException(new TimeoutException("slow"));
        }));
    }
}
