package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

@QuarkusTest
class SoulEngineTest {

    @Inject
    SoulEngine soulEngine;

    @Inject
    WorkspaceConfinement workspaceConfinement;

    @Test
    void systemMessageIncludesConfiguredWorkspaceRoot() {
        String expectedRoot = workspaceConfinement.getWorkspacePath().toString();
        String systemMessage = soulEngine.getSystemMessage("workspace-root-test").orElseThrow();

        assertTrue(systemMessage.contains(expectedRoot),
                "System message should include workspace root '" + expectedRoot + "', got: " + systemMessage);
    }
}
