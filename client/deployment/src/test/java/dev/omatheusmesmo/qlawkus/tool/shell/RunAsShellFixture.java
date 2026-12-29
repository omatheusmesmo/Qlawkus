package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * Builds the shell collaborators by hand around a launcher, with an agent that has a secret
 * pass-through and a workspace env file configured, so each test can prove neither reaches a command.
 */
final class RunAsShellFixture {

    static final String CANARY_VALUE = "canary-secret-value-0123456789";

    final ShellConfig shellConfig = mock(ShellConfig.class);

    final WorkspaceConfinement confinement;

    final AgentDeliveryContext delivery = new AgentDeliveryContext();

    final Path workspace;

    RunAsShellFixture(Path workspace) {
        this.workspace = workspace;
        when(shellConfig.envAllowlist()).thenReturn(List.of("PATH", "HOME", "USER", "LANG", "LC_*", "TZ", "TERM",
                "SHELL", "JAVA_HOME", "TMPDIR"));
        when(shellConfig.secretEnv()).thenReturn(Map.of("GH_TOKEN", Optional.of(CANARY_VALUE),
                "QLAWKUS_TEST_SECRET", Optional.of(CANARY_VALUE)));
        if (!Files.isDirectory(workspace)) {
            throw new IllegalStateException("workspace is not a directory: " + workspace);
        }
        WorkspaceConfinement real = new WorkspaceConfinement(null, RunAsLauncher.disabled());
        real.workspaceRoot = workspace.toAbsolutePath().normalize().toString();
        real.restrictToWorkspace = true;
        real.workspaceEnv = Map.of("WORKSPACE_FILE_VARIABLE", CANARY_VALUE);
        confinement = spy(real);
    }

    static RunAsLauncher launcher(Path sudo, String path) {
        return new RunAsLauncher(Optional.of("agentdev"), "qlawkus", sudo.toString(),
                Map.of("PATH", path, "CANARY_SECRET", CANARY_VALUE, "LLM_API_KEY", CANARY_VALUE),
                user -> Optional.of("/home/" + user));
    }

    ChildEnvironment childEnvironment(RunAsLauncher launcher) {
        return new ChildEnvironment(shellConfig, confinement, launcher, githubConnection());
    }

    /** What the configuration alone gives, with nothing in the keystore. */
    GitHubConnection githubConnection() {
        return githubConnection(shellConfig);
    }

    static GitHubConnection githubConnection(ShellConfig shellConfig) {
        return new GitHubConnection(shellConfig, null, new SmallRyeConfigBuilder().build());
    }

    ShellTool shellTool(RunAsLauncher launcher) {
        SecretRedactor redactor = mock(SecretRedactor.class);
        when(redactor.redact(any())).thenAnswer(call -> call.getArgument(0));
        when(redactor.redactOutput(any())).thenAnswer(call -> call.getArgument(0));
        return shellTool(launcher, redactor);
    }

    ShellTool shellTool(RunAsLauncher launcher, SecretRedactor redactor) {
        CommandFilter filter = mock(CommandFilter.class);
        when(filter.check(any())).thenReturn(new SecurityResult(false, "", "", ""));
        ShellTool tool = new ShellTool(shellConfig, filter, confinement, childEnvironment(launcher), delivery,
                new ConversationTokens(), redactor, launcher);
        tool.workspaceRoot = workspace.toString();
        tool.maxConcurrent = 10;
        tool.maxOutputBytes = 1 << 20;
        tool.maxOutputLines = 5000;
        return tool;
    }
}
