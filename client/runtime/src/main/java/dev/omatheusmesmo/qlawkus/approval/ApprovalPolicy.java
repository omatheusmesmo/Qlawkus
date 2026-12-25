package dev.omatheusmesmo.qlawkus.approval;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.ToolGates;
import dev.omatheusmesmo.qlawkus.permission.ToolPermissions;

/**
 * Decides which tools wait for the owner: the ones the permission matrix says {@code ask} for, the ones
 * named in {@code qlawkus.approval.tools}, and the ones an extension asks for through
 * {@link ApprovalRequirement}. The three only ever add to each other: a matrix {@code allow} never lifts
 * a tool the list or an extension named. A tool that follows another one ({@link ToolGates}) is also held for
 * whatever holds the tool it follows.
 */
@ApplicationScoped
public class ApprovalPolicy implements ApprovalReasons {

    private final ApprovalConfig config;
    private final Iterable<ApprovalRequirement> requirements;
    private final ToolPermissions permissions;

    @Inject
    public ApprovalPolicy(ApprovalConfig config, Instance<ApprovalRequirement> requirements,
            ToolPermissions permissions) {
        this(config, (Iterable<ApprovalRequirement>) requirements, permissions);
    }

    ApprovalPolicy(ApprovalConfig config, Iterable<ApprovalRequirement> requirements, ToolPermissions permissions) {
        this.config = config;
        this.requirements = requirements;
        this.permissions = permissions;
    }

    /**
     * Whether a call to the named tool must be approved by the owner before it runs. Every requirement is asked
     * even when the matrix already asks or the list already names the tool: an unattended hold is counted by the
     * requirement that decides it, and a hold the matrix would also impose is still a hold.
     */
    public boolean requires(String toolName) {
        UnattendedHolds.clear();
        boolean matrixAsks = permissions.levelOf(toolName) == PermissionLevel.ASK;
        return reasonFor(toolName).isPresent() || matrixAsks;
    }

    /** Why the tool waits for a reason other than the matrix: the approval list or an extension. */
    @Override
    public Optional<String> reasonFor(String toolName) {
        return reasonOf(toolName).or(() -> ToolGates.likeOf(toolName).flatMap(this::reasonOf));
    }

    private Optional<String> reasonOf(String toolName) {
        boolean extensionAsks = false;
        for (ApprovalRequirement requirement : requirements) {
            extensionAsks |= requirement.requires(toolName);
        }
        if (config.tools().orElse(List.of()).contains(toolName)) {
            return Optional.of("listed in qlawkus.approval.tools");
        }
        return extensionAsks ? Optional.of("required by an extension") : Optional.empty();
    }
}
