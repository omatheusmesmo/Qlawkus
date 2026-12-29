package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.ModelFallbackConfig;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.junit.mockito.InjectSpy;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;

/**
 * What the providers receive, read from the requests themselves, on the synchronous path, on the streaming path, through
 * the whole fallback chain and for embeddings; and what comes back from them.
 */
@QuarkusTest
@TestProfile(RedactionOnTheWireTest.EverythingHidden.class)
@ConnectWireMock
class RedactionOnTheWireTest {

    private static final String CARD = "4111111111111111";
    private static final String TOKEN = "ghp_" + "a".repeat(36);
    private static final String EMAIL = "jane@example.com";
    private static final String OTHER_EMAIL = "bob@example.com";
    private static final String PHONE = "+1 415 555 0132";
    private static final String TICKET = "ACME-1234";
    private static final List<String> SECRETS = List.of(CARD, TOKEN, EMAIL, OTHER_EMAIL, PHONE, TICKET);

    public static class EverythingHidden implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.openai.kind", "nvidia",
                    "qlawkus.model.circuit-breaker-reset-timeout", "60s",
                    "quarkus.langchain4j.\"primary\".chat-model.provider", "openai",
                    "qlawkus.redaction.enabled", "true",
                    "qlawkus.redaction.detectors", "card,token,email,phone",
                    "qlawkus.redaction.patterns.\"TICKET\"", "ACME-\\d{4}");
        }
    }

    WireMock wiremock;

    @Inject
    ChatModel chat;

    @Inject
    StreamingChatModel streaming;

    @Inject
    EmbeddingModel embeddings;

    @Inject
    AgentRunner agent;

    @InjectSpy
    AgentMeters meters;

    private ProviderStubs stubs;

    @BeforeEach
    void start() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_SECONDARY_CHAT);
        stubs = new ProviderStubs(wiremock);
    }

    @AfterEach
    void removeStubs() {
        stubs.remove();
    }

    @Test
    void nothingLeavesOnTheSynchronousPathNorThroughTheFallbackChain() {
        stubs.down(ProviderStubs.PRIMARY);
        stubs.down(ProviderStubs.SECONDARY);
        stubs.ollamaAnswers("done");

        assertEquals("done", chat.chat(conversation()).aiMessage().text());

        List<String> sent = new ArrayList<>(conversations(ProviderStubs.COMPLETIONS));
        assertTrue(sent.stream().anyMatch(body -> body.contains(ProviderStubs.PRIMARY)));
        assertTrue(sent.stream().anyMatch(body -> body.contains(ProviderStubs.SECONDARY)));
        List<String> local = conversations(ProviderStubs.OLLAMA_CHAT);
        assertEquals(1, local.size());
        sent.addAll(local);
        sent.forEach(RedactionOnTheWireTest::assertHidden);
    }

    @Test
    void nothingLeavesOnTheStreamingPath() throws Exception {
        stubs.streams(ProviderStubs.PRIMARY, List.of("done"));

        stream(conversation(), new ArrayList<>());

        List<String> sent = conversations(ProviderStubs.COMPLETIONS);
        assertEquals(1, sent.size());
        assertHidden(sent.getFirst());
    }

    @Test
    void embeddedTextNamesTheKindOfValueAlone() {
        try {
            embeddings.embed("Jane is " + EMAIL + " and pays with " + CARD);
        } catch (RuntimeException noStub) {
            assertFalse(RedactionFailedException.in(noStub).isPresent());
        }

        assertTrue(embedded("Jane is").contains("Jane is [EMAIL] and pays with [CARD]"));
    }

    @Test
    void everySegmentOfABatchIsHidden() {
        try {
            embeddings.embedAll(List.of(TextSegment.from("one " + EMAIL), TextSegment.from("two " + CARD)));
        } catch (RuntimeException noStub) {
            assertFalse(RedactionFailedException.in(noStub).isPresent());
        }

        String sent = embedded("two ");
        assertTrue(sent.contains("one [EMAIL]") && sent.contains("two [CARD]"), sent);
        assertFalse(sent.contains(EMAIL) || sent.contains(CARD), sent);
    }

    @Test
    void aReplyCarriesTheRealValuesAndAToolGetsTheAddressButNeverTheCard() {
        stubs.answers(ProviderStubs.PRIMARY, "{\"role\":\"assistant\",\"content\":\"ok\"}");
        chat.chat(conversation());
        String email = placeholder("EMAIL", conversations(ProviderStubs.COMPLETIONS).getFirst());
        String card = placeholder("CARD", conversations(ProviderStubs.COMPLETIONS).getFirst());
        stubs.remove();
        String arguments = "{\"to\":\"" + email + "\",\"body\":\"" + card + "\"}";
        stubs.answers(ProviderStubs.PRIMARY, """
                {"role":"assistant","content":%s,"tool_calls":[{"id":"t2","type":"function",
                 "function":{"name":"sendEmail","arguments":%s}}]}
                """.formatted(ProviderStubs.quoted("From " + email + ", card " + card + ", [EMAIL_AAAAAAAA]"),
                ProviderStubs.quoted(arguments)));

        AiMessage answer = chat.chat(conversation()).aiMessage();

        assertEquals("From " + OTHER_EMAIL + ", card " + CARD + ", [EMAIL_AAAAAAAA]", answer.text());
        String sent = answer.toolExecutionRequests().getFirst().arguments();
        assertEquals("{\"to\":\"" + OTHER_EMAIL + "\",\"body\":\"" + card + "\"}", sent);
    }

    @Test
    void aPlaceholderCutIntoPiecesIsRestoredWhileStreaming() throws Exception {
        stubs.streams(ProviderStubs.PRIMARY, List.of("ok"));
        stream(conversation(), new ArrayList<>());
        String card = placeholder("CARD", conversations(ProviderStubs.COMPLETIONS).getFirst());
        stubs.remove();
        stubs.streams(ProviderStubs.PRIMARY, List.of("Your card is ", card.substring(0, 1), card.substring(1, 7),
                card.substring(7) + ", see [the", " list](x) and [CARD"));

        List<String> partials = new ArrayList<>();
        ChatResponse response = stream(conversation(), partials);

        String expected = "Your card is " + CARD + ", see [the list](x) and [CARD";
        assertEquals(expected, String.join("", partials));
        assertEquals(expected, response.aiMessage().text());
        assertEquals("Your card is ", partials.getFirst(), "text that cannot be a placeholder is not held back");
    }

    @Test
    void aTurnOfTheAgentHidesTheCardAndAnswersWithIt() {
        stubs.answers(ProviderStubs.PRIMARY, "{\"role\":\"assistant\",\"content\":\"ok\"}");
        agent.chat("redaction-turn", "My card is " + CARD);
        String card = placeholder("CARD", String.join("\n", stubs.bodies(ProviderStubs.COMPLETIONS)));
        stubs.remove();
        stubs.answers(ProviderStubs.PRIMARY,
                "{\"role\":\"assistant\",\"content\":" + ProviderStubs.quoted("You told me " + card) + "}");

        assertEquals("You told me " + CARD, agent.chat("redaction-turn", "Which card did I tell you?"));

        List<String> sent = new ArrayList<>(stubs.bodies(ProviderStubs.COMPLETIONS));
        sent.addAll(stubs.bodies(ProviderStubs.OLLAMA_CHAT));
        sent.addAll(stubs.bodies(ProviderStubs.EMBEDDINGS));
        sent.forEach(body -> assertFalse(body.contains(CARD), body));
    }

    @Test
    void theMeterCountsByDetector() {
        stubs.answers(ProviderStubs.PRIMARY, "{\"role\":\"assistant\",\"content\":\"ok\"}");

        chat.chat(ChatRequest.builder().messages(UserMessage.from(CARD + " and " + CARD)).build());

        verify(meters).redacted("CARD", 2);
    }

    /** The owner's message, a retrieved fact, the arguments of an earlier call and what the tool answered. */
    private static ChatRequest conversation() {
        ToolExecutionRequest call = ToolExecutionRequest.builder().id("t1").name("pay")
                .arguments("{\"card\":" + CARD + ",\"to\":\"" + EMAIL + "\"}").build();
        return ChatRequest.builder().messages(
                SystemMessage.from("Known facts: Bob is " + OTHER_EMAIL + ", ticket " + TICKET),
                UserMessage.from("Pay with " + CARD + " and call " + PHONE),
                AiMessage.from(call),
                ToolExecutionResultMessage.from(call, "{\"card\":" + CARD + ",\"key\":\"" + TOKEN + "\"}"),
                UserMessage.from("Did it work?")).build();
    }

    private static void assertHidden(String body) {
        SECRETS.forEach(secret -> assertFalse(body.contains(secret), secret + " left in " + body));
        List.of("CARD", "TOKEN", "EMAIL", "PHONE", "TICKET").forEach(kind -> placeholder(kind, body));
    }

    /** The requests that carry {@link #conversation()}, without those of the background work of an agent turn. */
    private List<String> conversations(String path) {
        return stubs.bodies(path).stream().filter(body -> body.contains("Did it work?")).toList();
    }

    /** The request this test caused, among those of the background work that shares the endpoint. */
    private String embedded(String start) {
        return stubs.bodies(ProviderStubs.EMBEDDINGS).stream().filter(body -> body.contains("\"" + start)).findFirst()
                .orElseThrow();
    }

    private static String placeholder(String kind, String body) {
        Matcher found = Pattern.compile("\\[" + kind + "_[A-Z0-9]{8}]").matcher(body);
        assertTrue(found.find(), kind + " has no placeholder in " + body);
        return found.group();
    }

    private ChatResponse stream(ChatRequest request, List<String> partials) throws Exception {
        CompletableFuture<ChatResponse> done = new CompletableFuture<>();
        streaming.chat(request, new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partial) {
                partials.add(partial);
            }

            @Override
            public void onCompleteResponse(ChatResponse response) {
                done.complete(response);
            }

            @Override
            public void onError(Throwable error) {
                done.completeExceptionally(error);
            }
        });
        return done.get(30, TimeUnit.SECONDS);
    }
}
