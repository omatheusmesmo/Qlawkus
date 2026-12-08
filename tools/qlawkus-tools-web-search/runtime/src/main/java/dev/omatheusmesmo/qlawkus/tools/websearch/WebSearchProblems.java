package dev.omatheusmesmo.qlawkus.tools.websearch;

import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;

import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import dev.omatheusmesmo.qlawkus.logging.Problems;

/**
 * The one place that decides why a search failed: the cause and the action for the WARN line, and the notice the
 * model reads instead of a result. Every failure is one of these kinds, and each kind names what the operator does.
 */
final class WebSearchProblems {

    enum Failure {
        NOT_CONFIGURED,
        PAUSED,
        RATE_LIMITED,
        REJECTED,
        UNREACHABLE,
        FAILED
    }

    private static final String PREFIX = "Web search is unavailable: ";

    private WebSearchProblems() {
    }

    static Failure classify(Throwable failure) {
        if (FailureChain.first(failure, WebSearchUnconfiguredException.class).isPresent()) {
            return Failure.NOT_CONFIGURED;
        }
        if (FailureChain.first(failure, CircuitBreakerOpenException.class).isPresent()) {
            return Failure.PAUSED;
        }
        Integer status = Problems.httpStatus(failure);
        if (status != null && status == 429) {
            return Failure.RATE_LIMITED;
        }
        if (status != null && (status == 401 || status == 403)) {
            return Failure.REJECTED;
        }
        if (Problems.unreachable(failure)) {
            return Failure.UNREACHABLE;
        }
        return Failure.FAILED;
    }

    /**
     * The WARN line for a failure. The cause is the deepest exception, which names the failure (a refused connection,
     * an HTTP status), since the outer wrapper only says that a call failed.
     */
    static String explain(Failure kind, Throwable failure) {
        String cause = Problems.describe(FailureChain.root(failure), Problems.httpStatus(failure), null);
        return "Web search failed: " + cause + ". " + action(kind);
    }

    static String pauseLine() {
        return "Web search paused for " + WebSearchProvider.PAUSE_SECONDS + " seconds after "
                + WebSearchProvider.FAILURES_BEFORE_PAUSE + " failures in a row: searches fail fast and the backend "
                + "is not called until the pause ends. Check the backend named by qlawkus.web-search.base-url.";
    }

    static String action(Failure kind) {
        return switch (kind) {
            case NOT_CONFIGURED -> "Set qlawkus.web-search.base-url to a trusted SearXNG instance with JSON output enabled.";
            case RATE_LIMITED ->
                "The search backend is rate limiting searches: search less often, or relax its limiter in settings.yml.";
            case REJECTED -> "The search backend rejected the request: check that JSON output is enabled in search.formats "
                    + "and that qlawkus.web-search.base-url names that instance.";
            case UNREACHABLE ->
                "Check that the SearXNG instance named by qlawkus.web-search.base-url is running and reachable from the agent.";
            case FAILED, PAUSED -> "Check the SearXNG instance, its logs and qlawkus.web-search.timeout.";
        };
    }

    /** The text the model receives as the tool result: a failure it can act on, never an empty or ok result. */
    static String notice(Failure kind) {
        return switch (kind) {
            case NOT_CONFIGURED -> PREFIX + "no search endpoint is configured (qlawkus.web-search.base-url). "
                    + "Do not retry; tell the owner that web search needs an endpoint.";
            case PAUSED -> PREFIX + "it is paused after repeated failures. Do not retry in this turn; "
                    + "answer without it and say so.";
            case RATE_LIMITED -> PREFIX + "the search backend is rate limiting requests. Do not retry in this turn; "
                    + "answer without it and say so.";
            case REJECTED -> PREFIX + "the search backend rejected the request, so its configuration needs checking. "
                    + "Do not retry; tell the owner.";
            case UNREACHABLE -> PREFIX + "the search backend cannot be reached. Do not retry in this turn; "
                    + "answer without it and say so.";
            case FAILED -> PREFIX + "the search backend failed. Do not retry in this turn; answer without it and say so.";
        };
    }
}
