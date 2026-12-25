package dev.omatheusmesmo.qlawkus.model;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import io.quarkus.logging.Log;
import io.smallrye.faulttolerance.api.CustomBackoffStrategy;

/**
 * SmallRye retry backoff strategy that paces retries using provider {@code Retry-After} or rate
 * limit reset headers when present, capped by {@code retryMaxDelay} and the remaining call retry
 * budget ({@code retryMaxDuration}), falling back to exponential backoff when no header applies.
 */
final class RateLimitAwareBackoff implements CustomBackoffStrategy {

    private final long maxDelayMs;
    private final long maxDurationMs;
    private final Clock clock;
    private final long defaultInitialDelayMs;

    /**
     * One retry sequence per calling thread. SmallRye builds this strategy once per guard and shares it across
     * concurrent calls, so the sequence state must not live in the instance itself.
     */
    private final ThreadLocal<Sequence> sequence;

    RateLimitAwareBackoff(Duration initialDelay, Duration maxDelay, Duration maxDuration) {
        this(initialDelay, maxDelay, maxDuration, Clock.systemUTC());
    }

    RateLimitAwareBackoff(Duration initialDelay, Duration maxDelay, Duration maxDuration, Clock clock) {
        this.defaultInitialDelayMs = Math.max(0L, initialDelay.toMillis());
        this.maxDelayMs = Math.max(0L, maxDelay.toMillis());
        this.maxDurationMs = Math.max(0L, maxDuration.toMillis());
        this.clock = clock != null ? clock : Clock.systemUTC();
        Instant created = this.clock.instant();
        long initialMs = this.defaultInitialDelayMs;
        this.sequence = ThreadLocal.withInitial(() -> new Sequence(created, initialMs));
    }

    @Override
    public void init(long initialDelayInMillis) {
        long initialMs = initialDelayInMillis > 0 ? initialDelayInMillis : defaultInitialDelayMs;
        sequence.set(new Sequence(clock.instant(), initialMs));
    }

    @Override
    public long nextDelayInMillis(Throwable exception) {
        Sequence current = sequence.get();
        long elapsedMs = Math.max(0L, Duration.between(current.startedAt, clock.instant()).toMillis());
        long remainingBudgetMs = Math.max(0L, maxDurationMs - elapsedMs);
        long capMs = Math.min(maxDelayMs, remainingBudgetMs);

        long expMs = (current.retries == 0) ? current.initialDelayMs : safeDouble(current.nextExponentialMs);
        current.nextExponentialMs = Math.min(expMs, maxDelayMs);
        current.retries++;

        Optional<RateLimitHeaders.Hint> hint = RateLimitHeaders.retryDelay(exception, clock);
        if (hint.isPresent()) {
            long requestedMs = Math.max(0L, hint.get().delay().toMillis());
            long waitMs = Math.min(requestedMs, capMs);
            Log.debugf("Pacing model retry by %dms from HTTP %d %s header",
                    waitMs, hint.get().status(), hint.get().header());
            return waitMs;
        }
        return Math.min(expMs, capMs);
    }

    static long safeDouble(long value) {
        return value >= Long.MAX_VALUE / 2 ? Long.MAX_VALUE : value * 2;
    }

    private static final class Sequence {

        private final Instant startedAt;
        private final long initialDelayMs;
        private long nextExponentialMs;
        private int retries;

        Sequence(Instant startedAt, long initialDelayMs) {
            this.startedAt = startedAt;
            this.initialDelayMs = initialDelayMs;
        }
    }
}
