package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;

class GitHubIdentityLookupTest {

    private static final String TOKEN = "lookup-example-token";

    private final GitHubUserClient client = mock(GitHubUserClient.class);

    private final GitHubIdentityLookup lookup = new GitHubIdentityLookup(client);

    @Test
    void anAcceptedTokenGivesItsAccount() {
        GitHubIdentity account = new GitHubIdentity("octocat", 583231L, "Octo Cat", null);
        Response accepted = mock(Response.class);
        when(accepted.getStatus()).thenReturn(200);
        when(accepted.readEntity(GitHubIdentity.class)).thenReturn(account);
        when(client.currentUser("Bearer " + TOKEN, "Qlawkus setup", "2022-11-28")).thenReturn(accepted);

        assertEquals(Optional.of(account), lookup.lookup(TOKEN));
    }

    @Test
    void aRefusedTokenGivesNone() {
        Response refused = mock(Response.class);
        when(refused.getStatus()).thenReturn(401);
        when(client.currentUser(any(), any(), any())).thenReturn(refused);

        assertTrue(lookup.lookup(TOKEN).isEmpty());
    }

    @Test
    void aBlankTokenIsNotSent() {
        assertTrue(lookup.lookup("  ").isEmpty());
        verifyNoInteractions(client);
    }
}
