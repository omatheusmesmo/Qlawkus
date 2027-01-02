package dev.omatheusmesmo.qlawkus.model;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.egress.EgressRefusedException;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.redaction.RedactionFailedException;
import dev.omatheusmesmo.qlawkus.usage.SpendLimitReachedException;
import io.quarkiverse.langchain4j.compaction.CompactionException;
import io.quarkus.logging.Log;

/**
 * The cause and the action for a failed model call, written on the WARN lines of the fallback path and of the
 * agent orchestrator. The cause is {@link Problems#describe(Throwable)}; a provider that rejects the key (HTTP
 * 401 or 403) or does not serve the model (404 or 410) adds the one action that fixes it, and so does a call that did not fit
 * the context window.
 */
public final class ModelProblems {

    static final String KEY_ACTION = "Check LLM_API_KEY.";
    static final String MODEL_ACTION = "The provider does not serve this model: check LLM_CHAT_MODEL "
            + "(LLM_SECONDARY_CHAT_MODEL for the secondary one), or choose another model.";
    static final String TIMEOUT_CAUSE = "The model did not answer within its timeout.";
    static final String TIMEOUT_ACTION = "Raise LLM_TIMEOUT for the primary model or LLM_SECONDARY_TIMEOUT for the "
            + "secondary one, or choose a faster model.";
    static final String NO_FALLBACK_ACTION = "Configure a secondary model to keep answering.";
    static final String CONTEXT_ACTION = "The request did not fit the model's context window: send less text or "
            + "fewer tools, or raise the window (qlawkus.model.context-window).";
    static final String COMPACTION_OVERFLOW_REPLY = "Your conversation or message is larger than the model's context window even after compacting "
            + "earlier turns. Send a shorter message, use /reset to start a fresh conversation, or increase "
            + "qlawkus.model.context-window.primary.";

    private static final List<String> CONTEXT_PHRASES = List.of("context length", "context_length",
            "context window", "maximum context", "prompt is too long", "too many tokens", "exceeds the context",
            "input is too long", "reduce the length");

    private static final Pattern TOOL_CEILING = Pattern.compile(
            "exceeded (\\d+) (?:sequential tool executions|tool calling round trips)");

    private ModelProblems() {
    }

    /** The cause of the failure ending with a period, followed by the action that fixes it when there is one. */
    public static String explain(Throwable failure) {
        if (ModelTimeoutException.isTimeout(failure)) {
            return TIMEOUT_CAUSE + " " + TIMEOUT_ACTION;
        }
        Optional<String> unsent = unsent(failure);
        if (unsent.isPresent()) {
            return unsent.get();
        }
        String cause = Problems.describe(failure) + ".";
        Integer status = Problems.httpStatus(failure);
        boolean rejectedKey = status != null && (status == 401 || status == 403);
        if (rejectedKey) {
            return cause + " " + KEY_ACTION;
        }
        if (MissingModelException.isMissingModel(status)) {
            return cause + " " + MODEL_ACTION;
        }
        return isContextOverflow(failure) ? cause + " " + CONTEXT_ACTION : cause;
    }

    /**
     * Whether the call failed because it did not fit the model's context window: refused here before it was
     * sent, or answered by the provider with a bad request whose text says so. The provider's text is only
     * matched, never repeated.
     */
    public static boolean isContextOverflow(Throwable failure) {
        Integer status = Problems.httpStatus(failure);
        boolean badRequest = status != null && (status == 400 || status == 413);
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ContextOverflowException || cause instanceof CompactionException) {
                return true;
            }
            if (badRequest && saysContextTooLong(cause.getMessage())) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    /**
     * Whether the turn stopped because it chained more tool calls than the ceiling allows. Neither library that
     * enforces the ceiling raises a type of its own (a plain {@code RuntimeException}), so this reads the message,
     * the two wordings of it: "sequential tool executions" from quarkus-langchain4j and "tool calling round trips"
     * from langchain4j. {@code ToolCeilingRecognitionTest} drives the real ceiling, so a reworded message fails it.
     */
    public static boolean isToolCeiling(Throwable failure) {
        return toolCeilingLimit(failure).isPresent();
    }

    /** The limit named by a tool ceiling failure, or empty when {@code failure} is not one. */
    public static Optional<Integer> toolCeilingLimit(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null) {
                Matcher found = TOOL_CEILING.matcher(cause.getMessage());
                if (found.find()) {
                    return Optional.of(Integer.parseInt(found.group(1)));
                }
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return Optional.empty();
    }

    /**
     * A short line for a failure that is kept where the owner reads it, such as a crew board: the message of a
     * {@link ContextOverflowException} when there is one, since it holds only the tier and numbers, otherwise
     * {@link Problems#describe(Throwable)} with the type of the root cause. No other message is repeated.
     */
    public static String summarize(Throwable failure) {
        Throwable root = failure;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ContextOverflowException overflow) {
                return overflow.getMessage();
            }
            if (cause instanceof CompactionException compaction) {
                return compaction.getMessage();
            }
            root = cause;
            if (cause.getCause() == cause) {
                break;
            }
        }
        String line = Problems.describe(failure);
        return root == failure ? line : line + ", caused by " + root.getClass().getSimpleName();
    }

    /** Returns the first {@link CompactionException} in {@code failure}'s cause chain, if present. */
    public static Optional<CompactionException> compactionException(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof CompactionException compaction) {
                return Optional.of(compaction);
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return Optional.empty();
    }

    /**
     * Logs the safe {@code memoryId} and token-size summary of an owner {@link CompactionException}
     * (never message text) and returns a clear, actionable reply for the owner.
     */
    static String handleOwnerCompactionOverflow(String memoryId, CompactionException compaction) {
        Log.warnf("Compaction overflow for conversation=%s: %s", memoryId, compaction.getMessage());
        return COMPACTION_OVERFLOW_REPLY;
    }

    /**
     * What to answer the owner instead of failing the turn, when the failure is one only the owner can act on: a
     * conversation that does not fit, values that could not be hidden from the provider, a provider that is not on
     * the list of hosts, or a spending limit that is reached.
     */
    public static Optional<String> ownerReply(String memoryId, Throwable failure) {
        Optional<CompactionException> compaction = compactionException(failure);
        if (compaction.isPresent()) {
            return Optional.of(handleOwnerCompactionOverflow(memoryId, compaction.get()));
        }
        Optional<String> unsent = unsent(failure);
        unsent.ifPresent(reason -> Log.warnf("Request not sent for conversation=%s: %s", memoryId, reason));
        return unsent;
    }

    /** Why the agent itself did not send the request, or why an empty answer was not delivered. */
    private static Optional<String> unsent(Throwable failure) {
        return RedactionFailedException.in(failure).map(Throwable::getMessage)
                .or(() -> EgressRefusedException.in(failure).map(Throwable::getMessage))
                .or(() -> SpendLimitReachedException.in(failure).map(Throwable::getMessage))
                .or(() -> IncompleteResponseException.in(failure).map(Throwable::getMessage));
    }

    private static boolean saysContextTooLong(String message) {
        if (message == null) {
            return false;
        }
        String text = message.toLowerCase(Locale.ROOT);
        return CONTEXT_PHRASES.stream().anyMatch(text::contains);
    }
}
