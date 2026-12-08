package dev.omatheusmesmo.qlawkus.model;

import java.util.Optional;
import java.util.function.Supplier;

import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;

/**
 * What the model calls made on this thread are routed to and counted against, for one background turn.
 *
 * <p>
 * A turn that names a tier gets that tier for every model call it makes, instead of the default chain.
 * A turn with a {@link Budget} is refused its next model call once the budget is spent, and every answer it
 * receives reports the tokens it used. Both work on the thread that calls the model, because a blocking turn
 * makes its calls there, so the scope is thread-scoped and not carried into other threads.
 */
public final class ModelScope {

    /** What a background turn may still spend, and where its reported tokens go. */
    public interface Budget {

        /** Whether the next model call must be refused. */
        boolean exhausted();

        /** Records the tokens one answer reported. */
        void spent(int tokens);

        /** Records the latest non-blank assistant text observed from a model answer. */
        default void observedText(String text) {
        }
    }

    /** Thrown before a model call that its turn's budget no longer admits. */
    public static final class BudgetExhausted extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public BudgetExhausted() {
            super("The budget of this background turn is spent: no further model call is made.");
        }
    }

    private record Scope(String tier, Budget budget) {
    }

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private ModelScope() {
    }

    /**
     * Runs {@code work} with {@code tier} pinned (a {@link ServedTier} name, or {@code null} for the default
     * chain) and {@code budget} applied, restoring the previous scope afterwards.
     */
    public static <T> T callAs(String tier, Budget budget, Supplier<T> work) {
        Scope previous = CURRENT.get();
        CURRENT.set(new Scope(tier, budget));
        try {
            return work.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /** The tier this thread's model calls are pinned to, empty for the default chain. */
    public static Optional<String> pinnedTier() {
        Scope scope = CURRENT.get();
        return scope == null ? Optional.empty() : Optional.ofNullable(scope.tier());
    }

    /** Refuses the call about to be made when this thread's budget is spent. */
    public static void admit() {
        Scope scope = CURRENT.get();
        if (scope != null && scope.budget() != null && scope.budget().exhausted()) {
            throw new BudgetExhausted();
        }
    }

    /** Reports the tokens an answer used and any non-blank assistant text to this thread's budget, if it has one. */
    public static void reportTokens(ChatResponse response) {
        Scope scope = CURRENT.get();
        if (scope == null || scope.budget() == null || response == null) {
            return;
        }
        if (response.aiMessage() != null && response.aiMessage().text() != null
                && !response.aiMessage().text().isBlank()) {
            scope.budget().observedText(response.aiMessage().text());
        }
        if (response.tokenUsage() != null) {
            scope.budget().spent(tokensOf(response.tokenUsage()));
        }
    }

    private static int tokensOf(TokenUsage usage) {
        if (usage.totalTokenCount() != null) {
            return usage.totalTokenCount();
        }
        int input = usage.inputTokenCount() == null ? 0 : usage.inputTokenCount();
        int output = usage.outputTokenCount() == null ? 0 : usage.outputTokenCount();
        return input + output;
    }
}
