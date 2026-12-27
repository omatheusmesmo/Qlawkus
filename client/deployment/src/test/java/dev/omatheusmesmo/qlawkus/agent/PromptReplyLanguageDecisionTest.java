package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.model.ReplyLanguageModel;
import tools.jackson.databind.json.JsonMapper;

class PromptReplyLanguageDecisionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ReplyLanguageModel model = mock(ReplyLanguageModel.class);

    @Test
    void classificationReceivesBoundedDataWithoutMemoryOrTools() throws Exception {
        var provider = provider(true);
        when(model.classify(anyString())).thenReturn("pt");
        assertEquals("pt", provider.decide("a".repeat(1999) + "😀more", "pt", "en", List.of(), null));
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(model).classify(body.capture());
        var data = JSON.readTree(body.getValue());
        assertEquals(1999, data.path("utterance").asString().length());
        assertEquals("pt", data.path("recognizedLanguage").asString());
        assertEquals("en", data.path("stableLanguage").asString());
        assertEquals(4, data.size());
    }

    @Test
    void theRegisteredNvidiaModelsJsonReplyIsAcceptedWithoutAcceptingProseOrExtraFields() {
        var provider = provider(true);
        var resolver = new ReplyLanguageResolver(provider, (message, previous) -> Optional.empty());
        when(model.classify(anyString())).thenReturn("{\"language\":\"pt\"}");
        assertEquals("pt", resolver.resolve("voice", "bom dia como ta o projeto",
                AgentReplyStyle.speech(null), "es", List.of(), null).language());
        for (String invalid : List.of("{\"language\":\"pt\",\"extra\":true}",
                "{\"language\":\"pt\"} trailing", "Answer in pt", "x".repeat(257))) {
            when(model.classify(anyString())).thenReturn(invalid);
            assertNull(resolver.resolve("text", "olá", AgentReplyStyle.DEFAULT).language());
        }
    }

    @Test
    void disabledDistributionsDoNotCallTheRegisteredModel() {
        var provider = provider(false);
        assertNull(provider.decide("olá", null, null, List.of(), null));
        verifyNoInteractions(model);
    }

    @Test
    void aProviderFailureLeavesLanguageToTheSharedPromptAndRecognizer() {
        var provider = provider(true);
        when(model.classify(anyString())).thenThrow(new IllegalStateException("private provider detail"));
        assertNull(provider.decide("olá", null, null, List.of(), null));
        var resolver = new ReplyLanguageResolver(provider, (message, previous) -> Optional.empty());
        assertEquals("pt", resolver.resolve("voice", "Oi.", AgentReplyStyle.speech(null), "pt-BR", List.of(), null).language());
        assertNull(resolver.resolve("text", "olá", AgentReplyStyle.DEFAULT).language());
    }

    private PromptReplyLanguageDecision provider(boolean enabled) {
        return new PromptReplyLanguageDecision(model, () -> enabled, JSON);
    }
}
