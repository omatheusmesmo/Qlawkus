package dev.omatheusmesmo.qlawkus.messaging;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;
import dev.omatheusmesmo.qlawkus.messaging.transcription.VoiceTranscriptionConfig;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsConfig;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsConfig.TtsProvider;

/** The speech and transcription services the owner configured. */
@ApplicationScoped
class VoiceEndpoints implements EgressEndpoints {

    private final List<URI> endpoints;

    @Inject
    VoiceEndpoints(VoiceTranscriptionConfig transcription, TtsConfig speech) {
        this.endpoints = EgressEndpoints.addresses(Stream.concat(
                transcription.apiKey().map(key -> transcription.baseUrl()).stream(),
                speech.enabled() ? speech.providers().values().stream().map(TtsProvider::baseUrl) : Stream.empty()));
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }
}
