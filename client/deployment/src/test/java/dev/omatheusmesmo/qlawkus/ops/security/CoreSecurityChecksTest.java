package dev.omatheusmesmo.qlawkus.ops.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.approval.ApprovalConfig;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.config.WorkspaceConfig;
import dev.omatheusmesmo.qlawkus.guard.ExposureConfig;
import dev.omatheusmesmo.qlawkus.guard.canary.CanaryConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionMatrix;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/** Each check in both states, starting from an instance where nothing is risky. */
class CoreSecurityChecksTest {

    private final ShellConfig shell = mock(ShellConfig.class);
    private final WorkspaceConfig workspace = mock(WorkspaceConfig.class);
    private final ExposureConfig guard = mock(ExposureConfig.class);
    private final CanaryConfig canary = mock(CanaryConfig.class);
    private final ApprovalConfig approval = mock(ApprovalConfig.class);
    private final PermissionPolicy permissions = mock(PermissionPolicy.class);
    private final PermissionMatrix matrix = mock(PermissionMatrix.class);

    @BeforeEach
    void nothingIsRisky() {
        when(shell.runAs()).thenReturn(Optional.of("agentdev"));
        when(shell.secretEnv()).thenReturn(Map.of());
        when(workspace.restrictToWorkspace()).thenReturn(true);
        when(guard.exposure()).thenReturn(ExposureConfig.Exposure.ASK);
        when(canary.enabled()).thenReturn(true);
        when(approval.holdUnseenAddresses()).thenReturn(true);
        when(permissions.matrix()).thenReturn(matrix);
        when(matrix.operationDefault(any())).thenReturn(level(PermissionLevel.ASK));
    }

    @Test
    void aHardenedInstanceHasNoFinding() {
        assertEquals(Map.of(), findings());
    }

    @Test
    void commandsThatRunAsTheAgent() {
        when(shell.runAs()).thenReturn(Optional.of(" "));
        assertEquals(Map.of("commands-run-as-agent", "run-as=off"), findings());

        when(matrix.operationDefault(AccessClass.EXECUTE)).thenReturn(level(PermissionLevel.DENY));
        assertEquals(Map.of(), findings());
    }

    @Test
    void settingsTurnedOff() {
        when(workspace.restrictToWorkspace()).thenReturn(false);
        when(guard.exposure()).thenReturn(ExposureConfig.Exposure.OFF);
        when(canary.enabled()).thenReturn(false);
        when(approval.holdUnseenAddresses()).thenReturn(false);

        assertEquals(Map.of("workspace-unconfined", "restrict-to-workspace=false", "exposure-guard-off", "exposure=off",
                "canary-off", "canary=off", "unseen-addresses-not-held", "hold-unseen-addresses=false"), findings());
    }

    @Test
    void sendingOrDeletingWithoutAsking() {
        when(matrix.operationDefault(AccessClass.DELETE)).thenReturn(level(PermissionLevel.ALLOW));
        assertEquals(Map.of("sends-or-deletes-not-asked", "delete=allow"), findings());

        when(matrix.operationDefault(AccessClass.SEND)).thenReturn(level(PermissionLevel.ALLOW));
        assertEquals(Map.of("sends-or-deletes-not-asked", "send=allow delete=allow"), findings());
    }

    @Test
    void secretsForCommandsAreNamedAndNeverShown() {
        when(shell.secretEnv()).thenReturn(Map.of("B_KEY", Optional.of("the-value"), "A_KEY", Optional.of("other"), "EMPTY",
                Optional.empty()));
        assertEquals(Map.of(), findings());

        when(shell.runAs()).thenReturn(Optional.empty());
        assertEquals("secret-env=A_KEY,B_KEY", findings().get("secrets-passed-to-commands"));
    }

    private Map<String, String> findings() {
        return new CoreSecurityChecks(shell, workspace, guard, canary, approval, permissions).checks().stream()
                .filter(check -> check.finding().get().isPresent())
                .collect(Collectors.toMap(SecurityCheck::id, check -> check.finding().get().orElseThrow()));
    }

    private static PermissionMatrix.Decision level(PermissionLevel level) {
        return new PermissionMatrix.Decision(level, PermissionMatrix.Layer.values()[0], "test");
    }
}
