package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.message.ChatMessage;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.arc.Arc;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Pins that a conversation outlives the application. Stopping it destroys the {@link AgentService}, and upstream
 * clears every chat memory the service used at that moment, which deleted the stored conversation on each clean stop.
 */
@QuarkusTest
@ConnectWireMock
class ConversationKeptOnStopTest {

    WireMock wiremock;

    @Inject
    AgentService agent;

    @Inject
    WorkingMemoryStore store;

    @BeforeEach
    void theModelAnswers() {
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOllamaStubs(wiremock);
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
    }

    @Test
    void destroyingTheAgentLeavesItsConversationsStored() {
        String conversation = "kept-" + UUID.randomUUID();
        agent.chatSync(conversation, "remember this conversation");
        List<ChatMessage> stored = store.getMessages(conversation);
        assertEquals(3, stored.size());

        var bean = Arc.container().instance(AgentService.class).getBean();
        Arc.container().getActiveContext(ApplicationScoped.class).destroy(bean);

        assertEquals(stored, store.getMessages(conversation));
    }
}
