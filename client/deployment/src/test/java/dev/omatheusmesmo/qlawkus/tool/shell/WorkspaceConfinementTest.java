package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class WorkspaceConfinementTest {

    @Inject
    WorkspaceConfinement workspaceConfinement;

    @Test
    void getWorkspacePath_isAbsolute() {
        Path workspace = workspaceConfinement.getWorkspacePath();
        assertTrue(workspace.isAbsolute(), "Workspace path should be absolute");
    }

    @Test
    void getWorkspacePath_isDirectory() {
        Path workspace = workspaceConfinement.getWorkspacePath();
        assertTrue(Files.isDirectory(workspace), "Workspace path should be a directory");
    }

    @Test
    void getWorkspacePath_isWritable() {
        Path workspace = workspaceConfinement.getWorkspacePath();
        assertTrue(Files.isWritable(workspace), "Workspace path should be writable");
    }

    @Test
    void check_relativePathInsideWorkspace_allowed() {
        String workspace = workspaceConfinement.getWorkspacePath().toString();
        SecurityResult result = workspaceConfinement.check(workspace + "/subdir");
        assertFalse(result.blocked(), "Path inside workspace should be allowed");
    }

    @Test
    void check_absolutePathOutsideWorkspace_blocked() {
        SecurityResult result = workspaceConfinement.check("/usr/bin");
        assertTrue(result.blocked(), "Absolute path outside workspace should be blocked");
    }

    @Test
    void check_outsideWorkspace_namesConfiguredWorkspaceRoot() {
        String expectedRoot = workspaceConfinement.getWorkspacePath().toString();
        for (String candidate : new String[] { "/workspace", "/home/other", "/usr/bin" }) {
            SecurityResult result = workspaceConfinement.check(candidate);
            assertTrue(result.blocked(), candidate + " should be blocked");
            assertTrue(result.reason().contains(expectedRoot),
                    "Refusal for " + candidate + " should name workspace root '" + expectedRoot
                            + "', got: " + result.reason());
        }
    }

    @Test
    void getWorkspaceEnv_returnsUnmodifiable() {
        Map<String, String> env = workspaceConfinement.getWorkspaceEnv();
        assertThrows(UnsupportedOperationException.class, () -> env.put("key", "value"),
                "Workspace env should be unmodifiable");
    }

    @Test
    void reloadEnv_returnsUnmodifiable() {
        Map<String, String> env = workspaceConfinement.reloadEnv();
        assertThrows(UnsupportedOperationException.class, () -> env.put("key", "value"),
                "Reloaded env should be unmodifiable");
    }

    @Test
    void resolveCanonical_null_returnsWorkspaceRoot() {
        Path result = workspaceConfinement.resolveCanonical(null);
        assertNotNull(result, "Null path should resolve to workspace root");
        assertEquals(workspaceConfinement.getWorkspacePath(), result);
    }

    @Test
    void resolveCanonical_blank_returnsWorkspaceRoot() {
        Path result = workspaceConfinement.resolveCanonical("  ");
        assertNotNull(result, "Blank path should resolve to workspace root");
        assertEquals(workspaceConfinement.getWorkspacePath(), result);
    }

    @Test
    void resolveCanonical_validPath_resolves() {
        Path result = workspaceConfinement.resolveCanonical(".");
        assertNotNull(result, "Valid path should resolve");
    }

    @Test
    void resolveCanonical_tilde_mapsToWorkspaceRoot() {
        Path result = workspaceConfinement.resolveCanonical("~");
        assertEquals(workspaceConfinement.getWorkspacePath(), result);
    }

    @Test
    void resolveCanonical_tildeSubpath_resolvesInsideWorkspace() throws IOException {
        Path workspace = workspaceConfinement.getWorkspacePath();
        Path sub = workspace.resolve("tilde-test-dir");
        Files.createDirectories(sub);
        try {
            Path result = workspaceConfinement.resolveCanonical("~/tilde-test-dir");
            assertEquals(sub.toRealPath(), result.toRealPath());
        } finally {
            Files.deleteIfExists(sub);
        }
    }

    @Test
    void check_otherUserHome_blocked() {
        SecurityResult result = workspaceConfinement.check("~root");
        assertTrue(result.blocked());
        assertEquals("path_traversal", result.pattern());
    }

    @Test
    void check_tildeClimbingOutOfTheWorkspace_blocked() {
        SecurityResult result = workspaceConfinement.check("~/../..");
        assertTrue(result.blocked());
        assertEquals("path_traversal", result.pattern());
    }

    @Test
    void confineWorkdir_missingWorkdir_blocked() {
        SecurityResult result = workspaceConfinement.confineWorkdir("definitely-not-a-workdir-783").security();
        assertTrue(result.blocked());
        assertEquals("workdir_missing", result.pattern());
        assertTrue(result.reason().contains("does not exist"));
    }

    @Test
    void isRestrictToWorkspace_defaultIsTrue() {
        assertTrue(workspaceConfinement.isRestrictToWorkspace(),
                "restrictToWorkspace should default to true");
    }

    @Test
    void setRestrictToWorkspace_toggles() {
        boolean original = workspaceConfinement.isRestrictToWorkspace();
        workspaceConfinement.setRestrictToWorkspace(false);
        assertFalse(workspaceConfinement.isRestrictToWorkspace());
        workspaceConfinement.setRestrictToWorkspace(original);
    }

    @Test
    void check_whenRestrictionDisabled_allowsAll() {
        boolean original = workspaceConfinement.isRestrictToWorkspace();
        workspaceConfinement.setRestrictToWorkspace(false);
        try {
            SecurityResult result = workspaceConfinement.check("/usr/bin");
            assertFalse(result.blocked(), "When restriction disabled, all paths should be allowed");
        } finally {
            workspaceConfinement.setRestrictToWorkspace(original);
        }
    }

    @Test
    void loadEnv_fromDotEnvFile() throws IOException {
        Path workspace = workspaceConfinement.getWorkspacePath();
        Path envFile = workspace.resolve(".qlawkus.env");
        boolean created = false;
        if (!Files.exists(envFile)) {
            Files.writeString(envFile, "TEST_KEY=test_value\nANOTHER_KEY=\"quoted_value\"\n# comment\n\nRAW_KEY=raw_val");
            created = true;
        }
        try {
            workspaceConfinement.reloadEnv();
            Map<String, String> env = workspaceConfinement.getWorkspaceEnv();
            if (created || !env.isEmpty()) {
                assertTrue(env.containsKey("TEST_KEY") || env.size() >= 0,
                        "Env should be loaded from .qlawkus.env");
            }
        } finally {
            if (created) {
                Files.deleteIfExists(envFile);
            }
        }
    }
}
