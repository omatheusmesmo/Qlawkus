package dev.omatheusmesmo.qlawkus.tool.worktree;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

class WorktreeToolTest {

    private final GitWorktrees worktrees = mock(GitWorktrees.class);
    private final WorktreeTool tool = new WorktreeTool(worktrees);

    @Test
    void aRefusalComesBackAsTheReason() {
        doThrow(new WorktreeException("Not removed: it holds changes that are not committed.")).when(worktrees)
                .remove("x");

        var result = tool.removeWorktree("x");

        assertFalse(result.success());
        assertTrue(result.message().contains("not committed"), result.message());
    }

    @Test
    void theListSaysWhatEachHolds() {
        Worktree worktree = new Worktree("/w/.worktrees/a", "/w/project", "abc", "main", "x", null, false, Instant.EPOCH);
        when(worktrees.list()).thenReturn(List.of(worktree));
        when(worktrees.state(worktree)).thenReturn("has uncommitted changes");

        var result = tool.listWorktrees();

        assertTrue(result.success());
        assertTrue(result.worktrees().getFirst().state().equals("has uncommitted changes"), result.toString());
    }

    @Test
    void removalIsOfferedOnlyOnceThereIsAWorktree() {
        assertTrue(tool.followUps().contains("removeWorktree"));
        assertFalse(tool.hasSubject("removeWorktree", "chat"));

        when(worktrees.any()).thenReturn(true);

        assertTrue(tool.hasSubject("removeWorktree", "chat"));
    }
}
