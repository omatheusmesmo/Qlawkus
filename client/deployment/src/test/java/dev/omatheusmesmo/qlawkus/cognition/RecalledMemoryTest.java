package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;

class RecalledMemoryTest {

    private static String recalled(String ownerText) {
        return RecalledMemory.template()
                .replace("{{userMessage}}", ownerText)
                .replace("{{contents}}", "The owner lives in Lisbon.\nsource: owner");
    }

    @Test
    void theStoredMessageKeepsTheOwnersWordsAndDropsWhatWasRecalledForTheTurn() {
        List<ChatMessage> stored = RecalledMemory.withoutRecall(List.of(
                UserMessage.from(recalled("book a table for tonight")), AiMessage.from("Done.")));

        assertEquals("book a table for tonight", ((UserMessage) stored.get(0)).singleText());
        assertEquals("Done.", ((AiMessage) stored.get(1)).text());
    }

    @Test
    void aMessageWithNothingRecalledIsKeptAsItIs() {
        UserMessage plain = UserMessage.from("hello");

        assertSame(plain, RecalledMemory.withoutRecall(List.of(plain)).get(0));
    }

    @Test
    void theSendersNameAndTheMessageAttributesSurviveTheCut() {
        UserMessage named = UserMessage.builder()
                .name("matheus")
                .addContent(TextContent.from(recalled("hi")))
                .attributes(Map.of("channel", "discord"))
                .build();

        UserMessage stored = (UserMessage) RecalledMemory.withoutRecall(List.of(named)).get(0);

        assertEquals("hi", stored.singleText());
        assertEquals("matheus", stored.name());
        assertEquals(Map.of("channel", "discord"), stored.attributes());
    }
}
