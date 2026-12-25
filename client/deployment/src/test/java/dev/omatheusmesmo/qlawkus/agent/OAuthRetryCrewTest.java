package dev.omatheusmesmo.qlawkus.agent;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;

class OAuthRetryCrewTest {

    @Test
    void anAuthorizationCompletedForACrewWorkerDoesNotReviveItsConversation() {
        AgentRunner agentRunner = mock(AgentRunner.class);
        OAuthRetryListener listener = new OAuthRetryListener(agentRunner, new AgentDeliveryContext(), null,
                new ConversationTurnGate());

        listener.resume(new OAuthCallbackCompletedEvent("token", "qlawkus-crew-0123456789abcdef-research",
                "telegram", "42"));

        verifyNoInteractions(agentRunner);
    }
}
