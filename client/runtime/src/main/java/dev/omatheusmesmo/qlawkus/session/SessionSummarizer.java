package dev.omatheusmesmo.qlawkus.session;

import dev.langchain4j.data.message.ChatMessage;
import java.util.List;

/**
 * Writes the summary a persistent session keeps while it is suspended.
 *
 * <p>An implementation returns a non-blank summary or throws: a session is never suspended without one.
 */
@FunctionalInterface
public interface SessionSummarizer {

    /**
     * @param previous the summary kept from an earlier suspension, or {@code null}; it is an input so the summary
     *        of a session suspended many times stays bounded
     * @param transcript the stored messages of the conversation
     * @return the new summary, never blank
     */
    String summarize(String previous, List<ChatMessage> transcript);
}
