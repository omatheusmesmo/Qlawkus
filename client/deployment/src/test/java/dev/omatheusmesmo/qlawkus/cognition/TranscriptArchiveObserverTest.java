package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;

class TranscriptArchiveObserverTest {

    private final FactStore facts = mock(FactStore.class);
    private final AgentConfig config = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
    private final OutsideContent outside = mock(OutsideContent.class);
    private final List<String> savedAt = new ArrayList<>();
    private final List<String> texts = new ArrayList<>();

    @BeforeEach
    void keepWhatIsStored() {
        when(config.transcriptArchive().enabled()).thenReturn(true);
        when(outside.broughtBy(any())).thenReturn(Optional.empty());
        when(outside.sinceTheOwnerWrote(anyString())).thenReturn(Optional.empty());
        doAnswer(call -> {
            texts.add(call.getArgument(0));
            savedAt.add(call.<Map<String, Object>> getArgument(1).get(FactStore.STORED_AT).toString());
            return null;
        }).when(facts).store(anyString(), any());
    }

    @Test
    void everyMessageHasADateOfTheSameWidthLaterThanTheOneBefore() {
        Instant before = Instant.now().minusMillis(1);

        archive(UserMessage.from("What time is it?"), AiMessage.from("Nine."), UserMessage.from("Thanks"));

        assertEquals(List.of("USER: What time is it?", "AI: Nine.", "USER: Thanks"), texts);
        assertEquals(savedAt.stream().sorted().distinct().toList(), savedAt);
        for (String at : savedAt) {
            assertEquals("2026-12-31T10:00:00.000000Z".length(), at.length(), at);
            assertTrue(Instant.parse(at).isAfter(before), at);
            assertFalse(Instant.parse(at).isAfter(Instant.now().plusMillis(1)), at);
        }
    }

    @Test
    void anAnswerWithoutTextIsNotKept() {
        archive(UserMessage.from("Look it up"), AiMessage.from("  "));

        assertEquals(List.of("USER: Look it up"), texts);
    }

    @Test
    void aTriggerConversationIsNotArchived() {
        new TranscriptArchiveObserver(facts, config, outside)
                .onMessagesAppended(new MessagesAppendedEvent(ConversationId.trigger("github-deploy"),
                        List.of(UserMessage.from("Summarize the event."), AiMessage.from("Done."))));

        assertEquals(List.of(), texts);
    }

    private void archive(ChatMessage... messages) {
        new TranscriptArchiveObserver(facts, config, outside)
                .onMessagesAppended(new MessagesAppendedEvent("qlawkus-shared", List.of(messages)));
    }
}
