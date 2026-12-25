package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.omatheusmesmo.qlawkus.agent.ledger.TurnContextChatMemory;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuardChatMemory;
import io.quarkiverse.langchain4j.memory.HistoryViewChatMemory;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(OwnerCompactionDisabledTest.DisabledProfile.class)
class OwnerCompactionDisabledTest {

    public static class DisabledProfile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.agent.memory.compaction", "off");
        }
    }

    @Inject
    ChatMemoryProvider chatMemoryProvider;

    @Inject
    WorkingMemoryStore workingMemoryStore;

    @Test
    void compactionOffRestoresFortyMessageWindowForOwnerAndKeepsCrewCompacted() {
        String ownerId = "discord-off-" + UUID.randomUUID();
        ChatMemory ownerMemory = chatMemoryProvider.get(ownerId);
        ChatMemory guarded = ((TurnContextChatMemory) ownerMemory).delegate();
        ChatMemory routed = ((RereadGuardChatMemory) guarded).delegate();
        assertFalse(routed instanceof HistoryViewChatMemory,
                "Owner memory must use MessageWindowChatMemory when qlawkus.agent.memory.compaction=off");

        for (int i = 1; i <= 25; i++) {
            ownerMemory.add(UserMessage.from("user-" + i));
            ownerMemory.add(AiMessage.from("ai-" + i));
        }

        assertEquals(40, ownerMemory.messages().size());
        assertEquals(40, workingMemoryStore.getMessages(ownerId).size());

        String crewId = ConversationId.CREW_PREFIX + UUID.randomUUID();
        assertTrue(chatMemoryProvider.get(crewId) instanceof HistoryViewChatMemory,
                "Crew memory must still use the crew compaction profile even when owner compaction is off");
    }
}
