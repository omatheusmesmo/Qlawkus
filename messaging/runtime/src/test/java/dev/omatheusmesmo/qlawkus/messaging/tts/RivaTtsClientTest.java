package dev.omatheusmesmo.qlawkus.messaging.tts;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.jboss.resteasy.reactive.client.api.ClientMultipartForm;
import org.junit.jupiter.api.Test;

class RivaTtsClientTest {

    private static final byte[] AUDIO = { 1, 2, 3 };

    private String baseUrl;
    private String authorization;
    private ClientMultipartForm form;

    private final RivaTtsClient client = new RivaTtsClient((url, key, sentForm) -> {
        baseUrl = url;
        authorization = key;
        form = sentForm;
        return AUDIO;
    });

    @Test
    void kindIsRiva() {
        assertEquals("riva", client.kind());
    }

    @Test
    void callsTheProviderBaseUrlWithABearerKey() {
        assertArrayEquals(AUDIO, client.synthesize(provider("pt-BR", "wav", "nvidia-key"), "ola"));

        assertEquals("https://nim.example", baseUrl);
        assertEquals("Bearer nvidia-key", authorization);
        assertNotNull(form);
    }

    @Test
    void sendsNoAuthorizationHeaderWithoutAKey() {
        client.synthesize(provider("pt-BR", "wav", null), "ola");
        assertNull(authorization);

        client.synthesize(provider("pt-BR", "wav", "  "), "ola");
        assertNull(authorization);
    }

    @Test
    void throwsWhenTheLanguageTagIsMissing() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> client.synthesize(provider(null, "wav", "k"), "ola"));

        assertTrue(failure.getMessage().contains("language"), failure.getMessage());
        assertThrows(IllegalStateException.class, () -> client.synthesize(provider("  ", "wav", "k"), "ola"));
    }

    @Test
    void rejectsAResponseFormatTheNimDoesNotReturn() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> client.synthesize(provider("pt-BR", "mp3", "k"), "ola"));

        assertTrue(failure.getMessage().contains("mp3"), failure.getMessage());
    }

    private TtsConfig.TtsProvider provider(String language, String responseFormat, String apiKey) {
        return new TtsConfig.TtsProvider() {
            @Override
            public String kind() {
                return "riva";
            }

            @Override
            public String baseUrl() {
                return "https://nim.example";
            }

            @Override
            public Optional<String> apiKey() {
                return Optional.ofNullable(apiKey);
            }

            @Override
            public String model() {
                return "nvidia/magpie-tts-multilingual";
            }

            @Override
            public String voice() {
                return "Magpie-Multilingual.PT-BR.Diego";
            }

            @Override
            public String responseFormat() {
                return responseFormat;
            }

            @Override
            public Optional<String> fallback() {
                return Optional.empty();
            }

            @Override
            public Optional<String> language() {
                return Optional.ofNullable(language);
            }
        };
    }
}
