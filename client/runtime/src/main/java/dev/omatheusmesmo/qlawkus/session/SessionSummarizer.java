package dev.omatheusmesmo.qlawkus.session;

import java.util.List;

import dev.langchain4j.data.message.ChatMessage;

/**
 * Writes the summary a persistent session keeps after a pause.
 *
 * <p>
 * An implementation returns a non-blank summary or throws, and then the session keeps the one it had.
 */
@FunctionalInterface
public interface SessionSummarizer {

    /**
     * @param previous the summary kept from an earlier pause, or {@code null}; it is an input so the summary
     *        of a session paused many times stays bounded
     * @param transcript the stored messages of the conversation
     * @return the new summary, never blank
     */
    String summarize(String previous, List<ChatMessage> transcript);
}
