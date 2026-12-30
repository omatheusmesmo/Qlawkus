package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageType;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.cognition.RecalledMemory;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Test for the markdown working-memory backend: an append-only JSONL log per conversation, no
 * database, no event bus (the {@code Event} is null here). Runs under {@code @QuarkusTest} only so
 * langchain4j's Quarkus JSON codec (used by {@code ChatMessageSerializer}) is initialized; the store
 * itself is instantiated directly against a temp dir. Verifies round-trip, append-vs-replace,
 * date-range slicing, count, and purge.
 */
@QuarkusTest
class MarkdownWorkingMemoryStoreTest {

    @TempDir
    Path tempDir;

    private MarkdownWorkingMemoryStore store() {
        return new MarkdownWorkingMemoryStore(tempDir.toString(), null);
    }

    @Test
    void appendsAndReadsBackMessagesInOrder() {
        MarkdownWorkingMemoryStore store = store();
        store.updateMessages("default", List.of(UserMessage.from("hi")));
        store.updateMessages("default", List.of(UserMessage.from("hi"), AiMessage.from("hello")));

        List<ChatMessage> messages = store.getMessages("default");

        assertEquals(2, messages.size());
        assertEquals("hi", ((UserMessage) messages.get(0)).singleText());
        assertEquals("hello", ((AiMessage) messages.get(1)).text());
    }

    @Test
    void whatActiveMemoryRecalledForATurnIsNotStoredAndTheNextTurnStillAppends() {
        MarkdownWorkingMemoryStore store = store();
        UserMessage first = UserMessage.from(recalled("book a table"));
        store.updateMessages("default", List.of(first, AiMessage.from("Booked.")));
        List<ChatMessage> history = new ArrayList<>(store.getMessages("default"));
        history.add(UserMessage.from(recalled("and a taxi")));
        history.add(AiMessage.from("Taxi at eight."));

        store.updateMessages("default", history);

        List<ChatMessage> messages = store.getMessages("default");
        assertEquals(4, messages.size());
        assertEquals("book a table", ((UserMessage) messages.get(0)).singleText());
        assertEquals("and a taxi", ((UserMessage) messages.get(2)).singleText());

        store.appendMessages("default", List.of(UserMessage.from(recalled("cancel it"))), false);

        assertEquals("cancel it", ((UserMessage) store.getMessages("default").get(4)).singleText());
    }

    private static String recalled(String ownerText) {
        return RecalledMemory.template()
                .replace("{{userMessage}}", ownerText)
                .replace("{{contents}}", "The owner lives in Lisbon.\nsource: owner");
    }

    @Test
    void anArchivedConversationLeavesTheWindowButStaysInTheDayForTheJournal() {
        MarkdownWorkingMemoryStore store = store();
        store.updateMessages(ConversationId.SHARED, List.of(UserMessage.from("plan the trip"), AiMessage.from("Sure.")));

        store.archiveMessages(ConversationId.SHARED);

        assertTrue(store.getMessages(ConversationId.SHARED).isEmpty());
        assertNull(store.lastActivity(ConversationId.SHARED));
        List<ChatMessage> today = store.findByDateRange(LocalDate.now(ZoneOffset.UTC));
        assertEquals(2, today.size());
        assertEquals("plan the trip", ((UserMessage) today.get(0)).singleText());
    }

    @Test
    void archivingPurgesArchivesOlderThanTheRetention() {
        MarkdownWorkingMemoryStore store = store();
        String stale = ConversationId.archived(ConversationId.SHARED, Instant.now().minus(Duration.ofDays(8)));
        String recent = ConversationId.archived(ConversationId.SHARED, Instant.now().minus(Duration.ofDays(6)));
        store.updateMessages(stale, List.of(UserMessage.from("last week")));
        store.updateMessages(recent, List.of(UserMessage.from("this week")));
        store.updateMessages(ConversationId.SHARED, List.of(UserMessage.from("today")));

        store.archiveMessages(ConversationId.SHARED);

        assertTrue(store.getMessages(stale).isEmpty());
        assertEquals(1, store.getMessages(recent).size());
        assertEquals(2, store.count());
    }

    @Test
    void archivingAnEmptyConversationDoesNothing() {
        MarkdownWorkingMemoryStore store = store();

        store.archiveMessages(ConversationId.SHARED);

        assertEquals(0, store.count());
    }

