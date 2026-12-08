package dev.omatheusmesmo.qlawkus.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.request.TrustedAuthenticationRequest;
import io.smallrye.mutiny.Uni;

/**
 * Unit tests for {@link Argon2AdminTrustedIdentityProvider}, which Quarkus form authentication uses
 * when restoring a session cookie via {@link TrustedAuthenticationRequest}.
 */
class Argon2AdminTrustedIdentityProviderTest {

    private static final String HASH = "$argon2id$v=19$m=19456,t=2,p=1$yzYqP90NuDfJIyRArJPy3w$wXm04u2YNdcQF6JYgDtxrJlzmcRjgW6cQ+vvUUb681M";
    private static final AuthenticationRequestContext SYNC_CONTEXT = new AuthenticationRequestContext() {
        @Override
        public Uni<SecurityIdentity> runBlocking(Supplier<SecurityIdentity> function) {
            return Uni.createFrom().item(function.get());
        }
    };

    @Test
    void restoresIdentityForConfiguredAdminWhenPasswordIsSet() {
        Argon2AdminTrustedIdentityProvider provider = provider("qlawkus", "admin", Optional.of(HASH));
        SecurityIdentity identity = provider.authenticate(new TrustedAuthenticationRequest("qlawkus"), SYNC_CONTEXT)
                .await().indefinitely();
        assertEquals("qlawkus", identity.getPrincipal().getName());
        assertTrue(identity.hasRole("admin"));
    }

    @Test
    void rejectsUnknownPrincipalAndSetupMode() {
        Argon2AdminTrustedIdentityProvider configured = provider("qlawkus", "admin", Optional.of(HASH));
        assertThrows(AuthenticationFailedException.class,
                () -> configured.authenticate(new TrustedAuthenticationRequest("intruder"), SYNC_CONTEXT)
                        .await().indefinitely());

        Argon2AdminTrustedIdentityProvider setupMode = provider("qlawkus", "admin", Optional.empty());
        assertThrows(AuthenticationFailedException.class,
                () -> setupMode.authenticate(new TrustedAuthenticationRequest("qlawkus"), SYNC_CONTEXT)
                        .await().indefinitely());
    }

    private static Argon2AdminTrustedIdentityProvider provider(String username, String role, Optional<String> hash) {
        AdminAuthConfig config = new AdminAuthConfig() {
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
        return new Argon2AdminTrustedIdentityProvider(config, new AdminCredential(config));
    }
}
