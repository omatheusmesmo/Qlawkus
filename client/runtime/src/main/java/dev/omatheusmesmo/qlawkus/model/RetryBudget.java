package dev.omatheusmesmo.qlawkus.model;

import java.time.Duration;

/**
 * The upper bound for all attempts of one model call on one tier, read from {@code
 * qlawkus.model.retry-max-duration}. SmallRye Fault Tolerance refuses a retry whose maximum duration is
 * not greater than its delay, and the guards are built when the application starts, so a bad value is
 * reported here with the property names instead of stopping the boot with the library's wording.
 */
final class RetryBudget {

    private RetryBudget() {
    }

    /** The configured maximum duration, which must exceed the initial retry delay. */
    static Duration of(ModelFallbackConfig config) {
        Duration maxDuration = config.retryMaxDuration();
        if (maxDuration.compareTo(config.retryInitialDelay()) <= 0) {
            throw new IllegalArgumentException(("qlawkus.model.retry-max-duration (%s) must be longer than "
                    + "qlawkus.model.retry-initial-delay (%s), or no retry could ever run.")
                    .formatted(maxDuration, config.retryInitialDelay()));
        }
        return maxDuration;
    }
}