    @Test
    void addsAMissingDiscriminatorAtTheMessageLevel() {
        String json = """
                {"contents":[{"type":"TEXT","text":"hello"}],"attributes":{}}
                """;
        String typed = ChatMessageJson.withType(json, ChatMessageType.USER);
        assertEquals("hello", ((UserMessage) ChatMessageDeserializer.messageFromJson(typed)).singleText());
        assertEquals(typed, ChatMessageJson.withType(typed, ChatMessageType.USER));
    }

    @Test
    void appendOnlyPersistsNewTrailingMessages() {
        MarkdownWorkingMemoryStore store = store();
        store.updateMessages("c1", List.of(UserMessage.from("one")));
        store.updateMessages("c1", List.of(UserMessage.from("one"), AiMessage.from("two")));
        store.updateMessages("c1", List.of(UserMessage.from("one"), AiMessage.from("two"),
                UserMessage.from("three")));

        assertEquals(3, store.getMessages("c1").size());
        assertEquals(3, store.count());
    }

    @Test
    void divergentHistoryReplacesTheLog() {
        MarkdownWorkingMemoryStore store = store();
        store.updateMessages("c1", List.of(UserMessage.from("a"), AiMessage.from("b")));
        store.updateMessages("c1", List.of(UserMessage.from("different")));

        List<ChatMessage> messages = store.getMessages("c1");
        assertEquals(1, messages.size());
        assertEquals("different", ((UserMessage) messages.get(0)).singleText());
    }

    @Test
    void perConversationIsolationAndCount() {
        MarkdownWorkingMemoryStore store = store();
        store.updateMessages("c1", List.of(UserMessage.from("a")));
        store.updateMessages("c2", List.of(UserMessage.from("b"), AiMessage.from("c")));

        assertEquals(1, store.getMessages("c1").size());
        assertEquals(2, store.getMessages("c2").size());
        assertEquals(3, store.count());
    }

    @Test
    void findByDateRangeReturnsTodaysMessages() {
        MarkdownWorkingMemoryStore store = store();
        store.updateMessages("c1", List.of(UserMessage.from("today")));

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        List<ChatMessage> hits = store.findByDateRange(today);

        assertTrue(hits.stream().anyMatch(m -> m instanceof UserMessage u && u.singleText().equals("today")));
        assertTrue(store.findByDateRange(today.minusDays(5)).isEmpty());
    }

    @Test
    void lastActivityReflectsLatestAppend() {
        MarkdownWorkingMemoryStore store = store();
        assertNull(store.lastActivity("c1"));
        store.updateMessages("c1", List.of(UserMessage.from("a")));
        assertTrue(store.lastActivity("c1") != null);
    }

    @Test
    void deleteAndPurge() {
        MarkdownWorkingMemoryStore store = store();
        store.updateMessages("c1", List.of(UserMessage.from("a")));
        store.updateMessages("c2", List.of(UserMessage.from("b")));

        store.deleteMessages("c1");
        assertEquals(0, store.getMessages("c1").size());
        assertEquals(1, store.count());

        store.purgeAll();
        assertEquals(0, store.count());
    }

    @Test
    void crewWorkerMessagesNeverReachTheDaysJournalSlice() {
        MarkdownWorkingMemoryStore store = store();
        store.updateMessages("qlawkus-crew-0123456789abcdef-research", List.of(UserMessage.from("worker brief")));
        store.updateMessages("qlawkus-shared", List.of(UserMessage.from("owner")));

        List<ChatMessage> hits = store.findByDateRange(LocalDate.now(ZoneOffset.UTC));

        assertEquals(1, hits.size());
        assertEquals("owner", ((UserMessage) hits.get(0)).singleText());
    }

    @Test
    void windowEvictionKeepsAllFortyFiveTodaysMessagesForTheJournal() {
        MarkdownWorkingMemoryStore store = store();
        List<ChatMessage> window = new ArrayList<>();
        for (int i = 1; i <= 45; i++) {
            window.add(UserMessage.from("evict-md-" + i));
            if (window.size() > 40) {
                window.removeFirst();
            }
            store.updateMessages(ConversationId.SHARED, List.copyOf(window));
        }

        List<ChatMessage> active = store.getMessages(ConversationId.SHARED);
        assertEquals(40, active.size());
        assertEquals("evict-md-6", ((UserMessage) active.getFirst()).singleText());

        Set<String> todaysTexts = store.findByDateRange(LocalDate.now(ZoneOffset.UTC)).stream()
                .map(m -> ((UserMessage) m).singleText())
                .collect(Collectors.toSet());
        assertEquals(45, todaysTexts.size());
        for (int i = 1; i <= 45; i++) {
            assertTrue(todaysTexts.contains("evict-md-" + i), "missing message " + i);
        }
    }

