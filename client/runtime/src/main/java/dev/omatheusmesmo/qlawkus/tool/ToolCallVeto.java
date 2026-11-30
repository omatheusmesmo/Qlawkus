package dev.omatheusmesmo.qlawkus.tool;

import java.util.Optional;

/**
 * Refuses every tool call of a conversation whose work is over, for example a crew worker that was cancelled
 * or timed out while its model turn was still running. It is asked right before each call runs, so the bean
 * has to answer without doing work.
 */
public interface ToolCallVeto {

    /** The text the model gets instead of a result, or empty to let the call in {@code memoryId} run. */
    Optional<String> refusal(String memoryId);
}
