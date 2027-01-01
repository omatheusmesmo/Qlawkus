package dev.omatheusmesmo.qlawkus.permission;

/**
 * The read side of the temporary grants, for the tool chain: whether a call of a tool in a conversation runs
 * under a grant that has not expired. Every call it lets through is recorded as a use.
 */
@FunctionalInterface
public interface TemporaryGrantCoverage {

    /** Whether a call of {@code toolName} in {@code conversation} runs under a grant, and records the use when it does. */
    boolean covers(String toolName, String conversation);
}
