package dev.omatheusmesmo.qlawkus.specialists;

/** Runs the one model call that answers the owner from the results of a finished crew. */
@FunctionalInterface
public interface CrewSynthesisTurn {

    /**
     * Answers {@code prompt}, a message the system made out of text nobody vetted, and returns the reply, or
     * {@code null} when the model gave no usable text. The call is offered no tool of any kind.
     */
    String run(String prompt);
}
