package dev.omatheusmesmo.qlawkus.console.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for server-side console session tracking, revocation, rotation chaining, and absolute lifetime.
 */
class ConsoleSessionStoreTest {

    @Test
    void revokedCookieAndRotatedAncestorsAreInvalidated() {
        AtomicReference<Instant> clock = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        Duration maxLifetime = Duration.ofHours(12);
        ConsoleSessionStore store = new ConsoleSessionStore(100, clock::get);

        store.registerSession("cookie-v1");
        assertFalse(store.isInvalidated("cookie-v1", maxLifetime));

        store.rotateSession("cookie-v1", "cookie-v2");
        assertFalse(store.isInvalidated("cookie-v2", maxLifetime));

        store.revoke("cookie-v2");
        assertTrue(store.isInvalidated("cookie-v2", maxLifetime));
        assertTrue(store.isInvalidated("cookie-v1", maxLifetime));
    }

    @Test
    void revokingUnknownCookieStillBlocksReplay() {
        AtomicReference<Instant> clock = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        ConsoleSessionStore store = new ConsoleSessionStore(100, clock::get);

        store.revoke("stale-cookie");
        assertTrue(store.isInvalidated("stale-cookie", Duration.ofHours(12)));
    }

    @Test
    void absoluteLifetimeExpiresSessionAcrossCookieRotation() {
        AtomicReference<Instant> clock = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        Duration maxLifetime = Duration.ofMinutes(10);
        ConsoleSessionStore store = new ConsoleSessionStore(100, clock::get);

        store.registerSession("cookie-v1");
        clock.set(clock.get().plus(Duration.ofMinutes(6)));
        store.rotateSession("cookie-v1", "cookie-v2");
        assertFalse(store.isInvalidated("cookie-v2", maxLifetime));

        clock.set(clock.get().plus(Duration.ofMinutes(5)));
        assertTrue(store.isInvalidated("cookie-v2", maxLifetime));
    }

    @Test
    void boundsStoredSessionsAndRevocations() {
        AtomicReference<Instant> clock = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        ConsoleSessionStore store = new ConsoleSessionStore(3, clock::get);

        for (int i = 0; i < 6; i++) {
            store.registerSession("s-" + i);
            store.revoke("r-" + i);
        }
        assertTrue(store.sessionCount() <= 3);
        assertTrue(store.revokedCount() <= 3);
    }
}
