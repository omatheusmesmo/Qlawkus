package dev.omatheusmesmo.qlawkus.messaging.tts;

import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.cognition.SpokenLanguages;

/**
 * Publishes the languages the configured text-to-speech providers cover, so the system prompt can
 * name them. Only provider keys the router can resolve are listed: a fallback key such as
 * {@code en_local} is never a language the agent may ask for.
 */
@ApplicationScoped
public class TtsRouterSpokenLanguages implements SpokenLanguages {

    private final TtsRouter router;

    @Inject
    public TtsRouterSpokenLanguages(TtsRouter router) {
        this.router = router;
    }

    @Override
    public Set<String> codes() {
        return router.languages();
    }

    @Override
    public String defaultCode() {
        return router.defaultLanguage();
    }
}
