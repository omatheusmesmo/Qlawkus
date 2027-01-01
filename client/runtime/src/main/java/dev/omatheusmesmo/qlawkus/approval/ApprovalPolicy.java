package dev.omatheusmesmo.qlawkus.approval;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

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

    /**
     * Why a call to a tool waits for the owner.
     */
    public enum Wait {
        /** Nothing holds it. */
        NONE,
        /** A rule the owner set: the matrix says {@code ask}, or the tool is named in {@code qlawkus.approval.tools}. */
        OWNER_RULE,
        /** An extension requires it. */
        GUARD;

        /** Whether a call that gets this answer waits for the owner. */
        public boolean waits() {
            return this != NONE;
        }
    }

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
     * Why a call to the named tool must be approved by the owner before it runs. Every requirement is asked
     * even when the matrix already asks or the list already names the tool: an unattended hold is counted by the
     * requirement that decides it, and a hold the matrix would also impose is still a hold.
     */
    public Wait waitFor(String toolName) {
        UnattendedHolds.clear();
        if (guardAsks(toolName) || followedBy(toolName, this::guardAsks)) {
            return Wait.GUARD;
        }
        boolean ownerRule = permissions.levelOf(toolName) == PermissionLevel.ASK || listed(toolName)
                || followedBy(toolName, this::listed);
        return ownerRule ? Wait.OWNER_RULE : Wait.NONE;
    }

    /** {@link #waitFor} as a yes or no. */
    public boolean requires(String toolName) {
        return waitFor(toolName).waits();
    }

    /** Why the tool waits for a reason other than the matrix: the approval list or an extension. */
    @Override
    public Optional<String> reasonFor(String toolName) {
        return reasonOf(toolName).or(() -> ToolGates.likeOf(toolName).flatMap(this::reasonOf));
    }

    private Optional<String> reasonOf(String toolName) {
        boolean extensionAsks = guardAsks(toolName);
        if (listed(toolName)) {
            return Optional.of("listed in qlawkus.approval.tools");
        }
        return extensionAsks ? Optional.of("required by an extension") : Optional.empty();
    }

    private boolean guardAsks(String toolName) {
        boolean asks = false;
        for (ApprovalRequirement requirement : requirements) {
            asks |= requirement.requires(toolName);
        }
        return asks;
    }

    private boolean listed(String toolName) {
        return config.tools().orElse(List.of()).contains(toolName);
    }

    private static boolean followedBy(String toolName, Predicate<String> asks) {
        return ToolGates.likeOf(toolName).map(asks::test).orElse(false);
    }
}
