package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.config.MemoryCurationConfig;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;

/** The model is asked to prefer the most recent fact, so it is told which one that is. */
class MemoryCurationJobTest {

    @Test
    void eachFactSaysWhenItWasSaved() {
        FactStore facts = mock();
        ChatModel model = mock();
        UserProfileStore profiles = mock();
        when(facts.listFacts(anyInt())).thenReturn(List.of(
                fact("The owner lives in Recife", Instant.parse("2026-03-01T22:15:30Z")),
                fact("The owner lives in Natal", Instant.parse("2026-01-10T08:00:00Z")),
                fact("The owner lives by the sea", null)));
        when(profiles.load()).thenReturn(mock(UserProfile.class));
        when(model.chat(anyString())).thenReturn("profile");

        assertTrue(new MemoryCurationJob(AgentMeters.disabled(), model, facts, mock(MemoryCurationConfig.class), profiles,
                null).curateProfile());

        ArgumentCaptor<String> prompt = ArgumentCaptor.captor();
        verify(model).chat(prompt.capture());
        assertTrue(prompt.getValue().endsWith("""
                - [2026-03-01 22:15] The owner lives in Recife
                - [2026-01-10 08:00] The owner lives in Natal
                - [no date] The owner lives by the sea"""), prompt.getValue());
    }

    private static FactView fact(String text, Instant savedAt) {
        return new FactView("id", text, "remember-tool", "owner", savedAt, null);
    }
}
