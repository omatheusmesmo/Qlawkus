package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;

/**
 * A stdio MCP server is started through the run-as launcher when it is enabled: only the variables of its
 * connection plus the launcher's base list reach it, it is ended through the launcher when the connection
 * is removed, and a launcher that fails never runs the server as the agent. A stand-in {@code sudo} lets
 * the tests run with one user.
 */
@DisabledOnOs(OS.WINDOWS)
class McpStdioRunAsTest {
    static final String CANARY = "canary-secret-value-0123456789";

    @TempDir
    Path root;

    private Path fakeSudo(String name, String body) throws Exception {
        Path script = root.resolve(name);
        Files.writeString(script, "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '" + root.resolve("sudo.log") + "'\n" + body);
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        return script;
    }

    private RunAsLauncher launcher(Path sudo) {
        return new RunAsLauncher(Optional.of("agentdev"), "qlawkus", sudo.toString(),
                Map.of("PATH", System.getenv("PATH"), "CANARY_SECRET", CANARY, "LLM_API_KEY", CANARY),
                user -> Optional.of("/home/" + user));
    }

    private List<String> invocations() throws Exception {
        Path log = root.resolve("sudo.log");
        return Files.exists(log) ? Files.readAllLines(log) : List.of();
    }

    private List<String> javaCommand() throws Exception {
        Path args = root.resolve("stdio-java.args");
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Files.writeString(args, "-cp\n\"" + classpath.replace("\\", "\\\\").replace("\"", "\\\"")
                + "\"\n" + FakeMcpStdioServer.class.getName() + "\n");
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "@" + args);
    }

    @Test
    void theServerStartsThroughTheLauncherWithOnlyItsConnectionVariablesAndTheBaseList() throws Exception {
        Path sudo = fakeSudo("fake-sudo", "[ \"$1\" = \"-n\" ] && shift\n[ \"$1\" = \"-u\" ] && shift 2\n\"$@\"\nexit $?\n");
        long pid;
        try (var fixture = new McpFixture(root, launcher(sudo))) {
            String alias = "qlawkus.mcp.servers.local.environment.MCP_FIXTURE_KEY";
            fixture.secrets.setSecret(alias, "fixture-process-key");
            fixture.registry.put(new McpConnection("local", McpTransport.STDIO, true, null, javaCommand(),
                    Map.of(), Map.of("MCP_FIXTURE_KEY", alias), FakeMcpProtocol.LEGACY));
            var tools = fixture.tools();

            assertEquals("filtered=true;explicit=true",
                    McpRegistryContractTest
                            .body(McpRegistryContractTest.invoke(tools, "mcp_local_environment", "").resultText()));
            pid = Long.parseLong(McpRegistryContractTest.body(
                    McpRegistryContractTest.invoke(tools, "mcp_local_pid", "").resultText()));
            List<String> lines = invocations();
            assertEquals(1, lines.size(), lines.toString());
            assertTrue(lines.get(0).startsWith("-n -u agentdev /usr/bin/env -i HOME=/home/agentdev "), lines.get(0));
            assertFalse(lines.get(0).contains("fixture-process-key"), "its secret is never on the command line");
            assertFalse(lines.get(0).contains("MCP_FIXTURE_KEY"), lines.get(0));
            assertFalse(lines.get(0).contains("CANARY_SECRET"), lines.get(0));
            assertFalse(lines.get(0).contains(CANARY), lines.get(0));
            assertTrue(fixture.registry.remove("local"));
        }
        Awaitility.await().atMost(Duration.ofSeconds(10))
                .until(() -> ProcessHandle.of(pid).map(process -> !process.isAlive()).orElse(true));
        assertTrue(invocations().stream().anyMatch(line -> line.contains("/bin/sh -c kill -KILL -- ")
                && line.contains(Long.toString(pid))), invocations().toString());
    }

    @Test
    void aLauncherThatCannotRunNeverStartsTheServerAsTheAgent() throws Exception {
        Path marker = root.resolve("ran-as-the-agent");
        Path refusing = fakeSudo("refusing-sudo", "echo 'sudo: a password is required' >&2\nexit 1\n");
        List<String> command = List.of("/bin/sh", "-c", "touch '" + marker + "'; sleep 30");
        try (var fixture = new McpFixture(root, launcher(refusing))) {
            assertThrows(McpRegistryException.class, () -> fixture.registry.put(new McpConnection("local",
                    McpTransport.STDIO, true, null, command, Map.of(), Map.of(), FakeMcpProtocol.LEGACY)));
        }
        assertFalse(Files.exists(marker));
    }

    @Test
    void aMissingSudoNeverStartsTheServerAsTheAgent() throws Exception {
        Path marker = root.resolve("ran-as-the-agent");
        List<String> command = List.of("/bin/sh", "-c", "touch '" + marker + "'; sleep 30");
        try (var fixture = new McpFixture(root, launcher(root.resolve("no-such-sudo")))) {
            assertThrows(McpRegistryException.class, () -> fixture.registry.put(new McpConnection("local",
                    McpTransport.STDIO, true, null, command, Map.of(), Map.of(), FakeMcpProtocol.LEGACY)));
        }
        assertFalse(Files.exists(marker));
    }
}
