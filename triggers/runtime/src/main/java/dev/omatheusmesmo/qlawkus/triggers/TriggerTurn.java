package dev.omatheusmesmo.qlawkus.triggers;

import dev.omatheusmesmo.qlawkus.task.OwnerChat;

/** Runs one accepted trigger as an agent turn and delivers the reply to the owner's chat. */
@FunctionalInterface
public interface TriggerTurn {

    void run(Request request);

    record Request(String name, String prompt, OwnerChat destination, String runId) {
    }
}
