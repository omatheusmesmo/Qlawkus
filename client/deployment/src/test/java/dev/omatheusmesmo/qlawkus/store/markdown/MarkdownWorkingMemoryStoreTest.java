package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageType;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.RecalledMemory;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import io.quarkus.test.junit.QuarkusTest;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
}
