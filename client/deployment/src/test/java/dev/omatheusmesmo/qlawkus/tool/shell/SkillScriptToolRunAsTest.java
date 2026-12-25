package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.SkillScriptsConfig;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;

/**
 * A skill script is one more command of the shell tool, so it reaches the run-as user only through the
 * launcher. The script path inside the agent's private state directory is outside what that user can
 * read, which the failure message says.
 */
@DisabledOnOs(OS.WINDOWS)
class SkillScriptToolRunAsTest {

    @TempDir
    Path directory;

    private SkillScriptTool toolOver(ShellTool shell, Path scriptsDir) {
        SkillStore skills = mock(SkillStore.class);
        when(skills.scriptsOf("triage")).thenReturn(Optional.of(new SkillScripts(scriptsDir, false)));
        SkillScriptsConfig config = mock(SkillScriptsConfig.class);
        when(config.enabled()).thenReturn(true);
        when(config.timeout()).thenReturn(Duration.ofSeconds(30));
        SkillScriptTool tool = new SkillScriptTool();
        tool.skills = skills;
        tool.config = config;
        tool.shell = shell;
        return tool;
    }

    @Test
    void aScriptRunsThroughTheLauncherAsTheRunAsUser() throws Exception {
        Path log = directory.resolve("sudo.log");
        Path scriptsDir = Files.createDirectories(directory.resolve("skill/scripts"));
        Path script = scriptsDir.resolve("run.sh");
        Files.writeString(script, "#!/bin/sh\necho script-ran\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        RunAsShellFixture fixture = new RunAsShellFixture(Files.createDirectories(directory.resolve("workspace")));
        ShellTool shell = fixture.shellTool(RunAsShellFixture.launcher(FakeSudo.working(directory, log), "/usr/bin:/bin"));

        CommandResult result = toolOver(shell, scriptsDir).runSkillScript("triage", "run.sh", List.of("one"), null);

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals("script-ran", result.stdout().trim());
        List<String> invocations = FakeSudo.invocations(log);
        assertEquals(1, invocations.size(), invocations.toString());
        assertTrue(invocations.get(0).startsWith("-n -u agentdev /usr/bin/env -i "), invocations.get(0));
        assertTrue(invocations.get(0).contains(script.toRealPath().toString()), invocations.get(0));
    }

    @Test
    void aScriptTheRunAsUserCannotExecuteExplainsWhy() throws Exception {
        Path log = directory.resolve("sudo.log");
        Path scriptsDir = Files.createDirectories(directory.resolve("skill/scripts"));
        Files.writeString(scriptsDir.resolve("run.sh"), "#!/bin/sh\necho script-ran\n");
        RunAsShellFixture fixture = new RunAsShellFixture(Files.createDirectories(directory.resolve("workspace")));
        ShellTool shell = fixture.shellTool(RunAsShellFixture.launcher(FakeSudo.working(directory, log), "/usr/bin:/bin"));

        CommandResult result = toolOver(shell, scriptsDir).runSkillScript("triage", "run.sh", null, null);

        assertEquals(126, result.exitCode(), result.toString());
        assertTrue(result.stderr().contains("run-as"), result.stderr());
    }
}
