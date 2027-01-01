package dev.omatheusmesmo.qlawkus.tool.worktree;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;
import dev.omatheusmesmo.qlawkus.dto.PullRequestResult;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.Toolkit;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubCommandBroker;
import tools.jackson.databind.JsonNode;

@QlawTool
@ApplicationScoped
@Toolkit(name = "worktrees", description = "separate git checkouts for coding tasks")
public class PullRequestTool implements ConditionalTool, ApprovalSummary {

    private static final ApprovalSummaryTable SUMMARIES = ApprovalSummaryTable.builder()
            .tool("openPullRequest",
                    args -> new ApprovalEffect("Approve opening a pull request?",
                            "Commit, push and open a pull request titled "
                                    + ApprovalText.quoted(args, "title", "a pull request")
                                    + " from " + ApprovalText.plain(args, "worktree", "a worktree"),
                            "Open PR", "Don't open"),
                    args -> new ApprovalEffect("Aprovar a abertura de um pull request?",
                            "Commitar, enviar e abrir um pull request com o título "
                                    + ApprovalText.quoted(args, "title", "sem título")
                                    + " a partir de " + ApprovalText.plain(args, "worktree", "um worktree"),
                            "Abrir PR", "Não abrir"))
            .build();

    private final PullRequestService pullRequests;
    private final GitWorktrees worktrees;
    private final GitHubCommandBroker broker;
    private final AgentDeliveryContext delivery;

    @Inject
    public PullRequestTool(PullRequestService pullRequests, GitWorktrees worktrees, GitHubCommandBroker broker,
            AgentDeliveryContext delivery) {
        this.pullRequests = pullRequests;
        this.worktrees = worktrees;
        this.broker = broker;
        this.delivery = delivery;
    }

    @Override
    public boolean isUsable() {
        return worktrees.available() && broker.available();
    }

    @Tool("Commit, push and open a pull request from a task worktree. Never targets the default branch or force pushes.")
    @ToolAccess(AccessClass.SEND)
    public PullRequestResult openPullRequest(@P("Path of the worktree, as listed.") String worktree,
            @P("Pull request title.") String title) {
        PullRequestResult result = pullRequests.openPullRequest(worktree, title, delivery.snapshot());
        if (!result.success()) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
        }
        return result;
    }

    @Tool("Read the check runs of a GitHub pull request URL.")
    @ToolAccess(AccessClass.READ)
    public String pullRequestChecks(@P("GitHub pull request URL.") String url) {
        String checks = pullRequests.describeChecks(url);
        if (checks.startsWith("Error:")) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
        }
        return checks;
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return SUMMARIES.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return SUMMARIES.describe(toolName, arguments, language);
    }
}
