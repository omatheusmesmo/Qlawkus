package dev.omatheusmesmo.qlawkus.permission;

import static dev.omatheusmesmo.qlawkus.permission.PermissionLevel.ALLOW;
import static dev.omatheusmesmo.qlawkus.permission.PermissionLevel.ASK;
import static dev.omatheusmesmo.qlawkus.permission.PermissionLevel.DENY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

/**
 * A job is the shell command run in the background, so it is no way around what the owner decided for the
 * command tool: {@code startJob} takes the exception set for {@code runCommand}, the approval list and the
 * extension requirements that name it, unless the owner decided for {@code startJob} itself.
 */
class JobPermissionTest {

    private static final String BASE = "dev.omatheusmesmo.qlawkus.tool.shell.";

    private static final ToolAccessRegistry REGISTRY = new ToolAccessRegistry(List.of(
            new ToolAccessEntry("runCommand", AccessClass.EXECUTE, AccessSource.INFERRED, BASE + "ShellTool#runCommand"),
            new ToolAccessEntry("startJob", AccessClass.EXECUTE, AccessSource.DECLARED, BASE + "BackgroundJobTool#startJob")));

    private static PermissionMatrix matrix(PermissionState configured) {
        return new PermissionMatrix(configured, PermissionState.empty(), List.of(), REGISTRY);
    }

    @Test
    void startJobIsDeniedWhenRunCommandIsDenied() {
        PermissionMatrix matrix = matrix(PermissionState.empty().withTool("runCommand", DENY));

        assertEquals(DENY, matrix.resolve("startJob").level());
        assertTrue(matrix.resolve("startJob").decision().basis().contains("runCommand"),
                matrix.resolve("startJob").decision().basis());
    }

    @Test
    void startJobAsksWhenRunCommandAsks() {
        PermissionMatrix matrix = matrix(PermissionState.empty().withTool("runCommand", ASK));

        assertEquals(ASK, matrix.resolve("startJob").level());
    }

    @Test
    void anExceptionForStartJobItselfWinsOverTheOneForRunCommand() {
        PermissionMatrix matrix = matrix(PermissionState.empty().withTool("runCommand", DENY).withTool("startJob", ALLOW));

        assertEquals(ALLOW, matrix.resolve("startJob").level());
        assertEquals(DENY, matrix.resolve("runCommand").level());
    }

    @Test
    void withoutAnExceptionTheShellExecuteCellDecides() {
        PermissionMatrix matrix = matrix(PermissionState.empty().withCell("shell", AccessClass.EXECUTE, ASK));

        assertEquals(ASK, matrix.resolve("startJob").level());
        assertEquals(ASK, matrix.resolve("runCommand").level());
    }
}
