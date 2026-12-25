package dev.omatheusmesmo.qlawkus.approval;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccessProvider;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

/**
 * The floor for a conversation nobody is watching, such as a crew worker: whatever the permission matrix
 * allows, a tool of access class {@link AccessClass#DELETE} or {@link AccessClass#SEND} waits for the
 * owner. The matrix and the other approval requirements still decide everything else. The caller supplies
 * the "unattended" test, then asks this for the tool.
 */
@ApplicationScoped
public class UnattendedFloor {

    private final ToolAccessRegistry access;
    private final Iterable<DynamicToolAccessProvider> dynamic;

    @Inject
    public UnattendedFloor(ToolAccessRegistry access, Instance<DynamicToolAccessProvider> dynamic) {
        this(access, (Iterable<DynamicToolAccessProvider>) dynamic);
    }

    public UnattendedFloor(ToolAccessRegistry access) {
        this(access, List.of());
    }

    public UnattendedFloor(ToolAccessRegistry access, Iterable<DynamicToolAccessProvider> dynamic) {
        this.access = access;
        this.dynamic = dynamic;
    }

    /** Whether a call to the named tool has to wait for the owner in an unattended conversation. */
    public boolean mustWait(String toolName) {
        AccessClass accessClass = classify(toolName);
        return accessClass == AccessClass.DELETE || accessClass == AccessClass.SEND;
    }

    /**
     * The class the permission matrix would give the tool: the build's registry first, then what an
     * extension reports for a remote tool, and {@link AccessClass#EXECUTE} for anything unknown.
     */
    private AccessClass classify(String toolName) {
        return access.find(toolName).orElseGet(() -> {
            for (DynamicToolAccessProvider provider : dynamic) {
                var classified = provider.classify(toolName);
                if (classified.isPresent()) {
                    return classified.get().accessClass();
                }
            }
            return AccessClass.EXECUTE;
        });
    }
}
