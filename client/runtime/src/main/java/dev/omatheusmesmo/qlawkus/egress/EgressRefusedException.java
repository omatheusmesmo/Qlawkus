package dev.omatheusmesmo.qlawkus.egress;

import java.util.Optional;

import dev.langchain4j.exception.NonRetriableException;

/**
 * A request was not sent because its host is not on the list of the owner. The host stays off the list until the owner
 * changes it, so nothing retries it. The message holds the host and never the rest of the address.
 */
public class EgressRefusedException extends NonRetriableException {

    EgressRefusedException(Optional<EgressTarget> target) {
        super("Not sent: " + target.map(EgressRefusedException::name).orElse("the address")
                + " is not one of the hosts this agent can reach. Only the owner can add it, in " + EgressPolicy.ALLOW
                + ".");
    }

    /** The refusal among the causes of {@code failure}, when there is one. */
    public static Optional<EgressRefusedException> in(Throwable failure) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof EgressRefusedException refusal) {
                return Optional.of(refusal);
            }
            cause = cause.getCause() == cause ? null : cause.getCause();
        }
        return Optional.empty();
    }

    private static String name(EgressTarget target) {
        return target.port() == 80 || target.port() == 443 ? target.host() : target.host() + ":" + target.port();
    }
}
