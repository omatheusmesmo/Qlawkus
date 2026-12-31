package dev.omatheusmesmo.qlawkus.cognition.review;

/**
 * Decides whether two stored facts that are close, and are not the same one, contradict each other. Then one of them is
 * out of date and the agent would be given both.
 *
 * <p>
 * Asked on the batch workload, once for a pair, and may throw. {@link ContradictionJudges} takes a throw for a no.
 */
public interface ContradictionJudge {

    boolean contradicts(String fact, String other);
}
