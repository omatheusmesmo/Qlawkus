package dev.omatheusmesmo.qlawkus.security;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.SignInConfig;
import io.vertx.core.net.SocketAddress;
import io.vertx.ext.web.RoutingContext;

/**
 * Counts failed sign-ins per client address, on the console form and over HTTP Basic together, for a bounded number of
 * addresses.
 */
@ApplicationScoped
public class SignInLimiter {

    private static final int DEFAULT_MAX_TRACKED_IPS = 4096;

    private final int maxAttempts;
    private final Duration window;
    private final Supplier<Instant> clock;
    private final Map<String, AttemptWindow> attempts;

    @Inject
    public SignInLimiter(SignInConfig config) {
        this(config.maxAttempts(), config.window(), DEFAULT_MAX_TRACKED_IPS, Instant::now);
    }

    SignInLimiter(int maxAttempts, Duration window, int maxTrackedIps, Supplier<Instant> clock) {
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

    /** The address the request came from, after the trusted proxy headers when those are on. */
    public static String addressOf(RoutingContext context) {
        SocketAddress address = context.request().remoteAddress();
        return normalizeIp(address == null ? null : address.hostAddress());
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
