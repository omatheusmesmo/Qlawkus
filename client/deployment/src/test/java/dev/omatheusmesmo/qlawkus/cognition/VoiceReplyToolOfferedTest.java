package dev.omatheusmesmo.qlawkus.cognition;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/** The console and the messaging channels run through two agents, and both offer the voice reply only with speech on. */
@QuarkusTest
@ConnectWireMock
class VoiceReplyToolOfferedTest {

    private static final String SPEECH = "qlawkus.messaging.tts.enabled";

    WireMock wiremock;

    @Inject
    AgentService console;

    @Inject
    AgentRunner messaging;

    @AfterEach
    void speechAsConfigured() {
        System.clearProperty(SPEECH);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void aVoiceReplyIsOfferedOnlyWithSpeechOn(boolean on) {
        System.setProperty(SPEECH, String.valueOf(on));
        wiremock.register(post(urlEqualTo("/api/chat")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        {"model":"gemma4:e2b","created_at":"2026-04-25T00:00:00Z","message":{"role":"assistant",\
                        "content":"hello"},"done":true,"total_duration":0,"eval_count":1}""")));

        assertEquals(on, isOffered(message -> console.chatSync("voice-" + message, message)), "console");
        assertEquals(on, isOffered(message -> messaging.chat("telegram:" + message, message)), "messaging");
    }

    private boolean isOffered(Consumer<String> turn) {
        String message = "hi-" + UUID.randomUUID();
        turn.accept(message);
        List<LoggedRequest> turns = wiremock.find(postRequestedFor(urlEqualTo("/api/chat"))
                .withRequestBody(containing(message)).withRequestBody(containing("\"clearContext\"")));
        assertFalse(turns.isEmpty(), "the turn reached the model with its tools");
        return turns.getFirst().getBodyAsString().contains("\"respondWithVoice\"");
    }
}
