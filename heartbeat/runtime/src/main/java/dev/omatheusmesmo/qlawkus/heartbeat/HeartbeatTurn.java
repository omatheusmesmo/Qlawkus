package dev.omatheusmesmo.qlawkus.heartbeat;

import dev.omatheusmesmo.qlawkus.task.TaskDestination;

/**
 * Runs one heartbeat prompt as an agent turn and returns what the agent answered. The destination is the
 * owner chat bound to the heartbeat, or {@code null} when it has none.
 */
public interface HeartbeatTurn {

    String run(String prompt, TaskDestination destination);
}
