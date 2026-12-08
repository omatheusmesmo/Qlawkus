package dev.omatheusmesmo.qlawkus.console.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.console.ConsoleConfig;

/**
 * Bounded per-client-IP rate limiter for failed console login attempts.
 */
@ApplicationScoped
public class LoginRateLimiter {

    private static final int DEFAULT_MAX_TRACKED_IPS = 4096;

    private final int maxAttempts;
    private final Duration window;
    private final Supplier<Instant> clock;
    private final Map<String, AttemptWindow> attempts;

    @Inject
    public LoginRateLimiter(ConsoleConfig config) {
        this(config.login().maxAttempts(), config.login().window(), DEFAULT_MAX_TRACKED_IPS, Instant::now);
    }

    LoginRateLimiter(int maxAttempts, Duration window, int maxTrackedIps, Supplier<Instant> clock) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.window = window != null && !window.isNegative() && !window.isZero()
                ? window
                : Duration.ofMinutes(5);
        this.clock = clock;
        this.attempts = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, AttemptWindow> eldest) {
                return size() > maxTrackedIps;
            }
        };
    }

    public synchronized boolean isBlocked(String clientIp) {
        AttemptWindow entry = activeWindow(normalizeIp(clientIp));
        return entry != null && entry.failures >= maxAttempts;
    }

    public synchronized long retryAfterSeconds(String clientIp) {
        AttemptWindow entry = activeWindow(normalizeIp(clientIp));
        if (entry == null || entry.failures < maxAttempts) {
            return 0;
        }
        long remaining = Duration.between(clock.get(), entry.windowStart.plus(window)).toSeconds();
        return Math.max(1, remaining);
    }

    public synchronized void recordFailure(String clientIp) {
        String key = normalizeIp(clientIp);
        Instant now = clock.get();
        AttemptWindow entry = attempts.get(key);
        if (entry == null || !now.isBefore(entry.windowStart.plus(window))) {
            attempts.put(key, new AttemptWindow(now, 1));
            return;
        }
        entry.failures++;
    }

    public synchronized void recordSuccess(String clientIp) {
        attempts.remove(normalizeIp(clientIp));
    }

    synchronized int trackedIpCount() {
        return attempts.size();
    }

    private AttemptWindow activeWindow(String key) {
        AttemptWindow entry = attempts.get(key);
        if (entry == null) {
            return null;
        }
        if (!clock.get().isBefore(entry.windowStart.plus(window))) {
            attempts.remove(key);
            return null;
        }
        return entry;
    }

    private static String normalizeIp(String clientIp) {
        return clientIp == null || clientIp.isBlank() ? "unknown" : clientIp;
    }

    private static final class AttemptWindow {
        private final Instant windowStart;
        private int failures;

        AttemptWindow(Instant windowStart, int failures) {
            this.windowStart = windowStart;
            this.failures = failures;
        }
    }
}
