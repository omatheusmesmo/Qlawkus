package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class ConversationIdCrewTest {

    @Test
    void theCrewAndTheWorkerAreReadBackFromTheirConversation() {
        String conversation = ConversationId.crew("0123456789abcdef", "deep-dive");

        assertEquals("0123456789abcdef", ConversationId.crewId(conversation));
        assertEquals("deep-dive", ConversationId.crewWorker(conversation));
    }

    @Test
    void anythingThatIsNotACrewConversationHasNeither() {
        assertNull(ConversationId.crewId("telegram:42"));
        assertNull(ConversationId.crewWorker("telegram:42"));
        assertNull(ConversationId.crewId(null));
        assertNull(ConversationId.crewWorker("qlawkus-crew-short"));
    }
}
