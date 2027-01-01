package dev.omatheusmesmo.qlawkus.autonomy;

/**
 * Whether the owner lets the agent start work by itself. Everything that starts a turn nobody is waiting for asks here
 * before it claims anything. This is the side that only reads: {@link AutonomyPause} is the one that changes it.
 */
@FunctionalInterface
public interface AutonomyGate {

    AutonomyGate OPEN = () -> false;

    /** Answers from memory, so it may be asked on any thread and as often as needed. */
    boolean paused();

    /** Whether nothing may start now, because of the pause or because the money for background work is spent. */
    default boolean closed() {
        return paused();
    }

    /**
     * The same question from a source that will not start because of it. {@link AutonomyPause} counts the refusal, and a
     * gate without a count, such as {@link #OPEN}, only answers.
     */
    default boolean holds(AutonomySource source) {
        return closed();
    }
}
