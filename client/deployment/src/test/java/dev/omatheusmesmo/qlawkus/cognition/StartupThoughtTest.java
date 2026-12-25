package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/** The thought is worth one small model call per start, and only when somebody looks at it. */
class StartupThoughtTest {

    private final List<ChatRequest> requests = new ArrayList<>();
    private final Deque<String> answers = new ArrayDeque<>();
    private final SoulStore souls = mock(SoulStore.class);
    private StartupThought thought;

    @BeforeEach
    void anAgentThatJustStarted() {
        Soul soul = new Soul();
        soul.name = "Ada";
        soul.coreIdentity = "A careful assistant.";
        soul.currentState = "Waiting for work.";
        soul.mood = Mood.CURIOUS;
        when(souls.load()).thenReturn(soul);
        UserProfile owner = new UserProfile();
        owner.profile = "Speaks Portuguese.";
        UserProfileStore profiles = mock(UserProfileStore.class);
        when(profiles.load()).thenReturn(owner);
        SecretRedactor redactor = mock(SecretRedactor.class);
        when(redactor.redact(anyString())).thenAnswer(call -> call.getArgument(0));
        ChatModel model = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                requests.add(request);
                return ChatResponse.builder().aiMessage(AiMessage.from(answers.pop())).build();
            }
        };
        thought = new StartupThought(model, souls, profiles, () -> true, redactor);
    }

    @Test
    void nothingIsAskedUntilSomebodyLooksAndThenOnlyOnce() {
        answers.add("  Estou\npronto. ");
        assertTrue(requests.isEmpty());

        assertEquals("Estou pronto.", thought.read());
        assertEquals("Estou pronto.", thought.read());

        assertEquals(1, requests.size());
    }

    @Test
    void theRequestCarriesThePersonaAndTheOwnerButNoTools() {
        answers.add("Ready.");

        thought.read();

        ChatRequest request = requests.getFirst();
        String persona = ((SystemMessage) request.messages().getFirst()).text();
        assertTrue(persona.contains("A careful assistant.") && persona.contains("Waiting for work."), persona);
        assertTrue(persona.contains("Speaks Portuguese."), persona);
        assertEquals(2, request.messages().size());
        assertTrue(request.toolSpecifications() == null || request.toolSpecifications().isEmpty());
    }

    @Test
    void anEmptyAnswerIsAFailureAndTheNextLookTriesAgain() {
        answers.add(" ");
        answers.add("Ready.");

        assertThrows(IllegalStateException.class, thought::read);

        assertEquals("Ready.", thought.read());
    }

    @Test
    void anAgentWithoutAPersonaStillThinksAboutItsOwner() {
        when(souls.load()).thenReturn(null);
        answers.add("Ready.");

        assertEquals("Ready.", thought.read());

        String persona = ((SystemMessage) requests.getFirst().messages().getFirst()).text();
        assertTrue(persona.contains("Speaks Portuguese."), persona);
    }
}
