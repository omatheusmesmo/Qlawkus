package dev.omatheusmesmo.qlawkus.messaging.tts;

import java.util.Locale;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.resteasy.reactive.client.api.ClientMultipartForm;

/**
 * Speaks through a Riva speech NIM, the HTTP API every NVIDIA text-to-speech NIM exposes and the one
 * the hosted {@code nvidia/magpie-tts-multilingual} answers on. The NIM never answers MP3, so the
 * provider's {@code response-format} has to be {@code wav} or {@code opus}. A {@code wav} answer is a
 * RIFF file and is returned as it is. An {@code opus} answer is not an Ogg file: it is a sequence of
 * records, each a 4-byte little-endian length and one raw Opus packet. The client wraps those packets in
 * an Ogg Opus stream so the platforms receive a playable {@code .ogg}, and an answer that already is Ogg
 * passes through. Any other answer fails the call, which leaves the provider's {@code fallback} to speak.
 * The whole text goes out in one request, and the NIM refuses more than 2000 normalized characters,
 * which leaves the provider's {@code fallback} to speak a longer reply.
 */
@ApplicationScoped
public class RivaTtsClient implements TtsClient {

    private static final String LINEAR_PCM = "LINEAR_PCM";
    private static final String OGG_OPUS = "OGG_OPUS";

    /**
     * The NIM's default sample rate (22050 Hz) is not a valid Opus rate and fails with a 500, so an
     * Opus request always carries a rate of its own.
     */
    private static final int OPUS_SAMPLE_RATE_HZ = 48000;

    private final RivaSpeechApi api;

    @Inject
    public RivaTtsClient(@RestClient RivaSpeechApi api) {
        this.api = api;
    }

    @Override
    public String kind() {
        return "riva";
    }

    @Override
    public byte[] synthesize(TtsConfig.TtsProvider provider, String text) {
        String language = provider.language()
                .filter(value -> !value.isBlank())
                .orElseThrow(() -> new IllegalStateException(
                        "The riva TTS kind requires qlawkus.messaging.tts.providers.<lang>.language "
                                + "(a BCP-47 tag such as pt-BR)"));
        String encoding = encoding(provider.responseFormat());

        ClientMultipartForm form = ClientMultipartForm.create()
                .attribute("text", text, null)
                .attribute("language", language, null)
                .attribute("encoding", encoding, null);
        if (!provider.voice().isBlank()) {
            form.attribute("voice", provider.voice(), null);
        }
        if (OGG_OPUS.equals(encoding)) {
            form.attribute("sample_rate_hz", String.valueOf(OPUS_SAMPLE_RATE_HZ), null);
        }

        String authorization = provider.apiKey()
                .filter(key -> !key.isBlank())
                .map(key -> "Bearer " + key)
                .orElse(null);
        byte[] answer = api.speech(provider.baseUrl(), authorization, form);
        return OGG_OPUS.equals(encoding) ? oggOpus(answer) : answer;
    }

    private static byte[] oggOpus(byte[] answer) {
        if ("ogg".equals(VoiceAudio.extension(answer))) {
            return answer;
        }
        return OggOpusWriter.write(LengthPrefixedOpus.parse(answer));
    }

    private static String encoding(String responseFormat) {
        return switch (responseFormat.toLowerCase(Locale.ROOT)) {
            case "wav", "pcm", "linear_pcm" -> LINEAR_PCM;
            case "opus", "ogg", "ogg_opus" -> OGG_OPUS;
            default -> throw new IllegalArgumentException("The riva TTS kind answers with wav or opus, not '"
                    + responseFormat + "'");
        };
    }
}
