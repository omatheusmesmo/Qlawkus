package dev.omatheusmesmo.qlawkus.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.credential.PasswordCredential;
import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.request.UsernamePasswordAuthenticationRequest;
import io.quarkus.vertx.http.runtime.security.HttpSecurityUtils;
import io.smallrye.mutiny.Uni;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.net.SocketAddress;
import io.vertx.ext.web.RoutingContext;

/**
 * Unit tests for {@link Argon2AdminIdentityProvider}'s credential check and setup-mode wiring, without
 * booting Quarkus. The stored hash is an Argon2id PHC hash of {@code keystore-admin-pw}.
 */
class Argon2AdminIdentityProviderTest {

    private static final String PASSWORD = "keystore-admin-pw";
    private static final String HASH = "$argon2id$v=19$m=19456,t=2,p=1$yzYqP90NuDfJIyRArJPy3w$wXm04u2YNdcQF6JYgDtxrJlzmcRjgW6cQ+vvUUb681M";

    @Test
    void acceptsTheRightUsernameAndPassword() {
        Argon2AdminIdentityProvider provider = provider("qlawkus", "admin", Optional.of(HASH));
        assertTrue(provider.verify("qlawkus", PASSWORD.toCharArray()));
    }

    @Test
    void rejectsWrongPasswordAndWrongUsername() {
        Argon2AdminIdentityProvider provider = provider("qlawkus", "admin", Optional.of(HASH));
        assertFalse(provider.verify("qlawkus", "wrong-password".toCharArray()));
        assertFalse(provider.verify("intruder", PASSWORD.toCharArray()));
    }

    @Test
    void withoutAHashItStartsInSetupModeAndRejectsEveryone() {
        for (Optional<String> hash : new Optional[] { Optional.empty(), Optional.of("   ") }) {
            Argon2AdminIdentityProvider provider = provider("qlawkus", "admin", hash);
            assertFalse(provider.verify("qlawkus", PASSWORD.toCharArray()));
            assertFalse(provider.verify("qlawkus", new char[0]));
        }
    }

    @Test
    void aPasswordSetDuringSetupAuthenticatesWithoutARestart() {
        AdminCredential credential = credential(Optional.empty());
        Argon2AdminIdentityProvider provider = new Argon2AdminIdentityProvider(config("qlawkus", "admin", Optional.empty()),
                credential, noLimit());
        assertFalse(provider.verify("qlawkus", PASSWORD.toCharArray()));
        credential.initialize(HASH);
        assertTrue(provider.verify("qlawkus", PASSWORD.toCharArray()));
        assertFalse(provider.verify("intruder", PASSWORD.toCharArray()));
    }

    @Test
    void aLimitedAddressIsRefusedBeforeItsPasswordIsChecked() {
        AdminCredential credential = mock(AdminCredential.class);
        SignInLimiter limiter = new SignInLimiter(1, Duration.ofMinutes(5), 10, Instant::now);
        limiter.recordFailure("192.0.2.1");
        Argon2AdminIdentityProvider provider = new Argon2AdminIdentityProvider(
                config("qlawkus", "admin", Optional.of(HASH)), credential, limiter);

        assertTrue(provider.isLimited(requestFrom("192.0.2.1")));
        assertFalse(provider.isLimited(requestFrom("192.0.2.2")));
        assertThrows(AuthenticationFailedException.class,
                () -> provider.authenticate(requestFrom("192.0.2.1"), Runner.INSTANCE).await().indefinitely());
        verifyNoInteractions(credential);
    }

    private static UsernamePasswordAuthenticationRequest requestFrom(String address) {
        RoutingContext context = mock(RoutingContext.class);
        HttpServerRequest http = mock(HttpServerRequest.class);
        when(context.request()).thenReturn(http);
        when(http.remoteAddress()).thenReturn(SocketAddress.inetSocketAddress(1234, address));
        UsernamePasswordAuthenticationRequest request = new UsernamePasswordAuthenticationRequest("qlawkus",
                new PasswordCredential(PASSWORD.toCharArray()));
        HttpSecurityUtils.setRoutingContextAttribute(request, context);
        return request;
    }

    private enum Runner implements AuthenticationRequestContext {
        INSTANCE;

        @Override
        public Uni<SecurityIdentity> runBlocking(Supplier<SecurityIdentity> work) {
            return Uni.createFrom().item(work);
        }
    }

    private static Argon2AdminIdentityProvider provider(String username, String role, Optional<String> hash) {
        AdminAuthConfig config = config(username, role, hash);
        return new Argon2AdminIdentityProvider(config, new AdminCredential(config), noLimit());
    }

    private static SignInLimiter noLimit() {
        return new SignInLimiter(Integer.MAX_VALUE, Duration.ofMinutes(5), 10, Instant::now);
    }

    private static AdminCredential credential(Optional<String> hash) {
        return new AdminCredential(config("qlawkus", "admin", hash));
    }

    private static AdminAuthConfig config(String username, String role, Optional<String> hash) {
        return new AdminAuthConfig() {
            @Override
            public String username() {
                return username;
            }

            @Override
            public String role() {
                return role;
            }

            @Override
            public Optional<String> passwordHash() {
                return hash;
            }

            @Override
            public Argon2 argon2() {
                return () -> true;
            }
        };
    }
}
