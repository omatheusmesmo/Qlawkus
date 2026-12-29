package dev.omatheusmesmo.qlawkus.ops.security;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * A setting that can make the agent easier to abuse.
 *
 * @param id the name of the check, which the documentation and an acknowledgement refer to
 * @param risk what can go wrong, in one sentence for the owner
 * @param action the one thing to change
 * @param settings the configuration keys it looks at, as the configuration reference writes them
 * @param finding the risky state as {@code key=value} pairs, or empty when there is none. Read on every request, because
 *        the owner can change some of them while the agent runs. It never holds a secret.
 */
public record SecurityCheck(String id, Level level, String risk, String action, List<String> settings,
        Supplier<Optional<String>> finding) {

    public enum Level {
        HIGH,
        MEDIUM
    }

    /** The state when it is risky, for a check that is a single condition. */
    public static Optional<String> when(boolean risky, String state) {
        return risky ? Optional.of(state) : Optional.empty();
    }
}
