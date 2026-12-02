package dev.omatheusmesmo.qlawkus.model;

import dev.langchain4j.exception.NonRetriableException;

/**
 * A model call that does not fit the context window of the tier it would go to, even after the long tool
 * results were cut. It is never retried and never switches tier: a smaller window will not hold it either.
 * The message carries only the tier and the two numbers, so it is safe to keep on a crew board.
 */
public class ContextOverflowException extends NonRetriableException {

    private final String tier;
    private final int needed;
    private final int window;

    public ContextOverflowException(String tier, int needed, int window) {
        super("The request needs about " + needed + " tokens but the " + tier + " model holds " + window
                + " (qlawkus.model.context-window." + tier + "). Leave the model tier out, offer fewer tools, "
                + "or split the work into smaller parts.");
        this.tier = tier;
        this.needed = needed;
        this.window = window;
    }

    public String tier() {
        return tier;
    }

    public int needed() {
        return needed;
    }

    public int window() {
        return window;
    }
}
