package dev.omatheusmesmo.qlawkus.console.onboarding;

import java.net.URI;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.rest.client.RestClientBuilder;

/** Validates a GitHub token and resolves only the account's public profile fields. */
@ApplicationScoped
public class GitHubIdentityLookup {

    private static final URI API = URI.create("https://api.github.com");
    private static final String API_VERSION = "2022-11-28";

    private final GitHubUserClient client;

    @Inject
    public GitHubIdentityLookup() {
        this(RestClientBuilder.newBuilder()
                .baseUri(API)
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .followRedirects(false)
                .build(GitHubUserClient.class));
    }

    GitHubIdentityLookup(GitHubUserClient client) {
        this.client = client;
    }

    /** Returns empty for rejected tokens, malformed replies, redirects, and network failures. */
    public Optional<GitHubIdentity> lookup(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try (Response response = client.currentUser("Bearer " + token, "Qlawkus setup", API_VERSION)) {
            if (response.getStatus() != 200) {
                return Optional.empty();
            }
            GitHubIdentity identity = response.readEntity(GitHubIdentity.class);
            if (identity == null || identity.login() == null || identity.login().isBlank()
                    || identity.id() == null || identity.id() <= 0) {
                return Optional.empty();
            }
            return Optional.of(identity);
        } catch (RuntimeException failure) {
            return Optional.empty();
        }
    }
}
