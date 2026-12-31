package dev.omatheusmesmo.qlawkus.approval;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;

/**
 * The entry point the tool chain calls instead of running a gated tool. It records the request and
 * returns the text the model is given in place of the tool's result.
 */
public interface ApprovalGate {

    /** Records the call as pending and returns what the model should be told. Never runs the tool. */
    String requestApproval(String toolName, String rawArguments, String memoryId,
            AgentDeliveryContext.Snapshot origin);

    /**
     * Records an {@link OwnerAction} as pending and tells the owner how to decide it. Used by the owner's
     * own frontends, never by a tool call. Empty when the queue is full. The same action with the same
     * arguments from the same chat is one request while it waits.
     *
     * @return the id of the pending request
     */
    Optional<String> requestOwnerAction(String action, String arguments, String preview,
            AgentDeliveryContext.Snapshot origin);

    /** How many requests are waiting for the owner right now, for any surface that shows the queue. */
    int pendingCount();
}
