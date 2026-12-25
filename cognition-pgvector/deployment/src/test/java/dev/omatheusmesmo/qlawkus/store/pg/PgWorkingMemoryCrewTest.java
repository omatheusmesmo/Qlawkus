package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgWorkingMemoryCrewTest {

    @Inject
    WorkingMemoryStore store;

    @BeforeEach
    @AfterEach
    void empty() {
        store.purgeAll();
    }

    @Test
    void crewWorkerMessagesNeverReachTheDaysJournalSlice() {
        store.updateMessages(ConversationId.crew("0123456789abcdef", "research"), List.of(UserMessage.from("brief")));
        store.updateMessages(ConversationId.SHARED, List.of(UserMessage.from("owner")));

        List<ChatMessage> hits = store.findByDateRange(LocalDate.now(ZoneOffset.UTC));

        assertEquals(1, hits.size());
        assertEquals("owner", ((UserMessage) hits.get(0)).singleText());
    }
}
