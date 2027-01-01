package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import jakarta.enterprise.event.Event;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.skill.SkillUses;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

/**
 * Turn-completion detection: a turn is complete only when a final (text) assistant message is
 * appended, so passive post-turn work fires once per user turn rather than once per tool round.
 */
class ChatCompletionEmitterTest {

    @Test
    void finalAssistantMessageCompletesTheTurn() {
        assertTrue(ChatCompletionEmitter.isTurnComplete(List.of(
                AiMessage.from("Here is your answer."))));
    }

    @Test
    void userMessageAloneDoesNotCompleteTheTurn() {
        assertFalse(ChatCompletionEmitter.isTurnComplete(List.of(
                new UserMessage("what's the weather?"))));
    }

    @Test
    void toolRequestingAssistantMessageDoesNotCompleteTheTurn() {
        AiMessage toolCall = AiMessage.from(ToolExecutionRequest.builder()
                .id("1").name("getWeather").arguments("{}").build());
        assertFalse(ChatCompletionEmitter.isTurnComplete(List.of(toolCall)));
    }

    @Test
    void toolResultWithoutFinalAnswerDoesNotCompleteTheTurn() {
        assertFalse(ChatCompletionEmitter.isTurnComplete(List.of(
                ToolExecutionResultMessage.from("1", "getWeather", "sunny"))));
    }

    @Test
    void emptyBatchDoesNotCompleteTheTurn() {
        assertFalse(ChatCompletionEmitter.isTurnComplete(List.<ChatMessage> of()));
    }

    @Test
    void theHeartbeatConversationIsNotMinedForFactsOrSkills() {
        assertFalse(ChatCompletionEmitter.tracks(ConversationId.HEARTBEAT));
        assertTrue(ChatCompletionEmitter.tracks(ConversationId.SHARED));
    }

    @Test
    void nothingIsLearnedFromTheTurnOfAScheduledTask() {
        List<ChatMessage> owner = List.of(UserMessage.from("remind me tomorrow"), AiMessage.from("Scheduled."));
        List<ChatMessage> due = List.of(owner.getFirst(), owner.getLast(),
                UserMessage.from(ProgramMessage.SCHEDULED_TASK.opening() + "id). Remind the owner."),
                AiMessage.from("Here is your reminder."));

        assertEquals(List.of(new ChatCompletedEvent(owner)), fired(owner));
        assertEquals(List.of(), fired(due));
    }

    private static List<ChatCompletedEvent> fired(List<ChatMessage> window) {
        List<ChatCompletedEvent> events = new ArrayList<>();
        WorkingMemoryStore store = mock(WorkingMemoryStore.class);
        when(store.getMessages(ConversationId.SHARED)).thenReturn(window);
        Event<ChatCompletedEvent> event = mock();
        when(event.fireAsync(any())).thenAnswer(call -> {
            events.add(call.getArgument(0));
            return CompletableFuture.completedStage(null);
        });
        new ChatCompletionEmitter(store, event, mock(SkillUses.class))
                .onMessagesAppended(new MessagesAppendedEvent(ConversationId.SHARED, List.of(window.getLast())));
        return events;
    }

    /** A skill that only a daily task or a crew follows would otherwise age until it leaves the list. */
    @Test
    void theSkillsOfATurnNobodyAskedForCountAsUsed() {
        List<ChatMessage> turn = List.of(UserMessage.from("Check the backups"), AiMessage.from("All fine."));
        List<ChatMessage> window = List.of(UserMessage.from("earlier"), AiMessage.from("ok"), turn.getFirst(), turn.getLast());

        for (String conversation : List.of(ConversationId.HEARTBEAT, "qlawkus-crew-0123456789abcdef-research")) {
            WorkingMemoryStore store = mock(WorkingMemoryStore.class);
            when(store.getMessages(conversation)).thenReturn(window);
            Event<ChatCompletedEvent> event = mock();
            SkillUses uses = mock(SkillUses.class);

            new ChatCompletionEmitter(store, event, uses)
                    .onMessagesAppended(new MessagesAppendedEvent(conversation, List.of(turn.getLast())));

            verify(uses).recordFollowed(turn);
            verify(event, never()).fireAsync(any());
        }
    }

    @Test
    void aCrewWorkerConversationIsNotMinedForFactsOrSkills() {
        assertFalse(ChatCompletionEmitter.tracks("qlawkus-crew-0123456789abcdef-research"));
    }

    @Test
    void aTriggerConversationIsNotMinedForFactsOrSkills() {
        assertFalse(ChatCompletionEmitter.tracks(ConversationId.trigger("github-deploy")));
    }
}
