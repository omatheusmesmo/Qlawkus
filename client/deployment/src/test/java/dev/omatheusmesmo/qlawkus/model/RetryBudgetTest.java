package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class RetryBudgetTest {

    @Test
    void aDurationLongerThanTheInitialDelayIsUsedAsConfigured() {
        assertEquals(Duration.ofMinutes(5), RetryBudget.of(config(Duration.ofMinutes(5), Duration.ofSeconds(30))));
    }

    @Test
    void aDurationNotLongerThanTheInitialDelayIsRefusedNamingBothProperties() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> RetryBudget.of(config(Duration.ofSeconds(30), Duration.ofSeconds(30))));

        assertTrue(refused.getMessage().contains("qlawkus.model.retry-max-duration"), refused.getMessage());
        assertTrue(refused.getMessage().contains("qlawkus.model.retry-initial-delay"), refused.getMessage());
    }

    private static ModelFallbackConfig config(Duration maxDuration, Duration initialDelay) {
        ModelFallbackConfig config = mock(ModelFallbackConfig.class);
        when(config.retryMaxDuration()).thenReturn(maxDuration);
        when(config.retryInitialDelay()).thenReturn(initialDelay);
        return config;
    }
}
