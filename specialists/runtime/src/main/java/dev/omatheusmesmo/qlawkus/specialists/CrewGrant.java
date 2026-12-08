package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;
import java.util.Set;

import dev.omatheusmesmo.qlawkus.cognition.MemorySlice;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * What the orchestrator allowed one worker: an access ceiling, when the list is not empty the only tools it may
 * be offered, and the slices of the owner's memory it may see (none unless the task shared some). It narrows the
 * owner's permission matrix and never widens it.
 */
@RegisterForReflection
public record CrewGrant(CrewAccess access, List<String> tools, Set<MemorySlice> memory) {

    static final CrewGrant READ_ONLY = new CrewGrant(CrewAccess.READ, List.of());

    public CrewGrant {
        tools = tools == null ? List.of() : List.copyOf(tools);
        memory = memory == null ? Set.of() : Set.copyOf(memory);
    }

    public CrewGrant(CrewAccess access, List<String> tools) {
        this(access, tools, Set.of());
    }

    /** Whether a tool of this class and name may be offered to the worker. */
    boolean allows(AccessClass accessClass, String toolName) {
        return access.covers(accessClass) && (tools.isEmpty() || tools.contains(toolName));
    }

    String describe() {
        String list = tools.isEmpty() ? "" : ", only " + String.join(", ", tools);
        String shared = memory.isEmpty() ? ""
                : ", memory " + String.join(", ", memory.stream().sorted().map(MemorySlice::word).toList());
        return "access " + access.word() + list + shared;
    }
}
