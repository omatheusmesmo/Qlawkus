package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * The files the broker leaves on disk for the run-as user: the command clients open to its group and to
 * nobody else, and the capability in a directory the run-as user created for itself.
 */
@DisabledOnOs(OS.WINDOWS)
class GitHubBrokerClientFilesTest {

    @TempDir
    Path directory;

    private RunAsLauncher launcher;

    private GitHubCommandBroker broker;

    @BeforeEach
    void prepareBroker() throws IOException {
        assumeTrue(installed("gh") && installed("git"), "the broker needs gh and git");
        launcher = RunAsShellFixture.launcher(FakeSudo.warning(directory), "/usr/bin:/bin");
        broker = new GitHubCommandBroker(null, null, null, launcher,
                new RunAsShellFixture(Files.createDirectories(directory.resolve("workspace")))
                        .githubConnection(),
                null, null);
    }

    @AfterEach
    void removeFiles() {
        if (broker != null) {
            broker.cleanup();
        }
    }

    @Test
    void theClientsAreOpenToTheRunAsGroupAndToNobodyElse() throws IOException {
        assertEquals(Optional.empty(), broker.configure());

        Path clients = Path.of(launcher.environment().get("PATH").split(":")[0]);
        int group = launcher.groupId().orElseThrow();
        try (Stream<Path> files = Files.walk(clients)) {
            List<Path> all = files.toList();
            assertTrue(all.contains(clients.resolve("gh")) && all.contains(clients.resolve("git"))
                    && all.contains(clients.resolve("hooks/prepare-commit-msg")), all.toString());
            for (Path file : all) {
                assertEquals("rwxr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)),
                        file.toString());
                assertEquals(group, Files.getAttribute(file, "unix:gid"), file.toString());
            }
        }
    }

    @Test
    void theCapabilityIsReadableByItsOwnerOnlyAndGoesAwayWithTheBroker() throws IOException {
        assertEquals(Optional.empty(), broker.configure());

        Path key = Path.of(launcher.environment().get("QLAWKUS_GITHUB_BROKER_KEY_FILE"));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(key)));
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(key.getParent())));
        assertTrue(broker.authorized("Bearer " + Files.readString(key)));

        broker.cleanup();

        assertFalse(Files.exists(key.getParent()));
    }

    private static boolean installed(String command) {
        return Arrays.stream(System.getenv("PATH").split(":"))
                .anyMatch(entry -> Files.isExecutable(Path.of(entry).resolve(command)));
    }
}
