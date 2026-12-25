package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class GitHubCreatedItemsTest {

    private static final String PULL = "https://github.com/acme/app/pull/42";
    private static final String ISSUE = "https://github.com/acme/app/issues/7";

    @Test
    void aSuccessfulPullRequestOrIssueCreationYieldsItsUrl() {
        assertEquals(List.of(PULL), GitHubCreatedItems.from(List.of("pr", "create", "--title", "Fix"), 0, PULL + "\n"));
        assertEquals(List.of(ISSUE), GitHubCreatedItems.from(List.of("issue", "create", "--title", "Bug"), 0, ISSUE));
    }

    @Test
    void helpAndFailedOrUnrelatedCommandsYieldNothing() {
        assertEquals(List.of(), GitHubCreatedItems.from(List.of("pr", "create", "--help"), 0,
                "Usage: gh pr create [flags]\n"));
        assertEquals(List.of(), GitHubCreatedItems.from(List.of("pr", "create", "--title", "Fix"), 1, PULL + "\n"));
        assertEquals(List.of(), GitHubCreatedItems.from(List.of("pr", "list"), 0, PULL + "\n"));
    }

    @Test
    void aRepositoryFlagBeforeTheSubcommandDoesNotHideACreation() {
        assertEquals(List.of(PULL), GitHubCreatedItems.from(List.of("--repo", "acme/app", "pr", "create", "--title",
                "Fix"), 0, PULL + "\n"));
        assertEquals(List.of(ISSUE), GitHubCreatedItems.from(List.of("-R", "acme/app", "issue", "create"), 0, ISSUE));
        assertEquals(List.of(PULL), GitHubCreatedItems.from(List.of("--repo=acme/app", "pr", "create"), 0, PULL));
        assertEquals(List.of(PULL), GitHubCreatedItems.from(List.of("-Racme/app", "pr", "create"), 0, PULL));
    }

    @Test
    void theUrlsAreTakenOnceAndOnlyFromPullRequestAndIssueLinks() {
        assertEquals(List.of(PULL), GitHubCreatedItems.from(List.of("pr", "create"), 0,
                PULL + "\nsee https://github.com/acme/app/commit/abc123\n" + PULL + "\n"));
    }
}
