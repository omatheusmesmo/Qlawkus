package dev.omatheusmesmo.qlawkus.approval;

import tools.jackson.databind.JsonNode;

/**
 * Implemented by a {@code @QlawTool} bean whose calls can point at something that changes, such as "the last request".
 *
 * <p>
 * A call that waits for the owner runs later, when that something may be another one. It is looked up before the call is
 * queued, so the owner reads what will happen and the approval runs exactly that.
 */
@FunctionalInterface
public interface SettlesArguments {

    /**
     * The arguments to queue, which are the same ones for a call that points at nothing.
     *
     * @param memoryId the conversation the call was made in, or null when it has none
     * @throws IllegalArgumentException when the call could only fail. The model gets the message and the owner is not asked.
     */
    JsonNode settle(String toolName, JsonNode arguments, String memoryId);
}
