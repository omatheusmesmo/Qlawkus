package dev.omatheusmesmo.qlawkus.model;

import dev.omatheusmesmo.qlawkus.logging.Problems;

/**
 * The cause and the action for a failed model call, written on the WARN lines of the fallback path and of the
 * agent orchestrator. The cause is {@link Problems#describe(Throwable)}; a provider that rejects the key (HTTP
 * 401 or 403) adds the one action that fixes it.
 */
public final class ModelProblems {

    static final String KEY_ACTION = "Check LLM_API_KEY.";
    static final String NO_FALLBACK_ACTION = "Configure a secondary model to keep answering.";

    private ModelProblems() {
    }

    /** The cause of the failure ending with a period, followed by the key action when the provider rejected the key. */
    public static String explain(Throwable failure) {
        String cause = Problems.describe(failure) + ".";
        Integer status = Problems.httpStatus(failure);
        boolean rejectedKey = status != null && (status == 401 || status == 403);
        return rejectedKey ? cause + " " + KEY_ACTION : cause;
    }
}
