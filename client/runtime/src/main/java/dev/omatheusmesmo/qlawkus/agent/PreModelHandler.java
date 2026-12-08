package dev.omatheusmesmo.qlawkus.agent;

/**
 * Answers an owner message before the model sees it. A handler claims a message that carries something
 * the model, the chat history and the logs must never receive (an authorization code in a pasted
 * address, for instance) and replies itself, so the text has no path to a provider.
 *
 * <p>
 * An extension contributes one as a CDI bean; every chat entry point asks {@link PreModelHandlers}
 * first. {@link #claims} must be cheap, side-effect free and never log the text; {@link #handle} runs
 * on a worker thread and may block.
 */
public interface PreModelHandler {

    /** Whether this handler owns the message. Must not log or store the text. */
    boolean claims(String text);

    /** Handles a claimed message and returns the reply to show the owner. Must not echo secrets. */
    String handle(String text);
}
