package dev.omatheusmesmo.qlawkus.agent;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;

class OAuthRetryCrewTest {

    @Test
    void anAuthorizationCompletedForACrewWorkerDoesNotReviveItsConversation() {
        OAuthRetryListener listener = new OAuthRetryListener();
        listener.agentRunner = mock(AgentRunner.class);
        listener.deliveryContext = new AgentDeliveryContext();

        listener.resume(new OAuthCallbackCompletedEvent("token", "qlawkus-crew-0123456789abcdef-research",
                "telegram", "42"));

        verifyNoInteractions(listener.agentRunner);
    }
}
