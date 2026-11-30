package dev.omatheusmesmo.qlawkus.specialists;

/** Runs one worker's turn. */
public interface CrewWorkerTurn {

    /** Answers {@code prompt} in the worker's own conversation, which starts empty and is not kept. */
    String run(String conversation, String prompt, CrewOrigin origin);

    /** Drops whatever a worker conversation left behind. */
    default void forget(String conversation) {
    }
}
