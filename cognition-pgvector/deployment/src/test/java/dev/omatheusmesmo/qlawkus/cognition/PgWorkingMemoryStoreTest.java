package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.pg.ChatMessageEntity;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgWorkingMemoryStoreTest {

    @Inject
    WorkingMemoryStore store;

    @Test
    @Transactional
    void getMessages_returnsEmptyForNewSession() {
        var messages = store.getMessages("nonexistent-session");

        assertTrue(messages.isEmpty());
    }

    @Test
    @Transactional
    void updateMessages_persistsAndRetrievesMessages() {
        String sessionId = "test-session-1";
        store.updateMessages(sessionId, List.of(
                new UserMessage("hello"),
                AiMessage.from("hi there")));

        List<ChatMessage> retrieved = store.getMessages(sessionId);

        assertEquals(2, retrieved.size());
        assertEquals(UserMessage.class, retrieved.get(0).getClass());
        assertEquals(AiMessage.class, retrieved.get(1).getClass());
    }

    @Test
    @Transactional
    void whatActiveMemoryRecalledForATurnIsNotStored() {
        String sessionId = "recalled-session";
        String recalled = RecalledMemory.template()
                .replace("{{userMessage}}", "book a table")
                .replace("{{contents}}", "The owner lives in Lisbon.\nsource: owner");
        store.updateMessages(sessionId, List.of(UserMessage.from(recalled), AiMessage.from("Booked.")));
        store.appendMessages(sessionId, List.of(UserMessage.from(recalled)), false);

        List<ChatMessage> retrieved = store.getMessages(sessionId);

        assertEquals("book a table", ((UserMessage) retrieved.get(0)).singleText());
        assertEquals("book a table", ((UserMessage) retrieved.get(2)).singleText());
    }

    @Test
    @Transactional
    void anArchivedConversationLeavesTheWindowButStaysInTheDayForTheJournal() {
        String live = "archive-live";
        store.updateMessages(live, List.of(new UserMessage("plan the trip"), AiMessage.from("Sure.")));

        store.archiveMessages(live);

        assertTrue(store.getMessages(live).isEmpty());
        assertNull(store.lastActivity(live));
        assertTrue(store.findByDateRange(LocalDate.now(ZoneOffset.UTC)).stream()
                .anyMatch(m -> m instanceof UserMessage user && "plan the trip".equals(user.singleText())));
    }

    @Test
    @Transactional
    void archivingPurgesArchivesOlderThanTheRetention() {
        String live = "archive-purge";
        String stale = ConversationId.archived(live, Instant.now().minus(Duration.ofDays(8)));
        String recent = ConversationId.archived(live, Instant.now().minus(Duration.ofDays(6)));
        store.updateMessages(stale, List.of(new UserMessage("last week")));
        store.updateMessages(recent, List.of(new UserMessage("this week")));
        store.updateMessages(live, List.of(new UserMessage("today")));

        store.archiveMessages(live);

        assertTrue(store.getMessages(stale).isEmpty());
        assertEquals(1, store.getMessages(recent).size());
    }

    @Test
    @Transactional
    void updateMessages_replacesExistingMessages() {
        String sessionId = "test-session-2";
        store.updateMessages(sessionId, List.of(
                new UserMessage("first"),
                AiMessage.from("first response")));
        store.updateMessages(sessionId, List.of(
                new UserMessage("second"),
                AiMessage.from("second response")));

        List<ChatMessage> retrieved = store.getMessages(sessionId);

        assertEquals(2, retrieved.size());
        assertEquals("second", ((UserMessage) retrieved.get(0)).singleText());
    }

    @Test
    @Transactional
    void deleteMessages_removesSession() {
        String sessionId = "test-session-3";
        store.updateMessages(sessionId, List.of(new UserMessage("to be deleted")));

        store.deleteMessages(sessionId);

        assertTrue(store.getMessages(sessionId).isEmpty());
    }

    @Test
    @Transactional
    void multipleSessions_areIsolated() {
        store.updateMessages("session-a", List.of(new UserMessage("a")));
        store.updateMessages("session-b", List.of(new UserMessage("b"), AiMessage.from("b response")));

        assertEquals(1, store.getMessages("session-a").size());
        assertEquals(2, store.getMessages("session-b").size());
    }

    @Test
    @Transactional
    void updateMessages_appendingReusesExistingRowsAndPreservesTimestamp() {
        String sessionId = "append-session";
        store.updateMessages(sessionId, List.of(new UserMessage("first")));

        ChatMessageEntity firstRow = ChatMessageEntity.findByMemoryIdOrdered(sessionId).get(0);
        Long originalId = firstRow.id;
        Instant originalCreatedAt = firstRow.createdAt;

        store.updateMessages(sessionId, List.of(new UserMessage("first"), AiMessage.from("second")));

        List<ChatMessageEntity> rows = ChatMessageEntity.findByMemoryIdOrdered(sessionId);
        assertEquals(2, rows.size());
        assertEquals(originalId, rows.get(0).id, "existing message must be reused, not deleted and recreated");
        assertEquals(originalCreatedAt, rows.get(0).createdAt, "existing message timestamp must be preserved");
    }

    @Test
    @Transactional
    void updateMessages_divergingHistoryFallsBackToFullReplace() {
        String sessionId = "diverge-session";
        store.updateMessages(sessionId, List.of(new UserMessage("a"), AiMessage.from("b")));

        store.updateMessages(sessionId, List.of(new UserMessage("changed"), AiMessage.from("b")));

        List<ChatMessage> result = store.getMessages(sessionId);
        assertEquals(2, result.size());
        assertEquals("changed", ((UserMessage) result.get(0)).singleText());
    }

    @Test
    @Transactional
    void updateMessages_wholeTurnRetentionTrimRewritesCleanly() {
        String sessionId = "retention-trim-session";
        List<ChatMessage> initial = new ArrayList<>(2100);
        for (int i = 1; i <= 1050; i++) {
            initial.add(new UserMessage("user-" + i));
            initial.add(AiMessage.from("ai-" + i));
        }
        store.updateMessages(sessionId, initial);
        assertEquals(2100, store.getMessages(sessionId).size());

        List<ChatMessage> trimmed = new ArrayList<>(initial.subList(500, initial.size()));
        store.updateMessages(sessionId, trimmed);

        List<ChatMessage> stored = store.getMessages(sessionId);
        assertEquals(1600, stored.size());
        assertEquals("user-251", ((UserMessage) stored.getFirst()).singleText());
        assertEquals("ai-1050", ((AiMessage) stored.getLast()).text());
    }
}
