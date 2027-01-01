package dev.omatheusmesmo.qlawkus.tool.worktree;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.dto.PullRequestResult;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubCommandBroker;
import tools.jackson.databind.json.JsonMapper;

class PullRequestToolTest {

    private final PullRequestService service = mock(PullRequestService.class);
    private final GitWorktrees worktrees = mock(GitWorktrees.class);
    private final GitHubCommandBroker broker = mock(GitHubCommandBroker.class);
    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final PullRequestTool tool = new PullRequestTool(service, worktrees, broker, delivery);

    @Test
    void usableOnlyWhenGitAndBrokerAreAvailable() {
        when(worktrees.available()).thenReturn(true);
        when(broker.available()).thenReturn(false);
        assertFalse(tool.isUsable());

        when(broker.available()).thenReturn(true);
        assertTrue(tool.isUsable());
    }

    @Test
    void delegatesOpenAndChecksToService() {
        AgentDeliveryContext.Snapshot snapshot = new AgentDeliveryContext.Snapshot("conv-1", "discord", "c1");
        delivery.restore(snapshot);
        PullRequestResult opened = new PullRequestResult(true, false, "https://github.com/owner/repo/pull/7",
                "feat/x", "Opened pull request.");
        when(service.openPullRequest("/w/.worktrees/a", "feat: x", snapshot)).thenReturn(opened);
        when(service.describeChecks("https://github.com/owner/repo/pull/7")).thenReturn("passing");

        assertEquals(opened, tool.openPullRequest("/w/.worktrees/a", "feat: x"));
        assertEquals("passing", tool.pullRequestChecks("https://github.com/owner/repo/pull/7"));
        delivery.clear();
    }

    @Test
    void describesOpenPullRequestInEnglishAndPortuguese() {
        var args = JsonMapper.shared().readTree("{\"worktree\":\".worktrees/a\",\"title\":\"feat: demo\"}");

        ApprovalEffect english = tool.describe("openPullRequest", args).orElseThrow();
        ApprovalEffect portuguese = tool.describe("openPullRequest", args, "pt").orElseThrow();

        assertTrue(english.summary().contains("feat: demo"), english.summary());
        assertTrue(english.summary().contains(".worktrees/a"), english.summary());
        assertTrue(portuguese.summary().contains("feat: demo"), portuguese.summary());
        assertFalse(english.title().equals(portuguese.title()));
        assertTrue(tool.describe("pullRequestChecks", args).isEmpty());
    }
}
