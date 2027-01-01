package dev.omatheusmesmo.qlawkus.usage;

import java.util.Locale;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;

/** What a model call was made for. */
public enum UsageOrigin {

    /** A turn of the owner, on any channel, with the small calls around it. */
    CHAT,
    /** A turn nobody waits for: a scheduled task, a routine or a message from another session. */
    SCHEDULED,
    HEARTBEAT,
    CREW,
    /** Work outside a turn: memory, skills and specialist runs. */
    MAINTENANCE;

    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * The origin of a call that this thread is about to make. Ask before the call, because a streamed answer arrives on a
     * thread that knows nothing of the turn.
     */
    public static UsageOrigin current(AgentDeliveryContext delivery) {
        AgentTurn turn = AgentTurn.current();
        String workload = WorkloadContext.current();
        String conversation = turn == null ? delivery.memoryId() : turn.conversation();
        if (WorkloadContext.CREW.equals(workload) || ConversationId.isCrew(conversation)) {
            return CREW;
        }
        if (turn == null && WorkloadContext.BATCH.equals(workload)) {
            return MAINTENANCE;
        }
        if (ConversationId.HEARTBEAT.equals(conversation)) {
            return HEARTBEAT;
        }
        return delivery.unattended() ? SCHEDULED : CHAT;
    }
}
