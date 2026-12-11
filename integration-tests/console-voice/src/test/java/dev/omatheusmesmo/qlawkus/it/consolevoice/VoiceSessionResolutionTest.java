package dev.omatheusmesmo.qlawkus.it.consolevoice;

import static dev.omatheusmesmo.qlawkus.it.consolevoice.VoiceTestSupport.PASSWORD;
import static dev.omatheusmesmo.qlawkus.it.consolevoice.VoiceTestSupport.USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.client.WireMock;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.websockets.next.BasicWebSocketConnector;
import jakarta.inject.Inject;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
@ConnectWireMock
class VoiceSessionResolutionTest {

    @TestHTTPResource("/")
    URI base;

    @Inject
    BasicWebSocketConnector connector;

    @Inject
    SessionStore sessionStore;

    @Inject
    WorkingMemoryStore memory;

    @Inject
    AgentConfig agentConfig;

    WireMock wiremock;

    @BeforeEach
    void reset() {
        wiremock.resetMappings();
        VoiceTestSupport.stubEmbeddings(wiremock);
        VoiceTestSupport.stubAgentReply(wiremock, "Voice noted.");
        ScriptedTranscriber.say("hello voice session");
    }

    @Test
    void voiceUsesTheChosenSessionId() throws InterruptedException {
        String id = "task-" + UUID.randomUUID();
        Instant now = Instant.now();
        sessionStore.save(new Session(id, SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null,
                "Voice task", null, null, now, now, now, null, null, List.of()));

        try (VoiceClient client = open(id)) {
            client.awaitType("ready");
            client.speakUtterance(3200);
            client.awaitType("turn-done");
        }

        assertTrue(memory.getMessages(id).stream().anyMatch(message -> message.toString().contains("hello")),
                "transcript stored under the task session");
        String main = agentConfig.sharedContext().enabled() ? ConversationId.SHARED : ConversationId.REST;
        if (!main.equals(id)) {
            assertTrue(memory.getMessages(main).isEmpty()
                    || memory.getMessages(main).stream().noneMatch(m -> m.toString().contains("hello voice session")),
                    "main session should not hold this utterance");
        }
    }

    @Test
    void unknownSessionIdIsRefused() throws InterruptedException {
        try (VoiceClient client = open("task-missing")) {
            VoiceClient.assertCode(client.awaitType("error"), "unknown-session");
        }
    }

    private VoiceClient open(String sessionId) {
        return VoiceClient.open(connector, base, VoiceTestSupport.origin(base),
                VoiceClient.session(base, USER, PASSWORD), sessionId);
    }
}
