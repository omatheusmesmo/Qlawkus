package dev.omatheusmesmo.qlawkus.console.voice;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.messaging.tts.TtsRouter;
import dev.omatheusmesmo.qlawkus.messaging.tts.VoiceAudio;
import io.quarkus.arc.DefaultBean;

/**
 * Default speech adapter: the messaging text-to-speech router. Providers are the same
 * {@code qlawkus.messaging.tts.providers.*} entries the messaging channels use, so a self-hosted server
 * works here without a paid voice API, and the languages offered to the page are exactly the ones the
 * router has a provider for. The media type sent to the page follows the bytes the provider returned, which
 * are mp3 unless a provider is configured for another format.
 */
@DefaultBean
@ApplicationScoped
public class TtsRouterSpeech implements VoiceSpeech {

    private final TtsRouter router;

    @Inject
    public TtsRouterSpeech(TtsRouter router) {
        this.router = router;
    }

    @Override
    public Speech synthesize(String text, String language) {
        byte[] audio = router.synthesize(text, language);
        return new Speech(VoiceAudio.mediaType(audio), audio);
    }

    @Override
    public List<String> languages() {
        return List.copyOf(router.languages());
    }

    @Override
    public String defaultLanguage() {
        return router.defaultLanguage();
    }

    @Override
    public String engine() {
        return "tts-router";
    }

    @Override
    public boolean buffered() {
        return true;
    }
}
