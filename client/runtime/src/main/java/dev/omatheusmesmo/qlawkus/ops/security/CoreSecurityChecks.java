package dev.omatheusmesmo.qlawkus.ops.security;

import static dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck.when;
import static dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck.Level.HIGH;
import static dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck.Level.MEDIUM;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalConfig;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.config.WorkspaceConfig;
import dev.omatheusmesmo.qlawkus.guard.ExposureConfig;
import dev.omatheusmesmo.qlawkus.guard.canary.CanaryConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/** The checks of the settings that every distribution has. */
@ApplicationScoped
class CoreSecurityChecks implements SecurityChecks {

    private final ShellConfig shell;
    private final WorkspaceConfig workspace;
    private final ExposureConfig guard;
    private final CanaryConfig canary;
    private final ApprovalConfig approval;
    private final PermissionPolicy permissions;

    @Inject
    CoreSecurityChecks(ShellConfig shell, WorkspaceConfig workspace, ExposureConfig guard, CanaryConfig canary,
            ApprovalConfig approval, PermissionPolicy permissions) {
        this.shell = shell;
        this.workspace = workspace;
        this.guard = guard;
        this.canary = canary;
        this.approval = approval;
        this.permissions = permissions;
    }

    @Override
    public List<SecurityCheck> checks() {
        return List.of(
                new SecurityCheck("commands-run-as-agent", HIGH,
                        "Commands the model runs can read the files of the agent, its keystore included.",
                        "Set qlawkus.shell.run-as to a separate user, or deny commands with "
                                + "qlawkus.permissions.default.execute=deny",
                        List.of("qlawkus.shell.run-as", "qlawkus.permissions.default.execute"),
                        () -> when(!separateUser() && level(AccessClass.EXECUTE) != PermissionLevel.DENY, "run-as=off")),
                new SecurityCheck("workspace-unconfined", HIGH,
                        "The file tools can read and write outside the workspace.",
                        "Set qlawkus.workspace.restrict-to-workspace=true",
                        List.of("qlawkus.workspace.restrict-to-workspace"),
                        () -> when(!workspace.restrictToWorkspace(), "restrict-to-workspace=false")),
                new SecurityCheck("exposure-guard-off", HIGH,
                        "After reading a web page or an email, the agent can send data out without asking you.",
                        "Set qlawkus.guard.exposure=ask",
                        List.of("qlawkus.guard.exposure"),
                        () -> when(guard.exposure() == ExposureConfig.Exposure.OFF, "exposure=off")),
                new SecurityCheck("unseen-addresses-not-held", MEDIUM,
                        "The agent can open a web address that it put together after reading outside text.",
                        "Set qlawkus.approval.hold-unseen-addresses=true",
                        List.of("qlawkus.approval.hold-unseen-addresses"),
                        () -> when(!approval.holdUnseenAddresses(), "hold-unseen-addresses=false")),
                new SecurityCheck("canary-off", MEDIUM,
                        "Nothing tells you when something tries to send your secrets out.",
                        "Set qlawkus.guard.canary.enabled=true",
                        List.of("qlawkus.guard.canary.enabled"),
                        () -> when(!canary.enabled(), "canary=off")),
                new SecurityCheck("sends-or-deletes-not-asked", MEDIUM,
                        "The agent sends or deletes without asking you first.",
                        "Set qlawkus.permissions.default.send=ask and qlawkus.permissions.default.delete=ask",
                        List.of("qlawkus.permissions.default.send", "qlawkus.permissions.default.delete"),
                        this::allowedWithoutAsking),
                new SecurityCheck("secrets-passed-to-commands", MEDIUM,
                        "Commands get these secrets and run as the agent itself, so the model can read them.",
                        "Remove them from qlawkus.shell.secret-env, or set qlawkus.shell.run-as",
                        List.of("qlawkus.shell.secret-env", "qlawkus.shell.run-as"),
                        this::secretsPassed));
    }

    private Optional<String> allowedWithoutAsking() {
        String allowed = Stream.of(AccessClass.SEND, AccessClass.DELETE)
                .filter(operation -> level(operation) == PermissionLevel.ALLOW)
                .map(operation -> operation.name().toLowerCase(Locale.ROOT) + "=allow")
                .collect(Collectors.joining(" "));
        return when(!allowed.isEmpty(), allowed);
    }

    private Optional<String> secretsPassed() {
        String names = shell.secretEnv().entrySet().stream()
                .filter(entry -> entry.getValue().filter(value -> !value.isBlank()).isPresent())
                .map(entry -> entry.getKey()).sorted().collect(Collectors.joining(","));
        return when(!names.isEmpty() && !separateUser(), "secret-env=" + names);
    }

    private boolean separateUser() {
        return shell.runAs().filter(user -> !user.isBlank()).isPresent();
    }

    private PermissionLevel level(AccessClass operation) {
        return permissions.matrix().operationDefault(operation).level();
    }
}
