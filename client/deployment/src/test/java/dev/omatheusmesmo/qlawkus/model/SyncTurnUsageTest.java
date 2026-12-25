package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiTokenUsage;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import io.quarkus.test.junit.QuarkusTest;

/**
 * What a turn answered in one piece reports about its tokens: the sum of its model calls, with the part the
 * provider served from its prompt cache.
 */
@QuarkusTest
class SyncTurnUsageTest {

    @Inject
    PrimaryChatGuard guard;

    @Inject
    SecondaryChatGuard secondaryGuard;

    @Test
    void theCallsOfATurnAddUp() {
        assertTrue(lineOfATurn(false, usage(1000, 0, 10), usage(1200, 900, 20))
                .contains("tokens=2200/30 cachedInput=900 (41%)"));
    }

    @Test
    void aCallWithoutUsageKeepsWhatTheOthersReported() {
        assertTrue(lineOfATurn(false, usage(1000, 500, 10), null).contains("tokens=1000/10 cachedInput=500 (50%)"));
    }

    @Test
    void aProviderThatReportsNoCacheStaysUnknown() {
        assertTrue(lineOfATurn(false, new TokenUsage(7, 3)).contains("tokens=7/3 cachedInput=unknown"));
    }

    @Test
    void aStreamedTurnKeepsItsOwnCount() {
        assertTrue(lineOfATurn(true, usage(1000, 500, 10)).contains("tokens=unknown cachedInput=unknown"));
    }

    private String lineOfATurn(boolean streamed, TokenUsage... usages) {
        Deque<ChatResponse> answers = new ArrayDeque<>();
        for (TokenUsage usage : usages) {
            answers.add(ChatResponse.builder().aiMessage(AiMessage.from("ok")).tokenUsage(usage).build());
        }
        ChatModel primary = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                return answers.remove();
            }
        };
        ModelFallbackConfig config = Mockito.mock(ModelFallbackConfig.class);
        Mockito.when(config.fallbackEnabled()).thenReturn(false);
        FallbackChatModel model = new FallbackChatModel(primary, primary, primary, guard, secondaryGuard, config);
        String conversation = "usage-" + UUID.randomUUID();

        try (CapturedLogs logs = new CapturedLogs()) {
            AgentTurn turn = AgentTurn.open(conversation, "rest", streamed);
            try (AgentTurn.Binding ignored = turn.bind()) {
                for (int i = 0; i < usages.length; i++) {
                    model.chat(ChatRequest.builder().messages(UserMessage.from("hi")).build());
                }
            }
            turn.close("ok");
            List<String> lines = logs.info().stream().map(r -> r.getMessage())
                    .filter(m -> m.startsWith("Agent turn") && m.contains(conversation)).toList();
            assertEquals(1, lines.size());
            return lines.get(0);
        }
    }

    private static TokenUsage usage(int input, int cached, int output) {
        return OpenAiTokenUsage.builder()
                .inputTokenCount(input)
                .inputTokensDetails(OpenAiTokenUsage.InputTokensDetails.builder().cachedTokens(cached).build())
                .outputTokenCount(output)
                .totalTokenCount(input + output)
                .build();
    }
}
