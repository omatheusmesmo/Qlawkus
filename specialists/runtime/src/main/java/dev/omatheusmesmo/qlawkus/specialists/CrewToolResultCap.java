package dev.omatheusmesmo.qlawkus.specialists;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.tool.ToolResultCap;

/**
 * Lowers tool result limits during a crew worker turn so fetched pages and search results do not bloat
 * subsequent tool-loop rounds beyond the worker's context window.
 */
@ApplicationScoped
public class CrewToolResultCap implements ToolResultCap {

    private static final int MIN_CHARS = 512;

    private final SpecialistsConfig config;
    private final AgentDeliveryContext delivery;

    @Inject
    public CrewToolResultCap(SpecialistsConfig config, AgentDeliveryContext delivery) {
        this.config = config;
        this.delivery = delivery;
    }

    @Override
    public int cap(int toolMaxChars) {
        if (isCrewTurn()) {
            return Math.min(toolMaxChars, Math.max(MIN_CHARS, config.crew().maxToolResultChars()));
        }
        return toolMaxChars;
    }

    private boolean isCrewTurn() {
        return ConversationId.isCrew(delivery.snapshot().memoryId())
                || WorkloadContext.CREW.equals(WorkloadContext.current());
    }
}
