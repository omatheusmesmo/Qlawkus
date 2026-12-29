package dev.omatheusmesmo.qlawkus.sandbox.egress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;

class EgressLockTest {

    @TempDir
    Path directory;

    @Test
    void theRuleHoldsWhenACommandIsTurnedAwayAndTheAgentWaits() {
        assertTrue(EgressLock.holds(7, () -> true));
        assertFalse(EgressLock.holds(7, () -> false));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 6, 28, 52, 127, 1, -1 })
    void anyOtherResultOfTheCommandIsNoRule(int result) {
        assertFalse(EgressLock.holds(result, () -> true));
    }

    @Test
    void anAddressThatTurnsBothAwayIsNoRule() throws IOException {
        InetSocketAddress closed;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = new InetSocketAddress(socket.getInetAddress(), socket.getLocalPort());
        }
        assertFalse(new EgressLock(commandsTurnedAway(), closed).engage());
    }

    @Test
    void sudoIsNeverStartedWithAnEmptyEnvironment() throws IOException {
        assertEquals(7, new EgressLock(commandsTurnedAway()).commandResult());
    }

    /** A launcher whose sudo crashes on an empty environment, as the real one does, and else answers like curl. */
    private RunAsLauncher commandsTurnedAway() throws IOException {
        Path sudo = directory.resolve("sudo");
        Files.writeString(sudo, """
                #!/bin/sh
                [ -n "$(tr -d '\\0' < /proc/$$/environ)" ] || exit 139
                exit 7
                """);
        Files.setPosixFilePermissions(sudo, PosixFilePermissions.fromString("rwx------"));
        return new RunAsLauncher(Optional.of("agentdev"), "qlawkus", sudo.toString(), Map.of(),
                user -> Optional.of("/home/" + user));
    }

    @Test
    void theRuleIsForTheUserOfTheCommandsOnly() throws IOException {
        Path docker = Path.of("../../app/src/main/docker");
        String uid = Files.readString(docker.resolve("setup-run-as.sh")).lines()
                .filter(line -> line.startsWith("RUN_AS_UID=")).findFirst().orElseThrow().substring("RUN_AS_UID=".length());

        long rules = Files.readString(docker.resolve("egress.nft")).lines()
                .filter(line -> line.strip().equals("meta skuid != " + uid + " accept")).count();

        assertEquals(1, rules);
    }
}
