package dev.omatheusmesmo.qlawkus.console.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for per-IP failed login rate limiting.
 */
class LoginRateLimiterTest {

    @Test
    void blocksAfterMaxAttemptsWithinWindowAndResetsOnSuccessOrExpiry() {
        AtomicReference<Instant> clock = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        LoginRateLimiter limiter = new LoginRateLimiter(3, Duration.ofMinutes(5), 100, clock::get);

        assertFalse(limiter.isBlocked("10.0.0.1"));
        limiter.recordFailure("10.0.0.1");
        limiter.recordFailure("10.0.0.1");
        assertFalse(limiter.isBlocked("10.0.0.1"));
        limiter.recordFailure("10.0.0.1");
        assertTrue(limiter.isBlocked("10.0.0.1"));
        assertTrue(limiter.retryAfterSeconds("10.0.0.1") > 0);
        assertFalse(limiter.isBlocked("10.0.0.2"));

        clock.set(clock.get().plus(Duration.ofMinutes(6)));
        assertFalse(limiter.isBlocked("10.0.0.1"));

        limiter.recordFailure("10.0.0.1");
        limiter.recordFailure("10.0.0.1");
        limiter.recordFailure("10.0.0.1");
        assertTrue(limiter.isBlocked("10.0.0.1"));
        limiter.recordSuccess("10.0.0.1");
        assertFalse(limiter.isBlocked("10.0.0.1"));
        assertEquals(0, limiter.retryAfterSeconds("10.0.0.1"));
    }

    @Test
    void boundsTrackedIpEntries() {
        AtomicReference<Instant> clock = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        LoginRateLimiter limiter = new LoginRateLimiter(2, Duration.ofMinutes(5), 3, clock::get);

        limiter.recordFailure("10.0.0.1");
        limiter.recordFailure("10.0.0.2");
        limiter.recordFailure("10.0.0.3");
        limiter.recordFailure("10.0.0.4");

        assertTrue(limiter.trackedIpCount() <= 3);
    }
}
