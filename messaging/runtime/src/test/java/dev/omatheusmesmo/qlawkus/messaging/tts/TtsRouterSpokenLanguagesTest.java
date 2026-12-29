package dev.omatheusmesmo.qlawkus.messaging.tts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.redaction.Redaction;

class TtsRouterSpokenLanguagesTest {

    @Test
    void exposesOnlyProviderKeysThatAreLanguagesAndNormalizesTheDefault() {
        TtsRouter router = new TtsRouter(new TtsConfig() {
            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public String defaultLanguage() {
                return "en-US";
            }

            @Override
            public Map<String, TtsProvider> providers() {
                return Map.of("en", provider(), "pt", provider(), "en_local", provider(), "pt_local", provider());
            }
        }, List.of(), Redaction.disabled());

        TtsRouterSpokenLanguages spoken = new TtsRouterSpokenLanguages(router);

        assertEquals(Set.of("en", "pt"), spoken.codes());
        assertEquals("en", spoken.defaultCode());
    }

    private TtsConfig.TtsProvider provider() {
        return new TtsConfig.TtsProvider() {
            @Override
            public String kind() {
                return "openai";
            }

            @Override
            public String baseUrl() {
                return "http://localhost:8000";
            }

            @Override
            public Optional<String> apiKey() {
                return Optional.empty();
            }

            @Override
            public String model() {
                return "tts-1";
            }

            @Override
            public String voice() {
                return "default";
            }

            @Override
            public String responseFormat() {
                return "mp3";
            }

            @Override
            public Optional<String> fallback() {
                return Optional.empty();
            }

            public Optional<String> language() {
                return Optional.empty();
            }
        };
    }
}
