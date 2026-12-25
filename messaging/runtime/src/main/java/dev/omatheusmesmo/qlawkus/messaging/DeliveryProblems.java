package dev.omatheusmesmo.qlawkus.messaging;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.logging.Problems;

/**
 * The cause and the action for a failed call to a messaging platform, written on a WARN or ERROR line. The cause
 * is {@link Problems#describe(Throwable, Integer, String)}, with the platform's status and code when the adapter
 * read them. The action is chosen here once for every adapter, so an adapter only supplies its platform's status
 * and code and never its own wording.
 */
public final class DeliveryProblems {

    private static final String NO_ADAPTER = "messaging";

    private DeliveryProblems() {
    }

    /** As {@link #explain(String, Throwable, Optional)} for a failure the adapter did not read a status from. */
    public static String explain(String adapter, Throwable failure) {
        return explain(adapter, failure, Optional.empty());
    }

    /** The cause ending with a period, followed by the action when one is known for the failure. */
    public static String explain(String adapter, Throwable failure, Optional<DeliveryFailure> detail) {
        String cause = Problems.describe(failure, detail.map(DeliveryFailure::httpStatus).orElse(null),
                detail.map(DeliveryFailure::providerCode).orElse(null)) + ".";
        String action = action(adapter, failure, detail);
        return action.isEmpty() ? cause : cause + " " + action;
    }

    /**
     * The step the operator takes for a rejected token (HTTP 401 or 403) or an unreachable platform. Empty for
     * any other failure. A rate limit (HTTP 429) gets no action: the adapter's own retries are spent before this
     * line is written, so saying the platform will retry would be false.
     */
    public static String action(String adapter, Throwable failure, Optional<DeliveryFailure> detail) {
        Integer status = detail.map(DeliveryFailure::httpStatus).orElse(Problems.httpStatus(failure));
        String platform = displayName(adapter);
        if (status != null && (status == 401 || status == 403)) {
            return "Check the " + platform + " bot token.";
        }
        if (Problems.unreachable(failure)) {
            return "Check network access to " + platform + ".";
        }
        return "";
    }

    private static String displayName(String adapter) {
        if (adapter == null || adapter.isBlank()) {
            return NO_ADAPTER;
        }
        return Character.toUpperCase(adapter.charAt(0)) + adapter.substring(1);
    }
}
