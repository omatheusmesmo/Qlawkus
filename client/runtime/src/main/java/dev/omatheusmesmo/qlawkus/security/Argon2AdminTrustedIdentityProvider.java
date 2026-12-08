package dev.omatheusmesmo.qlawkus.security;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import io.quarkus.arc.properties.IfBuildProperty;
import io.quarkus.runtime.Startup;
import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.IdentityProvider;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.request.TrustedAuthenticationRequest;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.smallrye.mutiny.Uni;

/**
 * Restores the admin {@link SecurityIdentity} for trusted requests (such as Quarkus form-auth
 * encrypted session cookies) when Argon2id admin authentication is enabled.
 */
@Startup
@ApplicationScoped
@IfBuildProperty(name = "qlawkus.admin.argon2.enabled", stringValue = "true")
public class Argon2AdminTrustedIdentityProvider
        implements IdentityProvider<TrustedAuthenticationRequest> {

    private final String username;
    private final String role;
    private final AdminCredential credential;

    @Inject
    public Argon2AdminTrustedIdentityProvider(AdminAuthConfig config, AdminCredential credential) {
        this.username = config.username();
        this.role = config.role();
        this.credential = credential;
    }

    @Override
    public Class<TrustedAuthenticationRequest> getRequestType() {
        return TrustedAuthenticationRequest.class;
    }

    @Override
    public Uni<SecurityIdentity> authenticate(TrustedAuthenticationRequest request,
            AuthenticationRequestContext context) {
        return context.runBlocking(() -> {
            if (credential.setupRequired() || !username.equals(request.getPrincipal())) {
                throw new AuthenticationFailedException();
            }
            return QuarkusSecurityIdentity.builder()
                    .setPrincipal(new QuarkusPrincipal(username))
                    .addRole(role)
                    .build();
        });
    }
}