    @Test
    void turnsThatRepeatThemselvesUnderAChangingPromptAreStoredOnceEach() {
        MarkdownWorkingMemoryStore store = store();
        List<ChatMessage> conversation = new ArrayList<>();
        for (int turn = 1; turn <= 5; turn++) {
            conversation.add(UserMessage.from("ok"));
            conversation.add(AiMessage.from("Reply " + turn));
            List<ChatMessage> window = new ArrayList<>(List.of(SystemMessage.from("It is turn " + turn)));
            window.addAll(conversation);
            store.updateMessages("default", window);
        }

        List<ChatMessage> today = store.findByDateRange(LocalDate.now(ZoneOffset.UTC));

        assertEquals(11, today.size(), "ten messages and the current prompt: " + today);
        assertEquals(List.of("default"), new MarkdownWorkingMemoryFiles(tempDir).listMemoryIds());
    }

    @Test
    void yesterdayMessageSurvivingTodaysEvictionKeepsItsYesterdayTimestamp() {
        MarkdownWorkingMemoryStore store = store();
        MarkdownWorkingMemoryFiles files = new MarkdownWorkingMemoryFiles(tempDir);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate yesterday = today.minusDays(1);
        Instant yesterdayAt = yesterday.atTime(15, 0).toInstant(ZoneOffset.UTC);

        List<MarkdownWorkingMemoryFiles.StoredMessage> seed = new ArrayList<>();
        List<ChatMessage> window = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            UserMessage msg = UserMessage.from("yest-md-" + i);
            seed.add(new MarkdownWorkingMemoryFiles.StoredMessage(yesterdayAt, ChatMessageJson.serialize(msg)));
            window.add(msg);
        }
        files.appendStored(ConversationId.SHARED, seed);

        for (int i = 1; i <= 3; i++) {
            window.removeFirst();
            window.add(UserMessage.from("today-md-" + i));
            store.updateMessages(ConversationId.SHARED, List.copyOf(window));
        }

        Set<String> todaysTexts = store.findByDateRange(today).stream()
                .map(m -> ((UserMessage) m).singleText())
                .collect(Collectors.toSet());
        assertEquals(Set.of("today-md-1", "today-md-2", "today-md-3"), todaysTexts);

        List<String> yesterdaysTexts = store.findByDateRange(yesterday).stream()
                .map(m -> ((UserMessage) m).singleText())
                .toList();
        assertEquals(List.of("yest-md-1", "yest-md-2", "yest-md-3", "yest-md-4", "yest-md-5"), yesterdaysTexts);
    }

    @Test
    void crewWorkerEvictionDoesNotArchiveIntoTodaysJournal() {
        MarkdownWorkingMemoryStore store = store();
        String crewId = ConversationId.crew("0123456789abcdef", "research");
        List<ChatMessage> window = new ArrayList<>();
        for (int i = 1; i <= 45; i++) {
            window.add(UserMessage.from("crew-evict-" + i));
            if (window.size() > 40) {
                window.removeFirst();
            }
            store.updateMessages(crewId, List.copyOf(window));
        }

        assertEquals(40, store.getMessages(crewId).size());
        assertTrue(store.findByDateRange(LocalDate.now(ZoneOffset.UTC)).isEmpty());
    }

    @Test
    void aMessageKeepsWhatIsKnownAboutItsRecalledFactsInEveryLaterTurn() {
        MarkdownWorkingMemoryStore store = store();
        UserMessage first = UserMessage.builder().addContent(TextContent.from("where is my dentist?"))
                .attributes(Map.of(RecalledFacts.ATTRIBUTE, "id-1,id-2", OutsideMarks.RECALLED, true)).build();
        store.updateMessages("default", List.of(first, AiMessage.from("Room 34.")));
        List<ChatMessage> history = new ArrayList<>(store.getMessages("default"));
        assertEquals(first, history.getFirst());
        history.add(UserMessage.from("thanks"));

        store.updateMessages("default", history);

        assertEquals(history, store.getMessages("default"));
        assertEquals(List.of("id-1", "id-2"), RecalledFacts.of((UserMessage) store.getMessages("default").getFirst()));
        assertEquals(1, new MarkdownWorkingMemoryFiles(tempDir).listMemoryIds().size(), "nothing was archived as gone");
    }
}
