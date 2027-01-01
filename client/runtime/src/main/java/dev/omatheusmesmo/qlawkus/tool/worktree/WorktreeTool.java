package dev.omatheusmesmo.qlawkus.tool.worktree;

import java.util.List;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.dto.WorktreeInfo;
import dev.omatheusmesmo.qlawkus.dto.WorktreeResult;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.FollowUpTools;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.Toolkit;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;

@QlawTool
@ApplicationScoped
@Toolkit(name = "worktrees", description = "separate git checkouts for coding tasks")
public class WorktreeTool implements ConditionalTool, FollowUpTools {

    private final GitWorktrees worktrees;

    @Inject
    public WorktreeTool(GitWorktrees worktrees) {
        this.worktrees = worktrees;
    }

    @Override
    public boolean isUsable() {
        return worktrees.available();
    }

    @Override
    public Set<String> followUps() {
        return Set.of("removeWorktree");
    }

    @Override
    public boolean hasSubject(String toolName, String conversation) {
        return worktrees.any();
    }

    @Tool("Give a coding task its own git worktree on a new branch, so tasks do not edit one checkout.")
    public WorktreeResult createWorktree(@P("Repository folder in the workspace.") String repository,
            @P("New branch name.") String branch) {
        try {
            Worktree made = worktrees.create(repository, branch);
            return new WorktreeResult(true, "Work in " + made.path() + ".", List.of(info(made, "clean")));
        } catch (WorktreeException failure) {
            return refused(failure);
        }
    }

    @ViewOf("worktree")
    @Tool("List the git worktrees made for tasks, with what each holds.")
    public WorktreeResult listWorktrees() {
        try {
            List<WorktreeInfo> all = worktrees.list().stream().map(entry -> info(entry, worktrees.state(entry))).toList();
            return new WorktreeResult(true, all.isEmpty() ? "No worktree." : all.size() + " worktree(s).", all);
        } catch (WorktreeException failure) {
            return refused(failure);
        }
    }

    @Tool("Remove a worktree. Refused while it has changes or commits no other branch has.")
    public WorktreeResult removeWorktree(@P("Path of the worktree, as listed.") String path) {
        try {
            worktrees.remove(path);
            return new WorktreeResult(true, "Removed. Its branch is kept if it has commits.", List.of());
        } catch (WorktreeException failure) {
            return refused(failure);
        }
    }

    private static WorktreeInfo info(Worktree worktree, String state) {
        return new WorktreeInfo(worktree.path(), worktree.repository(), worktree.branch(), worktree.baseBranch(), state);
    }

    private static WorktreeResult refused(WorktreeException failure) {
        ToolCallOutcome.report(ToolOutcome.REFUSED);
        return new WorktreeResult(false, failure.getMessage(), List.of());
    }
}
