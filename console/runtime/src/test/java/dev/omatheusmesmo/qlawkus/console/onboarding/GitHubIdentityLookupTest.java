package dev.omatheusmesmo.qlawkus.console.onboarding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;

class GitHubIdentityLookupTest {

    // thrillhousebot:allow-secret a fake token that only exists in this test, never a real credential
    private static final String TOKEN = "github_pat_private-test-token";

    @Test
    void sendsBearerTokenToTheCurrentUserEndpointAndReturnsOnlyTheResolvedIdentity() {
        GitHubIdentity identity = new GitHubIdentity("octocat", 583231L, "Octo Cat", null);
        StubClient client = new StubClient(Response.ok(identity).build());

        Optional<GitHubIdentity> result = new GitHubIdentityLookup(client).lookup(TOKEN);

        assertEquals(Optional.of(identity), result);
        assertEquals("Bearer " + TOKEN, client.authorization);
        assertEquals("Qlawkus setup", client.userAgent);
        assertEquals("2022-11-28", client.apiVersion);
    }

    @Test
    void rejectedTokenReturnsEmpty() {
        StubClient client = new StubClient(Response.status(401).build());

        assertTrue(new GitHubIdentityLookup(client).lookup(TOKEN).isEmpty());
    }

    @Test
    void blankTokenDoesNotMakeARequest() {
        StubClient client = new StubClient(Response.status(401).build());

        assertTrue(new GitHubIdentityLookup(client).lookup("  ").isEmpty());
        assertEquals(0, client.calls);
    }

    private static final class StubClient implements GitHubUserClient {
        private final Response response;
        private int calls;
        private String authorization;
        private String userAgent;
        private String apiVersion;

        private StubClient(Response response) {
            this.response = response;
        }

        @Override
        public Response currentUser(String authorization, String userAgent, String apiVersion) {
            calls++;
            this.authorization = authorization;
            this.userAgent = userAgent;
            this.apiVersion = apiVersion;
            return response;
        }
    }
}
