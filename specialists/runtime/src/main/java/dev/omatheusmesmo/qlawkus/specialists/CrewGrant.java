package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.List;

/**
 * What the orchestrator allowed one worker: an access ceiling and, when the list is not empty, the only
 * tools it may be offered. It narrows the owner's permission matrix and never widens it.
 */
@RegisterForReflection
public record CrewGrant(CrewAccess access, List<String> tools) {

    static final CrewGrant READ_ONLY = new CrewGrant(CrewAccess.READ, List.of());

    public CrewGrant {
        tools = tools == null ? List.of() : List.copyOf(tools);
    }

    /** Whether a tool of this class and name may be offered to the worker. */
    boolean allows(AccessClass accessClass, String toolName) {
        return access.covers(accessClass) && (tools.isEmpty() || tools.contains(toolName));
    }

    String describe() {
        String list = tools.isEmpty() ? "" : ", only " + String.join(", ", tools);
        return "access " + access.word() + list;
    }
}
