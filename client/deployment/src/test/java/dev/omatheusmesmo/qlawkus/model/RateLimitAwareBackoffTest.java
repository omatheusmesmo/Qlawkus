package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import dev.langchain4j.exception.RateLimitException;
import io.quarkiverse.langchain4j.QuarkusHttpException;

class RateLimitAwareBackoffTest {

    @Test
    void sequencesOnOtherThreadsKeepTheirOwnBudget() throws Exception {
        SteppedClock clock = new SteppedClock(Instant.parse("2026-12-13T18:00:00Z"));
        RateLimitAwareBackoff backoff = new RateLimitAwareBackoff(
                Duration.ofSeconds(1), Duration.ofSeconds(60), Duration.ofSeconds(20), clock);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            worker.submit(() -> backoff.init(1_000L)).get();
            clock.advance(Duration.ofSeconds(15));
            backoff.init(1_000L);

            long workerDelay = worker.submit(
                    () -> backoff.nextDelayInMillis(rateLimit(Map.of("Retry-After", List.of("12"))))).get();

            assertEquals(5_000L, workerDelay);
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void honorsProviderDelayWithinCaps() {
        SteppedClock clock = new SteppedClock(Instant.parse("2026-12-13T18:00:00Z"));
        RateLimitAwareBackoff backoff = new RateLimitAwareBackoff(
                Duration.ofSeconds(1), Duration.ofSeconds(60), Duration.ofMinutes(5), clock);

        long delay = backoff.nextDelayInMillis(rateLimit(Map.of("Retry-After", List.of("12"))));

        assertEquals(12_000L, delay);
    }

    @Test
    void capsProviderDelayByMaxDelay() {
        SteppedClock clock = new SteppedClock(Instant.parse("2026-12-13T18:00:00Z"));
        RateLimitAwareBackoff backoff = new RateLimitAwareBackoff(
                Duration.ofSeconds(1), Duration.ofSeconds(30), Duration.ofMinutes(5), clock);

        long delay = backoff.nextDelayInMillis(rateLimit(Map.of("Retry-After", List.of("90"))));

        assertEquals(30_000L, delay);
    }

    @Test
    void capsProviderDelayByRemainingRetryBudget() {
        SteppedClock clock = new SteppedClock(Instant.parse("2026-12-13T18:00:00Z"));
        RateLimitAwareBackoff backoff = new RateLimitAwareBackoff(
                Duration.ofSeconds(1), Duration.ofSeconds(60), Duration.ofSeconds(20), clock);

        clock.advance(Duration.ofSeconds(15));
        assertEquals(5_000L, backoff.nextDelayInMillis(rateLimit(Map.of("Retry-After", List.of("12")))));

        clock.advance(Duration.ofSeconds(10));
        assertEquals(0L, backoff.nextDelayInMillis(rateLimit(Map.of("Retry-After", List.of("12")))));
    }

    @Test
    void headerlessFailuresFollowExponentialScheduleAndSurviveMixedSequence() {
        SteppedClock clock = new SteppedClock(Instant.parse("2026-12-13T18:00:00Z"));
        RateLimitAwareBackoff pureExp = new RateLimitAwareBackoff(
                Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofMinutes(5), clock);

        assertEquals(2_000L, pureExp.nextDelayInMillis(new IllegalStateException("boom")));
        assertEquals(4_000L, pureExp.nextDelayInMillis(new IllegalStateException("boom")));
        assertEquals(5_000L, pureExp.nextDelayInMillis(new IllegalStateException("boom")));

        RateLimitAwareBackoff mixed = new RateLimitAwareBackoff(
                Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofMinutes(5), clock);
        assertEquals(9_000L, mixed.nextDelayInMillis(rateLimit(Map.of("Retry-After", List.of("9")))));
        assertEquals(4_000L, mixed.nextDelayInMillis(new IllegalStateException("boom")));
    }

    private static RuntimeException rateLimit(Map<String, List<String>> headers) {
        return new RateLimitException(new QuarkusHttpException(429, "{\"error\":\"rate_limit\"}", headers));
    }

    private static final class SteppedClock extends Clock {

        private final AtomicReference<Instant> current;

        private SteppedClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advance(Duration delta) {
            current.updateAndGet(now -> now.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
