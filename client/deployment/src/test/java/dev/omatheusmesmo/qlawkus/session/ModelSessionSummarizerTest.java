package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.model.SummaryUnavailableException;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class ModelSessionSummarizerTest {

    private static final String TOKEN = "ghp_" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q7R8";

    private final List<ChatRequest> requests = new ArrayList<>();
    private String answer = "Plan kept.";
    private FinishReason finish = FinishReason.STOP;
    private ModelSessionSummarizer summarizer;

    @BeforeEach
    void aSummarizerOverARecordingModel() {
        AgentConfig config = mock(AgentConfig.class);
        AgentConfig.SessionSettings settings = mock(AgentConfig.SessionSettings.class);
        when(config.session()).thenReturn(settings);
        when(settings.summaryMaxTokens()).thenReturn(1500);
        ChatModel model = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                requests.add(request);
                return ChatResponse.builder().aiMessage(AiMessage.from(answer)).finishReason(finish)
                        .tokenUsage(new TokenUsage(900, 1500)).build();
            }
        };
        summarizer = new ModelSessionSummarizer(model, TestRedactors.withNoConfiguredSecrets(), config);
    }

    @Test
    void aSecretInTheTranscriptNeverReachesTheModelNorTheStoredSummary() {
        answer = "The owner shared the token " + TOKEN + " for the deploy.";

        String summary = summarizer.summarize("Earlier: used " + TOKEN + ".",
                List.<ChatMessage> of(UserMessage.from("my token is " + TOKEN), AiMessage.from("noted")));

        assertFalse(requests.get(0).toString().contains(TOKEN), "the request carried the secret");
        assertFalse(summary.contains(TOKEN), "the summary kept the secret");
        assertTrue(summary.contains("deploy"));
    }

    @Test
    void theRequestStatesTheConfiguredLengthLeavesRoomToReasonAndCarriesThePreviousSummaryAndTheTranscript() {
        summarizer.summarize("Earlier plan.", List.of(UserMessage.from("go on"), AiMessage.from("done")));

        ChatRequest request = requests.get(0);
        assertEquals(1500 + ModelSessionSummarizer.REASONING_ALLOWANCE_TOKENS, request.parameters().maxOutputTokens());
        String text = request.messages().toString();
        assertTrue(text.contains("at most 1500 tokens"), text);
        assertTrue(text.contains("Earlier plan."));
        assertTrue(text.contains("Owner: go on"));
        assertTrue(text.contains("Assistant: done"));
    }

    @Test
    void onlyTheRecentPartOfALongTranscriptIsSent() {
        List<ChatMessage> long_ = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            long_.add(UserMessage.from("message-" + i + " " + "x".repeat(1_000)));
        }

        summarizer.summarize(null, long_);

        String text = requests.get(0).messages().toString();
        assertTrue(text.contains("message-99 "));
        assertFalse(text.contains("message-0 "));
    }

    @Test
    void anAnswerLongerThanTheConfiguredLengthIsCut() {
        answer = "x".repeat(20_000);

        String summary = summarizer.summarize(null, List.of(UserMessage.from("hi")));

        assertTrue(summary.length() <= 1500 * ModelSessionSummarizer.CHARS_PER_TOKEN, "kept " + summary.length());
    }

    @Test
    void anEmptyAnswerSaysWhyTheModelStoppedAndWhatItSpentAndNothingOfTheConversation() {
        answer = "   ";
        finish = FinishReason.LENGTH;

        SummaryUnavailableException failure = assertThrows(SummaryUnavailableException.class,
                () -> summarizer.summarize(null, List.of(UserMessage.from("a private matter"))));

        assertEquals("the model returned no text (finish reason LENGTH, 1500 output tokens)", failure.getMessage());
    }
}
