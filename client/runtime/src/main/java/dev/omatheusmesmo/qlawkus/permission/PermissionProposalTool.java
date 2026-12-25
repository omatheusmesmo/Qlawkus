package dev.omatheusmesmo.qlawkus.permission;

import java.util.Locale;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;

/**
 * Model-facing tool for proposing tool-permission changes in natural language. It only submits a
 * pending owner approval request through {@link PermissionService}; it never mutates the live policy
 * or {@code state.json}, even when tightening. It is in no toolkit: a model that does not see it answers
 * "always ask me first" with a note in its memory, which holds nothing back.
 */
@QlawTool
@ApplicationScoped
public class PermissionProposalTool {

    private final PermissionService permissions;
    private final AgentDeliveryContext delivery;

    @Inject
    public PermissionProposalTool(PermissionService permissions, AgentDeliveryContext delivery) {
        this.permissions = permissions;
        this.delivery = delivery;
    }

    @ToolAccess(AccessClass.READ)
    @Tool("Propose a change to what the tools may do, for the owner to approve or deny. Use it whenever the owner wants "
            + "to be asked before you do something, or no longer asked: a note in memory or in the profile holds no tool "
            + "back. Choose one kind: 'cell' (needs group, operation, level), 'tool' (needs tool and level), 'preset' "
            + "(needs preset) or 'reset' (nothing else).")
    public String proposePermissionChange(
            @P("Kind of change: 'cell', 'tool', 'preset', or 'reset'.") String kind,
            @P(value = "For kind 'cell': tool group name (such as 'calendar', 'drive', 'gmail', 'shell') or 'default' "
                    + "for the operation default row.", required = false) String group,
            @P(value = "For kind 'cell': operation access class: read, create, update, delete, send, or execute.", required = false) String operation,
            @P(value = "For kind 'tool': exact tool name (such as 'deleteEvent' or 'runCommand').", required = false) String tool,
            @P(value = "For kind 'cell' or 'tool': proposed level: allow, ask, or deny.", required = false) String level,
            @P(value = "For kind 'preset': preset name: readonly, ask-writes, or trusted.", required = false) String preset) {
        String normalizedKind = clean(kind);
        if (normalizedKind == null) {
            return rejected("missing 'kind'; use cell, tool, preset, or reset");
        }
        AgentDeliveryContext.Snapshot origin = delivery.snapshot();
        PermissionService.Actor actor = PermissionService.Actor.model(origin.memoryId(), origin.providerId());
        return switch (normalizedKind.toLowerCase(Locale.ROOT)) {
            case "cell" -> proposeCell(clean(group), clean(operation), clean(tool), clean(level), clean(preset), actor,
                    origin);
            case "tool" -> proposeTool(clean(group), clean(operation), clean(tool), clean(level), clean(preset), actor,
                    origin);
            case "preset" -> proposePreset(clean(group), clean(operation), clean(tool), clean(level), clean(preset),
                    actor, origin);
            case "reset" -> proposeReset(clean(group), clean(operation), clean(tool), clean(level), clean(preset), actor,
                    origin);
            default -> rejected("unknown kind '" + normalizedKind + "'; use cell, tool, preset, or reset");
        };
    }

    private String proposeCell(String group, String operation, String tool, String level, String preset,
            PermissionService.Actor actor, AgentDeliveryContext.Snapshot origin) {
        if (tool != null) {
            return rejected("for kind 'cell', do not provide 'tool'");
        }
        if (preset != null) {
            return rejected("for kind 'cell', do not provide 'preset'");
        }
        if (group == null) {
            return rejected("for kind 'cell', 'group' is required");
        }
        if (operation == null) {
            return rejected("for kind 'cell', 'operation' is required");
        }
        if (level == null) {
            return rejected("for kind 'cell', 'level' is required");
        }
        return format(permissions.proposeCell(group, operation, level, actor, origin));
    }

    private String proposeTool(String group, String operation, String tool, String level, String preset,
            PermissionService.Actor actor, AgentDeliveryContext.Snapshot origin) {
        if (group != null) {
            return rejected("for kind 'tool', do not provide 'group'");
        }
        if (operation != null) {
            return rejected("for kind 'tool', do not provide 'operation'");
        }
        if (preset != null) {
            return rejected("for kind 'tool', do not provide 'preset'");
        }
        if (tool == null) {
            return rejected("for kind 'tool', 'tool' is required");
        }
        if (level == null) {
            return rejected("for kind 'tool', 'level' is required");
        }
        return format(permissions.proposeTool(tool, level, actor, origin));
    }

    private String proposePreset(String group, String operation, String tool, String level, String preset,
            PermissionService.Actor actor, AgentDeliveryContext.Snapshot origin) {
        if (group != null || operation != null || tool != null || level != null) {
            return rejected("for kind 'preset', only 'preset' may be provided (unexpected group, operation, tool, or level)");
        }
        if (preset == null) {
            return rejected("for kind 'preset', 'preset' is required");
        }
        return format(permissions.proposePreset(preset, actor, origin));
    }

    private String proposeReset(String group, String operation, String tool, String level, String preset,
            PermissionService.Actor actor, AgentDeliveryContext.Snapshot origin) {
        if (group != null || operation != null || tool != null || level != null || preset != null) {
            return rejected("for kind 'reset', do not provide group, operation, tool, level, or preset");
        }
        return format(permissions.proposeReset(actor, origin));
    }

    private static String format(PermissionService.Outcome outcome) {
        return switch (outcome.status()) {
            case PENDING -> "Pending owner approval (request " + outcome.requestId() + "): " + outcome.message()
                    + ". This change has NOT been applied yet and waits for the owner's decision.";
            case UNCHANGED -> outcome.message();
            case REJECTED -> rejected(outcome.message());
            case APPLIED -> rejected("unexpected direct application");
        };
    }

    private static String rejected(String reason) {
        return "Proposal rejected: " + reason + ".";
    }

    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
