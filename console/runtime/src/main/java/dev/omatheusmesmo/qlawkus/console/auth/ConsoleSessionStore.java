package dev.omatheusmesmo.qlawkus.console.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Bounded in-memory server-side session registry for console form authentication. Tracks session
 * creation time across cookie rotations (enforcing absolute lifetime) and records revoked session
 * digests on logout so replaying a logged-out cookie is always refused.
 */
@ApplicationScoped
public class ConsoleSessionStore {

    private static final int DEFAULT_MAX_ENTRIES = 4096;

    private final int maxEntries;
    private final Supplier<Instant> clock;
    private final Map<String, SessionEntry> sessions;
    private final Map<String, Instant> revokedDigests;

    @Inject
    public ConsoleSessionStore() {
        this(DEFAULT_MAX_ENTRIES, Instant::now);
    }

    ConsoleSessionStore(int maxEntries, Supplier<Instant> clock) {
        this.maxEntries = maxEntries;
        this.clock = clock;
        this.sessions = boundedMap(maxEntries);
        this.revokedDigests = boundedMap(maxEntries);
    }

    public synchronized void registerSession(String cookieValue) {
        if (cookieValue == null || cookieValue.isBlank()) {
            return;
        }
        String digest = sha256(cookieValue);
        sessions.put(digest, new SessionEntry(clock.get()));
    }

    public synchronized void rotateSession(String previousCookieValue, String nextCookieValue) {
        if (nextCookieValue == null || nextCookieValue.isBlank()) {
            return;
        }
        String nextDigest = sha256(nextCookieValue);
        if (previousCookieValue != null && !previousCookieValue.isBlank()) {
            SessionEntry existing = sessions.get(sha256(previousCookieValue));
            if (existing != null) {
                sessions.put(nextDigest, existing);
                return;
            }
        }
        sessions.put(nextDigest, new SessionEntry(clock.get()));
    }

    public synchronized void revoke(String cookieValue) {
        if (cookieValue == null || cookieValue.isBlank()) {
            return;
        }
        String digest = sha256(cookieValue);
        SessionEntry existing = sessions.get(digest);
        if (existing != null) {
            existing.revoked().set(true);
        }
        revokedDigests.put(digest, clock.get());
    }

    public synchronized boolean isInvalidated(String cookieValue, Duration maxLifetime) {
        if (cookieValue == null || cookieValue.isBlank()) {
            return false;
        }
        String digest = sha256(cookieValue);
        if (revokedDigests.containsKey(digest)) {
            return true;
        }
        SessionEntry entry = sessions.get(digest);
        if (entry == null) {
            return false;
        }
        if (entry.revoked().get()) {
            return true;
        }
        if (maxLifetime != null && !maxLifetime.isNegative() && !maxLifetime.isZero()) {
            return clock.get().isAfter(entry.createdAt().plus(maxLifetime));
        }
        return false;
    }

    synchronized int sessionCount() {
        return sessions.size();
    }

    synchronized int revokedCount() {
        return revokedDigests.size();
    }

    private static <V> Map<String, V> boundedMap(int capacity) {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
                return size() > capacity;
            }
        };
    }

    private static String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException unreachable) {
            throw new IllegalStateException(unreachable);
        }
    }

    private record SessionEntry(Instant createdAt, AtomicBoolean revoked) {
        SessionEntry(Instant createdAt) {
            this(createdAt, new AtomicBoolean(false));
        }
    }
}
