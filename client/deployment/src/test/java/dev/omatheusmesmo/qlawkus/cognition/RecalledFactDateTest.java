package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import io.quarkus.test.junit.QuarkusTest;

/** Needs the application, because the prompt template of the injector comes from Quarkus. */
@QuarkusTest
class RecalledFactDateTest {

    @Test
    void theModelSeesWhenEachFactWasSavedAndThatTheLatestIsRight() {
        UserMessage asked = UserMessage.from("which room is my dentist in?");

        UserMessage sent = (UserMessage) ActiveMemoryAugmentor.MEMORY_INJECTOR.inject(List.of(
                fact("The dentist is in room 12", Map.of("source", "remember-tool", "stored_at", "2026-01-10T09:00:00Z")),
                fact("The dentist is in room 34", Map.of("source", "remember-tool", "stored_at", "2026-03-02T09:00:00Z")),
                fact("The owner likes tea", Map.of("source", "remember-tool"))), asked);

        assertTrue(sent.singleText().contains("the latest stored_at is right"), sent.singleText());
        assertTrue(sent.singleText().contains("room 12\nsource: remember-tool\nstored_at: 2026-01-10T09:00:00Z"),
                sent.singleText());
        assertTrue(sent.singleText().endsWith("The owner likes tea\nsource: remember-tool"), sent.singleText());
        assertEquals(asked, RecalledMemory.withoutRecall(List.of(sent)).getFirst());
    }

    private static Content fact(String text, Map<String, String> metadata) {
        return Content.from(TextSegment.from(text, Metadata.from(metadata)));
    }
}
