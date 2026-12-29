package dev.omatheusmesmo.qlawkus.messaging.tts;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.messaging.MessagingLog;
import dev.omatheusmesmo.qlawkus.redaction.Redaction;
import io.quarkus.arc.All;
import io.quarkus.logging.Log;

@ApplicationScoped
public class TtsRouter {

    private final TtsConfig config;
    private final List<TtsClient> clients;
    private final Redaction redaction;

    @Inject
    public TtsRouter(TtsConfig config, @All List<TtsClient> clients, Redaction redaction) {
        this.config = config;
        this.clients = clients;
        this.redaction = redaction;
    }

    public boolean enabled() {
        return config.enabled() && !config.providers().isEmpty();
    }

    /**
     * Language codes this router can resolve to a provider, in order. A provider key that is not a plain
     * language code (such as a fallback named {@code en_local}) is not offered, because a request for it
     * would never reach that provider.
     */
    public Set<String> languages() {
        return config.providers().keySet().stream()
                .filter(key -> key.equals(key.toLowerCase(Locale.ROOT)) && normalize(key).equals(key)
                        && key.matches("[a-z]{2,3}"))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    public String defaultLanguage() {
        return normalize(config.defaultLanguage());
    }

    /**
     * Synthesizes speech for the response text in the requested language,
     * falling back to the configured default language when no provider matches. The reply already carries the real
     * values, so they are hidden again here when {@code qlawkus.redaction} is on.
     */
    public byte[] synthesize(String reply, String language) {
        String text = redaction.hide(reply);
        TtsConfig.TtsProvider provider = resolveProvider(language);
        long startNanos = System.nanoTime();
        try {
            byte[] audio = clientFor(provider.kind()).synthesize(provider, text);
            logSynthesized(provider.kind(), language, text, startNanos);
            return audio;
        } catch (RuntimeException primaryFailure) {
            TtsConfig.TtsProvider fallback = provider.fallback()
                    .filter(key -> !key.isBlank())
                    .map(key -> config.providers().get(key))
                    .orElse(null);
            if (fallback == null) {
                logFailed(provider.kind(), language, text, startNanos, primaryFailure);
                throw primaryFailure;
            }
            Log.warnf("TTS provider for language='%s' failed (%s); using fallback '%s'",
                    language, MessagingLog.exceptionName(primaryFailure), provider.fallback().orElse(""));
            return synthesizeWithFallback(fallback, language, text);
        }
    }

    private byte[] synthesizeWithFallback(TtsConfig.TtsProvider fallback, String language, String text) {
        long startNanos = System.nanoTime();
        try {
            byte[] audio = clientFor(fallback.kind()).synthesize(fallback, text);
            logSynthesized(fallback.kind(), language, text, startNanos);
            return audio;
        } catch (RuntimeException fallbackFailure) {
            logFailed(fallback.kind(), language, text, startNanos, fallbackFailure);
            throw fallbackFailure;
        }
    }

    private static void logSynthesized(String provider, String language, String text, long startNanos) {
        MessagingLog.info(null, null, "Speech synthesized provider=%s language=%s chars=%d elapsedMs=%d outcome=ok",
                provider, language, text.length(), elapsedMs(startNanos));
    }

    private static void logFailed(String provider, String language, String text, long startNanos,
            RuntimeException failure) {
        MessagingLog.warn(null, null,
                "Speech synthesis failed provider=%s language=%s chars=%d elapsedMs=%d outcome=error exception=%s",
                provider, language, text.length(), elapsedMs(startNanos), MessagingLog.exceptionName(failure));
    }

    private static long elapsedMs(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
    }

    private TtsClient clientFor(String kind) {
        return clients.stream()
                .filter(client -> client.kind().equalsIgnoreCase(kind))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No TTS client registered for provider kind '" + kind + "'"));
    }

    private TtsConfig.TtsProvider resolveProvider(String language) {
        return providerFor(language)
                .or(() -> providerFor(config.defaultLanguage()))
                .orElseThrow(() -> new IllegalStateException(
                        "No TTS provider configured for language '" + language
                                + "' or default '" + config.defaultLanguage() + "'"));
    }

    private Optional<TtsConfig.TtsProvider> providerFor(String language) {
        if (language == null || language.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(config.providers().get(normalize(language)));
    }

    private String normalize(String language) {
        String trimmed = language.trim().toLowerCase(Locale.ROOT);
        int sep = Math.max(trimmed.indexOf('-'), trimmed.indexOf('_'));
        return sep > 0 ? trimmed.substring(0, sep) : trimmed;
    }
}
