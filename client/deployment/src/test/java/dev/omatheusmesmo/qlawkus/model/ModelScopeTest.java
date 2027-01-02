package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;

class ModelScopeTest {

    @Test
    void reportTokensNotifiesObservedTextForNonBlankAssistantTextOnly() {
        List<String> observed = new ArrayList<>();
        AtomicInteger spent = new AtomicInteger();
        ModelScope.Budget budget = new ModelScope.Budget() {
            @Override
            public boolean exhausted() {
                return false;
            }

            @Override
            public void spent(int tokens) {
                spent.addAndGet(tokens);
            }

            @Override
            public void observedText(String text) {
                observed.add(text);
            }
        };

        ModelScope.callAs(null, budget, () -> {
            ModelScope.reportTokens(ChatResponse.builder()
                    .aiMessage(AiMessage.from("first findings"))
                    .tokenUsage(new TokenUsage(10, 5))
                    .build(), TokenUsageNormalizer.defaults());
            ModelScope.reportTokens(ChatResponse.builder()
                    .aiMessage(AiMessage.from("   "))
                    .tokenUsage(new TokenUsage(5, 2))
                    .build(), TokenUsageNormalizer.defaults());
            ModelScope.reportTokens(ChatResponse.builder()
                    .aiMessage(AiMessage.from("without usage"))
                    .build(), TokenUsageNormalizer.defaults());
            return null;
        });

        assertEquals(List.of("first findings", "without usage"), observed);
        assertEquals(22, spent.get());
    }
}
