package dev.omatheusmesmo.qlawkus.approval;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;

/**
 * Lets the model ask the owner before an allowed call it doubts. The real call still runs through the normal tool
 * chain, so this can only add a hold and never reaches a hidden tool or skips a gate.
 */
@QlawTool
@ApplicationScoped
public class AskFirstTool {

    static final String TOOL_NAME = "askFirst";

    private final DoubtHold doubt;
    private final PermissionPolicy permissions;

    @Inject
    public AskFirstTool(DoubtHold doubt, PermissionPolicy permissions) {
        this.doubt = doubt;
        this.permissions = permissions;
    }

    @ToolAccess(AccessClass.READ)
    @Tool("Make the next call to a tool wait for the owner with your reason. Only adds a check; never skips one.")
    public String askFirst(
            @P("Exact tool name") String tool,
            @P("Why you want the owner to check") String reason,
            @ToolMemoryId Object memoryId) {
        if (memoryId == null || memoryId.toString().isBlank()) {
            return "Error: no active conversation.";
        }
        if (tool == null || tool.isBlank()) {
            return "Error: tool name is required.";
        }
        if (reason == null || reason.isBlank()) {
            return "Error: reason is required.";
        }
        String toolName = tool.strip();
        if (TOOL_NAME.equals(toolName)) {
            return "Error: cannot flag " + TOOL_NAME + " itself.";
        }
        if (!canWait(toolName)) {
            return "Error: a call to " + toolName + " cannot wait for approval. Use the exact name of one of your tools, "
                    + "or ask in your answer and stop.";
        }
        doubt.flag(memoryId.toString(), toolName, reason);
        return "Flagged the next call to " + toolName + " in this conversation to wait for the owner's approval.";
    }

    /** A tool outside the matrix, or one nobody has, would never wait, and the model would think it did. */
    private boolean canWait(String tool) {
        return permissions.matrix().registry().entry(tool).map(ToolAccessEntry::gated)
                .orElseGet(() -> permissions.resolve(tool).dynamicSource().isPresent());
    }
}
