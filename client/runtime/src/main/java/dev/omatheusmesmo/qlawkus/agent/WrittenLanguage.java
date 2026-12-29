package dev.omatheusmesmo.qlawkus.agent;

import java.util.Optional;

/** Tells the language of a written message without a call to the model. */
@FunctionalInterface
public interface WrittenLanguage {

    /**
     * The ISO 639-1 code of the language the owner wrote in, or empty when the message does not settle it.
     *
     * @param previous the language of the conversation so far, or {@code null}
     */
    Optional<String> of(String message, String previous);

    /**
     * The best guess for a message that {@link #of} does not settle, or empty. It is wrong too often to choose the
     * language of a reply, and good enough for the words of an approval card, which are otherwise in English.
     */
    default Optional<String> likely(String message) {
        return Optional.empty();
    }
}
