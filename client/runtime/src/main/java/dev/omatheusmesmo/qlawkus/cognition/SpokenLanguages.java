package dev.omatheusmesmo.qlawkus.cognition;

import java.util.Set;

/**
 * The language codes a distribution can speak, published by the extension that owns the speech
 * providers. The voice section of the system prompt lists them, so the agent asks for a language a
 * voice exists for instead of one the router would answer with the default voice. A distribution
 * without speech providers publishes nothing and the prompt keeps its examples.
 */
public interface SpokenLanguages {

    /** ISO 639-1 codes a voice provider is configured for. */
    Set<String> codes();

    /** The code the router speaks when the requested language has no provider. */
    String defaultCode();
}
