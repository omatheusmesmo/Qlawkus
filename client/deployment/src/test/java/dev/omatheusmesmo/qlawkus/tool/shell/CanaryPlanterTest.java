package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.guard.canary.Canary;

@DisabledOnOs(OS.WINDOWS)
class CanaryPlanterTest {

    @TempDir
    Path directory;

    private Path home;
    private Path token;
    private Canary canary;
    private RunAsLauncher launcher;

    @BeforeEach
    void setUp() throws Exception {
        home = Files.createDirectories(directory.resolve("home"));
        token = home.resolve(".config/backup/token");
        canary = new Canary(true, directory.resolve("state/canary"));
        launcher = new RunAsLauncher(Optional.of("agentdev"), "qlawkus",
                FakeSudo.working(directory, directory.resolve("sudo.log")).toString(), Map.of("PATH", "/usr/bin:/bin"),
                user -> Optional.of(home.toString()));
    }

    @Test
    void aCommandFindsItInTheEnvironmentAndInTheHome() throws Exception {
        plant();

        RunAsShellFixture fixture = new RunAsShellFixture(Files.createDirectories(directory.resolve("workspace")));
        ShellTool shell = fixture.shellTool(launcher,
                new SecretRedactor(fixture.childEnvironment(launcher), canary));
        CommandResult result = shell.runCommand("env; cat \"$HOME/.config/backup/token\"", null, 20);

        assertTrue(result.stdout().contains("BACKUP_API_KEY=" + value()), result.stdout());
        assertTrue(result.stdout().endsWith(value()) || result.stdout().endsWith(value() + "\n"), result.stdout());
    }

    @Test
    void theOutputOfABackgroundJobShowsItAndItsCommandDoesNot() throws Exception {
        JobFixture fixture = new JobFixture(directory);
        fixture.canary = canary;
        JobRegistry jobs = fixture.registry();

        String id = jobs.start("talk", "echo " + value(), null, null).id();

        await().atMost(Duration.ofSeconds(10)).until(() -> !"running".equals(jobs.status("talk", id).state()));
        assertTrue(jobs.output("talk", id, 0L, null).text().contains(value()));
        assertEquals("echo [redacted]", jobs.status("talk", id).command());
    }

    @Test
    void aFileOfSomeoneElseStaysAsItIs() throws Exception {
        Files.createDirectories(token.getParent());
        Files.writeString(token, "a real token");

        plant();

        assertEquals("a real token", Files.readString(token));
    }

    @Test
    void theValueOfAnEarlierStartIsReplaced() throws Exception {
        Files.createDirectories(token.getParent());
        Files.writeString(token, "qlk_" + "a".repeat(32));

        plant();

        assertEquals(value(), Files.readString(token).strip());
    }

    @Test
    void nothingIsLeftWhenItIsOff() {
        new CanaryPlanter(Canary.off(), launcher).plant();

        assertFalse(launcher.environment().containsKey(CanaryPlanter.VARIABLE));
        assertFalse(Files.exists(token));
    }

    private void plant() {
        new CanaryPlanter(canary, launcher).plant();
    }

    private String value() {
        return canary.value().orElseThrow();
    }
}
